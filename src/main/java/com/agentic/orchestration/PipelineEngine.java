package com.agentic.orchestration;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/**
 * The governed agentic SDLC workflow engine.
 *
 * <p>Why a DAG with gates instead of a linear agent chain: stages have real
 * dependencies (implementation needs approved design), some stages are independent
 * and should run in parallel (testing ∥ documentation ∥ policy check) with a
 * synchronization join, and high-impact steps need human approval before they run —
 * none of which a linear chain can express.
 *
 * <p>Failure handling, in order: bounded retries with exponential backoff, then a
 * fallback executor, then rollback (compensations in reverse completion order), and
 * safe-stop at any point, which halts the run in a consistent, resumable state.
 * Every transition is appended to the audit log with the run id.
 */
@Component
public class PipelineEngine {

    private final Map<String, PipelineRun> runs = new ConcurrentHashMap<>();
    private final ExecutorService runExecutor = Executors.newCachedThreadPool();
    private final ExecutorService nodeExecutor = Executors.newCachedThreadPool();
    private final long backoffBaseMs;

    public PipelineEngine(@Value("${app.orchestration.retry-backoff-base-ms:100}") long backoffBaseMs) {
        this.backoffBaseMs = backoffBaseMs;
    }

    /** Starts a run asynchronously; poll {@link #getRun(String)} for state. */
    public PipelineRun start(String scenario, PipelineDefinition definition,
                             StageContext context, ApprovalHandler approvalHandler) {
        PipelineRun run = new PipelineRun(UUID.randomUUID().toString().substring(0, 8),
                scenario, definition, context);
        runs.put(run.id(), run);
        run.audit("-", "RUN_STARTED", "Scenario '" + scenario + "' started");
        runExecutor.submit(() -> execute(run, approvalHandler));
        return run;
    }

    public Optional<PipelineRun> getRun(String runId) {
        return Optional.ofNullable(runs.get(runId));
    }

    public List<PipelineRun> allRuns() {
        return List.copyOf(runs.values());
    }

    /** Requests safe-stop: the run halts before the next node, state preserved. */
    public boolean safeStop(String runId) {
        PipelineRun run = runs.get(runId);
        if (run == null || run.isTerminal()) return false;
        run.safeStopRequested().set(true);
        run.audit("-", "SAFE_STOP_REQUESTED", "Safe-stop requested by operator");
        return true;
    }

    /** Resumes a safe-stopped run from its preserved state. */
    public boolean resume(String runId, ApprovalHandler approvalHandler) {
        PipelineRun run = runs.get(runId);
        if (run == null || run.status() != PipelineRun.Status.SAFE_STOPPED) return false;
        run.safeStopRequested().set(false);
        run.resetClockForResume();
        run.setStatus(PipelineRun.Status.RUNNING);
        run.audit("-", "RUN_RESUMED", "Run resumed after safe-stop");
        runExecutor.submit(() -> execute(run, approvalHandler));
        return true;
    }

    /**
     * Dynamic re-planning: an upstream output changed, so that node and everything
     * downstream of it are invalidated and re-executed, while upstream results,
     * governance, and audit lineage are preserved.
     */
    public boolean replan(String runId, String changedNodeId, ApprovalHandler approvalHandler) {
        PipelineRun run = runs.get(runId);
        if (run == null || !run.isTerminal()) return false;
        var invalidated = new ArrayList<String>();
        invalidated.add(changedNodeId);
        invalidated.addAll(run.definition().downstreamOf(changedNodeId));
        for (String nodeId : invalidated) {
            run.nodeStates().put(nodeId, PipelineRun.NodeState.PENDING);
            run.completionOrder().remove(nodeId);
        }
        run.context().recordDecision(changedNodeId,
                "Re-plan triggered: upstream change at '" + changedNodeId + "'");
        run.audit(changedNodeId, "REPLAN",
                "Invalidated and re-planned nodes: " + invalidated);
        run.safeStopRequested().set(false);
        run.resetClockForResume();
        run.setStatus(PipelineRun.Status.RUNNING);
        runExecutor.submit(() -> execute(run, approvalHandler));
        return true;
    }

