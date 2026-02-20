package subsystems;

import model.Message;
import model.MessageType;
import org.junit.jupiter.api.Test;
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
}

