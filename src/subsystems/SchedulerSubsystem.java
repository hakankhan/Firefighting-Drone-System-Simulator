package subsystems;

import gui.GUI;
import io.ZoneCsvReader;
import metrics.SimulationMetricsSnapshot;
import metrics.SimulationMetricsTracker;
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
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.text.DecimalFormat;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingDeque;
import java.util.concurrent.LinkedBlockingQueue;

public class SchedulerSubsystem implements Runnable {
    private static final File DEFAULT_ZONE_INPUT = new File("data/Sample_zone_file.csv");
    private static final int DEFAULT_ASSIGN_ACK_TIMEOUT_MS = 2500;
    private static final int MAX_ASSIGN_RETRIES = 1;
    private static final long TIMEOUT_CHECK_INTERVAL_MS = 5L;
    private static final long SIMULATION_TICK_REALTIME_MS = 5L;
    private static final long SIMULATION_TICK_SECONDS = 1L;
    private static final DateTimeFormatter LOG_TIME_FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS");
    private static final DateTimeFormatter SIMULATION_TIME_FORMAT = DateTimeFormatter.ofPattern("HH:mm:ss");
    private static final DecimalFormat METRIC_SECONDS_FORMAT = new DecimalFormat("0.00");

    private enum SchedulerState {
        READY,
        WAITING_FOR_ACK,
        ACTIVE_MISSION
    }

    private static final class FireRecord {
        private final String fireId;
        private final FireEvent originalEvent;
        private double remainingLitres;
        private String ownerDroneId;
        private boolean activeInGui;
        private boolean completed;

        private FireRecord(FireEvent event) {
            this.fireId = event.id;
            this.originalEvent = event;
            this.remainingLitres = event.requiredLitres;
        }

        private FireEvent snapshot() {
            return originalEvent.withRequiredLitres(remainingLitres);
        }

        private boolean isFire() {
            return affectsFireState(originalEvent);
        }
    }

    private static final class DroneRecord {
        private final String droneId;
        private TransportAddress address;
        private DroneStatusReport statusReport;
        private String assignedFireId;
        private int completedCount;
        private boolean reroutePending;
        private boolean unreachable;

        private DroneRecord(String droneId) {
            this.droneId = droneId;
        }

        private boolean isIdle() {
            return statusReport != null
                    && statusReport.state == DroneOperationState.IDLE
                    && assignedFireId == null
                    && address != null
                    && !unreachable;
        }

        private boolean isEnRoute() {
            return statusReport != null
                    && statusReport.state == DroneOperationState.EN_ROUTE
                    && assignedFireId != null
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
            return currentZoneId();
        }

        private int completedCount() {
            return Math.max(completedCount, statusReport == null ? 0 : statusReport.completedCount);
        }
    }

    private static final class PendingAssignment {
        private final String fireId;
        private final String droneId;
        private final TransportAddress droneAddress;
        private final String previousOwnerDroneId;
        private long sentTimestamp;
        private int retryCount;

        private PendingAssignment(String fireId, DroneRecord droneRecord, String previousOwnerDroneId, long sentTimestamp) {
            this.fireId = fireId;
            this.droneId = droneRecord.droneId;
            this.droneAddress = droneRecord.address;
            this.previousOwnerDroneId = previousOwnerDroneId;
            this.sentTimestamp = sentTimestamp;
            this.retryCount = 0;
        }
    }

    private static final class TimedFireEvent {
        private final FireEvent fireEvent;
        private final LocalTime timestamp;

        private TimedFireEvent(FireEvent fireEvent, LocalTime timestamp) {
            this.fireEvent = fireEvent;
            this.timestamp = timestamp;
        }
    }

