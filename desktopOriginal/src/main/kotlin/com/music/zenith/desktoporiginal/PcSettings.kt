package com.music.zenith.desktoporiginal

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.io.File
import java.util.Properties

/**
 * Runtime Liquid Glass & Render parameters read inside `LiquidGlassDesktop.kt` and `NowPlayingView.kt`.
 */
data class PcGraphicsConfig(
    val enableDynamicBlur: Boolean = true,
    val blurScale: Float = 0.85f,
    val hazeInputScale: Float = 0.28f,
    val enableBgMotion: Boolean = true,
    val lyricWordMotion: Boolean = true,
)

val LocalPcGraphicsConfig = compositionLocalOf { PcGraphicsConfig() }

enum class PerformanceProfile(
    val id: String,
    val label: String,
    val detail: String,
    val hazeInputScale: Float,
    val enableDynamicBlur: Boolean,
    val blurStrength: Float,
    val enableBgMotion: Boolean,
    val lyricWordMotion: Boolean,
) {
    ULTRA(
        id = "ultra",
        label = "Ultra (120+ FPS)",
        detail = "Full Liquid Glass + high-res Haze + background motion & word-lift lyrics",
        hazeInputScale = 0.40f,
        enableDynamicBlur = true,
        blurStrength = 1.0f,
        enableBgMotion = true,
        lyricWordMotion = true,
    ),
    BALANCED(
        id = "balanced",
        label = "Balanced",
        detail = "Smooth 0.28x glass scale + word-lift lyrics with low GPU overhead",
        hazeInputScale = 0.28f,
        enableDynamicBlur = true,
        blurStrength = 0.80f,
        enableBgMotion = true,
        lyricWordMotion = true,
    ),
    LITE(
        id = "lite",
        label = "Reduce Blur & Motion",
        detail = "Frosted solid glass (no live blur pass) + static backdrop for maximum FPS",
        hazeInputScale = 0.20f,
        enableDynamicBlur = false,
        blurStrength = 0.0f,
        enableBgMotion = false,
        lyricWordMotion = true,
    ),
    ;

    companion object {
        fun fromId(id: String?): PerformanceProfile = entries.firstOrNull { it.id == id } ?: BALANCED
    }
}

enum class AutoMixStylePreset(
    val id: String,
    val label: String,
    val detail: String,
    val autoDurationSec: Double,
    val manualDurationSec: Double,
) {
    DYNAMIC(
        "dynamic",
        "Dynamic (Auto)",
        "Recommended · ปรับเวลา Mix อัตโนมัติตาม BPM (16s เมื่อจังหวะเข้ากัน / 5s เมื่อต่างจังหวะ)",
        0.0,
        5.5,
    ),
    QUICK("quick", "Quick (6s)", "Fix 6s · เปลี่ยนเพลงสั้นกระชับคงที่", 6.0, 4.0),
    BALANCED("balanced", "Balanced (12s)", "Fix 12s · ความยาวกลางคงที่", 12.0, 6.0),
    LONG_DJ("long_dj", "Long Blend (22s)", "Fix 22s · เกลี่ยยาวคงที่", 22.0, 8.0),
    ;

    companion object {
        fun fromId(id: String?): AutoMixStylePreset = entries.firstOrNull { it.id == id } ?: DYNAMIC
    }
}

data class PcSettingsState(
    val performanceProfile: PerformanceProfile = PerformanceProfile.BALANCED,
    val enableDynamicBlur: Boolean = true,
    val glassBlurStrength: Float = 0.80f,
    val hazeInputScale: Float = 0.28f,
    val reduceAnimation: Boolean = false,
    val lyricWordMotion: Boolean = true,
    val prioritizeWordSync: Boolean = true,
    val automixEnabled: Boolean = true,
    val forceMixOnTrackChange: Boolean = true,
    val automixStyle: AutoMixStylePreset = AutoMixStylePreset.DYNAMIC,
    val eqPreset: String = "Flat",
    val eqPreamp: Float = 0f,
    val eq10Gains: List<Float> = List(10) { 0f },
) {
    fun toGraphicsConfig(): PcGraphicsConfig = PcGraphicsConfig(
        enableDynamicBlur = enableDynamicBlur,
        blurScale = if (enableDynamicBlur) glassBlurStrength.coerceIn(0.15f, 1.2f) else 0f,
        hazeInputScale = hazeInputScale.coerceIn(0.18f, 0.50f),
        enableBgMotion = !reduceAnimation,
        lyricWordMotion = lyricWordMotion,
    )

    fun withProfile(profile: PerformanceProfile): PcSettingsState = copy(
        performanceProfile = profile,
        enableDynamicBlur = profile.enableDynamicBlur,
        glassBlurStrength = profile.blurStrength,
        hazeInputScale = profile.hazeInputScale,
        reduceAnimation = !profile.enableBgMotion,
        lyricWordMotion = profile.lyricWordMotion,
    )
}

