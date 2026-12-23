package com.music.zenith.desktoporiginal

import com.music.zenith.data.model.Song
import com.sun.net.httpserver.HttpServer
import io.ktor.client.request.*
import io.ktor.client.request.forms.*
import io.ktor.client.statement.*
import io.ktor.http.*
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.*
import java.awt.Desktop
import java.io.File
import java.net.InetSocketAddress
import java.net.URI
import java.net.URLEncoder
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.Properties
import java.util.concurrent.atomic.AtomicReference
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

const val SPOTIFY_REDIRECT_URI = "http://127.0.0.1:43821/callback"

data class SpotifySessionConfig(
    val clientId: String = "",
    val accessToken: String = "",
    val refreshToken: String = "",
    val expiresAtMs: Long = 0L,
    val displayName: String = "",
) {
    val isConnected: Boolean get() = accessToken.isNotBlank() || refreshToken.isNotBlank()
}

data class SpotifyPlaylistData(
    val name: String,
    val songs: List<Song>,
)

data class SpotifyLibraryData(
    val displayName: String,
    val likedSongs: List<Song>,
    val playlists: List<SpotifyPlaylistData>,
)

object SpotifyClient {
    private val file = File(System.getProperty("user.home"), ".zenith_spotify.properties")
    private val keyFile = File(System.getProperty("user.home"), ".zenith_spotify.key")
    private val random = SecureRandom()
    private val activeServer = AtomicReference<HttpServer?>(null)
    private val activeDeferred = AtomicReference<CompletableDeferred<String>?>(null)

    private fun escapeHtml(raw: String): String = buildString(raw.length) {
        for (ch in raw) {
            when (ch) {
                '&' -> append("&amp;")
                '<' -> append("&lt;")
                '>' -> append("&gt;")
                '"' -> append("&quot;")
                '\'' -> append("&#39;")
                else -> append(ch)
            }
        }
    }

    internal fun restrictFileToOwner(target: File) {
        runCatching {
            target.setReadable(false, false)
            target.setWritable(false, false)
            target.setExecutable(false, false)
            target.setReadable(true, true)
            target.setWritable(true, true)
            val os = System.getProperty("os.name").orEmpty().lowercase()
            if (os.contains("win")) {
                val user = System.getProperty("user.name").orEmpty()
                if (user.isNotBlank()) {
                    ProcessBuilder("icacls", target.absolutePath, "/inheritance:r", "/grant:r", "$user:(R,W)")
                        .redirectErrorStream(true)
                        .start()
                        .waitFor()
                }
            }
        }
    }

    private fun getOrCreateAesKey(): ByteArray {
        if (keyFile.exists()) {
            val bytes = runCatching { Base64.getDecoder().decode(keyFile.readText(Charsets.UTF_8).trim()) }.getOrNull()
            if (bytes != null && bytes.size == 32) return bytes
        }
        val key = ByteArray(32)
        random.nextBytes(key)
        runCatching {
            keyFile.writeText(Base64.getEncoder().encodeToString(key), Charsets.UTF_8)
            restrictFileToOwner(keyFile)
        }
        return key
    }

