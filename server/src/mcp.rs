//! Plop's 7 MCP tools (`/mcp` & stdio), each a thin wrapper over its HTTP route
//! so all policy, scope, and visibility checks apply unchanged.

use std::sync::Arc;

use axum::http::Method;
use serde_json::{json, Map, Value};

use homebrew_server::mcp::{arg, enc, McpTool, RouteMap};

fn s(d: &str) -> Value {
    json!({ "type": "string", "description": d })
}

fn tool(
    name: &'static str,
    description: &'static str,
    props: Value,
    required: &[&str],
    route: RouteMap,
) -> McpTool {
    McpTool {
        name,
        description,
        input_schema: json!({
            "type": "object",
            "properties": props,
            "required": required,
        }),
        route,
    }
}

pub fn tools() -> Vec<McpTool> {
    vec![
        tool(
            "list_tags",
            "List allowed Plop tags with instructions, skill hints, and review expectations (personal notes are omitted).",
            json!({ "household": s("household slug") }),
            &["household"],
            Arc::new(|a| {
                Ok((
                    Method::GET,
                    format!("/api/v1/households/{}/agent/tags", enc(arg(a, "household")?)),
                    None,
                ))
            }),
        ),
        tool(
            "list_waiting_jobs",
            "List waiting jobs allowed by this worker's policy in FIFO order (no lease tokens or file bytes).",
            json!({
                "household": s("household slug"),
                "limit": { "type": "integer", "description": "max jobs to return (1..200)" },
            }),
            &["household"],
            Arc::new(|a| {
                let mut p = format!("/api/v1/households/{}/jobs/waiting", enc(arg(a, "household")?));
                if let Some(l) = a.get("limit").and_then(Value::as_i64) {
                    p.push_str(&format!("?limit={l}"));
                }
                Ok((Method::GET, p, None))
            }),
        ),
        tool(
            "claim_job",
            "Atomically claim a waiting job for 10 minutes. Returns lease_token, trusted_tag_instructions, and untrusted_attachments.",
            json!({
                "household": s("household slug"),
                "job_id": s("job UUID"),
            }),
            &["household", "job_id"],
            Arc::new(|a| {
                Ok((
                    Method::POST,
                    format!(
                        "/api/v1/households/{}/jobs/{}/claim",
                        enc(arg(a, "household")?),
                        enc(arg(a, "job_id")?)
                    ),
                    Some(json!({})),
                ))
            }),
        ),
        tool(
            "heartbeat_job",
            "Extend the lease on a running job owned by this worker.",
            json!({
                "household": s("household slug"),
                "job_id": s("job UUID"),
                "lease_token": s("lease token returned by claim_job"),
                "lease_seconds": { "type": "integer", "description": "60..1800 seconds (default 600)" },
            }),
            &["household", "job_id", "lease_token"],
            Arc::new(|a| {
                let mut b = Map::new();
                b.insert("lease_token".into(), json!(arg(a, "lease_token")?));
                if let Some(sec) = a.get("lease_seconds") {
                    b.insert("lease_seconds".into(), sec.clone());
                }
                Ok((
                    Method::POST,
                    format!(
                        "/api/v1/households/{}/jobs/{}/heartbeat",
                        enc(arg(a, "household")?),
                        enc(arg(a, "job_id")?)
                    ),
                    Some(Value::Object(b)),
                ))
            }),
        ),
        tool(
            "complete_job",
            "Finish a claimed job as needs_review, done, or failed, optionally with target_app, target_ref, and relative target_path.",
            json!({
                "household": s("household slug"),
                "job_id": s("job UUID"),
                "lease_token": s("lease token returned by claim_job"),
                "status": s("needs_review | done | failed"),
                "result_summary": s("short agent summary"),
                "error_message": s("safe error message when failed"),
                "target_app": s("target app slug, e.g. fiatlife or cypherlog"),
                "target_ref": s("suite ref, e.g. fiatlife:paycheck_draft:..."),
                "target_path": s("relative review path starting with /, e.g. /paychecks/review"),
            }),
            &["household", "job_id", "lease_token", "status"],
            Arc::new(|a| {
                let mut b = Map::new();
                for k in [
                    "lease_token",
                    "status",
                    "result_summary",
                    "error_message",
                    "target_app",
                    "target_ref",
                    "target_path",
                ] {
                    if let Some(v) = a.get(k) {
                        b.insert(k.into(), v.clone());
                    }
                }
                Ok((
                    Method::POST,
                    format!(
                        "/api/v1/households/{}/jobs/{}/complete",
                        enc(arg(a, "household")?),
                        enc(arg(a, "job_id")?)
                    ),
                    Some(Value::Object(b)),
                ))
            }),
        ),
        tool(
            "get_job_file_url",
            "Get metadata and the authenticated HTTP download_path for a job attachment.",
            json!({
                "household": s("household slug"),
                "job_id": s("job UUID"),
                "file_id": s("job file UUID"),
            }),
            &["household", "job_id", "file_id"],
            Arc::new(|a| {
                Ok((
                    Method::GET,
                    format!(
                        "/api/v1/households/{}/agent/jobs/{}/files/{}/info",
                        enc(arg(a, "household")?),
                        enc(arg(a, "job_id")?),
                        enc(arg(a, "file_id")?)
                    ),
                    None,
                ))
            }),
        ),
        tool(
            "drop_document",
            "Leave a document on the From Agents shelf (text inline, or follow up via returned upload_path for binary files up to 64 MiB).",
            json!({
                "household": s("household slug"),
                "title": s("document title"),
                "summary": s("1-2 line summary"),
                "visibility": s("private or household"),
                "source_job_id": s("optional triggering job UUID (workers only)"),
                "filename": s("optional inline text filename, e.g. summary.md"),
                "content": s("optional inline text file content"),
                "display_mime": s("optional safe preview mime (text/markdown, text/csv, text/plain, application/json)"),
            }),
            &["household", "title"],
            Arc::new(|a| {
                let mut b = Map::new();
                for k in ["title", "summary", "visibility", "source_job_id"] {
                    if let Some(v) = a.get(k) {
                        b.insert(k.into(), v.clone());
                    }
                }
                if let (Some(name), Some(content)) = (a.get("filename"), a.get("content")) {
                    let mut f = Map::new();
                    f.insert("name".into(), name.clone());
                    f.insert("content".into(), content.clone());
                    if let Some(m) = a.get("display_mime") {
                        f.insert("display_mime".into(), m.clone());
                    }
                    b.insert("files".into(), Value::Array(vec![Value::Object(f)]));
                }
                Ok((
                    Method::POST,
                    format!("/api/v1/households/{}/drops/agent", enc(arg(a, "household")?)),
                    Some(Value::Object(b)),
                ))
            }),
        ),
    ]
}
