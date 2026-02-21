package subsystems;

import model.*;
import transport.*;
import io.ZoneCsvReader;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.atomic.AtomicInteger;

// Scheduler acts as the server that coordinates between FireIncident and Drone subsystems
public class SchedulerSubsystem implements Runnable {
    private final Transport t;
    private final BlockingQueue<FireEvent> queue = new LinkedBlockingQueue<>();
    private final ZoneCsvReader reader;
    private final File zoneInput;
    private List<Zone> zones;
    private final AtomicInteger inProgress = new AtomicInteger(0); // Use AtomicInteger to ensure mutual exclusion between Scheduler and GUI threads

    // Queue to store incoming fire events until a drone is available
    public SchedulerSubsystem(Transport t, File zoneInput) {
        this.t = t;
        reader = new ZoneCsvReader();
        this.zoneInput = zoneInput;
        zones = new ArrayList<>();
    }

    public void run() {
        try {
            zones = reader.read(zoneInput);

            // Continuously listen for incoming messages
            while (true) {
                Message m = t.receive(Endpoint.SCHEDULER);

                switch (m.type) {
                    // Store incoming fire events
                    case FIRE_EVENT -> queue.put((FireEvent) m.payload);
                    case POLL -> { // Drone is asking if there is work available
                        FireEvent next = queue.poll();
                        if (next == null) {
                            t.send(Endpoint.DRONE, new Message(MessageType.NO_TASK, "none", null)); // No work available
                        } else {
                            inProgress.incrementAndGet();
                            t.send(Endpoint.DRONE, new Message(MessageType.ASSIGNMENT, next.id, next)); // Assign next event to the drone
                        }
                    }
                    // Handle 'ARRIVED' message from drone (Added ARRIVED to show drone state progression, needed for iteration 2)
                    case ARRIVED -> System.out.println("[SCHEDULER] Drone arrived at zone for event " + m.correlationId);
                    // Drone reports task completion
                    case COMPLETE -> {
                        inProgress.updateAndGet(count -> Math.max(0, count - 1));
                        t.send(Endpoint.FIRE, m);  // forward to FireIncident
                    }
                }
            }
        } catch (InterruptedException | IOException e) {
            Thread.currentThread().interrupt();
        }
    }

    public List<Zone> getZones() {
        return zones;
    }

    // Return the total num of events (events waiting to be serviced and those currently being serviced)
    public int getActiveIncidentCount() {
        return queue.size() + inProgress.get();
    }
}
