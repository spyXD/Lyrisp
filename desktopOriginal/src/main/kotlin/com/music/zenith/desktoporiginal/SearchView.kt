package com.music.zenith.desktoporiginal

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ChevronLeft
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.NorthWest
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.onPointerEvent
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import kotlinx.coroutines.launch
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import coil3.compose.AsyncImage
import com.music.zenith.data.model.Song
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.hazeSource

private data class BrowseGenre(
    val titleTh: String,
    val titleEn: String,
    val query: String,
    val colorStart: Color,
    val colorEnd: Color,
)

private val BROWSE_GENRES = listOf(
    BrowseGenre("วิทยุ · Hits Radio", "Radio · Hits Radio", "Top Hits Radio", Color(0xFFFF0A46), Color(0xFFB4002E)),
    BrowseGenre("K-Pop", "K-Pop", "K-Pop Hits", Color(0xFFE94B8B), Color(0xFF9C1D54)),
    BrowseGenre("อัลเทอร์เนทีฟ", "Alternative", "Alternative Indie", Color(0xFFC5BD00), Color(0xFF7D7800)),
    BrowseGenre("เพลงไทย", "Thai Music", "เพลงไทย ยอดนิยม", Color(0xFF7442CC), Color(0xFF4B2596)),
    BrowseGenre("ป๊อป", "Pop", "Pop Hits", Color(0xFFDF5C92), Color(0xFF9D2F5E)),
    BrowseGenre("T-Pop", "T-Pop", "T-Pop Thailand", Color(0xFFE8669E), Color(0xFFB52B67)),
    BrowseGenre("ฮิปฮอป/แร็พ", "Hip-Hop / Rap", "Hip Hop Rap", Color(0xFF3E63DD), Color(0xFF233A99)),
    BrowseGenre("ร็อค", "Rock", "Rock Classics", Color(0xFFE65124), Color(0xFF9E2C0B)),
    BrowseGenre("R&B / โซล", "R&B / Soul", "R&B Soul", Color(0xFF8C5CE8), Color(0xFF5328A8)),
    BrowseGenre("คันทรี / โฟล์ค", "Country / Folk", "Country Acoustic", Color(0xFFD68616), Color(0xFF8C5104)),
    BrowseGenre("อิเล็กทรอนิกส์", "Electronic", "Electronic Dance EDM", Color(0xFF1F93D1), Color(0xFF0E5C8A)),
    BrowseGenre("ชาร์ตฮิต", "Top Charts", "Top 100 Global Charts", Color(0xFF6B8E23), Color(0xFF3F5710)),
)

