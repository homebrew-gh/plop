import { useState, type FormEvent } from 'react'
import { KeyRound } from 'lucide-react'
import { ApiError, login, nostrChallenge, nostrVerify } from '../lib/api'
import { CANT_SIGN_IN_MESSAGE } from '../lib/onboarding'

declare global {
  interface Window {
    nostr?: {
      getPublicKey: () => Promise<string>
      signEvent: (ev: Record<string, unknown>) => Promise<Record<string, unknown>>
    }
  }
}

interface LoginViewProps {
  onSignedIn: () => void
}

export function LoginView({ onSignedIn }: LoginViewProps) {
  const [username, setUsername] = useState('')
  const [password, setPassword] = useState('')
  const [remember, setRemember] = useState(true)
  const [busy, setBusy] = useState(false)
  const [err, setErr] = useState<string | null>(null)
  const hasNostrExtension = typeof window !== 'undefined' && Boolean(window.nostr)

  const handlePassword = async (e: FormEvent) => {
    e.preventDefault()
    setErr(null)
    setBusy(true)
    try {
      await login(username.trim(), password, remember)
      onSignedIn()
    } catch (e2) {
      if (e2 instanceof ApiError && e2.status === 401) {
        setErr('Invalid username or password.')
      } else {
        setErr(e2 instanceof Error ? e2.message : 'Sign-in failed')
      }
    } finally {
      setBusy(false)
    }
  }

  const handleNostr = async () => {
    if (!window.nostr) return
    setErr(null)
    setBusy(true)
    try {
      const { challenge } = await nostrChallenge()
      const signed = await window.nostr.signEvent({
        kind: 27235,
        created_at: Math.floor(Date.now() / 1000),
        tags: [
          ['u', `${window.location.origin}/api/v1/auth/nostr/verify`],
          ['method', 'POST'],
          ['challenge', challenge],
        ],
        content: '',
      })
      await nostrVerify(signed, remember)
      onSignedIn()
    } catch (e2) {
      setErr(e2 instanceof Error ? e2.message : 'Nostr sign-in failed')
    } finally {
      setBusy(false)
    }
  }

  return (
    <main className="login-page">
      <div className="login-card">
        <div className="stack-sm" style={{ alignItems: 'center', textAlign: 'center' }}>
          <img src="/logo-lockup.svg" alt="Plop" style={{ height: 54, width: 'auto' }} />
          <h1 className="sr-only">Sign in to Plop</h1>
          <p className="muted small" style={{ margin: 0 }}>
            Toss work into the pond. Agents hop it right back.
          </p>
        </div>

        {err && <div className="callout callout-err">{err}</div>}

        <form className="stack-md" onSubmit={handlePassword}>
          <label className="field">
            <span className="field-label">Username</span>
            <input
              id="login-username"
              className="input"
              autoComplete="username"
              placeholder="sam"
              value={username}
              onChange={(e) => setUsername(e.target.value)}
              required
            />
          </label>
          <label className="field">
            <span className="field-label">Password</span>
            <input
              id="login-password"
              type="password"
              className="input"
              autoComplete="current-password"
              value={password}
              onChange={(e) => setPassword(e.target.value)}
              required
            />
          </label>
          <label className="row small muted" style={{ cursor: 'pointer' }}>
            <input type="checkbox" checked={remember} onChange={(e) => setRemember(e.target.checked)} />
            Remember this browser
          </label>
          <button id="login-submit" type="submit" className="btn btn-primary" disabled={busy}>
            {busy ? 'Signing in…' : 'Sign in'}
          </button>
        </form>

        {hasNostrExtension && (
          <details className="disclosure">
            <summary className="disclosure-summary">Use a Nostr key instead</summary>
            <div className="disclosure-body">
              <button type="button" className="btn" style={{ width: '100%' }} onClick={handleNostr} disabled={busy}>
                <KeyRound size={15} /> Sign in with Nostr Extension
              </button>
            </div>
          </details>
        )}

        <details className="disclosure">
          <summary className="disclosure-summary">Can’t sign in?</summary>
          <div className="disclosure-body small muted">
            {CANT_SIGN_IN_MESSAGE}
          </div>
        </details>

        <p className="tiny muted" style={{ margin: 0, textAlign: 'center' }}>
          Zero cloud drives · Zero downstream app keys · Self-hosted on Start9
        </p>
      </div>
    </main>
  )
}
