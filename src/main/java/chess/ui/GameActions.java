package chess.ui;

import chess.game.EndReason;
import chess.game.Game;
import chess.game.Move;
import chess.game.Piece;
import javafx.scene.control.Button;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.Tooltip;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;

import java.util.List;

/** Кнопки партии, включая ответ на предложение ничьей в сетевой игре. */
final class GameActions extends VBox {
    private final Game game;
    private final LanGame lan;
    private final Runnable refresh;
    private boolean confirming;
    private boolean standardOptions;
    private Button offer;

    GameActions(Game game, LanGame lan, Runnable refresh) {
        super(7);
        this.game = game;
        this.lan = lan;
        this.refresh = refresh;
        managedProperty().bind(visibleProperty());
        getStyleClass().add("game-actions");
    }

    boolean confirming() {
        return confirming;
    }

    void showOptions() {
        // В обычной локальной игре кнопки и их обработчики не меняются при каждом ходе.
        List<Move> claims = game.claimMoves();
        boolean standard = lan == null && !game.finished() && game.availableClaim() == null && claims.isEmpty();
        if (standard && standardOptions && !confirming) {
            offer.setDisable(!game.canAgreeDraw());
            if (!offer.isDisabled()) offer.setTooltip(null);
            return;
        }
        standardOptions = standard;
        confirming = false;
        getChildren().clear();
        if (lan != null && lan.canAnswer()) {
            Button accept = button("accept-draw", "Принять", () -> answerDraw(true));
            accept.getStyleClass().add("primary");
            getChildren().add(new HBox(7, accept, button("decline-draw", "Отклонить", () -> answerDraw(false))));
        }
        if (!game.finished() && (lan == null || lan.canPlay())) {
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
                    "Сдаться", lan == null ? game::resign : lan::resign));
            getChildren().add(new HBox(7, offer, resign));
        }
        if (lan != null) {
            if (lan.canRestart()) {
                Button restart = button("new-game", "Новая партия", () -> {
                    lan.restart();
                    refresh.run();
                });
                restart.getStyleClass().add("primary");
                getChildren().add(restart);
            }
            return;
        }
        Button restart = button("new-game", "Новая партия", () -> {
            if (game.finished() || game.moves().isEmpty()) {
                game.newGame();
                refresh.run();
            } else {
                confirm("Начать заново? Текущая партия не сохранится.", "Начать", game::newGame);
            }
        });
        if (game.finished()) {
            restart.getStyleClass().add("primary");
        }
        getChildren().add(restart);
    }

    private void offerDraw() {
        if (lan != null) {
            lan.offerDraw();
            refresh.run();
            return;
        }
        String question = game.turn() == Piece.Color.WHITE
                ? "Чёрные, вы согласны на ничью?" : "Белые, вы согласны на ничью?";
        confirm(question, "Принять", game::agreeDraw);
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
            } else if (intended == null) {
                game.claimDraw();
            } else {
                game.claimDrawBefore(intended);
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
