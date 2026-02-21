package subsystems;

import model.*;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInfo;
import transport.Endpoint;
import transport.InMemoryTransport;
import transport.Transport;

import java.io.File;
import java.io.FileWriter;

import static org.junit.jupiter.api.Assertions.*;

public class SchedulerSubsystemFsmTest {

    private File makeZonesFile() throws Exception {
        File zoneFile = File.createTempFile("zones_test", ".csv");
        zoneFile.deleteOnExit();
        try (FileWriter w = new FileWriter(zoneFile)) {
            w.write("Zone ID,Zone Start,Zone End\n");
            w.write("1,(0;0),(10;10)\n");
            w.write("2,(10;0),(20;10)\n");
            w.write("3,(20;0),(30;10)\n");
        }
        return zoneFile;
    }

    /**
     * Small helper: wait until condition becomes true, or fail.
     */
    private void waitUntil(BooleanSupplier condition, long timeoutMs, String failMsg) throws Exception {
        long start = System.currentTimeMillis();
        while (!condition.getAsBoolean()) {
            if (System.currentTimeMillis() - start > timeoutMs) {
                fail(failMsg);
            }
            Thread.sleep(10);
        }
    }

    @FunctionalInterface
    private interface BooleanSupplier {
        boolean getAsBoolean();
    }

    @Test
    public void enqueueFireEvent_increasesActiveIncidentCount() throws Exception {
        Transport t = new InMemoryTransport();
        SchedulerSubsystem sched = new SchedulerSubsystem(t, makeZonesFile());
        Thread th = new Thread(sched, "Sched-Enqueue");
        th.start();

        assertEquals(0, sched.getActiveIncidentCount());

        FireEvent fe = new FireEvent("E1", "14:03:15", 1, EventType.FIRE_DETECTED, Severity.Low);
        t.send(Endpoint.SCHEDULER, new Message(MessageType.FIRE_EVENT, fe.id, fe));

        waitUntil(() -> sched.getActiveIncidentCount() == 1, 500,
                "Active incidents should become 1 after FIRE_EVENT is queued.");

        th.interrupt();
        th.join(1000);
        assertFalse(th.isAlive());
    }

    @Test
    public void dispatchOnDroneAvailable_sendsAssignment_andKeepsActiveCountAtOne() throws Exception {
        Transport t = new InMemoryTransport();
        SchedulerSubsystem sched = new SchedulerSubsystem(t, makeZonesFile());
        Thread th = new Thread(sched, "Sched-Dispatch");
        th.start();

        FireEvent fe = new FireEvent("E1", "14:03:15", 1, EventType.FIRE_DETECTED, Severity.Low);
        t.send(Endpoint.SCHEDULER, new Message(MessageType.FIRE_EVENT, fe.id, fe));

        waitUntil(() -> sched.getActiveIncidentCount() == 1, 500,
                "Expected 1 active incident after enqueue.");

        // Make drone available -> should dispatch
        t.send(Endpoint.SCHEDULER, new Message(MessageType.DRONE_AVAILABLE, "avail", null));

        Message assign = t.receive(Endpoint.DRONE);
        assertEquals(MessageType.ASSIGNMENT, assign.type);
        assertEquals(fe.id, assign.correlationId);

        // Still 1 active incident (queued -> in-progress)
        assertEquals(1, sched.getActiveIncidentCount());

        th.interrupt();
        th.join(1000);
        assertFalse(th.isAlive());
    }

