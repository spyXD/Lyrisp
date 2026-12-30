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
import androidx.compose.foundation.gestures.detectDragGestures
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
import androidx.compose.ui.graphics.TransformOrigin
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
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.platform.Font as PlatformFont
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
import com.music.zenith.data.lyrics.AiProvider
import com.music.zenith.data.lyrics.LyricsRepository
import com.music.zenith.data.lyrics.LyricsSource
import com.music.zenith.data.lyrics.LyricsTranslation
import com.music.zenith.data.model.HomeShelf
import com.music.zenith.data.model.SearchFilter
import com.music.zenith.data.model.SearchResult
import com.music.zenith.data.model.ShelfItem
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
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.memory.MemoryCache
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
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.*
import org.jetbrains.skia.Image as SkiaImage
import java.awt.Cursor
import java.awt.Dimension
import java.awt.KeyEventDispatcher
import java.awt.KeyboardFocusManager
import java.awt.MouseInfo
import java.awt.Rectangle
import java.awt.Toolkit
import java.net.URLEncoder
import java.util.UUID
import kotlin.random.Random

private val singleInstanceFocusRef = java.util.concurrent.atomic.AtomicReference<(() -> Unit)?>(null)

private fun bindSingleInstanceSocket(): java.net.ServerSocket? {
    return runCatching {
        java.net.ServerSocket().apply {
            reuseAddress = true
            bind(java.net.InetSocketAddress("127.0.0.1", 47391), 4)
        }
    }.getOrNull()
}

private fun signalExistingInstance(): Boolean {
    return runCatching {
        java.net.Socket().use { sock ->
            sock.connect(java.net.InetSocketAddress("127.0.0.1", 47391), 700)
            sock.soTimeout = 900
            sock.getOutputStream().write("FOCUS\n".toByteArray(Charsets.UTF_8))
            sock.getOutputStream().flush()
            val ack = sock.getInputStream().bufferedReader().readLine()
            ack == "OK" || ack != null
        }
    }.getOrDefault(false)
}

