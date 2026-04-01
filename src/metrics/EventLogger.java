package metrics;

import java.io.*;
import java.time.Instant;
import java.time.ZoneId;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;


/**
 * EventLogger.java
 * <p>
 * Simple in-memory logger that periodically flushes
 * log events to the terminal using a daemon thread.
 *
 * @author Dr. Rami Sabouni,
 * Systems and Computer Engineering,
 * Carleton University
 * @version 1.0, March 3rd, 2026
 */

public class EventLogger {
    /**
     * LogEvent represents one entry in the event log.
     * <p>
     * Each event stores:
     * - currTime: timestamp when event was created
     * - entity: component generating the event (Producer, Consumer, Buffer)
     * - code: event type (Add, Remove, WAIT_FULL, etc.)
     * - data: optional additional information
     */
    private static class LogEvent {
        final long time;      // currTime the event was created (ms)
        final String entity;  // component generating the event
        final String code;    // event code describing what happened
        final String[] data;  // optional extra information

        LogEvent(long time, String entity, String code, String... data) {
            this.time = time;
            this.entity = entity;
            this.code = code;
            this.data = data;
        }

        // convert a log string back into a LogEvent
        LogEvent(String log) {
            String[] items = log.substring("Event log: [".length(), log.length() - 1).split(",\\s*");
            time = LocalDateTime.parse(items[0], FORMATTER).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli();
            entity = items[1];
            code = items[2];
            if (items.length > 3) {
                data = Arrays.copyOfRange(items, 3, items.length);
            } else {
                data = null;
            }
        }

        /**
         * Converts the event into a log entry.
         */
        String format() {
            // Format the current currTime into a readable timestamp
            // HAD TO MODIFY THIS SINCE IT WAS OVERWRITING THE TIME CAUSING ME SO MUCH GRIEF WHY WAS IT LIKE THIS IN THE FIRST PLACE???? THIS PROBABALY RUINED SO MANY OTHER PEOPLE'S ASSIGNMENTS
//            String timestamp = LocalDateTime.now().format(FORMATTER);
            String timestamp = LocalDateTime.ofInstant(Instant.ofEpochMilli(this.time), ZoneId.systemDefault()).format(FORMATTER);

            String log = "Event log: [" +
                    timestamp + ", " +
                    entity + ", " +
                    code;

            // Append additional fields if present
            if (data != null) {
                for (String d : data) {
                    log += ", " + d;
                }
            }

            log += "]";
            return log;
        }
    }

    FileWriter out;
    String path;
    static final LinkedList<LogEvent> readQueue = new LinkedList<>();

    /**
     * Thread-safe queue used to store log events.
     */
    private final ConcurrentLinkedQueue<LogEvent> queue =
            new ConcurrentLinkedQueue<>();

    /**
     * Scheduler used to periodically flush events from memory
     * to the terminal.
     */
    private final ScheduledExecutorService scheduler;

    /**
     * Formatter used to create timestamps.
     */
    private static final DateTimeFormatter FORMATTER =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS");


