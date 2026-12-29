package com.example.device

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Build
import android.os.ParcelFileDescriptor
import android.speech.RecognizerIntent
import android.util.Log
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Call-mode audio detector and Android 13+ (API 33+) AudioRecord -> EXTRA_AUDIO_SOURCE pipe.
 *
 * When a phone/VoIP call is active, standard SpeechRecognizer microphone capture often fails.
 * On API 33+, this helper records 16 kHz mono PCM16 using VOICE_RECOGNITION inside the
 * AccessibilityService process and feeds it through a ParcelFileDescriptor pipe to SpeechRecognizer.
 * Returns a clear unsupported reason on older OS versions or failing OEM hardware so the user
 * is explicitly informed and the failure is logged.
 */
class CallModeAudioPipe(private val context: Context) {

    private var audioRecord: AudioRecord? = null
    private var readFd: ParcelFileDescriptor? = null
    private var writeFd: ParcelFileDescriptor? = null
    private var pumpThread: Thread? = null
    private val running = AtomicBoolean(false)

    sealed interface PrepareResult {
        data class Ready(val applyToIntent: (Intent) -> Unit) : PrepareResult
        data class Unsupported(val reason: String) : PrepareResult
    }

    @SuppressLint("MissingPermission")
    fun startPipeIntoIntent(): PrepareResult {
        stop()
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            return PrepareResult.Unsupported(
                "Call-mode EXTRA_AUDIO_SOURCE requires Android 13+ (this phone is Android ${Build.VERSION.RELEASE})."
            )
        }

        val minBuf = AudioRecord.getMinBufferSize(
            SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        )
        if (minBuf <= 0) {
            return PrepareResult.Unsupported(
                "This phone's AudioRecord does not support 16kHz mono PCM capture during calls."
            )
        }

        val bufferSize = maxOf(minBuf * 2, SAMPLE_RATE / 2)
        val recorder = try {
            AudioRecord(
                MediaRecorder.AudioSource.VOICE_RECOGNITION,
                SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                bufferSize
            )
        } catch (e: Exception) {
            return PrepareResult.Unsupported(
                "Could not open VOICE_RECOGNITION AudioRecord during call: ${e.localizedMessage ?: e.javaClass.simpleName}"
            )
        }

        if (recorder.state != AudioRecord.STATE_INITIALIZED) {
            try {
                recorder.release()
            } catch (_: Exception) {
            }
            return PrepareResult.Unsupported(
                "VOICE_RECOGNITION AudioRecord failed to initialize during active call."
            )
        }

        val pipe = try {
            ParcelFileDescriptor.createPipe()
        } catch (e: Exception) {
            try {
                recorder.release()
            } catch (_: Exception) {
            }
            return PrepareResult.Unsupported(
                "Could not create audio pipe for SpeechRecognizer: ${e.localizedMessage ?: e.javaClass.simpleName}"
            )
        }

        val rFd = pipe[0]
        val wFd = pipe[1]
        try {
            recorder.startRecording()
            if (recorder.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
                throw IllegalStateException("AudioRecord did not enter RECORDSTATE_RECORDING")
            }
        } catch (e: Exception) {
            safeClose(rFd)
            safeClose(wFd)
            try {
                recorder.release()
            } catch (_: Exception) {
            }
            return PrepareResult.Unsupported(
                "Call audio blocked AudioRecord (OEM restriction): ${e.localizedMessage ?: e.javaClass.simpleName}"
            )
        }

        audioRecord = recorder
        readFd = rFd
        writeFd = wFd
        running.set(true)

        val thread = Thread({
            val pcm = ByteArray(1024)
            var silentFrames = 0
            try {
                ParcelFileDescriptor.AutoCloseOutputStream(wFd).use { out ->
                    while (running.get()) {
                        val read = recorder.read(pcm, 0, pcm.size)
                        if (read > 0) {
                            // Detect completely zeroed buffers caused by OEM call-mic lockout
                            var nonZero = false
                            var i = 0
                            while (i < read) {
                                if (pcm[i].toInt() != 0) {
                                    nonZero = true
                                    break
                                }
                                i += 4
                            }
                            if (!nonZero) silentFrames++ else silentFrames = 0
                            if (silentFrames > 150) {
                                Log.w(TAG, "call_pipe_zero_audio_detected")
                            }
                            out.write(pcm, 0, read)
                        } else if (read < 0) {
                            break
                        }
                    }
                }
            } catch (e: IOException) {
                // Normal when SpeechRecognizer closes its read end
                Log.d(TAG, "call_pipe_closed: ${e.localizedMessage}")
            } catch (e: Exception) {
                Log.w(TAG, "call_pipe_error: ${e.localizedMessage}")
            } finally {
                running.set(false)
            }
        }, "ElectronCallAudioPipe").apply {
            isDaemon = true
            start()
        }
        pumpThread = thread

        return PrepareResult.Ready { intent ->
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                intent.putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE, rFd)
                intent.putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_CHANNEL_COUNT, 1)
                intent.putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_ENCODING, AudioFormat.ENCODING_PCM_16BIT)
                intent.putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_SAMPLING_RATE, SAMPLE_RATE)
            }
        }
    }

    fun stop() {
        running.set(false)
        val rec = audioRecord
        audioRecord = null
        if (rec != null) {
            try {
                if (rec.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                    rec.stop()
                }
            } catch (_: Exception) {
            }
            try {
                rec.release()
            } catch (_: Exception) {
            }
        }
        safeClose(writeFd)
        writeFd = null
        safeClose(readFd)
        readFd = null
        try {
            pumpThread?.interrupt()
        } catch (_: Exception) {
        }
        pumpThread = null
    }

    private fun safeClose(pfd: ParcelFileDescriptor?) {
        if (pfd == null) return
        try {
            pfd.close()
        } catch (_: Exception) {
        }
    }

    companion object {
        private const val TAG = "ElectronPerf"
        private const val SAMPLE_RATE = 16_000

        fun isInCallMode(context: Context): Boolean {
            return try {
                val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return false
                when (am.mode) {
                    AudioManager.MODE_IN_CALL,
                    AudioManager.MODE_IN_COMMUNICATION,
                    AudioManager.MODE_RINGTONE -> true
                    else -> false
                }
            } catch (_: Exception) {
                false
            }
        }
    }
}
