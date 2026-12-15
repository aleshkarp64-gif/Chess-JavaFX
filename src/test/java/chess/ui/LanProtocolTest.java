package chess.ui;

import chess.game.ColorChoice;
import chess.game.EndReason;
import chess.game.Piece.Color;
import chess.game.Square;
import chess.game.TimeControl;
import chess.game.TimeSource;
import chess.net.InviteCode;
import chess.net.LanLink;
import org.junit.jupiter.api.Test;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.*;

/** Протокол прямой партии без сокетов: сообщения доставляются вручную, время двигается вручную. */
class LanProtocolTest {
    private final AtomicLong now = new AtomicLong();
    private final TimeSource time = now::get;
    private final ConcurrentLinkedQueue<Runnable> events = new ConcurrentLinkedQueue<>();
    private final Deque<String> toGuest = new ArrayDeque<>();
    private final Deque<String> toHost = new ArrayDeque<>();
    private final Side host = new Side();
    private final Side guest = new Side();
    private final LanSession creator = new LanSession(true, time, events::add, host);
    private final LanSession visitor = new LanSession(false, time, events::add, guest);

    /** Что видит один игрок. */
    private static final class Side implements LanSession.Screen {
        final List<LanGame> games = new ArrayList<>();
        TimeControl offered;
        ColorChoice offeredColor;
        String ended;
        boolean refused;
        int updates;

        @Override public void conditions(TimeControl control, ColorChoice hostColor) {
            offered = control;
            offeredColor = hostColor;
        }
        @Override public void guestJoined() {}
        @Override public void refused() { refused = true; }
        @Override public void started(LanGame game) { games.add(game); }
        @Override public void update() { updates++; }
        @Override public void ended(String message) { ended = message; }

        LanGame game() { return games.getLast(); }
    }

    LanProtocolTest() {
        creator.attach(toGuest::add, () -> {});
        visitor.attach(toHost::add, () -> {});
    }

    private void ms(long millis) {
        now.addAndGet(millis * 1_000_000);
    }

    private static long at(long millis) {
        return millis * 1_000_000;
    }

    /** Доставляет всё, что накопилось в обе стороны, пока очереди не опустеют. */
    private void deliver() {
        while (!toGuest.isEmpty() || !toHost.isEmpty() || !events.isEmpty()) {
            while (!events.isEmpty()) events.remove().run();
            while (!toHost.isEmpty()) creator.received(toHost.remove(), now.get());
            while (!toGuest.isEmpty()) visitor.received(toGuest.remove(), now.get());
        }
    }

    private void open(TimeControl control, ColorChoice color) {
        creator.conditions(control, color);
        creator.connected(UUID.randomUUID());
        deliver();
        assertEquals(control, guest.offered, "гость видит условия до старта");
        assertEquals(color, guest.offeredColor);
        visitor.accept();
        deliver();
    }

    private static void move(LanGame game, String move) {
        assertEquals(chess.game.Game.MoveResult.MOVED, game.move(Square.fromAddress(move.substring(0, 2)),
                Square.fromAddress(move.substring(2, 4)), null), move);
    }

    @Test
    void creatorCanPlayBlackAndClocksStartWhenBothBoardsAreReady() {
        creator.conditions(TimeControl.minutes(3, 2), ColorChoice.BLACK);
        creator.connected(UUID.randomUUID());
        deliver();
        ms(5_000); // Гость думает над условиями — время подключения не расходуется.
        visitor.accept();
        while (!toHost.isEmpty()) creator.received(toHost.remove(), now.get());
        while (!toGuest.isEmpty() && !toGuest.peek().startsWith("START")) visitor.received(toGuest.remove(), now.get());
        visitor.received(toGuest.remove(), now.get());
        assertFalse(host.game().started(), "создатель ждёт готовности гостя");
        ms(3_000);
        deliver();
        LanGame black = host.game();
        LanGame white = guest.game();
        assertEquals(Color.BLACK, black.player);
        assertEquals(Color.WHITE, white.player);
        assertEquals(black.id, white.id);
        assertTrue(black.started() && white.started());
        assertEquals(at(180_000), white.match().remaining(Color.WHITE, now.get()));
        assertEquals(Color.WHITE, white.match().running());

        ms(5_000);
        move(white, "e2e4");
        assertTrue(white.game.moves().isEmpty(), "гость ждёт подтверждения");
        assertFalse(white.canPlay());
        deliver();
        assertEquals(1, white.game.moves().size());
        assertEquals(at(177_000), black.match().remaining(Color.WHITE, now.get()));
        assertEquals(at(177_000), white.match().remaining(Color.WHITE, now.get()));
        ms(4_000);
        move(black, "e7e5");
        deliver();
        assertEquals(at(178_000), white.match().remaining(Color.BLACK, now.get()));
        assertEquals(at(177_000), white.match().remaining(Color.WHITE, now.get()));
        assertEquals(2, black.game.moves().size());
    }

