package app.linkpoint.viewer.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.net.Messages
import app.linkpoint.core.scene.AlphaMode
import app.linkpoint.core.scene.BLANK_MATERIAL_ASSET_ID
import app.linkpoint.core.scene.GltfMaterial
import app.linkpoint.core.scene.TextureSlot
import app.linkpoint.core.scene.TextureTransform
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.hudOverlaySurface
import app.linkpoint.viewer.ui.components.ADAPTIVE_DIALOG_STUDIO_DESKTOP_MAX_WIDTH_DP
import app.linkpoint.viewer.ui.components.ADAPTIVE_DIALOG_STUDIO_TABLET_MAX_WIDTH_DP
import app.linkpoint.viewer.ui.components.ADAPTIVE_SHEET_TABLET_MIN_WIDTH_DP
import app.linkpoint.viewer.ui.components.AdaptiveTwoColumnGrid
import app.linkpoint.viewer.ui.components.HingeSafeModalFrame
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.SkeletonDetail
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.ThemedLabeledSlider
import app.linkpoint.viewer.ui.components.ThemedModalDialog
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.ViewportBoundedPreviewContainer
import app.linkpoint.viewer.ui.components.audioClickable
import app.linkpoint.viewer.ui.components.centeredModalMaxHeightFor
import app.linkpoint.viewer.ui.components.movableFocusPreserving
import app.linkpoint.viewer.ui.components.rememberMovableFocusController
import app.linkpoint.viewer.ui.components.rememberMovableSlot
import app.linkpoint.viewer.ui.components.resolveTabletModalBounds
import app.linkpoint.viewer.ui.components.worldTextInputFocus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.util.Locale
import java.util.UUID
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.roundToInt

/** Launch mode for the standalone Inventory PBR Material Editor. */
sealed interface MaterialEditMode {
    data class Create(val folderId: UUID) : MaterialEditMode
    data class Edit(val item: InventoryItem) : MaterialEditMode
}

/** Read-only reason surfaced in the standalone Material Editor banner. */
internal enum class MaterialReadOnlyReason {
    OFFLINE,
    CAPABILITY_UNAVAILABLE,
    LIBRARY_ITEM,
    IN_TRASH,
    NO_MODIFY,
}

/** Editable PBR texture slots exposed in the standalone Material Editor. */
internal enum class MaterialEditorTextureSlot(
    val slot: TextureSlot,
    val tagKey: String,
) {
    BASE_COLOR(TextureSlot.BASE_COLOR, "base_color"),
    METALLIC_ROUGHNESS(TextureSlot.METALLIC_ROUGHNESS, "metallic_roughness"),
    NORMAL(TextureSlot.NORMAL, "normal"),
    EMISSIVE(TextureSlot.EMISSIVE, "emissive"),
}

/** Immutable value-comparable snapshot of editable PBR material fields for dirty tracking. */
internal data class MaterialEditorDraft(
    val baseColorR: Float = 1f,
    val baseColorG: Float = 1f,
    val baseColorB: Float = 1f,
    val baseColorA: Float = 1f,
    val metallicFactor: Float = 0f,
    val roughnessFactor: Float = 0.5f,
    val emissiveR: Float = 0f,
    val emissiveG: Float = 0f,
    val emissiveB: Float = 0f,
    val alphaMode: AlphaMode = AlphaMode.OPAQUE,
    val alphaCutoff: Float = 0.5f,
    val doubleSided: Boolean = false,
    val textures: Map<TextureSlot, UUID> = emptyMap(),
    val transforms: Map<TextureSlot, TextureTransform> = emptyMap(),
) {
    val transparencyPercent: Float
        get() = ((1f - baseColorA.coerceIn(0f, 1f)) * 100f).coerceIn(0f, 100f)

    fun withTransparencyPercent(percent: Float): MaterialEditorDraft {
        val alpha = (1f - (percent.coerceIn(0f, 100f) / 100f)).coerceIn(0f, 1f)
        return copy(baseColorA = alpha)
    }

    fun baseColorHex(): String = rgbToHex(baseColorR, baseColorG, baseColorB)

    fun emissiveHex(): String = rgbToHex(emissiveR, emissiveG, emissiveB)

    fun transformFor(slot: TextureSlot): TextureTransform = transforms[slot] ?: TextureTransform()

    fun withTransform(slot: TextureSlot, transform: TextureTransform): MaterialEditorDraft {
        val next = if (transform == TextureTransform()) {
            transforms - slot
        } else {
            transforms + (slot to transform)
        }
        return copy(transforms = next)
    }

    fun withTexture(slot: TextureSlot, assetId: UUID?): MaterialEditorDraft {
        val next = if (assetId == null) textures - slot else textures + (slot to assetId)
        return copy(textures = next)
    }

    /** Merge edited properties back into [base] so untouched glTF extensions are preserved. */
    fun toGltfMaterial(base: GltfMaterial = GltfMaterial()): GltfMaterial {
        val mergedTextures = base.textures.toMutableMap()
        val mergedTransforms = base.transforms.toMutableMap()
        for (entry in MaterialEditorTextureSlot.entries) {
            val slot = entry.slot
            val texId = textures[slot]
            if (texId != null) {
                mergedTextures[slot] = texId
            } else {
                val _ = mergedTextures.remove(slot)
            }
            val xf = transforms[slot]
            if (xf != null && xf != TextureTransform()) {
                mergedTransforms[slot] = xf
            } else {
                val _ = mergedTransforms.remove(slot)
            }
        }
        return base.copy(
            baseColor = floatArrayOf(
                baseColorR.coerceIn(0f, 1f),
                baseColorG.coerceIn(0f, 1f),
                baseColorB.coerceIn(0f, 1f),
                baseColorA.coerceIn(0f, 1f),
            ),
            metallicFactor = metallicFactor.coerceIn(0f, 1f),
            roughnessFactor = roughnessFactor.coerceIn(0f, 1f),
            emissive = floatArrayOf(
                emissiveR.coerceIn(0f, 1f),
                emissiveG.coerceIn(0f, 1f),
                emissiveB.coerceIn(0f, 1f),
            ),
            alphaMode = alphaMode,
            alphaCutoff = alphaCutoff.coerceIn(0f, 1f),
            doubleSided = doubleSided,
            textures = mergedTextures,
            transforms = mergedTransforms,
        )
    }

    companion object {
        fun from(material: GltfMaterial): MaterialEditorDraft {
            val editableSlots = MaterialEditorTextureSlot.entries.map { it.slot }.toSet()
            return MaterialEditorDraft(
                baseColorR = material.baseColor.getOrElse(0) { 1f }.coerceIn(0f, 1f),
                baseColorG = material.baseColor.getOrElse(1) { 1f }.coerceIn(0f, 1f),
                baseColorB = material.baseColor.getOrElse(2) { 1f }.coerceIn(0f, 1f),
                baseColorA = material.baseColor.getOrElse(3) { 1f }.coerceIn(0f, 1f),
                metallicFactor = material.metallicFactor.coerceIn(0f, 1f),
                roughnessFactor = material.roughnessFactor.coerceIn(0f, 1f),
                emissiveR = material.emissive.getOrElse(0) { 0f }.coerceIn(0f, 1f),
                emissiveG = material.emissive.getOrElse(1) { 0f }.coerceIn(0f, 1f),
                emissiveB = material.emissive.getOrElse(2) { 0f }.coerceIn(0f, 1f),
                alphaMode = material.alphaMode,
                alphaCutoff = material.alphaCutoff.coerceIn(0f, 1f),
                doubleSided = material.doubleSided,
                textures = material.textures.filterKeys { it in editableSlots },
                transforms = material.transforms.filterKeys { it in editableSlots }
                    .filterValues { it != TextureTransform() },
            )
        }

        fun defaultForNew(): MaterialEditorDraft = MaterialEditorDraft(
            baseColorR = 0.85f,
            baseColorG = 0.85f,
            baseColorB = 0.85f,
            baseColorA = 1f,
            metallicFactor = 0f,
            roughnessFactor = 0.5f,
        )
    }
}

