package subsystems;

import io.IncidentCsvReader;
import model.FaultType;
import model.Message;
import model.MessageType;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInfo;
import transport.MessageCodec;
import transport.ReceivedMessage;
import transport.TransportAddress;
import transport.UdpTransport;

import java.io.File;
import java.io.FileWriter;
import java.net.DatagramSocket;
import java.net.InetAddress;

import static org.junit.jupiter.api.Assertions.*;

public class FireIncidentSubsystemTest {
    private static final int SOCKET_TIMEOUT_MS = 1000;

    @Test
    public void fireSubsystem_sendsFirstIncidentAsFireEvent() throws Exception {
        DatagramSocket schedulerSocket = new DatagramSocket(0);
        DatagramSocket fireSocket = new DatagramSocket(0);

        try {
            schedulerSocket.setSoTimeout(SOCKET_TIMEOUT_MS);
            fireSocket.setSoTimeout(SOCKET_TIMEOUT_MS);

            UdpTransport schedulerTransport = new UdpTransport(schedulerSocket, new MessageCodec());
            UdpTransport fireTransport = new UdpTransport(fireSocket, new MessageCodec());
            TransportAddress schedulerAddress = addressFor(schedulerSocket);
            TransportAddress fireAddress = addressFor(fireSocket);
            File incidentsFile = makeIncidentsFile();

            FireIncidentSubsystem fireSubsystem = new FireIncidentSubsystem(
                    fireTransport,
                    new IncidentCsvReader(),
                    incidentsFile,
                    schedulerAddress
            );
            Thread fireThread = new Thread(fireSubsystem, "FireIncidentSubsystemTest");
            fireThread.start();

            ReceivedMessage first = schedulerTransport.receive();

            assertEquals(MessageType.FIRE_EVENT, first.message.type);
            assertNotNull(first.message.fireEvent);
            assertEquals(1, first.message.fireEvent.zoneId);
            assertEquals(FaultType.NOZZLE_JAMMED, first.message.fireEvent.faultType);

            finishFireSubsystem(schedulerTransport, fireAddress, first.message);
            stopThread(fireThread);
        } finally {
            schedulerSocket.close();
            fireSocket.close();
        }
    }

    @Test
    public void fireSubsystem_sendsSecondIncidentAsFireEvent() throws Exception {
        DatagramSocket schedulerSocket = new DatagramSocket(0);
        DatagramSocket fireSocket = new DatagramSocket(0);

        try {
            schedulerSocket.setSoTimeout(SOCKET_TIMEOUT_MS);
            fireSocket.setSoTimeout(SOCKET_TIMEOUT_MS);

            UdpTransport schedulerTransport = new UdpTransport(schedulerSocket, new MessageCodec());
            UdpTransport fireTransport = new UdpTransport(fireSocket, new MessageCodec());
            TransportAddress schedulerAddress = addressFor(schedulerSocket);
            TransportAddress fireAddress = addressFor(fireSocket);
            File incidentsFile = makeIncidentsFile();

            FireIncidentSubsystem fireSubsystem = new FireIncidentSubsystem(
                    fireTransport,
                    new IncidentCsvReader(),
                    incidentsFile,
                    schedulerAddress
            );
            Thread fireThread = new Thread(fireSubsystem, "FireIncidentSubsystemTest");
            fireThread.start();

            Message first = schedulerTransport.receive().message;
            ReceivedMessage second = schedulerTransport.receive();

            assertEquals(MessageType.FIRE_EVENT, second.message.type);
            assertNotNull(second.message.fireEvent);
            assertEquals(2, second.message.fireEvent.zoneId);

            schedulerTransport.send(fireAddress,
                    new Message(MessageType.COMPLETE, first.correlationId, "SCHEDULER", first.fireEvent));
            schedulerTransport.send(fireAddress,
                    new Message(MessageType.COMPLETE, second.message.correlationId, "SCHEDULER", second.message.fireEvent));

            stopThread(fireThread);
        } finally {
            schedulerSocket.close();
            fireSocket.close();
        }
    }