    private final Transport t;
    private final LinkedBlockingDeque<String> queue = new LinkedBlockingDeque<>();
    private final PriorityQueue<TimedFireEvent> futureEvents =
            new PriorityQueue<>(Comparator.comparing(timed -> timed.timestamp));
    private final Map<String, DroneRecord> drones = new HashMap<>();
    private final Map<String, FireRecord> fireRecords = new HashMap<>();
    private final BlockingQueue<ReceivedMessage> inboundMessages = new LinkedBlockingQueue<>();
    private final ZoneCsvReader reader;
    private final File zoneInput;
    private final int assignAckTimeoutMs;
    private final SimulationMetricsTracker metricsTracker = new SimulationMetricsTracker();
    private final GUI gui;
    private List<Zone> zones;
    private volatile TransportAddress fireAddress;
    private volatile boolean running = true;
    private volatile SchedulerState state = SchedulerState.READY;
    private volatile Thread timeoutWatcherThread;
    private volatile Thread listenerThread;
    private PendingAssignment pendingAssignment;
    private LocalTime currentSimulationTime;
    private boolean recallIssued;
    private boolean completionShown;
    private boolean shutdownIssued;
    private boolean fireEventStreamStarted;
    private long lastSimulationTickNanos = -1L;
    private final Map<String, Long> transientFaultExpiryMillis = new HashMap<>();
    private int simulationSpeed = 1;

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
            startListener();

            while (running && !Thread.currentThread().isInterrupted()) {
                drainInboundMessages();
                clearExpiredFaultMarkers();
                tickSimulationClock();
                if (shouldShutdownSimulation()) {
                    running = false;
                    break;
                }
                Thread.sleep(SIMULATION_TICK_REALTIME_MS);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (IOException e) {
            if (running) {
                System.out.println("[SCHEDULER] Transport error: " + e.getMessage());
            }
        } finally {
            shutdown();
        }
    }

    public synchronized int getActiveIncidentCount() {
        int activeFireCount = 0;
        for (FireRecord fireRecord : fireRecords.values()) {
            if (fireRecord.isFire() && !fireRecord.completed) {
                activeFireCount++;
            }
        }
        return activeFireCount;
    }

    private FireRecord fireRecord(String fireId) {
        return fireId == null ? null : fireRecords.get(fireId);
    }

    private FireRecord assignedFireRecord(DroneRecord record) {
        return record == null ? null : fireRecord(record.assignedFireId);
    }

    private void clearDroneAssignment(DroneRecord record) {
        if (record == null) {
            return;
        }
        record.assignedFireId = null;
        record.reroutePending = false;
    }

    private void enqueueFireFront(String fireId) {
        FireRecord fireRecord = fireRecord(fireId);
        if (fireRecord == null || fireRecord.completed || queue.contains(fireId)) {
            return;
        }
        queue.addFirst(fireId);
    }

    private void enqueueFireBack(String fireId) {
        FireRecord fireRecord = fireRecord(fireId);
        if (fireRecord == null || fireRecord.completed || queue.contains(fireId)) {
            return;
        }
        queue.addLast(fireId);
    }

