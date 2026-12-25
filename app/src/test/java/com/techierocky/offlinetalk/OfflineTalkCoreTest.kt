package com.techierocky.offlinetalk

import com.techierocky.offlinetalk.audio.AdaptiveJitterBuffer
import com.techierocky.offlinetalk.audio.AudioConfig
import com.techierocky.offlinetalk.audio.OpusDecoder
import com.techierocky.offlinetalk.audio.OpusEncoder
import com.techierocky.offlinetalk.data.model.ControlMessage
import com.techierocky.offlinetalk.network.EncryptedVoicePacket
import com.techierocky.offlinetalk.network.GroupAudioRouter
import com.techierocky.offlinetalk.network.PacketManager
import com.techierocky.offlinetalk.network.TcpControlTransport
import com.techierocky.offlinetalk.network.UdpAudioTransport
import com.techierocky.offlinetalk.security.EncryptionManager
import com.techierocky.offlinetalk.security.ReplayWindow
import com.techierocky.offlinetalk.security.SessionManager
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.PI
import kotlin.math.sin

class OfflineTalkCoreTest {

    @Test
    fun opusEncodeDecodeAndPlcRoundTrip() {
        val encoder = OpusEncoder(bitrateBps = 20_000, complexity = 5)
        val decoder = OpusDecoder()

        val pcmIn = ShortArray(AudioConfig.FRAME_SAMPLES) { i ->
            (sin(2.0 * PI * 440.0 * i / AudioConfig.SAMPLE_RATE) * 14_000.0).toInt().toShort()
        }

        // Encode 5 consecutive frames so Opus VoIP predictor warms up
        var lastEncoded = ByteArray(0)
        val pcmOut = ShortArray(AudioConfig.FRAME_SAMPLES)
        var decodedSamples = 0
        repeat(5) {
            lastEncoded = encoder.encode(pcmIn, AudioConfig.FRAME_SAMPLES)
            assertTrue("Encoded Opus frame should be non-empty and compressed", lastEncoded.size in 8..200)
            decodedSamples = decoder.decode(lastEncoded, pcmOut, AudioConfig.FRAME_SAMPLES, false)
            assertEquals(AudioConfig.FRAME_SAMPLES, decodedSamples)
        }

        val energy = pcmOut.sumOf { it.toLong() * it.toLong() }
        assertTrue("Decoded audio should contain real signal energy", energy > 1_000_000L)

        // Verify Packet-Loss Concealment generates valid audio samples without crashing
        val plcOut = ShortArray(AudioConfig.FRAME_SAMPLES)
        val plcSamples = decoder.concealLoss(plcOut, AudioConfig.FRAME_SAMPLES)
        assertEquals(AudioConfig.FRAME_SAMPLES, plcSamples)
    }

    @Test
    fun adaptiveJitterBufferOrdersDropsDuplicatesAndSignalsLoss() {
        val jitter = AdaptiveJitterBuffer(minDepthFrames = 2, maxDepthFrames = 6)

        jitter.push(sequence = 10, payload = byteArrayOf(10), senderTimestampMs = 1000L, arrivalTimeMs = 1000L)
        jitter.push(sequence = 12, payload = byteArrayOf(12), senderTimestampMs = 1040L, arrivalTimeMs = 1040L)
        // Duplicate of seq 10 must be dropped
        jitter.push(sequence = 10, payload = byteArrayOf(99), senderTimestampMs = 1000L, arrivalTimeMs = 1045L)
        assertEquals(1L, jitter.duplicatesDropped)

        val first = jitter.pop()
        assertTrue(first is AdaptiveJitterBuffer.PopResult.Frame && first.sequence == 10)

        val second = jitter.pop()
        assertTrue("Missing seq 11 must trigger PLC", second is AdaptiveJitterBuffer.PopResult.Missing && second.expectedSequence == 11)

        val third = jitter.pop()
        assertTrue(third is AdaptiveJitterBuffer.PopResult.Frame && third.sequence == 12)
    }

