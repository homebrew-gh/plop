//! Record definitions (`tag`, `job` -> `work_items`, `drop`), validators, hooks,
//! and human-only tag write routes.

use axum::body::Bytes;
use axum::extract::{Path, Query, State as AxState};
use axum::http::{Method, StatusCode};
use axum::response::{IntoResponse, Response};
use axum::{Extension, Json};
use rusqlite::{params, OptionalExtension, Transaction};
use serde_json::{json, Map, Value};

use homebrew_server::accounts::{household_tx, Role};
use homebrew_server::auth::Caller;
use homebrew_server::files as hs_files;
use homebrew_server::jobs as hs_jobs;
use homebrew_server::records::{
    self, CardParts, Field, Kind, Record, RecordHooks, RecordType, Write, WriteCtx,
};
use homebrew_server::routes::{json_object, Access, Ctx, RouteTable, Scope};
use homebrew_server::util::new_id;
use homebrew_server::{ApiError, ApiResult, State};

use crate::files;

pub const STATUSES: &[&str] = &["waiting", "running", "needs_review", "done", "failed", "cancelled"];
pub const VISIBILITIES: &[&str] = &["private", "household"];
pub const DROP_MODES: &[&str] = &["worker", "drop_only"];
pub const DROP_STATES: &[&str] = &["new", "kept"];

pub fn valid_slug(s: &str) -> bool {
    !s.is_empty()
        && s.len() <= 40
        && s.bytes().all(|b| b.is_ascii_lowercase() || b.is_ascii_digit() || b == b'-')
}

pub fn valid_key(s: &str, max: usize) -> bool {
    !s.is_empty()
        && s.len() <= max
        && s.bytes().all(|b| b.is_ascii_lowercase() || b.is_ascii_digit() || b == b'-' || b == b'_')
}

pub fn valid_skill_hint(s: &str) -> bool {
    !s.is_empty()
        && s.len() <= 80
        && !s.contains("..")
        && !s.starts_with('/')
        && s.bytes().all(|b| b.is_ascii_lowercase() || b.is_ascii_digit() || matches!(b, b'-' | b'_' | b'/'))
}

pub fn valid_target_app(s: &str) -> bool {
    valid_key(s, 40)
}

/// D4 Option A: relative path only — starts with `/`, never `//`, no scheme (`://`),
/// no backslashes, no control characters, and <= 500 chars.
pub fn valid_target_path(s: &str) -> bool {
    if s.is_empty() || s.len() > 500 {
        return false;
    }
    if !s.starts_with('/') || s.starts_with("//") {
        return false;
    }
    if s.contains("://") || s.contains('\\') || s.chars().any(char::is_control) {
        return false;
    }
    let lower = s.to_ascii_lowercase();
    !(lower.contains("javascript:") || lower.contains("data:") || lower.contains("file:"))
}

pub fn valid_target_ref(s: &str) -> bool {
    !s.is_empty() && s.len() <= 160 && !s.chars().any(char::is_control)
}

pub fn sanitize_filename(raw: &str) -> String {
    let base = raw.rsplit(['/', '\\']).next().unwrap_or("file");
    let cleaned: String = base
        .chars()
        .map(|c| if c.is_control() || matches!(c, '"' | '\\' | '<' | '>' | ':' | '|' | '?' | '*') { '_' } else { c })
        .collect();
    let trimmed = cleaned.trim().trim_matches('.');
    if trimmed.is_empty() {
        return "file".to_string();
    }
    trimmed.chars().take(180).collect()
}

pub fn record_types() -> Vec<RecordType> {
    vec![tag_type(), job_type(), drop_type()]
}

fn tag_type() -> RecordType {
    RecordType::new(
        "tag",
        "tags",
        "tags",
        vec![
            Field::new("slug", Kind::Text(40)).required(),
            Field::new("name", Kind::Text(60)).required(),
            Field::new("icon", Kind::Text(40)).default(json!("tag")),
            Field::new("color", Kind::Text(24)).default(json!("slate")),
            Field::new("instructions", Kind::LongText(16_000)).default(json!("")),
            Field::new("notes", Kind::LongText(4_000)).default(json!("")),
            Field::new("default_visibility", Kind::Enum(VISIBILITIES)).default(json!("private")),
            Field::new("target_app", Kind::Text(40)),
            Field::new("skill_hint", Kind::Text(80)),
            Field::new("expects_review", Kind::Bool).default(json!(false)),
            Field::new("auto_expire_days", Kind::Int { min: 1, max: 3650 }),
            Field::new("pinned", Kind::Bool).default(json!(false)),
            Field::new("sort_order", Kind::Int { min: 0, max: 10_000 }).default(json!(100)),
        ],
    )
    .private_by_default()
    .order_by("sort_order", false)
    .filters(&["slug", "pinned", "target_app"])
    // Close generic crate writes & drafts; register human-only tag routes below.
    .only_operations(&[Write::Create, Write::Edit, Write::Delete])
    .hooks(TagHooks)
}

