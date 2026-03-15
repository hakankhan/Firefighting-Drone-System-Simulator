package io;

import model.*;

import java.awt.*;
import java.io.*;
import java.util.*;
import java.util.List;

// Read fire/drone events from a CSV file and converts them into renderZones objects
public class ZoneCsvReader {

    // Read the CSV file and returns a list of renderZones objects
    public List<Zone> read(File file) throws IOException {
        List<Zone> zones = new ArrayList<>();
        Zone base = new Zone(0, new Point(0, 0), new Point(75, 75));
        zones.add(base);
        // Try ensures the file is closed automatically
        try (BufferedReader br = new BufferedReader(new FileReader(file))) {
            String line;
            int lineNo = 0;

            // Read the file line by line
            while ((line = br.readLine()) != null) {
                lineNo++;
                line = line.trim();

                // Skip empty lines, comments or header row
                if (line.isEmpty() || line.startsWith("#") || line.startsWith("Zone ID")) continue;

                // accept comma OR whitespace
                String[] p = line.contains(",") ? line.split("\\s*,\\s*") : line.split("\\s+");

                // Each zone must have exactly 3 fields
                if (p.length != 3) throw new IOException("Line " + lineNo + " invalid: " + line);

                // Parse individual fields
                int id = Integer.parseInt(p[0]);
                Point topLeft = parsePoint(p[1]);
                Point bottomRight = parsePoint(p[2]);
                zones.add(new Zone(id, topLeft, bottomRight));
            }
        }
        return zones;
    }

    private static Point parsePoint(String pointStr) {
        // split into its x and y component
        String[] coordinate = pointStr.replaceAll("[()]", "").split(";");
        // convert to int and return a point obj
        return new Point(Integer.parseInt(coordinate[0]), Integer.parseInt(coordinate[1]));
    }
}
