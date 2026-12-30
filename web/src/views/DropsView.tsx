import { useMemo, useState } from 'react'
import { Bookmark, Check, Copy, Download, RefreshCw, Trash2, Undo2 } from 'lucide-react'
import { deleteDrop, dropFileUrl, keepDrop, restoreDrop, unkeepDrop } from '../lib/api'
import { formatBytes, formatRelativeTime } from '../lib/format'
import type { Drop } from '../lib/types'
import { FilePreview } from '../components/FilePreview'

interface DropsViewProps {
  household: string
  drops: Drop[]
  onRefresh: () => Promise<void>
  onOpenSafety: () => void
  onToast: (msg: string, undo?: () => void) => void
  onError: (msg: string) => void
}

export function DropsView({
  household,
  drops,
  onRefresh,
  onOpenSafety,
  onToast,
  onError,
}: DropsViewProps) {
  const [shelf, setShelf] = useState<'new' | 'kept'>('new')
  const [modeFilter, setModeFilter] = useState<'all' | 'worker' | 'drop_only'>('all')
  const [query, setQuery] = useState('')
  const [selectedId, setSelectedId] = useState<string | null>(null)
  const [fileIdx, setFileIdx] = useState(0)
  const [copyBuf, setCopyBuf] = useState<string | null>(null)
  const [busy, setBusy] = useState(false)

  const newCount = drops.filter((d) => d.state === 'new').length
  const keptCount = drops.filter((d) => d.state === 'kept').length

  const filtered = useMemo(() => {
    const q = query.trim().toLowerCase()
    return drops.filter((d) => {
      if (d.state !== shelf) return false
      if (modeFilter !== 'all' && d.source_agent_mode !== modeFilter) return false
      if (q && !`${d.title} ${d.summary} ${d.source_agent_label}`.toLowerCase().includes(q)) {
        return false
      }
      return true
    })
  }, [drops, shelf, modeFilter, query])

  const activeDrop = useMemo(() => {
    if (selectedId) {
      const hit = filtered.find((d) => d.id === selectedId)
      if (hit) return hit
    }
    return filtered[0] ?? null
  }, [filtered, selectedId])

  const activeFile = activeDrop ? activeDrop.files[fileIdx] ?? activeDrop.files[0] ?? null : null

  const toggleKeep = async (drop: Drop) => {
    setBusy(true)
    try {
      if (drop.state === 'new') {
        await keepDrop(household, drop.id)
        onToast('Picked up and kept — will never auto-expire.')
      } else {
        await unkeepDrop(household, drop.id)
        onToast('Moved back to Fresh on the Lilypad.')
      }
      await onRefresh()
    } catch (err) {
      onError(err instanceof Error ? err.message : 'Update failed')
    } finally {
      setBusy(false)
    }
  }

  const handleDelete = async (drop: Drop) => {
    setBusy(true)
    try {
      await deleteDrop(household, drop.id)
      await onRefresh()
      onToast('Drop deleted.', () => {
        restoreDrop(household, drop.id)
          .then(() => onRefresh())
          .catch((e) => onError(e instanceof Error ? e.message : 'Restore failed'))
      })
    } catch (err) {
      onError(err instanceof Error ? err.message : 'Delete failed')
    } finally {
      setBusy(false)
    }
  }

  const handleCopy = async () => {
    if (!copyBuf) return
    try {
      await navigator.clipboard.writeText(copyBuf)
      onToast('Copied text to clipboard.')
    } catch {
      onError('Clipboard copy blocked by browser.')
    }
  }

  return (
    <div className="stack-lg">
      <div className="page-header">
        <div>
          <h1 className="page-title">← Fresh on the Lilypad</h1>
          <p className="page-subtitle">
            Documents left by agents — preview safely, pick up to keep, or delete. No cloud drive access needed.
          </p>
        </div>
        <button type="button" className="btn btn-sm" onClick={() => onRefresh()}>
          <RefreshCw size={14} /> Refresh
        </button>
      </div>

      <div className="row-wrap between">
        <div className="row-wrap">
          <div className="segmented" role="tablist" aria-label="Drop shelf">
            <button
              type="button"
              role="tab"
              aria-selected={shelf === 'new'}
              className={`seg-btn ${shelf === 'new' ? 'active' : ''}`}
              onClick={() => {
                setShelf('new')
                setFileIdx(0)
              }}
            >
              New ({newCount})
            </button>
            <button
              type="button"
              role="tab"
              aria-selected={shelf === 'kept'}
              className={`seg-btn ${shelf === 'kept' ? 'active' : ''}`}
              onClick={() => {
                setShelf('kept')
                setFileIdx(0)
              }}
            >
              Kept ({keptCount})
            </button>
          </div>
          <select
            className="select input-sm"
            style={{ width: 'auto' }}
            value={modeFilter}
            onChange={(e) => setModeFilter(e.target.value as 'all' | 'worker' | 'drop_only')}
            aria-label="Filter by agent mode"
          >
            <option value="all">All sources</option>
            <option value="worker">Worker agents</option>
            <option value="drop_only">Drop-only agents</option>
          </select>
        </div>
        <input
          className="input input-sm"
          style={{ maxWidth: 260 }}
          placeholder="Search drops…"
          value={query}
          onChange={(e) => setQuery(e.target.value)}
        />
      </div>

      {filtered.length === 0 ? (
        <div className="empty-state">
          <img src="/logo.svg" alt="" style={{ width: 52, height: 52, opacity: 0.9 }} />
          {drops.length === 0 ? (
            <>
              <span className="small">
                No documents from agents yet. Finished files left by your agents land here.
              </span>
              <button type="button" className="btn btn-primary" onClick={onOpenSafety}>
                Connect an agent
              </button>
            </>
          ) : modeFilter !== 'all' || query.trim() !== '' ? (
            <>
              <span className="small">No documents match your filters.</span>
              <button
                type="button"
                className="btn"
                onClick={() => {
                  setModeFilter('all')
                  setQuery('')
                }}
              >
                Clear filters
              </button>
            </>
          ) : shelf === 'new' ? (
            <>
              <span className="small">No new documents right now.</span>
              <button
                type="button"
                className="btn"
                onClick={() => {
                  setShelf('kept')
                  setFileIdx(0)
                }}
              >
                Show Kept
              </button>
            </>
          ) : (
            <>
              <span className="small">No kept documents yet.</span>
              <button
                type="button"
                className="btn"
                onClick={() => {
                  setShelf('new')
                  setFileIdx(0)
                }}
              >
                Show New
              </button>
            </>
          )}
        </div>
      ) : (
        <div className="split">
          <div className="list-col">
            {filtered.map((d) => {
              const firstFile = d.files[0]
              return (
                <div
                  key={d.id}
                  className={`item-card ${activeDrop?.id === d.id ? 'selected' : ''}`}
                  role="button"
                  tabIndex={0}
                  onClick={() => {
                    setSelectedId(d.id)
                    setFileIdx(0)
                    setCopyBuf(null)
                  }}
                  onKeyDown={(e) => {
                    if (e.key === 'Enter' || e.key === ' ') {
                      e.preventDefault()
                      setSelectedId(d.id)
                      setFileIdx(0)
                      setCopyBuf(null)
                    }
                  }}
                >
                  <div className="between">
                    <strong className="truncate">{d.title}</strong>
                    {firstFile && (
                      <a
                        className="btn btn-icon btn-sm"
                        href={dropFileUrl(household, d.id, firstFile.id, true)}
                        download={firstFile.name}
                        title={`Download ${firstFile.name}`}
                        onClick={(e) => e.stopPropagation()}
                      >
                        <Download size={13} />
                      </a>
                    )}
                  </div>
                  {d.summary && <div className="small muted truncate">{d.summary}</div>}
                  <div className="between tiny">
                    <span
                      className={`pill ${d.source_agent_mode === 'drop_only' ? 'pill-accent' : 'pill-success'}`}
                    >
                      {d.source_agent_label || 'Agent'}
                      {d.source_agent_mode === 'drop_only' ? ' · drop-only' : ''}
                    </span>
                    <span className="muted">
                      {d.files.length} file{d.files.length === 1 ? '' : 's'} · {formatRelativeTime(d.created_utc)}
                    </span>
                  </div>
                </div>
              )
            })}
          </div>

          {activeDrop && (
            <div className="inspector">
              <div className="between" style={{ flexWrap: 'wrap' }}>
                <div className="stack-sm" style={{ gap: 4 }}>
                  <div className="row-wrap">
                    <h2 style={{ fontSize: 21 }}>{activeDrop.title}</h2>
                    <span
                      className={`pill ${
                        activeDrop.source_agent_mode === 'drop_only' ? 'pill-accent' : 'pill-success'
                      }`}
                    >
                      {activeDrop.source_agent_label || 'Agent'}
                      {activeDrop.source_agent_mode === 'drop_only' ? ' · drop-only' : ' · worker'}
                    </span>
                    {activeDrop.state === 'kept' && (
                      <span className="pill pill-primary">
                        <Check size={12} /> Picked up
                      </span>
                    )}
                  </div>
                  {activeDrop.summary && <p className="small muted" style={{ margin: 0 }}>{activeDrop.summary}</p>}
                </div>
                <div className="row-wrap">
                  <button
                    type="button"
                    className={`btn btn-sm ${activeDrop.state === 'new' ? 'btn-secondary' : ''}`}
                    disabled={busy}
                    onClick={() => toggleKeep(activeDrop)}
                  >
                    {activeDrop.state === 'new' ? (
                      <>
                        <Bookmark size={14} /> Pick Up
                      </>
                    ) : (
                      <>
                        <Undo2 size={14} /> Move to New
                      </>
                    )}
                  </button>
                  {copyBuf && (
                    <button type="button" className="btn btn-sm" onClick={handleCopy}>
                      <Copy size={14} /> Copy
                    </button>
                  )}
                  {activeFile && (
                    <a
                      className="btn btn-sm"
                      href={dropFileUrl(household, activeDrop.id, activeFile.id, true)}
                      download={activeFile.name}
                    >
                      <Download size={14} /> Download
                    </a>
                  )}
                  <button
                    type="button"
                    className="btn btn-sm btn-danger"
                    disabled={busy}
                    onClick={() => handleDelete(activeDrop)}
                  >
                    <Trash2 size={14} /> Delete
                  </button>
                </div>
              </div>

              {activeDrop.files.length > 1 && (
                <div className="filter-strip">
                  {activeDrop.files.map((f, i) => (
                    <button
                      key={f.id}
                      type="button"
                      className={`filter-pill mono ${activeFile?.id === f.id ? 'active' : ''}`}
                      onClick={() => {
                        setFileIdx(i)
                        setCopyBuf(null)
                      }}
                    >
                      {f.name} ({formatBytes(f.bytes)})
                    </button>
                  ))}
                </div>
              )}

              {activeFile ? (
                <FilePreview
                  file={activeFile}
                  viewUrl={dropFileUrl(household, activeDrop.id, activeFile.id, false)}
                  downloadUrl={dropFileUrl(household, activeDrop.id, activeFile.id, true)}
                  onCopyText={setCopyBuf}
                />
              ) : (
                <div className="well small muted">This drop has a title and summary with no attached files.</div>
              )}
            </div>
          )}
        </div>
      )}
    </div>
  )
}
