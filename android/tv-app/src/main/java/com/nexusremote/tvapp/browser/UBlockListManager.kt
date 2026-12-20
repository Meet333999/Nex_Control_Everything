package com.nexusremote.tvapp.browser

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.util.concurrent.TimeUnit

data class FilterSubscription(
    val id: String,
    val title: String,
    val url: String,
    val enabledByDefault: Boolean
)

data class SubscriptionUiState(
    val id: String,
    val title: String,
    val enabled: Boolean,
    val ruleCountText: String,
    val lastUpdatedMs: Long
)

/**
 * Manages built-in offline uBlock lists, official remote filter list subscriptions
 * (uBlock Origin uAssets, EasyList, EasyPrivacy, Peter Lowe), custom 'My Filters',
 * and per-site allowlists, compiling all active sources into UBlockFilterEngine.
 */
class UBlockListManager(
    private val context: Context,
    val engine: UBlockFilterEngine
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val prefs = context.getSharedPreferences("nexus_ubo_settings", Context.MODE_PRIVATE)
    private val cacheDir = File(context.filesDir, "ublock_lists").apply { mkdirs() }

    private val http = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .build()

    val subscriptions = listOf(
        FilterSubscription(
            id = "ubo_filters",
            title = "uBlock Origin – Filters",
            url = "https://ublockorigin.github.io/uAssetsCDN/filters/filters.min.txt",
            enabledByDefault = true
        ),
        FilterSubscription(
            id = "ubo_quick_fixes",
            title = "uBlock Origin – Quick Fixes",
            url = "https://ublockorigin.github.io/uAssetsCDN/filters/quick-fixes.min.txt",
            enabledByDefault = true
        ),
        FilterSubscription(
            id = "ubo_badware",
            title = "uBlock Origin – Badware & Popups",
            url = "https://ublockorigin.github.io/uAssetsCDN/filters/badware.min.txt",
            enabledByDefault = true
        ),
        FilterSubscription(
            id = "ubo_privacy",
            title = "uBlock Origin – Privacy",
            url = "https://ublockorigin.github.io/uAssetsCDN/filters/privacy.min.txt",
            enabledByDefault = true
        ),
        FilterSubscription(
            id = "easylist",
            title = "EasyList (Ads & Pop-unders)",
            url = "https://easylist.to/easylist/easylist.txt",
            enabledByDefault = true
        ),
        FilterSubscription(
            id = "peter_lowe",
            title = "Peter Lowe's Ad & Tracking Server List",
            url = "https://pgl.yoyo.org/adservers/serverlist.php?hostformat=adblockplus&showintro=0",
            enabledByDefault = true
        ),
        FilterSubscription(
            id = "easyprivacy",
            title = "EasyPrivacy (Trackers)",
            url = "https://easylist.to/easylist/easyprivacy.txt",
            enabledByDefault = false
        )
    )

    private val _subscriptionStates = MutableStateFlow<List<SubscriptionUiState>>(emptyList())
    val subscriptionStates: StateFlow<List<SubscriptionUiState>> = _subscriptionStates.asStateFlow()

    private val _totalRules = MutableStateFlow(0)
    val totalRules: StateFlow<Int> = _totalRules.asStateFlow()

    private val _isUpdating = MutableStateFlow(false)
    val isUpdating: StateFlow<Boolean> = _isUpdating.asStateFlow()

    private val _updateStatus = MutableStateFlow<String?>(null)
    val updateStatus: StateFlow<String?> = _updateStatus.asStateFlow()

    init {
        engine.strictThirdPartyScriptsAndFrames = prefs.getBoolean("strict_3p", false)
        engine.killOverlayClickHijacks = prefs.getBoolean("kill_overlays", true)
        engine.youtubeAdSkipEnabled = prefs.getBoolean("youtube_ad_skip", true)
        engine.updateSiteTrustSettings(
            trusted = prefs.getStringSet("trusted_sites", emptySet()).orEmpty(),
            thirdPartyAllowed = prefs.getStringSet("3p_allowed_sites", emptySet()).orEmpty()
        )
        // Compile small bundled offline lists synchronously so the very first WebView page load
        // is already protected instead of racing against IO initialization.
        compileBundledListsSync()
    }

    private fun compileBundledListsSync() {
        val bundled = loadBundledAssets()
        val myFilters = getMyFilters()
        if (myFilters.isNotBlank()) {
            bundled.add("My Filters" to myFilters.lineSequence())
        }
        engine.compileLists(bundled)
        _totalRules.value = engine.getRuleCount()
    }

    private fun loadBundledAssets(): ArrayList<Pair<String, Sequence<String>>> {
        val lists = ArrayList<Pair<String, Sequence<String>>>()
        listOf("ublock/core_filters.txt", "ublock/popups_vast.txt", "ublock/cosmetic_rules.txt").forEach { assetPath ->
            runCatching {
                val content = context.assets.open(assetPath).bufferedReader(Charsets.UTF_8).use { it.readText() }
                lists.add("Bundled ($assetPath)" to content.lineSequence())
            }
        }
        return lists
    }

    fun initializeAsync(autoFetchMissingLists: Boolean = true) {
        scope.launch {
            recompileFromDisk()
            if (autoFetchMissingLists) {
                val now = System.currentTimeMillis()
                val staleThresholdMs = 4L * 24L * 60L * 60L * 1000L // 4 days
                val needsUpdate = subscriptions.any { sub ->
                    if (!isListEnabled(sub.id)) return@any false
                    val f = listFile(sub.id)
                    val ts = prefs.getLong("list_ts_${sub.id}", 0L)
                    !f.exists() || (now - ts) > staleThresholdMs
                }
                if (needsUpdate) {
                    updateAllEnabledListsInternal()
                }
            }
        }
    }

    fun isListEnabled(id: String): Boolean {
        val default = subscriptions.firstOrNull { it.id == id }?.enabledByDefault ?: false
        return prefs.getBoolean("list_enabled_$id", default)
    }

    fun setListEnabled(id: String, enabled: Boolean) {
        prefs.edit().putBoolean("list_enabled_$id", enabled).apply()
        scope.launch { recompileFromDisk() }
    }

    fun setStrictThirdParty(enabled: Boolean) {
        engine.strictThirdPartyScriptsAndFrames = enabled
        prefs.edit().putBoolean("strict_3p", enabled).apply()
    }

    fun setKillOverlays(enabled: Boolean) {
        engine.killOverlayClickHijacks = enabled
        prefs.edit().putBoolean("kill_overlays", enabled).apply()
    }

    fun setYoutubeAdSkip(enabled: Boolean) {
        engine.youtubeAdSkipEnabled = enabled
        prefs.edit().putBoolean("youtube_ad_skip", enabled).apply()
    }

    fun toggleSiteTrusted(siteHost: String) {
        val norm = UBlockFilterEngine.normalizeHost(siteHost)
        if (norm.isEmpty()) return
        val current = prefs.getStringSet("trusted_sites", emptySet()).orEmpty().toMutableSet()
        if (current.contains(norm)) current.remove(norm) else current.add(norm)
        prefs.edit().putStringSet("trusted_sites", current).apply()
        engine.updateSiteTrustSettings(
            trusted = current,
            thirdPartyAllowed = prefs.getStringSet("3p_allowed_sites", emptySet()).orEmpty()
        )
    }

    fun toggleThirdPartyAllowedForSite(siteHost: String) {
        val norm = UBlockFilterEngine.normalizeHost(siteHost)
        if (norm.isEmpty()) return
        val current = prefs.getStringSet("3p_allowed_sites", emptySet()).orEmpty().toMutableSet()
        if (current.contains(norm)) current.remove(norm) else current.add(norm)
        prefs.edit().putStringSet("3p_allowed_sites", current).apply()
        engine.updateSiteTrustSettings(
            trusted = prefs.getStringSet("trusted_sites", emptySet()).orEmpty(),
            thirdPartyAllowed = current
        )
    }

    fun getMyFilters(): String = prefs.getString("my_filters_text", "").orEmpty()

    fun saveMyFilters(text: String) {
        prefs.edit().putString("my_filters_text", text).apply()
        scope.launch { recompileFromDisk() }
    }

    fun addCustomCosmeticRule(host: String, selector: String) {
        val cleanHost = UBlockFilterEngine.normalizeHost(host)
        val ruleLine = if (cleanHost.isNotEmpty()) "$cleanHost##$selector" else "##$selector"
        val current = getMyFilters()
        if (!current.lines().contains(ruleLine)) {
            val updated = if (current.isBlank()) ruleLine else "$current\n$ruleLine"
            saveMyFilters(updated)
        }
    }

    fun updateAllEnabledLists() {
        if (_isUpdating.value) return
        scope.launch { updateAllEnabledListsInternal() }
    }

    private fun updateAllEnabledListsInternal() {
        _isUpdating.value = true
        _updateStatus.value = "Updating uBlock Origin & EasyList filters..."
        var updatedCount = 0
        var lastError: String? = null
        try {
            for (sub in subscriptions) {
                if (!isListEnabled(sub.id)) continue
                runCatching {
                    val req = Request.Builder()
                        .url(sub.url)
                        .header("User-Agent", "NexusRemoteTV/1.0 uBlock-Compatible")
                        .get()
                        .build()
                    http.newCall(req).execute().use { resp ->
                        if (resp.isSuccessful) {
                            val body = resp.body?.string().orEmpty()
                            if (body.length > 256) {
                                listFile(sub.id).writeText(body, Charsets.UTF_8)
                                prefs.edit().putLong("list_ts_${sub.id}", System.currentTimeMillis()).apply()
                                updatedCount++
                            }
                        } else {
                            lastError = "HTTP ${resp.code}"
                        }
                    }
                }.onFailure { err ->
                    lastError = err.javaClass.simpleName
                }
            }
            recompileFromDisk()
            _updateStatus.value = if (updatedCount > 0) {
                "Updated $updatedCount filter list(s) (${_totalRules.value} active rules)"
            } else if (lastError != null) {
                "List update failed ($lastError); ${_totalRules.value} bundled rules active"
            } else {
                "Using bundled offline filters (${_totalRules.value} rules)"
            }
        } finally {
            _isUpdating.value = false
        }
    }

    private fun recompileFromDisk() {
        val lists = loadBundledAssets()

        val uiStates = ArrayList<SubscriptionUiState>()
        for (sub in subscriptions) {
            val enabled = isListEnabled(sub.id)
            val f = listFile(sub.id)
            val ts = prefs.getLong("list_ts_${sub.id}", 0L)
            var lineCount = 0
            if (f.exists()) {
                val text = runCatching { f.readText(Charsets.UTF_8) }.getOrNull()
                if (!text.isNullOrBlank()) {
                    val seq = text.lineSequence()
                    lineCount = seq.count { it.isNotBlank() && !it.startsWith("!") && !it.startsWith("[") }
                    if (enabled) {
                        lists.add(sub.title to text.lineSequence())
                    }
                }
            }
            uiStates.add(
                SubscriptionUiState(
                    id = sub.id,
                    title = sub.title,
                    enabled = enabled,
                    ruleCountText = if (lineCount > 0) "$lineCount rules cached" else "Pending Wi-Fi download",
                    lastUpdatedMs = ts
                )
            )
        }

        val myFilters = getMyFilters()
        if (myFilters.isNotBlank()) {
            lists.add("My Filters" to myFilters.lineSequence())
        }

        engine.compileLists(lists)
        _totalRules.value = engine.getRuleCount()
        _subscriptionStates.value = uiStates
    }

    private fun listFile(id: String): File = File(cacheDir, "$id.txt")
}
