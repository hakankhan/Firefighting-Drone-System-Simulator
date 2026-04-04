import subsystems.DroneSubsystem;

public class App {
    public static void main(String[] args) {
        Thread[] t = new Thread[10];
        for (int i = 0; i < 10; i++) {
            Thread thread = new Thread(() -> {
                DroneSubsystem.main(null);
            });
            thread.start();
        }
    }
}
