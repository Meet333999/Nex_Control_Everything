package com.nexusremote.tvapp.ui

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.os.Message
import android.view.View
import android.view.ViewGroup
import android.webkit.JavascriptInterface
import android.webkit.ServiceWorkerClient
import android.webkit.ServiceWorkerController
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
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
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.AutoFixHigh
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.nexusremote.core.ui.theme.NexusColors
import com.nexusremote.tvapp.browser.BraveBrowserIntegration
import com.nexusremote.tvapp.browser.RequestType
import com.nexusremote.tvapp.browser.UBlockFilterEngine
import com.nexusremote.tvapp.browser.UBlockListManager
import com.nexusremote.tvapp.browser.UBlockScriptlets
import kotlinx.coroutines.launch
import java.io.ByteArrayInputStream
import java.net.URI
import java.util.concurrent.atomic.AtomicReference

private data class QuickBookmark(val label: String, val url: String)

private data class BlockedLogEntry(
    val url: String,
    val rule: String,
    val source: String
)

private val defaultBookmarks = listOf(
    QuickBookmark("DuckDuckGo", "https://duckduckgo.com"),
    QuickBookmark("YouTube", "https://www.youtube.com"),
    QuickBookmark("Vimeo", "https://vimeo.com/watch"),
    QuickBookmark("Archive Video", "https://archive.org/details/movies"),
    QuickBookmark("Twitch", "https://www.twitch.tv")
)

private val TRANSPARENT_1X1_GIF: ByteArray = byteArrayOf(
    0x47, 0x49, 0x46, 0x38, 0x39, 0x61, 0x01, 0x00, 0x01, 0x00,
    0x80.toByte(), 0x00, 0x00, 0x00, 0x00, 0x00, 0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte(),
    0x21, 0xF9.toByte(), 0x04, 0x01, 0x00, 0x00, 0x00, 0x00,
    0x2C, 0x00, 0x00, 0x00, 0x00, 0x01, 0x00, 0x01, 0x00,
    0x00, 0x02, 0x02, 0x44, 0x01, 0x00, 0x3B
)

