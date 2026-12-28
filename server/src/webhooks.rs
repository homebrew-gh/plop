//! Signed content-free wake webhooks (`agent_webhooks`).
//!
//! Secrets are stored in `homebrew-server`'s `credentials` table (`kind = "plop_webhook"`)
//! via `secrets::store_user_credential` / `open_user_credential` so key rotation, export
//! exclusion, and former-member lock-out work automatically.
//!
//! Signatures use RFC 2104 HMAC-SHA256 over `<timestamp>.<body>` and match Hermes's
//! `X-Webhook-Timestamp` + `X-Webhook-Signature-V2: <hex>` headers (bare lowercase hex).

use std::sync::Arc;

use axum::body::Bytes;
use axum::extract::{Path, State as AxState};
use axum::http::{Method, StatusCode};
use axum::response::{IntoResponse, Response};
use axum::{Extension, Json};
use rusqlite::{params, OptionalExtension};
use serde_json::{json, Value};
use sha2::{Digest, Sha256};

use homebrew_server::accounts::household_tx;
use homebrew_server::auth;
use homebrew_server::db::DbError;
use homebrew_server::jobs::{self as hs_jobs, JobCtx, JobError, JobHandler};
use homebrew_server::routes::{json_object, Access, Ctx, RouteTable};
use homebrew_server::secrets;
use homebrew_server::util::{has_controls, new_id};
use homebrew_server::{ApiError, ApiResult, State};

use crate::net::Net;
use crate::policies;

pub const CREDENTIAL_KIND: &str = "plop_webhook";

/// Pure-Rust RFC 2104 HMAC-SHA256 returning lowercase hex.
pub fn hmac_sha256_hex(secret: &[u8], message: &[u8]) -> String {
    const BLOCK: usize = 64;
    let mut key_block = [0u8; BLOCK];
    if secret.len() > BLOCK {
        let digest = Sha256::digest(secret);
        key_block[..digest.len()].copy_from_slice(&digest);
    } else {
        key_block[..secret.len()].copy_from_slice(secret);
    }
    let mut ipad = [0x36u8; BLOCK];
    let mut opad = [0x5cu8; BLOCK];
    for i in 0..BLOCK {
        ipad[i] ^= key_block[i];
        opad[i] ^= key_block[i];
    }
    let mut inner = Sha256::new();
    inner.update(ipad);
    inner.update(message);
    let inner_hash = inner.finalize();

    let mut outer = Sha256::new();
    outer.update(opad);
    outer.update(inner_hash);
    hex::encode(outer.finalize())
}

/// Build signed webhook headers (`X-Webhook-Timestamp` + `X-Webhook-Signature-V2`).
pub fn sign_headers(secret: &str, ts_unix: i64, body: &[u8]) -> Vec<(String, String)> {
    let mut msg = format!("{ts_unix}.").into_bytes();
    msg.extend_from_slice(body);
    let sig = hmac_sha256_hex(secret.as_bytes(), &msg);
    vec![
        ("Content-Type".into(), "application/json".into()),
        ("X-Webhook-Timestamp".into(), ts_unix.to_string()),
        ("X-Webhook-Signature-V2".into(), sig),
    ]
}

fn validate_webhook_url(raw: &str) -> ApiResult<String> {
    let trimmed = raw.trim();
    if trimmed.is_empty() || trimmed.len() > 2048 || has_controls(trimmed, false) {
        return Err(ApiError::Validation("url".into()));
    }
    let parsed = url::Url::parse(trimmed).map_err(|_| ApiError::Validation("url".into()))?;
    if !matches!(parsed.scheme(), "http" | "https")
        || parsed.host().is_none()
        || !parsed.username().is_empty()
        || parsed.password().is_some()
    {
        return Err(ApiError::Validation("url".into()));
    }
    Ok(trimmed.to_string())
}

fn validate_label(raw: &str) -> ApiResult<String> {
    let t = raw.trim();
    if t.is_empty() || t.chars().count() > 100 || has_controls(t, false) {
        return Err(ApiError::Validation("label".into()));
    }
    Ok(t.to_string())
}

