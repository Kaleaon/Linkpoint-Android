package app.linkpoint.viewer.ui

import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.res.stringResource
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.LegacyAlphaMode
import app.linkpoint.core.scene.LegacyMaterial
import app.linkpoint.core.scene.MediaEntry
import app.linkpoint.core.scene.ObjectMedia
import app.linkpoint.core.scene.ObjectMediaPlayback
import app.linkpoint.core.scene.PrimParams
import app.linkpoint.core.scene.SculptInfo
import app.linkpoint.core.scene.SculptKind
import app.linkpoint.core.scene.SimObject
import app.linkpoint.viewer.ui.components.ConfirmDestructiveDialog
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.viewerStringResource
import kotlinx.coroutines.flow.drop
import java.util.UUID
import kotlin.math.abs
import kotlin.math.min
import app.linkpoint.feature.buildstudio.R as BuildStudioR

private const val DIRTY_FLOAT_EPSILON = 1e-4f
private const val DIRTY_DEGREE_EPSILON = 1e-2f

private fun floatFieldDiffers(actual: Float, baseline: Float): Boolean = abs(actual - baseline) > DIRTY_FLOAT_EPSILON

private fun degreeFieldDiffers(actualDeg: Float, baselineDeg: Float): Boolean {
    val normActual = ((actualDeg % 360f) + 360f) % 360f
    val normBaseline = ((baselineDeg % 360f) + 360f) % 360f
    val delta = abs(normActual - normBaseline)
    return min(delta, 360f - delta) > DIRTY_DEGREE_EPSILON
}

private fun decimalTextFieldDiffers(raw: String, baseline: Float, decimals: Int = 2): Boolean {
    val expectedText = LocaleFormatters.formatDecimal(baseline, decimals = decimals)
    if (raw == expectedText) return false
    val parsed = LocaleFormatters.parseDecimalFloat(raw) ?: return true
    return LocaleFormatters.formatDecimal(parsed, decimals = decimals) != expectedText
}

private fun intTextFieldDiffers(raw: String, baseline: Int): Boolean {
    val expectedText = baseline.toString()
    if (raw == expectedText) return false
    val parsed = raw.trim().toIntOrNull() ?: return true
    return parsed != baseline
}

private fun requiredUuidFieldDiffers(raw: String, baseline: UUID): Boolean {
    val parsed = BuildStudioTextureLogic.parseRequiredUuid(raw) ?: return true
    return parsed != baseline
}

private fun optionalUuidFieldDiffers(raw: String, baseline: UUID?): Boolean {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return baseline != null
    val parsed = BuildStudioTextureLogic.parseOptionalUuid(trimmed)
    if (parsed.isFailure) return true
    return parsed.getOrNull() != baseline
}

/**
 * Returns `true` when buffered Shape tab drafts differ from the committed [baselineParams] or
 * [baselineSculpt], including local sculpt-form edits when not yet applied.
 */
fun hasBufferedShapeEdits(
    draftParams: PrimParams,
    baselineParams: PrimParams,
    draftSculpt: SculptInfo?,
    baselineSculpt: SculptInfo?,
    isMeshObject: Boolean = false,
    isSculptMode: Boolean = !isMeshObject && baselineSculpt?.kind == SculptKind.SCULPT,
    sculptUuid: String = baselineSculpt?.takeIf { it.kind == SculptKind.SCULPT }?.assetId?.toString().orEmpty(),
    sculptStitching: Int = BuildStudioShapeLogic.decodeStitchingCode(baselineSculpt),
    sculptMirror: Boolean = BuildStudioShapeLogic.decodeMirrorFlag(baselineSculpt),
    sculptInvert: Boolean = BuildStudioShapeLogic.decodeInvertFlag(baselineSculpt),
): Boolean {
    if (draftParams != baselineParams || draftSculpt != baselineSculpt) return true
    if (isMeshObject) return false
    val baselineIsSculpt = baselineSculpt?.kind == SculptKind.SCULPT
    if (isSculptMode != baselineIsSculpt) return true
    if (!isSculptMode) return false
    val baselineUuid = baselineSculpt?.takeIf { it.kind == SculptKind.SCULPT }?.assetId
    return optionalUuidFieldDiffers(sculptUuid, baselineUuid) ||
        sculptStitching != BuildStudioShapeLogic.decodeStitchingCode(baselineSculpt) ||
        sculptMirror != BuildStudioShapeLogic.decodeMirrorFlag(baselineSculpt) ||
        sculptInvert != BuildStudioShapeLogic.decodeInvertFlag(baselineSculpt)
}

