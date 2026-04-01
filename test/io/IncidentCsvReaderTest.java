package io;

import model.EventType;
import model.FaultType;
import model.FireEvent;
import model.Severity;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInfo;

import java.io.File;
import java.io.FileWriter;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

public class IncidentCsvReaderTest {

    @Test
    public void read_parsesTwoEvents_andIdsIncrement() throws Exception {
        File f = File.createTempFile("incidents", ".csv");
        f.deleteOnExit();

        try (FileWriter w = new FileWriter(f)) {
            w.write("Time,Zone ID,Event type,Severity\n");
            w.write("14:03:15,1,FIRE_DETECTED,Low\n");
            w.write("14:10:00,2,DRONE_REQUEST,Moderate\n");
        }

        IncidentCsvReader r = new IncidentCsvReader();
        List<FireEvent> events = r.read(f);

        assertEquals(2, events.size());
        assertTrue(events.get(0).id.startsWith("FIRE-"));
        assertTrue(events.get(1).id.startsWith("FIRE-"));
        assertNotEquals(events.get(0).id, events.get(1).id);
        assertEquals(1, events.get(0).zoneId);
        assertEquals(2, events.get(1).zoneId);
        assertEquals(FaultType.NONE, events.get(0).faultType);
        assertEquals(FaultType.NONE, events.get(1).faultType);
    }

    @Test
    public void read_parsesFaultColumnWhenPresent() throws Exception {
        File f = File.createTempFile("incidents_fault", ".csv");
        f.deleteOnExit();

        try (FileWriter w = new FileWriter(f)) {
            w.write("Time,Zone ID,Event type,Severity,Fault\n");
            w.write("14:03:15,1,FIRE_DETECTED,Low,NOZZLE_JAMMED\n");
        }

        IncidentCsvReader r = new IncidentCsvReader();
        List<FireEvent> events = r.read(f);

        assertEquals(1, events.size());
        assertEquals(FaultType.NOZZLE_JAMMED, events.get(0).faultType);
    }

    @Test
    public void read_blankFaultColumnDefaultsToNone() throws Exception {
        File f = File.createTempFile("incidents_blank_fault", ".csv");
        f.deleteOnExit();

        try (FileWriter w = new FileWriter(f)) {
            w.write("Time,Zone ID,Event type,Severity,Fault\n");
            w.write("14:03:15,1,FIRE_DETECTED,Low,\n");
        }

        IncidentCsvReader r = new IncidentCsvReader();
        List<FireEvent> events = r.read(f);

        assertEquals(1, events.size());
        assertEquals(FaultType.NONE, events.get(0).faultType);
    }

    @Test
    public void read_throwsOnInvalidLine() throws Exception {
        File f = File.createTempFile("incidents_bad", ".csv");
        f.deleteOnExit();

        try (FileWriter w = new FileWriter(f)) {
            w.write("Time,Zone ID,Event type,Severity\n");
            w.write("14:03:15,1,FIRE_DETECTED\n"); // missing severity
        }

        IncidentCsvReader r = new IncidentCsvReader();
        assertThrows(Exception.class, () -> r.read(f));
    }

    @Test
    public void read_throwsOnInvalidFaultType() throws Exception {
        File f = File.createTempFile("incidents_bad_fault", ".csv");
        f.deleteOnExit();

        try (FileWriter w = new FileWriter(f)) {
            w.write("Time,Zone ID,Event type,Severity,Fault\n");
            w.write("14:03:15,1,FIRE_DETECTED,Low,BAD_FAULT\n");
        }

        IncidentCsvReader r = new IncidentCsvReader();
        assertThrows(Exception.class, () -> r.read(f));
    }

    @AfterEach
    public void afterEachTest(TestInfo info) {
        System.out.println("[TEST PASSED] " + info.getDisplayName());
    }
}
