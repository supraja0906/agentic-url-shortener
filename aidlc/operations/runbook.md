# AI-DLC Operations — Runbook

## Deployment readiness

- Build: `./mvnw test` (full suite) then `./mvnw package`.
- Run: `java -jar target/agentic-url-shortener-1.0.0.jar` (H2 default), or with
  `--spring.profiles.active=postgres` after `docker compose up -d`.
- Config: `server.port`, `app.base-url`, `app.rate-limit.max-requests-per-minute`,
  `app.orchestration.retry-backoff-base-ms`,
  `app.orchestration.approval-timeout-seconds` (see `application.yml`).

## Observability

- Health: `GET /actuator/health` (details shown).
- Orchestration: per-run audit trail (`/api/orchestration/runs/{id}/audit`),
  artifacts, decision lineage, and aggregate reliability metrics
  (`/api/orchestration/metrics`): success rate, retry/rollback frequency, MTTR,
  end-to-end latency.
- Logs: async click-recording failures are logged as warnings with the link code;
  redirects are never failed by analytics.

## Common operations

- A run is stuck in `WAITING_APPROVAL`: approve or reject it
  (`POST /runs/{id}/approve|reject`), or safe-stop it. It will also safe-stop on
  its own at the approval timeout (fail closed).
- A run failed: read its audit trail; compensations have already rolled back
  completed stages. Fix the cause, then re-plan from the failed node or start a
  new run.
- Upstream output changed: `POST /runs/{id}/replan?changedNode=<id>` re-executes
  that node and everything downstream, preserving lineage.
- Abuse on link creation: lower `app.rate-limit.max-requests-per-minute`; disable
  individual links with `DELETE /api/links/{code}`.

## Release checklist

- [ ] Full test suite green from a clean checkout
- [ ] App boots; health endpoint UP
- [ ] Create/redirect/stats/disable smoke-tested
- [ ] All three scenarios run; one failure-injection rollback observed
- [ ] Metrics endpoint responding
- [ ] Docs updated (README, architecture, scenarios, engineering summary)
- [ ] Human approval recorded at the release gate
