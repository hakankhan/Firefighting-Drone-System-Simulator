package subsystems;

import model.DroneOperationState;
import model.EventType;
import model.FaultType;
import model.FireEvent;
import model.Message;
import model.MessageType;
import model.Severity;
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
import java.net.SocketTimeoutException;

import static org.junit.jupiter.api.Assertions.*;

public class DroneSubsystemTest {
    private static final int SOCKET_TIMEOUT_MS = 1000;

    @Test
    public void drone_sendsInitialStatusOnStartup() throws Exception {
        DatagramSocket schedulerSocket = new DatagramSocket(0);
        DatagramSocket droneSocket = new DatagramSocket(0);

        try {
            schedulerSocket.setSoTimeout(SOCKET_TIMEOUT_MS);
            droneSocket.setSoTimeout(SOCKET_TIMEOUT_MS);

            UdpTransport schedulerTransport = new UdpTransport(schedulerSocket, new MessageCodec());
            UdpTransport droneTransport = new UdpTransport(droneSocket, new MessageCodec());
            TransportAddress schedulerAddress = addressFor(schedulerSocket);
            File zonesFile = makeZonesFile();

            DroneSubsystem drone = new DroneSubsystem(droneTransport, zonesFile, schedulerAddress, "DRONE-TEST", 0.0);
            Thread droneThread = new Thread(drone, "DroneTestThread");
            droneThread.start();

            ReceivedMessage received = schedulerTransport.receive();

            assertEquals(MessageType.DRONE_STATUS, received.message.type);
            assertNotNull(received.message.droneStatus);
            assertEquals("DRONE-TEST", received.message.droneStatus.droneId);
            assertEquals(DroneOperationState.IDLE, received.message.droneStatus.state);

            stopThread(droneThread);
        } finally {
            schedulerSocket.close();
            droneSocket.close();
        }
    }

    @Test
    public void drone_assignment_sendsArrivedMessage() throws Exception {
        DatagramSocket schedulerSocket = new DatagramSocket(0);
        DatagramSocket droneSocket = new DatagramSocket(0);

        try {
            schedulerSocket.setSoTimeout(SOCKET_TIMEOUT_MS);
            droneSocket.setSoTimeout(SOCKET_TIMEOUT_MS);

            UdpTransport schedulerTransport = new UdpTransport(schedulerSocket, new MessageCodec());
            UdpTransport droneTransport = new UdpTransport(droneSocket, new MessageCodec());
            TransportAddress schedulerAddress = addressFor(schedulerSocket);
            TransportAddress droneAddress = addressFor(droneSocket);
            File zonesFile = makeZonesFile();

            DroneSubsystem drone = new DroneSubsystem(droneTransport, zonesFile, schedulerAddress, "DRONE-TEST", 0.0);
            Thread droneThread = new Thread(drone, "DroneTestThread");
            droneThread.start();

            schedulerTransport.receive();

            FireEvent event = new FireEvent("FIRE-1", "14:03:15", 1, EventType.FIRE_DETECTED, Severity.Low);
            schedulerTransport.send(droneAddress, new Message(MessageType.ASSIGN, event.id, "SCHEDULER", event));

            ReceivedMessage ack = receiveUntilType(schedulerTransport, MessageType.ASSIGN_ACK, 5);
            assertEquals(event.id, ack.message.correlationId);

            ReceivedMessage arrived = receiveUntilType(schedulerTransport, MessageType.DRONE_ARRIVED, 10);

            assertEquals(event.id, arrived.message.correlationId);

            stopThread(droneThread);
        } finally {
            schedulerSocket.close();
            droneSocket.close();
        }
    }

    @Test
    public void drone_assignment_sendsCompleteMessage() throws Exception {
        DatagramSocket schedulerSocket = new DatagramSocket(0);
        DatagramSocket droneSocket = new DatagramSocket(0);

        try {
            schedulerSocket.setSoTimeout(SOCKET_TIMEOUT_MS);
            droneSocket.setSoTimeout(SOCKET_TIMEOUT_MS);

            UdpTransport schedulerTransport = new UdpTransport(schedulerSocket, new MessageCodec());
            UdpTransport droneTransport = new UdpTransport(droneSocket, new MessageCodec());
            TransportAddress schedulerAddress = addressFor(schedulerSocket);
            TransportAddress droneAddress = addressFor(droneSocket);
            File zonesFile = makeZonesFile();

            DroneSubsystem drone = new DroneSubsystem(droneTransport, zonesFile, schedulerAddress, "DRONE-TEST", 0.0);
            Thread droneThread = new Thread(drone, "DroneTestThread");
            droneThread.start();

            schedulerTransport.receive();

            FireEvent event = new FireEvent("FIRE-1", "14:03:15", 1, EventType.FIRE_DETECTED, Severity.Low);
            schedulerTransport.send(droneAddress, new Message(MessageType.ASSIGN, event.id, "SCHEDULER", event));

            ReceivedMessage ack = receiveUntilType(schedulerTransport, MessageType.ASSIGN_ACK, 5);
            assertEquals(event.id, ack.message.correlationId);

            ReceivedMessage complete = receiveUntilType(schedulerTransport, MessageType.COMPLETE, 12);

            assertEquals(event.id, complete.message.correlationId);

            stopThread(droneThread);
        } finally {
            schedulerSocket.close();
            droneSocket.close();
        }
    }

