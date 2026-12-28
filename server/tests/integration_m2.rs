#![allow(non_snake_case)]

mod common;

use std::io::Write;
use std::path::PathBuf;
use std::process::{Command, Stdio};
use std::sync::{Arc, Mutex};

use axum::body::Bytes;
use axum::extract::{Path, State as AxState};
use axum::http::{header, HeaderMap, StatusCode};
use axum::response::{IntoResponse, Response};
use axum::routing::post;
use axum::{Json, Router};
use common::{attach_policy, create_job, create_tag};
use homebrew_server::testkit::{Cred, TempDir, TestServer, PASSWORD};
use homebrew_server::util::sha256_hex;
use plop::net::Real;
use plop::webhooks::hmac_sha256_hex;
use serde_json::{json, Value};

fn repo_root() -> PathBuf {
    PathBuf::from(env!("CARGO_MANIFEST_DIR")).parent().expect("repo root").to_path_buf()
}

fn live_plop() -> (TestServer, homebrew_server::testkit::Person) {
    let app = plop::app_with(Arc::new(Real), None);
    let ts = TestServer::with_config(app, |cfg| {
        cfg.outbound_allow.push("127.0.0.1".into());
    });
    let sam = ts.person("sam", false);
    ts.household("home", &sam);
    (ts, sam)
}

async fn spawn_plop(ts: &TestServer) -> String {
    let listener = tokio::net::TcpListener::bind("127.0.0.1:0").await.unwrap();
    let addr = listener.local_addr().unwrap();
    let router = ts.router.clone();
    tokio::spawn(async move {
        let _ = axum::serve(
            listener,
            router.into_make_service_with_connect_info::<std::net::SocketAddr>(),
        )
        .await;
    });
    format!("http://{addr}")
}

fn parse_mcp_json(resp: &Value) -> Value {
    let text = resp["result"]["content"][0]["text"].as_str().unwrap();
    let (notice, json_part) = text.split_once('\n').expect("MCP response includes notice line");
    assert!(notice.to_ascii_lowercase().contains("data"), "missing data notice: {notice}");
    serde_json::from_str(json_part).unwrap()
}

fn mcp_call(id: i64, name: &str, args: Value) -> Value {
    json!({
        "jsonrpc": "2.0",
        "id": id,
        "method": "tools/call",
        "params": { "name": name, "arguments": args }
    })
}

async fn run_py(
    rel_script: &str,
    args: Vec<String>,
    envs: Vec<(String, String)>,
    stdin_data: Option<Vec<u8>>,
) -> (i32, String, String) {
    let script = repo_root().join(rel_script);
    tokio::task::spawn_blocking(move || {
        let mut cmd = Command::new("python3");
        cmd.arg(&script)
            .args(&args)
            .envs(envs)
            .stdout(Stdio::piped())
            .stderr(Stdio::piped());
        if stdin_data.is_some() {
            cmd.stdin(Stdio::piped());
        }
        let mut child = cmd.spawn().expect("spawn python3");
        if let Some(bytes) = stdin_data {
            child.stdin.take().unwrap().write_all(&bytes).unwrap();
        }
        let out = child.wait_with_output().expect("wait python3");
        (
            out.status.code().unwrap_or(-1),
            String::from_utf8_lossy(&out.stdout).to_string(),
            String::from_utf8_lossy(&out.stderr).to_string(),
        )
    })
    .await
    .unwrap()
}

#[derive(Clone)]
struct HermesMock {
    secret: String,
    now_unix: i64,
    events: Arc<Mutex<Vec<(String, Value)>>>,
}