    internal fun encryptSecret(plain: String): String {
        if (plain.isBlank()) return ""
        return runCatching {
            val key = getOrCreateAesKey()
            val iv = ByteArray(12)
            random.nextBytes(iv)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, iv))
            val ct = cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
            val combined = ByteArray(iv.size + ct.size)
            System.arraycopy(iv, 0, combined, 0, iv.size)
            System.arraycopy(ct, 0, combined, iv.size, ct.size)
            "enc:" + Base64.getEncoder().encodeToString(combined)
        }.getOrDefault("")
    }

    internal fun decryptSecret(stored: String): String {
        if (stored.isBlank()) return ""
        if (!stored.startsWith("enc:")) return stored // legacy plaintext fallback
        return runCatching {
            val combined = Base64.getDecoder().decode(stored.removePrefix("enc:"))
            if (combined.size <= 12) return ""
            val iv = combined.copyOfRange(0, 12)
            val ct = combined.copyOfRange(12, combined.size)
            val key = getOrCreateAesKey()
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, iv))
            String(cipher.doFinal(ct), Charsets.UTF_8)
        }.getOrDefault("")
    }

    fun load(): SpotifySessionConfig = runCatching {
        if (!file.exists()) return SpotifySessionConfig()
        val props = Properties()
        file.inputStream().use { props.load(it) }
        val rawAccess = props.getProperty("access_token").orEmpty().trim()
        val rawRefresh = props.getProperty("refresh_token").orEmpty().trim()
        val cfg = SpotifySessionConfig(
            clientId = props.getProperty("client_id").orEmpty().trim(),
            accessToken = decryptSecret(rawAccess),
            refreshToken = decryptSecret(rawRefresh),
            expiresAtMs = props.getProperty("expires_at_ms")?.toLongOrNull() ?: 0L,
            displayName = props.getProperty("display_name").orEmpty().trim(),
        )
        // Auto-migrate legacy plaintext tokens to AES-GCM encrypted storage
        if ((rawAccess.isNotBlank() && !rawAccess.startsWith("enc:")) ||
            (rawRefresh.isNotBlank() && !rawRefresh.startsWith("enc:"))
        ) {
            save(cfg)
        }
        cfg
    }.getOrDefault(SpotifySessionConfig())

    fun save(cfg: SpotifySessionConfig) {
        runCatching {
            val props = Properties().apply {
                setProperty("client_id", cfg.clientId)
                setProperty("access_token", encryptSecret(cfg.accessToken))
                setProperty("refresh_token", encryptSecret(cfg.refreshToken))
                setProperty("expires_at_ms", cfg.expiresAtMs.toString())
                setProperty("display_name", cfg.displayName)
            }
            file.outputStream().use { props.store(it, "Zennith Spotify Session (Encrypted)") }
            restrictFileToOwner(file)
        }
    }

    fun clear() {
        runCatching { if (file.exists()) file.delete() }
        runCatching { if (keyFile.exists()) keyFile.delete() }
    }

    private fun generateCodeVerifier(): String {
        val bytes = ByteArray(48)
        random.nextBytes(bytes)
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
    }

    private fun codeChallengeS256(verifier: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(Charsets.US_ASCII))
        return Base64.getUrlEncoder().withoutPadding().encodeToString(digest)
    }

    suspend fun connectPkce(clientIdRaw: String): Result<SpotifySessionConfig> = withContext(Dispatchers.IO) {
        runCatching {
            val clientId = clientIdRaw.trim()
            require(clientId.isNotBlank()) { "Spotify Client ID is required" }

            // Clean up any stale callback server from a previous abandoned login attempt
            activeDeferred.getAndSet(null)?.cancel()
            activeServer.getAndSet(null)?.let { old -> runCatching { old.stop(0) } }

            val verifier = generateCodeVerifier()
            val challenge = codeChallengeS256(verifier)
            val state = generateCodeVerifier().take(24)
            val codeDeferred = CompletableDeferred<String>()
            activeDeferred.set(codeDeferred)

            val server = HttpServer.create(InetSocketAddress("127.0.0.1", 43821), 0)
            activeServer.set(server)
            server.createContext("/callback") { exchange ->
                val query = exchange.requestURI.rawQuery.orEmpty()
                val params = query.split("&").mapNotNull { part ->
                    val idx = part.indexOf('=')
                    if (idx <= 0) null
                    else part.substring(0, idx) to runCatching {
                        java.net.URLDecoder.decode(part.substring(idx + 1), "UTF-8")
                    }.getOrDefault("")
                }.toMap()
                val code = params["code"]
                val err = params["error"]
                val gotState = params["state"].orEmpty()
                val stateValid = gotState.isNotEmpty() && MessageDigest.isEqual(
                    gotState.toByteArray(Charsets.UTF_8),
                    state.toByteArray(Charsets.UTF_8),
                )

                val ok = !code.isNullOrBlank() && stateValid
                val safeErr = escapeHtml(
                    when {
                        !err.isNullOrBlank() -> err
                        !stateValid -> "Invalid OAuth state (CSRF verification failed)"
                        else -> "Cancelled"
                    },
                )
                val html = if (ok) {
                    "<!doctype html><html><body style='background:#0b0b0f;color:#fff;font-family:sans-serif;text-align:center;padding:60px'><h2>Spotify Connected to Zennith</h2><p>You can close this browser tab now.</p></body></html>"
                } else {
                    "<!doctype html><html><body style='background:#0b0b0f;color:#ff6961;font-family:sans-serif;text-align:center;padding:60px'><h2>Spotify Auth Failed</h2><p>$safeErr</p></body></html>"
                }
                val bytes = html.toByteArray(Charsets.UTF_8)
                exchange.responseHeaders.add("Content-Type", "text/html; charset=utf-8")
                exchange.responseHeaders.add("Content-Security-Policy", "default-src 'none'; style-src 'unsafe-inline'")
                exchange.responseHeaders.add("X-Content-Type-Options", "nosniff")
                exchange.sendResponseHeaders(if (ok) 200 else 400, bytes.size.toLong())
                exchange.responseBody.use { it.write(bytes) }

                if (ok) {
                    codeDeferred.complete(code!!)
                } else {
                    codeDeferred.completeExceptionally(IllegalStateException("Spotify OAuth failed: $safeErr"))
                }
            }
            server.start()
            try {
                val enc = { s: String -> URLEncoder.encode(s, "UTF-8") }
                val authUrl = "https://accounts.spotify.com/authorize" +
                    "?client_id=${enc(clientId)}" +
                    "&response_type=code" +
                    "&redirect_uri=${enc(SPOTIFY_REDIRECT_URI)}" +
                    "&code_challenge_method=S256" +
                    "&code_challenge=${enc(challenge)}" +
                    "&state=${enc(state)}" +
                    "&scope=${enc("user-library-read playlist-read-private user-read-private")}"
                if (Desktop.isDesktopSupported()) {
                    Desktop.getDesktop().browse(URI(authUrl))
                }
                val code = withTimeoutOrNull(180_000L) { codeDeferred.await() }
                    ?: error("Timed out waiting for Spotify callback")

                val tokenResp = http.submitForm(
                    url = "https://accounts.spotify.com/api/token",
                    formParameters = parameters {
                        append("grant_type", "authorization_code")
                        append("code", code)
                        append("redirect_uri", SPOTIFY_REDIRECT_URI)
                        append("client_id", clientId)
                        append("code_verifier", verifier)
                    },
                ).bodyAsText()
                val obj = json.parseToJsonElement(tokenResp).jsonObject
                val access = obj["access_token"]?.jsonPrimitive?.contentOrNull
                    ?: error(obj["error_description"]?.jsonPrimitive?.contentOrNull ?: "Failed to get access token")
                val refresh = obj["refresh_token"]?.jsonPrimitive?.contentOrNull.orEmpty()
                val expiresIn = obj["expires_in"]?.jsonPrimitive?.longOrNull ?: 3600L

                val meText = http.get("https://api.spotify.com/v1/me") {
                    header(HttpHeaders.Authorization, "Bearer $access")
                }.bodyAsText()
                val meName = runCatching {
                    json.parseToJsonElement(meText).jsonObject["display_name"]?.jsonPrimitive?.contentOrNull
                }.getOrNull().orEmpty().ifBlank { "Spotify User" }

                val cfg = SpotifySessionConfig(
                    clientId = clientId,
                    accessToken = access,
                    refreshToken = refresh,
                    expiresAtMs = System.currentTimeMillis() + expiresIn * 1000L,
                    displayName = meName,
                )
                save(cfg)
                cfg
            } finally {
                activeDeferred.compareAndSet(codeDeferred, null)
                if (activeServer.compareAndSet(server, null)) {
                    runCatching { server.stop(0) }
                } else {
                    runCatching { server.stop(0) }
                }
            }
        }
    }

    suspend fun ensureValidToken(cfg: SpotifySessionConfig): SpotifySessionConfig? = withContext(Dispatchers.IO) {
        if (!cfg.isConnected) return@withContext null
        if (cfg.accessToken.isNotBlank() && System.currentTimeMillis() < cfg.expiresAtMs - 60_000L) {
            return@withContext cfg
        }
        if (cfg.refreshToken.isBlank() || cfg.clientId.isBlank()) return@withContext null
        runCatching {
            val tokenResp = http.submitForm(
                url = "https://accounts.spotify.com/api/token",
                formParameters = parameters {
                    append("grant_type", "refresh_token")
                    append("refresh_token", cfg.refreshToken)
                    append("client_id", cfg.clientId)
                },
            ).bodyAsText()
            val obj = json.parseToJsonElement(tokenResp).jsonObject
            val access = obj["access_token"]?.jsonPrimitive?.contentOrNull ?: return@runCatching null
            val refresh = obj["refresh_token"]?.jsonPrimitive?.contentOrNull ?: cfg.refreshToken
            val expiresIn = obj["expires_in"]?.jsonPrimitive?.longOrNull ?: 3600L
            val updated = cfg.copy(
                accessToken = access,
                refreshToken = refresh,
                expiresAtMs = System.currentTimeMillis() + expiresIn * 1000L,
            )
            save(updated)
            updated
        }.getOrNull()
    }

    private fun parseTrackObject(trackObj: JsonObject): Song? {
        val id = trackObj["id"]?.jsonPrimitive?.contentOrNull ?: return null
        val name = trackObj["name"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: return null
        val artists = trackObj["artists"]?.jsonArray
            ?.mapNotNull { it.jsonObject["name"]?.jsonPrimitive?.contentOrNull }
            ?.joinToString(", ")
            .orEmpty()
        val thumb = trackObj["album"]?.jsonObject?.get("images")?.jsonArray
            ?.firstOrNull()?.jsonObject?.get("url")?.jsonPrimitive?.contentOrNull
        return Song(
            videoId = "sp:$id",
            title = name,
            artist = artists,
            thumbnailUrl = thumb,
        )
    }

    suspend fun syncLibrary(cfgIn: SpotifySessionConfig): Result<SpotifyLibraryData> = withContext(Dispatchers.IO) {
        runCatching {
            val cfg = ensureValidToken(cfgIn) ?: error("Spotify session expired")
            val likedText = http.get("https://api.spotify.com/v1/me/tracks?limit=50") {
                header(HttpHeaders.Authorization, "Bearer ${cfg.accessToken}")
            }.bodyAsText()
            val likedItems = json.parseToJsonElement(likedText).jsonObject["items"]?.jsonArray.orEmpty()
            val likedSongs = likedItems.mapNotNull { el ->
                el.jsonObject["track"]?.takeIf { it is JsonObject }?.jsonObject?.let(::parseTrackObject)
            }

            val plText = http.get("https://api.spotify.com/v1/me/playlists?limit=20") {
                header(HttpHeaders.Authorization, "Bearer ${cfg.accessToken}")
            }.bodyAsText()
            val plItems = json.parseToJsonElement(plText).jsonObject["items"]?.jsonArray.orEmpty()
            val playlists = plItems.mapNotNull { el ->
                val plObj = el.jsonObject
                val plId = plObj["id"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
                val plName = plObj["name"]?.jsonPrimitive?.contentOrNull ?: "Spotify Playlist"
                val tracksText = runCatching {
                    http.get("https://api.spotify.com/v1/playlists/$plId/tracks?limit=50") {
                        header(HttpHeaders.Authorization, "Bearer ${cfg.accessToken}")
                    }.bodyAsText()
                }.getOrNull() ?: return@mapNotNull null
                val tItems = runCatching {
                    json.parseToJsonElement(tracksText).jsonObject["items"]?.jsonArray
                }.getOrNull().orEmpty()
                val songs = tItems.mapNotNull { tEl ->
                    tEl.jsonObject["track"]?.takeIf { it is JsonObject }?.jsonObject?.let(::parseTrackObject)
                }
                if (songs.isEmpty()) null else SpotifyPlaylistData(plName, songs)
            }
            SpotifyLibraryData(
                displayName = cfg.displayName.ifBlank { "Spotify" },
                likedSongs = likedSongs,
                playlists = playlists,
            )
        }
    }

    suspend fun importPublicPlaylist(urlOrId: String): Result<SpotifyPlaylistData> = withContext(Dispatchers.IO) {
        runCatching {
            val trimmed = urlOrId.trim()
            val match = Regex("""(?:playlist|album)[/:]([A-Za-z0-9]{10,32})""").find(trimmed)
            val kind = if (trimmed.contains("album")) "album" else "playlist"
            val id = match?.groupValues?.getOrNull(1)
                ?: trimmed.takeIf { it.matches(Regex("[A-Za-z0-9]{16,32}")) }
                ?: error("Invalid Spotify playlist/album URL or ID")

            val embedUrl = "https://open.spotify.com/embed/$kind/$id"
            val html = http.get(embedUrl) {
                header(HttpHeaders.UserAgent, "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36")
            }.bodyAsText()

            var title = "Spotify ${if (kind == "album") "Album" else "Playlist"}"
            val songs = mutableListOf<Song>()

            val nextDataRegex = Regex("""<script id="__NEXT_DATA__"[^>]*>(.*?)</script>""", RegexOption.DOT_MATCHES_ALL)
            val nextJsonStr = nextDataRegex.find(html)?.groupValues?.getOrNull(1)
            if (!nextJsonStr.isNullOrBlank()) {
                val root = runCatching { json.parseToJsonElement(nextJsonStr).jsonObject }.getOrNull()
                val entity = root?.get("props")?.jsonObject
                    ?.get("pageProps")?.jsonObject
                    ?.get("state")?.jsonObject
                    ?.get("data")?.jsonObject
                    ?.get("entity")?.jsonObject
                if (entity != null) {
                    title = entity["name"]?.jsonPrimitive?.contentOrNull
                        ?: entity["title"]?.jsonPrimitive?.contentOrNull
                        ?: title
                    val trackList = entity["trackList"]?.jsonArray.orEmpty()
                    trackList.forEachIndexed { idx, el ->
                        val tObj = el.jsonObject
                        val tTitle = tObj["title"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                        val tSub = tObj["subtitle"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                        val uri = tObj["uri"]?.jsonPrimitive?.contentOrNull.orEmpty()
                        val spId = uri.substringAfterLast(':').ifBlank { "${id}_$idx" }
                        if (tTitle.isNotBlank()) {
                            songs.add(Song(videoId = "sp:$spId", title = tTitle, artist = tSub, thumbnailUrl = null))
                        }
                    }
                }
            }

            require(songs.isNotEmpty()) { "No public tracks found in this Spotify URL (make sure the playlist is Public)" }
            SpotifyPlaylistData(name = title, songs = songs)
        }
    }
}
