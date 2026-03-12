package model;

// Wire-safe message wrapper for inter-process communication.
public class Message {
    public final MessageType type;
    public final String correlationId;
    public final String senderId;
    public final FireEvent fireEvent;
    public final DroneStatusReport droneStatus;

    public Message(MessageType type, String correlationId, FireEvent fireEvent) {
        this(type, correlationId, null, fireEvent, null);
    }

    public Message(MessageType type, String correlationId, String senderId, FireEvent fireEvent) {
        this(type, correlationId, senderId, fireEvent, null);
    }

    public Message(MessageType type, String correlationId, String senderId, DroneStatusReport droneStatus) {
        this(type, correlationId, senderId, null, droneStatus);
    }

    public Message(MessageType type, String correlationId, String senderId, FireEvent fireEvent,
                   DroneStatusReport droneStatus) {
        if (fireEvent != null && droneStatus != null) {
            throw new IllegalArgumentException("Message cannot contain both fireEvent and droneStatus");
        }
        this.type = type;
        this.correlationId = correlationId;
        this.senderId = senderId;
        this.fireEvent = fireEvent;
        this.droneStatus = droneStatus;
    }
}
