package chess.game;

/** Названия можно сохранить в истории независимо от языка надписей на экране. */
public enum EndReason {
    CHECKMATE, STALEMATE, RESIGNATION, RESIGNATION_NO_MATE, AGREEMENT, DEAD_POSITION,
    THREEFOLD_REPETITION, FIFTY_MOVES, FIVEFOLD_REPETITION, SEVENTY_FIVE_MOVES
}
