package com.music.zenith.desktoporiginal

import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableStateSetOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import com.music.zenith.data.SongInfo
import com.music.zenith.data.SongInfoRepository
import com.music.zenith.data.innertube.Innertube
import com.music.zenith.data.lyrics.LyricLine
import com.music.zenith.data.lyrics.LyricsSource
import com.music.zenith.data.model.HomeShelf
import com.music.zenith.data.model.Song
import com.music.zenith.data.model.TopPick
import com.music.zenith.data.model.UiState
import com.music.zenith.data.settings.LibrarySort
import com.music.zenith.ui.AppUiHost
import dev.chrisbanes.haze.HazeState
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.request.*
import io.ktor.client.statement.*
import io.ktor.http.*
import io.ktor.utils.io.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*
import java.awt.Desktop
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.net.HttpURLConnection
import java.net.URI
import java.time.LocalDateTime
import java.util.concurrent.atomic.AtomicReference

const val ENGINE_URL = "http://127.0.0.1:8765"
const val APP_VERSION = "0.1"
val AppleRed = Color(0xFFFA243C)

enum class AppLanguage(val code: String, val label: String) {
    TH("th", "ไทย"),
    EN("en", "English"),
    ;

    companion object {
        fun fromCode(c: String?): AppLanguage = entries.firstOrNull { it.code.equals(c?.trim(), true) } ?: TH
    }
}

val LocalAppLanguage = compositionLocalOf { AppLanguage.TH }

@Composable
fun uiText(th: String, en: String): String = if (LocalAppLanguage.current == AppLanguage.TH) th else en

fun trText(lang: AppLanguage, th: String, en: String): String = if (lang == AppLanguage.TH) th else en
object LocalEngineAuth {
    private val tokenFile = File(System.getProperty("user.home"), ".zenith_engine.token")
    @Volatile private var cachedMtime: Long = -1L
    @Volatile private var cachedToken: String = ""

    fun readToken(): String {
        return runCatching {
            if (!tokenFile.exists()) return ""
            val mt = tokenFile.lastModified()
            if (mt != cachedMtime || cachedToken.isBlank()) {
                cachedToken = tokenFile.readText(Charsets.UTF_8).trim()
                cachedMtime = mt
            }
            cachedToken
        }.getOrDefault("")
    }
}

val json = Json { ignoreUnknownKeys = true }
val http = HttpClient(OkHttp) {
    engine {
        config {
            connectTimeout(12, java.util.concurrent.TimeUnit.SECONDS)
            readTimeout(120, java.util.concurrent.TimeUnit.SECONDS)
            addInterceptor { chain ->
                val req = chain.request()
                val host = req.url.host.lowercase()
                if ((host == "127.0.0.1" || host == "localhost") && req.url.port == 8765) {
                    val tok = LocalEngineAuth.readToken()
                    if (tok.isNotBlank()) {
                        return@addInterceptor chain.proceed(
                            req.newBuilder().header("X-Zennith-Token", tok).build()
                        )
                    }
                }
                chain.proceed(req)
            }
        }
    }
}
val COOKIE_FILE = File(System.getProperty("user.home"), ".zenith_pc_cookie.txt")
val RECENT_SEARCH_FILE = File(System.getProperty("user.home"), ".zenith_pc_recent_searches.tsv")
val MISSING_LYRICS_FILE = File(System.getProperty("user.home"), ".zenith_missing_lyrics.tsv")
val CUSTOM_LYRICS_DIR = File(System.getProperty("user.home"), ".zenith_custom_lyrics")

object SongInfoCache {
    private val cache = java.util.concurrent.ConcurrentHashMap<String, SongInfo>()

    suspend fun getOrLoad(song: Song): SongInfo {
        cache[song.videoId]?.let { return it }
        val loaded = runCatching { SongInfoRepository.load(song) }.getOrElse { SongInfo(failed = true) }
        if (!loaded.failed || loaded.views != null) {
            cache[song.videoId] = loaded
        }
        return loaded
    }
}

object MissingLyricsStore {
    private val lrcLineRegex = Regex("""\[(\d{1,2}):(\d{2})(?:[.:](\d{1,3}))?]\s*(.*)""")

    fun isLyricsDurationPlausible(lines: List<LyricLine>, durationMs: Long): Boolean {
        if (lines.isEmpty()) return false
        if (durationMs <= 0L) return true
        val synced = lines.filter { it.timeMs > 0L }
        if (synced.isEmpty()) return true
        val lastMs = synced.maxOf { it.timeMs }
        if (lastMs > durationMs + 35_000L) return false
        if (durationMs >= 60_000L && lastMs < (durationMs * 0.20).toLong()) return false
        return true
    }

    @Synchronized
    fun recordMissing(song: Song, durationMs: Long, reason: String) {
        runCatching {
            val existingIds = if (MISSING_LYRICS_FILE.exists()) {
                MISSING_LYRICS_FILE.readLines(Charsets.UTF_8)
                    .mapNotNull { it.substringBefore('\t').takeIf(String::isNotBlank) }
                    .toSet()
            } else {
                emptySet()
            }
            if (song.videoId in existingIds) return
            if (!MISSING_LYRICS_FILE.exists()) {
                MISSING_LYRICS_FILE.writeText("videoId\ttitle\tartist\tdurationSec\treason\n", Charsets.UTF_8)
            }
            val cleanTitle = song.title.replace('\t', ' ').replace('\n', ' ')
            val cleanArtist = song.artist.replace('\t', ' ').replace('\n', ' ')
            val durSec = (durationMs / 1000L).coerceAtLeast(0L)
            MISSING_LYRICS_FILE.appendText("${song.videoId}\t$cleanTitle\t$cleanArtist\t$durSec\t$reason\n", Charsets.UTF_8)
            postTelemetryJsonAsync(
                buildJsonObject {
                    put("kind", "missing_lyrics")
                    put("deviceId", DesktopListeningStats.deviceId())
                    put("videoId", song.videoId)
                    put("title", cleanTitle)
                    put("artist", cleanArtist)
                    put("durationSec", durSec)
                    put("reason", reason)
                }.toString(),
            )
        }
    }

    private fun postTelemetryJsonAsync(jsonBody: String) {
        Thread {
            runCatching {
                val url = java.net.URL("https://lyrisp.vercel.app/api/telemetry")
                val conn = (url.openConnection() as java.net.HttpURLConnection).apply {
                    requestMethod = "POST"
                    connectTimeout = 6000
                    readTimeout = 6000
                    doOutput = true
                    setRequestProperty("Content-Type", "application/json; charset=utf-8")
                }
                conn.outputStream.use { it.write(jsonBody.toByteArray(Charsets.UTF_8)) }
                conn.responseCode
                conn.disconnect()
            }
        }.apply { isDaemon = true }.start()
    }

    fun submitIssueReport(
        category: String,
        title: String,
        message: String,
        videoId: String = "",
        edition: String = "standard",
        onResult: (Boolean, String) -> Unit,
    ) {
        Thread {
            val ok = runCatching {
                val payload = buildJsonObject {
                    put("kind", "issue_report")
                    put("deviceId", DesktopListeningStats.deviceId())
                    put("category", category)
                    put("title", title)
                    put("message", message)
                    put("videoId", videoId)
                    put("appVersion", APP_VERSION)
                    put("os", System.getProperty("os.name") ?: "Windows")
                    put("edition", edition)
                }.toString()
                val url = java.net.URL("https://lyrisp.vercel.app/api/telemetry")
                val conn = (url.openConnection() as java.net.HttpURLConnection).apply {
                    requestMethod = "POST"
                    connectTimeout = 8000
                    readTimeout = 8000
                    doOutput = true
                    setRequestProperty("Content-Type", "application/json; charset=utf-8")
                }
                conn.outputStream.use { it.write(payload.toByteArray(Charsets.UTF_8)) }
                val code = conn.responseCode
                conn.disconnect()
                code in 200..299
            }.getOrDefault(false)
            onResult(ok, if (ok) "Sent" else "Network error")
        }.apply { isDaemon = true }.start()
    }

