package com.music.zenith.desktoporiginal

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Podcasts
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import io.ktor.client.request.*
import io.ktor.client.statement.*
import io.ktor.http.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*

private data class DiscoveredPartyHost(
    val name: String,
    val ip: String,
    val port: Int,
    val track: String,
)

@Composable
fun PartySyncDialog(
    session: ZenithSessionState,
    onDismiss: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var mode by remember { mutableStateOf("off") }
    var myLanIp by remember { mutableStateOf("...") }
    var port by remember { mutableStateOf(8766) }
    var clientsCount by remember { mutableStateOf(0) }
    var rttMs by remember { mutableStateOf(0.0) }
    var fineOffsetMs by remember { mutableStateOf(0f) }
    var syncBufferMs by remember { mutableStateOf(140f) }
    var manualHostIp by remember { mutableStateOf("") }
    var statusError by remember { mutableStateOf<String?>(null) }
    var discovered by remember { mutableStateOf<List<DiscoveredPartyHost>>(emptyList()) }
    var busy by remember { mutableStateOf(false) }

    suspend fun refreshStatus() {
        runCatching {
            val txt = withContext(Dispatchers.IO) { http.get("$ENGINE_URL/party/status").bodyAsText() }
            val obj = json.parseToJsonElement(txt).jsonObject
            mode = obj["mode"]?.jsonPrimitive?.contentOrNull ?: "off"
            myLanIp = obj["host_ip"]?.jsonPrimitive?.contentOrNull ?: "..."
            port = obj["port"]?.jsonPrimitive?.intOrNull ?: 8766
            clientsCount = obj["clients_count"]?.jsonPrimitive?.intOrNull ?: 0
            rttMs = obj["rtt_ms"]?.jsonPrimitive?.doubleOrNull ?: 0.0
            obj["fine_offset_ms"]?.jsonPrimitive?.floatOrNull?.let { fineOffsetMs = it }
            obj["sync_buffer_ms"]?.jsonPrimitive?.floatOrNull?.let { syncBufferMs = it }
            val err = obj["error"]?.jsonPrimitive?.contentOrNull
            if (!err.isNullOrBlank()) statusError = err
            val arr = obj["discovered_hosts"]?.jsonArray.orEmpty()
            discovered = arr.mapNotNull { el ->
                val o = el.jsonObject
                val ip = o["ip"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
                DiscoveredPartyHost(
                    name = o["name"]?.jsonPrimitive?.contentOrNull ?: ip,
                    ip = ip,
                    port = o["port"]?.jsonPrimitive?.intOrNull ?: 8766,
                    track = o["track"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                )
            }
            session.partyMode = mode
            session.partyClientsCount = clientsCount
        }
    }

    LaunchedEffect(Unit) {
        while (true) {
            refreshStatus()
            delay(1500)
        }
    }

    Dialog(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .widthIn(min = 440.dp, max = 500.dp)
                .clip(RoundedCornerShape(22.dp))
                .background(Color(0xF514141A))
                .border(1.dp, Color.White.copy(alpha = 0.16f), RoundedCornerShape(22.dp))
                .padding(20.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Icon(Icons.Rounded.Podcasts, contentDescription = null, tint = AppleRed, modifier = Modifier.size(22.dp))
                    Column {
                        Text(
                            uiText("โหมดปาร์ตี้ (LAN Sync)", "Party Sync (LAN Audio)"),
                            color = Color.White,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold,
                        )
                        Text(
                            uiText("เครื่องหลักประมวลผล AI แล้วส่งเสียงพร้อมกันผ่าน Wi-Fi/LAN", "Host runs AI & streams delay-synced audio over LAN"),
                            color = Color(0xFF9898A2),
                            fontSize = 11.sp,
                        )
                    }
                }
                IconButton(onClick = onDismiss, modifier = Modifier.size(28.dp)) {
                    Icon(Icons.Rounded.Close, contentDescription = "Close", tint = Color.White.copy(alpha = 0.7f), modifier = Modifier.size(18.dp))
                }
            }

            // Status Pill
            val badgeColor = when (mode) {
                "host" -> Color(0xFF34D399)
                "client" -> Color(0xFF60A5FA)
                else -> Color(0xFF9898A2)
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(Color.White.copy(alpha = 0.06f))
                    .border(0.75.dp, Color.White.copy(alpha = 0.12f), RoundedCornerShape(12.dp))
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box(modifier = Modifier.size(8.dp).clip(CircleShape).background(badgeColor))
                    Text(
                        when (mode) {
                            "host" -> uiText("กำลังเป็นเครื่องหลัก · IP: $myLanIp:$port ($clientsCount เครื่องเชื่อมต่อ)", "Hosting at $myLanIp:$port ($clientsCount connected)")
                            "client" -> uiText("รับเสียงจาก $myLanIp · Ping ${"%.1f".format(rttMs)} ms", "Synced to $myLanIp · RTT ${"%.1f".format(rttMs)} ms")
                            else -> uiText("ปิดอยู่ · LAN IP เครื่องนี้: $myLanIp", "Inactive · Local LAN IP: $myLanIp")
                        },
                        color = Color.White,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            if (!statusError.isNullOrBlank()) {
                Text(statusError!!, color = Color(0xFFFF6961), fontSize = 11.5.sp)
            }

            // SECTION 1: Host Mode
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(Color.White.copy(alpha = 0.05f))
                    .border(0.75.dp, Color.White.copy(alpha = 0.10f), RoundedCornerShape(14.dp))
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(uiText("1. เครื่องหลัก (ส่งเสียงให้เครื่องอื่นในวง LAN)", "1. Host (Broadcast Audio to LAN)"), color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                Text(
                    uiText("เปิดบนโน้ตบุ๊ก/PC ที่แรงเพื่อรัน AI & AutoMix แล้วให้ MacBook/เครื่องอื่นเข้ามารับเสียงพร้อมกัน", "Enable on your main PC/laptop so other devices on the same Wi-Fi play in sync."),
                    color = Color(0xFF9898A2),
                    fontSize = 11.sp,
                )
                Button(
                    enabled = !busy && session.engineConnected,
                    onClick = {
                        busy = true
                        statusError = null
                        scope.launch {
                            runCatching {
                                withContext(Dispatchers.IO) {
                                    if (mode == "host") {
                                        http.post("$ENGINE_URL/party/host/stop")
                                    } else {
                                        http.post("$ENGINE_URL/party/host/start") {
                                            contentType(ContentType.Application.Json)
                                            setBody("""{"sync_buffer_ms":${syncBufferMs.toInt()}}""")
                                        }
                                    }
                                }
                                refreshStatus()
                            }.onFailure { statusError = it.message }
                            busy = false
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = if (mode == "host") Color(0xFF3A3A44) else AppleRed),
                    modifier = Modifier.fillMaxWidth().pointerHoverIcon(PointerIcon.Hand),
                    shape = RoundedCornerShape(10.dp),
                ) {
                    Text(
                        if (mode == "host") uiText("หยุดโหมดเครื่องหลัก", "Stop Party Host") else uiText("เปิดเป็นเครื่องหลัก (Start Party Host)", "Start Party Host"),
                        color = Color.White,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }

            // SECTION 2: Client Mode (Join)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(Color.White.copy(alpha = 0.05f))
                    .border(0.75.dp, Color.White.copy(alpha = 0.10f), RoundedCornerShape(14.dp))
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text(uiText("2. เครื่องรับเสียง (เช่น MacBook)", "2. Join Host (Receiver)"), color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    IconButton(onClick = { scope.launch { refreshStatus() } }, modifier = Modifier.size(24.dp)) {
                        Icon(Icons.Rounded.Refresh, contentDescription = "Scan", tint = Color.White.copy(alpha = 0.7f), modifier = Modifier.size(16.dp))
                    }
                }

                if (discovered.isNotEmpty()) {
                    discovered.forEach { host ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(Color.White.copy(alpha = 0.07f))
                                .clickable {
                                    manualHostIp = host.ip
                                    busy = true
                                    statusError = null
                                    scope.launch {
                                        runCatching {
                                            withContext(Dispatchers.IO) {
                                                http.post("$ENGINE_URL/party/client/join") {
                                                    contentType(ContentType.Application.Json)
                                                    setBody("""{"host_ip":"${host.ip}","port":${host.port},"fine_offset_ms":$fineOffsetMs}""")
                                                }
                                            }
                                            refreshStatus()
                                        }.onFailure { statusError = it.message }
                                        busy = false
                                    }
                                }
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("${host.name} (${host.ip})", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                if (host.track.isNotBlank()) {
                                    Text(host.track, color = Color(0xFF9898A2), fontSize = 10.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                            Text(uiText("เข้าร่วม", "Join"), color = Color(0xFF60A5FA), fontSize = 11.5.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                } else {
                    Text(
                        uiText("ยังไม่พบเครื่องหลักอัตโนมัติ — กรอก IP ของเครื่องหลักด้านล่างได้เลย", "No hosts auto-discovered yet — enter Host IP below"),
                        color = Color(0xFF888894),
                        fontSize = 11.sp,
                    )
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = manualHostIp,
                        onValueChange = { manualHostIp = it },
                        placeholder = { Text("192.168.1.x", color = Color(0xFF70707C), fontSize = 12.sp) },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedTextColor = Color.White,
                            unfocusedTextColor = Color.White,
                            focusedBorderColor = AppleRed,
                            unfocusedBorderColor = Color.White.copy(alpha = 0.2f),
                        ),
                    )
                    Button(
                        enabled = !busy && session.engineConnected && (mode == "client" || manualHostIp.isNotBlank()),
                        onClick = {
                            busy = true
                            statusError = null
                            scope.launch {
                                runCatching {
                                    withContext(Dispatchers.IO) {
                                        if (mode == "client") {
                                            http.post("$ENGINE_URL/party/client/leave")
                                        } else {
                                            val ipClean = manualHostIp.trim()
                                            http.post("$ENGINE_URL/party/client/join") {
                                                contentType(ContentType.Application.Json)
                                                setBody("""{"host_ip":"$ipClean","port":8766,"fine_offset_ms":$fineOffsetMs}""")
                                            }
                                        }
                                    }
                                    refreshStatus()
                                }.onFailure { statusError = it.message }
                                busy = false
                            }
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = if (mode == "client") Color(0xFF3A3A44) else Color(0xFF2563EB)),
                        shape = RoundedCornerShape(10.dp),
                    ) {
                        Text(if (mode == "client") uiText("ออก", "Leave") else uiText("เชื่อมต่อ", "Join"), color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    }
                }

                // Fine-tune delay slider for tight speaker sync
                if (mode == "client") {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(uiText("ปรับจูนดีเลย์เสียง (Sync Offset)", "Audio Sync Fine-Tune"), color = Color.White.copy(alpha = 0.85f), fontSize = 11.5.sp)
                        Text("${if (fineOffsetMs >= 0) "+" else ""}${fineOffsetMs.toInt()} ms", color = Color(0xFF60A5FA), fontSize = 11.5.sp, fontWeight = FontWeight.Bold)
                    }
                    Slider(
                        value = fineOffsetMs,
                        onValueChange = { v ->
                            fineOffsetMs = v
                            scope.launch(Dispatchers.IO) {
                                runCatching {
                                    http.post("$ENGINE_URL/party/offset") {
                                        contentType(ContentType.Application.Json)
                                        setBody("""{"fine_offset_ms":${v.toInt()}}""")
                                    }
                                }
                            }
                        },
                        valueRange = -150f..150f,
                        colors = SliderDefaults.colors(thumbColor = Color.White, activeTrackColor = Color(0xFF60A5FA)),
                    )
                }
            }
        }
    }
}
