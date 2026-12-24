package com.music.zenith.desktoporiginal

import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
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
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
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
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.sign

/**
 * Elastic Liquid Glass spring transitions matching mobile Zenith's droplet & morph physics:
 * Snappy spring expansion with natural subtle overshoot on enter, crisp shrink on exit.
 */
/** Long soft Apple Music landing curve from mobile `CoverTransition.kt` & `LandscapePlayer.kt`. */
val AppleCoverEasing = CubicBezierEasing(0.32f, 0.72f, 0f, 1f)

fun liquidGlassEnter(
    origin: TransformOrigin = TransformOrigin.Center,
): EnterTransition =
    fadeIn(tween(170, easing = AppleCoverEasing)) + scaleIn(
        initialScale = 0.86f,
        transformOrigin = origin,
        animationSpec = spring(dampingRatio = 0.68f, stiffness = 360f),
    )

fun liquidGlassExit(
    origin: TransformOrigin = TransformOrigin.Center,
): ExitTransition =
    fadeOut(tween(140, easing = AppleCoverEasing)) + scaleOut(
        targetScale = 0.90f,
        transformOrigin = origin,
        animationSpec = tween(150, easing = AppleCoverEasing),
    )

fun liquidGlassDropEnter(): EnterTransition =
    fadeIn(tween(150)) +
        slideInVertically(
            initialOffsetY = { -it - 16 },
            animationSpec = spring(dampingRatio = 0.54f, stiffness = 410f),
        ) +
        scaleIn(
            initialScale = 0.74f,
            transformOrigin = TransformOrigin(0.5f, 0f),
            animationSpec = spring(dampingRatio = 0.56f, stiffness = 410f),
        )

fun liquidGlassDropExit(): ExitTransition =
    fadeOut(tween(120)) +
        slideOutVertically(
            targetOffsetY = { -it - 16 },
            animationSpec = tween(150, easing = AppleCoverEasing),
        ) +
        scaleOut(
            targetScale = 0.80f,
            transformOrigin = TransformOrigin(0.5f, 0f),
            animationSpec = tween(130, easing = AppleCoverEasing),
        )

/**
 * Exact desktop port of mobile Zenith `LiquidGlass.kt`:
 * - Clear luminous lens blur (`12.dp` default matching mobile `BLUR_RADIUS_DP = 10f` clear clarity)
 * - Clean translucent tint (`0.16f` over lifted dark base) instead of muddy opaque gray so PC tester can verify readability directly
 * - Directional Apple Music specular rim arcs (`0.58f` top-left -> cyan/rose shimmer -> `0.40f` bottom-right)
 * - Top-left inner refraction catchlight glow & subtle top sheen
 */
private val IS_WINDOWS_OS: Boolean by lazy {
    System.getProperty("os.name").orEmpty().lowercase().contains("win")
}

