package app.linkpoint.viewer.ui

import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.model.Friend
import app.linkpoint.core.model.GridSearchState
import app.linkpoint.core.model.GroupInfo
import app.linkpoint.core.model.ParcelAccessEntry
import app.linkpoint.core.model.ParcelExperiencesState
import app.linkpoint.core.model.ParcelFlags
import app.linkpoint.core.model.ParcelInfo
import app.linkpoint.core.model.ParcelLandingType
import app.linkpoint.core.model.ParcelObjectOwner
import app.linkpoint.core.model.ParcelUpdateFlags
import app.linkpoint.core.model.RegionInfo
import app.linkpoint.core.model.TerraformAction
import app.linkpoint.core.net.Messages
import app.linkpoint.core.parcel.ParcelPropertiesRequestIntent
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.audio.StreamStatus
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.AdaptiveActionButtonGroup
import app.linkpoint.viewer.ui.components.AsyncActionFeedback
import app.linkpoint.viewer.ui.components.CapacitySegmentedMeter
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.SliderValueUnit
import app.linkpoint.viewer.ui.components.ThemedAccordionBodyContainer
import app.linkpoint.viewer.ui.components.ThemedAccordionSection
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedEntityIconButton
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedLabeledSlider
import app.linkpoint.viewer.ui.components.ThemedSearchTextField
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.linkpointFieldError
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.viewer.ui.components.worldTextInputFocus
import app.linkpoint.viewer.ui.crystal.CrystalLoader
import app.linkpoint.viewer.ui.crystal.CrystalLoaderVariant
import java.util.UUID
import kotlin.math.roundToInt
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

// Uses ResidentPicker.kt helpers (resolveResidentDisplayName falls back to "Loading resident...").

@Composable
fun ParcelAdminScreenState.ParcelExperiencesTabContent(
    parcelExperiences: ParcelExperiencesState,
    canManage: Boolean,
    isConnected: Boolean,
) {
    LandExperiencesPanel(
        scopeTag = "parcel",
        categories = listOf(
            LandExperienceListKind.ALLOWED,
            LandExperienceListKind.BLOCKED,
        ),
        listsByCategory = mapOf(
            LandExperienceListKind.ALLOWED to parcelExperiences.allowedIds,
            LandExperienceListKind.BLOCKED to parcelExperiences.blockedIds,
        ),
        summaries = parcelExperiences.summaries,
        isConnected = isConnected,
        capabilitiesAvailable = parcelExperiences.capabilitiesAvailable,
        findByNameAvailable = parcelExperiences.findByNameAvailable,
        canEdit = canManage,
        loading = parcelExperiences.loading,
        error = parcelExperiences.error,
        helperTextFor = { category ->
            when (category) {
                LandExperienceListKind.BLOCKED -> stringResource(
                    FeatureWorldToolsR.string.settings_land_experiences_parcel_helper_blocked,
                )

                else -> stringResource(
                    FeatureWorldToolsR.string.settings_land_experiences_parcel_helper_allowed,
                )
            }
        },
        onAddExperience = { category, expId ->
            val isBlocked = category == LandExperienceListKind.BLOCKED
            val base = if (isBlocked) parcelExperiences.blockedIds else parcelExperiences.allowedIds
            val updated = base.filterNot { it == expId } + expId
            val ok = runCatching {
                host.session.updateParcelExperienceList(blocked = isBlocked, experienceIds = updated)
            }.getOrElse { err ->
                return@LandExperiencesPanel Result.failure(err)
            }
            if (ok) {
                Result.success(Unit)
            } else {
                Result.failure(IllegalStateException(ctx.getString(FeatureWorldToolsR.string.settings_land_experiences_read_only_notice)))
            }
        },
        onRemoveExperience = { category, expId ->
            val isBlocked = category == LandExperienceListKind.BLOCKED
            val base = if (isBlocked) parcelExperiences.blockedIds else parcelExperiences.allowedIds
            val updated = base.filterNot { it == expId }
            val ok = runCatching {
                host.session.updateParcelExperienceList(blocked = isBlocked, experienceIds = updated)
            }.getOrElse { err ->
                return@LandExperiencesPanel Result.failure(err)
            }
            if (ok) {
                Result.success(Unit)
            } else {
                Result.failure(IllegalStateException(ctx.getString(FeatureWorldToolsR.string.settings_land_experiences_read_only_notice)))
            }
        },
        onRefresh = {
            requestParcelRefresh { host.session.requestParcelExperienceLists() }
        },
        onSearchByName = { query ->
            host.session.findExperiencesByName(query)
        },
        worldInput = host.worldInput,
    )
}

@Composable
fun ParcelAdminScreenState.GeneralTabContent(
    p: ParcelInfo,
    activeDraft: ParcelEditDraft,
    canManage: Boolean,
    isConnected: Boolean,
    knownNames: Map<UUID, String>,
    groups: List<GroupInfo>,
    landResourcesController: ParcelLandResourcesUiController,
) {
    // Visual prim usage meter card (collapsed by default per parcelEstateAdmin contract)
    val primFraction = computePrimUsageFraction(p.totalPrims, p.maxPrims)
    val remainingPrims = computeRemainingPrims(p.totalPrims, p.maxPrims)
    val cs = MaterialTheme.colorScheme
    var primCapacityExpanded by rememberSaveable {
        mutableStateOf(isParcelEstateSectionDefaultExpanded(ParcelEstateSectionIds.PARCEL_PRIM_CAPACITY))
    }
    ThemedAccordionSection(
        title = stringResource(FeatureWorldToolsR.string.parcel_prim_usage_meter_cd),
        expanded = primCapacityExpanded,
        onToggle = { primCapacityExpanded = !primCapacityExpanded },
        count = p.totalPrims,
        hasActiveOverride = remainingPrims == 0,
        modifier = Modifier.testTag("parcel_prim_capacity_accordion"),
        containerModifier = Modifier
            .fillMaxWidth()
            .testTag("parcel_prim_usage_card"),
    ) {
        ThemedAccordionBodyContainer(
            containerColor = cs.surfaceContainerLow,
            boxedContentPadding = PaddingValues(LocalLinkpointDensity.current.cardPadding),
            modifier = Modifier.fillMaxWidth(),
        ) { contentPadding ->
            val contentCs = MaterialTheme.colorScheme
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(contentPadding),
                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            ) {
                ThemedFlowActionRow(
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalSpacing = LocalLinkpointLook.current.densityTokens.compactSpacing,
                    itemVerticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text =
                        stringResource(
                            FeatureWorldToolsR.string.parcel_prim_usage_label,
                            p.totalPrims?.toString() ?: "—",
                            p.maxPrims?.toString() ?: "—",
                        ),
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = contentCs.onSurface,
                    )
                    Text(
                        text = stringResource(FeatureWorldToolsR.string.parcel_area_sqm_label, p.areaSqm.toString()),
                        style = MaterialTheme.typography.labelMedium,
                        color = contentCs.onSurfaceVariant,
                    )
                }
                val hasPrimCounts = p.totalPrims != null && p.maxPrims != null && (p.maxPrims ?: 0) > 0
                CapacitySegmentedMeter(
                    ratio = if (hasPrimCounts) primFraction else null,
                    segments = 24,
                    isLive = hasPrimCounts,
                    height = 10.dp,
                    contentDescription = stringResource(FeatureWorldToolsR.string.parcel_prim_usage_meter_cd),
                    modifier =
                    Modifier
                        .fillMaxWidth()
                        .testTag("parcel_prim_usage_meter"),
                )
                ThemedFlowActionRow(
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalSpacing = LocalLinkpointLook.current.densityTokens.compactSpacing,
                    itemVerticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(
                            FeatureWorldToolsR.string.parcel_prim_remaining_label,
                            remainingPrims?.toString() ?: "—",
                        ),
                        style = MaterialTheme.typography.labelMedium,
                        color = if (remainingPrims == 0) contentCs.error else contentCs.onSurfaceVariant,
                        modifier = Modifier.testTag("parcel_prim_remaining"),
                    )
                    val validDwell = p.dwell?.takeIf { it.isFinite() && it >= 0f }
                    Text(
                        text = if (validDwell != null) {
                            stringResource(
                                FeatureWorldToolsR.string.parcel_traffic_label,
                                LocaleFormatters.formatInteger(validDwell.roundToInt()),
                            )
                        } else {
                            stringResource(FeatureWorldToolsR.string.parcel_traffic_loading)
                        },
                        style = MaterialTheme.typography.labelMedium,
                        color = if (validDwell != null) contentCs.onSurface else contentCs.onSurfaceVariant,
                        modifier = Modifier.testTag("parcel_traffic_value"),
                    )
                }
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("parcel_prim_breakdown_grid"),
                    verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                    ) {
                        ParcelPrimBreakdownTile(
                            label = stringResource(FeatureWorldToolsR.string.parcel_prim_breakdown_owner),
                            count = p.ownerPrims,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("parcel_prim_breakdown_owner"),
                        )
                        ParcelPrimBreakdownTile(
                            label = stringResource(FeatureWorldToolsR.string.parcel_prim_breakdown_group),
                            count = p.groupPrims,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("parcel_prim_breakdown_group"),
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                    ) {
                        ParcelPrimBreakdownTile(
                            label = stringResource(FeatureWorldToolsR.string.parcel_prim_breakdown_others),
                            count = p.otherPrims,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("parcel_prim_breakdown_others"),
                        )
                        ParcelPrimBreakdownTile(
                            label = stringResource(FeatureWorldToolsR.string.parcel_prim_breakdown_temp),
                            count = p.tempPrims,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("parcel_prim_breakdown_temp"),
                        )
                    }
                }
                if (canManage) {
                    ThemedButton(
                        onClick = { pendingReturnType = 8L },
                        enabled = canManage,
                        variant = ThemedButtonVariant.OUTLINED,
                        colors = ButtonDefaults.outlinedButtonColors(
                            contentColor = contentCs.error,
                        ),
                        border = LocalLinkpointLook.current.borderStroke(
                            color = contentCs.error,
                            width = LocalLinkpointLook.current.controlBorderWidth.coerceAtLeast(1.dp),
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("parcel_return_others"),
                    ) {
                        Text(stringResource(FeatureWorldToolsR.string.parcel_action_return_others_prims))
                    }
                }
            }
        }
    }

    ParcelOwnershipAccessCard(
        parcel = p,
        knownNames = knownNames,
        groups = groups,
        selfId = host.session.selfId,
    )

    ParcelFlagsSummaryCard(
        parcelFlags = p.parcelFlags,
    )

    ThemedButton(
        onClick = landResourcesController::toggleScriptInfo,
        variant = ThemedButtonVariant.OUTLINED,
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 48.dp)
            .testTag("parcel_general_script_info_toggle"),
    ) {
        Text(
            stringResource(
                if (landResourcesController.showScriptInfo) {
                    FeatureWorldToolsR.string.settings_parcel_script_info_toggle_hide
                } else {
                    FeatureWorldToolsR.string.settings_parcel_script_info_toggle_show
                },
            ),
        )
    }

    ParcelGeneralLandWatchdogAction(host = host)
    if (landResourcesController.showScriptInfo) {
        ParcelScriptInfoSection(
            state = landResourcesController.state,
            onRefresh = landResourcesController.refresh,
        )
    }

    if (canManage) {
        ParcelEditDetailsCard(
            host = host,
            activeDraft = activeDraft,
            showEditDetails = showEditDetails,
            saving = saving,
            isSavingGeneral = savingAction == ParcelSaveAction.GENERAL,
            onToggleExpand = { showEditDetails = !showEditDetails },
            onDraftChange = { draft = it },
            onSaveGeneral = {
                saveParcelProperties(
                    action = ParcelSaveAction.GENERAL,
                    updateFlags = ParcelUpdateFlags.GENERAL,
                    confirmedMessageRes = FeatureWorldToolsR.string.settings_parcel_admin_saved_confirmed,
                )
            },
        )
    }
}

