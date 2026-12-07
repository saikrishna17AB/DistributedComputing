import java.io.Serializable;
import java.rmi.Remote;
import java.rmi.RemoteException;
import java.util.List;

/** Remote interface of the aggregation node = the only thing players talk to. */
public interface MastermindService extends Remote {

    enum State { WAITING_FOR_NODES, ACTIVE, SOLVED, FAILED }

    /** Feedback for one guess. */
    class Feedback implements Serializable {
        private static final long serialVersionUID = 1L;
        public final boolean accepted;       // guess evaluated AND counted as an attempt
        public final boolean complete;       // false => some nodes did not answer
        public final int exact, misplaced, attemptNo;
        public final State state;
        public final String message;
        public final List<String> missingNodes;
        public Feedback(boolean accepted, boolean complete, int exact, int misplaced, int attemptNo,
                        State state, String message, List<String> missingNodes) {
            this.accepted = accepted; this.complete = complete; this.exact = exact;
            this.misplaced = misplaced; this.attemptNo = attemptNo; this.state = state;
            this.message = message; this.missingNodes = missingNodes;
        }
        @Override public String toString() {
            return accepted ? "attempt #" + attemptNo + ": exact=" + exact + " misplaced=" + misplaced + " -> " + state
                            : "REJECTED: " + message;
        }
    }

    /** Read-only description of the game. */
    class Status implements Serializable {
        private static final long serialVersionUID = 1L;
        public final State state;
        public final int attemptsUsed, maxAttempts;
        public final String winner;          // null unless SOLVED
        public final List<String> history;
        public final String secret;          // revealed only when the game is over
        public Status(State state, int attemptsUsed, int maxAttempts, String winner, List<String> history, String secret) {
            this.state = state; this.attemptsUsed = attemptsUsed; this.maxAttempts = maxAttempts;
            this.winner = winner; this.history = history; this.secret = secret;
        }
    }

    /** Returns player id (>= 0) or -2 for an invalid name. */
    int register(String name) throws RemoteException;

    /** Submit a 4-digit guess (each digit 0-9). */
    Feedback guess(int playerId, int[] digits) throws RemoteException;

    Status getStatus() throws RemoteException;
}