    @Test
    fun ecdhPinHandshakeAndAesGcmRejectsWrongPinAndTampering() {
        val crypto = EncryptionManager()
        val hostPair = crypto.generateEcdhKeyPair()
        val clientPair = crypto.generateEcdhKeyPair()
        val hostNonce = crypto.generateRandomBytes(16)
        val clientNonce = crypto.generateRandomBytes(16)
        val roomId = "ROOM42"

        val hostKey = crypto.derivePairwiseKey(
            crypto.computeSharedSecret(hostPair.private, clientPair.public),
            "123456", clientNonce, hostNonce, roomId
        )
        val clientKey = crypto.derivePairwiseKey(
            crypto.computeSharedSecret(clientPair.private, hostPair.public),
            "123456", clientNonce, hostNonce, roomId
        )
        val wrongPinKey = crypto.derivePairwiseKey(
            crypto.computeSharedSecret(clientPair.private, hostPair.public),
            "654321", clientNonce, hostNonce, roomId
        )

        assertArrayEquals(hostKey, clientKey)

        val expectedProof = crypto.computeAuthProof(hostKey, EncryptionManager.CLIENT_PROOF_LABEL, roomId, clientNonce, hostNonce)
        val clientProof = crypto.computeAuthProof(clientKey, EncryptionManager.CLIENT_PROOF_LABEL, roomId, clientNonce, hostNonce)
        val wrongProof = crypto.computeAuthProof(wrongPinKey, EncryptionManager.CLIENT_PROOF_LABEL, roomId, clientNonce, hostNonce)

        assertTrue(crypto.verifyAuthProofConstantTime(expectedProof, clientProof))
        assertFalse("Wrong PIN proof must be rejected", crypto.verifyAuthProofConstantTime(expectedProof, wrongProof))

        // Encrypt & verify AAD protection
        val aad = PacketManager.buildAad(1, PacketManager.FLAG_WIFI_DIRECT, 2, 77, 123456L)
        val plaintext = "opus-frame-bytes".toByteArray()
        val (nonce, ct) = crypto.encrypt(hostKey, plaintext, aad)
        assertArrayEquals(plaintext, crypto.decrypt(clientKey, nonce, ct, aad))

        val tamperedAad = PacketManager.buildAad(1, PacketManager.FLAG_WIFI_DIRECT, 3, 77, 123456L)
        val tamperedSucceeded = runCatching { crypto.decrypt(clientKey, nonce, ct, tamperedAad) }.isSuccess
        assertFalse("Tampered header AAD must fail GCM verification", tamperedSucceeded)
    }

    @Test
    fun replayWindowAcceptsOutOfOrderAndRejectsDuplicatesAndStale() {
        val window = ReplayWindow()
        assertTrue(window.checkAndMark(10))
        assertTrue(window.checkAndMark(12))
        assertTrue(window.checkAndMark(11)) // Slightly out-of-order is fine
        assertFalse(window.checkAndMark(11)) // Duplicate rejected
        assertFalse(window.checkAndMark(10)) // Duplicate rejected
        assertTrue(window.checkAndMark(100))
        assertFalse(window.checkAndMark(20)) // Older than 64-packet window rejected
    }

    @Test
    fun packetManagerRoundTripAndBoundsValidation() {
        val session = SessionManager()
        session.startHostSession("ABC123", "998877", "host-id")
        val opusSample = ByteArray(48) { (it * 3).toByte() }
        val aad = PacketManager.buildAad(1, PacketManager.FLAG_WIFI_DIRECT, 5, 42, 99999L)
        val (nonce, ct) = session.encryptVoiceFrame(opusSample, aad)!!

        val wire = EncryptedVoicePacket(
            flags = PacketManager.FLAG_WIFI_DIRECT,
            senderTag = 5,
            sequence = 42,
            timestampMs = 99999L,
            nonce = nonce,
            ciphertext = ct
        ).toBytes()

        val parsed = PacketManager.parse(wire)
        assertNotNull(parsed)
        assertEquals(5, parsed!!.senderTag)
        assertEquals(42, parsed.sequence)
        assertArrayEquals(opusSample, session.decryptVoiceFrame(parsed.nonce, parsed.ciphertext, parsed.headerAad()))

        // Too-short / corrupted packets rejected cleanly
        assertNull(PacketManager.parse(ByteArray(5)))
        val badVersion = wire.copyOf().apply { this[0] = 99 }
        assertNull(PacketManager.parse(badVersion))
    }

    @Test
    fun groupAudioRouterEnforcesSingleSpeakerAndExcludesSender() {
        val router = GroupAudioRouter(maxContinuousTalkMs = 10_000L, idleReleaseMs = 2_000L)
        router.registerTarget(GroupAudioRouter.RouteTarget("host", 1))
        router.registerTarget(GroupAudioRouter.RouteTarget("alice", 2))
        router.registerTarget(GroupAudioRouter.RouteTarget("bob", 3))

        assertTrue(router.requestFloor("alice", "Alice", nowMs = 1000L))
        assertFalse("Bob must be denied while Alice holds the channel", router.requestFloor("bob", "Bob", nowMs = 1200L))

        // Packets from Bob must NOT be forwarded
        assertTrue(router.resolveForwardTargets("bob", nowMs = 1300L).isEmpty())

        // Packets from Alice forward ONLY to host and bob (never echoed back to alice)
        val targets = router.resolveForwardTargets("alice", nowMs = 1400L).map { it.deviceId }.toSet()
        assertEquals(setOf("host", "bob"), targets)

        // After Alice releases, Bob can take the floor
        assertTrue(router.releaseFloor("alice"))
        assertTrue(router.requestFloor("bob", "Bob", nowMs = 1500L))

        // Disconnecting active speaker frees the floor automatically
        assertTrue(router.removeTarget("bob"))
        assertNull(router.activeFloor)
    }