    @Test
    void duplicatesStaleEventsAndClientTimeAreRejected() {
        open(TimeControl.minutes(3, 2), ColorChoice.WHITE);
        LanGame white = host.game();
        LanGame black = guest.game();
        ms(1_000);
        move(white, "e2e4");
        String event = toGuest.peekFirst();
        deliver();
        visitor.received(event, now.get());
        visitor.received(event.replace(white.id.toString(), UUID.randomUUID().toString()), now.get());
        int updates = guest.updates;
        visitor.received("SYNC " + white.id + " 1 178000 180000 BLACK", now.get());
        assertEquals(updates, guest.updates, "сверка не перерисовывает экран партии");
        assertEquals(at(178_000), black.match().remaining(Color.WHITE, now.get()));
        assertEquals(1, black.game.moves().size(), "повтор и чужая партия не меняют позицию");
        assertTrue(black.connected());

        toHost.add("ACT " + white.id + " MOVE e7 e5 - 999999");
        deliver();
        assertEquals(1, white.game.moves().size(), "заявленное клиентом время не принимается");
        assertEquals(at(180_000), white.match().remaining(Color.BLACK, now.get()));
        toHost.add("ACT " + UUID.randomUUID() + " MOVE e7 e5 -");
        deliver();
        assertEquals(1, white.game.moves().size());
        move(black, "e7e5");
        deliver();
        assertEquals(2, white.game.moves().size());
        assertEquals(at(182_000), white.match().remaining(Color.BLACK, now.get()), "одна прибавка");
    }

    @Test
    void flagIsDecidedByCreatorAndReachesGuestOnce() {
        open(TimeControl.minutes(1, 0), ColorChoice.BLACK);
        LanGame black = host.game();
        LanGame white = guest.game();
        ms(60_500);
        assertTrue(white.awaitingVerdict(Color.WHITE, now.get()), "у гостя ноль, ждём ведущего");
        assertFalse(white.canPlay());
        assertTrue(white.completedGame().isEmpty(), "копия сама итог не объявляет");
        black.checkClockNow();
        deliver();
        black.checkClockNow();
        assertTrue(toGuest.isEmpty(), "одно завершение");
        assertEquals(EndReason.TIMEOUT, white.game.reason());
        assertEquals(Color.BLACK, white.game.winner());
        var mine = black.completedGame().orElseThrow();
        var theirs = white.completedGame().orElseThrow();
        assertEquals(mine.id(), theirs.id());
        assertEquals(mine.finishedAt(), theirs.finishedAt());
        assertEquals(mine.reason(), theirs.reason());
        assertEquals(0, theirs.whiteLeftMillis());
        assertEquals(60_000, theirs.blackLeftMillis());
        assertEquals(TimeControl.minutes(1, 0), theirs.control());
    }

    @Test
    void drawOfferLetsTheOffererKeepPlaying() {
        open(TimeControl.minutes(3, 0), ColorChoice.BLACK);
        LanGame black = host.game();
        LanGame white = guest.game();
        move(white, "e2e4");
        deliver();
        move(black, "e7e5");
        deliver();
        white.offerDraw();
        deliver();
        assertTrue(black.canAnswer());
        assertTrue(white.canPlay(), "предложение не блокирует ход предложившего");
        move(white, "g1f3");
        deliver();
        assertTrue(black.canAnswer(), "после хода предложившего предложение в силе");
        black.answerDraw(true);
        deliver();
        assertEquals(EndReason.AGREEMENT, white.game.reason());
        assertEquals(white.completedGame().orElseThrow().id(), black.completedGame().orElseThrow().id());
    }

