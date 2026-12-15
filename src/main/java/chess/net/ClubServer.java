package chess.net;

import chess.game.Game;
import chess.game.Piece.Color;
import chess.storage.ClubRepository;
import chess.storage.ClubRepository.Player;

import java.io.IOException;
import java.net.Inet4Address;
import java.net.Socket;
import java.nio.channels.FileChannel;
import java.nio.channels.OverlappingFileLockException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.GeneralSecurityException;
import java.sql.SQLException;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Semaphore;

/** Один клуб на файл базы. Только сервер решает, кто ходит и кому начисляется рейтинг. */
public final class ClubServer implements AutoCloseable {
    private static final System.Logger LOG = System.getLogger(ClubServer.class.getName());
    private final ClubTls.Host host;
    private final ClubRepository db;
    private final FileChannel lock;
    private final Set<ClubChannel> channels = ConcurrentHashMap.newKeySet();
    private final Map<Long, Session> online = new HashMap<>();
    private final Semaphore passwords = new Semaphore(3);
    private volatile boolean closed;

    public ClubServer(Path database, Inet4Address address) throws IOException, SQLException, GeneralSecurityException {
        Files.createDirectories(database.toAbsolutePath().getParent());
        lock = FileChannel.open(database.resolveSibling(database.getFileName() + ".lock"),
                StandardOpenOption.CREATE, StandardOpenOption.WRITE);
        try {
            if (lock.tryLock() == null) throw new OverlappingFileLockException();
            db = new ClubRepository(database);
            host = ClubTls.host(address);
        } catch (Exception failure) {
            lock.close();
            throw failure;
        }
        Thread.ofVirtual().name("chess-club").start(this::accept);
    }

    public String code() { return host.code(); }

    private void accept() {
        try {
            while (!closed) {
                Socket socket = host.socket().accept();
                if (channels.size() >= 64) {
                    socket.close();
                    continue;
                }
                var channel = new ClubChannel(socket);
                channels.add(channel);
                if (closed) channel.close();
                Thread.startVirtualThread(() -> {
                    var user = new Session(channel);
                    try (channel) {
                        channel.run(user::receive);
                    } catch (IOException lost) {
                        // Обычный выход или обрыв сети.
                    } finally {
                        channels.remove(channel);
                        depart(user);
                    }
                });
            }
        } catch (IOException stopped) {
            if (!closed) {
                LOG.log(System.Logger.Level.WARNING, "Клуб остановился", stopped);
                close();
            }
        }
    }

    private final class Session {
        final ClubChannel channel;
        boolean ready;
        long nextLogin;
        Player player;
        Session invites;
        Session invitedBy;
        Table table;

        Session(ClubChannel channel) { this.channel = channel; }
        void send(String text) { channel.send(text); }
        long id() { return player.id(); }

        void receive(String message) {
            if (message.length() > 512 || closed) {
                channel.close();
                return;
            }
            try {
                if (!ready) {
                    if (!message.equals("CLUB " + host.secret())) {
                        channel.close();
                        return;
                    }
                    ready = true;
                    send("READY");
                } else if (player == null) {
                    authenticate(message);
                } else {
                    command(this, message);
                }
            } catch (IllegalArgumentException invalid) {
                send("ERROR " + invalid.getMessage());
            } catch (SQLException failure) {
                LOG.log(System.Logger.Level.WARNING, "Ошибка базы клуба", failure);
                send("ERROR Не удалось записать или прочитать данные клуба.");
            }
        }

        private void authenticate(String message) throws SQLException {
            String[] fields = message.split(" ", 3);
            if (fields.length != 3 || !(fields[0].equals("LOGIN") || fields[0].equals("REGISTER"))) {
                throw new IllegalArgumentException("Сначала введи ник и пароль.");
            }
            if (nextLogin != 0 && System.nanoTime() - nextLogin < 0 || !passwords.tryAcquire()) {
                throw new IllegalArgumentException("Подожди секунду и попробуй снова.");
            }
            try {
                Player account = fields[0].equals("LOGIN")
                        ? db.login(fields[1], fields[2]) : db.register(fields[1], fields[2]);
                join(this, account);
            } finally {
                passwords.release();
                if (player == null) nextLogin = System.nanoTime() + 700_000_000L;
            }
        }

        void cancelInvitation() {
            if (invites != null) invites.invitedBy = null;
            if (invitedBy != null) invitedBy.invites = null;
            invites = invitedBy = null;
        }

        boolean free() { return table == null && invites == null && invitedBy == null; }
    }

    private synchronized void join(Session user, Player account) throws SQLException {
        if (closed) return;
        if (online.containsKey(account.id())) throw new IllegalArgumentException("Этот игрок уже вошёл в клуб.");
        user.player = db.find(account.nick());
        online.put(user.id(), user);
        user.send("USER " + user.player.nick() + " " + user.player.elo());
        refresh();
    }

