package com.music.zenith.desktoporiginal

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.PlaylistAdd
import androidx.compose.material.icons.automirrored.rounded.PlaylistPlay
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.zIndex
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.music.zenith.data.SongInfo
import com.music.zenith.data.compactCount
import com.music.zenith.data.model.Song
import dev.chrisbanes.haze.HazeState

/**
 * Floating Mini Quick Search Popover for Karaoke & Lyrics Mode:
 * Lets the user search and tap "Play Next" or "Add to Queue" without closing Lyrics / Karaoke.
 */
@Composable
fun MiniQuickSearchPopover(
    session: ZenithSessionState,
    haze: HazeState,
    onSearch: (String) -> Unit,
    onPlayNext: (Song) -> Unit,
    onAddToQueue: (Song) -> Unit,
) {
    FrostedPopover(haze, width = 440.dp) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .height(470.dp)
                .pointerInput(Unit) { detectTapGestures { } },
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(Icons.Rounded.Search, contentDescription = null, tint = AppleRed, modifier = Modifier.size(18.dp))
                    Column {
                        Text("Quick Search", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                        Text("ค้นหาและต่อคิวร้องต่อได้ทันที", color = Color.White.copy(alpha = 0.6f), fontSize = 11.sp)
                    }
                }
                IconButton(
                    onClick = { session.closeOverlays() },
                    modifier = Modifier.size(30.dp).pcHoverHighlight(CircleShape),
                ) {
                    Icon(Icons.Rounded.Close, contentDescription = "Close", tint = Color.White, modifier = Modifier.size(18.dp))
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OutlinedTextField(
                    value = session.miniSearchQuery,
                    onValueChange = { session.miniSearchQuery = it },
                    placeholder = { Text("ค้นหาเพลงหรือศิลปิน...", color = Color(0xFFB0B0B8), fontSize = 12.sp) },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { onSearch(session.miniSearchQuery) }),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .onFocusChanged { session.isTextInputFocused = it.isFocused },
                    textStyle = LocalTextStyle.current.copy(fontSize = 13.sp, color = Color.White),
                )
                Button(
                    onClick = { onSearch(session.miniSearchQuery) },
                    colors = ButtonDefaults.buttonColors(containerColor = AppleRed),
                    shape = RoundedCornerShape(10.dp),
                    contentPadding = PaddingValues(horizontal = 12.dp),
                    modifier = Modifier.height(46.dp),
                ) {
                    Icon(Icons.Rounded.Search, contentDescription = "Search", tint = Color.White, modifier = Modifier.size(18.dp))
                }
            }

            HorizontalDivider(color = Color.White.copy(alpha = 0.14f))

            when {
                session.miniSearching -> {
                    Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(color = AppleRed, strokeWidth = 2.dp, modifier = Modifier.size(28.dp))
                    }
                }
                session.miniSearchResults.isEmpty() -> {
                    Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                        Text(
                            if (session.miniSearchQuery.isBlank()) "พิมพ์ชื่อเพลงแล้วกด Enter เพื่อต่อคิวทันที"
                            else "ไม่พบผลลัพธ์สำหรับ \"${session.miniSearchQuery}\"",
                            color = Color.White.copy(alpha = 0.55f),
                            fontSize = 12.sp,
                        )
                    }
                }
                else -> {
                    LazyColumn(
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        itemsIndexed(session.miniSearchResults) { _, song ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .pcHoverHighlight(RoundedCornerShape(10.dp), Color.White.copy(alpha = 0.08f))
                                    .background(Color.White.copy(alpha = 0.05f), RoundedCornerShape(10.dp))
                                    .padding(horizontal = 8.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                AsyncImage(
                                    model = hiResArt(song.thumbnailUrl),
                                    contentDescription = null,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.size(40.dp).clip(RoundedCornerShape(7.dp)),
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(song.title, color = Color.White, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(song.artist, color = Color.White.copy(alpha = 0.62f), fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                                // Play Next quick button
                                Box(
                                    modifier = Modifier
                                        .clip(CircleShape)
                                        .background(AppleRed.copy(alpha = 0.85f))
                                        .pointerHoverIcon(PointerIcon.Hand)
                                        .clickable {
                                            onPlayNext(song)
                                            session.closeOverlays()
                                        }
                                        .padding(horizontal = 9.dp, vertical = 4.dp),
                                ) {
                                    Text("ถัดไป", color = Color.White, fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold)
                                }
                                // Add to Queue quick button
                                IconButton(
                                    onClick = {
                                        onAddToQueue(song)
                                        session.closeOverlays()
                                    },
                                    modifier = Modifier.size(28.dp).pcHoverHighlight(CircleShape),
                                ) {
                                    Icon(Icons.AutoMirrored.Rounded.PlaylistAdd, contentDescription = "Add to Queue", tint = Color.White, modifier = Modifier.size(16.dp))
                                }
                                // Three-dot context menu button
                                IconButton(
                                    onClick = { session.openSongMenu(song) },
                                    modifier = Modifier.size(28.dp).pcHoverHighlight(CircleShape),
                                ) {
                                    Icon(Icons.Rounded.MoreHoriz, contentDescription = "More Options", tint = Color.White, modifier = Modifier.size(16.dp))
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * Apple Music Style Three-Dot Song Context Menu (`ActiveOverlay.SONG_MENU`):
 * Replaces old Queue-Add button across Search, Queue Drawer, NowPlaying Queue, and Home long-press.
 */
@Composable
fun SongContextMenuPopover(
    session: ZenithSessionState,
    haze: HazeState,
    onPlayNext: (Song) -> Unit,
    onPlayLater: (Song) -> Unit,
    onGoToAlbum: (Song) -> Unit,
    onGoToArtist: (Song) -> Unit,
) {
    val song = session.songMenuTarget ?: return
    val isFav = song.videoId in session.favoriteIds

    FrostedPopover(haze, width = 300.dp) {
        // Header preview of selected song
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .pointerInput(Unit) { detectTapGestures { } }
                .padding(bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            AsyncImage(
                model = hiResArt(song.thumbnailUrl),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.size(44.dp).clip(RoundedCornerShape(8.dp)),
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(song.title, color = Color.White, fontSize = 13.5.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(song.artist, color = Color.White.copy(alpha = 0.65f), fontSize = 11.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            IconButton(
                onClick = { session.closeOverlays() },
                modifier = Modifier.size(28.dp).pcHoverHighlight(CircleShape),
            ) {
                Icon(Icons.Rounded.Close, contentDescription = "Close", tint = Color.White.copy(alpha = 0.8f), modifier = Modifier.size(16.dp))
            }
        }

        HorizontalDivider(color = Color.White.copy(alpha = 0.14f), modifier = Modifier.padding(bottom = 4.dp))

        PopoverRow(Icons.AutoMirrored.Rounded.PlaylistPlay, "เล่นถัดไป (Play Next)") {
            onPlayNext(song)
            session.closeOverlays()
        }
        PopoverRow(Icons.AutoMirrored.Rounded.PlaylistAdd, "เล่นท้ายคิว (Play Later)") {
            onPlayLater(song)
            session.closeOverlays()
        }
        PopoverRow(Icons.Rounded.LibraryAdd, "เพิ่มไปยังเพลย์ลิสต์...") {
            session.closeOverlays()
            session.playlistDialogSong = song
        }
        PopoverRow(
            if (isFav) Icons.Rounded.Star else Icons.Rounded.StarBorder,
            if (isFav) "นำออกจากรายการโปรด (Unfavorite)" else "เพิ่มเข้ารายการโปรด (Favorite)",
        ) {
            session.favoriteIds = if (isFav) session.favoriteIds - song.videoId else session.favoriteIds + song.videoId
            session.closeOverlays()
        }

        HorizontalDivider(color = Color.White.copy(alpha = 0.14f), modifier = Modifier.padding(vertical = 4.dp))

        PopoverRow(Icons.Rounded.Album, "ไปที่อัลบั้ม (Go to Album)") {
            session.closeOverlays()
            session.playerOpen = false
            session.karaokeMode = false
            onGoToAlbum(song)
        }
        PopoverRow(Icons.Rounded.Person, "ไปที่ศิลปิน (Go to Artist)") {
            session.closeOverlays()
            session.playerOpen = false
            session.karaokeMode = false
            onGoToArtist(song)
        }
        PopoverRow(Icons.Rounded.Info, "ข้อมูลเพลง (Song Info)") {
            session.closeOverlays()
            session.songInfoTarget = song
        }
    }
}

@Composable
fun AddToPlaylistModalDialog(
    session: ZenithSessionState,
    song: Song,
    onDismiss: () -> Unit,
) {
    var newName by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Color(0xF21C1C24),
        title = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Icons.Rounded.LibraryAdd, contentDescription = null, tint = AppleRed)
                Text("เพิ่มไปยังเพลย์ลิสต์", color = Color.White, fontWeight = FontWeight.Bold)
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("${song.title} — ${song.artist}", color = Color.White.copy(alpha = 0.72f), fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    session.userPlaylists.keys.toList().forEach { name ->
                        val tracks = session.userPlaylists[name].orEmpty()
                        val alreadyIn = tracks.any { it.videoId == song.videoId }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(Color.White.copy(alpha = if (alreadyIn) 0.14f else 0.06f))
                                .border(0.75.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(10.dp))
                                .pointerHoverIcon(PointerIcon.Hand)
                                .clickable {
                                    if (!alreadyIn) {
                                        val list = session.userPlaylists[name]?.toMutableList() ?: mutableListOf()
                                        list.add(song)
                                        session.userPlaylists[name] = list
                                    }
                                    onDismiss()
                                }
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(name, color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                            Text(
                                if (alreadyIn) "เพิ่มแล้ว ✓" else "${tracks.size} เพลง",
                                color = if (alreadyIn) AppleRed else Color.White.copy(alpha = 0.55f),
                                fontSize = 11.5.sp,
                            )
                        }
                    }
                }
                HorizontalDivider(color = Color.White.copy(alpha = 0.12f))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = newName,
                        onValueChange = { newName = it },
                        placeholder = { Text("ชื่อเพลย์ลิสต์ใหม่...", fontSize = 12.sp) },
                        singleLine = true,
                        modifier = Modifier.weight(1f).onFocusChanged { session.isTextInputFocused = it.isFocused },
                    )
                    OutlinedButton(
                        onClick = {
                            val trimmed = newName.trim()
                            if (trimmed.isNotEmpty()) {
                                val list = session.userPlaylists[trimmed]?.toMutableList() ?: mutableListOf()
                                if (list.none { it.videoId == song.videoId }) list.add(song)
                                session.userPlaylists[trimmed] = list
                                onDismiss()
                            }
                        },
                        border = BorderStroke(1.dp, AppleRed),
                    ) {
                        Text("สร้าง", color = Color.White, fontSize = 12.sp)
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("ปิด", color = Color.White) } },
    )
}

@Composable
fun SongInfoModalDialog(
    session: ZenithSessionState,
    song: Song,
    onDismiss: () -> Unit,
) {
    val qItem = session.queue.firstOrNull { it.song.videoId == song.videoId }
    var ytInfo by remember(song.videoId) { mutableStateOf<SongInfo?>(null) }
    var loadingInfo by remember(song.videoId) { mutableStateOf(true) }
    LaunchedEffect(song.videoId) {
        loadingInfo = true
        ytInfo = SongInfoCache.getOrLoad(song)
        loadingInfo = false
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Color(0xF21C1C24),
        title = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Icons.Rounded.Info, contentDescription = null, tint = AppleRed)
                Text(uiText("ข้อมูลเพลง (Song Info)", "Song Info"), color = Color.White, fontWeight = FontWeight.Bold)
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    AsyncImage(
                        model = hiResArt(song.thumbnailUrl),
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.size(60.dp).clip(RoundedCornerShape(10.dp)),
                    )
                    Column {
                        Text(song.title, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                        Text(song.artist, color = Color.White.copy(alpha = 0.72f), fontSize = 13.sp)
                    }
                }
                HorizontalDivider(color = Color.White.copy(alpha = 0.14f))
                if (loadingInfo) {
                    Text(uiText("กำลังเช็คยอดวิว YouTube...", "Loading YouTube view count..."), color = Color(0xFFAEAEB2), fontSize = 12.sp)
                } else {
                    ytInfo?.views?.let { rawViews ->
                        val formattedFull = rawViews.toLongOrNull()?.let { "%,d".format(it) } ?: rawViews
                        Text(
                            "${uiText("ยอดวิว YouTube", "YouTube Views")}: ${compactCount(rawViews)} ($formattedFull)",
                            color = Color(0xFF34D399),
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 12.5.sp,
                        )
                    }
                    ytInfo?.likes?.let { rawLikes ->
                        Text(
                            "${uiText("ยอดถูกใจ", "Likes")}: ${compactCount(rawLikes)}",
                            color = Color.White.copy(alpha = 0.85f),
                            fontSize = 12.sp,
                        )
                    }
                    ytInfo?.album?.takeIf { it.isNotBlank() }?.let { alb ->
                        val yr = ytInfo?.releaseYear?.takeIf { it.isNotBlank() }?.let { " ($it)" } ?: ""
                        Text("${uiText("อัลบั้ม", "Album")}: $alb$yr", color = Color.White.copy(alpha = 0.80f), fontSize = 12.sp)
                    }
                }
                Text("Track ID: ${song.videoId}", color = Color.White.copy(alpha = 0.75f), fontSize = 12.sp)
                Text("Favorite: ${if (song.videoId in session.favoriteIds) "Yes ★" else "No"}", color = Color.White.copy(alpha = 0.75f), fontSize = 12.sp)
                qItem?.bpm?.let {
                    Text("Tempo: ${"%.1f".format(it)} BPM", color = Color.White.copy(alpha = 0.75f), fontSize = 12.sp)
                }
                Text(
                    "Stem Engine: ${if (qItem?.stemsReady == true) "4-Stem Ready (Demucs v4)" else if (qItem?.playable == true) "Stream Cached" else "On-Demand Stream"}",
                    color = Color.White.copy(alpha = 0.75f),
                    fontSize = 12.sp,
                )
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Done", color = Color.White) } },
    )
}

/**
 * Shared Queue Row supporting:
 * - Click to play ANY track (including History items above currentIndex)
 * - Mouse Drag-and-Drop reordering via handle + quick Up/Down buttons
 * - Apple Music three-dot context menu
 */
@Composable
fun ReorderableQueueRow(
    item: QueueItem,
    index: Int,
    currentIndex: Int,
    queueSize: Int,
    artSize: Dp = 40.dp,
    showStemsTag: Boolean = false,
    onPlayIdx: (Int) -> Unit,
    onMove: (Int, Int) -> Unit,
    onMoreClick: () -> Unit,
) {
    val isCur = index == currentIndex
    val idxState by rememberUpdatedState(index)
    val sizeState by rememberUpdatedState(queueSize)
    val density = LocalDensity.current.density
    var dragDy by remember(item.id) { mutableFloatStateOf(0f) }
    var isDragging by remember(item.id) { mutableStateOf(false) }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .zIndex(if (isDragging) 3f else 0f)
            .graphicsLayer {
                translationY = if (isDragging) dragDy else 0f
                scaleX = if (isDragging) 1.02f else 1f
                scaleY = if (isDragging) 1.02f else 1f
            }
            .pcHoverHighlight(RoundedCornerShape(12.dp), Color.White.copy(alpha = 0.08f))
            .background(
                when {
                    isDragging -> Color.White.copy(alpha = 0.22f)
                    isCur -> Color.White.copy(alpha = 0.14f)
                    else -> Color.Transparent
                },
                RoundedCornerShape(12.dp),
            )
            .clickable { onPlayIdx(idxState) }
            .padding(horizontal = 8.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(
            Icons.Rounded.DragHandle,
            contentDescription = "Drag to Reorder",
            tint = Color.White.copy(alpha = if (isDragging) 0.92f else 0.38f),
            modifier = Modifier
                .size(18.dp)
                .pointerHoverIcon(PointerIcon.Hand)
                .pointerInput(item.id) {
                    detectVerticalDragGestures(
                        onDragStart = {
                            isDragging = true
                            dragDy = 0f
                        },
                        onDragEnd = {
                            isDragging = false
                            dragDy = 0f
                        },
                        onDragCancel = {
                            isDragging = false
                            dragDy = 0f
                        },
                        onVerticalDrag = { change, delta ->
                            change.consume()
                            dragDy += delta
                            val stepPx = (artSize.value + 16f) * density
                            if (dragDy >= stepPx && idxState + 1 < sizeState) {
                                onMove(idxState, idxState + 1)
                                dragDy -= stepPx
                            } else if (dragDy <= -stepPx && idxState > 0) {
                                onMove(idxState, idxState - 1)
                                dragDy += stepPx
                            }
                        },
                    )
                },
        )
        AsyncImage(
            model = hiResArt(item.song.thumbnailUrl),
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.size(artSize).clip(RoundedCornerShape(7.dp)),
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                item.song.title,
                color = if (isCur) AppleRed else Color.White,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                buildString {
                    append(item.song.artist)
                    item.bpm?.let { append(" · ${"%.0f".format(it)} BPM") }
                    if (showStemsTag && item.stemsReady) append(" · 4-Stem")
                    if (index < currentIndex) append(" · History")
                },
                color = Color.White.copy(alpha = 0.6f),
                fontSize = 11.5.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (index > 0) {
            IconButton(
                onClick = { onMove(idxState, idxState - 1) },
                modifier = Modifier.size(24.dp).pcHoverHighlight(CircleShape),
            ) {
                Icon(Icons.Rounded.KeyboardArrowUp, contentDescription = "Move Up", tint = Color.White.copy(alpha = 0.72f), modifier = Modifier.size(16.dp))
            }
        }
        if (index < queueSize - 1) {
            IconButton(
                onClick = { onMove(idxState, idxState + 1) },
                modifier = Modifier.size(24.dp).pcHoverHighlight(CircleShape),
            ) {
                Icon(Icons.Rounded.KeyboardArrowDown, contentDescription = "Move Down", tint = Color.White.copy(alpha = 0.72f), modifier = Modifier.size(16.dp))
            }
        }
        IconButton(
            onClick = onMoreClick,
            modifier = Modifier.size(26.dp).pcHoverHighlight(CircleShape),
        ) {
            Icon(Icons.Rounded.MoreHoriz, contentDescription = "More Options", tint = Color.White.copy(alpha = 0.82f), modifier = Modifier.size(16.dp))
        }
    }
}
