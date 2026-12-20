package com.nexusremote.tvapp.browser

import java.net.URI
import java.net.URLEncoder
import java.util.Locale

enum class RequestType {
    DOCUMENT,
    SUBDOCUMENT,
    SCRIPT,
    STYLESHEET,
    IMAGE,
    XHR,
    MEDIA,
    POPUP,
    OTHER
}

data class BlockDecision(
    val blocked: Boolean,
    val matchedRule: String? = null,
    val listSource: String? = null
)

data class NetworkRule(
    val raw: String,
    val source: String,
    val isException: Boolean,
    val anchoredHost: String?,
    val patternLower: String,
    val isRegex: Boolean,
    val regex: Regex?,
    val thirdPartyOnly: Boolean?,
    val allowedTypes: Set<RequestType>?,
    val excludedTypes: Set<RequestType>?,
    val includeDomains: Set<String>?,
    val excludeDomains: Set<String>?,
    val isImportant: Boolean
)

class CompiledRuleset(
    val blockedHostsFast: Set<String>,
    val importantHostsFast: Set<String>,
    val exceptionHostsFast: Set<String>,
    val blockedByHost: Map<String, List<NetworkRule>>,
    val importantByHost: Map<String, List<NetworkRule>>,
    val exceptionByHost: Map<String, List<NetworkRule>>,
    val genericBlockedRules: List<NetworkRule>,
    val genericImportantRules: List<NetworkRule>,
    val genericExceptionRules: List<NetworkRule>,
    val genericCosmeticSelectors: List<String>,
    val domainCosmeticSelectors: Map<String, List<String>>,
    val domainCosmeticExceptions: Map<String, Set<String>>,
    val totalRuleCount: Int
) {
    companion object {
        val EMPTY = CompiledRuleset(
            blockedHostsFast = emptySet(),
            importantHostsFast = emptySet(),
            exceptionHostsFast = emptySet(),
            blockedByHost = emptyMap(),
            importantByHost = emptyMap(),
            exceptionByHost = emptyMap(),
            genericBlockedRules = emptyList(),
            genericImportantRules = emptyList(),
            genericExceptionRules = emptyList(),
            genericCosmeticSelectors = emptyList(),
            domainCosmeticSelectors = emptyMap(),
            domainCosmeticExceptions = emptyMap(),
            totalRuleCount = 0
        )
    }
}

/**
 * Thread-safe Adblock Plus / uBlock Origin compatible filter engine.
 * Evaluates network rules (`||domain^`, `$3p`, `$script`, `$~image`, `$subdocument`, `$popup`,
 * `$document`, `$important`, `$domain=`, `@@` exceptions) and cosmetic selectors (`##`, `#@#`)
 * using lock-free immutable snapshots.
 */
class UBlockFilterEngine {

    @Volatile
    private var ruleset: CompiledRuleset = CompiledRuleset.EMPTY

    @Volatile
    var strictThirdPartyScriptsAndFrames: Boolean = false

    @Volatile
    var killOverlayClickHijacks: Boolean = true

    @Volatile
    var youtubeAdSkipEnabled: Boolean = true

    @Volatile
    private var trustedSites: Set<String> = emptySet()

    @Volatile
    private var thirdPartyAllowedSites: Set<String> = emptySet()

    fun getRuleCount(): Int = ruleset.totalRuleCount
    fun isSiteTrusted(siteHost: String): Boolean = matchesDomainSet(normalizeHost(siteHost), trustedSites)
    fun isThirdPartyAllowedForSite(siteHost: String): Boolean = matchesDomainSet(normalizeHost(siteHost), thirdPartyAllowedSites)
    fun getTrustedSites(): Set<String> = trustedSites

    fun updateSiteTrustSettings(trusted: Set<String>, thirdPartyAllowed: Set<String>) {
        trustedSites = trusted.map { normalizeHost(it) }.filter { it.isNotEmpty() }.toSet()
        thirdPartyAllowedSites = thirdPartyAllowed.map { normalizeHost(it) }.filter { it.isNotEmpty() }.toSet()
    }

