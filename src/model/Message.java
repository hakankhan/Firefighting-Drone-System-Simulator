package model;

// Message wrapper used for communication between subsystems
public class Message {
    public final MessageType type;
    public final String correlationId; // event id works
    public final Object payload;       // keep super simple now

    public Message(MessageType type, String correlationId, Object payload) {
        this.type = type; this.correlationId = correlationId; this.payload = payload;
    }
}
