package model;

public class DroneStatusReport {
    public final String droneId;
    public final DroneOperationState state;
    public final int currentZoneId;
    public final int targetZoneId;
    public final double posX;
    public final double posY;
    public final String currentAssignmentId;
    public final Severity currentAssignmentSeverity;
    public final double currentAssignmentRequiredLitres;
    public final double currentAgentLitres;
    public final double capacityLitres;
    public final int completedCount;

    public DroneStatusReport(String droneId, DroneOperationState state, int currentZoneId, int targetZoneId,
                             double posX, double posY, String currentAssignmentId,
                             Severity currentAssignmentSeverity, double currentAssignmentRequiredLitres,
                             int completedCount) {
        this(droneId, state, currentZoneId, targetZoneId, posX, posY, currentAssignmentId,
                currentAssignmentSeverity, currentAssignmentRequiredLitres, 0.0, 0.0, completedCount);
    }

    public DroneStatusReport(String droneId, DroneOperationState state, int currentZoneId, int targetZoneId,
                             double posX, double posY, String currentAssignmentId,
                             Severity currentAssignmentSeverity, double currentAssignmentRequiredLitres,
                             double currentAgentLitres, double capacityLitres, int completedCount) {
        this.droneId = droneId;
        this.state = state;
        this.currentZoneId = currentZoneId;
        this.targetZoneId = targetZoneId;
        this.posX = posX;
        this.posY = posY;
        this.currentAssignmentId = currentAssignmentId;
        this.currentAssignmentSeverity = currentAssignmentSeverity;
        this.currentAssignmentRequiredLitres = currentAssignmentRequiredLitres;
        this.currentAgentLitres = currentAgentLitres;
        this.capacityLitres = capacityLitres;
        this.completedCount = completedCount;
    }
}
