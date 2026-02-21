package subsystems;

import model.Message;

/**
 * WAITING:
 * - Either no drone available OR queue is empty (or both).
 * - FIRE_EVENT gets queued.
 * - DRONE_AVAILABLE may trigger dispatch if queue not empty.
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
                if (ctx.hasQueuedWork()) {
                    ctx.dispatchNext();
                    ctx.setState(new SchedulerDispatchedState());
                }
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