package app.linkpoint.viewer.net

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.util.Log
import app.linkpoint.core.net.BasicNetworkMonitor

/**
 * Bridges Android [ConnectivityManager] default-network callbacks into Linkpoint's
 * [BasicNetworkMonitor] so offline queueing and automatic reconnect recovery/bug-report
 * flushes react in real time. Requires only normal install-time `ACCESS_NETWORK_STATE`.
 */
class AndroidConnectivityObserver(
    context: Context,
    private val networkMonitor: BasicNetworkMonitor,
) {
    private val cm = runCatching {
        context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
    }.getOrNull()

    private val callback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            refreshNow()
        }

        override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
            val hasInternet = networkCapabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            networkMonitor.setOnlineStatus(hasInternet)
        }

        override fun onLost(network: Network) {
            refreshNow()
        }

        override fun onUnavailable() {
            networkMonitor.setOnlineStatus(false)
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
        val online = runCatching {
            val active = manager.activeNetwork ?: return@runCatching false
            val caps = manager.getNetworkCapabilities(active) ?: return@runCatching false
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        }.getOrDefault(true)
        networkMonitor.setOnlineStatus(online)
    }

    companion object {
        private const val TAG = "ConnectivityObserver"
    }
}
