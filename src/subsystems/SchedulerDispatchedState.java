package subsystems;

import model.Message;

/**
 * DISPATCHED:
 * - Drone has an assignment in progress.
 * - We still accept FIRE_EVENT and queue it.
 * - When COMPLETE arrives: either dispatch next immediately (stay DISPATCHED)
 *   or go back to WAITING.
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

                if (ctx.hasQueuedWork()) {
                    ctx.dispatchNext();
                    // stay in DISPATCHED
                    ctx.setState(new SchedulerDispatchedState());
                } else {
                    ctx.setState(new SchedulerWaitingState());
                }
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
                // Old-style poll during dispatched -> respond with NO_TASK
                ctx.sendNoTask();
            }
        }
    }

    @Override
    public String name() {
        return "DISPATCHED";
    }
}