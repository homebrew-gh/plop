package com.plop.app.voice

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import java.util.concurrent.atomic.AtomicBoolean

/** Records 16 kHz mono 16-bit PCM directly into memory (max 60 seconds). Never writes audio to disk. */
class AudioRecorder(
    private val maxSeconds: Int = 60,
) {
    private val recording = AtomicBoolean(false)
    private var recorder: AudioRecord? = null
    private var worker: Thread? = null
    private var pcmBuffer: FloatArray = FloatArray(0)

    @Volatile
    var elapsedSeconds: Int = 0
        private set

    val isRecording: Boolean
        get() = recording.get()

    @SuppressLint("MissingPermission")
    fun start(onTick: (Int) -> Unit = {}, onError: (String) -> Unit = {}): Boolean {
        if (recording.get()) return false
        val minBuf = AudioRecord.getMinBufferSize(
            SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
        )
        if (minBuf <= 0) {
            onError("Microphone buffer unavailable on this device.")
            return false
        }
        val ar = runCatching {
            AudioRecord(
                MediaRecorder.AudioSource.MIC,
                SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                maxOf(minBuf * 2, SAMPLE_RATE),
            )
        }.getOrElse {
            onError("Could not open microphone: ${it.message ?: "error"}")
            return false
        }
        if (ar.state != AudioRecord.STATE_INITIALIZED) {
            ar.release()
            onError("Microphone failed to initialize.")
            return false
        }

        val maxSamples = SAMPLE_RATE * maxSeconds
        val out = FloatArray(maxSamples)
        var offset = 0
        val chunk = ShortArray(2048)

        elapsedSeconds = 0
        recorder = ar
        recording.set(true)
        ar.startRecording()

        worker = Thread {
            try {
                var lastSec = 0
                while (recording.get() && offset < maxSamples) {
                    val read = ar.read(chunk, 0, minOf(chunk.size, maxSamples - offset))
                    if (read > 0) {
                        for (i in 0 until read) {
                            out[offset + i] = chunk[i] / 32768.0f
                        }
                        offset += read
                        val sec = offset / SAMPLE_RATE
                        if (sec != lastSec) {
                            lastSec = sec
                            elapsedSeconds = sec
                            onTick(sec)
                        }
                    } else if (read < 0) {
                        break
                    }
                }
            } finally {
                pcmBuffer = out.copyOf(offset)
                out.fill(0f)
                chunk.fill(0)
                runCatching { ar.stop() }
                runCatching { ar.release() }
                if (recorder === ar) recorder = null
                recording.set(false)
            }
        }.apply {
            name = "plop-audio-recorder"
            start()
        }
        return true
    }

    fun stopAndDrain(): FloatArray {
        recording.set(false)
        worker?.join(2000)
        worker = null
        val captured = pcmBuffer
        pcmBuffer = FloatArray(0)
        elapsedSeconds = 0
        return captured
    }

    fun cancel() {
        val data = stopAndDrain()
        data.fill(0f)
    }

    companion object {
        const val SAMPLE_RATE = 16_000
    }
}
