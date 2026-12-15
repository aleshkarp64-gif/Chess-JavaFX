package chess.ui;

import chess.game.EndReason;
import chess.game.Game;
import chess.game.Move;
import chess.game.Piece;
import chess.net.Match;
import javafx.scene.control.Button;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.Tooltip;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;

import java.util.List;

/**
 * Кнопки партии. За одним ПК команды идут прямо к судье Match с моментом нажатия.
 * В сетевой игре — через LanGame, а судья подтверждает их у ведущего.
 */
final class GameActions extends VBox {
    private final Match match;
    private final Game game;
    private final LanGame lan;
    private final Runnable refresh;
    private final Runnable newGame;
    private final Runnable rematch;
    private boolean confirming;
    private boolean standardOptions;
    private Button offer;

    GameActions(Match match, LanGame lan, Runnable refresh, Runnable newGame, Runnable rematch) {
        super(7);
        this.match = match;
        this.game = match.game;
        this.lan = lan;
        this.refresh = refresh;
        this.newGame = newGame;
        this.rematch = rematch;
        managedProperty().bind(visibleProperty());
        getStyleClass().add("game-actions");
    }

    boolean confirming() {
        return confirming;
    }

    private long now() {
        return match.time().nanos();
    }

    void showOptions() {
        // В обычной локальной игре кнопки и их обработчики не меняются при каждом ходе.
        List<Move> claims = game.claimMoves();
        boolean standard = lan == null && !game.finished() && !match.paused()
                && game.availableClaim() == null && claims.isEmpty();
        if (standard && standardOptions && !confirming) {
            offer.setDisable(!game.canAgreeDraw());
            if (!offer.isDisabled()) offer.setTooltip(null);
            return;
        }
        standardOptions = standard;
        confirming = false;
        getChildren().clear();
        if (lan != null) {
            networkOptions(claims);
            return;
        }
        if (!game.finished() && !match.paused()) {
            if (game.availableClaim() != null || !claims.isEmpty()) {
                Button claim = button("claim", "Заявить ничью", () -> chooseClaim(claims));
                claim.getStyleClass().add("primary");
                getChildren().add(claim);
            }
            offer = button("offer", "Предложить ничью", this::offerDraw);
            offer.setDisable(!game.canAgreeDraw());
            if (offer.isDisabled()) {
                offer.setTooltip(new Tooltip("Оба игрока должны сделать хотя бы один ход."));
            }
            Button resign = button("resign", "Сдаться", () -> confirm(
                    game.turn() == Piece.Color.WHITE ? "Белые сдаются?" : "Чёрные сдаются?",
                    "Сдаться", () -> match.resign(game.turn(), now())));
            getChildren().add(new HBox(7, offer, resign));
        }
        Button restart = button("new-game", "Новая партия", this::startOver);
        if (match.timed() && !game.finished() && !match.paused() && newGame != null) {
            Button pause = button("pause", "Пауза", () -> {
                match.pause(now());
                refresh.run();
            });
            getChildren().add(new HBox(7, pause, restart));
        } else if (game.finished() && rematch != null) {
            Button again = button("rematch", "Реванш", rematch);
            again.getStyleClass().add("primary");
            getChildren().add(new HBox(7, again, restart));
        } else {
            if (game.finished()) restart.getStyleClass().add("primary");
            getChildren().add(restart);
        }
    }

    private void startOver() {
        if (newGame != null) {
            // В приложении открываем экран подготовки. Старая партия ждёт на паузе.
            newGame.run();
        } else if (game.finished() || game.moves().isEmpty()) {
            restartHere();
        } else {
            confirm("Начать заново? Текущая партия не сохранится.", "Начать", this::restartHere);
        }
    }

    private void restartHere() {
        match.reset();
        match.start(now());
        refresh.run();
    }

