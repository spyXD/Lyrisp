package com.music.zenith.desktoporiginal

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.InsertDriveFile
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.chrisbanes.haze.HazeState
import kotlinx.coroutines.isActive
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Exact Desktop port of Mobile Zenith's 5-stage Liquid Glass `AudioPipelineDialog`:
 * - Frosted Liquid Glass modal sheet (`maxWidth = 440.dp`, `heightIn(max = 660.dp)`)
 * - Animated 5-stage vertical signal spine (`TRACK INFO`, `DECODER`, `RESAMPLER`, `DSP`, `OUTPUT DEVICE`)
 * - Traveling white photon pulse while `session.isPlaying`
 */
@Composable
fun DesktopAudioPipelineDialog(
    session: ZenithSessionState,
    hazeState: HazeState,
    onDismiss: () -> Unit,
) {
    val density = LocalDensity.current
    val isSignalActive = session.isPlaying && !session.pcSettings.reduceAnimation

    val flowAlpha by animateFloatAsState(
        targetValue = if (isSignalActive) 1f else 0f,
        animationSpec = tween(
            durationMillis = if (isSignalActive) 450 else 320,
            easing = if (isSignalActive) LinearOutSlowInEasing else FastOutLinearInEasing,
        ),
    )

    var pulseProgress by remember { mutableFloatStateOf(0f) }

    LaunchedEffect(isSignalActive) {
        if (!isSignalActive) {
            pulseProgress = 0f
            return@LaunchedEffect
        }
        pulseProgress = 0f
        val anim = Animatable(0f)
        while (isActive) {
            anim.snapTo(0f)
            anim.animateTo(
                targetValue = 1f,
                animationSpec = tween(durationMillis = 2400, easing = LinearEasing),
            ) {
                pulseProgress = value
            }
        }
    }

    var columnCoordinates by remember { mutableStateOf<LayoutCoordinates?>(null) }
    val stageCenters = remember { mutableStateMapOf<Int, Offset>() }
    val interactionRadiusPx = with(density) { 24.dp.toPx() }

    val stageActivation: (Int) -> Float = { idx ->
        calculateStageActivation(idx, pulseProgress, flowAlpha, stageCenters, interactionRadiusPx)
    }
    val onStageIconPositioned: (Int, Offset) -> Unit = { idx, center ->
        if (stageCenters[idx] != center) stageCenters[idx] = center
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.54f))
            .pointerInput(Unit) { detectTapGestures { onDismiss() } },
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 440.dp)
                .fillMaxWidth(0.90f)
                .heightIn(max = 660.dp)
                .pointerInput(Unit) { detectTapGestures { } }
                .liquidGlass(
                    hazeState = hazeState,
                    shape = RoundedCornerShape(28.dp),
                    tint = Color(0xFF1A1A20),
                    tintAlpha = 0.52f,
                    blurRadius = 26.dp,
                    elevation = 24.dp,
                ),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            // Header
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp, vertical = 18.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    text = uiText("เส้นทางสัญญาณเสียง", "Audio Pipeline"),
                    color = Color.White,
                    fontSize = 19.sp,
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center,
                )
                Spacer(Modifier.height(3.dp))
                Text(
                    text = uiText("เส้นทางสัญญาณเสียงสด จากตัวถอดรหัสสู่เอาต์พุต", "Live signal path, decoder to output"),
                    color = Color.White.copy(alpha = 0.65f),
                    fontSize = 12.5.sp,
                    textAlign = TextAlign.Center,
                )
            }

            // Scrollable 5-stage Signal Spine
            Box(
                modifier = Modifier
                    .weight(1f, fill = false)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
            ) {
                Spacer(
                    Modifier
                        .matchParentSize()
                        .graphicsLayer {}
                        .drawBehind {
                            drawSignalFlow(stageCenters, flowAlpha, pulseProgress, interactionRadiusPx)
                        },
                )
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .onGloballyPositioned { columnCoordinates = it },
                ) {
                    // 1. Track Info Stage
                    val sourceRateText = pipelineRateText(session.pipelineSourceRate)
                    val bitrateText = if (session.pipelineBitrateKbps > 0) "${session.pipelineBitrateKbps} kbps" else "—"
                    val pcmRateText = if (session.pipelinePcmRateKbps > 0) "${session.pipelinePcmRateKbps} kbps" else "—"

                    DesktopPipelineRule()
                    DesktopPipelineSection(
                        stageIndex = 0,
                        icon = Icons.AutoMirrored.Rounded.InsertDriveFile,
                        title = uiText("ข้อมูลแทร็ก", "Track Info"),
                        columnCoordinates = columnCoordinates,
                        stageActivationProvider = stageActivation,
                        onStageIconPositioned = onStageIconPositioned,
                    ) {
                        DesktopPipelineRow(uiText("แหล่งที่มา", "Source"), session.pipelineSourceName)
                        DesktopPipelineRow(uiText("รูปแบบ", "Format"), session.pipelineSourceFormat)
                        DesktopPipelineRow(uiText("ความละเอียดบิต", "Bit Depth"), session.pipelineBitDepth)
                        DesktopPipelineRow(uiText("อัตราสุ่มตัวอย่าง", "Sample Rate"), sourceRateText)
                        DesktopPipelineRow(uiText("บิตเรต", "Bitrate"), bitrateText)
                        DesktopPipelineRow(uiText("อัตราข้อมูล PCM", "PCM Data Rate"), pcmRateText)
                        DesktopPipelineRow(uiText("แชนเนล", "Channels"), session.pipelineChannels)
                    }

                    // 2. Decoder Stage
                    DesktopPipelineRule()
                    DesktopPipelineSection(
                        stageIndex = 1,
                        icon = Icons.Rounded.Memory,
                        title = uiText("ตัวถอดรหัส", "Decoder"),
                        columnCoordinates = columnCoordinates,
                        stageActivationProvider = stageActivation,
                        onStageIconPositioned = onStageIconPositioned,
                    ) {
                        DesktopPipelineRow(uiText("ชื่อตัวถอดรหัส", "Decoder Name"), session.pipelineDecoder)
                        DesktopPipelineRow(uiText("รูปแบบ", "Format"), "${session.pipelinePcmFormat} / $sourceRateText")
                    }

                    // 3. Resampler Stage
                    DesktopPipelineRule()
                    DesktopPipelineSection(
                        stageIndex = 2,
                        icon = Icons.Rounded.Tune,
                        title = uiText("ตัวปรับอัตราตัวอย่าง (Resampler)", "Resampler"),
                        columnCoordinates = columnCoordinates,
                        stageActivationProvider = stageActivation,
                        onStageIconPositioned = onStageIconPositioned,
                    ) {
                        DesktopPipelineRow(uiText("อัตราเข้า/ออก", "I/O Rate"), session.pipelineResamplerIo)
                        DesktopPipelineRow(uiText("ประเภท", "Type"), session.pipelineResamplerType)
                        DesktopPipelineRow(uiText("จุดตัดความถี่", "Cutoff"), session.pipelineResamplerCutoff)
                        DesktopPipelineRow(uiText("คุณภาพ", "Quality"), session.pipelineResamplerQuality)
                    }

                    // 4. DSP Stage
                    DesktopPipelineRule()
                    DesktopPipelineSection(
                        stageIndex = 3,
                        icon = Icons.Rounded.GraphicEq,
                        title = uiText("ประมวลผลเสียง (DSP)", "DSP"),
                        columnCoordinates = columnCoordinates,
                        stageActivationProvider = stageActivation,
                        onStageIconPositioned = onStageIconPositioned,
                    ) {
                        DesktopPipelineRow(uiText("รูปแบบ PCM", "PCM Format"), session.pipelinePcmFormat)
                        DesktopPipelineRow(uiText("อัตราสุ่มตัวอย่าง", "Sample Rate"), pipelineRateText(session.pipelineSampleRate))
                        DesktopPipelineRow(uiText("เกน (Gain)", "Gain"), session.pipelineGainDbText)
                        DesktopPipelineRow(uiText("ค่าที่วัดได้", "Measured"), session.pipelineMeasuredLufsText)
                        DesktopPipelineRow(uiText("พรีเซ็ต EQ", "EQ Preset"), session.eqPreset)
                        DesktopPipelineRow(uiText("ขยายมิติสเตอริโอ", "Stereo Expand"), "${session.pipelineStereoExpandPct}%")
                        DesktopPipelineRow(uiText("บัฟเฟอร์", "Buffers"), session.pipelineBuffersText)
                        DesktopPipelineRow(uiText("API เอาต์พุต", "Output API"), session.pipelineOutputApi)
                        DesktopPipelineRow(
                            uiText("บิตตรงต้นฉบับ", "Bit-exact"),
                            if (session.pipelineBitExact) uiText("ใช่ (Bit-exact)", "Yes (Bit-exact)") else uiText("ไม่ (Mixed Path)", "No (Mixed Path)"),
                        )
                    }

                    // 5. Output Device Stage
                    DesktopPipelineRule()
                    DesktopPipelineSection(
                        stageIndex = 4,
                        icon = Icons.AutoMirrored.Rounded.VolumeUp,
                        title = uiText("อุปกรณ์เอาต์พุต", "Output Device"),
                        columnCoordinates = columnCoordinates,
                        stageActivationProvider = stageActivation,
                        onStageIconPositioned = onStageIconPositioned,
                    ) {
                        DesktopPipelineRow(uiText("ชื่ออุปกรณ์", "Device Name"), session.deviceName.ifBlank { uiText("ค่าเริ่มต้นระบบ", "System Default") })
                        DesktopPipelineRow(uiText("เส้นทาง", "Route"), session.pipelineRoute)
                        DesktopPipelineRow(uiText("การส่งข้อมูล", "Transport"), session.pipelineTransport)
                        DesktopPipelineRow(uiText("โหมดตรง (Direct)", "Direct"), session.pipelineDirectText)
                        DesktopPipelineRow(uiText("สตรีม", "Stream"), "${session.pipelinePcmFormat} / ${pipelineRateText(session.pipelineSampleRate)}")
                        DesktopPipelineRow(uiText("ระบบ", "System"), session.pipelineSystemText)
                        session.pipelineFallbackText?.takeIf { it.isNotBlank() }?.let { fb ->
                            DesktopPipelineRow(uiText("สำรอง (Fallback)", "Fallback"), fb)
                        }
                    }
                }
            }

            // Bottom hairline + Done action
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(0.5.dp)
                    .background(Color.White.copy(alpha = 0.14f)),
            )
            DesktopPipelineDoneAction(uiText("เสร็จสิ้น", "Done"), onClick = onDismiss)
        }
    }
}

