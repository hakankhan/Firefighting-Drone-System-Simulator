import gui.GUI;
import io.IncidentCsvReader;
import subsystems.DroneSubsystem;
import subsystems.FireIncidentSubsystem;
import subsystems.SchedulerSubsystem;
import transport.InMemoryTransport;
import transport.Transport;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

public class App {
    public static void main(String[] args) {
        Transport t = new InMemoryTransport();

        // Default eventInput csv file containing the events needs to be provided at that path
        File eventInput = new File("data/Sample_event_file.csv");
        File zoneInput = new File("data/Sample_zone_file.csv");

        // If the file isn't provided, terminate the program before creating and starting the threads
        if (!(eventInput.exists() && eventInput.isFile())) {
            System.out.println("[APP] Input file not found: " + eventInput.getPath());
            return;
        }
        if (!(zoneInput.exists() && zoneInput.isFile())) {
            System.out.println("[APP] Input file not found: " + zoneInput.getPath());
            return;
        }


        GUI gui = new GUI();

        // Create the threads (subsystems) and start them. Each Subsystem is passed in the same Transport object, so they can communicate with each other
        SchedulerSubsystem schedSubsys = new SchedulerSubsystem(t, zoneInput);
        Thread schedulerThread = new Thread(schedSubsys, "Scheduler");
        schedulerThread.start();
        gui.setSchedulerSubsys(schedSubsys);

        List<DroneSubsystem> drones = new ArrayList<>();
        File zoneInputDrone = new File("data/Sample_zone_file.csv");
        DroneSubsystem drone = new DroneSubsystem(t);
        drones.add(drone);
        Thread droneThread = new Thread(drone, "Drone");
        droneThread.start();
        gui.setDrones(drones);

        FireIncidentSubsystem fireSubsys = new FireIncidentSubsystem(t, new IncidentCsvReader(), eventInput);
        Thread fireThread = new Thread(fireSubsys, "FireIncident");
        fireThread.start();
        gui.setFireSubsys(fireSubsys);


        // End the program once all the eventInput events have been completed (The fireThread will exit)
        try {
            // Pause the main thread until the fireThread is done. Once this thread is done it means we've handled all the events
            fireThread.join();

            // Stop the 2 other threads (drone and scheduler), now that FireIncidentSubsystem (fireThread) is complete
            droneThread.interrupt();
            schedulerThread.interrupt();

            // Give the drone and scheduler thread 1 second each to stop before continuing this thread
            droneThread.join(1000);
            schedulerThread.join(1000);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }

        System.out.println("[APP] Done.");
    }
}

