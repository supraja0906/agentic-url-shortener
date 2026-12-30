package com.agentic.orchestration;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PipelineEngineTest {

    private final PipelineEngine engine = new PipelineEngine(10);
    private final ApprovalHandler autoApprove = (run, node) -> ApprovalHandler.Decision.APPROVED;

    private static AgentExecutor ok(String summary) {
        return (nodeId, ctx) -> StageResult.ok(summary);
    }

    @Test
    void rejectsCyclesAndUnknownDependencies() {
        assertThatThrownBy(() -> new PipelineDefinition(List.of(
                PipelineNode.builder("a", ok("a")).dependsOn("b").build(),
                PipelineNode.builder("b", ok("b")).dependsOn("a").build())))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("cycle");
        assertThatThrownBy(() -> new PipelineDefinition(List.of(
                PipelineNode.builder("a", ok("a")).dependsOn("missing").build())))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("unknown");
    }

    @Test
    void runsDagInDependencyOrderWithParallelJoin() {
        List<String> executed = new CopyOnWriteArrayList<>();
        AgentExecutor recording = (nodeId, ctx) -> {
            executed.add(nodeId);
            return StageResult.ok(nodeId + " done");
        };
        PipelineDefinition definition = new PipelineDefinition(List.of(
                PipelineNode.builder("requirements", recording).build(),
                PipelineNode.builder("architecture", recording).dependsOn("requirements").build(),
                PipelineNode.builder("testing", recording).dependsOn("architecture").build(),
                PipelineNode.builder("documentation", recording).dependsOn("architecture").build(),
                PipelineNode.builder("release", recording)
                        .dependsOn("testing", "documentation").build()));

        PipelineRun run = engine.awaitCompletion(
                engine.start("test", definition, new StageContext(), autoApprove), 10_000);

        assertThat(run.status()).isEqualTo(PipelineRun.Status.COMPLETED);
        assertThat(executed.indexOf("requirements")).isLessThan(executed.indexOf("architecture"));
        assertThat(executed.indexOf("testing")).isLessThan(executed.indexOf("release"));
        assertThat(executed.indexOf("documentation")).isLessThan(executed.indexOf("release"));
        assertThat(run.auditLog()).extracting(PipelineRun.AuditEvent::type)
                .contains("RUN_STARTED", "NODE_SUCCEEDED", "RUN_COMPLETED");
    }

    @Test
    void retriesWithBackoffThenRecovers() {
        AtomicInteger attempts = new AtomicInteger(0);
        AgentExecutor flaky = (nodeId, ctx) -> attempts.incrementAndGet() < 3
                ? StageResult.fail("transient")
                : StageResult.ok("recovered");
        PipelineDefinition definition = new PipelineDefinition(List.of(
                PipelineNode.builder("implementation", flaky).maxRetries(3).build()));

        PipelineRun run = engine.awaitCompletion(
                engine.start("test", definition, new StageContext(), autoApprove), 10_000);

        assertThat(run.status()).isEqualTo(PipelineRun.Status.COMPLETED);
        assertThat(run.retryCount()).isEqualTo(2);
        assertThat(run.recoveryMillis()).hasSize(1);
        assertThat(run.auditLog()).extracting(PipelineRun.AuditEvent::type)
                .contains("NODE_ATTEMPT_FAILED", "RETRY_SCHEDULED", "NODE_RECOVERED");
    }

    @Test
    void fallsBackWhenRetriesAreExhausted() {
        PipelineDefinition definition = new PipelineDefinition(List.of(
                PipelineNode.builder("implementation",
                                (nodeId, ctx) -> StageResult.fail("primary down"))
                        .maxRetries(1)
                        .fallback(ok("fallback done"))
                        .build()));

        PipelineRun run = engine.awaitCompletion(
                engine.start("test", definition, new StageContext(), autoApprove), 10_000);

        assertThat(run.status()).isEqualTo(PipelineRun.Status.COMPLETED);
        assertThat(run.auditLog()).extracting(PipelineRun.AuditEvent::type)
                .contains("FALLBACK_STARTED", "FALLBACK_SUCCEEDED");
    }

    @Test
    void rollsBackCompensationsInReverseOrderOnFailure() {
        List<String> compensated = new CopyOnWriteArrayList<>();
        PipelineDefinition definition = new PipelineDefinition(List.of(
                PipelineNode.builder("a", ok("a"))
                        .compensation(ctx -> { compensated.add("a"); return "undid a"; }).build(),
                PipelineNode.builder("b", ok("b")).dependsOn("a")
                        .compensation(ctx -> { compensated.add("b"); return "undid b"; }).build(),
                PipelineNode.builder("c", (nodeId, ctx) -> StageResult.fail("boom"))
                        .dependsOn("b").maxRetries(0).build()));

        PipelineRun run = engine.awaitCompletion(
                engine.start("test", definition, new StageContext(), autoApprove), 10_000);

        assertThat(run.status()).isEqualTo(PipelineRun.Status.FAILED);
        assertThat(compensated).containsExactly("b", "a");
        assertThat(run.rollbackCount()).isEqualTo(2);
        assertThat(run.nodeStates().get("a")).isEqualTo(PipelineRun.NodeState.ROLLED_BACK);
    }

    @Test
    void approvalRejectionStopsRunAndRollsBack() {
        PipelineDefinition definition = new PipelineDefinition(List.of(
                PipelineNode.builder("architecture", ok("design"))
                        .compensation(ctx -> "discarded design").build(),
                PipelineNode.builder("release", ok("ship")).dependsOn("architecture")
                        .approvalRequired("Release approval").build()));

        PipelineRun run = engine.awaitCompletion(engine.start("test", definition,
                new StageContext(), (r, node) -> ApprovalHandler.Decision.REJECTED), 10_000);

        assertThat(run.status()).isEqualTo(PipelineRun.Status.REJECTED);
        assertThat(run.rollbackCount()).isEqualTo(1);
        assertThat(run.auditLog()).extracting(PipelineRun.AuditEvent::type)
                .contains("APPROVAL_REQUESTED", "APPROVAL_REJECTED", "ROLLBACK");
    }

    @Test
    void policyGateBlocksNodeWithSecretInArtifact() {
        AgentExecutor leaky = (nodeId, ctx) -> {
            ctx.putArtifact("config", "password=hunter2");
            return StageResult.ok("wrote config");
        };
        PipelineDefinition definition = new PipelineDefinition(List.of(
                PipelineNode.builder("implementation", leaky).build(),
                PipelineNode.builder("security", ok("checked")).dependsOn("implementation")
                        .exitPolicies(Policies.noSecretsInArtifacts()).build()));

        PipelineRun run = engine.awaitCompletion(
                engine.start("test", definition, new StageContext(), autoApprove), 10_000);

        // The security node's own exit gate sees the upstream artifact and blocks.
        assertThat(run.status()).isEqualTo(PipelineRun.Status.FAILED);
        assertThat(run.auditLog()).extracting(PipelineRun.AuditEvent::type)
                .contains("EXIT_GATE_BLOCKED");
    }

    @Test
    void coverageFloorBlocksRelease() {
        StageContext context = new StageContext();
        context.put("testCoverage", 0.50);
        PipelineDefinition definition = new PipelineDefinition(List.of(
                PipelineNode.builder("release", ok("ship"))
                        .entryPolicies(Policies.coverageFloor(0.80)).build()));

        PipelineRun run = engine.awaitCompletion(
                engine.start("test", definition, context, autoApprove), 10_000);

        assertThat(run.status()).isEqualTo(PipelineRun.Status.FAILED);
        assertThat(run.auditLog()).extracting(PipelineRun.AuditEvent::type)
                .contains("ENTRY_GATE_BLOCKED");
    }

    @Test
    void safeStopHaltsAndResumeCompletes() throws Exception {
        PipelineDefinition definition = new PipelineDefinition(List.of(
                PipelineNode.builder("slow", (nodeId, ctx) -> {
                    try {
                        Thread.sleep(300);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                    return StageResult.ok("slow done");
                }).build(),
                PipelineNode.builder("after", ok("after")).dependsOn("slow").build()));

        PipelineRun run = engine.start("test", definition, new StageContext(), autoApprove);
        Thread.sleep(50);
        assertThat(engine.safeStop(run.id())).isTrue();
        engine.awaitCompletion(run, 10_000);
        assertThat(run.status()).isEqualTo(PipelineRun.Status.SAFE_STOPPED);

        assertThat(engine.resume(run.id(), autoApprove)).isTrue();
        engine.awaitCompletion(run, 10_000);
        assertThat(run.status()).isEqualTo(PipelineRun.Status.COMPLETED);
    }

    @Test
    void replanInvalidatesOnlyDownstreamNodes() {
        AtomicInteger requirementsRuns = new AtomicInteger(0);
        AtomicInteger architectureRuns = new AtomicInteger(0);
        AtomicInteger implementationRuns = new AtomicInteger(0);
        PipelineDefinition definition = new PipelineDefinition(List.of(
                PipelineNode.builder("requirements", (n, ctx) -> {
                    requirementsRuns.incrementAndGet();
                    return StageResult.ok("req");
                }).build(),
                PipelineNode.builder("architecture", (n, ctx) -> {
                    architectureRuns.incrementAndGet();
                    return StageResult.ok("arch");
                }).dependsOn("requirements").build(),
                PipelineNode.builder("implementation", (n, ctx) -> {
                    implementationRuns.incrementAndGet();
                    return StageResult.ok("impl");
                }).dependsOn("architecture").build()));

        PipelineRun run = engine.awaitCompletion(
                engine.start("test", definition, new StageContext(), autoApprove), 10_000);
        assertThat(run.status()).isEqualTo(PipelineRun.Status.COMPLETED);

        // Architecture output changed: architecture + implementation re-run,
        // requirements (upstream) does not.
        assertThat(engine.replan(run.id(), "architecture", autoApprove)).isTrue();
        engine.awaitCompletion(run, 10_000);

        assertThat(run.status()).isEqualTo(PipelineRun.Status.COMPLETED);
        assertThat(requirementsRuns.get()).isEqualTo(1);
        assertThat(architectureRuns.get()).isEqualTo(2);
        assertThat(implementationRuns.get()).isEqualTo(2);
        assertThat(run.auditLog()).extracting(PipelineRun.AuditEvent::type).contains("REPLAN");
    }

    @Test
    void metricsAggregateAcrossRuns() {
        PipelineDefinition okDef = new PipelineDefinition(List.of(
                PipelineNode.builder("only", ok("done")).build()));
        PipelineDefinition failDef = new PipelineDefinition(List.of(
                PipelineNode.builder("only", (n, ctx) -> StageResult.fail("no"))
                        .maxRetries(0).build()));

        PipelineEngine fresh = new PipelineEngine(10);
        fresh.awaitCompletion(fresh.start("ok", okDef, new StageContext(), autoApprove), 10_000);
        fresh.awaitCompletion(fresh.start("fail", failDef, new StageContext(), autoApprove), 10_000);

        MetricsService.ReliabilityMetrics metrics = new MetricsService(fresh).snapshot();
        assertThat(metrics.totalRuns()).isEqualTo(2);
        assertThat(metrics.completedRuns()).isEqualTo(1);
        assertThat(metrics.successRate()).isEqualTo(0.5);
    }
}
