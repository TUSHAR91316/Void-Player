package com.tushar.voidplayer

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.Image
import org.jetbrains.skia.ImageInfo

@Composable
actual fun getDominantColor(imageBytes: ByteArray): Color = remember(imageBytes) {
    if (imageBytes.isEmpty()) return@remember Color(0xFFE55B5B)
    try {
        Image.makeFromEncoded(imageBytes).use { img ->
            val targetSize = 24
            val info = ImageInfo(targetSize, targetSize, ColorType.BGRA_8888, ColorAlphaType.PREMUL)
            val bitmap = Bitmap()
            bitmap.allocPixels(info)
            if (!img.scalePixels(bitmap.peekPixels()!!, org.jetbrains.skia.SamplingMode.DEFAULT, false)) {
                return@remember Color(0xFFE55B5B)
            }
            val bytes = bitmap.readPixels(info, targetSize * 4, 0, 0) ?: return@remember Color(0xFFE55B5B)
            var rSum = 0L
            var gSum = 0L
            var bSum = 0L
            var count = 0L
            var i = 0
            while (i + 3 < bytes.size) {
                val b = bytes[i].toInt() and 0xFF
                val g = bytes[i + 1].toInt() and 0xFF
                val r = bytes[i + 2].toInt() and 0xFF
                val a = bytes[i + 3].toInt() and 0xFF
                val lum = (r * 299 + g * 587 + b * 114) / 1000
                if (a > 128 && lum in 32..225) {
                    rSum += r
                    gSum += g
                    bSum += b
                    count++
                }
                i += 4
            }
            if (count == 0L) Color(0xFFE55B5B)
            else Color((rSum / count).toInt(), (gSum / count).toInt(), (bSum / count).toInt())
        }
    } catch (_: Throwable) {
        Color(0xFFE55B5B)
    }
}