/**
 * Returns `true` when any buffered legacy texture or Blinn-Phong material field differs from the
 * committed [baselineFace] or [baselineMaterial].
 */
fun hasBufferedLegacyTextureOrMaterialEdits(
    baselineFace: FaceAppearance,
    baselineMaterial: LegacyMaterial?,
    texUuidStr: String,
    repU: String,
    repV: String,
    offU: Float,
    offV: Float,
    rotationDeg: Float,
    glow: Float,
    fullbright: Boolean,
    texGen: Int,
    shininess: Int,
    bumpiness: Int,
    tintR: Float,
    tintG: Float,
    tintB: Float,
    alpha: Float,
    diffuseAlphaMode: LegacyAlphaMode,
    alphaMaskCutoff: Int,
    normMapUuidStr: String,
    normRepU: String,
    normRepV: String,
    normOffU: Float,
    normOffV: Float,
    normRotDeg: Float,
    specMapUuidStr: String,
    specRepU: String,
    specRepV: String,
    specOffU: Float,
    specOffV: Float,
    specRotDeg: Float,
    glossiness: Int,
    envIntensity: Int,
    specR: Float,
    specG: Float,
    specB: Float,
): Boolean {
    val baseRotDeg = BuildStudioTextureLogic.radiansToNormalizedDegrees(baselineFace.rotation)
    val textureDirty = requiredUuidFieldDiffers(texUuidStr, baselineFace.textureId) ||
        decimalTextFieldDiffers(repU, baselineFace.repeatU, decimals = 2) ||
        decimalTextFieldDiffers(repV, baselineFace.repeatV, decimals = 2) ||
        floatFieldDiffers(offU, baselineFace.offsetU) ||
        floatFieldDiffers(offV, baselineFace.offsetV) ||
        degreeFieldDiffers(rotationDeg, baseRotDeg) ||
        floatFieldDiffers(glow, baselineFace.glow) ||
        fullbright != baselineFace.fullbright ||
        texGen != baselineFace.texGen ||
        shininess != baselineFace.shininess ||
        bumpiness != baselineFace.bumpiness ||
        floatFieldDiffers(tintR, baselineFace.color.getOrNull(0) ?: 1f) ||
        floatFieldDiffers(tintG, baselineFace.color.getOrNull(1) ?: 1f) ||
        floatFieldDiffers(tintB, baselineFace.color.getOrNull(2) ?: 1f) ||
        floatFieldDiffers(alpha, baselineFace.color.getOrNull(3) ?: 1f)
    if (textureDirty) return true

    val baseAlphaMode = baselineMaterial?.diffuseAlphaMode ?: LegacyAlphaMode.BLEND
    val baseCutoff = baselineMaterial?.alphaMaskCutoff ?: 0
    val baseNormScaleU = baselineMaterial?.normTransform?.scaleU ?: 1f
    val baseNormScaleV = baselineMaterial?.normTransform?.scaleV ?: 1f
    val baseNormOffU = baselineMaterial?.normTransform?.offsetU ?: 0f
    val baseNormOffV = baselineMaterial?.normTransform?.offsetV ?: 0f
    val baseNormRotDeg = BuildStudioTextureLogic.radiansToNormalizedDegrees(baselineMaterial?.normTransform?.rotation ?: 0f)
    val baseSpecScaleU = baselineMaterial?.specTransform?.scaleU ?: 1f
    val baseSpecScaleV = baselineMaterial?.specTransform?.scaleV ?: 1f
    val baseSpecOffU = baselineMaterial?.specTransform?.offsetU ?: 0f
    val baseSpecOffV = baselineMaterial?.specTransform?.offsetV ?: 0f
    val baseSpecRotDeg = BuildStudioTextureLogic.radiansToNormalizedDegrees(baselineMaterial?.specTransform?.rotation ?: 0f)
    val baseGloss = baselineMaterial?.specExp ?: LegacyMaterial.DEFAULT_SPEC_EXP
    val baseEnv = baselineMaterial?.envIntensity ?: LegacyMaterial.DEFAULT_ENV_INTENSITY
    val baseSpecR = baselineMaterial?.specColorR ?: 1f
    val baseSpecG = baselineMaterial?.specColorG ?: 1f
    val baseSpecB = baselineMaterial?.specColorB ?: 1f

    return diffuseAlphaMode != baseAlphaMode ||
        alphaMaskCutoff != baseCutoff ||
        optionalUuidFieldDiffers(normMapUuidStr, baselineMaterial?.normMap) ||
        decimalTextFieldDiffers(normRepU, baseNormScaleU, decimals = 2) ||
        decimalTextFieldDiffers(normRepV, baseNormScaleV, decimals = 2) ||
        floatFieldDiffers(normOffU, baseNormOffU) ||
        floatFieldDiffers(normOffV, baseNormOffV) ||
        degreeFieldDiffers(normRotDeg, baseNormRotDeg) ||
        optionalUuidFieldDiffers(specMapUuidStr, baselineMaterial?.specMap) ||
        decimalTextFieldDiffers(specRepU, baseSpecScaleU, decimals = 2) ||
        decimalTextFieldDiffers(specRepV, baseSpecScaleV, decimals = 2) ||
        floatFieldDiffers(specOffU, baseSpecOffU) ||
        floatFieldDiffers(specOffV, baseSpecOffV) ||
        degreeFieldDiffers(specRotDeg, baseSpecRotDeg) ||
        glossiness != baseGloss ||
        envIntensity != baseEnv ||
        floatFieldDiffers(specR, baseSpecR) ||
        floatFieldDiffers(specG, baseSpecG) ||
        floatFieldDiffers(specB, baseSpecB)
}

