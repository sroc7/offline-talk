package com.techierocky.offlinetalk.audio

import java.util.TreeMap
import kotlin.math.abs

/**
 * Adaptive sequence-ordered jitter buffer for real-time 20ms Opus frames.
 * - Drops duplicate and overly stale packets.
 * - Dynamically tunes target playout depth between 2 and 8 frames (40–160 ms)
 *   based on RFC 3550-style smoothed inter-arrival jitter.
 * - Signals missing packets so the decoder can invoke Opus Packet-Loss Concealment (PLC).
 */
class AdaptiveJitterBuffer(
    private val minDepthFrames: Int = 2,
    private val maxDepthFrames: Int = 8,
    private val maxCapacityFrames: Int = 24
) {
    sealed class PopResult {
        data class Frame(val sequence: Int, val payload: ByteArray) : PopResult()
        data class Missing(val expectedSequence: Int) : PopResult()
        data object Buffering : PopResult()
        data object Empty : PopResult()
    }

    private val queue = TreeMap<Long, ByteArray>()
    private var nextPlaySeq: Long = -1L
    private var isBuffering: Boolean = true
    private var lastArrivalMs: Long = -1L
    private var lastPacketTimestampMs: Long = -1L
    private var jitterEstimateMs: Double = 0.0

    var duplicatesDropped: Long = 0L
        private set
    var staleDropped: Long = 0L
        private set
    var missingCount: Long = 0L
        private set
    var currentJitterMs: Int = 0
        private set

    val targetDepthFrames: Int
        @Synchronized get() {
            val dynamic = minDepthFrames + (jitterEstimateMs / AudioConfig.FRAME_DURATION_MS).toInt()
            return dynamic.coerceIn(minDepthFrames, maxDepthFrames)
        }

    val bufferedCount: Int
        @Synchronized get() = queue.size

    @Synchronized
    fun push(sequence: Int, payload: ByteArray, senderTimestampMs: Long, arrivalTimeMs: Long = System.currentTimeMillis()) {
        val seq = sequence.toLong() and 0xFFFF_FFFFL

        // Update RFC 3550 jitter estimate
        if (lastArrivalMs >= 0L && lastPacketTimestampMs >= 0L) {
            val transitDelta = (arrivalTimeMs - lastArrivalMs) - (senderTimestampMs - lastPacketTimestampMs)
            val d = abs(transitDelta).toDouble().coerceAtMost(200.0)
            jitterEstimateMs += (d - jitterEstimateMs) / 16.0
            currentJitterMs = jitterEstimateMs.toInt()
        }
        lastArrivalMs = arrivalTimeMs
        lastPacketTimestampMs = senderTimestampMs

        if (nextPlaySeq == -1L) {
            nextPlaySeq = seq
        }

        if (seq < nextPlaySeq) {
            staleDropped++
            return
        }
        if (queue.containsKey(seq)) {
            duplicatesDropped++
            return
        }

        queue[seq] = payload

        // Prevent runaway memory or stale latency spikes
        while (queue.size > maxCapacityFrames) {
            val oldest = queue.pollFirstEntry() ?: break
            if (oldest.key >= nextPlaySeq) {
                nextPlaySeq = oldest.key + 1
            }
        }
    }

    @Synchronized
    fun pop(): PopResult {
        if (queue.isEmpty()) {
            isBuffering = true
            return PopResult.Empty
        }

        if (isBuffering) {
            if (queue.size < targetDepthFrames) {
                return PopResult.Buffering
            }
            isBuffering = false
            nextPlaySeq = queue.firstKey()
        }

        val frame = queue.remove(nextPlaySeq)
        return if (frame != null) {
            val playedSeq = nextPlaySeq.toInt()
            nextPlaySeq++
            PopResult.Frame(playedSeq, frame)
        } else {
            val missingSeq = nextPlaySeq.toInt()
            // If next available packet is far ahead, snap forward instead of playing endless PLC
            val firstAvailable = queue.firstKey()
            if (firstAvailable - nextPlaySeq > maxDepthFrames) {
                nextPlaySeq = firstAvailable
                val jumped = queue.remove(nextPlaySeq)!!
                val seqOut = nextPlaySeq.toInt()
                nextPlaySeq++
                PopResult.Frame(seqOut, jumped)
            } else {
                nextPlaySeq++
                missingCount++
                PopResult.Missing(missingSeq)
            }
        }
    }

    @Synchronized
    fun reset() {
        queue.clear()
        nextPlaySeq = -1L
        isBuffering = true
        lastArrivalMs = -1L
        lastPacketTimestampMs = -1L
        jitterEstimateMs = 0.0
        currentJitterMs = 0
    }
}