async fn hermes_webhook_handler(
    AxState(st): AxState<HermesMock>,
    headers: HeaderMap,
    body: Bytes,
) -> Response {
    // Mirror NousResearch/hermes-agent/gateway/platforms/webhook.py exactly:
    // bare lowercase hex X-Webhook-Signature-V2 (no sha256= prefix), timestamp within +/-300s.
    let Some(sig) = headers.get("x-webhook-signature-v2").and_then(|v| v.to_str().ok()) else {
        return StatusCode::NOT_FOUND.into_response();
    };
    if sig.starts_with("sha256=") {
        return StatusCode::NOT_FOUND.into_response();
    }
    let Some(ts_str) = headers.get("x-webhook-timestamp").and_then(|v| v.to_str().ok()) else {
        return StatusCode::NOT_FOUND.into_response();
    };
    let Ok(ts) = ts_str.parse::<i64>() else {
        return StatusCode::NOT_FOUND.into_response();
    };
    if (st.now_unix - ts).abs() > 300 {
        return StatusCode::NOT_FOUND.into_response();
    }
    let mut signed = format!("{ts_str}.").into_bytes();
    signed.extend_from_slice(&body);
    let expected = hmac_sha256_hex(st.secret.as_bytes(), &signed);
    if sig != expected {
        return StatusCode::NOT_FOUND.into_response();
    }
    let payload: Value = serde_json::from_slice(&body).unwrap_or(Value::Null);
    let event_type = payload.get("event_type").and_then(Value::as_str).unwrap_or("unknown").to_string();
    st.events.lock().unwrap().push((event_type.clone(), payload));
    if event_type == "job.waiting" {
        (StatusCode::ACCEPTED, Json(json!({ "status": "accepted" }))).into_response()
    } else {
        (StatusCode::OK, Json(json!({ "status": "ignored", "event": event_type }))).into_response()
    }
}

#[tokio::test]
async fn test_m2_hermes_webhook_v2_wire_compat() {
    let (ts, sam) = live_plop();
    let secret = "hermes-framework-shared-secret-v2";
    let mock = HermesMock {
        secret: secret.into(),
        now_unix: ts.state.clock.unix(),
        events: Arc::new(Mutex::new(vec![])),
    };
    let hermes_router = Router::new()
        .route("/webhooks/plop", post(hermes_webhook_handler))
        .with_state(mock.clone());
    let listener = tokio::net::TcpListener::bind("127.0.0.1:0").await.unwrap();
    let hermes_url = format!("http://{}/webhooks/plop", listener.local_addr().unwrap());
    tokio::spawn(async move {
        let _ = axum::serve(listener, hermes_router).await;
    });

    let (worker_id, _) = ts.mint(&sam, "mcp", &["read", "draft"], &["*"], &["private", "household"]);
    attach_policy(&ts, &sam.session, "home", &worker_id, "worker", json!(["*"])).await;

    let wh = ts
        .post(
            "/api/v1/households/home/agents/webhooks",
            Cred::Bearer(&sam.session),
            &json!({
                "agent_token_id": worker_id,
                "label": "Framework Desktop",
                "url": hermes_url,
                "secret": secret,
                "current_password": PASSWORD
            }),
        )
        .await;
    assert_eq!(wh.code(), 201, "{}", wh.json);
    let wh_id = wh.json["id"].as_str().unwrap();

    // Ping passes Hermes V2 bare-hex check and returns 200 ignored.
    let ping = ts
        .post(
            &format!("/api/v1/households/home/agents/webhooks/{wh_id}/ping"),
            Cred::Bearer(&sam.session),
            &json!({}),
        )
        .await;
    assert_eq!(ping.code(), 200, "{}", ping.json);
    assert_eq!(ping.json["ok"], json!(true));
    assert_eq!(ping.json["status"], json!("ok (200)"));

    // Job wake passes Hermes V2 bare-hex check, matches event_type == "job.waiting", returns 202.
    let tag = create_tag(
        &ts,
        Cred::Bearer(&sam.session),
        "home",
        json!({
            "slug": "paycheck",
            "name": "Paycheck",
            "instructions": "PRIVATE_INSTR",
            "notes": "PRIVATE_TAG_NOTE"
        }),
    )
    .await;
    let job = create_job(
        &ts,
        Cred::Bearer(&sam.session),
        "home",
        json!({ "tag_id": tag["id"], "note": "SENSITIVE_PAY_AMOUNT_9999" }),
    )
    .await;
    let jid = job["id"].as_str().unwrap();
    ts.run_jobs().await;

    let list = ts.get("/api/v1/households/home/agents/webhooks", Cred::Bearer(&sam.session)).await;
    assert_eq!(list.json["webhooks"][0]["last_status"], json!("ok (202)"));

    let events = mock.events.lock().unwrap().clone();
    assert_eq!(events.len(), 2);
    assert_eq!(events[0].0, "ping");
    assert_eq!(events[1].0, "job.waiting");
    let wake_str = events[1].1.to_string();
    assert_eq!(events[1].1["job_id"], json!(jid));
    assert!(!wake_str.contains("SENSITIVE_PAY_AMOUNT_9999"));
    assert!(!wake_str.contains("PRIVATE_INSTR"));
    assert!(!wake_str.contains("PRIVATE_TAG_NOTE"));
}

