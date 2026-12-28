package app.linkpoint.viewer.ui

import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.res.stringResource
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.LegacyAlphaMode
import app.linkpoint.core.scene.LegacyMaterial
import app.linkpoint.core.scene.MediaEntry
import app.linkpoint.core.scene.ObjectMedia
import app.linkpoint.core.scene.ObjectMediaPlayback
import app.linkpoint.core.scene.PrimParams
import app.linkpoint.core.scene.SculptInfo
import app.linkpoint.core.scene.SimObject
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ui.components.ConfirmDestructiveDialog
import app.linkpoint.viewer.ui.components.LocaleFormatters
import kotlinx.coroutines.flow.drop
import java.util.UUID
import kotlin.math.abs

private const val TEXTURE_FLOAT_EPSILON = 1e-4f
private const val TEXTURE_ROTATION_DEG_EPSILON = 0.01f

/**
 * Returns `true` when the buffered shape parameters or sculpt metadata differ from the committed
 * prim baseline.
 */
internal fun hasBufferedShapeEdits(
    draftParams: PrimParams,
    baselineParams: PrimParams,
    draftSculpt: SculptInfo?,
    baselineSculpt: SculptInfo?,
): Boolean = draftParams != baselineParams || draftSculpt != baselineSculpt

/**
 * Returns `true` when any buffered legacy texture or legacy Blinn-Phong material field differs
 * from the committed [baselineFace] or [baselineMaterial].
 */
internal fun hasBufferedLegacyTextureEdits(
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
    fun decimalTextDiffers(raw: String, baseline: Float): Boolean {
        val expectedText = LocaleFormatters.formatDecimal(baseline, decimals = 2)
        if (raw == expectedText) return false
        val parsed = LocaleFormatters.parseDecimalFloat(raw) ?: return true
        val formattedParsed = LocaleFormatters.formatDecimal(parsed, decimals = 2)
        return formattedParsed != expectedText
    }

    fun floatDiffers(draft: Float, baseline: Float, epsilon: Float = TEXTURE_FLOAT_EPSILON): Boolean = abs(draft - baseline) > epsilon

    fun requiredUuidDiffers(raw: String, baseline: UUID): Boolean {
        if (raw == baseline.toString()) return false
        val parsed = BuildStudioTextureLogic.parseRequiredUuid(raw) ?: return true
        return parsed != baseline
    }

    fun optionalUuidDiffers(raw: String, baseline: UUID?): Boolean {
        if (raw.isBlank() && baseline == null) return false
        if (baseline != null && raw == baseline.toString()) return false
        val parsedResult = BuildStudioTextureLogic.parseOptionalUuid(raw)
        if (parsedResult.isFailure) return true
        return parsedResult.getOrNull() != baseline
    }

    val baselineRotationDeg = BuildStudioTextureLogic.radiansToNormalizedDegrees(baselineFace.rotation)
    val baselineColorR = baselineFace.color.getOrNull(0) ?: 1f
    val baselineColorG = baselineFace.color.getOrNull(1) ?: 1f
    val baselineColorB = baselineFace.color.getOrNull(2) ?: 1f
    val baselineColorA = baselineFace.color.getOrNull(3) ?: 1f

    val legacyFaceDirty = requiredUuidDiffers(texUuidStr, baselineFace.textureId) ||
        decimalTextDiffers(repU, baselineFace.repeatU) ||
        decimalTextDiffers(repV, baselineFace.repeatV) ||
        floatDiffers(offU, baselineFace.offsetU) ||
        floatDiffers(offV, baselineFace.offsetV) ||
        floatDiffers(rotationDeg, baselineRotationDeg, TEXTURE_ROTATION_DEG_EPSILON) ||
        floatDiffers(glow, baselineFace.glow) ||
        fullbright != baselineFace.fullbright ||
        texGen != baselineFace.texGen ||
        shininess != baselineFace.shininess ||
        bumpiness != baselineFace.bumpiness ||
        floatDiffers(tintR, baselineColorR) ||
        floatDiffers(tintG, baselineColorG) ||
        floatDiffers(tintB, baselineColorB) ||
        floatDiffers(alpha, baselineColorA)
    if (legacyFaceDirty) return true

    val baselineAlphaMode = baselineMaterial?.diffuseAlphaMode ?: LegacyAlphaMode.BLEND
    val baselineAlphaCutoff = baselineMaterial?.alphaMaskCutoff ?: 0
    val baselineNormRepU = baselineMaterial?.normTransform?.scaleU ?: 1f
    val baselineNormRepV = baselineMaterial?.normTransform?.scaleV ?: 1f
    val baselineNormOffU = baselineMaterial?.normTransform?.offsetU ?: 0f
    val baselineNormOffV = baselineMaterial?.normTransform?.offsetV ?: 0f
    val baselineNormRotDeg = BuildStudioTextureLogic.radiansToNormalizedDegrees(
        baselineMaterial?.normTransform?.rotation ?: 0f,
    )
    val baselineSpecRepU = baselineMaterial?.specTransform?.scaleU ?: 1f
    val baselineSpecRepV = baselineMaterial?.specTransform?.scaleV ?: 1f
    val baselineSpecOffU = baselineMaterial?.specTransform?.offsetU ?: 0f
    val baselineSpecOffV = baselineMaterial?.specTransform?.offsetV ?: 0f
    val baselineSpecRotDeg = BuildStudioTextureLogic.radiansToNormalizedDegrees(
        baselineMaterial?.specTransform?.rotation ?: 0f,
    )
    val baselineGlossiness = baselineMaterial?.specExp ?: LegacyMaterial.DEFAULT_SPEC_EXP
    val baselineEnvIntensity = baselineMaterial?.envIntensity ?: LegacyMaterial.DEFAULT_ENV_INTENSITY
    val baselineSpecR = baselineMaterial?.specColorR ?: 1f
    val baselineSpecG = baselineMaterial?.specColorG ?: 1f
    val baselineSpecB = baselineMaterial?.specColorB ?: 1f

    return diffuseAlphaMode != baselineAlphaMode ||
        alphaMaskCutoff != baselineAlphaCutoff ||
        optionalUuidDiffers(normMapUuidStr, baselineMaterial?.normMap) ||
        decimalTextDiffers(normRepU, baselineNormRepU) ||
        decimalTextDiffers(normRepV, baselineNormRepV) ||
        floatDiffers(normOffU, baselineNormOffU) ||
        floatDiffers(normOffV, baselineNormOffV) ||
        floatDiffers(normRotDeg, baselineNormRotDeg, TEXTURE_ROTATION_DEG_EPSILON) ||
        optionalUuidDiffers(specMapUuidStr, baselineMaterial?.specMap) ||
        decimalTextDiffers(specRepU, baselineSpecRepU) ||
        decimalTextDiffers(specRepV, baselineSpecRepV) ||
        floatDiffers(specOffU, baselineSpecOffU) ||
        floatDiffers(specOffV, baselineSpecOffV) ||
        floatDiffers(specRotDeg, baselineSpecRotDeg, TEXTURE_ROTATION_DEG_EPSILON) ||
        glossiness != baselineGlossiness ||
        envIntensity != baselineEnvIntensity ||
        floatDiffers(specR, baselineSpecR) ||
        floatDiffers(specG, baselineSpecG) ||
        floatDiffers(specB, baselineSpecB)
}