@Composable
fun ParcelAdminScreenState.MediaTabContent(
    p: ParcelInfo,
    activeDraft: ParcelEditDraft,
    canManage: Boolean,
    hasParcelPropertiesUpdateCap: Boolean,
    isConnected: Boolean,
    audioState: app.linkpoint.viewer.audio.ParcelAudioState,
    audioSettings: app.linkpoint.viewer.audio.AudioSettings,
) {
    val look = LocalLinkpointLook.current
    val isMusicObscuredForVisitor = !canManage && p.obscureMusic
    val isMediaObscuredForVisitor = !canManage && p.obscureMedia
    val isMusicActive =
        audioSettings.musicOn && (
            audioState.music == StreamStatus.PLAYING ||
                audioState.music == StreamStatus.PREPARING ||
                !audioState.activeMusicUrl.isNullOrBlank()
            )
    val streamDisplayName =
        audioState.musicMeta.nowPlaying?.takeIf { it.isNotBlank() }
            ?: audioState.musicMeta.station?.takeIf { it.isNotBlank() }
            ?: if (!isMusicObscuredForVisitor) {
                audioState.activeMusicUrl?.takeIf { it.isNotBlank() }
                    ?: p.musicUrl.takeIf { it.isNotBlank() }
            } else {
                null
            }
            ?: if (isMusicObscuredForVisitor) {
                stringResource(FeatureWorldToolsR.string.parcel_audio_url_hidden)
            } else {
                stringResource(FeatureWorldToolsR.string.parcel_audio_no_stream)
            }
    val externalMediaUrl =
        if (isMediaObscuredForVisitor) {
            null
        } else {
            validatedExternalParcelMediaUrl(activeDraft.mediaUrl)
        }
    val canReloadMedia =
        isConnected ||
            activeDraft.mediaUrl.isNotBlank() ||
            p.media != null ||
            audioState.media != null

    ThemedSurface(
        role = ThemedSurfaceRole.CARD,
        shape = look.cardShape,
        containerColor = look.cardSurface,
        border = look.cardBorder,
        modifier =
        Modifier
            .fillMaxWidth()
            .testTag("parcel_audio_stream_card"),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier =
            Modifier
                .fillMaxWidth()
                .padding(LocalLinkpointDensity.current.cardPadding),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            ThemedFlowActionRow(
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalSpacing = LocalLinkpointLook.current.densityTokens.compactSpacing,
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(FeatureWorldToolsR.string.parcel_audio_stream_card_title),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = contentCs.onSurface,
                )
                ThemedSurface(
                    role = ThemedSurfaceRole.BADGE,
                    containerColor = if (isMusicActive) contentCs.primaryContainer else contentCs.surfaceContainerHigh,
                    contentColor = if (isMusicActive) contentCs.onPrimaryContainer else contentCs.onSurfaceVariant,
                    useDefaultBorder = false,
                    allowBorderlessInBrutalist = false,
                    modifier = Modifier
                        .semantics(mergeDescendants = true) {}
                        .testTag("parcel_audio_status_badge"),
                ) {
                    Text(
                        text = stringResource(
                            if (isMusicActive) {
                                FeatureWorldToolsR.string.parcel_audio_status_streaming_live
                            } else {
                                FeatureWorldToolsR.string.parcel_audio_status_stopped
                            },
                        ),
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.textButtonHorizontalPadding, vertical = 3.dp),
                    )
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                ) {
                    ThemedSurface(
                        role = ThemedSurfaceRole.TILE,
                        shape = look.chipShape,
                        containerColor = contentCs.surfaceContainer,
                        modifier = Modifier.size(40.dp),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = LinkpointIcons.Media.MusicNote,
                                contentDescription = null,
                                tint = contentCs.primary,
                            )
                        }
                    }
                    Text(
                        text = streamDisplayName,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Spacer(Modifier.width(LocalLinkpointDensity.current.itemSpacing))
                ThemedButton(
                    onClick = {
                        if (isMusicActive) {
                            host.setAudio { it.copy(musicOn = false) }
                        } else {
                            if (canManage && activeDraft.musicUrl.isNotBlank() && activeDraft.musicUrl != p.musicUrl) {
                                host.parcelAudio.setCustomMusicUrl(activeDraft.musicUrl)
                            }
                            host.setAudio { it.copy(musicOn = true, masterMuted = false) }
                            host.parcelAudio.reconnectMusic()
                        }
                    },
                    modifier =
                    Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("parcel_audio_play_stop"),
                ) {
                    Icon(
                        imageVector =
                        if (isMusicActive) {
                            LinkpointIcons.Media.Stop
                        } else {
                            LinkpointIcons.Media.Play
                        },
                        contentDescription = null,
                    )
                    Spacer(Modifier.width(LocalLinkpointDensity.current.microSpacing))
                    Text(
                        stringResource(
                            if (isMusicActive) {
                                FeatureWorldToolsR.string.parcel_audio_stop
                            } else {
                                FeatureWorldToolsR.string.parcel_audio_play
                            },
                        ),
                    )
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            ) {
                Icon(
                    imageVector = LinkpointIcons.Media.VolumeOn,
                    contentDescription = stringResource(FeatureWorldToolsR.string.parcel_audio_volume_label),
                    tint = contentCs.onSurfaceVariant,
                )
                ThemedLabeledSlider(
                    label = stringResource(FeatureWorldToolsR.string.parcel_audio_volume_label),
                    value = audioSettings.musicVolume,
                    onValueChange = { v ->
                        host.setAudio { it.copy(musicVolume = v, masterMuted = false) }
                    },
                    modifier = Modifier.weight(1f),
                    sliderModifier = Modifier.testTag("parcel_audio_volume_slider"),
                    valueRange = 0f..1f,
                    unit = SliderValueUnit.PERCENT,
                    showHeader = true,
                )
            }
            ThemedTextField(
                value = if (isMusicObscuredForVisitor) {
                    stringResource(FeatureWorldToolsR.string.parcel_audio_url_hidden)
                } else {
                    activeDraft.musicUrl
                },
                onValueChange = { if (canManage) draft = activeDraft.withMusicUrl(it) },
                readOnly = !canManage,
                label = { Text(stringResource(FeatureWorldToolsR.string.settings_parcel_admin_parcel_music_stream_url)) },
                singleLine = true,
                modifier =
                Modifier
                    .fillMaxWidth()
                    .worldTextInputFocus(host.worldInput)
                    .testTag("parcel_music_url_input"),
            )
        }
    }

    var sharedMediaExpanded by rememberSaveable {
        mutableStateOf(isParcelEstateSectionDefaultExpanded(ParcelEstateSectionIds.PARCEL_SHARED_MEDIA))
    }
    val hasSharedMediaOverride =
        activeDraft.mediaUrl.isNotBlank() ||
            activeDraft.mediaTextureId != null ||
            activeDraft.obscureMedia ||
            activeDraft.obscureMusic
    ThemedAccordionSection(
        title = stringResource(FeatureWorldToolsR.string.parcel_shared_media_title),
        expanded = sharedMediaExpanded,
        onToggle = { sharedMediaExpanded = !sharedMediaExpanded },
        count = if (canManage) 3 else 1,
        hasActiveOverride = hasSharedMediaOverride,
        modifier = Modifier.testTag("parcel_shared_media_accordion"),
        containerModifier = Modifier
            .fillMaxWidth()
            .testTag("parcel_shared_media_card"),
    ) {
        ParcelSharedMediaCard(
            host = host,
            parcel = p,
            activeDraft = activeDraft,
            canManage = canManage,
            isMediaObscuredForVisitor = isMediaObscuredForVisitor,
            canReloadMedia = canReloadMedia,
            externalMediaUrl = externalMediaUrl,
            onMediaUrlChange = { draft = activeDraft.withMediaUrl(it) },
            onReloadMedia = {
                host.parcelAudio.reloadMedia()
                if (isConnected) {
                    val bounds = parcelRetryBoundsForPosition(host.session.agentPosition.value)
                    val _ = runCatching {
                        host.session.requestParcelProperties(
                            west = bounds.west,
                            south = bounds.south,
                            east = bounds.east,
                            north = bounds.north,
                            snapSelection = false,
                            intent = ParcelPropertiesRequestIntent.CURRENT_PARCEL_REFRESH,
                        )
                    }
                }
                retryAction = null
                actionFeedback = AsyncActionFeedback.Success(
                    ctx.getString(FeatureWorldToolsR.string.parcel_media_reloaded_feedback),
                )
            },
            onOpenSharedMedia = {
                val safeUrl =
                    if (isMediaObscuredForVisitor) {
                        null
                    } else {
                        validatedExternalParcelMediaUrl(activeDraft.mediaUrl)
                    }
                if (safeUrl != null) {
                    val _ =
                        runCatching {
                            ctx.startActivity(
                                Intent(
                                    Intent.ACTION_VIEW,
                                    safeUrl.toUri(),
                                ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                            )
                        }
                }
            },
        )

        if (canManage) {
            ParcelMediaConfigCard(
                host = host,
                draft = activeDraft,
                canManage = canManage,
                hasParcelPropertiesUpdateCap = hasParcelPropertiesUpdateCap,
                onDraftChange = { draft = it },
                onChooseTexture = { activeTexturePickerTarget = ParcelTexturePickerTarget.MEDIA_TEXTURE },
            )
            ParcelAudioPrivacyCard(
                draft = activeDraft,
                canManage = canManage,
                hasParcelPropertiesUpdateCap = hasParcelPropertiesUpdateCap,
                onDraftChange = { draft = it },
            )
            ThemedButton(
                onClick = {
                    saveParcelProperties(
                        action = ParcelSaveAction.MEDIA,
                        updateFlags =
                        ParcelUpdateFlags.MUSIC_URL or
                            ParcelUpdateFlags.MEDIA_URL or
                            ParcelUpdateFlags.MEDIA_ID or
                            ParcelUpdateFlags.MEDIA_AUTO_SCALE or
                            ParcelUpdateFlags.PARCEL_FLAGS,
                        confirmedMessageRes = FeatureWorldToolsR.string.settings_parcel_admin_saved_confirmed,
                    )
                },
                enabled = !saving,
                modifier =
                Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("parcel_save_media"),
            ) {
                if (savingAction == ParcelSaveAction.MEDIA) {
                    CrystalLoader(
                        modifier = Modifier.size(16.dp).testTag("parcel_save_media_progress"),
                        variant = CrystalLoaderVariant.Inline,
                        bounded = true,
                    )
                    Spacer(Modifier.width(LocalLinkpointDensity.current.itemSpacing))
                }
                Text(stringResource(FeatureWorldToolsR.string.settings_parcel_admin_save_parcel_changes))
            }
        }
    }
}

