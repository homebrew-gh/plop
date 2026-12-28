//! Agent access policies (`worker` vs `drop_only` + tag allowlist).
//!
//! Enforced in two layers:
//! 1. Scope narrowing: `drop_only` tokens AND tag-restricted `worker` tokens have
//!    `auth_tokens.scopes_json` narrowed to `["draft"]` in the same transaction so
//!    generic crate `GET` routes cannot bypass policy filtering.
//! 2. Default-deny: every Plop agent route requires an `agent_policies` row in the
//!    household (`404` when missing, `drop_only` on worker routes, or disallowed tag).

use axum::body::Bytes;
use axum::extract::{Path, State as AxState};
use axum::http::{Method, StatusCode};
use axum::response::{IntoResponse, Response};
use axum::{Extension, Json};
use rusqlite::{params, OptionalExtension, Transaction};
use serde_json::{json, Value};

use homebrew_server::accounts::household_tx;
use homebrew_server::auth::Caller;
use homebrew_server::records;
use homebrew_server::routes::{json_object, Access, Ctx, RouteTable};
use homebrew_server::{ApiError, ApiResult, State};

#[derive(Debug, Clone)]
pub struct AgentPolicy {
    pub token_id: String,
    pub household_id: String,
    pub mode: String,
    pub allowed_tag_ids: Vec<String>,
    pub last_seen_utc: Option<String>,
}

impl AgentPolicy {
    pub fn is_worker(&self) -> bool {
        self.mode == "worker"
    }

    pub fn is_wildcard(&self) -> bool {
        self.allowed_tag_ids.iter().any(|t| t == "*")
    }

    pub fn allows_tag(&self, tag_id: Option<&str>) -> bool {
        if !self.is_worker() {
            return false;
        }
        if self.is_wildcard() {
            return true;
        }
        tag_id.is_some_and(|id| self.allowed_tag_ids.iter().any(|a| a == id))
    }

    pub fn to_json(&self) -> Value {
        json!({
            "token_id": self.token_id,
            "household_id": self.household_id,
            "mode": self.mode,
            "allowed_tag_ids": self.allowed_tag_ids,
            "last_seen_utc": self.last_seen_utc,
        })
    }
}

pub fn load_policy(
    tx: &Transaction<'_>,
    token_id: &str,
    household_id: &str,
) -> rusqlite::Result<Option<AgentPolicy>> {
    let row = tx
        .query_row(
            "SELECT token_id, household_id, mode, allowed_tag_ids_json, last_seen_utc
             FROM agent_policies WHERE token_id = ?1 AND household_id = ?2",
            params![token_id, household_id],
            |r| {
                Ok((
                    r.get::<_, String>(0)?,
                    r.get::<_, String>(1)?,
                    r.get::<_, String>(2)?,
                    r.get::<_, String>(3)?,
                    r.get::<_, Option<String>>(4)?,
                ))
            },
        )
        .optional()?;
    let Some((token_id, household_id, mode, tags_json, last_seen_utc)) = row else {
        return Ok(None);
    };
    let allowed_tag_ids: Vec<String> = serde_json::from_str(&tags_json).unwrap_or_default();
    Ok(Some(AgentPolicy { token_id, household_id, mode, allowed_tag_ids, last_seen_utc }))
}

/// Require an agent caller holding a `worker` policy in `household_id`.
/// Humans get `403`; agents without a policy or in `drop_only` mode get `404`.
pub fn require_worker_policy(
    tx: &Transaction<'_>,
    caller: &Caller,
    household_id: &str,
) -> ApiResult<AgentPolicy> {
    if !caller.is_agent() {
        return Err(ApiError::Forbidden);
    }
    let tid = caller.token_id.as_deref().ok_or(ApiError::NotFound)?;
    let policy = load_policy(tx, tid, household_id)?.ok_or(ApiError::NotFound)?;
    if !policy.is_worker() {
        return Err(ApiError::NotFound);
    }
    Ok(policy)
}

