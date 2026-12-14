package chess.game;

import chess.rules.ChessRules;
import org.junit.jupiter.api.Test;

import static chess.game.Piece.Color.WHITE;
import static chess.game.Plays.board;
import static org.junit.jupiter.api.Assertions.assertEquals;

/** Число законных продолжений. Эталоны из Chess Programming Wiki, Perft Results. */
class PerftTest {
    private static long count(Position position, int depth) {
        long nodes = 0;
        for (Square from : Square.ALL) {
            Piece piece = position.board().pieceAt(from);
            if (piece == null || piece.color() != position.turn()) {
                continue;
            }
            for (Move move : ChessRules.legalMoves(position, from)) {
                nodes += depth == 1 ? 1 : count(position.after(move), depth - 1);
            }
        }
        return nodes;
    }

    @Test
    void initialAndSpecialPositions() {
        assertEquals(197281, count(Position.initial(), 4));
        Board kiwipete = board("r3k2r/p1ppqpb1/bn2pnp1/3PN3/1p2P3/2N2Q1p/PPPBBPPP/R3K2R");
        assertEquals(97862, count(new Position(kiwipete, WHITE, CastlingRights.ALL, null), 3));
        Board endgame = board("8/2p5/3p4/KP5r/1R3p1k/8/4P1P1/8");
        assertEquals(43238, count(new Position(endgame, WHITE), 4));
        Board promotion = board("r3k2r/Pppp1ppp/1b3nbN/nP6/BBP1P3/q4N2/Pp1P2PP/R2Q1RK1");
        assertEquals(9467, count(new Position(promotion, WHITE,
                new CastlingRights(false, false, true, true), null), 3));
    }
}
