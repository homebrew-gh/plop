import { useCallback, useEffect, useRef, useState } from 'react'
import {
  Inbox,
  LogOut,
  Menu,
  Send,
  Settings,
  ShieldCheck,
  Tag as TagIcon,
  X,
} from 'lucide-react'
import {
  ApiError,
  getChanges,
  getPreferences,
  getProfile,
  getTranscribeStatus,
  listDrops,
  listHouseholds,
  listJobs,
  listPolicies,
  listTags,
  listTokens,
  listWebhooks,
  logout,
} from './lib/api'
import { parseHashToken } from './lib/format'
import { decideInitialOnboarding, patchPreferences } from './lib/onboarding'
import type {
  AgentPolicy,
  AgentWebhook,
  AppPreferences,
  Drop,
  Household,
  Job,
  MintedToken,
  OnboardingState,
  Tag,
  UserProfile,
} from './lib/types'
import { ToastStack, type ToastItem } from './components/Toast'
import { AcceptInviteView } from './views/AcceptInviteView'
import { AccountView } from './views/AccountView'
import { DropsView } from './views/DropsView'
import { LoginView } from './views/LoginView'
import { QueueView } from './views/QueueView'
import { ResetPasswordView } from './views/ResetPasswordView'
import { SafetyView } from './views/SafetyView'
import { TagsView } from './views/TagsView'

type Tab = 'queue' | 'drops' | 'tags' | 'safety' | 'account'

