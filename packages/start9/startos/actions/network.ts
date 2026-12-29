import { storeJson } from '../fileModels/store.json'
import { sdk } from '../sdk'

const { InputSpec, Value } = sdk

/**
 * Configure outbound LAN allow-list (for wake webhooks), optional D7 transcription proxy URL,
 * and optional unkept drop auto-expiration (D2).
 */
export const configureNetwork = sdk.Action.withInput(
  'configure-network',

  async () => ({
    name: 'Configure Outbound & Voice',
    description:
      'Allow Plop to send wake webhooks to your LAN/Tailscale agent hosts, optionally connect a Whisper-compatible transcription endpoint for web voice dictation (D7), and optionally expire unkept agent drops.',
    warning: 'The server restarts when these settings change.',
    allowedStatuses: 'any',
    group: 'Configuration',
    visibility: 'enabled',
  }),

  InputSpec.of({
    outboundAllow: Value.text({
      name: 'Allowed Outbound Hosts / IPs',
      description:
        'Comma-separated private hosts, IPs, or CIDRs that wake webhooks are allowed to reach (for example "192.168.1.42,100.64.0.0/10,framework.local").',
      required: false,
      default: null,
      placeholder: '192.168.1.42,100.64.0.0/10',
    }),
    transcribeUrl: Value.text({
      name: 'Transcription Endpoint URL (optional)',
      description:
        'Optional OpenAI-compatible Whisper HTTP(S) URL for web voice dictation (D7). Its hostname is automatically added to Allowed Outbound Hosts. Leave empty to disable server-side dictation.',
      required: false,
      default: null,
      placeholder: 'http://192.168.1.42:8000/v1/audio/transcriptions',
      patterns: [
        {
          regex: '^https?://\\S+$',
          description: 'Must start with http:// or https://',
        },
      ],
    }),
    unkeptDropExpireDays: Value.number({
      name: 'Expire Unkept Drops After (days)',
      description:
        'Optional auto-cleanup for unkept agent drops (D2). Kept drops never auto-expire. Set to 0 to disable automatic expiration and clean up manually.',
      required: true,
      default: 0,
      min: 0,
      max: 3650,
      integer: true,
    }),
  }),

  async () => {
    const s = await storeJson.read().once()
    return {
      outboundAllow: s?.outboundAllow || null,
      transcribeUrl: s?.transcribeUrl || null,
      unkeptDropExpireDays: s?.unkeptDropExpireDays ?? 0,
    }
  },

  async ({ effects, input }) => {
    await storeJson.merge(effects, {
      outboundAllow: (input.outboundAllow ?? '').trim(),
      transcribeUrl: (input.transcribeUrl ?? '').trim(),
      unkeptDropExpireDays: input.unkeptDropExpireDays,
    })
    return null
  },
)
