package chess.game;

import chess.game.Piece.Color;
import chess.game.Piece.Type;
import chess.rules.ChessRules;
import chess.rules.MateSearch;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;

/** Ведёт партию. Экран выбирает ход из тех же вариантов, по которым определяются мат и пат. */
public final class Game {
    public enum MoveResult {
        MOVED, WRONG_TURN, ILLEGAL_MOVE, PROMOTION_REQUIRED, GAME_OVER
    }

    private Position position;
    private final List<Move> moves = new ArrayList<>();
    private List<Move> legal;
    private DrawTracker draws;
    private boolean check;
    private CompletedGame completed;
    private Executor owner;
    private Runnable onDeadPosition;
    private CompletableFuture<Boolean> analysis;

    public Game() {
        newGame();
    }

    Game(Position initial) {
        this(initial, 0);
    }

    Game(Position initial, int halfmoves) {
        start(initial, halfmoves);
    }

    /** Только окно включает фоновую проверку. Сервер и обычные партии остаются синхронными. */
    public void checkDeadPositionsAsync(Executor owner, Runnable onDeadPosition) {
        this.owner = owner;
        this.onDeadPosition = onDeadPosition;
    }

    public void newGame() {
        settlePosition();
        start(Position.initial(), 0);
    }

    private void start(Position initial, int halfmoves) {
        position = initial;
        moves.clear();
        completed = null;
        draws = new DrawTracker(initial, halfmoves);
        evaluate();
    }

    public Board board() {
        return position.board();
    }

    public Color turn() {
        return position.turn();
    }

    public boolean inCheck() {
        return check;
    }

    public boolean finished() {
        return completed != null;
    }

    public EndReason reason() {
        return finished() ? completed.reason() : null;
    }

    public Color winner() {
        return finished() ? completed.winner() : null;
    }

    public Optional<CompletedGame> completedGame() {
        return Optional.ofNullable(completed);
    }

    public List<Move> moves() {
        return List.copyOf(moves);
    }

    public int halfmoves() {
        return draws.halfmoves();
    }

    public int occurrences() {
        return draws.occurrences();
    }

    public List<Square> destinations(Square from) {
        return legal.stream().filter(move -> move.from().equals(from)).map(Move::to).distinct().toList();
    }

    public MoveResult tryMove(Square from, Square to) {
        return tryMove(from, to, null);
    }

    public MoveResult tryMove(Square from, Square to, Type promotion) {
        return validateMove(from, to, promotion, true);
    }

    /** До ответа клуба проверяем ход, сохраняя позицию на доске. */
    public MoveResult checkMove(Square from, Square to, Type promotion) {
        return validateMove(from, to, promotion, false);
    }

    private MoveResult validateMove(Square from, Square to, Type promotion, boolean apply) {
        settlePosition();
        if (finished()) {
            return MoveResult.GAME_OVER;
        }
        Piece piece = board().pieceAt(from);
        if (piece == null || piece.color() != turn()) {
            return MoveResult.WRONG_TURN;
        }
        for (Move move : legal) {
            if (!move.from().equals(from) || !move.to().equals(to)) {
                continue;
            }
            if (move.promotion() != null && promotion == null) {
                return MoveResult.PROMOTION_REQUIRED;
            }
            if (move.promotion() == promotion) {
                if (!apply) return MoveResult.MOVED;
                position = position.after(move);
                moves.add(move);
                draws.record(move, position);
                evaluate();
                return MoveResult.MOVED;
            }
        }
        return MoveResult.ILLEGAL_MOVE;
    }

    private void evaluate() {
        check = ChessRules.inCheck(board(), turn());
        legal = ChessRules.legalMoves(position);
        // Мат последним ходом имеет приоритет над автоматической ничьей.
        if (legal.isEmpty()) {
            finish(check ? EndReason.CHECKMATE : EndReason.STALEMATE, check ? turn().opposite() : null, null);
        } else if (owner != null && !moves.isEmpty() && draws.automatic() == null) {
            // В рабочий поток передаём только снимок. Итог фиксируем в потоке владельца.
            Position snapshot = position;
            var task = CompletableFuture.supplyAsync(() -> MateSearch.dead(snapshot));
            analysis = task;
            task.whenCompleteAsync((dead, failure) -> {
                if (analysis == task) settlePosition();
            }, owner);
        } else if (MateSearch.dead(position)) {
            finish(EndReason.DEAD_POSITION, null, null);
        } else if (draws.automatic() != null) {
            finish(draws.automatic(), null, null);
        }
    }

    /** Барьер перед следующим действием. Запоздавший ответ от старой позиции игнорируется. */
    public void settlePosition() {
        if (analysis == null) return;
        boolean dead = analysis.join();
        analysis = null;
        // Итог, зафиксированный раньше (например, по времени), фоновая проверка не меняет.
        if (dead && !finished()) {
            finish(EndReason.DEAD_POSITION, null, null);
            onDeadPosition.run();
        }
    }

    public boolean resign() {
        settlePosition();
        if (finished()) {
            return false;
        }
        Color opponent = turn().opposite();
        if (MateSearch.canMate(position, opponent)) {
            finish(EndReason.RESIGNATION, opponent, null);
        } else {
            finish(EndReason.RESIGNATION_NO_MATE, null, null);
        }
        return true;
    }

    /**
     * У стороны loser закончилось время. Соперник побеждает, если ему возможен мат хотя бы
     * при одной последовательности ходов, иначе ничья. Уже наступивший итог сохраняет силу.
     */
    public boolean flagFall(Color loser) {
        settlePosition();
        if (finished()) {
            return false;
        }
        Color opponent = loser.opposite();
        if (MateSearch.canMate(position, opponent)) {
            finish(EndReason.TIMEOUT, opponent, null);
        } else {
            finish(EndReason.TIMEOUT_NO_MATE, null, null);
        }
        return true;
    }

    public boolean canAgreeDraw() {
        return !finished() && moves.size() >= 2;
    }

    /** Вызывается после подтверждения второго игрока. */
    public boolean agreeDraw() {
        settlePosition();
        if (!canAgreeDraw()) {
            return false;
        }
        finish(EndReason.AGREEMENT, null, null);
        return true;
    }

    public EndReason availableClaim() {
        return finished() ? null : draws.claimNow();
    }

    public boolean claimDraw() {
        settlePosition();
        EndReason reason = availableClaim();
        if (reason == null) {
            return false;
        }
        finish(reason, null, null);
        return true;
    }

    /** Показываем только те намерения, с которыми заявление будет правильным. */
    public List<Move> claimMoves() {
        return legal.stream().filter(move -> draws.claimBefore(position, move) != null).toList();
    }

    public boolean claimDrawBefore(Move intended) {
        settlePosition();
        if (intended == null || !legal.contains(intended)) {
            return false;
        }
        EndReason reason = draws.claimBefore(position, intended);
        if (reason == null) {
            return false;
        }
        finish(reason, null, intended);
        return true;
    }

    private void finish(EndReason reason, Color winner, Move intended) {
        completed = new CompletedGame(UUID.randomUUID(), Instant.now(), winner, reason, moves, intended);
        legal = List.of();
    }
}
