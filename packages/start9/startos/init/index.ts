import { sdk } from '../sdk'
import { setDependencies } from '../dependencies'
import { setInterfaces } from '../interfaces'
import { versionGraph } from '../versions'
import { actions } from '../actions'
import { createAdmin } from '../actions/accounts'
import { restoreInit } from '../backups'
import { FIRST_ACCOUNT_TASK_REASON, shouldPromptFirstAccount } from '../firstAccount'

const promptFirstAccount = sdk.setupOnInit(async (effects, kind) => {
  if (!shouldPromptFirstAccount(kind)) return
  await sdk.action.createOwnTask(effects, createAdmin, 'critical', {
    reason: FIRST_ACCOUNT_TASK_REASON,
    replayId: 'create-first-account',
  })
})

export const init = sdk.setupInit(
  restoreInit,
  versionGraph,
  setInterfaces,
  setDependencies,
  actions,
  promptFirstAccount,
)

export const uninit = sdk.setupUninit(versionGraph)
