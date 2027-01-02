package app.linkpoint.viewer.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.ui.components.LinkpointLoadingLayout
import app.linkpoint.viewer.ui.components.LinkpointLoadingState
import app.linkpoint.viewer.ui.components.LocalAdaptiveSheetSpec
import app.linkpoint.viewer.ui.components.MovableTwoPaneLayout
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedDividerStyle
import app.linkpoint.viewer.ui.components.ThemedDropdownMenu
import app.linkpoint.viewer.ui.components.ThemedDropdownMenuItem
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.ThemedSegmentedOption
import app.linkpoint.viewer.ui.components.ThemedSegmentedSelector
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import app.linkpoint.viewer.ui.components.ThemedToolPanelCollapseButton
import app.linkpoint.viewer.ui.components.compactChromeAdaptiveVerticalScroll
import app.linkpoint.viewer.ui.components.currentScaledControlLabelMaxLines
import app.linkpoint.viewer.ui.components.isCompactActionBarSpace
import app.linkpoint.viewer.ui.components.worldTextInputFocus
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

/**
 * Non-blocking EEP Environment Studio side drawer supporting live Sky, Water, texture pickers,
 * and 5-track Day Cycle timeline authoring over the 3D viewport, header peek collapse, guarded
 * Parcel/Region `ExtEnvironment` apply, and saving EEP Settings assets to Inventory.
 */
