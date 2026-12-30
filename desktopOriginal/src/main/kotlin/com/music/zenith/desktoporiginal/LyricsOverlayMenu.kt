package com.music.zenith.desktoporiginal

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.onPointerEvent
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import dev.chrisbanes.haze.HazeState

/**
 * Shared Frosted Liquid Glass popover surface used across NowPlaying and PlayerBar.
 */
@Composable
fun FrostedPopover(
    haze: HazeState,
    width: Dp,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        modifier = Modifier
            .width(width)
            .liquidGlassMenu(
                hazeState = haze,
                shape = RoundedCornerShape(18.dp),
                liveBackground = true,
            )
            .padding(14.dp),
        content = content,
    )
}

@Composable
fun PopoverRow(icon: ImageVector, label: String, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .pcHoverHighlight(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(icon, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
        Text(label, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
fun OverlayMenuRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    onLeftClick: () -> Unit,
    onRightClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .pcHoverHighlight(RoundedCornerShape(10.dp), Color.White.copy(alpha = 0.12f))
            .onPointerEvent(PointerEventType.Press) { ev ->
                if (ev.buttons.isSecondaryPressed) {
                    ev.changes.forEach { it.consume() }
                    onRightClick()
                }
            }
            .clickable(onClick = onLeftClick)
            .padding(horizontal = 8.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(icon, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Text(title, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(subtitle, color = Color.White.copy(alpha = 0.56f), fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/**
 * 4-Row Independent Lyrics Overlay Menu (`文A`):
 * 1) Show / Hide Pronunciation (Left = Toggle, Right = Choose Pronunciation Provider)
 * 2) Show / Hide Translation (Left = Toggle, Right = Choose Translation Provider)
 * 3) Lyrics by [Current Provider] (Click Left or Right = Choose Primary Lyrics Provider)
 * 4) Sync Lyrics Timing (Opens interactive line/word tap timing editor + DB upload)
 */
@Composable
fun LyricsOverlayMenuPopup(
    session: ZenithSessionState,
    haze: HazeState,
    onOpenSyncEditor: (() -> Unit)? = null,
) {
    FrostedPopover(haze, width = 286.dp) {
        OverlayMenuRow(
            icon = Icons.Rounded.RecordVoiceOver,
            title = if (session.showPronunciation) uiText("ซ่อนคำอ่าน", "Hide Pronunciation") else uiText("แสดงคำอ่าน", "Show Pronunciation"),
            subtitle = "${session.lyricsPrefs.pronunciationProvider.localizedLabel()} · ${uiText("คลิกขวาเลือกค่าย", "Right-click to switch")}",
            onLeftClick = {
                session.showPronunciation = !session.showPronunciation
            },
            onRightClick = {
                session.closeOverlays()
                session.showPronProviderDialog = true
            },
        )
        val langName = WORLD_LANGUAGES.firstOrNull { it.first.equals(session.lyricsPrefs.translationLang, true) }?.second
            ?: session.lyricsPrefs.translationLang.uppercase()
        OverlayMenuRow(
            icon = Icons.Rounded.Translate,
            title = if (session.showTranslation) uiText("ซ่อนคำแปล ($langName)", "Hide Translation ($langName)") else uiText("แสดงคำแปล ($langName)", "Show Translation ($langName)"),
            subtitle = "${session.activeTranslatorLabel ?: session.lyricsPrefs.translationProvider.localizedLabel()} · ${uiText("คลิกขวาเลือกค่าย/ภาษา", "Right-click for provider/language")}",
            onLeftClick = {
                session.showTranslation = !session.showTranslation
            },
            onRightClick = {
                session.closeOverlays()
                session.showTransProviderDialog = true
            },
        )
        HorizontalDivider(color = Color.White.copy(alpha = 0.14f), modifier = Modifier.padding(vertical = 4.dp))
        val activeSrcLabel = session.lyricsSource?.label
            ?: session.lyricsPrefs.lyricsSource?.label
            ?: uiText("อัตโนมัติ (ทีละคำ)", "Auto (Word-by-Word)")
        OverlayMenuRow(
            icon = Icons.Rounded.Subtitles,
            title = uiText("เนื้อเพลงจาก $activeSrcLabel", "Lyrics by $activeSrcLabel"),
            subtitle = uiText("คลิกเพื่อเลือกค่ายเนื้อเพลงหลัก", "Click to choose primary lyrics source"),
            onLeftClick = {
                session.closeOverlays()
                session.showLyricsProviderDialog = true
            },
            onRightClick = {
                session.closeOverlays()
                session.showLyricsProviderDialog = true
            },
        )
    }
}

@Composable
fun AudioOutputPopoverContent(
    session: ZenithSessionState,
    haze: HazeState,
    onSelectOutput: (OutputDeviceItem) -> Unit,
    onOpenPipeline: () -> Unit,
    onOpenEq: () -> Unit,
) {
    val active = session.currentItem ?: return
    val artUrl = hiResArt(active.song.thumbnailUrl)

    FrostedPopover(haze, width = 330.dp) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                modifier = Modifier.size(46.dp).clip(RoundedCornerShape(8.dp)).background(Color(0xFF2C2C2E)),
                contentAlignment = Alignment.Center,
            ) {
                if (artUrl != null) {
                    AsyncImage(model = artUrl, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                } else {
                    Icon(Icons.Rounded.MusicNote, contentDescription = null, tint = Color.White)
                }
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(active.song.title, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(active.song.artist, color = Color.White.copy(alpha = 0.65f), fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            IconButton(
                onClick = onOpenPipeline,
                modifier = Modifier.size(30.dp).pcHoverHighlight(CircleShape),
            ) {
                Icon(Icons.Rounded.GraphicEq, contentDescription = "Audio Pipeline", tint = Color.White.copy(alpha = 0.85f), modifier = Modifier.size(20.dp))
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            val list = if (session.outputDevices.isNotEmpty()) session.outputDevices else listOf(OutputDeviceItem(-1, session.activeOutputName, true))
            list.take(6).forEach { dev ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .pcHoverHighlight(CircleShape, Color.White.copy(alpha = 0.14f))
                        .background(if (dev.isActive) Color(0x45FFFFFF) else Color(0x1CFFFFFF), CircleShape)
                        .clickable {
                            onSelectOutput(dev)
                            session.closeOverlays()
                        }
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Icon(
                        if (dev.name.contains("Headphone", true) || dev.name.contains("Buds", true) || dev.name.contains("AirPods", true))
                            Icons.Rounded.Headphones else Icons.Rounded.Speaker,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(18.dp),
                    )
                    Text(
                        dev.name,
                        color = Color.White,
                        fontSize = 13.sp,
                        fontWeight = if (dev.isActive) FontWeight.SemiBold else FontWeight.Normal,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    if (dev.isActive) {
                        Icon(Icons.Rounded.CheckCircle, contentDescription = "Active", tint = Color.White, modifier = Modifier.size(18.dp))
                    }
                }
            }
        }

        HorizontalDivider(color = Color(0x22FFFFFF), modifier = Modifier.padding(vertical = 10.dp))
        PopoverRow(Icons.Rounded.Equalizer, "EQ (${session.eqPreset})", onOpenEq)
        val partyPopoverLabel = when (session.partyMode) {
            "host" -> uiText("โหมดปาร์ตี้ (Host · ${session.partyClientsCount})", "Party Sync (Host · ${session.partyClientsCount})")
            "client" -> uiText("โหมดปาร์ตี้ (รับเสียง ✓)", "Party Sync (Synced ✓)")
            else -> uiText("โหมดปาร์ตี้ (LAN)", "Party Sync (LAN)")
        }
        PopoverRow(Icons.Rounded.Podcasts, partyPopoverLabel) {
            session.closeOverlays()
            session.showPartyDialog = true
        }
    }
}
