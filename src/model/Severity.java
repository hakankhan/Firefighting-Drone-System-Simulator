package model;

public enum Severity {
    Low(10), Moderate(20), High(30);
    public final int litres;
    Severity(int litres) { this.litres = litres; }
}

