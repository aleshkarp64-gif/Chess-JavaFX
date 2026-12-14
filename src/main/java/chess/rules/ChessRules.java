package chess.rules;

import chess.game.Board;
import chess.game.Move;
import chess.game.Position;
import chess.game.Piece;
import chess.game.Piece.Color;
import chess.game.Piece.Type;
import chess.game.Square;

import java.util.ArrayList;
import java.util.List;

/** Проверяет перемещения, атаки и безопасность своего короля. */
public final class ChessRules {
    public static final List<Type> PROMOTIONS = List.of(Type.QUEEN, Type.ROOK, Type.BISHOP, Type.KNIGHT);

    private ChessRules() {
    }

    /** Для проверки безопасности любой вариант превращения одинаково перекрывает клетку. */
    private static Move candidate(Position position, Square from, Square to) {
        Board board = position.board();
        Piece piece = board.pieceAt(from);
        if (piece == null || piece.color() != position.turn()) {
            return null;
        }
        Move move;
        if (allowsOrdinaryMove(board, from, to)) {
            move = new Move(from, to, piece, board.pieceAt(to));
        } else if (piece.type() == Type.KING && canCastle(position, from, to)) {
            move = new Move(from, to, piece, null);
        } else if (piece.type() == Type.PAWN && canTakeEnPassant(position, from, to)) {
            move = new Move(from, to, piece, board.pieceAt(to.column(), from.row()), null, true);
        } else {
            return null;
        }
        // Сначала перемещаем обе фигуры при рокировке или убираем взятую пешку.
        return inCheck(board.after(move), piece.color()) ? null : move;
    }

    /**
     * Проверяет право рокировки, ладью, свободный путь и безопасность старта и прохода.
     * Конечную клетку проверяет candidate после перестановки обеих фигур на копии доски.
     */
    private static boolean canCastle(Position position, Square from, Square to) {
        Board board = position.board();
        Color side = position.turn();
        int home = side == Color.WHITE ? 0 : 7;
        if (from.column() != 4 || from.row() != home || to.row() != home
                || (to.column() != 2 && to.column() != 6)) {
            return false;
        }
        boolean shortSide = to.column() == 6;
        Square rook = new Square(shortSide ? 7 : 0, home);
        if (!position.rights().allows(side, shortSide)
                || !new Piece(side, Type.ROOK).equals(board.pieceAt(rook))
                || !pathIsClear(board, from, rook) || inCheck(board, side)) {
            return false;
        }
        Square through = new Square(shortSide ? 5 : 3, home);
        Move step = new Move(from, through, board.pieceAt(from), null);
        return !inCheck(board.after(step), side);
    }

    private static boolean canTakeEnPassant(Position position, Square from, Square to) {
        Color side = position.turn();
        return to.equals(position.enPassant()) && position.board().pieceAt(to) == null
                && from.row() == (side == Color.WHITE ? 4 : 3)
                && to.row() - from.row() == side.forward() && Math.abs(to.column() - from.column()) == 1
                && new Piece(side.opposite(), Type.PAWN).equals(position.board().pieceAt(to.column(), from.row()));
    }

    public static List<Move> legalMoves(Position position, Square from) {
        List<Move> moves = new ArrayList<>();
        for (Square to : Square.ALL) {
            Move move = candidate(position, from, to);
            if (move == null) {
                continue;
            }
            if (move.piece().type() == Type.PAWN && (to.row() == 0 || to.row() == 7)) {
                for (Type choice : PROMOTIONS) {
                    moves.add(new Move(from, to, move.piece(), move.captured(), choice, false));
                }
            } else {
                moves.add(move);
            }
        }
        return moves;
    }

    public static List<Move> legalMoves(Position position) {
        List<Move> moves = new ArrayList<>();
        for (Square from : Square.ALL) {
            Piece piece = position.board().pieceAt(from);
            if (piece != null && piece.color() == position.turn()) {
                moves.addAll(legalMoves(position, from));
            }
        }
        return moves;
    }

    public static boolean inCheck(Board board, Color color) {
        for (Square square : Square.ALL) {
            Piece piece = board.pieceAt(square);
            if (piece != null && piece.type() == Type.KING && piece.color() == color) {
                return attacked(board, square, color.opposite());
            }
        }
        throw new IllegalArgumentException("На доске нет короля " + color);
    }

    /** Связанная фигура всё равно атакует клетку. Пешка атакует и пустую диагональ. */
    public static boolean attacked(Board board, Square target, Color by) {
        for (Square origin : Square.ALL) {
            Piece piece = board.pieceAt(origin);
            if (piece != null && piece.color() == by && !origin.equals(target)
                    && attacks(board, origin, target, piece)) {
                return true;
            }
        }
        return false;
    }

    public static boolean allowsOrdinaryMove(Board board, Square from, Square to) {
        Piece piece = board.pieceAt(from.column(), from.row());
        Piece target = board.pieceAt(to.column(), to.row());
        if (piece == null || from.equals(to)) {
            return false;
        }
        if (target != null && (target.color() == piece.color() || target.type() == Type.KING)) {
            return false;
        }

        return piece.type() == Type.PAWN ? pawnMove(board, from, to, piece.color(), target)
                : attacks(board, from, to, piece);
    }

    private static boolean attacks(Board board, Square from, Square to, Piece piece) {
        int columns = Math.abs(to.column() - from.column());
        int rows = Math.abs(to.row() - from.row());
        boolean straight = columns == 0 || rows == 0;
        boolean diagonal = columns == rows;

        return switch (piece.type()) {
            case PAWN -> columns == 1 && to.row() - from.row() == piece.color().forward();
            case KNIGHT -> columns * rows == 2;
            case BISHOP -> diagonal && pathIsClear(board, from, to);
            case ROOK -> straight && pathIsClear(board, from, to);
            case QUEEN -> (straight || diagonal) && pathIsClear(board, from, to);
            case KING -> columns <= 1 && rows <= 1;
        };
    }

    private static boolean pawnMove(Board board, Square from, Square to, Color color, Piece target) {
        int direction = color.forward();
        int startingRow = color == Color.WHITE ? 1 : Board.SIZE - 2;
        int forward = (to.row() - from.row()) * direction;
        int sideways = Math.abs(to.column() - from.column());

        if (target != null) {
            return forward == 1 && sideways == 1;
        }
        if (sideways != 0) {
            return false;
        }
        return forward == 1 || (forward == 2 && from.row() == startingRow
                && board.pieceAt(from.column(), from.row() + direction) == null);
    }

    private static boolean pathIsClear(Board board, Square from, Square to) {
        int columnStep = Integer.compare(to.column(), from.column());
        int rowStep = Integer.compare(to.row(), from.row());
        int column = from.column() + columnStep;
        int row = from.row() + rowStep;

        while (column != to.column() || row != to.row()) {
            if (board.pieceAt(column, row) != null) {
                return false;
            }
            column += columnStep;
            row += rowStep;
        }
        return true;
    }
}
