package com.agentic.orchestration;

/** Outcome of one stage execution attempt. */
public record StageResult(boolean success, String summary) {

    public static StageResult ok(String summary) {
        return new StageResult(true, summary);
    }

    public static StageResult fail(String reason) {
        return new StageResult(false, reason);
    }
}
