package chess.game;

import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

/**
 * Будит судью в момент дедлайна, даже если игроки ничего не нажимают и окно свёрнуто.
 * Задача только сообщает «проверь часы». Решает всегда Match.checkFlag, поэтому
 * запоздавший сигнал старой партии ничего не меняет.
 */
public final class DeadlineTimer implements AutoCloseable {
    private static final ScheduledExecutorService SCHEDULER = Executors.newSingleThreadScheduledExecutor(
            Thread.ofPlatform().daemon().name("chess-deadline").factory());

    private final TimeSource time;
    private final Runnable alarm;
    private ScheduledFuture<?> pending;
    private long armedFor = Long.MAX_VALUE;
    private boolean closed;

    public DeadlineTimer(TimeSource time, Runnable alarm) {
        this.time = time;
        this.alarm = alarm;
    }

    /** Long.MAX_VALUE снимает ожидание: часы стоят или партия окончена. */
    public synchronized void arm(long deadline) {
        if (closed || deadline == armedFor) return;
        cancelPending();
        armedFor = deadline;
        if (deadline == Long.MAX_VALUE) return;
        long delay = Math.max(0, deadline - time.nanos());
        pending = SCHEDULER.schedule(alarm, delay, TimeUnit.NANOSECONDS);
    }

    public synchronized void cancel() {
        cancelPending();
        armedFor = Long.MAX_VALUE;
    }

    private void cancelPending() {
        if (pending != null) pending.cancel(false);
        pending = null;
    }

    @Override
    public synchronized void close() {
        cancel();
        closed = true;
    }
}
