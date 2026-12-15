package chess.ui;

import chess.game.ColorChoice;
import chess.game.Piece.Color;
import chess.game.TimeControl;
import chess.game.TimeSource;
import chess.net.LanLink;

import java.security.SecureRandom;
import java.util.UUID;
import java.util.concurrent.Executor;
import java.util.function.Consumer;

/**
 * Прямая партия поверх одного соединения: предложение условий, общий старт,
 * пересылка событий текущей партии и реванш. Решения о цветах и старте принимает создатель.
 *
 * OFFER id начальный прибавка цвет-создателя → ACCEPT id или REFUSE id →
 * START id-партии цвет-создателя начальный прибавка → READY id-партии → GO …
 * Реванш: REMATCH, REMATCH-YES, REMATCH-NO, REMATCH-CANCEL с номером прежней партии.
 */
final class LanSession implements LanLink.Listener, LanGame.Rematches {
    /** Что видит игрок до и между партиями. Реализует экран сетевой игры. */
    interface Screen {
        /** Гость: условия создателя, их можно принять или отклонить. */
        void conditions(TimeControl control, ColorChoice hostColor);
        /** Создатель: гость подключился и смотрит условия. */
        void guestJoined();
        /** Создатель: гость отказался. */
        void refused();
        void started(LanGame game);
        void update();
        /** Соединение закрылось до первой партии. */
        void ended(String message);
        default void otherVersionTried() {}
    }

    private final boolean host;
    private final TimeSource time;
    private final Executor events;
    private final Screen screen;
    private final SecureRandom random = new SecureRandom();
    private Consumer<String> send = message -> {};
    private Runnable closeLink = () -> {};
    private TimeControl control = TimeControl.NONE;
    private ColorChoice hostChoice = ColorChoice.WHITE;
    private UUID offer;
    private boolean answered;
    private Color hostColor;
    private LanGame game;
    private LanGame.Rematch rematch = LanGame.Rematch.NONE;
    private boolean closed;

    LanSession(boolean host, TimeSource time, Executor events, Screen screen) {
        this.host = host;
        this.time = time;
        this.events = events;
        this.screen = screen;
    }

    /** Создатель задаёт условия до получения кода. Они действуют на одну партию и реванш. */
    void conditions(TimeControl control, ColorChoice hostChoice) {
        this.control = control;
        this.hostChoice = hostChoice;
    }

    void attach(Consumer<String> send, Runnable closeLink) {
        this.send = send;
        this.closeLink = closeLink;
    }

    LanGame game() {
        return game;
    }

    @Override
    public void connected(UUID sessionId) {
        if (closed || !host) return;
        offer = UUID.randomUUID();
        send.accept("OFFER " + offer + " " + control.initialMillis() + " " + control.incrementMillis()
                + " " + hostChoice);
        screen.guestJoined();
    }

    /** Гость принял условия. Цвета определит создатель. */
    void accept() {
        if (host || offer == null || answered) return;
        answered = true;
        send.accept("ACCEPT " + offer);
    }

    /** Гость отказался: результата нет, соединение закрывается. */
    void refuse() {
        if (host || offer == null || answered) return;
        answered = true;
        send.accept("REFUSE " + offer);
        close();
    }

    @Override
    public void received(String message, long receivedAt) {
        if (closed) return;
        String[] parts = message.split(" ");
        boolean valid;
        try {
            valid = host ? fromGuest(parts, message, receivedAt) : fromHost(parts, receivedAt);
        } catch (RuntimeException invalid) {
            valid = false;
        }
        if (!valid) {
            protocolError();
            return;
        }
        // Сверка меняет только часы: их обновит таймер экрана, выбор фигуры и подсказки остаются.
        if (!parts[0].equals("SYNC")) screen.update();
    }

    private boolean fromGuest(String[] parts, String message, long receivedAt) {
        switch (parts[0]) {
            case "ACCEPT" -> {
                if (answered || offer == null || !parts[1].equals(offer.toString())) return true;
                answered = true;
                hostColor = hostChoice.resolve(random);
                start(UUID.randomUUID());
            }
            case "REFUSE" -> {
                if (answered || offer == null || !parts[1].equals(offer.toString())) return true;
                answered = true;
                close();
                screen.refused();
            }
            case "READY" -> {
                if (game != null && parts[1].equals(game.id.toString())) game.begin();
            }
            case "ACT" -> {
                // Намерение прежней партии после реванша игнорируем.
                if (game != null && parts[1].equals(game.id.toString())) {
                    game.act(message.substring(message.indexOf(' ', 4) + 1), receivedAt);
                }
            }
            default -> {
                return rematchMessage(parts);
            }
        }
        return true;
    }

