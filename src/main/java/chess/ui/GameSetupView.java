package chess.ui;

import chess.game.ColorChoice;
import chess.game.TimeControl;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.TextField;
import javafx.scene.control.Toggle;
import javafx.scene.control.ToggleButton;
import javafx.scene.control.ToggleGroup;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/**
 * Общий экран подготовки партии для трёх режимов. Слева время по разделам, справа цвет,
 * итоговая фраза и действие. У принимающего те же условия только для чтения.
 */
final class GameSetupView extends VBox {
    enum Mode { LOCAL, LAN_HOST, CLUB_INVITE }

    record Choice(TimeControl control, ColorChoice color) {}

    private static final String CUSTOM = "custom";
    private final Label heading = new Label("Настройка партии");
    private final Label context = new Label();
    private final Button back = new Button("‹ Назад");
    private final HBox body = new HBox(30);
    private Runnable onBack = () -> {};
    private Runnable onEscape = () -> {};
    private Button primary;
    private Label status;

    GameSetupView() {
        super(22);
        setPadding(new Insets(26, 42, 30, 42));
        getStyleClass().add("setup");
        heading.getStyleClass().add("archive-title");
        context.getStyleClass().add("setup-context");
        context.setId("setup-context");
        back.setId("setup-back");
        back.setOnAction(event -> onBack.run());
        HBox sides = new HBox(back, gap(), context);
        sides.setAlignment(Pos.CENTER_LEFT);
        sides.setPickOnBounds(false);
        StackPane header = new StackPane(heading, sides);
        StackPane.setAlignment(heading, Pos.CENTER);
        VBox.setVgrow(body, Priority.ALWAYS);
        getChildren().addAll(header, body);
        addEventFilter(KeyEvent.KEY_PRESSED, event -> {
            if (event.getCode() == KeyCode.ESCAPE) {
                event.consume();
                onEscape.run();
            }
        });
    }

