package com.music.zenith.data.canvas

import com.music.zenith.data.Http
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Request
import okhttp3.ResponseBody
import java.io.ByteArrayOutputStream
import java.util.Locale

private val TRUSTED_APPLE_HOSTS = listOf("apple.com", "mzstatic.com")
private val TRUSTED_CANVAS_HOSTS = listOf("apple.com", "mzstatic.com", "artwork.boidu.dev", "scdn.co", "spotifycdn.com")
private const val MAX_APPLE_BYTES = 10 * 1024 * 1024 // Apple web player JS bundles
private const val MAX_THIRD_PARTY_BYTES = 256 * 1024 // Strict 256 KB cap for non-Apple endpoints (e.g. boidu.dev)

private fun isAllowedCanvasUrl(raw: String): Boolean {
    val parsed = raw.toHttpUrlOrNull() ?: return false
    if (parsed.scheme != "https") return false
    val host = parsed.host.lowercase(Locale.ROOT)
    return TRUSTED_CANVAS_HOSTS.any { host == it || host.endsWith(".$it") }
}

private fun maxBytesForHost(host: String): Int {
    val low = host.lowercase(Locale.ROOT)
    return if (TRUSTED_APPLE_HOSTS.any { low == it || low.endsWith(".$it") }) MAX_APPLE_BYTES else MAX_THIRD_PARTY_BYTES
}

private fun readBoundedCanvasBody(body: ResponseBody?, limitBytes: Int): String? {
    if (body == null) return null
    if (body.contentLength() > limitBytes) return null
    val out = ByteArrayOutputStream()
    val buf = ByteArray(8192)
    var total = 0
    body.byteStream().use { input ->
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            total += n
            if (total > limitBytes) return null
            out.write(buf, 0, n)
        }
    }
    return out.toString(Charsets.UTF_8.name())
}

/**
 * Hardened GET for Animated Artwork lookups:
 * - Enforces https:// and strict host allowlist on BOTH initial URL and final post-redirect URL
 * - Enforces bounded response sizes (256 KB cap on third-party endpoints, 10 MB on Apple web bundles)
 */
internal fun canvasGet(url: String, headers: Map<String, String> = emptyMap()): String? {
    if (!isAllowedCanvasUrl(url)) return null
    val request = Request.Builder().url(url).apply {
        headers.forEach { (name, value) -> header(name, value) }
    }.build()
    return runCatching {
        Http.client.newCall(request).execute().use { response ->
            val finalUrl = response.request.url
            if (finalUrl.scheme != "https" || !isAllowedCanvasUrl(finalUrl.toString())) return@use null
            if (!response.isSuccessful) return@use null
            readBoundedCanvasBody(response.body, maxBytesForHost(finalUrl.host))
        }
    }.getOrNull()
}

/** Same hardened GET, preserving the HTTP status code for diagnostics. */
internal fun canvasGetWithStatus(url: String, headers: Map<String, String> = emptyMap()): Pair<Int, String?> {
    if (!isAllowedCanvasUrl(url)) return -1 to null
    val request = Request.Builder().url(url).apply {
        headers.forEach { (name, value) -> header(name, value) }
    }.build()
    return runCatching {
        Http.client.newCall(request).execute().use { response ->
            val finalUrl = response.request.url
            if (finalUrl.scheme != "https" || !isAllowedCanvasUrl(finalUrl.toString())) return@use -1 to null
            val body = if (response.isSuccessful) readBoundedCanvasBody(response.body, maxBytesForHost(finalUrl.host)) else null
            response.code to body
        }
    }.getOrDefault(-1 to null)
}

/** The browser UA these catalog endpoints expect; they 403 an unknown one. */
internal const val CANVAS_UA =
    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) " +
        "Chrome/122.0.0.0 Safari/537.36"
