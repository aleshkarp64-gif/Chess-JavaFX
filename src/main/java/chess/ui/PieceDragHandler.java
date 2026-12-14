package chess.ui;

import chess.game.Square;
import javafx.css.PseudoClass;
import javafx.geometry.Point2D;
import javafx.scene.Node;
import javafx.scene.input.KeyCode;
import javafx.scene.input.MouseButton;
import javafx.scene.input.MouseEvent;
import javafx.scene.layout.StackPane;

/** Один жест заканчивается либо кликом, либо переносом. Доску меняет только Game. */
final class PieceDragHandler {
    private static final PseudoClass TARGET = PseudoClass.getPseudoClass("drop-target");
    private final BoardView board;
    private final GameView view;
    private Square origin;
    private Square target;
    private Point2D start;
    private Node moving;

    PieceDragHandler(BoardView board, GameView view) {
        this.board = board;
        this.view = view;
        board.sceneProperty().addListener((observable, oldScene, scene) -> {
            if (scene == null) cancel();
        });
    }

    void install(StackPane cell, Square address) {
        cell.setOnMousePressed(event -> {
            if (event.getButton() != MouseButton.PRIMARY) return;
            cancel();
            board.animator.finish();
            cell.requestFocus();
            origin = address;
            start = point(event);
        });
        cell.setOnMouseDragged(event -> {
            if (origin == null || !event.isPrimaryButtonDown()) return;
            Point2D cursor = point(event);
            if (moving == null) {
                if (start.distance(cursor) < 5 || !view.startDrag(origin)) return;
                moving = cell.getChildren().getFirst();
                cell.setViewOrder(-1);
            }
            moving.setTranslateX(cursor.getX() - cell.getLayoutX() - cell.getWidth() / 2);
            moving.setTranslateY(cursor.getY() - cell.getLayoutY() - cell.getHeight() / 2);
            highlight(squareAt(cursor));
        });
        cell.setOnMouseReleased(event -> {
            if (origin == null || event.getButton() != MouseButton.PRIMARY) return;
            Square end = squareAt(point(event));
            boolean dragged = moving != null;
            double x = dragged ? moving.getTranslateX() : 0;
            double y = dragged ? moving.getTranslateY() : 0;
            cancel();
            if (dragged) {
                if (!view.drop(address, end) && view.animateMoves()) {
                    board.animator.returnPiece(address, x, y);
                }
            } else if (address.equals(end)) {
                view.selectOrMove(address);
            }
        });
        cell.setOnKeyPressed(event -> {
            if (event.getCode() == KeyCode.ESCAPE && origin != null) {
                boolean active = moving != null;
                cancel();
                if (active) view.drop(address, null);
                event.consume();
            } else if (event.getCode() == KeyCode.ENTER || event.getCode() == KeyCode.SPACE) {
                cancel();
                board.animator.finish();
                view.selectOrMove(address);
                event.consume();
            }
        });
    }

    private Point2D point(MouseEvent event) {
        return board.sceneToLocal(event.getSceneX(), event.getSceneY());
    }

    private Square squareAt(Point2D point) {
        // Реальные границы учитывают поля координат, масштаб окна и поворот за чёрных.
        for (Square address : Square.ALL) {
            if (board.cell(address).getLayoutBounds().contains(board.cell(address).parentToLocal(point))) {
                return address;
            }
        }
        return null;
    }

    private void highlight(Square address) {
        if (target != null) board.cell(target).pseudoClassStateChanged(TARGET, false);
        target = address;
        if (target != null) board.cell(target).pseudoClassStateChanged(TARGET, true);
    }

    void cancel() {
        highlight(null);
        if (moving != null) {
            moving.setTranslateX(0);
            moving.setTranslateY(0);
            board.cell(origin).setViewOrder(0);
            moving = null;
        }
        origin = null;
    }
}
