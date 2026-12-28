# Plop × Hermes Integration (Framework Desktop)

This folder connects **Hermes Agent** on your Framework desktop to **Plop** on Start9 using the **Wake-and-Claim** protocol and **separate scoped keys** per app.

- **Plop holds zero downstream keys.** Hermes holds its own Plop `worker` key, its own FiatLife `draft` key, and its own CypherLog `draft` key.
- **Content-free wake webhooks:** Plop signs `POST http://<desktop>:8644/webhooks/plop` using `X-Webhook-Timestamp` and bare lowercase hex `X-Webhook-Signature-V2` (matching Hermes's `gateway/platforms/webhook.py`). Payloads carry only `event`, `event_type`, `job_id`, `tag_slug`, `household_slug`, and `created_utc` — never notes, instructions, or file bytes.
- **Offline-safe catch-up:** If your desktop is asleep, Plop records `offline (...)` on the webhook and keeps jobs `waiting`. Hermes drains the backlog in FIFO order via its 5-minute `plop-worker` cron job once awake.

## Quick Setup

1. **Mint separate tokens (never reuse one key across apps):**
   - **Plop:** Mint an `mcp` token with `["read", "draft"]` scopes and create an `agent_policies` row with `mode: "worker"` and `allowed_tag_ids: ["*"]`.
   - **FiatLife:** Mint an `mcp` token with `["read", "draft"]` scopes.
   - **CypherLog:** Mint an `mcp` token with `["read", "draft"]` scopes.
2. **Allow Start9 to reach your desktop webhook port:**
   - Add `<framework-ip>:8644` (or Tailscale/WireGuard host) to `PLOP_OUTBOUND_ALLOW` in Plop's Start9 config.
3. **Install skills & config on the Framework desktop:**
   ```bash
   ./agents/hermes/install.sh
   ```
   - Populate `~/.hermes/.env` from [`env.example`](env.example).
   - Merge [`config.snippet.yaml`](config.snippet.yaml) into `~/.hermes/config.yaml`.
4. **Add the fallback cron sweep:**
   ```bash
   hermes cron add --name plop-worker --schedule "*/5 * * * *" \
     --skills plop-worker,fiatlife-paycheck,cypherlog-warranty \
     --prompt "Follow the plop-worker skill to drain any waiting jobs in Plop."
   ```
5. **Register the wake webhook & test it:**
   - Restart Hermes so it discovers `mcp_plop_*`, `mcp_fiatlife_*`, `mcp_cypherlog_*`, and starts listening on `:8644`.
   - In Plop (`POST /api/v1/households/{slug}/agents/webhooks`), point the webhook URL at `http://<framework-ip>:8644/webhooks/plop` with the exact `PLOP_WEBHOOK_SECRET` from `~/.hermes/.env`.
   - Run **Test Ping** (`POST .../agents/webhooks/{id}/ping`). Hermes verifies the V2 signature and returns `200 {"status":"ignored","event":"ping"}` (zero LLM spend).

## Skills Included

- [`skills/plop-worker/`](skills/plop-worker/SKILL.md) — FIFO drain loop, trusted-vs-untrusted boundary, `plop_fetch.py`, and `plop_upload_drop.py`.
- [`skills/fiatlife-paycheck/`](skills/fiatlife-paycheck/SKILL.md) — Paystub extraction (`FL §2.21`), cent-exact math check, `attach_paystub.py`, and `needs_review` handoff to `/paychecks/review`.
- [`skills/cypherlog-warranty/`](skills/cypherlog-warranty/SKILL.md) — Item lookup, `item` + `warranty` drafts (`CL §2.4`, `§2.10`, `§5`), optional summary drop, and `needs_review` handoff to `/drafts`.
