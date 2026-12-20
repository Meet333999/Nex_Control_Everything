package com.nexusremote.tvapp.browser

/**
 * Generates early-injection JavaScript & CSS mimicking uBlock Origin's Scriptlets & Cosmetic Engine:
 * - Non-overwritable popup / pop-under prevention (locked window.open + synthetic anchor guard)
 * - Anti-adblock script neutralizers (fuckAdBlock, blockAdBlock, adsBlocked, canRunAds)
 * - Cosmetic stylesheet persistence (re-attaches if a site removes the style tag)
 * - YouTube in-stream ad neutralizer (strips adPlacements/playerAds/adSlots + auto-skips video ads)
 * - Transparent full-viewport video click-hijack overlay killer
 * - Interactive Element Zapper so the user can point & permanently hide any annoying element
 */
object UBlockScriptlets {

    fun buildBootstrapScript(
        cosmeticSelectors: List<String>,
        killOverlays: Boolean,
        youtubeAdSkip: Boolean = true
    ): String {
        val cssPayload = buildCssString(cosmeticSelectors)
        val escapedCss = cssPayload
            .replace("\\", "\\\\")
            .replace("'", "\\'")
            .replace("\r", "")
            .replace("\n", " ")

        return """
            (function() {
                try {
                    // 1. Lock down window.open so pop-under scripts cannot restore it
                    var blockedOpen = function() { return null; };
                    try {
                        Object.defineProperty(window, 'open', {
                            get: function() { return blockedOpen; },
                            set: function() {},
                            configurable: false
                        });
                    } catch (e) {
                        window.open = blockedOpen;
                    }

                    // Block synthetic programmatic target="_blank" pop-under anchor clicks
                    if (!window.__nexusAnchorGuardInstalled && window.HTMLAnchorElement) {
                        window.__nexusAnchorGuardInstalled = true;
                        var origAnchorClick = HTMLAnchorElement.prototype.click;
                        HTMLAnchorElement.prototype.click = function() {
                            try {
                                var tgt = (this.getAttribute('target') || '').toLowerCase();
                                var href = (this.getAttribute('href') || '').toLowerCase();
                                if (tgt === '_blank' && href && href.indexOf('http') === 0) {
                                    var sameHost = href.indexOf(location.hostname) >= 0;
                                    if (!sameHost) return;
                                }
                            } catch (e) {}
                            return origAnchorClick.apply(this, arguments);
                        };
                    }

                    // 2. Defuse common anti-adblock detectors & pop-under libraries
                    var noop = function() {};
                    var falseFn = function() { return false; };
                    var trueFn = function() { return true; };
                    try { Object.defineProperty(window, 'canRunAds', { get: trueFn, set: noop, configurable: false }); } catch(e) {}
                    try { Object.defineProperty(window, 'isAdBlockActive', { get: falseFn, set: noop, configurable: false }); } catch(e) {}
                    try { Object.defineProperty(window, 'adsBlocked', { get: falseFn, set: noop, configurable: false }); } catch(e) {}
                    window.fuckAdBlock = window.blockAdBlock = {
                        onDetected: function() { return this; },
                        onNotDetected: function(cb) { if (typeof cb === 'function') setTimeout(cb, 0); return this; },
                        on: function(detected, cb) { if (!detected && typeof cb === 'function') setTimeout(cb, 0); return this; },
                        check: noop,
                        setOption: function() { return this; }
                    };
                    window.BetterJsPop = { add: noop, config: function() { return this; }, cover: noop };
                    window.popns = '';

                    // 3. Inject & persist uBO cosmetic stylesheet
                    var cssText = '$escapedCss';
                    var ensureCosmeticCss = function() {
                        if (!cssText.length) return;
                        var styleId = '__nexus_ubo_cosmetic_css';
                        var existing = document.getElementById(styleId);
                        if (!existing) {
                            existing = document.createElement('style');
                            existing.id = styleId;
                            existing.type = 'text/css';
                            existing.textContent = cssText;
                            (document.head || document.documentElement).appendChild(existing);
                        } else if (existing.textContent !== cssText) {
                            existing.textContent = cssText;
                        }
                    };
                    ensureCosmeticCss();

                    // 4. YouTube ad payload stripping + instant video ad skipper
                    var isYoutube = /(^|\.)youtube\.com$/i.test(location.hostname || '');
                    if (${youtubeAdSkip} && isYoutube && !window.__nexusYtShieldInstalled) {
                        window.__nexusYtShieldInstalled = true;
                        var stripYtAds = function(obj) {
                            if (!obj || typeof obj !== 'object') return obj;
                            try {
                                if ('adPlacements' in obj) obj.adPlacements = [];
                                if ('playerAds' in obj) obj.playerAds = [];
                                if ('adSlots' in obj) obj.adSlots = [];
                                if (obj.playerResponse && typeof obj.playerResponse === 'object') {
                                    obj.playerResponse.adPlacements = [];
                                    obj.playerResponse.playerAds = [];
                                    obj.playerResponse.adSlots = [];
                                }
                            } catch (e) {}
                            return obj;
                        };
                        try { stripYtAds(window.ytInitialPlayerResponse); } catch (e) {}
                        try {
                            var origJsonParse = JSON.parse;
                            JSON.parse = function() {
                                var parsed = origJsonParse.apply(this, arguments);
                                return stripYtAds(parsed);
                            };
                        } catch (e) {}

                        var savedMuted = null;
                        setInterval(function() {
                            try {
                                // Click skip buttons immediately when present
                                var skipBtns = document.querySelectorAll(
                                    '.ytp-ad-skip-button, .ytp-ad-skip-button-modern, .ytp-skip-ad-button, .ytp-ad-skip-button-slot button'
                                );
                                for (var s = 0; s < skipBtns.length; s++) {
                                    skipBtns[s].click();
                                }
                                // Close banner/overlay close buttons
                                var closeBtns = document.querySelectorAll('.ytp-ad-overlay-close-button');
                                for (var c = 0; c < closeBtns.length; c++) {
                                    closeBtns[c].click();
                                }
                                // Remove in-feed promoted ad slots
                                var adCards = document.querySelectorAll(
                                    'ytd-ad-slot-renderer, ytd-in-feed-ad-layout-renderer, ytd-banner-promo-renderer, ytd-promoted-sparkles-web-renderer, ytd-display-ad-renderer, #player-ads, #masthead-ad'
                                );
                                for (var a = 0; a < adCards.length; a++) {
                                    adCards[a].style.setProperty('display', 'none', 'important');
                                }
                                // Fast-forward & mute unskippable video ads
                                var player = document.querySelector('.html5-video-player');
                                var video = document.querySelector('video.html5-main-video, video');
                                var isAd = player && (player.classList.contains('ad-showing') || player.classList.contains('ad-interrupting'));
                                if (video) {
                                    if (isAd) {
                                        if (savedMuted === null) savedMuted = video.muted;
                                        video.muted = true;
                                        video.playbackRate = 16;
                                        if (isFinite(video.duration) && video.duration > 0.2) {
                                            video.currentTime = video.duration;
                                        }
                                    } else if (savedMuted !== null) {
                                        video.muted = savedMuted;
                                        video.playbackRate = 1;
                                        savedMuted = null;
                                    }
                                }
                            } catch (e) {}
                        }, 350);
                    }

                    // 5. Transparent overlay / click-hijack shield (streaming sites place invisible fixed divs over videos)
                    var zapInvisibleOverlays = function() {
                        if (!${killOverlays} || !document.body) return;
                        var vw = window.innerWidth || 1280;
                        var vh = window.innerHeight || 720;
                        var nodes = document.querySelectorAll('div, a, section, aside');
                        for (var i = 0; i < nodes.length; i++) {
                            var el = nodes[i];
                            if (!el || el.__nexusSafe) continue;
                            var st = window.getComputedStyle(el);
                            if (!st) continue;
                            var pos = st.position;
                            if (pos !== 'fixed' && pos !== 'absolute') continue;
                            var zi = parseInt(st.zIndex, 10);
                            if (isNaN(zi) || zi < 30) continue;
                            var r = el.getBoundingClientRect();
                            if (r.width < vw * 0.45 || r.height < vh * 0.45) continue;
                            // Never touch real video containers or controls
                            if (el.querySelector('video, .html5-video-player, .vjs-tech, .jw-video, input, textarea')) {
                                el.__nexusSafe = true;
                                continue;
                            }
                            var bg = st.backgroundColor || '';
                            var op = parseFloat(st.opacity);
                            var isInvisible = op < 0.08 || bg === 'transparent' || bg === 'rgba(0, 0, 0, 0)';
                            var textLen = (el.innerText || '').trim().length;
                            if (isInvisible || (textLen === 0 && !el.querySelector('img, svg, button'))) {
                                el.style.setProperty('display', 'none', 'important');
                                el.style.setProperty('pointer-events', 'none', 'important');
                            }
                        }
                    };
                    zapInvisibleOverlays();

                    if (window.MutationObserver && !window.__nexusDomObserverInstalled) {
                        window.__nexusDomObserverInstalled = true;
                        var pending = false;
                        new MutationObserver(function() {
                            if (pending) return;
                            pending = true;
                            setTimeout(function() {
                                pending = false;
                                ensureCosmeticCss();
                                zapInvisibleOverlays();
                            }, 350);
                        }).observe(document.documentElement, { childList: true, subtree: true });
                    }
                } catch (err) {}
            })();
        """.trimIndent()
    }

