package chess.game;

import chess.game.Piece.Color;
import chess.game.Piece.Type;
import chess.net.Match;
import org.junit.jupiter.api.Test;

import java.util.ArrayDeque;
import java.util.Queue;

import static chess.game.ManualTime.at;
import static chess.game.Plays.sq;
import static org.junit.jupiter.api.Assertions.*;

/** Время, ход и итог у одного судьи. Моменты задаются точно, без пауз реального потока. */
class MatchClockTest {
    private final ManualTime time = new ManualTime();

    private Match match(TimeControl control) {
        Match match = new Match(control, time);
        match.start(time.nanos());
        return match;
    }

    private static Game.MoveResult move(Match match, String move, long at) {
        Color side = match.game.turn();
        return match.move(side, sq(move.substring(0, 2)), sq(move.substring(2, 4)), null, at);
    }

    private static void play(Match match, String line, long at) {
        for (String move : line.split(" ")) assertEquals(Game.MoveResult.MOVED, move(match, move, at), move);
    }

    @Test
    void exampleFromSpecification() {
        Match match = match(TimeControl.minutes(3, 2));
        assertEquals(Game.MoveResult.MOVED, move(match, "e2e4", time.ms(5_000)));
        assertEquals(at(177_000), match.remaining(Color.WHITE, time.nanos()));
        assertEquals(at(180_000), match.remaining(Color.BLACK, time.nanos()));
        assertEquals(Game.MoveResult.MOVED, move(match, "e7e5", time.ms(4_000)));
        assertEquals(at(178_000), match.remaining(Color.BLACK, time.nanos()));
        assertEquals(at(177_000), match.remaining(Color.WHITE, time.nanos()));
        assertEquals(Color.WHITE, match.running());
    }

    @Test
    void specialMovesGiveOneIncrement() {
        Match castle = match(TimeControl.minutes(3, 2));
        play(castle, "e2e4 e7e5 g1f3 b8c6 f1c4 f8c5 e1g1", 0);
        assertEquals(at(188_000), castle.remaining(Color.WHITE, 0), "четыре хода белых, рокировка — один");

        Match passant = match(TimeControl.minutes(3, 2));
        play(passant, "e2e4 a7a6 e4e5 d7d5 e5d6", 0);
        assertTrue(passant.game.moves().getLast().enPassant());
        assertEquals(at(186_000), passant.remaining(Color.WHITE, 0));

        Match promotion = new Match(Plays.game("8/P6k/8/8/8/8/8/K7", Color.WHITE), TimeControl.minutes(3, 2), time);
        promotion.start(0);
        assertEquals(Game.MoveResult.PROMOTION_REQUIRED,
                promotion.move(Color.WHITE, sq("a7"), sq("a8"), null, at(3_000)));
        assertEquals(Color.WHITE, promotion.running(), "выбор фигуры идёт за счёт игрока");
        assertEquals(Game.MoveResult.MOVED,
                promotion.move(Color.WHITE, sq("a7"), sq("a8"), Type.QUEEN, at(7_000)));
        assertEquals(at(175_000), promotion.remaining(Color.WHITE, at(7_000)));
        assertEquals(Color.BLACK, promotion.running());
    }

    @Test
    void rejectedInputKeepsTurnAndClock() {
        Match match = match(TimeControl.minutes(3, 2));
        assertEquals(Game.MoveResult.ILLEGAL_MOVE, move(match, "e2e5", at(1_000)));
        assertEquals(Game.MoveResult.WRONG_TURN,
                match.move(Color.BLACK, sq("e7"), sq("e5"), null, at(2_000)));
        assertEquals(Game.MoveResult.WRONG_TURN,
                match.move(Color.WHITE, sq("e7"), sq("e5"), null, at(2_000)), "чужая фигура");
        assertEquals(Color.WHITE, match.running());
        assertEquals(at(177_000), match.remaining(Color.WHITE, at(3_000)), "без прибавки");
        assertEquals(at(180_000), match.remaining(Color.BLACK, at(3_000)));
        assertEquals(Game.MoveResult.WRONG_TURN, new Match(TimeControl.minutes(3, 2), time)
                .move(Color.WHITE, sq("e2"), sq("e4"), null, 0), "до старта ход не проходит");
    }

