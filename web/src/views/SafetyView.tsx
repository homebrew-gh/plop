import { useEffect, useState, type FormEvent } from 'react'
import {
  Bell,
  Copy,
  KeyRound,
  Mic,
  Pencil,
  Plus,
  ShieldCheck,
  Trash2,
  X,
} from 'lucide-react'
import {
  createPolicy,
  createWebhook,
  deletePolicy,
  deleteWebhook,
  mintToken,
  pingWebhook,
  revokeToken,
  updatePolicy,
  updateWebhook,
} from '../lib/api'
import { patchPreferences } from '../lib/onboarding'
import { formatRelativeTime } from '../lib/format'
import type {
  AgentPolicy,
  AgentWebhook,
  AppPreferences,
  MintedToken,
  Tag,
} from '../lib/types'

interface SafetyViewProps {
  household: string
  tags: Tag[]
  tokens: MintedToken[]
  policies: AgentPolicy[]
  webhooks: AgentWebhook[]
  prefs: AppPreferences
  prefsVersion: number
  transcribeEnabled: boolean
  onRefresh: () => Promise<void>
  onToast: (msg: string) => void
  onError: (msg: string) => void
}

export function SafetyView({
  household,
  tags,
  tokens,
  policies,
  webhooks,
  prefs,
  transcribeEnabled,
  onRefresh,
  onToast,
  onError,
}: SafetyViewProps) {
  // Option A target app URLs
  const [urlRows, setUrlRows] = useState<{ app: string; url: string }[]>([])
  const [savingUrls, setSavingUrls] = useState(false)

  useEffect(() => {
    const existing = prefs.app_urls ?? {}
    const keys = new Set(['fiatlife', 'cypherlog', ...Object.keys(existing)])
    setUrlRows(Array.from(keys).map((app) => ({ app, url: existing[app] ?? '' })))
  }, [prefs])

  const saveAppUrls = async (e: FormEvent) => {
    e.preventDefault()
    const nextMap: Record<string, string> = {}
    for (const row of urlRows) {
      const k = row.app.trim().toLowerCase()
      const v = row.url.trim()
      if (k && v) nextMap[k] = v
    }
    setSavingUrls(true)
    try {
      await patchPreferences(household, (current) => ({ ...current, app_urls: nextMap }))
      await onRefresh()
      onToast('Saved target app URLs.')
    } catch (err) {
      onError(err instanceof Error ? err.message : 'Failed to save app URLs')
    } finally {
      setSavingUrls(false)
    }
  }

  // Mint Agent Token modal
  const [showMint, setShowMint] = useState(false)
  const [mintLabel, setMintLabel] = useState('')
  const [mintMode, setMintMode] = useState<'worker' | 'drop_only'>('worker')
  const [mintKind, setMintKind] = useState<'mcp' | 'api'>('mcp')
  const [mintVis, setMintVis] = useState<('private' | 'household')[]>(['private', 'household'])
  const [mintTagsAll, setMintTagsAll] = useState(true)
  const [mintTagIds, setMintTagIds] = useState<string[]>([])
  const [mintBusy, setMintBusy] = useState(false)
  const [mintedResult, setMintedResult] = useState<{
    token: string
    mode: 'worker' | 'drop_only'
    label: string
  } | null>(null)

  const handleMint = async (e: FormEvent) => {
    e.preventDefault()
    if (!mintLabel.trim()) return
    const scopes =
      mintMode === 'drop_only' || !mintTagsAll ? ['draft'] : ['read', 'draft']
    const kind = mintMode === 'drop_only' || !mintTagsAll ? 'api' : mintKind
    setMintBusy(true)
    try {
      const created = await mintToken({
        kind,
        label: mintLabel.trim(),
        scopes,
        households: [household],
        allowed_visibilities: mintVis.length ? mintVis : ['private'],
      })
      await createPolicy(household, {
        token_id: created.id,
        mode: mintMode,
        allowed_tag_ids: mintMode === 'drop_only' ? [] : mintTagsAll ? ['*'] : mintTagIds,
      })
      setMintedResult({ token: created.token ?? '', mode: mintMode, label: mintLabel.trim() })
      await onRefresh()
      onToast(`Minted ${mintMode} token "${mintLabel.trim()}".`)
    } catch (err) {
      onError(err instanceof Error ? err.message : 'Failed to mint token')
    } finally {
      setMintBusy(false)
    }
  }

  const workerPolicies = policies.filter((p) => p.mode === 'worker')

  // Webhook creation / delete
  const [showWhForm, setShowWhForm] = useState(false)
  const [whLabel, setWhLabel] = useState('Framework Desktop (Hermes)')
  const [whTokenId, setWhTokenId] = useState('')
  const [whUrl, setWhUrl] = useState('')
  const [whSecret, setWhSecret] = useState('')
  const [whPassword, setWhPassword] = useState('')
  const [whBusy, setWhBusy] = useState(false)
  const [pingingId, setPingingId] = useState<string | null>(null)
  const [deleteWhId, setDeleteWhId] = useState<string | null>(null)
  const [deleteWhPw, setDeleteWhPw] = useState('')
  const [editWhId, setEditWhId] = useState<string | null>(null)
  const [editWhLabel, setEditWhLabel] = useState('')
  const [editWhUrl, setEditWhUrl] = useState('')
  const [editWhEnabled, setEditWhEnabled] = useState(true)
  const [editWhSecret, setEditWhSecret] = useState('')
  const [editWhPw, setEditWhPw] = useState('')

  useEffect(() => {
    if (!whTokenId && workerPolicies.length > 0) {
      setWhTokenId(workerPolicies[0].token_id)
    }
  }, [workerPolicies, whTokenId])

  const openEditWebhook = (w: AgentWebhook) => {
    setEditWhId(w.id)
    setEditWhLabel(w.label)
    setEditWhUrl(w.url)
    setEditWhEnabled(w.enabled)
    setEditWhSecret('')
    setEditWhPw('')
  }

  const handleSaveEditWh = async (e: FormEvent) => {
    e.preventDefault()
    if (!editWhId) return
    setWhBusy(true)
    try {
      await updateWebhook(household, editWhId, {
        label: editWhLabel.trim(),
        url: editWhUrl.trim(),
        enabled: editWhEnabled,
        ...(editWhSecret ? { secret: editWhSecret } : {}),
        current_password: editWhPw,
      })
      setEditWhId(null)
      setEditWhSecret('')
      setEditWhPw('')
      await onRefresh()
      onToast('Webhook updated.')
    } catch (err) {
      onError(err instanceof Error ? err.message : 'Failed to update webhook')
    } finally {
      setWhBusy(false)
    }
  }

  const handleCreateWebhook = async (e: FormEvent) => {
    e.preventDefault()
    setWhBusy(true)
    try {
      await createWebhook(household, {
        agent_token_id: whTokenId,
        label: whLabel.trim(),
        url: whUrl.trim(),
        secret: whSecret,
        current_password: whPassword,
      })
      setWhUrl('')
      setWhSecret('')
      setWhPassword('')
      setShowWhForm(false)
      await onRefresh()
      onToast('Wake webhook saved.')
    } catch (err) {
      onError(err instanceof Error ? err.message : 'Failed to save webhook')
    } finally {
      setWhBusy(false)
    }
  }

  const handlePing = async (id: string) => {
    setPingingId(id)
    try {
      const r = await pingWebhook(household, id)
      await onRefresh()
      onToast(r.ok ? `Ping succeeded: ${r.status}` : `Ping returned: ${r.status}`)
    } catch (err) {
      onError(err instanceof Error ? err.message : 'Ping failed')
    } finally {
      setPingingId(null)
    }
  }

  const handleConfirmDeleteWh = async (e: FormEvent) => {
    e.preventDefault()
    if (!deleteWhId) return
    setWhBusy(true)
    try {
      await deleteWebhook(household, deleteWhId, deleteWhPw)
      setDeleteWhId(null)
      setDeleteWhPw('')
      await onRefresh()
      onToast('Webhook removed.')
    } catch (err) {
      onError(err instanceof Error ? err.message : 'Failed to delete webhook')
    } finally {
      setWhBusy(false)
    }
  }

  const handleRevokeAgent = async (policy: AgentPolicy) => {
    try {
      await deletePolicy(household, policy.token_id)
      await revokeToken(policy.token_id)
      await onRefresh()
      onToast(`Revoked ${policy.label}.`)
    } catch (err) {
      onError(err instanceof Error ? err.message : 'Failed to revoke agent')
    }
  }

  const handleSwitchMode = async (policy: AgentPolicy, mode: 'worker' | 'drop_only') => {
    try {
      await updatePolicy(household, policy.token_id, {
        mode,
        allowed_tag_ids: mode === 'drop_only' ? [] : ['*'],
      })
      await onRefresh()
      onToast(`Updated ${policy.label} to ${mode}.`)
    } catch (err) {
      onError(err instanceof Error ? err.message : 'Failed to update policy')
    }
  }

  const unboundTokens = tokens.filter(
    (t) => (t.kind === 'api' || t.kind === 'mcp') && !policies.some((p) => p.token_id === t.id),
  )

  const hermesSnippet = mintedResult
    ? mintedResult.mode === 'worker'
      ? `# ~/.hermes/.env\nPLOP_URL=${window.location.origin}\nPLOP_TOKEN=${mintedResult.token}\nPLOP_HOUSEHOLD=${household}\n\n# ~/.hermes/config.yaml\nmcp_servers:\n  plop:\n    url: "\${PLOP_URL}/mcp"\n    headers:\n      Authorization: "Bearer \${PLOP_TOKEN}"`
      : `# Isolated drop_only agent (e.g. Gemini)\nexport PLOP_URL=${window.location.origin}\nexport PLOP_DROP_TOKEN=${mintedResult.token}\nexport PLOP_HOUSEHOLD=${household}\n./agents/drop-only/plop_drop.py --title "Research" --stdin-name notes.md`
    : ''

  return (
    <div className="stack-lg">
      <div className="page-header">
        <div>
          <h1 className="page-title">Agents & Safety</h1>
          <p className="page-subtitle">
            Manage scoped agent tokens, Wake-and-Claim webhooks, review URLs, and voice dictation.
          </p>
        </div>
        <button
          type="button"
          className="btn btn-primary"
          onClick={() => {
            setMintedResult(null)
            setMintLabel('')
            setMintMode('worker')
            setMintTagsAll(true)
            setMintTagIds([])
            setShowMint(true)
          }}
        >
          <Plus size={15} /> Mint Agent Token
        </button>
      </div>

      {/* Zero-Key Airlock Banner */}
      <div className="callout callout-ok">
        <ShieldCheck size={20} style={{ flexShrink: 0, marginTop: 2 }} />
        <div>
          <strong>Zero-key airlock active.</strong> Plop holds no keys for FiatLife, CypherLog, email, or cloud
          drives. Agents hold their own scoped keys per app, and anything involving money waits for your approval
          inside the owning app.
        </div>
      </div>

      {/* Connected Agents */}
      <section className="panel stack-md">
        <div className="between">
          <div>
            <h2 style={{ fontSize: 18 }}>Connected Agents ({policies.length})</h2>
            <p className="small muted" style={{ margin: '2px 0 0' }}>
              Workers with wildcard tags use MCP or HTTP; restricted workers and <code>drop_only</code> agents
              are narrowed to <code>["draft"]</code> scope automatically.
            </p>
          </div>
        </div>

        {policies.length === 0 ? (
          <div className="well small muted">
            No agents bound yet. Click <strong>Mint Agent Token</strong> to connect Hermes or a drop-only cloud agent.
          </div>
        ) : (
          <div className="stack-sm">
            {policies.map((p) => (
              <div key={p.token_id} className="card between" style={{ flexWrap: 'wrap' }}>
                <div className="stack-sm" style={{ gap: 4 }}>
                  <div className="row-wrap">
                    <strong>{p.label}</strong>
                    <span className={`pill ${p.mode === 'worker' ? 'pill-success' : 'pill-accent'}`}>
                      {p.mode === 'worker' ? 'worker' : 'drop_only'}
                    </span>
                    <span className="pill-mono">{p.kind}</span>
                    <span className="pill-mono">scopes: {p.scopes.join(', ')}</span>
                  </div>
                  <div className="tiny muted">
                    Tags:{' '}
                    {p.mode === 'drop_only'
                      ? 'none (cannot read)'
                      : p.allowed_tag_ids.includes('*')
                        ? 'all tags (*)'
                        : p.allowed_tag_ids
                            .map((id) => {
                              const t = tags.find((x) => x.id === id)
                              return t ? `#${t.slug}` : id.slice(0, 8)
                            })
                            .join(', ')}
                    {' · '}Last seen: {formatRelativeTime(p.last_seen_utc)}
                  </div>
                </div>
                <div className="row-wrap">
                  <button
                    type="button"
                    className="btn btn-sm"
                    onClick={() => handleSwitchMode(p, p.mode === 'worker' ? 'drop_only' : 'worker')}
                  >
                    Switch to {p.mode === 'worker' ? 'drop_only' : 'worker'}
                  </button>
                  <button
                    type="button"
                    className="btn btn-sm btn-danger"
                    onClick={() => handleRevokeAgent(p)}
                  >
                    <Trash2 size={13} /> Revoke
                  </button>
                </div>
              </div>
            ))}
          </div>
        )}

        {unboundTokens.length > 0 && (
          <div className="callout callout-warn small">
            <div>
              <strong>{unboundTokens.length} unbound token(s)</strong> have no agent policy row and are
              default-denied (<code>404</code>) on all Plop agent routes.
            </div>
          </div>
        )}
      </section>

      {/* Wake Webhooks */}
      <section className="panel stack-md">
        <div className="between" style={{ flexWrap: 'wrap' }}>
          <div>
            <h2 className="row" style={{ fontSize: 18 }}>
              <Bell size={17} /> Wake Webhooks ({webhooks.length})
            </h2>
            <p className="small muted" style={{ margin: '2px 0 0' }}>
              Signed content-free POSTs (<code>X-Webhook-Signature-V2</code> bare hex) to Hermes port{' '}
              <code>:8644</code>. Offline desktops never fail jobs.
            </p>
          </div>
          <button
            type="button"
            className="btn btn-sm"
            disabled={workerPolicies.length === 0}
            onClick={() => setShowWhForm((s) => !s)}
          >
            <Plus size={14} /> Add Webhook
          </button>
        </div>

        {showWhForm && (
          <form className="well stack-sm" onSubmit={handleCreateWebhook}>
            <div className="grid-2">
              <label className="field">
                <span className="field-label">Label</span>
                <input className="input" value={whLabel} onChange={(e) => setWhLabel(e.target.value)} required />
              </label>
              <label className="field">
                <span className="field-label">Worker Agent</span>
                <select className="select" value={whTokenId} onChange={(e) => setWhTokenId(e.target.value)} required>
                  {workerPolicies.map((p) => (
                    <option key={p.token_id} value={p.token_id}>
                      {p.label}
                    </option>
                  ))}
                </select>
              </label>
            </div>
            <label className="field">
              <span className="field-label">Webhook URL (must be allowed in PLOP_OUTBOUND_ALLOW)</span>
              <input
                className="input mono"
                placeholder="http://192.168.1.42:8644/webhooks/plop"
                value={whUrl}
                onChange={(e) => setWhUrl(e.target.value)}
                required
              />
            </label>
            <div className="grid-2">
              <label className="field">
                <span className="field-label">Shared HMAC Secret (min 8 chars)</span>
                <input
                  type="password"
                  className="input mono"
                  minLength={8}
                  value={whSecret}
                  onChange={(e) => setWhSecret(e.target.value)}
                  required
                />
              </label>
              <label className="field">
                <span className="field-label">Your Account Password (step-up)</span>
                <input
                  type="password"
                  className="input"
                  value={whPassword}
                  onChange={(e) => setWhPassword(e.target.value)}
                  required
                />
              </label>
            </div>
            <div className="row" style={{ justifyContent: 'flex-end' }}>
              <button type="button" className="btn btn-sm" onClick={() => setShowWhForm(false)}>
                Cancel
              </button>
              <button type="submit" className="btn btn-sm btn-primary" disabled={whBusy}>
                Save Webhook
              </button>
            </div>
          </form>
        )}

        {webhooks.length === 0 ? (
          <div className="well small muted">
            No wake webhooks configured. Agents can still poll via cron/MCP catch-up.
          </div>
        ) : (
          <div className="stack-sm">
            {webhooks.map((w) => (
              <div key={w.id} className="card between" style={{ flexWrap: 'wrap' }}>
                <div className="stack-sm" style={{ gap: 3 }}>
                  <div className="row-wrap">
                    <strong>{w.label}</strong>
                    {!w.enabled && <span className="pill pill-neutral">Paused</span>}
                    {w.last_status && (
                      <span
                        className={`pill ${w.last_status.startsWith('ok') ? 'pill-success' : 'pill-warning'}`}
                      >
                        {w.last_status}
                      </span>
                    )}
                  </div>
                  <div className="tiny mono muted">
                    {w.url} · last ping: {formatRelativeTime(w.last_ping_utc)}
                  </div>
                </div>
                <div className="row">
                  <button
                    type="button"
                    className="btn btn-sm"
                    disabled={pingingId === w.id}
                    onClick={() => handlePing(w.id)}
                  >
                    {pingingId === w.id ? 'Pinging…' : 'Test Ping'}
                  </button>
                  <button
                    type="button"
                    className="btn btn-sm"
                    onClick={() => openEditWebhook(w)}
                  >
                    <Pencil size={13} /> Edit
                  </button>
                  <button
                    type="button"
                    className="btn btn-sm btn-danger"
                    onClick={() => setDeleteWhId(w.id)}
                  >
                    <Trash2 size={13} />
                  </button>
                </div>
              </div>
            ))}
          </div>
        )}
      </section>

      {/* Option A Target App URLs */}
      <form className="panel stack-md" onSubmit={saveAppUrls}>
        <div className="between" style={{ flexWrap: 'wrap' }}>
          <div>
            <h2 style={{ fontSize: 18 }}>Target App Base URLs (Option A)</h2>
            <p className="small muted" style={{ margin: '2px 0 0' }}>
              Used only in your browser to turn relative review links (like <code>/paychecks/review</code>) into
              clickable buttons. Never stores tokens.
            </p>
          </div>
          <div className="row">
            <button
              type="button"
              className="btn btn-sm"
              onClick={() => setUrlRows([...urlRows, { app: '', url: '' }])}
            >
              <Plus size={13} /> Add app
            </button>
            <button type="submit" className="btn btn-sm btn-primary" disabled={savingUrls}>
              {savingUrls ? 'Saving…' : 'Save URLs'}
            </button>
          </div>
        </div>
        <div className="stack-sm">
          {urlRows.map((row, idx) => (
            <div key={idx} className="row" style={{ gap: 10 }}>
              <input
                className="input input-sm mono"
                style={{ maxWidth: 160 }}
                placeholder="app slug"
                value={row.app}
                onChange={(e) => {
                  const next = [...urlRows]
                  next[idx] = { ...row, app: e.target.value }
                  setUrlRows(next)
                }}
              />
              <input
                className="input input-sm mono grow"
                placeholder={row.app.trim() ? `https://${row.app.trim().toLowerCase()}.local` : 'https://app.local'}
                value={row.url}
                onChange={(e) => {
                  const next = [...urlRows]
                  next[idx] = { ...row, url: e.target.value }
                  setUrlRows(next)
                }}
              />
              <button
                type="button"
                className="btn btn-icon btn-sm btn-ghost"
                onClick={() => setUrlRows(urlRows.filter((_, i) => i !== idx))}
                aria-label="Remove app URL"
              >
                <X size={14} />
              </button>
            </div>
          ))}
        </div>
      </form>

      {/* Voice Dictation Status (D7) */}
      <section className="panel stack-sm">
        <div className="between">
          <h2 className="row" style={{ fontSize: 18 }}>
            <Mic size={17} /> Voice Dictation (D7)
          </h2>
          <span className={`pill ${transcribeEnabled ? 'pill-success' : 'pill-neutral'}`}>
            {transcribeEnabled ? 'Web mic enabled' : 'Web mic hidden'}
          </span>
        </div>
        <p className="small muted" style={{ margin: 0 }}>
          {transcribeEnabled
            ? 'PLOP_TRANSCRIBE_URL is configured on Start9. Audio is forwarded in memory only and never stored.'
            : 'Start9 ships model-free. Configure PLOP_TRANSCRIBE_URL in StartOS actions ("Configure Outbound & Voice") to enable the Web mic button. Android uses bundled on-device whisper.cpp.'}
        </p>
      </section>

      {/* Mint Agent Token Modal */}
      {showMint && (
        <div className="modal-backdrop" role="dialog" aria-modal="true" aria-labelledby="mint-title">
          <div className="modal-card">
            <div className="between">
              <h2 id="mint-title" className="row">
                <KeyRound size={18} /> Mint Agent Token
              </h2>
              <button
                type="button"
                className="btn btn-icon btn-ghost"
                onClick={() => setShowMint(false)}
                aria-label="Close"
              >
                <X size={18} />
              </button>
            </div>

            {mintedResult ? (
              <div className="stack-md">
                <div className="callout callout-warn">
                  <div>
                    <strong>Copy this token now.</strong> Plop stores only a SHA-256 hash and will never show it again.
                  </div>
                </div>
                <pre className="code-block" style={{ margin: 0 }}>
                  {hermesSnippet}
                </pre>
                <div className="row" style={{ justifyContent: 'flex-end' }}>
                  <button
                    type="button"
                    className="btn btn-primary"
                    onClick={() => {
                      navigator.clipboard.writeText(hermesSnippet).then(() => onToast('Snippet copied.'))
                    }}
                  >
                    <Copy size={14} /> Copy Snippet
                  </button>
                  <button type="button" className="btn" onClick={() => setShowMint(false)}>
                    Done
                  </button>
                </div>
              </div>
            ) : (
              <form className="stack-md" onSubmit={handleMint}>
                <label className="field">
                  <span className="field-label">Agent Label</span>
                  <input
                    className="input"
                    placeholder="hermes-framework or gemini-cloud"
                    value={mintLabel}
                    onChange={(e) => setMintLabel(e.target.value)}
                    required
                  />
                </label>

                <div className="grid-2">
                  <label className="field">
                    <span className="field-label">Policy Mode</span>
                    <select
                      className="select"
                      value={mintMode}
                      onChange={(e) => setMintMode(e.target.value as 'worker' | 'drop_only')}
                    >
                      <option value="worker">worker (claim jobs + drop files)</option>
                      <option value="drop_only">drop_only (cannot read anything)</option>
                    </select>
                  </label>
                  {mintMode === 'worker' && (
                    <label className="field">
                      <span className="field-label">Token Type</span>
                      <select
                        className="select"
                        value={mintKind}
                        onChange={(e) => setMintKind(e.target.value as 'mcp' | 'api')}
                      >
                        <option value="mcp">mcp (recommended for Hermes)</option>
                        <option value="api">api (HTTP only)</option>
                      </select>
                    </label>
                  )}
                </div>

                {mintMode === 'worker' && (
                  <div className="stack-sm">
                    <label className="row small" style={{ cursor: 'pointer' }}>
                      <input
                        type="checkbox"
                        checked={mintTagsAll}
                        onChange={(e) => setMintTagsAll(e.target.checked)}
                      />
                      Allow all tags (required for <code>/mcp</code>)
                    </label>
                    {!mintTagsAll && (
                      <div className="row-wrap">
                        {tags.map((t) => (
                          <button
                            key={t.id}
                            type="button"
                            className={`tag-chip ${mintTagIds.includes(t.id) ? 'selected' : ''}`}
                            onClick={() =>
                              setMintTagIds((prev) =>
                                prev.includes(t.id) ? prev.filter((x) => x !== t.id) : [...prev, t.id],
                              )
                            }
                          >
                            #{t.slug}
                          </button>
                        ))}
                      </div>
                    )}
                  </div>
                )}

                <div className="row-wrap">
                  <span className="small muted">Visibilities:</span>
                  {(['private', 'household'] as const).map((v) => (
                    <label key={v} className="row small" style={{ cursor: 'pointer' }}>
                      <input
                        type="checkbox"
                        checked={mintVis.includes(v)}
                        onChange={(e) =>
                          setMintVis((prev) =>
                            e.target.checked ? [...new Set([...prev, v])] : prev.filter((x) => x !== v),
                          )
                        }
                      />
                      {v}
                    </label>
                  ))}
                </div>

                <div className="row" style={{ justifyContent: 'flex-end' }}>
                  <button type="button" className="btn" onClick={() => setShowMint(false)}>
                    Cancel
                  </button>
                  <button type="submit" className="btn btn-primary" disabled={mintBusy}>
                    {mintBusy ? 'Minting…' : 'Mint Token'}
                  </button>
                </div>
              </form>
            )}
          </div>
        </div>
      )}

      {/* Edit Webhook Step-up Modal */}
      {editWhId && (
        <div className="modal-backdrop" role="dialog" aria-modal="true" aria-label="Edit wake webhook">
          <form className="modal-card" style={{ maxWidth: 480 }} onSubmit={handleSaveEditWh}>
            <div className="between">
              <h3>Edit wake webhook</h3>
              <button
                type="button"
                className="btn btn-icon btn-ghost"
                onClick={() => {
                  setEditWhId(null)
                  setEditWhSecret('')
                  setEditWhPw('')
                }}
                aria-label="Close"
              >
                <X size={18} />
              </button>
            </div>
            <label className="field">
              <span className="field-label">Label</span>
              <input
                className="input"
                value={editWhLabel}
                onChange={(e) => setEditWhLabel(e.target.value)}
                required
              />
            </label>
            <label className="field">
              <span className="field-label">Webhook URL</span>
              <input
                className="input mono"
                value={editWhUrl}
                onChange={(e) => setEditWhUrl(e.target.value)}
                required
              />
            </label>
            <label className="row small" style={{ cursor: 'pointer' }}>
              <input
                type="checkbox"
                checked={editWhEnabled}
                onChange={(e) => setEditWhEnabled(e.target.checked)}
              />
              Enabled (uncheck to pause wake delivery)
            </label>
            <label className="field">
              <span className="field-label">New Shared Secret (leave blank to keep current)</span>
              <input
                type="password"
                className="input mono"
                minLength={8}
                placeholder="••••••••"
                value={editWhSecret}
                onChange={(e) => setEditWhSecret(e.target.value)}
              />
            </label>
            <label className="field">
              <span className="field-label">Current Password (step-up)</span>
              <input
                type="password"
                className="input"
                value={editWhPw}
                onChange={(e) => setEditWhPw(e.target.value)}
                required
              />
            </label>
            <div className="row" style={{ justifyContent: 'flex-end' }}>
              <button
                type="button"
                className="btn btn-sm"
                onClick={() => {
                  setEditWhId(null)
                  setEditWhSecret('')
                  setEditWhPw('')
                }}
              >
                Cancel
              </button>
              <button type="submit" className="btn btn-sm btn-primary" disabled={whBusy}>
                {whBusy ? 'Saving…' : 'Save Changes'}
              </button>
            </div>
          </form>
        </div>
      )}

      {/* Delete Webhook Step-up Modal */}
      {deleteWhId && (
        <div className="modal-backdrop" role="dialog" aria-modal="true" aria-label="Confirm delete webhook">
          <form className="modal-card" style={{ maxWidth: 420 }} onSubmit={handleConfirmDeleteWh}>
            <h3>Remove wake webhook</h3>
            <p className="small muted" style={{ margin: 0 }}>
              Confirm your password to delete this webhook and its stored HMAC secret.
            </p>
            <input
              type="password"
              className="input"
              placeholder="Current password"
              value={deleteWhPw}
              onChange={(e) => setDeleteWhPw(e.target.value)}
              required
            />
            <div className="row" style={{ justifyContent: 'flex-end' }}>
              <button
                type="button"
                className="btn btn-sm"
                onClick={() => {
                  setDeleteWhId(null)
                  setDeleteWhPw('')
                }}
              >
                Cancel
              </button>
              <button type="submit" className="btn btn-sm btn-danger" disabled={whBusy}>
                Remove
              </button>
            </div>
          </form>
        </div>
      )}
    </div>
  )
}
