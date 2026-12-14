import java.rmi.registry.LocateRegistry;
import java.util.Scanner;

/** Console client. Usage: java TicTacToeClient [host] [name] [port] */
public class TicTacToeClient {
    public static void main(String[] args) throws Exception {
        String host = args.length > 0 ? args[0] : "localhost";
        String name = args.length > 1 ? args[1] : "player";
        int port = args.length > 2 ? Integer.parseInt(args[2]) : 1099;

        TicTacToeService game = (TicTacToeService) LocateRegistry.getRegistry(host, port).lookup("TicTacToe");
        int id = game.register(name);
        if (id < 0) { System.out.println("Registration failed (code " + id + ")"); return; }
        System.out.println("Registered as " + name + ", playing " + (id == 0 ? 'X' : 'O'));

        Scanner in = new Scanner(System.in);
        TicTacToeService.State last = null;
        int lastMoves = -1;
        while (true) {
            TicTacToeService.Snapshot s = game.getState();
            if (s.state != last || s.moveCount != lastMoves) {
                System.out.println("\n" + s.render() + "State: " + s.state);
                last = s.state; lastMoves = s.moveCount;
            }
            if (s.isOver()) {
                boolean iWon = (s.state == TicTacToeService.State.X_WON && id == 0)
                            || (s.state == TicTacToeService.State.O_WON && id == 1);
                System.out.println(s.state == TicTacToeService.State.DRAW ? "It's a draw." : iWon ? "You win!" : "You lose.");
                break;
            }
            boolean myTurn = (s.state == TicTacToeService.State.X_TURN && id == 0)
                          || (s.state == TicTacToeService.State.O_TURN && id == 1);
            if (!myTurn) { Thread.sleep(400); continue; }
            System.out.print("Your move (row col): ");
            if (!in.hasNextLine()) break;
            try {
                String[] p = in.nextLine().trim().split("\\s+");
                System.out.println(game.makeMove(id, Integer.parseInt(p[0]), Integer.parseInt(p[1])));
            } catch (NumberFormatException | ArrayIndexOutOfBoundsException e) {
                System.out.println("Type two numbers, e.g.  1 2");
            }
        }
    }
}
