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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.RegionInfo
import app.linkpoint.core.model.TerrainInfo
import app.linkpoint.core.net.Messages
import app.linkpoint.core.scene.TextureTransform
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.ConfirmDestructiveDialog
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedDividerStyle
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.audioClickable
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.viewer.ui.components.worldTextInputFocus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.DecimalFormatSymbols
import java.util.Locale
import java.util.UUID

internal enum class TerrainSurfaceMode {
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

private data class PendingRawUpload(
    val filename: String,
    val bytes: ByteArray,
)

private val TERRAIN_SLOT_LABEL_RES = listOf(
    R.string.settings_estate_admin_terrain_slot_1,
    R.string.settings_estate_admin_terrain_slot_2,
    R.string.settings_estate_admin_terrain_slot_3,
    R.string.settings_estate_admin_terrain_slot_4,
)

private val TERRAIN_CORNER_LABEL_RES = listOf(
    R.string.settings_estate_admin_terrain_corner_sw,
    R.string.settings_estate_admin_terrain_corner_nw,
    R.string.settings_estate_admin_terrain_corner_se,
    R.string.settings_estate_admin_terrain_corner_ne,
)

@Composable
internal fun EstateTerrainTabContent(
    host: ViewerHost,
    isConnected: Boolean,
    canManageEstate: Boolean,
    disconnectedMsg: String,
    onStatus: (String) -> Unit,
) {
    val look = LocalLinkpointLook.current
    val density = look.densityTokens
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val region by host.session.region.collectAsStateWithLifecycle()
    val capabilities by host.session.capabilities.collectAsStateWithLifecycle()

    val canEdit = isConnected && canManageEstate
    val hasModifyRegion = !capabilities["ModifyRegion"].isNullOrBlank()
    val locale = Locale.getDefault()
    val terrain = region?.terrain
    val terrainSyncKey = remember(terrain, locale) { buildTerrainSyncKey(terrain, locale) }

    var surfaceMode by remember(terrain?.hasPbrMaterials) {
        mutableStateOf(
            if (terrain?.hasPbrMaterials == true) TerrainSurfaceMode.PBR else TerrainSurfaceMode.DIFFUSE,
        )
    }
    var selectedSlotIndex by remember { mutableIntStateOf(0) }

    var diffuseIds by remember(terrainSyncKey) {
        mutableStateOf(List(4) { idx -> terrain?.detailTextureIds?.getOrNull(idx) ?: Messages.NULL_UUID })
    }
    var materialIds by remember(terrainSyncKey) {
        mutableStateOf(List(4) { idx -> terrain?.materialIds?.getOrNull(idx) })
    }
    var uvDrafts by remember(terrainSyncKey) {
        mutableStateOf(
            List(4) { idx ->
                val xf = terrain?.materialTransforms?.getOrNull(idx) ?: TextureTransform()
                terrainUvDraftFromTransform(xf, locale)
            },
        )
    }
    var startHeightsText by remember(terrainSyncKey) {
        mutableStateOf(
            List(4) { idx ->
                val v = terrain?.startHeights?.getOrNull(idx) ?: 10f
                LocaleFormatters.formatTrimmedDecimal(v.toDouble(), maxDecimals = 2, locale = locale)
            },
        )
    }
    var heightRangesText by remember(terrainSyncKey) {
        mutableStateOf(
            List(4) { idx ->
                val v = terrain?.heightRanges?.getOrNull(idx) ?: 40f
                LocaleFormatters.formatTrimmedDecimal(v.toDouble(), maxDecimals = 2, locale = locale)
            },
        )
    }

    val limitsSyncKey = remember(region?.waterHeight, region?.terrainRaiseLimit, region?.terrainLowerLimit, locale) {
        Triple(region?.waterHeight, region?.terrainRaiseLimit, region?.terrainLowerLimit) to locale
    }
    var waterHeightText by remember(limitsSyncKey) {
        mutableStateOf(
            LocaleFormatters.formatTrimmedDecimal((region?.waterHeight ?: 20f).toDouble(), maxDecimals = 2, locale = locale),
        )
    }
    var raiseLimitText by remember(limitsSyncKey) {
        mutableStateOf(
            LocaleFormatters.formatTrimmedDecimal((region?.terrainRaiseLimit ?: 4f).toDouble(), maxDecimals = 2, locale = locale),
        )
    }
    var lowerLimitText by remember(limitsSyncKey) {
        mutableStateOf(
            LocaleFormatters.formatTrimmedDecimal((region?.terrainLowerLimit ?: -4f).toDouble(), maxDecimals = 2, locale = locale),
        )
    }

    var pickingDiffuseSlot by remember { mutableStateOf<Int?>(null) }
    var pickingMaterialSlot by remember { mutableStateOf<Int?>(null) }
    var confirmBake by remember { mutableStateOf(false) }
    var pendingRawUpload by remember { mutableStateOf<PendingRawUpload?>(null) }
    var rawTransferStatus by remember { mutableStateOf<String?>(null) }
    var rawTransferBusy by remember { mutableStateOf(false) }

    val downloadRawLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/octet-stream"),
    ) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        if (!isConnected) {
            onStatus(disconnectedMsg)
            return@rememberLauncherForActivityResult
        }
        val _ = scope.launch {
            rawTransferBusy = true
            rawTransferStatus = context.getString(R.string.settings_estate_admin_terrain_downloading_raw, 0)
            try {
                val suggestedName = defaultRawFilenameForRegion(region)
                val bytes = host.session.downloadTerrainRaw(suggestedName) { received, total ->
                    val pct = if (total != null && total > 0) {
                        ((received.toLong() * 100L) / total.toLong()).toInt().coerceIn(0, 100)
                    } else {
                        0
                    }
                    rawTransferStatus = context.getString(R.string.settings_estate_admin_terrain_downloading_raw, pct)
                }
                withContext(Dispatchers.IO) {
                    context.contentResolver.openOutputStream(uri)?.use { out ->
                        out.write(bytes)
                        out.flush()
                    } ?: error("Unable to open destination file")
                }
                onStatus(context.getString(R.string.settings_estate_admin_terrain_status_downloaded))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val msg = e.message?.takeIf { it.isNotBlank() } ?: e::class.java.simpleName
                onStatus(context.getString(R.string.settings_estate_admin_terrain_raw_transfer_failed, msg))
            } finally {
                rawTransferBusy = false
                rawTransferStatus = null
            }
        }
    }

    val uploadRawLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        val _ = scope.launch {
            try {
                val (displayName, bytes) = withContext(Dispatchers.IO) {
                    val name = queryDocumentDisplayName(context, uri) ?: defaultRawFilenameForRegion(region)
                    val data = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                        ?: error("Unable to open selected file")
                    name to data
                }
                if (bytes.size != ViewerSession.TERRAIN_RAW_SIZE_BYTES) {
                    onStatus(
                        context.getString(
                            R.string.settings_estate_admin_terrain_raw_invalid_size,
                            bytes.size,
                            ViewerSession.TERRAIN_RAW_SIZE_BYTES,
                        ),
                    )
                } else {
                    pendingRawUpload = PendingRawUpload(filename = displayName, bytes = bytes)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val msg = e.message?.takeIf { it.isNotBlank() } ?: e::class.java.simpleName
                onStatus(context.getString(R.string.settings_estate_admin_terrain_raw_transfer_failed, msg))
            }
        }
    }

    Column(
        verticalArrangement = Arrangement.spacedBy(density.sectionSpacing),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("estate_terrain_tab_content"),
    ) {
        GroundSurfacesCard(
            host = host,
            surfaceMode = surfaceMode,
            onSurfaceModeChange = { surfaceMode = it },
            selectedSlotIndex = selectedSlotIndex,
            onSelectSlot = { selectedSlotIndex = it },
            diffuseIds = diffuseIds,
            materialIds = materialIds,
            uvDrafts = uvDrafts,
            onUpdateUvDraft = { idx, updated ->
                uvDrafts = uvDrafts.mapIndexed { i, cur -> if (i == idx) updated else cur }
            },
            canEdit = canEdit,
            hasModifyRegion = hasModifyRegion,
            onEditSlot = { idx ->
                selectedSlotIndex = idx
                if (surfaceMode == TerrainSurfaceMode.DIFFUSE) {
                    pickingDiffuseSlot = idx
                } else if (hasModifyRegion) {
                    pickingMaterialSlot = idx
                }
            },
        )

        ElevationRangesCard(
            host = host,
            startHeightsText = startHeightsText,
            heightRangesText = heightRangesText,
            canEdit = canEdit,
            onStartChange = { idx, value ->
                startHeightsText = startHeightsText.mapIndexed { i, cur ->
                    if (i == idx) filterTerrainDecimalInput(value, allowNegative = false) else cur
                }
            },
            onRangeChange = { idx, value ->
                heightRangesText = heightRangesText.mapIndexed { i, cur ->
                    if (i == idx) filterTerrainDecimalInput(value, allowNegative = false) else cur
                }
            },
        )

        WaterAndLimitsCard(
            host = host,
            waterHeightText = waterHeightText,
            raiseLimitText = raiseLimitText,
            lowerLimitText = lowerLimitText,
            canEdit = canEdit,
            onWaterHeightChange = { waterHeightText = filterTerrainDecimalInput(it, allowNegative = false) },
            onRaiseLimitChange = { raiseLimitText = filterTerrainDecimalInput(it, allowNegative = true) },
            onLowerLimitChange = { lowerLimitText = filterTerrainDecimalInput(it, allowNegative = true) },
            onApply = {
                val parsedStarts = FloatArray(4) { idx ->
                    (LocaleFormatters.parseDecimalFloat(startHeightsText[idx]) ?: 10f).coerceAtLeast(0f)
                }
                val parsedRanges = FloatArray(4) { idx ->
                    (LocaleFormatters.parseDecimalFloat(heightRangesText[idx]) ?: 40f).coerceAtLeast(0f)
                }
                val water = (LocaleFormatters.parseDecimalFloat(waterHeightText) ?: 20f)
                    .coerceIn(ViewerSession.TERRAIN_WATER_HEIGHT_MIN, ViewerSession.TERRAIN_WATER_HEIGHT_MAX)
                val raise = (LocaleFormatters.parseDecimalFloat(raiseLimitText) ?: 4f)
                    .coerceIn(ViewerSession.TERRAIN_LIMIT_MIN, ViewerSession.TERRAIN_LIMIT_MAX)
                val lower = (LocaleFormatters.parseDecimalFloat(lowerLimitText) ?: -4f)
                    .coerceIn(ViewerSession.TERRAIN_LIMIT_MIN, ViewerSession.TERRAIN_LIMIT_MAX)

                val _ = scope.launch {
                    if (!isConnected) {
                        onStatus(disconnectedMsg)
                        return@launch
                    }
                    try {
                        if (surfaceMode == TerrainSurfaceMode.PBR && hasModifyRegion) {
                            val transforms = uvDrafts.map(::terrainUvDraftToTransform)
                            val pbrOk = host.session.setTerrainPbrMaterials(materialIds, transforms)
                            host.session.setTerrainElevationRanges(parsedStarts, parsedRanges)
                            host.session.commitTerrainTextures()
                            host.session.setRegionTerrain(water, raise, lower)
                            onStatus(
                                context.getString(
                                    if (pbrOk) {
                                        R.string.settings_estate_admin_terrain_status_applied
                                    } else {
                                        R.string.settings_estate_admin_terrain_status_pbr_failed
                                    },
                                ),
                            )
                        } else {
                            host.session.setTerrainDetailTextures(diffuseIds)
                            host.session.setTerrainElevationRanges(parsedStarts, parsedRanges)
                            host.session.commitTerrainTextures()
                            host.session.setRegionTerrain(water, raise, lower)
                            onStatus(context.getString(R.string.settings_estate_admin_terrain_status_applied))
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        val msg = e.message?.takeIf { it.isNotBlank() } ?: e::class.java.simpleName
                        onStatus(context.getString(R.string.settings_estate_admin_terrain_raw_transfer_failed, msg))
                    }
                }
            },
        )

        TerrainOperationsCard(
            canEdit = canEdit,
            rawTransferBusy = rawTransferBusy,
            rawTransferStatus = rawTransferStatus,
            onBakeClick = { confirmBake = true },
            onDownloadRawClick = {
                downloadRawLauncher.launch(defaultRawFilenameForRegion(region))
            },
            onUploadRawClick = {
                uploadRawLauncher.launch(arrayOf("application/octet-stream", "*/*"))
            },
        )
    }

    pickingDiffuseSlot?.let { slotIdx ->
        val slotName = stringResource(TERRAIN_SLOT_LABEL_RES[slotIdx])
        InventoryTexturePickerDialog(
            host = host,
            slot = ProfilePortraitSlot.SECOND_LIFE,
            titleOverride = stringResource(R.string.settings_estate_admin_terrain_pick_texture_title, slotName),
            onSelectTexture = { chosen ->
                diffuseIds = diffuseIds.mapIndexed { idx, cur ->
                    if (idx == slotIdx) chosen ?: Messages.NULL_UUID else cur
                }
                pickingDiffuseSlot = null
            },
            onDismiss = { pickingDiffuseSlot = null },
        )
    }

    pickingMaterialSlot?.let { slotIdx ->
        val slotName = stringResource(TERRAIN_SLOT_LABEL_RES[slotIdx])
        InventoryAssetPickerSheet(
            host = host,
            assetType = InventoryActionLogic.ASSET_MATERIAL,
            title = stringResource(R.string.settings_estate_admin_terrain_pick_material_title, slotName),
            onSelect = { assetId, _ ->
                materialIds = materialIds.mapIndexed { idx, cur ->
                    if (idx == slotIdx) assetId else cur
                }
                pickingMaterialSlot = null
            },
            onDismiss = { pickingMaterialSlot = null },
        )
    }

    if (confirmBake) {
        ConfirmDestructiveDialog(
            title = stringResource(R.string.settings_estate_admin_terrain_bake_confirm_title),
            message = stringResource(R.string.settings_estate_admin_terrain_bake_confirm_message),
            confirmLabel = stringResource(R.string.settings_estate_admin_terrain_bake_confirm_action),
            confirmTestTag = "estate_terrain_bake_confirm_btn",
            dismissTestTag = "estate_terrain_bake_dismiss_btn",
            onDismiss = { confirmBake = false },
            onConfirm = {
                confirmBake = false
                if (runConnectedSessionAction(host.session, disconnectedMsg, onStatus) {
                        host.session.bakeTerrain()
                    }
                ) {
                    onStatus(context.getString(R.string.settings_estate_admin_terrain_status_baked))
                }
            },
        )
    }

    pendingRawUpload?.let { upload ->
        ConfirmDestructiveDialog(
            title = stringResource(R.string.settings_estate_admin_terrain_upload_confirm_title),
            message = stringResource(R.string.settings_estate_admin_terrain_upload_confirm_message, upload.filename),
            confirmLabel = stringResource(R.string.settings_estate_admin_terrain_upload_confirm_action),
            confirmTestTag = "estate_terrain_upload_confirm_btn",
            dismissTestTag = "estate_terrain_upload_dismiss_btn",
            onDismiss = { pendingRawUpload = null },
            onConfirm = {
                pendingRawUpload = null
                val _ = scope.launch {
                    if (!isConnected) {
                        onStatus(disconnectedMsg)
                        return@launch
                    }
                    rawTransferBusy = true
                    rawTransferStatus = context.getString(R.string.settings_estate_admin_terrain_uploading_raw, 0)
                    try {
                        host.session.uploadTerrainRaw(upload.bytes, upload.filename) { sent, total ->
                            val pct = if (total > 0) {
                                ((sent.toLong() * 100L) / total.toLong()).toInt().coerceIn(0, 100)
                            } else {
                                0
                            }
                            rawTransferStatus = context.getString(R.string.settings_estate_admin_terrain_uploading_raw, pct)
                        }
                        onStatus(context.getString(R.string.settings_estate_admin_terrain_status_uploaded))
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        val msg = e.message?.takeIf { it.isNotBlank() } ?: e::class.java.simpleName
                        onStatus(context.getString(R.string.settings_estate_admin_terrain_raw_transfer_failed, msg))
                    } finally {
                        rawTransferBusy = false
                        rawTransferStatus = null
                    }
                }
            },
        )
    }
}