private fun DrawScope.drawSignalFlow(
    stageCenters: Map<Int, Offset>,
    flowAlpha: Float,
    pulseProgress: Float,
    interactionRadiusPx: Float,
) {
    if (stageCenters.size < 5) return
    val p0 = stageCenters[0] ?: return
    val p1 = stageCenters[1] ?: return
    val p2 = stageCenters[2] ?: return
    val p3 = stageCenters[3] ?: return
    val p4 = stageCenters[4] ?: return

    val xCenter = p0.x
    val y0 = p0.y
    val y4 = p4.y
    val totalHeight = y4 - y0
    if (totalHeight <= 0f) return

    val stagePoints = listOf(p0, p1, p2, p3, p4)
    val nodeRadius = 11.5.dp.toPx()
    val busAlpha = if (flowAlpha > 0f) 0.22f + 0.06f * flowAlpha else 0.18f
    val busStroke = 2.dp.toPx()

    for (i in 0 until stagePoints.size - 1) {
        val yStart = stagePoints[i].y + nodeRadius
        val yEnd = stagePoints[i + 1].y - nodeRadius
        if (yEnd > yStart) {
            drawLine(
                color = Color.White.copy(alpha = busAlpha),
                start = Offset(xCenter, yStart),
                end = Offset(xCenter, yEnd),
                strokeWidth = busStroke,
                cap = StrokeCap.Butt,
            )
            if (flowAlpha > 0f) {
                drawLine(
                    color = Color.White.copy(alpha = 0.05f * flowAlpha),
                    start = Offset(xCenter, yStart),
                    end = Offset(xCenter, yEnd),
                    strokeWidth = 4.5.dp.toPx(),
                    cap = StrokeCap.Butt,
                )
            }
        }
    }

    if (flowAlpha > 0f && pulseProgress <= 0.95f) {
        val pulseVisibility = if (pulseProgress <= 0.85f) {
            1f
        } else {
            (1f - (pulseProgress - 0.85f) / 0.10f).coerceIn(0f, 1f)
        } * flowAlpha

        if (pulseVisibility > 0.01f) {
            val s = (pulseProgress / 0.85f).coerceIn(0f, 1f)
            val yPulse = y0 + s * totalHeight
            val tailLength = 38.dp.toPx()
            val leadLength = 8.dp.toPx()

            for (i in 0 until stagePoints.size - 1) {
                val yStart = stagePoints[i].y + nodeRadius
                val yEnd = stagePoints[i + 1].y - nodeRadius
                if (yEnd <= yStart) continue
                val pStart = max(yStart, yPulse - tailLength)
                val pEnd = min(yEnd, yPulse + leadLength)
                if (pEnd > pStart) {
                    val haloBrush = Brush.verticalGradient(
                        colorStops = arrayOf(
                            0.0f to Color.Transparent,
                            0.60f to Color.White.copy(alpha = 0.14f * pulseVisibility),
                            0.88f to Color.White.copy(alpha = 0.28f * pulseVisibility),
                            1.0f to Color.Transparent,
                        ),
                        startY = yPulse - tailLength,
                        endY = yPulse + leadLength,
                    )
                    drawLine(
                        brush = haloBrush,
                        start = Offset(xCenter, pStart),
                        end = Offset(xCenter, pEnd),
                        strokeWidth = 6.dp.toPx(),
                        cap = StrokeCap.Butt,
                    )
                    val coreBrush = Brush.verticalGradient(
                        colorStops = arrayOf(
                            0.0f to Color.Transparent,
                            0.50f to Color.White.copy(alpha = 0.45f * pulseVisibility),
                            0.86f to Color.White.copy(alpha = 0.98f * pulseVisibility),
                            1.0f to Color.Transparent,
                        ),
                        startY = yPulse - tailLength,
                        endY = yPulse + leadLength,
                    )
                    drawLine(
                        brush = coreBrush,
                        start = Offset(xCenter, pStart),
                        end = Offset(xCenter, pEnd),
                        strokeWidth = 2.25.dp.toPx(),
                        cap = StrokeCap.Butt,
                    )
                    if (yPulse in yStart..yEnd) {
                        val headCenter = Offset(xCenter, yPulse)
                        drawCircle(
                            brush = Brush.radialGradient(
                                colors = listOf(
                                    Color.White.copy(alpha = 0.35f * pulseVisibility),
                                    Color.Transparent,
                                ),
                                center = headCenter,
                                radius = 7.dp.toPx(),
                            ),
                            radius = 7.dp.toPx(),
                            center = headCenter,
                        )
                        drawCircle(
                            color = Color.White.copy(alpha = 0.98f * pulseVisibility),
                            radius = 1.75.dp.toPx(),
                            center = headCenter,
                        )
                    }
                }
            }
        }
    }

    for (i in stagePoints.indices) {
        val stageCenter = Offset(xCenter, stagePoints[i].y)
        val act = calculateStageActivation(i, pulseProgress, flowAlpha, stageCenters, interactionRadiusPx)
        drawCircle(color = Color(0xFF131315), radius = nodeRadius, center = stageCenter)
        val haloAlpha = 0.10f + 0.24f * act * flowAlpha
        drawCircle(
            brush = Brush.radialGradient(
                colorStops = arrayOf(
                    0.0f to Color.White.copy(alpha = haloAlpha * 0.40f),
                    0.45f to Color.White.copy(alpha = haloAlpha),
                    1.0f to Color.Transparent,
                ),
                center = stageCenter,
                radius = nodeRadius + 5.dp.toPx(),
            ),
            radius = nodeRadius + 5.dp.toPx(),
            center = stageCenter,
        )
        if (flowAlpha > 0f && act > 0.02f) {
            drawCircle(
                color = Color.White.copy(alpha = 0.20f * act * flowAlpha),
                radius = nodeRadius + 1.2.dp.toPx(),
                center = stageCenter,
                style = Stroke(width = 2.dp.toPx()),
            )
        }
        val ringAlpha = (0.35f + 0.55f * act * flowAlpha).coerceIn(0f, 1f)
        drawCircle(
            color = Color.White.copy(alpha = ringAlpha),
            radius = nodeRadius,
            center = stageCenter,
            style = Stroke(width = 1.dp.toPx()),
        )
        if (flowAlpha > 0f && act > 0.05f) {
            drawCircle(
                color = Color.White.copy(alpha = 0.60f * act * flowAlpha),
                radius = nodeRadius,
                center = stageCenter,
                style = Stroke(width = 1.5.dp.toPx()),
            )
        }
    }
}