/// Require an agent caller holding any (`worker` or `drop_only`) policy in `household_id`.
/// Humans get `403`; agents without a policy get `404`.
pub fn require_any_agent_policy(
    tx: &Transaction<'_>,
    caller: &Caller,
    household_id: &str,
) -> ApiResult<AgentPolicy> {
    if !caller.is_agent() {
        return Err(ApiError::Forbidden);
    }
    let tid = caller.token_id.as_deref().ok_or(ApiError::NotFound)?;
    load_policy(tx, tid, household_id)?.ok_or(ApiError::NotFound)
}

pub fn touch_last_seen(tx: &Transaction<'_>, token_id: &str, now: &str) -> rusqlite::Result<()> {
    tx.execute(
        "UPDATE agent_policies SET last_seen_utc = ?2, updated_utc = ?2 WHERE token_id = ?1",
        params![token_id, now],
    )?;
    Ok(())
}

/// Synchronize `auth_tokens.scopes_json` atomically with policy mode and tag allowlist.
pub fn sync_token_scopes(
    tx: &Transaction<'_>,
    token_id: &str,
    mode: &str,
    allowed_tag_ids: &[String],
) -> rusqlite::Result<()> {
    let is_wildcard = allowed_tag_ids.iter().any(|t| t == "*");
    let scopes_json = if mode == "drop_only" || !is_wildcard {
        r#"["draft"]"#
    } else {
        r#"["read","draft"]"#
    };
    tx.execute("UPDATE auth_tokens SET scopes_json = ?2 WHERE id = ?1", params![token_id, scopes_json])?;
    Ok(())
}

fn validate_mode(mode: &str) -> ApiResult<&'static str> {
    match mode {
        "worker" => Ok("worker"),
        "drop_only" => Ok("drop_only"),
        _ => Err(ApiError::Validation("mode".into())),
    }
}

fn validate_allowed_tags(
    tx: &Transaction<'_>,
    s: &State,
    caller: &Caller,
    h: &homebrew_server::accounts::Household,
    raw: Option<&Value>,
) -> ApiResult<Vec<String>> {
    let Some(val) = raw else {
        return Ok(vec!["*".to_string()]);
    };
    let arr = val.as_array().ok_or_else(|| ApiError::Validation("allowed_tag_ids".into()))?;
    if arr.is_empty() || arr.len() > 200 {
        return Err(ApiError::Validation("allowed_tag_ids".into()));
    }
    let tag_rt = s.app.record("tag").ok_or_else(|| ApiError::internal("missing tag type"))?;
    let mut out = Vec::with_capacity(arr.len());
    for item in arr {
        let id = item.as_str().ok_or_else(|| ApiError::Validation("allowed_tag_ids".into()))?;
        if id == "*" {
            return Ok(vec!["*".to_string()]);
        }
        let rec = records::visible_in(tx, caller, h, tag_rt, id)
            .map_err(|_| ApiError::Validation("allowed_tag_ids".into()))?;
        if !out.contains(&rec.id) {
            out.push(rec.id);
        }
    }
    Ok(out)
}

fn ensure_owned_agent_token(tx: &Transaction<'_>, token_id: &str, user_id: &str, now: &str) -> ApiResult<(String, String)> {
    let row: Option<(String, String, String)> = tx
        .query_row(
            "SELECT user_id, kind, label FROM auth_tokens WHERE id = ?1 AND (expires_utc IS NULL OR expires_utc > ?2)",
            params![token_id, now],
            |r| Ok((r.get(0)?, r.get(1)?, r.get(2)?)),
        )
        .optional()?;
    let (owner, kind, label) = row.ok_or(ApiError::NotFound)?;
    if owner != user_id {
        return Err(ApiError::NotFound);
    }
    if kind != "api" && kind != "mcp" {
        return Err(ApiError::Validation("token_id".into()));
    }
    Ok((kind, label))
}

pub fn register(t: &mut RouteTable) {
    t.add(Method::GET, "/households/{slug}/agents/policies", Access::Session, list_route);
    t.add(Method::POST, "/households/{slug}/agents/policies", Access::Session, create_route);
    t.add(Method::PATCH, "/households/{slug}/agents/policies/{token_id}", Access::Session, patch_route);
    t.add(Method::DELETE, "/households/{slug}/agents/policies/{token_id}", Access::Session, delete_route);
}

