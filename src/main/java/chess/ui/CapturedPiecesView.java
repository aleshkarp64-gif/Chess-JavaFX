package chess.ui;

import chess.game.Move;
import chess.game.Piece;
import javafx.css.PseudoClass;
import javafx.geometry.Pos;
import javafx.scene.control.Label;
import javafx.scene.control.Tooltip;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.shape.Circle;

import java.util.Comparator;
import java.util.List;

/** Полоса игрока. В ней показаны взятые им фигуры соперника. */
final class CapturedPiecesView extends HBox {
    private final Piece.Color side;
    private final HBox taken = new HBox(-3);
    private final Label lead = new Label();
    private int renderedMoves = -1;

    CapturedPiecesView(Piece.Color side, String name) {
        super(10);
        this.side = side;
        String key = side == Piece.Color.WHITE ? "white" : "black";
        setId(key + "-player");
        setAlignment(Pos.CENTER_LEFT);
        setMaxWidth(512);
        setPrefHeight(38);
        var stone = new Circle(7);
        stone.getStyleClass().add("stone-" + key);
        var player = new Label(name);
        player.setMaxWidth(200);
        player.setTooltip(new Tooltip(name));
        player.getStyleClass().add("player-name");
        taken.setId(key + "-taken");
        taken.setAlignment(Pos.CENTER_RIGHT);
        HBox.setHgrow(taken, Priority.ALWAYS);
        lead.setId(key + "-lead");
        lead.getStyleClass().add("material-lead");
        lead.managedProperty().bind(lead.visibleProperty());
        getChildren().addAll(stone, player, taken, lead);
    }

    void showCaptures(javafx.beans.property.BooleanProperty show) {
        taken.visibleProperty().bind(show);
        lead.visibleProperty().bind(show.and(lead.textProperty().isNotEmpty()));
    }

    void refresh(List<Move> moves, int difference, boolean active) {
        pseudoClassStateChanged(PseudoClass.getPseudoClass("active"), active);
        if (renderedMoves == moves.size()) return;
        boolean unchanged = moves.size() == renderedMoves + 1 && !moves.isEmpty()
                && moves.getLast().captured() == null && moves.getLast().promotion() == null;
        renderedMoves = moves.size();
        if (unchanged) return;
        taken.getChildren().clear();
        var captures = moves.stream().filter(m -> m.piece().color() == side && m.captured() != null)
                .map(Move::captured).sorted(Comparator.comparing(Piece::type).reversed()).toList();
        for (Piece piece : captures) {
            var symbol = BoardView.pieceSymbol(piece);
            symbol.getStyleClass().add("trophy");
            symbol.setAccessibleText(BoardView.pieceName(piece));
            taken.getChildren().add(symbol);
        }
        String names = String.join(", ", captures.stream().map(BoardView::pieceName).toList());
        taken.setAccessibleText(captures.isEmpty() ? "Взятых фигур нет" : "Взяты " + names);
        int balance = side == Piece.Color.WHITE ? difference : -difference;
        lead.setAccessibleText("Перевес по материалу " + balance);
        lead.setText(balance > 0 ? "+" + balance : "");
    }
}
