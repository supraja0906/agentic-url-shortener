package com.agentic.orchestration;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * An explicit dependency graph (DAG) of pipeline stages. Validated at construction:
 * unknown dependencies and cycles are rejected immediately, because a pipeline that
 * cannot be scheduled must fail at definition time, not halfway through a run.
 */
public final class PipelineDefinition {

    private final Map<String, PipelineNode> nodes = new LinkedHashMap<>();

    public PipelineDefinition(List<PipelineNode> nodeList) {
        for (PipelineNode node : nodeList) {
            if (nodes.put(node.id(), node) != null) {
                throw new IllegalArgumentException("Duplicate node id: " + node.id());
            }
        }
        validate();
    }

    private void validate() {
        for (PipelineNode node : nodes.values()) {
            for (String dep : node.dependencies()) {
                if (!nodes.containsKey(dep)) {
                    throw new IllegalArgumentException(
                            "Node '" + node.id() + "' depends on unknown node '" + dep + "'");
                }
            }
        }
        // Cycle detection via DFS coloring.
        Map<String, Integer> state = new HashMap<>(); // 0=unvisited 1=in-stack 2=done
        for (String id : nodes.keySet()) {
            if (hasCycle(id, state)) {
                throw new IllegalArgumentException("Pipeline graph contains a cycle involving '" + id + "'");
            }
        }
    }

    private boolean hasCycle(String id, Map<String, Integer> state) {
        int s = state.getOrDefault(id, 0);
        if (s == 1) return true;
        if (s == 2) return false;
        state.put(id, 1);
        for (String dep : nodes.get(id).dependencies()) {
            if (hasCycle(dep, state)) return true;
        }
        state.put(id, 2);
        return false;
    }

    public PipelineNode node(String id) {
        PipelineNode node = nodes.get(id);
        if (node == null) throw new IllegalArgumentException("Unknown node: " + id);
        return node;
    }

    public Set<String> nodeIds() {
        return nodes.keySet();
    }

    /** All nodes that directly or transitively depend on {@code id} (for re-planning). */
    public Set<String> downstreamOf(String id) {
        Map<String, Set<String>> dependents = new HashMap<>();
        for (PipelineNode node : nodes.values()) {
            for (String dep : node.dependencies()) {
                dependents.computeIfAbsent(dep, k -> new HashSet<>()).add(node.id());
            }
        }
        Set<String> result = new HashSet<>();
        Deque<String> queue = new ArrayDeque<>();
        queue.add(id);
        while (!queue.isEmpty()) {
            String current = queue.poll();
            for (String dependent : dependents.getOrDefault(current, Set.of())) {
                if (result.add(dependent)) {
                    queue.add(dependent);
                }
            }
        }
        return result;
    }
}
