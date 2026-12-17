package app.linkpoint.viewer

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import android.util.Log
import androidx.annotation.RequiresApi
import app.linkpoint.core.tools.PairingPayloadCodec
import java.net.Inet4Address
import java.net.InetAddress
import java.nio.charset.StandardCharsets
import java.util.concurrent.Executor
import java.util.concurrent.Executors

/**
 * A local-network grid discovered via Android [NsdManager] (mDNS / DNS-SD).
 */
data class DiscoveredLanGrid(
    val serviceName: String,
    val host: String,
    val port: Int,
    val loginUrl: String,
    val regionName: String? = null,
    val serviceType: String = LocalGridNsd.SERVICE_TYPE_LINKPOINT,
) {
    val displayName: String
        get() = regionName?.takeIf { it.isNotBlank() } ?: serviceName
}

/**
 * Constants and pure validation helpers for LAN mDNS advertisement and discovery of local grids.
 */
object LocalGridNsd {
    const val SERVICE_TYPE_LINKPOINT = "_linkpoint-grid._tcp."
    const val SERVICE_TYPE_OPENSIM = "_opensim._tcp."
    const val DEFAULT_LOGIN_PATH = "/login"
    const val ATTR_LOGIN_PATH = "loginPath"
    const val ATTR_REGION = "region"
    const val ATTR_PROTOCOL = "protocol"
    const val PROTOCOL_OPENSIM_XMLRPC = "opensim-xmlrpc"

    val DISCOVERY_SERVICE_TYPES: List<String> = listOf(
        SERVICE_TYPE_LINKPOINT,
        SERVICE_TYPE_OPENSIM,
    )

    /**
     * Validates and constructs a [DiscoveredLanGrid] from resolved mDNS service fields.
     *
     * Rejects non-private LAN hosts (such as loopback or public IPs) and invalid ports.
     */
    fun buildDiscoveredGrid(
        serviceName: String,
        serviceType: String,
        hostAddress: String?,
        port: Int,
        attributes: Map<String, ByteArray?> = emptyMap(),
    ): DiscoveredLanGrid? {
        val cleanHost = hostAddress?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        if (!PairingPayloadCodec.isPrivateLanHost(cleanHost)) return null
        if (port !in 1..65535) return null

        val cleanName = serviceName.trim().ifEmpty { "Local Grid" }
        val rawPath = decodeAttribute(attributes[ATTR_LOGIN_PATH])
        val loginPath = sanitizeLoginPath(rawPath)
        val regionName = decodeAttribute(attributes[ATTR_REGION])
            ?.trim()
            ?.takeIf { it.isNotEmpty() && !it.any(Char::isISOControl) }

        return DiscoveredLanGrid(
            serviceName = cleanName,
            host = cleanHost,
            port = port,
            loginUrl = "http://$cleanHost:$port$loginPath",
            regionName = regionName,
            serviceType = normalizeServiceType(serviceType),
        )
    }

    /**
     * Merges a newly resolved [DiscoveredLanGrid] into [existing], deduplicating by [DiscoveredLanGrid.loginUrl]
     * and preferring `_linkpoint-grid._tcp.` metadata over generic `_opensim._tcp.` entries.
     */
    fun mergeDiscoveredGrid(
        existing: List<DiscoveredLanGrid>,
        candidate: DiscoveredLanGrid,
    ): List<DiscoveredLanGrid> {
        val index = existing.indexOfFirst { it.loginUrl.equals(candidate.loginUrl, ignoreCase = true) }
        if (index < 0) {
            return (existing + candidate).sortedBy { it.displayName.lowercase() }
        }
        val current = existing[index]
        val shouldReplace =
            candidate.serviceType == SERVICE_TYPE_LINKPOINT ||
                current.serviceType != SERVICE_TYPE_LINKPOINT
        if (!shouldReplace) return existing
        val updated = existing.toMutableList()
        updated[index] = candidate
        return updated.sortedBy { it.displayName.lowercase() }
    }

    internal fun sanitizeLoginPath(rawPath: String?): String {
        val trimmed = rawPath?.trim().orEmpty()
        if (trimmed.isEmpty() || trimmed.any { it.isWhitespace() || it.isISOControl() }) {
            return DEFAULT_LOGIN_PATH
        }
        return if (trimmed.startsWith('/')) trimmed else "/$trimmed"
    }

    internal fun normalizeServiceType(rawType: String): String {
        val trimmed = rawType.trim()
        return if (trimmed.endsWith('.')) trimmed else "$trimmed."
    }

