package com.tushar.voidplayer.utils

actual val maxMemoryMB: Int
    get() = (Runtime.getRuntime().maxMemory() / (1024L * 1024L)).toInt().coerceAtLeast(128)
