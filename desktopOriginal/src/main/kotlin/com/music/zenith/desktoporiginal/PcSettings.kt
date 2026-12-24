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
    val labelTh: String,
    val detail: String,
    val detailTh: String,
    val hazeInputScale: Float,
    val enableDynamicBlur: Boolean,
    val blurStrength: Float,
    val enableBgMotion: Boolean,
    val lyricWordMotion: Boolean,
) {
    ULTRA(
        id = "ultra",
        label = "Ultra",
        labelTh = "สูงสุด (Ultra)",
        detail = "Full Liquid Glass + high-res Haze + background motion & word-lift lyrics",
        detailTh = "Liquid Glass เต็มรูปแบบ + Haze ความละเอียดสูง + พื้นหลังเคลื่อนไหว & เนื้อเพลงลอยตามคำ",
        hazeInputScale = 0.40f,
        enableDynamicBlur = true,
        blurStrength = 1.0f,
        enableBgMotion = true,
        lyricWordMotion = true,
    ),
    BALANCED(
        id = "balanced",
        label = "Balanced",
        labelTh = "สมดุล",
        detail = "Smooth 0.28x glass scale + word-lift lyrics with low GPU overhead",
        detailTh = "กระจกโปร่งแสง 0.28x ลื่นไหล + เนื้อเพลงลอยตามคำ โดยใช้ GPU ต่ำ",
        hazeInputScale = 0.28f,
        enableDynamicBlur = true,
        blurStrength = 0.80f,
        enableBgMotion = true,
        lyricWordMotion = true,
    ),
    LITE(
        id = "lite",
        label = "Reduce Blur & Motion",
        labelTh = "ลดเบลอและการเคลื่อนไหว",
        detail = "Frosted solid glass (no live blur pass) + static backdrop for lowest resource usage",
        detailTh = "กระจกฝ้าทึบ (ไม่เบลอแบบเรียลไทม์) + พื้นหลังนิ่ง ประหยัดทรัพยากรสูงสุด",
        hazeInputScale = 0.20f,
        enableDynamicBlur = false,
        blurStrength = 0.0f,
        enableBgMotion = false,
        lyricWordMotion = true,
    ),
    ;

    @Composable
    fun localizedLabel(): String = uiText(labelTh, label)

    @Composable
    fun localizedDetail(): String = uiText(detailTh, detail)

    companion object {
        fun fromId(id: String?): PerformanceProfile = entries.firstOrNull { it.id == id } ?: BALANCED
    }
}

enum class AutoMixStylePreset(
    val id: String,
    val label: String,
    val labelTh: String,
    val detail: String,
    val detailTh: String,
    val autoDurationSec: Double,
    val manualDurationSec: Double,
) {
    DYNAMIC(
        "dynamic",
        "Dynamic (Auto)",
        "ไดนามิก (อัตโนมัติ)",
        "Recommended · Auto-adjusts mix duration by BPM (16s beat-matched / 5s contrasting)",
        "แนะนำ · ปรับเวลา Mix อัตโนมัติตาม BPM (16s เมื่อจังหวะเข้ากัน / 5s เมื่อต่างจังหวะ)",
        0.0,
        5.5,
    ),
    QUICK(
        "quick",
        "Quick (6s)",
        "สั้น (6s)",
        "Fixed 6s · Short, snappy track transitions",
        "คงที่ 6s · เปลี่ยนเพลงสั้นกระชับคงที่",
        6.0,
        4.0,
    ),
    BALANCED(
        "balanced",
        "Balanced (12s)",
        "สมดุล (12s)",
        "Fixed 12s · Smooth mid-length blend",
        "คงที่ 12s · ความยาวกลางคงที่",
        12.0,
        6.0,
    ),
    LONG_DJ(
        "long_dj",
        "Long Blend (22s)",
        "กลมกลืนยาว (22s)",
        "Fixed 22s · Extended DJ-style blend",
        "คงที่ 22s · เกลี่ยยาวคงที่",
        22.0,
        8.0,
    ),
    ;

    @Composable
    fun localizedLabel(): String = uiText(labelTh, label)

    @Composable
    fun localizedDetail(): String = uiText(detailTh, detail)

    companion object {
        fun fromId(id: String?): AutoMixStylePreset = entries.firstOrNull { it.id == id } ?: DYNAMIC
    }
}

enum class DesktopAudioQuality(val id: String, val label: String, val labelTh: String) {
    LOW("low", "Low", "ต่ำ"),
    MEDIUM("medium", "Medium", "กลาง"),
    HIGH("high", "High", "สูง"),
    ;

    @Composable
    fun localizedLabel(): String = uiText(labelTh, label)

    companion object {
        fun fromId(id: String?): DesktopAudioQuality = entries.firstOrNull { it.id == id } ?: HIGH
    }
}

val SPATIAL_CHANNEL_LAYOUTS = listOf("auto", "headphones", "laptop", "5.1", "7.1")

