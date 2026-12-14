package chess.game;

import chess.game.Piece.Color;
import chess.game.Piece.Type;

/** enPassant — клетка, которую пешка пересекла на предыдущем двойном шаге, иначе null. */
public record Position(Board board, Color turn, CastlingRights rights, Square enPassant) {
    public Position(Board board, Color turn) {
        this(board, turn, CastlingRights.NONE, null);
    }

    public static Position initial() {
        return new Position(Board.startingPosition(), Color.WHITE, CastlingRights.ALL, null);
    }

    public Position after(Move move) {
        Square target = null;
        if (move.piece().type() == Type.PAWN && Math.abs(move.to().row() - move.from().row()) == 2) {
            target = new Square(move.from().column(), move.from().row() + turn.forward());
        }
        return new Position(board.after(move), turn.opposite(), rights.after(move), target);
    }
}
