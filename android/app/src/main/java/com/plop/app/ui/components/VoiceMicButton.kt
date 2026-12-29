package com.plop.app.ui.components

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.plop.app.ui.theme.PondColors
import com.plop.app.voice.VoiceState
import com.plop.app.voice.VoiceTranscriber
import kotlinx.coroutines.launch

/**
 * Compact voice dictation pill backed by on-device whisper.cpp (in-memory only, zero disk audio).
 * Requests RECORD_AUDIO lazily on tap and appends transcribed text via [onTranscript].
 */
@Composable
fun VoiceMicButton(
    ownerId: String,
    transcriber: VoiceTranscriber,
    onTranscript: (String) -> Unit,
    onError: ((String) -> Unit)? = null,
    label: String = "Dictate",
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val state by transcriber.state.collectAsState()

    val isRecordingMine = state is VoiceState.Recording && (state as VoiceState.Recording).ownerId == ownerId
    val isTranscribingMine = state is VoiceState.Transcribing && (state as VoiceState.Transcribing).ownerId == ownerId
    val seconds = if (isRecordingMine) (state as VoiceState.Recording).seconds else 0

    val pulse = rememberInfiniteTransition(label = "micPulse")
    val dotAlpha by pulse.animateFloat(
        initialValue = 1f,
        targetValue = 0.4f,
        animationSpec = infiniteRepeatable(tween(650), RepeatMode.Reverse),
        label = "dotAlpha",
    )

    fun startNow() {
        val ok = transcriber.startRecording(ownerId)
        if (!ok) {
            onError?.invoke("Microphone unavailable. Check audio permission.")
        }
    }

    val permLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) startNow()
        else onError?.invoke("Microphone permission is needed for voice dictation.")
    }

    val bg = when {
        isRecordingMine -> PondColors.RoseSoft
        isTranscribingMine -> PondColors.TealSoft
        else -> PondColors.Well
    }
    val fg = when {
        isRecordingMine -> PondColors.Rose
        isTranscribingMine -> PondColors.TealDark
        else -> PondColors.Ink
    }
    val borderColor = when {
        isRecordingMine -> PondColors.Rose.copy(alpha = 0.5f)
        isTranscribingMine -> PondColors.Teal.copy(alpha = 0.5f)
        else -> PondColors.Border
    }

    Row(
        modifier = modifier
            .clip(CircleShape)
            .background(bg)
            .border(1.25.dp, borderColor, CircleShape)
            .clickable(enabled = !isTranscribingMine) {
                if (isRecordingMine) {
                    scope.launch {
                        val res = transcriber.stopAndTranscribe(ownerId)
                        res.onSuccess { text ->
                            if (text.isNotBlank()) onTranscript(text)
                            else onError?.invoke("Heard silence — try speaking closer to the mic.")
                        }.onFailure { err ->
                            onError?.invoke(err.message ?: "Transcription failed.")
                        }
                    }
                } else {
                    val granted = ContextCompat.checkSelfPermission(
                        context,
                        Manifest.permission.RECORD_AUDIO,
                    ) == PackageManager.PERMISSION_GRANTED
                    if (granted) startNow()
                    else permLauncher.launch(Manifest.permission.RECORD_AUDIO)
                }
            }
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        when {
            isTranscribingMine -> {
                CircularProgressIndicator(
                    modifier = Modifier.size(14.dp),
                    strokeWidth = 2.dp,
                    color = fg,
                )
                Text(
                    text = "Transcribing…",
                    color = fg,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            isRecordingMine -> {
                Icon(
                    imageVector = Icons.Rounded.Stop,
                    contentDescription = "Stop recording",
                    tint = fg,
                    modifier = Modifier
                        .size(15.dp)
                        .alpha(dotAlpha),
                )
                Text(
                    text = "Stop · ${seconds}s",
                    color = fg,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            else -> {
                Icon(
                    imageVector = Icons.Rounded.Mic,
                    contentDescription = "Start voice dictation",
                    tint = PondColors.Koi,
                    modifier = Modifier.size(15.dp),
                )
                Text(
                    text = label,
                    color = fg,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
    }
}

fun appendDictation(existing: String, transcript: String): String {
    val clean = transcript.trim()
    if (clean.isEmpty()) return existing
    return if (existing.isBlank()) clean else "${existing.trimEnd()} $clean"
}