type PaystubStore = Arc<Mutex<Vec<(String, Vec<u8>)>>>;

#[derive(Clone)]
struct FiatLifeMock {
    token: String,
    drafts: Arc<Mutex<Vec<Value>>>,
    paystubs: PaystubStore,
}

async fn fl_submit_paycheck(
    AxState(st): AxState<FiatLifeMock>,
    headers: HeaderMap,
    Json(body): Json<Value>,
) -> Response {
    if headers.get(header::AUTHORIZATION).and_then(|v| v.to_str().ok())
        != Some(&format!("Bearer {}", st.token))
    {
        return (StatusCode::UNAUTHORIZED, Json(json!({ "error": "unauthorized" }))).into_response();
    }
    let parse_cents = |v: Option<&Value>| -> Option<i64> {
        let s = v?.as_str()?;
        let (whole, frac) = s.split_once('.').unwrap_or((s, "00"));
        let neg = whole.starts_with('-');
        let w: i64 = whole.trim_start_matches('-').parse().ok()?;
        let f_str = format!("{frac:0<2}");
        let f: i64 = f_str[..2].parse().ok()?;
        let abs = w * 100 + f;
        Some(if neg { -abs } else { abs })
    };
    let sum_lines = |key: &str| -> i64 {
        body.get(key)
            .and_then(Value::as_array)
            .map(|a| a.iter().filter_map(|l| parse_cents(l.get("amount"))).sum())
            .unwrap_or(0)
    };
    let (Some(gross), Some(net)) = (parse_cents(body.get("gross_pay")), parse_cents(body.get("net_pay"))) else {
        return (StatusCode::BAD_REQUEST, Json(json!({ "error": "invalid amount" }))).into_response();
    };
    let earned = sum_lines("earnings");
    let taxed = sum_lines("taxes");
    let pre = sum_lines("pre_tax_deductions");
    let post = sum_lines("post_tax_deductions");
    if earned != gross || gross - taxed - pre - post != net {
        return (StatusCode::BAD_REQUEST, Json(json!({ "error": "lines do not add up" }))).into_response();
    }
    let draft_id = "019c0000-0000-7000-8000-000000000001".to_string();
    st.drafts.lock().unwrap().push(body);
    (
        StatusCode::OK,
        Json(json!({
            "draft_id": draft_id,
            "already_logged": [],
            "already_waiting": [],
            "attach_paystub": {
                "method": "POST",
                "path": format!("/api/v1/households/home/paycheck-drafts/{draft_id}/paystub?name=paystub.pdf")
            }
        })),
    )
        .into_response()
}

async fn fl_attach_paystub(
    AxState(st): AxState<FiatLifeMock>,
    Path(id): Path<String>,
    headers: HeaderMap,
    body: Bytes,
) -> Response {
    if headers.get(header::AUTHORIZATION).and_then(|v| v.to_str().ok())
        != Some(&format!("Bearer {}", st.token))
    {
        return (StatusCode::UNAUTHORIZED, Json(json!({ "error": "unauthorized" }))).into_response();
    }
    st.paystubs.lock().unwrap().push((id.clone(), body.to_vec()));
    (StatusCode::OK, Json(json!({ "draft_id": id, "bytes": body.len() }))).into_response()
}

