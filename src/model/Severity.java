package model;

// Severity levels and the amount of extinguishing agent required
public enum Severity {
    Low(10), Moderate(20), High(30);
    public final int litres; // Amount of agent needed
    Severity(int litres) { this.litres = litres; }
}