fn job_type() -> RecordType {
    RecordType::new(
        "job",
        "jobs",
        "work_items",
        vec![
            Field::new("tag_id", Kind::Ref("tag")).masked(),
            Field::new("tag_slug_snapshot", Kind::Text(40)).derived(),
            Field::new("instructions_snapshot", Kind::LongText(16_000)).derived().default(json!("")),
            Field::new("skill_hint_snapshot", Kind::Text(80)).derived(),
            Field::new("note", Kind::LongText(20_000)).default(json!("")),
            Field::new("status", Kind::Enum(STATUSES)).derived().default(json!("waiting")),
            Field::new("claimed_by_token_id", Kind::Text(64)).derived(),
            Field::new("claimed_by_label", Kind::Text(100)).derived(),
            Field::new("lease_token", Kind::Text(128)).derived(),
            Field::new("lease_expires_utc", Kind::Timestamp).derived(),
            Field::new("attempts", Kind::Int { min: 0, max: 1000 }).derived().default(json!(0)),
            Field::new("max_attempts", Kind::Int { min: 1, max: 10 }).default(json!(3)),
            Field::new("result_summary", Kind::LongText(4_000)).derived(),
            Field::new("error_message", Kind::LongText(2_000)).derived(),
            Field::new("target_app", Kind::Text(40)).derived(),
            Field::new("target_ref", Kind::Text(160)).derived(),
            Field::new("target_path", Kind::Text(500)).derived(),
            Field::new("completed_utc", Kind::Timestamp).derived(),
            Field::new("reviewed_utc", Kind::Timestamp).derived(),
            Field::new("expires_utc", Kind::Timestamp).derived(),
        ],
    )
    .private_by_default()
    .order_by("created_utc", true)
    .filters(&["status", "tag_id"])
    .hooks(JobHooks)
}

fn drop_type() -> RecordType {
    RecordType::new(
        "drop",
        "drops",
        "drops",
        vec![
            Field::new("title", Kind::Text(200)).required(),
            Field::new("summary", Kind::LongText(2_000)).default(json!("")),
            Field::new("source_job_id", Kind::Ref("job")).masked(),
            Field::new("source_agent_token_id", Kind::Text(64)).derived(),
            Field::new("source_agent_label", Kind::Text(100)).derived().default(json!("")),
            Field::new("source_agent_mode", Kind::Enum(DROP_MODES)).derived().default(json!("worker")),
            Field::new("state", Kind::Enum(DROP_STATES)).derived().default(json!("new")),
            Field::new("kept_utc", Kind::Timestamp).derived(),
            Field::new("expires_utc", Kind::Timestamp).derived(),
        ],
    )
    .private_by_default()
    .order_by("created_utc", true)
    .filters(&["state", "source_job_id", "source_agent_mode"])
    .only_operations(&[Write::Create, Write::Edit])
    .hooks(DropHooks)
}

fn check_slug_unique(
    tx: &Transaction<'_>,
    household_id: &str,
    owner_user_id: &str,
    slug: &str,
    exclude_id: Option<&str>,
) -> ApiResult<()> {
    let exists: Option<i64> = match exclude_id {
        Some(id) => tx.query_row(
            "SELECT 1 FROM tags WHERE household_id = ?1 AND owner_user_id = ?2 AND slug = ?3 AND deleted_utc IS NULL AND id <> ?4 LIMIT 1",
            params![household_id, owner_user_id, slug, id],
            |r| r.get(0),
        ),
        None => tx.query_row(
            "SELECT 1 FROM tags WHERE household_id = ?1 AND owner_user_id = ?2 AND slug = ?3 AND deleted_utc IS NULL LIMIT 1",
            params![household_id, owner_user_id, slug],
            |r| r.get(0),
        ),
    }
    .optional()?;
    if exists.is_some() {
        return Err(ApiError::Conflict);
    }
    Ok(())
}