    private void completeFireRecord(String fireId, String sourceDroneId, boolean forwardToFireSubsystem) throws IOException {
        FireRecord fireRecord = fireRecord(fireId);
        if (fireRecord == null || fireRecord.completed) {
            return;
        }

        Message completionMessage = new Message(MessageType.COMPLETE, fireId, sourceDroneId, fireRecord.snapshot());
        Double priorCompletionSeconds = metricsTracker.completionSecondsFor(fireId);
        metricsTracker.recordCompletion(fireId, currentSimulationTime);
        maybeLogEventCompletionMetric(completionMessage, priorCompletionSeconds);

        fireRecord.completed = true;
        fireRecord.ownerDroneId = null;
        fireRecord.remainingLitres = 0.0;
        queue.removeIf(fireId::equals);

        for (DroneRecord droneRecord : drones.values()) {
            if (fireId.equals(droneRecord.assignedFireId)) {
                clearDroneAssignment(droneRecord);
            }
        }

        if (gui != null && fireRecord.activeInGui) {
            gui.removeActiveFire(fireRecord.snapshot());
            fireRecord.activeInGui = false;
        }

        if (forwardToFireSubsystem) {
            if (fireAddress == null) {
                System.out.println("[SCHEDULER] COMPLETE " + fireId + " received but fire address is unknown.");
            } else {
                t.send(fireAddress, new Message(MessageType.COMPLETE, fireId, "SCHEDULER", fireRecord.snapshot()));
            }
        }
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
        fireEventStreamStarted = true;
        FireEvent event = received.message.fireEvent;
        if (event == null) {
            System.out.println("[SCHEDULER] Ignored FIRE_EVENT with invalid payload.");
            return;
        }

        LocalTime timestamp = parseEventTime(event);
        futureEvents.add(new TimedFireEvent(event, timestamp));
        if (affectsFireState(event)) {
            fireRecords.put(event.id, new FireRecord(event));
        }
        if (currentSimulationTime == null || timestamp.isBefore(currentSimulationTime)) {
            currentSimulationTime = timestamp;
            lastSimulationTickNanos = System.nanoTime();
            if (gui != null) {
                gui.updateSimulationTime(currentSimulationTime);
            }
        }

        System.out.println("[SCHEDULER] Received FIRE_EVENT " + event.id + " for zone " + event.zoneId
                + " at " + timestamp);
        metricsTracker.recordEventCreated(event, timestamp);
        dispatchDueEvents();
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
        int priorCompletedCount = record.completedCount();
        record.address = received.sender;
        record.statusReport = report;
        record.completedCount = Math.max(record.completedCount, report.completedCount);
        if (report.state != DroneOperationState.STUCK) {
            record.unreachable = false;
        }

        FireRecord assignedFire = assignedFireRecord(record);
        if (assignedFire != null
                && report.currentAssignmentId != null
                && assignedFire.fireId.equals(report.currentAssignmentId)) {
            assignedFire.remainingLitres = Math.max(0.0, report.currentAssignmentRequiredLitres);
            record.reroutePending = false;
        }

        maybeInferCompletionFromStatus(record, priorCompletedCount, report);

        if (report.state == DroneOperationState.STUCK) {
            handleStuckDrone(record);
        } else if (report.state == DroneOperationState.NOZZLE_JAMMED) {
            handleNozzleJammedDrone(record);
        } else if (report.state == DroneOperationState.RETURNING_TO_BASE) {
            handOffPartialFireIfPossible(record);
        }

        metricsTracker.recordDroneStatus(droneId, report.state, currentSimulationTime);

        if (gui != null) {
            gui.updateDrone(record.statusReport);
        }
        System.out.println("[SCHEDULER] Registered/updated " + droneId + " at " + received.sender
                + " state=" + report.state + " zone=" + report.currentZoneId
                + " completed=" + record.completedCount());

        refreshState();
        dispatchQueuedWork();
        if (fireEventStreamStarted && !hasRemainingFireResponseWork()) {
            showAllFiresExtinguishedIfReady();
            recallAllDronesToBase();
        }
        if (shouldShutdownSimulation()) {
            shutdownDronesAndStop();
        }
    }

    private void onComplete(ReceivedMessage received) throws IOException {
        Message message = received.message;
        FireRecord fireRecord = fireRecord(message.correlationId);
        if (fireRecord != null && fireRecord.isFire() && fireRecord.completed) {
            System.out.println("[SCHEDULER] Ignored duplicate/already-accounted COMPLETE "
                    + message.correlationId + " from " + message.senderId);
            return;
        }
        completeFireRecord(message.correlationId, message.senderId, affectsFireState(message.fireEvent));

        System.out.println("[SCHEDULER] COMPLETE " + message.correlationId + " from " + message.senderId);
        refreshState();
        dispatchQueuedWork();
        if (fireEventStreamStarted && !hasRemainingFireResponseWork()) {
            showAllFiresExtinguishedIfReady();
            recallAllDronesToBase();
        }
        if (shouldShutdownSimulation()) {
            shutdownDronesAndStop();
        }
    }

    private void maybeInferCompletionFromStatus(DroneRecord record, int priorCompletedCount,
                                                DroneStatusReport report) throws IOException {
        FireRecord assignedFire = assignedFireRecord(record);
        if (record == null || report == null || assignedFire == null || !assignedFire.isFire()) {
            return;
        }

        if (report.currentAssignmentId != null || report.completedCount <= priorCompletedCount) {
            return;
        }

        completeFireRecord(assignedFire.fireId, record.droneId, true);
        System.out.println("[SCHEDULER] Inferred COMPLETE " + assignedFire.fireId + " from status for " + record.droneId);
    }

