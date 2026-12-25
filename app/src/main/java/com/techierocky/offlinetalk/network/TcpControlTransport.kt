package com.techierocky.offlinetalk.network

import android.util.Log
import com.techierocky.offlinetalk.data.model.ControlMessage
import com.techierocky.offlinetalk.security.EncryptionManager
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Framed JSON transport helper over any bidirectional stream (TCP Socket or BT RFCOMM).
 * Supports plaintext frames strictly during the ECDH+PIN handshake, then switches to
 * AES-256-GCM authenticated encrypted frames for all room control messages.
 */
class ControlChannel(
    val id: String,
    private val input: DataInputStream,
    private val output: DataOutputStream,
    private val crypto: EncryptionManager,
    val remoteAddress: InetAddress? = null,
    private val onClose: () -> Unit
) {
    private val json = Json {
        ignoreUnknownKeys = true
        classDiscriminator = "type"
    }
    private val sendLock = Any()
    private val closed = AtomicBoolean(false)

    @Volatile
    private var sessionKey: ByteArray? = null

    fun enableEncryption(pairwiseKey: ByteArray) {
        sessionKey = pairwiseKey.copyOf()
    }

    fun send(message: ControlMessage): Boolean {
        if (closed.get()) return false
        return try {
            val plaintext = json.encodeToString(message).toByteArray(Charsets.UTF_8)
            val key = sessionKey
            val payload = if (key != null) {
                val (nonce, ciphertext) = crypto.encrypt(key, plaintext)
                byteArrayOf(FRAME_ENCRYPTED) + nonce + ciphertext
            } else {
                byteArrayOf(FRAME_HANDSHAKE) + plaintext
            }
            synchronized(sendLock) {
                if (closed.get()) return false
                output.writeInt(payload.size)
                output.write(payload)
                output.flush()
            }
            true
        } catch (t: Throwable) {
            Log.w(TAG, "Control send failed on $id: ${t.message}")
            close()
            false
        }
    }

    fun readNext(): ControlMessage? {
        if (closed.get()) return null
        return try {
            val length = input.readInt()
            if (length <= 1 || length > NetworkPorts.MAX_CONTROL_FRAME_BYTES) {
                throw IllegalStateException("Invalid control frame size: $length")
            }
            val raw = ByteArray(length)
            input.readFully(raw)
            val frameType = raw[0]
            val body = raw.copyOfRange(1, raw.size)
            val plaintext = when (frameType) {
                FRAME_ENCRYPTED -> {
                    val key = sessionKey ?: throw SecurityException("Received encrypted frame before handshake")
                    if (body.size < EncryptionManager.NONCE_BYTES + EncryptionManager.GCM_TAG_BYTES) {
                        throw SecurityException("Encrypted frame too short")
                    }
                    val nonce = body.copyOfRange(0, EncryptionManager.NONCE_BYTES)
                    val ciphertext = body.copyOfRange(EncryptionManager.NONCE_BYTES, body.size)
                    crypto.decrypt(key, nonce, ciphertext)
                }
                FRAME_HANDSHAKE -> {
                    if (sessionKey != null) {
                        // Reject plaintext downgrade attacks after authentication!
                        throw SecurityException("Plaintext control frame rejected on encrypted channel")
                    }
                    body
                }
                else -> throw IllegalStateException("Unknown control frame type: $frameType")
            }
            json.decodeFromString<ControlMessage>(String(plaintext, Charsets.UTF_8))
        } catch (_: Throwable) {
            close()
            null
        }
    }

    fun isClosed(): Boolean = closed.get()

    fun close() {
        if (closed.compareAndSet(false, true)) {
            crypto.zeroOut(sessionKey)
            sessionKey = null
            runCatching { input.close() }
            runCatching { output.close() }
            onClose()
        }
    }

    companion object {
        private const val TAG = "ControlChannel"
        private const val FRAME_HANDSHAKE: Byte = 0x10
        private const val FRAME_ENCRYPTED: Byte = 0x11
    }
}

