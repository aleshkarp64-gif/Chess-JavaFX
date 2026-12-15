package chess.storage;

import chess.game.CompletedGame;
import chess.game.Elo;

import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.sql.*;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;

/** Только сервер открывает эту базу. В публичных данных игрока нет сведений о пароле. */
public final class ClubRepository {
    public record Player(long id, String nick, int elo) {}
    public record Contact(Player player, String relation) {}
    public record Score(int white, int black, int delta) {}

    private final String url;
    private final SecureRandom random = new SecureRandom();

    public ClubRepository(Path path) throws IOException, SQLException {
        Files.createDirectories(path.toAbsolutePath().getParent());
        url = "jdbc:sqlite:" + path.toAbsolutePath();
        try (var file = Objects.requireNonNull(getClass().getResourceAsStream("/db/club.sql"));
             var connection = open(); var statement = connection.createStatement()) {
            String schema = new String(file.readAllBytes(), StandardCharsets.UTF_8);
            for (String sql : schema.strip().split(";")) {
                statement.executeUpdate(sql);
            }
        }
    }

    private Connection open() throws SQLException {
        var config = new org.sqlite.SQLiteConfig();
        config.enforceForeignKeys(true);
        config.setBusyTimeout(5000);
        config.setTransactionMode(org.sqlite.SQLiteConfig.TransactionMode.IMMEDIATE);
        return config.createConnection(url);
    }

    private static String nickname(String nick) {
        String name = Normalizer.normalize(nick.strip(), Normalizer.Form.NFC);
        if (!name.matches("[\\p{L}\\p{Nd}_-]{3,16}")) {
            throw new IllegalArgumentException("Ник должен содержать от 3 до 16 букв, цифр, дефисов или знаков _.");
        }
        return name;
    }

    private static String key(String name) {
        return nickname(name).toLowerCase(Locale.ROOT);
    }

