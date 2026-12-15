package chess.game;

import chess.game.Piece.Color;

import java.util.random.RandomGenerator;

/** Выбор цвета перед партией. Случайный цвет один раз определяет ведущая сторона. */
public enum ColorChoice {
    WHITE, RANDOM, BLACK;

    public Color resolve(RandomGenerator random) {
        return switch (this) {
            case WHITE -> Color.WHITE;
            case BLACK -> Color.BLACK;
            case RANDOM -> random.nextBoolean() ? Color.WHITE : Color.BLACK;
        };
    }

    public String label() {
        return switch (this) {
            case WHITE -> "Белые";
            case RANDOM -> "Случайно";
            case BLACK -> "Чёрные";
        };
    }
}
