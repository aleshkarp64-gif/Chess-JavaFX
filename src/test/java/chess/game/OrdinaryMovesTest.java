package chess.game;

import org.junit.jupiter.api.Test;

import static chess.game.Game.MoveResult.*;
import static chess.game.Piece.Color.*;
import static chess.game.Piece.Type.*;
import static chess.game.Plays.*;
import static org.junit.jupiter.api.Assertions.*;

class OrdinaryMovesTest {
    @Test
    void openingUpdatesBoardTurnAndHistory() {
        Game game = new Game();
        assertEquals(WHITE, game.turn());
        play(game, "e2e4");
        assertEquals(BLACK, game.turn());
        assertNull(game.board().pieceAt("e2"));
        assertEquals(new Piece(WHITE, PAWN), game.board().pieceAt("e4"));
        assertEquals(WRONG_TURN, attempt(game, "d2d4"));
        play(game, "e7e5");
        assertEquals(WHITE, game.turn());
        assertNull(game.board().pieceAt("e7"));
        assertEquals(new Piece(BLACK, PAWN), game.board().pieceAt("e5"));
        assertEquals(2, game.moves().size());
        assertEquals(sq("e2"), game.moves().getFirst().from());
        assertEquals(sq("e5"), game.moves().getLast().to());
        assertNull(game.moves().getLast().captured());

        play(game, "g1f3 b8c6 f3e5");
        assertEquals(5, game.moves().size());
        assertEquals(BLACK, game.turn());
        assertEquals(new Piece(WHITE, KNIGHT), game.board().pieceAt("e5"));
        assertEquals(new Piece(BLACK, PAWN), game.moves().getLast().captured());
        assertNull(game.board().pieceAt("f3"));
    }

    @Test
    void blockedRookFriendlyCaptureAndWrongTurnChangeNothing() {
        Game game = new Game();
        assertEquals(ILLEGAL_MOVE, attempt(game, "a1a3"));
        assertEquals(ILLEGAL_MOVE, attempt(game, "a1a2"));
        assertEquals(WRONG_TURN, attempt(game, "e7e5"));
        assertEquals(WHITE, game.turn());
        assertTrue(game.moves().isEmpty());
        Board original = Board.startingPosition();
        for (int x = 0; x < 8; x++) {
            for (int y = 0; y < 8; y++) {
                assertEquals(original.pieceAt(x, y), game.board().pieceAt(x, y));
            }
        }
    }

    @Test
    void pawnsTakeDiagonallyAndCannotJump() {
        Game game = new Game();
        play(game, "e2e4 d7d5 e4d5 g8f6 g1f3 a7a6");
        assertEquals(new Piece(BLACK, PAWN), game.moves().get(2).captured());
        assertEquals(ILLEGAL_MOVE, attempt(game, "f2f4"));
        assertEquals(ILLEGAL_MOVE, attempt(game, "d5d4"));
        assertEquals(ILLEGAL_MOVE, attempt(game, "d5c6"));
    }
}
