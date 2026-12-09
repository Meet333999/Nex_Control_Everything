package com.nexusremote.remotecontrol

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.VolumeDown
import androidx.compose.material.icons.filled.VolumeOff
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.nexusremote.core.network.NexusConnectionManager
import com.nexusremote.core.ui.components.NexusCard
import com.nexusremote.core.ui.theme.NexusColors

@Composable
fun MediaControlScreen(connection: NexusConnectionManager) {
    val mediaState by connection.mediaState.collectAsState()
    var seekPos by remember(mediaState.positionSec) { mutableFloatStateOf(mediaState.positionSec.toFloat()) }

    LaunchedEffect(Unit) {
        connection.sendJson("media.get_state", emptyMap<String, String>())
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Text("Media Control", style = MaterialTheme.typography.titleLarge)

        NexusCard(modifier = Modifier.fillMaxWidth()) {
            Text("NOW PLAYING ON PC", style = MaterialTheme.typography.labelSmall, color = NexusColors.AccentBlue)
            Spacer(Modifier.height(6.dp))
            Text(mediaState.title, style = MaterialTheme.typography.titleLarge)
            if (mediaState.artist.isNotBlank()) {
                Text(mediaState.artist, style = MaterialTheme.typography.bodyMedium)
            }
            if (mediaState.durationSec > 1.0) {
                Spacer(Modifier.height(10.dp))
                Slider(
                    value = seekPos.coerceIn(0f, mediaState.durationSec.toFloat()),
                    onValueChange = { seekPos = it },
                    onValueChangeFinished = { connection.sendMediaCommand("seek", seekPos.toDouble()) },
                    valueRange = 0f..mediaState.durationSec.toFloat()
                )
            }
        }

        NexusCard(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically
            ) {
                FilledIconButton(
                    onClick = { connection.sendMediaCommand("prev") },
                    modifier = Modifier.size(56.dp),
                    colors = IconButtonDefaults.filledIconButtonColors(containerColor = NexusColors.SurfaceElevated)
                ) { Icon(Icons.Default.SkipPrevious, "Previous") }

                FilledIconButton(
                    onClick = { connection.sendMediaCommand("play_pause") },
                    modifier = Modifier.size(68.dp),
                    colors = IconButtonDefaults.filledIconButtonColors(containerColor = NexusColors.AccentBlue)
                ) {
                    Icon(
                        if (mediaState.isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                        "Play or Pause"
                    )
                }

                FilledIconButton(
                    onClick = { connection.sendMediaCommand("stop") },
                    modifier = Modifier.size(56.dp),
                    colors = IconButtonDefaults.filledIconButtonColors(containerColor = NexusColors.SurfaceElevated)
                ) { Icon(Icons.Default.Stop, "Stop") }

                FilledIconButton(
                    onClick = { connection.sendMediaCommand("next") },
                    modifier = Modifier.size(56.dp),
                    colors = IconButtonDefaults.filledIconButtonColors(containerColor = NexusColors.SurfaceElevated)
                ) { Icon(Icons.Default.SkipNext, "Next") }
            }
        }

        NexusCard(modifier = Modifier.fillMaxWidth()) {
            Text("Volume & Display", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    onClick = { connection.sendMediaCommand("vol_down") },
                    modifier = Modifier.weight(1f).height(52.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = NexusColors.SurfaceElevated)
                ) { Icon(Icons.Default.VolumeDown, "Volume Down") }
                Button(
                    onClick = { connection.sendMediaCommand("mute") },
                    modifier = Modifier.weight(1f).height(52.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = NexusColors.SurfaceElevated)
                ) { Icon(Icons.Default.VolumeOff, "Mute") }
                Button(
                    onClick = { connection.sendMediaCommand("vol_up") },
                    modifier = Modifier.weight(1f).height(52.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = NexusColors.SurfaceElevated)
                ) { Icon(Icons.Default.VolumeUp, "Volume Up") }
                OutlinedButton(
                    onClick = { connection.sendKey(0x7A, 0, 3) }, // F11 fullscreen
                    modifier = Modifier.weight(1f).height(52.dp)
                ) { Icon(Icons.Default.Fullscreen, "Fullscreen") }
            }
        }
    }
}
