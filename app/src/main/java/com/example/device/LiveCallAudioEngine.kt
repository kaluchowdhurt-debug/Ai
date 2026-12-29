package com.example.device

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.AutomaticGainControl
import android.media.audiofx.NoiseSuppressor
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.ArrayDeque
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.sqrt

enum class LiveCallAudioPhase {
    STOPPED,
    LISTENING,
    HEARING_USER,
    MUTED
}

data class LiveCallAudioState(
    val isActive: Boolean = false,
    val phase: LiveCallAudioPhase = LiveCallAudioPhase.STOPPED,
    val audioLevel: Float = 0f
)

/**
 * True continuous full-duplex call audio engine (Gemini Live style).
 * - Opens ONE persistent 16kHz VOICE_COMMUNICATION AudioRecord stream with hardware
 *   AcousticEchoCanceler, NoiseSuppressor, and AutomaticGainControl.
 * - NEVER invokes Android's SpeechRecognizer, eliminating ALL system mic-on/off beeps forever.
 * - Keeps a 400ms pre-roll ring buffer so the first syllable is never cut off.
 * - Automatically detects speech start, supports mid-reply voice barge-in, endpoints on natural
 *   pause, and emits clean 16kHz mono WAV bytes directly to Gemini Multimodal Audio.
 */