/**
 * Returns `true` when any buffered media form field differs from the committed [baselineEntry].
 */
fun hasBufferedMediaEdits(
    baselineEntry: MediaEntry?,
    homeUrl: String,
    widthText: String,
    heightText: String,
    autoPlay: Boolean,
    autoLoop: Boolean,
    autoScale: Boolean,
    autoZoom: Boolean,
    firstClickInteract: Boolean,
    controlsStyle: Int,
    permsInteract: Int,
    permsControl: Int,
    whitelistEnable: Boolean,
    whitelistEntries: List<String>,
    newWhitelistPattern: String,
): Boolean {
    val baseHomeUrl = baselineEntry?.homeUrl.orEmpty()
    val baseWidth = baselineEntry?.widthPx ?: ObjectMediaPlayback.DEFAULT_TEXTURE_SIZE
    val baseHeight = baselineEntry?.heightPx ?: ObjectMediaPlayback.DEFAULT_TEXTURE_SIZE
    val baseAutoPlay = baselineEntry?.autoPlay ?: false
    val baseAutoLoop = baselineEntry?.autoLoop ?: false
    val baseAutoScale = baselineEntry?.autoScale ?: true
    val baseAutoZoom = baselineEntry?.autoZoom ?: false
    val baseFirstClickInteract = baselineEntry?.firstClickInteract ?: false
    val baseControlsStyle = baselineEntry?.controls ?: ObjectMedia.CONTROLS_STANDARD
    val basePermsInteract = baselineEntry?.permsInteract ?: ObjectMediaPlayback.PERM_ALL
    val basePermsControl = baselineEntry?.permsControl ?: ObjectMediaPlayback.PERM_ALL
    val baseWhitelistEnable = baselineEntry?.whitelistEnable ?: false
    val baseWhitelist = baselineEntry?.whitelist.orEmpty()

    return homeUrl != baseHomeUrl ||
        intTextFieldDiffers(widthText, baseWidth) ||
        intTextFieldDiffers(heightText, baseHeight) ||
        autoPlay != baseAutoPlay ||
        autoLoop != baseAutoLoop ||
        autoScale != baseAutoScale ||
        autoZoom != baseAutoZoom ||
        firstClickInteract != baseFirstClickInteract ||
        controlsStyle != baseControlsStyle ||
        permsInteract != basePermsInteract ||
        permsControl != basePermsControl ||
        whitelistEnable != baseWhitelistEnable ||
        whitelistEntries != baseWhitelist ||
        newWhitelistPattern.isNotBlank()
}