struct TagHooks;

impl RecordHooks for TagHooks {
    fn validate(&self, rec: &Map<String, Value>) -> ApiResult<()> {
        let slug = rec.get("slug").and_then(Value::as_str).unwrap_or("");
        if !valid_slug(slug) {
            return Err(ApiError::Validation("slug".into()));
        }
        if let Some(icon) = rec.get("icon").and_then(Value::as_str) {
            if !valid_key(icon, 40) {
                return Err(ApiError::Validation("icon".into()));
            }
        }
        if let Some(color) = rec.get("color").and_then(Value::as_str) {
            if !valid_key(color, 24) {
                return Err(ApiError::Validation("color".into()));
            }
        }
        if let Some(app) = rec.get("target_app").and_then(Value::as_str) {
            if !valid_target_app(app) {
                return Err(ApiError::Validation("target_app".into()));
            }
        }
        if let Some(hint) = rec.get("skill_hint").and_then(Value::as_str) {
            if !valid_skill_hint(hint) {
                return Err(ApiError::Validation("skill_hint".into()));
            }
        }
        Ok(())
    }

    fn derive(&self, tx: &Transaction<'_>, ctx: &WriteCtx<'_>, rec: &mut Map<String, Value>) -> ApiResult<()> {
        if ctx.caller.is_agent() {
            return Err(ApiError::Forbidden);
        }
        let slug = rec.get("slug").and_then(Value::as_str).unwrap_or("");
        let owner = ctx.before.map(|b| b.owner_user_id.as_str()).unwrap_or(&ctx.caller.user_id);
        check_slug_unique(tx, &ctx.household.id, owner, slug, ctx.before.map(|b| b.id.as_str()))?;
        Ok(())
    }

    fn after_write(&self, _tx: &Transaction<'_>, ctx: &WriteCtx<'_>, _rec: &Record) -> ApiResult<()> {
        if ctx.caller.is_agent() {
            return Err(ApiError::Forbidden);
        }
        Ok(())
    }

    fn before_restore(&self, tx: &Transaction<'_>, ctx: &WriteCtx<'_>, rec: &Record) -> ApiResult<()> {
        if ctx.caller.is_agent() {
            return Err(ApiError::Forbidden);
        }
        let slug = rec.str("slug").unwrap_or("");
        check_slug_unique(tx, &ctx.household.id, &rec.owner_user_id, slug, Some(&rec.id))?;
        Ok(())
    }

    fn read_extras_for(
        &self,
        _tx: &Transaction<'_>,
        caller: &Caller,
        _rec: &Record,
        out: &mut Map<String, Value>,
    ) -> rusqlite::Result<()> {
        // P1: personal tag notes are human-only and never exposed to agents.
        if caller.is_agent() {
            out.remove("notes");
        }
        Ok(())
    }

    fn card(&self, _tx: &Transaction<'_>, _s: &State, _caller: &Caller, _rt: &RecordType, rec: &Record) -> CardParts {
        CardParts {
            title: rec.str("name").unwrap_or("").to_string(),
            summary: rec.str("slug").map(|s| format!("#{s}")),
            icon: rec.str("icon").map(str::to_string),
            ..Default::default()
        }
    }

    fn search_text(&self, _rt: &RecordType, rec: &Record) -> String {
        // Explicitly omit `notes` so agent searches never match or surface human-only notes.
        ["slug", "name", "instructions", "target_app", "skill_hint"]
            .into_iter()
            .filter_map(|k| rec.str(k))
            .collect::<Vec<_>>()
            .join(" ")
    }
}

/// Remove `notes` from a serialized tag JSON object (used by agent-facing tag endpoints).
pub fn strip_tag_notes(v: &mut Value) {
    if let Some(o) = v.as_object_mut() {
        o.remove("notes");
    }
}

struct JobHooks;

const JOB_DERIVED_FIELDS: &[&str] = &[
    "tag_slug_snapshot",
    "instructions_snapshot",
    "skill_hint_snapshot",
    "status",
    "claimed_by_token_id",
    "claimed_by_label",
    "lease_token",
    "lease_expires_utc",
    "attempts",
    "result_summary",
    "error_message",
    "target_app",
    "target_ref",
    "target_path",
    "completed_utc",
    "reviewed_utc",
    "expires_utc",
];

