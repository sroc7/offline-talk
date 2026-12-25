package com.techierocky.offlinetalk.security

import java.nio.ByteBuffer
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.PublicKey
import java.security.SecureRandom
import java.security.spec.ECGenParameterSpec
import java.security.spec.X509EncodedKeySpec
import java.util.Base64
import java.util.concurrent.atomic.AtomicLong
import javax.crypto.Cipher
import javax.crypto.KeyAgreement
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Cryptographic primitives for local peer-to-peer security:
 * - Ephemeral ECDH (secp256r1 / P-256) key exchange
 * - RFC 5869 HKDF-SHA256 key derivation bound to room PIN & ephemeral nonces
 * - AES-256-GCM authenticated encryption with unique nonces & AAD
 * - Constant-time HMAC-SHA256 PIN proof verification (never sends plaintext PIN)
 */
class EncryptionManager {

    private val secureRandom = SecureRandom()
    private val nonceCounter = AtomicLong(1L)
    private val localNoncePrefix = ByteArray(4).also { secureRandom.nextBytes(it) }

    fun generateEcdhKeyPair(): KeyPair {
        val generator = KeyPairGenerator.getInstance("EC")
        generator.initialize(ECGenParameterSpec("secp256r1"), secureRandom)
        return generator.generateKeyPair()
    }

    fun encodePublicKey(publicKey: PublicKey): String =
        Base64.getEncoder().encodeToString(publicKey.encoded)

    fun decodePublicKey(encodedB64: String): PublicKey {
        val bytes = Base64.getDecoder().decode(encodedB64)
        val spec = X509EncodedKeySpec(bytes)
        return KeyFactory.getInstance("EC").generatePublic(spec)
    }

    fun generateRandomBytes(length: Int): ByteArray =
        ByteArray(length).also { secureRandom.nextBytes(it) }

    fun generateGroupKey(): ByteArray = generateRandomBytes(KEY_BYTES)

    fun computeSharedSecret(localPrivate: java.security.PrivateKey, remotePublic: PublicKey): ByteArray {
        val ka = KeyAgreement.getInstance("ECDH")
        ka.init(localPrivate)
        ka.doPhase(remotePublic, true)
        return ka.generateSecret()
    }

    /**
     * Derives a 256-bit pairwise session key from ECDH shared secret, room PIN,
     * and both participants' fresh random nonces using HKDF-SHA256.
     */
    fun derivePairwiseKey(
        ecdhSecret: ByteArray,
        roomPin: String,
        clientNonce: ByteArray,
        hostNonce: ByteArray,
        roomId: String
    ): ByteArray {
        val salt = sha256(roomPin.trim().toByteArray(Charsets.UTF_8) + clientNonce + hostNonce)
        val info = "OFFLINE_TALK_V1_PAIRWISE:$roomId".toByteArray(Charsets.UTF_8)
        return hkdfSha256(ikm = ecdhSecret, salt = salt, info = info, outputLength = KEY_BYTES)
    }

    /**
     * Computes mutual authentication HMAC proving knowledge of the derived key (and thus the PIN)
     * bound to a role label and handshake nonces.
     */
    fun computeAuthProof(
        pairwiseKey: ByteArray,
        label: String,
        roomId: String,
        clientNonce: ByteArray,
        hostNonce: ByteArray
    ): ByteArray {
        val data = label.toByteArray(Charsets.UTF_8) +
            ":".toByteArray(Charsets.UTF_8) +
            roomId.toByteArray(Charsets.UTF_8) +
            clientNonce + hostNonce
        return hmacSha256(pairwiseKey, data)
    }

    fun verifyAuthProofConstantTime(expected: ByteArray, actual: ByteArray): Boolean {
        if (expected.size != actual.size) return false
        return MessageDigest.isEqual(expected, actual)
    }

    /**
     * Generates a strictly unique 12-byte GCM nonce using a 4-byte random boot prefix
     * and an 8-byte monotonic atomic counter. Never repeats within a session.
     */
    fun nextUniqueNonce(): ByteArray {
        val seq = nonceCounter.getAndIncrement()
        return ByteBuffer.allocate(NONCE_BYTES)
            .put(localNoncePrefix)
            .putLong(seq)
            .array()
    }

