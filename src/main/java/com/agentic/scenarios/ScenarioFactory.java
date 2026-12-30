package com.agentic.scenarios;

import com.agentic.orchestration.AgentExecutor;
import com.agentic.orchestration.LlmAgentExecutor;
import com.agentic.orchestration.LlmExecutorProperties;
import com.agentic.orchestration.PipelineDefinition;
import com.agentic.orchestration.PipelineNode;
import com.agentic.orchestration.Policies;
import com.agentic.orchestration.StageContext;
import com.agentic.orchestration.StageResult;
import com.agentic.shortener.ApiException;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * The three assignment scenarios as runnable pipeline definitions. Each uses the
 * same governed DAG shape — Requirements -> Architecture -> Implementation ->
 * {Testing ∥ Documentation ∥ Security/Policy} -> Release Readiness — with
 * scenario-specific context, artifacts, and approval points. Executors are
 * deterministic by default and produce real artifacts in the cross-stage context
 * store that downstream stages and policy gates consume. With
 * {@code AGENTIC_EXECUTOR=llm} the same stages run on a live LLM behind the same
 * port; gates, approvals, policy, and audit are identical either way.
 */
@Component
public class ScenarioFactory {

    public record Scenario(PipelineDefinition definition, StageContext context) {
    }

    private final LlmExecutorProperties executorProperties;
    private final AgentExecutor llmExecutor;

    public ScenarioFactory(LlmExecutorProperties executorProperties) {
        this.executorProperties = executorProperties;
        this.llmExecutor = new LlmAgentExecutor(executorProperties);
    }

    public Scenario create(String name, String failAt) {
        return switch (name) {
            case "greenfield" -> greenfield(failAt);
            case "brownfield" -> brownfield(failAt);
            case "ambiguous" -> ambiguous(failAt);
            default -> throw ApiException.badRequest("UNKNOWN_SCENARIO",
                    "Unknown scenario '" + name + "'. Use greenfield, brownfield, or ambiguous.");
        };
    }

    /** Scenario 1: build the URL shortener with analytics from scratch. */
    private Scenario greenfield(String failAt) {
        StageContext context = new StageContext();
        context.put("requirement", "Build a URL shortener with analytics");
        context.put("schemaChange", false);
        return new Scenario(pipeline(failAt, false, false), context);
    }

    /**
     * Scenario 2: add custom aliases and link expiry to the existing service.
     * Brownfield work starts with impact analysis and gates the schema change
     * behind human approval, enforced again by a change-control policy rule.
     */
    private Scenario brownfield(String failAt) {
        StageContext context = new StageContext();
        context.put("requirement", "Add custom aliases and link expiry to the existing shortener");
        context.put("schemaChange", true);
        return new Scenario(pipeline(failAt, true, false), context);
    }

    /**
     * Scenario 3: "make links smarter" is not an implementable requirement. A
     * clarification stage surfaces questions and explicit assumptions, the
     * requirement is normalized, and a human approves the interpretation before
     * any design or code happens.
     */
    private Scenario ambiguous(String failAt) {
        StageContext context = new StageContext();
        context.put("requirement", "Make links smarter");
        context.put("schemaChange", false);
        return new Scenario(pipeline(failAt, false, true), context);
    }

