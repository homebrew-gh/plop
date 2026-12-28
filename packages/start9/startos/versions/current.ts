import { IMPOSSIBLE, VersionInfo } from '@start9labs/start-sdk'

/** Latest wrapper revision. Bump `version` in place unless a data migration is required. */
export const current = VersionInfo.of({
  version: '0.1.0:0',
  releaseNotes: {
    en_US:
      '0.1.0: Initial StartOS release of Plop — self-hosted two-way airlock and dispatch tray between you and your AI agents, with the Pond Courier web UI, Quick Tags, From Agents shelf, scoped agent tokens, wake webhooks, optional D7 transcription proxy, and zero downstream app keys.',
  },
  migrations: {
    up: async () => {},
    down: IMPOSSIBLE,
  },
})