    /**
     * Encrypts plaintext with AES-256-GCM. Returns Pair(nonce12, ciphertextWithTag).
     */
    fun encrypt(
        key: ByteArray,
        plaintext: ByteArray,
        aad: ByteArray? = null,
        nonce: ByteArray = nextUniqueNonce()
    ): Pair<ByteArray, ByteArray> {
        require(key.size == KEY_BYTES) { "AES-256 key must be 32 bytes" }
        require(nonce.size == NONCE_BYTES) { "GCM nonce must be 12 bytes" }
        val cipher = Cipher.getInstance(CIPHER_TRANSFORMATION)
        cipher.init(
            Cipher.ENCRYPT_MODE,
            SecretKeySpec(key, "AES"),
            GCMParameterSpec(GCM_TAG_BITS, nonce)
        )
        if (aad != null && aad.isNotEmpty()) {
            cipher.updateAAD(aad)
        }
        val ciphertext = cipher.doFinal(plaintext)
        return nonce to ciphertext
    }

    /**
     * Decrypts AES-256-GCM ciphertext and validates authentication tag + AAD.
     * Throws AEADBadTagException if tampered or wrong key.
     */
    fun decrypt(
        key: ByteArray,
        nonce: ByteArray,
        ciphertext: ByteArray,
        aad: ByteArray? = null
    ): ByteArray {
        require(key.size == KEY_BYTES) { "AES-256 key must be 32 bytes" }
        require(nonce.size == NONCE_BYTES) { "GCM nonce must be 12 bytes" }
        val cipher = Cipher.getInstance(CIPHER_TRANSFORMATION)
        cipher.init(
            Cipher.DECRYPT_MODE,
            SecretKeySpec(key, "AES"),
            GCMParameterSpec(GCM_TAG_BITS, nonce)
        )
        if (aad != null && aad.isNotEmpty()) {
            cipher.updateAAD(aad)
        }
        return cipher.doFinal(ciphertext)
    }

    fun zeroOut(bytes: ByteArray?) {
        bytes?.fill(0)
    }

    private fun sha256(input: ByteArray): ByteArray =
        MessageDigest.getInstance("SHA-256").digest(input)

    private fun hmacSha256(key: ByteArray, data: ByteArray): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(key, "HmacSHA256"))
        return mac.doFinal(data)
    }

    /**
     * RFC 5869 HKDF-Extract + HKDF-Expand using HMAC-SHA256.
     */
    fun hkdfSha256(ikm: ByteArray, salt: ByteArray, info: ByteArray, outputLength: Int): ByteArray {
        val effectiveSalt = if (salt.isEmpty()) ByteArray(32) else salt
        val prk = hmacSha256(effectiveSalt, ikm)
        val result = ByteArray(outputLength)
        var t = ByteArray(0)
        var offset = 0
        var counter = 1
        while (offset < outputLength) {
            val blockInput = t + info + byteArrayOf(counter.toByte())
            t = hmacSha256(prk, blockInput)
            val copyLen = minOf(t.size, outputLength - offset)
            System.arraycopy(t, 0, result, offset, copyLen)
            offset += copyLen
            counter++
        }
        prk.fill(0)
        return result
    }

    companion object {
        const val KEY_BYTES = 32
        const val NONCE_BYTES = 12
        const val GCM_TAG_BITS = 128
        const val GCM_TAG_BYTES = 16
        private const val CIPHER_TRANSFORMATION = "AES/GCM/NoPadding"

        const val CLIENT_PROOF_LABEL = "OFFLINE_TALK_CLIENT_PROOF_V1"
        const val HOST_PROOF_LABEL = "OFFLINE_TALK_HOST_PROOF_V1"
    }
}

/**
 * 64-packet sliding window replay detector keyed by unsigned 32-bit sequence numbers.
 * Rejects duplicate packets and packets older than 64 frames behind the highest seen sequence.
 */
class ReplayWindow {
    private var initialized = false
    private var highestSeq: Long = 0L
    private var windowMask: Long = 0L

    @Synchronized
    fun checkAndMark(sequence: Int): Boolean {
        val seq = sequence.toLong() and 0xFFFF_FFFFL
        if (!initialized) {
            initialized = true
            highestSeq = seq
            windowMask = 1L
            return true
        }
        val diff = seq - highestSeq
        return when {
            diff > 0L -> {
                windowMask = if (diff >= 64L) 1L else (windowMask shl diff.toInt()) or 1L
                highestSeq = seq
                true
            }
            diff == 0L -> false // Exact duplicate of latest packet
            else -> {
                val age = (-diff).toInt()
                if (age >= 64) {
                    false // Too old / stale
                } else {
                    val bit = 1L shl age
                    if ((windowMask and bit) != 0L) {
                        false // Already received
                    } else {
                        windowMask = windowMask or bit
                        true
                    }
                }
            }
        }
    }

    @Synchronized
    fun reset() {
        initialized = false
        highestSeq = 0L
        windowMask = 0L
    }
}