    private void networkOptions(List<Move> claims) {
        if (lan.canAnswer()) {
            Button accept = button("accept-draw", "Принять", () -> answerDraw(true));
            accept.getStyleClass().add("primary");
            getChildren().add(new HBox(7, accept, button("decline-draw", "Отклонить", () -> answerDraw(false))));
        }
        if (!game.finished() && lan.canPlay()) {
            if (game.availableClaim() != null || !claims.isEmpty()) {
                Button claim = button("claim", "Заявить ничью", () -> chooseClaim(claims));
                claim.getStyleClass().add("primary");
                getChildren().add(claim);
            }
            offer = button("offer", "Предложить ничью", this::offerDraw);
            offer.setDisable(!game.canAgreeDraw() || match.awaitingAnswer());
            if (!game.canAgreeDraw()) {
                offer.setTooltip(new Tooltip("Оба игрока должны сделать хотя бы один ход."));
            }
            Button resign = button("resign", "Сдаться", () -> confirm(
                    lan.player == Piece.Color.WHITE ? "Белые сдаются?" : "Чёрные сдаются?",
                    "Сдаться", lan::resign));
            getChildren().add(new HBox(7, offer, resign));
        }
        LanGame.Rematches rematches = lan.rematches();
        if (game.finished() && rematches != null) {
            switch (rematches.rematch()) {
                case NONE, DECLINED -> {
                    if (rematches.rematch() == LanGame.Rematch.DECLINED) {
                        getChildren().add(note("Соперник отказался от реванша."));
                    }
                    Button again = button("rematch", "Реванш", () -> {
                        rematches.requestRematch();
                        refresh.run();
                    });
                    again.getStyleClass().add("primary");
                    getChildren().add(again);
                }
                case SENT -> getChildren().addAll(note("Ждём ответа на реванш."),
                        button("cancel-rematch", "Отменить", () -> {
                            rematches.cancelRematch();
                            refresh.run();
                        }));
                case RECEIVED -> {
                    Button accept = button("accept-rematch", "Принять", () -> {
                        rematches.answerRematch(true);
                        refresh.run();
                    });
                    accept.getStyleClass().add("primary");
                    getChildren().addAll(note(rematches.rematchOffer()), new HBox(7, accept,
                            button("decline-rematch", "Отказаться", () -> {
                                rematches.answerRematch(false);
                                refresh.run();
                            })));
                }
            }
        }
    }

    private static Label note(String text) {
        Label label = new Label(text);
        label.setId("rematch-note");
        label.setWrapText(true);
        label.getStyleClass().add("move-feedback");
        return label;
    }

    private void offerDraw() {
        if (lan != null) {
            lan.offerDraw();
            refresh.run();
            return;
        }
        Piece.Color side = game.turn();
        String question = side == Piece.Color.WHITE
                ? "Чёрные, вы согласны на ничью?" : "Белые, вы согласны на ничью?";
        // За одним ПК оба игрока рядом: предложение и ответ — одно подтверждение.
        confirm(question, "Принять", () -> {
            long at = now();
            if (match.offer(side, at) == Game.MoveResult.MOVED) match.answer(side.opposite(), true, at);
        });
    }

    private void answerDraw(boolean accept) {
        lan.answerDraw(accept);
        refresh.run();
    }

    private void chooseClaim(List<Move> moves) {
        ComboBox<String> choices = new ComboBox<>();
        choices.setId("claim-choices");
        choices.setAccessibleText("Когда заявить ничью");
        choices.setMaxWidth(Double.MAX_VALUE);
        boolean now = game.availableClaim() != null;
        if (now) {
            choices.getItems().add(game.availableClaim() == EndReason.FIFTY_MOVES
                    ? "Сейчас · 50 ходов" : "Сейчас · повторение");
        }
        for (Move move : moves) {
            choices.getItems().add("Перед ходом " + move.from() + " → " + move.to());
        }
        choices.getSelectionModel().selectFirst();
        confirm("Партия закончится без нового хода.", "Заявить", () -> {
            int index = choices.getSelectionModel().getSelectedIndex();
            Move intended = now && index == 0 ? null : moves.get(now ? index - 1 : index);
            if (lan != null) {
                lan.claimDraw(intended);
            } else {
                match.claim(game.turn(), intended, now());
            }
        });
        getChildren().add(1, choices);
    }

    private void confirm(String message, String accept, Runnable action) {
        confirming = true;
        Label label = new Label(message);
        label.setWrapText(true);
        label.setId("question");
        Button yes = button("confirm", accept, () -> {
            action.run();
            refresh.run();
        });
        yes.getStyleClass().add("primary");
        Button cancel = button("cancel", "Отмена", this::showOptions);
        getChildren().setAll(label, new HBox(7, yes, cancel));
        cancel.requestFocus();
    }

    private static Button button(String id, String caption, Runnable action) {
        Button button = new Button(caption);
        button.setId(id);
        button.setMaxWidth(Double.MAX_VALUE);
        HBox.setHgrow(button, Priority.ALWAYS);
        button.setOnAction(event -> action.run());
        return button;
    }
}
