# AI-DLC Inception — User Stories

## Link creator / clicker

- As a creator, I can shorten a URL and get a short code, optionally choosing a
  custom alias and an expiry, so links are shareable and time-bounded.
- As a creator retrying a failed request, my idempotency key prevents duplicate
  links.
- As a clicker, a short link redirects me in one hop; disabled or expired links
  tell me clearly (410) instead of failing mysteriously.
- As a creator, I can see click counts and last-accessed time, and disable a link
  immediately when needed.

## Engineering operator (human overseer)

- As an overseer, I can start a governed SDLC run for a requirement and watch
  stages execute in dependency order, with independent stages in parallel.
- As an overseer, high-impact actions (schema change, public API change, release)
  pause for my approval; my rejection rolls back completed work.
- As an overseer, I can safe-stop a run and resume it, and re-plan downstream
  stages when an upstream output changes, without losing audit lineage.
- As an overseer, every decision, approval, retry, and rollback is in an audit log
  I can inspect, and reliability metrics tell me whether autonomy is working.

## Reviewer

- As a reviewer, I can run everything with one command, no API key, and exercise
  the three scenarios (greenfield, brownfield, ambiguous) over REST, including
  failure injection.
