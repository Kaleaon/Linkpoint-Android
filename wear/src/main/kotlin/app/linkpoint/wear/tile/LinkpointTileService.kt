package app.linkpoint.wear.tile

import android.content.Context
import androidx.annotation.ColorInt
import androidx.annotation.StringRes
import androidx.wear.protolayout.ActionBuilders
import androidx.wear.protolayout.ColorBuilders
import androidx.wear.protolayout.DeviceParametersBuilders
import androidx.wear.protolayout.DimensionBuilders
import androidx.wear.protolayout.LayoutElementBuilders
import androidx.wear.protolayout.ModifiersBuilders
import androidx.wear.protolayout.ResourceBuilders
import androidx.wear.protolayout.TimelineBuilders
import androidx.wear.protolayout.material3.ButtonColors
import androidx.wear.protolayout.material3.Typography
import androidx.wear.protolayout.material3.compactButton
import androidx.wear.protolayout.material3.materialScope
import androidx.wear.protolayout.material3.primaryLayout
import androidx.wear.protolayout.material3.text
import androidx.wear.protolayout.material3.textEdgeButton
import androidx.wear.protolayout.modifiers.LayoutModifier
import androidx.wear.protolayout.modifiers.contentDescription
import androidx.wear.protolayout.types.LayoutColor
import androidx.wear.protolayout.types.LayoutString
import androidx.wear.tiles.RequestBuilders
import androidx.wear.tiles.TileBuilders
import androidx.wear.tiles.TileService
import app.linkpoint.core.tools.PresenceStatus
import app.linkpoint.core.wear.WearColorVisionMode
import app.linkpoint.core.wear.WearCommand
import app.linkpoint.core.wear.WearPresenceSnapshot
import app.linkpoint.wear.R
import app.linkpoint.wear.data.WearCommandResult
import app.linkpoint.wear.data.WearCommandSender
import app.linkpoint.wear.data.WearPresenceStore
import app.linkpoint.wear.locale.WearLocaleHelper
import app.linkpoint.wear.ui.WearChromeStyle
import app.linkpoint.wear.ui.WearLayoutPackMode
import app.linkpoint.wear.ui.WearMainActivity
import app.linkpoint.wear.ui.WearSnapshotFreshness
import app.linkpoint.wear.ui.WearSnapshotFreshnessTier
import app.linkpoint.wear.ui.WearSpacingTokens
import app.linkpoint.wear.ui.WearStatusPalette
import app.linkpoint.wear.ui.evaluateWearSnapshotFreshness
import app.linkpoint.wear.ui.formatWearSnapshotFreshnessCue
import app.linkpoint.wear.ui.isolateWearDynamicName
import app.linkpoint.wear.ui.wearProtoLayoutColorScheme
import com.google.common.util.concurrent.ListenableFuture
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executor
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

internal const val TILE_RESOURCES_VERSION = "2"
internal const val TILE_ICON_VOICE_ID = "ic_wear_tile_action_voice"
internal const val TILE_ICON_AWAY_ID = "ic_wear_tile_action_away"
internal const val TILE_ICON_CAMERA_ID = "ic_wear_tile_action_camera"
internal const val TILE_ICON_SYNC_ID = "ic_wear_tile_action_sync"
internal const val ACTION_TOGGLE_VOICE_MUTE = "linkpoint_tile_toggle_voice_mute"
internal const val ACTION_TOGGLE_AWAY = "linkpoint_tile_toggle_away"
internal const val ACTION_REQUEST_SYNC = "linkpoint_tile_request_sync"
internal const val ACTION_CAPTURE_SNAPSHOT = "linkpoint_tile_capture_snapshot"
internal const val ACTION_OPEN_COMPANION = "linkpoint_tile_open_companion"

