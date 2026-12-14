
import java.rmi.RemoteException;
import java.rmi.registry.LocateRegistry;
import java.rmi.registry.Registry;
import java.rmi.server.UnicastRemoteObject;

import java.io.File;
import java.io.FileWriter;
import java.io.IOException;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Scanner;

// =====================================================
// AUCTION SERVER
// Process ID: S
// =====================================================

public class Server extends UnicastRemoteObject implements Service {

    private static final long serialVersionUID = 1L;

    private static final double STARTING_PRICE = 100.0;

    private final Service.LogicalClock clock;

    // Stores bidder IDs and their callback objects.
    private final Map<String, Service.Listener> bidders;

    // Complete auction history.
    private final List<String> auctionHistory;

    private double highestAmount;
    private String highestBidder;

    private boolean auctionActive;
    private boolean auctionClosed;

    // =================================================
    // CONSTRUCTOR
    // =================================================

    public Server() throws RemoteException {

        super();

        clock = new Service.LogicalClock("S");

        bidders = new LinkedHashMap<String, Service.Listener>();

        auctionHistory = new ArrayList<String>();

        highestAmount = STARTING_PRICE;
        highestBidder = "None";

        auctionActive = false;
        auctionClosed = false;

        log("Server initialized. Starting price = "
            + STARTING_PRICE, clock.tick());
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
                new FileWriter("logs/S.log", true);

            writer.write(entry + System.lineSeparator());

            writer.close();

        } catch (IOException e) {

            System.out.println("Could not write server log: "
                + e.getMessage());
        }
    }

    // =================================================
    // SEND REPLY
    // =================================================

    private Service.Reply createReply(
        boolean success,
        String message
    ) {

        Service.Stamp timestamp = clock.tick();

        log("SEND REPLY: " + message, timestamp);

        return new Service.Reply(
            success,
            message,
            timestamp
        );
    }

    // =================================================
    // REGISTER BIDDER
    // =================================================

    @Override
    public synchronized Service.Reply register(
        String bidderId,
        Service.Listener listener,
        Service.Stamp timestamp
    ) throws RemoteException {

        // Receive registration request.
        Service.Stamp received = clock.receive(timestamp);

        log("RECEIVE registration request from "
            + bidderId, received);

        // Internal event: validate registration.
        Service.Stamp validation = clock.tick();

        log("VALIDATE registration for "
            + bidderId, validation);

        if (bidderId == null || bidderId.trim().isEmpty()) {

            return createReply(
                false,
                "Invalid bidder ID."
            );
        }

        if (listener == null) {

            return createReply(
                false,
                "Invalid client callback."
            );
        }

        if (bidderId.equals("S")) {

            return createReply(
                false,
                "Reserved process ID."
            );
        }

        if (bidders.containsKey(bidderId)) {

            return createReply(
                false,
                "Bidder ID already registered."
            );
        }

        if (auctionClosed) {

            return createReply(
                false,
                "Auction has already closed."
            );
        }

        bidders.put(bidderId, listener);

        Service.Stamp registered = clock.tick();

        log("REGISTER bidder " + bidderId, registered);

        return createReply(
            true,
            "Registration successful. Starting price = "
                + STARTING_PRICE
        );
    }

    // =================================================
    // PLACE BID
    // =================================================

    @Override
    public synchronized Service.Reply placeBid(
        String bidderId,
        double amount,
        Service.Stamp timestamp
    ) throws RemoteException {

        // -------------------------------------------------
        // EVENT 1: RECEIVE BID
        // -------------------------------------------------

        Service.Stamp received = clock.receive(timestamp);

        log("RECEIVE bid request: bidder="
            + bidderId + ", amount=" + amount, received);

        // -------------------------------------------------
        // EVENT 2: VALIDATE BID
        // -------------------------------------------------

        Service.Stamp validation = clock.tick();

        log("VALIDATE bid from " + bidderId
            + ", amount=" + amount, validation);

        boolean accepted = false;
        String message;

        if (!bidders.containsKey(bidderId)) {

            message = "Bid rejected: bidder is not registered.";

        } else if (!auctionActive || auctionClosed) {

            message = "Bid rejected: auction is not active.";

        } else if (
            Double.isNaN(amount)
            || Double.isInfinite(amount)
            || amount < STARTING_PRICE
        ) {

            message = "Bid rejected: amount must be at least "
                + STARTING_PRICE + ".";

        } else if (highestBidder.equals("None")) {

            // First valid bid.
            accepted = true;
            message = "Bid accepted.";

        } else if (amount > highestAmount) {

            accepted = true;
            message = "Bid accepted. New highest bid.";

        } else if (
            Double.compare(amount, highestAmount) == 0
            && bidderId.compareTo(highestBidder) < 0
        ) {

            // Equal amount: alphabetical bidder ID wins.
            accepted = true;

            message = "Bid accepted. Equal bid tie-break: "
                + bidderId + " comes before " + highestBidder + ".";

        } else if (Double.compare(amount, highestAmount) == 0) {

            message = "Bid rejected: equal amount, but "
                + highestBidder + " wins the alphabetical tie-break.";

        } else {

            message = "Bid rejected: bid must be higher than "
                + highestAmount + ".";
        }

        // -------------------------------------------------
        // EVENT 3: UPDATE HIGHEST BID
        // -------------------------------------------------

        if (accepted) {

            highestAmount = amount;
            highestBidder = bidderId;

            Service.Stamp update = clock.tick();

            log("UPDATE HIGHEST BID: bidder="
                + highestBidder
                + ", amount=" + highestAmount, update);
        }

        // Store accepted and rejected bids in auction history.
        String historyEntry =
            "Bidder=" + bidderId
            + ", Amount=" + amount
            + ", Result=" + (accepted ? "ACCEPTED" : "REJECTED")
            + ", HighestBidder=" + highestBidder
            + ", HighestAmount=" + highestAmount
            + ", Receive=" + received
            + ", Validation=" + validation;

        auctionHistory.add(historyEntry);

        Service.Stamp historyStamp = clock.tick();

        log("RECORD AUCTION HISTORY: " + historyEntry,
            historyStamp);

        // -------------------------------------------------
        // EVENT 4: BROADCAST BID UPDATE
        // -------------------------------------------------

        broadcastBidUpdate(
            bidderId,
            amount,
            accepted,
            message
        );

        return createReply(
            accepted,
            message
            + " Current highest bid: "
            + highestAmount
            + " by "
            + highestBidder
        );
    }

    // =================================================
    // BROADCAST BID UPDATE TO ALL CLIENTS
    // =================================================

    private void broadcastBidUpdate(
        String bidderId,
        double amount,
        boolean accepted,
        String message
    ) {

        for (
            Map.Entry<String, Service.Listener> entry
            : bidders.entrySet()
        ) {

            String receiverId = entry.getKey();

            Service.Listener listener = entry.getValue();

            // Every individual message gets a send timestamp.
            Service.Stamp sendStamp = clock.tick();

            log("SEND bid update to " + receiverId
                + " for bid by " + bidderId, sendStamp);

            Service.BidUpdate update =
                new Service.BidUpdate(
                    bidderId,
                    amount,
                    accepted,
                    highestBidder,
                    highestAmount,
                    message,
                    sendStamp
                );

            try {

                listener.onBidUpdate(update);

            } catch (RemoteException e) {

                Service.Stamp errorStamp = clock.tick();

                log("CALLBACK FAILED for " + receiverId
                    + ": " + e.getMessage(), errorStamp);
            }
        }
    }

    // =================================================
    // GET AUCTION STATUS
    // =================================================

    @Override
    public synchronized Service.Reply getStatus(
        String bidderId,
        Service.Stamp timestamp
    ) throws RemoteException {

        Service.Stamp received = clock.receive(timestamp);

        log("RECEIVE status request from "
            + bidderId, received);

        Service.Stamp internal = clock.tick();

        log("PROCESS status request", internal);

        if (!bidders.containsKey(bidderId)) {

            return createReply(
                false,
                "You are not registered."
            );
        }

        String status =
            "Highest bidder: " + highestBidder
            + ", Highest amount: " + highestAmount
            + ", Auction active: " + auctionActive;

        return createReply(true, status);
    }

    // =================================================
    // REMOTE AUCTION CLOSING
    // =================================================

    @Override
    public synchronized Service.Reply closeAuction(
        String bidderId,
        Service.Stamp timestamp
    ) throws RemoteException {

        Service.Stamp received = clock.receive(timestamp);

        log("RECEIVE close request from "
            + bidderId, received);

        Service.Stamp validation = clock.tick();

        log("VALIDATE close request from "
            + bidderId, validation);

        if (!bidders.containsKey(bidderId)) {

            return createReply(
                false,
                "Only a registered bidder can close the auction."
            );
        }

        if (auctionClosed) {

            return createReply(
                false,
                "Auction is already closed."
            );
        }

        closeAuctionInternal();

        return createReply(
            true,
            "Auction closed successfully."
        );
    }

    // =================================================
    // START AUCTION
    // =================================================

    public synchronized void startAuction() {

        if (auctionClosed) {

            System.out.println("Auction has already closed.");
            return;
        }

        if (auctionActive) {

            System.out.println("Auction is already active.");
            return;
        }

        auctionActive = true;

        Service.Stamp timestamp = clock.tick();

        log("INTERNAL EVENT: AUCTION STARTED. Starting price = "
            + STARTING_PRICE, timestamp);

        System.out.println("\nAuction is now ACTIVE.");
    }

    // =================================================
    // CLOSE AUCTION
    // =================================================

    public synchronized void closeFromConsole() {

        closeAuctionInternal();
    }

    private void closeAuctionInternal() {

        if (auctionClosed) {

            System.out.println("Auction is already closed.");
            return;
        }

        auctionActive = false;
        auctionClosed = true;

        Service.Stamp closeStamp = clock.tick();

        log("INTERNAL EVENT: AUCTION CLOSED", closeStamp);

        String message;

        if (highestBidder.equals("None")) {

            message = "Auction closed. No valid bids received.";

        } else {

            message = "Auction closed. Winner: "
                + highestBidder
                + ", winning amount: "
                + highestAmount;
        }

        System.out.println("\n========== AUCTION RESULT ==========");
        System.out.println(message);
        System.out.println("====================================\n");

        // Notify all connected bidders.
        for (
            Map.Entry<String, Service.Listener> entry
            : bidders.entrySet()
        ) {

            String receiverId = entry.getKey();

            Service.Listener listener = entry.getValue();

            Service.Stamp sendStamp = clock.tick();

            log("SEND auction result to "
                + receiverId, sendStamp);

            Service.AuctionResult result =
                new Service.AuctionResult(
                    highestBidder,
                    highestAmount,
                    message,
                    sendStamp
                );

            try {

                listener.onAuctionClosed(result);

            } catch (RemoteException e) {

                Service.Stamp errorStamp = clock.tick();

                log("FAILED to notify " + receiverId,
                    errorStamp);
            }
        }
    }

    // =================================================
    // DISPLAY CURRENT STATUS
    // =================================================

    public synchronized void displayStatus() {

        Service.Stamp timestamp = clock.tick();

        log("INTERNAL EVENT: DISPLAY AUCTION STATUS",
            timestamp);

        System.out.println("\n========== AUCTION STATUS ==========");
        System.out.println("Active: " + auctionActive);
        System.out.println("Closed: " + auctionClosed);
        System.out.println("Starting price: " + STARTING_PRICE);
        System.out.println("Highest bidder: " + highestBidder);
        System.out.println("Highest amount: " + highestAmount);
        System.out.println("Registered bidders: " + bidders.keySet());
        System.out.println("====================================\n");
    }

    // =================================================
    // DISPLAY AUCTION HISTORY
    // =================================================

    public synchronized void displayHistory() {

        Service.Stamp timestamp = clock.tick();

        log("INTERNAL EVENT: DISPLAY AUCTION HISTORY",
            timestamp);

        System.out.println("\n========== AUCTION HISTORY ==========");

        if (auctionHistory.isEmpty()) {

            System.out.println("No bids received.");

        } else {

            for (int i = 0; i < auctionHistory.size(); i++) {

                System.out.println(
                    (i + 1) + ". " + auctionHistory.get(i)
                );
            }
        }

        System.out.println("=====================================\n");
    }

    // =================================================
    // MAIN METHOD
    // =================================================

    public static void main(String[] args) {

        try {

            System.setProperty(
                "java.rmi.server.hostname",
                "127.0.0.1"
            );

            Server server = new Server();

            Registry registry;

            try {

                registry = LocateRegistry.createRegistry(1099);

                System.out.println("RMI registry created.");

            } catch (RemoteException e) {

                registry = LocateRegistry.getRegistry(1099);

                System.out.println("Using existing RMI registry.");
            }

            registry.rebind("AuctionService", server);

            System.out.println("\n====================================");
            System.out.println("   DISTRIBUTED ONLINE AUCTION");
            System.out.println("====================================");
            System.out.println("Server Process ID: S");
            System.out.println("Starting Price: " + STARTING_PRICE);
            System.out.println("RMI Service: AuctionService");
            System.out.println("====================================");

            System.out.println("\nCommands:");
            System.out.println("start   - Start auction");
            System.out.println("status  - Display auction status");
            System.out.println("history - Display bid history");
            System.out.println("close   - Close auction");
            System.out.println("exit    - Stop server");

            Scanner scanner = new Scanner(System.in);

            while (true) {

                System.out.print("\nServer Command: ");

                String command = scanner.nextLine()
                    .trim()
                    .toLowerCase();

                switch (command) {

                    case "start":
                        server.startAuction();
                        break;

                    case "status":
                        server.displayStatus();
                        break;

                    case "history":
                        server.displayHistory();
                        break;

                    case "close":
                        server.closeFromConsole();
                        break;

                    case "exit":

                        if (!server.auctionClosed) {
                            server.closeFromConsole();
                        }

                        System.out.println("Stopping auction server.");

                        try {
                            UnicastRemoteObject.unexportObject(
                                server,
                                true
                            );
                        } catch (Exception ignored) {
                        }

                        System.exit(0);
                        break;

                    default:
                        System.out.println("Unknown command.");
                }
            }

        } catch (Exception e) {

            System.out.println("Server error: " + e.getMessage());

            e.printStackTrace();
        }
    }
}
