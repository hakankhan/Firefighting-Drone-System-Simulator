package transport;

// Demo-friendly default UDP ports.
public final class UdpConfig {
    public static final String DEFAULT_HOST = "127.0.0.1";
    public static final int SCHEDULER_PORT = 5000;
    //    public static final int DRONE_PORT = 5001;
    public static final int FIRE_PORT = 5002;
    public static final int MAX_PACKET_SIZE = 4096;

    private UdpConfig() {
    }
}
