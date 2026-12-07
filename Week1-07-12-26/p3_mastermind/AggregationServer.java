import java.rmi.RemoteException;
import java.rmi.registry.LocateRegistry;
import java.rmi.registry.Registry;
import java.rmi.server.UnicastRemoteObject;
import java.security.SecureRandom;
import java.util.*;
import java.util.concurrent.*;

/**
 * Aggregation node.
 *  1. validates the guess (under the lock),
 *  2. fans the guess out to all compute nodes IN PARALLEL (outside the lock, so players do not block each other),
 *  3. retries nodes that fail/time out once,
 *  4. combines the partial results,
 *  5. commits the attempt (under the lock) - only if the game is still ACTIVE.
 */
public class AggregationServer extends UnicastRemoteObject implements MastermindService {
    private static final long serialVersionUID = 1L;
    public static final int CODE_LEN = 4;
    public static boolean VERBOSE = true;
    private static Registry registry;

    private final int maxAttempts;
    private final long timeoutMs;
    private final Object lock = new Object();
    private final ExecutorService pool = Executors.newCachedThreadPool(r -> {
        Thread t = new Thread(r, "mm-fanout"); t.setDaemon(true); return t; });

    private State state = State.WAITING_FOR_NODES;
    private int gameId = 0, attempts = 0;
    private String winner = null;
    private List<ComputeNode> nodes = new ArrayList<>();
    private List<String> nodeNames = new ArrayList<>();
    private final List<String> players = new ArrayList<>();
    private final List<String> history = new ArrayList<>();

    public AggregationServer(int maxAttempts, long timeoutMs) throws RemoteException {
        super();
        this.maxAttempts = maxAttempts;
        this.timeoutMs = timeoutMs;
    }

    private void log(String s) { if (VERBOSE) System.out.println("[aggregator] " + s); }

    /**
     * Start a new game: split the secret into slices (one per node) and hand them out.
     * The aggregator does NOT keep the secret. secret == null -> random code.
     */
    public boolean startGame(List<ComputeNode> ns, List<String> names, int[] secret) {
        if (ns.isEmpty() || ns.size() > CODE_LEN) return false;
        synchronized (lock) {
            int[] code = secret != null ? secret.clone() : randomCode();
            int gid = gameId + 1;
            try {
                for (int i = 0; i < ns.size(); i++) {
                    int from = i * CODE_LEN / ns.size(), to = (i + 1) * CODE_LEN / ns.size();
                    ns.get(i).assign(gid, from, Arrays.copyOfRange(code, from, to));
                }
            } catch (RemoteException e) {
                state = State.WAITING_FOR_NODES;
                log("could not assign slices: " + e.getMessage());
                return false;
            }
            gameId = gid; nodes = new ArrayList<>(ns); nodeNames = new ArrayList<>(names);
            attempts = 0; winner = null; history.clear();
            state = State.ACTIVE;
            log("game " + gid + " started with " + ns.size() + " compute node(s) -> ACTIVE");
            return true;
        }
    }

    private static int[] randomCode() {
        SecureRandom r = new SecureRandom();
        int[] c = new int[CODE_LEN];
        for (int i = 0; i < CODE_LEN; i++) c[i] = r.nextInt(10);
        return c;
    }

    @Override
    public int register(String name) {
        synchronized (lock) {
            if (name == null || name.trim().isEmpty()) return -2;
            players.add(name.trim());
            log(name.trim() + " registered (id " + (players.size() - 1) + ")");
            return players.size() - 1;
        }
    }

