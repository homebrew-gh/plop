#![allow(non_snake_case)]

mod common;

use common::world;
use homebrew_server::testkit::{openapi_doc, openapi_drift};
use serde_json::{json, Value};

fn describe(method: &str, path: &str) -> String {
    let m = method.to_ascii_uppercase();
    let rest = path.strip_prefix("/api/v1").unwrap_or(path);
    let known: &[(&str, &str, &str)] = &[
        ("GET", "/health", "Health check and interop contract version"),
        ("GET", "/auth/me", "Current caller identity"),
        ("POST", "/auth/register", "Register the first admin account or accept an invitation"),
        ("POST", "/auth/login", "Sign in with username and password"),
        ("POST", "/auth/logout", "Sign out and clear the session cookie"),
        ("POST", "/auth/challenge", "Issue a one-time Nostr auth challenge"),
        ("POST", "/auth/nostr", "Sign in with a signed Nostr event"),
        ("POST", "/auth/verify", "Confirm a password or Nostr step-up"),
        ("POST", "/auth/password-reset/request", "Request a password reset email"),
        ("POST", "/auth/password-reset/confirm", "Finish a password reset"),
        ("GET", "/me/profile", "Current user profile"),
        ("PATCH", "/me/profile", "Update display name or email preferences"),
        ("POST", "/me/email/verify", "Verify a pending email address"),
        ("POST", "/me/password", "Change password (needs step-up)"),
        ("GET", "/me/keys", "Nostr signing keys on the account"),
        ("POST", "/me/keys", "Add a Nostr signing key"),
        ("DELETE", "/me/keys/{pubkey}", "Remove a Nostr signing key"),
        ("GET", "/me/sessions", "Active sign-in sessions"),
        ("DELETE", "/me/sessions/{id}", "Revoke a session"),
        ("GET", "/me/tokens", "Minted API, MCP, device, and peer tokens"),
        ("POST", "/me/tokens", "Mint a new scoped token"),
        ("DELETE", "/me/tokens/{id}", "Revoke a token"),
        ("GET", "/me/devices", "Trusted devices"),
        ("DELETE", "/me/devices/{id}", "Forget a trusted device"),
        ("GET", "/households", "Households the caller belongs to"),
        ("POST", "/households", "Create a household"),
        ("GET", "/households/{slug}", "Household details and members"),
        ("PATCH", "/households/{slug}", "Update household title or timezone"),
        ("POST", "/households/{slug}/invitations", "Invite a member to a household"),
        ("GET", "/households/{slug}/invitations", "Pending invitations in a household"),
        ("DELETE", "/households/{slug}/invitations/{id}", "Revoke an invitation"),
        ("DELETE", "/households/{slug}/members/{user_id}", "Remove a household member"),
        ("PATCH", "/households/{slug}/members/{user_id}", "Change a household member role"),
        ("GET", "/households/{slug}/tags", "List visible tags"),
        ("POST", "/households/{slug}/tags", "Create a tag playbook (human only)"),
        ("GET", "/households/{slug}/tags/{id}", "Read a tag playbook"),
        ("PATCH", "/households/{slug}/tags/{id}", "Update a tag playbook (human only)"),
        ("DELETE", "/households/{slug}/tags/{id}", "Delete a tag playbook (human only)"),
        ("POST", "/households/{slug}/tags/{id}/restore", "Restore a deleted tag playbook (human only)"),
        ("GET", "/households/{slug}/jobs", "List visible jobs"),
        ("POST", "/households/{slug}/jobs", "Create a job (zero or more files)"),
        ("GET", "/households/{slug}/jobs/{id}", "Read a job with attachments and output drops"),
        ("PATCH", "/households/{slug}/jobs/{id}", "Edit a job's note or max attempts"),
        ("DELETE", "/households/{slug}/jobs/{id}", "Delete a job"),
        ("POST", "/households/{slug}/jobs/{id}/restore", "Restore a deleted job"),
        ("POST", "/households/{slug}/jobs/{id}/files", "Attach binary file bytes to a job (up to 64 MiB)"),
        ("GET", "/households/{slug}/jobs/{id}/files/{file_id}", "Download or preview a job attachment"),
        ("POST", "/households/{slug}/jobs/{id}/retry", "Retry a failed or cancelled job"),
        ("POST", "/households/{slug}/jobs/{id}/review-done", "Mark a needs_review job done"),
        ("POST", "/households/{slug}/jobs/{id}/cancel", "Cancel a waiting or running job"),
        ("GET", "/households/{slug}/drops", "List agent drops"),
        ("GET", "/households/{slug}/drops/{id}", "Read an agent drop"),
        ("DELETE", "/households/{slug}/drops/{id}", "Delete an agent drop"),
        ("POST", "/households/{slug}/drops/{id}/restore", "Restore a deleted agent drop"),
        ("POST", "/households/{slug}/drops/{id}/keep", "Keep a drop (clears any expiry)"),
        ("POST", "/households/{slug}/drops/{id}/unkeep", "Move a kept drop back to new"),
        ("POST", "/households/{slug}/drops/{id}/files", "Upload binary file bytes onto an agent's own drop (up to 64 MiB)"),
        ("GET", "/households/{slug}/drops/{id}/files/{file_id}", "Download or preview a drop file"),
        ("GET", "/households/{slug}/agent/tags", "List allowed tags for a worker agent (personal notes omitted)"),
        ("GET", "/households/{slug}/jobs/waiting", "List waiting jobs allowed for a worker agent in FIFO order"),
        ("POST", "/households/{slug}/jobs/{id}/claim", "Atomically claim a waiting job with a 10-minute lease"),
        ("POST", "/households/{slug}/jobs/{id}/heartbeat", "Extend an active job lease"),
        ("POST", "/households/{slug}/jobs/{id}/complete", "Complete a leased job with summary and optional target_path"),
        ("GET", "/households/{slug}/agent/jobs/{id}/files/{file_id}", "Download a job attachment as a worker agent"),
        ("GET", "/households/{slug}/agent/jobs/{id}/files/{file_id}/info", "Read job attachment metadata and download path (for MCP)"),
        ("POST", "/households/{slug}/drops/agent", "Create a document drop as a worker or drop_only agent"),
        ("GET", "/households/{slug}/agents/policies", "List agent policies in a household"),
        ("POST", "/households/{slug}/agents/policies", "Create an agent policy (worker or drop_only)"),
        ("PATCH", "/households/{slug}/agents/policies/{token_id}", "Update an agent policy"),
        ("DELETE", "/households/{slug}/agents/policies/{token_id}", "Delete an agent policy"),
        ("GET", "/households/{slug}/agents/webhooks", "List wake webhooks (secrets omitted)"),
        ("POST", "/households/{slug}/agents/webhooks", "Create a signed wake webhook (needs step-up)"),
        ("PATCH", "/households/{slug}/agents/webhooks/{id}", "Update a signed wake webhook (needs step-up)"),
        ("DELETE", "/households/{slug}/agents/webhooks/{id}", "Delete a signed wake webhook (needs step-up)"),
        ("POST", "/households/{slug}/agents/webhooks/{id}/ping", "Send a signed test ping to a wake webhook"),
        ("GET", "/transcribe/status", "Report whether optional server-side voice transcription is configured"),
        ("POST", "/transcribe", "Optional ephemeral human-only voice transcription proxy"),
        ("GET", "/households/{slug}/search", "Search records the caller can see"),
        ("GET", "/records/{ref}", "Read any record by its ref"),
        ("GET", "/households/{slug}/changes", "Change feed for sync from a cursor"),
        ("GET", "/households/{slug}/drafts", "Caller's drafts"),
        ("POST", "/households/{slug}/drafts", "Propose a create or edit draft"),
        ("PUT", "/households/{slug}/drafts/{id}", "Update a draft"),
        ("DELETE", "/households/{slug}/drafts/{id}", "Discard a draft"),
        ("POST", "/households/{slug}/drafts/{id}/done", "Approve a draft"),
        ("GET", "/cards/{ref}", "Read a record's card"),
        ("POST", "/cards", "Read cards for many refs"),
        ("GET", "/links", "Read a record's links and backlinks"),
        ("POST", "/backlinks", "Notify this app of a cross-app link"),
        ("GET", "/peer-cards", "Fetch cards from peer suite apps"),
        ("GET", "/me/peer-tokens", "List peer tokens"),
        ("POST", "/me/peer-tokens", "Store a peer token"),
        ("DELETE", "/me/peer-tokens/{id}", "Delete a peer token"),
        ("POST", "/households/{slug}/files", "Upload a content-addressed file"),
        ("GET", "/me/notifications/channels", "List notification channels"),
        ("POST", "/me/notifications/channels", "Create a notification channel"),
        ("PATCH", "/me/notifications/channels/{id}", "Update a notification channel"),
        ("DELETE", "/me/notifications/channels/{id}", "Delete a notification channel"),
        ("POST", "/me/notifications/channels/{id}/test", "Send a test notification"),
        ("POST", "/me/notifications/channels/{id}/verify", "Verify a notification channel"),
        ("GET", "/notifications/nostr-sender", "Server notification Nostr pubkey"),
        ("GET", "/admin/credentials", "List server credentials (admin)"),
        ("POST", "/admin/credentials", "Create a server credential (admin)"),
        ("PUT", "/admin/credentials/{id}", "Replace a server credential (admin)"),
        ("DELETE", "/admin/credentials/{id}", "Delete a server credential (admin)"),
        ("POST", "/auth/device/approve", "Approve a device authorization code"),
        ("POST", "/auth/device/authorize", "Start a device authorization flow"),
        ("POST", "/auth/device/token", "Poll for a device authorization token"),
        ("POST", "/auth/email-verify/confirm", "Confirm an email verification token"),
        ("POST", "/auth/nostr/challenge", "Issue a Nostr sign-in challenge"),
        ("POST", "/auth/nostr/verify", "Verify a signed Nostr challenge"),
        ("POST", "/auth/password-reset", "Complete a password reset"),
        ("GET", "/auth/tokens", "List caller's minted tokens"),
        ("POST", "/auth/tokens", "Mint a scoped token"),
        ("PATCH", "/auth/tokens/{id}", "Update a minted token's label or scopes"),
        ("DELETE", "/auth/tokens/{id}", "Revoke a minted token"),
        ("GET", "/households/{slug}/members", "List household members"),
        ("GET", "/households/{slug}/preferences", "Read caller's household preferences"),
        ("PUT", "/households/{slug}/preferences", "Update caller's household preferences"),
        ("POST", "/households/{slug}/tags/{id}/links", "Add a link from a tag"),
        ("DELETE", "/households/{slug}/tags/{id}/links", "Remove a link from a tag"),
        ("POST", "/households/{slug}/jobs/{id}/links", "Add a link from a job"),
        ("DELETE", "/households/{slug}/jobs/{id}/links", "Remove a link from a job"),
        ("POST", "/households/{slug}/drops/{id}/links", "Add a link from a drop"),
        ("DELETE", "/households/{slug}/drops/{id}/links", "Remove a link from a drop"),
        ("POST", "/invitations/accept", "Accept a household invitation"),
        ("GET", "/me/nostr-keys", "List caller's Nostr signing keys"),
        ("POST", "/me/nostr-keys", "Add a Nostr signing key"),
        ("DELETE", "/me/nostr-keys/{pubkey}", "Remove a Nostr signing key"),
    ];
    if path == "/mcp" {
        return "MCP over HTTP (JSON-RPC), for MCP tokens only".into();
    }
    known
        .iter()
        .find(|(km, kp, _)| *km == m && *kp == rest)
        .map(|(_, _, s)| (*s).to_string())
        .unwrap_or_default()
}