private fun calculateStageActivation(
    stageIndex: Int,
    progress: Float,
    flowAlpha: Float,
    stageCenters: Map<Int, Offset>,
    interactionRadiusPx: Float,
): Float {
    if (flowAlpha <= 0.001f || stageCenters.size < 5) return 0f
    val p0 = stageCenters[0] ?: return 0f
    val p4 = stageCenters[4] ?: return 0f
    val totalHeight = p4.y - p0.y
    if (totalHeight <= 0f) return 0f
    val targetY = stageCenters[stageIndex]?.y ?: return 0f

    val yPulse = if (progress <= 0.85f) {
        val s = (progress / 0.85f).coerceIn(0f, 1f)
        p0.y + s * totalHeight
    } else {
        p4.y
    }
    val dy = abs(yPulse - targetY)
    if (dy > interactionRadiusPx) return 0f
    val p = 1f - (dy / interactionRadiusPx)
    val raw = (0.5f - 0.5f * kotlin.math.cos(p * Math.PI.toFloat())).coerceIn(0f, 1f)
    val absorption = if (stageIndex == 4 && progress > 0.85f) {
        if (progress >= 0.95f) 0f else 1f - ((progress - 0.85f) / 0.10f)
    } else 1f
    return (raw * absorption * flowAlpha).coerceIn(0f, 1f)
}