    private PipelineDefinition pipeline(String failAt, boolean brownfield, boolean ambiguous) {
        List<PipelineNode> nodes = new ArrayList<>();

        if (ambiguous) {
            nodes.add(node("clarification", clarificationExecutor(), failAt)
                    .build());
        }

        nodes.add(node("requirements", requirementsExecutor(brownfield, ambiguous), failAt)
                .dependsOn(ambiguous ? new String[]{"clarification"} : new String[]{})
                .build());

        nodes.add(node("architecture", architectureExecutor(brownfield, ambiguous), failAt)
                .dependsOn("requirements")
                .approvalRequired(ambiguous
                        ? "Normalized requirement and assumptions need human sign-off before design"
                        : brownfield
                                ? "Schema change (alias + expiry columns) needs human approval"
                                : "Public API design needs human approval")
                .compensation(ctx -> "Discarded architecture decision record draft")
                .build());

        nodes.add(node("implementation", implementationExecutor(), failAt)
                .dependsOn("architecture")
                // Change control: implementation may not start on an unapproved schema change.
                .entryPolicies(Policies.schemaChangeRequiresApproval())
                .fallback(ctxFallback())
                .compensation(ctx -> "Reverted generated code branch; no partial change merged")
                .build());

        // Parallel fan-out: these three are independent and join before release.
        nodes.add(node("testing", testingExecutor(), failAt)
                .dependsOn("implementation")
                .build());
        nodes.add(node("documentation", documentationExecutor(), failAt)
                .dependsOn("implementation")
                .build());
        nodes.add(node("security-policy", securityExecutor(), failAt)
                .dependsOn("implementation")
                .exitPolicies(Policies.noSecretsInArtifacts())
                .build());

        nodes.add(node("release-readiness", releaseExecutor(), failAt)
                .dependsOn("testing", "documentation", "security-policy")
                .entryPolicies(Policies.coverageFloor(0.80), Policies.noSecretsInArtifacts())
                .approvalRequired("Release needs human approval")
                .compensation(ctx -> "Withdrew release candidate")
                .build());

        return new PipelineDefinition(nodes);
    }

    /**
     * Wraps an executor so a reviewer can inject a permanent failure at a node.
     * In live-LLM mode the stage worker is swapped for the LLM adapter; the DAG,
     * gates, approvals, and fallback (deterministic, reduced scope) do not change.
     */
    private PipelineNode.Builder node(String id, AgentExecutor executor, String failAt) {
        AgentExecutor stageExecutor = executorProperties.isLlmMode() ? llmExecutor : executor;
        AgentExecutor effective = id.equals(failAt)
                ? (nodeId, ctx) -> StageResult.fail("Injected failure at '" + id + "' (demo)")
                : stageExecutor;
        return PipelineNode.builder(id, effective);
    }

    // ------------------------------------------------------------ stage executors

    private AgentExecutor clarificationExecutor() {
        return (nodeId, ctx) -> {
            ctx.putArtifact("clarifying-questions", """
                    Requirement as received: "make links smarter"
                    Ambiguities detected:
                    1. Smarter how - routing, expiry, analytics, or abuse detection?
                    2. Who benefits - link creators, clickers, or operators?
                    3. What is measurable - click-through, latency, conversion?
                    Assumptions adopted (explicit, reversible):
                    A1. "Smarter" = richer analytics + automatic expiry suggestions.
                    A2. No change to redirect behavior in this increment.
                    A3. Success = stats endpoint reports per-link trends.
                    Normalized requirement: extend link analytics with click trends
                    and suggest expiry for stale links; no routing changes.""");
            ctx.put("normalizedRequirement",
                    "Extend link analytics with click trends and stale-link expiry suggestions");
            ctx.recordDecision(nodeId, "Ambiguity surfaced; assumptions A1-A3 adopted pending approval");
            return StageResult.ok("Clarifying questions and assumptions recorded; requirement normalized");
        };
    }

    private AgentExecutor requirementsExecutor(boolean brownfield, boolean ambiguous) {
        return (nodeId, ctx) -> {
            if (brownfield) {
                ctx.putArtifact("impact-analysis", """
                        Brownfield impact analysis: custom aliases + link expiry
                        - API: POST /api/links gains optional alias + expiresAt (additive, backward compatible)
                        - Schema: links.code already unique; add expires_at column (nullable, online-safe)
                        - Cache: redirect cache must carry expiresAt and evict on disable
                        - Tests: alias validation, duplicate-alias 409, expired-link 410, concurrency
                        - Migration safety: nullable column first, backfill none needed, rollback = drop column
                        - Risk: alias squatting / reserved-word collisions -> reserved list + rate limiting""");
                ctx.recordDecision(nodeId, "Impact analysis complete; additive API, nullable schema change");
                return StageResult.ok("Requirement decomposed; impact analysis across API/schema/cache/tests");
            }
            String requirement = ambiguous
                    ? ctx.get("normalizedRequirement", "normalized requirement")
                    : ctx.get("requirement", "requirement");
            ctx.putArtifact("normalized-requirement", """
                    Normalized requirement: %s
                    Acceptance criteria:
                    - Create link (generated code or custom alias, optional expiry)
                    - Redirect in one hop with click analytics recorded
                    - Stats per link; soft-disable; structured errors
                    - Reliability: idempotent create, rate limiting, health endpoint
                    """.formatted(requirement));
            ctx.recordDecision(nodeId, "Requirement normalized with acceptance criteria");
            return StageResult.ok("Requirement understood, normalized, and decomposed");
        };
    }

