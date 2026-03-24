package subsystems;

import gui.GUI;
import io.ZoneCsvReader;
import model.DroneOperationState;
import model.DroneStatusReport;
import model.FireEvent;
import model.Message;
import model.MessageType;
import model.Zone;
import transport.ReceivedMessage;
import transport.Transport;
import transport.TransportAddress;
import transport.UdpConfig;
import transport.UdpTransport;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.LinkedBlockingDeque;

public class SchedulerSubsystem implements Runnable {
    private static final File DEFAULT_ZONE_INPUT = new File("data/Sample_zone_file.csv");

    private static final class DroneRecord {
        private final String droneId;
        private TransportAddress address;
        private DroneStatusReport statusReport;
        private FireEvent assignedEvent;
        private int completedCount;
        private boolean reroutePending;

        private DroneRecord(String droneId) {
            this.droneId = droneId;
        }

        private boolean isIdle() {
            return statusReport != null
                    && statusReport.state == DroneOperationState.IDLE
                    && assignedEvent == null
                    && address != null;
        }

        private boolean isEnRoute() {
            return statusReport != null
                    && statusReport.state == DroneOperationState.EN_ROUTE
                    && assignedEvent != null
                    && address != null
                    && !reroutePending;
        }

        private int currentZoneId() {
            return statusReport == null ? 0 : statusReport.currentZoneId;
        }

        private int targetZoneId() {
            if (statusReport != null) {
                return statusReport.targetZoneId;
            }
            return assignedEvent == null ? currentZoneId() : assignedEvent.zoneId;
        }

        private int completedCount() {
            return Math.max(completedCount, statusReport == null ? 0 : statusReport.completedCount);
        }
    }

    private final Transport t;
    private final LinkedBlockingDeque<FireEvent> queue = new LinkedBlockingDeque<>();
    private final Map<String, DroneRecord> drones = new HashMap<>();
    private final ZoneCsvReader reader;
    private final File zoneInput;
    private List<Zone> zones;
    private final GUI gui;
    private volatile TransportAddress fireAddress;

    public SchedulerSubsystem(Transport t, File zoneInput) {
        this.t = t;
        this.zoneInput = zoneInput;
        this.reader = new ZoneCsvReader();
        this.zones = new ArrayList<>();
        gui = null;
    }

    public SchedulerSubsystem(Transport t, File zoneInput, GUI gui) {
        this.t = t;
        this.zoneInput = zoneInput;
        this.reader = new ZoneCsvReader();
        this.zones = new ArrayList<>();
        this.gui = gui;
    }

    @Override
    public void run() {
        try {
            zones = reader.read(zoneInput);
            if (gui != null) {
                gui.setZones(zones);
            }
            while (!Thread.currentThread().isInterrupted()) {
                ReceivedMessage received = t.receive();
                handleMessage(received);
            }
        } catch (IOException e) {
            System.out.println("[SCHEDULER] Transport error: " + e.getMessage());
        } finally {
            t.close();
        }
    }

    public int getActiveIncidentCount() {
        int activeAssignments = 0;
        for (DroneRecord record : drones.values()) {
            if (record.assignedEvent != null) {
                activeAssignments++;
            }
        }
        return queue.size() + activeAssignments;
    }

    private void handleMessage(ReceivedMessage received) throws IOException {
        Message message = received.message;
        switch (message.type) {
            case FIRE_EVENT -> onFireEvent(received);
            case DRONE_STATUS -> onDroneStatus(received);
            case COMPLETE -> onComplete(received);
            case DRONE_ARRIVED -> onDroneArrived(received);
            case POLL, DRONE_AVAILABLE, ASSIGNMENT, NO_TASK, REROUTE -> {
                System.out.println("[SCHEDULER] Ignored legacy/unexpected message type: " + message.type);
            }
        }
    }

    private void onFireEvent(ReceivedMessage received) throws IOException {
        fireAddress = received.sender;
        FireEvent event = received.message.fireEvent;
        if (event == null) {
            System.out.println("[SCHEDULER] Ignored FIRE_EVENT with invalid payload.");
            return;
        }

        System.out.println("[SCHEDULER] Received FIRE_EVENT " + event.id + " for zone " + event.zoneId);

        if (!tryRerouteFor(event) && !tryDispatchToIdleDrone(event)) {
            queue.addLast(event);
        }
        if (gui != null) {
            gui.updateZone(event.zoneId, event);
        }

        dispatchQueuedWork();
    }

    private void onDroneStatus(ReceivedMessage received) throws IOException {
        Message message = received.message;
        DroneStatusReport report = message.droneStatus;
        if (report == null) {
            System.out.println("[SCHEDULER] Ignored DRONE_STATUS with invalid payload.");
            return;
        }

        String droneId = message.senderId != null ? message.senderId : report.droneId;
        DroneRecord record = drones.computeIfAbsent(droneId, DroneRecord::new);
        record.address = received.sender;
        record.statusReport = report;
        record.completedCount = Math.max(record.completedCount, report.completedCount);

        if (report.currentAssignmentId == null && report.state == DroneOperationState.IDLE) {
            record.assignedEvent = null;
            record.reroutePending = false;
        } else if (record.assignedEvent != null
                && report.currentAssignmentId != null
                && record.assignedEvent.id.equals(report.currentAssignmentId)) {
            record.reroutePending = false;
        }
        if (gui != null) {
            gui.updateDrone(record.statusReport);
        }
        System.out.println("[SCHEDULER] Registered/updated " + droneId + " at " + received.sender
                + " state=" + report.state + " zone=" + report.currentZoneId
                + " completed=" + record.completedCount());

        dispatchQueuedWork();
    }