    /** Test/demo helper: waits until the run reaches a terminal state. */
    public PipelineRun awaitCompletion(PipelineRun run, long timeoutMillis) {
        long deadline = System.currentTimeMillis() + timeoutMillis;
        while (!run.isTerminal() && System.currentTimeMillis() < deadline) {
            try {
                Thread.sleep(25);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
        }
        return run;
    }

    // ------------------------------------------------------------------ execution

    private void execute(PipelineRun run, ApprovalHandler approvalHandler) {
        try {
            while (true) {
                if (run.safeStopRequested().get()) {
                    run.setStatus(PipelineRun.Status.SAFE_STOPPED);
                    run.audit("-", "RUN_SAFE_STOPPED", "Run halted in a consistent, resumable state");
                    run.markFinished();
                    return;
                }

                List<PipelineNode> ready = readyNodes(run);
                if (ready.isEmpty()) {
                    boolean allSucceeded = run.nodeStates().values().stream()
                            .allMatch(s -> s == PipelineRun.NodeState.SUCCEEDED);
                    if (allSucceeded) {
                        run.setStatus(PipelineRun.Status.COMPLETED);
                        run.audit("-", "RUN_COMPLETED",
                                "All stages passed their gates; latency " + run.latencyMillis() + " ms");
                    } else {
                        // No runnable node and not all succeeded: a dependency failed.
                        run.setStatus(PipelineRun.Status.FAILED);
                        run.audit("-", "RUN_FAILED", "Run failed; see node audit entries");
                    }
                    run.markFinished();
                    return;
                }

                // Independent ready nodes run in parallel; the join is implicit:
                // downstream nodes only become ready when all dependencies succeeded.
                List<Future<NodeOutcome>> futures = new ArrayList<>();
                for (PipelineNode node : ready) {
                    futures.add(nodeExecutor.submit(() -> executeNode(run, node, approvalHandler)));
                }
                boolean anyFailed = false;
                boolean rejected = false;
                boolean safeStopped = false;
                for (Future<NodeOutcome> future : futures) {
                    NodeOutcome outcome = future.get();
                    anyFailed |= outcome == NodeOutcome.FAILED;
                    rejected |= outcome == NodeOutcome.REJECTED;
                    safeStopped |= outcome == NodeOutcome.SAFE_STOPPED;
                }
                if (safeStopped) {
                    run.setStatus(PipelineRun.Status.SAFE_STOPPED);
                    run.audit("-", "RUN_SAFE_STOPPED", "Run halted at an approval checkpoint");
                    run.markFinished();
                    return;
                }
                if (anyFailed || rejected) {
                    rollback(run);
                    run.setStatus(rejected ? PipelineRun.Status.REJECTED : PipelineRun.Status.FAILED);
                    run.audit("-", rejected ? "RUN_REJECTED" : "RUN_FAILED",
                            "Run ended; compensations executed for completed stages");
                    run.markFinished();
                    return;
                }
            }
        } catch (Exception e) {
            run.setStatus(PipelineRun.Status.FAILED);
            run.audit("-", "RUN_FAILED", "Engine error: " + e.getMessage());
            run.markFinished();
        }
    }

    private List<PipelineNode> readyNodes(PipelineRun run) {
        List<PipelineNode> ready = new ArrayList<>();
        for (String nodeId : run.definition().nodeIds()) {
            if (run.nodeStates().get(nodeId) != PipelineRun.NodeState.PENDING) continue;
            PipelineNode node = run.definition().node(nodeId);
            boolean depsSucceeded = node.dependencies().stream()
                    .allMatch(dep -> run.nodeStates().get(dep) == PipelineRun.NodeState.SUCCEEDED);
            if (depsSucceeded) ready.add(node);
        }
        return ready;
    }

    private enum NodeOutcome { SUCCEEDED, FAILED, REJECTED, SAFE_STOPPED }

    private NodeOutcome executeNode(PipelineRun run, PipelineNode node, ApprovalHandler approvalHandler) {
        // Entry gate: policy guardrails before any agent work happens.
        for (PolicyRule policy : node.entryPolicies()) {
            Optional<String> violation = policy.check(run.context());
            if (violation.isPresent()) {
                run.nodeStates().put(node.id(), PipelineRun.NodeState.FAILED);
                run.audit(node.id(), "ENTRY_GATE_BLOCKED",
                        "Policy '" + policy.name() + "': " + violation.get());
                return NodeOutcome.FAILED;
            }
        }
        run.audit(node.id(), "ENTRY_GATE_PASSED", "Entry gate passed");

        // Human approval checkpoint for high-impact actions.
        if (node.approvalRequired()) {
            run.nodeStates().put(node.id(), PipelineRun.NodeState.WAITING_APPROVAL);
            run.setStatus(PipelineRun.Status.WAITING_APPROVAL);
            run.audit(node.id(), "APPROVAL_REQUESTED",
                    "Human approval required: " + node.approvalReason());
            ApprovalHandler.Decision decision = approvalHandler.requestApproval(run, node);
            run.setStatus(PipelineRun.Status.RUNNING);
            switch (decision) {
                case REJECTED -> {
                    run.nodeStates().put(node.id(), PipelineRun.NodeState.FAILED);
                    run.audit(node.id(), "APPROVAL_REJECTED", "Human rejected this stage");
                    return NodeOutcome.REJECTED;
                }
                case SAFE_STOPPED, TIMED_OUT -> {
                    run.nodeStates().put(node.id(), PipelineRun.NodeState.PENDING);
                    run.audit(node.id(), "APPROVAL_" + decision.name(),
                            "Run safe-stopped at approval checkpoint (fail closed)");
                    return NodeOutcome.SAFE_STOPPED;
                }
                case APPROVED -> {
                    run.audit(node.id(), "APPROVAL_GRANTED",
                            "Human approved: " + node.approvalReason());
                    run.context().recordDecision(node.id(), "Approved: " + node.approvalReason());
                    // Recorded so change-control policy rules can verify it later.
                    run.context().put("schemaChangeApproved", true);
                }
            }
        }

        run.nodeStates().put(node.id(), PipelineRun.NodeState.RUNNING);
        run.audit(node.id(), "NODE_STARTED", "Stage execution started");

        Instant firstFailureAt = null;
        StageResult result = null;
        int attempts = node.maxRetries() + 1;
        for (int attempt = 1; attempt <= attempts; attempt++) {
            if (run.safeStopRequested().get()) {
                run.nodeStates().put(node.id(), PipelineRun.NodeState.PENDING);
                return NodeOutcome.SAFE_STOPPED;
            }
            result = safeExecute(node.executor(), node.id(), run.context());
            if (result.success()) break;
            if (firstFailureAt == null) firstFailureAt = Instant.now();
            run.audit(node.id(), "NODE_ATTEMPT_FAILED",
                    "Attempt " + attempt + "/" + attempts + " failed: " + result.summary());
            if (attempt < attempts) {
                run.incrementRetries();
                long backoff = backoffBaseMs * (1L << (attempt - 1));
                run.audit(node.id(), "RETRY_SCHEDULED",
                        "Bounded retry " + attempt + " after " + backoff + " ms backoff");
                sleep(backoff);
            }
        }

        // Fallback executor after retries are exhausted.
        if (result != null && !result.success() && node.fallbackExecutor() != null) {
            run.audit(node.id(), "FALLBACK_STARTED", "Primary executor exhausted; trying fallback");
            result = safeExecute(node.fallbackExecutor(), node.id(), run.context());
            run.audit(node.id(), result.success() ? "FALLBACK_SUCCEEDED" : "FALLBACK_FAILED",
                    result.summary());
        }

        if (result == null || !result.success()) {
            run.nodeStates().put(node.id(), PipelineRun.NodeState.FAILED);
            run.audit(node.id(), "NODE_FAILED",
                    result == null ? "No result" : result.summary());
            return NodeOutcome.FAILED;
        }

        // Exit gate: the agent's output must satisfy policy before downstream runs.
        for (PolicyRule policy : node.exitPolicies()) {
            Optional<String> violation = policy.check(run.context());
            if (violation.isPresent()) {
                run.nodeStates().put(node.id(), PipelineRun.NodeState.FAILED);
                run.audit(node.id(), "EXIT_GATE_BLOCKED",
                        "Policy '" + policy.name() + "': " + violation.get());
                return NodeOutcome.FAILED;
            }
        }

        if (firstFailureAt != null) {
            long recovery = java.time.Duration.between(firstFailureAt, Instant.now()).toMillis();
            run.recoveryMillis().add(recovery);
            run.audit(node.id(), "NODE_RECOVERED", "Recovered after failure in " + recovery + " ms");
        }
        run.nodeStates().put(node.id(), PipelineRun.NodeState.SUCCEEDED);
        run.completionOrder().add(node.id());
        run.audit(node.id(), "NODE_SUCCEEDED", result.summary());
        return NodeOutcome.SUCCEEDED;
    }

    private StageResult safeExecute(AgentExecutor executor, String nodeId, StageContext context) {
        try {
            StageResult result = executor.execute(nodeId, context);
            return result != null ? result : StageResult.fail("Executor returned no result");
        } catch (Exception e) {
            return StageResult.fail("Executor threw: " + e.getMessage());
        }
    }

    /** Compensations run in reverse completion order, like a saga rollback. */
    private void rollback(PipelineRun run) {
        List<String> completed = new ArrayList<>(run.completionOrder());
        java.util.Collections.reverse(completed);
        for (String nodeId : completed) {
            PipelineNode node = run.definition().node(nodeId);
            if (node.compensation() == null) continue;
            try {
                String detail = node.compensation().compensate(run.context());
                run.incrementRollbacks();
                run.nodeStates().put(nodeId, PipelineRun.NodeState.ROLLED_BACK);
                run.audit(nodeId, "ROLLBACK", detail);
            } catch (Exception e) {
                run.audit(nodeId, "ROLLBACK_FAILED", e.getMessage());
            }
        }
    }

    private void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
