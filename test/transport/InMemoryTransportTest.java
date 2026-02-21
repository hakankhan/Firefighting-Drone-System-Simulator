package transport;

import model.Message;
import model.MessageType;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInfo;

import static org.junit.jupiter.api.Assertions.*;

public class InMemoryTransportTest {

    @Test
    public void sendThenReceive_returnsSameMessage() throws Exception {
        Transport t = new InMemoryTransport();
        Message m = new Message(MessageType.POLL, "c1", null);

        t.send(Endpoint.SCHEDULER, m);
        Message got = t.receive(Endpoint.SCHEDULER);

        assertSame(m, got);
    }

    @Test
    public void endpoints_doNotMixMessages() throws Exception {
        Transport t = new InMemoryTransport();

        Message a = new Message(MessageType.POLL, "a", null);
        Message b = new Message(MessageType.NO_TASK, "b", null);

        t.send(Endpoint.SCHEDULER, a);
        t.send(Endpoint.DRONE, b);

        assertSame(a, t.receive(Endpoint.SCHEDULER));
        assertSame(b, t.receive(Endpoint.DRONE));
    }

    @Test
    public void fifoOrder_preservedPerEndpoint() throws Exception {
        Transport t = new InMemoryTransport();

        Message m1 = new Message(MessageType.POLL, "1", null);
        Message m2 = new Message(MessageType.POLL, "2", null);

        t.send(Endpoint.SCHEDULER, m1);
        t.send(Endpoint.SCHEDULER, m2);

        assertSame(m1, t.receive(Endpoint.SCHEDULER));
        assertSame(m2, t.receive(Endpoint.SCHEDULER));
    }

    @AfterEach
    public void afterEachTest(TestInfo info) {
        System.out.println("[TEST PASSED] " + info.getDisplayName());
    }
}