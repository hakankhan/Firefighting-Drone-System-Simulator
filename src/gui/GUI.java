package gui;

import model.DroneStatusReport;
import model.FaultType;
import model.FireEvent;
import model.Zone;

import javax.swing.*;
import java.awt.*;
import java.util.List;
import java.util.Objects;

public class GUI {
    private int scale;
    private int speed;
    private Clock clock;
    private RenderPanel renderer;
    private ControlPanel control;

    private class ControlPanel extends JPanel {
        JSlider speedSlider, scaleSlider;
        JLabel speedSliderLabel, scaleSliderLabel, activeIncidentsLabel;
        JTextArea log;
        int activeIncidentCount = 0;
        JScrollPane logScroll;

        ControlPanel() {
            // panel with controls and info
            this.setBounds(960, 5, 220, 950);
            this.setBorder(BorderFactory.createLineBorder(Color.BLACK, 2));

            // make the speed slider
            speedSlider = new JSlider(0, 10, speed);
            speedSliderLabel = new JLabel("Speed: " + speed);

            // make the scale slider
            scaleSlider = new JSlider(1, 100, scale);
            scaleSliderLabel = new JLabel("Scale: " + scale);

            // make the log
            log = new JTextArea();
//            log.setPreferredSize();
            log.setBorder(BorderFactory.createEmptyBorder(0, 5, 0, 5));
            log.setEditable(false);
            log.setLineWrap(true);
            logScroll = new JScrollPane(log);
            logScroll.setPreferredSize(new Dimension(200, 400));

            // setup clock
            clock = new Clock(speed);
            this.add(clock);
            this.add(speedSliderLabel);
            this.add(speedSlider);
            this.add(scaleSliderLabel);
            this.add(scaleSlider);

            activeIncidentsLabel = new JLabel("Active Fires: 0");
            this.add(activeIncidentsLabel);
            this.add(logScroll);

            // update scale when slider released
            scaleSlider.addChangeListener(e -> {
                if (!scaleSlider.getValueIsAdjusting()) {
                    scale = scaleSlider.getValue();
                    scaleSliderLabel.setText("Scale: " + scale);
                    renderer.setScale(scale);
                    renderer.repaint();
                }
            });
        }
    }

    // create a GUI instance to get a gui
    public GUI() {
        scale = 50;
        speed = 1;
        renderer = new RenderPanel(scale);
        control = new ControlPanel();

        SwingUtilities.invokeLater(() -> {
            // the main frame
            JFrame frame = new JFrame("Firefighting Drones");
            frame.setDefaultCloseOperation(JFrame.EXIT_ON_CLOSE);
            frame.setSize(1200, 1000);
            frame.setVisible(true);
            frame.setResizable(false);
            // make it so that components are fixed in size and location
            frame.setLayout(null);


            // contains the visual elements of the simulation
            renderer.setBounds(5, 5, 950, 950);

            renderer.setBorder(BorderFactory.createLineBorder(Color.BLACK, 2));
            renderer.setPreferredSize(new Dimension(100, 100));
            frame.add(renderer);

            frame.add(control);


            frame.setVisible(true);

//            // update the speed when slider is released, currently broken
//            speedSlider.addChangeListener(e -> {
//                if (!speedSlider.getValueIsAdjusting()) {
//                    speed = speedSlider.getValue();
//                    if (speed > 0) {
//                        speedSliderLabel.setText("Speed: " + speed);
//                    } else {
//                        speedSliderLabel.setText("Paused ");
//                    }
//                    clock.setSpeed(speed);
////                    synchronized (drones) {
////                        for (DroneSubsystem d : drones) {
////                            d.setSimulationSpeed(speed);
////                        }
////                    }
//
//                }
//            });

            // Pull the active fires and the drone state every 200ms
            Timer uiRefreshTimer = new Timer(200, e -> {
                renderer.repaint();
            });
            uiRefreshTimer.start();
        });
    }


    public void updateDrone(DroneStatusReport status) {
        renderer.updateDrone(status);
        control.log.append(status.droneId + " State: " + status.state + " Zone: " + status.currentZoneId + "\n----\n");
    }

    public void showDroneFault(String droneId, FaultType fault) {
        if (renderer.showDroneFault(droneId, fault)) {
            control.log.append(droneId + " Fault: " + fault + "\n----\n");
        }
    }

    public void clearDroneFault(String droneId) {
        if (renderer.clearDroneFault(droneId)) {
            control.log.append(droneId + " Fault Cleared\n----\n");
        }
    }


    public void setZones(List<Zone> zones) {
        renderer.setZones(zones);
    }

    public void updateZone(int ZoneID, FireEvent fire) {
        renderer.updateZone(ZoneID, fire);
        if (fire != null) {
            control.log.append("ID: " + fire.id + ",Zone: " + fire.zoneId + ",Sev: " + fire.severity + '\n');
            control.activeIncidentCount++;
            control.activeIncidentsLabel.setText("Active Fires: " + control.activeIncidentCount);
        } else {
            control.log.append(ZoneID + " extinguished \n");
            control.activeIncidentCount--;
            control.activeIncidentsLabel.setText("Active Fires: " + control.activeIncidentCount);
        }
    }
}