/**
 * Resets [fields] to the committed transform values of [prim].
 */
fun applySimObjectTransformToFields(
    prim: SimObject,
    fields: BuildStudioTransformFields,
    posSizeDecimals: Int,
    rotDecimals: Int,
) {
    fields.applySnapshot(
        snapshot = BuildObjectSnapshot(
            position = prim.position,
            rotationEulerDeg = prim.rotation.toEulerDegrees(),
            scale = prim.scale,
            params = prim.params,
            texture = BuildTextureSnapshot.from(prim.textures),
            features = BuildFeaturesSnapshot.from(prim),
            flags = BuildObjectFlagsSnapshot.fromUpdateFlags(prim.updateFlags),
            sale = BuildSaleSnapshot(saleType = 0, salePrice = 0),
            kind = BuildEditKind.TRANSFORM,
            sculpt = prim.sculpt,
        ),
        posSizeDecimals = posSizeDecimals,
        rotDecimals = rotDecimals,
    )
}

@Stable
class OfflineBuildStudioObjectEditGuard(
    val transformFields: BuildStudioTransformFields?,
    val hasUnsavedEdits: Boolean,
    val onBufferedMetadataDirtyChange: (Boolean) -> Unit,
    val onBufferedShapeDirtyChange: (Boolean) -> Unit,
    val onBufferedTextureDirtyChange: (Boolean) -> Unit,
    val onBufferedMediaDirtyChange: (Boolean) -> Unit,
    val discardRevision: Int,
    val runGuardedAction: (() -> Unit) -> Unit,
    val pendingDiscardAction: (() -> Unit)?,
    val confirmDiscard: () -> Unit,
    val dismissDiscard: () -> Unit,
)

/**
 * Hoists [BuildStudioTransformFields] and buffered dirty tracking across Object, Shape, Texture,
 * and Media tabs above the tab switch in [OfflineBuildStudioScreen], guarding tab switches,
 * selection changes, history, prim lifecycle, and studio exit with [ConfirmDestructiveDialog].
 */
