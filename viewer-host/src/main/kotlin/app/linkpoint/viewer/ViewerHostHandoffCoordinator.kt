package app.linkpoint.viewer

import app.linkpoint.core.login.Grid
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.tools.SlurlParser
import app.linkpoint.viewer.handoff.AndroidNsdHandoffAdvertiser
import app.linkpoint.viewer.handoff.AndroidNsdHandoffDiscoverer
import app.linkpoint.viewer.handoff.HandoffPayload
import app.linkpoint.viewer.handoff.LocalHandoffCoordinator
import app.linkpoint.viewer.handoff.LocalHandoffSourceServer
import app.linkpoint.viewer.handoff.PendingHandoffSession
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

internal class ViewerHostHandoffCoordinator(
    private val runtime: ViewerHostRuntime,
) {
    private val host: ViewerHost get() = runtime.host
    private val app get() = runtime.app
    private val bugReporter get() = runtime.bugReporter
    private val prefs get() = runtime.prefs
    private val session get() = runtime.session

    /** Android 17 Handoff (Continue On) toggle (`android_handoff_enabled`, default on). */
    val androidHandoffEnabled = MutableStateFlow(prefs.androidHandoffEnabled)

    /** Opt-in local-network session release during Android 17 Handoff (default off). */
    val localHandoffReleaseEnabled = MutableStateFlow(prefs.localHandoffReleaseEnabled)

    val _pendingHandoffSession = MutableStateFlow<PendingHandoffSession?>(null)

    /** Incoming Android 17 Handoff context awaiting login completion on the receiving device. */
    val pendingHandoffSession: StateFlow<PendingHandoffSession?> = _pendingHandoffSession.asStateFlow()

    private val handoffServerLock = Any()

    private var activeLocalHandoffServer: LocalHandoffSourceServer? = null

    val localHandoffCoordinator: LocalHandoffCoordinator by lazy {
        with(host) {
            LocalHandoffCoordinator(discoverer = AndroidNsdHandoffDiscoverer(app))
        }
    }

    fun setAndroidHandoffEnabled(on: Boolean) {
        with(host) {
            prefs.androidHandoffEnabled = on
            androidHandoffEnabled.value = on
            if (!on) {
                shutdownLocalHandoffSourceServer()
            }
        }
    }

    fun setLocalHandoffReleaseEnabled(on: Boolean) {
        with(host) {
            prefs.localHandoffReleaseEnabled = on
            localHandoffReleaseEnabled.value = on
            if (!on) {
                shutdownLocalHandoffSourceServer()
            }
        }
    }

    fun shutdownLocalHandoffSourceServer() {
        with(host) {
            val toClose = synchronized(handoffServerLock) {
                val current = activeLocalHandoffServer
                activeLocalHandoffServer = null
                current
            }
            toClose?.shutdown()
        }
    }

    /**
     * Builds the non-PII [HandoffPayload] snapshot for Android 17 `onHandoffActivityDataRequested`.
     * When [includeLocalRelease] and [localHandoffReleaseEnabled] are both true and a session is
     * currently connected, starts (or reuses) a short-lived 60-second [LocalHandoffSourceServer]
     * advertising a single-use release nonce over NsdManager.
     */
    fun buildHandoffPayload(includeLocalRelease: Boolean): HandoffPayload? {
        with(host) {
            if (!androidHandoffEnabled.value || isGuestHandoffActive) return null
            val regionName = session.region.value?.name?.takeIf { it.isNotBlank() }
                ?: runtime.lastKnownRegionName?.takeIf { it.isNotBlank() }
            val pos = session.agentPosition.value
            val x = kotlin.math.round(pos?.x ?: 128f).toInt().coerceIn(SlurlParser.MIN_XY, SlurlParser.MAX_XY)
            val y = kotlin.math.round(pos?.y ?: 128f).toInt().coerceIn(SlurlParser.MIN_XY, SlurlParser.MAX_XY)
            val z = kotlin.math.round(pos?.z ?: 25f).toInt().coerceIn(SlurlParser.MIN_Z, SlurlParser.MAX_Z)
            val gridKey = resolveHandoffGridKey()
            val token = if (includeLocalRelease &&
                localHandoffReleaseEnabled.value &&
                session.state.value == ConnectionState.CONNECTED
            ) {
                ensureLocalHandoffToken()
            } else {
                null
            }
            return HandoffPayload(
                tab = activeAppTab.value,
                moreScreen = activeMoreSubscreen.value,
                gridKey = gridKey,
                regionName = regionName,
                x = x,
                y = y,
                z = z,
                localServiceId = token?.serviceId,
                localNonce = token?.nonce,
                localCertPin = token?.certPin,
            )
        }
    }

    private fun ensureLocalHandoffToken() = with(host) {
        synchronized(handoffServerLock) {
            val existing = activeLocalHandoffServer?.activeToken(minRemainingMs = 15_000L)
            if (existing != null) {
                existing
            } else {
                activeLocalHandoffServer?.shutdown()
                val bindAddress = LocalHandoffSourceServer.resolvePrivateLanIpv4Address()
                if (bindAddress == null) {
                    activeLocalHandoffServer = null
                    null
                } else {
                    val server = LocalHandoffSourceServer(
                        advertiser = AndroidNsdHandoffAdvertiser(app),
                        onReleaseRequested = { logoutForHandoff() },
                        bindAddress = bindAddress,
                    )
                    activeLocalHandoffServer = server
                    runCatching { server.start() }.getOrElse {
                        server.shutdown()
                        if (activeLocalHandoffServer === server) {
                            activeLocalHandoffServer = null
                        }
                        null
                    }
                }
            }
        }
    }

    /**
     * Restores navigation state and preloads login destination / local release token received from
     * an Android 17 Handoff launch intent.
     */
    fun handleIncomingHandoff(payload: HandoffPayload) {
        with(host) {
            if (isGuestHandoffActive) return
            bugReporter.recordBreadcrumb(
                "handoff",
                "Received handoff intent (tab=${payload.tab}, hasRegion=${payload.regionName != null}, hasLocalToken=${payload.hasLocalReleaseToken})",
            )
            requestAppNavigation(
                tab = payload.tab,
                moreScreen = payload.moreScreen,
                clearMoreScreen = payload.moreScreen == null,
            )
            val destination = payload.toSlurlDestination()
            val connected = session.state.value != ConnectionState.DISCONNECTED
            if (!connected) {
                val matchedGrid = payload.gridKey?.takeIf { it.isNotBlank() }?.let { key ->
                    val known = Grid.ALL.any { it.key == key } || customGrids.value.any { it.key == key }
                    if (known) key else null
                }
                if (matchedGrid != null) {
                    runtime.retainedGrid = null
                    selectActiveGrid(matchedGrid)
                }
                if (destination != null) {
                    prefs.startLocation = destination.toStartLocationUri()
                    pendingLoginDestination.value = destination
                }
                _pendingHandoffSession.value = PendingHandoffSession(
                    tab = payload.tab,
                    moreScreen = payload.moreScreen,
                    gridKey = matchedGrid ?: payload.gridKey,
                    regionName = destination?.region,
                    localServiceId = payload.localServiceId,
                    localNonce = payload.localNonce,
                    localCertPin = payload.localCertPin,
                )
            } else if (destination != null) {
                val currentRegion = session.region.value?.name
                if (currentRegion == null || !currentRegion.equals(destination.region, ignoreCase = true)) {
                    pendingTeleportPrompt.value = destination
                }
            }
        }
    }
}
