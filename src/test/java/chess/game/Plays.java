package chess.game;

import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

final class Plays {
    private Plays() {}

    /** Читает расстановку FEN от восьмого ряда к первому. Заглавные буквы — белые. */
    static Board board(String placement) {
        Map<Square, Piece> pieces = new HashMap<>();
        String[] rows = placement.split("/");
        assertEquals(8, rows.length);
        for (int index = 0; index < 8; index++) {
            int column = 0;
            for (char symbol : rows[index].toCharArray()) {
                if (Character.isDigit(symbol)) {
                    column += symbol - '0';
                } else {
                    Piece.Color color = Character.isUpperCase(symbol) ? Piece.Color.WHITE : Piece.Color.BLACK;
                    Piece.Type type = switch (Character.toLowerCase(symbol)) {
                        case 'k' -> Piece.Type.KING;
                        case 'q' -> Piece.Type.QUEEN;
                        case 'r' -> Piece.Type.ROOK;
                        case 'b' -> Piece.Type.BISHOP;
                        case 'n' -> Piece.Type.KNIGHT;
                        case 'p' -> Piece.Type.PAWN;
                        default -> throw new IllegalArgumentException(placement);
                    };
                    pieces.put(new Square(column++, 7 - index), new Piece(color, type));
                }
            }
            assertEquals(8, column);
        }
        return Board.setup(pieces);
    }

    static Game game(String placement, Piece.Color turn) {
        return new Game(new Position(board(placement), turn));
    }

    static Square sq(String name) {
        return Square.fromAddress(name);
    }

    static Game.MoveResult attempt(Game game, String move) {
        return game.tryMove(sq(move.substring(0, 2)), sq(move.substring(2)));
    }

    static void play(Game game, String line) {
        for (String move : line.split(" ")) {
            assertEquals(Game.MoveResult.MOVED, attempt(game, move), move);
        }
    }
}
