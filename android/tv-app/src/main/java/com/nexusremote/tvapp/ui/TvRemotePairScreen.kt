package com.nexusremote.tvapp.ui

import android.content.Intent
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Devices
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SettingsAccessibility
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nexusremote.core.network.ProtocolConstants
import com.nexusremote.core.ui.components.NexusCard
import com.nexusremote.core.ui.theme.NexusColors
import com.nexusremote.tvapp.server.TvReceiverServer
import com.nexusremote.tvapp.service.TvRemoteAccessibilityService

@Composable
fun TvRemotePairScreen(
    receiver: TvReceiverServer,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val connectedPhones by receiver.connectedClients.collectAsState()
    val trustedDevices by receiver.trustedStore.trustedDevices.collectAsState()
    val systemRemoteEnabled by TvRemoteAccessibilityService.isEnabledFlow.collectAsState()
    var refreshTick by remember { mutableIntStateOf(0) }

    val (qrPayload, qrBitmap) = remember(refreshTick) {
        val (payload, rawJson) = if (refreshTick == 0) {
            receiver.trustedStore.currentPairingQr(receiver.identity)
        } else {
            receiver.trustedStore.refreshPairingQr(receiver.identity)
        }
        payload to QrBitmapHelper.generateQrBitmap(rawJson, 512)
    }

    BackHandler(onBack = onBack)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(NexusColors.Background)
    ) {
        Surface(color = NexusColors.Surface) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Home")
                    }
                    Text("Phone & Desktop Remote Pairing", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                }

                Button(
                    onClick = { refreshTick++ },
                    colors = ButtonDefaults.buttonColors(containerColor = NexusColors.SurfaceElevated)
                ) {
                    Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("New Code / QR")
                }
            }
        }

        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(24.dp),
            horizontalArrangement = Arrangement.spacedBy(24.dp)
        ) {
            // Left: Scannable QR Code + 6-Digit PIN for Phone/Desktop pairing
            NexusCard(modifier = Modifier.weight(0.95f)) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(qrPayload.hostName, color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                    if (qrBitmap != null) {
                        Image(
                            bitmap = qrBitmap.asImageBitmap(),
                            contentDescription = "Scan QR to control TV",
                            modifier = Modifier
                                .size(210.dp)
                                .clip(RoundedCornerShape(14.dp))
                        )
                    }
                    Text(
                        text = "6-Digit Pairing Code: ${qrPayload.pairingToken}",
                        color = NexusColors.Success,
                        fontSize = 22.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 3.sp
                    )
                    Text(
                        "Wi-Fi: ${qrPayload.ips.joinToString()}  •  Port ${ProtocolConstants.CONTROL_PORT}",
                        color = NexusColors.AccentBlue,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium
                    )
                    Text(
                        "Scan QR in Nexus Mobile OR enter the 6-digit Pairing Code in Phone or Windows Desktop (TV Mode).",
                        color = NexusColors.TextSecondary,
                        fontSize = 12.sp,
                        lineHeight = 17.sp
                    )
                }
            }

            // Right: Outside-App Control Setup + Connected & Trusted Devices
            Column(
                modifier = Modifier.weight(1.05f),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                NexusCard(
                    borderColor = if (systemRemoteEnabled) NexusColors.Success else NexusColors.Warning
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            modifier = Modifier.weight(1f),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(
                                imageVector = if (systemRemoteEnabled) Icons.Default.CheckCircle else Icons.Default.SettingsAccessibility,
                                contentDescription = null,
                                tint = if (systemRemoteEnabled) NexusColors.Success else NexusColors.Warning
                            )
                            Column {
                                Text(
                                    text = if (systemRemoteEnabled) "Outside-App Remote: Active" else "Enable Outside-App Control",
                                    color = Color.White,
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 15.sp
                                )
                                Text(
                                    text = if (systemRemoteEnabled) {
                                        "Home, Back, OK, D-Pad, Virtual Mouse & Keyboard work across TV Launcher, YouTube & all apps."
                                    } else {
                                        "Turn ON 'Nexus Remote TV' in Android Accessibility Settings to control apps outside Nexus TV."
                                    },
                                    color = NexusColors.TextSecondary,
                                    fontSize = 12.sp
                                )
                            }
                        }

                        if (!systemRemoteEnabled) {
                            Button(
                                onClick = {
                                    runCatching {
                                        context.startActivity(
                                            Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
                                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                        )
                                    }
                                },
                                colors = ButtonDefaults.buttonColors(containerColor = NexusColors.AccentBlue)
                            ) {
                                Text("Enable")
                            }
                        }
                    }
                }

                NexusCard {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Icon(Icons.Default.PhoneAndroid, contentDescription = null, tint = NexusColors.Success)
                            Text(
                                "Connected Remotes (${connectedPhones.size})",
                                color = Color.White,
                                fontSize = 16.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                        if (connectedPhones.isEmpty()) {
                            Text("No phone or desktop client is connected yet.", color = NexusColors.TextSecondary, fontSize = 13.sp)
                        } else {
                            connectedPhones.forEach { client ->
                                Text(
                                    "• ${client.deviceName} (${client.remoteIp}) — Live",
                                    color = NexusColors.Success,
                                    fontSize = 14.sp
                                )
                            }
                        }
                    }
                }

                NexusCard(modifier = Modifier.weight(1f)) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Icon(Icons.Default.Devices, contentDescription = null, tint = NexusColors.AccentBlue)
                            Text(
                                "Trusted Paired Devices (${trustedDevices.size})",
                                color = Color.White,
                                fontSize = 16.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }

                        if (trustedDevices.isEmpty()) {
                            Text(
                                "Once paired, devices reconnect automatically over Wi-Fi without re-entering codes.",
                                color = NexusColors.TextSecondary,
                                fontSize = 13.sp
                            )
                        } else {
                            LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                items(trustedDevices, key = { it.deviceId }) { dev ->
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Column {
                                            Text(dev.deviceName, color = Color.White, fontWeight = FontWeight.Medium)
                                            Text(dev.deviceId.take(16) + "...", color = NexusColors.TextSecondary, fontSize = 11.sp)
                                        }
                                        IconButton(onClick = { receiver.trustedStore.revokeDevice(dev.deviceId) }) {
                                            Icon(Icons.Default.Delete, contentDescription = "Revoke", tint = NexusColors.Error)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
