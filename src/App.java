import subsystems.DroneSubsystem;

public class App {
    private static final int NUM_DRONES = 3;

    public static void main(String[] args) {
        Thread[] t = new Thread[NUM_DRONES];
        for (int i = 0; i < NUM_DRONES; i++) {
            Thread thread = new Thread(() -> {
                DroneSubsystem.main(null);
            });
            thread.start();
        }
    }
}
