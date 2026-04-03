package metrics;

import model.DroneOperationState;
import model.FireEvent;

import java.text.DecimalFormat;
import java.time.Duration;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public class SimulationMetricsTracker {
    private static final DecimalFormat SECONDS_FORMAT = new DecimalFormat("0.00");
    private static final DecimalFormat PERCENT_FORMAT = new DecimalFormat("0.0");

    private static final class EventMetrics {
        private final LocalTime createdTime;
        private LocalTime firstArrivalTime;
        private LocalTime completionTime;

        private EventMetrics(LocalTime createdTime) {
            this.createdTime = createdTime;
        }
    }

    private static final class DroneMetrics {
        private DroneOperationState lastState;
        private LocalTime lastStateTime;
        private long activeNanos;
        private long observedNanos;

        private DroneMetrics(DroneOperationState lastState, LocalTime lastStateTime) {
            this.lastState = lastState;
            this.lastStateTime = lastStateTime;
        }
    }

    private final Map<String, EventMetrics> eventMetrics = new HashMap<>();
    private final Map<String, DroneMetrics> droneMetrics = new HashMap<>();

    public void recordEventCreated(FireEvent event, LocalTime createdTime) {
        if (event == null || createdTime == null || !event.isFireIncident()) {
            return;
        }
        eventMetrics.putIfAbsent(event.id, new EventMetrics(createdTime));
    }

    public void recordFirstArrival(String eventId, LocalTime arrivalTime) {
        if (eventId == null || arrivalTime == null) {
            return;
        }
        EventMetrics metrics = eventMetrics.get(eventId);
        if (metrics != null && metrics.firstArrivalTime == null) {
            metrics.firstArrivalTime = arrivalTime;
        }
    }

    public Double responseSecondsFor(String eventId) {
        if (eventId == null) {
            return null;
        }
        EventMetrics metrics = eventMetrics.get(eventId);
        if (metrics == null || metrics.firstArrivalTime == null) {
            return null;
        }
        return toSeconds(metrics.createdTime, metrics.firstArrivalTime);
    }

    public Double completionSecondsFor(String eventId) {
        if (eventId == null) {
            return null;
        }
        EventMetrics metrics = eventMetrics.get(eventId);
        if (metrics == null || metrics.completionTime == null) {
            return null;
        }
        return toSeconds(metrics.createdTime, metrics.completionTime);
    }

    public void recordCompletion(String eventId, LocalTime completionTime) {
        if (eventId == null || completionTime == null) {
            return;
        }
        EventMetrics metrics = eventMetrics.get(eventId);
        if (metrics != null && metrics.completionTime == null) {
            metrics.completionTime = completionTime;
        }
    }

    public void recordDroneStatus(String droneId, DroneOperationState state, LocalTime observedAt) {
        if (droneId == null || state == null || observedAt == null) {
            return;
        }

        DroneMetrics metrics = droneMetrics.get(droneId);
        if (metrics == null) {
            droneMetrics.put(droneId, new DroneMetrics(state, observedAt));
            return;
        }

        long elapsedNanos = elapsedNanos(metrics.lastStateTime, observedAt);
        if (elapsedNanos > 0L) {
            metrics.observedNanos += elapsedNanos;
            if (isActive(metrics.lastState)) {
                metrics.activeNanos += elapsedNanos;
            }
        }
        metrics.lastState = state;
        metrics.lastStateTime = observedAt;
    }

    public void finalizeAt(LocalTime finalTime) {
        if (finalTime == null) {
            return;
        }
        for (DroneMetrics metrics : droneMetrics.values()) {
            long elapsedNanos = elapsedNanos(metrics.lastStateTime, finalTime);
            if (elapsedNanos <= 0L) {
                continue;
            }
            metrics.observedNanos += elapsedNanos;
            if (isActive(metrics.lastState)) {
                metrics.activeNanos += elapsedNanos;
            }
            metrics.lastStateTime = finalTime;
        }
    }

    public SimulationMetricsSnapshot snapshot() {
        List<Double> responseSeconds = new ArrayList<>();
        List<Double> completionSeconds = new ArrayList<>();

        for (EventMetrics metrics : eventMetrics.values()) {
            if (metrics.firstArrivalTime != null) {
                responseSeconds.add(toSeconds(metrics.createdTime, metrics.firstArrivalTime));
            }
            if (metrics.completionTime != null) {
                completionSeconds.add(toSeconds(metrics.createdTime, metrics.completionTime));
            }
        }

        Map<String, Double> utilization = new LinkedHashMap<>();
        droneMetrics.entrySet().stream()
                .sorted(Map.Entry.comparingByKey())
                .forEach(entry -> {
                    DroneMetrics metrics = entry.getValue();
                    double percent = metrics.observedNanos <= 0L
                            ? 0.0
                            : (metrics.activeNanos * 100.0) / metrics.observedNanos;
                    utilization.put(entry.getKey(), percent);
                });

        return new SimulationMetricsSnapshot(
                average(responseSeconds),
                maximum(responseSeconds),
                average(completionSeconds),
                maximum(completionSeconds),
                utilization
        );
    }

    public List<String> toDisplayLines() {
        SimulationMetricsSnapshot snapshot = snapshot();
        List<String> lines = new ArrayList<>();
        lines.add("Average Event Response Time: " + formatSeconds(snapshot.getAverageEventResponseSeconds()));
        lines.add("Maximum Event Response Time: " + formatSeconds(snapshot.getMaximumEventResponseSeconds()));
        lines.add("Average Event Completion Time: " + formatSeconds(snapshot.getAverageEventCompletionSeconds()));
        lines.add("Maximum Event Completion Time: " + formatSeconds(snapshot.getMaximumEventCompletionSeconds()));
        if (snapshot.getDroneUtilizationPercentages().isEmpty()) {
            lines.add("Drone Utilization: N/A");
        } else {
            snapshot.getDroneUtilizationPercentages().entrySet().stream()
                    .sorted(Comparator.comparing(Map.Entry::getKey))
                    .forEach(entry -> lines.add(entry.getKey() + " Utilization: "
                            + PERCENT_FORMAT.format(entry.getValue()) + "%"));
        }
        return lines;
    }

    private static boolean isActive(DroneOperationState state) {
        return state == DroneOperationState.EN_ROUTE
                || state == DroneOperationState.DROPPING_AGENT
                || state == DroneOperationState.RETURNING_TO_BASE;
    }

    private static long elapsedNanos(LocalTime start, LocalTime end) {
        if (start == null || end == null) {
            return 0L;
        }
        long nanos = Duration.between(start, end).toNanos();
        return Math.max(0L, nanos);
    }

    private static double toSeconds(LocalTime start, LocalTime end) {
        return elapsedNanos(start, end) / 1_000_000_000.0;
    }

    private static Double average(List<Double> values) {
        if (values.isEmpty()) {
            return null;
        }
        double sum = 0.0;
        for (Double value : values) {
            sum += value;
        }
        return sum / values.size();
    }

    private static Double maximum(List<Double> values) {
        if (values.isEmpty()) {
            return null;
        }
        double max = Double.NEGATIVE_INFINITY;
        for (Double value : values) {
            max = Math.max(max, value);
        }
        return max;
    }

    private static String formatSeconds(Double value) {
        return value == null ? "N/A" : SECONDS_FORMAT.format(value) + " s";
    }
}
