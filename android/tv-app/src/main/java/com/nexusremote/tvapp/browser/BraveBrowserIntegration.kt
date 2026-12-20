package com.nexusremote.tvapp.browser

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.TimeUnit

@Serializable
private data class GitHubReleaseDto(
    @SerialName("tag_name") val tagName: String = "",
    val prerelease: Boolean = false,
    val draft: Boolean = false,
    val assets: List<GitHubAssetDto> = emptyList()
)

@Serializable
private data class GitHubAssetDto(
    val name: String = "",
    @SerialName("browser_download_url") val downloadUrl: String = "",
    val size: Long = 0L
)

/**
 * Integrates official Brave Browser (with Brave's native C++/Rust Brave Shields ad & tracker engine)
 * cleanly with Nexus Remote TV:
 * - Detects installed Brave / Brave Beta / Brave Nightly packages
 * - Opens links sent from Phone or Windows PC directly inside Brave Browser
 * - Provides 1-click official GitHub release download & installer tailored to TV CPU ABI (useful on Android TV where Play Store hides mobile Brave)
 */
object BraveBrowserIntegration {

    private val bravePackages = listOf(
        "com.brave.browser",
        "com.brave.browser_beta",
        "com.brave.browser_nightly"
    )

    private val json = Json { ignoreUnknownKeys = true }

    private val http = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .build()

    fun findInstalledBravePackage(context: Context): String? {
        val pm = context.packageManager
        for (pkg in bravePackages) {
            val found = runCatching {
                pm.getPackageInfo(pkg, 0)
                true
            }.getOrDefault(false)
            if (found) return pkg
        }
        return null
    }

    fun isPreferBraveEnabled(context: Context): Boolean {
        val prefs = context.getSharedPreferences("nexus_tv_browser_prefs", Context.MODE_PRIVATE)
        return prefs.getBoolean("prefer_brave_browser", true)
    }

    fun setPreferBraveEnabled(context: Context, enabled: Boolean) {
        val prefs = context.getSharedPreferences("nexus_tv_browser_prefs", Context.MODE_PRIVATE)
        prefs.edit().putBoolean("prefer_brave_browser", enabled).apply()
    }

    fun openUrlInBrave(context: Context, rawUrl: String): Boolean {
        val pkg = findInstalledBravePackage(context) ?: return false
        val safeUrl = UBlockFilterEngine.coerceNavigableUrl(rawUrl)
        return runCatching {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(safeUrl)).apply {
                setPackage(pkg)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            true
        }.getOrDefault(false)
    }

    fun launchBraveHome(context: Context): Boolean {
        val pkg = findInstalledBravePackage(context) ?: return false
        return runCatching {
            val launch = context.packageManager.getLaunchIntentForPackage(pkg)?.apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            } ?: Intent(Intent.ACTION_VIEW, Uri.parse("https://duckduckgo.com")).apply {
                setPackage(pkg)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(launch)
            true
        }.getOrDefault(false)
    }

    private const val LAST_ANDROID_9_BRAVE_TAG = "v1.80.126"

