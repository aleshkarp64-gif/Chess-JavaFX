package chess.game;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * Условия времени на одну партию. В записи «3+2» три минуты каждому и две секунды
 * тому, кто сделал ход. NONE — свободная игра без отсчёта.
 */
public record TimeControl(long initialMillis, long incrementMillis) {
    public static final TimeControl NONE = new TimeControl(0, 0);
    public static final long MIN_INITIAL = 10_000;
    public static final long MAX_INITIAL = 180 * 60_000;
    public static final long MAX_INCREMENT = 60_000;

    /** Восемь готовых вариантов в порядке кнопок на экране подготовки. */
    public static final List<TimeControl> PRESETS = List.of(
            minutes(1, 0), minutes(2, 1), minutes(3, 0), minutes(3, 2), minutes(5, 0),
            minutes(10, 0), minutes(15, 10), minutes(30, 0));

    public enum Field { MINUTES, SECONDS, INCREMENT }

    /** Итог проверки своих полей. При ошибке control равен null, а errors содержит текст у поля. */
    public record Check(TimeControl control, Map<Field, String> errors) {
        public Check {
            errors = Map.copyOf(errors);
        }

        public boolean valid() {
            return control != null;
        }
    }

    public TimeControl {
        if (initialMillis < 0 || incrementMillis < 0) {
            throw new IllegalArgumentException("Время не может быть отрицательным.");
        }
    }

    public static TimeControl minutes(int minutes, int incrementSeconds) {
        return new TimeControl(minutes * 60_000L, incrementSeconds * 1_000L);
    }

    public boolean timed() {
        return initialMillis > 0;
    }

    /** Такие условия может принять ведущий, в том числе пришедшие по сети. */
    public boolean allowed() {
        if (equals(NONE)) return true;
        return initialMillis >= MIN_INITIAL && initialMillis <= MAX_INITIAL && initialMillis % 1_000 == 0
                && incrementMillis <= MAX_INCREMENT && incrementMillis % 1_000 == 0;
    }

    /** Короткая запись: «3+2», «1:30+5». Для свободной игры — «Без времени». */
    public String label() {
        if (!timed()) return "Без времени";
        long seconds = initialMillis / 1_000;
        String start = seconds % 60 == 0 ? Long.toString(seconds / 60)
                : seconds / 60 + ":" + String.format("%02d", seconds % 60);
        return start + "+" + incrementMillis / 1_000;
    }

    /** Раздел по ожидаемой длительности: стартовый запас и 40 прибавок. */
    public String category() {
        if (!timed()) return "Свободная игра";
        long estimate = initialMillis + 40 * incrementMillis;
        if (estimate < 3 * 60_000) return "Пуля";
        if (estimate < 10 * 60_000) return "Блиц";
        if (estimate < 60 * 60_000) return "Рапид";
        return "Классика";
    }

    /** Фраза для экрана подготовки: «3 минуты каждому, ещё 2 секунды за каждый сделанный ход». */
    public String description() {
        if (!timed()) return "Нет отсчёта времени. Партию нельзя проиграть по времени.";
        long seconds = initialMillis / 1_000;
        String start = seconds % 60 == 0 ? count(seconds / 60, "минута", "минуты", "минут")
                : seconds < 60 ? count(seconds, "секунда", "секунды", "секунд")
                : count(seconds / 60, "минута", "минуты", "минут") + " "
                + count(seconds % 60, "секунда", "секунды", "секунд");
        long increment = incrementMillis / 1_000;
        return start + " каждому" + (increment == 0 ? ", без прибавки."
                : ", ещё " + count(increment, "секунда", "секунды", "секунд") + " за каждый сделанный ход.");
    }

    static String count(long value, String one, String few, String many) {
        long tens = value % 100;
        long last = value % 10;
        String word = tens >= 11 && tens <= 14 ? many : last == 1 ? one : last >= 2 && last <= 4 ? few : many;
        return value + " " + word;
    }

    /**
     * Проверяет поля «Своё время». Допустимы только целые неотрицательные числа без знаков.
     * Минуты 0–180, секунды 0–59, прибавка 0–60, а всего от 10 секунд до 180 минут включительно.
     */
    public static Check custom(String minutes, String seconds, String increment) {
        Map<Field, String> errors = new EnumMap<>(Field.class);
        Long min = number(minutes, 180, "Минуты — целое число от 0 до 180.", Field.MINUTES, errors);
        Long sec = number(seconds, 59, "Секунды — целое число от 0 до 59.", Field.SECONDS, errors);
        Long inc = number(increment, 60, "Прибавка — от 0 до 60 секунд.", Field.INCREMENT, errors);
        if (min != null && sec != null) {
            long total = (min * 60 + sec) * 1_000;
            if (total < MIN_INITIAL || total > MAX_INITIAL) {
                errors.put(Field.MINUTES, "Время каждому — от 10 секунд до 180 минут.");
            }
        }
        if (!errors.isEmpty()) return new Check(null, errors);
        return new Check(new TimeControl((min * 60 + sec) * 1_000, inc * 1_000), errors);
    }

    private static Long number(String text, int max, String error, Field field, Map<Field, String> errors) {
        String value = text == null ? "" : text.strip();
        if (!value.matches("\\d{1,4}")) {
            errors.put(field, value.isEmpty() ? "Введи число." : error);
            return null;
        }
        long parsed = Long.parseLong(value);
        if (parsed > max) {
            errors.put(field, error);
            return null;
        }
        return parsed;
    }
}
