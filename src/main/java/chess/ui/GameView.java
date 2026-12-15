package chess.ui;

import chess.game.Board;
import chess.game.CompletedGame;
import chess.game.Game;
import chess.game.Move;
import chess.game.MaterialBalance;
import chess.game.Piece;
import chess.game.Square;
import chess.rules.ChessRules;
import javafx.geometry.Pos;
import javafx.scene.control.Button;
import javafx.scene.control.Alert;
import javafx.scene.control.ButtonType;
import javafx.scene.control.Label;
import javafx.scene.control.ListView;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;

import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;

/** Показывает доску и ход партии, передаёт выбранные клетки в Game. */
public final class GameView extends HBox {
    private final Game game;
    private final LanGame lan;
    private final BoardView board;
    private final Consumer<Move> sound;
    private final GameSettings settings;
    private final CapturedPiecesView white;
    private final CapturedPiecesView black;
    private final Label turnLabel = new Label();
    private final Label feedback = new Label();
    private final Label networkStatus = new Label();
    private final ListView<String> history = new ListView<>();
    private final GridPane promotion = new GridPane();
    private final GameActions actions;
    private final Consumer<CompletedGame> onCompleted;
    private final Button openHistory = new Button("История партий");
    private final Button networkButton = new Button();
    private final VBox saveWarning = new VBox(4);
    private Square selected;
    private Square promotionTarget;
    private Square draggedTo;
    private int shownMoves = -1;
    private UUID reportedResult;

    public GameView(Game game) {
        this(game, null, completed -> {}, null, () -> {}, null, move -> {}, new GameSettings());
    }

    GameView(Game game, LanGame lan, Consumer<CompletedGame> onCompleted, Runnable showHistory,
             Runnable retrySave, Runnable networkAction, Consumer<Move> sound, GameSettings settings) {
        this.settings = settings;
        this.sound = sound;
        this.game = game;
        game.checkDeadPositionsAsync(javafx.application.Platform::runLater, this::afterAction);
        this.lan = lan;
        this.onCompleted = onCompleted;
        actions = new GameActions(game, lan, this::afterAction);
        openHistory.setId("open-history");
        openHistory.setVisible(showHistory != null);
        openHistory.managedProperty().bind(openHistory.visibleProperty());
        if (showHistory != null) {
            openHistory.setOnAction(event -> showHistory.run());
        }
        openHistory.setMaxWidth(Double.MAX_VALUE);

        networkButton.setId(lan == null ? "main-menu" : "leave-network");
        networkButton.setText(lan == null ? "В главное меню" : lan.rated() ? "В клуб" : "Выйти из сетевой партии");
        networkButton.setMaxWidth(Double.MAX_VALUE);
        networkButton.setVisible(networkAction != null);
        networkButton.managedProperty().bind(networkButton.visibleProperty());
        if (networkAction != null) {
            networkButton.setOnAction(event -> {
                game.settlePosition();
                if (lan != null && lan.rated() && lan.connected() && !game.finished()) {
                    Alert alert = new Alert(Alert.AlertType.CONFIRMATION,
                            "Партия прервётся для обоих игроков. Рейтинг не изменится.",
                            ButtonType.OK, ButtonType.CANCEL);
                    alert.initOwner(getScene().getWindow());
                    alert.setTitle("Шахматный клуб");
                    alert.setHeaderText("Выйти из партии?");
                    if (alert.showAndWait().orElse(ButtonType.CANCEL) != ButtonType.OK) return;
                }
                networkAction.run();
            });
        }
        networkStatus.setId("network-status");
        networkStatus.getStyleClass().add("network-status");
        networkStatus.setWrapText(true);
        networkStatus.setVisible(lan != null);
        networkStatus.managedProperty().bind(networkStatus.visibleProperty());

        Label message = new Label("Не удалось сохранить партию.");
        message.getStyleClass().add("save-warning-text");
        message.setWrapText(true);
        Button retry = new Button("Повторить сохранение");
        retry.setId("retry-save");
        retry.setOnAction(event -> retrySave.run());
        saveWarning.getChildren().addAll(message, retry);
        saveWarning.managedProperty().bind(saveWarning.visibleProperty());
        showSaveWarning(false);

        setAlignment(Pos.CENTER);
        setSpacing(12);
        boolean flipped = lan != null && lan.player == Piece.Color.BLACK;
        board = new BoardView(game, flipped, this);
        white = new CapturedPiecesView(Piece.Color.WHITE, lan == null ? "Белые" : lan.playerName(Piece.Color.WHITE));
        black = new CapturedPiecesView(Piece.Color.BLACK, lan == null ? "Чёрные" : lan.playerName(Piece.Color.BLACK));
        white.showCaptures(settings.captures);
        black.showCaptures(settings.captures);
        VBox table = new VBox(flipped ? white : black, board, flipped ? black : white);
        table.setAlignment(Pos.CENTER);
        getChildren().addAll(table, createSidePanel());
        refresh();
    }

    void settlePosition() {
        game.settlePosition();
    }

    void showSaveWarning(boolean show) {
        saveWarning.setVisible(show);
    }