    @Test
    void rematchDeclineAcceptAndSimultaneousRequests() {
        open(TimeControl.minutes(3, 2), ColorChoice.BLACK);
        LanGame first = host.game();
        guest.game().resign();
        deliver();
        assertEquals(EndReason.RESIGNATION, first.game.reason());

        visitor.requestRematch();
        deliver();
        assertEquals(LanGame.Rematch.RECEIVED, creator.rematch());
        creator.answerRematch(false);
        deliver();
        assertEquals(LanGame.Rematch.DECLINED, visitor.rematch());
        assertSame(first, host.game(), "при отказе доска не сброшена");

        visitor.requestRematch();
        deliver();
        creator.answerRematch(true);
        deliver();
        LanGame second = host.game();
        assertNotEquals(first.id, second.id);
        assertEquals(Color.WHITE, second.player, "цвета поменялись");
        assertEquals(Color.BLACK, guest.game().player);
        assertTrue(second.started());
        assertEquals(at(180_000), second.match().remaining(Color.WHITE, now.get()));
        assertTrue(second.game.moves().isEmpty());

        second.resign();
        deliver();
        int before = host.games.size();
        creator.requestRematch();
        visitor.requestRematch();
        deliver();
        assertEquals(before + 1, host.games.size(), "одновременные запросы дают одну партию");
        assertEquals(Color.BLACK, host.game().player);
        assertEquals(Color.WHITE, guest.game().player);
        assertEquals(host.game().id, guest.game().id);

        // Позднее событие первой партии не трогает реванш.
        visitor.received("EV " + first.id + " 99 1 1 - WHITE RESIGN", now.get());
        assertTrue(guest.game().connected());
        assertFalse(guest.game().game.finished());
    }

    @Test
    void randomColorIsDrawnOnceByTheCreator() {
        open(TimeControl.NONE, ColorChoice.RANDOM);
        assertEquals(host.game().player.opposite(), guest.game().player);
        assertFalse(host.game().match().timed());
        assertTrue(guest.game().started());
    }

    @Test
    void disconnectsGiveNoFalseResultButKeepAnExpiredFlag() {
        creator.conditions(TimeControl.minutes(1, 0), ColorChoice.WHITE);
        creator.connected(UUID.randomUUID());
        deliver();
        visitor.disconnected(LanLink.Ending.LOST);
        assertNotNull(guest.ended, "обрыв до старта — без партии");
        assertTrue(guest.games.isEmpty());

        var second = new LanProtocolTest();
        second.open(TimeControl.minutes(1, 0), ColorChoice.WHITE);
        second.ms(30_000);
        second.creator.disconnected(LanLink.Ending.LOST);
        assertTrue(second.host.game().completedGame().isEmpty(), "обрыв во время игры прерывает без итога");

        var third = new LanProtocolTest();
        third.open(TimeControl.minutes(1, 0), ColorChoice.WHITE);
        third.ms(61_000);
        third.creator.disconnected(LanLink.Ending.LOST);
        var result = third.host.game().completedGame().orElseThrow();
        assertEquals(EndReason.TIMEOUT, result.reason(), "просрочка наступила раньше обрыва");
    }

    @Test
    void invalidConditionsAndUnknownMessagesCloseBeforeStart() {
        visitor.received("OFFER " + UUID.randomUUID() + " 9000 0 WHITE", 0);
        assertNotNull(guest.ended);
        assertTrue(guest.ended.contains("обновите оба приложения"));
    }

    @Test
    void inviteCodesCarryTheProtocolVersion() throws Exception {
        var invite = new InviteCode((Inet4Address) InetAddress.getByName("192.168.1.20"), 50123, 0x1234abcd);
        String code = invite.encode();
        assertEquals(15, code.length());
        assertEquals(invite, InviteCode.parse(code));
        assertThrows(InviteCode.OtherVersion.class, () -> InviteCode.parse("wKgBFMOLEjSrzQ"), "код 1.4.1");
        assertThrows(IllegalArgumentException.class, () -> InviteCode.parse("abc"));
    }

    @Test
    void twentyPliesWithDelayedRenderingStayInSync() {
        open(TimeControl.minutes(3, 2), ColorChoice.WHITE);
        LanGame white = host.game();
        LanGame black = guest.game();
        String[] line = "g1f3 g8f6 f3g1 f6g8 b1c3 b8c6 c3b1 c6b8 e2e3 e7e6 d1e2 d8e7 e2d1 e7d8 f1e2 f8e7 e2f1 e7f8 a2a3 a7a6"
                .split(" ");
        for (int i = 0; i < line.length; i++) {
            ms(700 + 37L * i);
            move(i % 2 == 0 ? white : black, line[i]);
            if (i % 2 == 0) {
                // Окно гостя занято отрисовкой 2 секунды: кадр принят вовремя, обработан позже.
                long stamped = now.get();
                ms(2_000);
                while (!toGuest.isEmpty()) visitor.received(toGuest.remove(), stamped);
            }
            deliver();
        }
        assertEquals(20, white.game.moves().size());
        assertEquals(20, black.game.moves().size());
        for (Color side : Color.values()) {
            long difference = Math.abs(white.match().remaining(side, now.get()) - black.match().remaining(side, now.get()));
            assertTrue(difference <= at(250), side + " расходится на " + difference / 1_000_000 + " мс");
        }
        assertEquals(white.match().running(), black.match().running());
        assertEquals(white.game.turn(), black.game.turn());
    }
}
