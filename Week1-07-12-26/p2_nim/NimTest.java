import java.rmi.registry.LocateRegistry;
import java.rmi.registry.Registry;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;

/** Automated tests: normal play, invalid operations, timeouts, concurrent requests. */
public class NimTest {
    static int pass = 0, fail = 0, counter = 0;
    static Registry reg;
    static final List<NimServer> KEEP = new ArrayList<>();

    static void check(String name, boolean cond) {
        if (cond) pass++; else fail++;
        System.out.println((cond ? "  [PASS] " : "  [FAIL] ") + name);
    }

    static NimService fresh(int players, int[] piles, long timeoutMs) throws Exception {
        NimServer s = new NimServer(players, piles, timeoutMs);
        KEEP.add(s);
        String n = "nim" + (counter++);
        reg.rebind(n, s);
        return (NimService) reg.lookup(n);
    }

    static NimService started(int players, int[] piles, long timeoutMs) throws Exception {
        NimService g = fresh(players, piles, timeoutMs);
        for (int i = 0; i < players; i++) g.register("P" + i);
        return g;
    }

    static boolean waitFor(BooleanSupplier c, long maxMs) throws Exception {
        long end = System.currentTimeMillis() + maxMs;
        while (System.currentTimeMillis() < end) { if (c.getAsBoolean()) return true; Thread.sleep(25); }
        return c.getAsBoolean();
    }

    static boolean safe(Callable<Boolean> c) { try { return c.call(); } catch (Exception e) { return false; } }

