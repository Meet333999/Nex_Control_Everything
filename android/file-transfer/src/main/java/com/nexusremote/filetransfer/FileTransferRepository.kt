package com.nexusremote.filetransfer

import android.content.Context
import android.net.Uri
import android.os.Environment
import android.provider.OpenableColumns
import com.nexusremote.core.network.NexusConnectionManager
import com.nexusremote.core.network.ProtocolConstants
import com.nexusremote.core.storage.NexusDao
import com.nexusremote.core.storage.TransferHistoryEntity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okio.BufferedSink
import java.io.File
import java.io.FileOutputStream
import java.net.URLEncoder
import java.security.MessageDigest
import java.util.UUID

@Serializable
data class AllowedFolderDto(
    val id: String,
    val displayName: String,
    val fullPath: String,
    val readOnly: Boolean = false
)

@Serializable
data class FileEntryDto(
    val name: String,
    val relativePath: String,
    val isDirectory: Boolean,
    val sizeBytes: Long,
    val lastModifiedUtc: String
)

@Serializable
data class UploadInitRequest(
    val fileName: String,
    val totalSize: Long,
    val expectedSha256: String,
    val targetRootId: String,
    val relativeDir: String,
    val conflictPolicy: String,
    val openAfter: Boolean,
    val queueMedia: Boolean
)

@Serializable
data class UploadInitResponse(
    val transferId: String = "",
    val resumeOffset: Long = 0,
    val status: String = "",
    val resolvedFileName: String = "",
    val message: String? = null
)

@Serializable
data class UploadCompleteResponse(
    val verified: Boolean,
    val finalPath: String,
    val actualSha256: String,
    val totalBytes: Long
)

enum class TransferStatus { QUEUED, RUNNING, PAUSED, CONFLICT, COMPLETED, CANCELLED, FAILED }

data class TransferJobUi(
    val id: String,
    val fileName: String,
    val direction: String,
    val bytesTransferred: Long,
    val totalBytes: Long,
    val status: TransferStatus,
    val message: String = "",
    val sourceUri: Uri? = null,
    val targetRootId: String = "downloads",
    val relativeDir: String = "",
    val openAfter: Boolean = false,
    val queueMedia: Boolean = false
)