@Composable
fun EepEditorDialog(
    host: ViewerHost,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    embeddedInSheet: Boolean = false,
    collapsedOverride: Boolean? = null,
    onToggleCollapsedOverride: (() -> Unit)? = null,
    scopedApplyTarget: EepAdminScope? = null,
    onDismissGuardStateChange: ((canDismiss: Boolean, isWorking: Boolean) -> Unit)? = null,
) {
    val parcel by host.session.parcel.collectAsStateWithLifecycle()
    val region by host.session.region.collectAsStateWithLifecycle()
    val rlvaEnabled by host.rlvaEnabled.collectAsStateWithLifecycle()
    val rlvaRestrictions by host.session.rlvaRestrictions.collectAsStateWithLifecycle()
    val envLockedByRlva = remember(rlvaEnabled, rlvaRestrictions) {
        rlvaEnabled && !host.session.rlva.canSetEnvironment()
    }
    val cs = MaterialTheme.colorScheme
    val inventory by host.session.inventory.collectAsStateWithLifecycle()
    val tabScrollState = rememberScrollState()
    val eepContext = LocalContext.current
    val controller = rememberEepEditorController(
        host = host,
        envLockedByRlva = envLockedByRlva,
        tabScrollState = tabScrollState,
        onDismissGuardStateChange = onDismissGuardStateChange,
    )

    val collapsed = collapsedOverride ?: controller.localCollapsed
    val toggleCollapsed: () -> Unit = {
        if (onToggleCollapsedOverride != null) {
            onToggleCollapsedOverride()
        } else {
            controller.localCollapsed = !controller.localCollapsed
        }
    }
    val groupOverrides = remember(controller.draft, controller.baselineDraft) {
        computeEepGroupOverrides(draft = controller.draft, baseline = controller.baselineDraft)
    }
    val resolvedTextureNames = remember(inventory.items, controller.textureDisplayNames) {
        buildMap {
            for (folderItems in inventory.items.values) {
                for (item in folderItems) {
                    val assetId = item.assetId
                    if (assetId != null && item.assetType == InventoryActionLogic.ASSET_TEXTURE && item.name.isNotBlank()) {
                        putIfAbsent(assetId, item.name)
                    }
                }
            }
            putAll(controller.textureDisplayNames)
        }
    }
    val cameraPermissionRequester = rememberCameraPermissionRequester(
        host = host,
        reason = CameraPermissionReason.EEP_LIGHTING_MATCH,
        onGranted = {
            if (!envLockedByRlva) {
                controller.errorText = null
                controller.showCameraMatcher = true
            }
        },
        onDenied = {
            controller.errorText = eepContext.getString(FeatureWorldToolsR.string.world_eep_match_camera_permission_denied)
        },
    )
    val photoMatcherLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.PickVisualMedia(),
    ) { uri ->
        controller.handlePickedPhotoUri(uri, envLockedByRlva)
    }
    val requestClose: () -> Unit = {
        if (controller.canDismissNow()) {
            controller.isTimelinePlaying = false
            onDismiss()
        }
    }

    val subtitle = parcel?.name?.takeIf { it.isNotBlank() }?.let {
        stringResource(FeatureWorldToolsR.string.world_eep_subtitle_parcel, it)
    } ?: stringResource(FeatureWorldToolsR.string.world_eep_subtitle_local_region)

    ThemedToolPanel(
        title = stringResource(FeatureWorldToolsR.string.world_eep_editor_eep_environment_studio),
        subtitle = subtitle,
        accentColor = cs.primary,
        onClose = requestClose,
        closeTestTag = "eep_close_button",
        showBody = !collapsed,
        headerActions = {
            if (controller.isDirty) {
                StudioUnsavedEditsBadge(testTag = "eep_unsaved_indicator")
            }
            ThemedToolPanelCollapseButton(
                collapsed = collapsed,
                onToggle = toggleCollapsed,
                testTag = "eep_peek_toggle",
                expandContentDescription = stringResource(ViewerResourceBridge.stringResByName("world_eep_editor_peek_expand", "Expand EEP Editor")),
                collapseContentDescription = stringResource(ViewerResourceBridge.stringResByName("world_eep_editor_peek_collapse", "Collapse EEP Editor to inspect 3D scene")),
            )
        },
        scrollableBody = false,
        compactBodyHeaderReserve = 200.dp,
        embeddedInSheet = embeddedInSheet,
        modifier = modifier.testTag("eep_editor_dialog"),
    ) {
        val adaptiveSheetSpec = LocalAdaptiveSheetSpec.current
        val renderTabSelector: @Composable () -> Unit = {
            ThemedSegmentedSelector(
                options = EepTab.entries.map { tab ->
                    ThemedSegmentedOption(
                        value = tab,
                        label = stringResource(tab.labelRes),
                        icon = when (tab) {
                            EepTab.SKY -> LinkpointIcons.World.EnvironmentSun
                            EepTab.WATER -> LinkpointIcons.World.Water
                            EepTab.DAY_CYCLE -> LinkpointIcons.Status.PresenceAway
                        },
                        testTag = "eep_tab_${tab.name.lowercase()}",
                    )
                },
                selectedValue = controller.activeTab,
                onSelect = { controller.activeTab = it },
                compact = true,
            )
        }
        val renderTabBodyContent: @Composable () -> Unit = {
            when (controller.activeTab) {
                EepTab.SKY -> EepSkyTabContent(
                    draft = controller.draft,
                    working = controller.working,
                    envLockedByRlva = envLockedByRlva,
                    textureNames = resolvedTextureNames,
                    expandedGroups = controller.expandedGroups,
                    overrides = groupOverrides,
                    onToggleGroup = controller::onToggleGroup,
                    onMatchFromPhoto = {
                        if (controller.working || envLockedByRlva) return@EepSkyTabContent
                        controller.errorText = null
                        val _ = photoMatcherLauncher.safeLaunch(
                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
                        ) {
                            controller.errorText = eepContext.getString(
                                ViewerResourceBridge.stringResByName("picker_photo_unavailable", "No photo picker app is available on this device."),
                            )
                        }
                    },
                    onMatchFromCamera = {
                        if (controller.working || envLockedByRlva) return@EepSkyTabContent
                        controller.errorText = null
                        if (!hasCameraHardware(eepContext)) {
                            controller.errorText = eepContext.getString(
                                ViewerResourceBridge.stringResByName("upload_camera_unavailable", "Camera preview unavailable on this device."),
                            )
                        } else {
                            cameraPermissionRequester.request()
                        }
                    },
                    onPickTexture = { slot ->
                        if (!controller.working && !envLockedByRlva) {
                            controller.pickingTextureSlot = slot
                        }
                    },
                    onResetTexture = { slot ->
                        controller.updateSkyDraftAndPreview { d -> slot.resetToDefault(d) }
                    },
                    onUpdateDraftAndPreview = controller::updateSkyDraftAndPreview,
                )

                EepTab.WATER -> EepWaterTabContent(
                    draft = controller.draft,
                    working = controller.working,
                    envLockedByRlva = envLockedByRlva,
                    textureNames = resolvedTextureNames,
                    expandedGroups = controller.expandedGroups,
                    overrides = groupOverrides,
                    onToggleGroup = controller::onToggleGroup,
                    onPickTexture = { slot ->
                        if (!controller.working && !envLockedByRlva) {
                            controller.pickingTextureSlot = slot
                        }
                    },
                    onResetTexture = { slot ->
                        controller.updateWaterDraftAndPreview { d -> slot.resetToDefault(d) }
                    },
                    onUpdateDraftAndPreview = controller::updateWaterDraftAndPreview,
                )

                EepTab.DAY_CYCLE -> EepDayCycleTabContent(
                    draft = controller.draft,
                    isPlaying = controller.isTimelinePlaying,
                    working = controller.working,
                    envLockedByRlva = envLockedByRlva,
                    onTogglePlay = {
                        if (!controller.working && !envLockedByRlva) {
                            controller.isTimelinePlaying = !controller.isTimelinePlaying
                        }
                    },
                    onSelectTrack = { track ->
                        controller.isTimelinePlaying = false
                        controller.updateDraftAndPreview { d -> d.selectTrack(track) }
                    },
                    onSelectKeyframe = { idx ->
                        controller.isTimelinePlaying = false
                        controller.updateDraftAndPreview { d -> d.selectKeyframe(idx) }
                    },
                    onMoveKeyframe = { idx, frac ->
                        controller.isTimelinePlaying = false
                        controller.updateDraftAndPreview { d -> d.moveKeyframe(d.selectedTrack, idx, frac.toDouble()) }
                    },
                    onScrub = { frac ->
                        controller.isTimelinePlaying = false
                        controller.updateDraftAndPreview { d -> d.copy(timeOfDayFraction = frac, useFourPhaseCycle = true) }
                    },
                    onAddKeyframe = {
                        controller.isTimelinePlaying = false
                        controller.updateDraftAndPreview { d -> d.addKeyframeAt(d.timeOfDayFraction.toDouble()) }
                    },
                    onLoadAssetToKeyframe = {
                        if (!controller.working && !envLockedByRlva) {
                            controller.isTimelinePlaying = false
                            controller.inventoryPickerMode = EepInventoryPickerMode.LOAD_KEYFRAME
                        }
                    },
                    onDeleteKeyframe = {
                        controller.isTimelinePlaying = false
                        controller.updateDraftAndPreview { d -> d.deleteSelectedKeyframe() }
                    },
                    onCloneTrack = {
                        controller.isTimelinePlaying = false
                        controller.updateDraftAndPreview { d -> d.cloneTrack() }
                        controller.statusText = eepContext.getString(FeatureWorldToolsR.string.world_eep_status_track_cloned)
                        controller.errorText = null
                    },
                    onLoadTrack = {
                        if (!controller.working && !envLockedByRlva) {
                            controller.isTimelinePlaying = false
                            controller.inventoryPickerMode = EepInventoryPickerMode.LOAD_TRACK
                        }
                    },
                    onClearTrack = {
                        controller.isTimelinePlaying = false
                        controller.updateDraftAndPreview { d -> d.clearSelectedTrack() }
                        controller.statusText = eepContext.getString(FeatureWorldToolsR.string.world_eep_status_track_cleared)
                        controller.errorText = null
                    },
                    onDayLengthChange = {
                        controller.updateDraftAndPreview { d -> d.copy(dayLengthHours = it) }
                    },
                    onDayOffsetChange = {
                        controller.updateDraftAndPreview { d -> d.copy(dayOffsetHours = it) }
                    },
                    onAltitudeChange = { trackIdx, meters ->
                        controller.updateDraftAndPreview { d ->
                            when (trackIdx) {
                                2 -> d.copy(trackAltitude2 = meters)
                                3 -> d.copy(trackAltitude3 = meters)
                                4 -> d.copy(trackAltitude4 = meters)
                                else -> d
                            }
                        }
                    },
                )
            }
        }
        val renderStatusAndFooter: @Composable () -> Unit = {
            if (controller.working) {
                LinkpointLoadingState(
                    label = stringResource(FeatureWorldToolsR.string.world_eep_editor_syncing_loading),
                    layout = LinkpointLoadingLayout.Inline,
                    modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
                )
            }
            controller.errorText?.trim()?.takeIf { it.isNotEmpty() }?.let {
                ThemedInlineStatusBanner(
                    message = it,
                    tone = StatusBadgeTone.ERROR,
                    textStyle = MaterialTheme.typography.bodySmall,
                    liveRegionMode = LiveRegionMode.Assertive,
                    modifier = Modifier.testTag("eep_editor_error"),
                )
            }
            controller.statusText?.trim()?.takeIf { it.isNotEmpty() }?.let {
                ThemedInlineStatusBanner(
                    message = it,
                    tone = StatusBadgeTone.PRIMARY,
                    textStyle = MaterialTheme.typography.bodySmall,
                    liveRegionMode = LiveRegionMode.Polite,
                    modifier = Modifier.testTag("eep_editor_status"),
                )
            }

            ThemedHorizontalDivider()
            EepEditorPinnedFooter(
                working = controller.working,
                canApplyParcel = parcel != null && scopedApplyTarget != EepAdminScope.REGION,
                onRequestApplyParcel = { controller.pendingGridApply = GridApplyScope.PARCEL },
                onRequestApplyRegion = { controller.pendingGridApply = GridApplyScope.REGION },
                onLoadInventory = { controller.inventoryPickerMode = EepInventoryPickerMode.REPLACE_EDITOR },
                onOpenSaveDialog = {
                    controller.saveTargetIndex = saveTargetIndexForTab(controller.activeTab)
                    controller.showSaveDialog = true
                },
                onRevert = controller::revertToSharedEnvironment,
            )
        }

        val eepDensityTokens = LocalLinkpointLook.current.densityTokens
        MovableTwoPaneLayout(
            primaryContent = { headerModifier ->
                Column(
                    modifier = headerModifier,
                    verticalArrangement = Arrangement.spacedBy(eepDensityTokens.compactSpacing),
                ) {
                    renderTabSelector()
                    ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
                    if (adaptiveSheetSpec.twoColumn) {
                        renderStatusAndFooter()
                    }
                }
            },
            secondaryContent = { bodyModifier ->
                Column(
                    modifier = bodyModifier.testTag("eep_tab_body"),
                    verticalArrangement = Arrangement.spacedBy(eepDensityTokens.compactSpacing),
                ) {
                    renderTabBodyContent()
                }
            },
            layoutKey = adaptiveSheetSpec.twoColumn,
        ) { headerPane, bodyPane ->
            if (adaptiveSheetSpec.twoColumn) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("eep_editor_two_column"),
                    horizontalArrangement = Arrangement.spacedBy(eepDensityTokens.listSpacing),
                ) {
                    headerPane(Modifier.weight(0.42f))
                    bodyPane(
                        Modifier
                            .weight(0.58f)
                            .verticalScroll(tabScrollState)
                            .padding(vertical = eepDensityTokens.microSpacing),
                    )
                }
            } else {
                headerPane(Modifier.fillMaxWidth())

                bodyPane(
                    Modifier
                        .fillMaxWidth()
                        .compactChromeAdaptiveVerticalScroll(columnScope = this, state = tabScrollState)
                        .padding(vertical = LocalLinkpointDensity.current.microSpacing),
                )

                renderStatusAndFooter()
            }
        }
    }

    if (controller.showSaveDialog) {
        EepSaveToInventoryDialog(
            host = host,
            assetName = controller.assetName,
            onAssetNameChange = { controller.assetName = it.take(63) },
            saveTargetIndex = controller.saveTargetIndex,
            onSelectSaveTarget = { controller.saveTargetIndex = it },
            working = controller.working,
            onDismiss = { if (!controller.working) controller.showSaveDialog = false },
            onConfirmSave = {
                controller.showSaveDialog = false
                controller.executeSaveToInventory()
            },
        )
    }

    EepEditorModalHosts(
        host = host,
        controller = controller,
        envLockedByRlva = envLockedByRlva,
        onDismiss = onDismiss,
    )

    val confirmScope = controller.pendingGridApply
    if (confirmScope != null) {
        val targetName = when (confirmScope) {
            GridApplyScope.PARCEL -> parcel?.name?.takeIf { it.isNotBlank() }
                ?: stringResource(ViewerResourceBridge.stringResByName("world_current_parcel_fallback", "Current Parcel"))

            GridApplyScope.REGION -> region?.name?.takeIf { it.isNotBlank() }
                ?: stringResource(FeatureWorldToolsR.string.world_current_region_fallback)
        }
        EepGridApplyConfirmDialog(
            confirmScope = confirmScope,
            targetName = targetName,
            working = controller.working,
            onDismiss = { controller.pendingGridApply = null },
            onConfirm = {
                controller.pendingGridApply = null
                controller.executeGridApply(confirmScope, parcel?.localId)
            },
        )
    }
}

