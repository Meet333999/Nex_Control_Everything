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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.nexusremote.core.network.NexusConnectionManager
import com.nexusremote.core.security.SafeUrlValidator
import com.nexusremote.core.storage.NexusDao
import com.nexusremote.core.ui.components.NexusCard
import com.nexusremote.core.ui.components.NexusErrorBanner
import com.nexusremote.core.ui.theme.NexusColors
import com.nexusremote.filetransfer.FileTransferRepository
import com.nexusremote.remotecontrol.MediaControlScreen
import com.nexusremote.remotecontrol.TouchpadScreen
import com.nexusremote.screenmirroring.RemoteDesktopScreen

private enum class TvSection(val title: String) {
    REMOTE("Remote"),
    TOUCHPAD("Touchpad"),
    MIRROR("Screen Mirror"),
    VIDEO_PLAYER("Video Player"),
    SEND_FILES("Send Files"),
    SEND_LINKS("Send Links"),
    MEDIA("Media Controls")
}

@Composable
fun TvModeScreen(
    connection: NexusConnectionManager,
    fileRepo: FileTransferRepository,
    dao: NexusDao
) {
    var activeSection by remember { mutableStateOf(TvSection.REMOTE) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(TvSection.entries) { section ->
                Button(
                    onClick = { activeSection = section },
                    modifier = Modifier.height(48.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (activeSection == section) NexusColors.AccentBlue else NexusColors.SurfaceElevated
                    )
                ) {
                    Text(section.title)
                }
            }
        }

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
        // Large Couch-Friendly D-Pad
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Button(
                onClick = { connection.sendTvRemoteKey("up") },
                modifier = Modifier.size(width = 88.dp, height = 64.dp),
                colors = ButtonDefaults.buttonColors(containerColor = NexusColors.SurfaceElevated)
            ) { Text("▲") }

            Row(
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Button(
                    onClick = { connection.sendTvRemoteKey("left") },
                    modifier = Modifier.size(width = 76.dp, height = 72.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = NexusColors.SurfaceElevated)
                ) { Text("◀") }

                Button(
                    onClick = { connection.sendTvRemoteKey("ok") },
                    modifier = Modifier.size(86.dp),
                    shape = CircleShape,
                    colors = ButtonDefaults.buttonColors(containerColor = NexusColors.AccentBlue)
                ) { Text("OK", style = MaterialTheme.typography.titleMedium) }

                Button(
                    onClick = { connection.sendTvRemoteKey("right") },
                    modifier = Modifier.size(width = 76.dp, height = 72.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = NexusColors.SurfaceElevated)
                ) { Text("▶") }
            }

            Button(
                onClick = { connection.sendTvRemoteKey("down") },
                modifier = Modifier.size(width = 88.dp, height = 64.dp),
                colors = ButtonDefaults.buttonColors(containerColor = NexusColors.SurfaceElevated)
            ) { Text("▼") }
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

        // Quick Text Typing into TV / Search Bars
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
                placeholder = { Text("Type text for TV / YouTube...") }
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

        // Volume & Transport Row
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            TvBigButton("Vol -", Modifier.weight(1f)) { connection.sendMediaCommand("vol_down") }
            TvBigButton("Mute", Modifier.weight(1f)) { connection.sendMediaCommand("mute") }
            TvBigButton("Vol +", Modifier.weight(1f)) { connection.sendMediaCommand("vol_up") }
        }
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

