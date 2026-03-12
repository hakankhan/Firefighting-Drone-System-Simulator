package subsystems;

import io.ZoneCsvReader;
import model.FireEvent;
import model.Message;
import model.MessageType;
import model.Zone;
import transport.ReceivedMessage;
import transport.Transport;
import transport.TransportAddress;
import transport.UdpConfig;
import transport.UdpTransport;

import java.awt.*;
import java.io.File;
import java.io.IOException;
import java.net.InetAddress;
import java.util.ArrayList;
import java.util.List;

public class DroneSubsystem implements Runnable {
    private static final String DEFAULT_DRONE_ID = "DRONE-1";
    private static final double EPSILON = 0.0001;
    private static final long IDLE_NO_TASK_SLEEP_MS = 300L;
    private static final int BASE_ZONE_ID = 0;
    private static final Point BASE_LOCATION = new Point(50, 50);
    private static final double CAPACITY_LITRES = 11.69;
    private static final double CRUISE_SPEED_MPS = 15.67;
    private static final double NOZZLE_OPEN_SECONDS = 0.30;
    private static final double DROP_RATE_LPS = 0.67;
    private static final File DEFAULT_ZONE_INPUT = new File("data/Sample_zone_file.csv");

    public enum DroneStatus {
        IDLE("Idle"),
        EN_ROUTE("En Route"),
        DROPPING_AGENT("Dropping Agent"),
        RETURNING_TO_BASE("Returning To Base"),
        REFILLING("Refilling");

        private final String label;

        DroneStatus(String label) {
            this.label = label;
        }

        public String label() {
            return label;
        }
    }

    private interface DroneState {
        DroneState step(DroneSubsystem drone) throws IOException, InterruptedException;

        DroneStatus status();
    }

