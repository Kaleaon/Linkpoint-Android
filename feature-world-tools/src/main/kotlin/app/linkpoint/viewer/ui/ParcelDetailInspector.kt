package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.ParcelFlags
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.audio.StreamStatus
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedStatusBadge
import app.linkpoint.viewer.ui.components.compactChromeAdaptiveVerticalScroll
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

@Composable
fun ParcelDetailInspector(
    host: ViewerHost,
    selectionState: NonWorldSplitSelectionState,
    modifier: Modifier = Modifier,
) {
    val densityTokens = LocalLinkpointLook.current.densityTokens
    val connState by host.session.state.collectAsStateWithLifecycle()
    val parcel by host.session.parcel.collectAsStateWithLifecycle()
    val region by host.session.region.collectAsStateWithLifecycle()
    val audioState by host.parcelAudio.state.collectAsStateWithLifecycle()
    val objectOwners by host.session.parcelObjectOwners.collectAsStateWithLifecycle()
    val activeHighlight by host.session.parcelObjectHighlight.collectAsStateWithLifecycle()
    val rlvaEnabled by host.rlvaEnabled.collectAsStateWithLifecycle()
    val rlvaRestrictions by host.session.rlvaRestrictions.collectAsStateWithLifecycle()
    val rlvaLandEditBlockReason = remember(rlvaEnabled, rlvaRestrictions) {
        host.session.rlvaLandEditBlockReason(rlvaEnabled = rlvaEnabled)
    }
    val privacy = rememberDetailInspectorPrivacyPolicy(host)
    val hiddenLocationLabel = stringResource(UiComponentsR.string.shell_root_location_hidden)
    val redactedResidentLabel = stringResource(UiComponentsR.string.social_people_radar_legend_resident)

    Column(
        modifier = modifier
            .fillMaxSize()
            .testTag("detail_inspector_parcel"),
    ) {
        val currentParcel = parcel
        if (selectionState.isDetailHydrating || (currentParcel == null && connState == ConnectionState.CONNECTING)) {
            DetailHydratingSkeleton()
            return@Column
        }
        if (currentParcel == null) {
            DetailEmptySummaryCard(
                message = stringResource(FeatureWorldToolsR.string.split_detail_empty_parcel),
                metrics = listOf(
                    stringResource(UiComponentsR.string.split_detail_label_region) to privacy.redactRegionName(
                        rawRegionName = region?.name,
                        hiddenFallback = hiddenLocationLabel,
                    ),
                ),
            )
            return@Column
        }

        val activeTabKey = selectionState.selectedParcelTabKey
        val activeTabLabel = stringResource(parcelDetailTabLabelRes(activeTabKey))
        val selectedOwner = selectionState.selectedParcelObjectOwnerId?.let { ownerId ->
            objectOwners.firstOrNull { it.ownerId == ownerId }
        }
        val knownNames = rememberResolvedAgentNames(
            host,
            currentParcel.ownerId.takeIf { privacy.canShowNameFor(it) },
            selectedOwner?.ownerId?.takeIf { privacy.canShowNameFor(it) },
        )
        val ownerText = privacy.redactResidentName(
            rawName = knownNames.resolveAgentName(currentParcel.ownerId, uuidFallback = true),
            avatarId = currentParcel.ownerId,
            fallback = redactedResidentLabel,
        )
        val parcelName = privacy.redactParcelName(
            rawParcelName = currentParcel.name,
            hiddenFallback = hiddenLocationLabel,
        )
        val parcelDescription = privacy.redactParcelDescription(currentParcel.description)
        val primText = remember(currentParcel.totalPrims, currentParcel.maxPrims) {
            val used = currentParcel.totalPrims?.let { LocaleFormatters.formatInteger(it) } ?: "—"
            val cap = currentParcel.maxPrims?.let { LocaleFormatters.formatInteger(it) } ?: "—"
            "$used / $cap"
        }
        val audioStreamText = privacy.redactParcelMusicUrl(
            rawMusicUrl = currentParcel.musicUrl,
            obscureMusic = currentParcel.obscureMusic,
            hiddenLabel = if (privacy.hideLocation) {
                hiddenLocationLabel
            } else {
                stringResource(FeatureWorldToolsR.string.parcel_audio_url_hidden)
            },
            noStreamLabel = stringResource(FeatureWorldToolsR.string.parcel_audio_no_stream),
        )
        val flagBadges = buildList {
            if ((currentParcel.parcelFlags and ParcelFlags.ALLOW_FLY) != 0L) {
                add(stringResource(FeatureWorldToolsR.string.world_parcel_flag_allow_fly))
            }
            if ((currentParcel.parcelFlags and ParcelFlags.CREATE_OBJECTS) != 0L) {
                add(stringResource(FeatureWorldToolsR.string.world_parcel_flag_create_objects))
            }
            if ((currentParcel.parcelFlags and ParcelFlags.ALLOW_OTHER_SCRIPTS) != 0L) {
                add(stringResource(FeatureWorldToolsR.string.world_parcel_flag_allow_other_scripts))
            }
            if ((currentParcel.parcelFlags and ParcelFlags.ALLOW_VOICE_CHAT) != 0L) {
                add(stringResource(FeatureWorldToolsR.string.world_parcel_flag_allow_voice_chat))
            }
            if ((currentParcel.parcelFlags and ParcelFlags.RESTRICT_PUSHOBJECT) != 0L) {
                add(stringResource(FeatureWorldToolsR.string.world_parcel_flag_restrict_pushobject))
            }
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .compactChromeAdaptiveVerticalScroll(),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.cardStackSpacing),
        ) {
            ThemedCard(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
                ) {
                    Text(
                        text = parcelName,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.testTag("detail_parcel_name"),
                    )
                    DetailMetadataRow(
                        label = stringResource(UiComponentsR.string.split_detail_label_type),
                        value = activeTabLabel,
                        modifier = Modifier.testTag("detail_parcel_active_tab"),
                    )
                    DetailMetadataRow(
                        label = stringResource(UiComponentsR.string.inventory_properties_owner),
                        value = ownerText,
                    )
                    DetailMetadataRow(
                        label = stringResource(FeatureWorldToolsR.string.split_detail_label_area),
                        value = "${LocaleFormatters.formatInteger(currentParcel.areaSqm)} m²",
                    )
                    DetailMetadataRow(
                        label = stringResource(FeatureWorldToolsR.string.split_detail_label_prims),
                        value = primText,
                    )
                    DetailMetadataRow(
                        label = stringResource(FeatureWorldToolsR.string.parcel_audio_stream_card_title),
                        value = audioStreamText,
                    )
                    if (parcelDescription.isNotBlank()) {
                        DetailMetadataRow(
                            label = stringResource(UiComponentsR.string.inventory_properties_description),
                            value = parcelDescription,
                        )
                    }
                    if (activeTabKey == "objects" && selectedOwner == null) {
                        DetailMetadataRow(
                            label = stringResource(FeatureWorldToolsR.string.enum_parcel_admin_tab_objects),
                            value = LocaleFormatters.formatInteger(objectOwners.size),
                        )
                    }
                    if (selectedOwner != null) {
                        val selectedOwnerLabel = privacy.redactResidentName(
                            rawName = knownNames.resolveAgentName(selectedOwner.ownerId, uuidFallback = true),
                            avatarId = selectedOwner.ownerId,
                            fallback = redactedResidentLabel,
                        )
                        val isOwnerHighlighted =
                            activeHighlight != null &&
                                activeHighlight?.returnType == app.linkpoint.core.model.ParcelReturnType.LIST &&
                                activeHighlight?.ownerIds == setOf(selectedOwner.ownerId)
                        val canManageParcel = host.session.canManageParcel(currentParcel)
                        ThemedHorizontalDivider()
                        DetailMetadataRow(
                            label = stringResource(UiComponentsR.string.inventory_properties_owner),
                            value = selectedOwnerLabel,
                        )
                        DetailMetadataRow(
                            label = stringResource(FeatureWorldToolsR.string.split_detail_label_prims),
                            value = LocaleFormatters.formatInteger(selectedOwner.count),
                        )
                        if (rlvaLandEditBlockReason != null) {
                            Text(
                                text = rlvaLandEditBlockReason.formatLocalized(LocalContext.current),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error,
                                modifier = Modifier.testTag("detail_parcel_rlva_lock_notice"),
                            )
                        }
                        ThemedButton(
                            onClick = {
                                if (isOwnerHighlighted) {
                                    host.session.clearParcelObjectHighlight()
                                } else {
                                    val _ = runCatching {
                                        host.session.selectParcelObjects(
                                            returnType = app.linkpoint.core.model.ParcelReturnType.LIST,
                                            ownerIds = listOf(selectedOwner.ownerId),
                                            label = selectedOwnerLabel,
                                            primCount = selectedOwner.count,
                                        )
                                    }
                                }
                            },
                            enabled = canManageParcel && (isOwnerHighlighted || rlvaLandEditBlockReason == null) && connState == ConnectionState.CONNECTED,
                            variant = if (isOwnerHighlighted) ThemedButtonVariant.PRIMARY else ThemedButtonVariant.OUTLINED,
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("detail_parcel_owner_highlight_toggle"),
                        ) {
                            Text(
                                text = stringResource(
                                    if (isOwnerHighlighted) {
                                        FeatureWorldToolsR.string.settings_parcel_admin_clear_highlight
                                    } else {
                                        FeatureWorldToolsR.string.settings_parcel_admin_show_owner
                                    },
                                ),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    if (flagBadges.isNotEmpty()) {
                        ThemedHorizontalDivider()
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
                            verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
                        ) {
                            flagBadges.forEach { flagLabel ->
                                ThemedStatusBadge(
                                    label = flagLabel,
                                    tone = StatusBadgeTone.PRIMARY,
                                )
                            }
                        }
                    }
                }
            }

            if (currentParcel.musicUrl.isNotBlank()) {
                val isMusicPlaying = audioState.music == StreamStatus.PLAYING || audioState.music == StreamStatus.PREPARING
                ThemedButton(
                    onClick = { host.parcelAudio.togglePlayPause() },
                    variant = ThemedButtonVariant.PRIMARY,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("detail_parcel_audio_toggle"),
                ) {
                    Text(
                        stringResource(
                            if (isMusicPlaying) FeatureWorldToolsR.string.parcel_audio_stop else FeatureWorldToolsR.string.parcel_audio_play,
                        ),
                    )
                }
            }
        }
    }
}
