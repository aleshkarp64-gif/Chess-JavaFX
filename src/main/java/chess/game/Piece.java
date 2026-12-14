package chess.game;

/** Шахматная фигура с цветом и типом. */
public record Piece(Color color, Type type) {
    public enum Color {
        WHITE, BLACK;

        public Color opposite() {
            return this == WHITE ? BLACK : WHITE;
        }

        public int forward() {
            return this == WHITE ? 1 : -1;
        }
    }

    public enum Type {
        KING, QUEEN, ROOK, BISHOP, KNIGHT, PAWN
    }
}