#[tokio::test]
async fn test_m2_paycheck_end_to_end_fiatlife() {
    let (ts, sam) = live_plop();
    let plop_url = spawn_plop(&ts).await;

    let fl_token = "fiatlife-scoped-draft-key-only";
    let fl_mock = FiatLifeMock {
        token: fl_token.into(),
        drafts: Arc::new(Mutex::new(vec![])),
        paystubs: Arc::new(Mutex::new(vec![])),
    };
    let fl_router = Router::new()
        .route("/api/v1/households/home/paycheck-drafts", post(fl_submit_paycheck))
        .route("/api/v1/households/home/paycheck-drafts/:id/paystub", post(fl_attach_paystub))
        .with_state(fl_mock.clone());
    let fl_listener = tokio::net::TcpListener::bind("127.0.0.1:0").await.unwrap();
    let fl_url = format!("http://{}", fl_listener.local_addr().unwrap());
    tokio::spawn(async move {
        let _ = axum::serve(fl_listener, fl_router).await;
    });

    // Sam configures #paycheck tag with skill_hint and private notes.
    let tag = create_tag(
        &ts,
        Cred::Bearer(&sam.session),
        "home",
        json!({
            "slug": "paycheck",
            "name": "Paycheck",
            "skill_hint": "fiatlife-paycheck",
            "expects_review": true,
            "instructions": "Flag deductions over 10%",
            "notes": "Employer uses ADP"
        }),
    )
    .await;
    let job = create_job(
        &ts,
        Cred::Bearer(&sam.session),
        "home",
        json!({ "tag_id": tag["id"], "note": "Dec 25 paycheck" }),
    )
    .await;
    let jid = job["id"].as_str().unwrap();

    let pdf_bytes = b"%PDF-1.4\n1 0 obj\n<< /Type /Catalog >>\nendobj\n%%EOF\n";
    let up = ts
        .send_bytes(
            "POST",
            &format!("/api/v1/households/home/jobs/{jid}/files?name=dec25_paystub.pdf"),
            Cred::Bearer(&sam.session),
            Some(pdf_bytes),
            Some("application/pdf"),
        )
        .await;
    assert_eq!(up.code(), 201, "{}", up.json);
    let fid = up.json["id"].as_str().unwrap();
    let pdf_sha = sha256_hex(pdf_bytes);

    let (hermes_id, hermes_token) = ts.mint(&sam, "mcp", &["read", "draft"], &["*"], &["private", "household"]);
    attach_policy(&ts, &sam.session, "home", &hermes_id, "worker", json!(["*"])).await;

    // 1. Hermes lists & claims job via /mcp.
    let waiting = parse_mcp_json(
        &ts.post("/mcp", Cred::Bearer(&hermes_token), &mcp_call(1, "list_waiting_jobs", json!({ "household": "home" })))
            .await
            .json,
    );
    assert_eq!(waiting["jobs"][0]["id"], json!(jid));

    let claim = parse_mcp_json(
        &ts.post(
            "/mcp",
            Cred::Bearer(&hermes_token),
            &mcp_call(2, "claim_job", json!({ "household": "home", "job_id": jid })),
        )
        .await
        .json,
    );
    assert_eq!(claim["trusted_tag_instructions"]["skill_hint"], json!("fiatlife-paycheck"));
    assert_eq!(claim["trusted_tag_instructions"]["expects_review"], json!(true));
    assert!(!claim.to_string().contains("Employer uses ADP"));
    let lease = claim["lease_token"].as_str().unwrap();

    let file_info = parse_mcp_json(
        &ts.post(
            "/mcp",
            Cred::Bearer(&hermes_token),
            &mcp_call(3, "get_job_file_url", json!({ "household": "home", "job_id": jid, "file_id": fid })),
        )
        .await
        .json,
    );
    let dl_path = file_info["download_path"].as_str().unwrap().to_string();

    // 2. Run real plop_fetch.py script against live loopback Plop.
    let tmp = TempDir::new("plop-m2-pay");
    let local_pdf = tmp.path().join("dec25_paystub.pdf");
    let (code, stdout, stderr) = run_py(
        "agents/hermes/skills/plop-worker/scripts/plop_fetch.py",
        vec![dl_path, local_pdf.to_string_lossy().into(), "--expect-sha256".into(), pdf_sha.clone()],
        vec![("PLOP_URL".into(), plop_url.clone()), ("PLOP_TOKEN".into(), hermes_token.clone())],
        None,
    )
    .await;
    assert_eq!(code, 0, "plop_fetch failed: {stderr}");
    let fetched: Value = serde_json::from_str(&stdout).unwrap();
    assert_eq!(fetched["sha256"], json!(pdf_sha));
    assert_eq!(std::fs::read(&local_pdf).unwrap(), pdf_bytes);

    // 3. FiatLife rejects Plop's token (401) and rejects mismatched math (400).
    let client = reqwest::Client::new();
    let bad_tok = client
        .post(format!("{fl_url}/api/v1/households/home/paycheck-drafts"))
        .bearer_auth(&hermes_token)
        .json(&json!({ "pay_date": "2026-12-25", "gross_pay": "100.00", "net_pay": "80.00", "earnings": [{ "label": "Regular", "amount": "100.00" }], "taxes": [{ "label": "Federal income tax", "amount": "20.00" }] }))
        .send()
        .await
        .unwrap();
    assert_eq!(bad_tok.status().as_u16(), 401);

    let bad_math = client
        .post(format!("{fl_url}/api/v1/households/home/paycheck-drafts"))
        .bearer_auth(fl_token)
        .json(&json!({ "pay_date": "2026-12-25", "gross_pay": "100.00", "net_pay": "79.00", "earnings": [{ "label": "Regular", "amount": "100.00" }], "taxes": [{ "label": "Federal income tax", "amount": "20.00" }] }))
        .send()
        .await
        .unwrap();
    assert_eq!(bad_math.status().as_u16(), 400);

    // 4. Submit cent-exact paycheck draft using FiatLife's own key.
    let fl_resp: Value = client
        .post(format!("{fl_url}/api/v1/households/home/paycheck-drafts"))
        .bearer_auth(fl_token)
        .json(&json!({
            "pay_date": "2026-12-25",
            "gross_pay": "4500.00",
            "net_pay": "3412.80",
            "earnings": [{ "label": "Regular", "amount": "4500.00", "hours": 80 }],
            "taxes": [{ "label": "Federal income tax", "amount": "787.20" }],
            "pre_tax_deductions": [{ "label": "401(k)", "amount": "300.00" }],
            "notes": "Pay period 2026-12-11 to 2026-12-24"
        }))
        .send()
        .await
        .unwrap()
        .json()
        .await
        .unwrap();
    let draft_id = fl_resp["draft_id"].as_str().unwrap();
    let attach_path = fl_resp["attach_paystub"]["path"].as_str().unwrap().to_string();

    // 5. Run real attach_paystub.py script against live loopback FiatLife mock.
    let (acode, _astdout, astderr) = run_py(
        "agents/hermes/skills/fiatlife-paycheck/scripts/attach_paystub.py",
        vec![attach_path, local_pdf.to_string_lossy().into(), "--name".into(), "dec25_paystub.pdf".into()],
        vec![("FIATLIFE_URL".into(), fl_url.clone()), ("FIATLIFE_TOKEN".into(), fl_token.into())],
        None,
    )
    .await;
    assert_eq!(acode, 0, "attach_paystub failed: {astderr}");
    {
        let stubs = fl_mock.paystubs.lock().unwrap();
        assert_eq!(stubs.len(), 1);
        assert_eq!(stubs[0].0, draft_id);
        assert_eq!(stubs[0].1, pdf_bytes);
    }

    // 6. Complete Plop job as needs_review -> Sam marks done.
    let done = parse_mcp_json(
        &ts.post(
            "/mcp",
            Cred::Bearer(&hermes_token),
            &mcp_call(
                4,
                "complete_job",
                json!({
                    "household": "home",
                    "job_id": jid,
                    "lease_token": lease,
                    "status": "needs_review",
                    "result_summary": "Draft ready: Dec 25 paycheck (Net $3,412.80)",
                    "target_app": "fiatlife",
                    "target_ref": format!("fiatlife:draft:{draft_id}"),
                    "target_path": "/paychecks/review"
                }),
            ),
        )
        .await
        .json,
    );
    assert_eq!(done["status"], json!("needs_review"));
    assert_eq!(done["target_path"], json!("/paychecks/review"));

    let review = ts
        .post(&format!("/api/v1/households/home/jobs/{jid}/review-done"), Cred::Bearer(&sam.session), &json!({}))
        .await;
    assert_eq!(review.code(), 200);
    assert_eq!(review.json["status"], json!("done"));
}

