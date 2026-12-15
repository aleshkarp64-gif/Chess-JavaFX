package chess.ui;

import chess.game.CompletedGame;
import chess.game.DeadlineTimer;
import chess.game.EndReason;
import chess.game.Game;
import chess.game.Move;
import chess.game.Piece.Color;
import chess.game.Piece.Type;
import chess.game.Square;
import chess.game.TimeControl;
import chess.game.TimeSource;
import chess.net.Match;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/**
 * Одна сетевая партия глазами этого окна. У создателя прямой партии здесь судья:
 * он проверяет очередь, ход, время и итог и рассылает подтверждённые события.
 * У гостя и в клубе — копия, которая применяет только подтверждённое и сама итог по времени не объявляет.
 *
 * Сообщения партии: GO, EV (событие с номером и остатками), SYNC (сверка раз в секунду),
 * RESULT (единый итог), NACK (намерение отклонено), от копии — READY и ACT.
 */
final class LanGame {
    enum Role { HOST, GUEST, CLUB }
    enum Rematch { NONE, SENT, RECEIVED, DECLINED }

    /** Реванш связывает две партии, поэтому им управляет сеанс, а не партия. */
    interface Rematches {
        Rematch rematch();
        void requestRematch();
        void cancelRematch();
        void answerRematch(boolean accept);
        String rematchOffer();
    }

    private static final ScheduledExecutorService SYNC = Executors.newSingleThreadScheduledExecutor(
            Thread.ofPlatform().daemon().name("chess-sync").factory());

    final UUID id;
    final Color player;
    final Role role;
    final Game game;
    private final Match match;
    private final TimeSource time;
    private final Consumer<String> send;
    private final Executor events;
    private final Runnable update;
    private final String nick;
    private final String opponent;
    private final String rating;
    private final String ownRating;
    private Rematches rematches;
    private DeadlineTimer deadline;
    private ScheduledFuture<?> sync;
    private boolean connected = true;
    private boolean pending;
    private boolean resultSent;
    private boolean resultReceived;
    private long seq;
    private long finalWhite;
    private long finalBlack;
    private Instant finishedAt;
    private Instant actionTime = Instant.now();
    private String score;
    private String notice;
    private String interruption = "Связь с другом прервалась";

    private LanGame(UUID id, Color player, Role role, Match match, Consumer<String> send, Executor events,
                    Runnable update, String nick, String ownRating, String opponent, String rating) {
        this.id = id;
        this.player = player;
        this.role = role;
        this.match = match;
        this.game = match.game;
        this.time = match.time();
        this.send = send;
        this.events = events;
        this.update = update;
        this.nick = nick;
        this.ownRating = ownRating;
        this.opponent = opponent;
        this.rating = rating;
        if (role == Role.HOST) deadline = new DeadlineTimer(time, () -> events.execute(this::checkClock));
    }

    /** Создатель прямой партии: судья с часами. */
    static LanGame host(UUID id, Color player, TimeControl control, TimeSource time, Consumer<String> send,
                        Executor events, Runnable update) {
        return new LanGame(id, player, Role.HOST, new Match(control, time), send, events, update,
                null, null, null, null);
    }

    /** Гость прямой партии: копия, часы от создателя. */
    static LanGame guest(UUID id, Color player, TimeControl control, TimeSource time, Consumer<String> send,
                         Executor events, Runnable update) {
        return new LanGame(id, player, Role.GUEST, Match.mirror(control, time), send, events, update,
                null, null, null, null);
    }

    /** Игрок клуба: копия, судья — сервер. */
    static LanGame club(UUID id, Color player, TimeControl control, String nick, String ownRating,
                        String opponent, String rating, Consumer<String> send, Executor events, Runnable update) {
        return new LanGame(id, player, Role.CLUB, Match.mirror(control, TimeSource.SYSTEM), send, events, update,
                nick, ownRating, opponent, rating);
    }

