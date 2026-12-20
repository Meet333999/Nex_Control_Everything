package com.nexusremote.tvapp.browser

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UBlockFilterEngineTest {

    @Test
    fun parsesAbpDomainOptionsAndExceptionsCorrectly() {
        val engine = UBlockFilterEngine()
        engine.compileLists(
            listOf(
                "TestList" to """
                    ! Comment line
                    ||doubleclick.net^
                    ||popads.net^${'$'}third-party
                    ||cdn.example.com/ads/*${'$'}script,domain=streaming.test|~safe.test
                    @@||cdn.example.com/ads/safe-init.js^
                    @@||good-video.example.org^
                    streaming.test##.banner-overlay
                    safe.test#@#.banner-overlay
                    ##.adsbygoogle
                """.trimIndent().lineSequence()
            )
        )

        // Blocked subdomain of anchored host
        assertTrue(engine.evaluateRequest("https://pubads.g.doubleclick.net/gampad/ads", "https://streaming.test", RequestType.XHR).blocked)

        // $third-party enforcement
        assertTrue(engine.evaluateRequest("https://popads.net/pop.js", "https://streaming.test/watch", RequestType.SCRIPT).blocked)
        assertFalse(engine.evaluateRequest("https://popads.net/dashboard", "https://popads.net/home", RequestType.DOCUMENT).blocked)

        // $script + domain= scoping + @@ exception override
        assertTrue(engine.evaluateRequest("https://cdn.example.com/ads/banner.js", "https://streaming.test/v/1", RequestType.SCRIPT).blocked)
        assertFalse(engine.evaluateRequest("https://cdn.example.com/ads/banner.js", "https://safe.test/v/1", RequestType.SCRIPT).blocked)
        assertFalse(engine.evaluateRequest("https://cdn.example.com/ads/safe-init.js", "https://streaming.test/v/1", RequestType.SCRIPT).blocked)

        // Cosmetic selectors and exception (#@#)
        val streamingSelectors = engine.getCosmeticSelectorsForHost("www.streaming.test")
        assertTrue(streamingSelectors.contains(".banner-overlay"))
        assertTrue(streamingSelectors.contains(".adsbygoogle"))

        val safeSelectors = engine.getCosmeticSelectorsForHost("safe.test")
        assertFalse(safeSelectors.contains(".banner-overlay"))
        assertTrue(safeSelectors.contains(".adsbygoogle"))
    }

    @Test
    fun strictThirdPartyModeBlocksUnknownScriptsWhilePreservingVideoCdns() {
        val engine = UBlockFilterEngine().apply {
            strictThirdPartyScriptsAndFrames = true
        }
        engine.compileLists(emptyList())

        // Unknown 3rd-party popup/ad script blocked in Medium Mode
        assertTrue(engine.evaluateRequest("https://shady-pop-network.xyz/loader.js", "https://movies.example.org/play", RequestType.SCRIPT).blocked)
        assertTrue(engine.evaluateRequest("https://unknown-tracker.top/frame.html", "https://movies.example.org/play", RequestType.SUBDOCUMENT).blocked)

        // First-party script allowed
        assertFalse(engine.evaluateRequest("https://cdn.movies.example.org/player.js", "https://movies.example.org/play", RequestType.SCRIPT).blocked)

        // Essential video CDNs allowed
        assertFalse(engine.evaluateRequest("https://rr2---sn.googlevideo.com/videoplayback?id=1", "https://www.youtube.com/watch?v=1", RequestType.MEDIA).blocked)
        assertFalse(engine.evaluateRequest("https://player.vimeo.com/api/player.js", "https://blog.example.org", RequestType.SCRIPT).blocked)

        // Trusted site bypasses all rules cleanly
        engine.updateSiteTrustSettings(trusted = setOf("movies.example.org"), thirdPartyAllowed = emptySet())
        assertFalse(engine.evaluateRequest("https://shady-pop-network.xyz/loader.js", "https://movies.example.org/play", RequestType.SCRIPT).blocked)
    }

    @Test
    fun generichideDocumentExceptionsAndImportantRulesWorkCorrectly() {
        val engine = UBlockFilterEngine()
        engine.compileLists(
            listOf(
                "EasyListSim" to """
                    @@||youtube.com^${'$'}generichide
                    @@||news.example.com^${'$'}elemhide
                    @@||video.example.org^${'$'}document
                    ||video.example.org/ads/
                    @@||doubleclick.net^
                    ||doubleclick.net^${'$'}important
                    ||youtube.com/pagead/${'$'}important
                    ||cdn.example.net/banner/*${'$'}~image
                    ||badsite.test^${'$'}badfilter
                    ##.valid-ad
                    ##div:has-text(Sponsored)
                    ##.broken[attr=1
                """.trimIndent().lineSequence()
            )
        )

        // $generichide / $elemhide must NOT whitelist network ad blocking!
        assertTrue(engine.evaluateRequest("https://www.youtube.com/pagead/viewthroughconversion/", "https://www.youtube.com/watch?v=1", RequestType.XHR).blocked)
        // $important must override @@ exception
        assertTrue(engine.evaluateRequest("https://pubads.g.doubleclick.net/gampad/ads", "https://news.example.com", RequestType.XHR).blocked)
        // $document exception only applies to DOCUMENT navigation, not subresources
        assertFalse(engine.evaluateRequest("https://video.example.org/watch", "https://video.example.org", RequestType.DOCUMENT).blocked)
        assertTrue(engine.evaluateRequest("https://video.example.org/ads/banner.js", "https://video.example.org/watch", RequestType.SCRIPT).blocked)
        // $badfilter must NOT turn into a domain block rule
        assertFalse(engine.evaluateRequest("https://badsite.test/page", "https://other.test", RequestType.DOCUMENT).blocked)
        // $~image negation skips IMAGE requests while blocking SCRIPT
        assertTrue(engine.evaluateRequest("https://cdn.example.net/banner/ad.js", "https://news.example.com", RequestType.SCRIPT).blocked)
        assertFalse(engine.evaluateRequest("https://cdn.example.net/banner/logo.png", "https://news.example.com", RequestType.IMAGE).blocked)
        // Cosmetic selector sanitizer drops invalid/procedural rules so CSS stays valid
        val sels = engine.getCosmeticSelectorsForHost("news.example.com")
        assertTrue(sels.contains(".valid-ad"))
        assertFalse(sels.any { it.contains("has-text") })
        assertFalse(sels.any { it.contains(".broken") })
    }
}
