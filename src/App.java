import io.IncidentCsvReader;
import subsystems.DroneSubsystem;
import subsystems.FireIncidentSubsystem;
import subsystems.SchedulerSubsystem;
import transport.InMemoryTransport;
import transport.Transport;

import java.io.File;

public class App {
    public static void main(String[] args) {
        Transport t = new InMemoryTransport();

        // Default input csv file containing the events needs to be provided at that path
        File input = new File("data/Sample_event_file.csv");

        // If the file isn't provided, terminate the program before creating and starting the threads
        if ( !(input.exists() && input.isFile()) ) {
            System.out.println("[APP] Input file not found: " + input.getPath());
            return;
        }

        // Create the threads (subsystems) and start them. Each Subsystem is passed in the same Transport object, so they can communicate with each other
        Thread schedulerThread = new Thread(new SchedulerSubsystem(t), "Scheduler");
        Thread droneThread = new Thread(new DroneSubsystem(t), "Drone");
        Thread fireThread = new Thread(new FireIncidentSubsystem(t, new IncidentCsvReader(), input), "FireIncident");

        schedulerThread.start();
        droneThread.start();
        fireThread.start();

        // End the program once all the input events have been completed (The fireThread will exit)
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

