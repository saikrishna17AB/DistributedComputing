
import java.rmi.Remote;
import java.rmi.RemoteException;
import java.io.Serializable;
import java.util.Map;
import java.util.TreeMap;
import java.util.Set;
import java.util.HashSet;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.nio.file.StandardOpenOption;
import java.io.IOException;

/*
 * SERVICE INTERFACE
 * Contains all common classes used by Server and Client.
 */
public interface Service extends Remote {

    int PORT = 1099;

    // Remote methods provided by the server
    Reply register(Stamp stamp, Listener listener)
            throws RemoteException;

    Reply submitAnswer(Stamp stamp, int questionNo, String option)
            throws RemoteException;


    /*
     * Callback interface.
     * Server uses this to send questions and results to clients.
     */
    interface Listener extends Remote {

        Stamp onQuestion(Stamp stamp, int number, String question)
                throws RemoteException;

        Stamp onResult(Stamp stamp, String result)
                throws RemoteException;
    }


    /*
     * TIMESTAMP CLASS
     * Every message carries a Lamport timestamp and vector clock.
     */
    class Stamp implements Serializable, Comparable<Stamp> {

        private static final long serialVersionUID = 1L;

        public final String sender;
        public final int lamport;

        private final TreeMap<String, Integer> vector;

        public Stamp(String sender, int lamport,
                     Map<String, Integer> vector) {

            this.sender = sender;
            this.lamport = lamport;
            this.vector = new TreeMap<String, Integer>(vector);
        }

        public Map<String, Integer> getVector() {
            return new TreeMap<String, Integer>(vector);
        }

        // Deterministic ordering using (Lamport time, Process ID)
        @Override
        public int compareTo(Stamp other) {

            if (this.lamport != other.lamport) {
                return Integer.compare(this.lamport, other.lamport);
            }

            return this.sender.compareTo(other.sender);
        }

        // Check whether event A happened before event B
        public static boolean happenedBefore(Stamp a, Stamp b) {

            boolean smaller = false;

            Set<String> processes = new HashSet<String>();

            processes.addAll(a.vector.keySet());
            processes.addAll(b.vector.keySet());

            for (String id : processes) {

                int x = a.vector.containsKey(id) ? a.vector.get(id) : 0;
                int y = b.vector.containsKey(id) ? b.vector.get(id) : 0;

                if (x > y) {
                    return false;
                }

                if (x < y) {
                    smaller = true;
                }
            }

            return smaller;
        }

        // Check whether two events are concurrent
        public static boolean concurrent(Stamp a, Stamp b) {

            return !happenedBefore(a, b)
                    && !happenedBefore(b, a);
        }

        @Override
        public String toString() {
            return "(L=" + lamport + ", ID=" + sender + ")";
        }
    }


    /*
     * REPLY CLASS
     * Carries the server's timestamp back to the client.
     */
    class Reply implements Serializable {

        private static final long serialVersionUID = 1L;

        public final Stamp stamp;
        public final boolean ok;
        public final String text;

        public Reply(Stamp stamp, boolean ok, String text) {

            this.stamp = stamp;
            this.ok = ok;
            this.text = text;
        }
    }


    /*
     * LAMPORT LOGICAL CLOCK
     * Each process creates its own instance.
     */
    class LogicalClock {

        private final String processID;

        private int time = 0;

        private final TreeMap<String, Integer> vector =
                new TreeMap<String, Integer>();

        public LogicalClock(String id) {

            processID = id;
            vector.put(id, 0);
        }

        // Internal event: C = C + 1
        public synchronized Stamp internal(String description) {

            return advance("INTERNAL", description);
        }

        // Sending message: C = C + 1
        public synchronized Stamp send(String description) {

            return advance("SEND", description);
        }

        // Receiving message: C = max(C, received time) + 1
        public synchronized Stamp receive(
                Stamp received, String description) {

            int previous = time;

            time = Math.max(time, received.lamport);

            // Merge the received vector clock
            for (Map.Entry<String, Integer> entry
                    : received.getVector().entrySet()) {

                String id = entry.getKey();
                int value = entry.getValue();

                int oldValue = vector.containsKey(id)
                        ? vector.get(id) : 0;

                vector.put(id, Math.max(oldValue, value));
            }

            return advance(
                    "RECEIVE",
                    description + " [max(" + previous + ","
                            + received.lamport + ") + 1]"
            );
        }

        // Increment clock, create timestamp and log event
        private Stamp advance(String type, String description) {

            time++;

            int current = vector.containsKey(processID)
                    ? vector.get(processID) : 0;

            vector.put(processID, current + 1);

            Stamp stamp = new Stamp(processID, time, vector);

            String output = String.format(
                    "%-3s | L=%-3d | %-8s | %s | V=%s",
                    processID,
                    time,
                    type,
                    description,
                    vector
            );

            System.out.println(output);

            writeLog(output);

            return stamp;
        }

        // Save event log to a separate file for each process
        private void writeLog(String output) {

            try {

                Files.createDirectories(Paths.get("logs"));

                Files.write(
                        Paths.get("logs", processID + ".log"),
                        (output + System.lineSeparator()).getBytes("UTF-8"),
                        StandardOpenOption.CREATE,
                        StandardOpenOption.APPEND
                );

            } catch (IOException e) {

                System.out.println("Unable to write log: " + e.getMessage());
            }
        }
    }
}
