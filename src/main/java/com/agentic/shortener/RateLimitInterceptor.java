package com.agentic.shortener;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;

import java.io.IOException;
import java.time.Instant;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Simple fixed-window rate limiter on link creation, per client IP.
 * Deliberately in-memory and single-instance (documented trade-off): it stops casual
 * abuse and runaway clients in this prototype; a distributed deployment would enforce
 * limits at the gateway or with a shared store such as Redis.
 */
@Component
public class RateLimitInterceptor implements HandlerInterceptor {

    private record Window(long minuteEpoch, AtomicInteger count) {
    }

    private final int maxPerMinute;
    private final ConcurrentHashMap<String, Window> windows = new ConcurrentHashMap<>();

    public RateLimitInterceptor(@Value("${app.rate-limit.max-requests-per-minute:100}") int maxPerMinute) {
        this.maxPerMinute = maxPerMinute;
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler)
            throws IOException {
        if (!"POST".equalsIgnoreCase(request.getMethod())
                || !request.getRequestURI().startsWith("/api/links")) {
            return true;
        }
        long currentMinute = Instant.now().getEpochSecond() / 60;
        Window window = windows.compute(request.getRemoteAddr(), (ip, existing) ->
                existing == null || existing.minuteEpoch() != currentMinute
                        ? new Window(currentMinute, new AtomicInteger(0))
                        : existing);
        if (window.count().incrementAndGet() > maxPerMinute) {
            response.setStatus(429);
            response.setContentType("application/json");
            response.getWriter().write(
                    "{\"error\":\"RATE_LIMITED\",\"message\":\"Too many requests, please retry shortly\"}");
            return false;
        }
        return true;
    }
}
