package com.tushar.voidplayer.sync.session

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

enum class SyncRole { OFF, HOST, LISTENER }

data class SyncDeviceStatus(
    val listenerId: String,
    val deviceName: String,
    val state: String,
    val offsetMs: Float,
    val jitterMs: Float,
    val outputDelayMs: Int
)

data class SyncSessionEntry(
    val id: String,
    val sessionName: String,
    val hostAddress: String,
    val port: Int,
    val isPlaying: Boolean
)

data class PendingJoinPrompt(
    val deviceName: String,
    val code: String,
    val approve: () -> Unit,
    val deny: () -> Unit
)

data class SyncTelemetryPoint(
    val errorMs: Float,
    val rttMs: Float,
    val nudgeFactor: Float
)

interface ListenTogetherController {
    val role: StateFlow<SyncRole>
    val sessionName: StateFlow<String>
    val hostAddressDisplay: StateFlow<String?>
    val connectedDevices: StateFlow<List<SyncDeviceStatus>>
    val discoveredSessions: StateFlow<List<SyncSessionEntry>>
    val pendingHostApproval: StateFlow<PendingJoinPrompt?>
    val listenerCode: StateFlow<String?>
    val hostName: StateFlow<String?>
    val syncStatusText: StateFlow<String?>
    val outputDelayMs: StateFlow<Int>
    val keepReceivedSongs: StateFlow<Boolean>
    val telemetryHistory: StateFlow<List<SyncTelemetryPoint>>

    fun startHostSession(name: String? = null)
    fun stopSession()
    fun setSessionName(name: String)
    fun removeDevice(listenerId: String)
    fun startDiscovery()
    fun stopDiscovery()
    fun joinSession(host: String, port: Int)
    fun leaveSession()
    fun setOutputDelayMs(ms: Int)
    fun setKeepReceivedSongs(enabled: Boolean)
}

object NoOpListenTogetherController : ListenTogetherController {
    override val role: StateFlow<SyncRole> = MutableStateFlow(SyncRole.OFF)
    override val sessionName: StateFlow<String> = MutableStateFlow("Void Player")
    override val hostAddressDisplay: StateFlow<String?> = MutableStateFlow(null)
    override val connectedDevices: StateFlow<List<SyncDeviceStatus>> = MutableStateFlow(emptyList())
    override val discoveredSessions: StateFlow<List<SyncSessionEntry>> = MutableStateFlow(emptyList())
    override val pendingHostApproval: StateFlow<PendingJoinPrompt?> = MutableStateFlow(null)
    override val listenerCode: StateFlow<String?> = MutableStateFlow(null)
    override val hostName: StateFlow<String?> = MutableStateFlow(null)
    override val syncStatusText: StateFlow<String?> = MutableStateFlow(null)
    override val outputDelayMs: StateFlow<Int> = MutableStateFlow(0)
    override val keepReceivedSongs: StateFlow<Boolean> = MutableStateFlow(false)
    override val telemetryHistory: StateFlow<List<SyncTelemetryPoint>> = MutableStateFlow(emptyList())

    override fun startHostSession(name: String?) {}
    override fun stopSession() {}
    override fun setSessionName(name: String) {}
    override fun removeDevice(listenerId: String) {}
    override fun startDiscovery() {}
    override fun stopDiscovery() {}
    override fun joinSession(host: String, port: Int) {}
    override fun leaveSession() {}
    override fun setOutputDelayMs(ms: Int) {}
    override fun setKeepReceivedSongs(enabled: Boolean) {}
}
