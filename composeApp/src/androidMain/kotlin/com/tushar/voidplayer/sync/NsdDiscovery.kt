package com.tushar.voidplayer.sync

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import com.tushar.voidplayer.sync.protocol.SyncProtocol
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.net.InetAddress
import java.util.concurrent.ConcurrentHashMap

data class DiscoveredSyncSession(
    val serviceName: String,
    val sessionName: String,
    val sessionId: String,
    val isPlaying: Boolean,
    val host: InetAddress,
    val port: Int
)

/**
 * Holds [WifiManager.WifiLock] and [WifiManager.MulticastLock] only while Listen Together is active (§7.2, §10.1).
 */
class SyncSessionLocks(context: Context) {
    private val wifiManager = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
    private var wifiLock: WifiManager.WifiLock? = null
    private var multicastLock: WifiManager.MulticastLock? = null

    fun acquireWifiLock() {
        val wm = wifiManager ?: return
        if (wifiLock?.isHeld == true) return
        @Suppress("DEPRECATION")
        val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            WifiManager.WIFI_MODE_FULL_LOW_LATENCY
        } else {
            WifiManager.WIFI_MODE_FULL_HIGH_PERF
        }
        wifiLock = wm.createWifiLock(mode, "VoidPlayer:ListenTogether").apply {
            setReferenceCounted(false)
            runCatching { acquire() }
        }
    }

    fun releaseWifiLock() {
        runCatching {
            if (wifiLock?.isHeld == true) wifiLock?.release()
        }
        wifiLock = null
    }

    fun acquireMulticastLock() {
        val wm = wifiManager ?: return
        if (multicastLock?.isHeld == true) return
        multicastLock = wm.createMulticastLock("VoidPlayer:ListenTogetherMdns").apply {
            setReferenceCounted(false)
            runCatching { acquire() }
        }
    }

    fun releaseMulticastLock() {
        runCatching {
            if (multicastLock?.isHeld == true) multicastLock?.release()
        }
        multicastLock = null
    }

    fun releaseAll() {
        releaseMulticastLock()
        releaseWifiLock()
    }
}

/**
 * mDNS / DNS-SD advertisement & discovery via Android [NsdManager] (§4, §10.1).
 */
class NsdDiscovery(context: Context) {
    private val nsdManager = context.applicationContext.getSystemService(Context.NSD_SERVICE) as? NsdManager
    private val locks = SyncSessionLocks(context)

    private var registrationListener: NsdManager.RegistrationListener? = null
    private var discoveryListener: NsdManager.DiscoveryListener? = null

    private val discoveredMap = ConcurrentHashMap<String, DiscoveredSyncSession>()
    private val resolveQueue = ArrayDeque<NsdServiceInfo>()
    private var resolving = false
    private val _sessions = MutableStateFlow<List<DiscoveredSyncSession>>(emptyList())
    val sessions: StateFlow<List<DiscoveredSyncSession>> = _sessions.asStateFlow()

    fun registerHost(port: Int, sessionName: String, sessionId: String, isPlaying: Boolean) {
        unregisterHost()
        val mgr = nsdManager ?: return
        locks.acquireWifiLock()
        val info = NsdServiceInfo().apply {
            serviceName = "VoidPlayer-$sessionId"
            serviceType = SyncProtocol.MDNS_SERVICE_TYPE
            setPort(port)
            setAttribute("v", SyncProtocol.PROTO_VERSION.toString())
            setAttribute("n", sessionName.take(32))
            setAttribute("id", sessionId.take(8))
            setAttribute("s", if (isPlaying) "playing" else "idle")
        }
        val listener = object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(serviceInfo: NsdServiceInfo) {}
            override fun onRegistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {}
            override fun onServiceUnregistered(serviceInfo: NsdServiceInfo) {}
            override fun onUnregistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {}
        }
        registrationListener = listener
        runCatching { mgr.registerService(info, NsdManager.PROTOCOL_DNS_SD, listener) }
    }

    fun unregisterHost() {
        val listener = registrationListener ?: return
        registrationListener = null
        runCatching { nsdManager?.unregisterService(listener) }
        if (discoveryListener == null) locks.releaseWifiLock()
    }

    fun startDiscovery() {
        stopDiscovery()
        val mgr = nsdManager ?: return
        locks.acquireWifiLock()
        locks.acquireMulticastLock()
        discoveredMap.clear()
        _sessions.value = emptyList()

        val listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(regType: String) {}
            override fun onDiscoveryStopped(serviceType: String) {}
            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                stopDiscovery()
            }
            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {}

            override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                if (serviceInfo.serviceType.trimEnd('.') != SyncProtocol.MDNS_SERVICE_TYPE.trimEnd('.')) return
                enqueueResolve(mgr, serviceInfo)
            }

            override fun onServiceLost(serviceInfo: NsdServiceInfo) {
                if (discoveredMap.remove(serviceInfo.serviceName) != null) {
                    _sessions.value = discoveredMap.values.sortedBy { it.sessionName }
                }
            }
        }
        discoveryListener = listener
        runCatching { mgr.discoverServices(SyncProtocol.MDNS_SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, listener) }
    }

    private fun enqueueResolve(mgr: NsdManager, info: NsdServiceInfo) {
        val next = synchronized(resolveQueue) {
            resolveQueue.addLast(info)
            if (resolving) return
            resolving = true
            resolveQueue.removeFirst()
        }
        resolveNext(mgr, next)
    }

    private fun resolveNext(mgr: NsdManager, info: NsdServiceInfo) {
        @Suppress("DEPRECATION")
        val started = runCatching {
            mgr.resolveService(info, object : NsdManager.ResolveListener {
                override fun onResolveFailed(si: NsdServiceInfo, errorCode: Int) {
                    finishResolve(mgr)
                }
                override fun onServiceResolved(resolved: NsdServiceInfo) {
                    val host = resolved.host
                    if (host != null) {
                        val attrs = resolved.attributes
                        val name = attrs["n"]?.decodeToString()?.takeIf { it.isNotBlank() } ?: resolved.serviceName
                        val id = attrs["id"]?.decodeToString().orEmpty()
                        val state = attrs["s"]?.decodeToString() == "playing"
                        discoveredMap[resolved.serviceName] = DiscoveredSyncSession(
                            serviceName = resolved.serviceName,
                            sessionName = name,
                            sessionId = id,
                            isPlaying = state,
                            host = host,
                            port = resolved.port
                        )
                        _sessions.value = discoveredMap.values.sortedBy { it.sessionName }
                    }
                    finishResolve(mgr)
                }
            })
        }.isSuccess
        if (!started) finishResolve(mgr)
    }

    private fun finishResolve(mgr: NsdManager) {
        val next = synchronized(resolveQueue) {
            if (resolveQueue.isEmpty() || discoveryListener == null) {
                resolveQueue.clear()
                resolving = false
                null
            } else {
                resolveQueue.removeFirst()
            }
        }
        if (next != null) resolveNext(mgr, next)
    }

    fun stopDiscovery() {
        val listener = discoveryListener
        discoveryListener = null
        synchronized(resolveQueue) {
            resolveQueue.clear()
            resolving = false
        }
        if (listener != null) {
            runCatching { nsdManager?.stopServiceDiscovery(listener) }
        }
        locks.releaseMulticastLock()
        if (registrationListener == null) locks.releaseWifiLock()
    }
}
