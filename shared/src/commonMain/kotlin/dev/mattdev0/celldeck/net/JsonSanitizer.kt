package dev.mattdev0.celldeck.net

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject

/**
 * Router firmware sometimes emits raw ASCII control characters (0x00..0x1F) inside JSON string
 * values (observed on cmd 402 DHCP hostnames). This sanitizer strips/replaces invalid control
 * bytes inside string literals while preserving valid whitespace outside strings.
 */
object JsonSanitizer {
    val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    fun sanitize(raw: String): String {
        if (raw.isEmpty()) return raw
        val out = StringBuilder(raw.length)
        var inString = false
        var escaped = false

        for (ch in raw) {
            val code = ch.code
            if (inString) {
                if (escaped) {
                    out.append(ch)
                    escaped = false
                    continue
                }
                when (ch) {
                    '\\' -> {
                        out.append(ch)
                        escaped = true
                    }
                    '"' -> {
                        out.append(ch)
                        inString = false
                    }
                    '\n' -> out.append("\\n")
                    '\r' -> out.append("\\r")
                    '\t' -> out.append("\\t")
                    else -> if (code < 0x20 || code == 0x7F) {
                        // Drop invalid raw control characters inside JSON strings.
                    } else {
                        out.append(ch)
                    }
                }
            } else {
                if (ch == '"') {
                    inString = true
                    out.append(ch)
                } else if (code >= 0x20 || ch == '\n' || ch == '\r' || ch == '\t') {
                    out.append(ch)
                }
            }
        }
        return out.toString()
    }

    fun parseObjectOrNull(raw: String): JsonObject? {
        val cleaned = sanitize(raw).trim()
        if (!cleaned.startsWith("{")) return null
        return runCatching { json.parseToJsonElement(cleaned).jsonObject }.getOrNull()
    }
}