    @Test
    public void completeForwardsToFire_andActiveCountBecomesZero() throws Exception {
        Transport t = new InMemoryTransport();
        SchedulerSubsystem sched = new SchedulerSubsystem(t, makeZonesFile());
        Thread th = new Thread(sched, "Sched-Complete");
        th.start();

        FireEvent fe = new FireEvent("E1", "14:03:15", 1, EventType.FIRE_DETECTED, Severity.Low);

        // Enqueue + dispatch
        t.send(Endpoint.SCHEDULER, new Message(MessageType.FIRE_EVENT, fe.id, fe));
        t.send(Endpoint.SCHEDULER, new Message(MessageType.DRONE_AVAILABLE, "avail", null));
        Message assign = t.receive(Endpoint.DRONE);
        assertEquals(MessageType.ASSIGNMENT, assign.type);

        // Send COMPLETE -> scheduler should forward to FIRE
        t.send(Endpoint.SCHEDULER, new Message(MessageType.COMPLETE, fe.id, fe));
        Message forwarded = t.receive(Endpoint.FIRE);

        assertEquals(MessageType.COMPLETE, forwarded.type);
        assertEquals(fe.id, forwarded.correlationId);

        waitUntil(() -> sched.getActiveIncidentCount() == 0, 500,
                "Active incidents should become 0 after COMPLETE.");

        th.interrupt();
        th.join(1000);
        assertFalse(th.isAlive());
    }

    @Test
    public void pollWithNoWork_sendsNoTask() throws Exception {
        Transport t = new InMemoryTransport();
        SchedulerSubsystem sched = new SchedulerSubsystem(t, makeZonesFile());
        Thread th = new Thread(sched, "Sched-PollNoWork");
        th.start();

        assertEquals(0, sched.getActiveIncidentCount());

        t.send(Endpoint.SCHEDULER, new Message(MessageType.POLL, "poll", null));
        Message reply = t.receive(Endpoint.DRONE);

        assertEquals(MessageType.NO_TASK, reply.type);

        th.interrupt();
        th.join(1000);
        assertFalse(th.isAlive());
    }

    @Test
    public void fifo_twoEvents_dispatchedInOrder() throws Exception {
        Transport t = new InMemoryTransport();
        SchedulerSubsystem sched = new SchedulerSubsystem(t, makeZonesFile());
        Thread th = new Thread(sched, "Sched-FIFO");
        th.start();

        FireEvent fe1 = new FireEvent("E1", "14:03:15", 1, EventType.FIRE_DETECTED, Severity.Low);
        FireEvent fe2 = new FireEvent("E2", "14:04:00", 2, EventType.DRONE_REQUEST, Severity.Moderate);

        // Enqueue both while drone unavailable
        t.send(Endpoint.SCHEDULER, new Message(MessageType.FIRE_EVENT, fe1.id, fe1));
        t.send(Endpoint.SCHEDULER, new Message(MessageType.FIRE_EVENT, fe2.id, fe2));

        waitUntil(() -> sched.getActiveIncidentCount() == 2, 500,
                "Expected 2 active incidents after enqueueing two events.");

        // Dispatch first
        t.send(Endpoint.SCHEDULER, new Message(MessageType.DRONE_AVAILABLE, "avail1", null));
        Message a1 = t.receive(Endpoint.DRONE);
        assertEquals(MessageType.ASSIGNMENT, a1.type);
        assertEquals(fe1.id, a1.correlationId, "First dispatch should be the first queued event (FIFO).");

        // Complete first -> then make available again -> should dispatch second
        t.send(Endpoint.SCHEDULER, new Message(MessageType.COMPLETE, fe1.id, fe1));
        Message fwd1 = t.receive(Endpoint.FIRE);
        assertEquals(fe1.id, fwd1.correlationId);

        t.send(Endpoint.SCHEDULER, new Message(MessageType.DRONE_AVAILABLE, "avail2", null));
        Message a2 = t.receive(Endpoint.DRONE);
        assertEquals(MessageType.ASSIGNMENT, a2.type);
        assertEquals(fe2.id, a2.correlationId, "Second dispatch should be the second queued event (FIFO).");

        th.interrupt();
        th.join(1000);
        assertFalse(th.isAlive());
    }

    @AfterEach
    public void afterEachTest(TestInfo info) {
        System.out.println("[TEST PASSED] " + info.getDisplayName());
    }
}