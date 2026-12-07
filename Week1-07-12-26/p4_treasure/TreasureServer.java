import java.rmi.RemoteException;
import java.rmi.registry.LocateRegistry;
import java.rmi.registry.Registry;
import java.rmi.server.UnicastRemoteObject;
import java.util.*;
import java.util.concurrent.*;

/**
 * The server owns the ONE global world. Every operation that reads or changes it is
 * synchronized, so "check that the target cell is free, then move" is atomic: two
 * explorers can never end up on the same cell, whatever the interleaving of requests.
 * A background sweeper turns silent explorers into DISCONNECTED and frees their cell.
 */
public class TreasureServer extends UnicastRemoteObject implements TreasureService {
    private static final long serialVersionUID = 1L;
    public static boolean VERBOSE = true;
    private static Registry registry;

    public static final String[] DEFAULT_LAYOUT = {
        "S..#..T.",
        ".#...#..",
        "...^...#",
        "#.T.#...",
        ".....^..",
        "S.#.T.#.",
        "........",
        ".#.^..TS" };    // S = spawn, # = obstacle, T = treasure, ^ = trap
    static final int TREASURE_SCORE = 10, TREASURE_ENERGY = 5, TRAP_PENALTY = 5, FEED_MAX = 50;

    private enum Cell { EMPTY, OBSTACLE, TREASURE, TRAP }

    private static class Explorer {
        final int id; final String name;
        int r, c, energy, score; ExplorerState st = ExplorerState.ACTIVE; long lastSeen;
        Explorer(int id, String name) { this.id = id; this.name = name; }
    }

