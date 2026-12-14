package chess.game;

import chess.game.Piece.Color;
import chess.game.Piece.Type;

import java.util.Map;

/** Хранит фигуры на 64 клетках шахматной доски. */
public final class Board {
    public static final String FILES = "abcdefgh";
    public static final int SIZE = FILES.length();

    private static final Type[] BACK_RANK = {
        Type.ROOK, Type.KNIGHT, Type.BISHOP, Type.QUEEN,
        Type.KING, Type.BISHOP, Type.KNIGHT, Type.ROOK
    };

    private final Piece[][] cells = new Piece[SIZE][SIZE];

    private Board() {
    }

    /** Подготовленная расстановка для разбора отдельных позиций. */
    static Board setup(Map<Square, Piece> pieces) {
        Board board = new Board();
        pieces.forEach((square, piece) -> board.cells[square.row()][square.column()] = piece);
        return board;
    }

    /** Создаёт новую доску со стандартной начальной расстановкой. */
    public static Board startingPosition() {
        Board board = new Board();
        board.placeStartingSide(Color.WHITE, 1, 2);
        board.placeStartingSide(Color.BLACK, 8, 7);
        return board;
    }

    /**
     * Возвращает фигуру по адресу вроде {@code e2} или {@code null}, если клетка пуста.
     *
     * @throws IllegalArgumentException если адрес выходит за пределы {@code a1}–{@code h8}
     *                                  или записан в другом формате
     */
    public Piece pieceAt(String square) {
        Square coordinates = Square.fromAddress(square);
        return pieceAt(coordinates.column(), coordinates.row());
    }

    /** Возвращает содержимое клетки по индексам массива. */
    public Piece pieceAt(int column, int row) {
        return cells[row][column];
    }

    public Piece pieceAt(Square square) {
        return pieceAt(square.column(), square.row());
    }

    /** Пробный и настоящий ход одинаковы. Исходная доска остаётся прежней. */
    public Board after(Move move) {
        Board copy = new Board();
        for (int row = 0; row < SIZE; row++) {
            System.arraycopy(cells[row], 0, copy.cells[row], 0, SIZE);
        }
        copy.movePiece(move.from(), move.to());
        if (move.castling()) {
            boolean shortSide = move.to().column() == 6;
            int row = move.from().row();
            copy.movePiece(new Square(shortSide ? 7 : 0, row), new Square(shortSide ? 5 : 3, row));
        }
        if (move.enPassant()) {
            copy.cells[move.from().row()][move.to().column()] = null;
        }
        if (move.promotion() != null) {
            copy.cells[move.to().row()][move.to().column()] = new Piece(move.piece().color(), move.promotion());
        }
        return copy;
    }

    /** Переносит фигуру после проверки правил и очереди. */
    private void movePiece(Square from, Square to) {
        cells[to.row()][to.column()] = pieceAt(from.column(), from.row());
        cells[from.row()][from.column()] = null;
    }

    private void placeStartingSide(Color color, int backRank, int pawnRank) {
        for (int column = 0; column < SIZE; column++) {
            cells[backRank - 1][column] = new Piece(color, BACK_RANK[column]);
            cells[pawnRank - 1][column] = new Piece(color, Type.PAWN);
        }
    }
}
