import java.rmi.RemoteException;
import java.rmi.registry.LocateRegistry;
import java.rmi.registry.Registry;
import java.rmi.server.UnicastRemoteObject;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** A computational node. Runs its own RMI registry so it can live on any machine. */
public class ComputeNodeServer extends UnicastRemoteObject implements ComputeNode {
    private static final long serialVersionUID = 1L;
    private static Registry registry;

    private static class Slice {
        final int from; final int[] digits;
        Slice(int from, int[] digits) { this.from = from; this.digits = digits; }
    }

    private final String name;
    private final Map<Integer, Slice> slices = new ConcurrentHashMap<>();
    private volatile boolean failing = false;
    private volatile long delayMs = 0;

    public ComputeNodeServer(String name) throws RemoteException { super(); this.name = name; }

    @Override public void assign(int gameId, int from, int[] slice) { slices.put(gameId, new Slice(from, slice.clone())); }

    @Override
    public PartialResult evaluate(int gameId, int[] guess) throws RemoteException {
        long d = delayMs;
        if (d > 0) { try { Thread.sleep(d); } catch (InterruptedException e) { Thread.currentThread().interrupt(); } }
        if (failing) throw new RemoteException("Node " + name + ": simulated failure");
        Slice s = slices.get(gameId);
        if (s == null) throw new RemoteException("Node " + name + ": no slice for game " + gameId);
        int exact = 0;
        int[] us = new int[10], ug = new int[10];
        for (int i = 0; i < s.digits.length; i++) {
            int secretDigit = s.digits[i], guessDigit = guess[s.from + i];
            if (secretDigit == guessDigit) exact++;
            else { us[secretDigit]++; ug[guessDigit]++; }
        }
        return new PartialResult(name, s.from, s.from + s.digits.length, exact, us, ug);
    }

    @Override public int[] reveal(int gameId) throws RemoteException {
        Slice s = slices.get(gameId);
        if (s == null) throw new RemoteException("no slice for game " + gameId);
        return s.digits.clone();
    }

    @Override public String nodeName() { return name; }
    @Override public void setFault(boolean fail, long delayMs) { this.failing = fail; this.delayMs = delayMs; }

    /** Create the node and bind it in a registry of its own on the given port. */
    public static ComputeNodeServer publish(int port, String name) throws Exception {
        ComputeNodeServer n = new ComputeNodeServer(name);
        registry = LocateRegistry.createRegistry(port);
        registry.rebind("ComputeNode", n);
        return n;
    }

    /** Usage: java ComputeNodeServer <port> <nodeName> */
    public static void main(String[] args) throws Exception {
        int port = Integer.parseInt(args[0]);
        String name = args.length > 1 ? args[1] : "node-" + port;
        publish(port, name);
        System.out.println("Compute node '" + name + "' ready on port " + port);
    }
}
