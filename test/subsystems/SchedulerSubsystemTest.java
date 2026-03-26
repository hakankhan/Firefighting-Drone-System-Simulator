package subsystems;

import model.DroneOperationState;
import model.DroneStatusReport;
import model.EventType;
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

public class SchedulerSubsystemTest {
    private static final int SOCKET_TIMEOUT_MS = 1000;
    private static final int ASSIGN_ACK_TIMEOUT_MS = 150;

    @Test
    public void scheduler_registersDroneFromStatusMessage() throws Exception {
        DatagramSocket schedulerSocket = new DatagramSocket(0);
        DatagramSocket droneSocket = new DatagramSocket(0);
        DatagramSocket fireSocket = new DatagramSocket(0);

        try {
            schedulerSocket.setSoTimeout(SOCKET_TIMEOUT_MS);
            droneSocket.setSoTimeout(SOCKET_TIMEOUT_MS);
            fireSocket.setSoTimeout(SOCKET_TIMEOUT_MS);

            UdpTransport schedulerTransport = new UdpTransport(schedulerSocket, new MessageCodec());
            UdpTransport droneTransport = new UdpTransport(droneSocket, new MessageCodec());
            UdpTransport fireTransport = new UdpTransport(fireSocket, new MessageCodec());
            TransportAddress schedulerAddress = addressFor(schedulerSocket);

            SchedulerSubsystem scheduler = new SchedulerSubsystem(schedulerTransport, makeZonesFile(), null, ASSIGN_ACK_TIMEOUT_MS);
            Thread schedulerThread = startScheduler(scheduler);

            droneTransport.send(schedulerAddress, idleStatusMessage("DRONE-1", 0, 0));
            fireTransport.send(schedulerAddress, fireEventMessage("FIRE-1", 1, Severity.Low));

            ReceivedMessage assignment = droneTransport.receive();

            assertEquals(MessageType.ASSIGN, assignment.message.type);
            assertEquals("FIRE-1", assignment.message.correlationId);

            stopScheduler(schedulerThread, schedulerTransport);
        } finally {
            schedulerSocket.close();
            droneSocket.close();
            fireSocket.close();
        }
    }

    @Test
    public void scheduler_dispatchesFireEventToIdleDrone() throws Exception {
        DatagramSocket schedulerSocket = new DatagramSocket(0);
        DatagramSocket droneSocket = new DatagramSocket(0);
        DatagramSocket fireSocket = new DatagramSocket(0);

        try {
            schedulerSocket.setSoTimeout(SOCKET_TIMEOUT_MS);
            droneSocket.setSoTimeout(SOCKET_TIMEOUT_MS);
            fireSocket.setSoTimeout(SOCKET_TIMEOUT_MS);

            UdpTransport schedulerTransport = new UdpTransport(schedulerSocket, new MessageCodec());
            UdpTransport droneTransport = new UdpTransport(droneSocket, new MessageCodec());
            UdpTransport fireTransport = new UdpTransport(fireSocket, new MessageCodec());
            TransportAddress schedulerAddress = addressFor(schedulerSocket);

            SchedulerSubsystem scheduler = new SchedulerSubsystem(schedulerTransport, makeZonesFile(), null, ASSIGN_ACK_TIMEOUT_MS);
            Thread schedulerThread = startScheduler(scheduler);

            droneTransport.send(schedulerAddress, idleStatusMessage("DRONE-1", 0, 0));
            fireTransport.send(schedulerAddress, fireEventMessage("FIRE-1", 2, Severity.Low));

            ReceivedMessage assignment = droneTransport.receive();

            assertEquals(MessageType.ASSIGN, assignment.message.type);
            assertEquals("FIRE-1", assignment.message.correlationId);

            stopScheduler(schedulerThread, schedulerTransport);
        } finally {
            schedulerSocket.close();
            droneSocket.close();
            fireSocket.close();
        }
    }

