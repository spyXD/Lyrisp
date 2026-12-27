package com.music.zenith.desktoporiginal

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode as AnimRepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.ui.platform.LocalDensity
import com.music.zenith.data.SongInfo
import com.music.zenith.data.compactCount
import com.music.zenith.data.model.Song
import com.music.zenith.ui.graphics.smootherStep
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.PlaylistAdd
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.automirrored.rounded.VolumeDown
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import coil3.SingletonImageLoader
import coil3.compose.AsyncImagePainter
import coil3.compose.LocalPlatformContext
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.toBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.onPointerEvent
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import coil3.compose.AsyncImage
import dev.chrisbanes.haze.hazeSource
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin

/**
 * Full-screen Apple Music Now Playing Experience for Desktop PC:
 * - Centered vertical Left Column (Artwork/Motion Canvas with ZERO replay click on artwork!)
 * - Word-by-Word 60fps Karaoke Lyrics OR Continue Playing Queue on the right
 * - Exclusive ActiveOverlay popovers (never overlap each other; click empty space or Esc closes)
 */
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
fun NowPlayingView(
    session: ZenithSessionState,
    onCollapse: () -> Unit,
    onPlayPause: () -> Unit,
    onPrev: () -> Unit,
    onNext: () -> Unit,
    onPlayQueueIdx: (Int) -> Unit,
    onMoveQueueItem: (Int, Int) -> Unit,
    onSeekSec: (Double) -> Unit,
    onVolumeChange: (Float) -> Unit,
    onVocalVolumeChange: (Float) -> Unit,
    onAutomixToggle: (Boolean) -> Unit,
    onSpatialToggle: (Boolean) -> Unit,
    onRefreshOutputs: () -> Unit,
    onSelectOutput: (OutputDeviceItem) -> Unit,
    onSearchArtist: (String) -> Unit,
    onMiniSearch: (String) -> Unit,
    onPlayNextSong: (Song) -> Unit,
    onAddToQueue: (Song) -> Unit,
) {
    val active = session.currentItem ?: return
    val artUrl = hiResArt(active.song.thumbnailUrl)
    val bgArtUrl = backdropArt(active.song.thumbnailUrl)
    val motionFrame = session.canvasFrames.getOrNull(session.canvasIdx)
    val isSplit = session.rightMode != PlayerRightMode.NONE
    val isFav = active.song.videoId in session.favoriteIds
    val popoverEnter = liquidGlassEnter()
    val popoverExit = liquidGlassExit()

    // 60/120fps isolated smooth clock for Word-by-Word Karaoke sweep (read ONLY inside lambda -> zero outer recompositions!)
    val smoothPosMsState = remember { mutableLongStateOf((session.positionSec * 1000.0).toLong()) }
    var topEdgeMouseNear by remember { mutableStateOf(false) }
    val collapseInteraction = remember { MutableInteractionSource() }
    val collapseHovered by collapseInteraction.collectIsHoveredAsState()
    // Ultra-tight 8.dp (~8px) top-edge sensor so normal lyrics hovering NEVER triggers the collapse pill!
    val revealThresholdPx = with(LocalDensity.current) { 8.dp.toPx() }
    val showTopCollapse = topEdgeMouseNear || collapseHovered
    LaunchedEffect(session.positionSec) {
        val polledMs = (session.positionSec * 1000.0).toLong()
        if (abs(polledMs - smoothPosMsState.longValue) > 350L || !session.isPlaying) {
            smoothPosMsState.longValue = polledMs
        }
    }
    LaunchedEffect(session.isPlaying, session.playerOpen, session.pcSettings.highRefreshRate120Fps) {
        if (!session.isPlaying || !session.playerOpen) return@LaunchedEffect
        val is120 = session.pcSettings.highRefreshRate120Fps
        var lastNs = 0L
        while (true) {
            if (is120) {
                withFrameNanos { ns ->
                    if (lastNs != 0L) {
                        val dtMs = ((ns - lastNs) / 1_000_000L).coerceIn(0L, 100L)
                        smoothPosMsState.longValue += dtMs
                    }
                    lastNs = ns
                }
            } else {
                kotlinx.coroutines.delay(16L)
                val nowNs = System.nanoTime()
                if (lastNs != 0L) {
                    val dtMs = ((nowNs - lastNs) / 1_000_000L).coerceIn(0L, 100L)
                    smoothPosMsState.longValue += dtMs
                }
                lastNs = nowNs
            }
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .onPointerEvent(PointerEventType.Move) { ev ->
                val y = ev.changes.firstOrNull()?.position?.y ?: Float.MAX_VALUE
                val nearTop = y <= revealThresholdPx
                if (nearTop != topEdgeMouseNear) topEdgeMouseNear = nearTop
            }
            .onPointerEvent(PointerEventType.Enter) { ev ->
                val y = ev.changes.firstOrNull()?.position?.y ?: Float.MAX_VALUE
                topEdgeMouseNear = y <= revealThresholdPx
            }
            .onPointerEvent(PointerEventType.Exit) {
                topEdgeMouseNear = false
            }
            .pointerInput(session.activeOverlay) {
                if (session.activeOverlay != ActiveOverlay.NONE) {
                    detectTapGestures { session.closeOverlays() }
                }
            },
    ) {
        // 1. Ambient-Light Color-Blend Backdrop (smooth motion & bass-reactive glow when enabled; strictly static when OFF!)
        NowPlayingBackdrop(
            bgArtUrl = bgArtUrl,
            isKaraoke = session.karaokeMode,
            isSplit = isSplit,
            isMixing = session.isMixing,
            mixProgressProvider = { session.mixProgress },
            bassLevelProvider = { session.bassLevel },
            isPlaying = session.isPlaying,
            hazeState = session.playerHaze,
        )

        // 2. Auto-hiding Top-center Liquid Glass Water-Drop Collapse Pill (drops only when cursor enters ~5-8px top edge!)
        AnimatedVisibility(
            visible = showTopCollapse,
            modifier = Modifier.align(Alignment.TopCenter).padding(top = 18.dp).zIndex(20f),
            enter = liquidGlassDropEnter(),
            exit = liquidGlassDropExit(),
        ) {
            Row(
                modifier = Modifier
                    .heightIn(min = 32.dp)
                    .glassJelly(pressScale = 1.07f)
                    .hoverable(collapseInteraction)
                    .pointerHoverIcon(PointerIcon.Hand)
                    .liquidGlass(
                        hazeState = session.playerHaze,
                        shape = CircleShape,
                        tint = if (collapseHovered) Color(0xFF3E3E4A) else Color(0xFF141418),
                        tintAlpha = if (collapseHovered) 0.28f else 0.16f,
                        blurRadius = 12.dp,
                        elevation = 10.dp,
                    )
                    .clickable { onCollapse() }
                    .padding(horizontal = 18.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                Icon(Icons.Rounded.KeyboardArrowDown, contentDescription = "Collapse Player (Esc)", tint = Color.White.copy(alpha = 0.94f), modifier = Modifier.size(16.dp))
                if (collapseHovered) {
                    Text("Esc", color = Color.White.copy(alpha = 0.88f), fontSize = 11.sp, fontWeight = FontWeight.Medium)
                }
            }
        }

        // 3. Top-right Sing Mode Capsule + Mini Quick Search + Independent 3-Row `文A` Menu
        if (session.rightMode == PlayerRightMode.LYRICS || session.karaokeMode) {
            val singExpanded = session.showSingSlider
            val capsuleHeight by animateDpAsState(
                targetValue = if (singExpanded) 150.dp else 44.dp,
                animationSpec = spring(dampingRatio = 0.86f, stiffness = Spring.StiffnessMediumLow),
            )
            val smoothVocal by animateFloatAsState(
                targetValue = session.vocalVolume.coerceIn(0f, 1f),
                animationSpec = spring(dampingRatio = 0.94f, stiffness = Spring.StiffnessMedium),
            )
            var capsuleHeightPx by remember { mutableStateOf(150f) }

            Column(
                modifier = Modifier
                    .zIndex(12f)
                    .align(Alignment.TopEnd)
                    .padding(top = 42.dp, end = 24.dp),
                horizontalAlignment = Alignment.End,
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (session.karaokeMode) {
                    Row(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(AppleRed.copy(alpha = 0.82f))
                            .pointerHoverIcon(PointerIcon.Hand)
                            .clickable { session.karaokeMode = false }
                            .padding(horizontal = 12.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(Icons.Rounded.Mic, contentDescription = null, tint = Color.White, modifier = Modifier.size(14.dp))
                        Text("Karaoke · ออกจากโหมด", color = Color.White, fontSize = 11.5.sp, fontWeight = FontWeight.Bold)
                    }
                }
                val isDeluxeSingReady = (session.editionName.equals("deluxe", ignoreCase = true) || session.editionName.equals("pro", ignoreCase = true)) && session.proInstalled
                val singControlExpanded = isDeluxeSingReady && singExpanded
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (singControlExpanded) {
                        Text(
                            "${(session.vocalVolume * 100).toInt()}%",
                            color = Color.White.copy(alpha = 0.88f),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(Color(0x66141418))
                                .padding(horizontal = 8.dp, vertical = 3.dp),
                        )
                    }
                    Box(
                        modifier = Modifier
                            .width(44.dp)
                            .height(if (isDeluxeSingReady) capsuleHeight else 44.dp)
                            .glassJelly(pressScale = 1.05f)
                            .pointerHoverIcon(PointerIcon.Hand)
                            .liquidGlass(
                                hazeState = session.playerHaze,
                                shape = CircleShape,
                                tint = Color(0xFF141418),
                                tintAlpha = if (isDeluxeSingReady) 0.20f else 0.14f,
                                blurRadius = 12.dp,
                                elevation = 12.dp,
                            )
                            .onSizeChanged { capsuleHeightPx = it.height.toFloat().coerceAtLeast(1f) }
                            .onPointerEvent(PointerEventType.Scroll) { ev ->
                                if (!isDeluxeSingReady) return@onPointerEvent
                                val delta = ev.changes.firstOrNull()?.scrollDelta?.y ?: 0f
                                if (delta != 0f) {
                                    if (!singExpanded) session.showSingSlider = true
                                    val next = (session.vocalVolume - delta * 0.06f).coerceIn(0f, 1f)
                                    session.vocalVolume = next
                                    onVocalVolumeChange(next)
                                }
                            }
                            .pointerInput(singExpanded, isDeluxeSingReady) {
                                detectTapGestures { offset ->
                                    if (!isDeluxeSingReady) {
                                        session.showSingSlider = false
                                        session.closeOverlays()
                                        session.showSettingsDialog = true
                                        return@detectTapGestures
                                    }
                                    if (!singExpanded) {
                                        session.showSingSlider = true
                                        if (session.vocalVolume > 0.95f) {
                                            session.vocalVolume = 0.25f
                                            onVocalVolumeChange(0.25f)
                                        }
                                    } else if (offset.y >= capsuleHeightPx - 44f * density) {
                                        session.showSingSlider = false
                                        session.vocalVolume = 1.0f
                                        onVocalVolumeChange(1.0f)
                                    } else {
                                        val pad = 8f * density
                                        val usable = (capsuleHeightPx - pad * 2f).coerceAtLeast(1f)
                                        val frac = (1f - ((offset.y - pad) / usable)).coerceIn(0f, 1f)
                                        session.vocalVolume = frac
                                        onVocalVolumeChange(frac)
                                    }
                                }
                            }
                            .pointerInput(singExpanded, isDeluxeSingReady) {
                                if (singControlExpanded) {
                                    detectVerticalDragGestures { change, _ ->
                                        change.consume()
                                        val pad = 8f * density
                                        val usable = (capsuleHeightPx - pad * 2f).coerceAtLeast(1f)
                                        val frac = (1f - ((change.position.y - pad) / usable)).coerceIn(0f, 1f)
                                        session.vocalVolume = frac
                                        onVocalVolumeChange(frac)
                                    }
                                }
                            },
                        contentAlignment = Alignment.BottomCenter,
                    ) {
                        if (singControlExpanded && smoothVocal > 0.005f) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .fillMaxHeight(smoothVocal.coerceIn(0f, 1f))
                                    .clip(RoundedCornerShape(22.dp))
                                    .background(Color.White.copy(alpha = 0.92f)),
                            )
                        }
                        Box(modifier = Modifier.size(44.dp), contentAlignment = Alignment.Center) {
                            Icon(
                                Icons.Rounded.Mic,
                                contentDescription = if (isDeluxeSingReady) "Apple Music Sing" else "Sing Mode (Requires Deluxe AI)",
                                tint = when {
                                    !isDeluxeSingReady -> Color.White.copy(alpha = 0.42f)
                                    singControlExpanded && smoothVocal >= 0.24f -> Color(0xFF141418)
                                    else -> Color.White
                                },
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    }
                }

                val transActive = session.showPronunciation || session.showTranslation
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .glassJelly(pressScale = 1.06f)
                        .pointerHoverIcon(PointerIcon.Hand)
                        .liquidGlass(
                            hazeState = session.playerHaze,
                            shape = CircleShape,
                            tint = if (transActive) Color.White else Color(0xFF141418),
                            tintAlpha = if (transActive) 0.88f else 0.18f,
                            blurRadius = 12.dp,
                            elevation = 10.dp,
                        )
                        .clickable { session.toggleOverlay(ActiveOverlay.LYRICS_MENU) },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        Icons.Rounded.Translate,
                        contentDescription = "Pronunciation, Translation & Lyrics Provider",
                        tint = if (transActive) Color(0xFF141418) else Color.White,
                        modifier = Modifier.size(20.dp),
                    )
                }

                AnimatedVisibility(
                    visible = session.activeOverlay == ActiveOverlay.LYRICS_MENU,
                    enter = popoverEnter,
                    exit = popoverExit,
                ) {
                    LyricsOverlayMenuPopup(session = session, haze = session.playerHaze)
                }
            }
        }

        // 4. Main Content: Full-Screen Karaoke Mode OR Normal Split Player
        if (session.karaokeMode) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(start = 28.dp, end = 96.dp, top = 60.dp, bottom = 104.dp),
            ) {
                KaraokeLyricsStage(
                    lines = session.lyrics,
                    romanized = if (session.showPronunciation) session.romanizedLines else emptyList(),
                    translated = if (session.showTranslation) session.translatedLines else emptyList(),
                    loading = session.lyricsLoading,
                    sourceLabel = session.lyricsSource?.label ?: session.lyricsPrefs.lyricsSource?.label,
                    positionMsProvider = { smoothPosMsState.longValue },
                    onSeekMs = { ms -> onSeekSec(ms / 1000.0) },
                    onProviderClick = {
                        session.closeOverlays()
                        session.showLyricsProviderDialog = true
                    },
                )
            }
        } else {
        BoxWithConstraints(
            modifier = Modifier.fillMaxSize(),
        ) {
            val winW = maxWidth
            val winH = maxHeight
            val compactNarrowSplit = isSplit && winW < 740.dp
            val compactH = winH < 640.dp
            val outerHorizPad = when {
                winW < 760.dp -> 20.dp
                winW >= 1400.dp -> 48.dp
                else -> 36.dp
            }
            val topSafePad = if (compactH) 28.dp else 44.dp
            val bottomSafePad = if (compactH) 62.dp else 72.dp

            // Centered single-mode artwork size (scales smoothly from small window up to fullscreen!)
            val adaptiveArtSize = minOf(
                (winH - bottomSafePad - topSafePad - 210.dp).coerceAtLeast(130.dp),
                winW * 0.44f,
            ).coerceIn(136.dp, 400.dp)

            // Split-mode square artwork & aligned controls column width (Apple Music Web / Desktop layout)
            val leftPaneAvailW = (winW * 0.46f - outerHorizPad - 20.dp).coerceAtLeast(220.dp)
            val leftPaneAvailH = (winH - topSafePad - bottomSafePad).coerceAtLeast(240.dp)
            val splitColumnSize = minOf(
                leftPaneAvailW * 0.84f,
                (leftPaneAvailH - if (compactH) 218.dp else 254.dp).coerceAtLeast(128.dp),
            ).coerceIn(136.dp, 500.dp)

            val singleColumnW = minOf(adaptiveArtSize + 36.dp, winW - outerHorizPad * 2).coerceIn(260.dp, 480.dp)

            val coverSize by animateDpAsState(
                if (session.isPlaying) adaptiveArtSize else (adaptiveArtSize - 16.dp).coerceAtLeast(130.dp),
                animationSpec = spring(dampingRatio = 0.78f, stiffness = Spring.StiffnessMediumLow),
            )
            val activeCanvasKey = "${active.song.videoId}|${active.song.albumName.orEmpty()}"
            val activeMotionFrame = if (session.loadedCanvasVideoId == activeCanvasKey) motionFrame else null

            val coverStage: @Composable (Modifier, Dp) -> Unit = { mod, targetDp ->
                MobileCoverTransitionStage(
                    trackId = active.id,
                    artUrl = artUrl,
                    motionFrame = activeMotionFrame,
                    isMixing = session.isMixing,
                    mixProgress = session.mixProgress,
                    mixingFromUrl = hiResArt(session.mixingFromSong?.thumbnailUrl),
                    mixTargetUrl = hiResArt(session.mixTargetSong?.thumbnailUrl),
                    direction = session.trackSwitchDirection,
                    coverSize = targetDp,
                    isSplit = false,
                    modifier = mod,
                )
            }

            val controlsBlock: @Composable (Boolean) -> Unit = { ultraCompact ->
                val tight = ultraCompact || compactH
                Column(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                var activeYtInfo by remember(active.song.videoId) { mutableStateOf<SongInfo?>(null) }
                                LaunchedEffect(active.song.videoId) {
                                    activeYtInfo = SongInfoCache.getOrLoad(active.song)
                                }
                                Text(
                                    active.song.title,
                                    color = Color.White,
                                    fontSize = if (tight) 17.sp else 20.sp,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    active.song.artist,
                                    color = Color.White.copy(alpha = 0.72f),
                                    fontSize = if (tight) 13.5.sp else 16.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                if (!tight) {
                                    activeYtInfo?.views?.let { rawViews ->
                                        val viewsText = "${compactCount(rawViews)} ${uiText("การดู", "views")}"
                                        val yearPart = activeYtInfo?.releaseYear?.takeIf { it.isNotBlank() }?.let { " · $it" } ?: ""
                                        Text(
                                            "$viewsText$yearPart",
                                            color = Color.White.copy(alpha = 0.50f),
                                            fontSize = 12.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.padding(top = 2.dp),
                                        )
                                    }
                                }
                            }
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                                IconButton(
                                    onClick = {
                                        session.favoriteIds = if (isFav) session.favoriteIds - active.song.videoId else session.favoriteIds + active.song.videoId
                                    },
                                    modifier = Modifier.size(if (tight) 34.dp else 40.dp).pcHoverHighlight(CircleShape),
                                ) {
                                    Icon(if (isFav) Icons.Rounded.Star else Icons.Rounded.StarBorder, contentDescription = "Favorite", tint = Color.White, modifier = Modifier.size(if (tight) 20.dp else 22.dp))
                                }
                                IconButton(
                                    onClick = { session.toggleOverlay(ActiveOverlay.MORE_OPTIONS) },
                                    modifier = Modifier.size(if (tight) 34.dp else 40.dp).pcHoverHighlight(CircleShape),
                                ) {
                                    Icon(Icons.Rounded.MoreHoriz, contentDescription = "More", tint = Color.White, modifier = Modifier.size(if (tight) 20.dp else 22.dp))
                                }
                            }
                        }

                        Spacer(Modifier.height(if (tight) 6.dp else 10.dp))

                        IsolatedNowPlayingSeekSection(
                            positionSecProvider = { session.positionSec },
                            durationSecProvider = { session.durationSec },
                            onSeekSec = onSeekSec,
                            statusBadge = {
                                DynamicAudioStatusBadge(
                                    isMixing = session.isMixing,
                                    pendingMixTitle = session.pendingPlayIdx?.takeIf { it != session.currentIndex }?.let { session.queue.getOrNull(it)?.song?.title },
                                    mixProgress = session.mixProgress,
                                    spatialEnabled = session.spatialEnabled,
                                    spatialLayout = formatSpatialBadge(session.spatialLayout, session.spatialEffectiveLayout),
                                    audioQuality = session.audioQuality.label,
                                    stemsReady = active.stemsReady,
                                    playable = active.playable,
                                    vocalVolume = session.vocalVolume,
                                    singExpanded = session.showSingSlider,
                                    onClick = {
                                        session.closeOverlays()
                                        if (session.spatialEnabled) {
                                            session.settingsScrollTarget = "surround"
                                            session.showSettingsDialog = true
                                        } else {
                                            session.showPipelineDialog = true
                                        }
                                    },
                                )
                            },
                        )

                        Spacer(Modifier.height(if (tight) 8.dp else 14.dp))

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            IconButton(
                                onClick = {
                                    val next = !session.automixEnabled
                                    session.automixEnabled = next
                                    onAutomixToggle(next)
                                },
                                modifier = Modifier.size(if (tight) 34.dp else 40.dp).glassJelly().pcHoverHighlight(CircleShape),
                            ) {
                                Icon(Icons.Rounded.GraphicEq, contentDescription = "AutoMix", tint = if (session.automixEnabled) Color.White else Color.White.copy(alpha = 0.35f), modifier = Modifier.size(if (tight) 18.dp else 20.dp))
                            }
                            IconButton(
                                enabled = session.queue.isNotEmpty(),
                                onClick = onPrev,
                                modifier = Modifier.size(if (tight) 38.dp else 44.dp).glassJelly().pcHoverHighlight(CircleShape),
                            ) {
                                Icon(Icons.Rounded.FastRewind, contentDescription = "Prev", tint = Color.White, modifier = Modifier.size(if (tight) 28.dp else 34.dp))
                            }
                            IconButton(
                                onClick = onPlayPause,
                                modifier = Modifier.size(if (tight) 46.dp else 54.dp).glassJelly().pcHoverHighlight(CircleShape),
                            ) {
                                Icon(if (session.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, contentDescription = "Play/Pause", tint = Color.White, modifier = Modifier.size(if (tight) 38.dp else 44.dp))
                            }
                            IconButton(
                                enabled = session.queue.isNotEmpty(),
                                onClick = onNext,
                                modifier = Modifier.size(if (tight) 38.dp else 44.dp).glassJelly().pcHoverHighlight(CircleShape),
                            ) {
                                Icon(Icons.Rounded.FastForward, contentDescription = "Next", tint = Color.White, modifier = Modifier.size(if (tight) 28.dp else 34.dp))
                            }
                            IconButton(
                                onClick = { session.toggleOverlay(ActiveOverlay.EQ_10BAND) },
                                modifier = Modifier.size(if (tight) 34.dp else 40.dp).glassJelly().pcHoverHighlight(CircleShape),
                            ) {
                                Icon(Icons.Rounded.Equalizer, contentDescription = "EQ", tint = if (session.eqPreset != "Flat") AppleRed else Color.White.copy(alpha = 0.55f), modifier = Modifier.size(if (tight) 18.dp else 20.dp))
                            }
                        }

                        Spacer(Modifier.height(if (tight) 6.dp else 12.dp))

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Icon(Icons.AutoMirrored.Rounded.VolumeDown, contentDescription = null, tint = Color.White.copy(alpha = 0.55f), modifier = Modifier.size(18.dp))
                            LiquidGlassSlider(value = session.masterVolume, onValueChange = onVolumeChange, modifier = Modifier.weight(1f))
                            Icon(Icons.AutoMirrored.Rounded.VolumeUp, contentDescription = null, tint = Color.White.copy(alpha = 0.55f), modifier = Modifier.size(18.dp))
                        }
                    }
            }

            val rightPaneContent: @Composable () -> Unit = {
                AnimatedContent(targetState = session.rightMode) { mode ->
                    when (mode) {
                        PlayerRightMode.LYRICS -> AppleWordSyncedLyricsView(
                            lines = session.lyrics,
                            romanized = if (session.showPronunciation) session.romanizedLines else emptyList(),
                            translated = if (session.showTranslation) session.translatedLines else emptyList(),
                            loading = session.lyricsLoading,
                            sourceLabel = session.lyricsSource?.label ?: session.lyricsPrefs.lyricsSource?.label,
                            positionMsProvider = { smoothPosMsState.longValue },
                            onSeekMs = { ms -> onSeekSec(ms / 1000.0) },
                            onProviderClick = {
                                session.closeOverlays()
                                session.showLyricsProviderDialog = true
                            },
                        )
                        PlayerRightMode.QUEUE -> Column(modifier = Modifier.fillMaxSize()) {
                            var showHistoryTab by remember { mutableStateOf(false) }
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(modifier = Modifier.weight(1f, fill = false).padding(end = 8.dp)) {
                                    Text(
                                        if (showHistoryTab) uiText("เล่นล่าสุด", "Recently Played") else uiText("กำลังเล่นถัดไป", "Continue Playing"),
                                        color = Color.White,
                                        fontSize = 18.sp,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        if (showHistoryTab) {
                                            "${uiText("ประวัติ", "History")} · ${session.history.size}/50"
                                        } else if (session.autoplayEnabled) {
                                            uiText("กำลังเล่น + อีก ${maxOf(0, session.queue.size - 1)} เพลง (คิว 10 เพลง)", "Playing + ${maxOf(0, session.queue.size - 1)} upcoming (10-slot window)")
                                        } else {
                                            "${uiText("คิวกำหนดเอง", "Manual Queue")} · ${session.queue.size}"
                                        },
                                        color = Color.White.copy(alpha = 0.6f),
                                        fontSize = 13.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Box(
                                        modifier = Modifier
                                            .clip(CircleShape)
                                            .background(if (session.autoplayEnabled) Color.White else Color(0x2BFFFFFF))
                                            .pointerHoverIcon(PointerIcon.Hand)
                                            .clickable { session.autoplayEnabled = !session.autoplayEnabled }
                                            .padding(horizontal = 12.dp, vertical = 6.dp),
                                    ) {
                                        Icon(Icons.Rounded.AllInclusive, contentDescription = "Autoplay", tint = if (session.autoplayEnabled) Color.Black else Color.White, modifier = Modifier.size(18.dp))
                                    }
                                    Box(
                                        modifier = Modifier
                                            .clip(CircleShape)
                                            .background(if (session.automixEnabled) Color.White else Color(0x2BFFFFFF))
                                            .pointerHoverIcon(PointerIcon.Hand)
                                            .clickable {
                                                val next = !session.automixEnabled
                                                session.automixEnabled = next
                                                onAutomixToggle(next)
                                            }
                                            .padding(horizontal = 12.dp, vertical = 6.dp),
                                    ) {
                                        Icon(Icons.Rounded.GraphicEq, contentDescription = "AutoMix", tint = if (session.automixEnabled) Color.Black else Color.White, modifier = Modifier.size(18.dp))
                                    }
                                    if (session.automixEnabled && winW >= 820.dp) {
                                        val isDeluxeActive = (session.editionName.equals("deluxe", ignoreCase = true) || session.editionName.equals("pro", ignoreCase = true)) && session.proInstalled
                                        val smartDjActive = session.smartDjEnabled && isDeluxeActive
                                        Row(
                                            modifier = Modifier
                                                .clip(CircleShape)
                                                .liquidGlass(
                                                    hazeState = session.playerHaze,
                                                    shape = CircleShape,
                                                    tint = if (smartDjActive) AppleRed else Color(0xFF1C1C24),
                                                    tintAlpha = if (smartDjActive) 0.42f else 0.24f,
                                                    blurRadius = 10.dp,
                                                    elevation = 2.dp,
                                                )
                                                .pointerHoverIcon(PointerIcon.Hand)
                                                .clickable {
                                                    if (isDeluxeActive) {
                                                        session.onSmartDjToggle(!session.smartDjEnabled)
                                                    } else {
                                                        session.closeOverlays()
                                                        session.showSettingsDialog = true
                                                    }
                                                }
                                                .padding(horizontal = 11.dp, vertical = 6.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                                        ) {
                                            Icon(
                                                imageVector = if (smartDjActive) Icons.Rounded.AutoAwesome else Icons.Rounded.Tune,
                                                contentDescription = if (smartDjActive) "Smart DJ (AI 4-Stem)" else "Default DJ (Lite DSP)",
                                                tint = Color.White,
                                                modifier = Modifier.size(14.dp),
                                            )
                                            Text(
                                                text = if (smartDjActive) "Smart DJ" else "Default DJ",
                                                color = Color.White,
                                                fontSize = 11.5.sp,
                                                fontWeight = FontWeight.SemiBold,
                                            )
                                        }
                                    }
                                }
                            }
                            // Unified Scrollable View: History above (scroll up) + Non-Destructive 20-Track Playlist below (scroll down)
                            val historyChronological = remember(session.history.size, session.history.firstOrNull()?.id) {
                                session.history.reversed()
                            }
                            val unifiedListState = androidx.compose.foundation.lazy.rememberLazyListState()
                            LaunchedEffect(session.rightMode) {
                                if (session.rightMode == PlayerRightMode.QUEUE) {
                                    val playlistStartIdx = if (historyChronological.isNotEmpty()) historyChronological.size + 1 else 0
                                    val targetScroll = (playlistStartIdx + session.currentIndex.coerceAtLeast(0))
                                        .coerceIn(0, (playlistStartIdx + session.queue.size).coerceAtLeast(0))
                                    unifiedListState.scrollToItem(targetScroll)
                                }
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = uiText(
                                        "ประวัติ (${session.history.size}) · เพลงในเพลย์ลิสต์ (${session.queue.size})",
                                        "History (${session.history.size}) · Playlist (${session.queue.size})",
                                    ),
                                    color = Color.White.copy(alpha = 0.65f),
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Medium,
                                )
                            }
                            LazyColumn(
                                state = unifiedListState,
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                if (historyChronological.isNotEmpty()) {
                                    item(key = "history_section_header") {
                                        Text(
                                            text = uiText("ประวัติที่เล่นแล้ว (History)", "Played History"),
                                            color = Color.White.copy(alpha = 0.52f),
                                            fontSize = 11.5.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            modifier = Modifier.padding(top = 2.dp, bottom = 4.dp),
                                        )
                                    }
                                    itemsIndexed(historyChronological, key = { idx, q -> "hist_${q.id}_$idx" }) { _, item ->
                                        QueueHistoryRow(
                                            item = item,
                                            artSize = 44.dp,
                                            onClick = {
                                                val existingIdx = session.queue.indexOfFirst { it.id == item.id || it.song.videoId == item.song.videoId }
                                                if (existingIdx >= 0) {
                                                    onPlayQueueIdx(existingIdx)
                                                } else {
                                                    val insertIdx = (session.currentIndex + 1).coerceIn(0, session.queue.size)
                                                    session.queue.add(
                                                        insertIdx,
                                                        QueueItem(
                                                            id = "${item.song.videoId}_${System.nanoTime()}",
                                                            song = item.song,
                                                            bpm = item.bpm,
                                                            energy = item.energy,
                                                            valence = item.valence,
                                                            keyIdx = item.keyIdx,
                                                        ),
                                                    )
                                                    onPlayQueueIdx(insertIdx)
                                                }
                                            },
                                        )
                                        HorizontalDivider(color = Color(0x16FFFFFF))
                                    }
                                }
                                item(key = "playlist_section_header") {
                                    Text(
                                        text = uiText("เพลย์ลิสต์ (Playlist)", "Playlist"),
                                        color = Color.White.copy(alpha = 0.80f),
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.padding(top = if (historyChronological.isNotEmpty()) 8.dp else 2.dp, bottom = 4.dp),
                                    )
                                }
                                itemsIndexed(session.queue, key = { _, q -> q.id }) { idx, item ->
                                    ReorderableQueueRow(
                                        item = item,
                                        index = idx,
                                        currentIndex = session.currentIndex,
                                        queueSize = session.queue.size,
                                        artSize = 44.dp,
                                        showStemsTag = true,
                                        onPlayIdx = onPlayQueueIdx,
                                        onMove = onMoveQueueItem,
                                        onMoreClick = { session.openSongMenu(item.song) },
                                    )
                                    HorizontalDivider(color = Color(0x16FFFFFF))
                                }
                            }
                        }
                        PlayerRightMode.NONE -> {}
                    }
                }
            }

            if (!isSplit) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(start = outerHorizPad, end = outerHorizPad, top = topSafePad, bottom = bottomSafePad),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(
                        modifier = Modifier.width(singleColumnW),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                    ) {
                        coverStage(Modifier.size(coverSize), coverSize)
                        Spacer(Modifier.height(if (compactH) 14.dp else 22.dp))
                        controlsBlock(false)
                    }
                }
            } else if (compactNarrowSplit) {
                // Compact stacked split layout when window is shrunk narrower than 740dp: zero clipping or overlap!
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(start = 20.dp, end = 20.dp, top = 36.dp, bottom = bottomSafePad),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(end = if (session.rightMode == PlayerRightMode.LYRICS) 56.dp else 0.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        coverStage(Modifier.size(56.dp), 56.dp)
                        Column(modifier = Modifier.weight(1f)) {
                            Text(active.song.title, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(active.song.artist, color = Color.White.copy(alpha = 0.72f), fontSize = 12.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        IconButton(enabled = session.queue.isNotEmpty(), onClick = onPrev, modifier = Modifier.size(34.dp).glassJelly().pcHoverHighlight(CircleShape)) {
                            Icon(Icons.Rounded.FastRewind, contentDescription = "Prev", tint = Color.White, modifier = Modifier.size(20.dp))
                        }
                        IconButton(onClick = onPlayPause, modifier = Modifier.size(38.dp).glassJelly().pcHoverHighlight(CircleShape)) {
                            Icon(if (session.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, contentDescription = "Play/Pause", tint = Color.White, modifier = Modifier.size(26.dp))
                        }
                        IconButton(enabled = session.queue.isNotEmpty(), onClick = onNext, modifier = Modifier.size(34.dp).glassJelly().pcHoverHighlight(CircleShape)) {
                            Icon(Icons.Rounded.FastForward, contentDescription = "Next", tint = Color.White, modifier = Modifier.size(20.dp))
                        }
                        IconButton(onClick = { session.toggleOverlay(ActiveOverlay.MORE_OPTIONS) }, modifier = Modifier.size(32.dp).pcHoverHighlight(CircleShape)) {
                            Icon(Icons.Rounded.MoreHoriz, contentDescription = "More", tint = Color.White, modifier = Modifier.size(18.dp))
                        }
                    }
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .padding(end = if (session.rightMode == PlayerRightMode.LYRICS) 54.dp else 0.dp)
                            .let { mod ->
                                if (session.rightMode == PlayerRightMode.LYRICS) {
                                    mod.graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                                        .drawWithContent {
                                            drawContent()
                                            drawRect(
                                                brush = Brush.verticalGradient(
                                                    0.00f to Color.Transparent,
                                                    0.10f to Color.Black,
                                                    0.86f to Color.Black,
                                                    1.00f to Color.Transparent,
                                                ),
                                                blendMode = BlendMode.DstIn,
                                            )
                                        }
                                } else mod
                            },
                    ) {
                        rightPaneContent()
                    }
                    IsolatedNowPlayingSeekSection(
                        positionSecProvider = { session.positionSec },
                        durationSecProvider = { session.durationSec },
                        onSeekSec = onSeekSec,
                        statusBadge = {
                            DynamicAudioStatusBadge(
                                isMixing = session.isMixing,
                                pendingMixTitle = session.pendingPlayIdx?.takeIf { it != session.currentIndex }?.let { session.queue.getOrNull(it)?.song?.title },
                                mixProgress = session.mixProgress,
                                spatialEnabled = session.spatialEnabled,
                                spatialLayout = formatSpatialBadge(session.spatialLayout, session.spatialEffectiveLayout),
                                audioQuality = session.audioQuality.label,
                                stemsReady = active.stemsReady,
                                playable = active.playable,
                                vocalVolume = session.vocalVolume,
                                singExpanded = session.showSingSlider,
                                onClick = {
                                    session.closeOverlays()
                                    session.showPipelineDialog = true
                                },
                            )
                        },
                    )
                }
            } else {
                // Apple Music Desktop Split View: Centered crisp rounded square artwork (uncropped!) aligned pixel-for-pixel with controls underneath, completely clear of the bottom chrome bar!
                Row(modifier = Modifier.fillMaxSize()) {
                    Box(
                        modifier = Modifier
                            .weight(0.46f)
                            .fillMaxHeight()
                            .padding(start = outerHorizPad, end = 16.dp, top = topSafePad, bottom = bottomSafePad),
                        contentAlignment = Alignment.Center,
                    ) {
                        Column(
                            modifier = Modifier.width(splitColumnSize),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center,
                        ) {
                            coverStage(Modifier.size(splitColumnSize), splitColumnSize)
                            Spacer(Modifier.height(if (compactH) 12.dp else 18.dp))
                            controlsBlock(splitColumnSize < 260.dp)
                        }
                    }

                    val rightSideEndPad = if (session.rightMode == PlayerRightMode.LYRICS) 74.dp else outerHorizPad
                    Box(
                        modifier = Modifier
                            .weight(0.54f)
                            .fillMaxHeight()
                            .padding(top = topSafePad + 6.dp, bottom = bottomSafePad, start = 16.dp, end = rightSideEndPad)
                            .let { mod ->
                                if (session.rightMode == PlayerRightMode.LYRICS) {
                                    mod.graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                                        .drawWithContent {
                                            drawContent()
                                            drawRect(
                                                brush = Brush.verticalGradient(
                                                    0.00f to Color.Transparent,
                                                    0.14f to Color.Black,
                                                    0.82f to Color.Black,
                                                    1.00f to Color.Transparent,
                                                ),
                                                blendMode = BlendMode.DstIn,
                                            )
                                        }
                                } else mod
                            },
                    ) {
                        rightPaneContent()
                    }
                }
            }
        }
        }

        // 5. BOTTOM BAR: Minimal Karaoke Player Bar OR Normal Mode Bottom Controls
        if (session.karaokeMode) {
            Row(
                modifier = Modifier
                    .zIndex(10f)
                    .align(Alignment.BottomCenter)
                    .padding(horizontal = 28.dp, vertical = 14.dp)
                    .widthIn(max = 960.dp)
                    .fillMaxWidth()
                    .height(68.dp)
                    .liquidGlass(
                        hazeState = session.playerHaze,
                        shape = RoundedCornerShape(22.dp),
                        tint = Color(0xFF141418),
                        tintAlpha = 0.18f,
                        blurRadius = 12.dp,
                        elevation = 14.dp,
                    )
                    .padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                // Transport controls
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    IconButton(enabled = session.queue.isNotEmpty(), onClick = onPrev, modifier = Modifier.size(34.dp).glassJelly().pcHoverHighlight(CircleShape)) {
                        Icon(Icons.Rounded.FastRewind, contentDescription = "Prev", tint = Color.White, modifier = Modifier.size(22.dp))
                    }
                    IconButton(onClick = onPlayPause, modifier = Modifier.size(40.dp).glassJelly().pcHoverHighlight(CircleShape)) {
                        Icon(if (session.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, contentDescription = "Play/Pause", tint = Color.White, modifier = Modifier.size(28.dp))
                    }
                    IconButton(enabled = session.queue.isNotEmpty(), onClick = onNext, modifier = Modifier.size(34.dp).glassJelly().pcHoverHighlight(CircleShape)) {
                        Icon(Icons.Rounded.FastForward, contentDescription = "Next", tint = Color.White, modifier = Modifier.size(22.dp))
                    }
                }

                // Compact Cover + Title + Seek Bar (NO mini lyrics, NO quick lyrics icon!)
                if (artUrl != null) {
                    AsyncImage(model = artUrl, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.size(40.dp).clip(RoundedCornerShape(8.dp)))
                }
                IsolatedKaraokeSeekSection(
                    titleArtist = "${active.song.title} · ${active.song.artist}",
                    positionSecProvider = { session.positionSec },
                    durationSecProvider = { session.durationSec },
                    onSeekSec = onSeekSec,
                    modifier = Modifier.weight(1f),
                )

                // Dedicated Vocal Volume Slider (0% - 100%) on Karaoke Bar
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Icon(Icons.Rounded.Mic, contentDescription = "Vocal Volume", tint = if (session.vocalVolume < 0.95f) AppleRed else Color.White.copy(alpha = 0.78f), modifier = Modifier.size(18.dp))
                    LiquidGlassSlider(
                        value = session.vocalVolume.coerceIn(0f, 1f),
                        onValueChange = { v ->
                            session.vocalVolume = v
                            onVocalVolumeChange(v)
                        },
                        modifier = Modifier.width(105.dp),
                        restHeight = 4.dp,
                        hoverHeight = 6.dp,
                        activeHeight = 8.dp,
                    )
                    Text("${(session.vocalVolume * 100).toInt()}%", color = Color.White.copy(alpha = 0.78f), fontSize = 11.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.width(34.dp))
                }

                // Output + More + Exit Karaoke
                IconButton(onClick = { session.toggleOverlay(ActiveOverlay.AUDIO_OUTPUT); onRefreshOutputs() }, modifier = Modifier.size(34.dp).pcHoverHighlight(CircleShape)) {
                    Icon(Icons.Rounded.Headphones, contentDescription = "Audio Output", tint = Color.White, modifier = Modifier.size(18.dp))
                }
                IconButton(onClick = { session.toggleOverlay(ActiveOverlay.MORE_OPTIONS) }, modifier = Modifier.size(34.dp).pcHoverHighlight(CircleShape)) {
                    Icon(Icons.Rounded.MoreHoriz, contentDescription = "More", tint = Color.White, modifier = Modifier.size(19.dp))
                }
                IconButton(onClick = { session.karaokeMode = false }, modifier = Modifier.size(34.dp).pcHoverHighlight(CircleShape)) {
                    Icon(Icons.Rounded.CloseFullscreen, contentDescription = "Exit Karaoke", tint = AppleRed, modifier = Modifier.size(18.dp))
                }
            }

            // Bottom-Right Karaoke Queue & Search Button
            val kQueueOpen = session.activeOverlay == ActiveOverlay.KARAOKE_QUEUE
            Row(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(end = 22.dp, bottom = 22.dp)
                    .zIndex(12f)
                    .clip(CircleShape)
                    .background(if (kQueueOpen) AppleRed else Color(0xCC18181E))
                    .border(0.8.dp, Color.White.copy(alpha = if (kQueueOpen) 0.45f else 0.18f), CircleShape)
                    .clickable { session.toggleOverlay(ActiveOverlay.KARAOKE_QUEUE) }
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(Icons.AutoMirrored.Rounded.QueueMusic, contentDescription = "Karaoke Playlist", tint = Color.White, modifier = Modifier.size(17.dp))
                Text(
                    uiText("คิวคาราโอเกะ (${session.karaokeQueue.size})", "Karaoke (${session.karaokeQueue.size})"),
                    color = Color.White,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                Icon(Icons.Rounded.Search, contentDescription = "Search", tint = Color.White.copy(alpha = 0.85f), modifier = Modifier.size(15.dp))
            }
        } else {
        Row(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .padding(horizontal = 28.dp, vertical = 14.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                modifier = Modifier
                    .weight(1f, fill = false)
                    .padding(end = 12.dp)
                    .pcHoverHighlight(CircleShape)
                    .clickable {
                        val opening = session.activeOverlay != ActiveOverlay.AUDIO_OUTPUT
                        session.toggleOverlay(ActiveOverlay.AUDIO_OUTPUT)
                        if (opening) onRefreshOutputs()
                    }
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(Icons.Rounded.Headphones, contentDescription = null, tint = Color.White.copy(alpha = 0.85f), modifier = Modifier.size(18.dp))
                Text(
                    session.activeOutputName + if (session.spatialEnabled) " · Spatial ${formatSpatialBadge(session.spatialLayout, session.spatialEffectiveLayout)}" else "",
                    color = Color.White.copy(alpha = 0.78f),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(38.dp)
                        .pcHoverHighlight(CircleShape)
                        .background(if (session.rightMode == PlayerRightMode.LYRICS) Color.White else Color.Transparent, CircleShape)
                        .clickable {
                            session.closeOverlays()
                            session.rightMode = if (session.rightMode == PlayerRightMode.LYRICS) PlayerRightMode.NONE else PlayerRightMode.LYRICS
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Rounded.Lyrics, contentDescription = "Lyrics", tint = if (session.rightMode == PlayerRightMode.LYRICS) Color.Black else Color.White.copy(alpha = 0.8f), modifier = Modifier.size(20.dp))
                }
                Box(
                    modifier = Modifier
                        .size(38.dp)
                        .pcHoverHighlight(CircleShape)
                        .background(if (session.rightMode == PlayerRightMode.QUEUE) Color.White else Color.Transparent, CircleShape)
                        .clickable {
                            session.closeOverlays()
                            session.rightMode = if (session.rightMode == PlayerRightMode.QUEUE) PlayerRightMode.NONE else PlayerRightMode.QUEUE
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.AutoMirrored.Rounded.QueueMusic, contentDescription = "Queue", tint = if (session.rightMode == PlayerRightMode.QUEUE) Color.Black else Color.White.copy(alpha = 0.8f), modifier = Modifier.size(20.dp))
                }
            }
        }
        } // end else (non-Karaoke bottom bar)

        // 6. Exclusive Floating Popovers inside NowPlaying (MORE_OPTIONS / AUDIO_OUTPUT / KARAOKE_QUEUE)
        AnimatedVisibility(
            visible = session.activeOverlay == ActiveOverlay.MORE_OPTIONS,
            modifier = if (session.karaokeMode) {
                Modifier.zIndex(14f).align(Alignment.BottomEnd).padding(end = 24.dp, bottom = 84.dp)
            } else {
                Modifier.zIndex(14f).align(Alignment.Center).padding(end = 120.dp)
            },
            enter = popoverEnter,
            exit = popoverExit,
        ) {
            if (session.karaokeMode) {
                FrostedPopover(session.playerHaze, width = 228.dp) {
                    Row(modifier = Modifier.fillMaxWidth().padding(bottom = 6.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
                        @Composable
                        fun CompactTile(icon: ImageVector, label: String, activeTint: Color = Color.White, onClick: () -> Unit) {
                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .pcHoverHighlight(RoundedCornerShape(10.dp))
                                    .clickable(onClick = onClick)
                                    .padding(vertical = 6.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(3.dp),
                            ) {
                                Icon(icon, contentDescription = label, tint = activeTint, modifier = Modifier.size(17.dp))
                                Text(label, color = Color.White.copy(alpha = 0.9f), fontSize = 10.5.sp, fontWeight = FontWeight.Medium)
                            }
                        }
                        CompactTile(if (isFav) Icons.Rounded.Star else Icons.Rounded.StarBorder, "Favorite", if (isFav) AppleRed else Color.White) {
                            session.favoriteIds = if (isFav) session.favoriteIds - active.song.videoId else session.favoriteIds + active.song.videoId
                            session.closeOverlays()
                        }
                        CompactTile(Icons.AutoMirrored.Rounded.QueueMusic, uiText("คิว (${session.karaokeQueue.size})", "Queue")) {
                            session.toggleOverlay(ActiveOverlay.KARAOKE_QUEUE)
                        }
                    }
                    HorizontalDivider(color = Color.White.copy(alpha = 0.14f), modifier = Modifier.padding(bottom = 2.dp))
                    PopoverRow(Icons.Rounded.MicOff, uiText("ออกจากโหมดคาราโอเกะ", "Exit Karaoke")) {
                        session.karaokeMode = false
                        session.closeOverlays()
                    }
                    PopoverRow(Icons.Rounded.Equalizer, "Equalizer (${session.eqPreset})") {
                        session.toggleOverlay(ActiveOverlay.EQ_10BAND)
                    }
                    PopoverRow(Icons.Rounded.Tune, uiText("ตั้งค่า (Settings)", "PC Settings")) {
                        session.closeOverlays(); session.showSettingsDialog = true
                    }
                    PopoverRow(Icons.Rounded.SurroundSound, if (session.spatialEnabled) "Spatial: ON" else "Spatial: OFF") {
                        val next = !session.spatialEnabled
                        session.spatialEnabled = next
                        onSpatialToggle(next)
                        session.closeOverlays()
                    }
                    PopoverRow(Icons.Rounded.Close, uiText("ปิดเมนู (Esc)", "Close (Esc)")) { session.closeOverlays() }
                }
            } else {
            FrostedPopover(session.playerHaze, width = 278.dp) {
                Row(modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
                    @Composable
                    fun QuickTile(icon: ImageVector, label: String, activeTint: Color = Color.White, onClick: () -> Unit) {
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .pcHoverHighlight(RoundedCornerShape(12.dp))
                                .clickable(onClick = onClick)
                                .padding(vertical = 8.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Icon(icon, contentDescription = label, tint = activeTint, modifier = Modifier.size(20.dp))
                            Text(label, color = Color.White.copy(alpha = 0.9f), fontSize = 11.sp, fontWeight = FontWeight.Medium)
                        }
                    }
                    QuickTile(if (isFav) Icons.Rounded.Star else Icons.Rounded.StarBorder, "Favorite", if (isFav) AppleRed else Color.White) {
                        session.favoriteIds = if (isFav) session.favoriteIds - active.song.videoId else session.favoriteIds + active.song.videoId
                        session.closeOverlays()
                    }
                    QuickTile(Icons.AutoMirrored.Rounded.PlaylistAdd, "Queue") {
                        session.karaokeMode = false
                        session.closeOverlays()
                        session.rightMode = PlayerRightMode.QUEUE
                    }
                    QuickTile(Icons.Rounded.GraphicEq, if (session.automixEnabled) "Mix On" else "Mix Off", if (session.automixEnabled) AppleRed else Color.White.copy(alpha = 0.7f)) {
                        val next = !session.automixEnabled
                        session.automixEnabled = next
                        onAutomixToggle(next)
                        session.closeOverlays()
                    }
                }
                HorizontalDivider(color = Color.White.copy(alpha = 0.14f), modifier = Modifier.padding(bottom = 4.dp))
                PopoverRow(
                    Icons.Rounded.Mic,
                    if (session.karaokeMode) "ปิดโหมดคาราโอเกะ (Normal Mode)" else "โหมดคาราโอเกะ (Karaoke Mode)",
                ) {
                    val entering = !session.karaokeMode
                    session.karaokeMode = entering
                    if (entering) session.rightMode = PlayerRightMode.LYRICS
                    session.closeOverlays()
                }
                PopoverRow(Icons.Rounded.Equalizer, "Equalizer (${session.eqPreset})") {
                    session.toggleOverlay(ActiveOverlay.EQ_10BAND)
                }
                PopoverRow(Icons.Rounded.GraphicEq, "Audio Pipeline") {
                    session.closeOverlays(); session.showPipelineDialog = true
                }
                PopoverRow(Icons.Rounded.Tune, "PC Settings (Performance / Blur / Mix)") {
                    session.closeOverlays(); session.showSettingsDialog = true
                }
                PopoverRow(Icons.Rounded.SurroundSound, if (session.spatialEnabled) "Spatial Audio: ON" else "Spatial Audio: OFF") {
                    val next = !session.spatialEnabled
                    session.spatialEnabled = next
                    onSpatialToggle(next)
                    session.closeOverlays()
                }
                HorizontalDivider(color = Color.White.copy(alpha = 0.14f), modifier = Modifier.padding(vertical = 4.dp))
                PopoverRow(Icons.Rounded.Person, "Go to Artist · ${active.song.artist}") {
                    session.closeOverlays()
                    session.karaokeMode = false
                    session.playerOpen = false
                    onSearchArtist(active.song.artist)
                }
                PopoverRow(Icons.Rounded.Flag, uiText("แจ้งปกเคลื่อนไหวผิด/แปลก", "Report Bad Animated Art")) {
                    val song = active.song
                    MissingLyricsStore.submitIssueReport(
                        category = "bad_canvas",
                        title = "Bad Animated Art: ${song.title}",
                        message = "Song: ${song.title} - ${song.artist} (${song.videoId})\nAlbum: ${song.albumName.orEmpty()}",
                        videoId = song.videoId,
                        edition = if (session.isDeluxeEdition) "deluxe" else "standard",
                    ) { _, _ -> }
                    session.closeOverlays()
                }
                PopoverRow(Icons.Rounded.Close, "Close Menu (Esc)") { session.closeOverlays() }
            }
            }
        }

        AnimatedVisibility(
            visible = session.activeOverlay == ActiveOverlay.AUDIO_OUTPUT,
            modifier = if (session.karaokeMode) {
                Modifier.zIndex(14f).align(Alignment.BottomEnd).padding(end = 68.dp, bottom = 84.dp)
            } else {
                Modifier.zIndex(14f).align(Alignment.BottomStart).padding(start = 44.dp, bottom = 64.dp)
            },
            enter = popoverEnter,
            exit = popoverExit,
        ) {
            AudioOutputPopoverContent(
                session = session,
                haze = session.playerHaze,
                onSelectOutput = onSelectOutput,
                onOpenPipeline = { session.closeOverlays(); session.showPipelineDialog = true },
                onOpenEq = { session.toggleOverlay(ActiveOverlay.EQ_10BAND) },
            )
        }

        // Bottom-Right Karaoke Playlist & Quick Search Popover
        AnimatedVisibility(
            visible = session.karaokeMode && session.activeOverlay == ActiveOverlay.KARAOKE_QUEUE,
            modifier = Modifier.zIndex(14f).align(Alignment.BottomEnd).padding(end = 22.dp, bottom = 80.dp),
            enter = popoverEnter,
            exit = popoverExit,
        ) {
            FrostedPopover(session.playerHaze, width = 330.dp) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        uiText("คิวคาราโอเกะ (${session.karaokeQueue.size})", "Karaoke Playlist (${session.karaokeQueue.size})"),
                        color = Color.White,
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (session.karaokeQueue.isNotEmpty()) {
                            Text(
                                uiText("ล้างคิว", "Clear"),
                                color = AppleRed,
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(6.dp))
                                    .clickable { session.karaokeQueue.clear() }
                                    .padding(horizontal = 6.dp, vertical = 2.dp),
                            )
                        }
                        Icon(
                            Icons.Rounded.Close,
                            contentDescription = "Close",
                            tint = Color.White.copy(alpha = 0.7f),
                            modifier = Modifier.size(16.dp).clickable { session.closeOverlays() },
                        )
                    }
                }

                // Search input inside Karaoke corner popover
                OutlinedTextField(
                    value = session.miniSearchQuery,
                    onValueChange = { q ->
                        session.miniSearchQuery = q
                        onMiniSearch(q)
                    },
                    singleLine = true,
                    placeholder = {
                        Text(
                            uiText("ค้นหาเพลงเพิ่มเข้าคิวคาราโอเกะ...", "Search song for karaoke..."),
                            color = Color.White.copy(alpha = 0.45f),
                            fontSize = 12.sp,
                        )
                    },
                    leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null, tint = Color.White.copy(alpha = 0.7f), modifier = Modifier.size(16.dp)) },
                    trailingIcon = {
                        if (session.miniSearchQuery.isNotEmpty()) {
                            IconButton(onClick = { session.miniSearchQuery = ""; session.miniSearchResults = emptyList() }, modifier = Modifier.size(24.dp)) {
                                Icon(Icons.Rounded.Close, contentDescription = "Clear", tint = Color.White.copy(alpha = 0.65f), modifier = Modifier.size(14.dp))
                            }
                        }
                    },
                    textStyle = LocalTextStyle.current.copy(color = Color.White, fontSize = 12.5.sp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = AppleRed.copy(alpha = 0.75f),
                        unfocusedBorderColor = Color.White.copy(alpha = 0.18f),
                        focusedContainerColor = Color.White.copy(alpha = 0.08f),
                        unfocusedContainerColor = Color.White.copy(alpha = 0.05f),
                    ),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
                )

                if (session.miniSearching) {
                    Text(uiText("กำลังค้นหา...", "Searching..."), color = Color.White.copy(alpha = 0.6f), fontSize = 11.5.sp, modifier = Modifier.padding(vertical = 4.dp))
                } else if (session.miniSearchResults.isNotEmpty()) {
                    Text(uiText("ผลการค้นหา (กด + เพื่อเพิ่มเข้าคิว)", "Results (tap + to queue)"), color = Color.White.copy(alpha = 0.55f), fontSize = 11.sp, modifier = Modifier.padding(bottom = 4.dp))
                    LazyColumn(modifier = Modifier.fillMaxWidth().heightIn(max = 150.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        itemsIndexed(session.miniSearchResults.take(5)) { _, s ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(Color.White.copy(alpha = 0.06f))
                                    .clickable {
                                        session.karaokeQueue.add(QueueItem("${s.videoId}_${java.util.UUID.randomUUID().toString().take(6)}", s))
                                    }
                                    .padding(horizontal = 8.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                AsyncImage(
                                    model = hiResArt(s.thumbnailUrl),
                                    contentDescription = s.title,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.size(30.dp).clip(RoundedCornerShape(6.dp)),
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(s.title, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(s.artist, color = Color.White.copy(alpha = 0.6f), fontSize = 10.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                                Icon(Icons.Rounded.AddCircleOutline, contentDescription = "Add", tint = AppleRed, modifier = Modifier.size(18.dp))
                            }
                        }
                    }
                    HorizontalDivider(color = Color.White.copy(alpha = 0.14f), modifier = Modifier.padding(vertical = 6.dp))
                }

                if (session.karaokeQueue.isEmpty()) {
                    Text(
                        uiText("คิวคาราโอเกะว่าง — จบเพลงนี้แล้วจะหยุดเล่นอัตโนมัติ", "Karaoke playlist empty — stops after current song."),
                        color = Color.White.copy(alpha = 0.55f),
                        fontSize = 11.5.sp,
                        modifier = Modifier.padding(vertical = 8.dp),
                    )
                } else {
                    LazyColumn(modifier = Modifier.fillMaxWidth().heightIn(max = 160.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        itemsIndexed(session.karaokeQueue) { idx, qItem ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(Color.White.copy(alpha = 0.08f))
                                    .clickable {
                                        session.karaokeQueue.removeAt(idx)
                                        onPlayNextSong(qItem.song)
                                        session.closeOverlays()
                                    }
                                    .padding(horizontal = 8.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text("${idx + 1}", color = AppleRed, fontSize = 11.sp, fontWeight = FontWeight.Bold, modifier = Modifier.width(16.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(qItem.song.title, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(qItem.song.artist, color = Color.White.copy(alpha = 0.6f), fontSize = 10.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                                Icon(
                                    Icons.Rounded.Close,
                                    contentDescription = "Remove",
                                    tint = Color.White.copy(alpha = 0.55f),
                                    modifier = Modifier.size(15.dp).clickable { session.karaokeQueue.removeAt(idx) },
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * Exact Desktop port of Mobile Zenith's `ArtworkDissolve` (`PlayerState.kt` + `LandscapePlayer.kt`):
 * - Always keeps the outgoing artwork mounted on top so there is ZERO blank frame or cut.
 * - Waits cleanly for incoming Coil artwork decode + 2 frame ticks before sweeping.
 * - Runs 3D perspective slide + BlurEffect on normal track change, or 60/120fps fluid dissolve during AutoMix.
 */
@Composable
private fun MobileCoverTransitionStage(
    trackId: String,
    artUrl: String?,
    motionFrame: ImageBitmap?,
    isMixing: Boolean,
    mixProgress: Float,
    mixingFromUrl: String?,
    mixTargetUrl: String?,
    direction: Float,
    coverSize: Dp,
    isSplit: Boolean = false,
    modifier: Modifier = Modifier,
) {
    var heldUrl by remember { mutableStateOf(artUrl) }
    var outgoingUrl by remember { mutableStateOf<String?>(null) }
    var lastTrackId by remember { mutableStateOf(trackId) }
    var lastArtUrl by remember { mutableStateOf(artUrl) }
    var newArtReady by remember { mutableStateOf(artUrl == null) }
    var waitingForStart by remember { mutableStateOf(false) }
    var isMixTransition by remember { mutableStateOf(false) }
    var sweepDir by remember { mutableFloatStateOf(direction) }
    val sweep = remember { Animatable(1f) }
    val latestIsMixing by rememberUpdatedState(isMixing)
    val latestMixProgress by rememberUpdatedState(mixProgress)
    val dynamicBlur = LocalPcGraphicsConfig.current.enableDynamicBlur

    remember(trackId) {
        if (trackId != lastTrackId) {
            val prevArt = mixingFromUrl ?: lastArtUrl ?: heldUrl
            lastTrackId = trackId
            lastArtUrl = artUrl
            if (prevArt != null && prevArt != artUrl) {
                heldUrl = prevArt
                outgoingUrl = prevArt
                isMixTransition = isMixing || mixingFromUrl != null
                sweepDir = if (direction < 0f) -1f else 1f
                newArtReady = artUrl == null
                waitingForStart = true
            } else {
                heldUrl = artUrl
                outgoingUrl = null
                waitingForStart = false
            }
        } else {
            lastArtUrl = artUrl
        }
        true
    }

    LaunchedEffect(trackId) {
        if (outgoingUrl == null) return@LaunchedEffect
        withTimeoutOrNull(750L) {
            snapshotFlow { newArtReady }.first { it }
        }
        withFrameNanos { }
        withFrameNanos { }
        sweep.snapTo(0f)
        waitingForStart = false
        if (isMixTransition) {
            var lastNs = withFrameNanos { it }
            while (latestIsMixing) {
                val nowNs = withFrameNanos { it }
                val dt = ((nowNs - lastNs) / 1_000_000_000f).coerceIn(0f, 0.08f)
                lastNs = nowNs
                val target = latestMixProgress.coerceIn(0f, 1f)
                val next = sweep.value + (target - sweep.value) * (1f - exp(-dt * 6.5f))
                sweep.snapTo(next.coerceIn(0f, 1f))
                if (target >= 0.995f && next >= 0.99f) break
            }
            if (sweep.value < 0.995f) {
                sweep.animateTo(1f, animationSpec = tween(durationMillis = 680, easing = AppleCoverEasing))
            }
        } else {
            sweep.animateTo(1f, animationSpec = tween(durationMillis = 600, easing = AppleCoverEasing))
        }
        outgoingUrl = null
        heldUrl = artUrl
        isMixTransition = false
    }

    Box(
        modifier = modifier
            .then(if (isSplit) Modifier else Modifier.size(coverSize))
            .shadow(if (isSplit) 0.dp else 28.dp, RoundedCornerShape(18.dp))
            .then(if (isSplit) Modifier else Modifier.clip(RoundedCornerShape(18.dp)))
            .background(if (isSplit) Color.Transparent else Color(0x331C1C22))
            .then(
                if (isSplit) {
                    Modifier
                        .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                        .drawWithContent {
                            drawContent()
                            // Feather right edge smoothly (55% opaque -> 100% transparent) into ambient background
                            drawRect(
                                brush = Brush.horizontalGradient(
                                    0.00f to Color.Black,
                                    0.55f to Color.Black,
                                    0.85f to Color.Black.copy(alpha = 0.38f),
                                    1.00f to Color.Transparent,
                                ),
                                blendMode = BlendMode.DstIn,
                            )
                        }
                } else {
                    Modifier
                }
            ),
        contentAlignment = Alignment.Center,
    ) {
        // Silent prefetcher for upcoming AutoMix target cover so Deck B arrives hot in Coil memory
        if (!mixTargetUrl.isNullOrBlank() && mixTargetUrl != artUrl) {
            AsyncImage(
                model = mixTargetUrl,
                contentDescription = null,
                modifier = Modifier.size(1.dp).alpha(0.01f),
            )
        }

        // Bottom Layer: Incoming Artwork / Live Motion Frame
        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    val sweeping = outgoingUrl != null
                    val t = if (waitingForStart) 0f else sweep.value
                    val ease = (1f - t) * (1f - t)
                    val punch = if (isMixTransition) 0.35f else 1f
                    val settle = if (!sweeping) {
                        1f
                    } else if (isMixTransition) {
                        1f + 0.045f * punch * ease
                    } else {
                        1f + 0.12f * punch * ease
                    }
                    scaleX = settle
                    scaleY = settle
                    translationX = if (!sweeping || isMixTransition) 0f else sweepDir * punch * size.width * 0.05f * ease
                    renderEffect = if (sweeping && isMixTransition && dynamicBlur && ease > 0.02f) {
                        BlurEffect(14f * ease, 14f * ease, TileMode.Clamp)
                    } else {
                        null
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            if (artUrl != null) {
                AsyncImage(
                    model = artUrl,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    onState = { st ->
                        if (st is AsyncImagePainter.State.Success || st is AsyncImagePainter.State.Error) {
                            newArtReady = true
                        }
                    },
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                Icon(Icons.Rounded.Album, contentDescription = null, tint = Color.White.copy(alpha = 0.4f), modifier = Modifier.size(88.dp))
            }
            if (motionFrame != null) {
                Image(
                    bitmap = motionFrame,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }

        // Top Layer: Permanently-mounted Outgoing Cover (eliminates cut / empty frame on track change)
        val outUrl = outgoingUrl ?: heldUrl
        if (outUrl != null) {
            AsyncImage(
                model = outUrl,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        val active = outgoingUrl != null
                        val t = if (waitingForStart) 0f else sweep.value
                        val punch = if (isMixTransition) 0.35f else 1f
                        alpha = when {
                            !active -> 0f
                            isMixTransition -> 1f - smootherStep(t)
                            else -> 1f - smootherStep(((t - 0.62f) / 0.38f).coerceIn(0f, 1f))
                        }
                        translationX = if (active && !isMixTransition) -sweepDir * punch * size.width * 0.30f * t else 0f
                        val scaleOut = when {
                            !active -> 1f
                            isMixTransition -> 1f + 0.035f * punch * smootherStep(t)
                            else -> 1f - 0.08f * punch * t
                        }
                        scaleX = scaleOut
                        scaleY = scaleOut
                        rotationY = if (active && !isMixTransition) sweepDir * 9f * t else 0f
                        cameraDistance = 14f * density
                        renderEffect = if (active && dynamicBlur) {
                            val r = if (isMixTransition) {
                                16f * smootherStep((t * 1.15f).coerceIn(0f, 1f))
                            } else {
                                12f * 4f * t * (1f - t)
                            }
                            if (r > 0.5f) BlurEffect(r, r, TileMode.Clamp) else null
                        } else {
                            null
                        }
                        compositingStrategy = if (active) CompositingStrategy.Offscreen else CompositingStrategy.Auto
                    },
            )
        }
    }
}

private data class ArtworkBackdropPalette(
    val topLeftColor: Color = Color(0xFF28192E),
    val topRightColor: Color = Color(0xFF141828),
    val bottomLeftColor: Color = Color(0xFF1A1422),
    val bottomRightColor: Color = Color(0xFF2D1624),
    val dominantColor: Color = Color(0xFF22162A),
    val accentColor: Color = Color(0xFF441B2D),
)

private fun clampBackdropColor(
    color: Color,
    minLuma: Float = 0.08f,
    maxLuma: Float = 0.40f,
    saturationBoost: Float = 1.30f,
): Color {
    val r0 = color.red.coerceIn(0f, 1f)
    val g0 = color.green.coerceIn(0f, 1f)
    val b0 = color.blue.coerceIn(0f, 1f)
    val baseLuma = 0.2126f * r0 + 0.7152f * g0 + 0.0722f * b0
    val r = (baseLuma + (r0 - baseLuma) * saturationBoost).coerceIn(0f, 1f)
    val g = (baseLuma + (g0 - baseLuma) * saturationBoost).coerceIn(0f, 1f)
    val b = (baseLuma + (b0 - baseLuma) * saturationBoost).coerceIn(0f, 1f)
    val luma = 0.2126f * r + 0.7152f * g + 0.0722f * b
    return when {
        luma > maxLuma && luma > 0.0001f -> {
            val scale = maxLuma / luma
            Color(
                red = (r * scale).coerceIn(0f, 1f),
                green = (g * scale).coerceIn(0f, 1f),
                blue = (b * scale).coerceIn(0f, 1f),
                alpha = 1f,
            )
        }
        luma < minLuma -> {
            if (luma < 0.008f) {
                lerp(Color(r, g, b, 1f), Color(0xFF16161C), 0.72f).copy(alpha = 1f)
            } else {
                val scale = (minLuma / luma).coerceAtMost(3.5f)
                Color(
                    red = (r * scale).coerceIn(0f, 1f),
                    green = (g * scale).coerceIn(0f, 1f),
                    blue = (b * scale).coerceIn(0f, 1f),
                    alpha = 1f,
                )
            }
        }
        else -> Color(red = r, green = g, blue = b, alpha = 1f)
    }
}

private fun extractPaletteFromBitmap(bitmap: org.jetbrains.skia.Bitmap): ArtworkBackdropPalette {
    val w = bitmap.width
    val h = bitmap.height
    if (w <= 0 || h <= 0) return ArtworkBackdropPalette()

    var tlR = 0.0; var tlG = 0.0; var tlB = 0.0; var tlW = 0.0
    var trR = 0.0; var trG = 0.0; var trB = 0.0; var trW = 0.0
    var blR = 0.0; var blG = 0.0; var blB = 0.0; var blW = 0.0
    var brR = 0.0; var brG = 0.0; var brB = 0.0; var brW = 0.0
    var domR = 0.0; var domG = 0.0; var domB = 0.0; var domW = 0.0
    var accR = 0.0; var accG = 0.0; var accB = 0.0; var accW = 0.0

    for (y in 0 until h) {
        val ny = y.toFloat() / h.toFloat()
        for (x in 0 until w) {
            val nx = x.toFloat() / w.toFloat()
            val argb = bitmap.getColor(x, y)
            val a = ((argb ushr 24) and 0xFF) / 255.0
            if (a < 0.15) continue
            val r = ((argb ushr 16) and 0xFF) / 255.0
            val g = ((argb ushr 8) and 0xFF) / 255.0
            val b = (argb and 0xFF) / 255.0

            val maxC = maxOf(r, g, b)
            val minC = minOf(r, g, b)
            val sat = if (maxC > 0.001) (maxC - minC) / maxC else 0.0
            val luma = 0.2126 * r + 0.7152 * g + 0.0722 * b
            val lumaWeight = if (luma in 0.05..0.86) 1.0 else 0.25

            val domWeight = (0.30 + sat * 2.0) * lumaWeight
            domR += r * domWeight; domG += g * domWeight; domB += b * domWeight; domW += domWeight

            val vividWeight = (0.12 + sat * sat * 4.0) * lumaWeight
            accR += r * vividWeight; accG += g * vividWeight; accB += b * vividWeight; accW += vividWeight

            val quadWeight = (0.40 + sat * 2.2) * lumaWeight
            when {
                nx < 0.5f && ny < 0.5f -> { tlR += r * quadWeight; tlG += g * quadWeight; tlB += b * quadWeight; tlW += quadWeight }
                nx >= 0.5f && ny < 0.5f -> { trR += r * quadWeight; trG += g * quadWeight; trB += b * quadWeight; trW += quadWeight }
                nx < 0.5f && ny >= 0.5f -> { blR += r * quadWeight; blG += g * quadWeight; blB += b * quadWeight; blW += quadWeight }
                else -> { brR += r * quadWeight; brG += g * quadWeight; brB += b * quadWeight; brW += quadWeight }
            }
        }
    }

    val def = ArtworkBackdropPalette()
    val rawDom = if (domW > 0.0) Color((domR / domW).toFloat(), (domG / domW).toFloat(), (domB / domW).toFloat()) else def.dominantColor
    val rawAcc = if (accW > 0.0) Color((accR / accW).toFloat(), (accG / accW).toFloat(), (accB / accW).toFloat()) else rawDom
    val rawTl = if (tlW > 0.0) Color((tlR / tlW).toFloat(), (tlG / tlW).toFloat(), (tlB / tlW).toFloat()) else rawDom
    val rawTr = if (trW > 0.0) Color((trR / trW).toFloat(), (trG / trW).toFloat(), (trB / trW).toFloat()) else rawDom
    val rawBl = if (blW > 0.0) Color((blR / blW).toFloat(), (blG / blW).toFloat(), (blB / blW).toFloat()) else rawDom
    val rawBr = if (brW > 0.0) Color((brR / brW).toFloat(), (brG / brW).toFloat(), (brB / brW).toFloat()) else rawDom

    return ArtworkBackdropPalette(
        topLeftColor = clampBackdropColor(rawTl, minLuma = 0.08f, maxLuma = 0.44f, saturationBoost = 1.32f),
        topRightColor = clampBackdropColor(rawTr, minLuma = 0.06f, maxLuma = 0.34f, saturationBoost = 1.28f),
        bottomLeftColor = clampBackdropColor(rawBl, minLuma = 0.06f, maxLuma = 0.34f, saturationBoost = 1.28f),
        bottomRightColor = clampBackdropColor(rawBr, minLuma = 0.08f, maxLuma = 0.44f, saturationBoost = 1.32f),
        dominantColor = clampBackdropColor(rawDom, minLuma = 0.07f, maxLuma = 0.34f, saturationBoost = 1.30f),
        accentColor = clampBackdropColor(rawAcc, minLuma = 0.08f, maxLuma = 0.44f, saturationBoost = 1.35f),
    )
}

/**
 * Lightweight Wide-Dispersed Apple Music Ambient Backdrop:
 * - Extracts 6 spatial & chroma colors from a 24x24 bitmap on `Dispatchers.Default`.
 * - Smoothly cross-blends across track changes via `animateColorAsState(..., tween(900))`.
 * - Zero `infiniteRepeatable` loops inside `.hazeSource(hazeState)` so Haze stays at ~0-1% GPU Copy between track switches.
 */
@Composable
private fun NowPlayingBackdrop(
    bgArtUrl: String?,
    isKaraoke: Boolean,
    isSplit: Boolean,
    isMixing: Boolean,
    mixProgressProvider: () -> Float,
    bassLevelProvider: () -> Float,
    isPlaying: Boolean,
    hazeState: dev.chrisbanes.haze.HazeState,
) {
    val context = LocalPlatformContext.current
    val gfxCfg = LocalPcGraphicsConfig.current
    val motionEnabled = gfxCfg.enableBgMotion
    var targetPalette by remember { mutableStateOf(ArtworkBackdropPalette()) }

    // Isolated frame-driven drift phase & smoothed bass energy (read ONLY inside drawBehind -> zero outer recompositions!)
    val driftPhaseState = remember { mutableFloatStateOf(0f) }
    val smoothBassState = remember { mutableFloatStateOf(0f) }
    val latestBassProvider by rememberUpdatedState(bassLevelProvider)

    LaunchedEffect(motionEnabled, isPlaying) {
        if (!motionEnabled) {
            driftPhaseState.floatValue = 0f
            smoothBassState.floatValue = 0f
            return@LaunchedEffect
        }
        if (!isPlaying) {
            smoothBassState.floatValue = 0f
            return@LaunchedEffect
        }
        var lastNs = 0L
        while (true) {
            withFrameNanos { ns ->
                if (lastNs != 0L) {
                    val dt = ((ns - lastNs) / 1_000_000_000f).coerceIn(0f, 0.08f)
                    driftPhaseState.floatValue = (driftPhaseState.floatValue + dt) % 628.3185f
                    val rawBass = latestBassProvider().coerceIn(0f, 1f)
                    // Subtle musical breathing floor when playing so bass glow stays fluid between status polls
                    val harmonic = 0.16f + 0.14f * (0.5f + 0.5f * sin(driftPhaseState.floatValue * 2.6f))
                    val targetBass = maxOf(rawBass, harmonic * 0.75f).coerceIn(0f, 1f)
                    val cur = smoothBassState.floatValue
                    val rate = if (targetBass > cur) 10f else 4.2f
                    smoothBassState.floatValue = cur + (targetBass - cur) * (1f - exp(-dt * rate))
                }
                lastNs = ns
            }
        }
    }

    LaunchedEffect(bgArtUrl) {
        if (bgArtUrl.isNullOrBlank()) {
            targetPalette = ArtworkBackdropPalette()
            return@LaunchedEffect
        }
        val extracted = runCatching {
            val loader = SingletonImageLoader.get(context)
            val request = ImageRequest.Builder(context)
                .data(bgArtUrl)
                .size(24, 24)
                .build()
            val result = loader.execute(request)
            if (result is SuccessResult) {
                withContext(Dispatchers.Default) {
                    val bmp = result.image.toBitmap()
                    if (!bmp.isClosed && bmp.width > 0 && bmp.height > 0) {
                        extractPaletteFromBitmap(bmp)
                    } else {
                        null
                    }
                }
            } else {
                null
            }
        }.getOrNull()
        targetPalette = extracted ?: ArtworkBackdropPalette()
    }

    val animTopLeft by animateColorAsState(targetPalette.topLeftColor, tween(900))
    val animTopRight by animateColorAsState(targetPalette.topRightColor, tween(900))
    val animBottomLeft by animateColorAsState(targetPalette.bottomLeftColor, tween(900))
    val animBottomRight by animateColorAsState(targetPalette.bottomRightColor, tween(900))
    val animDominant by animateColorAsState(targetPalette.dominantColor, tween(900))
    val animAccent by animateColorAsState(targetPalette.accentColor, tween(900))

    Box(
        modifier = Modifier
            .fillMaxSize()
            .hazeSource(hazeState)
            .drawBehind {
                val w = size.width.coerceAtLeast(1f)
                val h = size.height.coerceAtLeast(1f)
                val maxDim = maxOf(w, h)
                val mixBoost = if (isMixing && !isKaraoke) mixProgressProvider().coerceIn(0f, 1f) * 0.14f else 0f
                val kScale = if (isKaraoke) 0.45f else 1.0f
                val phase = if (motionEnabled) driftPhaseState.floatValue else 0f
                val bass = if (motionEnabled && isPlaying) smoothBassState.floatValue.coerceIn(0f, 1f) else 0f

                // 1. Multi-stop diagonal base gradient across the full canvas
                drawRect(
                    brush = Brush.linearGradient(
                        0.00f to lerp(animTopLeft, Color(0xFF060609), if (isKaraoke) 0.55f else 0.12f),
                        0.48f to lerp(animDominant, Color(0xFF060609), if (isKaraoke) 0.62f else 0.18f),
                        1.00f to lerp(animBottomRight, Color(0xFF050508), if (isKaraoke) 0.70f else 0.28f),
                        start = androidx.compose.ui.geometry.Offset.Zero,
                        end = androidx.compose.ui.geometry.Offset(w, h),
                    ),
                )

                // 2. Five overlapping asymmetric wide radial blooms (smooth orbital drift + bass-reactive pulse when ON; strictly static when OFF)
                fun drawBloom(cx: Float, cy: Float, radiusScale: Float, color: Color, alpha: Float) {
                    drawRect(
                        brush = Brush.radialGradient(
                            colorStops = arrayOf(
                                0.00f to color.copy(alpha = (alpha * kScale).coerceIn(0f, 1f)),
                                0.52f to color.copy(alpha = (alpha * 0.38f * kScale).coerceIn(0f, 1f)),
                                1.00f to Color.Transparent,
                            ),
                            center = androidx.compose.ui.geometry.Offset(w * cx, h * cy),
                            radius = maxDim * radiusScale,
                        ),
                    )
                }

                val dx1 = if (motionEnabled) 0.095f * cos(phase * 0.42f) else 0f
                val dy1 = if (motionEnabled) 0.085f * sin(phase * 0.34f) else 0f
                val dx2 = if (motionEnabled) 0.090f * sin(phase * 0.37f + 1.1f) else 0f
                val dy2 = if (motionEnabled) 0.080f * cos(phase * 0.31f + 0.7f) else 0f
                val dx3 = if (motionEnabled) 0.085f * cos(phase * 0.33f + 2.3f) else 0f
                val dy3 = if (motionEnabled) 0.090f * sin(phase * 0.41f + 1.8f) else 0f
                val dx4 = if (motionEnabled) 0.095f * sin(phase * 0.39f + 3.7f) else 0f
                val dy4 = if (motionEnabled) 0.085f * cos(phase * 0.29f + 2.5f) else 0f
                val dx5 = if (motionEnabled) 0.075f * cos(phase * 0.52f + 0.4f) else 0f
                val dy5 = if (motionEnabled) 0.070f * sin(phase * 0.46f + 1.4f) else 0f

                val radiusPulse = 1f + bass * 0.15f
                val alphaPulse = bass * 0.18f

                drawBloom(0.14f + dx1, 0.16f + dy1, 0.74f * radiusPulse, animTopLeft, (0.88f + alphaPulse * 0.45f).coerceAtMost(1f))
                drawBloom(0.86f + dx2, 0.15f + dy2, 0.70f * (1f + bass * 0.10f), animTopRight, (0.72f + alphaPulse * 0.40f).coerceAtMost(1f))
                drawBloom(0.18f + dx3, 0.86f + dy3, 0.72f * (1f + bass * 0.12f), animBottomLeft, (0.74f + alphaPulse * 0.45f).coerceAtMost(1f))
                drawBloom(0.84f + dx4, 0.82f + dy4, 0.76f * radiusPulse, animBottomRight, (0.84f + alphaPulse * 0.50f).coerceAtMost(1f))
                drawBloom(
                    0.48f + dx5,
                    0.44f + dy5,
                    0.66f * (1f + bass * 0.22f),
                    if (isMixing) lerp(animAccent, AppleRed, 0.25f) else lerp(animAccent, Color.White, bass * 0.12f),
                    (0.62f + mixBoost + bass * 0.28f).coerceAtMost(0.98f),
                )

                // Bass-reactive central ambient pulse halo (strictly omitted when Background Motion & Bass Glow is OFF)
                if (motionEnabled && bass > 0.02f && !isKaraoke) {
                    val glowColor = lerp(animAccent, animTopLeft, 0.35f)
                    drawBloom(
                        cx = if (isSplit) 0.28f + dx5 * 0.5f else 0.50f + dx5 * 0.5f,
                        cy = 0.48f + dy5 * 0.5f,
                        radiusScale = 0.42f + bass * 0.26f,
                        color = lerp(glowColor, Color.White, 0.16f),
                        alpha = (bass * 0.34f).coerceIn(0f, 0.38f),
                    )
                }

                // 3. Light lyric contrast scrim (preserves dispersed colors while keeping white lyrics crisp)
                drawRect(
                    brush = when {
                        isKaraoke -> Brush.verticalGradient(listOf(Color(0x9906060A), Color(0xAD06060A), Color(0xC9040407)))
                        isSplit -> Brush.horizontalGradient(
                            colorStops = arrayOf(
                                0.00f to Color(0x0F050508),
                                0.45f to Color(0x2805050A),
                                0.76f to Color(0x4A05050A),
                                1.00f to Color(0x75040407),
                            ),
                        )
                        else -> Brush.verticalGradient(listOf(Color(0x14000000), Color(0x2908080C), Color(0x52050508)))
                    },
                )
            },
    )
}

/**
 * Isolated Seek Bar + Throttled Time Labels with Seamless Seek on Release:
 * - While dragging, only the slider and preview clock move; the audio continues seamlessly.
 * - `onSeekSec` fires only when the mouse is released (or on tap).
 * - Time strings recompose at most once per second via `derivedStateOf`.
 */
@Composable
private fun IsolatedNowPlayingSeekSection(
    positionSecProvider: () -> Double,
    durationSecProvider: () -> Double,
    onSeekSec: (Double) -> Unit,
    statusBadge: @Composable () -> Unit,
) {
    var dragFraction by remember { mutableStateOf<Float?>(null) }
    val dur = durationSecProvider()
    val pos = positionSecProvider()
    val fraction = dragFraction ?: if (dur > 0.0) (pos / dur).toFloat().coerceIn(0f, 1f) else 0f
    val displaySec = if (dragFraction != null && dur > 0.0) (dragFraction!! * dur) else pos
    val elapsedLabel by remember(displaySec.toLong()) { derivedStateOf { formatSec(displaySec) } }
    val remainLabel by remember(displaySec.toLong(), dur.toLong()) {
        derivedStateOf { "-${formatSec((dur - displaySec).coerceAtLeast(0.0))}" }
    }

    LiquidGlassSlider(
        value = fraction,
        onValueChange = { f -> dragFraction = f },
        onValueChangeFinished = {
            val target = dragFraction
            dragFraction = null
            if (target != null && dur > 0.0) onSeekSec(target * dur)
        },
    )
    Row(
        modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(elapsedLabel, color = Color.White.copy(alpha = 0.55f), fontSize = 11.sp)
        statusBadge()
        Text(remainLabel, color = Color.White.copy(alpha = 0.55f), fontSize = 11.sp)
    }
}

@Composable
private fun IsolatedKaraokeSeekSection(
    titleArtist: String,
    positionSecProvider: () -> Double,
    durationSecProvider: () -> Double,
    onSeekSec: (Double) -> Unit,
    modifier: Modifier = Modifier,
) {
    var dragFraction by remember { mutableStateOf<Float?>(null) }
    val dur = durationSecProvider()
    val pos = positionSecProvider()
    val fraction = dragFraction ?: if (dur > 0.0) (pos / dur).toFloat().coerceIn(0f, 1f) else 0f
    val displaySec = if (dragFraction != null && dur > 0.0) (dragFraction!! * dur) else pos
    val timeLabel by remember(displaySec.toLong(), dur.toLong()) {
        derivedStateOf { "${formatSec(displaySec)} / ${formatSec(dur)}" }
    }

    Column(modifier = modifier, verticalArrangement = Arrangement.Center) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text(titleArtist, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            Text(timeLabel, color = Color.White.copy(alpha = 0.58f), fontSize = 10.5.sp)
        }
        LiquidGlassSlider(
            value = fraction,
            onValueChange = { f -> dragFraction = f },
            onValueChangeFinished = {
                val target = dragFraction
                dragFraction = null
                if (target != null && dur > 0.0) onSeekSec(target * dur)
            },
            restHeight = 4.dp,
            hoverHeight = 6.dp,
            activeHeight = 8.dp,
        )
    }
}

/**
 * Shared LiquidGlass segmented toggle pill for switching between `Up Next (10)` and `History (50)`.
 */
@Composable
internal fun QueueTabTogglePill(
    showHistory: Boolean,
    upNextCount: Int,
    historyCount: Int,
    hazeState: dev.chrisbanes.haze.HazeState,
    onSelect: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .liquidGlass(
                hazeState = hazeState,
                shape = CircleShape,
                tint = Color(0xFF141418),
                tintAlpha = 0.24f,
                blurRadius = 10.dp,
                elevation = 2.dp,
            )
            .padding(3.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        @Composable
        fun Segment(label: String, selected: Boolean, onClick: () -> Unit) {
            Box(
                modifier = Modifier
                    .clip(CircleShape)
                    .background(if (selected) Color.White.copy(alpha = 0.90f) else Color.Transparent)
                    .pointerHoverIcon(PointerIcon.Hand)
                    .clickable(onClick = onClick)
                    .padding(horizontal = 12.dp, vertical = 5.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = label,
                    color = if (selected) Color(0xFF121216) else Color.White.copy(alpha = 0.80f),
                    fontSize = 11.5.sp,
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                    maxLines = 1,
                )
            }
        }
        Segment("${uiText("ถัดไป", "Up Next")} ($upNextCount)", !showHistory) { onSelect(false) }
        Segment("${uiText("ประวัติ", "History")} ($historyCount/50)", showHistory) { onSelect(true) }
    }
}

/**
 * Recently-played History row with cover art, title, artist, optional BPM tag, and click-to-replay.
 */
@Composable
internal fun QueueHistoryRow(
    item: QueueItem,
    artSize: Dp,
    onClick: () -> Unit,
) {
    val art = hiResArt(item.song.thumbnailUrl)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .pcHoverHighlight(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(
            modifier = Modifier
                .size(artSize)
                .clip(RoundedCornerShape(7.dp))
                .background(Color(0x28FFFFFF)),
            contentAlignment = Alignment.Center,
        ) {
            if (art != null) {
                AsyncImage(
                    model = art,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                Icon(Icons.Rounded.Album, contentDescription = null, tint = Color.White.copy(alpha = 0.4f), modifier = Modifier.size(20.dp))
            }
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                item.song.title,
                color = Color.White,
                fontSize = 13.5.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                item.song.artist,
                color = Color.White.copy(alpha = 0.62f),
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        val bpm = item.bpm ?: 0.0
        if (bpm > 0.0) {
            Text(
                "${bpm.toInt()} BPM",
                color = Color.White.copy(alpha = 0.65f),
                fontSize = 10.5.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier
                    .clip(CircleShape)
                    .background(Color.White.copy(alpha = 0.10f))
                    .padding(horizontal = 7.dp, vertical = 2.dp),
            )
        }
        Icon(
            Icons.Rounded.PlayArrow,
            contentDescription = "Replay from History",
            tint = Color.White.copy(alpha = 0.72f),
            modifier = Modifier.size(18.dp),
        )
    }
}
