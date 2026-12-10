package com.example.device

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.sin
import kotlin.random.Random

/**
 * Pure-Kotlin high-impact cinematic PCM synthesizer for Electron AI's launch animation.
 * Generates a deep sub-bass reactor power-up, crackling high-voltage electric arcs,
 * and a fierce sci-fi bass drop impact synced to ElectronLaunchIntro (~2.4 seconds).
 */
class ElectronLaunchSoundEngine {

    private val isPlaying = AtomicBoolean(false)
    @Volatile
    private var activeTrack: AudioTrack? = null
    private var playbackThread: Thread? = null

    fun playDangerIgnition() {
        if (!isPlaying.compareAndSet(false, true)) return

        val thread = Thread({
            val sampleRate = 44100
            val durationSec = 2.45f
            val totalSamples = (sampleRate * durationSec).toInt()
            val pcm = ShortArray(totalSamples)

            val rng = Random(20261209)
            var phaseSub = 0.0
            var phaseMid = 0.0
            var phaseHarm = 0.0
            var phaseDrop = 0.0
            var lpNoise = 0.0

            val arcTimes = doubleArrayOf(0.24, 0.56, 0.92, 1.28, 1.62)

            for (i in 0 until totalSamples) {
                if (!isPlaying.get()) break
                val t = i.toDouble() / sampleRate

                // 1. Deep sub-bass quantum reactor turbine rise (36 Hz -> 88 Hz)
                val riseFrac = (t / 1.82).coerceIn(0.0, 1.0)
                val subFreq = 36.0 + 52.0 * riseFrac.pow(1.65)
                phaseSub += 2.0 * PI * subFreq / sampleRate
                val subEnv = when {
                    t < 0.14 -> t / 0.14
                    t < 1.82 -> 0.85 + 0.15 * sin(t * 18.0)
                    else -> exp(-(t - 1.82) * 3.8)
                }
                val subTone = sin(phaseSub) * 0.42 + sin(phaseSub * 2.0) * 0.14

                // 2. Cyber-metallic plasma riser sweep (140 Hz -> 520 Hz)
                val midFreq = 135.0 + 385.0 * riseFrac.pow(2.1)
                phaseMid += 2.0 * PI * midFreq / sampleRate
                val midEnv = if (t < 1.85) (riseFrac.pow(1.3) * 0.24) else exp(-(t - 1.85) * 6.0) * 0.22
                val midTone = (sin(phaseMid) + 0.35 * sin(phaseMid * 1.5)) * midEnv

                // 3. Crackling high-voltage electric lightning bursts synced to perimeter bolts
                val white = rng.nextDouble(-1.0, 1.0)
                lpNoise = lpNoise * 0.72 + white * 0.28
                val hpZap = white - lpNoise
                var zapSum = 0.0
                for (at in arcTimes) {
                    val dt = t - at
                    if (dt in 0.0..0.14) {
                        val burstEnv = exp(-dt * 28.0) * (0.65 + 0.35 * sin(dt * 260.0))
                        zapSum += hpZap * burstEnv * 0.62
                    }
                }

                // 4. Fierce cinematic bass drop + shimmering futuristic lock-in chord at 1.82s
                var dropSignal = 0.0
                if (t >= 1.80) {
                    val dt = t - 1.80
                    val dropFreq = 118.0 * exp(-dt * 5.2) + 34.0
                    phaseDrop += 2.0 * PI * dropFreq / sampleRate
                    val dropEnv = exp(-dt * 3.6) * (dt / 0.015).coerceAtMost(1.0)
                    dropSignal += sin(phaseDrop) * dropEnv * 0.68

                    // Crisp high-tech harmonic chord (A4 + E5 + B5 shimmer)
                    phaseHarm += 2.0 * PI * 440.0 / sampleRate
                    val chordEnv = exp(-dt * 4.2) * (dt / 0.04).coerceAtMost(1.0)
                    val chord = (sin(phaseHarm) * 0.5 +
                        sin(phaseHarm * 1.5) * 0.35 +
                        sin(phaseHarm * 2.25) * 0.22) * chordEnv * 0.22
                    dropSignal += chord
                }

                // Smooth fade-out at end
                val tailFade = if (t > 2.20) ((durationSec - t) / 0.25).coerceIn(0.0, 1.0) else 1.0

                val mixed = (subTone * subEnv + midTone + zapSum + dropSignal) * tailFade
                // Soft saturation limiter for punchy loud cinema presence without harsh digital clipping
                val saturated = kotlin.math.tanh(mixed * 1.35)
                pcm[i] = (saturated * 30500.0).toInt().coerceIn(-32767, 32767).toShort()
            }

            if (!isPlaying.get()) return@Thread

            var track: AudioTrack? = null
            try {
                val byteSize = pcm.size * 2
                track = AudioTrack.Builder()
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                            .build()
                    )
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setSampleRate(sampleRate)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                            .build()
                    )
                    .setTransferMode(AudioTrack.MODE_STATIC)
                    .setBufferSizeInBytes(byteSize)
                    .build()

                if (track.state == AudioTrack.STATE_INITIALIZED && isPlaying.get()) {
                    activeTrack = track
                    track.write(pcm, 0, pcm.size)
                    track.play()
                    val endAt = System.currentTimeMillis() + (durationSec * 1000L).toLong() + 100L
                    while (isPlaying.get() && System.currentTimeMillis() < endAt) {
                        Thread.sleep(40L)
                    }
                }
            } catch (_: Exception) {
            } finally {
                try {
                    track?.pause()
                    track?.flush()
                    track?.stop()
                    track?.release()
                } catch (_: Exception) {
                }
                if (activeTrack === track) activeTrack = null
                isPlaying.set(false)
            }
        }, "ElectronLaunchSfx")
        thread.isDaemon = true
        playbackThread = thread
        thread.start()
    }

    fun stop() {
        isPlaying.set(false)
        try {
            activeTrack?.pause()
            activeTrack?.flush()
            activeTrack?.stop()
        } catch (_: Exception) {
        }
    }
}
