package subsystems;

import gui.GUI;
import io.ZoneCsvReader;
import model.*;
import transport.Endpoint;
import transport.Transport;

import java.io.File;
import java.io.IOException;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;

public class SchedulerSubsystem implements Runnable {

    private final Transport t;
    private final BlockingQueue<FireEvent> queue = new LinkedBlockingQueue<>();
    private final GUI gui;
    private final ZoneCsvReader reader;
    private final File zoneInput;

    // Iteration 2: scheduler state pattern
    private SchedulerState state;

    // Single-drone bookkeeping
    private volatile boolean droneAvailable = false;
    private volatile int activeIncidents = 0;

    public SchedulerSubsystem(Transport t, GUI gui, File zoneInput) {
        this.t = t;
        this.gui = gui;
        this.zoneInput = zoneInput;
        this.reader = new ZoneCsvReader();
        this.state = new SchedulerWaitingState();
    }

    @Override
    public void run() {
        try {
            List<Zone> zones = reader.read(zoneInput);
//            gui.addZones(zones);
//            gui.setActiveIncidents(activeIncidents);

            state.onEnter(this);

            while (!Thread.currentThread().isInterrupted()) {
                Message m = t.receive(Endpoint.SCHEDULER);
                state.handleMessage(this, m);
            }
        } catch (InterruptedException | IOException e) {
            Thread.currentThread().interrupt();
        }
    }

    // ----------------- Context API used by states -----------------

    public void setState(SchedulerState newState) {
        this.state = newState;
        newState.onEnter(this);
        // Optional: show in GUI if you want (add a label like setSchedulerStateText)
        // System.out.println("[SCHED] State -> " + newState.name());
    }

    public boolean isDroneAvailable() {
        return droneAvailable;
    }

    public void setDroneAvailable(boolean available) {
        this.droneAvailable = available;
    }

    public boolean hasQueuedWork() {
        return !queue.isEmpty();
    }

    public void enqueueFireEvent(Message m) throws InterruptedException {
        FireEvent fe = (FireEvent) m.payload;
        queue.put(fe);
        activeIncidents++;
//        gui.setActiveIncidents(activeIncidents);
    }

    public void dispatchNext() {
        FireEvent next = queue.poll();
        if (next == null) return;

        droneAvailable = false;
        try{
            t.send(Endpoint.DRONE, new Message(MessageType.ASSIGNMENT, next.id, next));
        } catch(InterruptedException e){
            System.out.println("Ran into exception: " + e);
        }
        System.out.println("[SCHEDULER] Dispatched " + next.id);
    }

    public void onComplete(Message m) {
        // forward to FireIncidentSubsystem
        try {
            t.send(Endpoint.FIRE, m);
        } catch (InterruptedException e) {
            System.out.println("Ran into exception: " + e);
        }
        activeIncidents = Math.max(0, activeIncidents - 1);
//        gui.setActiveIncidents(activeIncidents);
        System.out.println("[SCHEDULER] COMPLETE ");
    }

    public void onDroneArrived(Message m) {
        System.out.println("[SCHEDULER] DRONE_ARRIVED " + m.payload);
    }

    public void sendNoTask() {
        try {
            t.send(Endpoint.DRONE, new Message(MessageType.NO_TASK, "none", null));
        } catch (InterruptedException e) {
            System.out.println("Ran into exception: " + e);
        }
    }
}