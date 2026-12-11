package app.linkpoint.viewer.net

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.util.Log
import app.linkpoint.core.net.BasicNetworkMonitor
import kotlinx.coroutines.flow.StateFlow

/**
 * Bridges Android [ConnectivityManager] default-network callbacks into Linkpoint's
 * [BasicNetworkMonitor] so offline queueing, interface handoff detection (Wi-Fi <-> cellular),
 * and automatic reconnect recovery/bug-report flushes react in real time. Requires only normal
 * install-time `ACCESS_NETWORK_STATE`.
 */
class AndroidConnectivityObserver(
    context: Context?,
    private val networkMonitor: BasicNetworkMonitor,
) {
    private val cm = runCatching {
        context?.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
    }.getOrNull()

    private val handleLock = Any()
    @Volatile private var activeNetworkHandle: Long? = null

    /** Monotonic handover / connectivity-restoration counter backed by [BasicNetworkMonitor.networkGeneration]. */
    val handoverCount: StateFlow<Long> get() = networkMonitor.networkGeneration

    private val callback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            val online = runCatching {
                val caps = cm?.getNetworkCapabilities(network)
                caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) ?: true
            }.getOrDefault(true)
            onNetworkSnapshot(network.networkHandle, online)
        }

        override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
            val hasInternet = networkCapabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            onNetworkSnapshot(network.networkHandle, hasInternet)
        }

        override fun onLost(network: Network) {
            val active = runCatching { cm?.activeNetwork }.getOrNull()
            if (active == null || active.networkHandle == network.networkHandle) {
                onNetworkSnapshot(network.networkHandle, online = false)
            } else {
                refreshNow()
            }
        }

        override fun onUnavailable() {
            synchronized(handleLock) { activeNetworkHandle = null }
            networkMonitor.setOnlineStatus(false)
        }
    }

    /**
     * Pure state transition helper used by [ConnectivityManager.NetworkCallback] and JVM unit tests.
     * Detects seamless interface handoffs (different [networkHandle] while [online] remains `true`)
     * as well as offline-to-online restorations and increments [handoverCount].
     */
    internal fun onNetworkSnapshot(networkHandle: Long?, online: Boolean) {
        if (!online) {
            val shouldMarkOffline = synchronized(handleLock) {
                val matchesActive = networkHandle == null || activeNetworkHandle == null || activeNetworkHandle == networkHandle
                if (matchesActive) {
                    activeNetworkHandle = null
                }
                matchesActive
            }
            if (shouldMarkOffline) {
                networkMonitor.setOnlineStatus(false)
            }
            return
        }
        val wasOnline = networkMonitor.isOnline.value
        val switchedInterface = synchronized(handleLock) {
            val prev = activeNetworkHandle
            if (networkHandle != null) activeNetworkHandle = networkHandle
            prev != null && networkHandle != null && prev != networkHandle
        }
        if (switchedInterface) {
            networkMonitor.notifyNetworkHandover()
        } else {
            networkMonitor.setOnlineStatus(true)
        }
        if (switchedInterface || !wasOnline) {
            val _ = runCatching {
                Log.i(TAG, "Network ready (handover=$switchedInterface, gen=${networkMonitor.networkGeneration.value})")
            }
        }
    }

    fun start() {
        val manager = cm ?: return
        refreshNow()
        runCatching {
            manager.registerDefaultNetworkCallback(callback)
        }.onFailure { t ->
            Log.w(TAG, "Unable to register default network callback", t)
        }
    }

    fun refreshNow() {
        val manager = cm ?: return
        val snapshot = runCatching {
            val active = manager.activeNetwork ?: return@runCatching (null to false)
            val caps = manager.getNetworkCapabilities(active) ?: return@runCatching (active.networkHandle to false)
            active.networkHandle to caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        }.getOrDefault(null to true)
        onNetworkSnapshot(snapshot.first, snapshot.second)
    }

    companion object {
        private const val TAG = "ConnectivityObserver"
    }
}
