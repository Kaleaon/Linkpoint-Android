package app.linkpoint.viewer.tiles

import android.content.ComponentName
import android.content.Context
import android.graphics.drawable.Icon
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import androidx.annotation.DrawableRes
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.tools.PresenceStatus
import app.linkpoint.viewer.LinkpointApp
import app.linkpoint.viewer.R
import app.linkpoint.viewer.SessionPresenceSnapshot
import app.linkpoint.viewer.SessionPresenceStore
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.ViewerService

/** Pure, JVM-testable representation of an Android Quick Settings [Tile] update. */
internal data class QuickSettingsTileModel(
    val state: Int,
    val label: String,
    val subtitle: String,
    val stateDescription: String,
    val contentDescription: String,
    @param:DrawableRes val iconRes: Int,
    val legacyUnavailableLabel: String? = null,
)

/**
 * Resolves the visible tile label for [sdkInt].
 *
 * On API 26–28 (where [Tile.setSubtitle] is unavailable), unavailable tiles include concise status
 * in the label so sighted users can distinguish unavailable reasons such as Offline vs Voice off.
 */
internal fun resolveTileLabel(model: QuickSettingsTileModel, sdkInt: Int): String = if (sdkInt < Build.VERSION_CODES.Q && model.state == Tile.STATE_UNAVAILABLE && model.legacyUnavailableLabel != null) {
    model.legacyUnavailableLabel
} else {
    model.label
}

/**
 * Maps a [SessionPresenceSnapshot] into the Quick Settings tile state for **Linkpoint Voice Mute**.
 *
 * - Disconnected -> [Tile.STATE_UNAVAILABLE] ("Offline")
 * - Connected without a live voice session -> [Tile.STATE_UNAVAILABLE] ("Voice off")
 * - Live voice session, microphone unmuted -> [Tile.STATE_ACTIVE] ("Mic live")
 * - Live voice session, microphone muted -> [Tile.STATE_INACTIVE] ("Muted")
 */
internal fun mapVoiceMuteTileState(snapshot: SessionPresenceSnapshot): QuickSettingsTileModel {
    val normalized = snapshot.normalized()
    if (!normalized.connected) {
        return QuickSettingsTileModel(
            state = Tile.STATE_UNAVAILABLE,
            label = "Linkpoint Voice",
            subtitle = "Offline",
            stateDescription = "Offline",
            contentDescription = "Linkpoint Voice, Offline",
            iconRes = R.drawable.ic_qs_voice_mic_off,
            legacyUnavailableLabel = "Voice: Offline",
        )
    }
    if (!normalized.voiceActive) {
        return QuickSettingsTileModel(
            state = Tile.STATE_UNAVAILABLE,
            label = "Linkpoint Voice",
            subtitle = "Voice off",
            stateDescription = "Voice off",
            contentDescription = "Linkpoint Voice, Voice off",
            iconRes = R.drawable.ic_qs_voice_mic_off,
            legacyUnavailableLabel = "Voice: Off",
        )
    }
    return if (normalized.voiceMuted) {
        QuickSettingsTileModel(
            state = Tile.STATE_INACTIVE,
            label = "Linkpoint Voice",
            subtitle = "Muted",
            stateDescription = "Muted",
            contentDescription = "Linkpoint Voice, Muted",
            iconRes = R.drawable.ic_qs_voice_mic_off,
        )
    } else {
        QuickSettingsTileModel(
            state = Tile.STATE_ACTIVE,
            label = "Linkpoint Voice",
            subtitle = "Mic live",
            stateDescription = "Mic live",
            contentDescription = "Linkpoint Voice, Mic live",
            iconRes = R.drawable.ic_qs_voice_mic,
        )
    }
}

/**
 * Maps a [SessionPresenceSnapshot] into the Quick Settings tile state for **Linkpoint Away / Busy**.
 *
 * - Disconnected -> [Tile.STATE_UNAVAILABLE] ("Offline")
 * - Connected & [PresenceStatus.ONLINE] -> [Tile.STATE_INACTIVE] ("Online")
 * - Connected & [PresenceStatus.AWAY] -> [Tile.STATE_ACTIVE] ("Away")
 * - Connected & [PresenceStatus.BUSY] -> [Tile.STATE_ACTIVE] ("Busy")
 */
internal fun mapAwayTileState(snapshot: SessionPresenceSnapshot): QuickSettingsTileModel {
    val normalized = snapshot.normalized()
    if (!normalized.connected) {
        return QuickSettingsTileModel(
            state = Tile.STATE_UNAVAILABLE,
            label = "Linkpoint Away",
            subtitle = "Offline",
            stateDescription = "Offline",
            contentDescription = "Linkpoint Away, Offline",
            iconRes = R.drawable.ic_qs_presence_away,
            legacyUnavailableLabel = "Away: Offline",
        )
    }
    return when (normalized.presenceStatus) {
        PresenceStatus.ONLINE -> QuickSettingsTileModel(
            state = Tile.STATE_INACTIVE,
            label = "Linkpoint Away",
            subtitle = "Online",
            stateDescription = "Online",
            contentDescription = "Linkpoint Away, Online",
            iconRes = R.drawable.ic_qs_presence_online,
        )

        PresenceStatus.AWAY -> QuickSettingsTileModel(
            state = Tile.STATE_ACTIVE,
            label = "Linkpoint Away",
            subtitle = "Away",
            stateDescription = "Away",
            contentDescription = "Linkpoint Away, Away",
            iconRes = R.drawable.ic_qs_presence_away,
        )

        PresenceStatus.BUSY -> QuickSettingsTileModel(
            state = Tile.STATE_ACTIVE,
            label = "Linkpoint Busy",
            subtitle = "Busy",
            stateDescription = "Busy",
            contentDescription = "Linkpoint Busy, Busy",
            iconRes = R.drawable.ic_qs_presence_away,
        )
    }
}

