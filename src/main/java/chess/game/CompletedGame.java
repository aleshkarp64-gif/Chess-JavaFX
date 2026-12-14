package chess.game;

import chess.game.Piece.Color;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Неизменяемый итог для истории. При ничьей winner равен null.
 * Намеченный при заявлении ничьей ход не входит в список сыгранных ходов.
 */
public record CompletedGame(UUID id, Instant finishedAt, Color winner, EndReason reason,
                            List<Move> moves, Move intendedMove) {
    public CompletedGame {
        moves = List.copyOf(moves);
    }

    public String result() {
        if (winner == null) {
            return "1/2-1/2";
        }
        return winner == Color.WHITE ? "1-0" : "0-1";
    }
}