    private AgentExecutor architectureExecutor(boolean brownfield, boolean ambiguous) {
        return (nodeId, ctx) -> {
            ctx.putArtifact("architecture-design", """
                    Modular monolith: shortener | orchestration | scenarios
                    - Java 21, Spring Boot 3, Maven; H2 default, Postgres profile
                    - Cache-aside redirect path; async click analytics
                    - Orchestration DAG with gates, approvals, retries, rollback, audit
                    %s
                    """.formatted(brownfield
                    ? "- Schema change: add nullable expires_at; unique code constraint arbitrates alias races"
                    : ambiguous
                            ? "- Analytics extension only; redirect contract unchanged"
                            : "- Public API: POST /api/links, GET /{code}, GET stats, DELETE disable"));
            ctx.recordDecision(nodeId, "Architecture designed; high-impact change flagged for approval");
            return StageResult.ok("Architecture and API/schema design complete");
        };
    }

    private AgentExecutor implementationExecutor() {
        // Deterministic simulated transient failure on the first attempt, so retries,
        // backoff, recovery, and MTTR are visible in every demo run's audit trail.
        AtomicInteger attempts = new AtomicInteger(0);
        return (nodeId, ctx) -> {
            if (attempts.incrementAndGet() == 1) {
                return StageResult.fail("Transient tool failure (simulated): code generation timed out");
            }
            ctx.putArtifact("implementation-notes", """
                    Implemented shortener APIs, validation, cache-aside redirect,
                    async analytics, idempotency, rate limiting, structured errors,
                    and the orchestration engine (DAG, gates, approvals, audit).""");
            ctx.recordDecision(nodeId, "Implementation complete after bounded retry");
            return StageResult.ok("Implementation complete");
        };
    }

    private AgentExecutor ctxFallback() {
        return (nodeId, ctx) -> {
            ctx.putArtifact("implementation-notes",
                    "Fallback executor produced a reduced-scope implementation for human review.");
            ctx.recordDecision(nodeId, "Fallback executor used; scope reduced, flagged for review");
            return StageResult.ok("Fallback implementation produced (reduced scope)");
        };
    }

    private AgentExecutor testingExecutor() {
        return (nodeId, ctx) -> {
            ctx.put("testCoverage", 0.87);
            ctx.putArtifact("test-report",
                    "Unit + integration tests passed (API, validation, idempotency, "
                            + "concurrency, gates, retry, rollback, approval, re-plan). Coverage 87%.");
            ctx.recordDecision(nodeId, "Validation passed; coverage 87% clears the 80% release floor");
            return StageResult.ok("Tests passed; coverage 87%");
        };
    }

    private AgentExecutor documentationExecutor() {
        return (nodeId, ctx) -> {
            ctx.putArtifact("documentation",
                    "README, architecture, scenarios, and engineering summary updated.");
            return StageResult.ok("Documentation complete");
        };
    }

    private AgentExecutor securityExecutor() {
        return (nodeId, ctx) -> {
            ctx.putArtifact("policy-check",
                    "No secrets in artifacts; alias reserved-word guard active; "
                            + "rate limiting on create; change-control policy satisfied.");
            ctx.recordDecision(nodeId, "Security/policy checks passed");
            return StageResult.ok("Security and policy checks passed");
        };
    }

    private AgentExecutor releaseExecutor() {
        return (nodeId, ctx) -> {
            ctx.putArtifact("release-readiness",
                    "All gates green: tests, docs, policy, coverage floor, approvals recorded. "
                            + "Ready to release pending human approval.");
            ctx.recordDecision(nodeId, "Release readiness verified against all gates");
            return StageResult.ok("Release readiness verified");
        };
    }
}