object PcSettingsStore {
    private val file = File(System.getProperty("user.home"), ".zenith_pc_settings.properties")

    fun load(): PcSettingsState = runCatching {
        if (!file.exists()) return PcSettingsState()
        val props = Properties()
        file.inputStream().use { props.load(it) }
        val profile = PerformanceProfile.fromId(props.getProperty("performance_profile"))
        PcSettingsState(
            performanceProfile = profile,
            enableDynamicBlur = props.getProperty("enable_dynamic_blur")?.toBooleanStrictOrNull() ?: profile.enableDynamicBlur,
            glassBlurStrength = props.getProperty("glass_blur_strength")?.toFloatOrNull()?.coerceIn(0f, 1.2f) ?: profile.blurStrength,
            hazeInputScale = props.getProperty("haze_input_scale")?.toFloatOrNull()?.coerceIn(0.18f, 0.50f) ?: profile.hazeInputScale,
            reduceAnimation = props.getProperty("reduce_animation")?.toBooleanStrictOrNull() ?: !profile.enableBgMotion,
            lyricWordMotion = props.getProperty("lyric_word_motion")?.toBooleanStrictOrNull() ?: true,
            prioritizeWordSync = props.getProperty("prioritize_word_sync")?.toBooleanStrictOrNull() ?: true,
            automixEnabled = props.getProperty("automix_enabled")?.toBooleanStrictOrNull() ?: true,
            forceMixOnTrackChange = props.getProperty("force_mix_on_track_change")?.toBooleanStrictOrNull() ?: true,
            automixStyle = AutoMixStylePreset.fromId(props.getProperty("automix_style")),
            eqPreset = props.getProperty("eq_preset")?.takeIf { it.isNotBlank() } ?: "Flat",
            eqPreamp = props.getProperty("eq_preamp")?.toFloatOrNull()?.coerceIn(-12f, 12f) ?: 0f,
            eq10Gains = props.getProperty("eq_10_gains")
                ?.split(',')
                ?.mapNotNull { it.trim().toFloatOrNull()?.coerceIn(-12f, 12f) }
                ?.takeIf { it.size == 10 }
                ?: List(10) { 0f },
        )
    }.getOrDefault(PcSettingsState())

    fun save(state: PcSettingsState) {
        runCatching {
            val props = Properties().apply {
                setProperty("performance_profile", state.performanceProfile.id)
                setProperty("enable_dynamic_blur", state.enableDynamicBlur.toString())
                setProperty("glass_blur_strength", state.glassBlurStrength.toString())
                setProperty("haze_input_scale", state.hazeInputScale.toString())
                setProperty("reduce_animation", state.reduceAnimation.toString())
                setProperty("lyric_word_motion", state.lyricWordMotion.toString())
                setProperty("prioritize_word_sync", state.prioritizeWordSync.toString())
                setProperty("automix_enabled", state.automixEnabled.toString())
                setProperty("force_mix_on_track_change", state.forceMixOnTrackChange.toString())
                setProperty("automix_style", state.automixStyle.id)
                setProperty("eq_preset", state.eqPreset)
                setProperty("eq_preamp", state.eqPreamp.toString())
                setProperty("eq_10_gains", state.eq10Gains.joinToString(",") { "%.2f".format(it) })
            }
            file.outputStream().use { props.store(it, "Zenith PC Settings") }
        }
    }
}

