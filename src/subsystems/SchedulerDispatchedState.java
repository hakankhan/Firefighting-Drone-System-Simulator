package subsystems;

import model.Message;

/**
 * DISPATCHED:
 * - Drone has an assignment in progress.
 * - We still accept FIRE_EVENT and queue it.
 * - When COMPLETE arrives: return to WAITING and wait for next POLL/availability signal
 *   before dispatching again (keeps compatibility with poll-based drone flow).
 */
public class SchedulerDispatchedState implements SchedulerState {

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