    void focusHistoryButton() {
        openHistory.requestFocus();
    }

    private VBox createSidePanel() {
        turnLabel.setId("turn-label");
        turnLabel.getStyleClass().add("turn-label");
        feedback.setId("move-feedback");
        feedback.getStyleClass().add("move-feedback");
        feedback.setWrapText(true);
        feedback.setMinHeight(44);
        feedback.setAlignment(Pos.TOP_LEFT);

        Label title = new Label("Ходы");
        title.getStyleClass().add("history-title");
        history.setId("move-history");
        history.getStyleClass().add("move-history");
        history.setAccessibleText("Список ходов");
        history.setPlaceholder(new Label("Ходов пока нет"));
        history.setFixedCellSize(34);
        history.setMinHeight(65);
        VBox.setVgrow(history, Priority.ALWAYS);

        promotion.setHgap(6);
        promotion.setVgap(6);
        promotion.managedProperty().bind(promotion.visibleProperty());
        promotion.setVisible(false);
        int index = 0;
        for (Piece.Type type : ChessRules.PROMOTIONS) {
            Button button = new Button(promotionName(type));
            button.setId("promote-" + type.name());
            button.setPrefWidth(127);
            button.setOnAction(event -> attemptMove(promotionTarget, type));
            promotion.add(button, index % 2, index / 2);
            index++;
        }
        Button cancel = new Button("Отмена");
        cancel.setOnAction(event -> {
            promotion.setVisible(false);
            actions.setVisible(true);
            promotionTarget = null;
            draggedTo = null;
            feedback.setText("Выбери клетку назначения.");
        });
        promotion.add(cancel, 0, 2, 2, 1);

        VBox panel = new VBox(8, networkStatus, turnLabel, feedback, saveWarning, title, history,
                promotion, actions, openHistory, networkButton);
        panel.setPrefSize(260, Board.SIZE * BoardView.CELL_SIZE);
        panel.setMinWidth(260);
        panel.setMaxWidth(260);
        panel.setMaxHeight(Board.SIZE * BoardView.CELL_SIZE);
        return panel;
    }

    private boolean canMove() {
        return !game.finished() && promotionTarget == null && !actions.confirming()
                && (lan == null || lan.canPlay());
    }

    boolean startDrag(Square origin) {
        Piece piece = game.board().pieceAt(origin);
        if (!canMove() || piece == null || piece.color() != game.turn()) return false;
        markSelection(origin);
        feedback.setText("Отпусти фигуру на нужной клетке.");
        return true;
    }

    boolean animateMoves() {
        return settings.animation.get();
    }

    boolean drop(Square origin, Square end) {
        if (!canMove() || !origin.equals(selected)) return false;
        if (end == null || origin.equals(end)) {
            feedback.setText("Выбери клетку назначения.");
            return false;
        }
        draggedTo = end;
        var result = attemptMove(end, null);
        if (result == Game.MoveResult.MOVED || result == Game.MoveResult.PROMOTION_REQUIRED) return true;
        draggedTo = null;
        return false;
    }

    void selectOrMove(Square address) {
        if (!canMove()) return;
        Piece piece = game.board().pieceAt(address.column(), address.row());
        if (address.equals(selected)) {
            markSelection(null);
            feedback.setText(game.inCheck() ? "Защити своего короля." : "Выбери фигуру для хода.");
            return;
        }
        if (piece != null && piece.color() == game.turn()) {
            markSelection(address);
            feedback.setText(game.destinations(address).isEmpty()
                    ? "У фигуры на " + address + " нет ходов. Выбери другую."
                    : "Выбрана клетка " + address + ".");
            return;
        }
        if (selected == null) {
            feedback.setText("Сначала выбери фигуру своего цвета.");
            return;
        }

        attemptMove(address, null);
    }

    private Game.MoveResult attemptMove(Square address, Piece.Type choice) {
        Game.MoveResult result = lan == null ? game.tryMove(selected, address, choice)
                : lan.move(selected, address, choice);
        switch (result) {
            case MOVED -> afterAction();
            case ILLEGAL_MOVE -> feedback.setText("Так ходить нельзя. Выбери другую клетку.");
            case GAME_OVER -> showTurn();
            case PROMOTION_REQUIRED -> {
                promotionTarget = address;
                actions.setVisible(false);
                promotion.setVisible(true);
                feedback.setText("В кого превратить пешку на " + address + "?");
            }
            case WRONG_TURN -> feedback.setText("Сейчас ход другой стороны.");
        }
        return result;
    }

    void afterAction() {
        refresh();
        (lan == null ? game.completedGame() : lan.completedGame()).ifPresent(result -> {
            if (!result.id().equals(reportedResult)) {
                reportedResult = result.id();
                onCompleted.accept(result);
            }
        });
    }

    private void markSelection(Square address) {
        board.markSelection(selected, address);
        selected = address;
    }

