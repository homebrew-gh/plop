import { sdk } from '../sdk'
import { createAdmin, reclaimAccount } from './accounts'
import { chooseAddress } from './address'
import { configureNetwork } from './network'

export const actions = sdk.Actions.of()
  .addAction(createAdmin)
  .addAction(chooseAddress)
  .addAction(configureNetwork)
  .addAction(reclaimAccount)
