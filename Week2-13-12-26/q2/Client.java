
import java.rmi.RemoteException;
import java.rmi.registry.LocateRegistry;
import java.rmi.registry.Registry;
import java.rmi.server.UnicastRemoteObject;

import java.io.File;
import java.io.FileWriter;
import java.io.IOException;

import java.util.Scanner;

// =====================================================
// AUCTION CLIENT
// Each client is an independent bidder process.
// =====================================================

public class Client extends UnicastRemoteObject
    implements Service.Listener {

    private static final long serialVersionUID = 1L;

    private final String bidderId;

    private final Service.LogicalClock clock;

    private Service service;

    // =================================================
    // CONSTRUCTOR
    // =================================================

    public Client(String bidderId) throws RemoteException {

        super();

        this.bidderId = bidderId;

        clock = new Service.LogicalClock(bidderId);

        log("Client process initialized.", clock.tick());
    }

    // =================================================
    // EVENT LOGGER
    // =================================================

    private synchronized void log(
        String description,
        Service.Stamp timestamp
    ) {

        String entry =
            timestamp.processId
            + " | "
            + description
            + " | "
            + timestamp;

        System.out.println(entry);

        try {

            File directory = new File("logs");

            if (!directory.exists()) {
                directory.mkdirs();
            }

            FileWriter writer =
                new FileWriter("logs/" + bidderId + ".log", true);

            writer.write(entry + System.lineSeparator());

            writer.close();

        } catch (IOException e) {

            System.out.println("Could not write client log: "
                + e.getMessage());
        }
    }

    // =================================================
    // REGISTER WITH SERVER
    // =================================================

    private void register() throws RemoteException {

        // Internal event: prepare registration.
        Service.Stamp internal = clock.tick();

        log("INTERNAL EVENT: Prepare registration request",
            internal);

        // Sending event.
        Service.Stamp sendStamp = clock.tick();

        log("SEND registration request to server",
            sendStamp);

        Service.Reply reply = service.register(
            bidderId,
            this,
            sendStamp
        );

        // Receiving server reply.
        Service.Stamp receiveStamp =
            clock.receive(reply.timestamp);

        log("RECEIVE registration reply from server",
            receiveStamp);

        System.out.println("\nServer: " + reply.message);

        if (!reply.success) {

            throw new RemoteException(
                "Registration failed: " + reply.message
            );
        }
    }

    // =================================================
    // PLACE BID
    // =================================================

    private void placeBid(double amount) {

        try {

            // Internal event: prepare bid.
            Service.Stamp internal = clock.tick();

            log("INTERNAL EVENT: Prepare bid of "
                + amount, internal);

            // Sending event.
            Service.Stamp sendStamp = clock.tick();

            log("SEND bid request to server. Amount = "
                + amount, sendStamp);

            Service.Reply reply = service.placeBid(
                bidderId,
                amount,
                sendStamp
            );

            // Receiving reply.
            Service.Stamp receiveStamp =
                clock.receive(reply.timestamp);

            log("RECEIVE bid reply from server",
                receiveStamp);

            System.out.println("\nServer response: "
                + reply.message);

        } catch (RemoteException e) {

            Service.Stamp errorStamp = clock.tick();

            log("ERROR while submitting bid: "
                + e.getMessage(), errorStamp);
        }
    }

    // =================================================
    // REQUEST AUCTION STATUS
    // =================================================

    private void getStatus() {

        try {

            Service.Stamp internal = clock.tick();

            log("INTERNAL EVENT: Prepare status request",
                internal);

            Service.Stamp sendStamp = clock.tick();

            log("SEND status request to server",
                sendStamp);

            Service.Reply reply = service.getStatus(
                bidderId,
                sendStamp
            );

            Service.Stamp receiveStamp =
                clock.receive(reply.timestamp);

            log("RECEIVE status reply from server",
                receiveStamp);

            System.out.println("\n========== SERVER STATUS ==========");
            System.out.println(reply.message);
            System.out.println("===================================\n");

        } catch (RemoteException e) {

            Service.Stamp errorStamp = clock.tick();

            log("ERROR requesting status: "
                + e.getMessage(), errorStamp);
        }
    }

    // =================================================
    // REQUEST AUCTION CLOSURE
    // =================================================

    private void closeAuction() {

        try {

            Service.Stamp internal = clock.tick();

            log("INTERNAL EVENT: Prepare auction close request",
                internal);

            Service.Stamp sendStamp = clock.tick();

            log("SEND auction close request to server",
                sendStamp);

            Service.Reply reply = service.closeAuction(
                bidderId,
                sendStamp
            );

            Service.Stamp receiveStamp =
                clock.receive(reply.timestamp);

            log("RECEIVE auction close reply from server",
                receiveStamp);

            System.out.println("\nServer response: "
                + reply.message);

        } catch (RemoteException e) {

            Service.Stamp errorStamp = clock.tick();

            log("ERROR requesting auction closure: "
                + e.getMessage(), errorStamp);
        }
    }

    // =================================================
    // CALLBACK: RECEIVE BID UPDATE
    // =================================================

    @Override
    public void onBidUpdate(
        Service.BidUpdate update
    ) throws RemoteException {

        // Update this client's logical clock.
        Service.Stamp receiveStamp =
            clock.receive(update.timestamp);

        log("RECEIVE bid update from server. Bidder="
            + update.bidderId
            + ", Amount=" + update.amount
            + ", Accepted=" + update.accepted,
            receiveStamp);

        System.out.println("\n");
        System.out.println("========== LIVE AUCTION UPDATE ==========");

        System.out.println("Bidder: " + update.bidderId);
        System.out.println("Bid amount: " + update.amount);

        System.out.println("Bid result: "
            + (update.accepted ? "ACCEPTED" : "REJECTED"));

        System.out.println("Message: " + update.message);

        System.out.println("Current highest bidder: "
            + update.highestBidder);

        System.out.println("Current highest amount: "
            + update.highestAmount);

        System.out.println("Server timestamp: "
            + update.timestamp);

        System.out.println("=========================================\n");
    }

    // =================================================
    // CALLBACK: RECEIVE AUCTION RESULT
    // =================================================

    @Override
    public void onAuctionClosed(
        Service.AuctionResult result
    ) throws RemoteException {

        Service.Stamp receiveStamp =
            clock.receive(result.timestamp);

        log("RECEIVE final auction result from server",
            receiveStamp);

        System.out.println("\n");
        System.out.println("========== FINAL AUCTION RESULT ==========");

        System.out.println(result.message);

        System.out.println("Winner: " + result.winner);

        System.out.println("Winning amount: "
            + result.winningAmount);

        System.out.println("Server timestamp: "
            + result.timestamp);

        System.out.println("==========================================\n");
    }

    // =================================================
    // CLIENT COMMAND LOOP
    // =================================================

    private void commandLoop() {

        Scanner scanner = new Scanner(System.in);

        System.out.println("\n====================================");
        System.out.println("       AUCTION BIDDER CLIENT");
        System.out.println("====================================");
        System.out.println("Bidder ID: " + bidderId);

        System.out.println("\nCommands:");
        System.out.println("bid <amount> - Place a bid");
        System.out.println("status       - View current highest bid");
        System.out.println("close        - Request auction closure");
        System.out.println("exit         - Disconnect client");
        System.out.println("====================================");

        while (true) {

            System.out.print("\n" + bidderId + " Command: ");

            String command = scanner.nextLine().trim();

            if (command.equalsIgnoreCase("exit")) {

                Service.Stamp timestamp = clock.tick();

                log("INTERNAL EVENT: Client exiting",
                    timestamp);

                System.out.println("Disconnecting " + bidderId);

                try {

                    UnicastRemoteObject.unexportObject(
                        this,
                        true
                    );

                } catch (Exception ignored) {
                }

                System.exit(0);
            }

            else if (command.equalsIgnoreCase("status")) {

                getStatus();
            }

            else if (command.equalsIgnoreCase("close")) {

                closeAuction();
            }

            else if (command.toLowerCase().startsWith("bid ")) {

                String[] parts = command.split("\\s+");

                if (parts.length != 2) {

                    System.out.println(
                        "Usage: bid <amount>"
                    );

                    continue;
                }

                try {

                    double amount = Double.parseDouble(parts[1]);

                    placeBid(amount);

                } catch (NumberFormatException e) {

                    System.out.println(
                        "Invalid amount. Enter a numeric value."
                    );
                }
            }

            else {

                System.out.println("Invalid command.");
            }
        }
    }

    // =================================================
    // MAIN METHOD
    // =================================================

    public static void main(String[] args) {

        if (args.length != 1) {

            System.out.println(
                "Usage: java Client <BidderID>"
            );

            System.out.println(
                "Example: java Client P1"
            );

            return;
        }

        Client client = null;

        try {

            String bidderId = args[0].trim();

            client = new Client(bidderId);

            // Connect to RMI registry.
            Registry registry =
                LocateRegistry.getRegistry(
                    "127.0.0.1",
                    1099
                );

            // Look up auction service.
            client.service = (Service) registry.lookup(
                "AuctionService"
            );

            System.out.println(
                "Connected to auction server."
            );

            // Register bidder.
            client.register();

            // Start command loop.
            client.commandLoop();

        } catch (Exception e) {

            System.out.println(
                "Client error: " + e.getMessage()
            );

            if (client != null) {

                try {

                    UnicastRemoteObject.unexportObject(
                        client,
                        true
                    );

                } catch (Exception ignored) {
                }
            }
        }
    }
}
