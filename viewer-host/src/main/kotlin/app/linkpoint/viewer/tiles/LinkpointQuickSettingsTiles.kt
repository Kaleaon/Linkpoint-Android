package app.linkpoint.viewer.tiles

import android.app.Notification
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.graphics.drawable.Icon
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.tools.PresenceStatus
import app.linkpoint.viewer.LocalizedContextProvider
import app.linkpoint.viewer.NotificationIdAllocator
import app.linkpoint.viewer.PrivacyShieldState
import app.linkpoint.viewer.SessionPresenceSnapshot
import app.linkpoint.viewer.SessionPresenceStore
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.ViewerService
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.host.ViewerHostBridge
import app.linkpoint.viewer.host.ViewerHostDrawableKey
import app.linkpoint.viewer.host.ViewerHostStringKey

/** Pure, JVM-testable representation of an Android Quick Settings [Tile] update. */
data class QuickSettingsTileModel(
    val state: Int,
    @param:StringRes val labelRes: Int,
    @param:StringRes val subtitleRes: Int,
    @param:StringRes val stateDescriptionRes: Int = subtitleRes,
    @param:DrawableRes val iconRes: Int,
)

/**
 * Maps a [SessionPresenceSnapshot] into the Quick Settings tile state for **Linkpoint Voice Mute**.
 *
 * - Disconnected -> [Tile.STATE_UNAVAILABLE] ("Offline")
 * - Connected without a live voice session -> [Tile.STATE_UNAVAILABLE] ("Voice off")
 * - Live voice session, microphone unmuted -> [Tile.STATE_ACTIVE] ("Mic live")
 * - Live voice session, microphone muted -> [Tile.STATE_INACTIVE] ("Muted")
 */
fun mapVoiceMuteTileState(snapshot: SessionPresenceSnapshot): QuickSettingsTileModel {
    val normalized = snapshot.normalized()
    if (!normalized.connected) {
        return QuickSettingsTileModel(
            state = Tile.STATE_UNAVAILABLE,
            labelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.QS_TILE_VOICE_MUTE_LABEL),
            subtitleRes = ViewerHostBridge.stringRes(ViewerHostStringKey.PRESENCE_STATUS_OFFLINE),
            iconRes = ViewerHostBridge.drawableRes(ViewerHostDrawableKey.IC_QS_VOICE_MIC_OFF),
        )
    }
    if (!normalized.voiceActive) {
        return QuickSettingsTileModel(
            state = Tile.STATE_UNAVAILABLE,
            labelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.QS_TILE_VOICE_MUTE_LABEL),
            subtitleRes = ViewerHostBridge.stringRes(ViewerHostStringKey.QS_TILE_VOICE_OFF),
            iconRes = ViewerHostBridge.drawableRes(ViewerHostDrawableKey.IC_QS_VOICE_MIC_OFF),
        )
    }
    return if (normalized.voiceMuted) {
        QuickSettingsTileModel(
            state = Tile.STATE_INACTIVE,
            labelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.QS_TILE_VOICE_MUTE_LABEL),
            subtitleRes = ViewerHostBridge.stringRes(ViewerHostStringKey.VOICE_STATUS_MUTED),
            iconRes = ViewerHostBridge.drawableRes(ViewerHostDrawableKey.IC_QS_VOICE_MIC_OFF),
        )
    } else {
        QuickSettingsTileModel(
            state = Tile.STATE_ACTIVE,
            labelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.QS_TILE_VOICE_MUTE_LABEL),
            subtitleRes = ViewerHostBridge.stringRes(ViewerHostStringKey.QS_TILE_VOICE_MIC_LIVE),
            iconRes = ViewerHostBridge.drawableRes(ViewerHostDrawableKey.IC_QS_VOICE_MIC),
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
fun mapAwayTileState(snapshot: SessionPresenceSnapshot): QuickSettingsTileModel {
    val normalized = snapshot.normalized()
    if (!normalized.connected) {
        return QuickSettingsTileModel(
            state = Tile.STATE_UNAVAILABLE,
            labelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.QS_TILE_AWAY_LABEL),
            subtitleRes = ViewerHostBridge.stringRes(ViewerHostStringKey.PRESENCE_STATUS_OFFLINE),
            iconRes = ViewerHostBridge.drawableRes(ViewerHostDrawableKey.IC_QS_PRESENCE_AWAY),
        )
    }
    return when (normalized.presenceStatus) {
        PresenceStatus.ONLINE -> QuickSettingsTileModel(
            state = Tile.STATE_INACTIVE,
            labelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.QS_TILE_AWAY_LABEL),
            subtitleRes = ViewerHostBridge.stringRes(ViewerHostStringKey.PRESENCE_STATUS_ONLINE),
            iconRes = ViewerHostBridge.drawableRes(ViewerHostDrawableKey.IC_QS_PRESENCE_ONLINE),
        )

        PresenceStatus.AWAY -> QuickSettingsTileModel(
            state = Tile.STATE_ACTIVE,
            labelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.QS_TILE_AWAY_LABEL),
            subtitleRes = ViewerHostBridge.stringRes(ViewerHostStringKey.PRESENCE_STATUS_AWAY),
            iconRes = ViewerHostBridge.drawableRes(ViewerHostDrawableKey.IC_QS_PRESENCE_AWAY),
        )

        PresenceStatus.BUSY -> QuickSettingsTileModel(
            state = Tile.STATE_ACTIVE,
            labelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.QS_TILE_BUSY_LABEL),
            subtitleRes = ViewerHostBridge.stringRes(ViewerHostStringKey.PRESENCE_STATUS_BUSY),
            iconRes = ViewerHostBridge.drawableRes(ViewerHostDrawableKey.IC_QS_PRESENCE_AWAY),
        )
    }
}

