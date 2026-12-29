package app.linkpoint.viewer.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import app.linkpoint.core.model.ObjectInspectInfo
import app.linkpoint.core.scene.BuildGridSettings
import app.linkpoint.core.scene.ObjectPhysicsData
import app.linkpoint.core.scene.PrimParams
import app.linkpoint.core.scene.SculptInfo
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.ui.components.BuildStudioExtendedFields
import app.linkpoint.viewer.ui.components.EditHistoryStack
import app.linkpoint.viewer.ui.components.LocaleFormatters

data class BuildHistoryUiState(
    val canUndo: Boolean,
    val canRedo: Boolean,
    val nextUndoKind: BuildEditKind?,
    val nextRedoKind: BuildEditKind?,
)

fun resolveBuildHistoryUiState(
    activeHistory: EditHistoryStack<BuildObjectSnapshot>?,
): BuildHistoryUiState {
    val canUndo = activeHistory?.canUndo == true
    val canRedo = activeHistory?.canRedo == true
    return BuildHistoryUiState(
        canUndo = canUndo,
        canRedo = canRedo,
        nextUndoKind = if (canUndo) activeHistory.current?.kind else null,
        nextRedoKind = activeHistory?.nextRedo?.kind,
    )
}

fun createBuildStudioTransformFields(
    restoredSnapshot: BuildObjectSnapshot?,
    baselineObject: SimObject?,
    initialEuler: Vec3,
    posSizeDecimals: Int = BuildGridSettings.DEFAULT_DECIMAL_PRECISION,
    rotDecimals: Int = 1,
): BuildStudioTransformFields = BuildStudioTransformFields(
    initialPosition = restoredSnapshot?.position ?: baselineObject?.position ?: Vec3.ZERO,
    initialScale = restoredSnapshot?.scale ?: baselineObject?.scale ?: Vec3(0.5f, 0.5f, 0.5f),
    initialRotation = restoredSnapshot?.rotationEulerDeg ?: initialEuler,
    posSizeDecimals = posSizeDecimals,
    rotDecimals = rotDecimals,
)

fun initialBuildStudioShapeParams(
    restoredSnapshot: BuildObjectSnapshot?,
    baselineObject: SimObject?,
): PrimParams = restoredSnapshot?.params ?: baselineObject?.params ?: PrimParams()

fun initialBuildStudioSculpt(
    restoredSnapshot: BuildObjectSnapshot?,
    baselineObject: SimObject?,
): SculptInfo? = if (restoredSnapshot != null) restoredSnapshot.sculpt else baselineObject?.sculpt

fun createBuildStudioExtendedFields(
    restoredSnapshot: BuildObjectSnapshot?,
    baselineObject: SimObject?,
    inspectInfo: ObjectInspectInfo?,
): BuildStudioExtendedFields {
    val initialFlags =
        restoredSnapshot?.flags ?: BuildObjectFlagsSnapshot.fromUpdateFlags(baselineObject?.updateFlags ?: 0L)
    val initialSaleType = inspectInfo?.saleType ?: restoredSnapshot?.sale?.saleType ?: 0
    val initialSalePrice = inspectInfo?.salePrice ?: restoredSnapshot?.sale?.salePrice ?: 0
    val initialTexture = restoredSnapshot?.texture ?: BuildTextureSnapshot.from(baselineObject?.textures)
    val initialFeatures =
        restoredSnapshot?.features
            ?: baselineObject?.let { BuildFeaturesSnapshot.from(it) }
            ?: BuildFeaturesSnapshot(null, null, null, ObjectPhysicsData())
    val initialSnapshot =
        restoredSnapshot ?: baselineObject?.let { obj ->
            BuildObjectSnapshot(
                position = obj.position,
                rotationEulerDeg = obj.rotation.toEulerDegrees(),
                scale = obj.scale,
                params = obj.params,
                texture = initialTexture,
                features = initialFeatures,
                flags = initialFlags,
                sale = BuildSaleSnapshot(
                    saleType = initialSaleType,
                    salePrice = initialSalePrice,
                ),
                kind = BuildEditKind.TRANSFORM,
                sculpt = obj.sculpt,
            )
        }
    val initialLegacyMaterial = restoredSnapshot?.legacyMaterial ?: BuildLegacyMaterialSnapshot()
    val initialPbrMaterial = restoredSnapshot?.pbrMaterial ?: BuildPbrMaterialSnapshot.from(baselineObject)
    return BuildStudioExtendedFields(
        initialFlags = initialFlags,
        initialSaleType = initialSaleType,
        initialSalePrice = initialSalePrice,
        initialTexture = initialTexture,
        initialFeatures = initialFeatures,
        initialSnapshot = initialSnapshot,
        initialLegacyMaterial = initialLegacyMaterial,
        initialPbrMaterial = initialPbrMaterial,
    )
}

