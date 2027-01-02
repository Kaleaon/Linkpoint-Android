package app.linkpoint.viewer.ui

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.RegionInfo
import app.linkpoint.core.net.Messages
import app.linkpoint.core.net.TerrainRawXferException
import app.linkpoint.core.net.TerrainRawXferManager
import app.linkpoint.core.scene.TextureTransform
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.SafDocumentReadResult
import app.linkpoint.viewer.data.SafDocumentReader
import app.linkpoint.viewer.data.SafDocumentWriter
import app.linkpoint.viewer.data.SafPendingActionStore
import app.linkpoint.viewer.host.ViewerHostStringKey
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.input.WorldInputController
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.hudOverlaySurface
import app.linkpoint.viewer.ui.components.AdaptiveCardActionBar
import app.linkpoint.viewer.ui.components.AdaptiveCardActionStrategy
import app.linkpoint.viewer.ui.components.AdaptiveCardButtonAction
import app.linkpoint.viewer.ui.components.CapabilityTechnicalDetailsDisclosure
import app.linkpoint.viewer.ui.components.ConfirmDestructiveDialog
import app.linkpoint.viewer.ui.components.LinkpointLoadingLayout
import app.linkpoint.viewer.ui.components.LinkpointLoadingState
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.ThemedAdaptiveKeyValueRow
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedDividerStyle
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedSearchTextField
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.resolveThemedCardHorizontalPadding
import app.linkpoint.viewer.ui.components.viewerStringResource
import app.linkpoint.viewer.ui.components.worldTextInputFocus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.DecimalFormatSymbols
import java.util.Locale
import java.util.UUID
import kotlin.math.PI
import app.linkpoint.feature.buildstudio.R as BuildStudioR

enum class TerrainSurfaceMode {
    DIFFUSE,
    PBR,
}

private data class TerrainUvDraft(
    val scaleU: String,
    val scaleV: String,
    val offsetU: String,
    val offsetV: String,
    val rotationDeg: String,
)

private data class TerrainDraftKey(
    val detailTextureIds: List<UUID>,
    val startHeights: List<Float>,
    val heightRanges: List<Float>,
    val materialIds: List<UUID?>,
    val materialTransforms: List<TextureTransform>,
    val waterHeight: Float?,
    val raiseLimit: Float?,
    val lowerLimit: Float?,
)

private data class PendingRawUpload(
    val displayName: String,
    val bytes: ByteArray,
)

private data class PickerMaterialEntry(
    val item: InventoryItem,
    val displayName: String,
    val assetId: UUID,
    val folderName: String,
)

private val TERRAIN_SLOT_LABEL_RES = intArrayOf(
    BuildStudioR.string.settings_estate_admin_terrain_slot_1,
    BuildStudioR.string.settings_estate_admin_terrain_slot_2,
    BuildStudioR.string.settings_estate_admin_terrain_slot_3,
    BuildStudioR.string.settings_estate_admin_terrain_slot_4,
)

private val TERRAIN_CORNER_LABEL_RES = intArrayOf(
    ViewerResourceBridge.stringResByName("settings_estate_admin_terrain_corner_sw", "SW"),
    ViewerResourceBridge.stringResByName("settings_estate_admin_terrain_corner_nw", "NW"),
    ViewerResourceBridge.stringResByName("settings_estate_admin_terrain_corner_se", "SE"),
    ViewerResourceBridge.stringResByName("settings_estate_admin_terrain_corner_ne", "NE"),
)

private fun buildTerrainDraftKey(region: RegionInfo?): TerrainDraftKey {
    val terrain = region?.terrain
    return TerrainDraftKey(
        detailTextureIds = terrain?.detailTextureIds?.take(4) ?: List(4) { Messages.NULL_UUID },
        startHeights = terrain?.startHeights?.toList()?.take(4) ?: listOf(10f, 10f, 10f, 10f),
        heightRanges = terrain?.heightRanges?.toList()?.take(4) ?: listOf(40f, 40f, 40f, 40f),
        materialIds = terrain?.materialIds?.take(4) ?: List(4) { null },
        materialTransforms = terrain?.materialTransforms?.take(4) ?: List(4) { TextureTransform() },
        waterHeight = region?.waterHeight,
        raiseLimit = region?.terrainRaiseLimit,
        lowerLimit = region?.terrainLowerLimit,
    )
}

fun filterTerrainDecimalInput(
    raw: String,
    allowNegative: Boolean = true,
    maxLength: Int = 8,
    locale: Locale = Locale.getDefault(),
): String {
    val localeDecimalSeparator = DecimalFormatSymbols.getInstance(locale).decimalSeparator
    var seenSeparator = false
    var seenSign = false
    return buildString(raw.length.coerceAtMost(maxLength)) {
        for (ch in raw) {
            if (length >= maxLength) break
            if (LocaleFormatters.isDirectionalMark(ch)) continue
            when {
                Character.digit(ch, 10) >= 0 -> append(ch)

                allowNegative && (ch == '-' || ch == '\u2212') && length == 0 && !seenSign -> {
                    seenSign = true
                    append('-')
                }

                ch == '.' || ch == ',' || ch == '\u066B' || ch == localeDecimalSeparator -> {
                    if (!seenSeparator) {
                        seenSeparator = true
                        append(ch)
                    }
                }
            }
        }
    }
}

private fun formatTerrainField(value: Float, locale: Locale, decimals: Int = 1): String = LocaleFormatters.formatDecimal(
    value = value.takeIf { it.isFinite() } ?: 0f,
    decimals = decimals,
    locale = locale,
)

private fun radiansToDegrees(radians: Float): Float = ((radians.takeIf { it.isFinite() } ?: 0f) * 180.0 / PI).toFloat()

private fun degreesToRadians(degrees: Float): Float = ((degrees.takeIf { it.isFinite() } ?: 0f) * PI / 180.0).toFloat()

private fun transformToDraft(transform: TextureTransform, locale: Locale): TerrainUvDraft = TerrainUvDraft(
    scaleU = formatTerrainField(transform.scaleU, locale, decimals = 2),
    scaleV = formatTerrainField(transform.scaleV, locale, decimals = 2),
    offsetU = formatTerrainField(transform.offsetU, locale, decimals = 2),
    offsetV = formatTerrainField(transform.offsetV, locale, decimals = 2),
    rotationDeg = formatTerrainField(radiansToDegrees(transform.rotation), locale, decimals = 1),
)

private fun draftToTransform(draft: TerrainUvDraft, fallback: TextureTransform, locale: Locale): TextureTransform = TextureTransform(
    scaleU = LocaleFormatters.parseDecimalFloat(draft.scaleU, locale) ?: fallback.scaleU,
    scaleV = LocaleFormatters.parseDecimalFloat(draft.scaleV, locale) ?: fallback.scaleV,
    offsetU = LocaleFormatters.parseDecimalFloat(draft.offsetU, locale) ?: fallback.offsetU,
    offsetV = LocaleFormatters.parseDecimalFloat(draft.offsetV, locale) ?: fallback.offsetV,
    rotation = LocaleFormatters.parseDecimalFloat(draft.rotationDeg, locale)
        ?.let(::degreesToRadians)
        ?: fallback.rotation,
)

