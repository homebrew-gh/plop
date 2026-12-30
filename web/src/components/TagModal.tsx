import { useState, type FormEvent } from 'react'
import { Lock, Sparkles, X } from 'lucide-react'
import { createTag } from '../lib/api'
import { slugify } from '../lib/format'
import { seedStarterTags, STARTER_TAGS } from '../lib/starterTags'
import type { Tag, Visibility } from '../lib/types'
import { MicButton } from './MicButton'

const COLORS = ['emerald', 'orange', 'teal', 'blue', 'rose', 'slate']
const ICONS = ['tag', 'wallet', 'shield', 'file-text', 'receipt', 'sparkles', 'home']

interface TagModalProps {
  household: string
  transcribeEnabled: boolean
  existingTags?: Tag[]
  onSeededStarterTags?: (created: Tag[]) => void
  onClose: () => void
  onCreated: (tag: Tag) => void
  onError: (msg: string) => void
}

export function TagModal({
  household,
  transcribeEnabled,
  existingTags,
  onSeededStarterTags,
  onClose,
  onCreated,
  onError,
}: TagModalProps) {
  const [name, setName] = useState('')
  const [slug, setSlug] = useState('')
  const [slugTouched, setSlugTouched] = useState(false)
  const [color, setColor] = useState('emerald')
  const [icon, setIcon] = useState('tag')
  const [defaultVis, setDefaultVis] = useState<Visibility>('private')
  const [targetApp, setTargetApp] = useState('')
  const [skillHint, setSkillHint] = useState('')
  const [expectsReview, setExpectsReview] = useState(false)
  const [autoExpireDays, setAutoExpireDays] = useState('')
  const [pinned, setPinned] = useState(true)
  const [instructions, setInstructions] = useState('')
  const [notes, setNotes] = useState('')
  const [busy, setBusy] = useState(false)
  const [seeding, setSeeding] = useState(false)
  const [err, setErr] = useState<string | null>(null)

  const missingStarterSlugs = onSeededStarterTags
    ? STARTER_TAGS.filter(
        (spec) => !(existingTags ?? []).some((t) => t.slug.toLowerCase() === spec.slug.toLowerCase()),
      ).map((spec) => `#${spec.slug}`)
    : []

  const handleSeedStarters = async () => {
    if (!onSeededStarterTags) return
    setErr(null)
    setSeeding(true)
    try {
      const created = await seedStarterTags(household, existingTags ?? [])
      onSeededStarterTags(created)
    } catch (e2) {
      const msg = e2 instanceof Error ? e2.message : 'Failed to add starter tags'
      setErr(msg)
      onError(msg)
    } finally {
      setSeeding(false)
    }
  }

  const handleName = (v: string) => {
    setName(v)
    if (!slugTouched) setSlug(slugify(v))
  }

  const submit = async (e: FormEvent) => {
    e.preventDefault()
    setErr(null)
    const finalSlug = slugify(slug || name)
    if (!name.trim() || !finalSlug) {
      setErr('Name and slug are required.')
      return
    }
    const expire = autoExpireDays.trim() ? Number.parseInt(autoExpireDays, 10) : null
    if (expire !== null && (!Number.isFinite(expire) || expire < 1 || expire > 3650)) {
      setErr('Auto-expire days must be between 1 and 3650.')
      return
    }
    setBusy(true)
    try {
      const created = await createTag(household, {
        name: name.trim(),
        slug: finalSlug,
        color,
        icon,
        default_visibility: defaultVis,
        visibility: defaultVis,
        target_app: targetApp.trim().toLowerCase() || null,
        skill_hint: skillHint.trim().toLowerCase() || null,
        expects_review: expectsReview,
        auto_expire_days: expire,
        pinned,
        instructions,
        notes,
      })
      onCreated(created)
    } catch (e2) {
      const msg = e2 instanceof Error ? e2.message : 'Failed to create tag'
      setErr(msg)
      onError(msg)
    } finally {
      setBusy(false)
    }
  }

  return (
    <div className="modal-backdrop" role="dialog" aria-modal="true" aria-labelledby="new-tag-title">
      <form className="modal-card" onSubmit={submit}>
        <div className="between">
          <div>
            <h2 id="new-tag-title">New Quick Tag</h2>
            <p className="small muted" style={{ margin: '2px 0 0' }}>
              Human-only playbook. Agents can read instructions, never edit tags or read your personal notes.
            </p>
          </div>
          <button type="button" className="btn btn-icon btn-ghost" onClick={onClose} aria-label="Close">
            <X size={18} />
          </button>
        </div>

        {missingStarterSlugs.length > 0 && (
          <div className="well between" style={{ flexWrap: 'wrap', gap: 10 }}>
            <span className="small muted">
              Want a head start? Add {missingStarterSlugs.join(', ')}.
            </span>
            <button
              id="tag-modal-seed-starters"
              type="button"
              className="btn btn-sm"
              disabled={busy || seeding}
              onClick={handleSeedStarters}
            >
              <Sparkles size={13} /> {seeding ? 'Adding…' : 'Add Starter Tags'}
            </button>
          </div>
        )}

        {err && <div className="callout callout-err">{err}</div>}

        <div className="grid-2">
          <label className="field">
            <span className="field-label">Display Name</span>
            <input
              id="tag-modal-name"
              className="input"
              placeholder="e.g. Roof Quotes"
              value={name}
              onChange={(e) => handleName(e.target.value)}
              required
            />
          </label>
          <label className="field">
            <span className="field-label">Slug (#handle)</span>
            <input
              id="tag-modal-slug"
              className="input mono"
              placeholder="roof-quotes"
              value={slug}
              onChange={(e) => {
                setSlugTouched(true)
                setSlug(e.target.value.toLowerCase())
              }}
              required
            />
          </label>
        </div>

        <div className="grid-2">
          <label className="field">
            <span className="field-label">Color</span>
            <select className="select" value={color} onChange={(e) => setColor(e.target.value)}>
              {COLORS.map((c) => (
                <option key={c} value={c}>
                  {c}
                </option>
              ))}
            </select>
          </label>
          <label className="field">
            <span className="field-label">Icon</span>
            <select className="select" value={icon} onChange={(e) => setIcon(e.target.value)}>
              {ICONS.map((ic) => (
                <option key={ic} value={ic}>
                  {ic}
                </option>
              ))}
            </select>
          </label>
        </div>

        <div className="grid-2">
          <label className="field">
            <span className="field-label">Default Visibility</span>
            <select
              className="select"
              value={defaultVis}
              onChange={(e) => setDefaultVis(e.target.value as Visibility)}
            >
              <option value="private">Private (only you)</option>
              <option value="household">Household (shared)</option>
            </select>
          </label>
          <label className="field">
            <span className="field-label">Auto-expire after done (days)</span>
            <input
              className="input"
              type="number"
              min={1}
              max={3650}
              placeholder="Manual cleanup"
              value={autoExpireDays}
              onChange={(e) => setAutoExpireDays(e.target.value)}
            />
          </label>
        </div>

        <div className="grid-2">
          <label className="field">
            <span className="field-label">Target App (optional)</span>
            <input
              className="input mono"
              placeholder="fiatlife or cypherlog"
              value={targetApp}
              onChange={(e) => setTargetApp(e.target.value)}
            />
          </label>
          <label className="field">
            <span className="field-label">Hermes Skill Hint (optional)</span>
            <input
              className="input mono"
              placeholder="fiatlife-paycheck"
              value={skillHint}
              onChange={(e) => setSkillHint(e.target.value)}
            />
          </label>
        </div>

        <div className="row-wrap">
          <label className="row small" style={{ cursor: 'pointer' }}>
            <input type="checkbox" checked={pinned} onChange={(e) => setPinned(e.target.checked)} />
            Pin to Share Sheet & Quick Plop Bar
          </label>
          <label className="row small" style={{ cursor: 'pointer' }}>
            <input
              type="checkbox"
              checked={expectsReview}
              onChange={(e) => setExpectsReview(e.target.checked)}
            />
            <span>
              Expect human review (<code>needs_review</code>)
            </span>
          </label>
        </div>

        <div className="field">
          <div className="field-label">
            <span>Saved Instructions (Markdown · sent to agent)</span>
            <MicButton
              enabled={transcribeEnabled}
              onText={(t) => setInstructions((prev) => (prev ? `${prev}\n${t}` : t))}
              onError={onError}
            />
          </div>
          <textarea
            id="tag-modal-instructions"
            className="textarea mono"
            rows={4}
            placeholder="Compare total cost, warranty length, and red flags. Drop a Markdown summary."
            value={instructions}
            onChange={(e) => setInstructions(e.target.value)}
          />
        </div>

        <div className="field">
          <div className="field-label">
            <span className="row">
              <Lock size={12} /> Personal Notes (human-only · NEVER sent to agents)
            </span>
            <MicButton
              enabled={transcribeEnabled}
              onText={(t) => setNotes((prev) => (prev ? `${prev}\n${t}` : t))}
              onError={onError}
            />
          </div>
          <textarea
            id="tag-modal-notes"
            className="textarea"
            rows={2}
            placeholder="Personal reminders about this tag (never leaves your eyes)."
            value={notes}
            onChange={(e) => setNotes(e.target.value)}
          />
        </div>

        <div className="row" style={{ justifyContent: 'flex-end' }}>
          <button type="button" className="btn" onClick={onClose}>
            Cancel
          </button>
          <button id="tag-modal-submit" type="submit" className="btn btn-primary" disabled={busy}>
            {busy ? 'Saving…' : 'Create Tag'}
          </button>
        </div>
      </form>
    </div>
  )
}