@Composable
fun ParcelAdminScreenState.PermissionsTabContent(
    p: ParcelInfo,
    activeDraft: ParcelEditDraft,
    canManage: Boolean,
    hasParcelPropertiesUpdateCap: Boolean,
    isConnected: Boolean,
) {
    val cs = MaterialTheme.colorScheme
    var landingExpanded by rememberSaveable {
        mutableStateOf(isParcelEstateSectionDefaultExpanded(ParcelEstateSectionIds.PARCEL_LANDING))
    }
    var privacyExpanded by rememberSaveable {
        mutableStateOf(isParcelEstateSectionDefaultExpanded(ParcelEstateSectionIds.PARCEL_AVATAR_PRIVACY))
    }
    var rightsFlagsExpanded by rememberSaveable {
        mutableStateOf(isParcelEstateSectionDefaultExpanded(ParcelEstateSectionIds.PARCEL_RIGHTS_FLAGS))
    }
    val hasLandingPoint =
        activeDraft.landingLocation.x != 0f ||
            activeDraft.landingLocation.y != 0f ||
            activeDraft.landingLocation.z != 0f
    ThemedAccordionSection(
        title = stringResource(FeatureWorldToolsR.string.settings_parcel_admin_landing_title),
        expanded = landingExpanded,
        onToggle = { landingExpanded = !landingExpanded },
        hasActiveOverride = hasLandingPoint || activeDraft.landingType != ParcelLandingType.DIRECT,
        modifier = Modifier.testTag("parcel_landing_accordion"),
        containerModifier = Modifier
            .fillMaxWidth()
            .testTag("parcel_landing_card"),
    ) {
        ThemedAccordionBodyContainer(
            containerColor = cs.surfaceContainerLow,
            boxedContentPadding = PaddingValues(LocalLinkpointDensity.current.cardPadding),
            modifier = Modifier.fillMaxWidth(),
        ) { contentPadding ->
            val contentCs = MaterialTheme.colorScheme
            Column(
                modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(contentPadding),
                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            ) {
                ThemedFlowActionRow(
                    modifier = Modifier.selectableGroup(),
                    horizontalSpacing = 6.dp,
                ) {
                    ThemedChip(
                        selected = activeDraft.landingType == ParcelLandingType.NONE,
                        enabled = canManage,
                        onClick = { if (canManage) draft = activeDraft.withLandingType(ParcelLandingType.NONE) },
                        label = {
                            Text(stringResource(FeatureWorldToolsR.string.settings_parcel_admin_landing_blocked))
                        },
                        modifier = Modifier.testTag("parcel_landing_blocked"),
                    )
                    ThemedChip(
                        selected = activeDraft.landingType == ParcelLandingType.LANDING_POINT,
                        enabled = canManage,
                        onClick = {
                            if (canManage) draft = activeDraft.withLandingType(ParcelLandingType.LANDING_POINT)
                        },
                        label = {
                            Text(stringResource(FeatureWorldToolsR.string.settings_parcel_admin_landing_point))
                        },
                        modifier = Modifier.testTag("parcel_landing_point"),
                    )
                    ThemedChip(
                        selected = activeDraft.landingType == ParcelLandingType.DIRECT,
                        enabled = canManage,
                        onClick = { if (canManage) draft = activeDraft.withLandingType(ParcelLandingType.DIRECT) },
                        label = {
                            Text(stringResource(FeatureWorldToolsR.string.settings_parcel_admin_landing_anywhere))
                        },
                        modifier = Modifier.testTag("parcel_landing_anywhere"),
                    )
                }
                Text(
                    text =
                    if (hasLandingPoint) {
                        stringResource(
                            FeatureWorldToolsR.string.settings_parcel_admin_landing_coords,
                            LocaleFormatters.formatDecimal(activeDraft.landingLocation.x, decimals = 1),
                            LocaleFormatters.formatDecimal(activeDraft.landingLocation.y, decimals = 1),
                            LocaleFormatters.formatDecimal(activeDraft.landingLocation.z, decimals = 1),
                        )
                    } else {
                        stringResource(FeatureWorldToolsR.string.settings_parcel_admin_landing_not_set)
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = contentCs.onSurfaceVariant,
                    modifier = Modifier.testTag("parcel_landing_coords"),
                )
                AdaptiveActionButtonGroup(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalSpacing = LocalLinkpointLook.current.densityTokens.listSpacing,
                ) { itemModifier ->
                    ThemedButton(
                        onClick = {
                            val pos = host.session.agentPosition.value
                            if (pos == null) {
                                retryAction = null
                                actionFeedback =
                                    AsyncActionFeedback.Error(
                                        ctx.getString(
                                            FeatureWorldToolsR.string.settings_parcel_admin_landing_position_unavailable,
                                        ),
                                    )
                            } else {
                                var nextDraft =
                                    activeDraft
                                        .withLandingLocation(pos)
                                        .withLandingLookAt(host.session.currentAvatarLookAt())
                                if (nextDraft.landingType == ParcelLandingType.NONE) {
                                    nextDraft = nextDraft.withLandingType(ParcelLandingType.LANDING_POINT)
                                }
                                draft = nextDraft
                            }
                        },
                        enabled = canManage,
                        variant = ThemedButtonVariant.OUTLINED,
                        modifier =
                        itemModifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("parcel_landing_set_here"),
                    ) {
                        Text(stringResource(FeatureWorldToolsR.string.settings_parcel_admin_landing_set_here))
                    }
                    ThemedButton(
                        onClick = {
                            draft =
                                activeDraft
                                    .withLandingLocation(Vec3.ZERO)
                                    .withLandingLookAt(Vec3(1f, 0f, 0f))
                        },
                        enabled = canManage,
                        variant = ThemedButtonVariant.OUTLINED,
                        modifier =
                        itemModifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("parcel_landing_clear"),
                    ) {
                        Text(stringResource(FeatureWorldToolsR.string.settings_parcel_admin_landing_clear))
                    }
                }
                ThemedButton(
                    onClick = {
                        saveParcelProperties(
                            action = ParcelSaveAction.LANDING,
                            updateFlags = ParcelUpdateFlags.LANDING,
                            confirmedMessageRes = FeatureWorldToolsR.string.settings_parcel_admin_landing_confirmed,
                            overrideLandingLocation = activeDraft.landingLocation,
                            overrideLandingLookAt = activeDraft.landingLookAt,
                            overrideLandingType = activeDraft.landingType.code,
                        )
                    },
                    enabled = canManage && !saving,
                    modifier =
                    Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("parcel_landing_apply"),
                ) {
                    if (savingAction == ParcelSaveAction.LANDING) {
                        CrystalLoader(
                            modifier = Modifier.size(16.dp).testTag("parcel_landing_apply_progress"),
                            variant = CrystalLoaderVariant.Inline,
                            bounded = true,
                        )
                        Spacer(Modifier.width(LocalLinkpointDensity.current.itemSpacing))
                    }
                    Text(stringResource(FeatureWorldToolsR.string.settings_parcel_admin_landing_apply))
                }
            }
        }
    }

    ParcelSearchListingCard(
        host = host,
        draft = activeDraft,
        canManage = canManage,
        onDraftChange = { draft = it },
        onChooseSnapshot = { activeTexturePickerTarget = ParcelTexturePickerTarget.PLACE_SNAPSHOT },
    )

    val seeAvatarsSupported = hasParcelPropertiesUpdateCap && p.haveNewParcelLimitData
    val seeAvatarsEnabled = canManage && seeAvatarsSupported
    val seeAvatarsChecked = if (seeAvatarsSupported) activeDraft.seeAvatars else true
    ThemedAccordionSection(
        title = stringResource(FeatureWorldToolsR.string.settings_parcel_admin_avatar_privacy_title),
        expanded = privacyExpanded,
        onToggle = { privacyExpanded = !privacyExpanded },
        icon = LinkpointIcons.Action.VisibilityOff,
        hasActiveOverride = seeAvatarsSupported && !seeAvatarsChecked,
        modifier = Modifier.testTag("parcel_avatar_privacy_accordion"),
        containerModifier = Modifier
            .fillMaxWidth()
            .testTag("parcel_avatar_privacy_card"),
    ) {
        ThemedAccordionBodyContainer(
            containerColor = cs.surfaceContainerLow,
            boxedContentPadding = PaddingValues(LocalLinkpointDensity.current.cardPadding),
            modifier = Modifier.fillMaxWidth(),
        ) { contentPadding ->
            val frostedCs = MaterialTheme.colorScheme
            Column(
                modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(contentPadding),
                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            ) {
                if (!seeAvatarsSupported) {
                    Text(
                        text = stringResource(FeatureWorldToolsR.string.settings_parcel_admin_see_avatars_unsupported),
                        style = MaterialTheme.typography.bodySmall,
                        color = frostedCs.onSurfaceVariant,
                        modifier = Modifier.testTag("parcel_see_avatars_unsupported_note"),
                    )
                }
                ThemedSwitchRow(
                    title = stringResource(FeatureWorldToolsR.string.settings_parcel_admin_see_avatars_title),
                    summary = stringResource(FeatureWorldToolsR.string.settings_parcel_admin_see_avatars_summary),
                    checked = seeAvatarsChecked,
                    onCheckedChange = { on ->
                        if (seeAvatarsEnabled) {
                            draft = activeDraft.withSeeAvatars(on)
                        }
                    },
                    enabled = seeAvatarsEnabled,
                    modifier = Modifier.testTag("parcel_see_avatars_switch"),
                )
                if (seeAvatarsSupported && !seeAvatarsChecked) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
                        modifier = Modifier.testTag("parcel_see_avatars_private_caption"),
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.System.Locked,
                            contentDescription = null,
                            tint = frostedCs.primary,
                            modifier = Modifier.size(16.dp),
                        )
                        Text(
                            text = stringResource(FeatureWorldToolsR.string.settings_parcel_admin_see_avatars_private_caption),
                            style = MaterialTheme.typography.labelSmall,
                            color = frostedCs.primary,
                        )
                    }
                }
            }
        }
    }

    val flagDefs =
        listOf(
            ParcelFlags.ALLOW_FLY to stringResource(FeatureWorldToolsR.string.world_parcel_flag_allow_fly),
            ParcelFlags.ALLOW_TERRAFORM to stringResource(FeatureWorldToolsR.string.world_parcel_flag_allow_terraform),
            ParcelFlags.CREATE_OBJECTS to stringResource(FeatureWorldToolsR.string.world_parcel_flag_create_objects),
            ParcelFlags.CREATE_GROUP_OBJECTS to stringResource(FeatureWorldToolsR.string.world_parcel_flag_create_group_objects),
            ParcelFlags.ALLOW_ALL_OBJECT_ENTRY to stringResource(FeatureWorldToolsR.string.world_parcel_flag_allow_all_object_entry),
            ParcelFlags.ALLOW_GROUP_OBJECT_ENTRY to stringResource(FeatureWorldToolsR.string.world_parcel_flag_allow_group_object_entry),
            ParcelFlags.ALLOW_OTHER_SCRIPTS to stringResource(FeatureWorldToolsR.string.world_parcel_flag_allow_other_scripts),
            ParcelFlags.ALLOW_GROUP_SCRIPTS to stringResource(FeatureWorldToolsR.string.world_parcel_flag_allow_group_scripts),
            ParcelFlags.ALLOW_LANDMARK to stringResource(FeatureWorldToolsR.string.world_parcel_flag_allow_landmark),
            ParcelFlags.ALLOW_VOICE_CHAT to stringResource(FeatureWorldToolsR.string.world_parcel_flag_allow_voice_chat),
            ParcelFlags.RESTRICT_PUSHOBJECT to stringResource(FeatureWorldToolsR.string.world_parcel_flag_restrict_pushobject),
            ParcelFlags.ALLOW_DAMAGE to stringResource(FeatureWorldToolsR.string.world_parcel_flag_allow_damage),
            ParcelFlags.USE_ACCESS_LIST to stringResource(FeatureWorldToolsR.string.world_parcel_flag_use_access_list),
            ParcelFlags.USE_BAN_LIST to stringResource(FeatureWorldToolsR.string.world_parcel_flag_use_ban_list),
        )
    val activeFlagCount = flagDefs.count { (bit, _) -> (activeDraft.flags and bit) != 0L }
    ThemedAccordionSection(
        title = stringResource(FeatureWorldToolsR.string.world_parcel_section_rights_flags),
        expanded = rightsFlagsExpanded,
        onToggle = { rightsFlagsExpanded = !rightsFlagsExpanded },
        count = flagDefs.size,
        activeCount = activeFlagCount,
        modifier = Modifier.testTag("parcel_rights_flags_accordion"),
        containerModifier = Modifier.fillMaxWidth(),
    ) {
        for ((bit, label) in flagDefs) {
            val checked = (activeDraft.flags and bit) != 0L
            ThemedSwitchRow(
                title = label,
                checked = checked,
                onCheckedChange = { on ->
                    if (canManage) {
                        val nextFlags = if (on) (activeDraft.flags or bit) else (activeDraft.flags and bit.inv())
                        draft = activeDraft.withFlags(nextFlags)
                    }
                },
                enabled = canManage,
            )
        }
    }
    ThemedButton(
        onClick = {
            saveParcelProperties(
                action = ParcelSaveAction.FLAGS,
                updateFlags =
                ParcelUpdateFlags.OPTIONS_FLAGS or
                    ParcelUpdateFlags.CATEGORY or
                    ParcelUpdateFlags.SNAPSHOT_ID,
                confirmedMessageRes = FeatureWorldToolsR.string.settings_parcel_admin_permissions_confirmed,
            )
        },
        enabled = canManage && !saving,
        modifier =
        Modifier
            .fillMaxWidth()
            .defaultMinSize(
                minHeight = 48.dp,
            ).testTag("parcel_save_flags"),
    ) {
        if (savingAction == ParcelSaveAction.FLAGS) {
            CrystalLoader(
                modifier = Modifier.size(16.dp).testTag("parcel_save_flags_progress"),
                variant = CrystalLoaderVariant.Inline,
                bounded = true,
            )
            Spacer(Modifier.width(LocalLinkpointDensity.current.itemSpacing))
        }
        Text(stringResource(FeatureWorldToolsR.string.settings_parcel_admin_apply_permissions))
    }
}

