import { useState, type FormEvent } from 'react'
import { CheckCircle2, KeyRound } from 'lucide-react'
import { confirmPasswordReset } from '../lib/api'

interface ResetPasswordViewProps {
  token: string
  onDone: () => void
}

export function ResetPasswordView({ token, onDone }: ResetPasswordViewProps) {
  const [newPassword, setNewPassword] = useState('')
  const [confirmPassword, setConfirmPassword] = useState('')
  const [busy, setBusy] = useState(false)
  const [err, setErr] = useState<string | null>(null)
  const [done, setDone] = useState(false)

  const handleSubmit = async (e: FormEvent) => {
    e.preventDefault()
    setErr(null)
    if (newPassword.length < 8) {
      setErr('Password must be at least 8 characters.')
      return
    }
    if (newPassword !== confirmPassword) {
      setErr('Passwords do not match.')
      return
    }
    setBusy(true)
    try {
      await confirmPasswordReset(token, newPassword)
      window.history.replaceState(null, '', '/')
      setDone(true)
    } catch (e2) {
      setErr(e2 instanceof Error ? e2.message : 'Could not reset password')
    } finally {
      setBusy(false)
    }
  }

  return (
    <main className="login-page">
      <div className="login-card">
        <div className="stack-sm" style={{ alignItems: 'center', textAlign: 'center' }}>
          <img src="/logo-lockup.svg" alt="Plop" style={{ height: 54, width: 'auto' }} />
          <h1 style={{ fontSize: 22, margin: '4px 0 0' }}>Reset Password</h1>
          <p className="muted small" style={{ margin: 0 }}>
            Set a new password for your Plop account.
          </p>
        </div>

        {done ? (
          <div className="stack-md">
            <div className="callout callout-ok">
              <CheckCircle2 size={18} style={{ flexShrink: 0, marginTop: 2 }} />
              <div>
                <strong>Password updated.</strong> Previous sessions and agent tokens were signed out.
              </div>
            </div>
            <button type="button" className="btn btn-primary" onClick={onDone}>
              Back to Sign in
            </button>
          </div>
        ) : (
          <>
            {err && <div className="callout callout-err">{err}</div>}
            <form className="stack-md" onSubmit={handleSubmit}>
              <label className="field">
                <span className="field-label">New Password</span>
                <input
                  id="reset-new-password"
                  type="password"
                  className="input"
                  autoComplete="new-password"
                  minLength={8}
                  value={newPassword}
                  onChange={(e) => setNewPassword(e.target.value)}
                  required
                />
              </label>
              <label className="field">
                <span className="field-label">Confirm New Password</span>
                <input
                  id="reset-confirm-password"
                  type="password"
                  className="input"
                  autoComplete="new-password"
                  minLength={8}
                  value={confirmPassword}
                  onChange={(e) => setConfirmPassword(e.target.value)}
                  required
                />
              </label>
              <button id="reset-submit" type="submit" className="btn btn-primary" disabled={busy}>
                <KeyRound size={15} /> {busy ? 'Updating…' : 'Set New Password'}
              </button>
            </form>
            <button type="button" className="btn btn-ghost btn-sm" onClick={onDone}>
              Cancel
            </button>
          </>
        )}
      </div>
    </main>
  )
}
