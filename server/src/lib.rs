//! Plop server core built on `homebrew-server`.
//!
//! Zero external app keys, human-only tag authoring with private notes, isolated
//! `drop_only` cloud agents, Wake-and-Claim webhooks, and optional ephemeral voice
//! transcription proxy.

#![allow(clippy::type_complexity, clippy::too_many_arguments)]

use std::sync::Arc;

use homebrew_server::records::EditPolicy;
use homebrew_server::App;

pub mod check;
pub mod files;
pub mod mcp;
pub mod net;
pub mod policies;
pub mod schema;
pub mod transcribe;
pub mod types;
pub mod webhooks;
pub mod work;

pub fn app() -> App {
    let transcribe_url = std::env::var("PLOP_TRANSCRIBE_URL")
        .ok()
        .map(|s| s.trim().to_string())
        .filter(|s| !s.is_empty());
    app_with(Arc::new(net::Real), transcribe_url)
}

pub fn app_with(net: Arc<dyn net::Net>, transcribe_url: Option<String>) -> App {
    let mut a = App::new("plop", env!("CARGO_PKG_VERSION"), schema::MIGRATIONS);
    a.records = types::record_types();
    a.edit_policy = EditPolicy::HouseholdContributors;
    let route_net = net.clone();
    a.routes = Some(Arc::new(move |t| {
        types::register_tag_routes(t);
        policies::register(t);
        files::register(t);
        work::register(t);
        webhooks::register(t, route_net.clone());
        transcribe::register(t, route_net.clone(), transcribe_url.clone());
    }));
    a.jobs = vec![
        ("wake_agent", webhooks::wake_agent_handler(net)),
        ("lease_sweep", work::lease_sweep_handler()),
        ("expire_cleanup", work::expire_cleanup_handler()),
    ];
    a.events = vec![
        work::EVENT_NEEDS_REVIEW,
        work::EVENT_FAILED,
        work::EVENT_DONE,
        work::EVENT_DROP_RECEIVED,
    ];
    a.scheduler = vec![work::lease_sweep_producer(), work::expire_cleanup_producer()];
    a.mcp_tools = mcp::tools();
    a.file_refs = vec![("job_files", "sha256"), ("drop_files", "sha256")];
    a.checks = vec![Arc::new(check::integrity)];
    a.card_url = Some(Arc::new(|_slug, rt, rec| format!("/{}/{}", rt.plural, rec.id)));
    a
}
