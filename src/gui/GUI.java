package gui;

import model.Zone;
import subsystems.DroneSubsystem;
import subsystems.FireIncidentSubsystem;
import subsystems.SchedulerSubsystem;

import javax.swing.*;
import java.awt.*;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

public class GUI {
    private int scale;
    private int speed;
    private Clock clock;
    private RenderPanel renderer;
    private SchedulerSubsystem schedSubsys;
    private FireIncidentSubsystem fireSubsys;
    private List<DroneSubsystem> drones;

    // create a GUI instance to get a gui
    public GUI() {
        scale = 50;
        speed = 1;
        renderer = new RenderPanel(scale);
        this.schedSubsys = null;
        this.drones = Collections.synchronizedList(new ArrayList<>()); // Use synchronized list to ensure mutual exclusion between threads accessing it

        SwingUtilities.invokeLater(() -> {
            // the main frame
            JFrame frame = new JFrame("Firefighting Drones");
            frame.setDefaultCloseOperation(JFrame.EXIT_ON_CLOSE);
            frame.setSize(1200, 1000);
            frame.setVisible(true);
            frame.setResizable(false);
            // make it so that components are fixed in size and location
            frame.setLayout(null);

            // panel with controls and info
            JPanel control = new JPanel();
            control.setBounds(960, 5, 220, 950);
            control.setBorder(BorderFactory.createLineBorder(Color.BLACK, 2));

            // make the speed slider
            JSlider speedSlider = new JSlider(0, 10, speed);
            JLabel speedSliderLabel = new JLabel("Speed: " + speed);

            // make the scale slider
            JSlider scaleSlider = new JSlider(1, 100, scale);
            JLabel scaleSliderLabel = new JLabel("Scale: " + scale);

            // make the log
            JTextArea log = new JTextArea();
            log.setPreferredSize(new Dimension(200, 400));
            log.setBorder(BorderFactory.createEmptyBorder(0, 5, 0, 5));
            log.setEditable(false);

            // setup clock
            this.clock = new Clock(speed);
            control.add(clock);
            control.add(speedSliderLabel);
            control.add(speedSlider);
            control.add(scaleSliderLabel);
            control.add(scaleSlider);

            JLabel activeIncidentsLabel = new JLabel("Active Fires: 0");
            JLabel droneStatesLabel = new JLabel("Drone State: Idle");
            control.add(activeIncidentsLabel);
            control.add(droneStatesLabel);
            control.add(log);

            // contains the visual elements of the simulation
            renderer.setBounds(5, 5, 950, 950);

            renderer.setBorder(BorderFactory.createLineBorder(Color.BLACK, 2));
            renderer.setPreferredSize(new Dimension(100, 100));
            frame.add(renderer);
            frame.add(control);


            frame.setVisible(true);

            // update the speed when slider is released
            speedSlider.addChangeListener(e -> {
                if (!speedSlider.getValueIsAdjusting()) {
                    speed = speedSlider.getValue();
                    if (speed > 0) {
                        speedSliderLabel.setText("Speed: " + speed);
                    } else {
                        speedSliderLabel.setText("Paused ");
                    }
                    clock.setSpeed(speed);
                    synchronized (drones) {
                        for (DroneSubsystem d : drones) {
                            d.setSimulationSpeed(speed);
                        }
                    }

                }
            });

            // update the scale when slider is released
            scaleSlider.addChangeListener(e -> {
                if (!scaleSlider.getValueIsAdjusting()) {
                    scale = scaleSlider.getValue();
                    scaleSliderLabel.setText("Scale: " + scale);
                    renderer.setScale(scale);
                    renderer.repaint();
                }
            });

            // Pull the active fires and the drone state every 200ms
            Timer uiRefreshTimer = new Timer(200, e -> {
                if (schedSubsys != null) {
                    String prevText = activeIncidentsLabel.getText();
                    activeIncidentsLabel.setText("Active Fires: " + schedSubsys.getActiveIncidentCount());
                    String currText = activeIncidentsLabel.getText();
                    if (!Objects.equals(prevText, currText)) {
                        log.append(currText + '\n');
                    }
                }

                DroneSubsystem firstDrone = null;
                synchronized (drones) {
                    if (!drones.isEmpty()) {
                        firstDrone = drones.get(0);
                    }
                }
                if (firstDrone != null) {
                    String prevText = droneStatesLabel.getText();
                    droneStatesLabel.setText("Drone State: " + firstDrone.getStatus().label());
                    String currText = droneStatesLabel.getText();
                    if (!Objects.equals(prevText, currText)) {
                        log.append(currText + '\n');
                    }
                }
                renderer.repaint();
            });
            uiRefreshTimer.start();
        });
    }

    public void setDrones(List<DroneSubsystem> drones) {
        // This block of code can only be executed by one thread at a time
        synchronized (this.drones) {
            this.drones.clear();
            this.drones.addAll(drones);

            for (DroneSubsystem d : this.drones) {
                d.setSimulationSpeed(speed);
            }
        }
        renderer.setDrones(drones);
    }


    public void setSchedulerSubsys(SchedulerSubsystem s) {
        this.schedSubsys = s;
        List<Zone> zones;
        do {
            zones = s.getZones();
        } while (zones.isEmpty());
        renderer.setZones(zones);
    }

    public void setFireSubsys(FireIncidentSubsystem f) {
        this.fireSubsys = f;
    }
}