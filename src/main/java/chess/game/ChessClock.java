package chess.game;

import chess.game.Piece.Color;

/**
 * Двое шахматных часов. В каждый момент идёт время не больше чем одной стороны.
 * Запас хранится на начало отрезка, а остаток считается от переданного момента
 * монотонных часов. Частота отрисовки на расчёт не влияет.
 */
public final class ChessClock {
    /** Остатки в миллисекундах и сторона, чьё время сейчас идёт (null — часы стоят). */
    public record Reading(long whiteMillis, long blackMillis, Color running) {
        public long millis(Color side) {
            return side == Color.WHITE ? whiteMillis : blackMillis;
        }
    }

    private final TimeControl control;
    private long white;
    private long black;
    private Color running;
    private long since;

    public ChessClock(TimeControl control) {
        this.control = control;
        white = black = control.initialMillis() * 1_000_000;
    }

    public TimeControl control() {
        return control;
    }

    public Color running() {
        return running;
    }

    public void start(Color side, long now) {
        if (running != null) throw new IllegalStateException("Часы уже идут.");
        running = side;
        since = now;
    }

    /** Останавливает текущий отрезок. Остаток не опускается ниже нуля. */
    public void stop(long at) {
        if (running == null) return;
        set(running, remaining(running, at));
        running = null;
    }

    public void addIncrement(Color side) {
        set(side, stored(side) + control.incrementMillis() * 1_000_000);
    }

    /** Остаток на заданный момент в наносекундах. */
    public long remaining(Color side, long now) {
        long left = stored(side);
        if (side == running) left -= Math.max(0, now - since);
        return Math.max(0, left);
    }

    /** В момент дедлайна и позже ход уже просрочен. */
    public boolean expired(long now) {
        return control.timed() && running != null && remaining(running, now) <= 0;
    }

    /** Момент, когда у идущей стороны закончится время, по тем же монотонным часам. */
    public long deadline() {
        if (running == null) throw new IllegalStateException("Часы стоят.");
        return since + stored(running);
    }

    public Reading read(long now) {
        return new Reading(remaining(Color.WHITE, now) / 1_000_000, remaining(Color.BLACK, now) / 1_000_000, running);
    }

    /** Копия ведущего на стороне клиента: остатки и очередь из подтверждённого события. */
    public void adopt(long whiteMillis, long blackMillis, Color side, long receivedAt) {
        white = whiteMillis * 1_000_000;
        black = blackMillis * 1_000_000;
        running = side;
        since = receivedAt;
    }

    private long stored(Color side) {
        return side == Color.WHITE ? white : black;
    }

    private void set(Color side, long value) {
        if (side == Color.WHITE) white = value;
        else black = value;
    }
}
