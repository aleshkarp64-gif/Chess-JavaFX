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

    @Test
    void timedResultStoresControlWithRatingInOneTransaction() throws Exception {
        var path = folder.resolve("club.sqlite");
        try (var connection = DriverManager.getConnection("jdbc:sqlite:" + path);
             var statement = connection.createStatement()) {
            // Таблицы клуба версии 1.4.1, ещё без часов.
            statement.executeUpdate("""
                    CREATE TABLE players (id INTEGER PRIMARY KEY, nick TEXT NOT NULL, nick_key TEXT NOT NULL UNIQUE,
                        salt BLOB NOT NULL, password_hash BLOB NOT NULL, elo INTEGER NOT NULL DEFAULT 1200)""");
            statement.executeUpdate("""
                    CREATE TABLE rated_games (id TEXT PRIMARY KEY NOT NULL, finished_at_ms INTEGER NOT NULL,
                        white_id INTEGER NOT NULL REFERENCES players(id), black_id INTEGER NOT NULL REFERENCES players(id),
                        white_before INTEGER NOT NULL, black_before INTEGER NOT NULL, white_delta INTEGER NOT NULL,
                        result TEXT NOT NULL, reason TEXT NOT NULL, CHECK(white_id <> black_id))""");
        }
        var db = new ClubRepository(path);
        var a = db.register("Anna", "club-pass");
        var b = db.register("Boris", "club-pass");
        var match = new chess.net.Match(TimeControl.minutes(3, 2), new ManualTime());
        match.start(0);
        assertTrue(match.checkFlag(ManualTime.at(180_000)));
        var result = match.completedGame().orElseThrow();
        assertEquals(EndReason.TIMEOUT, result.reason());
        var score = new ClubRepository(path).finish(result.id(), a.id(), b.id(), result);
        assertEquals(1184, score.white());
        assertEquals(1216, score.black());
        assertThrows(SQLException.class, () -> db.finish(result.id(), a.id(), b.id(), result));
        try (var connection = DriverManager.getConnection("jdbc:sqlite:" + path);
             var query = connection.createStatement();
             var rows = query.executeQuery("""
                     SELECT c.initial_ms, c.increment_ms, c.white_left_ms, c.black_left_ms, g.reason
                     FROM rated_game_clocks c JOIN rated_games g ON g.id = c.game_id""")) {
            assertTrue(rows.next());
            assertEquals(180_000, rows.getLong(1));
            assertEquals(2_000, rows.getLong(2));
            assertEquals(0, rows.getLong(3));
            assertEquals(180_000, rows.getLong(4));
            assertEquals("TIMEOUT", rows.getString(5));
            assertFalse(rows.next());
        }
        assertEquals(1184, db.find("Anna").elo(), "повтор не изменил рейтинг");
    }
}
