package chess.ui;

import chess.game.Move;
import chess.game.Piece;
import chess.game.TimeControl;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** Клуб с ручной доставкой ответов. Позволяет проверить промежуток до ответа сервера. */
public final class RatedBoard {
    public final List<String> requests = new ArrayList<>();
    public final List<Move> sounds = new ArrayList<>();
    private final GameSettings settings = new GameSettings();
    private final LanGame lan = LanGame.club(UUID.randomUUID(), Piece.Color.WHITE, TimeControl.NONE,
            "Алия", "1200", "Данияр", "1200", requests::add, Runnable::run, () -> {});
    public final GameView view = new GameView(lan.match(), lan, Piece.Color.WHITE, new GameView.Hooks(
            result -> {}, null, () -> {}, null, sounds::add, () -> {}, null, null), settings);
    private long seq;

    public RatedBoard() {
        lan.receive(("GO " + lan.id + " 0 0 0 -").split(" "), System.nanoTime());
        view.afterAction();
    }

    /** Подтверждение сервера: «WHITE MOVE e2 e4 -». */
    public void confirm(String action) {
        lan.receive(("EV " + lan.id + " " + (++seq) + " 0 0 - " + action).split(" "), System.nanoTime());
        view.afterAction();
    }

    public String request(int index) {
        return requests.get(index).substring(("ACT " + lan.id + " ").length());
    }

    public void refresh() {
        view.afterAction();
    }

    public void mute() {
        settings.sound.set(false);
    }
}