    @Test
    public void drone_returnToBase_returnsToZoneZeroAndBecomesIdle() throws Exception {
        DatagramSocket schedulerSocket = new DatagramSocket(0);
        DatagramSocket droneSocket = new DatagramSocket(0);

        try {
            schedulerSocket.setSoTimeout(SOCKET_TIMEOUT_MS);
            droneSocket.setSoTimeout(SOCKET_TIMEOUT_MS);

            UdpTransport schedulerTransport = new UdpTransport(schedulerSocket, new MessageCodec());
            UdpTransport droneTransport = new UdpTransport(droneSocket, new MessageCodec());
            TransportAddress schedulerAddress = addressFor(schedulerSocket);
            TransportAddress droneAddress = addressFor(droneSocket);
            File zonesFile = makeZonesFile();

            DroneSubsystem drone = new DroneSubsystem(droneTransport, zonesFile, schedulerAddress, "DRONE-TEST", 0.0);
            Thread droneThread = new Thread(drone, "DroneTestThread");
            droneThread.start();

            schedulerTransport.receive();

            FireEvent event = new FireEvent("FIRE-1", "14:03:15", 2, EventType.FIRE_DETECTED, Severity.Low);
            schedulerTransport.send(droneAddress, new Message(MessageType.ASSIGN, event.id, "SCHEDULER", event));

            ReceivedMessage ack = receiveUntilType(schedulerTransport, MessageType.ASSIGN_ACK, 5);
            assertEquals(event.id, ack.message.correlationId);

            receiveUntilType(schedulerTransport, MessageType.COMPLETE, 12);
            schedulerTransport.send(droneAddress,
                    new Message(MessageType.RETURN_TO_BASE, "DRONE-TEST", "SCHEDULER", (FireEvent) null));

            ReceivedMessage idleAtBase = receiveDroneStatus(schedulerTransport, DroneOperationState.IDLE, 0, 20);

            assertEquals("DRONE-TEST", idleAtBase.message.droneStatus.droneId);
            assertEquals(0, idleAtBase.message.droneStatus.currentZoneId);
            assertEquals(0, idleAtBase.message.droneStatus.targetZoneId);

            stopThread(droneThread);
        } finally {
            schedulerSocket.close();
            droneSocket.close();
        }
    }

    @Test
    public void drone_dropsFirstAssignAck_thenAcknowledgesRetry() throws Exception {
        DatagramSocket schedulerSocket = new DatagramSocket(0);
        DatagramSocket droneSocket = new DatagramSocket(0);

        try {
            schedulerSocket.setSoTimeout(SOCKET_TIMEOUT_MS);

            UdpTransport schedulerTransport = new UdpTransport(schedulerSocket, new MessageCodec());
            UdpTransport droneTransport = new UdpTransport(droneSocket, new MessageCodec());
            TransportAddress schedulerAddress = addressFor(schedulerSocket);
            TransportAddress droneAddress = addressFor(droneSocket);
            File zonesFile = makeZonesFile();

            DroneSubsystem drone = new DroneSubsystem(droneTransport, zonesFile, schedulerAddress, "DRONE-TEST", 0.0);
            Thread droneThread = new Thread(drone, "DroneTestThread");
            droneThread.start();

            schedulerTransport.receive();

            FireEvent event = new FireEvent(
                    "FIRE-1",
                    "14:03:15",
                    1,
                    EventType.FIRE_DETECTED,
                    Severity.Low,
                    FaultType.PACKET_LOSS
            );
            schedulerTransport.send(droneAddress, new Message(MessageType.ASSIGN, event.id, "SCHEDULER", event));

            ReceivedMessage waitingRetry = receiveDroneStatus(
                    schedulerTransport,
                    DroneOperationState.WAITING_RETRY,
                    0,
                    5
            );
            assertEquals("DRONE-TEST", waitingRetry.message.droneStatus.droneId);
            assertThrows(SocketTimeoutException.class, schedulerTransport::receive);

            schedulerTransport.send(droneAddress, new Message(MessageType.ASSIGN, event.id, "SCHEDULER", event));

            ReceivedMessage ack = receiveUntilType(schedulerTransport, MessageType.ASSIGN_ACK, 5);
            assertEquals(event.id, ack.message.correlationId);

            ReceivedMessage complete = receiveUntilType(schedulerTransport, MessageType.COMPLETE, 12);
            assertEquals(event.id, complete.message.correlationId);

            stopThread(droneThread);
        } finally {
            schedulerSocket.close();
            droneSocket.close();
        }
    }

