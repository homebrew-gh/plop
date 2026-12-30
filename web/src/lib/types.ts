export interface UserProfile {
  id: string
  username: string
  display_name: string
  email: string | null
  email_verified: boolean
  role: 'admin' | 'member'
  has_password: boolean
}

export interface Household {
  slug: string
  title: string
  role: 'owner' | 'contributor' | 'reader'
}

export interface OnboardingState {
  started?: boolean
  dismissed?: boolean
  force_show?: boolean
  phone_connected?: boolean
  backup_done?: boolean
}

export interface AppPreferences {
  app_urls?: Record<string, string>
  onboarding?: OnboardingState
  [key: string]: unknown
}

export interface PreferencesResponse {
  preferences: AppPreferences
  version: number
  updated_utc: string | null
}

export type Visibility = 'private' | 'household'

export interface Tag {
  id: string
  ref: string
  version: number
  visibility: Visibility
  owner_user_id: string
  slug: string
  name: string
  icon: string
  color: string
  instructions: string
  notes?: string
  default_visibility: Visibility
  target_app: string | null
  skill_hint: string | null
  expects_review: boolean
  auto_expire_days: number | null
  pinned: boolean
  sort_order: number
  created_utc: string
  updated_utc: string
}

export interface TagInput {
  slug: string
  name: string
  icon?: string
  color?: string
  instructions?: string
  notes?: string
  default_visibility?: Visibility
  visibility?: Visibility
  target_app?: string | null
  skill_hint?: string | null
  expects_review?: boolean
  auto_expire_days?: number | null
  pinned?: boolean
  sort_order?: number
}

export interface FileMeta {
  id: string
  sha256: string
  name: string
  display_mime: string
  bytes: number
  sort_order: number
  created_utc: string
}

export type JobStatus =
  | 'waiting'
  | 'running'
  | 'needs_review'
  | 'done'
  | 'failed'
  | 'cancelled'

export interface OutputDrop {
  id: string
  title: string
  summary: string
  source_agent_label: string
  source_agent_mode: 'worker' | 'drop_only'
  state: 'new' | 'kept'
  created_utc: string
  files: FileMeta[]
}

export interface Job {
  id: string
  ref: string
  version: number
  visibility: Visibility
  owner_user_id: string
  tag_id: string | { private: true } | null
  tag_slug_snapshot: string | null
  instructions_snapshot: string
  skill_hint_snapshot: string | null
  note: string
  status: JobStatus
  claimed_by_token_id: string | null
  claimed_by_label: string | null
  lease_expires_utc: string | null
  attempts: number
  max_attempts: number
  result_summary: string | null
  error_message: string | null
  target_app: string | null
  target_ref: string | null
  target_path: string | null
  completed_utc: string | null
  reviewed_utc: string | null
  expires_utc: string | null
  created_utc: string
  updated_utc: string
  files: FileMeta[]
  output_drops: OutputDrop[]
}

export interface Drop {
  id: string
  ref: string
  version: number
  visibility: Visibility
  owner_user_id: string
  title: string
  summary: string
  source_job_id: string | { private: true } | null
  source_agent_token_id: string | null
  source_agent_label: string
  source_agent_mode: 'worker' | 'drop_only'
  state: 'new' | 'kept'
  kept_utc: string | null
  expires_utc: string | null
  created_utc: string
  updated_utc: string
  files: FileMeta[]
}

export interface MintedToken {
  id: string
  kind: 'session' | 'device' | 'api' | 'mcp' | 'peer_app'
  label: string
  scopes: string[]
  households: string[]
  allowed_visibilities: string[]
  last_used_utc: string | null
  created_utc: string
  token?: string
}

export interface AgentPolicy {
  token_id: string
  label: string
  kind: string
  scopes: string[]
  mode: 'worker' | 'drop_only'
  allowed_tag_ids: string[]
  last_seen_utc: string | null
  created_utc: string
  updated_utc: string
}

export interface AgentWebhook {
  id: string
  agent_token_id: string
  label: string
  url: string
  has_secret: boolean
  enabled: boolean
  last_ping_utc: string | null
  last_status: string | null
  created_utc: string
  updated_utc: string
}

export interface ChangesResponse {
  changed: unknown[]
  removed: unknown[]
  next_cursor: string
  more: boolean
}

export interface TrustedDevice {
  id: string
  label: string
  created_utc: string
  last_used_utc: string
  expires_utc: string
}

export interface Invitation {
  id: string
  role: 'owner' | 'contributor' | 'reader'
  email: string | null
  nostr_pubkey: string | null
  expires_utc: string
  created_utc?: string
  link?: string | null
}
