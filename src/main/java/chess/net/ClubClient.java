package chess.net;

import java.io.IOException;
import java.security.GeneralSecurityException;
import java.util.concurrent.Executor;
import java.util.function.Consumer;

/** Сеанс одного окна. После выхода пароль заново запрашивается у игрока. */
public final class ClubClient implements AutoCloseable {
    private volatile ClubChannel channel;
    private volatile boolean closed;

    public ClubClient(String code, Executor events, Consumer<String> receive, Runnable disconnected) {
        Thread.startVirtualThread(() -> {
            try {
                var guest = ClubTls.guest(code.strip());
                try (var socket = guest.socket(); var connection = new ClubChannel(socket)) {
                    channel = connection;
                    if (closed) return;
                    socket.connect(guest.endpoint(), 5000);
                    socket.setSoTimeout(6000);
                    socket.startHandshake();
                    connection.send("CLUB " + guest.secret());
                    connection.run(message -> events.execute(() -> {
                        if (!closed) receive.accept(message);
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

    public void send(String message) {
        if (!closed && channel != null) channel.send(message);
    }

    @Override public void close() {
        closed = true;
        if (channel != null) channel.close();
    }
}
