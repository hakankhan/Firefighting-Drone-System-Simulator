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
                String[] p = line.contains(",") ? line.split("\\s*,\\s*") : line.split("\\s+");

                // Each event must have exactly 4 fields
                if (p.length != 4) throw new IOException("Line " + lineNo + " invalid: " + line);

                // Parse individual fields
                String time = p[0];
                int zone = Integer.parseInt(p[1]);
                EventType type = EventType.valueOf(p[2]);
                Severity sev = Severity.valueOf(p[3]);

                // Create and store the FireEvent
                String id = "FIRE-" + nextEventId++;
                events.add(new FireEvent(id, time, zone, type, sev));
            }
        }
        return events;
    }
}
