package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.model.AvatarClassifiedSummary
import app.linkpoint.core.model.AvatarPickSummary
import app.linkpoint.core.model.RegionInfo
import app.linkpoint.core.net.Messages
import app.linkpoint.core.util.runCatchingCancellable
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.AdaptiveCardActionBar
import app.linkpoint.viewer.ui.components.AdaptiveCardActionStrategy
import app.linkpoint.viewer.ui.components.AdaptiveCardButtonAction
import app.linkpoint.viewer.ui.components.AsyncLoadState
import app.linkpoint.viewer.ui.components.SkeletonDetail
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.linkpointFieldError
import app.linkpoint.viewer.ui.components.worldTextInputFocus
import kotlinx.coroutines.launch
import java.util.UUID
import app.linkpoint.feature.social.R as FeatureSocialR
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

@Composable
fun ProfileExtrasDialogState.PicksTabContent(
    host: ViewerHost,
    id: UUID,
    isOwnProfile: Boolean,
    currentRegion: RegionInfo?,
    picksLoadFailedMsg: String,
    onDismiss: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val rlvaEnabled by host.rlvaEnabled.collectAsStateWithLifecycle()
    val rlvaRestrictions by host.session.rlvaRestrictions.collectAsStateWithLifecycle()
    val locationRestrictedByRlva = remember(rlvaEnabled, rlvaRestrictions) {
        rlvaEnabled && !host.session.rlva.canShowLocation()
    }
    if (isOwnProfile) {
        ThemedButton(
            onClick = {
                if (showPickForm) {
                    showPickForm = false
                    editingPickId = null
                } else {
                    editingPickId = null
                    val defaultTitle = currentRegion?.name.orEmpty()
                    pickTitleInput = defaultTitle
                    pickDescInput = ""
                    pickUseCurrentLoc = true
                    pickBaselineTitle = defaultTitle
                    pickBaselineDesc = ""
                    pickBaselineUseCurrentLoc = true
                    showPickForm = true
                }
                statusText = null
            },
            enabled = showPickForm || !locationRestrictedByRlva,
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 48.dp)
                .testTag("profile_add_pick_toggle"),
            variant = ThemedButtonVariant.OUTLINED,
        ) {
            Icon(LinkpointIcons.World.AddLocation, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(LocalLinkpointDensity.current.compactSpacing))
            Text(
                stringResource(
                    if (showPickForm) {
                        FeatureSocialR.string.social_profile_hide_pick_form
                    } else {
                        FeatureSocialR.string.social_profile_add_pick_here
                    },
                ),
            )
        }
        if (locationRestrictedByRlva) {
            Text(
                text = stringResource(UiComponentsR.string.core_notice_rlva_location_restricted),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("profile_picks_rlva_location_restricted"),
            )
        }
        if (showPickForm) {
            val isEditingPick = editingPickId != null
            val effectivePickUseCurrentLoc = pickUseCurrentLoc && !locationRestrictedByRlva
            ThemedSectionTitle(
                stringResource(
                    if (isEditingPick) {
                        FeatureSocialR.string.social_profile_edit_pick
                    } else {
                        FeatureSocialR.string.social_profile_new_pick
                    },
                ),
            )
            ThemedTextField(
                value = pickTitleInput,
                onValueChange = { pickTitleInput = it.take(63) },
                label = { Text(stringResource(FeatureSocialR.string.social_profile_extras_pick_title)) },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .worldTextInputFocus(host.worldInput)
                    .testTag("profile_pick_title_input"),
            )
            ThemedTextField(
                value = pickDescInput,
                onValueChange = { pickDescInput = it.take(512) },
                label = { Text(stringResource(FeatureSocialR.string.social_profile_extras_description)) },
                minLines = 2,
                modifier = Modifier
                    .fillMaxWidth()
                    .worldTextInputFocus(host.worldInput)
                    .testTag("profile_pick_desc_input"),
            )
            if (isEditingPick) {
                ThemedSwitchRow(
                    title = stringResource(FeatureSocialR.string.social_profile_extras_set_current_location),
                    summary = if (locationRestrictedByRlva) {
                        stringResource(UiComponentsR.string.core_notice_rlva_location_restricted)
                    } else {
                        currentRegion?.name?.let {
                            stringResource(FeatureSocialR.string.social_profile_current_region, it)
                        }
                    },
                    checked = effectivePickUseCurrentLoc,
                    onCheckedChange = { pickUseCurrentLoc = it },
                    enabled = !locationRestrictedByRlva,
                    modifier = Modifier.testTag("profile_pick_relocate_switch"),
                )
            }
            val pickFormSpacing = LocalLinkpointLook.current.densityTokens.listSpacing
            AdaptiveCardActionBar(
                strategy = AdaptiveCardActionStrategy.STACKED_ROWS,
                horizontalSpacing = pickFormSpacing,
                verticalSpacing = pickFormSpacing,
                actions = listOf(
                    AdaptiveCardButtonAction(
                        label = stringResource(
                            if (isEditingPick) {
                                FeatureSocialR.string.social_profile_update_pick
                            } else {
                                FeatureSocialR.string.social_profile_save_pick
                            },
                        ),
                        enabled = isEditingPick || !locationRestrictedByRlva,
                        onClick = {
                            val targetPickId = editingPickId ?: UUID.randomUUID()
                            val existing = selectedPick?.takeIf { it.pickId == targetPickId }
                            val preservedPos = if (isEditingPick && !effectivePickUseCurrentLoc && existing != null) {
                                Triple(existing.posGlobalX, existing.posGlobalY, existing.posGlobalZ)
                            } else {
                                null
                            }
                            val result = runCatching {
                                host.session.savePick(
                                    name = pickTitleInput,
                                    description = pickDescInput,
                                    pickId = targetPickId,
                                    posGlobal = preservedPos,
                                    parcelId = if (preservedPos != null) existing?.parcelId else null,
                                    snapshotId = existing?.snapshotId?.takeUnless { it == Messages.NULL_UUID },
                                )
                            }
                            if (result.isSuccess) {
                                val savedId = result.getOrThrow()
                                val title = pickTitleInput.trim().ifBlank {
                                    context.getString(FeatureSocialR.string.social_profile_pick_default_name)
                                }
                                picks = if (picks.any { it.pickId == savedId }) {
                                    picks.map { if (it.pickId == savedId) AvatarPickSummary(savedId, title) else it }
                                } else {
                                    picks + AvatarPickSummary(savedId, title)
                                }
                                picksState = if (picks.isEmpty()) AsyncLoadState.Empty() else AsyncLoadState.Loaded(picks)
                                if (existing != null) {
                                    selectedPick = existing.copy(
                                        name = title,
                                        description = pickDescInput.trim(),
                                    )
                                }
                                editingPickId = null
                                pickTitleInput = ""
                                pickDescInput = ""
                                showPickForm = false
                                setStatus(context.getString(if (isEditingPick) FeatureSocialR.string.social_profile_status_updated_pick else FeatureSocialR.string.social_profile_status_saved_pick))
                            } else {
                                setStatus(
                                    result.toProfileUserFacingError(context, fallbackResId = FeatureSocialR.string.social_profile_error_save_pick),
                                    isError = true,
                                )
                            }
                        },
                        testTag = "profile_save_pick_btn",
                    ),
                    AdaptiveCardButtonAction(
                        label = stringResource(ViewerResourceBridge.stringResByName("social_info_cancel", "Cancel")),
                        onClick = {
                            showPickForm = false
                            editingPickId = null
                        },
                        variant = ThemedButtonVariant.TEXT,
                    ),
                ),
            )
        }
    }

    val untitledPickLabel = stringResource(ViewerResourceBridge.stringResByName("social_profile_untitled_pick", "Untitled Pick"))
    ProfileSelectableEntryList(
        state = picksState,
        loadingLabel = stringResource(ViewerResourceBridge.stringResByName("social_profile_extras_loading_picks", "Loading picks…")),
        emptyMessage = stringResource(FeatureSocialR.string.social_profile_extras_no_picks_listed),
        errorMessage = picksLoadFailedMsg,
        testTagPrefix = "profile_picks",
        isOwnProfile = isOwnProfile,
        deleteContentDescription = stringResource(FeatureSocialR.string.social_profile_extras_delete_pick_cd),
        isSelected = { selectedPick?.pickId == it.pickId },
        itemLabel = { it.name.ifBlank { untitledPickLabel } },
        itemTestTag = { "profile_pick_item_${it.pickId}" },
        deleteTestTag = { "profile_pick_delete_${it.pickId}" },
        onRetry = { picksLoadAttempt++ },
        onSelect = { pk ->
            scope.launch {
                pickDetailLoading = true
                statusText = null
                try {
                    val detail = runCatchingCancellable { host.session.requestPickDetail(id, pk.pickId) }.getOrNull()
                    selectedPick = detail
                    if (detail == null) {
                        setStatus(
                            context.getString(
                                FeatureSocialR.string.social_profile_status_load_item_failed,
                                pk.name.ifBlank {
                                    context.getString(FeatureSocialR.string.social_profile_pick_fallback_name)
                                },
                            ),
                            isError = true,
                        )
                    }
                } finally {
                    pickDetailLoading = false
                }
            }
        },
        onDelete = { pk -> pendingDeletePick = pk },
    )

    ProfileLocationDetailPanel(
        host = host,
        isLoading = pickDetailLoading,
        loadingLabel = stringResource(FeatureSocialR.string.social_profile_loading_pick_details),
        detail = selectedPick?.let { d ->
            ProfileLocationDetail(
                snapshotId = d.snapshotId,
                name = d.name,
                description = d.description,
                simName = d.simName,
                posGlobalX = d.posGlobalX,
                posGlobalY = d.posGlobalY,
                posGlobalZ = d.posGlobalZ,
            )
        },
        snapshotDefaultLabel = stringResource(ViewerResourceBridge.stringResByName("social_profile_extras_pick_default", "Pick")),
        fallbackTitle = stringResource(FeatureSocialR.string.social_profile_pick_details),
        isOwnProfile = isOwnProfile,
        editTestTag = "profile_pick_edit_btn",
        teleportTestTag = "profile_pick_teleport",
        teleportLabel = stringResource(ViewerResourceBridge.stringResByName("social_profile_extras_teleport_to_pick", "Teleport to Pick")),
        onEdit = {
            val d = selectedPick ?: return@ProfileLocationDetailPanel
            editingPickId = d.pickId
            pickTitleInput = d.name
            pickDescInput = d.description
            pickUseCurrentLoc = false
            pickBaselineTitle = d.name
            pickBaselineDesc = d.description
            pickBaselineUseCurrentLoc = false
            showPickForm = true
            statusText = null
        },
        onTeleport = { simName, lx, ly, lz ->
            onDismiss()
            host.teleportToLocation(simName, lx, ly, lz)
        },
    )
}

