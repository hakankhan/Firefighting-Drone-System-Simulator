package transport;
import model.Message;

import java.util.EnumMap;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;

// In-memory transport implementation used for Iteration 1 (no UDP yet)
public class InMemoryTransport implements Transport {
    // One blocking queue per endpoint
    private final EnumMap<Endpoint, BlockingQueue<Message>> q = new EnumMap<>(Endpoint.class);

    // Initialize a queue for each endpoint
    public InMemoryTransport() {
        for (Endpoint e : Endpoint.values()) q.put(e, new LinkedBlockingQueue<>());
    }

    // Send a message to a specific endpoint
    public void send(Endpoint to, Message msg) throws InterruptedException { q.get(to).put(msg); }
    // Receive a message for the given endpoint (blocks if none available)
    public Message receive(Endpoint me) throws InterruptedException { return q.get(me).take(); }
}