fun syncBuildTransformFieldsFromSimObject(
    transformFields: BuildStudioTransformFields,
    obj: SimObject,
) {
    val latestEuler = obj.rotation.toEulerDegrees()
    transformFields.px = LocaleFormatters.formatDecimal(obj.position.x, decimals = 3)
    transformFields.py = LocaleFormatters.formatDecimal(obj.position.y, decimals = 3)
    transformFields.pz = LocaleFormatters.formatDecimal(obj.position.z, decimals = 3)
    transformFields.sx = LocaleFormatters.formatDecimal(obj.scale.x, decimals = 3)
    transformFields.sy = LocaleFormatters.formatDecimal(obj.scale.y, decimals = 3)
    transformFields.sz = LocaleFormatters.formatDecimal(obj.scale.z, decimals = 3)
    transformFields.rx = LocaleFormatters.formatDecimal(latestEuler.x, decimals = 1)
    transformFields.ry = LocaleFormatters.formatDecimal(latestEuler.y, decimals = 1)
    transformFields.rz = LocaleFormatters.formatDecimal(latestEuler.z, decimals = 1)
}

@Composable
fun SyncExternalBuildTransformEffect(
    selectedObjectId: Long?,
    externalTransformSyncRevision: Int,
    resolveObject: (Long) -> SimObject?,
    transformFields: BuildStudioTransformFields,
    batchPositionHistory: BuildBatchPositionHistory,
    onSynced: (Boolean) -> Unit,
) {
    LaunchedEffect(selectedObjectId, externalTransformSyncRevision) {
        if (externalTransformSyncRevision > 0) {
            selectedObjectId?.let(resolveObject)?.let { syncBuildTransformFieldsFromSimObject(transformFields, it) }
            onSynced(batchPositionHistory.canUndo)
        }
    }
}

/**
 * Returns `true` when any buffered numeric field in [fields] differs from the committed object
 * transform baseline ([baselinePosition], [baselineScale], [baselineRotationEulerDeg]) or
 * contains an unparseable value.
 */
fun hasBufferedBuildTransformEdits(
    fields: BuildStudioTransformFields,
    baselinePosition: Vec3,
    baselineScale: Vec3,
    baselineRotationEulerDeg: Vec3,
    posSizeDecimals: Int,
    rotDecimals: Int,
): Boolean {
    fun axisDiffers(raw: String, baseline: Float, decimals: Int): Boolean {
        val expectedText = LocaleFormatters.formatDecimal(baseline, decimals = decimals)
        if (raw == expectedText) return false
        val parsed = LocaleFormatters.parseDecimalFloat(raw) ?: return true
        val formattedParsed = LocaleFormatters.formatDecimal(parsed, decimals = decimals)
        return formattedParsed != expectedText
    }

    return axisDiffers(fields.px, baselinePosition.x, posSizeDecimals) ||
        axisDiffers(fields.py, baselinePosition.y, posSizeDecimals) ||
        axisDiffers(fields.pz, baselinePosition.z, posSizeDecimals) ||
        axisDiffers(fields.sx, baselineScale.x, posSizeDecimals) ||
        axisDiffers(fields.sy, baselineScale.y, posSizeDecimals) ||
        axisDiffers(fields.sz, baselineScale.z, posSizeDecimals) ||
        axisDiffers(fields.rx, baselineRotationEulerDeg.x, rotDecimals) ||
        axisDiffers(fields.ry, baselineRotationEulerDeg.y, rotDecimals) ||
        axisDiffers(fields.rz, baselineRotationEulerDeg.z, rotDecimals)
}
