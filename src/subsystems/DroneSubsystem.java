package subsystems;

import model.FireEvent;
import model.Message;
import model.MessageType;
import transport.Endpoint;
import transport.Transport;

import java.awt.*;

public class DroneSubsystem implements Runnable {
    // These are constant values about the drone that we got in iteration 0
    private static final double CAPACITY_LITRES = 11.69;
    private static final double CRUISE_SPEED_MPS = 15.67; // 'MPS' refers to m/s
    private static final double NOZZLE_OPEN_SECONDS = 0.30;
    private static final double DROP_RATE_LPS = 0.67; // 'LPS' refers to L/s
    private Point location, destination;

    // These are the zone1 center coordinates
    private static final double ZONE1_CENTER_X = 350.0;
    private static final double ZONE1_CENTER_Y = 300.0;

    // Calculating the travel time from base to zone one in seconds
    private static final double BASE_TIME_TO_TRAVEL_ONE_ZONE_SECONDS = computeBaseTimeToTravelOneZoneSeconds();

    // Transport object used so the subsystems can communicate with each other
    private final Transport t;

    // How many litres the drone is currently carrying
    private double currentLitres = CAPACITY_LITRES;

    public DroneSubsystem(Transport t) {
        this.t = t;
        location = new Point(50, 50);
    }

    @Override
    public void run() {
        try {
            while (!Thread.currentThread().isInterrupted()) {
                // Poll the scheduler for events that need servicing
                t.send(Endpoint.SCHEDULER, new Message(MessageType.POLL, "poll", null));

                // Wait for scheduler reply
                Message reply = t.receive(Endpoint.DRONE);

                // If there's currently no events, then sleep for 300ms and continue
                if (reply.type == MessageType.NO_TASK) {
                    Thread.sleep(300);
                    continue;
                }

                if (reply.type != MessageType.ASSIGNMENT) {
                    continue;
                }

                FireEvent event = (FireEvent) reply.payload;
                System.out.println("[DRONE] Received ASSIGNMENT: " + event);

                // Simulate the drone servicing the event, depending on the severity it may require multiple trips from base to zone
                serviceEvent(event);

                // Once fire event has been serviced by the drone, send the completion back to scheduler (who'll eventually send to FireIncidentSubsystem)
                t.send(Endpoint.SCHEDULER, new Message(MessageType.COMPLETE, event.id, event));
                System.out.println("[DRONE] Sent COMPLETE for event " + event.id);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            System.out.println("[DRONE] Interrupted, shutting down.");
        } catch (ClassCastException e) {
            System.out.println("[DRONE] Bad payload type for ASSIGNMENT. " + e.getMessage());
        }
    }

    private void serviceEvent(FireEvent event) throws InterruptedException {
        double required = event.severity.litres;
        System.out.println("[DRONE] This assignment will require a total of " + required + "L of water/foam");

        while (required > 0.0001) {
            // We make sure we have firefighting agent, if not then refill at base
            if (currentLitres < 0.0001) {
                refillAtBase();
            }

            // Travel from the base to the zone
            double travelSeconds = travelTimeSecondsToZone(event.zoneId);
            System.out.printf("[DRONE] Traveling BASE -> Zone %d (%.2fs)%n", event.zoneId, travelSeconds);
            destination = new Point(500, 500);
            sleepSeconds(travelSeconds);

            // Drop the required amount of agent (or if we have less than required, then just drop all we have)
            double drop = Math.min(required, currentLitres);
            double dropSeconds = NOZZLE_OPEN_SECONDS + (drop / DROP_RATE_LPS);
            System.out.printf("[DRONE] Dropping %.2fL at Zone %d (%.2fs)%n", drop, event.zoneId, dropSeconds);
            sleepSeconds(dropSeconds);

            // Update the required amount now needed for the fire event and also how many litres the drone is now carrying
            required -= drop; //
            currentLitres -= drop;

            // Once we've dropped the agent, travel back to base
            System.out.printf("[DRONE] Returning Zone %d -> BASE (%.2fs)%n", event.zoneId, travelSeconds);
            sleepSeconds(travelSeconds);

            // Refill at base if we're out of agent
            if (required > 0.0001) {
                refillAtBase();
            }
        }
    }

    private void refillAtBase() {
        currentLitres = CAPACITY_LITRES; // Assume an instant refill for iteration 1
        System.out.printf("[DRONE] Refilled at BASE to %.2fL%n", currentLitres);
    }

    private static double travelTimeSecondsToZone(int zoneId) {
        if (zoneId <= 0) return 0.0;
        return zoneId * BASE_TIME_TO_TRAVEL_ONE_ZONE_SECONDS;
    }

    private static double computeBaseTimeToTravelOneZoneSeconds() {
        // Divide the Euclidean distance by the drones cruise speed
        double dist = Math.sqrt(ZONE1_CENTER_X * ZONE1_CENTER_X + ZONE1_CENTER_Y * ZONE1_CENTER_Y); // sqrt of: ( (350-0)^2 ) + ( (300-0)^2 )
        return dist / CRUISE_SPEED_MPS;
    }

    private static void sleepSeconds(double seconds) throws InterruptedException {
        long ms = (long) Math.round(seconds * 1000.0);
        if (ms > 0) Thread.sleep(ms);
    }

    public Point getLocation() {
        return location;
    }
}

