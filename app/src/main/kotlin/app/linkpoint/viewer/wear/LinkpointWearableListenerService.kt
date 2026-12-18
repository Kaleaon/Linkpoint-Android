package app.linkpoint.viewer.wear

import android.content.Context
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.tools.PresenceStatus
import app.linkpoint.core.wear.WearCommand
import app.linkpoint.viewer.LinkpointApp
import app.linkpoint.viewer.SessionPresenceSnapshot
import app.linkpoint.viewer.SessionPresenceStore
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.ViewerService
import app.linkpoint.viewer.tiles.handleAwayTileClick
import app.linkpoint.viewer.tiles.handleVoiceMuteTileClick
import com.google.android.gms.wearable.CapabilityInfo
import com.google.android.gms.wearable.MessageEvent
import com.google.android.gms.wearable.WearableListenerService

/**
 * Result of executing a [WearCommand] on the phone viewer.
 */
internal data class WearCommandResult(
    val executed: Boolean,
    val publishedSnapshot: SessionPresenceSnapshot,
)

/**
 * Pure, JVM-testable coordinator that routes watch [WearCommand]s to [ViewerService] /
 * [ViewerHost] using the exact same guard and state-update paths as
 * `LinkpointQuickSettingsTiles`.
 */
internal object WearCommandCoordinator {
    fun execute(
        context: Context,
        command: WearCommand,
        isServiceRunning: Boolean = ViewerService.isRunning,
        hostAvailable: Boolean,
        isSessionConnected: Boolean,
        onToggleVoiceMute: () -> Unit,
        readMutedAfterToggle: () -> Boolean,
        onSetPresenceStatus: (PresenceStatus) -> Unit,
        onTeleportHome: () -> Boolean,
        onForceWearSync: (Context, SessionPresenceSnapshot) -> Unit = { ctx, snap ->
            val _ = WearPresencePublisher.publish(ctx, snap, forceImmediate = true)
        },
    ): WearCommandResult {
        WearPresencePublisher.markWatchConnected()
        val current = SessionPresenceStore.readEffective(context, isServiceRunning)

        if (command is WearCommand.RequestSync) {
            val effective = if (hostAvailable && isSessionConnected) current else SessionPresenceSnapshot.OFFLINE
            if (!effective.connected && current.connected) {
                val _ = SessionPresenceStore.publish(context, SessionPresenceSnapshot.OFFLINE, forceImmediate = true)
            }
            onForceWearSync(context, effective)
            return WearCommandResult(executed = true, publishedSnapshot = effective)
        }

        if (!hostAvailable || !isSessionConnected || !current.connected) {
            if (current.connected) {
                val _ = SessionPresenceStore.publish(context, SessionPresenceSnapshot.OFFLINE, forceImmediate = true)
            }
            onForceWearSync(context, SessionPresenceSnapshot.OFFLINE)
            return WearCommandResult(executed = false, publishedSnapshot = SessionPresenceSnapshot.OFFLINE)
        }

        return when (command) {
            WearCommand.ToggleVoiceMute -> {
                val toggled = handleVoiceMuteTileClick(
                    snapshot = current,
                    hostAvailable = true,
                    onToggleVoiceMute = onToggleVoiceMute,
                )
                if (toggled) {
                    val updated = current.copy(voiceMuted = readMutedAfterToggle()).normalized()
                    val _ = SessionPresenceStore.publish(context, updated, forceImmediate = true)
                    WearCommandResult(executed = true, publishedSnapshot = updated)
                } else {
                    onForceWearSync(context, current)
                    WearCommandResult(executed = false, publishedSnapshot = current)
                }
            }

            WearCommand.ToggleAway -> {
                val nextStatus = handleAwayTileClick(
                    snapshot = current,
                    hostAvailable = true,
                    isSessionConnected = true,
                    onSetPresenceStatus = onSetPresenceStatus,
                )
                if (nextStatus != null) {
                    val updated = current.copy(presenceStatus = nextStatus).normalized()
                    val _ = SessionPresenceStore.publish(context, updated, forceImmediate = true)
                    WearCommandResult(executed = true, publishedSnapshot = updated)
                } else {
                    onForceWearSync(context, current)
                    WearCommandResult(executed = false, publishedSnapshot = current)
                }
            }

            is WearCommand.SetPresence -> {
                onSetPresenceStatus(command.status)
                val updated = current.copy(presenceStatus = command.status).normalized()
                val _ = SessionPresenceStore.publish(context, updated, forceImmediate = true)
                WearCommandResult(executed = true, publishedSnapshot = updated)
            }

            WearCommand.TeleportHome -> {
                val succeeded = runCatching { onTeleportHome() }.getOrDefault(false)
                if (succeeded) {
                    onForceWearSync(context, current)
                    WearCommandResult(executed = true, publishedSnapshot = current)
                } else {
                    val _ = SessionPresenceStore.publish(context, SessionPresenceSnapshot.OFFLINE, forceImmediate = true)
                    onForceWearSync(context, SessionPresenceSnapshot.OFFLINE)
                    WearCommandResult(executed = false, publishedSnapshot = SessionPresenceSnapshot.OFFLINE)
                }
            }
        }
    }

    fun onCompanionCapabilityChanged(
        context: Context,
        capabilityName: String,
        hasConnectedWatch: Boolean,
    ) {
        if (capabilityName != WearPresencePublisher.WEAR_COMPANION_CAPABILITY) return
        if (hasConnectedWatch) {
            WearPresencePublisher.markWatchConnected(context = context, forceSync = true)
        } else {
            WearPresencePublisher.markWatchDisconnected()
        }
    }
}

/**
 * Phone-side [WearableListenerService] receiving quick-control messages from the paired Wear OS
 * watch and forwarding them to the active [ViewerService] / [ViewerHost].
 */
class LinkpointWearableListenerService : WearableListenerService() {
    override fun onCapabilityChanged(capabilityInfo: CapabilityInfo) {
        super.onCapabilityChanged(capabilityInfo)
        WearCommandCoordinator.onCompanionCapabilityChanged(
            context = this,
            capabilityName = capabilityInfo.name,
            hasConnectedWatch = capabilityInfo.nodes.isNotEmpty(),
        )
    }

    override fun onMessageReceived(messageEvent: MessageEvent) {
        super.onMessageReceived(messageEvent)
        WearPresencePublisher.markWatchConnected()
        val command = WearCommand.fromPathAndPayload(messageEvent.path, messageEvent.data) ?: return
        val host = resolveViewerHost()
        val liveConnected = host?.session?.state?.value == ConnectionState.CONNECTED
        val _ = WearCommandCoordinator.execute(
            context = this,
            command = command,
            isServiceRunning = ViewerService.isRunning,
            hostAvailable = host != null,
            isSessionConnected = liveConnected,
            onToggleVoiceMute = { host?.toggleVoiceMute() },
            readMutedAfterToggle = { host?.session?.voice?.microphoneMuted?.value ?: false },
            onSetPresenceStatus = { status -> host?.setPresenceStatus(status) },
            onTeleportHome = {
                val session = host?.session
                session != null && runCatching { session.teleportHome() }.isSuccess
            },
        )
    }

    private fun resolveViewerHost(): ViewerHost? = (application as? LinkpointApp)?.hostOrNull
}
