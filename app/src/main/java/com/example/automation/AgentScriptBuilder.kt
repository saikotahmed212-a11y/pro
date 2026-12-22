package com.example.automation

import com.example.data.CtaBucketConfig
import com.example.data.normalizeKeywordDisplay
import org.json.JSONArray
import org.json.JSONObject

data class AgentScanResult(
    val challengeDetected: Boolean = false,
    val challengeType: String = "",
    val clicked: Boolean = false,
    val matchedBucket: String = "",
    val matchedKeyword: String = "",
    val elementText: String = "",
    val elementTag: String = "",
    val pageTitle: String = "",
    val url: String = "",
    val reason: String = "",
)

object AgentScriptBuilder {
    private val checkoutBlockWords = listOf(
        "confirm payment", "pay now", "place order", "complete purchase",
        "submit payment", "delete account", "delete", "logout", "log out",
        "sign out", "cancel account", "remove account", "transfer money",
    )

    fun buildHumanScrollScript(durationMs: Int = 4000): String {
        val safeMs = durationMs.coerceIn(1000, 60_000)
        return """
        (function(){
          try {
            const docEl = document.documentElement || document.body;
            const maxY = Math.max(0, (docEl ? docEl.scrollHeight : 0) - window.innerHeight);
            if (maxY <= 0) return JSON.stringify({ scrolled: false, reason: 'no_overflow' });
            const startY = window.scrollY || 0;
            const remaining = Math.max(0, maxY - startY);
            const delta = Math.max(Math.floor(window.innerHeight * 0.65), Math.floor(remaining * (0.45 + Math.random() * 0.35)));
            const targetY = Math.min(maxY, startY + delta);
            const start = performance.now();
            const dur = $safeMs;
            function easeInOut(t){ return t < 0.5 ? 2*t*t : -1+(4-2*t)*t; }
            function step(now){
              const t = Math.min(1, (now - start) / dur);
              window.scrollTo(0, startY + (targetY - startY) * easeInOut(t));
              if (t < 1) {
                requestAnimationFrame(step);
              } else if (Math.random() < 0.38) {
                setTimeout(function(){ window.scrollBy({ top: -Math.floor(40 + Math.random() * 90), behavior: 'smooth' }); }, 280);
              }
            }
            requestAnimationFrame(step);
            return JSON.stringify({ scrolled: true, from: startY, to: targetY, durationMs: dur });
          } catch (e) {
            return JSON.stringify({ scrolled: false, reason: String(e) });
          }
        })();
        """.trimIndent()
    }

