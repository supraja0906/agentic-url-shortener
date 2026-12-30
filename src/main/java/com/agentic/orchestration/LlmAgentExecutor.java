package com.agentic.orchestration;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.util.Map;

/**
 * Live LLM adapter behind the {@link AgentExecutor} port.
 *
 * <p>It calls any OpenAI-compatible chat-completions endpoint
 * ({@code POST {baseUrl}/chat/completions}) using only the JDK {@link HttpClient} —
 * no extra dependency, and the provider is configuration, not code. The prompt is
 * built from the {@link StageContext} (requirement, upstream artifacts, decisions),
 * the model must answer with structured JSON, and the parsed result is written back
 * as the same artifacts/decisions the deterministic executors produce. Gates,
 * approvals, policy checks, retries, fallback, rollback, and audit are unchanged:
 * the engine governs this executor exactly as it governs the deterministic ones.
 *
 * <p>Every failure mode — HTTP error, timeout, malformed JSON, missing fields — is
 * returned as a failed {@link StageResult}, never thrown, so the engine's bounded
 * retry / fallback / rollback machinery decides what happens next. The API key is
 * sent only in the Authorization header and never logged or stored in artifacts.
 */
public class LlmAgentExecutor implements AgentExecutor {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final int MAX_CONTEXT_CHARS = 6_000;
    private static final int MAX_ERROR_CHARS = 200;

    /** Canonical artifact name each stage must produce, whichever executor runs it. */
    private static final Map<String, String> ARTIFACT_BY_NODE = Map.of(
            "clarification", "clarifying-questions",
            "requirements", "normalized-requirement",
            "architecture", "architecture-design",
            "implementation", "implementation-notes",
            "testing", "test-report",
            "documentation", "documentation",
            "security-policy", "policy-check",
            "release-readiness", "release-readiness");

    private static final Map<String, String> TASK_BY_NODE = Map.of(
            "clarification", "Surface ambiguities in the requirement, state explicit "
                    + "assumptions, and propose a normalized requirement.",
            "requirements", "Normalize the requirement, write acceptance criteria, and "
                    + "decompose it into work units. For a change to an existing system, "
                    + "include impact analysis across API, schema, cache, and tests.",
            "architecture", "Design the solution: components, API/schema decisions, "
                    + "and risks. Flag any high-impact change explicitly.",
            "implementation", "Describe the implementation you would produce: modules, "
                    + "key classes, and how each acceptance criterion is met.",
            "testing", "Describe the test plan and results. Report testCoverage as a "
                    + "number between 0 and 1.",
            "documentation", "Summarize the documentation updates for this change.",
            "security-policy", "Check for secrets, unsafe inputs, and change-control "
                    + "violations. State pass/fail per check.",
            "release-readiness", "Verify release readiness against tests, docs, policy, "
                    + "and approvals. State any blocker plainly.");

    /** Minimal HTTP seam so the adapter is unit-testable without a network. */
    @FunctionalInterface
    interface Transport {
        Response send(HttpRequest request) throws IOException, InterruptedException;

        record Response(int statusCode, String body) {
        }
    }

    private final LlmExecutorProperties properties;
    private final Transport transport;

    public LlmAgentExecutor(LlmExecutorProperties properties) {
        this(properties, httpTransport(properties));
    }

    LlmAgentExecutor(LlmExecutorProperties properties, Transport transport) {
        this.properties = properties;
        this.transport = transport;
    }

    private static Transport httpTransport(LlmExecutorProperties properties) {
        HttpClient client = HttpClient.newBuilder()
                .connectTimeout(properties.timeout())
                .build();
        return request -> {
            HttpResponse<String> response =
                    client.send(request, HttpResponse.BodyHandlers.ofString());
            return new Transport.Response(response.statusCode(), response.body());
        };
    }

