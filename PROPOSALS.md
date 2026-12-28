# Plop Design Decisions & `homebrew-server` Proposals

## Confirmed Decisions (D1–D7, 28 Dec 2026)

| # | Decision | Choice |
|---|---|---|
| **D1** | Android client stack | Native Kotlin + Jetpack Compose (matching FiatLife) |
| **D2** | Auto-cleanup defaults | Manual by default; opt-in per-tag TTL (`auto_expire_days`) after `done` and optional TTL for unkept (`new`) drops (`PLOP_UNKEPT_DROP_EXPIRE_DAYS`); `kept` drops never auto-expire |
| **D3** | Multi-agent isolation | Ship `agent_policies` (`worker` / `drop_only` + `allowed_tag_ids`) in v0/M1 |
| **D4** | Target-app review links | **Option A:** agents return `target_app` + relative `target_path` + `target_ref`; clients resolve saved Start9 base URLs or native Android apps; Plop stays zero-key |
| **D5** | Zero-file note-only jobs | Allowed in v0 |
| **D6** | File size cap | 64 MiB per file (`homebrew-server` default) |
| **D7** | Voice dictation | Bundled on-device `whisper.cpp` in Android APK (M4); Start9 server stays model-free with optional human-only `POST /api/v1/transcribe` proxy when `PLOP_TRANSCRIBE_URL` is configured |

## `homebrew-server` Proposals (PL1–PL3) — Resolved Without a Fork

Plop pins `homebrew-server` at `64cb98110de5282fa79a1f1c860c26361d83ae23` and satisfies PL1–PL3 cleanly inside the app crate with zero changes required to `homebrew-server`:

- **PL1 (Narrow `Scope::Draft` routes + `agent_policies`):** Plop registers all agent mutation routes (`claim`, `heartbeat`, `complete`, `drops/agent`, `drops/{id}/files`) plus policy-scoped agent read helpers (`agent/tags`, `jobs/waiting`, `agent/jobs/{id}/files/{file_id}(/info)`) under `Access::Token(Scope::Draft)`. The crate's DB `CHECK` forbidding `write` on `mcp` tokens remains completely untouched. Assigning `drop_only` or a restricted tag allowlist narrows `auth_tokens.scopes_json` to `["draft"]` atomically so generic crate `GET` routes cannot bypass policy checks. Because `homebrew-server` registers `POST /mcp` at `Access::Token(Scope::Read)`, wildcard `worker` tokens (`["read", "draft"]`) use `/mcp` or HTTP, while `drop_only` and tag-restricted workers (`["draft"]`) call Plop's HTTP routes directly (zero exposure to generic MCP read tools).
- **PL2 (Safe text preview metadata):** `job_files` and `drop_files` store a sanitized `display_mime` (`text/markdown`, `text/csv`, `text/plain`, `application/json`, or magic-byte detected types — never `text/html` or `image/svg+xml`) strictly for client preview rendering, while bytes continue to be stored and served through `homebrew_server::files::store` and `files::respond` with `nosniff`, `sandbox` CSP, and `private` caching.
- **PL3 (HMAC-SHA256 wake webhook signing + literal IP SSRF check):** `server/src/webhooks.rs` implements RFC 2104 HMAC-SHA256 using `sha2::Sha256` (verified against RFC 4231 vectors) and stores webhook secrets in `homebrew-server`'s `credentials` table (`kind = 'plop_webhook'`) for automatic key rotation. Because `reqwest` skips custom DNS resolvers for literal IP URLs, `server/src/net.rs` checks literal IPv4/IPv6 hosts directly against `outbound::ip_allowed` and `PLOP_OUTBOUND_ALLOW` before calling `s.outbound.client(false)`.
