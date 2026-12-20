package com.nexusremote.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Computer
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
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
import com.nexusremote.core.storage.NexusSettings
import com.nexusremote.core.storage.PairedPcEntity
import com.nexusremote.core.ui.components.NexusCard
import com.nexusremote.core.ui.components.NexusChip
import com.nexusremote.core.ui.components.NexusEmptyState
import com.nexusremote.core.ui.components.NexusIconBadge
import com.nexusremote.core.ui.theme.NexusColors

@Composable
fun SettingsScreen(
    settings: NexusSettings,
    deviceId: String,
    pairedPcs: List<PairedPcEntity>,
    onUpdateSettings: ((NexusSettings) -> NexusSettings) -> Unit,
    onRemovePairedPc: (String) -> Unit
) {
    var signalingDraft by remember(settings.remoteSignalingUrl) { mutableStateOf(settings.remoteSignalingUrl) }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Column {
                Text("Settings", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
                Text(
                    "Tune performance, connectivity, and device trust",
                    style = MaterialTheme.typography.labelMedium,
                    color = NexusColors.TextMuted
                )
            }
        }

        // Connection
        item {
            NexusCard(modifier = Modifier.fillMaxWidth()) {
                SettingsCardHeader("Connection", Icons.Default.Wifi, NexusColors.AccentBlue)
                Spacer(Modifier.height(10.dp))
                SettingToggleRow(
                    title = "Auto LAN Discovery",
                    subtitle = "Find PCs and TVs on UDP 48777",
                    checked = settings.lanDiscoveryEnabled,
                    onCheckedChange = { c -> onUpdateSettings { it.copy(lanDiscoveryEnabled = c) } }
                )
                HorizontalDivider(color = NexusColors.BorderSubtle)
                SettingToggleRow(
                    title = "Auto Reconnect",
                    subtitle = "Recover session if Wi-Fi drops briefly",
                    checked = settings.autoReconnect,
                    onCheckedChange = { c -> onUpdateSettings { it.copy(autoReconnect = c) } }
                )
                HorizontalDivider(color = NexusColors.BorderSubtle)
                SettingToggleRow(
                    title = "Transfer Notifications",
                    subtitle = "Show status alerts for file uploads & downloads",
                    checked = settings.notificationsEnabled,
                    onCheckedChange = { c -> onUpdateSettings { it.copy(notificationsEnabled = c) } }
                )
                Spacer(Modifier.height(10.dp))
                Text("Optional Remote Signaling URL (Off-LAN)", style = MaterialTheme.typography.labelMedium)
                Spacer(Modifier.height(6.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedTextField(
                        value = signalingDraft,
                        onValueChange = { signalingDraft = it },
                        modifier = Modifier.weight(1f),
                        singleLine = true,
                        placeholder = { Text("wss://signal.yourdomain.com") }
                    )
                    Button(
                        onClick = { onUpdateSettings { it.copy(remoteSignalingUrl = signalingDraft.trim()) } },
                        modifier = Modifier.height(52.dp),
                        shape = RoundedCornerShape(10.dp)
                    ) { Text("Save") }
                }
            }
        }

        // Performance (Budget device tuning)
        item {
            NexusCard(modifier = Modifier.fillMaxWidth()) {
                SettingsCardHeader("Performance & Battery", Icons.Default.Speed, NexusColors.Success)
                Spacer(Modifier.height(10.dp))
                SettingToggleRow(
                    title = "Low-Power Mode",
                    subtitle = "Caps mirroring at 480p 15fps for budget phones",
                    checked = settings.lowPowerMode,
                    onCheckedChange = { c -> onUpdateSettings { it.copy(lowPowerMode = c) } }
                )
                Spacer(Modifier.height(10.dp))
                Text("Default Stream Quality", style = MaterialTheme.typography.labelMedium)
                Spacer(Modifier.height(8.dp))
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    val presets = listOf("LOW" to "Low", "BALANCED" to "Balanced", "HIGH" to "High", "AUTO" to "Auto")
                    items(presets) { (value, label) ->
                        NexusChip(
                            label = label,
                            selected = settings.streamQualityPreset == value,
                            onClick = { onUpdateSettings { it.copy(streamQualityPreset = value) } },
                            accentColor = NexusColors.Success
                        )
                    }
                }
            }
        }

        // File Transfer
        item {
            NexusCard(modifier = Modifier.fillMaxWidth()) {
                SettingsCardHeader("File Transfer", Icons.Default.Folder, NexusColors.Warning)
                Spacer(Modifier.height(10.dp))
                Text("When a file already exists on PC", style = MaterialTheme.typography.labelMedium)
                Spacer(Modifier.height(8.dp))
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    val policies = listOf("ask" to "Ask", "rename" to "Rename", "replace" to "Replace", "skip" to "Skip")
                    items(policies) { (value, label) ->
                        NexusChip(
                            label = label,
                            selected = settings.defaultConflictPolicy == value,
                            onClick = { onUpdateSettings { it.copy(defaultConflictPolicy = value) } },
                            accentColor = NexusColors.Warning
                        )
                    }
                }
            }
        }

        // Security & Paired Devices
        item {
            NexusCard(modifier = Modifier.fillMaxWidth()) {
                SettingsCardHeader("Security & Identity", Icons.Default.Security, NexusColors.AccentViolet)
                Spacer(Modifier.height(8.dp))
                Text(
                    text = "Device ID: $deviceId",
                    style = MaterialTheme.typography.labelSmall,
                    color = NexusColors.TextMuted
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "Keys are stored in hardware-backed Android Keystore (EC P-256 + TLS cert pinning).",
                    style = MaterialTheme.typography.bodyMedium,
                    color = NexusColors.TextSecondary
                )
            }
        }

        item {
            Text(
                text = "Paired Devices (${pairedPcs.size})",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
            )
        }

        if (pairedPcs.isEmpty()) {
            item {
                NexusEmptyState(
                    icon = Icons.Default.Computer,
                    title = "No paired devices yet",
                    subtitle = "Scan a QR code on the Home tab to save a trusted PC or TV."
                )
            }
        } else {
            items(pairedPcs, key = { it.hostId }) { pc ->
                NexusCard(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        NexusIconBadge(icon = Icons.Default.Computer, tint = NexusColors.AccentViolet, size = 36.dp)
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = pc.hostName,
                                style = MaterialTheme.typography.titleMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = pc.certFingerprint.take(28) + "...",
                                style = MaterialTheme.typography.labelSmall,
                                color = NexusColors.TextMuted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Button(
                            onClick = { onRemovePairedPc(pc.hostId) },
                            shape = RoundedCornerShape(10.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = NexusColors.Error.copy(alpha = 0.16f),
                                contentColor = NexusColors.Error
                            ),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                        ) { Text("Remove") }
                    }
                }
            }
        }

        // About
        item {
            NexusCard(modifier = Modifier.fillMaxWidth()) {
                SettingsCardHeader("About NEXUS REMOTE", Icons.Default.Info, NexusColors.Info)
                Spacer(Modifier.height(8.dp))
                Text("Version 1.0.0", style = MaterialTheme.typography.bodyMedium)
                Spacer(Modifier.height(2.dp))
                Text(
                    "Zero ads, zero analytics, zero forced cloud account. Local control stays directly on your Wi-Fi network.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = NexusColors.TextSecondary
                )
            }
        }
    }
}

@Composable
private fun SettingsCardHeader(title: String, icon: ImageVector, tint: Color) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        NexusIconBadge(icon = icon, tint = tint, size = 32.dp, iconSize = 17.dp)
        Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun SettingToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(subtitle, style = MaterialTheme.typography.labelSmall, color = NexusColors.TextMuted)
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = NexusColors.TextPrimary,
                checkedTrackColor = NexusColors.AccentBlue
            )
        )
    }
}
