package chess.ui;

import chess.game.Board;
import chess.game.CompletedGame;
import chess.game.Game;
import chess.game.Move;
import chess.game.Piece;
import chess.game.Square;
import chess.rules.ChessRules;
import javafx.css.PseudoClass;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.AccessibleRole;
import javafx.scene.control.Button;
import javafx.scene.control.Alert;
import javafx.scene.control.ButtonType;
import javafx.scene.control.Label;
import javafx.scene.control.ListView;
import javafx.scene.input.KeyCode;
import javafx.scene.input.MouseButton;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.scene.text.Text;
import javafx.scene.text.TextBoundsType;

import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;

/** Показывает доску и ход партии, передаёт выбранные клетки в Game. */
public final class GameView extends HBox {
    private static final int CELL_SIZE = 64;
    private static final int COORDINATE_SIZE = 28;
    private static final PseudoClass SELECTED = PseudoClass.getPseudoClass("selected");
    private static final PseudoClass LEGAL = PseudoClass.getPseudoClass("legal");
    private static final PseudoClass CHECK = PseudoClass.getPseudoClass("check");

    private final Game game;
    private final LanGame lan;
    private final StackPane[][] squares = new StackPane[Board.SIZE][Board.SIZE];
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
    private UUID reportedResult;

    public GameView(Game game) {
        this(game, null, completed -> {}, null, () -> {}, null);
    }

    GameView(Game game, LanGame lan, Consumer<CompletedGame> onCompleted, Runnable showHistory,
             Runnable retrySave, Runnable networkAction) {
        this.game = game;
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
        getChildren().addAll(createBoard(), createSidePanel());
        refresh();
    }

    void showSaveWarning(boolean show) {
        saveWarning.setVisible(show);
    }

    void focusHistoryButton() {
        openHistory.requestFocus();
    }

    private GridPane createBoard() {
        GridPane board = new GridPane();
        board.setAlignment(Pos.CENTER);
        // Отступ справа и сверху уравновешивает подписи слева и снизу.
        board.setPadding(new Insets(COORDINATE_SIZE, COORDINATE_SIZE, 0, 0));

        boolean flipped = lan != null && lan.player == Piece.Color.BLACK;
        for (int row = 0; row < Board.SIZE; row++) {
            int rank = flipped ? row + 1 : Board.SIZE - row;
            board.add(coordinateLabel(Integer.toString(rank), COORDINATE_SIZE, CELL_SIZE), 0, row);

            for (int column = 0; column < Board.SIZE; column++) {
                // Верхняя левая клетка a8 светлая. Цвет чередуется по строкам и столбцам.
                boolean light = (row + column) % 2 == 0;
                Square address = new Square(flipped ? Board.SIZE - 1 - column : column, rank - 1);
                StackPane square = createSquare(address, light);
                squares[address.row()][address.column()] = square;
                board.add(square, column + 1, row);
            }
        }

        for (int column = 0; column < Board.SIZE; column++) {
            String file = String.valueOf(Board.FILES.charAt(flipped ? Board.SIZE - 1 - column : column));
            board.add(coordinateLabel(file, CELL_SIZE, COORDINATE_SIZE), column + 1, Board.SIZE);
        }
        return board;
    }

