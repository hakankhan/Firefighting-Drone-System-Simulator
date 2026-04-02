package subsystems;

import io.ZoneCsvReader;
import model.DroneOperationState;
import model.DroneStatusReport;
import model.EventType;
import model.FaultType;
import model.FireEvent;
import model.Message;
import model.MessageType;
import model.Severity;
import model.Zone;
import transport.MessageCodec;
import transport.ReceivedMessage;
import transport.Transport;
import transport.TransportAddress;
import transport.UdpConfig;
import transport.UdpTransport;

import java.awt.Point;
import java.io.File;
import java.io.IOException;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;

public class DroneSubsystem implements Runnable {
    private static final double EPSILON = 0.0001;
    private static final int BASE_ZONE_ID = 0;
    private static final Point BASE_LOCATION = new Point(50, 50);
    private static final double CAPACITY_LITRES = 11.69;
    private static final double CRUISE_SPEED_MPS = 15.67;
    private static final double NOZZLE_OPEN_SECONDS = 0.30;
    private static final double DROP_RATE_LPS = 0.67;
    private static final double PACKET_LOSS_TOTAL_SECONDS = 8.0;
    private static final double PACKET_LOSS_BLACKOUT_SECONDS = 3.0;
    private static final double PACKET_LOSS_SLOW_FACTOR = 0.35;
    private static final double CORRUPTED_MOVEMENT_STOP_SECONDS = 3.0;
    private static final long LOOP_SLEEP_MS = 50L;
    private static final File DEFAULT_ZONE_INPUT = new File("data/Sample_zone_file.csv");

    public enum DroneStatus {
        IDLE("Idle", DroneOperationState.IDLE),
        WAITING_RETRY("Waiting Retry", DroneOperationState.WAITING_RETRY),
        EN_ROUTE("En Route", DroneOperationState.EN_ROUTE),
        DROPPING_AGENT("Dropping Agent", DroneOperationState.DROPPING_AGENT),
        RETURNING_TO_BASE("Returning To Base", DroneOperationState.RETURNING_TO_BASE),
        REFILLING("Refilling", DroneOperationState.REFILLING),
        STUCK("Stuck", DroneOperationState.STUCK),
        NOZZLE_JAMMED("Nozzle Jammed", DroneOperationState.NOZZLE_JAMMED);

        private final String label;
        private final DroneOperationState operationState;

        DroneStatus(String label, DroneOperationState operationState) {
            this.label = label;
            this.operationState = operationState;
        }

        public String label() {
            return label;
        }

        public DroneOperationState operationState() {
            return operationState;
        }
    }

    private interface DroneState {
        DroneState step(DroneSubsystem drone, double elapsedSeconds) throws IOException;

        DroneStatus status();
    }

    private static class IdleState implements DroneState {
        @Override
        public DroneState step(DroneSubsystem drone, double elapsedSeconds) throws IOException {
            if (drone.consumeFaultPause(elapsedSeconds)) {
                return this;
            }

            Message command = drone.schedulerCommands.poll();
            if (command == null) {
                return this;
            }

            if (command.type == MessageType.RETURN_TO_BASE) {
                if (drone.currentZoneId == BASE_ZONE_ID) {
                    return this;
                }
                return drone.beginReturnToBase(new RefillAtBaseState(new IdleState()));
            }

            if (command.type == MessageType.SHUTDOWN) {
                drone.requestShutdown();
                return this;
            }

            if (command.type == MessageType.RELEASE_ASSIGNMENT) {
                drone.abandonCurrentEvent();
                return this;
            }

            if (!drone.isAssignmentCommand(command.type) && command.type != MessageType.REROUTE) {
                return this;
            }

            if (command.fireEvent == null) {
                return this;
            }

            drone.startEvent(command.fireEvent, command.type);
            if (drone.shouldDropFirstAck(command.type)) {
                return new WaitingRetryState(command.fireEvent.id);
            }

            if (drone.isAssignmentCommand(command.type)) {
                drone.sendAssignAck(command.fireEvent.id);
            }
            return drone.beginTravelToCurrentTarget();
        }

