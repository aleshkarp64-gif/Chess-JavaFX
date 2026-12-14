package chess.game;

import chess.storage.GameRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.time.Instant;
import java.util.List;

import static chess.game.Plays.play;
import static org.junit.jupiter.api.Assertions.*;

class GameRepositoryTest {
    @TempDir
    Path folder;

    @Test
    void reopenedDatabaseKeepsBothOutcomesAndIgnoresDuplicateSave() throws Exception {
        Path database = folder.resolve("history.sqlite");
        String foolMate = "f2f3 e7e5 g2g4 d8h4";
        Game game = new Game();
        play(game, foolMate);
        CompletedGame mate = dated(game, "2026-12-14T10:01:02.345Z");
        game.newGame();
        play(game, "e2e4 e7e5");
        assertTrue(game.agreeDraw());
        CompletedGame draw = dated(game, "2026-12-14T10:02:03.456Z");

        GameRepository repository = new GameRepository(database);
        repository.save(draw);
        repository.save(mate);
        repository.save(mate);

        GameRepository reopened = new GameRepository(database);
        reopened.save(mate);
        assertEquals(List.of(summary(draw), summary(mate)), reopened.history());
        try (var connection = DriverManager.getConnection("jdbc:sqlite:" + database);
             var statement = connection.createStatement();
             var rows = statement.executeQuery("SELECT COUNT(*) FROM game_moves")) {
            assertTrue(rows.next());
            assertEquals(6, rows.getInt(1));
        }

        game.newGame();
        play(game, foolMate);
        CompletedGame replay = dated(game, "2026-12-14T10:03:04.567Z");
        reopened.save(replay);
        assertEquals(List.of(summary(replay), summary(draw), summary(mate)), reopened.history());
    }

    @Test
    void savesIntendedMoveSeparatelyFromPlayedMoves() throws Exception {
        Game game = new Game();
        play(game, "g1f3 g8f6 f3g1 f6g8 g1f3 g8f6 f3g1");
        assertTrue(game.claimDrawBefore(game.claimMoves().getFirst()));
        Path database = folder.resolve("history.sqlite");
        new GameRepository(database).save(game.completedGame().orElseThrow());

        try (var connection = DriverManager.getConnection("jdbc:sqlite:" + database);
             var statement = connection.createStatement();
             var rows = statement.executeQuery("SELECT * FROM game_moves ORDER BY ply")) {
            assertTrue(rows.next());
            assertEquals(0, rows.getInt("ply"));
            assertEquals("f6", rows.getString("from_square"));
            assertEquals("g8", rows.getString("to_square"));
            assertEquals("BLACK", rows.getString("piece_color"));
            assertEquals("KNIGHT", rows.getString("piece_type"));
            assertNull(rows.getString("captured_type"));
            for (int i = 1; i <= 7; i++) {
                assertTrue(rows.next());
                assertEquals(i, rows.getInt("ply"));
            }
            assertFalse(rows.next());
        }
    }

    @Test
    void rollsBackIfWritingAMoveFails() throws Exception {
        Path database = folder.resolve("history.sqlite");
        GameRepository repository = new GameRepository(database);
        assertTrue(repository.history().isEmpty());
        try (var connection = DriverManager.getConnection("jdbc:sqlite:" + database);
             var statement = connection.createStatement()) {
            statement.executeUpdate("""
                    CREATE TRIGGER reject_second_move BEFORE INSERT ON game_moves
                    WHEN NEW.ply = 2 BEGIN SELECT RAISE(ABORT, 'simulated write error'); END
                    """);
        }
        Game game = new Game();
        play(game, "e2e4 e7e5");
        assertTrue(game.agreeDraw());
        assertThrows(SQLException.class, () -> repository.save(game.completedGame().orElseThrow()));
        assertTrue(repository.history().isEmpty());
        try (var connection = DriverManager.getConnection("jdbc:sqlite:" + database);
             var statement = connection.createStatement();
             var rows = statement.executeQuery("SELECT COUNT(*) FROM game_moves")) {
            assertTrue(rows.next());
            assertEquals(0, rows.getInt(1));
        }
    }

    private static CompletedGame dated(Game game, String time) {
        CompletedGame result = game.completedGame().orElseThrow();
        return new CompletedGame(result.id(), Instant.parse(time), result.winner(), result.reason(),
                result.moves(), result.intendedMove());
    }

    private static GameRepository.Summary summary(CompletedGame game) {
        return new GameRepository.Summary(game.id(), game.finishedAt(), game.winner(), game.reason());
    }
}
