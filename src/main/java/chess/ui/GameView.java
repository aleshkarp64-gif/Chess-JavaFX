package chess.ui;

import chess.game.Board;
import chess.game.ClockText;
import chess.game.CompletedGame;
import chess.game.DeadlineTimer;
import chess.game.Game;
import chess.game.MaterialBalance;
import chess.game.Move;
import chess.game.Piece;
import chess.game.Square;
import chess.game.TimeControl;
import chess.game.TimeSource;
import chess.net.Match;
import chess.rules.ChessRules;
import javafx.animation.AnimationTimer;
import javafx.application.Platform;
import javafx.geometry.Pos;
import javafx.scene.control.Alert;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonType;
import javafx.scene.control.Label;
import javafx.scene.control.ListView;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;

import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * Показывает доску, полосы игроков с часами и ход партии. Команды передаёт судье Match.
 * Тик часов меняет только текст двух часов: доска, список ходов и кнопки не перерисовываются.
 */
public final class GameView extends HBox {
    /** Связи экрана с приложением. null у действия — кнопки нет (например, на отдельной доске). */
    record Hooks(Consumer<CompletedGame> onCompleted, Runnable showHistory, Runnable retrySave,
                 Runnable leave, Consumer<Move> sound, Runnable warning, Runnable newGame, Runnable rematch) {
        static Hooks standalone() {
            return new Hooks(completed -> {}, null, () -> {}, null, move -> {}, () -> {}, null, null);
        }
    }

    private final Match match;
    private final Game game;
    private final TimeSource time;
    private final LanGame lan;
    private final Hooks hooks;
    private final BoardView board;
    private final GameSettings settings;
    private final CapturedPiecesView white;
    private final CapturedPiecesView black;
    private final Label modeLabel = new Label();
    private final Label turnLabel = new Label();
    private final Label feedback = new Label();
    private final Label networkStatus = new Label();
    private final ListView<String> history = new ListView<>();
    private final GridPane promotion = new GridPane();
    private final GameActions actions;
    private final Button openHistory = new Button("История партий");
    private final Button networkButton = new Button();
    private final VBox saveWarning = new VBox(4);
    private final VBox pauseOverlay = new VBox(10);
    private final Label pauseDetail = new Label();
    private final Button resume = new Button("▶ Продолжить");
    private final AnimationTimer ticker;
    private final DeadlineTimer deadline;
    private final boolean[] warned = new boolean[2];
    private Square selected;
    private Square promotionTarget;
    private Square draggedTo;
    private int shownMoves = -1;
    private boolean shownPaused;
    private boolean shownVerdict;
    private boolean shownFinished;
    private UUID reportedResult;

    /** Отдельная доска без часов. Используется в проверках и замерах. */
    public GameView(Game game) {
        this(started(new Match(game, TimeControl.NONE, TimeSource.SYSTEM)), null, Piece.Color.WHITE,
                Hooks.standalone(), new GameSettings());
    }

    private static Match started(Match match) {
        match.start();
        return match;
    }

