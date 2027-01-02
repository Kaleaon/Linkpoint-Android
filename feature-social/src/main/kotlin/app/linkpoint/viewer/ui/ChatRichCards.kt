package app.linkpoint.viewer.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import app.linkpoint.core.model.LureResponseStatus
import app.linkpoint.core.model.PendingOffer
import app.linkpoint.core.net.MapBlockInfo
import app.linkpoint.core.tools.MapTiles
import app.linkpoint.core.tools.SlurlDestination
import app.linkpoint.viewer.data.MapTileLoader
import app.linkpoint.viewer.theme.ContainerTone
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalHighContrastEnabled
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.theme.themedBorderTint
import app.linkpoint.viewer.theme.themedSubtleContainerTint
import app.linkpoint.viewer.theme.themedSurfaceTint
import app.linkpoint.viewer.ui.components.AdaptiveActionButtonGroup
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedStatusBadge
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.resolveThemedCardRuleAwareHorizontalPadding
import app.linkpoint.viewer.ui.components.resolveThemedDividerStyle
import app.linkpoint.viewer.ui.components.themedBorder
import java.util.Locale
import app.linkpoint.feature.social.R as FeatureSocialR
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

@Composable
private fun LandmarkMapFallbackPanel(
    maturityLabel: String?,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val hatchColor = cs.themedBorderTint(cs.outlineVariant, alpha = 0.22f)
    Column(
        modifier = modifier
            .fillMaxSize()
            .clipToBounds()
            .background(cs.surfaceContainerLow)
            .drawBehind {
                val step = 7.dp.toPx()
                val stroke = 1.dp.toPx()
                var offset = -size.height
                while (offset < size.width + size.height) {
                    drawLine(
                        color = hatchColor,
                        start = Offset(offset, size.height),
                        end = Offset(offset + size.height, 0f),
                        strokeWidth = stroke,
                    )
                    offset += step
                }
            }
            .padding(horizontal = LocalLinkpointDensity.current.compactSpacing, vertical = LocalLinkpointDensity.current.menuItemVerticalPadding)
            .testTag("landmark_card_fallback_panel"),
        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(
            imageVector = LinkpointIcons.World.LocationPlace,
            contentDescription = null,
            tint = cs.primary,
            modifier = Modifier.size(22.dp),
        )
        if (maturityLabel != null) {
            Text(
                text = maturityLabel.uppercase(Locale.getDefault()),
                style = MaterialTheme.typography.labelSmall,
                color = cs.onSurfaceVariant,
                textAlign = TextAlign.Center,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.testTag("landmark_card_fallback_rating"),
            )
        }
    }
}