/**
 * Returns `true` when any buffered media form field differs from the committed [baselineEntry].
 */
internal fun hasBufferedMediaEdits(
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
    fun intTextDiffers(raw: String, baseline: Int): Boolean {
        if (raw == baseline.toString()) return false
        return raw.trim().toIntOrNull() != baseline
    }

    val baselineHomeUrl = baselineEntry?.homeUrl.orEmpty()
    val baselineWidth = baselineEntry?.widthPx ?: ObjectMediaPlayback.DEFAULT_TEXTURE_SIZE
    val baselineHeight = baselineEntry?.heightPx ?: ObjectMediaPlayback.DEFAULT_TEXTURE_SIZE
    val baselineAutoPlay = baselineEntry?.autoPlay ?: false
    val baselineAutoLoop = baselineEntry?.autoLoop ?: false
    val baselineAutoScale = baselineEntry?.autoScale ?: true
    val baselineAutoZoom = baselineEntry?.autoZoom ?: false
    val baselineFirstClickInteract = baselineEntry?.firstClickInteract ?: false
    val baselineControlsStyle = baselineEntry?.controls ?: ObjectMedia.CONTROLS_STANDARD
    val baselinePermsInteract = baselineEntry?.permsInteract ?: ObjectMediaPlayback.PERM_ALL
    val baselinePermsControl = baselineEntry?.permsControl ?: ObjectMediaPlayback.PERM_ALL
    val baselineWhitelistEnable = baselineEntry?.whitelistEnable ?: false
    val baselineWhitelistEntries = baselineEntry?.whitelist.orEmpty()

    return homeUrl != baselineHomeUrl ||
        intTextDiffers(widthText, baselineWidth) ||
        intTextDiffers(heightText, baselineHeight) ||
        autoPlay != baselineAutoPlay ||
        autoLoop != baselineAutoLoop ||
        autoScale != baselineAutoScale ||
        autoZoom != baselineAutoZoom ||
        firstClickInteract != baselineFirstClickInteract ||
        controlsStyle != baselineControlsStyle ||
        permsInteract != baselinePermsInteract ||
        permsControl != baselinePermsControl ||
        whitelistEnable != baselineWhitelistEnable ||
        whitelistEntries != baselineWhitelistEntries ||
        newWhitelistPattern.isNotBlank()
}

