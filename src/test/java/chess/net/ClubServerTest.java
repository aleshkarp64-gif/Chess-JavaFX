package chess.net;

import chess.game.TimeSource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.nio.channels.OverlappingFileLockException;
import java.nio.file.Path;
import java.sql.DriverManager;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.*;

class ClubServerTest {
    @TempDir Path folder;
    private static final Inet4Address LOCAL;
    static {
        try {
            LOCAL = (Inet4Address) InetAddress.getByName("127.0.0.1");
        } catch (Exception e) {
            throw new AssertionError(e);
        }
    }

    private static class Window implements AutoCloseable {
        final LinkedBlockingQueue<String> messages = new LinkedBlockingQueue<>();
        final ClubClient client;
        Window(String code) {
            client = new ClubClient(code, Runnable::run, messages::add, () -> messages.add("OFFLINE"));
        }
        void send(String line) { client.send(line); }
        String await(String prefix) throws InterruptedException {
            String event;
            do {
                event = messages.poll(8, TimeUnit.SECONDS);
                assertNotNull(event, prefix);
                if (!event.startsWith("CONTACTS") && !event.startsWith("SYNC")) break;
            } while (!event.startsWith(prefix));
            assertTrue(event.startsWith(prefix), prefix + " -> " + event);
            return event;
        }
        /** Ждёт prefix, допуская перед ним сообщения optional. */
        String awaitAfter(String prefix, String optional) throws InterruptedException {
            String event;
            do {
                event = messages.poll(8, TimeUnit.SECONDS);
                assertNotNull(event, prefix);
            } while (!event.startsWith(prefix) && (event.startsWith(optional) || event.startsWith("CONTACTS")
                    || event.startsWith("SYNC")));
            assertTrue(event.startsWith(prefix), prefix + " -> " + event);
            return event;
        }

        /** Ничего, кроме служебных обновлений, за короткое время не пришло. */
        void quiet() throws InterruptedException {
            String event;
            while ((event = messages.poll(300, TimeUnit.MILLISECONDS)) != null) {
                assertTrue(event.startsWith("CONTACTS") || event.startsWith("SYNC"), event);
            }
        }
        @Override public void close() { client.close(); }
    }

    /** Двое друзей в клубе, готовые к приглашению. */
    private static void friends(Window a, Window b, String first, String second) throws InterruptedException {
        a.await("READY");
        b.await("READY");
        a.send("REGISTER " + first + " pass word123");
        a.await("USER " + first + " 1200");
        b.send("REGISTER " + second + " secret123");
        b.await("USER " + second + " 1200");
        a.send("ADD " + second);
        b.await("CONTACTS incoming:" + first);
        b.send("ACCEPT " + first);
        a.await("CONTACTS friend:" + second);
    }

    /** Приглашение с условиями, согласие и общий старт. Возвращает номер партии. */
    private static String start(Window inviter, Window guest, String guestNick, String inviterNick,
                                String terms) throws InterruptedException {
        inviter.send("INVITE " + guestNick + " " + terms);
        String invited = guest.await("INVITED " + inviterNick);
        assertTrue(invited.endsWith(terms), invited);
        guest.send("START " + inviterNick);
        String id = inviter.await("START ").split(" ")[1];
        assertEquals(id, guest.await("START ").split(" ")[1]);
        inviter.send("READY " + id);
        guest.send("READY " + id);
        inviter.await("GO " + id);
        guest.await("GO " + id);
        return id;
    }

