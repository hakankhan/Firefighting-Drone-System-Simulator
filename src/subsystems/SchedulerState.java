package subsystems;

import model.Message;

/**
 * State Pattern interface for the Scheduler FSM.
 * Every scheduler-state must implement how it handles incoming messages.
 */
public interface SchedulerState {
    void onEnter(SchedulerSubsystem ctx);
    void handleMessage(SchedulerSubsystem ctx, Message m) throws InterruptedException;
    String name();
}