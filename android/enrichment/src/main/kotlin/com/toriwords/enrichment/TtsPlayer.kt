package com.toriwords.enrichment

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import com.toriwords.store.Accent
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Pronunciation via the system `TextToSpeech`, one per process, offline English voices only. Initialised lazily by
 * [warmUp] (engine binding is asynchronous); call it when Review or an Entry screen opens. Main thread only.
 */
class TtsPlayer(private val context: Context) {
    enum class State {
        /** Not bound yet, or binding. ▶ is enabled; a tap speaks once the engine is ready. */
        Starting,
        Ready,

        /** An engine but no installed offline English voice: ▶ looks disabled; offer the voice-data installer. */
        NoVoice,

        /** No text-to-speech engine at all: ▶ looks disabled; nothing to install. */
        NoEngine,
    }

    var accent: Accent = Accent.US
        set(value) {
            if (field != value) voices.clear()
            field = value
            if (state.value == State.Ready || state.value == State.NoVoice) applyVoice()
        }

    private val _state = MutableStateFlow(State.Starting)
    val state: StateFlow<State> = _state

    private val audio = context.getSystemService(AudioManager::class.java)
    private val attributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()
    private val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK).setAudioAttributes(attributes).build()
    private val main = Handler(Looper.getMainLooper())
    private var tts: TextToSpeech? = null

    /** The picked voice per accent; dropped when the engine re-initialises or the accent changes. */
    private val voices = HashMap<Accent, Voice?>()
    private var queued: String? = null

    fun warmUp() {
        if (tts != null) {
            // A voice may have been installed since ("Install voice data"): pick again.
            if (_state.value == State.NoVoice) {
                voices.clear()
                applyVoice()
            }
            return
        }
        _state.value = State.Starting
        tts = TextToSpeech(context.applicationContext) { status -> main.post { onInit(status) } }
    }

    /** Tap and long-press: always speaks, at media volume, ducking other audio. */
    fun speak(text: String) {
        warmUp()
        when (_state.value) {
            State.Starting -> queued = text
            State.Ready -> {
                val engine = tts ?: return
                engine.stop()
                audio.requestAudioFocus(focus)
                engine.speak(text, TextToSpeech.QUEUE_FLUSH, null, UTTERANCE)
            }
            State.NoVoice, State.NoEngine -> {}
        }
    }

    /** Auto-play on reveal: skipped while the ringer is silent or vibrate, so a silenced phone makes no automatic sound. */
    fun speakOnReveal(text: String) {
        if (audio.ringerMode == AudioManager.RINGER_MODE_NORMAL) speak(text)
    }

    /** On card change and when the screen stops. */
    fun stop() {
        queued = null
        tts?.stop()
        audio.abandonAudioFocusRequest(focus)
    }

    private fun onInit(status: Int) {
        val engine = tts ?: return
        voices.clear()
        if (status != TextToSpeech.SUCCESS) {
            val noEngine = engine.engines.isEmpty()
            engine.shutdown()
            tts = null
            queued = null
            _state.value = if (noEngine) State.NoEngine else State.NoVoice
            return
        }
        engine.setAudioAttributes(attributes)
        engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {}
            override fun onDone(utteranceId: String?) = release()

            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) = release()
            override fun onStop(utteranceId: String?, interrupted: Boolean) = release()
        })
        applyVoice()
        queued?.let {
            queued = null
            speak(it)
        }
    }

    private fun release() {
        main.post { if (tts?.isSpeaking != true) audio.abandonAudioFocusRequest(focus) }
    }

    private fun applyVoice() {
        val engine = tts ?: return
        val voice = voices.getOrPut(accent) { pickVoice(engine) }
        if (voice == null) {
            _state.value = State.NoVoice
        } else {
            engine.voice = voice
            _state.value = State.Ready
        }
    }

    private fun pickVoice(engine: TextToSpeech): Voice? {
        val all = runCatching { engine.voices }.getOrNull().orEmpty().toList()
        val candidates = all.associateBy(::candidate)
        val default = runCatching { engine.defaultVoice }.getOrNull()
        val picked = VoicePicker.pick(accent, candidates.keys.toList(), default?.let(::candidate)) ?: return null
        return candidates[picked] ?: default
    }

    private fun candidate(v: Voice) = VoicePicker.Candidate(
        name = v.name,
        locale = v.locale,
        quality = v.quality,
        latency = v.latency,
        installed = TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED !in v.features.orEmpty(),
        needsNetwork = v.isNetworkConnectionRequired,
    )

    private companion object {
        const val UTTERANCE = "toriwords"
    }
}
