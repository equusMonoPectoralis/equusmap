package io.github.equusmap.navigation

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import com.stadiamaps.ferrostar.core.SpokenInstructionObserver
import java.util.Locale
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import uniffi.ferrostar.SpokenInstruction

/** Speaks with a voice installed on the phone. A voice that needs the network is never used. */
class VoiceGuide(private val context: Context, language: String, muted: Boolean) : SpokenInstructionObserver {
    enum class State { STARTING, READY, NO_OFFLINE_VOICE }

    private val locale = Locale.forLanguageTag(language)
    private val state = MutableStateFlow(State.STARTING)
    val status: StateFlow<State> = state.asStateFlow()
    private val mute = MutableStateFlow(muted)
    override val muteState: StateFlow<Boolean> = mute.asStateFlow()
    private var engine: TextToSpeech? = null
    private var lastSpoken: SpokenInstruction? = null
    private val audio = context.getSystemService(AudioManager::class.java)
    private val attributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()
    private val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK).setAudioAttributes(attributes).build()

    fun start() {
        engine = TextToSpeech(context) { result -> state.value = if (result == TextToSpeech.SUCCESS) chooseVoice() else State.NO_OFFLINE_VOICE }
    }

    private fun chooseVoice(): State {
        val tts = engine ?: return State.NO_OFFLINE_VOICE
        val voice = try {
            tts.voices.orEmpty().filter {
                it.locale.language == locale.language && !it.isNetworkConnectionRequired &&
                    TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED !in it.features
            }.maxByOrNull { it.quality }
        } catch (_: RuntimeException) { // some engines fail when they have no data
            null
        } ?: return State.NO_OFFLINE_VOICE
        tts.voice = voice
        tts.setAudioAttributes(attributes)
        tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(id: String?) = Unit
            override fun onDone(id: String?) { audio.abandonAudioFocusRequest(focus) }

            @Deprecated("Deprecated in Java")
            override fun onError(id: String?) { audio.abandonAudioFocusRequest(focus) }
        })
        return State.READY
    }

    override fun onSpokenInstructionTrigger(spokenInstruction: SpokenInstruction) {
        if (mute.value || state.value != State.READY || spokenInstruction == lastSpoken) return
        lastSpoken = spokenInstruction
        audio.requestAudioFocus(focus)
        engine?.speak(spokenInstruction.text, TextToSpeech.QUEUE_FLUSH, null, "guide")
    }

    override fun stopAndClearQueue() {
        engine?.stop()
        audio.abandonAudioFocusRequest(focus)
    }

    override fun setMuted(isMuted: Boolean) {
        mute.value = isMuted
        if (isMuted) stopAndClearQueue()
    }

    fun shutdown() {
        stopAndClearQueue()
        engine?.shutdown()
        engine = null
    }
}
