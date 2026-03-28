package subsystems;

import io.IncidentCsvReader;
import model.FireEvent;
import model.Message;
import model.MessageType;
import transport.ReceivedMessage;
import transport.Transport;
import transport.TransportAddress;
import transport.UdpConfig;
import transport.UdpTransport;

import java.io.File;
import java.io.IOException;
import java.net.InetAddress;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

public class FireIncidentSubsystem implements Runnable {
    private static final String DEFAULT_SENDER_ID = "FIRE";
    private static final File DEFAULT_INCIDENT_INPUT = new File("data/Sample_event_file.csv");

    private final Transport t;
    private final IncidentCsvReader reader;
    private final File inputFile;
    private final TransportAddress schedulerAddress;
    private final String senderId;

    public FireIncidentSubsystem(Transport t, IncidentCsvReader reader, File inputFile) {
        this(t, reader, inputFile, null, DEFAULT_SENDER_ID);
    }

    public FireIncidentSubsystem(Transport t, IncidentCsvReader reader, File inputFile,
                                 TransportAddress schedulerAddress) {
        this(t, reader, inputFile, schedulerAddress, DEFAULT_SENDER_ID);
    }

    public FireIncidentSubsystem(Transport t, IncidentCsvReader reader, File inputFile,
                                 TransportAddress schedulerAddress, String senderId) {
        this.t = t;
        this.reader = reader;
        this.inputFile = inputFile;
        this.schedulerAddress = schedulerAddress;
        this.senderId = senderId == null || senderId.isBlank() ? DEFAULT_SENDER_ID : senderId;
    }

    @Override
    public void run() {
        try {
            if (schedulerAddress == null) {
                throw new IOException("Scheduler address not configured for FireIncidentSubsystem");
            }

            List<FireEvent> events = reader.read(inputFile);
            System.out.println("[FIRE] Loaded " + events.size() + " events from " + inputFile.getPath());
            long fireIncidentCount = events.stream().filter(FireEvent::isFireIncident).count();

            for (FireEvent e : events) {
                t.send(schedulerAddress, new Message(MessageType.FIRE_EVENT, e.id, senderId, e));
                System.out.println("[FIRE] Sent FIRE_EVENT: " + e);
            }

            Set<String> completed = new HashSet<>();
            while (completed.size() < fireIncidentCount && !Thread.currentThread().isInterrupted()) {
                ReceivedMessage received = t.receive();
                if (received.message == null) {
                    continue;
                }
                if (!received.sender.equals(schedulerAddress)) {
                    System.out.println("[FIRE] Ignored packet from unexpected sender " + received.sender);
                    continue;
                }

                Message m = received.message;
                if (m.type == MessageType.COMPLETE && m.fireEvent != null && m.fireEvent.isFireIncident()) {
                    completed.add(m.correlationId);
                    System.out.println("[FIRE] Received COMPLETE (" + completed.size() + "/" + fireIncidentCount
                            + "): " + m.correlationId);
                } else if (m.type == MessageType.COMPLETE) {
                    System.out.println("[FIRE] Ignored COMPLETE for non-fire event: " + m.correlationId);
                } else {
                    System.out.println("[FIRE] Ignored message type: " + m.type);
                }
            }

            System.out.println("[FIRE] All incidents handled. Shutting down FireIncidentSubsystem.");
        } catch (IOException e) {
            System.out.println("[FIRE] Runtime error: " + e.getMessage());
        } finally {
            t.close();
        }
    }

    public static void main(String[] args) {
        try {
            InetAddress schedulerHost = InetAddress.getByName(UdpConfig.DEFAULT_HOST);
            TransportAddress schedulerAddress = new TransportAddress(schedulerHost, UdpConfig.SCHEDULER_PORT);
            UdpTransport transport = new UdpTransport(UdpConfig.FIRE_PORT);
            FireIncidentSubsystem fireSubsystem = new FireIncidentSubsystem(
                    transport,
                    new IncidentCsvReader(),
                    DEFAULT_INCIDENT_INPUT,
                    schedulerAddress
            );

            Thread fireThread = new Thread(fireSubsystem, "FireIncidentSubsystem");
            fireThread.start();

            System.out.println("[FIRE-MAIN] Fire subsystem listening on UDP port " + UdpConfig.FIRE_PORT
                    + " and targeting scheduler " + schedulerAddress);

            fireThread.join();
        } catch (IOException e) {
            System.out.println("[FIRE-MAIN] Failed to start fire subsystem transport: " + e.getMessage());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