@OptIn(ExperimentalHazeApi::class)
fun Modifier.liquidGlass(
    hazeState: HazeState,
    shape: Shape = RoundedCornerShape(22.dp),
    tint: Color = lerp(Color(0xFF121216), Color.White, 0.16f),
    tintAlpha: Float = 0.16f,
    blurRadius: Dp = 12.dp,
    borderWidth: Dp = 0.65.dp,
    elevation: Dp = 12.dp,
): Modifier = composed {
    val cfg = LocalPcGraphicsConfig.current
    val strengthNorm = ((cfg.blurScale - 0.15f) / (1.20f - 0.15f)).coerceIn(0f, 1f)
    val baseFactor = (blurRadius.value / 14f).coerceIn(0.75f, 1.35f)
    val effectiveBlur = if (cfg.enableDynamicBlur) {
        ((2f + 32f * strengthNorm) * baseFactor).coerceIn(2f, 36f).dp
    } else {
        0.dp
    }
    val effectiveInputScale = if (strengthNorm < 0.35f) {
        cfg.hazeInputScale.coerceAtLeast(0.45f)
    } else {
        cfg.hazeInputScale.coerceIn(0.24f, 0.45f)
    }
    val surfaceTint = remember(tint, tintAlpha, cfg.enableDynamicBlur, strengthNorm) {
        val baseTint = if (IS_WINDOWS_OS) lerp(tint, Color(0xFF101016), 0.18f) else lerp(tint, Color.White, 0.14f)
        val clearAlpha = if (cfg.enableDynamicBlur) {
            val winBoost = if (IS_WINDOWS_OS) 0.04f else 0f
            (tintAlpha + winBoost + 0.08f * strengthNorm).coerceIn(0.10f, 0.50f)
        } else {
            (tintAlpha + 0.56f).coerceIn(0.68f, 0.90f)
        }
        baseTint.copy(alpha = clearAlpha)
    }
    val style = remember(surfaceTint, effectiveBlur, strengthNorm) {
        HazeStyle(
            backgroundColor = Color.Transparent,
            tints = listOf(
                HazeTint(surfaceTint),
                HazeTint(Color.White.copy(alpha = (0.02f + 0.04f * strengthNorm).coerceIn(0.02f, 0.06f))),
            ),
            blurRadius = effectiveBlur,
            noiseFactor = 0.0f,
            fallbackTint = HazeTint(tint.copy(alpha = (tintAlpha + 0.36f).coerceAtMost(0.86f))),
        )
    }
    val rimBrush = remember(cfg.enableDynamicBlur) {
        val rimScale = if (cfg.enableDynamicBlur) 1.0f else 0.58f
        Brush.linearGradient(
            0.00f to Color.White.copy(alpha = 0.62f * rimScale),
            0.14f to Color(0xFFA8E0FF).copy(alpha = 0.26f * rimScale),
            0.32f to Color.White.copy(alpha = 0.03f * rimScale),
            0.68f to Color.White.copy(alpha = 0.03f * rimScale),
            0.86f to Color(0xFFFFB8D0).copy(alpha = 0.22f * rimScale),
            1.00f to Color.White.copy(alpha = 0.44f * rimScale),
        )
    }
    val sheenBrush = remember(cfg.enableDynamicBlur) {
        val topAlpha = if (cfg.enableDynamicBlur) (if (IS_WINDOWS_OS) 0.09f else 0.12f) else 0.045f
        Brush.verticalGradient(
            0.0f to Color.White.copy(alpha = topAlpha),
            0.36f to Color.White.copy(alpha = 0.02f),
            1.0f to Color.Transparent,
        )
    }
    val innerGlowBrush = remember(cfg.enableDynamicBlur) {
        Brush.linearGradient(
            0.0f to Color.White.copy(alpha = if (cfg.enableDynamicBlur) (if (IS_WINDOWS_OS) 0.12f else 0.18f) else 0.05f),
            0.32f to Color.Transparent,
        )
    }

    this
        .shadow(
            elevation = elevation,
            shape = shape,
            clip = false,
            ambientColor = Color.Black.copy(alpha = 0.22f),
            spotColor = Color.Black.copy(alpha = 0.30f),
        )
        .clip(shape)
        .let { m ->
            if (cfg.enableDynamicBlur) {
                m.hazeEffect(hazeState, style) {
                    inputScale = HazeInputScale.Fixed(effectiveInputScale)
                }
            } else {
                m.background(surfaceTint)
            }
        }
        .background(sheenBrush)
        .drawBehind {
            drawRect(brush = innerGlowBrush)
        }
        .border(borderWidth, rimBrush, shape)
}

/**
 * Exact desktop port of Zenith's `OptimizedHaze.kt` `menuFrost` / `liveMenuFrost`:
 * Blurs underlying UI/artwork past legibility under `MenuFrostDark (0xFF1C1C1E)` with clean frost balance
 * so colors glow through warmly with ZERO text bleed-through, finished with Zenith's Apple specular rim.
 */
