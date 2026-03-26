package subsystems;

import gui.GUI;
import io.ZoneCsvReader;
import model.DroneOperationState;
import model.DroneStatusReport;
import model.FaultType;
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
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.LinkedBlockingDeque;

public class SchedulerSubsystem implements Runnable {
    private static final File DEFAULT_ZONE_INPUT = new File("data/Sample_zone_file.csv");
    private static final int DEFAULT_ASSIGN_ACK_TIMEOUT_MS = 2500;
    private static final int MAX_ASSIGN_RETRIES = 1;
    private static final long TIMEOUT_CHECK_INTERVAL_MS = 100L;
    private static final DateTimeFormatter LOG_TIME_FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS");

    private enum SchedulerState {
        READY,
        WAITING_FOR_ACK,
        ACTIVE_MISSION
    }

    private static final class DroneRecord {
        private final String droneId;
        private TransportAddress address;
        private DroneStatusReport statusReport;
        private FireEvent assignedEvent;
        private int completedCount;
        private boolean reroutePending;
        private boolean unreachable;

        private DroneRecord(String droneId) {
            this.droneId = droneId;
        }

        private boolean isIdle() {
            return statusReport != null
                    && statusReport.state == DroneOperationState.IDLE
                    && assignedEvent == null
                    && address != null
                    && !unreachable;
        }

