package com.music.zenith.desktoporiginal

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.RecordVoiceOver
import androidx.compose.material.icons.rounded.Subtitles
import androidx.compose.material.icons.rounded.SurroundSound
import androidx.compose.material.icons.rounded.Translate
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.onPointerEvent
import com.music.zenith.data.lyrics.AiLyricsTranslator
import com.music.zenith.data.lyrics.AiProvider
import com.music.zenith.data.lyrics.AiProviderConfig
import com.music.zenith.data.lyrics.AiTranslateConfig
import com.motion.lyrics.MotionLyricLine
import com.motion.lyrics.toMotionWords
import com.music.zenith.data.lyrics.LyricLine
import com.music.zenith.data.lyrics.LyricsSource
import com.music.zenith.data.lyrics.parseAiKeys
import java.io.File
import java.util.Properties

/**
 * Default Word-by-Word / Syllable-Synced priority order matching Android [LyricsSource.offered]:
 * Queries LRC_RED (Apple timings by recording) -> BiniLyrics -> BetterLyrics -> PaxSenix ->
 * LyricsPlus -> Unison first, keeping line-synced sources (KuGou, LRCLIB, Musixmatch) as fallbacks.
 */
val DEFAULT_WORD_SYNCED_ORDER: List<LyricsSource> = listOf(
    LyricsSource.LRC_RED,
    LyricsSource.BINI_LYRICS,
    LyricsSource.BETTER_LYRICS,
    LyricsSource.BETTER_LYRICS_PORTATO,
    LyricsSource.PAXSENIX,
    LyricsSource.PAXSENIX_SPOTIFY,
    LyricsSource.PAXSENIX_MUSIXMATCH,
    LyricsSource.LYRICS_PLUS,
    LyricsSource.UNISON,
    LyricsSource.YOUTUBE_TRANSCRIPT,
    LyricsSource.YOUTUBE_MUSIC,
    LyricsSource.KUGOU,
    LyricsSource.LRCLIB,
    LyricsSource.MUSIXMATCH,
    LyricsSource.GENIUS,
).distinct()

enum class PronunciationProviderOption(
    val id: String,
    val label: String,
    val detail: String,
    val labelTh: String,
    val detailTh: String,
) {
    AI_PHONETICS(
        "ai_phonetics",
        "AI Phonetics (Local LLM)",
        "Uses Local LLM (gemma4:e2b) for natural syllable reading & submits to Firebase review",
        "Local LLM ล้วน (AI Phonetics)",
        "บังคับใช้ Local LLM (gemma4:e2b) สร้างคำอ่านพยางค์ภาษาอังกฤษ และส่งขึ้น Firebase รออนุมัติ",
    ),
    GOOGLE_ROMANIZATION(
        "google_romanization",
        "Firebase Approved -> Romanization Engine",
        "Uses Admin-approved Firebase pronunciation if available, else fast CPU Romanization (no LLM)",
        "คลัง Firebase (Approved) -> ถอดเสียงเร็ว CPU",
        "ดึงคำอ่านจาก Firebase ที่แอดมินอนุมัติแล้วก่อน หากยังไม่มีจะใช้ตัวถอดเสียงบน CPU ทันที (ไม่ใช้ LLM)",
    ),
    MUSIXMATCH_TRANSLIT(
        "musixmatch_translit",
        "Musixmatch Transliteration",
        "Curated syllable-spaced karaoke reading",
        "คำอ่าน Musixmatch (คาราโอเกะ)",
        "ดึงคำอ่านที่แบ่งพยางค์ไว้แล้วจากคลัง Musixmatch (เฉพาะเพลงที่มีข้อมูล)",
    ),
    ;

    @Composable fun localizedLabel(): String = uiText(labelTh, label)
    @Composable fun localizedDetail(): String = uiText(detailTh, detail)

    companion object {
        fun fromId(id: String?): PronunciationProviderOption =
            entries.firstOrNull { it.id == id } ?: AI_PHONETICS
    }
}

enum class TranslationProviderOption(
    val id: String,
    val label: String,
    val detail: String,
    val labelTh: String,
    val detailTh: String,
) {
    AI_CONTEXT(
        "ai_context",
        "Local LLM Only (Gemma 4 E2B)",
        "Translates with Local LLM (gemma4:e2b) & uploads to Firebase pending admin approval",
        "ใช้ Local LLM ล้วน (Gemma 4 E2B)",
        "บังคับแปลด้วย Local LLM (gemma4:e2b) พร้อมส่งคำแปลขึ้น Firebase รอแอดมิน Approve",
    ),
    CURATED_MUSIXMATCH(
        "curated_musixmatch",
        "Firebase Approved -> Google Translate",
        "Uses Admin-approved Firebase lyrics first (no LLM needed), else falls back to Google Translate",
        "คลัง Firebase (Approved) -> Google Translate",
        "ดึงคำแปลจาก Firebase ที่แอดมิน Approve แล้วมาใช้ทันทีโดยไม่ต้องใช้ LLM หากยังไม่มีจะสลับเป็น Google Translate",
    ),
    GOOGLE_TRANSLATE(
        "google_translate",
        "Google Translate (Internet Only)",
        "Direct multi-language translation via Google Translate",
        "Google Translate อย่างเดียว (อินเทอร์เน็ต)",
        "แปลตรงผ่าน Google Translate ทางอินเทอร์เน็ตโดยไม่ใช้คลังหรือ AI ในเครื่อง",
    ),
    ;

    @Composable fun localizedLabel(): String = uiText(labelTh, label)
    @Composable fun localizedDetail(): String = uiText(detailTh, detail)

    companion object {
        fun fromId(id: String?): TranslationProviderOption =
            entries.firstOrNull { it.id == id } ?: AI_CONTEXT
    }
}

data class LyricsPrefs(
    val lyricsSource: LyricsSource? = null, // null = Auto (Word-by-Word First)
    val pronunciationProvider: PronunciationProviderOption = PronunciationProviderOption.AI_PHONETICS,
    val translationProvider: TranslationProviderOption = TranslationProviderOption.AI_CONTEXT,
    val translationLang: String = "th",
    val aiProvider: AiProvider = AiProvider.GEMINI,
    val aiApiKey: String = "",
)

object LyricsPrefsStore {
    private val file = File(System.getProperty("user.home"), ".zenith_pc_lyrics_prefs.properties")

    fun load(): LyricsPrefs {
        val props = Properties()
        if (file.exists()) {
            runCatching { file.inputStream().use { props.load(it) } }
        }
        val srcName: String? = props.getProperty("lyrics_source")
        val src = if (srcName.isNullOrBlank() || srcName == "AUTO") null else LyricsSource.entries.firstOrNull { it.name == srcName }
        val pronId: String? = props.getProperty("pronunciation_provider")
        val pron = PronunciationProviderOption.fromId(pronId)
        val transId: String? = props.getProperty("translation_provider")
        val trans = TranslationProviderOption.fromId(transId)
        val lang: String = props.getProperty("translation_lang")?.takeIf { it.isNotBlank() } ?: "th"
        val aiProvId: String = props.getProperty("ai_provider") ?: ""
        val aiProv = AiProvider.fromId(aiProvId) ?: AiProvider.GEMINI
        val rawAiKey: String = props.getProperty("ai_api_key") ?: ""
        val aiKey: String = SpotifyClient.decryptSecret(rawAiKey)
        val prefs = LyricsPrefs(src, pron, trans, lang, aiProv, aiKey)
        // Auto-migrate legacy plaintext AI API keys to AES-256-GCM encrypted storage
        if (rawAiKey.isNotBlank() && !rawAiKey.startsWith("enc:")) {
            save(prefs)
        }
        applyAiConfig(prefs)
        return prefs
    }

