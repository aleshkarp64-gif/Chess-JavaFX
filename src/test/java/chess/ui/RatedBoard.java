package chess.ui;

import chess.game.Move;
import chess.game.Piece;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** Клуб с ручной доставкой ответов. Позволяет проверить промежуток до ответа сервера. */
public final class RatedBoard {
    public final List<String> requests = new ArrayList<>();
    public final List<Move> sounds = new ArrayList<>();
    private final GameSettings settings = new GameSettings();
    private final LanGame lan = new LanGame(UUID.randomUUID(), Piece.Color.WHITE,
            "Алия", "Данияр", "1200", requests::add);
    public final GameView view = new GameView(lan.match(), lan, Piece.Color.WHITE, new GameView.Hooks(
            result -> {}, null, () -> {}, null, sounds::add, () -> {}, null, null), settings);

    public void confirm(String action) {
        lan.receive("123 " + action);
        view.afterAction();
    }

    public void refresh() {
        view.afterAction();
    }

    public void mute() {
        settings.sound.set(false);
    }
}