        private boolean isEnRoute() {
            return statusReport != null
                    && statusReport.state == DroneOperationState.EN_ROUTE
                    && assignedEvent != null
                    && address != null
                    && !reroutePending
                    && !unreachable;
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

    private static final class PendingAssignment {
        private final String fireId;
        private final FireEvent fireEvent;
        private final String droneId;
        private final TransportAddress droneAddress;
        private long sentTimestamp;
        private int retryCount;

        private PendingAssignment(FireEvent fireEvent, DroneRecord droneRecord, long sentTimestamp) {
            this.fireId = fireEvent.id;
            this.fireEvent = fireEvent;
            this.droneId = droneRecord.droneId;
            this.droneAddress = droneRecord.address;
            this.sentTimestamp = sentTimestamp;
            this.retryCount = 0;
        }
    }

    private final Transport t;
    private final LinkedBlockingDeque<FireEvent> queue = new LinkedBlockingDeque<>();
    private final Map<String, DroneRecord> drones = new HashMap<>();
    private final ZoneCsvReader reader;
    private final File zoneInput;
    private final int assignAckTimeoutMs;
    private List<Zone> zones;
    private final GUI gui;
    private volatile TransportAddress fireAddress;
    private volatile boolean running = true;
    private volatile SchedulerState state = SchedulerState.READY;
    private volatile Thread timeoutWatcherThread;
    private PendingAssignment pendingAssignment;

    public SchedulerSubsystem(Transport t, File zoneInput) {
        this(t, zoneInput, null, DEFAULT_ASSIGN_ACK_TIMEOUT_MS);
    }

    public SchedulerSubsystem(Transport t, File zoneInput, GUI gui) {
        this(t, zoneInput, gui, DEFAULT_ASSIGN_ACK_TIMEOUT_MS);
    }

    SchedulerSubsystem(Transport t, File zoneInput, GUI gui, int assignAckTimeoutMs) {
        this.t = t;
        this.zoneInput = zoneInput;
        this.reader = new ZoneCsvReader();
        this.zones = new ArrayList<>();
        this.gui = gui;
        this.assignAckTimeoutMs = Math.max(1, assignAckTimeoutMs);
    }

    @Override
    public void run() {
        try {
            zones = reader.read(zoneInput);
            if (gui != null) {
                gui.setZones(zones);
            }
            startTimeoutWatcher();
            while (!Thread.currentThread().isInterrupted()) {
                ReceivedMessage received = t.receive();
                if (received.message == null) {
                    continue;
                }
                handleMessage(received);
            }
        } catch (IOException e) {
            if (running) {
                System.out.println("[SCHEDULER] Transport error: " + e.getMessage());
            }
        } finally {
            running = false;
            if (timeoutWatcherThread != null) {
                timeoutWatcherThread.interrupt();
            }
            t.close();
        }
    }

    public synchronized int getActiveIncidentCount() {
        int activeAssignments = 0;
        for (DroneRecord record : drones.values()) {
            if (record.assignedEvent != null) {
                activeAssignments++;
            }
        }
        if (pendingAssignment != null) {
            activeAssignments++;
        }
        return queue.size() + activeAssignments;
    }

    private synchronized void handleMessage(ReceivedMessage received) throws IOException {
        Message message = received.message;
        switch (message.type) {
            case FIRE_EVENT -> onFireEvent(received);
            case DRONE_STATUS -> onDroneStatus(received);
            case COMPLETE -> onComplete(received);
            case DRONE_ARRIVED -> onDroneArrived(received);
            case ASSIGN_ACK -> onAssignAck(received);
            case POLL, DRONE_AVAILABLE, ASSIGN, ASSIGNMENT, NO_TASK, REROUTE -> {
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
        record.unreachable = false;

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

        refreshState();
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
        refreshState();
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

    private void onAssignAck(ReceivedMessage received) throws IOException {
        Message message = received.message;
        if (pendingAssignment == null) {
            System.out.println("[SCHEDULER] Ignored ASSIGN_ACK with no pending assignment for " + message.correlationId);
            return;
        }

        if (!pendingAssignment.fireId.equals(message.correlationId)
                || !pendingAssignment.droneId.equals(message.senderId)) {
            System.out.println("[SCHEDULER] Ignored ASSIGN_ACK for unexpected assignment fire="
                    + message.correlationId + " drone=" + message.senderId);
            return;
        }

        DroneRecord record = drones.get(message.senderId);
        if (record == null) {
            System.out.println("[SCHEDULER] Ignored ASSIGN_ACK from unknown drone " + message.senderId);
            return;
        }

        record.assignedEvent = pendingAssignment.fireEvent;
        record.reroutePending = false;
        clearLiveFaultMarker(pendingAssignment.droneId, pendingAssignment.fireEvent);
        logEvent("ACK_RECEIVED", pendingAssignment.fireId, pendingAssignment.droneId,
                "retryCount=" + pendingAssignment.retryCount);
        pendingAssignment = null;
        refreshState();
        dispatchQueuedWork();
    }

    private boolean tryDispatchToIdleDrone(FireEvent event) throws IOException {
        if (pendingAssignment != null) {
            return false;
        }

        DroneRecord candidate = chooseBestIdleDrone(event);
        if (candidate == null) {
            return false;
        }

        sendAssign(candidate, event);
        return true;
    }

    private void dispatchQueuedWork() throws IOException {
        if (pendingAssignment != null) {
            refreshState();
            return;
        }

        while (!queue.isEmpty()) {
            FireEvent next = queue.peekFirst();
            DroneRecord candidate = chooseBestIdleDrone(next);
            if (candidate == null) {
                refreshState();
                return;
            }

            queue.removeFirst();
            sendAssign(candidate, next);
            return;
        }
        refreshState();
    }

    private boolean hasRemainingWork() {
        if (!queue.isEmpty()) {
            return true;
        }

        if (pendingAssignment != null) {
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

        t.send(record.address, new Message(type, event.id, "SCHEDULER", event));
        System.out.println("[SCHEDULER] Sent " + type + " for " + event.id + " to " + record.droneId
                + " at " + record.address);
    }

    private void sendAssign(DroneRecord record, FireEvent event) throws IOException {
        sendAssignment(record, event, MessageType.ASSIGN);
        pendingAssignment = new PendingAssignment(event, record, System.currentTimeMillis());
        state = SchedulerState.WAITING_FOR_ACK;
        logEvent("ASSIGN_SENT", event.id, record.droneId, "retryCount=0");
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

        candidate.assignedEvent = event;
        candidate.reroutePending = true;
        sendAssignment(candidate, event, MessageType.REROUTE);
        System.out.println("[SCHEDULER] Rerouted " + candidate.droneId + " from "
                + (displaced == null ? "none" : displaced.id) + " to " + event.id);
        refreshState();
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

    // Method to check if the assignment acknowledgement that we should receive from drone is taking too long to get (due to packet loss fault)
    private void startTimeoutWatcher() {
        timeoutWatcherThread = new Thread(() -> {
            while (running && !Thread.currentThread().isInterrupted()) {
                try {
                    Thread.sleep(TIMEOUT_CHECK_INTERVAL_MS);
                    checkPendingAssignmentTimeout();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                } catch (IOException e) {
                    if (running) {
                        System.out.println("[SCHEDULER] Timeout watcher error: " + e.getMessage());
                    }
                }
            }
        }, "SchedulerAckTimeoutWatcher");
        timeoutWatcherThread.setDaemon(true);
        timeoutWatcherThread.start();
    }

    private synchronized void checkPendingAssignmentTimeout() throws IOException {
        if (pendingAssignment == null) {
            return;
        }

        long elapsed = System.currentTimeMillis() - pendingAssignment.sentTimestamp;
        if (elapsed < assignAckTimeoutMs) {
            return;
        }

        DroneRecord record = drones.get(pendingAssignment.droneId);
        if (record == null) {
            pendingAssignment = null;
            refreshState();
            return;
        }

        logEvent("ACK_TIMEOUT", pendingAssignment.fireId, pendingAssignment.droneId,
                "retryCount=" + pendingAssignment.retryCount);

        if (pendingAssignment.retryCount < MAX_ASSIGN_RETRIES) {
            pendingAssignment.retryCount++;
            pendingAssignment.sentTimestamp = System.currentTimeMillis();
            if (pendingAssignment.droneAddress == null) {
                System.out.println("[SCHEDULER] Cannot retry ASSIGN to " + pendingAssignment.droneId + ": address unknown.");
                return;
            }
            showLiveFaultMarker(pendingAssignment.droneId, pendingAssignment.fireEvent);
            t.send(pendingAssignment.droneAddress,
                    new Message(MessageType.ASSIGN, pendingAssignment.fireId, "SCHEDULER", pendingAssignment.fireEvent));
            System.out.println("[SCHEDULER] Sent ASSIGN for " + pendingAssignment.fireId + " to "
                    + pendingAssignment.droneId + " at " + pendingAssignment.droneAddress);
            logEvent("ASSIGN_RETRY_SENT", pendingAssignment.fireId, pendingAssignment.droneId,
                    "retryCount=" + pendingAssignment.retryCount);
            return;
        }

        record.assignedEvent = null;
        record.reroutePending = false;
        record.unreachable = true;
        clearLiveFaultMarker(pendingAssignment.droneId, pendingAssignment.fireEvent);
        logEvent("DRONE_MARKED_UNREACHABLE", pendingAssignment.fireId, pendingAssignment.droneId,
                "retryCount=" + pendingAssignment.retryCount);
        queue.addFirst(pendingAssignment.fireEvent);
        pendingAssignment = null;
        refreshState();
        dispatchQueuedWork();
    }

    private void refreshState() {
        if (pendingAssignment != null) {
            state = SchedulerState.WAITING_FOR_ACK;
            return;
        }

        boolean hasActiveMission = drones.values().stream().anyMatch(record -> record.assignedEvent != null);
        state = hasActiveMission ? SchedulerState.ACTIVE_MISSION : SchedulerState.READY;
    }

    private void logEvent(String eventName, String fireId, String droneId, String detail) {
        String timestamp = LocalDateTime.now().format(LOG_TIME_FORMAT);
        String suffix = (detail == null || detail.isBlank()) ? "" : " " + detail;
        System.out.println("[" + timestamp + "] [SCHEDULER] " + eventName
                + " fireId=" + fireId + " droneId=" + droneId + suffix);
    }

    private void showLiveFaultMarker(String droneId, FireEvent event) {
        if (gui == null || event == null || event.faultType != FaultType.CORRUPTED_MESSAGE) {
            return;
        }

        gui.showDroneFault(droneId, FaultType.CORRUPTED_MESSAGE);
    }

    private void clearLiveFaultMarker(String droneId, FireEvent event) {
        if (gui == null || event == null || event.faultType != FaultType.CORRUPTED_MESSAGE) {
            return;
        }

        gui.clearDroneFault(droneId);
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
