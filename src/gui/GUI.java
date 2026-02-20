package gui;

import model.Zone;
import subsystems.DroneSubsystem;
import subsystems.FireIncidentSubsystem;
import subsystems.SchedulerSubsystem;

import javax.swing.*;
import java.awt.*;
import java.util.List;

public class GUI {
    private int scale;
    private int speed;
    private Clock clock;
    private RenderPanel renderer;
    private SchedulerSubsystem schedSubsys;
    private FireIncidentSubsystem fireSubsys;

    // create a GUI instance to get a gui
    public GUI() {
        scale = 50;
        speed = 1;
        renderer = new RenderPanel(scale);
        this.schedSubsys = null;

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

            // setup clock
            this.clock = new Clock(speed);
            control.add(clock);
            control.add(speedSliderLabel);
            control.add(speedSlider);
            control.add(scaleSliderLabel);
            control.add(scaleSlider);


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
        });
    }

    public void setDrones(List<DroneSubsystem> drones) {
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