package model;

public enum MessageType {
    FIRE_EVENT,        // Fire -> Scheduler
    POLL,             // Drone -> Scheduler
    ASSIGN,           // Scheduler -> Drone (contains FireEvent, requires ASSIGN_ACK)
    ASSIGNMENT,       // Scheduler -> Drone (contains FireEvent)
    ASSIGN_ACK,       // Drone -> Scheduler (acknowledges ASSIGN)
    REROUTE,          // Scheduler -> Drone (replace current target with FireEvent)
    FAULT_INJECT,     // Scheduler -> Drone (inject temporary/permanent fault)
    RETURN_TO_BASE,   // Scheduler -> Drone (return to base when no more fire events to service/being serviced)
    RELEASE_ASSIGNMENT, // Scheduler -> Drone (drop current fire ownership; another drone will continue it)
    NO_TASK,          // Scheduler -> Drone
    COMPLETE,         // Drone -> Scheduler (contains eventId)
    DRONE_ARRIVED,    // Drone -> Scheduler (drone reached assigned zone)
    DRONE_AVAILABLE,  // Optional push-style availability signal
    DRONE_STATUS,     // Drone -> Scheduler status/telemetry update
    SHUTDOWN,         // Scheduler -> Drone graceful shutdown
    SPEED_CHANGE      // Scheduler -> Drones, change simulation speed
}