/**
 * Android TV In-App Browser powered by a full uBlock Origin-style filter & scriptlet engine:
 * - Parses ABP / uBO filter lists (EasyList, uAssets, Peter Lowe) + auto-updater
 * - Intercepts both WebView & ServiceWorker requests
 * - Traps pop-ups/pop-unders via multiple-window interception
 * - Neutralizes anti-adblock scripts and invisible full-screen video click-hijack overlays
 * - Interactive uBO Extension Panel (per-site power, Strict 3rd-Party Medium Mode, Element Zapper, My Filters)
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun TvAdBlockBrowserScreen(
    requestedUrl: String?,
    mediaPlayPauseTrigger: Int,
    onUrlConsumed: () -> Unit,
    onExitBrowser: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val uboEngine = remember { UBlockFilterEngine() }
    val listManager = remember { UBlockListManager(context.applicationContext, uboEngine) }

    var bravePkg by remember { mutableStateOf(BraveBrowserIntegration.findInstalledBravePackage(context)) }
    var preferBrave by remember { mutableStateOf(BraveBrowserIntegration.isPreferBraveEnabled(context)) }
    var braveInstallInProgress by remember { mutableStateOf(false) }
    var braveStatusMsg by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(listManager) {
        listManager.initializeAsync(autoFetchMissingLists = true)
    }

    val totalRuleCount by listManager.totalRules.collectAsState()
    val subscriptions by listManager.subscriptionStates.collectAsState()
    val isUpdatingLists by listManager.isUpdating.collectAsState()
    val updateStatus by listManager.updateStatus.collectAsState()

    var currentInput by remember { mutableStateOf(requestedUrl ?: "https://duckduckgo.com") }
    var activeUrl by remember { mutableStateOf(UBlockFilterEngine.coerceNavigableUrl(currentInput)) }
    val currentPageUrlRef = remember { AtomicReference(activeUrl) }

    var siteTrusted by remember { mutableStateOf(false) }
    var strict3pEnabled by remember { mutableStateOf(uboEngine.strictThirdPartyScriptsAndFrames) }
    var killOverlaysEnabled by remember { mutableStateOf(uboEngine.killOverlayClickHijacks) }
    var youtubeAdSkipEnabled by remember { mutableStateOf(uboEngine.youtubeAdSkipEnabled) }
    var sameSiteRedirectLock by remember { mutableStateOf(true) }
    var zapperActive by remember { mutableStateOf(false) }

    var showUboPanel by remember { mutableStateOf(false) }
    var uboTab by remember { mutableIntStateOf(0) } // 0 = Control, 1 = Lists, 2 = My Filters
    var myFiltersDraft by remember { mutableStateOf(listManager.getMyFilters()) }

    var blockedCount by remember { mutableIntStateOf(0) }
    var blockedPopups by remember { mutableIntStateOf(0) }
    var loadProgress by remember { mutableIntStateOf(0) }
    var pageTitle by remember { mutableStateOf("Nexus uBlock Browser") }
    var noticeText by remember { mutableStateOf<String?>(null) }
    val recentBlockedLogs = remember { mutableStateListOf<BlockedLogEntry>() }

    var fullscreenCustomView by remember { mutableStateOf<View?>(null) }
    var customViewCallback by remember { mutableStateOf<WebChromeClient.CustomViewCallback?>(null) }

    fun currentHost(): String = runCatching {
        UBlockFilterEngine.normalizeHost(URI(currentPageUrlRef.get()).host.orEmpty())
    }.getOrDefault("")

    fun recordBlocked(url: String, rule: String, source: String) {
        blockedCount++
        recentBlockedLogs.add(0, BlockedLogEntry(url, rule, source))
        if (recentBlockedLogs.size > 45) {
            recentBlockedLogs.removeAt(recentBlockedLogs.lastIndex)
        }
    }

    val webView = remember {
        WebView(context).apply {
            isFocusable = true
            isFocusableInTouchMode = true
            settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = true
                mediaPlaybackRequiresUserGesture = false
                useWideViewPort = true
                loadWithOverviewMode = true
                builtInZoomControls = false
                displayZoomControls = false
                // Intercept popups via WebChromeClient.onCreateWindow instead of redirecting main tab
                setSupportMultipleWindows(true)
                javaScriptCanOpenWindowsAutomatically = false
                cacheMode = WebSettings.LOAD_DEFAULT
                // Preserve the TV WebView's real Chromium version (important on Android 9 TVs)
                // while presenting a desktop Linux UA so YouTube/video sites render TV-friendly layout
                // without serving unsupported newer JS syntax.
                val defaultUa = userAgentString.orEmpty()
                val chromeMatch = Regex("""Chrome/\d+\.\d+\.\d+\.\d+""").find(defaultUa)?.value
                userAgentString = if (chromeMatch != null) {
                    "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) $chromeMatch Safari/537.36"
                } else {
                    defaultUa.replace("; wv", "").replace("Mobile ", "")
                }
            }

            addJavascriptInterface(object {
                @JavascriptInterface
                fun onElementZapped(selector: String) {
                    post {
                        val host = currentHost()
                        listManager.addCustomCosmeticRule(host, selector)
                        myFiltersDraft = listManager.getMyFilters()
                        noticeText = "Zapped '$selector' on ${host.ifEmpty { "page" }}"
                    }
                }
            }, "NexusZapperBridge")
        }
    }

    fun resolvePageContextUrl(request: WebResourceRequest?): String {
        val headers = request?.requestHeaders
        val referer = headers?.entries?.firstOrNull { it.key.equals("Referer", ignoreCase = true) }?.value
        return if (!referer.isNullOrBlank()) referer else currentPageUrlRef.get()
    }

    fun buildBlockedResponse(type: RequestType): WebResourceResponse {
        return when (type) {
            RequestType.SCRIPT -> WebResourceResponse(
                "application/javascript",
                "utf-8",
                ByteArrayInputStream("/*blocked*/".toByteArray(Charsets.UTF_8))
            )
            RequestType.STYLESHEET -> WebResourceResponse(
                "text/css",
                "utf-8",
                ByteArrayInputStream(ByteArray(0))
            )
            RequestType.IMAGE -> WebResourceResponse(
                "image/gif",
                null,
                ByteArrayInputStream(TRANSPARENT_1X1_GIF)
            )
            RequestType.XHR -> WebResourceResponse(
                "application/json",
                "utf-8",
                ByteArrayInputStream("{}".toByteArray(Charsets.UTF_8))
            )
            else -> WebResourceResponse(
                "text/plain",
                "utf-8",
                ByteArrayInputStream(ByteArray(0))
            )
        }
    }

    fun injectShieldScripts(view: WebView?) {
        val host = currentHost()
        if (uboEngine.isSiteTrusted(host)) return
        val selectors = uboEngine.getCosmeticSelectorsForHost(host)
        view?.evaluateJavascript(
            UBlockScriptlets.buildBootstrapScript(
                cosmeticSelectors = selectors,
                killOverlays = uboEngine.killOverlayClickHijacks,
                youtubeAdSkip = uboEngine.youtubeAdSkipEnabled
            ),
            null
        )
    }

    // Plug ServiceWorker bypass leak on Android 7.0+ (including Android 9 TV)
    DisposableEffect(uboEngine) {
        runCatching {
            val swCtrl = ServiceWorkerController.getInstance()
            swCtrl.setServiceWorkerClient(object : ServiceWorkerClient() {
                override fun shouldInterceptRequest(request: WebResourceRequest?): WebResourceResponse? {
                    val url = request?.url?.toString() ?: return null
                    val type = UBlockFilterEngine.classifyRequest(url, request.isForMainFrame, request.requestHeaders)
                    val decision = uboEngine.evaluateRequest(url, resolvePageContextUrl(request), type)
                    if (decision.blocked) {
                        webView.post {
                            recordBlocked(url, decision.matchedRule ?: "sw-block", decision.listSource ?: "uBO SW")
                        }
                        return buildBlockedResponse(type)
                    }
                    return super.shouldInterceptRequest(request)
                }
            })
        }
        onDispose {
            runCatching { ServiceWorkerController.getInstance().setServiceWorkerClient(null) }
        }
    }

    LaunchedEffect(requestedUrl) {
        if (!requestedUrl.isNullOrBlank()) {
            val safe = UBlockFilterEngine.coerceNavigableUrl(requestedUrl)
            currentInput = safe
            activeUrl = safe
            currentPageUrlRef.set(safe)
            siteTrusted = uboEngine.isSiteTrusted(currentHost())
            webView.loadUrl(safe)
            onUrlConsumed()
        }
    }

    LaunchedEffect(mediaPlayPauseTrigger) {
        if (mediaPlayPauseTrigger > 0) {
            webView.evaluateJavascript(
                "(function(){var v=document.querySelector('video'); if(v){if(v.paused)v.play(); else v.pause();}})();",
                null
            )
        }
    }

    DisposableEffect(webView) {
        webView.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(view: WebView?, request: WebResourceRequest?): WebResourceResponse? {
                val url = request?.url?.toString() ?: return null
                val type = UBlockFilterEngine.classifyRequest(url, request.isForMainFrame, request.requestHeaders)
                val decision = uboEngine.evaluateRequest(url, resolvePageContextUrl(request), type)
                if (decision.blocked) {
                    view?.post {
                        recordBlocked(url, decision.matchedRule ?: "matched", decision.listSource ?: "uBO")
                    }
                    return buildBlockedResponse(type)
                }
                return super.shouldInterceptRequest(view, request)
            }

            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                val target = request?.url?.toString() ?: return false
                if (!UBlockFilterEngine.isSafeNavigationScheme(target)) {
                    blockedPopups++
                    noticeText = "Blocked unsafe redirect"
                    return true
                }
                val decision = uboEngine.evaluateRequest(target, currentPageUrlRef.get(), RequestType.DOCUMENT)
                if (decision.blocked) {
                    blockedPopups++
                    recordBlocked(target, decision.matchedRule ?: "nav-block", decision.listSource ?: "uBO")
                    noticeText = "Blocked ad redirect (${decision.matchedRule})"
                    return true
                }
                if (sameSiteRedirectLock && !siteTrusted) {
                    val curHost = currentHost()
                    val dstHost = runCatching { UBlockFilterEngine.normalizeHost(URI(target).host.orEmpty()) }.getOrDefault("")
                    if (curHost.isNotEmpty() && dstHost.isNotEmpty() && !UBlockFilterEngine.isSameSite(curHost, dstHost)) {
                        blockedPopups++
                        recordBlocked(target, "redirect-lock:$dstHost", "Redirect Lock")
                        noticeText = "Blocked off-site redirect to $dstHost"
                        return true
                    }
                }
                currentInput = target
                currentPageUrlRef.set(target)
                siteTrusted = uboEngine.isSiteTrusted(currentHost())
                return false
            }

            override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                if (!url.isNullOrBlank()) {
                    currentInput = url
                    currentPageUrlRef.set(url)
                }
                val host = currentHost()
                siteTrusted = uboEngine.isSiteTrusted(host)
                injectShieldScripts(view)
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                if (!url.isNullOrBlank()) {
                    currentInput = url
                    currentPageUrlRef.set(url)
                }
                val host = currentHost()
                siteTrusted = uboEngine.isSiteTrusted(host)
                if (!siteTrusted) {
                    injectShieldScripts(view)
                    if (zapperActive) {
                        view?.evaluateJavascript(UBlockScriptlets.buildZapperToggleScript(true), null)
                    }
                }
            }
        }

        webView.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                loadProgress = newProgress
                // Inject early during document parsing so pop-under & YouTube ad scripts get neutralized fast
                if (newProgress == 15 || newProgress == 35 || newProgress == 65) {
                    injectShieldScripts(view)
                }
            }

            override fun onReceivedTitle(view: WebView?, title: String?) {
                if (!title.isNullOrBlank()) pageTitle = title
            }

            override fun onCreateWindow(
                view: WebView?,
                isDialog: Boolean,
                isUserGesture: Boolean,
                resultMsg: Message?
            ): Boolean {
                // Kill non-gesture JS pop-unders & ad windows immediately;
                // only navigate in same tab if genuine user-tapped clean http(s) link
                val href = view?.hitTestResult?.extra
                if (!isUserGesture || href.isNullOrBlank() || !UBlockFilterEngine.isSafeNavigationScheme(href)) {
                    blockedPopups++
                    recordBlocked(href ?: "window.open()", "popup-blocked", "uBO Popup Shield")
                    return false
                }
                val decision = uboEngine.evaluateRequest(href, currentPageUrlRef.get(), RequestType.POPUP)
                if (decision.blocked) {
                    blockedPopups++
                    recordBlocked(href, decision.matchedRule ?: "popup-rule", decision.listSource ?: "uBO")
                    return false
                }
                if (!isDialog) {
                    currentInput = href
                    currentPageUrlRef.set(href)
                    view.loadUrl(href)
                }
                return false
            }

            override fun onShowCustomView(view: View?, callback: CustomViewCallback?) {
                if (fullscreenCustomView != null) {
                    callback?.onCustomViewHidden()
                    return
                }
                fullscreenCustomView = view
                customViewCallback = callback
            }

            override fun onHideCustomView() {
                fullscreenCustomView = null
                customViewCallback?.onCustomViewHidden()
                customViewCallback = null
            }
        }

        webView.loadUrl(activeUrl)

        onDispose {
            runCatching {
                webView.stopLoading()
                webView.destroy()
            }
        }
    }

    BackHandler {
        when {
            fullscreenCustomView != null -> {
                fullscreenCustomView = null
                customViewCallback?.onCustomViewHidden()
                customViewCallback = null
            }
            showUboPanel -> showUboPanel = false
            zapperActive -> {
                zapperActive = false
                webView.evaluateJavascript(UBlockScriptlets.buildZapperToggleScript(false), null)
            }
            webView.canGoBack() -> webView.goBack()
            else -> onExitBrowser()
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(NexusColors.Background)
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            // Top TV Browser Toolbar
            Surface(
                color = NexusColors.Surface,
                tonalElevation = 2.dp
            ) {
                Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = onExitBrowser,
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
                        ) {
                            Icon(Icons.Default.Home, contentDescription = "Home", modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("TV Home", fontSize = 13.sp)
                        }

                        IconButton(onClick = { if (webView.canGoBack()) webView.goBack() }) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = Color.White)
                        }
                        IconButton(onClick = { if (webView.canGoForward()) webView.goForward() }) {
                            Icon(Icons.AutoMirrored.Filled.ArrowForward, contentDescription = "Forward", tint = Color.White)
                        }
                        IconButton(onClick = { webView.reload() }) {
                            Icon(Icons.Default.Refresh, contentDescription = "Reload", tint = Color.White)
                        }

                        OutlinedTextField(
                            value = currentInput,
                            onValueChange = { currentInput = it },
                            singleLine = true,
                            placeholder = { Text("Enter link or search video...", color = NexusColors.TextSecondary) },
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                            keyboardActions = KeyboardActions(onGo = {
                                val next = UBlockFilterEngine.coerceNavigableUrl(currentInput)
                                currentInput = next
                                activeUrl = next
                                currentPageUrlRef.set(next)
                                webView.loadUrl(next)
                            }),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = NexusColors.AccentBlue,
                                unfocusedBorderColor = NexusColors.Border,
                                focusedTextColor = Color.White,
                                unfocusedTextColor = Color.White
                            ),
                            modifier = Modifier.weight(1f)
                        )

                        Button(
                            onClick = {
                                val next = UBlockFilterEngine.coerceNavigableUrl(currentInput)
                                currentInput = next
                                activeUrl = next
                                currentPageUrlRef.set(next)
                                webView.loadUrl(next)
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = NexusColors.AccentBlue)
                        ) {
                            Text("Go")
                        }

                        // Zapper Quick Toggle
                        OutlinedButton(
                            onClick = {
                                zapperActive = !zapperActive
                                webView.evaluateJavascript(UBlockScriptlets.buildZapperToggleScript(zapperActive), null)
                                noticeText = if (zapperActive) "Zapper ON: click any ad element to hide forever" else "Zapper OFF"
                            },
                            border = BorderStroke(1.dp, if (zapperActive) NexusColors.Warning else NexusColors.Border)
                        ) {
                            Icon(
                                Icons.Default.AutoFixHigh,
                                contentDescription = "Element Zapper",
                                tint = if (zapperActive) NexusColors.Warning else Color.White,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(Modifier.width(4.dp))
                            Text(if (zapperActive) "Zap ON" else "Zap", fontSize = 12.sp)
                        }

                        // Clickable uBlock Origin Shield Button
                        val shieldColor = when {
                            siteTrusted -> NexusColors.TextMuted
                            strict3pEnabled -> NexusColors.AccentBlue
                            else -> NexusColors.Error
                        }
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .clip(RoundedCornerShape(12.dp))
                                .background(shieldColor.copy(alpha = 0.18f))
                                .border(1.5.dp, shieldColor, RoundedCornerShape(12.dp))
                                .clickable { showUboPanel = !showUboPanel }
                                .padding(horizontal = 12.dp, vertical = 6.dp)
                        ) {
                            Icon(
                                Icons.Default.Shield,
                                contentDescription = "uBlock Origin Panel",
                                tint = shieldColor,
                                modifier = Modifier.size(20.dp)
                            )
                            Spacer(Modifier.width(6.dp))
                            Column {
                                Text(
                                    text = if (siteTrusted) "uBO PAUSED" else if (strict3pEnabled) "uBO STRICT" else "uBO SHIELD",
                                    color = Color.White,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = "$blockedCount ads • $blockedPopups pop",
                                    color = NexusColors.TextSecondary,
                                    fontSize = 10.sp
                                )
                            }
                        }
                    }

                    Spacer(Modifier.height(6.dp))

                    // Quick Bookmarks & Filter Engine Status
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(defaultBookmarks) { bm ->
                                OutlinedButton(
                                    onClick = {
                                        currentInput = bm.url
                                        activeUrl = bm.url
                                        currentPageUrlRef.set(bm.url)
                                        webView.loadUrl(bm.url)
                                    },
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                    modifier = Modifier.height(30.dp)
                                ) {
                                    Icon(Icons.Default.PlayCircle, contentDescription = null, modifier = Modifier.size(14.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text(bm.label, fontSize = 11.sp)
                                }
                            }
                        }

                        Text(
                            text = noticeText ?: updateStatus ?: "$pageTitle  •  $totalRuleCount uBO rules",
                            color = NexusColors.TextSecondary,
                            fontSize = 11.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(start = 12.dp)
                        )
                    }

                    if (loadProgress in 1..99) {
                        Spacer(Modifier.height(4.dp))
                        LinearProgressIndicator(
                            progress = { loadProgress / 100f },
                            modifier = Modifier.fillMaxWidth().height(2.dp),
                            color = NexusColors.AccentBlue
                        )
                    }

                    Spacer(Modifier.height(6.dp))

                    // Brave Browser Native Shields Bar
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(Color(0xFF1F1622))
                            .border(1.dp, Color(0xFFFB542B).copy(alpha = 0.55f), RoundedCornerShape(10.dp))
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        if (bravePkg != null) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                Text(
                                    text = "Brave Browser Detected ($bravePkg)",
                                    color = Color(0xFFFF8C69),
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    text = "• Auto-open incoming TV links in Brave:",
                                    color = NexusColors.TextSecondary,
                                    fontSize = 11.sp
                                )
                                Switch(
                                    checked = preferBrave,
                                    onCheckedChange = { enabled ->
                                        preferBrave = enabled
                                        BraveBrowserIntegration.setPreferBraveEnabled(context, enabled)
                                    }
                                )
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(
                                    onClick = { BraveBrowserIntegration.openUrlInBrave(context, currentPageUrlRef.get()) },
                                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFFB542B)),
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                    modifier = Modifier.height(34.dp)
                                ) {
                                    Icon(Icons.Default.OpenInNew, contentDescription = null, modifier = Modifier.size(15.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("Open Page in Brave", fontSize = 12.sp)
                                }
                            }
                        } else {
                            Text(
                                text = braveStatusMsg ?: "Want full native Brave Shields? Install official Brave Browser on this TV (controlled via your Phone/PC mouse!).",
                                color = NexusColors.TextPrimary,
                                fontSize = 12.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f).padding(end = 10.dp)
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(
                                    onClick = { bravePkg = BraveBrowserIntegration.findInstalledBravePackage(context) },
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                    modifier = Modifier.height(32.dp)
                                ) {
                                    Text("Re-check", fontSize = 11.sp)
                                }
                                Button(
                                    onClick = {
                                        if (braveInstallInProgress) return@Button
                                        braveInstallInProgress = true
                                        scope.launch {
                                            BraveBrowserIntegration.downloadAndInstallLatestBrave(context) { st ->
                                                braveStatusMsg = st
                                            }.onFailure { err ->
                                                braveStatusMsg = "Install error: ${err.message}"
                                            }
                                            braveInstallInProgress = false
                                            bravePkg = BraveBrowserIntegration.findInstalledBravePackage(context)
                                        }
                                    },
                                    enabled = !braveInstallInProgress,
                                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFFB542B)),
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                                    modifier = Modifier.height(32.dp)
                                ) {
                                    Text(
                                        if (braveInstallInProgress) {
                                            "Downloading..."
                                        } else if (android.os.Build.VERSION.SDK_INT <= android.os.Build.VERSION_CODES.P) {
                                            "Install Brave (Android 9)"
                                        } else {
                                            "Install Official Brave APK"
                                        },
                                        fontSize = 12.sp
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // Main Split: WebView + Optional uBlock Origin Side Drawer
            Row(modifier = Modifier.fillMaxSize().weight(1f)) {
                AndroidView(
                    factory = {
                        webView.apply {
                            (parent as? ViewGroup)?.removeView(this)
                        }
                    },
                    modifier = Modifier.fillMaxHeight().weight(1f)
                )

                if (showUboPanel) {
                    Surface(
                        modifier = Modifier
                            .width(380.dp)
                            .fillMaxHeight(),
                        color = NexusColors.Surface,
                        border = BorderStroke(1.dp, NexusColors.Border)
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text("uBlock Origin Shield", color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                                IconButton(onClick = { showUboPanel = false }) {
                                    Icon(Icons.Default.Close, contentDescription = "Close", tint = Color.White)
                                }
                            }

                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                Button(
                                    onClick = { uboTab = 0 },
                                    modifier = Modifier.weight(1f),
                                    contentPadding = PaddingValues(4.dp),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = if (uboTab == 0) NexusColors.AccentBlue else NexusColors.SurfaceElevated
                                    )
                                ) { Text("Control", fontSize = 12.sp) }
                                Button(
                                    onClick = { uboTab = 1 },
                                    modifier = Modifier.weight(1f),
                                    contentPadding = PaddingValues(4.dp),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = if (uboTab == 1) NexusColors.AccentBlue else NexusColors.SurfaceElevated
                                    )
                                ) { Text("Lists", fontSize = 12.sp) }
                                Button(
                                    onClick = {
                                        myFiltersDraft = listManager.getMyFilters()
                                        uboTab = 2
                                    },
                                    modifier = Modifier.weight(1f),
                                    contentPadding = PaddingValues(4.dp),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = if (uboTab == 2) NexusColors.AccentBlue else NexusColors.SurfaceElevated
                                    )
                                ) { Text("My Filters", fontSize = 12.sp) }
                            }

                            when (uboTab) {
                                0 -> {
                                    val host = currentHost().ifEmpty { "current page" }
                                    Button(
                                        onClick = {
                                            listManager.toggleSiteTrusted(host)
                                            siteTrusted = uboEngine.isSiteTrusted(host)
                                            webView.reload()
                                        },
                                        modifier = Modifier.fillMaxWidth(),
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = if (siteTrusted) NexusColors.TextMuted else NexusColors.AccentBlue
                                        )
                                    ) {
                                        Icon(Icons.Default.PowerSettingsNew, contentDescription = null, modifier = Modifier.size(18.dp))
                                        Spacer(Modifier.width(8.dp))
                                        Text(if (siteTrusted) "Paused on $host (Tap to Enable)" else "Active on $host (Tap to Pause)")
                                    }

                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text("Strict 3rd-Party Scripts & Frames", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                                            Text("uBO Medium Mode: blocks unknown pop & ad scripts", color = NexusColors.TextSecondary, fontSize = 11.sp)
                                        }
                                        Switch(
                                            checked = strict3pEnabled,
                                            onCheckedChange = { enabled ->
                                                strict3pEnabled = enabled
                                                listManager.setStrictThirdParty(enabled)
                                                webView.reload()
                                            }
                                        )
                                    }

                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text("Kill Video Click-Hijack Overlays", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                                            Text("Removes invisible transparent divs over video players", color = NexusColors.TextSecondary, fontSize = 11.sp)
                                        }
                                        Switch(
                                            checked = killOverlaysEnabled,
                                            onCheckedChange = { enabled ->
                                                killOverlaysEnabled = enabled
                                                listManager.setKillOverlays(enabled)
                                                webView.reload()
                                            }
                                        )
                                    }

                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text("YouTube Ad Skip & Strip", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                                            Text("Strips ad payloads, mutes/skips video ads & hides promos", color = NexusColors.TextSecondary, fontSize = 11.sp)
                                        }
                                        Switch(
                                            checked = youtubeAdSkipEnabled,
                                            onCheckedChange = { enabled ->
                                                youtubeAdSkipEnabled = enabled
                                                listManager.setYoutubeAdSkip(enabled)
                                                webView.reload()
                                            }
                                        )
                                    }

                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text("Same-Site Redirect Lock", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                                            Text("Blocks off-domain redirects when clicking video Play", color = NexusColors.TextSecondary, fontSize = 11.sp)
                                        }
                                        Switch(
                                            checked = sameSiteRedirectLock,
                                            onCheckedChange = { sameSiteRedirectLock = it }
                                        )
                                    }

                                    Text(
                                        "Blocked Requests Log ($blockedCount ads, $blockedPopups popups)",
                                        color = NexusColors.AccentBlue,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.SemiBold
                                    )

                                    LazyColumn(
                                        modifier = Modifier.weight(1f),
                                        verticalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        items(recentBlockedLogs) { log ->
                                            Column(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .clip(RoundedCornerShape(8.dp))
                                                    .background(NexusColors.SurfaceElevated)
                                                    .padding(8.dp)
                                            ) {
                                                Text(
                                                    text = log.rule,
                                                    color = NexusColors.Error,
                                                    fontSize = 11.sp,
                                                    fontWeight = FontWeight.Bold,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                                Text(
                                                    text = log.url,
                                                    color = NexusColors.TextSecondary,
                                                    fontSize = 10.sp,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            }
                                        }
                                    }
                                }

                                1 -> {
                                    Text(
                                        "Active Rules: $totalRuleCount",
                                        color = NexusColors.Success,
                                        fontWeight = FontWeight.SemiBold,
                                        fontSize = 13.sp
                                    )
                                    Button(
                                        onClick = { listManager.updateAllEnabledLists() },
                                        enabled = !isUpdatingLists,
                                        modifier = Modifier.fillMaxWidth(),
                                        colors = ButtonDefaults.buttonColors(containerColor = NexusColors.AccentBlue)
                                    ) {
                                        Text(if (isUpdatingLists) "Updating..." else "Update Filter Lists Now")
                                    }
                                    LazyColumn(
                                        modifier = Modifier.weight(1f),
                                        verticalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        items(subscriptions, key = { it.id }) { sub ->
                                            Row(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .clip(RoundedCornerShape(8.dp))
                                                    .background(NexusColors.SurfaceElevated)
                                                    .padding(horizontal = 10.dp, vertical = 6.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.SpaceBetween
                                            ) {
                                                Column(modifier = Modifier.weight(1f)) {
                                                    Text(sub.title, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                                                    Text(sub.ruleCountText, color = NexusColors.TextSecondary, fontSize = 10.sp)
                                                }
                                                Switch(
                                                    checked = sub.enabled,
                                                    onCheckedChange = { en ->
                                                        listManager.setListEnabled(sub.id, en)
                                                    }
                                                )
                                            }
                                        }
                                    }
                                }

                                2 -> {
                                    Text(
                                        "Custom ABP / uBlock Rules (1 per line, e.g. ||ads.site.com^ or site.com##.popup)",
                                        color = NexusColors.TextSecondary,
                                        fontSize = 11.sp
                                    )
                                    OutlinedTextField(
                                        value = myFiltersDraft,
                                        onValueChange = { myFiltersDraft = it },
                                        modifier = Modifier.fillMaxWidth().weight(1f),
                                        colors = OutlinedTextFieldDefaults.colors(
                                            focusedTextColor = Color.White,
                                            unfocusedTextColor = Color.White,
                                            focusedBorderColor = NexusColors.AccentBlue,
                                            unfocusedBorderColor = NexusColors.Border
                                        )
                                    )
                                    Button(
                                        onClick = {
                                            listManager.saveMyFilters(myFiltersDraft)
                                            webView.reload()
                                            noticeText = "Saved & applied My Filters"
                                        },
                                        modifier = Modifier.fillMaxWidth(),
                                        colors = ButtonDefaults.buttonColors(containerColor = NexusColors.AccentBlue)
                                    ) {
                                        Text("Apply & Reload Page")
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // Fullscreen HTML5 Video Overlay
        fullscreenCustomView?.let { customView ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black)
            ) {
                AndroidView(
                    factory = { ctx ->
                        FrameLayout(ctx).apply {
                            (customView.parent as? ViewGroup)?.removeView(customView)
                            addView(
                                customView,
                                FrameLayout.LayoutParams(
                                    ViewGroup.LayoutParams.MATCH_PARENT,
                                    ViewGroup.LayoutParams.MATCH_PARENT
                                )
                            )
                        }
                    },
                    modifier = Modifier.fillMaxSize()
                )
                IconButton(
                    onClick = {
                        fullscreenCustomView = null
                        customViewCallback?.onCustomViewHidden()
                        customViewCallback = null
                    },
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(16.dp)
                        .background(Color.Black.copy(alpha = 0.6f), RoundedCornerShape(20.dp))
                ) {
                    Icon(Icons.Default.Close, contentDescription = "Exit Fullscreen", tint = Color.White)
                }
            }
        }
    }
}
