import { describe, expect, it } from 'vitest'
import { ApiError } from './api'
import {
  decideInitialOnboarding,
  isGettingStartedVisible,
  patchPreferences,
  type PreferencesApi,
} from './onboarding'
import type { AppPreferences } from './types'

describe('decideInitialOnboarding', () => {
  it('starts onboarding once for an empty household with no saved onboarding state', () => {
    expect(decideInitialOnboarding({}, false)).toEqual({
      started: true,
      dismissed: false,
      phone_connected: false,
      backup_done: false,
    })
  })

  it('marks onboarding dismissed without starting for a household that already has records', () => {
    expect(decideInitialOnboarding({ app_urls: { fiatlife: 'https://fiatlife.local' } }, true)).toEqual({
      started: false,
      dismissed: true,
    })
  })

  it('does nothing when onboarding was already started or dismissed', () => {
    expect(decideInitialOnboarding({ onboarding: { started: true, dismissed: false } }, true)).toBeNull()
    expect(decideInitialOnboarding({ onboarding: { started: false, dismissed: true } }, false)).toBeNull()
  })
})

describe('isGettingStartedVisible', () => {
  it('stays hidden until started and after dismissal', () => {
    expect(isGettingStartedVisible(undefined, false)).toBe(false)
    expect(isGettingStartedVisible({ started: false, dismissed: false }, false)).toBe(false)
    expect(isGettingStartedVisible({ started: true, dismissed: true, force_show: true }, false)).toBe(false)
  })

  it('stays visible after first tag until phone and backup are both ticked', () => {
    expect(
      isGettingStartedVisible({ started: true, dismissed: false, phone_connected: false, backup_done: false }, true),
    ).toBe(true)
    expect(
      isGettingStartedVisible({ started: true, dismissed: false, phone_connected: true, backup_done: false }, true),
    ).toBe(true)
    expect(
      isGettingStartedVisible({ started: true, dismissed: false, phone_connected: true, backup_done: true }, true),
    ).toBe(false)
  })

  it('stays visible when reopened from Settings via force_show', () => {
    expect(
      isGettingStartedVisible(
        { started: true, dismissed: false, force_show: true, phone_connected: true, backup_done: true },
        true,
      ),
    ).toBe(true)
  })
})

describe('patchPreferences', () => {
  it('preserves unrelated keys and sends expected_version', async () => {
    let store: AppPreferences = { app_urls: { fiatlife: 'https://fiatlife.local' }, extra: 123 }
    let version = 4
    const seenExpected: (number | undefined)[] = []
    const api: PreferencesApi = {
      get: async () => ({ preferences: store, version, updated_utc: null }),
      put: async (_slug, next, expectedVersion) => {
        seenExpected.push(expectedVersion)
        store = next
        version += 1
        return { version }
      },
    }

    const res = await patchPreferences(
      'home',
      (cur) => ({ ...cur, onboarding: { started: true, dismissed: false } }),
      api,
    )
    expect(seenExpected).toEqual([4])
    expect(res.version).toBe(5)
    expect(store).toEqual({
      app_urls: { fiatlife: 'https://fiatlife.local' },
      extra: 123,
      onboarding: { started: true, dismissed: false },
    })
  })

  it('retries once on 409 conflict without losing concurrent updates', async () => {
    let store: AppPreferences = { app_urls: { fiatlife: 'https://fiatlife.local' } }
    let version = 1
    let puts = 0
    const api: PreferencesApi = {
      get: async () => ({ preferences: { ...store }, version, updated_utc: null }),
      put: async (_slug, next, expectedVersion) => {
        puts += 1
        if (puts === 1) {
          // Simulate concurrent writer bumping version and adding onboarding.
          version = 2
          store = { ...store, onboarding: { started: true, dismissed: false } }
          throw new ApiError(409, 'conflict')
        }
        expect(expectedVersion).toBe(2)
        store = next
        version = 3
        return { version }
      },
    }

    const res = await patchPreferences(
      'home',
      (cur) => ({ ...cur, app_urls: { ...(cur.app_urls ?? {}), cypherlog: 'https://cypherlog.local' } }),
      api,
    )
    expect(puts).toBe(2)
    expect(res.version).toBe(3)
    expect(store).toEqual({
      app_urls: {
        fiatlife: 'https://fiatlife.local',
        cypherlog: 'https://cypherlog.local',
      },
      onboarding: { started: true, dismissed: false },
    })
  })
})
