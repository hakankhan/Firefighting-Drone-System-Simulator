package subsystems;

import gui.GUI;
import model.*;
import transport.*;
import io.ZoneCsvReader;

import java.io.File;
import java.io.IOException;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;

// Scheduler acts as the server that coordinates between FireIncident and Drone subsystems
public class SchedulerSubsystem implements Runnable {
    private final Transport t;
    private final BlockingQueue<FireEvent> queue = new LinkedBlockingQueue<>();
    private final GUI gui;
    private final ZoneCsvReader reader;
    private final File zoneInput;

    // Queue to store incoming fire events until a drone is available
    public SchedulerSubsystem(Transport t, GUI gui, File zoneInput) {
        this.gui = gui;
        this.t = t;
        reader = new ZoneCsvReader();
        this.zoneInput = zoneInput;
    }

    public void run() {
        try {
            List<Zone> zones = reader.read(zoneInput);

            // mock fire event. DELETE LATER
            zones.getFirst().setFire(new FireEvent("1", "1", 1, EventType.FIRE_DETECTED, Severity.High));
            gui.addZones(zones);

            // Continuously listen for incoming messages
            while (true) {
                Message m = t.receive(Endpoint.SCHEDULER);

                switch (m.type) {
                    // Store incoming fire events
                    case FIRE_EVENT -> queue.put((FireEvent) m.payload);
                    case POLL -> { // Drone is asking if there is work available
                        FireEvent next = queue.poll();
                        if (next == null)
                            t.send(Endpoint.DRONE, new Message(MessageType.NO_TASK, "none", null)); // No work available
                        else
                            t.send(Endpoint.DRONE, new Message(MessageType.ASSIGNMENT, next.id, next)); // Assign next event to the drone
                    }
                    // Drone reports task completion
                    case COMPLETE -> {
                        t.send(Endpoint.FIRE, m);  // forward to FireIncident
                    }
                }
            }
        } catch (InterruptedException | IOException e) {
            Thread.currentThread().interrupt();
        }
    }
}
