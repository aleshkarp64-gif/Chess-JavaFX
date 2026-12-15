package chess.game;

import chess.game.Piece.Color;
import org.junit.jupiter.api.Test;

import static chess.game.ManualTime.at;
import static org.junit.jupiter.api.Assertions.*;

class ChessClockTest {
    @Test
    void onlyOneSideRunsAndIncrementGoesToTheMover() {
        var clock = new ChessClock(TimeControl.minutes(3, 2));
        clock.start(Color.WHITE, at(0));
        assertEquals(at(175_000), clock.remaining(Color.WHITE, at(5_000)));
        assertEquals(at(180_000), clock.remaining(Color.BLACK, at(5_000)));
        clock.stop(at(5_000));
        clock.addIncrement(Color.WHITE);
        clock.start(Color.BLACK, at(5_000));
        assertEquals(at(177_000), clock.remaining(Color.WHITE, at(9_000)));
        assertEquals(at(176_000), clock.remaining(Color.BLACK, at(9_000)));
        assertEquals(at(185_000), clock.deadline());
    }

    @Test
    void reserveCanExceedStartAndNeverGoesNegative() {
        var clock = new ChessClock(TimeControl.minutes(1, 5));
        for (int i = 0; i < 3; i++) clock.addIncrement(Color.WHITE);
        assertEquals(at(75_000), clock.remaining(Color.WHITE, 0));
        clock.start(Color.BLACK, 0);
        assertTrue(clock.expired(at(60_000)), "на дедлайне ход уже просрочен");
        assertFalse(clock.expired(at(59_999)));
        clock.stop(at(90_000));
        assertEquals(0, clock.remaining(Color.BLACK, at(90_000)));
    }

    @Test
    void freePlayNeverExpires() {
        var clock = new ChessClock(TimeControl.NONE);
        clock.start(Color.WHITE, 0);
        assertFalse(clock.expired(at(86_400_000)));
    }
}
