import { mergeOutboundAllow } from './addresses'
import { storeJson } from './fileModels/store.json'
import { i18n } from './i18n'
import { sdk } from './sdk'
import { mounts, timezone, uiAddresses, uiPort } from './utils'

export const main = sdk.setupMain(async ({ effects }) => {
  console.info(i18n('Starting Plop'))

  // Reading store values and uiAddresses with const() restarts the server when any change.
  const store = await storeJson.read().const(effects)
  const chosen = store?.publicUrl ?? ''
  const outboundAllowCsv = store?.outboundAllow ?? ''
  const transcribeUrl = (store?.transcribeUrl ?? '').trim()
  const unkeptDropExpireDays = store?.unkeptDropExpireDays ?? 0

  const addresses = (await uiAddresses(effects).const()) ?? []
  const publicUrl = chosen || addresses[0] || `http://localhost:${uiPort}`
  const also = addresses.filter((a) => a !== publicUrl)
  const outboundAllow = mergeOutboundAllow(outboundAllowCsv, transcribeUrl)

  console.info(
    `Link address: ${publicUrl}; also answering at: ${also.join(', ') || 'none'}; outbound allow: ${outboundAllow || 'none'}; transcribe: ${transcribeUrl ? 'enabled' : 'disabled'}`,
  )

  const subcontainer = await sdk.SubContainer.of(
    effects,
    { imageId: 'main' },
    mounts(),
    'plop-sub',
  )

  return sdk.Daemons.of(effects).addDaemon('primary', {
    subcontainer,
    exec: {
      command: ['/usr/local/bin/plop-run', 'serve'],
      env: {
        PLOP_PUBLIC_URL: publicUrl,
        PLOP_ALSO_URLS: also.join(','),
        PLOP_TIMEZONE: timezone,
        ...(outboundAllow ? { PLOP_OUTBOUND_ALLOW: outboundAllow } : {}),
        ...(transcribeUrl ? { PLOP_TRANSCRIBE_URL: transcribeUrl } : {}),
        ...(unkeptDropExpireDays > 0
          ? { PLOP_UNKEPT_DROP_EXPIRE_DAYS: String(unkeptDropExpireDays) }
          : {}),
      },
    },
    ready: {
      display: i18n('Web UI'),
      fn: async () => {
        try {
          const res = await fetch(`http://localhost:${uiPort}/api/v1/health`)
          return res.ok
            ? { result: 'success', message: i18n('The Plop web UI is ready') }
            : { result: 'failure', message: i18n('The Plop web UI is not ready') }
        } catch {
          return { result: 'starting', message: i18n('Starting Plop') }
        }
      },
    },
    requires: [],
  })
})