@Composable
fun EstateTerrainTabContent(
    host: ViewerHost,
    isConnected: Boolean,
    canEdit: Boolean,
    disconnectedMsg: String,
    onStatus: (String) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val region by host.session.region.collectAsStateWithLifecycle()
    val capabilities by host.session.capabilities.collectAsStateWithLifecycle()
    val currentLocale = LocalConfiguration.current.locales.get(0)
        ?: LocaleFormatters.defaultLocale()

    val hasModifyRegionCap = !capabilities["ModifyRegion"].isNullOrBlank()
    val draftKey = remember(region) { buildTerrainDraftKey(region) }

    var surfaceMode by remember(draftKey.materialIds) {
        mutableStateOf(
            if (region?.terrain?.hasPbrMaterials == true && hasModifyRegionCap) {
                TerrainSurfaceMode.PBR
            } else {
                TerrainSurfaceMode.DIFFUSE
            },
        )
    }
    var selectedSlot by remember { mutableIntStateOf(0) }

    var diffuseIds by remember(draftKey.detailTextureIds) {
        mutableStateOf(List(4) { idx -> draftKey.detailTextureIds.getOrElse(idx) { Messages.NULL_UUID } })
    }
    var pbrMaterialIds by remember(draftKey.materialIds) {
        mutableStateOf(List(4) { idx -> draftKey.materialIds.getOrNull(idx) })
    }
    var uvDrafts by remember(draftKey.materialTransforms, currentLocale) {
        mutableStateOf(
            List(4) { idx ->
                transformToDraft(draftKey.materialTransforms.getOrElse(idx) { TextureTransform() }, currentLocale)
            },
        )
    }
    var startHeightTexts by remember(draftKey.startHeights, currentLocale) {
        mutableStateOf(
            List(4) { idx -> formatTerrainField(draftKey.startHeights.getOrElse(idx) { 10f }, currentLocale) },
        )
    }
    var heightRangeTexts by remember(draftKey.heightRanges, currentLocale) {
        mutableStateOf(
            List(4) { idx -> formatTerrainField(draftKey.heightRanges.getOrElse(idx) { 40f }, currentLocale) },
        )
    }
    var waterHeightText by remember(draftKey.waterHeight, currentLocale) {
        mutableStateOf(formatTerrainField(draftKey.waterHeight ?: 20f, currentLocale))
    }
    var raiseLimitText by remember(draftKey.raiseLimit, currentLocale) {
        mutableStateOf(formatTerrainField(draftKey.raiseLimit ?: 4f, currentLocale))
    }
    var lowerLimitText by remember(draftKey.lowerLimit, currentLocale) {
        mutableStateOf(formatTerrainField(draftKey.lowerLimit ?: -4f, currentLocale))
    }

    var diffusePickerSlot by remember { mutableStateOf<Int?>(null) }
    var materialPickerSlot by remember { mutableStateOf<Int?>(null) }
    var confirmBake by remember { mutableStateOf(false) }
    var pendingRawUpload by remember { mutableStateOf<PendingRawUpload?>(null) }
    var rawTransferProgress by remember { mutableStateOf<Float?>(null) }
    var rawTransferLabel by remember { mutableStateOf<String?>(null) }
    var applyingChanges by remember { mutableStateOf(false) }

    val regionName = region?.name
    val defaultRawName = remember(regionName) {
        TerrainRawXferManager.sanitizeRawFilename(regionName?.ifBlank { "region_terrain" } ?: "region_terrain")
    }

    val downloadRawLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/octet-stream"),
    ) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        if (!isConnected) {
            val _ = scope.launch {
                withContext(NonCancellable + Dispatchers.IO) {
                    val _ = SafPendingActionStore.deleteOrphanDocument(context, uri)
                }
            }
            onStatus(disconnectedMsg)
            return@rememberLauncherForActivityResult
        }
        val _ = scope.launch {
            rawTransferProgress = 0f
            rawTransferLabel = context.getString(BuildStudioR.string.settings_estate_admin_terrain_status_downloading, 0)
            var writeCompleted = false
            try {
                val result = host.session.downloadRawTerrain(
                    filename = defaultRawName,
                    onProgress = { p ->
                        rawTransferProgress = p
                        rawTransferLabel = context.getString(
                            BuildStudioR.string.settings_estate_admin_terrain_status_downloading,
                            (p * 100f).toInt().coerceIn(0, 100),
                        )
                    },
                )
                result.fold(
                    onSuccess = { bytes ->
                        val writeErr = withContext(Dispatchers.IO) {
                            SafDocumentWriter.writeBytes(context, uri, bytes).exceptionOrNull()
                        }
                        if (writeErr != null) {
                            onStatus(
                                context.getString(
                                    BuildStudioR.string.settings_estate_admin_terrain_status_download_failed,
                                    writeErr.toUserFacingError(
                                        context = context,
                                        fallbackResId = ViewerResourceBridge.stringResByName("settings_estate_admin_terrain_error_write_selected_file", "Unable to write to the selected file."),
                                        logTag = "EstateTerrainTab",
                                    ),
                                ),
                            )
                        } else {
                            writeCompleted = true
                            val savedName = queryDisplayName(context, uri) ?: defaultRawName
                            onStatus(context.getString(BuildStudioR.string.settings_estate_admin_terrain_status_downloaded, savedName))
                        }
                    },
                    onFailure = { err ->
                        onStatus(
                            context.getString(
                                BuildStudioR.string.settings_estate_admin_terrain_status_download_failed,
                                formatTerrainTransferError(context, err),
                            ),
                        )
                    },
                )
            } catch (ce: CancellationException) {
                throw ce
            } finally {
                if (!writeCompleted) {
                    withContext(NonCancellable + Dispatchers.IO) {
                        val _ = SafPendingActionStore.deleteOrphanDocument(context, uri)
                    }
                }
                rawTransferProgress = null
                rawTransferLabel = null
            }
        }
    }

    val uploadRawLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        val _ = scope.launch {
            val readResult = withContext(Dispatchers.IO) {
                SafDocumentReader.readDocument(
                    context = context,
                    uri = uri,
                    maxBytes = TerrainRawXferManager.RAW_TERRAIN_EXPECTED_BYTES.toLong(),
                    fallbackDisplayName = defaultRawName,
                )
            }
            when (readResult) {
                is SafDocumentReadResult.Success -> {
                    val bytes = readResult.bytes
                    if (!TerrainRawXferManager.isValidRawTerrainSize(bytes.size)) {
                        onStatus(
                            context.resources.getQuantityString(
                                ViewerResourceBridge.pluralResByName("settings_estate_admin_terrain_status_invalid_raw_size", "Invalid RAW file size (%1\$d byte). Expected %2\$d bytes for a 256×256 region.", "Invalid RAW file size (%1\$d bytes). Expected %2\$d bytes for a 256×256 region."),
                                bytes.size,
                                bytes.size,
                                TerrainRawXferManager.RAW_TERRAIN_EXPECTED_BYTES,
                            ),
                        )
                    } else {
                        pendingRawUpload = PendingRawUpload(displayName = readResult.displayName, bytes = bytes)
                    }
                }

                is SafDocumentReadResult.TooLarge -> {
                    val reportedBytes = readResult.reportedBytes
                    if (reportedBytes != null && reportedBytes <= Int.MAX_VALUE.toLong()) {
                        val reportedCount = reportedBytes.toInt()
                        onStatus(
                            context.resources.getQuantityString(
                                ViewerResourceBridge.pluralResByName("settings_estate_admin_terrain_status_invalid_raw_size", "Invalid RAW file size (%1\$d byte). Expected %2\$d bytes for a 256×256 region.", "Invalid RAW file size (%1\$d bytes). Expected %2\$d bytes for a 256×256 region."),
                                reportedCount,
                                reportedCount,
                                TerrainRawXferManager.RAW_TERRAIN_EXPECTED_BYTES,
                            ),
                        )
                    } else {
                        onStatus(
                            context.resources.getQuantityString(
                                ViewerResourceBridge.pluralResByName("settings_estate_admin_terrain_status_raw_too_large", "RAW terrain file is too large. Expected %1\$d byte for a 256×256 region.", "RAW terrain file is too large. Expected %1\$d bytes for a 256×256 region."),
                                TerrainRawXferManager.RAW_TERRAIN_EXPECTED_BYTES,
                                TerrainRawXferManager.RAW_TERRAIN_EXPECTED_BYTES,
                            ),
                        )
                    }
                }

                is SafDocumentReadResult.Unreadable -> {
                    val detail = readResult.message.ifBlank {
                        context.getString(ViewerResourceBridge.stringResByName("settings_estate_admin_terrain_error_read_selected_file", "Unable to read the selected file."))
                    }
                    onStatus(
                        context.getString(
                            BuildStudioR.string.settings_estate_admin_terrain_status_upload_failed,
                            detail,
                        ),
                    )
                }
            }
        }
    }

    val canEditPbr = canEdit && hasModifyRegionCap
    val look = LocalLinkpointLook.current

    Column(verticalArrangement = Arrangement.spacedBy(look.cardStackSpacing)) {
        TerrainGroundSurfacesCard(
            host = host,
            surfaceMode = surfaceMode,
            onSurfaceModeChange = { surfaceMode = it },
            hasModifyRegionCap = hasModifyRegionCap,
            canEdit = canEdit,
            canEditPbr = canEditPbr,
            selectedSlot = selectedSlot,
            onSelectSlot = { selectedSlot = it },
            diffuseIds = diffuseIds,
            pbrMaterialIds = pbrMaterialIds,
            uvDrafts = uvDrafts,
            onUpdateUv = { slotIdx, transform ->
                uvDrafts = uvDrafts.mapIndexed { idx, item ->
                    if (idx == slotIdx) transform(item) else item
                }
            },
            onOpenDiffusePicker = { diffusePickerSlot = it },
            onOpenMaterialPicker = { materialPickerSlot = it },
        )

        TerrainElevationRangesCard(
            host = host,
            canEdit = canEdit,
            startHeightTexts = startHeightTexts,
            heightRangeTexts = heightRangeTexts,
            onStartHeightChange = { cornerIdx, filtered ->
                startHeightTexts = startHeightTexts.mapIndexed { idx, old ->
                    if (idx == cornerIdx) filtered else old
                }
            },
            onHeightRangeChange = { cornerIdx, filtered ->
                heightRangeTexts = heightRangeTexts.mapIndexed { idx, old ->
                    if (idx == cornerIdx) filtered else old
                }
            },
        )

        TerrainWaterLimitsCard(
            host = host,
            canEdit = canEdit,
            applyingChanges = applyingChanges,
            waterHeightText = waterHeightText,
            raiseLimitText = raiseLimitText,
            lowerLimitText = lowerLimitText,
            onWaterHeightChange = { waterHeightText = it },
            onRaiseLimitChange = { raiseLimitText = it },
            onLowerLimitChange = { lowerLimitText = it },
            onApplyChanges = {
                if (!isConnected) {
                    onStatus(disconnectedMsg)
                    return@TerrainWaterLimitsCard
                }
                val parsedStarts = FloatArray(4) { idx ->
                    LocaleFormatters.parseDecimalFloat(startHeightTexts[idx], currentLocale)
                        ?: draftKey.startHeights.getOrElse(idx) { 10f }
                }
                val parsedRanges = FloatArray(4) { idx ->
                    (
                        LocaleFormatters.parseDecimalFloat(heightRangeTexts[idx], currentLocale)
                            ?: draftKey.heightRanges.getOrElse(idx) { 40f }
                        ).coerceAtLeast(0f)
                }
                val parsedWater = (
                    LocaleFormatters.parseDecimalFloat(waterHeightText, currentLocale)
                        ?: draftKey.waterHeight
                        ?: 20f
                    ).coerceIn(0f, 100f)
                val parsedRaise = (
                    LocaleFormatters.parseDecimalFloat(raiseLimitText, currentLocale)
                        ?: draftKey.raiseLimit
                        ?: 4f
                    ).coerceIn(-100f, 100f)
                val parsedLower = (
                    LocaleFormatters.parseDecimalFloat(lowerLimitText, currentLocale)
                        ?: draftKey.lowerLimit
                        ?: -4f
                    ).coerceIn(-100f, 100f)

                val _ = scope.launch {
                    applyingChanges = true
                    try {
                        if (surfaceMode == TerrainSurfaceMode.PBR && hasModifyRegionCap) {
                            val transforms = List(4) { idx ->
                                draftToTransform(
                                    draft = uvDrafts[idx],
                                    fallback = draftKey.materialTransforms.getOrElse(idx) { TextureTransform() },
                                    locale = currentLocale,
                                )
                            }
                            val pbrOk = host.session.setRegionTerrainMaterials(pbrMaterialIds, transforms)
                            if (!pbrOk) {
                                onStatus(context.getString(BuildStudioR.string.settings_estate_admin_terrain_status_pbr_failed))
                                return@launch
                            }
                            host.session.setRegionTerrainHeights(parsedStarts, parsedRanges)
                            host.session.commitRegionTerrainTextures()
                        } else {
                            host.session.applyRegionTerrainTexturesAndHeights(
                                textureIds = diffuseIds,
                                startHeights = parsedStarts,
                                heightRanges = parsedRanges,
                            )
                        }
                        host.session.setRegionTerrain(
                            waterHeight = parsedWater,
                            terrainRaiseLimit = parsedRaise,
                            terrainLowerLimit = parsedLower,
                        )
                        onStatus(context.getString(BuildStudioR.string.settings_estate_admin_terrain_status_applied))
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: IllegalStateException) {
                        onStatus(disconnectedMsg)
                    } finally {
                        applyingChanges = false
                    }
                }
            },
        )

        TerrainOperationsCard(
            canEdit = canEdit,
            rawTransferProgress = rawTransferProgress,
            rawTransferLabel = rawTransferLabel,
            onRequestBake = { confirmBake = true },
            onRequestDownloadRaw = {
                val _ = downloadRawLauncher.safeLaunch(defaultRawName) { err ->
                    onStatus(
                        context.getString(
                            BuildStudioR.string.settings_estate_admin_terrain_status_download_failed,
                            err.toUserFacingError(context = context, logTag = "EstateTerrainTab"),
                        ),
                    )
                }
            },
            onRequestUploadRaw = {
                val _ = uploadRawLauncher.safeLaunch(arrayOf("application/octet-stream", "*/*")) { err ->
                    onStatus(
                        context.getString(
                            BuildStudioR.string.settings_estate_admin_terrain_status_upload_failed,
                            err.toUserFacingError(context = context, logTag = "EstateTerrainTab"),
                        ),
                    )
                }
            },
        )
    }

    // Diffuse inventory texture picker dialog
    diffusePickerSlot?.let { slotIdx ->
        val slotLabel = stringResource(TERRAIN_SLOT_LABEL_RES[slotIdx])
        FeatureBuildStudioHostBridge.modals.TerrainTexturePicker(
            host = host,
            titleOverride = stringResource(BuildStudioR.string.settings_estate_admin_terrain_texture_picker_title, slotLabel),
            onSelectTexture = { selectedId ->
                diffuseIds = diffuseIds.mapIndexed { idx, old ->
                    if (idx == slotIdx) selectedId ?: Messages.NULL_UUID else old
                }
                diffusePickerSlot = null
            },
            onDismiss = { diffusePickerSlot = null },
        )
    }

    // PBR inventory material picker dialog (AT_MATERIAL = 57)
    materialPickerSlot?.let { slotIdx ->
        val slotLabel = stringResource(TERRAIN_SLOT_LABEL_RES[slotIdx])
        InventoryMaterialPickerDialog(
            host = host,
            title = stringResource(BuildStudioR.string.settings_estate_admin_terrain_material_picker_title, slotLabel),
            onSelectMaterial = { selectedId ->
                pbrMaterialIds = pbrMaterialIds.mapIndexed { idx, old ->
                    if (idx == slotIdx) selectedId else old
                }
                materialPickerSlot = null
            },
            onDismiss = { materialPickerSlot = null },
        )
    }

    // Bake Terrain confirmation dialog
    if (confirmBake) {
        ConfirmDestructiveDialog(
            title = stringResource(BuildStudioR.string.settings_estate_admin_terrain_bake_confirm_title),
            message = stringResource(BuildStudioR.string.settings_estate_admin_terrain_bake_confirm_message),
            confirmLabel = stringResource(BuildStudioR.string.settings_estate_admin_terrain_bake_confirm_action),
            confirmTestTag = "estate_terrain_bake_confirm_btn",
            dismissTestTag = "estate_terrain_bake_dismiss_btn",
            onDismiss = { confirmBake = false },
            onConfirm = {
                confirmBake = false
                if (runConnectedSessionAction(host.session, disconnectedMsg, onStatus) {
                        host.session.bakeRegionTerrain()
                    }
                ) {
                    onStatus(context.getString(BuildStudioR.string.settings_estate_admin_terrain_status_baked))
                }
            },
        )
    }

    // Upload RAW confirmation dialog
    pendingRawUpload?.let { upload ->
        ConfirmDestructiveDialog(
            title = stringResource(BuildStudioR.string.settings_estate_admin_terrain_upload_confirm_title),
            message = stringResource(BuildStudioR.string.settings_estate_admin_terrain_upload_confirm_message, upload.displayName),
            confirmLabel = stringResource(BuildStudioR.string.settings_estate_admin_terrain_upload_confirm_action),
            confirmTestTag = "estate_terrain_upload_confirm_btn",
            dismissTestTag = "estate_terrain_upload_dismiss_btn",
            onDismiss = { pendingRawUpload = null },
            onConfirm = {
                pendingRawUpload = null
                if (!isConnected) {
                    onStatus(disconnectedMsg)
                    return@ConfirmDestructiveDialog
                }
                val _ = scope.launch {
                    rawTransferProgress = 0f
                    rawTransferLabel = context.getString(BuildStudioR.string.settings_estate_admin_terrain_status_uploading, 0)
                    try {
                        val result = host.session.uploadRawTerrain(
                            filename = upload.displayName,
                            payload = upload.bytes,
                            onProgress = { p ->
                                rawTransferProgress = p
                                rawTransferLabel = context.getString(
                                    BuildStudioR.string.settings_estate_admin_terrain_status_uploading,
                                    (p * 100f).toInt().coerceIn(0, 100),
                                )
                            },
                        )
                        result.fold(
                            onSuccess = {
                                onStatus(
                                    context.getString(
                                        BuildStudioR.string.settings_estate_admin_terrain_status_uploaded,
                                        upload.displayName,
                                    ),
                                )
                            },
                            onFailure = { err ->
                                onStatus(
                                    context.getString(
                                        BuildStudioR.string.settings_estate_admin_terrain_status_upload_failed,
                                        formatTerrainTransferError(context, err),
                                    ),
                                )
                            },
                        )
                    } finally {
                        rawTransferProgress = null
                        rawTransferLabel = null
                    }
                }
            },
        )
    }
}