@Composable
fun ParcelAdminScreenState.ObjectsTabContent(
    p: ParcelInfo,
    activeDraft: ParcelEditDraft,
    canManage: Boolean,
    isConnected: Boolean,
    objectOwners: List<ParcelObjectOwner>,
    knownNames: Map<UUID, String>,
    landResourcesController: ParcelLandResourcesUiController,
) {
    val activeHighlight by host.session.parcelObjectHighlight.collectAsStateWithLifecycle()
    val ownerHighlightLabel = stringResource(FeatureWorldToolsR.string.settings_parcel_admin_highlight_owner_label)
    val othersHighlightLabel = stringResource(FeatureWorldToolsR.string.settings_parcel_admin_highlight_others_label)
    val groupHighlightLabel = stringResource(FeatureWorldToolsR.string.settings_parcel_admin_highlight_group_label)
    val highlightSelectedOwners: (Set<UUID>) -> Unit = { ownerIds ->
        if (canManage && ownerIds.isNotEmpty()) {
            val selectedList = ownerIds.toList()
            val matchingOwners = objectOwners.filter { it.ownerId in ownerIds }
            val primTotal = matchingOwners.sumOf { it.count }.takeIf { it > 0 }
            val countLabel = ctx.resources.getQuantityString(
                FeatureWorldToolsR.plurals.settings_parcel_admin_highlight_selected_label,
                selectedList.size,
                selectedList.size,
            )
            val label = if (selectedList.size == 1) {
                val onlyOwner = matchingOwners.firstOrNull()
                if (onlyOwner != null) {
                    resolveResidentDisplayName(
                        onlyOwner.name,
                        if (!onlyOwner.isGroupOwned) knownNames[onlyOwner.ownerId] else null,
                    )
                } else {
                    countLabel
                }
            } else {
                countLabel
            }
            highlightParcelObjects(
                returnType = app.linkpoint.core.model.ParcelReturnType.LIST,
                ownerIds = selectedList,
                label = label,
                primCount = primTotal,
            )
        }
    }
    ParcelObjectsSection(
        parcel = p,
        host = host,
        canManage = canManage,
        saving = saving,
        savingAutoReturn = savingAction == ParcelSaveAction.AUTO_RETURN,
        autoReturnText = activeDraft.autoReturnText,
        autoReturnError = autoReturnError,
        onAutoReturnTextChange = {
            if (canManage) {
                draft = activeDraft.withAutoReturnText(it)
                autoReturnError = null
            }
        },
        onApplyAutoReturn = { applyAutoReturnTimer() },
        objectOwners = objectOwners,
        knownNames = knownNames,
        selectedOwnerIds = selectedOwnerIds,
        onToggleOwner = { ownerId, checked ->
            if (canManage) {
                val nextSelected =
                    if (checked) {
                        selectedOwnerIds + ownerId
                    } else {
                        selectedOwnerIds - ownerId
                    }
                selectedOwnerIds = nextSelected
                if (isConnected) {
                    if (nextSelected.isNotEmpty()) {
                        highlightSelectedOwners(nextSelected)
                    } else if (activeHighlight?.returnType == app.linkpoint.core.model.ParcelReturnType.LIST) {
                        host.session.clearParcelObjectHighlight()
                    }
                }
            }
        },
        onRefreshOwners = {
            requestParcelRefresh { host.session.requestParcelObjectOwners() }
        },
        onRequestReturnSelected = {
            if (canManage && selectedOwnerIds.isNotEmpty()) {
                highlightSelectedOwners(selectedOwnerIds)
                pendingReturnSelectedIds = selectedOwnerIds.toList()
            }
        },
        onRequestReturnOthers = {
            if (canManage) {
                highlightParcelObjects(
                    returnType = app.linkpoint.core.model.ParcelReturnType.OTHER,
                    label = othersHighlightLabel,
                )
            }
            pendingReturnType = 8L
        },
        onRequestReturnGroup = {
            if (canManage) {
                highlightParcelObjects(
                    returnType = app.linkpoint.core.model.ParcelReturnType.GROUP,
                    label = groupHighlightLabel,
                )
            }
            pendingReturnType = 4L
        },
        showScriptInfo = landResourcesController.showScriptInfo,
        onToggleScriptInfo = landResourcesController::toggleScriptInfo,
        landResourcesState = landResourcesController.state,
        onRefreshScriptInfo = landResourcesController.refresh,
        onOpenBudgetInspector = { showBudgetInspector = true },
        activeHighlight = activeHighlight,
        onToggleHighlightOwner = { owner ->
            if (canManage) {
                val label = resolveResidentDisplayName(
                    owner.name,
                    if (!owner.isGroupOwned) knownNames[owner.ownerId] else null,
                )
                highlightParcelObjects(
                    returnType = app.linkpoint.core.model.ParcelReturnType.LIST,
                    ownerIds = listOf(owner.ownerId),
                    label = label,
                    primCount = owner.count,
                )
            }
        },
        onHighlightSelected = { highlightSelectedOwners(selectedOwnerIds) },
        onShowOwner = {
            if (canManage) {
                highlightParcelObjects(
                    returnType = app.linkpoint.core.model.ParcelReturnType.OWNER,
                    label = ownerHighlightLabel,
                )
            }
        },
        onShowOthers = {
            if (canManage) {
                highlightParcelObjects(
                    returnType = app.linkpoint.core.model.ParcelReturnType.OTHER,
                    label = othersHighlightLabel,
                )
            }
        },
        onShowGroup = {
            if (canManage) {
                highlightParcelObjects(
                    returnType = app.linkpoint.core.model.ParcelReturnType.GROUP,
                    label = groupHighlightLabel,
                )
            }
        },
        onClearHighlight = { host.session.clearParcelObjectHighlight() },
    )
}

