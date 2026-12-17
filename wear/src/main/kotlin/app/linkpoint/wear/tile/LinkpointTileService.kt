package app.linkpoint.wear.tile

import android.content.Context
import androidx.annotation.StringRes
import androidx.wear.protolayout.ActionBuilders
import androidx.wear.protolayout.ColorBuilders
import androidx.wear.protolayout.DeviceParametersBuilders
import androidx.wear.protolayout.DimensionBuilders
import androidx.wear.protolayout.LayoutElementBuilders
import androidx.wear.protolayout.ModifiersBuilders
import androidx.wear.protolayout.ResourceBuilders
import androidx.wear.protolayout.TimelineBuilders
import androidx.wear.protolayout.material.ChipColors
import androidx.wear.protolayout.material.CompactChip
import androidx.wear.protolayout.material.Text
import androidx.wear.protolayout.material.Typography
import androidx.wear.protolayout.material.layouts.PrimaryLayout
import androidx.wear.tiles.RequestBuilders
import androidx.wear.tiles.TileBuilders
import androidx.wear.tiles.TileService
import app.linkpoint.core.tools.PresenceStatus
import app.linkpoint.core.wear.WearCommand
import app.linkpoint.core.wear.WearPresenceSnapshot
import app.linkpoint.wear.R
import app.linkpoint.wear.data.WearCommandSender
import app.linkpoint.wear.data.WearPresenceStore
import com.google.common.util.concurrent.ListenableFuture
import java.util.concurrent.Executor
import java.util.concurrent.TimeUnit

internal const val TILE_RESOURCES_VERSION = "1"
internal const val ACTION_TOGGLE_VOICE_MUTE = "linkpoint_tile_toggle_voice_mute"
internal const val ACTION_TOGGLE_AWAY = "linkpoint_tile_toggle_away"
internal const val ACTION_REQUEST_SYNC = "linkpoint_tile_request_sync"

/** Pure, JVM-testable view model for [LinkpointTileService]. */
internal data class WearTileUiModel(
    val connected: Boolean,
    val regionName: String?,
    @param:StringRes val statusLabelRes: Int,
    val onlineFriendsCount: Int,
    val unreadImCount: Int,
    val voiceActive: Boolean,
    val voiceMuted: Boolean,
    val isAway: Boolean,
    @param:StringRes val voiceActionLabelRes: Int,
    @param:StringRes val awayActionLabelRes: Int,
)

internal fun mapWearTileModel(snapshot: WearPresenceSnapshot): WearTileUiModel {
    val norm = snapshot.normalized()
    if (!norm.connected) {
        return WearTileUiModel(
            connected = false,
            regionName = null,
            statusLabelRes = R.string.wear_presence_offline,
            onlineFriendsCount = 0,
            unreadImCount = 0,
            voiceActive = false,
            voiceMuted = false,
            isAway = false,
            voiceActionLabelRes = R.string.wear_voice_off,
            awayActionLabelRes = R.string.wear_action_away,
        )
    }
    val statusRes = when (norm.presenceStatus) {
        PresenceStatus.ONLINE -> R.string.wear_presence_online
        PresenceStatus.AWAY -> R.string.wear_presence_away
        PresenceStatus.BUSY -> R.string.wear_presence_busy
    }
    val voiceRes = when {
        !norm.voiceActive -> R.string.wear_voice_off
        norm.voiceMuted -> R.string.wear_voice_muted
        else -> R.string.wear_voice_live
    }
    val awayRes = if (norm.isAway) R.string.wear_action_online else R.string.wear_action_away
    return WearTileUiModel(
        connected = true,
        regionName = norm.regionName,
        statusLabelRes = statusRes,
        onlineFriendsCount = norm.onlineFriendsCount,
        unreadImCount = norm.unreadImCount,
        voiceActive = norm.voiceActive,
        voiceMuted = norm.voiceMuted,
        isAway = norm.isAway,
        voiceActionLabelRes = voiceRes,
        awayActionLabelRes = awayRes,
    )
}

