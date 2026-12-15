package chess.net;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.net.Socket;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.function.ObjLongConsumer;

/** Обмен сообщениями по одному соединению. Медленный клиент не блокирует клуб. */
final class ClubChannel implements AutoCloseable {
    private final Socket socket;
    private final ArrayBlockingQueue<String> pending = new ArrayBlockingQueue<>(64);
    private volatile Thread writer;

    ClubChannel(Socket socket) {
        this.socket = socket;
    }

    void run(Consumer<String> receive) throws IOException {
        runStamped((line, at) -> receive.accept(line));
    }

    /** Момент приёма строки фиксируется сразу после чтения, до любой обработки. */
    void runStamped(ObjLongConsumer<String> receive) throws IOException {
        socket.setSoTimeout(20_000);
        socket.setTcpNoDelay(true);
        var input = new DataInputStream(socket.getInputStream());
        var output = new DataOutputStream(socket.getOutputStream());
        writer = Thread.startVirtualThread(() -> {
            try {
                while (!socket.isClosed()) {
                    String event = pending.poll(5, TimeUnit.SECONDS);
                    output.writeUTF(event == null ? "PING" : event);
                    output.flush();
                }
            } catch (IOException | InterruptedException stopped) {
                close();
            }
        });
        while (!socket.isClosed()) {
            String line = input.readUTF();
            long at = System.nanoTime();
            if (!line.equals("PING")) receive.accept(line, at);
        }
    }

    void send(String message) {
        if (!pending.offer(message)) close();
    }

    @Override
    public void close() {
        if (writer != null) writer.interrupt();
        try {
            socket.close();
        } catch (IOException ignored) {
            // Соединение уже закрыто.
        }
    }
}
