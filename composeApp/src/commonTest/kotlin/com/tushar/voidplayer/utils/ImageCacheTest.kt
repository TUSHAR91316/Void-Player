package com.tushar.voidplayer.utils

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.ImageBitmapConfig
import androidx.compose.ui.graphics.colorspace.ColorSpace
import androidx.compose.ui.graphics.colorspace.ColorSpaces
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ImageCacheTest {

    private class FakeImageBitmap(
        override val width: Int = 10,
        override val height: Int = 10
    ) : ImageBitmap {
        override val colorSpace: ColorSpace = ColorSpaces.Srgb
        override val config: ImageBitmapConfig = ImageBitmapConfig.Argb8888
        override val hasAlpha: Boolean = true
        override fun prepareToDraw() {}
        override fun readPixels(
            buffer: IntArray,
            startX: Int,
            startY: Int,
            width: Int,
            height: Int,
            bufferOffset: Int,
            stride: Int
        ) {}
    }

    @Test
    fun fullThumbMissAndInvalidateWorkTogether() {
        ImageCache.clear()
        val full = FakeImageBitmap(512, 512)
        val thumb = FakeImageBitmap(192, 192)

        ImageCache.put("1", full)
        ImageCache.putThumb("1", thumb)
        ImageCache.markMissing("content://missing")

        assertEquals(full, ImageCache.get("1"))
        assertEquals(thumb, ImageCache.getThumb("1"))
        assertTrue(ImageCache.isKnownMissing("content://missing"))

        ImageCache.invalidate("1", "content://missing")
        assertNull(ImageCache.get("1"))
        assertNull(ImageCache.getThumb("1"))
        assertFalse(ImageCache.isKnownMissing("content://missing"))
    }

    @Test
    fun lruEvictionCapsFullThumbAndMissCaches() {
        ImageCache.clear()

        for (i in 1..110) ImageCache.put("f_$i", FakeImageBitmap())
        assertNull(ImageCache.get("f_1"))
        assertNotNull(ImageCache.get("f_110"))

        for (i in 1..310) ImageCache.putThumb("t_$i", FakeImageBitmap())
        assertNull(ImageCache.getThumb("t_1"))
        assertNotNull(ImageCache.getThumb("t_310"))

        for (i in 1..4050) ImageCache.markMissing("uri://$i")
        assertFalse(ImageCache.isKnownMissing("uri://1"))
        assertTrue(ImageCache.isKnownMissing("uri://4050"))

        ImageCache.clear()
        assertNull(ImageCache.get("f_110"))
        assertNull(ImageCache.getThumb("t_310"))
        assertFalse(ImageCache.isKnownMissing("uri://4050"))
    }
}
