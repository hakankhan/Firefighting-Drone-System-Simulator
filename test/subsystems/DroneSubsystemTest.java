package subsystems;

import model.EventType;
import model.FireEvent;
import model.Message;
import model.MessageType;
import model.Severity;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInfo;
import transport.Endpoint;
import transport.InMemoryTransport;
import transport.Transport;

import static org.junit.jupiter.api.Assertions.*;

public class DroneSubsystemTest {

    @Test
    public void testDronePollsSchedulerWhenNoTask() throws Exception {
        Transport transport = new InMemoryTransport();

        DroneSubsystem drone = new DroneSubsystem(transport);
        Thread droneThread = new Thread(drone, "DroneTestThread");
        droneThread.start();

        // The drone subsystem polls the scheduler
        Message poll1 = transport.receive(Endpoint.SCHEDULER);
        assertEquals(MessageType.POLL, poll1.type);

        // The scheduler in this case, replies with NO_TASK
        transport.send(Endpoint.DRONE, new Message(MessageType.NO_TASK, "none", null));

        // The drone should poll again after it sleeps
        Message poll2 = transport.receive(Endpoint.SCHEDULER);
        assertEquals(MessageType.POLL, poll2.type);

        // Cleanup
        droneThread.interrupt();
        droneThread.join(1000);
        assertFalse(droneThread.isAlive(), "Drone thread should terminate after interrupt");
    }

    @Test
    public void testDroneSendsArrivedAndCompleteDuringService() throws Exception {
        Transport transport = new InMemoryTransport();

        DroneSubsystem drone = new DroneSubsystem(transport, 0.0);
        Thread droneThread = new Thread(drone, "DroneServiceTestThread");
        droneThread.start();

        Message poll = transport.receive(Endpoint.SCHEDULER);
        assertEquals(MessageType.POLL, poll.type);

        FireEvent event = new FireEvent("E1", "14:03:15", 1, EventType.FIRE_DETECTED, Severity.Low);
        transport.send(Endpoint.DRONE, new Message(MessageType.ASSIGNMENT, event.id, event));

        Message arrived = transport.receive(Endpoint.SCHEDULER);
        assertEquals(MessageType.DRONE_ARRIVED, arrived.type);
        assertEquals(event.id, arrived.correlationId);

        Message complete = transport.receive(Endpoint.SCHEDULER);
        assertEquals(MessageType.COMPLETE, complete.type);
        assertEquals(event.id, complete.correlationId);

        droneThread.interrupt();
        droneThread.join(1000);
        assertFalse(droneThread.isAlive(), "Drone thread should terminate after interrupt");
    }

    @AfterEach
    public void afterEachTest(TestInfo info) {
        System.out.println("[TEST PASSED] " + info.getDisplayName());
    }
}