    /**
     * Constructor
     * <p>
     * Creates a background daemon thread that periodically flushes
     * the in-memory log queue.
     *
     * @param periodMs interval between flush operations in milliseconds
     */
    public EventLogger(long periodMs, String path) {
        this.path = path;
        try {
            out = new FileWriter(path);
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
        // Create daemon scheduler thread
        ThreadFactory factory = new ThreadFactory() {
            @Override
            public Thread newThread(Runnable r) {
                Thread t = new Thread(r, "log-flusher-daemon");
                t.setDaemon(true); // make it a daemon thread
                return t;
            }
        };

        // Create a scheduler with one background thread
        scheduler = Executors.newSingleThreadScheduledExecutor(factory);

        // Schedule periodic execution of the flush() method.
        scheduler.scheduleAtFixedRate(
                this::flush,      // method to execute
                periodMs,         // initial delay before first run
                periodMs,         // interval between runs
                TimeUnit.MILLISECONDS
        );
    }

    /**
     * Adds a new event to the log queue.
     * <p>
     * This method is intentionally very lightweight so that
     * application threads do not spend currTime performing I/O.
     *
     * @param entity    component generating the event
     * @param eventCode type of event
     * @param data      optional extra information
     */
    public void log(String entity, String eventCode, String... data) {
        // Create a new log event and insert it into the queue
        queue.add(new LogEvent(
                System.currentTimeMillis(),
                entity,
                eventCode,
                data
        ));
    }


    /**
     * Flush operation executed by the background scheduler thread.
     * <p>
     * This method drains the queue and prints all events
     * currently waiting in memory.
     */
    public void flush() {

        LogEvent e;
        // Remove events one by one until queue becomes empty
        while ((e = queue.poll()) != null) {
//            System.out.println(e.format());
            try {
                out.write(e.format() + "\n");
            } catch (IOException ex) {
                throw new RuntimeException(ex);
            }
        }
        try {
            out.flush();
        } catch (IOException ex) {
            throw new RuntimeException(ex);
        }
    }

    /**
     * Optional shutdown method.
     * <p>
     * Stops the scheduler thread and performs a final flush.
     * <p>
     * Since the scheduler thread is a daemon thread,
     * this method is not strictly required for program termination,
     * but it ensures no events remain unprinted.
     */
    public void shutdown() {
        // Immediately stop scheduled tasks
        scheduler.shutdownNow();

        // Flush remaining events
        flush();
        try {
            out.close();
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
    }

    static private class ThreadInfo {
        // helper class to store performance data
        long currTime = 0;
        long totalWaitingTime = 0, totalBusyTime = 0;
        int itemsProduced = 0;

        public void addWaitingTime(long nextTime) {
            totalWaitingTime += nextTime - currTime;
            currTime = nextTime;
        }

        public void addBusyTime(long nextTime) {
            totalBusyTime += nextTime - currTime;
            currTime = nextTime;
        }
    }

    // print the metrics from a logfile at a specific path. static since maybe would want to go over multiple different log files long after they were finished.
    public static void parseLogAndPrintMetrics(String path) {
        FileReader r;
        Map<String, ThreadInfo> threads = new HashMap<>();
        long startTime = 0, endTime = 0;
        try {
            r = new FileReader(path);
        } catch (FileNotFoundException e) {
            throw new RuntimeException(e);
        }
        // append all lines in the log to a queue
        try {
            for (String l : r.readAllLines()) {
                readQueue.add(new LogEvent(l));
            }

        } catch (IOException e) {
            throw new RuntimeException(e);
        }
        // close file since we are done with it
        try {
            r.close();
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
        // pull the start and end times
        if (readQueue.peekFirst() != null) {
            startTime = readQueue.peekFirst().time;
            endTime = readQueue.peekLast().time;
        }

        // iterate over the queue and handle the logs accordingly
        for (LogEvent e : readQueue) {
            switch (e.code) {
                // start of a new thread, make a new ThreadInfo class
                case "START" -> {
                    threads.put(e.entity, new ThreadInfo());
                }
                // cooldown was added since Dr. Sabouni specified that the Thread.sleep outside the critical section
                // is just a cooldown of sorts and does not contribute to busy/waiting currTime
                case "WAITING", "COOLDOWN_COMPLETE" -> {
                    threads.get(e.entity).currTime = e.time;
                }
                // these both signal we started a busy currTime, store the current waiting currTime
                case "COMPONENTS_PLACING", "ASSEMBLING_DRONE" -> {
                    ThreadInfo t = threads.get(e.entity);
                    t.addWaitingTime(e.time);

                }
                // these both signal we started a waiting currTime, store the current busy currTime
                case "COMPONENTS_PLACED", "ASSEMBLED_DRONE" -> {
                    ThreadInfo t = threads.get(e.entity);
                    t.addBusyTime(e.time);
                    t.itemsProduced++;
                }
                // end of the threads, print out the metrics (Response currTime, Utilization)
                case "DONE" -> {
                    ThreadInfo t = threads.get(e.entity);
                    System.out.println(e.entity + ":\nTotal busy currTime: " + t.totalBusyTime + " ms\nTotal waiting currTime: " + t.totalWaitingTime +
                            " ms\nNum Drones Assembled: " + t.itemsProduced + "\nAverage Response Time: " +
                            String.format("%.2f", (double) (t.totalBusyTime) / t.itemsProduced) + " ms\nUtilization ratio: " +
                            String.format("%.2f", (double) t.totalBusyTime / (t.totalWaitingTime + t.totalBusyTime) * 100) + "%\n");
                }
            }
        }
        int droneCount = threads.get("Agent").itemsProduced;
        // all events have been handled, now print the throughput for the whole system
        System.out.println("Number of drones: " + droneCount + "\nTotal currTime: " + String.format("%.2f", (double) (endTime - startTime) / 1000) +
                " Sec\n" + "Throughput: " + String.format("%.2f", (double) droneCount / ((endTime - startTime) / 1000)) + " Drones per Sec");
    }
}