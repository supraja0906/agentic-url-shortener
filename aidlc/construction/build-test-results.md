# AI-DLC Construction — Build and Test Results

Clean run recorded at the end of Construction, before the Operations gate.

## Commands

```bash
./mvnw test        # full suite (Windows: .\mvnw.cmd test)
./mvnw package     # executable jar
java -jar target/agentic-url-shortener-1.0.0.jar
```

## Test results

31 tests, 0 failures, 0 errors:

| Suite | Tests | Covers |
|---|---|---|
| `PipelineEngineTest` | 11 | DAG order + parallel join, cycle/unknown-dependency rejection, retry/backoff/recovery, fallback, rollback order, approval rejection, policy gates (secrets, coverage floor), safe-stop/resume, re-plan invalidation, metrics |
| `ScenarioIntegrationTest` | 6 | Greenfield end-to-end with retry + approvals, brownfield approval pause/resume + impact analysis, ambiguous clarification + lineage, injected-failure rollback, metrics endpoint, unknown scenario |
| `LinkApiIntegrationTest` | 10 | Create/redirect, async click analytics, custom alias + duplicate 409, invalid URL/reserved/bad alias, past expiry, expired 410, unknown 404, soft-disable + cache eviction, idempotency replay, health |
| `CodeGeneratorTest` | 2 | Code format and uniqueness |
| `ConcurrentAliasTest` | 1 | 10 threads race one alias: exactly one wins, rest conflict |
| `RateLimitTest` | 1 | Create rate limiting returns 429 past the limit |

## Smoke test (app booted, H2 default)

- `GET /actuator/health` → `UP`
- `POST /api/links {"longUrl":"https://example.com/promo","alias":"promo"}` → 201
- `GET /promo` → `302 -> https://example.com/promo`
- `GET /api/links/promo/stats` → `clickCount: 1`
- `POST /api/orchestration/scenarios/greenfield/run?autoApprove=true` →
  `COMPLETED`, all 7 nodes `SUCCEEDED`, 1 retry (simulated transient failure),
  MTTR recorded
- `GET /api/orchestration/metrics` → success rate, retries, rollbacks, MTTR, latency
