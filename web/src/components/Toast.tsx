import { X } from 'lucide-react'

export interface ToastItem {
  id: number
  message: string
  undoLabel?: string
  onUndo?: () => void
}

export function ToastStack({
  items,
  onDismiss,
}: {
  items: ToastItem[]
  onDismiss: (id: number) => void
}) {
  if (items.length === 0) return null
  return (
    <div className="toast-wrap" role="status" aria-live="polite">
      {items.map((t) => (
        <div key={t.id} className="toast">
          <span>{t.message}</span>
          {t.onUndo && (
            <button
              type="button"
              className="toast-undo"
              onClick={() => {
                t.onUndo?.()
                onDismiss(t.id)
              }}
            >
              {t.undoLabel || 'Undo'}
            </button>
          )}
          <button
            type="button"
            className="btn-ghost"
            style={{ color: '#cbd5e1', border: 0, padding: 2, display: 'inline-flex' }}
            onClick={() => onDismiss(t.id)}
            aria-label="Dismiss notification"
          >
            <X size={14} />
          </button>
        </div>
      ))}
    </div>
  )
}
