package chess.net;

import chess.game.Game;
import chess.game.Move;
import chess.game.Piece.Color;
import chess.game.Piece.Type;
import chess.game.Square;

import java.util.Objects;

/** Одни правила команд для сервера, прямой партии и копий доски в окнах. */
public final class Match {
    public final Game game = new Game();
    private Color offering;

    public boolean canPlay(Color side) {
        return !game.finished() && offering == null && game.turn() == side;
    }

    public boolean canAnswer(Color side) {
        return offering != null && offering != side;
    }

    public boolean awaitingAnswer() {
        return offering != null;
    }

    public static String coordinates(Square from, Square to, Type promotion) {
        return from + " " + to + " " + (promotion == null ? "-" : promotion.name());
    }

    public Game.MoveResult play(Color side, String action) {
        if (canAnswer(side)) {
            if (action.equals("DECLINE") || (action.equals("ACCEPT") && game.agreeDraw())) {
                offering = null;
                return Game.MoveResult.MOVED;
            }
        }
        if (!canPlay(side)) return Game.MoveResult.WRONG_TURN;
        if (action.equals("OFFER") && game.canAgreeDraw()) {
            offering = side;
            return Game.MoveResult.MOVED;
        }
        if (action.equals("RESIGN") && game.resign() || action.equals("CLAIM") && game.claimDraw()) {
            return Game.MoveResult.MOVED;
        }
        String[] parts = action.split(" ", -1);
        if (parts.length == 4) {
            try {
                Square from = Square.fromAddress(parts[1]);
                Square to = Square.fromAddress(parts[2]);
                Type promotion = parts[3].equals("-") ? null : Type.valueOf(parts[3]);
                if (parts[0].equals("MOVE")) return game.tryMove(from, to, promotion);
                if (parts[0].equals("CLAIM")) {
                    for (Move m : game.claimMoves()) {
                        if (m.from().equals(from) && m.to().equals(to)
                                && Objects.equals(m.promotion(), promotion) && game.claimDrawBefore(m)) {
                            return Game.MoveResult.MOVED;
                        }
                    }
                }
            } catch (IllegalArgumentException invalid) {
                return Game.MoveResult.ILLEGAL_MOVE;
            }
        }
        return Game.MoveResult.ILLEGAL_MOVE;
    }
}