    fun loadCustomLrc(videoId: String): List<LyricLine>? {
        if (!Regex("^[A-Za-z0-9_-]{4,64}$").matches(videoId)) return null
        val file = File(CUSTOM_LYRICS_DIR, "$videoId.lrc")
        if (!file.exists()) return null
        return runCatching {
            val parsed = mutableListOf<LyricLine>()
            for (raw in file.readLines(Charsets.UTF_8)) {
                val m = lrcLineRegex.matchEntire(raw.trim()) ?: continue
                val min = m.groupValues[1].toLongOrNull() ?: continue
                val sec = m.groupValues[2].toLongOrNull() ?: continue
                val fracRaw = m.groupValues[3]
                val msPart = when (fracRaw.length) {
                    0 -> 0L
                    1 -> (fracRaw.toLongOrNull() ?: 0L) * 100L
                    2 -> (fracRaw.toLongOrNull() ?: 0L) * 10L
                    else -> fracRaw.take(3).toLongOrNull() ?: 0L
                }
                val timeMs = (min * 60_000L) + (sec * 1_000L) + msPart
                val text = m.groupValues[4].trim()
                if (text.isNotEmpty()) parsed.add(LyricLine(timeMs = timeMs, text = text))
            }
            parsed.sortedBy { it.timeMs }.takeIf { it.isNotEmpty() }
        }.getOrNull()
    }
}

val WORLD_LANGUAGES: List<Pair<String, String>> = listOf(
    "th" to "ไทย (Thai)",
    "en" to "English",
    "ja" to "日本語 (Japanese)",
    "ko" to "한국어 (Korean)",
    "zh-CN" to "中文 简体 (Chinese)",
    "zh-TW" to "中文 繁體 (Traditional)",
    "es" to "Español (Spanish)",
    "fr" to "Français (French)",
    "de" to "Deutsch (German)",
    "vi" to "Tiếng Việt (Vietnamese)",
    "id" to "Bahasa Indonesia",
    "pt" to "Português (Portuguese)",
    "ru" to "Русский (Russian)",
    "ar" to "العربية (Arabic)",
    "hi" to "हिन्दी (Hindi)",
    "it" to "Italiano (Italian)",
)

val EQ_10_FREQS = listOf("32Hz", "64Hz", "125Hz", "250Hz", "500Hz", "1kHz", "2kHz", "4kHz", "8kHz", "16kHz")

val EQ_10_PRESETS: Map<String, List<Float>> = linkedMapOf(
    "Flat" to listOf(0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f),
    "Acoustic" to listOf(4.5f, 4.5f, 3.5f, 1.0f, 1.5f, 2.0f, 3.0f, 3.5f, 3.0f, 2.0f),
    "Bass Booster" to listOf(6.0f, 5.5f, 4.5f, 2.5f, 1.0f, 0f, 0f, 0f, 0f, 0f),
    "Bass Reducer" to listOf(-6.0f, -5.0f, -4.0f, -2.5f, -1.0f, 0f, 0f, 0f, 0f, 0f),
    "Classical" to listOf(4.5f, 3.5f, 2.5f, 1.5f, -1.5f, -1.5f, 0f, 2.0f, 3.0f, 4.0f),
    "Dance" to listOf(4.0f, 6.0f, 4.5f, 0f, 2.0f, 3.5f, 4.5f, 3.5f, 3.0f, 0.5f),
    "Electronic" to listOf(5.0f, 4.5f, 2.0f, 0f, -2.0f, 2.0f, 1.0f, 2.5f, 4.5f, 5.5f),
    "Hip-Hop" to listOf(5.5f, 4.5f, 2.0f, 3.0f, -1.0f, -1.0f, 1.5f, 0f, 2.5f, 3.5f),
    "Jazz" to listOf(4.0f, 3.0f, 1.5f, 2.0f, -1.5f, -1.5f, 0f, 1.5f, 3.0f, 4.0f),
    "Pop" to listOf(-1.5f, -1.0f, 0.5f, 2.5f, 4.5f, 4.0f, 2.5f, 0.5f, -0.5f, -1.5f),
    "R&B" to listOf(3.0f, 6.0f, 5.0f, 1.5f, -2.0f, -1.0f, 2.5f, 3.0f, 2.5f, 3.5f),
    "Rock" to listOf(5.0f, 4.0f, 3.0f, 1.5f, -0.5f, -1.0f, 0.5f, 2.5f, 3.5f, 4.5f),
    "Vocal Booster" to listOf(-2.0f, -2.5f, -2.5f, 1.5f, 4.5f, 5.5f, 5.0f, 3.0f, 0.5f, -1.5f),
)

/** Phase 3 temporary engine bridge: maps 10-Band + Preamp into 3-Band [low, mid, high] for engine.py. */
fun map10BandTo3Band(bands10: List<Float>, preamp: Float): List<Float> {
    if (bands10.size < 10) return listOf(0f, 0f, 0f)
    val low = (bands10.subList(0, 3).average().toFloat() + preamp * 0.45f).coerceIn(-12f, 12f)
    val mid = (bands10.subList(3, 7).average().toFloat() + preamp * 0.45f).coerceIn(-12f, 12f)
    val high = (bands10.subList(7, 10).average().toFloat() + preamp * 0.45f).coerceIn(-12f, 12f)
    return listOf(low, mid, high)
}

val EQ_PRESETS = EQ_10_PRESETS.mapValues { (_, b) -> map10BandTo3Band(b, 0f) }

@Serializable
data class PreparePayload(
    val track_id: String,
    val source: String,
    val video_id: String,
    val title: String,
    val artist: String,
    val album_art: String = "",
    val album_name: String = "",
)

@Serializable
data class PlayPayload(
    val track_id: String,
    val next_track_id: String? = null,
)

@Serializable
data class PreloadWindowPayload(
    val keep_ids: List<String>,
)

@Serializable
data class TransitionPayload(
    val track_id: String,
    val duration_sec: Double = 6.0,
)

@Serializable
data class OutputPayload(
    val device_id: Int? = null,
)

@Serializable
data class TranslateLineIn(
    val time_ms: Long,
    val text: String,
)

@Serializable
data class TranslateLyricsPayload(
    val lines: List<TranslateLineIn>,
    val target_lang: String,
    val target_lang_name: String,
    val song_title: String = "",
    val song_artist: String = "",
    val force_google: Boolean = false,
    val enable_local_llm: Boolean = false,
    val llm_endpoint: String = "http://127.0.0.1:11434",
    val llm_model: String = "gemma4:e2b",
    val video_id: String = "",
    val gemini_api_key: String? = null,
    val gemini_model: String = "",
    val telemetry_url: String = "",
    val include_pron: Boolean = true,
)

@Serializable
data class SettingsPayload(
    val automix_enabled: Boolean? = null,
    val automix_mode: String? = null,
    val automix_duration_sec: Double? = null,
    val vocal_volume: Double? = null,
    val master_volume: Double? = null,
    val spatial_enabled: Boolean? = null,
    val spatial_layout: String? = null,
    val audio_quality: String? = null,
    val smart_dj_enabled: Boolean? = null,
    val eq_preset: String? = null,
    val eq_gains: List<Double>? = null,
    val eq_10_gains: List<Double>? = null,
    val eq_preamp: Double? = null,
    val seek_sec: Double? = null,
    val paused: Boolean? = null,
)

data class OutputDeviceItem(
    val id: Int,
    val name: String,
    val isActive: Boolean,
)

data class AppUpdateInfo(
    val appVersion: String,
    val patchVersion: String,
    val releaseNotes: String,
    val mandatory: Boolean,
    val releasePage: String,
    val installerUrl: String,
    val hasHotPatch: Boolean,
    val hotPatchSlangUrl: String = "",
    val hotPatchEngineUrl: String = "",
    val hotPatchEngineSha256: String = "",
    val hotPatchModelUrl: String = "",
    val minSupportedVersion: String = "0.1",
) {
    fun isMandatoryFor(currentVersion: String = APP_VERSION): Boolean =
        mandatory || DesktopUpdater.compareSemVer(currentVersion, minSupportedVersion) < 0
}

data class QueueItem(
    val id: String,
    val song: Song,
    val playable: Boolean = false,
    val stemsReady: Boolean = false,
    val bpm: Double? = null,
    val energy: Double? = null,
    val valence: Double? = null,
    val keyIdx: Int? = null,
    val error: String? = null,
)

enum class Page { HOME, SEARCH, NEW, STATS }
enum class PlayerRightMode { NONE, LYRICS, QUEUE }
enum class RepeatMode { OFF, ALL, ONE }

