import java.rmi.RemoteException;
import java.rmi.registry.LocateRegistry;
import java.rmi.registry.Registry;
import java.rmi.server.UnicastRemoteObject;
import java.util.*;
import java.util.concurrent.*;

/**
 * Nim server. All state changes happen inside synchronized methods.
 * A scheduler thread enforces the per-turn deadline; a turn sequence number makes
 * sure a stale timer (from a turn that already ended) can never eliminate anybody.
 */
public class NimServer extends UnicastRemoteObject implements NimService {
    private static final long serialVersionUID = 1L;
    public static boolean VERBOSE = true;
    private static Registry registry;

    private final int[] piles;
    private final int expectedPlayers;
    private final long timeoutMs;
    private final List<String> names = new ArrayList<>();
    private final List<PlayerStatus> status = new ArrayList<>();
    private State state = State.REGISTERING;
    private int current = -1;
    private String winner = null;
    private String lastEvent = "Waiting for players";
    private long turnSeq = 0, deadline = 0;
    private ScheduledFuture<?> timer;
    private final ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "nim-turn-timer"); t.setDaemon(true); return t; });

    public NimServer(int expectedPlayers, int[] initialPiles, long timeoutMs) throws RemoteException {
        super();
        this.expectedPlayers = expectedPlayers;
        this.piles = initialPiles.clone();
        this.timeoutMs = timeoutMs;
    }

    private void log(String s) { if (VERBOSE) System.out.println("[server] " + s); }

    @Override
    public synchronized int register(String name) {
        if (name == null || name.trim().isEmpty() || names.contains(name.trim())) return -2;
        if (state != State.REGISTERING || names.size() >= expectedPlayers) return -1;
        names.add(name.trim());
        status.add(PlayerStatus.ACTIVE);
        int id = names.size() - 1;
        lastEvent = name.trim() + " joined";
        log(lastEvent + " (id " + id + ")");
        if (names.size() == expectedPlayers) {
            state = State.IN_PROGRESS; current = 0; lastEvent = "Game started";
            log("all players present -> IN_PROGRESS");
            startTurn();
        }
        return id;
    }

    @Override
    public synchronized Result makeMove(int playerId, int pile, int count) {
        if (playerId < 0 || playerId >= names.size()) return reject("Unknown player id " + playerId);
        if (state == State.REGISTERING) return reject("Game has not started: waiting for players");
        if (state == State.FINISHED) return reject("Game is over; winner: " + winner);
        if (status.get(playerId) == PlayerStatus.ELIMINATED) return reject("You were eliminated (turn timeout)");
        if (playerId != current) return reject("Not your turn (it is " + names.get(current) + "'s turn)");
        if (System.currentTimeMillis() > deadline) {            // deadline passed but timer not yet fired
            eliminateCurrent();
            return reject("Too late: your turn timed out and you were eliminated");
        }
        if (pile < 0 || pile >= piles.length) return reject("No such pile: " + pile);
        if (count < 1) return reject("You must remove at least one object");
        if (count > piles[pile]) return reject("Pile " + pile + " only has " + piles[pile] + " object(s)");

        piles[pile] -= count;
        lastEvent = names.get(playerId) + " removed " + count + " from pile " + pile;
        log(lastEvent);
        if (total() == 0) {
            finish(playerId, names.get(playerId) + " removed the last object");
        } else {
            current = nextActive(playerId);
            startTurn();
        }
        return new Result(true, "Move accepted", snapshot());
    }

    @Override
    public synchronized Snapshot getState() { return snapshot(); }

    // ---- internal state-machine helpers (always called with the lock held) ----

    private void startTurn() {
        turnSeq++;
        final long seq = turnSeq;
        final int pid = current;
        deadline = System.currentTimeMillis() + timeoutMs;
        if (timer != null) timer.cancel(false);
        timer = scheduler.schedule(() -> onTimeout(seq, pid), timeoutMs, TimeUnit.MILLISECONDS);
    }

    private synchronized void onTimeout(long seq, int pid) {
        if (state != State.IN_PROGRESS || seq != turnSeq || current != pid) return;   // stale timer
        eliminateCurrent();
    }

    private void eliminateCurrent() {
        int pid = current;
        status.set(pid, PlayerStatus.ELIMINATED);
        lastEvent = names.get(pid) + " did not move within " + timeoutMs + " ms and is eliminated";
        log(lastEvent);
        int active = 0, last = -1;
        for (int i = 0; i < names.size(); i++) if (status.get(i) == PlayerStatus.ACTIVE) { active++; last = i; }
        if (active == 1) finish(last, names.get(last) + " is the last active player");
        else { current = nextActive(pid); startTurn(); }
    }

    private void finish(int pid, String reason) {
        state = State.FINISHED;
        winner = names.get(pid);
        current = -1;
        if (timer != null) timer.cancel(false);
        lastEvent = "GAME OVER - " + reason;
        log(lastEvent);
    }

    private int nextActive(int from) {
        for (int i = 1; i <= names.size(); i++) {
            int idx = (from + i) % names.size();
            if (status.get(idx) == PlayerStatus.ACTIVE) return idx;
        }
        return from;
    }

    private int total() { int t = 0; for (int p : piles) t += p; return t; }

    private Result reject(String why) { log("rejected: " + why); return new Result(false, why, snapshot()); }

    private Snapshot snapshot() {
        long left = state == State.IN_PROGRESS ? Math.max(0, deadline - System.currentTimeMillis()) : 0;
        return new Snapshot(state, piles.clone(), names.toArray(new String[0]),
                status.toArray(new PlayerStatus[0]), current, winner, left, lastEvent);
    }

    /** Usage: java NimServer [port] [players] [timeoutSeconds] [piles e.g. 3,4,5] */
    public static void main(String[] args) throws Exception {
        int port = args.length > 0 ? Integer.parseInt(args[0]) : 1099;
        int players = args.length > 1 ? Integer.parseInt(args[1]) : 3;
        long timeout = (args.length > 2 ? Long.parseLong(args[2]) : 30) * 1000;
        String[] ps = (args.length > 3 ? args[3] : "3,4,5").split(",");
        int[] piles = new int[ps.length];
        for (int i = 0; i < ps.length; i++) piles[i] = Integer.parseInt(ps[i].trim());
        registry = LocateRegistry.createRegistry(port);
        registry.rebind("Nim", new NimServer(players, piles, timeout));
        System.out.println("Nim server ready on port " + port + " (" + players + " players, "
                + timeout / 1000 + "s per turn, piles " + Arrays.toString(piles) + ")");
    }
}
