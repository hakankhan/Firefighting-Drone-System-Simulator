package subsystems;
import model.*;
import transport.*;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;

public class SchedulerSubsystem implements Runnable {
    private final Transport t;
    private final BlockingQueue<FireEvent> queue = new LinkedBlockingQueue<>();

    public SchedulerSubsystem(Transport t) { this.t = t; }

    public void run() {
        try {
            while (true) {
                Message m = t.receive(Endpoint.SCHEDULER);

                switch (m.type) {
                    case FIRE_EVENT -> queue.put((FireEvent) m.payload);
                    case POLL -> {
                        FireEvent next = queue.poll();
                        if (next == null) t.send(Endpoint.DRONE, new Message(MessageType.NO_TASK, "none", null));
                        else t.send(Endpoint.DRONE, new Message(MessageType.ASSIGNMENT, next.id, next));
                    }
                    case COMPLETE -> {
                        t.send(Endpoint.FIRE, m);  // forward to FireIncident
                    }
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
