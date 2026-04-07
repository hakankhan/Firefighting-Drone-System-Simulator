package gui;

import model.DroneStatusReport;
import model.FaultType;
import model.FireEvent;
import model.Zone;

import javax.swing.*;
import java.awt.*;
import java.text.DecimalFormat;
import java.util.ArrayList;
import java.time.LocalTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

public class GUI {
    private static final DecimalFormat LITRES_FORMAT = new DecimalFormat("0.0");
    private static final int FRAME_WIDTH = 1200;
    private static final int FRAME_HEIGHT = 1000;
    private static final int OUTER_MARGIN = 5;
    private static final int PANEL_GAP = 5;
    private static final int CONTROL_PANEL_WIDTH = 220;
    private static final int FRAME_BOTTOM_PADDING = 12;
    private int speed;
    private Clock clock;
    private RenderPanel renderer;
    private ControlPanel control;
    private final Map<String, String> lastDroneLogState = new HashMap<>();

    private class ControlPanel extends JPanel {
        private static final int CONTENT_WIDTH = 200;
        private static final int EVENT_LOG_HEIGHT = 410;
        private static final int METRICS_HEIGHT = 170;
        private static final int BOTTOM_PADDING = 12;
        JSlider speedSlider, scaleSlider;
        JLabel speedSliderLabel, scaleSliderLabel, activeIncidentsLabel, completionLabel;
        JTextArea log;
        JTextArea metrics;
        JPanel droneStatusList;
        JLabel emptyDroneStatusLabel;
        int activeIncidentCount = 0;
        JScrollPane droneStatusScroll;
        JScrollPane logScroll;
        final Map<String, DroneStatusRow> droneRows = new HashMap<>();

        ControlPanel() {
            this.setBorder(BorderFactory.createLineBorder(Color.BLACK, 2));
            this.setLayout(new BoxLayout(this, BoxLayout.Y_AXIS));
            this.setBackground(Color.WHITE);

            speedSlider = new JSlider(0, 200, speed);
            speedSliderLabel = new JLabel("Speed: " + speed);
            scaleSlider = new JSlider(1, 100, 50);
            scaleSliderLabel = new JLabel("Scale: " + 50);

            log = new JTextArea();
            log.setBorder(BorderFactory.createEmptyBorder(0, 5, 0, 5));
            log.setEditable(false);
            log.setLineWrap(true);
            log.setWrapStyleWord(true);
            logScroll = new JScrollPane(log);
            configureComponent(logScroll, EVENT_LOG_HEIGHT);

            metrics = new JTextArea();
            metrics.setBorder(BorderFactory.createEmptyBorder(4, 5, 4, 5));
            metrics.setEditable(false);
            metrics.setLineWrap(true);
            metrics.setWrapStyleWord(true);
            metrics.setText("Metrics will appear when the simulation ends.");
            JScrollPane metricsScroll = new JScrollPane(metrics);
            configureComponent(metricsScroll, METRICS_HEIGHT);

            droneStatusList = new JPanel();
            droneStatusList.setLayout(new BoxLayout(droneStatusList, BoxLayout.Y_AXIS));
            droneStatusList.setBackground(Color.WHITE);
            emptyDroneStatusLabel = new JLabel("No drones yet");
            emptyDroneStatusLabel.setForeground(Color.GRAY);
            emptyDroneStatusLabel.setAlignmentX(Component.LEFT_ALIGNMENT);
            droneStatusScroll = new JScrollPane(droneStatusList);
            configureComponent(droneStatusScroll, 250);

            clock = new Clock();
            configureComponent(clock, 35);
            configureComponent(speedSliderLabel, 18);
            configureComponent(speedSlider, 45);
            configureComponent(scaleSliderLabel, 18);
            configureComponent(scaleSlider, 45);

            activeIncidentsLabel = new JLabel("Active Fires: 0");
            configureComponent(activeIncidentsLabel, 18);
            completionLabel = new JLabel(" ");
            configureComponent(completionLabel, 18);

            add(Box.createVerticalStrut(8));
            add(clock);
            add(speedSliderLabel);
            add(speedSlider);
            add(scaleSliderLabel);
            add(scaleSlider);
            add(activeIncidentsLabel);
            add(completionLabel);
            add(Box.createVerticalStrut(8));
            add(sectionLabel("Final Metrics"));
            add(metricsScroll);
            add(Box.createVerticalStrut(8));
            add(sectionLabel("Drone Status"));
            add(droneStatusScroll);
            add(Box.createVerticalStrut(8));
            add(sectionLabel("Event Log"));
            add(logScroll);
            add(Box.createVerticalStrut(BOTTOM_PADDING));
            rebuildDroneStatusList();

            scaleSlider.addChangeListener(e -> {
                if (!scaleSlider.getValueIsAdjusting()) {
                    setScale(scaleSlider.getValue());
                }
            });

            // update speed when slider is released
            speedSlider.addChangeListener(e -> {
                if (!speedSlider.getValueIsAdjusting()) {
                    speed = speedSlider.getValue();
                    if (speed > 0) {
                        speedSliderLabel.setText("Speed: " + speed);
                    } else {
                        speedSliderLabel.setText("Paused ");
                    }
                }
            });
        }