impl RecordHooks for JobHooks {
    fn extra_keys(&self) -> &'static [&'static str] {
        &["files"]
    }

    fn derive(&self, tx: &Transaction<'_>, ctx: &WriteCtx<'_>, rec: &mut Map<String, Value>) -> ApiResult<()> {
        if ctx.caller.is_agent() {
            return Err(ApiError::Forbidden);
        }
        if let Some(before) = ctx.before {
            let old_tag = before.fields.get("tag_id").and_then(Value::as_str);
            let new_tag = rec.get("tag_id").and_then(Value::as_str);
            if old_tag != new_tag {
                return Err(ApiError::Validation("tag_id".into()));
            }
            for k in JOB_DERIVED_FIELDS {
                let v = before.fields.get(*k).cloned().unwrap_or(Value::Null);
                rec.insert((*k).to_string(), v);
            }
            return Ok(());
        }

        rec.insert("status".into(), json!("waiting"));
        rec.insert("attempts".into(), json!(0));
        for k in [
            "claimed_by_token_id",
            "claimed_by_label",
            "lease_token",
            "lease_expires_utc",
            "result_summary",
            "error_message",
            "target_app",
            "target_ref",
            "target_path",
            "completed_utc",
            "reviewed_utc",
            "expires_utc",
        ] {
            rec.insert(k.into(), Value::Null);
        }

        if let Some(tag_id) = rec.get("tag_id").and_then(Value::as_str).map(str::to_string) {
            let tag_rt = ctx.state.app.record("tag").ok_or_else(|| ApiError::internal("missing tag type"))?;
            let tag = records::visible_in(tx, ctx.caller, ctx.household, tag_rt, &tag_id)
                .map_err(|_| ApiError::Validation("tag_id".into()))?;
            rec.insert("tag_slug_snapshot".into(), tag.fields.get("slug").cloned().unwrap_or(Value::Null));
            // Only `instructions` is snapshotted — NEVER `notes`.
            rec.insert(
                "instructions_snapshot".into(),
                tag.fields.get("instructions").cloned().unwrap_or_else(|| json!("")),
            );
            rec.insert("skill_hint_snapshot".into(), tag.fields.get("skill_hint").cloned().unwrap_or(Value::Null));
        } else {
            rec.insert("tag_slug_snapshot".into(), Value::Null);
            rec.insert("instructions_snapshot".into(), json!(""));
            rec.insert("skill_hint_snapshot".into(), Value::Null);
        }
        Ok(())
    }

    fn write_extras(
        &self,
        tx: &Transaction<'_>,
        ctx: &WriteCtx<'_>,
        rec: &Record,
        extras: &Map<String, Value>,
        _create: bool,
    ) -> ApiResult<()> {
        let Some(list) = extras.get("files") else { return Ok(()) };
        let arr = list.as_array().ok_or_else(|| ApiError::Validation("files".into()))?;
        if arr.len() > files::MAX_FILES_PER_RECORD {
            return Err(ApiError::Validation("files".into()));
        }
        let now = ctx.state.now();
        let base_order: i64 = tx.query_row(
            "SELECT COALESCE(MAX(sort_order) + 1, 0) FROM job_files WHERE job_id = ?1",
            [&rec.id],
            |r| r.get(0),
        )?;
        for (idx, entry) in arr.iter().enumerate() {
            let obj = entry.as_object().ok_or_else(|| ApiError::Validation("files".into()))?;
            let sha = obj
                .get("sha256")
                .and_then(Value::as_str)
                .map(str::to_ascii_lowercase)
                .filter(|h| h.len() == 64 && h.bytes().all(|b| b.is_ascii_hexdigit()))
                .ok_or_else(|| ApiError::Validation("files.sha256".into()))?;
            let already_on_job: bool = tx
                .query_row("SELECT 1 FROM job_files WHERE job_id = ?1 AND sha256 = ?2 LIMIT 1", params![rec.id, sha], |_| Ok(()))
                .optional()?
                .is_some();
            if !already_on_job && !hs_files::uploaded_by(tx, &sha, &ctx.caller.user_id, &ctx.household.id)? {
                return Err(ApiError::Validation("files.sha256".into()));
            }
            let (bytes, detected) = hs_files::file_meta(tx, &sha)?.ok_or_else(|| ApiError::Validation("files.sha256".into()))?;
            let raw_name = obj.get("name").and_then(Value::as_str).unwrap_or("file");
            let name = sanitize_filename(raw_name);
            let req_mime = obj.get("display_mime").and_then(Value::as_str);
            let display_mime = files::sanitize_display_mime(req_mime, &detected, &name);
            let sort_order = base_order + idx as i64;
            tx.execute(
                "INSERT INTO job_files (id, job_id, sha256, name, display_mime, bytes, sort_order, created_utc)
                 VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8)",
                params![new_id(), rec.id, sha, name, display_mime, bytes, sort_order, now],
            )?;
        }
        Ok(())
    }

    fn after_write(&self, tx: &Transaction<'_>, ctx: &WriteCtx<'_>, rec: &Record) -> ApiResult<()> {
        if ctx.caller.is_agent() {
            return Err(ApiError::Forbidden);
        }
        if ctx.before.is_none() && rec.deleted_utc.is_none() {
            enqueue_wake_job(tx, ctx.state, &ctx.household.id, &ctx.household.slug, rec)?;
        }
        Ok(())
    }

    fn before_restore(&self, _tx: &Transaction<'_>, ctx: &WriteCtx<'_>, _rec: &Record) -> ApiResult<()> {
        if ctx.caller.is_agent() {
            return Err(ApiError::Forbidden);
        }
        Ok(())
    }

    fn read_extras_for(
        &self,
        tx: &Transaction<'_>,
        caller: &Caller,
        rec: &Record,
        out: &mut Map<String, Value>,
    ) -> rusqlite::Result<()> {
        // P5: lease_token is returned ONLY by POST /jobs/{id}/claim.
        out.remove("lease_token");
        let attached = files::list_job_files(tx, &rec.id)?;
        out.insert("files".into(), Value::Array(attached));
        let outputs = list_output_drops(tx, caller, &rec.household_id, &rec.id)?;
        out.insert("output_drops".into(), Value::Array(outputs));
        Ok(())
    }

    fn card(&self, _tx: &Transaction<'_>, _s: &State, _caller: &Caller, _rt: &RecordType, rec: &Record) -> CardParts {
        let title = rec
            .str("tag_slug_snapshot")
            .map(|s| format!("#{s}"))
            .unwrap_or_else(|| "Job".to_string());
        let summary = rec
            .str("result_summary")
            .filter(|s| !s.is_empty())
            .or_else(|| rec.str("note").filter(|s| !s.is_empty()))
            .and_then(|s| s.lines().next())
            .map(|line| line.chars().take(120).collect());
        let status = rec.str("status").unwrap_or("waiting").to_string();
        CardParts {
            title,
            summary,
            icon: Some("job".into()),
            figures: vec![("status".into(), status)],
            ..Default::default()
        }
    }

    fn search_text(&self, _rt: &RecordType, rec: &Record) -> String {
        ["tag_slug_snapshot", "note", "result_summary", "target_app"]
            .into_iter()
            .filter_map(|k| rec.str(k))
            .collect::<Vec<_>>()
            .join(" ")
    }
}

