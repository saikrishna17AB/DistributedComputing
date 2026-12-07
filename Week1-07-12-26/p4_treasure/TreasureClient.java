import java.rmi.registry.LocateRegistry;
import java.util.Scanner;

/**
 * Console explorer. Usage: java TreasureClient [host] [name] [port]
 * Commands: n/s/e/w = move, scan, say <text>, map, quit
 * A background thread sends a heartbeat every second.
 */
public class TreasureClient {
    public static void main(String[] args) throws Exception {
        String host = args.length > 0 ? args[0] : "localhost";
        String name = args.length > 1 ? args[1] : "explorer";
        int port = args.length > 2 ? Integer.parseInt(args[2]) : 1099;

        TreasureService world = (TreasureService) LocateRegistry.getRegistry(host, port).lookup("TreasureHunt");
        TreasureService.Result j = world.join(name);
        System.out.println(j);
        if (!j.ok) return;
        final int id = j.me.id;

        Thread hb = new Thread(() -> {
            try { while (true) { world.heartbeat(id); Thread.sleep(1000); } } catch (Exception e) { }
        });
        hb.setDaemon(true); hb.start();

        Scanner in = new Scanner(System.in);
        System.out.println(world.view(id).render());
        while (true) {
            System.out.print("> ");
            if (!in.hasNextLine()) break;
            String line = in.nextLine().trim();
            String cmd = line.toLowerCase();
            if (cmd.equals("quit")) { System.out.println(world.leave(id)); break; }
            else if (cmd.equals("map")) System.out.println(world.view(id).render());
            else if (cmd.equals("scan")) System.out.println(world.scan(id));
            else if (cmd.startsWith("say ")) System.out.println(world.share(id, line.substring(4)));
            else if (cmd.matches("[nsew]")) System.out.println(world.move(id, TreasureService.Dir.valueOf(cmd.toUpperCase())));
            else { System.out.println("Commands: n s e w | scan | say <text> | map | quit"); continue; }
            TreasureService.WorldView v = world.view(id);
            System.out.println(v.render());
            if (v.mission == TreasureService.MissionState.COMPLETED) { System.out.println("Mission over."); break; }
        }
    }
}