    public static void main(String[] a) throws Exception {
        NimServer.VERBOSE = false;
        reg = LocateRegistry.createRegistry(11098);
        long BIG = 60_000;

        System.out.println("GROUP 1: normal execution");
        NimService g = fresh(3, new int[]{1, 2}, BIG);
        check("players get ids 0,1,2", g.register("P0") == 0 && g.register("P1") == 1);
        check("state is REGISTERING until the last player joins", g.getState().state == NimService.State.REGISTERING);
        check("third player gets id 2", g.register("P2") == 2);
        check("state becomes IN_PROGRESS, P0 to move", g.getState().state == NimService.State.IN_PROGRESS && g.getState().currentPlayer == 0);
        check("P0 takes 1 from pile 0", g.makeMove(0, 0, 1).ok);
        check("turn passes to P1", g.getState().currentPlayer == 1);
        check("P1 takes 1 from pile 1", g.makeMove(1, 1, 1).ok);
        check("P2 removes the last object", g.makeMove(2, 1, 1).ok);
        NimService.Snapshot s = g.getState();
        check("state FINISHED and P2 is the winner", s.state == NimService.State.FINISHED && "P2".equals(s.winner));

        System.out.println("GROUP 2: invalid operations");
        g = fresh(2, new int[]{3, 4}, BIG);
        g.register("P0");
        check("move before game starts rejected", !g.makeMove(0, 0, 1).ok);
        check("duplicate name rejected (-2)", g.register("P0") == -2);
        g.register("P1");
        check("registration after start rejected (-1)", g.register("Late") == -1);
        check("unknown player rejected", !g.makeMove(9, 0, 1).ok);
        check("out-of-turn move rejected", !g.makeMove(1, 0, 1).ok);
        check("non-existent pile rejected", !g.makeMove(0, 5, 1).ok);
        check("removing 0 objects rejected", !g.makeMove(0, 0, 0).ok);
        check("removing negative objects rejected", !g.makeMove(0, 0, -2).ok);
        check("removing more than the pile holds rejected", !g.makeMove(0, 0, 4).ok);
        check("rejections did not change the piles", Arrays.equals(g.getState().piles, new int[]{3, 4}) && g.getState().currentPlayer == 0);
        check("a valid move is still accepted afterwards", g.makeMove(0, 0, 3).ok);
        g.makeMove(1, 1, 4);   // P1 removes the last object
        check("move after game over rejected", !g.makeMove(0, 0, 1).ok);

        System.out.println("GROUP 3: timeouts (player fails to respond)");
        final NimService t1 = started(3, new int[]{5, 5, 5}, 700);
        check("P0 silent -> eliminated and turn passes to P1",
              waitFor(() -> safe(() -> g0(t1).status[0] == NimService.PlayerStatus.ELIMINATED && g0(t1).currentPlayer == 1), 3000));
        check("eliminated player cannot move", !t1.makeMove(0, 0, 1).ok);
        check("P1 (now active) can move", t1.makeMove(1, 0, 1).ok);
        check("turn passes to P2 (P0 is skipped later)", t1.getState().currentPlayer == 2);
        check("P2 silent too -> only P1 remains -> P1 wins by default",
              waitFor(() -> safe(() -> g0(t1).state == NimService.State.FINISHED && "P1".equals(g0(t1).winner)), 3000));

        g = started(2, new int[]{9, 9}, 1000);
        Thread.sleep(600); boolean m1 = g.makeMove(0, 0, 1).ok;
        Thread.sleep(600); boolean m2 = g.makeMove(1, 0, 1).ok;
        check("timer restarts every turn (two slow-but-valid moves, nobody eliminated)",
              m1 && m2 && g.getState().status[0] == NimService.PlayerStatus.ACTIVE && g.getState().status[1] == NimService.PlayerStatus.ACTIVE);

        g = started(2, new int[]{9, 9}, 400);
        Thread.sleep(650);
        check("late move after the deadline is rejected / player eliminated",
              !g.makeMove(0, 0, 1).ok && g.getState().status[0] == NimService.PlayerStatus.ELIMINATED);

        System.out.println("GROUP 4: concurrent requests");
        ExecutorService pool = Executors.newFixedThreadPool(8);
        g = started(3, new int[]{10, 10, 10}, BIG);
        CountDownLatch go = new CountDownLatch(1);
        AtomicInteger accepted = new AtomicInteger();
        final NimService gg = g;
        List<Future<?>> fs = new ArrayList<>();
        int[] senders = {0, 0, 0, 2};                  // P0 submits 3 times at once (duplicate), P2 is out of turn
        for (int p : senders) { final int pid = p;
            fs.add(pool.submit(() -> { try { go.await(); if (gg.makeMove(pid, 0, 1).ok) accepted.incrementAndGet(); } catch (Exception e) { } })); }
        go.countDown();
        for (Future<?> f : fs) f.get();
        check("3 duplicate moves from P0 + 1 out-of-turn move at the same instant -> exactly 1 accepted", accepted.get() == 1);
        check("exactly one object removed", Arrays.stream(g.getState().piles).sum() == 29);

        int bad = 0;
        for (int round = 0; round < 25; round++) {
            NimService game = started(3, new int[]{20, 20, 20}, BIG);
            AtomicInteger removed = new AtomicInteger();
            CountDownLatch start = new CountDownLatch(1);
            List<Future<?>> th = new ArrayList<>();
            for (int p = 0; p < 3; p++) { final int pid = p;
                th.add(pool.submit(() -> {
                    Random rnd = new Random(pid * 17 + System.nanoTime());
                    try { start.await();
                        for (int i = 0; i < 4000 && !game.getState().isOver(); i++) {
                            int pile = rnd.nextInt(3), cnt = 1 + rnd.nextInt(3);
                            if (game.makeMove(pid, pile, cnt).ok) removed.addAndGet(cnt);
                        }
                    } catch (Exception e) { }
                })); }
            start.countDown();
            for (Future<?> f : th) f.get();
            NimService.Snapshot sn = game.getState();
            int left = Arrays.stream(sn.piles).sum();
            boolean okPiles = Arrays.stream(sn.piles).allMatch(x -> x >= 0);
            if (!(60 - left == removed.get() && okPiles && (left > 0 || (sn.state == NimService.State.FINISHED && sn.winner != null)))) bad++;
        }
        check("25 random concurrent games: removed objects == accepted moves, no negative pile, winner set when empty", bad == 0);
        pool.shutdown();

        System.out.println("\nRESULT: " + pass + " passed, " + fail + " failed");
        System.exit(fail == 0 ? 0 : 1);
    }

    static NimService.Snapshot g0(NimService g) throws Exception { return g.getState(); }
}