@OptIn(ExperimentalHazeApi::class)
fun Modifier.liquidGlassMenu(
    hazeState: HazeState,
    shape: Shape = RoundedCornerShape(18.dp),
    liveBackground: Boolean = false,
    fill: Color = Color(0xFF1C1C1E),
    alpha: Float = 0.70f,
    blurRadius: Dp = 20.dp,
    elevation: Dp = 22.dp,
): Modifier = composed {
    val cfg = LocalPcGraphicsConfig.current
    val strengthNorm = ((cfg.blurScale - 0.15f) / (1.20f - 0.15f)).coerceIn(0f, 1f)
    val baseFactor = (blurRadius.value / 18f).coerceIn(0.85f, 1.30f)
    val effectiveBlur = if (cfg.enableDynamicBlur) {
        ((2f + 34f * strengthNorm) * baseFactor).coerceIn(2f, 36f).dp
    } else {
        0.dp
    }
    val effectiveAlpha = if (cfg.enableDynamicBlur) {
        (alpha - 0.14f + 0.12f * strengthNorm).coerceIn(0.44f, 0.74f)
    } else {
        (alpha + 0.24f).coerceIn(0.88f, 0.96f)
    }
    val style = remember(fill, effectiveAlpha, effectiveBlur, strengthNorm) {
        HazeStyle(
            backgroundColor = Color.Transparent,
            tints = listOf(
                HazeTint(fill.copy(alpha = effectiveAlpha)),
                HazeTint(Color.White.copy(alpha = (0.02f + 0.03f * strengthNorm).coerceIn(0.02f, 0.05f))),
            ),
            blurRadius = effectiveBlur,
            noiseFactor = 0f,
            fallbackTint = HazeTint(fill.copy(alpha = 0.92f)),
        )
    }
    val rimBrush = remember(cfg.enableDynamicBlur) {
        val rimScale = if (cfg.enableDynamicBlur) 1.0f else 0.55f
        Brush.linearGradient(
            0.00f to Color.White.copy(alpha = 0.56f * rimScale),
            0.14f to Color(0xFFA8E0FF).copy(alpha = 0.18f * rimScale),
            0.32f to Color.White.copy(alpha = 0.02f * rimScale),
            0.72f to Color.White.copy(alpha = 0.02f * rimScale),
            0.86f to Color(0xFFFFB8D0).copy(alpha = 0.14f * rimScale),
            1.00f to Color.White.copy(alpha = 0.38f * rimScale),
        )
    }
    val sheenBrush = remember(cfg.enableDynamicBlur) {
        Brush.verticalGradient(
            listOf(
                Color.White.copy(alpha = if (cfg.enableDynamicBlur) 0.08f else 0.035f),
                Color.White.copy(alpha = 0.0f),
            ),
        )
    }
    val scale = if (liveBackground) {
        if (strengthNorm < 0.35f) 0.35f else 0.22f
    } else {
        if (strengthNorm < 0.35f) cfg.hazeInputScale.coerceAtLeast(0.45f) else cfg.hazeInputScale.coerceIn(0.28f, 0.45f)
    }

    this
        .shadow(
            elevation = elevation,
            shape = shape,
            clip = false,
            ambientColor = Color.Black.copy(alpha = 0.38f),
            spotColor = Color.Black.copy(alpha = 0.48f),
        )
        .clip(shape)
        .let { m ->
            if (cfg.enableDynamicBlur) {
                m.hazeEffect(hazeState, style) {
                    inputScale = HazeInputScale.Fixed(scale)
                }
            } else {
                m.background(fill.copy(alpha = effectiveAlpha))
            }
        }
        .background(sheenBrush)
        .border(0.6.dp, rimBrush, shape)
}

/**
 * Exact desktop port of Zenith's `GlassJelly.kt` physics (`PRESS=1.06`, `GROW=5.dp`, `MIN_HOLD=90ms`):
 * Fluid elastic stretch & spring wobble when pressed/dragged, without ever consuming child click events.
 */
