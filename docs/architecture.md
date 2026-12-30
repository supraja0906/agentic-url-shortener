# Architecture

## Overview

One deployable, three modules with clean seams (a modular monolith — right-sized for
this scope; the seams show where it would split into services):

```
com.agentic
├── shortener       the product: APIs, domain, persistence, analytics, cache
├── orchestration   the governed agentic SDLC workflow engine
└── scenarios       greenfield / brownfield / ambiguous pipeline definitions
```

## The shortener

- **Create** (`POST /api/links`): validates URL (http/https + host), alias rules
  (3–32 chars, `[A-Za-z0-9_-]`), reserved words, and future expiry. Generated codes
  are random Base62, 7 characters (~3.5 trillion combinations) — random rather than
  sequential so codes don't leak creation order or volume and aren't enumerable.
  Collisions retry against the database unique constraint, which is also the arbiter
  when ten clients race for the same custom alias (exactly one wins, the rest get a
  clean 409 — covered by a concurrency test).
- **Idempotency**: an `Idempotency-Key` header makes create retries safe; a replay
  returns the original link with 200. The unique constraint backs the service check
  under races.
- **Redirect** (`GET /{code}`): cache-aside — in-memory cache first, database on miss,
  evict on disable so a disabled link stops redirecting immediately. Expiry is checked
  per request against the cached `expiresAt`, so cached entries never outlive their
  link. 302 rather than 301, deliberately: a permanent redirect would be cached by
  browsers and would bypass analytics and later disable/expiry changes. Unknown code
  → 404; disabled/expired → 410 Gone (the link existed — more truthful than 404).
- **Analytics**: clicks are recorded asynchronously off the redirect path with a
  single atomic `UPDATE ... SET click_count = click_count + 1`, so concurrent
  redirects can't lose updates and analytics failures never break a redirect.
  Trade-off: a click can be lost if the process dies before the async write lands;
  production would publish to a queue and aggregate.
- **Reliability surface**: fixed-window per-IP rate limiting on create (429),
  structured error bodies (`error`, `message`, `timestamp`) for every failure, and
  the actuator health endpoint.
- **Persistence**: JPA with H2 by default (one-command review run) and a Postgres
  profile + docker-compose for the production path. Deletion is a soft-disable so
  analytics history survives and codes are never silently reused.

## The orchestration layer

### Why a DAG with gates, not a linear agent chain

Stages have real dependencies (implementation needs approved design), some stages are
independent and should run in parallel (testing ∥ documentation ∥ policy check) with a
synchronization join, and high-impact steps need human approval *before* they run.
A linear chain can express none of that; an explicit DAG with gates can.

```
requirements ──► architecture ──► implementation ──┬─► testing ──────────┐
   ▲ (ambiguous adds a clarification stage first)  ├─► documentation ────┤
                                                   └─► security-policy ──┴─► release-readiness
```

### Node governance

Every `PipelineNode` carries its governance with it:

- **Dependencies** — when it may start; the definition is validated at construction
  (unknown dependencies and cycles are rejected immediately).
- **Entry gate** — policy rules checked before any agent work (e.g., change control:
  implementation may not start on an unapproved schema change; coverage floor and
  no-secrets at release).
- **Human approval checkpoint** — high-impact nodes (public API design, schema
  change, normalized-requirement sign-off, release) pause the run in
  `WAITING_APPROVAL` until a human approves or rejects via REST. Timeout or
  safe-stop fails closed: the run halts rather than proceeding unapproved.
- **Bounded retries with exponential backoff**, then a **fallback executor**
  (reduced-scope output flagged for review), then **rollback**: compensations of
  completed stages run in reverse completion order, saga-style.
- **Exit gate** — policy rules checked against the agent's output before downstream
  stages may consume it (e.g., no credential material in any artifact).
- **Safe-stop** — an operator can halt a run at any point; it stops before the next
  node (or at an approval checkpoint) in a consistent state and can be resumed.

### Context, lineage, audit

- **Cross-stage context store** (`StageContext`): requirement, artifacts, metrics,
  and decisions produced upstream are carried to downstream stages, including the
  parallel fan-out, so stages work from the same facts.
- **Decision lineage**: every decision records its parent decision, giving an
  unbroken chain from requirement to release (`GET /runs/{id}/decisions`).
- **Audit log**: append-only, gapless sequence numbers, every transition — gate
  pass/block, approval requested/granted/rejected, attempt failure, retry scheduled,
  fallback, rollback, re-plan — with run id and node id
  (`GET /runs/{id}/audit`). In-memory in this prototype; production would persist to
  an append-only store.

### Dynamic re-planning

When an upstream output changes, `POST /runs/{id}/replan?changedNode=architecture`
invalidates that node and everything downstream of it and re-executes only those,
preserving upstream results, governance, and audit lineage. The re-plan itself is
recorded as a decision and an audit event.

### Reliability metrics

`GET /api/orchestration/metrics` aggregates across runs: success rate, retries per
run, rollbacks per run, MTTR (mean time from a node's first failure to its eventual
success), and average end-to-end latency. These numbers are how you tell whether
controlled autonomy is working rather than assuming it.

### Controlled autonomy and the LLM port

Agents act autonomously *inside* their stage; humans own the high-impact decisions at
approval checkpoints, and policy gates bound what any agent output may do. Executors
are deterministic by default behind the `AgentExecutor` interface so the system runs
and tests offline with no AI API key. `LlmAgentExecutor` is the live adapter:
with `AGENTIC_EXECUTOR=llm` it builds each stage prompt from the cross-stage
context, calls any OpenAI-compatible chat-completions endpoint via the JDK
HttpClient, requires structured JSON (`summary`/`artifact`/`decision`), and maps
HTTP errors, timeouts, and malformed output to stage failures — governed by
exactly the same retries, fallback, approvals, policy gates, and audit. Provider,
model, and key are environment configuration (`LLM_BASE_URL`, `LLM_MODEL`,
`LLM_API_KEY`); the key is never logged. The adapter is stub-tested
(`LlmAgentExecutorTest`); it has not been run against a real provider key in this
submission. The governance is the product; the model is a replaceable worker.

## Key decisions and trade-offs

| Decision | Why | Trade-off accepted |
|---|---|---|
| Modular monolith | Right size for the scope; seams show the split points | Single deployable; cache/rate limiter are per-instance |
| Deterministic default, live LLM as port | Runnable/testable offline and reproducible by default; live model available by configuration | Live mode adds provider cost, latency, and output variance; governance must (and does) absorb it |
| H2 default, Postgres profile | Zero-friction review run; production path provided | H2 behavior differs subtly from Postgres |
| 302 redirect | Analytics + disable/expiry stay effective | Slightly more redirect traffic than 301 |
| Async click recording | Redirect stays fast and never fails on analytics | A click can be lost on process death |
| In-memory run/audit state | Simple, inspectable prototype | Lineage doesn't survive restart; production needs an append-only store |
