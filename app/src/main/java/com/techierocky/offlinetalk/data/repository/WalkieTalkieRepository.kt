package com.techierocky.offlinetalk.data.repository

import android.content.Context
import android.util.Log
import com.techierocky.offlinetalk.audio.AudioPlayer
import com.techierocky.offlinetalk.audio.AudioRecorder
import com.techierocky.offlinetalk.audio.SoundEffectsManager
import com.techierocky.offlinetalk.bluetooth.BleConstants
import com.techierocky.offlinetalk.bluetooth.BluetoothAdvertiser
import com.techierocky.offlinetalk.bluetooth.BluetoothConnectionManager
import com.techierocky.offlinetalk.bluetooth.BluetoothScanner
import com.techierocky.offlinetalk.data.local.SettingsDataStore
import com.techierocky.offlinetalk.data.model.ActiveRoomState
import com.techierocky.offlinetalk.data.model.AppSettings
import com.techierocky.offlinetalk.data.model.AudioQualityPreset
import com.techierocky.offlinetalk.data.model.AudioStats
import com.techierocky.offlinetalk.data.model.ConnectionState
import com.techierocky.offlinetalk.data.model.ControlMessage
import com.techierocky.offlinetalk.data.model.DiscoveredRoom
import com.techierocky.offlinetalk.data.model.FloorState
import com.techierocky.offlinetalk.data.model.Participant
import com.techierocky.offlinetalk.data.model.RecentRoom
import com.techierocky.offlinetalk.data.model.ThemeMode
import com.techierocky.offlinetalk.data.model.TransportPreference
import com.techierocky.offlinetalk.data.model.TransportType
import com.techierocky.offlinetalk.data.model.UserMessage
import com.techierocky.offlinetalk.data.model.WirelessHardwareStatus
import com.techierocky.offlinetalk.network.ControlChannel
import com.techierocky.offlinetalk.network.EncryptedVoicePacket
import com.techierocky.offlinetalk.network.GroupAudioRouter
import com.techierocky.offlinetalk.network.NetworkPorts
import com.techierocky.offlinetalk.network.PacketManager
import com.techierocky.offlinetalk.network.TcpControlTransport
import com.techierocky.offlinetalk.network.UdpAudioTransport
import com.techierocky.offlinetalk.security.EncryptionManager
import com.techierocky.offlinetalk.security.SessionManager
import com.techierocky.offlinetalk.service.WalkieTalkieService
import com.techierocky.offlinetalk.utils.NetworkUtils
import com.techierocky.offlinetalk.utils.PermissionHelper
import com.techierocky.offlinetalk.utils.SystemStatusMonitor
import com.techierocky.offlinetalk.wifi.WifiGroupManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.net.InetAddress
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * Central offline walkie-talkie engine coordinating:
 * - Bluetooth LE discovery & GATT room metadata exchange
 * - Wi-Fi Direct group creation/joining + local TCP control + UDP Opus voice
 * - Bluetooth Classic RFCOMM voice fallback (capped at 4 devices)
 * - Mutual ECDH + PIN authentication & AES-256-GCM voice/control encryption
 * - Host-controlled Push-to-Talk floor token & group packet forwarding
 * - Real-time AudioRecord/OpusEncoder & AudioTrack/OpusDecoder with PLC
 * - Heartbeat, disconnect detection, reconnection, and foreground service lifecycle
 */
