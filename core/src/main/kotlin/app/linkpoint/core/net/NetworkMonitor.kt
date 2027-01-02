package app.linkpoint.core.net

import kotlinx.coroutines.ExperimentalForInheritanceCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update

/** Coarse active network transport observed by [NetworkMonitor] for automation triggers. */
enum class NetworkTransport {
    NONE,
    WIFI,
    CELLULAR,
    OTHER,
}

/**
 * Interface and basic implementation for tracking network connectivity state.
 */
interface NetworkMonitor {
    val isOnline: StateFlow<Boolean>
    val isMetered: StateFlow<Boolean>
    val networkGeneration: StateFlow<Long>
    val networkTransport: StateFlow<NetworkTransport>?
        get() = null

    fun setOnlineStatus(online: Boolean)
    fun setMeteredStatus(metered: Boolean) {}
    fun setNetworkTransport(transport: NetworkTransport) {}
    fun notifyNetworkHandover() {}
}

class BasicNetworkMonitor(
    initialOnline: Boolean = true,
    initialMetered: Boolean = false,
    initialTransport: NetworkTransport? = null,
) : NetworkMonitor {
    private data class NetworkSnapshot(
        val isOnline: Boolean,
        val isMetered: Boolean,
        val networkGeneration: Long,
        val hasExplicitTransport: Boolean,
        val networkTransport: NetworkTransport,
    )

    private val snapshot = MutableStateFlow(
        NetworkSnapshot(
            isOnline = initialOnline,
            isMetered = initialMetered,
            networkGeneration = 0L,
            hasExplicitTransport = initialTransport != null,
            networkTransport = initialTransport ?: deriveTransport(initialOnline, initialMetered),
        ),
    )

    override val isOnline: StateFlow<Boolean> = DerivedStateFlow(snapshot) { it.isOnline }
    override val isMetered: StateFlow<Boolean> = DerivedStateFlow(snapshot) { it.isMetered }
    override val networkGeneration: StateFlow<Long> = DerivedStateFlow(snapshot) { it.networkGeneration }
    override val networkTransport: StateFlow<NetworkTransport> = DerivedStateFlow(snapshot) { it.networkTransport }

    override fun setOnlineStatus(online: Boolean) {
        snapshot.update { cur ->
            val nextTransport = if (!online) {
                NetworkTransport.NONE
            } else if (!cur.hasExplicitTransport || cur.networkTransport == NetworkTransport.NONE) {
                deriveTransport(true, cur.isMetered)
            } else {
                cur.networkTransport
            }
            val nextGeneration = if (!cur.isOnline && online) {
                cur.networkGeneration + 1L
            } else {
                cur.networkGeneration
            }
            cur.copy(
                isOnline = online,
                networkGeneration = nextGeneration,
                networkTransport = nextTransport,
            )
        }
    }

    override fun setMeteredStatus(metered: Boolean) {
        snapshot.update { cur ->
            val nextTransport = if (!cur.hasExplicitTransport) {
                deriveTransport(cur.isOnline, metered)
            } else {
                cur.networkTransport
            }
            cur.copy(
                isMetered = metered,
                networkTransport = nextTransport,
            )
        }
    }

    override fun setNetworkTransport(transport: NetworkTransport) {
        snapshot.update { cur ->
            cur.copy(
                hasExplicitTransport = true,
                networkTransport = transport,
            )
        }
    }

    override fun notifyNetworkHandover() {
        snapshot.update { cur ->
            val nextTransport = if (!cur.hasExplicitTransport || cur.networkTransport == NetworkTransport.NONE) {
                deriveTransport(true, cur.isMetered)
            } else {
                cur.networkTransport
            }
            cur.copy(
                isOnline = true,
                networkGeneration = cur.networkGeneration + 1L,
                networkTransport = nextTransport,
            )
        }
    }

    @OptIn(ExperimentalForInheritanceCoroutinesApi::class)
    private class DerivedStateFlow<S, T>(
        private val source: StateFlow<S>,
        private val transform: (S) -> T,
    ) : StateFlow<T> {
        override val value: T
            get() = transform(source.value)

        override val replayCache: List<T>
            get() = listOf(value)

        override suspend fun collect(collector: FlowCollector<T>): Nothing {
            source.map(transform).distinctUntilChanged().collect(collector)
            awaitCancellation()
        }
    }

    companion object {
        fun deriveTransport(online: Boolean, metered: Boolean): NetworkTransport = when {
            !online -> NetworkTransport.NONE
            metered -> NetworkTransport.CELLULAR
            else -> NetworkTransport.WIFI
        }
    }
}