    /** Выбор условий. replaceWarning говорит, что старая партия будет потеряна после подтверждения. */
    void edit(Mode mode, String place, Choice initial, Consumer<Choice> submit, Runnable goBack,
              BooleanSupplier replaceWarning) {
        context.setText(place);
        heading.setText("Настройка партии");
        onBack = goBack;
        onEscape = goBack;

        ToggleGroup times = new ToggleGroup();
        GridPane groups = new GridPane();
        groups.setHgap(8);
        groups.setVgap(8);
        String[] names = {"Пуля", "Блиц", "Рапид"};
        int[][] rows = {{0, 1}, {2, 3, 4}, {5, 6, 7}};
        for (int row = 0; row < names.length; row++) {
            Label name = new Label(names[row]);
            name.getStyleClass().add("setup-group");
            name.setMinWidth(54);
            HBox buttons = new HBox(8);
            for (int index : rows[row]) {
                TimeControl control = TimeControl.PRESETS.get(index);
                buttons.getChildren().add(chip("tc-" + control.label().replace("+", "-"), control.label(), control, times, 76));
            }
            groups.add(name, 0, row);
            groups.add(buttons, 1, row);
        }
        ToggleButton none = chip("tc-none", "Без времени", TimeControl.NONE, times, 136);
        ToggleButton own = chip("tc-custom", "Своё время", CUSTOM, times, 136);

        Map<TimeControl.Field, TextField> fields = new EnumMap<>(TimeControl.Field.class);
        Map<TimeControl.Field, Label> errors = new EnumMap<>(TimeControl.Field.class);
        TimeControl start = initial.control();
        boolean preset = !start.timed() || TimeControl.PRESETS.contains(start);
        long seconds = start.initialMillis() / 1_000;
        HBox customFields = new HBox(14,
                field(TimeControl.Field.MINUTES, "Минуты", preset ? "5" : Long.toString(seconds / 60), fields, errors),
                field(TimeControl.Field.SECONDS, "Секунды", preset ? "0" : Long.toString(seconds % 60), fields, errors),
                field(TimeControl.Field.INCREMENT, "Прибавка, с",
                        preset ? "3" : Long.toString(start.incrementMillis() / 1_000), fields, errors));
        VBox custom = new VBox(6, customFields);
        custom.setId("custom-time");
        custom.getStyleClass().add("setup-custom");
        custom.managedProperty().bind(custom.visibleProperty());

        ToggleGroup colors = new ToggleGroup();
        HBox colorButtons = new HBox(8);
        for (ColorChoice color : ColorChoice.values()) {
            colorButtons.getChildren().add(chip("color-" + color.name(), color.label(), color, colors, 112));
        }

        Label summaryTitle = new Label();
        summaryTitle.setId("setup-summary-title");
        summaryTitle.getStyleClass().add("setup-summary-title");
        Label summary = new Label();
        summary.setId("setup-summary");
        summary.getStyleClass().add("move-feedback");
        summary.setWrapText(true);
        Label tag = tag(mode == Mode.CLUB_INVITE);
        primary = new Button(switch (mode) {
            case LOCAL -> "Начать партию";
            case LAN_HOST -> "Создать партию";
            case CLUB_INVITE -> "Пригласить";
        });
        primary.setId(switch (mode) {
            case LOCAL -> "start-game";
            case LAN_HOST -> "create-game";
            case CLUB_INVITE -> "send-invite";
        });
        primary.getStyleClass().add("primary");
        primary.setMaxWidth(Double.MAX_VALUE);
        status = status();
        VBox confirm = new VBox(8);
        confirm.managedProperty().bind(confirm.visibleProperty());
        confirm.setVisible(false);
        VBox card = new VBox(8, summaryTitle, summary, tag, confirm, status, primary);
        card.getStyleClass().add("setup-card");

        Runnable update = () -> {
            // При переключении группа на миг остаётся без выбора — ждём новое значение.
            if (times.getSelectedToggle() == null || colors.getSelectedToggle() == null) return;
            Object picked = times.getSelectedToggle().getUserData();
            custom.setVisible(picked == CUSTOM);
            TimeControl control = picked == CUSTOM ? customControl(fields) : (TimeControl) picked;
            ColorChoice color = (ColorChoice) colors.getSelectedToggle().getUserData();
            if (control == null) {
                summaryTitle.setText("Своё время");
                summary.setText("Укажи минуты и секунды каждому и прибавку за ход.");
            } else {
                summaryTitle.setText(control.timed() ? control.category() + " · " + control.label() : "Без времени");
                summary.setText(control.description() + " " + colorText(mode, color));
            }
        };
        for (var entry : fields.entrySet()) {
            entry.getValue().textProperty().addListener((value, before, after) -> {
                errors.get(entry.getKey()).setText("");
                update.run();
            });
        }
        times.selectedToggleProperty().addListener((value, before, after) -> update.run());
        colors.selectedToggleProperty().addListener((value, before, after) -> update.run());

        Toggle selectedTime = preset ? times.getToggles().stream()
                .filter(t -> t.getUserData().equals(start)).findFirst().orElse(none) : own;
        times.selectToggle(selectedTime);
        colors.selectToggle(colors.getToggles().stream()
                .filter(t -> t.getUserData() == initial.color()).findFirst().orElseThrow());
        update.run();

        Runnable send = () -> {
            Object picked = times.getSelectedToggle().getUserData();
            TimeControl control;
            if (picked == CUSTOM) {
                var check = TimeControl.custom(fields.get(TimeControl.Field.MINUTES).getText(),
                        fields.get(TimeControl.Field.SECONDS).getText(),
                        fields.get(TimeControl.Field.INCREMENT).getText());
                errors.forEach((field, label) -> label.setText(check.errors().getOrDefault(field, "")));
                if (!check.valid()) {
                    TimeControl.Field first = check.errors().keySet().iterator().next();
                    fields.get(first).requestFocus();
                    note("Проверь поля «Своё время».");
                    return;
                }
                control = check.control();
            } else {
                control = (TimeControl) picked;
            }
            note("");
            submit.accept(new Choice(control, (ColorChoice) colors.getSelectedToggle().getUserData()));
        };
        primary.setOnAction(event -> {
            if (!replaceWarning.getAsBoolean()) {
                send.run();
                return;
            }
            Label question = new Label("Незавершённая партия на этом ПК будет потеряна.");
            question.setId("replace-question");
            question.setWrapText(true);
            question.getStyleClass().add("save-warning-text");
            Button yes = new Button("Начать новую");
            yes.setId("confirm-replace");
            yes.getStyleClass().add("primary");
            Button no = new Button("Отмена");
            no.setId("cancel-replace");
            HBox.setHgrow(yes, Priority.ALWAYS);
            HBox.setHgrow(no, Priority.ALWAYS);
            yes.setMaxWidth(Double.MAX_VALUE);
            no.setMaxWidth(Double.MAX_VALUE);
            Runnable close = () -> {
                confirm.setVisible(false);
                primary.setVisible(true);
                primary.setManaged(true);
                onEscape = goBack;
                primary.requestFocus();
            };
            yes.setOnAction(e -> {
                close.run();
                send.run();
            });
            no.setOnAction(e -> close.run());
            confirm.getChildren().setAll(question, new HBox(8, yes, no));
            confirm.setVisible(true);
            primary.setVisible(false);
            primary.setManaged(false);
            onEscape = close;
            no.requestFocus();
        });

        VBox left = new VBox(14, sectionTitle("Время каждому"), groups, new HBox(8, none, own), custom);
        left.setPrefWidth(470);
        VBox right = new VBox(14, sectionTitle(mode == Mode.LOCAL ? "Снизу на доске" : "Твой цвет"),
                colorButtons, card);
        right.setPrefWidth(360);
        HBox.setHgrow(right, Priority.ALWAYS);
        body.getChildren().setAll(left, right);
        back.setText("‹ Назад");
        primary.setDisable(false);
        ((ToggleButton) selectedTime).requestFocus();
    }

