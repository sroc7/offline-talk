package com.techierocky.offlinetalk.network

import android.util.Log
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.SocketException
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Local UDP voice transport for Wi-Fi Direct peer-to-peer rooms.
 * Never opens outbound internet connections; only transmits to local P2P group peers.
 */
class UdpAudioTransport(
    private val onPacketReceived: (data: ByteArray, length: Int, senderAddress: InetAddress, senderPort: Int) -> Unit,
    private val onError: (String) -> Unit
) {
    private val isRunning = AtomicBoolean(false)
    private var socket: DatagramSocket? = null
    private var receiveThread: Thread? = null

    val localPort: Int
        get() = socket?.localPort ?: 0

    fun start(preferredPort: Int = NetworkPorts.UDP_AUDIO_PORT): Int {
        if (isRunning.get()) return localPort

        val boundSocket = try {
            DatagramSocket(null).apply {
                reuseAddress = true
                trafficClass = 0xB8 // DSCP EF (Expedited Forwarding) hint for low-latency voice
                receiveBufferSize = 128 * 1024
                sendBufferSize = 128 * 1024
                bind(InetSocketAddress("0.0.0.0", preferredPort))
            }
        } catch (_: SocketException) {
            // Fall back to an ephemeral local port if preferred port is occupied
            try {
                DatagramSocket(null).apply {
                    reuseAddress = true
                    trafficClass = 0xB8
                    bind(InetSocketAddress("0.0.0.0", 0))
                }
            } catch (t: Throwable) {
                onError("Unable to open local audio socket: ${t.message ?: "unknown error"}")
                return -1
            }
        }

        socket = boundSocket
        isRunning.set(true)

        receiveThread = Thread({
            val recvBuf = ByteArray(EncryptedVoicePacket.MAX_PACKET_SIZE + 64)
            while (isRunning.get() && !boundSocket.isClosed) {
                try {
                    val datagram = DatagramPacket(recvBuf, recvBuf.size)
                    boundSocket.receive(datagram)
                    if (datagram.length > 0 && isRunning.get()) {
                        val copy = datagram.data.copyOfRange(datagram.offset, datagram.offset + datagram.length)
                        onPacketReceived(copy, copy.size, datagram.address, datagram.port)
                    }
                } catch (_: SocketException) {
                    if (isRunning.get()) {
                        Log.w(TAG, "UDP socket closed unexpectedly")
                    }
                    break
                } catch (t: Throwable) {
                    if (isRunning.get()) {
                        Log.w(TAG, "UDP receive error", t)
                    }
                }
            }
        }, "OfflineTalk-UdpReceiver").apply {
            isDaemon = true
            start()
        }

        return boundSocket.localPort
    }

    fun send(bytes: ByteArray, address: InetAddress, port: Int): Boolean {
        val activeSocket = socket ?: return false
        if (!isRunning.get() || activeSocket.isClosed || port <= 0) return false
        return try {
            val packet = DatagramPacket(bytes, bytes.size, address, port)
            activeSocket.send(packet)
            true
        } catch (t: Throwable) {
            Log.w(TAG, "UDP send failed to $address:$port", t)
            false
        }
    }

    fun stop() {
        isRunning.set(false)
        runCatching { socket?.close() }
        socket = null
        receiveThread?.let { t ->
            if (Thread.currentThread() != t) {
                runCatching { t.join(250) }
            }
        }
        receiveThread = null
    }

    companion object {
        private const val TAG = "OfflineTalkUdp"
    }
}
