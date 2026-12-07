import java.io.Serializable;
import java.rmi.Remote;
import java.rmi.RemoteException;

/** Remote interface of a computational node: it owns ONE PORTION of the secret code. */
public interface ComputeNode extends Remote {

    /**
     * Partial evaluation of a guess against this node's slice of the secret.
     * 'exact' = right digit in the right position (inside the slice).
     * The two count arrays hold the digits of the slice that were NOT exact matches,
     * so the aggregator can pool them across nodes to count misplaced digits correctly
     * (also when digits repeat).
     */
    class PartialResult implements Serializable {
        private static final long serialVersionUID = 1L;
        public final String nodeName;
        public final int from, to;                 // positions [from, to) handled by this node
        public final int exact;
        public final int[] unmatchedSecret;        // index = digit 0..9
        public final int[] unmatchedGuess;
        public PartialResult(String nodeName, int from, int to, int exact, int[] us, int[] ug) {
            this.nodeName = nodeName; this.from = from; this.to = to; this.exact = exact;
            this.unmatchedSecret = us; this.unmatchedGuess = ug;
        }
    }

    /** Give the node its slice of a new game's secret (digits for positions from..from+len-1). */
    void assign(int gameId, int from, int[] slice) throws RemoteException;

    /** Evaluate the positions this node owns; the full 4-digit guess is passed in. */
    PartialResult evaluate(int gameId, int[] guess) throws RemoteException;

    /** Used by the aggregator after the game ends to reveal the secret. */
    int[] reveal(int gameId) throws RemoteException;

    String nodeName() throws RemoteException;

    /** TESTING HOOK: make the node fail (throw) and/or answer slowly. */
    void setFault(boolean fail, long delayMs) throws RemoteException;
}
