import java.rmi.registry.LocateRegistry;
import java.rmi.registry.Registry;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/** Automated tests: normal play, invalid moves, concurrent moves, disconnection, mission completion. */
public class TreasureTest {
    static int pass = 0, fail = 0, counter = 0;
    static Registry reg;
    static final List<TreasureServer> KEEP = new ArrayList<>();
    static final TreasureService.Dir N = TreasureService.Dir.N, S = TreasureService.Dir.S,
                                     E = TreasureService.Dir.E, W = TreasureService.Dir.W;

    static void check(String name, boolean cond) {
        if (cond) pass++; else fail++;
        System.out.println((cond ? "  [PASS] " : "  [FAIL] ") + name);
    }

    static TreasureService fresh(String[] layout, int energy, long hb, int min) throws Exception {
        TreasureServer s = new TreasureServer(layout, energy, hb, min);
        KEEP.add(s);
        String n = "world" + (counter++);
        reg.rebind(n, s);
        return (TreasureService) reg.lookup(n);
    }

    static boolean walk(TreasureService w, int id, TreasureService.Dir... path) throws Exception {
        for (TreasureService.Dir d : path) if (!w.move(id, d).ok) return false;
        return true;
    }

    static TreasureService.ExplorerView find(TreasureService.WorldView v, int id) {
        for (TreasureService.ExplorerView e : v.explorers) if (e.id == id) return e;
        return null;
    }

