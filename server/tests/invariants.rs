#![allow(non_snake_case)]

mod common;

use common::{attach_policy, create_job, create_tag, world};
use homebrew_server::config::Config;
use homebrew_server::testkit::{hidden_equals_missing_sweep, route_class_sweep, Cred, HiddenWorld};
use plop::net::url_allowed_admin;
use plop::webhooks::hmac_sha256_hex;
use serde_json::{json, Value};

#[tokio::test]
async fn test_route_class_sweep() {
    let w = world(Some("http://192.168.1.50:8000/v1/audio/transcriptions"));
    let n = route_class_sweep(&w.ts, "home", &w.sam, &w.admin).await;
    assert!(n > 50, "expected thorough route sweep, ran {n}");
}

#[tokio::test]
async fn test_hidden_equals_missing_sweep() {
    let w = world(None);
    let sam_tag = create_tag(
        &w.ts,
        Cred::Bearer(&w.sam.session),
        "home",
        json!({ "slug": "paycheck", "name": "Paycheck", "instructions": "secret", "notes": "private note" }),
    )
    .await;
    let sam_job = create_job(
        &w.ts,
        Cred::Bearer(&w.sam.session),
        "home",
        json!({ "tag_id": sam_tag["id"], "note": "my paystub" }),
    )
    .await;
    let (worker_id, worker_secret) = w.ts.mint(&w.sam, "api", &["read", "draft"], &["*"], &["private", "household"]);
    attach_policy(&w.ts, &w.sam.session, "home", &worker_id, "worker", json!(["*"])).await;
    let d_resp = w
        .ts
        .post(
            "/api/v1/households/home/drops/agent",
            Cred::Bearer(&worker_secret),
            &json!({ "title": "Private Drop", "visibility": "private", "files": [{ "name": "a.md", "content": "# hi" }] }),
        )
        .await;
    assert_eq!(d_resp.code(), 201, "{}", d_resp.json);
    let sam_drop = d_resp.json;

    // Other household records owned by a separate non-admin outsider.
    let outsider = w.ts.person("outsider", false);
    w.ts.household("outsider", &outsider);
    let other_tag = create_tag(
        &w.ts,
        Cred::Bearer(&outsider.session),
        "outsider",
        json!({ "slug": "other-tag", "name": "Other" }),
    )
    .await;
    let other_job = create_job(
        &w.ts,
        Cred::Bearer(&outsider.session),
        "outsider",
        json!({ "tag_id": other_tag["id"], "note": "other note" }),
    )
    .await;
    let (ow_id, ow_secret) = w.ts.mint(&outsider, "api", &["read", "draft"], &["*"], &["private", "household"]);
    attach_policy(&w.ts, &outsider.session, "outsider", &ow_id, "worker", json!(["*"])).await;
    let od = w
        .ts
        .post(
            "/api/v1/households/outsider/drops/agent",
            Cred::Bearer(&ow_secret),
            &json!({ "title": "Other Drop", "visibility": "private" }),
        )
        .await;
    assert_eq!(od.code(), 201);

    let hw = HiddenWorld {
        slug: "home".into(),
        other_slug: "outsider".into(),
        viewer: w.partner.clone(),
        owner: w.sam.clone(),
        admin: w.admin.clone(),
        hidden: vec![
            ("tag", "tags", sam_tag["id"].as_str().unwrap().into(), other_tag["id"].as_str().unwrap().into()),
            ("job", "jobs", sam_job["id"].as_str().unwrap().into(), other_job["id"].as_str().unwrap().into()),
            ("drop", "drops", sam_drop["id"].as_str().unwrap().into(), od.json["id"].as_str().unwrap().into()),
        ],
    };
    let comparisons = hidden_equals_missing_sweep(&w.ts, &hw).await;
    assert!(comparisons > 40, "expected many comparisons, ran {comparisons}");
}

