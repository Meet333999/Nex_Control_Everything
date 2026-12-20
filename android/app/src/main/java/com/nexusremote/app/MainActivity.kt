package com.nexusremote.app

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Gamepad
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Tv
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.nexusremote.app.service.ConnectionMaintainService
import com.nexusremote.app.ui.ControlTab
import com.nexusremote.app.ui.ControlsHubScreen
import com.nexusremote.app.ui.HomeScreen
import com.nexusremote.app.ui.OnboardingScreen
import com.nexusremote.app.ui.SettingsScreen
import com.nexusremote.core.network.ConnectionStatus
import com.nexusremote.core.storage.NexusSettings
import com.nexusremote.core.storage.PairedPcEntity
import com.nexusremote.core.ui.components.NexusConnectionStrip
import com.nexusremote.core.ui.theme.NexusColors
import com.nexusremote.core.ui.theme.NexusRemoteTheme
import com.nexusremote.discovery.QrPairingScreen
import com.nexusremote.filetransfer.FileTransferScreen
import com.nexusremote.tvmode.TvModeScreen
import kotlinx.coroutines.launch

private enum class BottomNavDest(val label: String, val icon: ImageVector) {
    HOME("Home", Icons.Default.Home),
    CONTROLS("Controls", Icons.Default.Gamepad),
    TRANSFER("Files", Icons.Default.Folder),
    TV_MODE("TV Mode", Icons.Default.Tv),
    SETTINGS("Settings", Icons.Default.Settings)
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val container = (application as NexusRemoteApp).container
        setContent {
            NexusRemoteTheme {
                NexusRootScreen(container)
            }
        }
    }
}

