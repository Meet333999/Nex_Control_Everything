package com.nexusremote.tvmode

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cast
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Mouse
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SettingsRemote
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material.icons.filled.VideoFile
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.nexusremote.core.network.NexusConnectionManager
import com.nexusremote.core.security.SafeUrlValidator
import com.nexusremote.core.storage.NexusDao
import com.nexusremote.core.ui.components.NexusCard
import com.nexusremote.core.ui.components.NexusChip
import com.nexusremote.core.ui.components.NexusEmptyState
import com.nexusremote.core.ui.components.NexusErrorBanner
import com.nexusremote.core.ui.theme.NexusColors
import com.nexusremote.filetransfer.FileTransferRepository
import com.nexusremote.remotecontrol.MediaControlScreen
import com.nexusremote.remotecontrol.TouchpadScreen
import com.nexusremote.screenmirroring.RemoteDesktopScreen

private enum class TvSection(val title: String, val icon: ImageVector) {
    REMOTE("Remote", Icons.Default.SettingsRemote),
    TOUCHPAD("Touchpad", Icons.Default.Mouse),
    MIRROR("Mirror", Icons.Default.Cast),
    VIDEO_PLAYER("Cast Video", Icons.Default.VideoFile),
    SEND_FILES("Send Files", Icons.Default.UploadFile),
    SEND_LINKS("Send Links", Icons.Default.Link),
    MEDIA("Media", Icons.Default.MusicNote)
}

@Composable
fun TvModeScreen(
    connection: NexusConnectionManager,
    fileRepo: FileTransferRepository,
    dao: NexusDao
) {
    var activeSection by remember { mutableStateOf(TvSection.REMOTE) }

    Column(modifier = Modifier.fillMaxSize()) {
        LazyRow(
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            items(TvSection.entries, key = { it.name }) { section ->
                NexusChip(
                    label = section.title,
                    icon = section.icon,
                    selected = activeSection == section,
                    onClick = { activeSection = section },
                    accentColor = NexusColors.AccentViolet
                )
            }
        }
        HorizontalDivider(thickness = 1.dp, color = NexusColors.BorderSubtle)

        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(12.dp)
        ) {
            when (activeSection) {
                TvSection.REMOTE -> TvRemotePad(connection)
                TvSection.TOUCHPAD -> TouchpadScreen(connection = connection)
                TvSection.MIRROR -> RemoteDesktopScreen(connection = connection)
                TvSection.VIDEO_PLAYER -> TvVideoCaster(connection = connection, fileRepo = fileRepo)
                TvSection.SEND_FILES -> TvSendFiles(fileRepo = fileRepo)
                TvSection.SEND_LINKS -> TvSendLinks(connection = connection, dao = dao)
                TvSection.MEDIA -> MediaControlScreen(connection = connection)
            }
        }
    }
}