@Composable
fun ParcelAdminScreenState.AccessTabContent(
    p: ParcelInfo,
    activeDraft: ParcelEditDraft,
    canManage: Boolean,
    isConnected: Boolean,
    allowedList: List<ParcelAccessEntry>,
    bannedList: List<ParcelAccessEntry>,
    knownNames: Map<UUID, String>,
    friends: List<Friend>,
    gridSearch: GridSearchState,
) {
    val cs = MaterialTheme.colorScheme
    var accessPassExpanded by rememberSaveable {
        mutableStateOf(isParcelEstateSectionDefaultExpanded(ParcelEstateSectionIds.PARCEL_ACCESS_PASS))
    }
    var allowedBannedExpanded by rememberSaveable {
        mutableStateOf(isParcelEstateSectionDefaultExpanded(ParcelEstateSectionIds.PARCEL_ALLOWED_BANNED))
    }
    val hasAssignedGroup = p.groupId != null && p.groupId != Messages.NULL_UUID
    val groupAccessEnabled = (activeDraft.flags and ParcelFlags.USE_ACCESS_GROUP) != 0L
    val sellPasses = (activeDraft.flags and ParcelFlags.USE_PASS_LIST) != 0L
    val passPriceErrorText = passPriceErrorRes?.let { stringResource(it) }
    val passHoursErrorText = passHoursErrorRes?.let { stringResource(it) }
    ThemedAccordionSection(
        title = stringResource(FeatureWorldToolsR.string.settings_parcel_admin_access_pass_title),
        expanded = accessPassExpanded,
        onToggle = { accessPassExpanded = !accessPassExpanded },
        hasActiveOverride = sellPasses,
        modifier = Modifier.testTag("parcel_access_pass_accordion"),
        containerModifier = Modifier
            .fillMaxWidth()
            .testTag("parcel_pass_card"),
    ) {
        ThemedAccordionBodyContainer(
            containerColor = cs.surfaceContainerLow,
            boxedContentPadding = PaddingValues(LocalLinkpointDensity.current.cardPadding),
            modifier = Modifier.fillMaxWidth(),
        ) { contentPadding ->
            Column(
                modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(contentPadding),
                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            ) {
                ThemedSwitchRow(
                    title = stringResource(FeatureWorldToolsR.string.settings_parcel_admin_pass_sell_switch),
                    summary = stringResource(FeatureWorldToolsR.string.settings_parcel_admin_pass_sell_summary),
                    checked = sellPasses,
                    onCheckedChange = { on ->
                        if (canManage) {
                            val nextFlags =
                                if (on) {
                                    activeDraft.flags or ParcelFlags.USE_PASS_LIST
                                } else {
                                    activeDraft.flags and ParcelFlags.USE_PASS_LIST.inv()
                                }
                            draft = activeDraft.withFlags(nextFlags)
                            passPriceErrorRes = null
                            passHoursErrorRes = null
                        }
                    },
                    enabled = canManage,
                    modifier = Modifier.testTag("parcel_pass_sell_switch"),
                )
                ThemedTextField(
                    value = activeDraft.passPriceText,
                    onValueChange = {
                        if (canManage) {
                            draft = activeDraft.withPassPriceText(it)
                            passPriceErrorRes = null
                        }
                    },
                    readOnly = !canManage,
                    label = { Text(stringResource(FeatureWorldToolsR.string.settings_parcel_admin_pass_price_label)) },
                    isError = passPriceErrorText != null,
                    supportingText = passPriceErrorText?.let { err -> { Text(err) } },
                    singleLine = true,
                    modifier =
                    Modifier
                        .fillMaxWidth()
                        .worldTextInputFocus(host.worldInput)
                        .linkpointFieldError(passPriceErrorText)
                        .testTag("parcel_pass_price_input"),
                )
                ThemedTextField(
                    value = activeDraft.passHoursText,
                    onValueChange = {
                        if (canManage) {
                            draft = activeDraft.withPassHoursText(it)
                            passHoursErrorRes = null
                        }
                    },
                    readOnly = !canManage,
                    label = { Text(stringResource(FeatureWorldToolsR.string.settings_parcel_admin_pass_hours_label)) },
                    isError = passHoursErrorText != null,
                    supportingText = passHoursErrorText?.let { err -> { Text(err) } },
                    singleLine = true,
                    modifier =
                    Modifier
                        .fillMaxWidth()
                        .worldTextInputFocus(host.worldInput)
                        .linkpointFieldError(passHoursErrorText)
                        .testTag("parcel_pass_hours_input"),
                )
                ThemedButton(
                    onClick = {
                        val validation =
                            validateParcelPassInput(
                                sellPasses = sellPasses,
                                priceText = activeDraft.passPriceText,
                                hoursText = activeDraft.passHoursText,
                                fallbackPrice = p.passPrice,
                                fallbackHours = p.passHours,
                            )
                        passPriceErrorRes = validation.priceErrorRes
                        passHoursErrorRes = validation.hoursErrorRes
                        if (validation.isValid) {
                            saveParcelProperties(
                                action = ParcelSaveAction.PASS,
                                updateFlags = ParcelUpdateFlags.ACCESS,
                                confirmedMessageRes = FeatureWorldToolsR.string.settings_parcel_admin_access_pass_confirmed,
                                overridePassPrice = validation.passPrice,
                                overridePassHours = validation.passHours,
                            )
                        }
                    },
                    enabled = canManage && !saving,
                    modifier =
                    Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("parcel_pass_apply"),
                ) {
                    if (savingAction == ParcelSaveAction.PASS) {
                        CrystalLoader(
                            modifier = Modifier.size(16.dp).testTag("parcel_pass_apply_progress"),
                            variant = CrystalLoaderVariant.Inline,
                            bounded = true,
                        )
                        Spacer(Modifier.width(LocalLinkpointDensity.current.itemSpacing))
                    }
                    Text(stringResource(FeatureWorldToolsR.string.settings_parcel_admin_access_pass_apply))
                }
            }
        }
    }

    ParcelGroupAccessCard(
        draft = activeDraft,
        hasAssignedGroup = hasAssignedGroup,
        groupAccessEnabled = groupAccessEnabled,
        canManage = canManage,
        saving = saving,
        savingGroupAccess = savingAction == ParcelSaveAction.ACCESS_GROUP,
        onDraftChange = { draft = it },
        onApply = {
            saveParcelProperties(
                action = ParcelSaveAction.ACCESS_GROUP,
                updateFlags = ParcelUpdateFlags.ACCESS,
                confirmedMessageRes = FeatureWorldToolsR.string.settings_parcel_admin_access_pass_confirmed,
            )
        },
    )

    ParcelAccountVerificationGatesCard(
        draft = activeDraft,
        canManage = canManage,
        saving = saving,
        savingGates = savingAction == ParcelSaveAction.ACCESS_GATES,
        onDraftChange = { draft = it },
        onApply = {
            saveParcelProperties(
                action = ParcelSaveAction.ACCESS_GATES,
                updateFlags = ParcelUpdateFlags.ACCESS,
                confirmedMessageRes = FeatureWorldToolsR.string.settings_parcel_admin_access_pass_confirmed,
            )
        },
    )

    ThemedAccordionSection(
        title = stringResource(FeatureWorldToolsR.string.world_parcel_section_allowed_banned),
        expanded = allowedBannedExpanded,
        onToggle = { allowedBannedExpanded = !allowedBannedExpanded },
        count = allowedList.size + bannedList.size,
        modifier = Modifier.testTag("parcel_allowed_banned_accordion"),
        containerModifier = Modifier.fillMaxWidth(),
    ) {
        ThemedSearchTextField(
            value = residentQuery,
            onValueChange = {
                if (canManage) {
                    residentQuery = it
                    selectedResident = null
                    residentSearchError = null
                }
            },
            readOnly = !canManage,
            label = { Text(stringResource(FeatureWorldToolsR.string.settings_parcel_admin_resident_uuid_to_add)) },
            isError = residentSearchError != null,
            supportingText = residentSearchError?.let { err -> { Text(err) } },
            singleLine = true,
            modifier =
            Modifier
                .fillMaxWidth()
                .worldTextInputFocus(host.worldInput)
                .linkpointFieldError(residentSearchError)
                .testTag("parcel_resident_search_input"),
        )
        ParcelAccessResidentSuggestions(
            host = host,
            residentQuery = residentQuery,
            directoryPeople = gridSearch.people,
            friends = friends,
            knownNames = knownNames,
            allowedList = allowedList,
            canManage = canManage,
            onSelectResident = { suggestion ->
                selectedResident = suggestion
                residentSearchError = null
                addUuidError = null
            },
            onRequestBan = { suggestion ->
                pendingBanTarget = PendingParcelBanTarget(
                    agentId = suggestion.agentId,
                    displayName = suggestion.name,
                    entryName = suggestion.name,
                    clearManualInputs = false,
                )
            },
            onAccessMutationResult = { succeeded, message ->
                if (succeeded) {
                    selectedResident = null
                    residentSearchError = null
                    addUuidError = null
                }
                retryAction = null
                actionFeedback =
                    if (succeeded) {
                        AsyncActionFeedback.Success(message)
                    } else {
                        AsyncActionFeedback.Error(message)
                    }
            },
        )
        val privacyPolicy = LocalDisplayPrivacyPolicy.current
        val anonymousResidentLabel = stringResource(UiComponentsR.string.system_dialog_anonymous_resident)
        if (selectedResident != null) {
            val selectedLabel = resolveParcelAccessResidentLabel(
                rawLabel = selectedResident!!.name,
                agentId = selectedResident!!.agentId,
                selfId = host.session.selfId,
                hideNames = privacyPolicy.hideNames,
                anonymousLabel = anonymousResidentLabel,
            )
            Text(
                stringResource(
                    FeatureWorldToolsR.string.settings_parcel_admin_selected_resident,
                    selectedLabel,
                ),
                style = MaterialTheme.typography.labelMedium,
                modifier = Modifier.linkpointPoliteStatus(),
            )
        }
        ThemedButton(
            onClick = {
                showUuidFallback = !showUuidFallback
                addUuidError = null
            },
            variant = ThemedButtonVariant.TEXT,
            modifier =
            Modifier
                .defaultMinSize(minHeight = 48.dp)
                .testTag("parcel_resident_uuid_fallback"),
        ) {
            Text(
                stringResource(
                    if (showUuidFallback) {
                        FeatureWorldToolsR.string.settings_parcel_admin_hide_advanced_uuid
                    } else {
                        FeatureWorldToolsR.string.settings_parcel_admin_advanced_enter_uuid
                    },
                ),
            )
        }
        if (showUuidFallback) {
            ThemedTextField(
                value = addUuidText,
                onValueChange = {
                    if (canManage) {
                        addUuidText = it
                        addUuidError = null
                        residentSearchError = null
                    }
                },
                readOnly = !canManage,
                label = { Text(stringResource(FeatureWorldToolsR.string.settings_parcel_admin_resident_uuid_advanced)) },
                isError = addUuidError != null,
                supportingText = addUuidError?.let { err -> { Text(err) } },
                singleLine = true,
                modifier =
                Modifier
                    .fillMaxWidth()
                    .worldTextInputFocus(host.worldInput)
                    .linkpointFieldError(addUuidError)
                    .testTag("parcel_resident_uuid_input"),
            )
        }
        AdaptiveActionButtonGroup(
            modifier = Modifier.fillMaxWidth(),
            horizontalSpacing = LocalLinkpointLook.current.densityTokens.listSpacing,
        ) { itemModifier ->
            ThemedButton(
                onClick = {
                    val fallbackQueryUuid = parseFallbackUuid(residentQuery)
                    val validation =
                        validateParcelAccessInput(
                            selectedResident = selectedResident,
                            showUuidFallback = showUuidFallback,
                            uuidText =
                            if (addUuidText.isNotBlank()) {
                                addUuidText
                            } else {
                                fallbackQueryUuid
                                    ?.toString()
                                    .orEmpty()
                            },
                        )
                    residentSearchError = validation.searchError?.asString(ctx)
                    addUuidError = validation.uuidError?.asString(ctx)
                    val uid = validation.agentId
                    if (uid != null) {
                        if (host.session.updateParcelAccessList(
                                false,
                                (
                                    allowedList +
                                        ParcelAccessEntry(uid, name = selectedResident?.name.orEmpty())
                                    ).distinctBy { it.agentId },
                            )
                        ) {
                            addUuidText = ""
                            selectedResident = null
                            retryAction = null
                            actionFeedback =
                                AsyncActionFeedback.Success(
                                    ctx.getString(FeatureWorldToolsR.string.settings_parcel_admin_added_allowed_feedback),
                                )
                        } else {
                            retryAction = null
                            actionFeedback =
                                AsyncActionFeedback.Error(
                                    ctx.getString(FeatureWorldToolsR.string.settings_parcel_admin_not_authorized),
                                )
                        }
                    }
                },
                enabled = canManage,
                modifier = itemModifier.defaultMinSize(minHeight = 48.dp),
                variant = ThemedButtonVariant.OUTLINED,
            ) { Text(stringResource(FeatureWorldToolsR.string.settings_parcel_admin_add_allowed)) }
            ThemedButton(
                onClick = {
                    val fallbackQueryUuid = parseFallbackUuid(residentQuery)
                    val validation =
                        validateParcelAccessInput(
                            selectedResident = selectedResident,
                            showUuidFallback = showUuidFallback,
                            uuidText =
                            if (addUuidText.isNotBlank()) {
                                addUuidText
                            } else {
                                fallbackQueryUuid
                                    ?.toString()
                                    .orEmpty()
                            },
                        )
                    residentSearchError = validation.searchError?.asString(ctx)
                    addUuidError = validation.uuidError?.asString(ctx)
                    val uid = validation.agentId
                    if (uid != null) {
                        val displayName =
                            selectedResident?.name?.takeIf { it.isNotBlank() }
                                ?: knownNames[uid]?.takeIf { it.isNotBlank() }
                                ?: uid.toString()
                        pendingBanTarget = PendingParcelBanTarget(
                            agentId = uid,
                            displayName = displayName,
                            entryName = selectedResident?.name.orEmpty(),
                            clearManualInputs = true,
                        )
                    }
                },
                enabled = canManage,
                modifier = itemModifier.defaultMinSize(minHeight = 48.dp),
                variant = ThemedButtonVariant.OUTLINED,
            ) { Text(stringResource(FeatureWorldToolsR.string.settings_parcel_admin_ban_resident)) }
        }

        Text(
            stringResource(FeatureWorldToolsR.string.settings_parcel_admin_allowed, allowedList.size),
            style = MaterialTheme.typography.labelLarge,
        )
        for (entry in allowedList) {
            val rawEntryLabel = resolveResidentDisplayName(entry.name, knownNames[entry.agentId])
            val entryLabel = resolveParcelAccessResidentLabel(
                rawLabel = rawEntryLabel,
                agentId = entry.agentId,
                selfId = host.session.selfId,
                hideNames = privacyPolicy.hideNames,
                anonymousLabel = anonymousResidentLabel,
            )
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(entryLabel, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                ThemedEntityIconButton(
                    actionLabel = stringResource(FeatureWorldToolsR.string.settings_parcel_admin_remove_allowed),
                    entityName = entryLabel,
                    icon = LinkpointIcons.Action.Trash,
                    enabled = canManage,
                    onClick = {
                        host.session.updateParcelAccessList(
                            false,
                            allowedList.filterNot {
                                it.agentId ==
                                    entry.agentId
                            },
                        )
                    },
                )
            }
        }

        Text(
            stringResource(FeatureWorldToolsR.string.settings_parcel_admin_banned, bannedList.size),
            style = MaterialTheme.typography.labelLarge,
        )
        for (entry in bannedList) {
            val rawEntryLabel = resolveResidentDisplayName(entry.name, knownNames[entry.agentId])
            val entryLabel = resolveParcelAccessResidentLabel(
                rawLabel = rawEntryLabel,
                agentId = entry.agentId,
                selfId = host.session.selfId,
                hideNames = privacyPolicy.hideNames,
                anonymousLabel = anonymousResidentLabel,
            )
            val expiryLabel = formatParcelBanRemainingDuration(ctx, entry.time)
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            ) {
                Text(entryLabel, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                Text(
                    text = expiryLabel,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.testTag("parcel_ban_expiry_${entry.agentId}"),
                )
                ThemedEntityIconButton(
                    actionLabel = stringResource(FeatureWorldToolsR.string.settings_parcel_admin_unban),
                    entityName = entryLabel,
                    icon = LinkpointIcons.Action.Trash,
                    enabled = canManage,
                    onClick = {
                        host.session.updateParcelAccessList(
                            true,
                            bannedList.filterNot {
                                it.agentId ==
                                    entry.agentId
                            },
                        )
                    },
                )
            }
        }
    }
}

