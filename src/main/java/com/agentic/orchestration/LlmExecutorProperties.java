package com.agentic.orchestration;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.time.Duration;

/**
 * Executor selection and live-LLM configuration, bound from properties/environment.
 *
 * <p>Deterministic mode is the default so the system runs, tests, and demos offline
 * with no API key. Live mode ({@code AGENTIC_EXECUTOR=llm}) points the same governed
 * pipeline at any OpenAI-compatible chat-completions endpoint. The API key is read
 * from the environment only and is never logged or included in artifacts.
 */
@Component
public class LlmExecutorProperties {

    private final String executorMode;
    private final String apiKey;
    private final String model;
    private final String baseUrl;
    private final Duration timeout;

    @Autowired
    public LlmExecutorProperties(
            @Value("${app.orchestration.executor:deterministic}") String executorMode,
            @Value("${app.orchestration.llm.api-key:}") String apiKey,
            @Value("${app.orchestration.llm.model:gpt-4o-mini}") String model,
            @Value("${app.orchestration.llm.base-url:https://api.openai.com/v1}") String baseUrl,
            @Value("${app.orchestration.llm.timeout-seconds:60}") long timeoutSeconds) {
        this.executorMode = executorMode == null ? "deterministic" : executorMode.trim().toLowerCase();
        this.apiKey = apiKey == null ? "" : apiKey.trim();
        this.model = model == null || model.isBlank() ? "gpt-4o-mini" : model.trim();
        this.baseUrl = stripTrailingSlash(baseUrl == null || baseUrl.isBlank()
                ? "https://api.openai.com/v1" : baseUrl.trim());
        this.timeout = Duration.ofSeconds(Math.max(1, timeoutSeconds));
        if (!executorMode().equals("deterministic") && !executorMode().equals("llm")) {
            throw new IllegalStateException(
                    "AGENTIC_EXECUTOR must be 'deterministic' or 'llm', was '" + executorMode + "'");
        }
        if (isLlmMode()) {
            validateForLlmMode();
        }
    }

    /** Convenience constructor for tests. */
    public LlmExecutorProperties(String executorMode, String apiKey, String model,
                                 String baseUrl, Duration timeout) {
        this(executorMode, apiKey, model, baseUrl, timeout.toSeconds());
    }

    public String executorMode() {
        return executorMode;
    }

    public boolean isLlmMode() {
        return executorMode.equals("llm");
    }

    public String apiKey() {
        return apiKey;
    }

    public boolean hasApiKey() {
        return !apiKey.isBlank();
    }

    public String model() {
        return model;
    }

    public String baseUrl() {
        return baseUrl;
    }

    public Duration timeout() {
        return timeout;
    }

    /**
     * Fail fast with a clear message when live mode cannot possibly work.
     * A key is required for remote endpoints; local endpoints (e.g. a local
     * OpenAI-compatible server) commonly need no key, so they are exempt.
     */
    public void validateForLlmMode() {
        if (!hasApiKey() && !isLocalEndpoint()) {
            throw new IllegalStateException(
                    "AGENTIC_EXECUTOR=llm requires LLM_API_KEY to be set "
                            + "(or point LLM_BASE_URL at a local endpoint). "
                            + "Unset AGENTIC_EXECUTOR to run the deterministic default.");
        }
    }

    public boolean isLocalEndpoint() {
        try {
            String host = URI.create(baseUrl).getHost();
            return host != null && (host.equals("localhost")
                    || host.equals("127.0.0.1") || host.equals("::1"));
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    private static String stripTrailingSlash(String value) {
        return value.endsWith("/") ? value.substring(0, value.length() - 1) : value;
    }
}
