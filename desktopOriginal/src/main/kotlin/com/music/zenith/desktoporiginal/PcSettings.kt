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

enum class DesktopAudioQuality(val id: String, val label: String) {
    LOW("low", "Low"),
    MEDIUM("medium", "Medium"),
    HIGH("high", "High"),
    ;

    companion object {
        fun fromId(id: String?): DesktopAudioQuality = entries.firstOrNull { it.id == id } ?: HIGH
    }
}

val SPATIAL_CHANNEL_LAYOUTS = listOf("2.1", "3.1", "4.1", "5.1", "7.1")

data class PcSettingsState(
    val performanceProfile: PerformanceProfile = PerformanceProfile.BALANCED,
    val enableDynamicBlur: Boolean = true,
    val glassBlurStrength: Float = 0.80f,
    val hazeInputScale: Float = 0.28f,
    val reduceAnimation: Boolean = false,
    val enableAnimatedCanvas: Boolean = true,
    val lyricWordMotion: Boolean = true,
    val prioritizeWordSync: Boolean = true,
    val automixEnabled: Boolean = true,
    val forceMixOnTrackChange: Boolean = true,
    val automixStyle: AutoMixStylePreset = AutoMixStylePreset.DYNAMIC,
    val smartDjEnabled: Boolean = true,
    val smartShuffleStepB: Boolean = true,
    val eqPreset: String = "Flat",
    val eqPreamp: Float = 0f,
    val eq10Gains: List<Float> = List(10) { 0f },
    val audioQuality: DesktopAudioQuality = DesktopAudioQuality.HIGH,
    val spatialEnabled: Boolean = false,
    val spatialLayout: String = "5.1",
    val enableLocalLlm: Boolean = false,
    val localLlmEndpoint: String = "http://127.0.0.1:11434",
    val localLlmModel: String = "gemma4:e2b",
    val telemetrySyncUrl: String = "https://zennith-pc-public-two.vercel.app/api/telemetry",
    val onlineSyncEnabled: Boolean = true,
    val automixFeedbackPromptEnabled: Boolean = true,
    val llmConsentMtime: Long = 0L,
    val appLanguage: AppLanguage = AppLanguage.TH,
    val appLangMtime: Long = 0L,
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
        val consent = readInstallerLlmConsent()
        val installerLang = readInstallerAppLanguage()
        if (!file.exists()) {
            val initial = PcSettingsState(
                enableLocalLlm = consent?.first ?: false,
                llmConsentMtime = consent?.second ?: 0L,
                appLanguage = installerLang?.first ?: AppLanguage.TH,
                appLangMtime = installerLang?.second ?: 0L,
            )
            if (consent != null || installerLang != null) save(initial)
            return initial
        }
        val props = Properties()
        file.inputStream().use { props.load(it) }
        val profile = PerformanceProfile.fromId(props.getProperty("performance_profile"))
        val savedConsentMtime = props.getProperty("llm_consent_mtime")?.toLongOrNull() ?: 0L
        val consentUpdated = consent != null && savedConsentMtime != consent.second
        val resolvedEnableLlm = if (consentUpdated) {
            consent!!.first
        } else {
            props.getProperty("enable_local_llm")?.toBooleanStrictOrNull() ?: false
        }
        val savedLangMtime = props.getProperty("app_lang_mtime")?.toLongOrNull() ?: 0L
        val langUpdated = installerLang != null && savedLangMtime != installerLang.second
        val resolvedLang = if (langUpdated) {
            installerLang!!.first
        } else {
            AppLanguage.fromCode(props.getProperty("app_language"))
        }
        val loaded = PcSettingsState(
            performanceProfile = profile,
            enableDynamicBlur = props.getProperty("enable_dynamic_blur")?.toBooleanStrictOrNull() ?: profile.enableDynamicBlur,
            glassBlurStrength = props.getProperty("glass_blur_strength")?.toFloatOrNull()?.coerceIn(0f, 1.2f) ?: profile.blurStrength,
            hazeInputScale = props.getProperty("haze_input_scale")?.toFloatOrNull()?.coerceIn(0.18f, 0.50f) ?: profile.hazeInputScale,
            reduceAnimation = props.getProperty("reduce_animation")?.toBooleanStrictOrNull() ?: !profile.enableBgMotion,
            enableAnimatedCanvas = props.getProperty("enable_animated_canvas")?.toBooleanStrictOrNull() ?: true,
            lyricWordMotion = props.getProperty("lyric_word_motion")?.toBooleanStrictOrNull() ?: true,
            prioritizeWordSync = props.getProperty("prioritize_word_sync")?.toBooleanStrictOrNull() ?: true,
            automixEnabled = props.getProperty("automix_enabled")?.toBooleanStrictOrNull() ?: true,
            forceMixOnTrackChange = props.getProperty("force_mix_on_track_change")?.toBooleanStrictOrNull() ?: true,
            automixStyle = AutoMixStylePreset.fromId(props.getProperty("automix_style")),
            smartDjEnabled = props.getProperty("smart_dj_enabled")?.toBooleanStrictOrNull() ?: true,
            smartShuffleStepB = props.getProperty("smart_shuffle_step_b")?.toBooleanStrictOrNull() ?: true,
            eqPreset = props.getProperty("eq_preset")?.takeIf { it.isNotBlank() } ?: "Flat",
            eqPreamp = props.getProperty("eq_preamp")?.toFloatOrNull()?.coerceIn(-12f, 12f) ?: 0f,
            eq10Gains = props.getProperty("eq_10_gains")
                ?.split(',')
                ?.mapNotNull { it.trim().toFloatOrNull()?.coerceIn(-12f, 12f) }
                ?.takeIf { it.size == 10 }
                ?: List(10) { 0f },
            audioQuality = DesktopAudioQuality.fromId(props.getProperty("audio_quality")),
            spatialEnabled = props.getProperty("spatial_enabled")?.toBooleanStrictOrNull() ?: false,
            spatialLayout = props.getProperty("spatial_layout")?.takeIf { it in SPATIAL_CHANNEL_LAYOUTS } ?: "5.1",
            enableLocalLlm = resolvedEnableLlm,
            localLlmEndpoint = props.getProperty("local_llm_endpoint")?.trim()?.takeIf { raw ->
                val uri = runCatching { java.net.URI(raw) }.getOrNull()
                val host = uri?.host?.lowercase()
                (uri?.scheme == "http" || uri?.scheme == "https") && (host == "127.0.0.1" || host == "localhost")
            } ?: "http://127.0.0.1:11434",
            localLlmModel = props.getProperty("local_llm_model")?.takeIf { it.isNotBlank() } ?: "gemma4:e2b",
            telemetrySyncUrl = props.getProperty("telemetry_sync_url")?.trim()?.takeIf { raw ->
                val uri = runCatching { java.net.URI(raw) }.getOrNull()
                uri?.scheme.equals("https", ignoreCase = true) &&
                    uri?.host.equals("zennith-pc-public-two.vercel.app", ignoreCase = true)
            } ?: "https://zennith-pc-public-two.vercel.app/api/telemetry",
            onlineSyncEnabled = props.getProperty("online_sync_enabled")?.toBooleanStrictOrNull() ?: true,
            automixFeedbackPromptEnabled = props.getProperty("automix_feedback_prompt_enabled")?.toBooleanStrictOrNull() ?: true,
            llmConsentMtime = consent?.second ?: savedConsentMtime,
            appLanguage = resolvedLang,
            appLangMtime = installerLang?.second ?: savedLangMtime,
        )
        if (consentUpdated || langUpdated) save(loaded)
        loaded
    }.getOrDefault(PcSettingsState())

    fun save(state: PcSettingsState) {
        runCatching {
            val props = Properties().apply {
                setProperty("performance_profile", state.performanceProfile.id)
                setProperty("enable_dynamic_blur", state.enableDynamicBlur.toString())
                setProperty("glass_blur_strength", state.glassBlurStrength.toString())
                setProperty("haze_input_scale", state.hazeInputScale.toString())
                setProperty("reduce_animation", state.reduceAnimation.toString())
                setProperty("enable_animated_canvas", state.enableAnimatedCanvas.toString())
                setProperty("lyric_word_motion", state.lyricWordMotion.toString())
                setProperty("prioritize_word_sync", state.prioritizeWordSync.toString())
                setProperty("automix_enabled", state.automixEnabled.toString())
                setProperty("force_mix_on_track_change", state.forceMixOnTrackChange.toString())
                setProperty("automix_style", state.automixStyle.id)
                setProperty("smart_dj_enabled", state.smartDjEnabled.toString())
                setProperty("smart_shuffle_step_b", state.smartShuffleStepB.toString())
                setProperty("eq_preset", state.eqPreset)
                setProperty("eq_preamp", state.eqPreamp.toString())
                setProperty("eq_10_gains", state.eq10Gains.joinToString(",") { "%.2f".format(it) })
                setProperty("audio_quality", state.audioQuality.id)
                setProperty("spatial_enabled", state.spatialEnabled.toString())
                setProperty("spatial_layout", state.spatialLayout)
                setProperty("enable_local_llm", state.enableLocalLlm.toString())
                setProperty("local_llm_endpoint", state.localLlmEndpoint)
                setProperty("local_llm_model", state.localLlmModel)
                setProperty("telemetry_sync_url", state.telemetrySyncUrl)
                setProperty("online_sync_enabled", state.onlineSyncEnabled.toString())
                setProperty("automix_feedback_prompt_enabled", state.automixFeedbackPromptEnabled.toString())
                setProperty("llm_consent_mtime", state.llmConsentMtime.toString())
                setProperty("app_language", state.appLanguage.code)
                setProperty("app_lang_mtime", state.appLangMtime.toString())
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
    onTestLlmApi: (String, String) -> Unit,
    onUpgradeToPro: () -> Unit,
    onDismiss: () -> Unit,
    onSetupLlm: () -> Unit = {},
    onSyncTelemetryNow: () -> Unit = {},
    onOpenStats: () -> Unit = {},
    onCheckUpdates: () -> Unit = {},
    onInstallUpdate: () -> Unit = {},
) {
    val cur = session.pcSettings
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Color(0xF218181E),
        title = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Icon(Icons.Rounded.Tune, contentDescription = null, tint = AppleRed)
                Column {
                    Text(uiText("ตั้งค่า Lyrisp PC", "Lyrisp PC Settings"), color = Color.White, fontWeight = FontWeight.Bold, fontSize = 18.sp)
                    Text(uiText("ภาษา · ประสิทธิภาพ · Liquid Glass · Spatial Audio · AutoMix", "Language · Performance · Liquid Glass · Spatial Audio · AutoMix"), color = Color(0xFF9898A2), fontSize = 11.5.sp)
                }
            }
        },
        text = {
            LazyColumn(
                modifier = Modifier.widthIn(min = 440.dp).heightIn(max = 480.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                // SECTION 00: Language / ภาษา
                item {
                    SettingsSectionCard(title = uiText("ภาษา (LANGUAGE)", "LANGUAGE / ภาษา"), icon = Icons.Rounded.Language) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            AppLanguage.entries.forEach { lang ->
                                SettingsChip(
                                    text = lang.label,
                                    selected = cur.appLanguage == lang,
                                    modifier = Modifier.weight(1f),
                                    onClick = { onUpdateSettings(cur.copy(appLanguage = lang)) },
                                )
                            }
                        }
                    }
                }

                // SECTION 0: Edition & Deluxe AI Mix Engine
                item {
                    val isDeluxe = (session.editionName.equals("deluxe", ignoreCase = true) ||
                        session.editionName.equals("pro", ignoreCase = true)) && session.proInstalled
                    SettingsSectionCard(title = "EDITION & AI MIX ENGINE", icon = Icons.Rounded.AutoAwesome) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = if (isDeluxe) "Lyrisp Deluxe (Demucs v4 + CUE-DETR)" else "Lyrisp Standard (Lite DSP Mix)",
                                    color = Color.White,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Bold,
                                )
                                Text(
                                    text = if (isDeluxe) {
                                        "Active: 4-Stem AI Separation, Sing Mode & Smart DJ (${session.deviceName})"
                                    } else {
                                        "Lightweight DSP Mix active — fast startup, low storage"
                                    },
                                    color = Color(0xFF9898A2),
                                    fontSize = 11.sp,
                                )
                            }
                            Box(
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .background(if (isDeluxe) Color(0xFF10B981).copy(alpha = 0.22f) else Color(0xFF3B82F6).copy(alpha = 0.22f))
                                    .padding(horizontal = 10.dp, vertical = 4.dp),
                            ) {
                                Text(
                                    text = if (isDeluxe) "DELUXE" else "STANDARD",
                                    color = if (isDeluxe) Color(0xFF34D399) else Color(0xFF93C5FD),
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold,
                                )
                            }
                        }
                        if (isDeluxe) {
                            Text("DJ Mix Engine Mode", color = Color(0xFFD0D0D8), fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                SettingsChip(
                                    text = "Smart DJ (AI 4-Stem)",
                                    selected = cur.smartDjEnabled,
                                    modifier = Modifier.weight(1f),
                                    onClick = { onUpdateSettings(cur.copy(smartDjEnabled = true)) },
                                )
                                SettingsChip(
                                    text = "Default DJ (Lite DSP)",
                                    selected = !cur.smartDjEnabled,
                                    modifier = Modifier.weight(1f),
                                    onClick = { onUpdateSettings(cur.copy(smartDjEnabled = false)) },
                                )
                            }
                            Text(
                                text = if (cur.smartDjEnabled) {
                                    "Smart DJ: Full 4-Stem Demucs separation & CUE-DETR phrase transitions"
                                } else {
                                    "Default DJ: Fast lightweight DSP mixing — low RAM/VRAM usage"
                                },
                                color = if (cur.smartDjEnabled) Color(0xFF34D399) else Color(0xFF9898A2),
                                fontSize = 11.sp,
                            )
                        }
                        if (!isDeluxe) {
                            Text(
                                text = "Upgrade Cost: ~3.8 GB download & disk space (PyTorch + Demucs v4 + CUE-DETR). Recommended: 16 GB RAM & GPU > 4 GB VRAM (or Apple Silicon).",
                                color = Color(0xFFFBBF24),
                                fontSize = 11.sp,
                            )
                            if (session.upgradeRunning) {
                                LinearProgressIndicator(
                                    progress = { session.upgradeProgress.coerceIn(0.05f, 1f) },
                                    modifier = Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(99.dp)),
                                    color = AppleRed,
                                    trackColor = Color.White.copy(alpha = 0.14f),
                                )
                                Text(session.upgradeStage.ifBlank { "Installing Deluxe AI packages..." }, color = Color(0xFFD0D0D8), fontSize = 11.sp)
                            } else {
                                if (!session.upgradeError.isNullOrBlank()) {
                                    Text("Error: ${session.upgradeError}", color = Color(0xFFFF6961), fontSize = 11.sp)
                                }
                                Button(
                                    onClick = onUpgradeToPro,
                                    colors = ButtonDefaults.buttonColors(containerColor = AppleRed),
                                    modifier = Modifier.fillMaxWidth().pointerHoverIcon(PointerIcon.Hand),
                                    shape = RoundedCornerShape(10.dp),
                                ) {
                                    Text("Upgrade to Deluxe (~3.8 GB)", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                                }
                            }
                        }
                    }
                }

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
                        SettingsToggleRow(
                            title = "Smart Style & Beat Shuffle (Step B)",
                            subtitle = "Deluxe BPM matching & real-time skip feedback when ranking Up Next",
                            checked = cur.smartShuffleStepB,
                            onToggle = { onUpdateSettings(cur.copy(smartShuffleStepB = it)) },
                        )
                        SettingsLinkRow(
                            title = "10-Band Equalizer & Spatial Audio",
                            subtitle = "Current EQ: ${session.eqPreset} · Spatial: ${if (cur.spatialEnabled) "ON (${cur.spatialLayout})" else "OFF"} · Quality: ${cur.audioQuality.label}",
                            onClick = onOpenEq,
                        )
                    }
                }

                // SECTION 2B: Audio Quality & Spatial Audio (2.1 - 7.1)
                item {
                    SettingsSectionCard(title = "AUDIO QUALITY & SPATIAL AUDIO", icon = Icons.Rounded.SurroundSound) {
                        Text("Streaming Audio Quality", color = Color(0xFFD0D0D8), fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            DesktopAudioQuality.entries.forEach { quality ->
                                SettingsChip(
                                    text = quality.label,
                                    selected = cur.audioQuality == quality,
                                    modifier = Modifier.weight(1f),
                                    onClick = { onUpdateSettings(cur.copy(audioQuality = quality)) },
                                )
                            }
                        }
                        Text(
                            text = when (cur.audioQuality) {
                                DesktopAudioQuality.LOW -> "Low (~96 kbps) · Data saver & fastest buffering"
                                DesktopAudioQuality.MEDIUM -> "Medium (~160 kbps) · Balanced clarity & bandwidth"
                                DesktopAudioQuality.HIGH -> "High (Best available stream) · Maximum desktop clarity"
                            },
                            color = Color(0xFF8E8E98),
                            fontSize = 11.sp,
                        )

                        SettingsToggleRow(
                            title = "Spatial Audio",
                            subtitle = "Virtual surround soundstage (${cur.spatialLayout} channel profile)",
                            checked = cur.spatialEnabled,
                            onToggle = { onUpdateSettings(cur.copy(spatialEnabled = it)) },
                        )

                        Text("Spatial Channel Layout", color = Color(0xFFD0D0D8), fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                            SPATIAL_CHANNEL_LAYOUTS.forEach { layout ->
                                SettingsChip(
                                    text = layout,
                                    selected = cur.spatialLayout == layout,
                                    modifier = Modifier.weight(1f),
                                    onClick = { onUpdateSettings(cur.copy(spatialLayout = layout)) },
                                )
                            }
                        }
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
                        SettingsToggleRow(
                            title = "Connect Local LLM API (Optional)",
                            subtitle = "Use local Ollama (${cur.localLlmModel}) for slang-aware translation when connected",
                            checked = cur.enableLocalLlm,
                            onToggle = { onUpdateSettings(cur.copy(enableLocalLlm = it)) },
                        )
                        val consentLabel = when (session.llmConsentInstalled) {
                            true -> "Installer Consent: Enabled (Gemma 4 permitted)"
                            false -> "Installer Consent: Declined (Google Translate only)"
                            null -> "Installer Consent: Not set"
                        }
                        Text(consentLabel, color = Color(0xFF9898A2), fontSize = 11.sp)
                        if (cur.enableLocalLlm) {
                            OutlinedTextField(
                                value = cur.localLlmEndpoint,
                                onValueChange = { onUpdateSettings(cur.copy(localLlmEndpoint = it)) },
                                label = { Text("Ollama API URL", fontSize = 11.sp) },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedTextColor = Color.White,
                                    unfocusedTextColor = Color.White,
                                    focusedBorderColor = AppleRed,
                                    unfocusedBorderColor = Color.White.copy(alpha = 0.22f),
                                ),
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(
                                    text = session.llmApiStatus ?: "Ready to test (${cur.localLlmModel})",
                                    color = if (session.llmApiStatus?.startsWith("Connected") == true) Color(0xFF34D399) else Color(0xFF9898A2),
                                    fontSize = 11.sp,
                                    modifier = Modifier.weight(1f).padding(end = 8.dp),
                                )
                                TextButton(
                                    onClick = { onTestLlmApi(cur.localLlmEndpoint, cur.localLlmModel) },
                                    modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
                                ) {
                                    Text("Connect / Test API", color = AppleRed, fontWeight = FontWeight.Bold, fontSize = 11.5.sp)
                                }
                            }
                            if (session.llmSetupRunning) {
                                LinearProgressIndicator(
                                    modifier = Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(99.dp)),
                                    color = AppleRed,
                                    trackColor = Color.White.copy(alpha = 0.14f),
                                )
                                Text(session.llmSetupStage.ifBlank { "Setting up Gemma 4..." }, color = Color(0xFFD0D0D8), fontSize = 11.sp)
                            } else {
                                if (session.llmSetupStage.isNotBlank()) {
                                    Text(session.llmSetupStage, color = Color(0xFF9898A2), fontSize = 11.sp)
                                }
                                Button(
                                    onClick = onSetupLlm,
                                    colors = ButtonDefaults.buttonColors(containerColor = Color.White.copy(alpha = 0.14f)),
                                    modifier = Modifier.fillMaxWidth().pointerHoverIcon(PointerIcon.Hand),
                                    shape = RoundedCornerShape(10.dp),
                                ) {
                                    Text("Pull / Setup Gemma 4 (~4.2 GB)", color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
                                }
                            }
                        }
                    }
                }

                // SECTION 4: Anonymous AutoMix Improvement Toggle
                item {
                    SettingsSectionCard(title = "AUTOMIX QUALITY & PRIVACY", icon = Icons.Rounded.BarChart) {
                        SettingsToggleRow(
                            title = "Help Improve AutoMix (Anonymous Usage Stats)",
                            subtitle = "Send anonymous transition quality & play counts to improve DJ mixing",
                            checked = cur.onlineSyncEnabled && cur.automixFeedbackPromptEnabled,
                            onToggle = { enabled ->
                                onUpdateSettings(
                                    cur.copy(
                                        onlineSyncEnabled = enabled,
                                        automixFeedbackPromptEnabled = enabled,
                                    ),
                                )
                            },
                        )
                    }
                }

                // SECTION 5: App Updates & Online Patches
                item {
                    SettingsSectionCard(title = "APP UPDATES & ONLINE PATCHES (v$APP_VERSION)", icon = Icons.Rounded.SystemUpdateAlt) {
                        Text(
                            text = session.updateCheckStatus ?: "Current version: v$APP_VERSION",
                            color = if (session.availableUpdate != null) Color(0xFF34D399) else Color(0xFF9898A2),
                            fontSize = 11.5.sp,
                        )
                        session.availableUpdate?.let { upd ->
                            Text(
                                text = "Available: v${upd.appVersion} · Patch ${upd.patchVersion}",
                                color = Color.White,
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                            if (upd.releaseNotes.isNotBlank()) {
                                Text(upd.releaseNotes, color = Color(0xFFD0D0D8), fontSize = 11.sp)
                            }
                            if (session.updateDownloading) {
                                LinearProgressIndicator(
                                    progress = { session.updateDownloadProgress.coerceIn(0.05f, 1f) },
                                    modifier = Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(99.dp)),
                                    color = AppleRed,
                                    trackColor = Color.White.copy(alpha = 0.14f),
                                )
                            }
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            OutlinedButton(
                                onClick = onCheckUpdates,
                                enabled = !session.updateDownloading,
                                modifier = Modifier.weight(1f).pointerHoverIcon(PointerIcon.Hand),
                                shape = RoundedCornerShape(10.dp),
                            ) {
                                Text("Check Updates / Patches", color = Color.White, fontSize = 12.sp)
                            }
                            if (session.availableUpdate != null) {
                                Button(
                                    onClick = onInstallUpdate,
                                    enabled = !session.updateDownloading,
                                    colors = ButtonDefaults.buttonColors(containerColor = AppleRed),
                                    modifier = Modifier.weight(1f).pointerHoverIcon(PointerIcon.Hand),
                                    shape = RoundedCornerShape(10.dp),
                                ) {
                                    Text("Update / Apply Patch", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                                }
                            }
                        }
                    }
                }

                // SECTION 6: Report Bug / Lyrics Issue
                item {
                SettingsSectionCard(title = uiText("แจ้งปัญหา / เนื้อเพลงผิด", "REPORT BUG / LYRICS ISSUE"), icon = Icons.Rounded.BugReport) {
                    var repCat by remember { mutableStateOf("bug") }
                    var repTitle by remember { mutableStateOf("") }
                    var repMsg by remember { mutableStateOf("") }
                    var repSending by remember { mutableStateOf(false) }
                    var repStatus by remember { mutableStateOf<String?>(null) }
                    val lblBug = uiText("บั๊ก/ปัญหา", "Bug")
                    val lblLyrics = uiText("เนื้อเพลงผิด", "Wrong Lyrics")
                    val lblFeature = uiText("แนะนำฟีเจอร์", "Feature")
                    val msgSentOk = uiText("ส่งรายงานสำเร็จแล้ว ขอบคุณครับ!", "Report submitted! Thank you.")
                    val msgSendFail = uiText("ส่งไม่สำเร็จ", "Failed")

                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            listOf("bug" to lblBug, "lyrics_wrong" to lblLyrics, "feature" to lblFeature).forEach { (k, label) ->
                                FilterChip(
                                    selected = repCat == k,
                                    onClick = { repCat = k },
                                    label = { Text(label, fontSize = 11.sp) },
                                )
                            }
                        }
                        OutlinedTextField(
                            value = repTitle,
                            onValueChange = { repTitle = it },
                            singleLine = true,
                            placeholder = { Text(uiText("หัวข้อปัญหา...", "Issue title..."), fontSize = 12.sp) },
                            modifier = Modifier.fillMaxWidth(),
                        )
                        OutlinedTextField(
                            value = repMsg,
                            onValueChange = { repMsg = it },
                            minLines = 2,
                            maxLines = 4,
                            placeholder = { Text(uiText("รายละเอียดเพิ่มเติม (หรือชื่อเพลงที่เนื้อไม่ตรง)...", "Details (or song name with wrong lyrics)..."), fontSize = 12.sp) },
                            modifier = Modifier.fillMaxWidth(),
                        )
                        if (repStatus != null) {
                            Text(repStatus!!, color = AppleRed, fontSize = 11.5.sp)
                        }
                        Button(
                            onClick = {
                                if (repTitle.isBlank() && repMsg.isBlank()) return@Button
                                repSending = true
                                repStatus = null
                                MissingLyricsStore.submitIssueReport(
                                    category = repCat,
                                    title = repTitle.ifBlank { repCat },
                                    message = repMsg,
                                    videoId = "",
                                    edition = if (session.isDeluxeEdition) "deluxe" else "standard",
                                ) { ok, msg ->
                                    repSending = false
                                    if (ok) {
                                        repTitle = ""
                                        repMsg = ""
                                        repStatus = msgSentOk
                                    } else {
                                        repStatus = "$msgSendFail: $msg"
                                    }
                                }
                            },
                            enabled = !repSending && (repTitle.isNotBlank() || repMsg.isNotBlank()),
                            colors = ButtonDefaults.buttonColors(containerColor = AppleRed),
                            shape = RoundedCornerShape(10.dp),
                        ) {
                            Text(if (repSending) uiText("กำลังส่ง...", "Sending...") else uiText("ส่งรายงานให้ผู้พัฒนา", "Send Report"), color = Color.White, fontSize = 12.sp)
                        }
                    }
                }
                }
            }
        },
        dismissButton = {
            TextButton(
                onClick = { onUpdateSettings(PcSettingsState()) },
                modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
            ) {
                Text(uiText("คืนค่าเริ่มต้น", "Reset Defaults"), color = Color(0xFF9E9EA8))
            }
        },
        confirmButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
            ) {
                Text(uiText("เสร็จสิ้น (Esc)", "Done (Esc)"), color = AppleRed, fontWeight = FontWeight.Bold)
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
