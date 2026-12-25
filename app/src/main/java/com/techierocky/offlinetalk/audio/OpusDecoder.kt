package com.techierocky.offlinetalk.audio

import io.github.jaredmdobson.concentus.OpusDecoder as ConcentusOpusDecoder

/**
 * Real RFC 6716 Opus decoder backed by Concentus.
 * Supports normal frame decoding, in-band FEC recovery, and Packet-Loss Concealment (PLC).
 */
class OpusDecoder(
    val sampleRate: Int = AudioConfig.SAMPLE_RATE,
    val channels: Int = AudioConfig.CHANNELS
) {
    private val decoder = ConcentusOpusDecoder(sampleRate, channels)

    @Synchronized
    fun reset() {
        decoder.resetState()
    }

    /**
     * Decodes a compressed Opus packet into 16-bit PCM samples.
     */
    @Synchronized
    fun decode(
        opusPacket: ByteArray,
        outputPcm: ShortArray,
        frameSizeSamples: Int = AudioConfig.FRAME_SAMPLES,
        decodeFec: Boolean = false
    ): Int {
        return decoder.decode(
            opusPacket,
            0,
            opusPacket.size,
            outputPcm,
            0,
            frameSizeSamples,
            decodeFec
        )
    }

    /**
     * Generates concealed PCM audio when a packet is lost (Opus PLC).
     */
    @Synchronized
    fun concealLoss(
        outputPcm: ShortArray,
        frameSizeSamples: Int = AudioConfig.FRAME_SAMPLES
    ): Int {
        return decoder.decode(
            null,
            0,
            0,
            outputPcm,
            0,
            frameSizeSamples,
            false
        )
    }
}
