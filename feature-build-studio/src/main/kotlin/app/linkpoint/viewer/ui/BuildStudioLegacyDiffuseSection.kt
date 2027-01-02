package app.linkpoint.viewer.ui

import android.content.res.Resources
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.AdaptiveActionButtonGroup
import app.linkpoint.viewer.ui.components.AdaptiveContentActionRow
import app.linkpoint.viewer.ui.components.BuildStudioExtendedFields
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.SliderValueUnit
import app.linkpoint.viewer.ui.components.ThemedAccordionSection
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedLabeledSlider
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.viewerStringResource
import app.linkpoint.viewer.ui.components.worldTextInputFocus
import java.util.UUID
import app.linkpoint.feature.buildstudio.R as BuildStudioR

@Composable
internal fun BuildStudioLegacyCopyPasteRow(
    state: BuildStudioTextureTabState,
    copiedFace: CopiedFaceParameters?,
    onCopiedFaceChange: (CopiedFaceParameters?) -> Unit,
    onStatus: (String, Boolean) -> Unit,
) {
    val faceCopiedStatus = stringResource(BuildStudioR.string.world_build_studio_face_copied_status)
    val facePastedStatus = stringResource(BuildStudioR.string.world_build_studio_face_pasted_status)
    AdaptiveActionButtonGroup(
        horizontalSpacing = LocalLinkpointLook.current.densityTokens.listSpacing,
    ) { buttonModifier ->
        ThemedButton(
            onClick = {
                val sourceFace = state.curFace.copy(
                    textureId = BuildStudioTextureLogic.parseRequiredUuid(state.texUuidStr) ?: state.curFace.textureId,
                    color = floatArrayOf(state.tintR, state.tintG, state.tintB, state.alpha),
                    repeatU = LocaleFormatters.parseDecimalFloat(state.repU) ?: state.curFace.repeatU,
                    repeatV = LocaleFormatters.parseDecimalFloat(state.repV) ?: state.curFace.repeatV,
                    glow = state.glow,
                    offsetU = state.offU,
                    offsetV = state.offV,
                    rotation = BuildStudioTextureLogic.degreesToRadians(state.rotationDeg),
                    fullbright = state.fullbright,
                    bumpiness = state.bumpiness,
                    shininess = state.shininess,
                    texGen = state.texGen,
                )
                onCopiedFaceChange(BuildStudioTextureLogic.copyFaceParameters(sourceFace))
                onStatus(faceCopiedStatus, false)
            },
            variant = ThemedButtonVariant.OUTLINED,
            modifier = buttonModifier
                .defaultMinSize(minHeight = 48.dp)
                .testTag("build_copy_face"),
        ) {
            Icon(
                imageVector = LinkpointIcons.Action.Copy,
                contentDescription = null,
                modifier = Modifier.size(16.dp),
            )
            Text(
                text = stringResource(BuildStudioR.string.world_build_studio_copy_face),
                modifier = Modifier.padding(start = LocalLinkpointLook.current.densityTokens.compactSpacing),
            )
        }
        ThemedButton(
            enabled = copiedFace != null && state.canEditTexture,
            onClick = {
                val clipboard = copiedFace ?: return@ThemedButton
                val pasted = BuildStudioTextureLogic.pasteFaceParameters(state.curFace, clipboard)
                state.applyPastedFace(pasted)
                onStatus(facePastedStatus, false)
            },
            variant = ThemedButtonVariant.OUTLINED,
            modifier = buttonModifier
                .defaultMinSize(minHeight = 48.dp)
                .testTag("build_paste_face"),
        ) {
            Icon(
                imageVector = LinkpointIcons.Action.Paste,
                contentDescription = null,
                modifier = Modifier.size(16.dp),
            )
            Text(
                text = stringResource(BuildStudioR.string.world_build_studio_paste_face),
                modifier = Modifier.padding(start = LocalLinkpointLook.current.densityTokens.compactSpacing),
            )
        }
    }
}

