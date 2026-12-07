import java.rmi.registry.LocateRegistry;
import java.rmi.registry.Registry;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

/** Automated tests: normal play, invalid operations, concurrent requests. */
public class TicTacToeTest {
    static int pass = 0, fail = 0, counter = 0;
    static Registry reg;
    static final List<TicTacToeServer> KEEP = new ArrayList<>();

    static void check(String name, boolean cond) {
        if (cond) pass++; else fail++;
        System.out.println((cond ? "  [PASS] " : "  [FAIL] ") + name);
    }

    /** New game, published in the RMI registry and fetched through a real lookup. */
    static TicTacToeService fresh() throws Exception {
        TicTacToeServer s = new TicTacToeServer();
        KEEP.add(s);
        String n = "ttt" + (counter++);
        reg.rebind(n, s);
        return (TicTacToeService) reg.lookup(n);
    }

    static TicTacToeService started() throws Exception {
        TicTacToeService g = fresh();
        g.register("Alice"); g.register("Bob");
        return g;
    }

    public static void main(String[] a) throws Exception {
        TicTacToeServer.VERBOSE = false;
        reg = LocateRegistry.createRegistry(11099);

        System.out.println("GROUP 1: normal execution");
        TicTacToeService g = fresh();
        check("first player registers as X (id 0)", g.register("Alice") == 0);
        check("state is WAITING_FOR_PLAYERS with one player", g.getState().state == TicTacToeService.State.WAITING_FOR_PLAYERS);
        check("second player registers as O (id 1)", g.register("Bob") == 1);
        check("state becomes X_TURN when two players are present", g.getState().state == TicTacToeService.State.X_TURN);
        int[][] seq = {{0,0,0},{1,1,0},{0,0,1},{1,1,1},{0,0,2}};
        boolean all = true;
        for (int[] m : seq) all &= g.makeMove(m[0], m[1], m[2]).ok;
        check("five legal alternating moves accepted", all);
        check("X wins with the top row -> X_WON", g.getState().state == TicTacToeService.State.X_WON);

        g = started();
        int[][] draw = {{0,0,0},{1,0,1},{0,0,2},{1,1,1},{0,1,0},{1,1,2},{0,2,1},{1,2,0},{0,2,2}};
        all = true;
        for (int[] m : draw) all &= g.makeMove(m[0], m[1], m[2]).ok;
        check("full board with no line -> DRAW", all && g.getState().state == TicTacToeService.State.DRAW);

        g = started();
        g.makeMove(0,0,0); g.makeMove(1,0,1); g.makeMove(0,1,1); g.makeMove(1,0,2); g.makeMove(0,2,2);
        check("diagonal win detected -> X_WON", g.getState().state == TicTacToeService.State.X_WON);

        System.out.println("GROUP 2: invalid operations");
        g = fresh();
        g.register("Alice");
        check("move before second player joins is rejected", !g.makeMove(0,1,1).ok);
        check("blank name rejected (-2)", g.register("  ") == -2);
        g.register("Bob");
        check("third player rejected (-1)", g.register("Carl") == -1);
        check("unknown player id rejected", !g.makeMove(7,0,0).ok);
        check("O moving first (out of turn) rejected", !g.makeMove(1,0,0).ok);
        check("row out of range rejected", !g.makeMove(0,3,0).ok);
        check("negative column rejected", !g.makeMove(0,0,-1).ok);
        check("valid first move accepted", g.makeMove(0,1,1).ok);
        check("X moving twice in a row rejected", !g.makeMove(0,0,0).ok);
        check("O on occupied cell rejected", !g.makeMove(1,1,1).ok);
        check("rejected moves leave board unchanged (moveCount == 1)", g.getState().moveCount == 1);
        g = started();
        g.makeMove(0,0,0); g.makeMove(1,1,0); g.makeMove(0,0,1); g.makeMove(1,1,1); g.makeMove(0,0,2);
        check("move after game over rejected", !g.makeMove(1,2,2).ok);

        System.out.println("GROUP 3: concurrent requests");
        g = started();
        ExecutorService pool = Executors.newFixedThreadPool(3);
        CountDownLatch go = new CountDownLatch(1);
        AtomicInteger accepted = new AtomicInteger();
        final TicTacToeService gg = g;
        int[] who = {0, 0, 1};                         // X twice (duplicate submit) + O (out of turn)
        List<Future<?>> fs = new ArrayList<>();
        for (int w : who) fs.add(pool.submit(() -> {
            try { go.await(); if (gg.makeMove(w, 1, 1).ok) accepted.incrementAndGet(); } catch (Exception e) { }
        }));
        go.countDown();
        for (Future<?> f : fs) f.get();
        check("same cell requested simultaneously by 3 calls -> exactly 1 accepted", accepted.get() == 1);
        check("board holds exactly one mark", g.getState().moveCount == 1);

        int bad = 0;
        for (int round = 0; round < 40; round++) {
            TicTacToeService game = started();
            CountDownLatch start = new CountDownLatch(1);
            List<Future<?>> threads = new ArrayList<>();
            for (int p = 0; p < 2; p++) {
                final int pid = p;
                threads.add(pool.submit(() -> {
                    Random rnd = new Random(pid * 31 + System.nanoTime());
                    try { start.await();
                          for (int i = 0; i < 60; i++) game.makeMove(pid, rnd.nextInt(3), rnd.nextInt(3));
                    } catch (Exception e) { }
                }));
            }
            start.countDown();
            for (Future<?> f : threads) f.get();
            TicTacToeService.Snapshot s = game.getState();
            int x = 0, o = 0;
            for (char[] row : s.board) for (char c : row) { if (c == 'X') x++; if (c == 'O') o++; }
            if (!((x == o || x == o + 1) && x + o == s.moveCount && s.moveCount <= 9)) bad++;
        }
        check("40 random concurrent games: board always consistent (|X-O|<=1, count matches)", bad == 0);
        pool.shutdown();

        System.out.println("\nRESULT: " + pass + " passed, " + fail + " failed");
        System.exit(fail == 0 ? 0 : 1);
    }
}
