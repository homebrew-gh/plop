#![allow(dead_code)]

use std::future::Future;
use std::pin::Pin;
use std::sync::{Arc, Mutex};

use homebrew_server::testkit::{Cred, Person, TestServer};
use homebrew_server::State;
use serde_json::{json, Value};

use plop::net::Net;

#[derive(Debug, Clone)]
pub struct RecordedWebhook {
    pub url: String,
    pub headers: Vec<(String, String)>,
    pub body: Vec<u8>,
}

#[derive(Debug, Clone)]
pub struct RecordedTranscribe {
    pub url: String,
    pub audio_len: usize,
    pub content_type: String,
    pub filename: String,
}

#[derive(Clone)]
pub struct FakeNet {
    pub webhooks: Arc<Mutex<Vec<RecordedWebhook>>>,
    pub transcribes: Arc<Mutex<Vec<RecordedTranscribe>>>,
    pub webhook_result: Arc<Mutex<Result<u16, String>>>,
    pub transcribe_text: Arc<Mutex<String>>,
}

impl FakeNet {
    pub fn new() -> Self {
        Self {
            webhooks: Arc::new(Mutex::new(vec![])),
            transcribes: Arc::new(Mutex::new(vec![])),
            webhook_result: Arc::new(Mutex::new(Ok(202))),
            transcribe_text: Arc::new(Mutex::new("hello world from whisper".into())),
        }
    }

    pub fn set_webhook_result(&self, res: Result<u16, String>) {
        *self.webhook_result.lock().unwrap() = res;
    }

    pub fn take_webhooks(&self) -> Vec<RecordedWebhook> {
        std::mem::take(&mut *self.webhooks.lock().unwrap())
    }

    pub fn take_transcribes(&self) -> Vec<RecordedTranscribe> {
        std::mem::take(&mut *self.transcribes.lock().unwrap())
    }
}

impl Net for FakeNet {
    fn post_webhook(
        &self,
        _s: State,
        url: String,
        headers: Vec<(String, String)>,
        body: Vec<u8>,
    ) -> Pin<Box<dyn Future<Output = Result<u16, String>> + Send>> {
        self.webhooks.lock().unwrap().push(RecordedWebhook { url, headers, body });
        let res = self.webhook_result.lock().unwrap().clone();
        Box::pin(async move { res })
    }

    fn post_transcribe(
        &self,
        _s: State,
        url: String,
        audio: Vec<u8>,
        content_type: String,
        filename: String,
    ) -> Pin<Box<dyn Future<Output = Result<String, String>> + Send>> {
        self.transcribes.lock().unwrap().push(RecordedTranscribe {
            url,
            audio_len: audio.len(),
            content_type,
            filename,
        });
        let text = self.transcribe_text.lock().unwrap().clone();
        Box::pin(async move { Ok(text) })
    }
}

pub struct World {
    pub ts: TestServer,
    pub net: Arc<FakeNet>,
    pub sam: Person,
    pub partner: Person,
    pub admin: Person,
    pub home_id: String,
    pub other_id: String,
}

pub fn world(transcribe_url: Option<&str>) -> World {
    let net = Arc::new(FakeNet::new());
    let app = plop::app_with(net.clone(), transcribe_url.map(str::to_string));
    let ts = TestServer::new(app);
    let admin = ts.person("admin", true);
    let sam = ts.person("sam", false);
    let partner = ts.person("partner", false);
    let home_id = ts.household("home", &sam);
    ts.join(&home_id, &partner, "contributor");
    let other_id = ts.household("other", &admin);
    World { ts, net, sam, partner, admin, home_id, other_id }
}

pub async fn attach_policy(
    ts: &TestServer,
    session: &str,
    slug: &str,
    token_id: &str,
    mode: &str,
    allowed_tag_ids: Value,
) -> Value {
    let body = json!({
        "token_id": token_id,
        "mode": mode,
        "allowed_tag_ids": allowed_tag_ids,
    });
    let r = ts.post(&format!("/api/v1/households/{slug}/agents/policies"), Cred::Bearer(session), &body).await;
    assert_eq!(r.code(), 201, "attach_policy failed: {} {}", r.code(), r.json);
    r.json
}

pub async fn create_tag(ts: &TestServer, cred: Cred<'_>, slug: &str, body: Value) -> Value {
    let r = ts.post(&format!("/api/v1/households/{slug}/tags"), cred, &body).await;
    assert_eq!(r.code(), 201, "create_tag failed: {} {}", r.code(), r.json);
    r.json
}

pub async fn create_job(ts: &TestServer, cred: Cred<'_>, slug: &str, body: Value) -> Value {
    let r = ts.post(&format!("/api/v1/households/{slug}/jobs"), cred, &body).await;
    assert_eq!(r.code(), 201, "create_job failed: {} {}", r.code(), r.json);
    r.json
}
