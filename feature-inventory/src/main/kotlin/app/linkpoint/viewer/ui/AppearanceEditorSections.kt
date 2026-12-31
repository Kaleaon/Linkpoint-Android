package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.WearableType
import app.linkpoint.core.scene.AvatarTextureSlots
import app.linkpoint.core.scene.LLWearable
import app.linkpoint.core.scene.ShapeSliderSpec
import app.linkpoint.core.scene.VisualParams
import app.linkpoint.core.scene.WearableTextureSlotSpec
import app.linkpoint.core.scene.WearableTintSpec
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedClickableSurface
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedSearchTextField
import app.linkpoint.viewer.ui.components.ThemedSectionHeaderRow
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.showUndoSnackbar
import app.linkpoint.viewer.ui.components.worldTextInputFocus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import java.util.UUID
import app.linkpoint.feature.inventory.R as FeatureInventoryR

@Composable
internal fun AppearancePhysicsSearchBox(
    host: ViewerHost,
    query: String,
    totalPhysicsSliders: Int,
    onQueryChange: (String) -> Unit,
) {
    ThemedSearchTextField(
        value = query,
        onValueChange = onQueryChange,
        modifier =
        Modifier
            .fillMaxWidth()
            .worldTextInputFocus(host.worldInput)
            .testTag("appearance_physics_search"),
        singleLine = true,
        accessibilityLabel = stringResource(FeatureInventoryR.string.settings_outfits_appearance_physics_search_label),
        placeholder = {
            Text(
                pluralStringResource(
                    FeatureInventoryR.plurals.settings_outfits_appearance_physics_search_placeholder,
                    totalPhysicsSliders,
                    totalPhysicsSliders,
                ),
            )
        },
        leadingIcon = {
            Icon(
                LinkpointIcons.Action.Search,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
            )
        },
        trailingIcon =
        if (query.isNotEmpty()) {
            {
                ThemedIconButton(onClick = { onQueryChange("") }) {
                    Icon(
                        LinkpointIcons.Action.Close,
                        contentDescription =
                        stringResource(
                            ViewerResourceBridge.stringResByName("settings_outfits_appearance_shape_search_clear_cd", "Clear search"),
                        ),
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        } else {
            null
        },
    )
}

@Composable
internal fun AppearancePhysicsHeaderRow(
    host: ViewerHost,
    selfId: UUID?,
    wornItemId: UUID?,
    isMale: Boolean,
    canEditSliders: Boolean,
    scope: CoroutineScope,
    snack: SnackbarHostState,
    onApplyPreview: (LLWearable?, ByteArray) -> Unit,
    onStatusChanged: (String?) -> Unit,
    onErrorCleared: () -> Unit,
) {
    val ctx = LocalContext.current
    val cs = MaterialTheme.colorScheme
    ThemedSectionHeaderRow(
        titleContent = {
            Text(
                text = stringResource(BodyShapeEditorLogic.sexFilterCaptionRes(isMale)),
                style = MaterialTheme.typography.bodySmall,
                color = cs.onSurfaceVariant,
                modifier = Modifier.testTag("appearance_physics_sex_filter_caption"),
            )
        },
        horizontalSpacing = LocalLinkpointDensity.current.listSpacing,
        trailingAction = {
            ThemedButton(
                onClick = {
                    val itemId = wornItemId
                    val current = host.appearanceDraft.state.value
                    val previousWearable = current.activeWearableFor(WearableType.PHYSICS, itemId)
                    val previousParams = current.params.copyOf()
                    val wasSlotDirty = current.isSlotDirty(WearableType.PHYSICS, itemId)
                    val resetParams = VisualParams.resetWearableSlotToDefaults(previousParams, WearableType.PHYSICS)
                    var resetWearable = previousWearable
                    if (resetWearable != null) {
                        for (spec in VisualParams.slidersFor(WearableType.PHYSICS)) {
                            resetWearable = resetWearable?.withSliderNormalized(
                                spec,
                                VisualParams.readSlider(resetParams, spec),
                            )
                        }
                    }
                    onApplyPreview(resetWearable, resetParams)
                    val expectedSlotRevision = host.appearanceDraft.state.value.slotRevisionFor(WearableType.PHYSICS, itemId)
                    onStatusChanged(ctx.getString(FeatureInventoryR.string.settings_outfits_appearance_physics_reset_status))
                    val msg = ctx.getString(FeatureInventoryR.string.settings_outfits_appearance_physics_reset_undo)
                    val undoLabel = ctx.getString(ViewerResourceBridge.stringResByName("shell_undo_action", "Undo"))
                    scope.launch {
                        val _ = showUndoSnackbar(snack, msg, undoLabel) {
                            val beforeRestore = host.appearanceDraft.state.value
                            val restored =
                                host.appearanceDraft.restoreSlotSnapshot(
                                    slot = WearableType.PHYSICS,
                                    previousWearable = previousWearable,
                                    previousParams = previousParams,
                                    wasSlotDirty = wasSlotDirty,
                                    itemId = itemId,
                                    expectedSlotRevision = expectedSlotRevision,
                                )
                            if (restored === beforeRestore) return@showUndoSnackbar
                            onStatusChanged(ctx.getString(FeatureInventoryR.string.social_outfits_status_restored_sliders))
                            onErrorCleared()
                            applyShapePreviewToScene(host = host, selfId = selfId, nextParams = restored.params)
                        }
                    }
                },
                enabled = canEditSliders,
                variant = ThemedButtonVariant.OUTLINED,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("physics_reset_defaults"),
            ) {
                Text(stringResource(ViewerResourceBridge.stringResByName("settings_outfits_appearance_reset_neutral", "Reset Neutral")))
            }
        },
    )
}

@Composable
internal fun AppearancePhysicsGroupCard(
    host: ViewerHost,
    selfId: UUID?,
    selectedSlot: WearableType,
    wornItemId: UUID?,
    editorState: BodyShapeEditorState,
    activeWearable: LLWearable?,
    params: ByteArray,
    category: String,
    sliders: List<ShapeSliderSpec>,
    isExpanded: Boolean,
    canEditSliders: Boolean,
    onToggleExpand: () -> Unit,
    onStatusChanged: (String?) -> Unit,
    onErrorCleared: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    ThemedSurface(
        shape = LocalLinkpointLook.current.tileShape,
        containerColor = cs.surfaceContainer,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("appearance_physics_group_$category"),
    ) {
        val frostedCs = MaterialTheme.colorScheme
        Column(modifier = Modifier.fillMaxWidth()) {
            ThemedClickableSurface(
                onClick = onToggleExpand,
                shape = LocalLinkpointLook.current.tileShape,
                color = frostedCs.surfaceContainer,
                contentColor = frostedCs.onSurface,
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("appearance_physics_group_header_$category"),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(
                            horizontal = LocalLinkpointDensity.current.menuItemHorizontalPadding,
                            vertical = LocalLinkpointDensity.current.rowVerticalPadding,
                        ),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(
                            LocalLinkpointLook.current.densityTokens.microSpacing,
                        ),
                    ) {
                        Text(
                            text = shapeCategoryLabel(category),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = frostedCs.onSurface,
                        )
                        Text(
                            text = pluralStringResource(
                                FeatureInventoryR.plurals.settings_outfits_appearance_physics_slider_count,
                                sliders.size,
                                sliders.size,
                            ),
                            style = MaterialTheme.typography.labelSmall,
                            color = frostedCs.onSurfaceVariant,
                        )
                    }
                    Icon(
                        imageVector = if (isExpanded) {
                            LinkpointIcons.Nav.ChevronUp
                        } else {
                            LinkpointIcons.Nav.ChevronDown
                        },
                        contentDescription = stringResource(
                            if (isExpanded) {
                                FeatureInventoryR.string.settings_outfits_appearance_physics_collapse_cd
                            } else {
                                FeatureInventoryR.string.settings_outfits_appearance_physics_expand_cd
                            },
                            shapeCategoryLabel(category),
                        ),
                        tint = frostedCs.onSurfaceVariant,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
            if (isExpanded) {
                ThemedHorizontalDivider()
                Column(
                    modifier = Modifier.padding(
                        horizontal = LocalLinkpointDensity.current.menuItemHorizontalPadding,
                        vertical = LocalLinkpointDensity.current.rowVerticalPadding,
                    ),
                    verticalArrangement = Arrangement.spacedBy(
                        LocalLinkpointLook.current.densityTokens.listSpacing,
                    ),
                ) {
                    for (spec in sliders) {
                        AppearanceVisualParamSlider(
                            host = host,
                            selfId = selfId,
                            selectedSlot = selectedSlot,
                            wornItemId = wornItemId,
                            editorState = editorState,
                            activeWearable = activeWearable,
                            params = params,
                            spec = spec,
                            enabled = canEditSliders,
                            onStatusChanged = onStatusChanged,
                            onErrorCleared = onErrorCleared,
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun AppearanceWearableTintSection(
    host: ViewerHost,
    selfId: UUID?,
    selectedSlot: WearableType,
    selectedSlotLabel: String,
    wornItemId: UUID?,
    tintSpec: WearableTintSpec,
    activeTint: Triple<Float, Float, Float>,
    canEditSliders: Boolean,
    canResetTint: Boolean,
    scope: CoroutineScope,
    snack: SnackbarHostState,
    onPickColor: () -> Unit,
    onStatusChanged: (String) -> Unit,
    onErrorCleared: () -> Unit,
) {
    val ctx = LocalContext.current
    WearableColorTintCard(
        tint = activeTint,
        enabled = canEditSliders,
        canReset = canResetTint,
        onPickColor = onPickColor,
        onResetTint = {
            val slot = selectedSlot
            val itemId = wornItemId
            val current = host.appearanceDraft.state.value
            val previousWearable = current.activeWearableFor(slot, itemId)
            val previousParams = current.params.copyOf()
            val wasSlotDirty = current.isSlotDirty(slot, itemId)
            val nextState = host.appearanceDraft.onResetWearableTint(slot, itemId)
            val expectedSlotRevision = nextState.slotRevisionFor(slot, itemId)
            onStatusChanged(
                ctx.getString(
                    FeatureInventoryR.string.settings_outfits_appearance_tint_reset_status,
                    selectedSlotLabel,
                ),
            )
            onErrorCleared()
            if (tintSpec.hasWireParams) {
                applyShapePreviewToScene(
                    host = host,
                    selfId = selfId,
                    nextParams = nextState.previewParams,
                    authoritative = false,
                )
            }
            syncWearableTintBomPreview(
                host = host,
                state = nextState,
                slot = slot,
                itemId = itemId,
            )
            val msg = ctx.getString(
                FeatureInventoryR.string.settings_outfits_appearance_tint_reset_undo,
                selectedSlotLabel,
            )
            val undoLabel = ctx.getString(ViewerResourceBridge.stringResByName("shell_undo_action", "Undo"))
            scope.launch {
                val _ = showUndoSnackbar(snack, msg, undoLabel) {
                    val beforeRestore = host.appearanceDraft.state.value
                    val restored = host.appearanceDraft.restoreSlotSnapshot(
                        slot = slot,
                        previousWearable = previousWearable,
                        previousParams = previousParams,
                        wasSlotDirty = wasSlotDirty,
                        itemId = itemId,
                        expectedSlotRevision = expectedSlotRevision,
                    )
                    if (restored === beforeRestore) return@showUndoSnackbar
                    onStatusChanged(
                        ctx.getString(
                            FeatureInventoryR.string.settings_outfits_appearance_tint_restored_status,
                            selectedSlotLabel,
                        ),
                    )
                    onErrorCleared()
                    if (tintSpec.hasWireParams) {
                        applyShapePreviewToScene(
                            host = host,
                            selfId = selfId,
                            nextParams = restored.previewParams,
                            authoritative = false,
                        )
                    }
                    syncWearableTintBomPreview(
                        host = host,
                        state = restored,
                        slot = slot,
                        itemId = itemId,
                    )
                }
            }
        },
    )
}

@Composable
internal fun AppearanceWearableCategorySlidersCard(
    host: ViewerHost,
    selfId: UUID?,
    selectedSlot: WearableType,
    wornItemId: UUID?,
    editorState: BodyShapeEditorState,
    activeWearable: LLWearable?,
    params: ByteArray,
    sliders: List<ShapeSliderSpec>,
    canEditSliders: Boolean,
    onStatusChanged: (String?) -> Unit,
    onErrorCleared: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    ThemedSurface(
        shape = LocalLinkpointLook.current.tileShape,
        containerColor = cs.surfaceContainer,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.menuItemHorizontalPadding, vertical = LocalLinkpointDensity.current.rowVerticalPadding),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            for (spec in sliders) {
                AppearanceVisualParamSlider(
                    host = host,
                    selfId = selfId,
                    selectedSlot = selectedSlot,
                    wornItemId = wornItemId,
                    editorState = editorState,
                    activeWearable = activeWearable,
                    params = params,
                    spec = spec,
                    enabled = canEditSliders,
                    onStatusChanged = onStatusChanged,
                    onErrorCleared = onErrorCleared,
                )
            }
        }
    }
}

@Composable
internal fun AppearanceTextureSlotsCard(
    host: ViewerHost,
    textureSlots: List<WearableTextureSlotSpec>,
    activeWearable: LLWearable?,
    textureNameByAssetId: Map<UUID, String>,
    loadingPreviewSlots: Set<Int>,
    canEditTextures: Boolean,
    onPickTexture: (WearableTextureSlotSpec, String) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    ThemedSurface(
        shape = LocalLinkpointLook.current.tileShape,
        containerColor = cs.surfaceContainer,
        modifier = Modifier.fillMaxWidth().testTag("appearance_textures_card"),
    ) {
        val innerCs = MaterialTheme.colorScheme
        Column(modifier = Modifier.fillMaxWidth()) {
            textureSlots.forEachIndexed { index, slotSpec ->
                if (index > 0) {
                    ThemedHorizontalDivider()
                }
                val currentTexId = activeWearable?.textures?.get(slotSpec.teIndex)
                val hasTex = currentTexId != null && !AvatarTextureSlots.isUnsetTexture(currentTexId)
                val currentTexLabel =
                    if (hasTex) {
                        textureNameByAssetId[currentTexId] ?: currentTexId.toString().take(8)
                    } else {
                        "—"
                    }
                Row(
                    modifier =
                    Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 72.dp)
                        .padding(horizontal = LocalLinkpointDensity.current.screenPadding, vertical = LocalLinkpointDensity.current.rowVerticalPadding),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.sectionSpacing),
                ) {
                    WearableTextureThumbnail(
                        host = host,
                        textureId = currentTexId,
                        contentDescription = null,
                        previewSize = 48.dp,
                        isLoadingComposite = slotSpec.teIndex in loadingPreviewSlots,
                        imageTestTag = "appearance_texture_thumbnail_image_${slotSpec.teIndex}",
                        placeholderTestTag = "appearance_texture_thumbnail_placeholder_${slotSpec.teIndex}",
                        loadingTestTag = "appearance_texture_loading_${slotSpec.teIndex}",
                        modifier = Modifier.testTag("appearance_texture_thumbnail_${slotSpec.teIndex}"),
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = wearableTextureSlotLabel(slotSpec),
                            style = MaterialTheme.typography.bodyMedium,
                            color = innerCs.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = currentTexLabel,
                            style = MaterialTheme.typography.bodySmall,
                            color = innerCs.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    ThemedButton(
                        variant = ThemedButtonVariant.OUTLINED,
                        enabled = canEditTextures,
                        onClick = {
                            onPickTexture(slotSpec, if (hasTex) currentTexId.toString() else "")
                        },
                        modifier =
                        Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .testTag("appearance_pick_texture_${slotSpec.teIndex}"),
                    ) {
                        Text(stringResource(FeatureInventoryR.string.settings_outfits_appearance_pick))
                    }
                }
            }
        }
    }
}

@Composable
internal fun AppearanceEditorDialogs(
    host: ViewerHost,
    selfId: UUID?,
    uiState: AppearanceEditorUiState,
    selectedSlot: WearableType,
    selectedSlotLabel: String,
    wornItemId: UUID?,
    wearableDisplayName: String,
    defaultNewShapeName: String,
    activeWearable: LLWearable?,
    params: ByteArray,
    canConfirmCopySave: Boolean,
    canEditTextures: Boolean,
    inventoryTextures: List<InventoryItem>,
    tintSpec: WearableTintSpec?,
    activeTint: Triple<Float, Float, Float>,
    onLaunchShapeSync: (Boolean, String?) -> Unit,
    onLaunchWearableCopySave: (String) -> Unit,
    onApplyPreview: (LLWearable?, ByteArray) -> Unit,
) {
    val ctx = LocalContext.current
    if (uiState.showSaveAsDialog) {
        SaveShapeAsDialog(
            host = host,
            initialName = defaultNewShapeName,
            onDismiss = { uiState.showSaveAsDialog = false },
            onSave = { chosenName ->
                uiState.showSaveAsDialog = false
                onLaunchShapeSync(true, chosenName)
            },
        )
    }

    if (uiState.showSaveCopyDialog) {
        ThemedDialog(
            title = stringResource(FeatureInventoryR.string.settings_outfits_appearance_save_copy_dialog_title, selectedSlotLabel),
            onDismissRequest = { uiState.showSaveCopyDialog = false },
            confirmButton = {
                ThemedButton(
                    enabled = canConfirmCopySave,
                    onClick = {
                        if (activeWearable == null) return@ThemedButton
                        val chosenName =
                            uiState.copyNameDraft.trim().ifBlank {
                                ctx.getString(
                                    ViewerResourceBridge.stringResByName("settings_outfits_appearance_wearable_copy_name", "%1\$s (Copy)"),
                                    wearableDisplayName,
                                ).take(63)
                            }
                        uiState.showSaveCopyDialog = false
                        onLaunchWearableCopySave(chosenName)
                    },
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("appearance_confirm_save_copy"),
                ) {
                    Text(stringResource(FeatureInventoryR.string.settings_outfits_appearance_save_as_copy))
                }
            },
            dismissButton = {
                ThemedButton(
                    variant = ThemedButtonVariant.TEXT,
                    onClick = { uiState.showSaveCopyDialog = false },
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                ) {
                    Text(stringResource(ViewerResourceBridge.stringResByName("settings_cache_settings_cancel", "Cancel")))
                }
            },
        ) {
            ThemedTextField(
                value = uiState.copyNameDraft,
                onValueChange = { uiState.copyNameDraft = it.take(63) },
                label = { Text(stringResource(FeatureInventoryR.string.settings_outfits_appearance_wearable_name_label)) },
                singleLine = true,
                modifier =
                Modifier
                    .fillMaxWidth()
                    .worldTextInputFocus(host.worldInput)
                    .testTag("appearance_copy_name_input"),
            )
        }
    }

    val activeTextureSlot = uiState.pickingTextureSlot
    if (activeTextureSlot != null) {
        AppearanceTexturePickerDialog(
            host = host,
            activeTextureSlot = activeTextureSlot,
            canEditTextures = canEditTextures,
            manualTextureUuid = uiState.manualTextureUuid,
            onManualTextureUuidChange = { uiState.manualTextureUuid = it },
            inventoryTextures = inventoryTextures,
            onApplyTexture = { textureUuid ->
                val wearable = activeWearable ?: return@AppearanceTexturePickerDialog
                onApplyPreview(wearable.withTexture(activeTextureSlot.teIndex, textureUuid), params)
                host.appearanceBomPreview.previewTextureSlotEdit(activeTextureSlot.teIndex)
                uiState.pickingTextureSlot = null
            },
            onDismiss = { uiState.pickingTextureSlot = null },
        )
    }

    if (uiState.showTintPickerDialog && tintSpec != null) {
        WearableColorTintPickerDialog(
            slotLabel = selectedSlotLabel,
            initialTint = activeTint,
            onConfirm = { r, g, b ->
                val nextState = host.appearanceDraft.onWearableTintChanged(
                    slot = selectedSlot,
                    red = r,
                    green = g,
                    blue = b,
                    itemId = wornItemId,
                )
                uiState.statusMessage = null
                uiState.errorMessage = null
                if (tintSpec.hasWireParams) {
                    applyShapePreviewToScene(
                        host = host,
                        selfId = selfId,
                        nextParams = nextState.previewParams,
                        authoritative = false,
                    )
                }
                syncWearableTintBomPreview(
                    host = host,
                    state = nextState,
                    slot = selectedSlot,
                    itemId = wornItemId,
                )
                uiState.showTintPickerDialog = false
            },
            onDismiss = { uiState.showTintPickerDialog = false },
            textInputModifier = Modifier.worldTextInputFocus(host.worldInput),
        )
    }

    if (uiState.alphaBodyMapOpen) {
        AlphaBodyMapSheet(
            host = host,
            onDismiss = { uiState.alphaBodyMapOpen = false },
            onSaved = { savedName ->
                uiState.errorMessage = null
                uiState.statusMessage = ctx.getString(FeatureInventoryR.string.alpha_body_map_saved_status, savedName)
            },
        )
    }
}
