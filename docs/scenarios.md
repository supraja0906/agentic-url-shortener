# Scenarios

Each scenario is a runnable pipeline definition (`ScenarioFactory`) executed by the
same governed DAG engine. Run them against a locally running app and inspect
`/audit`, `/artifacts`, and `/decisions` for the full trace. All three demonstrate
decomposition, orchestration, and validation; each stresses a different part of the
governance model.

## 1. Greenfield — "Build a URL shortener with analytics"

```bash
curl -X POST "localhost:8080/api/orchestration/scenarios/greenfield/run?autoApprove=true"
```

Decomposition: requirements (normalized with acceptance criteria) → architecture
(public API design, **human approval**) → implementation → testing ∥ documentation ∥
security/policy (parallel, joined) → release readiness (coverage-floor + no-secrets
entry gate, **human approval**).

What to watch in the audit trail:

- The implementation stage has a deterministic simulated transient failure on its
  first attempt, so you can see `NODE_ATTEMPT_FAILED` → `RETRY_SCHEDULED` (bounded
  retry with backoff) → `NODE_RECOVERED`, and the recovery time feeding MTTR.
- Approval checkpoints at architecture and release (`APPROVAL_REQUESTED` /
  `APPROVAL_GRANTED`). Drop `autoApprove=true` to approve them yourself via
  `POST /runs/{id}/approve`.
- Parallel fan-out and join before release.

Validation: testing stage reports 87% coverage into the context store; the release
entry gate enforces the 80% floor and no-secrets policy before release may proceed.

## 2. Brownfield — "Add custom aliases and link expiry"

```bash
curl -X POST localhost:8080/api/orchestration/scenarios/brownfield/run
# run pauses in WAITING_APPROVAL at the architecture stage
curl localhost:8080/api/orchestration/runs/<runId>/artifacts   # read the impact analysis
curl -X POST localhost:8080/api/orchestration/runs/<runId>/approve
# approve once more at release
```

Brownfield work differs from greenfield in two governed ways:

- **Impact analysis first.** The requirements stage produces an impact analysis
  artifact covering API (additive, backward compatible), schema (nullable
  `expires_at`, online-safe, rollback = drop column), cache (must carry expiry and
  evict on disable), tests (alias validation, duplicate 409, expired 410,
  concurrency), migration safety, and risks (alias squatting → reserved list + rate
  limiting). Read it at the artifacts endpoint while the run waits.
- **Schema change is gated twice.** A human must approve at the architecture stage,
  and a change-control policy rule (`schema-change-requires-approval`) blocks the
  implementation entry gate unless that approval is recorded in the context. Try
  rejecting the approval: the run ends `REJECTED` and compensations roll back the
  completed stages.

## 3. Ambiguous — "Make links smarter"

```bash
curl -X POST "localhost:8080/api/orchestration/scenarios/ambiguous/run?autoApprove=true"
curl localhost:8080/api/orchestration/runs/<runId>/artifacts
curl localhost:8080/api/orchestration/runs/<runId>/decisions
```

"Make links smarter" is not an implementable requirement, and the pipeline refuses to
pretend otherwise:

- A **clarification stage** runs first: it records clarifying questions (smarter how?
  for whom? measured by what?), explicit reversible assumptions, and a normalized
  requirement ("extend link analytics with click trends and stale-link expiry
  suggestions; no routing changes").
- The architecture stage's approval checkpoint is re-purposed as **sign-off on the
  interpretation**: a human approves the normalized requirement and assumptions
  before any design or code happens. Without `autoApprove`, the run pauses there —
  the exact point where a human should catch a wrong interpretation cheaply.
- Decision lineage shows the chain: ambiguity surfaced → assumptions adopted →
  approval → design → implementation → release.

## Failure and re-planning demos

```bash
# Inject a permanent failure at release: watch compensations roll back
# completed stages in reverse completion order.
curl -X POST "localhost:8080/api/orchestration/scenarios/greenfield/run?autoApprove=true&failAt=release-readiness"

# Inject failure at implementation: retries exhaust, fallback executor produces
# a reduced-scope result flagged for review, run still completes.
curl -X POST "localhost:8080/api/orchestration/scenarios/greenfield/run?autoApprove=true&failAt=implementation"

# Dynamic re-planning: architecture output changed on a finished run.
# Architecture and everything downstream re-execute; requirements does not.
curl -X POST "localhost:8080/api/orchestration/runs/<runId>/replan?changedNode=architecture"

# Safe-stop and resume (start a brownfield run, then):
curl -X POST localhost:8080/api/orchestration/runs/<runId>/safe-stop
curl -X POST "localhost:8080/api/orchestration/runs/<runId>/resume?autoApprove=true"

# Reliability metrics across everything you just ran
curl localhost:8080/api/orchestration/metrics
```