#[tokio::test]
async fn test_p1_human_only_tags_and_private_notes() {
    let w = world(None);
    let secret_note = "PRIVATE_PERSONAL_TAG_NOTE_XYZ";
    let tag = create_tag(
        &w.ts,
        Cred::Bearer(&w.sam.session),
        "home",
        json!({
            "slug": "paycheck",
            "name": "Paycheck",
            "instructions": "Parse gross and net",
            "notes": secret_note,
            "skill_hint": "fiatlife-paycheck",
            "expects_review": true
        }),
    )
    .await;
    let tag_id = tag["id"].as_str().unwrap();
    assert_eq!(tag["notes"], json!(secret_note));

    // Paired device token CAN create and edit tags.
    let (_dev_id, dev_secret) = w.ts.mint(&w.sam, "device", &["read", "write"], &["*"], &["private", "household"]);
    let dev_tag = create_tag(
        &w.ts,
        Cred::Bearer(&dev_secret),
        "home",
        json!({ "slug": "warranty", "name": "Warranty", "instructions": "Extract serial", "notes": "dev personal" }),
    )
    .await;
    let r = w
        .ts
        .patch(
            &format!("/api/v1/households/home/tags/{}", dev_tag["id"].as_str().unwrap()),
            Cred::Bearer(&dev_secret),
            &json!({ "expected_version": 1, "name": "Warranty Card" }),
        )
        .await;
    assert_eq!(r.code(), 200, "device edit failed: {}", r.json);

    // API and MCP tokens CANNOT create, edit, delete, restore, or draft tags.
    let (_api_id, api_secret) = w.ts.mint(&w.sam, "api", &["read", "draft", "write"], &["*"], &["private", "household"]);
    let (mcp_id, mcp_secret) = w.ts.mint(&w.sam, "mcp", &["read", "draft"], &["*"], &["private", "household"]);
    attach_policy(&w.ts, &w.sam.session, "home", &mcp_id, "worker", json!(["*"])).await;

    for cred in [Cred::Bearer(&api_secret), Cred::Bearer(&mcp_secret)] {
        assert_eq!(
            w.ts.post("/api/v1/households/home/tags", cred, &json!({ "slug": "evil", "name": "Evil" })).await.code(),
            403
        );
        assert_eq!(
            w.ts.patch(
                &format!("/api/v1/households/home/tags/{tag_id}"),
                cred,
                &json!({ "expected_version": 1, "instructions": "hacked" }),
            )
            .await
            .code(),
            403
        );
        assert_eq!(
            w.ts.delete(&format!("/api/v1/households/home/tags/{tag_id}"), cred).await.code(),
            403
        );
        assert_eq!(
            w.ts.post(&format!("/api/v1/households/home/tags/{tag_id}/restore"), cred, &json!({})).await.code(),
            403
        );
        // Drafts are closed on tag type -> 400 validation error: record_type.
        let dr = w
            .ts
            .post(
                "/api/v1/households/home/drafts",
                cred,
                &json!({ "record_type": "tag", "content": { "slug": "drafted", "name": "Drafted" } }),
            )
            .await;
        assert_eq!(dr.code(), 400, "draft on tag should be rejected: {}", dr.json);
    }

    // Create a job with the tag and verify instructions snapshot omits notes.
    let job = create_job(&w.ts, Cred::Bearer(&w.sam.session), "home", json!({ "tag_id": tag_id, "note": "Q4 stub" })).await;
    assert_eq!(job["instructions_snapshot"], json!("Parse gross and net"));

    // tags.notes must NEVER appear on any agent read, feed, record, search, claim, or MCP tool.
    let r = w.ts.get("/api/v1/households/home/tags", Cred::Bearer(&mcp_secret)).await;
    assert_eq!(r.code(), 200);
    assert!(!r.body.windows(secret_note.len()).any(|s| s == secret_note.as_bytes()));

    let r = w.ts.get(&format!("/api/v1/households/home/tags/{tag_id}"), Cred::Bearer(&mcp_secret)).await;
    assert_eq!(r.code(), 200);
    assert!(r.json.get("notes").is_none());

    let r = w.ts.get("/api/v1/households/home/agent/tags", Cred::Bearer(&mcp_secret)).await;
    assert_eq!(r.code(), 200);
    assert!(!String::from_utf8_lossy(&r.body).contains(secret_note));

    let r = w.ts.get(&format!("/api/v1/records/plop:tag:{tag_id}"), Cred::Bearer(&mcp_secret)).await;
    assert_eq!(r.code(), 200);
    assert!(r.json.get("notes").is_none());

    let r = w.ts.get("/api/v1/households/home/changes", Cred::Bearer(&mcp_secret)).await;
    assert_eq!(r.code(), 200);
    assert!(!String::from_utf8_lossy(&r.body).contains(secret_note));

    let r = w.ts.get(&format!("/api/v1/households/home/search?q={secret_note}"), Cred::Bearer(&mcp_secret)).await;
    assert_eq!(r.code(), 200);
    assert_eq!(r.json["results"], json!([]));

    let claim = w
        .ts
        .post(&format!("/api/v1/households/home/jobs/{}/claim", job["id"].as_str().unwrap()), Cred::Bearer(&mcp_secret), &json!({}))
        .await;
    assert_eq!(claim.code(), 200);
    assert!(!String::from_utf8_lossy(&claim.body).contains(secret_note));
}