    internal fun selectPrivateIpv4Host(addresses: List<InetAddress>): String? = addresses
        .filterIsInstance<Inet4Address>()
        .mapNotNull { it.hostAddress?.trim() }
        .firstOrNull { PairingPayloadCodec.isPrivateLanHost(it) }

    private fun decodeAttribute(bytes: ByteArray?): String? {
        if (bytes == null || bytes.isEmpty()) return null
        return runCatching { String(bytes, StandardCharsets.UTF_8) }.getOrNull()
    }
}

/**
 * Registers and unregisters [LocalGridService] on the local network via Android [NsdManager].
 *
 * Advertises both `_linkpoint-grid._tcp.` and `_opensim._tcp.` with non-secret TXT metadata
 * (`loginPath`, `region`, `protocol`). Invite codes and passwords are never placed in mDNS TXT records.
 */
internal class LocalGridNsdAdvertiser(
    private val context: Context,
) {
    private val lock = Any()
    private val activeListeners = mutableListOf<NsdManager.RegistrationListener>()

    fun register(
        serviceName: String,
        port: Int,
        regionName: String,
    ) {
        unregisterAll()
        if (port !in 1..65535) return
        val nsdManager = runCatching {
            context.getSystemService(Context.NSD_SERVICE) as? NsdManager
        }.getOrNull() ?: return

        val cleanServiceName = serviceName.trim().ifEmpty { "Linkpoint Local" }
        val cleanRegion = regionName.trim().ifEmpty { cleanServiceName }

        for (serviceType in LocalGridNsd.DISCOVERY_SERVICE_TYPES) {
            val serviceInfo = NsdServiceInfo().apply {
                this.serviceName = cleanServiceName
                this.serviceType = serviceType
                this.port = port
                setAttribute(LocalGridNsd.ATTR_LOGIN_PATH, LocalGridNsd.DEFAULT_LOGIN_PATH)
                setAttribute(LocalGridNsd.ATTR_REGION, cleanRegion)
                setAttribute(LocalGridNsd.ATTR_PROTOCOL, LocalGridNsd.PROTOCOL_OPENSIM_XMLRPC)
            }
            val listener = object : NsdManager.RegistrationListener {
                override fun onServiceRegistered(info: NsdServiceInfo) {
                    val _ = runCatching {
                        Log.i(TAG, "Registered mDNS service ${info.serviceName} ($serviceType) on port $port")
                    }
                }

                override fun onRegistrationFailed(info: NsdServiceInfo, errorCode: Int) {
                    synchronized(lock) {
                        val _ = activeListeners.remove(this)
                    }
                    val _ = runCatching {
                        Log.w(TAG, "mDNS registration failed for $serviceType (code=$errorCode)")
                    }
                }

                override fun onServiceUnregistered(info: NsdServiceInfo) {
                    synchronized(lock) {
                        val _ = activeListeners.remove(this)
                    }
                }

                override fun onUnregistrationFailed(info: NsdServiceInfo, errorCode: Int) {
                    synchronized(lock) {
                        val _ = activeListeners.remove(this)
                    }
                }
            }
            val registered = runCatching {
                synchronized(lock) {
                    val _ = activeListeners.add(listener)
                }
                nsdManager.registerService(serviceInfo, NsdManager.PROTOCOL_DNS_SD, listener)
                true
            }.getOrDefault(false)
            if (!registered) {
                synchronized(lock) {
                    val _ = activeListeners.remove(listener)
                }
            }
        }
    }

    fun unregisterAll() {
        val toUnregister = synchronized(lock) {
            val copy = activeListeners.toList()
            activeListeners.clear()
            copy
        }
        if (toUnregister.isEmpty()) return
        val nsdManager = runCatching {
            context.getSystemService(Context.NSD_SERVICE) as? NsdManager
        }.getOrNull() ?: return
        for (listener in toUnregister) {
            val _ = runCatching { nsdManager.unregisterService(listener) }
        }
    }

    companion object {
        private const val TAG = "LocalGridNsdAdvertiser"
    }
}

/**
 * Abstract discovery client so [app.linkpoint.viewer.ui.AddCustomGridDialog] can bind to real
 * [NsdManager] discovery in production and deterministic fakes in Compose UI tests.
 */
internal interface LanGridDiscoveryClient {
    fun start(
        onGridsChanged: (List<DiscoveredLanGrid>) -> Unit,
        onScanningChanged: (Boolean) -> Unit = {},
    )

    fun stop()
}

