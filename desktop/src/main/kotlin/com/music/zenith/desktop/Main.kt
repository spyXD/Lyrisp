package com.music.zenith.desktop

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.HorizontalScrollbar
import androidx.compose.foundation.Image
import androidx.compose.foundation.ScrollbarStyle
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.PlaylistAdd
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import org.jetbrains.skia.Image as SkiaImage
import com.music.zenith.data.canvas.AppleMusicCanvas
import java.net.URLEncoder
import kotlin.math.cos
import kotlin.math.sin
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import coil3.compose.AsyncImage
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.hazeSource
import com.music.zenith.data.YtMusicRepository
import com.music.zenith.data.innertube.StreamResolver
import com.music.zenith.data.lyrics.LyricLine
import com.music.zenith.data.lyrics.LyricsRepository
import com.music.zenith.data.model.HomeShelf
import com.music.zenith.data.model.SearchFilter
import com.music.zenith.data.model.SearchResult
import com.music.zenith.data.model.ShelfItem
import com.music.zenith.data.model.Song
import io.ktor.client.*
import io.ktor.client.engine.okhttp.*
import io.ktor.client.request.*
import io.ktor.client.statement.*
import io.ktor.http.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.util.UUID

// Zenith Theme.kt exact Apple Music dark palette
private const val ENGINE_URL = "http://127.0.0.1:8765"
private val AppleRed = Color(0xFFFA243C)
private val SidebarBg = Color(0xFF0D0D0F)
private val CanvasBg = Color.Black
private val SurfaceContainer = Color(0xFF1C1C1E)
private val SurfaceHigh = Color(0xFF2C2C2E)
private val SecondaryText = Color(0xFF8E8E93)
private val DividerColor = Color(0xFF2C2C2E)
private val GlassBorder = Color(0x28FFFFFF)

@Serializable
private data class PreparePayload(
    val track_id: String,
    val source: String,
    val video_id: String,
    val title: String,
    val artist: String,
)

@Serializable
private data class PlayPayload(
    val track_id: String,
    val next_track_id: String? = null,
)

@Serializable
private data class SettingsPayload(
    val automix_enabled: Boolean? = null,
    val vocal_volume: Double? = null,
    val spatial_enabled: Boolean? = null,
    val seek_sec: Double? = null,
    val paused: Boolean? = null,
)

data class QueueEntry(
    val id: String,
    val videoId: String,
    val title: String,
    val artist: String,
    val thumbnailUrl: String?,
    val ready: Boolean = false,
    val playable: Boolean = false,
    val bpm: Double? = null,
    val error: String? = null,
)

private enum class SidebarDest { HOME, CHARTS, SEARCH, QUEUE }
private enum class PlayerSideTab { LYRICS, QUEUE }