    private fun buildCssString(selectors: List<String>): String {
        if (selectors.isEmpty()) return ""
        val sb = StringBuilder()
        // Keep chunks small (25 selectors) so older Android TV WebViews parse reliably
        selectors.chunked(25).forEach { chunk ->
            sb.append(chunk.joinToString(","))
            sb.append("{display:none !important;visibility:hidden !important;pointer-events:none !important;}\n")
        }
        return sb.toString()
    }

    /**
     * Enables/disables point-and-click Element Zapper in the WebView. When an element is tapped,
     * sends the generated CSS selector back via NexusZapperBridge.onElementZapped(selector).
     */
    fun buildZapperToggleScript(enable: Boolean): String {
        return if (enable) {
            """
            (function() {
                if (window.__nexusZapperActive) return;
                window.__nexusZapperActive = true;
                var computeSelector = function(el) {
                    if (!el || el === document.body || el === document.documentElement) return '';
                    if (el.id && /^[A-Za-z_-][A-Za-z0-9_:-]*$/.test(el.id)) return '#' + el.id;
                    var tag = el.tagName.toLowerCase();
                    if (el.classList && el.classList.length > 0) {
                        var cls = Array.prototype.slice.call(el.classList, 0, 2)
                            .filter(function(c) { return /^[A-Za-z_-][A-Za-z0-9_-]*$/.test(c); });
                        if (cls.length > 0) return tag + '.' + cls.join('.');
                    }
                    return tag;
                };
                window.__nexusZapperHandler = function(ev) {
                    if (!window.__nexusZapperActive) return;
                    ev.preventDefault();
                    ev.stopPropagation();
                    var sel = computeSelector(ev.target);
                    if (sel && ev.target) {
                        ev.target.style.setProperty('display', 'none', 'important');
                        if (window.NexusZapperBridge && window.NexusZapperBridge.onElementZapped) {
                            window.NexusZapperBridge.onElementZapped(sel);
                        }
                    }
                    return false;
                };
                document.addEventListener('click', window.__nexusZapperHandler, true);
            })();
            """.trimIndent()
        } else {
            """
            (function() {
                window.__nexusZapperActive = false;
                if (window.__nexusZapperHandler) {
                    document.removeEventListener('click', window.__nexusZapperHandler, true);
                }
            })();
            """.trimIndent()
        }
    }
}