@Composable
fun PcSettingsDialog(
    session: ZenithSessionState,
    onUpdateSettings: (PcSettingsState) -> Unit,
    onOpenLyricsProviders: () -> Unit,
    onOpenTranslationProviders: () -> Unit,
    onOpenEq: () -> Unit,
    onDismiss: () -> Unit,
) {
    val cur = session.pcSettings
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Color(0xF218181E),
        title = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Icon(Icons.Rounded.Tune, contentDescription = null, tint = AppleRed)
                Column {
                    Text("PC Settings", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 18.sp)
                    Text("Performance · Liquid Glass · AutoMix · Lyrics", color = Color(0xFF9898A2), fontSize = 11.5.sp)
                }
            }
        },
        text = {
            LazyColumn(
                modifier = Modifier.widthIn(min = 440.dp).heightIn(max = 480.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                // SECTION 1: Performance & Graphics
                item {
                    SettingsSectionCard(title = "PERFORMANCE & LIQUID GLASS", icon = Icons.Rounded.Speed) {
                        Text("Preset Profile", color = Color(0xFFD0D0D8), fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            PerformanceProfile.entries.forEach { profile ->
                                val selected = cur.performanceProfile == profile
                                SettingsChip(
                                    text = profile.label,
                                    selected = selected,
                                    modifier = Modifier.weight(1f),
                                    onClick = { onUpdateSettings(cur.withProfile(profile)) },
                                )
                            }
                        }
                        Text(cur.performanceProfile.detail, color = Color(0xFF8E8E98), fontSize = 11.sp)

                        SettingsToggleRow(
                            title = "Dynamic Liquid Glass Blur",
                            subtitle = "Off = frosted solid glass (fastest GPU frame rate)",
                            checked = cur.enableDynamicBlur,
                            onToggle = { onUpdateSettings(cur.copy(enableDynamicBlur = it)) },
                        )

                        if (cur.enableDynamicBlur) {
                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                    Text("Blur Intensity", color = Color.White.copy(alpha = 0.9f), fontSize = 12.5.sp)
                                    Text("${(cur.glassBlurStrength * 100).toInt()}%", color = AppleRed, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                }
                                Slider(
                                    value = cur.glassBlurStrength.coerceIn(0.2f, 1.2f),
                                    onValueChange = { onUpdateSettings(cur.copy(glassBlurStrength = it)) },
                                    valueRange = 0.2f..1.2f,
                                    colors = SliderDefaults.colors(thumbColor = Color.White, activeTrackColor = AppleRed),
                                )
                            }
                        }

                        SettingsToggleRow(
                            title = "Background Motion & Bass Glow",
                            subtitle = "Animated album backdrop drift & audio-reactive pulse",
                            checked = !cur.reduceAnimation,
                            onToggle = { enabled -> onUpdateSettings(cur.copy(reduceAnimation = !enabled)) },
                        )

                        SettingsToggleRow(
                            title = "Floating Word-Lift Lyrics Animation",
                            subtitle = "Words smoothly lift upward as they are sung (Apple Music style)",
                            checked = cur.lyricWordMotion,
                            onToggle = { onUpdateSettings(cur.copy(lyricWordMotion = it)) },
                        )
                    }
                }

                // SECTION 2: AutoMix (keeps engine.py AI models untouched!)
                item {
                    SettingsSectionCard(title = "AUTOMIX & DJ TRANSITIONS", icon = Icons.Rounded.GraphicEq) {
                        SettingsToggleRow(
                            title = "Enable Smart AutoMix",
                            subtitle = "Seamless Beat + 4-Stem DJ mix between tracks (Demucs v4 + Cue Engine)",
                            checked = cur.automixEnabled,
                            onToggle = { onUpdateSettings(cur.copy(automixEnabled = it)) },
                        )
                        SettingsToggleRow(
                            title = "Force Mix When Changing Track",
                            subtitle = "Immediately DJ-blend into the newly clicked/next track",
                            checked = cur.forceMixOnTrackChange,
                            onToggle = { onUpdateSettings(cur.copy(forceMixOnTrackChange = it)) },
                        )
                        Text("AutoMix Length Style (Intro 0–60s · Outro 18–60s)", color = Color(0xFFD0D0D8), fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                            AutoMixStylePreset.entries.forEach { style ->
                                SettingsChip(
                                    text = style.label,
                                    badge = if (style == AutoMixStylePreset.DYNAMIC) "Recommended" else null,
                                    selected = cur.automixStyle == style,
                                    modifier = Modifier.weight(1f),
                                    onClick = { onUpdateSettings(cur.copy(automixStyle = style)) },
                                )
                            }
                        }
                        Text(
                            text = "${cur.automixStyle.detail} · ปิด AutoMix อัตโนมัติเมื่อเปิดโหมด Sing",
                            color = if (cur.automixStyle == AutoMixStylePreset.DYNAMIC) Color(0xFF34D399) else Color(0xFF9898A2),
                            fontSize = 11.sp,
                        )
                        SettingsLinkRow(
                            title = "10-Band Equalizer & Spatial Audio",
                            subtitle = "Current EQ: ${session.eqPreset} · Spatial: ${if (session.spatialEnabled) "ON" else "OFF"}",
                            onClick = onOpenEq,
                        )
                    }
                }

                // SECTION 3: Lyrics & AI Translation
                item {
                    SettingsSectionCard(title = "LYRICS & LOCAL AI TRANSLATION", icon = Icons.Rounded.Translate) {
                        SettingsToggleRow(
                            title = "Word-by-Word Priority",
                            subtitle = "Prefer lrc.red / BiniLyrics / BetterLyrics / Unison syllable sync first",
                            checked = cur.prioritizeWordSync,
                            onToggle = { onUpdateSettings(cur.copy(prioritizeWordSync = it)) },
                        )
                        SettingsLinkRow(
                            title = "Lyrics Provider",
                            subtitle = session.lyricsPrefs.lyricsSource?.label ?: "Auto (Word-by-Word First)",
                            onClick = onOpenLyricsProviders,
                        )
                        SettingsLinkRow(
                            title = "Translation Provider",
                            subtitle = session.lyricsPrefs.translationProvider.label,
                            onClick = onOpenTranslationProviders,
                        )
                    }
                }
            }
        },
        dismissButton = {
            TextButton(
                onClick = { onUpdateSettings(PcSettingsState()) },
                modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
            ) {
                Text("Reset Defaults", color = Color(0xFF9E9EA8))
            }
        },
        confirmButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
            ) {
                Text("Done (Esc)", color = AppleRed, fontWeight = FontWeight.Bold)
            }
        },
    )
}