@Composable
fun ProfileExtrasDialogState.ClassifiedsTabContent(
    host: ViewerHost,
    id: UUID,
    isOwnProfile: Boolean,
    currentRegion: RegionInfo?,
    classifiedsLoadFailedMsg: String,
    onDismiss: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val cs = MaterialTheme.colorScheme
    val rlvaEnabled by host.rlvaEnabled.collectAsStateWithLifecycle()
    val rlvaRestrictions by host.session.rlvaRestrictions.collectAsStateWithLifecycle()
    val locationRestrictedByRlva = remember(rlvaEnabled, rlvaRestrictions) {
        rlvaEnabled && !host.session.rlva.canShowLocation()
    }
    if (isOwnProfile) {
        ThemedButton(
            onClick = {
                if (showAdForm) {
                    showAdForm = false
                    editingAdId = null
                } else {
                    editingAdId = null
                    adTitleInput = ""
                    adDescInput = ""
                    adFeeInput = "50"
                    adCategory = ClassifiedCategory.SHOPPING
                    adAutoRenew = false
                    adMature = false
                    adUseCurrentLoc = true
                    adBaselineTitle = ""
                    adBaselineDesc = ""
                    adBaselineFee = "50"
                    adBaselineCategory = ClassifiedCategory.SHOPPING
                    adBaselineAutoRenew = false
                    adBaselineMature = false
                    adBaselineUseCurrentLoc = true
                    showAdForm = true
                }
                statusText = null
            },
            enabled = showAdForm || !locationRestrictedByRlva,
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 48.dp)
                .testTag("profile_add_classified_toggle"),
            variant = ThemedButtonVariant.OUTLINED,
        ) {
            Text(
                stringResource(
                    if (showAdForm) {
                        FeatureSocialR.string.social_profile_hide_ad_form
                    } else {
                        FeatureSocialR.string.social_profile_create_classified_ad
                    },
                ),
            )
        }
        if (locationRestrictedByRlva) {
            Text(
                text = stringResource(UiComponentsR.string.core_notice_rlva_location_restricted),
                style = MaterialTheme.typography.labelSmall,
                color = cs.error,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("profile_classifieds_rlva_location_restricted"),
            )
        }
        if (showAdForm) {
            val isEditingAd = editingAdId != null
            val effectiveAdUseCurrentLoc = adUseCurrentLoc && !locationRestrictedByRlva
            ThemedSectionTitle(
                stringResource(
                    if (isEditingAd) {
                        FeatureSocialR.string.social_profile_edit_classified_listing
                    } else {
                        FeatureSocialR.string.social_profile_new_classified_listing
                    },
                ),
            )
            ThemedTextField(
                value = adTitleInput,
                onValueChange = { adTitleInput = it.take(63) },
                label = { Text(stringResource(FeatureSocialR.string.social_profile_extras_listing_title)) },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .worldTextInputFocus(host.worldInput)
                    .testTag("profile_classified_title_input"),
            )
            ThemedTextField(
                value = adDescInput,
                onValueChange = { adDescInput = it.take(512) },
                label = { Text(stringResource(FeatureSocialR.string.social_profile_extras_description)) },
                minLines = 2,
                modifier = Modifier
                    .fillMaxWidth()
                    .worldTextInputFocus(host.worldInput)
                    .testTag("profile_classified_desc_input"),
            )
            ThemedTextField(
                value = adFeeInput,
                onValueChange = { raw ->
                    adFeeInput = raw.filter(Char::isDigit).take(6)
                    adFeeError = null
                },
                label = { Text(stringResource(FeatureSocialR.string.social_profile_extras_weekly_listing_fee_l)) },
                isError = adFeeError != null,
                supportingText = adFeeError?.let { err -> { Text(err) } },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier
                    .fillMaxWidth()
                    .worldTextInputFocus(host.worldInput)
                    .linkpointFieldError(adFeeError)
                    .testTag("profile_classified_fee_input"),
            )
            ThemedFlowActionRow(
                modifier = Modifier.selectableGroup(),
                horizontalSpacing = 6.dp,
            ) {
                for (cat in ClassifiedCategory.entries) {
                    ThemedChip(
                        label = stringResource(cat.labelRes),
                        selected = adCategory == cat,
                        role = Role.RadioButton,
                        onClick = { adCategory = cat },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("profile_classified_cat_${cat.name.lowercase()}"),
                    )
                }
            }
            ThemedSwitchRow(
                title = stringResource(FeatureSocialR.string.social_profile_extras_auto_renew_weekly),
                checked = adAutoRenew,
                onCheckedChange = { adAutoRenew = it },
                modifier = Modifier.testTag("profile_classified_autorenew_switch"),
            )
            ThemedSwitchRow(
                title = stringResource(FeatureSocialR.string.social_profile_extras_mature_listing),
                checked = adMature,
                onCheckedChange = { adMature = it },
                modifier = Modifier.testTag("profile_classified_mature_switch"),
            )
            if (isEditingAd) {
                ThemedSwitchRow(
                    title = stringResource(FeatureSocialR.string.social_profile_extras_set_current_location),
                    summary = if (locationRestrictedByRlva) {
                        stringResource(UiComponentsR.string.core_notice_rlva_location_restricted)
                    } else {
                        currentRegion?.name?.let {
                            stringResource(FeatureSocialR.string.social_profile_current_region, it)
                        }
                    },
                    checked = effectiveAdUseCurrentLoc,
                    onCheckedChange = { adUseCurrentLoc = it },
                    enabled = !locationRestrictedByRlva,
                    modifier = Modifier.testTag("profile_classified_relocate_switch"),
                )
            }
            val adFormSpacing = LocalLinkpointLook.current.densityTokens.listSpacing
            AdaptiveCardActionBar(
                strategy = AdaptiveCardActionStrategy.STACKED_ROWS,
                horizontalSpacing = adFormSpacing,
                verticalSpacing = adFormSpacing,
                actions = listOf(
                    AdaptiveCardButtonAction(
                        label = stringResource(
                            if (isEditingAd) {
                                FeatureSocialR.string.social_profile_update_classified
                            } else {
                                FeatureSocialR.string.social_profile_publish_classified
                            },
                        ),
                        enabled = isEditingAd || !locationRestrictedByRlva,
                        onClick = {
                            val parsedFee = adFeeInput.toIntOrNull()
                            if (parsedFee == null || parsedFee < 0) {
                                adFeeError = context.getString(FeatureSocialR.string.social_profile_classified_err_invalid_fee)
                                return@AdaptiveCardButtonAction
                            }
                            adFeeError = null
                            val targetAdId = editingAdId ?: UUID.randomUUID()
                            val existing = selectedClassified?.takeIf { it.classifiedId == targetAdId }
                            val preservedPos = if (isEditingAd && !effectiveAdUseCurrentLoc && existing != null) {
                                Triple(existing.posGlobalX, existing.posGlobalY, existing.posGlobalZ)
                            } else {
                                null
                            }
                            val flags = (if (adMature) ProfileFlagBits.CLASSIFIED_MATURE else 0) or
                                (if (adAutoRenew) ProfileFlagBits.CLASSIFIED_AUTO_RENEW else 0)
                            val result = runCatching {
                                host.session.saveClassified(
                                    name = adTitleInput,
                                    description = adDescInput,
                                    classifiedId = targetAdId,
                                    priceForListing = parsedFee,
                                    category = adCategory.id.toLong(),
                                    classifiedFlags = flags,
                                    posGlobal = preservedPos,
                                    parcelId = if (preservedPos != null) existing?.parcelId else null,
                                    snapshotId = existing?.snapshotId?.takeUnless { it == Messages.NULL_UUID },
                                )
                            }
                            if (result.isSuccess) {
                                val cid = result.getOrThrow()
                                val title = adTitleInput.trim().ifBlank {
                                    context.getString(FeatureSocialR.string.social_profile_classified_ad_default_title)
                                }
                                classifieds = if (classifieds.any { it.classifiedId == cid }) {
                                    classifieds.map { if (it.classifiedId == cid) AvatarClassifiedSummary(cid, title) else it }
                                } else {
                                    classifieds + AvatarClassifiedSummary(cid, title)
                                }
                                classifiedsState = if (classifieds.isEmpty()) AsyncLoadState.Empty() else AsyncLoadState.Loaded(classifieds)
                                if (existing != null) {
                                    selectedClassified = existing.copy(
                                        name = title,
                                        description = adDescInput.trim(),
                                        priceForListing = parsedFee,
                                        category = adCategory.id,
                                        flags = flags,
                                    )
                                }
                                editingAdId = null
                                adTitleInput = ""
                                adDescInput = ""
                                showAdForm = false
                                setStatus(context.getString(if (isEditingAd) FeatureSocialR.string.social_profile_status_updated_classified else FeatureSocialR.string.social_profile_status_published_classified))
                            } else {
                                setStatus(
                                    result.toProfileUserFacingError(context, fallbackResId = FeatureSocialR.string.social_profile_error_publish_classified),
                                    isError = true,
                                )
                            }
                        },
                        testTag = "profile_save_classified_btn",
                    ),
                    AdaptiveCardButtonAction(
                        label = stringResource(ViewerResourceBridge.stringResByName("social_info_cancel", "Cancel")),
                        onClick = {
                            showAdForm = false
                            editingAdId = null
                        },
                        variant = ThemedButtonVariant.TEXT,
                    ),
                ),
            )
        }
    }

    val untitledAdLabel = stringResource(ViewerResourceBridge.stringResByName("social_profile_untitled_ad", "Untitled Ad"))
    ProfileSelectableEntryList(
        state = classifiedsState,
        loadingLabel = stringResource(FeatureSocialR.string.social_profile_extras_loading_classifieds),
        emptyMessage = stringResource(FeatureSocialR.string.social_profile_extras_no_classifieds_listed),
        errorMessage = classifiedsLoadFailedMsg,
        testTagPrefix = "profile_classifieds",
        isOwnProfile = isOwnProfile,
        deleteContentDescription = stringResource(FeatureSocialR.string.social_profile_extras_delete_classified_cd),
        isSelected = { selectedClassified?.classifiedId == it.classifiedId },
        itemLabel = { it.name.ifBlank { untitledAdLabel } },
        itemTestTag = { "profile_classified_item_${it.classifiedId}" },
        deleteTestTag = { "profile_classified_delete_${it.classifiedId}" },
        onRetry = { classifiedsLoadAttempt++ },
        onSelect = { ad ->
            scope.launch {
                classifiedDetailLoading = true
                statusText = null
                try {
                    val detail = runCatchingCancellable {
                        host.session.requestClassifiedDetail(ad.classifiedId)
                    }.getOrNull()
                    selectedClassified = detail
                    if (detail == null) {
                        setStatus(
                            context.getString(
                                FeatureSocialR.string.social_profile_status_load_item_failed,
                                ad.name.ifBlank {
                                    context.getString(FeatureSocialR.string.social_profile_listing_fallback_name)
                                },
                            ),
                            isError = true,
                        )
                    }
                } finally {
                    classifiedDetailLoading = false
                }
            }
        },
        onDelete = { ad -> pendingDeleteClassified = ad },
    )

    ProfileLocationDetailPanel(
        host = host,
        isLoading = classifiedDetailLoading,
        loadingLabel = stringResource(FeatureSocialR.string.social_profile_loading_listing_details),
        detail = selectedClassified?.let { d ->
            ProfileLocationDetail(
                snapshotId = d.snapshotId,
                name = d.name,
                description = d.description,
                simName = d.simName,
                posGlobalX = d.posGlobalX,
                posGlobalY = d.posGlobalY,
                posGlobalZ = d.posGlobalZ,
            )
        },
        snapshotDefaultLabel = stringResource(FeatureSocialR.string.social_profile_extras_classified_default),
        fallbackTitle = stringResource(FeatureSocialR.string.social_profile_classified_details),
        isOwnProfile = isOwnProfile,
        editTestTag = "profile_classified_edit_btn",
        teleportTestTag = "profile_classified_teleport",
        teleportLabel = stringResource(FeatureSocialR.string.social_profile_extras_teleport_to_listing),
        onEdit = {
            val d = selectedClassified ?: return@ProfileLocationDetailPanel
            editingAdId = d.classifiedId
            adTitleInput = d.name
            adDescInput = d.description
            adFeeInput = d.priceForListing.toString()
            adCategory = ClassifiedCategory.fromId(d.category)
            adAutoRenew = (d.flags and ProfileFlagBits.CLASSIFIED_AUTO_RENEW) != 0
            adMature = (d.flags and ProfileFlagBits.CLASSIFIED_MATURE) != 0
            adUseCurrentLoc = false
            adBaselineTitle = d.name
            adBaselineDesc = d.description
            adBaselineFee = d.priceForListing.toString()
            adBaselineCategory = ClassifiedCategory.fromId(d.category)
            adBaselineAutoRenew = (d.flags and ProfileFlagBits.CLASSIFIED_AUTO_RENEW) != 0
            adBaselineMature = (d.flags and ProfileFlagBits.CLASSIFIED_MATURE) != 0
            adBaselineUseCurrentLoc = false
            showAdForm = true
            statusText = null
        },
        onTeleport = { simName, lx, ly, lz ->
            onDismiss()
            host.teleportToLocation(simName, lx, ly, lz)
        },
        extraMetadata = {
            val d = selectedClassified ?: return@ProfileLocationDetailPanel
            val classifiedMetaBase = stringResource(
                ViewerResourceBridge.stringResByName("social_profile_classified_meta_base", "%1\$s · L\$%2\$d"),
                stringResource(ClassifiedCategory.fromId(d.category).labelRes),
                d.priceForListing,
            )
            val autoRenewSuffix = if ((d.flags and ProfileFlagBits.CLASSIFIED_AUTO_RENEW) != 0) {
                stringResource(FeatureSocialR.string.social_profile_classified_auto_renew_suffix)
            } else {
                ""
            }
            val matureSuffix = if ((d.flags and ProfileFlagBits.CLASSIFIED_MATURE) != 0) {
                stringResource(FeatureSocialR.string.social_profile_classified_mature_suffix)
            } else {
                ""
            }
            Text(
                buildString {
                    append(classifiedMetaBase)
                    if (d.parcelName.isNotBlank()) append(" · ${d.parcelName}")
                    append(autoRenewSuffix)
                    append(matureSuffix)
                },
                style = MaterialTheme.typography.labelSmall,
                color = cs.onSurfaceVariant,
            )
        },
    )
}