    /** Условия от другого игрока. Менять их нельзя, только принять или отказаться. */
    void review(String place, TimeControl control, String colorText, boolean rated,
                Runnable accept, Runnable decline) {
        context.setText(place);
        heading.setText("Приглашение в партию");
        onBack = decline;
        onEscape = decline;
        Label title = new Label(control.timed() ? control.category() + " · " + control.label() : "Без времени");
        title.setId("setup-summary-title");
        title.getStyleClass().add("setup-summary-title");
        Label text = new Label(control.description());
        text.setId("setup-summary");
        text.getStyleClass().add("move-feedback");
        text.setWrapText(true);
        VBox left = new VBox(14, sectionTitle("Время каждому"), title, text);
        left.setPrefWidth(470);

        Label side = new Label(colorText);
        side.setId("setup-color");
        side.getStyleClass().add("setup-summary-title");
        side.setWrapText(true);
        primary = new Button("Принять");
        primary.setId("accept-offer");
        primary.getStyleClass().add("primary");
        primary.setOnAction(event -> accept.run());
        Button refuse = new Button("Отказаться");
        refuse.setId("decline-offer");
        refuse.setOnAction(event -> decline.run());
        for (Button button : List.of(primary, refuse)) {
            button.setMaxWidth(Double.MAX_VALUE);
            HBox.setHgrow(button, Priority.ALWAYS);
        }
        status = status();
        VBox card = new VBox(10, side, tag(rated), status, new HBox(8, primary, refuse));
        card.getStyleClass().add("setup-card");
        VBox right = new VBox(14, sectionTitle("Твой цвет"), card);
        right.setPrefWidth(360);
        HBox.setHgrow(right, Priority.ALWAYS);
        body.getChildren().setAll(left, right);
        back.setText("‹ Отказаться");
        primary.requestFocus();
    }

