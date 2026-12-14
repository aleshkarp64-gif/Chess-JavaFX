package chess.ui;

import chess.game.Move;
import chess.game.Square;
import javafx.animation.ParallelTransition;
import javafx.animation.TranslateTransition;
import javafx.scene.layout.StackPane;
import javafx.scene.text.Text;
import javafx.util.Duration;

import java.util.ArrayList;
import java.util.List;

/** Сдвигает только рисунок фигуры. Положение и очередь уже определены в Game. */
final class MoveAnimator {
    private final BoardView board;
    private final ParallelTransition motion = new ParallelTransition();
    private final List<Runnable> cleanup = new ArrayList<>();

    MoveAnimator(BoardView board) {
        this.board = board;
        motion.setOnFinished(event -> finish());
        board.sceneProperty().addListener((observable, previous, scene) -> {
            if (scene == null) finish();
        });
    }

    void play(Move move, boolean dragged) {
        finish();
        if (!dragged) {
            slide(move.from(), move.to());
            if (move.promotion() != null) {
                Text figure = (Text) board.cell(move.to()).getChildren().getFirst();
                String promoted = figure.getText();
                figure.setText(BoardView.pieceSymbol(move.piece()).getText());
                cleanup.add(() -> figure.setText(promoted));
            }
        }
        if (move.castling()) {
            boolean shortSide = move.to().column() == 6;
            int row = move.from().row();
            slide(new Square(shortSide ? 7 : 0, row), new Square(shortSide ? 5 : 3, row));
        }
        if (!motion.getChildren().isEmpty()) motion.playFromStart();
    }

    private void slide(Square from, Square to) {
        StackPane source = board.cell(from);
        StackPane dest = board.cell(to);
        translate(dest, source.getLayoutX() - dest.getLayoutX(), source.getLayoutY() - dest.getLayoutY(), 180);
    }

    void returnPiece(Square origin, double x, double y) {
        finish();
        translate(board.cell(origin), x, y, 110);
        motion.playFromStart();
    }

    private void translate(StackPane cell, double x, double y, int millis) {
        var figure = cell.getChildren().getFirst();
        cell.setViewOrder(-1);
        figure.setTranslateX(x);
        figure.setTranslateY(y);
        var animation = new TranslateTransition(Duration.millis(millis), figure);
        animation.setToX(0);
        animation.setToY(0);
        motion.getChildren().add(animation);
        cleanup.add(() -> {
            figure.setTranslateX(0);
            figure.setTranslateY(0);
            cell.setViewOrder(0);
        });
    }

    void finish() {
        motion.stop();
        cleanup.forEach(Runnable::run);
        cleanup.clear();
        motion.getChildren().clear();
    }
}
