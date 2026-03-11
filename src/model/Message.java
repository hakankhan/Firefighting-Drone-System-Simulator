package model;

// Wire-safe message wrapper for inter-process communication.
public class Message {
    public final MessageType type;
    public final String correlationId;
    public final String senderId;
    public final FireEvent fireEvent;

    public Message(MessageType type, String correlationId, FireEvent fireEvent) {
        this(type, correlationId, null, fireEvent);
    }

    public Message(MessageType type, String correlationId, String senderId, FireEvent fireEvent) {
        this.type = type;
        this.correlationId = correlationId;
        this.senderId = senderId;
        this.fireEvent = fireEvent;
    }
}
