package com.plop.app.voice

import android.content.Context
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import java.util.concurrent.Executors

sealed interface VoiceState {
    data object Idle : VoiceState
    data class Recording(val ownerId: String, val seconds: Int) : VoiceState
    data class Transcribing(val ownerId: String) : VoiceState
    data class Error(val ownerId: String, val message: String) : VoiceState
}

data class VoiceEngineStatus(
    val nativeLoaded: Boolean,
    val modelBundled: Boolean,
    val modelAssetPath: String,
    val modelSizeBytes: Long,
) {
    val onDeviceReady: Boolean get() = nativeLoaded && modelBundled
}

/**
 * Coordinates in-memory recording and on-device whisper.cpp transcription (D7).
 * Falls back to optional Start9 server transcription when bundled weights are absent.
 */
class VoiceTranscriber(
    private val context: Context,
    private val serverFallback: (suspend (ByteArray) -> String?)? = null,
) {
    private val recorder = AudioRecorder(maxSeconds = 60)
    private val dispatcher = Executors.newSingleThreadExecutor { r ->
        Thread(r, "plop-whisper").apply { isDaemon = true }
    }.asCoroutineDispatcher()

    private val _state = MutableStateFlow<VoiceState>(VoiceState.Idle)
    val state: StateFlow<VoiceState> = _state

    @Volatile
    private var contextPtr: Long = 0L

    fun status(): VoiceEngineStatus {
        val assetPath = MODEL_ASSET_PATH
        val size = runCatching {
            context.assets.openFd(assetPath).use { it.length }
        }.recoverCatching {
            context.assets.open(assetPath).use { it.available().toLong() }
        }.getOrDefault(0L)
        return VoiceEngineStatus(
            nativeLoaded = WhisperNative.loaded,
            modelBundled = size > 0L,
            modelAssetPath = assetPath,
            modelSizeBytes = size,
        )
    }

    fun startRecording(ownerId: String): Boolean {
        if (recorder.isRecording) {
            recorder.cancel()
        }
        val started = recorder.start(
            onTick = { sec ->
                _state.value = VoiceState.Recording(ownerId, sec)
            },
            onError = { msg ->
                _state.value = VoiceState.Error(ownerId, msg)
            },
        )
        if (started) {
            _state.value = VoiceState.Recording(ownerId, 0)
        }
        return started
    }

    fun cancelRecording() {
        recorder.cancel()
        _state.value = VoiceState.Idle
    }

    suspend fun stopAndTranscribe(ownerId: String): Result<String> {
        _state.value = VoiceState.Transcribing(ownerId)
        val samples = withContext(dispatcher) { recorder.stopAndDrain() }
        if (samples.isEmpty()) {
            _state.value = VoiceState.Idle
            return Result.failure(IllegalStateException("No audio captured."))
        }
        return try {
            val engine = status()
            val text = when {
                engine.onDeviceReady -> withContext(dispatcher) {
                    ensureLoadedLocked()
                    val threads = (Runtime.getRuntime().availableProcessors() / 2).coerceIn(2, 4)
                    WhisperNative.nativeTranscribe(contextPtr, threads, samples).trim()
                }
                serverFallback != null -> {
                    val wav = WavEncoder.encodePcm16(samples)
                    try {
                        serverFallback.invoke(wav)?.trim()
                            ?: error("On-device Whisper model is not bundled and server dictation is disabled.")
                    } finally {
                        wav.fill(0)
                    }
                }
                else -> error("On-device Whisper model is not bundled in this build.")
            }
            _state.value = VoiceState.Idle
            Result.success(text)
        } catch (t: Throwable) {
            val msg = t.message ?: "Transcription failed."
            _state.value = VoiceState.Error(ownerId, msg)
            Result.failure(t)
        } finally {
            samples.fill(0f)
        }
    }

    private fun ensureLoadedLocked() {
        if (contextPtr != 0L) return
        val ptr = WhisperNative.nativeInitFromAsset(context.assets, MODEL_ASSET_PATH)
        if (ptr == 0L) {
            error("Failed to load bundled Whisper model ($MODEL_ASSET_PATH).")
        }
        contextPtr = ptr
    }

    fun release() {
        recorder.cancel()
        val ptr = contextPtr
        contextPtr = 0L
        if (ptr != 0L) {
            WhisperNative.nativeFree(ptr)
        }
        dispatcher.close()
    }

    companion object {
        const val MODEL_ASSET_PATH = "models/ggml-base.en-q5_1.bin"
    }
}
