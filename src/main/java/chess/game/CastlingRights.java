package chess.game;

import chess.game.Piece.Color;
import chess.game.Piece.Type;

/** Потерянное право не восстанавливается при возвращении фигуры на исходную клетку. */
public record CastlingRights(boolean whiteShort, boolean whiteLong, boolean blackShort, boolean blackLong) {
    public static final CastlingRights ALL = new CastlingRights(true, true, true, true);
    public static final CastlingRights NONE = new CastlingRights(false, false, false, false);

    public boolean allows(Color side, boolean shortSide) {
        return side == Color.WHITE ? (shortSide ? whiteShort : whiteLong)
                : (shortSide ? blackShort : blackLong);
    }

    CastlingRights after(Move move) {
        boolean king = move.piece().type() == Type.KING;
        boolean white = !king || move.piece().color() != Color.WHITE;
        boolean black = !king || move.piece().color() != Color.BLACK;
        return new CastlingRights(
                whiteShort && white && untouched(move, 7, 0),
                whiteLong && white && untouched(move, 0, 0),
                blackShort && black && untouched(move, 7, 7),
                blackLong && black && untouched(move, 0, 7));
    }

    // Учитываем и выход ладьи, и взятие ладьи соперником на исходной клетке.
    private static boolean untouched(Move move, int column, int row) {
        Square corner = new Square(column, row);
        return !move.from().equals(corner) && !move.to().equals(corner);
    }
}
