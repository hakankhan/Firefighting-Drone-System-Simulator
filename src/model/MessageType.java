package model;

public enum MessageType {
    FIRE_EVENT,        // Fire -> Scheduler
    POLL,             // Drone -> Scheduler
    ASSIGNMENT,       // Scheduler -> Drone (contains FireEvent)
    REROUTE,          // Scheduler -> Drone (replace current target with FireEvent)
    NO_TASK,          // Scheduler -> Drone
    COMPLETE,         // Drone -> Scheduler (contains eventId)
    DRONE_ARRIVED,    // Drone -> Scheduler (drone reached assigned zone)
    DRONE_AVAILABLE,  // Optional push-style availability signal
    DRONE_STATUS      // Drone -> Scheduler status/telemetry update
}
