import { sdk } from './sdk'

/** Plop holds zero credentials or service dependencies on other StartOS apps. */
export const setDependencies = sdk.setupDependencies(async () => ({}))