#[derive(Clone)]
struct CypherLogMock {
    token: String,
    drafts: Arc<Mutex<Vec<Value>>>,
}

async fn cl_create_draft(
    AxState(st): AxState<CypherLogMock>,
    headers: HeaderMap,
    Json(body): Json<Value>,
) -> Response {
    if headers.get(header::AUTHORIZATION).and_then(|v| v.to_str().ok())
        != Some(&format!("Bearer {}", st.token))
    {
        return (StatusCode::UNAUTHORIZED, Json(json!({ "error": "unauthorized" }))).into_response();
    }
    let rtype = body.get("record_type").and_then(Value::as_str).unwrap_or("").to_string();
    let content = body.get("content").cloned().unwrap_or(Value::Null);
    if rtype == "warranty" {
        let lifetime = content.get("is_lifetime").and_then(Value::as_bool).unwrap_or(false);
        let has_end = content.get("end_date").is_some_and(|v| !v.is_null());
        if lifetime && has_end {
            return (StatusCode::BAD_REQUEST, Json(json!({ "error": "lifetime warranty cannot have end_date" }))).into_response();
        }
    }
    let id = format!("019d0000-0000-7000-8000-{:012}", st.drafts.lock().unwrap().len() + 1);
    st.drafts.lock().unwrap().push(body);
    (StatusCode::CREATED, Json(json!({ "id": id, "record_type": rtype }))).into_response()
}

