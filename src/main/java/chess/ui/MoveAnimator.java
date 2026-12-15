package chess.ui;

import chess.game.Move;
import chess.game.Square;
import javafx.animation.FadeTransition;
import javafx.animation.Interpolator;
import javafx.animation.PauseTransition;
import javafx.animation.ParallelTransition;
import javafx.animation.TranslateTransition;
import javafx.scene.layout.StackPane;
import javafx.scene.text.Text;
import javafx.util.Duration;

import java.util.ArrayList;
import java.util.List;

/** Сдвигает только рисунок фигуры. Положение и очередь уже определены в Game. */
final class MoveAnimator {
    private static final Interpolator GLIDE = Interpolator.ofSpline(0.30, 0.08, 0.32, 1.0);
    private final BoardView board;
    private final ParallelTransition motion = new ParallelTransition();
    private Runnable impact;
    private final List<Runnable> cleanup = new ArrayList<>();

    MoveAnimator(BoardView board) {
        this.board = board;
        motion.setOnFinished(event -> complete());
        board.sceneProperty().addListener((observable, previous, scene) -> {
            if (scene == null) finish();
        });
    }

    static int duration(Move move) {
        double distance = Math.hypot(move.to().column() - move.from().column(), move.to().row() - move.from().row());
        return 300 + (int) Math.min(120, 22 * (distance - 1));
    }

    void play(Move move, boolean dragged, Runnable sound) {
        finish();
        if (!dragged) {
            int millis = duration(move);
            slide(move.from(), move.to(), millis);
            if (move.captured() != null) fadeVictim(move, millis);
            // Второй удар при взятии совпадает с приземлением.
            impact = sound;
            var cue = new PauseTransition(Duration.millis(millis - (move.captured() == null ? 55 : 130)));
            cue.setOnFinished(event -> playImpact());
            motion.getChildren().add(cue);
            if (move.promotion() != null) {
                Text figure = (Text) board.cell(move.to()).getChildren().getFirst();
                String promoted = figure.getText();
                figure.setText(BoardView.pieceSymbol(move.piece()).getText());
                cleanup.add(() -> figure.setText(promoted));
            }
        } else {
            sound.run();
        }
        if (move.castling()) {
            boolean shortSide = move.to().column() == 6;
            int row = move.from().row();
            slide(new Square(shortSide ? 7 : 0, row), new Square(shortSide ? 5 : 3, row), duration(move));
        }
        if (!motion.getChildren().isEmpty()) motion.playFromStart();
    }

    private void fadeVictim(Move move, int millis) {
        Square at = move.enPassant() ? new Square(move.to().column(), move.from().row()) : move.to();
        StackPane cell = board.cell(at);
        var victim = BoardView.pieceSymbol(move.captured());
        victim.setViewOrder(1);
        victim.getStyleClass().add("captured");
        cell.getChildren().add(victim);
        var fade = new FadeTransition(Duration.millis(90), victim);
        fade.setDelay(Duration.millis(millis * 0.40));
        fade.setToValue(0);
        motion.getChildren().add(fade);
        cleanup.add(() -> cell.getChildren().remove(victim));
    }

    private void playImpact() {
        if (impact == null) return;
        Runnable sound = impact;
        impact = null;
        sound.run();
    }

    void complete() {
        playImpact();
        finish();
    }

    private void slide(Square from, Square to, int millis) {
        StackPane source = board.cell(from);
        StackPane dest = board.cell(to);
        translate(dest, source.getLayoutX() - dest.getLayoutX(), source.getLayoutY() - dest.getLayoutY(), millis);
    }

    void returnPiece(Square origin, double x, double y) {
        finish();
        translate(board.cell(origin), x, y, 190);
        motion.playFromStart();
    }

    private void translate(StackPane cell, double x, double y, int millis) {
        var figure = cell.getChildren().getFirst();
        cell.setViewOrder(-1);
        figure.setCache(true);
        figure.setCacheHint(javafx.scene.CacheHint.SPEED);
        figure.setTranslateX(x);
        figure.setTranslateY(y);
        var animation = new TranslateTransition(Duration.millis(millis), figure);
        animation.setInterpolator(GLIDE);
        animation.setToX(0);
        animation.setToY(0);
        motion.getChildren().add(animation);
        cleanup.add(() -> {
            figure.setCache(false);
            figure.setTranslateX(0);
            figure.setTranslateY(0);
            cell.setViewOrder(0);
        });
    }

    void finish() {
        impact = null;
        motion.stop();
        cleanup.forEach(Runnable::run);
        cleanup.clear();
        motion.getChildren().clear();
    }
}
