package model;

public class FireEvent {
    public final String id;
    public final String time;      // keep as String for now (simplest)
    public final int zoneId;
    public final EventType type;
    public final Severity severity;

    public FireEvent(String id, String time, int zoneId, EventType type, Severity severity) {
        this.id = id; this.time = time; this.zoneId = zoneId; this.type = type; this.severity = severity;
    }

    @Override public String toString() {
        return id + " " + time + " Z" + zoneId + " " + type + " " + severity;
    }
}
