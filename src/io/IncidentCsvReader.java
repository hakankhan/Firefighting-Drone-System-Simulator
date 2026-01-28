package io;
import model.*;
import java.io.*;
import java.util.*;

public class IncidentCsvReader {

    public List<FireEvent> read(File file) throws IOException {
        List<FireEvent> events = new ArrayList<>();
        try (BufferedReader br = new BufferedReader(new FileReader(file))) {
            String line;
            int lineNo = 0;
            while ((line = br.readLine()) != null) {
                lineNo++;
                line = line.trim();
                if (line.isEmpty() || line.startsWith("#") || line.startsWith("Time")) continue;

                // accept comma OR whitespace
                String[] p = line.contains(",") ? line.split("\\s*,\\s*") : line.split("\\s+");
                if (p.length != 4) throw new IOException("Line " + lineNo + " invalid: " + line);

                String time = p[0];
                int zone = Integer.parseInt(p[1]);
                EventType type = EventType.valueOf(p[2]);
                Severity sev = Severity.valueOf(p[3]);

                String id = UUID.randomUUID().toString();
                events.add(new FireEvent(id, time, zone, type, sev));
            }
        }
        return events;
    }
}
