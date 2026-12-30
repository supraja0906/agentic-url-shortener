package com.agentic.orchestration;

import org.springframework.stereotype.Component;

import java.util.List;

/**
 * Reliability metrics across all pipeline runs: success rate, retry and rollback
 * frequency, MTTR (mean time from a node's first failure to its eventual success),
 * and end-to-end latency. These are the numbers that tell you whether controlled
 * autonomy is actually working, rather than assuming it.
 */
@Component
public class MetricsService {

    public record ReliabilityMetrics(
            int totalRuns,
            int completedRuns,
            int failedRuns,
            double successRate,
            int totalRetries,
            double retriesPerRun,
            int totalRollbacks,
            double rollbacksPerRun,
            double mttrMillis,
            double averageLatencyMillis) {
    }

    private final PipelineEngine engine;

    public MetricsService(PipelineEngine engine) {
        this.engine = engine;
    }

    public ReliabilityMetrics snapshot() {
        List<PipelineRun> runs = engine.allRuns();
        List<PipelineRun> finished = runs.stream()
                .filter(r -> r.status() == PipelineRun.Status.COMPLETED
                        || r.status() == PipelineRun.Status.FAILED
                        || r.status() == PipelineRun.Status.REJECTED)
                .toList();
        long completed = finished.stream()
                .filter(r -> r.status() == PipelineRun.Status.COMPLETED).count();
        int retries = runs.stream().mapToInt(PipelineRun::retryCount).sum();
        int rollbacks = runs.stream().mapToInt(PipelineRun::rollbackCount).sum();
        double mttr = runs.stream()
                .flatMap(r -> r.recoveryMillis().stream())
                .mapToLong(Long::longValue).average().orElse(0.0);
        double latency = finished.stream()
                .mapToLong(PipelineRun::latencyMillis).average().orElse(0.0);
        int total = runs.size();
        return new ReliabilityMetrics(
                total,
                (int) completed,
                finished.size() - (int) completed,
                finished.isEmpty() ? 0.0 : (double) completed / finished.size(),
                retries,
                total == 0 ? 0.0 : (double) retries / total,
                rollbacks,
                total == 0 ? 0.0 : (double) rollbacks / total,
                mttr,
                latency);
    }
}