    private static class IdleState implements DroneState {
        @Override
        public DroneState step(DroneSubsystem drone) throws IOException, InterruptedException {
            FireEvent assignment = drone.pollSchedulerForAssignment(true);
            if (assignment == null) {
                return this;
            }

            drone.startEvent(assignment);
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
            int destinationZone = sanitizeZoneId(drone.activeEvent.zoneId);
            double travelSeconds = drone.travelTimeSecondsBetweenZones(drone.currentZoneId, destinationZone);

            System.out.printf("[DRONE %s] Traveling Zone %d -> Zone %d (%.2fs)%n",
                    drone.droneId, drone.currentZoneId, destinationZone, travelSeconds);

            drone.destination = drone.zonePoint(destinationZone);
            drone.sleepSeconds(travelSeconds);

            drone.currentZoneId = destinationZone;
            drone.location = drone.destination;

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

    private static class DroppingAgentState implements DroneState {
        @Override
        public DroneState step(DroneSubsystem drone) throws IOException, InterruptedException {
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

            drone.t.send(drone.schedulerAddress,
                    new Message(MessageType.COMPLETE, drone.activeEvent.id, drone.droneId, drone.activeEvent));
            System.out.println("[DRONE " + drone.droneId + "] Sent COMPLETE for event " + drone.activeEvent.id);

            if (drone.currentLitres > EPSILON) {
                FireEvent nextAssignment = drone.pollSchedulerForAssignment(false);
                if (nextAssignment != null) {
                    drone.startEvent(nextAssignment);
                    return new EnRouteState();
                }
            }

            drone.activeEvent = null;
            return new ReturningToBaseState(new RefillAtBaseState(new IdleState()));
        }

        @Override
        public DroneStatus status() {
            return DroneStatus.DROPPING_AGENT;
        }
    }

    private static class ReturningToBaseState implements DroneState {
        private final DroneState next;

        private ReturningToBaseState(DroneState next) {
            this.next = next;
        }

        @Override
        public DroneState step(DroneSubsystem drone) throws InterruptedException {
            double travelSeconds = drone.travelTimeSecondsBetweenZones(drone.currentZoneId, BASE_ZONE_ID);
            System.out.printf("[DRONE %s] Returning Zone %d -> BASE (%.2fs)%n",
                    drone.droneId, drone.currentZoneId, travelSeconds);

            drone.destination = drone.zonePoint(BASE_ZONE_ID);
            drone.sleepSeconds(travelSeconds);

            drone.currentZoneId = BASE_ZONE_ID;
            drone.location = drone.destination;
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
        public DroneState step(DroneSubsystem drone) {
            drone.refillAtBase();
            return next;
        }

        @Override
        public DroneStatus status() {
            return DroneStatus.REFILLING;
        }
    }

    private final Transport t;
    private final TransportAddress schedulerAddress;
    private final String droneId;
    private final double simulationTimeScale;
    private final List<Zone> zones;
    private final double baseTimeToTravelOneZoneSeconds;
    private volatile Point location;
    private volatile Point destination;
    private double currentLitres = CAPACITY_LITRES;
    private double remainingLitresForEvent;
    private FireEvent activeEvent;
    private int currentZoneId = BASE_ZONE_ID;
    private DroneState state = new IdleState();
    private volatile DroneStatus status = DroneStatus.IDLE;
    private volatile int simulationSpeed = 1;
    private final Object speedLock = new Object();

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
            while (!Thread.currentThread().isInterrupted()) {
                status = state.status();
                state = state.step(this);
                status = state.status();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            System.out.println("[DRONE " + droneId + "] Interrupted, shutting down.");
        } catch (IOException e) {
            System.out.println("[DRONE " + droneId + "] Transport error: " + e.getMessage());
        } finally {
            t.close();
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

    private FireEvent pollSchedulerForAssignment(boolean sleepOnNoTask) throws IOException, InterruptedException {
        if (schedulerAddress == null) {
            throw new IOException("Scheduler address not configured for drone " + droneId);
        }

        t.send(schedulerAddress, new Message(MessageType.POLL, "poll", droneId, null));

        while (!Thread.currentThread().isInterrupted()) {
            ReceivedMessage received = t.receive();
            if (!received.sender.equals(schedulerAddress)) {
                System.out.println("[DRONE " + droneId + "] Ignored packet from unexpected sender " + received.sender);
                continue;
            }

            Message reply = received.message;
            if (reply.type == MessageType.NO_TASK) {
                if (sleepOnNoTask) {
                    Thread.sleep(IDLE_NO_TASK_SLEEP_MS);
                }
                return null;
            }

            if (reply.type != MessageType.ASSIGNMENT) {
                System.out.println("[DRONE " + droneId + "] Ignored message type: " + reply.type);
                continue;
            }

            if (reply.fireEvent == null) {
                System.out.println("[DRONE " + droneId + "] Received ASSIGNMENT with invalid fire event.");
                return null;
            }
            return reply.fireEvent;
        }

        return null;
    }

    private void startEvent(FireEvent event) {
        activeEvent = event;
        remainingLitresForEvent = event.severity.litres;
        System.out.println("[DRONE " + droneId + "] Received ASSIGNMENT: " + event);
        System.out.printf("[DRONE %s] Event %s requires %.2fL of agent%n", droneId, event.id, remainingLitresForEvent);
    }

    private static int sanitizeZoneId(int zoneId) {
        return Math.max(BASE_ZONE_ID, zoneId);
    }

    private Point zonePoint(int zoneId) {
        if (zoneId <= 0) {
            return new Point(BASE_LOCATION);
        }
        return zones.get(zoneId - 1).returnMidPoint();
    }

    private void refillAtBase() {
        currentLitres = CAPACITY_LITRES;
        System.out.printf("[DRONE %s] Refilled at BASE to %.2fL%n", droneId, currentLitres);
    }

    private double travelTimeSecondsBetweenZones(int fromZoneId, int toZoneId) {
        int from = sanitizeZoneId(fromZoneId);
        int to = sanitizeZoneId(toZoneId);
        return Math.abs(to - from) * baseTimeToTravelOneZoneSeconds;
    }

    private double computeBaseTimeToTravelOneZoneSeconds() {
        Point zone1 = zones.get(0).returnMidPoint();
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

    public Point getLocation() {
        return new Point(location);
    }

    public Point getDestination() {
        return new Point(destination);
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
            UdpTransport transport = new UdpTransport(UdpConfig.DRONE_PORT);
            DroneSubsystem droneSubsystem = new DroneSubsystem(
                    transport,
                    DEFAULT_ZONE_INPUT,
                    schedulerAddress,
                    DEFAULT_DRONE_ID
            );

            Thread droneThread = new Thread(droneSubsystem, DEFAULT_DRONE_ID);
            droneThread.start();

            System.out.println("[DRONE-MAIN] " + DEFAULT_DRONE_ID + " listening on UDP port " + UdpConfig.DRONE_PORT
                    + " and targeting scheduler " + schedulerAddress);

            droneThread.join();
        } catch (IOException e) {
            System.out.println("[DRONE-MAIN] Failed to start drone transport: " + e.getMessage());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
