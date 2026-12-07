import java.rmi.RemoteException;
import java.rmi.registry.LocateRegistry;
import java.rmi.registry.Registry;
import java.rmi.server.UnicastRemoteObject;
import java.util.Arrays;

/**
 * The server is the single authority on game state.
 * Every remote method is synchronized, so concurrent calls are serialised and
 * each call sees (and leaves behind) a consistent board.
 */
public class TicTacToeServer extends UnicastRemoteObject implements TicTacToeService {
    private static final long serialVersionUID = 1L;
    public static boolean VERBOSE = true;
    private static Registry registry; // strong reference: keeps the registry alive

    private final char[][] board = new char[3][3];
    private final String[] names = new String[2];
    private int playerCount = 0;
    private int moves = 0;
    private State state = State.WAITING_FOR_PLAYERS;

    public TicTacToeServer() throws RemoteException {
        super();
        for (char[] row : board) Arrays.fill(row, ' ');
    }

    private void log(String s) { if (VERBOSE) System.out.println("[server] " + s); }

    @Override
    public synchronized int register(String name) {
        if (name == null || name.trim().isEmpty()) return -2;
        if (playerCount >= 2) { log("registration refused for '" + name + "' (game full)"); return -1; }
        int id = playerCount++;
        names[id] = name.trim();
        log(names[id] + " registered as " + (id == 0 ? 'X' : 'O'));
        if (playerCount == 2) { state = State.X_TURN; log("both players present -> X_TURN"); }
        return id;
    }

    @Override
    public synchronized Result makeMove(int playerId, int row, int col) {
        if (playerId < 0 || playerId >= playerCount) return reject("Unknown player id " + playerId);
        if (state == State.WAITING_FOR_PLAYERS) return reject("Game has not started: waiting for the second player");
        if (isOver()) return reject("Game is over (" + state + ")");
        int turn = (state == State.X_TURN) ? 0 : 1;
        if (playerId != turn) return reject("Not your turn");
        if (row < 0 || row > 2 || col < 0 || col > 2)
            return reject("Cell (" + row + "," + col + ") is outside the 3x3 board");
        if (board[row][col] != ' ') return reject("Cell (" + row + "," + col + ") is already occupied");

        char mark = (playerId == 0) ? 'X' : 'O';
        board[row][col] = mark;
        moves++;
        if (hasWon(mark)) state = (playerId == 0) ? State.X_WON : State.O_WON;
        else if (moves == 9) state = State.DRAW;
        else state = (playerId == 0) ? State.O_TURN : State.X_TURN;
        log(names[playerId] + " (" + mark + ") -> (" + row + "," + col + ")  new state: " + state);
        return new Result(true, "Move accepted -> " + state, snapshot());
    }

    @Override
    public synchronized Snapshot getState() { return snapshot(); }

    private boolean isOver() { return state == State.X_WON || state == State.O_WON || state == State.DRAW; }

    private boolean hasWon(char m) {
        for (int i = 0; i < 3; i++) {
            if (board[i][0] == m && board[i][1] == m && board[i][2] == m) return true;
            if (board[0][i] == m && board[1][i] == m && board[2][i] == m) return true;
        }
        return (board[0][0] == m && board[1][1] == m && board[2][2] == m)
            || (board[0][2] == m && board[1][1] == m && board[2][0] == m);
    }

    private Result reject(String why) { log("rejected: " + why); return new Result(false, why, snapshot()); }

    private Snapshot snapshot() {
        char[][] copy = new char[3][];
        for (int i = 0; i < 3; i++) copy[i] = board[i].clone();
        return new Snapshot(state, copy, moves, names.clone());
    }

    public static void main(String[] args) throws Exception {
        int port = args.length > 0 ? Integer.parseInt(args[0]) : 1099;
        registry = LocateRegistry.createRegistry(port);
        registry.rebind("TicTacToe", new TicTacToeServer());
        System.out.println("TicTacToe server ready on port " + port);
    }
}