    /** На время отправки повторная отправка недоступна. */
    void busy(String message) {
        if (primary != null) primary.setDisable(true);
        note(message);
    }

    /** Ошибка отправки. Выбор сохраняется, можно отправить ещё раз. */
    void failed(String message) {
        if (primary != null) primary.setDisable(false);
        note(message);
    }

    private void note(String message) {
        if (status == null) return;
        status.setText(message);
        status.setVisible(!message.isEmpty());
    }

    private static String colorText(Mode mode, ColorChoice color) {
        if (mode == Mode.LOCAL) {
            return switch (color) {
                case WHITE -> "Снизу белые.";
                case BLACK -> "Снизу чёрные.";
                case RANDOM -> "Сторону снизу выберем случайно.";
            };
        }
        return switch (color) {
            case WHITE -> "Ты играешь белыми.";
            case BLACK -> "Ты играешь чёрными.";
            case RANDOM -> "Цвета определит жеребьёвка после согласия.";
        };
    }

    private static TimeControl customControl(Map<TimeControl.Field, TextField> fields) {
        return TimeControl.custom(fields.get(TimeControl.Field.MINUTES).getText(),
                fields.get(TimeControl.Field.SECONDS).getText(),
                fields.get(TimeControl.Field.INCREMENT).getText()).control();
    }

    private static VBox field(TimeControl.Field key, String caption, String value,
                              Map<TimeControl.Field, TextField> fields, Map<TimeControl.Field, Label> errors) {
        String id = "custom-" + key.name().toLowerCase();
        TextField input = new TextField(value);
        input.setId(id);
        input.setPrefColumnCount(4);
        input.setMaxWidth(110);
        input.setAccessibleText(caption);
        input.getStyleClass().add("setup-field");
        Label label = new Label(caption);
        label.setLabelFor(input);
        label.getStyleClass().add("setup-group");
        Label error = new Label();
        error.setId(id + "-error");
        error.getStyleClass().add("setup-error");
        error.setWrapText(true);
        error.setMaxWidth(140);
        error.managedProperty().bind(error.textProperty().isNotEmpty());
        error.visibleProperty().bind(error.textProperty().isNotEmpty());
        fields.put(key, input);
        errors.put(key, error);
        return new VBox(4, label, input, error);
    }

    private static ToggleButton chip(String id, String caption, Object value, ToggleGroup group, double width) {
        // Выбор нельзя снять повторным нажатием мыши, клавишей или кодом: один вариант отмечен всегда.
        ToggleButton chip = new ToggleButton(caption) {
            @Override
            public void fire() {
                if (!isSelected()) super.fire();
            }
        };
        chip.setId(id);
        chip.setUserData(value);
        chip.setToggleGroup(group);
        chip.getStyleClass().add("setup-chip");
        chip.setMinWidth(width);
        chip.setPrefWidth(width);
        chip.selectedProperty().addListener((property, was, selected) ->
                chip.setText(selected ? "✓ " + caption : caption));
        chip.addEventFilter(KeyEvent.KEY_PRESSED, event -> {
            if (event.getCode() == KeyCode.ENTER) {
                chip.fire();
                event.consume();
            }
        });
        return chip;
    }

    private static Label tag(boolean rated) {
        Label tag = new Label(rated ? "На рейтинг" : "Без рейтинга");
        tag.setId("setup-rated");
        tag.getStyleClass().addAll("setup-tag", rated ? "rated" : "unrated");
        return tag;
    }

    private static Label status() {
        Label status = new Label();
        status.setId("setup-status");
        status.getStyleClass().add("save-warning-text");
        status.setWrapText(true);
        status.managedProperty().bind(status.visibleProperty());
        status.setVisible(false);
        return status;
    }

    private static Label sectionTitle(String text) {
        Label label = new Label(text);
        label.getStyleClass().add("history-title");
        return label;
    }

    private static Node gap() {
        Region space = new Region();
        HBox.setHgrow(space, Priority.ALWAYS);
        return space;
    }
}