@Composable
private fun TvRemotePad(connection: NexusConnectionManager) {
    var quickText by remember { mutableStateOf("") }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Couch-Friendly D-Pad Card
        NexusCard(modifier = Modifier.fillMaxWidth(), contentPadding = PaddingValues(18.dp)) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Button(
                    onClick = { connection.sendTvRemoteKey("up") },
                    modifier = Modifier.size(width = 88.dp, height = 58.dp),
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = NexusColors.SurfaceElevated)
                ) { Text("▲") }

                Row(
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Button(
                        onClick = { connection.sendTvRemoteKey("left") },
                        modifier = Modifier.size(width = 72.dp, height = 68.dp),
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = NexusColors.SurfaceElevated)
                    ) { Text("◀") }

                    Button(
                        onClick = { connection.sendTvRemoteKey("ok") },
                        modifier = Modifier.size(84.dp),
                        shape = CircleShape,
                        colors = ButtonDefaults.buttonColors(containerColor = NexusColors.AccentBlue)
                    ) { Text("OK", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold) }

                    Button(
                        onClick = { connection.sendTvRemoteKey("right") },
                        modifier = Modifier.size(width = 72.dp, height = 68.dp),
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = NexusColors.SurfaceElevated)
                    ) { Text("▶") }
                }

                Button(
                    onClick = { connection.sendTvRemoteKey("down") },
                    modifier = Modifier.size(width = 88.dp, height = 58.dp),
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = NexusColors.SurfaceElevated)
                ) { Text("▼") }
            }
        }

        // System Navigation Row
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            TvBigButton("Back", Modifier.weight(1f)) { connection.sendTvRemoteKey("back") }
            TvBigButton("Home", Modifier.weight(1f)) { connection.sendTvRemoteKey("home") }
            TvBigButton("Recents", Modifier.weight(1f)) { connection.sendTvRemoteKey("recents") }
            TvBigButton("Menu", Modifier.weight(1f)) { connection.sendTvRemoteKey("menu") }
        }

        // Quick Text Entry
        NexusCard(modifier = Modifier.fillMaxWidth(), contentPadding = PaddingValues(12.dp)) {
            Text("Quick Text Input", style = MaterialTheme.typography.labelMedium, color = NexusColors.TextMuted)
            Spacer(Modifier.height(6.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedTextField(
                    value = quickText,
                    onValueChange = { quickText = it },
                    modifier = Modifier.weight(1f),
                    singleLine = true,
                    placeholder = { Text("Search or URL text for TV...") }
                )
                TvBigButton("Send", Modifier) {
                    if (quickText.isNotEmpty()) {
                        connection.sendKey(vkCode = 0, modifiers = 0, action = 3, textRune = quickText)
                        quickText = ""
                    }
                }
                TvBigButton("⌫", Modifier) {
                    connection.sendKey(vkCode = 0x08, modifiers = 0, action = 1)
                }
            }
        }

        // Volume & Playback Controls
        NexusCard(modifier = Modifier.fillMaxWidth(), contentPadding = PaddingValues(12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                TvBigButton("Vol -", Modifier.weight(1f)) { connection.sendMediaCommand("vol_down") }
                TvBigButton("Mute", Modifier.weight(1f)) { connection.sendMediaCommand("mute") }
                TvBigButton("Vol +", Modifier.weight(1f)) { connection.sendMediaCommand("vol_up") }
            }
            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                TvBigButton("Prev", Modifier.weight(1f)) { connection.sendMediaCommand("prev") }
                TvBigButton("Play/Pause", Modifier.weight(1.3f)) { connection.sendMediaCommand("play_pause") }
                TvBigButton("Stop", Modifier.weight(1f)) { connection.sendMediaCommand("stop") }
                TvBigButton("Next", Modifier.weight(1f)) { connection.sendMediaCommand("next") }
            }
        }
    }
}