    fun save(prefs: LyricsPrefs) {
        applyAiConfig(prefs)
        runCatching {
            val props = Properties().apply {
                setProperty("lyrics_source", prefs.lyricsSource?.name ?: "AUTO")
                setProperty("pronunciation_provider", prefs.pronunciationProvider.id)
                setProperty("translation_provider", prefs.translationProvider.id)
                setProperty("translation_lang", prefs.translationLang)
                setProperty("ai_provider", prefs.aiProvider.id)
                setProperty("ai_api_key", SpotifyClient.encryptSecret(prefs.aiApiKey))
            }
            file.outputStream().use { props.store(it, "Zenith Desktop Lyrics Preferences") }
            SpotifyClient.restrictFileToOwner(file)
        }
    }

    fun applyAiConfig(prefs: LyricsPrefs, forceDisableAi: Boolean = false) {
        val keys = parseAiKeys(prefs.aiApiKey)
        val enable = !forceDisableAi &&
            prefs.translationProvider == TranslationProviderOption.AI_CONTEXT &&
            keys.isNotEmpty()
        AiLyricsTranslator.configProvider = {
            AiTranslateConfig(
                enabled = enable,
                providers = AiProvider.entries.map { p ->
                    AiProviderConfig(
                        provider = p,
                        enabled = (p == prefs.aiProvider),
                        keys = if (p == prefs.aiProvider) keys else emptyList(),
                    )
                },
            )
        }
    }
}

/**
 * Dynamic audio status badge centered below the scrubber:
 * - Mixing: animated pulsing equalizer bars + "Mixing"
 * - Spatial Audio: SurroundSound icon + "Spatial <layout>" (e.g. "Spatial 5.1")
 * - Audio Quality: clean quality bars + "High" / "Medium" / "Low"
 */
@Composable
fun DynamicAudioStatusBadge(
    isMixing: Boolean,
    pendingMixTitle: String?,
    mixProgress: Float,
    spatialEnabled: Boolean,
    stemsReady: Boolean,
    playable: Boolean,
    vocalVolume: Float,
    singExpanded: Boolean,
    spatialLayout: String = "5.1",
    audioQuality: String = "High",
    onClick: () -> Unit,
) {
    val inf = rememberInfiniteTransition()
    val pulse by inf.animateFloat(
        initialValue = 0.55f,
        targetValue = 1.0f,
        animationSpec = infiniteRepeatable(tween(900, easing = LinearEasing), RepeatMode.Reverse),
    )
    val waveShift by inf.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(1100, easing = LinearEasing), RepeatMode.Restart),
    )

    val label = when {
        pendingMixTitle != null -> "Preparing Mix"
        isMixing -> "Mixing · ${(mixProgress * 100).toInt()}%"
        spatialEnabled -> "Surround $spatialLayout"
        singExpanded -> "Sing · ${(vocalVolume * 100).toInt()}%"
        else -> audioQuality
    }

    val bgColor by animateColorAsState(
        when {
            pendingMixTitle != null || isMixing -> Color(0xCCFA243C).copy(alpha = 0.45f + pulse * 0.40f)
            spatialEnabled -> Color(0x45FFFFFF)
            else -> Color(0x28FFFFFF)
        }
    )

    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(7.dp))
            .background(bgColor)
            .border(
                width = 0.75.dp,
                color = if (isMixing || pendingMixTitle != null) Color(0x99FA243C) else Color.White.copy(alpha = if (spatialEnabled) 0.32f else 0.16f),
                shape = RoundedCornerShape(7.dp),
            )
            .pointerHoverIcon(PointerIcon.Hand)
            .clickable(onClick = onClick)
            .padding(horizontal = 9.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        when {
            pendingMixTitle != null || isMixing -> {
                // Animated DJ mixing spectrum bars (refMixingAnimation)
                Canvas(modifier = Modifier.size(width = 14.dp, height = 11.dp)) {
                    val bars = 3
                    val barW = size.width / (bars * 2f - 1f)
                    for (i in 0 until bars) {
                        val phase = (waveShift + i * 0.31f) % 1f
                        val frac = 0.35f + 0.65f * kotlin.math.abs(kotlin.math.sin(phase * Math.PI)).toFloat()
                        val topY = size.height * (1f - frac)
                        drawLine(
                            color = Color.White,
                            start = Offset(i * barW * 2f + barW / 2f, size.height),
                            end = Offset(i * barW * 2f + barW / 2f, topY),
                            strokeWidth = barW,
                            cap = StrokeCap.Round,
                        )
                    }
                }
            }
            spatialEnabled -> {
                Icon(
                    Icons.Rounded.SurroundSound,
                    contentDescription = "Spatial Audio",
                    tint = Color.White.copy(alpha = 0.75f + 0.25f * pulse),
                    modifier = Modifier.size(13.dp),
                )
            }
            else -> {
                // Clean 3-bar audio quality indicator (Low = 1 bar, Medium = 2 bars, High = 3 bars)
                val litBars = when (audioQuality.lowercase()) {
                    "low" -> 1
                    "medium" -> 2
                    else -> 3
                }
                Canvas(modifier = Modifier.size(width = 13.dp, height = 10.dp)) {
                    val bars = 3
                    val barW = size.width / (bars * 2f - 1f)
                    for (i in 0 until bars) {
                        val frac = 0.42f + i * 0.29f
                        val topY = size.height * (1f - frac)
                        val barAlpha = if (i < litBars) {
                            if (stemsReady) 0.92f else 0.80f
                        } else {
                            if (playable) 0.28f else 0.20f
                        }
                        drawLine(
                            color = Color.White.copy(alpha = barAlpha),
                            start = Offset(i * barW * 2f + barW / 2f, size.height),
                            end = Offset(i * barW * 2f + barW / 2f, topY),
                            strokeWidth = barW,
                            cap = StrokeCap.Round,
                        )
                    }
                }
            }
        }
        Text(
            text = label,
            color = Color.White.copy(alpha = if (spatialEnabled || isMixing) 0.98f else 0.88f),
            fontSize = 10.5.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
        )
    }
}

/**
 * Word-by-Word / Syllable-Synced Apple Music Karaoke Lyrics View for Desktop PC.
 * Uses smooth character-level progressive lighting from [LyricWord.charsSungAt]
 * and enforces a 76.dp right-hand safe zone so lyrics never collide with Sing / Translate buttons.
 */