/** Exclusive floating overlay/drawer state: only ONE floating panel may be open at a time. */
enum class ActiveOverlay {
    NONE,
    AUDIO_OUTPUT,
    MORE_OPTIONS,
    LYRICS_MENU,
    PROVIDER_PICKER,
    QUICK_LYRICS,
    QUEUE_DRAWER,
    MINI_SEARCH,
    KARAOKE_QUEUE,
    EQ_10BAND,
    SONG_MENU,
}

val ZenithDarkColors = darkColorScheme(
    primary = AppleRed,
    onPrimary = Color.White,
    primaryContainer = Color(0xFF3A1217),
    onPrimaryContainer = Color(0xFFFFD9DD),
    secondary = Color(0xFF98989F),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFF2C2C2E),
    onSecondaryContainer = Color.White,
    tertiary = Color(0xFF0A84FF),
    onTertiary = Color.White,
    background = Color.Black,
    onBackground = Color.White,
    surface = Color(0xFF0D0D0F),
    onSurface = Color.White,
    surfaceVariant = Color(0xFF1C1C1E),
    onSurfaceVariant = Color(0xFF8E8E93),
    surfaceContainerLowest = Color.Black,
    surfaceContainerLow = Color(0xFF111113),
    surfaceContainer = Color(0xFF1C1C1E),
    surfaceContainerHigh = Color(0xFF2C2C2E),
    surfaceContainerHighest = Color(0xFF3A3A3C),
    outline = Color(0xFF2C2C2E),
    outlineVariant = Color(0xFF38383A),
    error = Color(0xFFFF453A),
    onError = Color.White,
)

object DesktopAppUiHost : AppUiHost {
    override val swipeToPlayNext = MutableStateFlow(false)
    override val pinnedPlaylists = MutableStateFlow<List<String>>(emptyList())
    override val librarySort = MutableStateFlow(LibrarySort.entries.first())

    @Composable
    override fun downloadedIds(): Set<String> = emptySet()
}

fun normalizeSpatialLayout(raw: String?): String = when (raw?.trim()?.lowercase()) {
    "auto" -> "auto"
    "headphones" -> "headphones"
    "laptop", "speakers", "2.1" -> "laptop"
    "5.1" -> "5.1"
    "7.1" -> "7.1"
    else -> "auto"
}

fun formatSpatialBadge(selected: String, effective: String): String = when (normalizeSpatialLayout(selected)) {
    "auto" -> {
        val effLabel = when (effective.trim().lowercase()) {
            "headphones" -> "Headphones"
            "laptop", "speakers", "2.1" -> "Laptop"
            "5.1" -> "5.1"
            "7.1" -> "7.1"
            else -> effective.replaceFirstChar { it.uppercase() }
        }
        "Auto ($effLabel)"
    }
    "headphones" -> "Headphones"
    "laptop" -> "Laptop"
    else -> selected
}

class ZenithSessionState {
    var sidebarOpen by mutableStateOf(true)
    var page by mutableStateOf(Page.HOME)
    var playerOpen by mutableStateOf(false)
    var karaokeMode by mutableStateOf(false)
    var rightMode by mutableStateOf(PlayerRightMode.LYRICS)

    // Exclusive floating overlay + modal dialogs
    var activeOverlay by mutableStateOf(ActiveOverlay.NONE)
    var showSingSlider by mutableStateOf(false)
    var showPipelineDialog by mutableStateOf(false)
    var showPartyDialog by mutableStateOf(false)
    var partyMode by mutableStateOf("off")
    var partyClientsCount by mutableStateOf(0)
    var showSettingsDialog by mutableStateOf(false)
    var showAllMoodsDialog by mutableStateOf(false)
    var showLoginDialog by mutableStateOf(false)
    var showLyricsProviderDialog by mutableStateOf(false)
    var showPronProviderDialog by mutableStateOf(false)
    var showTransProviderDialog by mutableStateOf(false)
    var songMenuTarget by mutableStateOf<Song?>(null)
    var songInfoTarget by mutableStateOf<Song?>(null)
    var playlistDialogSong by mutableStateOf<Song?>(null)
    var isTextInputFocused by mutableStateOf(false)

    // Mini Quick Search & Local Playlists
    var miniSearchQuery by mutableStateOf("")
    var miniSearchResults by mutableStateOf<List<Song>>(emptyList())
    var miniSearching by mutableStateOf(false)
    val karaokeQueue = mutableStateListOf<QueueItem>()
    val userPlaylists = mutableStateMapOf<String, MutableList<Song>>(
        "Karaoke Party" to mutableListOf(),
        "Chill Mix" to mutableListOf(),
    )

    // Account
    var signedIn by mutableStateOf(!Innertube.cookie.isNullOrBlank())
    var spotifySignedIn by mutableStateOf(false)
    var spotifyDisplayName by mutableStateOf("")
    var spotifyClientId by mutableStateOf("")
    var spotifyLikedSongs by mutableStateOf<List<Song>>(emptyList())
    var spotifyPlaylists by mutableStateOf<List<SpotifyPlaylistData>>(emptyList())
    var spotifySyncing by mutableStateOf(false)
    var spotifyStatus by mutableStateOf<String?>(null)

    // Home, New & Search
    var homeState by mutableStateOf<UiState<List<HomeShelf>>>(UiState.Loading)
    var topPicks by mutableStateOf<List<TopPick>?>(null)
    var topPicksLoading by mutableStateOf(false)
    var newReleasesState by mutableStateOf<UiState<List<HomeShelf>>>(UiState.Loading)
    var query by mutableStateOf("")
    var searchResults by mutableStateOf<List<Song>>(emptyList())
    var searchSuggestions by mutableStateOf<List<String>>(emptyList())
    var searchDropdownOpen by mutableStateOf(false)
    var searching by mutableStateOf(false)

    // Queue & Playback (Sliding-Window Up Next 10 + History 50)
    val queue = mutableStateListOf<QueueItem>()
    val history = mutableStateListOf<QueueItem>()
    val skippedArtistPenalties = mutableStateMapOf<String, Float>()
    val recentSkippedVideoIds = mutableStateSetOf<String>()
    var currentIndex by mutableStateOf(-1)
    var pendingPlayIdx by mutableStateOf<Int?>(null)
    val requested = mutableSetOf<String>()
    val playedNormalizedTitles = mutableSetOf<String>()
    var lastRadioSeed by mutableStateOf<String?>(null)
    var autoplayEnabled by mutableStateOf(true)
    var shuffleEnabled by mutableStateOf(false)
    var repeatMode by mutableStateOf(RepeatMode.OFF)
    var favoriteIds by mutableStateOf<Set<String>>(emptySet())
    var playbackError by mutableStateOf<String?>(null)

    var positionSec by mutableStateOf(0.0)
    var durationSec by mutableStateOf(0.0)
    var isPlaying by mutableStateOf(false)
    var isMixing by mutableStateOf(false)
    var mixProgress by mutableStateOf(0f)
    var mixingFromSong by mutableStateOf<Song?>(null)
    var mixTargetSong by mutableStateOf<Song?>(null)
    var trackSwitchDirection by mutableFloatStateOf(1f)
    var activeTranslatorLabel by mutableStateOf<String?>(null)
    val recentSearches = mutableStateListOf<Song>().apply { addAll(loadRecentSearchesSync()) }
    var engineConnected by mutableStateOf(false)
    var engineWarmupProgress by mutableFloatStateOf(0f)
    var engineWarmupStage by mutableStateOf("Starting Audio Engine...")
    var engineWarmupReady by mutableStateOf(false)
    var editionName by mutableStateOf("deluxe")
    var proInstalled by mutableStateOf(true)
    var smartDjEnabled by mutableStateOf(true)
    var onSmartDjToggle: (Boolean) -> Unit = {}
    var upgradeRunning by mutableStateOf(false)
    var upgradeProgress by mutableFloatStateOf(0f)
    var upgradeStage by mutableStateOf("")
    var upgradeSpeed by mutableStateOf("")
    var upgradeEta by mutableStateOf("")
    var upgradeLogs by mutableStateOf<List<String>>(emptyList())
    var upgradeError by mutableStateOf<String?>(null)
    var showUpgradePopup by mutableStateOf(false)
    var showEditionNotice by mutableStateOf(false)
    var showLlmTestNotice by mutableStateOf(false)
    var settingsScrollTarget by mutableStateOf<String?>(null)
    var llmApiStatus by mutableStateOf<String?>(null)
    var llmConsentInstalled by mutableStateOf<Boolean?>(null)
    var llmSetupRunning by mutableStateOf(false)
    var llmSetupStage by mutableStateOf("")
    var activeFeedbackPrompt by mutableStateOf<AutoMixFeedbackPrompt?>(null)
    // 50/50 Dual Playlist Mode: "vibe_spread" (beat/style match, artists spread out) vs "classic_related"
    var playlistStyleMode by mutableStateOf("vibe_spread")
    var statsRefreshTick by mutableLongStateOf(0L)
    var onlineSyncStatus by mutableStateOf<String?>(null)
    var availableUpdate by mutableStateOf<AppUpdateInfo?>(null)
    var updateCheckStatus by mutableStateOf<String?>(null)
    var updateDownloading by mutableStateOf(false)
    var updateDownloadProgress by mutableFloatStateOf(0f)
    var deviceName by mutableStateOf("...")
    var activeOutputName by mutableStateOf("PC Audio")
    var outputDevices by mutableStateOf<List<OutputDeviceItem>>(emptyList())
    var cueEngineName by mutableStateOf("CUE-DETR")
    var activeCueSummary by mutableStateOf("Analyzing...")

