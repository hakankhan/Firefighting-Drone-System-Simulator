package transport;

import model.DroneOperationState;
import model.DroneStatusReport;
import model.EventType;
import model.FaultType;
import model.FireEvent;
import model.Message;
import model.MessageType;
import model.Severity;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

public class MessageCodecTest {
    private final MessageCodec codec = new MessageCodec();

    @Test
    public void encodeDecode_fireEventMessage_roundTrips() {
        FireEvent fireEvent = new FireEvent(
                "FIRE-1",
                "14:03:15",
                1,
                EventType.FIRE_DETECTED,
                Severity.High,
                FaultType.NOZZLE_JAMMED
        );
        Message original = new Message(MessageType.ASSIGNMENT, fireEvent.id, "SCHEDULER", fireEvent);

        Message decoded = codec.decode(codec.encode(original));

        assertEquals(MessageType.ASSIGNMENT, decoded.type);
        assertEquals("SCHEDULER", decoded.senderId);
        assertNotNull(decoded.fireEvent);
        assertEquals("FIRE-1", decoded.fireEvent.id);
        assertEquals(1, decoded.fireEvent.zoneId);
        assertEquals(Severity.High, decoded.fireEvent.severity);
        assertEquals(FaultType.NOZZLE_JAMMED, decoded.fireEvent.faultType);
    }

    @Test
    public void encodeDecode_droneStatusMessage_roundTrips() {
        DroneStatusReport report = new DroneStatusReport(
                "DRONE-6001",
                DroneOperationState.EN_ROUTE,
                1,
                3,
                12.5,
                9.25,
                "FIRE-9",
                Severity.Moderate,
                2,
                0
        );
        Message original = new Message(MessageType.DRONE_STATUS, "DRONE-6001", "DRONE-6001", report);

        Message decoded = codec.decode(codec.encode(original));

        assertEquals(MessageType.DRONE_STATUS, decoded.type);
        assertNotNull(decoded.droneStatus);
        assertEquals("DRONE-6001", decoded.droneStatus.droneId);
        assertEquals(DroneOperationState.EN_ROUTE, decoded.droneStatus.state);
        assertEquals(3, decoded.droneStatus.targetZoneId);
        assertEquals(12.5, decoded.droneStatus.posX);
        assertEquals(9.25, decoded.droneStatus.posY);
        assertEquals("FIRE-9", decoded.droneStatus.currentAssignmentId);
        assertEquals(Severity.Moderate, decoded.droneStatus.currentAssignmentSeverity);
        assertEquals(2.0, decoded.droneStatus.currentAssignmentRequiredLitres);
        assertEquals(0, decoded.droneStatus.completedCount);
    }

    @Test
    public void encodeDecode_nonePayloadMessage_roundTrips() {
        Message original = new Message(MessageType.NO_TASK, "none", "SCHEDULER", (FireEvent) null);

        Message decoded = codec.decode(codec.encode(original));

        assertEquals(MessageType.NO_TASK, decoded.type);
        assertEquals("SCHEDULER", decoded.senderId);
        assertNull(decoded.fireEvent);
        assertNull(decoded.droneStatus);
    }

    @Test
    public void encodeDecode_assignAck_roundTrips() {
        Message original = new Message(MessageType.ASSIGN_ACK, "FIRE-7", "DRONE-2", (FireEvent) null);

        Message decoded = codec.decode(codec.encode(original));

        assertEquals(MessageType.ASSIGN_ACK, decoded.type);
        assertEquals("FIRE-7", decoded.correlationId);
        assertEquals("DRONE-2", decoded.senderId);
        assertNull(decoded.fireEvent);
        assertNull(decoded.droneStatus);
    }

    @Test
    public void decode_invalidPayloadType_throwsIllegalArgumentException() {
        Message decoded = codec.decode("ASSIGNMENT|c1|SCHEDULER|UNKNOWN|bad");

        assertNull(decoded);
    }

    @Test
    public void decode_invalidFieldCount_returnsNull() {
        Message decoded = codec.decode("DRONE_STATUS|c1|DRONE-1|DRONE_STATUS|DRONE-1");

        assertNull(decoded);
    }

    @Test
    public void encode_assignWithCorruptedMessageFault_producesInvalidPayloadOnce() {
        FireEvent fireEvent = new FireEvent(
                "FIRE-C",
                "14:03:15",
                1,
                EventType.FIRE_DETECTED,
                Severity.Low,
                FaultType.CORRUPTED_MESSAGE
        );

        String first = codec.encode(new Message(MessageType.ASSIGN, fireEvent.id, "SCHEDULER", fireEvent));
        String second = codec.encode(new Message(MessageType.ASSIGN, fireEvent.id, "SCHEDULER", fireEvent));

        assertNull(codec.decode(first));
        assertNotNull(codec.decode(second));
    }

    @Test
    public void message_withBothPayloads_throwsIllegalArgumentException() {
        FireEvent fireEvent = new FireEvent("FIRE-1", "14:03:15", 1, EventType.FIRE_DETECTED, Severity.Low);
        DroneStatusReport report = new DroneStatusReport(
                "DRONE-6001",
                DroneOperationState.IDLE,
                0,
                0,
                50.0,
                50.0,
                null,
                null,
                0,
                0
        );

        assertThrows(IllegalArgumentException.class,
                () -> new Message(MessageType.DRONE_STATUS, "DRONE-6001", "DRONE-6001", fireEvent, report, null));
    }
}
