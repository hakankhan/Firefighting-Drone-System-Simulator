package gui;

import model.DroneStatusReport;
import model.DroneOperationState;
import model.FaultType;
import model.FireEvent;
import model.Zone;

import javax.swing.*;
import java.awt.*;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public class RenderPanel extends JPanel {
    private static final Color PACKET_LOSS_COLOR = new Color(245, 166, 35);
    private static final Color CORRUPTED_MESSAGE_RING = new Color(214, 69, 65);

    private static final Color DEFAULT_DRONE_COLOR = Color.RED;
    private static final Color DROPPING_AGENT_COLOR = Color.BLUE;
    private static final Color STUCK_COLOR = Color.DARK_GRAY;
    private static final Color NOZZLE_JAMMED_COLOR = Color.MAGENTA;
    private int scale;
    private List<Zone> zones;

    // temporary colours
    private Color zoneColor = new Color(0, 100, 255);
    private Color fireColor = Color.ORANGE;
    private boolean showLabels = true;
    private Map<String, DroneStatusReport> drones;
    private Map<String, FaultType> liveFaults;

    public RenderPanel(int scale) {
        this.scale = scale;
        setBackground(Color.WHITE);
        setOpaque(true);
        drones = new HashMap<>();
        liveFaults = new HashMap<>();
    }

    public void setZones(List<Zone> zones) {
        this.zones = zones;
        repaint();
    }

    @Override
    protected void paintComponent(Graphics g) {
        super.paintComponent(g);
        Graphics2D g2d = (Graphics2D) g;

        paintZones(g2d);
//        paintFires(g2d);
        paintDrones(g2d);
    }

    private void paintZones(Graphics2D g2d) {
        if (zones == null) return;

        for (Zone zone : zones) {
            paintZone(g2d, zone);
        }
    }

    private void paintZone(Graphics2D g2d, Zone zone) {
        Point[] boundingBox = zone.getBoundingBox();
        double actualScale = scale / 100.0;

        int x = (int) ((int) boundingBox[0].getX() * actualScale);
        int y = (int) ((int) boundingBox[0].getY() * actualScale);
        int width = (int) ((int) (boundingBox[1].getX() * actualScale - x));
        int height = (int) ((int) (boundingBox[1].getY() * actualScale - y));

        // fill
        g2d.setColor(new Color(zoneColor.getRed(), zoneColor.getGreen(),
                zoneColor.getBlue(), 40));
        g2d.fillRect(x, y, width, height);

        // border
        g2d.setColor(zoneColor);
        g2d.setStroke(new BasicStroke(2));
        g2d.drawRect(x, y, width, height);

        if (zone.getFire() != null) {
            FireEvent fire = zone.getFire();
            g2d.setColor(fireColor);
            Point mid = zone.returnMidPoint();
            for (int i = fire.severity.litres; i >= 0; i -= 10) {
                double halfSize = (i * 10 * actualScale) / 2.0;
                g2d.setColor(new Color(fireColor.getRed(), fireColor.getGreen() - (80 - i * 2), 0));
                g2d.fillRect(
                        (int) (mid.getX() * actualScale - halfSize),
                        (int) (mid.getY() * actualScale - halfSize),
                        (int) (i * 10 * actualScale),
                        (int) (i * 10 * actualScale)
                );

            }
        }

        // label
        if (showLabels) {
            paintZoneLabel(g2d, zone);
        }
    }

    private void paintZoneLabel(Graphics2D g2d, Zone zone) {
        Point mid = zone.returnMidPoint();
        String label;
        if (zone.getId() == 0) {
            label = "BASE ";
        } else {
            label = "Zone " + zone.getId();
        }
        double actualScale = scale / 100.0;

        // draw background for better readability
        FontMetrics fm = g2d.getFontMetrics();
        int textWidth = fm.stringWidth(label);
        int textHeight = fm.getHeight();

        g2d.setColor(new Color(255, 255, 255, 50));
        g2d.fillRect((int) ((int) mid.getX() * actualScale - (double) textWidth / 2 - 2),
                (int) ((int) mid.getY() * actualScale - (double) textHeight / 2 - 2),
                textWidth + 4, textHeight + 4);

        // draw text
        g2d.setColor(Color.BLACK);
        g2d.drawString(label,
                (int) ((int) mid.getX() * actualScale - (double) textWidth / 2),
                (int) ((int) mid.getY() * actualScale + (double) textHeight / 4));
    }


    private void paintDrones(Graphics2D g2d) {
        if (drones == null) return;

        for (DroneStatusReport drone : drones.values()) {
            paintDrone(g2d, drone);
        }
    }

    public void paintDrone(Graphics2D g2d, DroneStatusReport drone) {
        if (zones == null || drone.currentZoneId < 0 || drone.currentZoneId >= zones.size()) {
            return;
        }

        double actualScale = scale / 100.0;
        Point location = zones.get(drone.currentZoneId).returnMidPoint();
        int x = (int) (location.getX() * actualScale);
        int y = (int) (location.getY() * actualScale);
        FaultType liveFault = liveFaults.get(drone.droneId);
        int diameter = (int) (50 * actualScale);

        // draw drone as a circle
        g2d.setColor(droneFillColor(drone.state));
        g2d.fillOval(x - diameter / 2, y - diameter / 2, diameter, diameter);

        if (liveFault == FaultType.CORRUPTED_MESSAGE) {
            g2d.setColor(CORRUPTED_MESSAGE_RING);
            g2d.setStroke(new BasicStroke(Math.max(2f, (float) (4 * actualScale))));
            int ringDiameter = diameter + Math.max(10, (int) (12 * actualScale));
            g2d.drawOval(x - ringDiameter / 2, y - ringDiameter / 2, ringDiameter, ringDiameter);
        }

        // draw drone label
        g2d.setColor(Color.BLACK);
        g2d.drawString(drone.droneId + ": " + droneLabel(drone, liveFault), x + 8, y - 8);
    }

    public void setScale(int scale) {
        this.scale = scale;
    }

    public void updateDrone(DroneStatusReport status) {
        drones.put(status.droneId, status);
    }

    public boolean showDroneFault(String droneId, FaultType fault) {
        if (droneId == null || droneId.isBlank() || fault == null || fault == FaultType.NONE) {
            return false;
        }

        FaultType previous = liveFaults.put(droneId, fault);
        return previous != fault;
    }

    public boolean clearDroneFault(String droneId) {
        return liveFaults.remove(droneId) != null;
    }

    public void updateZone(int ZoneID, FireEvent fire) {
        zones.get(ZoneID).setFire(fire);
    }

    private Color droneFillColor(DroneOperationState state) {
        switch (state){
            case WAITING_RETRY -> {
                return PACKET_LOSS_COLOR;
            }
            case DROPPING_AGENT -> {
                return DROPPING_AGENT_COLOR;
            }
            case STUCK -> {
                return STUCK_COLOR;
            }
            case NOZZLE_JAMMED -> {
                return NOZZLE_JAMMED_COLOR;
            }
            default -> {
                return DEFAULT_DRONE_COLOR;
            }
        }
    }

    private String droneLabel(DroneStatusReport drone, FaultType liveFault) {
        if (liveFault == FaultType.CORRUPTED_MESSAGE) {
            return "CORRUPTED MSG";
        }

        if (drone.state == DroneOperationState.WAITING_RETRY) {
            return "PACKET LOSS / RETRY";
        }

        return drone.state.toString();
    }
}
