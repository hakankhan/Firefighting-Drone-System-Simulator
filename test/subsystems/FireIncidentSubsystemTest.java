package subsystems;

import io.IncidentCsvReader;
import model.Message;
import model.MessageType;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInfo;
import transport.Endpoint;
import transport.InMemoryTransport;
import transport.Transport;

import java.io.File;
import java.io.FileWriter;

import static org.junit.jupiter.api.Assertions.*;

public class FireIncidentSubsystemTest {

    @Test
    public void testFireIncidentSubsystemSendsAndReceivesMessages() throws Exception {
        // Transport class which will be shared between the test and the FireIncidentSubsystem object
        Transport transport = new InMemoryTransport();

        // Create a temporary CSV file for this test, delete it once test completes
        File tempFile = File.createTempFile("fire_test", ".csv");
        tempFile.deleteOnExit();
        try (FileWriter writer = new FileWriter(tempFile)) {
            writer.write("Time,Zone ID,Event type,Severity\n");
            writer.write("14:03:15,1,FIRE_DETECTED,Low\n");
            writer.write("14:10:00,2,DRONE_REQUEST,Moderate\n");
        }

        // Create an instance of FireIncidentSubsystem and create/start the thread
        FireIncidentSubsystem fireSubsystem =
                new FireIncidentSubsystem(transport, new IncidentCsvReader(), tempFile);

        Thread fireThread = new Thread(fireSubsystem);
        fireThread.start();

        // This test will act as the scheduler, receiving FIRE_EVENT messages
        Message m1 = transport.receive(Endpoint.SCHEDULER);
        assertEquals(MessageType.FIRE_EVENT, m1.type);

        Message m2 = transport.receive(Endpoint.SCHEDULER);
        assertEquals(MessageType.FIRE_EVENT, m2.type);

        // Send the COMPLETE messages back to the Fire subsystem
        transport.send(Endpoint.FIRE, new Message(MessageType.COMPLETE, m1.correlationId, m1.payload));
        transport.send(Endpoint.FIRE, new Message(MessageType.COMPLETE, m2.correlationId, m2.payload));

        // The Fire subsystem thread should terminate once all the fire events in the input file have been completed
        fireThread.join(1000);
        assertFalse(fireThread.isAlive(), "FireIncidentSubsystem thread should have terminated");
    }

    @AfterEach
    public void afterEachTest(TestInfo info) {
        System.out.println("[TEST PASSED] " + info.getDisplayName());
    }
}