@Composable
private fun SettingsSectionCard(
    title: String,
    icon: ImageVector,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(Color.White.copy(alpha = 0.06f))
            .border(0.75.dp, Color.White.copy(alpha = 0.12f), RoundedCornerShape(14.dp))
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Icon(icon, contentDescription = null, tint = AppleRed, modifier = Modifier.size(15.dp))
            Text(title, color = Color(0xFFB8B8C2), fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.7.sp)
        }
        content()
    }
}

@Composable
private fun SettingsChip(
    text: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    badge: String? = null,
    onClick: () -> Unit,
) {
    Box(
        modifier = modifier
            .clip(CircleShape)
            .background(if (selected) AppleRed else Color.White.copy(alpha = 0.10f))
            .pointerHoverIcon(PointerIcon.Hand)
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 7.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = text,
                color = Color.White,
                fontSize = 11.sp,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                maxLines = 1,
            )
            if (badge != null) {
                Text(
                    text = badge,
                    color = if (selected) Color.White.copy(alpha = 0.94f) else Color(0xFF34D399),
                    fontSize = 9.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
private fun SettingsToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onToggle: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .pointerHoverIcon(PointerIcon.Hand)
            .clickable { onToggle(!checked) }
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
            Text(title, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            Text(subtitle, color = Color(0xFF9898A2), fontSize = 11.sp)
        }
        Switch(
            checked = checked,
            onCheckedChange = onToggle,
            colors = SwitchDefaults.colors(
                checkedThumbColor = Color.White,
                checkedTrackColor = AppleRed,
                uncheckedThumbColor = Color(0xFFC8C8D0),
                uncheckedTrackColor = Color.White.copy(alpha = 0.16f),
            ),
        )
    }
}

@Composable
private fun SettingsLinkRow(
    title: String,
    subtitle: String,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(Color.White.copy(alpha = 0.04f))
            .pointerHoverIcon(PointerIcon.Hand)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, color = Color.White, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
            Text(subtitle, color = Color(0xFF9898A2), fontSize = 11.sp)
        }
        Icon(Icons.Rounded.ChevronRight, contentDescription = null, tint = Color.White.copy(alpha = 0.6f), modifier = Modifier.size(18.dp))
    }
}
