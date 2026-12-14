package chess.rules;

import chess.game.Board;
import chess.game.Move;
import chess.game.Piece;
import chess.game.Piece.Color;
import chess.game.Piece.Type;
import chess.game.Position;
import chess.game.PositionKey;
import chess.game.Square;

import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.PriorityQueue;
import java.util.Set;

/**
 * Статьи 5.1.2 и 5.2.2. Ищем хотя бы один мат при содействии обеих сторон.
 * Слабая игра соперника допустима. Правила повторений и 75 ходов не ограничивают этот поиск.
 * Идеи анализа материала и подвижности — M. Ambrona, doi:10.4230/LIPIcs.FUN.2022.2.
 */
public final class MateSearch {
    private MateSearch() {}

    public static boolean dead(Position start) {
        return !find(start, null);
    }

    public static boolean canMate(Position start, Color winner) {
        return find(start, winner);
    }

    private record Node(Position position, int depth, int priority) {}

    private static boolean find(Position start, Color winner) {
        Material initial = new Material(start.board());
        if (!initial.possible(winner) || LockedPosition.excludesMate(start, winner)) {
            return false;
        }
        Color preferred = winner != null ? winner : initial.stronger();
        Square corner = initial.matingCorner(start.board(), preferred);
        PriorityQueue<Node> queue = new PriorityQueue<>(Comparator.comparingInt(Node::priority).reversed());
        Set<PositionKey> seen = new HashSet<>();
        seen.add(PositionKey.of(start));
        queue.add(new Node(start, 0, 0));
        while (!queue.isEmpty()) {
            Node node = queue.remove();
            Position position = node.position();
            List<Move> moves = ChessRules.legalMoves(position);
            if (moves.isEmpty()) {
                if ((winner == null || position.turn() != winner)
                        && ChessRules.inCheck(position.board(), position.turn())) {
                    return true;
                }
                continue;
            }
            if (node.depth() > 0 && node.depth() % 8 == 0 && LockedPosition.excludesMate(position, winner)) {
                continue;
            }
            for (Move move : moves) {
                Position after = position.after(move);
                if (!seen.add(PositionKey.of(after))) {
                    continue;
                }
                if (move.captured() != null && !new Material(after.board()).possible(winner)) {
                    continue;
                }
                int depth = node.depth() + 1;
                int score = priority(after, preferred, corner) - depth;
                queue.add(new Node(after, depth, score));
            }
        }
        return false;
    }

    /** Оценка меняет только порядок обхода. Сама по себе она не решает исход. */
    private static int priority(Position position, Color attacker, Square corner) {
        Board board = position.board();
        Color defender = attacker.opposite();
        Square target = king(board, defender);
        int edge = Math.min(target.row(), 7 - target.row()) + Math.min(target.column(), 7 - target.column());
        int score = -12 * edge;
        if (corner != null) {
            score -= 35 * distance(target, corner);
        }
        for (Square square : Square.ALL) {
            int dx = Math.abs(target.column() - square.column());
            int dy = Math.abs(target.row() - square.row());
            Piece piece = board.pieceAt(square);
            if (Math.max(dx, dy) == 1 && (piece == null || piece.color() != defender)
                    && !ChessRules.attacked(board, square, attacker)) {
                score -= 40;
            }
            if (piece != null && piece.color() == attacker) {
                score += switch (piece.type()) {
                    case KING -> -6 * (dx + dy);
                    case PAWN -> 4 * (attacker == Color.WHITE ? square.row() : 7 - square.row());
                    case QUEEN -> 95 - 4 * (dx + dy);
                    case ROOK -> 55 - 2 * (dx + dy);
                    case BISHOP, KNIGHT -> 32 - dx - dy;
                };
            }
        }
        if (position.turn() == defender && ChessRules.attacked(board, target, attacker)) {
            score += 35;
        }
        return score;
    }

    private static int distance(Square a, Square b) {
        return Math.max(Math.abs(a.row() - b.row()), Math.abs(a.column() - b.column()));
    }

    private static Square king(Board board, Color side) {
        for (Square square : Square.ALL) {
            Piece piece = board.pieceAt(square);
            if (piece != null && piece.type() == Type.KING && piece.color() == side) {
                return square;
            }
        }
        throw new IllegalArgumentException("Нет короля " + side);
    }

    /** Два коня могут поставить мат при содействии соперника. Одного без помощи мало. */
    private static final class Material {
        private final int[] queens = new int[2];
        private final int[] rooks = new int[2];
        private final int[] knights = new int[2];
        private final int[] bishops = new int[2];
        private final int[] pawns = new int[2];

        Material(Board board) {
            for (Square square : Square.ALL) {
                Piece piece = board.pieceAt(square);
                if (piece == null) {
                    continue;
                }
                int side = piece.color().ordinal();
                switch (piece.type()) {
                    case KING -> { }
                    case PAWN -> pawns[side]++;
                    case ROOK -> rooks[side]++;
                    case QUEEN -> queens[side]++;
                    case KNIGHT -> knights[side]++;
                    case BISHOP -> bishops[side] |= 1 << ((square.row() + square.column()) % 2);
                }
            }
        }

        boolean possible(Color winner) {
            return winner == null ? possible(0) || possible(1) : possible(winner.ordinal());
        }

        private boolean possible(int side) {
            int other = 1 - side;
            if (pawns[side] > 0 || queens[side] > 0 || rooks[side] > 0
                    || knights[side] >= 2 || bishops[side] == 3) {
                return true;
            }
            if (knights[side] == 1) {
                return bishops[side] != 0 || pawns[other] > 0 || knights[other] > 0
                        || bishops[other] != 0 || rooks[other] > 0;
            }
            return bishops[side] != 0 && (pawns[other] > 0 || knights[other] > 0
                    || (bishops[side] | bishops[other]) == 3);
        }

        Color stronger() {
            return strength(0) >= strength(1) ? Color.WHITE : Color.BLACK;
        }

        // В окончании со слоном сначала ищем мат в углу его цвета.
        Square matingCorner(Board board, Color attacker) {
            int side = attacker.ordinal();
            if (pawns[side] + rooks[side] + queens[side] != 0 || bishops[side] == 0) {
                return null;
            }
            Square target = king(board, attacker.opposite());
            return List.of(new Square(0, 0), new Square(7, 0), new Square(0, 7), new Square(7, 7))
                    .stream().filter(s -> (bishops[side] & (1 << ((s.column() + s.row()) % 2))) != 0)
                    .min(Comparator.comparingInt(s -> distance(s, target))).orElseThrow();
        }

        private int strength(int side) {
            return 40 * queens[side] + 10 * rooks[side] + pawns[side] + knights[side] + Integer.bitCount(bishops[side]);
        }
    }
}
