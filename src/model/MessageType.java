package model;

public enum MessageType {
    FIRE_EVENT,        // Fire -> Scheduler
    POLL,             // Drone -> Scheduler
    ASSIGNMENT,       // Scheduler -> Drone (contains FireEvent)
    NO_TASK,          // Scheduler -> Drone
    COMPLETE,          // Drone -> Scheduler (contains eventId)
    DRONE_ARRIVED,
    DRONE_AVAILABLE
}