/**
 * Live [NsdManager]-backed LAN grid discovery client for `_linkpoint-grid._tcp.` and `_opensim._tcp.`.
 */
internal class NsdLanGridDiscoveryClient(
    private val context: Context,
) : LanGridDiscoveryClient {
    private val lock = Any()
    private val activeDiscoveryListeners = mutableListOf<NsdManager.DiscoveryListener>()
    private val activeServiceInfoCallbacks = mutableMapOf<String, Any>()
    private var discovered: List<DiscoveredLanGrid> = emptyList()
    private var stopped = false
    private var callbackExecutor: Executor? = null
    private var ownedExecutor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "linkpoint-nsd-discovery").apply { isDaemon = true }
    }

    override fun start(
        onGridsChanged: (List<DiscoveredLanGrid>) -> Unit,
        onScanningChanged: (Boolean) -> Unit,
    ) {
        val nsdManager = runCatching {
            context.getSystemService(Context.NSD_SERVICE) as? NsdManager
        }.getOrNull()
        if (nsdManager == null) {
            onScanningChanged(false)
            return
        }

        synchronized(lock) {
            stopped = false
            discovered = emptyList()
            callbackExecutor = ownedExecutor
        }

        var startedAny = false
        for (serviceType in LocalGridNsd.DISCOVERY_SERVICE_TYPES) {
            val listener = object : NsdManager.DiscoveryListener {
                override fun onDiscoveryStarted(regType: String) {
                    onScanningChanged(true)
                }

                override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                    val isStopped = synchronized(lock) { stopped }
                    if (isStopped) return
                    resolveDiscoveredService(nsdManager, serviceInfo, onGridsChanged)
                }

                override fun onServiceLost(serviceInfo: NsdServiceInfo) {
                    val lostName = serviceInfo.serviceName ?: return
                    val lostType = LocalGridNsd.normalizeServiceType(serviceInfo.serviceType.orEmpty())
                    val updated = synchronized(lock) {
                        unregisterServiceCallbackLocked(nsdManager, "$lostType|$lostName")
                        discovered = discovered.filterNot {
                            it.serviceName == lostName && it.serviceType == lostType
                        }
                        discovered
                    }
                    onGridsChanged(updated)
                }

                override fun onDiscoveryStopped(serviceType: String) {
                    val remaining = synchronized(lock) {
                        val _ = activeDiscoveryListeners.remove(this)
                        activeDiscoveryListeners.isNotEmpty()
                    }
                    if (!remaining) {
                        onScanningChanged(false)
                    }
                }

                override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                    val remaining = synchronized(lock) {
                        val _ = activeDiscoveryListeners.remove(this)
                        activeDiscoveryListeners.isNotEmpty()
                    }
                    val _ = runCatching { nsdManager.stopServiceDiscovery(this) }
                    if (!remaining) {
                        onScanningChanged(false)
                    }
                }

                override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {
                    synchronized(lock) {
                        val _ = activeDiscoveryListeners.remove(this)
                    }
                    onScanningChanged(false)
                }
            }

            val ok = runCatching {
                synchronized(lock) {
                    val _ = activeDiscoveryListeners.add(listener)
                }
                nsdManager.discoverServices(serviceType, NsdManager.PROTOCOL_DNS_SD, listener)
                true
            }.getOrDefault(false)
            if (ok) {
                startedAny = true
            } else {
                synchronized(lock) {
                    val _ = activeDiscoveryListeners.remove(listener)
                }
            }
        }
        onScanningChanged(startedAny)
    }

    override fun stop() {
        val nsdManager = runCatching {
            context.getSystemService(Context.NSD_SERVICE) as? NsdManager
        }.getOrNull()
        val listenersToStop: List<NsdManager.DiscoveryListener>
        val callbacksToStop: List<Any>
        synchronized(lock) {
            stopped = true
            listenersToStop = activeDiscoveryListeners.toList()
            activeDiscoveryListeners.clear()
            callbacksToStop = activeServiceInfoCallbacks.values.toList()
            activeServiceInfoCallbacks.clear()
            callbackExecutor = null
        }
        if (nsdManager != null) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                for (cb in callbacksToStop) {
                    unregisterServiceInfoCallbackApi34(nsdManager, cb)
                }
            }
            for (listener in listenersToStop) {
                val _ = runCatching { nsdManager.stopServiceDiscovery(listener) }
            }
        }
        val _ = runCatching { ownedExecutor.shutdownNow() }
    }

    private fun resolveDiscoveredService(
        nsdManager: NsdManager,
        serviceInfo: NsdServiceInfo,
        onGridsChanged: (List<DiscoveredLanGrid>) -> Unit,
    ) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            resolveServiceApi34(nsdManager, serviceInfo, onGridsChanged)
        } else {
            resolveServiceLegacy(nsdManager, serviceInfo, onGridsChanged)
        }
    }

    @RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
    private fun resolveServiceApi34(
        nsdManager: NsdManager,
        serviceInfo: NsdServiceInfo,
        onGridsChanged: (List<DiscoveredLanGrid>) -> Unit,
    ) {
        val executor = synchronized(lock) { callbackExecutor } ?: return
        val key = "${LocalGridNsd.normalizeServiceType(serviceInfo.serviceType.orEmpty())}|${serviceInfo.serviceName.orEmpty()}"
        val callback = object : NsdManager.ServiceInfoCallback {
            override fun onServiceInfoCallbackRegistrationFailed(errorCode: Int) {
                synchronized(lock) {
                    val _ = activeServiceInfoCallbacks.remove(key)
                }
            }

            override fun onServiceUpdated(updatedInfo: NsdServiceInfo) {
                val host = LocalGridNsd.selectPrivateIpv4Host(updatedInfo.hostAddresses) ?: return
                val grid = LocalGridNsd.buildDiscoveredGrid(
                    serviceName = updatedInfo.serviceName.orEmpty(),
                    serviceType = updatedInfo.serviceType.orEmpty(),
                    hostAddress = host,
                    port = updatedInfo.port,
                    attributes = updatedInfo.attributes,
                ) ?: return
                val snapshot = synchronized(lock) {
                    if (stopped) return
                    discovered = LocalGridNsd.mergeDiscoveredGrid(discovered, grid)
                    discovered
                }
                onGridsChanged(snapshot)
            }

            override fun onServiceLost() {
                val parts = key.split('|', limit = 2)
                val lostType = parts.getOrNull(0).orEmpty()
                val lostName = parts.getOrNull(1).orEmpty()
                val snapshot = synchronized(lock) {
                    if (stopped) return
                    discovered = discovered.filterNot {
                        it.serviceName == lostName && it.serviceType == lostType
                    }
                    discovered
                }
                onGridsChanged(snapshot)
            }

            override fun onServiceInfoCallbackUnregistered() {
                synchronized(lock) {
                    val _ = activeServiceInfoCallbacks.remove(key)
                }
            }
        }
        synchronized(lock) {
            if (stopped) return
            unregisterServiceCallbackLocked(nsdManager, key)
            activeServiceInfoCallbacks[key] = callback
        }
        val _ = runCatching {
            nsdManager.registerServiceInfoCallback(serviceInfo, executor, callback)
        }
    }

    @Suppress("DEPRECATION")
    private fun resolveServiceLegacy(
        nsdManager: NsdManager,
        serviceInfo: NsdServiceInfo,
        onGridsChanged: (List<DiscoveredLanGrid>) -> Unit,
    ) {
        val _ = runCatching {
            nsdManager.resolveService(
                serviceInfo,
                object : NsdManager.ResolveListener {
                    override fun onResolveFailed(info: NsdServiceInfo, errorCode: Int) = Unit

                    override fun onServiceResolved(resolved: NsdServiceInfo) {
                        val host = resolved.host?.hostAddress ?: return
                        val grid = LocalGridNsd.buildDiscoveredGrid(
                            serviceName = resolved.serviceName.orEmpty(),
                            serviceType = resolved.serviceType.orEmpty(),
                            hostAddress = host,
                            port = resolved.port,
                            attributes = resolved.attributes,
                        ) ?: return
                        val snapshot = synchronized(lock) {
                            if (stopped) return
                            discovered = LocalGridNsd.mergeDiscoveredGrid(discovered, grid)
                            discovered
                        }
                        onGridsChanged(snapshot)
                    }
                },
            )
        }
    }

    private fun unregisterServiceCallbackLocked(nsdManager: NsdManager, key: String) {
        val existing = activeServiceInfoCallbacks.remove(key) ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            unregisterServiceInfoCallbackApi34(nsdManager, existing)
        }
    }

    @RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
    private fun unregisterServiceInfoCallbackApi34(nsdManager: NsdManager, callback: Any) {
        val typed = callback as? NsdManager.ServiceInfoCallback ?: return
        val _ = runCatching { nsdManager.unregisterServiceInfoCallback(typed) }
    }
}
