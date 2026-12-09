package com.nexusremote.tvapp.browser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AdBlockEngineTest {

    @Test
    fun blocksMajorAdAndTrackerDomainsAndSubdomains() {
        assertTrue(AdBlockEngine.isBlockedRequest("https://pagead2.googlesyndication.com/pagead/js/adsbygoogle.js"))
        assertTrue(AdBlockEngine.isBlockedRequest("https://pubads.g.doubleclick.net/gampad/ads?sz=640x480"))
        assertTrue(AdBlockEngine.isBlockedRequest("https://cdn.taboola.com/libtrc/impl.js"))
        assertTrue(AdBlockEngine.isBlockedRequest("https://adserver.example-network.com/vast.xml"))
        assertTrue(AdBlockEngine.isBlockedRequest("https://popads.net/pop.js"))
    }

    @Test
    fun blocksYoutubeAndStreamingAdEndpointsWhileAllowingVideoCdn() {
        assertTrue(AdBlockEngine.isBlockedRequest("https://www.youtube.com/pagead/interaction/?ai=123"))
        assertTrue(AdBlockEngine.isBlockedRequest("https://www.youtube.com/api/stats/ads?ns=yt"))
        assertTrue(AdBlockEngine.isBlockedRequest("https://www.youtube.com/get_midroll_info?v=abc"))

        assertFalse(AdBlockEngine.isBlockedRequest("https://www.youtube.com/watch?v=dQw4w9WgXcQ"))
        assertFalse(AdBlockEngine.isBlockedRequest("https://rr3---sn-ab5l6nzy.googlevideo.com/videoplayback?itag=22"))
        assertFalse(AdBlockEngine.isBlockedRequest("https://player.vimeo.com/video/123456"))
    }

    @Test
    fun blocksUnsafeNavigationSchemesAndNormalizesUserInput() {
        assertTrue(AdBlockEngine.isSafeNavigationScheme("https://example.com/watch"))
        assertTrue(AdBlockEngine.isSafeNavigationScheme("http://192.168.1.10:8080"))
        assertFalse(AdBlockEngine.isSafeNavigationScheme("intent://scan/#Intent;scheme=zxing;end"))
        assertFalse(AdBlockEngine.isSafeNavigationScheme("javascript:alert(1)"))
        assertFalse(AdBlockEngine.isSafeNavigationScheme("market://details?id=com.spam"))

        assertEquals("https://vimeo.com", AdBlockEngine.coerceNavigableUrl("vimeo.com"))
        assertEquals("https://duckduckgo.com/?q=nature+4k+video", AdBlockEngine.coerceNavigableUrl("nature 4k video"))
        assertEquals("https://example.org/video", AdBlockEngine.coerceNavigableUrl("https://example.org/video"))
    }
}
