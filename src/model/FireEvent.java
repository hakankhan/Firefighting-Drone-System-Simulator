package model;

// Represents a single fire or drone-related event in the system
public class FireEvent {
    public final String id;        // Unique event identifier
    public final String time;      // keep as String for now (simplest)
    public final int zoneId;       // renderZones where the event occurred
    public final EventType type;   // Type of event
    public final Severity severity;// Severity level of the event

    public FireEvent(String id, String time, int zoneId, EventType type, Severity severity) {
        this.id = id;
        this.time = time;
        this.zoneId = zoneId;
        this.type = type;
        this.severity = severity;
    }

    // Helpful for logging
    @Override
    public String toString() {
        return id + " " + time + " Z" + zoneId + " " + type + " " + severity;
    }
}
