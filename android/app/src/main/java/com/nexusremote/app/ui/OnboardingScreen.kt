package com.nexusremote.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Devices
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.nexusremote.core.ui.components.NexusCard
import com.nexusremote.core.ui.components.NexusIconBadge
import com.nexusremote.core.ui.theme.NexusColors

@Composable
fun OnboardingScreen(onContinue: () -> Unit) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 460.dp)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            NexusIconBadge(
                icon = Icons.Default.Devices,
                tint = NexusColors.AccentBlue,
                size = 68.dp,
                iconSize = 36.dp
            )
            Spacer(Modifier.height(18.dp))
            Text(
                text = "NEXUS REMOTE",
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center
            )
            Spacer(Modifier.height(6.dp))
            Text(
                text = "Fast, private, ad-free control for your Windows PC and Android TV over local Wi-Fi.",
                style = MaterialTheme.typography.bodyMedium,
                color = NexusColors.TextSecondary,
                textAlign = TextAlign.Center
            )
            Spacer(Modifier.height(22.dp))

            NexusCard(
                modifier = Modifier.fillMaxWidth(),
                contentPadding = PaddingValues(16.dp)
            ) {
                OnboardingStep(
                    icon = Icons.Default.Speed,
                    tint = NexusColors.AccentBlue,
                    title = "1. Open NEXUS REMOTE on PC or TV",
                    description = "Connect your phone and computer to the same Wi-Fi network."
                )
                Spacer(Modifier.height(14.dp))
                OnboardingStep(
                    icon = Icons.Default.QrCodeScanner,
                    tint = NexusColors.AccentViolet,
                    title = "2. Scan QR or Enter 6-Digit PIN",
                    description = "Approve the pairing request once on your host screen."
                )
                Spacer(Modifier.height(14.dp))
                OnboardingStep(
                    icon = Icons.Default.Security,
                    tint = NexusColors.Success,
                    title = "3. Encrypted & Ad-Free Forever",
                    description = "Touchpad, screen mirror, files, TV Mode, and gamepad — no accounts or tracking."
                )
            }

            Spacer(Modifier.height(24.dp))
            Button(
                onClick = onContinue,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp),
                shape = RoundedCornerShape(12.dp)
            ) {
                Text("Get Started", fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

@Composable
private fun OnboardingStep(
    icon: ImageVector,
    tint: Color,
    title: String,
    description: String
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.Top
    ) {
        NexusIconBadge(icon = icon, tint = tint, size = 38.dp, iconSize = 20.dp)
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = description,
                style = MaterialTheme.typography.bodyMedium,
                color = NexusColors.TextSecondary
            )
        }
    }
}