/**
 * Local TCP control transport for Wi-Fi Direct Host (ServerSocket) and Member (Socket).
 */
class TcpControlTransport(private val crypto: EncryptionManager) {

    private var serverSocket: ServerSocket? = null
    private var acceptThread: Thread? = null
    private var clientSocket: Socket? = null
    private val hostSockets = ConcurrentHashMap<String, Socket>()
    private val isHostRunning = AtomicBoolean(false)

    fun startServer(
        port: Int = NetworkPorts.TCP_CONTROL_PORT,
        onClientConnected: (ControlChannel, Socket) -> Unit,
        onError: (String) -> Unit
    ): Boolean {
        stopServer()
        return try {
            val server = ServerSocket().apply {
                reuseAddress = true
                bind(InetSocketAddress("0.0.0.0", port))
            }
            serverSocket = server
            isHostRunning.set(true)
            acceptThread = Thread({
                while (isHostRunning.get() && !server.isClosed) {
                    try {
                        val socket = server.accept().apply {
                            tcpNoDelay = true
                            keepAlive = true
                            soTimeout = (NetworkPorts.HEARTBEAT_TIMEOUT_MS + 5_000L).toInt()
                        }
                        val channelId = "${socket.inetAddress.hostAddress}:${socket.port}"
                        hostSockets[channelId] = socket
                        val channel = ControlChannel(
                            id = channelId,
                            input = DataInputStream(BufferedInputStream(socket.getInputStream())),
                            output = DataOutputStream(BufferedOutputStream(socket.getOutputStream())),
                            crypto = crypto,
                            remoteAddress = socket.inetAddress,
                            onClose = {
                                hostSockets.remove(channelId)
                                runCatching { socket.close() }
                            }
                        )
                        onClientConnected(channel, socket)
                    } catch (_: SocketException) {
                        break
                    } catch (t: Throwable) {
                        if (isHostRunning.get()) {
                            Log.w(TAG, "TCP accept error", t)
                        }
                    }
                }
            }, "OfflineTalk-TcpServer").apply {
                isDaemon = true
                start()
            }
            true
        } catch (t: Throwable) {
            onError("Failed to start local control server: ${t.message ?: "port unavailable"}")
            false
        }
    }

    fun connectToHost(
        hostIp: String,
        port: Int = NetworkPorts.TCP_CONTROL_PORT,
        timeoutMs: Int = NetworkPorts.CONNECT_TIMEOUT_MS
    ): ControlChannel {
        closeClient()
        val socket = Socket()
        socket.connect(InetSocketAddress(hostIp, port), timeoutMs)
        socket.tcpNoDelay = true
        socket.keepAlive = true
        socket.soTimeout = (NetworkPorts.HEARTBEAT_TIMEOUT_MS + 5_000L).toInt()
        clientSocket = socket
        return ControlChannel(
            id = "host:$hostIp:$port",
            input = DataInputStream(BufferedInputStream(socket.getInputStream())),
            output = DataOutputStream(BufferedOutputStream(socket.getOutputStream())),
            crypto = crypto,
            remoteAddress = socket.inetAddress,
            onClose = {
                runCatching { socket.close() }
                if (clientSocket == socket) clientSocket = null
            }
        )
    }

    fun stopServer() {
        isHostRunning.set(false)
        runCatching { serverSocket?.close() }
        serverSocket = null
        hostSockets.values.forEach { runCatching { it.close() } }
        hostSockets.clear()
        acceptThread?.let { t ->
            if (Thread.currentThread() != t) {
                runCatching { t.join(250) }
            }
        }
        acceptThread = null
    }

    fun closeClient() {
        runCatching { clientSocket?.close() }
        clientSocket = null
    }

    companion object {
        private const val TAG = "OfflineTalkTcp"
    }
}