class WalkieTalkieRepository(private val context: Context) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    val settingsStore = SettingsDataStore(context)
    private val crypto = EncryptionManager()
    private val sessionManager = SessionManager(crypto)
    private val groupRouter = GroupAudioRouter()
    private val tcpTransport = TcpControlTransport(crypto)
    private val btClassic = BluetoothConnectionManager(context, crypto)
    private val soundEffects = SoundEffectsManager(context)
    private val systemMonitor = SystemStatusMonitor(context)

    private val bleAdvertiser = BluetoothAdvertiser(context) { msg -> postMessage(msg, isError = false) }
    private val bleScanner = BluetoothScanner(context) { msg -> postMessage(msg, isError = true) }
    private val wifiGroupManager = WifiGroupManager(context) { msg -> postMessage(msg, isError = false) }

    private val _settings = MutableStateFlow(AppSettings())
    val settings: StateFlow<AppSettings> = _settings.asStateFlow()

    val recentRooms = settingsStore.recentRoomsFlow
    val hardwareStatus: StateFlow<WirelessHardwareStatus> = systemMonitor.hardwareStatus
    val discoveredRooms: StateFlow<List<DiscoveredRoom>> = bleScanner.discoveredRooms

    private val _roomState = MutableStateFlow(ActiveRoomState())
    val roomState: StateFlow<ActiveRoomState> = _roomState.asStateFlow()

    private val _userMessages = MutableSharedFlow<UserMessage>(extraBufferCapacity = 16)
    val userMessages: SharedFlow<UserMessage> = _userMessages.asSharedFlow()

    private val _isScanning = MutableStateFlow(false)
    val isScanning: StateFlow<Boolean> = _isScanning.asStateFlow()

    private val hostTcpClients = ConcurrentHashMap<String, ControlChannel>()
    private val hostRfcommClients = ConcurrentHashMap<String, BluetoothConnectionManager.RfcommPeerConnection>()
    private val participantMap = ConcurrentHashMap<String, Participant>()

    private var memberTcpChannel: ControlChannel? = null
    private var memberRfcommConn: BluetoothConnectionManager.RfcommPeerConnection? = null
    private var hostUdpAddress: InetAddress? = null
    private var hostUdpPort: Int = NetworkPorts.UDP_AUDIO_PORT

    private var heartbeatJob: Job? = null
    private var floorWatchdogJob: Job? = null
    private var reconnectJob: Job? = null
    private val pttPressed = AtomicBoolean(false)
    private val pingCounter = AtomicLong(1L)
    private var lastJoinedRoom: DiscoveredRoom? = null
    private var lastJoinedPin: String = ""
    private var packetsSent = AtomicLong(0L)
    private var packetsReceived = AtomicLong(0L)
    private var duplicateDrops = AtomicLong(0L)

    private val udpTransport = UdpAudioTransport(
        onPacketReceived = { data, len, addr, port -> handleIncomingVoicePacket(data, len, addr, port) },
        onError = { err -> postMessage(err, isError = true) }
    )

    private val audioRecorder = AudioRecorder(
        onEncodedFrame = { seq, opusBytes, ts -> sendOutgoingVoiceFrame(seq, opusBytes, ts) },
        onMicLevel = { level ->
            _roomState.update { it.copy(audioStats = it.audioStats.copy(micLevel = level)) }
        },
        onError = { err ->
            postMessage(err, isError = true)
            stopTalking()
        }
    )

    private val audioPlayer = AudioPlayer(
        context = context,
        onStatsUpdate = { jitterMs, lost, dups ->
            _roomState.update {
                it.copy(
                    audioStats = it.audioStats.copy(
                        jitterMs = jitterMs,
                        packetsLost = lost,
                        duplicatePacketsDropped = dups + duplicateDrops.get()
                    )
                )
            }
        },
        onError = { err -> postMessage(err, isError = true) }
    )

    init {
        scope.launch {
            settingsStore.ensureDeviceIdentity()
            settingsStore.settingsFlow.collect { loaded ->
                _settings.value = loaded
                soundEffects.soundEnabled = loaded.soundEffectsEnabled
                soundEffects.vibrationEnabled = loaded.vibrationEnabled
                audioRecorder.setQualityPreset(loaded.audioQuality)
            }
        }
        systemMonitor.start { inCall ->
            audioPlayer.setPausedForCall(inCall)
            if (inCall) {
                stopTalking()
                postMessage("Audio paused during incoming phone call.")
            }
        }
        wifiGroupManager.start()
    }

    fun refreshHardwareStatus() {
        systemMonitor.refresh()
    }

    fun isBatteryOptimizationIgnored(): Boolean = systemMonitor.isBatteryOptimizationIgnored()

    // --- Discovery ---

    fun startDiscovery() {
        refreshHardwareStatus()
        val hw = hardwareStatus.value
        if (!hw.hasNearbyPermissions) {
            postMessage("Grant Nearby Devices permissions to discover rooms.", isError = true)
            return
        }
        _isScanning.value = true
        val bleStarted = if (hw.bluetoothEnabled) bleScanner.startScanning() else {
            postMessage("Bluetooth is off. Turn on Bluetooth for BLE room discovery.", isError = false)
            false
        }
        if (hw.wifiDirectSupported && hw.wifiEnabled) {
            wifiGroupManager.startDiscovery { ok, err ->
                if (!ok && !bleStarted && err != null) {
                    postMessage(err, isError = true)
                }
            }
        } else if (!bleStarted) {
            _isScanning.value = false
            postMessage("Enable Bluetooth or Wi-Fi to scan for nearby OFFLINE TALK devices.", isError = true)
        }
    }

    fun stopDiscovery() {
        bleScanner.stopScanning()
        wifiGroupManager.directManager.stopPeerDiscovery()
        _isScanning.value = false
    }

    // --- Create Room (Host) ---

    fun createRoom(
        roomName: String,
        pin: String,
        maxParticipants: Int,
        channelName: String = "CH 1",
        onResult: (Boolean) -> Unit = {}
    ) {
        scope.launch {
            leaveRoomInternal(notifyRemote = false)
            refreshHardwareStatus()
            val hw = hardwareStatus.value
            val cfg = _settings.value
            val cleanedName = roomName.trim().ifEmpty { "${cfg.deviceName}'s Room" }
            val cleanedPin = pin.trim()
            if (cleanedPin.length < 4) {
                postMessage("Room PIN must be at least 4 digits.", isError = true)
                onResult(false)
                return@launch
            }
            if (!hw.hasMicPermission) {
                postMessage("Microphone permission is required to host a room.", isError = true)
                onResult(false)
                return@launch
            }

            val roomId = NetworkUtils.generateRoomCode()
            val chosenTransport = chooseHostTransport(cfg.preferredTransport, hw)
            if (chosenTransport == TransportType.NONE) {
                postMessage("Enable Wi-Fi or Bluetooth to create an offline room.", isError = true)
                onResult(false)
                return@launch
            }

            val effectiveMax = if (chosenTransport == TransportType.BLUETOOTH_CLASSIC) {
                maxParticipants.coerceIn(2, BleConstants.MAX_BT_FALLBACK_PARTICIPANTS)
            } else {
                maxParticipants.coerceIn(2, 8)
            }

            val fallbackWarning = if (chosenTransport == TransportType.BLUETOOTH_CLASSIC) {
                "Bluetooth Classic fallback active: max 4 devices, slightly lower latency stability than Wi-Fi Direct."
            } else null

            _roomState.value = ActiveRoomState(
                roomId = roomId,
                roomName = cleanedName,
                roomPin = cleanedPin,
                channelName = channelName,
                isHost = true,
                maxParticipants = effectiveMax,
                hostName = cfg.deviceName,
                hostId = cfg.deviceId,
                transport = chosenTransport,
                connectionState = ConnectionState.CREATING_ROOM,
                statusMessage = "Starting ${chosenTransport.displayName} room...",
                transportWarning = fallbackWarning
            )

            sessionManager.startHostSession(roomId, cleanedPin, cfg.deviceId)
            groupRouter.clear()
            participantMap.clear()
            val selfHost = Participant(
                id = cfg.deviceId,
                name = cfg.deviceName,
                isHost = true,
                isSelf = true,
                transport = chosenTransport,
                rttMs = 0,
                signalQuality = 4
            )
            participantMap[cfg.deviceId] = selfHost
            groupRouter.registerTarget(
                GroupAudioRouter.RouteTarget(deviceId = cfg.deviceId, senderTag = 1)
            )

            val started = when (chosenTransport) {
                TransportType.WIFI_DIRECT -> startWifiDirectHost(roomId, cleanedName, cleanedPin, effectiveMax)
                TransportType.BLUETOOTH_CLASSIC -> startBluetoothFallbackHost(roomId, cleanedName, effectiveMax)
                TransportType.NONE -> false
            }

            if (!started) {
                // Automatic fallback when preferred transport fails in AUTO mode
                if (chosenTransport == TransportType.WIFI_DIRECT &&
                    cfg.preferredTransport == TransportPreference.AUTO &&
                    hw.bluetoothEnabled
                ) {
                    postMessage("Wi-Fi Direct unavailable. Switching to Bluetooth Classic fallback...")
                    val btMax = effectiveMax.coerceAtMost(BleConstants.MAX_BT_FALLBACK_PARTICIPANTS)
                    _roomState.update {
                        it.copy(
                            transport = TransportType.BLUETOOTH_CLASSIC,
                            maxParticipants = btMax,
                            transportWarning = "Bluetooth Classic fallback active: max 4 devices and reduced bandwidth."
                        )
                    }
                    if (!startBluetoothFallbackHost(roomId, cleanedName, btMax)) {
                        failRoomSetup("Failed to start both Wi-Fi Direct and Bluetooth Classic.")
                        onResult(false)
                        return@launch
                    }
                } else {
                    failRoomSetup("Could not start ${chosenTransport.displayName} room.")
                    onResult(false)
                    return@launch
                }
            }

            audioPlayer.start()
            _roomState.update {
                it.copy(
                    connectionState = ConnectionState.CONNECTED,
                    participants = currentParticipantsList(),
                    statusMessage = "Waiting for nearby devices to join"
                )
            }
            settingsStore.addRecentRoom(
                RecentRoom(roomId, cleanedName, cfg.deviceName, _roomState.value.transport, System.currentTimeMillis())
            )
            WalkieTalkieService.startService(context, cleanedName, "Host active • 1 connected")
            startFloorWatchdog()
            startHeartbeatLoop()
            soundEffects.onConnected()
            onResult(true)
        }
    }

    private suspend fun startWifiDirectHost(
        roomId: String,
        roomName: String,
        pin: String,
        maxParticipants: Int
    ): Boolean {
        val groupResult = wifiGroupManager.createHostGroup()
        val goIp = groupResult.getOrElse { err ->
            postMessage(err.message ?: "Wi-Fi Direct group creation failed.", isError = true)
            return false
        }

        val boundUdpPort = udpTransport.start(NetworkPorts.UDP_AUDIO_PORT)
        if (boundUdpPort <= 0) return false
        hostUdpPort = boundUdpPort

        val tcpOk = tcpTransport.startServer(
            port = NetworkPorts.TCP_CONTROL_PORT,
            onClientConnected = { channel, _ -> handleHostTcpClient(channel) },
            onError = { postMessage(it, isError = true) }
        )
        if (!tcpOk) {
            udpTransport.stop()
            wifiGroupManager.leaveGroup()
            return false
        }

        val localIp = NetworkUtils.getLocalP2pIpAddress().ifBlank { goIp }
        _roomState.update { it.copy(localIp = localIp, groupOwnerIp = goIp) }

        val advert = DiscoveredRoom(
            roomId = roomId,
            roomName = roomName,
            hostId = _settings.value.deviceId,
            hostName = _settings.value.deviceName,
            memberCount = 1,
            maxMembers = maxParticipants,
            pinRequired = pin.isNotEmpty(),
            rssi = -40,
            transport = TransportType.WIFI_DIRECT,
            wifiDirectDeviceAddress = wifiGroupManager.localDeviceAddress.value,
            btClassicAddress = btClassic.getLocalBluetoothAddress()
        )
        bleAdvertiser.startAdvertising(advert)
        return true
    }

    private fun startBluetoothFallbackHost(roomId: String, roomName: String, maxParticipants: Int): Boolean {
        val ok = btClassic.startHostServer(
            onClientAccepted = { conn -> handleHostRfcommClient(conn) },
            onError = { postMessage(it, isError = true) }
        )
        if (!ok) return false

        val advert = DiscoveredRoom(
            roomId = roomId,
            roomName = roomName,
            hostId = _settings.value.deviceId,
            hostName = _settings.value.deviceName,
            memberCount = 1,
            maxMembers = maxParticipants.coerceAtMost(BleConstants.MAX_BT_FALLBACK_PARTICIPANTS),
            pinRequired = true,
            rssi = -45,
            transport = TransportType.BLUETOOTH_CLASSIC,
            btClassicAddress = btClassic.getLocalBluetoothAddress()
        )
        bleAdvertiser.startAdvertising(advert)
        return true
    }

    // --- Join Room (Member) ---

    fun joinRoom(room: DiscoveredRoom, pin: String, onResult: (Boolean) -> Unit = {}) {
        scope.launch {
            leaveRoomInternal(notifyRemote = false)
            refreshHardwareStatus()
            val hw = hardwareStatus.value
            val cfg = _settings.value
            val cleanedPin = pin.trim()

            if (!hw.hasMicPermission) {
                postMessage("Microphone permission is required to join a room.", isError = true)
                onResult(false)
                return@launch
            }
            if (room.pinRequired && cleanedPin.length < 4) {
                postMessage("Enter the room PIN (at least 4 digits).", isError = true)
                onResult(false)
                return@launch
            }

            stopDiscovery()
            lastJoinedRoom = room
            lastJoinedPin = cleanedPin

            val attemptTransport = if (cfg.preferredTransport == TransportPreference.BLUETOOTH_FALLBACK) {
                TransportType.BLUETOOTH_CLASSIC
            } else {
                room.transport
            }

            _roomState.value = ActiveRoomState(
                roomId = room.roomId,
                roomName = room.roomName,
                hostName = room.hostName,
                hostId = room.hostId,
                maxParticipants = room.maxMembers,
                isHost = false,
                transport = attemptTransport,
                connectionState = ConnectionState.JOINING,
                statusMessage = "Connecting to ${room.roomName} via ${attemptTransport.displayName}...",
                rssi = room.rssi,
                transportWarning = if (attemptTransport == TransportType.BLUETOOTH_CLASSIC) {
                    "Bluetooth Classic fallback active: reduced capacity (max 4 devices)."
                } else null
            )

            val joined = when (attemptTransport) {
                TransportType.WIFI_DIRECT -> {
                    val ok = joinViaWifiDirect(room, cleanedPin)
                    if (!ok && cfg.preferredTransport == TransportPreference.AUTO &&
                        room.btClassicAddress.isNotBlank() && hw.bluetoothEnabled
                    ) {
                        postMessage("Wi-Fi Direct failed. Trying Bluetooth Classic fallback...")
                        _roomState.update {
                            it.copy(
                                transport = TransportType.BLUETOOTH_CLASSIC,
                                transportWarning = "Bluetooth Classic fallback active: max 4 devices and lower audio bandwidth."
                            )
                        }
                        joinViaBluetoothFallback(room, cleanedPin)
                    } else ok
                }
                TransportType.BLUETOOTH_CLASSIC -> joinViaBluetoothFallback(room, cleanedPin)
                TransportType.NONE -> false
            }

            if (!joined) {
                if (_roomState.value.connectionState != ConnectionState.IDLE) {
                    _roomState.update {
                        it.copy(
                            connectionState = ConnectionState.ERROR,
                            statusMessage = "Could not connect to ${room.roomName}"
                        )
                    }
                }
                onResult(false)
                return@launch
            }

            settingsStore.addRecentRoom(
                RecentRoom(room.roomId, room.roomName, room.hostName, _roomState.value.transport, System.currentTimeMillis())
            )
            WalkieTalkieService.startService(context, room.roomName, "Connected to ${room.hostName}")
            soundEffects.onConnected()
            onResult(true)
        }
    }

    private suspend fun joinViaWifiDirect(room: DiscoveredRoom, pin: String): Boolean {
        val goIp = if (room.wifiDirectDeviceAddress.isNotBlank()) {
            wifiGroupManager.joinHostGroup(room.wifiDirectDeviceAddress).getOrElse { err ->
                postMessage(err.message ?: "Wi-Fi Direct join failed.", isError = true)
                return false
            }
        } else {
            postMessage("Room host did not advertise a Wi-Fi Direct address.", isError = true)
            return false
        }

        val udpPort = udpTransport.start(0)
        if (udpPort <= 0) return false

        val channel = try {
            tcpTransport.connectToHost(goIp, NetworkPorts.TCP_CONTROL_PORT)
        } catch (t: Throwable) {
            postMessage("Unable to reach room host at $goIp: ${t.message ?: "timeout"}", isError = true)
            udpTransport.stop()
            wifiGroupManager.leaveGroup()
            return false
        }

        memberTcpChannel = channel
        hostUdpAddress = runCatching { InetAddress.getByName(goIp) }.getOrNull()
        _roomState.update {
            it.copy(
                connectionState = ConnectionState.AUTHENTICATING,
                localIp = NetworkUtils.getLocalP2pIpAddress(),
                groupOwnerIp = goIp,
                statusMessage = "Verifying PIN & establishing encrypted channel..."
            )
        }

        val ok = performClientHandshake(
            pin = pin,
            udpPort = udpPort,
            sendFn = { channel.send(it) },
            readFn = { channel.readNext() },
            enableEncryption = { channel.enableEncryption(it) }
        )

        if (!ok) {
            channel.close()
            memberTcpChannel = null
            udpTransport.stop()
            wifiGroupManager.leaveGroup()
            return false
        }

        audioPlayer.start()
        _roomState.update {
            it.copy(
                connectionState = ConnectionState.CONNECTED,
                statusMessage = "Connected • Hold button to speak"
            )
        }
        startMemberTcpReadLoop(channel)
        startHeartbeatLoop()
        return true
    }

    private fun joinViaBluetoothFallback(room: DiscoveredRoom, pin: String): Boolean {
        if (room.btClassicAddress.isBlank()) {
            postMessage("Host Bluetooth address unavailable for fallback.", isError = true)
            return false
        }
        val conn = try {
            btClassic.connectToHost(room.btClassicAddress)
        } catch (t: Throwable) {
            postMessage("Bluetooth fallback connection failed: ${t.message ?: "out of range"}", isError = true)
            return false
        }
        memberRfcommConn = conn
        _roomState.update {
            it.copy(
                connectionState = ConnectionState.AUTHENTICATING,
                statusMessage = "Authenticating over Bluetooth Classic..."
            )
        }

        // Queue incoming control messages synchronously during handshake
        val ctrlQueue = java.util.concurrent.LinkedBlockingQueue<ControlMessage>()
        val handshakeDone = AtomicBoolean(false)

        Thread({
            conn.readLoop(
                onControl = { msg ->
                    if (!handshakeDone.get()) {
                        ctrlQueue.offer(msg)
                    } else {
                        handleMemberControlMessage(msg)
                    }
                },
                onAudio = { bytes ->
                    handleIncomingVoicePacket(bytes, bytes.size, null, 0)
                }
            )
            if (handshakeDone.get()) {
                handleHostDisconnected()
            }
        }, "OfflineTalk-BtMember").apply {
            isDaemon = true
            start()
        }

        val ok = performClientHandshake(
            pin = pin,
            udpPort = 0,
            sendFn = { conn.sendControl(it) },
            readFn = { ctrlQueue.poll(8, java.util.concurrent.TimeUnit.SECONDS) },
            enableEncryption = { conn.enableEncryption(it) }
        )

        handshakeDone.set(true)
        if (!ok) {
            conn.close()
            memberRfcommConn = null
            return false
        }

        audioPlayer.start()
        _roomState.update {
            it.copy(
                connectionState = ConnectionState.CONNECTED,
                statusMessage = "Connected (Bluetooth fallback)"
            )
        }
        startHeartbeatLoop()
        return true
    }

    // --- Mutual ECDH + PIN Handshake ---

    private fun performClientHandshake(
        pin: String,
        udpPort: Int,
        sendFn: (ControlMessage) -> Boolean,
        readFn: () -> ControlMessage?,
        enableEncryption: (ByteArray) -> Unit
    ): Boolean {
        val cfg = _settings.value
        val keyPair = crypto.generateEcdhKeyPair()
        val clientNonce = crypto.generateRandomBytes(16)

        val initMsg = ControlMessage.HandshakeInit(
            deviceId = cfg.deviceId,
            deviceName = cfg.deviceName,
            ecdhPublicKeyB64 = crypto.encodePublicKey(keyPair.public),
            clientNonceB64 = Base64.getEncoder().encodeToString(clientNonce),
            udpPort = udpPort
        )
        if (!sendFn(initMsg)) {
            postMessage("Failed to send join request to host.", isError = true)
            return false
        }

        val challenge = when (val msg = readFn()) {
            is ControlMessage.HandshakeChallenge -> msg
            is ControlMessage.JoinReject -> {
                postMessage(msg.reason, isError = true)
                return false
            }
            else -> {
                postMessage("Host did not respond to handshake.", isError = true)
                return false
            }
        }

        val hostPub = runCatching { crypto.decodePublicKey(challenge.ecdhPublicKeyB64) }.getOrNull() ?: return false
        val hostNonce = Base64.getDecoder().decode(challenge.hostNonceB64)
        val ecdhSecret = crypto.computeSharedSecret(keyPair.private, hostPub)
        val pairwiseKey = crypto.derivePairwiseKey(
            ecdhSecret = ecdhSecret,
            roomPin = pin,
            clientNonce = clientNonce,
            hostNonce = hostNonce,
            roomId = challenge.roomId
        )
        crypto.zeroOut(ecdhSecret)

        val clientProof = crypto.computeAuthProof(
            pairwiseKey, EncryptionManager.CLIENT_PROOF_LABEL, challenge.roomId, clientNonce, hostNonce
        )
        val proofMsg = ControlMessage.HandshakeProof(
            deviceId = cfg.deviceId,
            deviceName = cfg.deviceName,
            proofHmacB64 = Base64.getEncoder().encodeToString(clientProof),
            udpPort = udpPort
        )
        if (!sendFn(proofMsg)) return false

        enableEncryption(pairwiseKey)

        return when (val reply = readFn()) {
            is ControlMessage.JoinAccept -> {
                val expectedHostProof = crypto.computeAuthProof(
                    pairwiseKey, EncryptionManager.HOST_PROOF_LABEL, challenge.roomId, clientNonce, hostNonce
                )
                val actualHostProof = runCatching { Base64.getDecoder().decode(reply.hostProofHmacB64) }
                    .getOrDefault(ByteArray(0))
                if (!crypto.verifyAuthProofConstantTime(expectedHostProof, actualHostProof)) {
                    crypto.zeroOut(pairwiseKey)
                    postMessage("Host authentication failed. Connection rejected for security.", isError = true)
                    return false
                }

                val groupKey = Base64.getDecoder().decode(reply.groupKeyB64)
                sessionManager.startMemberSession(
                    roomId = reply.roomId,
                    groupKey = groupKey,
                    assignedSenderTag = reply.assignedSenderTag,
                    localDeviceId = cfg.deviceId,
                    hostDeviceId = reply.hostId
                )
                crypto.zeroOut(groupKey)
                crypto.zeroOut(pairwiseKey)

                hostUdpPort = reply.hostUdpPort
                participantMap.clear()
                reply.participants.forEach { p ->
                    participantMap[p.id] = p.copy(isSelf = p.id == cfg.deviceId)
                }
                _roomState.update {
                    it.copy(
                        roomId = reply.roomId,
                        roomName = reply.roomName,
                        hostId = reply.hostId,
                        hostName = reply.hostName,
                        maxParticipants = reply.maxParticipants,
                        transport = reply.transport,
                        participants = currentParticipantsList()
                    )
                }
                true
            }
            is ControlMessage.JoinReject -> {
                crypto.zeroOut(pairwiseKey)
                postMessage(reply.reason, isError = true)
                false
            }
            else -> {
                crypto.zeroOut(pairwiseKey)
                postMessage("Incorrect room PIN or authentication timed out.", isError = true)
                false
            }
        }
    }

    // --- Host Client Handlers ---

    private fun handleHostTcpClient(channel: ControlChannel) {
        scope.launch {
            val init = channel.readNext() as? ControlMessage.HandshakeInit ?: run {
                channel.close()
                return@launch
            }
            val authResult = verifyAndAcceptMember(
                init = init,
                remoteKey = channel.remoteAddress?.hostAddress ?: init.deviceId,
                remoteUdpAddress = channel.remoteAddress,
                sendChallenge = { channel.send(it) },
                readProof = { channel.readNext() },
                enableEncryption = { channel.enableEncryption(it) },
                sendFinal = { channel.send(it) }
            ) ?: run {
                channel.close()
                return@launch
            }

            val (memberId, _) = authResult
            hostTcpClients[memberId] = channel
            broadcastMemberList()

            while (!channel.isClosed()) {
                val msg = channel.readNext() ?: break
                handleHostControlMessage(memberId, msg)
            }
            handleHostMemberDisconnected(memberId)
        }
    }

    private fun handleHostRfcommClient(conn: BluetoothConnectionManager.RfcommPeerConnection) {
        scope.launch {
            val queue = java.util.concurrent.LinkedBlockingQueue<ControlMessage>()
            val authedId = AtomicBoolean(false)
            var memberDeviceId = ""

            Thread({
                conn.readLoop(
                    onControl = { msg ->
                        if (!authedId.get()) {
                            queue.offer(msg)
                        } else if (memberDeviceId.isNotEmpty()) {
                            handleHostControlMessage(memberDeviceId, msg)
                        }
                    },
                    onAudio = { bytes ->
                        if (authedId.get()) {
                            handleIncomingVoicePacket(bytes, bytes.size, null, 0)
                        }
                    }
                )
                if (memberDeviceId.isNotEmpty()) {
                    handleHostMemberDisconnected(memberDeviceId)
                }
            }, "OfflineTalk-BtHostPeer").apply {
                isDaemon = true
                start()
            }

            val init = queue.poll(8, java.util.concurrent.TimeUnit.SECONDS) as? ControlMessage.HandshakeInit
                ?: run { conn.close(); return@launch }

            val authResult = verifyAndAcceptMember(
                init = init,
                remoteKey = conn.id,
                remoteUdpAddress = null,
                sendChallenge = { conn.sendControl(it) },
                readProof = { queue.poll(8, java.util.concurrent.TimeUnit.SECONDS) },
                enableEncryption = { conn.enableEncryption(it) },
                sendFinal = { conn.sendControl(it) }
            ) ?: run {
                conn.close()
                return@launch
            }

            memberDeviceId = authResult.first
            hostRfcommClients[memberDeviceId] = conn
            authedId.set(true)
            broadcastMemberList()
        }
    }

    private fun verifyAndAcceptMember(
        init: ControlMessage.HandshakeInit,
        remoteKey: String,
        remoteUdpAddress: InetAddress?,
        sendChallenge: (ControlMessage) -> Boolean,
        readProof: () -> ControlMessage?,
        enableEncryption: (ByteArray) -> Unit,
        sendFinal: (ControlMessage) -> Boolean
    ): Pair<String, Int>? {
        val state = _roomState.value
        if (participantMap.size >= state.maxParticipants) {
            sendFinal(ControlMessage.JoinReject("Room is full (${state.maxParticipants} max)."))
            return null
        }
        if (sessionManager.isPinRateLimited(remoteKey)) {
            sendFinal(ControlMessage.JoinReject("Too many incorrect PIN attempts. Wait 30 seconds."))
            return null
        }

        val hostKeyPair = crypto.generateEcdhKeyPair()
        val hostNonce = crypto.generateRandomBytes(16)
        val challenge = ControlMessage.HandshakeChallenge(
            roomId = state.roomId,
            roomName = state.roomName,
            hostId = state.hostId,
            hostName = state.hostName,
            ecdhPublicKeyB64 = crypto.encodePublicKey(hostKeyPair.public),
            hostNonceB64 = Base64.getEncoder().encodeToString(hostNonce),
            transport = state.transport
        )
        if (!sendChallenge(challenge)) return null

        val proof = readProof() as? ControlMessage.HandshakeProof ?: return null
        val clientPub = runCatching { crypto.decodePublicKey(init.ecdhPublicKeyB64) }.getOrNull() ?: return null
        val clientNonce = Base64.getDecoder().decode(init.clientNonceB64)
        val ecdhSecret = crypto.computeSharedSecret(hostKeyPair.private, clientPub)
        val pairwiseKey = crypto.derivePairwiseKey(
            ecdhSecret = ecdhSecret,
            roomPin = sessionManager.roomPin,
            clientNonce = clientNonce,
            hostNonce = hostNonce,
            roomId = state.roomId
        )
        crypto.zeroOut(ecdhSecret)

        val expectedClientProof = crypto.computeAuthProof(
            pairwiseKey, EncryptionManager.CLIENT_PROOF_LABEL, state.roomId, clientNonce, hostNonce
        )
        val actualClientProof = runCatching { Base64.getDecoder().decode(proof.proofHmacB64) }
            .getOrDefault(ByteArray(0))

        if (!crypto.verifyAuthProofConstantTime(expectedClientProof, actualClientProof)) {
            sessionManager.recordPinFailure(remoteKey)
            crypto.zeroOut(pairwiseKey)
            sendFinal(ControlMessage.JoinReject("Invalid room PIN."))
            return null
        }

        sessionManager.recordPinSuccess(remoteKey)
        val senderTag = sessionManager.assignSenderTag(proof.deviceId)
        sessionManager.storePairwiseKey(proof.deviceId, pairwiseKey)

        val participant = Participant(
            id = proof.deviceId,
            name = proof.deviceName.take(24).ifBlank { "Member" },
            isHost = false,
            isSelf = false,
            transport = state.transport,
            signalQuality = 3,
            lastSeenMs = System.currentTimeMillis()
        )
        participantMap[proof.deviceId] = participant
        groupRouter.registerTarget(
            GroupAudioRouter.RouteTarget(
                deviceId = proof.deviceId,
                senderTag = senderTag,
                address = remoteUdpAddress,
                udpPort = proof.udpPort
            )
        )

        val hostProof = crypto.computeAuthProof(
            pairwiseKey, EncryptionManager.HOST_PROOF_LABEL, state.roomId, clientNonce, hostNonce
        )
        val groupKey = sessionManager.getGroupKeyCopy() ?: return null
        val accept = ControlMessage.JoinAccept(
            roomId = state.roomId,
            roomName = state.roomName,
            hostId = state.hostId,
            hostName = state.hostName,
            maxParticipants = state.maxParticipants,
            transport = state.transport,
            groupKeyB64 = Base64.getEncoder().encodeToString(groupKey),
            assignedSenderTag = senderTag,
            hostProofHmacB64 = Base64.getEncoder().encodeToString(hostProof),
            hostUdpPort = hostUdpPort,
            participants = currentParticipantsList().map { it.copy(isSelf = false) }
        )
        crypto.zeroOut(groupKey)
        enableEncryption(pairwiseKey)
        crypto.zeroOut(pairwiseKey)

        if (!sendFinal(accept)) {
            handleHostMemberDisconnected(proof.deviceId)
            return null
        }

        soundEffects.onConnected()
        postMessage("${participant.name} joined the room.")
        updateBleAdvertisedCount()
        WalkieTalkieService.updateNotification(
            context,
            state.roomName,
            "Host • ${participantMap.size} connected"
        )
        return proof.deviceId to senderTag
    }

    // --- Control Message Handling ---

    private fun handleHostControlMessage(senderId: String, message: ControlMessage) {
        participantMap[senderId]?.let { p ->
            participantMap[senderId] = p.copy(lastSeenMs = System.currentTimeMillis(), isConnected = true)
        }
        when (message) {
            is ControlMessage.FloorRequest -> {
                val participant = participantMap[senderId] ?: return
                val granted = groupRouter.requestFloor(senderId, participant.name)
                if (granted) {
                    sendToMember(
                        senderId,
                        ControlMessage.FloorGrant(senderId, participant.name, System.currentTimeMillis())
                    )
                    broadcastFloorUpdate(senderId, participant.name)
                } else {
                    val active = groupRouter.activeFloor
                    sendToMember(
                        senderId,
                        ControlMessage.FloorDeny(active?.deviceId, active?.deviceName, "Channel is busy")
                    )
                }
            }
            is ControlMessage.FloorRelease -> {
                if (groupRouter.releaseFloor(senderId)) {
                    broadcastFloorUpdate(null, null)
                }
            }
            is ControlMessage.Ping -> {
                sendToMember(senderId, ControlMessage.Pong(message.id, message.sentAtMs))
            }
            is ControlMessage.Pong -> {
                val rtt = (System.currentTimeMillis() - message.sentAtMs).toInt().coerceAtLeast(1)
                participantMap[senderId]?.let { p ->
                    val quality = when {
                        rtt < 40 -> 4
                        rtt < 90 -> 3
                        rtt < 180 -> 2
                        rtt < 350 -> 1
                        else -> 0
                    }
                    participantMap[senderId] = p.copy(rttMs = rtt, signalQuality = quality)
                    _roomState.update { it.copy(participants = currentParticipantsList()) }
                }
            }
            is ControlMessage.Leave -> {
                handleHostMemberDisconnected(senderId)
            }
            else -> Unit
        }
    }

    private fun startMemberTcpReadLoop(channel: ControlChannel) {
        scope.launch {
            while (!channel.isClosed()) {
                val msg = channel.readNext() ?: break
                handleMemberControlMessage(msg)
            }
            handleHostDisconnected()
        }
    }

    private fun handleMemberControlMessage(message: ControlMessage) {
        when (message) {
            is ControlMessage.MemberList -> {
                sessionManager.updateSenderTags(message.senderTags)
                val myId = _settings.value.deviceId
                participantMap.clear()
                message.participants.forEach { p ->
                    participantMap[p.id] = p.copy(isSelf = p.id == myId)
                }
                _roomState.update { it.copy(participants = currentParticipantsList()) }
                WalkieTalkieService.updateNotification(
                    context,
                    _roomState.value.roomName,
                    "${participantMap.size} connected • ${_roomState.value.transport.displayName}"
                )
            }
            is ControlMessage.FloorGrant -> {
                if (message.speakerId == _settings.value.deviceId) {
                    if (pttPressed.get() && !hardwareStatus.value.isInPhoneCall) {
                        audioPlayer.setMutedForTransmit(true)
                        if (audioRecorder.start()) {
                            soundEffects.onFloorGranted()
                            _roomState.update {
                                it.copy(
                                    floorState = FloorState.TRANSMITTING,
                                    activeSpeakerId = message.speakerId,
                                    activeSpeakerName = message.speakerName,
                                    statusMessage = "YOU ARE SPEAKING"
                                )
                            }
                        } else {
                            releaseFloorToHost()
                        }
                    } else {
                        releaseFloorToHost()
                    }
                }
            }
            is ControlMessage.FloorDeny -> {
                pttPressed.set(false)
                soundEffects.onChannelBusy()
                _roomState.update {
                    it.copy(
                        floorState = FloorState.CHANNEL_BUSY,
                        activeSpeakerId = message.activeSpeakerId,
                        activeSpeakerName = message.activeSpeakerName,
                        statusMessage = "WAITING FOR CHANNEL"
                    )
                }
            }
            is ControlMessage.FloorUpdate -> {
                applyFloorUpdateToUi(message.activeSpeakerId, message.activeSpeakerName)
            }
            is ControlMessage.Ping -> {
                sendToHost(ControlMessage.Pong(message.id, message.sentAtMs))
            }
            is ControlMessage.Pong -> {
                val rtt = (System.currentTimeMillis() - message.sentAtMs).toInt().coerceAtLeast(1)
                val myId = _settings.value.deviceId
                participantMap[myId]?.let { self ->
                    participantMap[myId] = self.copy(rttMs = rtt)
                }
            }
            is ControlMessage.Kick -> {
                postMessage(message.reason, isError = true)
                scope.launch { leaveRoomInternal(notifyRemote = false) }
            }
            is ControlMessage.RoomClosing -> {
                postMessage(message.reason, isError = false)
                scope.launch { leaveRoomInternal(notifyRemote = false) }
            }
            else -> Unit
        }
    }

    // --- Push-to-Talk Floor Control ---

    fun onPttDown() {
        val state = _roomState.value
        if (!state.isConnected) {
            postMessage("Connect to a room before speaking.", isError = true)
            return
        }
        if (hardwareStatus.value.isInPhoneCall) {
            postMessage("Microphone unavailable during a phone call.", isError = true)
            return
        }
        if (!hardwareStatus.value.hasMicPermission) {
            postMessage("Microphone permission is required to speak.", isError = true)
            return
        }
        if (!pttPressed.compareAndSet(false, true)) return

        val cfg = _settings.value
        if (state.isHost) {
            if (groupRouter.requestFloor(cfg.deviceId, cfg.deviceName)) {
                audioPlayer.setMutedForTransmit(true)
                if (audioRecorder.start()) {
                    soundEffects.onFloorGranted()
                    broadcastFloorUpdate(cfg.deviceId, cfg.deviceName)
                } else {
                    pttPressed.set(false)
                    groupRouter.releaseFloor(cfg.deviceId)
                    audioPlayer.setMutedForTransmit(false)
                }
            } else {
                pttPressed.set(false)
                soundEffects.onChannelBusy()
                _roomState.update {
                    it.copy(
                        floorState = FloorState.CHANNEL_BUSY,
                        statusMessage = "WAITING FOR CHANNEL"
                    )
                }
            }
        } else {
            _roomState.update {
                it.copy(
                    floorState = FloorState.REQUESTING,
                    statusMessage = "Requesting channel..."
                )
            }
            sendToHost(ControlMessage.FloorRequest(cfg.deviceId, System.currentTimeMillis()))
        }
    }

    fun onPttUp() {
        stopTalking()
    }

    fun onPttCancel() {
        stopTalking()
    }

    private fun stopTalking() {
        val wasPressed = pttPressed.getAndSet(false)
        val wasRecording = audioRecorder.isActive()
        audioRecorder.stop()
        audioPlayer.setMutedForTransmit(false)

        if (!wasPressed && !wasRecording) return
        soundEffects.onFloorReleased()

        val state = _roomState.value
        val cfg = _settings.value
        if (state.isHost) {
            if (groupRouter.releaseFloor(cfg.deviceId)) {
                broadcastFloorUpdate(null, null)
            }
        } else {
            releaseFloorToHost()
            _roomState.update {
                it.copy(
                    floorState = if (it.activeSpeakerId != null && it.activeSpeakerId != cfg.deviceId) {
                        FloorState.RECEIVING
                    } else FloorState.IDLE,
                    statusMessage = if (it.activeSpeakerId != null && it.activeSpeakerId != cfg.deviceId) {
                        "${it.activeSpeakerName ?: "Someone"} is speaking"
                    } else "Hold button to speak"
                )
            }
        }
    }

    private fun releaseFloorToHost() {
        sendToHost(ControlMessage.FloorRelease(_settings.value.deviceId, System.currentTimeMillis()))
    }

    // --- Voice Transmission & Group Relay ---

    private fun sendOutgoingVoiceFrame(sequence: Int, opusPayload: ByteArray, timestampMs: Long) {
        val state = _roomState.value
        if (!state.isConnected) return
        val flag = if (state.transport == TransportType.BLUETOOTH_CLASSIC) {
            PacketManager.FLAG_BT_FALLBACK
        } else {
            PacketManager.FLAG_WIFI_DIRECT
        }
        val senderTag = sessionManager.localSenderTag
        val aad = PacketManager.buildAad(
            EncryptedVoicePacket.PROTOCOL_VERSION,
            flag,
            senderTag,
            sequence,
            timestampMs
        )
        val (nonce, ciphertext) = sessionManager.encryptVoiceFrame(opusPayload, aad) ?: return
        val wireBytes = EncryptedVoicePacket(
            flags = flag,
            senderTag = senderTag,
            sequence = sequence,
            timestampMs = timestampMs,
            nonce = nonce,
            ciphertext = ciphertext
        ).toBytes()

        if (state.isHost) {
            val targets = groupRouter.resolveForwardTargets(_settings.value.deviceId, timestampMs)
            forwardPacketToTargets(wireBytes, targets)
        } else {
            when (state.transport) {
                TransportType.WIFI_DIRECT -> {
                    hostUdpAddress?.let { addr -> udpTransport.send(wireBytes, addr, hostUdpPort) }
                }
                TransportType.BLUETOOTH_CLASSIC -> {
                    memberRfcommConn?.sendAudio(wireBytes)
                }
                TransportType.NONE -> Unit
            }
        }
        val sent = packetsSent.incrementAndGet()
        if (sent % 10L == 0L) {
            _roomState.update { it.copy(audioStats = it.audioStats.copy(packetsSent = sent)) }
        }
    }

    private fun handleIncomingVoicePacket(
        data: ByteArray,
        length: Int,
        senderAddress: InetAddress?,
        senderPort: Int
    ) {
        val packet = PacketManager.parse(data, length) ?: return
        // Ignore our own loopback packets
        if (packet.senderTag == sessionManager.localSenderTag) return

        // Replay & duplicate protection per sender
        if (!sessionManager.checkAndMarkReplay(packet.senderTag, packet.sequence)) {
            duplicateDrops.incrementAndGet()
            return
        }

        // Verify GCM tag & AAD authenticity BEFORE playing or relaying!
        val opusPayload = sessionManager.decryptVoiceFrame(
            nonce = packet.nonce,
            ciphertext = packet.ciphertext,
            aad = packet.headerAad()
        ) ?: return

        val state = _roomState.value
        if (state.isHost) {
            val senderDeviceId = sessionManager.getDeviceIdForTag(packet.senderTag) ?: return
            if (senderAddress != null && senderPort > 0) {
                groupRouter.updateUdpEndpoint(senderDeviceId, senderAddress, senderPort)
            }
            // Enforce single-speaker token: forward ONLY if sender currently owns the floor
            val forwardTargets = groupRouter.resolveForwardTargets(senderDeviceId)
            if (forwardTargets.isEmpty()) return
            forwardPacketToTargets(data.copyOf(length), forwardTargets)
        }

        audioPlayer.enqueuePacket(packet.senderTag, packet.sequence, opusPayload, packet.timestampMs)
        val recv = packetsReceived.incrementAndGet()
        if (recv % 10L == 0L) {
            _roomState.update { it.copy(audioStats = it.audioStats.copy(packetsReceived = recv)) }
        }
    }

    private fun forwardPacketToTargets(wireBytes: ByteArray, targets: List<GroupAudioRouter.RouteTarget>) {
        for (target in targets) {
            val rfcomm = hostRfcommClients[target.deviceId]
            if (rfcomm != null) {
                rfcomm.sendAudio(wireBytes)
            } else if (target.address != null && target.udpPort > 0) {
                udpTransport.send(wireBytes, target.address, target.udpPort)
            }
        }
    }

    // --- Group Membership Management ---

    fun removeParticipant(participantId: String) {
        if (!_roomState.value.isHost || participantId == _settings.value.deviceId) return
        sendToMember(participantId, ControlMessage.Kick(participantId))
        scope.launch {
            delay(150)
            hostTcpClients.remove(participantId)?.close()
            hostRfcommClients.remove(participantId)?.close()
            handleHostMemberDisconnected(participantId)
        }
    }

    private fun handleHostMemberDisconnected(deviceId: String) {
        hostTcpClients.remove(deviceId)
        hostRfcommClients.remove(deviceId)
        val removed = participantMap.remove(deviceId)
        sessionManager.removeParticipant(deviceId)
        val freedFloor = groupRouter.removeTarget(deviceId)
        if (freedFloor) {
            broadcastFloorUpdate(null, null)
        }
        if (removed != null) {
            postMessage("${removed.name} left the room.")
            broadcastMemberList()
            updateBleAdvertisedCount()
            WalkieTalkieService.updateNotification(
                context,
                _roomState.value.roomName,
                "Host • ${participantMap.size} connected"
            )
        }
    }

    private fun handleHostDisconnected() {
        if (_roomState.value.connectionState == ConnectionState.IDLE || _roomState.value.isHost) return
        audioRecorder.stop()
        audioPlayer.setMutedForTransmit(false)
        soundEffects.onDisconnected()
        postMessage("Disconnected from host. Attempting to reconnect...", isError = true)
        _roomState.update {
            it.copy(
                connectionState = ConnectionState.RECONNECTING,
                floorState = FloorState.IDLE,
                activeSpeakerId = null,
                activeSpeakerName = null,
                statusMessage = "Host connection lost. Reconnecting..."
            )
        }

        val roomToRetry = lastJoinedRoom
        val pinToRetry = lastJoinedPin
        reconnectJob?.cancel()
        if (roomToRetry != null) {
            reconnectJob = scope.launch {
                repeat(2) { attempt ->
                    delay(2_500L * (attempt + 1))
                    if (_roomState.value.connectionState != ConnectionState.RECONNECTING) return@launch
                    val ok = when (_roomState.value.transport) {
                        TransportType.WIFI_DIRECT -> joinViaWifiDirect(roomToRetry, pinToRetry)
                        TransportType.BLUETOOTH_CLASSIC -> joinViaBluetoothFallback(roomToRetry, pinToRetry)
                        TransportType.NONE -> false
                    }
                    if (ok) {
                        postMessage("Reconnected to ${roomToRetry.roomName}!")
                        return@launch
                    }
                }
                postMessage("Unable to reconnect. Host may have closed the room.", isError = true)
                leaveRoomInternal(notifyRemote = false)
            }
        }
    }

    private fun broadcastMemberList() {
        val list = currentParticipantsList().map { it.copy(isSelf = false) }
        val tags = sessionManager.getSenderTagsSnapshot()
        val msg = ControlMessage.MemberList(list, tags)
        hostTcpClients.values.forEach { it.send(msg) }
        hostRfcommClients.values.forEach { it.sendControl(msg) }
        _roomState.update { it.copy(participants = currentParticipantsList()) }
    }

    private fun broadcastFloorUpdate(speakerId: String?, speakerName: String?) {
        val msg = ControlMessage.FloorUpdate(speakerId, speakerName)
        hostTcpClients.values.forEach { it.send(msg) }
        hostRfcommClients.values.forEach { it.sendControl(msg) }
        applyFloorUpdateToUi(speakerId, speakerName)
    }

    private fun applyFloorUpdateToUi(speakerId: String?, speakerName: String?) {
        val myId = _settings.value.deviceId
        val prevSpeaker = _roomState.value.activeSpeakerId
        if (speakerId != null && speakerId != myId && speakerId != prevSpeaker) {
            soundEffects.onIncomingTransmission()
        }

        participantMap.keys.forEach { id ->
            participantMap[id]?.let { p ->
                participantMap[id] = p.copy(isSpeaking = id == speakerId)
            }
        }

        val floorState = when {
            speakerId == null -> FloorState.IDLE
            speakerId == myId -> if (audioRecorder.isActive()) FloorState.TRANSMITTING else FloorState.REQUESTING
            pttPressed.get() -> FloorState.CHANNEL_BUSY
            else -> FloorState.RECEIVING
        }
        val status = when (floorState) {
            FloorState.IDLE -> "Hold button to speak"
            FloorState.REQUESTING -> "Requesting channel..."
            FloorState.TRANSMITTING -> "YOU ARE SPEAKING"
            FloorState.RECEIVING -> "${speakerName ?: "Someone"} is speaking"
            FloorState.CHANNEL_BUSY -> "WAITING FOR CHANNEL"
        }
        _roomState.update {
            it.copy(
                floorState = floorState,
                activeSpeakerId = speakerId,
                activeSpeakerName = speakerName,
                participants = currentParticipantsList(),
                statusMessage = status
            )
        }
    }

    private fun updateBleAdvertisedCount() {
        val st = _roomState.value
        if (!st.isHost || st.roomId.isBlank()) return
        bleAdvertiser.updateRoomMetadata(
            DiscoveredRoom(
                roomId = st.roomId,
                roomName = st.roomName,
                hostId = st.hostId,
                hostName = st.hostName,
                memberCount = participantMap.size,
                maxMembers = st.maxParticipants,
                pinRequired = st.roomPin.isNotEmpty(),
                rssi = -40,
                transport = st.transport,
                wifiDirectDeviceAddress = wifiGroupManager.localDeviceAddress.value,
                btClassicAddress = btClassic.getLocalBluetoothAddress()
            )
        )
    }

    private fun sendToMember(deviceId: String, message: ControlMessage) {
        hostTcpClients[deviceId]?.send(message) ?: hostRfcommClients[deviceId]?.sendControl(message)
    }

    private fun sendToHost(message: ControlMessage) {
        memberTcpChannel?.send(message) ?: memberRfcommConn?.sendControl(message)
    }

    // --- Watchdogs ---

    private fun startHeartbeatLoop() {
        heartbeatJob?.cancel()
        heartbeatJob = scope.launch {
            while (_roomState.value.isConnected) {
                delay(NetworkPorts.HEARTBEAT_INTERVAL_MS)
                val ping = ControlMessage.Ping(pingCounter.getAndIncrement(), System.currentTimeMillis())
                if (_roomState.value.isHost) {
                    val now = System.currentTimeMillis()
                    hostTcpClients.forEach { (id, ch) -> ch.send(ping); checkStaleMember(id, now) }
                    hostRfcommClients.forEach { (id, conn) -> conn.sendControl(ping); checkStaleMember(id, now) }
                } else {
                    sendToHost(ping)
                }
            }
        }
    }

    private fun checkStaleMember(id: String, nowMs: Long) {
        val p = participantMap[id] ?: return
        if (nowMs - p.lastSeenMs > NetworkPorts.HEARTBEAT_TIMEOUT_MS + 3_000L) {
            Log.w(TAG, "Member $id timed out")
            handleHostMemberDisconnected(id)
        }
    }

    private fun startFloorWatchdog() {
        floorWatchdogJob?.cancel()
        floorWatchdogJob = scope.launch {
            while (_roomState.value.isConnected && _roomState.value.isHost) {
                delay(1_000L)
                val expired = groupRouter.checkFloorExpiry()
                if (expired != null) {
                    if (expired.deviceId == _settings.value.deviceId) {
                        stopTalking()
                    } else {
                        broadcastFloorUpdate(null, null)
                    }
                }
            }
        }
    }

    // --- Leave & Cleanup ---

    fun leaveRoom() {
        scope.launch {
            leaveRoomInternal(notifyRemote = true)
        }
    }

    private fun leaveRoomInternal(notifyRemote: Boolean) {
        reconnectJob?.cancel()
        reconnectJob = null
        heartbeatJob?.cancel()
        heartbeatJob = null
        floorWatchdogJob?.cancel()
        floorWatchdogJob = null

        val wasHost = _roomState.value.isHost
        if (notifyRemote) {
            if (wasHost) {
                val closeMsg = ControlMessage.RoomClosing("Host closed the room.")
                hostTcpClients.values.forEach { it.send(closeMsg) }
                hostRfcommClients.values.forEach { it.sendControl(closeMsg) }
            } else {
                sendToHost(ControlMessage.Leave(_settings.value.deviceId))
            }
        }

        pttPressed.set(false)
        audioRecorder.stop()
        audioPlayer.stop()
        bleAdvertiser.stopAdvertising()

        hostTcpClients.values.forEach { it.close() }
        hostTcpClients.clear()
        hostRfcommClients.values.forEach { it.close() }
        hostRfcommClients.clear()
        memberTcpChannel?.close()
        memberTcpChannel = null
        memberRfcommConn?.close()
        memberRfcommConn = null

        tcpTransport.stopServer()
        tcpTransport.closeClient()
        udpTransport.stop()
        btClassic.closeAll()
        wifiGroupManager.leaveGroup()

        groupRouter.clear()
        participantMap.clear()
        sessionManager.clear()
        packetsSent.set(0L)
        packetsReceived.set(0L)
        duplicateDrops.set(0L)

        _roomState.value = ActiveRoomState(statusMessage = "Ready")
        WalkieTalkieService.stopService(context)
    }

    private fun failRoomSetup(reason: String) {
        leaveRoomInternal(notifyRemote = false)
        _roomState.value = ActiveRoomState(
            connectionState = ConnectionState.ERROR,
            statusMessage = reason
        )
        postMessage(reason, isError = true)
    }

    private fun chooseHostTransport(
        pref: TransportPreference,
        hw: WirelessHardwareStatus
    ): TransportType = when (pref) {
        TransportPreference.WIFI_DIRECT_ONLY -> {
            if (hw.wifiDirectSupported && hw.wifiEnabled) TransportType.WIFI_DIRECT else TransportType.NONE
        }
        TransportPreference.BLUETOOTH_FALLBACK -> {
            if (hw.bluetoothSupported && hw.bluetoothEnabled) TransportType.BLUETOOTH_CLASSIC else TransportType.NONE
        }
        TransportPreference.AUTO -> {
            when {
                hw.wifiDirectSupported && hw.wifiEnabled -> TransportType.WIFI_DIRECT
                hw.bluetoothSupported && hw.bluetoothEnabled -> TransportType.BLUETOOTH_CLASSIC
                else -> TransportType.NONE
            }
        }
    }

    private fun currentParticipantsList(): List<Participant> =
        participantMap.values.sortedWith(compareByDescending<Participant> { it.isHost }.thenBy { it.name })

    private fun postMessage(text: String, isError: Boolean = false) {
        _userMessages.tryEmit(UserMessage(text = text, isError = isError))
    }

    // --- Settings Updates ---

    fun updateDeviceName(name: String) = scope.launch { settingsStore.updateDeviceName(name) }
    fun updatePreferredTransport(pref: TransportPreference) = scope.launch { settingsStore.updatePreferredTransport(pref) }
    fun updateAudioQuality(preset: AudioQualityPreset) = scope.launch { settingsStore.updateAudioQuality(preset) }
    fun updateSoundEffects(enabled: Boolean) = scope.launch { settingsStore.updateSoundEffects(enabled) }
    fun updateVibration(enabled: Boolean) = scope.launch { settingsStore.updateVibration(enabled) }
    fun updateThemeMode(mode: ThemeMode) = scope.launch { settingsStore.updateThemeMode(mode) }
    fun updateContactEmail(email: String) = scope.launch { settingsStore.updateContactEmail(email) }
    fun clearRecentRooms() = scope.launch { settingsStore.clearRecentRooms() }

    companion object {
        private const val TAG = "OfflineTalkRepo"
    }
}
