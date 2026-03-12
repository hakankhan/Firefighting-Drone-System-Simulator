package subsystems;

import gui.GUI;
import io.ZoneCsvReader;
import model.FireEvent;
import model.Message;
import model.MessageType;
import model.Zone;
import transport.ReceivedMessage;
import transport.Transport;
import transport.TransportAddress;
import transport.UdpConfig;
import transport.UdpTransport;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.atomic.AtomicInteger;

public class SchedulerSubsystem implements Runnable {
    private static final File DEFAULT_ZONE_INPUT = new File("data/Sample_zone_file.csv");

    private final Transport t;
    private final BlockingQueue<FireEvent> queue = new LinkedBlockingQueue<>();
    private final ZoneCsvReader reader;
    private final File zoneInput;
    private List<Zone> zones;

    private final AtomicInteger inProgress = new AtomicInteger(0);
    private SchedulerState state;
    private volatile boolean droneAvailable = false;
    private volatile TransportAddress droneAddress;
    private volatile TransportAddress fireAddress;
    private volatile TransportAddress lastDroneSender;

    private interface SchedulerState {
        void onEnter(SchedulerSubsystem ctx);

        void handleMessage(SchedulerSubsystem ctx, Message m) throws IOException, InterruptedException;

        String name();
    }

    private class SchedulerDispatchedState implements SchedulerState {

        @Override
        public void onEnter(SchedulerSubsystem ctx) {
            ctx.setDroneAvailable(false);
        }

        @Override
        public void handleMessage(SchedulerSubsystem ctx, Message m) throws IOException, InterruptedException {
            switch (m.type) {
                case FIRE_EVENT -> ctx.enqueueFireEvent(m);
                case DRONE_ARRIVED -> ctx.onDroneArrived(m);
                case COMPLETE -> {
                    ctx.onComplete(m);
                    ctx.setDroneAvailable(true);
                    ctx.setState(new SchedulerWaitingState());
                }
                case DRONE_AVAILABLE -> {
                    ctx.setDroneAvailable(true);
                    if (ctx.hasQueuedWork()) {
                        ctx.dispatchNext();
                        ctx.setState(new SchedulerDispatchedState());
                    } else {
                        ctx.setState(new SchedulerWaitingState());
                    }
                }
                case POLL -> {
                }
                case ASSIGNMENT, NO_TASK -> System.out.println("[SCHEDULER] Ignored unexpected message type: " + m.type);
            }
        }

        @Override
        public String name() {
            return "DISPATCHED";
        }
    }

    public class SchedulerWaitingState implements SchedulerState {

        @Override
        public void onEnter(SchedulerSubsystem ctx) {
        }

        @Override
        public void handleMessage(SchedulerSubsystem ctx, Message m) throws IOException, InterruptedException {
            switch (m.type) {
                case FIRE_EVENT -> {
                    ctx.enqueueFireEvent(m);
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
                    ctx.onComplete(m);
                    ctx.setDroneAvailable(true);
                }
                case DRONE_ARRIVED -> ctx.onDroneArrived(m);
                case POLL -> {
                    ctx.setDroneAvailable(true);
                    if (ctx.hasQueuedWork()) {
                        ctx.dispatchNext();
                        ctx.setState(new SchedulerDispatchedState());
                    } else {
                        ctx.sendNoTask();
                    }
                }
                case ASSIGNMENT, NO_TASK -> System.out.println("[SCHEDULER] Ignored unexpected message type: " + m.type);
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
                ReceivedMessage received = t.receive();
                rememberSender(received);
                state.handleMessage(this, received.message);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (IOException e) {
            System.out.println("[SCHEDULER] Transport error: " + e.getMessage());
        } finally {
            t.close();
        }
    }

    public void setState(SchedulerState newState) {
        this.state = newState;
        newState.onEnter(this);
    }

    public List<Zone> getZones() {
        return zones;
    }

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
        FireEvent fireEvent = m.fireEvent;
        if (fireEvent == null) {
            System.out.println("[SCHEDULER] Ignored FIRE_EVENT with invalid payload.");
            return;
        }
        queue.put(fireEvent);
    }

    public void dispatchNext() throws IOException {
        FireEvent next = queue.peek();
        if (next == null) return;

        TransportAddress chosen = chooseDroneFor(next);
        if (chosen == null) {
            System.out.println("[SCHEDULER] Cannot dispatch " + next.id + ": no known drone address.");
            return;
        }

        queue.poll();
        droneAvailable = false;
        inProgress.incrementAndGet();

        t.send(chosen, new Message(MessageType.ASSIGNMENT, next.id, "SCHEDULER", next));
        System.out.println("[SCHEDULER] Dispatched " + next.id + " to " + chosen);
    }

    public void onComplete(Message m) throws IOException {
        if (fireAddress == null) {
            System.out.println("[SCHEDULER] COMPLETE " + m.correlationId + " received but fire address is unknown.");
        } else {
            t.send(fireAddress, new Message(MessageType.COMPLETE, m.correlationId, "SCHEDULER", m.fireEvent));
        }
        inProgress.updateAndGet(count -> Math.max(0, count - 1));
        System.out.println("[SCHEDULER] COMPLETE " + m.correlationId);
    }

    public void onDroneArrived(Message m) {
        System.out.println("[SCHEDULER] Drone arrived at zone for event " + m.correlationId);
    }

    public void sendNoTask() throws IOException {
        TransportAddress replyTarget = lastDroneSender != null ? lastDroneSender : droneAddress;
        if (replyTarget == null) {
            System.out.println("[SCHEDULER] Cannot send NO_TASK: no known drone address.");
            return;
        }
        t.send(replyTarget, new Message(MessageType.NO_TASK, "none", "SCHEDULER", null));
    }

    private void rememberSender(ReceivedMessage received) {
        MessageType type = received.message.type;
        switch (type) {
            case FIRE_EVENT -> fireAddress = received.sender;
            case POLL, DRONE_AVAILABLE, DRONE_ARRIVED, COMPLETE -> {
                droneAddress = received.sender;
                lastDroneSender = received.sender;
            }
            case ASSIGNMENT, NO_TASK -> {
            }
        }
    }

    private TransportAddress chooseDroneFor(FireEvent e) {
        return droneAvailable ? droneAddress : null;
    }

    public static void main(String[] args) {
        if (!(DEFAULT_ZONE_INPUT.exists() && DEFAULT_ZONE_INPUT.isFile())) {
            System.out.println("[SCHEDULER] Input file not found: " + DEFAULT_ZONE_INPUT.getPath());
            return;
        }

        try {
            Transport transport = new UdpTransport(UdpConfig.SCHEDULER_PORT);
            GUI gui = new GUI();
            SchedulerSubsystem schedulerSubsystem = new SchedulerSubsystem(transport, DEFAULT_ZONE_INPUT);
            Thread schedulerThread = new Thread(schedulerSubsystem, "Scheduler");
            schedulerThread.start();
            gui.setSchedulerSubsys(schedulerSubsystem);

            System.out.println("[SCHEDULER] Listening on UDP port " + UdpConfig.SCHEDULER_PORT);

            schedulerThread.join();
        } catch (IOException e) {
            System.out.println("[SCHEDULER] Failed to start scheduler transport: " + e.getMessage());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
