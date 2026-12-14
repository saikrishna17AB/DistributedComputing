import java.io.Serializable;
import java.rmi.Remote;
import java.rmi.RemoteException;
import java.util.List;

/** Remote interface of the treasure-hunt world server (Problem 4). */
public interface TreasureService extends Remote {

    enum Dir { N, S, E, W }
    enum MissionState { RECRUITING, IN_PROGRESS, COMPLETED }
    enum ExplorerState { ACTIVE, EXHAUSTED, DISCONNECTED, LEFT }

    /** Public information about one explorer (sent by value). */
    class ExplorerView implements Serializable {
        private static final long serialVersionUID = 1L;
        public final int id, row, col, energy, score;
        public final String name;
        public final ExplorerState state;
        public ExplorerView(int id, String name, int row, int col, int energy, int score, ExplorerState state) {
            this.id = id; this.name = name; this.row = row; this.col = col;
            this.energy = energy; this.score = score; this.state = state;
        }
        @Override public String toString() {
            return name + "#" + id + " @(" + row + "," + col + ") energy=" + energy + " score=" + score + " " + state;
        }
    }

    /** Outcome of a remote operation. 'me' is the caller's explorer data (null for unknown ids). */
    class Result implements Serializable {
        private static final long serialVersionUID = 1L;
        public final boolean ok;
        public final String message;
        public final ExplorerView me;
        public Result(boolean ok, String message, ExplorerView me) { this.ok = ok; this.message = message; this.me = me; }
        @Override public String toString() { return (ok ? "OK: " : "REJECTED: ") + message; }
    }

    /**
     * What the team knows: the SHARED map (only cells somebody has discovered),
     * all explorers, treasures left and the discovery/message feed.
     */
    class WorldView implements Serializable {
        private static final long serialVersionUID = 1L;
        public final MissionState mission;
        public final char[][] known;                 // '?' unknown, '.' empty, '#' obstacle, 'T' treasure, '^' trap
        public final List<ExplorerView> explorers;
        public final int treasuresRemaining;
        public final List<String> feed;
        public WorldView(MissionState mission, char[][] known, List<ExplorerView> explorers, int treasuresRemaining, List<String> feed) {
            this.mission = mission; this.known = known; this.explorers = explorers;
            this.treasuresRemaining = treasuresRemaining; this.feed = feed;
        }
        public String render() {
            char[][] g = new char[known.length][];
            for (int r = 0; r < known.length; r++) g[r] = known[r].clone();
            for (ExplorerView e : explorers) if (e.state == ExplorerState.ACTIVE) g[e.row][e.col] = Character.forDigit(e.id % 10, 10);
            StringBuilder sb = new StringBuilder("Mission: " + mission + " | treasures left: " + treasuresRemaining + "\n");
            for (char[] row : g) { for (char c : row) sb.append(c).append(' '); sb.append('\n'); }
            for (ExplorerView e : explorers) sb.append("  ").append(e).append('\n');
            int from = Math.max(0, feed.size() - 5);
            for (int i = from; i < feed.size(); i++) sb.append("  > ").append(feed.get(i)).append('\n');
            return sb.toString();
        }
    }

    /** Join the mission (spawns on a free start cell). */
    Result join(String name) throws RemoteException;

    /** Move one cell. Rejected for walls, obstacles, occupied cells, wrong mission/explorer state. */
    Result move(int id, Dir dir) throws RemoteException;

    /** Reveal the 3x3 area around the explorer into the shared map (costs 1 energy). */
    Result scan(int id) throws RemoteException;

    /** Post a message to the shared feed. */
    Result share(int id, String message) throws RemoteException;

    /** Read the shared knowledge; also counts as a heartbeat. Null for unknown ids. */
    WorldView view(int id) throws RemoteException;

    /** Keep-alive. Returns false if the explorer is no longer ACTIVE. */
    boolean heartbeat(int id) throws RemoteException;

    /** Leave the mission voluntarily. */
    Result leave(int id) throws RemoteException;
}