    @Test
    public void scheduler_prefersDroneWithLowerCompletedCount() throws Exception {
        DatagramSocket schedulerSocket = new DatagramSocket(0);
        DatagramSocket busyDroneSocket = new DatagramSocket(0);
        DatagramSocket freshDroneSocket = new DatagramSocket(0);
        DatagramSocket fireSocket = new DatagramSocket(0);

        try {
            schedulerSocket.setSoTimeout(SOCKET_TIMEOUT_MS);
            busyDroneSocket.setSoTimeout(SOCKET_TIMEOUT_MS);
            freshDroneSocket.setSoTimeout(SOCKET_TIMEOUT_MS);
            fireSocket.setSoTimeout(SOCKET_TIMEOUT_MS);

            UdpTransport schedulerTransport = new UdpTransport(schedulerSocket, new MessageCodec());
            UdpTransport busyDroneTransport = new UdpTransport(busyDroneSocket, new MessageCodec());
            UdpTransport freshDroneTransport = new UdpTransport(freshDroneSocket, new MessageCodec());
            UdpTransport fireTransport = new UdpTransport(fireSocket, new MessageCodec());
            TransportAddress schedulerAddress = addressFor(schedulerSocket);

            SchedulerSubsystem scheduler = new SchedulerSubsystem(schedulerTransport, makeZonesFile(), null, ASSIGN_ACK_TIMEOUT_MS);
            Thread schedulerThread = startScheduler(scheduler);

            busyDroneTransport.send(schedulerAddress, idleStatusMessage("DRONE-1", 0, 4));
            freshDroneTransport.send(schedulerAddress, idleStatusMessage("DRONE-2", 0, 1));
            fireTransport.send(schedulerAddress, fireEventMessage("FIRE-1", 1, Severity.Low));

            ReceivedMessage assignment = freshDroneTransport.receive();

            assertEquals(MessageType.ASSIGN, assignment.message.type);
            assertEquals("FIRE-1", assignment.message.correlationId);
            freshDroneTransport.send(schedulerAddress, assignAckMessage("DRONE-2", "FIRE-1"));
            assertThrows(SocketTimeoutException.class, busyDroneTransport::receive);

            stopScheduler(schedulerThread, schedulerTransport);
        } finally {
            schedulerSocket.close();
            busyDroneSocket.close();
            freshDroneSocket.close();
            fireSocket.close();
        }
    }

    @Test
    public void scheduler_forwardsCompleteToFireSubsystem() throws Exception {
        DatagramSocket schedulerSocket = new DatagramSocket(0);
        DatagramSocket droneSocket = new DatagramSocket(0);
        DatagramSocket fireSocket = new DatagramSocket(0);

        try {
            schedulerSocket.setSoTimeout(SOCKET_TIMEOUT_MS);
            droneSocket.setSoTimeout(SOCKET_TIMEOUT_MS);
            fireSocket.setSoTimeout(SOCKET_TIMEOUT_MS);

            UdpTransport schedulerTransport = new UdpTransport(schedulerSocket, new MessageCodec());
            UdpTransport droneTransport = new UdpTransport(droneSocket, new MessageCodec());
            UdpTransport fireTransport = new UdpTransport(fireSocket, new MessageCodec());
            TransportAddress schedulerAddress = addressFor(schedulerSocket);

            SchedulerSubsystem scheduler = new SchedulerSubsystem(schedulerTransport, makeZonesFile(), null, ASSIGN_ACK_TIMEOUT_MS);
            Thread schedulerThread = startScheduler(scheduler);

            droneTransport.send(schedulerAddress, idleStatusMessage("DRONE-1", 0, 0));
            fireTransport.send(schedulerAddress, fireEventMessage("FIRE-1", 1, Severity.Low));
            ReceivedMessage assignment = droneTransport.receive();
            assertEquals(MessageType.ASSIGN, assignment.message.type);
            droneTransport.send(schedulerAddress, assignAckMessage("DRONE-1", "FIRE-1"));
            droneTransport.send(schedulerAddress, fireCompleteMessage("DRONE-1", "FIRE-1", 1, Severity.Low));

            ReceivedMessage forwarded = fireTransport.receive();

            assertEquals(MessageType.COMPLETE, forwarded.message.type);
            assertEquals("FIRE-1", forwarded.message.correlationId);

            stopScheduler(schedulerThread, schedulerTransport);
        } finally {
            schedulerSocket.close();
            droneSocket.close();
            fireSocket.close();
        }
    }

