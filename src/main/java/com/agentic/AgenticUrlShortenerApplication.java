package com.agentic;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableAsync;

/**
 * Entry point. Modular monolith with three modules in one deployable:
 * <ul>
 *   <li>{@code shortener} — the URL shortener product (APIs, persistence, analytics)</li>
 *   <li>{@code orchestration} — the governed agentic SDLC workflow engine (DAG, gates,
 *       approvals, retries, rollback, audit, metrics)</li>
 *   <li>{@code scenarios} — greenfield / brownfield / ambiguous scenario definitions</li>
 * </ul>
 * The module seams are where this would split into services if it ever needed to.
 */
@SpringBootApplication
@EnableAsync
public class AgenticUrlShortenerApplication {

    public static void main(String[] args) {
        SpringApplication.run(AgenticUrlShortenerApplication.class, args);
    }
}
