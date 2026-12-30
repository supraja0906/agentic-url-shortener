package com.agentic.orchestration;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Cross-stage context store: requirements, artifacts, metrics, and decisions produced
 * by upstream stages are carried here so downstream stages (including parallel ones)
 * work from the same facts instead of re-deriving them. Every decision records its
 * parent decision, giving an unbroken lineage from requirement to release.
 */
public class StageContext {

    /** A recorded decision with lineage to the decision it builds on. */
    public record Decision(String id, String nodeId, String summary,
                           String parentDecisionId, Instant timestamp) {
    }

    private final Map<String, Object> attributes = new ConcurrentHashMap<>();
    private final Map<String, String> artifacts = new ConcurrentHashMap<>();
    private final List<Decision> decisions = new CopyOnWriteArrayList<>();

    public void put(String key, Object value) {
        attributes.put(key, value);
    }

    @SuppressWarnings("unchecked")
    public <T> T get(String key, T defaultValue) {
        Object value = attributes.get(key);
        return value == null ? defaultValue : (T) value;
    }

    public void putArtifact(String name, String content) {
        artifacts.put(name, content);
    }

    public Map<String, String> artifacts() {
        return Map.copyOf(artifacts);
    }

    /** Records a decision; parent defaults to the most recent decision (the lineage head). */
    public Decision recordDecision(String nodeId, String summary) {
        String parent = decisions.isEmpty() ? null : decisions.get(decisions.size() - 1).id();
        Decision decision = new Decision(UUID.randomUUID().toString().substring(0, 8),
                nodeId, summary, parent, Instant.now());
        decisions.add(decision);
        return decision;
    }

    public List<Decision> decisions() {
        return List.copyOf(decisions);
    }
}
