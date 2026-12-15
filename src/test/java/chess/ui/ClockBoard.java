package chess.ui;

import chess.game.CompletedGame;
import chess.game.Game;
import chess.game.Move;
import chess.game.Piece;
import chess.game.TimeControl;
import chess.game.TimeSource;
import chess.net.Match;
import javafx.scene.Scene;
import javafx.scene.layout.Pane;
import javafx.scene.layout.StackPane;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

/** Доска за одним ПК с ручными часами. Время двигается только из теста. */
public final class ClockBoard implements TimeSource {
    private final AtomicLong now = new AtomicLong();
    public final List<CompletedGame> results = new ArrayList<>();
    public final List<Move> sounds = new ArrayList<>();
    public int warnings;
    public int newGames;
    public int rematches;
    public final Match match;
    public final GameView view;
    private final GameSettings settings = new GameSettings();

    public ClockBoard(TimeControl control, Piece.Color bottom) {
        this(new Game(), control, bottom);
    }

    public ClockBoard(Game game, TimeControl control, Piece.Color bottom) {
        match = new Match(game, control, this);
        settings.animation.set(false);
        view = new GameView(match, null, bottom, new GameView.Hooks(results::add, null, () -> {}, null,
                sounds::add, () -> warnings++, () -> newGames++, () -> rematches++), settings);
    }

    @Override
    public long nanos() {
        return now.get();
    }

    public void ms(long millis) {
        now.addAndGet(millis * 1_000_000);
    }

    public void begin() {
        view.begin();
    }

    public void refresh() {
        view.afterAction();
    }

    public void pause() {
        view.pauseForLeaving();
    }

    public void mute() {
        settings.sound.set(false);
    }

    public Scene scene() {
        Scene scene = new Scene(view, 904, 652);
        scene.getStylesheets().add(GameView.class.getResource("/board.css").toExternalForm());
        scene.getRoot().applyCss();
        scene.getRoot().layout();
        return scene;
    }

    /** Полоса игрока в худшем случае: длинный ник, много взятых фигур, перевес и долгое время. */
    public static Pane crowdedBar(String name, String rating, List<Move> moves, int difference, long clock) {
        var bar = new CapturedPiecesView(Piece.Color.WHITE, name, rating);
        bar.showCaptures(new GameSettings().captures);
        bar.clock.setVisible(true);
        bar.refresh(moves, difference, true);
        bar.clock.show(clock, true, false);
        var root = new StackPane(bar);
        root.setPrefWidth(512);
        var scene = new Scene(root, 512, 38);
        scene.getStylesheets().add(GameView.class.getResource("/board.css").toExternalForm());
        root.applyCss();
        root.layout();
        return bar;
    }
}
