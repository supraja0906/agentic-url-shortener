# Agentic URL Shortener

A production-quality Java URL shortener, built and evolved through a **governed
agentic SDLC orchestrator** — explicit dependency graph, approval gates, bounded
retries, rollback, audit lineage, and reliability metrics — so agents execute with
controlled autonomy and humans own oversight and final quality.

The repository contains both halves of that idea, runnable together:

1. **The product** — a URL shortener service with core APIs, click analytics, and
   reliability features (idempotent create, rate limiting, cache-aside redirects,
   structured errors, health endpoint).
2. **The agentic orchestration layer** — a workflow engine that runs an SDLC pipeline
   as a DAG: Requirements → Architecture → Implementation →
   {Testing ∥ Documentation ∥ Security/Policy} → Release Readiness, with entry/exit
   gates, human approval checkpoints, bounded retries with backoff, fallback
   executors, rollback/compensation, safe-stop, policy guardrails, an append-only
   audit log with decision lineage, dynamic re-planning, and reliability metrics.

Three scenarios (greenfield, brownfield, ambiguous) run end-to-end through the
orchestrator via REST, so a reviewer can watch the governance work, not just read
about it.

## Stack

- Java 21 (compile target; builds on JDK 21+), Spring Boot 3, Maven (wrapper included)
- Modular monolith: `shortener` | `orchestration` | `scenarios` in one deployable
- H2 in-memory database by default — **one command, no setup, no AI API key**
- Postgres profile + `docker-compose.yml` for the production path
- Agent executors are deterministic by default behind an `AgentExecutor` interface;
  set `AGENTIC_EXECUTOR=llm` to run the same governed pipeline on a live LLM
  through any OpenAI-compatible endpoint (see [Live LLM mode](#live-llm-mode))

## Where each requirement is met

| Requirement | Where it is met in this repo |
|---|---|
| Requirement understanding, ambiguity identification and normalization | [`aidlc/inception/intent-and-requirements.md`](aidlc/inception/intent-and-requirements.md), [`aidlc/inception/ambiguity-log.md`](aidlc/inception/ambiguity-log.md); ambiguous scenario's `clarification` node in `scenarios/ScenarioFactory.java`; run evidence in [`evidence/`](evidence/README.md) |
| Task decomposition with dependencies and sequencing | [`aidlc/inception/units-of-work.md`](aidlc/inception/units-of-work.md); DAG definition in `orchestration/PipelineDefinition.java` + `PipelineNode.java` |
| Brownfield codebase reasoning (impacted modules/APIs/data flows) | Brownfield scenario impact-analysis artifact in `scenarios/ScenarioFactory.java`; [`docs/scenarios.md`](docs/scenarios.md); `evidence/brownfield-artifacts.json` |
| Orchestration: explicit dependency graph, entry/exit gates, parallel paths with synchronization | `orchestration/PipelineEngine.java` (Requirements → Architecture → Implementation → {Testing ∥ Documentation ∥ Security/Policy} → Release Readiness); `PipelineEngineTest` |
| Human approval checkpoints for high-impact actions | `orchestration/ApprovalHandler.java`, `ManualApprovalHandler.java`; `POST /api/orchestration/runs/{id}/approve` and `/reject`; run pauses in `WAITING_APPROVAL`, timeout fails closed; `evidence/brownfield-approvals.json` |
| Bounded retries, fallback, rollback/compensation, safe-stop | `orchestration/PipelineEngine.java`; `POST /runs/{id}/safe-stop` and `/resume`; failure injection via `?failAt=<node>`; `evidence/failure-injection-audit.json` |
| Policy guardrails (security, compliance, change control) | `orchestration/Policies.java` + `PolicyRule.java`: no-secrets-in-artifacts, coverage floor, schema-change-requires-approval, enforced as entry/exit gates |
| Audit-grade observability, traceability, decision lineage | Append-only audit log in `orchestration/PipelineRun.java`; cross-stage context in `StageContext.java`; `GET /runs/{id}/audit`, `/artifacts`, `/decisions` |
| Reliability metrics (success rate, retry/rollback frequency, MTTR, latency) | `orchestration/MetricsService.java`; `GET /api/orchestration/metrics`; `evidence/metrics.json` |
| Dynamic re-planning when upstream outputs change | `PipelineEngine` invalidation of the changed node plus downstream dependents; `POST /runs/{id}/replan?changedNode=architecture`; `PipelineEngineTest` |
| Controlled agent autonomy | Deterministic executors by default behind `orchestration/AgentExecutor.java`; live LLM adapter in `LlmAgentExecutor.java` (`AGENTIC_EXECUTOR=llm`, any OpenAI-compatible endpoint, stub-tested); agents execute inside gates/approvals/guardrails either way — see [Live LLM mode](#live-llm-mode) |
| Production-quality code, APIs, analytics, reliability features, tests | `shortener/` module (`POST /api/links`, `GET /{code}`, `GET /api/links/{code}/stats`, `DELETE /api/links/{code}`, health endpoint); 38 tests across `LinkApiIntegrationTest`, `ConcurrentAliasTest`, `RateLimitTest`, `CodeGeneratorTest`, `PipelineEngineTest`, `ScenarioIntegrationTest`, `LlmAgentExecutorTest`; CI in [`.github/workflows/ci.yml`](.github/workflows/ci.yml) |
| Three scenarios: greenfield, brownfield, ambiguous | `scenarios/ScenarioFactory.java`; `POST /api/orchestration/scenarios/{name}/run`; [`docs/scenarios.md`](docs/scenarios.md); real captured runs in [`evidence/`](evidence/README.md) |
| Architecture, setup, testing approach | This README, [`docs/architecture.md`](docs/architecture.md), [`aidlc/operations/runbook.md`](aidlc/operations/runbook.md) |
| Engineering summary: plan/rationale, artifacts, risks, trade-offs, assumptions, limitations | [`docs/engineering-summary.md`](docs/engineering-summary.md), [`aidlc/inception/risk-register.md`](aidlc/inception/risk-register.md) |
| AI-DLC implementation | [`aidlc/`](aidlc/) artifacts (Inception, Construction, Operations) plus the runtime orchestrator; explained in [How AI-DLC is implemented](#how-ai-dlc-is-implemented-in-this-project) |

## Run it

Prerequisite: JDK 21 or newer (`java -version`).

```bash
# Build and test
./mvnw test

# Run the app (http://localhost:8080)
./mvnw spring-boot:run
```

On Windows PowerShell, use `.\mvnw.cmd test` and `.\mvnw.cmd spring-boot:run`.

Optional Postgres instead of H2:

```bash
docker compose up -d
./mvnw spring-boot:run -Dspring-boot.run.profiles=postgres
```

## Try the shortener

```bash
# Create a link (generated code)
curl -X POST localhost:8080/api/links -H "Content-Type: application/json" \
  -d '{"longUrl":"https://example.com/some/long/page"}'

# Create with a custom alias and expiry; Idempotency-Key makes retries safe
curl -X POST localhost:8080/api/links -H "Content-Type: application/json" \
  -H "Idempotency-Key: my-key-1" \
  -d '{"longUrl":"https://example.com/promo","alias":"promo","expiresAt":"2027-01-01T00:00:00Z"}'

# Redirect (302) — open http://localhost:8080/promo in a browser, or:
curl -i localhost:8080/promo

# Stats and disable
curl localhost:8080/api/links/promo/stats
curl -X DELETE localhost:8080/api/links/promo

# Health
curl localhost:8080/actuator/health
```

API summary:

| Endpoint | Behavior |
|---|---|
| `POST /api/links` | Create. Body: `longUrl`, optional `alias`, optional `expiresAt`. Optional `Idempotency-Key` header; replay returns the original link with 200. Duplicate alias → 409, invalid URL/alias/reserved word → 400, rate limited → 429. |
| `GET /{code}` | 302 redirect; records click analytics asynchronously. Unknown → 404, disabled/expired → 410. |
| `GET /api/links/{code}/stats` | Click count, created/expiry, last accessed, enabled/expired flags. |
| `DELETE /api/links/{code}` | Soft-disable (204). Analytics history is preserved; redirects stop immediately. |
| `GET /actuator/health` | Health endpoint. |

## Try the orchestration layer

```bash
# Greenfield scenario, auto-approved for a one-call demo
curl -X POST "localhost:8080/api/orchestration/scenarios/greenfield/run?autoApprove=true"

# Brownfield scenario WITHOUT auto-approve: the run pauses at the schema-change
# approval checkpoint. Note the runId in the response, then approve it.
curl -X POST localhost:8080/api/orchestration/scenarios/brownfield/run
curl localhost:8080/api/orchestration/runs/<runId>
curl -X POST localhost:8080/api/orchestration/runs/<runId>/approve
# (release approval pauses it once more; approve again)

# Ambiguous scenario: "make links smarter" -> clarification, assumptions, approval
curl -X POST "localhost:8080/api/orchestration/scenarios/ambiguous/run?autoApprove=true"

# Inspect a run: audit trail, artifacts, decision lineage
curl localhost:8080/api/orchestration/runs/<runId>/audit
curl localhost:8080/api/orchestration/runs/<runId>/artifacts
curl localhost:8080/api/orchestration/runs/<runId>/decisions

# Inject a failure at release to watch rollback/compensation
curl -X POST "localhost:8080/api/orchestration/scenarios/greenfield/run?autoApprove=true&failAt=release-readiness"

# Dynamic re-planning: architecture changed -> invalidate it and everything downstream
curl -X POST "localhost:8080/api/orchestration/runs/<runId>/replan?changedNode=architecture"

# Reliability metrics across all runs
curl localhost:8080/api/orchestration/metrics
```

Other run controls: `POST /runs/{id}/reject`, `POST /runs/{id}/safe-stop`,
`POST /runs/{id}/resume`.

## How AI-DLC is implemented in this project

This project was built following the **AI-DLC (AI-Driven Development Lifecycle)**,
and the artifacts are in the repo so the process is auditable, not just the result.
AI-DLC is implemented here at two levels:

1. **As the method used to build this repository** — Inception, Construction, and
   Operations phases, each ending at a human approval gate, with the artifacts
   committed under `aidlc/`.
2. **As the runtime system inside the repository** — the orchestration layer is an
   executable version of the same lifecycle: agents execute SDLC stages as a DAG
   under gates, guardrails, and human approval, with a full audit trail.

### Phase 1 — Inception (intent before code)

No code was written until the intent was normalized and reviewed. Artifacts in
[`aidlc/inception/`](aidlc/inception/):

| Artifact | What it captures |
|---|---|
| `intent-and-requirements.md` | The interpreted intent and the normalized engineering problem |
| `ambiguity-log.md` | Every ambiguity found, the assumption made, and how it is resolved |
| `user-stories.md` | User stories for the shortener and for the orchestration layer |
| `units-of-work.md` | The work decomposed into units, with dependencies and sequencing |
| `risk-register.md` | Risks (scope, reliability, security, reviewability) and mitigations |

**Gate:** a human reviews the Inception artifacts and approves the units of work
before Construction starts. Ambiguities are resolved explicitly here, not discovered
mid-implementation.

### Phase 2 — Construction (units of work, each gated)

Construction was executed unit by unit, in dependency order, with design decisions
and build/test results recorded in [`aidlc/construction/`](aidlc/construction/):

- **Unit 1 — URL shortener service:** domain model, persistence, APIs, validation,
  analytics, cache, rate limiting, unit + integration tests.
- **Unit 2 — Agentic orchestration engine:** DAG execution, entry/exit gates, human
  approval checkpoints, bounded retries, fallback, rollback, safe-stop, policy
  guardrails, audit lineage, re-planning, reliability metrics.
- **Unit 3 — Scenarios:** greenfield, brownfield, and ambiguous-requirement runs
  wired end-to-end through the orchestrator.

Each unit had to build and pass its tests before the next began, and key decisions
(and the alternatives rejected) were recorded as they were made, so they can be
defended in review rather than reconstructed afterward.

### Phase 3 — Operations (readiness, not an afterthought)

[`aidlc/operations/runbook.md`](aidlc/operations/runbook.md) covers deployment
readiness, configuration (H2 default, Postgres profile), observability (health
endpoint, audit log, metrics endpoint), failure handling, and the release checklist.

**Gate:** release readiness requires passing tests, policy checks green, and human
approval — the same rule the orchestrator enforces at runtime.

### The lifecycle, running as code

The orchestration module turns the AI-DLC idea into an executable system. A run
moves through Requirements → Architecture → Implementation →
{Testing ∥ Documentation ∥ Security/Policy} → Release Readiness, and the engine
enforces what the lifecycle promises:

- **Controlled autonomy:** agents execute stages, but high-impact actions (public
  API design, schema change, release, normalized-requirement sign-off) pause for
  human approval, and approval timeout fails closed — silence is not consent.
- **Guardrails as policy:** no secrets in artifacts, test-coverage floor, and
  schema-change-requires-approval are checked as entry/exit gates, not guidelines.
- **Failure handling:** bounded retries with backoff, then a fallback executor,
  then rollback/compensation in reverse completion order, then safe-stop in a
  resumable state.
- **Traceability:** every transition, decision, approval, retry, and rollback is
  appended to an audit log with run ID and decision lineage; cross-stage context
  is carried explicitly through the run.
- **Re-planning:** when an upstream requirement changes, only that node and its
  downstream dependents are invalidated and re-planned — lineage is preserved.
- **Measurability:** success rate, retry/rollback frequency, MTTR, and end-to-end
  latency are exposed as reliability metrics.

Agent executors are deterministic by default behind the `AgentExecutor` interface,
and the same pipeline can run on a live LLM (next section) without any gate,
approval, or audit behavior changing. That is deliberate: the governance is the
product, the model is a replaceable port, and the default lifecycle stays runnable
and testable offline with no API key.

## Live LLM mode

By default the stage executors are deterministic: the whole system runs and tests
offline, reproducibly, with no API key. Setting `AGENTIC_EXECUTOR=llm` swaps the
stage worker for a live model behind the same `AgentExecutor` port — the DAG,
gates, human approvals, policy checks, retries, fallback, rollback, and audit are
identical. The adapter (`LlmAgentExecutor`, JDK `HttpClient`, no extra dependency)
calls any OpenAI-compatible chat-completions endpoint, builds each stage prompt
from the cross-stage context (requirement, upstream artifacts, decisions), requires
structured JSON back (`summary`, `artifact`, `decision`), and turns HTTP errors,
timeouts, and malformed output into stage failures that the engine's retry /
fallback / rollback machinery handles.

| Environment variable | Default | Meaning |
|---|---|---|
| `AGENTIC_EXECUTOR` | `deterministic` | `llm` enables live mode |
| `LLM_API_KEY` | _(unset)_ | Provider key; required for remote endpoints, never logged |
| `LLM_MODEL` | `gpt-4o-mini` | Model name for your provider |
| `LLM_BASE_URL` | `https://api.openai.com/v1` | OpenAI-compatible base URL (other providers, gateways, or a local server) |
| `LLM_TIMEOUT_SECONDS` | `60` | Per-request timeout |

Windows PowerShell:

```powershell
$env:AGENTIC_EXECUTOR = "llm"
$env:LLM_API_KEY = "<your provider key>"
$env:LLM_MODEL = "gpt-4o-mini"
.\mvnw.cmd spring-boot:run
```

bash:

```bash
AGENTIC_EXECUTOR=llm LLM_API_KEY="<your provider key>" LLM_MODEL=gpt-4o-mini \
  ./mvnw spring-boot:run
```

Then run a scenario exactly as in deterministic mode, e.g.
`POST /api/orchestration/scenarios/greenfield/run?autoApprove=true`.

**Security note:** in live mode the requirement text and upstream stage artifacts
are sent to the configured provider. Do not enable it with data you cannot share
with that provider, and keep the key in the environment — never in code or commits.

**Honest status:** the adapter is unit-tested against a stub chat-completions
endpoint (success parsing, HTTP 500, malformed JSON, missing key) and the
deterministic suite is unchanged, but live mode has not been run against a real
provider key in this submission, and model output quality is not evaluated. A
model that returns poor stage output will fail gates or approvals — by design,
that is the governance working, not a bypass around it.


## Docs

- [docs/architecture.md](docs/architecture.md) — components, orchestration model, key decisions
- [docs/scenarios.md](docs/scenarios.md) — the three scenarios, step by step
- [docs/engineering-summary.md](docs/engineering-summary.md) — plan, rationale, risks, trade-offs, assumptions, limitations
- [evidence/](evidence/README.md) — raw outputs from real runs of this application: all three scenarios, a failure-injection rollback, metrics, and a shortener smoke test

## Honest limitations

Live LLM mode is implemented but was tested against a stub endpoint, not a real
provider key, and model output quality is not evaluated; deterministic executors
remain the default. In-memory run/audit state, per-instance cache and rate
limiter, click-count analytics only, no auth/accounts. Each is discussed with its
production path in the engineering summary.
