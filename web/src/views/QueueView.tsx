import { useCallback, useEffect, useMemo, useRef, useState, type DragEvent, type FormEvent } from 'react'
import {
  CheckCircle2,
  ChevronDown,
  ChevronUp,
  Download,
  ExternalLink,
  Eye,
  FileText,
  Pencil,
  Plus,
  RefreshCw,
  RotateCcw,
  Save,
  Send,
  Trash2,
  Upload,
  X,
  XCircle,
} from 'lucide-react'
import {
  cancelJob,
  createJob,
  deleteJob,
  dropFileUrl,
  jobFileUrl,
  restoreJob,
  retryJob,
  reviewDoneJob,
  updateJob,
  uploadHouseholdFile,
} from '../lib/api'
import {
  formatBytes,
  formatRelativeTime,
  inferUploadMime,
  makeExternalId,
  makePastedFilename,
  MAX_UPLOAD_BYTES,
  resolveReviewUrl,
} from '../lib/format'
import { isGettingStartedVisible } from '../lib/onboarding'
import type { AppPreferences, FileMeta, Job, JobStatus, OnboardingState, Tag, Visibility } from '../lib/types'
import { FilePreview } from '../components/FilePreview'
import { GettingStartedCard } from '../components/GettingStartedCard'
import { MicButton } from '../components/MicButton'
import { TagModal } from '../components/TagModal'

const STATUS_META: Record<JobStatus, { label: string; badge: string }> = {
  waiting: { label: 'Floating on pad', badge: 'pill-warning' },
  running: { label: 'Grabbed by agent', badge: 'pill-accent' },
  needs_review: { label: 'Needs review', badge: 'pill-warning' },
  done: { label: 'Done', badge: 'pill-success' },
  failed: { label: 'Failed', badge: 'pill-danger' },
  cancelled: { label: 'Cancelled', badge: 'pill-neutral' },
}

const FILTERS: { key: string; label: string }[] = [
  { key: 'all', label: 'All' },
  { key: 'needs_review', label: 'Needs Review' },
  { key: 'waiting', label: 'Waiting' },
  { key: 'running', label: 'Running' },
  { key: 'done', label: 'Done' },
  { key: 'failed', label: 'Failed' },
]

interface QueueViewProps {
  household: string
  householdRole: 'owner' | 'contributor' | 'reader'
  tags: Tag[]
  jobs: Job[]
  prefs: AppPreferences
  transcribeEnabled: boolean
  onRefresh: () => Promise<void>
  onTagCreated: (tag: Tag) => void
  onUpdateOnboarding: (updater: (current: OnboardingState) => OnboardingState) => Promise<void>
  onOpenSafety: () => void
  onOpenSettings: () => void
  onToast: (msg: string, undo?: () => void) => void
  onError: (msg: string) => void
}

