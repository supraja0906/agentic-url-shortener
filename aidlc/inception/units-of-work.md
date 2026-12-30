# AI-DLC Inception — Units of Work

Decomposition with dependencies and sequencing. Units execute in order; each ends
with tests green and a human review point.

## Unit 1 — URL shortener service (no dependencies)

Scaffold (Spring Boot 3, Maven wrapper, H2 + Postgres profile), domain/persistence,
APIs (create/redirect/stats/disable), validation, idempotency, rate limiting,
structured errors, health, cache-aside redirect, async analytics.
Tests: unit, API integration, rate limit, alias concurrency.

## Unit 2 — Agentic orchestration layer (depends on Unit 1 concepts, not code)

DAG definition/validation, engine (parallel scheduling, join), entry/exit policy
gates, approval checkpoints, bounded retries/backoff, fallback, rollback,
safe-stop/resume, re-planning, audit + decision lineage, context store, metrics,
REST surface, LLM adapter stub.
Tests: engine unit tests for every governance behavior.

## Unit 3 — Scenarios (depends on Units 1–2)

Greenfield, brownfield (impact analysis, schema approval), ambiguous
(clarification, assumptions, sign-off) as runnable definitions with artifacts;
failure injection for rollback/fallback demos.
Tests: scenario integration over REST, including approval pause/resume.

## Unit 4 — Operations and documentation (depends on Units 1–3)

Deployment readiness, observability, runbook, release checklist; README,
architecture, scenarios, engineering summary; clean run from scratch recorded in
`aidlc/construction/build-test-results.md`.
