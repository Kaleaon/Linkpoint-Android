package app.linkpoint.viewer.ui

import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.res.stringResource
import app.linkpoint.core.scene.SimObject
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ui.components.ConfirmDestructiveDialog
import kotlinx.coroutines.flow.drop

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
    val onBufferedMetadataDirtyChange: (Boolean) -> Unit,
    val runGuardedAction: (() -> Unit) -> Unit,
    val pendingDiscardAction: (() -> Unit)?,
    val confirmDiscard: () -> Unit,
    val dismissDiscard: () -> Unit,
)

/**
 * Hoists [BuildStudioTransformFields] and buffered metadata dirty tracking above the tab switch in
 * [OfflineBuildStudioScreen], guarding tab switches, prim selection changes, and studio exit with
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
    val hasUnsavedEdits = selectedPrim != null && (hasBufferedObjectMetadataEdits || hasBufferedTransformEdits)
    var pendingDiscardAction by remember { mutableStateOf<(() -> Unit)?>(null) }
    var pendingSystemBack by remember { mutableStateOf(false) }
    val backDispatcher = LocalOnBackPressedDispatcherOwner.current?.onBackPressedDispatcher
    val resetBufferedEdits: () -> Unit = {
        hasBufferedObjectMetadataEdits = false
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
        onBufferedMetadataDirtyChange = { hasBufferedObjectMetadataEdits = it },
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