        private void setScale(int scale) {
            scaleSliderLabel.setText("Scale: " + scale);
            renderer.setScale(scale);
            renderer.repaint();
        }

        private JLabel sectionLabel(String text) {
            JLabel label = new JLabel(text);
            label.setFont(label.getFont().deriveFont(Font.BOLD));
            configureComponent(label, 20);
            return label;
        }

        private void configureComponent(JComponent component, int height) {
            component.setAlignmentX(Component.LEFT_ALIGNMENT);
            Dimension size = new Dimension(CONTENT_WIDTH, height);
            component.setPreferredSize(size);
            component.setMaximumSize(size);
        }

        private void updateDroneStatus(DroneStatusReport status) {
            DroneStatusRow row = droneRows.computeIfAbsent(status.droneId, DroneStatusRow::new);
            row.update(status);
            rebuildDroneStatusList();
        }

        private void removeDroneStatus(String droneId) {
            if (droneRows.remove(droneId) != null) {
                rebuildDroneStatusList();
            }
        }

        private void rebuildDroneStatusList() {
            droneStatusList.removeAll();
            if (droneRows.isEmpty()) {
                droneStatusList.add(emptyDroneStatusLabel);
            } else {
                List<String> droneIds = new ArrayList<>(droneRows.keySet());
                droneIds.sort(String::compareTo);
                for (String droneId : droneIds) {
                    droneStatusList.add(droneRows.get(droneId));
                    droneStatusList.add(Box.createVerticalStrut(6));
                }
            }
            droneStatusList.revalidate();
            droneStatusList.repaint();
        }
    }

    private void layoutFrameComponents(JFrame frame) {
        Container contentPane = frame.getContentPane();
        int contentWidth = contentPane.getWidth();
        int contentHeight = contentPane.getHeight();
        int availableHeight = contentHeight - (OUTER_MARGIN * 2) - FRAME_BOTTOM_PADDING;
        int controlX = contentWidth - OUTER_MARGIN - CONTROL_PANEL_WIDTH;
        int rendererWidth = controlX - PANEL_GAP - OUTER_MARGIN;

        renderer.setBounds(OUTER_MARGIN, OUTER_MARGIN, rendererWidth, availableHeight);
        control.setBounds(controlX, OUTER_MARGIN, CONTROL_PANEL_WIDTH, availableHeight);
    }

    private static class DroneStatusRow extends JPanel {
        private static final int BAR_SCALE = 1000;

        private final JLabel droneIdLabel;
        private final JLabel stateLabel;
        private final JProgressBar agentBar;
        private final JLabel litresLabel;