#[tokio::test]
async fn test_m2_warranty_end_to_end_cypherlog() {
    let (ts, sam) = live_plop();
    let plop_url = spawn_plop(&ts).await;

    let cl_token = "cypherlog-scoped-draft-key-only";
    let cl_mock = CypherLogMock {
        token: cl_token.into(),
        drafts: Arc::new(Mutex::new(vec![])),
    };
    let cl_router = Router::new()
        .route("/api/v1/households/home/drafts", post(cl_create_draft))
        .with_state(cl_mock.clone());
    let cl_listener = tokio::net::TcpListener::bind("127.0.0.1:0").await.unwrap();
    let cl_url = format!("http://{}", cl_listener.local_addr().unwrap());
    tokio::spawn(async move {
        let _ = axum::serve(cl_listener, cl_router).await;
    });

    let tag = create_tag(
        &ts,
        Cred::Bearer(&sam.session),
        "home",
        json!({
            "slug": "warranty",
            "name": "Warranty",
            "skill_hint": "cypherlog-warranty",
            "expects_review": true,
            "instructions": "Extract model, serial, and end date"
        }),
    )
    .await;
    let job = create_job(&ts, Cred::Bearer(&sam.session), "home", json!({ "tag_id": tag["id"], "note": "LG washer" })).await;
    let jid = job["id"].as_str().unwrap();

    let png_bytes = b"\x89PNG\r\n\x1a\n\x00\x00\x00\rIHDR";
    let up = ts
        .send_bytes(
            "POST",
            &format!("/api/v1/households/home/jobs/{jid}/files?name=washer_warranty.png"),
            Cred::Bearer(&sam.session),
            Some(png_bytes),
            Some("image/png"),
        )
        .await;
    assert_eq!(up.code(), 201);
    let fid = up.json["id"].as_str().unwrap();

    let (hermes_id, hermes_token) = ts.mint(&sam, "mcp", &["read", "draft"], &["*"], &["private", "household"]);
    attach_policy(&ts, &sam.session, "home", &hermes_id, "worker", json!(["*"])).await;

    let claim = parse_mcp_json(
        &ts.post("/mcp", Cred::Bearer(&hermes_token), &mcp_call(1, "claim_job", json!({ "household": "home", "job_id": jid })))
            .await
            .json,
    );
    assert_eq!(claim["trusted_tag_instructions"]["skill_hint"], json!("cypherlog-warranty"));
    let lease = claim["lease_token"].as_str().unwrap();

    let info = parse_mcp_json(
        &ts.post(
            "/mcp",
            Cred::Bearer(&hermes_token),
            &mcp_call(2, "get_job_file_url", json!({ "household": "home", "job_id": jid, "file_id": fid })),
        )
        .await
        .json,
    );
    let tmp = TempDir::new("plop-m2-war");
    let local_png = tmp.path().join("washer_warranty.png");
    let (code, _, stderr) = run_py(
        "agents/hermes/skills/plop-worker/scripts/plop_fetch.py",
        vec![info["download_path"].as_str().unwrap().into(), local_png.to_string_lossy().into()],
        vec![("PLOP_URL".into(), plop_url), ("PLOP_TOKEN".into(), hermes_token.clone())],
        None,
    )
    .await;
    assert_eq!(code, 0, "plop_fetch failed: {stderr}");
    assert_eq!(std::fs::read(&local_png).unwrap(), png_bytes);

    let client = reqwest::Client::new();
    // CypherLog rejects Plop's token (401).
    assert_eq!(
        client
            .post(format!("{cl_url}/api/v1/households/home/drafts"))
            .bearer_auth(&hermes_token)
            .json(&json!({ "record_type": "item", "content": { "name": "LG Washer" } }))
            .send()
            .await
            .unwrap()
            .status()
            .as_u16(),
        401
    );

    // Submit item + warranty drafts with CypherLog's own key.
    let item_res = client
        .post(format!("{cl_url}/api/v1/households/home/drafts"))
        .bearer_auth(cl_token)
        .json(&json!({
            "record_type": "item",
            "content": { "name": "LG Front-Load Washer", "category": "appliance", "manufacturer": "LG", "model_number": "WM4000HWA" }
        }))
        .send()
        .await
        .unwrap();
    assert_eq!(item_res.status().as_u16(), 201);

    let war_res: Value = client
        .post(format!("{cl_url}/api/v1/households/home/drafts"))
        .bearer_auth(cl_token)
        .json(&json!({
            "record_type": "warranty",
            "content": { "name": "LG 1-Year Limited Warranty", "warranty_type": "manufacturer", "end_date": "2027-12-28", "is_lifetime": false }
        }))
        .send()
        .await
        .unwrap()
        .json()
        .await
        .unwrap();
    let war_id = war_res["id"].as_str().unwrap();

    // Save Markdown summary drop linked to the job.
    let _drop = parse_mcp_json(
        &ts.post(
            "/mcp",
            Cred::Bearer(&hermes_token),
            &mcp_call(
                3,
                "drop_document",
                json!({
                    "household": "home",
                    "title": "LG Washer Warranty Summary",
                    "source_job_id": jid,
                    "filename": "warranty-summary.md",
                    "content": "# LG Washer\n\nModel: WM4000HWA\nEnds: 2027-12-28\n"
                }),
            ),
        )
        .await
        .json,
    );

    let _done = parse_mcp_json(
        &ts.post(
            "/mcp",
            Cred::Bearer(&hermes_token),
            &mcp_call(
                4,
                "complete_job",
                json!({
                    "household": "home",
                    "job_id": jid,
                    "lease_token": lease,
                    "status": "needs_review",
                    "result_summary": "Item + warranty drafts created in CypherLog",
                    "target_app": "cypherlog",
                    "target_ref": format!("cypherlog:draft:{war_id}"),
                    "target_path": "/drafts"
                }),
            ),
        )
        .await
        .json,
    );

    let jget = ts.get(&format!("/api/v1/households/home/jobs/{jid}"), Cred::Bearer(&sam.session)).await;
    assert_eq!(jget.code(), 200);
    assert_eq!(jget.json["status"], json!("needs_review"));
    assert_eq!(jget.json["target_path"], json!("/drafts"));
    assert_eq!(jget.json["output_drops"].as_array().unwrap().len(), 1);
    assert_eq!(cl_mock.drafts.lock().unwrap().len(), 2);
}