/** Computes the next [PresenceStatus] when the user taps the Away / Busy Quick Settings tile. */
fun nextAwayToggleStatus(current: PresenceStatus): PresenceStatus = when (current) {
    PresenceStatus.ONLINE -> PresenceStatus.AWAY
    PresenceStatus.AWAY, PresenceStatus.BUSY -> PresenceStatus.ONLINE
}

/** Pure click handler for the Voice Mute tile; returns `true` if a mute toggle was dispatched. */
fun handleVoiceMuteTileClick(
    snapshot: SessionPresenceSnapshot,
    hostAvailable: Boolean = true,
    onToggleVoiceMute: () -> Unit,
): Boolean {
    val normalized = snapshot.normalized()
    if (!hostAvailable || !normalized.connected || !normalized.voiceActive) return false
    onToggleVoiceMute()
    return true
}

/** Pure click handler for the Away / Busy tile; returns the target [PresenceStatus] or `null` if unavailable. */
fun handleAwayTileClick(
    snapshot: SessionPresenceSnapshot,
    hostAvailable: Boolean = true,
    isSessionConnected: Boolean = true,
    onSetPresenceStatus: (PresenceStatus) -> Unit,
): PresenceStatus? {
    val normalized = snapshot.normalized()
    if (!hostAvailable || !normalized.connected || !isSessionConnected) return null
    val next = nextAwayToggleStatus(normalized.presenceStatus)
    onSetPresenceStatus(next)
    return next
}

/** Maps [PrivacyShieldState] into the Quick Settings tile state for **Privacy Shield**. */
fun mapPrivacyShieldTileState(state: PrivacyShieldState): QuickSettingsTileModel {
    val subtitleRes = when {
        state.screenRecordingActive -> ViewerHostBridge.stringRes(ViewerHostStringKey.QS_TILE_PRIVACY_SHIELD_RECORDING)
        state.manualEnabled -> ViewerHostBridge.stringRes(ViewerHostStringKey.QS_TILE_PRIVACY_SHIELD_ON)
        else -> ViewerHostBridge.stringRes(ViewerHostStringKey.QS_TILE_PRIVACY_SHIELD_OFF)
    }
    return QuickSettingsTileModel(
        state = if (state.isActive) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE,
        labelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.QS_TILE_PRIVACY_SHIELD_LABEL),
        subtitleRes = subtitleRes,
        iconRes = ViewerHostBridge.drawableRes(ViewerHostDrawableKey.IC_QS_PRIVACY_SHIELD),
    )
}

/** Pure click handler for the Privacy Shield Quick Settings tile. */
fun handlePrivacyShieldTileClick(
    currentState: PrivacyShieldState,
    onSetManualEnabled: (Boolean) -> Unit,
): PrivacyShieldState {
    if (currentState.screenRecordingActive) return currentState
    val nextManual = !currentState.manualEnabled
    onSetManualEnabled(nextManual)
    return currentState.copy(
        manualEnabled = nextManual,
        screenshotNoticeVisible = if (nextManual) false else currentState.screenshotNoticeVisible,
    )
}

/** Maps Pocket 3D-Off mode enabled state into the Quick Settings tile state for **Pocket 3D-Off**. */
fun mapPocketModeTileState(enabled: Boolean): QuickSettingsTileModel = QuickSettingsTileModel(
    state = if (enabled) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE,
    labelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.QS_TILE_POCKET_MODE_LABEL),
    subtitleRes = if (enabled) {
        ViewerHostBridge.stringRes(ViewerHostStringKey.QS_TILE_POCKET_MODE_ON)
    } else {
        ViewerHostBridge.stringRes(ViewerHostStringKey.QS_TILE_POCKET_MODE_OFF)
    },
    iconRes = ViewerHostBridge.drawableRes(ViewerHostDrawableKey.IC_QS_POCKET_MODE),
)

/** Pure click handler for the Pocket 3D-Off Quick Settings tile. */
fun handlePocketModeTileClick(
    currentEnabled: Boolean,
    onSetEnabled: (Boolean) -> Unit,
): Boolean {
    val nextEnabled = !currentEnabled
    onSetEnabled(nextEnabled)
    return nextEnabled
}

/** Requests the Android system shade to re-query all Linkpoint Quick Settings tiles. */
fun requestQuickSettingsTilesRefresh(context: Context) {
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
    val _ = runCatching {
        TileService.requestListeningState(
            appContext,
            ComponentName(appContext, LinkpointPrivacyShieldTileService::class.java),
        )
    }
    val _ = runCatching {
        TileService.requestListeningState(
            appContext,
            ComponentName(appContext, LinkpointPocketModeTileService::class.java),
        )
    }
}