    private void onDroneArrived(ReceivedMessage received) {
        Message message = received.message;
        Double priorResponseSeconds = metricsTracker.responseSecondsFor(message.correlationId);
        metricsTracker.recordFirstArrival(message.correlationId, currentSimulationTime);
        maybeLogEventResponseMetric(message.correlationId, priorResponseSeconds);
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

        FireRecord fireRecord = fireRecord(pendingAssignment.fireId);
        if (fireRecord == null || fireRecord.completed) {
            pendingAssignment = null;
            refreshState();
            dispatchQueuedWork();
            return;
        }

        record.assignedFireId = pendingAssignment.fireId;
        record.reroutePending = false;
        fireRecord.ownerDroneId = pendingAssignment.droneId;
        clearLiveFaultMarker(pendingAssignment.droneId, fireRecord.snapshot());
        if (pendingAssignment.previousOwnerDroneId != null) {
            DroneRecord previousOwner = drones.get(pendingAssignment.previousOwnerDroneId);
            if (previousOwner != null && pendingAssignment.fireId.equals(previousOwner.assignedFireId)) {
                clearDroneAssignment(previousOwner);
                if (previousOwner.address != null) {
                    t.send(previousOwner.address, new Message(
                            MessageType.RELEASE_ASSIGNMENT,
                            pendingAssignment.fireId,
                            "SCHEDULER",
                            fireRecord.snapshot()
                    ));
                }
            }
        }
        logEvent("ACK_RECEIVED", pendingAssignment.fireId, pendingAssignment.droneId,
                "retryCount=" + pendingAssignment.retryCount);
        pendingAssignment = null;
        refreshState();
        dispatchQueuedWork();
    }

    private boolean tryDispatchToIdleDrone(String fireId) throws IOException {
        if (pendingAssignment != null) {
            return false;
        }

        FireRecord fireRecord = fireRecord(fireId);
        if (fireRecord == null || fireRecord.completed) {
            return false;
        }

        DroneRecord candidate = chooseBestIdleDrone(fireRecord);
        if (candidate == null) {
            return false;
        }

        sendAssign(candidate, fireRecord, null);
        return true;
    }

    private void dispatchQueuedWork() throws IOException {
        if (pendingAssignment != null) {
            refreshState();
            return;
        }

        while (!queue.isEmpty()) {
            String nextFireId = queue.peekFirst();
            FireRecord fireRecord = fireRecord(nextFireId);
            if (fireRecord == null || fireRecord.completed) {
                queue.removeFirst();
                continue;
            }

            DroneRecord candidate = chooseBestIdleDrone(fireRecord);
            if (candidate == null) {
                refreshState();
                return;
            }

            queue.removeFirst();
            sendAssign(candidate, fireRecord, null);
            return;
        }
        refreshState();
    }

    private boolean hasRemainingFireResponseWork() {
        return fireRecords.values().stream().anyMatch(fireRecord -> fireRecord.isFire() && !fireRecord.completed);
    }

    private void recallAllDronesToBase() throws IOException {
        if (recallIssued) {
            return;
        }

        recallIssued = true;
        for (DroneRecord record : drones.values()) {
            if (record.address == null) {
                continue;
            }

            t.send(record.address, new Message(MessageType.RETURN_TO_BASE, record.droneId, "SCHEDULER", (FireEvent) null));
            System.out.println("[SCHEDULER] Sent RETURN_TO_BASE to " + record.droneId + " at " + record.address);
        }
    }