@Composable
private fun TerrainGroundSurfacesCard(
    host: ViewerHost,
    surfaceMode: TerrainSurfaceMode,
    onSurfaceModeChange: (TerrainSurfaceMode) -> Unit,
    hasModifyRegionCap: Boolean,
    canEdit: Boolean,
    canEditPbr: Boolean,
    selectedSlot: Int,
    onSelectSlot: (Int) -> Unit,
    diffuseIds: List<UUID>,
    pbrMaterialIds: List<UUID?>,
    uvDrafts: List<TerrainUvDraft>,
    onUpdateUv: (Int, (TerrainUvDraft) -> TerrainUvDraft) -> Unit,
    onOpenDiffusePicker: (Int) -> Unit,
    onOpenMaterialPicker: (Int) -> Unit,
) {
    ThemedCard(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("estate_terrain_surfaces_card"),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing)) {
            ThemedAdaptiveKeyValueRow(
                labelWeight = 0.6f,
                valueWeight = 0.4f,
                rowVerticalAlignment = Alignment.CenterVertically,
                stackWidthThreshold = 260.dp,
                label = { labelModifier ->
                    Text(
                        text = stringResource(BuildStudioR.string.settings_estate_admin_terrain_ground_surfaces),
                        style = MaterialTheme.typography.titleMedium,
                        color = contentCs.onSurface,
                        modifier = labelModifier,
                    )
                },
                value = { valueModifier ->
                    Text(
                        text = stringResource(BuildStudioR.string.settings_estate_admin_terrain_slot_count),
                        style = MaterialTheme.typography.labelSmall,
                        color = contentCs.onSurfaceVariant,
                        modifier = valueModifier,
                    )
                },
            )

            // Segmented surface mode toggle: Diffuse Textures vs PBR Materials
            val isDiffuse = surfaceMode == TerrainSurfaceMode.DIFFUSE
            val isPbr = surfaceMode == TerrainSurfaceMode.PBR
            AdaptiveCardActionBar(
                actions = listOf(
                    AdaptiveCardButtonAction(
                        label = stringResource(BuildStudioR.string.settings_estate_admin_terrain_mode_diffuse),
                        onClick = { onSurfaceModeChange(TerrainSurfaceMode.DIFFUSE) },
                        variant = if (isDiffuse) ThemedButtonVariant.TONAL else ThemedButtonVariant.OUTLINED,
                        modifier = Modifier.semantics { selected = isDiffuse },
                        testTag = "estate_terrain_mode_diffuse",
                    ),
                    AdaptiveCardButtonAction(
                        label = stringResource(BuildStudioR.string.settings_estate_admin_terrain_mode_pbr),
                        onClick = { onSurfaceModeChange(TerrainSurfaceMode.PBR) },
                        variant = if (isPbr) ThemedButtonVariant.TONAL else ThemedButtonVariant.OUTLINED,
                        modifier = Modifier.semantics { selected = isPbr },
                        testTag = "estate_terrain_mode_pbr",
                    ),
                ),
                strategy = AdaptiveCardActionStrategy.STACKED_ROWS,
                horizontalSpacing = LocalLinkpointLook.current.densityTokens.listSpacing,
                verticalSpacing = LocalLinkpointLook.current.densityTokens.listSpacing,
            )

            if (surfaceMode == TerrainSurfaceMode.PBR && !hasModifyRegionCap) {
                ThemedSurface(
                    role = ThemedSurfaceRole.TILE,
                    containerColor = contentCs.surfaceContainerHigh,
                    contentPadding = PaddingValues(LocalLinkpointLook.current.densityTokens.rowVerticalPadding),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("estate_terrain_pbr_unavailable_note"),
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing)) {
                        Text(
                            text = stringResource(BuildStudioR.string.settings_estate_admin_terrain_pbr_unavailable),
                            style = MaterialTheme.typography.bodySmall,
                            color = contentCs.onSurfaceVariant,
                        )
                        CapabilityTechnicalDetailsDisclosure(
                            missingCapability = "ModifyRegion",
                            testTagPrefix = "estate_terrain_pbr_capability_details",
                        )
                    }
                }
            }

            // 2x2 Terrain Material / Texture Swatch Grid
            for (rowIdx in 0 until 2) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                ) {
                    for (colIdx in 0 until 2) {
                        val slotIdx = rowIdx * 2 + colIdx
                        val slotLabel = stringResource(TERRAIN_SLOT_LABEL_RES[slotIdx])
                        val isSelected = selectedSlot == slotIdx
                        val slotEditable = if (surfaceMode == TerrainSurfaceMode.PBR) canEditPbr else canEdit
                        val swatchTextureId = if (surfaceMode == TerrainSurfaceMode.DIFFUSE) {
                            diffuseIds[slotIdx]
                        } else {
                            null
                        }
                        val swatchMaterialId = pbrMaterialIds[slotIdx]

                        TerrainSurfaceSwatch(
                            host = host,
                            slotLabel = slotLabel,
                            mode = surfaceMode,
                            textureId = swatchTextureId,
                            materialId = swatchMaterialId,
                            isSelected = isSelected,
                            enabled = slotEditable,
                            onSelectOrEdit = {
                                if (surfaceMode == TerrainSurfaceMode.DIFFUSE) {
                                    onSelectSlot(slotIdx)
                                    if (canEdit) onOpenDiffusePicker(slotIdx)
                                } else {
                                    if (selectedSlot == slotIdx && canEditPbr) {
                                        onOpenMaterialPicker(slotIdx)
                                    } else {
                                        onSelectSlot(slotIdx)
                                    }
                                }
                            },
                            onEditClick = {
                                onSelectSlot(slotIdx)
                                if (surfaceMode == TerrainSurfaceMode.DIFFUSE) {
                                    if (canEdit) onOpenDiffusePicker(slotIdx)
                                } else {
                                    if (canEditPbr) onOpenMaterialPicker(slotIdx)
                                }
                            },
                            modifier = Modifier
                                .weight(1f)
                                .testTag("estate_terrain_slot_$slotIdx"),
                        )
                    }
                }
            }

            // Inline UV Transform row (PBR Materials mode)
            if (surfaceMode == TerrainSurfaceMode.PBR) {
                ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
                val activeSlotLabel = stringResource(TERRAIN_SLOT_LABEL_RES[selectedSlot])
                val activeUv = uvDrafts[selectedSlot]

                ThemedAdaptiveKeyValueRow(
                    labelWeight = 0.55f,
                    valueWeight = 0.45f,
                    rowVerticalAlignment = Alignment.CenterVertically,
                    stackWidthThreshold = 260.dp,
                    label = { labelModifier ->
                        Text(
                            text = stringResource(BuildStudioR.string.settings_estate_admin_terrain_uv_transform),
                            style = MaterialTheme.typography.labelLarge,
                            color = contentCs.onSurfaceVariant,
                            modifier = labelModifier,
                        )
                    },
                    value = { valueModifier ->
                        Text(
                            text = activeSlotLabel,
                            style = MaterialTheme.typography.labelMedium,
                            color = contentCs.primary,
                            modifier = valueModifier.testTag("estate_terrain_uv_slot_label"),
                        )
                    },
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                ) {
                    TerrainDecimalField(
                        value = activeUv.scaleU,
                        onValueChange = { v -> onUpdateUv(selectedSlot) { it.copy(scaleU = filterTerrainDecimalInput(v, allowNegative = false)) } },
                        label = stringResource(BuildStudioR.string.settings_estate_admin_terrain_uv_scale_u),
                        enabled = canEditPbr,
                        worldInput = host.worldInput,
                        testTag = "estate_terrain_uv_scale_u",
                        modifier = Modifier.weight(1f),
                    )
                    TerrainDecimalField(
                        value = activeUv.scaleV,
                        onValueChange = { v -> onUpdateUv(selectedSlot) { it.copy(scaleV = filterTerrainDecimalInput(v, allowNegative = false)) } },
                        label = stringResource(BuildStudioR.string.settings_estate_admin_terrain_uv_scale_v),
                        enabled = canEditPbr,
                        worldInput = host.worldInput,
                        testTag = "estate_terrain_uv_scale_v",
                        modifier = Modifier.weight(1f),
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                ) {
                    TerrainDecimalField(
                        value = activeUv.offsetU,
                        onValueChange = { v -> onUpdateUv(selectedSlot) { it.copy(offsetU = filterTerrainDecimalInput(v, allowNegative = true)) } },
                        label = viewerStringResource("settings_estate_admin_terrain_uv_offset_u", "Offset U"),
                        enabled = canEditPbr,
                        worldInput = host.worldInput,
                        testTag = "estate_terrain_uv_offset_u",
                        modifier = Modifier.weight(1f),
                    )
                    TerrainDecimalField(
                        value = activeUv.offsetV,
                        onValueChange = { v -> onUpdateUv(selectedSlot) { it.copy(offsetV = filterTerrainDecimalInput(v, allowNegative = true)) } },
                        label = viewerStringResource("settings_estate_admin_terrain_uv_offset_v", "Offset V"),
                        enabled = canEditPbr,
                        worldInput = host.worldInput,
                        testTag = "estate_terrain_uv_offset_v",
                        modifier = Modifier.weight(1f),
                    )
                    TerrainDecimalField(
                        value = activeUv.rotationDeg,
                        onValueChange = { v -> onUpdateUv(selectedSlot) { it.copy(rotationDeg = filterTerrainDecimalInput(v, allowNegative = true)) } },
                        label = viewerStringResource("settings_estate_admin_terrain_uv_rot", "Rot (°)"),
                        enabled = canEditPbr,
                        worldInput = host.worldInput,
                        testTag = "estate_terrain_uv_rot",
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }
}

@Composable
private fun TerrainElevationRangesCard(
    host: ViewerHost,
    canEdit: Boolean,
    startHeightTexts: List<String>,
    heightRangeTexts: List<String>,
    onStartHeightChange: (Int, String) -> Unit,
    onHeightRangeChange: (Int, String) -> Unit,
) {
    ThemedCard(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("estate_terrain_elevation_card"),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing)) {
            Text(
                text = stringResource(BuildStudioR.string.settings_estate_admin_terrain_elevation_ranges),
                style = MaterialTheme.typography.titleMedium,
                color = contentCs.onSurface,
            )
            for (rowIdx in 0 until 2) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                ) {
                    for (colIdx in 0 until 2) {
                        val cornerIdx = rowIdx * 2 + colIdx
                        ThemedSurface(
                            role = ThemedSurfaceRole.TILE,
                            containerColor = contentCs.surfaceContainerLow,
                            contentPadding = PaddingValues(LocalLinkpointLook.current.densityTokens.rowVerticalPadding),
                            modifier = Modifier.weight(1f),
                        ) {
                            Column(verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing)) {
                                Text(
                                    text = stringResource(TERRAIN_CORNER_LABEL_RES[cornerIdx]),
                                    style = MaterialTheme.typography.labelLarge,
                                    color = contentCs.onSurface,
                                )
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
                                ) {
                                    TerrainDecimalField(
                                        value = startHeightTexts[cornerIdx],
                                        onValueChange = { v ->
                                            onStartHeightChange(cornerIdx, filterTerrainDecimalInput(v, allowNegative = true))
                                        },
                                        label = viewerStringResource("settings_estate_admin_terrain_start_m", "Start (m)"),
                                        enabled = canEdit,
                                        worldInput = host.worldInput,
                                        testTag = "estate_terrain_corner_${cornerIdx}_start",
                                        modifier = Modifier.weight(1f),
                                    )
                                    TerrainDecimalField(
                                        value = heightRangeTexts[cornerIdx],
                                        onValueChange = { v ->
                                            onHeightRangeChange(cornerIdx, filterTerrainDecimalInput(v, allowNegative = false))
                                        },
                                        label = stringResource(BuildStudioR.string.settings_estate_admin_terrain_range_m),
                                        enabled = canEdit,
                                        worldInput = host.worldInput,
                                        testTag = "estate_terrain_corner_${cornerIdx}_range",
                                        modifier = Modifier.weight(1f),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TerrainWaterLimitsCard(
    host: ViewerHost,
    canEdit: Boolean,
    applyingChanges: Boolean,
    waterHeightText: String,
    raiseLimitText: String,
    lowerLimitText: String,
    onWaterHeightChange: (String) -> Unit,
    onRaiseLimitChange: (String) -> Unit,
    onLowerLimitChange: (String) -> Unit,
    onApplyChanges: () -> Unit,
) {
    ThemedCard(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("estate_terrain_limits_card"),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing)) {
            Text(
                text = stringResource(BuildStudioR.string.settings_estate_admin_terrain_water_and_limits),
                style = MaterialTheme.typography.titleMedium,
                color = contentCs.onSurface,
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            ) {
                TerrainDecimalField(
                    value = waterHeightText,
                    onValueChange = { onWaterHeightChange(filterTerrainDecimalInput(it, allowNegative = false)) },
                    label = stringResource(BuildStudioR.string.settings_estate_admin_terrain_water_height),
                    enabled = canEdit,
                    worldInput = host.worldInput,
                    testTag = "estate_terrain_water_height_input",
                    modifier = Modifier.weight(1f),
                )
                TerrainDecimalField(
                    value = raiseLimitText,
                    onValueChange = { onRaiseLimitChange(filterTerrainDecimalInput(it, allowNegative = true)) },
                    label = stringResource(BuildStudioR.string.settings_estate_admin_terrain_raise_limit),
                    enabled = canEdit,
                    worldInput = host.worldInput,
                    testTag = "estate_terrain_raise_limit_input",
                    modifier = Modifier.weight(1f),
                )
                TerrainDecimalField(
                    value = lowerLimitText,
                    onValueChange = { onLowerLimitChange(filterTerrainDecimalInput(it, allowNegative = true)) },
                    label = stringResource(BuildStudioR.string.settings_estate_admin_terrain_lower_limit),
                    enabled = canEdit,
                    worldInput = host.worldInput,
                    testTag = "estate_terrain_lower_limit_input",
                    modifier = Modifier.weight(1f),
                )
            }

            ThemedButton(
                onClick = onApplyChanges,
                enabled = canEdit && !applyingChanges,
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("estate_terrain_apply_btn"),
            ) {
                Text(stringResource(BuildStudioR.string.settings_estate_admin_terrain_apply))
            }
        }
    }
}

@Composable
private fun TerrainOperationsCard(
    canEdit: Boolean,
    rawTransferProgress: Float?,
    rawTransferLabel: String?,
    onRequestBake: () -> Unit,
    onRequestDownloadRaw: () -> Unit,
    onRequestUploadRaw: () -> Unit,
) {
    ThemedCard(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("estate_terrain_operations_card"),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing)) {
            Text(
                text = stringResource(BuildStudioR.string.settings_estate_admin_terrain_operations),
                style = MaterialTheme.typography.titleMedium,
                color = contentCs.onSurface,
            )

            rawTransferProgress?.let {
                LinkpointLoadingState(
                    layout = LinkpointLoadingLayout.Inline,
                    label = rawTransferLabel,
                    boundedAnimation = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("estate_terrain_raw_progress"),
                )
            }

            ThemedButton(
                onClick = onRequestBake,
                enabled = canEdit && rawTransferProgress == null,
                variant = ThemedButtonVariant.OUTLINED,
                colors = ButtonDefaults.outlinedButtonColors(contentColor = contentCs.tertiary),
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("estate_terrain_bake_btn"),
            ) {
                Text(stringResource(BuildStudioR.string.settings_estate_admin_terrain_bake))
            }

            AdaptiveCardActionBar(
                actions = listOf(
                    AdaptiveCardButtonAction(
                        label = stringResource(BuildStudioR.string.settings_estate_admin_terrain_download_raw),
                        onClick = onRequestDownloadRaw,
                        enabled = canEdit && rawTransferProgress == null,
                        variant = ThemedButtonVariant.TONAL,
                        testTag = "estate_terrain_download_raw_btn",
                    ),
                    AdaptiveCardButtonAction(
                        label = stringResource(BuildStudioR.string.settings_estate_admin_terrain_upload_raw),
                        onClick = onRequestUploadRaw,
                        enabled = canEdit && rawTransferProgress == null,
                        variant = ThemedButtonVariant.TONAL,
                        testTag = "estate_terrain_upload_raw_btn",
                    ),
                ),
                strategy = AdaptiveCardActionStrategy.STACKED_ROWS,
                horizontalSpacing = LocalLinkpointLook.current.densityTokens.listSpacing,
                verticalSpacing = LocalLinkpointLook.current.densityTokens.listSpacing,
            )
        }
    }
}

@Composable
private fun TerrainSurfaceSwatch(
    host: ViewerHost,
    slotLabel: String,
    mode: TerrainSurfaceMode,
    textureId: UUID?,
    materialId: UUID?,
    isSelected: Boolean,
    enabled: Boolean,
    onSelectOrEdit: () -> Unit,
    onEditClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    ThemedCard(
        onClick = if (enabled || mode == TerrainSurfaceMode.PBR) onSelectOrEdit else null,
        borderColor = if (isSelected) cs.primary else null,
        allowRuleBorderRouting = !isSelected,
        contentPadding = PaddingValues(),
        modifier = modifier.aspectRatio(1f),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Box(modifier = Modifier.fillMaxSize()) {
            if (mode == TerrainSurfaceMode.DIFFUSE) {
                FeatureBuildStudioHostBridge.modals.TexturePreview(
                    host = host,
                    textureId = textureId,
                    contentDescription = slotLabel,
                    previewSize = 128.dp,
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                val hasMat = materialId != null && materialId != Messages.NULL_UUID
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(if (hasMat) contentCs.surfaceContainerHigh else contentCs.surfaceContainerLow),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                        modifier = Modifier.padding(LocalLinkpointLook.current.densityTokens.textButtonHorizontalPadding),
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.Layout.Layers,
                            contentDescription = null,
                            tint = if (isSelected) contentCs.primary else contentCs.onSurfaceVariant,
                            modifier = Modifier.size(28.dp),
                        )
                        Text(
                            text = if (hasMat) materialId.toString().take(8) else "—",
                            style = MaterialTheme.typography.labelSmall,
                            color = contentCs.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }

            if (enabled) {
                ThemedSurface(
                    onClick = onEditClick,
                    enabled = enabled,
                    selected = isSelected,
                    role = ThemedSurfaceRole.BADGE,
                    containerColor = contentCs.hudOverlaySurface(look),
                    borderColor = if (isSelected) contentCs.primary else null,
                    contentPadding = LocalLinkpointLook.current.densityTokens.compactContentPadding,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(LocalLinkpointLook.current.densityTokens.compactSpacing)
                        .semantics { role = Role.Button },
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = LinkpointIcons.Action.Edit,
                            contentDescription = stringResource(BuildStudioR.string.settings_estate_admin_terrain_edit_slot_cd, slotLabel),
                            tint = if (isSelected) contentCs.primary else contentCs.onSurfaceVariant,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                }
            }

            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .background(contentCs.hudOverlaySurface(look, glassEnabled = LocalGlassEffectsEnabled.current))
                    .padding(
                        horizontal = LocalLinkpointLook.current.densityTokens.textButtonHorizontalPadding,
                        vertical = LocalLinkpointLook.current.densityTokens.compactSpacing,
                    ),
            ) {
                Text(
                    text = slotLabel,
                    style = MaterialTheme.typography.labelMedium,
                    color = if (isSelected) contentCs.primary else contentCs.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun TerrainDecimalField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    enabled: Boolean,
    worldInput: WorldInputController,
    testTag: String,
    modifier: Modifier = Modifier,
) {
    ThemedTextField(
        value = value,
        onValueChange = onValueChange,
        label = {
            Text(
                text = label,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        },
        singleLine = true,
        enabled = enabled,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        modifier = modifier
            .worldTextInputFocus(worldInput)
            .testTag(testTag),
    )
}

private fun collectInventoryMaterials(
    inventory: InventoryState,
    query: String,
    useLibrary: Boolean,
    locale: Locale = Locale.getDefault(),
): List<PickerMaterialEntry> {
    val effectiveUseLibrary = useLibrary && inventory.libraryRootId != null
    val trashId = inventory.trashFolderId()
    val needle = query.trim().lowercase(locale)
    return buildList {
        for ((folderId, items) in inventory.items) {
            if (folderId == trashId || inventory.isFolderInTrash(folderId)) continue
            if (inventory.isLibraryFolder(folderId) != effectiveUseLibrary) continue
            val folderName = inventory.folders[folderId]?.name.orEmpty()
            for (item in items) {
                if (inventory.isLibraryItem(item) != effectiveUseLibrary) continue
                if (inventory.isItemInTrash(item)) continue
                val resolved = inventory.resolveItem(item)
                if (inventory.isItemInTrash(resolved)) continue
                if (inventory.effectiveAssetTypeForResolved(resolved) != InventoryActionLogic.ASSET_MATERIAL) continue
                val assetId = resolved.assetId.takeUnless { it == Messages.NULL_UUID } ?: continue
                val displayName = resolved.name.ifBlank { item.name }.ifBlank { assetId.toString().take(8) }
                if (needle.isNotEmpty()) {
                    val desc = resolved.description.ifBlank { item.description }
                    val matches = displayName.lowercase(locale).contains(needle) ||
                        folderName.lowercase(locale).contains(needle) ||
                        desc.lowercase(locale).contains(needle)
                    if (!matches) continue
                }
                add(
                    PickerMaterialEntry(
                        item = item,
                        displayName = displayName,
                        assetId = assetId,
                        folderName = folderName,
                    ),
                )
            }
        }
    }.sortedWith(
        compareBy<PickerMaterialEntry, String>(LocaleFormatters.stringComparator(locale = locale)) { it.displayName }
            .thenBy { it.item.id },
    )
}

@Composable
fun InventoryMaterialPickerDialog(
    host: ViewerHost,
    title: String,
    onSelectMaterial: (UUID?) -> Unit,
    onDismiss: () -> Unit,
    onFetchFolder: suspend (UUID, Boolean) -> Unit = { folderId, force ->
        host.session.fetchInventoryFolder(folderId, force = force)
    },
) {
    val context = LocalContext.current
    val inventory by host.session.inventory.collectAsStateWithLifecycle()
    var query by remember { mutableStateOf("") }
    var useLibrary by remember { mutableStateOf(false) }
    val effectiveUseLibrary = useLibrary && inventory.libraryRootId != null
    val locale = LocalConfiguration.current.locales.get(0)
        ?: LocaleFormatters.defaultLocale()
    val fetchState = rememberInventoryPickerFetchState(effectiveUseLibrary)

    val materialsFolderId = remember(inventory.folders, inventory.libraryRootId, effectiveUseLibrary) {
        if (effectiveUseLibrary) {
            inventory.libraryRootId
        } else {
            inventory.personalSystemFolderId(InventoryActionLogic.ASSET_MATERIAL)
        }
    }
    LaunchedEffect(materialsFolderId, effectiveUseLibrary, fetchState.retryNonce) {
        fetchState.clearError()
        val id = materialsFolderId ?: return@LaunchedEffect
        val isManualRefresh = fetchState.consumeManualRefresh()
        val shouldFetch = isManualRefresh || id !in inventory.loaded
        if (!shouldFetch) return@LaunchedEffect
        val _ = fetchState.runFetch(context = context, logTag = "InventoryMaterialPicker") {
            onFetchFolder(id, isManualRefresh)
        }
    }

    val filtered = remember(inventory, query, effectiveUseLibrary, locale) {
        collectInventoryMaterials(inventory, query, effectiveUseLibrary, locale)
    }
    // Subscribe in the outer composition scope so ThemedDialog subcomposition observes
    // async fetch-state updates reliably.
    val currentLoadingFolder = fetchState.isLoading
    val currentFetchError = fetchState.errorMessage

    ThemedDialog(
        title = title,
        onDismissRequest = onDismiss,
        scrollableBody = false,
        compactBodyHeaderReserve = 160.dp,
        modifier = Modifier.testTag("terrain_material_picker_dialog"),
        confirmButton = {
            ThemedButton(
                onClick = onDismiss,
                variant = ThemedButtonVariant.TEXT,
                modifier = Modifier.defaultMinSize(minHeight = 48.dp),
            ) {
                Text(viewerStringResource("settings_cache_settings_cancel", "Cancel"))
            }
        },
        dismissButton = {
            ThemedButton(
                onClick = { onSelectMaterial(null) },
                variant = ThemedButtonVariant.OUTLINED,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("terrain_material_picker_clear_btn"),
            ) {
                Text(viewerStringResource("social_profile_portrait_clear", "Clear Portrait"))
            }
        },
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            if (inventory.libraryRootId != null) {
                ThemedFlowActionRow(
                    horizontalSpacing = LocalLinkpointLook.current.densityTokens.listSpacing,
                    verticalSpacing = LocalLinkpointLook.current.densityTokens.listSpacing,
                ) {
                    ThemedChip(
                        selected = !effectiveUseLibrary,
                        onClick = { useLibrary = false },
                        label = { Text(viewerStringResource("inventory_picker_root_my_inventory", "My Inventory")) },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("terrain_material_picker_scope_personal"),
                    )
                    ThemedChip(
                        selected = effectiveUseLibrary,
                        onClick = { useLibrary = true },
                        label = { Text(viewerStringResource(ViewerHostStringKey.INVENTORY_TAB_LIBRARY)) },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("terrain_material_picker_scope_library"),
                    )
                }
            }
            ThemedSearchTextField(
                value = query,
                onValueChange = { query = it },
                label = { Text(viewerStringResource("social_texture_picker_search_placeholder", "Filter by texture name or folder…")) },
                leadingIcon = { Icon(imageVector = LinkpointIcons.Action.Search, contentDescription = null) },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .worldTextInputFocus(host.worldInput)
                    .testTag("terrain_material_picker_search"),
            )
            InventoryPickerFetchErrorBanner(
                fetchState = fetchState,
                testTag = "terrain_material_picker_error_banner",
            )
            when {
                currentLoadingFolder && filtered.isEmpty() -> {
                    LinkpointLoadingState(
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("terrain_material_picker_loading"),
                        layout = LinkpointLoadingLayout.Block,
                        label = viewerStringResource("world_build_studio_picker_loading", "Loading folder contents…"),
                        boundedAnimation = true,
                    )
                }

                filtered.isEmpty() && currentFetchError == null -> {
                    Text(
                        text = viewerStringResource("settings_estate_admin_terrain_material_picker_empty", "No PBR materials found in inventory."),
                        style = MaterialTheme.typography.bodySmall,
                        color = contentCs.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = LocalLinkpointLook.current.densityTokens.cardPadding),
                    )
                }

                filtered.isNotEmpty() -> {
                    if (currentLoadingFolder) {
                        LinkpointLoadingState(
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("terrain_material_picker_loading"),
                            layout = LinkpointLoadingLayout.Inline,
                            label = viewerStringResource("world_build_studio_picker_loading", "Loading folder contents…"),
                            boundedAnimation = true,
                        )
                    }
                    LazyColumn(
                        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.compactCardStackSpacing),
                        modifier = Modifier
                            .fillMaxWidth()
                            .adaptiveDialogListHeight(columnScope = this, unifiedScrollMaxHeight = 280.dp),
                    ) {
                        items(filtered, key = { it.item.id }) { entry ->
                            val itemLook = LocalLinkpointLook.current
                            ThemedCard(
                                onClick = { onSelectMaterial(entry.assetId) },
                                contentPadding = PaddingValues(
                                    horizontal = resolveThemedCardHorizontalPadding(
                                        look = itemLook,
                                        defaultHorizontal = itemLook.densityTokens.cardPadding,
                                    ),
                                    vertical = itemLook.densityTokens.rowVerticalPadding,
                                ),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("terrain_material_picker_item_${entry.item.id}"),
                            ) {
                                Column(verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing)) {
                                    Text(
                                        text = entry.displayName,
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.Medium,
                                        color = contentCs.onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    if (entry.folderName.isNotBlank()) {
                                        Text(
                                            text = entry.folderName,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = contentCs.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun formatTerrainTransferError(context: Context, err: Throwable): String = when (err) {
    is TerrainRawXferException -> err.formatLocalized(context)
    else -> err.toUserFacingError(context = context, logTag = "EstateTerrainTab")
}

private fun queryDisplayName(context: Context, uri: Uri): String? = runCatching {
    context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
        if (cursor.moveToFirst()) {
            val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (idx >= 0) cursor.getString(idx)?.takeIf { it.isNotBlank() } else null
        } else {
            null
        }
    }
}.getOrNull()