export function App() {
  const [authChecked, setAuthChecked] = useState(false)
  const [user, setUser] = useState<UserProfile | null>(null)
  const [households, setHouseholds] = useState<Household[]>([])
  const [household, setHousehold] = useState<string>('')
  const [tab, setTab] = useState<Tab>('queue')
  const [drawerOpen, setDrawerOpen] = useState(false)
  const [resetToken, setResetToken] = useState<string | null>(() =>
    parseHashToken(window.location.pathname, window.location.hash, '/reset-password'),
  )
  const [inviteToken, setInviteToken] = useState<string | null>(() =>
    parseHashToken(window.location.pathname, window.location.hash, '/invite'),
  )

  const [tags, setTags] = useState<Tag[]>([])
  const [jobs, setJobs] = useState<Job[]>([])
  const [drops, setDrops] = useState<Drop[]>([])
  const [tokens, setTokens] = useState<MintedToken[]>([])
  const [policies, setPolicies] = useState<AgentPolicy[]>([])
  const [webhooks, setWebhooks] = useState<AgentWebhook[]>([])
  const [prefs, setPrefs] = useState<AppPreferences>({})
  const [prefsVersion, setPrefsVersion] = useState(0)
  const [transcribeEnabled, setTranscribeEnabled] = useState(false)
  const [toasts, setToasts] = useState<ToastItem[]>([])
  const toastIdRef = useRef(1)
  const cursorRef = useRef<string | null>(null)
  const pollInFlightRef = useRef(false)
  const onboardingCheckedRef = useRef<Set<string>>(new Set())

  const pushToast = useCallback((message: string, onUndo?: () => void) => {
    const id = toastIdRef.current++
    setToasts((prev) => [...prev.slice(-2), { id, message, onUndo }])
    window.setTimeout(() => {
      setToasts((prev) => prev.filter((t) => t.id !== id))
    }, onUndo ? 7000 : 4000)
  }, [])

  const pushError = useCallback(
    (msg: string) => pushToast(msg),
    [pushToast],
  )

  const loadHouseholdData = useCallback(async (slug: string) => {
    if (!slug) return
    const [tList, jList, dList, tokList, pList, wList, prefRes, trEnabled] = await Promise.all([
      listTags(slug),
      listJobs(slug),
      listDrops(slug),
      listTokens(),
      listPolicies(slug),
      listWebhooks(slug),
      getPreferences(slug),
      getTranscribeStatus(),
    ])
    setTags(tList)
    setJobs(jList)
    setDrops(dList)
    setTokens(tokList)
    setPolicies(pList)
    setWebhooks(wList)
    let loadedPrefs = prefRes.preferences ?? {}
    let loadedVersion = prefRes.version ?? 0
    if (!onboardingCheckedRef.current.has(slug)) {
      onboardingCheckedRef.current.add(slug)
      const initial = decideInitialOnboarding(
        loadedPrefs,
        tList.length > 0 || jList.length > 0 || dList.length > 0,
      )
      if (initial) {
        try {
          const saved = await patchPreferences(slug, (cur) => {
            if (cur.onboarding && (cur.onboarding.started !== undefined || cur.onboarding.dismissed !== undefined)) {
              return cur
            }
            return { ...cur, onboarding: initial }
          })
          loadedPrefs = saved.preferences
          loadedVersion = saved.version
        } catch {
          // Leave retry possible on next full load if saving initial state failed.
          onboardingCheckedRef.current.delete(slug)
        }
      }
    }
    setPrefs(loadedPrefs)
    setPrefsVersion(loadedVersion)
    setTranscribeEnabled(trEnabled)
    if (!cursorRef.current) {
      try {
        const snap = await getChanges(slug, { start: 'now' })
        cursorRef.current = snap.next_cursor
      } catch {
        // retry silently on next poll tick
      }
    }
  }, [])

  const bootstrapSession = useCallback(async (preferredSlug?: string) => {
    try {
      const profile = await getProfile()
      const hs = await listHouseholds()
      setUser(profile)
      setHouseholds(hs)
      const slug =
        (preferredSlug && hs.some((h) => h.slug === preferredSlug) ? preferredSlug : null) ??
        hs[0]?.slug ??
        ''
      cursorRef.current = null
      setHousehold(slug)
      if (slug) await loadHouseholdData(slug)
    } catch {
      setUser(null)
    } finally {
      setAuthChecked(true)
    }
  }, [loadHouseholdData])

  useEffect(() => {
    bootstrapSession()
  }, [bootstrapSession])

  const hasActiveJobs = jobs.some((j) => j.status === 'waiting' || j.status === 'running')

  useEffect(() => {
    if (!user || !household || resetToken || inviteToken) return

    const pollOnce = async () => {
      if (document.visibilityState === 'hidden' || pollInFlightRef.current) return
      pollInFlightRef.current = true
      try {
        if (!cursorRef.current) {
          const snap = await getChanges(household, { start: 'now' })
          cursorRef.current = snap.next_cursor
          return
        }
        const res = await getChanges(household, { cursor: cursorRef.current, limit: 100 })
        cursorRef.current = res.next_cursor
        if (res.changed.length > 0 || res.removed.length > 0 || res.more) {
          await loadHouseholdData(household)
        }
      } catch (err) {
        if (err instanceof ApiError && err.status === 401) {
          cursorRef.current = null
          setUser(null)
        } else if (err instanceof ApiError && err.status === 410) {
          cursorRef.current = null
          try {
            await loadHouseholdData(household)
          } catch {
            // ignore transient reload failure
          }
        }
      } finally {
        pollInFlightRef.current = false
      }
    }

    const intervalMs = hasActiveJobs ? 5000 : 20000
    const timer = window.setInterval(pollOnce, intervalMs)
    const onFocus = () => {
      void pollOnce()
    }
    const onVisibility = () => {
      if (document.visibilityState === 'visible') void pollOnce()
    }
    window.addEventListener('focus', onFocus)
    document.addEventListener('visibilitychange', onVisibility)
    return () => {
      window.clearInterval(timer)
      window.removeEventListener('focus', onFocus)
      document.removeEventListener('visibilitychange', onVisibility)
    }
  }, [user, household, hasActiveJobs, resetToken, inviteToken, loadHouseholdData])

  const refresh = useCallback(async () => {
    if (!household) return
    try {
      await loadHouseholdData(household)
    } catch (err) {
      pushError(err instanceof Error ? err.message : 'Refresh failed')
    }
  }, [household, loadHouseholdData, pushError])

  const refreshProfile = useCallback(async () => {
    const profile = await getProfile()
    setUser(profile)
  }, [])

  const handleUpdateOnboarding = useCallback(
    async (updater: (current: OnboardingState) => OnboardingState) => {
      if (!household) return
      try {
        const saved = await patchPreferences(household, (cur) => ({
          ...cur,
          onboarding: updater(cur.onboarding ?? {}),
        }))
        setPrefs(saved.preferences)
        setPrefsVersion(saved.version)
      } catch (err) {
        pushError(err instanceof Error ? err.message : 'Could not save getting started progress')
      }
    },
    [household, pushError],
  )

  const handleShowGettingStarted = useCallback(async () => {
    await handleUpdateOnboarding((cur) => ({
      ...cur,
      started: true,
      dismissed: false,
      force_show: true,
    }))
    setTab('queue')
  }, [handleUpdateOnboarding])

  const handleSignOut = async () => {
    try {
      await logout()
    } catch {
      // clear local state even if session expired
    }
    cursorRef.current = null
    onboardingCheckedRef.current.clear()
    setUser(null)
    setTab('queue')
    setTags([])
    setJobs([])
    setDrops([])
    setPolicies([])
    setWebhooks([])
  }

  if (resetToken) {
    return (
      <ResetPasswordView
        token={resetToken}
        onDone={() => {
          window.history.replaceState(null, '', '/')
          setResetToken(null)
          cursorRef.current = null
          setUser(null)
        }}
      />
    )
  }

  if (!authChecked) {
    return (
      <main className="login-page">
        <div className="muted small">Checking pond status…</div>
      </main>
    )
  }

  if (inviteToken) {
    return (
      <AcceptInviteView
        token={inviteToken}
        user={user}
        onAccepted={(slug) => {
          setInviteToken(null)
          void bootstrapSession(slug)
        }}
        onCancel={() => {
          window.history.replaceState(null, '', '/')
          setInviteToken(null)
        }}
      />
    )
  }

  if (!user) {
    return <LoginView onSignedIn={() => void bootstrapSession()} />
  }

  const reviewCount = jobs.filter((j) => j.status === 'needs_review').length
  const newDropsCount = drops.filter((d) => d.state === 'new').length
  const activeWorkers = policies.filter((p) => p.mode === 'worker').length
  const hasRecentWorker = policies.some(
    (p) => p.mode === 'worker' && p.last_seen_utc && Date.now() - Date.parse(p.last_seen_utc) < 10 * 60 * 1000,
  )

  const navItems: { key: Tab; label: string; icon: typeof Send; badge?: number; warn?: boolean }[] = [
    { key: 'queue', label: 'Queue', icon: Send, badge: reviewCount, warn: true },
    { key: 'drops', label: 'From Agents', icon: Inbox, badge: newDropsCount, warn: false },
    { key: 'tags', label: 'Tags', icon: TagIcon },
    { key: 'safety', label: 'Agents & Safety', icon: ShieldCheck },
  ]

  const selectTab = (k: Tab) => {
    setTab(k)
    setDrawerOpen(false)
  }

  const currentHousehold = households.find((h) => h.slug === household)

  return (
    <div className="app-shell">
      <div className="mobile-bar">
        <div className="row">
          <button
            type="button"
            className="btn btn-icon btn-ghost"
            onClick={() => setDrawerOpen(true)}
            aria-label="Open menu"
          >
            <Menu size={20} />
          </button>
          <img src="/logo-lockup.svg" alt="Plop" style={{ height: 30, width: 'auto' }} />
        </div>
        <span className="pill pill-success" style={{ fontSize: 11 }}>
          {activeWorkers} perched
        </span>
      </div>

      <div
        className={`mobile-backdrop ${drawerOpen ? 'open' : ''}`}
        onClick={() => setDrawerOpen(false)}
      />

      <aside className={`sidebar ${drawerOpen ? 'open' : ''}`}>
        <div className="between">
          <div className="brand-header">
            <img src="/logo-lockup.svg" alt="Plop" className="brand-lockup" />
            <div className="brand-tagline">Toss work into the pond. Agents hop it right back.</div>
          </div>
          {drawerOpen && (
            <button
              type="button"
              className="btn btn-icon btn-ghost"
              onClick={() => setDrawerOpen(false)}
              aria-label="Close menu"
            >
              <X size={18} />
            </button>
          )}
        </div>

        {households.length > 1 && (
          <select
            className="select input-sm"
            value={household}
            onChange={(e) => {
              const s = e.target.value
              cursorRef.current = null
              setHousehold(s)
              void loadHouseholdData(s)
            }}
            aria-label="Household"
          >
            {households.map((h) => (
              <option key={h.slug} value={h.slug}>
                {h.title} ({h.slug})
              </option>
            ))}
          </select>
        )}

        <nav className="nav-list" aria-label="Main navigation">
          {navItems.map((item) => {
            const Icon = item.icon
            return (
              <button
                key={item.key}
                id={`nav-${item.key}`}
                type="button"
                className={`nav-item ${tab === item.key ? 'active' : ''}`}
                onClick={() => selectTab(item.key)}
              >
                <span className="nav-item-label">
                  <Icon size={17} />
                  <span>{item.label}</span>
                </span>
                {item.badge != null && item.badge > 0 && (
                  <span className={`nav-badge ${item.warn ? 'nav-badge-warn' : 'nav-badge-ok'}`}>
                    {item.badge}
                  </span>
                )}
              </button>
            )
          })}
        </nav>

        <div className="sidebar-footer">
          <div className="presence-card">
            <div className="row small" style={{ fontWeight: 600 }}>
              <span className={`dot ${hasRecentWorker ? 'dot-online' : activeWorkers > 0 ? 'dot-offline' : 'dot-muted'}`} />
              <span>
                {activeWorkers === 0
                  ? 'No agents perched'
                  : hasRecentWorker
                    ? `${activeWorkers} agent${activeWorkers === 1 ? '' : 's'} listening`
                    : `Pond quiet · ${activeWorkers} perched`}
              </span>
            </div>
            <div className="tiny muted">
              {currentHousehold?.title ?? household} · {user.username}
            </div>
          </div>

          <button
            id="nav-account"
            type="button"
            className={`btn btn-sm ${tab === 'account' ? 'btn-secondary' : ''}`}
            onClick={() => selectTab('account')}
          >
            <Settings size={14} /> Settings
          </button>

          <button type="button" className="btn btn-sm" onClick={handleSignOut}>
            <LogOut size={14} /> Sign out
          </button>
        </div>
      </aside>

      <main className="main-area">
        {tab === 'queue' && (
          <QueueView
            household={household}
            householdRole={currentHousehold?.role ?? 'contributor'}
            tags={tags}
            jobs={jobs}
            prefs={prefs}
            transcribeEnabled={transcribeEnabled}
            onRefresh={refresh}
            onTagCreated={(t) => setTags((prev) => [...prev, t])}
            onUpdateOnboarding={handleUpdateOnboarding}
            onOpenSafety={() => setTab('safety')}
            onOpenSettings={() => setTab('account')}
            onToast={pushToast}
            onError={pushError}
          />
        )}
        {tab === 'drops' && (
          <DropsView
            household={household}
            drops={drops}
            onRefresh={refresh}
            onOpenSafety={() => setTab('safety')}
            onToast={pushToast}
            onError={pushError}
          />
        )}
        {tab === 'tags' && (
          <TagsView
            household={household}
            tags={tags}
            transcribeEnabled={transcribeEnabled}
            onRefresh={refresh}
            onToast={pushToast}
            onError={pushError}
          />
        )}
        {tab === 'safety' && (
          <SafetyView
            household={household}
            tags={tags}
            tokens={tokens}
            policies={policies}
            webhooks={webhooks}
            prefs={prefs}
            prefsVersion={prefsVersion}
            transcribeEnabled={transcribeEnabled}
            onRefresh={refresh}
            onToast={pushToast}
            onError={pushError}
          />
        )}
        {tab === 'account' && (
          <AccountView
            user={user}
            household={household}
            householdRole={currentHousehold?.role ?? 'contributor'}
            onProfileUpdated={refreshProfile}
            onShowGettingStarted={() => void handleShowGettingStarted()}
            onToast={pushToast}
            onError={pushError}
          />
        )}
      </main>

      <ToastStack
        items={toasts}
        onDismiss={(id) => setToasts((prev) => prev.filter((t) => t.id !== id))}
      />
    </div>
  )
}
