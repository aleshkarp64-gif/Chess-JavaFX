package chess.game;

/**
 * Текст часов. До часа 03:00, от часа 1:05:00, ниже 10 секунд 00:09,8.
 * Округляем вверх до видимой точности, поэтому ноль виден только после истечения.
 */
public final class ClockText {
    public static final long WARNING_NANOS = 10_000_000_000L;
    private static final long TENTH = 100_000_000L;
    private static final long SECOND = 1_000_000_000L;

    private ClockText() {}

    public static String format(long nanos) {
        if (nanos <= 0) return "00:00,0";
        long tenths = ceil(nanos, TENTH);
        if (tenths < 100) {
            return "00:0" + tenths / 10 + "," + tenths % 10;
        }
        long seconds = ceil(nanos, SECOND);
        long hours = seconds / 3600;
        long minutes = seconds / 60 % 60;
        long rest = seconds % 60;
        return hours > 0 ? String.format("%d:%02d:%02d", hours, minutes, rest)
                : String.format("%02d:%02d", minutes, rest);
    }

    /** Для чтения с экрана: «2 минуты 53 секунды», «8,4 секунды». */
    public static String spoken(long nanos) {
        if (nanos <= 0) return "время вышло";
        long tenths = ceil(nanos, TENTH);
        if (tenths < 100) return tenths / 10 + "," + tenths % 10 + " секунды";
        long seconds = ceil(nanos, SECOND);
        StringBuilder text = new StringBuilder();
        if (seconds >= 3600) text.append(TimeControl.count(seconds / 3600, "час", "часа", "часов")).append(' ');
        if (seconds >= 60) text.append(TimeControl.count(seconds / 60 % 60, "минута", "минуты", "минут")).append(' ');
        text.append(TimeControl.count(seconds % 60, "секунда", "секунды", "секунд"));
        return text.toString();
    }

    public static boolean low(long nanos) {
        return nanos <= WARNING_NANOS;
    }

    private static long ceil(long value, long unit) {
        return (value + unit - 1) / unit;
    }
}
