package model;

public enum FaultType { // Types of faults that can appear in the events input file
    NONE,
    DRONE_STUCK_MID_FLIGHT,
    NOZZLE_JAMMED,
    PACKET_LOSS,
    CORRUPTED_MESSAGE
}