async fn list_route(
    AxState(s): AxState<State>,
    Extension(ctx): Extension<Ctx>,
    Path(slug): Path<String>,
) -> ApiResult<Response> {
    let caller = ctx.caller()?.clone();
    let rows = s
        .db
        .read(move |tx| -> ApiResult<Vec<Value>> {
            let h = household_tx(tx, &caller, &slug)?;
            let mut st = tx.prepare(
                "SELECT p.token_id, t.label, t.kind, t.scopes_json, p.mode, p.allowed_tag_ids_json, p.last_seen_utc, p.created_utc, p.updated_utc
                 FROM agent_policies p
                 JOIN auth_tokens t ON t.id = p.token_id
                 WHERE p.household_id = ?1 AND t.user_id = ?2
                 ORDER BY p.created_utc ASC",
            )?;
            let v = st
                .query_map(params![h.id, caller.user_id], |r| {
                    let tags_json: String = r.get(5)?;
                    let scopes_json: String = r.get(3)?;
                    let tags: Value = serde_json::from_str(&tags_json).unwrap_or_else(|_| json!([]));
                    let scopes: Value = serde_json::from_str(&scopes_json).unwrap_or_else(|_| json!([]));
                    Ok(json!({
                        "token_id": r.get::<_, String>(0)?,
                        "label": r.get::<_, String>(1)?,
                        "kind": r.get::<_, String>(2)?,
                        "scopes": scopes,
                        "mode": r.get::<_, String>(4)?,
                        "allowed_tag_ids": tags,
                        "last_seen_utc": r.get::<_, Option<String>>(6)?,
                        "created_utc": r.get::<_, String>(7)?,
                        "updated_utc": r.get::<_, String>(8)?,
                    }))
                })?
                .collect::<rusqlite::Result<Vec<_>>>()?;
            Ok(v)
        })
        .await?;
    Ok(Json(json!({ "policies": rows })).into_response())
}

async fn create_route(
    AxState(s): AxState<State>,
    Extension(ctx): Extension<Ctx>,
    Path(slug): Path<String>,
    body: Bytes,
) -> ApiResult<Response> {
    let caller = ctx.caller()?.clone();
    let b = json_object(&body)?;
    let token_id = b
        .get("token_id")
        .and_then(Value::as_str)
        .filter(|id| !id.is_empty())
        .ok_or_else(|| ApiError::Validation("token_id".into()))?
        .to_string();
    let mode = validate_mode(b.get("mode").and_then(Value::as_str).unwrap_or(""))?;
    let raw_tags = b.get("allowed_tag_ids").cloned();
    let st = s.clone();
    let val = s
        .db
        .write(move |tx| -> ApiResult<Value> {
            let h = household_tx(tx, &caller, &slug)?;
            let now = st.now();
            let (kind, label) = ensure_owned_agent_token(tx, &token_id, &caller.user_id, &now)?;
            let exists: Option<i64> = tx
                .query_row("SELECT 1 FROM agent_policies WHERE token_id = ?1", [&token_id], |r| r.get(0))
                .optional()?;
            if exists.is_some() {
                return Err(ApiError::Conflict);
            }
            let allowed = if mode == "drop_only" {
                vec![]
            } else {
                validate_allowed_tags(tx, &st, &caller, &h, raw_tags.as_ref())?
            };
            let tags_json = serde_json::to_string(&allowed).map_err(ApiError::internal)?;
            tx.execute(
                "INSERT INTO agent_policies (token_id, household_id, mode, allowed_tag_ids_json, created_utc, updated_utc)
                 VALUES (?1, ?2, ?3, ?4, ?5, ?5)",
                params![token_id, h.id, mode, tags_json, now],
            )?;
            sync_token_scopes(tx, &token_id, mode, &allowed)?;
            let scopes_json: String = tx.query_row("SELECT scopes_json FROM auth_tokens WHERE id = ?1", [&token_id], |r| r.get(0))?;
            let scopes: Value = serde_json::from_str(&scopes_json).unwrap_or_else(|_| json!([]));
            Ok(json!({
                "token_id": token_id,
                "label": label,
                "kind": kind,
                "scopes": scopes,
                "mode": mode,
                "allowed_tag_ids": allowed,
                "last_seen_utc": Value::Null,
                "created_utc": now,
                "updated_utc": now,
            }))
        })
        .await?;
    Ok((StatusCode::CREATED, Json(val)).into_response())
}