    /**
     * Fetches the official Brave Android APK matching the TV's CPU ABI and Android OS version
     * from GitHub Releases, saves it into app-private filesDir/tv_received, and launches the
     * Android APK installer prompt.
     *
     * Important: Brave v1.81+ dropped Android 9 (Pie, API 28), so Android 9 TVs are pinned to
     * v1.80.126 (the final official Android 9-compatible release).
     */
    suspend fun downloadAndInstallLatestBrave(
        context: Context,
        onStatus: (String) -> Unit
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val isAndroid9OrOlder = Build.VERSION.SDK_INT <= Build.VERSION_CODES.P
            val releases: List<GitHubReleaseDto> = if (isAndroid9OrOlder) {
                onStatus("Finding Brave $LAST_ANDROID_9_BRAVE_TAG (final Android 9 release)...")
                val tagReq = Request.Builder()
                    .url("https://api.github.com/repos/brave/brave-browser/releases/tags/$LAST_ANDROID_9_BRAVE_TAG")
                    .header("Accept", "application/vnd.github+json")
                    .header("User-Agent", "NexusRemoteTV/1.0")
                    .get()
                    .build()
                listOf(
                    http.newCall(tagReq).execute().use { resp ->
                        if (!resp.isSuccessful) error("GitHub API HTTP ${resp.code} for $LAST_ANDROID_9_BRAVE_TAG")
                        json.decodeFromString<GitHubReleaseDto>(resp.body!!.string())
                    }
                )
            } else {
                onStatus("Checking official Brave Browser release on GitHub...")
                val releasesReq = Request.Builder()
                    .url("https://api.github.com/repos/brave/brave-browser/releases?per_page=15")
                    .header("Accept", "application/vnd.github+json")
                    .header("User-Agent", "NexusRemoteTV/1.0")
                    .get()
                    .build()
                http.newCall(releasesReq).execute().use { resp ->
                    if (!resp.isSuccessful) error("GitHub API HTTP ${resp.code}")
                    json.decodeFromString<List<GitHubReleaseDto>>(resp.body!!.string())
                }
            }

            val abis = Build.SUPPORTED_ABIS.map { it.lowercase() }
            val isArm64 = abis.any { it.contains("arm64") }
            val isX86_64 = abis.any { it.contains("x86_64") }
            val isX86 = !isX86_64 && abis.any { it == "x86" }

            // Android 9 (API 28) works best with Bravearm64Universal/BraveMonoarm64 on arm64,
            // and BraveMonoarm on 32-bit Android TVs (very common on Android 9 TV boxes).
            val preferredNames = when {
                isArm64 -> listOf("Bravearm64Universal.apk", "BraveMonoarm64.apk", "Bravearm64.apk")
                isX86_64 -> listOf("BraveMonox64.apk", "Bravex64.apk")
                isX86 -> listOf("BraveMonox86.apk", "Bravex86.apk")
                else -> listOf("BraveMonoarm.apk", "Bravearm.apk")
            }

            var chosenRelease: GitHubReleaseDto? = null
            var chosenAsset: GitHubAssetDto? = null
            for (rel in releases) {
                if (rel.draft || rel.prerelease) continue
                for (targetName in preferredNames) {
                    val match = rel.assets.firstOrNull { it.name.equals(targetName, ignoreCase = true) }
                    if (match != null && match.downloadUrl.isNotBlank()) {
                        chosenRelease = rel
                        chosenAsset = match
                        break
                    }
                }
                if (chosenAsset != null) break
            }

            val asset = chosenAsset ?: error("No compatible Brave Android APK found in recent releases")
            val tag = chosenRelease?.tagName.orEmpty()
            val outDir = File(context.filesDir, "tv_received").apply { mkdirs() }
            val apkFile = File(outDir, "BraveBrowser-${tag.replace('/', '_')}.apk")

            onStatus("Downloading Brave $tag (${asset.name})...")
            val dlReq = Request.Builder()
                .url(asset.downloadUrl)
                .header("User-Agent", "NexusRemoteTV/1.0")
                .get()
                .build()

            http.newCall(dlReq).execute().use { resp ->
                if (!resp.isSuccessful) error("Download failed HTTP ${resp.code}")
                val body = resp.body ?: error("Empty response body")
                val total = body.contentLength().coerceAtLeast(asset.size)
                body.byteStream().use { ins ->
                    FileOutputStream(apkFile).use { outs ->
                        val buf = ByteArray(64 * 1024)
                        var copied = 0L
                        var lastPct = -1
                        while (true) {
                            val r = ins.read(buf)
                            if (r <= 0) break
                            outs.write(buf, 0, r)
                            copied += r
                            if (total > 0) {
                                val pct = ((copied * 100L) / total).toInt().coerceIn(0, 100)
                                if (pct != lastPct && pct % 5 == 0) {
                                    lastPct = pct
                                    onStatus("Downloading Brave $tag: $pct% (${copied / (1024 * 1024)} MB)")
                                }
                            }
                        }
                    }
                }
            }

            onStatus("Launching installer for ${apkFile.name}...")
            withContext(Dispatchers.Main) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !context.packageManager.canRequestPackageInstalls()) {
                    val permIntent = Intent(
                        Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.parse("package:${context.packageName}")
                    ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    context.startActivity(permIntent)
                }
                val apkUri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", apkFile)
                val installIntent = Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(apkUri, "application/vnd.android.package-archive")
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                context.startActivity(installIntent)
            }
        }
    }
}
