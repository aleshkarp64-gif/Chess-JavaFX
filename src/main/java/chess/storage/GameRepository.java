package chess.storage;

import chess.game.CompletedGame;
import chess.game.EndReason;
import chess.game.Move;
import chess.game.Piece.Color;
import chess.game.TimeControl;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/** Создаёт локальную базу SQLite, сохраняет завершённые партии и читает их итоги. */
public final class GameRepository {
    /**
     * Строка экрана истории. Список ходов хранится отдельно и здесь не загружается.
     * control равен null у записей до 1.5.0, где условия времени неизвестны.
     * reason равен null, если причину записала более новая версия игры.
     */
    public record Summary(UUID id, Instant finishedAt, Color winner, EndReason reason,
                          TimeControl control, long whiteLeftMillis, long blackLeftMillis) {
        public Summary(UUID id, Instant finishedAt, Color winner, EndReason reason) {
            this(id, finishedAt, winner, reason, null, 0, 0);
        }
    }

    private final Path database;

    public GameRepository(Path database) {
        this.database = database.toAbsolutePath();
    }

    /** Записывает итог, ходы и часы одной транзакцией. Повтор с тем же UUID безопасен. */
    public void save(CompletedGame game) throws IOException, SQLException {
        try (Connection connection = open()) {
            connection.setAutoCommit(false);
            try {
                if (insertGame(connection, game)) {
                    insertMoves(connection, game);
                    insertClock(connection, game);
                }
                connection.commit();
            } catch (SQLException failure) {
                try {
                    connection.rollback();
                } catch (SQLException rollbackFailure) {
                    failure.addSuppressed(rollbackFailure);
                }
                throw failure;
            }
        }
    }

    /** Возвращает историю, начиная с последней завершённой партии. */
    public List<Summary> history() throws IOException, SQLException {
        String sql = """
                SELECT g.id, g.finished_at_ms, g.winner, g.end_reason, c.timed, c.initial_ms,
                       c.increment_ms, c.white_left_ms, c.black_left_ms
                FROM games g LEFT JOIN game_clocks c ON c.game_id = g.id
                ORDER BY g.finished_at_ms DESC, g.rowid DESC
                """;
        List<Summary> history = new ArrayList<>();
        try (Connection connection = open();
             Statement statement = connection.createStatement();
             var rows = statement.executeQuery(sql)) {
            while (rows.next()) {
                String winner = rows.getString("winner");
                TimeControl control = null;
                long white = 0;
                long black = 0;
                if (rows.getObject("timed") != null) {
                    control = rows.getInt("timed") == 1
                            ? new TimeControl(rows.getLong("initial_ms"), rows.getLong("increment_ms"))
                            : TimeControl.NONE;
                    white = rows.getLong("white_left_ms");
                    black = rows.getLong("black_left_ms");
                }
                history.add(new Summary(UUID.fromString(rows.getString("id")),
                        Instant.ofEpochMilli(rows.getLong("finished_at_ms")),
                        winner == null ? null : Color.valueOf(winner),
                        reason(rows.getString("end_reason")), control, white, black));
            }
        }
        return history;
    }

    private static EndReason reason(String name) {
        try {
            return EndReason.valueOf(name);
        } catch (IllegalArgumentException newerVersion) {
            return null;
        }
    }

    private Connection open() throws IOException, SQLException {
        Files.createDirectories(database.getParent());
        String schema;
        try (InputStream source = Objects.requireNonNull(GameRepository.class.getResourceAsStream("/db/schema.sql"))) {
            schema = new String(source.readAllBytes(), StandardCharsets.UTF_8);
        }
        Connection connection = DriverManager.getConnection("jdbc:sqlite:" + database);
        try (Statement statement = connection.createStatement()) {
            statement.execute("PRAGMA foreign_keys = ON");
            for (String sql : schema.strip().split(";")) {
                statement.executeUpdate(sql);
            }
        } catch (SQLException failure) {
            try {
                connection.close();
            } catch (SQLException closeFailure) {
                failure.addSuppressed(closeFailure);
            }
            throw failure;
        }
        return connection;
    }

    private static boolean insertGame(Connection connection, CompletedGame game) throws SQLException {
        String sql = """
                INSERT INTO games (id, finished_at_ms, winner, end_reason) VALUES (?, ?, ?, ?)
                ON CONFLICT(id) DO NOTHING
                """;
        try (PreparedStatement insert = connection.prepareStatement(sql)) {
            insert.setString(1, game.id().toString());
            insert.setLong(2, game.finishedAt().toEpochMilli());
            insert.setString(3, game.winner() == null ? null : game.winner().name());
            insert.setString(4, game.reason().name());
            return insert.executeUpdate() == 1;
        }
    }

    /** Условия и остатки новых партий. Для записей без сведений о времени строки нет. */
    private static void insertClock(Connection connection, CompletedGame game) throws SQLException {
        if (game.control() == null) return;
        String sql = """
                INSERT INTO game_clocks (game_id, timed, initial_ms, increment_ms, white_left_ms, black_left_ms)
                VALUES (?, ?, ?, ?, ?, ?)
                """;
        try (PreparedStatement insert = connection.prepareStatement(sql)) {
            insert.setString(1, game.id().toString());
            insert.setBoolean(2, game.control().timed());
            insert.setLong(3, game.control().initialMillis());
            insert.setLong(4, game.control().incrementMillis());
            insert.setLong(5, game.whiteLeftMillis());
            insert.setLong(6, game.blackLeftMillis());
            insert.executeUpdate();
        }
    }

    private static void insertMoves(Connection connection, CompletedGame game) throws SQLException {
        String sql = """
                INSERT INTO game_moves (game_id, ply, from_square, to_square, piece_color, piece_type,
                                        captured_color, captured_type, promotion, en_passant)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """;
        try (PreparedStatement insert = connection.prepareStatement(sql)) {
            String id = game.id().toString();
            for (int i = 0; i < game.moves().size(); i++) {
                addMove(insert, id, i + 1, game.moves().get(i));
            }
            if (game.intendedMove() != null) {
                // Нулевой номер отведён намеченному ходу, который не был сыгран.
                addMove(insert, id, 0, game.intendedMove());
            }
            insert.executeBatch();
        }
    }

    private static void addMove(PreparedStatement insert, String id, int ply, Move move) throws SQLException {
        insert.setString(1, id);
        insert.setInt(2, ply);
        insert.setString(3, move.from().toString());
        insert.setString(4, move.to().toString());
        insert.setString(5, move.piece().color().name());
        insert.setString(6, move.piece().type().name());
        insert.setString(7, move.captured() == null ? null : move.captured().color().name());
        insert.setString(8, move.captured() == null ? null : move.captured().type().name());
        insert.setString(9, move.promotion() == null ? null : move.promotion().name());
        insert.setBoolean(10, move.enPassant());
        insert.addBatch();
    }
}
