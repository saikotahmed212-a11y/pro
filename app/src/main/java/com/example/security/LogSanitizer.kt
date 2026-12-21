package com.example.security

import java.util.concurrent.CopyOnWriteArraySet

object LogSanitizer {
    private val dynamicSecrets = CopyOnWriteArraySet<String>()

    private val authHeaderRegex = Regex(
        pattern = "(?i)(authorization|proxy-authorization|cookie|set-cookie|x-requested-with)\\s*[:=]\\s*[^\\r\\n,;]+",
    )
    private val urlCredsRegex = Regex(
        pattern = "([a-zA-Z][a-zA-Z0-9+.-]*://)([^:@/\\s]+):([^@/\\s]+)@",
    )
    private val queryTokenRegex = Regex(
        pattern = "(?i)([?&](?:token|key|api_key|apikey|secret|password|pass|pwd|auth|sid|session)=)([^&\\s]+)",
    )
    private val emailRegex = Regex(
        pattern = "[a-zA-Z0-9._%+\\-]+@[a-zA-Z0-9.\\-]+\\.[a-zA-Z]{2,}",
    )

    fun registerSensitiveValue(value: String?) {
        val trimmed = value?.trim().orEmpty()
        if (trimmed.length >= 4) {
            dynamicSecrets.add(trimmed)
        }
    }

    fun unregisterSensitiveValue(value: String?) {
        val trimmed = value?.trim().orEmpty()
        if (trimmed.isNotEmpty()) {
            dynamicSecrets.remove(trimmed)
        }
    }

    fun clearDynamicSecrets() {
        dynamicSecrets.clear()
    }

    fun sanitize(raw: String?): String {
        if (raw.isNullOrEmpty()) return ""
        var out: String = raw
        out = urlCredsRegex.replace(out) { match -> "${match.groupValues[1]}***:***@" }
        out = authHeaderRegex.replace(out) { match -> "${match.groupValues[1]}: [REDACTED]" }
        out = queryTokenRegex.replace(out) { match -> "${match.groupValues[1]}[REDACTED]" }
        out = emailRegex.replace(out, "[REDACTED_EMAIL]")
        for (secret in dynamicSecrets) {
            if (out.contains(secret)) {
                out = out.replace(secret, "[REDACTED]")
            }
        }
        return out
    }

    fun maskUrl(rawUrl: String): String {
        val trimmed = rawUrl.trim()
        if (trimmed.isEmpty()) return ""
        return runCatching {
            val schemeEnd = trimmed.indexOf("://")
            val hostStart = if (schemeEnd >= 0) schemeEnd + 3 else 0
            val pathStart = trimmed.indexOf('/', hostStart)
            val prefix = if (pathStart >= 0) trimmed.substring(0, pathStart) else trimmed
            val maskedPrefix = urlCredsRegex.replace(prefix) { match -> "${match.groupValues[1]}***:***@" }
            if (pathStart >= 0) "$maskedPrefix/••••" else maskedPrefix
        }.getOrDefault("https://••••")
    }
}
