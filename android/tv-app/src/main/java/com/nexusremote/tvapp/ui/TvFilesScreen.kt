package com.nexusremote.tvapp.ui

import android.content.Intent
import android.webkit.MimeTypeMap
import androidx.activity.compose.BackHandler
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.InsertDriveFile
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import com.nexusremote.core.network.ConnectionStatus
import com.nexusremote.core.network.NexusConnectionManager
import com.nexusremote.core.storage.NexusDao
import com.nexusremote.core.ui.components.NexusCard
import com.nexusremote.core.ui.components.NexusEmptyState
import com.nexusremote.core.ui.components.NexusErrorBanner
import com.nexusremote.core.ui.theme.NexusColors
import com.nexusremote.discovery.DiscoveredPc
import com.nexusremote.filetransfer.FileTransferRepository
import com.nexusremote.filetransfer.FileTransferScreen
import com.nexusremote.tvapp.server.TvReceiverServer
import java.io.File
import java.text.DateFormat
import java.util.Date

@Composable
fun TvFilesScreen(
    receiver: TvReceiverServer,
    pcConnection: NexusConnectionManager,
    pcFileRepo: FileTransferRepository,
    discoveredHosts: List<DiscoveredPc>,
    dao: NexusDao,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    var selectedTab by remember { mutableIntStateOf(0) }
    val localFiles by receiver.localFiles.collectAsState()
    val pcStatus by pcConnection.status.collectAsState()
    val connectedPhones by receiver.connectedClients.collectAsState()
    var actionNotice by remember { mutableStateOf<String?>(null) }

    BackHandler(onBack = onBack)

    fun openLocalFile(file: File) {
        val ext = file.extension.lowercase()
        val mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "*/*"
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, mime)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        runCatching {
            context.startActivity(Intent.createChooser(intent, "Open ${file.name}"))
        }.onFailure {
            actionNotice = "No installed TV app can open '.${ext.ifEmpty { "file" }}' files directly."
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(NexusColors.Background)
    ) {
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
                    Text("File Transfer", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                }

                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(
                        onClick = { selectedTab = 0 },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (selectedTab == 0) NexusColors.AccentBlue else NexusColors.SurfaceElevated
                        )
                    ) {
                        Text("TV Inbox (${localFiles.size})")
                    }
                    Button(
                        onClick = { selectedTab = 1 },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (selectedTab == 1) NexusColors.AccentBlue else NexusColors.SurfaceElevated
                        )
                    ) {
                        Text("Browse PC Files")
                    }
                }
            }
        }

        if (selectedTab == 0) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                NexusCard {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Receive Files on TV", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                            Text(
                                if (connectedPhones.isNotEmpty()) {
                                    "Phone connected (${connectedPhones.joinToString { it.deviceName }}). Send any video, APK, image, or document from Phone → Transfer tab directly to TV."
                                } else {
                                    "Connect your Phone via QR/Wi-Fi, then use Nexus Remote Transfer tab to upload files straight into TV storage (SHA-256 verified)."
                                },
                                color = NexusColors.TextSecondary,
                                fontSize = 13.sp
                            )
                        }
                        IconButton(onClick = { receiver.refreshLocalFiles() }) {
                            Icon(Icons.Default.Refresh, contentDescription = "Refresh", tint = Color.White)
                        }
                    }
                }

                if (actionNotice != null) {
                    NexusErrorBanner(actionNotice!!)
                }

                if (localFiles.isEmpty()) {
                    NexusEmptyState(
                        title = "No Files Received Yet",
                        subtitle = "Files sent from your Phone will appear here automatically.",
                        icon = Icons.Default.FolderOpen
                    )
                } else {
                    LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(localFiles, key = { it.absolutePath }) { file ->
                            NexusCard {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Row(
                                        modifier = Modifier.weight(1f),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                                    ) {
                                        Icon(
                                            Icons.Default.InsertDriveFile,
                                            contentDescription = null,
                                            tint = NexusColors.AccentBlue
                                        )
                                        Column {
                                            Text(
                                                file.name,
                                                color = Color.White,
                                                fontWeight = FontWeight.SemiBold,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            Text(
                                                "${formatSize(file.length())}  •  ${DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(file.lastModified()))}",
                                                color = NexusColors.TextSecondary,
                                                fontSize = 12.sp
                                            )
                                        }
                                    }

                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        Button(
                                            onClick = { openLocalFile(file) },
                                            colors = ButtonDefaults.buttonColors(containerColor = NexusColors.AccentBlue)
                                        ) {
                                            Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                                            Spacer(Modifier.width(4.dp))
                                            Text("Open")
                                        }
                                        IconButton(onClick = {
                                            file.delete()
                                            receiver.refreshLocalFiles()
                                        }) {
                                            Icon(Icons.Default.Delete, contentDescription = "Delete", tint = NexusColors.Error)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        } else {
            if (pcStatus == ConnectionStatus.CONNECTED) {
                Box(modifier = Modifier.fillMaxSize().padding(12.dp)) {
                    FileTransferScreen(
                        connection = pcConnection,
                        repo = pcFileRepo,
                        dao = dao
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

private fun formatSize(bytes: Long): String {
    return when {
        bytes < 1024L -> "$bytes B"
        bytes < 1024L * 1024L -> "${bytes / 1024L} KB"
        bytes < 1024L * 1024L * 1024L -> String.format("%.1f MB", bytes / (1024.0 * 1024.0))
        else -> String.format("%.2f GB", bytes / (1024.0 * 1024.0 * 1024.0))
    }
}
