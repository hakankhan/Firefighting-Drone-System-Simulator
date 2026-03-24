package model;

// Represents a single fire or drone-related event in the system
public class FireEvent {
    public final String id;        // Unique event identifier
    public final String time;      // keep as String for now (simplest)
    public final int zoneId;       // renderZones where the event occurred
    public final EventType type;   // Type of event
    public final Severity severity;// Severity level of the event
    public final FaultType faultType; // Fault injected for this event, if any

    // Two constructors, one for if there is a fault type and if there's no faults (FaultType.NONE)
    public FireEvent(String id, String time, int zoneId, EventType type, Severity severity) {
        this(id, time, zoneId, type, severity, FaultType.NONE);
    }

    public FireEvent(String id, String time, int zoneId, EventType type, Severity severity, FaultType faultType) {
        this.id = id;
        this.time = time;
        this.zoneId = zoneId;
        this.type = type;
        this.severity = severity;
        this.faultType = faultType == null ? FaultType.NONE : faultType;
    }

    // Helpful for logging
    @Override
    public String toString() {
        // Two types, one for if there is a fault type and if there's no faults (FaultType.NONE)
        if (faultType == FaultType.NONE) {
            return id + " " + time + " Z" + zoneId + " " + type + " " + severity;
        }
        return id + " " + time + " Z" + zoneId + " " + type + " " + severity + " " + faultType;
    }
}
