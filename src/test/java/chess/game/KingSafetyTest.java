package chess.game;

import org.junit.jupiter.api.Test;

import static chess.game.Game.MoveResult.*;
import static chess.game.Piece.Color.*;
import static chess.game.Plays.*;
import static org.junit.jupiter.api.Assertions.*;

class KingSafetyTest {
    @Test
    void pinnedRookMayStayOnTheFileButCannotExposeKing() {
        Game game = game("k3r3/8/8/8/8/8/4R3/4K3", WHITE);
        Board before = game.board();
        assertFalse(game.destinations(sq("e2")).contains(sq("f2")));
        assertEquals(ILLEGAL_MOVE, attempt(game, "e2f2"));
        assertSame(before, game.board());
        assertEquals(WHITE, game.turn());
        assertTrue(game.moves().isEmpty());
        play(game, "e2e8");
        assertTrue(game.inCheck());
        assertFalse(game.finished());
        play(game, "a8a7");
        assertFalse(game.inCheck());
    }

    @Test
    void mustAnswerCheckAndMayInterpose() {
        Game game = game("k3r3/8/8/8/8/8/3B4/4K3", WHITE);
        assertTrue(game.inCheck());
        assertEquals(ILLEGAL_MOVE, attempt(game, "d2c3"));
        assertEquals(ILLEGAL_MOVE, attempt(game, "e1e2"));
        play(game, "d2e3");
        assertFalse(game.inCheck());
    }

    @Test
    void kingsPawnsAndPinnedPiecesStillAttack() {
        assertEquals(ILLEGAL_MOVE, attempt(game("8/8/8/8/8/4k3/7p/4K3", WHITE), "e1e2"));
        assertEquals(ILLEGAL_MOVE, attempt(game("k7/8/8/8/8/3p4/8/4K3", WHITE), "e1e2"));
        assertEquals(ILLEGAL_MOVE, attempt(game("4k3/4n3/8/8/6K1/8/8/4R3", WHITE), "g4f5"));
        assertEquals(ILLEGAL_MOVE, attempt(game("k3r3/8/8/8/8/8/4K3/8", WHITE), "e2e1"));
    }

    @Test
    void foolsMateLocksTheGame() {
        Game game = new Game();
        play(game, "f2f3 e7e5 g2g4 d8h4");
        assertTrue(game.inCheck());
        assertTrue(game.finished());
        assertEquals(EndReason.CHECKMATE, game.reason());
        assertEquals(BLACK, game.winner());
        assertEquals(GAME_OVER, attempt(game, "a2a3"));
        assertEquals(4, game.moves().size());
        assertTrue(game.destinations(sq("a2")).isEmpty());
    }

    @Test
    void stalemateOnPreparedBoardAndAfterMove() {
        Game game = game("k7/8/1QK5/8/8/8/8/8", BLACK);
        assertEquals(EndReason.STALEMATE, game.reason());
        assertNull(game.winner());
        assertFalse(game.inCheck());
        assertEquals(GAME_OVER, attempt(game, "a8b8"));
        Game before = game("k7/8/2K5/1Q6/8/8/8/8", WHITE);
        play(before, "b5b6");
        assertEquals(EndReason.STALEMATE, before.reason());
    }
}