private val json = Json { ignoreUnknownKeys = true }
private val engineTokenFile = java.io.File(System.getProperty("user.home"), ".zenith_engine.token")
private val http = HttpClient(OkHttp) {
    engine {
        config {
            addInterceptor { chain ->
                val req = chain.request()
                val host = req.url.host.lowercase()
                if ((host == "127.0.0.1" || host == "localhost") && req.url.port == 8765) {
                    val tok = runCatching {
                        if (engineTokenFile.exists()) engineTokenFile.readText(Charsets.UTF_8).trim() else ""
                    }.getOrDefault("")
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

private fun highResArt(url: String?): String? {
    if (url.isNullOrBlank()) return null
    return url.replace(Regex("=w\\d+-h\\d+"), "=w600-h600")
        .replace(Regex("=s\\d+"), "=s600")
}

fun main() = application {
    Window(
        onCloseRequest = ::exitApplication,
        title = "Zenith",
        state = rememberWindowState(size = DpSize(1240.dp, 800.dp)),
    ) {
        MaterialTheme(
            colorScheme = darkColorScheme(
                primary = AppleRed,
                background = CanvasBg,
                surface = SidebarBg,
            )
        ) {
            ZenithIpadApp()
        }
    }
}

@Composable
private fun ZenithIpadApp() {
    val scope = rememberCoroutineScope()
    var dest by remember { mutableStateOf(SidebarDest.HOME) }
    var nowPlayingExpanded by remember { mutableStateOf(false) }
    var playerSideTab by remember { mutableStateOf(PlayerSideTab.LYRICS) }

    // Feeds & Search
    var homeShelves by remember { mutableStateOf<List<HomeShelf>>(emptyList()) }
    var homeLoading by remember { mutableStateOf(true) }
    var chartShelves by remember { mutableStateOf<List<HomeShelf>>(emptyList()) }
    var chartsLoading by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var searchResults by remember { mutableStateOf<List<Song>>(emptyList()) }
    var searching by remember { mutableStateOf(false) }

    // Queue & Playback
    val queue = remember { mutableStateListOf<QueueEntry>() }
    var currentIndex by remember { mutableStateOf(-1) }
    var pendingPlayIdx by remember { mutableStateOf<Int?>(null) }
    val requested = remember { mutableSetOf<String>() }

    var engineConnected by remember { mutableStateOf(false) }
    var deviceName by remember { mutableStateOf("...") }
    var isPlaying by remember { mutableStateOf(false) }
    var isMixing by remember { mutableStateOf(false) }
    var mixProgress by remember { mutableStateOf(0f) }
    var positionSec by remember { mutableStateOf(0.0) }
    var durationSec by remember { mutableStateOf(0.0) }

    var automixEnabled by remember { mutableStateOf(true) }
    var vocalVolume by remember { mutableStateOf(1f) }
    var spatialEnabled by remember { mutableStateOf(false) }

    // Synced Lyrics
    var lyricsLines by remember { mutableStateOf<List<LyricLine>>(emptyList()) }
    var lyricsLoading by remember { mutableStateOf(false) }
    var lyricsSourceName by remember { mutableStateOf<String?>(null) }

    // Apple Music Animated Artwork (Canvas) frames
    var canvasFrames by remember { mutableStateOf<List<ImageBitmap>>(emptyList()) }
    var canvasFps by remember { mutableStateOf(15) }
    var canvasFrameIdx by remember { mutableStateOf(0) }

    val currentTrack = queue.getOrNull(currentIndex)
    val mainHaze = remember { HazeState() }
    val playerHaze = remember { HazeState() }

    // Load Home feed on startup (Apple Music iPad style)
    LaunchedEffect(Unit) {
        homeLoading = true
        homeShelves = withContext(Dispatchers.IO) {
            runCatching { YtMusicRepository.home().getOrNull()?.shelves ?: emptyList() }.getOrDefault(emptyList())
        }
        homeLoading = false
    }

    // Load Charts when visiting Charts tab
    LaunchedEffect(dest) {
        if (dest == SidebarDest.CHARTS && chartShelves.isEmpty() && !chartsLoading) {
            chartsLoading = true
            chartShelves = withContext(Dispatchers.IO) {
                runCatching { YtMusicRepository.exploreCharts().getOrDefault(emptyList()) }.getOrDefault(emptyList())
            }
            chartsLoading = false
        }
    }

    // Poll AI Audio Engine
    LaunchedEffect(Unit) {
        while (true) {
            try {
                val text = withContext(Dispatchers.IO) { http.get("$ENGINE_URL/status").bodyAsText() }
                val obj = json.parseToJsonElement(text).jsonObject
                engineConnected = true
                deviceName = obj["device"]?.jsonPrimitive?.content ?: "cpu"
                isPlaying = obj["is_playing"]?.jsonPrimitive?.booleanOrNull ?: false
                isMixing = obj["mixing"]?.jsonPrimitive?.booleanOrNull ?: false
                mixProgress = (obj["mix_progress"]?.jsonPrimitive?.doubleOrNull ?: 0.0).toFloat()
                positionSec = obj["position_sec"]?.jsonPrimitive?.doubleOrNull ?: 0.0
                durationSec = obj["duration_sec"]?.jsonPrimitive?.doubleOrNull ?: 0.0

                val deckAId = obj["deck_a"]?.takeIf { it is JsonObject }?.jsonObject?.get("track_id")?.jsonPrimitive?.content
                if (deckAId != null && pendingPlayIdx == null) {
                    val idx = queue.indexOfFirst { it.id == deckAId }
                    if (idx >= 0) currentIndex = idx
                }

                val prepared = obj["prepared"]?.jsonObject
                if (prepared != null) {
                    for (i in queue.indices) {
                        val item = queue[i]
                        val info = prepared[item.id]?.jsonObject ?: continue
                        val ready = info["stems_ready"]?.jsonPrimitive?.booleanOrNull ?: false
                        val playable = info["playable"]?.jsonPrimitive?.booleanOrNull ?: false
                        val bpm = info["bpm"]?.jsonPrimitive?.doubleOrNull?.takeIf { it > 0 }
                        val err = info["error"]?.jsonPrimitive?.contentOrNull
                        if (ready != item.ready || playable != item.playable || bpm != item.bpm || err != item.error) {
                            queue[i] = item.copy(ready = ready, playable = playable, bpm = bpm, error = err)
                        }
                    }
                }
            } catch (_: Exception) {
                engineConnected = false
            }
            delay(250)
        }
    }

    // Fetch Synced Lyrics when current track changes
    LaunchedEffect(currentTrack?.videoId) {
        val track = currentTrack
        if (track == null) {
            lyricsLines = emptyList()
            lyricsSourceName = null
            return@LaunchedEffect
        }
        lyricsLoading = true
        lyricsLines = emptyList()
        lyricsSourceName = null
        val res = withContext(Dispatchers.IO) {
            runCatching {
                LyricsRepository.lyrics(
                    videoId = track.videoId,
                    title = track.title,
                    artist = track.artist,
                    durationMs = (durationSec * 1000).toLong().coerceAtLeast(180_000L),
                    prioritizeSyllableSync = true,
                )
            }.getOrNull()
        }
        lyricsLines = res?.lines ?: emptyList()
        lyricsSourceName = res?.source?.name
        lyricsLoading = false
    }

    // Fetch Apple Music Animated Artwork (Motion Art) when track changes
    LaunchedEffect(currentTrack?.videoId) {
        val track = currentTrack
        canvasFrames = emptyList()
        canvasFrameIdx = 0
        if (track == null) return@LaunchedEffect
        val loaded = withContext(Dispatchers.IO) {
            runCatching {
                val art = AppleMusicCanvas.search(track.title, track.artist, null) ?: return@runCatching null
                val encoded = URLEncoder.encode(art.url, "UTF-8")
                val metaText = http.get("$ENGINE_URL/canvas?url=$encoded").bodyAsText()
                val meta = json.parseToJsonElement(metaText).jsonObject
                val key = meta["key"]?.jsonPrimitive?.contentOrNull ?: return@runCatching null
                val count = meta["frames"]?.jsonPrimitive?.intOrNull ?: 0
                val fps = meta["fps"]?.jsonPrimitive?.intOrNull ?: 15
                if (count < 4) return@runCatching null
                val imgs = ArrayList<ImageBitmap>(count)
                for (i in 1..count) {
                    val bytes = http.get("$ENGINE_URL/canvas_frame/$key/$i").readRawBytes()
                    imgs.add(SkiaImage.makeFromEncoded(bytes).toComposeImageBitmap())
                }
                fps to imgs
            }.getOrNull()
        }
        if (loaded != null) {
            canvasFps = loaded.first.coerceIn(10, 30)
            canvasFrames = loaded.second
        }
    }

    // Animate canvas frames smoothly while playing
    LaunchedEffect(canvasFrames, isPlaying, nowPlayingExpanded) {
        if (canvasFrames.isEmpty() || !nowPlayingExpanded) return@LaunchedEffect
        val frameDelay = (1000L / canvasFps.coerceAtLeast(10))
        while (true) {
            if (isPlaying) {
                canvasFrameIdx = (canvasFrameIdx + 1) % canvasFrames.size
            }
            delay(frameDelay)
        }
    }

    fun prepareTrack(entry: QueueEntry) {
        if (!requested.add(entry.id)) return
        scope.launch(Dispatchers.IO) {
            val streamUrl = withTimeoutOrNull(6000) {
                runCatching { StreamResolver.resolve(entry.videoId) }.getOrNull()
            }
            val source = streamUrl ?: "https://music.youtube.com/watch?v=${entry.videoId}"
            runCatching {
                http.post("$ENGINE_URL/prepare") {
                    contentType(ContentType.Application.Json)
                    setBody(
                        json.encodeToString(
                            PreparePayload.serializer(),
                            PreparePayload(entry.id, source, entry.videoId, entry.title, entry.artist)
                        )
                    )
                }
            }
        }
    }

    fun playAtIndex(targetIdx: Int) {
        val entry = queue.getOrNull(targetIdx) ?: return
        pendingPlayIdx = targetIdx
        currentIndex = targetIdx
        prepareTrack(entry)
        scope.launch {
            repeat(600) {
                val cur = queue.getOrNull(targetIdx)
                if (cur == null || cur.error != null) {
                    pendingPlayIdx = null
                    return@launch
                }
                if (cur.playable) {
                    val nextId = queue.getOrNull(targetIdx + 1)?.id
                    withContext(Dispatchers.IO) {
                        runCatching {
                            http.post("$ENGINE_URL/play") {
                                contentType(ContentType.Application.Json)
                                setBody(json.encodeToString(PlayPayload.serializer(), PlayPayload(cur.id, nextId)))
                            }
                        }
                    }
                    delay(400)
                    pendingPlayIdx = null
                    return@launch
                }
                delay(200)
            }
            pendingPlayIdx = null
        }
    }

    // Auto-fill Up Next queue using YouTube Music Radio (like Zenith mobile Autoplay)
    var lastRadioSeed by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(currentIndex, queue.size) {
        val cur = queue.getOrNull(currentIndex) ?: return@LaunchedEffect
        prepareTrack(cur)

        // If fewer than 2 songs remain ahead, fetch related Radio tracks automatically
        if (queue.lastIndex - currentIndex < 2 && lastRadioSeed != cur.videoId) {
            lastRadioSeed = cur.videoId
            val radioSongs = withContext(Dispatchers.IO) {
                runCatching { YtMusicRepository.radio(cur.videoId).getOrDefault(emptyList()) }
                    .getOrDefault(emptyList())
            }
            val existingIds = queue.map { it.videoId }.toHashSet()
            radioSongs
                .filter { it.videoId.isNotBlank() && existingIds.add(it.videoId) }
                .take(10)
                .forEach { song ->
                    queue.add(
                        QueueEntry(
                            id = "${song.videoId}_${UUID.randomUUID().toString().take(6)}",
                            videoId = song.videoId,
                            title = song.title,
                            artist = song.artist.ifBlank { "YouTube Music" },
                            thumbnailUrl = highResArt(song.thumbnailUrl),
                        )
                    )
                }
        }

        val next = queue.getOrNull(currentIndex + 1) ?: return@LaunchedEffect
        prepareTrack(next)
        if (pendingPlayIdx == null) {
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

    fun enqueueSong(videoId: String, title: String, artist: String, thumb: String?, playNow: Boolean) {
        val entry = QueueEntry(
            id = "${videoId}_${UUID.randomUUID().toString().take(6)}",
            videoId = videoId,
            title = title,
            artist = artist.ifBlank { "YouTube Music" },
            thumbnailUrl = highResArt(thumb),
        )
        queue.add(entry)
        if (playNow || currentIndex < 0) {
            playAtIndex(queue.lastIndex)
        }
    }

    fun doSearch(q: String = query) {
        val trimmed = q.trim()
        if (trimmed.isBlank()) return
        query = trimmed
        dest = SidebarDest.SEARCH
        searching = true
        scope.launch {
            searchResults = withContext(Dispatchers.IO) {
                runCatching {
                    YtMusicRepository.search(trimmed, SearchFilter.SONGS)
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
            searching = false
        }
    }

    fun pushSettings(
        automix: Boolean? = null,
        vocal: Float? = null,
        spatial: Boolean? = null,
        seek: Double? = null,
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
                                vocal_volume = vocal?.toDouble(),
                                spatial_enabled = spatial,
                                seek_sec = seek,
                                paused = paused,
                            )
                        )
                    )
                }
            }
        }
    }

    Box(modifier = Modifier.fillMaxSize().background(CanvasBg)) {
        // ============================================================
        // iPadOS NavigationSplitView: Persistent Left Sidebar + Canvas
        // ============================================================
        Row(modifier = Modifier.fillMaxSize()) {
            // LEFT SIDEBAR (Apple Music for iPad style)
            Column(
                modifier = Modifier
                    .width(248.dp)
                    .fillMaxHeight()
                    .background(SidebarBg)
                    .padding(horizontal = 14.dp, vertical = 18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // Brand title
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.padding(horizontal = 6.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(30.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(Brush.linearGradient(listOf(AppleRed, Color(0xFFFF6B8B)))),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(Icons.Rounded.MusicNote, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
                    }
                    Text("Zenith", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                }

                // iPadOS Sidebar Search Box
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = { Text("Search", color = Color.White.copy(alpha = 0.45f), fontSize = 13.sp) },
                    leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null, tint = Color.White.copy(alpha = 0.55f), modifier = Modifier.size(18.dp)) },
                    singleLine = true,
                    shape = RoundedCornerShape(10.dp),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { doSearch() }),
                    modifier = Modifier.fillMaxWidth().height(48.dp),
                    textStyle = LocalTextStyle.current.copy(fontSize = 13.sp, color = Color.White),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = AppleRed,
                        unfocusedBorderColor = Color.Transparent,
                        focusedContainerColor = Color(0xFF232329),
                        unfocusedContainerColor = Color(0xFF1F1F25),
                    )
                )

                Text(
                    "Apple Music",
                    color = Color.White.copy(alpha = 0.4f),
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(start = 8.dp, top = 4.dp)
                )

                SidebarRow("Home", Icons.Rounded.Home, dest == SidebarDest.HOME) { dest = SidebarDest.HOME }
                SidebarRow("Charts & New", Icons.Rounded.GridView, dest == SidebarDest.CHARTS) { dest = SidebarDest.CHARTS }
                SidebarRow("Search", Icons.Rounded.Search, dest == SidebarDest.SEARCH) { dest = SidebarDest.SEARCH }

                HorizontalDivider(color = DividerColor, modifier = Modifier.padding(vertical = 4.dp))

                Text(
                    "Library & Mix",
                    color = Color.White.copy(alpha = 0.4f),
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(start = 8.dp)
                )

                SidebarRow("Up Next (${queue.size})", Icons.AutoMirrored.Rounded.QueueMusic, dest == SidebarDest.QUEUE) {
                    dest = SidebarDest.QUEUE
                }

                Spacer(Modifier.weight(1f))

                // Quick Engine & Audio Controls at bottom of iPad sidebar
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = Color(0xFF1E1E24),
                    border = BorderStroke(1.dp, DividerColor)
                ) {
                    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Box(
                                modifier = Modifier
                                    .size(8.dp)
                                    .clip(CircleShape)
                                    .background(if (engineConnected) Color(0xFF34D399) else Color(0xFFF87171))
                            )
                            Text(
                                if (engineConnected) "AI Engine • ${deviceName.uppercase()}" else "Engine Offline",
                                color = Color.White.copy(alpha = 0.85f),
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            CompactPill("AutoMix", automixEnabled, Modifier.weight(1f)) {
                                automixEnabled = !automixEnabled
                                pushSettings(automix = automixEnabled)
                            }
                            CompactPill("Spatial", spatialEnabled, Modifier.weight(1f)) {
                                spatialEnabled = !spatialEnabled
                                pushSettings(spatial = spatialEnabled)
                            }
                        }
                    }
                }
            }

            // Vertical divider between sidebar and main content
            Box(modifier = Modifier.width(1.dp).fillMaxHeight().background(DividerColor))

            // RIGHT MAIN CONTENT AREA + FLOATING iPad LIQUID GLASS MINI-PLAYER BAR
            Box(modifier = Modifier.weight(1f).fillMaxHeight()) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .hazeSource(mainHaze)
                        .padding(start = 28.dp, end = 28.dp, top = 22.dp, bottom = if (currentTrack != null) 104.dp else 20.dp)
                ) {
                    when (dest) {
                        SidebarDest.HOME -> {
                            Text("Home", color = Color.White, fontSize = 32.sp, fontWeight = FontWeight.Bold)
                            Spacer(Modifier.height(6.dp))
                            HorizontalDivider(color = DividerColor)
                            Spacer(Modifier.height(16.dp))
                            ShelvesFeed(
                                shelves = homeShelves,
                                loading = homeLoading,
                                onPlayItem = { item ->
                                    if (!item.videoId.isNullOrBlank()) {
                                        enqueueSong(item.videoId!!, item.title, item.subtitle, item.thumbnailUrl, playNow = true)
                                    } else {
                                        doSearch(item.title)
                                    }
                                },
                                onQueueItem = { item ->
                                    if (!item.videoId.isNullOrBlank()) {
                                        enqueueSong(item.videoId!!, item.title, item.subtitle, item.thumbnailUrl, playNow = false)
                                    }
                                }
                            )
                        }

                        SidebarDest.CHARTS -> {
                            Text("Charts & New", color = Color.White, fontSize = 32.sp, fontWeight = FontWeight.Bold)
                            Spacer(Modifier.height(6.dp))
                            HorizontalDivider(color = DividerColor)
                            Spacer(Modifier.height(16.dp))
                            ShelvesFeed(
                                shelves = chartShelves,
                                loading = chartsLoading,
                                onPlayItem = { item ->
                                    if (!item.videoId.isNullOrBlank()) {
                                        enqueueSong(item.videoId!!, item.title, item.subtitle, item.thumbnailUrl, playNow = true)
                                    } else {
                                        doSearch(item.title)
                                    }
                                },
                                onQueueItem = { item ->
                                    if (!item.videoId.isNullOrBlank()) {
                                        enqueueSong(item.videoId!!, item.title, item.subtitle, item.thumbnailUrl, playNow = false)
                                    }
                                }
                            )
                        }

                        SidebarDest.SEARCH -> {
                            Text("Search", color = Color.White, fontSize = 32.sp, fontWeight = FontWeight.Bold)
                            Spacer(Modifier.height(12.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                                OutlinedTextField(
                                    value = query,
                                    onValueChange = { query = it },
                                    modifier = Modifier.weight(1f),
                                    placeholder = { Text("Artists, Songs, Lyrics, and More", color = Color.White.copy(alpha = 0.45f)) },
                                    leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null, tint = Color.White.copy(alpha = 0.6f)) },
                                    singleLine = true,
                                    shape = RoundedCornerShape(12.dp),
                                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                                    keyboardActions = KeyboardActions(onSearch = { doSearch() }),
                                    colors = OutlinedTextFieldDefaults.colors(
                                        focusedBorderColor = AppleRed,
                                        unfocusedBorderColor = DividerColor,
                                        focusedContainerColor = Color(0xFF1A1A20),
                                        unfocusedContainerColor = Color(0xFF16161C),
                                        focusedTextColor = Color.White,
                                        unfocusedTextColor = Color.White,
                                    )
                                )
                                Button(
                                    onClick = { doSearch() },
                                    modifier = Modifier.height(54.dp),
                                    shape = RoundedCornerShape(12.dp),
                                    colors = ButtonDefaults.buttonColors(containerColor = AppleRed)
                                ) {
                                    Text(if (searching) "..." else "Search", fontWeight = FontWeight.SemiBold)
                                }
                            }
                            Spacer(Modifier.height(16.dp))
                            if (searching) {
                                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                    CircularProgressIndicator(color = AppleRed)
                                }
                            } else if (searchResults.isEmpty()) {
                                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                    Text("พิมพ์ชื่อเพลงหรือศิลปินที่ต้องการค้นหา", color = Color.White.copy(alpha = 0.5f), fontSize = 15.sp)
                                }
                            } else {
                                LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    itemsIndexed(searchResults) { _, song ->
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clip(RoundedCornerShape(12.dp))
                                                .background(Color(0xFF15151B))
                                                .clickable {
                                                    enqueueSong(song.videoId, song.title, song.artist, song.thumbnailUrl, playNow = true)
                                                }
                                                .padding(10.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(14.dp)
                                        ) {
                                            ArtworkBox(highResArt(song.thumbnailUrl), 52.dp, 8.dp)
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(song.title, color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                                Text(song.artist, color = Color.White.copy(alpha = 0.6f), fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            }
                                            song.durationText?.let { Text(it, color = Color.White.copy(alpha = 0.45f), fontSize = 12.sp) }
                                            IconButton(onClick = { enqueueSong(song.videoId, song.title, song.artist, song.thumbnailUrl, playNow = true) }) {
                                                Icon(Icons.Rounded.PlayArrow, contentDescription = "Play", tint = AppleRed)
                                            }
                                            IconButton(onClick = { enqueueSong(song.videoId, song.title, song.artist, song.thumbnailUrl, playNow = false) }) {
                                                Icon(Icons.AutoMirrored.Rounded.PlaylistAdd, contentDescription = "Add to Up Next", tint = Color.White.copy(alpha = 0.8f))
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        SidebarDest.QUEUE -> {
                            Text("Up Next", color = Color.White, fontSize = 32.sp, fontWeight = FontWeight.Bold)
                            Spacer(Modifier.height(6.dp))
                            HorizontalDivider(color = DividerColor)
                            Spacer(Modifier.height(14.dp))
                            QueueListPanel(
                                queue = queue,
                                currentIndex = currentIndex,
                                requested = requested,
                                onSelect = { playAtIndex(it) }
                            )
                        }
                    }
                }

                // ========================================================
                // iPadOS Floating LIQUID GLASS Now-Playing Pill (Zenith Android style)
                // ========================================================
                if (currentTrack != null) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .padding(horizontal = 24.dp, vertical = 16.dp)
                            .fillMaxWidth()
                            .height(70.dp)
                            .liquidGlass(
                                hazeState = mainHaze,
                                shape = RoundedCornerShape(24.dp),
                                tint = Color(0xFF1A1A22),
                                tintAlpha = 0.48f,
                                blurRadius = 28.dp,
                                elevation = 22.dp,
                            )
                            .clickable { nowPlayingExpanded = true }
                    ) {
                        Column(modifier = Modifier.fillMaxSize()) {
                            // Thin top progress hairline
                            val progress = if (durationSec > 0) (positionSec / durationSec).toFloat().coerceIn(0f, 1f) else 0f
                            Box(modifier = Modifier.fillMaxWidth().height(2.5.dp).background(Color(0x20FFFFFF))) {
                                Box(modifier = Modifier.fillMaxWidth(progress).fillMaxHeight().background(AppleRed))
                            }
                            Row(
                                modifier = Modifier.weight(1f).fillMaxWidth().padding(horizontal = 16.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                ArtworkBox(currentTrack.thumbnailUrl, 46.dp, 10.dp)
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(currentTrack.title, color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(
                                        buildString {
                                            append(currentTrack.artist)
                                            if (isMixing) append("  •  AutoMixing ${(mixProgress * 100).toInt()}%")
                                            else if (currentTrack.ready) append("  •  4-Stem Ready")
                                            else if (currentTrack.playable) append("  •  Separating Stems...")
                                        },
                                        color = if (isMixing) AppleRed else Color.White.copy(alpha = 0.68f),
                                        fontSize = 12.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                IconButton(
                                    enabled = currentIndex > 0,
                                    onClick = { playAtIndex(currentIndex - 1) }
                                ) {
                                    Icon(Icons.Rounded.SkipPrevious, contentDescription = null, tint = Color.White)
                                }
                                IconButton(onClick = { pushSettings(paused = isPlaying) }) {
                                    Icon(
                                        if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                                        contentDescription = null,
                                        tint = Color.White,
                                        modifier = Modifier.size(28.dp)
                                    )
                                }
                                IconButton(
                                    enabled = currentIndex + 1 < queue.size,
                                    onClick = { playAtIndex(currentIndex + 1) }
                                ) {
                                    Icon(Icons.Rounded.SkipNext, contentDescription = null, tint = Color.White)
                                }
                                Spacer(Modifier.width(4.dp))
                                IconButton(onClick = {
                                    playerSideTab = PlayerSideTab.LYRICS
                                    nowPlayingExpanded = true
                                }) {
                                    Icon(Icons.Rounded.Lyrics, contentDescription = "Lyrics & Sing", tint = Color.White.copy(alpha = 0.88f))
                                }
                                IconButton(onClick = { nowPlayingExpanded = true }) {
                                    Icon(Icons.Rounded.KeyboardArrowUp, contentDescription = "Expand", tint = Color.White)
                                }
                            }
                        }
                    }
                }
            }
        }

        // =================================================================
        // FULL-SCREEN iPadOS APPLE MUSIC NOW PLAYING + SING LYRICS OVERLAY
        // =================================================================
        AnimatedVisibility(
            visible = nowPlayingExpanded && currentTrack != null,
            enter = slideInVertically(initialOffsetY = { it / 2 }, animationSpec = tween(320)) + fadeIn(tween(240)),
            exit = slideOutVertically(targetOffsetY = { it / 2 }, animationSpec = tween(260)) + fadeOut(tween(200))
        ) {
            val track = currentTrack ?: return@AnimatedVisibility
            val mixGlow by animateColorAsState(
                if (isMixing) Color(0x4DFF2D55) else Color.Transparent,
                animationSpec = tween(600)
            )
            Box(modifier = Modifier.fillMaxSize().background(Color.Black)) {
                // Backdrop layer marked as hazeSource for real-time Liquid Glass refraction
                Box(modifier = Modifier.fillMaxSize().hazeSource(playerHaze)) {
                    if (track.thumbnailUrl != null) {
                        AsyncImage(
                            model = track.thumbnailUrl,
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize().scale(1.45f).blur(100.dp).alpha(0.65f)
                        )
                    }
                    AnimatedFluidGlow(active = isPlaying)
                    Box(
                        modifier = Modifier.fillMaxSize().background(
                            Brush.verticalGradient(listOf(Color(0x55000000), Color(0xAA08080C), Color(0xE6050508)))
                        )
                    )
                    Box(modifier = Modifier.fillMaxSize().background(mixGlow))
                }

                Column(modifier = Modifier.fillMaxSize().padding(horizontal = 36.dp, vertical = 18.dp)) {
                    // Top iPadOS Grabber / Collapse button
                    Box(modifier = Modifier.fillMaxWidth()) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.Center)
                                .width(46.dp)
                                .height(5.dp)
                                .clip(CircleShape)
                                .background(Color.White.copy(alpha = 0.35f))
                                .clickable { nowPlayingExpanded = false }
                        )
                        IconButton(
                            onClick = { nowPlayingExpanded = false },
                            modifier = Modifier.align(Alignment.CenterEnd)
                        ) {
                            Icon(Icons.Rounded.KeyboardArrowDown, contentDescription = "Close", tint = Color.White, modifier = Modifier.size(30.dp))
                        }
                    }

                    // Split iPad Now Playing: Left Art & Controls | Right Synced Lyrics / Up Next
                    Row(
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(42.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        // Left Column
                        Column(
                            modifier = Modifier.weight(0.45f).fillMaxHeight(),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center
                        ) {
                            val artSize by animateDpAsState(if (isPlaying) 320.dp else 288.dp, animationSpec = tween(350))
                            Box(
                                modifier = Modifier
                                    .size(artSize)
                                    .shadow(32.dp, RoundedCornerShape(22.dp))
                                    .clip(RoundedCornerShape(22.dp))
                                    .background(SurfaceContainer),
                                contentAlignment = Alignment.Center
                            ) {
                                val motionFrame = canvasFrames.getOrNull(canvasFrameIdx)
                                if (motionFrame != null) {
                                    Image(
                                        bitmap = motionFrame,
                                        contentDescription = track.title,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier.fillMaxSize()
                                    )
                                } else if (track.thumbnailUrl != null) {
                                    AsyncImage(
                                        model = track.thumbnailUrl,
                                        contentDescription = track.title,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier.fillMaxSize()
                                    )
                                } else {
                                    Icon(Icons.Rounded.Album, contentDescription = null, tint = Color.White.copy(alpha = 0.4f), modifier = Modifier.size(96.dp))
                                }
                                if (motionFrame != null) {
                                    Surface(
                                        modifier = Modifier.align(Alignment.TopEnd).padding(10.dp),
                                        shape = RoundedCornerShape(999.dp),
                                        color = Color(0x88000000)
                                    ) {
                                        Text(
                                            "MOTION",
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                            color = Color.White,
                                            fontSize = 9.sp,
                                            fontWeight = FontWeight.Bold
                                        )
                                    }
                                }
                            }

                            Spacer(Modifier.height(26.dp))

                            Column(modifier = Modifier.fillMaxWidth(0.92f)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(track.title, color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text(track.artist, color = Color.White.copy(alpha = 0.72f), fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                    Surface(
                                        shape = RoundedCornerShape(8.dp),
                                        color = if (isMixing) AppleRed else Color(0x2BFFFFFF)
                                    ) {
                                        Text(
                                            when {
                                                isMixing -> "AutoMix ${(mixProgress * 100).toInt()}%"
                                                track.ready -> "4-STEM AI"
                                                track.playable -> "SEPARATING..."
                                                else -> "LOADING..."
                                            },
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                            color = Color.White,
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.Bold
                                        )
                                    }
                                }

                                Spacer(Modifier.height(10.dp))

                                LiquidGlassSlider(
                                    value = if (durationSec > 0) (positionSec / durationSec).toFloat().coerceIn(0f, 1f) else 0f,
                                    onValueChange = { frac -> if (durationSec > 0) pushSettings(seek = frac * durationSec) },
                                    activeColor = Color.White,
                                    inactiveColor = Color.White.copy(alpha = 0.24f),
                                )
                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                    Text(formatSec(positionSec), color = Color.White.copy(alpha = 0.6f), fontSize = 11.sp)
                                    track.bpm?.let { Text("${"%.0f".format(it)} BPM", color = Color.White.copy(alpha = 0.55f), fontSize = 11.sp) }
                                    Text("-${formatSec((durationSec - positionSec).coerceAtLeast(0.0))}", color = Color.White.copy(alpha = 0.6f), fontSize = 11.sp)
                                }

                                Spacer(Modifier.height(10.dp))

                                // Transport Controls
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.Center,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    IconButton(enabled = currentIndex > 0, onClick = { playAtIndex(currentIndex - 1) }) {
                                        Icon(Icons.Rounded.SkipPrevious, contentDescription = null, tint = Color.White, modifier = Modifier.size(36.dp))
                                    }
                                    Spacer(Modifier.width(24.dp))
                                    Box(
                                        modifier = Modifier
                                            .size(64.dp)
                                            .clip(CircleShape)
                                            .background(Color.White)
                                            .clickable { pushSettings(paused = isPlaying) },
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(
                                            if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                                            contentDescription = null,
                                            tint = Color(0xFF0A0A0E),
                                            modifier = Modifier.size(36.dp)
                                        )
                                    }
                                    Spacer(Modifier.width(24.dp))
                                    IconButton(enabled = currentIndex + 1 < queue.size, onClick = { playAtIndex(currentIndex + 1) }) {
                                        Icon(Icons.Rounded.SkipNext, contentDescription = null, tint = Color.White, modifier = Modifier.size(36.dp))
                                    }
                                }

                                Spacer(Modifier.height(16.dp))

                                // Apple Music Sing Liquid Glass Dock + AutoMix/Spatial pills
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .liquidGlass(
                                            hazeState = playerHaze,
                                            shape = RoundedCornerShape(22.dp),
                                            tint = Color(0xFF181820),
                                            tintAlpha = 0.42f,
                                            blurRadius = 26.dp,
                                            elevation = 16.dp,
                                        )
                                ) {
                                    Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                                Icon(Icons.Rounded.Mic, contentDescription = null, tint = AppleRed, modifier = Modifier.size(16.dp))
                                                Text(
                                                    if (track.playable && !track.ready) "Sing (กำลังแยกเสียงร้อง...)" else "Apple Music Sing",
                                                    color = Color.White,
                                                    fontSize = 12.sp,
                                                    fontWeight = FontWeight.SemiBold
                                                )
                                            }
                                            Text("${(vocalVolume * 100).toInt()}%", color = AppleRed, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                        }
                                        LiquidGlassSlider(
                                            value = vocalVolume,
                                            onValueChange = {
                                                vocalVolume = it
                                                pushSettings(vocal = it)
                                            },
                                            activeColor = AppleRed,
                                            inactiveColor = Color.White.copy(alpha = 0.22f),
                                        )
                                        Spacer(Modifier.height(4.dp))
                                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            LiquidGlassPill("AutoMix", automixEnabled, playerHaze, Modifier.weight(1f), Icons.Rounded.GraphicEq) {
                                                automixEnabled = !automixEnabled
                                                pushSettings(automix = automixEnabled)
                                            }
                                            LiquidGlassPill("Spatial", spatialEnabled, playerHaze, Modifier.weight(1f), Icons.Rounded.SurroundSound) {
                                                spatialEnabled = !spatialEnabled
                                                pushSettings(spatial = spatialEnabled)
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        // Right Column: Apple Music Sing Lyrics / Up Next
                        Column(modifier = Modifier.weight(0.55f).fillMaxHeight()) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    LiquidGlassPill("Lyrics", playerSideTab == PlayerSideTab.LYRICS, playerHaze, icon = Icons.Rounded.Lyrics) {
                                        playerSideTab = PlayerSideTab.LYRICS
                                    }
                                    LiquidGlassPill("Up Next (${queue.size})", playerSideTab == PlayerSideTab.QUEUE, playerHaze, icon = Icons.AutoMirrored.Rounded.QueueMusic) {
                                        playerSideTab = PlayerSideTab.QUEUE
                                    }
                                }
                                if (playerSideTab == PlayerSideTab.LYRICS && lyricsSourceName != null) {
                                    Text(lyricsSourceName!!, color = Color.White.copy(alpha = 0.45f), fontSize = 11.sp)
                                }
                            }
                            Spacer(Modifier.height(14.dp))
                            AnimatedContent(targetState = playerSideTab, modifier = Modifier.weight(1f)) { tab ->
                                when (tab) {
                                    PlayerSideTab.LYRICS -> SyncedLyricsPanel(
                                        lines = lyricsLines,
                                        loading = lyricsLoading,
                                        positionMs = (positionSec * 1000).toLong(),
                                        onSeekMs = { ms -> pushSettings(seek = ms / 1000.0) }
                                    )
                                    PlayerSideTab.QUEUE -> QueueListPanel(
                                        queue = queue,
                                        currentIndex = currentIndex,
                                        requested = requested,
                                        onSelect = { playAtIndex(it) }
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ShelvesFeed(
    shelves: List<HomeShelf>,
    loading: Boolean,
    onPlayItem: (ShelfItem) -> Unit,
    onQueueItem: (ShelfItem) -> Unit,
) {
    if (loading) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            CircularProgressIndicator(color = AppleRed)
        }
        return
    }
    if (shelves.isEmpty()) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text("โหลดหน้า Home ไม่สำเร็จ — ลองใช้ช่อง Search ด้านซ้ายได้เลยครับ", color = Color.White.copy(alpha = 0.55f))
        }
        return
    }
    val scope = rememberCoroutineScope()
    LazyColumn(verticalArrangement = Arrangement.spacedBy(26.dp)) {
        items(shelves) { shelf ->
            val rowState = rememberLazyListState()
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        if (shelf.subtitle.isNotBlank()) {
                            Text(shelf.subtitle.uppercase(), color = Color.White.copy(alpha = 0.45f), fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                        }
                        Text(shelf.title, color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Box(
                            modifier = Modifier
                                .size(30.dp)
                                .clip(CircleShape)
                                .background(Color.White.copy(alpha = if (rowState.canScrollBackward) 0.14f else 0.05f))
                                .clickable(enabled = rowState.canScrollBackward) {
                                    scope.launch { rowState.animateScrollBy(-420f) }
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                Icons.Rounded.ChevronLeft,
                                contentDescription = "Scroll Left",
                                tint = Color.White.copy(alpha = if (rowState.canScrollBackward) 0.92f else 0.30f),
                                modifier = Modifier.size(18.dp)
                            )
                        }
                        Box(
                            modifier = Modifier
                                .size(30.dp)
                                .clip(CircleShape)
                                .background(Color.White.copy(alpha = if (rowState.canScrollForward) 0.14f else 0.05f))
                                .clickable(enabled = rowState.canScrollForward) {
                                    scope.launch { rowState.animateScrollBy(420f) }
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                Icons.Rounded.ChevronRight,
                                contentDescription = "Scroll Right",
                                tint = Color.White.copy(alpha = if (rowState.canScrollForward) 0.92f else 0.30f),
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }
                LazyRow(
                    state = rowState,
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .pointerInput(rowState) {
                            detectHorizontalDragGestures { change, dragAmount ->
                                change.consume()
                                scope.launch { rowState.scrollBy(-dragAmount) }
                            }
                        }
                ) {
                    items(shelf.items) { item ->
                        Column(
                            modifier = Modifier
                                .width(164.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .clickable { onPlayItem(item) },
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Box(modifier = Modifier.size(164.dp)) {
                                ArtworkBox(highResArt(item.thumbnailUrl), 164.dp, 12.dp)
                                if (!item.videoId.isNullOrBlank()) {
                                    Box(
                                        modifier = Modifier
                                            .align(Alignment.BottomEnd)
                                            .padding(8.dp)
                                            .size(30.dp)
                                            .clip(CircleShape)
                                            .background(Color(0xAA000000))
                                            .clickable { onQueueItem(item) },
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(Icons.AutoMirrored.Rounded.PlaylistAdd, contentDescription = "Queue", tint = Color.White, modifier = Modifier.size(17.dp))
                                    }
                                }
                            }
                            Text(item.title, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(item.subtitle, color = Color.White.copy(alpha = 0.58f), fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
                HorizontalScrollbar(
                    adapter = rememberScrollbarAdapter(rowState),
                    modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                    style = ScrollbarStyle(
                        minimalHeight = 16.dp,
                        thickness = 6.dp,
                        shape = CircleShape,
                        hoverDurationMillis = 200,
                        unhoverColor = Color.White.copy(alpha = 0.16f),
                        hoverColor = Color.White.copy(alpha = 0.40f)
                    )
                )
            }
        }
    }
}

@Composable
private fun QueueListPanel(
    queue: List<QueueEntry>,
    currentIndex: Int,
    requested: Set<String>,
    onSelect: (Int) -> Unit,
) {
    if (queue.isEmpty()) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text("ยังไม่มีเพลงในคิว — กดเลือกเพลงจาก Home หรือ Search ได้เลย", color = Color.White.copy(alpha = 0.55f))
        }
        return
    }
    LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        itemsIndexed(queue) { idx, item ->
            val isCur = idx == currentIndex
            val isNext = idx == currentIndex + 1
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(
                        when {
                            isCur -> Color(0x38FA2D48)
                            isNext -> Color(0x2634D399)
                            else -> Color(0x16FFFFFF)
                        }
                    )
                    .clickable { onSelect(idx) }
                    .padding(10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                ArtworkBox(item.thumbnailUrl, 44.dp, 8.dp)
                Column(modifier = Modifier.weight(1f)) {
                    Text(item.title, color = Color.White, fontWeight = if (isCur) FontWeight.Bold else FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        buildString {
                            append(item.artist)
                            item.bpm?.let { append(" • ${"%.0f".format(it)} BPM") }
                        },
                        color = Color.White.copy(alpha = 0.62f),
                        fontSize = 12.sp,
                        maxLines = 1
                    )
                }
                Text(
                    when {
                        item.error != null -> "Error"
                        item.ready -> "4-Stem ✓"
                        item.playable -> "AI..."
                        requested.contains(item.id) -> "Loading..."
                        else -> "Queued"
                    },
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = when {
                        item.error != null -> Color(0xFFF87171)
                        item.ready -> Color(0xFF34D399)
                        item.playable -> Color(0xFF93C5FD)
                        else -> Color.White.copy(alpha = 0.6f)
                    }
                )
            }
        }
    }
}

@Composable
private fun SyncedLyricsPanel(
    lines: List<LyricLine>,
    loading: Boolean,
    positionMs: Long,
    onSeekMs: (Long) -> Unit,
) {
    if (loading) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            CircularProgressIndicator(color = Color.White.copy(alpha = 0.8f), strokeWidth = 2.dp)
        }
        return
    }
    if (lines.isEmpty()) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text("ไม่พบเนื้อเพลงซิงก์สำหรับเพลงนี้", color = Color.White.copy(alpha = 0.55f), fontSize = 16.sp)
        }
        return
    }
    val activeIdx = remember(lines, positionMs) {
        var idx = -1
        for (i in lines.indices) {
            if (lines[i].timeMs <= positionMs) idx = i else break
        }
        idx
    }
    val listState = rememberLazyListState()
    LaunchedEffect(activeIdx) {
        if (activeIdx >= 0) listState.animateScrollToItem((activeIdx - 2).coerceAtLeast(0))
    }
    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(vertical = 42.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp)
    ) {
        itemsIndexed(lines) { i, line ->
            val isActive = i == activeIdx
            val alpha by animateFloatAsState(if (isActive) 1f else if (i < activeIdx) 0.30f else 0.48f, animationSpec = tween(250))
            Text(
                text = line.text,
                color = Color.White.copy(alpha = alpha),
                fontSize = if (isActive) 28.sp else 22.sp,
                lineHeight = if (isActive) 36.sp else 30.sp,
                fontWeight = if (isActive) FontWeight.Bold else FontWeight.SemiBold,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .clickable { onSeekMs(line.timeMs) }
                    .padding(horizontal = 8.dp, vertical = 4.dp)
            )
        }
    }
}

@Composable
private fun ArtworkBox(url: String?, size: androidx.compose.ui.unit.Dp, radius: androidx.compose.ui.unit.Dp) {
    Box(
        modifier = Modifier.size(size).clip(RoundedCornerShape(radius)).background(Color(0xFF24242C)),
        contentAlignment = Alignment.Center
    ) {
        if (url != null) {
            AsyncImage(model = url, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        } else {
            Icon(Icons.Rounded.MusicNote, contentDescription = null, tint = Color.White.copy(alpha = 0.4f))
        }
    }
}

@Composable
private fun SidebarRow(label: String, icon: ImageVector, selected: Boolean, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(if (selected) Color(0xFF282830) else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Icon(icon, contentDescription = null, tint = if (selected) AppleRed else Color.White.copy(alpha = 0.72f), modifier = Modifier.size(20.dp))
        Text(
            label,
            color = if (selected) Color.White else Color.White.copy(alpha = 0.82f),
            fontSize = 14.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium
        )
    }
}

@Composable
private fun CompactPill(text: String, selected: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(999.dp))
            .background(if (selected) AppleRed else Color(0x26FFFFFF))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(text, color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun AnimatedFluidGlow(active: Boolean) {
    val transition = rememberInfiniteTransition()
    val phase by transition.animateFloat(
        initialValue = 0f,
        targetValue = (2.0 * Math.PI).toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = if (active) 12000 else 28000, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        )
    )
    Canvas(modifier = Modifier.fillMaxSize().alpha(0.32f)) {
        val w = size.width
        val h = size.height
        val c1 = Offset(w * (0.3f + 0.18f * cos(phase)), h * (0.35f + 0.15f * sin(phase)))
        val c2 = Offset(w * (0.72f + 0.16f * sin(phase)), h * (0.65f + 0.14f * cos(phase)))
        drawCircle(
            brush = Brush.radialGradient(listOf(AppleRed.copy(alpha = 0.55f), Color.Transparent), center = c1, radius = w * 0.52f),
            radius = w * 0.52f,
            center = c1
        )
        drawCircle(
            brush = Brush.radialGradient(listOf(Color(0xFF0A84FF).copy(alpha = 0.45f), Color.Transparent), center = c2, radius = w * 0.55f),
            radius = w * 0.55f,
            center = c2
        )
    }
}

private fun formatSec(sec: Double): String {
    val total = sec.toInt().coerceAtLeast(0)
    return "%d:%02d".format(total / 60, total % 60)
}