    @Test
    public void drone_nozzleJam_mustBeReleasedBeforeDroneAcceptsNewAssignment() throws Exception {
        DatagramSocket schedulerSocket = new DatagramSocket(0);
        DatagramSocket droneSocket = new DatagramSocket(0);

        try {
            schedulerSocket.setSoTimeout(SOCKET_TIMEOUT_MS);

            UdpTransport schedulerTransport = new UdpTransport(schedulerSocket, new MessageCodec());
            UdpTransport droneTransport = new UdpTransport(droneSocket, new MessageCodec());
            TransportAddress schedulerAddress = addressFor(schedulerSocket);
            TransportAddress droneAddress = addressFor(droneSocket);
            File zonesFile = makeZonesFile();

            DroneSubsystem drone = new DroneSubsystem(droneTransport, zonesFile, schedulerAddress, "DRONE-TEST", 0.0);
            Thread droneThread = new Thread(drone, "DroneTestThread");
            droneThread.start();

            schedulerTransport.receive();

            FireEvent jammedEvent = new FireEvent(
                    "FIRE-JAM",
                    "14:03:15",
                    1,
                    EventType.FIRE_DETECTED,
                    Severity.Low,
                    FaultType.NOZZLE_JAMMED
            );
            schedulerTransport.send(droneAddress, new Message(MessageType.ASSIGN, jammedEvent.id, "SCHEDULER", jammedEvent));

            receiveUntilType(schedulerTransport, MessageType.ASSIGN_ACK, 5);
            ReceivedMessage jammed = receiveDroneStatus(schedulerTransport, DroneOperationState.NOZZLE_JAMMED, 1, 20);
            assertEquals("FIRE-JAM", jammed.message.droneStatus.currentAssignmentId);

            schedulerTransport.send(droneAddress,
                    new Message(MessageType.RELEASE_ASSIGNMENT, jammedEvent.id, "SCHEDULER", (FireEvent) null));

            ReceivedMessage idleAtBase = receiveDroneStatus(schedulerTransport, DroneOperationState.IDLE, 0, 20);
            assertNull(idleAtBase.message.droneStatus.currentAssignmentId);

            FireEvent nextEvent = new FireEvent("FIRE-NEXT", "14:04:00", 2, EventType.FIRE_DETECTED, Severity.Low);
            schedulerTransport.send(droneAddress, new Message(MessageType.ASSIGN, nextEvent.id, "SCHEDULER", nextEvent));

            ReceivedMessage nextAck = receiveUntilType(schedulerTransport, MessageType.ASSIGN_ACK, 10);
            assertEquals("FIRE-NEXT", nextAck.message.correlationId);

            ReceivedMessage nextComplete = receiveUntilType(schedulerTransport, MessageType.COMPLETE, 20);
            assertEquals("FIRE-NEXT", nextComplete.message.correlationId);

            stopThread(droneThread);
        } finally {
            schedulerSocket.close();
            droneSocket.close();
        }
    }

