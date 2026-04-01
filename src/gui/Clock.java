package gui;

import javax.swing.*;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;

public class Clock extends JPanel {
    private static final DateTimeFormatter TIME_FORMAT = DateTimeFormatter.ofPattern("HH:mm:ss");
    private final JLabel counterLabel;
    private volatile LocalTime simulationTime;

    public Clock() {
        counterLabel = new JLabel();
        update();
        add(counterLabel);
    }

    private void update() {
        counterLabel.setText("Time: " + (simulationTime == null ? "--:--:--" : simulationTime.format(TIME_FORMAT)));
    }

    public void updateSimulationTime(LocalTime simulationTime) {
        this.simulationTime = simulationTime;
        SwingUtilities.invokeLater(this::update);
    }

    public LocalTime getSimulationTime() {
        return simulationTime;
    }
}
