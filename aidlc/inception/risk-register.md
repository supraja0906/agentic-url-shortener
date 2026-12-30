# AI-DLC Inception — Risk Register

| Risk | Impact | Mitigation |
|---|---|---|
| Scope creep across two systems (product + orchestrator) | Neither finished well | Units sequenced with gates; analytics/auth explicitly scoped out |
| Orchestration becomes decorative (not actually governing) | Core assignment value lost | Engine behavior unit-tested; scenarios runnable with failure injection |
| Live-LLM dependency blocks reviewer run | Repo doesn't run | Deterministic executors; LLM behind interface stub; no API key |
| Alias races create duplicates or 500s | Data integrity | DB unique constraint as arbiter; concurrency test |
| Approval flow deadlocks a run | Hung demo | Approval timeout fails closed to safe-stop; resume supported |
| Cache serves disabled/expired links | Correctness/trust | Evict on disable; expiry checked per request |
| Analytics slows or breaks redirects | Hot-path reliability | Async recording; atomic increment; failures logged, not propagated |
| H2/Postgres behavioral drift | Production surprise | Postgres profile + compose provided; standard JPA only |
