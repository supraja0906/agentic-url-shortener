package com.agentic.orchestration;

/**
 * Port for "an agent does this stage's work". The default implementations are
 * deterministic executors so the whole system runs and tests offline with no AI API
 * key. A live LLM plugs in behind this same interface (see {@link LlmAgentExecutor})
 * without the engine, gates, or audit changing at all — the governance is the product,
 * the model is a replaceable worker.
 */
public interface AgentExecutor {

    StageResult execute(String nodeId, StageContext context);
}
