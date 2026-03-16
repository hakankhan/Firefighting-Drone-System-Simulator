package transport;

import model.Message;

import java.io.IOException;

// Transport abstraction for process-to-process messaging.
public interface Transport {
    void send(TransportAddress to, Message msg) throws IOException;

    ReceivedMessage receive() throws IOException;

    void close();
}
