package chess.net;

import chess.game.ChessClock;
import chess.game.CompletedGame;
import chess.game.Game;
import chess.game.Move;
import chess.game.Piece.Color;
import chess.game.Piece.Type;
import chess.game.Square;
import chess.game.TimeControl;
import chess.game.TimeSource;

import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.Executor;

/**
 * Судья одной партии: правила (Game), часы, предложение ничьей и номер события.
 * Один и тот же класс работает на доске за одним ПК, у создателя прямой сетевой
 * партии и на сервере клуба. Время команды передаётся моментом приёма at,
 * который берётся до тяжёлых проверок. Время, присланное клиентом, не используется.
 *
 * Копия у второго окна (mirror) применяет только подтверждённые ведущим события.
 * Её часы показывают остатки ведущего и плавно убывают между сверками,
 * но сами ничего не решают: копия не объявляет итог по времени.
 */
public final class Match {
    public final Game game;
    private final TimeControl control;
    private ChessClock clock;
    private final TimeSource time;
    private final boolean mirror;
    private Color offering;
    private boolean started;
    private boolean paused;
    private boolean ended;
    private long handover;
    private long event;

    public Match() {
        this(TimeControl.NONE, TimeSource.SYSTEM);
    }

    public Match(TimeControl control, TimeSource time) {
        this(new Game(), control, time);
    }

    public Match(Game game, TimeControl control, TimeSource time) {
        this(game, control, time, false);
    }

    private Match(Game game, TimeControl control, TimeSource time, boolean mirror) {
        this.mirror = mirror;
        this.game = Objects.requireNonNull(game);
        this.control = Objects.requireNonNull(control);
        this.time = Objects.requireNonNull(time);
        clock = new ChessClock(control);
    }

    /** Копия партии у второго окна. Часы принимает от ведущего через adopt. */
    public static Match mirror(TimeControl control, TimeSource time) {
        return new Match(new Game(), control, time, true);
    }

    public boolean mirror() { return mirror; }
    public TimeControl control() { return control; }
    public TimeSource time() { return time; }
    public boolean timed() { return control.timed(); }
    public boolean started() { return started; }
    public boolean paused() { return paused; }
    /** Растёт с каждым подтверждённым изменением: ходом, ответом, паузой, итогом. */
    public long event() { return event; }
    public Color offeredBy() { return awaitingAnswer() ? offering : null; }

    /** Только окно включает фоновую проверку мёртвой позиции. Сервер считает синхронно. */
    public void checkDeadPositionsAsync(Executor owner, Runnable onUpdate) {
        game.checkDeadPositionsAsync(owner, () -> {
            syncFinish();
            onUpdate.run();
        });
    }

    /** Старт отсчёта: за одним ПК, когда доска готова; по сети — по общему сигналу. */
    public boolean start(long now) {
        if (started) return false;
        started = true;
        if (control.timed() && !mirror && !game.finished()) clock.start(game.turn(), now);
        handover = now;
        event++;
        return true;
    }

    /** Копия: остатки и очередь из подтверждённого события, отсчёт от момента приёма. */
    public void adopt(long whiteMillis, long blackMillis, Color running, long receivedAt) {
        if (!mirror) throw new IllegalStateException("Ведущий сам ведёт часы.");
        clock.adopt(whiteMillis, blackMillis, game.finished() ? null : running, receivedAt);
    }

    /** Копия: ведущий зафиксировал итог по времени. */
    public boolean applyFlag(Color loser) {
        if (!mirror) throw new IllegalStateException("Итог по времени решает ведущий.");
        boolean finished = game.flagFall(loser);
        syncFinish();
        return finished;
    }

    public boolean start() {
        return start(time.nanos());
    }

    /** Начальная позиция и полный запас с теми же условиями. Отсчёт ждёт нового start. */
    public void reset() {
        game.newGame();
        clock = new ChessClock(control);
        offering = null;
        started = paused = ended = false;
        event++;
    }

