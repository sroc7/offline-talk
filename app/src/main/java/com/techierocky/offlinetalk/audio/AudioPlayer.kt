package com.techierocky.offlinetalk.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.os.Process
import android.util.Log
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Real-time Opus audio playback engine using [AdaptiveJitterBuffer], [OpusDecoder]
 * with Packet-Loss Concealment (PLC), and Android [AudioTrack].
 *
 * Automatically mutes playback during local Push-to-Talk transmission to avoid
 * acoustic feedback and speaker-to-mic howl. Respects Android audio focus and phone calls.
 */
class AudioPlayer(
    context: Context,
    private val onStatsUpdate: (jitterMs: Int, packetsLost: Long, duplicates: Long) -> Unit,
    private val onError: (String) -> Unit
) {
    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    private val isRunning = AtomicBoolean(false)
    private val isMutedForTransmit = AtomicBoolean(false)
    private val isPausedForInterruption = AtomicBoolean(false)

    private val jitterBuffer = AdaptiveJitterBuffer()
    private val decoder = OpusDecoder()
    private var playThread: Thread? = null
    private var audioFocusRequest: AudioFocusRequest? = null
    private var lastSenderTag: Int = -1

    private val focusListener = AudioManager.OnAudioFocusChangeListener { change ->
        when (change) {
            AudioManager.AUDIOFOCUS_LOSS,
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> isPausedForInterruption.set(true)
            AudioManager.AUDIOFOCUS_GAIN -> isPausedForInterruption.set(false)
        }
    }

    fun setMutedForTransmit(muted: Boolean) {
        isMutedForTransmit.set(muted)
        if (muted) {
            jitterBuffer.reset()
        }
    }

    fun setPausedForCall(paused: Boolean) {
        isPausedForInterruption.set(paused)
        if (paused) {
            jitterBuffer.reset()
        }
    }

    fun enqueuePacket(senderTag: Int, sequence: Int, opusPayload: ByteArray, timestampMs: Long) {
        if (!isRunning.get() || isMutedForTransmit.get() || isPausedForInterruption.get()) return
        if (senderTag != lastSenderTag) {
            lastSenderTag = senderTag
            decoder.reset()
            jitterBuffer.reset()
        }
        jitterBuffer.push(sequence, opusPayload, timestampMs)
    }

    fun start(): Boolean {
        if (!isRunning.compareAndSet(false, true)) return true

        requestAudioFocus()
        decoder.reset()
        jitterBuffer.reset()

        val minBuf = AudioTrack.getMinBufferSize(
            AudioConfig.SAMPLE_RATE,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        )
        if (minBuf <= 0) {
            isRunning.set(false)
            onError("Speaker output does not support 16 kHz mono playback.")
            return false
        }

        val bufferBytes = maxOf(minBuf, AudioConfig.FRAME_SAMPLES * 2 * 6)
        val track = try {
            AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(AudioConfig.SAMPLE_RATE)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build()
                )
                .setTransferMode(AudioTrack.MODE_STREAM)
                .setBufferSizeInBytes(bufferBytes)
                .build()
        } catch (t: Throwable) {
            isRunning.set(false)
            onError("Unable to initialize audio playback: ${t.message ?: "unknown error"}")
            return false
        }

        if (track.state != AudioTrack.STATE_INITIALIZED) {
            track.release()
            isRunning.set(false)
            onError("Audio playback track could not be initialized.")
            return false
        }

        playThread = Thread({
            Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
            val pcmOut = ShortArray(AudioConfig.FRAME_SAMPLES)
            var consecutivePlc = 0
            var statsCounter = 0

            try {
                track.play()
                while (isRunning.get()) {
                    if (isMutedForTransmit.get() || isPausedForInterruption.get()) {
                        Thread.sleep(20L)
                        continue
                    }

                    when (val item = jitterBuffer.pop()) {
                        is AdaptiveJitterBuffer.PopResult.Frame -> {
                            consecutivePlc = 0
                            val decoded = runCatching {
                                decoder.decode(item.payload, pcmOut, AudioConfig.FRAME_SAMPLES, false)
                            }.onFailure {
                                Log.w(TAG, "Opus decode error", it)
                            }.getOrDefault(0)
                            if (decoded > 0) {
                                track.write(pcmOut, 0, decoded)
                            }
                        }
                        is AdaptiveJitterBuffer.PopResult.Missing -> {
                            if (consecutivePlc < MAX_CONSECUTIVE_PLC) {
                                consecutivePlc++
                                val concealed = runCatching {
                                    decoder.concealLoss(pcmOut, AudioConfig.FRAME_SAMPLES)
                                }.getOrDefault(0)
                                if (concealed > 0) {
                                    track.write(pcmOut, 0, concealed)
                                }
                            } else {
                                Thread.sleep(10L)
                            }
                        }
                        is AdaptiveJitterBuffer.PopResult.Buffering,
                        is AdaptiveJitterBuffer.PopResult.Empty -> {
                            consecutivePlc = 0
                            Thread.sleep(10L)
                        }
                    }

                    statsCounter++
                    if (statsCounter >= 25) {
                        statsCounter = 0
                        onStatsUpdate(
                            jitterBuffer.currentJitterMs,
                            jitterBuffer.missingCount,
                            jitterBuffer.duplicatesDropped + jitterBuffer.staleDropped
                        )
                    }
                }
            } catch (_: InterruptedException) {
                // Normal stop
            } catch (t: Throwable) {
                Log.e(TAG, "Playback error", t)
                onError("Audio playback interrupted: ${t.message ?: "unexpected error"}")
            } finally {
                runCatching {
                    if (track.playState == AudioTrack.PLAYSTATE_PLAYING) {
                        track.pause()
                        track.flush()
                        track.stop()
                    }
                }
                runCatching { track.release() }
                abandonAudioFocus()
                isRunning.set(false)
            }
        }, "OfflineTalk-AudioPlayer").apply {
            isDaemon = true
            start()
        }
        return true
    }

    fun stop() {
        isRunning.set(false)
        playThread?.interrupt()
        playThread?.let { t ->
            if (Thread.currentThread() != t) {
                runCatching { t.join(400) }
            }
        }
        playThread = null
        jitterBuffer.reset()
        lastSenderTag = -1
    }

    private fun requestAudioFocus() {
        val attrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            .build()
        val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
            .setAudioAttributes(attrs)
            .setOnAudioFocusChangeListener(focusListener)
            .build()
        audioFocusRequest = request
        runCatching { audioManager?.requestAudioFocus(request) }
    }

    private fun abandonAudioFocus() {
        audioFocusRequest?.let { req ->
            runCatching { audioManager?.abandonAudioFocusRequest(req) }
        }
        audioFocusRequest = null
    }

    companion object {
        private const val TAG = "OfflineTalkPlayer"
        private const val MAX_CONSECUTIVE_PLC = 5 // 100 ms max concealment before muting cleanly
    }
}