    private boolean fromHost(String[] parts, long receivedAt) {
        switch (parts[0]) {
            case "OFFER" -> {
                if (offer != null) return false;
                TimeControl offered = new TimeControl(Long.parseLong(parts[2]), Long.parseLong(parts[3]));
                if (!offered.allowed()) return false;
                offer = UUID.fromString(parts[1]);
                control = offered;
                hostChoice = ColorChoice.valueOf(parts[4]);
                screen.conditions(control, hostChoice);
            }
            case "START" -> {
                if (!answered) return false;
                UUID id = UUID.fromString(parts[1]);
                if (game != null && game.id.equals(id)) return true;
                hostColor = Color.valueOf(parts[2]);
                control = new TimeControl(Long.parseLong(parts[3]), Long.parseLong(parts[4]));
                if (!control.allowed()) return false;
                replaceGame(LanGame.guest(id, hostColor.opposite(), control, time, send, events, screen::update));
                send.accept("READY " + id);
            }
            case "GO", "EV", "SYNC", "NACK", "RESULT" -> {
                if (game == null || !parts[1].equals(game.id.toString())) return true; // Событие прошлой партии.
                return game.receive(parts, receivedAt);
            }
            default -> {
                return rematchMessage(parts);
            }
        }
        return true;
    }

    private void start(UUID id) {
        send.accept("START " + id + " " + hostColor + " " + control.initialMillis() + " " + control.incrementMillis());
        replaceGame(LanGame.host(id, hostColor, control, time, send, events, screen::update));
    }

    private void replaceGame(LanGame next) {
        if (game != null) game.close();
        game = next;
        rematch = LanGame.Rematch.NONE;
        next.rematches(this);
        screen.started(next);
    }

    // ----- Реванш: любой может предложить, решение о старте и смене цветов у создателя -----

    private boolean rematchMessage(String[] parts) {
        if (parts.length != 2 || game == null) return parts[0].startsWith("REMATCH");
        if (!parts[1].equals(game.id.toString())) return true;
        switch (parts[0]) {
            case "REMATCH" -> {
                if (!game.game.finished()) return true;
                if (rematch == LanGame.Rematch.SENT) {
                    // Одновременные запросы — это согласие. Новую партию создаёт только создатель.
                    if (host) startRematch();
                } else {
                    rematch = LanGame.Rematch.RECEIVED;
                }
            }
            case "REMATCH-YES" -> {
                if (host && rematch == LanGame.Rematch.SENT) startRematch();
            }
            case "REMATCH-NO" -> {
                if (rematch == LanGame.Rematch.SENT) rematch = LanGame.Rematch.DECLINED;
            }
            case "REMATCH-CANCEL" -> {
                if (rematch == LanGame.Rematch.RECEIVED) rematch = LanGame.Rematch.NONE;
            }
            default -> {
                return false;
            }
        }
        return true;
    }

    private void startRematch() {
        hostColor = hostColor.opposite();
        start(UUID.randomUUID());
    }

    @Override
    public LanGame.Rematch rematch() {
        return rematch;
    }

    @Override
    public void requestRematch() {
        if (game == null || !game.game.finished() || !game.connected()) return;
        if (rematch == LanGame.Rematch.RECEIVED) {
            answerRematch(true);
            return;
        }
        if (rematch == LanGame.Rematch.SENT) return;
        rematch = LanGame.Rematch.SENT;
        send.accept("REMATCH " + game.id);
    }

    @Override
    public void cancelRematch() {
        if (rematch != LanGame.Rematch.SENT) return;
        rematch = LanGame.Rematch.NONE;
        send.accept("REMATCH-CANCEL " + game.id);
    }

    @Override
    public void answerRematch(boolean accept) {
        if (rematch != LanGame.Rematch.RECEIVED) return;
        if (!accept) {
            rematch = LanGame.Rematch.NONE;
            send.accept("REMATCH-NO " + game.id);
        } else if (host) {
            startRematch();
        } else {
            rematch = LanGame.Rematch.SENT;
            send.accept("REMATCH-YES " + game.id);
        }
    }

    @Override
    public String rematchOffer() {
        Color next = game.player.opposite();
        return "Соперник предлагает реванш · " + (control.timed() ? control.label() : "без времени")
                + " · теперь ты играешь " + (next == Color.WHITE ? "белыми" : "чёрными");
    }

    // ----- Завершение соединения -----

    @Override
    public void disconnected(LanLink.Ending ending) {
        if (closed) return;
        closed = true;
        String reason = ending == LanLink.Ending.OTHER_VERSION
                ? "Для сетевой игры обновите оба приложения до одной версии."
                : "Связь с другом прервалась";
        if (game == null) {
            screen.ended(ending == LanLink.Ending.OTHER_VERSION ? reason
                    : host ? "Друг отключился до начала партии. Создай её снова."
                    : "Не удалось подключиться. Проверь код и убедись, что друг ждёт подключения.");
        } else {
            game.lost(reason);
            screen.update();
        }
    }

    @Override
    public void otherVersionTried() {
        screen.otherVersionTried();
    }

    private void protocolError() {
        if (closed) return;
        closed = true;
        closeLink.run();
        if (game == null) {
            screen.ended("Для сетевой игры обновите оба приложения до одной версии.");
        } else {
            game.lost("Связь прервалась: окна по-разному поняли партию");
            screen.update();
        }
    }

    void close() {
        if (closed) {
            closeLink.run();
            return;
        }
        closed = true;
        if (game != null) game.close();
        closeLink.run();
    }
}
