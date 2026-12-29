package com.vega.media.core

import android.content.Context

data class ServerConfig(
    val host: String,
    val port: Int,
    val fingerprint: String,
) {
    /** Base URL without trailing slash; IPv6 literals are bracketed. */
    val baseUrl: String
        get() {
            val h = if (host.contains(':') && !host.startsWith("[")) "[$host]" else host
            return "https://$h:$port"
        }

    val display: String get() = "${if (host.contains(':') && !host.startsWith("[")) "[$host]" else host}:$port"
}

/** Plain (non-secret) preferences: server address, theme, playback speed, subtitle memory. */
class AppPrefs(context: Context) {

    private val sp = context.applicationContext.getSharedPreferences("vega_prefs", Context.MODE_PRIVATE)

    var serverHost: String
        get() = sp.getString("server_host", "") ?: ""
        set(v) = sp.edit().putString("server_host", v).apply()

    var serverPort: Int
        get() = sp.getInt("server_port", DEFAULT_PORT)
        set(v) = sp.edit().putInt("server_port", v).apply()

    var serverFingerprint: String
        get() = sp.getString("server_fp", "") ?: ""
        set(v) = sp.edit().putString("server_fp", v).apply()

    /** 0 = follow system, 1 = light, 2 = dark. */
    var themeMode: Int
        get() = sp.getInt("theme_mode", 0)
        set(v) = sp.edit().putInt("theme_mode", v).apply()

    var lastUsername: String
        get() = sp.getString("last_user", "") ?: ""
        set(v) = sp.edit().putString("last_user", v).apply()

    /** Remembered playback speed (one of [SPEEDS]). */
    var playbackSpeed: Float
        get() = normalizeSpeed(sp.getFloat("playback_speed", 1f))
        set(v) = sp.edit().putFloat("playback_speed", normalizeSpeed(v)).apply()

    /** Remembered subtitle choice for a media id: "off", a subtitle id, or null when never chosen. */
    fun storedSubtitle(mediaId: Long): String? = sp.getString("sub_$mediaId", null)

    fun storeSubtitle(mediaId: Long, value: String) {
        sp.edit().putString("sub_$mediaId", value).apply()
    }

    fun server(): ServerConfig? {
        val host = serverHost
        val fp = serverFingerprint
        if (host.isBlank() || fp.isBlank()) return null
        return ServerConfig(host, serverPort, fp)
    }

    fun saveServer(host: String, port: Int, fingerprint: String) {
        sp.edit()
            .putString("server_host", host)
            .putInt("server_port", port)
            .putString("server_fp", fingerprint)
            .apply()
    }

    /** Forget the server address and its pinned certificate (used by "更换服务器"). */
    fun clearServer() {
        sp.edit().remove("server_host").remove("server_port").remove("server_fp").apply()
    }

    companion object {
        const val DEFAULT_PORT = 8443
    }
}

/** Result of parsing what the user typed into the server field. */
data class ParsedAddress(val host: String, val port: Int)

object AddressParser {
    /**
     * Accepts "192.168.1.20", "192.168.1.20:8443", "https://nas.local:8443/",
     * "nas.local" and "[fd00::1]:8443". Returns null for anything unusable.
     */
    fun parse(input: String, defaultPort: Int = AppPrefs.DEFAULT_PORT): ParsedAddress? {
        var s = input.trim()
        if (s.isEmpty()) return null
        s = s.substringAfter("://", s)
        s = s.substringBefore('/')
        if (s.isEmpty() || s.any { it.isWhitespace() }) return null
        var host = s
        var port = defaultPort
        if (s.startsWith("[")) {
            val end = s.indexOf(']')
            if (end < 0) return null
            host = s.substring(1, end)
            val rest = s.substring(end + 1)
            if (rest.startsWith(":")) {
                port = rest.substring(1).toIntOrNull() ?: return null
            } else if (rest.isNotEmpty()) return null
        } else {
            val colon = s.lastIndexOf(':')
            if (colon >= 0 && s.indexOf(':') == colon) {
                host = s.substring(0, colon)
                port = s.substring(colon + 1).toIntOrNull() ?: return null
            }
        }
        host = host.trim()
        if (host.isEmpty() || host.length > 253) return null
        if (host.any { !(it.isLetterOrDigit() || it == '.' || it == '-' || it == ':' || it == '_') }) return null
        if (port !in 1..65535) return null
        return ParsedAddress(host, port)
    }
}