    @Test void serverVerifiesTurnsAndKeepsRatingsAfterRestart() throws Exception {
        Path database = folder.resolve("club.sqlite");
        try (var club = new ClubServer(database, LOCAL);
             var a = new Window(club.code()); var b = new Window(club.code())) {
            assertThrows(OverlappingFileLockException.class, () -> new ClubServer(database, LOCAL));
            a.await("READY");
            b.await("READY");
            a.send("ADD Марат");
            a.await("ERROR");
            a.send("REGISTER Оля pass word123");
            a.await("USER Оля 1200");
            b.send("REGISTER Марат secret123");
            b.await("USER Марат 1200");
            a.send("INVITE Марат 180000 2000 WHITE");
            a.await("ERROR");
            a.send("FIND марат");
            a.await("FOUND Марат 1200 new");
            a.send("ADD Марат");
            b.await("CONTACTS incoming:Оля");
            b.send("ACCEPT Оля");
            a.await("CONTACTS friend:Марат");
            for (String bad : new String[]{"Марат", "Марат 9000 0 WHITE",
                    "Марат 10800001 0 WHITE", "Марат 180000 61000 WHITE", "Марат 180000 2000 GREEN", "Марат abc 0 WHITE"}) {
                a.send("INVITE " + bad);
                a.await("ERROR");
            }
            String id = start(a, b, "Марат", "Оля", "180000 2000 WHITE");
            b.send("ACT " + id + " RESIGN");
            b.await("NACK " + id);
            a.send("ACT " + id + " MOVE e2 e5 -");
            a.await("NACK " + id);
            a.send("ACT " + id + " MOVE e2 e4 -");
            String event = a.await("EV " + id + " 1 ");
            assertTrue(event.endsWith(" WHITE MOVE e2 e4 -"), event);
            assertEquals(event, b.await("EV "));
            b.send("ACT " + id + " RESIGN");
            a.await("EV " + id + " 2 ");
            b.await("EV " + id + " 2 ");
            a.await("RESULT " + id + " 2 RESIGNATION WHITE");
            b.await("RESULT " + id + " 2 RESIGNATION WHITE");
            a.await("SCORE 1216 16");
            b.await("SCORE 1184 -16");
            b.send("ACT " + id + " RESIGN");
            b.await("NACK ");
            a.send("LEAVE");
            b.await("REMATCH-GONE " + id);
            b.send("LEAVE");
            a.await("CONTACTS friend:Марат:1184:online");
            start(a, b, "Марат", "Оля", "180000 2000 WHITE");
            b.close();
            a.await("ABORT ");
        }
        try (var reopened = new ClubServer(database, LOCAL); var other = new Window(reopened.code())) {
            other.await("READY");
            other.send("LOGIN оля pass word123");
            other.await("USER Оля 1216");
            other.await("CONTACTS friend:Марат:1184:offline");
        }
    }

    @Test void serverDecidesTimeoutOnceAndRecordsOneRatedGame() throws Exception {
        Path database = folder.resolve("club.sqlite");
        AtomicLong now = new AtomicLong();
        TimeSource time = now::get;
        try (var club = new ClubServer(database, LOCAL, time);
             var a = new Window(club.code()); var b = new Window(club.code())) {
            friends(a, b, "Алия", "Данияр");
            // Приглашающая просит чёрных: цвет не зависит от того, кто пригласил.
            String id = start(a, b, "Данияр", "Алия", "180000 2000 BLACK");
            String[] line = {"b:MOVE e2 e4 -", "a:MOVE e7 e5 -", "b:OFFER", "b:MOVE g1 f3 -", "a:MOVE b8 c6 -"};
            for (int i = 0; i < line.length; i++) {
                (line[i].startsWith("a") ? a : b).send("ACT " + id + " " + line[i].substring(2));
                String event = a.await("EV " + id + " " + (i + 1) + " ");
                assertEquals(event, b.await("EV "));
                if (i == 3) assertTrue(event.endsWith("WHITE MOVE g1 f3 -"), "предложивший ничью ходит: " + event);
            }
            now.addAndGet(200_000_000_000L);
            club.checkClocks();
            String flag = a.await("EV " + id + " 6 ");
            assertTrue(flag.endsWith(" WHITE FLAG"), flag);
            assertTrue(a.await("RESULT " + id).contains(" TIMEOUT BLACK 0 "));
            b.await("EV " + id + " 6 ");
            b.await("RESULT " + id);
            b.await("SCORE 1184 -16");
            a.await("SCORE 1216 16");
            club.checkClocks();
            b.send("ACT " + id + " MOVE f1 c4 -");
            b.await("NACK " + id);
            a.quiet();
            try (var connection = DriverManager.getConnection("jdbc:sqlite:" + database);
                 var query = connection.createStatement();
                 var rows = query.executeQuery("""
                         SELECT COUNT(*), MAX(g.reason), MAX(c.initial_ms), MAX(c.white_left_ms)
                         FROM rated_games g JOIN rated_game_clocks c ON c.game_id = g.id""")) {
                assertTrue(rows.next());
                assertEquals(1, rows.getInt(1), "одна рейтинговая запись");
                assertEquals("TIMEOUT", rows.getString(2));
                assertEquals(180_000, rows.getLong(3));
                assertEquals(0, rows.getLong(4));
            }
        }
    }

