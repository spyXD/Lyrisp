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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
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
import io.ktor.client.request.get
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.contentType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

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

private data class PartyPopoverHost(
    val name: String,
    val ip: String,
    val port: Int,
    val track: String,
)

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
    val scope = rememberCoroutineScope()
    var discoveredHosts by remember { mutableStateOf<List<PartyPopoverHost>>(emptyList()) }

    LaunchedEffect(Unit) {
        while (true) {
            runCatching {
                val txt = withContext(Dispatchers.IO) { http.get("$ENGINE_URL/party/status").bodyAsText() }
                val obj = json.parseToJsonElement(txt).jsonObject
                session.partyMode = obj["mode"]?.jsonPrimitive?.content ?: "off"
                session.partyClientsCount = obj["clients_count"]?.jsonPrimitive?.intOrNull ?: 0
                val arr = obj["discovered_hosts"]?.jsonArray.orEmpty()
                discoveredHosts = arr.mapNotNull { el ->
                    val o = el.jsonObject
                    val ip = o["ip"]?.jsonPrimitive?.content ?: return@mapNotNull null
                    PartyPopoverHost(
                        name = o["name"]?.jsonPrimitive?.content ?: ip,
                        ip = ip,
                        port = o["port"]?.jsonPrimitive?.intOrNull ?: 8766,
                        track = o["track"]?.jsonPrimitive?.content.orEmpty(),
                    )
                }
            }
            delay(1500)
        }
    }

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
        if (discoveredHosts.isNotEmpty()) {
            Text(
                uiText("พบเครื่องในวง LAN (กดเพื่อซิงค์)", "Discovered on LAN (Tap to Sync)"),
                color = Color(0xE638BDF8),
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(top = 6.dp, bottom = 4.dp, start = 6.dp),
            )
            discoveredHosts.take(4).forEach { host ->
                val hostLabel = if (host.track.isNotBlank()) "${host.name} · ${host.track}" else "${host.name} (${host.ip})"
                val isJoined = session.partyMode == "client"
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 6.dp)
                        .pcHoverHighlight(CircleShape, Color.White.copy(alpha = 0.14f))
                        .background(if (isJoined) Color(0x4538BDF8) else Color(0x1CFFFFFF), CircleShape)
                        .clickable {
                            scope.launch {
                                runCatching {
                                    withContext(Dispatchers.IO) {
                                        if (isJoined) {
                                            http.post("$ENGINE_URL/party/client/leave")
                                            session.partyMode = "off"
                                        } else {
                                            http.post("$ENGINE_URL/party/client/join") {
                                                contentType(ContentType.Application.Json)
                                                setBody("""{"host_ip":"${host.ip}","port":${host.port}}""")
                                            }
                                            session.partyMode = "client"
                                        }
                                    }
                                }
                                session.closeOverlays()
                            }
                        }
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Icon(Icons.Rounded.Podcasts, contentDescription = null, tint = Color(0xFF38BDF8), modifier = Modifier.size(18.dp))
                    Text(
                        hostLabel,
                        color = Color.White,
                        fontSize = 13.sp,
                        fontWeight = if (isJoined) FontWeight.SemiBold else FontWeight.Normal,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    if (isJoined) {
                        Icon(Icons.Rounded.CheckCircle, contentDescription = "Synced", tint = Color(0xFF38BDF8), modifier = Modifier.size(18.dp))
                    }
                }
            }
        }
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
