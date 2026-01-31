package gui;

import javax.swing.*;

public class Clock extends JPanel {
    private final Timer timer;
    private volatile double count;
    private int speed;
    private long lastUpdateTime;
    private final JLabel counterLabel;

    public Clock(int speed) {
        this.speed = speed;
        lastUpdateTime = System.currentTimeMillis();
        timer = new Timer(100, e -> {
            update();
        });
        counterLabel = new JLabel();
        update();
        add(counterLabel);
        timer.start();
    }

    private void update() {
        long currentTime = System.currentTimeMillis();
        double elapsedSeconds = (double) (currentTime - lastUpdateTime) / 1000;
        //noinspection NonAtomicOperationOnVolatileField
        count += elapsedSeconds * speed;
        lastUpdateTime = currentTime;
        counterLabel.setText(String.format("Time: %.1f Seconds", count));
    }

    public void setSpeed(int speed) {
        this.speed = speed;
    }

    public double getCount() {
        return count;
    }
}
