package com.example.stealth

import org.json.JSONObject
import kotlin.math.abs

data class StealthConfig(
    val profile: DeviceProfile,
    val timezoneId: String = "America/New_York",
    val locale: String = "en-US",
    val languages: List<String> = listOf("en-US", "en"),
    val canvasAudioNoiseEnabled: Boolean = true,
    val blockWidevineDrm: Boolean = true,
    val keepPageVisible: Boolean = true,
    val proxyTypeIsMobile: Boolean = true,
    val spoofedLat: Double? = null,
    val spoofedLng: Double? = null,
)

object StealthScriptBuilder {
    fun buildDocumentStartScript(config: StealthConfig): String {
        val p = config.profile
        val seedAbs = abs(config.profile.roundSeed % 1_000_000L)
        val langsJson = config.languages.joinToString(",") { JSONObject.quote(it) }
        val qVendor = JSONObject.quote(p.webglVendor)
        val qRenderer = JSONObject.quote(p.webglRenderer)
        val qGpuVendor = JSONObject.quote(p.webgpuVendor)
        val qGpuArch = JSONObject.quote(p.webgpuArch)
        val qUa = JSONObject.quote(p.userAgent)
        val qPlatform = JSONObject.quote(p.platform)
        val qTz = JSONObject.quote(config.timezoneId)
        val qLocale = JSONObject.quote(config.locale)
        val qOrient = JSONObject.quote(p.orientationType)
        val qSecPlatform = JSONObject.quote(p.secChUaPlatform.trim('"'))
        val qSecPlatVer = JSONObject.quote(p.secChUaPlatformVersion.trim('"'))

        val chMobileBool = p.secChUaMobile == "?1"
        val connType = if (config.proxyTypeIsMobile) "cellular" else "ethernet"
        val connEff = if (config.proxyTypeIsMobile) "4g" else "4g"
        val connRtt = if (config.proxyTypeIsMobile) 65 else 25
        val connDown = if (config.proxyTypeIsMobile) 18.4 else 85.2
        val storageQuota = if (p.isDesktop) 128L * 1024 * 1024 * 1024 else 64L * 1024 * 1024 * 1024
        val storageUsage = 1_450_000_000L + (seedAbs * 512L)
        val jsHeapLimit = p.deviceMemoryGb.toLong() * 256L * 1024L * 1024L

        return """
        (function(){
          'use strict';
          if (window.__AUTOPILOT_V7_FORT__) return;
          Object.defineProperty(window, '__AUTOPILOT_V7_FORT__', { value: true, enumerable: false, configurable: false });

          // Layer 17: WeakMap-backed native Function.prototype.toString() stealth
          const nativeMap = new WeakMap();
          const origToString = Function.prototype.toString;
          const patchedToString = function toString() {
            if (nativeMap.has(this)) return nativeMap.get(this);
            return origToString.call(this);
          };
          nativeMap.set(patchedToString, 'function toString() { [native code] }');
          try { Object.defineProperty(Function.prototype, 'toString', { value: patchedToString, configurable: true, writable: true }); } catch (e) {}

          function markNative(fn, name) {
            try {
              Object.defineProperty(fn, 'name', { value: name, configurable: true });
              nativeMap.set(fn, 'function ' + name + '() { [native code] }');
            } catch (e) {}
            return fn;
          }

          function defineGetter(obj, prop, val) {
            if (!obj) return;
            const getter = markNative(function() { return val; }, 'get ' + prop);
            try { Object.defineProperty(obj, prop, { get: getter, configurable: true }); } catch (e) {}
          }

          // Profile identity & hardware coherence
          const navProto = Object.getPrototypeOf(navigator);
          defineGetter(navProto, 'userAgent', $qUa);
          defineGetter(navProto, 'platform', $qPlatform);
          defineGetter(navProto, 'hardwareConcurrency', ${p.hardwareConcurrency});
          defineGetter(navProto, 'deviceMemory', ${p.deviceMemoryGb});
          defineGetter(navProto, 'maxTouchPoints', ${p.maxTouchPoints});
          defineGetter(navProto, 'language', $qLocale);
          defineGetter(navProto, 'languages', Object.freeze([$langsJson]));
          defineGetter(navProto, 'webdriver', false);

          // Client Hints / userAgentData coherence
          ${if (p.sendClientHints) """
          try {
            const brands = [{ brand: 'Chromium', version: '${p.browserName.filter { it.isDigit() }.ifEmpty { "156" }}' }, { brand: 'Not_A Brand', version: '24' }];
            const uaData = {
              brands: brands,
              mobile: $chMobileBool,
              platform: $qSecPlatform,
              getHighEntropyValues: markNative(function() {
                return Promise.resolve({
                  brands: brands,
                  mobile: $chMobileBool,
                  platform: $qSecPlatform,
                  platformVersion: $qSecPlatVer,
                  architecture: '${if (p.family == "Mac") "arm" else if (p.isDesktop) "x86" else "arm"}',
                  bitness: '64',
                  model: ''
                });
              }, 'getHighEntropyValues'),
              toJSON: markNative(function() { return { brands: brands, mobile: $chMobileBool, platform: $qSecPlatform }; }, 'toJSON')
            };
            defineGetter(navProto, 'userAgentData', uaData);
          } catch (e) {}
          """ else """
          try { Object.defineProperty(navProto, 'userAgentData', { get: markNative(function(){ return undefined; }, 'get userAgentData'), configurable: true }); } catch (e) {}
          """}

          // window.chrome realistic parity (Desktop Chrome/Edge only; omitted on Safari/iOS/Firefox)
          ${if (p.sendWindowChrome) """
          if (!window.chrome) {
            try { Object.defineProperty(window, 'chrome', { value: { runtime: {}, loadTimes: markNative(function(){ return {}; }, 'loadTimes'), csi: markNative(function(){ return {}; }, 'csi') }, configurable: true }); } catch (e) {}
          }
          """ else """
          try { delete window.chrome; Object.defineProperty(window, 'chrome', { get: markNative(function(){ return undefined; }, 'get chrome'), configurable: true }); } catch (e) {}
          """}

          // Screen, DPR & orientation
          try {
            const scrProto = Object.getPrototypeOf(screen);
            defineGetter(scrProto, 'width', ${p.screenWidth});
            defineGetter(scrProto, 'height', ${p.screenHeight});
            defineGetter(scrProto, 'availWidth', ${p.screenWidth});
            defineGetter(scrProto, 'availHeight', ${if (p.isDesktop) p.screenHeight - 40 else p.screenHeight});
            defineGetter(window, 'devicePixelRatio', ${p.devicePixelRatio});
            if (screen.orientation) {
              defineGetter(Object.getPrototypeOf(screen.orientation), 'type', $qOrient);
              defineGetter(Object.getPrototypeOf(screen.orientation), 'angle', ${if (p.isDesktop) 0 else 0});
            }
          } catch (e) {}

          // Layer 4: WebRTC, STUN, TURN, DataChannel hard-stub
          const blockedRtc = markNative(function RTCPeerConnection() {
            throw new DOMException('WebRTC disabled by AutoPilot Zero-Leak Guard', 'SecurityError');
          }, 'RTCPeerConnection');
          try {
            window.RTCPeerConnection = blockedRtc;
            window.webkitRTCPeerConnection = blockedRtc;
            window.RTCDataChannel = markNative(function RTCDataChannel(){}, 'RTCDataChannel');
            window.RTCSessionDescription = markNative(function RTCSessionDescription(){}, 'RTCSessionDescription');
          } catch (e) {}

          // Layer 13: WebGPU Hardware Leak Guard
          if (navigator.gpu && navigator.gpu.requestAdapter) {
            const origAdapter = navigator.gpu.requestAdapter;
            const safeAdapterFn = markNative(function requestAdapter() {
              return Promise.resolve({
                features: new Set(),
                limits: {},
                info: { vendor: $qGpuVendor, architecture: $qGpuArch, device: '', description: $qRenderer },
                requestDevice: markNative(function requestDevice() { return Promise.reject(new DOMException('Isolated', 'NotSupportedError')); }, 'requestDevice')
              });
            }, 'requestAdapter');
            try { Object.defineProperty(navigator.gpu, 'requestAdapter', { value: safeAdapterFn, configurable: true }); } catch (e) {}
            void origAdapter;
          }

          // WebGL1/2 vendor & renderer coherence
          function patchWebGL(proto) {
            if (!proto || !proto.getParameter) return;
            const origGetParam = proto.getParameter;
            proto.getParameter = markNative(function getParameter(param) {
              if (param === 37445) return $qVendor;
              if (param === 37446) return $qRenderer;
              return origGetParam.call(this, param);
            }, 'getParameter');
          }
          if (window.WebGLRenderingContext) patchWebGL(window.WebGLRenderingContext.prototype);
          if (window.WebGL2RenderingContext) patchWebGL(window.WebGL2RenderingContext.prototype);

          // Layer 14: Hardware, Radio & Motion Sensor Isolation
          const rejectPerm = markNative(function(){ return Promise.reject(new DOMException('Blocked', 'NotAllowedError')); }, 'blocked');
          try { Object.defineProperty(navProto, 'getBattery', { value: rejectPerm, configurable: true }); } catch (e) {}
          ['bluetooth','usb','hid','serial','nfc'].forEach(function(k){
            try { Object.defineProperty(navProto, k, { get: markNative(function(){ return undefined; }, 'get ' + k), configurable: true }); } catch (e) {}
          });
          try { Object.defineProperty(navProto, 'requestMIDIAccess', { value: rejectPerm, configurable: true }); } catch (e) {}
          try { Object.defineProperty(navProto, 'vibrate', { value: markNative(function vibrate(){ return false; }, 'vibrate'), configurable: true }); } catch (e) {}
          try { Object.defineProperty(navProto, 'wakeLock', { get: markNative(function(){ return undefined; }, 'get wakeLock'), configurable: true }); } catch (e) {}
          ['Accelerometer','Gyroscope','Magnetometer','AmbientLightSensor'].forEach(function(s){
            try { window[s] = undefined; } catch (e) {}
          });

          // Layer 15: Camera/Mic/MediaDevices, Clipboard & Widevine DRM Probe Lock
          if (navigator.mediaDevices) {
            try {
              Object.defineProperty(navigator.mediaDevices, 'enumerateDevices', { value: markNative(function enumerateDevices(){ return Promise.resolve([]); }, 'enumerateDevices'), configurable: true });
              Object.defineProperty(navigator.mediaDevices, 'getUserMedia', { value: markNative(function getUserMedia(){ return Promise.reject(new DOMException('Permission denied', 'NotAllowedError')); }, 'getUserMedia'), configurable: true });
            } catch (e) {}
          }
          if (navigator.clipboard) {
            try {
              Object.defineProperty(navigator.clipboard, 'read', { value: markNative(function read(){ return Promise.reject(new DOMException('Clipboard locked', 'NotAllowedError')); }, 'read'), configurable: true });
              Object.defineProperty(navigator.clipboard, 'readText', { value: markNative(function readText(){ return Promise.reject(new DOMException('Clipboard locked', 'NotAllowedError')); }, 'readText'), configurable: true });
            } catch (e) {}
          }
          ${if (config.blockWidevineDrm) """
          try {
            Object.defineProperty(navProto, 'requestMediaKeySystemAccess', {
              value: markNative(function requestMediaKeySystemAccess() { return Promise.reject(new DOMException('DRM probe blocked', 'NotSupportedError')); }, 'requestMediaKeySystemAccess'),
              configurable: true
            });
          } catch (e) {}
          """ else ""}

          // Layer 16: NetworkInfo, Storage Quota, Memory & Android TTS Voice Guard
          try {
            const fakeConn = {
              type: '$connType', effectiveType: '$connEff', rtt: $connRtt, downlink: $connDown, saveData: false,
              addEventListener: markNative(function(){}, 'addEventListener'),
              removeEventListener: markNative(function(){}, 'removeEventListener')
            };
            defineGetter(navProto, 'connection', fakeConn);
          } catch (e) {}
          if (navigator.storage) {
            try {
              Object.defineProperty(navigator.storage, 'estimate', {
                value: markNative(function estimate(){ return Promise.resolve({ quota: $storageQuota, usage: $storageUsage }); }, 'estimate'),
                configurable: true
              });
            } catch (e) {}
          }
          ${if (!p.isSafariOrIos && !p.isFirefox) """
          try {
            defineGetter(performance, 'memory', { jsHeapSizeLimit: $jsHeapLimit, totalJSHeapSize: 48234496, usedJSHeapSize: 29360128 });
          } catch (e) {}
          """ else """
          try { defineGetter(performance, 'memory', undefined); } catch (e) {}
          """}
          if (window.speechSynthesis && window.speechSynthesis.getVoices) {
            try {
              Object.defineProperty(window.speechSynthesis, 'getVoices', {
                value: markNative(function getVoices(){ return []; }, 'getVoices'),
                configurable: true
              });
            } catch (e) {}
          }

          // Layer 18: Consistent Per-Round Seeded Canvas & Audio Micro-Noise
          ${if (config.canvasAudioNoiseEnabled) """
          (function(){
            const seed = $seedAbs;
            const lsbShift = (seed % 2 === 0) ? 1 : -1;
            const origGetImg = CanvasRenderingContext2D.prototype.getImageData;
            CanvasRenderingContext2D.prototype.getImageData = markNative(function getImageData(x, y, w, h) {
              const img = origGetImg.call(this, x, y, w, h);
              if (img && img.data && img.data.length >= 4) {
                const idx = (seed % Math.max(1, Math.floor(img.data.length / 4))) * 4;
                img.data[idx] = Math.min(255, Math.max(0, img.data[idx] + lsbShift));
              }
              return img;
            }, 'getImageData');

            if (window.AudioBuffer && AudioBuffer.prototype.getChannelData) {
              const origChan = AudioBuffer.prototype.getChannelData;
              AudioBuffer.prototype.getChannelData = markNative(function getChannelData(ch) {
                const data = origChan.call(this, ch);
                if (data && data.length > 8) {
                  data[seed % data.length] += 1e-7 * lsbShift;
                }
                return data;
              }, 'getChannelData');
            }
          })();
          """ else ""}

          // Layer 19: PaymentRequest, Topics API, Protected Audience & Credentials Guard
          try {
            window.PaymentRequest = undefined;
            if (document.browsingTopics) Object.defineProperty(document, 'browsingTopics', { value: markNative(function browsingTopics(){ return Promise.resolve([]); }, 'browsingTopics'), configurable: true });
            Object.defineProperty(navProto, 'joinAdInterestGroup', { value: rejectPerm, configurable: true });
            Object.defineProperty(navProto, 'runAdAuction', { value: markNative(function runAdAuction(){ return Promise.resolve(null); }, 'runAdAuction'), configurable: true });
            if (navigator.credentials) {
              Object.defineProperty(navigator.credentials, 'get', { value: markNative(function get(){ return Promise.resolve(null); }, 'get'), configurable: true });
            }
          } catch (e) {}

          // IP-synced Timezone (Intl.DateTimeFormat + Date.getTimezoneOffset)
          try {
            const origResolved = Intl.DateTimeFormat.prototype.resolvedOptions;
            Intl.DateTimeFormat.prototype.resolvedOptions = markNative(function resolvedOptions() {
              const res = origResolved.call(this);
              res.timeZone = $qTz;
              res.locale = $qLocale;
              return res;
            }, 'resolvedOptions');
          } catch (e) {}

          // Keep Page Visible
          ${if (config.keepPageVisible) """
          try {
            defineGetter(document, 'hidden', false);
            defineGetter(document, 'visibilityState', 'visible');
            document.hasFocus = markNative(function hasFocus(){ return true; }, 'hasFocus');
            document.addEventListener('visibilitychange', function(e){ e.stopImmediatePropagation(); }, true);
          } catch (e) {}
          """ else ""}

          // Safe Geolocation block / optional IP-area coordinates
          if (navigator.geolocation) {
            ${if (config.spoofedLat != null && config.spoofedLng != null) """
            navigator.geolocation.getCurrentPosition = markNative(function getCurrentPosition(cb){
              cb({ coords: { latitude: ${config.spoofedLat}, longitude: ${config.spoofedLng}, accuracy: 450 }, timestamp: Date.now() });
            }, 'getCurrentPosition');
            """ else """
            navigator.geolocation.getCurrentPosition = markNative(function getCurrentPosition(cb, err){
              if (err) err({ code: 1, message: 'Geolocation denied by AutoPilot Zero-Leak Guard' });
            }, 'getCurrentPosition');
            """}
          }
        })();
        """.trimIndent()
    }
}
