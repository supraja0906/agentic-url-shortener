package com.agentic.orchestration;

import java.util.Optional;

/**
 * A policy guardrail evaluated at a node's entry or exit gate. Returning a violation
 * blocks the gate: the node does not run (entry) or does not pass (exit), regardless
 * of what the agent produced. Policies are how security, compliance, and change
 * control stay enforced even when agents act autonomously.
 */
public interface PolicyRule {

    String name();

    /** Empty if the context complies; otherwise a human-readable violation. */
    Optional<String> check(StageContext context);
}