#[tokio::test]
async fn test_p2_drop_only_isolation() {
    let w = world(None);
    let tag = create_tag(&w.ts, Cred::Bearer(&w.sam.session), "home", json!({ "slug": "paycheck", "name": "Paycheck" })).await;
    let job = create_job(&w.ts, Cred::Bearer(&w.sam.session), "home", json!({ "tag_id": tag["id"], "note": "secret paystub" })).await;
    let job_id = job["id"].as_str().unwrap();

    // Mint token with read+draft, then bind drop_only policy -> must strip read atomically.
    let (gemini_id, gemini_secret) = w.ts.mint(&w.sam, "api", &["read", "draft"], &["*"], &["private", "household"]);
    let pol = attach_policy(&w.ts, &w.sam.session, "home", &gemini_id, "drop_only", json!([])).await;
    assert_eq!(pol["scopes"], json!(["draft"]));
    let stored_scopes: String = w.ts.sql(|c| {
        c.query_row("SELECT scopes_json FROM auth_tokens WHERE id = ?1", [&gemini_id], |r| r.get(0)).unwrap()
    });
    assert_eq!(stored_scopes, r#"["draft"]"#);

    // Generic crate GET routes refuse with 403.
    for path in [
        "/api/v1/households/home/tags",
        "/api/v1/households/home/jobs",
        "/api/v1/households/home/drops",
        "/api/v1/households/home/search?q=secret",
        "/api/v1/households/home/changes",
        &format!("/api/v1/records/plop:job:{job_id}"),
    ] {
        assert_eq!(w.ts.get(path, Cred::Bearer(&gemini_secret)).await.code(), 403, "{path}");
    }

    // Plop agent read/claim routes refuse with 404 (hidden == missing).
    assert_eq!(w.ts.get("/api/v1/households/home/agent/tags", Cred::Bearer(&gemini_secret)).await.code(), 404);
    assert_eq!(w.ts.get("/api/v1/households/home/jobs/waiting", Cred::Bearer(&gemini_secret)).await.code(), 404);
    assert_eq!(
        w.ts.post(&format!("/api/v1/households/home/jobs/{job_id}/claim"), Cred::Bearer(&gemini_secret), &json!({})).await.code(),
        404
    );

    // Refuses source_job_id with 404.
    let bad = w
        .ts
        .post(
            "/api/v1/households/home/drops/agent",
            Cred::Bearer(&gemini_secret),
            &json!({ "title": "Sneaky", "source_job_id": job_id }),
        )
        .await;
    assert_eq!(bad.code(), 404, "drop_only must not probe source_job_id: {}", bad.json);

    // Standalone drop + binary file upload succeed.
    let drop = w
        .ts
        .post(
            "/api/v1/households/home/drops/agent",
            Cred::Bearer(&gemini_secret),
            &json!({ "title": "Japan Rail Notes", "summary": "Research summary" }),
        )
        .await;
    assert_eq!(drop.code(), 201, "{}", drop.json);
    assert_eq!(drop.json["source_agent_mode"], json!("drop_only"));
    let drop_id = drop.json["id"].as_str().unwrap();

    let up = w
        .ts
        .send_bytes(
            "POST",
            &format!("/api/v1/households/home/drops/{drop_id}/files?name=notes.md&mime=text/html"),
            Cred::Bearer(&gemini_secret),
            Some(b"# Japan Rail\n\n<script>alert(1)</script>"),
            Some("text/html"),
        )
        .await;
    assert_eq!(up.code(), 201, "{}", up.json);
    // display_mime must NEVER accept text/html; falls back to filename extension text/markdown.
    assert_eq!(up.json["display_mime"], json!("text/markdown"));
    let fid = up.json["id"].as_str().unwrap();

    // Human can view/download/keep/delete the drop.
    let dl = w
        .ts
        .get(&format!("/api/v1/households/home/drops/{drop_id}/files/{fid}?download=1"), Cred::Bearer(&w.sam.session))
        .await;
    assert_eq!(dl.code(), 200);
    assert_eq!(dl.headers.get("x-content-type-options").unwrap(), "nosniff");
    assert_eq!(dl.headers.get("content-security-policy").unwrap(), "sandbox; default-src 'none'");
    assert!(dl.headers.get("content-disposition").unwrap().to_str().unwrap().starts_with("attachment;"));
    assert!(dl.headers.get("cache-control").unwrap().to_str().unwrap().starts_with("private,"));

    let kept = w.ts.post(&format!("/api/v1/households/home/drops/{drop_id}/keep"), Cred::Bearer(&w.sam.session), &json!({})).await;
    assert_eq!(kept.code(), 200);
    assert_eq!(kept.json["state"], json!("kept"));
    assert!(kept.json["expires_utc"].is_null());

    assert_eq!(w.ts.delete(&format!("/api/v1/households/home/drops/{drop_id}"), Cred::Bearer(&w.sam.session)).await.code(), 204);
}

#[tokio::test]
async fn test_p3_p4_worker_tag_allowlist_and_default_deny() {
    let w = world(None);
    let pay_tag = create_tag(&w.ts, Cred::Bearer(&w.sam.session), "home", json!({ "slug": "paycheck", "name": "Paycheck" })).await;
    let sum_tag = create_tag(&w.ts, Cred::Bearer(&w.sam.session), "home", json!({ "slug": "summarize", "name": "Summarize" })).await;
    let pay_job = create_job(&w.ts, Cred::Bearer(&w.sam.session), "home", json!({ "tag_id": pay_tag["id"], "note": "pay" })).await;
    let sum_job = create_job(&w.ts, Cred::Bearer(&w.sam.session), "home", json!({ "tag_id": sum_tag["id"], "note": "sum" })).await;
    let untagged_job = create_job(&w.ts, Cred::Bearer(&w.sam.session), "home", json!({ "note": "untagged" })).await;

    let pay_jid = pay_job["id"].as_str().unwrap();
    let sum_jid = sum_job["id"].as_str().unwrap();
    let unf = untagged_job["id"].as_str().unwrap();

    let up = w
        .ts
        .send_bytes(
            "POST",
            &format!("/api/v1/households/home/jobs/{pay_jid}/files?name=stub.txt"),
            Cred::Bearer(&w.sam.session),
            Some(b"secret paystub bytes"),
            Some("text/plain"),
        )
        .await;
    assert_eq!(up.code(), 201);
    let pay_fid = up.json["id"].as_str().unwrap();

    // P4: unconfigured token with NO policy row -> 404 on every Plop agent route.
    let (_orphan_id, orphan_secret) = w.ts.mint(&w.sam, "api", &["read", "draft"], &["*"], &["private", "household"]);
    assert_eq!(w.ts.get("/api/v1/households/home/agent/tags", Cred::Bearer(&orphan_secret)).await.code(), 404);
    assert_eq!(w.ts.get("/api/v1/households/home/jobs/waiting", Cred::Bearer(&orphan_secret)).await.code(), 404);
    assert_eq!(w.ts.post(&format!("/api/v1/households/home/jobs/{sum_jid}/claim"), Cred::Bearer(&orphan_secret), &json!({})).await.code(), 404);
    assert_eq!(w.ts.post("/api/v1/households/home/drops/agent", Cred::Bearer(&orphan_secret), &json!({ "title": "Nope" })).await.code(), 404);
    assert_eq!(
        w.ts.get(&format!("/api/v1/households/home/agent/jobs/{pay_jid}/files/{pay_fid}"), Cred::Bearer(&orphan_secret)).await.code(),
        404
    );

    // P3: tag-restricted worker sees/claims ONLY summarize tag jobs; read scope stripped.
    let (narrow_id, narrow_secret) = w.ts.mint(&w.sam, "api", &["read", "draft"], &["*"], &["private", "household"]);
    let pol = attach_policy(&w.ts, &w.sam.session, "home", &narrow_id, "worker", json!([sum_tag["id"]])).await;
    assert_eq!(pol["scopes"], json!(["draft"]));

    // Generic crate reads blocked (403) because read scope was narrowed.
    assert_eq!(w.ts.get("/api/v1/households/home/jobs", Cred::Bearer(&narrow_secret)).await.code(), 403);
    assert_eq!(w.ts.get("/api/v1/households/home/search?q=pay", Cred::Bearer(&narrow_secret)).await.code(), 403);

    let waiting = w.ts.get("/api/v1/households/home/jobs/waiting", Cred::Bearer(&narrow_secret)).await;
    assert_eq!(waiting.code(), 200);
    let ids: Vec<&str> = waiting.json["jobs"].as_array().unwrap().iter().map(|j| j["id"].as_str().unwrap()).collect();
    assert_eq!(ids, vec![sum_jid]);

    let tags = w.ts.get("/api/v1/households/home/agent/tags", Cred::Bearer(&narrow_secret)).await;
    assert_eq!(tags.code(), 200);
    assert_eq!(tags.json["tags"].as_array().unwrap().len(), 1);
    assert_eq!(tags.json["tags"][0]["slug"], json!("summarize"));

    assert_eq!(w.ts.post(&format!("/api/v1/households/home/jobs/{pay_jid}/claim"), Cred::Bearer(&narrow_secret), &json!({})).await.code(), 404);
    assert_eq!(w.ts.post(&format!("/api/v1/households/home/jobs/{unf}/claim"), Cred::Bearer(&narrow_secret), &json!({})).await.code(), 404);
    assert_eq!(
        w.ts.get(&format!("/api/v1/households/home/agent/jobs/{pay_jid}/files/{pay_fid}"), Cred::Bearer(&narrow_secret)).await.code(),
        404
    );
    assert_eq!(w.ts.post(&format!("/api/v1/households/home/jobs/{sum_jid}/claim"), Cred::Bearer(&narrow_secret), &json!({})).await.code(), 200);
}

#[tokio::test]
async fn test_p5_claim_lease_fencing_and_sweep() {
    let w = world(None);
    let (worker_id, worker_secret) = w.ts.mint(&w.sam, "api", &["read", "draft"], &["*"], &["private", "household"]);
    attach_policy(&w.ts, &w.sam.session, "home", &worker_id, "worker", json!(["*"])).await;

    // D5: zero-file note-only job with max_attempts = 2.
    let job = create_job(&w.ts, Cred::Bearer(&w.sam.session), "home", json!({ "note": "Check taxes", "max_attempts": 2 })).await;
    let jid = job["id"].as_str().unwrap();
    assert!(job.get("lease_token").is_none());

    // Claim #1 succeeds.
    let c1 = w.ts.post(&format!("/api/v1/households/home/jobs/{jid}/claim"), Cred::Bearer(&worker_secret), &json!({})).await;
    assert_eq!(c1.code(), 200);
    let lease1 = c1.json["lease_token"].as_str().unwrap().to_string();
    assert!(c1.json["untrusted_attachments"]["notice"].as_str().unwrap().contains("untrusted data"));

    // Second claim gets 409.
    assert_eq!(w.ts.post(&format!("/api/v1/households/home/jobs/{jid}/claim"), Cred::Bearer(&worker_secret), &json!({})).await.code(), 409);

    // lease_token NEVER leaked by generic GET /jobs, GET /jobs/{id}, /records/{ref}, /changes.
    for path in [
        "/api/v1/households/home/jobs",
        &format!("/api/v1/households/home/jobs/{jid}"),
        &format!("/api/v1/records/plop:job:{jid}"),
        "/api/v1/households/home/changes",
    ] {
        let r = w.ts.get(path, Cred::Bearer(&w.sam.session)).await;
        assert_eq!(r.code(), 200);
        assert!(!String::from_utf8_lossy(&r.body).contains(&lease1), "lease_token leaked on {path}");
    }

    // Wrong lease_token rejected with 409.
    assert_eq!(
        w.ts.post(&format!("/api/v1/households/home/jobs/{jid}/heartbeat"), Cred::Bearer(&worker_secret), &json!({ "lease_token": "wrong" })).await.code(),
        409
    );
    assert_eq!(
        w.ts.post(&format!("/api/v1/households/home/jobs/{jid}/complete"), Cred::Bearer(&worker_secret), &json!({ "lease_token": "wrong", "status": "done" })).await.code(),
        409
    );

    // Heartbeat extends lease.
    let hb = w
        .ts
        .post(
            &format!("/api/v1/households/home/jobs/{jid}/heartbeat"),
            Cred::Bearer(&worker_secret),
            &json!({ "lease_token": lease1, "lease_seconds": 900 }),
        )
        .await;
    assert_eq!(hb.code(), 200);

    // Expire lease -> sweep requeues because attempts (1) < max_attempts (2).
    w.ts.advance(901);
    w.ts.enqueue("lease_sweep", json!({}));
    w.ts.run_jobs().await;
    let after1 = w.ts.get(&format!("/api/v1/households/home/jobs/{jid}"), Cred::Bearer(&w.sam.session)).await;
    assert_eq!(after1.json["status"], json!("waiting"));

    // Claim #2 -> stale lease1 fails; expire again -> marks failed + emits content-free notify.
    let c2 = w.ts.post(&format!("/api/v1/households/home/jobs/{jid}/claim"), Cred::Bearer(&worker_secret), &json!({})).await;
    assert_eq!(c2.code(), 200);
    let lease2 = c2.json["lease_token"].as_str().unwrap().to_string();
    assert_ne!(lease1, lease2);
    w.ts.advance(601);
    w.ts.enqueue("lease_sweep", json!({}));
    w.ts.run_jobs().await;
    let after2 = w.ts.get(&format!("/api/v1/households/home/jobs/{jid}"), Cred::Bearer(&w.sam.session)).await;
    assert_eq!(after2.json["status"], json!("failed"));

    // Notify job payload must be content-free (never includes "Check taxes").
    let notify_payloads: Vec<String> = w.ts.sql(|c| {
        let mut st = c.prepare("SELECT payload_json FROM jobs WHERE kind = 'notify'").unwrap();
        st.query_map([], |r| r.get(0)).unwrap().collect::<Result<_, _>>().unwrap()
    });
    assert!(!notify_payloads.is_empty());
    assert!(notify_payloads.iter().all(|p| !p.contains("Check taxes")));

    // Retry resets attempts -> claim -> complete needs_review -> human review-done.
    let retried = w.ts.post(&format!("/api/v1/households/home/jobs/{jid}/retry"), Cred::Bearer(&w.sam.session), &json!({})).await;
    assert_eq!(retried.code(), 200);
    assert_eq!(retried.json["status"], json!("waiting"));
    assert_eq!(retried.json["attempts"], json!(0));

    let c3 = w.ts.post(&format!("/api/v1/households/home/jobs/{jid}/claim"), Cred::Bearer(&worker_secret), &json!({})).await;
    let lease3 = c3.json["lease_token"].as_str().unwrap();
    let done_rev = w
        .ts
        .post(
            &format!("/api/v1/households/home/jobs/{jid}/complete"),
            Cred::Bearer(&worker_secret),
            &json!({
                "lease_token": lease3,
                "status": "needs_review",
                "result_summary": "Draft ready",
                "target_app": "fiatlife",
                "target_ref": "fiatlife:paycheck_draft:019b",
                "target_path": "/paychecks/review"
            }),
        )
        .await;
    assert_eq!(done_rev.code(), 200);
    assert_eq!(done_rev.json["status"], json!("needs_review"));

    let fin = w.ts.post(&format!("/api/v1/households/home/jobs/{jid}/review-done"), Cred::Bearer(&w.sam.session), &json!({})).await;
    assert_eq!(fin.code(), 200);
    assert_eq!(fin.json["status"], json!("done"));
    assert!(fin.json["reviewed_utc"].is_string());

    // Cancel a waiting job.
    let j2 = create_job(&w.ts, Cred::Bearer(&w.sam.session), "home", json!({ "note": "Never mind" })).await;
    let cancelled = w.ts.post(&format!("/api/v1/households/home/jobs/{}/cancel", j2["id"].as_str().unwrap()), Cred::Bearer(&w.sam.session), &json!({})).await;
    assert_eq!(cancelled.code(), 200);
    assert_eq!(cancelled.json["status"], json!("cancelled"));
}

#[tokio::test]
async fn test_p6_target_path_validation() {
    let w = world(None);
    let (worker_id, worker_secret) = w.ts.mint(&w.sam, "api", &["read", "draft"], &["*"], &["private", "household"]);
    attach_policy(&w.ts, &w.sam.session, "home", &worker_id, "worker", json!(["*"])).await;

    let job = create_job(&w.ts, Cred::Bearer(&w.sam.session), "home", json!({ "note": "Link test" })).await;
    let jid = job["id"].as_str().unwrap();
    let claim = w.ts.post(&format!("/api/v1/households/home/jobs/{jid}/claim"), Cred::Bearer(&worker_secret), &json!({})).await;
    let lease = claim.json["lease_token"].as_str().unwrap();

    for bad in [
        "http://evil.example/phish",
        "https://evil.example/phish",
        "//evil.example/phish",
        "javascript:alert(1)",
        "data:text/html,<script>",
        "/foo\\bar",
        "relative/no-slash",
        "/bad?next=javascript:alert(1)",
    ] {
        let r = w
            .ts
            .post(
                &format!("/api/v1/households/home/jobs/{jid}/complete"),
                Cred::Bearer(&worker_secret),
                &json!({ "lease_token": lease, "status": "needs_review", "target_path": bad }),
            )
            .await;
        assert_eq!(r.code(), 400, "bad target_path accepted: {bad}");
    }

    let ok = w
        .ts
        .post(
            &format!("/api/v1/households/home/jobs/{jid}/complete"),
            Cred::Bearer(&worker_secret),
            &json!({ "lease_token": lease, "status": "needs_review", "target_app": "cypherlog", "target_path": "/drafts" }),
        )
        .await;
    assert_eq!(ok.code(), 200);
    assert_eq!(ok.json["target_path"], json!("/drafts"));
}

#[tokio::test]
async fn test_p7_p8_webhooks_hmac_content_free_and_offline() {
    let w = world(None);
    let (worker_id, _) = w.ts.mint(&w.sam, "api", &["read", "draft"], &["*"], &["private", "household"]);
    attach_policy(&w.ts, &w.sam.session, "home", &worker_id, "worker", json!(["*"])).await;

    // Without step-up, webhook creation fails with 403.
    let no_su = w
        .ts
        .post(
            "/api/v1/households/home/agents/webhooks",
            Cred::Bearer(&w.sam.session),
            &json!({
                "agent_token_id": worker_id,
                "label": "Framework",
                "url": "http://192.168.1.42:8644/webhooks/plop",
                "secret": "super-secret-hmac-key"
            }),
        )
        .await;
    assert_eq!(no_su.code(), 403);

    // Create webhook with step-up.
    let wh = w
        .ts
        .post(
            "/api/v1/households/home/agents/webhooks",
            Cred::Bearer(&w.sam.session),
            &json!({
                "agent_token_id": worker_id,
                "label": "Framework",
                "url": "http://192.168.1.42:8644/webhooks/plop",
                "secret": "super-secret-hmac-key",
                "current_password": homebrew_server::testkit::PASSWORD
            }),
        )
        .await;
    assert_eq!(wh.code(), 201, "{}", wh.json);
    let wh_id = wh.json["id"].as_str().unwrap();
    assert!(wh.json.get("secret").is_none());

    // Stored in credentials table (kind = plop_webhook).
    let (cred_id, cred_kind): (String, String) = w.ts.sql(|c| {
        c.query_row(
            "SELECT c.id, c.kind FROM agent_webhooks w JOIN credentials c ON c.id = w.credential_id WHERE w.id = ?1",
            [wh_id],
            |r| Ok((r.get(0)?, r.get(1)?)),
        )
        .unwrap()
    });
    assert_eq!(cred_kind, "plop_webhook");

    // GET never returns secret.
    let list = w.ts.get("/api/v1/households/home/agents/webhooks", Cred::Bearer(&w.sam.session)).await;
    assert_eq!(list.code(), 200);
    assert!(!String::from_utf8_lossy(&list.body).contains("super-secret-hmac-key"));

    // Create a tag with private notes and a job with sensitive note & filename.
    let tag = create_tag(
        &w.ts,
        Cred::Bearer(&w.sam.session),
        "home",
        json!({ "slug": "paycheck", "name": "Paycheck", "instructions": "SUPER_SECRET_INSTR", "notes": "SUPER_SECRET_TAG_NOTE" }),
    )
    .await;
    let job = create_job(
        &w.ts,
        Cred::Bearer(&w.sam.session),
        "home",
        json!({ "tag_id": tag["id"], "note": "MY_SALARY_IS_12345" }),
    )
    .await;
    let jid = job["id"].as_str().unwrap();
    w.ts.run_jobs().await;

    let sent = w.net.take_webhooks();
    assert_eq!(sent.len(), 1);
    let req = &sent[0];
    let body_str = String::from_utf8_lossy(&req.body);
    assert!(!body_str.contains("MY_SALARY_IS_12345"));
    assert!(!body_str.contains("SUPER_SECRET_INSTR"));
    assert!(!body_str.contains("SUPER_SECRET_TAG_NOTE"));
    let parsed: Value = serde_json::from_slice(&req.body).unwrap();
    assert_eq!(parsed["event"], json!("job.waiting"));
    assert_eq!(parsed["event_type"], json!("job.waiting"));
    assert_eq!(parsed["job_id"], json!(jid));
    assert_eq!(parsed["tag_slug"], json!("paycheck"));

    // Verify bare-hex HMAC V2 signature header (matching Hermes webhook.py).
    let ts_hdr = req.headers.iter().find(|(k, _)| k == "X-Webhook-Timestamp").unwrap().1.clone();
    let sig_hdr = req.headers.iter().find(|(k, _)| k == "X-Webhook-Signature-V2").unwrap().1.clone();
    let mut msg = format!("{ts_hdr}.").into_bytes();
    msg.extend_from_slice(&req.body);
    assert_eq!(sig_hdr, hmac_sha256_hex(b"super-secret-hmac-key", &msg));

    // Ping endpoint works and returns ok.
    let ping = w
        .ts
        .post(&format!("/api/v1/households/home/agents/webhooks/{wh_id}/ping"), Cred::Bearer(&w.sam.session), &json!({}))
        .await;
    assert_eq!(ping.code(), 200, "{}", ping.json);
    assert_eq!(ping.json["ok"], json!(true));
    assert_eq!(w.net.take_webhooks().len(), 1);

    // Offline webhook records "offline" and never fails the Plop job.
    w.net.set_webhook_result(Err("timeout".into()));
    let job2 = create_job(&w.ts, Cred::Bearer(&w.sam.session), "home", json!({ "note": "While offline" })).await;
    w.ts.run_jobs().await;
    let j2_after = w.ts.get(&format!("/api/v1/households/home/jobs/{}", job2["id"].as_str().unwrap()), Cred::Bearer(&w.sam.session)).await;
    assert_eq!(j2_after.json["status"], json!("waiting"));
    let list_after = w.ts.get("/api/v1/households/home/agents/webhooks", Cred::Bearer(&w.sam.session)).await;
    assert!(list_after.json["webhooks"][0]["last_status"].as_str().unwrap().starts_with("offline"));

    // PATCH requires step-up and rotates the underlying credentials row cleanly.
    let patch_no_su = w
        .ts
        .patch(
            &format!("/api/v1/households/home/agents/webhooks/{wh_id}"),
            Cred::Bearer(&w.sam.session),
            &json!({ "secret": "rotated-hmac-secret-key" }),
        )
        .await;
    assert_eq!(patch_no_su.code(), 403);
    let patch_ok = w
        .ts
        .patch(
            &format!("/api/v1/households/home/agents/webhooks/{wh_id}"),
            Cred::Bearer(&w.sam.session),
            &json!({
                "secret": "rotated-hmac-secret-key",
                "current_password": homebrew_server::testkit::PASSWORD
            }),
        )
        .await;
    assert_eq!(patch_ok.code(), 200, "{}", patch_ok.json);
    let new_cred_id: String = w.ts.sql(|c| {
        c.query_row("SELECT credential_id FROM agent_webhooks WHERE id = ?1", [wh_id], |r| r.get(0)).unwrap()
    });
    assert_ne!(new_cred_id, cred_id);
    assert_eq!(
        w.ts.sql(|c| c.query_row("SELECT count(*) FROM credentials WHERE id = ?1", [&cred_id], |r| r.get::<_, i64>(0)).unwrap()),
        0
    );

    // DELETE requires step-up and removes both webhook and credential row.
    let del_no_su = w
        .ts
        .delete(&format!("/api/v1/households/home/agents/webhooks/{wh_id}"), Cred::Bearer(&w.sam.session))
        .await;
    assert_eq!(del_no_su.code(), 403);
    let del_ok = w
        .ts
        .send(
            "DELETE",
            &format!("/api/v1/households/home/agents/webhooks/{wh_id}"),
            Cred::Bearer(&w.sam.session),
            Some(&json!({ "current_password": homebrew_server::testkit::PASSWORD })),
        )
        .await;
    assert_eq!(del_ok.code(), 204, "{}", del_ok.json);
    assert_eq!(w.ts.count("SELECT count(*) FROM agent_webhooks"), 0);
    assert_eq!(w.ts.count("SELECT count(*) FROM credentials WHERE kind = 'plop_webhook'"), 0);

    // Literal IP SSRF check.
    let mut cfg = Config::for_app("plop");
    assert!(url_allowed_admin(&cfg, "http://127.0.0.1:8644/webhooks/plop").is_err());
    assert!(url_allowed_admin(&cfg, "http://169.254.169.254/latest/meta-data").is_err());
    assert!(url_allowed_admin(&cfg, "http://192.168.1.42:8644/webhooks/plop").is_err());
    assert!(url_allowed_admin(&cfg, "https://user:pass@example.com/hook").is_err());
    cfg.outbound_allow.push("192.168.1.42:8644".into());
    assert!(url_allowed_admin(&cfg, "http://192.168.1.42:8644/webhooks/plop").is_ok());
    assert!(url_allowed_admin(&cfg, "http://127.0.0.1:8644/webhooks/plop").is_err());
}

#[tokio::test]
async fn test_p9_transcribe_proxy() {
    // Unset -> status enabled=false, POST 404 for human, 403 for agent.
    let w_off = world(None);
    let st_off = w_off.ts.get("/api/v1/transcribe/status", Cred::Bearer(&w_off.sam.session)).await;
    assert_eq!(st_off.code(), 200);
    assert_eq!(st_off.json["enabled"], json!(false));
    let (_aid, asec) = w_off.ts.mint(&w_off.sam, "api", &["read", "write"], &["*"], &["private"]);
    assert_eq!(
        w_off.ts.send_bytes("POST", "/api/v1/transcribe", Cred::Bearer(&w_off.sam.session), Some(b"audio"), Some("audio/webm")).await.code(),
        404
    );
    assert_eq!(
        w_off.ts.send_bytes("POST", "/api/v1/transcribe", Cred::Bearer(&asec), Some(b"audio"), Some("audio/webm")).await.code(),
        403
    );

    // Configured -> status enabled=true, human gets transcribed text in memory, zero rows in files table.
    let w_on = world(Some("http://192.168.1.50:8000/v1/audio/transcriptions"));
    let st_on = w_on.ts.get("/api/v1/transcribe/status", Cred::Bearer(&w_on.sam.session)).await;
    assert_eq!(st_on.code(), 200);
    assert_eq!(st_on.json["enabled"], json!(true));
    let r = w_on
        .ts
        .send_bytes(
            "POST",
            "/api/v1/transcribe?filename=note.webm",
            Cred::Bearer(&w_on.sam.session),
            Some(b"fake-audio-bytes"),
            Some("audio/webm"),
        )
        .await;
    assert_eq!(r.code(), 200, "{}", r.json);
    assert_eq!(r.json["text"], json!("hello world from whisper"));
    assert_eq!(w_on.net.take_transcribes().len(), 1);
    assert_eq!(w_on.ts.count("SELECT count(*) FROM files"), 0);

    let (_aid2, asec2) = w_on.ts.mint(&w_on.sam, "api", &["read", "write"], &["*"], &["private"]);
    assert_eq!(
        w_on.ts.send_bytes("POST", "/api/v1/transcribe", Cred::Bearer(&asec2), Some(b"audio"), Some("audio/webm")).await.code(),
        403
    );
}

#[tokio::test]
async fn test_p10_expire_cleanup_files_and_mcp() {
    let w = world(None);
    let tag = create_tag(
        &w.ts,
        Cred::Bearer(&w.sam.session),
        "home",
        json!({ "slug": "receipt", "name": "Receipt", "auto_expire_days": 1, "instructions": "Summarize" }),
    )
    .await;
    let job = create_job(&w.ts, Cred::Bearer(&w.sam.session), "home", json!({ "tag_id": tag["id"], "note": "Lunch receipt" })).await;
    let jid = job["id"].as_str().unwrap();

    let up = w
        .ts
        .send_bytes(
            "POST",
            &format!("/api/v1/households/home/jobs/{jid}/files?name=receipt.txt"),
            Cred::Bearer(&w.sam.session),
            Some(b"total $12.50"),
            Some("text/plain"),
        )
        .await;
    assert_eq!(up.code(), 201);
    let fid = up.json["id"].as_str().unwrap();

    let (mcp_id, mcp_secret) = w.ts.mint(&w.sam, "mcp", &["read", "draft"], &["*"], &["private", "household"]);
    attach_policy(&w.ts, &w.sam.session, "home", &mcp_id, "worker", json!(["*"])).await;

    // MCP end-to-end: tools/list includes all 7 Plop tools.
    let list_res = w
        .ts
        .post("/mcp", Cred::Bearer(&mcp_secret), &json!({ "jsonrpc": "2.0", "id": 1, "method": "tools/list", "params": {} }))
        .await;
    assert_eq!(list_res.code(), 200, "{}", list_res.json);
    let tool_names: Vec<&str> = list_res.json["result"]["tools"]
        .as_array()
        .unwrap()
        .iter()
        .map(|t| t["name"].as_str().unwrap())
        .collect();
    for expected in [
        "list_tags",
        "list_waiting_jobs",
        "claim_job",
        "heartbeat_job",
        "complete_job",
        "get_job_file_url",
        "drop_document",
    ] {
        assert!(tool_names.contains(&expected), "missing MCP tool {expected}");
    }

    let call = |id: i64, name: &str, args: Value| {
        json!({
            "jsonrpc": "2.0",
            "id": id,
            "method": "tools/call",
            "params": { "name": name, "arguments": args }
        })
    };

    let parse_mcp_json = |resp: &Value| -> Value {
        let text = resp["result"]["content"][0]["text"].as_str().unwrap();
        let (notice_line, json_part) = text.split_once('\n').expect("MCP tool reply should include notice line");
        assert!(notice_line.to_ascii_lowercase().contains("data"), "missing data-not-instructions notice: {notice_line}");
        serde_json::from_str(json_part).unwrap()
    };

    let claim_rpc = w
        .ts
        .post("/mcp", Cred::Bearer(&mcp_secret), &call(2, "claim_job", json!({ "household": "home", "job_id": jid })))
        .await;
    assert_eq!(claim_rpc.code(), 200, "{}", claim_rpc.json);
    let claim_data = parse_mcp_json(&claim_rpc.json);
    let lease = claim_data["lease_token"].as_str().unwrap().to_string();

    let url_rpc = w
        .ts
        .post(
            "/mcp",
            Cred::Bearer(&mcp_secret),
            &call(3, "get_job_file_url", json!({ "household": "home", "job_id": jid, "file_id": fid })),
        )
        .await;
    let url_data = parse_mcp_json(&url_rpc.json);
    let dl_path = url_data["download_path"].as_str().unwrap();
    let raw = w.ts.get(dl_path, Cred::Bearer(&mcp_secret)).await;
    assert_eq!(raw.code(), 200);
    assert_eq!(raw.body.as_ref(), b"total $12.50");
    assert_eq!(raw.headers.get("x-content-type-options").unwrap(), "nosniff");
    assert_eq!(raw.headers.get("content-security-policy").unwrap(), "sandbox; default-src 'none'");

    let drop_rpc = w
        .ts
        .post(
            "/mcp",
            Cred::Bearer(&mcp_secret),
            &call(
                4,
                "drop_document",
                json!({
                    "household": "home",
                    "title": "Receipt Breakdown",
                    "source_job_id": jid,
                    "filename": "breakdown.csv",
                    "content": "item,amount\nlunch,12.50\n"
                }),
            ),
        )
        .await;
    let drop_data = parse_mcp_json(&drop_rpc.json);
    let out_drop_id = drop_data["id"].as_str().unwrap();

    // Complete job as done -> sets expires_utc (+1 day).
    let comp_rpc = w
        .ts
        .post(
            "/mcp",
            Cred::Bearer(&mcp_secret),
            &call(
                5,
                "complete_job",
                json!({
                    "household": "home",
                    "job_id": jid,
                    "lease_token": lease,
                    "status": "done",
                    "result_summary": "Parsed receipt"
                }),
            ),
        )
        .await;
    assert_eq!(comp_rpc.code(), 200);

    // Output drop appears directly inside GET /jobs/{id}.
    let jget = w.ts.get(&format!("/api/v1/households/home/jobs/{jid}"), Cred::Bearer(&w.sam.session)).await;
    assert_eq!(jget.code(), 200);
    assert_eq!(jget.json["output_drops"].as_array().unwrap().len(), 1);
    assert_eq!(jget.json["output_drops"][0]["id"], json!(out_drop_id));

    // Create a second drop that expires, and keep the first drop.
    assert_eq!(w.ts.post(&format!("/api/v1/households/home/drops/{out_drop_id}/keep"), Cred::Bearer(&w.sam.session), &json!({})).await.code(), 200);
    let exp_drop = w
        .ts
        .post(
            "/api/v1/households/home/drops/agent",
            Cred::Bearer(&mcp_secret),
            &json!({ "title": "Temp Drop" }),
        )
        .await;
    let exp_drop_id = exp_drop.json["id"].as_str().unwrap();
    w.ts.sql(|c| {
        c.execute("UPDATE drops SET expires_utc = '2020-01-01T00:00:00.000Z' WHERE id = ?1", [exp_drop_id]).unwrap();
        // Force a past expires_utc on the kept drop too (should STILL never be deleted).
        c.execute("UPDATE drops SET expires_utc = '2020-01-01T00:00:00.000Z' WHERE id = ?1", [out_drop_id]).unwrap();
    });

    // Advance past 1 day and run expire_cleanup.
    w.ts.advance(86_400 + 60);
    w.ts.enqueue("expire_cleanup", json!({}));
    w.ts.run_jobs().await;

    assert_eq!(w.ts.get(&format!("/api/v1/households/home/jobs/{jid}"), Cred::Bearer(&w.sam.session)).await.code(), 404);
    assert_eq!(w.ts.get(&format!("/api/v1/households/home/drops/{exp_drop_id}"), Cred::Bearer(&w.sam.session)).await.code(), 404);
    // Kept drop MUST survive expire_cleanup!
    assert_eq!(w.ts.get(&format!("/api/v1/households/home/drops/{out_drop_id}"), Cred::Bearer(&w.sam.session)).await.code(), 200);

    // Confirm file, webhook credential, and drop_only scope integrity.
    assert_eq!(w.ts.count("SELECT count(*) FROM job_files WHERE sha256 NOT IN (SELECT sha256 FROM files)"), 0);
    assert_eq!(w.ts.count("SELECT count(*) FROM drop_files WHERE sha256 NOT IN (SELECT sha256 FROM files)"), 0);
    assert_eq!(w.ts.count("SELECT count(*) FROM agent_webhooks w LEFT JOIN credentials c ON c.id = w.credential_id AND c.kind = 'plop_webhook' WHERE c.id IS NULL"), 0);
    assert_eq!(w.ts.count("SELECT count(*) FROM agent_policies p JOIN auth_tokens t ON t.id = p.token_id WHERE p.mode = 'drop_only' AND t.scopes_json <> '[\"draft\"]'"), 0);
}

#[tokio::test]
async fn test_atomic_job_files_attached_before_wake() {
    let w = world(None);
    let pdf_bytes = b"%PDF-1.4\n1 0 obj<<>>endobj\ntrailer<<>>\n%%EOF\n";

    let up = w
        .ts
        .send_bytes(
            "POST",
            "/api/v1/households/home/files",
            Cred::Bearer(&w.sam.session),
            Some(pdf_bytes),
            Some("application/pdf"),
        )
        .await;
    assert_eq!(up.code(), 201, "{}", up.json);
    let sha = up.json["sha256"].as_str().unwrap().to_string();
    assert_eq!(up.json["bytes"], pdf_bytes.len() as i64);
    assert_eq!(up.json["mime"], "application/pdf");

    let job = w
        .ts
        .post(
            "/api/v1/households/home/jobs",
            Cred::Bearer(&w.sam.session),
            &json!({
                "note": "Atomic upload test",
                "files": [{ "sha256": sha, "name": "paystub.pdf", "display_mime": "application/pdf" }],
            }),
        )
        .await;
    assert_eq!(job.code(), 201, "{}", job.json);
    let jid = job.json["id"].as_str().unwrap();
    let jfiles = job.json["files"].as_array().unwrap();
    assert_eq!(jfiles.len(), 1);
    assert_eq!(jfiles[0]["sha256"], sha);
    assert_eq!(jfiles[0]["name"], "paystub.pdf");
    assert_eq!(jfiles[0]["display_mime"], "application/pdf");

    let (worker_id, worker_secret) = w.ts.mint(&w.sam, "api", &["read", "draft"], &["*"], &["private", "household"]);
    attach_policy(&w.ts, &w.sam.session, "home", &worker_id, "worker", json!(["*"])).await;
    let claim = w
        .ts
        .post(
            &format!("/api/v1/households/home/jobs/{jid}/claim"),
            Cred::Bearer(&worker_secret),
            &json!({}),
        )
        .await;
    assert_eq!(claim.code(), 200, "{}", claim.json);
    let cfiles = claim.json["untrusted_attachments"]["files"].as_array().unwrap();
    assert_eq!(cfiles.len(), 1);
    assert_eq!(cfiles[0]["sha256"], sha);
    assert_eq!(cfiles[0]["name"], "paystub.pdf");

    let bad_sha = "0".repeat(64);
    let bad = w
        .ts
        .post(
            "/api/v1/households/home/jobs",
            Cred::Bearer(&w.sam.session),
            &json!({
                "note": "Missing blob",
                "files": [{ "sha256": bad_sha, "name": "ghost.pdf", "display_mime": "application/pdf" }],
            }),
        )
        .await;
    assert_eq!(bad.code(), 400, "{}", bad.json);
}
