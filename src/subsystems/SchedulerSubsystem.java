package subsystems;

import io.ZoneCsvReader;
import model.*;
import transport.Endpoint;
import transport.Transport;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.atomic.AtomicInteger;

public class SchedulerSubsystem implements Runnable {

    private final Transport t;                          // Shared transport for inter-subsystem communication
    private final BlockingQueue<FireEvent> queue = new LinkedBlockingQueue<>(); // Pending fire events
    private final ZoneCsvReader reader;                 // Reads zone configuration
    private final File zoneInput;
    private List<Zone> zones;

    // Tracks number of active incidents (assigned but not yet completed)
    // Used by GUI to display active work
    private final AtomicInteger inProgress = new AtomicInteger(0);

    // Scheduler finite state machine (State Pattern)
    private SchedulerState state;

    // Iteration 2: single-drone availability flag
    // True → drone idle, False → drone busy
    private volatile boolean droneAvailable = false;

    /**
     * State Pattern interface for Scheduler FSM.
     * Each state defines how incoming messages are handled.
     */
    private interface SchedulerState {
        void onEnter(SchedulerSubsystem ctx);
        void handleMessage(SchedulerSubsystem ctx, Message m) throws InterruptedException;
        String name();
    }

    /**
     * DISPATCHED state:
     * - A drone currently has an assignment.
     * - New FIRE_EVENT messages are queued.
     * - On COMPLETE, transition back to WAITING.
     */
    private class SchedulerDispatchedState implements SchedulerState {

        @Override
        public void onEnter(SchedulerSubsystem ctx) {
            ctx.setDroneAvailable(false); // Mark drone busy
        }

        @Override
        public void handleMessage(SchedulerSubsystem ctx, Message m) throws InterruptedException {
            switch (m.type) {

                // New fire → queue it (cannot dispatch yet)
                case FIRE_EVENT -> ctx.enqueueFireEvent(m);

                // Informational: drone reached zone
                case DRONE_ARRIVED -> ctx.onDroneArrived(m);

                // Drone finished job
                case COMPLETE -> {
                    ctx.onComplete(m);
                    ctx.setDroneAvailable(true);
                    ctx.setState(new SchedulerWaitingState());
                }

                // If drone signals availability again, try dispatch
                case DRONE_AVAILABLE -> {
                    ctx.setDroneAvailable(true);
                    if (ctx.hasQueuedWork()) {
                        ctx.dispatchNext();
                        ctx.setState(new SchedulerDispatchedState());
                    } else {
                        ctx.setState(new SchedulerWaitingState());
                    }
                }

                // POLL ignored while dispatched
                case POLL -> { }
            }
        }

        @Override
        public String name() {
            return "DISPATCHED";
        }
    }

    /**
     * WAITING state:
     * - Drone is idle OR queue is empty.
     * - Can dispatch immediately if drone available and work exists.
     */
    public class SchedulerWaitingState implements SchedulerState {

        @Override
        public void onEnter(SchedulerSubsystem ctx) { }

        @Override
        public void handleMessage(SchedulerSubsystem ctx, Message m) throws InterruptedException {
            switch (m.type) {

                // New fire arrives
                case FIRE_EVENT -> {
                    ctx.enqueueFireEvent(m);

                    // If drone idle → dispatch immediately
                    if (ctx.isDroneAvailable() && ctx.hasQueuedWork()) {
                        ctx.dispatchNext();
                        ctx.setState(new SchedulerDispatchedState());
                    }
                }

                // Drone signals availability
                case DRONE_AVAILABLE -> {
                    ctx.setDroneAvailable(true);
                    if (ctx.hasQueuedWork()) {
                        ctx.dispatchNext();
                        ctx.setState(new SchedulerDispatchedState());
                    }
                }

                // Completion (robustness handling)
                case COMPLETE -> {
                    ctx.onComplete(m);
                    ctx.setDroneAvailable(true);
                }

                case DRONE_ARRIVED -> ctx.onDroneArrived(m);

                // Treat POLL as availability signal (backward compatibility)
                case POLL -> {
                    ctx.setDroneAvailable(true);
                    if (ctx.hasQueuedWork()) {
                        ctx.dispatchNext();
                        ctx.setState(new SchedulerDispatchedState());
                    } else {
                        ctx.sendNoTask();
                    }
                }
            }
        }

        @Override
        public String name() {
            return "WAITING";
        }
    }

    public SchedulerSubsystem(Transport t, File zoneInput) {
        this.t = t;
        this.zoneInput = zoneInput;
        this.reader = new ZoneCsvReader();
        this.zones = new ArrayList<>();
        this.state = new SchedulerWaitingState(); // Initial state
    }

    @Override
    public void run() {
        try {
            zones = reader.read(zoneInput);
            state.onEnter(this);

            // Main scheduler event loop
            while (!Thread.currentThread().isInterrupted()) {
                Message m = t.receive(Endpoint.SCHEDULER);
                state.handleMessage(this, m);
            }
        } catch (InterruptedException | IOException e) {
            Thread.currentThread().interrupt();
        }
    }

    // ----------------- Context API used by states -----------------

    // Change scheduler state
    public void setState(SchedulerState newState) {
        this.state = newState;
        newState.onEnter(this);
    }

    public List<Zone> getZones() {
        return zones;
    }

    // Active incidents = queued + currently assigned
    public int getActiveIncidentCount() {
        return queue.size() + inProgress.get();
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

    // Add new fire event to queue
    public void enqueueFireEvent(Message m) throws InterruptedException {
        if (!(m.payload instanceof FireEvent fireEvent)) {
            System.out.println("[SCHEDULER] Ignored FIRE_EVENT with invalid payload.");
            return;
        }
        queue.put(fireEvent);
    }

    /**
     * Dispatch next fire event.
     * Uses explicit decision method (Iteration 2 minimal scheduling logic).
     */
    public void dispatchNext() throws InterruptedException {
        FireEvent next = queue.peek();     // DON'T remove yet
        if (next == null) return;

        Endpoint chosen = chooseDroneFor(next);
        if (chosen == null) return;        // no drone available, keep it queued

        queue.poll();                      // now remove since we're dispatching
        droneAvailable = false;
        inProgress.incrementAndGet();

        t.send(chosen, new Message(MessageType.ASSIGNMENT, next.id, next));
        System.out.println("[SCHEDULER] Dispatched " + next.id);
    }

    // Handle completion and notify FireIncident subsystem
    public void onComplete(Message m) throws InterruptedException {
        t.send(Endpoint.FIRE, m);
        inProgress.updateAndGet(count -> Math.max(0, count - 1));
        System.out.println("[SCHEDULER] COMPLETE " + m.correlationId);
    }

    // Informational logging
    public void onDroneArrived(Message m) {
        System.out.println("[SCHEDULER] Drone arrived at zone for event " + m.correlationId);
    }

    // Inform drone no task available
    public void sendNoTask() throws InterruptedException {
        t.send(Endpoint.DRONE, new Message(MessageType.NO_TASK, "none", null));
    }

    /**
     * Iteration 2 scheduling logic:
     * Decide which drone handles this fire.
     * Currently trivial (only one drone).
     * Iteration 3 will replace this with multi-drone selection logic.
     */
    private Endpoint chooseDroneFor(FireEvent e) {
        return droneAvailable ? Endpoint.DRONE : null;
    }
}