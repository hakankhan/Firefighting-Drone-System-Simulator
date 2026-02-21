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

    private final Transport t;
    private final BlockingQueue<FireEvent> queue = new LinkedBlockingQueue<>();
    private final ZoneCsvReader reader;
    private final File zoneInput;
    private List<Zone> zones;
    private final AtomicInteger inProgress = new AtomicInteger(0); // Shared with GUI thread via getActiveIncidentCount

    // Iteration 2: scheduler state pattern
    private SchedulerState state;

    // Single-drone bookkeeping
    private volatile boolean droneAvailable = false;

    /**
     * State Pattern interface for the Scheduler FSM.
     * Every scheduler-state must implement how it handles incoming messages.
     */
    private interface SchedulerState {
        void onEnter(SchedulerSubsystem ctx);
        void handleMessage(SchedulerSubsystem ctx, Message m) throws InterruptedException;
        String name();
    }

    /**
     * DISPATCHED:
     * - Drone has an assignment in progress.
     * - We still accept FIRE_EVENT and queue it.
     * - When COMPLETE arrives: return to WAITING and wait for next POLL/availability signal
     *   before dispatching again (keeps compatibility with poll-based drone flow).
     */
    private class SchedulerDispatchedState implements SchedulerState {

        @Override
        public void onEnter(SchedulerSubsystem ctx) {
            // Optional debug
            // System.out.println("[SCHED] Enter DISPATCHED");
            ctx.setDroneAvailable(false);
        }

        @Override
        public void handleMessage(SchedulerSubsystem ctx, Message m) throws InterruptedException {
            switch (m.type) {
                case FIRE_EVENT -> ctx.enqueueFireEvent(m);

                case DRONE_ARRIVED -> ctx.onDroneArrived(m);

                case COMPLETE -> {
                    ctx.onComplete(m);
                    ctx.setDroneAvailable(true);
                    ctx.setState(new SchedulerWaitingState());
                }

                case DRONE_AVAILABLE -> {
                    // If drone says available while we're dispatched, accept it but be robust.
                    ctx.setDroneAvailable(true);
                    if (ctx.hasQueuedWork()) {
                        ctx.dispatchNext();
                        ctx.setState(new SchedulerDispatchedState());
                    } else {
                        ctx.setState(new SchedulerWaitingState());
                    }
                }

                case POLL -> {
                    // ignore poll while dispatched
                    // To ensure that if drone finishes event and has agent leftover, it starts servicing next event immediately instead of going back to base first
                }
            }
        }

        @Override
        public String name() {
            return "DISPATCHED";
        }
    }

    /**
     * WAITING:
     * - Either no drone available OR queue is empty (or both).
     * - FIRE_EVENT gets queued.
     * - POLL/DRONE_AVAILABLE can trigger dispatch if queue not empty.
     */
    public class SchedulerWaitingState implements SchedulerState {

        @Override
        public void onEnter(SchedulerSubsystem ctx) {
            // Optional: debug
            // System.out.println("[SCHED] Enter WAITING");
        }

        @Override
        public void handleMessage(SchedulerSubsystem ctx, Message m) throws InterruptedException {
            switch (m.type) {
                case FIRE_EVENT -> {
                    ctx.enqueueFireEvent(m);
                    // If drone available, we can dispatch immediately
                    if (ctx.isDroneAvailable() && ctx.hasQueuedWork()) {
                        ctx.dispatchNext();
                        ctx.setState(new SchedulerDispatchedState());
                    }
                }

                case DRONE_AVAILABLE -> {
                    ctx.setDroneAvailable(true);
                    if (ctx.hasQueuedWork()) {
                        ctx.dispatchNext();
                        ctx.setState(new SchedulerDispatchedState());
                    }
                }

                case COMPLETE -> {
                    // completion can arrive even if we thought we were waiting (robustness)
                    ctx.onComplete(m);
                    ctx.setDroneAvailable(true);
                }

                case DRONE_ARRIVED -> {
                    ctx.onDroneArrived(m);
                }

                case POLL -> {
                    // Backward compat (if an old drone uses POLL). Treat as "available right now".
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
        this.state = new SchedulerWaitingState();
    }

    @Override
    public void run() {
        try {
            zones = reader.read(zoneInput);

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

    public List<Zone> getZones() {
        return zones;
    }

    // Total active work = queued incidents + currently assigned incident(s).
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

    public void enqueueFireEvent(Message m) throws InterruptedException {
        if (!(m.payload instanceof FireEvent fireEvent)) {
            System.out.println("[SCHEDULER] Ignored FIRE_EVENT with invalid payload.");
            return;
        }
        queue.put(fireEvent);
    }

    public void dispatchNext() throws InterruptedException {
        FireEvent next = queue.poll();
        if (next == null) {
            return;
        }

        droneAvailable = false;
        inProgress.incrementAndGet();
        t.send(Endpoint.DRONE, new Message(MessageType.ASSIGNMENT, next.id, next));
        System.out.println("[SCHEDULER] Dispatched " + next.id);
    }

    public void onComplete(Message m) throws InterruptedException {
        // forward to FireIncidentSubsystem
        t.send(Endpoint.FIRE, m);
        inProgress.updateAndGet(count -> Math.max(0, count - 1));
        System.out.println("[SCHEDULER] COMPLETE " + m.correlationId);
    }

    public void onDroneArrived(Message m) {
        System.out.println("[SCHEDULER] Drone arrived at zone for event " + m.correlationId);
    }

    public void sendNoTask() throws InterruptedException {
        t.send(Endpoint.DRONE, new Message(MessageType.NO_TASK, "none", null));
    }
}
