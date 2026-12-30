# Plop on StartOS

A self-hosted two-way airlock and dispatch tray between you and your AI agents. Plop stores zero keys to FiatLife, CypherLog, email, or cloud drives.

New to setting up apps on StartOS? Follow [Get started](https://scrappletown.com/get-started/) first.

## First-time setup

1. Before starting Plop, run **Create First Account** (StartOS prompts for it on a fresh install) and choose a username and household name (for example `Home`). Leave the npub field empty unless you already use Nostr.
2. StartOS makes a password and shows both your username and password. Save both in your password manager now, in an entry named **Plop**. **The password is shown only once.**
3. Start Plop, open the **Web UI** at an address that begins with `https://`, and sign in with the saved username and password.
4. Add your first tag.
5. Make a StartOS backup: open **System**, then **Backups**, and choose **Create**.
6. Connect your phone: first [trust your server's certificate and set up StartTunnel](https://scrappletown.com/start9/). Then open Plop in StartOS, choose **Interfaces**, and click **QR** next to the `https://` address marked **Private** under your StartTunnel gateway (or the `.local` one if you only use it at home). Scan that code in the Plop app (**Scan the code**) and sign in with the saved username and password. Note: StartTunnel's WireGuard code is different — scan that one in the WireGuard app once per phone.

**Locked out?** Stop Plop, run **Reset an Account**, start it again and open the link it gives you within 24 hours. Your records stay as they are.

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
