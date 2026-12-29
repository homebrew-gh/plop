# Plop Server Schema (v0)

Canonical server specification for **Plop** (`homebrew-gh/plop`), built on `homebrew-server` (`rev 64cb98110de5282fa79a1f1c860c26361d83ae23`).

Plop is a self-hosted two-way airlock and dispatch tray between humans (Android / Web) and AI agents (Hermes on a Framework desktop, plus optional cloud agents like Gemini in isolated `drop_only` mode). It holds **zero credentials** for downstream apps (FiatLife, CypherLog, cloud drives, or email).

## 1. Record Types (`records`)

All three record tables contain `homebrew-server`'s common columns (`id`, `household_id`, `owner_user_id`, `visibility`, `version`, `change_seq`, `created_utc`, `updated_utc`, `deleted_utc`, `created_by`, `updated_by`, `external_id`, `extensions_json`) plus `creator_user_id`, and all three default to `private` via `RecordType::private_by_default()`. All three carry the standard indexes (`idx_<table>_external_id`, `idx_<table>_change_seq`, `idx_<table>_list`).

### 1.1 `tag` (`plop:tag:<id>`, route `/tags`, SQLite table `tags`)

Human-only saved playbooks. Generic crate write routes and drafts are closed via `only_operations(&[Write::Create, Write::Edit, Write::Delete])`; Plop exposes human-only `POST /tags`, `PATCH /tags/{id}`, `DELETE /tags/{id}`, and `POST /tags/{id}/restore` (all reject `caller.is_agent()` with `403`).

| Column | Type | Notes |
|---|---|---|
| `slug` | `TEXT NOT NULL` | `[a-z0-9-]{1,40}`, unique per `(household_id, owner_user_id)` among active rows |
| `name` | `TEXT NOT NULL` | Display label (≤ 60 chars) |
| `icon` | `TEXT NOT NULL DEFAULT 'tag'` | Icon key `[a-z0-9_-]{1,40}` |
| `color` | `TEXT NOT NULL DEFAULT 'slate'` | Semantic color key `[a-z0-9_-]{1,24}` |
| `instructions` | `TEXT NOT NULL DEFAULT ''` | Markdown playbook instructions sent to agents (≤ 16,000 chars) |
| `notes` | `TEXT NOT NULL DEFAULT ''` | Personal human notes (≤ 4,000 chars) — **never** sent to agents, indexed in `search_text`, or copied to jobs |
| `default_visibility` | `TEXT NOT NULL DEFAULT 'private'` | `'private'` \| `'household'` |
| `target_app` | `TEXT` | Optional display hint (`[a-z0-9_-]{1,40}`) |
| `skill_hint` | `TEXT` | Optional Hermes skill slug (`[a-z0-9/_-]{1,80}`) |
| `expects_review` | `INTEGER NOT NULL DEFAULT 0` | `1` hints agent should complete as `needs_review` |
| `auto_expire_days` | `INTEGER` | `NULL` = manual cleanup; else `1..=3650` days after `done` |
| `pinned` | `INTEGER NOT NULL DEFAULT 0` | `1` = shown first on Share Sheet |
| `sort_order` | `INTEGER NOT NULL DEFAULT 100` | Display order (`0..=10000`) |

### 1.2 `job` (`plop:job:<id>`, route `/jobs`, SQLite table `work_items`)

> **Why `work_items`?** `homebrew-server` owns an internal SQLite table named `jobs` for its background job queue. Plop backs `RecordType::new("job", "jobs", "work_items", ...)` with `work_items` so HTTP routes remain `/households/{slug}/jobs` and refs remain `plop:job:<id>`.

Zero-file note-only jobs are allowed (D5).

