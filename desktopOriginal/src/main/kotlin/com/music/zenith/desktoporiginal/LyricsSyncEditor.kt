package com.music.zenith.desktoporiginal

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CloudSync
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Lyrics
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.music.zenith.data.lyrics.LyricLine
import com.music.zenith.data.lyrics.LyricWord
import com.music.zenith.data.model.Song
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.contentType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import java.awt.Toolkit
import java.awt.datatransfer.StringSelection
import java.io.File
import java.net.URI
import java.util.concurrent.ConcurrentHashMap

private val VIDEO_ID_PATTERN = Regex("^[A-Za-z0-9_-]{4,64}$")
private const val DEFAULT_LYRICS_API_URL = "https://lyrisp.vercel.app/api/lyrics"
private const val MAX_LINES_JSON_BYTES = 24_000
private val uploadedPlainDraftVideoIds = ConcurrentHashMap.newKeySet<String>()

/**
 * Shared state holder so [LyricsOverlayMenuPopup], [AppleWordSyncedLyricsView],
 * and [Main.kt] can open/close [LyricsSyncEditorDialog] cleanly without requiring
 * tight coupling.
 */
object LyricsSyncEditorController {
    var isOpen by mutableStateOf(false)
}

enum class SyncTapMode {
    LINE,
    WORD,
}

private data class EditableWordToken(
    val text: String,
    val startMs: Long? = null,
    val endMs: Long? = null,
)

private data class EditableSyncLine(
    val text: String,
    val timeMs: Long? = null,
    val words: List<EditableWordToken> = emptyList(),
)

private data class SyncEditorSnapshot(
    val lines: List<EditableSyncLine>,
    val activeLineIdx: Int,
    val activeWordIdx: Int,
)

fun formatLrcTimestamp(timeMs: Long): String {
    val clamped = timeMs.coerceAtLeast(0L)
    val minutes = clamped / 60_000L
    val seconds = (clamped % 60_000L) / 1_000L
    val hundredths = (clamped % 1_000L) / 10L
    return "[%02d:%02d.%02d]".format(minutes, seconds, hundredths)
}

private fun formatEnhancedWordTag(timeMs: Long): String {
    val clamped = timeMs.coerceAtLeast(0L)
    val minutes = clamped / 60_000L
    val seconds = (clamped % 60_000L) / 1_000L
    val hundredths = (clamped % 1_000L) / 10L
    return "<%02d:%02d.%02d>".format(minutes, seconds, hundredths)
}

fun formatClockMs(timeMs: Long): String {
    val clamped = timeMs.coerceAtLeast(0L)
    val minutes = clamped / 60_000L
    val seconds = (clamped % 60_000L) / 1_000L
    val hundredths = (clamped % 1_000L) / 10L
    return "%d:%02d.%02d".format(minutes, seconds, hundredths)
}

/**
 * Resolves the trusted `/api/lyrics` endpoint matching `canvas-web/public/api/lyrics.js`.
 */
fun deriveLyricsApiUrl(telemetrySyncUrl: String): String {
    val trimmed = telemetrySyncUrl.trim()
    val parsed = runCatching { URI(trimmed) }.getOrNull()
    val trustedHost = parsed?.scheme.equals("https", ignoreCase = true) &&
        parsed?.host?.lowercase() in setOf("lyrisp.vercel.app", "zennith-pc-public-two.vercel.app")
    if (!trustedHost) return DEFAULT_LYRICS_API_URL
    val clean = trimmed.trimEnd('/')
    return when {
        clean.contains("/api/telemetry") -> clean.replace("/api/telemetry", "/api/lyrics")
        clean.endsWith("/api/lyrics") -> clean
        clean.endsWith("/api") -> "$clean/lyrics"
        else -> "$clean/api/lyrics"
    }
}

/**
 * Builds clean standard LRC (`[mm:ss.xx] text`) compatible with [MissingLyricsStore.loadCustomLrc].
 */
fun buildStandardLrcText(lines: List<LyricLine>): String =
    lines.asSequence()
        .filter { it.text.isNotBlank() }
        .sortedBy { it.timeMs }
        .joinToString("\n") { ln -> "${formatLrcTimestamp(ln.timeMs)} ${ln.text.trim()}" }

/**
 * Builds an Enhanced LRC preview (showing `<mm:ss.xx>` word tags when word timings exist).
 */
fun buildEnhancedLrcPreview(lines: List<LyricLine>): String =
    lines.asSequence()
        .filter { it.text.isNotBlank() }
        .sortedBy { it.timeMs }
        .joinToString("\n") { ln ->
            if (ln.words.isNotEmpty()) {
                val wordPart = ln.words.joinToString(" ") { w ->
                    "${formatEnhancedWordTag(w.startMs)}${w.text}"
                }
                "${formatLrcTimestamp(ln.timeMs)} $wordPart"
            } else {
                "${formatLrcTimestamp(ln.timeMs)} ${ln.text.trim()}"
            }
        }

/**
 * Saves synced lyrics locally into [CUSTOM_LYRICS_DIR]:
 * - Always writes clean standard LRC to `<videoId>.lrc` so [MissingLyricsStore.loadCustomLrc] parses cleanly.
 * - If word timings exist, also writes `<videoId>.wrc.json` sidecar for full word-by-word restore.
 */
fun saveCustomSyncedLyrics(song: Song, lines: List<LyricLine>): Result<File> = runCatching {
    val videoId = song.videoId.trim()
    require(VIDEO_ID_PATTERN.matches(videoId)) { "Invalid videoId for local LRC save" }
    val cleanLines = lines.filter { it.text.isNotBlank() }.sortedBy { it.timeMs }
    require(cleanLines.isNotEmpty()) { "No lyric lines to save" }

    if (!CUSTOM_LYRICS_DIR.exists()) {
        CUSTOM_LYRICS_DIR.mkdirs()
    }
    val lrcFile = File(CUSTOM_LYRICS_DIR, "$videoId.lrc")
    lrcFile.writeText(buildStandardLrcText(cleanLines) + "\n", Charsets.UTF_8)

    val wrcFile = File(CUSTOM_LYRICS_DIR, "$videoId.wrc.json")
    val hasWordSync = cleanLines.any { it.words.isNotEmpty() }
    if (hasWordSync) {
        val arr = buildJsonArray {
            cleanLines.forEach { ln ->
                add(
                    buildJsonObject {
                        put("time_ms", ln.timeMs)
                        ln.sungUntilMs?.let { put("sung_until_ms", it) }
                        put("text", ln.text)
                        if (ln.words.isNotEmpty()) {
                            put(
                                "words",
                                buildJsonArray {
                                    ln.words.forEach { w ->
                                        add(
                                            buildJsonObject {
                                                put("start_ms", w.startMs)
                                                put("end_ms", w.endMs)
                                                put("text", w.text)
                                            }
                                        )
                                    }
                                },
                            )
                        }
                    }
                )
            }
        }
        wrcFile.writeText(arr.toString(), Charsets.UTF_8)
    } else if (wrcFile.exists()) {
        runCatching { wrcFile.delete() }
    }
    lrcFile
}