internal fun resolveMaterialReadOnlyReason(
    mode: MaterialEditMode,
    inv: InventoryState,
    isConnected: Boolean,
    hasUpdateMaterialCap: Boolean,
): MaterialReadOnlyReason? {
    if (!isConnected) return MaterialReadOnlyReason.OFFLINE
    if (!hasUpdateMaterialCap) return MaterialReadOnlyReason.CAPABILITY_UNAVAILABLE
    val item = (mode as? MaterialEditMode.Edit)?.item ?: return null
    val resolved = inv.resolveItem(item)
    return when {
        inv.isLibraryItem(item) || inv.isLibraryItem(resolved) -> MaterialReadOnlyReason.LIBRARY_ITEM
        inv.isItemInTrash(item) || inv.isItemInTrash(resolved) -> MaterialReadOnlyReason.IN_TRASH
        !resolved.canModify -> MaterialReadOnlyReason.NO_MODIFY
        else -> null
    }
}

internal fun resolveSaveAsTargetFolderId(
    mode: MaterialEditMode,
    inv: InventoryState,
): UUID? {
    fun isWritable(folderId: UUID?): Boolean {
        if (folderId == null) return false
        val trashId = inv.trashFolderId()
        return !inv.isLibraryFolder(folderId) &&
            folderId != trashId &&
            !inv.isFolderInTrash(folderId)
    }
    val preferred = when (mode) {
        is MaterialEditMode.Create -> mode.folderId
        is MaterialEditMode.Edit -> inv.resolveItem(mode.item).parentId
    }
    if (isWritable(preferred)) return preferred
    val materialsFolder = inv.personalSystemFolderId(InventoryActionLogic.ASSET_MATERIAL)
    if (isWritable(materialsFolder)) return materialsFolder
    val rootId = inv.rootId
    return if (isWritable(rootId)) rootId else null
}

private fun rgbToHex(r: Float, g: Float, b: Float): String {
    val ri = (r.coerceIn(0f, 1f) * 255f).roundToInt().coerceIn(0, 255)
    val gi = (g.coerceIn(0f, 1f) * 255f).roundToInt().coerceIn(0, 255)
    val bi = (b.coerceIn(0f, 1f) * 255f).roundToInt().coerceIn(0, 255)
    return String.format(Locale.ROOT, "#%02X%02X%02X", ri, gi, bi)
}

private fun parseHexRgb(hex: String): Triple<Float, Float, Float>? {
    val cleaned = hex.trim().removePrefix("#")
    if (cleaned.length != 6) return null
    val rgb = cleaned.toIntOrNull(16) ?: return null
    val r = ((rgb shr 16) and 0xFF) / 255f
    val g = ((rgb shr 8) and 0xFF) / 255f
    val b = (rgb and 0xFF) / 255f
    return Triple(r, g, b)
}

private fun radiansToDegrees(rad: Float): Float = (rad * 180.0 / PI).toFloat()

private fun degreesToRadians(deg: Float): Float = (deg * PI / 180.0).toFloat()

private fun formatUvNumber(
    value: Float,
    locale: Locale,
    decimals: Int = 2,
): String = LocaleFormatters.formatTrimmedDecimal(value.toDouble(), maxDecimals = decimals, locale = locale)

/**
 * Standalone Inventory PBR Material Editor (`AT_MATERIAL = 57`, `IT_MATERIAL = 26`).
 * Loads existing materials via [ViewerHost.materials] (`MaterialFetcher`) and persists edits or
 * copies via `UpdateMaterialAgentInventory`.
 */
