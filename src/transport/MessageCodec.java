package transport;

import model.DroneOperationState;
import model.DroneStatusReport;
import model.EventType;
import model.FaultType;
import model.FireEvent;
import model.Message;
import model.MessageType;
import model.Severity;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.HashSet;
import java.util.Set;

public class MessageCodec {
    private static final String PAYLOAD_NONE = "NONE";
    private static final String PAYLOAD_FIRE_EVENT = "FIRE_EVENT";
    private static final String PAYLOAD_DRONE_STATUS = "DRONE_STATUS";
    private static final String PAYLOAD_SPEED = "SPEED";
    private static final String NULL_VALUE = "null";
    private static final DateTimeFormatter LOG_TIME_FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS");
    private static final Set<String> CORRUPTED_ASSIGNMENTS_SENT = new HashSet<>();

    public String encode(Message message) {
        if (shouldCorruptAssign(message)) {
            return "CORRUPTED|ASSIGN|" + message.correlationId;
        }

        if (message.fireEvent == null) {
            if (message.speed != null) {
                return message.type + "|" + encodeNullable(message.correlationId) + "|"
                        + encodeNullable(message.senderId) + "|" + PAYLOAD_SPEED + "|" + message.speed;
            }
            if (message.droneStatus == null) {
                return message.type + "|" + message.correlationId + "|" + message.senderId + "|" + PAYLOAD_NONE;
            }

            DroneStatusReport s = message.droneStatus;
            return message.type + "|" + message.correlationId + "|" + message.senderId + "|" + PAYLOAD_DRONE_STATUS
                    + "|" + s.droneId + "|" + s.state + "|" + s.currentZoneId + "|" + s.targetZoneId + "|"
                    + s.posX + "|" + s.posY + "|"
                    + encodeNullable(s.currentAssignmentId) + "|"
                    + encodeNullable(s.currentAssignmentSeverity == null ? null : s.currentAssignmentSeverity.name())
                    + "|" + s.currentAssignmentRequiredLitres
                    + "|" + s.currentAgentLitres
                    + "|" + s.capacityLitres
                    + "|" + s.completedCount;
        }

        FireEvent e = message.fireEvent;
        return message.type + "|" + message.correlationId + "|" + message.senderId + "|" + PAYLOAD_FIRE_EVENT + "|"
                + e.id + "|" + e.time + "|" + e.zoneId + "|" + e.type + "|" + e.severity + "|" + e.faultType
                + "|" + e.requiredLitres;
    }

