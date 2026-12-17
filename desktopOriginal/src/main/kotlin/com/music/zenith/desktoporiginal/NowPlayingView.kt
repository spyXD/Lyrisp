package com.music.zenith.desktoporiginal

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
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
import androidx.compose.ui.graphics.vector.ImageVector
import coil3.compose.AsyncImagePainter
import kotlinx.coroutines.flow.first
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
import kotlin.math.exp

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
    LaunchedEffect(session.isPlaying, session.playerOpen) {
        if (!session.isPlaying || !session.playerOpen) return@LaunchedEffect
        var lastNs = 0L
        while (true) {
            withFrameNanos { ns ->
                if (lastNs != 0L) {
                    val dtMs = ((ns - lastNs) / 1_000_000L).coerceIn(0L, 100L)
                    smoothPosMsState.longValue += dtMs
                }
                lastNs = ns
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
        // 1. Dynamic Flowing / Breathing Audio-Reactive Backdrop (State values read ONLY inside graphicsLayer/drawBehind -> ZERO outer recompositions!)
        val gfx = LocalPcGraphicsConfig.current
        val animateBg = !session.karaokeMode && session.isPlaying && gfx.enableBgMotion
        val bgInf = if (animateBg) rememberInfiniteTransition() else null
        val bassBreathState = bgInf?.animateFloat(
            initialValue = 1.44f,
            targetValue = 1.64f,
            animationSpec = infiniteRepeatable(tween(3400, easing = LinearEasing), AnimRepeatMode.Reverse),
        )
        val driftXState = bgInf?.animateFloat(
            initialValue = -36f,
            targetValue = 36f,
            animationSpec = infiniteRepeatable(tween(7200, easing = LinearEasing), AnimRepeatMode.Reverse),
        )
        val driftYState = bgInf?.animateFloat(
            initialValue = -22f,
            targetValue = 26f,
            animationSpec = infiniteRepeatable(tween(5800, easing = LinearEasing), AnimRepeatMode.Reverse),
        )
        val bassGlowAlphaState = bgInf?.animateFloat(
            initialValue = 0.14f,
            targetValue = 0.34f,
            animationSpec = infiniteRepeatable(tween(1800, easing = LinearEasing), AnimRepeatMode.Reverse),
        )
        val isKaraoke = session.karaokeMode
        val isMixingNow = session.isMixing
        val mixProg = session.mixProgress
        val isPlayingNow = session.isPlaying
        val bgBlurDp = when {
            !gfx.enableDynamicBlur -> 0.dp
            isKaraoke -> (24f * gfx.blurScale).dp
            else -> (18f * gfx.blurScale).dp
        }
        Box(modifier = Modifier.fillMaxSize().hazeSource(session.playerHaze)) {
            if (bgArtUrl != null) {
                // GPU-friendly 180px cached artwork + zero-recomposition graphicsLayer transform for 120+ FPS!
                AsyncImage(
                    model = bgArtUrl,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            val breath = bassBreathState?.value ?: 1.44f
                            val activeScale = when {
                                isKaraoke -> 1.36f
                                isMixingNow -> breath + mixProg * 0.14f
                                isPlayingNow -> breath
                                else -> 1.44f
                            }
                            scaleX = activeScale
                            scaleY = activeScale
                            if (animateBg) {
                                translationX = driftXState?.value ?: 0f
                                translationY = driftYState?.value ?: 0f
                            }
                        }
                        .let { m -> if (bgBlurDp > 0.dp) m.blur(bgBlurDp) else m }
                        .alpha(if (isKaraoke) 0.44f else 0.90f),
                )
            }
            if (!isKaraoke && isPlayingNow && gfx.enableBgMotion) {
                // Soft ambient reactive bass-pulse bloom layer drawn directly on GPU Canvas
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .drawBehind {
                            val glowA = bassGlowAlphaState?.value ?: 0.14f
                            drawRect(
                                Brush.radialGradient(
                                    colorStops = arrayOf(
                                        0.0f to AppleRed.copy(alpha = if (isMixingNow) glowA * 1.35f else glowA * 0.65f),
                                        0.58f to Color(0xFF421C52).copy(alpha = glowA * 0.45f),
                                        1.0f to Color.Transparent,
                                    ),
                                ),
                            )
                        },
                )
            }
            // Contrast dark scrim so bright artwork NEVER washes out right-column lyrics or karaoke text
            Box(
                modifier = Modifier.fillMaxSize().background(
                    if (session.karaokeMode) {
                        Brush.verticalGradient(listOf(Color(0xBA06060A), Color(0xCC06060A), Color(0xE6040407)))
                    } else if (isSplit) {
                        Brush.horizontalGradient(
                            colorStops = arrayOf(
                                0.0f to Color(0x28050508),
                                0.42f to Color(0x6205050A),
                                0.72f to Color(0x8E05050A),
                                1.0f to Color(0xA4040407),
                            ),
                        )
                    } else {
                        Brush.verticalGradient(listOf(Color(0x28000000), Color(0x4C08080C), Color(0x88050508)))
                    },
                ),
            )
        }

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
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (singExpanded) {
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
                            .height(capsuleHeight)
                            .glassJelly(pressScale = 1.05f)
                            .pointerHoverIcon(PointerIcon.Hand)
                            .liquidGlass(
                                hazeState = session.playerHaze,
                                shape = CircleShape,
                                tint = Color(0xFF141418),
                                tintAlpha = 0.20f,
                                blurRadius = 12.dp,
                                elevation = 12.dp,
                            )
                            .onSizeChanged { capsuleHeightPx = it.height.toFloat().coerceAtLeast(1f) }
                            .onPointerEvent(PointerEventType.Scroll) { ev ->
                                val delta = ev.changes.firstOrNull()?.scrollDelta?.y ?: 0f
                                if (delta != 0f) {
                                    if (!singExpanded) session.showSingSlider = true
                                    val next = (session.vocalVolume - delta * 0.06f).coerceIn(0f, 1f)
                                    session.vocalVolume = next
                                    onVocalVolumeChange(next)
                                }
                            }
                            .pointerInput(singExpanded) {
                                detectTapGestures { offset ->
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
                            .pointerInput(singExpanded) {
                                if (singExpanded) {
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
                        if (singExpanded && smoothVocal > 0.005f) {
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
                                contentDescription = "Apple Music Sing",
                                tint = if (singExpanded && smoothVocal >= 0.24f) Color(0xFF141418) else Color.White,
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
            modifier = Modifier
                .fillMaxSize()
                .padding(start = 40.dp, end = 40.dp, top = 40.dp, bottom = 64.dp),
        ) {
            val compactW = maxWidth < 920.dp
            val adaptiveArtSize = minOf(
                maxHeight * 0.48f,
                if (isSplit) maxWidth * 0.30f else maxWidth * 0.45f,
            ).coerceIn(200.dp, 360.dp)

            Row(
                modifier = Modifier.fillMaxSize(),
                horizontalArrangement = if (isSplit) Arrangement.spacedBy(if (compactW) 24.dp else 48.dp) else Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                // LEFT COLUMN (Centered vertically!)
                Column(
                    modifier = if (isSplit) Modifier.weight(0.44f).fillMaxHeight() else Modifier.width(460.dp).fillMaxHeight(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    // Artwork / Motion Frame — strictly NON-clickable, mobile ArtworkDissolve cover transition
                    val coverSize by animateDpAsState(
                        if (session.isPlaying) adaptiveArtSize else (adaptiveArtSize - 20.dp).coerceAtLeast(180.dp),
                        animationSpec = spring(dampingRatio = 0.78f, stiffness = Spring.StiffnessMediumLow),
                    )
                    val activeCanvasKey = "${active.song.videoId}|${active.song.albumName.orEmpty()}"
                    val activeMotionFrame = if (session.loadedCanvasVideoId == activeCanvasKey) motionFrame else null
                    MobileCoverTransitionStage(
                        trackId = active.id,
                        artUrl = artUrl,
                        motionFrame = activeMotionFrame,
                        isMixing = session.isMixing,
                        mixProgress = session.mixProgress,
                        mixingFromUrl = hiResArt(session.mixingFromSong?.thumbnailUrl),
                        mixTargetUrl = hiResArt(session.mixTargetSong?.thumbnailUrl),
                        direction = session.trackSwitchDirection,
                        coverSize = coverSize,
                    )

                    Spacer(Modifier.height(24.dp))

                    // Title + Artist + Favorite + More
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(active.song.title, color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(active.song.artist, color = Color.White.copy(alpha = 0.72f), fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                                IconButton(
                                    onClick = {
                                        session.favoriteIds = if (isFav) session.favoriteIds - active.song.videoId else session.favoriteIds + active.song.videoId
                                    },
                                    modifier = Modifier.pcHoverHighlight(CircleShape),
                                ) {
                                    Icon(if (isFav) Icons.Rounded.Star else Icons.Rounded.StarBorder, contentDescription = "Favorite", tint = Color.White)
                                }
                                IconButton(
                                    onClick = { session.toggleOverlay(ActiveOverlay.MORE_OPTIONS) },
                                    modifier = Modifier.pcHoverHighlight(CircleShape),
                                ) {
                                    Icon(Icons.Rounded.MoreHoriz, contentDescription = "More", tint = Color.White)
                                }
                            }
                        }

                        Spacer(Modifier.height(10.dp))

                        LiquidGlassSlider(
                            value = if (session.durationSec > 0) (session.positionSec / session.durationSec).toFloat().coerceIn(0f, 1f) else 0f,
                            onValueChange = { f -> if (session.durationSec > 0) onSeekSec(f * session.durationSec) },
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(formatSec(session.positionSec), color = Color.White.copy(alpha = 0.55f), fontSize = 11.sp)
                            DynamicAudioStatusBadge(
                                isMixing = session.isMixing,
                                pendingMixTitle = session.pendingPlayIdx?.takeIf { it != session.currentIndex }?.let { session.queue.getOrNull(it)?.song?.title },
                                mixProgress = session.mixProgress,
                                spatialEnabled = session.spatialEnabled,
                                stemsReady = active.stemsReady,
                                playable = active.playable,
                                vocalVolume = session.vocalVolume,
                                singExpanded = session.showSingSlider,
                                onClick = {
                                    session.closeOverlays()
                                    session.showPipelineDialog = true
                                },
                            )
                            Text("-${formatSec((session.durationSec - session.positionSec).coerceAtLeast(0.0))}", color = Color.White.copy(alpha = 0.55f), fontSize = 11.sp)
                        }

                        Spacer(Modifier.height(16.dp))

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
                                modifier = Modifier.glassJelly().pcHoverHighlight(CircleShape),
                            ) {
                                Icon(Icons.Rounded.GraphicEq, contentDescription = "AutoMix", tint = if (session.automixEnabled) Color.White else Color.White.copy(alpha = 0.35f), modifier = Modifier.size(20.dp))
                            }
                            IconButton(
                                enabled = session.queue.isNotEmpty(),
                                onClick = onPrev,
                                modifier = Modifier.glassJelly().pcHoverHighlight(CircleShape),
                            ) {
                                Icon(Icons.Rounded.FastRewind, contentDescription = "Prev", tint = Color.White, modifier = Modifier.size(36.dp))
                            }
                            IconButton(
                                onClick = onPlayPause,
                                modifier = Modifier.size(56.dp).glassJelly().pcHoverHighlight(CircleShape),
                            ) {
                                Icon(if (session.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, contentDescription = "Play/Pause", tint = Color.White, modifier = Modifier.size(46.dp))
                            }
                            IconButton(
                                enabled = session.queue.isNotEmpty(),
                                onClick = onNext,
                                modifier = Modifier.glassJelly().pcHoverHighlight(CircleShape),
                            ) {
                                Icon(Icons.Rounded.FastForward, contentDescription = "Next", tint = Color.White, modifier = Modifier.size(36.dp))
                            }
                            IconButton(
                                onClick = { session.toggleOverlay(ActiveOverlay.EQ_10BAND) },
                                modifier = Modifier.glassJelly().pcHoverHighlight(CircleShape),
                            ) {
                                Icon(Icons.Rounded.Equalizer, contentDescription = "EQ", tint = if (session.eqPreset != "Flat") AppleRed else Color.White.copy(alpha = 0.55f), modifier = Modifier.size(20.dp))
                            }
                        }

                        Spacer(Modifier.height(14.dp))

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

                // RIGHT COLUMN: Word-by-Word Lyrics OR Continue Playing Queue
                if (isSplit) {
                    Box(modifier = Modifier.weight(0.56f).fillMaxHeight()) {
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
                                    Row(
                                        modifier = Modifier.fillMaxWidth().padding(bottom = 14.dp),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Column {
                                            Text("Continue Playing", color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                                            Text(
                                                if (session.autoplayEnabled) "AutoPlaying similar music" else "Queue",
                                                color = Color.White.copy(alpha = 0.6f),
                                                fontSize = 13.sp,
                                            )
                                        }
                                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                            Box(
                                                modifier = Modifier
                                                    .clip(CircleShape)
                                                    .background(if (session.autoplayEnabled) Color.White else Color(0x2BFFFFFF))
                                                    .pointerHoverIcon(PointerIcon.Hand)
                                                    .clickable { session.autoplayEnabled = !session.autoplayEnabled }
                                                    .padding(horizontal = 14.dp, vertical = 6.dp),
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
                                                    .padding(horizontal = 14.dp, vertical = 6.dp),
                                            ) {
                                                Icon(Icons.Rounded.GraphicEq, contentDescription = "AutoMix", tint = if (session.automixEnabled) Color.Black else Color.White, modifier = Modifier.size(18.dp))
                                            }
                                        }
                                    }
                                    LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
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
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.Center) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text("${active.song.title} · ${active.song.artist}", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                        Text("${formatSec(session.positionSec)} / ${formatSec(session.durationSec)}", color = Color.White.copy(alpha = 0.58f), fontSize = 10.5.sp)
                    }
                    LiquidGlassSlider(
                        value = if (session.durationSec > 0) (session.positionSec / session.durationSec).toFloat().coerceIn(0f, 1f) else 0f,
                        onValueChange = { f -> if (session.durationSec > 0) onSeekSec(f * session.durationSec) },
                        restHeight = 4.dp,
                        hoverHeight = 6.dp,
                        activeHeight = 8.dp,
                    )
                }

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
        } else {
        Row(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .padding(horizontal = 44.dp, vertical = 18.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                modifier = Modifier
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
                    session.activeOutputName.take(32) + if (session.spatialEnabled) " · Spatial" else "",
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

        // 6. Exclusive Floating Popovers inside NowPlaying (MORE_OPTIONS / AUDIO_OUTPUT / MINI_SEARCH)
        AnimatedVisibility(
            visible = session.activeOverlay == ActiveOverlay.MORE_OPTIONS,
            modifier = Modifier.zIndex(14f).align(Alignment.Center).padding(end = 120.dp),
            enter = popoverEnter,
            exit = popoverExit,
        ) {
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
                PopoverRow(Icons.Rounded.Close, "Close Menu (Esc)") { session.closeOverlays() }
            }
        }

        AnimatedVisibility(
            visible = session.activeOverlay == ActiveOverlay.AUDIO_OUTPUT,
            modifier = Modifier.zIndex(14f).align(Alignment.BottomStart).padding(start = 44.dp, bottom = 64.dp),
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
        modifier = Modifier
            .size(coverSize)
            .shadow(28.dp, RoundedCornerShape(18.dp))
            .clip(RoundedCornerShape(18.dp))
            .background(Color(0x331C1C22)),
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
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                        .drawWithContent {
                            drawContent()
                            drawRect(
                                brush = Brush.radialGradient(
                                    colorStops = arrayOf(
                                        0.0f to Color.Black,
                                        0.78f to Color.Black,
                                        0.94f to Color.Black.copy(alpha = 0.72f),
                                        1.0f to Color.Black.copy(alpha = 0.35f),
                                    ),
                                    radius = size.maxDimension * 0.74f,
                                ),
                                blendMode = BlendMode.DstIn,
                            )
                        },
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