    /**
     * Guaranteed CTA Bucket Auto-Click Scanner (EN + বাংলা):
     * - Unicode NFC normalization + zero-width char stripping on keywords and DOM texts.
     * - Specificity-first scoring: exact > word/phrase boundary > longest partial match.
     * - Traverses Light DOM, open Shadow DOM, and accessible iframes with per-frame try/catch.
     * - Resolves closest clickable ancestor, scrolls into view, dispatches pointer/mouse/click + anchor fallback.
     * - Uses WeakSet + 15s text cooldown so the same CTA isn't spam-clicked in loops.
     * - Calls window.AutoPilotBridge.onCtaClicked(...) immediately on click to lock Kotlin dwell timers.
     */
    fun buildGuaranteedCtaAutoClickScript(
        buckets: List<CtaBucketConfig>,
        extraKeywords: List<String>,
        checkoutSafetyGuard: Boolean,
        pauseOnCaptcha: Boolean,
    ): String {
        val bucketArray = JSONArray()
        for (bucket in buckets) {
            val kws = bucket.allActiveKeywords()
            if (kws.isNotEmpty()) {
                val obj = JSONObject()
                obj.put("name", bucket.type.title)
                obj.put("keywords", JSONArray(kws))
                bucketArray.put(obj)
            }
        }
        val cleanExtra = extraKeywords
            .map { normalizeKeywordDisplay(it) }
            .filter { it.isNotEmpty() }
            .distinctBy { it.lowercase() }
        if (cleanExtra.isNotEmpty()) {
            val customObj = JSONObject()
            customObj.put("name", "Custom Step")
            customObj.put("keywords", JSONArray(cleanExtra))
            bucketArray.put(customObj)
        }
        val blockedArray = JSONArray(checkoutBlockWords)

        return """
        (function(){
          try {
            const title = String(document.title || '').slice(0, 120);
            const hrefNow = String(location.href || '');
            const pauseOnCaptcha = $pauseOnCaptcha;
            const guardOn = $checkoutSafetyGuard;
            const buckets = ${bucketArray};
            const blockedWords = ${blockedArray};

            function normText(s) {
              var str = String(s || '');
              if (typeof str.normalize === 'function') {
                str = str.normalize('NFC');
              }
              return str
                .replace(/[\u200B\u200C\u200D\uFEFF]/g, '')
                .replace(/\s+/g, ' ')
                .trim()
                .toLowerCase();
            }

            // 1. Challenge / Captcha detection across Light DOM, Shadow DOM, and accessible iframes
            function detectChallenge(root, visited) {
              if (!root || visited.has(root)) return '';
              visited.add(root);
              try {
                if (root.querySelectorAll) {
                  var frames = root.querySelectorAll('iframe');
                  for (var i = 0; i < frames.length; i++) {
                    var src = normText(frames[i].getAttribute && frames[i].getAttribute('src'));
                    if (src.includes('challenges.cloudflare.com') || src.includes('turnstile')) return 'Cloudflare Turnstile';
                    if (src.includes('google.com/recaptcha') || src.includes('recaptcha.net')) return 'reCAPTCHA';
                    if (src.includes('hcaptcha.com')) return 'hCaptcha';
                    try {
                      var subDoc = frames[i].contentDocument || (frames[i].contentWindow && frames[i].contentWindow.document);
                      if (subDoc) {
                        var subRes = detectChallenge(subDoc, visited);
                        if (subRes) return subRes;
                      }
                    } catch (secErr) {}
                  }
                  var all = root.querySelectorAll('*');
                  for (var j = 0; j < all.length; j++) {
                    try {
                      if (all[j].shadowRoot) {
                        var sRes = detectChallenge(all[j].shadowRoot, visited);
                        if (sRes) return sRes;
                      }
                    } catch (shErr) {}
                  }
                }
                var bodyTxt = normText(root.body ? root.body.innerText : '');
                if (bodyTxt.includes('verify you are human') && bodyTxt.includes('cloudflare')) return 'Cloudflare Challenge';
              } catch (e) {}
              return '';
            }

            if (pauseOnCaptcha) {
              var ch = detectChallenge(document, new Set());
              if (ch) {
                return JSON.stringify({
                  challengeDetected: true,
                  challengeType: ch,
                  clicked: false,
                  pageTitle: title,
                  url: hrefNow,
                  reason: 'Paused for manual solve'
                });
              }
            }

            // 2. Recursive collector traversing Light DOM, open Shadow DOM, and accessible iframes
            var INTERACTIVE_SEL = 'a, button, [role="button"], [role="link"], input[type="button"], input[type="submit"], [data-cta], [data-action], [onclick], summary, .btn, .cta, [class*="btn"], [class*="button"], img[alt]';
            function collectElements(root, selector, visited, outList) {
              if (!root || visited.has(root)) return;
              visited.add(root);
              try {
                if (root.querySelectorAll) {
                  var nodes = root.querySelectorAll(selector);
                  for (var i = 0; i < nodes.length; i++) outList.push(nodes[i]);
                  var all = root.querySelectorAll('*');
                  for (var j = 0; j < all.length; j++) {
                    var el = all[j];
                    try {
                      if (el.shadowRoot) {
                        collectElements(el.shadowRoot, selector, visited, outList);
                      }
                    } catch (shadowErr) {}
                    if (el.tagName === 'IFRAME') {
                      try {
                        var doc = el.contentDocument || (el.contentWindow && el.contentWindow.document);
                        if (doc) {
                          collectElements(doc, selector, visited, outList);
                        }
                      } catch (crossOriginErr) {}
                    }
                  }
                }
              } catch (e) {}
            }

            function isVisible(el) {
              try {
                if (!el || !el.getBoundingClientRect) return false;
                if (el.disabled || (el.getAttribute && el.getAttribute('aria-disabled') === 'true') || el.hasAttribute && el.hasAttribute('hidden')) return false;
                var ownerWin = (el.ownerDocument && el.ownerDocument.defaultView) || window;
                var style = ownerWin.getComputedStyle ? ownerWin.getComputedStyle(el) : null;
                if (style) {
                  if (style.display === 'none' || style.visibility === 'hidden' || style.pointerEvents === 'none') return false;
                  var op = parseFloat(style.opacity || '1');
                  if (!isNaN(op) && op <= 0.05) return false;
                }
                var rect = el.getBoundingClientRect();
                return rect.width >= 6 && rect.height >= 6;
              } catch (e) {
                return false;
              }
            }

            function resolveClickable(el) {
              if (!el) return null;
              try {
                var closest = el.closest && el.closest('button, a[href], [role="button"], [role="link"], [onclick], input[type="button"], input[type="submit"], summary');
                if (closest && isVisible(closest)) return closest;
              } catch (e) {}
              return el;
            }

            function extractCandidateLabels(el) {
              var out = [];
              var seen = new Set();
              function pushRaw(raw) {
                var n = normText(raw);
                if (n && n.length <= 160 && !seen.has(n)) {
                  seen.add(n);
                  out.push(n);
                }
              }
              try {
                pushRaw(el.innerText);
                pushRaw(el.textContent);
                pushRaw(el.value);
                if (el.getAttribute) {
                  pushRaw(el.getAttribute('aria-label'));
                  pushRaw(el.getAttribute('title'));
                  pushRaw(el.getAttribute('data-label'));
                  pushRaw(el.getAttribute('alt'));
                }
                if (el.querySelectorAll) {
                  var imgs = el.querySelectorAll('img[alt], input[alt], svg[aria-label]');
                  for (var i = 0; i < imgs.length; i++) {
                    pushRaw(imgs[i].getAttribute('alt') || imgs[i].getAttribute('aria-label'));
                  }
                }
              } catch (e) {}
              return out;
            }

            function isDangerous(el, labels) {
              if (!guardOn) return false;
              try {
                var href = normText(el.getAttribute && el.getAttribute('href'));
                if (href.startsWith('mailto:') || href.startsWith('tel:') || href.startsWith('sms:') || href.startsWith('javascript:') || href.startsWith('intent:') || href.startsWith('market:')) {
                  return true;
                }
                for (var l = 0; l < labels.length; l++) {
                  for (var i = 0; i < blockedWords.length; i++) {
                    if (labels[l].includes(blockedWords[i])) return true;
                  }
                }
              } catch (e) {}
              return false;
            }

            function isBoundaryChar(ch) {
              return !ch || /[\s\u00A0.,!?;:'"()\[\]{}\/|<>।—–\-]/.test(ch);
            }

            function scoreMatch(label, kw) {
              if (!label || !kw) return 0;
              if (label === kw) return 10000 + kw.length * 25;
              var idx = label.indexOf(kw);
              if (idx === -1) return 0;
              var before = idx === 0 ? '' : label.charAt(idx - 1);
              var afterIdx = idx + kw.length;
              var after = afterIdx >= label.length ? '' : label.charAt(afterIdx);
              var boundary = isBoundaryChar(before) && isBoundaryChar(after);
              var base = boundary ? 5000 : 1000;
              return base + kw.length * 25 - Math.min(label.length, 140);
            }

            function executeSafeClick(target, payloadJson) {
              try {
                target.scrollIntoView({ behavior: 'smooth', block: 'center', inline: 'nearest' });
              } catch (e) {
                try { target.scrollIntoView(true); } catch (e2) {}
              }
              try {
                if (window.AutoPilotBridge && typeof window.AutoPilotBridge.onCtaClicked === 'function') {
                  window.AutoPilotBridge.onCtaClicked(payloadJson);
                }
              } catch (bridgeErr) {}

              var startHref = String(location.href || '');
              var anchorHref = '';
              try {
                if (target.tagName === 'A' && target.getAttribute) {
                  var rawHref = String(target.getAttribute('href') || '').trim();
                  if (rawHref && /^https?:\/\//i.test(rawHref)) anchorHref = target.href;
                }
              } catch (e) {}

              setTimeout(function() {
                try {
                  var rect = target.getBoundingClientRect();
                  var cx = rect.left + rect.width / 2;
                  var cy = rect.top + rect.height / 2;
                  var ownerWin = (target.ownerDocument && target.ownerDocument.defaultView) || window;
                  var opts = { bubbles: true, cancelable: true, view: ownerWin, clientX: cx, clientY: cy };
                  ['pointerdown', 'mousedown', 'pointerup', 'mouseup'].forEach(function(evtName) {
                    try { target.dispatchEvent(new MouseEvent(evtName, opts)); } catch (evErr) {}
                  });
                  try {
                    target.click();
                  } catch (clickErr) {
                    try { target.dispatchEvent(new MouseEvent('click', opts)); } catch (evErr2) {}
                  }
                  if (anchorHref) {
                    setTimeout(function() {
                      try {
                        if (String(location.href || '') === startHref) {
                          window.location.href = anchorHref;
                        }
                      } catch (navErr) {}
                    }, 450);
                  }
                } catch (dispatchErr) {}
              }, 160);
            }

            var rawCandidates = [];
            collectElements(document, INTERACTIVE_SEL, new Set(), rawCandidates);

            var clickedWeakSet = window.__AP_CLICKED_ELS || (window.__AP_CLICKED_ELS = new WeakSet());
            var cooldownMap = window.__AP_CTA_COOLDOWN || (window.__AP_CTA_COOLDOWN = {});
            var nowMs = Date.now();

            var seenTargets = new Set();
            var bestMatch = null;

            for (var i = 0; i < rawCandidates.length; i++) {
              var rawEl = rawCandidates[i];
              if (!isVisible(rawEl)) continue;
              var target = resolveClickable(rawEl);
              if (!target || seenTargets.has(target) || !isVisible(target)) continue;
              seenTargets.add(target);
              if (clickedWeakSet.has(target)) continue;

              var labels = extractCandidateLabels(target);
              if (labels.length === 0) continue;
              if (isDangerous(target, labels)) continue;

              var tag = String(target.tagName || '').toLowerCase();
              var role = normText(target.getAttribute && target.getAttribute('role'));
              var tagBonus = (tag === 'button' || tag === 'a' || role === 'button') ? 150 : 0;

              for (var b = 0; b < buckets.length; b++) {
                var bucket = buckets[b];
                for (var k = 0; k < bucket.keywords.length; k++) {
                  var rawKw = bucket.keywords[k];
                  var kw = normText(rawKw);
                  if (!kw) continue;
                  for (var l = 0; l < labels.length; l++) {
                    var label = labels[l];
                    var sc = scoreMatch(label, kw);
                    if (sc > 0) {
                      var totalScore = sc + tagBonus;
                      var cdKey = bucket.name + '|' + kw + '|' + label.slice(0, 64);
                      var lastAt = cooldownMap[cdKey] || 0;
                      if (nowMs - lastAt < 15000) continue;
                      if (!bestMatch || totalScore > bestMatch.score) {
                        bestMatch = {
                          score: totalScore,
                          target: target,
                          bucketName: bucket.name,
                          rawKeyword: rawKw,
                          label: label,
                          tag: tag,
                          cdKey: cdKey
                        };
                      }
                    }
                  }
                }
              }
            }

            if (bestMatch) {
              clickedWeakSet.add(bestMatch.target);
              cooldownMap[bestMatch.cdKey] = nowMs;
              var payload = JSON.stringify({
                challengeDetected: false,
                challengeType: '',
                clicked: true,
                matchedBucket: bestMatch.bucketName,
                matchedKeyword: bestMatch.rawKeyword,
                elementText: bestMatch.label.slice(0, 90),
                elementTag: bestMatch.tag,
                pageTitle: title,
                url: hrefNow,
                reason: 'Matched and clicked safely (score=' + bestMatch.score + ')'
              });
              executeSafeClick(bestMatch.target, payload);
              return payload;
            }

            // Debounced MutationObserver for SPA dynamic updates
            if (!window.__AP_CTA_OBSERVER && document.body && window.MutationObserver) {
              window.__AP_SPA_READY_COUNT = 0;
              var debounceTimer = null;
              window.__AP_CTA_OBSERVER = new MutationObserver(function() {
                if (debounceTimer) return;
                debounceTimer = setTimeout(function() {
                  debounceTimer = null;
                  window.__AP_SPA_READY_COUNT = (window.__AP_SPA_READY_COUNT || 0) + 1;
                }, 250);
              });
              window.__AP_CTA_OBSERVER.observe(document.body, { childList: true, subtree: true });
            }

            return JSON.stringify({
              challengeDetected: false,
              challengeType: '',
              clicked: false,
              pageTitle: title,
              url: hrefNow,
              reason: 'Scanned ' + seenTargets.size + ' elements (spa=' + (window.__AP_SPA_READY_COUNT || 0) + ') — no new CTA match yet'
            });
          } catch (err) {
            return JSON.stringify({ challengeDetected: false, clicked: false, reason: 'JS err: ' + String(err) });
          }
        })();
        """.trimIndent()
    }

