package model;

public enum DroneOperationState {
    IDLE,
    WAITING_RETRY,
    EN_ROUTE,
    DROPPING_AGENT,
    RETURNING_TO_BASE,
    REFILLING,
    STUCK,
    NOZZLE_JAMMED
}
