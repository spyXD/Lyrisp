package com.music.zenith.desktoporiginal

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.music.zenith.data.model.Song

private enum class StatsPeriodTab(val label: String) {
    MONTHLY("Monthly (รายเดือน)"),
    YEARLY("Yearly (รายปี)"),
    ALL_TIME("All-Time (ทั้งหมด)"),
}

/**
 * Apple Music Replay / Liquid Glass Listening Stats & AutoMix Feedback Dashboard.
 */
@Composable
fun ListeningStatsView(
    session: ZenithSessionState,
    contentPadding: PaddingValues,
    onPlaySong: (Song) -> Unit,
    onSyncNow: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    var periodTab by remember { mutableStateOf(StatsPeriodTab.MONTHLY) }
    val months = remember(session.statsRefreshTick) { DesktopListeningStats.availableMonths() }
    val years = remember(session.statsRefreshTick) { DesktopListeningStats.availableYears() }
    var selectedMonth by remember(months) { mutableStateOf(months.firstOrNull().orEmpty()) }
    var selectedYear by remember(years) { mutableStateOf(years.firstOrNull().orEmpty()) }

    val summary = remember(session.statsRefreshTick, periodTab, selectedMonth, selectedYear) {
        when (periodTab) {
            StatsPeriodTab.MONTHLY -> {
                val key = selectedMonth.ifBlank { months.firstOrNull().orEmpty() }
                DesktopListeningStats.summarizeMonth(key)
            }
            StatsPeriodTab.YEARLY -> {
                val key = selectedYear.ifBlank { years.firstOrNull().orEmpty() }
                DesktopListeningStats.summarizeYear(key)
            }
            StatsPeriodTab.ALL_TIME -> DesktopListeningStats.summarizeAllTime()
        }
    }

    val missingLyricsCount = remember(session.statsRefreshTick) {
        DesktopListeningStats.missingLyricsCount()
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            start = 28.dp,
            end = 28.dp,
            top = contentPadding.calculateTopPadding() + 14.dp,
            bottom = contentPadding.calculateBottomPadding() + 24.dp,
        ),
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        // Header Row
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        "Lyrisp Replay & Stats",
                        color = Color.White,
                        fontSize = 28.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        "${summary.periodLabel} · Monthly, Yearly & All-Time Listening Insights",
                        color = Color.White.copy(alpha = 0.65f),
                        fontSize = 13.sp,
                    )
                }

                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val syncLabel = session.onlineSyncStatus
                        ?: if (session.pcSettings.onlineSyncEnabled) "Online DB Ready" else "Local Only"
                    Box(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(Color.White.copy(alpha = 0.10f))
                            .border(0.75.dp, Color.White.copy(alpha = 0.18f), CircleShape)
                            .padding(horizontal = 11.dp, vertical = 6.dp),
                    ) {
                        Text(
                            syncLabel,
                            color = Color.White.copy(alpha = 0.86f),
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Medium,
                        )
                    }

                    LiquidGlassPill(
                        text = "Sync Now",
                        selected = true,
                        hazeState = session.mainHaze,
                        icon = Icons.Rounded.CloudSync,
                        onClick = onSyncNow,
                    )

                    IconButton(
                        onClick = onOpenSettings,
                        modifier = Modifier
                            .size(34.dp)
                            .liquidGlass(
                                hazeState = session.mainHaze,
                                shape = CircleShape,
                                tint = Color(0xFF1C1C24),
                                tintAlpha = 0.28f,
                                blurRadius = 10.dp,
                                elevation = 2.dp,
                            )
                            .pointerHoverIcon(PointerIcon.Hand),
                    ) {
                        Icon(
                            Icons.Rounded.Settings,
                            contentDescription = "Telemetry Settings",
                            tint = Color.White,
                            modifier = Modifier.size(17.dp),
                        )
                    }
                }
            }
        }

        // Period Tabs + Month / Year Filter Chips
        item {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    StatsPeriodTab.entries.forEach { tab ->
                        LiquidGlassPill(
                            text = tab.label,
                            selected = periodTab == tab,
                            hazeState = session.mainHaze,
                            onClick = { periodTab = tab },
                        )
                    }
                }
                if (periodTab == StatsPeriodTab.MONTHLY && months.isNotEmpty()) {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(months) { m ->
                            StatsFilterChip(
                                label = m,
                                selected = m == selectedMonth,
                                onClick = { selectedMonth = m },
                            )
                        }
                    }
                } else if (periodTab == StatsPeriodTab.YEARLY && years.isNotEmpty()) {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(years) { y ->
                            StatsFilterChip(
                                label = y,
                                selected = y == selectedYear,
                                onClick = { selectedYear = y },
                            )
                        }
                    }
                }
            }
        }

        // Hero Metric Cards
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                StatsHeroCard(
                    title = "Listening Time",
                    value = DesktopListeningStats.formatDuration(summary.totalListenMs),
                    subtitle = summary.periodLabel,
                    icon = Icons.Rounded.Schedule,
                    accent = AppleRed,
                    modifier = Modifier.weight(1f),
                )
                StatsHeroCard(
                    title = "Tracks Played",
                    value = "${summary.totalPlays}",
                    subtitle = "${summary.topSongs.size} unique songs",
                    icon = Icons.Rounded.MusicNote,
                    accent = Color(0xFF60A5FA),
                    modifier = Modifier.weight(1f),
                )
                StatsHeroCard(
                    title = "AutoMix AI Feedback",
                    value = "${summary.feedbackCount}",
                    subtitle = "👍 ${summary.smoothCount} · 👎 ${summary.clashingCount}",
                    icon = Icons.Rounded.GraphicEq,
                    accent = Color(0xFF34D399),
                    modifier = Modifier.weight(1f),
                )
                StatsHeroCard(
                    title = "Missing Lyrics Log",
                    value = "$missingLyricsCount",
                    subtitle = ".zenith_missing_lyrics.tsv",
                    icon = Icons.Rounded.Lyrics,
                    accent = Color(0xFFFBBF24),
                    modifier = Modifier.weight(1f),
                )
            }
        }

        // Top Genres & Listening Hours (00:00–23:00)
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                // Top Genres card
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(18.dp))
                        .background(Color.White.copy(alpha = 0.06f))
                        .border(0.75.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(18.dp))
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text("Top Genres", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                    if (summary.topGenres.isEmpty()) {
                        Text(
                            "Genre insights will appear as you listen.",
                            color = Color.White.copy(alpha = 0.55f),
                            fontSize = 12.sp,
                        )
                    } else {
                        val maxGenreMs = summary.topGenres.maxOf { it.listenMs }.coerceAtLeast(1L)
                        summary.topGenres.take(5).forEach { g ->
                            val frac = (g.listenMs.toFloat() / maxGenreMs.toFloat()).coerceIn(0.06f, 1f)
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    Text(
                                        g.genre,
                                        color = Color.White,
                                        fontSize = 12.5.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        "${g.plays} plays · ${DesktopListeningStats.formatDuration(g.listenMs)}",
                                        color = Color.White.copy(alpha = 0.62f),
                                        fontSize = 11.sp,
                                    )
                                }
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(6.dp)
                                        .clip(CircleShape)
                                        .background(Color.White.copy(alpha = 0.10f)),
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth(frac)
                                            .fillMaxHeight()
                                            .clip(CircleShape)
                                            .background(AppleRed.copy(alpha = 0.85f)),
                                    )
                                }
                            }
                        }
                    }
                }

                // Listening Hours (00:00–23:00) compact activity bar chart
                Column(
                    modifier = Modifier
                        .weight(1.2f)
                        .clip(RoundedCornerShape(18.dp))
                        .background(Color.White.copy(alpha = 0.06f))
                        .border(0.75.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(18.dp))
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("Listening Hours (00:00–23:00)", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                        val peakHour = summary.listeningHours.maxByOrNull { it.value }?.takeIf { it.value > 0L }?.key
                        if (peakHour != null) {
                            Text(
                                "Peak %02d:00".format(peakHour),
                                color = Color(0xFF60A5FA),
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                    val maxHourMs = (0..23).maxOf { summary.listeningHours[it] ?: 0L }.coerceAtLeast(1L)
                    Row(
                        modifier = Modifier.fillMaxWidth().height(84.dp),
                        horizontalArrangement = Arrangement.spacedBy(3.dp),
                        verticalAlignment = Alignment.Bottom,
                    ) {
                        for (hr in 0..23) {
                            val ms = summary.listeningHours[hr] ?: 0L
                            val barFrac = if (ms <= 0L) 0.05f else (ms.toFloat() / maxHourMs.toFloat()).coerceIn(0.10f, 1f)
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxHeight(barFrac)
                                    .clip(RoundedCornerShape(topStart = 3.dp, topEnd = 3.dp))
                                    .background(
                                        if (ms > 0L) Color(0xFF60A5FA).copy(alpha = 0.35f + 0.65f * barFrac)
                                        else Color.White.copy(alpha = 0.10f),
                                    ),
                            )
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        listOf("00:00", "06:00", "12:00", "18:00", "23:00").forEach { lbl ->
                            Text(lbl, color = Color.White.copy(alpha = 0.48f), fontSize = 10.sp)
                        }
                    }
                }
            }
        }

        // Top Songs Section
        item {
            Text(
                "Top Songs",
                color = Color.White,
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold,
            )
        }
        if (summary.topSongs.isEmpty()) {
            item {
                StatsEmptyBox("Play some music to build your ${summary.periodLabel} Top Songs chart.")
            }
        } else {
            itemsIndexed(summary.topSongs, key = { idx, s -> "top_song_${s.videoId}_$idx" }) { idx, entry ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(Color.White.copy(alpha = 0.06f))
                        .border(0.65.dp, Color.White.copy(alpha = 0.12f), RoundedCornerShape(14.dp))
                        .pcHoverHighlight(RoundedCornerShape(14.dp))
                        .clickable {
                            onPlaySong(
                                Song(
                                    videoId = entry.videoId,
                                    title = entry.title,
                                    artist = entry.artist,
                                    thumbnailUrl = entry.thumbUrl,
                                ),
                            )
                        }
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(
                        "#${idx + 1}",
                        color = if (idx < 3) AppleRed else Color.White.copy(alpha = 0.55f),
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.width(32.dp),
                    )
                    val art = hiResArt(entry.thumbUrl)
                    Box(
                        modifier = Modifier
                            .size(44.dp)
                            .clip(RoundedCornerShape(8.dp))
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
                            entry.title,
                            color = Color.White,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            entry.artist,
                            color = Color.White.copy(alpha = 0.65f),
                            fontSize = 12.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Column(horizontalAlignment = Alignment.End) {
                        Text(
                            "${entry.plays} plays",
                            color = Color.White,
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            DesktopListeningStats.formatDuration(entry.listenMs),
                            color = Color.White.copy(alpha = 0.58f),
                            fontSize = 11.sp,
                        )
                    }
                    Icon(
                        Icons.Rounded.PlayArrow,
                        contentDescription = "Play",
                        tint = Color.White.copy(alpha = 0.78f),
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
        }

        // Top Artists Section
        item {
            Spacer(Modifier.height(4.dp))
            Text(
                "Top Artists",
                color = Color.White,
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold,
            )
        }
        if (summary.topArtists.isEmpty()) {
            item {
                StatsEmptyBox("Your top artists for ${summary.periodLabel} will appear here.")
            }
        } else {
            itemsIndexed(summary.topArtists, key = { idx, a -> "top_artist_${a.name}_$idx" }) { idx, artist ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(Color.White.copy(alpha = 0.05f))
                        .border(0.65.dp, Color.White.copy(alpha = 0.10f), RoundedCornerShape(12.dp))
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(
                        "#${idx + 1}",
                        color = if (idx < 3) AppleRed else Color.White.copy(alpha = 0.55f),
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.width(32.dp),
                    )
                    Box(
                        modifier = Modifier
                            .size(34.dp)
                            .clip(CircleShape)
                            .background(Color.White.copy(alpha = 0.12f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Rounded.Person, contentDescription = null, tint = Color.White.copy(alpha = 0.85f), modifier = Modifier.size(18.dp))
                    }
                    Text(
                        artist.name,
                        color = Color.White,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        "${artist.plays} plays · ${DesktopListeningStats.formatDuration(artist.listenMs)}",
                        color = Color.White.copy(alpha = 0.68f),
                        fontSize = 12.sp,
                    )
                }
            }
        }
    }
}

@Composable
private fun StatsFilterChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .clip(CircleShape)
            .background(if (selected) Color.White else Color.White.copy(alpha = 0.10f))
            .border(0.75.dp, Color.White.copy(alpha = if (selected) 0.9f else 0.18f), CircleShape)
            .pointerHoverIcon(PointerIcon.Hand)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 5.dp),
    ) {
        Text(
            label,
            color = if (selected) Color(0xFF141418) else Color.White.copy(alpha = 0.86f),
            fontSize = 11.5.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
        )
    }
}

