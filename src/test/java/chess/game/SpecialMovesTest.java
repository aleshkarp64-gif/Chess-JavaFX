package chess.game;

import chess.game.Piece.Color;
import chess.game.Piece.Type;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

import static chess.game.Game.MoveResult.*;
import static chess.game.Piece.Color.*;
import static chess.game.Piece.Type.*;
import static chess.game.Plays.*;
import static org.junit.jupiter.api.Assertions.*;

class SpecialMovesTest {
    private static final String ROOKS = "r3k2r/8/8/8/8/8/8/R3K2R";

    private static Game withRights(String placement, Color side) {
        return new Game(new Position(board(placement), side, CastlingRights.ALL, null));
    }

    @ParameterizedTest
    @ValueSource(strings = {"e1g1", "e1c1", "e8g8", "e8c8"})
    void castlesBothWaysForBothColors(String move) {
        String rank = move.substring(1, 2);
        Color side = rank.equals("1") ? WHITE : BLACK;
        Game game = withRights(ROOKS, side);
        play(game, move);
        boolean shortSide = move.contains("g");
        assertNull(game.board().pieceAt("e" + rank));
        assertNull(game.board().pieceAt((shortSide ? "h" : "a") + rank));
        assertEquals(new Piece(side, KING), game.board().pieceAt(move.substring(2)));
        assertEquals(new Piece(side, ROOK), game.board().pieceAt((shortSide ? "f" : "d") + rank));
        assertTrue(game.moves().getFirst().castling());
        assertEquals(side.opposite(), game.turn());
    }

    @Test
    void bothSidesCastleInAContinuousGame() {
        Game game = new Game();
        play(game, "e2e4 e7e5 g1f3 b8c6 f1b5 a7a6 b5a4 g8f6 e1g1 f8e7 f1e1 b7b5 "
                + "a4b3 d7d6 c2c3 e8g8 h2h3 c6a5 b3c2 c7c5 d2d4 d8c7");
        assertEquals(22, game.moves().size());
        assertEquals(2, game.moves().stream().filter(Move::castling).count());
        assertFalse(game.finished());
    }

    @Test
    void kingOrRookReturnDoesNotRestoreRights() {
        Game game = withRights(ROOKS, WHITE);
        play(game, "h1h2 e8e7 h2h1 e7e8");
        assertEquals(ILLEGAL_MOVE, attempt(game, "e1g1"));
        assertTrue(game.destinations(sq("e1")).contains(sq("c1")));
        play(game, "a1a2");
        assertEquals(ILLEGAL_MOVE, attempt(game, "e8g8"));
        assertEquals(ILLEGAL_MOVE, attempt(game, "e8c8"));
        assertEquals(ILLEGAL_MOVE, attempt(game(ROOKS, WHITE), "e1c1"));
    }

    @Test
    void capturingAnUnmovedRookRemovesItsRight() {
        Position start = new Position(board(ROOKS), WHITE, CastlingRights.ALL, null);
        Position after = start.after(new Move(sq("a1"), sq("a8"),
                new Piece(WHITE, ROOK), new Piece(BLACK, ROOK)));
        assertEquals(new CastlingRights(true, false, true, false), after.rights());
    }

    @ParameterizedTest
    @ValueSource(strings = {"k3r3", "k4r2", "k5r1"})
    void cannotCastleOutOfCheckThroughCheckOrIntoCheck(String row) {
        Game game = withRights(row + "/8/8/8/8/8/8/4K2R", WHITE);
        assertEquals(ILLEGAL_MOVE, attempt(game, "e1g1"));
        assertTrue(game.moves().isEmpty());
    }

    @Test
    void longCastleNeedsClearBFileButAttackOnBFileIsFine() {
        assertEquals(ILLEGAL_MOVE, attempt(withRights("4k3/8/8/8/8/8/8/RN2K3", WHITE), "e1c1"));
        assertEquals(ILLEGAL_MOVE, attempt(withRights("4k3/8/8/8/8/8/8/R3K3", WHITE), "e1g1"));
        assertEquals(ILLEGAL_MOVE, attempt(withRights("4k3/8/8/8/8/8/4p3/R3K3", WHITE), "e1c1"));
        play(withRights("1r2k3/8/8/8/8/8/8/R3K3", WHITE), "e1c1");
        assertEquals(ILLEGAL_MOVE, attempt(withRights("r3k3/8/8/8/8/8/8/3R3K", BLACK), "e8c8"));
    }

    @Test
    void enPassantForBothColorsAndExpiry() {
        String line = "e2e4 a7a6 e4e5 d7d5";
        Game white = new Game();
        play(white, line);
        assertEquals(ILLEGAL_MOVE, attempt(white, "a1a3"));
        play(white, "e5d6");
        assertNull(white.board().pieceAt("d5"));
        assertEquals(new Piece(WHITE, PAWN), white.board().pieceAt("d6"));
        assertTrue(white.moves().getLast().enPassant());
        assertEquals(new Piece(BLACK, PAWN), white.moves().getLast().captured());

        Game black = new Game();
        play(black, "a2a3 e7e5 a3a4 e5e4 d2d4 e4d3");
        assertNull(black.board().pieceAt("d4"));
        assertEquals(new Piece(BLACK, PAWN), black.board().pieceAt("d3"));
        Game late = new Game();
        play(late, line + " h2h3 h7h6");
        assertEquals(ILLEGAL_MOVE, attempt(late, "e5d6"));
    }

    @Test
    void enPassantCannotExposeKingAlongRank() {
        Game game = game("7k/5p2/8/r5PK/8/8/8/8", BLACK);
        play(game, "f7f5");
        assertEquals(ILLEGAL_MOVE, attempt(game, "g5f6"));
        assertFalse(game.destinations(sq("g5")).contains(sq("f6")));
        assertEquals(new Piece(BLACK, PAWN), game.board().pieceAt("f5"));
    }

    @ParameterizedTest
    @EnumSource(value = Type.class, names = {"QUEEN", "ROOK", "BISHOP", "KNIGHT"})
    void promotionWithOrWithoutCapture(Type type) {
        Game game = game("1r5k/P7/8/8/8/8/8/6K1", WHITE);
        assertEquals(PROMOTION_REQUIRED, attempt(game, "a7a8"));
        assertEquals(ILLEGAL_MOVE, game.tryMove(sq("a7"), sq("a8"), KING));
        assertEquals(ILLEGAL_MOVE, game.tryMove(sq("a7"), sq("a8"), PAWN));
        assertTrue(game.moves().isEmpty());
        assertEquals(MOVED, game.tryMove(sq("a7"), sq("a8"), type));
        assertEquals(new Piece(WHITE, type), game.board().pieceAt("a8"));
        assertEquals(type, game.moves().getFirst().promotion());

        Game capture = game("6k1/8/8/8/8/8/p7/1R5K", BLACK);
        assertEquals(PROMOTION_REQUIRED, attempt(capture, "a2b1"));
        assertEquals(MOVED, capture.tryMove(sq("a2"), sq("b1"), type));
        assertEquals(new Piece(BLACK, type), capture.board().pieceAt("b1"));
        assertEquals(new Piece(WHITE, ROOK), capture.moves().getFirst().captured());
        assertEquals(type == QUEEN || type == ROOK, capture.inCheck());
    }
}
