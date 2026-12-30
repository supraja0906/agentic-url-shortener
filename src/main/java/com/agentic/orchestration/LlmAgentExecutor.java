package com.agentic.orchestration;

/**
 * Adapter stub showing where a live LLM would plug in. It is intentionally not wired
 * by default: the exercise must run with no external AI API key, and deterministic
 * executors make the orchestration behavior testable and reproducible.
 *
 * <p>A production implementation would: build a prompt from the {@link StageContext}
 * (requirement, upstream artifacts, policy constraints), call the model with tool
 * access scoped to this stage, validate the structured output against the stage's
 * exit gate, and return it as a {@link StageResult}. The engine's retries, fallback,
 * approvals, and audit would govern it exactly as they govern the deterministic
 * executors — that is the point of the port.
 */
public class LlmAgentExecutor implements AgentExecutor {

    @Override
    public StageResult execute(String nodeId, StageContext context) {
        return StageResult.fail("LLM executor not configured (no API key); "
                + "deterministic executor is the supported default");
    }
}
