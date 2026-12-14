package chess.net;

import chess.storage.ClubRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.nio.channels.OverlappingFileLockException;
import java.nio.file.Path;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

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
                if (!event.startsWith("CONTACTS")) break;
            } while (!event.startsWith(prefix));
            assertTrue(event.startsWith(prefix), prefix + " -> " + event);
            return event;
        }
        @Override public void close() { client.close(); }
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
            a.send("INVITE Марат");
            a.await("ERROR");
            a.send("FIND марат");
            a.await("FOUND Марат 1200 new");
            a.send("ADD Марат");
            b.await("CONTACTS incoming:Оля");
            b.send("ACCEPT Оля");
            a.await("CONTACTS friend:Марат");
            a.send("INVITE Марат");
            b.await("CONTACTS friend:Оля:1200:invited");
            b.send("START Оля");
            var start = a.await("START ");
            assertEquals(start.split(" ")[1], b.await("START ").split(" ")[1]);
            b.send("PLAY RESIGN");
            b.await("ERROR");
            a.send("PLAY MOVE e2 e5 -");
            a.await("ERROR");
            a.send("PLAY MOVE e2 e4 -");
            a.await("PLAY ");
            b.await("PLAY ");
            b.send("PLAY RESIGN");
            a.await("PLAY ");
            b.await("PLAY ");
            a.await("SCORE 1216 16");
            b.await("SCORE 1184 -16");
            b.send("PLAY RESIGN");
            b.await("ERROR");
            a.send("LEAVE");
            b.send("LEAVE");
            a.await("CONTACTS friend:Марат:1184:online");
            a.send("INVITE Марат");
            b.await("CONTACTS friend:Оля:1216:invited");
            b.send("START Оля");
            a.await("START ");
            b.await("START ");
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

    @Test void rejectsIncorrectCertificateAndAccessKey() throws Exception {
        try (var club = new ClubServer(folder.resolve("club.sqlite"), LOCAL)) {
            String code = club.code();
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