private data class ProfileLocationDetail(
    val snapshotId: UUID,
    val name: String,
    val description: String,
    val simName: String,
    val posGlobalX: Double,
    val posGlobalY: Double,
    val posGlobalZ: Double,
)

@Composable
private fun ProfileLocationDetailPanel(
    host: ViewerHost,
    isLoading: Boolean,
    loadingLabel: String,
    detail: ProfileLocationDetail?,
    snapshotDefaultLabel: String,
    fallbackTitle: String,
    isOwnProfile: Boolean,
    editTestTag: String,
    teleportTestTag: String,
    teleportLabel: String,
    onEdit: () -> Unit,
    onTeleport: (simName: String, lx: Float, ly: Float, lz: Float) -> Unit,
    extraMetadata: (@Composable () -> Unit)? = null,
) {
    val cs = MaterialTheme.colorScheme
    if (isLoading) {
        SkeletonDetail(
            modifier = Modifier.fillMaxWidth(),
            contentDescription = loadingLabel,
        )
    }
    detail?.let { d ->
        ThemedHorizontalDivider()
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            verticalAlignment = Alignment.Top,
        ) {
            if (d.snapshotId != Messages.NULL_UUID) {
                ProfileTexturePreview(
                    host = host,
                    textureId = d.snapshotId,
                    contentDescription = stringResource(
                        R.string.social_profile_extras_item_snapshot_cd,
                        d.name.ifBlank { snapshotDefaultLabel },
                    ),
                    previewSize = 64.dp,
                    modifier = Modifier.size(64.dp),
                )
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing)) {
                ThemedSectionTitle(
                    d.name.ifBlank { fallbackTitle },
                )
                Text(
                    d.description.ifBlank { stringResource(R.string.social_profile_no_description) },
                    style = MaterialTheme.typography.bodySmall,
                )
                extraMetadata?.invoke()
                if (d.simName.isNotBlank()) {
                    Text(
                        formatGlobalLocation(d.simName, d.posGlobalX, d.posGlobalY, d.posGlobalZ),
                        style = MaterialTheme.typography.labelSmall,
                        color = cs.onSurfaceVariant,
                    )
                }
            }
        }
        val editLabel = stringResource(ViewerResourceBridge.stringResByName("social_info_edit", "Edit"))
        val detailSpacing = LocalLinkpointLook.current.densityTokens.listSpacing
        AdaptiveCardActionBar(
            strategy = AdaptiveCardActionStrategy.STACKED_ROWS,
            horizontalSpacing = detailSpacing,
            verticalSpacing = detailSpacing,
            actions = buildList {
                if (isOwnProfile) {
                    add(
                        AdaptiveCardButtonAction(
                            label = editLabel,
                            onClick = onEdit,
                            icon = LinkpointIcons.Action.Edit,
                            variant = ThemedButtonVariant.OUTLINED,
                            testTag = editTestTag,
                        ),
                    )
                }
                if (d.simName.isNotBlank()) {
                    val (lx, ly, lz) = globalToLocalCoords(d.posGlobalX, d.posGlobalY, d.posGlobalZ)
                    add(
                        AdaptiveCardButtonAction(
                            label = teleportLabel,
                            onClick = { onTeleport(d.simName, lx, ly, lz) },
                            icon = LinkpointIcons.World.TravelExplore,
                            testTag = teleportTestTag,
                        ),
                    )
                }
            },
        )
    }
}
