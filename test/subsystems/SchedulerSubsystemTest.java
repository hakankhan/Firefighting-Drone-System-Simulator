package subsystems;

import metrics.SimulationMetricsSnapshot;
import model.DroneOperationState;
import model.DroneStatusReport;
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

            ReceivedMessage assignment = receiveUntilType(droneTransport, MessageType.ASSIGN, 5);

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

            ReceivedMessage assignment = receiveUntilType(droneTransport, MessageType.ASSIGN, 5);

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

            ReceivedMessage assignment = receiveUntilType(freshDroneTransport, MessageType.ASSIGN, 5);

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
            ReceivedMessage assignment = receiveUntilType(droneTransport, MessageType.ASSIGN, 5);
            assertEquals(MessageType.ASSIGN, assignment.message.type);
            droneTransport.send(schedulerAddress, assignAckMessage("DRONE-1", "FIRE-1"));
            droneTransport.send(schedulerAddress, fireCompleteMessage("DRONE-1", "FIRE-1", 1, Severity.Low));

            ReceivedMessage forwarded = receiveUntilType(fireTransport, MessageType.COMPLETE, 5);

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

            ReceivedMessage assignment = receiveUntilType(droneTransport, MessageType.ASSIGN, 5);
            assertEquals(MessageType.ASSIGN, assignment.message.type);
            droneTransport.send(schedulerAddress, assignAckMessage("DRONE-1", "FIRE-1"));

            droneTransport.send(schedulerAddress, fireCompleteMessage("DRONE-1", "FIRE-1", 1, Severity.Low));

            ReceivedMessage forwarded = receiveUntilType(fireTransport, MessageType.COMPLETE, 5);
            assertEquals(MessageType.COMPLETE, forwarded.message.type);

            ReceivedMessage recall = receiveUntilType(droneTransport, MessageType.RETURN_TO_BASE, 5);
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
            ReceivedMessage assignment = receiveUntilType(droneTransport, MessageType.ASSIGN, 5);
            assertEquals(MessageType.ASSIGN, assignment.message.type);
            droneTransport.send(schedulerAddress, assignAckMessage("DRONE-1", "FIRE-1"));
            droneTransport.send(schedulerAddress,
                    enRouteStatusMessage("DRONE-1", 1, 3, "FIRE-1", Severity.Moderate, 0));
            Thread.sleep(50);

            fireTransport.send(schedulerAddress, fireEventMessage("FIRE-2", 2, Severity.Moderate));
            ReceivedMessage reroute = receiveUntilType(droneTransport, MessageType.REROUTE, 5);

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

            ReceivedMessage firstAssign = receiveUntilType(droneTransport, MessageType.ASSIGN, 5);
            assertEquals(MessageType.ASSIGN, firstAssign.message.type);

            ReceivedMessage retryAssign = receiveUntilType(droneTransport, MessageType.ASSIGN, 5);
            assertEquals(MessageType.ASSIGN, retryAssign.message.type);
            assertEquals("FIRE-1", retryAssign.message.correlationId);

            ReceivedMessage reassigned = receiveUntilType(backupDroneTransport, MessageType.ASSIGN, 5);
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

    @Test
    public void scheduler_treatsOnlyFireDetectedEventsAsFireState() {
        FireEvent fireDetected = new FireEvent("FIRE-1", "14:03:15", 1, EventType.FIRE_DETECTED, Severity.Low);
        FireEvent droneRequest = new FireEvent("REQ-1", "14:05:00", 2, EventType.DRONE_REQUEST, Severity.None);

        assertTrue(SchedulerSubsystem.affectsFireState(fireDetected));
        assertFalse(SchedulerSubsystem.affectsFireState(droneRequest));
    }

    @Test
    public void scheduler_injectsCorruptedMessageFaultIntoEligibleDrone() throws Exception {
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
            fireTransport.send(schedulerAddress, fireEventMessage("FIRE-1", 3, Severity.Low));

            ReceivedMessage assignment = receiveUntilType(droneTransport, MessageType.ASSIGN, 5);
            assertEquals("FIRE-1", assignment.message.correlationId);

            droneTransport.send(schedulerAddress, assignAckMessage("DRONE-1", "FIRE-1"));
            droneTransport.send(schedulerAddress,
                    enRouteStatusMessage("DRONE-1", 1, 3, "FIRE-1", Severity.Low, 0));
            Thread.sleep(50);
            fireTransport.send(schedulerAddress, fireEventMessage(
                    "REQ-CORRUPTED",
                    2,
                    Severity.None,
                    EventType.DRONE_REQUEST,
                    FaultType.CORRUPTED_MESSAGE
            ));

            ReceivedMessage faultInject = receiveUntilType(droneTransport, MessageType.FAULT_INJECT, 5);
            assertEquals("REQ-CORRUPTED", faultInject.message.correlationId);
            assertNotNull(faultInject.message.fireEvent);
            assertEquals(FaultType.CORRUPTED_MESSAGE, faultInject.message.fireEvent.faultType);

            stopScheduler(schedulerThread, schedulerTransport);
        } finally {
            schedulerSocket.close();
            droneSocket.close();
            fireSocket.close();
        }
    }

    @Test
    public void scheduler_reassignsFireImmediatelyWhenDroneGetsStuckMidFlight() throws Exception {
        DatagramSocket schedulerSocket = new DatagramSocket(0);
        DatagramSocket stuckDroneSocket = new DatagramSocket(0);
        DatagramSocket backupDroneSocket = new DatagramSocket(0);
        DatagramSocket fireSocket = new DatagramSocket(0);

        try {
            schedulerSocket.setSoTimeout(SOCKET_TIMEOUT_MS);
            stuckDroneSocket.setSoTimeout(SOCKET_TIMEOUT_MS);
            backupDroneSocket.setSoTimeout(SOCKET_TIMEOUT_MS);
            fireSocket.setSoTimeout(SOCKET_TIMEOUT_MS);

            UdpTransport schedulerTransport = new UdpTransport(schedulerSocket, new MessageCodec());
            UdpTransport stuckDroneTransport = new UdpTransport(stuckDroneSocket, new MessageCodec());
            UdpTransport backupDroneTransport = new UdpTransport(backupDroneSocket, new MessageCodec());
            UdpTransport fireTransport = new UdpTransport(fireSocket, new MessageCodec());
            TransportAddress schedulerAddress = addressFor(schedulerSocket);

            SchedulerSubsystem scheduler = new SchedulerSubsystem(schedulerTransport, makeZonesFile(), null, ASSIGN_ACK_TIMEOUT_MS);
            Thread schedulerThread = startScheduler(scheduler);

            stuckDroneTransport.send(schedulerAddress, idleStatusMessage("DRONE-1", 0, 0));
            backupDroneTransport.send(schedulerAddress, idleStatusMessage("DRONE-2", 0, 0));
            fireTransport.send(schedulerAddress,
                    fireEventMessage("FIRE-STUCK", 1, Severity.Low, EventType.FIRE_DETECTED, FaultType.DRONE_STUCK_MID_FLIGHT));

            ReceivedMessage firstAssign = receiveUntilType(stuckDroneTransport, MessageType.ASSIGN, 5);
            assertEquals(MessageType.ASSIGN, firstAssign.message.type);
            stuckDroneTransport.send(schedulerAddress, assignAckMessage("DRONE-1", "FIRE-STUCK"));
            stuckDroneTransport.send(schedulerAddress,
                    new Message(
                            MessageType.DRONE_STATUS,
                            "DRONE-1",
                            "DRONE-1",
                            new DroneStatusReport("DRONE-1", DroneOperationState.STUCK, 1, 1, 10.0, 5.0,
                                    "FIRE-STUCK", Severity.Low, 0, 0)
                    ));

            ReceivedMessage reassigned = receiveUntilType(backupDroneTransport, MessageType.ASSIGN, 5);
            assertEquals(MessageType.ASSIGN, reassigned.message.type);
            assertEquals("FIRE-STUCK", reassigned.message.correlationId);

            stopScheduler(schedulerThread, schedulerTransport);
        } finally {
            schedulerSocket.close();
            stuckDroneSocket.close();
            backupDroneSocket.close();
            fireSocket.close();
        }
    }

    @Test
    public void scheduler_tracksAverageAndMaximumResponseTimeFromFirstArrivalOnly() throws Exception {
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
            fireTransport.send(schedulerAddress, fireEventMessage("FIRE-1", "14:03:15", 1, Severity.Low));
            ReceivedMessage firstAssignment = receiveUntilType(droneTransport, MessageType.ASSIGN, 5);
            assertEquals("FIRE-1", firstAssignment.message.correlationId);
            droneTransport.send(schedulerAddress, assignAckMessage("DRONE-1", "FIRE-1"));
            Thread.sleep(70);
            droneTransport.send(schedulerAddress, droneArrivedMessage("DRONE-1", "FIRE-1"));
            Thread.sleep(90);
            droneTransport.send(schedulerAddress, droneArrivedMessage("DRONE-1", "FIRE-1"));
            droneTransport.send(schedulerAddress, idleStatusMessage("DRONE-1", 1, 1));

            fireTransport.send(schedulerAddress, fireEventMessage("FIRE-2", "14:03:15", 2, Severity.Low));
            ReceivedMessage secondAssignment = receiveUntilType(droneTransport, MessageType.ASSIGN, 5);
            assertEquals("FIRE-2", secondAssignment.message.correlationId);
            droneTransport.send(schedulerAddress, assignAckMessage("DRONE-1", "FIRE-2"));
            Thread.sleep(140);
            droneTransport.send(schedulerAddress, droneArrivedMessage("DRONE-1", "FIRE-2"));
            Thread.sleep(40);

            SimulationMetricsSnapshot snapshot = scheduler.getSimulationMetricsSnapshot();
            assertNotNull(snapshot.getAverageEventResponseSeconds());
            assertNotNull(snapshot.getMaximumEventResponseSeconds());
            assertTrue(snapshot.getAverageEventResponseSeconds() >= 0.09
                    && snapshot.getAverageEventResponseSeconds() <= 0.13);
            assertTrue(snapshot.getMaximumEventResponseSeconds() >= 0.13
                    && snapshot.getMaximumEventResponseSeconds() <= 0.18);

            stopScheduler(schedulerThread, schedulerTransport);
        } finally {
            schedulerSocket.close();
            droneSocket.close();
            fireSocket.close();
        }
    }

    @Test
    public void scheduler_tracksAverageAndMaximumCompletionTime() throws Exception {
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
            fireTransport.send(schedulerAddress, fireEventMessage("FIRE-1", "14:03:15", 1, Severity.Low));
            ReceivedMessage firstAssignment = receiveUntilType(droneTransport, MessageType.ASSIGN, 5);
            assertEquals("FIRE-1", firstAssignment.message.correlationId);
            droneTransport.send(schedulerAddress, assignAckMessage("DRONE-1", "FIRE-1"));
            Thread.sleep(90);
            droneTransport.send(schedulerAddress,
                    enRouteStatusMessage("DRONE-1", 0, 1, "FIRE-1", Severity.Low, 0));
            droneTransport.send(schedulerAddress, fireCompleteMessage("DRONE-1", "FIRE-1", "14:03:15", 1, Severity.Low));
            fireTransport.send(schedulerAddress, fireEventMessage("FIRE-2", "14:03:15", 2, Severity.Low));
            droneTransport.send(schedulerAddress, idleStatusMessage("DRONE-1", 0, 1));
            ReceivedMessage secondAssignment = receiveUntilType(droneTransport, MessageType.ASSIGN, 5);
            assertEquals("FIRE-2", secondAssignment.message.correlationId);
            droneTransport.send(schedulerAddress, assignAckMessage("DRONE-1", "FIRE-2"));
            Thread.sleep(150);
            droneTransport.send(schedulerAddress, fireCompleteMessage("DRONE-1", "FIRE-2", "14:03:16", 2, Severity.Low));
            Thread.sleep(40);

            SimulationMetricsSnapshot snapshot = scheduler.getSimulationMetricsSnapshot();
            assertNotNull(snapshot.getAverageEventCompletionSeconds());
            assertNotNull(snapshot.getMaximumEventCompletionSeconds());
            assertTrue(snapshot.getAverageEventCompletionSeconds() >= 0.10
                    && snapshot.getAverageEventCompletionSeconds() <= 0.14);
            assertTrue(snapshot.getMaximumEventCompletionSeconds() >= 0.14
                    && snapshot.getMaximumEventCompletionSeconds() <= 0.18);

            stopScheduler(schedulerThread, schedulerTransport);
        } finally {
            schedulerSocket.close();
            droneSocket.close();
            fireSocket.close();
        }
    }

    @Test
    public void scheduler_tracksDroneUtilizationFromObservedStates() throws Exception {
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

            fireTransport.send(schedulerAddress, fireEventMessage("FIRE-1", "14:03:15", 1, Severity.Low));
            droneTransport.send(schedulerAddress, idleStatusMessage("DRONE-1", 0, 0));
            receiveUntilType(droneTransport, MessageType.ASSIGN, 5);
            Thread.sleep(60);
            droneTransport.send(schedulerAddress, enRouteStatusMessage("DRONE-1", 0, 1, "FIRE-1", Severity.Low, 0));
            Thread.sleep(110);
            droneTransport.send(schedulerAddress, idleStatusMessage("DRONE-1", 1, 0));
            Thread.sleep(40);

            SimulationMetricsSnapshot snapshot = scheduler.getSimulationMetricsSnapshot();
            Double utilization = snapshot.getDroneUtilizationPercentages().get("DRONE-1");
            assertNotNull(utilization);
            assertTrue(utilization >= 55.0 && utilization <= 75.0);

            stopScheduler(schedulerThread, schedulerTransport);
        } finally {
            schedulerSocket.close();
            droneSocket.close();
            fireSocket.close();
        }
    }

    @Test
    public void scheduler_ignoresNonFireEventsInTimingMetrics() throws Exception {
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

            fireTransport.send(schedulerAddress, fireEventMessage(
                    "REQ-1", "14:03:15", 1, Severity.None, EventType.DRONE_REQUEST, FaultType.NONE));
            Thread.sleep(50);
            droneTransport.send(schedulerAddress, droneArrivedMessage("DRONE-1", "REQ-1"));
            droneTransport.send(schedulerAddress, fireCompleteMessage("DRONE-1", "REQ-1", "14:03:15", 1, Severity.None));
            Thread.sleep(40);

            SimulationMetricsSnapshot snapshot = scheduler.getSimulationMetricsSnapshot();
            assertNull(snapshot.getAverageEventResponseSeconds());
            assertNull(snapshot.getMaximumEventResponseSeconds());
            assertNull(snapshot.getAverageEventCompletionSeconds());
            assertNull(snapshot.getMaximumEventCompletionSeconds());

            stopScheduler(schedulerThread, schedulerTransport);
        } finally {
            schedulerSocket.close();
            droneSocket.close();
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
                new DroneStatusReport(droneId, DroneOperationState.IDLE, currentZone, currentZone,
                        currentZone == 0 ? 50.0 : currentZone * 10.0, 5.0, null, null, 0, completedCount)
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
                        currentZone * 10.0,
                        5.0,
                        assignmentId,
                        severity,
                        0,
                        completedCount
                )
        );
    }

    private Message fireEventMessage(String fireId, int zoneId, Severity severity) {
        return fireEventMessage(fireId, "14:03:15", zoneId, severity, EventType.FIRE_DETECTED, FaultType.NONE);
    }

    private Message fireEventMessage(String fireId, String time, int zoneId, Severity severity) {
        return fireEventMessage(fireId, time, zoneId, severity, EventType.FIRE_DETECTED, FaultType.NONE);
    }

    private Message fireEventMessage(String fireId, int zoneId, Severity severity, EventType eventType, FaultType faultType) {
        return fireEventMessage(fireId, "14:03:15", zoneId, severity, eventType, faultType);
    }

    private Message fireEventMessage(String fireId, String time, int zoneId, Severity severity,
                                     EventType eventType, FaultType faultType) {
        return new Message(
                MessageType.FIRE_EVENT,
                fireId,
                "FIRE",
                new FireEvent(fireId, time, zoneId, eventType, severity, faultType)
        );
    }

    private Message fireCompleteMessage(String droneId, String fireId, int zoneId, Severity severity) {
        return fireCompleteMessage(droneId, fireId, "14:03:15", zoneId, severity);
    }

    private Message fireCompleteMessage(String droneId, String fireId, String time, int zoneId, Severity severity) {
        return new Message(
                MessageType.COMPLETE,
                fireId,
                droneId,
                new FireEvent(fireId, time, zoneId, EventType.FIRE_DETECTED, severity)
        );
    }

    private Message assignAckMessage(String droneId, String fireId) {
        return new Message(MessageType.ASSIGN_ACK, fireId, droneId, (FireEvent) null);
    }

    private Message droneArrivedMessage(String droneId, String fireId) {
        return new Message(MessageType.DRONE_ARRIVED, fireId, droneId, (FireEvent) null);
    }

    private ReceivedMessage receiveUntilType(UdpTransport transport, MessageType expectedType, int maxMessages) throws Exception {
        for (int i = 0; i < maxMessages; i++) {
            ReceivedMessage received = transport.receive();
            if (received.message != null && received.message.type == expectedType) {
                return received;
            }
        }
        fail("Did not receive message type " + expectedType);
        return null;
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
        thread.interrupt();
        schedulerTransport.close();
        thread.join(1000);
        assertFalse(thread.isAlive(), "Scheduler thread should terminate");
    }

    @AfterEach
    public void afterEachTest(TestInfo info) {
        System.out.println("[TEST FINISHED] " + info.getDisplayName());
    }
}
