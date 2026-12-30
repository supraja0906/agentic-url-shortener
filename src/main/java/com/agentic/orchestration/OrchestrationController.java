package com.agentic.orchestration;

import com.agentic.scenarios.ScenarioFactory;
import com.agentic.shortener.ApiException;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * REST surface for the orchestration layer: start scenario runs, approve/reject at
 * human checkpoints, safe-stop, resume, re-plan, and read the audit trail + metrics.
 *
 * <p>By default a run pauses at approval checkpoints ({@code WAITING_APPROVAL}) until
 * a human approves. {@code ?autoApprove=true} is a demo convenience that approves
 * automatically so a reviewer can see a full run in one call — the audit log records
 * that approvals were granted either way.
 */
@RestController
@RequestMapping("/api/orchestration")
public class OrchestrationController {

    private final PipelineEngine engine;
    private final ScenarioFactory scenarios;
    private final ManualApprovalHandler manualApprovals;
    private final MetricsService metrics;

    public OrchestrationController(PipelineEngine engine, ScenarioFactory scenarios,
                                   ManualApprovalHandler manualApprovals, MetricsService metrics) {
        this.engine = engine;
        this.scenarios = scenarios;
        this.manualApprovals = manualApprovals;
        this.metrics = metrics;
    }

    public record RunView(String runId, String scenario, String status,
                          Map<String, String> nodeStates, long latencyMillis,
                          int retries, int rollbacks, double mttrMillis) {
        static RunView from(PipelineRun run) {
            Map<String, String> states = new java.util.TreeMap<>();
            run.nodeStates().forEach((k, v) -> states.put(k, v.name()));
            return new RunView(run.id(), run.scenario(), run.status().name(), states,
                    run.latencyMillis(), run.retryCount(), run.rollbackCount(), run.mttrMillis());
        }
    }

    @PostMapping("/scenarios/{name}/run")
    public RunView runScenario(@PathVariable String name,
                               @RequestParam(defaultValue = "false") boolean autoApprove,
                               @RequestParam(required = false) String failAt) {
        ScenarioFactory.Scenario scenario = scenarios.create(name, failAt);
        ApprovalHandler handler = autoApprove
                ? (run, node) -> ApprovalHandler.Decision.APPROVED
                : manualApprovals;
        PipelineRun run = engine.start(name, scenario.definition(), scenario.context(), handler);
        if (autoApprove) {
            // Demo convenience: wait briefly so one call shows the finished run.
            engine.awaitCompletion(run, 10_000);
        }
        return RunView.from(run);
    }

    @GetMapping("/runs/{runId}")
    public RunView getRun(@PathVariable String runId) {
        return RunView.from(requireRun(runId));
    }

    @GetMapping("/runs/{runId}/audit")
    public List<PipelineRun.AuditEvent> audit(@PathVariable String runId) {
        return requireRun(runId).auditLog();
    }

    @GetMapping("/runs/{runId}/artifacts")
    public Map<String, String> artifacts(@PathVariable String runId) {
        return requireRun(runId).context().artifacts();
    }

    @GetMapping("/runs/{runId}/decisions")
    public List<StageContext.Decision> decisions(@PathVariable String runId) {
        return requireRun(runId).context().decisions();
    }

    @PostMapping("/runs/{runId}/approve")
    public ResponseEntity<RunView> approve(@PathVariable String runId) {
        requireRun(runId);
        if (!manualApprovals.decide(runId, true)) {
            throw ApiException.conflict("No approval is pending for run " + runId);
        }
        return ResponseEntity.ok(RunView.from(requireRun(runId)));
    }

    @PostMapping("/runs/{runId}/reject")
    public ResponseEntity<RunView> reject(@PathVariable String runId) {
        requireRun(runId);
        if (!manualApprovals.decide(runId, false)) {
            throw ApiException.conflict("No approval is pending for run " + runId);
        }
        return ResponseEntity.ok(RunView.from(requireRun(runId)));
    }

    @PostMapping("/runs/{runId}/safe-stop")
    public RunView safeStop(@PathVariable String runId) {
        requireRun(runId);
        engine.safeStop(runId);
        return RunView.from(requireRun(runId));
    }

    @PostMapping("/runs/{runId}/resume")
    public RunView resume(@PathVariable String runId,
                          @RequestParam(defaultValue = "false") boolean autoApprove) {
        requireRun(runId);
        ApprovalHandler handler = autoApprove
                ? (run, node) -> ApprovalHandler.Decision.APPROVED
                : manualApprovals;
        if (!engine.resume(runId, handler)) {
            throw ApiException.conflict("Run " + runId + " is not safe-stopped");
        }
        return RunView.from(requireRun(runId));
    }

    /**
     * Dynamic re-planning: mark a node (and everything downstream) invalidated and
     * re-execute, preserving upstream results and audit lineage.
     */
    @PostMapping("/runs/{runId}/replan")
    public RunView replan(@PathVariable String runId,
                          @RequestParam String changedNode,
                          @RequestParam(defaultValue = "true") boolean autoApprove) {
        PipelineRun run = requireRun(runId);
        if (!run.definition().nodeIds().contains(changedNode)) {
            throw ApiException.badRequest("UNKNOWN_NODE", "Unknown node: " + changedNode);
        }
        ApprovalHandler handler = autoApprove
                ? (r, node) -> ApprovalHandler.Decision.APPROVED
                : manualApprovals;
        if (!engine.replan(runId, changedNode, handler)) {
            throw ApiException.conflict("Run " + runId + " must be finished before re-planning");
        }
        if (autoApprove) {
            engine.awaitCompletion(run, 10_000);
        }
        return RunView.from(run);
    }

    @GetMapping("/metrics")
    public MetricsService.ReliabilityMetrics metrics() {
        return metrics.snapshot();
    }

    private PipelineRun requireRun(String runId) {
        return engine.getRun(runId)
                .orElseThrow(() -> ApiException.notFound("No run found with id " + runId));
    }
}