@Composable
fun MaterialEditorDialog(
    host: ViewerHost,
    mode: MaterialEditMode,
    onSaved: (savedName: String, isCopy: Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val inv by host.session.inventory.collectAsStateWithLifecycle()
    val connectionState by host.session.state.collectAsStateWithLifecycle()
    val capabilities by host.session.capabilities.collectAsStateWithLifecycle()

    val isConnected = connectionState == ConnectionState.CONNECTED
    val hasUpdateMaterialCap = remember(capabilities) {
        InventoryActionLogic.hasUpdateMaterialCapability(capabilities)
    }
    val readOnlyReason = remember(mode, inv, isConnected, hasUpdateMaterialCap) {
        resolveMaterialReadOnlyReason(mode, inv, isConnected, hasUpdateMaterialCap)
    }
    val saveAsFolderId = remember(mode, inv) {
        resolveSaveAsTargetFolderId(mode, inv)
    }
    val canSaveAs = isConnected && hasUpdateMaterialCap && saveAsFolderId != null

    val defaultNewName = stringResource(R.string.material_editor_default_new_name)
    val initialName = remember(mode, defaultNewName) {
        when (mode) {
            is MaterialEditMode.Create -> defaultNewName
            is MaterialEditMode.Edit -> mode.item.name.ifBlank { defaultNewName }
        }
    }

    var materialName by remember(mode) { mutableStateOf(initialName) }
    var baseMaterial by remember(mode) { mutableStateOf(GltfMaterial()) }
    var baselineDraft by remember(mode) {
        mutableStateOf(
            when (mode) {
                is MaterialEditMode.Create -> MaterialEditorDraft.defaultForNew()
                is MaterialEditMode.Edit -> MaterialEditorDraft()
            },
        )
    }
    var draft by remember(mode) { mutableStateOf(baselineDraft) }
    var loading by remember(mode) { mutableStateOf(mode is MaterialEditMode.Edit) }
    var loadError by remember(mode) { mutableStateOf<String?>(null) }
    var reloadNonce by remember(mode) { mutableIntStateOf(0) }
    var saving by remember(mode) { mutableStateOf(false) }
    var saveError by remember(mode) { mutableStateOf<String?>(null) }
    var pickingTextureSlot by remember { mutableStateOf<MaterialEditorTextureSlot?>(null) }
    var textureDisplayNames by remember(mode) { mutableStateOf<Map<UUID, String>>(emptyMap()) }

    val loadFailedFallback = stringResource(R.string.material_editor_load_failed)
    LaunchedEffect(mode, reloadNonce) {
        if (mode !is MaterialEditMode.Edit) {
            loading = false
            loadError = null
            return@LaunchedEffect
        }
        val resolved = inv.resolveItem(mode.item)
        val assetId = resolved.assetId
        if (assetId == null || assetId == Messages.NULL_UUID || assetId == BLANK_MATERIAL_ASSET_ID) {
            val fallback = GltfMaterial()
            baseMaterial = fallback
            val nextDraft = MaterialEditorDraft.from(fallback)
            baselineDraft = nextDraft
            draft = nextDraft
            loading = false
            loadError = null
            return@LaunchedEffect
        }
        val cached = host.materials.peek(assetId)
        if (cached != null && reloadNonce == 0) {
            baseMaterial = cached
            val nextDraft = MaterialEditorDraft.from(cached)
            baselineDraft = nextDraft
            draft = nextDraft
            loading = false
            loadError = null
            return@LaunchedEffect
        }
        loading = true
        loadError = null
        try {
            val deferred = host.materials.request(assetId, forceRetry = reloadNonce > 0)
            val result = deferred?.await()
            val loaded = result?.getOrNull()
            if (loaded != null) {
                baseMaterial = loaded
                val nextDraft = MaterialEditorDraft.from(loaded)
                baselineDraft = nextDraft
                draft = nextDraft
                loadError = null
            } else {
                loadError = result?.exceptionOrNull()?.formatLocalizedMaterialError(
                    context = ctx,
                    fallbackResId = R.string.material_editor_load_failed,
                ) ?: loadFailedFallback
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            loadError = e.formatLocalizedMaterialError(
                context = ctx,
                fallbackResId = R.string.material_editor_load_failed,
            )
        } finally {
            loading = false
        }
    }

    val inventoryTextureNames = remember(inv.items, draft.textures) {
        buildMap<UUID, String> {
            for (assetId in draft.textures.values) {
                if (assetId in this) continue
                val name = inv.findItemNameByAssetId(
                    assetId = assetId,
                    assetType = InventoryActionLogic.ASSET_TEXTURE,
                    requireNonBlankName = true,
                )
                if (name != null) {
                    this[assetId] = name
                }
            }
        }
    }
    val mergedTextureNames = remember(inventoryTextureNames, textureDisplayNames) {
        inventoryTextureNames + textureDisplayNames
    }

    MaterialEditorContent(
        mode = mode,
        materialName = materialName,
        onMaterialNameChange = { materialName = it },
        draft = draft,
        baselineDraft = baselineDraft,
        onDraftChange = {
            draft = it
            saveError = null
        },
        readOnlyReason = readOnlyReason,
        canSaveAs = canSaveAs,
        loading = loading,
        loadError = loadError,
        onRetryLoad = { reloadNonce++ },
        saving = saving,
        saveError = saveError,
        textureNames = mergedTextureNames,
        textInputModifier = Modifier.worldTextInputFocus(host.worldInput),
        onBrowseTexture = { slot -> pickingTextureSlot = slot },
        onSave = {
            if (saving) return@MaterialEditorContent
            scope.launch {
                saving = true
                saveError = null
                try {
                    val updatedMaterial = draft.toGltfMaterial(baseMaterial)
                    when (mode) {
                        is MaterialEditMode.Create -> {
                            val created = host.session.createMaterialAsync(
                                folderId = mode.folderId,
                                name = materialName.trim().ifBlank { defaultNewName },
                                material = updatedMaterial,
                                materialFetcher = host.materials,
                            )
                            onSaved(created.name, false)
                        }

                        is MaterialEditMode.Edit -> {
                            val _ = host.session.saveMaterialAsset(
                                item = mode.item,
                                material = updatedMaterial,
                                materialFetcher = host.materials,
                            )
                            onSaved(mode.item.name.trim().ifBlank { defaultNewName }, false)
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    saveError = e.formatLocalizedMaterialError(
                        context = ctx,
                        fallbackResId = R.string.material_editor_save_failed,
                    )
                } finally {
                    saving = false
                }
            }
        },
        onSaveAs = { copyName ->
            val targetFolder = saveAsFolderId
            if (saving || targetFolder == null) {
                if (targetFolder == null) {
                    saveError = ctx.getString(R.string.material_editor_no_writable_folder)
                }
                return@MaterialEditorContent
            }
            scope.launch {
                saving = true
                saveError = null
                try {
                    val updatedMaterial = draft.toGltfMaterial(baseMaterial)
                    val created = host.session.createMaterialAsync(
                        folderId = targetFolder,
                        name = copyName.trim().ifBlank { defaultNewName },
                        material = updatedMaterial,
                        materialFetcher = host.materials,
                    )
                    onSaved(created.name, true)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    saveError = e.formatLocalizedMaterialError(
                        context = ctx,
                        fallbackResId = R.string.material_editor_save_failed,
                    )
                } finally {
                    saving = false
                }
            }
        },
        onDismiss = onDismiss,
    )

    pickingTextureSlot?.let { slot ->
        val slotLabel = stringResource(slot.labelRes())
        InventoryAssetPickerSheet(
            host = host,
            assetType = InventoryActionLogic.ASSET_TEXTURE,
            title = stringResource(R.string.material_editor_pick_texture_title, slotLabel),
            onSelect = { assetId, itemName ->
                draft = draft.withTexture(slot.slot, assetId)
                if (itemName.isNotBlank()) {
                    textureDisplayNames = textureDisplayNames + (assetId to itemName)
                }
                pickingTextureSlot = null
            },
            onDismiss = { pickingTextureSlot = null },
        )
    }
}

private fun MaterialEditorTextureSlot.labelRes(): Int = when (this) {
    MaterialEditorTextureSlot.BASE_COLOR -> R.string.material_editor_base_color_map
    MaterialEditorTextureSlot.METALLIC_ROUGHNESS -> R.string.material_editor_metallic_roughness_map
    MaterialEditorTextureSlot.NORMAL -> R.string.material_editor_normal_map
    MaterialEditorTextureSlot.EMISSIVE -> R.string.material_editor_emissive_map
}

private fun MaterialEditorTextureSlot.shortLabelRes(): Int = when (this) {
    MaterialEditorTextureSlot.BASE_COLOR -> R.string.material_editor_uv_slot_base_color
    MaterialEditorTextureSlot.METALLIC_ROUGHNESS -> R.string.material_editor_uv_slot_metallic_roughness
    MaterialEditorTextureSlot.NORMAL -> R.string.material_editor_uv_slot_normal
    MaterialEditorTextureSlot.EMISSIVE -> R.string.material_editor_uv_slot_emissive
}

private enum class ColorTarget { BASE_COLOR, EMISSIVE }

@Composable
internal fun MaterialEditorContent(
    mode: MaterialEditMode,
    materialName: String,
    onMaterialNameChange: (String) -> Unit,
    draft: MaterialEditorDraft,
    baselineDraft: MaterialEditorDraft,
    onDraftChange: (MaterialEditorDraft) -> Unit,
    readOnlyReason: MaterialReadOnlyReason?,
    canSaveAs: Boolean,
    loading: Boolean,
    loadError: String?,
    onRetryLoad: () -> Unit,
    saving: Boolean,
    saveError: String?,
    textureNames: Map<UUID, String>,
    onBrowseTexture: (MaterialEditorTextureSlot) -> Unit,
    onSave: () -> Unit,
    onSaveAs: (String) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    textInputModifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val isEditable = readOnlyReason == null
    val isDirty = draft != baselineDraft
    val canSave = isEditable && !loading && !saving && loadError == null &&
        (mode is MaterialEditMode.Create || isDirty)
    val canTriggerSaveAs = canSaveAs && !loading && !saving && loadError == null

    var showDiscardConfirm by remember { mutableStateOf(false) }
    var showSaveAsDialog by remember { mutableStateOf(false) }
    val defaultCopyName = stringResource(
        R.string.material_editor_default_copy_name,
        materialName.ifBlank { stringResource(R.string.material_editor_default_new_name) },
    )
    var saveAsName by remember(defaultCopyName) { mutableStateOf(defaultCopyName) }
    var activeColorTarget by remember { mutableStateOf<ColorTarget?>(null) }
    var uvExpanded by remember { mutableStateOf(false) }
    var selectedUvSlot by remember { mutableStateOf(MaterialEditorTextureSlot.BASE_COLOR) }

    val requestClose: () -> Unit = {
        if (isDirty && isEditable && !saving) {
            showDiscardConfirm = true
        } else if (!saving) {
            onDismiss()
        }
    }

    val paneTitle = stringResource(R.string.material_editor_title)
    val activeLocale = LocalConfiguration.current.locales.get(0) ?: LocaleFormatters.defaultLocale()
    val ambientLayout = LocalWindowLayoutClass.current
    val (windowWidthDp, windowHeightDp) = if (ambientLayout != WindowLayoutClass.DEFAULT) {
        ambientLayout.widthDp.dp to ambientLayout.heightDp.dp
    } else {
        val fallback = currentLinkpointWindowClass()
        fallback.widthDp.dp to fallback.heightDp.dp
    }
    val isTabletOrDesktop = resolveTabletModalBounds(
        windowWidthDp = windowWidthDp,
        windowHeightDp = windowHeightDp,
    ).isBoundedTabletModal
    val modalShape = LocalLinkpointLook.current.cardShape
    ThemedModalDialog(
        onDismissRequest = requestClose,
        paneTitle = paneTitle,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
            dismissOnBackPress = !saving,
            dismissOnClickOutside = false,
        ),
        canDismiss = !saving,
        hingeSafe = false,
    ) { _ ->
        val density = LocalLinkpointDensity.current
        HingeSafeModalFrame(
            paneContentAlignment = Alignment.Center,
            fillWindowWhenUnconstrained = isTabletOrDesktop,
            scrimColor = if (isTabletOrDesktop) cs.scrim.copy(alpha = 0.55f) else Color.Unspecified,
            scrimTestTag = if (isTabletOrDesktop) "material_editor_scrim" else null,
            onScrimClick = null,
            paneTestTag = "hinge_safe_material_editor_pane",
        ) { activePane ->
            val effectiveHeightDp = if (activePane.isConstrained && activePane.paneHeightDp > 0.dp) {
                activePane.paneHeightDp
            } else {
                windowHeightDp
            }
            val bounds = resolveTabletModalBounds(
                windowWidthDp = windowWidthDp,
                windowHeightDp = windowHeightDp,
                safePaneWidthDp = if (activePane.isConstrained) activePane.paneWidthDp else Dp.Unspecified,
                safePaneHeightDp = if (activePane.isConstrained) activePane.paneHeightDp else Dp.Unspecified,
                tabletMaxWidthDp = ADAPTIVE_DIALOG_STUDIO_TABLET_MAX_WIDTH_DP,
                desktopMaxWidthDp = ADAPTIVE_DIALOG_STUDIO_DESKTOP_MAX_WIDTH_DP,
                tabletMaxHeightDp = centeredModalMaxHeightFor(effectiveHeightDp),
                phoneMaxHeightDp = Dp.Unspecified,
            )
            val useTwoColumnBody = bounds.isBoundedTabletModal &&
                bounds.maxWidth != Dp.Unspecified &&
                bounds.maxWidth >= ADAPTIVE_SHEET_TABLET_MIN_WIDTH_DP

            val editorBodyContent: @Composable () -> Unit = {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .then(
                            if (bounds.isBoundedTabletModal) {
                                Modifier
                            } else {
                                Modifier
                                    .safeAreaChromePadding()
                                    .imePadding()
                            },
                        )
                        .testTag("material_editor_content"),
                ) {
                    // Top App Bar matching Stitch design
                    val isUltraCompactHeader = rememberIsUltraCompactWidth()
                    BoxWithConstraints(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(cs.surface)
                            .padding(horizontal = density.listSpacing, vertical = density.itemSpacing),
                    ) {
                        val stackHeaderActions =
                            isUltraCompactHeader || maxWidth < SHELL_ULTRA_COMPACT_WIDTH_BREAKPOINT
                        AdaptiveCompactEntityHeader(
                            isUltraCompact = stackHeaderActions,
                            horizontalSpacing = density.itemSpacing,
                            verticalSpacing = density.itemSpacing,
                            trailingSpacing = density.itemSpacing,
                            trailingHorizontalArrangement = Arrangement.spacedBy(density.itemSpacing, Alignment.End),
                            leading = {
                                ThemedIconButton(
                                    onClick = requestClose,
                                    enabled = !saving,
                                    modifier = Modifier
                                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                        .testTag("material_editor_close"),
                                ) {
                                    Icon(
                                        imageVector = LinkpointIcons.Action.Close,
                                        contentDescription = stringResource(R.string.social_info_close),
                                    )
                                }
                            },
                            title = {
                                Text(
                                    text = stringResource(R.string.material_editor_title),
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.testTag("material_editor_title"),
                                )
                                Text(
                                    text = materialName.ifBlank { stringResource(R.string.material_editor_default_new_name) },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = cs.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.testTag("material_editor_subtitle"),
                                )
                            },
                            trailing = {
                                val saveAsButton: @Composable (Modifier) -> Unit = { actionModifier ->
                                    ThemedButton(
                                        onClick = {
                                            saveAsName = defaultCopyName
                                            showSaveAsDialog = true
                                        },
                                        enabled = canTriggerSaveAs,
                                        variant = ThemedButtonVariant.OUTLINED,
                                        modifier = actionModifier.testTag("material_editor_save_as"),
                                    ) {
                                        Text(
                                            text = stringResource(R.string.material_editor_save_as),
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                                val saveButton: @Composable (Modifier) -> Unit = { actionModifier ->
                                    ThemedButton(
                                        onClick = onSave,
                                        enabled = canSave,
                                        modifier = actionModifier.testTag("material_editor_save"),
                                    ) {
                                        Text(
                                            text = stringResource(
                                                if (saving) R.string.material_editor_saving else R.string.material_editor_save,
                                            ),
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                                if (stackHeaderActions) {
                                    AdaptiveCompactActionRow(
                                        isUltraCompact = isUltraCompactHeader,
                                        spacing = density.itemSpacing,
                                        primaryAction = saveAsButton,
                                        secondaryAction = saveButton,
                                    )
                                } else {
                                    saveAsButton(Modifier.defaultMinSize(minHeight = 48.dp))
                                    saveButton(Modifier.defaultMinSize(minHeight = 48.dp))
                                }
                            },
                        )
                    }
                    ThemedHorizontalDivider()

                    if (loading) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(density.sectionSpacing)
                                .testTag("material_editor_loading"),
                            contentAlignment = Alignment.TopStart,
                        ) {
                            SkeletonDetail(
                                contentDescription = stringResource(R.string.material_editor_loading),
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    } else if (loadError != null) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(density.sectionSpacing)
                                .testTag("material_editor_load_error"),
                            contentAlignment = Alignment.Center,
                        ) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(density.listSpacing),
                            ) {
                                Text(
                                    text = loadError,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = cs.error,
                                )
                                ThemedButton(
                                    onClick = onRetryLoad,
                                    modifier = Modifier
                                        .defaultMinSize(minHeight = 48.dp)
                                        .testTag("material_editor_retry_load"),
                                ) {
                                    Text(stringResource(R.string.action_retry))
                                }
                            }
                        }
                    } else {
                        val leadingStudioFocusController = rememberMovableFocusController(useTwoColumnBody)
                        val inspectorCardsFocusController = rememberMovableFocusController(useTwoColumnBody)
                        val leadingStudioContent = rememberMovableSlot {
                            if (readOnlyReason != null) {
                                MaterialReadOnlyBanner(reason = readOnlyReason)
                            }

                            if (saveError != null) {
                                ThemedInlineStatusBanner(
                                    message = saveError,
                                    tone = StatusBadgeTone.ERROR,
                                    icon = null,
                                    modifier = Modifier.testTag("material_editor_error_banner"),
                                )
                            }

                            // 3D Studio Preview Card
                            MaterialStudioPreviewCard(
                                draft = draft,
                                isDirty = isDirty,
                                isEditable = isEditable,
                            )

                            // Editable Material Name field in Create mode
                            if (mode is MaterialEditMode.Create) {
                                ThemedTextField(
                                    value = materialName,
                                    onValueChange = { onMaterialNameChange(it.take(63)) },
                                    label = { Text(stringResource(R.string.material_editor_name_label)) },
                                    enabled = isEditable && !saving,
                                    singleLine = true,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .movableFocusPreserving(leadingStudioFocusController)
                                        .then(textInputModifier)
                                        .testTag("material_editor_name_input"),
                                )
                            }
                        }

                        val inspectorCardsContent = rememberMovableSlot {
                            // 1. Surface Properties Card
                            MaterialSurfacePropertiesCard(
                                draft = draft,
                                enabled = isEditable && !saving,
                                onDraftChange = onDraftChange,
                                onPickBaseColor = { activeColorTarget = ColorTarget.BASE_COLOR },
                                onPickEmissiveColor = { activeColorTarget = ColorTarget.EMISSIVE },
                            )

                            // 2. Alpha & Rendering Card
                            MaterialAlphaRenderingCard(
                                draft = draft,
                                enabled = isEditable && !saving,
                                onDraftChange = onDraftChange,
                            )

                            // 3. PBR Textures Card
                            MaterialTexturesCard(
                                draft = draft,
                                textureNames = textureNames,
                                enabled = isEditable && !saving,
                                onBrowse = onBrowseTexture,
                                onClear = { slot -> onDraftChange(draft.withTexture(slot.slot, null)) },
                            )

                            // 4. Expandable UV Transforms Card
                            MaterialUvTransformsCard(
                                draft = draft,
                                expanded = uvExpanded,
                                onToggleExpanded = { uvExpanded = !uvExpanded },
                                selectedSlot = selectedUvSlot,
                                onSelectSlot = { selectedUvSlot = it },
                                enabled = isEditable && !saving,
                                activeLocale = activeLocale,
                                textInputModifier = textInputModifier.movableFocusPreserving(inspectorCardsFocusController),
                                onDraftChange = onDraftChange,
                            )

                            Spacer(modifier = Modifier.height(density.sectionSpacing))
                        }

                        if (useTwoColumnBody) {
                            Row(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(density.screenPadding),
                                horizontalArrangement = Arrangement.spacedBy(density.sectionSpacing),
                            ) {
                                Column(
                                    modifier = Modifier
                                        .weight(0.42f)
                                        .fillMaxHeight()
                                        .verticalScroll(rememberScrollState()),
                                    verticalArrangement = Arrangement.spacedBy(density.sectionSpacing),
                                ) {
                                    leadingStudioContent()
                                }
                                Column(
                                    modifier = Modifier
                                        .weight(0.58f)
                                        .fillMaxHeight()
                                        .verticalScroll(rememberScrollState()),
                                    verticalArrangement = Arrangement.spacedBy(density.sectionSpacing),
                                ) {
                                    inspectorCardsContent()
                                }
                            }
                        } else {
                            Column(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .verticalScroll(rememberScrollState())
                                    .padding(density.screenPadding),
                                verticalArrangement = Arrangement.spacedBy(density.sectionSpacing),
                            ) {
                                leadingStudioContent()
                                inspectorCardsContent()
                            }
                        }
                    }
                }
            }

            val editorSurface = rememberMovableSlot(transitionKey = bounds.isBoundedTabletModal) { surfaceModifier ->
                ThemedSurface(
                    role = ThemedSurfaceRole.PANEL,
                    shape = if (bounds.isBoundedTabletModal) modalShape else RectangleShape,
                    containerColor = cs.background,
                    contentColor = cs.onBackground,
                    useDefaultBorder = bounds.isBoundedTabletModal,
                    allowBorderlessInBrutalist = !bounds.isBoundedTabletModal,
                    applySurfaceTreatment = false,
                    modifier = surfaceModifier.testTag("material_editor_dialog"),
                ) {
                    editorBodyContent()
                }
            }

            if (bounds.isBoundedTabletModal) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .safeAreaChromePadding()
                        .imePadding()
                        .padding(density.controlHorizontalPadding),
                    contentAlignment = Alignment.Center,
                ) {
                    editorSurface(
                        modifier
                            .then(if (bounds.maxWidth != Dp.Unspecified) Modifier.widthIn(max = bounds.maxWidth) else Modifier)
                            .then(if (bounds.maxHeight != Dp.Unspecified) Modifier.heightIn(max = bounds.maxHeight) else Modifier)
                            .fillMaxSize()
                            .semantics { isTraversalGroup = true },
                    )
                }
            } else {
                editorSurface(modifier.fillMaxSize())
            }
        }
    }

    if (showDiscardConfirm) {
        ThemedDialog(
            title = stringResource(R.string.material_editor_discard_title),
            onDismissRequest = { showDiscardConfirm = false },
            modifier = Modifier.testTag("material_editor_discard_dialog"),
            confirmButton = {
                ThemedButton(
                    onClick = {
                        showDiscardConfirm = false
                        onDismiss()
                    },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("material_editor_discard_confirm"),
                ) {
                    Text(stringResource(R.string.material_editor_discard_confirm))
                }
            },
            dismissButton = {
                ThemedButton(
                    onClick = { showDiscardConfirm = false },
                    variant = ThemedButtonVariant.TEXT,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("material_editor_discard_cancel"),
                ) {
                    Text(stringResource(R.string.material_editor_discard_keep_editing))
                }
            },
        ) {
            Text(
                text = stringResource(R.string.material_editor_discard_message),
                style = MaterialTheme.typography.bodyMedium,
            )
        }
    }

    if (showSaveAsDialog) {
        ThemedDialog(
            title = stringResource(R.string.material_editor_save_as_title),
            onDismissRequest = { showSaveAsDialog = false },
            modifier = Modifier.testTag("material_editor_save_as_dialog"),
            confirmButton = {
                ThemedButton(
                    onClick = {
                        showSaveAsDialog = false
                        onSaveAs(saveAsName.trim())
                    },
                    enabled = saveAsName.isNotBlank() && !saving,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("material_editor_save_as_confirm"),
                ) {
                    Text(stringResource(R.string.material_editor_save_as_confirm))
                }
            },
            dismissButton = {
                ThemedButton(
                    onClick = { showSaveAsDialog = false },
                    variant = ThemedButtonVariant.TEXT,
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                ) {
                    Text(stringResource(R.string.social_info_cancel))
                }
            },
        ) {
            ThemedTextField(
                value = saveAsName,
                onValueChange = { saveAsName = it.take(63) },
                label = { Text(stringResource(R.string.material_editor_name_label)) },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .then(textInputModifier)
                    .testTag("material_editor_save_as_name_input"),
            )
        }
    }

    activeColorTarget?.let { target ->
        val label = stringResource(
            if (target == ColorTarget.BASE_COLOR) R.string.material_editor_base_color else R.string.material_editor_emissive,
        )
        val initialRgb = if (target == ColorTarget.BASE_COLOR) {
            Triple(draft.baseColorR, draft.baseColorG, draft.baseColorB)
        } else {
            Triple(draft.emissiveR, draft.emissiveG, draft.emissiveB)
        }
        MaterialColorPickerDialog(
            label = label,
            initialR = initialRgb.first,
            initialG = initialRgb.second,
            initialB = initialRgb.third,
            textInputModifier = textInputModifier,
            onConfirm = { r, g, b ->
                onDraftChange(
                    if (target == ColorTarget.BASE_COLOR) {
                        draft.copy(baseColorR = r, baseColorG = g, baseColorB = b)
                    } else {
                        draft.copy(emissiveR = r, emissiveG = g, emissiveB = b)
                    },
                )
                activeColorTarget = null
            },
            onDismiss = { activeColorTarget = null },
        )
    }
}

@Composable
private fun MaterialReadOnlyBanner(reason: MaterialReadOnlyReason) {
    val cs = MaterialTheme.colorScheme
    val messageRes = when (reason) {
        MaterialReadOnlyReason.OFFLINE -> R.string.material_editor_readonly_offline
        MaterialReadOnlyReason.CAPABILITY_UNAVAILABLE -> R.string.material_editor_readonly_cap_unavailable
        MaterialReadOnlyReason.LIBRARY_ITEM -> R.string.material_editor_readonly_library
        MaterialReadOnlyReason.IN_TRASH -> R.string.material_editor_readonly_in_trash
        MaterialReadOnlyReason.NO_MODIFY -> R.string.material_editor_readonly_no_modify
    }
    ThemedInlineStatusBanner(
        message = stringResource(messageRes),
        tone = StatusBadgeTone.NEUTRAL,
        icon = null,
        modifier = Modifier.testTag("material_editor_readonly_banner"),
    )
}

@Composable
private fun MaterialStudioPreviewCard(
    draft: MaterialEditorDraft,
    isDirty: Boolean,
    isEditable: Boolean,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val density = look.densityTokens
    val baseColor = Color(draft.baseColorR, draft.baseColorG, draft.baseColorB, 1f)
    val emissiveColor = Color(draft.emissiveR, draft.emissiveG, draft.emissiveB, 1f)
    val alpha = if (draft.alphaMode == AlphaMode.OPAQUE) 1f else draft.baseColorA.coerceIn(0.08f, 1f)
    val metallic = draft.metallicFactor.coerceIn(0f, 1f)
    val roughness = draft.roughnessFactor.coerceIn(0.05f, 1f)

    ViewportBoundedPreviewContainer(
        aspectRatio = 16f / 10f,
        compactHeightFraction = 0.50f,
        minHeight = 140.dp,
    ) {
        ThemedSurface(
            role = ThemedSurfaceRole.CARD,
            shape = look.cardShape,
            containerColor = cs.surfaceContainerLowest,
            modifier = Modifier
                .fillMaxSize()
                .testTag("material_editor_preview_card"),
        ) {
            val contentCs = MaterialTheme.colorScheme
            Box(modifier = Modifier.fillMaxSize()) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    // Studio backdrop gradient
                    drawRect(
                        brush = Brush.verticalGradient(
                            colors = listOf(contentCs.surfaceContainerLowest, contentCs.surfaceContainerLow, contentCs.surfaceContainer),
                        ),
                    )
                    // Subtle floor reflection
                    val center = Offset(size.width * 0.5f, size.height * 0.48f)
                    val radius = minOf(size.width, size.height) * 0.30f
                    drawOval(
                        brush = Brush.radialGradient(
                            colors = listOf(contentCs.scrim.copy(alpha = 0.55f), Color.Transparent),
                            center = Offset(center.x, center.y + radius * 1.18f),
                            radius = radius * 0.9f,
                        ),
                        topLeft = Offset(center.x - radius * 0.85f, center.y + radius * 1.02f),
                        size = androidx.compose.ui.geometry.Size(radius * 1.7f, radius * 0.32f),
                    )
                    // Main PBR-shaded sphere
                    val lightCenter = Offset(center.x - radius * 0.32f, center.y - radius * 0.34f)
                    val darkShade = Color(
                        red = (baseColor.red * (0.18f + 0.15f * (1f - metallic))).coerceIn(0f, 1f),
                        green = (baseColor.green * (0.18f + 0.15f * (1f - metallic))).coerceIn(0f, 1f),
                        blue = (baseColor.blue * (0.18f + 0.15f * (1f - metallic))).coerceIn(0f, 1f),
                        alpha = alpha,
                    )
                    val midShade = baseColor.copy(alpha = alpha)
                    val highlightTint = Color(
                        red = (baseColor.red * metallic + (1f - metallic)).coerceIn(0f, 1f),
                        green = (baseColor.green * metallic + (1f - metallic)).coerceIn(0f, 1f),
                        blue = (baseColor.blue * metallic + (1f - metallic)).coerceIn(0f, 1f),
                        alpha = (0.35f + (1f - roughness) * 0.65f) * alpha,
                    )
                    drawCircle(
                        brush = Brush.radialGradient(
                            colorStops = arrayOf(
                                0.0f to highlightTint,
                                (0.32f + roughness * 0.28f) to midShade,
                                1.0f to darkShade,
                            ),
                            center = lightCenter,
                            radius = radius * 1.45f,
                        ),
                        radius = radius,
                        center = center,
                    )
                    // Emissive glow overlay
                    if (draft.emissiveR > 0.01f || draft.emissiveG > 0.01f || draft.emissiveB > 0.01f) {
                        drawCircle(
                            brush = Brush.radialGradient(
                                colors = listOf(emissiveColor.copy(alpha = 0.55f), Color.Transparent),
                                center = center,
                                radius = radius * 1.25f,
                            ),
                            radius = radius * 1.25f,
                            center = center,
                        )
                    }
                    // Crisp specular hotspot for low roughness
                    val specRadius = radius * (0.18f + roughness * 0.38f)
                    val specAlpha = ((1f - roughness) * (0.45f + 0.45f * metallic) * alpha).coerceIn(0f, 0.9f)
                    if (specAlpha > 0.02f) {
                        drawCircle(
                            brush = Brush.radialGradient(
                                colors = listOf(look.specularHighlight.copy(alpha = specAlpha), Color.Transparent),
                                center = lightCenter,
                                radius = specRadius,
                            ),
                            radius = specRadius,
                            center = lightCenter,
                        )
                    }
                }

                // Top-left "glTF 2.0 Preview" pill
                ThemedSurface(
                    role = ThemedSurfaceRole.BADGE,
                    shape = look.badgeShape,
                    containerColor = contentCs.hudOverlaySurface(look),
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(density.cardPadding)
                        .testTag("material_editor_preview_badge"),
                ) {
                    Text(
                        text = stringResource(R.string.material_editor_badge_preview),
                        style = MaterialTheme.typography.labelSmall,
                        color = contentCs.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = density.listSpacing, vertical = density.microSpacing),
                    )
                }

                // Top-right status pill ("Modified" or "Read-only")
                if (!isEditable) {
                    ThemedSurface(
                        role = ThemedSurfaceRole.BADGE,
                        shape = look.badgeShape,
                        containerColor = contentCs.hudOverlaySurface(look, baseColor = contentCs.secondaryContainer),
                        borderColor = contentCs.outline,
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(density.cardPadding)
                            .testTag("material_editor_readonly_badge"),
                    ) {
                        Text(
                            text = stringResource(R.string.material_editor_badge_read_only),
                            style = MaterialTheme.typography.labelSmall,
                            color = contentCs.onSecondaryContainer,
                            modifier = Modifier.padding(horizontal = density.listSpacing, vertical = density.microSpacing),
                        )
                    }
                } else if (isDirty) {
                    ThemedSurface(
                        role = ThemedSurfaceRole.BADGE,
                        shape = look.badgeShape,
                        containerColor = contentCs.hudOverlaySurface(look, baseColor = contentCs.primaryContainer),
                        contentColor = contentCs.onPrimaryContainer,
                        borderColor = contentCs.primary,
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(density.cardPadding)
                            .testTag("material_editor_modified_badge"),
                    ) {
                        Text(
                            text = stringResource(R.string.material_editor_badge_modified),
                            style = MaterialTheme.typography.labelSmall,
                            color = contentCs.onPrimaryContainer,
                            modifier = Modifier.padding(horizontal = density.listSpacing, vertical = density.microSpacing),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun MaterialSurfacePropertiesCard(
    draft: MaterialEditorDraft,
    enabled: Boolean,
    onDraftChange: (MaterialEditorDraft) -> Unit,
    onPickBaseColor: () -> Unit,
    onPickEmissiveColor: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val density = look.densityTokens
    ThemedSurface(
        role = ThemedSurfaceRole.CARD,
        containerColor = cs.surfaceContainer,
        shape = look.cardShape,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("material_editor_surface_card"),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(density.screenPadding),
            verticalArrangement = Arrangement.spacedBy(density.listSpacing),
        ) {
            Text(
                text = stringResource(R.string.material_editor_surface_properties),
                style = MaterialTheme.typography.titleSmall,
                color = contentCs.onSurface,
            )
            ThemedLabeledSlider(
                label = stringResource(R.string.material_editor_metallic),
                value = draft.metallicFactor,
                onValueChange = { onDraftChange(draft.copy(metallicFactor = it.coerceIn(0f, 1f))) },
                valueRange = 0f..1f,
                enabled = enabled,
                valueFormatter = { LocaleFormatters.formatDecimal(it, decimals = 2) },
                modifier = Modifier.testTag("material_editor_metallic_slider"),
            )
            ThemedLabeledSlider(
                label = stringResource(R.string.material_editor_roughness),
                value = draft.roughnessFactor,
                onValueChange = { onDraftChange(draft.copy(roughnessFactor = it.coerceIn(0f, 1f))) },
                valueRange = 0f..1f,
                enabled = enabled,
                valueFormatter = { LocaleFormatters.formatDecimal(it, decimals = 2) },
                modifier = Modifier.testTag("material_editor_roughness_slider"),
            )
            ThemedLabeledSlider(
                label = stringResource(R.string.material_editor_transparency),
                value = draft.transparencyPercent,
                onValueChange = { onDraftChange(draft.withTransparencyPercent(it)) },
                valueRange = 0f..100f,
                enabled = enabled,
                valueFormatter = { "${it.roundToInt()}%" },
                modifier = Modifier.testTag("material_editor_transparency_slider"),
            )
            AdaptiveTwoColumnGrid(
                items = ColorTarget.entries,
                horizontalSpacing = density.listSpacing,
                verticalSpacing = density.listSpacing,
            ) { target, itemModifier ->
                when (target) {
                    ColorTarget.BASE_COLOR -> MaterialColorSwatchButton(
                        label = stringResource(R.string.material_editor_base_color),
                        hex = draft.baseColorHex(),
                        color = Color(draft.baseColorR, draft.baseColorG, draft.baseColorB, 1f),
                        enabled = enabled,
                        onClick = onPickBaseColor,
                        modifier = itemModifier.testTag("material_editor_base_color_swatch"),
                    )

                    ColorTarget.EMISSIVE -> MaterialColorSwatchButton(
                        label = stringResource(R.string.material_editor_emissive),
                        hex = draft.emissiveHex(),
                        color = Color(draft.emissiveR, draft.emissiveG, draft.emissiveB, 1f),
                        enabled = enabled,
                        onClick = onPickEmissiveColor,
                        modifier = itemModifier.testTag("material_editor_emissive_swatch"),
                    )
                }
            }
        }
    }
}

@Composable
private fun MaterialColorSwatchButton(
    label: String,
    hex: String,
    color: Color,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val density = look.densityTokens
    ThemedSurface(
        onClick = onClick,
        role = ThemedSurfaceRole.TILE,
        shape = look.tileShape,
        containerColor = cs.surfaceContainerLow,
        enabled = enabled,
        modifier = modifier
            .defaultMinSize(minHeight = 48.dp)
            .clip(look.tileShape)
            .semantics { role = Role.Button },
    ) {
        val contentCs = MaterialTheme.colorScheme
        Row(
            modifier = Modifier.padding(horizontal = density.listSpacing, vertical = density.itemSpacing),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
        ) {
            ThemedSurface(
                role = ThemedSurfaceRole.BADGE,
                shape = look.swatchShape,
                containerColor = color,
                applySurfaceTreatment = false,
                modifier = Modifier.size(24.dp),
            ) {}
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelMedium,
                    color = if (enabled) contentCs.onSurface else contentCs.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = hex,
                    style = MaterialTheme.typography.bodySmall,
                    color = contentCs.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun MaterialAlphaRenderingCard(
    draft: MaterialEditorDraft,
    enabled: Boolean,
    onDraftChange: (MaterialEditorDraft) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val density = look.densityTokens
    ThemedSurface(
        role = ThemedSurfaceRole.CARD,
        containerColor = cs.surfaceContainer,
        shape = look.cardShape,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("material_editor_alpha_card"),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(density.screenPadding),
            verticalArrangement = Arrangement.spacedBy(density.listSpacing),
        ) {
            Text(
                text = stringResource(R.string.material_editor_alpha_rendering),
                style = MaterialTheme.typography.titleSmall,
                color = contentCs.onSurface,
            )
            ThemedFlowActionRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalSpacing = density.itemSpacing,
                verticalSpacing = density.itemSpacing,
            ) {
                val modes = listOf(
                    Triple(AlphaMode.OPAQUE, R.string.material_editor_alpha_opaque, "material_editor_alpha_opaque"),
                    Triple(AlphaMode.MASK, R.string.material_editor_alpha_mask, "material_editor_alpha_mask"),
                    Triple(AlphaMode.BLEND, R.string.material_editor_alpha_blend, "material_editor_alpha_blend"),
                )
                modes.forEach { (alphaMode, labelRes, tag) ->
                    ThemedChip(
                        selected = draft.alphaMode == alphaMode,
                        enabled = enabled,
                        onClick = { onDraftChange(draft.copy(alphaMode = alphaMode)) },
                        label = { Text(stringResource(labelRes)) },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag(tag),
                    )
                }
            }
            if (draft.alphaMode == AlphaMode.MASK) {
                ThemedLabeledSlider(
                    label = stringResource(R.string.material_editor_alpha_cutoff),
                    value = draft.alphaCutoff,
                    onValueChange = { onDraftChange(draft.copy(alphaCutoff = it.coerceIn(0f, 1f))) },
                    valueRange = 0f..1f,
                    enabled = enabled,
                    valueFormatter = { LocaleFormatters.formatDecimal(it, decimals = 2) },
                    modifier = Modifier.testTag("material_editor_alpha_cutoff_slider"),
                )
            }
            ThemedSwitchRow(
                title = stringResource(R.string.material_editor_double_sided),
                checked = draft.doubleSided,
                onCheckedChange = { onDraftChange(draft.copy(doubleSided = it)) },
                enabled = enabled,
                modifier = Modifier.testTag("material_editor_double_sided_switch"),
            )
        }
    }
}

@Composable
private fun MaterialTexturesCard(
    draft: MaterialEditorDraft,
    textureNames: Map<UUID, String>,
    enabled: Boolean,
    onBrowse: (MaterialEditorTextureSlot) -> Unit,
    onClear: (MaterialEditorTextureSlot) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val density = look.densityTokens
    val noneLabel = stringResource(R.string.material_editor_texture_none)
    ThemedSurface(
        role = ThemedSurfaceRole.CARD,
        containerColor = cs.surfaceContainer,
        shape = look.cardShape,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("material_editor_textures_card"),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(density.screenPadding),
            verticalArrangement = Arrangement.spacedBy(density.itemSpacing),
        ) {
            Text(
                text = stringResource(R.string.material_editor_pbr_textures),
                style = MaterialTheme.typography.titleSmall,
                color = contentCs.onSurface,
            )
            MaterialEditorTextureSlot.entries.forEachIndexed { index, entry ->
                if (index > 0) {
                    ThemedHorizontalDivider()
                }
                val assetId = draft.textures[entry.slot]
                val displayName = when {
                    assetId == null -> noneLabel
                    else -> textureNames[assetId]?.takeIf { it.isNotBlank() } ?: assetId.toString().take(8)
                }
                AdaptiveCompactEntityHeader(
                    modifier = Modifier
                        .defaultMinSize(minHeight = 56.dp)
                        .padding(vertical = density.microSpacing),
                    horizontalSpacing = density.listSpacing,
                    verticalSpacing = density.itemSpacing,
                    trailingSpacing = density.itemSpacing,
                    leading = {
                        ThemedSurface(
                            role = ThemedSurfaceRole.TILE,
                            shape = look.tileShape,
                            containerColor = if (assetId != null) contentCs.primaryContainer else contentCs.surfaceContainerLowest,
                            modifier = Modifier.size(44.dp),
                        ) {
                            Box(
                                modifier = Modifier.fillMaxSize(),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    imageVector = LinkpointIcons.Inventory.Texture,
                                    contentDescription = null,
                                    tint = if (assetId != null) contentCs.onPrimaryContainer else contentCs.onSurfaceVariant,
                                )
                            }
                        }
                    },
                    title = {
                        Text(
                            text = stringResource(entry.labelRes()),
                            style = MaterialTheme.typography.bodyMedium,
                            color = contentCs.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = displayName,
                            style = MaterialTheme.typography.bodySmall,
                            color = contentCs.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.testTag("material_editor_texture_name_${entry.tagKey}"),
                        )
                    },
                    trailing = {
                        if (assetId != null && enabled) {
                            ThemedIconButton(
                                onClick = { onClear(entry) },
                                modifier = Modifier
                                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                    .testTag("material_editor_clear_${entry.tagKey}"),
                            ) {
                                Icon(
                                    imageVector = LinkpointIcons.Action.Trash,
                                    contentDescription = stringResource(R.string.material_editor_clear_texture_cd),
                                )
                            }
                        }
                        ThemedButton(
                            onClick = { onBrowse(entry) },
                            enabled = enabled,
                            variant = ThemedButtonVariant.OUTLINED,
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("material_editor_browse_${entry.tagKey}"),
                        ) {
                            Text(stringResource(R.string.material_editor_browse))
                        }
                    },
                )
            }
        }
    }
}

@Composable
private fun MaterialUvTransformsCard(
    draft: MaterialEditorDraft,
    expanded: Boolean,
    onToggleExpanded: () -> Unit,
    selectedSlot: MaterialEditorTextureSlot,
    onSelectSlot: (MaterialEditorTextureSlot) -> Unit,
    enabled: Boolean,
    onDraftChange: (MaterialEditorDraft) -> Unit,
    modifier: Modifier = Modifier,
    textInputModifier: Modifier = Modifier,
    activeLocale: Locale = LocalConfiguration.current.locales.get(0) ?: LocaleFormatters.defaultLocale(),
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val density = look.densityTokens
    val currentTransform = draft.transformFor(selectedSlot.slot)
    var repeatUText by remember(selectedSlot, currentTransform.scaleU, activeLocale) {
        mutableStateOf(formatUvNumber(currentTransform.scaleU, locale = activeLocale))
    }
    var repeatVText by remember(selectedSlot, currentTransform.scaleV, activeLocale) {
        mutableStateOf(formatUvNumber(currentTransform.scaleV, locale = activeLocale))
    }
    var offsetUText by remember(selectedSlot, currentTransform.offsetU, activeLocale) {
        mutableStateOf(formatUvNumber(currentTransform.offsetU, locale = activeLocale))
    }
    var offsetVText by remember(selectedSlot, currentTransform.offsetV, activeLocale) {
        mutableStateOf(formatUvNumber(currentTransform.offsetV, locale = activeLocale))
    }
    var rotationText by remember(selectedSlot, currentTransform.rotation) {
        mutableStateOf(radiansToDegrees(currentTransform.rotation).roundToInt().toString())
    }

    ThemedSurface(
        role = ThemedSurfaceRole.CARD,
        containerColor = cs.surfaceContainer,
        shape = look.cardShape,
        modifier = modifier
            .fillMaxWidth()
            .testTag("material_editor_uv_card"),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 52.dp)
                    .audioClickable(role = Role.Button, onClick = onToggleExpanded)
                    .padding(horizontal = density.screenPadding, vertical = density.listSpacing)
                    .testTag("material_editor_uv_toggle"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = stringResource(R.string.material_editor_uv_transforms),
                    style = MaterialTheme.typography.titleSmall,
                    color = contentCs.onSurface,
                )
                Icon(
                    imageVector = if (expanded) LinkpointIcons.Nav.ChevronUp else LinkpointIcons.Nav.ChevronDown,
                    contentDescription = null,
                    tint = contentCs.onSurfaceVariant,
                )
            }
            if (expanded) {
                ThemedHorizontalDivider()
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(density.screenPadding),
                    verticalArrangement = Arrangement.spacedBy(density.listSpacing),
                ) {
                    // Per-slot selector chips
                    ThemedFlowActionRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalSpacing = density.itemSpacing,
                        verticalSpacing = density.itemSpacing,
                    ) {
                        MaterialEditorTextureSlot.entries.forEach { slot ->
                            ThemedChip(
                                selected = selectedSlot == slot,
                                onClick = { onSelectSlot(slot) },
                                label = { Text(stringResource(slot.shortLabelRes())) },
                                modifier = Modifier
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("material_editor_uv_slot_${slot.tagKey}"),
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
                    ) {
                        ThemedTextField(
                            value = repeatUText,
                            onValueChange = { raw ->
                                repeatUText = raw
                                LocaleFormatters.parseDecimalFloat(raw, activeLocale)?.let { v ->
                                    onDraftChange(draft.withTransform(selectedSlot.slot, currentTransform.copy(scaleU = v)))
                                }
                            },
                            label = { Text(stringResource(R.string.material_editor_uv_repeat_u)) },
                            enabled = enabled,
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            modifier = Modifier
                                .weight(1f)
                                .then(textInputModifier)
                                .testTag("material_editor_uv_repeat_u"),
                        )
                        ThemedTextField(
                            value = repeatVText,
                            onValueChange = { raw ->
                                repeatVText = raw
                                LocaleFormatters.parseDecimalFloat(raw, activeLocale)?.let { v ->
                                    onDraftChange(draft.withTransform(selectedSlot.slot, currentTransform.copy(scaleV = v)))
                                }
                            },
                            label = { Text(stringResource(R.string.material_editor_uv_repeat_v)) },
                            enabled = enabled,
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            modifier = Modifier
                                .weight(1f)
                                .then(textInputModifier)
                                .testTag("material_editor_uv_repeat_v"),
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
                    ) {
                        ThemedTextField(
                            value = offsetUText,
                            onValueChange = { raw ->
                                offsetUText = raw
                                LocaleFormatters.parseDecimalFloat(raw, activeLocale)?.let { v ->
                                    onDraftChange(draft.withTransform(selectedSlot.slot, currentTransform.copy(offsetU = v)))
                                }
                            },
                            label = { Text(stringResource(R.string.material_editor_uv_offset_u)) },
                            enabled = enabled,
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            modifier = Modifier
                                .weight(1f)
                                .then(textInputModifier)
                                .testTag("material_editor_uv_offset_u"),
                        )
                        ThemedTextField(
                            value = offsetVText,
                            onValueChange = { raw ->
                                offsetVText = raw
                                LocaleFormatters.parseDecimalFloat(raw, activeLocale)?.let { v ->
                                    onDraftChange(draft.withTransform(selectedSlot.slot, currentTransform.copy(offsetV = v)))
                                }
                            },
                            label = { Text(stringResource(R.string.material_editor_uv_offset_v)) },
                            enabled = enabled,
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            modifier = Modifier
                                .weight(1f)
                                .then(textInputModifier)
                                .testTag("material_editor_uv_offset_v"),
                        )
                    }

                    ThemedTextField(
                        value = rotationText,
                        onValueChange = { raw ->
                            rotationText = raw
                            LocaleFormatters.parseDecimalFloat(raw, activeLocale)?.let { deg ->
                                onDraftChange(
                                    draft.withTransform(
                                        selectedSlot.slot,
                                        currentTransform.copy(rotation = degreesToRadians(deg)),
                                    ),
                                )
                            }
                        },
                        label = { Text(stringResource(R.string.material_editor_uv_rotation)) },
                        trailingIcon = {
                            Text(
                                text = stringResource(R.string.material_editor_uv_deg_suffix),
                                style = MaterialTheme.typography.bodySmall,
                                color = contentCs.onSurfaceVariant,
                                modifier = Modifier.padding(end = density.itemSpacing),
                            )
                        },
                        enabled = enabled,
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        modifier = Modifier
                            .fillMaxWidth()
                            .then(textInputModifier)
                            .testTag("material_editor_uv_rotation"),
                    )
                }
            }
        }
    }
}

private fun rgbToHsvTriple(r: Float, g: Float, b: Float): Triple<Float, Float, Float> {
    val max = maxOf(r, g, b)
    val min = minOf(r, g, b)
    val delta = max - min
    val h = when {
        delta <= 1e-6f -> 0f
        max == r -> 60f * (((g - b) / delta) % 6f)
        max == g -> 60f * (((b - r) / delta) + 2f)
        else -> 60f * (((r - g) / delta) + 4f)
    }.let { if (it < 0f) it + 360f else it }
    val s = if (max <= 1e-6f) 0f else delta / max
    return Triple(h.coerceIn(0f, 360f), s.coerceIn(0f, 1f), max.coerceIn(0f, 1f))
}

private fun hsvToRgbTriple(h: Float, s: Float, v: Float): Triple<Float, Float, Float> {
    val c = v * s
    val x = c * (1f - abs(((h / 60f) % 2f) - 1f))
    val m = v - c
    val (rp, gp, bp) = when {
        h < 60f -> Triple(c, x, 0f)
        h < 120f -> Triple(x, c, 0f)
        h < 180f -> Triple(0f, c, x)
        h < 240f -> Triple(0f, x, c)
        h < 300f -> Triple(x, 0f, c)
        else -> Triple(c, 0f, x)
    }
    return Triple(
        (rp + m).coerceIn(0f, 1f),
        (gp + m).coerceIn(0f, 1f),
        (bp + m).coerceIn(0f, 1f),
    )
}

@Composable
private fun MaterialColorPickerDialog(
    label: String,
    initialR: Float,
    initialG: Float,
    initialB: Float,
    onConfirm: (Float, Float, Float) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    textInputModifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val density = look.densityTokens
    val initialHsv = remember(initialR, initialG, initialB) { rgbToHsvTriple(initialR, initialG, initialB) }
    var hue by remember { mutableFloatStateOf(initialHsv.first) }
    var sat by remember { mutableFloatStateOf(initialHsv.second) }
    var value by remember { mutableFloatStateOf(initialHsv.third) }
    var hexText by remember { mutableStateOf(rgbToHex(initialR, initialG, initialB)) }
    var hexInvalid by remember { mutableStateOf(false) }

    val (curR, curG, curB) = hsvToRgbTriple(hue, sat, value)

    ThemedDialog(
        title = stringResource(R.string.material_editor_color_picker_title, label),
        onDismissRequest = onDismiss,
        modifier = modifier.testTag("material_editor_color_picker_dialog"),
        confirmButton = {
            ThemedButton(
                onClick = { onConfirm(curR, curG, curB) },
                enabled = !hexInvalid,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("material_editor_color_picker_confirm"),
            ) {
                Text(stringResource(R.string.theme_studio_color_picker_done))
            }
        },
        dismissButton = {
            ThemedButton(
                onClick = onDismiss,
                variant = ThemedButtonVariant.TEXT,
                modifier = Modifier.defaultMinSize(minHeight = 48.dp),
            ) {
                Text(stringResource(R.string.social_info_cancel))
            }
        },
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(density.listSpacing)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
            ) {
                val previewColor = Color(curR, curG, curB, 1f)
                ThemedSurface(
                    role = ThemedSurfaceRole.BADGE,
                    shape = look.swatchShape,
                    containerColor = previewColor,
                    applySurfaceTreatment = false,
                    modifier = Modifier
                        .size(40.dp)
                        .testTag("material_editor_color_picker_preview"),
                ) {}
                ThemedTextField(
                    value = hexText,
                    onValueChange = { raw ->
                        hexText = raw
                        val parsed = parseHexRgb(raw)
                        if (parsed != null) {
                            val hsv = rgbToHsvTriple(parsed.first, parsed.second, parsed.third)
                            hue = hsv.first
                            sat = hsv.second
                            value = hsv.third
                            hexInvalid = false
                        } else {
                            hexInvalid = true
                        }
                    },
                    label = { Text(stringResource(R.string.material_editor_color_hex_label)) },
                    placeholder = { Text(stringResource(R.string.material_editor_color_hex_hint)) },
                    isError = hexInvalid,
                    errorMessage = if (hexInvalid) stringResource(R.string.material_editor_color_hex_invalid) else null,
                    singleLine = true,
                    modifier = Modifier
                        .weight(1f)
                        .then(textInputModifier)
                        .testTag("material_editor_color_hex_input"),
                )
            }
            ThemedLabeledSlider(
                label = stringResource(R.string.material_editor_color_hue),
                value = hue,
                onValueChange = {
                    hue = it
                    val (r, g, b) = hsvToRgbTriple(hue, sat, value)
                    hexText = rgbToHex(r, g, b)
                    hexInvalid = false
                },
                valueRange = 0f..360f,
                valueFormatter = { "${it.roundToInt()}°" },
            )
            ThemedLabeledSlider(
                label = stringResource(R.string.material_editor_color_saturation),
                value = sat,
                onValueChange = {
                    sat = it
                    val (r, g, b) = hsvToRgbTriple(hue, sat, value)
                    hexText = rgbToHex(r, g, b)
                    hexInvalid = false
                },
                valueRange = 0f..1f,
                valueFormatter = { "${(it * 100f).roundToInt()}%" },
            )
            ThemedLabeledSlider(
                label = stringResource(R.string.material_editor_color_value),
                value = value,
                onValueChange = {
                    value = it
                    val (r, g, b) = hsvToRgbTriple(hue, sat, value)
                    hexText = rgbToHex(r, g, b)
                    hexInvalid = false
                },
                valueRange = 0f..1f,
                valueFormatter = { "${(it * 100f).roundToInt()}%" },
            )
        }
    }
}
