import { T } from '@start9labs/start-sdk'
import { sdk } from './sdk'
import { dataDir, mounts } from './utils'

/** A consistent copy of the database, made with the server stopped and carried in the backup. */
const snapshot = `${dataDir}/backups/startos-backup.db`

async function run(effects: T.Effects, script: string) {
  await sdk.SubContainer.withTemp(effects, { imageId: 'main' }, mounts(), 'plop-backup', async (sub) => {
    await sub.execFail(['/bin/sh', '-c', script], { env: { PLOP_DATA: dataDir } }, 600_000)
  })
}

/**
 * The whole `main` volume is backed up (database, uploaded files, drops, secrets, package
 * settings). Before the copy, `plop backup` writes a clean SQLite snapshot. After a restore,
 * `plop restore` puts that snapshot back and advances the sync epoch so clients resync cleanly.
 */
export const { createBackup, restoreInit } = sdk.setupBackups(async () =>
  sdk.Backups.ofVolumes('main')
    .setPreBackup(async (effects) => {
      await run(
        effects,
        `set -e
if [ -f "${dataDir}/plop.db" ]; then
  p=$(/usr/local/bin/plop-run backup)
  mkdir -p "${dataDir}/backups"
  mv -f "$p" "${snapshot}"
fi`,
      )
    })
    .setPostRestore(async (effects) => {
      await run(
        effects,
        `set -e
if [ -f "${snapshot}" ]; then
  /usr/local/bin/plop-run restore --from "${snapshot}"
fi`,
      )
    }),
)
