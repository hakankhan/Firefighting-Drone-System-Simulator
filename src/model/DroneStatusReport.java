package model;

public class DroneStatusReport {
    public final String droneId;
    public final DroneOperationState state;
    public final int currentZoneId;
    public final int targetZoneId;
    public final String currentAssignmentId;
    public final Severity currentAssignmentSeverity;
    public final int completedCount;

    public DroneStatusReport(String droneId, DroneOperationState state, int currentZoneId, int targetZoneId,
                             String currentAssignmentId, Severity currentAssignmentSeverity, int completedCount) {
        this.droneId = droneId;
        this.state = state;
        this.currentZoneId = currentZoneId;
        this.targetZoneId = targetZoneId;
        this.currentAssignmentId = currentAssignmentId;
        this.currentAssignmentSeverity = currentAssignmentSeverity;
        this.completedCount = completedCount;
    }
}
