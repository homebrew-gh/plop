import { FileHelper, z } from '@start9labs/start-sdk'
import { sdk } from '../sdk'

/**
 * Package settings kept on the `main` volume (beside the server's data folder, so StartOS
 * backups carry them).
 * - `publicUrl`: empty means "the best address StartOS publishes".
 * - `outboundAllow`: comma-separated private hostnames/IPs/CIDRs for wake webhooks & transcription.
 * - `transcribeUrl`: optional HTTP(S) endpoint for D7 voice dictation proxy (empty disables it).
 * - `unkeptDropExpireDays`: optional auto-expiration days for unkept drops (0 = disabled / manual).
 */
export const storeJson = FileHelper.json(
  { base: sdk.volumes.main, subpath: 'startos.json' },
  z.object({
    publicUrl: z.string().catch(''),
    outboundAllow: z.string().catch(''),
    transcribeUrl: z.string().catch(''),
    unkeptDropExpireDays: z.number().int().min(0).max(3650).catch(0),
  }),
)
