package chess.ui;

import chess.game.ClockText;
import chess.game.EndReason;
import chess.game.TimeControl;
import chess.storage.GameRepository;
import chess.storage.GameRepository.Summary;
import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;

import java.io.IOException;
import java.sql.SQLException;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.function.Function;

/** Показывает завершённые партии и возвращает к текущей доске. */
final class HistoryView extends VBox {
    private static final System.Logger LOG = System.getLogger(HistoryView.class.getName());
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("dd.MM.uuuu HH:mm:ss")
            .withZone(ZoneId.systemDefault());

    private final GameRepository repository;
    private final TableView<Summary> table = new TableView<>();
    private final Button back = new Button("К доске");
    private final Label placeholder = new Label();
    private final Button reload = new Button("Повторить загрузку");
    private final Label details = new Label();
    private final Label live = new Label();
    private java.util.function.Supplier<String> liveGame;
    private final javafx.animation.AnimationTimer liveClock = new javafx.animation.AnimationTimer() {
        @Override
        public void handle(long now) {
            String text = liveGame == null ? "" : liveGame.get();
            if (!text.equals(live.getText())) live.setText(text);
        }
    };

    HistoryView(GameRepository repository, Runnable goBack) {
        super(18);
        this.repository = repository;
        setPadding(new Insets(32, 44, 38, 44));

        Label title = new Label("История партий");
        title.getStyleClass().add("archive-title");
        Region space = new Region();
        HBox.setHgrow(space, Priority.ALWAYS);
        back.setId("back-to-game");
        back.setOnAction(event -> goBack.run());
        HBox header = new HBox(12, title, space, back);
        header.setAlignment(Pos.CENTER_LEFT);

        table.setId("game-history");
        table.getStyleClass().add("archive-table");
        table.setAccessibleText("Завершённые партии");
        table.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN);
        table.setFixedCellSize(44);
        table.getColumns().addAll(List.of(
                column("Дата и время", 196, game -> DATE.format(game.finishedAt())),
                column("Результат", 160, game -> GameView.resultLabel(game.winner())),
                column("Контроль", 112, game -> controlLabel(game.control())),
                column("Причина окончания", 310, game -> reasonLabel(game.reason()))));
        VBox.setVgrow(table, Priority.ALWAYS);

        placeholder.setId("history-placeholder");
        placeholder.getStyleClass().add("move-feedback");
        reload.setId("reload-history");
        reload.setOnAction(event -> reload());
        reload.managedProperty().bind(reload.visibleProperty());
        VBox empty = new VBox(12, placeholder, reload);
        empty.setAlignment(Pos.CENTER);
        table.setPlaceholder(empty);

        details.setId("history-details");
        details.getStyleClass().add("move-feedback");
        details.setWrapText(true);
        details.setMinHeight(USE_PREF_SIZE);
        table.getSelectionModel().selectedItemProperty().addListener((value, before, game) -> describe(game));
        describe(null);
        live.setId("history-live");
        live.getStyleClass().add("network-status");
        live.managedProperty().bind(live.textProperty().isNotEmpty());
        live.visibleProperty().bind(live.textProperty().isNotEmpty());
        sceneProperty().addListener((value, before, scene) -> {
            if (scene != null && liveGame != null) liveClock.start();
            else liveClock.stop();
        });
        getChildren().addAll(header, live, table, details);
    }

    /** Во время сетевой партии история показывает текущие часы и путь назад к доске. */
    void watch(java.util.function.Supplier<String> game) {
        liveGame = game;
        live.setText(game == null ? "" : game.get());
        if (game == null) liveClock.stop();
        else if (getScene() != null) liveClock.start();
    }

    /** Полные остатки — в строке под таблицей для выбранной партии. */
    private void describe(Summary game) {
        if (game == null) {
            details.setText("Выбери партию, чтобы увидеть остаток времени.");
        } else if (game.control() == null) {
            details.setText("Условия времени не сохранились: партия записана до версии 1.5.0.");
        } else if (!game.control().timed()) {
            details.setText("Партия без времени.");
        } else {
            details.setText("Контроль " + game.control().label() + " · осталось у белых "
                    + ClockText.format(game.whiteLeftMillis() * 1_000_000) + ", у чёрных "
                    + ClockText.format(game.blackLeftMillis() * 1_000_000) + ".");
        }
    }

    static String controlLabel(TimeControl control) {
        if (control == null) return "—";
        return control.timed() ? control.label() : "Без времени";
    }

    void reload() {
        try {
            table.getItems().setAll(repository.history());
            placeholder.setText("Заверши партию, чтобы она появилась здесь.");
            reload.setVisible(false);
        } catch (IOException | SQLException failure) {
            table.getItems().clear();
            placeholder.setText("Не удалось открыть историю партий.");
            reload.setVisible(true);
            LOG.log(System.Logger.Level.WARNING, "Не удалось загрузить историю партий", failure);
        }
    }

    void fromMenu(boolean fromMenu) {
        back.setText(fromMenu ? "В главное меню" : "К доске");
    }

    void focusBackButton() {
        back.requestFocus();
    }

    private static TableColumn<Summary, String> column(String title, double width, Function<Summary, String> text) {
        TableColumn<Summary, String> column = new TableColumn<>(title);
        column.setPrefWidth(width);
        column.setSortable(false);
        column.setReorderable(false);
        column.setCellValueFactory(cell -> new ReadOnlyStringWrapper(text.apply(cell.getValue())));
        return column;
    }

    private static String reasonLabel(EndReason reason) {
        if (reason == null) return "Причина из более новой версии";
        return switch (reason) {
            case CHECKMATE -> "Мат";
            case STALEMATE -> "Пат";
            case RESIGNATION -> "Сдача";
            case RESIGNATION_NO_MATE -> "Сдача при невозможности мата";
            case AGREEMENT -> "Соглашение игроков";
            case DEAD_POSITION -> "Мат невозможен";
            case THREEFOLD_REPETITION -> "Троекратное повторение позиции";
            case FIFTY_MOVES -> "Правило 50 ходов";
            case FIVEFOLD_REPETITION -> "Пятикратное повторение позиции";
            case SEVENTY_FIVE_MOVES -> "Правило 75 ходов";
            case TIMEOUT -> "Закончилось время";
            case TIMEOUT_NO_MATE -> "Закончилось время, мат невозможен";
        };
    }
}