    @Test
    public void fireSubsystem_terminatesAfterAllMatchingCompletes() throws Exception {
        DatagramSocket schedulerSocket = new DatagramSocket(0);
        DatagramSocket fireSocket = new DatagramSocket(0);

        try {
            schedulerSocket.setSoTimeout(SOCKET_TIMEOUT_MS);
            fireSocket.setSoTimeout(SOCKET_TIMEOUT_MS);

            UdpTransport schedulerTransport = new UdpTransport(schedulerSocket, new MessageCodec());
            UdpTransport fireTransport = new UdpTransport(fireSocket, new MessageCodec());
            TransportAddress schedulerAddress = addressFor(schedulerSocket);
            TransportAddress fireAddress = addressFor(fireSocket);
            File incidentsFile = makeIncidentsFile();

            FireIncidentSubsystem fireSubsystem = new FireIncidentSubsystem(
                    fireTransport,
                    new IncidentCsvReader(),
                    incidentsFile,
                    schedulerAddress
            );
            Thread fireThread = new Thread(fireSubsystem, "FireIncidentSubsystemTest");
            fireThread.start();

            Message first = schedulerTransport.receive().message;
            Message second = schedulerTransport.receive().message;

            schedulerTransport.send(fireAddress,
                    new Message(MessageType.COMPLETE, first.correlationId, "SCHEDULER", first.fireEvent));
            schedulerTransport.send(fireAddress,
                    new Message(MessageType.COMPLETE, second.correlationId, "SCHEDULER", second.fireEvent));

            fireThread.join(1000);
            assertFalse(fireThread.isAlive(), "Fire subsystem thread should terminate");
        } finally {
            schedulerSocket.close();
            fireSocket.close();
        }
    }

    @Test
    public void fireSubsystem_terminatesAfterFireDetectedCompletes_only() throws Exception {
        DatagramSocket schedulerSocket = new DatagramSocket(0);
        DatagramSocket fireSocket = new DatagramSocket(0);

        try {
            schedulerSocket.setSoTimeout(SOCKET_TIMEOUT_MS);
            fireSocket.setSoTimeout(SOCKET_TIMEOUT_MS);

            UdpTransport schedulerTransport = new UdpTransport(schedulerSocket, new MessageCodec());
            UdpTransport fireTransport = new UdpTransport(fireSocket, new MessageCodec());
            TransportAddress schedulerAddress = addressFor(schedulerSocket);
            TransportAddress fireAddress = addressFor(fireSocket);
            File incidentsFile = makeIncidentsFile();

            FireIncidentSubsystem fireSubsystem = new FireIncidentSubsystem(
                    fireTransport,
                    new IncidentCsvReader(),
                    incidentsFile,
                    schedulerAddress
            );
            Thread fireThread = new Thread(fireSubsystem, "FireIncidentSubsystemTest");
            fireThread.start();

            Message first = schedulerTransport.receive().message;
            Message second = schedulerTransport.receive().message;

            schedulerTransport.send(fireAddress,
                    new Message(MessageType.COMPLETE, first.correlationId, "SCHEDULER", first.fireEvent));

            fireThread.join(1000);
            assertFalse(fireThread.isAlive(), "Fire subsystem thread should terminate after fire incidents complete");
        } finally {
            schedulerSocket.close();
            fireSocket.close();
        }
    }

    private void finishFireSubsystem(UdpTransport schedulerTransport, TransportAddress fireAddress, Message firstMessage)
            throws Exception {
        Message second = schedulerTransport.receive().message;
        schedulerTransport.send(fireAddress,
                new Message(MessageType.COMPLETE, firstMessage.correlationId, "SCHEDULER", firstMessage.fireEvent));
        schedulerTransport.send(fireAddress,
                new Message(MessageType.COMPLETE, second.correlationId, "SCHEDULER", second.fireEvent));
    }

    private File makeIncidentsFile() throws Exception {
        File tempFile = File.createTempFile("fire_test", ".csv");
        tempFile.deleteOnExit();
        try (FileWriter writer = new FileWriter(tempFile)) {
            writer.write("Time,Zone ID,Event type,Severity,Fault\n");
            writer.write("14:03:15,1,FIRE_DETECTED,Low,NOZZLE_JAMMED\n");
            writer.write("14:10:00,2,DRONE_REQUEST,Moderate,NONE\n");
        }
        return tempFile;
    }

    private TransportAddress addressFor(DatagramSocket socket) throws Exception {
        return new TransportAddress(InetAddress.getByName("127.0.0.1"), socket.getLocalPort());
    }

    private void stopThread(Thread thread) throws Exception {
        thread.join(1000);
        assertFalse(thread.isAlive(), "Thread should terminate");
    }

    @AfterEach
    public void afterEachTest(TestInfo info) {
        System.out.println("[TEST PASSED] " + info.getDisplayName());
    }
}
