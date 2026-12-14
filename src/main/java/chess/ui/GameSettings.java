package chess.ui;

import javafx.beans.property.BooleanProperty;
import javafx.beans.property.SimpleBooleanProperty;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Properties;

/** Общие настройки окна. В файлах от версии 1.3 есть только blue и hints. */
final class GameSettings {
    final BooleanProperty blue = new SimpleBooleanProperty(this, "blue", false);
    final BooleanProperty hints = new SimpleBooleanProperty(this, "hints", true);
    final BooleanProperty lastMove = new SimpleBooleanProperty(this, "lastMove", true);
    final BooleanProperty animation = new SimpleBooleanProperty(this, "animation", true);
    final BooleanProperty sound = new SimpleBooleanProperty(this, "sound", true);
    final BooleanProperty captures = new SimpleBooleanProperty(this, "captures", true);
    private final List<BooleanProperty> options = List.of(blue, hints, lastMove, animation, sound, captures);
    private final Properties values = new Properties();

    void load(Path file) throws IOException {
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
}