        private DroneStatusRow(String droneId) {
            setLayout(new BoxLayout(this, BoxLayout.Y_AXIS));
            setAlignmentX(Component.LEFT_ALIGNMENT);
            setBackground(Color.WHITE);
            setBorder(BorderFactory.createCompoundBorder(
                    BorderFactory.createLineBorder(new Color(210, 210, 210)),
                    BorderFactory.createEmptyBorder(6, 6, 6, 6)
            ));
            setMaximumSize(new Dimension(200, 74));

            JPanel textBlock = new JPanel();
            textBlock.setLayout(new BoxLayout(textBlock, BoxLayout.Y_AXIS));
            textBlock.setOpaque(false);
            textBlock.setAlignmentX(Component.LEFT_ALIGNMENT);
            droneIdLabel = new JLabel(droneId);
            droneIdLabel.setFont(droneIdLabel.getFont().deriveFont(Font.BOLD, 12f));
            stateLabel = new JLabel();
            stateLabel.setForeground(new Color(75, 75, 75));
            stateLabel.setFont(stateLabel.getFont().deriveFont(11f));
            droneIdLabel.setAlignmentX(Component.LEFT_ALIGNMENT);
            stateLabel.setAlignmentX(Component.LEFT_ALIGNMENT);
            textBlock.add(droneIdLabel);
            textBlock.add(Box.createVerticalStrut(2));
            textBlock.add(stateLabel);

            JPanel bottomRow = new JPanel(new BorderLayout(6, 0));
            bottomRow.setOpaque(false);
            bottomRow.setAlignmentX(Component.LEFT_ALIGNMENT);
            agentBar = new JProgressBar(0, BAR_SCALE);
            agentBar.setStringPainted(false);
            agentBar.setPreferredSize(new Dimension(110, 14));
            litresLabel = new JLabel();
            litresLabel.setFont(litresLabel.getFont().deriveFont(11f));
            bottomRow.add(agentBar, BorderLayout.CENTER);
            bottomRow.add(litresLabel, BorderLayout.EAST);

            add(textBlock);
            add(Box.createVerticalStrut(4));
            add(bottomRow);
        }

        private void update(DroneStatusReport status) {
            stateLabel.setText(formatState(status.state));
            double capacity = Math.max(0.0, status.capacityLitres);
            double current = Math.max(0.0, Math.min(status.currentAgentLitres, capacity > 0.0 ? capacity : status.currentAgentLitres));
            int value = capacity <= 0.0 ? 0 : (int) Math.round((current / capacity) * BAR_SCALE);
            agentBar.setValue(Math.max(0, Math.min(BAR_SCALE, value)));
            litresLabel.setText(LITRES_FORMAT.format(current) + " / " + LITRES_FORMAT.format(capacity) + " L");
        }

        private static String formatState(Enum<?> state) {
            if (state == null) {
                return "Unknown";
            }

            String[] words = state.name().toLowerCase().split("_");
            StringBuilder builder = new StringBuilder();
            for (String word : words) {
                if (word.isEmpty()) {
                    continue;
                }
                if (builder.length() > 0) {
                    builder.append(' ');
                }
                builder.append(Character.toUpperCase(word.charAt(0)));
                if (word.length() > 1) {
                    builder.append(word.substring(1));
                }
            }
            return builder.toString();
        }
    }

    // create a GUI instance to get a gui
    public GUI() {
        speed = 1;
        renderer = new RenderPanel(50);
        control = new ControlPanel();

        SwingUtilities.invokeLater(() -> {
            // the main frame
            JFrame frame = new JFrame("Firefighting Drones");
            frame.setDefaultCloseOperation(JFrame.EXIT_ON_CLOSE);
            frame.setSize(FRAME_WIDTH, FRAME_HEIGHT);
            frame.setResizable(false);
            // make it so that components are fixed in size and location
            frame.setLayout(null);


            // contains the visual elements of the simulation
            renderer.setBorder(BorderFactory.createLineBorder(Color.BLACK, 2));
            renderer.setPreferredSize(new Dimension(100, 100));
            frame.add(renderer);

            frame.add(control);

            frame.setVisible(true);
            layoutFrameComponents(frame);
            Timer uiRefreshTimer = new Timer(100, e -> {
                renderer.repaint();
            });
            uiRefreshTimer.start();
        });
    }


