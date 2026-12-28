//! Job and drop file attachments backed by `homebrew-server::files`.
//!
//! Stores a sanitized `display_mime` strictly for in-app preview rendering while
//! serving all raw bytes via `homebrew_server::files::respond` with `nosniff`,
//! `sandbox` CSP, and `private` caching (up to 64 MiB per file, D6).

use std::collections::HashMap;

use axum::body::Bytes;
use axum::extract::{Path, Query, State as AxState};
use axum::http::{header, HeaderValue, Method, StatusCode};
use axum::response::{IntoResponse, Response};
use axum::{Extension, Json};
use rusqlite::{params, OptionalExtension, Transaction};
use serde_json::{json, Value};

use homebrew_server::accounts::household_tx;
use homebrew_server::files as hs_files;
use homebrew_server::records;
use homebrew_server::routes::{Access, Ctx, RouteOpts, RouteTable, Scope};
use homebrew_server::util::new_id;
use homebrew_server::{ApiError, ApiResult, State};

use crate::policies;
use crate::types::{can_edit_record, sanitize_filename};

pub const MAX_FILE_BYTES: usize = hs_files::MAX_UPLOAD;
pub const MAX_FILES_PER_RECORD: usize = 50;

const SAFE_TEXT_MIMES: &[&str] = &[
    "text/markdown",
    "text/csv",
    "text/plain",
    "application/json",
];

/// Return a safe preview MIME type. Magic-byte detected types always win;
/// for `application/octet-stream`, only an explicit safe text allowlist or
/// matching text extension is accepted (never `text/html` or `image/svg+xml`).
pub fn sanitize_display_mime(requested: Option<&str>, detected: &str, filename: &str) -> String {
    if detected != "application/octet-stream" && !detected.is_empty() {
        return detected.to_string();
    }
    if let Some(req) = requested {
        let m = req.split(';').next().unwrap_or("").trim().to_ascii_lowercase();
        if SAFE_TEXT_MIMES.contains(&m.as_str()) {
            return m;
        }
    }
    let ext = filename.rsplit('.').next().unwrap_or("").to_ascii_lowercase();
    match ext.as_str() {
        "md" | "markdown" => "text/markdown",
        "csv" => "text/csv",
        "txt" | "log" => "text/plain",
        "json" => "application/json",
        _ => "application/octet-stream",
    }
    .to_string()
}

pub fn list_job_files(tx: &Transaction<'_>, job_id: &str) -> rusqlite::Result<Vec<Value>> {
    let mut st = tx.prepare(
        "SELECT id, sha256, name, display_mime, bytes, sort_order, created_utc
         FROM job_files WHERE job_id = ?1 ORDER BY sort_order ASC, id ASC",
    )?;
    let rows = st
        .query_map([job_id], |r| {
            Ok(json!({
                "id": r.get::<_, String>(0)?,
                "sha256": r.get::<_, String>(1)?,
                "name": r.get::<_, String>(2)?,
                "display_mime": r.get::<_, String>(3)?,
                "bytes": r.get::<_, i64>(4)?,
                "sort_order": r.get::<_, i64>(5)?,
                "created_utc": r.get::<_, String>(6)?,
            }))
        })?
        .collect::<rusqlite::Result<Vec<_>>>()?;
    Ok(rows)
}

pub fn list_drop_files(tx: &Transaction<'_>, drop_id: &str) -> rusqlite::Result<Vec<Value>> {
    let mut st = tx.prepare(
        "SELECT id, sha256, name, display_mime, bytes, sort_order, created_utc
         FROM drop_files WHERE drop_id = ?1 ORDER BY sort_order ASC, id ASC",
    )?;
    let rows = st
        .query_map([drop_id], |r| {
            Ok(json!({
                "id": r.get::<_, String>(0)?,
                "sha256": r.get::<_, String>(1)?,
                "name": r.get::<_, String>(2)?,
                "display_mime": r.get::<_, String>(3)?,
                "bytes": r.get::<_, i64>(4)?,
                "sort_order": r.get::<_, i64>(5)?,
                "created_utc": r.get::<_, String>(6)?,
            }))
        })?
        .collect::<rusqlite::Result<Vec<_>>>()?;
    Ok(rows)
}