    /** Клубная партия без часов для проверок с ручной доставкой ответов. */
    LanGame(UUID id, Color player, String nick, String opponent, String rating, Consumer<String> club) {
        this(id, player, Role.CLUB, Match.mirror(TimeControl.NONE, TimeSource.SYSTEM), club, Runnable::run,
                () -> {}, nick, null, opponent, rating);
        match.start();
    }

    /** Клуб до перевода на события с номером: доска готова сразу. */
    void startNow() {
        match.start();
    }

    void rematches(Rematches rematches) {
        this.rematches = rematches;
    }

    Rematches rematches() {
        return connected && role != Role.CLUB ? rematches : null;
    }

    Match match() { return match; }
    boolean rated() { return role == Role.CLUB; }
    boolean host() { return role == Role.HOST; }
    boolean connected() { return connected; }
    boolean started() { return match.started(); }
    boolean awaitingAnswer() { return match.awaitingAnswer(); }

    String playerName(Color side) {
        if (rated()) return side == player ? nick : opponent;
        return side == Color.WHITE ? "Белые" : "Чёрные";
    }

    /** Elo в полосе игрока — только в клубе. */
    String rating(Color side) {
        if (!rated()) return null;
        return side == player ? ownRating : rating;
    }

    boolean canPlay() {
        return connected && !pending && match.canPlay(player) && !awaitingVerdict(player, time.nanos());
    }

    boolean canAnswer() {
        return connected && !pending && match.canAnswer(player);
    }

    /** У копии на часах ноль, но итог ещё не подтверждён ведущим. */
    boolean awaitingVerdict(Color side, long now) {
        return role != Role.HOST && match.timed() && match.started() && !game.finished()
                && match.running() == side && match.remaining(side, now) == 0;
    }

    String status() {
        if (score != null) return score;
        if (!connected) return interruption;
        if (!match.started()) return "Ждём соперника…";
        if (notice != null) return notice;
        String side = player == Color.WHITE ? "Ты играешь белыми" : "Ты играешь чёрными";
        return rated() ? side + "\nСоперник — " + opponent + " · " + rating : side;
    }

    Game.MoveResult move(Square from, Square to, Type promotion) {
        if (!canPlay()) return Game.MoveResult.WRONG_TURN;
        if (role != Role.HOST) {
            var result = game.checkMove(from, to, promotion);
            if (result != Game.MoveResult.MOVED) return result;
        }
        return submit("MOVE " + Match.coordinates(from, to, promotion));
    }

    void resign() {
        if (canPlay()) submit("RESIGN");
    }

    void offerDraw() {
        game.settlePosition();
        if (canPlay() && game.canAgreeDraw() && !match.awaitingAnswer()) submit("OFFER");
    }

    void answerDraw(boolean accept) {
        if (canAnswer()) submit(accept ? "ACCEPT" : "DECLINE");
    }

    void claimDraw(Move intended) {
        if (canPlay()) submit(intended == null ? "CLAIM" : "CLAIM "
                + Match.coordinates(intended.from(), intended.to(), intended.promotion()));
    }

    private Game.MoveResult submit(String action) {
        notice = null;
        if (role == Role.HOST) {
            // Судья: момент команды берём до проверки хода.
            var result = match.play(player, action, time.nanos());
            afterJudgement(player, action, result);
            return result;
        }
        pending = true;
        send.accept(role == Role.CLUB ? "PLAY " + action : "ACT " + id + " " + action);
        return Game.MoveResult.MOVED;
    }

    // ----- Судья (создатель прямой партии) -----

    /** Обе доски готовы: единый старт отсчёта. */
    void begin() {
        if (role != Role.HOST || !match.start(time.nanos())) return;
        var clock = match.reading(time.nanos());
        broadcast("GO " + id + " " + seq + " " + clock.whiteMillis() + " " + clock.blackMillis() + " "
                + running());
        sync = SYNC.scheduleAtFixedRate(() -> events.execute(this::sendSync), 1, 1, TimeUnit.SECONDS);
        armDeadline();
    }

