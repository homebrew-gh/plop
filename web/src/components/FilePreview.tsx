import { useEffect, useState } from 'react'
import { Download, ExternalLink, FileText } from 'lucide-react'
import { fetchFileText } from '../lib/api'
import { formatBytes, parseCsv } from '../lib/format'
import type { FileMeta } from '../lib/types'
import { SafeMarkdown } from './SafeMarkdown'

interface FilePreviewProps {
  file: FileMeta
  viewUrl: string
  downloadUrl: string
  onCopyText?: (text: string) => void
}

export function FilePreview({ file, viewUrl, downloadUrl, onCopyText }: FilePreviewProps) {
  const mime = file.display_mime.toLowerCase()
  const isMarkdown = mime === 'text/markdown' || file.name.toLowerCase().endsWith('.md')
  const isCsv = mime === 'text/csv' || file.name.toLowerCase().endsWith('.csv')
  const isJson = mime === 'application/json' || file.name.toLowerCase().endsWith('.json')
  const isText = isMarkdown || isCsv || isJson || mime.startsWith('text/plain')
  const isImage = mime.startsWith('image/')
  const isPdf = mime === 'application/pdf' || file.name.toLowerCase().endsWith('.pdf')

  const [text, setText] = useState<string | null>(null)
  const [error, setError] = useState<string | null>(null)
  const [loading, setLoading] = useState(false)

  useEffect(() => {
    if (!isText) {
      setText(null)
      setError(null)
      return
    }
    let alive = true
    setLoading(true)
    setError(null)
    fetchFileText(viewUrl)
      .then((t) => {
        if (!alive) return
        setText(t)
        onCopyText?.(t)
      })
      .catch((err) => {
        if (!alive) return
        setError(err instanceof Error ? err.message : 'Unable to preview file')
      })
      .finally(() => {
        if (alive) setLoading(false)
      })
    return () => {
      alive = false
    }
  }, [viewUrl, isText, onCopyText])

  if (isImage) {
    return (
      <div className="preview-box">
        <img src={viewUrl} alt={file.name} className="preview-img" referrerPolicy="no-referrer" />
      </div>
    )
  }

  if (isPdf) {
    return (
      <div className="stack-sm">
        <div className="row-wrap between">
          <span className="small muted mono">
            {file.name} · {formatBytes(file.bytes)}
          </span>
          <div className="row">
            <a className="btn btn-sm" href={viewUrl} target="_blank" rel="noopener noreferrer">
              <ExternalLink size={13} /> Open PDF
            </a>
            <a className="btn btn-sm btn-secondary" href={downloadUrl} download={file.name}>
              <Download size={13} /> Download
            </a>
          </div>
        </div>
        <iframe title={file.name} src={viewUrl} className="preview-pdf" sandbox="" />
      </div>
    )
  }

  if (isText) {
    if (loading) {
      return <div className="preview-box muted small">Loading preview…</div>
    }
    if (error) {
      return <div className="callout callout-err">{error}</div>
    }
    if (text === null) return null

    if (isMarkdown) {
      return (
        <div className="preview-box">
          <SafeMarkdown text={text} />
        </div>
      )
    }
    if (isCsv) {
      const rows = parseCsv(text)
      if (rows.length === 0) {
        return <div className="preview-box muted small">Empty CSV file.</div>
      }
      const [head, ...body] = rows
      return (
        <div className="preview-box csv-wrap">
          <table className="csv-table">
            <thead>
              <tr>
                {head.map((c, i) => (
                  <th key={i}>{c}</th>
                ))}
              </tr>
            </thead>
            <tbody>
              {body.slice(0, 200).map((r, ri) => (
                <tr key={ri}>
                  {head.map((_, ci) => (
                    <td key={ci}>{r[ci] ?? ''}</td>
                  ))}
                </tr>
              ))}
            </tbody>
          </table>
          {body.length > 200 && (
            <p className="tiny muted">Showing first 200 of {body.length} rows. Download for full file.</p>
          )}
        </div>
      )
    }
    let display = text
    if (isJson) {
      try {
        display = JSON.stringify(JSON.parse(text), null, 2)
      } catch {
        display = text
      }
    }
    return (
      <div className="preview-box">
        <pre className="code-block" style={{ margin: 0, border: 'none', padding: 0, background: 'transparent' }}>
          {display}
        </pre>
      </div>
    )
  }

  return (
    <div className="empty-state">
      <FileText size={28} />
      <div>
        <strong className="mono">{file.name}</strong>
        <p className="small muted" style={{ margin: '4px 0 0' }}>
          {file.display_mime} · {formatBytes(file.bytes)} — download to open safely.
        </p>
      </div>
      <a className="btn btn-secondary" href={downloadUrl} download={file.name}>
        <Download size={14} /> Download file
      </a>
    </div>
  )
}
