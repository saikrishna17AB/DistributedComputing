import java.io.Serializable;
import java.rmi.Remote;
import java.rmi.RemoteException;

/** Remote interface of the Tic-Tac-Toe game server (Problem 1). */
public interface TicTacToeService extends Remote {

    /** States of the game state machine. */
    enum State { WAITING_FOR_PLAYERS, X_TURN, O_TURN, X_WON, O_WON, DRAW }

    /** Immutable copy of the game, sent BY VALUE to clients. */
    class Snapshot implements Serializable {
        private static final long serialVersionUID = 1L;
        public final State state;
        public final char[][] board;
        public final int moveCount;
        public final String[] players;

        public Snapshot(State state, char[][] board, int moveCount, String[] players) {
            this.state = state; this.board = board; this.moveCount = moveCount; this.players = players;
        }
        public boolean isOver() {
            return state == State.X_WON || state == State.O_WON || state == State.DRAW;
        }
        public String render() {
            StringBuilder sb = new StringBuilder("    0   1   2\n");
            for (int r = 0; r < 3; r++) {
                sb.append(r).append("   ");
                for (int c = 0; c < 3; c++) {
                    sb.append(board[r][c] == ' ' ? '.' : board[r][c]);
                    if (c < 2) sb.append(" | ");
                }
                sb.append('\n');
            }
            return sb.toString();
        }
    }

    /** Outcome of a remote operation: accepted/rejected + reason + fresh snapshot. */
    class Result implements Serializable {
        private static final long serialVersionUID = 1L;
        public final boolean ok;
        public final String message;
        public final Snapshot snapshot;
        public Result(boolean ok, String message, Snapshot snapshot) {
            this.ok = ok; this.message = message; this.snapshot = snapshot;
        }
        @Override public String toString() { return (ok ? "OK: " : "REJECTED: ") + message; }
    }

    /** Returns player id: 0 = X, 1 = O, -1 = game full, -2 = invalid name. */
    int register(String name) throws RemoteException;

    /** Place the caller's mark on (row, col). Validated entirely on the server. */
    Result makeMove(int playerId, int row, int col) throws RemoteException;

    /** Read-only view of the current game. */
    Snapshot getState() throws RemoteException;
}
