import type {
  AgentPolicy,
  AgentWebhook,
  AppPreferences,
  ChangesResponse,
  Drop,
  FileMeta,
  Household,
  Invitation,
  Job,
  MintedToken,
  PreferencesResponse,
  Tag,
  TagInput,
  TrustedDevice,
  UserProfile,
  Visibility,
} from './types'
import { inferUploadMime } from './format'

export class ApiError extends Error {
  status: number
  constructor(status: number, message: string) {
    super(message)
    this.status = status
  }
}

async function request<T>(
  path: string,
  init: RequestInit = {},
): Promise<T> {
  const res = await fetch(path, {
    credentials: 'same-origin',
    ...init,
  })
  if (res.status === 204) {
    return undefined as T
  }
  const text = await res.text()
  let data: Record<string, unknown> | null = null
  if (text) {
    try {
      data = JSON.parse(text) as Record<string, unknown>
    } catch {
      data = null
    }
  }
  if (!res.ok) {
    const trimmed = text.trim()
    const isHtml = /^<!doctype|^<html/i.test(trimmed)
    const msg =
      typeof data?.error === 'string'
        ? data.error
        : trimmed && !isHtml
          ? trimmed.slice(0, 120)
          : `Request failed (${res.status})`
    throw new ApiError(res.status, msg)
  }
  return (data as unknown) as T
}

function jsonReq<T>(method: string, path: string, body: unknown = {}): Promise<T> {
  return request<T>(path, {
    method,
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify(body),
  })
}

const enc = (s: string) => encodeURIComponent(s)

// ---- Auth ----
export const getProfile = () => request<UserProfile>('/api/v1/me/profile')

export const login = (username: string, password: string, remember_device: boolean) =>
  jsonReq<Record<string, unknown>>('POST', '/api/v1/auth/login', {
    username,
    password,
    remember_device,
  })

export const logout = () => jsonReq<{ status: string }>('POST', '/api/v1/auth/logout', {})

export const nostrChallenge = () =>
  jsonReq<{ challenge: string }>('POST', '/api/v1/auth/nostr/challenge', { purpose: 'sign_in' })

export const nostrVerify = (event: Record<string, unknown>, remember_device: boolean) =>
  jsonReq<Record<string, unknown>>('POST', '/api/v1/auth/nostr/verify', {
    event,
    remember_device,
  })

// ---- Households & Preferences ----
export const listHouseholds = async (): Promise<Household[]> => {
  const r = await request<{ households: Household[] }>('/api/v1/households')
  return r.households ?? []
}

export const getPreferences = (slug: string) =>
  request<PreferencesResponse>(`/api/v1/households/${enc(slug)}/preferences`)

export const putPreferences = (
  slug: string,
  preferences: AppPreferences,
  expected_version?: number,
) =>
  jsonReq<Record<string, unknown>>('PUT', `/api/v1/households/${enc(slug)}/preferences`, {
    preferences,
    ...(expected_version != null ? { expected_version } : {}),
  })

// ---- Tags ----
export const listTags = async (slug: string): Promise<Tag[]> => {
  const r = await request<{ tags: Tag[] }>(`/api/v1/households/${enc(slug)}/tags?limit=200`)
  return r.tags ?? []
}

export const createTag = (slug: string, input: TagInput) =>
  jsonReq<Tag>('POST', `/api/v1/households/${enc(slug)}/tags`, input)

export const updateTag = (slug: string, id: string, expected_version: number, input: Partial<TagInput>) =>
  jsonReq<Tag>('PATCH', `/api/v1/households/${enc(slug)}/tags/${enc(id)}`, {
    expected_version,
    ...input,
  })

export const deleteTag = (slug: string, id: string) =>
  request<void>(`/api/v1/households/${enc(slug)}/tags/${enc(id)}`, { method: 'DELETE' })

export const restoreTag = (slug: string, id: string) =>
  jsonReq<Tag>('POST', `/api/v1/households/${enc(slug)}/tags/${enc(id)}/restore`, {})

// ---- Jobs ----
export const listJobs = async (slug: string, status?: string): Promise<Job[]> => {
  const qs = status && status !== 'all' ? `?status=${enc(status)}&limit=200` : '?limit=200'
  const r = await request<{ jobs: Job[] }>(`/api/v1/households/${enc(slug)}/jobs${qs}`)
  return r.jobs ?? []
}

export const getJob = (slug: string, id: string) =>
  request<Job>(`/api/v1/households/${enc(slug)}/jobs/${enc(id)}`)

export const uploadHouseholdFile = (slug: string, file: File) => {
  const mime = inferUploadMime(file.name, file.type)
  return request<{ sha256: string; bytes: number; mime: string }>(
    `/api/v1/households/${enc(slug)}/files`,
    {
      method: 'POST',
      headers: { 'Content-Type': mime },
      body: file,
    },
  )
}

