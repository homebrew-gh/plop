/**
 * The addresses a browser can open, each once and in the order given. The server won't start with
 * one that isn't a web address, and StartOS also lists link-local IPv6 ones (`[fe80::1%2]`), which
 * browsers don't accept.
 */
export const usableAddresses = (urls: string[]): string[] =>
  [...new Set(urls.map((u) => u.replace(/\/+$/, '')))].filter(
    (u) => URL.canParse(u) && /^https?:$/.test(new URL(u).protocol),
  )

/**
 * Merge user-supplied `outboundAllow` entries (comma-separated hosts/IPs/CIDRs) with the host of
 * an optional `transcribeUrl` so the D7 transcription proxy passes `PLOP_OUTBOUND_ALLOW` checks.
 */
export const mergeOutboundAllow = (outboundAllowCsv: string, transcribeUrl: string): string => {
  const entries = outboundAllowCsv
    .split(',')
    .map((entry) => entry.trim())
    .filter(Boolean)

  const trimmedTranscribe = transcribeUrl.trim()
  if (trimmedTranscribe && URL.canParse(trimmedTranscribe)) {
    const parsed = new URL(trimmedTranscribe)
    if (parsed.protocol === 'http:' || parsed.protocol === 'https:') {
      const host = parsed.hostname.replace(/^\[|\]$/g, '')
      if (host) entries.push(host)
    }
  }

  return [...new Set(entries)].join(',')
}