/// Queue a content-free `wake_agent` job for `rec`.
pub fn enqueue_wake_job(
    tx: &Transaction<'_>,
    s: &State,
    household_id: &str,
    household_slug: &str,
    rec: &Record,
) -> rusqlite::Result<()> {
    let key = format!("wake:{}:{}", rec.id, rec.version);
    // P8: content-free payload — no note, instructions, filenames, or file bytes.
    let payload = json!({
        "job_id": rec.id,
        "household_id": household_id,
        "household_slug": household_slug,
        "tag_id": rec.str("tag_id"),
        "tag_slug": rec.str("tag_slug_snapshot"),
        "created_utc": rec.created_utc,
    });
    hs_jobs::enqueue(tx, &s.now(), "wake_agent", Some(&key), &payload, None)?;
    Ok(())
}

fn list_output_drops(
    tx: &Transaction<'_>,
    caller: &Caller,
    household_id: &str,
    job_id: &str,
) -> rusqlite::Result<Vec<Value>> {
    let mut st = tx.prepare(
        "SELECT id, household_id, owner_user_id, visibility, title, summary, source_agent_label, source_agent_mode, state, created_utc
         FROM drops WHERE source_job_id = ?1 AND household_id = ?2 AND deleted_utc IS NULL ORDER BY created_utc ASC, id ASC",
    )?;
    let rows = st
        .query_map(params![job_id, household_id], |r| {
            Ok((
                r.get::<_, String>(0)?,
                r.get::<_, String>(1)?,
                r.get::<_, String>(2)?,
                r.get::<_, String>(3)?,
                r.get::<_, String>(4)?,
                r.get::<_, String>(5)?,
                r.get::<_, String>(6)?,
                r.get::<_, String>(7)?,
                r.get::<_, String>(8)?,
                r.get::<_, String>(9)?,
            ))
        })?
        .collect::<rusqlite::Result<Vec<_>>>()?;
    let mut out = Vec::new();
    for (id, hid, owner, vis, title, summary, label, mode, state, created_utc) in rows {
        if !caller.allows_household(&hid) || !caller.allows_visibility(&vis) {
            continue;
        }
        if vis == "private" && owner != caller.user_id {
            continue;
        }
        let dfiles = files::list_drop_files(tx, &id)?;
        out.push(json!({
            "id": id,
            "title": title,
            "summary": summary,
            "source_agent_label": label,
            "source_agent_mode": mode,
            "state": state,
            "created_utc": created_utc,
            "files": dfiles,
        }));
    }
    Ok(out)
}

