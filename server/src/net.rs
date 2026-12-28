//! Outbound HTTP seam (`Net`) with literal-IP SSRF enforcement matching
//! `homebrew_server::outbound`.
//!
//! `reqwest` skips its custom `dns_resolver` when given a literal IP URL (such as
//! `http://192.168.1.42:8644/webhooks/plop`), so `url_allowed_admin` explicitly checks
//! literal IPv4/IPv6 hosts against `outbound::ip_allowed` and `PLOP_OUTBOUND_ALLOW`.

use std::future::Future;
use std::net::IpAddr;
use std::pin::Pin;
use std::time::Duration;

use serde_json::Value;

use homebrew_server::config::Config;
use homebrew_server::outbound::{ip_allowed, Allow};
use homebrew_server::State;

pub trait Net: Send + Sync {
    fn post_webhook(
        &self,
        s: State,
        url: String,
        headers: Vec<(String, String)>,
        body: Vec<u8>,
    ) -> Pin<Box<dyn Future<Output = Result<u16, String>> + Send>>;

    fn post_transcribe(
        &self,
        s: State,
        url: String,
        audio: Vec<u8>,
        content_type: String,
        filename: String,
    ) -> Pin<Box<dyn Future<Output = Result<String, String>> + Send>>;
}

fn strip_port(entry: &str) -> String {
    let e = entry.trim();
    if let Some(rest) = e.strip_prefix('[') {
        if let Some((ip, _)) = rest.split_once(']') {
            return ip.to_string();
        }
    }
    if e.matches(':').count() == 1 && !e.contains('/') {
        if let Some((host, port)) = e.split_once(':') {
            if port.bytes().all(|b| b.is_ascii_digit()) && !port.is_empty() {
                return host.to_string();
            }
        }
    }
    e.to_string()
}

/// Validate an admin-configured outbound URL (`agent_webhooks` or `PLOP_TRANSCRIBE_URL`).
pub fn url_allowed_admin(cfg: &Config, raw: &str) -> Result<url::Url, &'static str> {
    if raw.is_empty() || raw.len() > 2048 || raw.chars().any(char::is_control) {
        return Err("invalid url");
    }
    let url = url::Url::parse(raw).map_err(|_| "invalid url")?;
    if !matches!(url.scheme(), "http" | "https") {
        return Err("unsupported scheme");
    }
    if !url.username().is_empty() || url.password().is_some() {
        return Err("userinfo not allowed");
    }
    let normalized: Vec<String> = cfg.outbound_allow.iter().map(|e| strip_port(e)).collect();
    let allow = Allow::parse(&normalized);
    match url.host() {
        Some(url::Host::Ipv4(v4)) => {
            let ip = IpAddr::V4(v4);
            if !ip_allowed(ip) && !allow.nets.iter().any(|n| n.contains(&ip)) {
                return Err("address not allowed");
            }
        }
        Some(url::Host::Ipv6(v6)) => {
            let ip = IpAddr::V6(v6);
            if !ip_allowed(ip) && !allow.nets.iter().any(|n| n.contains(&ip)) {
                return Err("address not allowed");
            }
        }
        Some(url::Host::Domain(dom)) => {
            let _ = dom;
        }
        None => return Err("missing host"),
    }
    Ok(url)
}

pub struct Real;

impl Net for Real {
    fn post_webhook(
        &self,
        s: State,
        url: String,
        headers: Vec<(String, String)>,
        body: Vec<u8>,
    ) -> Pin<Box<dyn Future<Output = Result<u16, String>> + Send>> {
        Box::pin(async move {
            let parsed = url_allowed_admin(&s.cfg, &url).map_err(|e| e.to_string())?;
            let client = s.outbound.client(false);
            let mut req = client.post(parsed).timeout(Duration::from_secs(10)).body(body);
            for (k, v) in headers {
                req = req.header(k, v);
            }
            let resp = req.send().await.map_err(|e| {
                if e.is_timeout() {
                    "timeout".to_string()
                } else if e.is_connect() {
                    "connection refused".to_string()
                } else {
                    "delivery failed".to_string()
                }
            })?;
            Ok(resp.status().as_u16())
        })
    }

    fn post_transcribe(
        &self,
        s: State,
        url: String,
        audio: Vec<u8>,
        content_type: String,
        filename: String,
    ) -> Pin<Box<dyn Future<Output = Result<String, String>> + Send>> {
        Box::pin(async move {
            let parsed = url_allowed_admin(&s.cfg, &url).map_err(|e| e.to_string())?;
            let client = s.outbound.client(false);
            let part = reqwest::multipart::Part::bytes(audio)
                .file_name(filename)
                .mime_str(&content_type)
                .map_err(|_| "invalid content type".to_string())?;
            let form = reqwest::multipart::Form::new()
                .text("model", "whisper-1")
                .part("file", part);
            let resp = client
                .post(parsed)
                .timeout(Duration::from_secs(60))
                .multipart(form)
                .send()
                .await
                .map_err(|_| "transcription failed".to_string())?;
            if !resp.status().is_success() {
                return Err(format!("transcription status {}", resp.status().as_u16()));
            }
            let v: Value = resp.json().await.map_err(|_| "invalid transcription response".to_string())?;
            v.get("text")
                .and_then(Value::as_str)
                .map(str::to_string)
                .ok_or_else(|| "missing text field".to_string())
        })
    }
}
