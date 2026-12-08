package com.tushar.voidplayer

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.Canvas
import org.jetbrains.skia.Image
import org.jetbrains.skia.Rect

actual fun ByteArray.toImageBitmap(maxPx: Int): ImageBitmap? {
    if (isEmpty()) return null
    return try {
        Image.makeFromEncoded(this).use { decoded ->
            if (maxPx <= 0 || (decoded.width <= maxPx && decoded.height <= maxPx)) {
                decoded.toComposeImageBitmap()
            } else {
                val scale = maxPx.toFloat() / maxOf(decoded.width, decoded.height)
                val targetW = (decoded.width * scale).toInt().coerceAtLeast(1)
                val targetH = (decoded.height * scale).toInt().coerceAtLeast(1)
                val bitmap = Bitmap().apply { allocN32Pixels(targetW, targetH) }
                Canvas(bitmap).use { canvas ->
                    canvas.drawImageRect(
                        decoded,
                        Rect.makeWH(decoded.width.toFloat(), decoded.height.toFloat()),
                        Rect.makeWH(targetW.toFloat(), targetH.toFloat())
                    )
                }
                Image.makeFromBitmap(bitmap).toComposeImageBitmap()
            }
        }
    } catch (_: Throwable) {
        null
    }
}
