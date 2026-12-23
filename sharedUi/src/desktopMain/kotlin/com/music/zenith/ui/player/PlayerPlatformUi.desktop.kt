package com.music.zenith.ui.player

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.RenderEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.translate
import java.util.Locale

internal actual fun uptimeMillis(): Long = System.nanoTime() / 1_000_000L

internal actual val renderEffectBlurSupported: Boolean = true

internal actual val fluidArtworkSupported: Boolean = false

internal actual class FluidArtworkShader actual constructor() {
    actual fun effect(
        incoming: Boolean,
        progress: Float,
        direction: Float,
        punch: Float,
        seed: Float,
        width: Float,
        height: Float,
    ): RenderEffect? = null
}

internal actual val fluidMeshSupported: Boolean = false

internal actual fun softwareCopy(image: ImageBitmap): ImageBitmap = image

internal actual class FluidMeshWarp actual constructor() {
    actual fun draw(
        scope: DrawScope,
        image: ImageBitmap,
        progress: Float,
        direction: Float,
        punch: Float,
        seed: Float,
    ) {}
}

@Composable
internal actual fun KeepScreenOn(enabled: Boolean) {}

@Composable
internal actual fun appLanguageTag(): String = Locale.getDefault().toLanguageTag()

@Composable
actual fun PlayerBackHandler(enabled: Boolean, onBack: () -> Unit) {}

internal actual val drawerFollowsListScroll: Boolean = false

internal actual fun DrawScope.clipShiftedDown(
    left: Float,
    top: Float,
    right: Float,
    bottom: Float,
    dy: Float,
    block: DrawScope.() -> Unit,
) {
    clipRect(left = left, top = top, right = right, bottom = bottom) {
        translate(top = dy) {
            block()
        }
    }
}
