package app.linkpoint.viewer.ui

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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.net.Messages
import app.linkpoint.core.scene.BLANK_MATERIAL_ASSET_ID
import app.linkpoint.core.scene.GltfMaterial
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.ADAPTIVE_DIALOG_STUDIO_DESKTOP_MAX_WIDTH_DP
import app.linkpoint.viewer.ui.components.ADAPTIVE_DIALOG_STUDIO_TABLET_MAX_WIDTH_DP
import app.linkpoint.viewer.ui.components.ADAPTIVE_SHEET_TABLET_MIN_WIDTH_DP
import app.linkpoint.viewer.ui.components.HingeSafeModalFrame
import app.linkpoint.viewer.ui.components.LocalPanelSpineHeaderHeightReporter
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.PanelSpineContainer
import app.linkpoint.viewer.ui.components.SkeletonDetail
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.ThemedModalDialog
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.centeredModalMaxHeightFor
import app.linkpoint.viewer.ui.components.movableFocusPreserving
import app.linkpoint.viewer.ui.components.panelChromeStyle
import app.linkpoint.viewer.ui.components.rememberMovableFocusController
import app.linkpoint.viewer.ui.components.rememberMovableSlot
import app.linkpoint.viewer.ui.components.resolveTabletModalBounds
import app.linkpoint.viewer.ui.components.worldTextInputFocus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.util.Locale
import java.util.UUID
import kotlin.math.roundToInt
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

