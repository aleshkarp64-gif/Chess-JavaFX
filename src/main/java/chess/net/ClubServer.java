package chess.net;

import chess.game.ColorChoice;
import chess.game.CompletedGame;
import chess.game.DeadlineTimer;
import chess.game.EndReason;
import chess.game.Game;
import chess.game.Piece.Color;
import chess.game.TimeControl;
import chess.game.TimeSource;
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
import java.security.SecureRandom;
import java.sql.SQLException;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

/**
 * Один клуб на файл базы. Только сервер решает, кто ходит, сколько у кого времени,
 * чем закончилась партия и кому начисляется рейтинг. Клиенты присылают намерения.
 * Все решения по партиям принимаются под одним замком сервера, по одному событию за раз.
 */
public final class ClubServer implements AutoCloseable {
    private static final System.Logger LOG = System.getLogger(ClubServer.class.getName());
    static final String HELLO = "CLUB2 ";
    private static final ScheduledExecutorService SYNC = Executors.newSingleThreadScheduledExecutor(
            Thread.ofPlatform().daemon().name("chess-club-sync").factory());
    private final ClubTls.Host host;
    private final ClubRepository db;
    private final FileChannel lock;
    private final TimeSource time;
    private final SecureRandom random = new SecureRandom();
    private final Set<ClubChannel> channels = ConcurrentHashMap.newKeySet();
    private final Map<Long, Session> online = new HashMap<>();
    private final Semaphore passwords = new Semaphore(3);
    private volatile boolean closed;

    public ClubServer(Path database, Inet4Address address) throws IOException, SQLException, GeneralSecurityException {
        this(database, address, TimeSource.SYSTEM);
    }