    @Override
    public StageResult execute(String nodeId, StageContext context) {
        if (!properties.hasApiKey() && !properties.isLocalEndpoint()) {
            return StageResult.fail("LLM executor selected but LLM_API_KEY is not set; "
                    + "set it or unset AGENTIC_EXECUTOR for the deterministic default");
        }
        try {
            HttpRequest request = buildRequest(nodeId, context);
            Transport.Response response = transport.send(request);
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                return StageResult.fail("LLM endpoint returned HTTP " + response.statusCode()
                        + ": " + truncate(response.body(), MAX_ERROR_CHARS));
            }
            return parseAndApply(nodeId, context, response.body());
        } catch (HttpTimeoutException e) {
            return StageResult.fail("LLM request timed out after "
                    + properties.timeout().toSeconds() + "s");
        } catch (IOException e) {
            return StageResult.fail("LLM request failed: " + e.getMessage());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return StageResult.fail("LLM request interrupted");
        } catch (RuntimeException e) {
            return StageResult.fail("LLM executor error: " + e.getMessage());
        }
    }

    private HttpRequest buildRequest(String nodeId, StageContext context) throws IOException {
        ObjectNode payload = MAPPER.createObjectNode();
        payload.put("model", properties.model());
        payload.put("temperature", 0.2);
        ArrayNode messages = payload.putArray("messages");
        messages.addObject()
                .put("role", "system")
                .put("content", "You are one stage agent in a governed software-delivery "
                        + "pipeline. Do only your stage's task. Reply with a single JSON "
                        + "object and nothing else, with fields: \"summary\" (one sentence), "
                        + "\"artifact\" (the stage deliverable as text), \"decision\" (the key "
                        + "decision you made, one sentence). The testing stage must also "
                        + "include \"testCoverage\" as a number between 0 and 1. The "
                        + "clarification stage must also include \"normalizedRequirement\".");
        messages.addObject()
                .put("role", "user")
                .put("content", buildPrompt(nodeId, context));

        HttpRequest.Builder builder = HttpRequest.newBuilder()
                .uri(URI.create(properties.baseUrl() + "/chat/completions"))
                .timeout(properties.timeout())
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(MAPPER.writeValueAsString(payload)));
        if (properties.hasApiKey()) {
            builder.header("Authorization", "Bearer " + properties.apiKey());
        }
        return builder.build();
    }

    private String buildPrompt(String nodeId, StageContext context) {
        StringBuilder prompt = new StringBuilder();
        prompt.append("Stage: ").append(nodeId).append('\n');
        prompt.append("Task: ").append(TASK_BY_NODE.getOrDefault(nodeId,
                "Complete this pipeline stage and produce its deliverable.")).append('\n');
        prompt.append("Requirement: ")
                .append(context.get("requirement", "(not recorded)")).append('\n');
        String normalized = context.get("normalizedRequirement", null);
        if (normalized != null) {
            prompt.append("Normalized requirement: ").append(normalized).append('\n');
        }
        if (Boolean.TRUE.equals(context.get("schemaChange", false))) {
            prompt.append("Note: this change involves a database schema change, "
                    + "which requires human approval under change control.\n");
        }
        if (!context.artifacts().isEmpty()) {
            prompt.append("\nUpstream artifacts:\n");
            context.artifacts().forEach((name, content) -> prompt
                    .append("--- ").append(name).append(" ---\n")
                    .append(truncate(content, 1_500)).append('\n'));
        }
        if (!context.decisions().isEmpty()) {
            prompt.append("\nDecisions so far:\n");
            context.decisions().forEach(d -> prompt
                    .append("- [").append(d.nodeId()).append("] ")
                    .append(d.summary()).append('\n'));
        }
        return truncate(prompt.toString(), MAX_CONTEXT_CHARS);
    }

    private StageResult parseAndApply(String nodeId, StageContext context, String body) {
        JsonNode content;
        try {
            JsonNode root = MAPPER.readTree(body);
            JsonNode message = root.path("choices").path(0).path("message").path("content");
            if (message.isMissingNode() || message.isNull()) {
                return StageResult.fail("Malformed LLM response: no choices[0].message.content");
            }
            content = message.isTextual() ? MAPPER.readTree(extractJson(message.asText())) : message;
        } catch (IOException e) {
            return StageResult.fail("Malformed LLM response: " + e.getMessage());
        }

        String summary = textField(content, "summary");
        String artifact = textField(content, "artifact");
        if (summary == null || artifact == null) {
            return StageResult.fail(
                    "Malformed LLM response: JSON must contain \"summary\" and \"artifact\"");
        }

        context.putArtifact(artifactNameFor(nodeId, context), artifact);
        String decision = textField(content, "decision");
        context.recordDecision(nodeId, decision != null ? decision : summary);

        if (nodeId.equals("clarification")) {
            String normalized = textField(content, "normalizedRequirement");
            if (normalized != null) {
                context.put("normalizedRequirement", normalized);
            }
        }
        if (nodeId.equals("testing")) {
            JsonNode coverage = content.path("testCoverage");
            if (coverage.isNumber()) {
                double value = coverage.asDouble();
                // Accept either a fraction (0.87) or a percentage (87).
                context.put("testCoverage", value > 1.0 ? value / 100.0 : value);
            }
        }
        return StageResult.ok(summary);
    }

    private String artifactNameFor(String nodeId, StageContext context) {
        if (nodeId.equals("requirements")
                && Boolean.TRUE.equals(context.get("schemaChange", false))) {
            return "impact-analysis";
        }
        return ARTIFACT_BY_NODE.getOrDefault(nodeId, nodeId + "-output");
    }

    private static String textField(JsonNode node, String field) {
        JsonNode value = node.path(field);
        return value.isTextual() && !value.asText().isBlank() ? value.asText() : null;
    }

    /** Tolerates models that wrap JSON in prose or a code fence. */
    private static String extractJson(String text) {
        int start = text.indexOf('{');
        int end = text.lastIndexOf('}');
        return start >= 0 && end > start ? text.substring(start, end + 1) : text;
    }

    private static String truncate(String value, int max) {
        if (value == null) {
            return "";
        }
        String flat = value.strip();
        return flat.length() <= max ? flat : flat.substring(0, max) + "...";
    }
}