    public boolean pause(long now) {
        syncFinish();
        if (!started || paused || game.finished()) return false;
        clock.stop(now);
        paused = true;
        event++;
        return true;
    }

    public boolean resume(long now) {
        syncFinish();
        if (!paused) return false;
        paused = false;
        if (control.timed() && !game.finished()) clock.start(game.turn(), now);
        handover = now;
        event++;
        return true;
    }

    public boolean canPlay(Color side) {
        syncFinish();
        return started && !paused && !game.finished() && game.turn() == side;
    }

    /** Предложение не мешает предложившему ходить. Ответить может только второй игрок. */
    public boolean canAnswer(Color side) {
        syncFinish();
        return started && !paused && !game.finished() && offering != null && offering != side;
    }

    public boolean awaitingAnswer() {
        syncFinish();
        return offering != null && !game.finished();
    }

    public long remaining(Color side, long now) {
        syncFinish();
        return clock.remaining(side, now);
    }

    public ChessClock.Reading reading(long now) {
        syncFinish();
        return clock.read(now);
    }

    /** Сторона, чьё время сейчас идёт, или null. */
    public Color running() {
        syncFinish();
        return clock.running();
    }

    /** Когда у идущей стороны закончится время. Long.MAX_VALUE — если часы стоят. */
    public long deadline() {
        syncFinish();
        return control.timed() && !mirror && clock.running() != null ? clock.deadline() : Long.MAX_VALUE;
    }

    /**
     * Проверка дедлайна без действий игроков. Возвращает true, если партия закончилась сейчас.
     * Уже наступившая развязка, например найденная фоном мёртвая позиция, сохраняет силу.
     */
    public boolean checkFlag(long now) {
        if (mirror) return false;
        syncFinish();
        if (game.finished() || !clock.expired(now)) return false;
        game.settlePosition();
        if (game.finished()) {
            syncFinish();
            return true;
        }
        Color loser = clock.running();
        clock.stop(now);
        game.flagFall(loser);
        syncFinish();
        return true;
    }

    public Game.MoveResult move(Color side, Square from, Square to, Type promotion, long at) {
        if (over(at)) return Game.MoveResult.GAME_OVER;
        if (!started || paused || side != game.turn()) return Game.MoveResult.WRONG_TURN;
        Game.MoveResult result = game.tryMove(from, to, promotion);
        if (result != Game.MoveResult.MOVED) {
            syncFinish();
            return result;
        }
        if (control.timed() && !mirror) {
            clock.stop(at);
            clock.addIncrement(side);
        }
        // Ход получателя снимает предложение. Ход предложившего его сохраняет.
        if (offering != null && offering != side) offering = null;
        event++;
        if (game.finished()) {
            syncFinish();
        } else {
            // Передаём ход после проверки позиции. Время проверки не списываем ни с кого.
            long now = Math.max(at, time.nanos());
            if (control.timed() && !mirror) clock.start(game.turn(), now);
            handover = now;
        }
        return Game.MoveResult.MOVED;
    }

    public Game.MoveResult resign(Color side, long at) {
        if (over(at)) return Game.MoveResult.GAME_OVER;
        if (!canPlay(side)) return Game.MoveResult.WRONG_TURN;
        if (!game.resign()) {
            syncFinish();
            return Game.MoveResult.GAME_OVER;
        }
        finishAt(at);
        return Game.MoveResult.MOVED;
    }

    public Game.MoveResult offer(Color side, long at) {
        if (over(at)) return Game.MoveResult.GAME_OVER;
        game.settlePosition();
        if (!canPlay(side) || offering != null || !game.canAgreeDraw()) return Game.MoveResult.WRONG_TURN;
        offering = side;
        event++;
        return Game.MoveResult.MOVED;
    }