@Composable
private fun DesktopPipelineSection(
    stageIndex: Int,
    icon: ImageVector,
    title: String,
    columnCoordinates: LayoutCoordinates?,
    stageActivationProvider: (Int) -> Float,
    onStageIconPositioned: (Int, Offset) -> Unit,
    content: @Composable () -> Unit,
) {
    var iconCoordinates by remember { mutableStateOf<LayoutCoordinates?>(null) }

    fun reportCenter(child: LayoutCoordinates?, parent: LayoutCoordinates?) {
        if (child == null || parent == null || !child.isAttached || !parent.isAttached) return
        val center = parent.localPositionOf(child, Offset(child.size.width / 2f, child.size.height / 2f))
        onStageIconPositioned(stageIndex, center)
    }

    LaunchedEffect(iconCoordinates, columnCoordinates) {
        reportCenter(iconCoordinates, columnCoordinates)
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 14.dp, end = 16.dp, top = 12.dp, bottom = 12.dp),
    ) {
        Box(modifier = Modifier.size(24.dp), contentAlignment = Alignment.Center) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = Color.White,
                modifier = Modifier
                    .size(15.dp)
                    .onGloballyPositioned { coords ->
                        iconCoordinates = coords
                        reportCenter(coords, columnCoordinates)
                    }
                    .graphicsLayer {
                        val act = stageActivationProvider(stageIndex)
                        alpha = (0.80f + 0.20f * act).coerceIn(0f, 1f)
                    },
            )
        }
        Spacer(Modifier.width(14.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title.uppercase(),
                style = MaterialTheme.typography.bodyMedium.copy(
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.W600,
                    letterSpacing = 0.5.sp,
                ),
                color = Color.White,
                modifier = Modifier
                    .padding(top = 3.dp)
                    .graphicsLayer {
                        val act = stageActivationProvider(stageIndex)
                        alpha = (0.65f + 0.32f * act).coerceIn(0f, 1f)
                    },
            )
            Spacer(Modifier.height(7.dp))
            content()
        }
    }
}