    private StackPane createSquare(Square address, boolean light) {
        StackPane square = new StackPane();
        square.setPrefSize(CELL_SIZE, CELL_SIZE);
        square.setId(address.toString());
        square.getStyleClass().addAll("square", light ? "square-light" : "square-dark");
        square.setAccessibleRole(AccessibleRole.BUTTON);
        square.setFocusTraversable(true);
        square.setOnMouseClicked(event -> {
            if (event.getButton() == MouseButton.PRIMARY) {
                square.requestFocus();
                selectOrMove(address);
            }
        });
        square.setOnKeyPressed(event -> {
            if (event.getCode() == KeyCode.ENTER || event.getCode() == KeyCode.SPACE) {
                selectOrMove(address);
                event.consume();
            }
        });
        return square;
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
            feedback.setText("Выбери клетку назначения.");
        });
        promotion.add(cancel, 0, 2, 2, 1);

        VBox panel = new VBox(8, networkStatus, turnLabel, feedback, saveWarning, title, history,
                promotion, actions, openHistory, networkButton);
        panel.setPrefSize(260, Board.SIZE * CELL_SIZE);
        panel.setMinWidth(260);
        panel.setMaxWidth(260);
        panel.setMaxHeight(Board.SIZE * CELL_SIZE);
        return panel;
    }

    private void selectOrMove(Square address) {
        if (game.finished() || promotionTarget != null || actions.confirming() || (lan != null && !lan.canPlay())) {
            return;
        }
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

    private void attemptMove(Square address, Piece.Type choice) {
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
        for (Square square : Square.ALL) {
            squares[square.row()][square.column()].pseudoClassStateChanged(LEGAL, false);
        }
        if (selected != null) {
            squares[selected.row()][selected.column()].pseudoClassStateChanged(SELECTED, false);
        }
        selected = address;
        if (selected != null) {
            squares[selected.row()][selected.column()].pseudoClassStateChanged(SELECTED, true);
            for (Square to : game.destinations(selected)) {
                squares[to.row()][to.column()].pseudoClassStateChanged(LEGAL, true);
            }
        }
    }

    private void refresh() {
        List<Move> moves = game.moves();
        promotion.setVisible(false);
        actions.setVisible(true);
        promotionTarget = null;
        for (Square address : Square.ALL) {
            drawPiece(address);
        }
        markSelection(null);
        feedback.setText(moves.isEmpty() ? "Выбери фигуру и клетку назначения."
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
        for (Square address : Square.ALL) {
            Piece piece = game.board().pieceAt(address);
            boolean checkedKing = game.inCheck() && piece != null
                    && piece.type() == Piece.Type.KING && piece.color() == game.turn();
            squares[address.row()][address.column()].pseudoClassStateChanged(CHECK, checkedKing);
        }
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
            });
        } else {
            String turn = game.turn() == Piece.Color.WHITE ? "Ход белых" : "Ход чёрных";
            turnLabel.setText(turn + (game.inCheck() ? " · Шах" : ""));
        }
    }

    static String resultLabel(Piece.Color winner) {
        return winner == null ? "Ничья" : winner == Piece.Color.WHITE ? "Победа белых" : "Победа чёрных";
    }

    private void drawPiece(Square address) {
        StackPane square = squares[address.row()][address.column()];
        Piece piece = game.board().pieceAt(address.column(), address.row());
        square.getChildren().clear();
        square.setAccessibleText(address.toString());
        if (piece != null) {
            square.getChildren().add(pieceSymbol(piece));
            String side = piece.color() == Piece.Color.WHITE ? "белые" : "чёрные";
            String name = switch (piece.type()) {
                case KING -> "король";
                case QUEEN -> "ферзь";
                case ROOK -> "ладья";
                case BISHOP -> "слон";
                case KNIGHT -> "конь";
                case PAWN -> "пешка";
            };
            square.setAccessibleText(address + ", " + side + ", " + name);
        }
    }

    private static Text pieceSymbol(Piece piece) {
        // Один силуэт для обоих цветов. Заливку и контур задаёт CSS.
        String symbol = switch (piece.type()) {
            case KING -> "♚";
            case QUEEN -> "♛";
            case ROOK -> "♜";
            case BISHOP -> "♝";
            case KNIGHT -> "♞";
            case PAWN -> "♟";
        };

        Text glyph = new Text(symbol);
        glyph.setBoundsType(TextBoundsType.VISUAL);
        glyph.setMouseTransparent(true);
        glyph.getStyleClass().addAll("piece",
                piece.color() == Piece.Color.WHITE ? "piece-white" : "piece-black");
        return glyph;
    }

    private static Label coordinateLabel(String value, int width, int height) {
        Label label = new Label(value);
        label.setAlignment(Pos.CENTER);
        label.setPrefSize(width, height);
        label.getStyleClass().add("coordinate");
        return label;
    }
}