@Composable
fun rememberOfflineBuildStudioObjectEditGuard(
    state: OfflineBuildStudioState,
    selectedPrim: SimObject?,
    posSizeDecimals: Int,
    rotDecimals: Int,
    onRequestExit: (() -> Unit)?,
): OfflineBuildStudioObjectEditGuard {
    val selectedPrimLocalId = selectedPrim?.localId
    val offlineTransformFields = remember(
        selectedPrimLocalId,
        state.revision,
        posSizeDecimals,
        rotDecimals,
    ) {
        selectedPrim?.let { prim ->
            BuildStudioTransformFields(
                initialPosition = prim.position,
                initialScale = prim.scale,
                initialRotation = prim.rotation.toEulerDegrees(),
                posSizeDecimals = posSizeDecimals,
                rotDecimals = rotDecimals,
            )
        }
    }
    LaunchedEffect(
        state,
        selectedPrimLocalId,
        offlineTransformFields,
        posSizeDecimals,
        rotDecimals,
    ) {
        val localId = selectedPrimLocalId ?: return@LaunchedEffect
        val fields = offlineTransformFields ?: return@LaunchedEffect
        snapshotFlow { state.liveTransformVersion }
            .drop(1)
            .collect {
                val livePrim = state.scene.get(localId) ?: return@collect
                applySimObjectTransformToFields(livePrim, fields, posSizeDecimals, rotDecimals)
            }
    }
    var hasBufferedObjectMetadataEdits by remember(selectedPrimLocalId) { mutableStateOf(false) }
    var hasBufferedShapeEdits by remember(selectedPrimLocalId) { mutableStateOf(false) }
    var hasBufferedTextureEdits by remember(selectedPrimLocalId) { mutableStateOf(false) }
    var hasBufferedMediaEdits by remember(selectedPrimLocalId) { mutableStateOf(false) }
    var discardRevision by remember { mutableIntStateOf(0) }
    val hasBufferedTransformEdits = selectedPrim != null &&
        offlineTransformFields != null &&
        hasBufferedBuildTransformEdits(
            fields = offlineTransformFields,
            baselinePosition = selectedPrim.position,
            baselineScale = selectedPrim.scale,
            baselineRotationEulerDeg = selectedPrim.rotation.toEulerDegrees(),
            posSizeDecimals = posSizeDecimals,
            rotDecimals = rotDecimals,
        )
    val hasUnsavedEdits = selectedPrim != null && (
        hasBufferedObjectMetadataEdits ||
            hasBufferedTransformEdits ||
            hasBufferedShapeEdits ||
            hasBufferedTextureEdits ||
            hasBufferedMediaEdits
        )
    var pendingDiscardAction by remember { mutableStateOf<(() -> Unit)?>(null) }
    var pendingSystemBack by remember { mutableStateOf(false) }
    val backDispatcher = LocalOnBackPressedDispatcherOwner.current?.onBackPressedDispatcher
    val resetBufferedEdits: () -> Unit = {
        hasBufferedObjectMetadataEdits = false
        hasBufferedShapeEdits = false
        hasBufferedTextureEdits = false
        hasBufferedMediaEdits = false
        if (selectedPrim != null && offlineTransformFields != null) {
            applySimObjectTransformToFields(selectedPrim, offlineTransformFields, posSizeDecimals, rotDecimals)
        }
        discardRevision++
    }
    val runGuardedAction: (() -> Unit) -> Unit = { action ->
        if (hasUnsavedEdits) {
            pendingDiscardAction = action
        } else {
            action()
        }
    }
    val requestExitStudio: () -> Unit = {
        runGuardedAction {
            if (onRequestExit != null) {
                onRequestExit()
            } else {
                pendingSystemBack = true
            }
        }
    }
    LaunchedEffect(pendingSystemBack, hasUnsavedEdits) {
        if (pendingSystemBack && !hasUnsavedEdits) {
            pendingSystemBack = false
            backDispatcher?.onBackPressed()
        }
    }
    RegisterDockedToolDismissGuard {
        if (hasUnsavedEdits) {
            pendingDiscardAction = { onRequestExit?.invoke() ?: run { pendingSystemBack = true } }
            false
        } else {
            true
        }
    }
    BackHandlerWithSoftKey(enabled = hasUnsavedEdits) {
        requestExitStudio()
    }
    return OfflineBuildStudioObjectEditGuard(
        transformFields = offlineTransformFields,
        hasUnsavedEdits = hasUnsavedEdits,
        onBufferedMetadataDirtyChange = { hasBufferedObjectMetadataEdits = it },
        onBufferedShapeDirtyChange = { hasBufferedShapeEdits = it },
        onBufferedTextureDirtyChange = { hasBufferedTextureEdits = it },
        onBufferedMediaDirtyChange = { hasBufferedMediaEdits = it },
        discardRevision = discardRevision,
        runGuardedAction = runGuardedAction,
        pendingDiscardAction = pendingDiscardAction,
        confirmDiscard = {
            val action = pendingDiscardAction
            pendingDiscardAction = null
            resetBufferedEdits()
            action?.invoke()
        },
        dismissDiscard = { pendingDiscardAction = null },
    )
}