@Composable
private fun TvBigButton(label: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Button(
        onClick = onClick,
        modifier = modifier.height(56.dp),
        contentPadding = PaddingValues(horizontal = 6.dp),
        colors = ButtonDefaults.buttonColors(containerColor = NexusColors.SurfaceElevated)
    ) {
        Text(label)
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
        modifier = Modifier.fillMaxSize().padding(4.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        NexusCard(modifier = Modifier.fillMaxWidth()) {
            Text("Send Videos to PC TV Player", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(6.dp))
            Text(
                "Select one or more videos to stream over Wi-Fi directly into the Windows TV Video Player queue.",
                style = MaterialTheme.typography.bodyMedium
            )
            Spacer(Modifier.height(10.dp))
            Button(
                onClick = { videoPicker.launch("video/*") },
                modifier = Modifier.fillMaxWidth().height(56.dp)
            ) {
                Text("Select Video & Play on PC")
            }
        }

        NexusCard(modifier = Modifier.fillMaxWidth()) {
            Text("TV Video Player Controls", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(10.dp))
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TvBigButton("Prev", Modifier.weight(1f)) { connection.sendTvVideoControl("prev") }
                TvBigButton("Play", Modifier.weight(1f)) { connection.sendTvVideoControl("play") }
                TvBigButton("Pause", Modifier.weight(1f)) { connection.sendTvVideoControl("pause") }
                TvBigButton("Stop", Modifier.weight(1f)) { connection.sendTvVideoControl("stop") }
                TvBigButton("Next", Modifier.weight(1f)) { connection.sendTvVideoControl("next") }
            }
            Spacer(Modifier.height(10.dp))
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TvBigButton("-10s", Modifier.weight(1f)) { connection.sendTvVideoControl("seek", 0.0) }
                TvBigButton("Fullscreen", Modifier.weight(1.5f)) { connection.sendTvVideoControl("fullscreen") }
            }
            Spacer(Modifier.height(8.dp))
            Text("Player Volume (${volume.toInt()}%)", style = MaterialTheme.typography.labelMedium)
            Slider(
                value = volume,
                onValueChange = { volume = it },
                onValueChangeFinished = { connection.sendTvVideoControl("volume", volume.toDouble()) },
                valueRange = 0f..100f
            )
        }

        val activeVideoJobs = jobs.filter { it.queueMedia }
        if (activeVideoJobs.isNotEmpty()) {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                items(activeVideoJobs, key = { it.id }) { j ->
                    NexusCard(modifier = Modifier.fillMaxWidth()) {
                        Text(j.fileName, style = MaterialTheme.typography.titleMedium)
                        val pct = if (j.totalBytes > 0) (j.bytesTransferred.toFloat() / j.totalBytes).coerceIn(0f, 1f) else 0f
                        LinearProgressIndicator(progress = { pct }, modifier = Modifier.fillMaxWidth())
                        Text("${j.status.name} • ${j.message}", style = MaterialTheme.typography.labelSmall)
                    }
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
            Text("Send Files to PC", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(6.dp))
            Text("Files are saved safely into your configured Downloads folder on Windows (never executed automatically).", style = MaterialTheme.typography.bodyMedium)
            Spacer(Modifier.height(10.dp))
            Button(
                onClick = { picker.launch(arrayOf("*/*")) },
                modifier = Modifier.fillMaxWidth().height(56.dp)
            ) { Text("Choose Files to Send") }
        }
        LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            items(jobs, key = { it.id }) { j ->
                NexusCard(modifier = Modifier.fillMaxWidth()) {
                    Text("${j.fileName} — ${j.status.name}", style = MaterialTheme.typography.bodyLarge)
                    Text(j.message, style = MaterialTheme.typography.labelSmall)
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
            NexusCard(modifier = Modifier.fillMaxWidth(), borderColor = NexusColors.Success) {
                Text(statusSuccess!!, color = NexusColors.Success)
            }
        }

        NexusCard(modifier = Modifier.fillMaxWidth()) {
            Text("Send Web Link to PC", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(6.dp))
            OutlinedTextField(
                value = urlInput,
                onValueChange = { urlInput = it },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                placeholder = { Text("https://example.com") }
            )
            Spacer(Modifier.height(8.dp))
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
                modifier = Modifier.fillMaxWidth().height(54.dp)
            ) { Text("Send Link") }
        }

        Text("Sent Link History", style = MaterialTheme.typography.titleMedium)
        LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            items(linkHistory, key = { it.id }) { item ->
                NexusCard(
                    modifier = Modifier.fillMaxWidth(),
                    onClick = { connection.sendLink(item.url) }
                ) {
                    Text(item.url, color = NexusColors.AccentBlue, style = MaterialTheme.typography.bodyLarge)
                    Text("Tap to resend to ${item.hostName}", style = MaterialTheme.typography.labelSmall)
                }
            }
        }
    }
}
