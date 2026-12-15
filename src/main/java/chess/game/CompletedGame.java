package chess.game;

import chess.game.Piece.Color;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Неизменяемый итог для истории. При ничьей winner равен null.
 * Намеченный при заявлении ничьей ход не входит в список сыгранных ходов.
 * control равен null, если условия времени неизвестны (записи до 1.5.0).
 * Для свободной игры control — TimeControl.NONE, а остатки равны нулю.
 */
public record CompletedGame(UUID id, Instant finishedAt, Color winner, EndReason reason,
                            List<Move> moves, Move intendedMove,
                            TimeControl control, long whiteLeftMillis, long blackLeftMillis) {
    public CompletedGame {
        moves = List.copyOf(moves);
    }

    public CompletedGame(UUID id, Instant finishedAt, Color winner, EndReason reason,
                         List<Move> moves, Move intendedMove) {
        this(id, finishedAt, winner, reason, moves, intendedMove, null, 0, 0);
    }

    public CompletedGame withClock(TimeControl control, long whiteLeftMillis, long blackLeftMillis) {
        return new CompletedGame(id, finishedAt, winner, reason, moves, intendedMove,
                control, whiteLeftMillis, blackLeftMillis);
    }

    /** Две окна одной сетевой партии записывают итог под общим идентификатором. */
    public CompletedGame withId(UUID shared, Instant at) {
        return new CompletedGame(shared, at, winner, reason, moves, intendedMove,
                control, whiteLeftMillis, blackLeftMillis);
    }

    public String result() {
        if (winner == null) {
            return "1/2-1/2";
        }
        return winner == Color.WHITE ? "1-0" : "0-1";
    }
}