struct DropHooks;

impl RecordHooks for DropHooks {
    fn after_write(&self, _tx: &Transaction<'_>, ctx: &WriteCtx<'_>, _rec: &Record) -> ApiResult<()> {
        if ctx.caller.is_agent() {
            return Err(ApiError::Forbidden);
        }
        Ok(())
    }

    fn before_restore(&self, _tx: &Transaction<'_>, ctx: &WriteCtx<'_>, _rec: &Record) -> ApiResult<()> {
        if ctx.caller.is_agent() {
            return Err(ApiError::Forbidden);
        }
        Ok(())
    }

    fn read_extras_for(
        &self,
        tx: &Transaction<'_>,
        _caller: &Caller,
        rec: &Record,
        out: &mut Map<String, Value>,
    ) -> rusqlite::Result<()> {
        out.insert("files".into(), Value::Array(files::list_drop_files(tx, &rec.id)?));
        Ok(())
    }

    fn card(&self, _tx: &Transaction<'_>, _s: &State, _caller: &Caller, _rt: &RecordType, rec: &Record) -> CardParts {
        CardParts {
            title: rec.str("title").unwrap_or("").to_string(),
            summary: rec.str("summary").filter(|s| !s.is_empty()).map(str::to_string),
            icon: Some("drop".into()),
            figures: vec![
                ("state".into(), rec.str("state").unwrap_or("new").to_string()),
                ("source".into(), rec.str("source_agent_label").unwrap_or("").to_string()),
            ],
            ..Default::default()
        }
    }

    fn search_text(&self, _rt: &RecordType, rec: &Record) -> String {
        ["title", "summary", "source_agent_label"]
            .into_iter()
            .filter_map(|k| rec.str(k))
            .collect::<Vec<_>>()
            .join(" ")
    }
}

/// Helper: enforce edit permission matching `EditPolicy::HouseholdContributors`.
pub fn can_edit_record(caller: &Caller, role: Role, rec: &Record) -> bool {
    if !role.writes() {
        return false;
    }
    rec.owner_user_id == caller.user_id || rec.visibility == "household"
}

// ---- Human-only Tag Write Routes ----

pub fn register_tag_routes(t: &mut RouteTable) {
    t.add(Method::POST, "/households/{slug}/tags", Access::Token(Scope::Write), create_tag_route);
    t.add(Method::PATCH, "/households/{slug}/tags/{id}", Access::Token(Scope::Write), patch_tag_route);
    t.add(Method::DELETE, "/households/{slug}/tags/{id}", Access::Token(Scope::Write), delete_tag_route);
    t.add(Method::POST, "/households/{slug}/tags/{id}/restore", Access::Token(Scope::Write), restore_tag_route);
}