fun Modifier.glassJelly(
    pressScale: Float = GLASS_JELLY_PRESS,
    growDp: Dp = GLASS_JELLY_GROW,
): Modifier = composed {
    val scope = rememberCoroutineScope()
    val press = remember { Animatable(0f) }
    val offX = remember { Animatable(0f) }
    val offY = remember { Animatable(0f) }
    val stX = remember { Animatable(0f) }
    val stY = remember { Animatable(0f) }
    val density = LocalDensity.current
    val maxShift = with(density) { 2.dp.toPx() }
    val growPx = with(density) { growDp.toPx() }
    val maxGrow = (pressScale - 1f).coerceAtLeast(0f)
    val releaseJob = remember { arrayOfNulls<Job>(1) }

    this
        .pointerInput(Unit) {
            val slop = viewConfiguration.touchSlop
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                releaseJob[0]?.cancel()
                var lastUp = down.uptimeMillis
                scope.launch { press.animateTo(1f, spring(dampingRatio = 0.9f, stiffness = 450f)) }
                val follow = spring<Float>(dampingRatio = 0.9f, stiffness = 500f)
                var total = Offset.Zero
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Final)
                    val change = event.changes.firstOrNull { it.id == down.id }
                    if (change != null) lastUp = change.uptimeMillis
                    if (change == null || !change.pressed) break
                    total += change.positionChange()
                    fun soft(d: Float): Float = if (abs(d) <= slop) 0f else (abs(d) - slop) * sign(d)
                    val dx = soft(total.x)
                    val dy = soft(total.y)
                    val w = size.width.coerceAtLeast(1).toFloat()
                    val h = size.height.coerceAtLeast(1).toFloat()
                    val ax = (abs(dx) / w * 0.12f).coerceAtMost(0.012f)
                    val ay = (abs(dy) / h * 0.12f).coerceAtMost(0.012f)
                    val tx = (dx * 0.05f).coerceIn(-maxShift, maxShift)
                    val ty = (dy * 0.05f).coerceIn(-maxShift, maxShift)
                    scope.launch { offX.animateTo(tx, follow) }
                    scope.launch { offY.animateTo(ty, follow) }
                    scope.launch { stX.animateTo(ax - ay * 0.5f, follow) }
                    scope.launch { stY.animateTo(ay - ax * 0.5f, follow) }
                }
                val wobble = spring<Float>(dampingRatio = 0.78f, stiffness = 380f)
                val held = lastUp - down.uptimeMillis
                releaseJob[0] = scope.launch {
                    if (held < GLASS_JELLY_MIN_HOLD_MS) delay(GLASS_JELLY_MIN_HOLD_MS - held)
                    launch { press.animateTo(0f, wobble) }
                    launch { offX.animateTo(0f, wobble) }
                    launch { offY.animateTo(0f, wobble) }
                    launch { stX.animateTo(0f, wobble) }
                    launch { stY.animateTo(0f, wobble) }
                }
            }
        }
        .graphicsLayer {
            val p = press.value
            val w = size.width.coerceAtLeast(1f)
            val h = size.height.coerceAtLeast(1f)
            translationX = offX.value
            translationY = offY.value
            scaleX = 1f + p * minOf(maxGrow, growPx / w) + stX.value
            scaleY = 1f + p * minOf(maxGrow, growPx / h) + stY.value
        }
}

internal const val GLASS_JELLY_PRESS = 1.06f
internal const val GLASS_JELLY_MIN_HOLD_MS = 90L
internal val GLASS_JELLY_GROW = 5.dp

/**
 * PC-First hover + hand cursor + subtle glass lift highlight helper.
 */
fun Modifier.pcHoverHighlight(
    shape: Shape = RoundedCornerShape(10.dp),
    hoverColor: Color = Color.White.copy(alpha = 0.11f),
): Modifier = composed {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val bg by animateColorAsState(
        targetValue = if (hovered) hoverColor else Color.Transparent,
        animationSpec = spring(dampingRatio = 0.9f, stiffness = 600f),
    )
    this
        .hoverable(interaction)
        .pointerHoverIcon(PointerIcon.Hand)
        .clip(shape)
        .background(bg)
}

/**
 * Desktop port of Zenith's `IosSlider.kt` physics:
 * Smooth spring-damped progress & capsule track expansion on hover/drag, keeping PC click/drag accuracy 100%.
 */