@Composable
fun LandmarkCard(
    destination: SlurlDestination,
    onTeleport: () -> Unit,
    onViewOnMap: () -> Unit,
    onSave: () -> Unit,
    modifier: Modifier = Modifier,
    isConnected: Boolean = true,
    isSaved: Boolean = false,
    regionBlock: MapBlockInfo? = null,
    mapServerUrl: String? = null,
    mapTileLoader: MapTileLoader? = null,
) {
    val look = LocalLinkpointLook.current
    val maturityKind = remember(regionBlock) { landmarkMaturityRatingKind(regionBlock) }
    val maturityLabel = maturityKind?.let { localizedRegionRatingLabel(it) }
    val regionBlockX = regionBlock?.x
    val regionBlockY = regionBlock?.y
    val tileUrl = remember(regionBlockX, regionBlockY, mapServerUrl) {
        regionBlock?.let { MapTiles.tileUrl(it.x, it.y, mapServerUrl) }
    }
    val liveAvatarCount = remember(regionBlock) {
        if (regionBlock != null && MapTiles.isBlockOnline(regionBlock)) {
            regionBlock.agents.coerceAtLeast(0)
        } else {
            null
        }
    }
    val coordinatesText = "${destination.x}, ${destination.y}, ${destination.z}"
    val avatarsLabel = liveAvatarCount?.let { count ->
        pluralStringResource(FeatureSocialR.plurals.social_chat_landmark_avatars, count, count)
    }

    val fontScale = currentEffectiveFontScale()
    ThemedSurface(
        role = ThemedSurfaceRole.CARD,
        modifier = modifier
            .fillMaxWidth()
            .testTag("chat_landmark_card"),
    ) {
        val cs = MaterialTheme.colorScheme
        val dividerStyle = resolveThemedDividerStyle(
            look = look,
            highContrast = LocalHighContrastEnabled.current,
        )
        Layout(
            modifier = Modifier.fillMaxWidth(),
            content = {
                Box(
                    modifier = Modifier.testTag("landmark_card_preview_panel"),
                ) {
                    if (tileUrl != null && mapTileLoader != null) {
                        MapTileImage(
                            tileUrl = tileUrl,
                            mapTileLoader = mapTileLoader,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .fillMaxSize()
                                .testTag("landmark_card_map_tile"),
                            fallback = {
                                LandmarkMapFallbackPanel(maturityLabel = maturityLabel)
                            },
                        )
                    } else {
                        LandmarkMapFallbackPanel(maturityLabel = maturityLabel)
                    }
                }
                Box(
                    modifier = Modifier
                        .background(dividerStyle.color)
                        .testTag("landmark_card_divider"),
                )
                Column(
                    modifier = Modifier.padding(
                        horizontal = resolveThemedCardRuleAwareHorizontalPadding(
                            look = LocalLinkpointLook.current,
                            defaultHorizontal = look.densityTokens.cardPadding,
                        ),
                        vertical = look.densityTokens.cardPadding,
                    ),
                    verticalArrangement = Arrangement.spacedBy(look.densityTokens.listSpacing),
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(look.densityTokens.microSpacing),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
                        ) {
                            Text(
                                text = destination.region,
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = cs.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            if (maturityLabel != null) {
                                Text(
                                    text = maturityLabel,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = cs.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier
                                        .clip(LocalLinkpointLook.current.badgeShape)
                                        .background(cs.surfaceContainerLow)
                                        .themedBorder(role = ThemedSurfaceRole.BADGE)
                                        .padding(horizontal = look.densityTokens.compactSpacing, vertical = 2.dp)
                                        .testTag("landmark_card_maturity_badge"),
                                )
                            }
                        }
                        Text(
                            text = buildAnnotatedString {
                                append(coordinatesText)
                                if (avatarsLabel != null) {
                                    append(" · ")
                                    withStyle(
                                        SpanStyle(
                                            color = cs.primary,
                                            fontWeight = FontWeight.Medium,
                                        ),
                                    ) {
                                        append(avatarsLabel)
                                    }
                                }
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = cs.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.testTag("landmark_card_metadata"),
                        )
                    }
                    ThemedFlowActionRow(
                        horizontalSpacing = 6.dp,
                        verticalSpacing = 6.dp,
                    ) {
                        ThemedButton(
                            onClick = onTeleport,
                            enabled = isConnected,
                            contentPadding = PaddingValues(horizontal = look.densityTokens.textButtonHorizontalPadding, vertical = look.densityTokens.compactSpacing),
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("landmark_card_teleport"),
                        ) {
                            Text(text = stringResource(FeatureSocialR.string.social_info_teleport))
                        }
                        ThemedButton(
                            onClick = onViewOnMap,
                            variant = ThemedButtonVariant.OUTLINED,
                            contentPadding = PaddingValues(horizontal = look.densityTokens.textButtonHorizontalPadding, vertical = look.densityTokens.compactSpacing),
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("landmark_card_view_map"),
                        ) {
                            Text(text = stringResource(FeatureSocialR.string.social_chat_landmark_view_map))
                        }
                        ThemedButton(
                            onClick = onSave,
                            variant = ThemedButtonVariant.OUTLINED,
                            enabled = !isSaved,
                            colors = if (isSaved) {
                                ButtonDefaults.outlinedButtonColors(
                                    containerColor = cs.themedSubtleContainerTint(ContainerTone.PRIMARY),
                                    contentColor = cs.primary,
                                    disabledContainerColor = cs.themedSubtleContainerTint(ContainerTone.PRIMARY),
                                    disabledContentColor = cs.primary,
                                )
                            } else {
                                null
                            },
                            border = if (isSaved) look.borderStroke(color = cs.primary, width = 1.dp, enforceContrast = false) else null,
                            contentPadding = PaddingValues(horizontal = look.densityTokens.textButtonHorizontalPadding, vertical = look.densityTokens.compactSpacing),
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("landmark_card_save"),
                        ) {
                            if (isSaved) {
                                Icon(
                                    imageVector = LinkpointIcons.Status.Confirm,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp),
                                )
                                Spacer(modifier = Modifier.width(look.densityTokens.microSpacing))
                            }
                            Text(
                                text = stringResource(
                                    if (isSaved) FeatureSocialR.string.social_chat_landmark_saved else FeatureSocialR.string.social_chat_landmark_save,
                                ),
                            )
                        }
                    }
                }
            },
        ) { measurables, constraints ->
            measureAdaptivePreviewCard(
                measurables = measurables,
                constraints = constraints,
                fontScale = fontScale,
                dividerThickness = dividerStyle.thickness,
            )
        }
    }
}