    /**
     * Parses multiple named filter lists into a new immutable CompiledRuleset atomically.
     */
    fun compileLists(namedLists: List<Pair<String, Sequence<String>>>) {
        val blockedHostsFast = HashSet<String>(16384)
        val importantHostsFast = HashSet<String>(256)
        val exceptionHostsFast = HashSet<String>(512)
        val blockedByHost = HashMap<String, MutableList<NetworkRule>>(4096)
        val importantByHost = HashMap<String, MutableList<NetworkRule>>(256)
        val exceptionByHost = HashMap<String, MutableList<NetworkRule>>(512)
        val genericBlocked = ArrayList<NetworkRule>(512)
        val genericImportant = ArrayList<NetworkRule>(64)
        val genericExceptions = ArrayList<NetworkRule>(128)
        val genericCosmetic = LinkedHashSet<String>(1024)
        val domainCosmetic = HashMap<String, MutableList<String>>(512)
        val domainCosmeticExc = HashMap<String, MutableSet<String>>(64)
        var count = 0

        for ((sourceName, lines) in namedLists) {
            lines.forEach { rawLine ->
                val line = rawLine.trim()
                if (line.isEmpty() ||
                    line.startsWith("!") ||
                    line.startsWith("[") ||
                    line.startsWith("# ") ||
                    line == "#"
                ) {
                    return@forEach
                }

                // Hosts-file style entries (0.0.0.0 domain.com / 127.0.0.1 domain.com)
                if (line.startsWith("0.0.0.0 ") || line.startsWith("127.0.0.1 ")) {
                    val host = line.substringAfter(' ').trim().substringBefore(' ').lowercase(Locale.US)
                    if (host.contains('.') && host != "localhost") {
                        blockedHostsFast.add(host)
                        count++
                    }
                    return@forEach
                }

                // Cosmetic filter check (##, #@#, #?#)
                val excIdx = line.indexOf("#@#")
                if (excIdx >= 0) {
                    val domainsPart = line.substring(0, excIdx)
                    val selector = line.substring(excIdx + 3).trim()
                    if (isValidCssSelector(selector) && domainsPart.isNotEmpty()) {
                        domainsPart.split(',').forEach { dom ->
                            val clean = dom.trim().lowercase(Locale.US)
                            if (clean.isNotEmpty()) {
                                domainCosmeticExc.getOrPut(clean) { HashSet() }.add(selector)
                            }
                        }
                        count++
                    }
                    return@forEach
                }

                val cosIdx = line.indexOf("##")
                if (cosIdx >= 0 && !line.contains("#?#") && !line.contains("#$#") && !line.contains("##+js")) {
                    val domainsPart = line.substring(0, cosIdx).trim()
                    val selector = line.substring(cosIdx + 2).trim()
                    if (isValidCssSelector(selector)) {
                        if (domainsPart.isEmpty()) {
                            if (genericCosmetic.size < 2500) genericCosmetic.add(selector)
                        } else {
                            domainsPart.split(',').forEach { dom ->
                                val clean = dom.trim().lowercase(Locale.US)
                                if (clean.isNotEmpty() && !clean.startsWith("~")) {
                                    domainCosmetic.getOrPut(clean) { ArrayList() }.add(selector)
                                }
                            }
                        }
                        count++
                    }
                    return@forEach
                } else if (cosIdx >= 0 || line.contains("#?#") || line.contains("#$#") || line.contains("#@?#")) {
                    // Unsupported extended procedural cosmetic / scriptlet line
                    return@forEach
                }

                val netRule = parseNetworkRule(line, sourceName) ?: return@forEach
                count++

                val fastHostOnly = netRule.anchoredHost != null &&
                    netRule.patternLower.isEmpty() &&
                    netRule.regex == null &&
                    netRule.thirdPartyOnly == null &&
                    netRule.allowedTypes == null &&
                    netRule.excludedTypes == null &&
                    netRule.includeDomains == null &&
                    netRule.excludeDomains == null

                if (fastHostOnly) {
                    when {
                        netRule.isException -> exceptionHostsFast.add(netRule.anchoredHost!!)
                        netRule.isImportant -> importantHostsFast.add(netRule.anchoredHost!!)
                        else -> blockedHostsFast.add(netRule.anchoredHost!!)
                    }
                } else if (netRule.anchoredHost != null) {
                    val targetMap = when {
                        netRule.isException -> exceptionByHost
                        netRule.isImportant -> importantByHost
                        else -> blockedByHost
                    }
                    targetMap.getOrPut(netRule.anchoredHost) { ArrayList(2) }.add(netRule)
                } else {
                    when {
                        netRule.isException -> genericExceptions.add(netRule)
                        netRule.isImportant -> genericImportant.add(netRule)
                        else -> genericBlocked.add(netRule)
                    }
                }
            }
        }

        ruleset = CompiledRuleset(
            blockedHostsFast = blockedHostsFast,
            importantHostsFast = importantHostsFast,
            exceptionHostsFast = exceptionHostsFast,
            blockedByHost = blockedByHost,
            importantByHost = importantByHost,
            exceptionByHost = exceptionByHost,
            genericBlockedRules = genericBlocked,
            genericImportantRules = genericImportant,
            genericExceptionRules = genericExceptions,
            genericCosmeticSelectors = genericCosmetic.toList(),
            domainCosmeticSelectors = domainCosmetic,
            domainCosmeticExceptions = domainCosmeticExc,
            totalRuleCount = count
        )
    }

