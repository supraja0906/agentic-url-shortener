# AI-DLC Inception — Intent and Requirements

## Intent as received

Build an agentic software engineering system around a URL shortener service:
requirement understanding and normalization, task decomposition, brownfield
reasoning, and an agentic orchestration layer coordinating the full SDLC with
controlled autonomy, human oversight, and audit-grade traceability. Demonstrate
greenfield, brownfield, and ambiguous-requirement scenarios.

## Interpreted intent

Two deliverables in one repository:

1. A real, production-quality URL shortener — the product the agents build and
   evolve — with core APIs, analytics, and reliability features.
2. A governed orchestration layer that runs the SDLC as an explicit DAG with gates,
   approvals, failure handling, and metrics — so "agentic" means controlled
   autonomy under human oversight, not an unmonitored agent chain.

## Normalized engineering problem

- Shortener: create (generated code/custom alias/optional expiry, idempotent),
  redirect with async click analytics, stats, soft-disable, validation, rate
  limiting, structured errors, health, cache-aside hot path. Unit + integration +
  concurrency tests.
- Orchestration: DAG with dependencies and cycle validation; entry/exit policy
  gates; parallel fan-out/join; human approval checkpoints (schema, public API,
  release, normalized-requirement sign-off); bounded retries with backoff; fallback
  executor; rollback/compensation; safe-stop/resume; policy guardrails; append-only
  audit with run id and decision lineage; cross-stage context store; dynamic
  re-planning on upstream change; reliability metrics (success rate, retry/rollback
  frequency, MTTR, end-to-end latency).
- Scenarios: greenfield, brownfield with impact analysis, ambiguous with
  clarification and assumptions — each runnable and inspectable over REST.
- Constraints: Java 21 + Spring Boot 3 + Maven; H2 default, Postgres profile; no
  external AI API key required to run; deterministic executors behind an interface
  with an LLM adapter stub.

## Approval gate

Inception artifacts (this file, ambiguity log, user stories, units of work, risk
register) are reviewed by the human before Construction begins. Changes requested
at the gate are recorded here.
