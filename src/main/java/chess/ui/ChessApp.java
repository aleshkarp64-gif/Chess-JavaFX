package chess.ui;

import chess.game.CompletedGame;
import chess.game.Game;
import chess.game.Piece.Color;
import chess.storage.GameRepository;
import javafx.application.Application;
import javafx.geometry.Rectangle2D;
import javafx.scene.Group;
import javafx.scene.Scene;
import javafx.scene.control.Alert;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.layout.StackPane;
import javafx.stage.Screen;
import javafx.stage.Stage;
import javafx.stage.WindowEvent;

import java.io.IOException;
import java.nio.file.Path;
import java.sql.SQLException;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Objects;

/** Открывает доску и историю в одном окне и хранит итоги до успешной записи. */
public final class ChessApp extends Application {
    private static final System.Logger LOG = System.getLogger(ChessApp.class.getName());

    private final Deque<CompletedGame> pending = new ArrayDeque<>();
    private final StackPane window = new StackPane();
    private GameRepository repository;
    private GameView gameView;
    private GameView localGame;
    private HistoryView historyView;
    private LanLobby lobby;
    private ClubView club;
    private MainMenu menu;
    private boolean historyFromMenu;
    private final SoundPlayer sounds = new SoundPlayer();
    private final Game local = new Game();
    private Stage stage;

    @Override
    public void start(Stage stage) {
        this.stage = stage;
        repository = new GameRepository(databasePath());
        menu = new MainMenu(window, databasePath().toAbsolutePath().resolveSibling("settings.properties"),
                this::openLocal, this::openLobby, this::openClub, this::openHistory,
                () -> stage.fireEvent(new WindowEvent(stage, WindowEvent.WINDOW_CLOSE_REQUEST)));
        localGame = new GameView(local, null, this::onCompleted, this::openHistory, this::savePending,
                this::leaveLobby, sounds::play, menu.options);
        gameView = localGame;
        lobby = new LanLobby(this::startLanGame, () -> gameView.afterAction(), this::leaveLobby);
        club = new ClubView(databasePath().resolveSibling("club.sqlite"), this::startLanGame,
                () -> gameView.afterAction(), this::leaveLobby, menu::clubCaption);
        historyView = new HistoryView(repository, this::returnToGame);
        window.getChildren().setAll(menu);
        window.getStyleClass().add("board-window");

        // На небольших экранах и при крупном масштабе Windows все кнопки остаются видны.
        Rectangle2D area = Screen.getPrimary().getVisualBounds();
        double scale = Math.min(1, Math.min((area.getWidth() - 32) / 904, (area.getHeight() - 64) / 652));
        window.setPrefSize(904, 652);
        // При выходе фигуры за край Group не должен менять размер и сдвигать всю сцену.
        window.setClip(new javafx.scene.shape.Rectangle(904, 652));
        window.setScaleX(scale);
        window.setScaleY(scale);
        Scene scene = new Scene(new StackPane(new Group(window)), 904 * scale, 652 * scale);
        scene.getStylesheets().add(Objects.requireNonNull(
                ChessApp.class.getResource("/board.css"), "Missing board.css").toExternalForm());

        stage.setTitle("Шахматы");
        stage.setScene(scene);
        stage.setResizable(false);
        stage.setOnCloseRequest(event -> {
            gameView.settlePosition();
            if (!pending.isEmpty() && !confirmExit(stage)) {
                event.consume();
            }
        });
        stage.setOnHidden(event -> {
            sounds.close();
            lobby.close();
            club.close();
        });
        stage.show();
    }

    private static Path databasePath() {
        String override = System.getProperty("chess.database");
        if (override != null && !override.isBlank()) {
            return Path.of(override);
        }
        String localAppData = System.getenv("LOCALAPPDATA");
        return localAppData == null || localAppData.isBlank()
                ? Path.of(System.getProperty("user.home"), ".chess", "history.sqlite")
                : Path.of(localAppData, "Chess", "history.sqlite");
    }

    private void onCompleted(CompletedGame game) {
        pending.addLast(game);
        savePending();
    }

    private void savePending() {
        try {
            while (!pending.isEmpty()) {
                repository.save(pending.getFirst());
                pending.removeFirst();
            }
        } catch (IOException | SQLException failure) {
            LOG.log(System.Logger.Level.WARNING, "Не удалось сохранить партию", failure);
        }
        gameView.showSaveWarning(!pending.isEmpty());
    }

    private void openHistory() {
        historyFromMenu = window.getChildren().contains(menu);
        historyView.fromMenu(historyFromMenu);
        window.getChildren().setAll(historyView);
        historyView.reload();
        historyView.focusBackButton();
    }

    private void returnToGame() {
        if (historyFromMenu) {
            leaveLobby();
            return;
        }
        window.getChildren().setAll(gameView);
        gameView.focusHistoryButton();
    }

    private void openLocal() {
        gameView = localGame;
        gameView.showSaveWarning(!pending.isEmpty());
        window.getChildren().setAll(gameView);
    }

    private void openLobby() {
        lobby.showMenu();
        window.getChildren().setAll(lobby);
    }

    private void openClub() {
        stage.setTitle("Шахматы · Клуб");
        window.getChildren().setAll(club);
        club.open();
    }

    private void leaveClubGame() {
        club.leaveGame();
        gameView = localGame;
        openClub();
    }

    private void startLanGame(LanGame lan) {
        gameView = new GameView(lan.game, lan, this::onCompleted, this::openHistory, this::savePending,
                lan.rated() ? this::leaveClubGame : this::leaveLobby, sounds::play, menu.options);
        gameView.showSaveWarning(!pending.isEmpty());
        stage.setTitle(lan.player == Color.WHITE ? "Шахматы · Белые" : "Шахматы · Чёрные");
        window.getChildren().setAll(gameView);
    }

    private void leaveLobby() {
        lobby.close();
        gameView = localGame;
        gameView.showSaveWarning(!pending.isEmpty());
        stage.setTitle("Шахматы");
        window.getChildren().setAll(menu);
        menu.resume(!local.finished() && !local.moves().isEmpty());
    }

    private boolean confirmExit(Stage stage) {
        ButtonType exit = new ButtonType("Выйти без сохранения", ButtonBar.ButtonData.OTHER);
        ButtonType stay = new ButtonType("Остаться", ButtonBar.ButtonData.CANCEL_CLOSE);
        Alert alert = new Alert(Alert.AlertType.WARNING,
                "В игре остались несохранённые результаты.", exit, stay);
        alert.initOwner(stage);
        alert.setTitle("Выход из игры");
        alert.setHeaderText(null);
        return alert.showAndWait().filter(exit::equals).isPresent();
    }

    public static void main(String[] args) {
        launch(args);
    }
}