    public Message decode(String data) {
        try {
            String[] fields = data.split("\\|");

            if (fields.length == 4 && NULL_VALUE.equals(fields[3])) {
                MessageType messageType = MessageType.valueOf(fields[0]);
                String correlationId = fields[1];
                String senderId = fields[2];
                return new Message(messageType, correlationId, senderId, (FireEvent) null);
            }

            if ((fields.length == 8 || fields.length == 9)
                    && !PAYLOAD_NONE.equals(fields[3])
                    && !PAYLOAD_FIRE_EVENT.equals(fields[3])
                    && !PAYLOAD_DRONE_STATUS.equals(fields[3])) {
                MessageType messageType = MessageType.valueOf(fields[0]);
                String correlationId = fields[1];
                String senderId = fields[2];
                FireEvent fireEvent = new FireEvent(
                        fields[3],
                        fields[4],
                        Integer.parseInt(fields[5]),
                        EventType.valueOf(fields[6]),
                        Severity.valueOf(fields[7]),
                        fields.length == 9 ? FaultType.valueOf(fields[8]) : FaultType.NONE
                );
                return new Message(messageType, correlationId, senderId, fireEvent);
            }

            if (fields.length < 4) {
                throw new IllegalArgumentException("Invalid message format: expected at least 4 fields, got " + fields.length);
            }

            MessageType messageType = MessageType.valueOf(fields[0]);
            String correlationId = fields[1];
            String senderId = fields[2];
            String payloadType = fields[3];

            switch (payloadType) {
                case PAYLOAD_NONE -> {
                    if (fields.length != 4) {
                        throw new IllegalArgumentException("Invalid NONE payload message length: " + fields.length);
                    }
                    return new Message(messageType, correlationId, senderId, (FireEvent) null);
                }
                case PAYLOAD_FIRE_EVENT -> {
                    if (fields.length != 9 && fields.length != 10 && fields.length != 11) {
                        throw new IllegalArgumentException("Invalid FIRE_EVENT payload message length: " + fields.length);
                    }
                    FireEvent fireEvent = new FireEvent(
                            fields[4],
                            fields[5],
                            Integer.parseInt(fields[6]),
                            EventType.valueOf(fields[7]),
                            Severity.valueOf(fields[8]),
                            fields.length >= 10 ? FaultType.valueOf(fields[9]) : FaultType.NONE,
                            fields.length == 11 ? Double.parseDouble(fields[10]) : Severity.valueOf(fields[8]).litres
                    );
                    return new Message(messageType, correlationId, senderId, fireEvent);
                }
                case PAYLOAD_DRONE_STATUS -> {
                    if (fields.length != 13 && fields.length != 14 && fields.length != 16) {
                        throw new IllegalArgumentException("Invalid DRONE_STATUS payload message length: " + fields.length);
                    }
                    DroneStatusReport droneStatus;
                    if (fields.length == 16) {
                        droneStatus = new DroneStatusReport(
                                fields[4],
                                DroneOperationState.valueOf(fields[5]),
                                Integer.parseInt(fields[6]),
                                Integer.parseInt(fields[7]),
                                Double.parseDouble(fields[8]),
                                Double.parseDouble(fields[9]),
                                decodeNullable(fields[10]),
                                decodeNullableSeverity(fields[11]),
                                Double.parseDouble(fields[12]),
                                Double.parseDouble(fields[13]),
                                Double.parseDouble(fields[14]),
                                Integer.parseInt(fields[15])
                        );
                    } else {
                        droneStatus = new DroneStatusReport(
                                fields[4],
                                DroneOperationState.valueOf(fields[5]),
                                Integer.parseInt(fields[6]),
                                Integer.parseInt(fields[7]),
                                Double.parseDouble(fields[8]),
                                Double.parseDouble(fields[9]),
                                decodeNullable(fields[10]),
                                decodeNullableSeverity(fields[11]),
                                fields.length == 14 ? Double.parseDouble(fields[12]) : 0.0,
                                Integer.parseInt(fields.length == 14 ? fields[13] : fields[12])
                        );
                    }
                    return new Message(messageType, correlationId, senderId, droneStatus);
                }
                case PAYLOAD_SPEED -> {
                    if (fields.length != 5) {
                        throw new IllegalArgumentException("Invalid SPEED payload message length: " + fields.length);
                    }
                    return new Message(messageType, Integer.parseInt(fields[4]));
                }
                default -> throw new IllegalArgumentException("Invalid payload type: " + payloadType);
            }
        } catch (RuntimeException e) {
            logCorruptedPacketIgnored();
            return null;
        }
    }

    private String encodeNullable(String value) {
        return value == null ? NULL_VALUE : value;
    }

    private String decodeNullable(String value) {
        return NULL_VALUE.equals(value) ? null : value;
    }

    private Severity decodeNullableSeverity(String value) {
        String decoded = decodeNullable(value);
        return decoded == null ? null : Severity.valueOf(decoded);
    }

    private boolean shouldCorruptAssign(Message message) {
        if (message == null || message.type != MessageType.ASSIGN || message.fireEvent == null) {
            return false;
        }

        if (message.fireEvent.faultType != FaultType.CORRUPTED_MESSAGE) {
            return false;
        }

        synchronized (CORRUPTED_ASSIGNMENTS_SENT) {
            return CORRUPTED_ASSIGNMENTS_SENT.add(message.correlationId);
        }
    }

    private void logCorruptedPacketIgnored() {
        String timestamp = LocalDateTime.now().format(LOG_TIME_FORMAT);
        System.out.println("[" + timestamp + ", RECEIVER, CORRUPTED_PACKET_IGNORED]");
    }
}
