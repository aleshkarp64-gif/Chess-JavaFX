package chess.game;

/** Ручные часы для тестов: время двигается только по команде, без реального ожидания. */
final class ManualTime implements TimeSource {
    private long now;

    @Override
    public long nanos() {
        return now;
    }

    long ms(long millis) {
        now += millis * 1_000_000;
        return now;
    }

    static long at(long millis) {
        return millis * 1_000_000;
    }
}
