package com.nexusremote.filetransfer

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.InsertDriveFile
import androidx.compose.material.icons.filled.UploadFile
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
import androidx.compose.ui.unit.dp
import com.nexusremote.core.network.ConnectionStatus
import com.nexusremote.core.network.NexusConnectionManager
import com.nexusremote.core.storage.NexusDao
import com.nexusremote.core.ui.components.NexusCard
import com.nexusremote.core.ui.components.NexusEmptyState
import com.nexusremote.core.ui.components.NexusErrorBanner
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
            title = { Text("File Already Exists on PC") },
            text = { Text("'${conflictJob.fileName}' already exists in the destination folder. Choose an action:") },
            confirmButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    TextButton(onClick = { repo.resolveConflict(conflictJob.id, "skip") }) { Text("Skip") }
                    TextButton(onClick = { repo.resolveConflict(conflictJob.id, "rename") }) { Text("Rename") }
                    Button(onClick = { repo.resolveConflict(conflictJob.id, "replace") }) { Text("Replace") }
                }
            },
            dismissButton = {
                TextButton(onClick = { repo.resolveConflict(conflictJob.id, "cancel") }) { Text("Cancel") }
            }
        )
    }

    Column(modifier = Modifier.fillMaxSize().padding(12.dp)) {
        Text("Bidirectional File Transfer", style = MaterialTheme.typography.titleLarge)
        Spacer(Modifier.height(8.dp))

        TabRow(selectedTabIndex = selectedTab, containerColor = NexusColors.Surface) {
            Tab(selected = selectedTab == 0, onClick = { selectedTab = 0 }, text = { Text("PC Files") })
            Tab(selected = selectedTab == 1, onClick = { selectedTab = 1 }, text = { Text("Send to PC") })
            Tab(selected = selectedTab == 2, onClick = { selectedTab = 2 }, text = { Text("Transfers (${jobs.size})") })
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
                // Root folder chips
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    roots.forEach { r ->
                        OutlinedButton(onClick = {
                            currentRoot = r
                            currentPath = ""
                            selectedFiles = emptySet()
                            loadDirectory(r.id, "")
                        }) { Text(r.displayName) }
                    }
                }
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
                        placeholder = { Text("Search in folder...") }
                    )
                    Button(onClick = {
                        currentRoot?.let { loadDirectory(it.id, currentPath, searchQuery) }
                    }) { Text("Search") }
                }

                if (currentPath.isNotEmpty() || selectedFiles.isNotEmpty()) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        if (currentPath.isNotEmpty()) {
                            OutlinedButton(onClick = {
                                val parent = currentPath.substringBeforeLast('/', "")
                                currentPath = if (parent == currentPath) "" else parent
                                currentRoot?.let { loadDirectory(it.id, currentPath) }
                            }) { Text(".. Up") }
                        }
                        if (selectedFiles.isNotEmpty()) {
                            Button(onClick = {
                                val rootId = currentRoot?.id ?: return@Button
                                entries.filter { !it.isDirectory && selectedFiles.contains(it.relativePath) }
                                    .forEach { repo.enqueueDownload(rootId, it) }
                                selectedFiles = emptySet()
                                selectedTab = 2
                            }) { Text("Download Selected (${selectedFiles.size})") }
                        }
                    }
                }

                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    items(entries, key = { it.relativePath }) { entry ->
                        NexusCard(
                            modifier = Modifier.fillMaxWidth(),
                            onClick = {
                                if (entry.isDirectory) {
                                    currentPath = entry.relativePath
                                    selectedFiles = emptySet()
                                    currentRoot?.let { loadDirectory(it.id, currentPath) }
                                } else {
                                    selectedFiles = if (selectedFiles.contains(entry.relativePath))
                                        selectedFiles - entry.relativePath
                                    else
                                        selectedFiles + entry.relativePath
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
                                            checked = selectedFiles.contains(entry.relativePath),
                                            onCheckedChange = { checked ->
                                                selectedFiles = if (checked) selectedFiles + entry.relativePath else selectedFiles - entry.relativePath
                                            }
                                        )
                                    } else {
                                        Icon(Icons.Default.Folder, null, tint = NexusColors.AccentBlue, modifier = Modifier.padding(end = 10.dp))
                                    }
                                    Column {
                                        Text(entry.name, style = MaterialTheme.typography.titleMedium)
                                        if (!entry.isDirectory) {
                                            Text("${entry.sizeBytes / 1024} KB", style = MaterialTheme.typography.labelSmall)
                                        }
                                    }
                                }
                                if (!entry.isDirectory) {
                                    OutlinedButton(onClick = {
                                        currentRoot?.let {
                                            repo.enqueueDownload(it.id, entry)
                                            selectedTab = 2
                                        }
                                    }) { Icon(Icons.Default.Download, "Download") }
                                }
                            }
                        }
                    }
                }
            }

            1 -> {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    NexusCard(modifier = Modifier.fillMaxWidth()) {
                        Text("Upload via Android Storage Access Framework", style = MaterialTheme.typography.titleMedium)
                        Spacer(Modifier.height(4.dp))
                        Text("Destination on PC: ${currentRoot?.displayName ?: "Downloads"} / $currentPath", style = MaterialTheme.typography.bodyMedium)
                        Spacer(Modifier.height(10.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = { multiFilePicker.launch(arrayOf("*/*")) },
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(Icons.Default.UploadFile, null)
                                Spacer(Modifier.padding(4.dp))
                                Text("Browse Any Files")
                            }
                        }
                    }
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { mediaPicker.launch("image/*") }, modifier = Modifier.weight(1f)) { Text("Images") }
                        OutlinedButton(onClick = { mediaPicker.launch("video/*") }, modifier = Modifier.weight(1f)) { Text("Videos") }
                        OutlinedButton(onClick = { mediaPicker.launch("audio/*") }, modifier = Modifier.weight(1f)) { Text("Audio") }
                        OutlinedButton(onClick = { multiFilePicker.launch(arrayOf("application/pdf", "text/*")) }, modifier = Modifier.weight(1f)) { Text("Docs") }
                    }
                }
            }

            2 -> {
                LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(jobs, key = { it.id }) { job ->
                        NexusCard(modifier = Modifier.fillMaxWidth()) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(job.fileName, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                                Text(job.direction, style = MaterialTheme.typography.labelMedium, color = NexusColors.AccentBlue)
                            }
                            Spacer(Modifier.height(4.dp))
                            val pct = if (job.totalBytes > 0) (job.bytesTransferred.toFloat() / job.totalBytes.toFloat()).coerceIn(0f, 1f) else 0f
                            LinearProgressIndicator(progress = { pct }, modifier = Modifier.fillMaxWidth())
                            Spacer(Modifier.height(4.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text("${job.status.name} • ${job.message}", style = MaterialTheme.typography.labelSmall)
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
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
                            Text("Recent Completed History", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 8.dp))
                        }
                        items(history, key = { it.id }) { h ->
                            NexusCard(modifier = Modifier.fillMaxWidth()) {
                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Icon(Icons.Default.InsertDriveFile, null, tint = NexusColors.TextSecondary, modifier = Modifier.padding(end = 8.dp))
                                        Text(h.fileName, style = MaterialTheme.typography.bodyLarge)
                                    }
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