export const createJob = (
  slug: string,
  input: {
    tag_id?: string | null
    note: string
    visibility: Visibility
    max_attempts?: number
    external_id?: string
    files?: { sha256: string; name: string; display_mime?: string }[]
  },
) => jsonReq<Job>('POST', `/api/v1/households/${enc(slug)}/jobs`, input)

export const uploadJobFile = (slug: string, jobId: string, file: File) => {
  const mime = inferUploadMime(file.name, file.type)
  const qs = new URLSearchParams({ name: file.name, mime })
  return request<FileMeta>(`/api/v1/households/${enc(slug)}/jobs/${enc(jobId)}/files?${qs.toString()}`, {
    method: 'POST',
    headers: { 'Content-Type': mime },
    body: file,
  })
}

export const retryJob = (slug: string, id: string) =>
  jsonReq<Job>('POST', `/api/v1/households/${enc(slug)}/jobs/${enc(id)}/retry`, {})

export const reviewDoneJob = (slug: string, id: string) =>
  jsonReq<Job>('POST', `/api/v1/households/${enc(slug)}/jobs/${enc(id)}/review-done`, {})

export const cancelJob = (slug: string, id: string) =>
  jsonReq<Job>('POST', `/api/v1/households/${enc(slug)}/jobs/${enc(id)}/cancel`, {})

export const deleteJob = (slug: string, id: string) =>
  request<void>(`/api/v1/households/${enc(slug)}/jobs/${enc(id)}`, { method: 'DELETE' })

export const restoreJob = (slug: string, id: string) =>
  jsonReq<Job>('POST', `/api/v1/households/${enc(slug)}/jobs/${enc(id)}/restore`, {})

export const jobFileUrl = (slug: string, jobId: string, fileId: string, download = false) =>
  `/api/v1/households/${enc(slug)}/jobs/${enc(jobId)}/files/${enc(fileId)}${download ? '?download=1' : ''}`

// ---- Drops ----
export const listDrops = async (slug: string, state?: 'new' | 'kept'): Promise<Drop[]> => {
  const qs = state ? `?state=${enc(state)}&limit=200` : '?limit=200'
  const r = await request<{ drops: Drop[] }>(`/api/v1/households/${enc(slug)}/drops${qs}`)
  return r.drops ?? []
}

export const keepDrop = (slug: string, id: string) =>
  jsonReq<Drop>('POST', `/api/v1/households/${enc(slug)}/drops/${enc(id)}/keep`, {})

export const unkeepDrop = (slug: string, id: string) =>
  jsonReq<Drop>('POST', `/api/v1/households/${enc(slug)}/drops/${enc(id)}/unkeep`, {})

export const deleteDrop = (slug: string, id: string) =>
  request<void>(`/api/v1/households/${enc(slug)}/drops/${enc(id)}`, { method: 'DELETE' })

export const restoreDrop = (slug: string, id: string) =>
  jsonReq<Drop>('POST', `/api/v1/households/${enc(slug)}/drops/${enc(id)}/restore`, {})

export const dropFileUrl = (slug: string, dropId: string, fileId: string, download = false) =>
  `/api/v1/households/${enc(slug)}/drops/${enc(dropId)}/files/${enc(fileId)}${download ? '?download=1' : ''}`

export const fetchFileText = async (url: string): Promise<string> => {
  const res = await fetch(url, { credentials: 'same-origin' })
  if (!res.ok) throw new ApiError(res.status, `Could not load file (${res.status})`)
  return res.text()
}

export const fetchFileBlob = async (url: string): Promise<Blob> => {
  const res = await fetch(url, { credentials: 'same-origin' })
  if (!res.ok) throw new ApiError(res.status, `Could not load file (${res.status})`)
  return res.blob()
}

// ---- Tokens, Policies & Webhooks ----
export const listTokens = async (): Promise<MintedToken[]> => {
  const r = await request<{ tokens: MintedToken[] }>('/api/v1/auth/tokens')
  return r.tokens ?? []
}

export const mintToken = (input: {
  kind: 'api' | 'mcp'
  label: string
  scopes: string[]
  households: string[]
  allowed_visibilities: string[]
}) => jsonReq<MintedToken>('POST', '/api/v1/auth/tokens', input)

export const revokeToken = (id: string) =>
  request<void>(`/api/v1/auth/tokens/${enc(id)}`, { method: 'DELETE' })

export const listPolicies = async (slug: string): Promise<AgentPolicy[]> => {
  const r = await request<{ policies: AgentPolicy[] }>(`/api/v1/households/${enc(slug)}/agents/policies`)
  return r.policies ?? []
}

export const createPolicy = (
  slug: string,
  input: { token_id: string; mode: 'worker' | 'drop_only'; allowed_tag_ids: string[] },
) => jsonReq<AgentPolicy>('POST', `/api/v1/households/${enc(slug)}/agents/policies`, input)

