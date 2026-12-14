
import java.rmi.RemoteException;
import java.rmi.registry.LocateRegistry;
import java.rmi.server.UnicastRemoteObject;

import java.util.Scanner;

/*
 * DISTRIBUTED QUIZ CLIENT
 *
 * Every participant runs an independent instance.
 *
 * Responsibilities:
 * 1. Connect to the quiz server.
 * 2. Register as a participant.
 * 3. Receive questions.
 * 4. Submit answers.
 * 5. Receive results.
 * 6. Maintain an independent Lamport clock.
 */
public class Client extends UnicastRemoteObject
        implements Service.Listener {

    private static final long serialVersionUID = 1L;

    // Client's independent logical clock
    private final Service.LogicalClock clock;

    // Remote reference to server
    private final Service server;

    // Participant ID
    private final String processID;

    // Currently active question
    private volatile int questionNo = 0;


    public Client(String id, Service server)
            throws RemoteException {

        super();

        this.processID = id;

        this.server = server;

        this.clock = new Service.LogicalClock(id);
    }


    // Receive question from server
    @Override
    public Service.Stamp onQuestion(
            Service.Stamp stamp,
            int number,
            String question) throws RemoteException {

        clock.receive(
                stamp,
                "Question Q" + number + " received from server"
        );

        questionNo = number;

        System.out.println("\n====================================");

        System.out.println("QUESTION " + number);

        System.out.println("====================================");

        System.out.println(question);

        System.out.println("\nEnter your answer (A/B/C/D):");

        return clock.send(
                "Acknowledgement of question Q" + number
        );
    }


    // Receive result from server
    @Override
    public Service.Stamp onResult(
            Service.Stamp stamp,
            String result) throws RemoteException {

        clock.receive(
                stamp,
                "Result received from server"
        );

        System.out.println("\n========== QUIZ UPDATE ==========");

        System.out.println(result);

        return clock.send("Acknowledgement of result");
    }


    // Register participant with server
    public Service.Reply register() throws RemoteException {

        Service.Stamp stamp = clock.send(
                "Registration request sent to server"
        );

        Service.Reply reply = server.register(stamp, this);

        clock.receive(
                reply.stamp,
                "Registration reply received"
        );

        return reply;
    }


    // Submit answer to server
    public Service.Reply answer(
            int number,
            String option) throws RemoteException {

        clock.internal(
                "Selected answer " + option + " for Q" + number
        );

        Service.Stamp stamp = clock.send(
                "Answer " + option + " submitted for Q" + number
        );

        Service.Reply reply = server.submitAnswer(
                stamp,
                number,
                option
        );

        clock.receive(
                reply.stamp,
                "Answer submission reply received"
        );

        System.out.println("\nServer response: " + reply.text);

        return reply;
    }


    // Main method
    public static void main(String[] args) throws Exception {

        if (args.length < 1) {

            System.out.println(
                    "Usage: java Client <ParticipantID> [ServerIP]"
            );

            return;
        }

        String id = args[0];

        String host = args.length >= 2
                ? args[1]
                : "127.0.0.1";


        // Connect to remote RMI server
        Service server = (Service) LocateRegistry
                .getRegistry(host, Service.PORT)
                .lookup("QuizService");


        // Create independent client
        Client client = new Client(id, server);


        // Register participant
        Service.Reply registration = client.register();

        System.out.println("\n" + registration.text);

        if (!registration.ok) {

            System.exit(1);
        }


        System.out.println("\nWelcome, " + id + "!");

        System.out.println("Connected to Distributed Quiz Server.");

        System.out.println("\nInstructions:");

        System.out.println("A/B/C/D       - Submit an answer");

        System.out.println(
                "old <q> <opt> - Test submission for a question number"
        );

        System.out.println("exit          - Leave the quiz");


        Scanner sc = new Scanner(System.in);

        while (true) {

            System.out.print("\nYour Answer: ");

            String input = sc.nextLine().trim();

            if (input.equalsIgnoreCase("exit")) {

                System.out.println("Leaving quiz...");

                break;
            }

            if (input.isEmpty()) {

                continue;
            }

            String[] parts = input.split("\\s+");

            try {

                // Test submission for an explicitly specified question
                if (parts.length == 3
                        && parts[0].equalsIgnoreCase("old")) {

                    int number = Integer.parseInt(parts[1]);

                    client.answer(
                            number,
                            parts[2].toUpperCase()
                    );
                }

                else {

                    if (client.questionNo == 0) {

                        System.out.println(
                                "No question has been distributed yet."
                        );

                        continue;
                    }

                    client.answer(
                            client.questionNo,
                            input.toUpperCase()
                    );
                }

            } catch (NumberFormatException e) {

                System.out.println("Invalid question number.");

            } catch (RemoteException e) {

                System.out.println(
                        "Communication error: " + e.getMessage()
                );
            }
        }

        System.exit(0);
    }
}