    private void refresh() {
        List<Move> moves = game.moves();
        promotion.setVisible(false);
        actions.setVisible(true);
        promotionTarget = null;
        int difference = MaterialBalance.difference(game.board());
        white.refresh(moves, difference, !game.finished() && game.turn() == Piece.Color.WHITE);
        black.refresh(moves, difference, !game.finished() && game.turn() == Piece.Color.BLACK);
        // В клубе отправка, применение хода и получение Elo вызывают отдельные обновления.
        boolean newMove = shownMoves >= 0 && moves.size() == shownMoves + 1;
        if (moves.size() != shownMoves || moves.isEmpty()) {
            if (newMove) board.animator.complete();
            board.refresh(moves.isEmpty() ? null : moves.getLast());
        }
        shownMoves = moves.size();
        markSelection(null);
        if (newMove) {
            Move last = moves.getLast();
            Runnable impact = () -> {
                if (settings.sound.get()) sound.accept(last);
            };
            if (animateMoves() && getScene() != null) {
                board.animator.play(last, last.to().equals(draggedTo), impact);
            } else {
                impact.run();
            }
            draggedTo = null;
        } else if (lan == null || !lan.connected() || game.finished()) {
            draggedTo = null;
        }
        feedback.setText(moves.isEmpty() ? "Перетащи фигуру или выбери две клетки по очереди."
                : game.inCheck() ? "Защити своего короля." : "Выбери фигуру для хода.");
        showTurn();
        showNetworkStatus();
        actions.showOptions();
        if (moves.isEmpty()) {
            history.getItems().clear();
        }
        for (int i = history.getItems().size(); i < moves.size(); i++) {
            history.getItems().add(notation(moves.get(i), i / 2 + 1));
        }
        if (!moves.isEmpty()) {
            history.scrollTo(moves.size() - 1);
        }
    }

    private void showNetworkStatus() {
        if (lan == null) {
            return;
        }
        networkStatus.setText(lan.status());
        if (lan.rated()) {
            networkButton.setText(game.finished() || !lan.connected() ? "В клуб" : "Выйти из партии");
        }
        if (!game.finished()) {
            if (!lan.connected()) {
                feedback.setText(lan.rated() ? "Вернись в клуб." : "Выйди из партии и подключись заново.");
            } else if (lan.awaitingAnswer()) {
                feedback.setText(lan.canAnswer() ? "Друг предлагает ничью." : "Ждём ответа на предложение ничьей.");
            } else if (!lan.canPlay()) {
                feedback.setText("Ждём ход друга.");
            }
        }
    }

    private static String notation(Move last, int moveNumber) {
        String prefix = last.piece().color() == Piece.Color.WHITE ? ". " : "… ";
        String separator = last.captured() == null ? " → " : " × ";
        String notation = last.from() + separator + last.to();
        if (last.castling()) {
            notation = last.to().column() == 6 ? "O-O" : "O-O-O";
        } else if (last.enPassant()) {
            notation += " на проходе";
        } else if (last.promotion() != null) {
            notation += " = " + promotionName(last.promotion());
        }
        return moveNumber + prefix + notation;
    }

    private static String promotionName(Piece.Type type) {
        return switch (type) {
            case QUEEN -> "Ферзь";
            case ROOK -> "Ладья";
            case BISHOP -> "Слон";
            case KNIGHT -> "Конь";
            default -> throw new IllegalArgumentException(type.name());
        };
    }

    private void showTurn() {
        if (game.finished()) {
            turnLabel.setText(resultLabel(game.winner()));
            feedback.setText(switch (game.reason()) {
                case CHECKMATE -> "Мат. Короля нельзя спасти.";
                case STALEMATE -> "Пат. Нет ходов, король вне шаха.";
                case RESIGNATION -> game.turn() == Piece.Color.WHITE ? "Белые сдались." : "Чёрные сдались.";
                case RESIGNATION_NO_MATE -> "Сдача. Соперник не может поставить мат.";
                case AGREEMENT -> "Игроки согласились на ничью.";
                case DEAD_POSITION -> "Мат невозможен для обеих сторон.";
                case THREEFOLD_REPETITION -> "Заявлена ничья по троекратному повторению.";
                case FIFTY_MOVES -> "Заявлена ничья по правилу 50 ходов.";
                case FIVEFOLD_REPETITION -> "Пятикратное повторение позиции.";
                case SEVENTY_FIVE_MOVES -> "Правило 75 ходов без взятия и движения пешек.";
                case TIMEOUT -> timeoutText(game.winner().opposite()) + ".";
                case TIMEOUT_NO_MATE -> timeoutText(game.turn()) + ". "
                        + (game.turn() == Piece.Color.WHITE ? "Чёрным" : "Белым") + " мат невозможен.";
            });
        } else {
            String turn = game.turn() == Piece.Color.WHITE ? "Ход белых" : "Ход чёрных";
            turnLabel.setText(turn + (game.inCheck() ? " · Шах" : ""));
        }
    }

    static String timeoutText(Piece.Color loser) {
        return loser == Piece.Color.WHITE ? "У белых закончилось время" : "У чёрных закончилось время";
    }

    static String resultLabel(Piece.Color winner) {
        return winner == null ? "Ничья" : winner == Piece.Color.WHITE ? "Победа белых" : "Победа чёрных";
    }
}