    public static void main(String[] a) throws Exception {
        TreasureServer.VERBOSE = false;
        reg = LocateRegistry.createRegistry(11097);
        String[] L = TreasureServer.DEFAULT_LAYOUT;

        System.out.println("GROUP 1: normal execution");
        TreasureService w = fresh(L, 20, 0, 2);
        TreasureService.Result ra = w.join("Alice");
        check("first explorer joins (id 1) at spawn (0,0)", ra.ok && ra.me.row == 0 && ra.me.col == 0);
        check("mission is RECRUITING with one explorer", w.view(1).mission == TreasureService.MissionState.RECRUITING);
        check("moves are rejected until the mission starts", !w.move(1, E).ok);
        TreasureService.Result rb = w.join("Bob");
        check("second explorer joins at spawn (5,0)", rb.ok && rb.me.row == 5 && rb.me.col == 0);
        check("mission becomes IN_PROGRESS", w.view(1).mission == TreasureService.MissionState.IN_PROGRESS);
        check("Bob walks S,E,E,E,E,N and reaches treasure (5,4)", walk(w, 2, S, E, E, E, E, N));
        TreasureService.ExplorerView bob = find(w.view(2), 2);
        check("Bob: +10 score, energy 20-6+5 = 19", bob.score == 10 && bob.energy == 19);
        check("treasure disappears from the world (3 left)", w.view(1).treasuresRemaining == 3);
        TreasureService.Result sc = w.scan(1);
        check("Alice's scan reveals cells into the shared map (Bob sees them)", sc.ok && w.view(2).known[0][1] == '.' && w.view(2).known[1][0] == '.');
        check("scan costs 1 energy", find(w.view(1), 1).energy == 19);
        check("Alice shares a message; Bob sees it in the feed", w.share(1, "Obstacle ahead, go south").ok
              && w.view(2).feed.stream().anyMatch(s -> s.contains("Obstacle ahead")));
        check("Alice reaches the trap at (2,3): -5 energy", walk(w, 1, S, S, E, E, E) && find(w.view(1), 1).energy == 19 - 5 - 5);
        check("trap is now known to everybody ('^' on the shared map)", w.view(2).known[2][3] == '^');

        System.out.println("GROUP 2: invalid operations");
        w = fresh(L, 20, 0, 2);
        w.join("Alice"); w.join("Bob");
        check("moving off the grid (north of row 0) rejected", !w.move(1, N).ok);
        check("moving west off the grid rejected", !w.move(1, W).ok);
        check("unknown explorer id rejected", !w.move(42, E).ok);
        check("null direction rejected", !w.move(1, null).ok);
        w.move(1, S);                                    // Alice (1,0)
        TreasureService.Result bump = w.move(1, E);      // (1,1) is an obstacle
        check("walking into an obstacle rejected", !bump.ok);
        check("bump costs no energy but reveals the obstacle to the team", find(w.view(1), 1).energy == 19 && w.view(2).known[1][1] == '#');
        check("empty / oversize message rejected", !w.share(1, " ").ok && !w.share(1, new String(new char[200]).replace('\0', 'x')).ok);
        w.move(2, N);                                    // Bob (4,0)
        walk(w, 1, S, E, S, S);                          // Alice (2,0)->(2,1)->(3,1)->(4,1)
        TreasureService.Result occ = w.move(1, W);       // Bob stands on (4,0)
        check("moving onto another explorer's cell rejected", !occ.ok && occ.message.contains("occupied"));
        check("Alice stayed where she was (4,1)", find(w.view(1), 1).row == 4 && find(w.view(1), 1).col == 1);
        check("explorer who left cannot move", w.leave(2).ok && !w.move(2, S).ok);
        check("leaving twice rejected", !w.leave(2).ok);

        System.out.println("GROUP 3: concurrent requests");
        ExecutorService pool = Executors.newFixedThreadPool(8);
        int wrong = 0;
        for (int round = 0; round < 30; round++) {
            TreasureService g = fresh(L, 20, 0, 2);
            g.join("A"); g.join("B");
            walk(g, 1, S, S, E, S, S);                   // A at (4,1)
            // B stays on spawn (5,0). Both now want the free cell (5,1).
            CountDownLatch go = new CountDownLatch(1);
            Future<TreasureService.Result> fa = pool.submit(() -> { go.await(); return g.move(1, S); });
            Future<TreasureService.Result> fb = pool.submit(() -> { go.await(); return g.move(2, E); });
            go.countDown();
            boolean oa = fa.get().ok, ob = fb.get().ok;
            TreasureService.WorldView v = g.view(1);
            TreasureService.ExplorerView ea = find(v, 1), eb = find(v, 2);
            boolean sameCell = ea.row == eb.row && ea.col == eb.col;
            if (oa == ob || sameCell) wrong++;
        }
        check("30 rounds: two explorers request the same free cell at once -> exactly one succeeds, never both", wrong == 0);

        TreasureService g = fresh(L, 100000, 0, 3);
        for (String n : new String[]{"A", "B", "C"}) g.join(n);
        AtomicBoolean violation = new AtomicBoolean(false), stop = new AtomicBoolean(false);
        CountDownLatch go = new CountDownLatch(1);
        List<Future<?>> fs = new ArrayList<>();
        for (int id = 1; id <= 3; id++) { final int eid = id;
            fs.add(pool.submit(() -> {
                Random rnd = new Random(eid * 7 + System.nanoTime());
                TreasureService.Dir[] ds = TreasureService.Dir.values();
                try { go.await(); for (int i = 0; i < 400; i++) g.move(eid, ds[rnd.nextInt(4)]); } catch (Exception e) { }
            })); }
        Future<?> monitor = pool.submit(() -> {
            try { go.await(); while (!stop.get()) {
                    Set<String> seen = new HashSet<>();
                    for (TreasureService.ExplorerView e : g.view(1).explorers)
                        if (e.state == TreasureService.ExplorerState.ACTIVE && !seen.add(e.row + "," + e.col)) violation.set(true);
            } } catch (Exception e) { violation.set(true); }
        });
        go.countDown();
        for (Future<?> f : fs) f.get();
        stop.set(true); monitor.get();
        check("3 explorers x 400 random moves while a monitor polls: no two active explorers ever share a cell", !violation.get());
        pool.shutdown();

        System.out.println("GROUP 4: explorer disconnection");
        w = fresh(L, 20, 600, 2);
        w.join("Alice"); w.join("Bob");
        long end = System.currentTimeMillis() + 1800;
        while (System.currentTimeMillis() < end) { w.heartbeat(1); Thread.sleep(150); }   // only Alice keeps talking
        TreasureService.WorldView vw = w.view(1);
        check("silent explorer Bob becomes DISCONNECTED", find(vw, 2).state == TreasureService.ExplorerState.DISCONNECTED);
        check("Alice (heartbeating) is still ACTIVE and mission continues", find(vw, 1).state == TreasureService.ExplorerState.ACTIVE
              && vw.mission == TreasureService.MissionState.IN_PROGRESS);
        check("Bob's cell was freed: a new explorer spawns on (5,0)", w.join("Carol").me.row == 5);
        check("disconnected explorer is told by heartbeat (false) and cannot move", !w.heartbeat(2) && !w.move(2, N).ok);
        check("disconnection is announced in the shared feed", vw.feed.stream().anyMatch(s -> s.contains("lost connection")));

        System.out.println("GROUP 5: resource management and mission completion");
        w = fresh(new String[]{"S......T", "........"}, 3, 0, 1);
        w.join("Solo");
        walk(w, 1, E, E);
        check("energy 3 - 2 moves = 1 left", find(w.view(1), 1).energy == 1);
        check("third move exhausts the explorer -> EXHAUSTED", w.move(1, E).ok && find(w.view(1), 1).state == TreasureService.ExplorerState.EXHAUSTED);
        check("exhausted explorer cannot move any more", !w.move(1, E).ok);
        check("no active explorers left -> mission COMPLETED", w.view(1).mission == TreasureService.MissionState.COMPLETED);

        w = fresh(new String[]{"ST.", "..S"}, 20, 0, 2);
        w.join("A"); w.join("B");
        check("A takes the only treasure", w.move(1, E).ok);
        check("all treasures collected -> mission COMPLETED", w.view(1).mission == TreasureService.MissionState.COMPLETED);
        check("moves after completion rejected", !w.move(2, N).ok);
        check("joining after completion rejected", !w.join("Late").ok);
        check("scores are final: A=10, B=0", find(w.view(1), 1).score == 10 && find(w.view(1), 2).score == 0);

        System.out.println("\nRESULT: " + pass + " passed, " + fail + " failed");
        System.exit(fail == 0 ? 0 : 1);
    }
}