| Column | Type | Notes |
|---|---|---|
| `tag_id` | `TEXT` | Nullable masked `Kind::Ref("tag")` → `tags(id)` (immutable after create) |
| `tag_slug_snapshot` | `TEXT` | Derived from tag on create |
| `instructions_snapshot` | `TEXT NOT NULL DEFAULT ''` | Derived from `tags.instructions` on create (`tags.notes` is never copied) |
| `skill_hint_snapshot` | `TEXT` | Derived from `tags.skill_hint` on create |
| `note` | `TEXT NOT NULL DEFAULT ''` | Human freeform note (≤ 20,000 chars) |
| `status` | `TEXT NOT NULL DEFAULT 'waiting'` | `'waiting'` \| `'running'` \| `'needs_review'` \| `'done'` \| `'failed'` \| `'cancelled'` (derived) |
| `claimed_by_token_id` | `TEXT` | Nullable `auth_tokens(id)` of claiming worker (derived) |
| `claimed_by_label` | `TEXT` | Display label snapshot (derived) |
| `lease_token` | `TEXT` | Opaque per-claim nonce (derived; **always** stripped from generic reads) |
| `lease_expires_utc` | `TEXT` | Default +10 min from claim, renewable via heartbeat (derived) |
| `attempts` | `INTEGER NOT NULL DEFAULT 0` | Incremented on each claim (derived) |
| `max_attempts` | `INTEGER NOT NULL DEFAULT 3` | Auto-requeue limit (`1..=10`) |
| `result_summary` | `TEXT` | Agent summary (≤ 4,000 chars, derived) |
| `error_message` | `TEXT` | Safe failure text (≤ 2,000 chars, derived) |
| `target_app` | `TEXT` | Optional target app slug (derived) |
| `target_ref` | `TEXT` | Optional suite ref (derived) |
| `target_path` | `TEXT` | Optional relative path starting with `/` (no scheme, host, `//`, `\`, or controls — D4 Option A, derived) |
| `completed_utc` | `TEXT` | Set on terminal/review transition (derived) |
| `reviewed_utc` | `TEXT` | Set when human presses Mark Done (derived) |
| `expires_utc` | `TEXT` | Set from tag's `auto_expire_days` on `done` (derived) |

Generic `read_extras_for` strips `lease_token` and attaches `files` (from `job_files`) and visible non-deleted `output_drops` (where `drops.source_job_id = job.id`).

### 1.3 `drop` (`plop:drop:<id>`, route `/drops`, SQLite table `drops`)

Documents left by agents for humans to View, Download, Keep, or Delete. Generic create/edit routes and drafts are closed via `only_operations(&[Write::Create, Write::Edit])`; creation goes through `POST /drops/agent` and state transitions through `keep`/`unkeep`.

| Column | Type | Notes |
|---|---|---|
| `title` | `TEXT NOT NULL` | ≤ 200 chars |
| `summary` | `TEXT NOT NULL DEFAULT ''` | ≤ 2,000 chars |
| `source_job_id` | `TEXT` | Nullable masked `Kind::Ref("job")` → `work_items(id)` |
| `source_agent_token_id` | `TEXT` | `auth_tokens(id)` provenance (derived) |
| `source_agent_label` | `TEXT NOT NULL DEFAULT ''` | Token label snapshot (derived) |
| `source_agent_mode` | `TEXT NOT NULL DEFAULT 'worker'` | `'worker'` \| `'drop_only'` (derived) |
| `state` | `TEXT NOT NULL DEFAULT 'new'` | `'new'` \| `'kept'` (derived) |
| `kept_utc` | `TEXT` | Set on `keep`, cleared on `unkeep` (derived) |
| `expires_utc` | `TEXT` | Optional TTL for `new` unkept drops (`PLOP_UNKEPT_DROP_EXPIRE_DAYS`); always `NULL` on `kept` |

## 2. Side Tables

- **`job_files`**: `(id, job_id REFERENCES work_items(id) ON DELETE CASCADE, sha256, name, display_mime, bytes, sort_order, created_utc)`
- **`drop_files`**: `(id, drop_id REFERENCES drops(id) ON DELETE CASCADE, sha256, name, display_mime, bytes, sort_order, created_utc)`
- **`agent_policies`**: `(token_id PRIMARY KEY REFERENCES auth_tokens(id) ON DELETE CASCADE, household_id REFERENCES households(id) ON DELETE CASCADE, mode IN ('worker','drop_only'), allowed_tag_ids_json, last_seen_utc, created_utc, updated_utc)`
  - `mode = 'drop_only'` automatically strips `read` and `write` from `auth_tokens.scopes_json` (leaving `["draft"]`).
  - `mode = 'worker'` with a restricted tag allowlist (`!= ["*"]`) also narrows `auth_tokens.scopes_json` to `["draft"]` so generic crate read routes cannot bypass tag filtering.
  - `mode = 'worker'` with `["*"]` keeps `["read", "draft"]`.
- **`agent_webhooks`**: `(id, household_id, owner_user_id, agent_token_id, credential_id REFERENCES credentials(id) ON DELETE CASCADE, label, url, enabled, last_ping_utc, last_status, created_utc, updated_utc)`
  - HMAC secrets are stored exclusively in `homebrew-server`'s `credentials` table (`kind = 'plop_webhook'`) via `secrets::store_user_credential` / `open_user_credential` so key rotation, export exclusion, and former-member lock-out are inherited automatically.

Both `job_files` and `drop_files` are registered in `App::file_refs`, enforce the 64 MiB `homebrew-server::files::MAX_BYTES` limit (D6), store sanitized `display_mime` (`text/markdown`, `text/csv`, `text/plain`, `application/json`, or magic-byte detected types — never `text/html` or `image/svg+xml`), and serve bytes via `files::respond` with `X-Content-Type-Options: nosniff`, `Content-Security-Policy: sandbox; default-src 'none'`, and `Cache-Control: private, ...` (`?download=1` forces `Content-Disposition: attachment`).

## 3. HTTP Routes (under `/api/v1`)

See `docs/openapi.json` (verified by `openapi_drift`) for the full machine-readable route list.

### Human Routes
- `POST /households/{slug}/tags`, `PATCH/DELETE /households/{slug}/tags/{id}`, `POST /households/{slug}/tags/{id}/restore` (`Token(Write)`, rejects agents `403`)
- Generic crate `GET /tags`, `GET /tags/{id}`, `GET/POST /jobs`, `GET/PATCH/DELETE /jobs/{id}`, `POST /jobs/{id}/restore`, `GET /drops`, `GET/DELETE /drops/{id}`, `POST /drops/{id}/restore`
- `POST /households/{slug}/jobs/{id}/files` (`Token(Write)`, binary ≤ 64 MiB, rejects agents `403`)
- `GET /households/{slug}/jobs/{id}/files/{file_id}` (`Token(Read)`, policy + visibility checked)
- `POST /households/{slug}/jobs/{id}/retry`, `.../review-done`, `.../cancel` (`Token(Write)`, rejects agents `403`)
- `POST /households/{slug}/drops/{id}/keep`, `.../unkeep` (`Token(Write)`, rejects agents `403`)
- `GET /households/{slug}/drops/{id}/files/{file_id}` (`Token(Read)`, policy + visibility checked)
- `GET/POST /households/{slug}/agents/policies`, `PATCH/DELETE /households/{slug}/agents/policies/{token_id}` (`Session`)
- `GET/POST /households/{slug}/agents/webhooks`, `PATCH/DELETE /households/{slug}/agents/webhooks/{id}`, `POST .../ping` (`Session`; `auth::step_up` on create/patch/delete)
- `GET /transcribe/status` (`Token(Read)`, returns `{ "enabled": bool }`)
- `POST /transcribe` (`Token(Write)`, binary ≤ 10 MiB, rejects agents `403`; `404` when `PLOP_TRANSCRIBE_URL` is unset; forwards in memory, never stores audio — D7)

### Agent Routes (`Token(Scope::Draft)`)
- `GET /households/{slug}/agent/tags` (`worker`, omits `notes`)
- `GET /households/{slug}/jobs/waiting` (`worker`, FIFO, no `lease_token`, no bytes)
- `POST /households/{slug}/jobs/{id}/claim` (`worker`, atomic lease + separated `trusted_tag_instructions` / `untrusted_attachments`)
- `POST /households/{slug}/jobs/{id}/heartbeat` (`worker`, fenced by `lease_token`)
- `POST /households/{slug}/jobs/{id}/complete` (`worker`, fenced by `lease_token`, validates `target_path`, emits content-free notification)
- `GET /households/{slug}/agent/jobs/{id}/files/{file_id}` (`worker`, raw bytes)
- `GET /households/{slug}/agent/jobs/{id}/files/{file_id}/info` (`worker`, JSON metadata + `download_path` for MCP)
- `POST /households/{slug}/drops/agent` (`worker` or `drop_only`; refuses `source_job_id` for `drop_only`)
- `POST /households/{slug}/drops/{id}/files` (`worker` or `drop_only`, own drop only, binary ≤ 64 MiB)

## 4. Wake-and-Claim & Notifications

- **Wake webhook (`wake_agent`):** Enqueued on job creation and retry. Sends signed content-free JSON (`event`, `event_type`, `job_id`, `tag_slug`, `household_slug`, `created_utc`) with `X-Webhook-Timestamp` and bare lowercase hex `X-Webhook-Signature-V2` (RFC 2104 HMAC-SHA256 over `<ts>.<body>`, matching Hermes's `webhook.py`). Outbound URLs pass `url_allowed_admin` (including literal IP checks against `outbound::ip_allowed` and `PLOP_OUTBOUND_ALLOW`). Offline targets record `"offline (...)"` on `agent_webhooks.last_status` and never fail the Plop job.
- **Background jobs & scheduler:**
  - `lease_sweep` (every minute): requeues expired leases when `attempts < max_attempts`, else marks `failed` and emits `job_failed`.
  - `expire_cleanup` (hourly): soft-deletes `done` jobs and `new` drops past `expires_utc`; never touches `kept` drops.
- **Notifications (`notify`):** Registered events `job_needs_review`, `job_failed`, `job_done`, `agent_drop_received`. Messages are fixed generic strings (content-free by invariant).

## 5. MCP Tools (`/mcp` & stdio)

> `homebrew-server` registers `POST /mcp` at `Access::Token(Scope::Read)`. Wildcard `worker` tokens (`["read", "draft"]`, e.g., Hermes) can use both `/mcp` and Plop's HTTP routes, while `drop_only` and tag-restricted `worker` tokens (`["draft"]`) call Plop's HTTP routes directly — guaranteeing zero exposure to generic MCP read tools.

In addition to `homebrew-server`'s 6 common tools:
1. `list_tags` → `GET /api/v1/households/{household}/agent/tags`
2. `list_waiting_jobs` → `GET /api/v1/households/{household}/jobs/waiting`
3. `claim_job` → `POST /api/v1/households/{household}/jobs/{job_id}/claim`
4. `heartbeat_job` → `POST /api/v1/households/{household}/jobs/{job_id}/heartbeat`
5. `complete_job` → `POST /api/v1/households/{household}/jobs/{job_id}/complete`
6. `get_job_file_url` → `GET /api/v1/households/{household}/agent/jobs/{job_id}/files/{file_id}/info`
7. `drop_document` → `POST /api/v1/households/{household}/drops/agent`