        @Override
        public DroneStatus status() {
            return DroneStatus.IDLE;
        }
    }

    private static class WaitingRetryState implements DroneState {
        private final String fireId;

        private WaitingRetryState(String fireId) {
            this.fireId = fireId;
        }

        @Override
        public DroneState step(DroneSubsystem drone, double elapsedSeconds) throws IOException {
            if (drone.consumeFaultPause(elapsedSeconds)) {
                return this;
            }

            Message command = drone.schedulerCommands.poll();
            if (command == null) {
                return this;
            }

            if (command.type == MessageType.RETURN_TO_BASE) {
                return drone.beginReturnToBase(new RefillAtBaseState(new IdleState()));
            }

            if (command.type == MessageType.SHUTDOWN) {
                drone.requestShutdown();
                return this;
            }

            if (command.type == MessageType.RELEASE_ASSIGNMENT) {
                drone.abandonCurrentEvent();
                return new IdleState();
            }

            if (!drone.isAssignmentCommand(command.type) || command.fireEvent == null) {
                return this;
            }

            if (!fireId.equals(command.fireEvent.id)) {
                return this;
            }

            drone.startEvent(command.fireEvent, command.type);
            drone.sendAssignAck(command.fireEvent.id);
            return drone.beginTravelToCurrentTarget();
        }

        @Override
        public DroneStatus status() {
            return DroneStatus.WAITING_RETRY;
        }
    }

    private static class EnRouteState implements DroneState {
        @Override
        public DroneState step(DroneSubsystem drone, double elapsedSeconds) throws IOException {
            DroneState faultTransition = drone.applyPendingFaultCommand(this);
            if (faultTransition != this) {
                return faultTransition;
            }
            DroneState redirected = drone.applyPendingRouteCommands(this);
            if (redirected != this) {
                return redirected;
            }

            if (drone.activeEvent == null) {
                return new IdleState();
            }

            if (drone.activeEvent.faultType == FaultType.DRONE_STUCK_MID_FLIGHT && drone.hasDepartedBaseForActiveEvent) {
                return new StuckState();
            }

            if (drone.moveTowardDestination(elapsedSeconds)) {
                drone.t.send(drone.schedulerAddress,
                        new Message(MessageType.DRONE_ARRIVED, drone.activeEvent.id, drone.droneId, drone.activeEvent));
                if (!drone.activeEvent.isFireIncident()) {
                    drone.completeCurrentEvent();
                    return drone.beginReturnToBase(new RefillAtBaseState(new IdleState()));
                }
                return new DroppingAgentState();
            }
            return this;
        }

        @Override
        public DroneStatus status() {
            return DroneStatus.EN_ROUTE;
        }
    }

    private static class DroppingAgentState implements DroneState {
        @Override
        public DroneState step(DroneSubsystem drone, double elapsedSeconds) throws IOException {
            if (drone.activeEvent == null) {
                return new IdleState();
            }

            if (drone.isAtBase()) {
                return new RefillAtBaseState(new IdleState());
            }

            DroneState faultTransition = drone.applyPendingFaultCommand(this);
            if (faultTransition != this) {
                return faultTransition;
            }

            DroneState redirected = drone.applyPendingRouteCommands(this);
            if (redirected != this) {
                return redirected;
            }

            if (drone.activeEvent.faultType == FaultType.NOZZLE_JAMMED && !drone.nozzleJamHandled) {
                System.out.println("[DRONE " + drone.droneId + "] NOZZLE_JAMMED detected. Returning to base for repair.");
                drone.nozzleJamHandled = true;
                drone.remainingActionSeconds = 2.0;
                return new NozzleStuckState();
            }

            if (drone.plannedDropLitres <= EPSILON) {
                drone.plannedDropLitres = Math.min(drone.remainingLitresForEvent, drone.currentLitres);
                drone.remainingActionSeconds = NOZZLE_OPEN_SECONDS + (drone.plannedDropLitres / DROP_RATE_LPS);
            }

            if (!drone.consumeActionTime(elapsedSeconds)) {
                return this;
            }

            drone.remainingLitresForEvent -= drone.plannedDropLitres;
            drone.currentLitres -= drone.plannedDropLitres;
            drone.plannedDropLitres = 0.0;
            drone.activeEvent = drone.activeEvent.withRequiredLitres(drone.remainingLitresForEvent);

            if (drone.remainingLitresForEvent > EPSILON) {
                return drone.beginReturnToBase(new RefillAtBaseState(new EnRouteState()));
            }

            drone.completeCurrentEvent();
            return drone.beginReturnToBase(new RefillAtBaseState(new IdleState()));
        }