    @Test void declinedInvitationAndRematchesSwapColors() throws Exception {
        try (var club = new ClubServer(folder.resolve("club.sqlite"), LOCAL);
             var a = new Window(club.code()); var b = new Window(club.code())) {
            friends(a, b, "Алия", "Данияр");
            a.send("INVITE Данияр 300000 0 RANDOM");
            b.await("INVITED Алия");
            b.send("CANCEL");
            a.await("CONTACTS friend:Данияр:1200:online");
            a.send("INVITE Данияр 300000 0 RANDOM");
            b.await("INVITED Алия");
            a.send("CANCEL");
            b.await("CONTACTS friend:Алия:1200:online");
            b.send("START Алия");
            b.await("ERROR");

            String id = start(a, b, "Данияр", "Алия", "300000 0 WHITE");
            a.send("ACT " + id + " RESIGN");
            for (Window w : new Window[]{a, b}) {
                w.await("EV " + id + " 1 ");
                w.await("RESULT " + id);
                w.await("SCORE ");
            }
            a.send("REMATCH " + id);
            b.await("REMATCH-OFFER " + id);
            b.send("REMATCH-NO " + id);
            a.await("REMATCH-DECLINED " + id);
            a.send("REMATCH " + id);
            b.await("REMATCH-OFFER " + id);
            b.send("REMATCH " + id);
            String[] second = a.await("START ").split(" ");
            assertEquals("BLACK", second[2], "в реванше цвета поменялись");
            assertEquals("300000", second[5]);
            assertEquals("WHITE", b.await("START ").split(" ")[2]);
            assertNotEquals(id, second[1]);
            a.send("READY " + second[1]);
            b.send("READY " + second[1]);
            a.await("GO " + second[1]);
            b.await("GO " + second[1]);
            b.send("ACT " + id + " MOVE e2 e4 -"); // Команда прежней партии.
            b.send("ACT " + second[1] + " RESIGN");
            for (Window w : new Window[]{a, b}) {
                w.await("EV " + second[1] + " 1 ");
                w.await("RESULT " + second[1]);
                w.await("SCORE ");
            }
            // Одновременные запросы: сервер обрабатывает их по очереди и создаёт одну партию.
            b.send("REMATCH " + second[1]);
            a.send("REMATCH " + second[1]);
            String third = a.awaitAfter("START ", "REMATCH-OFFER");
            assertEquals(third.split(" ")[1], b.awaitAfter("START ", "REMATCH-OFFER").split(" ")[1]);
            assertEquals("WHITE", third.split(" ")[2], "два реванша подряд — снова смена");
        }
    }

    @Test void rejectsIncorrectCertificateAccessKeyAndOldCodes() throws Exception {
        try (var club = new ClubServer(folder.resolve("club.sqlite"), LOCAL)) {
            String code = club.code();
            assertNull(ClubClient.problem(code));
            assertTrue(ClubClient.problem("C" + code.substring(1)).contains("обновите оба приложения"));
            for (int index : new int[]{12, 40}) {
                String invalid = code.substring(0, index) + (code.charAt(index) == 'A' ? 'B' : 'A')
                        + code.substring(index + 1);
                try (var guest = new Window(invalid)) {
                    guest.await("OFFLINE");
                }
            }
        }
    }
}
