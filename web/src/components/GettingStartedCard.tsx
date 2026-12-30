import { useState } from 'react'
import { Check, ExternalLink, X } from 'lucide-react'
import { BACKUP_STEPS, CONNECT_PHONE_STEPS, GET_STARTED_PHONE_URL } from '../lib/onboarding'
import type { OnboardingState } from '../lib/types'

interface GettingStartedCardProps {
  onboarding: OnboardingState
  hasTag: boolean
  isOwner: boolean
  onAddTag: () => void
  onTogglePhone: (checked: boolean) => void
  onToggleBackup: (checked: boolean) => void
  onDismiss: () => void
  onOpenSettings: () => void
}

export function GettingStartedCard({
  onboarding,
  hasTag,
  isOwner,
  onAddTag,
  onTogglePhone,
  onToggleBackup,
  onDismiss,
  onOpenSettings,
}: GettingStartedCardProps) {
  const [showPhoneSteps, setShowPhoneSteps] = useState(false)
  const [showBackupSteps, setShowBackupSteps] = useState(false)

  const phoneDone = Boolean(onboarding.phone_connected)
  const backupDone = Boolean(onboarding.backup_done)

  return (
    <section className="panel stack-md onboarding-card" aria-label="Getting started">
      <div className="between">
        <h2 style={{ fontSize: 18 }}>Getting started</h2>
        <button
          id="onboarding-dismiss-btn"
          type="button"
          className="btn btn-icon btn-sm btn-ghost"
          onClick={onDismiss}
          aria-label="Close getting started"
        >
          <X size={16} />
        </button>
      </div>

      <div className="stack-sm">
        {/* 1. Add your first tag (auto-ticks when a tag exists) */}
        <div className="onboarding-row">
          <div className="onboarding-row-main">
            <span
              className={`onboarding-check ${hasTag ? 'done' : ''}`}
              aria-hidden="true"
            >
              {hasTag && <Check size={13} strokeWidth={3} />}
            </span>
            <span className={hasTag ? 'onboarding-label-done' : 'onboarding-label'}>
              Add your first tag
            </span>
          </div>
          <button
            id="onboarding-add-tag-btn"
            type="button"
            className="btn btn-sm btn-primary"
            onClick={onAddTag}
          >
            Add a tag
          </button>
        </div>

        {/* 2. Connect your phone */}
        <div className="stack-sm" style={{ gap: 6 }}>
          <div className="onboarding-row">
            <label className="onboarding-row-main" style={{ cursor: 'pointer' }}>
              <input
                id="onboarding-phone-check"
                type="checkbox"
                className="onboarding-checkbox"
                checked={phoneDone}
                onChange={(e) => onTogglePhone(e.target.checked)}
              />
              <span className={phoneDone ? 'onboarding-label-done' : 'onboarding-label'}>
                Connect your phone
              </span>
            </label>
            <button
              id="onboarding-phone-steps-btn"
              type="button"
              className="btn btn-sm"
              onClick={() => setShowPhoneSteps((s) => !s)}
            >
              {showPhoneSteps ? 'Hide steps' : 'Show steps'}
            </button>
          </div>
          {showPhoneSteps && (
            <div className="well small stack-sm" style={{ gap: 6 }}>
              <p style={{ margin: 0 }}>{CONNECT_PHONE_STEPS}</p>
              <a
                href={GET_STARTED_PHONE_URL}
                target="_blank"
                rel="noopener noreferrer"
                className="row"
                style={{ width: 'fit-content', fontWeight: 600 }}
              >
                Phone setup guide <ExternalLink size={13} />
              </a>
            </div>
          )}
        </div>

        {/* 3. Make a backup */}
        <div className="stack-sm" style={{ gap: 6 }}>
          <div className="onboarding-row">
            <label className="onboarding-row-main" style={{ cursor: 'pointer' }}>
              <input
                id="onboarding-backup-check"
                type="checkbox"
                className="onboarding-checkbox"
                checked={backupDone}
                onChange={(e) => onToggleBackup(e.target.checked)}
              />
              <span className={backupDone ? 'onboarding-label-done' : 'onboarding-label'}>
                Make a backup
              </span>
            </label>
            <button
              id="onboarding-backup-steps-btn"
              type="button"
              className="btn btn-sm"
              onClick={() => setShowBackupSteps((s) => !s)}
            >
              {showBackupSteps ? 'Hide steps' : 'Show steps'}
            </button>
          </div>
          {showBackupSteps && (
            <div className="well small">
              <p style={{ margin: 0 }}>{BACKUP_STEPS}</p>
            </div>
          )}
        </div>
      </div>

      {isOwner && (
        <p className="small muted" style={{ margin: 0 }}>
          You can also invite someone in{' '}
          <button
            type="button"
            className="inline-link-btn"
            onClick={onOpenSettings}
          >
            Settings
          </button>
          .
        </p>
      )}
    </section>
  )
}