@Composable
private fun spatialLayoutLabel(layout: String): String = when (layout) {
    "auto" -> uiText("อัตโนมัติ", "Auto")
    "headphones" -> uiText("หูฟัง", "Headphones")
    "laptop" -> uiText("ลำโพง / โน้ตบุ๊ก", "Laptop")
    else -> layout
}

data class PcSettingsState(
    val performanceProfile: PerformanceProfile = PerformanceProfile.BALANCED,
    val enableDynamicBlur: Boolean = true,
    val glassBlurStrength: Float = 0.80f,
    val hazeInputScale: Float = 0.28f,
    val reduceAnimation: Boolean = false,
    val highRefreshRate120Fps: Boolean = false,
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
    val spatialLayout: String = "auto",
    val enableLocalLlm: Boolean = false,
    val localLlmEndpoint: String = "http://127.0.0.1:11434",
    val localLlmModel: String = "gemma4:e2b",
    val telemetrySyncUrl: String = "https://lyrisp.vercel.app/api/telemetry",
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
            highRefreshRate120Fps = props.getProperty("high_refresh_rate_120fps")?.toBooleanStrictOrNull() ?: false,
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
            spatialLayout = props.getProperty("spatial_layout")?.takeIf { it in SPATIAL_CHANNEL_LAYOUTS } ?: "auto",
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
                    uri?.host?.lowercase() in setOf("lyrisp.vercel.app", "zennith-pc-public-two.vercel.app")
            } ?: "https://lyrisp.vercel.app/api/telemetry",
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
                setProperty("high_refresh_rate_120fps", state.highRefreshRate120Fps.toString())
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
            val listState = androidx.compose.foundation.lazy.rememberLazyListState()
            LaunchedEffect(session.settingsScrollTarget) {
                if (session.settingsScrollTarget == "surround") {
                    listState.animateScrollToItem(4)
                    session.settingsScrollTarget = null
                }
            }
            LazyColumn(
                state = listState,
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
                    SettingsSectionCard(title = uiText("รุ่นโปรแกรม & เอ็นจิน AI MIX", "EDITION & AI MIX ENGINE"), icon = Icons.Rounded.AutoAwesome) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = if (isDeluxe) "DJ Smart Mix (Demucs v4 + CUE-DETR)" else "DJ Smart Mix (Lite DSP)",
                                    color = Color.White,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Bold,
                                )
                                Text(
                                    text = if (isDeluxe) {
                                        uiText(
                                            "พร้อมใช้งาน: แยกเสียง 4-Stem AI, โหมดร้องเพลง & Smart DJ (${session.deviceName})",
                                            "Ready: 4-Stem AI Separation, Sing Mode & Smart DJ (${session.deviceName})",
                                        )
                                    } else {
                                        uiText(
                                            "ใช้ Lite DSP น้ำหนักเบา (ยังไม่ได้ดาวน์โหลดโมเดล AI เสริม)",
                                            "Lightweight DSP active (AI 4-Stem models not downloaded yet)",
                                        )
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
                                    text = if (isDeluxe) uiText("AI พร้อมใช้", "AI READY") else uiText("LITE DSP", "LITE DSP"),
                                    color = if (isDeluxe) Color(0xFF34D399) else Color(0xFF93C5FD),
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold,
                                )
                            }
                        }
                        if (isDeluxe) {
                            Text(uiText("โหมดเอ็นจิน DJ Mix", "DJ Mix Engine Mode"), color = Color(0xFFD0D0D8), fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                SettingsChip(
                                    text = uiText("Smart DJ (AI 4-Stem)", "Smart DJ (AI 4-Stem)"),
                                    selected = cur.smartDjEnabled,
                                    modifier = Modifier.weight(1f),
                                    onClick = { onUpdateSettings(cur.copy(smartDjEnabled = true)) },
                                )
                                SettingsChip(
                                    text = uiText("DJ ปกติ (Lite DSP)", "Default DJ (Lite DSP)"),
                                    selected = !cur.smartDjEnabled,
                                    modifier = Modifier.weight(1f),
                                    onClick = { onUpdateSettings(cur.copy(smartDjEnabled = false)) },
                                )
                            }
                            Text(
                                text = if (cur.smartDjEnabled) {
                                    uiText(
                                        "Smart DJ: แยกเสียง Demucs 4-Stem เต็มรูปแบบ & ต่อเพลงตามวลี CUE-DETR",
                                        "Smart DJ: Full 4-Stem Demucs separation & CUE-DETR phrase transitions",
                                    )
                                } else {
                                    uiText(
                                        "DJ ปกติ: มิกซ์ด้วย DSP น้ำหนักเบา — ใช้ RAM/VRAM น้อย",
                                        "Default DJ: Fast lightweight DSP mixing — low RAM/VRAM usage",
                                    )
                                },
                                color = if (cur.smartDjEnabled) Color(0xFF34D399) else Color(0xFF9898A2),
                                fontSize = 11.sp,
                            )
                        }
                        if (!isDeluxe) {
                            Text(
                                text = uiText(
                                    "ขนาดอัปเกรด: ดาวน์โหลดและใช้พื้นที่ ~3.8 GB (PyTorch + Demucs v4 + CUE-DETR) แนะนำ RAM 16 GB และ GPU > 4 GB VRAM (หรือ Apple Silicon)",
                                    "Upgrade Cost: ~3.8 GB download & disk space (PyTorch + Demucs v4 + CUE-DETR). Recommended: 16 GB RAM & GPU > 4 GB VRAM (or Apple Silicon).",
                                ),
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
                                Text(session.upgradeStage.ifBlank { uiText("กำลังติดตั้งแพ็กเกจ DJ Smart Mix...", "Installing DJ Smart Mix packages...") }, color = Color(0xFFD0D0D8), fontSize = 11.sp)
                            } else {
                                if (!session.upgradeError.isNullOrBlank()) {
                                    Text("${uiText("ข้อผิดพลาด", "Error")}: ${session.upgradeError}", color = Color(0xFFFF6961), fontSize = 11.sp)
                                }
                                Button(
                                    onClick = onUpgradeToPro,
                                    colors = ButtonDefaults.buttonColors(containerColor = AppleRed),
                                    modifier = Modifier.fillMaxWidth().pointerHoverIcon(PointerIcon.Hand),
                                    shape = RoundedCornerShape(10.dp),
                                ) {
                                    Text(uiText("ดาวน์โหลด DJ Smart Mix (~3.8 GB)", "Download DJ Smart Mix (~3.8 GB)"), color = Color.White, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                                }
                            }
                        }
                    }
                }

                // SECTION 1: Performance & Graphics
                item {
                    SettingsSectionCard(title = uiText("ประสิทธิภาพ & LIQUID GLASS", "PERFORMANCE & LIQUID GLASS"), icon = Icons.Rounded.Speed) {
                        Text(uiText("โปรไฟล์สำเร็จรูป", "Preset Profile"), color = Color(0xFFD0D0D8), fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            PerformanceProfile.entries.forEach { profile ->
                                val selected = cur.performanceProfile == profile
                                SettingsChip(
                                    text = profile.localizedLabel(),
                                    selected = selected,
                                    modifier = Modifier.weight(1f),
                                    onClick = { onUpdateSettings(cur.withProfile(profile)) },
                                )
                            }
                        }
                        Text(cur.performanceProfile.localizedDetail(), color = Color(0xFF8E8E98), fontSize = 11.sp)

                        SettingsToggleRow(
                            title = uiText("เบลอ Liquid Glass แบบเรียลไทม์", "Dynamic Liquid Glass Blur"),
                            subtitle = uiText("ปิด = กระจกฝ้าทึบ (เฟรมเรต GPU ลื่นที่สุด)", "Off = frosted solid glass (fastest GPU frame rate)"),
                            checked = cur.enableDynamicBlur,
                            onToggle = { onUpdateSettings(cur.copy(enableDynamicBlur = it)) },
                        )

                        SettingsToggleRow(
                            title = uiText("โหมด 120 FPS (ค่าเริ่มต้น 60 FPS)", "120 FPS Smooth Mode (Default 60 FPS)"),
                            subtitle = uiText("เปิดเพื่อรัน 120+ FPS (ปิด = 60 FPS เพื่อประหยัด CPU และลดความร้อน)", "On = 120+ FPS · Off = 60 FPS to save CPU and reduce heat"),
                            checked = cur.highRefreshRate120Fps,
                            onToggle = { onUpdateSettings(cur.copy(highRefreshRate120Fps = it)) },
                        )

                        if (cur.enableDynamicBlur) {
                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                    Text(uiText("ความเข้มการเบลอ", "Blur Intensity"), color = Color.White.copy(alpha = 0.9f), fontSize = 12.5.sp)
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
                    }
                }

                // SECTION 2: AutoMix (keeps engine.py AI models untouched!)
                item {
                    SettingsSectionCard(title = uiText("AUTOMIX & การต่อเพลง DJ", "AUTOMIX & DJ TRANSITIONS"), icon = Icons.Rounded.GraphicEq) {
                        SettingsToggleRow(
                            title = uiText("เปิดใช้งาน Smart AutoMix", "Enable Smart AutoMix"),
                            subtitle = uiText("มิกซ์ต่อเพลงตามจังหวะ + แยก 4-Stem ไร้รอยต่อ (Demucs v4 + Cue Engine)", "Seamless Beat + 4-Stem DJ mix between tracks (Demucs v4 + Cue Engine)"),
                            checked = cur.automixEnabled,
                            onToggle = { onUpdateSettings(cur.copy(automixEnabled = it)) },
                        )
                        SettingsToggleRow(
                            title = uiText("มิกซ์ทันทีเมื่อกดเปลี่ยนเพลง", "Force Mix When Changing Track"),
                            subtitle = uiText("เกลี่ยต่อเพลงแบบ DJ ทันทีเมื่อคลิกเปลี่ยนหรือข้ามเพลง", "Immediately DJ-blend into the newly clicked/next track"),
                            checked = cur.forceMixOnTrackChange,
                            onToggle = { onUpdateSettings(cur.copy(forceMixOnTrackChange = it)) },
                        )
                        Text(uiText("รูปแบบความยาว AutoMix (Intro 0–60s · Outro 18–60s)", "AutoMix Length Style (Intro 0–60s · Outro 18–60s)"), color = Color(0xFFD0D0D8), fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                            AutoMixStylePreset.entries.forEach { style ->
                                SettingsChip(
                                    text = style.localizedLabel(),
                                    badge = if (style == AutoMixStylePreset.DYNAMIC) uiText("แนะนำ", "Recommended") else null,
                                    selected = cur.automixStyle == style,
                                    modifier = Modifier.weight(1f),
                                    onClick = { onUpdateSettings(cur.copy(automixStyle = style)) },
                                )
                            }
                        }
                        Text(
                            text = "${cur.automixStyle.localizedDetail()} · ${uiText("ปิด AutoMix อัตโนมัติเมื่อเปิดโหมด Sing", "AutoMix pauses automatically in Sing Mode")}",
                            color = if (cur.automixStyle == AutoMixStylePreset.DYNAMIC) Color(0xFF34D399) else Color(0xFF9898A2),
                            fontSize = 11.sp,
                        )
                        SettingsToggleRow(
                            title = uiText("สุ่มเพลงอัจฉริยะตามสไตล์และจังหวะ (Step B)", "Smart Style & Beat Shuffle (Step B)"),
                            subtitle = uiText("จับคู่ BPM, Energy, Valence และเรียนรู้จากการกดข้ามเพื่อจัดคิวถัดไป", "BPM, Energy & Valence matching + skip feedback when ranking Up Next"),
                            checked = cur.smartShuffleStepB,
                            onToggle = { onUpdateSettings(cur.copy(smartShuffleStepB = it)) },
                        )
                        SettingsLinkRow(
                            title = uiText("อีควอไลเซอร์ 10 แบนด์ & Spatial Audio", "10-Band Equalizer & Spatial Audio"),
                            subtitle = uiText(
                                "EQ ปัจจุบัน: ${session.eqPreset} · Spatial: ${if (cur.spatialEnabled) "เปิด (${spatialLayoutLabel(cur.spatialLayout)})" else "ปิด"} · คุณภาพ: ${cur.audioQuality.localizedLabel()}",
                                "Current EQ: ${session.eqPreset} · Spatial: ${if (cur.spatialEnabled) "ON (${spatialLayoutLabel(cur.spatialLayout)})" else "OFF"} · Quality: ${cur.audioQuality.localizedLabel()}",
                            ),
                            onClick = onOpenEq,
                        )
                    }
                }

                // SECTION 2B: Audio Quality & Spatial Audio
                item {
                    SettingsSectionCard(title = uiText("คุณภาพเสียง & SURROUND SOUND", "AUDIO QUALITY & SURROUND SOUND"), icon = Icons.Rounded.SurroundSound) {
                        Text(uiText("คุณภาพเสียงสตรีมมิง", "Streaming Audio Quality"), color = Color(0xFFD0D0D8), fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            DesktopAudioQuality.entries.forEach { quality ->
                                SettingsChip(
                                    text = quality.localizedLabel(),
                                    selected = cur.audioQuality == quality,
                                    modifier = Modifier.weight(1f),
                                    onClick = { onUpdateSettings(cur.copy(audioQuality = quality)) },
                                )
                            }
                        }
                        Text(
                            text = when (cur.audioQuality) {
                                DesktopAudioQuality.LOW -> uiText("ต่ำ (~96 kbps) · ประหยัดเน็ตและโหลดเร็วที่สุด", "Low (~96 kbps) · Data saver & fastest buffering")
                                DesktopAudioQuality.MEDIUM -> uiText("กลาง (~160 kbps) · สมดุลระหว่างความคมชัดและแบนด์วิดท์", "Medium (~160 kbps) · Balanced clarity & bandwidth")
                                DesktopAudioQuality.HIGH -> uiText("สูง (สตรีมที่ดีที่สุด) · คมชัดสูงสุดสำหรับเดสก์ท็อป", "High (Best available stream) · Maximum desktop clarity")
                            },
                            color = Color(0xFF8E8E98),
                            fontSize = 11.sp,
                        )

                        SettingsToggleRow(
                            title = uiText("ระบบเสียงรอบทิศทาง (Surround Sound)", "Surround Sound"),
                            subtitle = uiText(
                                "จำลองเวทีเสียงรอบทิศทาง (โหมด ${spatialLayoutLabel(cur.spatialLayout)})",
                                "Virtual surround soundstage (${spatialLayoutLabel(cur.spatialLayout)} profile)",
                            ),
                            checked = cur.spatialEnabled,
                            onToggle = { onUpdateSettings(cur.copy(spatialEnabled = it)) },
                        )

                        Text(uiText("โหมดอุปกรณ์ Surround Sound", "Surround Sound Output Mode"), color = Color(0xFFD0D0D8), fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                            SPATIAL_CHANNEL_LAYOUTS.forEach { layout ->
                                SettingsChip(
                                    text = spatialLayoutLabel(layout),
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
                    SettingsSectionCard(title = uiText("เนื้อเพลง & การแปลด้วย AI ในเครื่อง", "LYRICS & LOCAL AI TRANSLATION"), icon = Icons.Rounded.Translate) {
                        SettingsToggleRow(
                            title = uiText("ให้ความสำคัญซิงค์ทีละคำ", "Word-by-Word Priority"),
                            subtitle = uiText("เลือกใช้ซิงค์ระดับพยางค์จาก lrc.red / BiniLyrics / BetterLyrics / Unison ก่อน", "Prefer lrc.red / BiniLyrics / BetterLyrics / Unison syllable sync first"),
                            checked = cur.prioritizeWordSync,
                            onToggle = { onUpdateSettings(cur.copy(prioritizeWordSync = it)) },
                        )
                        SettingsLinkRow(
                            title = uiText("แหล่งเนื้อเพลง", "Lyrics Provider"),
                            subtitle = session.lyricsPrefs.lyricsSource?.label ?: uiText("อัตโนมัติ (เน้นซิงค์ทีละคำ)", "Auto (Word-by-Word First)"),
                            onClick = onOpenLyricsProviders,
                        )
                        SettingsLinkRow(
                            title = uiText("ผู้ให้บริการแปลภาษา", "Translation Provider"),
                            subtitle = session.lyricsPrefs.translationProvider.label,
                            onClick = onOpenTranslationProviders,
                        )
                        SettingsToggleRow(
                            title = uiText("เชื่อมต่อ Local LLM API (ไม่บังคับ)", "Connect Local LLM API (Optional)"),
                            subtitle = uiText("ใช้ Ollama ในเครื่อง (${cur.localLlmModel}) เพื่อแปลคำสแลงได้แม่นยำเมื่อเชื่อมต่อ", "Use local Ollama (${cur.localLlmModel}) for slang-aware translation when connected"),
                            checked = cur.enableLocalLlm,
                            onToggle = { onUpdateSettings(cur.copy(enableLocalLlm = it)) },
                        )
                        val consentLabel = when (session.llmConsentInstalled) {
                            true -> uiText("สิทธิ์จากตัวติดตั้ง: อนุญาตแล้ว (อนุญาตใช้ Gemma 4)", "Installer Consent: Enabled (Gemma 4 permitted)")
                            false -> uiText("สิทธิ์จากตัวติดตั้ง: ปฏิเสธ (ใช้ Google Translate เท่านั้น)", "Installer Consent: Declined (Google Translate only)")
                            null -> uiText("สิทธิ์จากตัวติดตั้ง: ยังไม่ได้ตั้งค่า", "Installer Consent: Not set")
                        }
                        Text(consentLabel, color = Color(0xFF9898A2), fontSize = 11.sp)
                        if (cur.enableLocalLlm) {
                            OutlinedTextField(
                                value = cur.localLlmEndpoint,
                                onValueChange = { onUpdateSettings(cur.copy(localLlmEndpoint = it)) },
                                label = { Text(uiText("URL ของ Ollama API", "Ollama API URL"), fontSize = 11.sp) },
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
                                    text = session.llmApiStatus ?: uiText("พร้อมทดสอบ (${cur.localLlmModel})", "Ready to test (${cur.localLlmModel})"),
                                    color = if (session.llmApiStatus?.startsWith("Connected") == true) Color(0xFF34D399) else Color(0xFF9898A2),
                                    fontSize = 11.sp,
                                    modifier = Modifier.weight(1f).padding(end = 8.dp),
                                )
                                TextButton(
                                    onClick = { onTestLlmApi(cur.localLlmEndpoint, cur.localLlmModel) },
                                    modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
                                ) {
                                    Text(uiText("เชื่อมต่อ / ทดสอบ API", "Connect / Test API"), color = AppleRed, fontWeight = FontWeight.Bold, fontSize = 11.5.sp)
                                }
                            }
                            if (session.llmSetupRunning) {
                                LinearProgressIndicator(
                                    modifier = Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(99.dp)),
                                    color = AppleRed,
                                    trackColor = Color.White.copy(alpha = 0.14f),
                                )
                                Text(session.llmSetupStage.ifBlank { uiText("กำลังตั้งค่า Gemma 4...", "Setting up Gemma 4...") }, color = Color(0xFFD0D0D8), fontSize = 11.sp)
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
                                    Text(uiText("ดาวน์โหลด / ตั้งค่า Gemma 4 (~4.2 GB)", "Pull / Setup Gemma 4 (~4.2 GB)"), color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
                                }
                            }
                        }
                    }
                }

                // SECTION 4: Anonymous AutoMix Improvement Toggle
                item {
                    SettingsSectionCard(title = uiText("คุณภาพ AUTOMIX & ความเป็นส่วนตัว", "AUTOMIX QUALITY & PRIVACY"), icon = Icons.Rounded.BarChart) {
                        SettingsToggleRow(
                            title = uiText("ช่วยปรับปรุง AutoMix (สถิติการใช้งานแบบไม่ระบุตัวตน)", "Help Improve AutoMix (Anonymous Usage Stats)"),
                            subtitle = uiText("ส่งข้อมูลคุณภาพการต่อเพลงและจำนวนการเล่นแบบไม่ระบุตัวตนเพื่อพัฒนาการมิกซ์", "Send anonymous transition quality & play counts to improve DJ mixing"),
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
                    SettingsSectionCard(title = uiText("อัปเดตแอป & แพตช์ออนไลน์ (v$APP_VERSION)", "APP UPDATES & ONLINE PATCHES (v$APP_VERSION)"), icon = Icons.Rounded.SystemUpdateAlt) {
                        Text(
                            text = session.updateCheckStatus ?: uiText("เวอร์ชันปัจจุบัน: v$APP_VERSION", "Current version: v$APP_VERSION"),
                            color = if (session.availableUpdate != null) Color(0xFF34D399) else Color(0xFF9898A2),
                            fontSize = 11.5.sp,
                        )
                        session.availableUpdate?.let { upd ->
                            Text(
                                text = uiText("มีเวอร์ชันใหม่: v${upd.appVersion} · แพตช์ ${upd.patchVersion}", "Available: v${upd.appVersion} · Patch ${upd.patchVersion}"),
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
                                Text(uiText("ตรวจสอบอัปเดต / แพตช์", "Check Updates / Patches"), color = Color.White, fontSize = 12.sp)
                            }
                            if (session.availableUpdate != null) {
                                Button(
                                    onClick = onInstallUpdate,
                                    enabled = !session.updateDownloading,
                                    colors = ButtonDefaults.buttonColors(containerColor = AppleRed),
                                    modifier = Modifier.weight(1f).pointerHoverIcon(PointerIcon.Hand),
                                    shape = RoundedCornerShape(10.dp),
                                ) {
                                    Text(uiText("อัปเดต / ติดตั้งแพตช์", "Update / Apply Patch"), color = Color.White, fontWeight = FontWeight.Bold, fontSize = 12.sp)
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

@Composable
fun EditionFeatureNoticeDialog(
    version: String,
    isDeluxe: Boolean,
    isWhatNew: Boolean = false,
    availableUpdate: AppUpdateInfo? = null,
    onOpenSettings: () -> Unit,
    onStartAppUpdate: (AppUpdateInfo) -> Unit = {},
    onDismiss: () -> Unit,
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.64f))
            .clickable(onClick = onDismiss),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 480.dp)
                .fillMaxWidth(0.92f)
                .clip(RoundedCornerShape(22.dp))
                .background(Color(0xF5191922))
                .border(1.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(22.dp))
                .clickable(enabled = false) {}
                .padding(22.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Icon(Icons.Rounded.AutoAwesome, contentDescription = null, tint = AppleRed, modifier = Modifier.size(24.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = when {
                            availableUpdate != null -> uiText(
                                "มีอัปเดตใหม่: v$version → v${availableUpdate.appVersion}",
                                "Update Available: v$version → v${availableUpdate.appVersion}",
                            )
                            isWhatNew -> uiText("อัปเดตใหม่พร้อมใช้งาน (v$version)", "What's New in Lyrisp v$version")
                            else -> "Lyrisp"
                        },
                        color = Color.White,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        text = when {
                            availableUpdate != null -> uiText(
                                "เวอร์ชันใหม่พร้อมฟีเจอร์ที่เพิ่มเข้ามา",
                                "A new version with updated features is ready",
                            )
                            isWhatNew -> uiText(
                                "สรุปฟีเจอร์ใหม่ที่เพิ่มเข้ามาในเวอร์ชันนี้",
                                "Summary of new features added in this version",
                            )
                            else -> uiText(
                                "พร้อมใช้งานบนเครื่องของคุณแล้ว",
                                "Ready on your computer",
                            )
                        },
                        color = Color(0xFFAEAEB8),
                        fontSize = 12.sp,
                    )
                }
            }
            HorizontalDivider(color = Color.White.copy(alpha = 0.10f))
            if (availableUpdate != null) {
                Text(
                    text = availableUpdate.releaseNotes.ifBlank {
                        uiText(
                            "• ปรับปรุงระบบจัดคิว Playlist 20 เพลง & Audio Flow แบบ Spotify\n• เชื่อมต่อโมเดล LLM ในเครื่อง (ollama list) + Pronunciation อ่านง่าย",
                            "• Improved 20-track Playlist & Spotify-style Audio Flow\n• Local Ollama auto-pick + natural LLM Pronunciation",
                        )
                    },
                    color = Color(0xFFD0D0DC),
                    fontSize = 12.sp,
                    lineHeight = 18.sp,
                )
            } else if (isWhatNew) {
                Text(
                    text = uiText(
                        "• ระบบ Playlist 20 เพลงไม่ลบของเก่า + เลื่อนขึ้นดู History ต่อเนื่อง\n• จัดคิวเพลงตามจังหวะ Tempo, Energy, และ Valence (ไม่ยัดเพลงฟังบ่อยคนละแนว)\n• ช่องฟังบ่อยในเครื่อง (ออฟไลน์) ในหน้า Search\n• เชื่อมต่อโมเดล AI ใน Ollama อัตโนมัติ + คำอ่าน Pronunciation ผ่าน LLM",
                        "• Non-destructive 20-track Playlist + unified scrollable History\n• Tempo/Energy/Valence audio-flow queue\n• Offline Frequently Played section in Search\n• Automatic local Ollama model detection + natural LLM Pronunciation",
                    ),
                    color = Color(0xFFD0D0DC),
                    fontSize = 12.sp,
                    lineHeight = 18.sp,
                )
            } else {
                Text(
                    text = uiText("ฟีเจอร์หลักที่พร้อมใช้งาน:", "Included Features:"),
                    color = Color.White,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = uiText(
                        "• ฟังเพลงคุณภาพสูง + เนื้อเพลงซิงก์คำแบบ Apple Music (พร้อมคำอ่านและแปลภาษา)\n• AutoMix แบบ Lite DSP (เบาเครื่อง ใช้ RAM และพื้นที่น้อย)\n• สถิติการฟังออฟไลน์ + คิวเพลง 20 เพลงไหลตามสไตล์เสียง",
                        "• High-quality audio + Apple Music-style word-synced lyrics (with translation & pronunciation)\n• Lite DSP AutoMix (fast startup, low RAM & storage)\n• Offline listening stats + audio-flow 20-track playlist",
                    ),
                    color = Color(0xFFD0D0DC),
                    fontSize = 12.sp,
                    lineHeight = 18.sp,
                )
                if (!isDeluxe) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(AppleRed.copy(alpha = 0.12f))
                            .border(1.dp, AppleRed.copy(alpha = 0.35f), RoundedCornerShape(12.dp))
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            text = uiText("ยังไม่พบโมเดล DJ Smart Mix ในเครื่อง — ต้องการดาวน์โหลดเพิ่มไหม? (~3.8 GB):", "DJ Smart Mix AI models not found — download optional module? (~3.8 GB):"),
                            color = Color.White,
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.Bold,
                        )
                        Text(
                            text = uiText(
                                "• DJ Smart Mix / Smart Break ที่ฉลาดกว่าปกติ (แยก 4-Stem ด้วย AI Demucs v4)\n• โหมดร้องเพลง (Sing Mode) ตัดเสียงร้องเนียนกริบ\n• ต่อท่อนเพลงอัจฉริยะด้วย CUE-DETR\nกดดาวน์โหลดได้ตลอดที่ ตั้งค่า → AI Mix Engine",
                                "• Smarter DJ Smart Mix / Smart Break (AI 4-Stem Demucs v4)\n• Full Sing Mode vocal removal\n• Smart CUE-DETR phrase transitions\nDownload anytime in Settings → AI Mix Engine.",
                            ),
                            color = Color(0xFFE5E5F0),
                            fontSize = 11.5.sp,
                            lineHeight = 17.sp,
                        )
                    }
                }
            }
            Text(
                text = uiText(
                    "คำเตือน (v0.1): อย่ากดเปิดทุกฟังก์ชันหนักพร้อมกัน (เช่น Smart DJ + Local LLM + 120 FPS + Live Blur) ไม่งั้นอาจมีปัญหาแอปดับหรือกินทรัพยากรมากเกินไป",
                    "Warning (v0.1): Avoid turning on all heavy features simultaneously (Smart DJ + Local LLM + 120 FPS + Live Blur), or it may cause crashes or excessive resource usage.",
                ),
                color = Color(0xFFFF6961),
                fontSize = 11.sp,
                lineHeight = 15.sp,
                fontWeight = FontWeight.Medium,
            )
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (availableUpdate != null) {
                    Button(
                        onClick = { onStartAppUpdate(availableUpdate) },
                        colors = ButtonDefaults.buttonColors(containerColor = AppleRed),
                        modifier = Modifier.weight(1f).pointerHoverIcon(PointerIcon.Hand),
                        shape = RoundedCornerShape(10.dp),
                    ) {
                        Text(uiText("อัปเดตเลย", "Update Now"), color = Color.White, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                    }
                } else if (!isDeluxe && !isWhatNew) {
                    Button(
                        onClick = {
                            onDismiss()
                            onOpenSettings()
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = AppleRed),
                        modifier = Modifier.weight(1f).pointerHoverIcon(PointerIcon.Hand),
                        shape = RoundedCornerShape(10.dp),
                    ) {
                        Text(uiText("ไปที่ตั้งค่าเพื่อโหลด DJ Smart Mix", "Go to Settings"), color = Color.White, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                    }
                }
                OutlinedButton(
                    onClick = onDismiss,
                    modifier = Modifier.weight(if (isDeluxe && availableUpdate == null) 1f else 0.7f).pointerHoverIcon(PointerIcon.Hand),
                    shape = RoundedCornerShape(10.dp),
                ) {
                    Text(uiText("รับทราบ", "Got it"), color = Color.White, fontSize = 12.sp)
                }
            }
        }
    }
}

@Composable
fun DeluxeUpgradePopupDialog(
    session: ZenithSessionState,
    onDismiss: () -> Unit,
) {
    val pctText = "${(session.upgradeProgress * 100f).toInt().coerceIn(0, 100)}%"
    var showDetails by remember { mutableStateOf(false) }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.68f))
            .clickable(enabled = !session.upgradeRunning, onClick = onDismiss),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 520.dp)
                .fillMaxWidth(0.92f)
                .clip(RoundedCornerShape(22.dp))
                .background(Color(0xF714141C))
                .border(1.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(22.dp))
                .clickable(enabled = false) {}
                .padding(22.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = uiText("กำลังโหลด DJ Smart Mix ลงเครื่อง", "Downloading DJ Smart Mix"),
                    color = Color.White,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold,
                )
                Text(pctText, color = AppleRed, fontSize = 15.sp, fontWeight = FontWeight.Bold)
            }
            LinearProgressIndicator(
                progress = { session.upgradeProgress.coerceIn(0.03f, 1f) },
                modifier = Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(99.dp)),
                color = AppleRed,
                trackColor = Color.White.copy(alpha = 0.14f),
            )
            Text(
                text = session.upgradeStage.ifBlank { uiText("กำลังเตรียมดาวน์โหลด...", "Preparing download...") },
                color = Color(0xFFE5E5EE),
                fontSize = 12.5.sp,
                fontWeight = FontWeight.SemiBold,
            )
            if (session.upgradeSpeed.isNotBlank() || session.upgradeEta.isNotBlank()) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(
                        text = "${uiText("ความเร็วเน็ต", "Speed")}: ${session.upgradeSpeed.ifBlank { "—" }}",
                        color = Color(0xFF34D399),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                    )
                    Text(
                        text = "${uiText("เวลาที่คาดว่าจะเสร็จ", "ETA")}: ${session.upgradeEta.ifBlank { "—" }}",
                        color = Color(0xFFFBBF24),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                    )
                }
            }
            if (!session.upgradeError.isNullOrBlank()) {
                Text("${uiText("ข้อผิดพลาด", "Error")}: ${session.upgradeError}", color = Color(0xFFFF6961), fontSize = 12.sp)
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(Color.White.copy(alpha = 0.06f))
                    .pointerHoverIcon(PointerIcon.Hand)
                    .clickable { showDetails = !showDetails }
                    .padding(horizontal = 10.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = uiText("คลิกเพื่อดูรายละเอียดการทำงาน", "Click to view download details"),
                    color = Color(0xFFD0D0DC),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                )
                Icon(
                    imageVector = if (showDetails) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                    contentDescription = null,
                    tint = Color(0xFFD0D0DC),
                    modifier = Modifier.size(18.dp),
                )
            }
            if (showDetails) {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(140.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(Color(0xFF0B0B10))
                        .border(1.dp, Color.White.copy(alpha = 0.08f), RoundedCornerShape(10.dp))
                        .padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    val lines = if (session.upgradeLogs.isEmpty()) listOf("$ pip install torch torchaudio demucs ...") else session.upgradeLogs
                    items(lines.size) { idx ->
                        Text(lines[idx], color = Color(0xFF9AE6B4), fontSize = 11.sp, fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace)
                    }
                }
            }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                OutlinedButton(
                    onClick = onDismiss,
                    modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
                    shape = RoundedCornerShape(10.dp),
                ) {
                    Text(
                        text = if (session.upgradeRunning) uiText("ย่อไว้เบื้องหลัง", "Hide to Background") else uiText("ปิด", "Close"),
                        color = Color.White,
                        fontSize = 12.sp,
                    )
                }
            }
        }
    }
}
