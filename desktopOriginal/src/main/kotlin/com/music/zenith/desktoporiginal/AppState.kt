package com.music.zenith.desktoporiginal

import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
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
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.net.HttpURLConnection
import java.net.URI
import java.time.LocalDateTime
import java.util.concurrent.atomic.AtomicReference

const val ENGINE_URL = "http://127.0.0.1:8765"
val AppleRed = Color(0xFFFA243C)
val json = Json { ignoreUnknownKeys = true }
val http = HttpClient(OkHttp) {
    engine {
        config {
            connectTimeout(12, java.util.concurrent.TimeUnit.SECONDS)
            readTimeout(120, java.util.concurrent.TimeUnit.SECONDS)
        }
    }
}
val COOKIE_FILE = File(System.getProperty("user.home"), ".zenith_pc_cookie.txt")
val RECENT_SEARCH_FILE = File(System.getProperty("user.home"), ".zenith_pc_recent_searches.tsv")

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
)

@Serializable
data class PlayPayload(
    val track_id: String,
    val next_track_id: String? = null,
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
)

@Serializable
data class SettingsPayload(
    val automix_enabled: Boolean? = null,
    val automix_mode: String? = null,
    val automix_duration_sec: Double? = null,
    val vocal_volume: Double? = null,
    val master_volume: Double? = null,
    val spatial_enabled: Boolean? = null,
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

data class QueueItem(
    val id: String,
    val song: Song,
    val playable: Boolean = false,
    val stemsReady: Boolean = false,
    val bpm: Double? = null,
    val error: String? = null,
)

enum class Page { HOME, SEARCH, NEW }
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
    val userPlaylists = mutableStateMapOf<String, MutableList<Song>>(
        "Karaoke Party" to mutableListOf(),
        "Chill Mix" to mutableListOf(),
    )

    // Account
    var signedIn by mutableStateOf(!Innertube.cookie.isNullOrBlank())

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

    // Queue & Playback
    val queue = mutableStateListOf<QueueItem>()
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
    var spatialEnabled by mutableStateOf(false)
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
    conn.connectTimeout = 500
    conn.readTimeout = 500
    val code = conn.responseCode
    conn.disconnect()
    code in 200..299
}.getOrDefault(false)

fun ensureEngineStartedAsync() {
    Thread {
        if (isEngineOnlineSync()) return@Thread
        val home = System.getProperty("user.home")
        val candidates = listOf(
            File("$home/.gemini/antigravity/scratch/Zenith-PC/pc-audio-engine"),
            File("$home/Zenith-Mac/pc-audio-engine"),
            File("$home/Applications/Zenith-Mac/pc-audio-engine"),
            File("/Applications/Zenith/pc-audio-engine"),
            File("pc-audio-engine"),
            File("../pc-audio-engine"),
            File("../../pc-audio-engine"),
            File("../Resources/pc-audio-engine"),
        )
        val engineDir = candidates.firstOrNull { File(it, "engine.py").exists() } ?: return@Thread
        val isWin = System.getProperty("os.name").lowercase().contains("win")
        val pyExe = if (isWin) {
            listOf(
                File(engineDir, ".venv/Scripts/pythonw.exe"),
                File(engineDir, ".venv/Scripts/python.exe"),
            ).firstOrNull { it.exists() }?.absolutePath ?: "pythonw"
        } else {
            listOf(
                File(engineDir, ".venv/bin/python"),
                File(engineDir, ".venv/bin/python3"),
                File("/opt/homebrew/bin/python3"),
                File("/usr/local/bin/python3"),
            ).firstOrNull { it.exists() }?.absolutePath ?: "python3"
        }
        val script = File(engineDir, "engine.py").absolutePath
        runCatching {
            val pb = ProcessBuilder(pyExe, script)
                .directory(engineDir)
                .redirectErrorStream(true)
            pb.environment()["PYTHONIOENCODING"] = "utf-8"
            pb.environment()["PYTHONUTF8"] = "1"
            if (!isWin) {
                val curPath = pb.environment()["PATH"].orEmpty()
                pb.environment()["PATH"] = "/opt/homebrew/bin:/usr/local/bin:$curPath"
            }
            if (isWin) {
                pb.redirectOutput(File(engineDir, "engine_autostart.log"))
            }
            engineProcessRef.set(pb.start())
        }
    }.apply { isDaemon = true; name = "ZenithEngineStarter" }.start()
}

fun shutdownEngineSync() {
    runCatching {
        val conn = URI("$ENGINE_URL/shutdown").toURL().openConnection() as HttpURLConnection
        conn.requestMethod = "POST"
        conn.connectTimeout = 600
        conn.readTimeout = 600
        conn.doOutput = true
        conn.outputStream.use { it.write(ByteArray(0)) }
        conn.responseCode
        conn.disconnect()
    }
    runCatching {
        engineProcessRef.getAndSet(null)?.let { proc ->
            if (proc.isAlive) proc.destroyForcibly()
        }
    }
}