pub fn store_drop_file(
    s: &State,
    tx: &Transaction<'_>,
    drop_id: &str,
    raw_name: &str,
    requested_mime: Option<&str>,
    bytes: &[u8],
) -> ApiResult<Value> {
    let count: i64 = tx.query_row("SELECT count(*) FROM drop_files WHERE drop_id = ?1", [drop_id], |r| r.get(0))?;
    if count as usize >= MAX_FILES_PER_RECORD {
        return Err(ApiError::Validation("files".into()));
    }
    let (sha, len, detected) = hs_files::store(s, tx, bytes)?;
    let name = sanitize_filename(raw_name);
    let display_mime = sanitize_display_mime(requested_mime, &detected, &name);
    let id = new_id();
    let now = s.now();
    let next_order: i64 = tx.query_row(
        "SELECT COALESCE(MAX(sort_order) + 1, 0) FROM drop_files WHERE drop_id = ?1",
        [drop_id],
        |r| r.get(0),
    )?;
    tx.execute(
        "INSERT INTO drop_files (id, drop_id, sha256, name, display_mime, bytes, sort_order, created_utc)
         VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8)",
        params![id, drop_id, sha, name, display_mime, len, next_order, now],
    )?;
    Ok(json!({
        "id": id,
        "sha256": sha,
        "name": name,
        "display_mime": display_mime,
        "bytes": len,
        "sort_order": next_order,
        "created_utc": now,
    }))
}

fn serve_file(s: &State, sha: &str, private: bool, name: &str, force_download: bool) -> Response {
    let mut resp = hs_files::respond(s, sha, private, Some(name));
    if force_download && resp.status() == StatusCode::OK {
        let safe = name.replace(['"', '\\', '\r', '\n'], "_");
        if let Ok(v) = HeaderValue::from_str(&format!("attachment; filename=\"{safe}\"")) {
            resp.headers_mut().insert(header::CONTENT_DISPOSITION, v);
        }
    }
    resp
}

type Q = Query<HashMap<String, String>>;

pub fn register(t: &mut RouteTable) {
    let mut job_upload = RouteOpts::new(Access::Token(Scope::Write));
    job_upload.max_body = MAX_FILE_BYTES;
    job_upload.binary_body = true;
    t.add_with(Method::POST, "/households/{slug}/jobs/{id}/files", job_upload, upload_job_file_route);
    t.add(Method::GET, "/households/{slug}/jobs/{id}/files/{file_id}", Access::Token(Scope::Read), get_job_file_route);
    t.add(Method::GET, "/households/{slug}/agent/jobs/{id}/files/{file_id}", Access::Token(Scope::Draft), agent_get_job_file_route);
    t.add(
        Method::GET,
        "/households/{slug}/agent/jobs/{id}/files/{file_id}/info",
        Access::Token(Scope::Draft),
        agent_get_job_file_info_route,
    );

    let mut drop_upload = RouteOpts::new(Access::Token(Scope::Draft));
    drop_upload.max_body = MAX_FILE_BYTES;
    drop_upload.binary_body = true;
    t.add_with(Method::POST, "/households/{slug}/drops/{id}/files", drop_upload, upload_drop_file_route);
    t.add(Method::GET, "/households/{slug}/drops/{id}/files/{file_id}", Access::Token(Scope::Read), get_drop_file_route);
}

async fn upload_job_file_route(
    AxState(s): AxState<State>,
    Extension(ctx): Extension<Ctx>,
    Path((slug, id)): Path<(String, String)>,
    Query(q): Q,
    body: Bytes,
) -> ApiResult<Response> {
    let caller = ctx.caller()?.clone();
    if caller.is_agent() {
        return Err(ApiError::Forbidden);
    }
    let st = s.clone();
    let val = s
        .db
        .write(move |tx| -> ApiResult<Value> {
            let h = household_tx(tx, &caller, &slug)?;
            let job_rt = st.app.record("job").ok_or_else(|| ApiError::internal("missing job type"))?;
            // Visibility checked BEFORE body validation (hidden == missing).
            let rec = records::visible_in(tx, &caller, &h, job_rt, &id)?;
            if !can_edit_record(&caller, h.role, &rec) {
                return Err(ApiError::Forbidden);
            }
            if body.is_empty() {
                return Err(ApiError::Validation("file".into()));
            }
            let count: i64 = tx.query_row("SELECT count(*) FROM job_files WHERE job_id = ?1", [&rec.id], |r| r.get(0))?;
            if count as usize >= MAX_FILES_PER_RECORD {
                return Err(ApiError::Validation("files".into()));
            }
            let raw_name = q.get("name").map(String::as_str).unwrap_or("file");
            let req_mime = q.get("mime").map(String::as_str).or_else(|| ctx.headers.get(header::CONTENT_TYPE).and_then(|v| v.to_str().ok()));
            let (sha, len, detected) = hs_files::store(&st, tx, &body)?;
            let name = sanitize_filename(raw_name);
            let display_mime = sanitize_display_mime(req_mime, &detected, &name);
            let fid = new_id();
            let now = st.now();
            let next_order: i64 = tx.query_row(
                "SELECT COALESCE(MAX(sort_order) + 1, 0) FROM job_files WHERE job_id = ?1",
                [&rec.id],
                |r| r.get(0),
            )?;
            tx.execute(
                "INSERT INTO job_files (id, job_id, sha256, name, display_mime, bytes, sort_order, created_utc)
                 VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8)",
                params![fid, rec.id, sha, name, display_mime, len, next_order, now],
            )?;
            tx.execute(
                "UPDATE work_items SET version = version + 1, updated_utc = ?2 WHERE id = ?1",
                params![rec.id, now],
            )?;
            records::touch(tx, job_rt, &rec.id)?;
            Ok(json!({
                "id": fid,
                "job_id": rec.id,
                "sha256": sha,
                "name": name,
                "display_mime": display_mime,
                "bytes": len,
                "sort_order": next_order,
                "created_utc": now,
            }))
        })
        .await?;
    Ok((StatusCode::CREATED, Json(val)).into_response())
}

