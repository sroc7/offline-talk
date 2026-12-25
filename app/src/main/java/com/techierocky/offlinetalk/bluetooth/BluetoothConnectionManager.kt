package com.techierocky.offlinetalk.bluetooth

import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothServerSocket
import android.bluetooth.BluetoothSocket
import android.content.Context
import android.util.Log
import com.techierocky.offlinetalk.data.model.ControlMessage
import com.techierocky.offlinetalk.network.NetworkPorts
import com.techierocky.offlinetalk.security.EncryptionManager
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Bluetooth Classic RFCOMM fallback voice & control transport.
 *
 * Used strictly when Wi-Fi Direct is unavailable or user selects fallback mode.
 * Clearly capped at 4 total devices (1 host + 3 RFCOMM peers) for link stability.
 * Multiplexes length-prefixed frames over each RFCOMM stream:
 *   0x10 = handshake control JSON (pre-auth only)
 *   0x11 = AES-256-GCM encrypted control JSON
 *   0x20 = encrypted Opus voice frame
 */
class BluetoothConnectionManager(
    private val context: Context,
    private val crypto: EncryptionManager
) {
    private val json = Json {
        ignoreUnknownKeys = true
        classDiscriminator = "type"
    }
    private val btManager = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
    private var serverSocket: BluetoothServerSocket? = null
    private var acceptThread: Thread? = null
    private val isHosting = AtomicBoolean(false)
    private val socketsByPeerId = ConcurrentHashMap<String, RfcommPeerConnection>()
    private var clientConnection: RfcommPeerConnection? = null

    class RfcommPeerConnection(
        val id: String,
        val socket: BluetoothSocket,
        private val crypto: EncryptionManager,
        private val json: Json,
        private val onClose: () -> Unit
    ) {
        private val input = DataInputStream(BufferedInputStream(socket.inputStream))
        private val output = DataOutputStream(BufferedOutputStream(socket.outputStream))
        private val writeLock = Any()
        private val closed = AtomicBoolean(false)

        @Volatile
        private var sessionKey: ByteArray? = null

        fun enableEncryption(key: ByteArray) {
            sessionKey = key.copyOf()
        }

        fun sendControl(message: ControlMessage): Boolean {
            if (closed.get()) return false
            return try {
                val plain = json.encodeToString(message).toByteArray(Charsets.UTF_8)
                val key = sessionKey
                val (type, body) = if (key != null) {
                    val (nonce, ct) = crypto.encrypt(key, plain)
                    FRAME_CTRL_ENCRYPTED to (nonce + ct)
                } else {
                    FRAME_CTRL_HANDSHAKE to plain
                }
                writeFrame(type, body)
            } catch (t: Throwable) {
                Log.w(TAG, "RFCOMM control send failed: ${t.message}")
                close()
                false
            }
        }

        fun sendAudio(encryptedPacketBytes: ByteArray): Boolean {
            if (closed.get()) return false
            return writeFrame(FRAME_AUDIO, encryptedPacketBytes)
        }

        private fun writeFrame(type: Byte, body: ByteArray): Boolean {
            return try {
                synchronized(writeLock) {
                    if (closed.get()) return false
                    output.writeByte(type.toInt())
                    output.writeInt(body.size)
                    output.write(body)
                    output.flush()
                }
                true
            } catch (_: Throwable) {
                close()
                false
            }
        }

        fun readLoop(
            onControl: (ControlMessage) -> Unit,
            onAudio: (ByteArray) -> Unit
        ) {
            try {
                while (!closed.get() && socket.isConnected) {
                    val type = input.readByte()
                    val length = input.readInt()
                    if (length <= 0 || length > NetworkPorts.MAX_CONTROL_FRAME_BYTES) {
                        throw IOException("Invalid RFCOMM frame length: $length")
                    }
                    val body = ByteArray(length)
                    input.readFully(body)
                    when (type) {
                        FRAME_CTRL_HANDSHAKE -> {
                            if (sessionKey != null) {
                                throw SecurityException("Rejected plaintext control frame after handshake")
                            }
                            val msg = json.decodeFromString<ControlMessage>(String(body, Charsets.UTF_8))
                            onControl(msg)
                        }
                        FRAME_CTRL_ENCRYPTED -> {
                            val key = sessionKey ?: throw SecurityException("Encrypted frame before auth")
                            if (body.size < EncryptionManager.NONCE_BYTES + EncryptionManager.GCM_TAG_BYTES) {
                                throw SecurityException("Short encrypted control frame")
                            }
                            val nonce = body.copyOfRange(0, EncryptionManager.NONCE_BYTES)
                            val ct = body.copyOfRange(EncryptionManager.NONCE_BYTES, body.size)
                            val plain = crypto.decrypt(key, nonce, ct)
                            val msg = json.decodeFromString<ControlMessage>(String(plain, Charsets.UTF_8))
                            onControl(msg)
                        }
                        FRAME_AUDIO -> {
                            onAudio(body)
                        }
                    }
                }
            } catch (_: Throwable) {
                // Normal disconnect or error handled in finally
            } finally {
                close()
            }
        }

        fun close() {
            if (closed.compareAndSet(false, true)) {
                crypto.zeroOut(sessionKey)
                sessionKey = null
                runCatching { input.close() }
                runCatching { output.close() }
                runCatching { socket.close() }
                onClose()
            }
        }
    }

    @SuppressLint("MissingPermission")
    fun startHostServer(
        onClientAccepted: (RfcommPeerConnection) -> Unit,
        onError: (String) -> Unit
    ): Boolean {
        stopHostServer()
        val adapter = btManager?.adapter
        if (adapter == null || !adapter.isEnabled) {
            onError("Bluetooth is disabled. Enable Bluetooth for RFCOMM fallback.")
            return false
        }

        return try {
            val server = adapter.listenUsingRfcommWithServiceRecord(
                BleConstants.RFCOMM_SERVICE_NAME,
                BleConstants.RFCOMM_SERVICE_UUID
            )
            serverSocket = server
            isHosting.set(true)

            acceptThread = Thread({
                while (isHosting.get()) {
                    try {
                        val socket = server.accept()
                        if (socketsByPeerId.size >= BleConstants.MAX_BT_FALLBACK_CLIENTS) {
                            runCatching { socket.close() }
                            continue
                        }
                        val peerId = socket.remoteDevice.address
                        val conn = RfcommPeerConnection(
                            id = peerId,
                            socket = socket,
                            crypto = crypto,
                            json = json,
                            onClose = { socketsByPeerId.remove(peerId) }
                        )
                        socketsByPeerId[peerId] = conn
                        onClientAccepted(conn)
                    } catch (_: IOException) {
                        break
                    } catch (t: Throwable) {
                        if (isHosting.get()) Log.w(TAG, "RFCOMM accept error", t)
                    }
                }
            }, "OfflineTalk-RfcommHost").apply {
                isDaemon = true
                start()
            }
            true
        } catch (t: Throwable) {
            onError("Unable to start Bluetooth fallback host: ${t.message ?: "error"}")
            false
        }
    }

    @SuppressLint("MissingPermission")
    fun connectToHost(btAddress: String): RfcommPeerConnection {
        closeClient()
        val adapter = btManager?.adapter
            ?: throw IllegalStateException("Bluetooth adapter is unavailable.")
        if (!adapter.isEnabled) {
            throw IllegalStateException("Bluetooth is turned off.")
        }
        val device = adapter.getRemoteDevice(btAddress)
        runCatching { adapter.cancelDiscovery() }
        val socket = device.createRfcommSocketToServiceRecord(BleConstants.RFCOMM_SERVICE_UUID)
        socket.connect()
        val conn = RfcommPeerConnection(
            id = btAddress,
            socket = socket,
            crypto = crypto,
            json = json,
            onClose = { clientConnection = null }
        )
        clientConnection = conn
        return conn
    }

    @SuppressLint("MissingPermission")
    fun getLocalBluetoothAddress(): String =
        runCatching { btManager?.adapter?.address.orEmpty() }.getOrDefault("")

    fun stopHostServer() {
        isHosting.set(false)
        runCatching { serverSocket?.close() }
        serverSocket = null
        socketsByPeerId.values.forEach { it.close() }
        socketsByPeerId.clear()
        acceptThread?.let { t ->
            if (Thread.currentThread() != t) {
                runCatching { t.join(250) }
            }
        }
        acceptThread = null
    }

    fun closeClient() {
        clientConnection?.close()
        clientConnection = null
    }

    fun closeAll() {
        stopHostServer()
        closeClient()
    }

    companion object {
        private const val TAG = "OfflineTalkRfcomm"
        private const val FRAME_CTRL_HANDSHAKE: Byte = 0x10
        private const val FRAME_CTRL_ENCRYPTED: Byte = 0x11
        private const val FRAME_AUDIO: Byte = 0x20
    }
}