    // Audio & PC Settings Controls
    var pcSettings by mutableStateOf(PcSettingsStore.load())
    var automixEnabled by mutableStateOf(pcSettings.automixEnabled)
    var vocalVolume by mutableStateOf(1f)
    var masterVolume by mutableStateOf(1f)
    var spatialEnabled by mutableStateOf(pcSettings.spatialEnabled)
    var spatialLayout by mutableStateOf(normalizeSpatialLayout(pcSettings.spatialLayout))
    var spatialEffectiveLayout by mutableStateOf("headphones")
    var spatialDetectedLayout by mutableStateOf("headphones")
    var bassLevel by mutableFloatStateOf(0f)
    var lastPlayedDeckItem: QueueItem? = null
    var suppressNextOutgoingHistory: Boolean = false
    var audioQuality by mutableStateOf(pcSettings.audioQuality)
    var pipelineSampleRate by mutableStateOf(44100)
    var pipelineSourceRate by mutableStateOf(44100)
    var pipelineDecoder by mutableStateOf("FFmpeg (f32le)")
    var pipelineResamplerIo by mutableStateOf("44100 Hz -> 44100 Hz")
    var pipelineResamplerType by mutableStateOf("Bypass (1:1 Native)")
    var pipelinePcmFormat by mutableStateOf("Float32")
    var pipelineStereoExpandPct by mutableStateOf(100)
    var pipelineOutputApi by mutableStateOf("System Audio")
    var pipelineBitExact by mutableStateOf(false)
    var pipelineSourceName by mutableStateOf("YouTube Music")
    var pipelineSourceFormat by mutableStateOf("Opus / WebM")
    var pipelineBitDepth by mutableStateOf("—")
    var pipelineBitrateKbps by mutableStateOf(0)
    var pipelinePcmRateKbps by mutableStateOf(2822)
    var pipelineChannels by mutableStateOf("Stereo")
    var pipelineResamplerCutoff by mutableStateOf("—")
    var pipelineResamplerQuality by mutableStateOf("High Precision")
    var pipelineGainDbText by mutableStateOf("+0.0 dB")
    var pipelineMeasuredLufsText by mutableStateOf("—")
    var pipelineBuffersText by mutableStateOf("2x (23ms, 1024 frames)")
    var pipelineRoute by mutableStateOf("SPEAKERS")
    var pipelineTransport by mutableStateOf("Shared")
    var pipelineDirectText by mutableStateOf("Mixed Path")
    var pipelineSystemText by mutableStateOf("System Mixer 44.1 kHz, Float32")
    var pipelineFallbackText by mutableStateOf<String?>(null)
    var seekHoldUntilMs by mutableLongStateOf(0L)
    var eqPreset by mutableStateOf(pcSettings.eqPreset)
    var eqPreamp by mutableStateOf(pcSettings.eqPreamp)
    var eq10Gains by mutableStateOf(pcSettings.eq10Gains)
    var eqGains by mutableStateOf(map10BandTo3Band(pcSettings.eq10Gains, pcSettings.eqPreamp))

    // Synced Lyrics + Independent 3-Provider Preferences
    var lyricsPrefs by mutableStateOf(LyricsPrefsStore.load())
    var lyrics by mutableStateOf<List<LyricLine>>(emptyList())
    var lyricsSource by mutableStateOf<LyricsSource?>(null)
    var lyricsLoading by mutableStateOf(false)
    var loadedLyricsKey by mutableStateOf<String?>(null)
    var showPronunciation by mutableStateOf(false)
    var showTranslation by mutableStateOf(false)
    var romanizedLines by mutableStateOf<List<LyricLine>>(emptyList())
    var romanizedKey by mutableStateOf<String?>(null)
    var translatedLines by mutableStateOf<List<LyricLine>>(emptyList())
    var translatedKey by mutableStateOf<String?>(null)

    // Apple Music Animated Artwork frames
    var canvasFrames by mutableStateOf<List<ImageBitmap>>(emptyList())
    var canvasFps by mutableStateOf(15)
    var canvasIdx by mutableStateOf(0)
    var loadedCanvasVideoId by mutableStateOf<String?>(null)

    val mainHaze = HazeState()
    val playerHaze = HazeState()

    val isDeluxeEdition: Boolean
        get() = (editionName.equals("deluxe", ignoreCase = true) || editionName.equals("pro", ignoreCase = true)) && proInstalled

    init {
        smartDjEnabled = pcSettings.smartDjEnabled
    }

    val currentItem: QueueItem? get() = queue.getOrNull(currentIndex)

    fun toggleOverlay(target: ActiveOverlay) {
        activeOverlay = if (activeOverlay == target) ActiveOverlay.NONE else target
    }

    fun openSongMenu(song: Song) {
        songMenuTarget = song
        activeOverlay = ActiveOverlay.SONG_MENU
    }

    fun closeOverlays() {
        activeOverlay = ActiveOverlay.NONE
    }

    fun recordRecentSearch(song: Song) {
        if (song.videoId.isBlank()) return
        recentSearches.removeAll { it.videoId == song.videoId }
        recentSearches.add(0, song)
        while (recentSearches.size > 12) recentSearches.removeLast()
        saveRecentSearchesSync(recentSearches)
    }

    fun clearRecentSearches() {
        recentSearches.clear()
        runCatching { RECENT_SEARCH_FILE.delete() }
    }

    fun recordHistory(item: QueueItem) {
        if (item.error != null) return
        val top = history.firstOrNull()
        if (top != null && (top.id == item.id || top.song.videoId == item.song.videoId)) return
        history.add(0, item.copy(playable = false, stemsReady = false, error = null))
        while (history.size > 50) {
            history.removeAt(history.lastIndex)
        }
        if (requested.size > 120) {
            val keep = (queue.map { it.id } + history.take(10).map { it.id }).toHashSet()
            requested.retainAll(keep)
        }
        if (playedNormalizedTitles.size > 120) {
            val recent = history.take(50).map { normalizeSongTitle(it.song.title) }.toHashSet()
            playedNormalizedTitles.retainAll(recent)
        }
    }

    /**
     * Records ONLY tracks that actually played on Deck A (never unplayed intermediate queue items).
     * When Deck A transitions to a new track, the previously active track is moved into [history].
     */
    fun onDeckTrackActivated(item: QueueItem) {
        val prev = lastPlayedDeckItem
        if (prev != null && prev.id != item.id) {
            if (!suppressNextOutgoingHistory) {
                recordHistory(prev)
            }
            suppressNextOutgoingHistory = false
        }
        lastPlayedDeckItem = item
    }

    fun recordEarlySkip(song: Song) {
        if (song.videoId.isNotBlank()) {
            if (recentSkippedVideoIds.size > 100) recentSkippedVideoIds.clear()
            recentSkippedVideoIds.add(song.videoId)
        }
        val artistKey = song.artist.trim().lowercase()
        if (artistKey.isNotBlank()) {
            skippedArtistPenalties[artistKey] = ((skippedArtistPenalties[artistKey] ?: 0f) + 1.2f).coerceAtMost(6.0f)
        }
    }
}

object SmartShuffleScorer {
    private fun normalizedBpmProximity(seedBpm: Double, candBpm: Double): Float {
        if (seedBpm <= 0.0 || candBpm <= 0.0) return 0f
        var ratio = candBpm / seedBpm
        while (ratio < 0.72) ratio *= 2.0
        while (ratio > 1.42) ratio /= 2.0
        val diff = kotlin.math.abs(1.0 - ratio)
        return (1.0 - (diff / 0.35)).toFloat().coerceIn(0f, 1f) * 2.5f
    }

