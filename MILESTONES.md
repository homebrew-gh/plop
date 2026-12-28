# Plop Milestones

- **M1 — Server Core (`m1-server-core`, implemented for review):**
  - `tags`, `job` (`work_items`), `drop`, `job_files`, `drop_files`, `agent_policies`, `agent_webhooks`
  - Human-only tag authoring, `tags.notes` stripping, `drop_only` & tag-allowlist scope narrowing
  - Wake-and-Claim (`wake_agent`, `lease_sweep`, `expire_cleanup`), RFC 2104 HMAC-SHA256 webhooks with encrypted `credentials` storage
  - Optional human-only `POST /api/v1/transcribe` proxy (`PLOP_TRANSCRIBE_URL`)
  - 7 Plop MCP tools + `docs/openapi.json`
  - `route_class_sweep`, `hidden_equals_missing_sweep`, `openapi_drift`, and P1–P10 invariant tests
- **M2 — Hermes Skill & Integration Test:**
  - Wake webhook listener (`:8644`) + periodic cron fallback connected to Hermes on Framework desktop
  - End-to-end `#paycheck` → FiatLife draft, `#warranty` → CypherLog draft, and isolated `drop_only` Gemini drop test
- **M3 — Web UI & Start9 Package:**
  - React/TypeScript/Vite/Tailwind UI served by the Rust binary
  - `packages/start9` `.s9pk` with `PLOP_ALSO_URLS` and `PLOP_OUTBOUND_ALLOW`
- **M4 — Android App:**
  - Native Kotlin + Jetpack Compose Share Sheet overlay, offline `WorkManager` queue, change-feed sync
  - Inline sanitized Markdown/CSV/PDF/image reader + raw downloads
  - Bundled on-device `whisper.cpp` voice dictation for notes and tag instructions
