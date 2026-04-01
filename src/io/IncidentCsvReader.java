package io;

import model.*;

import java.io.*;
import java.util.*;

// Read fire/drone events from a CSV file and converts them into FireEvent objects
public class IncidentCsvReader {
    // Read the CSV file and returns a list of FireEvent objects
    private int nextEventId = 1;

    public List<FireEvent> read(File file) throws IOException {
        List<FireEvent> events = new ArrayList<>();

        // Try ensures the file is closed automatically
        try (BufferedReader br = new BufferedReader(new FileReader(file))) {
            String line;
            int lineNo = 0;

            // Read the file line by line
            while ((line = br.readLine()) != null) {
                lineNo++;
                line = line.trim();

                // Skip empty lines, comments or header row
                if (line.isEmpty() || line.startsWith("#") || line.startsWith("Time")) continue;

                // accept comma OR whitespace
                String[] p = line.contains(",") ? line.split("\\s*,\\s*", -1) : line.split("\\s+");

                // Accept line length of 4 (no fault type) or 5 (fault type added to the event)
                if (p.length != 4 && p.length != 5) {
                    throw new IOException("Line " + lineNo + " invalid: " + line);
                }

                // Parse individual fields
                String time = p[0];
                int zone = Integer.parseInt(p[1]);
                EventType type = EventType.valueOf(p[2]);
                Severity sev = Severity.valueOf(p[3]);
                FaultType faultType = p.length == 5 ? parseFaultType(p[4], lineNo) : FaultType.NONE;

                // Create and store the FireEvent
                String id = "FIRE-" + nextEventId++;
                events.add(new FireEvent(id, time, zone, type, sev, faultType));
            }
        }
        return events;
    }

    private FaultType parseFaultType(String value, int lineNo) throws IOException {
        if (value == null || value.isBlank()) {
            return FaultType.NONE;
        }

        try {
            return FaultType.valueOf(value);
        } catch (IllegalArgumentException e) {
            throw new IOException("Line " + lineNo + " invalid fault type: " + value, e);
        }
    }
}