@Composable
private fun GroundSurfacesCard(
    host: ViewerHost,
    surfaceMode: TerrainSurfaceMode,
    onSurfaceModeChange: (TerrainSurfaceMode) -> Unit,
    selectedSlotIndex: Int,
    onSelectSlot: (Int) -> Unit,
    diffuseIds: List<UUID>,
    materialIds: List<UUID?>,
    uvDrafts: List<TerrainUvDraft>,
    onUpdateUvDraft: (Int, TerrainUvDraft) -> Unit,
    canEdit: Boolean,
    hasModifyRegion: Boolean,
    onEditSlot: (Int) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val density = LocalLinkpointLook.current.densityTokens
    val pbrEditable = canEdit && hasModifyRegion

    ThemedCard(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("estate_terrain_ground_surfaces_card"),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(density.listSpacing)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = stringResource(R.string.settings_estate_admin_terrain_ground_surfaces),
                    style = MaterialTheme.typography.titleMedium,
                    color = cs.onSurface,
                )
                Text(
                    text = stringResource(R.string.settings_estate_admin_terrain_slots_count),
                    style = MaterialTheme.typography.labelSmall,
                    color = cs.onSurfaceVariant,
                )
            }

            TerrainSurfaceModeToggle(
                mode = surfaceMode,
                onSelectMode = onSurfaceModeChange,
            )

            if (surfaceMode == TerrainSurfaceMode.PBR && !hasModifyRegion) {
                ThemedSurface(
                    role = ThemedSurfaceRole.BADGE,
                    containerColor = cs.surfaceContainerHigh,
                    borderColor = cs.outlineVariant,
                    contentPadding = PaddingValues(density.cardPadding),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("estate_terrain_pbr_unavailable_notice"),
                ) {
                    Text(
                        text = stringResource(R.string.settings_estate_admin_terrain_pbr_unavailable),
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onSurfaceVariant,
                    )
                }
            }

            // 2x2 Terrain Swatch Grid
            Column(verticalArrangement = Arrangement.spacedBy(density.listSpacing)) {
                for (rowIdx in 0..1) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        for (colIdx in 0..1) {
                            val slotIdx = rowIdx * 2 + colIdx
                            TerrainSwatchTile(
                                host = host,
                                slotIdx = slotIdx,
                                label = stringResource(TERRAIN_SLOT_LABEL_RES[slotIdx]),
                                surfaceMode = surfaceMode,
                                diffuseTextureId = diffuseIds[slotIdx],
                                materialId = materialIds[slotIdx],
                                selected = selectedSlotIndex == slotIdx,
                                canEdit = if (surfaceMode == TerrainSurfaceMode.PBR) pbrEditable else canEdit,
                                onSelect = { onSelectSlot(slotIdx) },
                                onEdit = { onEditSlot(slotIdx) },
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }
            }

            if (surfaceMode == TerrainSurfaceMode.PBR) {
                ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
                UvTransformEditorRow(
                    host = host,
                    slotLabel = stringResource(TERRAIN_SLOT_LABEL_RES[selectedSlotIndex]),
                    draft = uvDrafts[selectedSlotIndex],
                    enabled = pbrEditable,
                    onDraftChange = { updated -> onUpdateUvDraft(selectedSlotIndex, updated) },
                )
            }
        }
    }
}