    fun evaluateRequest(
        rawUrl: String,
        pageUrl: String?,
        requestType: RequestType
    ): BlockDecision {
        val uri = runCatching { URI(rawUrl.trim()) }.getOrNull() ?: return BlockDecision(false)
        val scheme = uri.scheme?.lowercase(Locale.US) ?: return BlockDecision(false)
        if (scheme == "data" || scheme == "blob" || scheme == "about") return BlockDecision(false)
        if (scheme != "http" && scheme != "https") {
            return BlockDecision(true, "non-http-scheme:$scheme", "uBO Safety")
        }

        val reqHost = normalizeHost(uri.host ?: return BlockDecision(false))
        val pageHost = pageUrl?.let { runCatching { normalizeHost(URI(it).host.orEmpty()) }.getOrNull() }.orEmpty()

        // Site power button disabled -> allow everything on this site
        if (pageHost.isNotEmpty() && isSiteTrusted(pageHost)) {
            return BlockDecision(false)
        }

        val current = ruleset
        val isThirdParty = pageHost.isNotEmpty() && !isSameSite(reqHost, pageHost)
        val urlLower = rawUrl.lowercase(Locale.US)
        val pathAndQuery = ((uri.rawPath ?: "") + if (uri.rawQuery != null) "?${uri.rawQuery}" else "").lowercase(Locale.US)

        // 0) $important blocking rules always override @@ exceptions (matching uBlock Origin semantics)
        matchedDomainEntry(reqHost, current.importantHostsFast)?.let { dom ->
            return BlockDecision(true, "||$dom^\$important", "Important Rule")
        }
        findMatchingHostRule(reqHost, urlLower, pathAndQuery, pageHost, isThirdParty, requestType, current.importantByHost)?.let { rule ->
            return BlockDecision(true, rule.raw, rule.source)
        }
        current.genericImportantRules.firstOrNull { rule ->
            ruleMatches(rule, urlLower, pathAndQuery, pageHost, isThirdParty, requestType)
        }?.let { rule ->
            return BlockDecision(true, rule.raw, rule.source)
        }

        // 1) Exceptions (@@) override normal block rules
        if (matchesDomainSet(reqHost, current.exceptionHostsFast)) {
            return BlockDecision(false)
        }
        findMatchingHostRule(reqHost, urlLower, pathAndQuery, pageHost, isThirdParty, requestType, current.exceptionByHost)?.let {
            return BlockDecision(false)
        }
        current.genericExceptionRules.firstOrNull { rule ->
            ruleMatches(rule, urlLower, pathAndQuery, pageHost, isThirdParty, requestType)
        }?.let { return BlockDecision(false) }

        // 2) Fast domain blocklist match (||adserver.com^)
        matchedDomainEntry(reqHost, current.blockedHostsFast)?.let { dom ->
            return BlockDecision(true, "||$dom^", "Filter List")
        }

        // 3) Host-anchored rules with path/options
        findMatchingHostRule(reqHost, urlLower, pathAndQuery, pageHost, isThirdParty, requestType, current.blockedByHost)?.let { rule ->
            return BlockDecision(true, rule.raw, rule.source)
        }

        // 4) Generic URL/pattern rules
        current.genericBlockedRules.firstOrNull { rule ->
            ruleMatches(rule, urlLower, pathAndQuery, pageHost, isThirdParty, requestType)
        }?.let { rule ->
            return BlockDecision(true, rule.raw, rule.source)
        }

        // 5) Strict / Medium Mode: block unknown 3rd-party scripts & iframes (stops sneaky pop/ad loaders)
        if (strictThirdPartyScriptsAndFrames &&
            isThirdParty &&
            (requestType == RequestType.SCRIPT || requestType == RequestType.SUBDOCUMENT || requestType == RequestType.POPUP) &&
            !isThirdPartyAllowedForSite(pageHost) &&
            !isAllowlistedVideoOrEssentialCdn(reqHost)
        ) {
            return BlockDecision(true, "strict-3p:${requestType.name.lowercase(Locale.US)}:$reqHost", "uBO Medium Mode")
        }

        return BlockDecision(false)
    }