fn validate_secret(raw: &str) -> ApiResult<String> {
    if raw.len() < 8 || raw.len() > 512 || has_controls(raw, false) {
        return Err(ApiError::Validation("secret".into()));
    }
    Ok(raw.to_string())
}

pub fn register(t: &mut RouteTable, net: Arc<dyn Net>) {
    t.add(Method::GET, "/households/{slug}/agents/webhooks", Access::Session, list_route);
    t.add(Method::POST, "/households/{slug}/agents/webhooks", Access::Session, create_route);
    t.add(Method::PATCH, "/households/{slug}/agents/webhooks/{id}", Access::Session, patch_route);
    t.add(Method::DELETE, "/households/{slug}/agents/webhooks/{id}", Access::Session, delete_route);
    t.add(
        Method::POST,
        "/households/{slug}/agents/webhooks/{id}/ping",
        Access::Session,
        move |s, e, p| ping_route(s, e, p, net.clone()),
    );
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
                "SELECT id, agent_token_id, label, url, enabled, last_ping_utc, last_status, created_utc, updated_utc
                 FROM agent_webhooks
                 WHERE household_id = ?1 AND owner_user_id = ?2
                 ORDER BY created_utc ASC, id ASC",
            )?;
            let v = st
                .query_map(params![h.id, caller.user_id], |r| {
                    Ok(json!({
                        "id": r.get::<_, String>(0)?,
                        "agent_token_id": r.get::<_, String>(1)?,
                        "label": r.get::<_, String>(2)?,
                        "url": r.get::<_, String>(3)?,
                        "has_secret": true,
                        "enabled": r.get::<_, i64>(4)? == 1,
                        "last_ping_utc": r.get::<_, Option<String>>(5)?,
                        "last_status": r.get::<_, Option<String>>(6)?,
                        "created_utc": r.get::<_, String>(7)?,
                        "updated_utc": r.get::<_, String>(8)?,
                    }))
                })?
                .collect::<rusqlite::Result<Vec<_>>>()?;
            Ok(v)
        })
        .await?;
    Ok(Json(json!({ "webhooks": rows })).into_response())
}