@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
fun SearchView(
    session: ZenithSessionState,
    onSearch: (String) -> Unit,
    onPlaySong: (Song) -> Unit,
) {
    val topPad by animateDpAsState(
        targetValue = if (session.sidebarOpen) 42.dp else 68.dp,
        animationSpec = tween(durationMillis = 280, easing = CubicBezierEasing(0.22f, 1f, 0.36f, 1f)),
    )
    var highlightedIdx by remember(session.searchSuggestions) { mutableStateOf(-1) }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val availW = maxWidth
        val horizPad = com.music.zenith.ui.components.pageGutter(availW).coerceIn(18.dp, 36.dp)
        val headerSize = if (availW >= 1200.dp) 34.sp else if (availW >= 800.dp) 30.sp else 26.sp
        val sectionTitleSize = if (availW >= 1100.dp) 21.sp else 18.sp
        val recentCols = when {
            availW < 640.dp -> 1.45f
            availW < 960.dp -> 2.35f
            availW < 1360.dp -> 3.15f
            else -> 3.65f
        }
        val recentGap = if (availW >= 960.dp) 16.dp else 12.dp
        val recentCardW = (((availW - horizPad * 2) - recentGap * (recentCols - 1f)) / recentCols).coerceIn(220.dp, 360.dp)
        val categoryCols = when {
            availW < 580.dp -> 2
            availW < 940.dp -> 3
            else -> 4
        }
        val categoryGap = if (availW >= 1000.dp) 18.dp else 14.dp
        val categoryTitleSize = if (availW >= 1200.dp) 19.sp else if (availW >= 860.dp) 17.sp else 15.sp

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(start = horizPad, end = horizPad, top = topPad),
    ) {
        // Non-clipping Frosted BasicTextField Search Capsule (Bug_searchInputTextClipped fix)
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text(uiText("ค้นหา", "Search"), color = Color.White, fontSize = headerSize, fontWeight = FontWeight.Bold)

            Row(
                modifier = Modifier
                    .weight(1f)
                    .height(50.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(Color(0x881A1A22))
                    .border(
                        width = 1.dp,
                        color = if (session.isTextInputFocused) Color.White.copy(alpha = 0.42f) else Color.White.copy(alpha = 0.16f),
                        shape = RoundedCornerShape(14.dp),
                    )
                    .padding(horizontal = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Icon(Icons.Rounded.Search, contentDescription = null, tint = Color(0xFF9E9EA6), modifier = Modifier.size(20.dp))

                Box(
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    if (session.query.isEmpty()) {
                        Text(
                            text = uiText("ศิลปิน เพลง เนื้อเพลง และอื่นๆ", "Artists, Songs, Lyrics & More"),
                            color = Color(0xFF9E9EA6),
                            fontSize = 15.sp,
                            lineHeight = 22.sp,
                            maxLines = 1,
                        )
                    }
                    BasicTextField(
                        value = session.query,
                        onValueChange = {
                            session.query = it
                            session.searchDropdownOpen = it.isNotBlank()
                            highlightedIdx = -1
                        },
                        singleLine = true,
                        cursorBrush = SolidColor(AppleRed),
                        textStyle = TextStyle(
                            color = Color.White,
                            fontSize = 15.sp,
                            lineHeight = 22.sp,
                            fontWeight = FontWeight.Normal,
                        ),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(onSearch = {
                            val chosen = session.searchSuggestions.getOrNull(highlightedIdx) ?: session.query
                            session.searchDropdownOpen = false
                            onSearch(chosen)
                        }),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 4.dp)
                            .onFocusChanged {
                                session.isTextInputFocused = it.isFocused
                                // Keep suggestions open on blur so clicking a suggestion row or Fill icon never races focus-loss dismissal.
                                if (it.isFocused && session.query.isNotBlank()) session.searchDropdownOpen = true
                            }
                            .onPreviewKeyEvent { ev ->
                                if (ev.type != KeyEventType.KeyDown || !session.searchDropdownOpen) return@onPreviewKeyEvent false
                                val count = session.searchSuggestions.size
                                when (ev.key) {
                                    Key.DirectionDown -> if (count > 0) {
                                        highlightedIdx = (highlightedIdx + 1).coerceAtMost(count - 1)
                                        true
                                    } else false
                                    Key.DirectionUp -> if (count > 0) {
                                        highlightedIdx = (highlightedIdx - 1).coerceAtLeast(-1)
                                        true
                                    } else false
                                    Key.Enter, Key.NumPadEnter -> {
                                        val chosen = session.searchSuggestions.getOrNull(highlightedIdx) ?: session.query
                                        session.searchDropdownOpen = false
                                        onSearch(chosen)
                                        true
                                    }
                                    Key.Escape -> {
                                        session.searchDropdownOpen = false
                                        true
                                    }
                                    else -> false
                                }
                            },
                    )
                }

                if (session.query.isNotEmpty()) {
                    IconButton(
                        onClick = {
                            session.query = ""
                            session.searchResults = emptyList()
                            session.searchSuggestions = emptyList()
                            session.searchDropdownOpen = false
                        },
                        modifier = Modifier.size(26.dp).pcHoverHighlight(CircleShape),
                    ) {
                        Icon(Icons.Rounded.Close, contentDescription = uiText("ล้าง", "Clear"), tint = Color(0xFFAEAEB2), modifier = Modifier.size(16.dp))
                    }
                }
            }

            Button(
                onClick = {
                    session.searchDropdownOpen = false
                    onSearch(session.query)
                },
                colors = ButtonDefaults.buttonColors(containerColor = AppleRed),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.height(50.dp),
            ) {
                Text(uiText("ค้นหา", "Search"), color = Color.White, fontWeight = FontWeight.SemiBold)
            }
        }

        // Outer Box holds results (inside searchResultsHaze) and Suggestions Dropdown (OUTSIDE searchResultsHaze so Haze genuinely blurs list behind dropdown!)
        val searchResultsHaze = remember { HazeState() }
        Box(modifier = Modifier.weight(1f).fillMaxWidth().padding(top = 12.dp)) {
            Box(modifier = Modifier.fillMaxSize().hazeSource(searchResultsHaze)) {
            when {
                session.searching -> {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(color = AppleRed)
                    }
                }
                session.searchResults.isNotEmpty() -> {
                    LazyColumn(
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        contentPadding = PaddingValues(bottom = 104.dp),
                    ) {
                        itemsIndexed(session.searchResults) { _, song ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .pcHoverHighlight(RoundedCornerShape(12.dp), Color.White.copy(alpha = 0.08f))
                                    .background(Color(0x551C1C22), RoundedCornerShape(12.dp))
                                    .clickable {
                                        session.searchDropdownOpen = false
                                        session.recordRecentSearch(song)
                                        onPlaySong(song)
                                    }
                                    .padding(10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                AsyncImage(
                                    model = hiResArt(song.thumbnailUrl),
                                    contentDescription = null,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.size(48.dp).clip(RoundedCornerShape(8.dp)),
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(song.title, color = Color.White, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(song.artist, color = Color(0xFFAEAEB2), fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                                IconButton(
                                    onClick = { session.openSongMenu(song) },
                                    modifier = Modifier.pcHoverHighlight(CircleShape),
                                ) {
                                    Icon(Icons.Rounded.MoreHoriz, contentDescription = uiText("ตัวเลือกเพิ่มเติม", "More Options"), tint = Color.White)
                                }
                            }
                        }
                    }
                }
                else -> {
                    // Apple Music Desktop Browse View: unified scrollable grid so Recently Searched + Browse Categories scroll together
                    LazyVerticalGrid(
                        columns = GridCells.Fixed(categoryCols),
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(bottom = 104.dp),
                        verticalArrangement = Arrangement.spacedBy(categoryGap),
                        horizontalArrangement = Arrangement.spacedBy(categoryGap),
                    ) {
                        if (session.recentSearches.isNotEmpty()) {
                            item(span = { androidx.compose.foundation.lazy.grid.GridItemSpan(maxLineSpan) }) {
                                Column(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(bottom = 8.dp)) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Text(uiText("รายการที่ค้นหาล่าสุด", "Recently Searched"), color = Color.White, fontSize = sectionTitleSize, fontWeight = FontWeight.Bold)
                                        Text(
                                            uiText("ล้างข้อมูล", "Clear"),
                                            color = Color(0xFF0A84FF),
                                            fontSize = 13.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(6.dp))
                                                .pointerHoverIcon(PointerIcon.Hand)
                                                .clickable { session.clearRecentSearches() }
                                                .padding(horizontal = 8.dp, vertical = 4.dp),
                                        )
                                    }
                                    val recentRowState = rememberLazyListState()
                                    val recentScope = rememberCoroutineScope()
                                    var recentHovered by remember { mutableStateOf(false) }
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .onPointerEvent(PointerEventType.Enter) { recentHovered = true }
                                            .onPointerEvent(PointerEventType.Exit) { recentHovered = false },
                                    ) {
                                        LazyRow(
                                            state = recentRowState,
                                            horizontalArrangement = Arrangement.spacedBy(recentGap),
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .onPointerEvent(PointerEventType.Scroll) { ev ->
                                                    val change = ev.changes.firstOrNull() ?: return@onPointerEvent
                                                    val dx = if (kotlin.math.abs(change.scrollDelta.x) > 0.01f) change.scrollDelta.x else change.scrollDelta.y
                                                    if (kotlin.math.abs(dx) > 0.01f) {
                                                        val canMove = if (dx > 0f) recentRowState.canScrollForward else recentRowState.canScrollBackward
                                                        if (canMove) {
                                                            change.consume()
                                                            recentScope.launch { recentRowState.animateScrollBy(dx * 420f) }
                                                        }
                                                    }
                                                }
                                                .pointerInput(recentRowState) {
                                                    detectHorizontalDragGestures { change, dragAmount ->
                                                        change.consume()
                                                        recentScope.launch { recentRowState.scrollBy(-dragAmount) }
                                                    }
                                                },
                                        ) {
                                        items(session.recentSearches) { song ->
                                            Row(
                                                modifier = Modifier
                                                    .width(recentCardW)
                                                    .clip(RoundedCornerShape(14.dp))
                                                    .background(Color(0x881A1A22))
                                                    .border(0.75.dp, Color.White.copy(alpha = 0.12f), RoundedCornerShape(14.dp))
                                                    .pcHoverHighlight(RoundedCornerShape(14.dp), Color.White.copy(alpha = 0.10f))
                                                    .clickable {
                                                        session.searchDropdownOpen = false
                                                        onPlaySong(song)
                                                    }
                                                    .padding(10.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                            ) {
                                                AsyncImage(
                                                    model = hiResArt(song.thumbnailUrl),
                                                    contentDescription = null,
                                                    contentScale = ContentScale.Crop,
                                                    modifier = Modifier.size(48.dp).clip(RoundedCornerShape(8.dp)),
                                                )
                                                Column(modifier = Modifier.weight(1f)) {
                                                    Text(song.title, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                                    Text("${uiText("เพลง", "Song")} · ${song.artist}", color = Color(0xFFAEAEB2), fontSize = 11.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                                }
                                                IconButton(
                                                    onClick = { session.openSongMenu(song) },
                                                    modifier = Modifier.size(28.dp).pcHoverHighlight(CircleShape),
                                                ) {
                                                    Icon(Icons.Rounded.MoreHoriz, contentDescription = uiText("เพิ่มเติม", "More"), tint = Color.White.copy(alpha = 0.8f), modifier = Modifier.size(16.dp))
                                                }
                                            }
                                        }
                                    }

                                    androidx.compose.animation.AnimatedVisibility(
                                        visible = recentHovered && recentRowState.canScrollBackward,
                                        enter = fadeIn(),
                                        exit = fadeOut(),
                                        modifier = Modifier.align(Alignment.CenterStart).padding(start = 6.dp),
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(34.dp)
                                                .clip(CircleShape)
                                                .background(Color(0xD8141418))
                                                .border(0.8.dp, Color.White.copy(alpha = 0.22f), CircleShape)
                                                .clickable { recentScope.launch { recentRowState.animateScrollBy(-480f) } },
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            Icon(Icons.Rounded.ChevronLeft, contentDescription = "Scroll Left", tint = Color.White, modifier = Modifier.size(20.dp))
                                        }
                                    }

                                    androidx.compose.animation.AnimatedVisibility(
                                        visible = recentHovered && recentRowState.canScrollForward,
                                        enter = fadeIn(),
                                        exit = fadeOut(),
                                        modifier = Modifier.align(Alignment.CenterEnd).padding(end = 6.dp),
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(34.dp)
                                                .clip(CircleShape)
                                                .background(Color(0xD8141418))
                                                .border(0.8.dp, Color.White.copy(alpha = 0.22f), CircleShape)
                                                .clickable { recentScope.launch { recentRowState.animateScrollBy(480f) } },
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            Icon(Icons.Rounded.ChevronRight, contentDescription = "Scroll Right", tint = Color.White, modifier = Modifier.size(20.dp))
                                        }
                                    }
                                    }
                                }
                            }
                        }

                        item(span = { androidx.compose.foundation.lazy.grid.GridItemSpan(maxLineSpan) }) {
                            Text(uiText("เลือกหาประเภท", "Browse Categories"), color = Color.White, fontSize = sectionTitleSize, fontWeight = FontWeight.Bold)
                        }

                        items(BROWSE_GENRES) { genre ->
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .aspectRatio(1.75f)
                                        .clip(RoundedCornerShape(16.dp))
                                        .background(Brush.linearGradient(listOf(genre.colorStart, genre.colorEnd)))
                                        .border(0.75.dp, Color.White.copy(alpha = 0.16f), RoundedCornerShape(16.dp))
                                        .pointerHoverIcon(PointerIcon.Hand)
                                        .clickable {
                                            session.query = genre.query
                                            session.searchDropdownOpen = false
                                            onSearch(genre.query)
                                        }
                                        .padding(16.dp),
                                ) {
                                    Icon(
                                        Icons.Rounded.MusicNote,
                                        contentDescription = null,
                                        tint = Color.White.copy(alpha = 0.18f),
                                        modifier = Modifier.size(64.dp).align(Alignment.TopEnd),
                                    )
                                    Text(
                                        uiText(genre.titleTh, genre.titleEn),
                                        color = Color.White,
                                        fontSize = categoryTitleSize,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.align(Alignment.BottomStart),
                                    )
                                }
                            }
                        }
                }
            }
            } // end searchResultsHaze source Box

            // Floating Search Autocomplete / Suggestions Dropdown (placed OUTSIDE searchResultsHaze -> genuine frosted blur!)
            androidx.compose.animation.AnimatedVisibility(
                visible = session.searchDropdownOpen && session.query.isNotBlank() && session.searchSuggestions.isNotEmpty(),
                modifier = Modifier
                    .zIndex(20f)
                    .align(Alignment.TopStart)
                    .padding(start = 112.dp, end = 98.dp),
                enter = liquidGlassDropEnter(),
                exit = liquidGlassDropExit(),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 330.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(Color(0xF6181822))
                        .border(1.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(16.dp))
                        .padding(vertical = 6.dp, horizontal = 6.dp),
                ) {
                    session.searchSuggestions.take(8).forEachIndexed { idx, suggestion ->
                        val isHi = idx == highlightedIdx
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .pcHoverHighlight(RoundedCornerShape(10.dp), Color.White.copy(alpha = 0.12f))
                                .background(if (isHi) Color.White.copy(alpha = 0.16f) else Color.Transparent, RoundedCornerShape(10.dp))
                                .clickable {
                                    session.query = suggestion
                                    session.searchDropdownOpen = false
                                    onSearch(suggestion)
                                }
                                .padding(horizontal = 12.dp, vertical = 9.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Icon(Icons.Rounded.Search, contentDescription = null, tint = Color.White.copy(alpha = 0.65f), modifier = Modifier.size(16.dp))
                            Text(
                                suggestion,
                                color = Color.White,
                                fontSize = 14.sp,
                                fontWeight = if (isHi) FontWeight.SemiBold else FontWeight.Normal,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            IconButton(
                                onClick = {
                                    session.query = suggestion
                                    highlightedIdx = -1
                                },
                                modifier = Modifier.size(24.dp).pcHoverHighlight(CircleShape),
                            ) {
                                Icon(Icons.Rounded.NorthWest, contentDescription = uiText("เติมคำค้นหา", "Fill Query"), tint = Color.White.copy(alpha = 0.52f), modifier = Modifier.size(14.dp))
                            }
                        }
                    }
                }
            }
        }
    }
    } // end BoxWithConstraints
}