@Composable
fun ParcelAdminScreenState.TerraformTabContent(
    p: ParcelInfo,
    region: RegionInfo?,
    canManage: Boolean,
    isConnected: Boolean,
) {
    ThemedFlowActionRow(
        modifier = Modifier
            .fillMaxWidth()
            .selectableGroup(),
        horizontalSpacing = LocalLinkpointLook.current.densityTokens.listSpacing,
        verticalSpacing = LocalLinkpointLook.current.densityTokens.listSpacing,
    ) {
        ThemedChip(
            selected = landToolMode == ParcelLandToolMode.PARCEL_BOUNDS,
            onClick = { landToolMode = ParcelLandToolMode.PARCEL_BOUNDS },
            label = { Text(stringResource(FeatureWorldToolsR.string.settings_parcel_bounds_mode_tab)) },
            modifier = Modifier.testTag("parcel_land_mode_bounds"),
        )
        ThemedChip(
            selected = landToolMode == ParcelLandToolMode.TERRAFORM_BRUSH,
            onClick = { landToolMode = ParcelLandToolMode.TERRAFORM_BRUSH },
            label = { Text(stringResource(FeatureWorldToolsR.string.settings_parcel_terraform_mode_tab)) },
            modifier = Modifier.testTag("parcel_land_mode_terraform"),
        )
    }

    if (landToolMode == ParcelLandToolMode.PARCEL_BOUNDS) {
        ParcelBoundsSelectorSection(
            host = host,
            parcel = p,
            onFeedback = { fb ->
                retryAction = null
                actionFeedback = fb
            },
        )
    } else {
        var terraformBrushExpanded by rememberSaveable {
            mutableStateOf(isParcelEstateSectionDefaultExpanded(ParcelEstateSectionIds.PARCEL_TERRAFORM_BRUSH))
        }
        ThemedAccordionSection(
            title = stringResource(FeatureWorldToolsR.string.world_parcel_section_terraform_brush),
            expanded = terraformBrushExpanded,
            onToggle = { terraformBrushExpanded = !terraformBrushExpanded },
            count = TerraformAction.entries.size,
            modifier = Modifier.testTag("parcel_terraform_brush_accordion"),
            containerModifier = Modifier.fillMaxWidth(),
        ) {
            Text(
                stringResource(FeatureWorldToolsR.string.settings_parcel_admin_applies_a_second_life_modifyland),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            ThemedFlowActionRow(
                modifier = Modifier.selectableGroup(),
                horizontalSpacing = 6.dp,
            ) {
                for (act in TerraformAction.entries) {
                    ThemedChip(
                        selected = terraformAction == act,
                        onClick = { terraformAction = act },
                        label = { Text(stringResource(act.labelRes())) },
                    )
                }
            }
            Text(
                stringResource(
                    FeatureWorldToolsR.string.settings_parcel_admin_brush_size,
                    when (brushSize) {
                        0 -> stringResource(FeatureWorldToolsR.string.settings_parcel_admin_brush_small)
                        1 -> stringResource(FeatureWorldToolsR.string.world_build_studio_shininess_medium)
                        else -> stringResource(FeatureWorldToolsR.string.settings_parcel_admin_brush_large)
                    },
                ),
                style = MaterialTheme.typography.labelMedium,
            )
            ThemedFlowActionRow(
                modifier = Modifier.selectableGroup(),
                horizontalSpacing = LocalLinkpointLook.current.densityTokens.listSpacing,
            ) {
                listOf(0 to "Small", 1 to "Medium", 2 to "Large").forEach { (sz, lbl) ->
                    ThemedChip(
                        selected = brushSize == sz,
                        onClick = { brushSize = sz },
                        label = { Text(lbl) },
                    )
                }
            }
            ThemedLabeledSlider(
                label = stringResource(FeatureWorldToolsR.string.settings_parcel_admin_brush_radius),
                value = brushRadius,
                onValueChange = { brushRadius = it },
                valueRange = 2f..12f,
                unit = SliderValueUnit.METERS,
            )
            val canTerraform = host.session.canTerraformCurrentParcel(parcel = p, region = region)
            val terraformActionLabel = stringResource(terraformAction.labelRes())
            ThemedButton(
                onClick = {
                    val applied = host.session.terraformLand(
                        terraformAction,
                        brushSize = brushSize,
                        radiusMeters = brushRadius,
                    )
                    retryAction = null
                    actionFeedback = if (applied) {
                        AsyncActionFeedback.Success(
                            "Applied $terraformActionLabel brush around avatar.",
                        )
                    } else {
                        AsyncActionFeedback.Error(
                            ctx.getString(
                                if (region?.blockTerraform == true) {
                                    FeatureWorldToolsR.string.world_terrain_sculpt_blocked_region
                                } else {
                                    FeatureWorldToolsR.string.world_terrain_sculpt_blocked_parcel
                                },
                            ),
                        )
                    }
                },
                enabled = canTerraform,
                modifier =
                Modifier
                    .fillMaxWidth()
                    .defaultMinSize(
                        minHeight = 48.dp,
                    ).testTag("parcel_terraform_apply"),
            ) {
                Text(stringResource(FeatureWorldToolsR.string.settings_parcel_admin_apply_brush_here, terraformActionLabel))
            }
            ThemedButton(
                onClick = {
                    retryAction = null
                    actionFeedback = runCatching {
                        host.session.undoTerraform()
                    }.fold(
                        onSuccess = {
                            AsyncActionFeedback.Success(
                                ctx.getString(FeatureWorldToolsR.string.settings_parcel_admin_undo_terrain_requested),
                            )
                        },
                        onFailure = {
                            AsyncActionFeedback.Error(
                                ctx.getString(UiComponentsR.string.shell_reconnecting_action_unavailable),
                            )
                        },
                    )
                },
                variant = ThemedButtonVariant.OUTLINED,
                enabled = canTerraform && isConnected,
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("parcel_terraform_undo"),
            ) {
                Icon(
                    imageVector = LinkpointIcons.Action.Undo,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(LocalLinkpointDensity.current.listSpacing))
                Text(stringResource(FeatureWorldToolsR.string.settings_parcel_admin_undo_terrain))
            }
            ThemedButton(
                onClick = {
                    val _ = host.requestAppNavigation(
                        tab = "WORLD",
                        clearMoreScreen = true,
                        worldTool = ActiveWorldTool.TERRAIN_SCULPT.name,
                    )
                },
                variant = ThemedButtonVariant.TONAL,
                enabled = isConnected,
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("parcel_terraform_open_3d_sculpt"),
            ) {
                Text(stringResource(FeatureWorldToolsR.string.world_terrain_sculpt_open_3d_button))
            }
        }
    }
}
