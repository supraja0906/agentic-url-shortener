# Evidence — real runs of this application

Every file in this folder is raw output captured from actually running this
application (packaged jar, H2 database) on **2026-12-30** and calling its REST
endpoints. Nothing here is hand-written or simulated after the fact; timestamps
inside the JSON are the server's own. `capture-summary.json` is the capture
script's index of the same runs.

Approval labelling, stated plainly:

- **Greenfield, ambiguous, and the failure-injection run** used
  `?autoApprove=true`, the demo convenience that approves checkpoints
  automatically. Those approvals were **not** human decisions.
- **Brownfield** was run **without** auto-approve. The run genuinely paused in
  `WAITING_APPROVAL` twice (schema change, then release), and each pause was
  released by an explicit `POST /api/orchestration/runs/{runId}/approve` call
  from the capture script — see `brownfield-approvals.json`. That proves the
  checkpoint blocks progress until an approval arrives; the approver in this
  capture was a script, not a person.

## Shortener smoke

| Step | Evidence | Result |
|---|---|---|
| Health | `GET /actuator/health` (checked before capture) | `UP`, H2 database `UP` |
| Create link `promo` → `https://example.com/promo`, with `Idempotency-Key` | `shortener-create.json` | HTTP 201 |
| Redirect | `shortener-redirect.txt` | HTTP 302, `Location: https://example.com/promo` |
| Stats after one redirect | `shortener-stats.json` | `clickCount: 1`, `lastAccessedAt` set, enabled, not expired |

Proves: create/alias, 302 redirect, and asynchronous click analytics work
end-to-end in the running service.

## Scenario runs

### Greenfield — run `47e445b1`, COMPLETED

Files: `greenfield-run.json`, `greenfield-final.json`, `greenfield-audit.json`,
`greenfield-artifacts.json`, `greenfield-decisions.json`.

- All 7 nodes `SUCCEEDED`: requirements → architecture → implementation →
  {testing ∥ documentation ∥ security-policy} → release-readiness.
- **1 retry, 0 rollbacks, MTTR 102 ms, end-to-end latency 110 ms.** The
  implementation stage's simulated transient first-attempt failure was retried
  with backoff and recovered — visible in the audit trail.
- Proves: DAG execution with parallel join, gates, bounded retry/recovery,
  audit lineage, and decision recording in one run.

### Brownfield — run `b43f6355`, COMPLETED

Files: `brownfield-run.json`, `brownfield-approvals.json`,
`brownfield-final.json`, `brownfield-audit.json`, `brownfield-artifacts.json`,
`brownfield-decisions.json`.

- Change request on the existing service: add custom aliases and link expiry.
- Run paused in `WAITING_APPROVAL` **twice** and only continued after an
  explicit approve call each time (schema-change checkpoint, then release).
- **1 retry, 0 rollbacks, MTTR 100 ms, latency 379 ms** (includes time spent
  waiting at the two approval checkpoints).
- Proves: brownfield impact analysis plus human-approval checkpoints that
  genuinely block a high-impact change until approval arrives.

### Ambiguous — run `fa0a6aa2`, COMPLETED

Files: `ambiguous-run.json`, `ambiguous-final.json`, `ambiguous-audit.json`,
`ambiguous-artifacts.json`, `ambiguous-decisions.json`.

- Request: "make links smarter". The pipeline includes an extra
  `clarification` node (8 nodes total, all `SUCCEEDED`) that records
  clarifying questions, explicit assumptions, and a normalized requirement
  before implementation.
- **1 retry, 0 rollbacks, MTTR 100 ms, latency 101 ms.**
- Proves: ambiguity is surfaced and normalized, with sign-off, instead of
  agents guessing their way into implementation.

### Failure injection — run `bfb80db9`, FAILED (by design)

Files: `failure-injection-run.json`, `failure-injection-final.json`,
`failure-injection-audit.json`, `failure-injection-decisions.json`.

- Greenfield run with `failAt=release-readiness`: the release stage was made
  to fail after earlier stages had completed.
- Final state: `release-readiness` `FAILED`; `implementation` and
  `architecture` `ROLLED_BACK` (compensations in reverse completion order);
  requirements/testing/documentation/security-policy remain `SUCCEEDED`.
- **3 retries, 2 rollbacks.** The run ended `FAILED` rather than leaving a
  half-applied change.
- Proves: bounded retries exhaust, rollback/compensation unwinds completed
  work, and the audit trail shows the whole failure ladder.

## Reliability metrics after these four runs

`metrics.json`, from `GET /api/orchestration/metrics`:

- 4 total runs, 3 completed, 1 failed (the injected failure) → success rate 0.75
- 6 total retries (1.5 per run), 2 total rollbacks (0.5 per run)
- MTTR 100.5 ms, average end-to-end latency 247.75 ms

## Reproduce it

```bash
./mvnw spring-boot:run
curl -X POST "localhost:8080/api/orchestration/scenarios/greenfield/run?autoApprove=true"
curl -X POST localhost:8080/api/orchestration/scenarios/brownfield/run
# note the runId; it pauses at WAITING_APPROVAL — approve to continue (twice)
curl -X POST localhost:8080/api/orchestration/runs/<runId>/approve
curl -X POST "localhost:8080/api/orchestration/scenarios/ambiguous/run?autoApprove=true"
curl -X POST "localhost:8080/api/orchestration/scenarios/greenfield/run?autoApprove=true&failAt=release-readiness"
curl localhost:8080/api/orchestration/metrics
```

Run IDs and latencies will differ; statuses, node outcomes, retry/rollback
counts, and approval pauses should match.
