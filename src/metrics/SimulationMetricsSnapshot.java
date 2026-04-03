package metrics;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

public class SimulationMetricsSnapshot {
    private final Double averageEventResponseSeconds;
    private final Double maximumEventResponseSeconds;
    private final Double averageEventCompletionSeconds;
    private final Double maximumEventCompletionSeconds;
    private final Map<String, Double> droneUtilizationPercentages;

    public SimulationMetricsSnapshot(Double averageEventResponseSeconds,
                                     Double maximumEventResponseSeconds,
                                     Double averageEventCompletionSeconds,
                                     Double maximumEventCompletionSeconds,
                                     Map<String, Double> droneUtilizationPercentages) {
        this.averageEventResponseSeconds = averageEventResponseSeconds;
        this.maximumEventResponseSeconds = maximumEventResponseSeconds;
        this.averageEventCompletionSeconds = averageEventCompletionSeconds;
        this.maximumEventCompletionSeconds = maximumEventCompletionSeconds;
        this.droneUtilizationPercentages = Collections.unmodifiableMap(new LinkedHashMap<>(droneUtilizationPercentages));
    }

    public Double getAverageEventResponseSeconds() {
        return averageEventResponseSeconds;
    }

    public Double getMaximumEventResponseSeconds() {
        return maximumEventResponseSeconds;
    }

    public Double getAverageEventCompletionSeconds() {
        return averageEventCompletionSeconds;
    }

    public Double getMaximumEventCompletionSeconds() {
        return maximumEventCompletionSeconds;
    }

    public Map<String, Double> getDroneUtilizationPercentages() {
        return droneUtilizationPercentages;
    }
}
