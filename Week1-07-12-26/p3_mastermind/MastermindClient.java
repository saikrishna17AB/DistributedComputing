import java.rmi.registry.LocateRegistry;
import java.util.Scanner;

/** Console client. Usage: java MastermindClient [host] [name] [port] */
public class MastermindClient {
    public static void main(String[] args) throws Exception {
        String host = args.length > 0 ? args[0] : "localhost";
        String name = args.length > 1 ? args[1] : "player";
        int port = args.length > 2 ? Integer.parseInt(args[2]) : 1099;

        MastermindService game = (MastermindService) LocateRegistry.getRegistry(host, port).lookup("Mastermind");
        int id = game.register(name);
        if (id < 0) { System.out.println("Registration failed"); return; }
        System.out.println("Registered as " + name + ". Guess the 4-digit code (digits 0-9).");
        Scanner in = new Scanner(System.in);
        int shown = 0;
        while (true) {
            MastermindService.Status st = game.getStatus();
            for (; shown < st.history.size(); shown++) System.out.println("  " + st.history.get(shown));
            if (st.state == MastermindService.State.SOLVED || st.state == MastermindService.State.FAILED) {
                System.out.println("Game over: " + st.state + (st.winner != null ? ", winner " + st.winner : "")
                        + ", secret was " + st.secret);
                break;
            }
            System.out.print("Your guess: ");
            if (!in.hasNextLine()) break;
            String line = in.nextLine().trim();
            if (!line.matches("\\d{4}")) { System.out.println("Type exactly four digits, e.g. 1234"); continue; }
            int[] g = new int[4];
            for (int i = 0; i < 4; i++) g[i] = line.charAt(i) - '0';
            System.out.println(game.guess(id, g));
        }
    }
}