async fn create_tag_route(
    AxState(s): AxState<State>,
    Extension(ctx): Extension<Ctx>,
    Path(slug): Path<String>,
    body: Bytes,
) -> ApiResult<Response> {
    let caller = ctx.caller()?.clone();
    if caller.is_agent() {
        return Err(ApiError::Forbidden);
    }
    let b = json_object(&body)?;
    let st = s.clone();
    let (status, val) = s
        .db
        .write(move |tx| -> ApiResult<(StatusCode, Value)> {
            let h = household_tx(tx, &caller, &slug)?;
            let rt = st.app.record("tag").ok_or_else(|| ApiError::internal("missing tag type"))?;
            match records::create(tx, &st, &caller, &h, rt, b)? {
                records::Created::New(r) => Ok((StatusCode::CREATED, records::to_json(tx, &st, &caller, rt, &r, &h.slug)?)),
                records::Created::Existing(r) => Ok((StatusCode::OK, records::to_json(tx, &st, &caller, rt, &r, &h.slug)?)),
            }
        })
        .await?;
    Ok((status, Json(val)).into_response())
}

async fn patch_tag_route(
    AxState(s): AxState<State>,
    Extension(ctx): Extension<Ctx>,
    Path((slug, id)): Path<(String, String)>,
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
            let rt = st.app.record("tag").ok_or_else(|| ApiError::internal("missing tag type"))?;
            // Visibility checked BEFORE parsing body/version so hidden == missing.
            let rec = records::visible_in(tx, &caller, &h, rt, &id)?;
            let b = json_object(&body)?;
            let ver = records::expected_version(&ctx, &b)?;
            let updated = records::edit(tx, &st, &caller, &h, rt, &rec, b, ver)?;
            Ok(records::to_json(tx, &st, &caller, rt, &updated, &h.slug)?)
        })
        .await?;
    Ok(Json(val).into_response())
}

type Q = Query<std::collections::HashMap<String, String>>;

async fn delete_tag_route(
    AxState(s): AxState<State>,
    Extension(ctx): Extension<Ctx>,
    Path((slug, id)): Path<(String, String)>,
    Query(q): Q,
) -> ApiResult<Response> {
    let caller = ctx.caller()?.clone();
    if caller.is_agent() {
        return Err(ApiError::Forbidden);
    }
    let hard = match q.get("hard").map(String::as_str) {
        None | Some("false") => false,
        Some("true") => true,
        _ => return Err(ApiError::Validation("hard".into())),
    };
    let st = s.clone();
    s.db.write(move |tx| -> ApiResult<()> {
        let h = household_tx(tx, &caller, &slug)?;
        let rt = st.app.record("tag").ok_or_else(|| ApiError::internal("missing tag type"))?;
        if uuid::Uuid::parse_str(&id).is_err() {
            return Err(ApiError::NotFound);
        }
        let rec = records::load(tx, rt, &id.to_ascii_lowercase())?.ok_or(ApiError::NotFound)?;
        if rec.household_id != h.id {
            return Err(ApiError::NotFound);
        }
        if hard {
            if !records::can_see_ignoring_delete(tx, &caller, &rec)? {
                return Err(ApiError::NotFound);
            }
            records::hard_delete(tx, &st, &caller, &h, rt, &rec)
        } else {
            if !records::can_see(tx, &caller, &rec)? {
                return Err(ApiError::NotFound);
            }
            records::soft_delete(tx, &st, &caller, &h, rt, &rec)
        }
    })
    .await?;
    Ok(StatusCode::NO_CONTENT.into_response())
}

async fn restore_tag_route(
    AxState(s): AxState<State>,
    Extension(ctx): Extension<Ctx>,
    Path((slug, id)): Path<(String, String)>,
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
            let rt = st.app.record("tag").ok_or_else(|| ApiError::internal("missing tag type"))?;
            if uuid::Uuid::parse_str(&id).is_err() {
                return Err(ApiError::NotFound);
            }
            let rec = records::load(tx, rt, &id.to_ascii_lowercase())?.ok_or(ApiError::NotFound)?;
            if rec.household_id != h.id || !records::can_see_ignoring_delete(tx, &caller, &rec)? {
                return Err(ApiError::NotFound);
            }
            let restored = records::restore(tx, &st, &caller, &h, rt, &rec)?;
            Ok(records::to_json(tx, &st, &caller, rt, &restored, &h.slug)?)
        })
        .await?;
    Ok(Json(val).into_response())
}