    private void onComplete(ReceivedMessage received) throws IOException {
        Message message = received.message;
        DroneRecord record = drones.get(message.senderId);
        if (record != null) {
            record.assignedEvent = null;
            record.completedCount++;
            record.reroutePending = false;
        }

        if (fireAddress == null) {
            System.out.println("[SCHEDULER] COMPLETE " + message.correlationId
                    + " received but fire address is unknown.");
        } else {
            t.send(fireAddress, new Message(MessageType.COMPLETE, message.correlationId, "SCHEDULER", message.fireEvent));
            if (gui != null) {
                gui.updateZone(message.fireEvent.zoneId, null);
            }
        }
        System.out.println("[SCHEDULER] COMPLETE " + message.correlationId + " from " + message.senderId);
        dispatchQueuedWork();
        // If there's no more fire events in queue, and no fire events assigned to any drone, recall them to base
        if (!hasRemainingWork()) {
            recallAllDronesToBase();
        }
    }

    private void onDroneArrived(ReceivedMessage received) {
        Message message = received.message;
        System.out.println("[SCHEDULER] Drone " + message.senderId
                + " arrived at zone for event " + message.correlationId);
    }

    private boolean tryDispatchToIdleDrone(FireEvent event) throws IOException {
        DroneRecord candidate = chooseBestIdleDrone(event);
        if (candidate == null) {
            return false;
        }

        sendAssignment(candidate, event, MessageType.ASSIGNMENT);
        return true;
    }

    private void dispatchQueuedWork() throws IOException {
        while (!queue.isEmpty()) {
            FireEvent next = queue.peekFirst();
            DroneRecord candidate = chooseBestIdleDrone(next);
            if (candidate == null) {
                return;
            }

            queue.removeFirst();
            sendAssignment(candidate, next, MessageType.ASSIGNMENT);
        }
    }

    private boolean hasRemainingWork() {
        if (!queue.isEmpty()) {
            return true;
        }

        return drones.values().stream().anyMatch(record -> record.assignedEvent != null);
    }

    private void recallAllDronesToBase() throws IOException {
        for (DroneRecord record : drones.values()) {
            if (record.address == null) {
                continue;
            }

            t.send(record.address, new Message(MessageType.RETURN_TO_BASE, record.droneId, "SCHEDULER", (FireEvent) null));
            System.out.println("[SCHEDULER] Sent RETURN_TO_BASE to " + record.droneId + " at " + record.address);
        }
    }

    private void sendAssignment(DroneRecord record, FireEvent event, MessageType type) throws IOException {
        if (record.address == null) {
            System.out.println("[SCHEDULER] Cannot send " + type + " to " + record.droneId + ": address unknown.");
            return;
        }

        record.assignedEvent = event;
        record.reroutePending = type == MessageType.REROUTE;
        t.send(record.address, new Message(type, event.id, "SCHEDULER", event));
        System.out.println("[SCHEDULER] Sent " + type + " for " + event.id + " to " + record.droneId
                + " at " + record.address);
    }

    private DroneRecord chooseBestIdleDrone(FireEvent event) {
        return drones.values().stream()
                .filter(DroneRecord::isIdle)
                .min(Comparator.<DroneRecord>comparingInt(DroneRecord::completedCount)
                        .thenComparingInt(record -> zoneDistance(record.currentZoneId(), event.zoneId))
                        .thenComparing(record -> record.droneId))
                .orElse(null);
    }

    private boolean tryRerouteFor(FireEvent event) throws IOException {
        DroneRecord candidate = drones.values().stream()
                .filter(DroneRecord::isEnRoute)
                .filter(record -> record.assignedEvent != null)
                .filter(record -> record.assignedEvent.severity == event.severity)
                .filter(record -> passesThrough(record.currentZoneId(), record.targetZoneId(), event.zoneId))
                .min(Comparator.<DroneRecord>comparingInt(record -> zoneDistance(record.currentZoneId(), event.zoneId))
                        .thenComparing(record -> record.droneId))
                .orElse(null);

        if (candidate == null) {
            return false;
        }

        FireEvent displaced = candidate.assignedEvent;
        if (displaced != null && !displaced.id.equals(event.id)) {
            queue.addFirst(displaced);
        }

        sendAssignment(candidate, event, MessageType.REROUTE);
        System.out.println("[SCHEDULER] Rerouted " + candidate.droneId + " from "
                + (displaced == null ? "none" : displaced.id) + " to " + event.id);
        return true;
    }

    private boolean passesThrough(int currentZone, int targetZone, int eventZone) {
        if (currentZone == targetZone) {
            return false;
        }

        int min = Math.min(currentZone, targetZone);
        int max = Math.max(currentZone, targetZone);
        return eventZone >= min && eventZone <= max;
    }

    private int zoneDistance(int fromZone, int toZone) {
        return Math.abs(toZone - fromZone);
    }

    public static void main(String[] args) {
        if (!(DEFAULT_ZONE_INPUT.exists() && DEFAULT_ZONE_INPUT.isFile())) {
            System.out.println("[SCHEDULER] Input file not found: " + DEFAULT_ZONE_INPUT.getPath());
            return;
        }

        try {
            Transport transport = new UdpTransport(UdpConfig.SCHEDULER_PORT);
            GUI gui = new GUI();
            SchedulerSubsystem schedulerSubsystem = new SchedulerSubsystem(transport, DEFAULT_ZONE_INPUT, gui);
            Thread schedulerThread = new Thread(schedulerSubsystem, "Scheduler");
            schedulerThread.start();

            System.out.println("[SCHEDULER] Listening on UDP port " + UdpConfig.SCHEDULER_PORT);

            schedulerThread.join();
        } catch (IOException e) {
            System.out.println("[SCHEDULER] Failed to start scheduler transport: " + e.getMessage());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