internal fun resolveTileCommand(clickableId: String?): WearCommand? = when (clickableId) {
    ACTION_TOGGLE_VOICE_MUTE -> WearCommand.ToggleVoiceMute
    ACTION_TOGGLE_AWAY -> WearCommand.ToggleAway
    ACTION_REQUEST_SYNC -> WearCommand.RequestSync
    else -> null
}

internal fun buildLinkpointTileLayout(
    context: Context,
    model: WearTileUiModel,
    deviceParameters: DeviceParametersBuilders.DeviceParameters,
): LayoutElementBuilders.LayoutElement {
    val statusText = context.getString(model.statusLabelRes)
    val regionTitle = if (model.connected) {
        model.regionName ?: context.getString(R.string.wear_region_unknown)
    } else {
        context.getString(R.string.wear_presence_offline)
    }

    val statusColor = when {
        !model.connected -> COLOR_OFFLINE
        model.isAway -> COLOR_AWAY
        else -> COLOR_ONLINE
    }

    val metricsLine = if (model.connected) {
        val friends = context.resources.getQuantityString(
            R.plurals.wear_friends_count,
            model.onlineFriendsCount,
            model.onlineFriendsCount,
        )
        if (model.unreadImCount > 0) {
            val ims = context.getString(R.string.wear_unread_im_count, model.unreadImCount)
            "$friends · $ims"
        } else {
            friends
        }
    } else {
        context.getString(R.string.wear_status_disconnected_hint)
    }

    val bodyColumn = LayoutElementBuilders.Column.Builder()
        .setWidth(DimensionBuilders.expand())
        .setHorizontalAlignment(LayoutElementBuilders.HORIZONTAL_ALIGN_CENTER)
        .addContent(
            Text.Builder(context, statusText)
                .setTypography(Typography.TYPOGRAPHY_CAPTION1)
                .setColor(ColorBuilders.argb(statusColor))
                .setMaxLines(1)
                .build(),
        )
        .addContent(
            Text.Builder(context, regionTitle)
                .setTypography(Typography.TYPOGRAPHY_TITLE3)
                .setColor(ColorBuilders.argb(COLOR_TEXT_PRIMARY))
                .setMaxLines(1)
                .build(),
        )
        .addContent(
            Text.Builder(context, metricsLine)
                .setTypography(Typography.TYPOGRAPHY_CAPTION2)
                .setColor(ColorBuilders.argb(COLOR_TEXT_SECONDARY))
                .setMaxLines(2)
                .build(),
        )

    if (model.connected) {
        val voiceBg = when {
            !model.voiceActive -> COLOR_CHIP_DISABLED
            model.voiceMuted -> COLOR_MUTED
            else -> COLOR_VOICE_LIVE
        }
        val awayBg = if (model.isAway) COLOR_AWAY else COLOR_CHIP_SURFACE

        val voiceClickable = ModifiersBuilders.Clickable.Builder()
            .setId(ACTION_TOGGLE_VOICE_MUTE)
            .setOnClick(ActionBuilders.LoadAction.Builder().build())
            .build()
        val awayClickable = ModifiersBuilders.Clickable.Builder()
            .setId(ACTION_TOGGLE_AWAY)
            .setOnClick(ActionBuilders.LoadAction.Builder().build())
            .build()

        val buttonRow = LayoutElementBuilders.Row.Builder()
            .setVerticalAlignment(LayoutElementBuilders.VERTICAL_ALIGN_CENTER)
            .addContent(
                CompactChip.Builder(
                    context,
                    context.getString(model.voiceActionLabelRes),
                    voiceClickable,
                    deviceParameters,
                ).setChipColors(ChipColors(voiceBg, COLOR_TEXT_PRIMARY))
                    .build(),
            )
            .addContent(
                LayoutElementBuilders.Spacer.Builder()
                    .setWidth(DimensionBuilders.dp(6f))
                    .build(),
            )
            .addContent(
                CompactChip.Builder(
                    context,
                    context.getString(model.awayActionLabelRes),
                    awayClickable,
                    deviceParameters,
                ).setChipColors(ChipColors(awayBg, COLOR_TEXT_PRIMARY))
                    .build(),
            )
            .build()

        bodyColumn
            .addContent(
                LayoutElementBuilders.Spacer.Builder()
                    .setHeight(DimensionBuilders.dp(6f))
                    .build(),
            )
            .addContent(buttonRow)
    }

    val primaryLayoutBuilder = PrimaryLayout.Builder(deviceParameters)
        .setResponsiveContentInsetEnabled(true)
        .setContent(bodyColumn.build())

    if (!model.connected) {
        val syncClickable = ModifiersBuilders.Clickable.Builder()
            .setId(ACTION_REQUEST_SYNC)
            .setOnClick(ActionBuilders.LoadAction.Builder().build())
            .build()
        primaryLayoutBuilder.setPrimaryChipContent(
            CompactChip.Builder(
                context,
                context.getString(R.string.wear_action_sync),
                syncClickable,
                deviceParameters,
            ).setChipColors(ChipColors(COLOR_CHIP_SURFACE, COLOR_TEXT_PRIMARY))
                .build(),
        )
    }

    return primaryLayoutBuilder.build()
}

