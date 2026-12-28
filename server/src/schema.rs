//! Plop database migrations (`plop_0001`).
//!
//! `homebrew-server` owns the internal `jobs` table, so Plop's `job` record type
//! (`plop:job:<id>`, route `/jobs`) is stored in SQLite table `work_items`.

use homebrew_server::db::Migration;

pub const MIGRATIONS: &[Migration] = &[Migration { id: "plop_0001", sql: PLOP_0001 }];

const PLOP_0001: &str = r#"
CREATE TABLE tags (
  id                 TEXT PRIMARY KEY,
  household_id       TEXT NOT NULL REFERENCES households(id) ON DELETE CASCADE,
  owner_user_id      TEXT NOT NULL REFERENCES users(id),
  visibility         TEXT NOT NULL CHECK (visibility IN ('private', 'household')),
  version            INTEGER NOT NULL DEFAULT 1,
  change_seq         INTEGER NOT NULL,
  created_utc        TEXT NOT NULL,
  updated_utc        TEXT NOT NULL,
  deleted_utc        TEXT,
  created_by         TEXT NOT NULL,
  updated_by         TEXT NOT NULL,
  external_id        TEXT,
  extensions_json    TEXT NOT NULL DEFAULT '{}',
  creator_user_id    TEXT,
  slug               TEXT NOT NULL,
  name               TEXT NOT NULL,
  icon               TEXT NOT NULL DEFAULT 'tag',
  color              TEXT NOT NULL DEFAULT 'slate',
  instructions       TEXT NOT NULL DEFAULT '',
  notes              TEXT NOT NULL DEFAULT '',
  default_visibility TEXT NOT NULL DEFAULT 'private' CHECK (default_visibility IN ('private', 'household')),
  target_app         TEXT,
  skill_hint         TEXT,
  expects_review     INTEGER NOT NULL DEFAULT 0 CHECK (expects_review IN (0, 1)),
  auto_expire_days   INTEGER CHECK (auto_expire_days IS NULL OR auto_expire_days BETWEEN 1 AND 3650),
  pinned             INTEGER NOT NULL DEFAULT 0 CHECK (pinned IN (0, 1)),
  sort_order         INTEGER NOT NULL DEFAULT 100
);
CREATE UNIQUE INDEX idx_tags_external_id ON tags (household_id, external_id) WHERE external_id IS NOT NULL;
CREATE INDEX idx_tags_change_seq ON tags (household_id, change_seq);
CREATE INDEX idx_tags_list ON tags (household_id, deleted_utc, visibility, owner_user_id);
CREATE UNIQUE INDEX idx_tags_slug_active ON tags (household_id, owner_user_id, slug) WHERE deleted_utc IS NULL;

CREATE TABLE work_items (
  id                    TEXT PRIMARY KEY,
  household_id          TEXT NOT NULL REFERENCES households(id) ON DELETE CASCADE,
  owner_user_id         TEXT NOT NULL REFERENCES users(id),
  visibility            TEXT NOT NULL CHECK (visibility IN ('private', 'household')),
  version               INTEGER NOT NULL DEFAULT 1,
  change_seq            INTEGER NOT NULL,
  created_utc           TEXT NOT NULL,
  updated_utc           TEXT NOT NULL,
  deleted_utc           TEXT,
  created_by            TEXT NOT NULL,
  updated_by            TEXT NOT NULL,
  external_id           TEXT,
  extensions_json       TEXT NOT NULL DEFAULT '{}',
  creator_user_id       TEXT,
  tag_id                TEXT REFERENCES tags(id) ON DELETE SET NULL,
  tag_slug_snapshot     TEXT,
  instructions_snapshot TEXT NOT NULL DEFAULT '',
  skill_hint_snapshot   TEXT,
  note                  TEXT NOT NULL DEFAULT '',
  status                TEXT NOT NULL DEFAULT 'waiting' CHECK (status IN ('waiting', 'running', 'needs_review', 'done', 'failed', 'cancelled')),
  claimed_by_token_id   TEXT REFERENCES auth_tokens(id) ON DELETE SET NULL,
  claimed_by_label      TEXT,
  lease_token           TEXT,
  lease_expires_utc     TEXT,
  attempts              INTEGER NOT NULL DEFAULT 0 CHECK (attempts >= 0),
  max_attempts          INTEGER NOT NULL DEFAULT 3 CHECK (max_attempts BETWEEN 1 AND 10),
  result_summary        TEXT,
  error_message         TEXT,
  target_app            TEXT,
  target_ref            TEXT,
  target_path           TEXT,
  completed_utc         TEXT,
  reviewed_utc          TEXT,
  expires_utc           TEXT
);
CREATE UNIQUE INDEX idx_work_items_external_id ON work_items (household_id, external_id) WHERE external_id IS NOT NULL;
CREATE INDEX idx_work_items_change_seq ON work_items (household_id, change_seq);
CREATE INDEX idx_work_items_list ON work_items (household_id, deleted_utc, visibility, owner_user_id);
CREATE INDEX idx_work_items_waiting ON work_items (household_id, status, created_utc) WHERE deleted_utc IS NULL;
CREATE INDEX idx_work_items_lease ON work_items (status, lease_expires_utc) WHERE deleted_utc IS NULL AND status = 'running';