/**
 * Resets [fields] to the committed transform values of [prim].
 */
internal fun applySimObjectTransformToFields(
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
internal class OfflineBuildStudioObjectEditGuard(
    val transformFields: BuildStudioTransformFields?,
    val hasUnsavedEdits: Boolean,
    val discardRevision: Int,
    val onBufferedMetadataDirtyChange: (Boolean) -> Unit,
    val onBufferedShapeDirtyChange: (Boolean) -> Unit,
    val onBufferedTextureDirtyChange: (Boolean) -> Unit,
    val onBufferedMediaDirtyChange: (Boolean) -> Unit,
    val runGuardedAction: (() -> Unit) -> Unit,
    val pendingDiscardAction: (() -> Unit)?,
    val confirmDiscard: () -> Unit,
    val dismissDiscard: () -> Unit,
)

/**
 * Hoists [BuildStudioTransformFields] and buffered dirty tracking across the Object, Shape,
 * Texture, and Media tabs above the tab switch in [OfflineBuildStudioScreen], guarding tab
 * switches, prim selection changes, scene-mutating controls, and studio exit with
 * [ConfirmDestructiveDialog].
 */
@Composable
internal fun rememberOfflineBuildStudioObjectEditGuard(
    state: OfflineBuildStudioState,
    selectedPrim: SimObject?,
    posSizeDecimals: Int,
    rotDecimals: Int,
    onRequestExit: (() -> Unit)?,
): OfflineBuildStudioObjectEditGuard {
    val offlineTransformFields = remember(
        selectedPrim?.localId,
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
        selectedPrim?.localId,
        offlineTransformFields,
        posSizeDecimals,
        rotDecimals,
    ) {
        val localId = selectedPrim?.localId ?: return@LaunchedEffect
        val fields = offlineTransformFields ?: return@LaunchedEffect
        snapshotFlow { state.liveTransformVersion }
            .drop(1)
            .collect {
                val livePrim = state.scene.get(localId) ?: return@collect
                applySimObjectTransformToFields(livePrim, fields, posSizeDecimals, rotDecimals)
            }
    }
    var hasBufferedObjectMetadataEdits by remember(selectedPrim?.localId) { mutableStateOf(false) }
    var hasBufferedShapeEdits by remember(selectedPrim?.localId) { mutableStateOf(false) }
    var hasBufferedTextureEdits by remember(selectedPrim?.localId) { mutableStateOf(false) }
    var hasBufferedMediaEdits by remember(selectedPrim?.localId) { mutableStateOf(false) }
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
        discardRevision++
        if (selectedPrim != null && offlineTransformFields != null) {
            applySimObjectTransformToFields(selectedPrim, offlineTransformFields, posSizeDecimals, rotDecimals)
        }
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
        discardRevision = discardRevision,
        onBufferedMetadataDirtyChange = { hasBufferedObjectMetadataEdits = it },
        onBufferedShapeDirtyChange = { hasBufferedShapeEdits = it },
        onBufferedTextureDirtyChange = { hasBufferedTextureEdits = it },
        onBufferedMediaDirtyChange = { hasBufferedMediaEdits = it },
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
internal fun OfflineBuildStudioDiscardEditsDialog(
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    ConfirmDestructiveDialog(
        title = stringResource(R.string.world_studio_discard_edits_title),
        message = stringResource(R.string.world_build_studio_discard_body),
        confirmLabel = stringResource(R.string.world_lsl_script_editor_discard_confirm),
        dismissLabel = stringResource(R.string.world_lsl_script_editor_discard_keep),
        onConfirm = onConfirm,
        onDismiss = onDismiss,
        confirmTestTag = "build_studio_discard_confirm",
        dismissTestTag = "build_studio_discard_cancel",
    )
}
