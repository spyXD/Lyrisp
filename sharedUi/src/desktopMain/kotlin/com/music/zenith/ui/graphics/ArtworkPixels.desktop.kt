package com.music.zenith.ui.graphics

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import coil3.Image
import coil3.request.ImageRequest
import coil3.toBitmap
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.Image as SkiaImage
import org.jetbrains.skia.ImageInfo
import java.nio.ByteBuffer
import java.nio.ByteOrder

private fun emptyFallbackImageBitmap(): ImageBitmap {
    val bmp = Bitmap()
    bmp.allocPixels(ImageInfo(1, 1, ColorType.BGRA_8888, ColorAlphaType.PREMUL))
    bmp.erase(0)
    bmp.setImmutable()
    return SkiaImage.makeFromBitmap(bmp).toComposeImageBitmap()
}

actual fun ImageRequest.Builder.forPixelAccess(): ImageRequest.Builder = this

actual fun Image.toImageBitmap(): ImageBitmap {
    val bmp = runCatching { toBitmap() }.getOrNull()
    if (bmp == null || bmp.isNull || bmp.isEmpty || bmp.width <= 0 || bmp.height <= 0) {
        return emptyFallbackImageBitmap()
    }
    return runCatching {
        SkiaImage.makeFromBitmap(bmp).toComposeImageBitmap()
    }.getOrElse {
        emptyFallbackImageBitmap()
    }
}

actual fun imageBitmapOf(pixels: IntArray, width: Int, height: Int): ImageBitmap {
    if (width <= 0 || height <= 0 || pixels.size < width * height) {
        return emptyFallbackImageBitmap()
    }
    return runCatching {
        val count = width * height
        val bmp = Bitmap()
        val info = ImageInfo(width, height, ColorType.BGRA_8888, ColorAlphaType.PREMUL)
        val bytes = ByteBuffer.allocate(count * 4).order(ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until count) {
            bytes.putInt(pixels[i])
        }
        if (!bmp.installPixels(info, bytes.array(), width * 4)) {
            return@runCatching emptyFallbackImageBitmap()
        }
        bmp.setImmutable()
        SkiaImage.makeFromBitmap(bmp).toComposeImageBitmap()
    }.getOrElse {
        emptyFallbackImageBitmap()
    }
}

actual fun paletteSwatches(image: ImageBitmap, maxColors: Int, clearFilters: Boolean): List<Swatch> {
    val pixels = image.argbPixels()
    if (pixels.isEmpty()) return emptyList()
    val step = (pixels.size / 1024).coerceAtLeast(1)
    val buckets = HashMap<Int, Int>()
    var i = 0
    while (i < pixels.size) {
        val c = pixels[i]
        i += step
        val a = (c ushr 24) and 0xFF
        if (a < 128) continue
        val r = (c ushr 16) and 0xFF
        val g = (c ushr 8) and 0xFF
        val b = c and 0xFF
        val luma = (r * 299 + g * 587 + b * 114) / 1000
        if (!clearFilters && (luma < 18 || luma > 240)) continue
        // Quantize to 5-bit per channel
        val q = ((r and 0xF8) shl 16) or ((g and 0xF8) shl 8) or (b and 0xF8) or (0xFF shl 24)
        buckets[q] = (buckets[q] ?: 0) + 1
    }
    return buckets.entries
        .sortedByDescending { it.value }
        .take(maxColors.coerceAtLeast(1))
        .map { Swatch(it.key, it.value) }
}
