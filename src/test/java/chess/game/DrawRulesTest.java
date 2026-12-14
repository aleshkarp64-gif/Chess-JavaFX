package chess.game;

import org.junit.jupiter.api.Test;

import static chess.game.EndReason.*;
import static chess.game.Game.MoveResult.*;
import static chess.game.Piece.Color.*;
import static chess.game.Piece.Type.*;
import static chess.game.Plays.*;
import static org.junit.jupiter.api.Assertions.*;

class DrawRulesTest {
    static final String CYCLE = "g1f3 g8f6 f3g1 f6g8";
    private static final String ROOK = "7k/8/8/8/8/8/8/KR6";

    static Game clock(String placement, int halfmoves) {
        return new Game(new Position(board(placement), WHITE), halfmoves);
    }

    @Test
    void thirdOccurrenceGivesRightAndFifthIsAutomatic() {
        Game game = new Game();
        assertEquals(1, game.occurrences());
        assertFalse(game.claimDraw());
        play(game, CYCLE);
        assertEquals(2, game.occurrences());
        assertFalse(game.claimDraw());
        play(game, CYCLE);
        assertFalse(game.finished());
        assertEquals(THREEFOLD_REPETITION, game.availableClaim());
        play(game, CYCLE);
        assertEquals(4, game.occurrences());
        assertFalse(game.finished());
        play(game, CYCLE);
        assertEquals(FIVEFOLD_REPETITION, game.reason());
        assertEquals(5, game.occurrences());
        assertEquals(16, game.moves().size());
        assertLocked(game);
    }

    @Test
    void canClaimCurrentThirdOccurrence() {
        Game game = new Game();
        play(game, CYCLE + " " + CYCLE);
        assertTrue(game.claimDraw());
        assertEquals(THREEFOLD_REPETITION, game.reason());
        assertNull(game.completedGame().orElseThrow().intendedMove());
        assertLocked(game);
    }

    @Test
    void intendedRepetitionMustBeLegalAndIsNeverPlayed() {
        Game game = new Game();
        play(game, CYCLE + " g1f3 g8f6 f3g1");
        assertFalse(game.claimDraw());
        Board board = game.board();
        Move intended = new Move(sq("f6"), sq("g8"), new Piece(BLACK, KNIGHT), null);
        assertEquals(java.util.List.of(intended), game.claimMoves());
        assertFalse(game.claimDrawBefore(new Move(sq("f6"), sq("f4"), intended.piece(), null)));
        assertFalse(game.claimDrawBefore(new Move(sq("f6"), sq("h5"), intended.piece(), null)));
        assertTrue(game.claimDrawBefore(intended));
        assertSame(board, game.board());
        assertEquals(BLACK, game.turn());
        assertEquals(7, game.moves().size());
        assertEquals(7, game.halfmoves());
        assertEquals(2, game.occurrences());
        assertEquals(THREEFOLD_REPETITION, game.reason());
        assertEquals(intended, game.completedGame().orElseThrow().intendedMove());
        assertLocked(game);
    }

    @Test
    void clockThresholdsAndClaimBeforeMove() {
        Game game = clock(ROOK, 98);
        assertTrue(game.claimMoves().isEmpty());
        play(game, "b1b2");
        assertEquals(99, game.halfmoves());
        assertFalse(game.claimDraw());
        assertTrue(game.claimDrawBefore(game.claimMoves().getFirst()));
        assertEquals(99, game.halfmoves());
        assertEquals(1, game.moves().size());
        assertEquals(FIFTY_MOVES, game.reason());

        game = clock(ROOK, 99);
        assertEquals(ILLEGAL_MOVE, attempt(game, "b1c2"));
        assertEquals(99, game.halfmoves());
        play(game, "b1b2");
        assertFalse(game.finished());
        assertEquals(FIFTY_MOVES, game.availableClaim());
        assertTrue(game.claimDraw());
        assertEquals(FIFTY_MOVES, game.reason());
        assertLocked(game);

        game = clock(ROOK, 148);
        play(game, "b1b2");
        assertFalse(game.finished());
        assertEquals(FIFTY_MOVES, game.availableClaim());
        play(game, "h8h7");
        assertEquals(150, game.halfmoves());
        assertEquals(SEVENTY_FIVE_MOVES, game.reason());
        assertLocked(game);
    }

    @Test
    void playAllSeventyFiveMovesForEachSide() {
        Game game = game("7k/4r3/8/8/8/8/R7/7K", WHITE);
        // Циклы длиной 4 и 5 дают совпадение позиции лишь через 40 полуходов.
        String[] white = {"a2b2", "b2c2", "c2d2", "d2a2"};
        String[] black = {"e7f7", "f7g7", "g7g6", "g6e6", "e6e7"};
        for (int i = 0; i < 75; i++) {
            play(game, white[i % white.length]);
            assertFalse(game.finished());
            assertEquals(2 * i + 1, game.halfmoves());
            if (i == 49) {
                assertTrue(game.claimMoves().stream().anyMatch(m -> m.to().equals(sq("e7"))));
            }
            play(game, black[i % black.length]);
            if (i == 49) {
                assertNotNull(game.availableClaim());
                assertFalse(game.finished());
            }
        }
        assertEquals(SEVENTY_FIVE_MOVES, game.reason());
        assertEquals(150, game.moves().size());
        assertEquals(150, game.halfmoves());
    }

