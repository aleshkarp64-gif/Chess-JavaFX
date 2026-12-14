package chess.ui;

import javafx.css.PseudoClass;
import javafx.geometry.Pos;
import javafx.scene.control.Button;
import javafx.scene.control.CheckBox;
import javafx.scene.control.Label;
import javafx.scene.control.Separator;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;

/** Стартовый экран. Настройки меняют оформление всех досок в этом окне. */
final class MainMenu extends HBox {
    private final VBox panel = new VBox(12);
    private final VBox choices = new VBox(10);
    private final CheckBox blue = new CheckBox("Синяя доска");
    private final CheckBox hints = new CheckBox("Подсвечивать доступные ходы");
    private final Label warning = new Label();
    private final Button club;
    private final Button local;
    private final StackPane window;
    private final Path settings;

    MainMenu(StackPane window, Path settings, Runnable play, Runnable network, Runnable openClub,
             Runnable history, Runnable exit) {
        this.window = window;
        this.settings = settings;
        setAlignment(Pos.CENTER);
        VBox cover = new VBox(28, label("Шахматы", "menu-name"), illustration());
        cover.setAlignment(Pos.CENTER);
        cover.setPrefSize(378, 504);
        cover.setMaxHeight(504);
        cover.getStyleClass().add("menu-cover");
        panel.setPrefSize(438, 504);
        panel.setMaxHeight(504);
        panel.setAlignment(Pos.CENTER_LEFT);
        panel.getStyleClass().add("menu-panel");
        getChildren().addAll(cover, panel);

        local = action("open-local", "Игра за одним компьютером", play);
        local.getStyleClass().add("primary");
        club = action("open-club", "Шахматный клуб", openClub);
        choices.getChildren().addAll(local, action("open-network", "Игра по сети", network), club,
                new Separator(), action("open-history", "История партий", history),
                action("open-settings", "Настройки", this::options), action("exit-game", "Выход", exit));
        blue.setId("blue-board");
        hints.setId("move-hints");
        warning.setWrapText(true);
        warning.getStyleClass().add("save-warning-text");
        var values = new Properties();
        if (Files.isRegularFile(settings)) {
            try (var file = Files.newInputStream(settings)) {
                values.load(file);
            } catch (IOException | IllegalArgumentException failed) {
                warning.setText("Не удалось прочитать настройки.");
            }
        }
        blue.setSelected(Boolean.parseBoolean(values.getProperty("blue", "false")));
        hints.setSelected(Boolean.parseBoolean(values.getProperty("hints", "true")));
        apply();
        blue.setOnAction(e -> save());
        hints.setOnAction(e -> save());
        showChoices();
    }

    private GridPane illustration() {
        var board = new GridPane();
        board.setAlignment(Pos.CENTER);
        board.setMouseTransparent(true);
        String[] position = {"  ♜ ♚", "   ♟ ", " ♞   ", "  ♙ ♖", " ♔   "};
        for (int row = 0; row < 5; row++) {
            for (int col = 0; col < 5; col++) {
                Label cell = new Label(position[row].substring(col, col + 1));
                cell.setPrefSize(56, 56);
                cell.setAlignment(Pos.CENTER);
                cell.getStyleClass().addAll("menu-cell", (row + col) % 2 == 0 ? "square-light" : "square-dark");
                if (row >= 3) cell.getStyleClass().add("menu-white");
                if (row == 2 && col == 1) cell.getStyleClass().add("menu-knight");
                board.add(cell, col, row);
            }
        }
        return board;
    }

    private void showChoices() {
        panel.getChildren().setAll(label("Главное меню", "archive-title"), choices);
        local.requestFocus();
    }

    void clubCaption(String text) { club.setText(text); }

    void resume(boolean playing) {
        local.setText(playing ? "Продолжить партию на этом ПК" : "Игра за одним компьютером");
        local.requestFocus();
    }

    private void options() {
        panel.getChildren().setAll(label("Настройки", "archive-title"), blue, hints,
                label("Изменения сохраняются автоматически и действуют во всех режимах игры.", "move-feedback"),
                warning, action("settings-back", "В главное меню", this::showChoices));
        blue.requestFocus();
    }

    private void apply() {
        window.pseudoClassStateChanged(PseudoClass.getPseudoClass("blue"), blue.isSelected());
        window.pseudoClassStateChanged(PseudoClass.getPseudoClass("no-hints"), !hints.isSelected());
    }

    private void save() {
        apply();
        var values = new Properties();
        values.setProperty("blue", Boolean.toString(blue.isSelected()));
        values.setProperty("hints", Boolean.toString(hints.isSelected()));
        try {
            Files.createDirectories(settings.getParent());
            try (var file = Files.newOutputStream(settings)) {
                values.store(file, "Chess");
            }
            warning.setText("");
        } catch (IOException failure) {
            warning.setText("Не удалось сохранить настройки. Они действуют до закрытия окна.");
        }
    }

    private static Label label(String text, String style) {
        Label label = new Label(text);
        label.getStyleClass().add(style);
        label.setWrapText(true);
        return label;
    }

    private static Button action(String id, String caption, Runnable run) {
        var button = new Button(caption);
        button.setId(id);
        button.setMaxWidth(Double.MAX_VALUE);
        button.setOnAction(event -> run.run());
        return button;
    }
}