CREATE TABLE drops (
  id                    TEXT PRIMARY KEY,
  household_id          TEXT NOT NULL REFERENCES households(id) ON DELETE CASCADE,
  owner_user_id         TEXT NOT NULL REFERENCES users(id),
  visibility            TEXT NOT NULL CHECK (visibility IN ('private', 'household')),
  version               INTEGER NOT NULL DEFAULT 1,
  change_seq            INTEGER NOT NULL,
  created_utc           TEXT NOT NULL,
  updated_utc           TEXT NOT NULL,
  deleted_utc           TEXT,
  created_by            TEXT NOT NULL,
  updated_by            TEXT NOT NULL,
  external_id           TEXT,
  extensions_json       TEXT NOT NULL DEFAULT '{}',
  creator_user_id       TEXT,
  title                 TEXT NOT NULL,
  summary               TEXT NOT NULL DEFAULT '',
  source_job_id         TEXT REFERENCES work_items(id) ON DELETE SET NULL,
  source_agent_token_id TEXT REFERENCES auth_tokens(id) ON DELETE SET NULL,
  source_agent_label    TEXT NOT NULL DEFAULT '',
  source_agent_mode     TEXT NOT NULL DEFAULT 'worker' CHECK (source_agent_mode IN ('worker', 'drop_only')),
  state                 TEXT NOT NULL DEFAULT 'new' CHECK (state IN ('new', 'kept')),
  kept_utc              TEXT,
  expires_utc           TEXT
);
CREATE UNIQUE INDEX idx_drops_external_id ON drops (household_id, external_id) WHERE external_id IS NOT NULL;
CREATE INDEX idx_drops_change_seq ON drops (household_id, change_seq);
CREATE INDEX idx_drops_list ON drops (household_id, deleted_utc, visibility, owner_user_id);
CREATE INDEX idx_drops_source_job ON drops (source_job_id) WHERE source_job_id IS NOT NULL AND deleted_utc IS NULL;

CREATE TABLE job_files (
  id           TEXT PRIMARY KEY,
  job_id       TEXT NOT NULL REFERENCES work_items(id) ON DELETE CASCADE,
  sha256       TEXT NOT NULL CHECK (length(sha256) = 64),
  name         TEXT NOT NULL,
  display_mime TEXT NOT NULL,
  bytes        INTEGER NOT NULL,
  sort_order   INTEGER NOT NULL DEFAULT 0,
  created_utc  TEXT NOT NULL
);
CREATE INDEX idx_job_files_job ON job_files (job_id, sort_order);

CREATE TABLE drop_files (
  id           TEXT PRIMARY KEY,
  drop_id      TEXT NOT NULL REFERENCES drops(id) ON DELETE CASCADE,
  sha256       TEXT NOT NULL CHECK (length(sha256) = 64),
  name         TEXT NOT NULL,
  display_mime TEXT NOT NULL,
  bytes        INTEGER NOT NULL,
  sort_order   INTEGER NOT NULL DEFAULT 0,
  created_utc  TEXT NOT NULL
);
CREATE INDEX idx_drop_files_drop ON drop_files (drop_id, sort_order);

CREATE TABLE agent_policies (
  token_id             TEXT PRIMARY KEY REFERENCES auth_tokens(id) ON DELETE CASCADE,
  household_id         TEXT NOT NULL REFERENCES households(id) ON DELETE CASCADE,
  mode                 TEXT NOT NULL CHECK (mode IN ('worker', 'drop_only')),
  allowed_tag_ids_json TEXT NOT NULL DEFAULT '["*"]',
  last_seen_utc        TEXT,
  created_utc          TEXT NOT NULL,
  updated_utc          TEXT NOT NULL
);
CREATE INDEX idx_agent_policies_household ON agent_policies (household_id);

CREATE TABLE agent_webhooks (
  id             TEXT PRIMARY KEY,
  household_id   TEXT NOT NULL REFERENCES households(id) ON DELETE CASCADE,
  owner_user_id  TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  agent_token_id TEXT NOT NULL REFERENCES auth_tokens(id) ON DELETE CASCADE,
  credential_id  TEXT NOT NULL REFERENCES credentials(id) ON DELETE CASCADE,
  label          TEXT NOT NULL,
  url            TEXT NOT NULL,
  enabled        INTEGER NOT NULL DEFAULT 1 CHECK (enabled IN (0, 1)),
  last_ping_utc  TEXT,
  last_status    TEXT,
  created_utc    TEXT NOT NULL,
  updated_utc    TEXT NOT NULL
);
CREATE INDEX idx_agent_webhooks_household ON agent_webhooks (household_id);
"#;
