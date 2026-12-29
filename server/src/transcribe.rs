//! Optional human-only ephemeral voice transcription proxy (`POST /api/v1/transcribe`).
//!
//! Active only when `PLOP_TRANSCRIBE_URL` is configured (D7). Audio bytes are
//! forwarded in memory via `Net` to an OpenAI-compatible `/v1/audio/transcriptions`
//! endpoint and never written to disk or SQLite.

use std::collections::HashMap;
use std::sync::Arc;

use axum::body::Bytes;
use axum::extract::{Query, State as AxState};
use axum::http::{header, Method};
use axum::response::{IntoResponse, Response};
use axum::{Extension, Json};
use serde_json::json;

use homebrew_server::routes::{Access, Ctx, RouteOpts, RouteTable, Scope};
use homebrew_server::{ApiError, ApiResult, State};

use crate::net::Net;
use crate::types::sanitize_filename;

const MAX_AUDIO_BYTES: usize = 10 * 1024 * 1024;

pub fn register(t: &mut RouteTable, net: Arc<dyn Net>, transcribe_url: Option<String>) {
    let enabled = transcribe_url.is_some();
    t.add(Method::GET, "/transcribe/status", Access::Token(Scope::Read), move || async move {
        Json(json!({ "enabled": enabled })).into_response()
    });
    let mut opts = RouteOpts::new(Access::Token(Scope::Write));
    opts.max_body = MAX_AUDIO_BYTES;
    opts.binary_body = true;
    t.add_with(Method::POST, "/transcribe", opts, move |s, e, q, b| {
        transcribe_route(s, e, q, b, net.clone(), transcribe_url.clone())
    });
}

async fn transcribe_route(
    AxState(s): AxState<State>,
    Extension(ctx): Extension<Ctx>,
    Query(q): Query<HashMap<String, String>>,
    body: Bytes,
    net: Arc<dyn Net>,
    transcribe_url: Option<String>,
) -> ApiResult<Response> {
    let caller = ctx.caller()?.clone();
    if caller.is_agent() {
        return Err(ApiError::Forbidden);
    }
    let Some(url) = transcribe_url else {
        return Err(ApiError::NotFound);
    };
    if body.is_empty() {
        return Err(ApiError::Validation("audio".into()));
    }
    let content_type = ctx
        .headers
        .get(header::CONTENT_TYPE)
        .and_then(|v| v.to_str().ok())
        .map(|s| s.split(';').next().unwrap_or("").trim().to_ascii_lowercase())
        .filter(|s| !s.is_empty())
        .unwrap_or_else(|| "audio/webm".to_string());
    let filename = sanitize_filename(q.get("filename").map(String::as_str).unwrap_or("dictation.webm"));
    let text = net
        .post_transcribe(s, url, body.to_vec(), content_type, filename)
        .await
        .map_err(|_| ApiError::BadRequest("transcription failed"))?;
    Ok(Json(json!({ "text": text })).into_response())
}