private const val COLOR_TEXT_PRIMARY = 0xFFF3F6FA.toInt()
private const val COLOR_TEXT_SECONDARY = 0xFFB6C0D0.toInt()
private const val COLOR_ONLINE = 0xFF4CAF50.toInt()
private const val COLOR_AWAY = 0xFFCC7A00.toInt()
private const val COLOR_OFFLINE = 0xFF8C97A8.toInt()
private const val COLOR_VOICE_LIVE = 0xFF238650.toInt()
private const val COLOR_MUTED = 0xFF5A6577.toInt()
private const val COLOR_CHIP_SURFACE = 0xFF283142.toInt()
private const val COLOR_CHIP_DISABLED = 0xFF1E2430.toInt()

/**
 * Wear OS Tile showing Second Life connection status, current region, online friends count,
 * unread IM count, and one-tap buttons for Voice Mute and Away toggle.
 */
class LinkpointTileService : TileService() {
    override fun onTileRequest(
        requestParams: RequestBuilders.TileRequest,
    ): ListenableFuture<TileBuilders.Tile> {
        val clickableId = requestParams.currentState.lastClickableId
        resolveTileCommand(clickableId)?.let { command ->
            WearCommandSender.send(this, command)
        }

        val snapshot = WearPresenceStore.read(this)
        val model = mapWearTileModel(snapshot)
        val layout = buildLinkpointTileLayout(this, model, requestParams.deviceConfiguration)

        val timeline = TimelineBuilders.Timeline.Builder()
            .addTimelineEntry(
                TimelineBuilders.TimelineEntry.Builder()
                    .setLayout(LayoutElementBuilders.Layout.Builder().setRoot(layout).build())
                    .build(),
            )
            .build()

        val tile = TileBuilders.Tile.Builder()
            .setResourcesVersion(TILE_RESOURCES_VERSION)
            .setTileTimeline(timeline)
            .build()

        return ImmediateListenableFuture(tile)
    }

    override fun onTileResourcesRequest(
        requestParams: RequestBuilders.ResourcesRequest,
    ): ListenableFuture<ResourceBuilders.Resources> = ImmediateListenableFuture(
        ResourceBuilders.Resources.Builder()
            .setVersion(TILE_RESOURCES_VERSION)
            .build(),
    )
}

private class ImmediateListenableFuture<T>(private val value: T) : ListenableFuture<T> {
    override fun cancel(mayInterruptIfRunning: Boolean): Boolean = false

    override fun isCancelled(): Boolean = false

    override fun isDone(): Boolean = true

    override fun get(): T = value

    override fun get(timeout: Long, unit: TimeUnit): T = value

    override fun addListener(listener: Runnable, executor: Executor) {
        executor.execute(listener)
    }
}