private fun TileService.resolveEffectiveSnapshot(): SessionPresenceSnapshot = SessionPresenceStore.readEffective(this, ViewerService.isRunning)

private fun TileService.resolveViewerHost(): ViewerHost? = ViewerHostBridge.hostOrNull(application)

private fun Tile.applyModel(context: Context, model: QuickSettingsTileModel) {
    val localized = LocalizedContextProvider.wrap(context)
    val resolvedLabel = localized.getString(model.labelRes)
    val resolvedSubtitle = localized.getString(model.subtitleRes)
    val resolvedStateDescription = localized.getString(model.stateDescriptionRes)
    state = model.state
    label = resolvedLabel
    contentDescription = localized.getString(
        ViewerHostBridge.stringRes(ViewerHostStringKey.QS_TILE_CONTENT_DESCRIPTION),
        resolvedLabel,
        resolvedSubtitle,
    )
    subtitle = resolvedSubtitle
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        stateDescription = resolvedStateDescription
    }
    icon = Icon.createWithResource(localized, model.iconRes)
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
        if (host == null) {
            syncTile()
            return
        }
        val toggled = handleVoiceMuteTileClick(current, hostAvailable = true) {
            host.toggleVoiceMute()
        }
        if (toggled) {
            val updatedMuted = host.session.voice.microphoneMuted.value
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
        if (host == null) {
            syncTile()
            return
        }
        val liveConnected = host.session.state.value == ConnectionState.CONNECTED
        val nextStatus = handleAwayTileClick(
            snapshot = current,
            hostAvailable = true,
            isSessionConnected = liveConnected,
        ) { target ->
            host.setPresenceStatus(target)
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

/**
 * Cancels active Linkpoint shade notifications except foreground service notifications (including
 * [NotificationIdAllocator.FOREGROUND_SERVICE_NOTIFICATION_ID]) when Privacy Shield is enabled
 * while [ViewerHost] is not initialized.
 */
fun cancelNonForegroundActiveNotifications(context: Context) {
    val nm = context.getSystemService(NotificationManager::class.java) ?: return
    val activeNotifications = runCatching { nm.activeNotifications }.getOrNull() ?: return
    for (sbn in activeNotifications) {
        val flags = sbn.notification?.flags ?: 0
        if (
            sbn.id == NotificationIdAllocator.FOREGROUND_SERVICE_NOTIFICATION_ID ||
            (flags and Notification.FLAG_FOREGROUND_SERVICE) != 0
        ) {
            continue
        }
        val _ = runCatching { nm.cancel(sbn.tag, sbn.id) }
    }
}

/**
 * Android Quick Settings tile for toggling Linkpoint's unified Privacy Shield from the system shade.
 */
class LinkpointPrivacyShieldTileService : TileService() {
    override fun onStartListening() {
        super.onStartListening()
        syncTile()
    }

    override fun onClick() {
        super.onClick()
        val host = resolveViewerHost()
        val currentState = host?.privacyShieldState?.value
            ?: PrivacyShieldState(manualEnabled = Prefs(this).privacyShieldManualEnabled)
        val updatedState = handlePrivacyShieldTileClick(currentState) { enabled ->
            if (host != null) {
                host.setPrivacyShieldManualEnabled(enabled)
            } else {
                Prefs(this).privacyShieldManualEnabled = enabled
                if (enabled) {
                    cancelNonForegroundActiveNotifications(this)
                }
            }
        }
        qsTile?.applyModel(this, mapPrivacyShieldTileState(updatedState))
    }

    private fun syncTile() {
        val host = resolveViewerHost()
        val state = host?.privacyShieldState?.value
            ?: PrivacyShieldState(manualEnabled = Prefs(this).privacyShieldManualEnabled)
        qsTile?.applyModel(this, mapPrivacyShieldTileState(state))
    }
}

/**
 * Android Quick Settings tile for toggling Linkpoint's Pocket 3D-Off mode from the system shade.
 */
class LinkpointPocketModeTileService : TileService() {
    override fun onStartListening() {
        super.onStartListening()
        syncTile()
    }

    override fun onClick() {
        super.onClick()
        val host = resolveViewerHost()
        val currentEnabled = host?.pocketModeEnabled?.value ?: Prefs(this).pocketModeEnabled
        val updatedEnabled = handlePocketModeTileClick(currentEnabled) { enabled ->
            if (host != null) {
                host.setPocketModeEnabled(enabled)
            } else {
                Prefs(this).pocketModeEnabled = enabled
            }
        }
        qsTile?.applyModel(this, mapPocketModeTileState(updatedEnabled))
    }

    private fun syncTile() {
        val host = resolveViewerHost()
        val enabled = host?.pocketModeEnabled?.value ?: Prefs(this).pocketModeEnabled
        qsTile?.applyModel(this, mapPocketModeTileState(enabled))
    }
}