#[tokio::test]
async fn test_m2_drop_only_gemini_and_offline_catchup() {
    let (ts, sam) = live_plop();
    let plop_url = spawn_plop(&ts).await;

    // 1. Isolated drop_only token for Gemini.
    let (gemini_id, gemini_token) = ts.mint(&sam, "api", &["read", "draft"], &["*"], &["private", "household"]);
    attach_policy(&ts, &sam.session, "home", &gemini_id, "drop_only", json!([])).await;
    assert_eq!(
        ts.post("/mcp", Cred::Bearer(&gemini_token), &json!({ "jsonrpc": "2.0", "id": 1, "method": "tools/list", "params": {} }))
            .await
            .code(),
        403
    );
    assert_eq!(ts.get("/api/v1/households/home/jobs/waiting", Cred::Bearer(&gemini_token)).await.code(), 404);

    // Run real plop_drop.py with --stdin-name.
    let (c1, out1, err1) = run_py(
        "agents/drop-only/plop_drop.py",
        vec!["--title".into(), "Japan Rail Notes".into(), "--stdin-name".into(), "japan-rail.md".into()],
        vec![
            ("PLOP_URL".into(), plop_url.clone()),
            ("PLOP_DROP_TOKEN".into(), gemini_token.clone()),
            ("PLOP_HOUSEHOLD".into(), "home".into()),
        ],
        Some(b"# Japan Rail\n\nTake the Nozomi.\n".to_vec()),
    )
    .await;
    assert_eq!(c1, 0, "plop_drop stdin failed: {err1}");
    let d1: Value = serde_json::from_str(&out1).unwrap();
    assert_eq!(d1["source_agent_mode"], json!("drop_only"));

    // Run real plop_drop.py with binary PDF --file.
    let tmp = TempDir::new("plop-m2-drop");
    let pdf_path = tmp.path().join("checklist.pdf");
    let pdf_bytes = b"%PDF-1.4\n%%EOF\n";
    std::fs::write(&pdf_path, pdf_bytes).unwrap();
    let (c2, out2, err2) = run_py(
        "agents/drop-only/plop_drop.py",
        vec!["--title".into(), "Tax Prep".into(), "--file".into(), pdf_path.to_string_lossy().into()],
        vec![
            ("PLOP_URL".into(), plop_url.clone()),
            ("PLOP_DROP_TOKEN".into(), gemini_token),
            ("PLOP_HOUSEHOLD".into(), "home".into()),
        ],
        None,
    )
    .await;
    assert_eq!(c2, 0, "plop_drop file failed: {err2}");
    let d2: Value = serde_json::from_str(&out2).unwrap();
    let d2_id = d2["id"].as_str().unwrap();
    let d2_fid = d2["files"][0]["id"].as_str().unwrap();

    let dl = ts
        .get(&format!("/api/v1/households/home/drops/{d2_id}/files/{d2_fid}?download=1"), Cred::Bearer(&sam.session))
        .await;
    assert_eq!(dl.code(), 200);
    assert_eq!(dl.body.as_ref(), pdf_bytes);
    assert_eq!(dl.headers.get("x-content-type-options").unwrap(), "nosniff");
    assert_eq!(dl.headers.get("content-security-policy").unwrap(), "sandbox; default-src 'none'");

    // 2. Worker binary upload script + offline desktop catch-up.
    let (worker_id, worker_token) = ts.mint(&sam, "mcp", &["read", "draft"], &["*"], &["private", "household"]);
    attach_policy(&ts, &sam.session, "home", &worker_id, "worker", json!(["*"])).await;

    let (c3, out3, err3) = run_py(
        "agents/hermes/skills/plop-worker/scripts/plop_upload_drop.py",
        vec!["--title".into(), "Worker PDF".into(), "--file".into(), pdf_path.to_string_lossy().into()],
        vec![
            ("PLOP_URL".into(), plop_url),
            ("PLOP_TOKEN".into(), worker_token.clone()),
            ("PLOP_HOUSEHOLD".into(), "home".into()),
        ],
        None,
    )
    .await;
    assert_eq!(c3, 0, "plop_upload_drop failed: {err3}");
    let d3: Value = serde_json::from_str(&out3).unwrap();
    assert_eq!(d3["files"].as_array().unwrap().len(), 1);

    // Reserve and immediately drop a loopback listener to get a guaranteed-refused port.
    let dead_port = {
        let l = std::net::TcpListener::bind("127.0.0.1:0").unwrap();
        l.local_addr().unwrap().port()
    };
    let wh = ts
        .post(
            "/api/v1/households/home/agents/webhooks",
            Cred::Bearer(&sam.session),
            &json!({
                "agent_token_id": worker_id,
                "label": "Sleeping Framework",
                "url": format!("http://127.0.0.1:{dead_port}/webhooks/plop"),
                "secret": "sleeping-desktop-secret",
                "current_password": PASSWORD
            }),
        )
        .await;
    assert_eq!(wh.code(), 201);

    let j1 = create_job(&ts, Cred::Bearer(&sam.session), "home", json!({ "note": "First offline job" })).await;
    ts.advance(2);
    let j2 = create_job(&ts, Cred::Bearer(&sam.session), "home", json!({ "note": "Second offline job" })).await;
    ts.run_jobs().await;

    let list_wh = ts.get("/api/v1/households/home/agents/webhooks", Cred::Bearer(&sam.session)).await;
    let status = list_wh.json["webhooks"][0]["last_status"].as_str().unwrap();
    assert!(status.starts_with("offline ("), "expected offline status, got {status}");

    // Hermes wakes up later and drains both jobs in FIFO order via /mcp.
    let waiting = parse_mcp_json(
        &ts.post("/mcp", Cred::Bearer(&worker_token), &mcp_call(1, "list_waiting_jobs", json!({ "household": "home" })))
            .await
            .json,
    );
    let ids: Vec<&str> = waiting["jobs"].as_array().unwrap().iter().map(|j| j["id"].as_str().unwrap()).collect();
    assert_eq!(ids, vec![j1["id"].as_str().unwrap(), j2["id"].as_str().unwrap()]);
}
