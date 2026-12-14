package chess.game;

import java.util.List;
import java.util.stream.IntStream;

/** Координаты клетки в массиве. Клетка a1 имеет столбец 0 и ряд 0. */
public record Square(int column, int row) {
    public static final List<Square> ALL = IntStream.range(0, Board.SIZE * Board.SIZE)
            .mapToObj(i -> new Square(i % Board.SIZE, i / Board.SIZE)).toList();

    public Square {
        if (column < 0 || column >= Board.SIZE || row < 0 || row >= Board.SIZE) {
            throw new IllegalArgumentException("Square outside the board: " + column + ", " + row);
        }
    }

    /** Преобразует шахматный адрес, например e2, в координаты массива. */
    public static Square fromAddress(String address) {
        if (address == null || address.length() != 2) {
            throw new IllegalArgumentException("Invalid square: " + address);
        }
        return new Square(Board.FILES.indexOf(address.charAt(0)), address.charAt(1) - '1');
    }

    @Override
    public String toString() {
        return Character.toString(Board.FILES.charAt(column)) + (row + 1);
    }
}
