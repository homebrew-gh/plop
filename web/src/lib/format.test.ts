import { describe, expect, it } from 'vitest'
import {
  hasPdfHeader,
  inferUploadMime,
  makePastedFilename,
  parseCsv,
  parseHashToken,
  parseSafeMarkdown,
  resolveReviewUrl,
  slugify,
} from './format'

describe('resolveReviewUrl', () => {
  const urls = {
    fiatlife: 'https://fiatlife.local/',
    cypherlog: 'http://192.168.1.20:3001',
    bad: 'javascript:alert(1)',
  }

  it('resolves valid relative paths against saved http(s) base URLs', () => {
    expect(resolveReviewUrl(urls, 'fiatlife', '/paychecks/review')).toBe(
      'https://fiatlife.local/paychecks/review',
    )
    expect(resolveReviewUrl(urls, 'cypherlog', '/drafts')).toBe(
      'http://192.168.1.20:3001/drafts',
    )
  })

  it('rejects unsafe paths and non-http base URLs', () => {
    expect(resolveReviewUrl(urls, 'fiatlife', '//evil.example/x')).toBeNull()
    expect(resolveReviewUrl(urls, 'fiatlife', 'https://evil.example/x')).toBeNull()
    expect(resolveReviewUrl(urls, 'fiatlife', '/ok?next=javascript:alert(1)')).toBeNull()
    expect(resolveReviewUrl(urls, 'fiatlife', '/a\\b')).toBeNull()
    expect(resolveReviewUrl(urls, 'bad', '/review')).toBeNull()
    expect(resolveReviewUrl(urls, 'missing', '/review')).toBeNull()
  })
})

describe('parseCsv', () => {
  it('handles quoted commas, escaped quotes, and CRLF newlines', () => {
    const csv = 'item,note,amount\r\n"Roof, front","2"" flashing",1250.00\r\nLabor,Standard,500.00\n'
    expect(parseCsv(csv)).toEqual([
      ['item', 'note', 'amount'],
      ['Roof, front', '2" flashing', '1250.00'],
      ['Labor', 'Standard', '500.00'],
    ])
  })
})

describe('parseSafeMarkdown', () => {
  it('parses headings, lists, code fences, and strips unsafe link schemes', () => {
    const md = [
      '# Title',
      '',
      'See [safe](https://example.com) and [evil](javascript:alert(1)) plus **bold** `<script>`',
      '',
      '- one',
      '- two',
      '',
      '```csv',
      'a,b',
      '1,2',
      '```',
    ].join('\n')
    const blocks = parseSafeMarkdown(md)
    expect(blocks[0].type).toBe('heading')
    expect(blocks[1].type).toBe('paragraph')
    if (blocks[1].type === 'paragraph') {
      const links = blocks[1].children.filter((n) => n.type === 'link')
      expect(links).toHaveLength(1)
      expect(links[0]).toMatchObject({ type: 'link', href: 'https://example.com/' })
      expect(blocks[1].children.some((n) => n.type === 'text' && n.value === 'evil')).toBe(true)
    }
    expect(blocks[2]).toMatchObject({ type: 'ul' })
    expect(blocks[3]).toMatchObject({ type: 'code', lang: 'csv', value: 'a,b\n1,2' })
  })
})

describe('slugify', () => {
  it('normalizes names into Plop tag slugs', () => {
    expect(slugify('Roof Compare 2026!')).toBe('roof-compare-2026')
    expect(slugify('  #Paycheck  ')).toBe('paycheck')
  })
})

describe('inferUploadMime', () => {
  it('prefers non-empty browser MIME types and falls back by extension', () => {
    expect(inferUploadMime('notes.md', 'text/plain')).toBe('text/plain')
    expect(inferUploadMime('notes.md', '')).toBe('text/markdown')
    expect(inferUploadMime('report.CSV', ' ')).toBe('text/csv')
    expect(inferUploadMime('data.json', '')).toBe('application/json')
    expect(inferUploadMime('app.log', '')).toBe('text/plain')
    expect(inferUploadMime('stub.pdf', '')).toBe('application/pdf')
    expect(inferUploadMime('blob.bin', '')).toBe('application/octet-stream')
  })
})

describe('hasPdfHeader', () => {
  it('accepts %PDF- magic bytes and rejects fake HTML/text bytes', () => {
    const enc = new TextEncoder()
    expect(hasPdfHeader(enc.encode('%PDF-1.4\n'))).toBe(true)
    expect(hasPdfHeader(enc.encode('<html><script>alert(1)</script></html>'))).toBe(false)
    expect(hasPdfHeader(enc.encode('%PDF'))).toBe(false)
    expect(hasPdfHeader(new Uint8Array())).toBe(false)
  })
})

describe('parseHashToken', () => {
  it('extracts hash token only on matching path', () => {
    expect(parseHashToken('/reset-password', '#token=abc123', '/reset-password')).toBe('abc123')
    expect(parseHashToken('/reset-password/', '#token=xyz&x=1', '/reset-password')).toBe('xyz')
    expect(parseHashToken('/invite', '#token=abc123', '/reset-password')).toBeNull()
    expect(parseHashToken('/reset-password', '', '/reset-password')).toBeNull()
    expect(parseHashToken('/reset-password', '#token=   ', '/reset-password')).toBeNull()
  })
})

describe('makePastedFilename', () => {
  it('generates timestamped filenames with MIME-derived extension', () => {
    const dt = new Date(2026, 11, 28, 15, 5, 9)
    expect(makePastedFilename('image/png', dt)).toBe('pasted-20261228-150509.png')
    expect(makePastedFilename('image/jpeg; charset=utf-8', dt)).toBe('pasted-20261228-150509.jpg')
    expect(makePastedFilename('application/octet-stream', dt)).toBe('pasted-20261228-150509.bin')
  })
})