    public void updateDrone(DroneStatusReport status) {
        SwingUtilities.invokeLater(() -> {
            renderer.updateDrone(status);
            control.updateDroneStatus(status);
            String summary = status.state + "|" + status.currentZoneId + "|" + status.currentAssignmentId;
            String previous = lastDroneLogState.put(status.droneId, summary);
            if (!Objects.equals(previous, summary)) {
                control.log.append(status.droneId + " State: " + status.state + " Zone: " + status.currentZoneId + "\n----\n");
            }
        });
    }

    public void showDroneFault(String droneId, FaultType fault) {
        SwingUtilities.invokeLater(() -> {
            if (renderer.showDroneFault(droneId, fault)) {
                control.log.append(droneId + " Fault: " + fault + "\n----\n");
            }
        });
    }

    public void clearDroneFault(String droneId) {
        SwingUtilities.invokeLater(() -> {
            if (renderer.clearDroneFault(droneId)) {
                control.log.append(droneId + " Fault Cleared\n----\n");
            }
        });
    }

    public void removeDrone(String droneId) {
        SwingUtilities.invokeLater(() -> {
            if (renderer.removeDrone(droneId)) {
                control.removeDroneStatus(droneId);
                lastDroneLogState.remove(droneId);
                control.log.append(droneId + " Removed\n----\n");
            }
        });
    }


    public void setZones(List<Zone> zones) {
        SwingUtilities.invokeLater(() -> {
            int max_x = 0, max_y = 0;
            for (Zone z : zones) {
                Point[] bb = z.getBoundingBox();
                max_x = Math.max(max_x, bb[1].x);
                max_y = Math.max(max_y, bb[1].y);
            }
            control.setScale((int) (Math.min((double) FRAME_WIDTH / max_x, (double) FRAME_HEIGHT / max_y) * 92));
            renderer.setZones(zones);
        });
    }

    public void addActiveFire(FireEvent fire) {
        SwingUtilities.invokeLater(() -> {
            renderer.addActiveFire(fire);
            if (fire != null) {
                control.log.append("ID: " + fire.id + ",Zone: " + fire.zoneId + ",Sev: " + fire.severity + '\n');
                control.activeIncidentCount++;
                control.activeIncidentsLabel.setText("Active Fires: " + control.activeIncidentCount);
            }
        });
    }

    public void removeActiveFire(FireEvent fire) {
        SwingUtilities.invokeLater(() -> {
            if (fire == null) {
                return;
            }

            if (renderer.removeActiveFire(fire)) {
                control.log.append(fire.zoneId + " extinguished \n");
                control.activeIncidentCount = Math.max(0, control.activeIncidentCount - 1);
                control.activeIncidentsLabel.setText("Active Fires: " + control.activeIncidentCount);
            }
        });
    }

    public void updateSimulationTime(LocalTime simulationTime) {
        SwingUtilities.invokeLater(() -> clock.updateSimulationTime(simulationTime));
    }

    public void showAllFiresExtinguished() {
        SwingUtilities.invokeLater(() -> {
            control.completionLabel.setText("All fires have been extinguished");
            control.log.append("All fires have been extinguished\n----\n");
        });
    }

    public void appendEventMetricLog(String line) {
        SwingUtilities.invokeLater(() -> {
            if (line == null || line.isBlank()) {
                return;
            }
            control.log.append(line + "\n----\n");
        });
    }

    public void showFinalMetrics(List<String> metricLines) {
        SwingUtilities.invokeLater(() -> {
            if (metricLines == null || metricLines.isEmpty()) {
                control.metrics.setText("No metrics available.");
                return;
            }
            control.metrics.setText(String.join("\n", metricLines));
            control.metrics.setCaretPosition(0);
        });
    }

    public int getSpeed() {
        return speed;
    }
}
