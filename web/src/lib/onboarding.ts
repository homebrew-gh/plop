import { ApiError, getPreferences, putPreferences } from './api'
import type { AppPreferences, OnboardingState, PreferencesResponse } from './types'

export const GET_STARTED_PHONE_URL = 'https://scrappletown.com/get-started/#phone'

export const CANT_SIGN_IN_MESSAGE =
  'On your server, stop Plop, run Reset an Account, start it again and open the link it gives you.'

export const CHANGE_PASSWORD_WARNING =
  'This signs out your other devices and stops your agent keys and links to other apps. You will need to make those again.'

export const CONNECT_PHONE_STEPS =
  '1. Install the Plop app. 2. In StartOS, open Plop and choose Interfaces. 3. Find the https:// address marked Private under your StartTunnel gateway. If you don’t use StartTunnel, find the .local one. 4. Click QR next to it and scan the code in the app.'

export const BACKUP_STEPS = 'In StartOS, open System, then Backups, and choose Create.'

export interface PreferencesApi {
  get: (slug: string) => Promise<PreferencesResponse>
  put: (slug: string, preferences: AppPreferences, expectedVersion?: number) => Promise<unknown>
}

const defaultApi: PreferencesApi = {
  get: getPreferences,
  put: putPreferences,
}

/**
 * Read-merge-write helper for `/households/{slug}/preferences`.
 * Preserves all keys outside the caller's update and retries once on HTTP 409 version conflict.
 */
export async function patchPreferences(
  slug: string,
  updater: (current: AppPreferences) => AppPreferences,
  api: PreferencesApi = defaultApi,
): Promise<{ preferences: AppPreferences; version: number }> {
  for (let attempt = 0; attempt < 2; attempt++) {
    const currentRes = await api.get(slug)
    const current = currentRes.preferences ?? {}
    const next = updater(current)
    try {
      const saved = (await api.put(slug, next, currentRes.version)) as { version?: number } | undefined
      return {
        preferences: next,
        version: typeof saved?.version === 'number' ? saved.version : currentRes.version + 1,
      }
    } catch (err) {
      if (attempt === 0 && err instanceof ApiError && err.status === 409) {
        continue
      }
      throw err
    }
  }
  throw new Error('Could not save preferences due to a concurrent update.')
}

/**
 * Runs once per household when `prefs.onboarding` has never been initialized.
 * Returns null if already initialized (so adding records or updating never revives the card).
 */
export function decideInitialOnboarding(
  prefs: AppPreferences,
  hasExistingRecords: boolean,
): OnboardingState | null {
  const ob = prefs.onboarding
  if (ob && (ob.started !== undefined || ob.dismissed !== undefined)) {
    return null
  }
  if (hasExistingRecords) {
    return {
      started: false,
      dismissed: true,
    }
  }
  return {
    started: true,
    dismissed: false,
    phone_connected: false,
    backup_done: false,
  }
}

export function isGettingStartedVisible(
  onboarding: OnboardingState | undefined,
  hasTag: boolean,
): boolean {
  if (!onboarding || onboarding.dismissed) return false
  if (onboarding.force_show) return true
  if (!onboarding.started) return false
  if (hasTag && onboarding.phone_connected && onboarding.backup_done) return false
  return true
}
