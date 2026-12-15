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
import java.nio.file.Path;

/** Стартовый экран. Настройки меняют оформление всех досок в этом окне. */
final class MainMenu extends HBox {
    private final VBox panel = new VBox(12);
    private final VBox choices = new VBox(10);
    private final CheckBox blue = new CheckBox("Синяя доска");
    private final CheckBox hints = new CheckBox("Подсвечивать доступные ходы");
    private final CheckBox last = new CheckBox("Подсвечивать последний ход");
    private final CheckBox animation = new CheckBox("Анимация фигур");
    private final CheckBox sound = new CheckBox("Звуки ходов и взятий");
    private final CheckBox captures = new CheckBox("Взятые фигуры и перевес");
    final GameSettings options = new GameSettings();
    private final Label warning = new Label();
    private final Button club;
    private final Button local;
    private final Button newLocal;
    private final StackPane window;
    private final Path settings;

    MainMenu(StackPane window, Path settings, Runnable play, Runnable fresh, Runnable network, Runnable openClub,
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
        // Видна только при незавершённой партии за этим ПК. Замену подтверждаем на экране подготовки.
        newLocal = action("new-local", "Новая партия за одним ПК", fresh);
        newLocal.managedProperty().bind(newLocal.visibleProperty());
        newLocal.setVisible(false);
        club = action("open-club", "Шахматный клуб", openClub);
        choices.getChildren().addAll(local, newLocal, action("open-network", "Игра по сети", network), club,
                new Separator(), action("open-history", "История партий", history),
                action("open-settings", "Настройки", this::options), action("exit-game", "Выход", exit));
        warning.setWrapText(true);
        warning.getStyleClass().add("save-warning-text");
        warning.managedProperty().bind(warning.textProperty().isNotEmpty());
        options.animation.set(!javafx.application.Platform.getPreferences().isReducedMotion());
        try {
            options.load(settings);
        } catch (IOException | IllegalArgumentException failed) {
            warning.setText("Не удалось прочитать настройки.");
        }
        option(blue, "blue-board", options.blue);
        option(hints, "move-hints", options.hints);
        option(last, "last-move", options.lastMove);
        option(animation, "move-animation", options.animation);
        option(sound, "move-sound", options.sound);
        option(captures, "show-captures", options.captures);
        apply();
        showChoices();
    }

    private void option(CheckBox check, String id, javafx.beans.property.BooleanProperty value) {
        check.setId(id);
        check.selectedProperty().bindBidirectional(value);
        check.setOnAction(e -> save());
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
        newLocal.setVisible(playing);
        showChoices();
    }

    private void options() {
        panel.getChildren().setAll(label("Настройки", "archive-title"), new VBox(2, blue, hints, last, animation, sound, captures),
                label("Настройки сохраняются для всех режимов.", "move-feedback"),
                warning, action("settings-back", "В главное меню", this::showChoices));
        blue.requestFocus();
    }

    private void apply() {
        window.pseudoClassStateChanged(PseudoClass.getPseudoClass("blue"), blue.isSelected());
        window.pseudoClassStateChanged(PseudoClass.getPseudoClass("no-last"), !last.isSelected());
        window.pseudoClassStateChanged(PseudoClass.getPseudoClass("no-hints"), !hints.isSelected());
    }

    private void save() {
        apply();
        try {
            options.save(settings);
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
