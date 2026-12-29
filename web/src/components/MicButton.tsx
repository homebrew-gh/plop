import { useRef, useState } from 'react'
import { Loader2, Mic, Square } from 'lucide-react'
import { transcribeAudio } from '../lib/api'

interface MicButtonProps {
  enabled: boolean
  onText: (text: string) => void
  onError?: (msg: string) => void
  label?: string
}

/**
 * Optional voice dictation trigger (D7).
 * Hidden cleanly whenever `PLOP_TRANSCRIBE_URL` is unset on the Start9 server.
 * Audio stays strictly in memory and is discarded immediately after transcription.
 */
export function MicButton({ enabled, onText, onError, label = 'Dictate' }: MicButtonProps) {
  const [recording, setRecording] = useState(false)
  const [busy, setBusy] = useState(false)
  const recorderRef = useRef<MediaRecorder | null>(null)
  const chunksRef = useRef<Blob[]>([])

  if (!enabled) return null

  const toggle = async () => {
    if (busy) return
    if (recording && recorderRef.current) {
      recorderRef.current.stop()
      return
    }
    if (!navigator.mediaDevices?.getUserMedia || typeof MediaRecorder === 'undefined') {
      onError?.('Microphone recording is not available in this browser.')
      return
    }
    try {
      const stream = await navigator.mediaDevices.getUserMedia({ audio: true })
      const mime = MediaRecorder.isTypeSupported('audio/webm;codecs=opus')
        ? 'audio/webm;codecs=opus'
        : MediaRecorder.isTypeSupported('audio/webm')
          ? 'audio/webm'
          : ''
      const rec = mime ? new MediaRecorder(stream, { mimeType: mime }) : new MediaRecorder(stream)
      chunksRef.current = []
      rec.ondataavailable = (ev) => {
        if (ev.data.size > 0) chunksRef.current.push(ev.data)
      }
      rec.onstop = async () => {
        stream.getTracks().forEach((t) => t.stop())
        setRecording(false)
        const blob = new Blob(chunksRef.current, { type: rec.mimeType || 'audio/webm' })
        chunksRef.current = []
        if (blob.size === 0) return
        setBusy(true)
        try {
          const text = await transcribeAudio(blob, 'dictation.webm')
          if (text.trim()) onText(text.trim())
        } catch (err) {
          onError?.(err instanceof Error ? err.message : 'Transcription failed')
        } finally {
          setBusy(false)
        }
      }
      recorderRef.current = rec
      rec.start()
      setRecording(true)
    } catch {
      onError?.('Microphone access denied.')
    }
  }

  return (
    <button
      type="button"
      className={`btn btn-sm ${recording ? 'btn-recording' : ''}`}
      onClick={toggle}
      disabled={busy}
      title={recording ? 'Stop recording and transcribe' : `${label} (sent in memory only)`}
      aria-label={recording ? 'Stop recording' : label}
    >
      {busy ? <Loader2 size={14} className="spin" /> : recording ? <Square size={12} /> : <Mic size={14} />}
      <span>{busy ? 'Transcribing…' : recording ? 'Stop' : label}</span>
    </button>
  )
}