@Composable
private fun TerrainSurfaceModeToggle(
    mode: TerrainSurfaceMode,
    onSelectMode: (TerrainSurfaceMode) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val density = LocalLinkpointLook.current.densityTokens

    ThemedSurface(
        role = ThemedSurfaceRole.BADGE,
        containerColor = cs.surfaceContainerLow,
        borderColor = cs.outlineVariant,
        contentPadding = PaddingValues(4.dp),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("estate_terrain_mode_toggle"),
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            val options = listOf(
                Triple(
                    TerrainSurfaceMode.DIFFUSE,
                    R.string.settings_estate_admin_terrain_mode_diffuse,
                    "estate_terrain_mode_diffuse",
                ),
                Triple(
                    TerrainSurfaceMode.PBR,
                    R.string.settings_estate_admin_terrain_mode_pbr,
                    "estate_terrain_mode_pbr",
                ),
            )
            for ((option, labelRes, tag) in options) {
                val isSelected = mode == option
                ThemedSurface(
                    role = ThemedSurfaceRole.BADGE,
                    containerColor = if (isSelected) cs.surfaceContainerHigh else cs.surfaceContainerLow,
                    borderColor = if (isSelected) cs.primary else cs.surfaceContainerLow,
                    useDefaultBorder = isSelected,
                    modifier = Modifier
                        .weight(1f)
                        .defaultMinSize(minHeight = density.minTouchTarget)
                        .semantics { selected = isSelected }
                        .audioClickable(
                            role = Role.RadioButton,
                            onClick = { onSelectMode(option) },
                        )
                        .testTag(tag),
                ) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = density.minTouchTarget)
                            .padding(horizontal = 8.dp),
                    ) {
                        Text(
                            text = stringResource(labelRes),
                            style = MaterialTheme.typography.labelMedium,
                            color = if (isSelected) cs.primary else cs.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun TerrainSwatchTile(
    host: ViewerHost,
    slotIdx: Int,
    label: String,
    surfaceMode: TerrainSurfaceMode,
    diffuseTextureId: UUID,
    materialId: UUID?,
    selected: Boolean,
    canEdit: Boolean,
    onSelect: () -> Unit,
    onEdit: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val editCd = stringResource(R.string.settings_estate_admin_terrain_slot_edit_cd, label)

    ThemedSurface(
        role = ThemedSurfaceRole.TILE,
        containerColor = cs.surfaceContainerLow,
        borderColor = if (selected) cs.primary else cs.outlineVariant,
        modifier = modifier
            .aspectRatio(1f)
            .semantics { this.selected = selected }
            .audioClickable(
                role = Role.Button,
                onClick = {
                    onSelect()
                    if (surfaceMode == TerrainSurfaceMode.DIFFUSE && canEdit) {
                        onEdit()
                    }
                },
            )
            .testTag("estate_terrain_slot_$slotIdx"),
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            if (surfaceMode == TerrainSurfaceMode.DIFFUSE) {
                ProfileTexturePreview(
                    host = host,
                    textureId = diffuseTextureId,
                    contentDescription = label,
                    previewSize = 140.dp,
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .fillMaxSize()
                        .background(cs.surfaceContainerHighest),
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                        modifier = Modifier.padding(8.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Layers,
                            contentDescription = null,
                            tint = if (materialId != null && materialId != Messages.NULL_UUID) {
                                cs.primary
                            } else {
                                cs.onSurfaceVariant
                            },
                            modifier = Modifier.size(28.dp),
                        )
                        val shortId = materialId
                            ?.takeUnless { it == Messages.NULL_UUID }
                            ?.toString()
                            ?.take(8)
                            ?: "—"
                        Text(
                            text = shortId,
                            style = MaterialTheme.typography.labelSmall,
                            color = cs.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }

            ThemedIconButton(
                onClick = onEdit,
                enabled = canEdit,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .size(48.dp)
                    .testTag("estate_terrain_slot_edit_$slotIdx"),
            ) {
                Icon(
                    imageVector = Icons.Filled.Edit,
                    contentDescription = editCd,
                    tint = if (selected) cs.primary else cs.onSurface,
                )
            }

            Box(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .fillMaxWidth()
                    .background(cs.surfaceContainerLowest.copy(alpha = 0.85f))
                    .padding(horizontal = 10.dp, vertical = 6.dp),
            ) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelMedium,
                    color = if (selected) cs.primary else cs.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun UvTransformEditorRow(
    host: ViewerHost,
    slotLabel: String,
    draft: TerrainUvDraft,
    enabled: Boolean,
    onDraftChange: (TerrainUvDraft) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val density = LocalLinkpointLook.current.densityTokens

    Column(verticalArrangement = Arrangement.spacedBy(density.listSpacing)) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(
                text = stringResource(R.string.settings_estate_admin_terrain_uv_transform),
                style = MaterialTheme.typography.labelMedium,
                color = cs.onSurfaceVariant,
            )
            Text(
                text = slotLabel,
                style = MaterialTheme.typography.labelSmall,
                color = cs.primary,
                modifier = Modifier.testTag("estate_terrain_uv_slot_label"),
            )
        }
        Row(
            horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
            modifier = Modifier.fillMaxWidth(),
        ) {
            ThemedTextField(
                value = draft.scaleU,
                onValueChange = {
                    onDraftChange(draft.copy(scaleU = filterTerrainDecimalInput(it, allowNegative = false)))
                },
                label = { Text(stringResource(R.string.settings_estate_admin_terrain_uv_scale_u)) },
                singleLine = true,
                enabled = enabled,
                modifier = Modifier
                    .weight(1f)
                    .worldTextInputFocus(host.worldInput)
                    .testTag("estate_terrain_uv_scale_u"),
            )
            ThemedTextField(
                value = draft.scaleV,
                onValueChange = {
                    onDraftChange(draft.copy(scaleV = filterTerrainDecimalInput(it, allowNegative = false)))
                },
                label = { Text(stringResource(R.string.settings_estate_admin_terrain_uv_scale_v)) },
                singleLine = true,
                enabled = enabled,
                modifier = Modifier
                    .weight(1f)
                    .worldTextInputFocus(host.worldInput)
                    .testTag("estate_terrain_uv_scale_v"),
            )
        }
        Row(
            horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
            modifier = Modifier.fillMaxWidth(),
        ) {
            ThemedTextField(
                value = draft.offsetU,
                onValueChange = {
                    onDraftChange(draft.copy(offsetU = filterTerrainDecimalInput(it, allowNegative = true)))
                },
                label = { Text(stringResource(R.string.settings_estate_admin_terrain_uv_offset_u)) },
                singleLine = true,
                enabled = enabled,
                modifier = Modifier
                    .weight(1f)
                    .worldTextInputFocus(host.worldInput)
                    .testTag("estate_terrain_uv_offset_u"),
            )
            ThemedTextField(
                value = draft.offsetV,
                onValueChange = {
                    onDraftChange(draft.copy(offsetV = filterTerrainDecimalInput(it, allowNegative = true)))
                },
                label = { Text(stringResource(R.string.settings_estate_admin_terrain_uv_offset_v)) },
                singleLine = true,
                enabled = enabled,
                modifier = Modifier
                    .weight(1f)
                    .worldTextInputFocus(host.worldInput)
                    .testTag("estate_terrain_uv_offset_v"),
            )
            ThemedTextField(
                value = draft.rotationDeg,
                onValueChange = {
                    onDraftChange(draft.copy(rotationDeg = filterTerrainDecimalInput(it, allowNegative = true)))
                },
                label = { Text(stringResource(R.string.settings_estate_admin_terrain_uv_rot)) },
                singleLine = true,
                enabled = enabled,
                modifier = Modifier
                    .weight(1f)
                    .worldTextInputFocus(host.worldInput)
                    .testTag("estate_terrain_uv_rot"),
            )
        }
    }
}

@Composable
private fun ElevationRangesCard(
    host: ViewerHost,
    startHeightsText: List<String>,
    heightRangesText: List<String>,
    canEdit: Boolean,
    onStartChange: (Int, String) -> Unit,
    onRangeChange: (Int, String) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val density = LocalLinkpointLook.current.densityTokens

    ThemedCard(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("estate_terrain_elevation_card"),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(density.listSpacing)) {
            Text(
                text = stringResource(R.string.settings_estate_admin_terrain_elevation_ranges),
                style = MaterialTheme.typography.titleMedium,
                color = cs.onSurface,
            )
            for (rowIdx in 0..1) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    for (colIdx in 0..1) {
                        val cornerIdx = rowIdx * 2 + colIdx
                        val cornerLabel = stringResource(TERRAIN_CORNER_LABEL_RES[cornerIdx])
                        ThemedSurface(
                            role = ThemedSurfaceRole.TILE,
                            containerColor = cs.surfaceContainerLow,
                            borderColor = cs.outlineVariant,
                            contentPadding = PaddingValues(density.cardPadding),
                            modifier = Modifier.weight(1f),
                        ) {
                            Column(verticalArrangement = Arrangement.spacedBy(density.listSpacing)) {
                                Text(
                                    text = cornerLabel,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = cs.onSurface,
                                )
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    ThemedTextField(
                                        value = startHeightsText[cornerIdx],
                                        onValueChange = { onStartChange(cornerIdx, it) },
                                        label = { Text(stringResource(R.string.settings_estate_admin_terrain_start_m)) },
                                        singleLine = true,
                                        enabled = canEdit,
                                        modifier = Modifier
                                            .weight(1f)
                                            .worldTextInputFocus(host.worldInput)
                                            .testTag("estate_terrain_corner_${cornerIdx}_start"),
                                    )
                                    ThemedTextField(
                                        value = heightRangesText[cornerIdx],
                                        onValueChange = { onRangeChange(cornerIdx, it) },
                                        label = { Text(stringResource(R.string.settings_estate_admin_terrain_range_m)) },
                                        singleLine = true,
                                        enabled = canEdit,
                                        modifier = Modifier
                                            .weight(1f)
                                            .worldTextInputFocus(host.worldInput)
                                            .testTag("estate_terrain_corner_${cornerIdx}_range"),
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
private fun WaterAndLimitsCard(
    host: ViewerHost,
    waterHeightText: String,
    raiseLimitText: String,
    lowerLimitText: String,
    canEdit: Boolean,
    onWaterHeightChange: (String) -> Unit,
    onRaiseLimitChange: (String) -> Unit,
    onLowerLimitChange: (String) -> Unit,
    onApply: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val density = LocalLinkpointLook.current.densityTokens

    ThemedCard(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("estate_terrain_water_limits_card"),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(density.listSpacing)) {
            Text(
                text = stringResource(R.string.settings_estate_admin_terrain_water_limits),
                style = MaterialTheme.typography.titleMedium,
                color = cs.onSurface,
            )
            Row(
                horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
                modifier = Modifier.fillMaxWidth(),
            ) {
                ThemedTextField(
                    value = waterHeightText,
                    onValueChange = onWaterHeightChange,
                    label = { Text(stringResource(R.string.settings_estate_admin_terrain_water_height)) },
                    singleLine = true,
                    enabled = canEdit,
                    modifier = Modifier
                        .weight(1f)
                        .worldTextInputFocus(host.worldInput)
                        .testTag("estate_terrain_water_height"),
                )
                ThemedTextField(
                    value = raiseLimitText,
                    onValueChange = onRaiseLimitChange,
                    label = { Text(stringResource(R.string.settings_estate_admin_terrain_raise_limit)) },
                    singleLine = true,
                    enabled = canEdit,
                    modifier = Modifier
                        .weight(1f)
                        .worldTextInputFocus(host.worldInput)
                        .testTag("estate_terrain_raise_limit"),
                )
                ThemedTextField(
                    value = lowerLimitText,
                    onValueChange = onLowerLimitChange,
                    label = { Text(stringResource(R.string.settings_estate_admin_terrain_lower_limit)) },
                    singleLine = true,
                    enabled = canEdit,
                    modifier = Modifier
                        .weight(1f)
                        .worldTextInputFocus(host.worldInput)
                        .testTag("estate_terrain_lower_limit"),
                )
            }
            ThemedButton(
                onClick = onApply,
                enabled = canEdit,
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = density.minTouchTarget)
                    .testTag("estate_terrain_apply_btn"),
            ) {
                Text(stringResource(R.string.settings_estate_admin_terrain_apply))
            }
        }
    }
}

@Composable
private fun TerrainOperationsCard(
    canEdit: Boolean,
    rawTransferBusy: Boolean,
    rawTransferStatus: String?,
    onBakeClick: () -> Unit,
    onDownloadRawClick: () -> Unit,
    onUploadRawClick: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val density = LocalLinkpointLook.current.densityTokens

    ThemedCard(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("estate_terrain_operations_card"),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(density.listSpacing)) {
            Text(
                text = stringResource(R.string.settings_estate_admin_terrain_operations),
                style = MaterialTheme.typography.titleMedium,
                color = cs.onSurface,
            )
            ThemedButton(
                onClick = onBakeClick,
                enabled = canEdit && !rawTransferBusy,
                variant = ThemedButtonVariant.OUTLINED,
                colors = ButtonDefaults.outlinedButtonColors(contentColor = cs.tertiary),
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = density.minTouchTarget)
                    .testTag("estate_terrain_bake_btn"),
            ) {
                Text(stringResource(R.string.settings_estate_admin_terrain_bake))
            }
            Row(
                horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
                modifier = Modifier.fillMaxWidth(),
            ) {
                ThemedButton(
                    onClick = onDownloadRawClick,
                    enabled = canEdit && !rawTransferBusy,
                    variant = ThemedButtonVariant.OUTLINED,
                    modifier = Modifier
                        .weight(1f)
                        .defaultMinSize(minHeight = density.minTouchTarget)
                        .testTag("estate_terrain_download_raw_btn"),
                ) {
                    Text(
                        text = stringResource(R.string.settings_estate_admin_terrain_download_raw),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                ThemedButton(
                    onClick = onUploadRawClick,
                    enabled = canEdit && !rawTransferBusy,
                    variant = ThemedButtonVariant.OUTLINED,
                    modifier = Modifier
                        .weight(1f)
                        .defaultMinSize(minHeight = density.minTouchTarget)
                        .testTag("estate_terrain_upload_raw_btn"),
                ) {
                    Text(
                        text = stringResource(R.string.settings_estate_admin_terrain_upload_raw),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (rawTransferStatus != null) {
                Text(
                    text = rawTransferStatus,
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.primary,
                    modifier = Modifier
                        .linkpointPoliteStatus()
                        .testTag("estate_terrain_raw_progress"),
                )
            }
        }
    }
}

private fun buildTerrainSyncKey(terrain: TerrainInfo?, locale: Locale): String {
    if (terrain == null) return "none:${locale.toLanguageTag()}"
    return buildString {
        append(terrain.detailTextureIds.joinToString(","))
        append('|')
        append(terrain.startHeights.joinToString(","))
        append('|')
        append(terrain.heightRanges.joinToString(","))
        append('|')
        append(terrain.materialIds.joinToString(","))
        append('|')
        append(terrain.materialTransforms.joinToString(","))
        append('|')
        append(locale.toLanguageTag())
    }
}

private fun terrainUvDraftFromTransform(
    transform: TextureTransform,
    locale: Locale,
): TerrainUvDraft = TerrainUvDraft(
    scaleU = LocaleFormatters.formatTrimmedDecimal(transform.scaleU.toDouble(), maxDecimals = 2, locale = locale),
    scaleV = LocaleFormatters.formatTrimmedDecimal(transform.scaleV.toDouble(), maxDecimals = 2, locale = locale),
    offsetU = LocaleFormatters.formatTrimmedDecimal(transform.offsetU.toDouble(), maxDecimals = 2, locale = locale),
    offsetV = LocaleFormatters.formatTrimmedDecimal(transform.offsetV.toDouble(), maxDecimals = 2, locale = locale),
    rotationDeg = LocaleFormatters.formatTrimmedDecimal(
        Math.toDegrees(transform.rotation.toDouble()),
        maxDecimals = 1,
        locale = locale,
    ),
)

private fun terrainUvDraftToTransform(draft: TerrainUvDraft): TextureTransform {
    val scaleU = (LocaleFormatters.parseDecimalFloat(draft.scaleU) ?: 1f).takeIf { it != 0f } ?: 1f
    val scaleV = (LocaleFormatters.parseDecimalFloat(draft.scaleV) ?: 1f).takeIf { it != 0f } ?: 1f
    val offsetU = LocaleFormatters.parseDecimalFloat(draft.offsetU) ?: 0f
    val offsetV = LocaleFormatters.parseDecimalFloat(draft.offsetV) ?: 0f
    val rotDeg = LocaleFormatters.parseDecimalFloat(draft.rotationDeg) ?: 0f
    return TextureTransform(
        offsetU = offsetU,
        offsetV = offsetV,
        scaleU = scaleU,
        scaleV = scaleV,
        rotation = Math.toRadians(rotDeg.toDouble()).toFloat(),
    )
}

internal fun filterTerrainDecimalInput(
    raw: String,
    allowNegative: Boolean,
    locale: Locale = Locale.getDefault(),
): String {
    val localeDecimalSeparator = DecimalFormatSymbols.getInstance(locale).decimalSeparator
    var seenSeparator = false
    var seenSign = false
    return buildString(raw.length.coerceAtMost(9)) {
        for (ch in raw) {
            if (length >= 9) break
            if (LocaleFormatters.isDirectionalMark(ch)) continue
            when {
                Character.digit(ch, 10) >= 0 -> append(ch)

                allowNegative && ch == '-' && !seenSign && isEmpty() -> {
                    seenSign = true
                    append(ch)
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

private fun defaultRawFilenameForRegion(region: RegionInfo?): String {
    val cleanRegion = region?.name
        ?.trim()
        ?.replace(Regex("[^A-Za-z0-9._-]"), "_")
        ?.takeIf { it.isNotBlank() }
        ?: "region"
    return "${cleanRegion}_terrain.raw"
}

private fun queryDocumentDisplayName(context: Context, uri: Uri): String? = try {
    context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
        if (cursor.moveToFirst()) {
            val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (idx >= 0) cursor.getString(idx) else null
        } else {
            null
        }
    }
} catch (_: Exception) {
    null
}
