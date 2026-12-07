import java.rmi.registry.LocateRegistry;
import java.rmi.registry.Registry;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

/** Automated tests: normal play, invalid input, node failures, concurrent guesses. */
public class MastermindTest {
    static int pass = 0, fail = 0;
    static void check(String name, boolean cond) {
        if (cond) pass++; else fail++;
        System.out.println((cond ? "  [PASS] " : "  [FAIL] ") + name);
    }

    /** Independent reference implementation of the Mastermind scoring rule. */
    static int[] oracle(int[] s, int[] g) {
        boolean[] su = new boolean[4], gu = new boolean[4];
        int exact = 0, mis = 0;
        for (int i = 0; i < 4; i++) if (s[i] == g[i]) { exact++; su[i] = gu[i] = true; }
        for (int i = 0; i < 4; i++) if (!gu[i])
            for (int j = 0; j < 4; j++) if (!su[j] && s[j] == g[i]) { su[j] = true; mis++; break; }
        return new int[]{exact, mis};
    }

    static int[] d(int... x) { return x; }

    public static void main(String[] a) throws Exception {
        AggregationServer.VERBOSE = false;
        List<ComputeNodeServer> impls = new ArrayList<>();
        List<ComputeNode> all = new ArrayList<>();
        List<String> names = new ArrayList<>();
        for (int i = 0; i < 4; i++) {                       // 4 nodes, each with its own registry (real lookups)
            impls.add(ComputeNodeServer.publish(11211 + i, "n" + i));
            all.add((ComputeNode) LocateRegistry.getRegistry("localhost", 11211 + i).lookup("ComputeNode"));
            names.add("n" + i);
        }
        Registry reg = LocateRegistry.createRegistry(11210);
        AggregationServer agg = new AggregationServer(1000, 400);
        reg.rebind("Mastermind", agg);
        MastermindService svc = (MastermindService) reg.lookup("Mastermind");

        System.out.println("GROUP 1: normal execution");
        check("state is WAITING_FOR_NODES before the game is started", svc.getStatus().state == MastermindService.State.WAITING_FOR_NODES);
        int alice = svc.register("Alice"), bob = svc.register("Bob");
        check("guess before nodes are ready is rejected", !svc.guess(alice, d(1,2,3,4)).accepted);
        check("startGame with 2 compute nodes -> ACTIVE", agg.startGame(all.subList(0, 2), names.subList(0, 2), d(1,2,3,4))
                && svc.getStatus().state == MastermindService.State.ACTIVE);
        MastermindService.Feedback f = svc.guess(alice, d(1,1,1,1));
        check("1111 vs 1234 -> exact 1, misplaced 0", f.accepted && f.exact == 1 && f.misplaced == 0);
        f = svc.guess(bob, d(4,3,2,1));
        check("4321 vs 1234 -> exact 0, misplaced 4", f.exact == 0 && f.misplaced == 4);
        f = svc.guess(alice, d(1,2,4,3));
        check("1243 vs 1234 -> exact 2, misplaced 2", f.exact == 2 && f.misplaced == 2);
        agg.startGame(all.subList(0, 2), names.subList(0, 2), d(1,1,2,2));
        f = svc.guess(alice, d(1,2,1,2));
        check("duplicates: 1212 vs 1122 -> exact 2, misplaced 2", f.exact == 2 && f.misplaced == 2);
        f = svc.guess(alice, d(1,1,1,1));
        check("duplicates: 1111 vs 1122 -> exact 2, misplaced 0 (no double counting)", f.exact == 2 && f.misplaced == 0);
        f = svc.guess(bob, d(1,1,2,2));
        check("correct code -> SOLVED, Bob is the winner", f.accepted && f.exact == 4 && f.state == MastermindService.State.SOLVED
                && "Bob".equals(svc.getStatus().winner));
        check("secret is revealed after the game: 1122", "1122".equals(svc.getStatus().secret));

        int mism = 0, total = 0;
        Random rnd = new Random(42);
        for (int nodesUsed = 1; nodesUsed <= 4; nodesUsed++) {
            for (int t = 0; t < 100; t++) {
                int[] s = new int[4], g = new int[4];
                for (int i = 0; i < 4; i++) { s[i] = rnd.nextInt(4); g[i] = rnd.nextInt(4); }  // small alphabet -> many duplicates
                agg.startGame(all.subList(0, nodesUsed), names.subList(0, nodesUsed), s);
                MastermindService.Feedback r = svc.guess(alice, g);
                int[] o = oracle(s, g);
                total++;
                if (r.exact != o[0] || r.misplaced != o[1]) mism++;
            }
        }
        check("400 random secret/guess pairs on 1..4 nodes match the reference scorer (" + total + " compared)", mism == 0);

        System.out.println("GROUP 2: invalid operations");
        agg.startGame(all.subList(0, 2), names.subList(0, 2), d(5,6,7,8));
        check("guess with 3 digits rejected", !svc.guess(alice, d(1,2,3)).accepted);
        check("guess with 5 digits rejected", !svc.guess(alice, d(1,2,3,4,5)).accepted);
        check("digit 10 rejected", !svc.guess(alice, d(1,2,3,10)).accepted);
        check("negative digit rejected", !svc.guess(alice, d(1,-2,3,4)).accepted);
        check("null guess rejected", !svc.guess(alice, null).accepted);
        check("unknown player rejected", !svc.guess(99, d(1,2,3,4)).accepted);
        check("blank player name rejected", svc.register(" ") == -2);
        check("invalid guesses did not consume attempts", svc.getStatus().attemptsUsed == 0);
        svc.guess(alice, d(5,6,7,8));
        check("guess after SOLVED rejected", !svc.guess(bob, d(0,0,0,0)).accepted);

        AggregationServer agg3 = new AggregationServer(3, 400);
        reg.rebind("Mastermind3", agg3);
        MastermindService svc3 = (MastermindService) reg.lookup("Mastermind3");
        int p3 = svc3.register("Carol");
        agg3.startGame(all.subList(0, 2), names.subList(0, 2), d(9,9,9,9));
        svc3.guess(p3, d(0,0,0,0)); svc3.guess(p3, d(1,1,1,1));
        MastermindService.Feedback last = svc3.guess(p3, d(2,2,2,2));
        check("3rd wrong guess with maxAttempts=3 -> FAILED", last.state == MastermindService.State.FAILED);
        check("guess after FAILED rejected; secret revealed (9999)", !svc3.guess(p3, d(9,9,9,9)).accepted
                && "9999".equals(svc3.getStatus().secret));

        System.out.println("GROUP 3: incomplete responses from compute nodes");
        agg.startGame(all.subList(0, 3), names.subList(0, 3), d(1,2,3,4));
        impls.get(1).setFault(true, 0);
        f = svc.guess(alice, d(1,2,3,4));
        check("failing node n1 -> feedback incomplete, attempt not counted, n1 reported missing",
              !f.accepted && !f.complete && f.missingNodes.contains("n1") && svc.getStatus().attemptsUsed == 0
              && svc.getStatus().state == MastermindService.State.ACTIVE);
        impls.get(1).setFault(false, 1500);
        long t0 = System.currentTimeMillis();
        f = svc.guess(alice, d(1,2,3,4));
        long took = System.currentTimeMillis() - t0;
        check("slow node (1500 ms > 400 ms timeout) -> incomplete after a bounded wait (" + took + " ms)",
              !f.accepted && !f.complete && took < 1500);
        impls.get(1).setFault(false, 0);
        f = svc.guess(alice, d(4,3,2,1));
        check("node recovered -> guess evaluated and counted as attempt #1", f.accepted && f.complete && f.attemptNo == 1);

        System.out.println("GROUP 4: concurrent requests");
        for (ComputeNodeServer n : impls) n.setFault(false, 100);          // widen the race window
        agg.startGame(all.subList(0, 3), names.subList(0, 3), d(0,1,2,3));
        ExecutorService pool = Executors.newFixedThreadPool(16);
        CountDownLatch go = new CountDownLatch(1);
        List<Future<MastermindService.Feedback>> fs = new ArrayList<>();
        for (int i = 0; i < 12; i++) {
            final int pid = (i % 2 == 0) ? alice : bob;
            final int[] g = d(4 + i % 6, 4 + (i + 1) % 6, 4 + (i + 2) % 6, 4 + (i + 3) % 6);   // never equals the secret
            fs.add(pool.submit(() -> { go.await(); return svc.guess(pid, g); }));
        }
        go.countDown();
        Set<Integer> nos = new TreeSet<>();
        int acc = 0;
        for (Future<MastermindService.Feedback> fu : fs) { MastermindService.Feedback r = fu.get(); if (r.accepted) { acc++; nos.add(r.attemptNo); } }
        MastermindService.Status st = svc.getStatus();
        check("12 simultaneous guesses: all accepted, attempt numbers unique 1..12, history has 12 entries",
              acc == 12 && nos.size() == 12 && st.attemptsUsed == 12 && st.history.size() == 12 && nos.iterator().next() == 1);

        agg.startGame(all.subList(0, 3), names.subList(0, 3), d(0,1,2,3));
        CountDownLatch go2 = new CountDownLatch(1);
        List<Future<MastermindService.Feedback>> w = new ArrayList<>();
        for (int i = 0; i < 5; i++) { final int pid = (i % 2 == 0) ? alice : bob;
            w.add(pool.submit(() -> { go2.await(); return svc.guess(pid, d(0,1,2,3)); })); }
        go2.countDown();
        int winners = 0;
        for (Future<MastermindService.Feedback> fu : w) if (fu.get().accepted) winners++;
        check("5 players submit the correct code simultaneously -> exactly 1 accepted, game SOLVED once",
              winners == 1 && svc.getStatus().state == MastermindService.State.SOLVED && svc.getStatus().attemptsUsed == 1);
        pool.shutdown();

        System.out.println("\nRESULT: " + pass + " passed, " + fail + " failed");
        System.exit(fail == 0 ? 0 : 1);
    }
}
