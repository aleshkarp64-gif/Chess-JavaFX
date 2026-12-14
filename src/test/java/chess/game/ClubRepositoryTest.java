package chess.game;

import chess.storage.ClubRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class ClubRepositoryTest {
    @TempDir Path folder;

    @Test
    void accountsArePersistentAndSaltsAreDistinct() throws Exception {
        var path = folder.resolve("club.sqlite");
        var db = new ClubRepository(path);
        String password = "test only 123";
        assertThrows(IllegalArgumentException.class, () -> db.register("Игрок", "short"));
        var me = db.register("Игрок", password);
        db.register("Друг", password);
        assertThrows(IllegalArgumentException.class, () -> db.register("игроК", password));
        assertThrows(IllegalArgumentException.class, () -> db.login("Игрок", "wrong-password"));
        assertEquals(me, new ClubRepository(path).login("ИГРОК", password));
        try (var connection = DriverManager.getConnection("jdbc:sqlite:" + path);
             var query = connection.createStatement();
             var rows = query.executeQuery("SELECT COUNT(DISTINCT salt), COUNT(DISTINCT password_hash) FROM players")) {
            assertTrue(rows.next());
            assertEquals(2, rows.getInt(1));
            assertEquals(2, rows.getInt(2));
        }
    }

    @Test
    void onlyRecipientCanAcceptAndReverseRequestsCannotDuplicateFriendship() throws Exception {
        var path = folder.resolve("club.sqlite");
        var db = new ClubRepository(path);
        var a = db.register("Anna", "club-pass");
        var b = db.register("Boris", "club-pass");
        assertEquals(b, db.find("boRIS"));
        assertThrows(IllegalArgumentException.class, () -> db.request(a.id(), a.id()));
        db.request(a.id(), b.id());
        assertEquals("incoming", db.contacts(b.id()).getFirst().relation());
        assertThrows(IllegalArgumentException.class, () -> db.request(b.id(), a.id()));
        assertThrows(IllegalArgumentException.class, () -> db.respond(a.id(), b.id(), true));
        db.respond(b.id(), a.id(), false);
        assertTrue(db.contacts(a.id()).isEmpty());
        db.request(b.id(), a.id());
        db.respond(a.id(), b.id(), true);
        assertEquals("friend", new ClubRepository(path).contacts(b.id()).getFirst().relation());
        assertEquals(b, db.contacts(a.id()).getFirst().player());
        assertThrows(IllegalArgumentException.class, () -> db.request(a.id(), b.id()));
    }

    @Test
    void resultCannotBeCountedTwiceAndBothRatingsRollBackTogether() throws Exception {
        var path = folder.resolve("club.sqlite");
        var db = new ClubRepository(path);
        var a = db.register("Anna", "club-pass");
        var b = db.register("Boris", "club-pass");
        Game game = new Game();
        Plays.play(game, "f2f3 e7e5 g2g4 d8h4");
        var mate = game.completedGame().orElseThrow();
        var id = UUID.randomUUID();
        assertEquals(new ClubRepository.Score(1184, 1216, -16), db.finish(id, a.id(), b.id(), mate));
        assertThrows(SQLException.class, () -> db.finish(id, a.id(), b.id(), mate));
        try (var connection = DriverManager.getConnection("jdbc:sqlite:" + path);
             var statement = connection.createStatement()) {
            statement.executeUpdate("""
                    CREATE TRIGGER fail_black BEFORE UPDATE ON players
                    WHEN OLD.nick='Boris' BEGIN SELECT RAISE(ABORT, 'simulated failure'); END
                    """);
        }
        assertThrows(SQLException.class, () -> db.finish(UUID.randomUUID(), a.id(), b.id(), mate));
        assertEquals(1184, db.find("Anna").elo());
        assertEquals(1216, db.find("Boris").elo());
    }

    @Test
    void expectationMattersEvenForADraw() {
        assertEquals(0, Elo.whiteDelta(1200, 1200, null));
        assertEquals(1, Elo.whiteDelta(1184, 1216, null));
        assertEquals(-1, Elo.whiteDelta(1216, 1184, null));
        assertEquals(29, Elo.whiteDelta(1000, 1400, Piece.Color.WHITE));
    }
}
