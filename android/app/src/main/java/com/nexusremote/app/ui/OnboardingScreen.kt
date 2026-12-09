package com.nexusremote.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Devices
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.nexusremote.core.ui.components.NexusCard
import com.nexusremote.core.ui.theme.NexusColors

@Composable
fun OnboardingScreen(onContinue: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Icon(
            imageVector = Icons.Default.Devices,
            contentDescription = null,
            tint = NexusColors.AccentBlue,
            modifier = Modifier.size(64.dp)
        )
        Spacer(Modifier.height(16.dp))
        Text("Welcome to NEXUS REMOTE", style = MaterialTheme.typography.headlineMedium)
        Spacer(Modifier.height(8.dp))
        Text(
            "Fast, private, completely ad-free PC remote control over your local Wi-Fi.",
            style = MaterialTheme.typography.bodyMedium
        )
        Spacer(Modifier.height(20.dp))

        NexusCard(modifier = Modifier.fillMaxWidth()) {
            Text("1. Launch NEXUS REMOTE on Windows", style = MaterialTheme.typography.titleMedium)
            Text("Make sure your phone and PC are on the same Wi-Fi network.", style = MaterialTheme.typography.bodyMedium)
            Spacer(Modifier.height(10.dp))
            Text("2. Scan QR or Tap Discovered PC", style = MaterialTheme.typography.titleMedium)
            Text("Confirm the pairing prompt on your Windows screen once.", style = MaterialTheme.typography.bodyMedium)
            Spacer(Modifier.height(10.dp))
            Text("3. Control Everything Privately", style = MaterialTheme.typography.titleMedium)
            Text("Touchpad, keyboard, screen mirroring, files, TV Mode, and gamepad—zero accounts, zero ads.", style = MaterialTheme.typography.bodyMedium)
        }

        Spacer(Modifier.height(24.dp))
        Button(
            onClick = onContinue,
            modifier = Modifier.fillMaxWidth().height(52.dp)
        ) {
            Text("Get Started")
        }
    }
}