    /** Намерение гостя. at — момент приёма кадра, взятый до проверок. */
    void act(String action, long at) {
        if (role != Role.HOST || !connected) return;
        var result = match.play(player.opposite(), action, at);
        if (result != Game.MoveResult.MOVED && !game.finished()) {
            broadcast("NACK " + id + " " + result);
        }
        afterJudgement(player.opposite(), action, result);
        update.run();
    }

    private void afterJudgement(Color side, String action, Game.MoveResult result) {
        if (result == Game.MoveResult.MOVED) {
            actionTime = Instant.now();
            sendEvent(side, action);
        }
        publishFinish();
        armDeadline();
    }

    /** Проверка дедлайна вне таймера: для проверок протокола с ручным временем. */
    void checkClockNow() {
        checkClock();
    }

    private void checkClock() {
        if (role != Role.HOST || !connected) return;
        if (match.checkFlag(time.nanos())) {
            publishFinish();
            update.run();
        } else {
            armDeadline();
        }
    }

    /** Фоновая проверка позиции закончилась у судьи: итог тоже рассылает он. */
    void positionSettled() {
        if (role == Role.HOST) publishFinish();
    }

    private void publishFinish() {
        if (role != Role.HOST || resultSent || !game.finished()) return;
        resultSent = true;
        if (game.reason() == EndReason.TIMEOUT || game.reason() == EndReason.TIMEOUT_NO_MATE) {
            sendEvent(game.reason() == EndReason.TIMEOUT ? game.winner().opposite() : game.turn(), "FLAG");
        }
        finishedAt = Instant.ofEpochMilli(Instant.now().toEpochMilli());
        var clock = match.reading(time.nanos());
        finalWhite = clock.whiteMillis();
        finalBlack = clock.blackMillis();
        broadcast("RESULT " + id + " " + seq + " " + game.reason() + " "
                + (game.winner() == null ? "-" : game.winner()) + " " + finalWhite + " " + finalBlack + " "
                + finishedAt.toEpochMilli());
        stopTimers();
    }

    private void sendEvent(Color side, String action) {
        var clock = match.reading(time.nanos());
        broadcast("EV " + id + " " + (++seq) + " " + clock.whiteMillis() + " " + clock.blackMillis() + " "
                + running() + " " + side + " " + action);
    }

    private void sendSync() {
        if (!connected || game.finished() || !match.started()) return;
        var clock = match.reading(time.nanos());
        broadcast("SYNC " + id + " " + seq + " " + clock.whiteMillis() + " " + clock.blackMillis() + " " + running());
    }

    private String running() {
        Color side = match.running();
        return side == null ? "-" : side.name();
    }

    private void armDeadline() {
        if (deadline != null) deadline.arm(game.finished() ? Long.MAX_VALUE : match.deadline());
    }

    private void broadcast(String message) {
        if (connected) send.accept(message);
    }

    // ----- Копия (гость прямой партии и клуб) -----

