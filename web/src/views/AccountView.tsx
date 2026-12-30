import { useCallback, useEffect, useState, type FormEvent } from 'react'
import { Copy, KeyRound, Laptop, MailPlus, Save, Trash2, User } from 'lucide-react'
import {
  createInvitation,
  listDevices,
  listInvitations,
  patchProfile,
  revokeDevice,
  revokeInvitation,
} from '../lib/api'
import { formatRelativeTime } from '../lib/format'
import { CHANGE_PASSWORD_WARNING } from '../lib/onboarding'
import type { Invitation, TrustedDevice, UserProfile } from '../lib/types'

interface AccountViewProps {
  user: UserProfile
  household: string
  householdRole: 'owner' | 'contributor' | 'reader'
  onProfileUpdated: () => Promise<void>
  onShowGettingStarted: () => void
  onToast: (msg: string) => void
  onError: (msg: string) => void
}

export function AccountView({
  user,
  household,
  householdRole,
  onProfileUpdated,
  onShowGettingStarted,
  onToast,
  onError,
}: AccountViewProps) {
  const [displayName, setDisplayName] = useState(user.display_name)
  const [savingProfile, setSavingProfile] = useState(false)

  const [currentPassword, setCurrentPassword] = useState('')
  const [newPassword, setNewPassword] = useState('')
  const [confirmPassword, setConfirmPassword] = useState('')
  const [savingPassword, setSavingPassword] = useState(false)

  const [devices, setDevices] = useState<TrustedDevice[]>([])
  const [loadingDevices, setLoadingDevices] = useState(false)

  const [invitations, setInvitations] = useState<Invitation[]>([])
  const [inviteEmail, setInviteEmail] = useState('')
  const [inviteRole, setInviteRole] = useState<'owner' | 'contributor' | 'reader'>('contributor')
  const [creatingInvite, setCreatingInvite] = useState(false)
  const [latestInviteLink, setLatestInviteLink] = useState<string | null>(null)

  const isOwner = householdRole === 'owner'

  useEffect(() => {
    setDisplayName(user.display_name)
  }, [user.display_name])

  const loadAccountLists = useCallback(async () => {
    setLoadingDevices(true)
    try {
      const devs = await listDevices()
      setDevices(devs)
    } catch (err) {
      onError(err instanceof Error ? err.message : 'Could not load devices')
    } finally {
      setLoadingDevices(false)
    }

    if (isOwner && household) {
      try {
        const invs = await listInvitations(household)
        setInvitations(invs)
      } catch (err) {
        onError(err instanceof Error ? err.message : 'Could not load invitations')
      }
    } else {
      setInvitations([])
    }
  }, [household, isOwner, onError])

  useEffect(() => {
    loadAccountLists()
  }, [loadAccountLists])

  const handleSaveProfile = async (e: FormEvent) => {
    e.preventDefault()
    if (!displayName.trim()) {
      onError('Display name cannot be empty.')
      return
    }
    setSavingProfile(true)
    try {
      await patchProfile({ display_name: displayName.trim() })
      await onProfileUpdated()
      onToast('Display name saved.')
    } catch (err) {
      onError(err instanceof Error ? err.message : 'Could not update profile')
    } finally {
      setSavingProfile(false)
    }
  }

  const handleChangePassword = async (e: FormEvent) => {
    e.preventDefault()
    if (newPassword.length < 8) {
      onError('New password must be at least 8 characters.')
      return
    }
    if (newPassword !== confirmPassword) {
      onError('New passwords do not match.')
      return
    }
    setSavingPassword(true)
    try {
      await patchProfile({
        current_password: currentPassword,
        password: newPassword,
      })
      setCurrentPassword('')
      setNewPassword('')
      setConfirmPassword('')
      onToast('Password updated. Other sessions were signed out.')
      await loadAccountLists()
    } catch (err) {
      onError(err instanceof Error ? err.message : 'Could not change password')
    } finally {
      setSavingPassword(false)
    }
  }

  const handleForgetDevice = async (id: string) => {
    try {
      await revokeDevice(id)
      setDevices((prev) => prev.filter((d) => d.id !== id))
      onToast('Trusted device forgotten.')
    } catch (err) {
      onError(err instanceof Error ? err.message : 'Could not forget device')
    }
  }

  const handleCreateInvite = async (e: FormEvent) => {
    e.preventDefault()
    const email = inviteEmail.trim()
    if (!email) {
      onError('Enter an email address for the invitation.')
      return
    }
    setCreatingInvite(true)
    try {
      const created = await createInvitation(household, { email, role: inviteRole })
      setInviteEmail('')
      setLatestInviteLink(created.link ?? null)
      await loadAccountLists()
      onToast('Invitation created.')
    } catch (err) {
      onError(err instanceof Error ? err.message : 'Could not create invitation')
    } finally {
      setCreatingInvite(false)
    }
  }

  const handleRevokeInvite = async (id: string) => {
    try {
      await revokeInvitation(household, id)
      setInvitations((prev) => prev.filter((inv) => inv.id !== id))
      onToast('Invitation revoked.')
    } catch (err) {
      onError(err instanceof Error ? err.message : 'Could not revoke invitation')
    }
  }

  return (
    <div className="stack-lg">
      <div className="page-header">
        <div>
          <h1 className="page-title">Settings</h1>
          <p className="page-subtitle">
            Manage your profile, password, trusted browsers, and household invitations.
          </p>
        </div>
      </div>

      {/* Getting started */}
      <section className="panel between" style={{ flexWrap: 'wrap', gap: 12 }}>
        <div>
          <h2 style={{ fontSize: 18 }}>Getting started</h2>
          <p className="small muted" style={{ margin: '2px 0 0' }}>
            Show the first-time setup checklist on the Queue screen again.
          </p>
        </div>
        <button
          id="settings-show-getting-started"
          type="button"
          className="btn btn-sm"
          onClick={onShowGettingStarted}
        >
          Show Getting Started
        </button>
      </section>

      {/* Profile */}
      <form className="panel stack-md" onSubmit={handleSaveProfile}>
        <div className="between">
          <h2 className="row" style={{ fontSize: 18 }}>
            <User size={17} /> Profile
          </h2>
          <span className="pill pill-neutral">{user.role}</span>
        </div>
        <div className="grid-2">
          <label className="field">
            <span className="field-label">Username</span>
            <input className="input mono" value={user.username} disabled />
          </label>
          <label className="field">
            <span className="field-label">Display Name</span>
            <input
              id="account-display-name"
              className="input"
              value={displayName}
              onChange={(e) => setDisplayName(e.target.value)}
              required
            />
          </label>
        </div>
        <div className="row" style={{ justifyContent: 'flex-end' }}>
          <button
            id="account-save-profile"
            type="submit"
            className="btn btn-sm btn-primary"
            disabled={savingProfile}
          >
            <Save size={14} /> {savingProfile ? 'Saving…' : 'Save'}
          </button>
        </div>
      </form>

      {/* Change Password */}
      <form className="panel stack-md" onSubmit={handleChangePassword}>
        <div>
          <h2 className="row" style={{ fontSize: 18 }}>
            <KeyRound size={17} /> Change Password
          </h2>
          <p className="small muted" style={{ margin: '2px 0 0' }}>
            {CHANGE_PASSWORD_WARNING}
          </p>
        </div>
        <label className="field">
          <span className="field-label">Current Password</span>
          <input
            id="account-current-password"
            type="password"
            className="input"
            autoComplete="current-password"
            value={currentPassword}
            onChange={(e) => setCurrentPassword(e.target.value)}
            required
          />
        </label>
        <div className="grid-2">
          <label className="field">
            <span className="field-label">New Password</span>
            <input
              id="account-new-password"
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
              id="account-confirm-password"
              type="password"
              className="input"
              autoComplete="new-password"
              minLength={8}
              value={confirmPassword}
              onChange={(e) => setConfirmPassword(e.target.value)}
              required
            />
          </label>
        </div>
        <div className="row" style={{ justifyContent: 'flex-end' }}>
          <button
            id="account-change-password"
            type="submit"
            className="btn btn-sm btn-primary"
            disabled={savingPassword}
          >
            {savingPassword ? 'Updating…' : 'Update Password'}
          </button>
        </div>
      </form>

      {/* Trusted Browsers & Devices */}
      <section className="panel stack-md">
        <h2 className="row" style={{ fontSize: 18 }}>
          <Laptop size={17} /> Trusted Browsers & Devices ({devices.length})
        </h2>
        {loadingDevices && devices.length === 0 ? (
          <div className="well small muted">Loading devices…</div>
        ) : devices.length === 0 ? (
          <div className="well small muted">No remembered browsers or devices yet.</div>
        ) : (
          <div className="stack-sm">
            {devices.map((d) => (
              <div key={d.id} className="card between" style={{ flexWrap: 'wrap' }}>
                <div className="stack-sm" style={{ gap: 2 }}>
                  <strong>{d.label}</strong>
                  <div className="tiny muted">
                    Last used: {formatRelativeTime(d.last_used_utc)} · Expires:{' '}
                    {new Date(d.expires_utc).toLocaleDateString()}
                  </div>
                </div>
                <button
                  type="button"
                  className="btn btn-sm btn-danger"
                  onClick={() => handleForgetDevice(d.id)}
                >
                  <Trash2 size={13} /> Forget
                </button>
              </div>
            ))}
          </div>
        )}
      </section>

      {/* Household Invitations (owners only) */}
      {isOwner && (
        <section className="panel stack-md">
          <div>
            <h2 className="row" style={{ fontSize: 18 }}>
              <MailPlus size={17} /> Household Invitations ({invitations.length})
            </h2>
            <p className="small muted" style={{ margin: '2px 0 0' }}>
              Invite another person to this household. Works with or without SMTP — copy the one-time link below.
            </p>
          </div>

          <form className="well stack-sm" onSubmit={handleCreateInvite}>
            <div className="grid-2">
              <label className="field">
                <span className="field-label">Email</span>
                <input
                  id="invite-email"
                  type="email"
                  className="input"
                  placeholder="partner@example.com"
                  value={inviteEmail}
                  onChange={(e) => setInviteEmail(e.target.value)}
                  required
                />
              </label>
              <label className="field">
                <span className="field-label">Role</span>
                <select
                  id="invite-role"
                  className="select"
                  value={inviteRole}
                  onChange={(e) =>
                    setInviteRole(e.target.value as 'owner' | 'contributor' | 'reader')
                  }
                >
                  <option value="contributor">contributor</option>
                  <option value="reader">reader</option>
                  <option value="owner">owner</option>
                </select>
              </label>
            </div>
            <div className="row" style={{ justifyContent: 'flex-end' }}>
              <button
                id="invite-submit"
                type="submit"
                className="btn btn-sm btn-primary"
                disabled={creatingInvite}
              >
                <MailPlus size={14} /> {creatingInvite ? 'Creating…' : 'Invite Member'}
              </button>
            </div>
          </form>

          {latestInviteLink && (
            <div className="callout callout-ok stack-sm" style={{ flexDirection: 'column', gap: 8 }}>
              <strong>One-time invitation link (valid 7 days):</strong>
              <div className="row" style={{ gap: 8, width: '100%' }}>
                <code className="grow small" style={{ wordBreak: 'break-all' }}>
                  {latestInviteLink}
                </code>
                <button
                  type="button"
                  className="btn btn-sm"
                  onClick={() => {
                    navigator.clipboard
                      .writeText(latestInviteLink)
                      .then(() => onToast('Invitation link copied.'))
                      .catch(() => onError('Could not copy invitation link.'))
                  }}
                >
                  <Copy size={13} /> Copy Link
                </button>
              </div>
            </div>
          )}

          {invitations.length === 0 ? (
            <div className="well small muted">No pending invitations.</div>
          ) : (
            <div className="stack-sm">
              {invitations.map((inv) => (
                <div key={inv.id} className="card between" style={{ flexWrap: 'wrap' }}>
                  <div className="stack-sm" style={{ gap: 2 }}>
                    <div className="row-wrap">
                      <strong>{inv.email || inv.nostr_pubkey?.slice(0, 16) || 'Invited member'}</strong>
                      <span className="pill pill-neutral">{inv.role}</span>
                    </div>
                    <div className="tiny muted">
                      Expires: {new Date(inv.expires_utc).toLocaleDateString()}
                    </div>
                  </div>
                  <button
                    type="button"
                    className="btn btn-sm btn-danger"
                    onClick={() => handleRevokeInvite(inv.id)}
                  >
                    <Trash2 size={13} /> Revoke
                  </button>
                </div>
              ))}
            </div>
          )}
        </section>
      )}
    </div>
  )
}
