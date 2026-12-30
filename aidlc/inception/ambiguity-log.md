# AI-DLC Inception — Ambiguity Log

| # | Ambiguity | Assumption adopted | Rationale / reversibility |
|---|---|---|---|
| 1 | Must agents be live LLM calls? | No. Deterministic executors behind an `AgentExecutor` interface; LLM adapter stub. | Runnable/testable offline, reproducible governance. Reversible: swap the executor implementation. |
| 2 | How deep should analytics go? | Click count + last accessed per link. | Counts/timestamps prove the pipeline; geo/device breakdown is future work. |
| 3 | Auth/accounts for link owners? | Out of scope; rate limiting + reserved aliases guard abuse. | Timebox; guardrail hooks already in place. |
| 4 | Redirect semantics: 301 or 302? | 302. | 301 would be browser-cached, bypassing analytics and disable/expiry. |
| 5 | Disabled/expired link response? | 410 Gone; unknown code 404. | Truthful semantics: the link existed. |
| 6 | Delete = hard or soft? | Soft-disable. | Preserves analytics; codes never silently reused. |
| 7 | Where do approvals happen? | REST endpoints; run pauses in `WAITING_APPROVAL`. Timeout fails closed (safe-stop). | Simple, inspectable; silence is not consent in change control. |
| 8 | Persistence for runs/audit? | In-memory for the prototype, documented as a limitation. | Production path is an append-only store; stated openly. |
| 9 | "Make links smarter" (scenario 3) | Clarification stage → assumptions → normalized requirement → human sign-off before design. | The scenario exists to prove ambiguity is surfaced, not guessed. |
