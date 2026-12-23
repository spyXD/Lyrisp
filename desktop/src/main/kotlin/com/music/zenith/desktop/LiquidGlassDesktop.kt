package com.music.zenith.desktop

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.chrisbanes.haze.ExperimentalHazeApi
import dev.chrisbanes.haze.HazeInputScale
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.HazeStyle
import dev.chrisbanes.haze.HazeTint
import dev.chrisbanes.haze.hazeEffect

/**
 * Desktop port of Zenith's iOS 26 / Android Liquid Glass surfaces:
 * - Real-time backdrop blur via Haze (at 0.33x input scale, matching Zenith's OptimizedHaze.kt)
 * - Diagonal specular glass rim (bright top-left catchlight -> subtle bottom-right reflection)
 * - Inner frosted sheen & soft elevation shadow
 */
@OptIn(ExperimentalHazeApi::class)
fun Modifier.liquidGlass(
    hazeState: HazeState,
    shape: Shape = RoundedCornerShape(22.dp),
    tint: Color = Color(0xFF1C1C22),
    tintAlpha: Float = 0.52f,
    blurRadius: Dp = 26.dp,
    borderWidth: Dp = 1.dp,
    elevation: Dp = 14.dp,
): Modifier = composed {
    val style = remember(tint, tintAlpha, blurRadius) {
        HazeStyle(
            backgroundColor = tint.copy(alpha = 0.85f),
            tints = listOf(HazeTint(tint.copy(alpha = tintAlpha))),
            blurRadius = blurRadius,
            noiseFactor = 0.04f,
            fallbackTint = HazeTint(tint.copy(alpha = 0.88f)),
        )
    }
    val rimBrush = remember {
        Brush.linearGradient(
            colorStops = arrayOf(
                0.0f to Color.White.copy(alpha = 0.42f),
                0.32f to Color.White.copy(alpha = 0.14f),
                0.72f to Color.White.copy(alpha = 0.06f),
                1.0f to Color.White.copy(alpha = 0.24f),
            )
        )
    }
    val innerSheen = remember {
        Brush.verticalGradient(
            listOf(
                Color.White.copy(alpha = 0.12f),
                Color.Transparent,
                Color.Black.copy(alpha = 0.14f),
            )
        )
    }
    this
        .shadow(elevation, shape, ambientColor = Color.Black.copy(alpha = 0.6f), spotColor = Color.Black.copy(alpha = 0.7f))
        .clip(shape)
        .hazeEffect(hazeState, style) {
            inputScale = HazeInputScale.Fixed(0.33f)
        }
        .background(innerSheen)
        .border(borderWidth, rimBrush, shape)
}

/**
 * iOS 26 / Zenith Android `IosSlider` style capsule slider:
 * Slim sleek track at rest, smoothly expands with a glowing fill when pressed/dragged.
 */
@Composable
fun LiquidGlassSlider(
    value: Float,
    onValueChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    activeColor: Color = Color.White,
    inactiveColor: Color = Color.White.copy(alpha = 0.22f),
    restHeight: Dp = 6.dp,
    activeHeight: Dp = 11.dp,
) {
    var dragging by remember { mutableStateOf(false) }
    var widthPx by remember { mutableStateOf(1f) }
    val clamped = value.coerceIn(0f, 1f)
    val trackHeight by animateDpAsState(
        targetValue = if (dragging) activeHeight else restHeight,
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow)
    )

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(26.dp)
            .onSizeChanged { widthPx = it.width.toFloat().coerceAtLeast(1f) }
            .pointerInput(Unit) {
                detectTapGestures { offset ->
                    onValueChange((offset.x / widthPx).coerceIn(0f, 1f))
                }
            }
            .pointerInput(Unit) {
                detectHorizontalDragGestures(
                    onDragStart = { offset ->
                        dragging = true
                        onValueChange((offset.x / widthPx).coerceIn(0f, 1f))
                    },
                    onDragEnd = { dragging = false },
                    onDragCancel = { dragging = false },
                    onHorizontalDrag = { change, _ ->
                        change.consume()
                        onValueChange((change.position.x / widthPx).coerceIn(0f, 1f))
                    }
                )
            },
        contentAlignment = Alignment.CenterStart
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(trackHeight)
                .clip(CircleShape)
                .background(inactiveColor)
                .border(0.5.dp, Color.White.copy(alpha = 0.16f), CircleShape)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(clamped)
                    .fillMaxHeight()
                    .clip(CircleShape)
                    .background(
                        Brush.horizontalGradient(
                            listOf(activeColor.copy(alpha = 0.85f), activeColor)
                        )
                    )
            )
        }
    }
}

/**
 * Tactile spring-bouncy Liquid Glass pill button (inspired by Zenith's GlassJelly + PillSegmentedControl).
 */
@Composable
fun LiquidGlassPill(
    text: String,
    selected: Boolean,
    hazeState: HazeState,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    accent: Color = Color(0xFFFA243C),
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.94f else 1f,
        animationSpec = spring(dampingRatio = 0.55f, stiffness = Spring.StiffnessMedium)
    )
    val bgTint by animateColorAsState(
        targetValue = if (selected) accent else Color(0xFF24242C)
    )

    Row(
        modifier = modifier
            .scale(scale)
            .liquidGlass(
                hazeState = hazeState,
                shape = CircleShape,
                tint = bgTint,
                tintAlpha = if (selected) 0.78f else 0.42f,
                blurRadius = 18.dp,
                elevation = if (selected) 10.dp else 4.dp,
            )
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center
    ) {
        if (icon != null) {
            Icon(icon, contentDescription = null, tint = Color.White, modifier = Modifier.size(14.dp))
            Spacer(Modifier.width(5.dp))
        }
        Text(text, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
    }
}
