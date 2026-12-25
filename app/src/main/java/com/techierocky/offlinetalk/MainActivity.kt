package com.techierocky.offlinetalk

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.techierocky.offlinetalk.navigation.Routes
import com.techierocky.offlinetalk.ui.screens.AboutScreen
import com.techierocky.offlinetalk.ui.screens.CreateRoomScreen
import com.techierocky.offlinetalk.ui.screens.HomeScreen
import com.techierocky.offlinetalk.ui.screens.NearbyRoomsScreen
import com.techierocky.offlinetalk.ui.screens.ParticipantsScreen
import com.techierocky.offlinetalk.ui.screens.SettingsScreen
import com.techierocky.offlinetalk.ui.screens.SplashScreen
import com.techierocky.offlinetalk.ui.screens.WalkieTalkieScreen
import com.techierocky.offlinetalk.ui.theme.OfflineTalkTheme
import com.techierocky.offlinetalk.ui.theme.RadioColors
import com.techierocky.offlinetalk.utils.PermissionHelper
import com.techierocky.offlinetalk.viewmodel.MainViewModel

class MainActivity : ComponentActivity() {

    private val viewModel: MainViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        setContent {
            val settings by viewModel.settings.collectAsStateWithLifecycle()
            OfflineTalkTheme(themeMode = settings.themeMode) {
                OfflineTalkRoot(viewModel = viewModel)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        viewModel.refreshHardwareStatus()
    }
}

@Composable
private fun OfflineTalkRoot(viewModel: MainViewModel) {
    val navController = rememberNavController()
    val snackbarHostState = remember { SnackbarHostState() }

    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val hardwareStatus by viewModel.hardwareStatus.collectAsStateWithLifecycle()
    val discoveredRooms by viewModel.discoveredRooms.collectAsStateWithLifecycle()
    val roomState by viewModel.roomState.collectAsStateWithLifecycle()
    val isScanning by viewModel.isScanning.collectAsStateWithLifecycle()
    val recentRooms by viewModel.recentRooms.collectAsStateWithLifecycle()

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) {
        viewModel.refreshHardwareStatus()
    }

    val requestPermissions = {
        permissionLauncher.launch(PermissionHelper.requiredRuntimePermissions())
    }

    LaunchedEffect(Unit) {
        viewModel.userMessages.collect { msg ->
            snackbarHostState.showSnackbar(
                message = msg.text,
                duration = if (msg.isError) SnackbarDuration.Long else SnackbarDuration.Short
            )
        }
    }

    Scaffold(
        snackbarHost = {
            SnackbarHost(hostState = snackbarHostState) { data ->
                Snackbar(
                    snackbarData = data,
                    containerColor = RadioColors.CharcoalElevated,
                    contentColor = RadioColors.TextPrimaryDark
                )
            }
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            NavHost(
                navController = navController,
                startDestination = Routes.SPLASH
            ) {
                composable(Routes.SPLASH) {
                    SplashScreen(
                        onFinished = {
                            val next = if (roomState.isConnected) Routes.WALKIE_TALKIE else Routes.HOME
                            navController.navigate(next) {
                                popUpTo(Routes.SPLASH) { inclusive = true }
                            }
                        }
                    )
                }

                composable(Routes.HOME) {
                    HomeScreen(
                        deviceName = settings.deviceName,
                        hardwareStatus = hardwareStatus,
                        activeRoom = roomState,
                        recentRooms = recentRooms,
                        onCreateRoom = {
                            if (!hardwareStatus.hasRequiredPermissions) requestPermissions()
                            navController.navigate(Routes.CREATE_ROOM)
                        },
                        onJoinNearby = {
                            if (!hardwareStatus.hasRequiredPermissions) requestPermissions()
                            navController.navigate(Routes.NEARBY_ROOMS)
                        },
                        onScanDevices = {
                            if (!hardwareStatus.hasRequiredPermissions) requestPermissions()
                            navController.navigate(Routes.NEARBY_ROOMS)
                        },
                        onOpenActiveRoom = { navController.navigate(Routes.WALKIE_TALKIE) },
                        onOpenSettings = { navController.navigate(Routes.SETTINGS) },
                        onOpenAbout = { navController.navigate(Routes.ABOUT) },
                        onRequestPermissions = requestPermissions
                    )
                }

                composable(Routes.CREATE_ROOM) {
                    CreateRoomScreen(
                        deviceName = settings.deviceName,
                        preferredTransport = settings.preferredTransport,
                        roomState = roomState,
                        onBack = { navController.popBackStack() },
                        onCreateRoom = { name, pin, maxCount, channel ->
                            viewModel.createRoom(name, pin, maxCount, channel) { ok ->
                                if (ok) {
                                    navController.navigate(Routes.WALKIE_TALKIE) {
                                        popUpTo(Routes.HOME)
                                    }
                                }
                            }
                        }
                    )
                }

                composable(Routes.NEARBY_ROOMS) {
                    NearbyRoomsScreen(
                        rooms = discoveredRooms,
                        isScanning = isScanning,
                        roomState = roomState,
                        onBack = { navController.popBackStack() },
                        onStartDiscovery = { viewModel.startDiscovery() },
                        onStopDiscovery = { viewModel.stopDiscovery() },
                        onJoinRoom = { room, pin ->
                            viewModel.joinRoom(room, pin) { ok ->
                                if (ok) {
                                    navController.navigate(Routes.WALKIE_TALKIE) {
                                        popUpTo(Routes.HOME)
                                    }
                                }
                            }
                        }
                    )
                }

                composable(Routes.WALKIE_TALKIE) {
                    WalkieTalkieScreen(
                        roomState = roomState,
                        hardwareStatus = hardwareStatus,
                        onPttDown = { viewModel.onPttDown() },
                        onPttUp = { viewModel.onPttUp() },
                        onPttCancel = { viewModel.onPttCancel() },
                        onOpenParticipants = { navController.navigate(Routes.PARTICIPANTS) },
                        onLeaveRoom = {
                            viewModel.leaveRoom()
                            navController.navigate(Routes.HOME) {
                                popUpTo(Routes.HOME) { inclusive = true }
                            }
                        }
                    )
                }

                composable(Routes.PARTICIPANTS) {
                    ParticipantsScreen(
                        roomState = roomState,
                        onBack = { navController.popBackStack() },
                        onRemoveParticipant = { id -> viewModel.removeParticipant(id) }
                    )
                }

                composable(Routes.SETTINGS) {
                    SettingsScreen(
                        settings = settings,
                        hardwareStatus = hardwareStatus,
                        isBatteryOptimizationIgnored = viewModel.isBatteryOptimizationIgnored(),
                        onBack = { navController.popBackStack() },
                        onUpdateDeviceName = viewModel::updateDeviceName,
                        onUpdateTransport = viewModel::updatePreferredTransport,
                        onUpdateAudioQuality = viewModel::updateAudioQuality,
                        onUpdateSoundEffects = viewModel::updateSoundEffects,
                        onUpdateVibration = viewModel::updateVibration,
                        onUpdateTheme = viewModel::updateThemeMode,
                        onUpdateContactEmail = viewModel::updateContactEmail,
                        onClearRecentRooms = viewModel::clearRecentRooms,
                        onRequestPermissions = requestPermissions
                    )
                }

                composable(Routes.ABOUT) {
                    AboutScreen(
                        contactEmail = settings.contactEmail,
                        onBack = { navController.popBackStack() }
                    )
                }
            }
        }
    }
}
