# Engineering Summary

## Plan and rationale

The assignment asks for an agentic software engineering system around a URL
shortener. My plan was to build both halves for real and make the governance
executable, not decorative:

1. **A production-quality shortener** (the product agents build and evolve):
   create with generated code or custom alias, optional expiry, idempotency keys,
   302 redirect with asynchronous click analytics, stats, soft-disable, validation
   with reserved words, rate limiting, structured errors, health endpoint,
   cache-aside redirect path.
2. **A governed agentic orchestration layer** (the differentiator): an SDLC pipeline
   as an explicit DAG with entry/exit policy gates, parallel fan-out and join, human
   approval checkpoints for high-impact actions, bounded retries with backoff,
   fallback executors, rollback/compensation, safe-stop, policy guardrails,
   append-only audit with decision lineage, a cross-stage context store, dynamic
   re-planning, and reliability metrics.
3. **Three runnable scenarios** — greenfield, brownfield (impact analysis + schema
   approval), ambiguous (clarification, assumptions, sign-off before implementation)
   — exposed over REST so the governance can be exercised, including failure
   injection, rejection, safe-stop/resume, and re-planning.

The build itself followed the AI-DLC lifecycle (Inception → Construction →
Operations) with a human approval gate after Inception; the artifacts are in
`aidlc/` so the process is auditable alongside the result. Stack: Java 21, Spring
Boot 3, Maven, modular monolith, H2 by default with a Postgres profile — my
strongest lane, right-sized for the timebox, and runnable by a reviewer with one
command and no AI API key.

## Artifacts produced

- Shortener service: APIs, domain, persistence, cache, analytics, rate limiting
  (`shortener` module).
- Orchestration engine: DAG definition/validation, gates, approvals, retries,
  fallback, rollback, safe-stop, re-planning, audit, metrics (`orchestration`).
- Scenario definitions with deterministic executors and artifacts (`scenarios`).
- Tests: unit (code generation, DAG validation, gates, retry, fallback, rollback
  order, approval rejection, policy blocking, safe-stop/resume, re-plan
  invalidation, metrics), integration (API behavior, async analytics, idempotency,
  expiry/disable semantics, rate limiting, scenario runs over REST), and a
  concurrency test (10 clients race one alias; exactly one wins).
- Docs: README, architecture, scenarios, this summary; AI-DLC inception,
  construction, and operations artifacts.

## Validation

- `./mvnw test` runs the full suite (see `aidlc/construction/build-test-results.md`
  for the recorded clean run).
- Manual smoke: boot the app, create/redirect/stats/disable a link, run all three
  scenarios, inject a release failure to observe rollback, re-plan a finished run,
  and read reliability metrics.

## Risks, trade-offs, and assumptions

- **Deterministic default, live LLM by configuration.** The default executors are
  deterministic so the system runs and tests offline with no API key, and governance
  behavior is reproducible. A live model plugs in behind the same `AgentExecutor`
  interface (`LlmAgentExecutor`, `AGENTIC_EXECUTOR=llm`, any OpenAI-compatible
  endpoint) and is governed identically — same gates, approvals, retries, fallback,
  rollback, and audit. The adapter is unit-tested against a stub endpoint (success,
  HTTP error, malformed output, missing key) but was not run against a real
  provider key for this submission, and model output quality is not evaluated.
  Trade-off: live mode adds cost, latency, and variance; the governance layer is
  what absorbs all three. Assumption: the assignment grades orchestration,
  governance, and validation more than model output quality.
- **Modular monolith vs microservices.** One deployable with clean module seams is
  the right size for the timebox; the seams show where it would split. Consequence:
  the redirect cache and rate limiter are per-instance. Production would move both
  behind shared infrastructure (e.g., Redis / gateway).
- **H2 default vs Postgres-only.** Zero-friction review run, with the production
  profile and docker-compose provided. H2/Postgres behavioral differences are a
  known, accepted risk at this scale.
- **Async analytics.** Redirects never wait on or fail because of click recording;
  a click can be lost if the process dies before the write lands. Production would
  publish click events to a queue and aggregate.
- **In-memory run/audit state.** Audit lineage is complete within a run but does
  not survive restart. Production would persist the audit log to an append-only
  store and run state to a database, which also enables multi-instance operation.
- **Scope control.** Analytics are counts/timestamps (no geo/referrer/device
  breakdown); no auth or accounts. Guardrail hooks (policy gates, approval
  checkpoints, rate limiting) are already in place for when those arrive.
- **Approval timeout fails closed.** A run waiting on a human eventually safe-stops
  rather than proceeding unapproved. Deliberate: in change control, silence is not
  consent.

## Limitations and future work

- Wire a real LLM executor with scoped tools and structured-output validation at
  the exit gate; add per-stage cost/latency budgets to the metrics.
- Persist runs, audit, and context; add authentication/authorization on approval
  endpoints (who may approve a schema change is itself a policy).
- Distributed cache and rate limiting; click-event pipeline with richer analytics.
- Approval notifications (email/chat) instead of polling run state.
- One decision I would revisit with more time: the approval handler blocks a run
  thread while waiting for a human. It is simple and correct here, but a
  production engine should park run state durably and release the thread,
  resuming on the approval event.
