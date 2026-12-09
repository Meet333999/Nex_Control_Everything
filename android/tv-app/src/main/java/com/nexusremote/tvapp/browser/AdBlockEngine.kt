package com.nexusremote.tvapp.browser

import java.net.URI
import java.net.URLEncoder
import java.util.Locale

/**
 * Pure Kotlin network & cosmetic ad-blocking engine for the TV In-App Browser.
 * Blocks ad networks, trackers, VAST/VMAP video pre-roll ad calls, pop-under scripts,
 * and unsafe redirect schemes while preserving legitimate video CDNs.
 */
object AdBlockEngine {

    private val blockedHosts: Set<String> = hashSetOf(
        // Major Ad Networks & Exchanges
        "doubleclick.net",
        "adservice.google.com",
        "googlesyndication.com",
        "googletagservices.com",
        "googletagmanager.com",
        "googleadservices.com",
        "pagead2.googlesyndication.com",
        "tpc.googlesyndication.com",
        "ade.googlesyndication.com",
        "google-analytics.com",
        "ssl.google-analytics.com",
        "analytics.google.com",
        "fundingchoicesmessages.google.com",
        "adnxs.com",
        "ib.adnxs.com",
        "amazon-adsystem.com",
        "aax.amazon-adsystem.com",
        "criteo.com",
        "casalemedia.com",
        "pubmatic.com",
        "rubiconproject.com",
        "openx.net",
        "indexww.com",
        "smartadserver.com",
        "adform.net",
        "adroll.com",
        "advertising.com",
        "adtechus.com",
        "media.net",
        "bidswitch.net",
        "Sharethrough.com".lowercase(),
        "triplelift.com",
        "3lift.com",
        "yieldmo.com",
        "teads.tv",
        "sovrn.com",
        "lijit.com",
        "spotxchange.com",
        "spotx.tv",
        "springserve.com",
        "fwmrm.net",
        "innovid.com",
        "imasdk.googleapis.com",

        // Native / Clickbait / Content Recommendation Ads
        "taboola.com",
        "outbrain.com",
        "mgid.com",
        "revcontent.com",
        "zergnet.com",
        "content.ad",
        "nativo.com",

        // Pop-under / Aggressive Video Streaming Ad Networks
        "popads.net",
        "popcash.net",
        "propellerads.com",
        "propush.me",
        "adsterra.com",
        "effectivegatecpm.com",
        "highperformanceformat.com",
        "profitabledisplaynetwork.com",
        "exoclick.com",
        "exosrv.com",
        "trafficjunky.net",
        "juicyads.com",
        "clickadu.com",
        "hilltopads.net",
        "acscdn.com",
        "admaven.com",
        "onclkds.com",
        "onclickalgo.com",
        "pushance.com",
        "dolohen.com",
        "pemsrv.com",
        "realsrv.com",
        "a-ads.com",

        // Analytics / Trackers / Beacons
        "scorecardresearch.com",
        "quantserve.com",
        "chartbeat.com",
        "hotjar.com",
        "fullstory.com",
        "mixpanel.com",
        "amplitude.com",
        "segment.io",
        "segment.com",
        "appsflyer.com",
        "branch.io",
        "adjust.com",
        "braze.com",
        "onesignal.com",
        "moatads.com",
        "doubleverify.com",
        "adsafeprotected.com",
        "omtrdc.net",
        "demdex.net",
        "krxd.net",
        "bluekai.com",
        "rlcdn.com",
        "addthis.com",
        "sharethis.com",
        "connect.facebook.net",
        "pixel.facebook.com",
        "ads-twitter.com",
        "analytics.twitter.com",
        "bat.bing.com",
        "ads.yahoo.com",
        "analytics.yahoo.com",
        "adcolony.com",
        "unityads.unity3d.com",
        "applovin.com",
        "vungle.com",
        "chartboost.com",
        "ironsrc.com",
        "inmobi.com",
        "mopub.com",
        "flurry.com"
    )

    private val blockedHostPrefixes = listOf(
        "ad.",
        "ads.",
        "adserver.",
        "adservice.",
        "adtrack.",
        "analytics.",
        "beacon.",
        "metrics.",
        "pixel.",
        "pop.",
        "popup.",
        "pubads.",
        "stats.",
        "telemetry.",
        "track.",
        "tracker.",
        "tracking.",
        "vast."
    )

