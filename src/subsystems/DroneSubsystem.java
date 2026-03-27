package subsystems;

import io.ZoneCsvReader;
import model.DroneOperationState;
import model.DroneStatusReport;
import model.FaultType;
import model.FireEvent;
import model.Message;
import model.MessageType;
import model.Zone;
import transport.MessageCodec;
import transport.ReceivedMessage;
import transport.Transport;
import transport.TransportAddress;
import transport.UdpConfig;
import transport.UdpTransport;

import java.awt.*;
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
    private boolean isNozzleJammed = false;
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
        DroneState step(DroneSubsystem drone) throws IOException, InterruptedException;

        DroneStatus status();
    }

    private static class IdleState implements DroneState {
        @Override
        public DroneState step(DroneSubsystem drone) throws IOException, InterruptedException {
            Message command = drone.takeNextSchedulerCommand();
            // If Scheduler instructs drone to return to base, do so
            if (command.type == MessageType.RETURN_TO_BASE) {
                System.out.println("[DRONE " + drone.droneId + "] Received RETURN_TO_BASE.");
                return new ReturningToBaseState(new RefillAtBaseState(new IdleState()));
            }

            if (!drone.isAssignmentCommand(command.type) && command.type != MessageType.REROUTE) {
                System.out.println("[DRONE " + drone.droneId + "] Ignored message type: " + command.type);
                return this;
            }

            if (command.fireEvent == null) {
                System.out.println("[DRONE " + drone.droneId + "] Received " + command.type + " with invalid fire event.");
                return this;
            }

            drone.startEvent(command.fireEvent, command.type);
            if (drone.shouldDropFirstAck(command.type)) {
                System.out.println("[DRONE " + drone.droneId + "] Simulating packet loss for ASSIGN_ACK on event "
                        + command.fireEvent.id);
                return new WaitingRetryState(command.fireEvent.id);
            }

            if (drone.isAssignmentCommand(command.type)) {
                drone.sendAssignAck(command.fireEvent.id);
            }
            return new EnRouteState();
        }

        @Override
        public DroneStatus status() {
            return DroneStatus.IDLE;
        }
    }

    private static class EnRouteState implements DroneState {
        @Override
        public DroneState step(DroneSubsystem drone) throws IOException, InterruptedException {
            if (drone.activeEvent == null) {
                return new IdleState();
            }
            if (drone.activeEvent.faultType == FaultType.DRONE_STUCK_MID_FLIGHT){
                return new StuckState();
            }

            drone.applyPendingRouteCommands();
            int destinationZone = sanitizeZoneId(drone.activeEvent.zoneId);

            while (drone.currentZoneId != destinationZone) {
                drone.applyPendingRouteCommands();
                destinationZone = sanitizeZoneId(drone.activeEvent.zoneId);
                if (drone.currentZoneId == destinationZone) {
                    break;
                }

                int nextZone = drone.currentZoneId + Integer.signum(destinationZone - drone.currentZoneId);
                drone.travelToAdjacentZone(nextZone);
            }

            if (drone.activeEvent == null) {
                return new IdleState();
            }

            drone.t.send(drone.schedulerAddress,
                    new Message(MessageType.DRONE_ARRIVED, drone.activeEvent.id, drone.droneId, drone.activeEvent));
            System.out.println("[DRONE " + drone.droneId + "] Sent DRONE_ARRIVED for event " + drone.activeEvent.id);
            return new DroppingAgentState();
        }

        @Override
        public DroneStatus status() {
            return DroneStatus.EN_ROUTE;
        }
    }

    private static class WaitingRetryState implements DroneState {
        private final String fireId;

        private WaitingRetryState(String fireId) {
            this.fireId = fireId;
        }

        @Override
        public DroneState step(DroneSubsystem drone) throws IOException, InterruptedException {
            Message command = drone.takeNextSchedulerCommand();

            if (command.type == MessageType.RETURN_TO_BASE) {
                System.out.println("[DRONE " + drone.droneId + "] Received RETURN_TO_BASE while waiting for retry.");
                return new ReturningToBaseState(new RefillAtBaseState(new IdleState()));
            }

            if (!drone.isAssignmentCommand(command.type)) {
                System.out.println("[DRONE " + drone.droneId + "] Ignored message type while waiting for retry: "
                        + command.type);
                return this;
            }

            if (command.fireEvent == null) {
                System.out.println("[DRONE " + drone.droneId + "] Received retry ASSIGN with invalid fire event.");
                return this;
            }

            if (fireId.equals(command.fireEvent.id)) {
                drone.startEvent(command.fireEvent, command.type);
                drone.sendAssignAck(command.fireEvent.id);
                return new EnRouteState();
            }

            System.out.println("[DRONE " + drone.droneId + "] Ignored ASSIGN for different fire while waiting for retry: "
                    + command.fireEvent.id);
            return this;
        }

        @Override
        public DroneStatus status() {
            return DroneStatus.WAITING_RETRY;
        }
    }

    private static class DroppingAgentState implements DroneState {
        @Override
        public DroneState step(DroneSubsystem drone) throws IOException, InterruptedException {
            if (drone.activeEvent == null) {
                return new IdleState();
            }

            if (drone.isNozzleJammed){
                return new NozzleStuckState();
            }

            double drop = Math.min(drone.remainingLitresForEvent, drone.currentLitres);
            double dropSeconds = NOZZLE_OPEN_SECONDS + (drop / DROP_RATE_LPS);

            System.out.printf("[DRONE %s] Dropping %.2fL at Zone %d (%.2fs)%n",
                    drone.droneId, drop, drone.currentZoneId, dropSeconds);
            drone.sleepSeconds(dropSeconds);

            drone.remainingLitresForEvent -= drop;
            drone.currentLitres -= drop;

            if (drone.remainingLitresForEvent > EPSILON) {
                return new ReturningToBaseState(new RefillAtBaseState(new EnRouteState()));
            }

            FireEvent completedEvent = drone.activeEvent;
            drone.completedCount++;
            drone.t.send(drone.schedulerAddress,
                    new Message(MessageType.COMPLETE, completedEvent.id, drone.droneId, completedEvent));
            System.out.println("[DRONE " + drone.droneId + "] Sent COMPLETE for event " + completedEvent.id);

            drone.activeEvent = null;
            drone.remainingLitresForEvent = 0.0;

            if (drone.currentLitres > EPSILON) {
                return new IdleState();
            }

            return new ReturningToBaseState(new RefillAtBaseState(new IdleState()));
        }

        @Override
        public DroneStatus status() {
            return DroneStatus.DROPPING_AGENT;
        }
    }

    private static class NozzleStuckState implements DroneState{
        @Override
        public DroneState step(DroneSubsystem drone) throws IOException, InterruptedException {
            drone.sleepSeconds(2);
            return new ReturningToBaseState(new RefillAtBaseState(new EnRouteState()));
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
        public DroneState step(DroneSubsystem drone) throws IOException, InterruptedException {
            while (drone.currentZoneId != BASE_ZONE_ID) {
                int nextZone = drone.currentZoneId + Integer.signum(BASE_ZONE_ID - drone.currentZoneId);
                drone.travelToAdjacentZone(nextZone);
            }
            return next;
        }

        @Override
        public DroneStatus status() {
            return DroneStatus.RETURNING_TO_BASE;
        }
    }

    private static class RefillAtBaseState implements DroneState {
        private final DroneState next;

        private RefillAtBaseState(DroneState next) {
            this.next = next;
        }

        @Override
        public DroneState step(DroneSubsystem drone) throws IOException {
            drone.refillAtBase();
            drone.sendStatusReport();
            return next;
        }

        @Override
        public DroneStatus status() {
            return DroneStatus.REFILLING;
        }
    }

    private static class StuckState implements DroneState{
        @Override
        public DroneState step(DroneSubsystem drone) throws IOException {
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
    private final double baseTimeToTravelOneZoneSeconds;
    private final BlockingQueue<Message> schedulerCommands = new LinkedBlockingQueue<>();
    private final Object speedLock = new Object();
    private volatile Point location;
    private volatile Point destination;
    private volatile DroneStatus status = DroneStatus.IDLE;
    private volatile int simulationSpeed = 1;
    private volatile boolean running = true;
    private Thread commandListenerThread;
    private double currentLitres = CAPACITY_LITRES;
    private double remainingLitresForEvent;
    private FireEvent activeEvent;
    private int currentZoneId = BASE_ZONE_ID;
    private int completedCount;
    private DroneState state = new IdleState();
    private String packetLossSimulatedFireId;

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
        this.baseTimeToTravelOneZoneSeconds = computeBaseTimeToTravelOneZoneSeconds();
        this.location = new Point(BASE_LOCATION);
        this.destination = new Point(BASE_LOCATION);
    }

    @Override
    public void run() {
        try {
            if (schedulerAddress == null) {
                throw new IOException("Scheduler address not configured for drone " + droneId);
            }

            startCommandListener();
            sendStatusReport();

            while (!Thread.currentThread().isInterrupted()) {
                DroneState previousState = state;
                DroneState nextState = state.step(this);
                state = nextState;
                DroneStatus newStatus = nextState.status();
                boolean stateChanged = previousState.status() != newStatus;
                status = newStatus;

                if (stateChanged) {
                    sendStatusReport();
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            System.out.println("[DRONE " + droneId + "] Interrupted, shutting down.");
        } catch (IOException e) {
            System.out.println("[DRONE " + droneId + "] Transport error: " + e.getMessage());
        } finally {
            shutdown();
        }
    }

    public void setSimulationSpeed(int speed) {
        int clamped = Math.max(0, speed);
        synchronized (speedLock) {
            simulationSpeed = clamped;
            if (simulationSpeed > 0) {
                speedLock.notifyAll();
            }
        }
    }

    private void startCommandListener() {
        commandListenerThread = new Thread(() -> {
            while (running && !Thread.currentThread().isInterrupted()) {
                try {
                    ReceivedMessage received = t.receive();
                    if (received.message == null) {
                        continue;
                    }
                    if (!received.sender.equals(schedulerAddress)) {
                        System.out.println("[DRONE " + droneId + "] Ignored packet from unexpected sender " + received.sender);
                        continue;
                    }

                    Message message = received.message;
                    if (message.type == MessageType.ASSIGN
                            || message.type == MessageType.ASSIGNMENT
                            || message.type == MessageType.REROUTE
                            || message.type == MessageType.RETURN_TO_BASE) {
                        schedulerCommands.put(message);
                    } else {
                        System.out.println("[DRONE " + droneId + "] Ignored message type: " + message.type);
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

    private Message takeNextSchedulerCommand() throws InterruptedException {
        return schedulerCommands.take();
    }

    private void applyPendingRouteCommands() throws IOException {
        Message latestReroute = null;
        Message next;
        while ((next = schedulerCommands.poll()) != null) {
            if (next.type == MessageType.REROUTE) {
                latestReroute = next;
            } else if (isAssignmentCommand(next.type)
                    && activeEvent != null
                    && next.fireEvent != null
                    && activeEvent.id.equals(next.fireEvent.id)) {
                sendAssignAck(next.fireEvent.id);
            }
        }

        if (latestReroute != null && latestReroute.fireEvent != null) {
            startEvent(latestReroute.fireEvent, latestReroute.type);
            sendStatusReport();
        }
    }

    private void startEvent(FireEvent event, MessageType messageType) {
        FireEvent previousEvent = this.activeEvent;
        this.activeEvent = event;
        this.remainingLitresForEvent = event.severity.litres;
        if (activeEvent.faultType == FaultType.NOZZLE_JAMMED){
            isNozzleJammed = true;
        }

        if (messageType == MessageType.REROUTE && previousEvent != null) {
            System.out.println("[DRONE " + droneId + "] Rerouted from " + previousEvent.id + " to " + event.id);
        } else {
            System.out.println("[DRONE " + droneId + "] Received " + messageType + ": " + event);
        }

        System.out.printf("[DRONE %s] Event %s requires %.2fL of agent%n", droneId, event.id, remainingLitresForEvent);
    }

    private boolean isAssignmentCommand(MessageType messageType) {
        return messageType == MessageType.ASSIGN || messageType == MessageType.ASSIGNMENT;
    }

    private boolean shouldDropFirstAck(MessageType messageType) {
        if (messageType != MessageType.ASSIGN || activeEvent == null) {
            return false;
        }

        if (activeEvent.faultType != FaultType.PACKET_LOSS) {
            return false;
        }

        if (activeEvent.id.equals(packetLossSimulatedFireId)) {
            return false;
        }

        packetLossSimulatedFireId = activeEvent.id;
        return true;
    }

    private void sendAssignAck(String fireId) throws IOException {
        t.send(schedulerAddress, new Message(MessageType.ASSIGN_ACK, fireId, droneId, (FireEvent) null));
        System.out.println("[DRONE " + droneId + "] Sent ASSIGN_ACK for event " + fireId);
    }

    private void travelToAdjacentZone(int nextZone) throws IOException, InterruptedException {
        System.out.printf("[DRONE %s] Traveling Zone %d -> Zone %d (%.2fs)%n",
                droneId, currentZoneId, nextZone, baseTimeToTravelOneZoneSeconds);

        destination = zonePoint(nextZone);
        sleepSeconds(baseTimeToTravelOneZoneSeconds);
        currentZoneId = nextZone;
        location = destination;
        sendStatusReport();
    }

    private void refillAtBase() {
        isNozzleJammed = false;
        currentLitres = CAPACITY_LITRES;
        System.out.printf("[DRONE %s] Refilled at BASE to %.2fL%n", droneId, currentLitres);
    }

    private void sendStatusReport() throws IOException {
        DroneStatusReport report = new DroneStatusReport(
                droneId,
                status.operationState(),
                currentZoneId,
                currentTargetZoneId(),
                activeEvent == null ? null : activeEvent.id,
                activeEvent == null ? null : activeEvent.severity,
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

    private double computeBaseTimeToTravelOneZoneSeconds() {
        Point zone1 = zones.get(1).returnMidPoint();
        double dx = zone1.x - BASE_LOCATION.getX();
        double dy = zone1.y - BASE_LOCATION.getY();
        double dist = Math.sqrt(dx * dx + dy * dy);
        return dist / CRUISE_SPEED_MPS;
    }

    private void sleepSeconds(double seconds) throws InterruptedException {
        if (simulationTimeScale == 0.0) {
            return;
        }

        int speedSnapshot;
        synchronized (speedLock) {
            while (simulationSpeed == 0) {
                speedLock.wait();
            }
            speedSnapshot = simulationSpeed;
        }

        long ms = (long) Math.round(seconds * 1000.0 * simulationTimeScale / speedSnapshot);
        if (ms > 0) {
            Thread.sleep(ms);
        }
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
