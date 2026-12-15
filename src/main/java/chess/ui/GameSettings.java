package chess.ui;

import chess.game.ColorChoice;
import chess.game.TimeControl;
import javafx.beans.property.BooleanProperty;
import javafx.beans.property.SimpleBooleanProperty;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Properties;

/**
 * Общие настройки окна. В файлах от версии 1.3 есть только blue и hints.
 * С 1.5 здесь же последний выбор времени и цвета. При первом запуске — «Без времени» и белые.
 */
final class GameSettings {
    final BooleanProperty blue = new SimpleBooleanProperty(this, "blue", false);
    final BooleanProperty hints = new SimpleBooleanProperty(this, "hints", true);
    final BooleanProperty lastMove = new SimpleBooleanProperty(this, "lastMove", true);
    final BooleanProperty animation = new SimpleBooleanProperty(this, "animation", true);
    final BooleanProperty sound = new SimpleBooleanProperty(this, "sound", true);
    final BooleanProperty captures = new SimpleBooleanProperty(this, "captures", true);
    private final List<BooleanProperty> options = List.of(blue, hints, lastMove, animation, sound, captures);
    private final Properties values = new Properties();
    private Path file;

    void load(Path file) throws IOException {
        this.file = file;
        if (!Files.isRegularFile(file)) return;
        try (var input = Files.newInputStream(file)) {
            values.load(input);
        }
        for (var option : options) {
            String value = values.getProperty(option.getName());
            if ("true".equalsIgnoreCase(value) || "false".equalsIgnoreCase(value)) {
                option.set(Boolean.parseBoolean(value));
            }
        }
    }

    void save(Path file) throws IOException {
        for (var option : options) values.setProperty(option.getName(), Boolean.toString(option.get()));
        Files.createDirectories(file.getParent());
        try (var output = Files.newOutputStream(file)) {
            values.store(output, "Chess");
        }
    }

    /** Последние условия партии. Повреждённое значение заменяем на «Без времени». */
    TimeControl lastControl() {
        String value = values.getProperty("timeControl", "none");
        try {
            String[] parts = value.split("\\+");
            if (parts.length == 2) {
                var control = new TimeControl(Long.parseLong(parts[0]), Long.parseLong(parts[1]));
                if (control.allowed()) return control;
            }
        } catch (IllegalArgumentException damaged) {
            // Ниже вернём значение по умолчанию.
        }
        return TimeControl.NONE;
    }

    ColorChoice lastColor() {
        try {
            return ColorChoice.valueOf(values.getProperty("color", "WHITE"));
        } catch (IllegalArgumentException damaged) {
            return ColorChoice.WHITE;
        }
    }

    /** Запоминаем выбор. Ошибка записи не мешает начать партию. */
    void remember(TimeControl control, ColorChoice color) {
        values.setProperty("timeControl", control.timed()
                ? control.initialMillis() + "+" + control.incrementMillis() : "none");
        values.setProperty("color", color.name());
        if (file == null) return;
        try {
            save(file);
        } catch (IOException ignored) {
            // Выбор действует до закрытия окна.
        }
    }
}
