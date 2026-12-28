import { useEffect, useState } from 'react'
import { Download, ExternalLink, FileText } from 'lucide-react'
import { fetchFileBlob, fetchFileText } from '../lib/api'
import { formatBytes, hasPdfHeader, parseCsv } from '../lib/format'
import type { FileMeta } from '../lib/types'
import { SafeMarkdown } from './SafeMarkdown'

interface FilePreviewProps {
  file: FileMeta
  viewUrl: string
  downloadUrl: string
  onCopyText?: (text: string) => void
  hideDownload?: boolean
}

export function FilePreview({
  file,
  viewUrl,
  downloadUrl,
  onCopyText,
  hideDownload = false,
}: FilePreviewProps) {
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

  const [pdfUrl, setPdfUrl] = useState<string | null>(null)
  const [pdfInvalid, setPdfInvalid] = useState(false)
  const [pdfLoading, setPdfLoading] = useState(false)
  const [pdfError, setPdfError] = useState<string | null>(null)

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

  useEffect(() => {
    if (!isPdf) {
      setPdfUrl(null)
      setPdfInvalid(false)
      setPdfError(null)
      setPdfLoading(false)
      return
    }
    let alive = true
    let created: string | null = null
    setPdfLoading(true)
    setPdfError(null)
    setPdfInvalid(false)
    setPdfUrl(null)

    fetchFileBlob(viewUrl)
      .then(async (raw) => {
        const head = new Uint8Array(await raw.slice(0, 5).arrayBuffer())
        if (!alive) return
        if (!hasPdfHeader(head)) {
          setPdfInvalid(true)
          return
        }
        const pdfBlob = new Blob([raw], { type: 'application/pdf' })
        created = URL.createObjectURL(pdfBlob)
        setPdfUrl(created)
      })
      .catch((err) => {
        if (!alive) return
        setPdfError(err instanceof Error ? err.message : 'Unable to load PDF')
      })
      .finally(() => {
        if (alive) setPdfLoading(false)
      })

    return () => {
      alive = false
      if (created) URL.revokeObjectURL(created)
    }
  }, [viewUrl, isPdf])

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
            <a className="btn btn-sm" href={pdfUrl ?? viewUrl} target="_blank" rel="noopener noreferrer">
              <ExternalLink size={13} /> Open PDF
            </a>
            {!hideDownload && (
              <a className="btn btn-sm btn-secondary" href={downloadUrl} download={file.name}>
                <Download size={13} /> Download
              </a>
            )}
          </div>
        </div>
        {pdfLoading && <div className="preview-box muted small">Loading PDF preview…</div>}
        {pdfError && <div className="callout callout-err">{pdfError}</div>}
        {pdfInvalid && (
          <div className="callout callout-warn between" style={{ flexWrap: 'wrap', alignItems: 'center' }}>
            <span>
              This file does not start with a valid PDF header (<code>%PDF-</code>). Download it to inspect safely.
            </span>
            <a className="btn btn-sm btn-secondary" href={downloadUrl} download={file.name}>
              <Download size={13} /> Download
            </a>
          </div>
        )}
        {pdfUrl && (
          <object data={pdfUrl} type="application/pdf" className="preview-pdf" aria-label={file.name}>
            <div className="empty-state">
              <FileText size={26} />
              <p className="small muted" style={{ margin: 0 }}>
                Inline PDF preview is unavailable in this browser.
              </p>
              <a className="btn btn-sm btn-secondary" href={downloadUrl} download={file.name}>
                <Download size={13} /> Download PDF
              </a>
            </div>
          </object>
        )}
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
