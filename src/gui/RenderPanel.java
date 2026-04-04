package gui;

import model.DroneStatusReport;
import model.DroneOperationState;
import model.FaultType;
import model.FireEvent;
import model.Zone;

import javax.swing.*;
import java.awt.*;
import java.util.ArrayList;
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
    private static final Color EN_ROUTE_COLOR = new Color(9, 121, 105);
    private static final Color RETURNING_TO_BASE_COLOR = new Color(0xca9135);
    private int scale;
    private List<Zone> zones;

    // temporary colours
    private Color zoneColor = new Color(0, 100, 255);
    private Color fireColor = Color.ORANGE;
    private boolean showLabels = true;
    private final Map<String, DroneStatusReport> drones;
    private final Map<String, FaultType> liveFaults;
    private final Map<Integer, List<FireEvent>> activeFiresByZone;

    public RenderPanel(int scale) {
        this.scale = scale;
        setBackground(Color.WHITE);
        setOpaque(true);
        drones = new HashMap<>();
        liveFaults = new HashMap<>();
        activeFiresByZone = new HashMap<>();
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

        List<FireEvent> fires = activeFiresByZone.get(zone.getId());
        if (fires != null && !fires.isEmpty()) {
            g2d.setColor(fireColor);
            Point mid = zone.returnMidPoint();
            int fireCount = fires.size();
            for (int index = 0; index < fireCount; index++) {
                FireEvent fire = fires.get(index);
                int intensity = Math.max(10, fire.severity.litres);
                double halfSize = (intensity * 8 * actualScale) / 2.0;
                int offset = (index - (fireCount - 1) / 2) * Math.max(6, (int) (16 * actualScale));
                int green = Math.max(0, fireColor.getGreen() - Math.max(0, 80 - intensity * 2));
                g2d.setColor(new Color(fireColor.getRed(), green, 0));
                g2d.fillRect(
                        (int) (mid.getX() * actualScale - halfSize + offset),
                        (int) (mid.getY() * actualScale - halfSize),
                        (int) (intensity * 8 * actualScale),
                        (int) (intensity * 8 * actualScale)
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
        if (zones == null) {
            return;
        }

        double actualScale = scale / 100.0;
        int x = (int) (drone.posX * actualScale);
        int y = (int) (drone.posY * actualScale);
        FaultType liveFault = liveFaults.get(drone.droneId);
        int diameter = (int) (50 * actualScale);

        // draw drone as a circle
        g2d.setColor(droneFillColor(drone.state, liveFault));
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

    public boolean removeDrone(String droneId) {
        if (droneId == null || droneId.isBlank()) {
            return false;
        }
        liveFaults.remove(droneId);
        return drones.remove(droneId) != null;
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

    public void addActiveFire(FireEvent fire) {
        if (fire == null) {
            return;
        }

        List<FireEvent> fires = activeFiresByZone.computeIfAbsent(fire.zoneId, ignored -> new ArrayList<>());
        boolean exists = fires.stream().anyMatch(existing -> existing.id.equals(fire.id));
        if (!exists) {
            fires.add(fire);
        }
    }

    public boolean removeActiveFire(FireEvent fire) {
        if (fire == null) {
            return false;
        }

        List<FireEvent> fires = activeFiresByZone.get(fire.zoneId);
        if (fires == null) {
            return false;
        }

        boolean removed = fires.removeIf(existing -> existing.id.equals(fire.id));
        if (fires.isEmpty()) {
            activeFiresByZone.remove(fire.zoneId);
        }
        return removed;
    }

    private Color droneFillColor(DroneOperationState state, FaultType liveFault) {
        if (liveFault == FaultType.PACKET_LOSS) {
            return PACKET_LOSS_COLOR;
        }
        switch (state) {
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
            case EN_ROUTE -> {
                return EN_ROUTE_COLOR;
            }
            case RETURNING_TO_BASE -> {
                return RETURNING_TO_BASE_COLOR;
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

        if (liveFault == FaultType.PACKET_LOSS) {
            return "PACKET LOSS";
        }

        if (drone.state == DroneOperationState.WAITING_RETRY) {
            return "PACKET LOSS / RETRY";
        }

        return drone.state.toString();
    }
}