/** Computes the next [PresenceStatus] when the user taps the Away / Busy Quick Settings tile. */
internal fun nextAwayToggleStatus(current: PresenceStatus): PresenceStatus = when (current) {
    PresenceStatus.ONLINE -> PresenceStatus.AWAY
    PresenceStatus.AWAY, PresenceStatus.BUSY -> PresenceStatus.ONLINE
}

/** Pure click handler for the Voice Mute tile; returns `true` if a mute toggle was dispatched. */
internal fun handleVoiceMuteTileClick(
    snapshot: SessionPresenceSnapshot,
    onToggleVoiceMute: () -> Unit,
): Boolean {
    val normalized = snapshot.normalized()
    if (!normalized.connected || !normalized.voiceActive) return false
    onToggleVoiceMute()
    return true
}

/** Pure click handler for the Away / Busy tile; returns the target [PresenceStatus] or `null` if offline. */
internal fun handleAwayTileClick(
    snapshot: SessionPresenceSnapshot,
    isSessionConnected: Boolean = true,
    onSetPresenceStatus: (PresenceStatus) -> Unit,
): PresenceStatus? {
    val normalized = snapshot.normalized()
    if (!normalized.connected || !isSessionConnected) return null
    val next = nextAwayToggleStatus(normalized.presenceStatus)
    onSetPresenceStatus(next)
    return next
}

/** Requests the Android system shade to re-query both Linkpoint Quick Settings tiles. */
internal fun requestQuickSettingsTilesRefresh(context: Context) {
    val appContext = context.applicationContext ?: context
    val _ = runCatching {
        TileService.requestListeningState(
            appContext,
            ComponentName(appContext, LinkpointVoiceMuteTileService::class.java),
        )
    }
    val _ = runCatching {
        TileService.requestListeningState(
            appContext,
            ComponentName(appContext, LinkpointAwayTileService::class.java),
        )
    }
}

private fun TileService.resolveEffectiveSnapshot(): SessionPresenceSnapshot = SessionPresenceStore.readEffective(this, ViewerService.isRunning)

private fun TileService.resolveViewerHost(): ViewerHost? = (application as? LinkpointApp)?.let { app ->
    runCatching { app.host }.getOrNull()
}

private fun Tile.applyModel(context: Context, model: QuickSettingsTileModel) {
    state = model.state
    label = resolveTileLabel(model, Build.VERSION.SDK_INT)
    contentDescription = model.contentDescription
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        subtitle = model.subtitle
    }
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        stateDescription = model.stateDescription
    }
    icon = Icon.createWithResource(context, model.iconRes)
    updateTile()
}

/**
 * Android Quick Settings tile for toggling live Second Life WebRTC voice microphone mute.
 * Renders as [Tile.STATE_UNAVAILABLE] ("Offline" or "Voice off") when no voice call is active.
 */
class LinkpointVoiceMuteTileService : TileService() {
    override fun onStartListening() {
        super.onStartListening()
        syncTile()
    }

    override fun onClick() {
        super.onClick()
        val current = resolveEffectiveSnapshot()
        val host = resolveViewerHost()
        val toggled = handleVoiceMuteTileClick(current) {
            host?.toggleVoiceMute()
        }
        if (toggled) {
            val updatedMuted = host?.session?.voice?.microphoneMuted?.value ?: !current.voiceMuted
            val updated = current.copy(voiceMuted = updatedMuted)
            val _ = SessionPresenceStore.publish(this, updated, forceImmediate = true)
            qsTile?.applyModel(this, mapVoiceMuteTileState(updated))
        } else {
            syncTile()
        }
    }

    private fun syncTile() {
        val snapshot = resolveEffectiveSnapshot()
        qsTile?.applyModel(this, mapVoiceMuteTileState(snapshot))
    }
}

/**
 * Android Quick Settings tile for toggling Second Life Away / Busy presence without opening the app.
 * Renders as [Tile.STATE_UNAVAILABLE] ("Offline") when [ViewerService] is not connected.
 */
class LinkpointAwayTileService : TileService() {
    override fun onStartListening() {
        super.onStartListening()
        syncTile()
    }

    override fun onClick() {
        super.onClick()
        val current = resolveEffectiveSnapshot()
        val host = resolveViewerHost()
        val liveConnected = host?.session?.state?.value == ConnectionState.CONNECTED
        val nextStatus = handleAwayTileClick(
            snapshot = current,
            isSessionConnected = liveConnected,
        ) { target ->
            host?.setPresenceStatus(target)
        }
        if (nextStatus != null) {
            val updated = current.copy(presenceStatus = nextStatus)
            val _ = SessionPresenceStore.publish(this, updated, forceImmediate = true)
            qsTile?.applyModel(this, mapAwayTileState(updated))
        } else {
            if (!liveConnected && current.connected) {
                val _ = SessionPresenceStore.publish(this, SessionPresenceSnapshot.OFFLINE, forceImmediate = true)
            }
            syncTile()
        }
    }

    private fun syncTile() {
        val snapshot = resolveEffectiveSnapshot()
        qsTile?.applyModel(this, mapAwayTileState(snapshot))
    }
}
