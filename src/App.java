import gui.GUI;
import subsystems.SchedulerSubsystem;
import transport.Transport;
import transport.UdpConfig;
import transport.UdpTransport;

import java.io.File;
import java.io.IOException;

public class App {
    public static void main(String[] args) {
        File zoneInput = new File("data/Sample_zone_file.csv");

        if (!(zoneInput.exists() && zoneInput.isFile())) {
            System.out.println("[APP] Input file not found: " + zoneInput.getPath());
            return;
        }

        try {
            Transport t = new UdpTransport(UdpConfig.SCHEDULER_PORT);

            GUI gui = new GUI();

            SchedulerSubsystem schedSubsys = new SchedulerSubsystem(t, zoneInput);
            Thread schedulerThread = new Thread(schedSubsys, "Scheduler");
            schedulerThread.start();
            gui.setSchedulerSubsys(schedSubsys);

            System.out.println("[APP] Scheduler listening on UDP port " + UdpConfig.SCHEDULER_PORT);

            schedulerThread.join();
        } catch (IOException e) {
            System.out.println("[APP] Failed to start scheduler transport: " + e.getMessage());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