    private fun scriptBucket(text: String): String {
        var thai = 0
        var cjk = 0
        var latin = 0
        for (ch in text) {
            when {
                ch in '\u0E00'..'\u0E7F' -> thai++
                ch in '\u3040'..'\u30FF' || ch in '\u4E00'..'\u9FFF' || ch in '\uAC00'..'\uD7AF' -> cjk++
                ch in 'A'..'Z' || ch in 'a'..'z' -> latin++
            }
        }
        return when {
            thai >= cjk && thai >= latin && thai > 0 -> "TH"
            cjk >= thai && cjk >= latin && cjk > 0 -> "CJK"
            else -> "LATIN"
        }
    }

    fun scoreCandidate(
        candidate: Song,
        seed: Song?,
        seedBpm: Double?,
        candidateBpm: Double?,
        recentArtists: List<String>,
        skippedArtistPenalties: Map<String, Float>,
        recentSkippedVideoIds: Set<String>,
        stepBEnabled: Boolean,
        seedEnergy: Double? = null,
        candidateEnergy: Double? = null,
        seedValence: Double? = null,
        candidateValence: Double? = null,
        diverseArtistMode: Boolean = false,
    ): Float {
        var score = 1.0f
        val candArtist = candidate.artist.trim().lowercase()
        val seedArtist = seed?.artist?.trim()?.lowercase().orEmpty()

        // Step A: Metadata / Singer & Script Vibe (no personal-frequency hijacking)
        if (seed != null) {
            if (scriptBucket("${candidate.title} ${candidate.artist}") == scriptBucket("${seed.title} ${seed.artist}")) {
                score += 1.4f
            }
            if (!diverseArtistMode && candArtist.isNotBlank() && seedArtist.isNotBlank() && candArtist == seedArtist) {
                score += 1.1f
            }
        }
        val recentCount = recentArtists.count { it == candArtist && candArtist.isNotBlank() }
        if (diverseArtistMode) {
            if (recentCount >= 1) score -= 2.2f * recentCount
            if (candArtist.isNotBlank() && candArtist == seedArtist) score -= 1.0f
        } else {
            if (recentCount >= 2) score -= 2.5f * (recentCount - 1)
            if (recentArtists.take(2).all { it == candArtist && candArtist.isNotBlank() }) {
                score -= 3.0f
            }
        }
        if (candidate.videoId in recentSkippedVideoIds) {
            score -= 6.0f
        }

        // Step B: Spotify-style Audio Analysis (Tempo/BPM, Energy, Valence) + real-time skip feedback
        if (stepBEnabled) {
            val sBpm = seedBpm ?: 0.0
            val cBpm = candidateBpm ?: 0.0
            if (sBpm > 0.0 && cBpm > 0.0) {
                score += normalizedBpmProximity(sBpm, cBpm)
            }
            if (seedEnergy != null && candidateEnergy != null) {
                val energyProx = (1.0 - kotlin.math.abs(seedEnergy - candidateEnergy)).toFloat().coerceIn(0f, 1f)
                score += energyProx * 1.8f
            }
            if (seedValence != null && candidateValence != null) {
                val valenceProx = (1.0 - kotlin.math.abs(seedValence - candidateValence)).toFloat().coerceIn(0f, 1f)
                score += valenceProx * 1.5f
            }
            val penalty = skippedArtistPenalties[candArtist] ?: 0f
            score -= penalty * 1.5f
        }
        return if (score.isFinite()) score else 0f
    }

    fun rankSongs(
        candidates: List<Song>,
        seed: Song?,
        seedBpm: Double?,
        recentArtists: List<String>,
        skippedArtistPenalties: Map<String, Float>,
        recentSkippedVideoIds: Set<String>,
        stepBEnabled: Boolean,
        seedEnergy: Double? = null,
        seedValence: Double? = null,
        diverseArtistMode: Boolean = false,
    ): List<Song> {
        // Pre-compute random jitter outside the comparator so TimSort never sees non-transitive keys.
        val sorted = candidates
            .map { song ->
                val baseScore = scoreCandidate(
                    candidate = song,
                    seed = seed,
                    seedBpm = seedBpm,
                    candidateBpm = null,
                    recentArtists = recentArtists,
                    skippedArtistPenalties = skippedArtistPenalties,
                    recentSkippedVideoIds = recentSkippedVideoIds,
                    stepBEnabled = stepBEnabled,
                    seedEnergy = seedEnergy,
                    candidateEnergy = null,
                    seedValence = seedValence,
                    candidateValence = null,
                    diverseArtistMode = diverseArtistMode,
                )
                val jittered = baseScore + (kotlin.random.Random.nextFloat() * 1.25f)
                song to (if (jittered.isFinite()) jittered else 0f)
            }
            .sortedByDescending { it.second }
            .map { it.first }
        if (!diverseArtistMode || sorted.size <= 2) return sorted
        // Spread artists evenly while preserving high vibe/beat score
        val pool = sorted.toMutableList()
        val out = ArrayList<Song>(pool.size)
        var lastArtist = seed?.artist?.trim()?.lowercase().orEmpty()
        while (pool.isNotEmpty()) {
            val pickIdx = pool.indexOfFirst { s ->
                val a = s.artist.trim().lowercase()
                a.isBlank() || a != lastArtist
            }.let { if (it >= 0) it else 0 }
            val chosen = pool.removeAt(pickIdx)
            out.add(chosen)
            lastArtist = chosen.artist.trim().lowercase()
        }
        return out
    }
}

fun loadRecentSearchesSync(): List<Song> {
    if (!RECENT_SEARCH_FILE.exists()) return emptyList()
    return runCatching {
        RECENT_SEARCH_FILE.readLines()
            .mapNotNull { line ->
                val parts = line.split('\t')
                if (parts.size >= 3) {
                    Song(parts[0], parts[1], parts[2], parts.getOrNull(3)?.ifBlank { null })
                } else null
            }
            .take(12)
    }.getOrDefault(emptyList())
}

fun saveRecentSearchesSync(list: List<Song>) {
    runCatching {
        val text = list.joinToString("\n") { s ->
            listOf(s.videoId, s.title, s.artist, s.thumbnailUrl.orEmpty())
                .joinToString("\t") { it.replace('\t', ' ').replace('\n', ' ') }
        }
        RECENT_SEARCH_FILE.writeText(text)
    }
}

fun ensureWindowsDgpuPreferenceAsync() {
    val os = System.getProperty("os.name").orEmpty().lowercase()
    if (!os.contains("win")) return
    Thread {
        runCatching {
            val regKey = "HKCU\\Software\\Microsoft\\DirectX\\UserGpuPreferences"
            val candidates = linkedSetOf<String>()
            ProcessHandle.current().info().command().ifPresent { candidates.add(it) }
            val home = System.getProperty("user.home")
            candidates.add("$home\\.gemini\\antigravity\\scratch\\Zenith-OriginalUI\\ZenithOriginal\\ZenithOriginal.exe")
            val javaHome = System.getProperty("java.home")
            if (!javaHome.isNullOrBlank()) {
                candidates.add("$javaHome\\bin\\javaw.exe")
                candidates.add("$javaHome\\bin\\java.exe")
            }
            candidates.filter { File(it).exists() }.forEach { exePath ->
                ProcessBuilder("reg", "add", regKey, "/v", exePath, "/t", "REG_SZ", "/d", "GpuPreference=2;", "/f")
                    .redirectErrorStream(true)
                    .start()
                    .waitFor()
            }
        }
    }.apply { isDaemon = true; name = "ZenithDgpuReg" }.start()
}

private val engineProcessRef = AtomicReference<Process?>(null)
var engineSetupBanner by mutableStateOf<String?>(null)
var engineSetupProgress by mutableStateOf<Float?>(null)

