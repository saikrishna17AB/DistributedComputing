
import java.rmi.Remote;
import java.rmi.RemoteException;
import java.io.Serializable;

// =====================================================
// RMI SERVICE INTERFACE
// =====================================================

public interface Service extends Remote {

    Reply register(
        String bidderId,
        Listener listener,
        Stamp timestamp
    ) throws RemoteException;

    Reply placeBid(
        String bidderId,
        double amount,
        Stamp timestamp
    ) throws RemoteException;

    Reply getStatus(
        String bidderId,
        Stamp timestamp
    ) throws RemoteException;

    Reply closeAuction(
        String bidderId,
        Stamp timestamp
    ) throws RemoteException;

    // =================================================
    // CALLBACK INTERFACE
    // Server sends messages to connected clients.
    // =================================================

    interface Listener extends Remote {

        void onBidUpdate(BidUpdate update)
            throws RemoteException;

        void onAuctionClosed(AuctionResult result)
            throws RemoteException;
    }

    // =================================================
    // LAMPORT TIMESTAMP
    // =================================================

    class Stamp implements Serializable {

        private static final long serialVersionUID = 1L;

        public final String processId;
        public final int time;

        public Stamp(String processId, int time) {
            this.processId = processId;
            this.time = time;
        }

        @Override
        public String toString() {
            return "(" + processId + ", L=" + time + ")";
        }
    }

    // =================================================
    // LAMPORT LOGICAL CLOCK
    // =================================================

    class LogicalClock {

        private int clock = 0;
        private final String processId;

        public LogicalClock(String processId) {
            this.processId = processId;
        }

        // Internal event or message-sending event.
        public synchronized Stamp tick() {
            clock++;

            return new Stamp(processId, clock);
        }

        // Message-receiving event.
        public synchronized Stamp receive(Stamp received) {

            clock = Math.max(clock, received.time) + 1;

            return new Stamp(processId, clock);
        }

        public synchronized int getTime() {
            return clock;
        }
    }

    // =================================================
    // SERVER REPLY
    // =================================================

    class Reply implements Serializable {

        private static final long serialVersionUID = 1L;

        public final boolean success;
        public final String message;
        public final Stamp timestamp;

        public Reply(
            boolean success,
            String message,
            Stamp timestamp
        ) {
            this.success = success;
            this.message = message;
            this.timestamp = timestamp;
        }
    }

    // =================================================
    // BID UPDATE MESSAGE
    // =================================================

    class BidUpdate implements Serializable {

        private static final long serialVersionUID = 1L;

        public final String bidderId;
        public final double amount;

        public final boolean accepted;

        public final String highestBidder;
        public final double highestAmount;

        public final String message;
        public final Stamp timestamp;

        public BidUpdate(
            String bidderId,
            double amount,
            boolean accepted,
            String highestBidder,
            double highestAmount,
            String message,
            Stamp timestamp
        ) {
            this.bidderId = bidderId;
            this.amount = amount;
            this.accepted = accepted;
            this.highestBidder = highestBidder;
            this.highestAmount = highestAmount;
            this.message = message;
            this.timestamp = timestamp;
        }
    }

    // =================================================
    // AUCTION RESULT MESSAGE
    // =================================================

    class AuctionResult implements Serializable {

        private static final long serialVersionUID = 1L;

        public final String winner;
        public final double winningAmount;

        public final String message;
        public final Stamp timestamp;

        public AuctionResult(
            String winner,
            double winningAmount,
            String message,
            Stamp timestamp
        ) {
            this.winner = winner;
            this.winningAmount = winningAmount;
            this.message = message;
            this.timestamp = timestamp;
        }
    }
}
