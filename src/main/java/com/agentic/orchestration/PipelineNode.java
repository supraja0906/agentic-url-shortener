package com.agentic.orchestration;

import java.util.List;
import java.util.Set;

/**
 * One stage in the pipeline DAG, with its governance attached: dependencies (when it
 * may start), entry/exit policy gates, whether a human must approve before it runs,
 * how many bounded retries it gets, a fallback executor, and a compensation
 * (rollback) action if a later stage fails.
 */
public final class PipelineNode {

    /** Undo action run during rollback, in reverse completion order. */
    @FunctionalInterface
    public interface Compensation {
        String compensate(StageContext context);
    }

    private final String id;
    private final Set<String> dependencies;
    private final AgentExecutor executor;
    private final AgentExecutor fallbackExecutor;
    private final Compensation compensation;
    private final boolean approvalRequired;
    private final String approvalReason;
    private final int maxRetries;
    private final List<PolicyRule> entryPolicies;
    private final List<PolicyRule> exitPolicies;

    private PipelineNode(Builder b) {
        this.id = b.id;
        this.dependencies = Set.copyOf(b.dependencies);
        this.executor = b.executor;
        this.fallbackExecutor = b.fallbackExecutor;
        this.compensation = b.compensation;
        this.approvalRequired = b.approvalRequired;
        this.approvalReason = b.approvalReason;
        this.maxRetries = b.maxRetries;
        this.entryPolicies = List.copyOf(b.entryPolicies);
        this.exitPolicies = List.copyOf(b.exitPolicies);
    }

    public static Builder builder(String id, AgentExecutor executor) {
        return new Builder(id, executor);
    }

    public String id() { return id; }
    public Set<String> dependencies() { return dependencies; }
    public AgentExecutor executor() { return executor; }
    public AgentExecutor fallbackExecutor() { return fallbackExecutor; }
    public Compensation compensation() { return compensation; }
    public boolean approvalRequired() { return approvalRequired; }
    public String approvalReason() { return approvalReason; }
    public int maxRetries() { return maxRetries; }
    public List<PolicyRule> entryPolicies() { return entryPolicies; }
    public List<PolicyRule> exitPolicies() { return exitPolicies; }

    public static final class Builder {
        private final String id;
        private final AgentExecutor executor;
        private Set<String> dependencies = Set.of();
        private AgentExecutor fallbackExecutor;
        private Compensation compensation;
        private boolean approvalRequired;
        private String approvalReason;
        private int maxRetries = 2;
        private List<PolicyRule> entryPolicies = List.of();
        private List<PolicyRule> exitPolicies = List.of();

        private Builder(String id, AgentExecutor executor) {
            this.id = id;
            this.executor = executor;
        }

        public Builder dependsOn(String... ids) { this.dependencies = Set.of(ids); return this; }
        public Builder fallback(AgentExecutor fallback) { this.fallbackExecutor = fallback; return this; }
        public Builder compensation(Compensation c) { this.compensation = c; return this; }
        public Builder approvalRequired(String reason) {
            this.approvalRequired = true;
            this.approvalReason = reason;
            return this;
        }
        public Builder maxRetries(int retries) { this.maxRetries = retries; return this; }
        public Builder entryPolicies(PolicyRule... policies) { this.entryPolicies = List.of(policies); return this; }
        public Builder exitPolicies(PolicyRule... policies) { this.exitPolicies = List.of(policies); return this; }
        public PipelineNode build() { return new PipelineNode(this); }
    }
}