@Composable
fun LureCard(
    lure: PendingOffer.Lure,
    onAccept: () -> Unit,
    onDecline: () -> Unit,
    modifier: Modifier = Modifier,
    isConnected: Boolean = true,
    status: LureResponseStatus = LureResponseStatus.PENDING,
) {
    val cs = MaterialTheme.colorScheme
    val residentFallback = stringResource(UiComponentsR.string.notif_fallback_resident)
    val embeddedDest = remember(lure.text) { extractSlurlDestinations(lure.text).firstOrNull() }
    val subtitle = embeddedDest?.toDisplayLabel()
        ?: stringResource(FeatureSocialR.string.social_chat_lure_from, lure.fromName.ifBlank { residentFallback })
    val accentBarColor = when (status) {
        LureResponseStatus.PENDING -> cs.secondary
        LureResponseStatus.ACCEPTED -> cs.primary
        LureResponseStatus.DECLINED -> cs.outlineVariant
    }
    val iconContainerColor = when (status) {
        LureResponseStatus.PENDING -> cs.themedSurfaceTint(cs.secondary, alpha = 0.16f)
        LureResponseStatus.ACCEPTED -> cs.themedSurfaceTint(cs.primary, alpha = 0.16f)
        LureResponseStatus.DECLINED -> cs.surfaceContainerHigh
    }
    val iconTint = when (status) {
        LureResponseStatus.PENDING -> cs.secondary
        LureResponseStatus.ACCEPTED -> cs.primary
        LureResponseStatus.DECLINED -> cs.onSurfaceVariant
    }
    val titleColor = when (status) {
        LureResponseStatus.PENDING -> cs.secondary
        LureResponseStatus.ACCEPTED -> cs.primary
        LureResponseStatus.DECLINED -> cs.onSurfaceVariant
    }

    ThemedCard(
        modifier = modifier
            .fillMaxWidth()
            .testTag("chat_lure_card_${lure.id}"),
        accentBarColor = accentBarColor,
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            ) {
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(LocalLinkpointLook.current.tileShape)
                        .background(iconContainerColor),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = LinkpointIcons.World.Compass,
                        contentDescription = null,
                        tint = iconTint,
                        modifier = Modifier.size(20.dp),
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(FeatureSocialR.string.social_chat_teleport_offer),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = titleColor,
                    )
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = contentCs.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                when (status) {
                    LureResponseStatus.ACCEPTED -> {
                        ThemedStatusBadge(
                            label = stringResource(FeatureSocialR.string.social_chat_lure_status_accepted),
                            icon = LinkpointIcons.Status.Confirm,
                            tone = StatusBadgeTone.PRIMARY,
                            modifier = Modifier.testTag("lure_card_status_${lure.id}"),
                        )
                    }

                    LureResponseStatus.DECLINED -> {
                        ThemedStatusBadge(
                            label = stringResource(FeatureSocialR.string.social_chat_lure_status_declined),
                            icon = LinkpointIcons.Action.Close,
                            tone = StatusBadgeTone.NEUTRAL,
                            modifier = Modifier.testTag("lure_card_status_${lure.id}"),
                        )
                    }

                    LureResponseStatus.PENDING -> Unit
                }
            }
            if (lure.text.isNotBlank()) {
                ThemedSurface(
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = "\"${lure.text.trim()}\"",
                        style = MaterialTheme.typography.bodyMedium,
                        color = contentCs.onSurface,
                        modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.listSpacing, vertical = LocalLinkpointDensity.current.menuItemVerticalPadding),
                    )
                }
            }
            if (status == LureResponseStatus.PENDING) {
                AdaptiveActionButtonGroup(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalSpacing = LocalLinkpointLook.current.densityTokens.listSpacing,
                ) { itemModifier ->
                    ThemedButton(
                        onClick = onAccept,
                        enabled = isConnected,
                        modifier = itemModifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("lure_card_accept_${lure.id}"),
                    ) {
                        Text(stringResource(FeatureSocialR.string.social_chat_accept))
                    }
                    ThemedButton(
                        onClick = onDecline,
                        variant = ThemedButtonVariant.OUTLINED,
                        enabled = isConnected,
                        modifier = itemModifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("lure_card_decline_${lure.id}"),
                    ) {
                        Text(stringResource(FeatureSocialR.string.social_chat_decline))
                    }
                }
                if (!isConnected) {
                    Text(
                        text = stringResource(FeatureSocialR.string.social_chat_lure_offline_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = contentCs.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("lure_card_offline_hint_${lure.id}"),
                    )
                }
            }
        }
    }
}