    fun getCosmeticSelectorsForHost(rawHost: String): List<String> {
        val current = ruleset
        val host = normalizeHost(rawHost)
        if (host.isEmpty() || isSiteTrusted(host)) return emptyList()

        val exceptions = HashSet<String>()
        var candidate = host
        while (candidate.isNotEmpty()) {
            current.domainCosmeticExceptions[candidate]?.let { exceptions.addAll(it) }
            val dot = candidate.indexOf('.')
            if (dot == -1) break
            candidate = candidate.substring(dot + 1)
        }

        val combined = LinkedHashSet<String>()
        candidate = host
        while (candidate.isNotEmpty()) {
            current.domainCosmeticSelectors[candidate]?.let { sels ->
                sels.forEach { if (!exceptions.contains(it)) combined.add(it) }
            }
            val dot = candidate.indexOf('.')
            if (dot == -1) break
            candidate = candidate.substring(dot + 1)
        }

        for (sel in current.genericCosmeticSelectors) {
            if (!exceptions.contains(sel)) combined.add(sel)
        }
        return combined.toList()
    }

    internal fun parseNetworkRule(line: String, source: String): NetworkRule? {
        var ruleText = line
        var isException = false
        if (ruleText.startsWith("@@")) {
            isException = true
            ruleText = ruleText.substring(2)
        }

        // Split $options carefully (ignoring escaped or regex slashes)
        var patternPart = ruleText
        var optionsPart = ""
        val dollarIdx = ruleText.lastIndexOf('$')
        if (dollarIdx > 0 && !ruleText.endsWith("/")) {
            val candidateOpts = ruleText.substring(dollarIdx + 1)
            if (!candidateOpts.contains('/') && !candidateOpts.contains(' ')) {
                patternPart = ruleText.substring(0, dollarIdx)
                optionsPart = candidateOpts
            }
        }

        var thirdPartyOnly: Boolean? = null
        var allowedTypes: MutableSet<RequestType>? = null
        var excludedTypes: MutableSet<RequestType>? = null
        var includeDomains: MutableSet<String>? = null
        var excludeDomains: MutableSet<String>? = null
        var isImportant = false

        if (optionsPart.isNotEmpty()) {
            val rawOpts = optionsPart.split(',')
            for (rawOpt in rawOpts) {
                val opt = rawOpt.trim().lowercase(Locale.US)
                if (opt.isEmpty()) continue

                // Skip unsupported cosmetic/meta/modifier options so they NEVER turn into blanket
                // host-wide exceptions (e.g. `@@||youtube.com^$generichide`!) or blanket blocks!
                if (opt == "badfilter" ||
                    opt == "generichide" || opt == "ghide" ||
                    opt == "elemhide" || opt == "ehide" ||
                    opt == "specifichide" || opt == "shide" ||
                    opt == "inline-script" || opt == "inline-font" ||
                    opt == "empty" || opt == "mp4" ||
                    opt.startsWith("csp=") ||
                    opt.startsWith("removeparam=") ||
                    opt.startsWith("urlskip=") ||
                    opt.startsWith("header=") ||
                    opt.startsWith("permissions=") ||
                    opt.startsWith("redirect-rule=") ||
                    opt.startsWith("queryprune=") ||
                    opt.startsWith("replace=") ||
                    opt.startsWith("uritransform=")
                ) {
                    return null
                }

                when {
                    opt == "third-party" || opt == "3p" -> thirdPartyOnly = true
                    opt == "~third-party" || opt == "first-party" || opt == "1p" || opt == "~3p" -> thirdPartyOnly = false
                    opt == "important" -> isImportant = true
                    opt == "document" || opt == "doc" -> (allowedTypes ?: HashSet<RequestType>().also { allowedTypes = it }).add(RequestType.DOCUMENT)
                    opt == "script" -> (allowedTypes ?: HashSet<RequestType>().also { allowedTypes = it }).add(RequestType.SCRIPT)
                    opt == "image" -> (allowedTypes ?: HashSet<RequestType>().also { allowedTypes = it }).add(RequestType.IMAGE)
                    opt == "stylesheet" -> (allowedTypes ?: HashSet<RequestType>().also { allowedTypes = it }).add(RequestType.STYLESHEET)
                    opt == "xmlhttprequest" || opt == "xhr" -> (allowedTypes ?: HashSet<RequestType>().also { allowedTypes = it }).add(RequestType.XHR)
                    opt == "subdocument" || opt == "frame" -> (allowedTypes ?: HashSet<RequestType>().also { allowedTypes = it }).add(RequestType.SUBDOCUMENT)
                    opt == "media" -> (allowedTypes ?: HashSet<RequestType>().also { allowedTypes = it }).add(RequestType.MEDIA)
                    opt == "popup" || opt == "popunder" -> (allowedTypes ?: HashSet<RequestType>().also { allowedTypes = it }).add(RequestType.POPUP)
                    opt == "~document" || opt == "~doc" -> (excludedTypes ?: HashSet<RequestType>().also { excludedTypes = it }).add(RequestType.DOCUMENT)
                    opt == "~script" -> (excludedTypes ?: HashSet<RequestType>().also { excludedTypes = it }).add(RequestType.SCRIPT)
                    opt == "~image" -> (excludedTypes ?: HashSet<RequestType>().also { excludedTypes = it }).add(RequestType.IMAGE)
                    opt == "~stylesheet" -> (excludedTypes ?: HashSet<RequestType>().also { excludedTypes = it }).add(RequestType.STYLESHEET)
                    opt == "~xmlhttprequest" || opt == "~xhr" -> (excludedTypes ?: HashSet<RequestType>().also { excludedTypes = it }).add(RequestType.XHR)
                    opt == "~subdocument" || opt == "~frame" -> (excludedTypes ?: HashSet<RequestType>().also { excludedTypes = it }).add(RequestType.SUBDOCUMENT)
                    opt == "~media" -> (excludedTypes ?: HashSet<RequestType>().also { excludedTypes = it }).add(RequestType.MEDIA)
                    opt == "~popup" -> (excludedTypes ?: HashSet<RequestType>().also { excludedTypes = it }).add(RequestType.POPUP)
                    opt.startsWith("domain=") || opt.startsWith("from=") -> {
                        val prefix = if (opt.startsWith("domain=")) "domain=" else "from="
                        opt.removePrefix(prefix).split('|').forEach { d ->
                            val clean = d.trim()
                            if (clean.startsWith("~")) {
                                (excludeDomains ?: HashSet<String>().also { excludeDomains = it }).add(clean.substring(1))
                            } else if (clean.isNotEmpty()) {
                                (includeDomains ?: HashSet<String>().also { includeDomains = it }).add(clean)
                            }
                        }
                    }
                    opt.startsWith("redirect=") -> {
                        // Treat redirect=<noop> rules as standard blocking rules for the matched type
                    }
                }
            }
        }

        // Never allow bare host exception with no scope and no host to slip in as a broad whitelist
        if (patternPart.isEmpty()) return null

        // Regex rule /.../
        if (patternPart.length > 2 && patternPart.startsWith("/") && patternPart.endsWith("/")) {
            val body = patternPart.substring(1, patternPart.length - 1)
            val compiled = runCatching { Regex(body, RegexOption.IGNORE_CASE) }.getOrNull() ?: return null
            return NetworkRule(
                raw = line,
                source = source,
                isException = isException,
                anchoredHost = null,
                patternLower = "",
                isRegex = true,
                regex = compiled,
                thirdPartyOnly = thirdPartyOnly,
                allowedTypes = allowedTypes,
                excludedTypes = excludedTypes,
                includeDomains = includeDomains,
                excludeDomains = excludeDomains,
                isImportant = isImportant
            )
        }

        var anchoredHost: String? = null
        var pathPattern = patternPart.lowercase(Locale.US)
        if (pathPattern.startsWith("||")) {
            val rest = pathPattern.removePrefix("||")
            val sepIdx = rest.indexOfFirst { it == '^' || it == '/' || it == '*' || it == '$' || it == '?' }
            val hostCandidate = (if (sepIdx == -1) rest else rest.substring(0, sepIdx)).trimEnd('.')
            if (hostCandidate.isNotEmpty() && !hostCandidate.contains('*')) {
                anchoredHost = hostCandidate
                pathPattern = if (sepIdx == -1) {
                    ""
                } else {
                    val tail = rest.substring(sepIdx)
                    if (tail == "^" || tail == "^*") "" else tail.trimStart('^')
                }
            }
        }

        val cleanPattern = pathPattern.trim('*')
        val compiledWildcard = if (cleanPattern.contains('*') || cleanPattern.contains('^')) {
            val regexStr = buildWildcardRegex(cleanPattern)
            runCatching { Regex(regexStr, RegexOption.IGNORE_CASE) }.getOrNull()
        } else null

        if (anchoredHost == null && cleanPattern.length < 3 && compiledWildcard == null) {
            return null
        }

        return NetworkRule(
            raw = line,
            source = source,
            isException = isException,
            anchoredHost = anchoredHost,
            patternLower = cleanPattern,
            isRegex = compiledWildcard != null,
            regex = compiledWildcard,
            thirdPartyOnly = thirdPartyOnly,
            allowedTypes = allowedTypes,
            excludedTypes = excludedTypes,
            includeDomains = includeDomains,
            excludeDomains = excludeDomains,
            isImportant = isImportant
        )
    }

