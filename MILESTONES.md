# Plop Milestones

- **M1 — Server Core (merged on `main`, PR #1):**
  - `tags`, `job` (`work_items`), `drop`, `job_files`, `drop_files`, `agent_policies`, `agent_webhooks`
  - Human-only tag authoring, `tags.notes` stripping, `drop_only` & tag-allowlist scope narrowing
  - Wake-and-Claim (`wake_agent`, `lease_sweep`, `expire_cleanup`), RFC 2104 HMAC-SHA256 webhooks with encrypted `credentials` storage
  - Optional human-only `POST /api/v1/transcribe` proxy (`PLOP_TRANSCRIBE_URL`)
  - 7 Plop MCP tools + `docs/openapi.json`
  - `route_class_sweep`, `hidden_equals_missing_sweep`, `openapi_drift`, and P1–P10 invariant tests
- **M2 — Hermes Skill & Integration (merged on `main`, PR #2):**
  - Hermes V2 webhook wire compatibility (bare lowercase hex `X-Webhook-Signature-V2` + `event_type` matching `gateway/platforms/webhook.py`)
  - Skills package: `plop-worker`, `fiatlife-paycheck` (`FL §2.21`), `cypherlog-warranty` (`CL §2.4`, `§2.10`, `§5`), stdlib-only helper scripts, `config.snippet.yaml`, `env.example`, `install.sh`
  - Isolated `drop_only` Python CLI (`agents/drop-only/plop_drop.py`) for cloud agents (e.g., Gemini)
  - Live loopback end-to-end integration suite (`server/tests/integration_m2.rs`) covering Hermes V2 webhooks, paycheck → FiatLife, warranty → CypherLog, `drop_only`, and offline catch-up
- **Brand Package — Pond Courier (merged on `main`, `36507a6`):**
  - `brand/BRAND.md`, `brand/tokens.css`, `brand/logo.svg`, `brand/logo-lockup.svg`, `brand/icon.svg`, `brand/favicon.svg`
- **M3 — Web UI & Start9 Package (merged on `main`, PR #4):**
  - React/TypeScript/Vite UI (`web/`) using Vanilla CSS with Pond Courier tokens (`brand/tokens.css`) and self-hosted Rubik / DM Sans / Space Mono fonts (`@fontsource/*`)
  - Views: Login (password + NIP-98), Queue + Quick Plop Bar + inspector, From Agents shelf, Tags & Playbooks with Inspect Agent Payload, and Agents & Safety (zero-key banner, token minting, wake webhooks with edit/pause, Option A `app_urls`, D7 voice status)
  - Server additions: `GET /api/v1/transcribe/status`, atomic pre-upload (`POST /files` → `POST /jobs`), verified `%PDF-` blob preview, live `/changes` polling, starter tags, and Account/Reset-Password/Accept-Invite views
  - StartOS 0.4 package (`packages/start9/`, `@start9labs/start-sdk` `1.5.2`) with `create-admin`, `choose-address`, `configure-network` (`PLOP_OUTBOUND_ALLOW`, optional `PLOP_TRANSCRIBE_URL`, optional `PLOP_UNKEPT_DROP_EXPIRE_DAYS`), `reclaim-account`, backup/restore hooks, and multi-stage / local-import image builds
- **M4 — Android App (`m4-android-app`, implemented for review):**
  - Native Kotlin + Jetpack Compose client (`android/`) with Pond Courier theme, translucent `SharePlopActivity` (`ACTION_SEND` / `ACTION_SEND_MULTIPLE`), Room offline outbox, and FIFO atomic `WorkManager` upload drain (`POST /files` → `POST /jobs`)
  - 4-tab UI (`Queue`, `From Agents`, `Tags`, `Safety`), live foreground `/changes` polling, inline waiting-job note edit, Option A `target_app`/`target_path` review links, and safe in-app viewer (Markdown AST without WebView, CSV table, JSON/text, images, verified `%PDF-` `PdfRenderer`, Save to Downloads, Share via `FileProvider`)
  - Bundled on-device `whisper.cpp` (`v1.9.6`) JNI library (`libplop_whisper.so`, `arm64-v8a` + `x86_64`) and uncompressed `ggml-base.en-q5_1.bin` asset for RAM-only voice dictation on notes and tag instructions, with optional server fallback
  - Unit tests (`PlopFormatTest`) and live loopback server integration test (`PlopServerClientTest`)