/** Pure, JVM-testable view model for [LinkpointTileService]. */
internal data class WearTileUiModel(
    val connected: Boolean,
    val regionName: String?,
    @param:StringRes val statusLabelRes: Int,
    @param:ColorInt val statusColorArgb: Int,
    val onlineFriendsCount: Int,
    val unreadImCount: Int,
    val pendingOffersCount: Int = 0,
    val voiceActive: Boolean,
    val voiceMuted: Boolean,
    val isAway: Boolean,
    @param:StringRes val voiceActionLabelRes: Int,
    @param:StringRes val awayActionLabelRes: Int,
    @param:StringRes val feedbackMessageRes: Int? = null,
    val feedbackIsError: Boolean = false,
    val paletteKey: String = "",
    val layoutPackKey: String = "",
    val highContrast: Boolean = false,
    val colorVisionMode: WearColorVisionMode = WearColorVisionMode.OFF,
    val freshness: WearSnapshotFreshness = WearSnapshotFreshness(
        tier = WearSnapshotFreshnessTier.EMPTY,
        ageMs = 0L,
    ),
)

internal fun mapWearTileModel(
    snapshot: WearPresenceSnapshot,
    commandResult: WearCommandResult? = null,
    pendingOffersCount: Int = 0,
    nowMs: Long = System.currentTimeMillis(),
): WearTileUiModel {
    val norm = snapshot.normalized()
    val palette = WearStatusPalette.resolve(
        paletteKey = norm.paletteKey,
        highContrast = norm.highContrast,
        colorVisionMode = norm.colorVisionMode,
    )
    val freshness = evaluateWearSnapshotFreshness(updatedAtMs = norm.updatedAtMs, nowMs = nowMs)
    val (feedbackMessageRes, feedbackIsError) = when (commandResult) {
        null -> null to false
        WearCommandResult.Sent -> R.string.wear_command_sent to false
        WearCommandResult.NoConnectedPhone -> R.string.wear_command_error_no_phone to true
        is WearCommandResult.Failed -> R.string.wear_command_error_failed to true
    }

    if (!norm.connected) {
        return WearTileUiModel(
            connected = false,
            regionName = null,
            statusLabelRes = R.string.wear_presence_offline,
            statusColorArgb = palette.statusArgb(connected = false, presenceStatus = PresenceStatus.ONLINE),
            onlineFriendsCount = 0,
            unreadImCount = 0,
            pendingOffersCount = 0,
            voiceActive = false,
            voiceMuted = false,
            isAway = false,
            voiceActionLabelRes = R.string.wear_voice_off,
            awayActionLabelRes = R.string.wear_action_away,
            feedbackMessageRes = feedbackMessageRes,
            feedbackIsError = feedbackIsError,
            paletteKey = norm.paletteKey,
            layoutPackKey = norm.layoutPackKey,
            highContrast = norm.highContrast,
            colorVisionMode = norm.colorVisionMode,
            freshness = freshness,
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
        statusColorArgb = palette.statusArgb(connected = true, presenceStatus = norm.presenceStatus),
        onlineFriendsCount = norm.onlineFriendsCount,
        unreadImCount = norm.unreadImCount,
        pendingOffersCount = pendingOffersCount.coerceAtLeast(0),
        voiceActive = norm.voiceActive,
        voiceMuted = norm.voiceMuted,
        isAway = norm.isAway,
        voiceActionLabelRes = voiceRes,
        awayActionLabelRes = awayRes,
        feedbackMessageRes = feedbackMessageRes,
        feedbackIsError = feedbackIsError,
        paletteKey = norm.paletteKey,
        layoutPackKey = norm.layoutPackKey,
        highContrast = norm.highContrast,
        colorVisionMode = norm.colorVisionMode,
        freshness = freshness,
    )
}

internal fun resolveTileCommand(clickableId: String?): WearCommand? = when (clickableId) {
    ACTION_TOGGLE_VOICE_MUTE -> WearCommand.ToggleVoiceMute
    ACTION_TOGGLE_AWAY -> WearCommand.ToggleAway
    ACTION_REQUEST_SYNC -> WearCommand.RequestSync
    ACTION_CAPTURE_SNAPSHOT -> WearCommand.CaptureSnapshot(countdownSeconds = 0)
    else -> null
}

internal fun buildLinkpointTileLayout(
    context: Context,
    model: WearTileUiModel,
    deviceParameters: DeviceParametersBuilders.DeviceParameters,
): LayoutElementBuilders.LayoutElement {
    val palette = WearStatusPalette.resolve(
        paletteKey = model.paletteKey,
        highContrast = model.highContrast,
        colorVisionMode = model.colorVisionMode,
    )
    val chrome = WearChromeStyle.resolve(model.layoutPackKey, palette)
    val tileCornerRadius = when (chrome.mode) {
        WearLayoutPackMode.RULE_RAIL -> WearSpacingTokens.TileRuleRailCornerRadius
        WearLayoutPackMode.LCARS, WearLayoutPackMode.DEFAULT -> WearSpacingTokens.TilePillCornerRadius
    }
    val tileCorner = ModifiersBuilders.Corner.Builder()
        .setRadius(tileCornerRadius)
        .build()
    val isEmptyState = !model.connected && model.freshness.tier == WearSnapshotFreshnessTier.EMPTY
    val rawStatusText = context.getString(model.statusLabelRes)
    val statusText = if (chrome.uppercaseTrackedHeaders) {
        rawStatusText.uppercase(Locale.getDefault())
    } else {
        rawStatusText
    }
    val regionTitle = when {
        model.connected -> model.regionName?.let { isolateWearDynamicName(it) }
            ?: context.getString(R.string.wear_region_unknown)

        isEmptyState -> context.getString(R.string.wear_tile_empty_headline)

        else -> context.getString(R.string.wear_presence_offline)
    }

    val statusColor = model.statusColorArgb

    val feedbackRes = model.feedbackMessageRes
    val metricsLine: String
    val metricsColor: Int
    if (feedbackRes != null) {
        metricsLine = context.getString(feedbackRes)
        metricsColor = if (model.feedbackIsError) {
            palette.errorArgb
        } else {
            palette.positiveArgb
        }
    } else if (model.connected) {
        val friends = context.resources.getQuantityString(
            R.plurals.wear_friends_count,
            model.onlineFriendsCount,
            model.onlineFriendsCount,
        )
        val parts = mutableListOf(friends)
        if (model.unreadImCount > 0) {
            val _ = parts.add(
                context.resources.getQuantityString(
                    R.plurals.wear_unread_im_count,
                    model.unreadImCount,
                    model.unreadImCount,
                ),
            )
        }
        if (model.pendingOffersCount > 0) {
            val _ = parts.add(
                context.resources.getQuantityString(
                    R.plurals.wear_tile_offers_count,
                    model.pendingOffersCount,
                    model.pendingOffersCount,
                ),
            )
        }
        metricsLine = parts.joinToString(" · ")
        metricsColor = palette.textSecondaryArgb
    } else if (isEmptyState) {
        metricsLine = context.getString(R.string.wear_tile_empty_body)
        metricsColor = palette.textSecondaryArgb
    } else {
        metricsLine = context.getString(R.string.wear_status_disconnected_hint)
        metricsColor = palette.textSecondaryArgb
    }

    val openCompanionAction = ActionBuilders.LaunchAction.Builder()
        .setAndroidActivity(
            ActionBuilders.AndroidActivity.Builder()
                .setPackageName(context.packageName)
                .setClassName(WearMainActivity::class.java.name)
                .build(),
        )
        .build()
    val openCompanionClickable = ModifiersBuilders.Clickable.Builder()
        .setId(ACTION_OPEN_COMPANION)
        .setOnClick(openCompanionAction)
        .build()

    return materialScope(
        context = context,
        deviceConfiguration = deviceParameters,
        allowDynamicTheme = false,
        defaultColorScheme = wearProtoLayoutColorScheme(palette),
    ) {
        val freshnessCue = formatWearSnapshotFreshnessCue(context, model.freshness)
        val inlineFreshness = freshnessCue != null && model.freshness.tier != WearSnapshotFreshnessTier.STALE
        val statusRow: LayoutElementBuilders.LayoutElement = if (inlineFreshness) {
            val freshnessColor = if (model.freshness.tier == WearSnapshotFreshnessTier.AGING) {
                palette.awayArgb
            } else {
                palette.positiveArgb
            }
            LayoutElementBuilders.Row.Builder()
                .setVerticalAlignment(LayoutElementBuilders.VERTICAL_ALIGN_CENTER)
                .addContent(
                    text(
                        text = LayoutString(statusText),
                        typography = Typography.LABEL_SMALL,
                        color = LayoutColor(statusColor),
                        maxLines = 1,
                    ),
                )
                .addContent(
                    text(
                        text = LayoutString(" · "),
                        typography = Typography.LABEL_SMALL,
                        color = LayoutColor(palette.textSecondaryArgb),
                        maxLines = 1,
                    ),
                )
                .addContent(
                    text(
                        text = LayoutString(freshnessCue),
                        typography = Typography.LABEL_SMALL,
                        color = LayoutColor(freshnessColor),
                        maxLines = 1,
                    ),
                )
                .build()
        } else {
            text(
                text = LayoutString(statusText),
                typography = Typography.LABEL_SMALL,
                color = LayoutColor(statusColor),
                maxLines = 1,
            )
        }

        val headerBlockBuilder = LayoutElementBuilders.Column.Builder()
            .setWidth(DimensionBuilders.expand())
            .setHorizontalAlignment(LayoutElementBuilders.HORIZONTAL_ALIGN_CENTER)
            .setModifiers(
                ModifiersBuilders.Modifiers.Builder()
                    .setClickable(openCompanionClickable)
                    .build(),
            )
            .addContent(statusRow)
            .addContent(
                text(
                    text = LayoutString(regionTitle),
                    typography = Typography.TITLE_MEDIUM,
                    color = LayoutColor(palette.textPrimaryArgb),
                    maxLines = 1,
                ),
            )
            .apply {
                when (chrome.mode) {
                    WearLayoutPackMode.RULE_RAIL -> {
                        val _ = addContent(
                            LayoutElementBuilders.Box.Builder()
                                .setWidth(WearSpacingTokens.TileRuleRailHairlineWidth)
                                .setHeight(WearSpacingTokens.TileRuleRailHairlineThickness)
                                .setModifiers(
                                    ModifiersBuilders.Modifiers.Builder()
                                        .setBackground(
                                            ModifiersBuilders.Background.Builder()
                                                .setColor(ColorBuilders.argb(palette.outlineArgb))
                                                .build(),
                                        )
                                        .build(),
                                )
                                .build(),
                        )
                    }

                    WearLayoutPackMode.LCARS -> {
                        val lcarsBarCorner = ModifiersBuilders.Corner.Builder()
                            .setRadius(WearSpacingTokens.TileLcarsAccentBarCornerRadius)
                            .build()
                        val _ = addContent(
                            LayoutElementBuilders.Box.Builder()
                                .setWidth(WearSpacingTokens.TileLcarsAccentBarWidth)
                                .setHeight(WearSpacingTokens.TileLcarsAccentBarHeight)
                                .setModifiers(
                                    ModifiersBuilders.Modifiers.Builder()
                                        .setBackground(
                                            ModifiersBuilders.Background.Builder()
                                                .setColor(ColorBuilders.argb(palette.primaryArgb))
                                                .setCorner(lcarsBarCorner)
                                                .build(),
                                        )
                                        .build(),
                                )
                                .build(),
                        )
                    }

                    WearLayoutPackMode.DEFAULT -> Unit
                }
            }
            .addContent(
                text(
                    text = LayoutString(metricsLine),
                    typography = Typography.BODY_SMALL,
                    color = LayoutColor(metricsColor),
                    maxLines = 1,
                ),
            )

        if (freshnessCue != null && model.freshness.tier == WearSnapshotFreshnessTier.STALE) {
            val staleBadge = LayoutElementBuilders.Box.Builder()
                .setVerticalAlignment(LayoutElementBuilders.VERTICAL_ALIGN_CENTER)
                .setHorizontalAlignment(LayoutElementBuilders.HORIZONTAL_ALIGN_CENTER)
                .setModifiers(
                    ModifiersBuilders.Modifiers.Builder()
                        .setBackground(
                            ModifiersBuilders.Background.Builder()
                                .setColor(ColorBuilders.argb(palette.dangerArgb))
                                .setCorner(tileCorner)
                                .build(),
                        )
                        .apply {
                            if (chrome.isRuleRail) {
                                val _ = setBorder(
                                    ModifiersBuilders.Border.Builder()
                                        .setWidth(WearSpacingTokens.TileRuleRailHairlineThickness)
                                        .setColor(ColorBuilders.argb(palette.outlineArgb))
                                        .build(),
                                )
                            }
                        }
                        .setPadding(
                            ModifiersBuilders.Padding.Builder()
                                .setStart(WearSpacingTokens.TilePillHorizontalPadding)
                                .setEnd(WearSpacingTokens.TilePillHorizontalPadding)
                                .setTop(WearSpacingTokens.TilePillVerticalPadding)
                                .setBottom(WearSpacingTokens.TilePillVerticalPadding)
                                .build(),
                        )
                        .build(),
                )
                .addContent(
                    text(
                        text = LayoutString(freshnessCue),
                        typography = Typography.LABEL_SMALL,
                        color = LayoutColor(palette.onDangerArgb),
                        maxLines = 1,
                    ),
                )
                .build()
            val _ = headerBlockBuilder.addContent(staleBadge)
        }

        val bodyColumn = LayoutElementBuilders.Column.Builder()
            .setWidth(DimensionBuilders.expand())
            .setHorizontalAlignment(LayoutElementBuilders.HORIZONTAL_ALIGN_CENTER)
            .addContent(headerBlockBuilder.build())

        if (model.connected) {
            val useIconOnlyQuickActions =
                deviceParameters.screenWidthDp < WearSpacingTokens.BinaryActionStackThresholdDp ||
                    deviceParameters.fontScale >= 1.3f
            val voiceLabel = context.getString(model.voiceActionLabelRes)
            val voiceElement: LayoutElementBuilders.LayoutElement = if (model.voiceActive) {
                val voiceBg = if (model.voiceMuted) {
                    palette.voiceMutedArgb
                } else {
                    palette.voiceLiveArgb
                }
                val voiceFg = if (model.voiceMuted) {
                    palette.onVoiceMutedArgb
                } else {
                    palette.onVoiceLiveArgb
                }
                val voiceClickable = ModifiersBuilders.Clickable.Builder()
                    .setId(ACTION_TOGGLE_VOICE_MUTE)
                    .setOnClick(ActionBuilders.LoadAction.Builder().build())
                    .build()
                compactButton(
                    onClick = voiceClickable,
                    modifier = LayoutModifier.contentDescription(voiceLabel),
                    shape = if (chrome.isRuleRail) tileCorner else shapes.full,
                    iconContent = {
                        tileActionIcon(
                            resourceId = TILE_ICON_VOICE_ID,
                            tintColorArgb = voiceFg,
                        )
                    },
                    labelContent = if (useIconOnlyQuickActions) {
                        null
                    } else {
                        {
                            text(
                                text = LayoutString(voiceLabel),
                                maxLines = 1,
                            )
                        }
                    },
                    colors = ButtonColors(
                        containerColor = LayoutColor(voiceBg),
                        iconColor = LayoutColor(voiceFg),
                        labelColor = LayoutColor(voiceFg),
                    ),
                )
            } else {
                // Disabled voice pill intentionally omits any Clickable modifier so taps are ignored.
                LayoutElementBuilders.Box.Builder()
                    .setVerticalAlignment(LayoutElementBuilders.VERTICAL_ALIGN_CENTER)
                    .setHorizontalAlignment(LayoutElementBuilders.HORIZONTAL_ALIGN_CENTER)
                    .setModifiers(
                        ModifiersBuilders.Modifiers.Builder()
                            .setBackground(
                                ModifiersBuilders.Background.Builder()
                                    .setColor(ColorBuilders.argb(palette.chipDisabledArgb))
                                    .setCorner(tileCorner)
                                    .build(),
                            )
                            .apply {
                                if (chrome.isRuleRail) {
                                    val _ = setBorder(
                                        ModifiersBuilders.Border.Builder()
                                            .setWidth(WearSpacingTokens.TileRuleRailHairlineThickness)
                                            .setColor(ColorBuilders.argb(palette.outlineArgb))
                                            .build(),
                                    )
                                }
                            }
                            .setPadding(
                                ModifiersBuilders.Padding.Builder()
                                    .setStart(WearSpacingTokens.TilePillHorizontalPadding)
                                    .setEnd(WearSpacingTokens.TilePillHorizontalPadding)
                                    .setTop(WearSpacingTokens.TilePillVerticalPadding)
                                    .setBottom(WearSpacingTokens.TilePillVerticalPadding)
                                    .build(),
                            )
                            .build(),
                    )
                    .addContent(
                        LayoutElementBuilders.Row.Builder()
                            .setVerticalAlignment(LayoutElementBuilders.VERTICAL_ALIGN_CENTER)
                            .addContent(
                                tileActionIcon(
                                    resourceId = TILE_ICON_VOICE_ID,
                                    tintColorArgb = palette.textSecondaryArgb,
                                ),
                            )
                            .addContent(
                                LayoutElementBuilders.Spacer.Builder()
                                    .setWidth(WearSpacingTokens.TileActionIconGap)
                                    .build(),
                            )
                            .addContent(
                                text(
                                    text = LayoutString(context.getString(model.voiceActionLabelRes)),
                                    typography = Typography.LABEL_SMALL,
                                    color = LayoutColor(palette.textSecondaryArgb),
                                    maxLines = 1,
                                ),
                            )
                            .build(),
                    )
                    .build()
            }

            val awayBg = if (model.isAway) {
                palette.awayArgb
            } else {
                palette.chipSurfaceArgb
            }
            val awayFg = if (model.isAway) {
                palette.onAwayArgb
            } else {
                palette.textPrimaryArgb
            }

            val awayClickable = ModifiersBuilders.Clickable.Builder()
                .setId(ACTION_TOGGLE_AWAY)
                .setOnClick(ActionBuilders.LoadAction.Builder().build())
                .build()

            val awayLabel = context.getString(model.awayActionLabelRes)
            val awayElement = compactButton(
                onClick = awayClickable,
                modifier = LayoutModifier.contentDescription(awayLabel),
                shape = if (chrome.isRuleRail) tileCorner else shapes.full,
                iconContent = {
                    tileActionIcon(
                        resourceId = TILE_ICON_AWAY_ID,
                        tintColorArgb = awayFg,
                    )
                },
                labelContent = if (useIconOnlyQuickActions) {
                    null
                } else {
                    {
                        text(
                            text = LayoutString(awayLabel),
                            maxLines = 1,
                        )
                    }
                },
                colors = ButtonColors(
                    containerColor = LayoutColor(awayBg),
                    iconColor = LayoutColor(awayFg),
                    labelColor = LayoutColor(awayFg),
                ),
            )

            val quickActionsContainer: LayoutElementBuilders.LayoutElement = LayoutElementBuilders.Row.Builder()
                .setVerticalAlignment(LayoutElementBuilders.VERTICAL_ALIGN_CENTER)
                .addContent(voiceElement)
                .addContent(
                    LayoutElementBuilders.Spacer.Builder()
                        .setWidth(WearSpacingTokens.TileSpacer)
                        .build(),
                )
                .addContent(awayElement)
                .build()

            if (!useIconOnlyQuickActions) {
                val _ = bodyColumn.addContent(
                    LayoutElementBuilders.Spacer.Builder()
                        .setHeight(WearSpacingTokens.TileSpacer)
                        .build(),
                )
            }
            val _ = bodyColumn.addContent(quickActionsContainer)
        }

        primaryLayout(
            mainSlot = { bodyColumn.build() },
            bottomSlot = {
                val (bottomClickable, bottomLabelRes, bottomIconId) = when {
                    model.connected -> Triple(
                        ModifiersBuilders.Clickable.Builder()
                            .setId(ACTION_CAPTURE_SNAPSHOT)
                            .setOnClick(ActionBuilders.LoadAction.Builder().build())
                            .build(),
                        R.string.wear_action_shutter,
                        TILE_ICON_CAMERA_ID,
                    )

                    isEmptyState -> Triple(
                        openCompanionClickable,
                        R.string.wear_tile_action_open_companion,
                        TILE_ICON_SYNC_ID,
                    )

                    else -> Triple(
                        ModifiersBuilders.Clickable.Builder()
                            .setId(ACTION_REQUEST_SYNC)
                            .setOnClick(ActionBuilders.LoadAction.Builder().build())
                            .build(),
                        R.string.wear_action_sync,
                        TILE_ICON_SYNC_ID,
                    )
                }
                textEdgeButton(
                    onClick = bottomClickable,
                    colors = ButtonColors(
                        containerColor = LayoutColor(palette.chipSurfaceArgb),
                        iconColor = LayoutColor(palette.textPrimaryArgb),
                        labelColor = LayoutColor(palette.textPrimaryArgb),
                    ),
                ) {
                    LayoutElementBuilders.Row.Builder()
                        .setVerticalAlignment(LayoutElementBuilders.VERTICAL_ALIGN_CENTER)
                        .addContent(
                            tileActionIcon(
                                resourceId = bottomIconId,
                                tintColorArgb = palette.textPrimaryArgb,
                            ),
                        )
                        .addContent(
                            LayoutElementBuilders.Spacer.Builder()
                                .setWidth(WearSpacingTokens.TileActionIconGap)
                                .build(),
                        )
                        .addContent(
                            text(
                                text = LayoutString(context.getString(bottomLabelRes)),
                                maxLines = 1,
                            ),
                        )
                        .build()
                }
            },
        )
    }
}

internal fun handleLinkpointTileRequest(
    context: Context,
    clickableId: String?,
    deviceConfiguration: DeviceParametersBuilders.DeviceParameters,
): ListenableFuture<TileBuilders.Tile> {
    val command = resolveTileCommand(clickableId)
        ?: return ImmediateListenableFuture(buildLinkpointTile(context, deviceConfiguration, commandResult = null))

    val future = CompletableListenableFuture<TileBuilders.Tile>()
    WearCommandSender.sendAsync(context, command) { result ->
        future.complete(buildLinkpointTile(context, deviceConfiguration, commandResult = result))
    }
    return future
}

private fun buildLinkpointTile(
    context: Context,
    deviceConfiguration: DeviceParametersBuilders.DeviceParameters,
    commandResult: WearCommandResult?,
): TileBuilders.Tile {
    val snapshot = WearPresenceStore.read(context)
    val pendingOffers = WearPresenceStore.readPendingOffers(context)
    val localizedContext = WearLocaleHelper.createLocalizedContext(context, snapshot.appLanguageTag)
    val model = mapWearTileModel(
        snapshot = snapshot,
        commandResult = commandResult,
        pendingOffersCount = if (pendingOffers.connected) pendingOffers.totalCount else 0,
    )
    val layout = buildLinkpointTileLayout(localizedContext, model, deviceConfiguration)

    val timeline = TimelineBuilders.Timeline.Builder()
        .addTimelineEntry(
            TimelineBuilders.TimelineEntry.Builder()
                .setLayout(LayoutElementBuilders.Layout.Builder().setRoot(layout).build())
                .build(),
        )
        .build()

    return TileBuilders.Tile.Builder()
        .setResourcesVersion(TILE_RESOURCES_VERSION)
        .setTileTimeline(timeline)
        .build()
}

@Suppress("DEPRECATION")
private fun tileActionIcon(
    resourceId: String,
    @ColorInt tintColorArgb: Int,
): LayoutElementBuilders.Image = LayoutElementBuilders.Image.Builder()
    .setResourceId(resourceId)
    .setWidth(WearSpacingTokens.TileActionIconSize)
    .setHeight(WearSpacingTokens.TileActionIconSize)
    .setColorFilter(
        LayoutElementBuilders.ColorFilter.Builder()
            .setTint(ColorBuilders.argb(tintColorArgb))
            .build(),
    )
    .build()

internal fun buildLinkpointTileResources(): ResourceBuilders.Resources = ResourceBuilders.Resources.Builder()
    .setVersion(TILE_RESOURCES_VERSION)
    .addIdToImageMapping(
        TILE_ICON_VOICE_ID,
        ResourceBuilders.ImageResource.Builder()
            .setAndroidResourceByResId(
                ResourceBuilders.AndroidImageResourceByResId.Builder()
                    .setResourceId(R.drawable.ic_wear_tile_action_voice)
                    .build(),
            )
            .build(),
    )
    .addIdToImageMapping(
        TILE_ICON_AWAY_ID,
        ResourceBuilders.ImageResource.Builder()
            .setAndroidResourceByResId(
                ResourceBuilders.AndroidImageResourceByResId.Builder()
                    .setResourceId(R.drawable.ic_wear_tile_action_away)
                    .build(),
            )
            .build(),
    )
    .addIdToImageMapping(
        TILE_ICON_CAMERA_ID,
        ResourceBuilders.ImageResource.Builder()
            .setAndroidResourceByResId(
                ResourceBuilders.AndroidImageResourceByResId.Builder()
                    .setResourceId(R.drawable.ic_wear_tile_action_camera)
                    .build(),
            )
            .build(),
    )
    .addIdToImageMapping(
        TILE_ICON_SYNC_ID,
        ResourceBuilders.ImageResource.Builder()
            .setAndroidResourceByResId(
                ResourceBuilders.AndroidImageResourceByResId.Builder()
                    .setResourceId(R.drawable.ic_wear_tile_action_sync)
                    .build(),
            )
            .build(),
    )
    .build()

/**
 * Wear OS Tile showing Second Life connection status, current region, online friends count,
 * unread IM count, and one-tap buttons for Voice Mute and Away toggle.
 */
class LinkpointTileService : TileService() {
    override fun onTileRequest(
        requestParams: RequestBuilders.TileRequest,
    ): ListenableFuture<TileBuilders.Tile> = handleLinkpointTileRequest(
        context = WearLocaleHelper.createLocalizedContext(this, WearPresenceStore.read(this).appLanguageTag),
        clickableId = requestParams.currentState.lastClickableId,
        deviceConfiguration = requestParams.deviceConfiguration,
    )

    override fun onTileResourcesRequest(
        requestParams: RequestBuilders.ResourcesRequest,
    ): ListenableFuture<ResourceBuilders.Resources> = ImmediateListenableFuture(
        buildLinkpointTileResources(),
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

private class CompletableListenableFuture<T> : ListenableFuture<T> {
    private val lock = Any()
    private val latch = CountDownLatch(1)
    private val listeners = mutableListOf<Pair<Runnable, Executor>>()

    @Volatile
    private var completed = false
    private var result: T? = null

    fun complete(value: T) {
        val toRun: List<Pair<Runnable, Executor>>
        synchronized(lock) {
            if (completed) return
            result = value
            completed = true
            toRun = listeners.toList()
            listeners.clear()
        }
        latch.countDown()
        for ((listener, executor) in toRun) {
            executor.execute(listener)
        }
    }

    override fun cancel(mayInterruptIfRunning: Boolean): Boolean = false

    override fun isCancelled(): Boolean = false

    override fun isDone(): Boolean = completed

    override fun get(): T {
        latch.await()
        @Suppress("UNCHECKED_CAST")
        return result as T
    }

    override fun get(timeout: Long, unit: TimeUnit): T {
        if (!latch.await(timeout, unit)) {
            throw TimeoutException("Timed out waiting for tile request completion")
        }
        @Suppress("UNCHECKED_CAST")
        return result as T
    }

    override fun addListener(listener: Runnable, executor: Executor) {
        val runNow = synchronized(lock) {
            if (completed) {
                true
            } else {
                listeners += listener to executor
                false
            }
        }
        if (runNow) {
            executor.execute(listener)
        }
    }
}
