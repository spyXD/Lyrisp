package com.music.zenith.desktoporiginal

import androidx.compose.animation.AnimatedContent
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
import androidx.compose.animation.togetherWith
import androidx.compose.runtime.*
import com.music.zenith.data.model.Song
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.automirrored.rounded.VolumeDown
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import coil3.compose.AsyncImage

/**
 * Apple Music Desktop full-featured bottom Player Bar (3 zones):
 * 1) Left Zone: Shuffle | Prev | Play/Pause | Next | Repeat
 * 2) Center Zone: Clickable Mini Cover + Title/Artist (opens full Now Playing) + Interactive Seek Bar
 * 3) Right Zone: Volume Slider + Audio Output Picker + Quick Lyrics Drawer + Up Next Queue Drawer
 */
@Composable
fun BoxScope.PlayerBarView(
    session: ZenithSessionState,
    onPrev: () -> Unit,
    onPlayPause: () -> Unit,
    onNext: () -> Unit,
    onSeekSec: (Double) -> Unit,
    onVolumeChange: (Float) -> Unit,
    onRefreshOutputs: () -> Unit,
    onSelectOutput: (OutputDeviceItem) -> Unit,
    onPlayQueueIdx: (Int) -> Unit,
    onMoveQueueItem: (Int, Int) -> Unit,
) {
    val active = session.currentItem ?: return
    val artUrl = hiResArt(active.song.thumbnailUrl)
    val motionFrame = session.canvasFrames.getOrNull(session.canvasIdx)
    val isFav = active.song.videoId in session.favoriteIds
    val popoverEnter = liquidGlassEnter()
    val popoverExit = liquidGlassExit()

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val availW = maxWidth
        val availH = maxHeight
        val drawerMaxH = (availH - 128.dp).coerceIn(250.dp, 490.dp)
        val lyricsW = minOf(420.dp, (availW - 36.dp).coerceAtLeast(280.dp))
        val queueW = minOf(380.dp, (availW - 36.dp).coerceAtLeast(280.dp))

    // Floating Quick Drawers above Player Bar (Exclusive: only ONE open at a time!)
    AnimatedVisibility(
        visible = session.activeOverlay == ActiveOverlay.QUICK_LYRICS && !session.playerOpen,
        modifier = Modifier
            .zIndex(8f)
            .align(Alignment.BottomEnd)
            .padding(end = 18.dp, bottom = 92.dp),
        enter = popoverEnter + slideInVertically(initialOffsetY = { it / 10 }),
        exit = popoverExit + slideOutVertically(targetOffsetY = { it / 10 }),
    ) {
        Box(
            modifier = Modifier
                .width(lyricsW)
                .height(drawerMaxH)
                .liquidGlassMenu(
                    hazeState = session.mainHaze,
                    shape = RoundedCornerShape(22.dp),
                    liveBackground = false,
                )
                .padding(16.dp),
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column {
                        Text("Lyrics", color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                        Text(active.song.title, color = Color.White.copy(alpha = 0.65f), fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        IconButton(
                            onClick = { session.showLyricsProviderDialog = true },
                            modifier = Modifier.size(32.dp).pcHoverHighlight(CircleShape),
                        ) {
                            Icon(Icons.Rounded.Subtitles, contentDescription = "Lyrics Provider", tint = Color.White, modifier = Modifier.size(18.dp))
                        }
                        IconButton(
                            onClick = { session.closeOverlays() },
                            modifier = Modifier.size(32.dp).pcHoverHighlight(CircleShape),
                        ) {
                            Icon(Icons.Rounded.Close, contentDescription = "Close", tint = Color.White, modifier = Modifier.size(18.dp))
                        }
                    }
                }
                HorizontalDivider(color = Color.White.copy(alpha = 0.14f))
                Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                    AppleWordSyncedLyricsView(
                        lines = session.lyrics,
                        romanized = if (session.showPronunciation) session.romanizedLines else emptyList(),
                        translated = if (session.showTranslation) session.translatedLines else emptyList(),
                        loading = session.lyricsLoading,
                        sourceLabel = session.lyricsSource?.label ?: session.lyricsPrefs.lyricsSource?.label,
                        positionMsProvider = { (session.positionSec * 1000).toLong() },
                        onSeekMs = { ms -> onSeekSec(ms / 1000.0) },
                        onProviderClick = { session.showLyricsProviderDialog = true },
                    )
                }
            }
        }
    }

    AnimatedVisibility(
        visible = session.activeOverlay == ActiveOverlay.QUEUE_DRAWER && !session.playerOpen,
        modifier = Modifier
            .zIndex(8f)
            .align(Alignment.BottomEnd)
            .padding(end = 18.dp, bottom = 92.dp),
        enter = popoverEnter + slideInVertically(initialOffsetY = { it / 10 }),
        exit = popoverExit + slideOutVertically(targetOffsetY = { it / 10 }),
    ) {
        Box(
            modifier = Modifier
                .width(queueW)
                .height(drawerMaxH)
                .liquidGlassMenu(
                    hazeState = session.mainHaze,
                    shape = RoundedCornerShape(22.dp),
                    liveBackground = false,
                )
                .padding(16.dp),
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                var showHistoryTab by remember { mutableStateOf(false) }
                Row(
                    modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column {
                        Text(if (showHistoryTab) "History" else "Up Next", color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                        Text(
                            if (showHistoryTab) {
                                "${session.history.size}/50 recently played"
                            } else if (session.autoplayEnabled) {
                                "Playing + ${maxOf(0, session.queue.size - 1)} upcoming (10-slot window)"
                            } else {
                                "Manual Queue · ${session.queue.size} tracks"
                            },
                            color = Color.White.copy(alpha = 0.62f),
                            fontSize = 12.sp,
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(if (session.autoplayEnabled) Color.White else Color(0x2BFFFFFF))
                                .pointerHoverIcon(PointerIcon.Hand)
                                .clickable { session.autoplayEnabled = !session.autoplayEnabled }
                                .padding(horizontal = 10.dp, vertical = 5.dp),
                        ) {
                            Icon(
                                Icons.Rounded.AllInclusive,
                                contentDescription = "Toggle AutoPlay",
                                tint = if (session.autoplayEnabled) Color.Black else Color.White,
                                modifier = Modifier.size(16.dp),
                            )
                        }
                        IconButton(
                            onClick = { session.closeOverlays() },
                            modifier = Modifier.size(32.dp).pcHoverHighlight(CircleShape),
                        ) {
                            Icon(Icons.Rounded.Close, contentDescription = "Close", tint = Color.White, modifier = Modifier.size(18.dp))
                        }
                    }
                }
                QueueTabTogglePill(
                    showHistory = showHistoryTab,
                    upNextCount = session.queue.size.coerceAtMost(10),
                    historyCount = session.history.size,
                    hazeState = session.mainHaze,
                    onSelect = { showHistoryTab = it },
                    modifier = Modifier.padding(bottom = 8.dp),
                )
                HorizontalDivider(color = Color.White.copy(alpha = 0.14f), modifier = Modifier.padding(bottom = 6.dp))
                if (!showHistoryTab) {
                    LazyColumn(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        itemsIndexed(session.queue, key = { _, q -> q.id }) { idx, item ->
                            ReorderableQueueRow(
                                item = item,
                                index = idx,
                                currentIndex = session.currentIndex,
                                queueSize = session.queue.size,
                                artSize = 38.dp,
                                onPlayIdx = onPlayQueueIdx,
                                onMove = onMoveQueueItem,
                                onMoreClick = { session.openSongMenu(item.song) },
                            )
                        }
                    }
                } else if (session.history.isEmpty()) {
                    Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                        Text("No recently played tracks yet", color = Color.White.copy(alpha = 0.55f), fontSize = 13.sp)
                    }
                } else {
                    LazyColumn(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        itemsIndexed(session.history, key = { idx, q -> "hist_${q.id}_$idx" }) { _, item ->
                            QueueHistoryRow(
                                item = item,
                                artSize = 38.dp,
                                onClick = {
                                    val insertIdx = (session.currentIndex + 1).coerceIn(0, session.queue.size)
                                    session.queue.add(
                                        insertIdx,
                                        QueueItem(
                                            id = "${item.song.videoId}_${System.nanoTime()}",
                                            song = item.song,
                                            bpm = item.bpm,
                                        ),
                                    )
                                    onPlayQueueIdx(insertIdx)
                                },
                            )
                        }
                    }
                }
            }
        }
    }

    AnimatedVisibility(
        visible = session.activeOverlay == ActiveOverlay.AUDIO_OUTPUT && !session.playerOpen,
        modifier = Modifier
            .zIndex(8f)
            .align(Alignment.BottomEnd)
            .padding(end = 92.dp, bottom = 92.dp),
        enter = popoverEnter,
        exit = popoverExit,
    ) {
        AudioOutputPopoverContent(
            session = session,
            haze = session.mainHaze,
            onSelectOutput = onSelectOutput,
            onOpenPipeline = { session.closeOverlays(); session.showPipelineDialog = true },
            onOpenEq = { session.toggleOverlay(ActiveOverlay.EQ_10BAND) },
        )
    }

    // Animated Player Bar width & margin: centered sleek Apple Music capsule when Sidebar collapsed <-> wider capsule when Sidebar open
    val targetBarW = if (availW >= 1400.dp) {
        if (session.sidebarOpen) 1340.dp else 1080.dp
    } else {
        if (session.sidebarOpen) 1180.dp else 940.dp
    }
    val barMaxWidth by animateDpAsState(
        targetValue = targetBarW,
        animationSpec = SidebarSpringSpec,
    )
    val barHorizPad by animateDpAsState(
        targetValue = when {
            availW < 760.dp -> 12.dp
            session.sidebarOpen -> 22.dp
            else -> 32.dp
        },
        animationSpec = SidebarSpringSpec,
    )
    val showSecondaryTransport = availW >= 740.dp
    val showInlineVolume = availW >= 840.dp
    val showSeekTimeline = availW >= 620.dp
    val songCardMinW = if (availW < 740.dp) 108.dp else 140.dp
    val songCardMaxW = (availW * 0.21f).coerceIn(170.dp, 280.dp)
    val seekMinW = if (availW < 740.dp) 56.dp else 84.dp
    val seekMaxW = (availW * 0.16f).coerceIn(110.dp, 210.dp)
    val volumeSliderW = (availW * 0.08f).coerceIn(76.dp, 120.dp)
    val compactSpace = availW < 740.dp

    // Floating Apple Music Desktop Capsule Player Bar (matching reference screenshot layout)
    Row(
        modifier = Modifier
            .zIndex(7f)
            .align(Alignment.BottomCenter)
            .padding(horizontal = barHorizPad.coerceAtLeast(0.dp), vertical = 14.dp)
            .widthIn(max = barMaxWidth.coerceAtLeast(320.dp))
            .fillMaxWidth()
            .height(64.dp)
            .liquidGlass(
                hazeState = session.mainHaze,
                shape = RoundedCornerShape(32.dp),
                tint = Color(0xFF141418),
                tintAlpha = 0.16f,
                blurRadius = 12.dp,
                elevation = 14.dp,
            )
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
            ) {
                session.closeOverlays()
                session.playerOpen = true
            }
            .padding(horizontal = if (compactSpace) 10.dp else 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(if (compactSpace) 6.dp else 12.dp),
    ) {
        // ZONE 1 (Left): Shuffle (pill highlight when active) | Prev | Play/Pause | Next | Repeat (pill highlight when active)
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            if (showSecondaryTransport) {
                IconButton(
                    onClick = { session.shuffleEnabled = !session.shuffleEnabled },
                    modifier = Modifier
                        .size(36.dp)
                        .background(
                            color = if (session.shuffleEnabled) Color.White.copy(alpha = 0.16f) else Color.Transparent,
                            shape = CircleShape,
                        )
                        .pcHoverHighlight(CircleShape),
                ) {
                    Icon(
                        Icons.Rounded.Shuffle,
                        contentDescription = "Shuffle",
                        tint = if (session.shuffleEnabled) Color.White else Color.White.copy(alpha = 0.62f),
                        modifier = Modifier.size(17.dp),
                    )
                }
            }
            IconButton(
                enabled = session.queue.isNotEmpty(),
                onClick = onPrev,
                modifier = Modifier.size(34.dp).glassJelly().pcHoverHighlight(CircleShape),
            ) {
                Icon(Icons.Rounded.FastRewind, contentDescription = "Previous", tint = Color.White, modifier = Modifier.size(22.dp))
            }
            IconButton(
                onClick = onPlayPause,
                modifier = Modifier.size(38.dp).glassJelly().pcHoverHighlight(CircleShape),
            ) {
                Icon(
                    if (session.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                    contentDescription = "Play / Pause (Space)",
                    tint = Color.White,
                    modifier = Modifier.size(26.dp),
                )
            }
            IconButton(
                enabled = session.queue.isNotEmpty(),
                onClick = onNext,
                modifier = Modifier.size(34.dp).glassJelly().pcHoverHighlight(CircleShape),
            ) {
                Icon(Icons.Rounded.FastForward, contentDescription = "Next", tint = Color.White, modifier = Modifier.size(22.dp))
            }
            if (showSecondaryTransport) {
                IconButton(
                    onClick = {
                        session.repeatMode = when (session.repeatMode) {
                            RepeatMode.OFF -> RepeatMode.ALL
                            RepeatMode.ALL -> RepeatMode.ONE
                            RepeatMode.ONE -> RepeatMode.OFF
                        }
                    },
                    modifier = Modifier
                        .size(36.dp)
                        .background(
                            color = if (session.repeatMode != RepeatMode.OFF) Color.White.copy(alpha = 0.16f) else Color.Transparent,
                            shape = CircleShape,
                        )
                        .pcHoverHighlight(CircleShape),
                ) {
                    Icon(
                        if (session.repeatMode == RepeatMode.ONE) Icons.Rounded.RepeatOne else Icons.Rounded.Repeat,
                        contentDescription = "Repeat",
                        tint = if (session.repeatMode != RepeatMode.OFF) Color.White else Color.White.copy(alpha = 0.62f),
                        modifier = Modifier.size(17.dp),
                    )
                }
            }
        }

        // ZONE 2 (Center): Mini Cover + Title/Artist (clickable -> Now Playing) + More (`•••`) + Favorite (`☆`) + Compact Seek Bar
        Row(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight()
                .padding(vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(if (compactSpace) 4.dp else 8.dp),
        ) {
            Row(
                modifier = Modifier
                    .widthIn(min = songCardMinW, max = songCardMaxW)
                    .weight(1f, fill = false)
                    .pcHoverHighlight(RoundedCornerShape(10.dp), Color.White.copy(alpha = 0.08f))
                    .clickable {
                        session.closeOverlays()
                        session.playerOpen = true
                    }
                    .padding(4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                AnimatedContent(
                    targetState = active.id,
                    transitionSpec = { fadeIn(tween(420)) togetherWith fadeOut(tween(420)) },
                ) { _ ->
                    Box(
                        modifier = Modifier.size(42.dp).clip(RoundedCornerShape(8.dp)).background(Color(0xFF2C2C2E)),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (motionFrame != null) {
                            Image(bitmap = motionFrame, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                        } else if (artUrl != null) {
                            AsyncImage(model = artUrl, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                        } else {
                            Icon(Icons.Rounded.MusicNote, contentDescription = null, tint = Color.White)
                        }
                    }
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(active.song.title, color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(active.song.artist, color = Color(0xFFA0A0A8), fontSize = 11.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }

            IconButton(
                onClick = { session.openSongMenu(active.song) },
                modifier = Modifier.size(28.dp).pcHoverHighlight(CircleShape),
            ) {
                Icon(Icons.Rounded.MoreHoriz, contentDescription = "Song Options", tint = Color.White.copy(alpha = 0.80f), modifier = Modifier.size(16.dp))
            }
            if (!compactSpace) {
                IconButton(
                    onClick = {
                        session.favoriteIds = if (isFav) session.favoriteIds - active.song.videoId else session.favoriteIds + active.song.videoId
                    },
                    modifier = Modifier.size(28.dp).pcHoverHighlight(CircleShape),
                ) {
                    Icon(
                        if (isFav) Icons.Rounded.Star else Icons.Rounded.StarBorder,
                        contentDescription = "Favorite",
                        tint = if (isFav) AppleRed else Color.White.copy(alpha = 0.72f),
                        modifier = Modifier.size(16.dp),
                    )
                }
            }

            if (showSeekTimeline) {
                IsolatedPlayerBarSeek(
                    positionSecProvider = { session.positionSec },
                    durationSecProvider = { session.durationSec },
                    onSeekSec = onSeekSec,
                    modifier = Modifier.widthIn(min = seekMinW, max = seekMaxW).weight(0.55f),
                )
            }
        }

        // ZONE 3 (Right): Volume Slider + Audio Output (Headphones) + Lyrics + Queue
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(if (compactSpace) 4.dp else 6.dp),
        ) {
            if (showInlineVolume) {
                Icon(Icons.AutoMirrored.Rounded.VolumeDown, contentDescription = null, tint = Color.White.copy(alpha = 0.68f), modifier = Modifier.size(16.dp))
                LiquidGlassSlider(
                    value = session.masterVolume,
                    onValueChange = onVolumeChange,
                    modifier = Modifier.width(volumeSliderW),
                    restHeight = 4.dp,
                    hoverHeight = 5.dp,
                    activeHeight = 7.dp,
                )
                Icon(Icons.AutoMirrored.Rounded.VolumeUp, contentDescription = null, tint = Color.White.copy(alpha = 0.68f), modifier = Modifier.size(16.dp))

                Spacer(Modifier.width(2.dp))
            }

            IconButton(
                onClick = {
                    val opening = session.activeOverlay != ActiveOverlay.AUDIO_OUTPUT
                    session.toggleOverlay(ActiveOverlay.AUDIO_OUTPUT)
                    if (opening) onRefreshOutputs()
                },
                modifier = Modifier
                    .size(32.dp)
                    .glassJelly()
                    .pcHoverHighlight(CircleShape)
                    .background(if (session.activeOverlay == ActiveOverlay.AUDIO_OUTPUT) Color.White else Color.Transparent, CircleShape),
            ) {
                Icon(
                    Icons.Rounded.Headphones,
                    contentDescription = "Audio Output Picker",
                    tint = if (session.activeOverlay == ActiveOverlay.AUDIO_OUTPUT) Color.Black else Color.White.copy(alpha = 0.88f),
                    modifier = Modifier.size(18.dp),
                )
            }

            IconButton(
                onClick = { session.toggleOverlay(ActiveOverlay.QUICK_LYRICS) },
                modifier = Modifier
                    .size(32.dp)
                    .glassJelly()
                    .pcHoverHighlight(CircleShape)
                    .background(if (session.activeOverlay == ActiveOverlay.QUICK_LYRICS) Color.White else Color.Transparent, CircleShape),
            ) {
                Icon(
                    Icons.Rounded.Lyrics,
                    contentDescription = "Quick Lyrics",
                    tint = if (session.activeOverlay == ActiveOverlay.QUICK_LYRICS) Color.Black else Color.White.copy(alpha = 0.88f),
                    modifier = Modifier.size(18.dp),
                )
            }

            IconButton(
                onClick = { session.toggleOverlay(ActiveOverlay.QUEUE_DRAWER) },
                modifier = Modifier
                    .size(32.dp)
                    .glassJelly()
                    .pcHoverHighlight(CircleShape)
                    .background(if (session.activeOverlay == ActiveOverlay.QUEUE_DRAWER) Color.White else Color.Transparent, CircleShape),
            ) {
                Icon(
                    Icons.AutoMirrored.Rounded.QueueMusic,
                    contentDescription = "Up Next Queue",
                    tint = if (session.activeOverlay == ActiveOverlay.QUEUE_DRAWER) Color.Black else Color.White.copy(alpha = 0.88f),
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }
    } // end BoxWithConstraints
}

@Composable
private fun IsolatedPlayerBarSeek(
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
    val elapsedLabel by remember(displaySec.toLong()) { derivedStateOf { formatSec(displaySec) } }
    val remainLabel by remember(displaySec.toLong(), dur.toLong()) {
        derivedStateOf { "-${formatSec((dur - displaySec).coerceAtLeast(0.0))}" }
    }

    Column(modifier = modifier, verticalArrangement = Arrangement.Center) {
        LiquidGlassSlider(
            value = fraction,
            onValueChange = { f -> dragFraction = f },
            onValueChangeFinished = {
                val target = dragFraction
                dragFraction = null
                if (target != null && dur > 0.0) onSeekSec(target * dur)
            },
            restHeight = 4.dp,
            hoverHeight = 5.dp,
            activeHeight = 7.dp,
        )
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(elapsedLabel, color = Color.White.copy(alpha = 0.50f), fontSize = 9.5.sp)
            Text(remainLabel, color = Color.White.copy(alpha = 0.50f), fontSize = 9.5.sp)
        }
    }
}