@Composable
private fun DesktopPipelineRow(label: String, value: String) {
    Row(modifier = Modifier.fillMaxWidth().padding(vertical = 1.dp)) {
        val text = buildAnnotatedString {
            withStyle(SpanStyle(fontWeight = FontWeight.SemiBold, color = Color.White)) {
                append("$label: ")
            }
            withStyle(SpanStyle(fontWeight = FontWeight.Normal, color = Color.White.copy(alpha = 0.82f))) {
                append(value)
            }
        }
        Text(
            text = text,
            style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.5.sp, lineHeight = 17.sp),
        )
    }
}

@Composable
private fun DesktopPipelineRule(modifier: Modifier = Modifier.padding(start = 52.dp, end = 16.dp)) {
    Box(
        modifier
            .fillMaxWidth()
            .height(0.5.dp)
            .background(Color.White.copy(alpha = 0.14f)),
    )
}

@Composable
private fun DesktopPipelineDoneAction(label: String, onClick: () -> Unit) {
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(48.dp)
            .pointerHoverIcon(PointerIcon.Hand)
            .background(if (pressed) Color.White.copy(alpha = 0.09f) else Color.Transparent)
            .clickable(indication = null, interactionSource = interactionSource, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            fontSize = 16.5.sp,
            fontWeight = FontWeight.W600,
            color = Color.White,
        )
    }
}

private fun pipelineRateText(hz: Int): String = if (hz <= 0) {
    "—"
} else {
    "${"%.1f".format(Locale.ROOT, hz / 1000f).removeSuffix(".0")} kHz"
}
