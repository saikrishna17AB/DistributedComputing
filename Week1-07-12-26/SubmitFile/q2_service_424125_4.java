import java.io.Serializable;
import java.rmi.Remote;
import java.rmi.RemoteException;

/** Remote interface of the multiplayer Nim server (Problem 2). */
public interface NimService extends Remote {

    enum State { REGISTERING, IN_PROGRESS, FINISHED }
    enum PlayerStatus { ACTIVE, ELIMINATED }

    /** Immutable copy of the game, sent BY VALUE to clients. */
    class Snapshot implements Serializable {
        private static final long serialVersionUID = 1L;
        public final State state;
        public final int[] piles;
        public final String[] players;
        public final PlayerStatus[] status;
        public final int currentPlayer;      // -1 when nobody is to move
        public final String winner;          // null until FINISHED
        public final long turnTimeLeftMs;
        public final String lastEvent;

        public Snapshot(State state, int[] piles, String[] players, PlayerStatus[] status,
                        int currentPlayer, String winner, long turnTimeLeftMs, String lastEvent) {
            this.state = state; this.piles = piles; this.players = players; this.status = status;
            this.currentPlayer = currentPlayer; this.winner = winner;
            this.turnTimeLeftMs = turnTimeLeftMs; this.lastEvent = lastEvent;
        }
        public boolean isOver() { return state == State.FINISHED; }
        public String render() {
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < piles.length; i++) {
                sb.append("Pile ").append(i).append(": ");
                for (int k = 0; k < piles[i]; k++) sb.append("* ");
                sb.append('(').append(piles[i]).append(")\n");
            }
            sb.append("State: ").append(state);
            if (state == State.IN_PROGRESS)
                sb.append(" | turn: ").append(players[currentPlayer]).append(" (").append(turnTimeLeftMs / 1000.0).append("s left)");
            if (winner != null) sb.append(" | WINNER: ").append(winner);
            sb.append("\nEvent: ").append(lastEvent).append('\n');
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

    /** Returns player id (>= 0), -1 = game full/already started, -2 = invalid or duplicate name. */
    int register(String name) throws RemoteException;

    /** Remove 'count' objects from pile 'pile'. */
    Result makeMove(int playerId, int pile, int count) throws RemoteException;

    Snapshot getState() throws RemoteException;
}
