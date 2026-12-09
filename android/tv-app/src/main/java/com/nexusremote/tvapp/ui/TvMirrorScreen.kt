package com.nexusremote.tvapp.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Computer
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nexusremote.core.network.ConnectionStatus
import com.nexusremote.core.network.NexusConnectionManager
import com.nexusremote.core.storage.NexusDao
import com.nexusremote.core.ui.components.NexusCard
import com.nexusremote.core.ui.theme.NexusColors
import com.nexusremote.discovery.DiscoveredPc
import com.nexusremote.screenmirroring.RemoteDesktopScreen
import com.nexusremote.tvapp.server.TvReceiverServer

enum class MirrorSourceMode { PHONE, PC }

@Composable
fun TvMirrorScreen(
    receiver: TvReceiverServer,
    pcConnection: NexusConnectionManager,
    discoveredHosts: List<DiscoveredPc>,
    dao: NexusDao,
    initialMode: MirrorSourceMode = MirrorSourceMode.PHONE,
    onBack: () -> Unit
) {
    var mode by remember { mutableStateOf(initialMode) }
    val phoneFrame by receiver.phoneMirrorFrame.collectAsState()
    val phoneMirrorActive by receiver.phoneMirrorActive.collectAsState()
    val connectedPhones by receiver.connectedClients.collectAsState()
    val pcStatus by pcConnection.status.collectAsState()

    BackHandler(onBack = onBack)

    val qrBitmap = remember(receiver.identity.hostId, connectedPhones.size) {
        val (_, qrJson) = receiver.trustedStore.currentPairingQr(receiver.identity)
        QrBitmapHelper.generateQrBitmap(qrJson, 420)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(NexusColors.Background)
    ) {
        // Top Mirror Toolbar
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
                    Text("Screen Mirror", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                }

                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(
                        onClick = { mode = MirrorSourceMode.PHONE },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (mode == MirrorSourceMode.PHONE) NexusColors.AccentBlue else NexusColors.SurfaceElevated
                        )
                    ) {
                        Icon(Icons.Default.PhoneAndroid, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Mirror from Phone")
                    }

                    Button(
                        onClick = { mode = MirrorSourceMode.PC },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (mode == MirrorSourceMode.PC) NexusColors.AccentBlue else NexusColors.SurfaceElevated
                        )
                    ) {
                        Icon(Icons.Default.Computer, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Mirror from PC")
                    }
                }
            }
        }

        // Body
        when (mode) {
            MirrorSourceMode.PHONE -> {
                if (phoneMirrorActive && phoneFrame != null) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(Color.Black),
                        contentAlignment = Alignment.Center
                    ) {
                        Image(
                            bitmap = phoneFrame!!.asImageBitmap(),
                            contentDescription = "Phone Screen Mirror",
                            contentScale = ContentScale.Fit,
                            modifier = Modifier.fillMaxSize()
                        )

                        Row(
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .padding(16.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(Color.Black.copy(alpha = 0.65f))
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Text(
                                text = connectedPhones.firstOrNull()?.deviceName ?: "Phone Mirror Active",
                                color = Color.White,
                                fontSize = 13.sp
                            )
                            Button(
                                onClick = { receiver.stopPhoneMirrorDisplay() },
                                colors = ButtonDefaults.buttonColors(containerColor = NexusColors.Error)
                            ) {
                                Icon(Icons.Default.Stop, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Hide")
                            }
                        }
                    }
                } else {
                    Row(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(24.dp),
                        horizontalArrangement = Arrangement.spacedBy(24.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        NexusCard(modifier = Modifier.weight(1.2f)) {
                            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                Text("Mirror Phone Screen to TV", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                                Text(
                                    if (connectedPhones.isNotEmpty()) {
                                        "Connected to ${connectedPhones.joinToString { it.deviceName }}.\nOn your phone, go to Controls → Screen Mirror / Cast Phone to PC and tap Start Projection."
                                    } else {
                                        "1. Open Nexus Remote on your Android Phone.\n2. Tap Scan QR (or select '${receiver.identity.hostName}' on Wi-Fi).\n3. Open Screen Projection to mirror your phone screen here in real time."
                                    },
                                    color = NexusColors.TextSecondary,
                                    fontSize = 14.sp,
                                    lineHeight = 20.sp
                                )
                                Text(
                                    "TV LAN IPs: ${receiver.trustedStore.collectLocalIpv4Addresses().joinToString().ifEmpty { "Connecting Wi-Fi..." }}",
                                    color = NexusColors.AccentBlue,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Medium
                                )
                            }
                        }

                        if (qrBitmap != null) {
                            NexusCard(modifier = Modifier.weight(0.8f)) {
                                Column(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Image(
                                        bitmap = qrBitmap.asImageBitmap(),
                                        contentDescription = "TV Pairing QR",
                                        modifier = Modifier
                                            .size(220.dp)
                                            .clip(RoundedCornerShape(12.dp))
                                    )
                                    Text("Scan from Phone to Connect", color = NexusColors.TextSecondary, fontSize = 13.sp)
                                }
                            }
                        }
                    }
                }
            }

            MirrorSourceMode.PC -> {
                if (pcStatus == ConnectionStatus.CONNECTED) {
                    Box(modifier = Modifier.fillMaxSize()) {
                        RemoteDesktopScreen(
                            connection = pcConnection,
                            initialPreset = "HIGH",
                            lowPowerMode = false,
                            onExitFullscreen = onBack
                        )
                    }
                } else {
                    Box(modifier = Modifier.fillMaxSize().padding(24.dp)) {
                        TvPcConnectionPanel(
                            connection = pcConnection,
                            discoveredHosts = discoveredHosts,
                            dao = dao,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            }
        }
    }
}