@Composable
private fun NexusRootScreen(container: AppContainer) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    val settings by container.settingsStore.settingsFlow.collectAsState(initial = NexusSettings(onboardingCompleted = true))
    val status by container.connection.status.collectAsState()
    val udpFastPathReady by container.connection.udpFastPathReady.collectAsState()
    val remoteStatus by container.remoteSignaling.status.collectAsState()
    val activeHost by container.connection.activeHost.collectAsState()
    val discoveredPcs by container.discovery.discoveredPcs.collectAsState()
    val pairedPcs by container.dao.observePairedPcs().collectAsState(initial = emptyList<PairedPcEntity>())

    var currentNav by remember { mutableStateOf(BottomNavDest.HOME) }
    var selectedControlTab by remember { mutableStateOf(ControlTab.TOUCHPAD) }
    var showQrScanner by remember { mutableStateOf(false) }

    LaunchedEffect(settings.lanDiscoveryEnabled) {
        if (settings.lanDiscoveryEnabled) {
            container.discovery.startDiscovery()
        } else {
            container.discovery.stopDiscovery()
        }
    }

    DisposableEffect(Unit) {
        onDispose { container.discovery.stopDiscovery() }
    }

    LaunchedEffect(status, activeHost) {
        if (status == ConnectionStatus.CONNECTED && activeHost != null) {
            val svc = Intent(context, ConnectionMaintainService::class.java).apply {
                putExtra(ConnectionMaintainService.EXTRA_HOST_NAME, activeHost?.hostName)
            }
            ContextCompat.startForegroundService(context, svc)
        } else if (status == ConnectionStatus.PC_OFFLINE) {
            context.stopService(Intent(context, ConnectionMaintainService::class.java))
        }
    }

    LaunchedEffect(Unit) {
        container.connection.errorEvents.collect { msg ->
            snackbarHostState.showSnackbar(msg)
        }
    }

    LaunchedEffect(Unit) {
        container.remoteSignaling.events.collect { msg ->
            snackbarHostState.showSnackbar(msg)
        }
    }

    if (!settings.onboardingCompleted) {
        OnboardingScreen(
            onContinue = {
                scope.launch { container.settingsStore.update { it.copy(onboardingCompleted = true) } }
            }
        )
        return
    }

    if (showQrScanner) {
        QrPairingScreen(
            onQrScanned = { qr ->
                showQrScanner = false
                container.connection.pairWithQr(qr)
            },
            onClose = { showQrScanner = false }
        )
        return
    }

    val statusColor = when (status) {
        ConnectionStatus.CONNECTED -> NexusColors.Success
        ConnectionStatus.PC_ONLINE -> NexusColors.Info
        ConnectionStatus.CONNECTING, ConnectionStatus.RECONNECTING -> NexusColors.Warning
        ConnectionStatus.CONNECTION_LOST, ConnectionStatus.PC_OFFLINE -> NexusColors.Error
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useRail = maxWidth >= 600.dp

        val mainContent: @Composable (Modifier) -> Unit = { contentModifier ->
            Column(modifier = contentModifier.fillMaxSize()) {
                // Keep active host visible on tool tabs so users never lose context
                if (currentNav == BottomNavDest.CONTROLS ||
                    currentNav == BottomNavDest.TRANSFER ||
                    currentNav == BottomNavDest.TV_MODE
                ) {
                    val host = activeHost
                    NexusConnectionStrip(
                        title = host?.hostName ?: "No device connected",
                        subtitle = if (host != null && status == ConnectionStatus.CONNECTED) {
                            "${host.ip}:${host.port} • ${if (udpFastPathReady) "UDP Fast-Path" else "TLS WSS"}"
                        } else {
                            "Tap to pair or connect on Home"
                        },
                        statusLabel = status.label,
                        statusColor = statusColor,
                        onClick = { currentNav = BottomNavDest.HOME }
                    )
                }

                Box(modifier = Modifier.weight(1f)) {
                    when (currentNav) {
                        BottomNavDest.HOME -> HomeScreen(
                            status = status,
                            activeHost = activeHost,
                            udpFastPathReady = udpFastPathReady,
                            discoveredPcs = discoveredPcs,
                            pairedPcs = pairedPcs,
                            remoteSignalingUrl = settings.remoteSignalingUrl,
                            remoteSignalingStatus = remoteStatus,
                            onScanQr = { showQrScanner = true },
                            onPairPin = { pc, pin ->
                                container.connection.pairWithPin(
                                    hostId = pc.hostId,
                                    hostName = pc.hostName,
                                    ip = pc.ipAddress,
                                    port = pc.port,
                                    certFingerprint = pc.certFingerprint,
                                    pinCode = pin
                                )
                            },
                            onProbeIp = { ip ->
                                scope.launch {
                                    container.discovery.probeHostByIp(ip)
                                        .onFailure { err ->
                                            snackbarHostState.showSnackbar(err.message ?: "Host not found at $ip")
                                        }
                                        .onSuccess { host ->
                                            snackbarHostState.showSnackbar("Found ${host.hostName} (${host.ipAddress})")
                                        }
                                }
                            },
                            onPairRemoteCode = { code ->
                                container.remoteSignaling.pairWithRemoteCode(settings.remoteSignalingUrl, code)
                            },
                            onRefreshDiscovery = {
                                container.discovery.stopDiscovery()
                                container.discovery.startDiscovery()
                            },
                            onConnectPaired = { pc, ip -> container.connection.connectToPairedPc(pc, ip) },
                            onDisconnect = { container.connection.disconnect() },
                            onOpenFeature = { featureId ->
                                when (featureId) {
                                    "touchpad" -> { selectedControlTab = ControlTab.TOUCHPAD; currentNav = BottomNavDest.CONTROLS }
                                    "keyboard" -> { selectedControlTab = ControlTab.KEYBOARD; currentNav = BottomNavDest.CONTROLS }
                                    "desktop" -> { selectedControlTab = ControlTab.DESKTOP; currentNav = BottomNavDest.CONTROLS }
                                    "media" -> { selectedControlTab = ControlTab.MEDIA; currentNav = BottomNavDest.CONTROLS }
                                    "gamepad" -> { selectedControlTab = ControlTab.GAMEPAD; currentNav = BottomNavDest.CONTROLS }
                                    "phone_mirror" -> { selectedControlTab = ControlTab.PHONE_MIRROR; currentNav = BottomNavDest.CONTROLS }
                                    "files" -> currentNav = BottomNavDest.TRANSFER
                                    "tv" -> currentNav = BottomNavDest.TV_MODE
                                }
                            }
                        )
                        BottomNavDest.CONTROLS -> ControlsHubScreen(
                            selectedTab = selectedControlTab,
                            onSelectTab = { selectedControlTab = it },
                            connection = container.connection,
                            dao = container.dao,
                            settings = settings,
                            onUpdateSensitivity = { v -> scope.launch { container.settingsStore.update { it.copy(touchpadSensitivity = v) } } },
                            onUpdateScrollSpeed = { v -> scope.launch { container.settingsStore.update { it.copy(scrollSpeed = v) } } }
                        )
                        BottomNavDest.TRANSFER -> FileTransferScreen(
                            connection = container.connection,
                            repo = container.fileTransfer,
                            dao = container.dao
                        )
                        BottomNavDest.TV_MODE -> TvModeScreen(
                            connection = container.connection,
                            fileRepo = container.fileTransfer,
                            dao = container.dao
                        )
                        BottomNavDest.SETTINGS -> SettingsScreen(
                            settings = settings,
                            deviceId = container.identity.deviceId,
                            pairedPcs = pairedPcs,
                            onUpdateSettings = { fn -> scope.launch { container.settingsStore.update(fn) } },
                            onRemovePairedPc = { id -> scope.launch { container.dao.deletePairedPc(id) } }
                        )
                    }
                }
            }
        }

        Scaffold(
            containerColor = NexusColors.Background,
            snackbarHost = { SnackbarHost(snackbarHostState) },
            bottomBar = {
                if (!useRail) {
                    Column {
                        HorizontalDivider(thickness = 1.dp, color = NexusColors.BorderSubtle)
                        NavigationBar(
                            containerColor = NexusColors.Surface,
                            tonalElevation = 0.dp
                        ) {
                            BottomNavDest.entries.forEach { dest ->
                                NavigationBarItem(
                                    selected = currentNav == dest,
                                    onClick = { currentNav = dest },
                                    icon = { Icon(dest.icon, dest.label) },
                                    label = {
                                        Text(
                                            text = dest.label,
                                            maxLines = 1,
                                            softWrap = false,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    },
                                    colors = NavigationBarItemDefaults.colors(
                                        selectedIconColor = NexusColors.AccentBlue,
                                        selectedTextColor = NexusColors.AccentBlue,
                                        indicatorColor = NexusColors.AccentBlue.copy(alpha = 0.16f),
                                        unselectedIconColor = NexusColors.TextSecondary,
                                        unselectedTextColor = NexusColors.TextSecondary
                                    )
                                )
                            }
                        }
                    }
                }
            }
        ) { innerPadding ->
            if (useRail) {
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                ) {
                    NavigationRail(
                        containerColor = NexusColors.Surface,
                        modifier = Modifier.fillMaxHeight()
                    ) {
                        BottomNavDest.entries.forEach { dest ->
                            NavigationRailItem(
                                selected = currentNav == dest,
                                onClick = { currentNav = dest },
                                icon = { Icon(dest.icon, dest.label) },
                                label = {
                                    Text(
                                        text = dest.label,
                                        maxLines = 1,
                                        softWrap = false
                                    )
                                },
                                colors = NavigationRailItemDefaults.colors(
                                    selectedIconColor = NexusColors.AccentBlue,
                                    selectedTextColor = NexusColors.AccentBlue,
                                    indicatorColor = NexusColors.AccentBlue.copy(alpha = 0.16f),
                                    unselectedIconColor = NexusColors.TextSecondary,
                                    unselectedTextColor = NexusColors.TextSecondary
                                )
                            )
                        }
                    }
                    VerticalDivider(thickness = 1.dp, color = NexusColors.BorderSubtle)
                    mainContent(Modifier.weight(1f))
                }
            } else {
                mainContent(Modifier.padding(innerPadding))
            }
        }
    }
}
