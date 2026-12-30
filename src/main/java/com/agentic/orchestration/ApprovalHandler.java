package com.agentic.orchestration;

/**
 * Human approval checkpoint. The engine pauses the run at high-impact nodes
 * (schema change, public API change, release) and asks this handler. Agents get
 * controlled autonomy: they may do the work, but a human owns these decisions.
 */
public interface ApprovalHandler {

    enum Decision { APPROVED, REJECTED, SAFE_STOPPED, TIMED_OUT }

    Decision requestApproval(PipelineRun run, PipelineNode node);
}
