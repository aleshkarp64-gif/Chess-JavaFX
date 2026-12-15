package chess.game;

/**
 * Монотонные часы в наносекундах. Изменение системной даты на них не влияет.
 * В тестах подставляется ручной источник, который двигают на точное число миллисекунд.
 */
@FunctionalInterface
public interface TimeSource {
    TimeSource SYSTEM = System::nanoTime;

    long nanos();
}