class LiveCallAudioEngine(
    context: Context,
    private val onUtteranceWavCaptured: (ByteArray) -> Unit,
    private val onUserBargeIn: () -> Unit
) {
    private val appContext = context.applicationContext
    private val audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    private val mainHandler = Handler(Looper.getMainLooper())

    private val running = AtomicBoolean(false)
    private var captureThread: Thread? = null

    @Volatile
    private var muted = false

    @Volatile
    private var assistantSpeaking = false

    @Volatile
    private var assistantThinking = false

    @Volatile
    private var speakStartedAtMs = 0L

    @Volatile
    private var preferredSourceIdx = 0

    private val _state = MutableStateFlow(LiveCallAudioState())
    val state: StateFlow<LiveCallAudioState> = _state.asStateFlow()

    fun setMuted(isMuted: Boolean) {
        muted = isMuted
        if (running.get()) {
            _state.value = _state.value.copy(
                phase = if (isMuted) LiveCallAudioPhase.MUTED else LiveCallAudioPhase.LISTENING,
                audioLevel = if (isMuted) 0f else _state.value.audioLevel
            )
        }
    }

    fun setAssistantBusy(speaking: Boolean, thinking: Boolean) {
        if (speaking && !assistantSpeaking) {
            speakStartedAtMs = System.currentTimeMillis()
        }
        assistantSpeaking = speaking
        assistantThinking = thinking
    }

    @SuppressLint("MissingPermission")
    fun start() {
        if (running.get()) return
        val hasAudio = ContextCompat.checkSelfPermission(
            appContext,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        if (!hasAudio) return

        running.set(true)
        _state.value = LiveCallAudioState(
            isActive = true,
            phase = if (muted) LiveCallAudioPhase.MUTED else LiveCallAudioPhase.LISTENING,
            audioLevel = 0f
        )

        val thread = Thread({
            runCaptureLoop()
        }, "ElectronLiveCallAudio").apply {
            priority = Thread.MAX_PRIORITY - 1
            isDaemon = true
        }
        captureThread = thread
        thread.start()
    }

    fun stop() {
        running.set(false)
        captureThread?.interrupt()
        captureThread = null
        mainHandler.post {
            _state.value = LiveCallAudioState(
                isActive = false,
                phase = LiveCallAudioPhase.STOPPED,
                audioLevel = 0f
            )
        }
    }

    @SuppressLint("MissingPermission")
    private fun createBestAudioRecord(sampleRate: Int, minBuf: Int): AudioRecord? {
        // Prefer MIC first for reliable background pickup across Realme/ColorOS/Xiaomi/Samsung,
        // rotating automatically if an OEM returns zeroed buffers for the current source.
        val allSources = listOf(
            MediaRecorder.AudioSource.MIC,
            MediaRecorder.AudioSource.VOICE_RECOGNITION,
            MediaRecorder.AudioSource.VOICE_COMMUNICATION
        )
        for (offset in allSources.indices) {
            val idx = (preferredSourceIdx + offset) % allSources.size
            val source = allSources[idx]
            try {
                val rec = AudioRecord(
                    source,
                    sampleRate,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    maxOf(minBuf * 4, sampleRate)
                )
                if (rec.state == AudioRecord.STATE_INITIALIZED) {
                    preferredSourceIdx = idx
                    Log.i("LiveCallAudioEngine", "AudioRecord initialized with source=$source (idx=$idx)")
                    return rec
                }
                rec.release()
            } catch (e: Exception) {
                Log.w("LiveCallAudioEngine", "AudioSource $source failed: ${e.message}")
            }
        }
        Log.e("LiveCallAudioEngine", "All AudioSources failed to initialize")
        return null
    }

    private fun runCaptureLoop() {
        val sampleRate = 16000
        val frameSamples = 320 // 20ms per frame
        val minBuf = AudioRecord.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        )
        if (minBuf <= 0) {
            stop()
            return
        }

        val record = createBestAudioRecord(sampleRate, minBuf)
        if (record == null) {
            stop()
            return
        }

        var aec: AcousticEchoCanceler? = null
        var ns: NoiseSuppressor? = null
        var agc: AutomaticGainControl? = null

        try {
            if (AcousticEchoCanceler.isAvailable()) {
                aec = AcousticEchoCanceler.create(record.audioSessionId)?.apply { enabled = true }
            }
        } catch (_: Exception) {
        }
        try {
            if (NoiseSuppressor.isAvailable()) {
                ns = NoiseSuppressor.create(record.audioSessionId)?.apply { enabled = true }
            }
        } catch (_: Exception) {
        }
        try {
            if (AutomaticGainControl.isAvailable()) {
                agc = AutomaticGainControl.create(record.audioSessionId)?.apply { enabled = true }
            }
        } catch (_: Exception) {
        }

        val frameBuffer = ShortArray(frameSamples)
        val preRollQueue = ArrayDeque<ByteArray>(24)
        val preRollCapacity = 20 // 400ms pre-roll so start of speech is never clipped
        val utteranceStream = ByteArrayOutputStream(sampleRate * 4)

        var noiseFloor = 90.0
        var isRecordingUtterance = false
        var speechStartStreak = 0
        var activeSpeechFrames = 0
        var trailingSilenceFrames = 0
        var totalRecordedFrames = 0
        var zeroBufferFrames = 0
        var lastUiPushMs = 0L

        try {
            record.startRecording()
            var consecutiveReadErrors = 0

            while (running.get()) {
                val readCount = record.read(frameBuffer, 0, frameSamples)
                if (readCount <= 0) {
                    if (readCount < 0) {
                        consecutiveReadErrors++
                        if (consecutiveReadErrors >= 25) {
                            Log.e("LiveCallAudioEngine", "Repeated AudioRecord read errors ($readCount), rotating source")
                            preferredSourceIdx = (preferredSourceIdx + 1) % 3
                            break
                        }
                        try {
                            Thread.sleep(15L)
                        } catch (_: InterruptedException) {
                            break
                        }
                    }
                    continue
                }
                consecutiveReadErrors = 0

                if (muted) {
                    if (isRecordingUtterance) {
                        isRecordingUtterance = false
                        utteranceStream.reset()
                        activeSpeechFrames = 0
                        trailingSilenceFrames = 0
                        totalRecordedFrames = 0
                    }
                    speechStartStreak = 0
                    preRollQueue.clear()
                    val now = System.currentTimeMillis()
                    if (now - lastUiPushMs >= 120L) {
                        lastUiPushMs = now
                        updateUiState(LiveCallAudioPhase.MUTED, 0f)
                    }
                    continue
                }

                // Compute RMS amplitude & Zero-Crossing Rate (speech band discrimination)
                var sumSq = 0.0
                var zeroCrossings = 0
                var prev = frameBuffer[0].toInt()
                for (i in 0 until readCount) {
                    val sample = frameBuffer[i].toInt()
                    sumSq += (sample * sample).toDouble()
                    if (i > 0 && ((prev >= 0 && sample < 0) || (prev < 0 && sample >= 0))) {
                        zeroCrossings++
                    }
                    prev = sample
                }
                val rms = sqrt(sumSq / readCount)
                val zcr = zeroCrossings.toDouble() / readCount.toDouble()
                val looksLikeVoiceBand = zcr in 0.005..0.58

                // Detect OEM-silenced AudioRecord returning pure zeros in background -> rotate source automatically
                if (rms < 1.0 && !muted) {
                    zeroBufferFrames++
                    if (zeroBufferFrames >= 120) {
                        Log.w("LiveCallAudioEngine", "Zeroed mic buffer detected in background — rotating AudioSource")
                        preferredSourceIdx = (preferredSourceIdx + 1) % 3
                        break
                    }
                } else {
                    zeroBufferFrames = 0
                }

                val pcmBytes = shortsToLittleEndianBytes(frameBuffer, readCount)

                // Smooth amplitude for 3D Live Call orb animation
                val normalizedLevel = ((rms - 60.0) / 1400.0).toFloat().coerceIn(0f, 1f)
                val now = System.currentTimeMillis()
                if (now - lastUiPushMs >= 100L) {
                    lastUiPushMs = now
                    val phase = if (isRecordingUtterance) {
                        LiveCallAudioPhase.HEARING_USER
                    } else {
                        LiveCallAudioPhase.LISTENING
                    }
                    updateUiState(phase, normalizedLevel)
                }

                val speakingNow = assistantSpeaking
                val thinkingNow = assistantThinking
                val inEchoGrace = speakingNow && (now - speakStartedAtMs) < 550L
                val mediaPlaying = try {
                    audioManager?.isMusicActive == true
                } catch (_: Exception) {
                    false
                }

                // NEVER trigger false barge-in while Electron is thinking (cancels Gemini mid-answer!)
                // or during the first 550ms of TTS start (speaker pop).
                if (thinkingNow || inEchoGrace) {
                    speechStartStreak = 0
                    if (preRollQueue.size >= preRollCapacity) preRollQueue.pollFirst()
                    preRollQueue.addLast(pcmBytes)
                    continue
                }

                if (!isRecordingUtterance) {
                    // Maintain rolling 400ms pre-roll buffer
                    if (preRollQueue.size >= preRollCapacity) {
                        preRollQueue.pollFirst()
                    }
                    preRollQueue.addLast(pcmBytes)

                    val startThreshold = when {
                        // Require clearly loud, sustained direct voice to interrupt active TTS (prevents speaker-echo cutoffs!)
                        speakingNow -> maxOf(2250.0, noiseFloor * 5.2)
                        mediaPlaying -> maxOf(520.0, noiseFloor * 2.4)
                        else -> maxOf(145.0, noiseFloor * 1.75)
                    }
                    val requiredFrames = if (speakingNow) 18 else 3 // 360ms sustained voice to barge-in, 60ms instant pickup idle

                    if (rms > startThreshold && looksLikeVoiceBand) {
                        speechStartStreak++
                        if (speechStartStreak >= requiredFrames) {
                            // Genuine speech confirmed! Only barge-in if actively speaking (never cancel thinking!)
                            if (speakingNow) {
                                mainHandler.post { onUserBargeIn() }
                            }
                            isRecordingUtterance = true
                            utteranceStream.reset()
                            for (chunk in preRollQueue) {
                                utteranceStream.write(chunk)
                            }
                            preRollQueue.clear()
                            activeSpeechFrames = speechStartStreak
                            trailingSilenceFrames = 0
                            totalRecordedFrames = preRollCapacity
                            speechStartStreak = 0
                            updateUiState(LiveCallAudioPhase.HEARING_USER, normalizedLevel)
                        }
                    } else {
                        speechStartStreak = 0
                        // Adapt room noise floor gently ONLY when idle & assistant isn't speaking
                        if (!speakingNow && !mediaPlaying && rms < 450.0) {
                            noiseFloor = (noiseFloor * 0.96 + rms * 0.04).coerceIn(40.0, 320.0)
                        }
                    }
                } else {
                    // Actively capturing a live spoken turn
                    utteranceStream.write(pcmBytes)
                    totalRecordedFrames++

                    val keepThreshold = maxOf(105.0, noiseFloor * 1.30)
                    if (rms > keepThreshold && looksLikeVoiceBand) {
                        activeSpeechFrames++
                        trailingSilenceFrames = 0
                    } else {
                        trailingSilenceFrames++
                    }

                    // Wait ~860ms (43 frames) of silence so full sentences are never chopped in half
                    val reachedPause = trailingSilenceFrames >= 43
                    val reachedMaxTurn = totalRecordedFrames >= 850

                    if (reachedPause || reachedMaxTurn) {
                        isRecordingUtterance = false
                        val fullPcm = utteranceStream.toByteArray()
                        utteranceStream.reset()
                        val validSpeechFrames = activeSpeechFrames
                        val silenceToTrim = (trailingSilenceFrames - 5).coerceAtLeast(0)
                        activeSpeechFrames = 0
                        trailingSilenceFrames = 0
                        totalRecordedFrames = 0
                        updateUiState(LiveCallAudioPhase.LISTENING, 0f)

                        // Trim trailing silence so upload & AI latency stay ultra-fast
                        val bytesPerFrame = frameSamples * 2
                        val trimBytes = (silenceToTrim * bytesPerFrame).coerceAtMost((fullPcm.size - bytesPerFrame * 6).coerceAtLeast(0))
                        val trimmedSize = (fullPcm.size - trimBytes).coerceAtLeast(0)

                        // Require at least ~120ms (6 frames) so short 1-word commands ("scroll", "back", "stop") ALWAYS trigger
                        if (validSpeechFrames >= 6 && trimmedSize >= 4800) {
                            val rawPcm = if (trimmedSize < fullPcm.size) fullPcm.copyOf(trimmedSize) else fullPcm
                            val wavBytes = wrapPcmAsWav(rawPcm, sampleRate = sampleRate, channels = 1, bitsPerSample = 16)
                            Log.i("LiveCallAudioEngine", "Utterance captured: frames=$validSpeechFrames bytes=${wavBytes.size}")
                            mainHandler.post {
                                if (running.get()) {
                                    onUtteranceWavCaptured(wavBytes)
                                }
                            }
                        }
                    }
                }
            }
        } catch (_: InterruptedException) {
        } catch (_: Exception) {
        } finally {
            try {
                aec?.release()
            } catch (_: Exception) {
            }
            try {
                ns?.release()
            } catch (_: Exception) {
            }
            try {
                agc?.release()
            } catch (_: Exception) {
            }
            try {
                record.stop()
            } catch (_: Exception) {
            }
            try {
                record.release()
            } catch (_: Exception) {
            }
            running.set(false)
            mainHandler.post {
                _state.value = LiveCallAudioState(
                    isActive = false,
                    phase = LiveCallAudioPhase.STOPPED,
                    audioLevel = 0f
                )
            }
        }
    }

    private fun updateUiState(phase: LiveCallAudioPhase, level: Float) {
        val current = _state.value
        if (current.phase != phase || kotlin.math.abs(current.audioLevel - level) > 0.03f) {
            _state.value = current.copy(
                isActive = running.get(),
                phase = phase,
                audioLevel = level
            )
        }
    }

    private fun shortsToLittleEndianBytes(samples: ShortArray, count: Int): ByteArray {
        val out = ByteArray(count * 2)
        var j = 0
        for (i in 0 until count) {
            val s = samples[i].toInt()
            out[j++] = (s and 0xFF).toByte()
            out[j++] = ((s ushr 8) and 0xFF).toByte()
        }
        return out
    }

    private fun wrapPcmAsWav(
        pcmData: ByteArray,
        sampleRate: Int,
        channels: Int,
        bitsPerSample: Int
    ): ByteArray {
        val byteRate = sampleRate * channels * bitsPerSample / 8
        val blockAlign = (channels * bitsPerSample / 8).toShort()
        val dataSize = pcmData.size
        val chunkSize = 36 + dataSize

        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
        header.put("RIFF".toByteArray(Charsets.US_ASCII))
        header.putInt(chunkSize)
        header.put("WAVE".toByteArray(Charsets.US_ASCII))
        header.put("fmt ".toByteArray(Charsets.US_ASCII))
        header.putInt(16) // Subchunk1Size for PCM
        header.putShort(1) // AudioFormat = 1 (PCM)
        header.putShort(channels.toShort())
        header.putInt(sampleRate)
        header.putInt(byteRate)
        header.putShort(blockAlign)
        header.putShort(bitsPerSample.toShort())
        header.put("data".toByteArray(Charsets.US_ASCII))
        header.putInt(dataSize)

        val wav = ByteArray(44 + dataSize)
        System.arraycopy(header.array(), 0, wav, 0, 44)
        System.arraycopy(pcmData, 0, wav, 44, dataSize)
        return wav
    }
}