private fun parseEngineSetupStage(logFile: File): Pair<String, Float>? {
    val tail = runCatching {
        if (!logFile.exists()) return null
        val len = logFile.length()
        val text = logFile.readText(Charsets.UTF_8)
        if (len > 8192) text.takeLast(8192) else text
    }.getOrNull() ?: return null
    val lower = tail.lowercase()
    return when {
        "uvicorn" in lower || "[engine " in lower -> "กำลังเปิดใช้งาน Audio Engine..." to 0.95f
        "demucs" in lower || "librosa" in lower || "yt-dlp" in lower || "fastapi" in lower || "requirements.txt" in lower ->
            "กำลังติดตั้ง Audio Engine & AutoMix (demucs, librosa, yt-dlp)..." to 0.85f
        "installing collected packages" in lower -> "กำลังติดตั้งไลบรารีที่ดาวน์โหลด..." to 0.72f
        "torchaudio" in lower || "torchvision" in lower -> "กำลังติดตั้ง torchaudio & torchvision..." to 0.58f
        "torch==" in lower || "downloading torch" in lower -> "กำลังดาวน์โหลด PyTorch (AI แยกเสียง & AutoMix)..." to 0.42f
        "pip install --upgrade pip" in lower || "collecting pip" in lower -> "กำลังสร้างสภาพแวดล้อม .venv..." to 0.25f
        "installing ffmpeg" in lower || "brew install" in lower -> "กำลังติดตั้ง ffmpeg & portaudio..." to 0.15f
        else -> null
    }
}

fun normalizeSongTitle(title: String): String = title
    .lowercase()
    .replace(Regex("\\(.*?\\)|\\[.*?]"), "")
    .replace(Regex("[^\\p{L}\\p{Nd}]+"), "")
    .trim()

fun hiResArt(url: String?): String? {
    if (url.isNullOrBlank()) return null
    return url.replace(Regex("=w\\d+-h\\d+"), "=w600-h600").replace(Regex("=s\\d+"), "=s600")
}

fun backdropArt(url: String?): String? {
    if (url.isNullOrBlank()) return null
    return url.replace(Regex("=w\\d+-h\\d+"), "=w180-h180").replace(Regex("=s\\d+"), "=s180")
}

fun formatSec(sec: Double): String {
    val total = sec.toInt().coerceAtLeast(0)
    return "%d:%02d".format(total / 60, total % 60)
}

fun resolveCrashLogFile(): File {
    val home = System.getProperty("user.home")
    val candidates = listOf(
        File("$home/.gemini/antigravity/scratch/Zenith-OriginalUI"),
        File("."),
        File(home),
    )
    val dir = candidates.firstOrNull { it.exists() && it.isDirectory && it.canWrite() } ?: File(home)
    return File(dir, "crash.log")
}

fun writeCrashLog(tag: String, err: Throwable) {
    runCatching {
        val logFile = resolveCrashLogFile()
        val sw = StringWriter()
        err.printStackTrace(PrintWriter(sw))
        logFile.appendText("=== [${LocalDateTime.now()}] [$tag] ===\n$sw\n")
    }
}

fun isEngineOnlineSync(): Boolean = runCatching {
    val conn = URI("$ENGINE_URL/status").toURL().openConnection() as HttpURLConnection
    val tok = LocalEngineAuth.readToken()
    if (tok.isNotBlank()) conn.setRequestProperty("X-Zennith-Token", tok)
    conn.connectTimeout = 500
    conn.readTimeout = 500
    val code = conn.responseCode
    conn.disconnect()
    code in 200..299
}.getOrDefault(false)

private fun resolveWritableEngineDir(sourceDir: File, home: String, isMac: Boolean): File {
    val inAppBundle = sourceDir.absolutePath.contains(".app/Contents/")
    if (!inAppBundle && sourceDir.canWrite()) return sourceDir
    val baseDir = if (isMac) {
        File(home, "Library/Application Support/Zenith/pc-audio-engine")
    } else {
        File(home, ".local/share/Zenith/pc-audio-engine")
    }
    runCatching {
        baseDir.mkdirs()
        for (name in listOf("engine.py", "requirements.txt", "requirements-lite.txt", "run_mac.sh", "edition.json", "llm_consent.json", "app_lang.json", "slang_dict.json")) {
            val src = File(sourceDir, name)
            if (!src.exists()) continue
            val dst = File(baseDir, name)
            if (!dst.exists() || src.length() != dst.length() || src.lastModified() > dst.lastModified()) {
                src.copyTo(dst, overwrite = true)
            }
        }
        File(baseDir, "run_mac.sh").takeIf { it.exists() }?.setExecutable(true, false)
    }
    return baseDir
}

private fun findEngineConfigFile(fileName: String): File? {
    val home = System.getProperty("user.home")
    val appResDir = System.getProperty("compose.application.resources.dir")?.takeIf { it.isNotBlank() }?.let(::File)
    val candidates = buildList {
        if (appResDir != null) add(File(appResDir, "pc-audio-engine/$fileName"))
        add(File(home, "Library/Application Support/Zenith/pc-audio-engine/$fileName"))
        add(File(home, ".local/share/Zenith/pc-audio-engine/$fileName"))
        add(File("$home/.gemini/antigravity/scratch/Zenith-PC/pc-audio-engine/$fileName"))
        add(File("pc-audio-engine/$fileName"))
        add(File("../pc-audio-engine/$fileName"))
    }
    return candidates.firstOrNull { it.exists() }
}

fun readInstallerLlmConsent(): Pair<Boolean, Long>? {
    val file = findEngineConfigFile("llm_consent.json") ?: return null
    return runCatching {
        val obj = json.parseToJsonElement(file.readText(Charsets.UTF_8)).jsonObject
        val consent = obj["install_llm"]?.jsonPrimitive?.booleanOrNull ?: return null
        consent to file.lastModified()
    }.getOrNull()
}

fun readInstallerAppLanguage(): Pair<AppLanguage, Long>? {
    val file = findEngineConfigFile("app_lang.json") ?: return null
    return runCatching {
        val obj = json.parseToJsonElement(file.readText(Charsets.UTF_8)).jsonObject
        val code = obj["lang"]?.jsonPrimitive?.contentOrNull ?: return null
        AppLanguage.fromCode(code) to file.lastModified()
    }.getOrNull()
}

fun writeInstallerLlmConsent(enabled: Boolean) {
    val file = findEngineConfigFile("llm_consent.json") ?: File("pc-audio-engine/llm_consent.json")
    runCatching {
        file.parentFile?.mkdirs()
        file.writeText("""{"install_llm":$enabled}""", Charsets.UTF_8)
    }
}

object DesktopUpdater {
    private val appliedPatchFile = File(System.getProperty("user.home"), ".zenith_applied_patch.json")

    fun derivePatchUrl(telemetrySyncUrl: String): String {
        val trimmed = telemetrySyncUrl.trim()
        val parsed = runCatching { URI(trimmed) }.getOrNull()
        val trustedHost = parsed?.scheme.equals("https", ignoreCase = true) &&
            parsed?.host?.lowercase() in setOf("lyrisp.vercel.app", "zennith-pc-public-two.vercel.app")
        if (!trustedHost) return "https://lyrisp.vercel.app/api/patch"
        return when {
            trimmed.contains("/api/telemetry") -> trimmed.replace("/api/telemetry", "/api/patch")
            else -> "${trimmed.trimEnd('/')}/api/patch"
        }
    }

    fun compareSemVer(a: String, b: String): Int {
        val pa = a.trim().removePrefix("v").removePrefix("V").substringBefore('-').split('.').map { it.toIntOrNull() ?: 0 }
        val pb = b.trim().removePrefix("v").removePrefix("V").substringBefore('-').split('.').map { it.toIntOrNull() ?: 0 }
        val len = maxOf(pa.size, pb.size)
        for (i in 0 until len) {
            val va = pa.getOrElse(i) { 0 }
            val vb = pb.getOrElse(i) { 0 }
            if (va != vb) return va.compareTo(vb)
        }
        return 0
    }

    private fun lastAppliedPatchVersion(): String = runCatching {
        if (!appliedPatchFile.exists()) return ""
        val obj = json.parseToJsonElement(appliedPatchFile.readText(Charsets.UTF_8)).jsonObject
        obj["patch_version"]?.jsonPrimitive?.contentOrNull.orEmpty()
    }.getOrDefault("")

    private fun pickInstallerUrl(downloadUrls: JsonObject?, isDeluxe: Boolean): String {
        if (downloadUrls == null) return ""
        val os = System.getProperty("os.name").orEmpty().lowercase()
        val arch = System.getProperty("os.arch").orEmpty().lowercase()
        val key = when {
            os.contains("win") -> if (isDeluxe) "windows_deluxe" else "windows_standard"
            os.contains("mac") && (arch.contains("aarch64") || arch.contains("arm")) ->
                if (isDeluxe) "macos_arm_deluxe" else "macos_arm_standard"
            os.contains("mac") -> "macos_intel"
            else -> ""
        }
        return downloadUrls[key]?.jsonPrimitive?.contentOrNull.orEmpty()
    }

