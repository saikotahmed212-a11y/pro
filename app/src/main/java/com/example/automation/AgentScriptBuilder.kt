package com.example.automation

import com.example.data.CtaBucketConfig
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
        val safeMs = durationMs.coerceIn(1000, 15000)
        return """
        (function(){
          try {
            const maxY = Math.max(0, (document.documentElement.scrollHeight || 0) - window.innerHeight);
            if (maxY <= 0) return JSON.stringify({ scrolled: false, reason: 'no_overflow' });
            const startY = window.scrollY || 0;
            const targetY = Math.min(maxY, startY + Math.floor(window.innerHeight * (0.65 + Math.random() * 0.6)));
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
            return JSON.stringify({ scrolled: true, from: startY, to: targetY });
          } catch (e) {
            return JSON.stringify({ scrolled: false, reason: String(e) });
          }
        })();
        """.trimIndent()
    }

    /**
     * Guaranteed CTA Bucket Auto-Click Scanner:
     * - Recursively traverses light DOM, open Shadow DOM (el.shadowRoot), and same-origin iframes.
     * - Checks ALL active bucket keywords (EN + বাংলা) + user custom keywords.
     * - Detects Cloudflare Turnstile / reCAPTCHA / hCaptcha iframes cleanly (returns challengeDetected=true).
     * - Enforces Checkout Safety Guard (blocks payment/delete/logout/mailto/tel/javascript).
     * - Scrolls matching element into view and dispatches real pointerdown/mousedown/pointerup/mouseup/click!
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
        val cleanExtra = extraKeywords.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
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
            const title = (document.title || '').slice(0, 120);
            const hrefNow = String(location.href || '');
            const pauseOnCaptcha = $pauseOnCaptcha;
            const guardOn = $checkoutSafetyGuard;
            const buckets = ${bucketArray};
            const blockedWords = ${blockedArray};

            // 1. Challenge / Captcha detection (do not auto-bypass!)
            function detectChallenge(root) {
              if (!root || !root.querySelectorAll) return '';
              const frames = root.querySelectorAll('iframe');
              for (let i = 0; i < frames.length; i++) {
                const src = String(frames[i].getAttribute('src') || '').toLowerCase();
                if (src.includes('challenges.cloudflare.com') || src.includes('turnstile')) return 'Cloudflare Turnstile';
                if (src.includes('google.com/recaptcha') || src.includes('recaptcha.net')) return 'reCAPTCHA';
                if (src.includes('hcaptcha.com')) return 'hCaptcha';
              }
              const bodyTxt = (root.body ? root.body.innerText : '').toLowerCase();
              if (bodyTxt.includes('verify you are human') && bodyTxt.includes('cloudflare')) return 'Cloudflare Challenge';
              return '';
            }

            if (pauseOnCaptcha) {
              const ch = detectChallenge(document);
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

            // 2. Recursive collector traversing open Shadow DOM & same-origin iframes
            const INTERACTIVE_SEL = 'a, button, [role="button"], [role="link"], input[type="button"], input[type="submit"], [data-cta], [data-action], summary, .btn, .cta';
            function collectElements(root, selector, visited) {
              const found = [];
              if (!root || !root.querySelectorAll || visited.has(root)) return found;
              visited.add(root);
              const nodes = root.querySelectorAll(selector);
              for (let i = 0; i < nodes.length; i++) found.push(nodes[i]);
              const all = root.querySelectorAll('*');
              for (let i = 0; i < all.length; i++) {
                const el = all[i];
                if (el.shadowRoot) {
                  const sub = collectElements(el.shadowRoot, selector, visited);
                  for (let j = 0; j < sub.length; j++) found.push(sub[j]);
                }
                if (el.tagName === 'IFRAME') {
                  try {
                    const doc = el.contentDocument;
                    if (doc) {
                      const sub = collectElements(doc, selector, visited);
                      for (let j = 0; j < sub.length; j++) found.push(sub[j]);
                    }
                  } catch (crossOriginErr) {}
                }
              }
              return found;
            }

            function normText(s) {
              return String(s || '').replace(/\s+/g, ' ').trim().toLowerCase();
            }

            function extractLabel(el) {
              const parts = [
                el.innerText,
                el.textContent,
                el.value,
                el.getAttribute && el.getAttribute('aria-label'),
                el.getAttribute && el.getAttribute('title'),
                el.getAttribute && el.getAttribute('data-label')
              ];
              for (let i = 0; i < parts.length; i++) {
                const t = normText(parts[i]);
                if (t && t.length <= 160) return t;
              }
              return '';
            }

            function isVisible(el) {
              if (!el || !el.getBoundingClientRect) return false;
              const style = window.getComputedStyle(el);
              if (style && (style.display === 'none' || style.visibility === 'hidden' || parseFloat(style.opacity || '1') === 0)) return false;
              const rect = el.getBoundingClientRect();
              return rect.width >= 8 && rect.height >= 8;
            }

            function isDangerous(el, label) {
              if (!guardOn) return false;
              const href = String((el.getAttribute && el.getAttribute('href')) || '').trim().toLowerCase();
              if (href.startsWith('mailto:') || href.startsWith('tel:') || href.startsWith('sms:') || href.startsWith('javascript:') || href.startsWith('intent:') || href.startsWith('market:')) {
                return true;
              }
              for (let i = 0; i < blockedWords.length; i++) {
                if (label.includes(blockedWords[i])) return true;
              }
              return false;
            }

            function executeSafeClick(el) {
              try {
                el.scrollIntoView({ behavior: 'smooth', block: 'center', inline: 'nearest' });
              } catch (e) {
                try { el.scrollIntoView(true); } catch (e2) {}
              }
              const rect = el.getBoundingClientRect();
              const cx = rect.left + rect.width / 2;
              const cy = rect.top + rect.height / 2;
              const opts = { bubbles: true, cancelable: true, view: window, clientX: cx, clientY: cy };
              ['pointerdown', 'mousedown', 'pointerup', 'mouseup'].forEach(function(evtName) {
                try { el.dispatchEvent(new MouseEvent(evtName, opts)); } catch (e) {}
              });
              try { el.click(); } catch (e) {
                try { el.dispatchEvent(new MouseEvent('click', opts)); } catch (e2) {}
              }
            }

            const candidates = collectElements(document, INTERACTIVE_SEL, new Set());
            const clickedKeys = window.__AP_CLICKED_CTA_SET || (window.__AP_CLICKED_CTA_SET = new Set());

            for (let b = 0; b < buckets.length; b++) {
              const bucket = buckets[b];
              for (let k = 0; k < bucket.keywords.length; k++) {
                const kw = normText(bucket.keywords[k]);
                if (!kw) continue;
                for (let i = 0; i < candidates.length; i++) {
                  const el = candidates[i];
                  if (!isVisible(el)) continue;
                  const label = extractLabel(el);
                  if (!label) continue;
                  if (label.includes(kw)) {
                    if (isDangerous(el, label)) continue;
                    const dedupeKey = bucket.name + '|' + kw + '|' + label.slice(0, 64);
                    if (clickedKeys.has(dedupeKey)) continue;
                    clickedKeys.add(dedupeKey);
                    executeSafeClick(el);
                    return JSON.stringify({
                      challengeDetected: false,
                      challengeType: '',
                      clicked: true,
                      matchedBucket: bucket.name,
                      matchedKeyword: bucket.keywords[k],
                      elementText: label.slice(0, 90),
                      elementTag: String(el.tagName || '').toLowerCase(),
                      pageTitle: title,
                      url: hrefNow,
                      reason: 'Matched and clicked safely'
                    });
                  }
                }
              }
            }

            // Install MutationObserver for SPA dynamic buttons if not already attached
            if (!window.__AP_CTA_OBSERVER && document.body && window.MutationObserver) {
              window.__AP_SPA_READY_COUNT = 0;
              window.__AP_CTA_OBSERVER = new MutationObserver(function() {
                window.__AP_SPA_READY_COUNT = (window.__AP_SPA_READY_COUNT || 0) + 1;
              });
              window.__AP_CTA_OBSERVER.observe(document.body, { childList: true, subtree: true });
            }

            return JSON.stringify({
              challengeDetected: false,
              challengeType: '',
              clicked: false,
              pageTitle: title,
              url: hrefNow,
              reason: 'Scanned ' + candidates.length + ' elements — no new CTA match yet'
            });
          } catch (err) {
            return JSON.stringify({ challengeDetected: false, clicked: false, reason: 'JS err: ' + String(err) });
          }
        })();
        """.trimIndent()
    }

    /**
     * Parses evaluateJavascript outputs strictly via org.json.JSONTokener (Bug Fix #5)
     * so Bengali Unicode, escaped quotes, and nested JSON never corrupt!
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