    fun buildCustomJsScript(rawJs: String): String {
        val encoded = JSONObject.quote(rawJs)
        return """
        (function(){
          try {
            const src = $encoded;
            if (!src || !src.trim()) return JSON.stringify({ executed: false, reason: 'Empty Custom JS' });
            const fn = new Function(src);
            const result = fn();
            return JSON.stringify({ executed: true, title: String(document.title || '').slice(0, 80), result: String(result === undefined ? 'ok' : result).slice(0, 120) });
          } catch (err) {
            return JSON.stringify({ executed: false, reason: String(err) });
          }
        })();
        """.trimIndent()
    }

    fun buildExtractSummaryScript(): String {
        return """
        (function(){
          try {
            const links = document.querySelectorAll('a, button').length;
            return JSON.stringify({
              title: String(document.title || '').slice(0, 100),
              url: String(location.href || '').slice(0, 160),
              interactiveCount: links
            });
          } catch (e) {
            return JSON.stringify({ error: String(e) });
          }
        })();
        """.trimIndent()
    }

    /**
     * Parses evaluateJavascript outputs strictly via org.json.JSONTokener
     * so Bengali Unicode, escaped quotes, and nested JSON never corrupt.
     */
    fun parseEvaluateJsonResult(rawJsOutput: String?): AgentScanResult {
        if (rawJsOutput.isNullOrBlank() || rawJsOutput == "null") {
            return AgentScanResult(reason = "Empty JS response")
        }
        return runCatching {
            val outer = org.json.JSONTokener(rawJsOutput).nextValue()
            val jsonObj = when (outer) {
                is JSONObject -> outer
                is String -> JSONObject(outer)
                else -> return@runCatching AgentScanResult(reason = "Unexpected JS type")
            }
            AgentScanResult(
                challengeDetected = jsonObj.optBoolean("challengeDetected", false),
                challengeType = jsonObj.optString("challengeType"),
                clicked = jsonObj.optBoolean("clicked", false),
                matchedBucket = jsonObj.optString("matchedBucket"),
                matchedKeyword = jsonObj.optString("matchedKeyword"),
                elementText = jsonObj.optString("elementText"),
                elementTag = jsonObj.optString("elementTag"),
                pageTitle = jsonObj.optString("pageTitle"),
                url = jsonObj.optString("url"),
                reason = jsonObj.optString("reason"),
            )
        }.getOrElse { err ->
            AgentScanResult(reason = "Parse error: ${err.message}")
        }
    }
}