@Composable
fun AppleWordSyncedLyricsView(
    lines: List<LyricLine>,
    romanized: List<LyricLine>,
    translated: List<LyricLine>,
    loading: Boolean,
    sourceLabel: String?,
    positionMsProvider: () -> Long,
    onSeekMs: (Long) -> Unit,
    onProviderClick: () -> Unit,
) {
    if (loading) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            CircularProgressIndicator(color = Color.White.copy(alpha = 0.85f), strokeWidth = 2.dp)
        }
        return
    }
    if (lines.isEmpty()) {
        Box(Modifier.fillMaxSize().padding(end = 76.dp), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("No synced lyrics available", color = Color.White.copy(alpha = 0.55f), fontSize = 18.sp)
                TextButton(onClick = onProviderClick, modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)) {
                    Text("Switch Lyrics Provider", color = Color(0xFFFA243C), fontWeight = FontWeight.SemiBold)
                }
            }
        }
        return
    }

    val hasSyncedTiming = remember(lines) {
        lines.any { it.timeMs > 0L || it.isWordSynced }
    }

    // Isolate active line index behind derivedStateOf so LazyColumn NEVER recomposes 120x/sec
    val activeIdx by remember(lines, hasSyncedTiming) {
        derivedStateOf {
            if (!hasSyncedTiming) return@derivedStateOf -1
            val pos = positionMsProvider()
            var idx = -1
            for (i in lines.indices) {
                if (lines[i].timeMs <= pos) idx = i else break
            }
            idx
        }
    }
    val listState = rememberLazyListState()
    LaunchedEffect(lines, hasSyncedTiming) {
        if (!hasSyncedTiming) {
            runCatching { listState.scrollToItem(0) }
        }
    }
    LaunchedEffect(activeIdx, hasSyncedTiming) {
        if (hasSyncedTiming && activeIdx >= 0) {
            val viewH = listState.layoutInfo.viewportSize.height
            val centerOffset = if (viewH > 0) -(viewH / 3) else 0
            runCatching { listState.animateScrollToItem(activeIdx, scrollOffset = centerOffset) }
        }
    }

    val gfxCfg = LocalPcGraphicsConfig.current
    val wordMotionEnabled = gfxCfg.lyricWordMotion
    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(top = 92.dp, bottom = 124.dp, end = 78.dp),
        verticalArrangement = Arrangement.spacedBy(0.dp),
    ) {
        val firstSung = lines.firstOrNull()
        if (hasSyncedTiming && firstSung != null && !firstSung.isGap && firstSung.timeMs >= 2400L) {
            item(key = "intro_gap_dots") {
                val introActive by remember(firstSung.timeMs) {
                    derivedStateOf { positionMsProvider() < firstSung.timeMs }
                }
                MobileLyricGapDots(
                    startMs = 0L,
                    endMs = firstSung.timeMs,
                    isActive = introActive,
                    blur = 0.dp,
                    lineAlpha = 1f,
                    positionMsProvider = positionMsProvider,
                    onClick = { onSeekMs(0L) },
                )
            }
        }

        itemsIndexed(lines, key = { idx, ln -> "${idx}_${ln.timeMs}" }) { i, line ->
            val isActive = hasSyncedTiming && i == activeIdx
            val dist = if (activeIdx >= 0) kotlin.math.abs(i - activeIdx) else i
            val falloffAlpha = if (!hasSyncedTiming) {
                0.88f
            } else {
                when {
                    isActive -> 1f
                    dist == 1 -> 0.78f
                    dist == 2 -> 0.64f
                    dist == 3 -> 0.50f
                    else -> 0.36f
                }.let { base -> if (activeIdx >= 0 && i < activeIdx) (base * 0.72f).coerceAtLeast(0.24f) else base }
            }
            val lineAlpha by animateFloatAsState(
                targetValue = falloffAlpha,
                animationSpec = spring(dampingRatio = 0.88f, stiffness = 260f),
            )
            val lineScale by animateFloatAsState(
                targetValue = if (!hasSyncedTiming || isActive) 1.0f else 0.965f,
                animationSpec = spring(dampingRatio = 0.82f, stiffness = 320f),
            )
            val lineBlur by animateDpAsState(
                targetValue = if (!hasSyncedTiming || !gfxCfg.enableDynamicBlur || isActive || activeIdx < 0) {
                    0.dp
                } else {
                    when (dist) {
                        1 -> 0.5.dp
                        2 -> 1.1.dp
                        else -> 1.7.dp
                    }
                },
                animationSpec = tween(260),
            )

            if (line.isGap) {
                if (!hasSyncedTiming) {
                    Spacer(Modifier.height(14.dp))
                    return@itemsIndexed
                }
                val until = lines.getOrNull(i + 1)?.timeMs ?: (line.timeMs + 4500L)
                MobileLyricGapDots(
                    startMs = line.timeMs,
                    endMs = until,
                    isActive = isActive,
                    blur = lineBlur,
                    lineAlpha = lineAlpha,
                    positionMsProvider = positionMsProvider,
                    onClick = { onSeekMs(line.timeMs) },
                )
                return@itemsIndexed
            }

            val romText = romanized.getOrNull(i)?.text?.takeIf { it.isNotBlank() && it != line.text }
            val transText = translated.getOrNull(i)?.text?.takeIf { it.isNotBlank() && it != line.text }
            val estEndMs = line.sungUntilMs ?: line.words.lastOrNull()?.endMs ?: (line.timeMs + 3200L)
            val nextLine = lines.getOrNull(i + 1)
            val hasImplicitGap = hasSyncedTiming && nextLine != null && !nextLine.isGap && (nextLine.timeMs - estEndMs) >= 2400L
            val inImplicitGap by remember(i, estEndMs, nextLine?.timeMs, hasSyncedTiming) {
                derivedStateOf {
                    if (!hasImplicitGap || nextLine == null) false
                    else {
                        val pos = positionMsProvider()
                        pos in estEndMs until nextLine.timeMs
                    }
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 22.dp)
                    .scale(lineScale)
                    .then(if (lineBlur > 0.2.dp) Modifier.blur(lineBlur) else Modifier)
                    .then(
                        if (hasSyncedTiming) {
                            Modifier
                                .pcHoverHighlight(RoundedCornerShape(12.dp), Color.White.copy(alpha = 0.06f))
                                .clickable { onSeekMs(line.timeMs) }
                        } else {
                            Modifier
                        }
                    )
                    .padding(horizontal = 6.dp, vertical = 4.dp),
                verticalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                if (isActive && line.words.isNotEmpty()) {
                    AnimatedWordLiftLine(
                        line = line,
                        positionMsProvider = positionMsProvider,
                        fontSize = 34.sp,
                        lineHeight = 42.sp,
                        fontWeight = FontWeight.Bold,
                        inactiveAlpha = 0.40f,
                        enableWordLift = wordMotionEnabled,
                    )
                } else {
                    Text(
                        text = line.text,
                        color = Color.White.copy(alpha = lineAlpha),
                        fontSize = if (isActive) 34.sp else 28.sp,
                        lineHeight = if (isActive) 42.sp else 36.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }

                if (romText != null) {
                    Text(
                        text = romText,
                        color = Color.White.copy(alpha = lineAlpha * 0.72f),
                        fontSize = if (isActive) 18.sp else 15.sp,
                        lineHeight = 24.sp,
                        fontWeight = FontWeight.Medium,
                    )
                }
                if (transText != null) {
                    Text(
                        text = transText,
                        color = Color.White.copy(alpha = lineAlpha * 0.76f),
                        fontSize = if (isActive) 18.sp else 15.sp,
                        lineHeight = 24.sp,
                        fontWeight = FontWeight.Normal,
                    )
                }

                if (hasImplicitGap && nextLine != null) {
                    MobileLyricGapDots(
                        startMs = estEndMs,
                        endMs = nextLine.timeMs,
                        isActive = inImplicitGap,
                        blur = 0.dp,
                        lineAlpha = 1f,
                        positionMsProvider = positionMsProvider,
                        onClick = { onSeekMs(estEndMs) },
                    )
                }
            }
        }

        if (sourceLabel != null || !hasSyncedTiming) {
            item {
                Row(
                    modifier = Modifier.padding(top = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    if (sourceLabel != null) {
                        Row(
                            modifier = Modifier
                                .pcHoverHighlight(RoundedCornerShape(8.dp))
                                .clickable(onClick = onProviderClick)
                                .padding(horizontal = 6.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Icon(Icons.Rounded.Subtitles, contentDescription = null, tint = Color.White.copy(alpha = 0.5f), modifier = Modifier.size(15.dp))
                            Text(
                                if (hasSyncedTiming) "Lyrics by $sourceLabel (Click to switch)" else "Plain lyrics by $sourceLabel (Click to switch)",
                                color = Color.White.copy(alpha = 0.48f),
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium,
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * Exact Desktop port of Mobile Zenith's Apple Music 3-dot instrumental break indicator (`PlayerLyrics.kt` `line.isGap`):
 * Smoothly swells open while waiting in an intro/interlude break, fills left-to-right across the pause,
 * and collapses to 0.dp when singing starts/resumes so there is never empty dead space.
 */
@Composable
private fun MobileLyricGapDots(
    startMs: Long,
    endMs: Long,
    isActive: Boolean,
    blur: Dp,
    lineAlpha: Float,
    positionMsProvider: () -> Long,
    onClick: () -> Unit,
) {
    val swell by animateFloatAsState(
        targetValue = if (isActive) 1f else 0f,
        animationSpec = tween(
            durationMillis = if (isActive) 400 else 350,
            easing = AppleCoverEasing,
        ),
    )
    if (swell <= 0.01f && !isActive) return

    val dotSize = 13.dp
    val dotGap = 6.dp
    Box(
        contentAlignment = Alignment.CenterStart,
        modifier = Modifier
            .height(44.dp * swell)
            .clipToBounds(),
    ) {
        Box(
            modifier = Modifier
                .then(if (blur > 0.2.dp) Modifier.blur(blur) else Modifier)
                .clip(RoundedCornerShape(10.dp))
                .pointerHoverIcon(PointerIcon.Hand)
                .clickable(enabled = isActive, onClick = onClick)
                .padding(horizontal = 8.dp, vertical = 6.dp)
                .size(width = dotSize * 3 + dotGap * 2, height = dotSize)
                .graphicsLayer {
                    val grow = 0.76f + (1f - 0.76f) * swell
                    scaleX = grow
                    scaleY = grow
                    transformOrigin = TransformOrigin(0f, 0.5f)
                    alpha = lineAlpha * swell
                }
                .drawBehind {
                    val span = (endMs - startMs).coerceAtLeast(1L)
                    val through = ((positionMsProvider() - startMs).toFloat() / span).coerceIn(0f, 1f)
                    val radius = dotSize.toPx() / 2f
                    val stride = (dotSize + dotGap).toPx()
                    repeat(3) { dot ->
                        val lit = (through * 3f - dot).coerceIn(0f, 1f)
                        drawCircle(
                            color = Color.White.copy(alpha = 0.25f + 0.75f * lit),
                            radius = radius,
                            center = Offset(radius + dot * stride, size.height / 2f),
                        )
                    }
                },
        )
    }
}

@Composable
fun LyricsProviderPickerDialog(
    selected: LyricsSource?,
    activeLoadedSource: LyricsSource?,
    onSelect: (LyricsSource?) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Color(0xF21C1C22),
        title = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Icons.Rounded.Subtitles, contentDescription = null, tint = Color(0xFFFA243C))
                Text("Select Lyrics Provider", color = Color.White, fontWeight = FontWeight.Bold)
            }
        },
        text = {
            LazyColumn(modifier = Modifier.heightIn(max = 380.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                item {
                    val autoActive = selected == null
                    ProviderChoiceRow(
                        title = "Auto (Word-by-Word First)",
                        subtitle = "Tries Apple Music / BetterLyrics / Musixmatch word-sync first, LRCLIB last",
                        badge = "WORD SYNC",
                        selected = autoActive,
                        onClick = { onSelect(null) },
                    )
                }
                itemsIndexed(LyricsSource.offered) { _, src ->
                    val isSel = selected == src
                    val badge = if (src.wordSynced) "WORD SYNC" else "LINE SYNC"
                    val sub = buildString {
                        append(src.detail)
                        if (selected == null && activeLoadedSource == src) append(" · Currently active")
                    }
                    ProviderChoiceRow(
                        title = src.label,
                        subtitle = sub,
                        badge = badge,
                        selected = isSel,
                        onClick = { onSelect(src) },
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss, modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)) {
                Text("Close", color = Color.White)
            }
        },
    )
}

@Composable
fun PronunciationProviderDialog(
    selected: PronunciationProviderOption,
    onSelect: (PronunciationProviderOption) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Color(0xF21C1C22),
        title = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Icons.Rounded.RecordVoiceOver, contentDescription = null, tint = Color(0xFFFA243C))
                Text(uiText("ผู้ให้บริการคำอ่าน (Pronunciation)", "Pronunciation Provider"), color = Color.White, fontWeight = FontWeight.Bold)
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                PronunciationProviderOption.entries.forEach { opt ->
                    ProviderChoiceRow(
                        title = opt.localizedLabel(),
                        subtitle = opt.localizedDetail(),
                        badge = if (opt == PronunciationProviderOption.AI_PHONETICS) "SMART" else null,
                        selected = selected == opt,
                        onClick = { onSelect(opt) },
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss, modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)) {
                Text(uiText("เสร็จสิ้น", "Done"), color = Color.White)
            }
        },
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TranslationProviderDialog(
    selected: TranslationProviderOption,
    selectedLang: String,
    activeTranslatorLabel: String?,
    aiProvider: AiProvider,
    aiApiKey: String,
    onSelect: (TranslationProviderOption, String, AiProvider, String) -> Unit,
    onDismiss: () -> Unit,
) {
    var curOption by remember(selected) { mutableStateOf(selected) }
    var curLang by remember(selectedLang) { mutableStateOf(selectedLang) }
    var curAi by remember(aiProvider) { mutableStateOf(aiProvider) }
    var curKey by remember(aiApiKey) { mutableStateOf(aiApiKey) }
    var customLang by remember(selectedLang) { mutableStateOf(if (WORLD_LANGUAGES.any { it.first == selectedLang }) "" else selectedLang) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Color(0xF21C1C22),
        title = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Icons.Rounded.Translate, contentDescription = null, tint = Color(0xFFFA243C))
                Column {
                    Text(uiText("ผู้ให้บริการแปลภาษา & ภาษาปลายทาง", "Translation Provider & Language"), color = Color.White, fontWeight = FontWeight.Bold)
                    if (activeTranslatorLabel != null) {
                        Text("${uiText("ตัวแปลที่ใช้งานอยู่", "Active Engine")}: $activeTranslatorLabel", color = Color(0xFF34D399), fontSize = 11.sp)
                    }
                }
            }
        },
        text = {
            LazyColumn(modifier = Modifier.heightIn(max = 420.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                item {
                    TranslationProviderOption.entries.forEach { opt ->
                        Spacer(Modifier.height(4.dp))
                        ProviderChoiceRow(
                            title = opt.localizedLabel(),
                            subtitle = opt.localizedDetail(),
                            badge = if (opt == TranslationProviderOption.AI_CONTEXT) "GEMMA4 / AUTO" else null,
                            selected = curOption == opt,
                            onClick = { curOption = opt },
                        )
                    }
                }
                item {
                    HorizontalDivider(color = Color.White.copy(alpha = 0.14f), modifier = Modifier.padding(vertical = 4.dp))
                    Text(uiText("ภาษาปลายทาง (เลือกได้ทุกภาษาทั่วโลก):", "Target Language:"), color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                }
                item {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        WORLD_LANGUAGES.forEach { (code, name) ->
                            val isSel = curLang.equals(code, ignoreCase = true)
                            FilterChip(
                                selected = isSel,
                                onClick = {
                                    curLang = code
                                    customLang = ""
                                },
                                label = { Text(name, fontSize = 11.sp) },
                            )
                        }
                    }
                }
                item {
                    OutlinedTextField(
                        value = customLang,
                        onValueChange = {
                            customLang = it
                            if (it.trim().isNotBlank()) curLang = it.trim()
                        },
                        placeholder = { Text("หรือระบุรหัสภาษาอื่น เช่น nl, sv, tr, pl...", fontSize = 11.sp) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        textStyle = LocalTextStyle.current.copy(fontSize = 12.sp, color = Color.White),
                    )
                }
                if (curOption == TranslationProviderOption.AI_CONTEXT) {
                    item {
                        HorizontalDivider(color = Color.White.copy(alpha = 0.14f), modifier = Modifier.padding(vertical = 4.dp))
                        Text(
                            uiText(
                                "ระบบจะเรียก Ollama `gemma4:e2b` ในเครื่องอัตโนมัติ (หรือ Google Translate ถ้าเครื่องไม่รองรับ) · คีย์ Cloud API ด้านล่างใส่หรือไม่ใส่ก็ได้:",
                                "Local Ollama `gemma4:e2b` runs automatically if HW meets specs (else Google Translate). Optional Cloud API Key:",
                            ),
                            color = Color(0xFFAEAEB2),
                            fontSize = 10.5.sp,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            AiProvider.entries.forEach { p ->
                                FilterChip(
                                    selected = curAi == p,
                                    onClick = { curAi = p },
                                    label = { Text(p.label, fontSize = 11.sp) },
                                )
                            }
                        }
                        OutlinedTextField(
                            value = curKey,
                            onValueChange = { curKey = it },
                            placeholder = { Text(uiText("วางคีย์ ${curAi.label} API (ไม่บังคับ)...", "Paste ${curAi.label} API key (optional)..."), fontSize = 12.sp) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                            textStyle = LocalTextStyle.current.copy(fontSize = 12.sp, color = Color.White),
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onSelect(curOption, curLang.ifBlank { "th" }, curAi, curKey) },
                modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
            ) {
                Text(uiText("บันทึกและใช้งาน", "Apply & Save"), color = Color(0xFFFA243C), fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)) {
                Text(uiText("ยกเลิก", "Cancel"), color = Color.White.copy(alpha = 0.7f))
            }
        },
    )
}

@Composable
private fun ProviderChoiceRow(
    title: String,
    subtitle: String,
    badge: String?,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .pcHoverHighlight(RoundedCornerShape(12.dp), Color.White.copy(alpha = 0.10f))
            .background(if (selected) Color(0x38FA243C) else Color(0x18FFFFFF), RoundedCornerShape(12.dp))
            .border(
                width = if (selected) 1.dp else 0.5.dp,
                color = if (selected) Color(0xFFFA243C) else Color.White.copy(alpha = 0.12f),
                shape = RoundedCornerShape(12.dp),
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(title, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (badge != null) {
                    Text(
                        badge,
                        color = if (badge.contains("WORD") || badge.contains("AI")) Color(0xFF34D399) else Color(0xFFAEAEB2),
                        fontSize = 9.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier
                            .background(Color.White.copy(alpha = 0.10f), RoundedCornerShape(4.dp))
                            .padding(horizontal = 5.dp, vertical = 1.dp),
                    )
                }
            }
            Text(subtitle, color = Color(0xFFAEAEB2), fontSize = 11.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        if (selected) {
            Icon(Icons.Rounded.Check, contentDescription = "Selected", tint = Color(0xFFFA243C), modifier = Modifier.size(18.dp))
        }
    }
}

/**
 * Shared word-by-word progressive sweep builder for both Normal Lyrics & Full-Screen Karaoke Stage.
 */
/**
 * Word-by-word glowing + floating word-lift Composable matching Android Zenith's [LyricLine.wordLift]:
 * Only the currently sung line ticks at frame rate, and words smoothly lift upward in [drawWithContent]
 * without re-measuring or recomposing surrounding lyric rows.
 */
@Composable
fun AnimatedWordLiftLine(
    line: LyricLine,
    positionMsProvider: () -> Long,
    fontSize: TextUnit,
    lineHeight: TextUnit,
    fontWeight: FontWeight,
    inactiveAlpha: Float = 0.40f,
    sungColor: Color = Color.White,
    enableWordLift: Boolean = true,
    textAlign: TextAlign = TextAlign.Start,
) {
    if (line.isWordSynced && line.words.isNotEmpty()) {
        val motionWords = remember(line) { line.toMotionWords() }
        if (motionWords.isNotEmpty()) {
            val motionStyle = remember(fontSize, lineHeight, fontWeight, textAlign) {
                TextStyle(
                    fontSize = fontSize,
                    lineHeight = lineHeight,
                    fontWeight = fontWeight,
                    textAlign = textAlign,
                )
            }
            MotionLyricLine(
                text = line.text,
                words = motionWords,
                positionProvider = positionMsProvider,
                style = motionStyle,
                inactiveColor = sungColor.copy(alpha = inactiveAlpha),
                activeColor = sungColor,
                sparkle = enableWordLift,
            )
            return
        }
    }
    var layout by remember(line) { mutableStateOf<TextLayoutResult?>(null) }
    val pos = positionMsProvider()
    val liftInset = 6.dp

    Text(
        text = buildWordSyncedText(line = line, positionMs = pos, inactiveAlpha = inactiveAlpha, sungColor = sungColor),
        fontSize = fontSize,
        lineHeight = lineHeight,
        fontWeight = fontWeight,
        textAlign = textAlign,
        onTextLayout = { layout = it },
        modifier = Modifier
            .padding(top = liftInset)
            .drawWithContent {
                val lay = layout
                if (!enableWordLift || lay == null || !line.isLifted(pos)) {
                    drawContent()
                    return@drawWithContent
                }
                val topInsetPx = liftInset.toPx()
                val peakPx = lay.layoutInput.style.fontSize.toPx() * 0.15f
                val spans = line.wordSpans

                for (visualLine in 0 until lay.lineCount) {
                    val lineStart = lay.getLineStart(visualLine)
                    val lineEnd = lay.getLineEnd(visualLine, visibleEnd = true)
                    val top = lay.getLineTop(visualLine)
                    val bottom = lay.getLineBottom(visualLine) + topInsetPx
                    var cursor = lineStart
                    var leftEdge = lay.getLineLeft(visualLine)

                    for (wIdx in line.words.indices) {
                        val span = spans.getOrNull(wIdx) ?: continue
                        val s = maxOf(span.first, lineStart)
                        val e = minOf(span.last + 1, lineEnd)
                        if (s >= e) continue
                        val lift = line.wordLift(wIdx, pos)
                        if (lift <= 0.01f) continue

                        val xFrom = runCatching { lay.getHorizontalPosition(s, usePrimaryDirection = true) }.getOrNull() ?: continue
                        val xTo = runCatching { lay.getHorizontalPosition(e, usePrimaryDirection = true) }.getOrNull() ?: continue
                        val segL = minOf(xFrom, xTo)
                        val segR = maxOf(xFrom, xTo)
                        if (segR <= segL) continue

                        if (segL > leftEdge) {
                            clipRect(left = leftEdge, top = top, right = segL, bottom = bottom) {
                                this@drawWithContent.drawContent()
                            }
                        }
                        val dy = -lift * peakPx
                        clipRect(left = segL, top = top - peakPx, right = segR, bottom = bottom) {
                            translate(top = dy) {
                                this@drawWithContent.drawContent()
                            }
                        }
                        cursor = e
                        leftEdge = segR
                    }

                    val lineRight = lay.getLineRight(visualLine)
                    if (cursor < lineEnd && leftEdge < lineRight) {
                        clipRect(left = leftEdge, top = top, right = lineRight, bottom = bottom) {
                            this@drawWithContent.drawContent()
                        }
                    }
                }
            },
    )
}

/**
 * Progressive character-level color lighting driven by [LyricWord.charsSungAt].
 */
fun buildWordSyncedText(
    line: LyricLine,
    positionMs: Long,
    inactiveAlpha: Float = 0.40f,
    sungColor: Color = Color.White,
): AnnotatedString = buildAnnotatedString {
    val spans = line.wordSpans
    var cursor = 0
    line.words.forEachIndexed { wIdx, word ->
        val span = spans.getOrNull(wIdx) ?: return@forEachIndexed
        if (span.first > cursor && span.first <= line.text.length) {
            withStyle(SpanStyle(color = Color.White.copy(alpha = inactiveAlpha))) {
                append(line.text.substring(cursor, span.first))
            }
        }
        val wStart = span.first.coerceIn(0, line.text.length)
        val wEnd = span.last.plus(1).coerceIn(wStart, line.text.length)
        val wStr = line.text.substring(wStart, wEnd)
        val charsSung = word.charsSungAt(positionMs)
        val wholeSung = charsSung.toInt().coerceIn(0, wStr.length)
        if (wholeSung > 0) {
            withStyle(SpanStyle(color = sungColor)) {
                append(wStr.substring(0, wholeSung))
            }
        }
        val frac = charsSung - wholeSung
        if (wholeSung < wStr.length) {
            val nextCharAlpha = (inactiveAlpha + (1f - inactiveAlpha) * frac).coerceIn(inactiveAlpha, 1.0f)
            withStyle(SpanStyle(color = sungColor.copy(alpha = nextCharAlpha))) {
                append(wStr.substring(wholeSung, wholeSung + 1))
            }
            if (wholeSung + 1 < wStr.length) {
                withStyle(SpanStyle(color = Color.White.copy(alpha = inactiveAlpha))) {
                    append(wStr.substring(wholeSung + 1))
                }
            }
        }
        cursor = wEnd
    }
    if (cursor < line.text.length) {
        withStyle(SpanStyle(color = Color.White.copy(alpha = inactiveAlpha))) {
            append(line.text.substring(cursor))
        }
    }
}

private data class KaraokeSlotItem(
    val origIndex: Int,
    val line: LyricLine,
    val romanized: String?,
    val translated: String?,
)

/**
 * Full-Screen Karaoke Stage (Alternating Ping-Pong Top-Left <-> Bottom-Right):
 * - Even lines stay at Top-Left, Odd lines stay at Bottom-Right (never jumps lines upward!)
 * - While one slot finishes singing, focus alternates to the opposite slot in place, and ~0.38s later
 *   the resting slot smoothly fades to the upcoming line ready to read.
 * - Giant ExtraBold typography (58.sp - 82.sp adaptive) + ● ● ● count-in indicator + optional Romanized/Thai.
 */
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
fun KaraokeLyricsStage(
    lines: List<LyricLine>,
    romanized: List<LyricLine>,
    translated: List<LyricLine>,
    loading: Boolean,
    sourceLabel: String?,
    positionMsProvider: () -> Long,
    onSeekMs: (Long) -> Unit,
    onProviderClick: () -> Unit,
) {
    if (loading) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            CircularProgressIndicator(color = Color.White.copy(alpha = 0.85f), strokeWidth = 3.dp)
        }
        return
    }
    val sungEntries = remember(lines, romanized, translated) {
        lines.mapIndexedNotNull { origIdx, line ->
            if (line.isGap || line.text.isBlank()) null
            else KaraokeSlotItem(
                origIndex = origIdx,
                line = line,
                romanized = romanized.getOrNull(origIdx)?.text?.takeIf { it.isNotBlank() && it != line.text },
                translated = translated.getOrNull(origIdx)?.text?.takeIf { it.isNotBlank() && it != line.text },
            )
        }
    }
    val hasSyncedTiming = remember(lines) {
        lines.any { it.timeMs > 0L || it.isWordSynced }
    }
    if (sungEntries.isEmpty() || !hasSyncedTiming) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    if (sungEntries.isEmpty()) "ยังไม่มีเนื้อเพลงซิงก์สำหรับโหมดคาราโอเกะ" else "เนื้อเพลงนี้ยังไม่มีเวลาซิงก์ (Plain Lyrics)",
                    color = Color.White.copy(alpha = 0.7f),
                    fontSize = 24.sp,
                    fontWeight = FontWeight.Bold,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    TextButton(onClick = onProviderClick, modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)) {
                        Text("เปลี่ยนแหล่งเนื้อเพลง (Switch Provider)", color = Color(0xFFFA243C), fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
        return
    }

    val activeIdx by remember(sungEntries) {
        derivedStateOf {
            val pos = positionMsProvider()
            var idx = -1
            for (i in sungEntries.indices) {
                if (sungEntries[i].line.timeMs <= pos) idx = i else break
            }
            idx
        }
    }

    var topSlotIdx by remember(sungEntries) { mutableStateOf(0) }
    var bottomSlotIdx by remember(sungEntries) { mutableStateOf(if (sungEntries.size > 1) 1 else -1) }
    LaunchedEffect(activeIdx, sungEntries) {
        if (activeIdx < 0) {
            topSlotIdx = 0
            bottomSlotIdx = if (sungEntries.size > 1) 1 else -1
        } else if (activeIdx % 2 == 0) {
            val jump = kotlin.math.abs(activeIdx - topSlotIdx) > 2
            topSlotIdx = activeIdx
            val nextOdd = if (activeIdx + 1 < sungEntries.size) activeIdx + 1 else -1
            if (bottomSlotIdx != nextOdd) {
                if (!jump && bottomSlotIdx in sungEntries.indices) kotlinx.coroutines.delay(380L)
                bottomSlotIdx = nextOdd
            }
        } else {
            val jump = kotlin.math.abs(activeIdx - bottomSlotIdx) > 2
            bottomSlotIdx = activeIdx
            val nextEven = if (activeIdx + 1 < sungEntries.size) activeIdx + 1 else topSlotIdx
            if (topSlotIdx != nextEven) {
                if (!jump && topSlotIdx in sungEntries.indices) kotlinx.coroutines.delay(380L)
                topSlotIdx = nextEven
            }
        }
    }

    val gapInfo by remember(sungEntries, activeIdx) {
        derivedStateOf {
            val pos = positionMsProvider()
            val nextIdx = if (activeIdx < 0) 0 else activeIdx + 1
            val nextTarget = sungEntries.getOrNull(nextIdx)?.line
            val gapBeforeNextMs = if (activeIdx < 0 && nextTarget != null) {
                (nextTarget.timeMs - pos)
            } else if (nextTarget != null) {
                val curLine = sungEntries[activeIdx].line
                val currentEstEnd = curLine.sungUntilMs ?: curLine.words.lastOrNull()?.endMs ?: (curLine.timeMs + 3200L)
                val isInstrumentalWait = pos > currentEstEnd && (nextTarget.timeMs - currentEstEnd) >= 2600L
                if (isInstrumentalWait) (nextTarget.timeMs - pos) else -1L
            } else -1L
            val showCountInDots = gapBeforeNextMs in 50L..6000L
            val dotsLit = when {
                gapBeforeNextMs <= 0L -> 0
                gapBeforeNextMs < 1100L -> 3
                gapBeforeNextMs < 2200L -> 2
                gapBeforeNextMs < 3500L -> 1
                else -> 0
            }
            Triple(gapBeforeNextMs, showCountInDots, dotsLit)
        }
    }
    val gapBeforeNextMs = gapInfo.first
    val showCountInDots = gapInfo.second
    val dotsLit = gapInfo.third
    val nextEntryIdx = if (activeIdx < 0) 0 else activeIdx + 1
    val dotsOnBottom = (nextEntryIdx < sungEntries.size) && (nextEntryIdx % 2 == 1)

    val curIdx = if (activeIdx < 0) 0 else activeIdx
    val prevIdx = if (activeIdx > 0) activeIdx - 1 else -1
    val nextIdx = if (curIdx + 1 < sungEntries.size) curIdx + 1 else -1

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .onPointerEvent(PointerEventType.Scroll) { ev ->
                val dy = ev.changes.firstOrNull()?.scrollDelta?.y ?: 0f
                val base = activeIdx.coerceAtLeast(0)
                if (dy > 0f && base + 1 < sungEntries.size) {
                    onSeekMs(sungEntries[base + 1].line.timeMs)
                } else if (dy < 0f && base > 0) {
                    onSeekMs(sungEntries[base - 1].line.timeMs)
                }
            }
            .padding(horizontal = 20.dp, vertical = 10.dp),
    ) {
        val stageFontSize: TextUnit = ((maxWidth.value * 0.082f) + 32f).coerceIn(118f, 158f).sp
        val sideFontSize: TextUnit = (stageFontSize.value * 0.48f).coerceIn(56f, 76f).sp
        val outerFontSize: TextUnit = (stageFontSize.value * 0.30f).coerceIn(34f, 48f).sp
        val wordMotionEnabled = LocalPcGraphicsConfig.current.lyricWordMotion

        Column(
            modifier = Modifier.fillMaxSize(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Spacer(Modifier.height(4.dp))

            // 5-Line Centered Karaoke Stage: smoothly glides upward as lines advance, blurring inactive lines
            AnimatedContent(
                targetState = curIdx,
                modifier = Modifier
                    .fillMaxWidth(0.97f)
                    .weight(1f),
                transitionSpec = {
                    (slideInVertically(tween(380, easing = AppleCoverEasing)) { it / 5 } +
                        fadeIn(tween(320, easing = AppleCoverEasing))) togetherWith
                        (slideOutVertically(tween(340, easing = AppleCoverEasing)) { -it / 5 } +
                            fadeOut(tween(260, easing = AppleCoverEasing)))
                },
                label = "Karaoke5LineStage",
            ) { stageCurIdx ->
                val stagePrev2Idx = if (stageCurIdx > 1 && activeIdx >= 0) stageCurIdx - 2 else -1
                val stagePrevIdx = if (stageCurIdx > 0 && activeIdx >= 0) stageCurIdx - 1 else -1
                val stageNextIdx = if (stageCurIdx + 1 < sungEntries.size) stageCurIdx + 1 else -1
                val stageNext2Idx = if (stageCurIdx + 2 < sungEntries.size) stageCurIdx + 2 else -1
                Column(
                    modifier = Modifier.fillMaxSize(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    // 1. TOP-OUTER (-2): Oldest sung line (heavily blurred & dimmed)
                    val prev2Slot = if (stagePrev2Idx in sungEntries.indices) sungEntries.getOrNull(stagePrev2Idx) else null
                    if (prev2Slot != null) {
                        Box(modifier = Modifier.fillMaxWidth().padding(bottom = 4.dp), contentAlignment = Alignment.Center) {
                            KaraokeSlotBlock(
                                item = prev2Slot,
                                isSung = false,
                                showDots = false,
                                dotsLit = 0,
                                gapBeforeNextMs = -1L,
                                fontSize = outerFontSize,
                                wordMotionEnabled = false,
                                centered = true,
                                isPastLine = true,
                                blurRadius = 3.8.dp,
                                customAlpha = 0.20f,
                                positionMsProvider = positionMsProvider,
                                onSeekMs = onSeekMs,
                            )
                        }
                    }

                    // 2. TOP (-1): Previous sung line (softly blurred)
                    Box(
                        modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        val prevSlot = if (stagePrevIdx in sungEntries.indices) sungEntries.getOrNull(stagePrevIdx) else null
                        if (prevSlot != null) {
                            KaraokeSlotBlock(
                                item = prevSlot,
                                isSung = false,
                                showDots = false,
                                dotsLit = 0,
                                gapBeforeNextMs = -1L,
                                fontSize = sideFontSize,
                                wordMotionEnabled = false,
                                centered = true,
                                isPastLine = true,
                                blurRadius = 2.2.dp,
                                positionMsProvider = positionMsProvider,
                                onSeekMs = onSeekMs,
                            )
                        } else {
                            Spacer(Modifier.height(32.dp))
                        }
                    }

                    // 3. CENTER (0): Currently singing line (Largest + razor sharp + 50% pronunciation + word-by-word animation)
                    Box(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        val curSlot = sungEntries.getOrNull(stageCurIdx)
                        if (curSlot != null) {
                            val isSungNow = activeIdx == stageCurIdx
                            KaraokeSlotBlock(
                                item = curSlot,
                                isSung = isSungNow,
                                showDots = activeIdx < 0 && showCountInDots,
                                dotsLit = dotsLit,
                                gapBeforeNextMs = gapBeforeNextMs,
                                fontSize = stageFontSize,
                                wordMotionEnabled = wordMotionEnabled,
                                centered = true,
                                isPastLine = false,
                                blurRadius = 0.dp,
                                positionMsProvider = positionMsProvider,
                                onSeekMs = onSeekMs,
                            )
                        }
                    }

                    // 4. BOTTOM (+1): Next upcoming line (softly blurred)
                    Box(
                        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        val nextSlot = if (stageNextIdx in sungEntries.indices) sungEntries.getOrNull(stageNextIdx) else null
                        if (nextSlot != null) {
                            KaraokeSlotBlock(
                                item = nextSlot,
                                isSung = false,
                                showDots = activeIdx >= 0 && showCountInDots,
                                dotsLit = dotsLit,
                                gapBeforeNextMs = gapBeforeNextMs,
                                fontSize = sideFontSize,
                                wordMotionEnabled = false,
                                centered = true,
                                isPastLine = false,
                                blurRadius = 1.6.dp,
                                positionMsProvider = positionMsProvider,
                                onSeekMs = onSeekMs,
                            )
                        } else {
                            Spacer(Modifier.height(32.dp))
                        }
                    }

                    // 5. BOTTOM-OUTER (+2): Further upcoming line (heavily blurred & dimmed)
                    val next2Slot = if (stageNext2Idx in sungEntries.indices) sungEntries.getOrNull(stageNext2Idx) else null
                    if (next2Slot != null) {
                        Box(modifier = Modifier.fillMaxWidth().padding(top = 4.dp), contentAlignment = Alignment.Center) {
                            KaraokeSlotBlock(
                                item = next2Slot,
                                isSung = false,
                                showDots = false,
                                dotsLit = 0,
                                gapBeforeNextMs = -1L,
                                fontSize = outerFontSize,
                                wordMotionEnabled = false,
                                centered = true,
                                isPastLine = false,
                                blurRadius = 3.2.dp,
                                customAlpha = 0.24f,
                                positionMsProvider = positionMsProvider,
                                onSeekMs = onSeekMs,
                            )
                        }
                    }
                }
            }

            if (sourceLabel != null) {
                Text(
                    text = "Karaoke · Lyrics by $sourceLabel · Scroll wheel or click line to jump",
                    color = Color.White.copy(alpha = 0.42f),
                    fontSize = 12.sp,
                    modifier = Modifier
                        .align(Alignment.CenterHorizontally)
                        .clickable(onClick = onProviderClick)
                        .padding(4.dp),
                )
            }
        }
    }
}

@Composable
private fun KaraokeSlotBlock(
    item: KaraokeSlotItem,
    isSung: Boolean,
    showDots: Boolean,
    dotsLit: Int,
    gapBeforeNextMs: Long,
    fontSize: TextUnit,
    wordMotionEnabled: Boolean,
    centered: Boolean = true,
    isPastLine: Boolean = false,
    blurRadius: Dp = 0.dp,
    customAlpha: Float? = null,
    positionMsProvider: () -> Long,
    onSeekMs: (Long) -> Unit,
) {
    val targetAlpha = customAlpha ?: when {
        isSung -> 1f
        isPastLine -> 0.34f
        else -> 0.46f
    }
    val slotAlpha by animateFloatAsState(
        targetValue = targetAlpha,
        animationSpec = tween(260, easing = AppleCoverEasing),
    )
    val slotScale by animateFloatAsState(
        targetValue = if (isSung) 1f else 0.94f,
        animationSpec = spring(dampingRatio = 0.84f, stiffness = 300f),
    )
    val animBlur by animateDpAsState(
        targetValue = blurRadius,
        animationSpec = tween(260, easing = AppleCoverEasing),
    )
    val textAlign = if (centered) TextAlign.Center else TextAlign.Start
    // Pronunciation strictly 50% of main lyric size in Karaoke mode only
    val subSize = (fontSize.value * 0.50f).coerceIn(18f, 79f).sp
    val transSize = (fontSize.value * 0.42f).coerceIn(14f, 64f).sp
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .scale(slotScale)
            .then(if (animBlur > 0.2.dp) Modifier.blur(animBlur) else Modifier)
            .clickable(
                interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() },
                indication = null,
            ) { onSeekMs(item.line.timeMs) }
            .padding(horizontal = 16.dp, vertical = 10.dp),
        horizontalAlignment = if (centered) Alignment.CenterHorizontally else Alignment.Start,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (showDots) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                repeat(3) { d ->
                    val lit = d < dotsLit
                    Box(
                        modifier = Modifier
                            .size(if (lit) 15.dp else 11.dp)
                            .clip(CircleShape)
                            .background(if (lit) AppleRed else Color.White.copy(alpha = 0.28f)),
                    )
                }
                if (gapBeforeNextMs > 0L) {
                    Text(
                        "เตรียมร้อง ${(gapBeforeNextMs / 1000.0).coerceAtLeast(0.1).let { "%.1fs".format(it) }}",
                        color = Color.White.copy(alpha = 0.68f),
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
        }

        if (isSung && item.line.words.isNotEmpty()) {
            AnimatedWordLiftLine(
                line = item.line,
                positionMsProvider = positionMsProvider,
                fontSize = fontSize,
                lineHeight = fontSize * 1.14f,
                fontWeight = FontWeight.ExtraBold,
                inactiveAlpha = 0.42f,
                sungColor = Color.White,
                enableWordLift = wordMotionEnabled,
                textAlign = textAlign,
            )
        } else {
            Text(
                text = item.line.text,
                color = Color.White.copy(alpha = slotAlpha),
                fontSize = fontSize,
                lineHeight = fontSize * 1.14f,
                fontWeight = FontWeight.ExtraBold,
                textAlign = textAlign,
            )
        }

        item.romanized?.let { rom ->
            Text(
                text = rom,
                color = Color.White.copy(alpha = if (isSung) 0.78f else 0.34f),
                fontSize = subSize,
                lineHeight = subSize * 1.3f,
                fontWeight = FontWeight.SemiBold,
                textAlign = textAlign,
            )
        }
        item.translated?.let { trans ->
            Text(
                text = trans,
                color = Color(0xFFFFD5DC).copy(alpha = if (isSung) 0.88f else 0.38f),
                fontSize = transSize,
                lineHeight = transSize * 1.35f,
                fontWeight = FontWeight.Medium,
                textAlign = textAlign,
            )
        }
    }
}