class FileTransferRepository(
    private val context: Context,
    private val connection: NexusConnectionManager,
    private val dao: NexusDao
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    private val _jobs = MutableStateFlow<List<TransferJobUi>>(emptyList())
    val jobs: StateFlow<List<TransferJobUi>> = _jobs.asStateFlow()

    private val jobHandles = mutableMapOf<String, Job>()
    private val pausedFlags = mutableSetOf<String>()

    private fun baseUrl(): String {
        val host = connection.activeHost.value ?: error("Not connected to a PC")
        return "https://${host.ip}:${host.port}/api/v1/files"
    }

    private fun authRequest(url: String): Request.Builder {
        val host = connection.activeHost.value ?: error("Not connected to a PC")
        return Request.Builder()
            .url(url)
            .header("Authorization", "Bearer ${host.sessionToken}")
            .header("X-Nexus-Device", connection.getDeviceId())
    }

    suspend fun fetchAllowedRoots(): Result<List<AllowedFolderDto>> = runCatching {
        val client = connection.getPinnedHttpClient() ?: error("Not connected")
        val req = authRequest("${baseUrl()}/roots").get().build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) error("HTTP ${resp.code}")
            json.decodeFromString<List<AllowedFolderDto>>(resp.body!!.string())
        }
    }

    suspend fun listRemoteDirectory(rootId: String, path: String = "", query: String = ""): Result<List<FileEntryDto>> = runCatching {
        val client = connection.getPinnedHttpClient() ?: error("Not connected")
        val encPath = URLEncoder.encode(path, "UTF-8")
        val encQ = URLEncoder.encode(query, "UTF-8")
        val req = authRequest("${baseUrl()}/list?rootId=$rootId&path=$encPath&q=$encQ").get().build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) error("HTTP ${resp.code}")
            json.decodeFromString<List<FileEntryDto>>(resp.body!!.string())
        }
    }

    fun enqueueUpload(
        uri: Uri,
        targetRootId: String = "downloads",
        relativeDir: String = "",
        conflictPolicy: String = "ask",
        openAfter: Boolean = false,
        queueMedia: Boolean = false
    ) {
        val (name, size) = queryDisplayNameAndSize(uri)
        val jobId = UUID.randomUUID().toString()
        val initial = TransferJobUi(
            id = jobId,
            fileName = name,
            direction = "Phone → PC",
            bytesTransferred = 0L,
            totalBytes = size,
            status = TransferStatus.QUEUED,
            sourceUri = uri,
            targetRootId = targetRootId,
            relativeDir = relativeDir,
            openAfter = openAfter,
            queueMedia = queueMedia
        )
        upsertJob(initial)
        launchUpload(jobId, conflictPolicy)
    }

    fun resolveConflict(jobId: String, policy: String) {
        if (policy == "cancel" || policy == "skip") {
            updateJob(jobId) { it.copy(status = TransferStatus.CANCELLED, message = "Skipped/Cancelled") }
            return
        }
        launchUpload(jobId, policy)
    }

    fun pauseJob(jobId: String) {
        pausedFlags.add(jobId)
        updateJob(jobId) { it.copy(status = TransferStatus.PAUSED, message = "Paused") }
    }

    fun resumeJob(jobId: String) {
        val job = _jobs.value.firstOrNull { it.id == jobId } ?: return
        pausedFlags.remove(jobId)
        if (job.direction == "Phone → PC") {
            launchUpload(jobId, "ask")
        } else {
            launchDownload(jobId, job.targetRootId, job.relativeDir)
        }
    }

    fun cancelJob(jobId: String) {
        pausedFlags.remove(jobId)
        jobHandles.remove(jobId)?.cancel()
        updateJob(jobId) { it.copy(status = TransferStatus.CANCELLED, message = "Cancelled") }
    }

    private fun launchUpload(jobId: String, conflictPolicy: String) {
        jobHandles[jobId]?.cancel()
        jobHandles[jobId] = scope.launch {
            val job = _jobs.value.firstOrNull { it.id == jobId } ?: return@launch
            val uri = job.sourceUri ?: return@launch
            val client = connection.getPinnedHttpClient() ?: run {
                updateJob(jobId) { it.copy(status = TransferStatus.FAILED, message = "Not connected") }
                return@launch
            }

            try {
                updateJob(jobId) { it.copy(status = TransferStatus.RUNNING, message = "Hashing file...") }
                val (sha256, totalBytes) = computeUriSha256Streaming(uri)

                val initReqBody = json.encodeToString(
                    UploadInitRequest(
                        fileName = job.fileName,
                        totalSize = totalBytes,
                        expectedSha256 = sha256,
                        targetRootId = job.targetRootId,
                        relativeDir = job.relativeDir,
                        conflictPolicy = conflictPolicy,
                        openAfter = job.openAfter,
                        queueMedia = job.queueMedia
                    )
                ).toRequestBody("application/json".toMediaType())

                val initResp = client.newCall(
                    authRequest("${baseUrl()}/upload/init").post(initReqBody).build()
                ).execute().use { resp ->
                    if (!resp.isSuccessful) error("Upload init HTTP ${resp.code}")
                    json.decodeFromString<UploadInitResponse>(resp.body!!.string())
                }

                when (initResp.status) {
                    "conflict" -> {
                        updateJob(jobId) { it.copy(status = TransferStatus.CONFLICT, message = "File exists on PC") }
                        return@launch
                    }
                    "skipped" -> {
                        updateJob(jobId) { it.copy(status = TransferStatus.CANCELLED, message = "Skipped existing file") }
                        return@launch
                    }
                    "error" -> {
                        updateJob(jobId) { it.copy(status = TransferStatus.FAILED, message = initResp.message ?: "Error") }
                        return@launch
                    }
                }

                val transferId = initResp.transferId
                var offset = initResp.resumeOffset
                val chunkBuf = ByteArray(ProtocolConstants.DEFAULT_CHUNK_SIZE)

                context.contentResolver.openInputStream(uri)?.use { stream ->
                    if (offset > 0) {
                        var toSkip = offset
                        while (toSkip > 0) {
                            val skipped = stream.skip(toSkip)
                            if (skipped <= 0) break
                            toSkip -= skipped
                        }
                    }

                    while (offset < totalBytes) {
                        if (pausedFlags.contains(jobId)) {
                            updateJob(jobId) { it.copy(bytesTransferred = offset, status = TransferStatus.PAUSED, message = "Paused") }
                            return@launch
                        }

                        val read = stream.read(chunkBuf)
                        if (read <= 0) break

                        val body = object : RequestBody() {
                            override fun contentType() = "application/octet-stream".toMediaType()
                            override fun contentLength() = read.toLong()
                            override fun writeTo(sink: BufferedSink) {
                                sink.write(chunkBuf, 0, read)
                            }
                        }

                        client.newCall(
                            authRequest("${baseUrl()}/upload/chunk?transferId=$transferId&offset=$offset")
                                .put(body)
                                .build()
                        ).execute().use { resp ->
                            if (!resp.isSuccessful) error("Chunk upload failed HTTP ${resp.code}")
                        }

                        offset += read
                        updateJob(jobId) {
                            it.copy(
                                bytesTransferred = offset,
                                totalBytes = totalBytes,
                                status = TransferStatus.RUNNING,
                                message = "Uploading..."
                            )
                        }
                    }
                } ?: error("Unable to open selected file")

                updateJob(jobId) { it.copy(message = "Verifying SHA-256...") }
                val doneResp = client.newCall(
                    authRequest("${baseUrl()}/upload/complete?transferId=$transferId")
                        .post(ByteArray(0).toRequestBody())
                        .build()
                ).execute().use { resp ->
                    if (!resp.isSuccessful) error("Verify failed HTTP ${resp.code}")
                    json.decodeFromString<UploadCompleteResponse>(resp.body!!.string())
                }

                updateJob(jobId) {
                    it.copy(
                        bytesTransferred = doneResp.totalBytes,
                        totalBytes = doneResp.totalBytes,
                        status = TransferStatus.COMPLETED,
                        message = "Verified & saved"
                    )
                }
                dao.insertTransfer(
                    TransferHistoryEntity(
                        fileName = initResp.resolvedFileName,
                        direction = "Phone → PC",
                        totalBytes = doneResp.totalBytes,
                        status = "Completed",
                        sha256 = doneResp.actualSha256,
                        timestampMs = System.currentTimeMillis()
                    )
                )
            } catch (_: CancellationException) {
                // Cancelled cleanly
            } catch (t: Throwable) {
                updateJob(jobId) { it.copy(status = TransferStatus.FAILED, message = t.message ?: "Transfer failed") }
            }
        }
    }

    fun enqueueDownload(rootId: String, entry: FileEntryDto) {
        val jobId = UUID.randomUUID().toString()
        upsertJob(
            TransferJobUi(
                id = jobId,
                fileName = entry.name,
                direction = "PC → Phone",
                bytesTransferred = 0L,
                totalBytes = entry.sizeBytes,
                status = TransferStatus.QUEUED,
                targetRootId = rootId,
                relativeDir = entry.relativePath
            )
        )
        launchDownload(jobId, rootId, entry.relativePath)
    }

    private fun launchDownload(jobId: String, rootId: String, relativePath: String) {
        jobHandles[jobId]?.cancel()
        jobHandles[jobId] = scope.launch {
            val job = _jobs.value.firstOrNull { it.id == jobId } ?: return@launch
            val client = connection.getPinnedHttpClient() ?: run {
                updateJob(jobId) { it.copy(status = TransferStatus.FAILED, message = "Not connected") }
                return@launch
            }

            try {
                val dlDir = File(
                    Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                    "NexusRemote"
                ).apply { mkdirs() }

                val finalFile = uniqueDestFile(dlDir, job.fileName)
                val partFile = File(dlDir, "${job.fileName}${ProtocolConstants.TEMP_PART_EXTENSION}")
                var existingOffset = if (partFile.exists()) partFile.length() else 0L

                val encPath = URLEncoder.encode(relativePath, "UTF-8")
                val reqBuilder = authRequest("${baseUrl()}/download?rootId=$rootId&path=$encPath").get()
                if (existingOffset > 0) {
                    reqBuilder.header("Range", "bytes=$existingOffset-")
                }

                client.newCall(reqBuilder.build()).execute().use { resp ->
                    if (!resp.isSuccessful && resp.code != 206) error("Download failed HTTP ${resp.code}")
                    val expectedSha = resp.header("X-Content-Sha256") ?: ""
                    val append = resp.code == 206
                    if (!append) existingOffset = 0L

                    val body = resp.body ?: error("Empty download body")
                    val totalSize = if (job.totalBytes > 0) job.totalBytes else (existingOffset + body.contentLength())
                    val buf = ByteArray(ProtocolConstants.DEFAULT_CHUNK_SIZE)
                    var written = existingOffset

                    updateJob(jobId) { it.copy(status = TransferStatus.RUNNING, message = "Downloading...") }

                    FileOutputStream(partFile, append).use { fos ->
                        body.byteStream().use { ins ->
                            while (true) {
                                if (pausedFlags.contains(jobId)) {
                                    updateJob(jobId) { it.copy(bytesTransferred = written, status = TransferStatus.PAUSED, message = "Paused") }
                                    return@launch
                                }
                                val r = ins.read(buf)
                                if (r <= 0) break
                                fos.write(buf, 0, r)
                                written += r
                                updateJob(jobId) {
                                    it.copy(bytesTransferred = written, totalBytes = totalSize, status = TransferStatus.RUNNING)
                                }
                            }
                        }
                    }

                    val actualSha = computeFileSha256(partFile)
                    if (expectedSha.isNotEmpty() && !actualSha.equals(expectedSha, ignoreCase = true)) {
                        partFile.delete()
                        error("SHA-256 mismatch after download")
                    }
                    partFile.renameTo(finalFile)
                    updateJob(jobId) {
                        it.copy(bytesTransferred = written, totalBytes = written, status = TransferStatus.COMPLETED, message = "Saved to Downloads/NexusRemote")
                    }
                    dao.insertTransfer(
                        TransferHistoryEntity(
                            fileName = finalFile.name,
                            direction = "PC → Phone",
                            totalBytes = written,
                            status = "Completed",
                            sha256 = actualSha,
                            timestampMs = System.currentTimeMillis()
                        )
                    )
                }
            } catch (_: CancellationException) {
                // Cancelled cleanly
            } catch (t: Throwable) {
                updateJob(jobId) { it.copy(status = TransferStatus.FAILED, message = t.message ?: "Download failed") }
            }
        }
    }

    private fun computeUriSha256Streaming(uri: Uri): Pair<String, Long> {
        val md = MessageDigest.getInstance("SHA-256")
        val buf = ByteArray(ProtocolConstants.DEFAULT_CHUNK_SIZE)
        var total = 0L
        context.contentResolver.openInputStream(uri)?.use { ins ->
            while (true) {
                val r = ins.read(buf)
                if (r <= 0) break
                md.update(buf, 0, r)
                total += r
            }
        } ?: error("Cannot read URI")
        return md.digest().joinToString("") { "%02x".format(it) } to total
    }

    private fun computeFileSha256(file: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        val buf = ByteArray(ProtocolConstants.DEFAULT_CHUNK_SIZE)
        file.inputStream().use { ins ->
            while (true) {
                val r = ins.read(buf)
                if (r <= 0) break
                md.update(buf, 0, r)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    private fun queryDisplayNameAndSize(uri: Uri): Pair<String, Long> {
        var name = "file_${System.currentTimeMillis()}"
        var size = 0L
        context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                if (nameIdx >= 0) name = cursor.getString(nameIdx) ?: name
                if (sizeIdx >= 0) size = cursor.getLong(sizeIdx)
            }
        }
        return name to size
    }

    private fun uniqueDestFile(dir: File, name: String): File {
        var candidate = File(dir, name)
        if (!candidate.exists()) return candidate
        val stem = name.substringBeforeLast('.', name)
        val ext = if ('.' in name) ".${name.substringAfterLast('.')}" else ""
        var i = 1
        while (candidate.exists()) {
            candidate = File(dir, "$stem ($i)$ext")
            i++
        }
        return candidate
    }

    private fun upsertJob(job: TransferJobUi) {
        _jobs.value = listOf(job) + _jobs.value
    }

    private fun updateJob(jobId: String, transform: (TransferJobUi) -> TransferJobUi) {
        _jobs.value = _jobs.value.map { if (it.id == jobId) transform(it) else it }
    }
}