@Composable
private fun TvBigButton(label: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Button(
        onClick = onClick,
        modifier = modifier.height(50.dp),
        shape = RoundedCornerShape(12.dp),
        contentPadding = PaddingValues(horizontal = 10.dp),
        colors = ButtonDefaults.buttonColors(containerColor = NexusColors.SurfaceElevated)
    ) {
        Text(label, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun TvVideoCaster(
    connection: NexusConnectionManager,
    fileRepo: FileTransferRepository
) {
    val jobs by fileRepo.jobs.collectAsState()
    var volume by remember { mutableFloatStateOf(100f) }

    val videoPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetMultipleContents()
    ) { uris: List<Uri> ->
        uris.forEach { uri ->
            fileRepo.enqueueUpload(
                uri = uri,
                targetRootId = "videos",
                relativeDir = "",
                conflictPolicy = "rename",
                openAfter = false,
                queueMedia = true
            )
        }
    }

    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        NexusCard(modifier = Modifier.fillMaxWidth()) {
            Text("Cast Video to PC Player", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(4.dp))
            Text(
                "Pick one or more videos to send over Wi-Fi directly into the Windows TV Video Player queue.",
                style = MaterialTheme.typography.bodyMedium,
                color = NexusColors.TextSecondary
            )
            Spacer(Modifier.height(12.dp))
            Button(
                onClick = { videoPicker.launch("video/*") },
                modifier = Modifier.fillMaxWidth().height(50.dp),
                shape = RoundedCornerShape(12.dp)
            ) {
                Icon(Icons.Default.PlayArrow, null, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(6.dp))
                Text("Select Video & Play on PC", fontWeight = FontWeight.SemiBold)
            }
        }

        NexusCard(modifier = Modifier.fillMaxWidth()) {
            Text("Playback Controls", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(10.dp))
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                TvBigButton("Prev", Modifier.weight(1f)) { connection.sendTvVideoControl("prev") }
                TvBigButton("Play", Modifier.weight(1f)) { connection.sendTvVideoControl("play") }
                TvBigButton("Pause", Modifier.weight(1f)) { connection.sendTvVideoControl("pause") }
                TvBigButton("Stop", Modifier.weight(1f)) { connection.sendTvVideoControl("stop") }
                TvBigButton("Next", Modifier.weight(1f)) { connection.sendTvVideoControl("next") }
            }
            Spacer(Modifier.height(8.dp))
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                TvBigButton("-10s", Modifier.weight(1f)) { connection.sendTvVideoControl("seek_delta", -10.0) }
                TvBigButton("+10s", Modifier.weight(1f)) { connection.sendTvVideoControl("seek_delta", 10.0) }
                TvBigButton("Restart", Modifier.weight(1f)) { connection.sendTvVideoControl("seek", 0.0) }
                Button(
                    onClick = { connection.sendTvVideoControl("fullscreen") },
                    modifier = Modifier.weight(1.2f).height(50.dp),
                    shape = RoundedCornerShape(12.dp),
                    contentPadding = PaddingValues(horizontal = 8.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = NexusColors.AccentViolet)
                ) {
                    Icon(Icons.Default.Fullscreen, null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Full", maxLines = 1)
                }
            }
            Spacer(Modifier.height(10.dp))
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("Player Volume", style = MaterialTheme.typography.labelMedium)
                Text("${volume.toInt()}%", style = MaterialTheme.typography.labelMedium, color = NexusColors.AccentBlue)
            }
            Slider(
                value = volume,
                onValueChange = { volume = it },
                onValueChangeFinished = { connection.sendTvVideoControl("volume", volume.toDouble()) },
                valueRange = 0f..100f,
                colors = SliderDefaults.colors(thumbColor = NexusColors.AccentBlue, activeTrackColor = NexusColors.AccentBlue)
            )
        }

        val activeVideoJobs = jobs.filter { it.queueMedia }
        if (activeVideoJobs.isNotEmpty()) {
            Text("Sending Videos", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            activeVideoJobs.forEach { j ->
                NexusCard(modifier = Modifier.fillMaxWidth()) {
                    Text(j.fileName, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Spacer(Modifier.height(6.dp))
                    val pct = if (j.totalBytes > 0) (j.bytesTransferred.toFloat() / j.totalBytes).coerceIn(0f, 1f) else 0f
                    LinearProgressIndicator(progress = { pct }, modifier = Modifier.fillMaxWidth())
                    Spacer(Modifier.height(4.dp))
                    Text("${j.status.name} • ${j.message}", style = MaterialTheme.typography.labelSmall, color = NexusColors.TextMuted)
                }
            }
        }
    }
}

@Composable
private fun TvSendFiles(fileRepo: FileTransferRepository) {
    val jobs by fileRepo.jobs.collectAsState()
    val picker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        uris.forEach { uri ->
            fileRepo.enqueueUpload(uri = uri, targetRootId = "downloads", conflictPolicy = "rename")
        }
    }

    Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        NexusCard(modifier = Modifier.fillMaxWidth()) {
            Text("Send Files to PC", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(4.dp))
            Text(
                "Files are saved safely into your configured Downloads folder on Windows (never auto-executed).",
                style = MaterialTheme.typography.bodyMedium,
                color = NexusColors.TextSecondary
            )
            Spacer(Modifier.height(12.dp))
            Button(
                onClick = { picker.launch(arrayOf("*/*")) },
                modifier = Modifier.fillMaxWidth().height(50.dp),
                shape = RoundedCornerShape(12.dp)
            ) {
                Icon(Icons.Default.UploadFile, null, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(8.dp))
                Text("Choose Files to Send", fontWeight = FontWeight.SemiBold)
            }
        }
        if (jobs.isEmpty()) {
            NexusEmptyState(
                icon = Icons.Default.UploadFile,
                title = "No files sent yet",
                subtitle = "Select any file above to send it directly to your PC."
            )
        } else {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                items(jobs, key = { it.id }) { j ->
                    NexusCard(modifier = Modifier.fillMaxWidth()) {
                        Text(
                            "${j.fileName} — ${j.status.name}",
                            style = MaterialTheme.typography.bodyLarge,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(j.message, style = MaterialTheme.typography.labelSmall, color = NexusColors.TextMuted)
                    }
                }
            }
        }
    }
}

