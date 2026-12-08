package com.tushar.voidplayer.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState

internal object DesktopBackDispatcher {
    private val handlers = mutableListOf<() -> Boolean>()

    fun register(handler: () -> Boolean): () -> Unit {
        handlers += handler
        return { handlers.remove(handler) }
    }

    fun dispatchBack(): Boolean {
        for (i in handlers.lastIndex downTo 0) {
            if (handlers[i].invoke()) return true
        }
        return false
    }
}

@Composable
actual fun PlatformBackHandler(enabled: Boolean, onBack: () -> Unit) {
    val currentEnabled by rememberUpdatedState(enabled)
    val currentOnBack by rememberUpdatedState(onBack)
    DisposableEffect(Unit) {
        val unregister = DesktopBackDispatcher.register {
            if (currentEnabled) {
                currentOnBack()
                true
            } else {
                false
            }
        }
        onDispose { unregister() }
    }
}
