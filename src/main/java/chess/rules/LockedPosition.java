package chess.rules;

import chess.game.Board;
import chess.game.CastlingRights;
import chess.game.Piece;
import chess.game.Piece.Color;
import chess.game.Piece.Type;
import chess.game.Position;
import chess.game.Square;

import java.util.Arrays;

/**
 * Проверка запертых фигур по идее анализа подвижности М. Амброны (FUN 2022).
 * Расширяем области с запасом, игнорируя очередь и некоторые препятствия.
 * Если даже так мат невозможен, можно обойтись без перебора перестановок фигур.
 * Один бит long обозначает одну клетку, от a1 до h8.
 */
final class LockedPosition {
    private static final long[] NEIGHBORS = new long[64];
    private static final long[] STRAIGHT = new long[64];
    private static final long[] DIAGONAL = new long[64];
    private static final long[] KNIGHT = new long[64];
    private static final long LAST_RANKS = 0xff000000000000ffL;

    static {
        for (int i = 0; i < 64; i++) {
            for (int j = 0; j < 64; j++) {
                int dx = Math.abs(i % 8 - j % 8);
                int dy = Math.abs(i / 8 - j / 8);
                if (dx * dy == 2) {
                    KNIGHT[i] |= bit(j);
                }
                if (Math.max(dx, dy) == 1) {
                    NEIGHBORS[i] |= bit(j);
                    if (dx == dy) {
                        DIAGONAL[i] |= bit(j);
                    } else {
                        STRAIGHT[i] |= bit(j);
                    }
                }
            }
        }
    }

    private final Piece[] piece = new Piece[64];
    private final long[] reach = new long[64];
    private final int[] king = new int[2];
    private final long[] occupied = new long[2];
    private long fixed;

    private LockedPosition(Board board) {
        for (int i = 0; i < 64; i++) {
            Piece p = board.pieceAt(Square.ALL.get(i));
            if (p == null) {
                continue;
            }
            piece[i] = p;
            reach[i] = bit(i);
            int side = p.color().ordinal();
            occupied[side] |= bit(i);
            if (p.type() == Type.KING) {
                king[side] = i;
            } else {
                fixed |= bit(i);
            }
        }
    }

    /** true — доказательство невозможности, false — нужен поиск. */
    static boolean excludesMate(Position position, Color winner) {
        if (position.enPassant() != null || !position.rights().equals(CastlingRights.NONE)) {
            return false;
        }
        LockedPosition analysis = new LockedPosition(position.board());
        if (!analysis.expand()) {
            return false;
        }
        if (winner != null) {
            return !analysis.mightMate(winner.ordinal());
        }
        return !analysis.mightMate(0) && !analysis.mightMate(1);
    }

    private static long bit(int index) {
        return 1L << index;
    }

    private static long forward(long cells, Color color) {
        return color == Color.WHITE ? cells << 8 : cells >>> 8;
    }

    // Ладья, слон и ферзь расширяют область на один шаг за итерацию.
    private static long steps(Piece p, int from) {
        return switch (p.type()) {
            case KING, QUEEN -> NEIGHBORS[from];
            case KNIGHT -> KNIGHT[from];
            case BISHOP -> DIAGONAL[from];
            case ROOK -> STRAIGHT[from];
            case PAWN -> DIAGONAL[from] & forward(0xffL << (from / 8 * 8), p.color());
        };
    }

    private static long steps(Piece p, long cells) {
        long result = 0;
        while (cells != 0) {
            result |= steps(p, Long.numberOfTrailingZeros(cells));
            cells &= cells - 1;
        }
        return result;
    }

    private boolean expand() {
        long[] targets = new long[2];
        long[] defended = new long[2];
        boolean changed;
        do {
            changed = false;
            Arrays.fill(targets, 0);
            Arrays.fill(defended, 0);
            for (int i = 0; i < 64; i++) {
                Piece p = piece[i];
                if (p == null || p.type() == Type.KING) {
                    continue;
                }
                int side = p.color().ordinal();
                targets[side] |= reach[i];
                if ((fixed & bit(i)) != 0) {
                    defended[side] |= steps(p, i);
                }
            }
            for (int i = 0; i < 64; i++) {
                Piece p = piece[i];
                if (p == null) {
                    continue;
                }
                int side = p.color().ordinal();
                long next = steps(p, reach[i]);
                if (p.type() == Type.KING) {
                    next &= ~defended[1 - side];
                } else if (p.type() == Type.PAWN) {
                    next = (next & targets[1 - side]) | (forward(reach[i], p.color()) & ~fixed);
                    if ((next & LAST_RANKS) != 0) {
                        return false; // Допускаем превращение и продолжаем точным поиском.
                    }
                }
                next &= ~(fixed & occupied[side]);
                if ((next & ~reach[i]) != 0) {
                    reach[i] |= next;
                    // Фигура может уйти, а противник может освободить клетку взятием.
                    fixed &= ~(bit(i) | (next & occupied[1 - side]));
                    changed = true;
                }
            }
        } while (changed && fixed != 0);
        return fixed != 0;
    }

    private boolean mightMate(int side) {
        long checks = 0;
        long blockers = 0;
        for (int i = 0; i < 64; i++) {
            Piece p = piece[i];
            if (p == null || p.type() == Type.KING) {
                continue;
            }
            if (p.color().ordinal() != side) {
                blockers |= reach[i];
            } else {
                // Луч до первой преграды уже входит в область подвижности.
                checks |= steps(p, reach[i]);
            }
        }
        long candidates = reach[king[1 - side]] & checks;
        while (candidates != 0) {
            int square = Long.numberOfTrailingZeros(candidates);
            long escapes = NEIGHBORS[square] & ~(checks | blockers);
            // Короли не могут стоять рядом. Для мата все выходы надо перекрыть одновременно.
            long helpers = reach[king[side]] & ~(NEIGHBORS[square] | bit(square));
            while (helpers != 0) {
                int helper = Long.numberOfTrailingZeros(helpers);
                if ((escapes & ~NEIGHBORS[helper]) == 0) {
                    return true;
                }
                helpers &= helpers - 1;
            }
            candidates &= candidates - 1;
        }
        return false;
    }
}
