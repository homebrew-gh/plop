package com.plop.app.voice

import android.content.res.AssetManager

object WhisperNative {
    val loaded: Boolean = runCatching {
        System.loadLibrary("plop_whisper")
        true
    }.getOrDefault(false)

    external fun nativeInitFromAsset(assetManager: AssetManager, assetPath: String): Long

    external fun nativeFree(contextPtr: Long)

    external fun nativeTranscribe(contextPtr: Long, numThreads: Int, audio: FloatArray): String
}
