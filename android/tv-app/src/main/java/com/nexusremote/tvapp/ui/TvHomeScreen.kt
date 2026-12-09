package com.nexusremote.tvapp.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cast
import androidx.compose.material.icons.filled.FolderCopy
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nexusremote.core.network.ConnectionStatus
import com.nexusremote.core.ui.components.NexusStatusPill
import com.nexusremote.core.ui.theme.NexusColors

@Composable
fun TvHomeScreen(
    hostName: String,
    pairingPin: String,
    systemRemoteEnabled: Boolean,
    localIps: List<String>,
    connectedPhoneNames: List<String>,
    pcStatus: ConnectionStatus,
    receivedFileCount: Int,
    onOpenScreenMirror: () -> Unit,
    onOpenFileTransfer: () -> Unit,
    onOpenAdBlockBrowser: () -> Unit,
    onOpenRemoteControl: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(NexusColors.Background)
            .padding(horizontal = 32.dp, vertical = 24.dp),
        verticalArrangement = Arrangement.SpaceBetween
    ) {
        // Header Row
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column {
                Text(
                    text = "NEXUS REMOTE TV",
                    color = Color.White,
                    fontSize = 26.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 1.sp
                )
                Text(
                    text = "$hostName  •  Wi-Fi IP: ${localIps.joinToString().ifEmpty { "Unavailable" }}  •  PIN: $pairingPin",
                    color = NexusColors.TextSecondary,
                    fontSize = 13.sp
                )
            }

            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                NexusStatusPill(
                    label = if (systemRemoteEnabled) "System Control: ON" else "In-App Only (Setup)",
                    color = if (systemRemoteEnabled) NexusColors.Success else NexusColors.Warning
                )
                NexusStatusPill(
                    label = if (connectedPhoneNames.isNotEmpty()) {
                        "Remote: ${connectedPhoneNames.first()}"
                    } else {
                        "Receiver Ready"
                    },
                    color = if (connectedPhoneNames.isNotEmpty()) NexusColors.Success else NexusColors.AccentBlue
                )
                NexusStatusPill(
                    label = if (pcStatus == ConnectionStatus.CONNECTED) "PC: Connected" else "PC: ${pcStatus.label}",
                    color = if (pcStatus == ConnectionStatus.CONNECTED) NexusColors.Success else NexusColors.TextMuted
                )
            }
        }

        // Main 2x2 Feature Grid (D-pad Focusable + Clickable)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .padding(vertical = 20.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                horizontalArrangement = Arrangement.spacedBy(18.dp)
            ) {
                TvHomeTileCard(
                    title = "Screen Mirror",
                    subtitle = "Mirror Phone screen to TV OR view Windows PC desktop live.",
                    badge = "Phone / PC",
                    accent = NexusColors.AccentBlue,
                    icon = Icons.Default.Cast,
                    onClick = onOpenScreenMirror,
                    modifier = Modifier.weight(1f).fillMaxSize()
                )
                TvHomeTileCard(
                    title = "File Transfer",
                    subtitle = "Receive files sent from Phone ($receivedFileCount in inbox) or browse PC folders.",
                    badge = "Bidirectional",
                    accent = NexusColors.AccentViolet,
                    icon = Icons.Default.FolderCopy,
                    onClick = onOpenFileTransfer,
                    modifier = Modifier.weight(1f).fillMaxSize()
                )
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                horizontalArrangement = Arrangement.spacedBy(18.dp)
            ) {
                TvHomeTileCard(
                    title = "Link & Brave / Ad-Block Browser",
                    subtitle = "Open links in Brave Browser (full native Shields) or use the built-in uBlock TV browser.",
                    badge = "Brave + uBO",
                    accent = NexusColors.Success,
                    icon = Icons.Default.Language,
                    onClick = onOpenAdBlockBrowser,
                    modifier = Modifier.weight(1f).fillMaxSize()
                )
                TvHomeTileCard(
                    title = "Connect Remote Control",
                    subtitle = "Pair your Android Phone via QR or Wi-Fi to control TV cursor, keyboard & media.",
                    badge = if (connectedPhoneNames.isNotEmpty()) "Connected" else "Scan QR",
                    accent = NexusColors.Warning,
                    icon = Icons.Default.PhoneAndroid,
                    onClick = onOpenRemoteControl,
                    modifier = Modifier.weight(1f).fillMaxSize()
                )
            }
        }

        // Bottom Tip Strip
        Text(
            text = "Tip: Use your TV Remote D-Pad or connect Nexus Remote on your Phone to move the virtual mouse, send video links, or cast screens.",
            color = NexusColors.TextMuted,
            fontSize = 12.sp
        )
    }
}

@Composable
private fun TvHomeTileCard(
    title: String,
    subtitle: String,
    badge: String,
    accent: Color,
    icon: ImageVector,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    var focused by remember { mutableStateOf(false) }

    Surface(
        modifier = modifier
            .onFocusChanged { focused = it.isFocused }
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(18.dp),
        color = if (focused) NexusColors.SurfaceElevated else NexusColors.Surface,
        border = BorderStroke(
            width = if (focused) 2.5.dp else 1.dp,
            color = if (focused) accent else NexusColors.Border
        )
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(22.dp),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .background(accent.copy(alpha = 0.16f), RoundedCornerShape(12.dp)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = title,
                        tint = accent,
                        modifier = Modifier.size(28.dp)
                    )
                }

                NexusStatusPill(label = badge, color = accent)
            }

            Spacer(Modifier.height(10.dp))

            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = title,
                    color = Color.White,
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = subtitle,
                    color = NexusColors.TextSecondary,
                    fontSize = 13.sp,
                    lineHeight = 18.sp
                )
            }
        }
    }
}
