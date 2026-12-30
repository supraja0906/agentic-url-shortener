package com.agentic.orchestration;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * State of one pipeline execution: node states, the append-only audit log, and the
 * counters that feed reliability metrics. In-memory for this prototype; a production
 * system would persist the audit log to an append-only store so lineage survives
 * restarts (stated as a limitation in the engineering summary).
 */
public class PipelineRun {

    public enum Status { RUNNING, WAITING_APPROVAL, COMPLETED, FAILED, REJECTED, SAFE_STOPPED }

    public enum NodeState { PENDING, RUNNING, WAITING_APPROVAL, SUCCEEDED, FAILED, INVALIDATED, ROLLED_BACK }

    /** One immutable audit entry. Sequence numbers make ordering explicit and gapless. */
    public record AuditEvent(long seq, Instant timestamp, String nodeId, String type, String detail) {
    }

    private final String id;
    private final String scenario;
    private final PipelineDefinition definition;
    private final StageContext context;
    private final Map<String, NodeState> nodeStates = new ConcurrentHashMap<>();
    private final List<AuditEvent> audit = Collections.synchronizedList(new ArrayList<>());
    private final List<String> completionOrder = Collections.synchronizedList(new ArrayList<>());
    private final List<Long> recoveryMillis = Collections.synchronizedList(new ArrayList<>());
    private final AtomicInteger auditSeq = new AtomicInteger(0);
    private final AtomicInteger retryCount = new AtomicInteger(0);
    private final AtomicInteger rollbackCount = new AtomicInteger(0);
    private final AtomicBoolean safeStopRequested = new AtomicBoolean(false);

    private volatile Status status = Status.RUNNING;
    private volatile Instant startedAt = Instant.now();
    private volatile Instant finishedAt;

    public PipelineRun(String id, String scenario, PipelineDefinition definition, StageContext context) {
        this.id = id;
        this.scenario = scenario;
        this.definition = definition;
        this.context = context;
        definition.nodeIds().forEach(nodeId -> nodeStates.put(nodeId, NodeState.PENDING));
    }

    public void audit(String nodeId, String type, String detail) {
        audit.add(new AuditEvent(auditSeq.incrementAndGet(), Instant.now(), nodeId, type, detail));
    }

    public boolean isTerminal() {
        return status == Status.COMPLETED || status == Status.FAILED
                || status == Status.REJECTED || status == Status.SAFE_STOPPED;
    }

    public long latencyMillis() {
        Instant end = finishedAt != null ? finishedAt : Instant.now();
        return Duration.between(startedAt, end).toMillis();
    }

    /** Mean time to recover: first failure of a node to that node's eventual success. */
    public double mttrMillis() {
        if (recoveryMillis.isEmpty()) return 0.0;
        return recoveryMillis.stream().mapToLong(Long::longValue).average().orElse(0.0);
    }

    public String id() { return id; }
    public String scenario() { return scenario; }
    public PipelineDefinition definition() { return definition; }
    public StageContext context() { return context; }
    public Status status() { return status; }
    public void setStatus(Status status) { this.status = status; }
    public Map<String, NodeState> nodeStates() { return nodeStates; }
    public List<AuditEvent> auditLog() { synchronized (audit) { return List.copyOf(audit); } }
    public List<String> completionOrder() { return completionOrder; }
    public List<Long> recoveryMillis() { return recoveryMillis; }
    public int retryCount() { return retryCount.get(); }
    public void incrementRetries() { retryCount.incrementAndGet(); }
    public int rollbackCount() { return rollbackCount.get(); }
    public void incrementRollbacks() { rollbackCount.incrementAndGet(); }
    public AtomicBoolean safeStopRequested() { return safeStopRequested; }
    public Instant startedAt() { return startedAt; }
    public Instant finishedAt() { return finishedAt; }
    public void markFinished() { this.finishedAt = Instant.now(); }
    public void resetClockForResume() { this.startedAt = Instant.now(); this.finishedAt = null; }
}
