package com.nexusremote.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.nexusremote.core.storage.NexusSettings
import com.nexusremote.core.storage.PairedPcEntity
import com.nexusremote.core.ui.components.NexusCard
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
        modifier = Modifier.fillMaxSize().padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Text("Settings", style = MaterialTheme.typography.titleLarge)
        }

        // General & Notifications
        item {
            NexusCard(modifier = Modifier.fillMaxWidth()) {
                Text("General", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(6.dp))
                SettingToggleRow(
                    title = "Transfer Notifications",
                    checked = settings.notificationsEnabled,
                    onCheckedChange = { c -> onUpdateSettings { it.copy(notificationsEnabled = c) } }
                )
                Text("Theme: Dark-First (NEXUS Charcoal)", style = MaterialTheme.typography.bodyMedium)
            }
        }

        // Connection
        item {
            NexusCard(modifier = Modifier.fillMaxWidth()) {
                Text("Connection", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(6.dp))
                SettingToggleRow(
                    title = "Automatic LAN Discovery (UDP 48777)",
                    checked = settings.lanDiscoveryEnabled,
                    onCheckedChange = { c -> onUpdateSettings { it.copy(lanDiscoveryEnabled = c) } }
                )
                SettingToggleRow(
                    title = "Automatic Connection Recovery",
                    checked = settings.autoReconnect,
                    onCheckedChange = { c -> onUpdateSettings { it.copy(autoReconnect = c) } }
                )
                Spacer(Modifier.height(6.dp))
                Text("Optional Remote Signaling URL (Off-LAN)", style = MaterialTheme.typography.labelMedium)
                OutlinedTextField(
                    value = signalingDraft,
                    onValueChange = { signalingDraft = it },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    placeholder = { Text("wss://signal.yourdomain.com") }
                )
                Spacer(Modifier.height(6.dp))
                OutlinedButton(onClick = {
                    onUpdateSettings { it.copy(remoteSignalingUrl = signalingDraft.trim()) }
                }) { Text("Save Remote URL") }
            }
        }

        // Performance (Budget device tuning)
        item {
            NexusCard(modifier = Modifier.fillMaxWidth()) {
                Text("Performance & Battery", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(6.dp))
                SettingToggleRow(
                    title = "Low-Power Mode (480p@15fps cap)",
                    checked = settings.lowPowerMode,
                    onCheckedChange = { c -> onUpdateSettings { it.copy(lowPowerMode = c) } }
                )
                Spacer(Modifier.height(6.dp))
                Text("Default Stream Quality Preset:", style = MaterialTheme.typography.labelMedium)
                Spacer(Modifier.height(4.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("LOW", "BALANCED", "HIGH", "AUTO").forEach { p ->
                        Button(
                            onClick = { onUpdateSettings { it.copy(streamQualityPreset = p) } },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = if (settings.streamQualityPreset == p) NexusColors.AccentBlue else NexusColors.SurfaceElevated
                            ),
                            modifier = Modifier.weight(1f)
                        ) { Text(p) }
                    }
                }
            }
        }

        // File Transfer
        item {
            NexusCard(modifier = Modifier.fillMaxWidth()) {
                Text("File Transfer", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(6.dp))
                Text("Conflict Policy:", style = MaterialTheme.typography.labelMedium)
                Spacer(Modifier.height(4.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("ask", "rename", "replace", "skip").forEach { pol ->
                        Button(
                            onClick = { onUpdateSettings { it.copy(defaultConflictPolicy = pol) } },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = if (settings.defaultConflictPolicy == pol) NexusColors.AccentBlue else NexusColors.SurfaceElevated
                            ),
                            modifier = Modifier.weight(1f)
                        ) { Text(pol.replaceFirstChar { it.uppercase() }) }
                    }
                }
            }
        }

        // Security & Trusted Devices
        item {
            NexusCard(modifier = Modifier.fillMaxWidth()) {
                Text("Security & Identity", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(4.dp))
                Text("Device ID: $deviceId", style = MaterialTheme.typography.labelSmall)
                Text("Keys stored in hardware Android Keystore (EC P-256 + AES-GCM).", style = MaterialTheme.typography.bodyMedium)
            }
        }

        items(pairedPcs, key = { it.hostId }) { pc ->
            NexusCard(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text(pc.hostName, style = MaterialTheme.typography.titleMedium)
                        Text(pc.certFingerprint.take(28) + "...", style = MaterialTheme.typography.labelSmall)
                    }
                    Button(
                        onClick = { onRemovePairedPc(pc.hostId) },
                        colors = ButtonDefaults.buttonColors(containerColor = NexusColors.Error)
                    ) { Text("Remove") }
                }
            }
        }

        // About
        item {
            NexusCard(modifier = Modifier.fillMaxWidth()) {
                Text("About NEXUS REMOTE", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(4.dp))
                Text("Version 1.0.0", style = MaterialTheme.typography.bodyMedium)
                Text("Privacy: Zero ads, zero analytics, zero cloud account required. All local control stays on your Wi-Fi.", style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

@Composable
private fun SettingToggleRow(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(title, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}
