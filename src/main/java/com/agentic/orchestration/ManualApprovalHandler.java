package com.agentic.orchestration;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * Approval via REST: the run thread blocks (polling so safe-stop stays responsive)
 * until someone POSTs approve/reject for that run, or the approval times out — in
 * which case the run safe-stops rather than proceeding unapproved. Fail closed.
 */
@Component
public class ManualApprovalHandler implements ApprovalHandler {

    private final ConcurrentHashMap<String, CompletableFuture<Boolean>> pending = new ConcurrentHashMap<>();
    private final long timeoutSeconds;

    public ManualApprovalHandler(
            @Value("${app.orchestration.approval-timeout-seconds:3600}") long timeoutSeconds) {
        this.timeoutSeconds = timeoutSeconds;
    }

    @Override
    public Decision requestApproval(PipelineRun run, PipelineNode node) {
        CompletableFuture<Boolean> future = new CompletableFuture<>();
        pending.put(run.id(), future);
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(timeoutSeconds);
        try {
            while (System.nanoTime() < deadline) {
                if (run.safeStopRequested().get()) {
                    return Decision.SAFE_STOPPED;
                }
                try {
                    Boolean decision = future.get(100, TimeUnit.MILLISECONDS);
                    if (decision != null) {
                        return decision ? Decision.APPROVED : Decision.REJECTED;
                    }
                } catch (TimeoutException poll) {
                    // No decision yet; keep polling until deadline / safe-stop.
                }
            }
            return Decision.TIMED_OUT;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return Decision.TIMED_OUT;
        } catch (Exception e) {
            return Decision.TIMED_OUT;
        } finally {
            pending.remove(run.id());
        }
    }

    /** Called by the REST controller. Returns false if no approval is pending. */
    public boolean decide(String runId, boolean approved) {
        CompletableFuture<Boolean> future = pending.get(runId);
        return future != null && future.complete(approved);
    }
}