@Composable
fun LiquidGlassSlider(
    value: Float,
    onValueChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    onValueChangeFinished: (() -> Unit)? = null,
    activeColor: Color = Color.White,
    inactiveColor: Color = Color.White.copy(alpha = 0.24f),
    restHeight: Dp = 5.dp,
    hoverHeight: Dp = 7.dp,
    activeHeight: Dp = 10.dp,
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    var dragging by remember { mutableStateOf(false) }
    var widthPx by remember { mutableStateOf(1f) }
    val currentOnValueChange by rememberUpdatedState(onValueChange)
    val currentOnValueChangeFinished by rememberUpdatedState(onValueChangeFinished)
    val clamped = value.coerceIn(0f, 1f)
    val smoothVal by animateFloatAsState(
        targetValue = clamped,
        animationSpec = if (dragging) spring(dampingRatio = 1f, stiffness = 2400f)
        else spring(dampingRatio = 0.92f, stiffness = 750f),
    )
    val trackHeight by animateDpAsState(
        targetValue = when {
            dragging -> activeHeight
            hovered -> hoverHeight
            else -> restHeight
        },
        animationSpec = spring(dampingRatio = 0.72f, stiffness = 420f),
    )
    val fillBrush = remember(activeColor) {
        Brush.horizontalGradient(
            listOf(activeColor.copy(alpha = 0.88f), activeColor),
        )
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(22.dp)
            .hoverable(interaction)
            .pointerHoverIcon(PointerIcon.Hand)
            .onSizeChanged { widthPx = it.width.toFloat().coerceAtLeast(1f) }
            .pointerInput(Unit) {
                detectTapGestures { offset ->
                    currentOnValueChange((offset.x / widthPx).coerceIn(0f, 1f))
                    currentOnValueChangeFinished?.invoke()
                }
            }
            .pointerInput(Unit) {
                detectHorizontalDragGestures(
                    onDragStart = { offset ->
                        dragging = true
                        currentOnValueChange((offset.x / widthPx).coerceIn(0f, 1f))
                    },
                    onDragEnd = {
                        dragging = false
                        currentOnValueChangeFinished?.invoke()
                    },
                    onDragCancel = {
                        dragging = false
                        currentOnValueChangeFinished?.invoke()
                    },
                    onHorizontalDrag = { change, _ ->
                        change.consume()
                        currentOnValueChange((change.position.x / widthPx).coerceIn(0f, 1f))
                    },
                )
            },
        contentAlignment = Alignment.CenterStart,
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(trackHeight)
                .clip(CircleShape)
                .background(inactiveColor)
                .border(0.5.dp, Color.White.copy(alpha = 0.16f), CircleShape)
                .drawBehind {
                    val w = size.width * smoothVal.coerceIn(0f, 1f)
                    if (w > 0.5f) {
                        drawRoundRect(
                            brush = fillBrush,
                            size = androidx.compose.ui.geometry.Size(w, size.height),
                            cornerRadius = CornerRadius(size.height / 2f, size.height / 2f),
                        )
                    }
                },
        )
    }
}

/**
 * Tactile spring-bouncy Liquid Glass pill button (matching Zenith `GlassJelly` + `LiquidGlass`).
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
    val hovered by interaction.collectIsHoveredAsState()
    val scale by animateFloatAsState(
        targetValue = when {
            pressed -> 0.95f
            hovered -> 1.03f
            else -> 1f
        },
        animationSpec = spring(dampingRatio = 0.72f, stiffness = 420f),
    )
    val bgTint by animateColorAsState(
        targetValue = when {
            selected -> accent
            hovered -> Color(0xFF42424C)
            else -> Color(0xFF282832)
        },
        animationSpec = spring(dampingRatio = 0.9f, stiffness = 500f),
    )

    Row(
        modifier = modifier
            .scale(scale)
            .glassJelly(pressScale = 1.045f)
            .hoverable(interaction)
            .pointerHoverIcon(PointerIcon.Hand)
            .liquidGlass(
                hazeState = hazeState,
                shape = CircleShape,
                tint = bgTint,
                tintAlpha = if (selected) 0.62f else 0.34f,
                blurRadius = 18.dp,
                elevation = if (selected) 10.dp else 4.dp,
            )
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        if (icon != null) {
            Icon(icon, contentDescription = null, tint = Color.White, modifier = Modifier.size(14.dp))
            Spacer(Modifier.width(5.dp))
        }
        Text(text, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
    }
}
