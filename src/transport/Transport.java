package transport;
import model.Message;

public interface Transport {
    void send(Endpoint to, Message msg) throws InterruptedException;
    Message receive(Endpoint me) throws InterruptedException;
}