    private fun buildWildcardRegex(pattern: String): String {
        val sb = StringBuilder()
        for (ch in pattern) {
            when (ch) {
                '*' -> sb.append(".*")
                '^' -> sb.append("""(?:[^a-zA-Z0-9_.\-%]|$)""")
                '.', '+', '?', '(', ')', '[', ']', '{', '}', '|', '\\', '$' -> sb.append('\\').append(ch)
                else -> sb.append(ch)
            }
        }
        return sb.toString()
    }

    private fun findMatchingHostRule(
        reqHost: String,
        urlLower: String,
        pathAndQuery: String,
        pageHost: String,
        isThirdParty: Boolean,
        requestType: RequestType,
        map: Map<String, List<NetworkRule>>
    ): NetworkRule? {
        var candidate = reqHost
        while (candidate.isNotEmpty()) {
            map[candidate]?.forEach { rule ->
                if (ruleMatches(rule, urlLower, pathAndQuery, pageHost, isThirdParty, requestType)) {
                    return rule
                }
            }
            val dot = candidate.indexOf('.')
            if (dot == -1) break
            candidate = candidate.substring(dot + 1)
        }
        return null
    }

    private fun ruleMatches(
        rule: NetworkRule,
        urlLower: String,
        pathAndQuery: String,
        pageHost: String,
        isThirdParty: Boolean,
        requestType: RequestType
    ): Boolean {
        if (rule.thirdPartyOnly != null && rule.thirdPartyOnly != isThirdParty) return false
        if (rule.excludedTypes != null && requestType != RequestType.OTHER && rule.excludedTypes.contains(requestType)) {
            return false
        }
        if (rule.allowedTypes != null && requestType != RequestType.OTHER && !rule.allowedTypes.contains(requestType)) {
            if (!(rule.allowedTypes.contains(RequestType.SUBDOCUMENT) && requestType == RequestType.DOCUMENT)) {
                return false
            }
        } else if (rule.allowedTypes != null && requestType == RequestType.OTHER && rule.allowedTypes == setOf(RequestType.DOCUMENT)) {
            // Never let a DOCUMENT-only exception rule accidentally whitelist non-document subresources
            return false
        }
        if (rule.excludeDomains != null && pageHost.isNotEmpty() && matchesDomainSet(pageHost, rule.excludeDomains)) {
            return false
        }
        if (rule.includeDomains != null) {
            if (pageHost.isEmpty() || !matchesDomainSet(pageHost, rule.includeDomains)) return false
        }

        if (rule.regex != null) {
            val target = if (rule.anchoredHost != null) pathAndQuery else urlLower
            return rule.regex.containsMatchIn(target)
        }
        if (rule.patternLower.isNotEmpty()) {
            val target = if (rule.anchoredHost != null) pathAndQuery else urlLower
            return target.contains(rule.patternLower)
        }
        return true
    }

