package chess.game;

/** Стоимость фигур, оставшихся на доске. Знак плюс означает перевес белых. */
public final class MaterialBalance {
    private MaterialBalance() {}

    public static int difference(Board board) {
        int difference = 0;
        for (Square square : Square.ALL) {
            Piece piece = board.pieceAt(square);
            if (piece == null) continue;
            int value = switch (piece.type()) {
                case KING -> 0;
                case PAWN -> 1;
                case BISHOP, KNIGHT -> 3;
                case ROOK -> 5;
                case QUEEN -> 9;
            };
            difference += piece.color() == Piece.Color.WHITE ? value : -value;
        }
        return difference;
    }
}