    /**
     * Сообщение от судьи. Возвращает false при нарушении протокола:
     * тогда сеанс закрывается, а партия прерывается без результата.
     */
    boolean receive(String[] parts, long receivedAt) {
        if (role == Role.HOST || !connected) return true;
        try {
            switch (parts[0]) {
                case "GO" -> {
                    match.start(receivedAt);
                    seq = Long.parseLong(parts[2]);
                    adopt(parts, 3, receivedAt);
                }
                case "EV" -> {
                    long number = Long.parseLong(parts[2]);
                    if (number <= seq) return true; // Повтор: уже применено.
                    if (number != seq + 1) return false;
                    Color side = Color.valueOf(parts[6]);
                    String action = String.join(" ", java.util.Arrays.copyOfRange(parts, 7, parts.length));
                    if (action.equals("FLAG")) {
                        match.applyFlag(side);
                    } else if (match.play(side, action, receivedAt) != Game.MoveResult.MOVED) {
                        return false;
                    }
                    seq = number;
                    adopt(parts, 3, receivedAt);
                    if (side == player) pending = false;
                    actionTime = Instant.now();
                }
                case "SYNC" -> {
                    if (Long.parseLong(parts[2]) == seq) adopt(parts, 3, receivedAt);
                }
                case "NACK" -> {
                    pending = false;
                    notice = "Ход не принят. Попробуй ещё раз.";
                }
                case "RESULT" -> {
                    if (Long.parseLong(parts[2]) != seq) return false;
                    game.settlePosition();
                    if (!game.finished() || !game.reason().name().equals(parts[3])) return false;
                    finalWhite = Long.parseLong(parts[5]);
                    finalBlack = Long.parseLong(parts[6]);
                    finishedAt = Instant.ofEpochMilli(Long.parseLong(parts[7]));
                    match.adopt(finalWhite, finalBlack, null, receivedAt);
                    pending = false;
                    resultReceived = true;
                }
                default -> {
                    return false;
                }
            }
            return true;
        } catch (RuntimeException invalid) {
            return false;
        }
    }

    private void adopt(String[] parts, int from, long receivedAt) {
        long white = Long.parseLong(parts[from]);
        long black = Long.parseLong(parts[from + 1]);
        String side = parts[from + 2];
        if (white < 0 || black < 0) throw new IllegalArgumentException("Отрицательный остаток");
        if (match.timed()) match.adopt(white, black, side.equals("-") ? null : Color.valueOf(side), receivedAt);
    }

    /** Клуб 1.4: «время сторона действие». Остаётся до перевода клуба на события с номером. */
    void receive(String message) {
        if (!connected) return;
        game.settlePosition();
        try {
            String[] parts = message.split(" ", 3);
            Color side = Color.valueOf(parts[1]);
            if (match.play(side, parts[2]) != Game.MoveResult.MOVED) {
                disconnect();
                return;
            }
            pending = false;
            actionTime = Instant.ofEpochMilli(Long.parseLong(parts[0]));
            if (game.finished()) {
                resultReceived = true;
                finishedAt = actionTime;
            }
        } catch (IllegalArgumentException | IndexOutOfBoundsException invalidMessage) {
            disconnect();
        }
    }

    void score(int elo, int change) {
        score = "Твой рейтинг · " + elo + " Elo (" + (change > 0 ? "+" : "") + change + ")";
    }

    void abort(String reason) {
        interruption = reason;
        disconnect();
    }

    /**
     * Связь пропала. Если у судьи просрочка уже наступила, сначала фиксируем её.
     * Иначе партия прерывается без результата.
     */
    void lost(String reason) {
        if (role == Role.HOST && connected && match.checkFlag(time.nanos())) publishFinish();
        interruption = reason;
        disconnect();
    }

    void disconnect() {
        connected = false;
        pending = false;
        stopTimers();
    }

    void close() {
        disconnect();
    }

    private void stopTimers() {
        if (deadline != null) deadline.cancel();
        if (sync != null) sync.cancel(false);
    }

    /** Итог для истории: у судьи — свой, у копии — только подтверждённый ведущим. */
    Optional<CompletedGame> completedGame() {
        if (role == Role.HOST) {
            if (!resultSent) return Optional.empty();
            return match.completedGame().map(result -> result.withId(id, finishedAt));
        }
        if (!resultReceived) return Optional.empty();
        return match.completedGame().map(result -> {
            var withClock = match.timed() ? result.withClock(match.control(), finalWhite, finalBlack)
                    : result.withClock(TimeControl.NONE, 0, 0);
            return withClock.withId(id, finishedAt != null ? finishedAt
                    : Instant.ofEpochMilli(actionTime.toEpochMilli()));
        });
    }
}
