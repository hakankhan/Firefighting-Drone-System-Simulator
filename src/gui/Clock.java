package gui;

import javax.swing.*;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;

public class Clock extends JPanel {
    private static final DateTimeFormatter TIME_FORMAT = DateTimeFormatter.ofPattern("HH:mm:ss");
    private long lastUpdateTime;
    private final JLabel counterLabel;
    private volatile LocalTime simulationTime;

    public Clock(int speed) {
        lastUpdateTime = System.currentTimeMillis();
        counterLabel = new JLabel();
        update();
        add(counterLabel);
    }

    private void update() {
        counterLabel.setText("Time: " + (simulationTime == null ? "--:--:--" : simulationTime.format(TIME_FORMAT)));
    }

    public void updateSimulationTime(LocalTime simulationTime) {
        this.simulationTime = simulationTime;
        lastUpdateTime = System.currentTimeMillis();
        SwingUtilities.invokeLater(this::update);
    }

    public LocalTime getSimulationTime() {
        return simulationTime;
    }
}
