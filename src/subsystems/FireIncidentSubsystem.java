package subsystems;

import io.IncidentCsvReader;
import model.FireEvent;
import model.Message;
import model.MessageType;
import transport.Endpoint;
import transport.Transport;

import java.io.File;
import java.io.IOException;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

public class FireIncidentSubsystem implements Runnable {
    private final Transport t; // Used to send and receive messages to/from the other subsystem threads (Scheduler, Drone)
    private final IncidentCsvReader reader; // Used to read the input csv file containing events
    private final File inputFile;

    public FireIncidentSubsystem(Transport t, IncidentCsvReader reader, File inputFile) {
        this.t = t;
        this.reader = reader;
        this.inputFile = inputFile;
    }

    @Override
    public void run() {
        try {
            // Read the events from the input csv using the IncidentCsvReader object, and store them in a list of FireEvent instances
            List<FireEvent> events = reader.read(inputFile);
            System.out.println("[FIRE] Loaded " + events.size() + " events from " + inputFile.getPath());

            // Send all the events to the Scheduler one by one
            for (FireEvent e : events) {
                t.send(Endpoint.SCHEDULER, new Message(MessageType.FIRE_EVENT, e.id, e));
                System.out.println("[FIRE] Sent FIRE_EVENT: " + e);
            }

            // We want the program to terminate once all events in input csv are completed, so wait for num of completed to equal num ofinput events
            Set<String> completed = new HashSet<>();
            while (completed.size() < events.size() && !Thread.currentThread().isInterrupted()) {
                Message m = t.receive(Endpoint.FIRE);

                // If we've received a COMPLETE from the scheduler, add it to list of completed events and print message
                if (m.type == MessageType.COMPLETE) {
                    completed.add(m.correlationId);
                    System.out.println("[FIRE] Received COMPLETE (" + completed.size() + "/" + events.size() + "): " + m.correlationId);
                } else {
                    System.out.println("[FIRE] Ignored message type: " + m.type);
                }
            }

            System.out.println("[FIRE] All incidents handled. Shutting down FireIncidentSubsystem.");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            System.out.println("[FIRE] Interrupted, shutting down.");
        } catch (IOException e) {
            System.out.println("[FIRE] Failed to read CSV: " + e.getMessage());
        }
    }
}

