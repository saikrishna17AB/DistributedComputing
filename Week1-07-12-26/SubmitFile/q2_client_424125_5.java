import java.rmi.registry.LocateRegistry;
import java.util.Scanner;

/** Console client. Usage: java NimClient [host] [name] [port] */
public class NimClient {
    public static void main(String[] args) throws Exception {
        String host = args.length > 0 ? args[0] : "localhost";
        String name = args.length > 1 ? args[1] : "player";
        int port = args.length > 2 ? Integer.parseInt(args[2]) : 1099;

        NimService game = (NimService) LocateRegistry.getRegistry(host, port).lookup("Nim");
        int id = game.register(name);
        if (id < 0) { System.out.println("Registration failed (code " + id + ")"); return; }
        System.out.println("Registered as " + name + " (id " + id + "). Waiting for the game to start...");

        Scanner in = new Scanner(System.in);
        String lastShown = "";
        while (true) {
            NimService.Snapshot s = game.getState();
            String view = s.render().replaceAll("\\(\\d+(\\.\\d+)?s left\\)", "");
            if (!view.equals(lastShown)) { System.out.println("\n" + s.render()); lastShown = view; }
            if (s.isOver()) { System.out.println(name.equals(s.winner) ? "You win!" : "You lose."); break; }
            if (s.state == NimService.State.IN_PROGRESS && s.currentPlayer == id) {
                System.out.print("Your move (pile count): ");
                if (!in.hasNextLine()) break;
                try {
                    String[] p = in.nextLine().trim().split("\\s+");
                    System.out.println(game.makeMove(id, Integer.parseInt(p[0]), Integer.parseInt(p[1])));
                } catch (NumberFormatException | ArrayIndexOutOfBoundsException e) {
                    System.out.println("Type two numbers, e.g.  1 2");
                }
            } else Thread.sleep(400);
        }
    }
}
