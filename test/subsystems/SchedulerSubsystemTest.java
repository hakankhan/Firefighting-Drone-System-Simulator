package subsystems;

import model.*;
import org.junit.jupiter.api.Test;
import transport.Endpoint;
import transport.InMemoryTransport;
import transport.Transport;

import java.io.File;
import java.io.FileWriter;

import static org.junit.jupiter.api.Assertions.*;

public class SchedulerSubsystemTest {

    @Test
    public void testSchedulerAssignsAndForwards() throws Exception {
        // This test verifies the initial setup of the Scheduler, it's receiving of fire events, drone polling of the scheduler, and ensuring it forwards correct messages to fire subsystem
        Transport transport = new InMemoryTransport();

        // Create a temporary zones csv file
        File zoneFile = File.createTempFile("zones_test", ".csv");
        zoneFile.deleteOnExit();
        try (FileWriter w = new FileWriter(zoneFile)) {
            w.write("Zone ID,Zone Start,Zone End\n");
            w.write("1,(0;0),(700;600)\n");
            w.write("2,(0;600),(650;1500)\n");
        }

        // Create a gui instance for the SchedulerSubsystem constructor
        gui.GUI gui = new gui.GUI();

        // Create scheduler, and create/start thread
        SchedulerSubsystem scheduler = new SchedulerSubsystem(transport, gui, zoneFile);
        Thread schedulerThread = new Thread(scheduler, "SchedulerTestThread");
        schedulerThread.start();

        // Send a FIRE_EVENT to scheduler
        FireEvent fe = new FireEvent("E1", "14:03:15", 1, EventType.FIRE_DETECTED, Severity.Low);
        transport.send(Endpoint.SCHEDULER, new Message(MessageType.FIRE_EVENT, fe.id, fe));

        // Poll for work
        transport.send(Endpoint.SCHEDULER, new Message(MessageType.POLL, "poll", null));

        // Since there's a fire event received, the scheduler should send an assignment to the drone
        Message assignment = transport.receive(Endpoint.DRONE);
        assertEquals(MessageType.ASSIGNMENT, assignment.type);
        assertEquals(fe.id, assignment.correlationId);
        assertNotNull(assignment.payload);
        assertTrue(assignment.payload instanceof FireEvent);

        // The drone would send a complete message to the scheduler, make sure it gets forwarded to fire incident subsystem
        transport.send(Endpoint.SCHEDULER, new Message(MessageType.COMPLETE, fe.id, fe));
        Message forwarded = transport.receive(Endpoint.FIRE);

        assertEquals(MessageType.COMPLETE, forwarded.type);
        assertEquals(fe.id, forwarded.correlationId);

        // Cleanup
        schedulerThread.interrupt();
        schedulerThread.join(500);
    }
}

