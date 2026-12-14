package chess.game;

import chess.game.Piece.Type;

import java.util.HashMap;
import java.util.Map;

/** Считает вхождения позиций и полуходы с последнего взятия или движения пешки. */
final class DrawTracker {
    private final Map<PositionKey, Integer> visits = new HashMap<>();
    private int count;
    private int halfmoves;
    private boolean hasRepeated;

    DrawTracker(Position initial, int halfmoves) {
        this.halfmoves = halfmoves;
        register(initial);
    }

    private void register(Position position) {
        count = visits.merge(PositionKey.of(position), 1, Integer::sum);
        hasRepeated |= count >= 2;
    }

    void record(Move move, Position after) {
        halfmoves = nextClock(move);
        register(after);
    }

    int occurrences() {
        return count;
    }

    int halfmoves() {
        return halfmoves;
    }

    private int nextClock(Move move) {
        return move.piece().type() == Type.PAWN || move.captured() != null ? 0 : halfmoves + 1;
    }

    EndReason automatic() {
        if (count >= 5) {
            return EndReason.FIVEFOLD_REPETITION;
        }
        return halfmoves >= 150 ? EndReason.SEVENTY_FIVE_MOVES : null;
    }

    EndReason claimNow() {
        return claim(count, halfmoves);
    }

    /** Только прогноз. Ни счётчики, ни доска при заявлении не меняются. */
    EndReason claimBefore(Position position, Move legalMove) {
        if (legalMove.captured() != null || legalMove.piece().type() == Type.PAWN) {
            return null;
        }
        int nextCount = hasRepeated
                ? visits.getOrDefault(PositionKey.of(position.after(legalMove)), 0) + 1 : 1;
        return claim(nextCount, nextClock(legalMove));
    }

    private static EndReason claim(int occurrences, int clock) {
        if (occurrences >= 3) {
            return EndReason.THREEFOLD_REPETITION;
        }
        return clock >= 100 ? EndReason.FIFTY_MOVES : null;
    }
}
