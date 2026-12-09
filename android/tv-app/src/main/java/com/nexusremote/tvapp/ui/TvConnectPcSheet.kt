package com.nexusremote.tvapp.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nexusremote.core.network.ConnectionStatus
import com.nexusremote.core.network.NexusConnectionManager
import com.nexusremote.core.security.QrPairingParser
import com.nexusremote.core.storage.NexusDao
import com.nexusremote.core.ui.components.NexusCard
import com.nexusremote.core.ui.components.NexusErrorBanner
import com.nexusremote.core.ui.theme.NexusColors
import com.nexusremote.discovery.DiscoveredPc

/**
 * Reusable Windows PC selector & QR-JSON pairing panel for TV when acting as a PC client
 * (for PC -> TV screen mirroring and browsing/downloading files from Windows PC).
 */
@Composable
fun TvPcConnectionPanel(
    connection: NexusConnectionManager,
    discoveredHosts: List<DiscoveredPc>,
    dao: NexusDao,
    modifier: Modifier = Modifier
) {
    val pairedPcs by dao.observePairedPcs().collectAsState(initial = emptyList())
    val status by connection.status.collectAsState()
    val pcHosts = remember(discoveredHosts) {
        discoveredHosts.filterNot { it.osVersion.contains("Android TV", ignoreCase = true) }
    }

    var qrJsonInput by remember { mutableStateOf("") }
    var parseError by remember { mutableStateOf<String?>(null) }

    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        NexusCard {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Windows PC Connection", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                Text(
                    "Status: ${status.label}. Select a paired PC discovered on Wi-Fi, or paste the QR pairing payload from Nexus Remote Desktop.",
                    color = NexusColors.TextSecondary,
                    fontSize = 13.sp
                )
            }
        }

        if (parseError != null) {
            NexusErrorBanner(parseError!!)
        }

        if (pairedPcs.isNotEmpty() || pcHosts.isNotEmpty()) {
            LazyColumn(
                modifier = Modifier.weight(1f, fill = false),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(pairedPcs, key = { "paired_${it.hostId}" }) { paired ->
                    val liveMatch = pcHosts.firstOrNull { it.hostId == paired.hostId }
                    NexusCard {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(paired.hostName, color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                                Text(
                                    if (liveMatch != null) "Online on LAN • ${liveMatch.ipAddress}:${liveMatch.port}"
                                    else "Last IP • ${paired.lastIp}:${paired.port}",
                                    color = if (liveMatch != null) NexusColors.Success else NexusColors.TextSecondary,
                                    fontSize = 12.sp
                                )
                            }
                            Button(
                                onClick = {
                                    connection.connectToPairedPc(paired, liveMatch?.ipAddress)
                                },
                                enabled = status != ConnectionStatus.CONNECTING,
                                colors = ButtonDefaults.buttonColors(containerColor = NexusColors.AccentBlue)
                            ) {
                                Text(if (status == ConnectionStatus.CONNECTING) "Connecting..." else "Connect PC")
                            }
                        }
                    }
                }
            }
        }

        NexusCard {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Pair New Windows PC (Paste QR JSON)", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                OutlinedTextField(
                    value = qrJsonInput,
                    onValueChange = {
                        qrJsonInput = it
                        parseError = null
                    },
                    singleLine = true,
                    placeholder = { Text("""{"v":1,"hostId":"...","ips":["192.168..."],...}""") },
                    modifier = Modifier.fillMaxWidth()
                )
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(
                        onClick = {
                            val parsed = QrPairingParser.parse(qrJsonInput)
                            if (parsed.isSuccess) {
                                connection.pairWithQr(parsed.getOrThrow())
                                parseError = null
                            } else {
                                parseError = parsed.exceptionOrNull()?.message ?: "Invalid pairing JSON"
                            }
                        },
                        enabled = qrJsonInput.isNotBlank()
                    ) {
                        Text("Pair & Connect PC")
                    }
                    if (pcHosts.isNotEmpty()) {
                        OutlinedButton(onClick = {
                            parseError = "Found ${pcHosts.size} PC(s) on LAN (${pcHosts.joinToString { it.hostName }}). Open Nexus Remote on your PC -> Pair New Device to copy its QR JSON, or pair once from Phone/TV."
                        }) {
                            Text("LAN PCs: ${pcHosts.size}")
                        }
                    }
                }
            }
        }
    }
}
