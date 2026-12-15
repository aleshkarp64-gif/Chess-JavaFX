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

    /** Схема 1.4.1 без изменений: так выглядит база у игрока до обновления. */
    private static final String SCHEMA_141 = """
            CREATE TABLE games (id TEXT NOT NULL PRIMARY KEY, finished_at_ms INTEGER NOT NULL,
                winner TEXT CHECK (winner IN ('WHITE', 'BLACK')), end_reason TEXT NOT NULL);
            CREATE TABLE game_moves (game_id TEXT NOT NULL REFERENCES games(id),
                ply INTEGER NOT NULL CHECK (ply >= 0), from_square TEXT NOT NULL, to_square TEXT NOT NULL,
                piece_color TEXT NOT NULL, piece_type TEXT NOT NULL, captured_color TEXT, captured_type TEXT,
                promotion TEXT, en_passant INTEGER NOT NULL CHECK (en_passant IN (0, 1)),
                PRIMARY KEY (game_id, ply));
            INSERT INTO games VALUES ('11111111-1111-1111-1111-111111111111', 1765700000000, 'BLACK', 'CHECKMATE');
            INSERT INTO game_moves VALUES ('11111111-1111-1111-1111-111111111111', 1, 'f2', 'f3', 'WHITE', 'PAWN',
                NULL, NULL, NULL, 0);
            INSERT INTO games VALUES ('22222222-2222-2222-2222-222222222222', 1765700100000, NULL, 'AGREEMENT')
            """;

    @Test
    void version141DatabaseOpensTwiceWithoutLosingRows() throws Exception {
        Path database = folder.resolve("old.sqlite");
        try (var connection = DriverManager.getConnection("jdbc:sqlite:" + database);
             var statement = connection.createStatement()) {
            for (String sql : SCHEMA_141.split(";")) statement.executeUpdate(sql);
        }
        for (int visit = 0; visit < 2; visit++) {
            var history = new GameRepository(database).history();
            assertEquals(2, history.size());
            assertNull(history.get(0).control(), "у старой записи контроль неизвестен");
            assertEquals(EndReason.AGREEMENT, history.get(0).reason());
            assertEquals(EndReason.CHECKMATE, history.get(1).reason());
        }
        var match = new chess.net.Match(TimeControl.minutes(3, 2), new ManualTime());
        match.start(0);
        assertEquals(Game.MoveResult.MOVED, match.play(Piece.Color.WHITE, "MOVE e2 e4 -", 0));
        assertTrue(match.checkFlag(ManualTime.at(181_000)), "чёрные просрочили");
        CompletedGame timed = match.completedGame().orElseThrow();
        GameRepository repository = new GameRepository(database);
        repository.save(timed);
        repository.save(timed);
        var history = new GameRepository(database).history();
        assertEquals(3, history.size());
        var newest = history.stream().filter(row -> row.id().equals(timed.id())).findFirst().orElseThrow();
        assertEquals(EndReason.TIMEOUT, newest.reason());
        assertEquals(TimeControl.minutes(3, 2), newest.control());
        assertEquals(182_000, newest.whiteLeftMillis());
        assertEquals(0, newest.blackLeftMillis());
        try (var connection = DriverManager.getConnection("jdbc:sqlite:" + database);
             var statement = connection.createStatement();
             var rows = statement.executeQuery("SELECT COUNT(*) FROM game_moves")) {
            assertTrue(rows.next());
            assertEquals(2, rows.getInt(1), "старый ход и новый, без дублей");
        }
    }

    @Test
    void emptyDatabaseKeepsFreePlayAndUnknownReasons() throws Exception {
        Path database = folder.resolve("fresh/history.sqlite");
        GameRepository repository = new GameRepository(database);
        assertTrue(repository.history().isEmpty());
        var free = new chess.net.Match();
        free.start();
        free.play(Piece.Color.WHITE, "MOVE e2 e4 -");
        free.play(Piece.Color.BLACK, "MOVE e7 e5 -");
        assertEquals(Game.MoveResult.MOVED, free.resign(Piece.Color.WHITE, 0));
        repository.save(free.completedGame().orElseThrow());
        assertEquals(TimeControl.NONE, repository.history().getFirst().control());
        try (var connection = DriverManager.getConnection("jdbc:sqlite:" + database);
             var statement = connection.createStatement()) {
            statement.executeUpdate("INSERT INTO games VALUES ('33333333-3333-3333-3333-333333333333', 1, NULL, 'FUTURE_RULE')");
        }
        var history = repository.history();
        assertEquals(2, history.size());
        assertNull(history.getLast().reason(), "причина новой версии не ломает историю");
    }
}