    private static byte[] hash(String password, byte[] salt) {
        if (password.isBlank() || password.length() < 8 || password.length() > 128) {
            throw new IllegalArgumentException("Введи пароль длиной от 8 до 128 символов.");
        }
        PBEKeySpec spec = new PBEKeySpec(password.toCharArray(), salt, 600_000, 256);
        try {
            return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).getEncoded();
        } catch (GeneralSecurityException failure) {
            throw new IllegalStateException(failure);
        } finally {
            spec.clearPassword();
        }
    }

    public Player register(String nick, String password) throws SQLException {
        String name = nickname(nick);
        byte[] salt = new byte[16];
        random.nextBytes(salt);
        byte[] proof = hash(password, salt);
        try (var db = open(); var insert = db.prepareStatement("""
                INSERT INTO players(nick, nick_key, salt, password_hash) VALUES(?,?,?,?)
                ON CONFLICT(nick_key) DO NOTHING RETURNING id, nick, elo
                """)) {
            insert.setString(1, name);
            insert.setString(2, key(name));
            insert.setBytes(3, salt);
            insert.setBytes(4, proof);
            try (var rows = insert.executeQuery()) {
                if (!rows.next()) throw new IllegalArgumentException("Этот ник уже занят. Выбери другой или войди.");
                return player(rows);
            }
        }
    }

    public Player login(String nick, String password) throws SQLException {
        try (var db = open(); var query = db.prepareStatement("SELECT * FROM players WHERE nick_key=?")) {
            query.setString(1, key(nick));
            try (var rows = query.executeQuery()) {
                boolean found = rows.next();
                byte[] proof = hash(password, found ? rows.getBytes("salt") : new byte[16]);
                if (!found || !MessageDigest.isEqual(proof, rows.getBytes("password_hash"))) {
                    throw new IllegalArgumentException("Неверный ник или пароль.");
                }
                return player(rows);
            }
        }
    }

    private static Player player(ResultSet rows) throws SQLException {
        return new Player(rows.getLong("id"), rows.getString("nick"), rows.getInt("elo"));
    }

    public Player find(String nick) throws SQLException {
        try (var db = open(); var query = db.prepareStatement("SELECT id,nick,elo FROM players WHERE nick_key=?")) {
            query.setString(1, key(nick));
            try (var rows = query.executeQuery()) {
                if (!rows.next()) throw new IllegalArgumentException("Игрок с таким ником не найден в клубе.");
                return player(rows);
            }
        }
    }

    public List<Contact> contacts(long me) throws SQLException {
        var result = new ArrayList<Contact>();
        try (var db = open(); var query = db.prepareStatement("""
                SELECT p.id, p.nick, p.elo,
                    CASE WHEN state='accepted' THEN 'friend'
                         WHEN sender=? THEN 'sent' ELSE 'incoming' END AS relation
                FROM friendships f JOIN players p ON p.id=CASE WHEN sender=? THEN recipient ELSE sender END
                WHERE (sender=? OR recipient=?) AND state<>'declined'
                ORDER BY p.elo DESC, p.nick_key
                """)) {
            for (int i = 1; i <= 4; i++) query.setLong(i, me);
            try (var rows = query.executeQuery()) {
                while (rows.next()) result.add(new Contact(player(rows), rows.getString("relation")));
            }
        }
        return result;
    }

    public void request(long me, long other) throws SQLException {
        if (me == other) throw new IllegalArgumentException("Это твой профиль.");
        try (var db = open(); var insert = db.prepareStatement("""
                INSERT INTO friendships(sender,recipient,state) VALUES(?,?,'pending')
                ON CONFLICT DO UPDATE SET sender=excluded.sender, recipient=excluded.recipient,
                  state='pending' WHERE state='declined'
                """)) {
            insert.setLong(1, me);
            insert.setLong(2, other);
            if (insert.executeUpdate() != 1) throw new IllegalArgumentException("Проверь список друзей и заявок.");
        }
    }

    public void respond(long me, long from, boolean accept) throws SQLException {
        try (var db = open(); var update = db.prepareStatement("""
                UPDATE friendships SET state=? WHERE recipient=? AND sender=? AND state='pending'
                """)) {
            update.setString(1, accept ? "accepted" : "declined");
            update.setLong(2, me);
            update.setLong(3, from);
            if (update.executeUpdate() != 1) throw new IllegalArgumentException("Входящей заявки нет.");
        }
    }

    /** Запись результата, часов и оба изменения Elo либо сохраняются вместе, либо откатываются. */
    public Score finish(UUID id, long white, long black, CompletedGame game) throws SQLException {
        try (var db = open()) {
            db.setAutoCommit(false);
            try {
                int w = rating(db, white);
                int b = rating(db, black);
                int delta = Elo.whiteDelta(w, b, game.winner());
                try (var insert = db.prepareStatement("""
                        INSERT INTO rated_games(id,finished_at_ms,white_id,black_id,white_before,
                            black_before,white_delta,result,reason) VALUES(?,?,?,?,?,?,?,?,?)
                        """)) {
                    insert.setString(1, id.toString());
                    insert.setLong(2, game.finishedAt().toEpochMilli());
                    insert.setLong(3, white);
                    insert.setLong(4, black);
                    insert.setInt(5, w);
                    insert.setInt(6, b);
                    insert.setInt(7, delta);
                    insert.setString(8, game.result());
                    insert.setString(9, game.reason().name());
                    insert.executeUpdate();
                }
                if (game.control() != null) {
                    try (var clock = db.prepareStatement("""
                            INSERT INTO rated_game_clocks(game_id,timed,initial_ms,increment_ms,
                                white_left_ms,black_left_ms) VALUES(?,?,?,?,?,?)
                            """)) {
                        clock.setString(1, id.toString());
                        clock.setBoolean(2, game.control().timed());
                        clock.setLong(3, game.control().initialMillis());
                        clock.setLong(4, game.control().incrementMillis());
                        clock.setLong(5, game.whiteLeftMillis());
                        clock.setLong(6, game.blackLeftMillis());
                        clock.executeUpdate();
                    }
                }
                try (var update = db.prepareStatement("UPDATE players SET elo=elo+? WHERE id=?")) {
                    update.setInt(1, delta);
                    update.setLong(2, white);
                    update.executeUpdate();
                    update.setInt(1, -delta);
                    update.setLong(2, black);
                    update.executeUpdate();
                }
                db.commit();
                return new Score(w + delta, b - delta, delta);
            } catch (SQLException failure) {
                db.rollback();
                throw failure;
            }
        }
    }

    private static int rating(Connection db, long id) throws SQLException {
        try (var query = db.prepareStatement("SELECT elo FROM players WHERE id=?")) {
            query.setLong(1, id);
            try (var rows = query.executeQuery()) {
                if (!rows.next()) throw new SQLException("Unknown player");
                return rows.getInt(1);
            }
        }
    }
}
