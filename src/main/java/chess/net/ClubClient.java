package chess.net;

import java.io.IOException;
import java.security.GeneralSecurityException;
import java.util.concurrent.Executor;
import java.util.function.Consumer;
import java.util.function.ObjLongConsumer;

/** Сеанс одного окна. После выхода пароль заново запрашивается у игрока. */
public final class ClubClient implements AutoCloseable {
    private volatile ClubChannel channel;
    private volatile boolean closed;

    public ClubClient(String code, Executor events, Consumer<String> receive, Runnable disconnected) {
        this(code, events, (ObjLongConsumer<String>) (message, at) -> receive.accept(message), disconnected);
    }

    /** receive получает строку и момент её приёма в потоке чтения. */
    public ClubClient(String code, Executor events, ObjLongConsumer<String> receive, Runnable disconnected) {
        Thread.startVirtualThread(() -> {
            try {
                var guest = ClubTls.guest(code.strip());
                try (var socket = guest.socket(); var connection = new ClubChannel(socket)) {
                    channel = connection;
                    if (closed) return;
                    socket.connect(guest.endpoint(), 5000);
                    socket.setSoTimeout(6000);
                    socket.startHandshake();
                    connection.send(ClubServer.HELLO + guest.secret());
                    connection.runStamped((message, at) -> events.execute(() -> {
                        if (!closed) receive.accept(message, at);
                    }));
                }
            } catch (IOException | IllegalArgumentException | GeneralSecurityException failed) {
                // При неверном коде или недоступном сервере показываем экран подключения.
            } finally {
                events.execute(() -> {
                    if (!closed) disconnected.run();
                });
            }
        });
    }

    /** Проверка кода до подключения. null — код подходит. */
    public static String problem(String code) {
        if (code.length() == 52 && code.startsWith(ClubTls.PREFIX)) return null;
        if (code.length() == 52 && code.startsWith(ClubTls.OLD_PREFIX)) {
            return "Этот код клуба из другой версии игры. Для сетевой игры обновите оба приложения до одной версии.";
        }
        return "Нужен код клуба из 52 символов. Попроси его у ведущего.";
    }

    public void send(String message) {
        if (!closed && channel != null) channel.send(message);
    }

    @Override public void close() {
        closed = true;
        if (channel != null) channel.close();
    }
}