async fn create_route(
    AxState(s): AxState<State>,
    Extension(ctx): Extension<Ctx>,
    Path(slug): Path<String>,
    body: Bytes,
) -> ApiResult<Response> {
    let caller = ctx.caller()?.clone();
    let b = json_object(&body)?;
    auth::step_up(&s, &ctx, &b, &caller.user_id).await?;

    let agent_token_id = b
        .get("agent_token_id")
        .and_then(Value::as_str)
        .filter(|id| !id.is_empty())
        .ok_or_else(|| ApiError::Validation("agent_token_id".into()))?
        .to_string();
    let label = validate_label(b.get("label").and_then(Value::as_str).unwrap_or(""))?;
    let url = validate_webhook_url(b.get("url").and_then(Value::as_str).unwrap_or(""))?;
    let secret = validate_secret(b.get("secret").and_then(Value::as_str).unwrap_or(""))?;
    let enabled = b.get("enabled").and_then(Value::as_bool).unwrap_or(true);

    let st = s.clone();
    let val = s
        .db
        .write(move |tx| -> ApiResult<Value> {
            let h = household_tx(tx, &caller, &slug)?;
            let now = st.now();
            let owner: Option<String> = tx
                .query_row(
                    "SELECT user_id FROM auth_tokens WHERE id = ?1 AND (expires_utc IS NULL OR expires_utc > ?2)",
                    params![agent_token_id, now],
                    |r| r.get(0),
                )
                .optional()?;
            if owner.as_deref() != Some(caller.user_id.as_str()) {
                return Err(ApiError::NotFound);
            }
            let policy = policies::load_policy(tx, &agent_token_id, &h.id)?
                .filter(|p| p.is_worker())
                .ok_or_else(|| ApiError::Validation("agent_token_id".into()))?;
            let _ = policy;

            let cred_id = secrets::store_user_credential(
                tx,
                &st,
                &caller.user_id,
                &h.id,
                CREDENTIAL_KIND,
                &label,
                &secret,
            )?;
            let id = new_id();
            let now = st.now();
            tx.execute(
                "INSERT INTO agent_webhooks (
                   id, household_id, owner_user_id, agent_token_id, credential_id,
                   label, url, enabled, created_utc, updated_utc
                 ) VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8, ?9, ?9)",
                params![id, h.id, caller.user_id, agent_token_id, cred_id, label, url, i64::from(enabled), now],
            )?;
            Ok(json!({
                "id": id,
                "agent_token_id": agent_token_id,
                "label": label,
                "url": url,
                "has_secret": true,
                "enabled": enabled,
                "last_ping_utc": Value::Null,
                "last_status": Value::Null,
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
    Path((slug, id)): Path<(String, String)>,
    body: Bytes,
) -> ApiResult<Response> {
    let caller = ctx.caller()?.clone();
    let b = json_object(&body)?;
    auth::step_up(&s, &ctx, &b, &caller.user_id).await?;

    let new_label = match b.get("label").and_then(Value::as_str) {
        Some(l) => Some(validate_label(l)?),
        None => None,
    };
    let new_url = match b.get("url").and_then(Value::as_str) {
        Some(u) => Some(validate_webhook_url(u)?),
        None => None,
    };
    let new_secret = match b.get("secret").and_then(Value::as_str) {
        Some(sec) => Some(validate_secret(sec)?),
        None => None,
    };
    let new_enabled = b.get("enabled").and_then(Value::as_bool);

    let st = s.clone();
    let val = s
        .db
        .write(move |tx| -> ApiResult<Value> {
            let h = household_tx(tx, &caller, &slug)?;
            let row: Option<(String, String, String, String, i64, Option<String>, Option<String>, String)> = tx
                .query_row(
                    "SELECT agent_token_id, credential_id, label, url, enabled, last_ping_utc, last_status, created_utc
                     FROM agent_webhooks WHERE id = ?1 AND household_id = ?2 AND owner_user_id = ?3",
                    params![id, h.id, caller.user_id],
                    |r| Ok((r.get(0)?, r.get(1)?, r.get(2)?, r.get(3)?, r.get(4)?, r.get(5)?, r.get(6)?, r.get(7)?)),
                )
                .optional()?;
            let (agent_token_id, old_cred_id, cur_label, cur_url, cur_enabled, last_ping, last_status, created_utc) =
                row.ok_or(ApiError::NotFound)?;
            let label = new_label.unwrap_or(cur_label);
            let url = new_url.unwrap_or(cur_url);
            let enabled = new_enabled.unwrap_or(cur_enabled == 1);
            let mut cred_id = old_cred_id.clone();
            if let Some(sec) = new_secret {
                cred_id = secrets::store_user_credential(
                    tx,
                    &st,
                    &caller.user_id,
                    &h.id,
                    CREDENTIAL_KIND,
                    &label,
                    &sec,
                )?;
            }
            let now = st.now();
            tx.execute(
                "UPDATE agent_webhooks
                 SET credential_id = ?2, label = ?3, url = ?4, enabled = ?5, updated_utc = ?6
                 WHERE id = ?1",
                params![id, cred_id, label, url, i64::from(enabled), now],
            )?;
            if cred_id != old_cred_id {
                tx.execute("DELETE FROM credentials WHERE id = ?1", [&old_cred_id])?;
            }
            Ok(json!({
                "id": id,
                "agent_token_id": agent_token_id,
                "label": label,
                "url": url,
                "has_secret": true,
                "enabled": enabled,
                "last_ping_utc": last_ping,
                "last_status": last_status,
                "created_utc": created_utc,
                "updated_utc": now,
            }))
        })
        .await?;
    Ok(Json(val).into_response())
}

async fn delete_route(
    AxState(s): AxState<State>,
    Extension(ctx): Extension<Ctx>,
    Path((slug, id)): Path<(String, String)>,
    body: Bytes,
) -> ApiResult<Response> {
    let caller = ctx.caller()?.clone();
    let b = if body.is_empty() {
        serde_json::Map::new()
    } else {
        json_object(&body)?
    };
    auth::step_up(&s, &ctx, &b, &caller.user_id).await?;

    s.db.write(move |tx| -> ApiResult<()> {
        let h = household_tx(tx, &caller, &slug)?;
        let cred_id: Option<String> = tx
            .query_row(
                "SELECT credential_id FROM agent_webhooks WHERE id = ?1 AND household_id = ?2 AND owner_user_id = ?3",
                params![id, h.id, caller.user_id],
                |r| r.get(0),
            )
            .optional()?;
        let cred_id = cred_id.ok_or(ApiError::NotFound)?;
        tx.execute("DELETE FROM agent_webhooks WHERE id = ?1", [&id])?;
        tx.execute("DELETE FROM credentials WHERE id = ?1", [&cred_id])?;
        Ok(())
    })
    .await?;
    Ok(StatusCode::NO_CONTENT.into_response())
}

async fn ping_route(
    AxState(s): AxState<State>,
    Extension(ctx): Extension<Ctx>,
    Path((slug, id)): Path<(String, String)>,
    net: Arc<dyn Net>,
) -> ApiResult<Response> {
    let caller = ctx.caller()?.clone();
    let st = s.clone();
    let id_read = id.clone();
    let (h_slug, url, secret) = s
        .db
        .write(move |tx| -> ApiResult<(String, String, String)> {
            let h = household_tx(tx, &caller, &slug)?;
            let row: Option<(String, String)> = tx
                .query_row(
                    "SELECT url, credential_id FROM agent_webhooks WHERE id = ?1 AND household_id = ?2 AND owner_user_id = ?3",
                    params![id_read, h.id, caller.user_id],
                    |r| Ok((r.get(0)?, r.get(1)?)),
                )
                .optional()?;
            let (url, cred_id) = row.ok_or(ApiError::NotFound)?;
            let secret = secrets::open_user_credential(tx, &st, &cred_id, &caller.user_id, &h.id, CREDENTIAL_KIND)?
                .ok_or_else(|| ApiError::internal("webhook credential missing"))?;
            Ok((h.slug, url, secret.to_string()))
        })
        .await?;

    let now = s.now();
    let ts_unix = s.clock.unix();
    let payload = serde_json::to_vec(&json!({
        "event": "ping",
        "event_type": "ping",
        "household_slug": h_slug,
        "sent_utc": now,
    }))
    .map_err(ApiError::internal)?;
    let headers = sign_headers(&secret, ts_unix, &payload);
    let result = net.post_webhook(s.clone(), url, headers, payload).await;
    let (ok, status_text) = match result {
        Ok(code) if (200..300).contains(&code) => (true, format!("ok ({code})")),
        Ok(code) => (false, format!("error ({code})")),
        Err(reason) => (false, format!("offline ({reason})")),
    };
    let status_db = status_text.clone();
    let id_db = id.clone();
    let now_db = now.clone();
    s.db.write(move |tx| -> Result<(), DbError> {
        tx.execute(
            "UPDATE agent_webhooks SET last_ping_utc = ?2, last_status = ?3, updated_utc = ?2 WHERE id = ?1",
            params![id_db, now_db, status_db],
        )?;
        Ok(())
    })
    .await?;
    Ok(Json(json!({ "ok": ok, "status": status_text, "pinged_utc": now })).into_response())
}

pub fn wake_agent_handler(net: Arc<dyn Net>) -> JobHandler {
    hs_jobs::handler(move |ctx: JobCtx| {
        let net = net.clone();
        async move {
            let s = ctx.state.clone();
            let job_id = ctx.payload["job_id"].as_str().unwrap_or("").to_string();
            let household_id = ctx.payload["household_id"].as_str().unwrap_or("").to_string();
            let household_slug = ctx.payload["household_slug"].as_str().unwrap_or("").to_string();
            let tag_id = ctx.payload["tag_id"].as_str().map(str::to_string);
            let tag_slug = ctx.payload["tag_slug"].as_str().map(str::to_string);
            let created_utc = ctx.payload["created_utc"].as_str().unwrap_or("").to_string();

            let s_read = s.clone();
            let tag_id_cmp = tag_id.clone();
            let now_check = s_read.now();
            let targets = s
                .db
                .write(move |tx| -> Result<Vec<(String, String, String)>, DbError> {
                    let mut st = tx.prepare(
                        "SELECT w.id, w.url, w.credential_id, w.owner_user_id, p.allowed_tag_ids_json
                         FROM agent_webhooks w
                         JOIN agent_policies p ON p.token_id = w.agent_token_id AND p.household_id = w.household_id
                         JOIN auth_tokens t ON t.id = w.agent_token_id AND (t.expires_utc IS NULL OR t.expires_utc > ?2)
                         WHERE w.household_id = ?1 AND w.enabled = 1 AND p.mode = 'worker'",
                    )?;
                    let rows = st
                        .query_map(params![household_id, now_check], |r| {
                            Ok((
                                r.get::<_, String>(0)?,
                                r.get::<_, String>(1)?,
                                r.get::<_, String>(2)?,
                                r.get::<_, String>(3)?,
                                r.get::<_, String>(4)?,
                            ))
                        })?
                        .collect::<rusqlite::Result<Vec<_>>>()?;
                    let mut out = Vec::new();
                    for (wid, url, cred_id, owner_id, tags_json) in rows {
                        let allowed: Vec<String> = serde_json::from_str(&tags_json).unwrap_or_default();
                        let ok_tag = allowed.iter().any(|t| t == "*")
                            || tag_id_cmp.as_deref().is_some_and(|tid| allowed.iter().any(|a| a == tid));
                        if !ok_tag {
                            continue;
                        }
                        if let Ok(Some(sec)) = secrets::open_user_credential(
                            tx,
                            &s_read,
                            &cred_id,
                            &owner_id,
                            &household_id,
                            CREDENTIAL_KIND,
                        ) {
                            out.push((wid, url, sec.to_string()));
                        }
                    }
                    Ok(out)
                })
                .await
                .map_err(|e| JobError::Transient(e.to_string()))?;

            // P8: strictly content-free wake payload.
            let body = serde_json::to_vec(&json!({
                "event": "job.waiting",
                "event_type": "job.waiting",
                "job_id": job_id,
                "tag_slug": tag_slug,
                "household_slug": household_slug,
                "created_utc": created_utc,
            }))
            .map_err(|e| JobError::Permanent(e.to_string()))?;

            for (wid, url, secret) in targets {
                let ts_unix = s.clock.unix();
                let headers = sign_headers(&secret, ts_unix, &body);
                let status_text = match net.post_webhook(s.clone(), url, headers, body.clone()).await {
                    Ok(code) if (200..300).contains(&code) => format!("ok ({code})"),
                    Ok(code) => format!("error ({code})"),
                    Err(reason) => format!("offline ({reason})"),
                };
                let now = s.now();
                let _ = s
                    .db
                    .write(move |tx| -> Result<(), DbError> {
                        tx.execute(
                            "UPDATE agent_webhooks SET last_ping_utc = ?2, last_status = ?3, updated_utc = ?2 WHERE id = ?1",
                            params![wid, now, status_text],
                        )?;
                        Ok(())
                    })
                    .await;
            }
            // Offline desktop NEVER fails the wake job or the Plop job.
            Ok(())
        }
    })
}

#[cfg(test)]
mod tests {
    use super::hmac_sha256_hex;

    #[test]
    fn rfc4231_hmac_vectors() {
        // Test case 1
        let key1 = vec![0x0bu8; 20];
        assert_eq!(
            hmac_sha256_hex(&key1, b"Hi There"),
            "b0344c61d8db38535ca8afceaf0bf12b881dc200c9833da726e9376c2e32cff7"
        );
        // Test case 2
        assert_eq!(
            hmac_sha256_hex(b"Jefe", b"what do ya want for nothing?"),
            "5bdcc146bf60754e6a042426089575c75a003f089d2739839dec58b964ec3843"
        );
        // Test case 3
        let key3 = vec![0xaau8; 20];
        let data3 = vec![0xddu8; 50];
        assert_eq!(
            hmac_sha256_hex(&key3, &data3),
            "773ea91e36800e46854db8ebd09181a72959098b3ef8c122d9635514ced565fe"
        );
    }
}