/**
 * Loads locally saved custom synced lyrics with word-by-word timings (`<videoId>.wrc.json`)
 * when available, falling back to [MissingLyricsStore.loadCustomLrc].
 */
fun loadCustomWordSyncedLyrics(videoId: String): List<LyricLine>? {
    if (!VIDEO_ID_PATTERN.matches(videoId)) return null
    val wrcFile = File(CUSTOM_LYRICS_DIR, "$videoId.wrc.json")
    if (wrcFile.exists()) {
        val parsed = runCatching {
            val root = json.parseToJsonElement(wrcFile.readText(Charsets.UTF_8)).jsonArray
            root.mapNotNull { el ->
                val obj = el.jsonObject
                val timeMs = obj["time_ms"]?.jsonPrimitive?.longOrNull ?: return@mapNotNull null
                val text = obj["text"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                if (text.isEmpty()) return@mapNotNull null
                val sungUntilMs = obj["sung_until_ms"]?.jsonPrimitive?.longOrNull
                val words = (obj["words"] as? JsonArray)?.mapNotNull { wEl ->
                    val wo = wEl.jsonObject
                    val s = wo["start_ms"]?.jsonPrimitive?.longOrNull ?: return@mapNotNull null
                    val e = wo["end_ms"]?.jsonPrimitive?.longOrNull ?: (s + 400L)
                    val wt = wo["text"]?.jsonPrimitive?.contentOrNull.orEmpty()
                    if (wt.isBlank()) null else LyricWord(startMs = s, endMs = maxOf(s + 50L, e), text = wt)
                }.orEmpty()
                LyricLine(
                    timeMs = timeMs,
                    text = text,
                    words = words,
                    sungUntilMs = sungUntilMs,
                )
            }.sortedBy { it.timeMs }.takeIf { it.isNotEmpty() }
        }.getOrNull()
        if (parsed != null) return parsed
    }
    return MissingLyricsStore.loadCustomLrc(videoId)
}

private fun buildLinesJsonPayload(
    lines: List<LyricLine>,
    isSynced: Boolean,
    includeLrc: Boolean,
    includeWords: Boolean,
): String {
    val hasWords = includeWords && lines.any { it.words.isNotEmpty() }
    return buildJsonObject {
        put("synced", isSynced)
        put("word_synced", hasWords)
        if (includeLrc && isSynced) {
            put("lrc", buildStandardLrcText(lines))
        }
        put(
            "lines",
            buildJsonArray {
                lines.forEach { ln ->
                    add(
                        buildJsonObject {
                            put("time_ms", if (isSynced) ln.timeMs.coerceAtLeast(0L) else 0L)
                            put("text", ln.text.trim())
                            if (includeWords && isSynced && ln.words.isNotEmpty()) {
                                put(
                                    "words",
                                    buildJsonArray {
                                        ln.words.forEach { w ->
                                            add(
                                                buildJsonObject {
                                                    put("start_ms", w.startMs.coerceAtLeast(0L))
                                                    put("end_ms", maxOf(w.startMs + 50L, w.endMs))
                                                    put("text", w.text)
                                                }
                                            )
                                        }
                                    },
                                )
                            }
                        }
                    )
                }
            },
        )
    }.toString()
}

/**
 * Uploads untimed plain lyrics drafts or user-synced LRC/word-synced lyrics to
 * `https://lyrisp.vercel.app/api/lyrics` matching `canvas-web/public/api/lyrics.js`.
 *
 * - Never overwrites an already-`approved` record (enforced server-side).
 * - Deduplicates automatic plain-lyrics draft submissions (`isSynced == false`) per session.
 * - Automatically fits `linesJson` within the server's 24,500-byte UTF-8 limit.
 */
suspend fun uploadLyricsDraftToDb(
    song: Song,
    lines: List<LyricLine>,
    telemetrySyncUrl: String,
    isSynced: Boolean,
): Result<String> = withContext(Dispatchers.IO) {
    runCatching {
        val videoId = song.videoId.trim()
        require(VIDEO_ID_PATTERN.matches(videoId)) { "Invalid videoId: $videoId" }
        val nonBlank = lines.filter { it.text.isNotBlank() }
        require(nonBlank.isNotEmpty()) { "No lyric lines to upload" }

        if (!isSynced && !uploadedPlainDraftVideoIds.add(videoId)) {
            return@runCatching "Plain draft already submitted in this session"
        }

        val ordered = if (isSynced) nonBlank.sortedBy { it.timeMs } else nonBlank
        val hasWords = isSynced && ordered.any { it.words.isNotEmpty() }

        var linesJson = buildLinesJsonPayload(ordered, isSynced = isSynced, includeLrc = isSynced, includeWords = hasWords)
        if (linesJson.toByteArray(Charsets.UTF_8).size > MAX_LINES_JSON_BYTES) {
            linesJson = buildLinesJsonPayload(ordered, isSynced = isSynced, includeLrc = false, includeWords = hasWords)
        }
        if (linesJson.toByteArray(Charsets.UTF_8).size > MAX_LINES_JSON_BYTES) {
            linesJson = buildLinesJsonPayload(ordered, isSynced = isSynced, includeLrc = false, includeWords = false)
        }
        if (linesJson.toByteArray(Charsets.UTF_8).size > MAX_LINES_JSON_BYTES) {
            var limit = ordered.size
            while (limit > 1 && linesJson.toByteArray(Charsets.UTF_8).size > MAX_LINES_JSON_BYTES) {
                limit = (limit * 4) / 5
                linesJson = buildLinesJsonPayload(ordered.take(limit), isSynced = isSynced, includeLrc = false, includeWords = false)
            }
        }

        val providerTag = when {
            isSynced && hasWords -> "lyrisp-sync-editor-word"
            isSynced -> "lyrisp-sync-editor-line"
            else -> "lyrisp-plain-draft"
        }
        val payload = buildJsonObject {
            put("videoId", videoId)
            put("title", song.title.trim().take(200))
            put("artist", song.artist.trim().take(160))
            put("targetLang", if (isSynced) "lrc" else "plain")
            put("provider", providerTag)
            put("linesJson", linesJson)
        }.toString()

        val targetUrl = deriveLyricsApiUrl(telemetrySyncUrl)
        val resp = http.post(targetUrl) {
            contentType(ContentType.Application.Json)
            setBody(payload)
        }
        val bodyText = runCatching { resp.bodyAsText() }.getOrDefault("")
        if (resp.status.value !in 200..299) {
            if (!isSynced) uploadedPlainDraftVideoIds.remove(videoId)
            val errTag = runCatching {
                json.parseToJsonElement(bodyText).jsonObject["error"]?.jsonPrimitive?.contentOrNull
            }.getOrNull()
            error("HTTP ${resp.status.value}${if (!errTag.isNullOrBlank()) " ($errTag)" else ""}")
        }
        val respObj = runCatching { json.parseToJsonElement(bodyText) as? JsonObject }.getOrNull()
        val preserved = respObj?.get("preserved")?.jsonPrimitive?.booleanOrNull == true
        when {
            preserved -> "Already approved in database (preserved)"
            isSynced -> "Uploaded synced lyrics draft (pending review)"
            else -> "Uploaded plain lyrics draft"
        }
    }
}

private fun tokenizeLineForWordSync(text: String): List<String> {
    val trimmed = text.trim()
    if (trimmed.isEmpty()) return emptyList()
    val parts = trimmed.split(Regex("\\s+")).filter { it.isNotEmpty() }
    return if (parts.isNotEmpty()) parts else listOf(trimmed)
}

private fun buildInitialEditableLines(initialLines: List<LyricLine>): List<EditableSyncLine> {
    val hasInitialTiming = initialLines.any { it.timeMs > 0L || it.isWordSynced }
    return initialLines.mapNotNull { ln ->
        val cleanText = ln.text.trim()
        if (cleanText.isEmpty()) return@mapNotNull null
        val words = if (ln.words.isNotEmpty()) {
            ln.words.map { w ->
                EditableWordToken(
                    text = w.text,
                    startMs = if (hasInitialTiming) w.startMs else null,
                    endMs = if (hasInitialTiming) w.endMs else null,
                )
            }
        } else {
            tokenizeLineForWordSync(cleanText).map { EditableWordToken(text = it) }
        }
        EditableSyncLine(
            text = cleanText,
            timeMs = if (hasInitialTiming) ln.timeMs else null,
            words = words,
        )
    }
}

private fun rebuildEditableLinesFromRawText(
    rawText: String,
    previous: List<EditableSyncLine>,
): List<EditableSyncLine> {
    val prevByText = previous.associateBy { it.text.trim() }
    return rawText.lines().mapNotNull { raw ->
        val clean = raw.trim()
        if (clean.isEmpty()) return@mapNotNull null
        val existing = prevByText[clean]
        val tokens = tokenizeLineForWordSync(clean)
        val mergedWords = if (existing != null && existing.words.map { it.text } == tokens) {
            existing.words
        } else {
            tokens.map { EditableWordToken(text = it) }
        }
        EditableSyncLine(
            text = clean,
            timeMs = existing?.timeMs,
            words = mergedWords,
        )
    }
}

private fun finalizeSyncedLyrics(
    editableLines: List<EditableSyncLine>,
    durationMs: Long,
): List<LyricLine> {
    val timedIndices = editableLines.indices.filter { idx ->
        val ln = editableLines[idx]
        ln.timeMs != null || ln.words.any { it.startMs != null }
    }
    if (timedIndices.isEmpty()) return emptyList()

    // Compute line start times first
    val lineStarts = timedIndices.map { idx ->
        val ln = editableLines[idx]
        val firstWordStart = ln.words.firstOrNull { it.startMs != null }?.startMs
        idx to (ln.timeMs ?: firstWordStart ?: 0L).coerceAtLeast(0L)
    }.sortedBy { it.second }

    return lineStarts.mapIndexed { posInOut, (origIdx, startMs) ->
        val ln = editableLines[origIdx]
        val nextLineStart = lineStarts.getOrNull(posInOut + 1)?.second
        val fallbackLineEnd = when {
            nextLineStart != null && nextLineStart > startMs -> nextLineStart
            durationMs > startMs -> minOf(durationMs, startMs + 4_500L)
            else -> startMs + 3_500L
        }

        val timedWordsRaw = ln.words.filter { it.startMs != null }
        val builtWords = if (timedWordsRaw.isNotEmpty() && timedWordsRaw.size == ln.words.size) {
            ln.words.mapIndexed { wIdx, wt ->
                val wStart = (wt.startMs ?: startMs).coerceAtLeast(startMs)
                val nextWordStart = ln.words.getOrNull(wIdx + 1)?.startMs
                val wEnd = when {
                    wt.endMs != null && wt.endMs > wStart -> wt.endMs
                    nextWordStart != null && nextWordStart > wStart -> nextWordStart
                    else -> minOf(fallbackLineEnd, wStart + 1_200L).coerceAtLeast(wStart + 350L)
                }
                LyricWord(
                    startMs = wStart,
                    endMs = maxOf(wStart + 80L, wEnd),
                    text = wt.text,
                )
            }
        } else {
            emptyList()
        }

        LyricLine(
            timeMs = startMs,
            text = ln.text.trim(),
            words = builtWords,
            sungUntilMs = builtWords.lastOrNull()?.endMs,
        )
    }
}

/**
 * Interactive Lyrics Sync Timing Editor dialog for Zenith / Lyrisp Desktop:
 * - Shows current song & smooth real-time playback clock with transport controls & scrubber.
 * - Supports both **Line-by-Line** and **Word-by-Word** tap modes.
 * - Press **Space** (or click **Mark Now / เคาะท่อนนี้**) to stamp the current playback time
 *   and auto-advance to the next line or word.
 * - Includes **Undo**, **Reset**, **Fine +/-100ms nudge**, **Edit/Paste Lyrics Text**,
 *   **LRC Preview + Copy**, **Save Locally** (`CUSTOM_LYRICS_DIR/<videoId>.lrc` + `.wrc.json`),
 *   and **Upload to Database** (`/api/lyrics`).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LyricsSyncEditorDialog(
    song: Song,
    initialLines: List<LyricLine>,
    positionMsProvider: () -> Long,
    durationMs: Long,
    isPlaying: Boolean,
    telemetrySyncUrl: String,
    onTogglePlayPause: () -> Unit,
    onSeekMs: (Long) -> Unit,
    onApplyLyrics: (List<LyricLine>) -> Unit,
    onDismiss: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val focusRequester = remember { FocusRequester() }
    val listState = rememberLazyListState()

    var tapMode by remember(song.videoId) { mutableStateOf(SyncTapMode.LINE) }
    var editableLines by remember(song.videoId, initialLines) {
        mutableStateOf(buildInitialEditableLines(initialLines))
    }
    var activeLineIdx by remember(song.videoId) {
        mutableIntStateOf(
            editableLines.indexOfFirst { it.timeMs == null }.takeIf { it >= 0 } ?: 0
        )
    }
    var activeWordIdx by remember(song.videoId) { mutableIntStateOf(0) }
    val undoStack = remember(song.videoId) { mutableStateListOf<SyncEditorSnapshot>() }

    var showTextEditor by remember(song.videoId) { mutableStateOf(editableLines.isEmpty()) }
    var rawLyricsDraft by remember(song.videoId) {
        mutableStateOf(editableLines.joinToString("\n") { it.text })
    }
    var showLrcPreview by remember(song.videoId) { mutableStateOf(false) }

    var statusMsg by remember(song.videoId) { mutableStateOf<String?>(null) }
    var statusIsError by remember(song.videoId) { mutableStateOf(false) }
    var uploading by remember(song.videoId) { mutableStateOf(false) }
    var textFieldFocused by remember { mutableStateOf(false) }

    // Smooth ~30ms clock interpolated between engine position polls for accurate tap timestamps
    var smoothPosMs by remember { mutableLongStateOf(positionMsProvider()) }
    var lastAnchorPosMs by remember { mutableLongStateOf(positionMsProvider()) }
    var lastAnchorNano by remember { mutableLongStateOf(System.nanoTime()) }
    var isScrubbing by remember { mutableStateOf(false) }
    var scrubFraction by remember { mutableFloatStateOf(0f) }

    LaunchedEffect(isPlaying, song.videoId) {
        lastAnchorPosMs = positionMsProvider()
        lastAnchorNano = System.nanoTime()
        smoothPosMs = lastAnchorPosMs
        while (isActive) {
            val polled = positionMsProvider()
            val nowNano = System.nanoTime()
            if (polled != lastAnchorPosMs) {
                lastAnchorPosMs = polled
                lastAnchorNano = nowNano
                smoothPosMs = polled
            } else if (isPlaying) {
                val elapsedMs = (nowNano - lastAnchorNano) / 1_000_000L
                val est = lastAnchorPosMs + elapsedMs.coerceIn(0L, 450L)
                smoothPosMs = if (durationMs > 0L) est.coerceIn(0L, durationMs) else est
            } else {
                smoothPosMs = polled
            }
            delay(25L)
        }
    }

    // Request keyboard focus whenever returning to tap view so Spacebar works immediately
    LaunchedEffect(showTextEditor, showLrcPreview) {
        if (!showTextEditor && !showLrcPreview) {
            runCatching { focusRequester.requestFocus() }
        }
    }

    // Auto-scroll active line comfortably into view
    LaunchedEffect(activeLineIdx, editableLines.size) {
        if (!showTextEditor && !showLrcPreview && activeLineIdx in editableLines.indices) {
            val target = (activeLineIdx - 2).coerceAtLeast(0)
            runCatching { listState.animateScrollToItem(target) }
        }
    }

    fun pushUndo() {
        undoStack.add(SyncEditorSnapshot(editableLines, activeLineIdx, activeWordIdx))
        if (undoStack.size > 120) undoStack.removeAt(0)
    }

    fun performUndo() {
        if (undoStack.isEmpty()) return
        val snap = undoStack.removeAt(undoStack.lastIndex)
        editableLines = snap.lines
        activeLineIdx = snap.activeLineIdx.coerceIn(0, (snap.lines.size - 1).coerceAtLeast(0))
        activeWordIdx = snap.activeWordIdx.coerceAtLeast(0)
        statusMsg = null
    }

    fun performReset() {
        if (editableLines.isEmpty()) return
        pushUndo()
        editableLines = editableLines.map { ln ->
            ln.copy(
                timeMs = null,
                words = ln.words.map { it.copy(startMs = null, endMs = null) },
            )
        }
        activeLineIdx = 0
        activeWordIdx = 0
        statusMsg = null
    }

    fun markCurrentAt(stampMs: Long) {
        if (editableLines.isEmpty() || activeLineIdx !in editableLines.indices) return
        val clampedMs = stampMs.coerceAtLeast(0L)
        pushUndo()
        val updated = editableLines.toMutableList()
        val cur = updated[activeLineIdx]

        if (tapMode == SyncTapMode.LINE) {
            updated[activeLineIdx] = cur.copy(
                timeMs = clampedMs,
                // Clear stale word timings when re-tapping whole line so line timing stays authoritative
                words = cur.words.map { it.copy(startMs = null, endMs = null) },
            )
            editableLines = updated
            if (activeLineIdx + 1 < updated.size) {
                activeLineIdx += 1
            }
            activeWordIdx = 0
        } else {
            val tokens = if (cur.words.isNotEmpty()) {
                cur.words.toMutableList()
            } else {
                tokenizeLineForWordSync(cur.text).map { EditableWordToken(it) }.toMutableList()
            }
            if (tokens.isEmpty()) return
            val wIdx = activeWordIdx.coerceIn(0, tokens.lastIndex)
            // Close previous word's endMs smoothly
            if (wIdx > 0) {
                val prevW = tokens[wIdx - 1]
                val prevStart = prevW.startMs ?: clampedMs
                tokens[wIdx - 1] = prevW.copy(endMs = maxOf(prevStart + 80L, clampedMs))
            } else if (activeLineIdx > 0) {
                val prevLine = updated[activeLineIdx - 1]
                if (prevLine.words.isNotEmpty()) {
                    val lastPrevW = prevLine.words.last()
                    if (lastPrevW.startMs != null && lastPrevW.endMs == null) {
                        val patchedPrevWords = prevLine.words.toMutableList()
                        patchedPrevWords[patchedPrevWords.lastIndex] = lastPrevW.copy(
                            endMs = maxOf(lastPrevW.startMs + 80L, clampedMs)
                        )
                        updated[activeLineIdx - 1] = prevLine.copy(words = patchedPrevWords)
                    }
                }
            }
            tokens[wIdx] = tokens[wIdx].copy(startMs = clampedMs, endMs = null)
            val newLineTime = if (wIdx == 0) clampedMs else (cur.timeMs ?: clampedMs)
            updated[activeLineIdx] = cur.copy(timeMs = newLineTime, words = tokens)
            editableLines = updated

            if (wIdx + 1 < tokens.size) {
                activeWordIdx = wIdx + 1
            } else if (activeLineIdx + 1 < updated.size) {
                activeLineIdx += 1
                activeWordIdx = 0
            }
        }
        statusMsg = null
    }

    fun nudgeLineTime(idx: Int, deltaMs: Long) {
        if (idx !in editableLines.indices) return
        val cur = editableLines[idx]
        val base = cur.timeMs ?: return
        pushUndo()
        val nextTime = (base + deltaMs).coerceAtLeast(0L)
        val actualDelta = nextTime - base
        val updated = editableLines.toMutableList()
        updated[idx] = cur.copy(
            timeMs = nextTime,
            words = cur.words.map { w ->
                w.copy(
                    startMs = w.startMs?.let { (it + actualDelta).coerceAtLeast(0L) },
                    endMs = w.endMs?.let { (it + actualDelta).coerceAtLeast(0L) },
                )
            },
        )
        editableLines = updated
    }

    fun seekRelative(deltaMs: Long) {
        val target = (smoothPosMs + deltaMs).let {
            if (durationMs > 0L) it.coerceIn(0L, durationMs) else it.coerceAtLeast(0L)
        }
        smoothPosMs = target
        lastAnchorPosMs = target
        lastAnchorNano = System.nanoTime()
        onSeekMs(target)
    }

    val syncedLineCount = remember(editableLines) {
        editableLines.count { it.timeMs != null || it.words.any { w -> w.startMs != null } }
    }
    val builtSyncedLyrics = remember(editableLines, durationMs) {
        finalizeSyncedLyrics(editableLines, durationMs)
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .zIndex(45f)
            .background(Color.Black.copy(alpha = 0.68f))
            .pointerInput(Unit) { detectTapGestures { /* keep modal open unless Close/Escape */ } }
            .focusRequester(focusRequester)
            .focusable()
            .onPreviewKeyEvent { ev ->
                if (ev.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                if (ev.key == Key.Escape) {
                    if (showLrcPreview) {
                        showLrcPreview = false
                        true
                    } else if (showTextEditor && editableLines.isNotEmpty()) {
                        showTextEditor = false
                        true
                    } else {
                        onDismiss()
                        true
                    }
                } else if (showTextEditor || textFieldFocused) {
                    false
                } else {
                    when {
                        ev.key == Key.Spacebar -> {
                            markCurrentAt(smoothPosMs)
                            true
                        }
                        ev.key == Key.Backspace || ((ev.isCtrlPressed || ev.isMetaPressed) && ev.key == Key.Z) -> {
                            performUndo()
                            true
                        }
                        ev.key == Key.DirectionLeft -> {
                            seekRelative(-2_000L)
                            true
                        }
                        ev.key == Key.DirectionRight -> {
                            seekRelative(2_000L)
                            true
                        }
                        ev.key == Key.Enter -> {
                            onTogglePlayPause()
                            true
                        }
                        else -> false
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier
                .widthIn(min = 560.dp, max = 860.dp)
                .fillMaxWidth(0.88f)
                .heightIn(min = 480.dp, max = 720.dp)
                .fillMaxHeight(0.88f)
                .clip(RoundedCornerShape(24.dp))
                .background(Color(0xF514141A))
                .border(1.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(24.dp))
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // 1) Top Header: Song info + Live Clock + Close
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(38.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(AppleRed.copy(alpha = 0.22f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Rounded.Schedule, contentDescription = null, tint = AppleRed, modifier = Modifier.size(21.dp))
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = uiText("เครื่องมือจับจังหวะเนื้อเพลง", "Lyrics Sync Timing Editor"),
                        color = Color.White,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = "${song.title} — ${song.artist}",
                        color = Color.White.copy(alpha = 0.65f),
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                // Live Clock pill
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .background(Color.White.copy(alpha = 0.08f))
                        .border(0.75.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(10.dp))
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(7.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(if (isPlaying) AppleRed else Color.White.copy(alpha = 0.35f)),
                    )
                    Text(
                        text = if (durationMs > 0L) {
                            "${formatClockMs(smoothPosMs)} / ${formatClockMs(durationMs)}"
                        } else {
                            formatClockMs(smoothPosMs)
                        },
                        color = Color.White,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = FontFamily.Monospace,
                    )
                }
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier.size(34.dp).pcHoverHighlight(CircleShape),
                ) {
                    Icon(Icons.Rounded.Close, contentDescription = "Close", tint = Color.White.copy(alpha = 0.8f))
                }
            }

            // 2) Playback Transport + Seek Bar
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(Color.White.copy(alpha = 0.05f))
                    .border(0.5.dp, Color.White.copy(alpha = 0.10f), RoundedCornerShape(14.dp))
                    .padding(horizontal = 14.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        SmallTransportChip(label = "0:00", onClick = {
                            smoothPosMs = 0L
                            lastAnchorPosMs = 0L
                            lastAnchorNano = System.nanoTime()
                            onSeekMs(0L)
                        })
                        SmallTransportChip(label = "-5s", onClick = { seekRelative(-5_000L) })
                        SmallTransportChip(label = "-1s", onClick = { seekRelative(-1_000L) })
                        Box(
                            modifier = Modifier
                                .size(34.dp)
                                .clip(CircleShape)
                                .background(Color.White)
                                .pointerHoverIcon(PointerIcon.Hand)
                                .clickable(onClick = onTogglePlayPause),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                                contentDescription = if (isPlaying) "Pause" else "Play",
                                tint = Color.Black,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                        SmallTransportChip(label = "+1s", onClick = { seekRelative(1_000L) })
                        SmallTransportChip(label = "+5s", onClick = { seekRelative(5_000L) })
                    }

                    // Prominent Tap-to-Mark button
                    Button(
                        onClick = { markCurrentAt(smoothPosMs) },
                        enabled = !showTextEditor && editableLines.isNotEmpty() && activeLineIdx in editableLines.indices,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = AppleRed,
                            disabledContainerColor = AppleRed.copy(alpha = 0.30f),
                        ),
                        shape = RoundedCornerShape(12.dp),
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                        modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
                    ) {
                        Text(
                            text = if (tapMode == SyncTapMode.LINE) {
                                uiText("เคาะท่อนนี้ (Space)", "Mark Line (Space)")
                            } else {
                                uiText("เคาะคำนี้ (Space)", "Mark Word (Space)")
                            },
                            color = Color.White,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                }

                if (durationMs > 0L) {
                    val liveFrac = (smoothPosMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
                    Slider(
                        value = if (isScrubbing) scrubFraction else liveFrac,
                        onValueChange = { frac ->
                            isScrubbing = true
                            scrubFraction = frac
                        },
                        onValueChangeFinished = {
                            val target = (scrubFraction * durationMs).toLong().coerceIn(0L, durationMs)
                            isScrubbing = false
                            smoothPosMs = target
                            lastAnchorPosMs = target
                            lastAnchorNano = System.nanoTime()
                            onSeekMs(target)
                        },
                        colors = SliderDefaults.colors(
                            thumbColor = Color.White,
                            activeTrackColor = AppleRed,
                            inactiveTrackColor = Color.White.copy(alpha = 0.18f),
                        ),
                        modifier = Modifier.fillMaxWidth().height(26.dp),
                    )
                }
            }

            // 3) Mode Switch + Utility Toolbar (Line/Word, Edit Text, Preview LRC, Undo, Reset)
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    FilterChip(
                        selected = tapMode == SyncTapMode.LINE,
                        onClick = {
                            tapMode = SyncTapMode.LINE
                            activeWordIdx = 0
                        },
                        label = { Text(uiText("ทีละบรรทัด", "Line-by-Line"), fontSize = 12.sp) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = AppleRed.copy(alpha = 0.28f),
                            selectedLabelColor = Color.White,
                            labelColor = Color.White.copy(alpha = 0.72f),
                        ),
                    )
                    FilterChip(
                        selected = tapMode == SyncTapMode.WORD,
                        onClick = {
                            tapMode = SyncTapMode.WORD
                            activeWordIdx = 0
                        },
                        label = { Text(uiText("ทีละคำ", "Word-by-Word"), fontSize = 12.sp) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = AppleRed.copy(alpha = 0.28f),
                            selectedLabelColor = Color.White,
                            labelColor = Color.White.copy(alpha = 0.72f),
                        ),
                    )
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    UtilityChipButton(
                        label = if (showTextEditor) uiText("กลับหน้าจับเวลา", "Back to Tap") else uiText("แก้/วางเนื้อเพลง", "Edit Text"),
                        active = showTextEditor,
                        onClick = {
                            if (showTextEditor) {
                                editableLines = rebuildEditableLinesFromRawText(rawLyricsDraft, editableLines)
                                activeLineIdx = activeLineIdx.coerceIn(0, (editableLines.size - 1).coerceAtLeast(0))
                                activeWordIdx = 0
                                showTextEditor = false
                            } else {
                                rawLyricsDraft = editableLines.joinToString("\n") { it.text }
                                showLrcPreview = false
                                showTextEditor = true
                            }
                        },
                    )
                    UtilityChipButton(
                        label = if (showLrcPreview) uiText("ซ่อน LRC", "Hide LRC") else uiText("ดู LRC", "Preview LRC"),
                        active = showLrcPreview,
                        onClick = {
                            showTextEditor = false
                            showLrcPreview = !showLrcPreview
                        },
                    )
                    UtilityChipButton(
                        label = uiText("ย้อนกลับ", "Undo"),
                        enabled = undoStack.isNotEmpty() && !showTextEditor,
                        onClick = { performUndo() },
                    )
                    UtilityChipButton(
                        label = uiText("รีเซ็ตเวลา", "Reset"),
                        enabled = syncedLineCount > 0 && !showTextEditor,
                        onClick = { performReset() },
                    )
                }
            }

            // 4) Main Center Area: Edit Text / LRC Preview / Interactive Tap List
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(Color.White.copy(alpha = 0.035f))
                    .border(0.5.dp, Color.White.copy(alpha = 0.10f), RoundedCornerShape(14.dp)),
            ) {
                when {
                    showTextEditor -> {
                        Column(
                            modifier = Modifier.fillMaxSize().padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                text = uiText(
                                    "วางหรือแก้ไขเนื้อเพลง (1 บรรทัดต่อ 1 ท่อน · หากใช้โหมดทีละคำ ให้เว้นวรรคระหว่างคำ)",
                                    "Paste or edit lyrics (one line per verse · add spaces between words/phrases for Word-by-Word mode)",
                                ),
                                color = Color.White.copy(alpha = 0.65f),
                                fontSize = 12.sp,
                            )
                            OutlinedTextField(
                                value = rawLyricsDraft,
                                onValueChange = { rawLyricsDraft = it },
                                placeholder = {
                                    Text(
                                        uiText("วางเนื้อเพลงที่นี่...", "Paste plain lyrics here..."),
                                        color = Color.White.copy(alpha = 0.35f),
                                        fontSize = 13.sp,
                                    )
                                },
                                textStyle = LocalTextStyle.current.copy(color = Color.White, fontSize = 14.sp, lineHeight = 22.sp),
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxWidth()
                                    .onFocusChanged { textFieldFocused = it.isFocused },
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.End,
                            ) {
                                Button(
                                    onClick = {
                                        editableLines = rebuildEditableLinesFromRawText(rawLyricsDraft, editableLines)
                                        activeLineIdx = editableLines.indexOfFirst { it.timeMs == null }.takeIf { it >= 0 } ?: 0
                                        activeWordIdx = 0
                                        showTextEditor = false
                                    },
                                    colors = ButtonDefaults.buttonColors(containerColor = AppleRed),
                                    modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
                                ) {
                                    Icon(Icons.Rounded.Check, contentDescription = null, tint = Color.White, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text(uiText("ใช้เนื้อเพลงนี้เริ่มจับจังหวะ", "Apply Lyrics & Start Syncing"), color = Color.White, fontSize = 12.5.sp)
                                }
                            }
                        }
                    }

                    showLrcPreview -> {
                        val lrcPreviewText = remember(builtSyncedLyrics) {
                            if (builtSyncedLyrics.isEmpty()) "" else buildEnhancedLrcPreview(builtSyncedLyrics)
                        }
                        Column(
                            modifier = Modifier.fillMaxSize().padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(
                                    text = uiText("ตัวอย่างไฟล์ LRC ที่จะบันทึก (${builtSyncedLyrics.size} บรรทัด)", "LRC Preview (${builtSyncedLyrics.size} timed lines)"),
                                    color = Color.White.copy(alpha = 0.78f),
                                    fontSize = 12.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                )
                                UtilityChipButton(
                                    label = uiText("คัดลอก LRC", "Copy LRC"),
                                    enabled = lrcPreviewText.isNotBlank(),
                                    onClick = {
                                        runCatching {
                                            Toolkit.getDefaultToolkit().systemClipboard.setContents(
                                                StringSelection(buildStandardLrcText(builtSyncedLyrics)),
                                                null,
                                            )
                                            statusMsg = "Copied LRC to clipboard"
                                            statusIsError = false
                                        }
                                    },
                                )
                            }
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(Color(0xFF0C0C10))
                                    .verticalScroll(rememberScrollState())
                                    .padding(12.dp),
                            ) {
                                Text(
                                    text = lrcPreviewText.ifBlank {
                                        uiText("ยังไม่ได้จับเวลาบรรทัดใดเลย กด Space ขณะเล่นเพลงเพื่อเริ่ม", "No timed lines yet. Play the song and tap Space to mark lines.")
                                    },
                                    color = if (lrcPreviewText.isBlank()) Color.White.copy(alpha = 0.45f) else Color(0xFFD1FAE5),
                                    fontSize = 12.5.sp,
                                    lineHeight = 20.sp,
                                    fontFamily = FontFamily.Monospace,
                                )
                            }
                        }
                    }

                    editableLines.isEmpty() -> {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Icon(Icons.Rounded.Lyrics, contentDescription = null, tint = Color.White.copy(alpha = 0.4f), modifier = Modifier.size(34.dp))
                                Text(
                                    uiText("ยังไม่มีเนื้อเพลง กด 'แก้/วางเนื้อเพลง' เพื่อเริ่มต้น", "No lyrics loaded. Click 'Edit Text' to paste lyrics."),
                                    color = Color.White.copy(alpha = 0.65f),
                                    fontSize = 14.sp,
                                )
                                Button(
                                    onClick = { showTextEditor = true },
                                    colors = ButtonDefaults.buttonColors(containerColor = AppleRed),
                                    modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
                                ) {
                                    Text(uiText("วางเนื้อเพลง", "Paste Lyrics"), color = Color.White)
                                }
                            }
                        }
                    }

                    else -> {
                        LazyColumn(
                            state = listState,
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(12.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            item(key = "sync_shortcut_tip") {
                                Text(
                                    text = if (tapMode == SyncTapMode.LINE) {
                                        uiText(
                                            "คีย์ลัด: Space = เคาะท่อนปัจจุบัน · Backspace/Ctrl+Z = ย้อนกลับ · ←/→ = กรอ ±2วิ · Enter = เล่น/หยุด · คลิกบรรทัดเพื่อย้ายตำแหน่งเคาะ",
                                            "Shortcuts: Space = Mark line · Backspace/Ctrl+Z = Undo · Left/Right = Seek ±2s · Enter = Play/Pause · Click any row to jump cursor",
                                        )
                                    } else {
                                        uiText(
                                            "โหมดทีละคำ: กด Space ตามจังหวะแต่ละคำที่ไฮไลต์สีแดง (เว้นวรรคในหน้า 'แก้/วางเนื้อเพลง' เพื่อแบ่งคำภาษาไทย)",
                                            "Word-by-Word: Tap Space on each red-highlighted word (add spaces in 'Edit Text' to customize phrase splits)",
                                        )
                                    },
                                    color = Color.White.copy(alpha = 0.50f),
                                    fontSize = 11.sp,
                                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp),
                                )
                            }

                            itemsIndexed(editableLines, key = { idx, ln -> "${idx}_${ln.text.hashCode()}" }) { idx, line ->
                                val isCursor = idx == activeLineIdx
                                val isTimed = line.timeMs != null
                                val rowBg = when {
                                    isCursor -> AppleRed.copy(alpha = 0.22f)
                                    isTimed -> Color(0x1634D399)
                                    else -> Color.White.copy(alpha = 0.03f)
                                }
                                val rowBorder = when {
                                    isCursor -> AppleRed.copy(alpha = 0.85f)
                                    isTimed -> Color(0x4534D399)
                                    else -> Color.White.copy(alpha = 0.08f)
                                }

                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(11.dp))
                                        .background(rowBg)
                                        .border(if (isCursor) 1.2.dp else 0.5.dp, rowBorder, RoundedCornerShape(11.dp))
                                        .pointerHoverIcon(PointerIcon.Hand)
                                        .clickable {
                                            activeLineIdx = idx
                                            activeWordIdx = 0
                                        }
                                        .padding(horizontal = 12.dp, vertical = 9.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    ) {
                                        // Timestamp pill (click to seek 1s before for verification)
                                        val tsText = line.timeMs?.let { formatLrcTimestamp(it) } ?: "[--:--.--]"
                                        Box(
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(6.dp))
                                                .background(if (isTimed) Color(0x3034D399) else Color.White.copy(alpha = 0.08f))
                                                .then(
                                                    if (line.timeMs != null) {
                                                        Modifier
                                                            .pointerHoverIcon(PointerIcon.Hand)
                                                            .clickable {
                                                                val leadIn = (line.timeMs - 800L).coerceAtLeast(0L)
                                                                smoothPosMs = leadIn
                                                                lastAnchorPosMs = leadIn
                                                                lastAnchorNano = System.nanoTime()
                                                                onSeekMs(leadIn)
                                                            }
                                                    } else Modifier
                                                )
                                                .padding(horizontal = 8.dp, vertical = 3.dp),
                                        ) {
                                            Text(
                                                text = tsText,
                                                color = if (isTimed) Color(0xFF6EE7B7) else Color.White.copy(alpha = 0.42f),
                                                fontSize = 11.5.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                fontFamily = FontFamily.Monospace,
                                            )
                                        }

                                        Text(
                                            text = line.text,
                                            color = if (isCursor) Color.White else Color.White.copy(alpha = if (isTimed) 0.92f else 0.72f),
                                            fontSize = if (isCursor) 15.sp else 13.5.sp,
                                            fontWeight = if (isCursor) FontWeight.Bold else FontWeight.Medium,
                                            modifier = Modifier.weight(1f),
                                        )

                                        if (isTimed) {
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(2.dp),
                                            ) {
                                                Text(
                                                    text = "-0.1s",
                                                    color = Color.White.copy(alpha = 0.65f),
                                                    fontSize = 10.sp,
                                                    modifier = Modifier
                                                        .clip(RoundedCornerShape(5.dp))
                                                        .background(Color.White.copy(alpha = 0.08f))
                                                        .pointerHoverIcon(PointerIcon.Hand)
                                                        .clickable { nudgeLineTime(idx, -100L) }
                                                        .padding(horizontal = 5.dp, vertical = 2.dp),
                                                )
                                                Text(
                                                    text = "+0.1s",
                                                    color = Color.White.copy(alpha = 0.65f),
                                                    fontSize = 10.sp,
                                                    modifier = Modifier
                                                        .clip(RoundedCornerShape(5.dp))
                                                        .background(Color.White.copy(alpha = 0.08f))
                                                        .pointerHoverIcon(PointerIcon.Hand)
                                                        .clickable { nudgeLineTime(idx, 100L) }
                                                        .padding(horizontal = 5.dp, vertical = 2.dp),
                                                )
                                            }
                                        } else if (isCursor) {
                                            Text(
                                                text = uiText("รอเคาะ", "NEXT"),
                                                color = Color.White,
                                                fontSize = 10.sp,
                                                fontWeight = FontWeight.Bold,
                                                modifier = Modifier
                                                    .clip(RoundedCornerShape(5.dp))
                                                    .background(AppleRed)
                                                    .padding(horizontal = 6.dp, vertical = 2.dp),
                                            )
                                        }
                                    }

                                    // Word-by-Word interactive token chips for active line (or lines with word timing)
                                    if (tapMode == SyncTapMode.WORD && (isCursor || line.words.any { it.startMs != null })) {
                                        FlowRow(
                                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                                            verticalArrangement = Arrangement.spacedBy(5.dp),
                                        ) {
                                            line.words.forEachIndexed { wIdx, token ->
                                                val isActiveWord = isCursor && wIdx == activeWordIdx
                                                val wordTimed = token.startMs != null
                                                val chipBg = when {
                                                    isActiveWord -> AppleRed
                                                    wordTimed -> Color(0x3834D399)
                                                    else -> Color.White.copy(alpha = 0.08f)
                                                }
                                                Row(
                                                    modifier = Modifier
                                                        .clip(RoundedCornerShape(7.dp))
                                                        .background(chipBg)
                                                        .pointerHoverIcon(PointerIcon.Hand)
                                                        .clickable {
                                                            activeLineIdx = idx
                                                            activeWordIdx = wIdx
                                                        }
                                                        .padding(horizontal = 7.dp, vertical = 3.dp),
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                                ) {
                                                    Text(
                                                        text = token.text,
                                                        color = Color.White,
                                                        fontSize = 12.sp,
                                                        fontWeight = if (isActiveWord) FontWeight.Bold else FontWeight.Medium,
                                                    )
                                                    if (token.startMs != null) {
                                                        Text(
                                                            text = formatClockMs(token.startMs),
                                                            color = Color.White.copy(alpha = 0.72f),
                                                            fontSize = 9.5.sp,
                                                            fontFamily = FontFamily.Monospace,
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
                }
            }

            // 5) Footer: Progress / Status Feedback + Save Locally + Save & Upload to DB
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                    Text(
                        text = uiText(
                            "จับจังหวะแล้ว $syncedLineCount / ${editableLines.size} บรรทัด",
                            "Synced $syncedLineCount / ${editableLines.size} lines",
                        ),
                        color = Color.White.copy(alpha = 0.80f),
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    statusMsg?.let { msg ->
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            Icon(
                                imageVector = if (statusIsError) Icons.Rounded.ErrorOutline else Icons.Rounded.CheckCircle,
                                contentDescription = null,
                                tint = if (statusIsError) Color(0xFFFF6B6B) else Color(0xFF34D399),
                                modifier = Modifier.size(14.dp),
                            )
                            Text(
                                text = msg,
                                color = if (statusIsError) Color(0xFFFF8A8A) else Color(0xFF6EE7B7),
                                fontSize = 11.5.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedButton(
                        onClick = {
                            val toSave = finalizeSyncedLyrics(editableLines, durationMs)
                            if (toSave.isEmpty()) {
                                statusMsg = "Tap at least one line before saving locally"
                                statusIsError = true
                                return@OutlinedButton
                            }
                            scope.launch {
                                val res = withContext(Dispatchers.IO) { saveCustomSyncedLyrics(song, toSave) }
                                res.onSuccess { file ->
                                    onApplyLyrics(toSave)
                                    statusMsg = "Saved locally (${file.name})"
                                    statusIsError = false
                                }.onFailure { err ->
                                    statusMsg = "Save failed: ${err.message}"
                                    statusIsError = true
                                }
                            }
                        },
                        enabled = !uploading && syncedLineCount > 0,
                        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.24f)),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
                    ) {
                        Text(uiText("บันทึกในเครื่อง", "Save Locally"), color = Color.White, fontSize = 12.5.sp)
                    }

                    Button(
                        onClick = {
                            val syncedToSave = finalizeSyncedLyrics(editableLines, durationMs)
                            val hasSync = syncedToSave.isNotEmpty()
                            val payloadLines = if (hasSync) {
                                syncedToSave
                            } else {
                                editableLines.map { LyricLine(timeMs = 0L, text = it.text) }
                            }
                            if (payloadLines.isEmpty()) {
                                statusMsg = "No lyrics to save or upload"
                                statusIsError = true
                                return@Button
                            }
                            uploading = true
                            statusMsg = null
                            scope.launch {
                                if (hasSync) {
                                    val localRes = withContext(Dispatchers.IO) { saveCustomSyncedLyrics(song, syncedToSave) }
                                    if (localRes.isSuccess) {
                                        onApplyLyrics(syncedToSave)
                                    }
                                }
                                val uploadRes = uploadLyricsDraftToDb(
                                    song = song,
                                    lines = payloadLines,
                                    telemetrySyncUrl = telemetrySyncUrl,
                                    isSynced = hasSync,
                                )
                                uploading = false
                                uploadRes.onSuccess { okMsg ->
                                    statusMsg = if (hasSync) "Saved locally + $okMsg" else okMsg
                                    statusIsError = false
                                }.onFailure { err ->
                                    statusMsg = if (hasSync) {
                                        "Saved locally, DB upload failed: ${err.message}"
                                    } else {
                                        "DB upload failed: ${err.message}"
                                    }
                                    statusIsError = true
                                }
                            }
                        },
                        enabled = !uploading && editableLines.isNotEmpty(),
                        colors = ButtonDefaults.buttonColors(containerColor = AppleRed),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
                    ) {
                        if (uploading) {
                            CircularProgressIndicator(
                                color = Color.White,
                                strokeWidth = 2.dp,
                                modifier = Modifier.size(14.dp),
                            )
                            Spacer(Modifier.width(7.dp))
                        } else {
                            Icon(Icons.Rounded.CloudSync, contentDescription = null, tint = Color.White, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                        }
                        Text(
                            text = if (syncedLineCount > 0) {
                                uiText("บันทึก + ส่งเข้าฐานข้อมูล", "Save & Upload to DB")
                            } else {
                                uiText("ส่งเนื้อเพลงเข้าฐานข้อมูล", "Upload Plain Draft to DB")
                            },
                            color = Color.White,
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SmallTransportChip(
    label: String,
    onClick: () -> Unit,
) {
    Text(
        text = label,
        color = Color.White.copy(alpha = 0.85f),
        fontSize = 11.5.sp,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(Color.White.copy(alpha = 0.10f))
            .pointerHoverIcon(PointerIcon.Hand)
            .clickable(onClick = onClick)
            .padding(horizontal = 9.dp, vertical = 6.dp),
    )
}

@Composable
private fun UtilityChipButton(
    label: String,
    active: Boolean = false,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    Text(
        text = label,
        color = when {
            !enabled -> Color.White.copy(alpha = 0.30f)
            active -> Color.White
            else -> Color.White.copy(alpha = 0.80f)
        },
        fontSize = 11.5.sp,
        fontWeight = FontWeight.Medium,
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(
                when {
                    active -> AppleRed.copy(alpha = 0.32f)
                    else -> Color.White.copy(alpha = if (enabled) 0.08f else 0.04f)
                }
            )
            .border(
                width = 0.5.dp,
                color = if (active) AppleRed.copy(alpha = 0.8f) else Color.White.copy(alpha = 0.12f),
                shape = RoundedCornerShape(8.dp),
            )
            .then(
                if (enabled) {
                    Modifier
                        .pointerHoverIcon(PointerIcon.Hand)
                        .clickable(onClick = onClick)
                } else Modifier
            )
            .padding(horizontal = 10.dp, vertical = 5.dp),
    )
}