    ClubServer(Path database, Inet4Address address, TimeSource time)
            throws IOException, SQLException, GeneralSecurityException {
        this.time = time;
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
                        // Момент приёма берём по часам сервера сразу после чтения строки, до замка и проверок.
                        channel.run(message -> user.receive(message, time.nanos()));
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

    /** Условия приглашения действуют на одну партию и её реванши. */
    private record Invitation(Session peer, TimeControl control, ColorChoice color) {}

    private final class Session {
        final ClubChannel channel;
        boolean ready;
        long nextLogin;
        Player player;
        Invitation invites;
        Session invitedBy;
        Table table;

        Session(ClubChannel channel) { this.channel = channel; }
        void send(String text) { channel.send(text); }
        long id() { return player.id(); }

        /** at — момент приёма строки, взятый в потоке чтения до любых проверок. */
        void receive(String message, long at) {
            if (message.length() > 512 || closed) {
                channel.close();
                return;
            }
            try {
                if (!ready) {
                    if (!message.equals(HELLO + host.secret())) {
                        if (message.startsWith("CLUB ")) {
                            send("ERROR Для сетевой игры обновите оба приложения до одной версии.");
                        }
                        channel.close();
                        return;
                    }
                    ready = true;
                    send("READY");
                } else if (player == null) {
                    authenticate(message);
                } else {
                    command(this, message, at);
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
            if (invites != null) invites.peer().invitedBy = null;
            if (invitedBy != null) invitedBy.invites = null;
            invites = null;
            invitedBy = null;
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

    private synchronized void command(Session me, String message, long at) throws SQLException {
        if (closed) return;
        if (message.equals("LEAVE")) {
            leaveTable(me);
            refresh();
            return;
        }
        String[] fields = message.split(" ");
        if (me.table != null) {
            tableCommand(me, fields, message, at);
            return;
        }
        if (message.equals("CANCEL")) {
            me.cancelInvitation();
            refresh();
            return;
        }
        if (fields.length < 2) throw new IllegalArgumentException("Неизвестная команда.");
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
            case "INVITE" -> invite(me, other, fields);
            case "START" -> {
                var inviter = me.invitedBy;
                if (inviter == null || inviter.id() != other.id() || inviter.invites == null
                        || inviter.invites.peer() != me) {
                    throw new IllegalArgumentException("Приглашение уже не действует.");
                }
                Invitation terms = inviter.invites;
                me.cancelInvitation();
                // Цвет зависит от выбора приглашающего, а не от того, кто пригласил.
                Color inviterColor = terms.color().resolve(random);
                startTable(inviterColor == Color.WHITE ? inviter : me,
                        inviterColor == Color.WHITE ? me : inviter, terms.control());
            }
            default -> throw new IllegalArgumentException("Неизвестная команда.");
        }
        refresh();
    }

    /** INVITE ник начальный-мс прибавка-мс цвет. Приглашение уходит только с подтверждёнными условиями. */
    private void invite(Session me, Player other, String[] fields) throws SQLException {
        if (fields.length != 5) throw new IllegalArgumentException("Выбери время и цвет для приглашения.");
        TimeControl control;
        ColorChoice color;
        try {
            control = new TimeControl(Long.parseLong(fields[2]), Long.parseLong(fields[3]));
            color = ColorChoice.valueOf(fields[4]);
        } catch (IllegalArgumentException invalid) {
            throw new IllegalArgumentException("Неверные условия партии.");
        }
        if (!control.allowed()) throw new IllegalArgumentException("Время — от 10 секунд до 180 минут, прибавка до 60 секунд.");
        var peer = online.get(other.id());
        if (peer == null || !me.free() || !peer.free()) {
            throw new IllegalArgumentException("Игрок сейчас недоступен.");
        }
        if (db.contacts(me.id()).stream().noneMatch(c ->
                c.player().id() == other.id() && c.relation().equals("friend"))) {
            throw new IllegalArgumentException("Сначала добавь игрока в друзья.");
        }
        me.invites = new Invitation(peer, control, color);
        peer.invitedBy = me;
        peer.send("INVITED " + me.player.nick() + " " + me.player.elo() + " " + control.initialMillis() + " "
                + control.incrementMillis() + " " + color);
    }

    private void startTable(Session white, Session black, TimeControl control) {
        var table = new Table(white, black, control);
        white.table = black.table = table;
        white.send("START " + table.id + " WHITE " + black.player.nick() + " " + black.player.elo() + " "
                + control.initialMillis() + " " + control.incrementMillis());
        black.send("START " + table.id + " BLACK " + white.player.nick() + " " + white.player.elo() + " "
                + control.initialMillis() + " " + control.incrementMillis());
    }

    private void tableCommand(Session me, String[] fields, String message, long at) throws SQLException {
        Table table = me.table;
        if (fields.length < 2 || !fields[1].equals(table.id.toString())) {
            // Команда прежней партии после реванша или выхода: молча пропускаем.
            if (fields[0].equals("ACT") || fields[0].equals("READY") || fields[0].startsWith("REMATCH")) return;
            throw new IllegalArgumentException("Сначала выйди из партии.");
        }
        switch (fields[0]) {
            case "READY" -> table.ready(me);
            case "ACT" -> table.play(me, message.substring(message.indexOf(' ', 4) + 1), at);
            case "REMATCH" -> table.rematch(me);
            case "REMATCH-NO" -> table.declineRematch(me);
            case "REMATCH-CANCEL" -> table.cancelRematch(me);
            default -> throw new IllegalArgumentException("Сначала выйди из партии.");
        }
    }

    private final class Table {
        final UUID id = UUID.randomUUID();
        final Session white;
        final Session black;
        final Match match;
        final DeadlineTimer deadline;
        ScheduledFuture<?> sync;
        boolean whiteReady;
        boolean blackReady;
        boolean ended;
        long seq;
        Session wantsRematch;

        Table(Session white, Session black, TimeControl control) {
            this.white = white;
            this.black = black;
            match = new Match(control, time);
            deadline = new DeadlineTimer(time, () -> Thread.startVirtualThread(this::alarm));
        }

        Session peer(Session me) {
            return me == white ? black : white;
        }

        /** Отсчёт начинается, когда обе доски готовы. Время подключения не расходуется. */
        void ready(Session me) {
            if (me == white) whiteReady = true;
            else blackReady = true;
            if (!whiteReady || !blackReady || match.started() || ended) return;
            match.start(time.nanos());
            var clock = match.reading(time.nanos());
            both("GO " + id + " " + seq + " " + clock.whiteMillis() + " " + clock.blackMillis() + " " + running());
            sync = SYNC.scheduleAtFixedRate(() -> Thread.startVirtualThread(this::sync), 1, 1, TimeUnit.SECONDS);
            arm();
        }

        void play(Session user, String action, long at) {
            Color side = user == white ? Color.WHITE : Color.BLACK;
            if (ended || !match.started()) {
                user.send("NACK " + id + " GAME_OVER");
                return;
            }
            var result = match.play(side, action, at);
            if (result == Game.MoveResult.MOVED) {
                event(side, action);
            } else if (!match.game.finished()) {
                user.send("NACK " + id + " " + result);
            }
            finishIfOver();
            arm();
        }

        private void alarm() {
            synchronized (ClubServer.this) {
                if (closed || ended) return;
                if (match.checkFlag(time.nanos())) finishIfOver();
                else arm();
            }
        }

        private void sync() {
            synchronized (ClubServer.this) {
                if (closed || ended || !match.started()) return;
                var clock = match.reading(time.nanos());
                both("SYNC " + id + " " + seq + " " + clock.whiteMillis() + " " + clock.blackMillis() + " " + running());
            }
        }

        /** Один итог на партию: событие, запись с Elo одной транзакцией, затем общий результат. */
        void finishIfOver() {
            if (ended || !match.game.finished()) return;
            ended = true;
            stopTimers();
            Game game = match.game;
            if (game.reason() == EndReason.TIMEOUT || game.reason() == EndReason.TIMEOUT_NO_MATE) {
                event(game.reason() == EndReason.TIMEOUT ? game.winner().opposite() : game.turn(), "FLAG");
            }
            Instant finishedAt = Instant.ofEpochMilli(Instant.now().toEpochMilli());
            CompletedGame completed = match.completedGame().orElseThrow().withId(id, finishedAt);
            ClubRepository.Score score;
            try {
                score = db.finish(id, white.id(), black.id(), completed);
            } catch (SQLException failure) {
                LOG.log(System.Logger.Level.WARNING, "Не удалось записать рейтинговую партию", failure);
                both("ABORT Ошибка записи в клубе. Рейтинг не изменился.");
                return;
            }
            white.player = new Player(white.id(), white.player.nick(), score.white());
            black.player = new Player(black.id(), black.player.nick(), score.black());
            both("RESULT " + id + " " + seq + " " + game.reason() + " " + (game.winner() == null ? "-" : game.winner())
                    + " " + completed.whiteLeftMillis() + " " + completed.blackLeftMillis() + " "
                    + finishedAt.toEpochMilli());
            white.send("SCORE " + score.white() + " " + score.delta());
            black.send("SCORE " + score.black() + " " + -score.delta());
        }

        /** Реванш: оба согласны — новая партия с прежним временем и обратными цветами. */
        void rematch(Session me) {
            Session peer = peer(me);
            if (!ended || peer.table != this) return;
            if (wantsRematch == peer) {
                wantsRematch = null;
                startTable(black, white, match.control());
            } else if (wantsRematch == null) {
                wantsRematch = me;
                peer.send("REMATCH-OFFER " + id);
            }
        }

        void declineRematch(Session me) {
            Session peer = peer(me);
            if (wantsRematch != peer) return;
            wantsRematch = null;
            peer.send("REMATCH-DECLINED " + id);
        }

        void cancelRematch(Session me) {
            if (wantsRematch != me) return;
            wantsRematch = null;
            Session peer = peer(me);
            if (peer.table == this) peer.send("REMATCH-CANCELLED " + id);
        }

        private void event(Color side, String action) {
            var clock = match.reading(time.nanos());
            both("EV " + id + " " + (++seq) + " " + clock.whiteMillis() + " " + clock.blackMillis() + " " + running()
                    + " " + side + " " + action);
        }

        private String running() {
            Color side = match.running();
            return side == null ? "-" : side.name();
        }

        private void arm() {
            deadline.arm(ended ? Long.MAX_VALUE : match.deadline());
        }

        void stopTimers() {
            deadline.close();
            if (sync != null) sync.cancel(false);
        }

        private void both(String message) {
            if (white.table == this) white.send(message);
            if (black.table == this) black.send(message);
        }
    }

    /**
     * Уход из партии. Если просрочка уже наступила, сначала фиксируем её как обычный итог.
     * Иначе незавершённая партия прерывается без изменения рейтинга.
     */
    private void leaveTable(Session me) {
        Table table = me.table;
        if (table == null) return;
        Session peer = table.peer(me);
        if (!table.ended && table.match.started() && table.match.checkFlag(time.nanos())) {
            table.finishIfOver();
        }
        if (!table.ended) {
            table.ended = true;
            table.stopTimers();
            if (peer.table == table) peer.send("ABORT Соперник вышел. Рейтинг не изменился.");
        } else if (peer.table == table) {
            peer.send("REMATCH-GONE " + table.id);
        }
        table.wantsRematch = null;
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
                            : me.invites != null && peer == me.invites.peer() ? "waiting" : peer.free() ? "online" : "busy";
                    data.append(" ").append(contact.relation()).append(":").append(player.nick())
                            .append(":").append(player.elo()).append(":").append(status);
                }
                me.send(data.toString());
            } catch (SQLException failure) {
                me.send("ERROR Не удалось прочитать список друзей.");
            }
        }
    }

    /** Проверка дедлайнов всех партий, как при срабатывании таймера. Для проверок с ручным временем. */
    synchronized void checkClocks() {
        Set<Table> tables = new HashSet<>();
        for (Session session : online.values()) {
            if (session.table != null) tables.add(session.table);
        }
        for (Table table : tables) {
            if (!table.ended && table.match.checkFlag(time.nanos())) table.finishIfOver();
        }
    }

    @Override public synchronized void close() {
        if (closed) return;
        closed = true;
        for (Session session : online.values()) {
            if (session.table != null) session.table.stopTimers();
        }
        try {
            host.socket().close();
            for (var channel : channels) channel.close();
            lock.close();
        } catch (IOException failure) {
            LOG.log(System.Logger.Level.WARNING, "Не удалось закрыть клуб", failure);
        }
    }
}
