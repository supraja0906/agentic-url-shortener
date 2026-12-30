# AI-DLC Construction — Design Decisions

## Unit 1: URL shortener

- Random Base62 codes (7 chars) instead of sequential ids: no volume/order leakage,
  not enumerable; collisions retry against the unique constraint.
- The database unique constraint is the arbiter for alias races; service checks turn
  the common cases into clean 409s, the constraint guarantees correctness.
- 302 redirect, not 301: analytics and disable/expiry must stay effective.
- Cache-aside on the redirect path, evict on disable, expiry checked per request.
- Async click recording with atomic increment: redirect never waits on analytics,
  concurrent clicks never lose updates.
- Soft-disable preserves analytics and prevents code reuse.
- Idempotency-Key on create; replay returns the original with 200.
- Fixed-window per-IP rate limiting on create; structured errors everywhere.

## Unit 2: Orchestration engine

- Explicit DAG, validated at definition time (cycles/unknown deps rejected early).
- Governance attached to nodes: dependencies, entry/exit policy gates, approval
  checkpoint, bounded retries, fallback, compensation.
- Parallel fan-out with implicit join: downstream nodes become ready only when all
  dependencies succeeded.
- Failure order: retry with backoff → fallback → rollback in reverse completion
  order → safe-stop available at any point, resumable.
- Approvals fail closed: timeout or safe-stop halts the run; silence is not consent.
- Append-only audit with gapless sequence; decisions record parent lineage.
- Re-planning invalidates a changed node plus transitive downstream only.
- Deterministic executors behind `AgentExecutor`; LLM is a replaceable port.

## Unit 3: Scenarios

- Same DAG shape for all three scenarios; scenario differences live in context,
  artifacts, and approval points — proving the engine generalizes.
- Brownfield: impact-analysis artifact + schema approval + change-control policy
  double-gate. Ambiguous: clarification stage + assumption sign-off before design.
- Simulated transient failure in implementation makes retry/recovery/MTTR visible
  in every demo audit trail; `failAt` injection demonstrates fallback and rollback.
