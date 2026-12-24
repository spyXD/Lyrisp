package com.music.zenith.desktoporiginal

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowDropDown
import androidx.compose.material.icons.rounded.ChevronLeft
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Equalizer
import androidx.compose.material.icons.rounded.RestartAlt
import kotlinx.coroutines.launch
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.onPointerEvent
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.chrisbanes.haze.HazeState

/**
 * Apple Music macOS style 10-Band Graphic Equalizer Popover (Phase 3):
 * - 10 frequency bands (32Hz..16kHz), -12 dB to +12 dB
 * - Preamp slider (-12 dB to +12 dB)
 * - Live response curve Canvas + 13 Apple Music Presets
 * - Phase 3 maps 10 bands + preamp to 3-band eq_gains until Phase 4 Python 10-band DSP.
 */
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
fun Equalizer10BandPopover(
    session: ZenithSessionState,
    haze: HazeState,
    onApplyEq: (preset: String, bands10: List<Float>, preamp: Float) -> Unit,
) {
    var presetMenuOpen by remember { mutableStateOf(false) }
    var saveDialogOpen by remember { mutableStateOf(false) }
    var customPresetName by remember { mutableStateOf("") }
    var customPresetNote by remember { mutableStateOf("") }
    val customPresetsFile = remember { java.io.File(System.getProperty("user.home"), ".lyrisp/custom_eq_presets.json") }
    var customPresets by remember {
        mutableStateOf(
            runCatching {
                if (!customPresetsFile.exists()) emptyList<Triple<String, String, List<Float>>>()
                else {
                    val arr = kotlinx.serialization.json.Json.parseToJsonElement(customPresetsFile.readText(Charsets.UTF_8)) as? kotlinx.serialization.json.JsonArray
                    arr?.mapNotNull { el ->
                        val o = el as? kotlinx.serialization.json.JsonObject ?: return@mapNotNull null
                        val n = (o["name"] as? kotlinx.serialization.json.JsonPrimitive)?.content ?: return@mapNotNull null
                        val note = (o["note"] as? kotlinx.serialization.json.JsonPrimitive)?.content.orEmpty()
                        val gains = (o["gains"] as? kotlinx.serialization.json.JsonArray)?.mapNotNull { (it as? kotlinx.serialization.json.JsonPrimitive)?.content?.toFloatOrNull() } ?: return@mapNotNull null
                        if (gains.size == 10) Triple(n, note, gains) else null
                    } ?: emptyList()
                }
            }.getOrDefault(emptyList())
        )
    }
    fun persistCustomPresets(list: List<Triple<String, String, List<Float>>>) {
        customPresets = list
        runCatching {
            customPresetsFile.parentFile?.mkdirs()
            val arr = kotlinx.serialization.json.buildJsonArray {
                list.forEach { (n, note, g) ->
                    add(kotlinx.serialization.json.buildJsonObject {
                        put("name", kotlinx.serialization.json.JsonPrimitive(n))
                        put("note", kotlinx.serialization.json.JsonPrimitive(note))
                        put("gains", kotlinx.serialization.json.buildJsonArray { g.forEach { add(kotlinx.serialization.json.JsonPrimitive(it)) } })
                    })
                }
            }
            customPresetsFile.writeText(arr.toString(), Charsets.UTF_8)
        }
    }

    Box(
        modifier = Modifier
            .width(720.dp)
            .liquidGlassMenu(
                hazeState = haze,
                shape = RoundedCornerShape(24.dp),
                liveBackground = true,
            )
            // Absorb taps inside modal so parent backdrop dismiss handler doesn't close prematurely
            .pointerInput(Unit) { detectTapGestures { } }
            .padding(20.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
            // Header row: Title + Preset Dropdown + Reset + Close
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Icon(Icons.Rounded.Equalizer, contentDescription = null, tint = AppleRed, modifier = Modifier.size(22.dp))
                    Column {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text("Equalizer", color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                            if (session.spatialEnabled) {
                                Box(
                                    modifier = Modifier
                                        .clip(CircleShape)
                                        .background(Color.White.copy(alpha = 0.14f))
                                        .border(0.75.dp, Color.White.copy(alpha = 0.24f), CircleShape)
                                        .padding(horizontal = 8.dp, vertical = 2.dp),
                                ) {
                                    Text(
                                        "Surround Sound",
                                        color = Color.White.copy(alpha = 0.92f),
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                }
                            }
                        }
                        Text(
                            "10-Band Graphic EQ · -12 dB to +12 dB",
                            color = Color.White.copy(alpha = 0.58f),
                            fontSize = 11.sp,
                        )
                    }
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Box {
                        Row(
                            modifier = Modifier
                                .clip(RoundedCornerShape(10.dp))
                                .background(Color.White.copy(alpha = 0.12f))
                                .border(0.75.dp, Color.White.copy(alpha = 0.2f), RoundedCornerShape(10.dp))
                                .pointerHoverIcon(PointerIcon.Hand)
                                .clickable { presetMenuOpen = true }
                                .padding(horizontal = 12.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Text(session.eqPreset, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                            Icon(Icons.Rounded.ArrowDropDown, contentDescription = "Presets", tint = Color.White, modifier = Modifier.size(18.dp))
                        }
                        DropdownMenu(
                            expanded = presetMenuOpen,
                            onDismissRequest = { presetMenuOpen = false },
                            modifier = Modifier.background(Color(0xF51F1F28)),
                        ) {
                            customPresets.forEach { (name, note, curve) ->
                                DropdownMenuItem(
                                    text = {
                                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(
                                                    "★ $name",
                                                    color = if (session.eqPreset == name) AppleRed else Color(0xFF34D399),
                                                    fontWeight = FontWeight.SemiBold,
                                                    fontSize = 13.sp,
                                                )
                                                if (note.isNotBlank()) {
                                                    Text(note, color = Color(0xFF9898A2), fontSize = 10.sp)
                                                }
                                            }
                                            Text(
                                                "✕",
                                                color = Color(0xFFFF6961),
                                                fontSize = 12.sp,
                                                modifier = Modifier
                                                    .padding(start = 8.dp)
                                                    .clickable { persistCustomPresets(customPresets.filterNot { it.first == name }) },
                                            )
                                        }
                                    },
                                    onClick = {
                                        presetMenuOpen = false
                                        session.eqPreset = name
                                        session.eq10Gains = curve
                                        onApplyEq(name, curve, session.eqPreamp)
                                    },
                                )
                            }
                            EQ_10_PRESETS.forEach { (name, curve) ->
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            name,
                                            color = if (session.eqPreset == name) AppleRed else Color.White,
                                            fontWeight = if (session.eqPreset == name) FontWeight.Bold else FontWeight.Normal,
                                            fontSize = 13.sp,
                                        )
                                    },
                                    onClick = {
                                        presetMenuOpen = false
                                        session.eqPreset = name
                                        session.eq10Gains = curve
                                        onApplyEq(name, curve, session.eqPreamp)
                                    },
                                )
                            }
                        }
                    }

                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .background(AppleRed.copy(alpha = 0.20f))
                            .border(0.75.dp, AppleRed.copy(alpha = 0.45f), RoundedCornerShape(10.dp))
                            .pointerHoverIcon(PointerIcon.Hand)
                            .clickable {
                                customPresetName = ""
                                customPresetNote = ""
                                saveDialogOpen = true
                            }
                            .padding(horizontal = 10.dp, vertical = 7.dp),
                    ) {
                        Text(uiText("+ บันทึก", "+ Save"), color = Color.White, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold)
                    }
                    IconButton(
                        onClick = {
                            val flat = EQ_10_PRESETS["Flat"] ?: List(10) { 0f }
                            session.eqPreset = "Flat"
                            session.eq10Gains = flat
                            session.eqPreamp = 0f
                            onApplyEq("Flat", flat, 0f)
                        },
                        modifier = Modifier.size(32.dp).pcHoverHighlight(CircleShape),
                    ) {
                        Icon(Icons.Rounded.RestartAlt, contentDescription = "Reset Flat", tint = Color.White.copy(alpha = 0.85f), modifier = Modifier.size(18.dp))
                    }
                    IconButton(
                        onClick = { session.closeOverlays() },
                        modifier = Modifier.size(32.dp).pcHoverHighlight(CircleShape),
                    ) {
                        Icon(Icons.Rounded.Close, contentDescription = "Close EQ", tint = Color.White, modifier = Modifier.size(18.dp))
                    }
                }
            }

            if (saveDialogOpen) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(Color.White.copy(alpha = 0.08f))
                        .border(0.75.dp, Color.White.copy(alpha = 0.16f), RoundedCornerShape(12.dp))
                        .padding(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedTextField(
                        value = customPresetName,
                        onValueChange = { customPresetName = it },
                        placeholder = { Text(uiText("ชื่อพรีเซ็ต (เช่น เบสกลางคืน)", "Preset name"), fontSize = 12.sp) },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                        colors = OutlinedTextFieldDefaults.colors(focusedTextColor = Color.White, unfocusedTextColor = Color.White),
                    )
                    OutlinedTextField(
                        value = customPresetNote,
                        onValueChange = { customPresetNote = it },
                        placeholder = { Text(uiText("โน้ตไว้เพื่ออะไร (ไม่บังคับ)", "Purpose note (optional)"), fontSize = 12.sp) },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                        colors = OutlinedTextFieldDefaults.colors(focusedTextColor = Color.White, unfocusedTextColor = Color.White),
                    )
                    Button(
                        onClick = {
                            val clean = customPresetName.trim()
                            if (clean.isNotEmpty()) {
                                val next = customPresets.filterNot { it.first.equals(clean, true) } +
                                    Triple(clean, customPresetNote.trim(), session.eq10Gains.toList())
                                persistCustomPresets(next)
                                session.eqPreset = clean
                                saveDialogOpen = false
                            }
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = AppleRed),
                        shape = RoundedCornerShape(8.dp),
                    ) {
                        Text(uiText("บันทึก", "Save"), color = Color.White, fontSize = 12.sp)
                    }
                    TextButton(onClick = { saveDialogOpen = false }) {
                        Text(uiText("ยกเลิก", "Cancel"), color = Color(0xFFAEAEB8), fontSize = 12.sp)
                    }
                }
            }

            // Quick Preset Chips (13 Apple Music Presets — supports Mouse Wheel horizontal scroll + < / > buttons!)
            val presetsListState = rememberLazyListState()
            val presetsScope = rememberCoroutineScope()
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                IconButton(
                    onClick = { presetsScope.launch { presetsListState.scrollBy(-180f) } },
                    modifier = Modifier.size(26.dp).pcHoverHighlight(CircleShape),
                ) {
                    Icon(Icons.Rounded.ChevronLeft, contentDescription = "Scroll Presets Left", tint = Color.White.copy(alpha = 0.72f), modifier = Modifier.size(16.dp))
                }
                LazyRow(
                    state = presetsListState,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier
                        .weight(1f)
                        .onPointerEvent(PointerEventType.Scroll) { ev ->
                            val d = ev.changes.firstOrNull()?.scrollDelta ?: Offset.Zero
                            val delta = (if (kotlin.math.abs(d.x) > kotlin.math.abs(d.y)) d.x else d.y) * 56f
                            if (delta != 0f) {
                                presetsScope.launch { presetsListState.scrollBy(delta) }
                            }
                        },
                ) {
                    items(EQ_10_PRESETS.keys.toList()) { name ->
                        val selected = session.eqPreset == name
                        Box(
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(if (selected) AppleRed else Color.White.copy(alpha = 0.10f))
                                .border(
                                    width = 0.75.dp,
                                    color = if (selected) AppleRed else Color.White.copy(alpha = 0.16f),
                                    shape = CircleShape,
                                )
                                .pointerHoverIcon(PointerIcon.Hand)
                                .clickable {
                                    val curve = EQ_10_PRESETS[name] ?: List(10) { 0f }
                                    session.eqPreset = name
                                    session.eq10Gains = curve
                                    onApplyEq(name, curve, session.eqPreamp)
                                }
                                .padding(horizontal = 11.dp, vertical = 5.dp),
                        ) {
                            Text(
                                name,
                                color = Color.White,
                                fontSize = 11.sp,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                            )
                        }
                    }
                }
                IconButton(
                    onClick = { presetsScope.launch { presetsListState.scrollBy(180f) } },
                    modifier = Modifier.size(26.dp).pcHoverHighlight(CircleShape),
                ) {
                    Icon(Icons.Rounded.ChevronRight, contentDescription = "Scroll Presets Right", tint = Color.White.copy(alpha = 0.72f), modifier = Modifier.size(16.dp))
                }
            }

            // Main Graphic EQ Area: Preamp + 10 Bands + Connected Frequency Curve
            var selectedBandIdx by remember { mutableStateOf(0) }
            val eqFocusRequester = remember { androidx.compose.ui.focus.FocusRequester() }
            LaunchedEffect(Unit) {
                runCatching { eqFocusRequester.requestFocus() }
            }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(236.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(Color(0x550C0C12))
                    .border(0.75.dp, Color.White.copy(alpha = 0.12f), RoundedCornerShape(16.dp))
                    .focusRequester(eqFocusRequester)
                    .focusable()
                    .onPreviewKeyEvent { ev ->
                        if (ev.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                        val step = if (ev.isShiftPressed) 0.1f else 1.0f
                        when (ev.key) {
                            Key.DirectionUp -> {
                                if (selectedBandIdx == -1) {
                                    val next = ((session.eqPreamp + step).coerceIn(-12f, 12f) * 10f).toInt() / 10f
                                    session.eqPreamp = next
                                    onApplyEq(session.eqPreset, session.eq10Gains, next)
                                } else {
                                    val updated = session.eq10Gains.toMutableList()
                                    while (updated.size < 10) updated.add(0f)
                                    val cur = updated[selectedBandIdx]
                                    updated[selectedBandIdx] = kotlin.math.round(((cur + step).coerceIn(-12f, 12f)) * 10f) / 10f
                                    session.eq10Gains = updated
                                    session.eqPreset = "Custom"
                                    onApplyEq("Custom", updated, session.eqPreamp)
                                }
                                true
                            }
                            Key.DirectionDown -> {
                                if (selectedBandIdx == -1) {
                                    val next = ((session.eqPreamp - step).coerceIn(-12f, 12f) * 10f).toInt() / 10f
                                    session.eqPreamp = next
                                    onApplyEq(session.eqPreset, session.eq10Gains, next)
                                } else {
                                    val updated = session.eq10Gains.toMutableList()
                                    while (updated.size < 10) updated.add(0f)
                                    val cur = updated[selectedBandIdx]
                                    updated[selectedBandIdx] = kotlin.math.round(((cur - step).coerceIn(-12f, 12f)) * 10f) / 10f
                                    session.eq10Gains = updated
                                    session.eqPreset = "Custom"
                                    onApplyEq("Custom", updated, session.eqPreamp)
                                }
                                true
                            }
                            Key.DirectionLeft -> {
                                selectedBandIdx = (selectedBandIdx - 1).coerceAtLeast(-1)
                                true
                            }
                            Key.DirectionRight -> {
                                selectedBandIdx = (selectedBandIdx + 1).coerceAtMost(9)
                                true
                            }
                            else -> false
                        }
                    }
                    .padding(horizontal = 14.dp, vertical = 14.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxSize(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    // dB Scale labels
                    Column(
                        modifier = Modifier.fillMaxHeight().padding(top = 18.dp, bottom = 22.dp),
                        verticalArrangement = Arrangement.SpaceBetween,
                        horizontalAlignment = Alignment.End,
                    ) {
                        Text("+12 dB", color = Color.White.copy(alpha = 0.45f), fontSize = 9.5.sp)
                        Text("0 dB", color = Color.White.copy(alpha = 0.65f), fontSize = 9.5.sp, fontWeight = FontWeight.SemiBold)
                        Text("-12 dB", color = Color.White.copy(alpha = 0.45f), fontSize = 9.5.sp)
                    }

                    // Preamp vertical fader
                    VerticalEqSlider(
                        label = if (selectedBandIdx == -1) "Preamp •" else "Preamp",
                        dbValue = session.eqPreamp,
                        accentColor = Color(0xFF0A84FF),
                        onChange = { v ->
                            selectedBandIdx = -1
                            runCatching { eqFocusRequester.requestFocus() }
                            session.eqPreamp = v
                            onApplyEq(session.eqPreset, session.eq10Gains, v)
                        },
                    )

                    Box(
                        modifier = Modifier
                            .width(1.dp)
                            .fillMaxHeight()
                            .padding(vertical = 8.dp)
                            .background(Color.White.copy(alpha = 0.15f)),
                    )

                    // 10 Bands + Continuous Connected Curve Canvas
                    Box(modifier = Modifier.weight(1f).fillMaxHeight()) {
                        EqCurveBackdrop(
                            bands = session.eq10Gains,
                            modifier = Modifier.fillMaxSize().padding(top = 18.dp, bottom = 22.dp),
                        )
                        Row(
                            modifier = Modifier.fillMaxSize(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            EQ_10_FREQS.forEachIndexed { idx, freq ->
                                val db = session.eq10Gains.getOrElse(idx) { 0f }
                                VerticalEqSlider(
                                    label = if (selectedBandIdx == idx) "$freq •" else freq,
                                    dbValue = db,
                                    accentColor = AppleRed,
                                    onChange = { v ->
                                        selectedBandIdx = idx
                                        runCatching { eqFocusRequester.requestFocus() }
                                        val updated = session.eq10Gains.toMutableList()
                                        while (updated.size < 10) updated.add(0f)
                                        updated[idx] = v
                                        session.eq10Gains = updated
                                        session.eqPreset = "Custom"
                                        onApplyEq("Custom", updated, session.eqPreamp)
                                    },
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun EqCurveBackdrop(
    bands: List<Float>,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val midY = h * 0.5f

        // Subtle horizontal dB guide lines (+12, +6, 0, -6, -12)
        listOf(0f, 0.25f, 0.5f, 0.75f, 1.0f).forEach { frac ->
            val y = h * frac
            val isZero = frac == 0.5f
            drawLine(
                color = Color.White.copy(alpha = if (isZero) 0.26f else 0.08f),
                start = Offset(0f, y),
                end = Offset(w, y),
                strokeWidth = if (isZero) 1.3f else 0.8f,
            )
        }

        if (bands.size >= 10) {
            val stepX = w / 10f
            val pts = bands.take(10).mapIndexed { i, db ->
                val norm = ((db.coerceIn(-12f, 12f) + 12f) / 24f)
                Offset(x = stepX * (i + 0.5f), y = h * (1f - norm))
            }

            val linePath = Path().apply {
                moveTo(pts.first().x, pts.first().y)
                for (i in 0 until pts.lastIndex) {
                    val p0 = pts[i]
                    val p1 = pts[i + 1]
                    val cx = (p0.x + p1.x) * 0.5f
                    cubicTo(cx, p0.y, cx, p1.y, p1.x, p1.y)
                }
            }

            val fillPath = Path().apply {
                addPath(linePath)
                lineTo(pts.last().x, midY)
                lineTo(pts.first().x, midY)
                close()
            }

            drawPath(
                path = fillPath,
                brush = Brush.verticalGradient(
                    colors = listOf(AppleRed.copy(alpha = 0.24f), Color.Transparent),
                ),
            )
            drawPath(
                path = linePath,
                color = AppleRed.copy(alpha = 0.85f),
                style = Stroke(width = 2.2f, cap = StrokeCap.Round, join = StrokeJoin.Round),
            )
        }
    }
}

@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
private fun VerticalEqSlider(
    label: String,
    dbValue: Float,
    accentColor: Color,
    onChange: (Float) -> Unit,
) {
    val norm by animateFloatAsState(
        targetValue = ((dbValue.coerceIn(-12f, 12f) + 12f) / 24f),
        animationSpec = tween(75),
    )
    var trackHeightPx by remember { mutableStateOf(160f) }

    Column(
        modifier = Modifier.width(46.dp).fillMaxHeight(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = "${if (dbValue >= 0.05f) "+" else ""}${"%.1f".format(dbValue)}",
            color = if (kotlin.math.abs(dbValue) > 0.1f) Color.White else Color.White.copy(alpha = 0.52f),
            fontSize = 10.sp,
            fontWeight = FontWeight.SemiBold,
        )

        Box(
            modifier = Modifier
                .weight(1f)
                .width(34.dp)
                .padding(vertical = 4.dp)
                .pointerHoverIcon(PointerIcon.Hand)
                .onSizeChanged { trackHeightPx = it.height.toFloat().coerceAtLeast(1f) }
                .onPointerEvent(PointerEventType.Scroll) { ev ->
                    val dy = ev.changes.firstOrNull()?.scrollDelta?.y ?: 0f
                    if (dy != 0f) {
                        onChange((dbValue - dy * 0.8f).coerceIn(-12f, 12f))
                    }
                }
                .pointerInput(Unit) {
                    detectTapGestures { offset ->
                        val frac = (1f - (offset.y / trackHeightPx)).coerceIn(0f, 1f)
                        onChange((frac * 24f - 12f).coerceIn(-12f, 12f))
                    }
                }
                .pointerInput(Unit) {
                    detectVerticalDragGestures { change, _ ->
                        change.consume()
                        val frac = (1f - (change.position.y / trackHeightPx)).coerceIn(0f, 1f)
                        onChange((frac * 24f - 12f).coerceIn(-12f, 12f))
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val cx = size.width * 0.5f
                val topPad = 7f
                val botPad = size.height - 7f
                val usable = (botPad - topPad).coerceAtLeast(1f)
                val knobY = botPad - norm * usable
                val zeroY = botPad - 0.5f * usable

                // Rail track
                drawLine(
                    color = Color.White.copy(alpha = 0.22f),
                    start = Offset(cx, topPad),
                    end = Offset(cx, botPad),
                    strokeWidth = 4f,
                    cap = StrokeCap.Round,
                )
                // Active highlight from 0dB center line to current value
                drawLine(
                    color = accentColor.copy(alpha = 0.88f),
                    start = Offset(cx, zeroY),
                    end = Offset(cx, knobY),
                    strokeWidth = 4f,
                    cap = StrokeCap.Round,
                )
                // Thumb knob
                drawCircle(
                    color = Color.White,
                    radius = 7.5f,
                    center = Offset(cx, knobY),
                )
                drawCircle(
                    color = accentColor,
                    radius = 3.2f,
                    center = Offset(cx, knobY),
                )
            }
        }

        Text(
            text = label,
            color = Color.White.copy(alpha = 0.72f),
            fontSize = 10.sp,
            fontWeight = FontWeight.Medium,
        )
    }
}
