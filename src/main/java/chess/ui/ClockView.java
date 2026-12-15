package chess.ui;

import chess.game.ClockText;
import chess.game.Piece;
import javafx.css.PseudoClass;
import javafx.geometry.Pos;
import javafx.scene.AccessibleRole;
import javafx.scene.control.Label;
import javafx.scene.layout.HBox;

/**
 * Часы игрока в его полосе. Место фиксированное, поэтому смена цифр и десятых
 * не сдвигает ни полосу, ни доску. Ходит — ▶ и тёмный фон, мало времени — ⚠ и красный.
 */
final class ClockView extends HBox {
    static final double WIDTH = 140;
    private static final PseudoClass ACTIVE = PseudoClass.getPseudoClass("active");
    private static final PseudoClass LOW = PseudoClass.getPseudoClass("low");
    private static final PseudoClass WAITING = PseudoClass.getPseudoClass("waiting");
    private final Label marker = new Label();
    private final Label digits = new Label();
    private final String owner;
    private String shown;
    private boolean active;
    private boolean low;
    private boolean waiting;

    ClockView(Piece.Color side) {
        super(4);
        String key = side == Piece.Color.WHITE ? "white" : "black";
        owner = side == Piece.Color.WHITE ? "белых" : "чёрных";
        setId(key + "-clock");
        getStyleClass().add("clock");
        setAlignment(Pos.CENTER_RIGHT);
        setMinSize(WIDTH, 32);
        setPrefSize(WIDTH, 32);
        setMaxSize(WIDTH, 32);
        setFocusTraversable(false);
        setAccessibleRole(AccessibleRole.TEXT);
        marker.getStyleClass().add("clock-marker");
        marker.setMinWidth(USE_PREF_SIZE);
        digits.getStyleClass().add("clock-digits");
        digits.setMinWidth(USE_PREF_SIZE);
        digits.setId(key + "-clock-text");
        getChildren().addAll(marker, digits);
    }

    String text() {
        return digits.getText();
    }

    /** Меняем узлы только при изменении видимой строки или состояния. */
    void show(long nanos, boolean running, boolean awaitingConfirmation) {
        String text = ClockText.format(nanos);
        boolean warn = ClockText.low(nanos);
        if (running != active) {
            active = running;
            pseudoClassStateChanged(ACTIVE, running);
        }
        if (warn != low) {
            low = warn;
            pseudoClassStateChanged(LOW, warn);
        }
        if (awaitingConfirmation != waiting) {
            waiting = awaitingConfirmation;
            pseudoClassStateChanged(WAITING, awaitingConfirmation);
        }
        String sign = (low ? "⚠" : "") + (active ? "▶" : "");
        if (!sign.equals(marker.getText())) marker.setText(sign);
        if (!text.equals(shown)) {
            shown = text;
            digits.setText(text);
            setAccessibleText("Часы " + owner + ": " + ClockText.spoken(nanos)
                    + (active ? ", идёт время" : "") + (low ? ", мало времени" : ""));
        }
    }
}