async fn get_job_file_inner(
    s: State,
    caller: homebrew_server::auth::Caller,
    slug: String,
    id: String,
    file_id: String,
    require_agent: bool,
    force_download: bool,
) -> ApiResult<Response> {
    let st = s.clone();
    let (sha, private, name) = s
        .db
        .write(move |tx| -> ApiResult<(String, bool, String)> {
            let h = household_tx(tx, &caller, &slug)?;
            let policy = if require_agent || caller.is_agent() {
                let p = policies::require_worker_policy(tx, &caller, &h.id)?;
                policies::touch_last_seen(tx, &p.token_id, &st.now())?;
                Some(p)
            } else {
                None
            };
            let job_rt = st.app.record("job").ok_or_else(|| ApiError::internal("missing job type"))?;
            let rec = records::visible_in(tx, &caller, &h, job_rt, &id)?;
            if let Some(p) = &policy {
                if !p.allows_tag(rec.str("tag_id")) {
                    return Err(ApiError::NotFound);
                }
            }
            let row: Option<(String, String)> = tx
                .query_row(
                    "SELECT sha256, name FROM job_files WHERE id = ?1 AND job_id = ?2",
                    params![file_id, rec.id],
                    |r| Ok((r.get(0)?, r.get(1)?)),
                )
                .optional()?;
            let (sha, name) = row.ok_or(ApiError::NotFound)?;
            Ok((sha, rec.visibility == "private", name))
        })
        .await?;
    Ok(serve_file(&s, &sha, private, &name, force_download))
}

async fn get_job_file_route(
    AxState(s): AxState<State>,
    Extension(ctx): Extension<Ctx>,
    Path((slug, id, file_id)): Path<(String, String, String)>,
    Query(q): Q,
) -> ApiResult<Response> {
    let caller = ctx.caller()?.clone();
    let force_dl = q.get("download").is_some_and(|v| v == "1" || v == "true");
    get_job_file_inner(s, caller, slug, id, file_id, false, force_dl).await
}

async fn agent_get_job_file_route(
    AxState(s): AxState<State>,
    Extension(ctx): Extension<Ctx>,
    Path((slug, id, file_id)): Path<(String, String, String)>,
    Query(q): Q,
) -> ApiResult<Response> {
    let caller = ctx.caller()?.clone();
    let force_dl = q.get("download").is_some_and(|v| v == "1" || v == "true");
    get_job_file_inner(s, caller, slug, id, file_id, true, force_dl).await
}