        @Override
        public DroneStatus status() {
            return DroneStatus.DROPPING_AGENT;
        }
    }

    private static class NozzleStuckState implements DroneState {
        @Override
        public DroneState step(DroneSubsystem drone, double elapsedSeconds) throws IOException {
            if (!drone.consumeActionTime(elapsedSeconds)) {
                return this;
            }
            return drone.beginReturnToBase(new RefillAtBaseState(new EnRouteState()));
        }

        @Override
        public DroneStatus status() {
            return DroneStatus.NOZZLE_JAMMED;
        }
    }

    private static class ReturningToBaseState implements DroneState {
        private final DroneState next;

        private ReturningToBaseState(DroneState next) {
            this.next = next;
        }

        @Override
        public DroneState step(DroneSubsystem drone, double elapsedSeconds) throws IOException {
            DroneState faultTransition = drone.applyPendingFaultCommand(this);
            if (faultTransition != this) {
                return faultTransition;
            }
            DroneState redirected = drone.applyPendingRouteCommands(this);
            if (redirected != this) {
                return redirected;
            }

            if (drone.moveTowardDestination(elapsedSeconds)) {
                drone.currentZoneId = BASE_ZONE_ID;
                return next;
            }
            return this;
        }

        @Override
        public DroneStatus status() {
            return DroneStatus.RETURNING_TO_BASE;
        }
    }

    private static class RefillAtBaseState implements DroneState {
        private final DroneState next;
        private boolean completed;

        private RefillAtBaseState(DroneState next) {
            this.next = next;
        }

        @Override
        public DroneState step(DroneSubsystem drone, double elapsedSeconds) {
            if (!completed) {
                drone.refillAtBase();
                completed = true;
            }
            if (next instanceof EnRouteState && drone.activeEvent != null) {
                return drone.beginTravelToCurrentTarget();
            }
            if (next instanceof EnRouteState) {
                return new IdleState();
            }
            return next;
        }

        @Override
        public DroneStatus status() {
            return DroneStatus.REFILLING;
        }
    }

    private static class StuckState implements DroneState {
        @Override
        public DroneState step(DroneSubsystem drone, double elapsedSeconds) {
            drone.requestShutdown();
            return this;
        }

        @Override
        public DroneStatus status() {
            return DroneStatus.STUCK;
        }
    }

    private final Transport t;
    private final TransportAddress schedulerAddress;
    private final String droneId;
    private final double simulationTimeScale;
    private final List<Zone> zones;
    private final BlockingQueue<Message> schedulerCommands = new LinkedBlockingQueue<>();
    private final Object speedLock = new Object();
    private volatile DroneStatus status = DroneStatus.IDLE;
    private volatile int simulationSpeed = 1;
    private volatile boolean running = true;
    private Thread commandListenerThread;
    private double currentLitres = CAPACITY_LITRES;
    private double remainingLitresForEvent;
    private double remainingActionSeconds;
    private double plannedDropLitres;
    private FireEvent activeEvent;
    private int currentZoneId = BASE_ZONE_ID;
    private int completedCount;
    private DroneState state = new IdleState();
    private String packetLossSimulatedFireId;
    private boolean nozzleJamHandled;
    private boolean hasDepartedBaseForActiveEvent;
    private FaultType pausedFault = FaultType.NONE;
    private double pausedFaultRemainingSeconds;
    private FireEvent pendingFaultEvent;
    private boolean packetLossDisruptionActive;
    private double packetLossRemainingSeconds;
    private double packetLossBlackoutRemainingSeconds;
    private boolean corruptedMovementPauseActive;
    private double corruptedMovementPauseRemainingSeconds;
    private double posX = BASE_LOCATION.getX();
    private double posY = BASE_LOCATION.getY();
    private double destX = BASE_LOCATION.getX();
    private double destY = BASE_LOCATION.getY();