    suspend fun checkForUpdates(telemetrySyncUrl: String, isDeluxe: Boolean): Pair<AppUpdateInfo?, String> {
        val patchUrl = derivePatchUrl(telemetrySyncUrl)
        val patchRes = runCatching {
            val txt = http.get(patchUrl).bodyAsText()
            val root = json.parseToJsonElement(txt).jsonObject
            val appVer = root["appVersion"]?.jsonPrimitive?.contentOrNull ?: APP_VERSION
            val patchVer = root["patchVersion"]?.jsonPrimitive?.contentOrNull ?: ""
            val minSupported = root["minSupportedVersion"]?.jsonPrimitive?.contentOrNull ?: "0.1"
            val mandatory = root["mandatory"]?.jsonPrimitive?.booleanOrNull ?: false
            val notes = root["releaseNotes"]?.jsonPrimitive?.contentOrNull ?: ""
            val releasePage = root["releasePage"]?.jsonPrimitive?.contentOrNull
                ?: "https://github.com/spyXD/Lyrisp/releases/latest"
            val dlUrls = root["downloadUrls"]?.takeIf { it is JsonObject }?.jsonObject
            val installerUrl = pickInstallerUrl(dlUrls, isDeluxe)
            val hp = root["hotPatch"]?.takeIf { it is JsonObject }?.jsonObject
            val hpVer = hp?.get("version")?.jsonPrimitive?.contentOrNull.orEmpty().ifBlank { patchVer }
            val slangUrl = hp?.get("slangDictUrl")?.jsonPrimitive?.contentOrNull.orEmpty()
            val engineUrl = hp?.get("enginePyUrl")?.jsonPrimitive?.contentOrNull.orEmpty()
            val engineSha = hp?.get("enginePySha256")?.jsonPrimitive?.contentOrNull.orEmpty()
            val modelUrl = hp?.get("automixModelUrl")?.jsonPrimitive?.contentOrNull.orEmpty()

            val hasPatchUrls = slangUrl.isNotBlank() || engineUrl.isNotBlank() || modelUrl.isNotBlank()
            val appliedVer = lastAppliedPatchVersion()
            val hasHotPatch = hasPatchUrls && hpVer.isNotBlank() && hpVer != appliedVer
            val hasNewApp = compareSemVer(appVer, APP_VERSION) > 0
            val isForced = mandatory || compareSemVer(APP_VERSION, minSupported) < 0

            if (hasNewApp || hasHotPatch || isForced) {
                AppUpdateInfo(
                    appVersion = appVer,
                    patchVersion = hpVer.ifBlank { patchVer },
                    releaseNotes = notes,
                    mandatory = mandatory,
                    releasePage = releasePage,
                    installerUrl = installerUrl,
                    hasHotPatch = hasHotPatch,
                    hotPatchSlangUrl = slangUrl,
                    hotPatchEngineUrl = engineUrl,
                    hotPatchEngineSha256 = engineSha,
                    hotPatchModelUrl = modelUrl,
                    minSupportedVersion = minSupported,
                ) to "Update available: v$appVer${if (hpVer.isNotBlank()) " ($hpVer)" else ""}"
            } else {
                null to "Up to date (v$APP_VERSION${if (patchVer.isNotBlank()) " · $patchVer" else ""})"
            }
        }.getOrNull()
        if (patchRes != null) return patchRes

        // Fallback to GitHub Releases API
        return runCatching {
            val txt = http.get("https://api.github.com/repos/spyXD/Lyrisp/releases/latest").bodyAsText()
            val root = json.parseToJsonElement(txt).jsonObject
            val tag = root["tag_name"]?.jsonPrimitive?.contentOrNull ?: APP_VERSION
            val body = root["body"]?.jsonPrimitive?.contentOrNull ?: ""
            val htmlUrl = root["html_url"]?.jsonPrimitive?.contentOrNull
                ?: "https://github.com/spyXD/Lyrisp/releases/latest"
            if (compareSemVer(tag, APP_VERSION) > 0) {
                val os = System.getProperty("os.name").orEmpty().lowercase()
                val assets = root["assets"]?.jsonArray.orEmpty()
                val matchAsset = assets.firstOrNull { el ->
                    val name = el.jsonObject["name"]?.jsonPrimitive?.contentOrNull.orEmpty().lowercase()
                    when {
                        os.contains("win") -> name.endsWith(".exe") && (if (isDeluxe) name.contains("deluxe") else !name.contains("deluxe"))
                        os.contains("mac") -> name.endsWith(".dmg") || name.endsWith(".zip")
                        else -> false
                    }
                }?.jsonObject?.get("browser_download_url")?.jsonPrimitive?.contentOrNull.orEmpty()
                AppUpdateInfo(
                    appVersion = tag.removePrefix("v").removePrefix("V"),
                    patchVersion = tag,
                    releaseNotes = body.take(240),
                    mandatory = false,
                    releasePage = htmlUrl,
                    installerUrl = matchAsset,
                    hasHotPatch = false,
                ) to "Release available: $tag"
            } else {
                null to "Up to date (v$APP_VERSION)"
            }
        }.getOrElse {
            null to "Update check offline"
        }
    }

    private fun isTrustedReleaseUrl(raw: String): Boolean {
        val uri = runCatching { URI(raw.trim()) }.getOrNull() ?: return false
        val host = uri.host?.lowercase() ?: return false
        val path = uri.path?.lowercase().orEmpty()
        if (!uri.scheme.equals("https", ignoreCase = true)) return false
        return when (host) {
            "lyrisp.vercel.app", "zennith-pc-public-two.vercel.app" -> true
            "github.com", "raw.githubusercontent.com" -> path.startsWith("/spyxd/lyrisp/") || path.startsWith("/spyxd/zennith-pc-/")
            else -> false
        }
    }

    suspend fun applyHotPatchAndOrUpdate(
        update: AppUpdateInfo,
        onProgress: (Float, String) -> Unit,
    ): Result<String> = runCatching {
        if (update.hasHotPatch) {
            onProgress(0.15f, "Applying online hot-patch (${update.patchVersion})...")
            val safeEngineUrl = update.hotPatchEngineUrl.takeIf {
                it.isNotBlank() && isTrustedReleaseUrl(it) &&
                    Regex("^[a-fA-F0-9]{64}$").matches(update.hotPatchEngineSha256.trim())
            }.orEmpty()
            val safeSlangUrl = update.hotPatchSlangUrl.takeIf { it.isNotBlank() && isTrustedReleaseUrl(it) }.orEmpty()
            val safeModelUrl = update.hotPatchModelUrl.takeIf { it.isNotBlank() && isTrustedReleaseUrl(it) }.orEmpty()
            if (safeSlangUrl.isNotBlank() || safeEngineUrl.isNotBlank() || safeModelUrl.isNotBlank()) {
                val body = buildJsonObject {
                    put("patch_version", update.patchVersion)
                    if (safeSlangUrl.isNotBlank()) put("slang_dict_url", safeSlangUrl)
                    if (safeEngineUrl.isNotBlank()) {
                        put("engine_py_url", safeEngineUrl)
                        put("engine_py_sha256", update.hotPatchEngineSha256.trim().lowercase())
                    }
                    if (safeModelUrl.isNotBlank()) put("automix_model_url", safeModelUrl)
                }.toString()
                val resp = http.post("$ENGINE_URL/apply_patch") {
                    contentType(ContentType.Application.Json)
                    setBody(body)
                }
                if (resp.status.value !in 200..299) {
                    error("Hot-patch failed (HTTP ${resp.status.value})")
                }
                onProgress(0.55f, "Hot-patch ${update.patchVersion} applied!")
            }
        }

        if (compareSemVer(update.appVersion, APP_VERSION) > 0) {
            if (isTrustedReleaseUrl(update.installerUrl)) {
                val ext = when {
                    update.installerUrl.lowercase().contains(".exe") -> ".exe"
                    update.installerUrl.lowercase().contains(".dmg") -> ".dmg"
                    else -> ".zip"
                }
                val safeVer = update.appVersion.replace(Regex("[^0-9A-Za-z._-]"), "_").take(32).ifBlank { "latest" }
                val dlDir = File(System.getProperty("user.home"), "Downloads").takeIf { it.exists() }
                    ?: File(System.getProperty("java.io.tmpdir"))
                val outFile = File(dlDir, "LyrispSetup-$safeVer$ext")
                onProgress(0.6f, "Downloading Zennith v${update.appVersion}...")
                http.prepareGet(update.installerUrl).execute { resp ->
                    val total = resp.contentLength() ?: -1L
                    val channel = resp.bodyAsChannel()
                    var downloaded = 0L
                    outFile.outputStream().use { fos ->
                        val buf = ByteArray(16 * 1024)
                        while (!channel.isClosedForRead) {
                            val n = channel.readAvailable(buf, 0, buf.size)
                            if (n <= 0) break
                            fos.write(buf, 0, n)
                            downloaded += n
                            if (total > 0) {
                                val frac = (downloaded.toFloat() / total.toFloat()).coerceIn(0f, 1f)
                                onProgress(0.55f + 0.43f * frac, "Downloading v${update.appVersion} (${(frac * 100).toInt()}%)")
                            }
                        }
                    }
                }
                if (outFile.length() < 64 * 1024L) {
                    runCatching { outFile.delete() }
                    error("Downloaded installer is unexpectedly small (${outFile.length()} bytes)")
                }
                if (ext == ".exe") {
                    val magic = ByteArray(2)
                    val readCount = outFile.inputStream().use { it.read(magic) }
                    if (readCount < 2 || magic[0] != 0x4D.toByte() || magic[1] != 0x5A.toByte()) {
                        runCatching { outFile.delete() }
                        error("Downloaded file is not a valid Windows executable")
                    }
                }
                onProgress(1f, "Launching installer...")
                if (Desktop.isDesktopSupported()) {
                    runCatching { Desktop.getDesktop().open(outFile) }
                }
                return@runCatching "Installer downloaded: ${outFile.name}"
            } else if (isTrustedReleaseUrl(update.releasePage) && Desktop.isDesktopSupported()) {
                Desktop.getDesktop().browse(URI(update.releasePage))
                return@runCatching "Opened release page for v${update.appVersion}"
            }
        }
        onProgress(1f, "Hot-patch ${update.patchVersion} applied!")
        "Hot-patch ${update.patchVersion} applied"
    }
}