    companion object {
        private val unsupportedSelectorTokens = listOf(
            ":has-text",
            ":matches-",
            ":xpath",
            ":style(",
            ":upward",
            ":remove",
            ":watch-attr",
            ":nth-ancestor",
            ":others(",
            ":-abp-",
            ":min-text-length",
            "##+js",
            "\\#\\#"
        )

        private val essentialVideoCdns = setOf(
            "googlevideo.com",
            "youtube.com",
            "ytimg.com",
            "ggpht.com",
            "vimeo.com",
            "vimeocdn.com",
            "twitch.tv",
            "ttvnw.net",
            "jtvnw.net",
            "dailymotion.com",
            "dmcdn.net",
            "archive.org",
            "cloudflarestream.com",
            "mux.com",
            "jsdelivr.net",
            "cdnjs.cloudflare.com",
            "fonts.googleapis.com",
            "fonts.gstatic.com"
        )

        /**
         * Rejects ABP/uBO procedural pseudo-selectors that would cause standard CSS parsers
         * (especially Android 9 TV WebView) to drop the entire selector chunk.
         */
        fun isValidCssSelector(selector: String): Boolean {
            val s = selector.trim()
            if (s.isEmpty() || s.length > 220) return false
            if (s.contains('\n') || s.contains('\r') || s.contains('{') || s.contains('}')) return false
            val lower = s.lowercase(Locale.US)
            if (unsupportedSelectorTokens.any { lower.contains(it) }) return false
            // Balance check for brackets & parentheses
            var parens = 0
            var brackets = 0
            for (ch in s) {
                when (ch) {
                    '(' -> parens++
                    ')' -> if (--parens < 0) return false
                    '[' -> brackets++
                    ']' -> if (--brackets < 0) return false
                }
            }
            return parens == 0 && brackets == 0
        }

        fun isAllowlistedVideoOrEssentialCdn(host: String): Boolean {
            return matchesDomainSet(host, essentialVideoCdns)
        }

        fun normalizeHost(raw: String): String {
            return raw.trim().lowercase(Locale.US).trimEnd('.')
        }

        fun matchesDomainSet(host: String, set: Set<String>): Boolean {
            if (set.isEmpty() || host.isEmpty()) return false
            var candidate = host
            while (candidate.isNotEmpty()) {
                if (set.contains(candidate)) return true
                val dot = candidate.indexOf('.')
                if (dot == -1) break
                candidate = candidate.substring(dot + 1)
            }
            return false
        }

        private fun matchedDomainEntry(host: String, set: Set<String>): String? {
            var candidate = host
            while (candidate.isNotEmpty()) {
                if (set.contains(candidate)) return candidate
                val dot = candidate.indexOf('.')
                if (dot == -1) break
                candidate = candidate.substring(dot + 1)
            }
            return null
        }

        /**
         * Registrable eTLD+1 approximation sufficient for 1p/3p checks cleanly offline.
         */
        fun isSameSite(hostA: String, hostB: String): Boolean {
            if (hostA == hostB) return true
            val regA = baseDomain(hostA)
            val regB = baseDomain(hostB)
            return regA.isNotEmpty() && regA == regB
        }

        private fun baseDomain(host: String): String {
            val parts = host.split('.')
            if (parts.size <= 2) return host
            val last = parts.last()
            val secondLast = parts[parts.size - 2]
            val twoPartTld = last.length == 2 && (secondLast == "co" || secondLast == "com" || secondLast == "org" || secondLast == "net")
            return if (twoPartTld && parts.size >= 3) {
                parts.takeLast(3).joinToString(".")
            } else {
                parts.takeLast(2).joinToString(".")
            }
        }

        fun classifyRequest(
            rawUrl: String,
            isForMainFrame: Boolean,
            headers: Map<String, String>?
        ): RequestType {
            if (isForMainFrame) return RequestType.DOCUMENT
            val dest = headers?.entries?.firstOrNull { it.key.equals("Sec-Fetch-Dest", ignoreCase = true) }?.value?.lowercase(Locale.US)
            when (dest) {
                "script" -> return RequestType.SCRIPT
                "iframe", "frame", "object", "embed" -> return RequestType.SUBDOCUMENT
                "image" -> return RequestType.IMAGE
                "style" -> return RequestType.STYLESHEET
                "video", "audio" -> return RequestType.MEDIA
                "empty" -> return RequestType.XHR
            }
            val accept = headers?.entries?.firstOrNull { it.key.equals("Accept", ignoreCase = true) }?.value?.lowercase(Locale.US).orEmpty()
            val path = runCatching { URI(rawUrl).rawPath?.lowercase(Locale.US) }.getOrNull().orEmpty()
            return when {
                path.endsWith(".js") || path.contains(".js?") || path.endsWith(".mjs") || accept.contains("javascript") -> RequestType.SCRIPT
                path.endsWith(".css") || path.contains(".css?") || accept.contains("text/css") -> RequestType.STYLESHEET
                path.endsWith(".png") || path.endsWith(".jpg") || path.endsWith(".jpeg") || path.endsWith(".gif") || path.endsWith(".webp") || path.endsWith(".svg") || path.endsWith(".ico") || accept.startsWith("image/") -> RequestType.IMAGE
                path.endsWith(".mp4") || path.endsWith(".m3u8") || path.endsWith(".ts") || path.endsWith(".webm") || path.endsWith(".mpd") -> RequestType.MEDIA
                accept.contains("text/html") -> RequestType.SUBDOCUMENT
                accept.contains("application/json") -> RequestType.XHR
                else -> RequestType.OTHER
            }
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
    }
}
