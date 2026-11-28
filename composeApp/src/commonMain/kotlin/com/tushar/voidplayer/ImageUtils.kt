package com.tushar.voidplayer

import androidx.compose.ui.graphics.ImageBitmap

/**
 * Decodes image bytes. [maxPx] caps the decoded size for small surfaces such as list
 * thumbnails; 0 uses the platform's memory-based default for full-size art.
 */
expect fun ByteArray.toImageBitmap(maxPx: Int = 0): ImageBitmap?