export const updatePolicy = (
  slug: string,
  tokenId: string,
  input: { mode?: 'worker' | 'drop_only'; allowed_tag_ids?: string[] },
) => jsonReq<AgentPolicy>('PATCH', `/api/v1/households/${enc(slug)}/agents/policies/${enc(tokenId)}`, input)

export const deletePolicy = (slug: string, tokenId: string) =>
  request<void>(`/api/v1/households/${enc(slug)}/agents/policies/${enc(tokenId)}`, { method: 'DELETE' })

export const listWebhooks = async (slug: string): Promise<AgentWebhook[]> => {
  const r = await request<{ webhooks: AgentWebhook[] }>(`/api/v1/households/${enc(slug)}/agents/webhooks`)
  return r.webhooks ?? []
}

export const createWebhook = (
  slug: string,
  input: {
    agent_token_id: string
    label: string
    url: string
    secret: string
    enabled?: boolean
    current_password: string
  },
) => jsonReq<AgentWebhook>('POST', `/api/v1/households/${enc(slug)}/agents/webhooks`, input)

export const updateWebhook = (
  slug: string,
  id: string,
  input: {
    label?: string
    url?: string
    secret?: string
    enabled?: boolean
    current_password: string
  },
) => jsonReq<AgentWebhook>('PATCH', `/api/v1/households/${enc(slug)}/agents/webhooks/${enc(id)}`, input)

export const deleteWebhook = (slug: string, id: string, current_password: string) =>
  jsonReq<void>('DELETE', `/api/v1/households/${enc(slug)}/agents/webhooks/${enc(id)}`, {
    current_password,
  })

export const pingWebhook = (slug: string, id: string) =>
  jsonReq<{ ok: boolean; status: string; pinged_utc: string }>(
    'POST',
    `/api/v1/households/${enc(slug)}/agents/webhooks/${enc(id)}/ping`,
    {},
  )

// ---- Optional Ephemeral Transcription (D7) ----
export const getTranscribeStatus = async (): Promise<boolean> => {
  try {
    const r = await request<{ enabled: boolean }>('/api/v1/transcribe/status')
    return Boolean(r.enabled)
  } catch {
    return false
  }
}

export const transcribeAudio = async (blob: Blob, filename = 'dictation.webm'): Promise<string> => {
  const mime = blob.type || 'audio/webm'
  const r = await request<{ text: string }>(`/api/v1/transcribe?filename=${enc(filename)}`, {
    method: 'POST',
    headers: { 'Content-Type': mime },
    body: blob,
  })
  return r.text ?? ''
}

// ---- Change Feed & Job Edit ----
export const getChanges = (
  slug: string,
  opts: { cursor?: string; start?: 'now'; limit?: number } = {},
) => {
  const qs = new URLSearchParams()
  if (opts.cursor) qs.set('cursor', opts.cursor)
  if (opts.start) qs.set('start', opts.start)
  if (opts.limit != null) qs.set('limit', String(opts.limit))
  const suffix = qs.toString() ? `?${qs.toString()}` : ''
  return request<ChangesResponse>(`/api/v1/households/${enc(slug)}/changes${suffix}`)
}

export const updateJob = (
  slug: string,
  id: string,
  expected_version: number,
  input: { note?: string; max_attempts?: number },
) =>
  jsonReq<Job>('PATCH', `/api/v1/households/${enc(slug)}/jobs/${enc(id)}`, {
    expected_version,
    ...input,
  })

// ---- Account, Password Reset, Devices & Invitations ----
export const patchProfile = (input: {
  display_name?: string
  password?: string
  current_password?: string
}) => jsonReq<{ status: string }>('PATCH', '/api/v1/me/profile', input)

export const confirmPasswordReset = (token: string, new_password: string) =>
  jsonReq<{ status: string }>('POST', '/api/v1/auth/password-reset/confirm', {
    token,
    new_password,
  })

export const listDevices = async (): Promise<TrustedDevice[]> => {
  const r = await request<{ devices: TrustedDevice[] }>('/api/v1/me/devices')
  return r.devices ?? []
}

export const revokeDevice = (id: string) =>
  request<void>(`/api/v1/me/devices/${enc(id)}`, { method: 'DELETE' })

export const listInvitations = async (slug: string): Promise<Invitation[]> => {
  const r = await request<{ invitations: Invitation[] }>(
    `/api/v1/households/${enc(slug)}/invitations`,
  )
  return r.invitations ?? []
}

export const createInvitation = (
  slug: string,
  input: { email?: string; npub?: string; role: 'owner' | 'contributor' | 'reader' },
) => jsonReq<Invitation>('POST', `/api/v1/households/${enc(slug)}/invitations`, input)

export const revokeInvitation = (slug: string, id: string) =>
  request<void>(`/api/v1/households/${enc(slug)}/invitations/${enc(id)}`, { method: 'DELETE' })

export const acceptInvitation = (input: {
  token: string
  username?: string
  display_name?: string
  password?: string
  remember_device?: boolean
}) => jsonReq<{ status: string; household?: string }>('POST', '/api/v1/invitations/accept', input)
