package app.linkpoint.viewer

import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.net.ProxyConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Outcome of persisting a [ProxyConfig] and rebinding active simulator transports when
 * [ProxyConfig.activeSocks5UdpProxy] changed.
 */
data class ProxyApplyResult(
    val savedConfig: ProxyConfig,
    val transportRebindAttempted: Boolean,
    val transportRebindSucceeded: Boolean,
)

/**
 * Coordinates coalesced, cancellable [Dispatchers.IO] transport rebinding when SOCKS5 UDP proxy
 * configuration changes on [ViewerHost]. Rapid repeated SOCKS5 updates cancel any superseded
 * in-flight rebind so an older config cannot overwrite or outlive a newer one.
 */
internal class ProxyTransportRebindCoordinator(
    private val scope: CoroutineScope,
    private val commitProxyConfig: (ProxyConfig) -> Pair<ProxyConfig, ProxyConfig>,
    private val primaryConnectionState: () -> ConnectionState,
    private val rebindPrimaryTransport: suspend () -> Boolean,
    private val hasActiveCompanionTransports: () -> Boolean,
    private val rebindCompanionTransports: suspend () -> Boolean,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    private val jobLock = Any()
    private var activeRebindJob: Job? = null

    fun needsTransportRebind(previous: ProxyConfig, updated: ProxyConfig): Boolean = previous.activeSocks5UdpProxy() != updated.activeSocks5UdpProxy()

    fun updateProxyConfig(config: ProxyConfig): ProxyConfig {
        val (previous, saved) = commitProxyConfig(config)
        if (needsTransportRebind(previous, saved)) {
            val _ = launchCoalescedRebind()
        }
        return saved
    }

    suspend fun applyProxyConfig(config: ProxyConfig): ProxyApplyResult {
        val (previous, saved) = commitProxyConfig(config)
        if (!needsTransportRebind(previous, saved)) {
            return ProxyApplyResult(
                savedConfig = saved,
                transportRebindAttempted = false,
                transportRebindSucceeded = true,
            )
        }
        if (!isActiveForRebind(primaryConnectionState()) && !hasActiveCompanionTransports()) {
            cancelPendingRebind()
            return ProxyApplyResult(
                savedConfig = saved,
                transportRebindAttempted = false,
                transportRebindSucceeded = true,
            )
        }
        val deferred = synchronized(jobLock) {
            activeRebindJob?.cancel()
            val next = scope.async(ioDispatcher) {
                rebindAllActiveTransports()
            }
            activeRebindJob = next
            next
        }
        return try {
            val (attempted, succeeded) = deferred.await()
            ProxyApplyResult(
                savedConfig = saved,
                transportRebindAttempted = attempted,
                transportRebindSucceeded = succeeded,
            )
        } catch (e: CancellationException) {
            throw e
        } finally {
            synchronized(jobLock) {
                if (activeRebindJob === deferred) {
                    activeRebindJob = null
                }
            }
        }
    }

    private fun cancelPendingRebind() {
        synchronized(jobLock) {
            activeRebindJob?.cancel()
            activeRebindJob = null
        }
    }

    private fun launchCoalescedRebind(): Job? {
        if (!isActiveForRebind(primaryConnectionState()) && !hasActiveCompanionTransports()) {
            cancelPendingRebind()
            return null
        }
        lateinit var launched: Job
        synchronized(jobLock) {
            activeRebindJob?.cancel()
            launched = scope.launch(ioDispatcher) {
                try {
                    val _ = rebindAllActiveTransports()
                } finally {
                    synchronized(jobLock) {
                        if (activeRebindJob === launched) {
                            activeRebindJob = null
                        }
                    }
                }
            }
            activeRebindJob = launched
        }
        return launched
    }

    private suspend fun rebindAllActiveTransports(): Pair<Boolean, Boolean> = withContext(ioDispatcher) {
        coroutineScope {
            val primaryActive = isActiveForRebind(primaryConnectionState())
            val companionsActive = hasActiveCompanionTransports()
            val primaryDeferred = if (primaryActive) {
                async {
                    try {
                        val rebound = rebindPrimaryTransport()
                        rebound || !isActiveForRebind(primaryConnectionState())
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Throwable) {
                        false
                    }
                }
            } else {
                null
            }
            val companionDeferred = if (companionsActive) {
                async {
                    try {
                        rebindCompanionTransports()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Throwable) {
                        false
                    }
                }
            } else {
                null
            }
            val primaryOk = primaryDeferred?.await() ?: true
            val companionsOk = companionDeferred?.await() ?: true
            (primaryActive || companionsActive) to (primaryOk && companionsOk)
        }
    }

    private fun isActiveForRebind(state: ConnectionState): Boolean = state == ConnectionState.CONNECTED || state == ConnectionState.RECONNECTING
}

internal fun createProxyTransportRebindCoordinator(host: ViewerHost): ProxyTransportRebindCoordinator = ProxyTransportRebindCoordinator(
    scope = host.scope,
    commitProxyConfig = host::commitProxyConfig,
    primaryConnectionState = { host.session.state.value },
    rebindPrimaryTransport = { host.session.rebindActiveTransport() },
    hasActiveCompanionTransports = { host.companionSessionManager.hasActiveTransportSessions() },
    rebindCompanionTransports = { host.companionSessionManager.rebindActiveTransport() },
)