    GameView(Match match, LanGame lan, Piece.Color bottom, Hooks hooks, GameSettings settings) {
        this.match = match;
        this.game = match.game;
        this.time = match.time();
        this.lan = lan;
        this.hooks = hooks;
        this.settings = settings;
        match.checkDeadPositionsAsync(Platform::runLater, () -> {
            // У создателя прямой партии итог фоновой проверки рассылает судья.
            if (lan != null) lan.positionSettled();
            afterAction();
        });
        actions = new GameActions(match, lan, this::afterAction, hooks.newGame(), hooks.rematch());
        deadline = new DeadlineTimer(time, () -> Platform.runLater(this::checkClock));

        openHistory.setId("open-history");
        openHistory.setVisible(hooks.showHistory() != null);
        openHistory.managedProperty().bind(openHistory.visibleProperty());
        if (hooks.showHistory() != null) {
            openHistory.setOnAction(event -> hooks.showHistory().run());
        }
        openHistory.setMaxWidth(Double.MAX_VALUE);

        networkButton.setId(lan == null ? "main-menu" : "leave-network");
        networkButton.setText(lan == null ? "В главное меню" : lan.rated() ? "В клуб" : "Выйти из партии");
        networkButton.setMaxWidth(Double.MAX_VALUE);
        networkButton.setVisible(hooks.leave() != null);
        networkButton.managedProperty().bind(networkButton.visibleProperty());
        if (hooks.leave() != null) {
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
                hooks.leave().run();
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
        retry.setOnAction(event -> hooks.retrySave().run());
        saveWarning.getChildren().addAll(message, retry);
        saveWarning.managedProperty().bind(saveWarning.visibleProperty());
        showSaveWarning(false);

        setAlignment(Pos.CENTER);
        setSpacing(12);
        boolean flipped = bottom == Piece.Color.BLACK;
        board = new BoardView(game, flipped, this);
        white = new CapturedPiecesView(Piece.Color.WHITE, lan == null ? "Белые" : lan.playerName(Piece.Color.WHITE),
                lan == null ? null : lan.rating(Piece.Color.WHITE));
        black = new CapturedPiecesView(Piece.Color.BLACK, lan == null ? "Чёрные" : lan.playerName(Piece.Color.BLACK),
                lan == null ? null : lan.rating(Piece.Color.BLACK));
        white.showCaptures(settings.captures);
        black.showCaptures(settings.captures);
        white.clock.setVisible(match.timed());
        black.clock.setVisible(match.timed());

        createPauseOverlay();
        StackPane boardArea = new StackPane(board, pauseOverlay);
        boardArea.setMaxSize(USE_PREF_SIZE, USE_PREF_SIZE);
        VBox table = new VBox(flipped ? white : black, boardArea, flipped ? black : white);
        table.setAlignment(Pos.CENTER);
        getChildren().addAll(table, createSidePanel());

        ticker = new AnimationTimer() {
            @Override
            public void handle(long now) {
                tick();
            }
        };
        // Обновление надписи нужно только видимому экрану. Судья и дедлайн от него не зависят.
        sceneProperty().addListener((observable, previous, scene) -> {
            if (scene != null && match.timed()) ticker.start();
            else ticker.stop();
        });
        refresh();
    }

    /** Доска готова к вводу: для партии за одним ПК начинаем отсчёт. */
    void begin() {
        if (match.start(time.nanos())) afterAction();
    }

    /** Уход с активной доски за одним ПК ставит партию на паузу. */
    void pauseForLeaving() {
        if (lan == null && match.timed() && match.pause(time.nanos())) refresh();
    }

    boolean active() {
        return !game.finished() && (match.timed() || !game.moves().isEmpty());
    }

    Match match() {
        return match;
    }

    /** Освобождаем таймеры, когда экран больше не нужен. */
    void dispose() {
        ticker.stop();
        deadline.close();
    }

    void settlePosition() {
        game.settlePosition();
    }

    void showSaveWarning(boolean show) {
        saveWarning.setVisible(show);
    }

    void focusHistoryButton() {
        if (match.paused()) resume.requestFocus();
        else openHistory.requestFocus();
    }

    private void createPauseOverlay() {
        Label title = new Label("Партия на паузе");
        title.setId("pause-title");
        title.getStyleClass().add("pause-title");
        pauseDetail.setId("pause-detail");
        pauseDetail.getStyleClass().add("move-feedback");
        pauseDetail.setWrapText(true);
        pauseDetail.setTextAlignment(javafx.scene.text.TextAlignment.CENTER);
        resume.setId("resume");
        resume.getStyleClass().add("primary");
        resume.setDefaultButton(false);
        resume.setOnAction(event -> {
            if (match.resume(time.nanos())) {
                afterAction();
                board.requestFocus();
            }
        });
        VBox card = new VBox(8, title, pauseDetail, resume);
        card.setAlignment(Pos.CENTER);
        card.getStyleClass().add("pause-card");
        card.setMaxSize(260, USE_PREF_SIZE);
        pauseOverlay.getChildren().add(card);
        pauseOverlay.setAlignment(Pos.CENTER);
        pauseOverlay.getStyleClass().add("pause-overlay");
        pauseOverlay.setVisible(false);
        pauseOverlay.setPickOnBounds(true);
    }

    private VBox createSidePanel() {
        modeLabel.setId("game-mode");
        modeLabel.getStyleClass().add("game-mode");
        modeLabel.setText(modeText());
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

        VBox panel = new VBox(8, modeLabel, turnLabel, networkStatus, feedback, saveWarning, title, history,
                promotion, actions, openHistory, networkButton);
        double height = Board.SIZE * BoardView.CELL_SIZE + 2 * 38;
        panel.setPrefSize(260, height);
        panel.setMinWidth(260);
        panel.setMaxWidth(260);
        panel.setMaxHeight(height);
        return panel;
    }

    private String modeText() {
        TimeControl control = match.control();
        String clock = control.timed() ? control.category() + " " + control.label() : "Без времени";
        String place = lan == null ? "За одним ПК" : lan.rated() ? "На рейтинг" : "Без рейтинга";
        return clock + " · " + place;
    }

    private boolean canMove() {
        return !game.finished() && promotionTarget == null && !actions.confirming()
                && (lan == null ? match.canPlay(game.turn()) : lan.canPlay());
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
        // Момент полной команды фиксируем до проверки хода и перерисовки.
        long at = time.nanos();
        Game.MoveResult result = lan == null ? match.move(game.turn(), selected, address, choice, at)
                : lan.move(selected, address, choice);
        switch (result) {
            case MOVED -> afterAction();
            case ILLEGAL_MOVE -> feedback.setText("Так ходить нельзя. Выбери другую клетку.");
            case GAME_OVER -> afterAction();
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
        (lan == null ? match.completedGame() : lan.completedGame()).ifPresent(result -> {
            if (!result.id().equals(reportedResult)) {
                reportedResult = result.id();
                hooks.onCompleted().accept(result);
            }
        });
    }

    private void checkClock() {
        if (lan == null && match.checkFlag(time.nanos())) afterAction();
        else armDeadline();
    }

    private void armDeadline() {
        if (lan == null) deadline.arm(match.deadline());
    }

    /** Один кадр часов: только текст, состояние и разовый сигнал. */
    private void tick() {
        long now = time.nanos();
        Piece.Color running = match.running();
        for (Piece.Color side : Piece.Color.values()) {
            long left = match.remaining(side, now);
            boolean active = running == side;
            (side == Piece.Color.WHITE ? white : black).clock.show(left, active,
                    lan != null && lan.awaitingVerdict(side, now));
            if (active && ClockText.low(left) && !warned[side.ordinal()]) {
                warned[side.ordinal()] = true;
                boolean mine = lan == null || lan.player == side;
                if (mine && settings.sound.get()) hooks.warning().run();
            }
        }
        if (lan == null && running != null && now >= match.deadline()) checkClock();
        boolean verdict = lan != null && running != null && lan.awaitingVerdict(running, now);
        if (verdict != shownVerdict) {
            shownVerdict = verdict;
            if (verdict) feedback.setText("На часах ноль. Ждём подтверждения ведущего.");
            actions.showOptions();
        }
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
        if (moves.isEmpty() && shownMoves != 0) {
            warned[0] = warned[1] = false;
        }
        shownMoves = moves.size();
        markSelection(null);
        if (newMove) {
            Move last = moves.getLast();
            Runnable impact = () -> {
                if (settings.sound.get()) hooks.sound().accept(last);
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
        showPause();
        if (game.finished() && !shownFinished) board.cancelDrag();
        shownFinished = game.finished();
        if (match.timed()) tick();
        armDeadline();
    }

    boolean finished() {
        return game.finished();
    }

    /** Строка для экрана истории, пока сетевая партия идёт: очередь и оба остатка. */
    String liveSummary() {
        long now = time.nanos();
        String turn = game.turn() == Piece.Color.WHITE ? "ход белых" : "ход чёрных";
        if (!match.timed()) return "Сетевая партия идёт · " + turn;
        return "Сетевая партия идёт · " + turn + " · белые "
                + ClockText.format(match.remaining(Piece.Color.WHITE, now)) + " · чёрные "
                + ClockText.format(match.remaining(Piece.Color.BLACK, now));
    }

    private void showPause() {
        boolean paused = match.paused() && !game.finished();
        pauseOverlay.setVisible(paused);
        if (paused) {
            long now = time.nanos();
            pauseDetail.setText("Часы стоят\nбелые " + ClockText.format(match.remaining(Piece.Color.WHITE, now))
                    + " · чёрные " + ClockText.format(match.remaining(Piece.Color.BLACK, now)));
            feedback.setText("Нажми «Продолжить», чтобы вернуться к игре.");
        }
        if (paused && !shownPaused && getScene() != null) resume.requestFocus();
        shownPaused = paused;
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
            } else if (!lan.started()) {
                feedback.setText("Ждём, когда доска соперника будет готова. Часы пока стоят.");
            } else if (lan.awaitingAnswer()) {
                feedback.setText(lan.canAnswer() ? "Соперник предлагает ничью. Можно ответить или сделать ход."
                        : "Ждём ответа на предложение ничьей. Ходить можно.");
            } else if (!lan.canPlay() && game.turn() != lan.player) {
                feedback.setText("Ждём ход соперника.");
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
            feedback.setText(reasonText(game));
        } else {
            String turn = game.turn() == Piece.Color.WHITE ? "Ход белых" : "Ход чёрных";
            turnLabel.setText(turn + (game.inCheck() ? " · Шах" : ""));
        }
    }

    static String reasonText(Game game) {
        return switch (game.reason()) {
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
        };
    }

    static String timeoutText(Piece.Color loser) {
        return loser == Piece.Color.WHITE ? "У белых закончилось время" : "У чёрных закончилось время";
    }

    static String resultLabel(Piece.Color winner) {
        return winner == null ? "Ничья" : winner == Piece.Color.WHITE ? "Победа белых" : "Победа чёрных";
    }
}