    private synchronized void command(Session me, String message) throws SQLException {
        if (closed) return;
        if (message.equals("LEAVE")) {
            leaveTable(me);
            refresh();
            return;
        }
        if (me.table != null) {
            if (!message.startsWith("PLAY ")) throw new IllegalArgumentException("Сначала выйди из партии.");
            me.table.play(me, message.substring(5));
            return;
        }
        if (message.equals("CANCEL")) {
            me.cancelInvitation();
            refresh();
            return;
        }
        String[] fields = message.split(" ", 2);
        if (fields.length != 2) throw new IllegalArgumentException("Неизвестная команда.");
        Player other = db.find(fields[1]);
        if (other.id() == me.id()) throw new IllegalArgumentException("Это твой профиль.");
        switch (fields[0]) {
            case "FIND" -> {
                String relation = db.contacts(me.id()).stream().filter(c -> c.player().id() == other.id())
                        .map(ClubRepository.Contact::relation).findFirst().orElse("new");
                me.send("FOUND " + other.nick() + " " + other.elo() + " " + relation);
                return;
            }
            case "ADD" -> db.request(me.id(), other.id());
            case "ACCEPT", "REJECT" -> db.respond(me.id(), other.id(), fields[0].equals("ACCEPT"));
            case "INVITE" -> {
                var peer = online.get(other.id());
                if (peer == null || !me.free() || !peer.free()) {
                    throw new IllegalArgumentException("Игрок сейчас недоступен.");
                }
                if (db.contacts(me.id()).stream().noneMatch(c ->
                        c.player().id() == other.id() && c.relation().equals("friend"))) {
                    throw new IllegalArgumentException("Сначала добавь игрока в друзья.");
                }
                me.invites = peer;
                peer.invitedBy = me;
            }
            case "START" -> {
                var white = me.invitedBy;
                if (white == null || white.id() != other.id() || white.invites != me) {
                    throw new IllegalArgumentException("Приглашение уже не действует.");
                }
                me.cancelInvitation();
                var table = new Table(white, me);
                white.table = me.table = table;
                white.send("START " + table.id + " WHITE " + me.player.nick() + " " + me.player.elo());
                me.send("START " + table.id + " BLACK " + white.player.nick() + " " + white.player.elo());
            }
            default -> throw new IllegalArgumentException("Неизвестная команда.");
        }
        refresh();
    }

    private final class Table {
        final UUID id = UUID.randomUUID();
        final Session white;
        final Session black;
        final Match match = new Match();
        boolean ended;

        Table(Session white, Session black) {
            this.white = white;
            this.black = black;
            match.start();
        }

        void play(Session user, String action) throws SQLException {
            Color side = user == white ? Color.WHITE : Color.BLACK;
            if (ended || match.play(side, action) != Game.MoveResult.MOVED) {
                throw new IllegalArgumentException("Этот ход сейчас недоступен.");
            }
            String event = "PLAY " + System.currentTimeMillis() + " " + side + " " + action;
            if (!match.game.finished()) {
                white.send(event);
                black.send(event);
                return;
            }
            ended = true;
            ClubRepository.Score score;
            try {
                score = db.finish(id, white.id(), black.id(), match.game.completedGame().orElseThrow());
            } catch (SQLException failure) {
                white.send("ABORT Ошибка записи в клубе. Рейтинг не изменился.");
                black.send("ABORT Ошибка записи в клубе. Рейтинг не изменился.");
                throw failure;
            }
            white.player = new Player(white.id(), white.player.nick(), score.white());
            black.player = new Player(black.id(), black.player.nick(), score.black());
            white.send(event);
            black.send(event);
            white.send("SCORE " + score.white() + " " + score.delta());
            black.send("SCORE " + score.black() + " " + -score.delta());
            refresh();
        }
    }

    private void leaveTable(Session me) {
        Table table = me.table;
        if (table == null) return;
        if (!table.ended) {
            table.ended = true;
            Session peer = table.white == me ? table.black : table.white;
            peer.send("ABORT Соперник вышел. Рейтинг не изменился.");
        }
        me.table = null;
    }

    private synchronized void depart(Session user) {
        if (user.player == null || closed) return;
        online.remove(user.id());
        user.cancelInvitation();
        leaveTable(user);
        refresh();
    }

    /** Доставляем изменения сразу, даже если друг вошёл с другого компьютера. */
    private void refresh() {
        for (Session me : online.values()) {
            if (me.table != null) continue;
            StringBuilder data = new StringBuilder("CONTACTS");
            try {
                for (var contact : db.contacts(me.id())) {
                    Player player = contact.player();
                    Session peer = online.get(player.id());
                    String status = peer == null ? "offline" : peer == me.invitedBy ? "invited"
                            : peer == me.invites ? "waiting" : peer.free() ? "online" : "busy";
                    data.append(" ").append(contact.relation()).append(":").append(player.nick())
                            .append(":").append(player.elo()).append(":").append(status);
                }
                me.send(data.toString());
            } catch (SQLException failure) {
                me.send("ERROR Не удалось прочитать список друзей.");
            }
        }
    }

    @Override public synchronized void close() {
        if (closed) return;
        closed = true;
        try {
            host.socket().close();
            for (var channel : channels) channel.close();
            lock.close();
        } catch (IOException failure) {
            LOG.log(System.Logger.Level.WARNING, "Не удалось закрыть клуб", failure);
        }
    }
}
