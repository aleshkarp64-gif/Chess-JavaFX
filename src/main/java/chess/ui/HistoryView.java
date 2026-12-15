package chess.ui;

import chess.game.EndReason;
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
                column("Дата и время", 200, game -> DATE.format(game.finishedAt())),
                column("Результат", 188, game -> GameView.resultLabel(game.winner())),
                column("Причина окончания", 390, game -> reasonLabel(game.reason()))));
        VBox.setVgrow(table, Priority.ALWAYS);

        placeholder.setId("history-placeholder");
        placeholder.getStyleClass().add("move-feedback");
        reload.setId("reload-history");
        reload.setOnAction(event -> reload());
        reload.managedProperty().bind(reload.visibleProperty());
        VBox empty = new VBox(12, placeholder, reload);
        empty.setAlignment(Pos.CENTER);
        table.setPlaceholder(empty);

        getChildren().addAll(header, table);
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
