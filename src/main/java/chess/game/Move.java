package chess.game;

import chess.game.Piece.Type;

/** Один полуход. Для взятия на проходе captured хранит пешку с соседней клетки. */
public record Move(Square from, Square to, Piece piece, Piece captured, Type promotion, boolean enPassant) {
    public Move(Square from, Square to, Piece piece, Piece captured) {
        this(from, to, piece, captured, null, false);
    }

    public boolean castling() {
        return piece.type() == Type.KING && Math.abs(to.column() - from.column()) == 2;
    }
}
