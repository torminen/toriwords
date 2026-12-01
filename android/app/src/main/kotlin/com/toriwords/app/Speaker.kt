package com.toriwords.app

import android.content.Intent
import android.speech.tts.TextToSpeech
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.toriwords.enrichment.TtsPlayer

/** The app's text-to-speech player (ui.md §4.8). */
val LocalTts = staticCompositionLocalOf<TtsPlayer> { error("TtsPlayer not provided") }

/** On a screen with ▶: binds the engine early, stops speech when the screen stops or goes away. */
@Composable
fun SpeechLifecycle() {
    val tts = LocalTts.current
    LaunchedEffect(tts) { tts.warmUp() }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { tts.stop() }
    DisposableEffect(tts) { onDispose { tts.stop() } }
}

/**
 * ▶: a tap speaks [text]; a long-press speaks [sentence] when there is one. Without a usable voice it looks disabled
 * and a tap explains why (the "No English voice" dialog).
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun SpeakerButton(text: String, sentence: String? = null, label: Int = R.string.play_pronunciation) {
    val tts = LocalTts.current
    val state by tts.state.collectAsStateWithLifecycle()
    var explain by remember { mutableStateOf(false) }
    val usable = state == TtsPlayer.State.Starting || state == TtsPlayer.State.Ready
    val description = stringResource(label)
    Box(
        Modifier.size(48.dp).clip(CircleShape)
            .combinedClickable(
                onClick = { if (usable) tts.speak(text) else explain = true },
                onLongClick = sentence?.let { s -> { if (usable) tts.speak(s) else explain = true } },
            )
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        Icon(Icons.Filled.PlayArrow, null, tint = LocalContentColor.current.copy(alpha = if (usable) 1f else 0.38f))
    }
    if (explain) NoVoiceDialog(noEngine = state == TtsPlayer.State.NoEngine) { explain = false }
}

@Composable
private fun NoVoiceDialog(noEngine: Boolean, dismiss: () -> Unit) {
    val context = LocalContext.current
    val install = remember { Intent(TextToSpeech.Engine.ACTION_INSTALL_TTS_DATA) }
    val canInstall = !noEngine && install.resolveActivity(context.packageManager) != null
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text(stringResource(R.string.no_english_voice)) },
        text = { Text(stringResource(if (noEngine) R.string.no_tts_engine_body else R.string.no_english_voice_body)) },
        confirmButton = {
            if (canInstall) {
                TextButton(onClick = {
                    dismiss()
                    context.startActivity(install.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }) {
                    Text(stringResource(R.string.install_voice_data))
                }
            } else {
                TextButton(onClick = dismiss) { Text(stringResource(R.string.ok)) }
            }
        },
        dismissButton = if (canInstall) ({ TextButton(onClick = dismiss) { Text(stringResource(R.string.not_now)) } }) else null,
    )
}
