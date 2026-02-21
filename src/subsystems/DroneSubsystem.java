package subsystems;

import io.ZoneCsvReader;
import model.FireEvent;
import model.Message;
import model.MessageType;
import model.Zone;
import transport.Endpoint;
import transport.Transport;

import java.awt.*;
import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

public class DroneSubsystem implements Runnable {
    private static final double EPSILON = 0.0001;
    private static final long IDLE_NO_TASK_SLEEP_MS = 300L;
    // Reads zone configuration
    private static List<Zone> zones;

    static {
        File zoneInput = new File("data/Sample_zone_file.csv");
        if (!(zoneInput.exists() && zoneInput.isFile())) {
            System.out.println("[APP] Input file not found: " + zoneInput.getPath());
        }
        ZoneCsvReader reader = new ZoneCsvReader();
        try {
            zones = new ArrayList<>();
            zones = reader.read(zoneInput);
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
    }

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

    // DroneState interface which is used to implement all the different drone states (idle, en-route, dropping, etc.)
    private interface DroneState {
        DroneState step(DroneSubsystem drone) throws InterruptedException;

        DroneStatus status();
    }

    // When drone idle, it polls the scheduler for an assignment
    private static class IdleState implements DroneState {
        @Override
        public DroneState step(DroneSubsystem drone) throws InterruptedException {
            FireEvent assignment = drone.pollSchedulerForAssignment(true);
            if (assignment == null) {
                return this;
            }

            // If there's a drone assignment from scheduler, start it
            drone.startEvent(assignment);
            return new EnRouteState();
        }

        @Override
        public DroneStatus status() {
            return DroneStatus.IDLE;
        }
    }

    // EnRouteState simulates drone travel and notifies scheduler once drone has arrived
    private static class EnRouteState implements DroneState {
        @Override
        public DroneState step(DroneSubsystem drone) throws InterruptedException {
            // Determine zone to travel to and the time it takes to get there
            int destinationZone = sanitizeZoneId(drone.activeEvent.zoneId);
            double travelSeconds = travelTimeSecondsBetweenZones(drone.currentZoneId, destinationZone);

            System.out.printf("[DRONE] Traveling Zone %d -> Zone %d (%.2fs)%n",
                    drone.currentZoneId, destinationZone, travelSeconds);

            drone.destination = zonePoint(destinationZone);
            drone.sleepSeconds(travelSeconds);

            drone.currentZoneId = destinationZone;
            drone.location = drone.destination;

            // Let the scheduler know the drone has arrived to the fire event location
            drone.t.send(Endpoint.SCHEDULER,
                    new Message(MessageType.DRONE_ARRIVED, drone.activeEvent.id, drone.activeEvent));
            System.out.println("[DRONE] Sent DRONE_ARRIVED for event " + drone.activeEvent.id);
            return new DroppingAgentState();
        }

        @Override
        public DroneStatus status() {
            return DroneStatus.EN_ROUTE;
        }
    }

    // This state performs the dropping of the agent. If we've dropped needed amount of agent, send 'complete' message to Scheduler
    private static class DroppingAgentState implements DroneState {
        @Override
        public DroneState step(DroneSubsystem drone) throws InterruptedException {
            // Calculate how much agent to drop and how long it'll take
            double drop = Math.min(drone.remainingLitresForEvent, drone.currentLitres);
            double dropSeconds = NOZZLE_OPEN_SECONDS + (drop / DROP_RATE_LPS);

            System.out.printf("[DRONE] Dropping %.2fL at Zone %d (%.2fs)%n",
                    drop, drone.currentZoneId, dropSeconds);
            drone.sleepSeconds(dropSeconds);

            drone.remainingLitresForEvent -= drop;
            drone.currentLitres -= drop;

            // If we're not done servicing the event, head back to base to refill
            if (drone.remainingLitresForEvent > EPSILON) {
                return new ReturningToBaseState(new RefillAtBaseState(new EnRouteState()));
            }

            // Send COMPLETE message to scheduler to let it know we're done servicing the fire event
            drone.t.send(Endpoint.SCHEDULER,
                    new Message(MessageType.COMPLETE, drone.activeEvent.id, drone.activeEvent));
            System.out.println("[DRONE] Sent COMPLETE for event " + drone.activeEvent.id);

            // If we've finished with current fire event, and still have agent leftover, check if next assignment and start it if so
            if (drone.currentLitres > EPSILON) {
                FireEvent nextAssignment = drone.pollSchedulerForAssignment(false);
                if (nextAssignment != null) {
                    drone.startEvent(nextAssignment);
                    return new EnRouteState();
                }
            }

            // Otherwise if no new assignment, just return to base
            drone.activeEvent = null;
            return new ReturningToBaseState(new RefillAtBaseState(new IdleState()));
        }

        @Override
        public DroneStatus status() {
            return DroneStatus.DROPPING_AGENT;
        }
    }

    // Handles movement back to base
    private static class ReturningToBaseState implements DroneState {
        private final DroneState next;

        private ReturningToBaseState(DroneState next) {
            this.next = next;
        }

        @Override
        public DroneState step(DroneSubsystem drone) throws InterruptedException {
            double travelSeconds = travelTimeSecondsBetweenZones(drone.currentZoneId, BASE_ZONE_ID);
            System.out.printf("[DRONE] Returning Zone %d -> BASE (%.2fs)%n", drone.currentZoneId, travelSeconds);

            drone.destination = zonePoint(BASE_ZONE_ID);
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

    // Handles drone refilling agent at base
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

    // A 'zone id' for base and also its location as a coordinate (50, 50)
    private static final int BASE_ZONE_ID = 0;
    private static final Point BASE_LOCATION = new Point(50, 50);

    // These are constant values about the drone that we got in iteration 0
    private static final double CAPACITY_LITRES = 11.69;
    private static final double CRUISE_SPEED_MPS = 15.67; // 'MPS' refers to m/s
    private static final double NOZZLE_OPEN_SECONDS = 0.30;
    private static final double DROP_RATE_LPS = 0.67; // 'LPS' refers to L/s
    private volatile Point location; // Current drone location which gui can read
    private volatile Point destination; // The destination the drone is headed to

    // Calculating the travel time from base to zone one in seconds
    private static final double BASE_TIME_TO_TRAVEL_ONE_ZONE_SECONDS = computeBaseTimeToTravelOneZoneSeconds();

    // Transport object used so the subsystems can communicate with each other
    private final Transport t;
    private final double simulationTimeScale; // 1.0 for real time, 0 for tests. Allows test to be instant

    // How many litres the drone is currently carrying
    private double currentLitres = CAPACITY_LITRES;
    private double remainingLitresForEvent;
    private FireEvent activeEvent;
    private int currentZoneId = BASE_ZONE_ID;
    private DroneState state = new IdleState();
    private volatile DroneStatus status = DroneStatus.IDLE;

    // Allow for simulation speed control (in GUI)
    private volatile int simulationSpeed = 1;
    private final Object speedLock = new Object();

    public void setSimulationSpeed(int speed) {
        int clamped = Math.max(0, speed);
        synchronized (speedLock) {
            simulationSpeed = clamped;
            if (simulationSpeed > 0) speedLock.notifyAll();
        }
    }


    public DroneSubsystem(Transport t) {
        this(t, 1.0);
    }

    public DroneSubsystem(Transport t, double simulationTimeScale) {
        this.t = t;
        this.simulationTimeScale = Math.max(0.0, simulationTimeScale);
        location = new Point(BASE_LOCATION);
        destination = new Point(BASE_LOCATION);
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
            System.out.println("[DRONE] Interrupted, shutting down.");
        }
    }

    // Drone polling the scheduler for an assignment
    private FireEvent pollSchedulerForAssignment(boolean sleepOnNoTask) throws InterruptedException {
        t.send(Endpoint.SCHEDULER, new Message(MessageType.POLL, "poll", null));

        // If no task, sleep for a duration of time
        Message reply = t.receive(Endpoint.DRONE);
        if (reply.type == MessageType.NO_TASK) {
            if (sleepOnNoTask) {
                Thread.sleep(IDLE_NO_TASK_SLEEP_MS);
            }
            return null;
        }

        // If for whatever reason reply isnt an assignment, ignore
        if (reply.type != MessageType.ASSIGNMENT) {
            return null;
        }

        // If the scheduler doesn't reply with a FireEvent, ignore, otherwise return the event
        if (!(reply.payload instanceof FireEvent event)) {
            System.out.println("[DRONE] Received ASSIGNMENT with invalid payload.");
            return null;
        }
        return event;
    }

    // Start the event that the drone receives from polling scheduler
    private void startEvent(FireEvent event) {
        activeEvent = event;
        remainingLitresForEvent = event.severity.litres;
        System.out.println("[DRONE] Received ASSIGNMENT: " + event);
        System.out.printf("[DRONE] Event %s requires %.2fL of agent%n", event.id, remainingLitresForEvent);
    }

    // Normalizes invalid (negative) zone ids to be 0 (base)
    private static int sanitizeZoneId(int zoneId) {
        return Math.max(BASE_ZONE_ID, zoneId);
    }

    // Convert a zone id into a map coordinate (,) for the drone to travel to and provide updates
    private static Point zonePoint(int zoneId) {
        // If zoneId is 0, that's the base
        if (zoneId <= 0) {
            return new Point(BASE_LOCATION);
        } else {
            return zones.get(zoneId - 1).returnMidPoint();
        }
    }

    private void refillAtBase() {
        currentLitres = CAPACITY_LITRES; // Assume an instant refill for iteration 1
        System.out.printf("[DRONE] Refilled at BASE to %.2fL%n", currentLitres);
    }

    private static double travelTimeSecondsBetweenZones(int fromZoneId, int toZoneId) {
        int from = sanitizeZoneId(fromZoneId);
        int to = sanitizeZoneId(toZoneId);
        return Math.abs(to - from) * BASE_TIME_TO_TRAVEL_ONE_ZONE_SECONDS;
    }

    private static double computeBaseTimeToTravelOneZoneSeconds() {
        // Divide the Euclidean distance by the drones cruise speed
        Point zone1 = zones.get(0).returnMidPoint();
        double dx = zone1.x - BASE_LOCATION.getX();
        double dy = zone1.y - BASE_LOCATION.getY();
        double dist = Math.sqrt(dx * dx + dy * dy);
        return dist / CRUISE_SPEED_MPS;
    }

    private void sleepSeconds(double seconds) throws InterruptedException {
        if (simulationTimeScale == 0.0) return; // keep fast-test behavior

        int speedSnapshot;
        synchronized (speedLock) {
            while (simulationSpeed == 0) speedLock.wait(); // pause
            speedSnapshot = simulationSpeed;
        }

        long ms = (long) Math.round(seconds * 1000.0 * simulationTimeScale / speedSnapshot);
        if (ms > 0) Thread.sleep(ms);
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
}
