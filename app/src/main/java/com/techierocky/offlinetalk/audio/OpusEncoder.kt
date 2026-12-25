package com.techierocky.offlinetalk.audio

import io.github.jaredmdobson.concentus.OpusApplication
import io.github.jaredmdobson.concentus.OpusBandwidth
import io.github.jaredmdobson.concentus.OpusEncoder as ConcentusOpusEncoder
import io.github.jaredmdobson.concentus.OpusSignal

/**
 * Real RFC 6716 Opus encoder backed by Concentus (pure portable Java implementation).
 * Configured for low-latency walkie-talkie speech:
 * - 16,000 Hz sample rate
 * - Mono (1 channel)
 * - 20 ms frames (320 samples)
 * - 16–24 kbps bitrate, VoIP application, voice signal optimization, in-band FEC enabled
 */
class OpusEncoder(
    val sampleRate: Int = AudioConfig.SAMPLE_RATE,
    val channels: Int = AudioConfig.CHANNELS,
    bitrateBps: Int = AudioConfig.DEFAULT_BITRATE_BPS,
    complexity: Int = AudioConfig.DEFAULT_COMPLEXITY
) {
    private val encoder = ConcentusOpusEncoder(sampleRate, channels, OpusApplication.OPUS_APPLICATION_VOIP).apply {
        this.bitrate = bitrateBps.coerceIn(12_000, 32_000)
        this.complexity = complexity.coerceIn(1, 10)
        this.signalType = OpusSignal.OPUS_SIGNAL_VOICE
        this.maxBandwidth = OpusBandwidth.OPUS_BANDWIDTH_WIDEBAND
        this.useVBR = true
        this.useConstrainedVBR = true
        this.useInbandFEC = true
        this.packetLossPercent = 10
        this.useDTX = false
    }

    private val outputBuffer = ByteArray(AudioConfig.MAX_OPUS_PACKET_BYTES)

    @Synchronized
    fun configure(bitrateBps: Int, complexity: Int) {
        encoder.bitrate = bitrateBps.coerceIn(12_000, 32_000)
        encoder.complexity = complexity.coerceIn(1, 10)
    }

    @Synchronized
    fun reset() {
        encoder.resetState()
    }

    /**
     * Encodes exactly [frameSizeSamples] PCM16 samples (320 for 20ms at 16kHz) into an Opus packet.
     */
    @Synchronized
    fun encode(pcmSamples: ShortArray, frameSizeSamples: Int = AudioConfig.FRAME_SAMPLES): ByteArray {
        require(pcmSamples.size >= frameSizeSamples * channels) {
            "PCM buffer too small: ${pcmSamples.size} < ${frameSizeSamples * channels}"
        }
        val encodedLength = encoder.encode(
            pcmSamples,
            0,
            frameSizeSamples,
            outputBuffer,
            0,
            outputBuffer.size
        )
        return if (encodedLength > 0) outputBuffer.copyOf(encodedLength) else ByteArray(0)
    }
}

object AudioConfig {
    const val SAMPLE_RATE = 16_000
    const val CHANNELS = 1
    const val FRAME_DURATION_MS = 20
    const val FRAME_SAMPLES = SAMPLE_RATE * FRAME_DURATION_MS / 1000 // 320 samples
    const val DEFAULT_BITRATE_BPS = 20_000
    const val DEFAULT_COMPLEXITY = 5
    const val MAX_OPUS_PACKET_BYTES = 1275
}
