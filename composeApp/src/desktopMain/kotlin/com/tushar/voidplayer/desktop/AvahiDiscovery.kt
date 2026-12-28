package com.tushar.voidplayer.desktop

import org.freedesktop.dbus.connections.impl.DBusConnectionBuilder

/**
 * Checks Avahi availability over D-Bus on Linux (§10.2).
 * Manual IP:port entry works regardless of whether avahi-daemon is running.
 */
internal object AvahiDiscovery {
    fun isAvahiAvailable(): Boolean = runCatching {
        DBusConnectionBuilder.forSystemBus().build().use { conn ->
            conn.getRemoteObject("org.freedesktop.DBus", "/org/freedesktop/DBus")
            true
        }
    }.getOrDefault(false)
}
