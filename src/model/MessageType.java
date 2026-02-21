package model;

public enum MessageType {
    FIRE_EVENT,        // Fire -> Scheduler
    POLL,             // Drone -> Scheduler
    ASSIGNMENT,       // Scheduler -> Drone (contains FireEvent)
    NO_TASK,          // Scheduler -> Drone
    ARRIVED,          // Drone -> Scheduler (drone reached assigned zone)
    COMPLETE          // Drone -> Scheduler (contains eventId)
}