package chess.net;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.net.Inet4Address;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.UUID;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * Прямое соединение двух окон. Весь обмен с сокетом идёт вне потока интерфейса.
 * Момент приёма сообщения фиксируется в потоке чтения сразу после получения кадра,
 * до передачи в окно и до любых проверок.
 */
public final class LanLink implements AutoCloseable {
    public enum Ending { LOST, OTHER_VERSION }

    public interface Listener {
        void connected(UUID sessionId);
        void received(String message, long receivedAt);
        void disconnected(Ending ending);
        /** Создатель: к партии пыталась подключиться другая версия игры. */
        default void otherVersionTried() {}
    }

    private static final String FAMILY = "CHESS-LAN-";
    private static final String HELLO = FAMILY + InviteCode.PROTOCOL + " ";
    private static final String PING = "PING";
    private static final int HANDSHAKE_TIMEOUT = 4_000;
    private static final int CONNECTION_TIMEOUT = 10_000;

    private final ServerSocket server;
    private final int key;
    private final Executor events;
    private final Listener listener;
    private final ScheduledExecutorService writer = Executors.newSingleThreadScheduledExecutor(
            Thread.ofVirtual().name("chess-lan-send").factory());
    private Socket current;
    private volatile DataOutputStream output;
    private volatile boolean closed;

    private LanLink(ServerSocket server, int key, Executor events, Listener listener) {
        this.server = server;
        this.key = key;
        this.events = events;
        this.listener = listener;
    }

    public static LanLink host(Inet4Address address, Executor events, Listener listener) throws IOException {
        int key = new SecureRandom().nextInt();
        LanLink link = new LanLink(new ServerSocket(0, 2, address), key, events, listener);
        Thread.ofVirtual().name("chess-lan-host").start(link::accept);
        return link;
    }

    public static LanLink join(InviteCode invite, Executor events, Listener listener) {
        LanLink link = new LanLink(null, invite.key(), events, listener);
        Thread.ofVirtual().name("chess-lan-join").start(() -> link.connect(invite));
        return link;
    }

    public InviteCode invite() {
        return new InviteCode((Inet4Address) server.getInetAddress(), server.getLocalPort(), key);
    }

    public void send(String message) {
        try {
            writer.execute(() -> sendFrame(message));
        } catch (RejectedExecutionException alreadyClosed) {
            // Уведомление об отключении уже отправлено.
        }
    }

    private void accept() {
        UUID id = UUID.randomUUID();
        try {
            while (!closed) {
                Socket candidate = server.accept();
                if (!track(candidate)) {
                    return;
                }
                DataInputStream input;
                DataOutputStream response;
                try {
                    candidate.setSoTimeout(HANDSHAKE_TIMEOUT);
                    input = new DataInputStream(candidate.getInputStream());
                    response = new DataOutputStream(candidate.getOutputStream());
                    String hello = readFrame(input);
                    if (hello.startsWith(FAMILY) && !hello.startsWith(HELLO)) {
                        // Другая версия протокола: отвечаем своей версией и ждём дальше.
                        writeFrame(response, HELLO + "VERSION");
                        candidate.close();
                        events.execute(listener::otherVersionTried);
                        continue;
                    }
                    if (!hello.equals(HELLO + InviteCode.accessKey(key))) {
                        candidate.close();
                        continue;
                    }
                    writeFrame(response, HELLO + id);
                } catch (IOException invalidGuest) {
                    closeQuietly(candidate);
                    continue;
                }
                server.close();
                exchange(candidate, input, response, id);
                return;
            }
        } catch (IOException failed) {
            disconnect(Ending.LOST);
        }
    }

    private void connect(InviteCode invite) {
        Socket candidate = new Socket();
        if (!track(candidate)) {
            return;
        }
        try {
            candidate.connect(invite.endpoint(), HANDSHAKE_TIMEOUT);
            candidate.setSoTimeout(HANDSHAKE_TIMEOUT);
            DataInputStream input = new DataInputStream(candidate.getInputStream());
            DataOutputStream response = new DataOutputStream(candidate.getOutputStream());
            writeFrame(response, HELLO + invite.accessKey());
            String hello = readFrame(input);
            if (!hello.startsWith(HELLO) || hello.equals(HELLO + "VERSION")) {
                disconnect(hello.startsWith(FAMILY) ? Ending.OTHER_VERSION : Ending.LOST);
                return;
            }
            UUID id = UUID.fromString(hello.substring(HELLO.length()));
            exchange(candidate, input, response, id);
        } catch (IOException | IllegalArgumentException failed) {
            disconnect(Ending.LOST);
        }
    }

    private synchronized boolean track(Socket socket) {
        if (closed) {
            closeQuietly(socket);
            return false;
        }
        current = socket;
        return true;
    }

    private void exchange(Socket socket, DataInputStream input, DataOutputStream response, UUID id)
            throws IOException {
        socket.setSoTimeout(CONNECTION_TIMEOUT);
        socket.setTcpNoDelay(true);
        synchronized (this) {
            if (closed) {
                return;
            }
            output = response;
            writer.scheduleAtFixedRate(() -> sendFrame(PING), 2, 2, TimeUnit.SECONDS);
            events.execute(() -> listener.connected(id));
        }
        while (!closed) {
            String message = readFrame(input);
            long receivedAt = System.nanoTime();
            if (!message.equals(PING)) {
                events.execute(() -> listener.received(message, receivedAt));
            }
        }
    }

    private void sendFrame(String message) {
        try {
            writeFrame(output, message);
        } catch (IOException failed) {
            closeQuietly(current);
        }
    }

    private static String readFrame(DataInputStream input) throws IOException {
        byte[] bytes = new byte[input.readUnsignedByte()];
        input.readFully(bytes);
        return new String(bytes, StandardCharsets.US_ASCII);
    }

    private static void writeFrame(DataOutputStream output, String message) throws IOException {
        byte[] bytes = message.getBytes(StandardCharsets.US_ASCII);
        if (bytes.length > 255) {
            throw new IOException("Chess message is too long");
        }
        output.writeByte(bytes.length);
        output.write(bytes);
        output.flush();
    }

    private synchronized void disconnect(Ending ending) {
        if (!closed) {
            close();
            events.execute(() -> listener.disconnected(ending));
        }
    }

    /** Закрыть после отправки уже поставленных в очередь сообщений, например отказа. */
    public void finish() {
        try {
            writer.execute(this::close);
        } catch (RejectedExecutionException alreadyClosed) {
            close();
        }
    }

    @Override
    public synchronized void close() {
        if (!closed) {
            closed = true;
            closeQuietly(server);
            closeQuietly(current);
            writer.shutdownNow();
        }
    }

    private static void closeQuietly(java.io.Closeable resource) {
        if (resource != null) {
            try {
                resource.close();
            } catch (IOException alreadyClosed) {
                // Закрытие соединения уже началось.
            }
        }
    }
}