async fn agent_get_job_file_info_route(
    AxState(s): AxState<State>,
    Extension(ctx): Extension<Ctx>,
    Path((slug, id, file_id)): Path<(String, String, String)>,
) -> ApiResult<Response> {
    let caller = ctx.caller()?.clone();
    let st = s.clone();
    let val = s
        .db
        .write(move |tx| -> ApiResult<Value> {
            let h = household_tx(tx, &caller, &slug)?;
            let policy = policies::require_worker_policy(tx, &caller, &h.id)?;
            policies::touch_last_seen(tx, &policy.token_id, &st.now())?;
            let job_rt = st.app.record("job").ok_or_else(|| ApiError::internal("missing job type"))?;
            let rec = records::visible_in(tx, &caller, &h, job_rt, &id)?;
            if !policy.allows_tag(rec.str("tag_id")) {
                return Err(ApiError::NotFound);
            }
            let row: Option<(String, String, String, i64)> = tx
                .query_row(
                    "SELECT sha256, name, display_mime, bytes FROM job_files WHERE id = ?1 AND job_id = ?2",
                    params![file_id, rec.id],
                    |r| Ok((r.get(0)?, r.get(1)?, r.get(2)?, r.get(3)?)),
                )
                .optional()?;
            let (sha, name, display_mime, bytes) = row.ok_or(ApiError::NotFound)?;
            Ok(json!({
                "file_id": file_id,
                "job_id": rec.id,
                "name": name,
                "display_mime": display_mime,
                "bytes": bytes,
                "sha256": sha,
                "download_path": format!("/api/v1/households/{}/agent/jobs/{}/files/{}", h.slug, rec.id, file_id),
            }))
        })
        .await?;
    Ok(Json(val).into_response())
}

async fn upload_drop_file_route(
    AxState(s): AxState<State>,
    Extension(ctx): Extension<Ctx>,
    Path((slug, id)): Path<(String, String)>,
    Query(q): Q,
    body: Bytes,
) -> ApiResult<Response> {
    let caller = ctx.caller()?.clone();
    if !caller.is_agent() {
        return Err(ApiError::Forbidden);
    }
    let st = s.clone();
    let val = s
        .db
        .write(move |tx| -> ApiResult<Value> {
            let h = household_tx(tx, &caller, &slug)?;
            let policy = policies::require_any_agent_policy(tx, &caller, &h.id)?;
            let drop_rt = st.app.record("drop").ok_or_else(|| ApiError::internal("missing drop type"))?;
            // Visibility and provenance checked BEFORE body validation (hidden == missing).
            if uuid::Uuid::parse_str(&id).is_err() {
                return Err(ApiError::NotFound);
            }
            let rec = records::load(tx, drop_rt, &id.to_ascii_lowercase())?.ok_or(ApiError::NotFound)?;
            if rec.deleted_utc.is_some()
                || rec.household_id != h.id
                || rec.str("source_agent_token_id") != caller.token_id.as_deref()
            {
                return Err(ApiError::NotFound);
            }
            if body.is_empty() {
                return Err(ApiError::Validation("file".into()));
            }
            let raw_name = q.get("name").map(String::as_str).unwrap_or("file");
            let req_mime = q.get("mime").map(String::as_str).or_else(|| ctx.headers.get(header::CONTENT_TYPE).and_then(|v| v.to_str().ok()));
            let info = store_drop_file(&st, tx, &rec.id, raw_name, req_mime, &body)?;
            let now = st.now();
            tx.execute("UPDATE drops SET version = version + 1, updated_utc = ?2 WHERE id = ?1", params![rec.id, now])?;
            records::touch(tx, drop_rt, &rec.id)?;
            policies::touch_last_seen(tx, &policy.token_id, &now)?;
            Ok(info)
        })
        .await?;
    Ok((StatusCode::CREATED, Json(val)).into_response())
}

async fn get_drop_file_route(
    AxState(s): AxState<State>,
    Extension(ctx): Extension<Ctx>,
    Path((slug, id, file_id)): Path<(String, String, String)>,
    Query(q): Q,
) -> ApiResult<Response> {
    let caller = ctx.caller()?.clone();
    let force_dl = q.get("download").is_some_and(|v| v == "1" || v == "true");
    let st = s.clone();
    let (sha, private, name) = s
        .db
        .write(move |tx| -> ApiResult<(String, bool, String)> {
            let h = household_tx(tx, &caller, &slug)?;
            if caller.is_agent() {
                let p = policies::require_worker_policy(tx, &caller, &h.id)?;
                policies::touch_last_seen(tx, &p.token_id, &st.now())?;
            }
            let drop_rt = st.app.record("drop").ok_or_else(|| ApiError::internal("missing drop type"))?;
            let rec = records::visible_in(tx, &caller, &h, drop_rt, &id)?;
            let row: Option<(String, String)> = tx
                .query_row(
                    "SELECT sha256, name FROM drop_files WHERE id = ?1 AND drop_id = ?2",
                    params![file_id, rec.id],
                    |r| Ok((r.get(0)?, r.get(1)?)),
                )
                .optional()?;
            let (sha, name) = row.ok_or(ApiError::NotFound)?;
            Ok((sha, rec.visibility == "private", name))
        })
        .await?;
    Ok(serve_file(&s, &sha, private, &name, force_dl))
}
