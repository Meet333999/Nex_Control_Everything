package com.nexusremote.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cast
import androidx.compose.material.icons.filled.Computer
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Gamepad
import androidx.compose.material.icons.filled.Keyboard
import androidx.compose.material.icons.filled.Mouse
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Tv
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import com.nexusremote.core.network.ActiveHostSession
import com.nexusremote.core.network.ConnectionStatus
import com.nexusremote.core.storage.PairedPcEntity
import com.nexusremote.core.ui.components.NexusCard
import com.nexusremote.core.ui.components.NexusEmptyState
import com.nexusremote.core.ui.components.NexusSectionHeader
import com.nexusremote.core.ui.components.NexusStatusPill
import com.nexusremote.core.ui.theme.NexusColors
import com.nexusremote.discovery.DiscoveredPc

data class QuickFeatureItem(
    val id: String,
    val title: String,
    val icon: ImageVector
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

    val features = listOf(
        QuickFeatureItem("touchpad", "Touchpad", Icons.Default.Mouse),
        QuickFeatureItem("keyboard", "Keyboard", Icons.Default.Keyboard),
        QuickFeatureItem("desktop", "Remote Desktop", Icons.Default.Cast),
        QuickFeatureItem("files", "File Transfer", Icons.Default.FolderOpen),
        QuickFeatureItem("tv", "TV Mode", Icons.Default.Tv),
        QuickFeatureItem("gamepad", "Game Controller", Icons.Default.Gamepad),
        QuickFeatureItem("media", "Media Control", Icons.Default.MusicNote)
    )

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text("NEXUS REMOTE", style = MaterialTheme.typography.headlineMedium, color = NexusColors.AccentBlue)
                    Text("Ad-Free PC Control", style = MaterialTheme.typography.labelMedium)
                }
                NexusStatusPill(label = effectiveLabel, color = effectiveColor)
            }
        }

        // Active Connection Banner
        if (activeHost != null && status == ConnectionStatus.CONNECTED) {
            item {
                NexusCard(
                    modifier = Modifier.fillMaxWidth(),
                    borderColor = NexusColors.Success.copy(alpha = 0.6f)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column {
                            Text("Connected to ${activeHost.hostName}", style = MaterialTheme.typography.titleMedium)
                            Text(
                                "${activeHost.ip}:${activeHost.port} • ${if (udpFastPathReady) "UDP Fast-Path" else "TLS WebSocket"}",
                                style = MaterialTheme.typography.bodyMedium
                            )
                        }
                        Button(
                            onClick = onDisconnect,
                            colors = ButtonDefaults.buttonColors(containerColor = NexusColors.Error)
                        ) { Text("Disconnect") }
                    }
                }
            }
        }

        // Quick Pair CTA
        item {
            Button(
                onClick = onScanQr,
                modifier = Modifier.fillMaxWidth().height(52.dp)
            ) {
                Icon(Icons.Default.QrCodeScanner, null)
                Spacer(Modifier.width(8.dp))
                Text("Pair PC via QR Code")
            }
        }

        if (remoteSignalingUrl.isNotBlank()) {
            item {
                NexusCard(modifier = Modifier.fillMaxWidth()) {
                    Text("Remote Internet Pairing ($remoteSignalingStatus)", style = MaterialTheme.typography.titleMedium)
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
                        Button(onClick = { onPairRemoteCode(remoteCodeDraft) }) { Text("Pair") }
                    }
                }
            }
        }

        // Nearby PCs & Android TVs
        item {
            NexusSectionHeader(
                title = "Nearby PCs & TVs",
                action = {
                    IconButton(onClick = onRefreshDiscovery) {
                        Icon(Icons.Default.Refresh, "Refresh LAN Discovery", tint = NexusColors.AccentBlue)
                    }
                }
            )
        }

        item {
            NexusCard(modifier = Modifier.fillMaxWidth()) {
                Text("Add TV / PC by Wi-Fi IP", style = MaterialTheme.typography.titleSmall)
                Spacer(Modifier.height(6.dp))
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
                        placeholder = { Text("192.168.1.x") }
                    )
                    Button(
                        onClick = { onProbeIp(directHostIpDraft.trim()) },
                        enabled = directHostIpDraft.isNotBlank()
                    ) { Text("Find") }
                }
            }
        }

        if (discoveredPcs.isEmpty()) {
            item {
                NexusEmptyState(
                    icon = Icons.Default.Computer,
                    title = "Searching Wi-Fi for PCs & TVs...",
                    subtitle = "Open NEXUS REMOTE on your Windows PC or Android TV on the same Wi-Fi, tap Find IP, or scan the Pairing QR Code."
                )
            }
        } else {
            items(discoveredPcs, key = { it.hostId }) { pc ->
                val paired = pairedPcs.firstOrNull { it.hostId == pc.hostId }
                val isTv = pc.osVersion.contains("TV", ignoreCase = true)
                NexusCard(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(pc.hostName, style = MaterialTheme.typography.titleMedium)
                                NexusStatusPill(
                                    label = if (isTv) "Android TV" else "PC",
                                    color = if (isTv) NexusColors.AccentViolet else NexusColors.AccentBlue
                                )
                            }
                            Text("${pc.ipAddress} • ${if (paired != null) "Paired" else "New Device"}", style = MaterialTheme.typography.bodyMedium)
                        }
                        if (paired != null) {
                            Button(onClick = { onConnectPaired(paired, pc.ipAddress) }) { Text("Connect") }
                        } else {
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                OutlinedButton(onClick = {
                                    pinDialogHost = pc
                                    pinCodeDraft = ""
                                }) { Text("PIN") }
                                OutlinedButton(onClick = onScanQr) { Text("QR") }
                            }
                        }
                    }
                }
            }
        }

        // Previously Paired PCs
        if (pairedPcs.isNotEmpty()) {
            item {
                NexusSectionHeader(title = "Paired PCs")
            }
            items(pairedPcs, key = { "paired_${it.hostId}" }) { pc ->
                val onlineMatch = discoveredPcs.firstOrNull { it.hostId == pc.hostId }
                NexusCard(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(pc.hostName, style = MaterialTheme.typography.titleMedium)
                            Text(
                                if (onlineMatch != null) "Online (${onlineMatch.ipAddress})" else "Last IP: ${pc.lastIp}",
                                style = MaterialTheme.typography.bodyMedium,
                                color = if (onlineMatch != null) NexusColors.Success else NexusColors.TextSecondary
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            OutlinedButton(onClick = {
                                manualIpTargetHostId = if (manualIpTargetHostId == pc.hostId) null else pc.hostId
                                manualIpDraft = pc.lastIp
                            }) { Text("IP") }
                            Button(onClick = { onConnectPaired(pc, onlineMatch?.ipAddress) }) {
                                Text("Connect")
                            }
                        }
                    }
                    if (manualIpTargetHostId == pc.hostId) {
                        Spacer(Modifier.height(8.dp))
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
                            Button(onClick = {
                                onConnectPaired(pc, manualIpDraft.trim())
                                manualIpTargetHostId = null
                            }) { Text("Go") }
                        }
                    }
                }
            }
        }

        // Quick Feature Cards
        item {
            NexusSectionHeader(title = "Quick Controls")
        }
        item {
            LazyVerticalGrid(
                columns = GridCells.Fixed(2),
                modifier = Modifier.height(330.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                userScrollEnabled = false
            ) {
                items(features, key = { it.id }) { feat ->
                    NexusCard(
                        modifier = Modifier.fillMaxWidth(),
                        onClick = { onOpenFeature(feat.id) }
                    ) {
                        Icon(
                            imageVector = feat.icon,
                            contentDescription = feat.title,
                            tint = NexusColors.AccentBlue,
                            modifier = Modifier.size(26.dp)
                        )
                        Spacer(Modifier.height(8.dp))
                        Text(feat.title, style = MaterialTheme.typography.titleMedium)
                    }
                }
            }
        }
    }

    pinDialogHost?.let { host ->
        AlertDialog(
            onDismissRequest = { pinDialogHost = null },
            title = { Text("Pair with ${host.hostName}") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Enter the 6-digit Pairing Code displayed on ${host.hostName} (${host.ipAddress}):")
                    OutlinedTextField(
                        value = pinCodeDraft,
                        onValueChange = { pinCodeDraft = it },
                        singleLine = true,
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
                    enabled = pinCodeDraft.isNotBlank()
                ) { Text("Pair & Connect") }
            },
            dismissButton = {
                TextButton(onClick = { pinDialogHost = null }) { Text("Cancel") }
            }
        )
    }
}