    @Test
    void deadlineBoundaryIsExact() {
        Match early = match(TimeControl.minutes(1, 0));
        assertEquals(Game.MoveResult.MOVED, move(early, "e2e4", at(59_999)));

        Match exact = match(TimeControl.minutes(1, 0));
        assertEquals(Game.MoveResult.GAME_OVER, move(exact, "e2e4", at(60_000)));
        assertEquals(EndReason.TIMEOUT, exact.game.reason());
        assertEquals(Color.BLACK, exact.game.winner());
        assertTrue(exact.game.moves().isEmpty(), "позиция не меняется");

        Match late = match(TimeControl.minutes(1, 0));
        assertEquals(Game.MoveResult.GAME_OVER, move(late, "e2e4", at(60_001)));
        assertEquals(0, late.remaining(Color.WHITE, at(60_001)), "ноль остаётся нулём");
    }

    @Test
    void mateInTimeStaysMate() {
        Match match = match(TimeControl.minutes(1, 0));
        play(match, "f2f3 e7e5 g2g4", 0);
        assertEquals(Game.MoveResult.MOVED, move(match, "d8h4", at(59_999)));
        assertEquals(EndReason.CHECKMATE, match.game.reason());
        assertFalse(match.checkFlag(at(600_000)));
        assertEquals(EndReason.CHECKMATE, match.game.reason());
        assertNull(match.running());
    }

    @Test
    void flagFallsWithoutAnyInputOnce() {
        Match match = match(TimeControl.minutes(3, 2));
        play(match, "e2e4 e7e5", 0);
        assertFalse(match.checkFlag(at(181_999)));
        assertTrue(match.checkFlag(at(182_000)));
        assertFalse(match.checkFlag(at(182_001)), "одно завершение на матч");
        assertEquals(EndReason.TIMEOUT, match.game.reason());
        assertEquals(Color.BLACK, match.game.winner());
        CompletedGame result = match.completedGame().orElseThrow();
        assertEquals(TimeControl.minutes(3, 2), result.control());
        assertEquals(0, result.whiteLeftMillis());
        assertEquals(182_000, result.blackLeftMillis());
        assertEquals(result.id(), match.completedGame().orElseThrow().id());
        assertEquals(Game.MoveResult.GAME_OVER, match.resign(Color.WHITE, at(190_000)));
        assertEquals(EndReason.TIMEOUT, match.game.reason(), "поздние команды не меняют итог");
    }

    @Test
    void timeoutAgainstLoneKingIsDraw() {
        Match whiteFlags = new Match(Plays.game("4k3/8/8/8/8/8/8/3QK3", Color.WHITE), TimeControl.minutes(1, 0), time);
        whiteFlags.start(0);
        assertTrue(whiteFlags.checkFlag(at(60_000)));
        assertEquals(EndReason.TIMEOUT_NO_MATE, whiteFlags.game.reason());
        assertNull(whiteFlags.game.winner());

        Match blackFlags = new Match(Plays.game("4k3/8/8/8/8/8/8/3QK3", Color.BLACK), TimeControl.minutes(1, 0), time);
        blackFlags.start(0);
        assertTrue(blackFlags.checkFlag(at(60_000)));
        assertEquals(EndReason.TIMEOUT, blackFlags.game.reason());
        assertEquals(Color.WHITE, blackFlags.game.winner());
    }

    @Test
    void deadPositionFoundInBackgroundBeatsLaterFlag() {
        Queue<Runnable> owner = new ArrayDeque<>();
        Game game = Plays.game("4k3/8/8/8/8/8/3r4/4K3", Color.WHITE);
        Match match = new Match(game, TimeControl.minutes(1, 0), time);
        int[] updates = {0};
        match.checkDeadPositionsAsync(owner::add, () -> updates[0]++);
        match.start(0);
        assertEquals(Game.MoveResult.MOVED, move(match, "e1d2", at(1_000)));
        assertFalse(game.finished(), "проверка идёт в фоне");
        assertTrue(match.checkFlag(at(61_000)));
        assertEquals(EndReason.DEAD_POSITION, game.reason());
        assertEquals(at(60_000), match.remaining(Color.BLACK, at(61_000)), "часы остановлены в момент хода");
        assertEquals(1, updates[0]);
        while (!owner.isEmpty()) owner.remove().run();
        assertEquals(EndReason.DEAD_POSITION, game.reason());
    }

