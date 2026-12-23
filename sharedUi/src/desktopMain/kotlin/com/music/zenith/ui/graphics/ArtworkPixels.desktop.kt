package com.music.zenith.ui.graphics

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asComposeImageBitmap
import coil3.Image
import coil3.request.ImageRequest
import coil3.toBitmap
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.ImageInfo
import java.nio.ByteBuffer
import java.nio.ByteOrder

actual fun ImageRequest.Builder.forPixelAccess(): ImageRequest.Builder = this

actual fun Image.toImageBitmap(): ImageBitmap = toBitmap().asComposeImageBitmap()

actual fun imageBitmapOf(pixels: IntArray, width: Int, height: Int): ImageBitmap {
    val bmp = Bitmap()
    val info = ImageInfo(width, height, ColorType.BGRA_8888, ColorAlphaType.PREMUL)
    val bytes = ByteBuffer.allocate(pixels.size * 4).order(ByteOrder.LITTLE_ENDIAN)
    for (argb in pixels) {
        bytes.putInt(argb)
    }
    bmp.installPixels(info, bytes.array(), width * 4)
    return bmp.asComposeImageBitmap()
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