    private val blockedUrlSubstrings = listOf(
        "/pagead/",
        "/gampad/",
        "/ptracking",
        "/get_midroll_info",
        "/api/stats/ads",
        "/api/stats/atr",
        "/ad_break",
        "/adsense/",
        "/adserver",
        "/adserve",
        "/adservice",
        "/advert/",
        "/adverts/",
        "/adframe",
        "/popunder",
        "/vast.xml",
        "/vmap.xml",
        "adformat=",
        "ad_type=",
        "adunit=",
        "ad_tag=",
        "imasdk",
        "prebid.",
        "pbjs.",
        "gpt.js",
        "adsbygoogle.js",
        "show_ads.js"
    )

    // Legitimate hosts that may contain generic path tokens should never be prefix-blocked
    private val trustedMediaAllowlist = setOf(
        "googlevideo.com",
        "youtube.com",
        "www.youtube.com",
        "m.youtube.com",
        "youtu.be",
        "vimeo.com",
        "player.vimeo.com",
        "twitch.tv",
        "www.twitch.tv",
        "dailymotion.com",
        "duckduckgo.com",
        "github.com"
    )

    fun isBlockedRequest(rawUrl: String): Boolean {
        val uri = runCatching { URI(rawUrl.trim()) }.getOrNull() ?: return false
        val scheme = uri.scheme?.lowercase(Locale.US) ?: return false
        if (scheme == "data" || scheme == "blob" || scheme == "about") return false
        if (scheme != "http" && scheme != "https") return true

        val host = uri.host?.lowercase(Locale.US)?.trimEnd('.') ?: return false
        val pathAndQuery = ((uri.rawPath ?: "") + "?" + (uri.rawQuery ?: "")).lowercase(Locale.US)

        if (matchesBlockedDomain(host)) return true

        if (!isAllowlistedHost(host)) {
            if (blockedHostPrefixes.any { host.startsWith(it) || host.contains(".$it") }) {
                return true
            }
        }

        if (blockedUrlSubstrings.any { pathAndQuery.contains(it) }) {
            return true
        }

        return false
    }

    private fun isAllowlistedHost(host: String): Boolean {
        if (trustedMediaAllowlist.contains(host)) return true
        return trustedMediaAllowlist.any { host.endsWith(".$it") }
    }

    internal fun matchesBlockedDomain(host: String): Boolean {
        var candidate = host
        while (candidate.isNotEmpty()) {
            if (blockedHosts.contains(candidate)) return true
            val dot = candidate.indexOf('.')
            if (dot == -1) break
            candidate = candidate.substring(dot + 1)
        }
        return false
    }

    fun isSafeNavigationScheme(rawUrl: String): Boolean {
        val scheme = runCatching { URI(rawUrl.trim()).scheme?.lowercase(Locale.US) }.getOrNull() ?: return false
        return scheme == "http" || scheme == "https"
    }

    fun coerceNavigableUrl(input: String): String {
        val trimmed = input.trim()
        if (trimmed.isEmpty()) return "https://duckduckgo.com"
        if (trimmed.startsWith("https://", ignoreCase = true) || trimmed.startsWith("http://", ignoreCase = true)) {
            return trimmed
        }
        val looksLikeHost = !trimmed.contains(' ') && trimmed.contains('.')
        return if (looksLikeHost) {
            "https://$trimmed"
        } else {
            "https://duckduckgo.com/?q=${URLEncoder.encode(trimmed, "UTF-8")}"
        }
    }

    /**
     * Lightweight cosmetic filter + popup blocker injected into loaded pages to hide
     * banner containers, video pre-roll overlays, and skip/overlay clutter.
     */
    val COSMETIC_INJECTION_JS: String = """
        (function() {
            if (window.__nexusAdShieldInstalled) return;
            window.__nexusAdShieldInstalled = true;
            window.open = function() { return null; };
            var css = [
                '.adsbygoogle, ins.adsbygoogle, [id^="google_ads_iframe"], [id^="div-gpt-ad"]',
                '.ytp-ad-module, .ytp-ad-overlay-container, .ytp-ad-player-overlay, ytd-ad-slot-renderer',
                'ytd-promoted-sparkles-web-renderer, .video-ads, .ad-showing .ytp-ad-image-overlay',
                '[class*="ad-banner"], [class*="ad-overlay"], [id*="taboola"], [id*="outbrain"]',
                '.popup-ad, .popunder, [data-ad-slot], [aria-label="Advertisement"]'
            ].join(',') + ' { display: none !important; visibility: hidden !important; pointer-events: none !important; }';
            var style = document.createElement('style');
            style.type = 'text/css';
            style.appendChild(document.createTextNode(css));
            (document.head || document.documentElement).appendChild(style);
        })();
    """.trimIndent()
}
