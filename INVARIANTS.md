# Plop Invariants

Every invariant below is enforced in server code and verified by `cargo test`.

## Crate Invariants (`homebrew-server`)

All crate invariants (B1–B19) apply unchanged, verified directly in Plop's test suite:
- Route classification & auth boundaries: `test_route_class_sweep` (`homebrew_server::testkit::route_class_sweep`)
- Hidden-equals-missing across all per-record routes: `test_hidden_equals_missing_sweep` (`homebrew_server::testkit::hidden_equals_missing_sweep`)
- OpenAPI route parity & drift detection: `TestOpenAPIMatchesRoutes` (`docs/openapi.json`)

## Plop Invariants (P1–P10)

| # | Invariant | Verified by |
|---|---|---|
| **P1** | **Human-only tag authoring & private notes.** No `api`, `mcp`, or `peer_app` token may create, edit, soft-delete, hard-delete, restore, or draft a `tag`. `tags.notes` is stripped for all agents on every route, feed, search, card, and MCP tool, and is never copied to `work_items`. Paired `device` tokens and human sessions remain allowed. | `test_p1_human_only_tags_and_private_notes` |
| **P2** | **Cloud-agent `drop_only` isolation.** Assigning `mode = 'drop_only'` strips `read` and `write` from `auth_tokens.scopes_json` (leaving `["draft"]`) in the same SQLite transaction. Generic crate `GET` routes return `403`, Plop agent read/claim routes return `404`, and `POST /drops/agent` refuses `source_job_id` with `404`. | `test_p2_drop_only_isolation` |
| **P3** | **Worker tag allowlist isolation.** Workers whose `allowed_tag_ids` is not `["*"]` also have `scopes_json` narrowed to `["draft"]` (preventing generic crate read bypasses) and can only list, claim, fetch files for, and complete jobs whose `tag_id` is in their allowlist. Disallowed jobs return `404` (hidden-equals-missing). | `test_p3_p4_worker_tag_allowlist_and_default_deny` |
| **P4** | **Default-deny agent policy.** An agent token without an `agent_policies` row in the household is refused (`404`) by every Plop agent route (`agent/tags`, `jobs/waiting`, `claim`, `heartbeat`, `complete`, `agent/jobs/.../files`, `drops/agent`, `drops/{id}/files`). | `test_p3_p4_worker_tag_allowlist_and_default_deny` |
| **P5** | **Atomic claim & lease fencing.** At most one worker succeeds when claiming a `waiting` job. `lease_token` is never returned by `GET /jobs`, `GET /jobs/{id}`, `/records/{ref}`, or `/changes`. Wrong or stale `lease_token` fails `heartbeat` and `complete` with `409`. `lease_sweep` requeues expired leases below `max_attempts` and marks `failed` (with content-free notification) at `max_attempts`. | `test_p5_claim_lease_fencing_and_sweep` |
| **P6** | **Validated relative `target_path` & zero downstream keys.** `target_path` must start with `/`, must not start with `//`, and must not contain `://`, backslashes, or control characters. Plop stores zero credentials for FiatLife, CypherLog, email, or cloud drives. | `test_p6_target_path_validation` |
| **P7** | **Encrypted webhook secrets & SSRF protection.** Webhook HMAC secrets live in `credentials` (`kind = 'plop_webhook'`), are never returned by `GET /agents/webhooks`, require `auth::step_up` on create/patch/delete, sign with RFC 2104 HMAC-SHA256 (`X-Webhook-Timestamp` + bare lowercase hex `X-Webhook-Signature-V2`, plus `event_type`), and validate URLs with `url_allowed_admin` (including literal IP checks against `outbound::ip_allowed` and `PLOP_OUTBOUND_ALLOW`). | `test_p7_p8_webhooks_hmac_content_free_and_offline`, `test_m2_hermes_webhook_v2_wire_compat`, `rfc4231_hmac_vectors` |
| **P8** | **Content-free wake webhooks & notifications.** Neither `wake_agent` payloads nor notification messages (`job_needs_review`, `job_failed`, `job_done`, `agent_drop_received`) ever include notes, tag instructions, personal tag notes, filenames, or file bytes. Offline webhook targets update `last_status` to `"offline (...)"` and never fail the Plop job. | `test_p7_p8_webhooks_hmac_content_free_and_offline` |
| **P9** | **Human-only ephemeral transcription proxy.** `POST /api/v1/transcribe` returns `404` when `PLOP_TRANSCRIBE_URL` is unset, rejects agent tokens with `403`, caps audio at 10 MiB, forwards in memory via `Net`, and never writes audio to disk or SQLite. | `test_p9_transcribe_proxy` |
| **P10** | **Kept drops never auto-expire & safe file serving.** `expire_cleanup` soft-deletes eligible `done` jobs and `new` drops past `expires_utc`, never `kept` drops; `keep` clears `expires_utc`. Files serve with `X-Content-Type-Options: nosniff`, `Content-Security-Policy: sandbox; default-src 'none'`, and `Cache-Control: private, ...` up to 64 MiB. | `test_p10_expire_cleanup_files_and_mcp` |