    public Game.MoveResult answer(Color side, boolean accept, long at) {
        if (over(at)) return Game.MoveResult.GAME_OVER;
        if (!canAnswer(side)) return Game.MoveResult.WRONG_TURN;
        if (accept) {
            if (!game.agreeDraw()) {
                syncFinish();
                return Game.MoveResult.ILLEGAL_MOVE;
            }
            finishAt(at);
        } else {
            offering = null;
            event++;
        }
        return Game.MoveResult.MOVED;
    }

    /** Заявление ничьей. intended == null — «сейчас», иначе перед намеченным ходом. */
    public Game.MoveResult claim(Color side, Move intended, long at) {
        if (over(at)) return Game.MoveResult.GAME_OVER;
        if (!canPlay(side)) return Game.MoveResult.WRONG_TURN;
        boolean claimed = intended == null ? game.claimDraw() : game.claimDrawBefore(intended);
        if (!claimed) {
            syncFinish();
            return Game.MoveResult.ILLEGAL_MOVE;
        }
        finishAt(at);
        return Game.MoveResult.MOVED;
    }

    public static String coordinates(Square from, Square to, Type promotion) {
        return from + " " + to + " " + (promotion == null ? "-" : promotion.name());
    }

    public Game.MoveResult play(Color side, String action) {
        return play(side, action, time.nanos());
    }

    /** Разбирает сетевую команду: MOVE e2 e4 -, RESIGN, OFFER, ACCEPT, DECLINE, CLAIM [e2 e4 -]. */
    public Game.MoveResult play(Color side, String action, long at) {
        switch (action) {
            case "ACCEPT", "DECLINE" -> {
                return answer(side, action.equals("ACCEPT"), at);
            }
            case "OFFER" -> {
                return offer(side, at);
            }
            case "RESIGN" -> {
                return resign(side, at);
            }
            case "CLAIM" -> {
                return claim(side, null, at);
            }
            default -> { }
        }
        String[] parts = action.split(" ", -1);
        if (parts.length != 4) return Game.MoveResult.ILLEGAL_MOVE;
        try {
            Square from = Square.fromAddress(parts[1]);
            Square to = Square.fromAddress(parts[2]);
            Type promotion = parts[3].equals("-") ? null : Type.valueOf(parts[3]);
            if (parts[0].equals("MOVE")) return move(side, from, to, promotion, at);
            if (parts[0].equals("CLAIM")) {
                if (over(at)) return Game.MoveResult.GAME_OVER;
                if (!canPlay(side)) return Game.MoveResult.WRONG_TURN;
                for (Move m : game.claimMoves()) {
                    if (m.from().equals(from) && m.to().equals(to) && Objects.equals(m.promotion(), promotion)) {
                        return claim(side, m, at);
                    }
                }
            }
        } catch (IllegalArgumentException invalid) {
            return Game.MoveResult.ILLEGAL_MOVE;
        }
        return Game.MoveResult.ILLEGAL_MOVE;
    }

    /** Итог с условиями времени и финальными остатками обоих игроков. */
    public Optional<CompletedGame> completedGame() {
        syncFinish();
        return game.completedGame().map(result -> {
            ChessClock.Reading end = clock.read(time.nanos());
            return control.timed() ? result.withClock(control, end.whiteMillis(), end.blackMillis())
                    : result.withClock(TimeControl.NONE, 0, 0);
        });
    }

    /** Просроченная или уже завершённая партия команд не принимает. */
    private boolean over(long at) {
        checkFlag(at);
        return game.finished();
    }

    private void finishAt(long at) {
        clock.stop(at);
        syncFinish();
    }

    /** Когда партия закончилась, останавливаем оба отсчёта и снимаем предложение. */
    private void syncFinish() {
        if (ended || !game.finished()) return;
        ended = true;
        // Если итог нашла фоновая проверка, позиция возникла в момент передачи хода.
        clock.stop(handover);
        offering = null;
        event++;
    }
}