    @Test
    void drawOfferDoesNotStopTheOfferer() {
        Match match = match(TimeControl.minutes(3, 0));
        play(match, "e2e4 e7e5", 0);
        assertEquals(Game.MoveResult.MOVED, match.offer(Color.WHITE, at(1_000)));
        assertTrue(match.canPlay(Color.WHITE), "предложивший может ходить");
        assertTrue(match.canAnswer(Color.BLACK));
        assertEquals(Game.MoveResult.MOVED, move(match, "g1f3", at(2_000)));
        assertTrue(match.awaitingAnswer(), "после хода предложившего предложение остаётся");
        assertEquals(Color.BLACK, match.running(), "получатель думает за свой счёт");
        assertEquals(Game.MoveResult.MOVED, match.answer(Color.BLACK, true, at(5_000)));
        assertEquals(EndReason.AGREEMENT, match.game.reason());
        assertEquals(at(177_000), match.remaining(Color.BLACK, at(9_000)));

        Match ignored = match(TimeControl.minutes(3, 0));
        play(ignored, "e2e4 e7e5", 0);
        ignored.offer(Color.WHITE, 0);
        play(ignored, "g1f3 b8c6", 0);
        assertFalse(ignored.awaitingAnswer(), "ход получателя снимает предложение");
        assertEquals(Game.MoveResult.WRONG_TURN, ignored.answer(Color.BLACK, true, 0));

        Match declined = match(TimeControl.minutes(3, 0));
        play(declined, "e2e4 e7e5", 0);
        declined.offer(Color.WHITE, 0);
        assertEquals(Game.MoveResult.MOVED, declined.answer(Color.BLACK, false, 0));
        assertFalse(declined.awaitingAnswer());
        assertFalse(declined.game.finished());
    }

    @Test
    void pauseKeepsExactRemainderAndClosesInput() {
        Match match = match(TimeControl.minutes(3, 2));
        assertTrue(match.pause(at(10_000)));
        assertFalse(match.canPlay(Color.WHITE));
        assertEquals(Game.MoveResult.WRONG_TURN, move(match, "e2e4", at(20_000)));
        assertFalse(match.checkFlag(at(900_000)), "на паузе время стоит");
        assertTrue(match.resume(at(900_000)));
        assertEquals(at(170_000), match.remaining(Color.WHITE, at(900_000)));
        assertEquals(Color.WHITE, match.running());
        assertEquals(Game.MoveResult.MOVED, move(match, "e2e4", at(901_000)));
        assertEquals(at(171_000), match.remaining(Color.WHITE, at(901_000)));
    }

    @Test
    void freePlayHasNoClockEvents() {
        Match match = match(TimeControl.NONE);
        play(match, "e2e4 e7e5", at(1_000_000_000));
        assertFalse(match.checkFlag(Long.MAX_VALUE / 2));
        assertEquals(Long.MAX_VALUE, match.deadline());
        match.resign(Color.WHITE, 0);
        CompletedGame result = match.completedGame().orElseThrow();
        assertEquals(TimeControl.NONE, result.control());
    }

    @Test
    void networkCommandsUseTheReceptionMoment() {
        Match match = match(TimeControl.minutes(1, 0));
        assertEquals(Game.MoveResult.MOVED, match.play(Color.WHITE, "MOVE e2 e4 -", at(30_000)));
        long before = match.event();
        assertEquals(Game.MoveResult.GAME_OVER, match.play(Color.BLACK, "MOVE e7 e5 -", at(90_000)));
        assertEquals(EndReason.TIMEOUT, match.game.reason());
        assertTrue(match.event() > before);
        assertEquals(Game.MoveResult.GAME_OVER, match.play(Color.BLACK, "MOVE e7 e5 -", at(90_000)));
    }
}
