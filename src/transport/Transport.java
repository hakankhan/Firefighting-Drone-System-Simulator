package transport;
import model.Message;

// Transport interface to abstract communication mechanism (In-memory now, UDP in later iterations)
public interface Transport {
    // Send a message to an endpoint
    void send(Endpoint to, Message msg) throws InterruptedException;
    // Receive a message for an endpoint
    Message receive(Endpoint me) throws InterruptedException;
}