    @Test
    public void drone_completesFireBeforeReturn_andEndsIdleAtBase() throws Exception {
        DatagramSocket schedulerSocket = new DatagramSocket(0);
        DatagramSocket droneSocket = new DatagramSocket(0);

        try {
            schedulerSocket.setSoTimeout(SOCKET_TIMEOUT_MS);

            UdpTransport schedulerTransport = new UdpTransport(schedulerSocket, new MessageCodec());
            UdpTransport droneTransport = new UdpTransport(droneSocket, new MessageCodec());
            TransportAddress schedulerAddress = addressFor(schedulerSocket);
            TransportAddress droneAddress = addressFor(droneSocket);
            File zonesFile = makeZonesFile();

            DroneSubsystem drone = new DroneSubsystem(droneTransport, zonesFile, schedulerAddress, "DRONE-TEST", 0.0);
            Thread droneThread = new Thread(drone, "DroneTestThread");
            droneThread.start();

            schedulerTransport.receive();

            FireEvent event = new FireEvent("FIRE-BASE", "14:03:15", 1, EventType.FIRE_DETECTED, Severity.Low);
            schedulerTransport.send(droneAddress, new Message(MessageType.ASSIGN, event.id, "SCHEDULER", event));

            receiveUntilType(schedulerTransport, MessageType.ASSIGN_ACK, 5);
            ReceivedMessage complete = receiveUntilType(schedulerTransport, MessageType.COMPLETE, 20);
            assertEquals("FIRE-BASE", complete.message.correlationId);

            ReceivedMessage refilling = receiveDroneStatus(schedulerTransport, DroneOperationState.REFILLING, 0, 20);
            assertEquals(0, refilling.message.droneStatus.currentZoneId);

            ReceivedMessage idleAtBase = receiveDroneStatus(schedulerTransport, DroneOperationState.IDLE, 0, 20);
            assertEquals("DRONE-TEST", idleAtBase.message.droneStatus.droneId);

            stopThread(droneThread);
        } finally {
            schedulerSocket.close();
            droneSocket.close();
        }
    }

    @Test
    public void drone_shutdownMessage_stopsSubsystem() throws Exception {
        DatagramSocket schedulerSocket = new DatagramSocket(0);
        DatagramSocket droneSocket = new DatagramSocket(0);

        try {
            schedulerSocket.setSoTimeout(SOCKET_TIMEOUT_MS);

            UdpTransport schedulerTransport = new UdpTransport(schedulerSocket, new MessageCodec());
            UdpTransport droneTransport = new UdpTransport(droneSocket, new MessageCodec());
            TransportAddress schedulerAddress = addressFor(schedulerSocket);
            TransportAddress droneAddress = addressFor(droneSocket);
            File zonesFile = makeZonesFile();

            DroneSubsystem drone = new DroneSubsystem(droneTransport, zonesFile, schedulerAddress, "DRONE-TEST", 0.0);
            Thread droneThread = new Thread(drone, "DroneTestThread");
            droneThread.start();

            schedulerTransport.receive();
            schedulerTransport.send(droneAddress,
                    new Message(MessageType.SHUTDOWN, "DRONE-TEST", "SCHEDULER", (FireEvent) null));

            droneThread.join(1000);
            assertFalse(droneThread.isAlive(), "Drone thread should terminate after SHUTDOWN");
        } finally {
            schedulerSocket.close();
            droneSocket.close();
        }
    }

    private ReceivedMessage receiveUntilType(UdpTransport transport, MessageType expectedType, int maxMessages) throws Exception {
        for (int i = 0; i < maxMessages; i++) {
            ReceivedMessage received = transport.receive();
            if (received.message.type == expectedType) {
                return received;
            }
        }
        fail("Did not receive message type " + expectedType);
        return null;
    }

    private ReceivedMessage receiveDroneStatus(UdpTransport transport, DroneOperationState expectedState,
                                               int expectedZone, int maxMessages) throws Exception {
        for (int i = 0; i < maxMessages; i++) {
            ReceivedMessage received = transport.receive();
            if (received.message.type == MessageType.DRONE_STATUS
                    && received.message.droneStatus != null
                    && received.message.droneStatus.state == expectedState
                    && received.message.droneStatus.currentZoneId == expectedZone) {
                return received;
            }
        }
        fail("Did not receive DRONE_STATUS " + expectedState + " at zone " + expectedZone);
        return null;
    }

    private File makeZonesFile() throws Exception {
        File zoneFile = File.createTempFile("zones_fast", ".csv");
        zoneFile.deleteOnExit();
        try (FileWriter writer = new FileWriter(zoneFile)) {
            writer.write("Zone ID,Zone Start,Zone End\n");
            writer.write("1,(50;49),(52;51)\n");
            writer.write("2,(52;49),(54;51)\n");
            writer.write("3,(54;49),(56;51)\n");
        }
        return zoneFile;
    }

    private TransportAddress addressFor(DatagramSocket socket) throws Exception {
        return new TransportAddress(InetAddress.getByName("127.0.0.1"), socket.getLocalPort());
    }

    private void stopThread(Thread thread) throws Exception {
        thread.interrupt();
        thread.join(1000);
        assertFalse(thread.isAlive(), "Thread should terminate");
    }

    @AfterEach
    public void afterEachTest(TestInfo info) {
        System.out.println("[TEST FINISHED] " + info.getDisplayName());
    }
}