fun main() {
    var instanceServer = bindSingleInstanceSocket()
    if (instanceServer == null) {
        if (signalExistingInstance()) {
            kotlin.system.exitProcess(0)
        }
        // Previous instance may have just exited or crashed; retry binding once cleanly
        runCatching { Thread.sleep(250L) }
        instanceServer = bindSingleInstanceSocket()
        if (instanceServer == null) {
            signalExistingInstance()
            kotlin.system.exitProcess(0)
        }
    }
    val activeServer = instanceServer
    Thread {
        while (!activeServer.isClosed) {
            try {
                val client = activeServer.accept()
                client.use { s ->
                    s.soTimeout = 1000
                    val msg = s.getInputStream().bufferedReader().readLine()
                    if (msg == "FOCUS") {
                        singleInstanceFocusRef.get()?.invoke()
                        runCatching {
                            s.getOutputStream().write("OK\n".toByteArray(Charsets.UTF_8))
                            s.getOutputStream().flush()
                        }
                    }
                }
            } catch (_: Exception) {
                if (activeServer.isClosed) break
            }
        }
    }.apply { isDaemon = true; name = "LyrispSingleInstance" }.start()
    // Hardware Acceleration Pipeline for 60/120+ FPS on Desktop dGPU
    System.setProperty("skiko.vsync.enabled", "true")
    if (System.getProperty("os.name").orEmpty().lowercase().contains("win")) {
        System.setProperty("skiko.renderApi", "DIRECT3D")
        System.setProperty("sun.java2d.d3d", "true")
        System.setProperty("sun.java2d.opengl", "false")
    }
    // Cap Coil 3 desktop in-memory Skia bitmap cache so native heap / commit charge cannot balloon and fail makeFromBitmap
    runCatching {
        SingletonImageLoader.setSafe { context ->
            ImageLoader.Builder(context)
                .memoryCache {
                    MemoryCache.Builder()
                        .maxSizeBytes(96L * 1024L * 1024L)
                        .build()
                }
                .build()
        }
    }
    ensureWindowsDgpuPreferenceAsync()
    PlayerPlatform.install(DesktopPlayerHost)

    Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
        writeCrashLog("UncaughtThread:${thread.name}", throwable)
        // Only terminate audio engine on unrecoverable JVM/native-fatal errors; transient AWT draw exceptions shouldn't kill playback
        if (throwable is VirtualMachineError || throwable is LinkageError) {
            runCatching { shutdownEngineSync() }
            runCatching { activeServer.close() }
        }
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
        remember {
            Innertube.appLanguage = { session.pcSettings.appLanguage.code }
            true
        }
        val initialWinSize = remember {
            val screen = runCatching { Toolkit.getDefaultToolkit().screenSize }.getOrNull()
            if (screen != null && screen.width > 0 && screen.height > 0) {
                DpSize(
                    width = minOf(1360f, screen.width * 0.88f).coerceAtLeast(820f).dp,
                    height = minOf(860f, screen.height * 0.86f).coerceAtLeast(560f).dp,
                )
            } else {
                DpSize(1280.dp, 820.dp)
            }
        }
        val windowState = rememberWindowState(
            size = initialWinSize,
            position = WindowPosition.Aligned(Alignment.Center),
        )
        var preFullscreenPlacement by remember { mutableStateOf(WindowPlacement.Floating) }
        val keyHandlerRef = remember { java.util.concurrent.atomic.AtomicReference<((KeyEvent) -> Boolean)?>(null) }
        val newReleasesRef = remember { java.util.concurrent.atomic.AtomicReference<(() -> Unit)?>(null) }
        val awtWindowRef = remember { java.util.concurrent.atomic.AtomicReference<java.awt.Window?>(null) }
        val lastF11ToggleMs = remember { java.util.concurrent.atomic.AtomicLong(0L) }

        val shutdownOnce = remember { java.util.concurrent.atomic.AtomicBoolean(false) }

        fun performCleanShutdown() {
            if (!shutdownOnce.compareAndSet(false, true)) return
            DesktopListeningStats.flush()
            if (session.pcSettings.onlineSyncEnabled) {
                runCatching { OnlineTelemetrySync.syncNow(session.pcSettings.telemetrySyncUrl) {} }
            }
            shutdownEngineSync()
            runCatching { activeServer.close() }
            runCatching { http.close() }
            exitApplication()
        }

        remember {
            Runtime.getRuntime().addShutdownHook(Thread {
                DesktopListeningStats.flush()
                shutdownEngineSync()
                runCatching { activeServer.close() }
            })
            ensureEngineStartedAsync()
            true
        }

        val isMacOs = remember { System.getProperty("os.name").orEmpty().lowercase().contains("mac") }

        fun applyMacFullscreen(entering: Boolean) {
            if (!isMacOs) return
            val win = awtWindowRef.get() ?: return
            runCatching {
                win.shape = null
                val gd = win.graphicsConfiguration?.device
                    ?: java.awt.GraphicsEnvironment.getLocalGraphicsEnvironment().defaultScreenDevice
                if (entering) {
                    if (gd.fullScreenWindow !== win) {
                        gd.fullScreenWindow = win
                    }
                } else {
                    if (gd.fullScreenWindow === win) {
                        gd.fullScreenWindow = null
                    }
                }
            }
        }

        fun toggleFullscreen() {
            val now = System.currentTimeMillis()
            val prev = lastF11ToggleMs.get()
            if (now - prev < 200L) return
            if (!lastF11ToggleMs.compareAndSet(prev, now)) return
            // Clear shaped RoundRectangle2D BEFORE toggling placement: Java AWT refuses exclusive fullscreen when shape != null.
            runCatching { awtWindowRef.get()?.shape = null }
            if (windowState.placement == WindowPlacement.Fullscreen) {
                applyMacFullscreen(false)
                windowState.placement = preFullscreenPlacement
            } else {
                if (windowState.placement != WindowPlacement.Fullscreen) {
                    preFullscreenPlacement = windowState.placement
                }
                windowState.placement = WindowPlacement.Fullscreen
                applyMacFullscreen(true)
            }
        }

        val windowIcon = remember {
            runCatching {
                Thread.currentThread().contextClassLoader.getResourceAsStream("lyrisp-icon.png")?.use { stream ->
                    SkiaImage.makeFromEncoded(stream.readAllBytes()).use { img ->
                        BitmapPainter(img.toComposeImageBitmap())
                    }
                }
            }.getOrNull()
        }

        val lyrispTypography = remember {
            val baseTypography = Typography()
            val fontsDir = java.io.File(System.getenv("WINDIR") ?: "C:\\Windows", "Fonts")
            val fontList = buildList<Font> {
                val pairs = listOf(
                    "segoeui.ttf" to FontWeight.Normal,
                    "segoeuib.ttf" to FontWeight.Bold,
                    "LeelaUI.ttf" to FontWeight.Normal,
                    "LeelaUIb.ttf" to FontWeight.Bold,
                    "leelawad.ttf" to FontWeight.Normal,
                    "malgun.ttf" to FontWeight.Normal,
                    "tahoma.ttf" to FontWeight.Normal,
                )
                for ((fname, weight) in pairs) {
                    val f = java.io.File(fontsDir, fname)
                    if (f.isFile) {
                        runCatching { add(PlatformFont(f, weight = weight)) }
                    }
                }
            }
            if (fontList.isEmpty()) {
                baseTypography
            } else {
                val ff = FontFamily(fontList)
                Typography(
                    displayLarge = baseTypography.displayLarge.copy(fontFamily = ff),
                    displayMedium = baseTypography.displayMedium.copy(fontFamily = ff),
                    displaySmall = baseTypography.displaySmall.copy(fontFamily = ff),
                    headlineLarge = baseTypography.headlineLarge.copy(fontFamily = ff),
                    headlineMedium = baseTypography.headlineMedium.copy(fontFamily = ff),
                    headlineSmall = baseTypography.headlineSmall.copy(fontFamily = ff),
                    titleLarge = baseTypography.titleLarge.copy(fontFamily = ff),
                    titleMedium = baseTypography.titleMedium.copy(fontFamily = ff),
                    titleSmall = baseTypography.titleSmall.copy(fontFamily = ff),
                    bodyLarge = baseTypography.bodyLarge.copy(fontFamily = ff),
                    bodyMedium = baseTypography.bodyMedium.copy(fontFamily = ff),
                    bodySmall = baseTypography.bodySmall.copy(fontFamily = ff),
                    labelLarge = baseTypography.labelLarge.copy(fontFamily = ff),
                    labelMedium = baseTypography.labelMedium.copy(fontFamily = ff),
                    labelSmall = baseTypography.labelSmall.copy(fontFamily = ff),
                )
            }
        }

        // Single borderless undecorated Window: ZERO flicker on F11 Fullscreen toggle!
        Window(
            onCloseRequest = { performCleanShutdown() },
            title = "Lyrisp",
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
            val isFloating = windowState.placement == WindowPlacement.Floating
            DisposableEffect(window) {
                awtWindowRef.set(window)
                singleInstanceFocusRef.set {
                    javax.swing.SwingUtilities.invokeLater {
                        if (windowState.isMinimized) windowState.isMinimized = false
                        window.isVisible = true
                        if (window is java.awt.Frame && (window.extendedState and java.awt.Frame.ICONIFIED) != 0) {
                            window.extendedState = window.extendedState and java.awt.Frame.ICONIFIED.inv()
                        }
                        window.toFront()
                        window.requestFocus()
                    }
                }
                runCatching { window.minimumSize = Dimension(640, 500) }
                val kfm = KeyboardFocusManager.getCurrentKeyboardFocusManager()
                val f11Dispatcher = KeyEventDispatcher { ev ->
                    val isMacFsShortcut = isMacOs && ev.keyCode == java.awt.event.KeyEvent.VK_F && ev.isMetaDown && ev.isControlDown
                    if (window.isActive && ev.id == java.awt.event.KeyEvent.KEY_PRESSED && (ev.keyCode == java.awt.event.KeyEvent.VK_F11 || isMacFsShortcut)) {
                        javax.swing.SwingUtilities.invokeLater { toggleFullscreen() }
                        true
                    } else {
                        false
                    }
                }
                kfm.addKeyEventDispatcher(f11Dispatcher)
                onDispose {
                    kfm.removeKeyEventDispatcher(f11Dispatcher)
                    awtWindowRef.compareAndSet(window, null)
                }
            }
            DisposableEffect(window, isFloating) {
                fun updateWindowShape() {
                    if (isMacOs) {
                        runCatching { window.shape = null }
                        return
                    }
                    runCatching {
                        window.shape = if (isFloating && window.width > 0 && window.height > 0) {
                            java.awt.geom.RoundRectangle2D.Double(
                                0.0,
                                0.0,
                                window.width.toDouble(),
                                window.height.toDouble(),
                                24.0,
                                24.0,
                            )
                        } else {
                            null
                        }
                    }
                }
                updateWindowShape()
                val listener = object : java.awt.event.ComponentAdapter() {
                    override fun componentResized(e: java.awt.event.ComponentEvent?) = updateWindowShape()
                }
                window.addComponentListener(listener)
                onDispose { window.removeComponentListener(listener) }
            }

            MaterialTheme(colorScheme = ZenithDarkColors, typography = lyrispTypography) {
                CompositionLocalProvider(
                    LocalPullToRefreshEnabled provides false,
                    LocalPcGraphicsConfig provides session.pcSettings.toGraphicsConfig(),
                    LocalAppLanguage provides session.pcSettings.appLanguage,
                ) {
                    val isFullscreen = windowState.placement == WindowPlacement.Fullscreen
                    val outerShape = if (isFloating) RoundedCornerShape(12.dp) else androidx.compose.ui.graphics.RectangleShape
                    BoxWithConstraints(
                        modifier = Modifier
                            .fillMaxSize()
                            .clip(outerShape)
                            .background(Color(0xFF08080C))
                            .then(
                                if (isFloating) {
                                    Modifier.border(0.75.dp, Color.White.copy(alpha = 0.14f), outerShape)
                                } else {
                                    Modifier
                                },
                            ),
                    ) {
                        ZenithOriginalApp(
                            session = session,
                            windowState = windowState,
                            onExitFullscreen = {
                                if (windowState.placement == WindowPlacement.Fullscreen) {
                                    applyMacFullscreen(false)
                                    runCatching { window.shape = null }
                                    windowState.placement = preFullscreenPlacement
                                }
                            },
                            onRegisterKeyHandler = { keyHandlerRef.set(it) },
                            onRegisterNewReleases = { newReleasesRef.set(it) },
                        )
                        ZenithWindowChrome(
                            windowState = windowState,
                            isFullscreen = isFullscreen,
                            onClose = { performCleanShutdown() },
                            modifier = Modifier.align(Alignment.TopCenter).zIndex(50f),
                        )
                        FloatingCenterNavPill(
                            session = session,
                            availableWidth = maxWidth,
                            onLoadNewReleases = { newReleasesRef.get()?.invoke() },
                            modifier = Modifier.align(Alignment.TopCenter).padding(top = 8.dp).zIndex(56f),
                        )
                        WindowResizeHandles(
                            window = window,
                            enabled = isFloating,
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
    val playAtIndexRef = remember { java.util.concurrent.atomic.AtomicReference<((Int, Boolean) -> Unit)?>(null) }
    var engineNextId by remember { mutableStateOf<String?>(null) }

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
        spatialLayout: String? = null,
        audioQuality: String? = null,
        smartDj: Boolean? = null,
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
                                automix_enabled = automix?.let { it && !session.karaokeMode && session.vocalVolume >= 0.98f },
                                automix_mode = automixMode,
                                automix_duration_sec = automixDurationSec,
                                vocal_volume = vocal?.toDouble(),
                                master_volume = volume?.toDouble(),
                                spatial_enabled = spatial,
                                spatial_layout = spatialLayout,
                                audio_quality = audioQuality,
                                smart_dj_enabled = smartDj,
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

    val effectiveAutomix = session.automixEnabled && !session.karaokeMode && session.vocalVolume >= 0.98f
    LaunchedEffect(effectiveAutomix, session.engineConnected) {
        if (session.engineConnected) {
            pushSettings(automix = effectiveAutomix)
        }
    }

    SideEffect {
        session.onSmartDjToggle = { enabled ->
            session.smartDjEnabled = enabled
            val next = session.pcSettings.copy(smartDjEnabled = enabled)
            session.pcSettings = next
            PcSettingsStore.save(next)
            pushSettings(smartDj = enabled)
        }
    }

    LaunchedEffect(
        session.engineConnected,
        session.pcSettings.automixEnabled,
        session.pcSettings.automixStyle,
        session.pcSettings.spatialEnabled,
        session.pcSettings.spatialLayout,
        session.pcSettings.audioQuality,
        session.pcSettings.smartDjEnabled,
    ) {
        if (session.engineConnected) {
            pushSettings(
                automix = session.pcSettings.automixEnabled,
                automixMode = session.pcSettings.automixStyle.id,
                automixDurationSec = session.pcSettings.automixStyle.autoDurationSec,
                spatial = session.spatialEnabled,
                spatialLayout = normalizeSpatialLayout(session.spatialLayout),
                audioQuality = session.audioQuality.id,
                smartDj = session.smartDjEnabled,
                preset = session.eqPreset,
                gains = session.eqGains,
                gains10 = session.eq10Gains,
                preamp = session.eqPreamp,
            )
        }
    }

    fun applySpotifyLibrary(lib: SpotifyLibraryData) {
        session.spotifyLikedSongs = lib.likedSongs
        session.spotifyPlaylists = lib.playlists
        session.spotifyDisplayName = lib.displayName
        if (lib.likedSongs.isNotEmpty()) {
            session.userPlaylists["Spotify Liked Songs"] = lib.likedSongs.toMutableList()
        }
        for (pl in lib.playlists) {
            if (pl.songs.isNotEmpty()) {
                session.userPlaylists["Spotify · ${pl.name}"] = pl.songs.toMutableList()
            }
        }
        val currentShelves = (session.homeState as? UiState.Success)?.data
        if (currentShelves != null && lib.likedSongs.isNotEmpty()) {
            val spShelf = HomeShelf(
                title = "Spotify Library",
                items = lib.likedSongs.take(20).map { s ->
                    ShelfItem(
                        title = s.title,
                        subtitle = s.artist,
                        thumbnailUrl = s.thumbnailUrl,
                        videoId = s.videoId,
                        browseId = null,
                    )
                },
            )
            val filtered = currentShelves.filterNot { it.title == "Spotify Library" }
            session.homeState = UiState.Success(listOf(spShelf) + filtered)
        }
    }

    fun loadHome() {
        scope.launch {
            session.homeState = UiState.Loading
            session.topPicksLoading = true
            val shelves = withContext(Dispatchers.IO) {
                runCatching { YtMusicRepository.home().getOrNull()?.shelves }.getOrNull()
            }
            if (shelves != null) {
                val spSongs = session.spotifyLikedSongs
                val merged = if (spSongs.isNotEmpty()) {
                    val spShelf = HomeShelf(
                        title = "Spotify Library",
                        items = spSongs.take(20).map { s ->
                            ShelfItem(
                                title = s.title,
                                subtitle = s.artist,
                                thumbnailUrl = s.thumbnailUrl,
                                videoId = s.videoId,
                                browseId = null,
                            )
                        },
                    )
                    listOf(spShelf) + shelves
                } else shelves
                session.homeState = UiState.Success(merged)
            } else {
                session.homeState = UiState.Error("Failed to load Home")
            }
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

    // Poll Python Audio Engine state (including seamless RAM track restore on startup/reconnect)
    LaunchedEffect(Unit) {
        var lastWatchdogTrackId: String? = null
        var restoredRamPlayerOpened = false

        fun buildRestoredQueueItem(deckObj: JsonObject, fallbackDurSec: Double = 0.0): QueueItem? {
            val tid = deckObj["track_id"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: return null
            val rawVid = deckObj["video_id"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
            val inferredVid = rawVid ?: tid.substringBeforeLast('_').takeIf { it.length in 6..20 } ?: tid
            val title = deckObj["title"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: "Playing Track"
            val artist = deckObj["artist"]?.jsonPrimitive?.contentOrNull.orEmpty()
            val rawArt = deckObj["album_art"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
            val art = rawArt ?: inferredVid.takeIf { Regex("^[A-Za-z0-9_-]{11}$").matches(it) }
                ?.let { "https://i.ytimg.com/vi/$it/hqdefault.jpg" }
            val albumName = deckObj["album_name"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
            val durSec = deckObj["duration_sec"]?.jsonPrimitive?.doubleOrNull?.takeIf { it > 0.0 }
                ?: deckObj["duration_ms"]?.jsonPrimitive?.longOrNull?.takeIf { it > 0L }?.let { it / 1000.0 }
                ?: fallbackDurSec
            val durText = if (durSec > 0.0) formatSec(durSec) else null
            return QueueItem(
                id = tid,
                song = Song(
                    videoId = inferredVid,
                    title = title,
                    artist = artist,
                    thumbnailUrl = art,
                    durationText = durText,
                    albumName = albumName,
                ),
                playable = deckObj["playable"]?.jsonPrimitive?.booleanOrNull ?: true,
                stemsReady = deckObj["stems_ready"]?.jsonPrimitive?.booleanOrNull ?: false,
                bpm = deckObj["bpm"]?.jsonPrimitive?.doubleOrNull?.takeIf { it > 0.0 },
                energy = deckObj["energy"]?.jsonPrimitive?.doubleOrNull,
                valence = deckObj["valence"]?.jsonPrimitive?.doubleOrNull,
                keyIdx = deckObj["key_idx"]?.jsonPrimitive?.intOrNull?.takeIf { it >= 0 },
                error = deckObj["error"]?.jsonPrimitive?.contentOrNull,
            )
        }

        while (true) {
            try {
                val text = withContext(Dispatchers.IO) { http.get("$ENGINE_URL/status").bodyAsText() }
                val obj = json.parseToJsonElement(text).jsonObject
                session.engineConnected = true
                engineSetupBanner = null
                engineSetupProgress = null
                session.engineWarmupProgress = (obj["warmup_progress"]?.jsonPrimitive?.doubleOrNull ?: 1.0).toFloat().coerceIn(0f, 1f)
                session.engineWarmupStage = obj["warmup_stage"]?.jsonPrimitive?.contentOrNull ?: "Ready"
                session.engineWarmupReady = obj["warmup_ready"]?.jsonPrimitive?.booleanOrNull ?: true
                session.editionName = obj["edition"]?.jsonPrimitive?.contentOrNull ?: "deluxe"
                session.proInstalled = obj["deluxe_installed"]?.jsonPrimitive?.booleanOrNull
                    ?: obj["pro_installed"]?.jsonPrimitive?.booleanOrNull ?: true
                val srvSmartDj = obj["smart_dj_enabled"]?.jsonPrimitive?.booleanOrNull
                if (srvSmartDj != null) {
                    session.smartDjEnabled = srvSmartDj
                } else if (session.proInstalled) {
                    session.smartDjEnabled = true
                }
                if (session.proInstalled && !session.editionName.equals("deluxe", ignoreCase = true) && session.pcSettings.smartDjEnabled) {
                    session.editionName = "deluxe"
                    session.smartDjEnabled = true
                    pushSettings(smartDj = true)
                }
                obj["spatial_effective_layout"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }?.let {
                    session.spatialEffectiveLayout = it
                }
                obj["spatial_detected_layout"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }?.let {
                    session.spatialDetectedLayout = it
                }
                session.bassLevel = (obj["bass_level"]?.jsonPrimitive?.doubleOrNull ?: 0.0).toFloat().coerceIn(0f, 1f)
                val endedId = obj["ended_id"]?.jsonPrimitive?.contentOrNull
                engineNextId = obj["next_id"]?.jsonPrimitive?.contentOrNull
                if (obj.containsKey("llm_consent")) {
                    session.llmConsentInstalled = obj["llm_consent"]?.jsonPrimitive?.booleanOrNull
                }
                val llmSetupObj = obj["llm_setup"]?.takeIf { it is JsonObject }?.jsonObject
                if (llmSetupObj != null) {
                    session.llmSetupRunning = llmSetupObj["running"]?.jsonPrimitive?.booleanOrNull ?: false
                    session.llmSetupStage = llmSetupObj["stage"]?.jsonPrimitive?.contentOrNull.orEmpty()
                }
                val mixCompletedSeq = obj["mix_completed_seq"]?.jsonPrimitive?.intOrNull ?: 0
                if (mixCompletedSeq > 0) {
                    val lastMixObj = obj["last_completed_mix"]?.takeIf { it is JsonObject }?.jsonObject
                    AutoMixFeedbackStore.noteMixCompleted(mixCompletedSeq, lastMixObj)
                    val prompt = AutoMixFeedbackStore.maybeCreatePrompt(
                        seq = mixCompletedSeq,
                        meta = lastMixObj,
                        enabled = session.pcSettings.automixFeedbackPromptEnabled,
                        alreadyOpen = session.activeFeedbackPrompt != null,
                    )
                    if (prompt != null) {
                        session.activeFeedbackPrompt = prompt
                    }
                }
                session.upgradeRunning = obj["upgrade_running"]?.jsonPrimitive?.booleanOrNull ?: false
                session.upgradeProgress = (obj["upgrade_progress"]?.jsonPrimitive?.doubleOrNull ?: 0.0).toFloat().coerceIn(0f, 1f)
                session.upgradeStage = obj["upgrade_stage"]?.jsonPrimitive?.contentOrNull ?: ""
                session.upgradeSpeed = obj["upgrade_speed"]?.jsonPrimitive?.contentOrNull ?: ""
                session.upgradeEta = obj["upgrade_eta"]?.jsonPrimitive?.contentOrNull ?: ""
                session.upgradeLogs = obj["upgrade_logs"]?.jsonArray?.mapNotNull { it.jsonPrimitive.contentOrNull } ?: emptyList()
                session.upgradeError = obj["upgrade_error"]?.jsonPrimitive?.contentOrNull
                session.deviceName = obj["device"]?.jsonPrimitive?.content ?: "cpu"
                session.activeOutputName = obj["output_name"]?.jsonPrimitive?.contentOrNull ?: "PC Audio"
                session.cueEngineName = obj["cue_engine"]?.jsonPrimitive?.contentOrNull ?: "CUE-DETR"
                val pipeObj = obj["pipeline"]?.takeIf { it is JsonObject }?.jsonObject
                if (pipeObj != null) {
                    session.pipelineSampleRate = pipeObj["sample_rate"]?.jsonPrimitive?.intOrNull ?: session.pipelineSampleRate
                    session.pipelineSourceRate = pipeObj["source_rate"]?.jsonPrimitive?.intOrNull ?: session.pipelineSourceRate
                    session.pipelineDecoder = pipeObj["decoder"]?.jsonPrimitive?.contentOrNull ?: session.pipelineDecoder
                    session.pipelineResamplerIo = pipeObj["resampler_io"]?.jsonPrimitive?.contentOrNull ?: session.pipelineResamplerIo
                    session.pipelineResamplerType = pipeObj["resampler_type"]?.jsonPrimitive?.contentOrNull ?: session.pipelineResamplerType
                    session.pipelinePcmFormat = pipeObj["pcm_format"]?.jsonPrimitive?.contentOrNull ?: session.pipelinePcmFormat
                    session.pipelineStereoExpandPct = pipeObj["stereo_expand_pct"]?.jsonPrimitive?.intOrNull ?: session.pipelineStereoExpandPct
                    session.pipelineOutputApi = pipeObj["output_api"]?.jsonPrimitive?.contentOrNull ?: session.pipelineOutputApi
                    session.pipelineBitExact = pipeObj["bit_exact"]?.jsonPrimitive?.booleanOrNull ?: session.pipelineBitExact
                    session.pipelineSourceName = pipeObj["source_name"]?.jsonPrimitive?.contentOrNull ?: session.pipelineSourceName
                    session.pipelineSourceFormat = pipeObj["source_format"]?.jsonPrimitive?.contentOrNull ?: session.pipelineSourceFormat
                    session.pipelineBitDepth = pipeObj["bit_depth"]?.jsonPrimitive?.contentOrNull ?: session.pipelineBitDepth
                    session.pipelineBitrateKbps = pipeObj["bitrate_kbps"]?.jsonPrimitive?.intOrNull ?: session.pipelineBitrateKbps
                    session.pipelinePcmRateKbps = pipeObj["pcm_data_rate_kbps"]?.jsonPrimitive?.intOrNull ?: session.pipelinePcmRateKbps
                    session.pipelineChannels = pipeObj["channels"]?.jsonPrimitive?.contentOrNull ?: session.pipelineChannels
                    session.pipelineResamplerCutoff = pipeObj["resampler_cutoff"]?.jsonPrimitive?.contentOrNull ?: session.pipelineResamplerCutoff
                    session.pipelineResamplerQuality = pipeObj["resampler_quality"]?.jsonPrimitive?.contentOrNull ?: session.pipelineResamplerQuality
                    pipeObj["gain_db"]?.jsonPrimitive?.doubleOrNull?.let { g ->
                        session.pipelineGainDbText = "%+.1f dB".format(g)
                    }
                    val lufs = pipeObj["measured_lufs"]?.jsonPrimitive?.doubleOrNull
                    session.pipelineMeasuredLufsText = if (lufs != null) "%.1f LUFS".format(lufs) else "—"
                    session.pipelineBuffersText = pipeObj["buffers_text"]?.jsonPrimitive?.contentOrNull ?: session.pipelineBuffersText
                    session.pipelineRoute = pipeObj["route"]?.jsonPrimitive?.contentOrNull ?: session.pipelineRoute
                    session.pipelineTransport = pipeObj["transport"]?.jsonPrimitive?.contentOrNull ?: session.pipelineTransport
                    session.pipelineDirectText = pipeObj["direct_text"]?.jsonPrimitive?.contentOrNull ?: session.pipelineDirectText
                    session.pipelineSystemText = pipeObj["system_text"]?.jsonPrimitive?.contentOrNull ?: session.pipelineSystemText
                    session.pipelineFallbackText = pipeObj["fallback_text"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
                }
                val deckAObj = obj["deck_a"]?.takeIf { it is JsonObject }?.jsonObject
                val currentTrackObj = obj["current_track"]?.takeIf { it is JsonObject }?.jsonObject
                val activeRamObj = deckAObj ?: currentTrackObj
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
                val deckAId = activeRamObj?.get("track_id")?.jsonPrimitive?.contentOrNull
                val deckBObj = obj["deck_b"]?.takeIf { it is JsonObject }?.jsonObject
                val deckBId = deckBObj?.get("track_id")?.jsonPrimitive?.contentOrNull
                session.mixProgress = (obj["mix_progress"]?.jsonPrimitive?.doubleOrNull ?: 0.0).toFloat()
                if (System.currentTimeMillis() > session.seekHoldUntilMs) {
                    session.positionSec = obj["position_sec"]?.jsonPrimitive?.doubleOrNull
                        ?: obj["position_ms"]?.jsonPrimitive?.longOrNull?.let { it / 1000.0 }
                        ?: 0.0
                }
                session.durationSec = obj["duration_sec"]?.jsonPrimitive?.doubleOrNull
                    ?: obj["duration_ms"]?.jsonPrimitive?.longOrNull?.let { it / 1000.0 }
                    ?: 0.0

                // Auto-restore active track from engine.py RAM when reconnecting or launching with background audio running
                val activeRamPlayable = activeRamObj?.get("playable")?.jsonPrimitive?.booleanOrNull ?: false
                val hasActiveRamTrack = activeRamObj != null && !deckAId.isNullOrBlank() &&
                    (session.isPlaying || nowMixing || activeRamPlayable || session.durationSec > 0.5)
                if (hasActiveRamTrack && session.pendingPlayIdx == null && session.queue.none { it.id == deckAId }) {
                    val restoredA = buildRestoredQueueItem(activeRamObj, session.durationSec)
                    if (restoredA != null) {
                        val wasEmptyUi = session.queue.isEmpty() || session.currentIndex < 0
                        if (wasEmptyUi) {
                            session.queue.add(0, restoredA)
                            session.currentIndex = 0
                        } else {
                            val insertPos = (session.currentIndex + 1).coerceIn(0, session.queue.size)
                            session.queue.add(insertPos, restoredA)
                            session.currentIndex = insertPos
                        }
                        session.requested.add(restoredA.id)
                        session.playedNormalizedTitles.add(normalizeSongTitle(restoredA.song.title))
                        session.onDeckTrackActivated(restoredA)
                        if (deckBObj != null && !deckBId.isNullOrBlank() && deckBId != restoredA.id && session.queue.none { it.id == deckBId }) {
                            buildRestoredQueueItem(deckBObj)?.let { restoredB ->
                                val nextPos = (session.currentIndex + 1).coerceIn(0, session.queue.size)
                                session.queue.add(nextPos, restoredB)
                                session.requested.add(restoredB.id)
                            }
                        }
                        obj["vocal_volume"]?.jsonPrimitive?.doubleOrNull?.let { v ->
                            session.vocalVolume = v.toFloat().coerceIn(0f, 1f)
                        }
                        obj["master_volume"]?.jsonPrimitive?.doubleOrNull?.let { v ->
                            session.masterVolume = v.toFloat().coerceIn(0f, 1f)
                        }
                        obj["automix_enabled"]?.jsonPrimitive?.booleanOrNull?.let { am ->
                            session.automixEnabled = am
                        }
                        if (wasEmptyUi && !restoredRamPlayerOpened && (session.isPlaying || nowMixing)) {
                            restoredRamPlayerOpened = true
                            session.playerOpen = true
                        }
                    }
                }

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

                if (deckAId != null && session.pendingPlayIdx == null && !session.isMixing) {
                    val idx = session.queue.indexOfFirst { it.id == deckAId }
                    if (idx >= 0) {
                        val activeQueueItem = session.queue[idx]
                        if (session.isPlaying || session.positionSec > 0.05) {
                            session.onDeckTrackActivated(activeQueueItem)
                        }
                        if (idx != session.currentIndex && session.currentIndex >= 0) {
                            session.trackSwitchDirection = if (idx < session.currentIndex) -1f else 1f
                        }
                        if (session.autoplayEnabled && idx > 0) {
                            // Never push skipped/unplayed intermediate queue items into history!
                            repeat(idx) {
                                if (session.queue.isNotEmpty()) session.queue.removeAt(0)
                            }
                            session.currentIndex = 0
                        } else {
                            session.currentIndex = idx
                        }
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
                        val energy = info["energy"]?.jsonPrimitive?.doubleOrNull
                        val valence = info["valence"]?.jsonPrimitive?.doubleOrNull
                        val keyIdx = info["key_idx"]?.jsonPrimitive?.intOrNull
                        val err = info["error"]?.jsonPrimitive?.contentOrNull
                        if (stems != item.stemsReady || playable != item.playable || bpm != item.bpm ||
                            energy != item.energy || valence != item.valence || keyIdx != item.keyIdx || err != item.error
                        ) {
                            session.queue[i] = item.copy(
                                stemsReady = stems,
                                playable = playable,
                                bpm = bpm,
                                energy = energy,
                                valence = valence,
                                keyIdx = keyIdx,
                                error = err,
                            )
                        }
                    }
                }

                // Queue Auto-Advance Watchdog: cleanly advance if track reached EOF without automatic Deck B promotion
                val curIdx = session.currentIndex
                val dur = session.durationSec
                val pos = session.positionSec
                if (session.isPlaying && dur > 2.0 && pos < dur - 2.0) {
                    lastWatchdogTrackId = null
                }
                val endedMatch = endedId != null && deckAId != null && endedId == deckAId
                val atEnd = endedMatch || (dur > 2.0 && pos >= dur - 0.6)
                if (!session.isPlaying && !session.isMixing && session.pendingPlayIdx == null &&
                    curIdx >= 0 && atEnd && deckAId != null && deckAId != lastWatchdogTrackId
                ) {
                    if (session.repeatMode == RepeatMode.ONE) {
                        lastWatchdogTrackId = deckAId
                        session.seekHoldUntilMs = System.currentTimeMillis() + 900L
                        session.positionSec = 0.0
                        pushSettings(seekSec = 0.0, paused = false)
                    } else if (session.karaokeMode) {
                        // In Karaoke Mode: strictly play ONLY from karaokeQueue; stop at end if empty!
                        if (session.karaokeQueue.isNotEmpty()) {
                            val nextKaraoke = session.karaokeQueue.removeAt(0)
                            val insertIdx = (curIdx + 1).coerceIn(0, session.queue.size)
                            session.queue.add(insertIdx, nextKaraoke)
                            lastWatchdogTrackId = deckAId
                            playAtIndexRef.get()?.invoke(insertIdx, true)
                        } else if (endedMatch) {
                            lastWatchdogTrackId = deckAId
                            session.lastPlayedDeckItem?.takeIf { it.id == deckAId }?.let { session.recordHistory(it) }
                        }
                    } else if (curIdx + 1 < session.queue.size) {
                        val nextPlayableIdx = ((curIdx + 1) until session.queue.size)
                            .firstOrNull { session.queue[it].error == null }
                        if (nextPlayableIdx != null) {
                            lastWatchdogTrackId = deckAId
                            playAtIndexRef.get()?.invoke(nextPlayableIdx, true)
                        } else if (endedMatch) {
                            lastWatchdogTrackId = deckAId
                            session.lastPlayedDeckItem?.takeIf { it.id == deckAId }?.let { session.recordHistory(it) }
                        }
                    } else if (session.repeatMode == RepeatMode.ALL && session.queue.isNotEmpty()) {
                        val wrapIdx = session.queue.indices.firstOrNull { session.queue[it].error == null }
                        if (wrapIdx != null) {
                            lastWatchdogTrackId = deckAId
                            playAtIndexRef.get()?.invoke(wrapIdx, true)
                        }
                    } else if (endedMatch) {
                        lastWatchdogTrackId = deckAId
                        session.lastPlayedDeckItem?.takeIf { it.id == deckAId }?.let { session.recordHistory(it) }
                    }
                }
            } catch (_: Exception) {
                session.engineConnected = false
                session.engineWarmupReady = false
                session.engineWarmupStage = "Starting Audio Engine..."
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
        val customLines = withContext(Dispatchers.IO) { loadCustomWordSyncedLyrics(song.videoId) }
        if (customLines != null) {
            session.lyrics = customLines
            session.lyricsSource = LyricsSource.offered.firstOrNull()
            session.loadedLyricsKey = key
            session.romanizedLines = emptyList()
            session.romanizedKey = null
            session.translatedLines = emptyList()
            session.translatedKey = null
            session.lyricsLoading = false
            return@LaunchedEffect
        }
        val chosen = session.lyricsPrefs.lyricsSource
        var res = withContext(Dispatchers.IO) {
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
        // Fallback: if pinned single provider returned empty or mismatched duration, search all providers
        if (chosen != null && (res == null || res.lines.isEmpty() || !MissingLyricsStore.isLyricsDurationPlausible(res.lines, knownDurationMsForLyrics))) {
            val fallbackRes = withContext(Dispatchers.IO) {
                runCatching {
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
                }.getOrNull()
            }
            if (fallbackRes != null && fallbackRes.lines.isNotEmpty()) {
                res = fallbackRes
            }
        }
        val rawLines = res?.lines ?: emptyList()
        if (rawLines.isEmpty()) {
            session.lyrics = emptyList()
            session.lyricsSource = null
            session.loadedLyricsKey = null
            withContext(Dispatchers.IO) {
                MissingLyricsStore.recordMissing(song, knownDurationMsForLyrics, "NO_LYRICS")
            }
        } else if (!MissingLyricsStore.isLyricsDurationPlausible(rawLines, knownDurationMsForLyrics)) {
            session.lyrics = emptyList()
            session.lyricsSource = null
            session.loadedLyricsKey = null
            withContext(Dispatchers.IO) {
                MissingLyricsStore.recordMissing(song, knownDurationMsForLyrics, "MISMATCH_DURATION")
            }
        } else {
            session.lyrics = rawLines
            session.lyricsSource = res?.source
            session.loadedLyricsKey = key
            val hasAnyTiming = rawLines.any { it.timeMs > 0L || it.isWordSynced }
            val hasWordSync = rawLines.any { it.isWordSynced }
            if (!hasAnyTiming) {
                withContext(Dispatchers.IO) {
                    MissingLyricsStore.recordMissing(song, knownDurationMsForLyrics, "NO_TIMING")
                }
                if (session.pcSettings.onlineSyncEnabled) {
                    scope.launch {
                        uploadLyricsDraftToDb(song, rawLines, session.pcSettings.telemetrySyncUrl, isSynced = false)
                    }
                }
            } else if (!hasWordSync) {
                withContext(Dispatchers.IO) {
                    MissingLyricsStore.recordMissing(song, knownDurationMsForLyrics, "NO_WORD_SYNC")
                }
            }
        }
        session.romanizedLines = emptyList()
        session.romanizedKey = null
        session.translatedLines = emptyList()
        session.translatedKey = null
        session.lyricsLoading = false
    }

    // Independent Pronunciation Loader (prefers local Ollama LLM for natural English phonetics when enabled)
    LaunchedEffect(
        session.lyrics,
        session.showPronunciation,
        session.lyricsPrefs.pronunciationProvider,
        session.pcSettings.enableLocalLlm,
    ) {
        val song = session.currentItem?.song ?: return@LaunchedEffect
        if (!session.showPronunciation || session.lyrics.isEmpty()) return@LaunchedEffect
        val pKey = "${song.videoId}|${session.lyricsSource?.name}|${session.lyricsPrefs.pronunciationProvider.id}|${session.lyrics.size}"
        if (session.romanizedKey == pKey && session.romanizedLines.isNotEmpty()) return@LaunchedEffect
        val llmPron = if (session.lyricsPrefs.pronunciationProvider == PronunciationProviderOption.AI_PHONETICS) {
            withContext(Dispatchers.IO) {
                runCatching {
                    val payload = TranslateLyricsPayload(
                        lines = session.lyrics.map { TranslateLineIn(it.timeMs, it.text) },
                        target_lang = "en",
                        target_lang_name = "English",
                        song_title = song.title,
                        song_artist = song.artist,
                        enable_local_llm = true,
                        llm_endpoint = session.pcSettings.localLlmEndpoint,
                        llm_model = session.pcSettings.localLlmModel,
                        video_id = song.videoId,
                        include_pron = true,
                    )
                    val respText = http.post("$ENGINE_URL/pronounce_lyrics") {
                        contentType(ContentType.Application.Json)
                        setBody(json.encodeToString(TranslateLyricsPayload.serializer(), payload))
                    }.bodyAsText()
                    val root = json.parseToJsonElement(respText).jsonObject
                    if (root["ok"]?.jsonPrimitive?.booleanOrNull == true) {
                        val arr = root["lines"]?.jsonArray
                        if (arr != null && arr.isNotEmpty()) {
                            session.lyrics.mapIndexed { i, orig ->
                                val txt = arr.getOrNull(i)?.jsonObject?.get("text")?.jsonPrimitive?.contentOrNull
                                    ?.takeIf { it.isNotBlank() } ?: orig.text
                                orig.copy(text = txt)
                            }
                        } else null
                    } else null
                }.getOrNull()
            }
        } else null

        if (llmPron != null && llmPron.isNotEmpty()) {
            session.romanizedLines = llmPron
            session.romanizedKey = pKey
        } else {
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
        val tKey = "${song.videoId}|${session.lyricsSource?.name}|${session.lyricsPrefs.translationProvider.id}|$targetLang|${session.pcSettings.enableLocalLlm}|${session.pcSettings.localLlmEndpoint}|${session.pcSettings.localLlmModel}|${session.lyricsPrefs.aiProvider.id}|${session.lyricsPrefs.aiApiKey.hashCode()}|${session.lyrics.size}"
        if (session.translatedKey == tKey && session.translatedLines.isNotEmpty()) return@LaunchedEffect

        // Prefer backend router: SQLite -> Firebase Approved DB -> (if Option 1) Local LLM -> Google Translate
        val backendResult = run {
            withContext(Dispatchers.IO) {
                runCatching {
                    val geminiKey = if (session.lyricsPrefs.aiProvider == AiProvider.GEMINI) {
                        session.lyricsPrefs.aiApiKey.trim().takeIf { it.isNotEmpty() }
                    } else null
                    val payload = TranslateLyricsPayload(
                        lines = session.lyrics.map { TranslateLineIn(it.timeMs, it.text) },
                        target_lang = targetLang,
                        target_lang_name = targetLangName,
                        song_title = song.title,
                        song_artist = song.artist,
                        force_google = (session.lyricsPrefs.translationProvider == TranslationProviderOption.GOOGLE_TRANSLATE),
                        enable_local_llm = (session.lyricsPrefs.translationProvider == TranslationProviderOption.AI_CONTEXT),
                        llm_endpoint = session.pcSettings.localLlmEndpoint,
                        llm_model = session.pcSettings.localLlmModel,
                        video_id = song.videoId,
                        gemini_api_key = geminiKey,
                        telemetry_url = session.pcSettings.telemetrySyncUrl,
                        include_pron = false,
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
                    val pronArr = root["pron_lines"]?.jsonArray
                    val pronMapped = if (pronArr != null && pronArr.isNotEmpty()) {
                        session.lyrics.mapIndexed { i, orig ->
                            val pron = pronArr.getOrNull(i)?.jsonObject?.get("text")?.jsonPrimitive?.contentOrNull
                                ?.takeIf { it.isNotBlank() } ?: orig.text
                            orig.copy(text = pron)
                        }
                    } else null
                    Triple(provider, mapped, pronMapped)
                }.getOrNull()
            }
        }

        if (backendResult != null && backendResult.second.isNotEmpty()) {
            session.activeTranslatorLabel = backendResult.first
            session.translatedLines = backendResult.second
            if (backendResult.third != null && session.romanizedLines.isEmpty()) {
                session.romanizedLines = backendResult.third!!
            }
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

    // Animated Artwork Canvas Loader (OFF by default unless enabled in settings)
    LaunchedEffect(session.currentItem?.song?.videoId, session.currentItem?.song?.albumName, session.pcSettings.enableAnimatedCanvas) {
        val song = session.currentItem?.song
        if (song == null || !session.pcSettings.enableAnimatedCanvas) {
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
                val urls = listOfNotNull(art.url, art.fallbackUrl).filter { it.isNotBlank() }.distinct()
                for (candidate in urls) {
                    val enc = URLEncoder.encode(candidate, "UTF-8")
                    val resp = runCatching { http.get("$ENGINE_URL/canvas?url=$enc") }.getOrNull() ?: continue
                    if (!resp.status.isSuccess()) continue
                    val meta = runCatching { json.parseToJsonElement(resp.bodyAsText()).jsonObject }.getOrNull() ?: continue
                    val key = meta["key"]?.jsonPrimitive?.contentOrNull ?: continue
                    val count = meta["frames"]?.jsonPrimitive?.intOrNull ?: 0
                    val fps = meta["fps"]?.jsonPrimitive?.intOrNull ?: 15
                    if (count < 4) continue
                    val cappedCount = count.coerceAtMost(120)
                    val imgs = ArrayList<ImageBitmap>(cappedCount)
                    var decodedRgbaBytes = 0L
                    val maxCanvasRgbaBytes = 64L * 1024L * 1024L // Hard 64 MB native RAM budget prevents Skia std::bad_alloc crash
                    for (i in 1..cappedCount) {
                        ensureActive()
                        if (decodedRgbaBytes >= maxCanvasRgbaBytes) break
                        val bytes = runCatching { http.get("$ENGINE_URL/canvas_frame/$key/$i").readRawBytes() }.getOrNull() ?: continue
                        // Validate non-empty bounded JPEG/PNG payload before touching native Skia decoder
                        val validHeader = bytes.size in 64..1_500_000 && (
                            (bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte()) ||
                                (bytes[0] == 0x89.toByte() && bytes[1] == 0x50.toByte())
                            )
                        if (!validHeader) continue
                        val bmp = runCatching {
                            SkiaImage.makeFromEncoded(bytes).use { skImg ->
                                if (skImg.width <= 0 || skImg.height <= 0 || skImg.width > 640 || skImg.height > 640) {
                                    null
                                } else {
                                    val approxBytes = skImg.width.toLong() * skImg.height.toLong() * 4L
                                    if (decodedRgbaBytes + approxBytes > maxCanvasRgbaBytes) {
                                        null
                                    } else {
                                        val converted = skImg.toComposeImageBitmap()
                                        if (converted.width > 0 && converted.height > 0) {
                                            decodedRgbaBytes += approxBytes
                                            converted
                                        } else null
                                    }
                                }
                            }
                        }.getOrNull()
                        if (bmp != null) imgs.add(bmp)
                    }
                    if (imgs.size >= 4) return@runCatching fps to imgs
                }
                null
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
            var resolvedSong = item.song
            if (resolvedSong.videoId.startsWith("sp:")) {
                val match = runCatching {
                    YtMusicRepository.search("${resolvedSong.title} ${resolvedSong.artist}", SearchFilter.SONGS)
                        .getOrDefault(emptyList())
                        .mapNotNull { r -> (r as? SearchResult.Track)?.song ?: (r as? SearchResult.TopTrack)?.song }
                        .firstOrNull { it.videoId.isNotBlank() }
                }.getOrNull()
                if (match == null) {
                    session.requested.remove(item.id)
                    withContext(Dispatchers.Main) {
                        val qIdx = session.queue.indexOfFirst { it.id == item.id }
                        if (qIdx >= 0) {
                            session.queue[qIdx] = session.queue[qIdx].copy(error = "No YouTube match for ${resolvedSong.title}")
                        }
                    }
                    return@launch
                }
                resolvedSong = resolvedSong.copy(
                    videoId = match.videoId,
                    thumbnailUrl = resolvedSong.thumbnailUrl ?: match.thumbnailUrl,
                )
                withContext(Dispatchers.Main) {
                    val qIdx = session.queue.indexOfFirst { it.id == item.id }
                    if (qIdx >= 0) {
                        session.queue[qIdx] = session.queue[qIdx].copy(song = resolvedSong)
                    }
                }
            }
            val streamUrl = withTimeoutOrNull(4500) {
                runCatching { StreamResolver.resolve(resolvedSong.videoId) }.getOrNull()
            }
            val source = streamUrl ?: "https://music.youtube.com/watch?v=${resolvedSong.videoId}"
            val ok = runCatching {
                val resp = http.post("$ENGINE_URL/prepare") {
                    contentType(ContentType.Application.Json)
                    setBody(
                        json.encodeToString(
                            PreparePayload.serializer(),
                            PreparePayload(
                                track_id = item.id,
                                source = source,
                                video_id = resolvedSong.videoId,
                                title = resolvedSong.title,
                                artist = resolvedSong.artist,
                                album_art = resolvedSong.thumbnailUrl.orEmpty(),
                                album_name = resolvedSong.albumName.orEmpty(),
                            ),
                        ),
                    )
                }
                resp.status.value in 200..299
            }.getOrDefault(false)
            if (!ok) session.requested.remove(item.id)
        }
    }

    fun advanceSlidingWindow(newIdx: Int): Int {
        // Non-destructive 20-track Playlist array: never delete played items from session.queue;
        // History copies played items via onDeckTrackActivated() while the playlist array stays intact.
        if (newIdx !in session.queue.indices) return newIdx
        session.currentIndex = newIdx
        return newIdx
    }

    fun recordEarlySkipAndRerank() {
        AutoMixFeedbackStore.checkAndRecordEarlySkipIfWithin10s()?.let { skippedPrompt ->
            OnlineTelemetrySync.enqueueMixEvent(
                prompt = skippedPrompt,
                rating = -1,
                skipEarly = true,
                syncUrl = session.pcSettings.telemetrySyncUrl,
                enabled = session.pcSettings.onlineSyncEnabled,
            )
        }
        val cur = session.currentItem ?: return
        if (session.positionSec !in 2.0..30.0) return
        session.recordEarlySkip(cur.song)
        val rerankStart = (session.currentIndex + 4).coerceAtLeast(4)
        if (session.pcSettings.smartShuffleStepB && session.queue.size > rerankStart) {
            val recentArtists = (session.queue.drop(session.currentIndex.coerceAtLeast(0)).take(4).map { it.song.artist.trim().lowercase() } +
                session.history.take(5).map { it.song.artist.trim().lowercase() }).filter { it.isNotBlank() }
            val tail = session.queue.subList(rerankStart, session.queue.size).toList()
            val ranked = tail
                .map { q ->
                    val s = SmartShuffleScorer.scoreCandidate(
                        candidate = q.song,
                        seed = cur.song,
                        seedBpm = cur.bpm,
                        candidateBpm = q.bpm,
                        recentArtists = recentArtists,
                        skippedArtistPenalties = session.skippedArtistPenalties,
                        recentSkippedVideoIds = session.recentSkippedVideoIds,
                        stepBEnabled = true,
                        seedEnergy = cur.energy,
                        candidateEnergy = q.energy,
                        seedValence = cur.valence,
                        candidateValence = q.valence,
                        diverseArtistMode = (session.playlistStyleMode == "vibe_spread"),
                    )
                    q to (if (s.isFinite()) s else 0f)
                }
                .sortedByDescending { it.second }
                .map { it.first }
            for (i in ranked.indices) {
                session.queue[rerankStart + i] = ranked[i]
            }
        }
    }

    fun playAtIndex(targetIdx: Int, autoAdvance: Boolean = false, skipAttempts: Int = 0) {
        val entry = session.queue.getOrNull(targetIdx) ?: return
        if (!autoAdvance && targetIdx > session.currentIndex && session.currentIndex >= 0) {
            recordEarlySkipAndRerank()
        }
        playJob?.cancel()
        session.playbackError = null
        session.playedNormalizedTitles.add(normalizeSongTitle(entry.song.title))
        if (session.currentIndex >= 0 && targetIdx != session.currentIndex) {
            session.trackSwitchDirection = if (targetIdx < session.currentIndex) -1f else 1f
        }
        val singActive = session.vocalVolume < 0.98f
        val shouldSmoothSwitch = !autoAdvance && session.automixEnabled && !singActive && session.pcSettings.forceMixOnTrackChange &&
            session.isPlaying && session.currentItem != null && session.currentIndex != targetIdx
        val activeIdx = if (!shouldSmoothSwitch) {
            val shifted = advanceSlidingWindow(targetIdx)
            session.pendingPlayIdx = shifted
            session.currentIndex = shifted
            shifted
        } else {
            session.pendingPlayIdx = targetIdx
            targetIdx
        }

        val activeEntry = session.queue.getOrNull(activeIdx) ?: return
        val resetEntry = if (activeEntry.error != null) activeEntry.copy(error = null) else activeEntry
        if (resetEntry !== activeEntry) session.queue[activeIdx] = resetEntry
        // Ensure evicted History tracks get re-prepared cleanly
        prepareTrack(resetEntry, forceRetry = !resetEntry.playable || activeEntry.error != null)

        playJob = scope.launch {
            var waitedForStemsMs = 0
            repeat(300) { attempt ->
                val curIdx = if (shouldSmoothSwitch) targetIdx else activeIdx
                val cur = session.queue.getOrNull(curIdx) ?: run {
                    session.pendingPlayIdx = null
                    return@launch
                }
                if (cur.error != null) {
                    val cleanErr = cur.error.replace(Regex("https?://\\S+"), "").trim().take(150)
                    session.playbackError = "เล่นไม่ได้ (${cur.song.title}): $cleanErr"
                    session.pendingPlayIdx = null
                    if (autoAdvance && skipAttempts < 5) {
                        val nextCandidate = ((curIdx + 1) until session.queue.size)
                            .firstOrNull { session.queue[it].error == null }
                        if (nextCandidate != null) {
                            playAtIndex(nextCandidate, autoAdvance = true, skipAttempts = skipAttempts + 1)
                        }
                    }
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
                                val nextId = ((curIdx + 1) until session.queue.size)
                                    .firstOrNull { session.queue[it].error == null }
                                    ?.let { session.queue[it].id }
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
                        session.queue[curIdx] = cur.copy(playable = false, stemsReady = false)
                        session.requested.remove(cur.id)
                        prepareTrack(cur, forceRetry = true)
                        delay(180)
                        return@repeat
                    }
                    val played = statusCode in 200..299
                    if (!played) {
                        session.playbackError = "เชื่อมต่อ Audio Engine ไม่ได้ (${cur.song.title})"
                    } else {
                        session.onDeckTrackActivated(cur)
                        if (shouldSmoothSwitch) {
                            session.mixingFromSong = session.currentItem?.song
                            val shifted = advanceSlidingWindow(curIdx)
                            session.currentIndex = shifted
                            session.loadedLyricsKey = null
                        }
                    }
                    if (!shouldSmoothSwitch) delay(300)
                    session.pendingPlayIdx = null
                    return@launch
                }
                delay(150)
            }
            session.playbackError = "โหลดเพลงไม่สำเร็จ (${entry.song.title}) — หมดเวลา"
            session.pendingPlayIdx = null
            if (autoAdvance && skipAttempts < 5) {
                val curIdx = if (shouldSmoothSwitch) targetIdx else activeIdx
                val nextCandidate = ((curIdx + 1) until session.queue.size)
                    .firstOrNull { session.queue[it].error == null }
                if (nextCandidate != null) {
                    playAtIndex(nextCandidate, autoAdvance = true, skipAttempts = skipAttempts + 1)
                }
            }
        }
    }

    SideEffect {
        playAtIndexRef.set { idx, auto -> playAtIndex(idx, autoAdvance = auto) }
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
        if (session.karaokeMode) {
            if (session.karaokeQueue.isEmpty()) return
            val nextKaraoke = session.karaokeQueue.removeAt(0)
            val insertIdx = (session.currentIndex + 1).coerceIn(0, session.queue.size)
            session.queue.add(insertIdx, nextKaraoke)
            playAtIndex(insertIdx)
            return
        }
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
        AutoMixFeedbackStore.checkAndRecordEarlySkipIfWithin10s()?.let { skippedPrompt ->
            OnlineTelemetrySync.enqueueMixEvent(
                prompt = skippedPrompt,
                rating = -1,
                skipEarly = true,
                syncUrl = session.pcSettings.telemetrySyncUrl,
                enabled = session.pcSettings.onlineSyncEnabled,
            )
        }
        if (session.queue.isEmpty() && session.history.isEmpty()) return
        if (session.positionSec > 4.0) {
            pushSettings(seekSec = 0.0)
            return
        }
        if (session.currentIndex == 0 && session.history.isNotEmpty()) {
            val prev = session.history.removeAt(0)
            session.suppressNextOutgoingHistory = true
            session.queue.add(0, prev)
            session.currentIndex = 0
            playAtIndex(0)
            return
        }
        val prevIdx = when {
            session.currentIndex > 0 -> session.currentIndex - 1
            session.repeatMode == RepeatMode.ALL && session.queue.isNotEmpty() -> session.queue.lastIndex
            else -> 0
        }
        playAtIndex(prevIdx)
    }

    fun enqueueAndPlay(song: Song, playNow: Boolean) {
        if (playNow) {
            session.playlistStyleMode = if (kotlin.random.Random.nextBoolean()) "vibe_spread" else "classic_related"
        }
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
                val songRows = runCatching {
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
                val videoRows = runCatching {
                    YtMusicRepository.search(t, SearchFilter.VIDEOS)
                        .getOrDefault(emptyList())
                        .mapNotNull { row ->
                            when (row) {
                                is SearchResult.TopTrack -> row.song
                                is SearchResult.Track -> row.song
                                else -> null
                            }
                        }
                }.getOrDefault(emptyList())
                val seenIds = HashSet<String>(songRows.size + videoRows.size)
                (songRows + videoRows).filter { it.videoId.isNotBlank() && seenIds.add(it.videoId) }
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

    // 5-second listening stats ticker (flushes on track changes & window close)
    LaunchedEffect(session.isPlaying, session.currentItem?.id) {
        val activeSong = session.currentItem?.song
        if (activeSong != null) {
            DesktopListeningStats.flush()
        }
        if (!session.isPlaying || activeSong == null) return@LaunchedEffect
        var recordedNewPlay = false
        while (true) {
            delay(5_000L)
            DesktopListeningStats.recordTick(
                song = activeSong,
                deltaMs = 5_000L,
                isNewPlay = !recordedNewPlay,
            )
            recordedNewPlay = true
            session.statsRefreshTick++
        }
    }

    // Quiet background anonymous telemetry sync (every 10 minutes while enabled)
    LaunchedEffect(session.pcSettings.onlineSyncEnabled, session.pcSettings.telemetrySyncUrl) {
        if (!session.pcSettings.onlineSyncEnabled) return@LaunchedEffect
        delay(60_000L)
        while (true) {
            OnlineTelemetrySync.syncNow(session.pcSettings.telemetrySyncUrl) {}
            delay(10 * 60_000L)
        }
    }

    // 18-second auto-dismiss for non-blocking AutoMix feedback toast
    LaunchedEffect(session.activeFeedbackPrompt?.seq) {
        val seq = session.activeFeedbackPrompt?.seq ?: return@LaunchedEffect
        delay(18_000L)
        if (session.activeFeedbackPrompt?.seq == seq) {
            session.activeFeedbackPrompt = null
        }
    }

    fun runCheckUpdates() {
        scope.launch {
            session.updateCheckStatus = "Checking for updates..."
            val (upd, msg) = withContext(Dispatchers.IO) {
                DesktopUpdater.checkForUpdates(session.pcSettings.telemetrySyncUrl, session.isDeluxeEdition)
            }
            session.availableUpdate = upd
            session.updateCheckStatus = msg
        }
    }

    fun runInstallUpdate(upd: AppUpdateInfo) {
        if (session.updateDownloading) return
        session.updateDownloading = true
        session.updateDownloadProgress = 0.05f
        scope.launch {
            val res = withContext(Dispatchers.IO) {
                DesktopUpdater.applyHotPatchAndOrUpdate(upd) { prog, msg ->
                    scope.launch {
                        session.updateDownloadProgress = prog
                        session.updateCheckStatus = msg
                    }
                }
            }
            session.updateDownloading = false
            res.onSuccess { msg ->
                session.updateCheckStatus = msg
                session.availableUpdate = null
            }.onFailure { err ->
                session.updateCheckStatus = "Update failed: ${err.message ?: "error"}"
            }
        }
    }

    // Auto-load saved Spotify session & sync on startup
    LaunchedEffect(Unit) {
        val savedSp = withContext(Dispatchers.IO) { SpotifyClient.load() }
        session.spotifyClientId = savedSp.clientId
        session.spotifyDisplayName = savedSp.displayName
        session.spotifySignedIn = savedSp.isConnected
        if (savedSp.isConnected) {
            session.spotifySyncing = true
            val res = SpotifyClient.syncLibrary(savedSp)
            session.spotifySyncing = false
            res.onSuccess { lib ->
                applySpotifyLibrary(lib)
                session.spotifyStatus = "Synced ${lib.likedSongs.size} liked + ${lib.playlists.size} playlists"
            }.onFailure { err ->
                session.spotifyStatus = "Spotify sync error: ${err.message}"
            }
        }
    }

    // Non-blocking startup update check (4s after launch)
    LaunchedEffect(Unit) {
        delay(4_000L)
        val (upd, msg) = withContext(Dispatchers.IO) {
            DesktopUpdater.checkForUpdates(session.pcSettings.telemetrySyncUrl, session.isDeluxeEdition)
        }
        session.availableUpdate = upd
        session.updateCheckStatus = msg
    }

    // Smart Sliding-Window AutoPlay (Up Next 10 + History 50 + SmartShuffleScorer + 1+3 Preload)
    LaunchedEffect(session.currentIndex, session.queue.size, session.autoplayEnabled, session.engineConnected) {
        val cur = session.queue.getOrNull(session.currentIndex) ?: return@LaunchedEffect
        prepareTrack(cur)
        session.playedNormalizedTitles.add(normalizeSongTitle(cur.song.title))

        val upcomingCount = (session.queue.size - 1 - session.currentIndex).coerceAtLeast(0)
        if (session.autoplayEnabled && upcomingCount < 11) {
            val targetQueueSize = (session.currentIndex + 20).coerceAtLeast(20)
            val seedCandidates = buildList {
                add(cur.song.videoId)
                session.queue.lastOrNull()?.song?.videoId?.let { add(it) }
                session.history.firstOrNull()?.song?.videoId?.let { add(it) }
            }.filter { it.isNotBlank() }.distinct()
            val seedId = seedCandidates.firstOrNull { it != session.lastRadioSeed } ?: cur.song.videoId
            session.lastRadioSeed = seedId

            val rawCandidates = withContext(Dispatchers.IO) {
                val collected = mutableListOf<Song>()
                for (sId in seedCandidates) {
                    val radio = runCatching { YtMusicRepository.radio(sId).getOrDefault(emptyList()) }
                        .getOrDefault(emptyList())
                    collected.addAll(radio)
                    if (collected.size >= 16) break
                }
                if (collected.size < 12 && cur.song.artist.isNotBlank()) {
                    val artistTracks = runCatching {
                        YtMusicRepository.search(cur.song.artist, SearchFilter.SONGS)
                            .getOrDefault(emptyList())
                            .mapNotNull { r -> (r as? SearchResult.Track)?.song ?: (r as? SearchResult.TopTrack)?.song }
                    }.getOrDefault(emptyList())
                    collected.addAll(artistTracks)
                }
                collected
            }

            fun rootTitleKey(raw: String): String {
                val base = normalizeSongTitle(raw)
                return base
                    .split(Regex("\\s*(?:—|–|\\||\\s-\\s|\\(|\\[)\\s*"), limit = 2)
                    .firstOrNull()
                    ?.trim()
                    ?.ifBlank { base }
                    ?: base
            }
            val existingIds = session.queue.map { it.song.videoId }.toHashSet()
            val existingTitles = session.queue.map { normalizeSongTitle(it.song.title) }.toHashSet()
            existingTitles.addAll(session.playedNormalizedTitles)
            existingTitles.addAll(session.history.take(20).map { normalizeSongTitle(it.song.title) })
            val existingRoots = (session.queue.map { rootTitleKey(it.song.title) } +
                session.playedNormalizedTitles.map { rootTitleKey(it) } +
                session.history.take(20).map { rootTitleKey(it.song.title) }).filter { it.isNotBlank() }.toHashSet()

            val uniqueCandidates = rawCandidates.filter { s ->
                val norm = normalizeSongTitle(s.title)
                val root = rootTitleKey(s.title)
                s.videoId.isNotBlank() &&
                    norm.isNotBlank() &&
                    norm !in existingTitles &&
                    root !in existingRoots &&
                    existingIds.add(s.videoId) &&
                    existingTitles.add(norm) &&
                    existingRoots.add(root)
            }
            val recentArtists = (session.queue.map { it.song.artist.trim().lowercase() } +
                session.history.take(5).map { it.song.artist.trim().lowercase() }).filter { it.isNotBlank() }
            val ranked = SmartShuffleScorer.rankSongs(
                candidates = uniqueCandidates,
                seed = cur.song,
                seedBpm = cur.bpm,
                recentArtists = recentArtists,
                skippedArtistPenalties = session.skippedArtistPenalties,
                recentSkippedVideoIds = session.recentSkippedVideoIds,
                stepBEnabled = session.pcSettings.smartShuffleStepB,
                seedEnergy = cur.energy,
                seedValence = cur.valence,
                diverseArtistMode = (session.playlistStyleMode == "vibe_spread"),
            )
            val needed = (targetQueueSize - session.queue.size).coerceAtLeast(0)
            ranked.take(needed).forEach { s ->
                session.queue.add(QueueItem("${s.videoId}_${UUID.randomUUID().toString().take(6)}", s))
            }
        }

        // 1+1 Preload Window with 25s post-mix cooldown: wait until mix finishes + 25s steady playback before preparing next track
        val windowStart = session.currentIndex.coerceAtLeast(0)
        val window = (windowStart until (windowStart + 2).coerceAtMost(session.queue.size))
            .mapNotNull { session.queue.getOrNull(it) }
        val next = ((windowStart + 1) until session.queue.size)
            .firstOrNull { session.queue[it].error == null }
            ?.let { session.queue[it] }
        if (next != null) {
            while (session.isMixing) {
                delay(500L)
            }
            delay(if (windowStart > 0) 25_000L else 5_000L)
            prepareTrack(next)
            if (session.pendingPlayIdx == null && !session.isMixing) {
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

        if (session.engineConnected && window.isNotEmpty()) {
            withContext(Dispatchers.IO) {
                runCatching {
                    http.post("$ENGINE_URL/preload_window") {
                        contentType(ContentType.Application.Json)
                        setBody(json.encodeToString(PreloadWindowPayload.serializer(), PreloadWindowPayload(window.map { it.id })))
                    }
                }
            }
        }
    }

    // Dedicated /next synchronizer: guarantees engine.next_id stays in sync whenever queue[currentIndex + 1]
    // changes, finishes preparing (playable flips true), skips an errored track, or after pendingPlayIdx / mixing clears.
    val desiredNextItem = remember(
        session.currentIndex,
        session.queue.toList(),
        session.karaokeMode,
        session.karaokeQueue.toList(),
    ) {
        if (session.karaokeMode) {
            session.karaokeQueue.firstOrNull { it.error == null }
        } else if (session.currentIndex < 0) null
        else ((session.currentIndex + 1) until session.queue.size)
            .firstOrNull { session.queue[it].error == null }
            ?.let { session.queue[it] }
    }
    var lastSyncedNextKey by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(
        session.engineConnected,
        session.currentItem?.id,
        desiredNextItem?.id,
        desiredNextItem?.playable,
        session.pendingPlayIdx == null,
        session.isMixing,
        engineNextId,
    ) {
        if (!session.engineConnected || session.isMixing || session.pendingPlayIdx != null) return@LaunchedEffect
        val curId = session.currentItem?.id ?: return@LaunchedEffect
        val next = desiredNextItem ?: return@LaunchedEffect
        if (next.id == curId) return@LaunchedEffect
        if (!next.playable && next.error == null) {
            prepareTrack(next)
        }
        val syncKey = "$curId|${next.id}|${next.playable}"
        if (engineNextId != next.id || lastSyncedNextKey != syncKey) {
            lastSyncedNextKey = syncKey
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
                session.songInfoTarget != null || session.showPipelineDialog || session.showPartyDialog ||
                session.showSettingsDialog || session.showAllMoodsDialog || session.showLoginDialog
            when (ev.key) {
                Key.Escape -> {
                    if (session.availableUpdate?.isMandatoryFor(APP_VERSION) == true) return@onRegisterKeyHandler false
                    when {
                        session.showLyricsProviderDialog -> { session.showLyricsProviderDialog = false; true }
                        session.showPronProviderDialog -> { session.showPronProviderDialog = false; true }
                        session.showTransProviderDialog -> { session.showTransProviderDialog = false; true }
                        session.playlistDialogSong != null -> { session.playlistDialogSong = null; true }
                        session.songInfoTarget != null -> { session.songInfoTarget = null; true }
                        session.showAllMoodsDialog -> { session.showAllMoodsDialog = false; true }
                        session.showSettingsDialog -> { session.showSettingsDialog = false; true }
                        session.showPipelineDialog -> { session.showPipelineDialog = false; true }
                        session.showPartyDialog -> { session.showPartyDialog = false; true }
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
                        session.seekHoldUntilMs = System.currentTimeMillis() + 900L
                        session.positionSec = target
                        pushSettings(seekSec = target)
                        true
                    }
                }
                Key.DirectionRight -> {
                    if (session.isTextInputFocused || anyDialogOpen || session.durationSec <= 0.0) false
                    else {
                        val target = (session.positionSec + 5.0).coerceIn(0.0, session.durationSec)
                        session.seekHoldUntilMs = System.currentTimeMillis() + 900L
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
    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF08080C))
            .pointerInput(session.activeOverlay) {
                if (session.activeOverlay != ActiveOverlay.NONE && !session.playerOpen) {
                    detectTapGestures { session.closeOverlays() }
                }
            },
    ) {
        val windowW = maxWidth
        val dynamicSidebarTarget = (windowW * 0.175f).coerceIn(206.dp, 268.dp)
        val sidebarReserveWidth by animateDpAsState(
            targetValue = if (session.sidebarOpen) dynamicSidebarTarget else 0.dp,
            animationSpec = SidebarSpringSpec,
        )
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
                val safeSidebarWidth = sidebarReserveWidth.coerceAtLeast(0.dp)
                if (safeSidebarWidth > 0.5.dp) {
                    Spacer(Modifier.width(safeSidebarWidth))
                }
                Box(modifier = Modifier.weight(1f).fillMaxHeight()) {
                    val pageTopPad by animateDpAsState(
                        targetValue = if (session.sidebarOpen) 42.dp else 68.dp,
                        animationSpec = SidebarSpringSpec,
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
                        Page.STATS -> {
                            LaunchedEffect(Unit) { session.page = Page.HOME }
                        }
                    }
                }
            }
        } // end Layer 1 (mainHaze source: ambient gradient + reflowing Home/New/Search)

        // Layer 2 (Liquid Glass Overlay Chrome): BOTH Sidebar & Player Bar sit OUTSIDE mainHaze so both refract & blur Layer 1!
        Row(modifier = Modifier.fillMaxSize()) {
            SidebarView(
                session = session,
                targetTotalWidth = dynamicSidebarTarget,
                onLoadNewReleases = { loadNewReleases() },
            )
            Box(modifier = Modifier.weight(1f).fillMaxHeight()) {
                // Audio Engine First-Launch Setup Progress Bar
                val setupMsg = engineSetupBanner
                if (!session.engineConnected && setupMsg != null) {
                    val setupProg = engineSetupProgress
                    Column(
                        modifier = Modifier
                            .zIndex(9f)
                            .align(Alignment.BottomCenter)
                            .padding(bottom = 94.dp, start = 24.dp, end = 24.dp)
                            .widthIn(max = 520.dp)
                            .clip(RoundedCornerShape(16.dp))
                            .background(Color(0xEB18181F))
                            .border(1.dp, Color.White.copy(alpha = 0.16f), RoundedCornerShape(16.dp))
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            if (setupProg != null) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(15.dp),
                                    strokeWidth = 2.dp,
                                    color = Color(0xFF34D399),
                                )
                            } else {
                                Icon(Icons.Rounded.ErrorOutline, contentDescription = null, tint = AppleRed, modifier = Modifier.size(16.dp))
                            }
                            Text(
                                setupMsg,
                                color = Color.White,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        if (setupProg != null) {
                            LinearProgressIndicator(
                                progress = { setupProg.coerceIn(0f, 1f) },
                                modifier = Modifier.fillMaxWidth().height(4.dp).clip(CircleShape),
                                color = Color(0xFF34D399),
                                trackColor = Color.White.copy(alpha = 0.14f),
                            )
                        }
                    }
                }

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

                val forcedUpdate = session.availableUpdate?.takeIf { it.isMandatoryFor(APP_VERSION) }
                LaunchedEffect(forcedUpdate != null) {
                    if (forcedUpdate != null && session.isPlaying) {
                        pushSettings(paused = true)
                    }
                }

                // Non-blocking Online Update / Hot-Patch Banner (top-right)
                androidx.compose.animation.AnimatedVisibility(
                    visible = forcedUpdate == null && session.availableUpdate != null && !session.playerOpen,
                    modifier = Modifier
                        .zIndex(9f)
                        .align(Alignment.TopEnd)
                        .padding(top = 52.dp, end = 18.dp),
                    enter = fadeIn(tween(240, easing = AppleCoverEasing)) + slideInVertically(initialOffsetY = { -it / 3 }),
                    exit = fadeOut(tween(180)) + slideOutVertically(targetOffsetY = { -it / 3 }),
                ) {
                    session.availableUpdate?.let { upd ->
                        OnlineUpdateBanner(
                            update = upd,
                            status = session.updateCheckStatus,
                            downloading = session.updateDownloading,
                            progress = session.updateDownloadProgress,
                            onInstall = { runInstallUpdate(upd) },
                            onDismiss = { session.availableUpdate = null },
                        )
                    }
                }

                // Non-blocking AutoMix Feedback Toast (bottom-right above PlayerBarView)
                androidx.compose.animation.AnimatedVisibility(
                    visible = session.activeFeedbackPrompt != null && !session.playerOpen,
                    modifier = Modifier
                        .zIndex(9f)
                        .align(Alignment.BottomEnd)
                        .padding(end = 20.dp, bottom = 92.dp),
                    enter = fadeIn(tween(240, easing = AppleCoverEasing)) + slideInVertically(initialOffsetY = { it / 3 }),
                    exit = fadeOut(tween(180)) + slideOutVertically(targetOffsetY = { it / 3 }),
                ) {
                    session.activeFeedbackPrompt?.let { prompt ->
                        AutoMixFeedbackToast(
                            prompt = prompt,
                            onRate = { smooth, disableFuture ->
                                AutoMixFeedbackStore.recordRating(prompt, smooth)
                                AutoMixFeedbackStore.recordMixEvent(
                                    prompt = prompt,
                                    rating = if (smooth) 1 else -1,
                                    skipEarly = false,
                                )
                                OnlineTelemetrySync.enqueueFeedback(
                                    prompt = prompt,
                                    smooth = smooth,
                                    syncUrl = session.pcSettings.telemetrySyncUrl,
                                    enabled = session.pcSettings.onlineSyncEnabled,
                                )
                                OnlineTelemetrySync.enqueueMixEvent(
                                    prompt = prompt,
                                    rating = if (smooth) 1 else -1,
                                    skipEarly = false,
                                    syncUrl = session.pcSettings.telemetrySyncUrl,
                                    enabled = session.pcSettings.onlineSyncEnabled,
                                )
                                if (disableFuture) {
                                    val next = session.pcSettings.copy(automixFeedbackPromptEnabled = false)
                                    session.pcSettings = next
                                    PcSettingsStore.save(next)
                                }
                                session.statsRefreshTick++
                                session.activeFeedbackPrompt = null
                            },
                            onDismiss = { session.activeFeedbackPrompt = null },
                        )
                    }
                }

                // Complete Apple Music 3-Zone Bottom Player Bar (smooth AppleCoverEasing + spring expand/collapse)
                androidx.compose.animation.AnimatedVisibility(
                    visible = !session.playerOpen,
                    modifier = Modifier.fillMaxSize(),
                    enter = fadeIn(tween(260, easing = AppleCoverEasing)) +
                        slideInVertically(
                            initialOffsetY = { (it * 0.12f).toInt() },
                            animationSpec = spring(dampingRatio = 0.86f, stiffness = 420f),
                        ) +
                        scaleIn(
                            initialScale = 0.94f,
                            transformOrigin = TransformOrigin(0.5f, 0.95f),
                            animationSpec = spring(dampingRatio = 0.86f, stiffness = 420f),
                        ),
                    exit = fadeOut(tween(180, easing = AppleCoverEasing)) +
                        slideOutVertically(
                            targetOffsetY = { (it * 0.12f).toInt() },
                            animationSpec = tween(220, easing = AppleCoverEasing),
                        ) +
                        scaleOut(
                            targetScale = 0.94f,
                            transformOrigin = TransformOrigin(0.5f, 0.95f),
                            animationSpec = tween(220, easing = AppleCoverEasing),
                        ),
                ) {
                    Box(modifier = Modifier.fillMaxSize()) {
                        PlayerBarView(
                            session = session,
                            onPrev = { playPrevTrack() },
                            onPlayPause = { pushSettings(paused = session.isPlaying) },
                            onNext = { playNextTrack() },
                            onSeekSec = { s -> session.seekHoldUntilMs = System.currentTimeMillis() + 900L; session.positionSec = s; pushSettings(seekSec = s) },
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

        // Full-Screen Now Playing / Karaoke View (Ref_Anim_02: expands upward from bottom PlayerBar pill)
        AnimatedVisibility(
            visible = session.playerOpen && session.currentItem != null,
            enter = slideInVertically(
                initialOffsetY = { (it * 0.28f).toInt() },
                animationSpec = tween(420, easing = AppleCoverEasing),
            ) +
                scaleIn(
                    initialScale = 0.94f,
                    transformOrigin = TransformOrigin(0.5f, 0.92f),
                    animationSpec = tween(420, easing = AppleCoverEasing),
                ) +
                fadeIn(tween(260, easing = AppleCoverEasing)),
            exit = slideOutVertically(
                targetOffsetY = { (it * 0.28f).toInt() },
                animationSpec = tween(320, easing = AppleCoverEasing),
            ) +
                scaleOut(
                    targetScale = 0.94f,
                    transformOrigin = TransformOrigin(0.5f, 0.92f),
                    animationSpec = tween(320, easing = AppleCoverEasing),
                ) +
                fadeOut(tween(220, easing = AppleCoverEasing)),
        ) {
            NowPlayingView(
                session = session,
                onCollapse = { session.closeOverlays(); session.karaokeMode = false; session.playerOpen = false },
                onPlayPause = { pushSettings(paused = session.isPlaying) },
                onPrev = { playPrevTrack() },
                onNext = { playNextTrack() },
                onPlayQueueIdx = { playAtIndex(it) },
                onMoveQueueItem = { from, to -> moveQueueItem(from, to) },
                onSeekSec = { s -> session.seekHoldUntilMs = System.currentTimeMillis() + 900L; session.positionSec = s; pushSettings(seekSec = s) },
                onVolumeChange = { v -> session.masterVolume = v; pushSettings(volume = v) },
                onVocalVolumeChange = { v -> pushSettings(vocal = v) },
                onAutomixToggle = { pushSettings(automix = it) },
                onSpatialToggle = { enabled ->
                    session.spatialEnabled = enabled
                    val next = session.pcSettings.copy(spatialEnabled = enabled)
                    session.pcSettings = next
                    PcSettingsStore.save(next)
                    pushSettings(spatial = enabled, spatialLayout = session.spatialLayout)
                },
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
            DesktopAudioPipelineDialog(
                session = session,
                hazeState = activeHaze,
                onDismiss = { session.showPipelineDialog = false },
            )
        }

        if (session.showPartyDialog) {
            PartySyncDialog(
                session = session,
                onDismiss = { session.showPartyDialog = false },
            )
        }

        val forcedUpdateOverlay = session.availableUpdate?.takeIf { it.isMandatoryFor(APP_VERSION) }
        if (forcedUpdateOverlay != null) {
            MandatoryUpdateGate(
                update = forcedUpdateOverlay,
                status = session.updateCheckStatus,
                downloading = session.updateDownloading,
                progress = session.updateDownloadProgress,
                onInstall = { runInstallUpdate(forcedUpdateOverlay) },
                modifier = Modifier.fillMaxSize().zIndex(150f),
            )
        }

        if (session.showSettingsDialog) {
            PcSettingsDialog(
                session = session,
                onUpdateSettings = { updated ->
                    val normalizedLayout = normalizeSpatialLayout(updated.spatialLayout)
                    val cleanUpdated = if (normalizedLayout != updated.spatialLayout) {
                        updated.copy(spatialLayout = normalizedLayout)
                    } else updated
                    session.pcSettings = cleanUpdated
                    session.automixEnabled = cleanUpdated.automixEnabled
                    session.spatialEnabled = cleanUpdated.spatialEnabled
                    session.spatialLayout = normalizedLayout
                    session.audioQuality = cleanUpdated.audioQuality
                    session.smartDjEnabled = cleanUpdated.smartDjEnabled
                    PcSettingsStore.save(cleanUpdated)
                    pushSettings(
                        automix = cleanUpdated.automixEnabled,
                        automixMode = cleanUpdated.automixStyle.id,
                        automixDurationSec = cleanUpdated.automixStyle.autoDurationSec,
                        spatial = cleanUpdated.spatialEnabled,
                        spatialLayout = normalizedLayout,
                        audioQuality = cleanUpdated.audioQuality.id,
                        smartDj = cleanUpdated.smartDjEnabled,
                    )
                },
                onOpenLyricsProviders = { session.showSettingsDialog = false; session.showLyricsProviderDialog = true },
                onOpenTranslationProviders = { session.showSettingsDialog = false; session.showTransProviderDialog = true },
                onOpenEq = { session.showSettingsDialog = false; session.toggleOverlay(ActiveOverlay.EQ_10BAND) },
                onTestLlmApi = { endpoint, model ->
                    session.llmApiStatus = "Testing connection..."
                    scope.launch(Dispatchers.IO) {
                        val msg = runCatching {
                            val body = """{"endpoint":${json.encodeToString(kotlinx.serialization.serializer<String>(), endpoint)},"model":${json.encodeToString(kotlinx.serialization.serializer<String>(), model)}}"""
                            val txt = http.post("$ENGINE_URL/test_llm") {
                                contentType(ContentType.Application.Json)
                                setBody(body)
                            }.bodyAsText()
                            val obj = json.parseToJsonElement(txt).jsonObject
                            val ok = obj["ok"]?.jsonPrimitive?.booleanOrNull ?: false
                            if (ok) {
                                val active = obj["active_model"]?.jsonPrimitive?.contentOrNull ?: model
                                val hasModel = obj["has_model"]?.jsonPrimitive?.booleanOrNull ?: false
                                if (hasModel) "Connected ($active)" else "Connected (Ollama online · active: $active)"
                            } else {
                                "Failed: ${obj["error"]?.jsonPrimitive?.contentOrNull ?: "Offline"}"
                            }
                        }.getOrElse { "Failed: ${it.message ?: "Engine offline"}" }
                        withContext(Dispatchers.Main) { session.llmApiStatus = msg }
                    }
                },
                onUpgradeToPro = {
                    session.upgradeRunning = true
                    session.upgradeStage = "Starting DJ Smart Mix download..."
                    session.showUpgradePopup = true
                    scope.launch(Dispatchers.IO) {
                        runCatching { http.post("$ENGINE_URL/upgrade_to_pro") }
                    }
                },
                onSetupLlm = {
                    session.llmSetupRunning = true
                    session.llmSetupStage = "Checking Ollama & Gemma 4..."
                    writeInstallerLlmConsent(true)
                    scope.launch(Dispatchers.IO) {
                        runCatching {
                            http.post("$ENGINE_URL/llm_consent") {
                                contentType(ContentType.Application.Json)
                                setBody("""{"install_llm":true}""")
                            }
                            http.post("$ENGINE_URL/setup_llm") {
                                contentType(ContentType.Application.Json)
                                setBody("""{"force":true}""")
                            }
                        }
                    }
                },
                onSyncTelemetryNow = {
                    OnlineTelemetrySync.syncNow(session.pcSettings.telemetrySyncUrl) { msg ->
                        scope.launch { session.onlineSyncStatus = msg }
                    }
                },
                onOpenStats = {
                    session.showSettingsDialog = false
                    session.page = Page.STATS
                },
                onCheckUpdates = { runCheckUpdates() },
                onInstallUpdate = { session.availableUpdate?.let { runInstallUpdate(it) } },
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
            var spClientIdInput by remember { mutableStateOf(session.spotifyClientId) }
            var spPlaylistUrl by remember { mutableStateOf("") }
            AlertDialog(
                onDismissRequest = { session.showLoginDialog = false },
                containerColor = Color(0xF01C1C22),
                title = {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(uiText("เชื่อมต่อคลังเพลง Spotify", "Connect Spotify Library"), color = Color.White, fontWeight = FontWeight.Bold)
                        Text(
                            uiText("ปลอดภัยแบบ OAuth 2.0 PKCE (เด้งไปกดอนุญาตบนเว็บ Spotify เอง ไม่มีการเก็บรหัสผ่าน)", "Safe OAuth 2.0 PKCE — authorize directly on Spotify (read-only, no password entered here)."),
                            color = Color(0xFFAEAEB2),
                            fontSize = 11.5.sp,
                        )
                    }
                },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            if (session.spotifySignedIn) {
                                uiText("เชื่อมต่อแล้วในชื่อ ${session.spotifyDisplayName.ifBlank { "ผู้ใช้ Spotify" }} ✓", "Connected as ${session.spotifyDisplayName.ifBlank { "Spotify User" }} ✓")
                            } else {
                                uiText("Redirect URI: $SPOTIFY_REDIRECT_URI", "Redirect URI: $SPOTIFY_REDIRECT_URI")
                            },
                            color = if (session.spotifySignedIn) Color(0xFF34D399) else Color(0xFFAEAEB2),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                        OutlinedTextField(
                            value = spClientIdInput,
                            onValueChange = { spClientIdInput = it },
                            label = { Text("Spotify Developer Client ID", fontSize = 11.sp) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth().onFocusChanged { session.isTextInputFocused = it.isFocused },
                        )
                        val missingClientIdMsg = uiText(
                            "⚠ กรุณากรอก Spotify Developer Client ID ก่อนกดปุ่มนี้ (หรือใช้ช่องนำเข้าเพลย์ลิสต์สาธารณะด้านล่างแทนได้เลย)",
                            "⚠ Please enter your Spotify Developer Client ID first (or use Quick Import Public Playlist below)."
                        )
                        val openingSpotifyMsg = uiText(
                            "กำลังเปิดเบราว์เซอร์เพื่ออนุญาต Spotify...",
                            "Opening Spotify authorization in browser..."
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                            Button(
                                onClick = {
                                    val trimmedId = spClientIdInput.trim()
                                    if (trimmedId.isBlank()) {
                                        session.spotifyStatus = missingClientIdMsg
                                        return@Button
                                    }
                                    session.spotifyClientId = trimmedId
                                    session.spotifySyncing = true
                                    session.spotifyStatus = openingSpotifyMsg
                                    scope.launch {
                                        val conn = SpotifyClient.connectPkce(trimmedId)
                                        conn.onSuccess { cfg ->
                                            session.spotifySignedIn = true
                                            session.spotifyDisplayName = cfg.displayName
                                            val lib = SpotifyClient.syncLibrary(cfg)
                                            lib.onSuccess { l ->
                                                applySpotifyLibrary(l)
                                                session.spotifyStatus = "Synced ${l.likedSongs.size} liked + ${l.playlists.size} playlists"
                                            }.onFailure { e ->
                                                session.spotifyStatus = "Sync error: ${e.message}"
                                            }
                                        }.onFailure { e ->
                                            session.spotifyStatus = e.message ?: "Spotify login failed"
                                        }
                                        session.spotifySyncing = false
                                    }
                                },
                                enabled = !session.spotifySyncing,
                                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF1DB954)),
                                modifier = Modifier.weight(1f).pointerHoverIcon(PointerIcon.Hand),
                            ) {
                                Text(if (session.spotifySignedIn) uiText("เชื่อมต่อใหม่", "Reconnect") else uiText("เปิดหน้าอนุญาต Spotify", "Authorize Spotify"), color = Color.Black, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                            }
                            if (session.spotifySignedIn) {
                                OutlinedButton(
                                    onClick = {
                                        session.spotifySyncing = true
                                        scope.launch {
                                            val res = SpotifyClient.syncLibrary(SpotifyClient.load())
                                            session.spotifySyncing = false
                                            res.onSuccess { l ->
                                                applySpotifyLibrary(l)
                                                session.spotifyStatus = "Synced ${l.likedSongs.size} liked + ${l.playlists.size} playlists"
                                            }.onFailure { e -> session.spotifyStatus = "Sync error: ${e.message}" }
                                        }
                                    },
                                    enabled = !session.spotifySyncing,
                                    modifier = Modifier.weight(1f).pointerHoverIcon(PointerIcon.Hand),
                                ) {
                                    Text(uiText("ซิงก์คลังเพลง", "Sync Library"), color = Color.White, fontSize = 12.sp)
                                }
                            }
                        }
                        HorizontalDivider(color = Color.White.copy(alpha = 0.12f))
                        Text(uiText("นำเข้าเพลย์ลิสต์สาธารณะแบบด่วน (ไม่ต้องล็อกอิน)", "Quick Import Public Playlist (No Login Needed)"), color = Color(0xFFD0D0D8), fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            OutlinedTextField(
                                value = spPlaylistUrl,
                                onValueChange = { spPlaylistUrl = it },
                                placeholder = { Text("https://open.spotify.com/playlist/...", fontSize = 11.sp) },
                                singleLine = true,
                                modifier = Modifier.weight(1f).onFocusChanged { session.isTextInputFocused = it.isFocused },
                            )
                            Button(
                                onClick = {
                                    session.spotifySyncing = true
                                    session.spotifyStatus = "Importing playlist..."
                                    scope.launch {
                                        val res = SpotifyClient.importPublicPlaylist(spPlaylistUrl)
                                        session.spotifySyncing = false
                                        res.onSuccess { pl ->
                                            session.userPlaylists["Spotify · ${pl.name}"] = pl.songs.toMutableList()
                                            session.spotifyPlaylists = session.spotifyPlaylists + pl
                                            startStationQueue(pl.songs)
                                            session.spotifyStatus = "Imported \"${pl.name}\" (${pl.songs.size} tracks)"
                                            session.showLoginDialog = false
                                        }.onFailure { e ->
                                            session.spotifyStatus = e.message ?: "Import failed"
                                        }
                                    }
                                },
                                enabled = !session.spotifySyncing && spPlaylistUrl.isNotBlank(),
                                colors = ButtonDefaults.buttonColors(containerColor = AppleRed),
                                modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
                            ) {
                                Text(uiText("นำเข้า", "Import"), color = Color.White, fontSize = 12.sp)
                            }
                        }
                        session.spotifyStatus?.let { msg ->
                            val isWarn = msg.startsWith("⚠") || msg.contains("error", ignoreCase = true) || msg.contains("failed", ignoreCase = true) || msg.contains("กรุณา")
                            Text(
                                msg,
                                color = if (isWarn) Color(0xFFFF6B6B) else Color(0xFFAEAEB2),
                                fontSize = 11.5.sp,
                                fontWeight = if (isWarn) FontWeight.SemiBold else FontWeight.Normal,
                            )
                        }
                    }
                },
                dismissButton = {
                    if (session.spotifySignedIn) {
                        TextButton(onClick = {
                            SpotifyClient.clear()
                            session.spotifySignedIn = false
                            session.spotifyDisplayName = ""
                            session.spotifyLikedSongs = emptyList()
                            session.spotifyPlaylists = emptyList()
                            session.spotifyStatus = "Signed out of Spotify"
                        }) { Text(uiText("ยกเลิกการเชื่อมต่อ", "Disconnect"), color = AppleRed) }
                    }
                },
                confirmButton = {
                    TextButton(onClick = { session.showLoginDialog = false }) { Text(uiText("เสร็จสิ้น", "Done"), color = Color.White) }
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

        var editionNoticeChecked by remember { mutableStateOf(false) }
        val noticeMarkerFile = remember { java.io.File(System.getProperty("user.home"), ".lyrisp/last_noticed_version.txt") }
        val lastNoticedVer = remember {
            runCatching { if (noticeMarkerFile.exists()) noticeMarkerFile.readText(Charsets.UTF_8).trim() else "" }.getOrDefault("")
        }
        val isFirstLaunchEver = lastNoticedVer.isBlank()
        val isNewVersionLaunch = lastNoticedVer.isNotBlank() && lastNoticedVer != APP_VERSION
        LaunchedEffect(session.engineConnected, session.isDeluxeEdition, session.proInstalled) {
            if (session.engineConnected && !editionNoticeChecked) {
                editionNoticeChecked = true
                val hasMixModels = session.isDeluxeEdition || session.proInstalled
                if (isFirstLaunchEver || isNewVersionLaunch) {
                    session.showEditionNotice = true
                }
            }
        }

        if (session.showEditionNotice || session.availableUpdate != null) {
            EditionFeatureNoticeDialog(
                version = APP_VERSION,
                isDeluxe = session.isDeluxeEdition,
                isWhatNew = isNewVersionLaunch && session.availableUpdate == null,
                availableUpdate = session.availableUpdate,
                onOpenSettings = { session.showSettingsDialog = true },
                onStartAppUpdate = { upd ->
                    session.availableUpdate = null
                    session.showEditionNotice = false
                    scope.launch(Dispatchers.IO) {
                        DesktopUpdater.applyHotPatchAndOrUpdate(upd) { _, msg ->
                            scope.launch { session.updateCheckStatus = msg }
                        }
                    }
                },
                onDismiss = {
                    val wasFeatureNotice = session.showEditionNotice
                    session.showEditionNotice = false
                    session.availableUpdate = null
                    runCatching {
                        noticeMarkerFile.parentFile?.mkdirs()
                        noticeMarkerFile.writeText(APP_VERSION, Charsets.UTF_8)
                    }
                    if (wasFeatureNotice && !session.pcSettings.enableLocalLlm) {
                        scope.launch(Dispatchers.IO) {
                            val hasOllama = runCatching {
                                val resp = http.post("$ENGINE_URL/test_llm") {
                                    contentType(ContentType.Application.Json)
                                    setBody("""{"endpoint":"http://127.0.0.1:11434","model":"${session.pcSettings.localLlmModel}"}""")
                                }.bodyAsText()
                                resp.contains("\"ok\":true") || resp.contains("\"ok\": true")
                            }.getOrDefault(false)
                            if (hasOllama || session.llmConsentInstalled == true) {
                                withContext(Dispatchers.Main) {
                                    session.showLlmTestNotice = true
                                }
                            }
                        }
                    }
                },
            )
        }

        if (session.showLlmTestNotice) {
            AlertDialog(
                onDismissRequest = { session.showLlmTestNotice = false },
                containerColor = Color(0xF21C1C22),
                title = {
                    Text(
                        uiText("ตรวจพบ Local LLM ในเครื่อง", "Local LLM Detected"),
                        color = Color.White,
                        fontWeight = FontWeight.Bold,
                    )
                },
                text = {
                    Text(
                        uiText(
                            "พบ Ollama / โมเดล LLM ในเครื่องของคุณแล้ว กรุณาเข้าไปกดปุ่ม \"เชื่อมต่อ / ทดสอบ API\" ในหน้าตั้งค่า (เพียงครั้งแรก) เพื่อให้แอปรู้จักและเริ่มใช้โมเดลนี้ในการแปลและสร้างคำอ่านครับ",
                            "Ollama / Local LLM is installed on this PC. Please click \"Connect / Test API\" in Settings once so the app binds this model for translation and pronunciation.",
                        ),
                        color = Color(0xFFD8D8E4),
                        fontSize = 13.sp,
                        lineHeight = 19.sp,
                    )
                },
                confirmButton = {
                    Button(
                        onClick = {
                            session.showLlmTestNotice = false
                            session.settingsScrollTarget = "llm"
                            session.showSettingsDialog = true
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = AppleRed),
                        modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
                    ) {
                        Text(uiText("ไปที่ตั้งค่า", "Open Settings"), color = Color.White, fontWeight = FontWeight.Bold)
                    }
                },
                dismissButton = {
                    TextButton(
                        onClick = { session.showLlmTestNotice = false },
                        modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
                    ) {
                        Text(uiText("ไว้ทีหลัง", "Later"), color = Color.White.copy(alpha = 0.7f))
                    }
                },
            )
        }

        if (session.showUpgradePopup) {
            DeluxeUpgradePopupDialog(
                session = session,
                onDismiss = { session.showUpgradePopup = false },
            )
        }
    } // end BoxWithConstraints
}

/** 8-way resize borders & corners for undecorated floating window on Windows. */
@Composable
private fun BoxScope.WindowResizeHandles(
    window: java.awt.Window,
    enabled: Boolean,
) {
    if (!enabled) return
    val minW = 640
    val minH = 500

    @Composable
    fun ResizeStrip(
        modifier: Modifier,
        cursorType: Int,
        left: Boolean = false,
        right: Boolean = false,
        top: Boolean = false,
        bottom: Boolean = false,
    ) {
        Box(
            modifier = modifier
                .zIndex(120f)
                .pointerHoverIcon(PointerIcon(Cursor.getPredefinedCursor(cursorType)))
                .pointerInput(enabled) {
                    var startMouseX = 0
                    var startMouseY = 0
                    var startBounds = Rectangle()
                    detectDragGestures(
                        onDragStart = {
                            val pt = runCatching { MouseInfo.getPointerInfo().location }.getOrNull()
                            if (pt != null) {
                                startMouseX = pt.x
                                startMouseY = pt.y
                            }
                            startBounds = window.bounds
                        },
                        onDrag = { change, _ ->
                            change.consume()
                            val pt = runCatching { MouseInfo.getPointerInfo().location }.getOrNull() ?: return@detectDragGestures
                            val dx = pt.x - startMouseX
                            val dy = pt.y - startMouseY
                            var nx = startBounds.x
                            var ny = startBounds.y
                            var nw = startBounds.width
                            var nh = startBounds.height
                            if (right) nw = (startBounds.width + dx).coerceAtLeast(minW)
                            if (bottom) nh = (startBounds.height + dy).coerceAtLeast(minH)
                            if (left) {
                                val targetW = (startBounds.width - dx).coerceAtLeast(minW)
                                nx = startBounds.x + (startBounds.width - targetW)
                                nw = targetW
                            }
                            if (top) {
                                val targetH = (startBounds.height - dy).coerceAtLeast(minH)
                                ny = startBounds.y + (startBounds.height - targetH)
                                nh = targetH
                            }
                            window.setBounds(nx, ny, nw, nh)
                        },
                    )
                },
        )
    }

    // Edges (leaving top-right Minimize/Maximize/Close buttons completely unobstructed)
    ResizeStrip(Modifier.align(Alignment.CenterStart).fillMaxHeight().width(6.dp).padding(vertical = 14.dp), Cursor.W_RESIZE_CURSOR, left = true)
    ResizeStrip(Modifier.align(Alignment.CenterEnd).fillMaxHeight().width(6.dp).padding(vertical = 14.dp), Cursor.E_RESIZE_CURSOR, right = true)
    ResizeStrip(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(6.dp).padding(horizontal = 14.dp), Cursor.S_RESIZE_CURSOR, bottom = true)
    ResizeStrip(Modifier.align(Alignment.TopStart).fillMaxWidth().height(4.dp).padding(start = 14.dp, end = 108.dp), Cursor.N_RESIZE_CURSOR, top = true)
    // Corners
    ResizeStrip(Modifier.align(Alignment.TopStart).size(14.dp), Cursor.NW_RESIZE_CURSOR, left = true, top = true)
    ResizeStrip(Modifier.align(Alignment.TopEnd).size(6.dp), Cursor.NE_RESIZE_CURSOR, right = true, top = true)
    ResizeStrip(Modifier.align(Alignment.BottomStart).size(14.dp), Cursor.SW_RESIZE_CURSOR, left = true, bottom = true)
    ResizeStrip(Modifier.align(Alignment.BottomEnd).size(14.dp), Cursor.SE_RESIZE_CURSOR, right = true, bottom = true)
}

@Composable
private fun PipelineStage(title: String, lines: List<String>) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(title, color = Color(0xFF8E8E93), fontSize = 11.sp, fontWeight = FontWeight.Bold)
        lines.forEach { Text(it, color = Color.White, fontSize = 13.sp) }
    }
}