    public DroneSubsystem(Transport t) throws IOException {
        this(t, DEFAULT_ZONE_INPUT, null, "DRONE", 1.0);
    }

    public DroneSubsystem(Transport t, double simulationTimeScale) throws IOException {
        this(t, DEFAULT_ZONE_INPUT, null, "DRONE", simulationTimeScale);
    }

    public DroneSubsystem(Transport t, File zoneInput, TransportAddress schedulerAddress, String droneId)
            throws IOException {
        this(t, zoneInput, schedulerAddress, droneId, 1.0);
    }

    public DroneSubsystem(Transport t, File zoneInput, TransportAddress schedulerAddress, String droneId,
                          double simulationTimeScale) throws IOException {
        this.t = t;
        this.schedulerAddress = schedulerAddress;
        this.droneId = droneId == null || droneId.isBlank() ? "DRONE" : droneId;
        this.simulationTimeScale = Math.max(0.0, simulationTimeScale);
        this.zones = loadZones(zoneInput);
    }

    @Override
    public void run() {
        try {
            if (schedulerAddress == null) {
                throw new IOException("Scheduler address not configured for drone " + droneId);
            }

            startCommandListener();
            sendStatusReport();

            long lastUpdateNanos = System.nanoTime();
            while (running && !Thread.currentThread().isInterrupted()) {
                Thread.sleep(LOOP_SLEEP_MS);
                long now = System.nanoTime();
                double elapsedRealSeconds = (now - lastUpdateNanos) / 1_000_000_000.0;
                lastUpdateNanos = now;

                DroneState previousState = state;
                DroneState nextState = state.step(this, simulationElapsedSeconds(elapsedRealSeconds));
                state = nextState;
                DroneStatus nextStatus = nextState.status();
                boolean stateChanged = status != nextStatus;
                status = nextStatus;

                if (stateChanged || drainPositionDirty()) {
                    sendStatusReport();
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (IOException e) {
            System.out.println("[DRONE " + droneId + "] Transport error: " + e.getMessage());
        } finally {
            shutdown();
        }
    }

    private boolean positionDirty;


    private void startCommandListener() {
        commandListenerThread = new Thread(() -> {
            while (running && !Thread.currentThread().isInterrupted()) {
                try {
                    ReceivedMessage received = t.receive();
                    if (received.message == null) {
                        System.out.println("[DRONE " + droneId + "] Corrupted assignment ignored.");
                        pauseForFault(FaultType.CORRUPTED_MESSAGE, 2.0);
                        continue;
                    }
                    if (!received.sender.equals(schedulerAddress)) {
                        continue;
                    }

                    Message message = received.message;

                    if (message.type == MessageType.SPEED_CHANGE) {
                        if (message.speed == null) {
                            continue;
                        }
                        simulationSpeed = message.speed;
                        System.out.println("[DRONE " + droneId + "] Speed updated from scheduler: " + simulationSpeed);
                        continue;
                    }

                    if (message.type == MessageType.ASSIGN
                            || message.type == MessageType.ASSIGNMENT
                            || message.type == MessageType.REROUTE
                            || message.type == MessageType.FAULT_INJECT
                            || message.type == MessageType.RETURN_TO_BASE
                            || message.type == MessageType.RELEASE_ASSIGNMENT
                            || message.type == MessageType.SHUTDOWN) {
                        schedulerCommands.put(message);
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                } catch (IOException e) {
                    if (running) {
                        System.out.println("[DRONE " + droneId + "] Command listener error: " + e.getMessage());
                    }
                    break;
                }
            }
        }, droneId + "-listener");
        commandListenerThread.setDaemon(true);
        commandListenerThread.start();
    }

    private DroneState applyPendingRouteCommands(DroneState defaultState) throws IOException {
        Message latestReroute = null;
        boolean returnRequested = false;
        boolean releaseRequested = false;
        Message next;
        while ((next = schedulerCommands.poll()) != null) {
            if (next.type == MessageType.RETURN_TO_BASE) {
                returnRequested = true;
            } else if (next.type == MessageType.RELEASE_ASSIGNMENT) {
                releaseRequested = true;
            } else if (next.type == MessageType.SHUTDOWN) {
                requestShutdown();
            } else if (next.type == MessageType.FAULT_INJECT && next.fireEvent != null) {
                pendingFaultEvent = next.fireEvent;
            } else if (next.type == MessageType.REROUTE) {
                latestReroute = next;
            } else if (isAssignmentCommand(next.type)
                    && activeEvent != null
                    && next.fireEvent != null
                    && activeEvent.id.equals(next.fireEvent.id)) {
                sendAssignAck(next.fireEvent.id);
            }
        }

        if (returnRequested) {
            return beginReturnToBase(new RefillAtBaseState(new IdleState()));
        }

        if (releaseRequested) {
            abandonCurrentEvent();
            if (defaultState instanceof ReturningToBaseState || defaultState instanceof RefillAtBaseState) {
                return defaultState;
            }
            return new IdleState();
        }

        if (latestReroute != null && latestReroute.fireEvent != null) {
            startEvent(latestReroute.fireEvent, latestReroute.type);
            return beginTravelToCurrentTarget();
        }

        return defaultState;
    }

    private DroneState applyPendingFaultCommand(DroneState defaultState) {
        if (pendingFaultEvent == null) {
            return defaultState;
        }

        FireEvent faultEvent = pendingFaultEvent;
        FaultType fault = faultEvent.faultType;

        switch (fault) {
            case DRONE_STUCK_MID_FLIGHT -> {
                if (defaultState instanceof EnRouteState && hasDepartedBaseForActiveEvent) {
                    pendingFaultEvent = null;
                    return new StuckState();
                }
            }
            case NOZZLE_JAMMED -> {
                if (defaultState instanceof DroppingAgentState) {
                    pendingFaultEvent = null;
                    System.out.println("[DRONE " + droneId + "] NOZZLE_JAMMED detected. Returning to base for repair.");
                    nozzleJamHandled = true;
                    remainingActionSeconds = 2.0;
                    return new NozzleStuckState();
                }
            }
            case PACKET_LOSS -> {
                if (defaultState instanceof EnRouteState || defaultState instanceof ReturningToBaseState) {
                    pendingFaultEvent = null;
                    activatePacketLossDisruption();
                }
            }
            case CORRUPTED_MESSAGE -> {
                if (defaultState instanceof EnRouteState || defaultState instanceof ReturningToBaseState) {
                    pendingFaultEvent = null;
                    activateCorruptedMovementPause();
                }
            }
            case NONE -> {
                pendingFaultEvent = null;
            }
        }

        return defaultState;
    }

    private void startEvent(FireEvent event, MessageType messageType) {
        FireEvent previousEvent = activeEvent;
        activeEvent = event;
        remainingLitresForEvent = event.requiredLitres;
        plannedDropLitres = 0.0;
        remainingActionSeconds = 0.0;
        nozzleJamHandled = false;
        hasDepartedBaseForActiveEvent = false;

        if (messageType == MessageType.REROUTE && previousEvent != null) {
            System.out.println("[DRONE " + droneId + "] Rerouted from " + previousEvent.id + " to " + event.id);
        } else {
            System.out.println("[DRONE " + droneId + "] Received " + messageType + ": " + event);
        }
    }

    private boolean isAssignmentCommand(MessageType messageType) {
        return messageType == MessageType.ASSIGN || messageType == MessageType.ASSIGNMENT;
    }

    private boolean shouldDropFirstAck(MessageType messageType) {
        if (messageType != MessageType.ASSIGN || activeEvent == null || activeEvent.faultType != FaultType.PACKET_LOSS) {
            return false;
        }
        if (activeEvent.id.equals(packetLossSimulatedFireId)) {
            return false;
        }
        packetLossSimulatedFireId = activeEvent.id;
        activatePacketLossDisruption();
        System.out.println("[DRONE " + droneId + "] PACKET_LOSS triggered for event " + activeEvent.id
                + ". Dropping first ASSIGN_ACK.");
        return true;
    }

    private void sendAssignAck(String fireId) throws IOException {
        t.send(schedulerAddress, new Message(MessageType.ASSIGN_ACK, fireId, droneId, (FireEvent) null));
    }

    private DroneState beginTravelToCurrentTarget() {
        Point target = zonePoint(activeEvent == null ? BASE_ZONE_ID : sanitizeZoneId(activeEvent.zoneId));
        destX = target.getX();
        destY = target.getY();
        return new EnRouteState();
    }

    private DroneState beginReturnToBase(DroneState nextState) {
        destX = BASE_LOCATION.getX();
        destY = BASE_LOCATION.getY();
        return new ReturningToBaseState(nextState);
    }

    private boolean moveTowardDestination(double elapsedSeconds) {
        if (elapsedSeconds <= 0.0) {
            return false;
        }

        double effectiveElapsedSeconds = applyCorruptedMovementPause(elapsedSeconds);
        effectiveElapsedSeconds = applyPacketLossDisruption(effectiveElapsedSeconds);
        if (effectiveElapsedSeconds <= 0.0) {
            return false;
        }

        double dx = destX - posX;
        double dy = destY - posY;
        double distance = Math.sqrt(dx * dx + dy * dy);
        if (distance <= EPSILON) {
            posX = destX;
            posY = destY;
            currentZoneId = zoneIdForPosition(posX, posY);
            markPositionDirty();
            return true;
        }

        double travelDistance = CRUISE_SPEED_MPS * effectiveElapsedSeconds;
        if (travelDistance >= distance) {
            posX = destX;
            posY = destY;
            currentZoneId = zoneIdForPosition(posX, posY);
            if (activeEvent != null && !isAtBase()) {
                hasDepartedBaseForActiveEvent = true;
            }
            markPositionDirty();
            return true;
        }

        double ratio = travelDistance / distance;
        posX += dx * ratio;
        posY += dy * ratio;
        currentZoneId = zoneIdForPosition(posX, posY);
        if (activeEvent != null && !isAtBase()) {
            hasDepartedBaseForActiveEvent = true;
        }
        markPositionDirty();
        return false;
    }

    private boolean consumeActionTime(double elapsedSeconds) {
        if (remainingActionSeconds <= EPSILON) {
            return true;
        }

        remainingActionSeconds -= elapsedSeconds;
        return remainingActionSeconds <= EPSILON;
    }

    private synchronized void pauseForFault(FaultType faultType, double seconds) {
        pausedFault = faultType == null ? FaultType.NONE : faultType;
        pausedFaultRemainingSeconds = Math.max(pausedFaultRemainingSeconds, seconds);
    }

    private void activatePacketLossDisruption() {
        packetLossDisruptionActive = true;
        packetLossRemainingSeconds = Math.max(packetLossRemainingSeconds, PACKET_LOSS_TOTAL_SECONDS);
        packetLossBlackoutRemainingSeconds = Math.max(packetLossBlackoutRemainingSeconds, PACKET_LOSS_BLACKOUT_SECONDS);
    }

    private void activateCorruptedMovementPause() {
        corruptedMovementPauseActive = true;
        corruptedMovementPauseRemainingSeconds =
                Math.max(corruptedMovementPauseRemainingSeconds, CORRUPTED_MOVEMENT_STOP_SECONDS);
    }

    private double applyCorruptedMovementPause(double elapsedSeconds) {
        if (!corruptedMovementPauseActive || elapsedSeconds <= 0.0) {
            return elapsedSeconds;
        }

        double blocked = Math.min(elapsedSeconds, corruptedMovementPauseRemainingSeconds);
        corruptedMovementPauseRemainingSeconds -= blocked;
        double remaining = elapsedSeconds - blocked;

        if (corruptedMovementPauseRemainingSeconds <= EPSILON) {
            corruptedMovementPauseActive = false;
            corruptedMovementPauseRemainingSeconds = 0.0;
            System.out.println("[DRONE " + droneId + "] CORRUPTED_MESSAGE cleared. Resuming route.");
        }

        return remaining;
    }

    private double applyPacketLossDisruption(double elapsedSeconds) {
        if (!packetLossDisruptionActive || elapsedSeconds <= 0.0) {
            return elapsedSeconds;
        }

        double remaining = elapsedSeconds;
        double effective = 0.0;

        if (packetLossBlackoutRemainingSeconds > EPSILON) {
            double blackoutSlice = Math.min(remaining, packetLossBlackoutRemainingSeconds);
            packetLossBlackoutRemainingSeconds -= blackoutSlice;
            packetLossRemainingSeconds -= blackoutSlice;
            remaining -= blackoutSlice;
        }

        if (remaining > EPSILON && packetLossRemainingSeconds > EPSILON) {
            double degradedSlice = Math.min(remaining, packetLossRemainingSeconds);
            effective += degradedSlice * PACKET_LOSS_SLOW_FACTOR;
            packetLossRemainingSeconds -= degradedSlice;
            remaining -= degradedSlice;
        }

        if (remaining > EPSILON) {
            effective += remaining;
        }

        if (packetLossRemainingSeconds <= EPSILON) {
            packetLossDisruptionActive = false;
            packetLossRemainingSeconds = 0.0;
            packetLossBlackoutRemainingSeconds = 0.0;
            System.out.println("[DRONE " + droneId + "] PACKET_LOSS cleared. Navigation restored.");
        }

        return effective;
    }

    private synchronized boolean consumeFaultPause(double elapsedSeconds) {
        if (pausedFaultRemainingSeconds <= EPSILON) {
            pausedFault = FaultType.NONE;
            pausedFaultRemainingSeconds = 0.0;
            return false;
        }

        pausedFaultRemainingSeconds -= elapsedSeconds;
        if (pausedFaultRemainingSeconds <= EPSILON) {
            System.out.println("[DRONE " + droneId + "] " + pausedFault + " cleared. Resuming normal operation.");
            pausedFault = FaultType.NONE;
            pausedFaultRemainingSeconds = 0.0;
            return false;
        }
        return true;
    }

    private void refillAtBase() {
        // Base refill is the single repair point that clears transient nozzle-jam state.
        currentLitres = CAPACITY_LITRES;
        nozzleJamHandled = false;
        plannedDropLitres = 0.0;
        remainingActionSeconds = 0.0;
        System.out.println("[DRONE " + droneId + "] Base refill complete. Fault state reset.");
    }

    private void completeCurrentEvent() throws IOException {
        if (activeEvent == null) {
            return;
        }

        FireEvent completedEvent = activeEvent;
        completedCount++;
        t.send(schedulerAddress, new Message(MessageType.COMPLETE, completedEvent.id, droneId, completedEvent));
        activeEvent = null;
        remainingLitresForEvent = 0.0;
        plannedDropLitres = 0.0;
        remainingActionSeconds = 0.0;
        nozzleJamHandled = false;
        hasDepartedBaseForActiveEvent = false;
    }

    private void abandonCurrentEvent() {
        activeEvent = null;
        remainingLitresForEvent = 0.0;
        plannedDropLitres = 0.0;
        remainingActionSeconds = 0.0;
        nozzleJamHandled = false;
        hasDepartedBaseForActiveEvent = false;
    }

    private void sendStatusReport() throws IOException {
        DroneStatusReport report = new DroneStatusReport(
                droneId,
                status.operationState(),
                currentZoneId,
                currentTargetZoneId(),
                posX,
                posY,
                activeEvent == null ? null : activeEvent.id,
                activeEvent == null ? null : activeEvent.severity,
                activeEvent == null ? 0.0 : remainingLitresForEvent,
                currentLitres,
                CAPACITY_LITRES,
                completedCount
        );
        t.send(schedulerAddress, new Message(MessageType.DRONE_STATUS, droneId, droneId, report));
    }

    private int currentTargetZoneId() {
        return activeEvent == null ? currentZoneId : sanitizeZoneId(activeEvent.zoneId);
    }

    private static int sanitizeZoneId(int zoneId) {
        return Math.max(BASE_ZONE_ID, zoneId);
    }

    private Point zonePoint(int zoneId) {
        if (zoneId <= 0 || zoneId >= zones.size()) {
            return new Point(BASE_LOCATION);
        }
        return zones.get(zoneId).returnMidPoint();
    }

    private int zoneIdForPosition(double x, double y) {
        if (Math.abs(x - BASE_LOCATION.getX()) <= EPSILON && Math.abs(y - BASE_LOCATION.getY()) <= EPSILON) {
            return BASE_ZONE_ID;
        }

        int bestZone = BASE_ZONE_ID;
        double bestDistance = Double.MAX_VALUE;
        for (Zone zone : zones) {
            if (zone.getId() == BASE_ZONE_ID) {
                continue;
            }
            Point mid = zone.returnMidPoint();
            double dx = mid.getX() - x;
            double dy = mid.getY() - y;
            double distance = dx * dx + dy * dy;
            if (distance < bestDistance) {
                bestDistance = distance;
                bestZone = zone.getId();
            }
        }
        return bestZone;
    }

    private boolean isAtBase() {
        return Math.abs(posX - BASE_LOCATION.getX()) <= EPSILON && Math.abs(posY - BASE_LOCATION.getY()) <= EPSILON;
    }

    private double simulationElapsedSeconds(double elapsedRealSeconds) throws InterruptedException {
        if (simulationTimeScale == 0.0) {
            return 10_000.0;
        }

        return elapsedRealSeconds * simulationSpeed / simulationTimeScale;
    }

    private void markPositionDirty() {
        positionDirty = true;
    }

    private boolean drainPositionDirty() {
        boolean dirty = positionDirty;
        positionDirty = false;
        return dirty;
    }

    private static List<Zone> loadZones(File zoneInput) throws IOException {
        File input = zoneInput == null ? DEFAULT_ZONE_INPUT : zoneInput;
        if (!(input.exists() && input.isFile())) {
            throw new IOException("Input file not found: " + input.getPath());
        }

        ZoneCsvReader reader = new ZoneCsvReader();
        List<Zone> loaded = reader.read(input);
        if (loaded.isEmpty()) {
            throw new IOException("No zones found in " + input.getPath());
        }
        return new ArrayList<>(loaded);
    }

    private void shutdown() {
        running = false;
        if (commandListenerThread != null) {
            commandListenerThread.interrupt();
        }
        t.close();
    }

    private void requestShutdown() {
        running = false;
    }

    public Point getLocation() {
        return new Point((int) Math.round(posX), (int) Math.round(posY));
    }

    public Point getDestination() {
        return new Point((int) Math.round(destX), (int) Math.round(destY));
    }

    public double getCurrentLitres() {
        return currentLitres;
    }

    public DroneStatus getStatus() {
        return status;
    }

    public static void main(String[] args) {
        try {
            InetAddress schedulerHost = InetAddress.getByName(UdpConfig.DEFAULT_HOST);
            TransportAddress schedulerAddress = new TransportAddress(schedulerHost, UdpConfig.SCHEDULER_PORT);
            DatagramSocket socket = new DatagramSocket(0);
            String droneId = "DRONE-" + socket.getLocalPort();
            UdpTransport transport = new UdpTransport(socket, new MessageCodec());
            DroneSubsystem droneSubsystem = new DroneSubsystem(
                    transport,
                    DEFAULT_ZONE_INPUT,
                    schedulerAddress,
                    droneId
            );

            Thread droneThread = new Thread(droneSubsystem, droneId);
            droneThread.start();

            System.out.println("[DRONE-MAIN] " + droneId + " listening on UDP port " + socket.getLocalPort()
                    + " and targeting scheduler " + schedulerAddress);

            droneThread.join();
        } catch (IOException e) {
            System.out.println("[DRONE-MAIN] Failed to start drone transport: " + e.getMessage());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