@Composable
private fun EepGridApplyConfirmDialog(
    confirmScope: GridApplyScope,
    targetName: String,
    working: Boolean,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    ThemedDialog(
        title = stringResource(
            if (confirmScope == GridApplyScope.PARCEL) {
                FeatureWorldToolsR.string.world_eep_editor_confirm_parcel_title
            } else {
                FeatureWorldToolsR.string.world_eep_editor_confirm_region_title
            },
        ),
        onDismissRequest = onDismiss,
        dismissButton = {
            ThemedButton(
                onClick = onDismiss,
                variant = ThemedButtonVariant.OUTLINED,
                modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("eep_confirm_cancel"),
            ) {
                Text(stringResource(ViewerResourceBridge.stringResByName("world_eep_editor_confirm_cancel", "Cancel")))
            }
        },
        confirmButton = {
            ThemedButton(
                onClick = onConfirm,
                enabled = !working,
                variant = ThemedButtonVariant.PRIMARY,
                modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("eep_confirm_apply"),
            ) {
                Text(stringResource(ViewerResourceBridge.stringResByName("world_eep_editor_confirm_apply", "Apply")))
            }
        },
    ) {
        Text(
            stringResource(
                if (confirmScope == GridApplyScope.PARCEL) {
                    FeatureWorldToolsR.string.world_eep_editor_confirm_parcel_body
                } else {
                    FeatureWorldToolsR.string.world_eep_editor_confirm_region_body
                },
                targetName,
            ),
        )
    }
}