@Composable
private fun StatsHeroCard(
    title: String,
    value: String,
    subtitle: String,
    icon: ImageVector,
    accent: Color,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(18.dp))
            .background(Color.White.copy(alpha = 0.07f))
            .border(0.75.dp, Color.White.copy(alpha = 0.15f), RoundedCornerShape(18.dp))
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(title, color = Color.White.copy(alpha = 0.72f), fontSize = 12.sp, fontWeight = FontWeight.Medium)
            Box(
                modifier = Modifier
                    .size(28.dp)
                    .clip(CircleShape)
                    .background(accent.copy(alpha = 0.18f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(icon, contentDescription = null, tint = accent, modifier = Modifier.size(16.dp))
            }
        }
        Text(value, color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(subtitle, color = Color.White.copy(alpha = 0.58f), fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun StatsEmptyBox(message: String) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(Color.White.copy(alpha = 0.04f))
            .border(0.65.dp, Color.White.copy(alpha = 0.10f), RoundedCornerShape(14.dp))
            .padding(20.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(message, color = Color.White.copy(alpha = 0.58f), fontSize = 13.sp)
    }
}

/**
 * Non-interruptive floating Liquid-Glass AutoMix feedback toast.
 */
@Composable
fun AutoMixFeedbackToast(
    prompt: AutoMixFeedbackPrompt,
    onRate: (smooth: Boolean, disableFuturePrompts: Boolean) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var dontAskAgain by remember(prompt.seq) { mutableStateOf(false) }
    val rimBrush = remember {
        Brush.linearGradient(
            0.00f to Color.White.copy(alpha = 0.56f),
            0.16f to Color(0xFFA8E0FF).copy(alpha = 0.22f),
            0.50f to Color.White.copy(alpha = 0.05f),
            0.84f to Color(0xFFFFB8D0).copy(alpha = 0.18f),
            1.00f to Color.White.copy(alpha = 0.38f),
        )
    }

    Column(
        modifier = modifier
            .width(348.dp)
            .shadow(22.dp, RoundedCornerShape(20.dp), clip = false)
            .clip(RoundedCornerShape(20.dp))
            .background(Color(0xEB17171D))
            .border(0.75.dp, rimBrush, RoundedCornerShape(20.dp))
            .pointerInput(Unit) { detectTapGestures { } }
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(Icons.Rounded.GraphicEq, contentDescription = null, tint = AppleRed, modifier = Modifier.size(16.dp))
                Text(
                    uiText("AutoMix รอบนี้เป็นยังไงบ้าง?", "How was this AutoMix?"),
                    color = Color.White,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
            IconButton(
                onClick = onDismiss,
                modifier = Modifier.size(24.dp).pcHoverHighlight(CircleShape),
            ) {
                Icon(Icons.Rounded.Close, contentDescription = "Dismiss", tint = Color.White.copy(alpha = 0.72f), modifier = Modifier.size(15.dp))
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                "${prompt.fromTitle} → ${prompt.toTitle}",
                color = Color.White.copy(alpha = 0.90f),
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                val bpmInfo = if (prompt.bpmA > 0.0 && prompt.bpmB > 0.0) {
                    " · ΔBPM ${"%.1f".format(prompt.bpmDiff)}"
                } else {
                    ""
                }
                Text(
                    "${prompt.djMode.uppercase()} · ${prompt.style} · Crossfade ${"%.1f".format(prompt.crossfadeSec)}s$bpmInfo",
                    color = Color.White.copy(alpha = 0.72f),
                    fontSize = 10.5.sp,
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.10f))
                        .padding(horizontal = 8.dp, vertical = 2.dp),
                )
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(12.dp))
                    .background(Color(0x2E34D399))
                    .border(0.75.dp, Color(0x6634D399), RoundedCornerShape(12.dp))
                    .pointerHoverIcon(PointerIcon.Hand)
                    .clickable { onRate(true, dontAskAgain) }
                    .padding(vertical = 8.dp),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(uiText("👍 เนียนมาก", "👍 Smooth"), color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            }
            Row(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(12.dp))
                    .background(Color(0x2EF87171))
                    .border(0.75.dp, Color(0x66F87171), RoundedCornerShape(12.dp))
                    .pointerHoverIcon(PointerIcon.Hand)
                    .clickable { onRate(false, dontAskAgain) }
                    .padding(vertical = 8.dp),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(uiText("👎 สะดุด", "👎 Clashing"), color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            }
        }

        HorizontalDivider(color = Color.White.copy(alpha = 0.10f))

        Row(
            modifier = Modifier
                .clip(RoundedCornerShape(8.dp))
                .pointerHoverIcon(PointerIcon.Hand)
                .clickable { dontAskAgain = !dontAskAgain }
                .padding(vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(
                imageVector = if (dontAskAgain) Icons.Rounded.CheckBox else Icons.Rounded.CheckBoxOutlineBlank,
                contentDescription = null,
                tint = if (dontAskAgain) AppleRed else Color.White.copy(alpha = 0.6f),
                modifier = Modifier.size(15.dp),
            )
            Text(
                uiText("ไม่ต้องถามอีก (ปิดแจ้งเตือน AutoMix)", "Don't ask again (mute AutoMix prompts)"),
                color = Color.White.copy(alpha = 0.65f),
                fontSize = 11.sp,
            )
        }
    }
}

/**
 * Non-interruptive floating Liquid-Glass Online Update & Hot-Patch banner.
 */
@Composable
fun OnlineUpdateBanner(
    update: AppUpdateInfo,
    status: String?,
    downloading: Boolean,
    progress: Float,
    onInstall: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val rimBrush = remember {
        Brush.linearGradient(
            0.00f to Color.White.copy(alpha = 0.56f),
            0.16f to Color(0xFFA8E0FF).copy(alpha = 0.24f),
            0.50f to Color.White.copy(alpha = 0.05f),
            0.84f to Color(0xFFFFB8D0).copy(alpha = 0.18f),
            1.00f to Color.White.copy(alpha = 0.38f),
        )
    }

    Column(
        modifier = modifier
            .width(350.dp)
            .shadow(22.dp, RoundedCornerShape(20.dp), clip = false)
            .clip(RoundedCornerShape(20.dp))
            .background(Color(0xEB17171D))
            .border(0.75.dp, rimBrush, RoundedCornerShape(20.dp))
            .pointerInput(Unit) { detectTapGestures { } }
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(9.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(Icons.Rounded.SystemUpdateAlt, contentDescription = null, tint = AppleRed, modifier = Modifier.size(16.dp))
                Text(
                    uiText("มีอัปเดต Lyrisp ใหม่", "Lyrisp Update Available"),
                    color = Color.White,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
            IconButton(
                onClick = onDismiss,
                modifier = Modifier.size(24.dp).pcHoverHighlight(CircleShape),
            ) {
                Icon(Icons.Rounded.Close, contentDescription = "Dismiss", tint = Color.White.copy(alpha = 0.72f), modifier = Modifier.size(15.dp))
            }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                "v${update.appVersion}",
                color = Color.White,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier
                    .clip(CircleShape)
                    .background(AppleRed.copy(alpha = 0.28f))
                    .padding(horizontal = 8.dp, vertical = 2.dp),
            )
            if (update.patchVersion.isNotBlank()) {
                Text(
                    update.patchVersion,
                    color = Color.White.copy(alpha = 0.78f),
                    fontSize = 10.5.sp,
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.10f))
                        .padding(horizontal = 8.dp, vertical = 2.dp),
                )
            }
            if (update.mandatory) {
                Text(
                    "Required",
                    color = Color(0xFFFBBF24),
                    fontSize = 10.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(Color(0x28FBBF24))
                        .padding(horizontal = 8.dp, vertical = 2.dp),
                )
            }
        }

        if (update.releaseNotes.isNotBlank()) {
            Text(
                update.releaseNotes,
                color = Color.White.copy(alpha = 0.80f),
                fontSize = 12.sp,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
        }

        if (!status.isNullOrBlank()) {
            Text(
                status,
                color = Color.White.copy(alpha = 0.68f),
                fontSize = 11.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }

        if (downloading) {
            LinearProgressIndicator(
                progress = { progress.coerceIn(0f, 1f) },
                modifier = Modifier.fillMaxWidth().height(4.dp).clip(CircleShape),
                color = AppleRed,
                trackColor = Color.White.copy(alpha = 0.14f),
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End,
        ) {
            Box(
                modifier = Modifier
                    .clip(CircleShape)
                    .background(if (downloading) Color.White.copy(alpha = 0.16f) else AppleRed)
                    .pointerHoverIcon(PointerIcon.Hand)
                    .clickable(enabled = !downloading, onClick = onInstall)
                    .padding(horizontal = 14.dp, vertical = 7.dp),
            ) {
                Text(
                    if (downloading) uiText("กำลังอัปเดต...", "Updating...") else uiText("อัปเดตทันที", "Update Now"),
                    color = Color.White,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
    }
}

/**
 * Full-screen non-dismissible Liquid-Glass lock modal for mandatory updates (`minSupportedVersion`).
 */
@Composable
fun MandatoryUpdateGate(
    update: AppUpdateInfo,
    status: String?,
    downloading: Boolean,
    progress: Float,
    onInstall: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val rimBrush = remember {
        Brush.linearGradient(
            0.00f to Color.White.copy(alpha = 0.62f),
            0.18f to Color(0xFFA8E0FF).copy(alpha = 0.28f),
            0.50f to Color.White.copy(alpha = 0.06f),
            0.82f to Color(0xFFFFB8D0).copy(alpha = 0.22f),
            1.00f to Color.White.copy(alpha = 0.42f),
        )
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color(0xE007070B))
            .pointerInput(Unit) { detectTapGestures { } },
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 430.dp)
                .fillMaxWidth(0.90f)
                .shadow(28.dp, RoundedCornerShape(26.dp), clip = false)
                .clip(RoundedCornerShape(26.dp))
                .background(Color(0xF017171E))
                .border(0.85.dp, rimBrush, RoundedCornerShape(26.dp))
                .padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(
                modifier = Modifier
                    .size(52.dp)
                    .clip(CircleShape)
                    .background(AppleRed.copy(alpha = 0.20f))
                    .border(0.75.dp, AppleRed.copy(alpha = 0.45f), CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Rounded.SystemUpdateAlt, contentDescription = null, tint = AppleRed, modifier = Modifier.size(26.dp))
            }

            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    uiText("จำเป็นต้องอัปเดตเวอร์ชัน", "Required Update"),
                    color = Color.White,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    "v$APP_VERSION → v${update.appVersion} (min: v${update.minSupportedVersion})",
                    color = Color.White.copy(alpha = 0.72f),
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.Medium,
                )
            }

            if (update.releaseNotes.isNotBlank()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(Color.White.copy(alpha = 0.06f))
                        .border(0.65.dp, Color.White.copy(alpha = 0.12f), RoundedCornerShape(14.dp))
                        .padding(12.dp),
                ) {
                    Text(
                        update.releaseNotes,
                        color = Color.White.copy(alpha = 0.86f),
                        fontSize = 12.5.sp,
                        lineHeight = 18.sp,
                    )
                }
            }

            if (!status.isNullOrBlank()) {
                Text(
                    status,
                    color = Color.White.copy(alpha = 0.72f),
                    fontSize = 11.5.sp,
                )
            }

            if (downloading) {
                LinearProgressIndicator(
                    progress = { progress.coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth().height(5.dp).clip(CircleShape),
                    color = AppleRed,
                    trackColor = Color.White.copy(alpha = 0.14f),
                )
            }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(if (downloading) Color.White.copy(alpha = 0.16f) else AppleRed)
                    .pointerHoverIcon(PointerIcon.Hand)
                    .clickable(enabled = !downloading, onClick = onInstall)
                    .padding(vertical = 12.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    if (downloading) uiText("กำลังอัปเดต...", "Updating...") else uiText("อัปเดตทันที (Update Now)", "Update Now"),
                    color = Color.White,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
        }
    }
}
