# Plop on StartOS

Plop is a self-hosted two-way airlock and dispatch tray between you and your AI agents. Plop stores zero keys to FiatLife, CypherLog, email, or cloud drives.

## First-time setup

1. Before starting Plop, open **Actions → Create First Account**.
2. Enter your username (for example `sam`) and household name (`Home`). Optionally paste your `npub` if you also want NIP-07 browser sign-in.
3. Save the generated one-time password — it is shown only once.
4. Start Plop and launch the **Web UI**.
5. Sign in with your username and password.

## Optional: Outbound wake webhooks, voice dictation & retention

Open **Actions → Configure Outbound & Voice**:

- **Allowed Outbound Hosts / IPs**: Comma-separated LAN/Tailscale hosts, IPs, or CIDRs that wake webhooks can reach (for example `192.168.1.42,100.64.0.0/10`).
- **Transcription Endpoint URL**: Optional OpenAI-compatible Whisper HTTP(S) URL for web voice dictation (D7). Its hostname is automatically added to the outbound allow-list. Leave blank to keep StartOS completely model-free.
- **Expire Unkept Drops After (days)**: Optional cleanup window for unkept agent drops (D2). Kept drops never auto-expire. `0` keeps manual cleanup.

## Connect Hermes or a drop-only agent

In the Web UI, open **Agents & Safety**:

1. Mint a scoped token (`worker` for Hermes, or `drop_only` for an isolated cloud agent like Gemini).
2. Copy the shown snippet into your agent environment.
3. Optionally register a wake webhook and click **Test Ping** after configuring **Allowed Outbound Hosts / IPs**.
4. Under **Review Link Base URLs (Option A)**, add the base URLs of downstream apps such as FiatLife and CypherLog so review links resolve directly in your browser.