@Composable
private fun EepEditorPinnedFooter(
    working: Boolean,
    canApplyParcel: Boolean,
    onRequestApplyParcel: () -> Unit,
    onRequestApplyRegion: () -> Unit,
    onLoadInventory: () -> Unit,
    onOpenSaveDialog: () -> Unit,
    onRevert: () -> Unit,
) {
    var overflowExpanded by remember { mutableStateOf(false) }
    LaunchedEffect(working) {
        if (working) {
            overflowExpanded = false
        }
    }
    val spacing = LocalLinkpointLook.current.densityTokens.compactSpacing
    val overflowTrigger: @Composable () -> Unit = {
        Box {
            ThemedIconButton(
                onClick = { overflowExpanded = true },
                enabled = !working,
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag("eep_footer_overflow_button"),
            ) {
                Icon(
                    imageVector = LinkpointIcons.Action.MoreVertical,
                    contentDescription = stringResource(FeatureWorldToolsR.string.region_tracker_more_options),
                )
            }
            ThemedDropdownMenu(
                expanded = overflowExpanded,
                onDismissRequest = { overflowExpanded = false },
                modifier = Modifier.testTag("eep_footer_overflow_menu"),
            ) {
                ThemedDropdownMenuItem(
                    text = { Text(stringResource(FeatureWorldToolsR.string.world_eep_editor_apply_to_parcel)) },
                    leadingIcon = { Icon(LinkpointIcons.World.LandmarkPin, contentDescription = null, modifier = Modifier.size(18.dp)) },
                    enabled = !working && canApplyParcel,
                    onClick = {
                        overflowExpanded = false
                        onRequestApplyParcel()
                    },
                    modifier = Modifier.testTag("eep_apply_parcel"),
                )
                ThemedDropdownMenuItem(
                    text = { Text(stringResource(FeatureWorldToolsR.string.world_eep_editor_apply_to_region)) },
                    leadingIcon = { Icon(LinkpointIcons.World.PublicGlobe, contentDescription = null, modifier = Modifier.size(18.dp)) },
                    enabled = !working,
                    onClick = {
                        overflowExpanded = false
                        onRequestApplyRegion()
                    },
                    modifier = Modifier.testTag("eep_apply_region"),
                )
                ThemedDropdownMenuItem(
                    text = { Text(stringResource(FeatureWorldToolsR.string.world_eep_editor_load_from_inventory)) },
                    leadingIcon = { Icon(LinkpointIcons.Inventory.FolderOpen, contentDescription = null, modifier = Modifier.size(18.dp)) },
                    enabled = !working,
                    onClick = {
                        overflowExpanded = false
                        onLoadInventory()
                    },
                    modifier = Modifier.testTag("eep_load_inventory_button"),
                )
                ThemedDropdownMenuItem(
                    text = { Text(stringResource(FeatureWorldToolsR.string.world_eep_editor_revert)) },
                    leadingIcon = { Icon(LinkpointIcons.Action.ResetUndo, contentDescription = null, modifier = Modifier.size(18.dp)) },
                    enabled = !working,
                    onClick = {
                        overflowExpanded = false
                        onRevert()
                    },
                    modifier = Modifier.testTag("eep_revert_local"),
                )
            }
        }
    }
    BoxWithConstraints(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("eep_pinned_footer"),
    ) {
        val isCompact = isCompactActionBarSpace(
            maxWidth = maxWidth,
            fontScale = currentEffectiveFontScale(),
            compactWidthThreshold = 280.dp,
        )
        val labelMaxLines = currentScaledControlLabelMaxLines()
        if (!isCompact) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(spacing),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ThemedButton(
                    onClick = if (canApplyParcel) onRequestApplyParcel else onRequestApplyRegion,
                    enabled = !working,
                    variant = ThemedButtonVariant.PRIMARY,
                    contentPadding = LocalLinkpointDensity.current.textButtonContentPadding,
                    modifier = Modifier
                        .weight(1f)
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("eep_apply_primary"),
                ) {
                    Icon(
                        imageVector = if (canApplyParcel) LinkpointIcons.World.LandmarkPin else LinkpointIcons.World.PublicGlobe,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(spacing))
                    Text(
                        text = stringResource(ViewerResourceBridge.stringResByName("world_eep_editor_confirm_apply", "Apply")),
                        maxLines = labelMaxLines,
                        softWrap = true,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                ThemedButton(
                    onClick = onOpenSaveDialog,
                    enabled = !working,
                    variant = ThemedButtonVariant.OUTLINED,
                    contentPadding = LocalLinkpointDensity.current.textButtonContentPadding,
                    modifier = Modifier
                        .weight(1f)
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("eep_open_save_dialog_button"),
                ) {
                    Icon(LinkpointIcons.Action.Save, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(spacing))
                    Text(
                        text = stringResource(ViewerResourceBridge.stringResByName("world_gesture_editor_action_save", "Save")),
                        maxLines = labelMaxLines,
                        softWrap = true,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                overflowTrigger()
            }
        } else {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(spacing),
            ) {
                ThemedButton(
                    onClick = if (canApplyParcel) onRequestApplyParcel else onRequestApplyRegion,
                    enabled = !working,
                    variant = ThemedButtonVariant.PRIMARY,
                    contentPadding = LocalLinkpointDensity.current.textButtonContentPadding,
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("eep_apply_primary"),
                ) {
                    Icon(
                        imageVector = if (canApplyParcel) LinkpointIcons.World.LandmarkPin else LinkpointIcons.World.PublicGlobe,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(spacing))
                    Text(
                        text = stringResource(ViewerResourceBridge.stringResByName("world_eep_editor_confirm_apply", "Apply")),
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(spacing),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ThemedButton(
                        onClick = onOpenSaveDialog,
                        enabled = !working,
                        variant = ThemedButtonVariant.OUTLINED,
                        contentPadding = LocalLinkpointDensity.current.textButtonContentPadding,
                        modifier = Modifier
                            .weight(1f)
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("eep_open_save_dialog_button"),
                    ) {
                        Icon(LinkpointIcons.Action.Save, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(spacing))
                        Text(
                            text = stringResource(ViewerResourceBridge.stringResByName("world_gesture_editor_action_save", "Save")),
                        )
                    }
                    overflowTrigger()
                }
            }
        }
    }
}

@Composable
fun EepSaveToInventoryDialog(
    host: ViewerHost,
    assetName: String,
    onAssetNameChange: (String) -> Unit,
    saveTargetIndex: Int,
    onSelectSaveTarget: (Int) -> Unit,
    working: Boolean,
    onDismiss: () -> Unit,
    onConfirmSave: () -> Unit,
) {
    ThemedDialog(
        title = stringResource(FeatureWorldToolsR.string.world_eep_section_save_settings_asset),
        subtitle = stringResource(FeatureWorldToolsR.string.world_eep_editor_save_to_inventory_settings_folder),
        onDismissRequest = { if (!working) onDismiss() },
        canDismiss = !working,
        modifier = Modifier.testTag("eep_save_dialog"),
        dismissButton = {
            ThemedButton(
                onClick = { if (!working) onDismiss() },
                enabled = !working,
                variant = ThemedButtonVariant.OUTLINED,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("eep_save_cancel"),
            ) {
                Text(stringResource(ViewerResourceBridge.stringResByName("world_eep_editor_confirm_cancel", "Cancel")))
            }
        },
        confirmButton = {
            ThemedButton(
                onClick = onConfirmSave,
                enabled = !working,
                variant = ThemedButtonVariant.PRIMARY,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("eep_save_inventory_button"),
            ) {
                Icon(LinkpointIcons.Action.Save, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(LocalLinkpointDensity.current.compactSpacing))
                Text(stringResource(ViewerResourceBridge.stringResByName("world_gesture_editor_action_save", "Save")))
            }
        },
    ) {
        ThemedTextField(
            value = assetName,
            onValueChange = onAssetNameChange,
            label = { Text(stringResource(FeatureWorldToolsR.string.world_eep_editor_settings_asset_name)) },
            singleLine = true,
            modifier = Modifier
                .fillMaxWidth()
                .worldTextInputFocus(host.worldInput)
                .testTag("eep_asset_name_input"),
        )
        ThemedSegmentedSelector(
            options = listOf(
                ThemedSegmentedOption(
                    value = 0,
                    label = stringResource(FeatureWorldToolsR.string.enum_eep_tab_day_cycle),
                    testTag = "eep_save_target_day_cycle",
                ),
                ThemedSegmentedOption(
                    value = 1,
                    label = stringResource(FeatureWorldToolsR.string.enum_eep_tab_sky),
                    testTag = "eep_save_target_sky",
                ),
                ThemedSegmentedOption(
                    value = 2,
                    label = stringResource(FeatureWorldToolsR.string.enum_eep_tab_water),
                    testTag = "eep_save_target_water",
                ),
            ),
            selectedValue = saveTargetIndex,
            onSelect = onSelectSaveTarget,
            role = Role.RadioButton,
            compact = true,
            minTouchTargetHeight = 48.dp,
        )
    }
}
