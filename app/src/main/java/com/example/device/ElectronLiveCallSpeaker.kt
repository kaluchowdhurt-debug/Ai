package com.example.device

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale
import java.util.UUID

/**
 * Service-owned smooth female TTS speaker for Electron Live Call.
 * Runs independently of MainActivity so background replies speak reliably even when
 * the user is in another app or the screen is turned off.
 */
class ElectronLiveCallSpeaker(context: Context) {

    private val appContext = context.applicationContext
    private val audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    private val mainHandler = Handler(Looper.getMainLooper())

    private var tts: TextToSpeech? = null
    private var ready = false
    private var isBengaliActive = false
    private var pendingSpeak: Pair<String, (() -> Unit)?>? = null
    private var onCurrentDone: (() -> Unit)? = null
    private var currentUtteranceId: String? = null
    private var focusRequest: AudioFocusRequest? = null

    private val _isSpeaking = MutableStateFlow(false)
    val isSpeaking: StateFlow<Boolean> = _isSpeaking.asStateFlow()

    private val _isSpeakerOn = MutableStateFlow(true)
    val isSpeakerOn: StateFlow<Boolean> = _isSpeakerOn.asStateFlow()

    init {
        initEngine()
    }

    private fun initEngine() {
        try {
            tts = TextToSpeech(appContext) { status ->
                if (status == TextToSpeech.SUCCESS) {
                    configureFemaleVoice(tts)
                    tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                        override fun onStart(utteranceId: String?) {}
                        override fun onDone(utteranceId: String?) {
                            if (utteranceId == null || utteranceId == currentUtteranceId) {
                                finishCurrentUtterance()
                            }
                        }

                        @Deprecated("Deprecated in Java")
                        override fun onError(utteranceId: String?) {
                            if (utteranceId == null || utteranceId == currentUtteranceId) {
                                finishCurrentUtterance()
                            }
                        }
                    })
                    ready = true
                    val queued = pendingSpeak
                    if (queued != null) {
                        pendingSpeak = null
                        speakInternal(queued.first, queued.second)
                    }
                }
            }
        } catch (_: Exception) {
        }
    }

    fun applySpeakerRouting(enabled: Boolean) {
        _isSpeakerOn.value = enabled
        val am = audioManager ?: return
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                if (enabled) {
                    val speaker = am.availableCommunicationDevices.firstOrNull {
                        it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER
                    }
                    if (speaker != null) {
                        am.setCommunicationDevice(speaker)
                    }
                } else {
                    am.clearCommunicationDevice()
                }
            } else {
                @Suppress("DEPRECATION")
                am.isSpeakerphoneOn = enabled
            }
        } catch (_: Exception) {
        }
    }

    fun speak(rawText: String, onDone: (() -> Unit)? = null) {
        val clean = sanitizeForSpeech(rawText)
        if (clean.isBlank()) {
            onDone?.invoke()
            return
        }
        mainHandler.post {
            if (!ready || tts == null) {
                pendingSpeak = clean to onDone
                if (tts == null) initEngine()
                return@post
            }
            speakInternal(clean, onDone)
        }
    }

    private fun speakInternal(cleanText: String, onDone: (() -> Unit)?) {
        val engine = tts ?: run {
            onDone?.invoke()
            return
        }
        stopInternal()
        requestAudioFocus()
        applySpeakerRouting(_isSpeakerOn.value)

        val hasBengali = cleanText.any { it in '\u0980'..'\u09FF' }
        if (hasBengali != isBengaliActive) {
            isBengaliActive = hasBengali
            if (hasBengali) {
                val bn = Locale("bn", "IN")
                if (engine.isLanguageAvailable(bn) >= TextToSpeech.LANG_AVAILABLE) {
                    engine.language = bn
                } else {
                    engine.language = Locale("bn", "BD")
                }
            } else {
                configureFemaleVoice(engine)
            }
        }

        val uid = "electron_live_call_${UUID.randomUUID()}"
        currentUtteranceId = uid
        onCurrentDone = onDone
        _isSpeaking.value = true

        val res = try {
            engine.speak(cleanText, TextToSpeech.QUEUE_FLUSH, null, uid)
        } catch (_: Exception) {
            TextToSpeech.ERROR
        }
        if (res != TextToSpeech.SUCCESS) {
            finishCurrentUtterance()
        }
    }

    fun stop() {
        mainHandler.post { stopInternal() }
    }

    private fun stopInternal() {
        currentUtteranceId = null
        onCurrentDone = null
        pendingSpeak = null
        try {
            tts?.stop()
        } catch (_: Exception) {
        }
        if (_isSpeaking.value) {
            _isSpeaking.value = false
        }
        abandonAudioFocus()
    }

    private fun finishCurrentUtterance() {
        val callback = onCurrentDone
        currentUtteranceId = null
        onCurrentDone = null
        _isSpeaking.value = false
        abandonAudioFocus()
        mainHandler.post { callback?.invoke() }
    }

    private fun requestAudioFocus() {
        val am = audioManager ?: return
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_ASSISTANT)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                            .build()
                    )
                    .setAcceptsDelayedFocusGain(false)
                    .build()
                focusRequest = req
                am.requestAudioFocus(req)
            } else {
                @Suppress("DEPRECATION")
                am.requestAudioFocus(
                    null,
                    AudioManager.STREAM_MUSIC,
                    AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK
                )
            }
        } catch (_: Exception) {
        }
    }

    private fun abandonAudioFocus() {
        val am = audioManager ?: return
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                focusRequest?.let { am.abandonAudioFocusRequest(it) }
                focusRequest = null
            } else {
                @Suppress("DEPRECATION")
                am.abandonAudioFocus(null)
            }
        } catch (_: Exception) {
        }
    }

    private fun configureFemaleVoice(engine: TextToSpeech?) {
        if (engine == null) return
        val indianEnglish = Locale("en", "IN")
        val hindiIndia = Locale("hi", "IN")

        val voices = try {
            engine.voices.orEmpty()
        } catch (_: Exception) {
            emptySet()
        }

        val knownFemaleTokens = listOf(
            "en-in-x-end", "en-in-x-ene", "en-in-x-enc", "en-in-x-ahp-female",
            "hi-in-x-hia", "hi-in-x-hic", "hi-in-x-hid",
            "en-us-x-tpf", "en-us-x-sfg", "en-us-x-iob", "en-us-x-iog",
            "en-gb-x-gba", "en-gb-x-gbc", "female"
        )
        val knownMaleTokens = listOf(
            "en-in-x-ena", "en-in-x-ahp", "hi-in-x-hib", "hi-in-x-hie",
            "en-us-x-iom", "en-us-x-tpd", "en-gb-x-gbb", "en-gb-x-gbd", "male"
        )

        fun scoreVoice(v: Voice): Int {
            val name = v.name.lowercase()
            val features = v.features.orEmpty().joinToString(" ").lowercase()
            if (knownMaleTokens.any { token -> name.contains(token) && !name.contains("female") }) {
                return -100
            }
            var score = 0
            if (v.locale.language.equals("en", true) && v.locale.country.equals("IN", true)) score += 64
            else if (v.locale.language.equals("hi", true)) score += 50
            else if (v.locale.language.equals("en", true)) score += 36

            if (knownFemaleTokens.any { token -> name.contains(token) || features.contains(token) }) {
                score += 85
            }
            if (!v.isNetworkConnectionRequired) score += 20
            when {
                v.quality >= Voice.QUALITY_VERY_HIGH -> score += 24
                v.quality >= Voice.QUALITY_HIGH -> score += 16
                v.quality >= Voice.QUALITY_NORMAL -> score += 6
            }
            return score
        }

        val bestFemaleVoice = voices
            .filter { !it.isNetworkConnectionRequired || it.quality >= Voice.QUALITY_HIGH }
            .maxByOrNull { scoreVoice(it) }
            ?.takeIf { scoreVoice(it) > 0 }

        try {
            if (bestFemaleVoice != null) {
                engine.voice = bestFemaleVoice
            } else {
                val preferredLocale = when {
                    engine.isLanguageAvailable(indianEnglish) >= TextToSpeech.LANG_AVAILABLE -> indianEnglish
                    engine.isLanguageAvailable(hindiIndia) >= TextToSpeech.LANG_AVAILABLE -> hindiIndia
                    else -> Locale.getDefault()
                }
                engine.language = preferredLocale
            }

            engine.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANT)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            engine.setPitch(1.06f)
            engine.setSpeechRate(0.92f)
        } catch (_: Exception) {
        }
    }

    private fun sanitizeForSpeech(text: String): String {
        return text
            .replace(Regex("```action[\\s\\S]*?```", RegexOption.IGNORE_CASE), " ")
            .replace(Regex("```simulation[\\s\\S]*?```", RegexOption.IGNORE_CASE), " Niche live simulation ready hai. ")
            .replace(Regex("```[\\s\\S]*?```"), " Maine program aur output screen par de diya hai. ")
            .replace(Regex("^\\|.*\\|$", RegexOption.MULTILINE), " ")
            .replace(Regex("\\[([^\\]]+)\\]\\([^)]+\\)"), "$1")
            .replace(Regex("https?://\\S+"), "")
            .replace(Regex("^[\\s]*[-*•]+\\s+", RegexOption.MULTILINE), "")
            .replace(Regex("[#*_`~>|\\[\\]{}]"), " ")
            .replace(Regex("[\\uD83C-\\uDBFF\\uDC00-\\uDFFF]+"), " ")
            .replace(Regex("\\s+([,.?!])"), "$1")
            .replace(Regex("\\n{2,}"), ". ")
            .replace('\n', ' ')
            .replace(Regex("\\s{2,}"), " ")
            .trim()
    }

    fun release() {
        stopInternal()
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                audioManager?.clearCommunicationDevice()
            }
        } catch (_: Exception) {
        }
        try {
            tts?.stop()
            tts?.shutdown()
        } catch (_: Exception) {
        }
        tts = null
        ready = false
    }
}
