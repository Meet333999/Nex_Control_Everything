package com.nexusremote.filetransfer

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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AudioFile
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.InsertDriveFile
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SwapVert
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material.icons.filled.VideoFile
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.nexusremote.core.network.ConnectionStatus
import com.nexusremote.core.network.NexusConnectionManager
import com.nexusremote.core.storage.NexusDao
import com.nexusremote.core.ui.components.NexusActionTile
import com.nexusremote.core.ui.components.NexusCard
import com.nexusremote.core.ui.components.NexusChip
import com.nexusremote.core.ui.components.NexusEmptyState
import com.nexusremote.core.ui.components.NexusErrorBanner
import com.nexusremote.core.ui.components.NexusIconBadge
import com.nexusremote.core.ui.components.NexusStatusPill
import com.nexusremote.core.ui.theme.NexusColors
import kotlinx.coroutines.launch

@Composable
fun FileTransferScreen(
    connection: NexusConnectionManager,
    repo: FileTransferRepository,
    dao: NexusDao
) {
    val scope = rememberCoroutineScope()
    val status by connection.status.collectAsState()
    val jobs by repo.jobs.collectAsState()
    val history by dao.observeTransfers().collectAsState(initial = emptyList())

    var selectedTab by remember { mutableIntStateOf(0) }
    var roots by remember { mutableStateOf<List<AllowedFolderDto>>(emptyList()) }
    var currentRoot by remember { mutableStateOf<AllowedFolderDto?>(null) }
    var currentPath by remember { mutableStateOf("") }
    var entries by remember { mutableStateOf<List<FileEntryDto>>(emptyList()) }
    var searchQuery by remember { mutableStateOf("") }
    var selectedFiles by remember { mutableStateOf<Set<String>>(emptySet()) }
    var errorMsg by remember { mutableStateOf<String?>(null) }

    val multiFilePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { uris: List<Uri> ->
        val rootId = currentRoot?.id ?: "downloads"
        uris.forEach { uri -> repo.enqueueUpload(uri, targetRootId = rootId, relativeDir = currentPath) }
        if (uris.isNotEmpty()) selectedTab = 2
    }

    val mediaPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetMultipleContents()
    ) { uris: List<Uri> ->
        val rootId = currentRoot?.id ?: "downloads"
        uris.forEach { uri -> repo.enqueueUpload(uri, targetRootId = rootId, relativeDir = currentPath) }
        if (uris.isNotEmpty()) selectedTab = 2
    }

    fun loadDirectory(rootId: String, relPath: String, q: String = searchQuery) {
        scope.launch {
            errorMsg = null
            repo.listRemoteDirectory(rootId, relPath, q)
                .onSuccess { entries = it }
                .onFailure { errorMsg = it.message }
        }
    }

    LaunchedEffect(status) {
        if (status == ConnectionStatus.CONNECTED) {
            repo.fetchAllowedRoots()
                .onSuccess { list ->
                    roots = list
                    if (currentRoot == null && list.isNotEmpty()) {
                        currentRoot = list.first()
                        loadDirectory(list.first().id, "")
                    }
                }
                .onFailure { errorMsg = it.message }
        }
    }

    // Conflict dialog for any job currently in CONFLICT state
    val conflictJob = jobs.firstOrNull { it.status == TransferStatus.CONFLICT }
    if (conflictJob != null) {
        AlertDialog(
            onDismissRequest = { repo.resolveConflict(conflictJob.id, "cancel") },
            containerColor = NexusColors.Surface,
            title = { Text("File Already Exists on PC") },
            text = { Text("'${conflictJob.fileName}' already exists in the destination folder. Choose an action:") },
            confirmButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    TextButton(onClick = { repo.resolveConflict(conflictJob.id, "skip") }) { Text("Skip") }
                    TextButton(onClick = { repo.resolveConflict(conflictJob.id, "rename") }) { Text("Rename") }
                    Button(
                        onClick = { repo.resolveConflict(conflictJob.id, "replace") },
                        shape = RoundedCornerShape(10.dp)
                    ) { Text("Replace") }
                }
            },
            dismissButton = {
                TextButton(onClick = { repo.resolveConflict(conflictJob.id, "cancel") }) { Text("Cancel") }
            }
        )
    }

    Column(modifier = Modifier.fillMaxSize().padding(12.dp)) {
        Text(
            "File Transfer",
            style = MaterialTheme.typography.headlineMedium,
            fontWeight = FontWeight.Bold
        )
        Text(
            "Browse allowed PC folders & send files over encrypted HTTPS",
            style = MaterialTheme.typography.labelSmall,
            color = NexusColors.TextMuted
        )
        Spacer(Modifier.height(10.dp))

        TabRow(selectedTabIndex = selectedTab, containerColor = NexusColors.Surface) {
            Tab(
                selected = selectedTab == 0,
                onClick = { selectedTab = 0 },
                text = { Text("PC Files", maxLines = 1, overflow = TextOverflow.Ellipsis) }
            )
            Tab(
                selected = selectedTab == 1,
                onClick = { selectedTab = 1 },
                text = { Text("Send to PC", maxLines = 1, overflow = TextOverflow.Ellipsis) }
            )
            Tab(
                selected = selectedTab == 2,
                onClick = { selectedTab = 2 },
                text = { Text("Queue (${jobs.size})", maxLines = 1, overflow = TextOverflow.Ellipsis) }
            )
        }

        Spacer(Modifier.height(10.dp))
        if (errorMsg != null) {
            NexusErrorBanner(message = errorMsg!!)
            Spacer(Modifier.height(8.dp))
        }

        if (status != ConnectionStatus.CONNECTED) {
            NexusEmptyState(
                icon = Icons.Default.Folder,
                title = "Connect to a PC first",
                subtitle = "Pair and connect on the Home tab to browse PC folders and transfer files."
            )
            return@Column
        }

        when (selectedTab) {
            0 -> {
                // Scrollable root folder selector with clear active highlight
                if (roots.isNotEmpty()) {
                    LazyRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        items(roots, key = { it.id }) { r ->
                            NexusChip(
                                label = r.displayName,
                                icon = Icons.Default.Folder,
                                selected = currentRoot?.id == r.id,
                                onClick = {
                                    currentRoot = r
                                    currentPath = ""
                                    selectedFiles = emptySet()
                                    loadDirectory(r.id, "")
                                }
                            )
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                }

                // Breadcrumb path
                Text(
                    text = "/${currentRoot?.displayName ?: "PC"}${if (currentPath.isNotEmpty()) "/$currentPath" else ""}",
                    style = MaterialTheme.typography.labelSmall,
                    color = NexusColors.TextMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(6.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedTextField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        modifier = Modifier.weight(1f),
                        singleLine = true,
                        placeholder = { Text("Search in folder...") },
                        leadingIcon = { Icon(Icons.Default.Search, null, modifier = Modifier.size(18.dp)) }
                    )
                    Button(
                        onClick = { currentRoot?.let { loadDirectory(it.id, currentPath, searchQuery) } },
                        modifier = Modifier.height(52.dp),
                        shape = RoundedCornerShape(10.dp)
                    ) { Text("Find") }
                }

                if (currentPath.isNotEmpty() || selectedFiles.isNotEmpty()) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (currentPath.isNotEmpty()) {
                            OutlinedButton(
                                onClick = {
                                    val parent = currentPath.substringBeforeLast('/', "")
                                    currentPath = if (parent == currentPath) "" else parent
                                    currentRoot?.let { loadDirectory(it.id, currentPath) }
                                },
                                shape = RoundedCornerShape(10.dp)
                            ) { Text(".. Up") }
                        } else {
                            Spacer(Modifier.width(1.dp))
                        }
                        if (selectedFiles.isNotEmpty()) {
                            Button(
                                onClick = {
                                    val rootId = currentRoot?.id ?: return@Button
                                    entries.filter { !it.isDirectory && selectedFiles.contains(it.relativePath) }
                                        .forEach { repo.enqueueDownload(rootId, it) }
                                    selectedFiles = emptySet()
                                    selectedTab = 2
                                },
                                shape = RoundedCornerShape(10.dp)
                            ) {
                                Icon(Icons.Default.Download, null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Download (${selectedFiles.size})")
                            }
                        }
                    }
                } else {
                    Spacer(Modifier.height(8.dp))
                }

                if (entries.isEmpty()) {
                    NexusEmptyState(
                        icon = Icons.Default.Folder,
                        title = "Folder is empty",
                        subtitle = if (searchQuery.isBlank()) "No files found in this directory." else "No items match '$searchQuery'."
                    )
                } else {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        items(entries, key = { it.relativePath }) { entry ->
                            val isSelected = selectedFiles.contains(entry.relativePath)
                            NexusCard(
                                modifier = Modifier.fillMaxWidth(),
                                contentPadding = PaddingValues(10.dp),
                                borderColor = if (isSelected) NexusColors.AccentBlue.copy(alpha = 0.65f) else NexusColors.Border,
                                onClick = {
                                    if (entry.isDirectory) {
                                        currentPath = entry.relativePath
                                        selectedFiles = emptySet()
                                        currentRoot?.let { loadDirectory(it.id, currentPath) }
                                    } else {
                                        selectedFiles = if (isSelected) selectedFiles - entry.relativePath else selectedFiles + entry.relativePath
                                    }
                                }
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                                        if (!entry.isDirectory) {
                                            Checkbox(
                                                checked = isSelected,
                                                onCheckedChange = { checked ->
                                                    selectedFiles = if (checked) selectedFiles + entry.relativePath else selectedFiles - entry.relativePath
                                                }
                                            )
                                        } else {
                                            NexusIconBadge(
                                                icon = Icons.Default.Folder,
                                                tint = NexusColors.AccentBlue,
                                                size = 36.dp,
                                                modifier = Modifier.padding(end = 10.dp)
                                            )
                                        }
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                entry.name,
                                                style = MaterialTheme.typography.titleMedium,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            if (!entry.isDirectory) {
                                                Text(
                                                    formatBytes(entry.sizeBytes),
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = NexusColors.TextMuted
                                                )
                                            }
                                        }
                                    }
                                    if (!entry.isDirectory) {
                                        OutlinedButton(
                                            onClick = {
                                                currentRoot?.let {
                                                    repo.enqueueDownload(it.id, entry)
                                                    selectedTab = 2
                                                }
                                            },
                                            shape = RoundedCornerShape(10.dp),
                                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                                        ) {
                                            Icon(Icons.Default.Download, "Download", modifier = Modifier.size(18.dp))
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            1 -> {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    NexusCard(modifier = Modifier.fillMaxWidth()) {
                        Text("Send Files to PC", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "Destination: ${currentRoot?.displayName ?: "Downloads"}${if (currentPath.isNotEmpty()) "/$currentPath" else ""}",
                            style = MaterialTheme.typography.bodyMedium,
                            color = NexusColors.TextSecondary
                        )
                        Spacer(Modifier.height(12.dp))
                        Button(
                            onClick = { multiFilePicker.launch(arrayOf("*/*")) },
                            modifier = Modifier.fillMaxWidth().height(48.dp),
                            shape = RoundedCornerShape(10.dp)
                        ) {
                            Icon(Icons.Default.UploadFile, null, modifier = Modifier.size(20.dp))
                            Spacer(Modifier.width(8.dp))
                            Text("Browse Any File on Phone")
                        }
                    }

                    Text("Quick Categories", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        NexusActionTile(
                            title = "Images",
                            subtitle = "Photos & PNG",
                            icon = Icons.Default.Image,
                            tint = NexusColors.Info,
                            onClick = { mediaPicker.launch("image/*") },
                            modifier = Modifier.weight(1f)
                        )
                        NexusActionTile(
                            title = "Videos",
                            subtitle = "MP4, MKV, MOV",
                            icon = Icons.Default.VideoFile,
                            tint = NexusColors.AccentViolet,
                            onClick = { mediaPicker.launch("video/*") },
                            modifier = Modifier.weight(1f)
                        )
                    }
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        NexusActionTile(
                            title = "Audio",
                            subtitle = "Music & voice",
                            icon = Icons.Default.AudioFile,
                            tint = NexusColors.Success,
                            onClick = { mediaPicker.launch("audio/*") },
                            modifier = Modifier.weight(1f)
                        )
                        NexusActionTile(
                            title = "Documents",
                            subtitle = "PDF & text",
                            icon = Icons.Default.Description,
                            tint = NexusColors.Warning,
                            onClick = { multiFilePicker.launch(arrayOf("application/pdf", "text/*")) },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }

            2 -> {
                if (jobs.isEmpty() && history.isEmpty()) {
                    NexusEmptyState(
                        icon = Icons.Default.SwapVert,
                        title = "No transfers yet",
                        subtitle = "Download files from PC Files or upload files from Send to PC to see live progress here."
                    )
                } else {
                    LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(jobs, key = { it.id }) { job ->
                            NexusCard(modifier = Modifier.fillMaxWidth()) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        job.fileName,
                                        style = MaterialTheme.typography.titleMedium,
                                        modifier = Modifier.weight(1f),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Spacer(Modifier.width(8.dp))
                                    NexusStatusPill(label = job.direction, color = NexusColors.AccentBlue)
                                }
                                Spacer(Modifier.height(8.dp))
                                val pct = if (job.totalBytes > 0) (job.bytesTransferred.toFloat() / job.totalBytes.toFloat()).coerceIn(0f, 1f) else 0f
                                LinearProgressIndicator(
                                    progress = { pct },
                                    modifier = Modifier.fillMaxWidth(),
                                    color = NexusColors.AccentBlue,
                                    trackColor = NexusColors.SurfaceElevated
                                )
                                Spacer(Modifier.height(6.dp))
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        "${job.status.name} • ${job.message}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = NexusColors.TextMuted,
                                        modifier = Modifier.weight(1f),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                        if (job.status == TransferStatus.RUNNING) {
                                            TextButton(onClick = { repo.pauseJob(job.id) }) { Text("Pause") }
                                        } else if (job.status == TransferStatus.PAUSED) {
                                            TextButton(onClick = { repo.resumeJob(job.id) }) { Text("Resume") }
                                        }
                                        if (job.status == TransferStatus.RUNNING || job.status == TransferStatus.PAUSED) {
                                            TextButton(onClick = { repo.cancelJob(job.id) }) { Text("Cancel") }
                                        }
                                    }
                                }
                            }
                        }
                        if (history.isNotEmpty()) {
                            item {
                                Text(
                                    "Recent History",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.padding(top = 6.dp)
                                )
                            }
                            items(history, key = { it.id }) { h ->
                                NexusCard(
                                    modifier = Modifier.fillMaxWidth(),
                                    contentPadding = PaddingValues(12.dp)
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                                            Icon(
                                                Icons.Default.InsertDriveFile,
                                                null,
                                                tint = NexusColors.TextSecondary,
                                                modifier = Modifier.padding(end = 8.dp).size(18.dp)
                                            )
                                            Text(
                                                h.fileName,
                                                style = MaterialTheme.typography.bodyLarge,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                        Spacer(Modifier.width(8.dp))
                                        Text(h.status, color = NexusColors.Success, style = MaterialTheme.typography.labelMedium)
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

private fun formatBytes(bytes: Long): String {
    if (bytes < 1024L) return "$bytes B"
    val kb = bytes / 1024.0
    if (kb < 1024.0) return String.format("%.1f KB", kb)
    val mb = kb / 1024.0
    if (mb < 1024.0) return String.format("%.1f MB", mb)
    return String.format("%.2f GB", mb / 1024.0)
}
