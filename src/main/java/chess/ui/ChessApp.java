package chess.ui;

import chess.game.CompletedGame;
import chess.game.Piece.Color;
import chess.game.TimeControl;
import chess.game.TimeSource;
import chess.net.Match;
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
import java.security.SecureRandom;
import java.sql.SQLException;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Objects;

/** Открывает доску и историю в одном окне и хранит итоги до успешной записи. */
public final class ChessApp extends Application {
    private static final System.Logger LOG = System.getLogger(ChessApp.class.getName());

    private final Deque<CompletedGame> pending = new ArrayDeque<>();
    private final StackPane window = new StackPane();
    private final SecureRandom random = new SecureRandom();
    private GameRepository repository;
    private GameView gameView;
    private GameView localView;
    private Color localBottom = Color.WHITE;
    private HistoryView historyView;
    private GameSetupView setup;
    private LanLobby lobby;
    private ClubView club;
    private MainMenu menu;
    private boolean historyFromMenu;
    private final SoundPlayer sounds = new SoundPlayer();
    private Stage stage;

    @Override
    public void start(Stage stage) {
        this.stage = stage;
        repository = new GameRepository(databasePath());
        menu = new MainMenu(window, databasePath().toAbsolutePath().resolveSibling("settings.properties"),
                this::openLocal, () -> openLocalSetup(false), this::openLobby, this::openClub, this::openHistory,
                () -> stage.fireEvent(new WindowEvent(stage, WindowEvent.WINDOW_CLOSE_REQUEST)));
        setup = new GameSetupView();
        lobby = new LanLobby(this::startLanGame, this::updateGame, this::leaveLobby,
                () -> new GameSetupView.Choice(menu.options.lastControl(), menu.options.lastColor()),
                choice -> menu.options.remember(choice.control(), choice.color()));
        club = new ClubView(databasePath().resolveSibling("club.sqlite"), this::startLanGame,
                this::updateGame, this::leaveLobby, menu::clubCaption,
                () -> new GameSetupView.Choice(menu.options.lastControl(), menu.options.lastColor()),
                choice -> menu.options.remember(choice.control(), choice.color()));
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
            if (gameView != null) gameView.settlePosition();
            if (!pending.isEmpty() && !confirmExit(stage)) {
                event.consume();
            }
        });
        stage.setOnHidden(event -> {
            sounds.close();
            lobby.close();
            club.close();
            if (localView != null) localView.dispose();
            if (gameView != null) gameView.dispose();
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

    private void updateGame() {
        if (gameView == null) return;
        gameView.afterAction();
        // Сетевая партия закончилась, пока открыта история: возвращаем к итогу.
        if (gameView != localView && gameView.finished() && window.getChildren().contains(historyView)
                && !historyFromMenu) {
            returnToGame();
        }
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
        if (gameView != null) gameView.showSaveWarning(!pending.isEmpty());
    }

    private void openHistory() {
        historyFromMenu = window.getChildren().contains(menu);
        // За одним ПК уход с активной доски ставит партию на паузу. Сетевые часы идут.
        if (!historyFromMenu && gameView == localView && localView != null) localView.pauseForLeaving();
        historyView.fromMenu(historyFromMenu);
        GameView network = !historyFromMenu && gameView != null && gameView != localView && !gameView.finished()
                ? gameView : null;
        historyView.watch(network == null ? null : network::liveSummary);
        window.getChildren().setAll(historyView);
        historyView.reload();
        historyView.focusBackButton();
    }

    private void returnToGame() {
        if (historyFromMenu || gameView == null) {
            leaveLobby();
            return;
        }
        window.getChildren().setAll(gameView);
        gameView.focusHistoryButton();
    }

    private boolean localActive() {
        return localView != null && localView.active();
    }

    /** «Игра за одним компьютером» или «Продолжить партию на этом ПК». */
    private void openLocal() {
        if (localActive()) showLocal();
        else openLocalSetup(false);
    }

    private void showLocal() {
        gameView = localView;
        gameView.showSaveWarning(!pending.isEmpty());
        stage.setTitle("Шахматы");
        window.getChildren().setAll(gameView);
        gameView.focusHistoryButton();
    }

    /** Экран подготовки. Старая партия стоит на паузе, пока замену не подтвердят. */
    private void openLocalSetup(boolean fromBoard) {
        if (localView != null) localView.pauseForLeaving();
        var initial = new GameSetupView.Choice(menu.options.lastControl(), menu.options.lastColor());
        setup.edit(GameSetupView.Mode.LOCAL, "За одним компьютером", initial, choice -> {
            menu.options.remember(choice.control(), choice.color());
            startLocal(choice.control(), choice.color().resolve(random));
        }, fromBoard && localView != null ? this::showLocal : this::leaveLobby, this::localActive);
        window.getChildren().setAll(setup);
    }

    private void startLocal(TimeControl control, Color bottom) {
        if (localView != null) localView.dispose();
        localBottom = bottom;
        localView = new GameView(new Match(control, TimeSource.SYSTEM), null, bottom, new GameView.Hooks(
                this::onCompleted, this::openHistory, this::savePending, this::leaveLobby, sounds::play,
                sounds::warn, () -> openLocalSetup(true), this::rematchLocal), menu.options);
        showLocal();
        localView.begin();
    }

    /** Реванш за одним ПК: прежнее время, цвета меняются местами. */
    private void rematchLocal() {
        startLocal(localView.match().control(), localBottom.opposite());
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
        if (gameView != null && gameView != localView) gameView.dispose();
        gameView = localView;
        openClub();
    }

    private void startLanGame(LanGame lan) {
        if (gameView != null && gameView != localView) gameView.dispose();
        gameView = new GameView(lan.match(), lan, lan.player, new GameView.Hooks(this::onCompleted,
                this::openHistory, this::savePending, lan.rated() ? this::leaveClubGame : this::leaveLobby,
                sounds::play, sounds::warn, null, null), menu.options);
        gameView.showSaveWarning(!pending.isEmpty());
        stage.setTitle(lan.player == Color.WHITE ? "Шахматы · Белые" : "Шахматы · Чёрные");
        window.getChildren().setAll(gameView);
    }

    private void leaveLobby() {
        if (gameView == localView && localView != null) localView.pauseForLeaving();
        lobby.close();
        if (gameView != null && gameView != localView) gameView.dispose();
        gameView = localView;
        if (gameView != null) gameView.showSaveWarning(!pending.isEmpty());
        stage.setTitle("Шахматы");
        window.getChildren().setAll(menu);
        menu.resume(localActive());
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
