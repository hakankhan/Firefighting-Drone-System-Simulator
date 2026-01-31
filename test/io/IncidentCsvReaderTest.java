package io;

import model.EventType;
import model.FireEvent;
import model.Severity;
import org.junit.jupiter.api.Test;

import java.io.File;
import java.io.FileWriter;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

public class IncidentCsvReaderTest {

    @Test
    public void testReadValidCsvFile() throws Exception {
        // Create a temporary CSV file
        File tempFile = File.createTempFile("incident_test", ".csv");
        tempFile.deleteOnExit();
        try (FileWriter writer = new FileWriter(tempFile)) {
            writer.write("Time,Zone ID,Event type,Severity\n");
            writer.write("14:03:15,3,FIRE_DETECTED,High\n");
            writer.write("14:10:00,7,DRONE_REQUEST,Moderate\n");
        }

        IncidentCsvReader reader = new IncidentCsvReader();

        // The read() method in IncidentCsvReader returns a list of FireEvents
        List<FireEvent> events = reader.read(tempFile);

        // Assert that the correct num of events was extracted from file
        assertEquals(2, events.size());

        // Assert that the details of the two extracted events are correct
        FireEvent e1 = events.get(0);
        assertEquals("14:03:15", e1.time);
        assertEquals(3, e1.zoneId);
        assertEquals(EventType.FIRE_DETECTED, e1.type);
        assertEquals(Severity.High, e1.severity);

        FireEvent e2 = events.get(1);
        assertEquals("14:10:00", e2.time);
        assertEquals(7, e2.zoneId);
        assertEquals(EventType.DRONE_REQUEST, e2.type);
        assertEquals(Severity.Moderate, e2.severity);

        // Make sure the uuid is generated and unique for each event
        assertNotNull(e1.id);
        assertNotNull(e2.id);
        assertNotEquals(e1.id, e2.id);
    }
}

