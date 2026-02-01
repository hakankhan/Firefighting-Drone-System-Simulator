package model;

import java.awt.*;

public class Zone {
    private final int id;
    private final Point[] boundingBox;
    private FireEvent fire;
    // stored as [topleft, bottomright]

    public Zone(int id, Point topLeft, Point bottomRight) {
        this.id = id;
        this.boundingBox = new Point[]{topLeft, bottomRight};
    }

    public Point returnMidPoint() {
        int midX = (int) ((boundingBox[0].getX() + boundingBox[1].getX()) / 2);
        int midY = (int) ((boundingBox[0].getY() + boundingBox[1].getY()) / 2);
        return new Point(midX, midY);
    }

    public int getId() {
        return id;
    }

    public Point[] getBoundingBox() {
        return boundingBox;
    }

    public void setFire(FireEvent fire) {
        this.fire = fire;
    }

    public FireEvent getFire() {
        return fire;
    }
}
