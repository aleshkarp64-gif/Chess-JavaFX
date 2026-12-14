package chess.game;

/** Считаем изменение один раз для белых. У чёрных оно с противоположным знаком. */
public final class Elo {
    private Elo() {}

    public static int whiteDelta(int white, int black, Piece.Color winner) {
        double expected = 1.0 / (1.0 + Math.pow(10, (black - white) / 400.0));
        double score = winner == null ? 0.5 : winner == Piece.Color.WHITE ? 1 : 0;
        return (int) Math.round(32 * (score - expected));
    }
}