fun rgbToHex(r: Float, g: Float, b: Float): String {
    val ri = (r.coerceIn(0f, 1f) * 255f).roundToInt().coerceIn(0, 255)
    val gi = (g.coerceIn(0f, 1f) * 255f).roundToInt().coerceIn(0, 255)
    val bi = (b.coerceIn(0f, 1f) * 255f).roundToInt().coerceIn(0, 255)
    return String.format(Locale.ROOT, "#%02X%02X%02X", ri, gi, bi)
}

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

    val defaultNewName = stringResource(FeatureWorldToolsR.string.material_editor_default_new_name)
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

    val loadFailedFallback = stringResource(FeatureWorldToolsR.string.material_editor_load_failed)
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
                    fallbackResId = FeatureWorldToolsR.string.material_editor_load_failed,
                ) ?: loadFailedFallback
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            loadError = e.formatLocalizedMaterialError(
                context = ctx,
                fallbackResId = FeatureWorldToolsR.string.material_editor_load_failed,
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
                        fallbackResId = ViewerResourceBridge.stringResByName("material_editor_save_failed", "Could not save material to the region."),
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
                    saveError = ctx.getString(FeatureWorldToolsR.string.material_editor_no_writable_folder)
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
                        fallbackResId = ViewerResourceBridge.stringResByName("material_editor_save_failed", "Could not save material to the region."),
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
            title = stringResource(FeatureWorldToolsR.string.material_editor_pick_texture_title, slotLabel),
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

enum class ColorTarget { BASE_COLOR, EMISSIVE }

@Composable
fun MaterialEditorContent(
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
        FeatureWorldToolsR.string.material_editor_default_copy_name,
        materialName.ifBlank { stringResource(FeatureWorldToolsR.string.material_editor_default_new_name) },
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

    val paneTitle = stringResource(ViewerResourceBridge.stringResByName("material_editor_title", "Material Editor"))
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

            val editorBodyContent: @Composable (Modifier) -> Unit = { contentModifier ->
                Column(
                    modifier = contentModifier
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
                    val reportHeaderHeight = LocalPanelSpineHeaderHeightReporter.current
                    BoxWithConstraints(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(cs.surface)
                            .then(
                                if (reportHeaderHeight != null) {
                                    Modifier.onSizeChanged { reportHeaderHeight(it.height) }
                                } else {
                                    Modifier
                                },
                            )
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
                                        contentDescription = stringResource(ViewerResourceBridge.stringResByName("social_info_close", "Close")),
                                    )
                                }
                            },
                            title = {
                                Text(
                                    text = stringResource(ViewerResourceBridge.stringResByName("material_editor_title", "Material Editor")),
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.testTag("material_editor_title"),
                                )
                                Text(
                                    text = materialName.ifBlank { stringResource(FeatureWorldToolsR.string.material_editor_default_new_name) },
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
                                        playInteractionSound = false,
                                    ) {
                                        Text(
                                            text = stringResource(ViewerResourceBridge.stringResByName("material_editor_save_as", "Save As")),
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
                                                if (saving) FeatureWorldToolsR.string.material_editor_saving else ViewerResourceBridge.stringResByName("material_editor_save", "Save"),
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
                                contentDescription = stringResource(FeatureWorldToolsR.string.material_editor_loading),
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
                                    Text(stringResource(ViewerResourceBridge.stringResByName("action_retry", "Retry")))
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
                                    label = { Text(stringResource(FeatureWorldToolsR.string.material_editor_name_label)) },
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

                        val leadingScrollState = rememberScrollState()
                        val inspectorScrollState = rememberScrollState()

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
                                        .verticalScroll(leadingScrollState),
                                    verticalArrangement = Arrangement.spacedBy(density.sectionSpacing),
                                ) {
                                    leadingStudioContent()
                                }
                                Column(
                                    modifier = Modifier
                                        .weight(0.58f)
                                        .fillMaxHeight()
                                        .verticalScroll(inspectorScrollState),
                                    verticalArrangement = Arrangement.spacedBy(density.sectionSpacing),
                                ) {
                                    inspectorCardsContent()
                                }
                            }
                        } else {
                            Column(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .verticalScroll(leadingScrollState)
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

            val panelStyle = panelChromeStyle(
                pack = LocalLinkpointLayout.current,
                accentColor = cs.primary,
                colorScheme = cs,
                typography = MaterialTheme.typography,
                extra = LocalLinkpoint.current,
                resolvedLook = LocalLinkpointLook.current,
                glassEnabled = LocalGlassEffectsEnabled.current,
            )
            val editorSurface = rememberMovableSlot(transitionKey = bounds.isBoundedTabletModal) { surfaceModifier ->
                ThemedSurface(
                    role = ThemedSurfaceRole.VIEWPORT_OVERLAY,
                    shape = if (bounds.isBoundedTabletModal) modalShape else RectangleShape,
                    containerColor = cs.background,
                    contentColor = cs.onBackground,
                    useDefaultBorder = bounds.isBoundedTabletModal,
                    allowBorderlessInBrutalist = !bounds.isBoundedTabletModal,
                    applySurfaceTreatment = false,
                    modifier = surfaceModifier.testTag("material_editor_dialog"),
                ) {
                    PanelSpineContainer(
                        spine = panelStyle.spine,
                        accentColor = MaterialTheme.colorScheme.primary,
                        fillHeight = true,
                    ) { spineContentModifier ->
                        editorBodyContent(spineContentModifier)
                    }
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
            title = stringResource(FeatureWorldToolsR.string.material_editor_discard_title),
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
                    Text(stringResource(ViewerResourceBridge.stringResByName("material_editor_discard_confirm", "Discard")))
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
                    Text(stringResource(FeatureWorldToolsR.string.material_editor_discard_keep_editing))
                }
            },
        ) {
            Text(
                text = stringResource(FeatureWorldToolsR.string.material_editor_discard_message),
                style = MaterialTheme.typography.bodyMedium,
            )
        }
    }

    if (showSaveAsDialog) {
        ThemedDialog(
            title = stringResource(FeatureWorldToolsR.string.material_editor_save_as_title),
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
                    Text(stringResource(ViewerResourceBridge.stringResByName("material_editor_save_as_confirm", "Create Copy")))
                }
            },
            dismissButton = {
                ThemedButton(
                    onClick = { showSaveAsDialog = false },
                    variant = ThemedButtonVariant.TEXT,
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                ) {
                    Text(stringResource(ViewerResourceBridge.stringResByName("social_info_cancel", "Cancel")))
                }
            },
        ) {
            ThemedTextField(
                value = saveAsName,
                onValueChange = { saveAsName = it.take(63) },
                label = { Text(stringResource(FeatureWorldToolsR.string.material_editor_name_label)) },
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
            if (target == ColorTarget.BASE_COLOR) FeatureWorldToolsR.string.material_editor_base_color else FeatureWorldToolsR.string.material_editor_emissive,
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
        MaterialReadOnlyReason.OFFLINE -> FeatureWorldToolsR.string.material_editor_readonly_offline
        MaterialReadOnlyReason.CAPABILITY_UNAVAILABLE -> FeatureWorldToolsR.string.material_editor_readonly_cap_unavailable
        MaterialReadOnlyReason.LIBRARY_ITEM -> FeatureWorldToolsR.string.material_editor_readonly_library
        MaterialReadOnlyReason.IN_TRASH -> FeatureWorldToolsR.string.material_editor_readonly_in_trash
        MaterialReadOnlyReason.NO_MODIFY -> FeatureWorldToolsR.string.material_editor_readonly_no_modify
    }
    ThemedInlineStatusBanner(
        message = stringResource(messageRes),
        tone = StatusBadgeTone.NEUTRAL,
        icon = null,
        modifier = Modifier.testTag("material_editor_readonly_banner"),
    )
}