fn file() -> std::path::PathBuf {
    std::path::Path::new(env!("CARGO_MANIFEST_DIR")).join("../docs/openapi.json")
}

#[tokio::test]
async fn TestOpenAPIMatchesRoutes() {
    let w = world(None);
    let app = plop::app();
    let doc = openapi_doc(&app, &w.ts.routes, describe);
    if std::env::var("PLOP_WRITE_OPENAPI").is_ok() {
        let p = file();
        if let Some(parent) = p.parent() {
            std::fs::create_dir_all(parent).unwrap();
        }
        std::fs::write(p, serde_json::to_string_pretty(&doc).unwrap() + "\n").unwrap();
    }
    let stored: Value = serde_json::from_str(
        &std::fs::read_to_string(file()).expect("docs/openapi.json is missing"),
    )
    .expect("docs/openapi.json isn't JSON");
    let drift = openapi_drift(&stored, &w.ts.routes);
    assert!(drift.is_empty(), "docs/openapi.json and the routes drift:\n{}", drift.join("\n"));

    let mut missing_summaries = Vec::new();
    let mut n = 0;
    for (p, ops) in stored["paths"].as_object().unwrap() {
        for (m, op) in ops.as_object().unwrap() {
            if !op["summary"].as_str().is_some_and(|s| !s.is_empty() && !s.starts_with(&m.to_uppercase())) {
                missing_summaries.push(format!("{m} {p}"));
            }
            n += 1;
        }
    }
    assert!(missing_summaries.is_empty(), "routes missing summary: {missing_summaries:?}");
    assert_eq!(n, w.ts.routes.len());

    let mut broken = stored.clone();
    broken["paths"].as_object_mut().unwrap().remove("/api/v1/households/{slug}/tags");
    broken["paths"]["/api/v1/nosuch"] = json!({ "get": { "x-access": "public" } });
    broken["paths"]["/api/v1/households/{slug}/jobs/waiting"]["get"]["x-access"] = json!("public");
    assert_eq!(openapi_drift(&broken, &w.ts.routes).len(), 2 + 2 + 1);
}
