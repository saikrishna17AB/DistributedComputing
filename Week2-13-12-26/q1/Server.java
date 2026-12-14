
import java.rmi.RemoteException;
import java.rmi.registry.LocateRegistry;
import java.rmi.registry.Registry;
import java.rmi.server.UnicastRemoteObject;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Scanner;
import java.util.TreeMap;

/*
 * DISTRIBUTED QUIZ SERVER
 *
 * Responsibilities:
 * 1. Register participants.
 * 2. Distribute questions.
 * 3. Receive and validate answers.
 * 4. Maintain scores.
 * 5. Identify concurrent submissions.
 * 6. Display results in deterministic order.
 */
public class Server extends UnicastRemoteObject implements Service {

    private static final long serialVersionUID = 1L;

    private static final int PORT = Service.PORT;

    // Server's independent logical clock
    private final Service.LogicalClock clock =
            new Service.LogicalClock("S");

    // Registered participants
    private final Map<String, Service.Listener> clients =
            new LinkedHashMap<String, Service.Listener>();

    // Participant scores
    private final Map<String, Integer> scores =
            new TreeMap<String, Integer>();

    // Answers submitted for the current question
    private final Map<String, Submission> submissions =
            new LinkedHashMap<String, Submission>();

    private int questionNo = 0;

    private boolean questionOpen = false;


    // Quiz questions and correct answers
    private static final String[][] QUESTIONS = {

        {
            "Which is the largest planet in our Solar System?\n"
            + "A) Earth  B) Jupiter  "
            + "C) Mars  D) Venus",
            "B"
        },

        {
             "Which animal is known as the King of the Jungle?\n"
            + "A) Tiger  B) Elephant  "
            + "C) Lion  D) Leopard",
            "C"
        },

        {
            "How many colours are there in a rainbow?\n"
            + "A) Five  B) Six  "
            + "C) Seven  D) Eight",
            "C"
        },
    };


    // Stores an accepted answer and its original timestamp
    private static class Submission {

        final Service.Stamp stamp;
        final String option;

        Submission(Service.Stamp stamp, String option) {

            this.stamp = stamp;
            this.option = option;
        }
    }


    public Server() throws RemoteException {
        super();
    }


    // Register a new participant
    @Override
    public synchronized Service.Reply register(
            Service.Stamp stamp,
            Service.Listener listener) throws RemoteException {

        String id = stamp.sender;

        // Receive registration message
        clock.receive(stamp, "Registration request from " + id);

        if (clients.containsKey(id) || id.equals("S")) {

            return createReply(
                    id,
                    false,
                    "Rejected: Participant ID already exists"
            );
        }

        clients.put(id, listener);

        scores.put(id, 0);

        clock.internal("Participant " + id + " registered");

        System.out.println("\nParticipant registered: " + id);

        return createReply(
                id,
                true,
                "Successfully registered as " + id
        );
    }


    // Receive and validate participant answer
    @Override
    public synchronized Service.Reply submitAnswer(
            Service.Stamp stamp,
            int number,
            String option) throws RemoteException {

        String id = stamp.sender;

        String choice = option == null
                ? ""
                : option.trim().toUpperCase();

        // Receive answer message
        clock.receive(
                stamp,
                "Answer reception: " + id + " submitted "
                        + choice + " for Q" + number
        );

        String error = null;

        if (!clients.containsKey(id)) {

            error = "Participant is not registered";
        }

        else if (!questionOpen || number != questionNo) {

            error = "Question is not currently open";
        }

        else if (!choice.matches("[ABCD]")) {

            error = "Invalid option. Enter A, B, C or D";
        }

        else if (submissions.containsKey(id)) {

            error = "Duplicate answer. Already submitted";
        }


        // Reject invalid operations
        if (error != null) {

            clock.internal(
                    "Reject answer from " + id + ": " + error
            );

            return createReply(
                    id,
                    false,
                    "Rejected: " + error
            );
        }


        // Store accepted answer with original client timestamp
        submissions.put(
                id,
                new Submission(stamp, choice)
        );

        clock.internal(
                "Accept answer from " + id
                        + " submitted at " + stamp
        );

        System.out.println(
                "Answer received from " + id + ": " + choice
        );

        return createReply(
                id,
                true,
                "Answer " + choice + " accepted"
        );
    }


    // Create a reply carrying the server's timestamp
    private Service.Reply createReply(
            String id,
            boolean success,
            String message) {

        Service.Stamp stamp = clock.send(
                "Reply sent to " + id + ": " + message
        );

        return new Service.Reply(stamp, success, message);
    }


    // Distribute the next question to all registered clients
    public synchronized void nextQuestion() {

        if (questionOpen) {

            System.out.println(
                    "Close the current question first."
            );

            return;
        }

        if (questionNo >= QUESTIONS.length) {

            System.out.println("No more questions available.");

            return;
        }

        questionNo++;

        submissions.clear();

        questionOpen = true;

        final int number = questionNo;

        final String question = QUESTIONS[number - 1][0];

        clock.internal("Prepare question Q" + number);

        System.out.println(
                "\n========== QUESTION " + number + " =========="
        );

        // Send question to every participant
        for (Map.Entry<String, Service.Listener> entry
                : clients.entrySet()) {

            String id = entry.getKey();

            Service.Listener listener = entry.getValue();

            Service.Stamp stamp = clock.send(
                    "Question Q" + number + " sent to " + id
            );

            try {

                Service.Stamp acknowledgement =
                        listener.onQuestion(stamp, number, question);

                clock.receive(
                        acknowledgement,
                        "Question acknowledgement from " + id
                );

            } catch (Exception e) {

                System.out.println(
                        "Unable to send question to " + id
                                + ": " + e.getMessage()
                );
            }
        }
    }


