package chess.ui;

import chess.game.Move;
import chess.game.Piece;
import javafx.css.PseudoClass;
import javafx.geometry.Pos;
import javafx.scene.control.Label;
import javafx.scene.control.OverrunStyle;
import javafx.scene.control.Tooltip;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.shape.Circle;

import java.util.Comparator;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * Полоса игрока: цвет, имя и Elo слева, взятые фигуры и перевес по центру, часы справа.
 * При нехватке места сначала сокращается имя (многоточие), часы не сжимаются.
 */
final class CapturedPiecesView extends HBox {
    /** Начиная с трёх одинаковых фигур показываем одну со счётчиком, например «♟×6». */
    static final int GROUP_FROM = 3;
    private final Piece.Color side;
    private final HBox taken = new HBox(-3);
    private final Label lead = new Label();
    final ClockView clock;
    private int renderedMoves = -1;

    CapturedPiecesView(Piece.Color side, String name) {
        this(side, name, null);
    }

    CapturedPiecesView(Piece.Color side, String name, String rating) {
        super(8);
        this.side = side;
        String key = side == Piece.Color.WHITE ? "white" : "black";
        setId(key + "-player");
        setAlignment(Pos.CENTER_LEFT);
        setMaxWidth(512);
        setPrefHeight(38);
        setMinHeight(38);
        var stone = new Circle(7);
        stone.getStyleClass().add("stone-" + key);
        var player = new Label(name);
        player.setId(key + "-name");
        player.setTextOverrun(OverrunStyle.ELLIPSIS);
        player.setMinWidth(36);
        player.setMaxWidth(190);
        player.setTooltip(new Tooltip(name));
        player.getStyleClass().add("player-name");
        HBox.setHgrow(player, Priority.SOMETIMES);
        getChildren().addAll(stone, player);
        if (rating != null) {
            var elo = new Label(rating);
            elo.setId(key + "-rating");
            elo.getStyleClass().add("player-rating");
            elo.setMinWidth(USE_PREF_SIZE);
            getChildren().add(elo);
        }
        taken.setId(key + "-taken");
        taken.setAlignment(Pos.CENTER_RIGHT);
        taken.setMinWidth(USE_PREF_SIZE);
        Region before = new Region();
        Region after = new Region();
        HBox.setHgrow(before, Priority.ALWAYS);
        HBox.setHgrow(after, Priority.ALWAYS);
        lead.setId(key + "-lead");
        lead.getStyleClass().add("material-lead");
        lead.setMinWidth(USE_PREF_SIZE);
        lead.managedProperty().bind(lead.visibleProperty());
        clock = new ClockView(side);
        clock.managedProperty().bind(clock.visibleProperty());
        clock.setVisible(false);
        getChildren().addAll(before, taken, lead, after, clock);
    }

    void showCaptures(javafx.beans.property.BooleanProperty show) {
        taken.visibleProperty().bind(show);
        taken.managedProperty().bind(show);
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
        Map<Piece.Type, Integer> counts = new EnumMap<>(Piece.Type.class);
        for (Piece piece : captures) counts.merge(piece.type(), 1, Integer::sum);
        Piece.Type grouped = null;
        for (Piece piece : captures) {
            int count = counts.get(piece.type());
            if (count >= GROUP_FROM) {
                if (piece.type() == grouped) continue;
                grouped = piece.type();
                taken.getChildren().add(trophy(piece));
                Label times = new Label("×" + count);
                times.getStyleClass().add("trophy-count");
                times.setMinWidth(USE_PREF_SIZE);
                taken.getChildren().add(times);
            } else {
                taken.getChildren().add(trophy(piece));
            }
        }
        String names = String.join(", ", captures.stream().map(BoardView::pieceName).toList());
        taken.setAccessibleText(captures.isEmpty() ? "Взятых фигур нет" : "Взяты " + names);
        int balance = side == Piece.Color.WHITE ? difference : -difference;
        lead.setAccessibleText("Перевес по материалу " + balance);
        lead.setText(balance > 0 ? "+" + balance : "");
    }

    private static javafx.scene.text.Text trophy(Piece piece) {
        var symbol = BoardView.pieceSymbol(piece);
        symbol.getStyleClass().add("trophy");
        symbol.setAccessibleText(BoardView.pieceName(piece));
        return symbol;
    }
}
