import type { ReactNode } from 'react'
import { parseSafeMarkdown, type BlockNode, type InlineNode } from '../lib/format'

function renderInline(nodes: InlineNode[], keyPrefix: string): ReactNode[] {
  return nodes.map((n, idx) => {
    const k = `${keyPrefix}-${idx}`
    switch (n.type) {
      case 'text':
        return <span key={k}>{n.value}</span>
      case 'code':
        return <code key={k}>{n.value}</code>
      case 'strong':
        return <strong key={k}>{renderInline(n.children, k)}</strong>
      case 'em':
        return <em key={k}>{renderInline(n.children, k)}</em>
      case 'link':
        return (
          <a key={k} href={n.href} target="_blank" rel="noopener noreferrer">
            {n.label}
          </a>
        )
    }
  })
}

function renderBlock(b: BlockNode, idx: number): ReactNode {
  const k = `b-${idx}`
  switch (b.type) {
    case 'heading':
      if (b.level === 1) return <h1 key={k}>{renderInline(b.children, k)}</h1>
      if (b.level === 2) return <h2 key={k}>{renderInline(b.children, k)}</h2>
      return <h3 key={k}>{renderInline(b.children, k)}</h3>
    case 'paragraph':
      return <p key={k}>{renderInline(b.children, k)}</p>
    case 'ul':
      return (
        <ul key={k}>
          {b.items.map((item, i) => (
            <li key={`${k}-${i}`}>{renderInline(item, `${k}-${i}`)}</li>
          ))}
        </ul>
      )
    case 'ol':
      return (
        <ol key={k}>
          {b.items.map((item, i) => (
            <li key={`${k}-${i}`}>{renderInline(item, `${k}-${i}`)}</li>
          ))}
        </ol>
      )
    case 'blockquote':
      return <blockquote key={k}>{renderInline(b.children, k)}</blockquote>
    case 'code':
      return (
        <pre key={k}>
          <code>{b.value}</code>
        </pre>
      )
    case 'hr':
      return <hr key={k} className="divider" />
  }
}

/** Pure React Markdown renderer with zero dangerouslySetInnerHTML. */
export function SafeMarkdown({ text }: { text: string }) {
  const blocks = parseSafeMarkdown(text)
  return <div className="md-body">{blocks.map((b, i) => renderBlock(b, i))}</div>
}