    @Override
    public Feedback guess(int playerId, int[] digits) {
        final int gid;
        final List<ComputeNode> ns;
        final List<String> nms;
        synchronized (lock) {
            if (playerId < 0 || playerId >= players.size()) return reject("Unknown player id " + playerId);
            if (state == State.WAITING_FOR_NODES) return reject("Game not started: compute nodes are not ready");
            if (state == State.SOLVED || state == State.FAILED) return reject("Game is over (" + state + ")");
            if (digits == null || digits.length != CODE_LEN) return reject("A guess must contain exactly " + CODE_LEN + " digits");
            for (int d : digits) if (d < 0 || d > 9) return reject("Every digit must be between 0 and 9");
            gid = gameId; ns = nodes; nms = nodeNames;
        }

        // ---- distributed evaluation, outside the lock ----
        ComputeNode.PartialResult[] part = new ComputeNode.PartialResult[ns.size()];
        List<String> missing = evaluateAll(ns, nms, gid, digits, part);

        synchronized (lock) {
            if (gid != gameId || state != State.ACTIVE)
                return reject("Game ended while your guess was being evaluated (" + state + ")");
            if (!missing.isEmpty()) {
                log("incomplete evaluation, missing " + missing + " - attempt not counted");
                return new Feedback(false, false, 0, 0, 0, state,
                        "Incomplete: no answer from " + missing + ". The attempt was NOT counted - try again.", missing);
            }
            int exact = 0;
            int[] us = new int[10], ug = new int[10];
            for (ComputeNode.PartialResult r : part) {
                exact += r.exact;
                for (int d = 0; d < 10; d++) { us[d] += r.unmatchedSecret[d]; ug[d] += r.unmatchedGuess[d]; }
            }
            int misplaced = 0;
            for (int d = 0; d < 10; d++) misplaced += Math.min(us[d], ug[d]);

            attempts++;
            int no = attempts;
            String who = players.get(playerId);
            history.add("#" + no + " " + who + ": " + join(digits) + " -> exact=" + exact + " misplaced=" + misplaced);
            String msg = "Evaluated by " + ns.size() + " node(s)";
            if (exact == CODE_LEN) { state = State.SOLVED; winner = who; msg = "Code cracked by " + who + "!"; }
            else if (attempts >= maxAttempts) { state = State.FAILED; msg = "Out of attempts - game over"; }
            log(history.get(history.size() - 1) + "  state=" + state);
            return new Feedback(true, true, exact, misplaced, no, state, msg, new ArrayList<String>());
        }
    }

    /** Ask all nodes in parallel; retry the ones that failed once. Returns names of nodes still missing. */
    private List<String> evaluateAll(List<ComputeNode> ns, List<String> nms, int gid, int[] digits,
                                     ComputeNode.PartialResult[] out) {
        for (int round = 0; round < 2; round++) {
            Map<Integer, Future<ComputeNode.PartialResult>> fs = new LinkedHashMap<>();
            for (int i = 0; i < ns.size(); i++) {
                if (out[i] != null) continue;
                final ComputeNode n = ns.get(i);
                fs.put(i, pool.submit(() -> n.evaluate(gid, digits.clone())));
            }
            if (fs.isEmpty()) break;
            long end = System.currentTimeMillis() + timeoutMs;
            for (Map.Entry<Integer, Future<ComputeNode.PartialResult>> e : fs.entrySet()) {
                try {
                    out[e.getKey()] = e.getValue().get(Math.max(1, end - System.currentTimeMillis()), TimeUnit.MILLISECONDS);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt(); e.getValue().cancel(true);
                } catch (Exception ex) {                      // timeout, RemoteException, ...
                    e.getValue().cancel(true);
                }
            }
        }
        List<String> missing = new ArrayList<>();
        for (int i = 0; i < out.length; i++) if (out[i] == null) missing.add(nms.get(i));
        return missing;
    }

    @Override
    public Status getStatus() {
        synchronized (lock) {
            String secret = null;
            if (state == State.SOLVED || state == State.FAILED) {
                StringBuilder sb = new StringBuilder();
                for (ComputeNode n : nodes) {
                    try { sb.append(join(n.reveal(gameId))); } catch (RemoteException e) { sb.append('?'); }
                }
                secret = sb.toString();
            }
            return new Status(state, attempts, maxAttempts, winner, new ArrayList<>(history), secret);
        }
    }

    private Feedback reject(String why) {
        log("rejected: " + why);
        return new Feedback(false, true, 0, 0, 0, state, why, new ArrayList<String>());
    }

    private static String join(int[] d) { StringBuilder sb = new StringBuilder(); for (int x : d) sb.append(x); return sb.toString(); }

    /** Usage: java AggregationServer <port> <maxAttempts> <timeoutMs> host:port [host:port ...] (1-4 nodes) */
    public static void main(String[] args) throws Exception {
        int port = Integer.parseInt(args[0]);
        int max = Integer.parseInt(args[1]);
        long timeout = Long.parseLong(args[2]);
        registry = LocateRegistry.createRegistry(port);
        AggregationServer srv = new AggregationServer(max, timeout);
        registry.rebind("Mastermind", srv);
        System.out.println("Aggregation node ready on port " + port + " - waiting for compute nodes...");
        List<ComputeNode> ns = new ArrayList<>();
        List<String> names = new ArrayList<>();
        for (int i = 3; i < args.length; i++) {
            String[] hp = args[i].split(":");
            while (true) {
                try {
                    ComputeNode n = (ComputeNode) LocateRegistry.getRegistry(hp[0], Integer.parseInt(hp[1])).lookup("ComputeNode");
                    names.add(n.nodeName()); ns.add(n);
                    System.out.println("  connected to node " + n.nodeName() + " at " + args[i]);
                    break;
                } catch (Exception e) { Thread.sleep(1000); }
            }
        }
        System.out.println(srv.startGame(ns, names, null) ? "Game ACTIVE." : "Could not start game.");
    }
}