@Composable
private fun TvSendLinks(connection: NexusConnectionManager, dao: NexusDao) {
    var urlInput by remember { mutableStateOf("") }
    var statusError by remember { mutableStateOf<String?>(null) }
    var statusSuccess by remember { mutableStateOf<String?>(null) }
    val linkHistory by dao.observeLinks().collectAsState(initial = emptyList())

    LaunchedEffect(Unit) {
        connection.linkAcks.collect { ack ->
            if (ack.accepted) {
                statusError = null
                statusSuccess = ack.message
            } else {
                statusSuccess = null
                statusError = ack.message
            }
        }
    }

    Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (statusError != null) NexusErrorBanner(message = statusError!!)
        if (statusSuccess != null) {
            NexusCard(modifier = Modifier.fillMaxWidth(), borderColor = NexusColors.Success.copy(alpha = 0.6f)) {
                Text(statusSuccess!!, color = NexusColors.Success)
            }
        }

        NexusCard(modifier = Modifier.fillMaxWidth()) {
            Text("Send Web Link", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(4.dp))
            Text(
                "Only safe http/https URLs are sent. Click on the PC or TV to open in browser.",
                style = MaterialTheme.typography.labelSmall,
                color = NexusColors.TextMuted
            )
            Spacer(Modifier.height(10.dp))
            OutlinedTextField(
                value = urlInput,
                onValueChange = { urlInput = it },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                placeholder = { Text("https://example.com") }
            )
            Spacer(Modifier.height(10.dp))
            Button(
                onClick = {
                    SafeUrlValidator.validateHttpUrl(urlInput)
                        .onSuccess { safeUrl ->
                            statusError = null
                            connection.sendLink(safeUrl)
                            urlInput = ""
                        }
                        .onFailure { err ->
                            statusSuccess = null
                            statusError = err.message
                        }
                },
                modifier = Modifier.fillMaxWidth().height(50.dp),
                shape = RoundedCornerShape(12.dp)
            ) {
                Icon(Icons.Default.Link, null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("Send Link", fontWeight = FontWeight.SemiBold)
            }
        }

        Text("Sent Link History", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        if (linkHistory.isEmpty()) {
            NexusEmptyState(
                icon = Icons.Default.Link,
                title = "No links sent yet",
                subtitle = "Links you send will appear here for one-tap resend."
            )
        } else {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                items(linkHistory, key = { it.id }) { item ->
                    NexusCard(
                        modifier = Modifier.fillMaxWidth(),
                        onClick = { connection.sendLink(item.url) }
                    ) {
                        Text(
                            item.url,
                            color = NexusColors.AccentBlue,
                            style = MaterialTheme.typography.bodyLarge,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            "Tap to resend to ${item.hostName}",
                            style = MaterialTheme.typography.labelSmall,
                            color = NexusColors.TextMuted
                        )
                    }
                }
            }
        }
    }
}
