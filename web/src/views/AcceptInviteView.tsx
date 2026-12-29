import { useState, type FormEvent } from 'react'
import { UserPlus } from 'lucide-react'
import { acceptInvitation } from '../lib/api'
import type { UserProfile } from '../lib/types'

interface AcceptInviteViewProps {
  token: string
  user: UserProfile | null
  onAccepted: (householdSlug?: string) => void
  onCancel: () => void
}

export function AcceptInviteView({
  token,
  user,
  onAccepted,
  onCancel,
}: AcceptInviteViewProps) {
  const [username, setUsername] = useState('')
  const [displayName, setDisplayName] = useState('')
  const [password, setPassword] = useState('')
  const [confirmPassword, setConfirmPassword] = useState('')
  const [remember, setRemember] = useState(true)
  const [busy, setBusy] = useState(false)
  const [err, setErr] = useState<string | null>(null)

  const handleJoinSignedIn = async () => {
    setErr(null)
    setBusy(true)
    try {
      const res = await acceptInvitation({ token })
      window.history.replaceState(null, '', '/')
      onAccepted(res.household)
    } catch (e2) {
      setErr(e2 instanceof Error ? e2.message : 'Could not accept invitation')
    } finally {
      setBusy(false)
    }
  }

  const handleSignup = async (e: FormEvent) => {
    e.preventDefault()
    setErr(null)
    if (!/^[a-z0-9_-]{1,64}$/.test(username.trim().toLowerCase())) {
      setErr('Username must be 1–64 lowercase letters, digits, "-" or "_".')
      return
    }
    if (!displayName.trim()) {
      setErr('Display name is required.')
      return
    }
    if (password.length < 8) {
      setErr('Password must be at least 8 characters.')
      return
    }
    if (password !== confirmPassword) {
      setErr('Passwords do not match.')
      return
    }
    setBusy(true)
    try {
      const res = await acceptInvitation({
        token,
        username: username.trim().toLowerCase(),
        display_name: displayName.trim(),
        password,
        remember_device: remember,
      })
      window.history.replaceState(null, '', '/')
      onAccepted(res.household)
    } catch (e2) {
      setErr(e2 instanceof Error ? e2.message : 'Could not accept invitation')
    } finally {
      setBusy(false)
    }
  }

  return (
    <main className="login-page">
      <div className="login-card">
        <div className="stack-sm" style={{ alignItems: 'center', textAlign: 'center' }}>
          <img src="/logo-lockup.svg" alt="Plop" style={{ height: 54, width: 'auto' }} />
          <h1 style={{ fontSize: 22, margin: '4px 0 0' }}>Join Household</h1>
          <p className="muted small" style={{ margin: 0 }}>
            {user
              ? `Signed in as ${user.username}. Accept this invite to join the household.`
              : 'Create your Plop account to accept this household invitation.'}
          </p>
        </div>

        {err && <div className="callout callout-err">{err}</div>}

        {user ? (
          <div className="stack-sm">
            <button
              type="button"
              className="btn btn-primary"
              disabled={busy}
              onClick={handleJoinSignedIn}
            >
              <UserPlus size={15} /> {busy ? 'Joining…' : 'Join Household'}
            </button>
            <button type="button" className="btn btn-ghost btn-sm" onClick={onCancel}>
              Cancel
            </button>
          </div>
        ) : (
          <form className="stack-md" onSubmit={handleSignup}>
            <label className="field">
              <span className="field-label">Username</span>
              <input
                className="input"
                autoComplete="username"
                placeholder="alex"
                value={username}
                onChange={(e) => setUsername(e.target.value)}
                required
              />
            </label>
            <label className="field">
              <span className="field-label">Display Name</span>
              <input
                className="input"
                placeholder="Alex"
                value={displayName}
                onChange={(e) => setDisplayName(e.target.value)}
                required
              />
            </label>
            <label className="field">
              <span className="field-label">Password</span>
              <input
                type="password"
                className="input"
                autoComplete="new-password"
                minLength={8}
                value={password}
                onChange={(e) => setPassword(e.target.value)}
                required
              />
            </label>
            <label className="field">
              <span className="field-label">Confirm Password</span>
              <input
                type="password"
                className="input"
                autoComplete="new-password"
                minLength={8}
                value={confirmPassword}
                onChange={(e) => setConfirmPassword(e.target.value)}
                required
              />
            </label>
            <label className="row small muted" style={{ cursor: 'pointer' }}>
              <input
                type="checkbox"
                checked={remember}
                onChange={(e) => setRemember(e.target.checked)}
              />
              Remember this browser
            </label>
            <button type="submit" className="btn btn-primary" disabled={busy}>
              <UserPlus size={15} /> {busy ? 'Creating account…' : 'Create Account & Join'}
            </button>
            <button type="button" className="btn btn-ghost btn-sm" onClick={onCancel}>
              Cancel
            </button>
          </form>
        )}
      </div>
    </main>
  )
}
