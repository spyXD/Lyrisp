package com.music.zenith.desktoporiginal

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ViewSidebar
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Mood
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPlacement
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.WindowState
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import androidx.compose.ui.zIndex
import com.music.zenith.data.TopPicks
import com.music.zenith.data.YtMusicRepository
import com.music.zenith.data.canvas.CanvasLookupDesktop
import com.music.zenith.data.innertube.Innertube
import com.music.zenith.data.innertube.StreamResolver
import com.music.zenith.data.lyrics.LyricsRepository
import com.music.zenith.data.lyrics.LyricsSource
import com.music.zenith.data.lyrics.LyricsTranslation
import com.music.zenith.data.model.HomeShelf
import com.music.zenith.data.model.SearchFilter
import com.music.zenith.data.model.SearchResult
import com.music.zenith.data.model.Song
import com.music.zenith.data.model.TopPick
import com.music.zenith.data.model.TopPickKind
import com.music.zenith.data.model.TopPickMood
import com.music.zenith.data.model.UiState
import com.music.zenith.data.model.durationMillis
import com.music.zenith.ui.AppUi
import com.music.zenith.ui.LocalPullToRefreshEnabled
import com.music.zenith.ui.components.rememberElasticRefreshState
import com.music.zenith.ui.player.PlayerPlatform
import com.music.zenith.ui.screens.HomeScreen
import dev.chrisbanes.haze.ExperimentalHazeApi
import dev.chrisbanes.haze.hazeSource
import io.ktor.client.request.*
import io.ktor.client.statement.*
import io.ktor.http.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.*
import org.jetbrains.skia.Image as SkiaImage
import java.net.URLEncoder
import java.util.UUID
import kotlin.random.Random

