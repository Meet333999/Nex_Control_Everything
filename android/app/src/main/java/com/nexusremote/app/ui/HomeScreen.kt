package com.nexusremote.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cast
import androidx.compose.material.icons.filled.Computer
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Gamepad
import androidx.compose.material.icons.filled.Keyboard
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Mouse
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Tv
import androidx.compose.material.icons.filled.WifiFind
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.nexusremote.core.network.ActiveHostSession
import com.nexusremote.core.network.ConnectionStatus
import com.nexusremote.core.storage.PairedPcEntity
import com.nexusremote.core.ui.components.NexusActionTile
import com.nexusremote.core.ui.components.NexusCard
import com.nexusremote.core.ui.components.NexusEmptyState
import com.nexusremote.core.ui.components.NexusIconBadge
import com.nexusremote.core.ui.components.NexusSectionHeader
import com.nexusremote.core.ui.components.NexusStatusPill
import com.nexusremote.core.ui.theme.NexusColors
import com.nexusremote.discovery.DiscoveredPc

data class QuickFeatureItem(
    val id: String,
    val title: String,
    val subtitle: String,
    val icon: ImageVector,
    val tint: Color
)

@Composable
fun HomeScreen(
    status: ConnectionStatus,
    activeHost: ActiveHostSession?,
    udpFastPathReady: Boolean,
    discoveredPcs: List<DiscoveredPc>,
    pairedPcs: List<PairedPcEntity>,
    remoteSignalingUrl: String,
    remoteSignalingStatus: String,
    onScanQr: () -> Unit,
    onPairPin: (DiscoveredPc, String) -> Unit,
    onProbeIp: (String) -> Unit,
    onPairRemoteCode: (String) -> Unit,
    onRefreshDiscovery: () -> Unit,
    onConnectPaired: (PairedPcEntity, String?) -> Unit,
    onDisconnect: () -> Unit,
    onOpenFeature: (String) -> Unit
) {
    var showManualIp by remember { mutableStateOf(false) }
    var showRemotePair by remember { mutableStateOf(false) }
    var remoteCodeDraft by remember { mutableStateOf("") }
    var manualIpTargetHostId by remember { mutableStateOf<String?>(null) }
    var manualIpDraft by remember { mutableStateOf("") }
    var directHostIpDraft by remember { mutableStateOf("") }
    var pinDialogHost by remember { mutableStateOf<DiscoveredPc?>(null) }
    var pinCodeDraft by remember { mutableStateOf("") }

    val statusColor = when (status) {
        ConnectionStatus.CONNECTED -> NexusColors.Success
        ConnectionStatus.PC_ONLINE -> NexusColors.Info
        ConnectionStatus.CONNECTING, ConnectionStatus.RECONNECTING -> NexusColors.Warning
        ConnectionStatus.CONNECTION_LOST, ConnectionStatus.PC_OFFLINE -> NexusColors.Error
    }

    val effectiveLabel = if (status == ConnectionStatus.PC_OFFLINE && discoveredPcs.isNotEmpty()) {
        ConnectionStatus.PC_ONLINE.label
    } else status.label

    val effectiveColor = if (status == ConnectionStatus.PC_OFFLINE && discoveredPcs.isNotEmpty()) {
        NexusColors.Info
    } else statusColor

    val features = remember {
        listOf(
            QuickFeatureItem("touchpad", "Touchpad", "Cursor & gestures", Icons.Default.Mouse, NexusColors.AccentBlue),
            QuickFeatureItem("keyboard", "Keyboard", "Type & shortcuts", Icons.Default.Keyboard, NexusColors.Info),
            QuickFeatureItem("desktop", "PC Screen", "View & control", Icons.Default.Cast, NexusColors.AccentViolet),
            QuickFeatureItem("phone_mirror", "Mirror Phone", "Project to PC", Icons.Default.PhoneAndroid, NexusColors.Success),
            QuickFeatureItem("files", "Files", "PC ↔ Phone", Icons.Default.FolderOpen, NexusColors.Warning),
            QuickFeatureItem("tv", "TV Mode", "Remote, cast, links", Icons.Default.Tv, NexusColors.AccentViolet),
            QuickFeatureItem("gamepad", "Gamepad", "Virtual controller", Icons.Default.Gamepad, NexusColors.Success),
            QuickFeatureItem("media", "Media", "Playback & volume", Icons.Default.MusicNote, NexusColors.AccentBlue)
        )
    }

    val featureRows = remember(features) { features.chunked(2) }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // Header
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "NEXUS REMOTE",
                        style = MaterialTheme.typography.headlineMedium,
                        color = NexusColors.TextPrimary,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "Private, ad-free PC & TV control",
                        style = MaterialTheme.typography.labelMedium,
                        color = NexusColors.TextMuted
                    )
                }
                NexusStatusPill(label = effectiveLabel, color = effectiveColor)
            }
        }

        // Hero Connection Card
        item {
            if (activeHost != null && status == ConnectionStatus.CONNECTED) {
                NexusCard(
                    modifier = Modifier.fillMaxWidth(),
                    containerColor = NexusColors.Success.copy(alpha = 0.08f),
                    borderColor = NexusColors.Success.copy(alpha = 0.45f),
                    contentPadding = PaddingValues(16.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        NexusIconBadge(
                            icon = Icons.Default.Computer,
                            tint = NexusColors.Success,
                            size = 44.dp,
                            iconSize = 24.dp
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = activeHost.hostName,
                                style = MaterialTheme.typography.titleLarge,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = "${activeHost.ip}:${activeHost.port} • ${if (udpFastPathReady) "UDP Fast-Path" else "TLS WebSocket"}",
                                style = MaterialTheme.typography.bodyMedium,
                                color = NexusColors.TextSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    Spacer(Modifier.height(14.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = { onOpenFeature("touchpad") },
                            modifier = Modifier.weight(1f).height(44.dp),
                            shape = RoundedCornerShape(10.dp)
                        ) {
                            Icon(Icons.Default.Mouse, null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Open Touchpad", maxLines = 1)
                        }
                        OutlinedButton(
                            onClick = onDisconnect,
                            modifier = Modifier.height(44.dp),
                            shape = RoundedCornerShape(10.dp),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = NexusColors.Error)
                        ) {
                            Text("Disconnect", maxLines = 1)
                        }
                    }
                }
            } else {
                NexusCard(
                    modifier = Modifier.fillMaxWidth(),
                    contentPadding = PaddingValues(16.dp)
                ) {
                    Text(
                        text = "Connect to your PC or TV",
                        style = MaterialTheme.typography.titleLarge
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = "Scan the QR code shown on NEXUS REMOTE Desktop, or select a nearby device below.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = NexusColors.TextSecondary
                    )
                    Spacer(Modifier.height(14.dp))
                    Button(
                        onClick = onScanQr,
                        modifier = Modifier.fillMaxWidth().height(48.dp),
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Icon(Icons.Default.QrCodeScanner, null, modifier = Modifier.size(20.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Pair via QR Code", fontWeight = FontWeight.SemiBold)
                    }
                    Spacer(Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = { showManualIp = !showManualIp },
                            modifier = Modifier.weight(1f).height(40.dp),
                            shape = RoundedCornerShape(10.dp)
                        ) {
                            Icon(Icons.Default.WifiFind, null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(if (showManualIp) "Hide IP" else "Enter IP", maxLines = 1)
                        }
                        if (remoteSignalingUrl.isNotBlank()) {
                            OutlinedButton(
                                onClick = { showRemotePair = !showRemotePair },
                                modifier = Modifier.weight(1f).height(40.dp),
                                shape = RoundedCornerShape(10.dp)
                            ) {
                                Icon(Icons.Default.Language, null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(if (showRemotePair) "Hide Code" else "Remote Code", maxLines = 1)
                            }
                        }
                    }

                    if (showManualIp) {
                        Spacer(Modifier.height(12.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            OutlinedTextField(
                                value = directHostIpDraft,
                                onValueChange = { directHostIpDraft = it },
                                modifier = Modifier.weight(1f),
                                singleLine = true,
                                placeholder = { Text("192.168.1.50") },
                                label = { Text("Wi-Fi IP Address") }
                            )
                            Button(
                                onClick = { onProbeIp(directHostIpDraft.trim()) },
                                enabled = directHostIpDraft.isNotBlank(),
                                modifier = Modifier.height(52.dp),
                                shape = RoundedCornerShape(10.dp)
                            ) { Text("Find") }
                        }
                    }

                    if (showRemotePair && remoteSignalingUrl.isNotBlank()) {
                        Spacer(Modifier.height(12.dp))
                        Text(
                            text = "Relay status: $remoteSignalingStatus",
                            style = MaterialTheme.typography.labelSmall,
                            color = NexusColors.TextMuted
                        )
                        Spacer(Modifier.height(6.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            OutlinedTextField(
                                value = remoteCodeDraft,
                                onValueChange = { remoteCodeDraft = it },
                                modifier = Modifier.weight(1f),
                                singleLine = true,
                                placeholder = { Text("6-digit PC code") }
                            )
                            Button(
                                onClick = { onPairRemoteCode(remoteCodeDraft) },
                                enabled = remoteCodeDraft.isNotBlank(),
                                modifier = Modifier.height(52.dp),
                                shape = RoundedCornerShape(10.dp)
                            ) { Text("Pair") }
                        }
                    }
                }
            }
        }

        // Quick Controls (2-column dynamic rows; never clips on small phones or large fonts)
        item {
            NexusSectionHeader(
                title = "Quick Controls",
                subtitle = "Jump directly to any remote tool"
            )
        }
        items(featureRows.size) { rowIndex ->
            val pair = featureRows[rowIndex]
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                pair.forEach { feat ->
                    NexusActionTile(
                        title = feat.title,
                        subtitle = feat.subtitle,
                        icon = feat.icon,
                        tint = feat.tint,
                        onClick = { onOpenFeature(feat.id) },
                        modifier = Modifier.weight(1f)
                    )
                }
                if (pair.size == 1) {
                    Spacer(Modifier.weight(1f))
                }
            }
        }

        // Nearby Devices
        item {
            NexusSectionHeader(
                title = "Nearby PCs & TVs",
                subtitle = "Auto-discovered on local Wi-Fi",
                action = {
                    IconButton(onClick = onRefreshDiscovery) {
                        Icon(
                            Icons.Default.Refresh,
                            contentDescription = "Refresh LAN Discovery",
                            tint = NexusColors.AccentBlue
                        )
                    }
                }
            )
        }

        if (discoveredPcs.isEmpty()) {
            item {
                NexusEmptyState(
                    icon = Icons.Default.Computer,
                    title = "Searching Wi-Fi...",
                    subtitle = "Open NEXUS REMOTE on your Windows PC or Android TV on the same Wi-Fi, or tap Enter IP above."
                )
            }
        } else {
            items(discoveredPcs, key = { it.hostId }) { pc ->
                val paired = pairedPcs.firstOrNull { it.hostId == pc.hostId }
                val isTv = pc.osVersion.contains("TV", ignoreCase = true)
                NexusCard(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        NexusIconBadge(
                            icon = if (isTv) Icons.Default.Tv else Icons.Default.Computer,
                            tint = if (isTv) NexusColors.AccentViolet else NexusColors.AccentBlue,
                            size = 40.dp
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = pc.hostName,
                                style = MaterialTheme.typography.titleMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = "${if (isTv) "Android TV" else "Windows PC"} • ${pc.ipAddress}",
                                style = MaterialTheme.typography.labelSmall,
                                color = NexusColors.TextMuted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        if (paired != null) {
                            Button(
                                onClick = { onConnectPaired(paired, pc.ipAddress) },
                                shape = RoundedCornerShape(10.dp)
                            ) { Text("Connect") }
                        } else {
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                OutlinedButton(
                                    onClick = {
                                        pinDialogHost = pc
                                        pinCodeDraft = ""
                                    },
                                    shape = RoundedCornerShape(10.dp),
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                                ) { Text("PIN") }
                                Button(
                                    onClick = onScanQr,
                                    shape = RoundedCornerShape(10.dp),
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                                ) { Text("QR") }
                            }
                        }
                    }
                }
            }
        }

        // Previously Paired Devices
        if (pairedPcs.isNotEmpty()) {
            item {
                NexusSectionHeader(
                    title = "Saved Devices",
                    subtitle = "Previously paired PCs and TVs"
                )
            }
            items(pairedPcs, key = { "paired_${it.hostId}" }) { pc ->
                val onlineMatch = discoveredPcs.firstOrNull { it.hostId == pc.hostId }
                NexusCard(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        NexusIconBadge(
                            icon = Icons.Default.Computer,
                            tint = if (onlineMatch != null) NexusColors.Success else NexusColors.TextMuted,
                            size = 38.dp
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = pc.hostName,
                                style = MaterialTheme.typography.titleMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = if (onlineMatch != null) "Online • ${onlineMatch.ipAddress}" else "Last IP • ${pc.lastIp}",
                                style = MaterialTheme.typography.labelSmall,
                                color = if (onlineMatch != null) NexusColors.Success else NexusColors.TextMuted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            OutlinedButton(
                                onClick = {
                                    manualIpTargetHostId = if (manualIpTargetHostId == pc.hostId) null else pc.hostId
                                    manualIpDraft = pc.lastIp
                                },
                                shape = RoundedCornerShape(10.dp),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                            ) { Text("IP") }
                            Button(
                                onClick = { onConnectPaired(pc, onlineMatch?.ipAddress) },
                                shape = RoundedCornerShape(10.dp),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                            ) { Text("Connect") }
                        }
                    }
                    if (manualIpTargetHostId == pc.hostId) {
                        Spacer(Modifier.height(10.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            OutlinedTextField(
                                value = manualIpDraft,
                                onValueChange = { manualIpDraft = it },
                                modifier = Modifier.weight(1f),
                                singleLine = true,
                                placeholder = { Text("192.168.1.x") }
                            )
                            Button(
                                onClick = {
                                    onConnectPaired(pc, manualIpDraft.trim())
                                    manualIpTargetHostId = null
                                },
                                shape = RoundedCornerShape(10.dp)
                            ) { Text("Go") }
                        }
                    }
                }
            }
        }
    }

    pinDialogHost?.let { host ->
        AlertDialog(
            onDismissRequest = { pinDialogHost = null },
            containerColor = NexusColors.Surface,
            title = { Text("Pair with ${host.hostName}") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        "Enter the 6-digit pairing code shown on ${host.hostName} (${host.ipAddress}):",
                        style = MaterialTheme.typography.bodyMedium,
                        color = NexusColors.TextSecondary
                    )
                    OutlinedTextField(
                        value = pinCodeDraft,
                        onValueChange = { pinCodeDraft = it },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        placeholder = { Text("6-digit PIN") }
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        onPairPin(host, pinCodeDraft)
                        pinDialogHost = null
                    },
                    enabled = pinCodeDraft.isNotBlank(),
                    shape = RoundedCornerShape(10.dp)
                ) { Text("Pair & Connect") }
            },
            dismissButton = {
                TextButton(onClick = { pinDialogHost = null }) { Text("Cancel") }
            }
        )
    }
}
