package chess.ui;

import chess.game.Board;
import chess.game.Game;
import chess.game.Move;
import chess.game.Piece;
import chess.game.Square;
import javafx.css.PseudoClass;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.AccessibleRole;
import javafx.scene.control.Label;
import javafx.scene.input.KeyCode;
import javafx.scene.input.MouseButton;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.StackPane;
import javafx.scene.shape.Circle;
import javafx.scene.text.Text;
import javafx.scene.text.TextBoundsType;

import java.util.function.Consumer;

/** Рисует доску в ориентации игрока и передаёт шахматные адреса экрану партии. */
final class BoardView extends GridPane {
    static final int CELL_SIZE = 64;
    private static final int COORDINATE_SIZE = 28;
    private static final PseudoClass SELECTED = PseudoClass.getPseudoClass("selected");
    private static final PseudoClass LEGAL = PseudoClass.getPseudoClass("legal");
    private static final PseudoClass CHECK = PseudoClass.getPseudoClass("check");

    private static final PseudoClass LAST = PseudoClass.getPseudoClass("last-move");
    private final StackPane[][] squares = new StackPane[Board.SIZE][Board.SIZE];
    private final Game game;
    private final Consumer<Square> choose;

    BoardView(Game game, boolean flipped, Consumer<Square> choose) {
        this.game = game;
        this.choose = choose;
        setAlignment(Pos.CENTER);
        // Отступ справа и сверху уравновешивает подписи слева и снизу.
        setPadding(new Insets(COORDINATE_SIZE, COORDINATE_SIZE, 0, 0));

        for (int row = 0; row < Board.SIZE; row++) {
            int rank = flipped ? row + 1 : Board.SIZE - row;
            add(coordinateLabel(Integer.toString(rank), COORDINATE_SIZE, CELL_SIZE), 0, row);

            for (int column = 0; column < Board.SIZE; column++) {
                // Верхняя левая клетка a8 светлая. Цвет чередуется по строкам и столбцам.
                boolean light = (row + column) % 2 == 0;
                Square address = new Square(flipped ? Board.SIZE - 1 - column : column, rank - 1);
                StackPane square = createSquare(address, light);
                squares[address.row()][address.column()] = square;
                add(square, column + 1, row);
            }
        }

        for (int column = 0; column < Board.SIZE; column++) {
            String file = String.valueOf(Board.FILES.charAt(flipped ? Board.SIZE - 1 - column : column));
            add(coordinateLabel(file, CELL_SIZE, COORDINATE_SIZE), column + 1, Board.SIZE);
        }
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
                choose.accept(address);
            }
        });
        square.setOnKeyPressed(event -> {
            if (event.getCode() == KeyCode.ENTER || event.getCode() == KeyCode.SPACE) {
                choose.accept(address);
                event.consume();
            }
        });
        return square;
    }

    void markSelection(Square selected, Square address) {
        for (Square square : Square.ALL) {
            StackPane cell = cell(square);
            cell.pseudoClassStateChanged(LEGAL, false);
            cell.getChildren().removeIf(Circle.class::isInstance);
        }
        if (selected != null) {
            squares[selected.row()][selected.column()].pseudoClassStateChanged(SELECTED, false);
        }
        selected = address;
        if (selected != null) {
            squares[selected.row()][selected.column()].pseudoClassStateChanged(SELECTED, true);
            for (Square to : game.destinations(selected)) {
                boolean capture = game.board().pieceAt(to) != null
                        || (game.board().pieceAt(selected).type() == Piece.Type.PAWN && selected.column() != to.column());
                Circle hint = new Circle(capture ? 27 : 8);
                hint.getStyleClass().addAll("move-hint", capture ? "capture-ring" : "move-dot");
                hint.setMouseTransparent(true);
                cell(to).pseudoClassStateChanged(LEGAL, true);
                cell(to).getChildren().add(hint);
            }
        }
    }

    StackPane cell(Square address) {
        return squares[address.row()][address.column()];
    }

    void refresh(Move last) {
        for (Square address : Square.ALL) {
            drawPiece(address);
            cell(address).pseudoClassStateChanged(LAST, last != null
                    && (address.equals(last.from()) || address.equals(last.to())));
            Piece piece = game.board().pieceAt(address);
            boolean checkedKing = game.inCheck() && piece != null
                    && piece.type() == Piece.Type.KING && piece.color() == game.turn();
            squares[address.row()][address.column()].pseudoClassStateChanged(CHECK, checkedKing);
        }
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