@Composable
internal fun BuildStudioLegacyDiffuseChannelSection(
    state: BuildStudioTextureTabState,
    backend: BuildMutationBackend,
    effectiveSelectedIds: List<Long>,
    extendedFields: BuildStudioExtendedFields,
    assetDisplayNames: Map<UUID, String>,
    onOpenAssetPicker: (assetType: Int, title: String, onPicked: (UUID, String) -> Unit) -> Unit,
    onOpenSlottedAssetPicker: ((Int, String, OfflineAssetPickerSlot, (UUID, String) -> Unit) -> Unit)?,
    onRecordTextureEdit: (BuildTextureSnapshot, BuildTextureSnapshot) -> Unit,
    onStatus: (String, Boolean) -> Unit,
    onClose: () -> Unit,
    materialEnv: BuildMaterialEnvironment,
    colorSampler: BuildStudioColorSamplerState?,
    onSceneVersionRefresh: (() -> Unit)?,
    resources: Resources,
    sectionState: BuildStudioSectionState = rememberBuildStudioSectionState(),
) {
    val pickTextureTitle = stringResource(BuildStudioR.string.world_build_studio_picker_title_texture)
    val diffuseParsedTexId = remember(state.texUuidStr) {
        BuildStudioTextureLogic.parseRequiredUuid(state.texUuidStr)
    }
    val diffuseUvState = remember(state.repU, state.repV, state.offU, state.offV, state.rotationDeg, state.curFace.repeatU, state.curFace.repeatV) {
        UvTransformState(
            repeatU = BuildStudioTextureLogic.clampUvRepeat(
                LocaleFormatters.parseDecimalFloat(state.repU) ?: state.curFace.repeatU,
            ),
            repeatV = BuildStudioTextureLogic.clampUvRepeat(
                LocaleFormatters.parseDecimalFloat(state.repV) ?: state.curFace.repeatV,
            ),
            offsetU = BuildStudioTextureLogic.clampUvOffset(state.offU),
            offsetV = BuildStudioTextureLogic.clampUvOffset(state.offV),
            rotationDeg = BuildStudioTextureLogic.normalizeUvRotationDeg(state.rotationDeg),
        )
    }

    val baseExpanded = sectionState.isExpanded(BuildStudioSectionIds.TEXTURE_BASE)
    val hasCustomTexture = BuildStudioSectionBadges.hasCustomLegacyTexture(diffuseParsedTexId)
    ThemedAccordionSection(
        title = stringResource(BuildStudioR.string.world_build_section_texture_base),
        expanded = baseExpanded,
        onToggle = { sectionState.toggle(BuildStudioSectionIds.TEXTURE_BASE) },
        hasActiveOverride = !baseExpanded && hasCustomTexture,
        activeBadgeTestTag = BuildStudioSectionTestTags.badge(BuildStudioSectionIds.TEXTURE_BASE),
        modifier = Modifier.testTag(BuildStudioSectionTestTags.section(BuildStudioSectionIds.TEXTURE_BASE)),
    ) {
        BuildStudioLegacyTextureCard(
            worldInput = materialEnv.worldInput,
            supportsUploadPromotion = materialEnv.supportsUploadPromotion,
            enabled = state.canEditTexture,
            supportsInventoryBrowse = backend.supportsServerInventory,
            canOpenLocalTexturePicker = state.resolvedTextureStore != null && materialEnv.canApplyLocalTexture,
            canRevertLocalTexture = materialEnv.canRevertLocalTexture,
            texUuidStr = state.texUuidStr,
            pickedLegacyTexName = state.pickedLegacyTexName,
            assetDisplayNames = assetDisplayNames,
            localTextureEntries = state.localTextureEntries,
            showLegacyManualUuid = state.showLegacyManualUuid,
            legacyTexUuidError = state.legacyTexUuidError,
            onToggleManualUuid = { state.showLegacyManualUuid = !state.showLegacyManualUuid },
            onManualUuidChange = {
                state.texUuidStr = it.trim()
                state.pickedLegacyTexName = null
                state.legacyTexUuidError = null
            },
            onBrowseInventory = {
                val onPicked: (UUID, String) -> Unit = { assetId, itemName ->
                    state.texUuidStr = assetId.toString()
                    state.pickedLegacyTexName = itemName
                    state.legacyTexUuidError = null
                }
                onOpenSlottedAssetPicker?.invoke(
                    InventoryActionLogic.ASSET_TEXTURE,
                    pickTextureTitle,
                    OfflineAssetPickerSlot.LEGACY_DIFFUSE,
                    onPicked,
                ) ?: onOpenAssetPicker(InventoryActionLogic.ASSET_TEXTURE, pickTextureTitle, onPicked)
            },
            onOpenLocalTexturePicker = { state.showLocalTexturePicker = true },
            onPromoteLocalTexture = { localId ->
                materialEnv.promoteLocalTextureToUpload(localId)
                onClose()
            },
            onRevertLocalTexture = {
                materialEnv.clearLocalTextureOverride(state.liveObject.localId, state.faceIdx)
                val restoredUuid = backend.getObject(state.liveObject.localId)
                    ?.textures
                    ?.let { entry ->
                        if (state.faceIdx < 0) entry.default.textureId else entry.face(state.faceIdx).textureId
                    }
                if (restoredUuid != null) {
                    state.texUuidStr = restoredUuid.toString()
                }
                state.pickedLegacyTexName = null
                state.sceneVersion = backend.sceneVersion
                onSceneVersionRefresh?.invoke()
                onStatus(
                    resources.getString(BuildStudioR.string.world_build_studio_local_texture_reverted_status),
                    false,
                )
            },
        )
    }

    val uvExpanded = sectionState.isExpanded(BuildStudioSectionIds.TEXTURE_UV_OFFSETS)
    val uvActiveCount = BuildStudioSectionBadges.nonDefaultUvTransformCount(
        repeatU = diffuseUvState.repeatU,
        repeatV = diffuseUvState.repeatV,
        offsetU = diffuseUvState.offsetU,
        offsetV = diffuseUvState.offsetV,
        rotationDeg = diffuseUvState.rotationDeg,
        texGen = state.texGen,
    )
    ThemedAccordionSection(
        title = stringResource(BuildStudioR.string.world_build_section_texture_uv_offsets),
        expanded = uvExpanded,
        onToggle = { sectionState.toggle(BuildStudioSectionIds.TEXTURE_UV_OFFSETS) },
        activeCount = if (!uvExpanded) uvActiveCount else 0,
        activeBadgeTestTag = BuildStudioSectionTestTags.badge(BuildStudioSectionIds.TEXTURE_UV_OFFSETS),
        modifier = Modifier.testTag(BuildStudioSectionTestTags.section(BuildStudioSectionIds.TEXTURE_UV_OFFSETS)),
    ) {
        BuildStudioUvCanvasCard(
            tagPrefix = "build_diffuse",
            textureId = diffuseParsedTexId,
            uvTransform = diffuseUvState,
            enabled = state.canEditTexture,
            materialEnv = materialEnv,
            showLivePreviewToggle = true,
            livePreviewEnabled = state.livePreviewEnabled,
            onLivePreviewToggle = { state.livePreviewEnabled = it },
            embeddedInAccordion = true,
            onGestureActiveChange = { active ->
                state.isDiffuseUvGestureActive = active
            },
            onTransformChange = { next ->
                state.updateDiffuseUvTransform(
                    repeatU = LocaleFormatters.formatDecimal(next.repeatU, decimals = 2),
                    repeatV = LocaleFormatters.formatDecimal(next.repeatV, decimals = 2),
                    offsetU = next.offsetU,
                    offsetV = next.offsetV,
                    rotationDeg = next.rotationDeg,
                )
                if (state.canEditTexture && state.livePreviewEnabled) {
                    if (state.livePreviewBaselineSnapshot == null) {
                        state.livePreviewBaselineSnapshot = extendedFields.textureSnapshot
                    }
                    state.livePreviewRevision += 1
                }
            },
        )
        BuildStudioPreciseNumericControlsSection(
            tagPrefix = "build_diffuse",
            expanded = state.diffuseNumericExpanded || state.repUError != null || state.repVError != null || state.diffuseRpmError != null,
            onToggleExpanded = { state.diffuseNumericExpanded = !state.diffuseNumericExpanded },
        ) {
            val repeatSpacing = LocalLinkpointLook.current.densityTokens.listSpacing
            AdaptiveContentActionRow(
                horizontalSpacing = repeatSpacing,
                content = {
                    ThemedTextField(
                        state.repU,
                        state::updateDiffuseRepU,
                        label = {
                            Text(stringResource(BuildStudioR.string.world_build_studio_repeat_u))
                        },
                        enabled = state.canEditTexture,
                        isError = state.repUError != null,
                        errorMessage = state.repUError,
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier
                            .weight(1f)
                            .preserveBuildStudioFocus(focusKey = "build_repeat_u")
                            .then(materialEnv.worldInput?.let { Modifier.worldTextInputFocus(it) } ?: Modifier)
                            .testTag("build_repeat_u"),
                    )
                    Spacer(Modifier.width(repeatSpacing))
                    ThemedTextField(
                        state.repV,
                        state::updateDiffuseRepV,
                        label = {
                            Text(stringResource(BuildStudioR.string.world_build_studio_repeat_v))
                        },
                        enabled = state.canEditTexture,
                        isError = state.repVError != null,
                        errorMessage = state.repVError,
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier
                            .weight(1f)
                            .preserveBuildStudioFocus(focusKey = "build_repeat_v")
                            .then(materialEnv.worldInput?.let { Modifier.worldTextInputFocus(it) } ?: Modifier)
                            .testTag("build_repeat_v"),
                    )
                },
                actions = {
                    ThemedButton(
                        enabled = state.canEditTexture,
                        onClick = {
                            state.texUuidStr = FaceAppearance.BLANK_ID.toString()
                            state.pickedLegacyTexName =
                                resources.getString(BuildStudioR.string.world_build_studio_blank_texture_name)
                            state.legacyTexUuidError = null
                        },
                        modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                        variant = ThemedButtonVariant.OUTLINED,
                    ) { Text(stringResource(BuildStudioR.string.world_build_studio_blank)) }
                },
            )
            BuildStudioUvFlipToggleRow(
                tagPrefix = "build_diffuse",
                isFlippedH = diffuseUvState.repeatU < 0f,
                isFlippedV = diffuseUvState.repeatV < 0f,
                enabled = state.canEditTexture,
                onFlipH = {
                    val current = LocaleFormatters.parseDecimalFloat(state.repU) ?: BuildStudioTextureLogic.DEFAULT_UV_REPEAT
                    val flipped = BuildStudioTextureLogic.flipUvRepeat(current)
                    state.updateDiffuseRepU(LocaleFormatters.formatDecimal(flipped, decimals = 2))
                    if (state.canEditTexture && state.livePreviewEnabled) {
                        if (state.livePreviewBaselineSnapshot == null) {
                            state.livePreviewBaselineSnapshot = extendedFields.textureSnapshot
                        }
                        state.livePreviewRevision += 1
                    }
                },
                onFlipV = {
                    val current = LocaleFormatters.parseDecimalFloat(state.repV) ?: BuildStudioTextureLogic.DEFAULT_UV_REPEAT
                    val flipped = BuildStudioTextureLogic.flipUvRepeat(current)
                    state.updateDiffuseRepV(LocaleFormatters.formatDecimal(flipped, decimals = 2))
                    if (state.canEditTexture && state.livePreviewEnabled) {
                        if (state.livePreviewBaselineSnapshot == null) {
                            state.livePreviewBaselineSnapshot = extendedFields.textureSnapshot
                        }
                        state.livePreviewRevision += 1
                    }
                },
            )
            val invalidRpmMsg = viewerStringResource(
                "world_build_studio_repeats_per_meter_invalid_error",
                "Enter a value between 0.01 and 100",
            )
            val diffuseRpmHelperText = if (state.faceIdx < 0) {
                viewerStringResource(
                    "world_build_studio_repeats_per_meter_all_faces_hint",
                    "All faces · per-face dimensions",
                )
            } else {
                val (dimU, dimV) = state.activeFaceDimensions
                if (dimU.isFinite() && dimU > 0f && dimV.isFinite() && dimV > 0f) {
                    viewerStringResource(
                        "world_build_studio_repeats_per_meter_face_dimensions",
                        "%1\$sm × %2\$sm face",
                        LocaleFormatters.formatDecimal(dimU, decimals = 2),
                        LocaleFormatters.formatDecimal(dimV, decimals = 2),
                    )
                } else {
                    null
                }
            }
            BuildStudioRepeatsPerMeterRow(
                tagPrefix = "build_diffuse",
                value = state.diffuseRpmInput,
                onValueChange = {
                    state.diffuseRpmInput = it
                    state.diffuseRpmError = null
                },
                errorMessage = state.diffuseRpmError,
                enabled = state.canEditTexture,
                helperText = diffuseRpmHelperText,
                worldInput = materialEnv.worldInput,
                focusKey = "build_diffuse_repeats_per_meter",
                embeddedInAccordion = true,
                onApply = {
                    val parsedRpm = BuildStudioTextureLogic.parseRepeatsPerMeter(state.diffuseRpmInput)
                    if (parsedRpm == null) {
                        state.diffuseRpmError = invalidRpmMsg
                        return@BuildStudioRepeatsPerMeterRow
                    }
                    state.diffuseRpmError = null
                    state.repUError = null
                    state.repVError = null
                    if (state.faceIdx >= 0) {
                        val (nextU, nextV) = BuildStudioTextureLogic.computeRepeatsFromRepeatsPerMeter(
                            scale = state.liveObject.scale,
                            axes = state.activeFaceAxes,
                            repeatsPerMeter = parsedRpm,
                        )
                        state.updateDiffuseRepeats(
                            repeatU = LocaleFormatters.formatDecimal(nextU, decimals = 2),
                            repeatV = LocaleFormatters.formatDecimal(nextV, decimals = 2),
                        )
                        if (state.canEditTexture && state.livePreviewEnabled) {
                            if (state.livePreviewBaselineSnapshot == null) {
                                state.livePreviewBaselineSnapshot = extendedFields.textureSnapshot
                            }
                            state.livePreviewRevision += 1
                        }
                    } else {
                        val updatedTe = BuildStudioTextureLogic.applyRepeatsPerMeterToTextureEntry(
                            entry = state.te,
                            faceIdx = state.faceIdx,
                            faceCount = state.faceCount,
                            scale = state.liveObject.scale,
                            params = state.liveObject.params,
                            repeatsPerMeter = parsedRpm,
                            sculpt = state.liveObject.sculpt,
                            isFoliage = state.liveObject.isFoliage,
                        )
                        applyLegacyTextureEntryUpdate(
                            backend = backend,
                            localId = state.liveObject.localId,
                            updatedTe = updatedTe,
                            extendedFields = extendedFields,
                            updatedStatusMsg = resources.getString(
                                BuildStudioR.string.world_build_studio_status_updated_texture,
                            ),
                            onRecordTextureEdit = onRecordTextureEdit,
                            onStatus = onStatus,
                            onApplied = {
                                state.sceneVersion = backend.sceneVersion
                                onSceneVersionRefresh?.invoke()
                                val face0 = updatedTe.face(0)
                                state.updateDiffuseRepeats(
                                    repeatU = LocaleFormatters.formatDecimal(face0.repeatU, decimals = 2),
                                    repeatV = LocaleFormatters.formatDecimal(face0.repeatV, decimals = 2),
                                )
                            },
                        )
                    }
                },
            )
            ShapeSlider(stringResource(BuildStudioR.string.world_build_studio_offset_u), state.offU, -1f..1f, enabled = state.canEditTexture, onValueChange = state::updateDiffuseOffU)
            ShapeSlider(stringResource(BuildStudioR.string.world_build_studio_offset_v), state.offV, -1f..1f, enabled = state.canEditTexture, onValueChange = state::updateDiffuseOffV)
            ThemedLabeledSlider(
                label = viewerStringResource("world_build_studio_rotation", "Rotation"),
                value = state.rotationDeg.coerceIn(-180f, 180f),
                onValueChange = state::updateDiffuseRotationDeg,
                valueRange = -180f..180f,
                enabled = state.canEditTexture,
                unit = SliderValueUnit.DEGREES,
                modifier = Modifier.testTag("build_legacy_rotation"),
            )
        }
        ThemedSectionTitle(stringResource(BuildStudioR.string.world_build_studio_mapping))
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            for (option in LegacyMappingOption.entries) {
                ThemedChip(
                    selected = (state.texGen and FaceAppearance.TEM_TEX_GEN_MASK) == option.wireValue,
                    enabled = state.canEditTexture,
                    onClick = { state.texGen = option.wireValue },
                    label = { Text(stringResource(option.labelRes)) },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("build_legacy_mapping_${option.testTagSuffix}"),
                )
            }
        }
        BuildStudioPlanarAlignButton(
            backend = backend,
            liveObject = state.liveObject,
            effectiveSelectedIds = effectiveSelectedIds,
            faceIdx = state.faceIdx,
            texGen = state.texGen,
            isConnected = state.canEditTexture,
            extendedFields = extendedFields,
            onRecordTextureEdit = onRecordTextureEdit,
            onApplyAlignedFace = { updatedFace ->
                state.updateDiffuseUvTransform(
                    repeatU = LocaleFormatters.formatDecimal(updatedFace.repeatU, decimals = 2),
                    repeatV = LocaleFormatters.formatDecimal(updatedFace.repeatV, decimals = 2),
                    offsetU = updatedFace.offsetU,
                    offsetV = updatedFace.offsetV,
                    rotationDeg = BuildStudioTextureLogic.radiansToNormalizedDegrees(updatedFace.rotation),
                )
            },
            onStatus = onStatus,
        )
    }

    val glowExpanded = sectionState.isExpanded(BuildStudioSectionIds.TEXTURE_GLOW_OPACITY)
    val glowActiveCount = BuildStudioSectionBadges.nonDefaultGlowOpacityCount(
        glow = state.glow,
        tintR = state.tintR,
        tintG = state.tintG,
        tintB = state.tintB,
        alpha = state.alpha,
        alphaMode = state.diffuseAlphaMode,
        fullbright = state.fullbright,
    )
    ThemedAccordionSection(
        title = stringResource(BuildStudioR.string.world_build_section_texture_glow_opacity),
        expanded = glowExpanded,
        onToggle = { sectionState.toggle(BuildStudioSectionIds.TEXTURE_GLOW_OPACITY) },
        activeCount = if (!glowExpanded) glowActiveCount else 0,
        activeBadgeTestTag = BuildStudioSectionTestTags.badge(BuildStudioSectionIds.TEXTURE_GLOW_OPACITY),
        modifier = Modifier.testTag(BuildStudioSectionTestTags.section(BuildStudioSectionIds.TEXTURE_GLOW_OPACITY)),
    ) {
        ShapeSlider(stringResource(BuildStudioR.string.world_build_studio_glow), state.glow, 0f..1f, enabled = state.canEditTexture) { state.glow = it }
        PbrColorCard(
            title = stringResource(BuildStudioR.string.world_build_studio_legacy_tint_color),
            r = state.tintR,
            g = state.tintG,
            b = state.tintB,
            enabled = state.canEditTexture,
            onRChange = { state.tintR = it },
            onGChange = { state.tintG = it },
            onBChange = { state.tintB = it },
            onCommit = {},
            testTagPrefix = "build_legacy_tint_color",
            colorTarget = ColorSamplingTarget.DISPLAY_SRGB,
            colorSampler = colorSampler,
            embeddedInAccordion = true,
            onApplySampledColor = { rgb ->
                state.tintR = rgb[0]
                state.tintG = rgb[1]
                state.tintB = rgb[2]
                val parsedTex = BuildStudioTextureLogic.parseRequiredUuid(state.texUuidStr)
                val parsedRepU = LocaleFormatters.parseDecimalFloat(state.repU)
                val parsedRepV = LocaleFormatters.parseDecimalFloat(state.repV)
                if (state.canEditTexture && parsedTex != null && parsedRepU != null && parsedRepV != null) {
                    val updatedTe = buildUpdatedLegacyTextureEntry(
                        te = state.te,
                        faceIdx = state.faceIdx,
                        curFace = state.curFace,
                        textureId = parsedTex,
                        color = floatArrayOf(rgb[0], rgb[1], rgb[2], state.alpha),
                        repeatU = parsedRepU,
                        repeatV = parsedRepV,
                        glow = state.glow,
                        offsetU = state.offU,
                        offsetV = state.offV,
                        rotationDeg = state.rotationDeg,
                        fullbright = state.fullbright,
                        bumpiness = state.bumpiness,
                        shininess = state.shininess,
                        texGen = state.texGen,
                    )
                    applyLegacyTextureEntryUpdate(
                        backend = backend,
                        localId = state.liveObject.localId,
                        updatedTe = updatedTe,
                        extendedFields = extendedFields,
                        updatedStatusMsg = resources.getString(BuildStudioR.string.world_build_studio_status_updated_texture),
                        onRecordTextureEdit = onRecordTextureEdit,
                        onStatus = onStatus,
                    )
                }
            },
        )
        ShapeSlider(stringResource(BuildStudioR.string.world_build_studio_opacity), state.alpha, 0f..1f, enabled = state.canEditTexture) { state.alpha = it }
        BuildStudioLegacyDiffuseAlphaSection(
            alphaMode = state.diffuseAlphaMode,
            alphaMaskCutoff = state.alphaMaskCutoff,
            enabled = state.canEditLegacyMaterial,
            onAlphaModeChange = { state.diffuseAlphaMode = it },
            onAlphaMaskCutoffChange = { state.alphaMaskCutoff = it },
        )
        FlagToggle(stringResource(BuildStudioR.string.world_build_studio_fullbright), state.fullbright, enabled = state.canEditTexture) { state.fullbright = it }
    }
}
