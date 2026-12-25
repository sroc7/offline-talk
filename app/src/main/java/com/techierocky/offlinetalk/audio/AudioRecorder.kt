package com.techierocky.offlinetalk.audio

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.AutomaticGainControl
import android.media.audiofx.NoiseSuppressor
import android.os.Process
import android.util.Log
import com.techierocky.offlinetalk.data.model.AudioQualityPreset
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.sqrt

/**
 * Captures 16 kHz mono PCM from Android [AudioRecord] in exact 20 ms frames (320 samples),
 * encodes each frame with Concentus [OpusEncoder], and emits encoded voice frames with
 * monotonically increasing sequence numbers.
 *
 * Audio is NEVER written to disk or recorded.
 */
class AudioRecorder(
    private val onEncodedFrame: (sequence: Int, opusPayload: ByteArray, timestampMs: Long) -> Unit,
    private val onMicLevel: (Float) -> Unit,
    private val onError: (String) -> Unit
) {
    private val isRecording = AtomicBoolean(false)
    private val sequence = AtomicInteger(0)
    private val encoder = OpusEncoder()
    private var captureThread: Thread? = null

    @Volatile
    private var currentQuality: AudioQualityPreset = AudioQualityPreset.BALANCED

    fun setQualityPreset(preset: AudioQualityPreset) {
        currentQuality = preset
        encoder.configure(preset.bitrateBps, preset.complexity)
    }

    fun isActive(): Boolean = isRecording.get()

    @SuppressLint("MissingPermission")
    fun start(): Boolean {
        if (!isRecording.compareAndSet(false, true)) return true

        val minBuf = AudioRecord.getMinBufferSize(
            AudioConfig.SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        )
        if (minBuf <= 0) {
            isRecording.set(false)
            onError("Microphone hardware does not support 16 kHz mono recording.")
            return false
        }

        val bufferSizeBytes = maxOf(minBuf, AudioConfig.FRAME_SAMPLES * 2 * 6)
        val recorder = try {
            AudioRecord(
                MediaRecorder.AudioSource.VOICE_COMMUNICATION,
                AudioConfig.SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                bufferSizeBytes
            )
        } catch (se: SecurityException) {
            isRecording.set(false)
            onError("Microphone permission is required to speak.")
            return false
        } catch (t: Throwable) {
            isRecording.set(false)
            onError("Unable to initialize microphone: ${t.message ?: "unknown error"}")
            return false
        }

        if (recorder.state != AudioRecord.STATE_INITIALIZED) {
            recorder.release()
            isRecording.set(false)
            onError("Microphone is currently busy or unavailable.")
            return false
        }

        encoder.configure(currentQuality.bitrateBps, currentQuality.complexity)
        encoder.reset()

        val effects = attachAudioEffects(recorder.audioSessionId)

        captureThread = Thread({
            Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
            val pcmFrame = ShortArray(AudioConfig.FRAME_SAMPLES)
            try {
                recorder.startRecording()
                if (recorder.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
                    onError("Microphone failed to start capturing audio.")
                    return@Thread
                }

                while (isRecording.get()) {
                    var offset = 0
                    while (offset < AudioConfig.FRAME_SAMPLES && isRecording.get()) {
                        val read = recorder.read(pcmFrame, offset, AudioConfig.FRAME_SAMPLES - offset)
                        if (read > 0) {
                            offset += read
                        } else if (read < 0) {
                            Log.w(TAG, "AudioRecord read error: $read")
                            if (read == AudioRecord.ERROR_DEAD_OBJECT || read == AudioRecord.ERROR_INVALID_OPERATION) {
                                onError("Microphone stream was interrupted.")
                                isRecording.set(false)
                                break
                            }
                        }
                    }

                    if (offset == AudioConfig.FRAME_SAMPLES && isRecording.get()) {
                        onMicLevel(calculateNormalizedRms(pcmFrame))
                        val encoded = runCatching { encoder.encode(pcmFrame, AudioConfig.FRAME_SAMPLES) }
                            .onFailure { Log.e(TAG, "Opus encode error", it) }
                            .getOrNull()
                        if (encoded != null && encoded.isNotEmpty()) {
                            val seq = sequence.getAndIncrement()
                            onEncodedFrame(seq, encoded, System.currentTimeMillis())
                        }
                    }
                }
            } catch (t: Throwable) {
                Log.e(TAG, "Capture loop error", t)
                onError("Audio capture error: ${t.message ?: "unexpected failure"}")
            } finally {
                onMicLevel(0f)
                releaseAudioEffects(effects)
                runCatching {
                    if (recorder.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                        recorder.stop()
                    }
                }
                runCatching { recorder.release() }
                isRecording.set(false)
            }
        }, "OfflineTalk-AudioRecorder").apply {
            isDaemon = true
            start()
        }
        return true
    }

    fun stop() {
        isRecording.set(false)
        captureThread?.let { t ->
            if (Thread.currentThread() != t) {
                runCatching { t.join(400) }
            }
        }
        captureThread = null
        onMicLevel(0f)
    }

    private data class AudioEffects(
        val aec: AcousticEchoCanceler?,
        val ns: NoiseSuppressor?,
        val agc: AutomaticGainControl?
    )

    private fun attachAudioEffects(sessionId: Int): AudioEffects {
        val aec = if (AcousticEchoCanceler.isAvailable()) {
            runCatching { AcousticEchoCanceler.create(sessionId)?.apply { enabled = true } }.getOrNull()
        } else null
        val ns = if (NoiseSuppressor.isAvailable()) {
            runCatching { NoiseSuppressor.create(sessionId)?.apply { enabled = true } }.getOrNull()
        } else null
        val agc = if (AutomaticGainControl.isAvailable()) {
            runCatching { AutomaticGainControl.create(sessionId)?.apply { enabled = true } }.getOrNull()
        } else null
        return AudioEffects(aec, ns, agc)
    }

    private fun releaseAudioEffects(effects: AudioEffects) {
        runCatching { effects.aec?.release() }
        runCatching { effects.ns?.release() }
        runCatching { effects.agc?.release() }
    }

    private fun calculateNormalizedRms(samples: ShortArray): Float {
        var sumSq = 0.0
        for (sample in samples) {
            val v = sample / 32768.0
            sumSq += v * v
        }
        val rms = sqrt(sumSq / samples.size)
        return (rms * 4.5).toFloat().coerceIn(0f, 1f)
    }

    companion object {
        private const val TAG = "OfflineTalkRecorder"
    }
}