/**
 * Discard confirmation dialog matching [BuildStudioSheet]'s unsaved-edits guard.
 */
@Composable
fun OfflineBuildStudioDiscardEditsDialog(
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    ConfirmDestructiveDialog(
        title = viewerStringResource("world_studio_discard_edits_title", "Discard unsaved edits?"),
        message = stringResource(BuildStudioR.string.world_build_studio_discard_body),
        confirmLabel = viewerStringResource("world_lsl_script_editor_discard_confirm", "Discard"),
        dismissLabel = viewerStringResource("world_lsl_script_editor_discard_keep", "Keep editing"),
        onConfirm = onConfirm,
        onDismiss = onDismiss,
        confirmTestTag = "build_studio_discard_confirm",
        dismissTestTag = "build_studio_discard_cancel",
    )
}

class BuildStudioFocusCoordinator {
    var activeFocusRequester: FocusRequester? = null
    var activeFocusKey: Any? = null
    var isLayoutTransitioning: Boolean = false
}

val LocalBuildStudioFocusCoordinator = compositionLocalOf<BuildStudioFocusCoordinator?> { null }

@Composable
fun Modifier.preserveBuildStudioFocus(focusKey: Any? = null): Modifier {
    val coordinator = LocalBuildStudioFocusCoordinator.current ?: return this
    val requester = remember { FocusRequester() }
    DisposableEffect(coordinator, requester, focusKey) {
        if (focusKey != null && coordinator.activeFocusKey == focusKey) {
            coordinator.activeFocusRequester = requester
            val _ = runCatching { requester.requestFocus() }
        }
        onDispose {
            if (coordinator.activeFocusRequester === requester) {
                coordinator.activeFocusRequester = null
            }
            if (focusKey != null && coordinator.activeFocusKey == focusKey && !coordinator.isLayoutTransitioning) {
                coordinator.activeFocusKey = null
            }
        }
    }
    return this
        .focusRequester(requester)
        .onFocusChanged { focusState ->
            if (focusState.isFocused) {
                coordinator.activeFocusRequester = requester
                coordinator.activeFocusKey = focusKey
            } else if (coordinator.activeFocusRequester === requester && !coordinator.isLayoutTransitioning) {
                coordinator.activeFocusRequester = null
                if (coordinator.activeFocusKey == focusKey) {
                    coordinator.activeFocusKey = null
                }
            }
        }
}

@Composable
fun OfflineBuildStudioEditLinkedBarHost(
    state: OfflineBuildStudioState,
    selectedPrim: SimObject?,
    runGuardedAction: (() -> Unit) -> Unit,
) {
    if (selectedPrim == null) return
    val linksetMembers = remember(selectedPrim.localId, state.revision) {
        state.scene.linksetMembers(selectedPrim)
    }
    if (linksetMembers.size >= 2) {
        BuildStudioEditLinkedBar(
            liveSelectedObject = selectedPrim,
            linksetMembers = linksetMembers,
            editLinkedEnabled = state.editLinkedEnabled,
            onToggleEditLinked = { enabled ->
                runGuardedAction { state.toggleEditLinked(enabled) }
            },
            onSelectObject = { next ->
                runGuardedAction { state.selectPrim(next.localId) }
            },
        )
    }
}
