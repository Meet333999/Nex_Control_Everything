package com.nexusremote.tvapp.browser

/**
 * Generates early-injection JavaScript & CSS mimicking uBlock Origin's Scriptlets & Cosmetic Engine:
 * - Popup / pop-under prevention (no-window-open-if)
 * - Anti-adblock script neutralizers (fuckAdBlock, blockAdBlock, adsBlocked, canRunAds)
 * - Transparent full-viewport video click-hijack overlay killer
 * - Interactive Element Zapper so the user can point & permanently hide any annoying element
 */
object UBlockScriptlets {

    fun buildBootstrapScript(
        cosmeticSelectors: List<String>,
        killOverlays: Boolean
    ): String {
        val cssPayload = buildCssString(cosmeticSelectors)
        val escapedCss = cssPayload
            .replace("\\", "\\\\")
            .replace("'", "\\'")
            .replace("\n", " ")

        return """
            (function() {
                try {
                    // 1. Block window.open popups & pop-unders
                    window.open = function() { return null; };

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

                    // 3. Inject uBO cosmetic stylesheet
                    var cssText = '$escapedCss';
                    if (cssText.length > 0) {
                        var styleId = '__nexus_ubo_cosmetic_css';
                        var existing = document.getElementById(styleId);
                        if (!existing) {
                            existing = document.createElement('style');
                            existing.id = styleId;
                            existing.type = 'text/css';
                            (document.head || document.documentElement).appendChild(existing);
                        }
                        existing.textContent = cssText;
                    }

                    // 4. Transparent overlay / click-hijack shield (streaming sites place invisible fixed divs over videos)
                    if (${killOverlays} && !window.__nexusOverlayGuardInstalled) {
                        window.__nexusOverlayGuardInstalled = true;
                        var zapInvisibleOverlays = function() {
                            if (!document.body) return;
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
                                // Never touch real video containers or controls!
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
                        if (window.MutationObserver) {
                            var pending = false;
                            new MutationObserver(function() {
                                if (pending) return;
                                pending = true;
                                setTimeout(function() {
                                    pending = false;
                                    zapInvisibleOverlays();
                                }, 350);
                            }).observe(document.documentElement, { childList: true, subtree: true });
                        }
                    }
                } catch (err) {}
            })();
        """.trimIndent()
    }

    private fun buildCssString(selectors: List<String>): String {
        if (selectors.isEmpty()) return ""
        val sb = StringBuilder()
        // Chunk selectors in groups of 40 so one malformed selector never invalidates the rest
        selectors.chunked(40).forEach { chunk ->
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