    @Test
    public void scheduler_recallsDronesWhenNoWorkRemains() throws Exception {
        DatagramSocket schedulerSocket = new DatagramSocket(0);
        DatagramSocket droneSocket = new DatagramSocket(0);
        DatagramSocket fireSocket = new DatagramSocket(0);

        try {
            schedulerSocket.setSoTimeout(SOCKET_TIMEOUT_MS);
            droneSocket.setSoTimeout(SOCKET_TIMEOUT_MS);
            fireSocket.setSoTimeout(SOCKET_TIMEOUT_MS);

            UdpTransport schedulerTransport = new UdpTransport(schedulerSocket, new MessageCodec());
            UdpTransport droneTransport = new UdpTransport(droneSocket, new MessageCodec());
            UdpTransport fireTransport = new UdpTransport(fireSocket, new MessageCodec());
            TransportAddress schedulerAddress = addressFor(schedulerSocket);

            SchedulerSubsystem scheduler = new SchedulerSubsystem(schedulerTransport, makeZonesFile(), null, ASSIGN_ACK_TIMEOUT_MS);
            Thread schedulerThread = startScheduler(scheduler);

            droneTransport.send(schedulerAddress, idleStatusMessage("DRONE-1", 2, 0));
            fireTransport.send(schedulerAddress, fireEventMessage("FIRE-1", 1, Severity.Low));

            ReceivedMessage assignment = droneTransport.receive();
            assertEquals(MessageType.ASSIGN, assignment.message.type);
            droneTransport.send(schedulerAddress, assignAckMessage("DRONE-1", "FIRE-1"));

            droneTransport.send(schedulerAddress, fireCompleteMessage("DRONE-1", "FIRE-1", 1, Severity.Low));

            ReceivedMessage forwarded = fireTransport.receive();
            assertEquals(MessageType.COMPLETE, forwarded.message.type);

            ReceivedMessage recall = droneTransport.receive();
            assertEquals(MessageType.RETURN_TO_BASE, recall.message.type);

            stopScheduler(schedulerThread, schedulerTransport);
        } finally {
            schedulerSocket.close();
            droneSocket.close();
            fireSocket.close();
        }
    }

    @Test
    public void scheduler_reroutesEnRouteDroneForSameSeverityPassThroughEvent() throws Exception {
        DatagramSocket schedulerSocket = new DatagramSocket(0);
        DatagramSocket droneSocket = new DatagramSocket(0);
        DatagramSocket fireSocket = new DatagramSocket(0);

        try {
            schedulerSocket.setSoTimeout(SOCKET_TIMEOUT_MS);
            droneSocket.setSoTimeout(SOCKET_TIMEOUT_MS);
            fireSocket.setSoTimeout(SOCKET_TIMEOUT_MS);

            UdpTransport schedulerTransport = new UdpTransport(schedulerSocket, new MessageCodec());
            UdpTransport droneTransport = new UdpTransport(droneSocket, new MessageCodec());
            UdpTransport fireTransport = new UdpTransport(fireSocket, new MessageCodec());
            TransportAddress schedulerAddress = addressFor(schedulerSocket);

            SchedulerSubsystem scheduler = new SchedulerSubsystem(schedulerTransport, makeZonesFile(), null, ASSIGN_ACK_TIMEOUT_MS);
            Thread schedulerThread = startScheduler(scheduler);

            droneTransport.send(schedulerAddress, idleStatusMessage("DRONE-1", 0, 0));
            fireTransport.send(schedulerAddress, fireEventMessage("FIRE-1", 3, Severity.Moderate));
            ReceivedMessage assignment = droneTransport.receive();
            assertEquals(MessageType.ASSIGN, assignment.message.type);
            droneTransport.send(schedulerAddress, assignAckMessage("DRONE-1", "FIRE-1"));
            droneTransport.send(schedulerAddress,
                    enRouteStatusMessage("DRONE-1", 1, 3, "FIRE-1", Severity.Moderate, 0));

            fireTransport.send(schedulerAddress, fireEventMessage("FIRE-2", 2, Severity.Moderate));
            ReceivedMessage reroute = droneTransport.receive();

            assertEquals(MessageType.REROUTE, reroute.message.type);
            assertEquals("FIRE-2", reroute.message.correlationId);

            stopScheduler(schedulerThread, schedulerTransport);
        } finally {
            schedulerSocket.close();
            droneSocket.close();
            fireSocket.close();
        }
    }