fun main() {
    // Hardware Acceleration Pipeline for 60/120+ FPS on Desktop dGPU
    System.setProperty("skiko.vsync.enabled", "true")
    if (System.getProperty("os.name").orEmpty().lowercase().contains("win")) {
        System.setProperty("skiko.renderApi", "DIRECT3D")
        System.setProperty("sun.java2d.d3d", "true")
        System.setProperty("sun.java2d.opengl", "false")
    }
    ensureWindowsDgpuPreferenceAsync()
    PlayerPlatform.install(DesktopPlayerHost)

    Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
        writeCrashLog("UncaughtThread:${thread.name}", throwable)
        runCatching { shutdownEngineSync() }
    }
    application {
        if (COOKIE_FILE.exists()) {
            val saved = runCatching { COOKIE_FILE.readText().trim() }.getOrNull()
            if (!saved.isNullOrBlank()) {
                Innertube.cookie = saved
                StreamResolver.premiumAudio = { true }
            }
        }

        val session = remember { ZenithSessionState() }
        val windowState = rememberWindowState(
            size = DpSize(1280.dp, 820.dp),
            position = WindowPosition.Aligned(Alignment.Center),
        )
        var preFullscreenPlacement by remember { mutableStateOf(WindowPlacement.Floating) }
        val keyHandlerRef = remember { java.util.concurrent.atomic.AtomicReference<((KeyEvent) -> Boolean)?>(null) }
        val newReleasesRef = remember { java.util.concurrent.atomic.AtomicReference<(() -> Unit)?>(null) }

        remember {
            Runtime.getRuntime().addShutdownHook(Thread { shutdownEngineSync() })
            ensureEngineStartedAsync()
            true
        }

        fun toggleFullscreen() {
            if (windowState.placement == WindowPlacement.Fullscreen) {
                windowState.placement = preFullscreenPlacement
            } else {
                preFullscreenPlacement = windowState.placement
                windowState.placement = WindowPlacement.Fullscreen
            }
        }

        val windowIcon = remember {
            runCatching {
                Thread.currentThread().contextClassLoader.getResourceAsStream("zenith-icon.png")?.use { stream ->
                    BitmapPainter(SkiaImage.makeFromEncoded(stream.readAllBytes()).toComposeImageBitmap())
                }
            }.getOrNull()
        }

        // Single borderless undecorated Window: ZERO flicker on F11 Fullscreen toggle!
        Window(
            onCloseRequest = {
                shutdownEngineSync()
                runCatching { http.close() }
                exitApplication()
            },
            title = "Zenith",
            icon = windowIcon,
            state = windowState,
            undecorated = true,
            resizable = true,
            onPreviewKeyEvent = { ev ->
                if (ev.type == KeyEventType.KeyDown && ev.key == Key.F11) {
                    toggleFullscreen()
                    true
                } else {
                    keyHandlerRef.get()?.invoke(ev) ?: false
                }
            },
        ) {
            MaterialTheme(colorScheme = ZenithDarkColors) {
                CompositionLocalProvider(
                    LocalPullToRefreshEnabled provides false,
                    LocalPcGraphicsConfig provides session.pcSettings.toGraphicsConfig(),
                ) {
                    val isFullscreen = windowState.placement == WindowPlacement.Fullscreen
                    Box(modifier = Modifier.fillMaxSize().background(Color(0xFF08080C))) {
                        ZenithOriginalApp(
                            session = session,
                            windowState = windowState,
                            onExitFullscreen = {
                                if (windowState.placement == WindowPlacement.Fullscreen) {
                                    windowState.placement = preFullscreenPlacement
                                }
                            },
                            onRegisterKeyHandler = { keyHandlerRef.set(it) },
                            onRegisterNewReleases = { newReleasesRef.set(it) },
                        )
                        ZenithWindowChrome(
                            windowState = windowState,
                            isFullscreen = isFullscreen,
                            onToggleFullscreen = { toggleFullscreen() },
                            onClose = {
                                shutdownEngineSync()
                                runCatching { http.close() }
                                exitApplication()
                            },
                            modifier = Modifier.align(Alignment.TopCenter).zIndex(50f),
                        )
                        FloatingCenterNavPill(
                            session = session,
                            onLoadNewReleases = { newReleasesRef.get()?.invoke() },
                            modifier = Modifier.align(Alignment.TopCenter).padding(top = 8.dp).zIndex(56f),
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalHazeApi::class)
@Composable
private fun ZenithOriginalApp(
    session: ZenithSessionState,
    windowState: WindowState,
    onExitFullscreen: () -> Unit,
    onRegisterKeyHandler: ((KeyEvent) -> Boolean) -> Unit,
    onRegisterNewReleases: (() -> Unit) -> Unit,
) {
    val uiScope = rememberCoroutineScope()
    val crashHandler = remember {
        CoroutineExceptionHandler { _, throwable ->
            if (throwable !is CancellationException) writeCrashLog("CoroutineException", throwable)
        }
    }
    val scope = remember(uiScope) { CoroutineScope(uiScope.coroutineContext + SupervisorJob() + crashHandler) }
    var playJob by remember { mutableStateOf<Job?>(null) }

    remember {
        AppUi.install(DesktopAppUiHost)
        true
    }

    fun pushSettings(
        automix: Boolean? = null,
        automixMode: String? = null,
        automixDurationSec: Double? = null,
        vocal: Float? = null,
        volume: Float? = null,
        spatial: Boolean? = null,
        preset: String? = null,
        gains: List<Float>? = null,
        gains10: List<Float>? = null,
        preamp: Float? = null,
        seekSec: Double? = null,
        paused: Boolean? = null,
    ) {
        scope.launch(Dispatchers.IO) {
            runCatching {
                http.post("$ENGINE_URL/settings") {
                    contentType(ContentType.Application.Json)
                    setBody(
                        json.encodeToString(
                            SettingsPayload.serializer(),
                            SettingsPayload(
                                automix_enabled = automix,
                                automix_mode = automixMode,
                                automix_duration_sec = automixDurationSec,
                                vocal_volume = vocal?.toDouble(),
                                master_volume = volume?.toDouble(),
                                spatial_enabled = spatial,
                                eq_preset = preset,
                                eq_gains = gains?.map { it.toDouble() },
                                eq_10_gains = gains10?.map { it.toDouble() },
                                eq_preamp = preamp?.toDouble(),
                                seek_sec = seekSec,
                                paused = paused,
                            ),
                        ),
                    )
                }
            }
        }
    }

    LaunchedEffect(session.engineConnected, session.pcSettings.automixEnabled, session.pcSettings.automixStyle) {
        if (session.engineConnected) {
            pushSettings(
                automix = session.pcSettings.automixEnabled,
                automixMode = session.pcSettings.automixStyle.id,
                automixDurationSec = session.pcSettings.automixStyle.autoDurationSec,
                preset = session.eqPreset,
                gains = session.eqGains,
                gains10 = session.eq10Gains,
                preamp = session.eqPreamp,
            )
        }
    }

    fun loadHome() {
        scope.launch {
            session.homeState = UiState.Loading
            session.topPicksLoading = true
            val shelves = withContext(Dispatchers.IO) {
                runCatching { YtMusicRepository.home().getOrNull()?.shelves }.getOrNull()
            }
            session.homeState = if (shelves != null) UiState.Success(shelves) else UiState.Error("Failed to load Home")
            if (shelves != null) {
                val picks = withContext(Dispatchers.IO) {
                    runCatching {
                        TopPicks.build(
                            homeShelves = shelves,
                            local = TopPicks.LocalTaste(songs = session.recentSearches.toList()),
                        )
                    }.getOrNull()
                }
                if (picks != null) session.topPicks = picks
            }
            session.topPicksLoading = false
        }
    }

    fun loadNewReleases() {
        if (session.newReleasesState is UiState.Success) return
        scope.launch {
            session.newReleasesState = UiState.Loading
            val shelves = withContext(Dispatchers.IO) {
                val rel = runCatching { YtMusicRepository.newReleaseShelves().getOrNull() }.getOrNull().orEmpty()
                val charts = runCatching { YtMusicRepository.exploreCharts().getOrNull() }.getOrNull().orEmpty()
                (rel + charts).takeIf { it.isNotEmpty() }
            }
            session.newReleasesState = if (shelves != null) UiState.Success(shelves) else UiState.Error("Failed to load New Releases")
        }
    }

    SideEffect { onRegisterNewReleases { loadNewReleases() } }

    LaunchedEffect(session.signedIn) { loadHome() }

    // Poll Python Audio Engine state
    LaunchedEffect(Unit) {
        while (true) {
            try {
                val text = withContext(Dispatchers.IO) { http.get("$ENGINE_URL/status").bodyAsText() }
                val obj = json.parseToJsonElement(text).jsonObject
                session.engineConnected = true
                session.deviceName = obj["device"]?.jsonPrimitive?.content ?: "cpu"
                session.activeOutputName = obj["output_name"]?.jsonPrimitive?.contentOrNull ?: "PC Audio"
                session.cueEngineName = obj["cue_engine"]?.jsonPrimitive?.contentOrNull ?: "CUE-DETR"
                val deckAObj = obj["deck_a"]?.takeIf { it is JsonObject }?.jsonObject
                if (deckAObj != null) {
                    val src = deckAObj["cue_source"]?.jsonPrimitive?.contentOrNull ?: "beat"
                    val inSec = deckAObj["intro_cue_sec"]?.jsonPrimitive?.doubleOrNull
                    val outSec = deckAObj["outro_cue_sec"]?.jsonPrimitive?.doubleOrNull
                    if (inSec != null && outSec != null) {
                        session.activeCueSummary = "$src (In ${"%.1f".format(inSec)}s · Out ${"%.1f".format(outSec)}s)"
                    }
                }
                session.isPlaying = obj["is_playing"]?.jsonPrimitive?.booleanOrNull ?: false
                val nowMixing = obj["mixing"]?.jsonPrimitive?.booleanOrNull ?: false
                val deckAId = deckAObj?.get("track_id")?.jsonPrimitive?.contentOrNull
                val deckBObj = obj["deck_b"]?.takeIf { it is JsonObject }?.jsonObject
                val deckBId = deckBObj?.get("track_id")?.jsonPrimitive?.contentOrNull
                session.isMixing = nowMixing
                if (nowMixing) {
                    if (session.mixingFromSong == null && deckAId != null) {
                        session.mixingFromSong = session.queue.firstOrNull { it.id == deckAId }?.song ?: session.currentItem?.song
                    }
                    session.mixTargetSong = if (deckBId != null) session.queue.firstOrNull { it.id == deckBId }?.song else null
                } else {
                    if (session.pendingPlayIdx == null) {
                        session.mixingFromSong = null
                        session.mixTargetSong = null
                    }
                }
                session.mixProgress = (obj["mix_progress"]?.jsonPrimitive?.doubleOrNull ?: 0.0).toFloat()
                session.positionSec = obj["position_sec"]?.jsonPrimitive?.doubleOrNull ?: 0.0
                session.durationSec = obj["duration_sec"]?.jsonPrimitive?.doubleOrNull ?: 0.0

                if (deckAId != null && session.pendingPlayIdx == null && !session.isMixing) {
                    val idx = session.queue.indexOfFirst { it.id == deckAId }
                    if (idx >= 0) {
                        if (idx != session.currentIndex && session.currentIndex >= 0) {
                            session.trackSwitchDirection = if (idx < session.currentIndex) -1f else 1f
                        }
                        session.currentIndex = idx
                    }
                }

                val prepared = obj["prepared"]?.jsonObject
                if (prepared != null) {
                    for (i in session.queue.indices) {
                        val item = session.queue[i]
                        val info = prepared[item.id]?.jsonObject
                        if (info == null) {
                            // Evicted from engine RAM (e.g., History track above current): mark unplayable so clicking re-prepares cleanly!
                            if (item.playable || item.stemsReady) {
                                session.queue[i] = item.copy(stemsReady = false, playable = false)
                                session.requested.remove(item.id)
                            }
                            continue
                        }
                        val stems = info["stems_ready"]?.jsonPrimitive?.booleanOrNull ?: false
                        val playable = info["playable"]?.jsonPrimitive?.booleanOrNull ?: false
                        val bpm = info["bpm"]?.jsonPrimitive?.doubleOrNull?.takeIf { it > 0 }
                        val err = info["error"]?.jsonPrimitive?.contentOrNull
                        if (stems != item.stemsReady || playable != item.playable || bpm != item.bpm || err != item.error) {
                            session.queue[i] = item.copy(stemsReady = stems, playable = playable, bpm = bpm, error = err)
                        }
                    }
                }
            } catch (_: Exception) {
                session.engineConnected = false
            }
            delay(250)
        }
    }

    // Search Autocomplete / Suggestions Loader (debounced 180ms)
    LaunchedEffect(session.query, session.page) {
        if (session.page != Page.SEARCH) return@LaunchedEffect
        val q = session.query.trim()
        if (q.isEmpty()) {
            session.searchSuggestions = emptyList()
            return@LaunchedEffect
        }
        delay(180)
        val suggestions = withContext(Dispatchers.IO) {
            runCatching { YtMusicRepository.searchSuggestions(q).getOrDefault(emptyList()) }
                .getOrDefault(emptyList())
        }
        if (session.query.trim() == q) {
            session.searchSuggestions = suggestions.distinct().take(8)
        }
    }

    // Word-by-Word Priority Lyrics Loader (Android parity: wait for real durationMs + pass album so LrcRed/BiniLyrics/Unison match accurately!)
    val activeSongForLyrics = session.currentItem?.song
    val knownDurationMsForLyrics = remember(activeSongForLyrics?.videoId, session.durationSec) {
        val engineMs = (session.durationSec * 1000.0).toLong()
        val metaMs = activeSongForLyrics?.durationMillis() ?: 0L
        if (engineMs > 0L) engineMs else metaMs
    }
    LaunchedEffect(
        activeSongForLyrics?.videoId,
        session.lyricsPrefs.lyricsSource,
        session.pcSettings.prioritizeWordSync,
        knownDurationMsForLyrics > 0L,
    ) {
        val song = activeSongForLyrics
        if (song == null) {
            session.lyrics = emptyList()
            session.lyricsSource = null
            session.loadedLyricsKey = null
            return@LaunchedEffect
        }
        if (knownDurationMsForLyrics <= 0L) return@LaunchedEffect

        val key = "${song.videoId}|${session.lyricsPrefs.lyricsSource?.name ?: "AUTO"}|${session.pcSettings.prioritizeWordSync}"
        if (session.loadedLyricsKey == key && session.lyrics.isNotEmpty()) return@LaunchedEffect

        session.lyricsLoading = true
        session.lyrics = emptyList()
        session.lyricsSource = null
        val chosen = session.lyricsPrefs.lyricsSource
        val res = withContext(Dispatchers.IO) {
            runCatching {
                if (chosen != null) {
                    LyricsRepository.lyrics(
                        videoId = song.videoId,
                        title = song.title,
                        artist = song.artist,
                        durationMs = knownDurationMsForLyrics,
                        album = song.albumName,
                        sources = setOf(chosen),
                        order = listOf(chosen),
                        prioritizeSyllableSync = chosen.wordSynced,
                        usePinned = false,
                    )
                } else {
                    LyricsRepository.lyrics(
                        videoId = song.videoId,
                        title = song.title,
                        artist = song.artist,
                        durationMs = knownDurationMsForLyrics,
                        album = song.albumName,
                        sources = LyricsSource.offered.toSet(),
                        order = DEFAULT_WORD_SYNCED_ORDER,
                        prioritizeSyllableSync = session.pcSettings.prioritizeWordSync,
                        usePinned = false,
                    )
                }
            }.getOrNull()
        }
        session.lyrics = res?.lines ?: emptyList()
        session.lyricsSource = res?.source
        session.loadedLyricsKey = key
        session.romanizedLines = emptyList()
        session.romanizedKey = null
        session.translatedLines = emptyList()
        session.translatedKey = null
        session.lyricsLoading = false
    }

    // Independent Pronunciation Loader
    LaunchedEffect(session.lyrics, session.showPronunciation, session.lyricsPrefs.pronunciationProvider) {
        val song = session.currentItem?.song ?: return@LaunchedEffect
        if (!session.showPronunciation || session.lyrics.isEmpty()) return@LaunchedEffect
        val pKey = "${song.videoId}|${session.lyricsSource?.name}|${session.lyricsPrefs.pronunciationProvider.id}|${session.lyrics.size}"
        if (session.romanizedKey == pKey && session.romanizedLines.isNotEmpty()) return@LaunchedEffect
        val r = withContext(Dispatchers.IO) {
            runCatching { LyricsTranslation.romanize(song.videoId, session.lyrics, "en") }.getOrNull()
        }
        if (r is LyricsTranslation.RomanizationResult.Romanized) {
            session.romanizedLines = if (session.lyricsPrefs.pronunciationProvider == PronunciationProviderOption.MUSIXMATCH_TRANSLIT) {
                r.lines.map { it.copy(text = it.text.replace("-", " ").replace(Regex("\\s+"), " ").trim()) }
            } else {
                r.lines
            }
            session.romanizedKey = pKey
        }
    }

    // Independent Multi-Language Translation Loader (Hardware-checked Ollama gemma4:e2b <-> Google Translate)
    LaunchedEffect(
        session.lyrics,
        session.showTranslation,
        session.lyricsPrefs.translationProvider,
        session.lyricsPrefs.translationLang,
        session.lyricsPrefs.aiProvider,
        session.lyricsPrefs.aiApiKey,
    ) {
        val song = session.currentItem?.song ?: return@LaunchedEffect
        if (!session.showTranslation || session.lyrics.isEmpty()) return@LaunchedEffect
        val targetLang = session.lyricsPrefs.translationLang.ifBlank { "th" }
        val targetLangName = WORLD_LANGUAGES.firstOrNull { it.first.equals(targetLang, true) }?.second ?: targetLang
        val tKey = "${song.videoId}|${session.lyricsSource?.name}|${session.lyricsPrefs.translationProvider.id}|$targetLang|${session.lyricsPrefs.aiProvider.id}|${session.lyricsPrefs.aiApiKey.hashCode()}|${session.lyrics.size}"
        if (session.translatedKey == tKey && session.translatedLines.isNotEmpty()) return@LaunchedEffect

        // Prefer backend hardware-checked router for AI_CONTEXT (gemma4:e2b if eligible else Google) & GOOGLE_TRANSLATE
        val backendResult = if (session.lyricsPrefs.translationProvider != TranslationProviderOption.CURATED_MUSIXMATCH) {
            withContext(Dispatchers.IO) {
                runCatching {
                    val payload = TranslateLyricsPayload(
                        lines = session.lyrics.map { TranslateLineIn(it.timeMs, it.text) },
                        target_lang = targetLang,
                        target_lang_name = targetLangName,
                        song_title = song.title,
                        song_artist = song.artist,
                        force_google = (session.lyricsPrefs.translationProvider == TranslationProviderOption.GOOGLE_TRANSLATE),
                    )
                    val respText = http.post("$ENGINE_URL/translate_lyrics") {
                        contentType(ContentType.Application.Json)
                        setBody(json.encodeToString(TranslateLyricsPayload.serializer(), payload))
                    }.bodyAsText()
                    val root = json.parseToJsonElement(respText).jsonObject
                    val provider = root["provider"]?.jsonPrimitive?.contentOrNull
                    val arr = root["lines"]?.jsonArray ?: return@runCatching null
                    val mapped = session.lyrics.mapIndexed { i, orig ->
                        val translated = arr.getOrNull(i)?.jsonObject?.get("text")?.jsonPrimitive?.contentOrNull
                            ?.takeIf { it.isNotBlank() } ?: orig.text
                        orig.copy(text = translated)
                    }
                    provider to mapped
                }.getOrNull()
            }
        } else null

        if (backendResult != null && backendResult.second.isNotEmpty()) {
            session.activeTranslatorLabel = backendResult.first
            session.translatedLines = backendResult.second
            session.translatedKey = tKey
        } else {
            val t = withContext(Dispatchers.IO) {
                LyricsPrefsStore.applyAiConfig(
                    session.lyricsPrefs,
                    forceDisableAi = (session.lyricsPrefs.translationProvider == TranslationProviderOption.GOOGLE_TRANSLATE),
                )
                runCatching {
                    LyricsTranslation.translate("${song.videoId}_${session.lyricsPrefs.translationProvider.id}_$targetLang", session.lyrics, targetLang)
                }.getOrNull()
            }
            if (t is LyricsTranslation.Result.Translated) {
                session.activeTranslatorLabel = if (session.lyricsPrefs.translationProvider == TranslationProviderOption.CURATED_MUSIXMATCH) {
                    "Musixmatch / Curated"
                } else {
                    "Google Translate"
                }
                session.translatedLines = t.lines
                session.translatedKey = tKey
            }
        }
    }

    // Animated Artwork Canvas Loader (All 6 HTTP Providers + song.albumName matching Android CanvasRepository)
    LaunchedEffect(session.currentItem?.song?.videoId, session.currentItem?.song?.albumName) {
        val song = session.currentItem?.song
        if (song == null) {
            session.canvasFrames = emptyList()
            session.canvasIdx = 0
            session.loadedCanvasVideoId = null
            return@LaunchedEffect
        }
        val canvasKey = "${song.videoId}|${song.albumName.orEmpty()}"
        if (session.loadedCanvasVideoId == canvasKey && session.canvasFrames.isNotEmpty()) return@LaunchedEffect
        session.canvasFrames = emptyList()
        session.canvasIdx = 0
        val loaded = withContext(Dispatchers.IO) {
            runCatching {
                val art = CanvasLookupDesktop.search(song) ?: return@runCatching null
                val enc = URLEncoder.encode(art.url, "UTF-8")
                val meta = json.parseToJsonElement(http.get("$ENGINE_URL/canvas?url=$enc").bodyAsText()).jsonObject
                val key = meta["key"]?.jsonPrimitive?.contentOrNull ?: return@runCatching null
                val count = meta["frames"]?.jsonPrimitive?.intOrNull ?: 0
                val fps = meta["fps"]?.jsonPrimitive?.intOrNull ?: 15
                if (count < 4) return@runCatching null
                val imgs = ArrayList<ImageBitmap>(count)
                for (i in 1..count) {
                    val bytes = http.get("$ENGINE_URL/canvas_frame/$key/$i").readRawBytes()
                    if (bytes.isNotEmpty()) {
                        runCatching { SkiaImage.makeFromEncoded(bytes).toComposeImageBitmap() }
                            .getOrNull()
                            ?.let { imgs.add(it) }
                    }
                }
                fps to imgs
            }.onFailure { if (it !is CancellationException) writeCrashLog("CanvasLoader", it) }.getOrNull()
        }
        if (loaded != null) {
            session.canvasFps = loaded.first.coerceIn(10, 30)
            session.canvasFrames = loaded.second
            session.loadedCanvasVideoId = canvasKey
        }
    }

    LaunchedEffect(session.canvasFrames, session.isPlaying, session.playerOpen) {
        val frameDelay = 1000L / session.canvasFps.coerceAtLeast(10)
        while (true) {
            val count = session.canvasFrames.size
            if (count <= 0) {
                session.canvasIdx = 0
                break
            }
            if (session.isPlaying) {
                session.canvasIdx = (session.canvasIdx + 1) % count
            }
            delay(frameDelay)
        }
    }

    fun prepareTrack(item: QueueItem, forceRetry: Boolean = false) {
        if (!forceRetry && item.error == null && !session.requested.add(item.id)) return
        if (forceRetry || item.error != null) session.requested.add(item.id)
        scope.launch(Dispatchers.IO) {
            val streamUrl = withTimeoutOrNull(4500) {
                runCatching { StreamResolver.resolve(item.song.videoId) }.getOrNull()
            }
            val source = streamUrl ?: "https://music.youtube.com/watch?v=${item.song.videoId}"
            val ok = runCatching {
                val resp = http.post("$ENGINE_URL/prepare") {
                    contentType(ContentType.Application.Json)
                    setBody(
                        json.encodeToString(
                            PreparePayload.serializer(),
                            PreparePayload(item.id, source, item.song.videoId, item.song.title, item.song.artist),
                        ),
                    )
                }
                resp.status.value in 200..299
            }.getOrDefault(false)
            if (!ok) session.requested.remove(item.id)
        }
    }

    fun playAtIndex(targetIdx: Int) {
        val entry = session.queue.getOrNull(targetIdx) ?: return
        playJob?.cancel()
        session.playbackError = null
        session.playedNormalizedTitles.add(normalizeSongTitle(entry.song.title))
        if (session.currentIndex >= 0 && targetIdx != session.currentIndex) {
            session.trackSwitchDirection = if (targetIdx < session.currentIndex) -1f else 1f
        }
        val singActive = session.vocalVolume < 0.98f
        val shouldSmoothSwitch = session.automixEnabled && !singActive && session.pcSettings.forceMixOnTrackChange &&
            session.isPlaying && session.currentItem != null && session.currentIndex != targetIdx
        session.pendingPlayIdx = targetIdx
        if (!shouldSmoothSwitch) session.currentIndex = targetIdx

        val resetEntry = if (entry.error != null) entry.copy(error = null) else entry
        if (resetEntry !== entry) session.queue[targetIdx] = resetEntry
        // Ensure evicted History tracks get re-prepared cleanly
        prepareTrack(resetEntry, forceRetry = !resetEntry.playable || entry.error != null)

        playJob = scope.launch {
            var waitedForStemsMs = 0
            repeat(300) { attempt ->
                val cur = session.queue.getOrNull(targetIdx) ?: run {
                    session.pendingPlayIdx = null
                    return@launch
                }
                if (cur.error != null) {
                    session.playbackError = "เล่นไม่ได้ (${cur.song.title}): ${cur.error}"
                    session.pendingPlayIdx = null
                    return@launch
                }
                if (attempt == 12 && !cur.playable && session.engineConnected) {
                    prepareTrack(cur, forceRetry = true)
                }
                if (cur.playable) {
                    if (shouldSmoothSwitch && !cur.stemsReady && waitedForStemsMs < 1500) {
                        waitedForStemsMs += 150
                        delay(150)
                        return@repeat
                    }
                    val statusCode = withContext(Dispatchers.IO) {
                        runCatching {
                            val resp = if (shouldSmoothSwitch) {
                                http.post("$ENGINE_URL/transition") {
                                    contentType(ContentType.Application.Json)
                                    setBody(json.encodeToString(TransitionPayload.serializer(), TransitionPayload(cur.id, session.pcSettings.automixStyle.manualDurationSec)))
                                }
                            } else {
                                val nextId = session.queue.getOrNull(targetIdx + 1)?.id
                                http.post("$ENGINE_URL/play") {
                                    contentType(ContentType.Application.Json)
                                    setBody(json.encodeToString(PlayPayload.serializer(), PlayPayload(cur.id, nextId)))
                                }
                            }
                            resp.status.value
                        }.getOrDefault(0)
                    }
                    if (statusCode == 409) {
                        // Engine evicted track right before play -> reset local flag & re-prepare immediately!
                        session.queue[targetIdx] = cur.copy(playable = false, stemsReady = false)
                        session.requested.remove(cur.id)
                        prepareTrack(cur, forceRetry = true)
                        delay(180)
                        return@repeat
                    }
                    val played = statusCode in 200..299
                    if (!played) {
                        session.playbackError = "เชื่อมต่อ Audio Engine ไม่ได้ (${cur.song.title})"
                    } else if (shouldSmoothSwitch) {
                        session.mixingFromSong = session.currentItem?.song
                        session.currentIndex = targetIdx
                        session.loadedLyricsKey = null
                    }
                    if (!shouldSmoothSwitch) delay(300)
                    session.pendingPlayIdx = null
                    return@launch
                }
                delay(150)
            }
            session.playbackError = "โหลดเพลงไม่สำเร็จ (${entry.song.title}) — หมดเวลา"
            session.pendingPlayIdx = null
        }
    }

    fun moveQueueItem(fromIdx: Int, toIdx: Int) {
        if (fromIdx == toIdx || fromIdx !in session.queue.indices || toIdx !in session.queue.indices) return
        val activeId = session.currentItem?.id
        val pendingId = session.pendingPlayIdx?.let { session.queue.getOrNull(it)?.id }
        val moved = session.queue.removeAt(fromIdx)
        session.queue.add(toIdx, moved)
        if (activeId != null) {
            val newCur = session.queue.indexOfFirst { it.id == activeId }
            if (newCur >= 0) session.currentIndex = newCur
        }
        if (pendingId != null) {
            session.pendingPlayIdx = session.queue.indexOfFirst { it.id == pendingId }.takeIf { it >= 0 }
        }
        val next = session.queue.getOrNull(session.currentIndex + 1)
        if (next != null) {
            prepareTrack(next)
            if (session.pendingPlayIdx == null && !session.isMixing) {
                scope.launch(Dispatchers.IO) {
                    runCatching {
                        http.post("$ENGINE_URL/next") {
                            contentType(ContentType.Application.Json)
                            setBody(json.encodeToString(PlayPayload.serializer(), PlayPayload(next.id)))
                        }
                    }
                }
            }
        }
    }

    fun playNextTrack() {
        val size = session.queue.size
        if (size == 0) return
        val nextIdx = when {
            session.shuffleEnabled && size > 1 -> {
                val choices = session.queue.indices.filter { it != session.currentIndex }
                choices[Random.nextInt(choices.size)]
            }
            session.currentIndex + 1 < size -> session.currentIndex + 1
            session.repeatMode == RepeatMode.ALL -> 0
            session.repeatMode == RepeatMode.ONE -> session.currentIndex.coerceAtLeast(0)
            else -> return
        }
        playAtIndex(nextIdx)
    }

    fun playPrevTrack() {
        if (session.queue.isEmpty()) return
        if (session.positionSec > 4.0) {
            pushSettings(seekSec = 0.0)
            return
        }
        val prevIdx = when {
            session.currentIndex > 0 -> session.currentIndex - 1
            session.repeatMode == RepeatMode.ALL -> session.queue.lastIndex
            else -> 0
        }
        playAtIndex(prevIdx)
    }

    fun enqueueAndPlay(song: Song, playNow: Boolean) {
        val item = QueueItem("${song.videoId}_${UUID.randomUUID().toString().take(6)}", song)
        session.queue.add(item)
        if (playNow || session.currentIndex < 0) {
            playAtIndex(session.queue.lastIndex)
            session.playerOpen = true
        }
    }

    fun playNextSong(song: Song) {
        if (session.queue.isEmpty() || session.currentIndex < 0) {
            enqueueAndPlay(song, playNow = true)
            return
        }
        val insertIdx = (session.currentIndex + 1).coerceIn(0, session.queue.size)
        val item = QueueItem("${song.videoId}_${UUID.randomUUID().toString().take(6)}", song)
        session.queue.add(insertIdx, item)
        prepareTrack(item)
        if (session.pendingPlayIdx == null) {
            scope.launch(Dispatchers.IO) {
                runCatching {
                    http.post("$ENGINE_URL/next") {
                        contentType(ContentType.Application.Json)
                        setBody(json.encodeToString(PlayPayload.serializer(), PlayPayload(item.id)))
                    }
                }
            }
        }
    }

    fun doMiniSearch(q: String) {
        val t = q.trim()
        if (t.isBlank()) return
        session.miniSearchQuery = t
        session.miniSearching = true
        scope.launch {
            session.miniSearchResults = withContext(Dispatchers.IO) {
                runCatching {
                    YtMusicRepository.search(t, SearchFilter.SONGS)
                        .getOrDefault(emptyList())
                        .mapNotNull { row ->
                            when (row) {
                                is SearchResult.TopTrack -> row.song
                                is SearchResult.Track -> row.song
                                else -> null
                            }
                        }
                }.getOrDefault(emptyList())
            }
            session.miniSearching = false
        }
    }

    fun doSearch(q: String = session.query) {
        val t = q.trim()
        if (t.isBlank()) return
        session.query = t
        session.closeOverlays()
        session.page = Page.SEARCH
        session.searching = true
        scope.launch {
            session.searchResults = withContext(Dispatchers.IO) {
                runCatching {
                    YtMusicRepository.search(t, SearchFilter.SONGS)
                        .getOrDefault(emptyList())
                        .mapNotNull { row ->
                            when (row) {
                                is SearchResult.TopTrack -> row.song
                                is SearchResult.Track -> row.song
                                else -> null
                            }
                        }
                }.getOrDefault(emptyList())
            }
            session.searching = false
        }
    }

    fun refreshOutputs() {
        scope.launch(Dispatchers.IO) {
            runCatching {
                val resp = http.get("$ENGINE_URL/outputs").bodyAsText()
                val root = json.parseToJsonElement(resp).jsonObject
                val arr = root["devices"]?.jsonArray ?: return@runCatching
                session.outputDevices = arr.mapNotNull { el ->
                    val o = el.jsonObject
                    OutputDeviceItem(
                        id = o["id"]?.jsonPrimitive?.intOrNull ?: return@mapNotNull null,
                        name = o["name"]?.jsonPrimitive?.contentOrNull ?: "Output",
                        isActive = o["is_active"]?.jsonPrimitive?.booleanOrNull ?: false,
                    )
                }
            }
        }
    }

    fun selectOutputDevice(dev: OutputDeviceItem) {
        if (dev.id < 0) return
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val resp = http.post("$ENGINE_URL/output") {
                        contentType(ContentType.Application.Json)
                        setBody(json.encodeToString(OutputPayload.serializer(), OutputPayload(dev.id)))
                    }
                    val body = resp.bodyAsText()
                    if (resp.status.value in 200..299) {
                        val root = runCatching { json.parseToJsonElement(body).jsonObject }.getOrNull()
                        val resolvedName = root?.get("name")?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: dev.name
                        Result.success(resolvedName)
                    } else {
                        Result.failure(RuntimeException("Audio output failed (${resp.status.value})"))
                    }
                }.getOrElse { Result.failure(it) }
            }
            result.onSuccess { resolvedName ->
                session.activeOutputName = resolvedName
                session.outputDevices = session.outputDevices.map { it.copy(isActive = it.id == dev.id) }
                refreshOutputs()
            }.onFailure { err ->
                session.playbackError = "สลับอุปกรณ์เสียงไม่ได้ (${dev.name}): ${err.message}"
                refreshOutputs()
            }
        }
    }

    // Improved AutoPlay: Uses Related Radio + Artist tracks & strictly filters out duplicate titles or recently played tracks!
    LaunchedEffect(session.currentIndex, session.queue.size, session.autoplayEnabled) {
        val cur = session.queue.getOrNull(session.currentIndex) ?: return@LaunchedEffect
        prepareTrack(cur)
        session.playedNormalizedTitles.add(normalizeSongTitle(cur.song.title))

        if (session.autoplayEnabled && session.queue.lastIndex - session.currentIndex < 2 && session.lastRadioSeed != cur.song.videoId) {
            session.lastRadioSeed = cur.song.videoId
            val radioSongs = withContext(Dispatchers.IO) {
                val radio = runCatching { YtMusicRepository.radio(cur.song.videoId).getOrDefault(emptyList()) }
                    .getOrDefault(emptyList())
                if (radio.size >= 4 || cur.song.artist.isBlank()) {
                    radio
                } else {
                    val artistTracks = runCatching {
                        YtMusicRepository.search(cur.song.artist, SearchFilter.SONGS)
                            .getOrDefault(emptyList())
                            .mapNotNull { r -> (r as? SearchResult.Track)?.song ?: (r as? SearchResult.TopTrack)?.song }
                    }.getOrDefault(emptyList())
                    radio + artistTracks
                }
            }
            val existingIds = session.queue.map { it.song.videoId }.toHashSet()
            val existingTitles = session.queue.map { normalizeSongTitle(it.song.title) }.toHashSet()
            existingTitles.addAll(session.playedNormalizedTitles)

            radioSongs.filter { s ->
                val norm = normalizeSongTitle(s.title)
                s.videoId.isNotBlank() &&
                    norm.isNotBlank() &&
                    norm !in existingTitles &&
                    existingIds.add(s.videoId) &&
                    existingTitles.add(norm)
            }.take(10).forEach { s ->
                session.queue.add(QueueItem("${s.videoId}_${UUID.randomUUID().toString().take(6)}", s))
            }
        }

        val next = session.queue.getOrNull(session.currentIndex + 1) ?: return@LaunchedEffect
        prepareTrack(next)
        if (session.pendingPlayIdx == null) {
            withContext(Dispatchers.IO) {
                runCatching {
                    http.post("$ENGINE_URL/next") {
                        contentType(ContentType.Application.Json)
                        setBody(json.encodeToString(PlayPayload.serializer(), PlayPayload(next.id)))
                    }
                }
            }
        }
    }

    // Global Keyboard Shortcuts
    SideEffect {
        onRegisterKeyHandler { ev ->
            if (ev.type != KeyEventType.KeyDown) return@onRegisterKeyHandler false
            val anyDialogOpen = session.showLyricsProviderDialog || session.showPronProviderDialog ||
                session.showTransProviderDialog || session.playlistDialogSong != null ||
                session.songInfoTarget != null || session.showPipelineDialog ||
                session.showSettingsDialog || session.showAllMoodsDialog || session.showLoginDialog
            when (ev.key) {
                Key.Escape -> {
                    when {
                        session.showLyricsProviderDialog -> { session.showLyricsProviderDialog = false; true }
                        session.showPronProviderDialog -> { session.showPronProviderDialog = false; true }
                        session.showTransProviderDialog -> { session.showTransProviderDialog = false; true }
                        session.playlistDialogSong != null -> { session.playlistDialogSong = null; true }
                        session.songInfoTarget != null -> { session.songInfoTarget = null; true }
                        session.showAllMoodsDialog -> { session.showAllMoodsDialog = false; true }
                        session.showSettingsDialog -> { session.showSettingsDialog = false; true }
                        session.showPipelineDialog -> { session.showPipelineDialog = false; true }
                        session.showLoginDialog -> { session.showLoginDialog = false; true }
                        session.activeOverlay != ActiveOverlay.NONE -> { session.closeOverlays(); true }
                        session.karaokeMode -> { session.karaokeMode = false; true }
                        session.playerOpen -> { session.playerOpen = false; true }
                        windowState.placement == WindowPlacement.Fullscreen -> { onExitFullscreen(); true }
                        else -> false
                    }
                }
                Key.Spacebar -> {
                    if (session.isTextInputFocused || anyDialogOpen || session.currentIndex < 0) false
                    else { pushSettings(paused = session.isPlaying); true }
                }
                Key.DirectionLeft -> {
                    if (session.isTextInputFocused || anyDialogOpen || session.durationSec <= 0.0) false
                    else {
                        val target = (session.positionSec - 5.0).coerceIn(0.0, session.durationSec)
                        session.positionSec = target
                        pushSettings(seekSec = target)
                        true
                    }
                }
                Key.DirectionRight -> {
                    if (session.isTextInputFocused || anyDialogOpen || session.durationSec <= 0.0) false
                    else {
                        val target = (session.positionSec + 5.0).coerceIn(0.0, session.durationSec)
                        session.positionSec = target
                        pushSettings(seekSec = target)
                        true
                    }
                }
                Key.DirectionUp -> {
                    if (session.isTextInputFocused || anyDialogOpen || !session.playerOpen) false
                    else {
                        val v = (session.masterVolume + 0.05f).coerceIn(0f, 1f)
                        session.masterVolume = v
                        pushSettings(volume = v)
                        true
                    }
                }
                Key.DirectionDown -> {
                    if (session.isTextInputFocused || anyDialogOpen || !session.playerOpen) false
                    else {
                        val v = (session.masterVolume - 0.05f).coerceIn(0f, 1f)
                        session.masterVolume = v
                        pushSettings(volume = v)
                        true
                    }
                }
                else -> false
            }
        }
    }

    fun startStationQueue(songs: List<Song>) {
        val valid = songs.filter { it.videoId.isNotBlank() }
        if (valid.isEmpty()) return
        val startIdx = session.queue.size
        valid.take(25).forEach { s ->
            session.queue.add(QueueItem("${s.videoId}_${UUID.randomUUID().toString().take(6)}", s))
        }
        playAtIndex(startIdx)
    }

    fun openTopPick(pick: TopPick) {
        scope.launch {
            val songs = withContext(Dispatchers.IO) {
                if (pick.kind == TopPickKind.LATEST_RELEASE && pick.watch == null && !pick.browseId.isNullOrBlank()) {
                    runCatching { YtMusicRepository.browseSongs(pick.browseId!!).getOrNull()?.songs }.getOrNull()
                        ?: runCatching { YtMusicRepository.allSongs(pick.browseId!!).getOrNull() }.getOrNull()
                        ?: emptyList()
                } else {
                    runCatching { TopPicks.queue(pick).getOrNull() }.getOrNull().orEmpty()
                }
            }
            if (songs.isNotEmpty()) {
                startStationQueue(songs)
            } else {
                doSearch(pick.title)
            }
        }
    }

    fun openMoodStation(mood: TopPickMood) {
        scope.launch {
            val hints = session.topPicks?.firstOrNull { it.kind == TopPickKind.MOOD }?.hints
            val pick = if (hints != null) TopPicks.moodStation(mood, hints) else TopPicks.moodStation(mood)
            val songs = withContext(Dispatchers.IO) {
                runCatching { TopPicks.queue(pick).getOrNull() }.getOrNull().orEmpty()
            }
            if (songs.isNotEmpty()) {
                startStationQueue(songs)
            } else {
                doSearch(mood.name.lowercase().replace('_', ' '))
            }
        }
    }

    // MAIN WORKSPACE: Full-window hazeSource behind BOTH Reflowed Main Content AND Liquid Glass Sidebar!
    val sidebarReserveWidth by animateDpAsState(
        targetValue = if (session.sidebarOpen) 244.dp else 0.dp,
        animationSpec = tween(durationMillis = 280, easing = CubicBezierEasing(0.22f, 1f, 0.36f, 1f)),
    )
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF08080C))
            .pointerInput(session.activeOverlay) {
                if (session.activeOverlay != ActiveOverlay.NONE && !session.playerOpen) {
                    detectTapGestures { session.closeOverlays() }
                }
            },
    ) {
        // Layer 1 (Source): Ambient colorful gradient + Home/New/Search pages inside mainHaze
        Box(modifier = Modifier.fillMaxSize().hazeSource(session.mainHaze)) {
            Box(
                modifier = Modifier.fillMaxSize().background(
                    Brush.radialGradient(
                        colorStops = arrayOf(
                            0.0f to Color(0x52FA243C),
                            0.42f to Color(0x2835256A),
                            0.75f to Color(0x18152B48),
                            1.0f to Color(0xFF08080C),
                        ),
                    ),
                ),
            )
            Row(modifier = Modifier.fillMaxSize()) {
                if (sidebarReserveWidth > 1.dp) {
                    Spacer(Modifier.width(sidebarReserveWidth))
                }
                Box(modifier = Modifier.weight(1f).fillMaxHeight()) {
                    val pageTopPad by animateDpAsState(
                        targetValue = if (session.sidebarOpen) 42.dp else 68.dp,
                        animationSpec = tween(durationMillis = 280, easing = CubicBezierEasing(0.22f, 1f, 0.36f, 1f)),
                    )
                    when (session.page) {
                        Page.HOME -> {
                            val listState = rememberLazyListState()
                            val pullState = rememberElasticRefreshState()
                            HomeScreen(
                                state = session.homeState,
                                listState = listState,
                                onItemClick = { item, _ ->
                                    session.closeOverlays()
                                    if (!item.videoId.isNullOrBlank()) {
                                        enqueueAndPlay(Song(item.videoId!!, item.title, item.subtitle, item.thumbnailUrl), playNow = true)
                                    } else if (!item.browseId.isNullOrBlank()) {
                                        val bId = item.browseId!!
                                        scope.launch {
                                            val songs = withContext(Dispatchers.IO) {
                                                runCatching { YtMusicRepository.browseSongs(bId).getOrNull()?.songs }.getOrNull()
                                                    ?: runCatching { YtMusicRepository.allSongs(bId).getOrNull() }.getOrNull()
                                                    ?: emptyList()
                                            }.filter { it.videoId.isNotBlank() }
                                            if (songs.isNotEmpty()) {
                                                startStationQueue(songs)
                                                session.playerOpen = true
                                            } else {
                                                doSearch(item.title)
                                            }
                                        }
                                    } else {
                                        doSearch(item.title)
                                    }
                                },
                                onItemLongPress = { item ->
                                    if (!item.videoId.isNullOrBlank()) {
                                        session.openSongMenu(Song(item.videoId!!, item.title, item.subtitle, item.thumbnailUrl))
                                    }
                                },
                                currentSong = session.currentItem?.song,
                                isPlaying = session.isPlaying,
                                onRetry = { loadHome() },
                                refreshing = false,
                                onRefresh = { loadHome() },
                                pullState = pullState,
                                contentPadding = PaddingValues(start = 24.dp, end = 24.dp, top = pageTopPad, bottom = 104.dp),
                                title = "Home",
                                signedIn = session.signedIn,
                                topPicks = session.topPicks,
                                topPicksLoading = session.topPicksLoading,
                                onTopPickClick = { pick, _ -> openTopPick(pick) },
                                onMoodClick = { mood, _ -> openMoodStation(mood) },
                                onMoodsShowAll = { session.showAllMoodsDialog = true },
                                artworkMotion = session.pcSettings.toGraphicsConfig().enableBgMotion,
                            )
                        }
                        Page.NEW -> {
                            val listState = rememberLazyListState()
                            val pullState = rememberElasticRefreshState()
                            HomeScreen(
                                state = session.newReleasesState,
                                listState = listState,
                                onItemClick = { item, _ ->
                                    session.closeOverlays()
                                    if (!item.videoId.isNullOrBlank()) {
                                        enqueueAndPlay(Song(item.videoId!!, item.title, item.subtitle, item.thumbnailUrl), playNow = true)
                                    } else {
                                        doSearch(item.title)
                                    }
                                },
                                onItemLongPress = { item ->
                                    if (!item.videoId.isNullOrBlank()) {
                                        session.openSongMenu(Song(item.videoId!!, item.title, item.subtitle, item.thumbnailUrl))
                                    }
                                },
                                currentSong = session.currentItem?.song,
                                isPlaying = session.isPlaying,
                                onRetry = { loadNewReleases() },
                                refreshing = false,
                                onRefresh = { loadNewReleases() },
                                pullState = pullState,
                                contentPadding = PaddingValues(start = 24.dp, end = 24.dp, top = pageTopPad, bottom = 104.dp),
                                title = "New",
                                signedIn = session.signedIn,
                            )
                        }
                        Page.SEARCH -> SearchView(
                            session = session,
                            onSearch = { doSearch(it) },
                            onPlaySong = { enqueueAndPlay(it, playNow = true) },
                        )
                    }
                }
            }
        } // end Layer 1 (mainHaze source: ambient gradient + reflowing Home/New/Search)

        // Layer 2 (Liquid Glass Overlay Chrome): BOTH Sidebar & Player Bar sit OUTSIDE mainHaze so both refract & blur Layer 1!
        Row(modifier = Modifier.fillMaxSize()) {
            SidebarView(
                session = session,
                onLoadNewReleases = { loadNewReleases() },
            )
            Box(modifier = Modifier.weight(1f).fillMaxHeight()) {
                // Playback Error Toast Pill
                if (session.playbackError != null) {
                    Row(
                        modifier = Modifier
                            .zIndex(9f)
                            .align(Alignment.BottomCenter)
                            .padding(bottom = 94.dp)
                            .clip(CircleShape)
                            .background(Color(0xE81F1F27))
                            .border(1.dp, AppleRed.copy(alpha = 0.7f), CircleShape)
                            .clickable { session.playbackError = null }
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Icon(Icons.Rounded.ErrorOutline, contentDescription = null, tint = AppleRed, modifier = Modifier.size(16.dp))
                        Text(session.playbackError!!, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }

                // Complete Apple Music 3-Zone Bottom Player Bar (smooth AppleCoverEasing visibility)
                androidx.compose.animation.AnimatedVisibility(
                    visible = !session.playerOpen,
                    modifier = Modifier.fillMaxSize(),
                    enter = fadeIn(tween(240, easing = AppleCoverEasing)) + slideInVertically(initialOffsetY = { it / 2 }, animationSpec = tween(280, easing = AppleCoverEasing)),
                    exit = fadeOut(tween(180)) + slideOutVertically(targetOffsetY = { it / 2 }, animationSpec = tween(220, easing = AppleCoverEasing)),
                ) {
                    Box(modifier = Modifier.fillMaxSize()) {
                        PlayerBarView(
                            session = session,
                            onPrev = { playPrevTrack() },
                            onPlayPause = { pushSettings(paused = session.isPlaying) },
                            onNext = { playNextTrack() },
                            onSeekSec = { s -> session.positionSec = s; pushSettings(seekSec = s) },
                            onVolumeChange = { v -> session.masterVolume = v; pushSettings(volume = v) },
                            onRefreshOutputs = { refreshOutputs() },
                            onSelectOutput = { selectOutputDevice(it) },
                            onPlayQueueIdx = { playAtIndex(it) },
                            onMoveQueueItem = { from, to -> moveQueueItem(from, to) },
                        )
                    }
                }
            }
        }

        // Full-Screen Now Playing / Karaoke View (Mobile CoverEasing sheet transition)
        AnimatedVisibility(
            visible = session.playerOpen && session.currentItem != null,
            enter = slideInVertically(initialOffsetY = { (it * 0.22f).toInt() }, animationSpec = tween(420, easing = AppleCoverEasing)) +
                scaleIn(initialScale = 0.96f, animationSpec = tween(420, easing = AppleCoverEasing)) +
                fadeIn(tween(280)),
            exit = slideOutVertically(targetOffsetY = { (it * 0.22f).toInt() }, animationSpec = tween(300, easing = AppleCoverEasing)) +
                scaleOut(targetScale = 0.96f, animationSpec = tween(300, easing = AppleCoverEasing)) +
                fadeOut(tween(220)),
        ) {
            NowPlayingView(
                session = session,
                onCollapse = { session.closeOverlays(); session.karaokeMode = false; session.playerOpen = false },
                onPlayPause = { pushSettings(paused = session.isPlaying) },
                onPrev = { playPrevTrack() },
                onNext = { playNextTrack() },
                onPlayQueueIdx = { playAtIndex(it) },
                onMoveQueueItem = { from, to -> moveQueueItem(from, to) },
                onSeekSec = { s -> session.positionSec = s; pushSettings(seekSec = s) },
                onVolumeChange = { v -> session.masterVolume = v; pushSettings(volume = v) },
                onVocalVolumeChange = { v -> pushSettings(vocal = v) },
                onAutomixToggle = { pushSettings(automix = it) },
                onSpatialToggle = { pushSettings(spatial = it) },
                onRefreshOutputs = { refreshOutputs() },
                onSelectOutput = { selectOutputDevice(it) },
                onSearchArtist = { doSearch(it) },
                onMiniSearch = { doMiniSearch(it) },
                onPlayNextSong = { playNextSong(it) },
                onAddToQueue = { enqueueAndPlay(it, playNow = false) },
            )
        }

        // Global Exclusive Liquid Glass Popovers (work in BOTH Home/Search & NowPlaying/Karaoke)
        val activeHaze = if (session.playerOpen) session.playerHaze else session.mainHaze
        val globalPopEnter = liquidGlassEnter()
        val globalPopExit = liquidGlassExit()

        AnimatedVisibility(
            visible = session.activeOverlay == ActiveOverlay.EQ_10BAND,
            modifier = Modifier.zIndex(35f).align(Alignment.Center),
            enter = globalPopEnter,
            exit = globalPopExit,
        ) {
            Equalizer10BandPopover(
                session = session,
                haze = activeHaze,
                onApplyEq = { preset, bands10, preamp ->
                    val mapped = map10BandTo3Band(bands10, preamp)
                    session.eqGains = mapped
                    val saved = session.pcSettings.copy(
                        eqPreset = preset,
                        eqPreamp = preamp,
                        eq10Gains = bands10.toList(),
                    )
                    session.pcSettings = saved
                    PcSettingsStore.save(saved)
                    pushSettings(preset = preset, gains = mapped, gains10 = bands10, preamp = preamp)
                },
            )
        }

        AnimatedVisibility(
            visible = session.activeOverlay == ActiveOverlay.SONG_MENU && session.songMenuTarget != null,
            modifier = if (session.playerOpen) {
                Modifier.zIndex(36f).align(Alignment.Center)
            } else {
                Modifier.zIndex(36f).align(Alignment.BottomEnd).padding(end = 36.dp, bottom = 94.dp)
            },
            enter = globalPopEnter,
            exit = globalPopExit,
        ) {
            SongContextMenuPopover(
                session = session,
                haze = activeHaze,
                onPlayNext = { playNextSong(it) },
                onPlayLater = { enqueueAndPlay(it, playNow = false) },
                onGoToAlbum = { song -> doSearch("${song.title} ${song.artist}") },
                onGoToArtist = { song -> doSearch(song.artist) },
            )
        }

        session.playlistDialogSong?.let { song ->
            AddToPlaylistModalDialog(
                session = session,
                song = song,
                onDismiss = { session.playlistDialogSong = null },
            )
        }

        session.songInfoTarget?.let { song ->
            SongInfoModalDialog(
                session = session,
                song = song,
                onDismiss = { session.songInfoTarget = null },
            )
        }

        if (session.showPipelineDialog) {
            AlertDialog(
                onDismissRequest = { session.showPipelineDialog = false },
                containerColor = Color(0xF01C1C22),
                title = { Text("AI Audio Pipeline", color = Color.White, fontWeight = FontWeight.Bold) },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("Live signal path, decoder to output", color = Color(0xFF8E8E93), fontSize = 12.sp)
                        PipelineStage("SOURCE", listOf(
                            "Stream: ${session.currentItem?.song?.title ?: "None"}",
                            "Format: FFmpeg 32-bit float · 44.1 kHz Stereo",
                            "YouTube Premium: ${if (session.signedIn) "Active" else "Not Signed In"}",
                        ))
                        PipelineStage("AI MODELS", listOf(
                            "Hardware: ${session.deviceName.uppercase()}",
                            "Stems: Demucs v4 (htdemucs 4-Stem)",
                            "Phrase & Cue Engine: ${session.cueEngineName}",
                            "Active Cues: ${session.activeCueSummary}",
                            "Sing Vocal Level: ${(session.vocalVolume * 100).toInt()}%",
                        ))
                        PipelineStage("DSP & OUTPUT", listOf(
                            "Equalizer: ${session.eqPreset}",
                            "Spatial Audio: ${if (session.spatialEnabled) "ON (Mid/Side)" else "OFF"}",
                            "Output Device: ${session.activeOutputName}",
                        ))
                    }
                },
                confirmButton = { TextButton(onClick = { session.showPipelineDialog = false }) { Text("Done", color = Color.White) } },
            )
        }

        if (session.showSettingsDialog) {
            PcSettingsDialog(
                session = session,
                onUpdateSettings = { updated ->
                    session.pcSettings = updated
                    session.automixEnabled = updated.automixEnabled
                    PcSettingsStore.save(updated)
                    pushSettings(
                        automix = updated.automixEnabled,
                        automixMode = updated.automixStyle.id,
                        automixDurationSec = updated.automixStyle.autoDurationSec,
                    )
                },
                onOpenLyricsProviders = { session.showSettingsDialog = false; session.showLyricsProviderDialog = true },
                onOpenTranslationProviders = { session.showSettingsDialog = false; session.showTransProviderDialog = true },
                onOpenEq = { session.showSettingsDialog = false; session.toggleOverlay(ActiveOverlay.EQ_10BAND) },
                onDismiss = { session.showSettingsDialog = false },
            )
        }

        if (session.showAllMoodsDialog) {
            AlertDialog(
                onDismissRequest = { session.showAllMoodsDialog = false },
                containerColor = Color(0xF0181820),
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Icons.Rounded.Mood, contentDescription = null, tint = AppleRed)
                        Text("Find Your Mood & Activities", color = Color.White, fontWeight = FontWeight.Bold)
                    }
                },
                text = {
                    LazyVerticalGrid(
                        columns = GridCells.Fixed(3),
                        modifier = Modifier.widthIn(min = 420.dp).heightIn(max = 360.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        items(TopPickMood.entries) { mood ->
                            val label = mood.name.lowercase().split('_').joinToString(" ") { w ->
                                w.replaceFirstChar { it.uppercase() }
                            }
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(Color.White.copy(alpha = 0.10f))
                                    .border(0.75.dp, Color.White.copy(alpha = 0.16f), RoundedCornerShape(12.dp))
                                    .pointerHoverIcon(PointerIcon.Hand)
                                    .clickable {
                                        session.showAllMoodsDialog = false
                                        openMoodStation(mood)
                                    }
                                    .padding(horizontal = 10.dp, vertical = 12.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(label, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                },
                confirmButton = {
                    TextButton(onClick = { session.showAllMoodsDialog = false }) { Text("Close", color = Color.White) }
                },
            )
        }

        if (session.showLoginDialog) {
            var cookieInput by remember { mutableStateOf(Innertube.cookie ?: "") }
            AlertDialog(
                onDismissRequest = { session.showLoginDialog = false },
                containerColor = Color(0xF01C1C22),
                title = { Text("YouTube Music Login", color = Color.White, fontWeight = FontWeight.Bold) },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            "วาง Cookie จาก music.youtube.com (DevTools -> Network -> Request Headers -> Cookie) เพื่อซิงก์หน้า Home ส่วนตัวและเปิดสตรีม YouTube Premium 256kbps Opus:",
                            color = Color(0xFFAEAEB2),
                            fontSize = 12.sp,
                        )
                        OutlinedTextField(
                            value = cookieInput,
                            onValueChange = { cookieInput = it },
                            placeholder = { Text("SAPISID=...; SID=...;", fontSize = 12.sp) },
                            maxLines = 4,
                            modifier = Modifier.fillMaxWidth().onFocusChanged { session.isTextInputFocused = it.isFocused },
                        )
                    }
                },
                dismissButton = {
                    if (session.signedIn) {
                        TextButton(onClick = {
                            Innertube.cookie = null
                            StreamResolver.premiumAudio = { false }
                            COOKIE_FILE.delete()
                            session.signedIn = false
                            session.showLoginDialog = false
                        }) { Text("Sign Out", color = AppleRed) }
                    }
                },
                confirmButton = {
                    TextButton(onClick = {
                        val trimmed = cookieInput.trim()
                        if (trimmed.isNotBlank()) {
                            Innertube.cookie = trimmed
                            StreamResolver.premiumAudio = { true }
                            runCatching { COOKIE_FILE.writeText(trimmed) }
                            session.signedIn = true
                        }
                        session.showLoginDialog = false
                    }) { Text("Save & Sync", color = Color.White) }
                },
            )
        }

        if (session.showLyricsProviderDialog) {
            LyricsProviderPickerDialog(
                selected = session.lyricsPrefs.lyricsSource,
                activeLoadedSource = session.lyricsSource,
                onSelect = { chosen ->
                    val next = session.lyricsPrefs.copy(lyricsSource = chosen)
                    session.lyricsPrefs = next
                    LyricsPrefsStore.save(next)
                    session.loadedLyricsKey = null
                    session.showLyricsProviderDialog = false
                },
                onDismiss = { session.showLyricsProviderDialog = false },
            )
        }

        if (session.showPronProviderDialog) {
            PronunciationProviderDialog(
                selected = session.lyricsPrefs.pronunciationProvider,
                onSelect = { chosen ->
                    val next = session.lyricsPrefs.copy(pronunciationProvider = chosen)
                    session.lyricsPrefs = next
                    LyricsPrefsStore.save(next)
                    session.romanizedKey = null
                    session.showPronunciation = true
                    session.showPronProviderDialog = false
                },
                onDismiss = { session.showPronProviderDialog = false },
            )
        }

        if (session.showTransProviderDialog) {
            TranslationProviderDialog(
                selected = session.lyricsPrefs.translationProvider,
                selectedLang = session.lyricsPrefs.translationLang,
                activeTranslatorLabel = session.activeTranslatorLabel,
                aiProvider = session.lyricsPrefs.aiProvider,
                aiApiKey = session.lyricsPrefs.aiApiKey,
                onSelect = { opt, lang, aiProv, key ->
                    val next = session.lyricsPrefs.copy(
                        translationProvider = opt,
                        translationLang = lang,
                        aiProvider = aiProv,
                        aiApiKey = key,
                    )
                    session.lyricsPrefs = next
                    LyricsPrefsStore.save(next)
                    session.translatedKey = null
                    session.showTranslation = true
                    session.showTransProviderDialog = false
                },
                onDismiss = { session.showTransProviderDialog = false },
            )
        }
    }
}

@Composable
private fun PipelineStage(title: String, lines: List<String>) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(title, color = Color(0xFF8E8E93), fontSize = 11.sp, fontWeight = FontWeight.Bold)
        lines.forEach { Text(it, color = Color.White, fontSize = 13.sp) }
    }
}