    private void showAllFiresExtinguishedIfReady() {
        if (!fireEventStreamStarted || completionShown || hasRemainingFireResponseWork()) {
            return;
        }

        completionShown = true;
        if (gui != null) {
            gui.showAllFiresExtinguished();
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

    private void sendAssign(DroneRecord record, FireRecord fireRecord, String previousOwnerDroneId) throws IOException {
        FireEvent assignmentEvent = fireRecord.snapshot();
        sendAssignment(record, assignmentEvent, MessageType.ASSIGN);
        showLiveFaultMarker(record.droneId, assignmentEvent);
        pendingAssignment = new PendingAssignment(fireRecord.fireId, record, previousOwnerDroneId, System.currentTimeMillis());
        state = SchedulerState.WAITING_FOR_ACK;
        logEvent("ASSIGN_SENT", fireRecord.fireId, record.droneId, "retryCount=0");
    }

    private DroneRecord chooseBestIdleDrone(FireRecord fireRecord) {
        return drones.values().stream()
                .filter(DroneRecord::isIdle)
                .min(Comparator.<DroneRecord>comparingInt(DroneRecord::completedCount)
                        .thenComparingInt(record -> zoneDistance(record.currentZoneId(), fireRecord.originalEvent.zoneId))
                        .thenComparing(record -> record.droneId))
                .orElse(null);
    }

    private boolean tryRerouteFor(String fireId) throws IOException {
        FireRecord fireRecord = fireRecord(fireId);
        if (fireRecord == null || fireRecord.completed) {
            return false;
        }

        DroneRecord candidate = drones.values().stream()
                .filter(DroneRecord::isEnRoute)
                .map(record -> Map.entry(record, assignedFireRecord(record)))
                .filter(entry -> entry.getValue() != null)
                .filter(entry -> entry.getValue().originalEvent.severity == fireRecord.originalEvent.severity)
                .filter(entry -> passesThrough(entry.getKey().currentZoneId(), entry.getKey().targetZoneId(),
                        fireRecord.originalEvent.zoneId))
                .min(Comparator.<Map.Entry<DroneRecord, FireRecord>>comparingInt(entry ->
                                zoneDistance(entry.getKey().currentZoneId(), fireRecord.originalEvent.zoneId))
                        .thenComparing(entry -> entry.getKey().droneId))
                .map(Map.Entry::getKey)
                .orElse(null);

        if (candidate == null) {
            return false;
        }

        FireRecord displaced = assignedFireRecord(candidate);
        if (displaced != null && !displaced.fireId.equals(fireId)) {
            displaced.ownerDroneId = null;
            enqueueFireFront(displaced.fireId);
        }

        candidate.assignedFireId = fireId;
        candidate.reroutePending = true;
        fireRecord.ownerDroneId = candidate.droneId;
        sendAssignment(candidate, fireRecord.snapshot(), MessageType.REROUTE);
        System.out.println("[SCHEDULER] Rerouted " + candidate.droneId + " from "
                + (displaced == null ? "none" : displaced.fireId) + " to " + fireId);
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

    private void startListener() {
        listenerThread = new Thread(() -> {
            while (running && !Thread.currentThread().isInterrupted()) {
                try {
                    ReceivedMessage received = t.receive();
                    if (received.message == null) {
                        continue;
                    }
                    inboundMessages.put(received);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                } catch (IOException e) {
                    if (running) {
                        System.out.println("[SCHEDULER] Listener error: " + e.getMessage());
                    }
                    break;
                }
            }
        }, "SchedulerListener");
        listenerThread.setDaemon(true);
        listenerThread.start();
    }

    private void drainInboundMessages() throws IOException {
        ReceivedMessage received;
        while ((received = inboundMessages.poll()) != null) {
            handleMessage(received);
        }
    }

    private void tickSimulationClock() throws IOException {
        if (currentSimulationTime == null) {
            return;
        }

        long now = System.nanoTime();
        if (lastSimulationTickNanos < 0L) {
            lastSimulationTickNanos = now;
            return;
        }

        long elapsedNanos = now - lastSimulationTickNanos;
        if (elapsedNanos <= 0L) {
            return;
        }

        if (gui != null && simulationSpeed != gui.getSpeed()) {
            simulationSpeed = gui.getSpeed();
            Message speedMsg = new Message(MessageType.SPEED_CHANGE, simulationSpeed);

            for (DroneRecord record : drones.values()) {
                if (record.address == null) {
                    continue;
                }
                t.send(record.address, speedMsg);
            }
        }

        currentSimulationTime = currentSimulationTime.plusNanos(elapsedNanos * simulationSpeed);
        lastSimulationTickNanos = now;
        if (gui != null) {
            gui.updateSimulationTime(currentSimulationTime);
        }
        dispatchDueEvents();
    }

    private void dispatchDueEvents() throws IOException {
        if (currentSimulationTime == null) {
            return;
        }

        while (!futureEvents.isEmpty() && !futureEvents.peek().timestamp.isAfter(currentSimulationTime)) {
            FireEvent event = futureEvents.remove().fireEvent;
            if (event.type == model.EventType.DRONE_REQUEST) {
                injectOperationalFault(event);
                continue;
            }
            FireRecord fireRecord = fireRecord(event.id);
            if (fireRecord == null || fireRecord.completed) {
                continue;
            }
            if (gui != null && fireRecord.isFire() && !fireRecord.activeInGui) {
                gui.addActiveFire(fireRecord.snapshot());
                fireRecord.activeInGui = true;
            }
            if (!tryRerouteFor(event.id) && !tryDispatchToIdleDrone(event.id)) {
                enqueueFireBack(event.id);
            }
        }

        dispatchQueuedWork();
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
            FireRecord pendingFire = fireRecord(pendingAssignment.fireId);
            if (pendingFire == null || pendingFire.completed) {
                pendingAssignment = null;
                refreshState();
                return;
            }
            FireEvent assignmentEvent = pendingFire.snapshot();
            showLiveFaultMarker(pendingAssignment.droneId, assignmentEvent);
            t.send(pendingAssignment.droneAddress,
                    new Message(MessageType.ASSIGN, pendingAssignment.fireId, "SCHEDULER", assignmentEvent));
            System.out.println("[SCHEDULER] Sent ASSIGN for " + pendingAssignment.fireId + " to "
                    + pendingAssignment.droneId + " at " + pendingAssignment.droneAddress);
            logEvent("ASSIGN_RETRY_SENT", pendingAssignment.fireId, pendingAssignment.droneId,
                    "retryCount=" + pendingAssignment.retryCount);
            return;
        }

        clearDroneAssignment(record);
        record.unreachable = true;
        FireRecord pendingFire = fireRecord(pendingAssignment.fireId);
        if (pendingFire != null) {
            pendingFire.ownerDroneId = pendingAssignment.previousOwnerDroneId;
            clearLiveFaultMarker(pendingAssignment.droneId, pendingFire.snapshot());
        }
        logEvent("DRONE_MARKED_UNREACHABLE", pendingAssignment.fireId, pendingAssignment.droneId,
                "retryCount=" + pendingAssignment.retryCount);
        if (pendingAssignment.previousOwnerDroneId == null) {
            enqueueFireFront(pendingAssignment.fireId);
        }
        pendingAssignment = null;
        refreshState();
        dispatchQueuedWork();
    }

    private void refreshState() {
        if (pendingAssignment != null) {
            state = SchedulerState.WAITING_FOR_ACK;
            return;
        }

        boolean hasActiveMission = drones.values().stream().anyMatch(record -> record.assignedFireId != null);
        state = hasActiveMission ? SchedulerState.ACTIVE_MISSION : SchedulerState.READY;
    }

    private boolean shouldShutdownSimulation() {
        if (!fireEventStreamStarted || !completionShown || shutdownIssued || !recallIssued
                || hasRemainingFireResponseWork() || drones.isEmpty()) {
            return false;
        }

        for (DroneRecord record : drones.values()) {
            if (record.unreachable) {
                continue;
            }
            if (record.statusReport == null) {
                return false;
            }
            if (record.statusReport.state != DroneOperationState.IDLE || record.statusReport.currentZoneId != 0) {
                return false;
            }
        }

        return true;
    }

    private void shutdownDronesAndStop() throws IOException {
        if (shutdownIssued) {
            return;
        }

        shutdownIssued = true;
        metricsTracker.finalizeAt(currentSimulationTime);
        if (gui != null) {
            gui.showFinalMetrics(metricsTracker.toDisplayLines());
        }
        if (gui != null) {
            for (DroneRecord record : drones.values()) {
                if (record.unreachable) {
                    gui.removeDrone(record.droneId);
                }
            }
        }
        for (DroneRecord record : drones.values()) {
            if (record.address == null) {
                continue;
            }
            t.send(record.address, new Message(MessageType.SHUTDOWN, record.droneId, "SCHEDULER", (FireEvent) null));
            System.out.println("[SCHEDULER] Sent SHUTDOWN to " + record.droneId + " at " + record.address);
        }
        running = false;
    }

    private void handleStuckDrone(DroneRecord record) {
        FireRecord assignedFire = assignedFireRecord(record);
        if (record == null || assignedFire == null || record.unreachable) {
            return;
        }

        record.unreachable = true;
        record.reroutePending = false;
        String stuckFireId = assignedFire.fireId;
        clearDroneAssignment(record);
        assignedFire.ownerDroneId = null;
        if (assignedFire.isFire()) {
            enqueueFireFront(stuckFireId);
        }
        logEvent("DRONE_STUCK_REASSIGN", stuckFireId, record.droneId, "zone=" + assignedFire.originalEvent.zoneId);
    }

    private void handleNozzleJammedDrone(DroneRecord record) throws IOException {
        FireRecord jammedFire = assignedFireRecord(record);
        if (record == null || jammedFire == null) {
            return;
        }

        DroneRecord idleBaseDrone = drones.values().stream()
                .filter(other -> other != record)
                .filter(DroneRecord::isIdle)
                .filter(other -> other.currentZoneId() == 0)
                .min(Comparator.<DroneRecord>comparingInt(DroneRecord::completedCount)
                        .thenComparing(other -> other.droneId))
                .orElse(null);
        if (idleBaseDrone == null) {
            logEvent("NOZZLE_JAM_REPAIR_RESUME", jammedFire.fireId, record.droneId,
                    "zone=" + jammedFire.originalEvent.zoneId);
            return;
        }

        sendAssign(idleBaseDrone, jammedFire, record.droneId);
        logEvent("NOZZLE_JAM_REASSIGN", jammedFire.fireId, idleBaseDrone.droneId, "from=" + record.droneId);
    }

    private void handOffPartialFireIfPossible(DroneRecord record) throws IOException {
        FireRecord handoffFire = assignedFireRecord(record);
        if (record == null || handoffFire == null || !handoffFire.isFire()) {
            return;
        }

        if (record.statusReport == null
                || record.statusReport.currentAssignmentId == null
                || !handoffFire.fireId.equals(record.statusReport.currentAssignmentId)) {
            return;
        }

        if (pendingAssignment != null && pendingAssignment.fireId.equals(handoffFire.fireId)) {
            return;
        }

        boolean alreadyAssignedElsewhere = drones.values().stream()
                .anyMatch(other -> other != record
                        && handoffFire.fireId.equals(other.assignedFireId));
        if (alreadyAssignedElsewhere) {
            return;
        }

        DroneRecord idleBaseDrone = drones.values().stream()
                .filter(other -> other != record)
                .filter(DroneRecord::isIdle)
                .filter(other -> other.currentZoneId() == 0)
                .min(Comparator.<DroneRecord>comparingInt(DroneRecord::completedCount)
                        .thenComparing(other -> other.droneId))
                .orElse(null);
        if (idleBaseDrone == null) {
            return;
        }

        sendAssign(idleBaseDrone, handoffFire, record.droneId);
        logEvent("PARTIAL_FIRE_HANDOFF", handoffFire.fireId, idleBaseDrone.droneId, "from=" + record.droneId);
    }

    private void injectOperationalFault(FireEvent event) throws IOException {
        DroneRecord target = chooseDroneForFault(event);
        if (target == null) {
            System.out.println("[SCHEDULER] No eligible drone found for fault event " + event.id + " fault=" + event.faultType);
            if (currentSimulationTime != null) {
                futureEvents.add(new TimedFireEvent(event, currentSimulationTime.plusSeconds(1)));
            }
            return;
        }

        if (target.address == null) {
            return;
        }

        t.send(target.address, new Message(MessageType.FAULT_INJECT, event.id, "SCHEDULER", event));
        showLiveFaultMarker(target.droneId, event);
        logEvent("FAULT_INJECTED", event.id, target.droneId, "fault=" + event.faultType);
    }

    private DroneRecord chooseDroneForFault(FireEvent event) {
        if (event == null) {
            return null;
        }

        return switch (event.faultType) {
            case DRONE_STUCK_MID_FLIGHT -> drones.values().stream()
                    .filter(record -> record.statusReport != null)
                    .filter(record -> record.statusReport.state == DroneOperationState.EN_ROUTE)
                    .filter(record -> assignedFireRecord(record) != null)
                    .filter(record -> record.address != null)
                    .filter(record -> !record.unreachable)
                    .min(Comparator.<DroneRecord>comparingInt(record -> zoneDistance(record.currentZoneId(), event.zoneId))
                            .thenComparing(record -> record.droneId))
                    .orElse(null);
            case NOZZLE_JAMMED -> drones.values().stream()
                    .filter(record -> record.statusReport != null)
                    .filter(record -> record.statusReport.state == DroneOperationState.DROPPING_AGENT)
                    .filter(record -> assignedFireRecord(record) != null)
                    .filter(record -> record.address != null)
                    .min(Comparator.<DroneRecord>comparingInt(record -> zoneDistance(record.currentZoneId(), event.zoneId))
                            .thenComparing(record -> record.droneId))
                    .orElse(null);
            case PACKET_LOSS, CORRUPTED_MESSAGE -> drones.values().stream()
                    .filter(record -> record.statusReport != null)
                    .filter(record -> record.statusReport.state == DroneOperationState.EN_ROUTE
                            || record.statusReport.state == DroneOperationState.RETURNING_TO_BASE
                            || record.statusReport.state == DroneOperationState.DROPPING_AGENT)
                    .filter(record -> record.address != null)
                    .filter(record -> !record.unreachable)
                    .min(Comparator.<DroneRecord>comparingInt(record -> zoneDistance(record.currentZoneId(), event.zoneId))
                            .thenComparing(record -> record.droneId))
                    .orElse(null);
            case NONE -> null;
        };
    }

    private LocalTime parseEventTime(FireEvent event) {
        return LocalTime.parse(event.time, SIMULATION_TIME_FORMAT);
    }

    static boolean affectsFireState(FireEvent event) {
        return event != null && event.isFireIncident();
    }

    private void logEvent(String eventName, String fireId, String droneId, String detail) {
        String timestamp = LocalDateTime.now().format(LOG_TIME_FORMAT);
        String suffix = (detail == null || detail.isBlank()) ? "" : " " + detail;
        System.out.println("[" + timestamp + "] [SCHEDULER] " + eventName
                + " fireId=" + fireId + " droneId=" + droneId + suffix);
    }

    private void maybeLogEventResponseMetric(String eventId, Double priorResponseSeconds) {
        if (gui == null || priorResponseSeconds != null) {
            return;
        }

        Double responseSeconds = metricsTracker.responseSecondsFor(eventId);
        if (responseSeconds != null) {
            gui.appendEventMetricLog(eventId + " response time: "
                    + METRIC_SECONDS_FORMAT.format(responseSeconds) + " s");
        }
    }

    private void maybeLogEventCompletionMetric(Message message, Double priorCompletionSeconds) {
        if (gui == null || priorCompletionSeconds != null || !affectsFireState(message.fireEvent)) {
            return;
        }

        Double completionSeconds = metricsTracker.completionSecondsFor(message.correlationId);
        if (completionSeconds != null) {
            gui.appendEventMetricLog(message.correlationId + " completion time: "
                    + METRIC_SECONDS_FORMAT.format(completionSeconds) + " s");
        }
    }

    private void showLiveFaultMarker(String droneId, FireEvent event) {
        if (gui == null || event == null) {
            return;
        }

        if (event.faultType == FaultType.CORRUPTED_MESSAGE || event.faultType == FaultType.PACKET_LOSS) {
            gui.showDroneFault(droneId, event.faultType);
            long durationMillis = event.faultType == FaultType.PACKET_LOSS ? 8000L : 3000L;
            transientFaultExpiryMillis.put(droneId, System.currentTimeMillis() + durationMillis);
        }
    }

    private void clearLiveFaultMarker(String droneId, FireEvent event) {
        if (gui == null || event == null) {
            return;
        }

        if (event.faultType == FaultType.CORRUPTED_MESSAGE || event.faultType == FaultType.PACKET_LOSS) {
            return;
        }
    }

    private void clearExpiredFaultMarkers() {
        if (gui == null || transientFaultExpiryMillis.isEmpty()) {
            return;
        }

        long now = System.currentTimeMillis();
        List<String> expired = new ArrayList<>();
        for (Map.Entry<String, Long> entry : transientFaultExpiryMillis.entrySet()) {
            if (entry.getValue() <= now) {
                expired.add(entry.getKey());
            }
        }
        for (String droneId : expired) {
            gui.clearDroneFault(droneId);
            transientFaultExpiryMillis.remove(droneId);
        }
    }

    private void shutdown() {
        running = false;
        if (timeoutWatcherThread != null) {
            timeoutWatcherThread.interrupt();
        }
        if (listenerThread != null) {
            listenerThread.interrupt();
        }
        t.close();
    }

    synchronized SimulationMetricsSnapshot getSimulationMetricsSnapshot() {
        return metricsTracker.snapshot();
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