    // Close question, order answers and update scores
    public synchronized void closeQuestion() {

        if (!questionOpen) {

            System.out.println("No question is currently open.");

            return;
        }

        questionOpen = false;

        clock.internal("Close question Q" + questionNo);

        String correct = QUESTIONS[questionNo - 1][1];

        // Copy submissions and sort by Lamport timestamp and process ID
        List<Submission> ordered =
                new ArrayList<Submission>(submissions.values());

        ordered.sort((a, b) ->
                a.stamp.compareTo(b.stamp)
        );


        System.out.println("\n========== QUIZ RESULTS ==========");

        System.out.println("Correct answer: " + correct);

        System.out.println("\nAnswer submission order:");

        int position = 1;

        for (Submission s : ordered) {

            System.out.println(
                    position++ + ". "
                            + s.stamp.sender
                            + " answered " + s.option
                            + " at L=" + s.stamp.lamport
            );
        }


        // Identify causal and concurrent submissions
        System.out.println("\nEvent relationships:");

        for (int i = 0; i < ordered.size(); i++) {

            for (int j = i + 1; j < ordered.size(); j++) {

                Service.Stamp a = ordered.get(i).stamp;

                Service.Stamp b = ordered.get(j).stamp;

                if (Service.Stamp.concurrent(a, b)) {

                    System.out.println(
                            a.sender + " || " + b.sender
                                    + " : CONCURRENT"
                    );
                }

                else if (Service.Stamp.happenedBefore(a, b)) {

                    System.out.println(
                            a.sender + " -> " + b.sender
                                    + " : CAUSAL"
                    );
                }

                else {

                    System.out.println(
                            b.sender + " -> " + a.sender
                                    + " : CAUSAL"
                    );
                }
            }
        }


        // Update scores for correct answers
        for (Submission s : ordered) {

            if (s.option.equals(correct)) {

                int newScore = scores.get(s.stamp.sender) + 10;

                scores.put(s.stamp.sender, newScore);

                clock.internal(
                        "Score update: " + s.stamp.sender
                                + " = " + newScore
                );
            }
        }


        System.out.println("\nCurrent scores: " + scores);


        // Broadcast result to all participants
        broadcastResult(
                "Question " + questionNo + " completed."
                        + "\nCorrect answer: " + correct
                        + "\nScores: " + scores
        );
    }


    // Broadcast results to all registered clients
    private void broadcastResult(String result) {

        System.out.println("\n" + result);

        for (Map.Entry<String, Service.Listener> entry
                : clients.entrySet()) {

            String id = entry.getKey();

            try {

                Service.Stamp stamp = clock.send(
                        "Result sent to " + id
                );

                Service.Stamp acknowledgement =
                        entry.getValue().onResult(stamp, result);

                clock.receive(
                        acknowledgement,
                        "Result acknowledgement from " + id
                );

            } catch (Exception e) {

                System.out.println(
                        "Unable to send result to " + id
                );
            }
        }
    }


    // Finish quiz and identify winner
    public synchronized void finish() {

        if (questionOpen) {

            System.out.println(
                    "Close the current question before finishing."
            );

            return;
        }

        clock.internal("Quiz finished");

        int highest = 0;

        for (int score : scores.values()) {

            highest = Math.max(highest, score);
        }

        List<String> winners = new ArrayList<String>();

        for (Map.Entry<String, Integer> entry
                : scores.entrySet()) {

            if (entry.getValue() == highest) {

                winners.add(entry.getKey());
            }
        }

        String result =
                "FINAL SCORES: " + scores
                        + "\nWinner(s): " + winners;

        broadcastResult(result);

        System.out.println("\n========== QUIZ FINISHED ==========");

        System.out.println("Final scores: " + scores);

        System.out.println("Winner(s): " + winners);
    }


    // Main method
    public static void main(String[] args) throws Exception {

        System.setProperty(
                "java.rmi.server.hostname",
                "127.0.0.1"
        );

        Server server = new Server();

        Registry registry = LocateRegistry.createRegistry(PORT);

        registry.rebind("QuizService", server);

        System.out.println("====================================");
        System.out.println("       DISTRIBUTED QUIZ SERVER      ");
        System.out.println("====================================");

        System.out.println("Server started successfully.");

        System.out.println("\nCommands:");

        System.out.println("next   - Distribute next question");
        System.out.println("close  - Close current question");
        System.out.println("finish - End quiz");
        System.out.println("exit   - Stop server");

        Scanner sc = new Scanner(System.in);

        while (true) {

            System.out.print("\nServer Command: ");

            String command = sc.nextLine()
                    .trim()
                    .toLowerCase();

            if (command.equals("next")) {

                server.nextQuestion();
            }

            else if (command.equals("close")) {

                server.closeQuestion();
            }

            else if (command.equals("finish")) {

                server.finish();
            }

            else if (command.equals("exit")) {

                System.out.println("Server shutting down.");

                System.exit(0);
            }

            else if (!command.isEmpty()) {

                System.out.println("Invalid command.");
            }
        }
    }
}