export function QueueView({
  household,
  householdRole,
  tags,
  jobs,
  prefs,
  transcribeEnabled,
  onRefresh,
  onTagCreated,
  onUpdateOnboarding,
  onOpenSafety,
  onOpenSettings,
  onToast,
  onError,
}: QueueViewProps) {
  const [filter, setFilter] = useState('all')
  const [query, setQuery] = useState('')
  const [selectedId, setSelectedId] = useState<string | null>(null)
  const [files, setFiles] = useState<File[]>([])
  const [dragging, setDragging] = useState(false)
  const [tagId, setTagId] = useState<string | null>(null)
  const [note, setNote] = useState('')
  const [vis, setVis] = useState<Visibility>('private')
  const [submitting, setSubmitting] = useState(false)
  const [uploadProgress, setUploadProgress] = useState<string | null>(null)
  const [editingNote, setEditingNote] = useState(false)
  const [draftNote, setDraftNote] = useState('')
  const [actionBusy, setActionBusy] = useState(false)
  const [showInstr, setShowInstr] = useState(false)
  const [showSnap, setShowSnap] = useState(false)
  const [showTagModal, setShowTagModal] = useState(false)
  const [previewTarget, setPreviewTarget] = useState<{
    file: FileMeta
    viewUrl: string
    downloadUrl: string
  } | null>(null)

  const fileInputRef = useRef<HTMLInputElement | null>(null)
  const noteInputRef = useRef<HTMLTextAreaElement | null>(null)
  const quickDropRef = useRef<HTMLFormElement | null>(null)

  const sortedTags = useMemo(
    () =>
      [...tags].sort((a, b) => {
        if (a.pinned !== b.pinned) return a.pinned ? -1 : 1
        return a.sort_order - b.sort_order || a.name.localeCompare(b.name)
      }),
    [tags],
  )

  const selectedTag = useMemo(() => tags.find((t) => t.id === tagId) ?? null, [tags, tagId])

  const filteredJobs = useMemo(() => {
    const q = query.trim().toLowerCase()
    return jobs.filter((j) => {
      if (filter !== 'all' && j.status !== filter) return false
      if (!q) return true
      const haystack = [
        j.tag_slug_snapshot ?? '',
        j.note,
        j.result_summary ?? '',
        j.target_app ?? '',
        j.error_message ?? '',
        ...j.files.map((f) => f.name),
      ]
        .join(' ')
        .toLowerCase()
      return haystack.includes(q)
    })
  }, [jobs, filter, query])

  const activeJob = useMemo(() => {
    if (selectedId) {
      const hit = filteredJobs.find((j) => j.id === selectedId)
      if (hit) return hit
    }
    return filteredJobs[0] ?? null
  }, [filteredJobs, selectedId])

  useEffect(() => {
    setEditingNote(false)
    setDraftNote(activeJob?.note ?? '')
  }, [activeJob?.id, activeJob?.note])

  const pickTag = (t: Tag | null) => {
    setTagId(t ? t.id : null)
    if (t) setVis(t.default_visibility)
  }

  const addFileObjects = useCallback(
    (incoming: File[]) => {
      setFiles((prev) => {
        const next = [...prev]
        for (const f of incoming) {
          if (f.size === 0) {
            onError(`Empty file "${f.name}" cannot be uploaded.`)
            continue
          }
          if (f.size > MAX_UPLOAD_BYTES) {
            onError(`"${f.name}" exceeds the 64 MB per-file limit.`)
            continue
          }
          if (!next.some((x) => x.name === f.name && x.size === f.size)) {
            next.push(f)
          }
        }
        return next
      })
    },
    [onError],
  )

  const addFiles = (list: FileList | null) => {
    if (!list) return
    addFileObjects(Array.from(list))
  }

  useEffect(() => {
    if (showTagModal || previewTarget) return
    const onPaste = (e: ClipboardEvent) => {
      const items = e.clipboardData?.items
      if (!items) return
      const pasted: File[] = []
      for (const item of Array.from(items)) {
        if (item.kind !== 'file') continue
        const raw = item.getAsFile()
        if (!raw) continue
        const needsRename =
          !raw.name || raw.name === 'image.png' || raw.name === 'image.jpg' || raw.name === 'blob'
        const finalFile = needsRename
          ? new File([raw], makePastedFilename(raw.type || 'image/png'), {
              type: raw.type || 'image/png',
            })
          : raw
        pasted.push(finalFile)
      }
      if (pasted.length === 0) return
      e.preventDefault()
      addFileObjects(pasted)
      onToast(
        pasted.length === 1
          ? `Pasted ${pasted[0].name} onto the lilypad.`
          : `Pasted ${pasted.length} files onto the lilypad.`,
      )
    }
    window.addEventListener('paste', onPaste)
    return () => window.removeEventListener('paste', onPaste)
  }, [showTagModal, previewTarget, addFileObjects, onToast])

  const handleSaveNote = async () => {
    if (!activeJob) return
    setActionBusy(true)
    try {
      await updateJob(household, activeJob.id, activeJob.version, { note: draftNote.trim() })
      setEditingNote(false)
      await onRefresh()
      onToast('Job note updated.')
    } catch (err) {
      onError(err instanceof Error ? err.message : 'Failed to update note')
    } finally {
      setActionBusy(false)
    }
  }

  const handleDrop = (e: DragEvent<HTMLDivElement>) => {
    e.preventDefault()
    setDragging(false)
    addFiles(e.dataTransfer.files)
  }

  const handleSubmit = async (e: FormEvent) => {
    e.preventDefault()
    if (files.length === 0 && !note.trim() && !tagId) {
      onError('Drop a file, pick a tag, or add a note first.')
      return
    }
    setSubmitting(true)
    setUploadProgress(null)
    try {
      const uploadedFiles: { sha256: string; name: string; display_mime: string }[] = []
      for (let i = 0; i < files.length; i++) {
        const f = files[i]
        setUploadProgress(`Uploading ${i + 1}/${files.length}…`)
        const res = await uploadHouseholdFile(household, f)
        uploadedFiles.push({
          sha256: res.sha256,
          name: f.name,
          display_mime: inferUploadMime(f.name, f.type),
        })
      }
      setUploadProgress('Plopping…')
      const created = await createJob(household, {
        tag_id: tagId,
        note: note.trim(),
        visibility: vis,
        external_id: makeExternalId('web'),
        ...(uploadedFiles.length > 0 ? { files: uploadedFiles } : {}),
      })
      setFiles([])
      setNote('')
      setSelectedId(created.id)
      await onRefresh()
      onToast('Plopped into the pond.')
    } catch (err) {
      onError(err instanceof Error ? err.message : 'Failed to create job')
    } finally {
      setSubmitting(false)
      setUploadProgress(null)
    }
  }

  const runAction = async (fn: () => Promise<unknown>, okMsg: string) => {
    setActionBusy(true)
    try {
      await fn()
      await onRefresh()
      onToast(okMsg)
    } catch (err) {
      onError(err instanceof Error ? err.message : 'Action failed')
    } finally {
      setActionBusy(false)
    }
  }

  const handleDeleteJob = async (job: Job) => {
    setActionBusy(true)
    try {
      await deleteJob(household, job.id)
      await onRefresh()
      onToast('Job removed.', () => {
        restoreJob(household, job.id)
          .then(() => onRefresh())
          .catch((e) => onError(e instanceof Error ? e.message : 'Restore failed'))
      })
    } catch (err) {
      onError(err instanceof Error ? err.message : 'Delete failed')
    } finally {
      setActionBusy(false)
    }
  }

  const appUrls = prefs.app_urls ?? {}
  const showGettingStarted = isGettingStartedVisible(prefs.onboarding, tags.length > 0)

  const reviewUrl = activeJob
    ? resolveReviewUrl(appUrls, activeJob.target_app, activeJob.target_path)
    : null

  return (
    <div className="stack-lg">
      <div className="page-header">
        <div>
          <h1 className="page-title">Plop into the Pond →</h1>
          <p className="page-subtitle">
            Drop files or quick note-only tasks, pick a playbook tag, and track every handoff.
          </p>
        </div>
        <button type="button" className="btn btn-sm" onClick={() => onRefresh()}>
          <RefreshCw size={14} /> Refresh
        </button>
      </div>

      {showGettingStarted && prefs.onboarding && (
        <GettingStartedCard
          onboarding={prefs.onboarding}
          hasTag={tags.length > 0}
          isOwner={householdRole === 'owner'}
          onAddTag={() => setShowTagModal(true)}
          onTogglePhone={(checked) =>
            void onUpdateOnboarding((cur) => ({
              ...cur,
              phone_connected: checked,
              ...(checked && tags.length > 0 && cur.backup_done ? { force_show: false } : {}),
            }))
          }
          onToggleBackup={(checked) =>
            void onUpdateOnboarding((cur) => ({
              ...cur,
              backup_done: checked,
              ...(checked && tags.length > 0 && cur.phone_connected ? { force_show: false } : {}),
            }))
          }
          onDismiss={() =>
            void onUpdateOnboarding((cur) => ({
              ...cur,
              dismissed: true,
              force_show: false,
            }))
          }
          onOpenSettings={onOpenSettings}
        />
      )}

      {/* Quick Plop Bar */}
      <form ref={quickDropRef} className="quick-drop" onSubmit={handleSubmit}>
        <div
          className={`dropzone ${dragging ? 'dragging' : ''}`}
          onDragOver={(e) => {
            e.preventDefault()
            setDragging(true)
          }}
          onDragLeave={() => setDragging(false)}
          onDrop={handleDrop}
          onClick={() => fileInputRef.current?.click()}
          role="button"
          tabIndex={0}
          onKeyDown={(e) => {
            if (e.key === 'Enter' || e.key === ' ') {
              e.preventDefault()
              fileInputRef.current?.click()
            }
          }}
        >
          <input
            ref={fileInputRef}
            type="file"
            multiple
            hidden
            onChange={(e) => {
              addFiles(e.target.files)
              e.target.value = ''
            }}
          />
          <div className="row" style={{ gap: 12 }}>
            <Upload size={22} color="var(--plop-primary)" />
            <div>
              <strong>Drop files onto the lilypad</strong>
              <div className="small muted">PDFs, photos, Markdown, CSV — up to 64 MB each (optional for note-only jobs)</div>
            </div>
          </div>
          <span className="btn btn-sm">Choose files</span>
        </div>

        {files.length > 0 && (
          <div className="row-wrap">
            {files.map((f, idx) => (
              <span key={`${f.name}-${idx}`} className="file-chip">
                <FileText size={13} />
                <span className="truncate" style={{ maxWidth: 200 }}>
                  {f.name}
                </span>
                <span className="muted tiny">{formatBytes(f.size)}</span>
                <button
                  type="button"
                  className="btn-ghost"
                  style={{ border: 0, padding: 0, display: 'inline-flex' }}
                  onClick={() => setFiles(files.filter((_, i) => i !== idx))}
                  aria-label={`Remove ${f.name}`}
                >
                  <X size={13} />
                </button>
              </span>
            ))}
          </div>
        )}

        <div className="stack-sm">
          <div className="row-wrap">
            <button
              type="button"
              className={`tag-chip ${tagId === null ? 'selected' : ''}`}
              onClick={() => pickTag(null)}
            >
              No tag
            </button>
            {sortedTags.map((t) => (
              <button
                key={t.id}
                type="button"
                className={`tag-chip ${tagId === t.id ? 'selected' : ''}`}
                onClick={() => pickTag(t)}
              >
                <span className={`tag-dot tag-color-${t.color}`} />
                <span>#{t.slug}</span>
              </button>
            ))}
            <button
              id="quick-new-tag-btn"
              type="button"
              className="tag-chip tag-chip-new"
              onClick={() => setShowTagModal(true)}
            >
              <Plus size={13} /> New tag
            </button>
          </div>

          {selectedTag && (
            <div className="well stack-sm" style={{ padding: '9px 12px' }}>
              <button
                type="button"
                className="between btn-ghost"
                style={{ border: 0, padding: 0, background: 'transparent', width: '100%' }}
                onClick={() => setShowInstr((s) => !s)}
              >
                <span className="small">
                  <strong>#{selectedTag.slug}</strong>
                  {selectedTag.skill_hint && (
                    <span className="pill-mono" style={{ marginLeft: 8 }}>
                      {selectedTag.skill_hint}
                    </span>
                  )}
                  {selectedTag.expects_review && (
                    <span className="pill pill-warning" style={{ marginLeft: 6 }}>
                      needs review
                    </span>
                  )}
                </span>
                {showInstr ? <ChevronUp size={15} /> : <ChevronDown size={15} />}
              </button>
              {showInstr && (
                <div className="small muted mono" style={{ whiteSpace: 'pre-wrap' }}>
                  {selectedTag.instructions || 'No saved instructions yet.'}
                </div>
              )}
            </div>
          )}
        </div>

        <div className="field">
          <div className="field-label">
            <span>Note for the agent (optional)</span>
            <MicButton
              enabled={transcribeEnabled}
              onText={(t) => setNote((prev) => (prev ? `${prev} ${t}` : t))}
              onError={onError}
            />
          </div>
          <textarea
            ref={noteInputRef}
            id="quick-note-input"
            className="textarea"
            rows={2}
            placeholder="e.g. Includes Q4 bonus — flag any deduction changes over 10%."
            value={note}
            onChange={(e) => setNote(e.target.value)}
          />
        </div>

        <div className="between" style={{ flexWrap: 'wrap' }}>
          <div className="segmented" role="group" aria-label="Visibility">
            <button
              type="button"
              className={`seg-btn ${vis === 'private' ? 'active' : ''}`}
              onClick={() => setVis('private')}
            >
              Private
            </button>
            <button
              type="button"
              className={`seg-btn ${vis === 'household' ? 'active' : ''}`}
              onClick={() => setVis('household')}
            >
              Household
            </button>
          </div>
          <button id="plop-submit-btn" type="submit" className="btn btn-primary" disabled={submitting}>
            <Send size={15} /> {submitting ? (uploadProgress ?? 'Plopping…') : 'Plop It'}
          </button>
        </div>
      </form>

      {/* Filter Pills & Search */}
      <div className="row-wrap between">
        <div className="filter-strip">
          {FILTERS.map((f) => {
            const count = f.key === 'all' ? jobs.length : jobs.filter((j) => j.status === f.key).length
            return (
              <button
                key={f.key}
                type="button"
                className={`filter-pill ${filter === f.key ? 'active' : ''}`}
                onClick={() => setFilter(f.key)}
              >
                {f.label} ({count})
              </button>
            )
          })}
        </div>
        <input
          id="queue-search-input"
          className="input input-sm"
          style={{ maxWidth: 240 }}
          placeholder="Search jobs…"
          value={query}
          onChange={(e) => setQuery(e.target.value)}
        />
      </div>

      {/* Master-Detail Queue */}
      {filteredJobs.length === 0 ? (
        <div className="empty-state">
          <img src="/logo.svg" alt="" style={{ width: 52, height: 52, opacity: 0.9 }} />
          {jobs.length === 0 ? (
            <>
              <span className="small">
                No jobs yet. Drop a file or quick note for an agent to pick up.
              </span>
              <button
                type="button"
                className="btn btn-primary"
                onClick={() => {
                  quickDropRef.current?.scrollIntoView({ behavior: 'smooth', block: 'center' })
                  noteInputRef.current?.focus()
                }}
              >
                Add a job
              </button>
            </>
          ) : (
            <>
              <span className="small">No jobs match your filters.</span>
              <button
                type="button"
                className="btn"
                onClick={() => {
                  setFilter('all')
                  setQuery('')
                }}
              >
                Clear filters
              </button>
            </>
          )}
        </div>
      ) : (
        <div className="split">
          <div className="list-col">
            {filteredJobs.map((j) => {
              const sm = STATUS_META[j.status] ?? STATUS_META.waiting
              const isSel = activeJob?.id === j.id
              return (
                <button
                  key={j.id}
                  type="button"
                  className={`item-card ${isSel ? 'selected' : ''}`}
                  onClick={() => {
                    setSelectedId(j.id)
                    setShowSnap(false)
                  }}
                >
                  <div className="between">
                    <span className="row" style={{ gap: 6 }}>
                      <strong className="mono" style={{ fontSize: 13 }}>
                        {j.tag_slug_snapshot ? `#${j.tag_slug_snapshot}` : '#inbox'}
                      </strong>
                      {j.visibility === 'household' && <span className="pill pill-neutral">Shared</span>}
                    </span>
                    <span className={`pill ${sm.badge}`}>{sm.label}</span>
                  </div>
                  <div className="small truncate" style={{ color: 'var(--plop-ink)' }}>
                    {j.result_summary || j.note || (j.files[0]?.name ?? 'Note-only task')}
                  </div>
                  <div className="between tiny muted">
                    <span>
                      {j.files.length} file{j.files.length === 1 ? '' : 's'}
                      {j.output_drops.length > 0 ? ` · ${j.output_drops.length} output` : ''}
                    </span>
                    <span>{formatRelativeTime(j.created_utc)}</span>
                  </div>
                </button>
              )
            })}
          </div>

          {activeJob && (
            <div className="inspector">
              <div className="between" style={{ flexWrap: 'wrap' }}>
                <div className="stack-sm" style={{ gap: 4 }}>
                  <div className="row-wrap">
                    <h2 style={{ fontSize: 21 }}>
                      {activeJob.tag_slug_snapshot ? `#${activeJob.tag_slug_snapshot}` : '#inbox'}
                    </h2>
                    <span className={`pill ${STATUS_META[activeJob.status].badge}`}>
                      {STATUS_META[activeJob.status].label}
                    </span>
                    {activeJob.skill_hint_snapshot && (
                      <span className="pill-mono">{activeJob.skill_hint_snapshot}</span>
                    )}
                  </div>
                  <span className="tiny muted mono">
                    {activeJob.id} · attempt {activeJob.attempts}/{activeJob.max_attempts} · created{' '}
                    {formatRelativeTime(activeJob.created_utc)}
                    {activeJob.claimed_by_label ? ` · ${activeJob.claimed_by_label}` : ''}
                  </span>
                </div>
                <div className="row-wrap">
                  {activeJob.status === 'needs_review' && (
                    <button
                      type="button"
                      className="btn btn-sm btn-primary"
                      disabled={actionBusy}
                      onClick={() => runAction(() => reviewDoneJob(household, activeJob.id), 'Marked done.')}
                    >
                      <CheckCircle2 size={14} /> Mark Done
                    </button>
                  )}
                  {(activeJob.status === 'failed' || activeJob.status === 'cancelled') && (
                    <button
                      type="button"
                      className="btn btn-sm"
                      disabled={actionBusy}
                      onClick={() => runAction(() => retryJob(household, activeJob.id), 'Requeued for agent.')}
                    >
                      <RotateCcw size={14} /> Retry
                    </button>
                  )}
                  {(activeJob.status === 'waiting' || activeJob.status === 'running') && (
                    <button
                      type="button"
                      className="btn btn-sm"
                      disabled={actionBusy}
                      onClick={() => runAction(() => cancelJob(household, activeJob.id), 'Cancelled job.')}
                    >
                      <XCircle size={14} /> Cancel
                    </button>
                  )}
                  <button
                    type="button"
                    className="btn btn-sm btn-danger"
                    disabled={actionBusy}
                    onClick={() => handleDeleteJob(activeJob)}
                  >
                    <Trash2 size={14} /> Delete
                  </button>
                </div>
              </div>

              {/* D4 Option A Review Link */}
              {activeJob.target_app && activeJob.target_path && (
                <div className="callout callout-ok between" style={{ flexWrap: 'wrap', alignItems: 'center' }}>
                  <div>
                    <strong>Ready in {activeJob.target_app}</strong>
                    <div className="tiny mono">
                      {activeJob.target_app} → {activeJob.target_path}
                      {activeJob.target_ref ? ` (${activeJob.target_ref})` : ''}
                    </div>
                  </div>
                  {reviewUrl ? (
                    <a
                      href={reviewUrl}
                      target="_blank"
                      rel="noopener noreferrer"
                      className="btn btn-sm btn-secondary"
                    >
                      Review in {activeJob.target_app} <ExternalLink size={13} />
                    </a>
                  ) : (
                    <button type="button" className="btn btn-sm" onClick={onOpenSafety}>
                      Set {activeJob.target_app} URL
                    </button>
                  )}
                </div>
              )}

              {activeJob.result_summary && (
                <div className="well stack-sm" style={{ gap: 4 }}>
                  <span className="section-heading">Agent Summary</span>
                  <div style={{ whiteSpace: 'pre-wrap' }}>{activeJob.result_summary}</div>
                </div>
              )}

              {activeJob.error_message && (
                <div className="callout callout-err">
                  <div>
                    <strong>Error:</strong> {activeJob.error_message}
                  </div>
                </div>
              )}

              {(activeJob.note || activeJob.status === 'waiting') && (
                <div className="stack-sm" style={{ gap: 6 }}>
                  <div className="between">
                    <span className="section-heading">Your Note</span>
                    {activeJob.status === 'waiting' && !editingNote && (
                      <button
                        id="job-edit-note-btn"
                        type="button"
                        className="btn btn-sm btn-ghost"
                        onClick={() => {
                          setDraftNote(activeJob.note)
                          setEditingNote(true)
                        }}
                      >
                        <Pencil size={13} /> {activeJob.note ? 'Edit' : 'Add note'}
                      </button>
                    )}
                  </div>
                  {editingNote ? (
                    <div className="stack-sm">
                      <textarea
                        id="job-edit-note-input"
                        className="textarea"
                        rows={3}
                        value={draftNote}
                        onChange={(e) => setDraftNote(e.target.value)}
                      />
                      <div className="row" style={{ justifyContent: 'flex-end' }}>
                        <button
                          type="button"
                          className="btn btn-sm"
                          onClick={() => {
                            setEditingNote(false)
                            setDraftNote(activeJob.note)
                          }}
                        >
                          Cancel
                        </button>
                        <button
                          id="job-save-note-btn"
                          type="button"
                          className="btn btn-sm btn-primary"
                          disabled={actionBusy}
                          onClick={handleSaveNote}
                        >
                          <Save size={13} /> Save
                        </button>
                      </div>
                    </div>
                  ) : activeJob.note ? (
                    <div className="small" style={{ whiteSpace: 'pre-wrap' }}>
                      {activeJob.note}
                    </div>
                  ) : (
                    <span className="small muted">No note attached yet.</span>
                  )}
                </div>
              )}

              {/* Uploaded Attachments */}
              <div className="stack-sm">
                <span className="section-heading">Uploaded Files ({activeJob.files.length})</span>
                {activeJob.files.length === 0 ? (
                  <span className="small muted">Note-only job (no files attached).</span>
                ) : (
                  activeJob.files.map((f) => {
                    const vUrl = jobFileUrl(household, activeJob.id, f.id, false)
                    const dUrl = jobFileUrl(household, activeJob.id, f.id, true)
                    return (
                      <div key={f.id} className="card between" style={{ padding: '10px 12px' }}>
                        <div className="row grow">
                          <FileText size={16} color="var(--plop-secondary)" />
                          <div className="grow">
                            <div className="mono small truncate">{f.name}</div>
                            <div className="tiny muted">
                              {f.display_mime} · {formatBytes(f.bytes)}
                            </div>
                          </div>
                        </div>
                        <div className="row">
                          <button
                            type="button"
                            className="btn btn-sm"
                            onClick={() => setPreviewTarget({ file: f, viewUrl: vUrl, downloadUrl: dUrl })}
                          >
                            <Eye size={13} /> View
                          </button>
                          <a className="btn btn-sm" href={dUrl} download={f.name}>
                            <Download size={13} /> Download
                          </a>
                        </div>
                      </div>
                    )
                  })
                )}
              </div>

              {/* Agent Output Files */}
              {activeJob.output_drops.length > 0 && (
                <div className="stack-sm">
                  <span className="section-heading">
                    Agent Output Files ({activeJob.output_drops.length})
                  </span>
                  {activeJob.output_drops.map((od) => (
                    <div key={od.id} className="well stack-sm">
                      <div className="between">
                        <strong>{od.title}</strong>
                        <span className="pill pill-success">
                          {od.source_agent_label || 'agent'} · {od.state}
                        </span>
                      </div>
                      {od.summary && <div className="small muted">{od.summary}</div>}
                      {od.files.map((f) => {
                        const vUrl = dropFileUrl(household, od.id, f.id, false)
                        const dUrl = dropFileUrl(household, od.id, f.id, true)
                        return (
                          <div key={f.id} className="card between" style={{ padding: '8px 12px' }}>
                            <span className="mono small truncate">{f.name}</span>
                            <div className="row">
                              <button
                                type="button"
                                className="btn btn-sm"
                                onClick={() => setPreviewTarget({ file: f, viewUrl: vUrl, downloadUrl: dUrl })}
                              >
                                <Eye size={13} /> View
                              </button>
                              <a className="btn btn-sm btn-secondary" href={dUrl} download={f.name}>
                                <Download size={13} /> Download
                              </a>
                            </div>
                          </div>
                        )
                      })}
                    </div>
                  ))}
                </div>
              )}

              <hr className="divider" />
              <div>
                <button
                  type="button"
                  className="btn btn-sm btn-ghost"
                  onClick={() => setShowSnap((s) => !s)}
                >
                  {showSnap ? <ChevronUp size={14} /> : <ChevronDown size={14} />}
                  Frozen Instructions Snapshot
                </button>
                {showSnap && (
                  <pre className="code-block" style={{ whiteSpace: 'pre-wrap' }}>
                    {activeJob.instructions_snapshot || '(No instructions snapshotted for this job.)'}
                  </pre>
                )}
              </div>
            </div>
          )}
        </div>
      )}

      {showTagModal && (
        <TagModal
          household={household}
          transcribeEnabled={transcribeEnabled}
          existingTags={tags}
          onSeededStarterTags={async (created) => {
            setShowTagModal(false)
            if (created[0]) pickTag(created[0])
            await onRefresh()
            onToast(
              created.length > 0
                ? `Added ${created.map((t) => `#${t.slug}`).join(', ')}.`
                : 'Starter tags already exist.',
            )
          }}
          onClose={() => setShowTagModal(false)}
          onCreated={(t) => {
            onTagCreated(t)
            pickTag(t)
            setShowTagModal(false)
            onToast(`Created #${t.slug}.`)
          }}
          onError={onError}
        />
      )}

      {previewTarget && (
        <div className="modal-backdrop" role="dialog" aria-modal="true" aria-label="File preview">
          <div className="modal-card modal-card-wide">
            <div className="between">
              <div>
                <h3 className="mono">{previewTarget.file.name}</h3>
                <div className="tiny muted">
                  {previewTarget.file.display_mime} · {formatBytes(previewTarget.file.bytes)}
                </div>
              </div>
              <div className="row">
                <a
                  className="btn btn-sm btn-secondary"
                  href={previewTarget.downloadUrl}
                  download={previewTarget.file.name}
                >
                  <Download size={13} /> Download
                </a>
                <button
                  type="button"
                  className="btn btn-icon btn-ghost"
                  onClick={() => setPreviewTarget(null)}
                  aria-label="Close preview"
                >
                  <X size={18} />
                </button>
              </div>
            </div>
            <FilePreview
              file={previewTarget.file}
              viewUrl={previewTarget.viewUrl}
              downloadUrl={previewTarget.downloadUrl}
              hideDownload
            />
          </div>
        </div>
      )}
    </div>
  )
}
