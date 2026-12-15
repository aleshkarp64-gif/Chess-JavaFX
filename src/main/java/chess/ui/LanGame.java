package chess.ui;

import chess.game.CompletedGame;
import chess.game.Game;
import chess.game.Move;
import chess.game.Piece.Color;
import chess.game.Piece.Type;
import chess.game.Square;
import chess.net.LanLink;
import chess.net.Match;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;

/** В прямой игре ход применяется сразу, в клубе только после ответа сервера. */
final class LanGame {
    private final Match match = new Match();
    final Game game = match.game;
    final Color player;
    private final LanLink link;
    private final Consumer<String> club;
    private final String opponent;
    private final String nick;
    private final String rating;
    private final String ownRating;
    private UUID id;
    private Instant actionTime;
    private boolean connected = true;
    private boolean pending;
    private String score;
    private String interruption = "Связь с другом прервалась";

    LanGame(LanLink link, UUID id, boolean host) {
        this.link = link;
        this.id = id;
        player = host ? Color.WHITE : Color.BLACK;
        match.start();
        club = null;
        opponent = null;
        nick = null;
        rating = null;
        ownRating = null;
    }

    LanGame(UUID id, Color player, String nick, String opponent, String rating, Consumer<String> club) {
        this(id, player, nick, null, opponent, rating, club);
    }

    LanGame(UUID id, Color player, String nick, String ownRating, String opponent, String rating,
            Consumer<String> club) {
        this.id = id;
        this.ownRating = ownRating;
        this.player = player;
        this.opponent = opponent;
        this.nick = nick;
        this.rating = rating;
        this.club = club;
        link = null;
        match.start();
    }

    String playerName(Color side) {
        if (rated()) return side == player ? nick : opponent;
        return side == Color.WHITE ? "Белые" : "Чёрные";
    }

    /** Elo в полосе игрока — только в клубе. */
    String rating(Color side) {
        if (!rated()) return null;
        return side == player ? ownRating : rating;
    }

    Match match() { return match; }

    /** Локальный ноль у сетевого игрока: ждём решения ведущего. */
    boolean awaitingVerdict(Color side, long now) {
        return false;
    }

    boolean rated() { return club != null; }
    boolean connected() { return connected; }
    boolean awaitingAnswer() { return match.awaitingAnswer(); }
    boolean canPlay() { return connected && !pending && match.canPlay(player); }
    boolean canAnswer() { return connected && !pending && match.canAnswer(player); }

    String status() {
        if (score != null) return score;
        if (!connected) return interruption;
        String side = player == Color.WHITE ? "Ты за белых" : "Ты за чёрных";
        return rated() ? side + " · На рейтинг\nСоперник — " + opponent + " · " + rating : "Сетевая партия · " + side;
    }

    Game.MoveResult move(Square from, Square to, Type promotion) {
        if (!canPlay()) return Game.MoveResult.WRONG_TURN;
        if (rated()) {
            var result = game.checkMove(from, to, promotion);
            if (result != Game.MoveResult.MOVED) return result;
        }
        return submit("MOVE " + Match.coordinates(from, to, promotion));
    }

    void resign() {
        if (canPlay()) submit("RESIGN");
    }

    void offerDraw() {
        game.settlePosition();
        if (canPlay() && game.canAgreeDraw()) submit("OFFER");
    }

    void answerDraw(boolean accept) {
        if (canAnswer()) submit(accept ? "ACCEPT" : "DECLINE");
    }

    void claimDraw(Move intended) {
        if (canPlay()) submit(intended == null ? "CLAIM" : "CLAIM "
                + Match.coordinates(intended.from(), intended.to(), intended.promotion()));
    }

    private Game.MoveResult submit(String action) {
        if (rated()) {
            pending = true;
            club.accept("PLAY " + action);
            return Game.MoveResult.MOVED;
        }
        var result = match.play(player, action);
        if (result == Game.MoveResult.MOVED) publish(action);
        return result;
    }

    boolean canRestart() {
        return !rated() && connected && player == Color.WHITE && game.finished();
    }

    void restart() {
        if (canRestart()) {
            UUID next = UUID.randomUUID();
            publish("RESTART " + next);
            reset(next);
        }
    }

    void receive(String message) {
        if (!connected) return;
        game.settlePosition();
        try {
            String[] parts = message.split(" ", rated() ? 3 : 2);
            Instant time = Instant.ofEpochMilli(Long.parseLong(parts[0]));
            Color side = rated() ? Color.valueOf(parts[1]) : player.opposite();
            String action = parts[rated() ? 2 : 1];
            if (!rated() && side == Color.WHITE && game.finished() && action.startsWith("RESTART ")) {
                reset(UUID.fromString(action.substring(8)));
            } else if (match.play(side, action) != Game.MoveResult.MOVED) {
                disconnect();
                return;
            }
            pending = false;
            actionTime = time;
        } catch (IllegalArgumentException | IndexOutOfBoundsException invalidMessage) {
            disconnect();
        }
    }

    void score(int elo, int change) {
        score = "Твой рейтинг · " + elo + " Elo (" + (change > 0 ? "+" : "") + change + ")";
    }

    void abort(String reason) {
        interruption = reason;
        disconnect();
    }

    private void publish(String action) {
        actionTime = Instant.now();
        link.send(actionTime.toEpochMilli() + " " + action);
    }

    private void reset(UUID next) {
        if (id.equals(next)) {
            disconnect();
            return;
        }
        id = next;
        match.reset();
        match.start();
    }

    Optional<CompletedGame> completedGame() {
        // В двух окнах на одном ПК обе записи с одним UUID попадут в одну историю.
        return match.completedGame().map(result -> result.withId(id,
                Instant.ofEpochMilli(actionTime.toEpochMilli())));
    }

    void disconnect() {
        connected = false;
        if (link != null) link.close();
    }
}