    private final int rows, cols, maxEnergy, minExplorers;
    private final long hbTimeoutMs;
    private final Cell[][] grid;
    private final char[][] known;
    private final int[][] occ;                                  // explorer id on that cell, -1 = free
    private final List<int[]> spawns = new ArrayList<>();
    private final Map<Integer, Explorer> explorers = new LinkedHashMap<>();
    private final LinkedList<String> feed = new LinkedList<>();
    private MissionState mission = MissionState.RECRUITING;
    private int treasuresLeft = 0, nextId = 1;
    private final ScheduledExecutorService sweeper = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "heartbeat-sweeper"); t.setDaemon(true); return t; });

    public TreasureServer(String[] layout, int maxEnergy, long hbTimeoutMs, int minExplorers) throws RemoteException {
        super();
        this.rows = layout.length; this.cols = layout[0].length();
        this.maxEnergy = maxEnergy; this.hbTimeoutMs = hbTimeoutMs; this.minExplorers = minExplorers;
        grid = new Cell[rows][cols]; known = new char[rows][cols]; occ = new int[rows][cols];
        for (int r = 0; r < rows; r++) for (int c = 0; c < cols; c++) {
            char ch = layout[r].charAt(c);
            grid[r][c] = ch == '#' ? Cell.OBSTACLE : ch == 'T' ? Cell.TREASURE : ch == '^' ? Cell.TRAP : Cell.EMPTY;
            if (ch == 'T') treasuresLeft++;
            if (ch == 'S') spawns.add(new int[]{r, c});
            known[r][c] = '?'; occ[r][c] = -1;
        }
        if (hbTimeoutMs > 0) {
            long period = Math.max(50, hbTimeoutMs / 4);
            sweeper.scheduleAtFixedRate(() -> { try { sweep(); } catch (Exception e) { } }, period, period, TimeUnit.MILLISECONDS);
        }
    }

    private void log(String s) { if (VERBOSE) System.out.println("[server] " + s); }
    private void post(String s) { feed.add(s); while (feed.size() > FEED_MAX) feed.removeFirst(); log(s); }

    // ------------------------------------------------------------------ remote API

    @Override
    public synchronized Result join(String name) {
        if (name == null || name.trim().isEmpty()) return fail("A name is required", null);
        if (mission == MissionState.COMPLETED) return fail("Mission already completed", null);
        int[] spot = null;
        for (int[] s : spawns) if (occ[s[0]][s[1]] == -1) { spot = s; break; }
        if (spot == null) return fail("No free start cell available", null);
        Explorer e = new Explorer(nextId++, name.trim());
        e.r = spot[0]; e.c = spot[1]; e.energy = maxEnergy; e.lastSeen = now();
        explorers.put(e.id, e);
        occ[e.r][e.c] = e.id;
        reveal(e.r, e.c, false);
        post(e.name + " joined at (" + e.r + "," + e.c + ")");
        if (mission == MissionState.RECRUITING && countActive() >= minExplorers) {
            mission = MissionState.IN_PROGRESS;
            post("Mission started: IN_PROGRESS");
        }
        return ok("Joined as explorer " + e.id, e);
    }

    @Override
    public synchronized Result move(int id, Dir dir) {
        Explorer e = explorers.get(id);
        if (e == null) return fail("Unknown explorer id " + id, null);
        e.lastSeen = now();
        String err = gate(e);
        if (err != null) return fail(err, e);
        if (dir == null) return fail("Direction required", e);
        int nr = e.r + (dir == Dir.S ? 1 : dir == Dir.N ? -1 : 0);
        int nc = e.c + (dir == Dir.E ? 1 : dir == Dir.W ? -1 : 0);
        if (nr < 0 || nr >= rows || nc < 0 || nc >= cols) return fail("Outside the grid", e);
        if (grid[nr][nc] == Cell.OBSTACLE) {
            if (known[nr][nc] == '?') { known[nr][nc] = '#'; post(e.name + " discovered an obstacle at (" + nr + "," + nc + ")"); }
            return fail("Obstacle at (" + nr + "," + nc + ")", e);
        }
        if (occ[nr][nc] != -1) return fail("Cell (" + nr + "," + nc + ") is occupied by " + explorers.get(occ[nr][nc]).name, e);

        occ[e.r][e.c] = -1; e.r = nr; e.c = nc; occ[nr][nc] = e.id;     // atomic check-and-move
        e.energy--;
        reveal(nr, nc, false);
        String msg = "Moved " + dir + " to (" + nr + "," + nc + ")";
        if (grid[nr][nc] == Cell.TREASURE) {
            grid[nr][nc] = Cell.EMPTY; known[nr][nc] = '.'; treasuresLeft--;
            e.score += TREASURE_SCORE; e.energy = Math.min(maxEnergy, e.energy + TREASURE_ENERGY);
            msg += " - TREASURE! +" + TREASURE_SCORE + " score";
            post(e.name + " collected a treasure at (" + nr + "," + nc + ")");
        } else if (grid[nr][nc] == Cell.TRAP) {
            known[nr][nc] = '^'; e.energy = Math.max(0, e.energy - TRAP_PENALTY);
            msg += " - TRAP! -" + TRAP_PENALTY + " energy";
            post(e.name + " triggered a trap at (" + nr + "," + nc + ")");
        }
        if (e.energy <= 0) retire(e, ExplorerState.EXHAUSTED, "ran out of energy");
        checkCompletion();
        return ok(msg, e);
    }

    @Override
    public synchronized Result scan(int id) {
        Explorer e = explorers.get(id);
        if (e == null) return fail("Unknown explorer id " + id, null);
        e.lastSeen = now();
        String err = gate(e);
        if (err != null) return fail(err, e);
        int fresh = 0;
        for (int dr = -1; dr <= 1; dr++) for (int dc = -1; dc <= 1; dc++) {
            int r = e.r + dr, c = e.c + dc;
            if (r < 0 || r >= rows || c < 0 || c >= cols) continue;
            if (known[r][c] == '?') { reveal(r, c, true); fresh++; }
        }
        e.energy--;
        if (e.energy <= 0) retire(e, ExplorerState.EXHAUSTED, "ran out of energy");
        checkCompletion();
        return ok("Scan revealed " + fresh + " new cell(s) - shared with the team", e);
    }

    @Override
    public synchronized Result share(int id, String message) {
        Explorer e = explorers.get(id);
        if (e == null) return fail("Unknown explorer id " + id, null);
        e.lastSeen = now();
        if (mission == MissionState.COMPLETED) return fail("Mission already completed", e);
        if (e.st != ExplorerState.ACTIVE) return fail("Explorer is " + e.st, e);
        if (message == null || message.trim().isEmpty() || message.length() > 120)
            return fail("Message must be 1-120 characters", e);
        post(e.name + ": " + message.trim());
        return ok("Message shared", e);
    }

    @Override
    public synchronized WorldView view(int id) {
        Explorer me = explorers.get(id);
        if (me == null) return null;
        me.lastSeen = now();
        char[][] copy = new char[rows][];
        for (int r = 0; r < rows; r++) copy[r] = known[r].clone();
        List<ExplorerView> list = new ArrayList<>();
        for (Explorer e : explorers.values()) list.add(viewOf(e));
        return new WorldView(mission, copy, list, treasuresLeft, new ArrayList<>(feed));
    }

    @Override
    public synchronized boolean heartbeat(int id) {
        Explorer e = explorers.get(id);
        if (e == null) return false;
        if (e.st == ExplorerState.ACTIVE) e.lastSeen = now();
        return e.st == ExplorerState.ACTIVE;
    }

    @Override
    public synchronized Result leave(int id) {
        Explorer e = explorers.get(id);
        if (e == null) return fail("Unknown explorer id " + id, null);
        if (e.st != ExplorerState.ACTIVE) return fail("Explorer is already " + e.st, e);
        retire(e, ExplorerState.LEFT, "left the mission");
        checkCompletion();
        return ok("You left the mission", e);
    }

    // ------------------------------------------------------------------ internals (lock held)

    /** Common precondition for acting: mission running and explorer active. */
    private String gate(Explorer e) {
        if (mission == MissionState.COMPLETED) return "Mission already completed";
        if (mission == MissionState.RECRUITING) return "Mission has not started: waiting for " + minExplorers + " explorers";
        if (e.st != ExplorerState.ACTIVE) return "Explorer is " + e.st + " and cannot act";
        return null;
    }

    private void reveal(int r, int c, boolean announce) {
        if (known[r][c] != '?') return;
        char ch = grid[r][c] == Cell.OBSTACLE ? '#' : grid[r][c] == Cell.TREASURE ? 'T' : grid[r][c] == Cell.TRAP ? '^' : '.';
        known[r][c] = ch;
        if (announce && ch != '.') post("Discovered " + (ch == '#' ? "an obstacle" : ch == 'T' ? "a TREASURE" : "a TRAP") + " at (" + r + "," + c + ")");
    }

    private void retire(Explorer e, ExplorerState to, String why) {
        e.st = to;
        occ[e.r][e.c] = -1;                                      // free the cell
        post(e.name + " " + why + " -> " + to);
    }

    private void checkCompletion() {
        if (mission != MissionState.IN_PROGRESS) return;
        String why = null;
        if (treasuresLeft == 0) why = "all treasures collected";
        else if (countActive() == 0) why = "no active explorers left";
        if (why == null) return;
        mission = MissionState.COMPLETED;
        Explorer best = null;
        for (Explorer e : explorers.values()) if (best == null || e.score > best.score) best = e;
        post("Mission COMPLETED (" + why + "). Top score: " + (best == null ? "-" : best.name + " with " + best.score));
    }

    private synchronized void sweep() {
        if (mission == MissionState.COMPLETED) return;
        for (Explorer e : explorers.values())
            if (e.st == ExplorerState.ACTIVE && now() - e.lastSeen > hbTimeoutMs)
                retire(e, ExplorerState.DISCONNECTED, "lost connection (no heartbeat for " + hbTimeoutMs + " ms)");
        checkCompletion();
    }

    private int countActive() { int n = 0; for (Explorer e : explorers.values()) if (e.st == ExplorerState.ACTIVE) n++; return n; }
    private static long now() { return System.currentTimeMillis(); }
    private ExplorerView viewOf(Explorer e) { return new ExplorerView(e.id, e.name, e.r, e.c, e.energy, e.score, e.st); }
    private Result ok(String m, Explorer e) { return new Result(true, m, e == null ? null : viewOf(e)); }
    private Result fail(String m, Explorer e) { log("rejected: " + m); return new Result(false, m, e == null ? null : viewOf(e)); }

    /** Usage: java TreasureServer [port] [maxEnergy] [heartbeatTimeoutSeconds] [minExplorers] */
    public static void main(String[] args) throws Exception {
        int port = args.length > 0 ? Integer.parseInt(args[0]) : 1099;
        int energy = args.length > 1 ? Integer.parseInt(args[1]) : 20;
        long hb = (args.length > 2 ? Long.parseLong(args[2]) : 10) * 1000;
        int min = args.length > 3 ? Integer.parseInt(args[3]) : 2;
        registry = LocateRegistry.createRegistry(port);
        registry.rebind("TreasureHunt", new TreasureServer(DEFAULT_LAYOUT, energy, hb, min));
        System.out.println("Treasure hunt server ready on port " + port + " (energy " + energy + ", heartbeat timeout "
                + hb / 1000 + "s, mission starts with " + min + " explorers)");
    }
}
