package chess.game;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static chess.game.EndReason.*;
import static chess.game.Piece.Color.*;
import static chess.game.Plays.*;
import static org.junit.jupiter.api.Assertions.*;

class DeadPositionTest {
    @ParameterizedTest
    @ValueSource(strings = {
            "7k/8/8/8/8/8/8/K7",
            "7k/8/8/8/8/8/8/KN6",
            "7k/8/8/8/8/8/8/KB6",
            "7k/8/4b3/8/8/8/8/KB6",
            "7k/8/8/p1p1p1p1/P1P1P1P1/8/8/K7",
            "1b5k/8/8/p1p1p1p1/P1P1P1P1/8/8/KB6"
    })
    void noMateEvenWithCooperation(String placement) {
        Game game = game(placement, WHITE);
        assertEquals(DEAD_POSITION, game.reason());
        assertNull(game.winner());
        assertEquals(Game.MoveResult.GAME_OVER, attempt(game, "a1a2"));
    }

    @Test
    void checkWithOnlyOneForcedCaptureLeadingToBareKingsIsAlreadyDead() {
        Game game = game("8/8/8/8/8/8/r1k5/K7", WHITE);
        assertTrue(game.inCheck());
        assertEquals(DEAD_POSITION, game.reason());
    }

    @Test
    void lateVerdictCannotChangeANewGameOrAllowAnotherMove() throws Exception {
        Game g = game("7k/8/8/8/8/8/r7/K7", WHITE);
        var owner = new java.util.concurrent.LinkedBlockingQueue<Runnable>();
        var endings = new java.util.ArrayList<EndReason>();
        g.checkDeadPositionsAsync(owner::add, () -> endings.add(g.reason()));
        play(g, "a1a2");
        Runnable delayed = owner.poll(5, java.util.concurrent.TimeUnit.SECONDS);
        assertNotNull(delayed);
        assertEquals(Game.MoveResult.GAME_OVER, attempt(g, "h8g8"));
        assertEquals(java.util.List.of(DEAD_POSITION), endings);
        g.newGame();
        delayed.run();
        assertFalse(g.finished());
        assertEquals(1, endings.size());
        assertTrue(g.moves().isEmpty());
    }

    @Test
    void lastCaptureEndsTheGame() {
        Game game = game("7k/8/8/8/8/8/r7/K7", WHITE);
        play(game, "a1a2");
        assertEquals(DEAD_POSITION, game.reason());
        assertTrue(game.completedGame().isPresent());
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "7k/8/8/p1p1p3/P1P1P3/8/8/K7",
            "7k/8/8/p1p1p1p1/P1P1P1P1/8/8/K1B5",
            "7k/8/8/8/8/8/8/KNN5",
            "6nk/8/8/8/8/8/8/KN6",
            "7k/8/3b4/8/8/8/8/KB6",
            "7k/8/8/8/8/8/8/KBN5"
    })
    void aBreakOrHelpFromAnOpponentCanAllowMate(String placement) {
        assertFalse(game(placement, WHITE).finished(), placement);
    }

    @Test
    void aSingleKnightCanMateWhenEnemyPawnOrRookHelps() {
        Game pawn = game("6nk/8/8/8/8/8/1P6/K7", WHITE);
        assertTrue(pawn.resign());
        assertEquals(BLACK, pawn.winner());
        Game rook = game("6nk/8/8/8/8/8/8/KR6", WHITE);
        assertTrue(rook.resign());
        assertEquals(BLACK, rook.winner());
    }

    @Test
    void positionBecomesLockedOnlyAfterPawnAdvance() {
        Game game = game("1b5k/8/8/p1p1p1p1/P1P1P3/6P1/8/KB6", WHITE);
        assertFalse(game.finished());
        play(game, "g3g4");
        assertEquals(DEAD_POSITION, game.reason());
    }

    @Test
    void resignationDependsOnOpponentMatingPossibility() {
        Game game = game("7k/8/8/8/8/8/8/KR6", WHITE);
        assertTrue(game.resign());
        assertEquals(RESIGNATION_NO_MATE, game.reason());
        assertNull(game.winner());
        Game knight = game("6nk/8/8/8/8/8/8/KQ6", WHITE);
        assertTrue(knight.resign());
        assertEquals(RESIGNATION_NO_MATE, knight.reason());
        Game strong = game("7k/8/8/8/8/8/8/KR6", BLACK);
        assertTrue(strong.resign());
        assertEquals(WHITE, strong.winner());
    }
}
