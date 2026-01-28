package transport;
import model.Message;

import java.util.EnumMap;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;

public class InMemoryTransport implements Transport {
    private final EnumMap<Endpoint, BlockingQueue<Message>> q = new EnumMap<>(Endpoint.class);

    public InMemoryTransport() {
        for (Endpoint e : Endpoint.values()) q.put(e, new LinkedBlockingQueue<>());
    }

    public void send(Endpoint to, Message msg) throws InterruptedException { q.get(to).put(msg); }
    public Message receive(Endpoint me) throws InterruptedException { return q.get(me).take(); }
}
