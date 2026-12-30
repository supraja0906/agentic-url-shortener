package com.agentic.orchestration;

import org.junit.jupiter.api.Test;

import java.net.http.HttpRequest;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.Flow;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Live-LLM adapter tests against a stub chat-completions transport.
 * No real provider, no API key, no network.
 */
class LlmAgentExecutorTest {

    private final AtomicReference<String> lastRequestBody = new AtomicReference<>();
    private final AtomicReference<String> lastAuthHeader = new AtomicReference<>();
    private int stubStatus = 200;
    private String stubBody = "{}";

    private LlmAgentExecutor executor(String apiKey) {
        LlmExecutorProperties properties = new LlmExecutorProperties(
                "llm", apiKey, "stub-model",
                "https://llm.example.test/v1", Duration.ofSeconds(5));
        return new LlmAgentExecutor(properties, request -> {
            lastRequestBody.set(bodyOf(request));
            lastAuthHeader.set(request.headers().firstValue("Authorization").orElse(null));
            return new LlmAgentExecutor.Transport.Response(stubStatus, stubBody);
        });
    }

    private void respondWith(int status, String body) {
        stubStatus = status;
        stubBody = body;
    }

    private static String bodyOf(HttpRequest request) {
        StringBuilder body = new StringBuilder();
        request.bodyPublisher().ifPresent(publisher -> publisher.subscribe(
                new Flow.Subscriber<>() {
                    @Override public void onSubscribe(Flow.Subscription s) { s.request(Long.MAX_VALUE); }
                    @Override public void onNext(ByteBuffer item) {
                        body.append(StandardCharsets.UTF_8.decode(item));
                    }
                    @Override public void onError(Throwable t) { }
                    @Override public void onComplete() { }
                }));
        return body.toString();
    }

    private static String chatResponse(String contentJson) {
        String escaped = contentJson.replace("\\", "\\\\").replace("\"", "\\\"");
        return "{\"choices\":[{\"message\":{\"role\":\"assistant\",\"content\":\""
                + escaped + "\"}}]}";
    }

    private static StageContext context() {
        StageContext context = new StageContext();
        context.put("requirement", "Build a URL shortener with analytics");
        context.put("schemaChange", false);
        return context;
    }

    @Test
    void successParsesStructuredOutputIntoArtifactAndDecision() {
        respondWith(200, chatResponse("{\"summary\":\"Design complete\","
                + "\"artifact\":\"Modular monolith design\",\"decision\":\"H2 by default\"}"));
        StageContext context = context();

        StageResult result = executor("test-key").execute("architecture", context);

        assertTrue(result.success(), result.summary());
        assertEquals("Design complete", result.summary());
        assertEquals("Modular monolith design", context.artifacts().get("architecture-design"));
        assertEquals(1, context.decisions().size());
        assertEquals("H2 by default", context.decisions().get(0).summary());
        // Prompt carries the stage task and requirement; key travels only as a header.
        assertTrue(lastRequestBody.get().contains("architecture"));
        assertTrue(lastRequestBody.get().contains("Build a URL shortener"));
        assertFalse(lastRequestBody.get().contains("test-key"));
        assertEquals("Bearer test-key", lastAuthHeader.get());
    }

    @Test
    void testingStageRecordsCoverageForTheReleaseGate() {
        respondWith(200, chatResponse("{\"summary\":\"Tests passed\","
                + "\"artifact\":\"All green\",\"decision\":\"Ship it\",\"testCoverage\":0.87}"));
        StageContext context = context();

        StageResult result = executor("test-key").execute("testing", context);

        assertTrue(result.success(), result.summary());
        assertEquals(0.87, context.get("testCoverage", 0.0));
    }

    @Test
    void httpErrorBecomesStageFailureNotException() {
        respondWith(500, "{\"error\":\"provider unavailable\"}");

        StageResult result = executor("test-key").execute("requirements", context());

        assertFalse(result.success());
        assertTrue(result.summary().contains("HTTP 500"), result.summary());
    }

    @Test
    void malformedResponseBecomesStageFailure() {
        respondWith(200, "this is not json");

        StageResult result = executor("test-key").execute("requirements", context());

        assertFalse(result.success());
        assertTrue(result.summary().contains("Malformed"), result.summary());
    }

    @Test
    void missingStructuredFieldsBecomeStageFailure() {
        respondWith(200, chatResponse("{\"summary\":\"only a summary\"}"));

        StageResult result = executor("test-key").execute("requirements", context());

        assertFalse(result.success());
        assertTrue(result.summary().contains("artifact"), result.summary());
    }

    @Test
    void llmModeWithoutKeyForRemoteEndpointFailsFastWithClearMessage() {
        IllegalStateException error = assertThrows(IllegalStateException.class, () ->
                new LlmExecutorProperties("llm", "", "gpt-4o-mini",
                        "https://api.openai.com/v1", Duration.ofSeconds(5)));
        assertTrue(error.getMessage().contains("LLM_API_KEY"), error.getMessage());
    }

    @Test
    void deterministicModeNeedsNoKey() {
        LlmExecutorProperties properties = new LlmExecutorProperties(
                "deterministic", "", "gpt-4o-mini",
                "https://api.openai.com/v1", Duration.ofSeconds(5));
        assertFalse(properties.isLlmMode());
    }
}
