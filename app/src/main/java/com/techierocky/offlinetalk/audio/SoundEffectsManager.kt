package com.techierocky.offlinetalk.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.sin

/**
 * Generates crisp walkie-talkie chirp tones and haptic feedback without requiring external audio assets.
 */
class SoundEffectsManager(private val context: Context) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile
    var soundEnabled: Boolean = true

    @Volatile
    var vibrationEnabled: Boolean = true

    fun onConnected() {
        vibrate(longArrayOf(0, 40, 45, 55))
        playToneSequence(listOf(880.0 to 70, 1174.66 to 95))
    }

    fun onDisconnected() {
        vibrate(longArrayOf(0, 80, 50, 80))
        playToneSequence(listOf(587.33 to 90, 392.0 to 130))
    }

    fun onFloorGranted() {
        vibrate(longArrayOf(0, 35))
        playToneSequence(listOf(1046.5 to 50, 1318.5 to 60))
    }

    fun onFloorReleased() {
        vibrate(longArrayOf(0, 22))
        playToneSequence(listOf(1174.66 to 45, 783.99 to 55)) // Classic roger chirp
    }

    fun onIncomingTransmission() {
        vibrate(longArrayOf(0, 30, 35, 30))
        playToneSequence(listOf(987.77 to 55))
    }

    fun onChannelBusy() {
        vibrate(longArrayOf(0, 60))
        playToneSequence(listOf(330.0 to 90))
    }

    private fun vibrate(pattern: LongArray) {
        if (!vibrationEnabled) return
        runCatching {
            val vibrator: Vibrator? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                (context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager)?.defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
            }
            if (vibrator?.hasVibrator() == true) {
                val effect = VibrationEffect.createWaveform(pattern, -1)
                vibrator.vibrate(effect)
            }
        }
    }

    private fun playToneSequence(notes: List<Pair<Double, Int>>) {
        if (!soundEnabled) return
        scope.launch {
            runCatching {
                val sampleRate = 16_000
                val totalSamples = notes.sumOf { (sampleRate * it.second) / 1000 }
                if (totalSamples <= 0) return@launch

                val pcm = ShortArray(totalSamples)
                var cursor = 0
                for ((freqHz, durationMs) in notes) {
                    val count = (sampleRate * durationMs) / 1000
                    for (i in 0 until count) {
                        val env = when {
                            i < 60 -> i / 60.0
                            i > count - 80 -> (count - i) / 80.0
                            else -> 1.0
                        }
                        val wave = sin(2.0 * PI * freqHz * i / sampleRate)
                        pcm[cursor++] = (wave * env * 6500.0).toInt().toShort()
                    }
                }

                val track = AudioTrack.Builder()
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_NOTIFICATION_EVENT)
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
                    .setBufferSizeInBytes(pcm.size * 2)
                    .build()

                track.write(pcm, 0, pcm.size)
                track.play()
                val totalMs = notes.sumOf { it.second }.toLong() + 80L
                Thread.sleep(totalMs)
                track.stop()
                track.release()
            }
        }
    }
}