    @Test
    void checkmateOn150thHalfmoveTakesPriority() {
        Game game = clock("7k/5K2/6Q1/8/8/8/8/8", 149);
        play(game, "g6g7");
        assertEquals(150, game.halfmoves());
        assertEquals(CHECKMATE, game.reason());
        assertEquals(WHITE, game.winner());
        assertEquals("1-0", game.completedGame().orElseThrow().result());
    }

    @Test
    void pawnMoveCaptureAndPromotionResetClockButCastleDoesNot() {
        Game game = clock("7k/8/8/8/8/8/P7/KR6", 99);
        assertFalse(game.claimMoves().stream().anyMatch(m -> m.from().equals(sq("a2"))));
        play(game, "a2a4");
        assertEquals(0, game.halfmoves());
        game = clock("7k/8/8/8/8/1n6/8/KR6", 149);
        assertFalse(game.claimMoves().stream().anyMatch(m -> m.to().equals(sq("b3"))));
        play(game, "b1b3");
        assertEquals(0, game.halfmoves());
        assertFalse(game.finished());
        game = clock("7k/P7/8/8/8/8/8/K7", 149);
        assertEquals(MOVED, game.tryMove(sq("a7"), sq("a8"), QUEEN));
        assertEquals(0, game.halfmoves());
        Game castle = new Game(new Position(board("k7/8/8/8/8/8/8/4K2R"), WHITE,
                new CastlingRights(true, false, false, false), null), 99);
        play(castle, "e1g1");
        assertEquals(100, castle.halfmoves());
    }

    @Test
    void keysCompareTurnRightsAndOnlyLegalEnPassant() {
        Board start = Board.startingPosition();
        assertNotEquals(PositionKey.of(new Position(start, WHITE)), PositionKey.of(new Position(start, BLACK)));
        assertNotEquals(PositionKey.of(Position.initial()), PositionKey.of(new Position(start, WHITE)));
        assertEquals(PositionKey.of(Position.initial()), PositionKey.of(Position.initial()));

        Board pinned = board("7k/8/8/r4pPK/8/8/8/8");
        assertEquals(key(pinned, "f6"), key(pinned, null));
        Board nobody = board("7k/8/8/5p1K/8/8/8/8");
        assertEquals(key(nobody, "f6"), key(nobody, null));
        Board legal = board("7k/8/8/5pPK/8/8/8/8");
        assertNotEquals(key(legal, "f6"), key(legal, null));
        Board oneOfTwo = board("4r2k/8/8/4PpP1/8/8/8/4K3");
        assertNotEquals(key(oneOfTwo, "f6"), key(oneOfTwo, null));
    }

    private PositionKey key(Board board, String ep) {
        return PositionKey.of(new Position(board, WHITE, CastlingRights.NONE, ep == null ? null : sq(ep)));
    }

    @Test
    void rookReturnsButInitialRightsAreLost() {
        Game game = new Game(new Position(board("r3k2r/8/8/8/8/8/8/R3K2R"), WHITE, CastlingRights.ALL, null));
        play(game, "a1a2 a8a7 a2a1 a7a8");
        assertEquals(1, game.occurrences());
        play(game, "a1a2 a8a7 a2a1 a7a8");
        assertEquals(2, game.occurrences());
        assertFalse(game.claimDraw());
    }

    @Test
    void agreementRequiresOneMoveEachAndGameSnapshotSurvivesRestart() {
        Game game = new Game();
        assertTrue(game.completedGame().isEmpty());
        assertFalse(game.agreeDraw());
        play(game, "e2e4");
        assertFalse(game.agreeDraw());
        play(game, "e7e5");
        assertTrue(game.agreeDraw());
        assertEquals(AGREEMENT, game.reason());
        CompletedGame snapshot = game.completedGame().orElseThrow();
        assertEquals("1/2-1/2", snapshot.result());
        assertNotNull(snapshot.finishedAt());
        assertLocked(game);
        game.newGame();
        assertTrue(game.completedGame().isEmpty());
        play(game, "e2e4");
        assertTrue(game.resign());
        assertEquals(WHITE, game.winner());
        assertEquals(RESIGNATION, game.reason());
        assertNotEquals(snapshot.id(), game.completedGame().orElseThrow().id());
        assertEquals(2, snapshot.moves().size());
        assertThrows(UnsupportedOperationException.class, () -> snapshot.moves().clear());
        assertLocked(game);
    }

    @Test
    void restartRestoresEntireInitialPositionAndCounters() {
        Game game = new Game();
        play(game, CYCLE + " " + CYCLE);
        assertTrue(game.claimDraw());
        game.newGame();
        assertEquals(WHITE, game.turn());
        assertEquals(1, game.occurrences());
        assertEquals(0, game.halfmoves());
        assertTrue(game.moves().isEmpty());
        assertFalse(game.finished());
        assertFalse(game.inCheck());
        assertNull(game.availableClaim());
        assertTrue(game.claimMoves().isEmpty());
        Board initial = Board.startingPosition();
        for (Square square : Square.ALL) {
            assertEquals(initial.pieceAt(square), game.board().pieceAt(square));
        }
        play(game, "e2e4 e7e5 g1f3 b8c6 f1c4 g8f6 e1g1");
        assertTrue(game.moves().getLast().castling());
    }

    private static void assertLocked(Game game) {
        CompletedGame end = game.completedGame().orElseThrow();
        assertEquals(GAME_OVER, attempt(game, "e2e4"));
        assertFalse(game.resign());
        assertFalse(game.agreeDraw());
        assertFalse(game.claimDraw());
        assertTrue(game.claimMoves().isEmpty());
        assertNull(game.availableClaim());
        assertSame(end, game.completedGame().orElseThrow());
    }
}