async fn patch_route(
    AxState(s): AxState<State>,
    Extension(ctx): Extension<Ctx>,
    Path((slug, token_id)): Path<(String, String)>,
    body: Bytes,
) -> ApiResult<Response> {
    let caller = ctx.caller()?.clone();
    let st = s.clone();
    let val = s
        .db
        .write(move |tx| -> ApiResult<Value> {
            let h = household_tx(tx, &caller, &slug)?;
            let owner: Option<String> = tx
                .query_row(
                    "SELECT t.user_id FROM agent_policies p
                     JOIN auth_tokens t ON t.id = p.token_id
                     WHERE p.token_id = ?1 AND p.household_id = ?2",
                    params![token_id, h.id],
                    |r| r.get(0),
                )
                .optional()?;
            if owner.as_deref() != Some(caller.user_id.as_str()) {
                return Err(ApiError::NotFound);
            }
            let b = json_object(&body)?;
            let current = load_policy(tx, &token_id, &h.id)?.ok_or(ApiError::NotFound)?;
            let mode = match b.get("mode").and_then(Value::as_str) {
                Some(m) => validate_mode(m)?,
                None => {
                    if current.mode == "drop_only" { "drop_only" } else { "worker" }
                }
            };
            let allowed = if mode == "drop_only" {
                vec![]
            } else if b.contains_key("allowed_tag_ids") {
                validate_allowed_tags(tx, &st, &caller, &h, b.get("allowed_tag_ids"))?
            } else if current.allowed_tag_ids.is_empty() {
                vec!["*".to_string()]
            } else {
                current.allowed_tag_ids
            };
            let tags_json = serde_json::to_string(&allowed).map_err(ApiError::internal)?;
            let now = st.now();
            tx.execute(
                "UPDATE agent_policies SET mode = ?2, allowed_tag_ids_json = ?3, updated_utc = ?4 WHERE token_id = ?1",
                params![token_id, mode, tags_json, now],
            )?;
            sync_token_scopes(tx, &token_id, mode, &allowed)?;
            let scopes_json: String = tx.query_row("SELECT scopes_json FROM auth_tokens WHERE id = ?1", [&token_id], |r| r.get(0))?;
            let scopes: Value = serde_json::from_str(&scopes_json).unwrap_or_else(|_| json!([]));
            Ok(json!({
                "token_id": token_id,
                "mode": mode,
                "allowed_tag_ids": allowed,
                "scopes": scopes,
                "last_seen_utc": current.last_seen_utc,
                "updated_utc": now,
            }))
        })
        .await?;
    Ok(Json(val).into_response())
}

async fn delete_route(
    AxState(s): AxState<State>,
    Extension(ctx): Extension<Ctx>,
    Path((slug, token_id)): Path<(String, String)>,
) -> ApiResult<Response> {
    let caller = ctx.caller()?.clone();
    s.db.write(move |tx| -> ApiResult<()> {
        let h = household_tx(tx, &caller, &slug)?;
        let owner: Option<String> = tx
            .query_row(
                "SELECT t.user_id FROM agent_policies p
                 JOIN auth_tokens t ON t.id = p.token_id
                 WHERE p.token_id = ?1 AND p.household_id = ?2",
                params![token_id, h.id],
                |r| r.get(0),
            )
            .optional()?;
        if owner.as_deref() != Some(caller.user_id.as_str()) {
            return Err(ApiError::NotFound);
        }
        tx.execute("DELETE FROM agent_policies WHERE token_id = ?1", [&token_id])?;
        Ok(())
    })
    .await?;
    Ok(StatusCode::NO_CONTENT.into_response())
}