    @Test
    fun pinRateLimitingLocksOutAfterRepeatedFailures() {
        val session = SessionManager()
        session.startHostSession("ROOM1", "112233", "host")
        assertFalse(session.isPinRateLimited("attacker"))
        repeat(SessionManager.MAX_FAILED_PIN_ATTEMPTS) {
            session.recordPinFailure("attacker")
        }
        assertTrue(session.isPinRateLimited("attacker"))
        session.recordPinSuccess("attacker")
        assertFalse(session.isPinRateLimited("attacker"))
    }

    @Test
    fun tcpControlChannelAndUdpAudioLoopbackIntegration() {
        val crypto = EncryptionManager()
        val serverTransport = TcpControlTransport(crypto)
        val clientTransport = TcpControlTransport(crypto)

        val receivedControl = AtomicReference<ControlMessage?>(null)
        val ctrlLatch = CountDownLatch(1)
        val serverPort = 47678

        assertTrue(serverTransport.startServer(
            port = serverPort,
            onClientConnected = { ch, _ ->
                ch.enableEncryption(ByteArray(32) { 7 })
                receivedControl.set(ch.readNext())
                ctrlLatch.countDown()
                ch.close()
            },
            onError = {}
        ))

        try {
            val clientCh = clientTransport.connectToHost("127.0.0.1", serverPort, 3000)
            clientCh.enableEncryption(ByteArray(32) { 7 })
            assertTrue(clientCh.send(ControlMessage.FloorRequest("dev-1", 1234L)))
            assertTrue("Server should receive encrypted control message", ctrlLatch.await(3, TimeUnit.SECONDS))
            val msg = receivedControl.get()
            assertTrue(msg is ControlMessage.FloorRequest && msg.deviceId == "dev-1")
            clientCh.close()
        } finally {
            serverTransport.stopServer()
            clientTransport.closeClient()
        }

        // UDP local packet loopback
        val udpLatch = CountDownLatch(1)
        val receivedBytes = AtomicReference<ByteArray?>(null)
        val receiver = UdpAudioTransport(
            onPacketReceived = { data, len, _, _ ->
                receivedBytes.set(data.copyOf(len))
                udpLatch.countDown()
            },
            onError = {}
        )
        val sender = UdpAudioTransport(onPacketReceived = { _, _, _, _ -> }, onError = {})
        try {
            val rxPort = receiver.start(0)
            val txPort = sender.start(0)
            assertTrue(rxPort > 0 && txPort > 0)
            val payload = ByteArray(64) { it.toByte() }
            assertTrue(sender.send(payload, InetAddress.getByName("127.0.0.1"), rxPort))
            assertTrue("UDP receiver should receive local packet", udpLatch.await(3, TimeUnit.SECONDS))
            assertArrayEquals(payload, receivedBytes.get())
        } finally {
            receiver.stop()
            sender.stop()
        }
    }

    @Test
    fun systemStatusMonitorInitializesWithoutNullPointerException() {
        val fakeContext = object : android.content.ContextWrapper(null) {
            override fun getPackageName(): String = "com.techierocky.offlinetalk"
            override fun getApplicationContext(): android.content.Context = this
            override fun getSystemService(name: String): Any? = null
            override fun getPackageManager(): android.content.pm.PackageManager? = null
            override fun registerReceiver(
                receiver: android.content.BroadcastReceiver?,
                filter: android.content.IntentFilter?
            ): android.content.Intent? = null
            override fun registerReceiver(
                receiver: android.content.BroadcastReceiver?,
                filter: android.content.IntentFilter?,
                flags: Int
            ): android.content.Intent? = null
            override fun checkPermission(permission: String, pid: Int, uid: Int): Int =
                android.content.pm.PackageManager.PERMISSION_DENIED
        }
        val monitor = com.techierocky.offlinetalk.utils.SystemStatusMonitor(fakeContext)
        monitor.refresh()
        assertFalse(monitor.hardwareStatus.value.isInPhoneCall)
    }
}
