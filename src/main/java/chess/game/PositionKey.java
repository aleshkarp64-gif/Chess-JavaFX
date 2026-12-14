package chess.game;

import chess.game.Piece.Color;
import chess.game.Piece.Type;
import chess.rules.ChessRules;

/** Статья 9.2 ФИДЕ. Номер хода и счётчик 50 ходов не влияют на совпадение. */
public record PositionKey(String placement, Color turn, CastlingRights rights, Square enPassant) {
    public static PositionKey of(Position position) {
        StringBuilder cells = new StringBuilder(64);
        for (Square square : Square.ALL) {
            Piece piece = position.board().pieceAt(square);
            if (piece == null) {
                cells.append('.');
            } else {
                char symbol = switch (piece.type()) {
                    case KING -> 'K';
                    case QUEEN -> 'Q';
                    case ROOK -> 'R';
                    case BISHOP -> 'B';
                    case KNIGHT -> 'N';
                    case PAWN -> 'P';
                };
                cells.append(piece.color() == Color.WHITE ? symbol : Character.toLowerCase(symbol));
            }
        }
        return new PositionKey(cells.toString(), position.turn(), position.rights(), legalTarget(position));
    }

    private static Square legalTarget(Position position) {
        Square target = position.enPassant();
        if (target != null) {
            for (Square from : Square.ALL) {
                Piece piece = position.board().pieceAt(from);
                if (piece != null && piece.color() == position.turn() && piece.type() == Type.PAWN
                        && Math.abs(from.column() - target.column()) == 1
                        && ChessRules.legalMoves(position, from).stream().anyMatch(Move::enPassant)) {
                    return target;
                }
            }
        }
        return null;
    }
}