    @Test
    public void scheduler_retriesAssignOnceBeforeMarkingDroneUnreachable() throws Exception {
        DatagramSocket schedulerSocket = new DatagramSocket(0);
        DatagramSocket droneSocket = new DatagramSocket(0);
        DatagramSocket backupDroneSocket = new DatagramSocket(0);
        DatagramSocket fireSocket = new DatagramSocket(0);

        try {
            schedulerSocket.setSoTimeout(SOCKET_TIMEOUT_MS);
            droneSocket.setSoTimeout(SOCKET_TIMEOUT_MS);
            backupDroneSocket.setSoTimeout(SOCKET_TIMEOUT_MS);
            fireSocket.setSoTimeout(SOCKET_TIMEOUT_MS);

            UdpTransport schedulerTransport = new UdpTransport(schedulerSocket, new MessageCodec());
            UdpTransport droneTransport = new UdpTransport(droneSocket, new MessageCodec());
            UdpTransport backupDroneTransport = new UdpTransport(backupDroneSocket, new MessageCodec());
            UdpTransport fireTransport = new UdpTransport(fireSocket, new MessageCodec());
            TransportAddress schedulerAddress = addressFor(schedulerSocket);

            SchedulerSubsystem scheduler = new SchedulerSubsystem(schedulerTransport, makeZonesFile(), null, ASSIGN_ACK_TIMEOUT_MS);
            Thread schedulerThread = startScheduler(scheduler);

            droneTransport.send(schedulerAddress, idleStatusMessage("DRONE-1", 0, 0));
            backupDroneTransport.send(schedulerAddress, idleStatusMessage("DRONE-2", 0, 0));
            fireTransport.send(schedulerAddress, fireEventMessage("FIRE-1", 1, Severity.Low));

            ReceivedMessage firstAssign = droneTransport.receive();
            assertEquals(MessageType.ASSIGN, firstAssign.message.type);

            ReceivedMessage retryAssign = droneTransport.receive();
            assertEquals(MessageType.ASSIGN, retryAssign.message.type);
            assertEquals("FIRE-1", retryAssign.message.correlationId);

            ReceivedMessage reassigned = backupDroneTransport.receive();
            assertEquals(MessageType.ASSIGN, reassigned.message.type);
            assertEquals("FIRE-1", reassigned.message.correlationId);

            stopScheduler(schedulerThread, schedulerTransport);
        } finally {
            schedulerSocket.close();
            droneSocket.close();
            backupDroneSocket.close();
            fireSocket.close();
        }
    }

    private Thread startScheduler(SchedulerSubsystem scheduler) {
        Thread thread = new Thread(scheduler, "SchedulerTestThread");
        thread.start();
        return thread;
    }

    private Message idleStatusMessage(String droneId, int currentZone, int completedCount) {
        return new Message(
                MessageType.DRONE_STATUS,
                droneId,
                droneId,
                new DroneStatusReport(droneId, DroneOperationState.IDLE, currentZone, currentZone, null, null, completedCount)
        );
    }

    private Message enRouteStatusMessage(String droneId, int currentZone, int targetZone, String assignmentId,
                                         Severity severity, int completedCount) {
        return new Message(
                MessageType.DRONE_STATUS,
                droneId,
                droneId,
                new DroneStatusReport(
                        droneId,
                        DroneOperationState.EN_ROUTE,
                        currentZone,
                        targetZone,
                        assignmentId,
                        severity,
                        completedCount
                )
        );
    }

    private Message fireEventMessage(String fireId, int zoneId, Severity severity) {
        return new Message(
                MessageType.FIRE_EVENT,
                fireId,
                "FIRE",
                new FireEvent(fireId, "14:03:15", zoneId, EventType.FIRE_DETECTED, severity)
        );
    }

    private Message fireCompleteMessage(String droneId, String fireId, int zoneId, Severity severity) {
        return new Message(
                MessageType.COMPLETE,
                fireId,
                droneId,
                new FireEvent(fireId, "14:03:15", zoneId, EventType.FIRE_DETECTED, severity)
        );
    }

    private Message assignAckMessage(String droneId, String fireId) {
        return new Message(MessageType.ASSIGN_ACK, fireId, droneId, (FireEvent) null);
    }

    private File makeZonesFile() throws Exception {
        File zoneFile = File.createTempFile("zones_test", ".csv");
        zoneFile.deleteOnExit();
        try (FileWriter writer = new FileWriter(zoneFile)) {
            writer.write("Zone ID,Zone Start,Zone End\n");
            writer.write("1,(0;0),(10;10)\n");
            writer.write("2,(10;0),(20;10)\n");
            writer.write("3,(20;0),(30;10)\n");
        }
        return zoneFile;
    }

    private TransportAddress addressFor(DatagramSocket socket) throws Exception {
        return new TransportAddress(InetAddress.getByName("127.0.0.1"), socket.getLocalPort());
    }

    private void stopScheduler(Thread thread, UdpTransport schedulerTransport) throws Exception {
        schedulerTransport.close();
        thread.join(1000);
        assertFalse(thread.isAlive(), "Scheduler thread should terminate");
    }

    @AfterEach
    public void afterEachTest(TestInfo info) {
        System.out.println("[TEST FINISHED] " + info.getDisplayName());
    }
}