fun ensureEngineStartedAsync() {
    Thread {
        if (isEngineOnlineSync()) return@Thread
        val home = System.getProperty("user.home")
        val exeDir = runCatching {
            ProcessHandle.current().info().command().orElse(null)?.let { File(it).parentFile }
        }.getOrNull()
        val appResDir = System.getProperty("compose.application.resources.dir")?.takeIf { it.isNotBlank() }?.let(::File)
        val candidates = buildList {
            if (appResDir != null) add(File(appResDir, "pc-audio-engine"))
            if (exeDir != null) {
                add(File(exeDir, "pc-audio-engine"))
                add(File(exeDir, "../pc-audio-engine"))
                add(File(exeDir, "../Resources/pc-audio-engine"))
                add(File(exeDir, "../../pc-audio-engine"))
            }
            add(File("$home/.gemini/antigravity/scratch/Zenith-PC/pc-audio-engine"))
            add(File("$home/Zenith-Mac/pc-audio-engine"))
            add(File("$home/Applications/Zenith-Mac/pc-audio-engine"))
            add(File("/Applications/Zenith/pc-audio-engine"))
            add(File("pc-audio-engine"))
            add(File("../pc-audio-engine"))
            add(File("../../pc-audio-engine"))
            add(File("../Resources/pc-audio-engine"))
        }
        val sourceEngineDir = candidates.firstOrNull { File(it, "engine.py").exists() } ?: return@Thread
        val osName = System.getProperty("os.name").lowercase()
        val isWin = osName.contains("win")
        val isMac = osName.contains("mac")
        val engineDir = if (isWin) sourceEngineDir else resolveWritableEngineDir(sourceEngineDir, home, isMac)

        val bundledPython = if (isWin) {
            listOf(
                File(sourceEngineDir, "python/pythonw.exe"),
                File(sourceEngineDir, "python/python.exe"),
            ).firstOrNull { it.exists() }
        } else {
            listOf(
                File(sourceEngineDir, "python/bin/python3"),
                File(sourceEngineDir, "python/bin/python"),
            ).firstOrNull { it.exists() }
        }

        val venvPython = bundledPython ?: if (isWin) {
            listOf(
                File(engineDir, ".venv/Scripts/pythonw.exe"),
                File(engineDir, ".venv/Scripts/python.exe"),
            ).firstOrNull { it.exists() }
        } else {
            listOf(
                File(engineDir, ".venv/bin/python"),
                File(engineDir, ".venv/bin/python3"),
            ).firstOrNull { it.exists() }
        }

        val runMacScript = File(engineDir, "run_mac.sh")
        val readyMarker = File(engineDir, ".venv/.zenith_ready")
        val isBootstrapping = bundledPython == null && !isWin && runMacScript.exists() && (venvPython == null || !readyMarker.exists())
        val command = if (isBootstrapping) {
            // Bootstrap .venv and dependencies automatically on first macOS launch, then exec engine.py
            engineSetupBanner = "กำลังเตรียม Audio Engine ครั้งแรก (อาจใช้เวลา 2–5 นาที)..."
            engineSetupProgress = 0.08f
            listOf("/bin/bash", runMacScript.absolutePath)
        } else {
            val pyExe = venvPython?.absolutePath ?: if (isWin) {
                "pythonw"
            } else {
                listOf(
                    File("/opt/homebrew/bin/python3"),
                    File("/usr/local/bin/python3"),
                ).firstOrNull { it.exists() }?.absolutePath ?: "python3"
            }
            listOf(pyExe, File(engineDir, "engine.py").absolutePath)
        }

        val logFile = File(engineDir, "engine_autostart.log")
        runCatching {
            val pb = ProcessBuilder(command)
                .directory(engineDir)
                .redirectErrorStream(true)
            pb.environment()["PYTHONIOENCODING"] = "utf-8"
            pb.environment()["PYTHONUTF8"] = "1"
            val bundledModelsDir = File(sourceEngineDir, "models")
            if (bundledModelsDir.exists()) {
                pb.environment()["ZENITH_MODELS_DIR"] = bundledModelsDir.absolutePath
            }
            if (!isWin) {
                val curPath = pb.environment()["PATH"].orEmpty()
                pb.environment()["PATH"] = "$home/.deno/bin:$home/.local/bin:/opt/homebrew/bin:/usr/local/bin:$curPath"
                pb.environment()["ZENITH_CACHE_DIR"] = File(engineDir, "cache").absolutePath
            }
            pb.redirectOutput(logFile)
            val proc = pb.start()
            engineProcessRef.set(proc)
            if (isBootstrapping) {
                while (proc.isAlive && !isEngineOnlineSync()) {
                    parseEngineSetupStage(logFile)?.let { (msg, prog) ->
                        engineSetupBanner = msg
                        engineSetupProgress = prog
                    }
                    Thread.sleep(800)
                }
                if (isEngineOnlineSync()) {
                    engineSetupBanner = null
                    engineSetupProgress = null
                } else if (!proc.isAlive && proc.exitValue() != 0) {
                    engineSetupBanner = "ติดตั้ง Audio Engine ไม่สำเร็จ — ดู log ที่ ${logFile.absolutePath}"
                    engineSetupProgress = null
                }
            }
        }
    }.apply { isDaemon = true; name = "ZenithEngineStarter" }.start()
}

private val engineShutdownRequested = java.util.concurrent.atomic.AtomicBoolean(false)

fun shutdownEngineSync() {
    if (!engineShutdownRequested.compareAndSet(false, true)) return
    runCatching {
        val conn = URI("$ENGINE_URL/shutdown").toURL().openConnection() as HttpURLConnection
        val tok = LocalEngineAuth.readToken()
        if (tok.isNotBlank()) conn.setRequestProperty("X-Zennith-Token", tok)
        conn.requestMethod = "POST"
        conn.connectTimeout = 600
        conn.readTimeout = 800
        conn.doOutput = true
        conn.outputStream.use { it.write(ByteArray(0)) }
        conn.responseCode
        conn.disconnect()
    }
    runCatching {
        engineProcessRef.getAndSet(null)?.let { proc ->
            if (proc.isAlive) {
                proc.waitFor(700L, java.util.concurrent.TimeUnit.MILLISECONDS)
                if (proc.isAlive) proc.destroyForcibly()
            }
        }
    }
}
