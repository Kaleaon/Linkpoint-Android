package app.linkpoint.viewer.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.isSpecified
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.image.J2kImage
import app.linkpoint.core.image.TextureData
import app.linkpoint.core.model.AssetUploadQuote
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.UploadedAssetResult
import app.linkpoint.core.model.WearableType
import app.linkpoint.core.model.WornWearable
import app.linkpoint.core.scene.AvatarTextureSlots
import app.linkpoint.core.scene.LLWearable
import app.linkpoint.core.scene.WearablePermissions
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.ContainerTone
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.themedSubtleContainerTint
import app.linkpoint.viewer.ui.components.AdaptiveActionButtonGroup
import app.linkpoint.viewer.ui.components.AdaptiveSheetArchetype
import app.linkpoint.viewer.ui.components.LinkpointUiAudio
import app.linkpoint.viewer.ui.components.LocalAdaptiveSheetSpec
import app.linkpoint.viewer.ui.components.LocalCompactChromeUnifiedScroll
import app.linkpoint.viewer.ui.components.MovableTwoPaneContainer
import app.linkpoint.viewer.ui.components.SkinSwitchIndicator
import app.linkpoint.viewer.ui.components.ThemedAccordionSection
import app.linkpoint.viewer.ui.components.ThemedBottomSheet
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedSegmentedOption
import app.linkpoint.viewer.ui.components.ThemedSegmentedSelector
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.UiInteractionSound
import app.linkpoint.viewer.ui.components.audioCustomAccessibilityAction
import app.linkpoint.viewer.ui.components.linkpointAssertiveAlert
import app.linkpoint.viewer.ui.components.linkpointDpadCapture
import app.linkpoint.viewer.ui.components.linkpointHeading
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.viewer.ui.components.rememberThemedControlStateTokens
import app.linkpoint.viewer.ui.components.rememberUiAudioPerformer
import app.linkpoint.viewer.ui.components.resolveViewportBoundedCanvasMaxHeight
import app.linkpoint.viewer.ui.components.themedAudioToggleable
import app.linkpoint.viewer.ui.components.viewportBoundedHeightIn
import app.linkpoint.viewer.ui.components.worldTextInputFocus
import app.linkpoint.viewer.ui.crystal.CrystalLoader
import app.linkpoint.viewer.ui.crystal.CrystalLoaderVariant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

private const val DEFAULT_ESTIMATED_TEXTURE_UPLOAD_FEE_LINDENS = 10
private const val ALPHA_SILHOUETTE_COMPACT_HEIGHT_FRACTION = 0.52f

private data class CachedAlphaChannelUpload(
    val fingerprint: AlphaChannelMaskFingerprint,
    val baseTextureId: UUID?,
    val overwriteTargetItemId: UUID? = null,
    val assetId: UUID,
)

/**
 * Interactive 2D anatomical body-zone map and Bakes on Mesh (BoM) alpha wearable generator sheet.
 *
 * Residents tap anatomical zones on Front/Back silhouettes (with optional Mirror L/R symmetry),
 * apply quick presets (`Hide Feet`, `Hide Legs`, `Hide Torso`, `Hide Arms`, `Clear All`), toggle
 * full-channel `EYES_ALPHA` and `HAIR_ALPHA` chips, preview the cutout live on their 3D avatar
 * via [AppearanceBomPreviewCoordinator] without mutating server appearance or Studio local texture
 * bindings, and upload/save/wear a minimal-channel `WearableType.ALPHA` wearable in one flow.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AlphaBodyMapSheet(
    host: ViewerHost,
    onDismiss: () -> Unit,
    onSaved: (String) -> Unit = {},
    initialState: AlphaBodyMapState = AlphaBodyMapState(),
    previewDispatcher: CoroutineDispatcher = Dispatchers.Default,
    onPushAlphaPreviewMasks: (Map<Int, J2kImage>) -> Unit = host.appearanceBomPreview::setEphemeralAlphaMaskPreviews,
    onClearAlphaPreviewMasks: () -> Unit = host.appearanceBomPreview::clearEphemeralAlphaMaskPreviews,
    onAlphaPreviewSessionActive: (Boolean) -> Unit = host.appearanceBomPreview::setAlphaPreviewSessionActive,
    requestUploadQuoteAction: suspend (String) -> AssetUploadQuote? = { name ->
        runCatching { host.session.requestTextureUploadQuote(name = name) }
            .onFailure { if (it is CancellationException) throw it }
            .getOrNull()
    },
    uploadTextureAction: suspend (String, ByteArray) -> UploadedAssetResult = { name, bytes ->
        host.session.uploadTexture(name = name, imageBytes = bytes)
    },
    saveWearableAsCopyAction: suspend (LLWearable, String, Boolean) -> WornWearable = { wearable, newName, replaceExistingLayer ->
        host.session.saveWearableAsCopy(
            wearableType = WearableType.ALPHA,
            wearable = wearable,
            newName = newName,
            replaceExistingLayer = replaceExistingLayer,
        )
    },
    saveWearableInPlaceAction: suspend (LLWearable, UUID) -> UUID = { wearable, itemId ->
        host.session.saveWearableInPlace(
            wearableType = WearableType.ALPHA,
            wearable = wearable,
            itemId = itemId,
        )
    },
    fetchWornWearableAction: suspend (UUID) -> LLWearable? = { itemId ->
        host.session.fetchWornWearable(
            wearableType = WearableType.ALPHA,
            itemId = itemId,
        )
    },
    fetchTextureAction: suspend (UUID, Int) -> TextureData? = { textureId, targetMaxDimension ->
        host.textures.awaitTexture(
            id = textureId,
            targetMaxDimension = targetMaxDimension,
        )
    },
    canOverwriteWornAlpha: (UUID) -> Boolean = { itemId ->
        host.session.canModifyWearable(WearableType.ALPHA, itemId) &&
            host.session.canSaveWearableInPlace(WearableType.ALPHA, itemId)
    },
) {
    val look = LocalLinkpointLook.current
    val density = LocalLinkpointDensity.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val connState by host.session.state.collectAsStateWithLifecycle()
    val isConnected = connState == ConnectionState.CONNECTED
    val wornWearables by host.session.wornWearables.collectAsStateWithLifecycle()
    val loadingPreviewSlots by host.appearanceBomPreview.loadingTextureSlots.collectAsStateWithLifecycle()

    val modifiableWornAlpha = remember(wornWearables, isConnected, canOverwriteWornAlpha) {
        wornWearables[WearableType.ALPHA]
            .orEmpty()
            .lastOrNull { worn ->
                isConnected && canOverwriteWornAlpha(worn.itemId)
            }
    }

    var state by remember { mutableStateOf(initialState) }
    var zonesSectionExpanded by remember { mutableStateOf(false) }
    var focusedZone by remember {
        mutableStateOf(SecondLifeAlphaZoneMap.coerceZoneForView(initialState.activeView, AlphaBodyZone.HEAD))
    }
    var isCanvasCaptured by remember { mutableStateOf(false) }
    val canvasInteractionSource = remember { MutableInteractionSource() }
    val isCanvasFocused by canvasInteractionSource.collectIsFocusedAsState()
    val performUiAudio = rememberUiAudioPerformer()
    var updatingPreview by remember { mutableStateOf(false) }
    val zonesByChannel = remember {
        listOf(AlphaMaskChannel.HEAD, AlphaMaskChannel.UPPER, AlphaMaskChannel.LOWER).map { channel ->
            channel to AlphaBodyZone.entries.filter { it.channel == channel }
        }
    }
    var showConfirmSaveDialog by remember { mutableStateOf(false) }
    var wearableNameDraft by remember { mutableStateOf("") }
    var overwriteWornAlpha by remember { mutableStateOf(false) }
    var checkingQuote by remember { mutableStateOf(false) }
    var quotedUnitFee by remember { mutableStateOf<Int?>(null) }
    var saving by remember { mutableStateOf(false) }
    var saveError by remember { mutableStateOf<String?>(null) }
    var uploadedChannelCache by remember {
        mutableStateOf<Map<AlphaMaskChannel, CachedAlphaChannelUpload>>(emptyMap())
    }

    val defaultWearableName = stringResource(UiComponentsR.string.alpha_body_map_default_name)
    val modifiedChannels = remember(state.hiddenZones, state.hiddenFullChannels) {
        state.modifiedChannels()
    }
    val activeOverwriteTargetItemId = if (overwriteWornAlpha) modifiableWornAlpha?.itemId else null
    val validCachedUploads = remember(
        uploadedChannelCache,
        modifiedChannels,
        state.hiddenZones,
        state.hiddenFullChannels,
        state.featherPx,
        activeOverwriteTargetItemId,
    ) {
        val result = LinkedHashMap<AlphaMaskChannel, UUID>()
        for (channel in modifiedChannels) {
            val cached = uploadedChannelCache[channel]
            if (cached != null &&
                cached.fingerprint == state.channelMaskFingerprint(channel) &&
                cached.overwriteTargetItemId == activeOverwriteTargetItemId &&
                (activeOverwriteTargetItemId != null || cached.baseTextureId == null)
            ) {
                result[channel] = cached.assetId
            }
        }
        result
    }
    val uncachedModifiedChannels = remember(modifiedChannels, validCachedUploads) {
        modifiedChannels.filterNot { it in validCachedUploads }
    }
    val activePreset = remember(state.hiddenZones, state.hiddenFullChannels) {
        state.activePresetOrNull()
    }

    // Keep D-pad zone cursor visible when switching between Front and Back silhouettes
    LaunchedEffect(state.activeView) {
        focusedZone = SecondLifeAlphaZoneMap.coerceZoneForView(state.activeView, focusedZone)
    }

    // Off-main-thread rasterization & live client-side BoM alpha preview
    LaunchedEffect(state.hiddenZones, state.hiddenFullChannels, state.featherPx) {
        val prunedCache = uploadedChannelCache.filter { (channel, cached) ->
            channel in modifiedChannels && cached.fingerprint == state.channelMaskFingerprint(channel)
        }
        if (prunedCache.size != uploadedChannelCache.size) {
            uploadedChannelCache = prunedCache
        }
        if (modifiedChannels.isEmpty()) {
            updatingPreview = false
            onClearAlphaPreviewMasks()
            return@LaunchedEffect
        }
        updatingPreview = true
        try {
            val masks = withContext(previewDispatcher) {
                AlphaMaskRasterizer.rasterizeModifiedMasksForPreview(
                    state = state,
                    size = AlphaMaskRasterizer.DEFAULT_PREVIEW_SIZE,
                )
            }
            onPushAlphaPreviewMasks(masks)
        } finally {
            updatingPreview = false
        }
    }

    // Always restore prior avatar appearance & evict temporary preview textures on dismiss
    DisposableEffect(Unit) {
        onAlphaPreviewSessionActive(true)
        onDispose {
            uploadedChannelCache = emptyMap()
            onAlphaPreviewSessionActive(false)
            onClearAlphaPreviewMasks()
        }
    }

    val channelSummaryText = remember(modifiedChannels, context) {
        if (modifiedChannels.isEmpty()) {
            context.getString(UiComponentsR.string.alpha_body_map_no_channels)
        } else {
            modifiedChannels.joinToString(separator = " • ") { channel ->
                context.getString(channel.labelRes())
            }
        }
    }
    val cachedChannelSummaryText = remember(validCachedUploads, context) {
        validCachedUploads.keys.joinToString(separator = " • ") { channel ->
            context.getString(channel.labelRes())
        }
    }
    val uncachedChannelSummaryText = remember(uncachedModifiedChannels, context) {
        uncachedModifiedChannels.joinToString(separator = " • ") { channel ->
            context.getString(channel.labelRes())
        }
    }

    val isPreviewLoading = updatingPreview || modifiedChannels.any { it.teIndex in loadingPreviewSlots }

    ThemedBottomSheet(
        onDismissRequest = {
            if (!saving) {
                uploadedChannelCache = emptyMap()
                onClearAlphaPreviewMasks()
                onDismiss()
            }
        },
        paneTitleText = stringResource(ViewerResourceBridge.stringResByName("alpha_body_map_title", "Alpha Body Map")),
        canDismiss = !saving,
        compactBodyHeaderReserve = 240.dp,
        archetype = AdaptiveSheetArchetype.CREATIVE_STUDIO,
    ) {
        val contentCs = MaterialTheme.colorScheme
        val sheetSpec = LocalAdaptiveSheetSpec.current
        val useCompactUnifiedScroll = LocalCompactChromeUnifiedScroll.current
        val useTwoPane = sheetSpec.twoColumn && !useCompactUnifiedScroll
        val canvasScrollState = rememberScrollState()
        val controlsScrollState = rememberScrollState()
        val singleColumnScrollState = rememberScrollState()
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = density.screenPadding)
                .testTag("alpha_body_map_sheet"),
            verticalArrangement = Arrangement.spacedBy(look.densityTokens.listSpacing),
        ) {
            // Top bar: Close + Title + Undo / Redo
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(look.densityTokens.listSpacing),
                    modifier = Modifier.weight(1f),
                ) {
                    ThemedIconButton(
                        enabled = !saving,
                        onClick = {
                            uploadedChannelCache = emptyMap()
                            onClearAlphaPreviewMasks()
                            onDismiss()
                        },
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .testTag("alpha_body_map_close"),
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.Action.Close,
                            contentDescription = stringResource(UiComponentsR.string.alpha_body_map_close_cd),
                        )
                    }
                    Text(
                        text = stringResource(ViewerResourceBridge.stringResByName("alpha_body_map_title", "Alpha Body Map")),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = contentCs.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .linkpointHeading()
                            .testTag("alpha_body_map_title"),
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    ThemedIconButton(
                        enabled = state.canUndo && !saving,
                        onClick = { state = state.undo() },
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .testTag("alpha_body_map_undo"),
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.Action.Undo,
                            contentDescription = stringResource(UiComponentsR.string.alpha_body_map_undo_cd),
                        )
                    }
                    ThemedIconButton(
                        enabled = state.canRedo && !saving,
                        onClick = { state = state.redo() },
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .testTag("alpha_body_map_redo"),
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.Action.Restart,
                            contentDescription = stringResource(UiComponentsR.string.alpha_body_map_redo_cd),
                        )
                    }
                }
            }

            // Preset chips row
            LazyRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("alpha_body_map_presets"),
                horizontalArrangement = Arrangement.spacedBy(look.densityTokens.listSpacing),
            ) {
                items(AlphaQuickPreset.entries, key = { it.name }) { preset ->
                    ThemedChip(
                        selected = activePreset == preset && preset != AlphaQuickPreset.CLEAR_ALL,
                        enabled = !saving,
                        onClick = { state = state.applyPreset(preset) },
                        label = stringResource(preset.labelRes()),
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("alpha_body_map_preset_${preset.name.lowercase()}"),
                    )
                }
            }

            // Scrollable central region: two-pane on tablets, single-column on phones/compact height
            val hiddenZonesSummary = if (state.hiddenZones.isEmpty()) {
                stringResource(UiComponentsR.string.alpha_body_map_no_channels)
            } else {
                pluralStringResource(
                    UiComponentsR.plurals.alpha_body_map_zones_hidden_summary,
                    state.hiddenZones.size,
                    state.hiddenZones.size,
                )
            }
            val zoneHiddenStateLabel = stringResource(UiComponentsR.string.alpha_body_map_chip_state_hidden)
            val zoneVisibleStateLabel = stringResource(UiComponentsR.string.alpha_body_map_chip_state_visible)
            val previewStatusText = when {
                isPreviewLoading -> stringResource(UiComponentsR.string.alpha_body_map_preview_updating)
                modifiedChannels.isNotEmpty() -> stringResource(UiComponentsR.string.alpha_body_map_preview_active)
                else -> stringResource(UiComponentsR.string.alpha_body_map_preview_idle)
            }

            MovableTwoPaneContainer(
                useTwoPane = useTwoPane,
                layoutKey = Pair(useTwoPane, useCompactUnifiedScroll),
                twoPaneModifier = Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false),
                stackedModifier = if (useCompactUnifiedScroll) {
                    Modifier.fillMaxWidth()
                } else {
                    Modifier
                        .fillMaxWidth()
                        .weight(1f, fill = false)
                        .verticalScroll(singleColumnScrollState)
                },
                primaryTwoPaneModifier = {
                    Modifier
                        .weight(1f)
                        .verticalScroll(canvasScrollState)
                },
                secondaryTwoPaneModifier = {
                    Modifier
                        .weight(1f)
                        .verticalScroll(controlsScrollState)
                },
                horizontalArrangement = Arrangement.spacedBy(look.densityTokens.sectionSpacing),
                verticalArrangement = Arrangement.spacedBy(look.densityTokens.listSpacing),
                primaryContent = { paneModifier ->
                    AlphaBodyMapCanvasPane(
                        state = state,
                        saving = saving,
                        hiddenZonesSummary = hiddenZonesSummary,
                        focusedZone = focusedZone,
                        isCanvasFocused = isCanvasFocused,
                        isCanvasCaptured = isCanvasCaptured,
                        canvasInteractionSource = canvasInteractionSource,
                        performUiAudio = performUiAudio,
                        onSelectView = { view ->
                            state = state.withView(view)
                            focusedZone = SecondLifeAlphaZoneMap.coerceZoneForView(view, focusedZone)
                        },
                        onMirrorLRChange = { enabled -> state = state.withMirrorLR(enabled) },
                        onCanvasCapturedChange = { isCanvasCaptured = it },
                        onFocusedZoneChange = { focusedZone = it },
                        onToggleZone = { zone -> state = state.toggleZone(zone) },
                        modifier = paneModifier,
                    )
                },
                secondaryContent = { paneModifier ->
                    AlphaBodyMapControlsPane(
                        state = state,
                        saving = saving,
                        isConnected = isConnected,
                        zonesSectionExpanded = zonesSectionExpanded,
                        hiddenZonesSummary = hiddenZonesSummary,
                        zoneHiddenStateLabel = zoneHiddenStateLabel,
                        zoneVisibleStateLabel = zoneVisibleStateLabel,
                        zonesByChannel = zonesByChannel,
                        modifiedChannels = modifiedChannels,
                        channelSummaryText = channelSummaryText,
                        previewStatusText = previewStatusText,
                        isPreviewLoading = isPreviewLoading,
                        saveError = saveError,
                        onToggleZonesSection = { zonesSectionExpanded = !zonesSectionExpanded },
                        onToggleZone = { zone -> state = state.toggleZone(zone) },
                        onToggleFullChannel = { channel -> state = state.toggleFullChannel(channel) },
                        modifier = paneModifier,
                    )
                },
            )

            // Sticky bottom action bar: Reset + Save & Wear Alpha (N channels)
            AdaptiveActionButtonGroup(
                horizontalSpacing = look.densityTokens.listSpacing,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = density.rowVerticalPadding),
            ) { buttonModifier ->
                ThemedButton(
                    variant = ThemedButtonVariant.OUTLINED,
                    enabled = !saving && (state.hiddenZones.isNotEmpty() || state.hiddenFullChannels.isNotEmpty()),
                    onClick = {
                        saveError = null
                        state = state.reset()
                    },
                    modifier = buttonModifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("alpha_body_map_reset"),
                ) {
                    Text(
                        text = stringResource(ViewerResourceBridge.stringResByName("alpha_body_map_reset", "Reset")),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                val saveLabel = if (modifiedChannels.isEmpty()) {
                    stringResource(UiComponentsR.string.alpha_body_map_save_wear_empty)
                } else {
                    pluralStringResource(
                        UiComponentsR.plurals.alpha_body_map_save_wear_channels,
                        modifiedChannels.size,
                        modifiedChannels.size,
                    )
                }
                ThemedButton(
                    enabled = isConnected && modifiedChannels.isNotEmpty() && !saving,
                    onClick = {
                        saveError = null
                        wearableNameDraft = modifiableWornAlpha?.name?.takeIf { it.isNotBlank() } ?: defaultWearableName
                        overwriteWornAlpha = false
                        quotedUnitFee = null
                        showConfirmSaveDialog = true
                        if (uncachedModifiedChannels.isEmpty()) {
                            checkingQuote = false
                        } else {
                            scope.launch {
                                checkingQuote = true
                                try {
                                    val quote = requestUploadQuoteAction("alpha_mask_quote")
                                    quotedUnitFee = quote?.uploadPrice
                                } finally {
                                    checkingQuote = false
                                }
                            }
                        }
                    },
                    modifier = buttonModifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("alpha_body_map_save_wear"),
                    playInteractionSound = false,
                ) {
                    if (saving) {
                        CrystalLoader(modifier = Modifier.size(16.dp), variant = CrystalLoaderVariant.Inline)
                        Spacer(Modifier.size(look.densityTokens.listSpacing))
                        Text(
                            text = stringResource(UiComponentsR.string.alpha_body_map_uploading_status),
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    } else {
                        Text(
                            text = saveLabel,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }

    // Upload cost confirmation & wearable persistence dialog
    if (showConfirmSaveDialog) {
        AlphaBodyMapConfirmSaveDialog(
            host = host,
            context = context,
            scope = scope,
            state = state,
            isConnected = isConnected,
            saving = saving,
            checkingQuote = checkingQuote,
            quotedUnitFee = quotedUnitFee,
            wearableNameDraft = wearableNameDraft,
            defaultWearableName = defaultWearableName,
            overwriteWornAlpha = overwriteWornAlpha,
            modifiableWornAlpha = modifiableWornAlpha,
            modifiedChannels = modifiedChannels,
            uncachedModifiedChannels = uncachedModifiedChannels,
            validCachedUploads = validCachedUploads,
            channelSummaryText = channelSummaryText,
            cachedChannelSummaryText = cachedChannelSummaryText,
            uncachedChannelSummaryText = uncachedChannelSummaryText,
            uploadedChannelCache = uploadedChannelCache,
            previewDispatcher = previewDispatcher,
            fetchWornWearableAction = fetchWornWearableAction,
            fetchTextureAction = fetchTextureAction,
            uploadTextureAction = uploadTextureAction,
            saveWearableInPlaceAction = saveWearableInPlaceAction,
            saveWearableAsCopyAction = saveWearableAsCopyAction,
            requestUploadQuoteAction = requestUploadQuoteAction,
            onClearAlphaPreviewMasks = onClearAlphaPreviewMasks,
            onSaved = onSaved,
            onDismissSheet = onDismiss,
            onDismissDialog = { showConfirmSaveDialog = false },
            onSavingChange = { saving = it },
            onSaveErrorChange = { saveError = it },
            onWearableNameDraftChange = { wearableNameDraft = it },
            onOverwriteWornAlphaChange = { overwriteWornAlpha = it },
            onCheckingQuoteChange = { checkingQuote = it },
            onQuotedUnitFeeChange = { quotedUnitFee = it },
            onUploadedChannelCacheChange = { uploadedChannelCache = it },
        )
    }
}

@Composable
private fun AlphaBodyMapCanvasPane(
    state: AlphaBodyMapState,
    saving: Boolean,
    hiddenZonesSummary: String,
    focusedZone: AlphaBodyZone,
    isCanvasFocused: Boolean,
    isCanvasCaptured: Boolean,
    canvasInteractionSource: MutableInteractionSource,
    performUiAudio: (UiInteractionSound) -> Unit,
    onSelectView: (AlphaBodyView) -> Unit,
    onMirrorLRChange: (Boolean) -> Unit,
    onCanvasCapturedChange: (Boolean) -> Unit,
    onFocusedZoneChange: (AlphaBodyZone) -> Unit,
    onToggleZone: (AlphaBodyZone) -> Unit,
    modifier: Modifier = Modifier,
) {
    val look = LocalLinkpointLook.current
    val density = LocalLinkpointDensity.current
    val contentCs = MaterialTheme.colorScheme
    val stateTokens = rememberThemedControlStateTokens()
    Column(
        modifier = modifier.testTag("alpha_body_map_canvas_pane"),
        verticalArrangement = Arrangement.spacedBy(look.densityTokens.listSpacing),
    ) {
        // Canvas controls: Front/Back segmented toggle + Mirror L/R switch
        ThemedFlowActionRow(
            horizontalSpacing = look.densityTokens.listSpacing,
            verticalSpacing = look.densityTokens.listSpacing,
            horizontalArrangement = Arrangement.SpaceBetween,
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            ThemedSegmentedSelector(
                options = AlphaBodyView.entries.map { view ->
                    ThemedSegmentedOption(
                        value = view,
                        label = stringResource(view.labelRes()),
                        enabled = !saving,
                        testTag = "alpha_body_map_view_${view.name.lowercase()}",
                    )
                },
                selectedValue = state.activeView,
                onSelect = onSelectView,
                role = Role.Tab,
                fillMaxWidth = false,
                compact = true,
                minTouchTargetHeight = 48.dp,
                rowTestTag = "alpha_body_map_view_toggle",
                sound = UiInteractionSound.SELECTION_TICK,
                drawBottomHairline = false,
            )

            val mirrorInteractionSource = remember { MutableInteractionSource() }
            val mirrorHovered by mirrorInteractionSource.collectIsHoveredAsState()
            val mirrorPressed by mirrorInteractionSource.collectIsPressedAsState()
            Row(
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .clip(look.tileShape)
                    .themedAudioToggleable(
                        value = state.mirrorLR,
                        enabled = !saving,
                        role = Role.Switch,
                        shape = look.tileShape,
                        stateTokens = stateTokens,
                        interactionSource = mirrorInteractionSource,
                        onValueChange = onMirrorLRChange,
                    )
                    .padding(horizontal = density.controlHorizontalPadding)
                    .testTag("alpha_body_map_mirror_toggle"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(look.densityTokens.listSpacing),
            ) {
                Text(
                    text = stringResource(UiComponentsR.string.alpha_body_map_mirror_lr),
                    style = MaterialTheme.typography.labelLarge,
                    color = if (saving) stateTokens.listRowDisabledTitleColor else contentCs.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                SkinSwitchIndicator(
                    checked = state.mirrorLR,
                    enabled = !saving,
                    hovered = mirrorHovered,
                    pressed = mirrorPressed,
                )
            }
        }

        // 2D Anatomical Body Silhouette Canvas
        AlphaBodySilhouetteCanvas(
            state = state,
            saving = saving,
            hiddenZonesSummary = hiddenZonesSummary,
            focusedZone = focusedZone,
            isCanvasFocused = isCanvasFocused,
            isCanvasCaptured = isCanvasCaptured,
            canvasInteractionSource = canvasInteractionSource,
            performUiAudio = performUiAudio,
            onCanvasCapturedChange = onCanvasCapturedChange,
            onFocusedZoneChange = onFocusedZoneChange,
            onToggleZone = onToggleZone,
        )
    }
}

@Composable
private fun AlphaBodyMapControlsPane(
    state: AlphaBodyMapState,
    saving: Boolean,
    isConnected: Boolean,
    zonesSectionExpanded: Boolean,
    hiddenZonesSummary: String,
    zoneHiddenStateLabel: String,
    zoneVisibleStateLabel: String,
    zonesByChannel: List<Pair<AlphaMaskChannel, List<AlphaBodyZone>>>,
    modifiedChannels: Set<AlphaMaskChannel>,
    channelSummaryText: String,
    previewStatusText: String,
    isPreviewLoading: Boolean,
    saveError: String?,
    onToggleZonesSection: () -> Unit,
    onToggleZone: (AlphaBodyZone) -> Unit,
    onToggleFullChannel: (AlphaMaskChannel) -> Unit,
    modifier: Modifier = Modifier,
) {
    val look = LocalLinkpointLook.current
    val density = LocalLinkpointDensity.current
    val contentCs = MaterialTheme.colorScheme
    Column(
        modifier = modifier.testTag("alpha_body_map_controls_pane"),
        verticalArrangement = Arrangement.spacedBy(look.densityTokens.listSpacing),
    ) {
        // Keyboard, Switch Access, and TalkBack-accessible zone toggles grouped by channel
        ThemedAccordionSection(
            title = stringResource(UiComponentsR.string.alpha_body_map_zones_section_title),
            expanded = zonesSectionExpanded,
            onToggle = onToggleZonesSection,
            summary = hiddenZonesSummary,
            activeCount = state.hiddenZones.size,
            modifier = Modifier.testTag("alpha_body_map_zones_accordion_header"),
            containerModifier = Modifier.testTag("alpha_body_map_zones_accordion"),
        ) {
            zonesByChannel.forEach { (channel, channelZones) ->
                Text(
                    text = stringResource(channel.labelRes()),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = contentCs.onSurfaceVariant,
                    modifier = Modifier
                        .linkpointHeading()
                        .testTag("alpha_body_map_zone_group_${channel.name.lowercase()}"),
                )
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(look.densityTokens.listSpacing),
                    verticalArrangement = Arrangement.spacedBy(look.densityTokens.listSpacing),
                ) {
                    channelZones.forEach { zone ->
                        val isHidden = zone in state.hiddenZones
                        ThemedChip(
                            label = stringResource(zone.labelRes()),
                            checked = isHidden,
                            role = Role.Checkbox,
                            labelMaxLines = 2,
                            enabled = !saving,
                            stateDescription = if (isHidden) zoneHiddenStateLabel else zoneVisibleStateLabel,
                            onClick = { onToggleZone(zone) },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("alpha_body_map_zone_${zone.name.lowercase()}"),
                        )
                    }
                }
            }
        }

        // Full-channel toggle chips for EYES_ALPHA and HAIR_ALPHA
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(look.densityTokens.listSpacing),
            verticalArrangement = Arrangement.spacedBy(look.densityTokens.listSpacing),
        ) {
            listOf(AlphaMaskChannel.EYES, AlphaMaskChannel.HAIR).forEach { channel ->
                val isHidden = channel in state.hiddenFullChannels
                ThemedChip(
                    label = stringResource(channel.labelRes()),
                    checked = isHidden,
                    role = Role.Checkbox,
                    labelMaxLines = 2,
                    enabled = !saving,
                    stateDescription = if (isHidden) zoneHiddenStateLabel else zoneVisibleStateLabel,
                    onClick = { onToggleFullChannel(channel) },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("alpha_body_map_channel_${channel.name.lowercase()}"),
                )
            }
        }

        // Compact channel status strip
        ThemedSurface(
            role = ThemedSurfaceRole.CARD,
            modifier = Modifier
                .fillMaxWidth()
                .linkpointPoliteStatus("$channelSummaryText. $previewStatusText", mergeDescendants = true)
                .testTag("alpha_body_map_channel_strip"),
        ) {
            ThemedFlowActionRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(density.cardContentPadding),
                horizontalSpacing = look.densityTokens.listSpacing,
                verticalSpacing = look.densityTokens.compactSpacing,
                horizontalArrangement = Arrangement.SpaceBetween,
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = channelSummaryText,
                    style = MaterialTheme.typography.labelLarge,
                    color = contentCs.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(look.densityTokens.listSpacing),
                ) {
                    if (isPreviewLoading) {
                        CrystalLoader(modifier = Modifier.size(14.dp), variant = CrystalLoaderVariant.Inline)
                    } else if (modifiedChannels.isNotEmpty()) {
                        Box(
                            modifier = Modifier
                                .size(8.dp)
                                .clip(look.hudStatusIndicatorShape)
                                .background(contentCs.primary),
                        )
                    }
                    Text(
                        text = previewStatusText,
                        style = MaterialTheme.typography.bodySmall,
                        color = contentCs.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }

        if (!isConnected) {
            Text(
                text = stringResource(UiComponentsR.string.alpha_body_map_disconnected_hint),
                style = MaterialTheme.typography.bodySmall,
                color = contentCs.onSurfaceVariant,
                modifier = Modifier.testTag("alpha_body_map_disconnected_hint"),
            )
        }
        saveError?.let { err ->
            val errorTarget = remember { BringIntoViewRequester() }
            LaunchedEffect(err) { errorTarget.bringIntoView() }
            Text(
                text = err,
                style = MaterialTheme.typography.bodySmall,
                color = contentCs.error,
                modifier = Modifier
                    .bringIntoViewRequester(errorTarget)
                    .linkpointAssertiveAlert(err)
                    .testTag("alpha_body_map_error"),
            )
        }
    }
}

@Composable
private fun AlphaBodySilhouetteCanvas(
    state: AlphaBodyMapState,
    saving: Boolean,
    hiddenZonesSummary: String,
    focusedZone: AlphaBodyZone,
    isCanvasFocused: Boolean,
    isCanvasCaptured: Boolean,
    canvasInteractionSource: MutableInteractionSource,
    performUiAudio: (UiInteractionSound) -> Unit,
    onCanvasCapturedChange: (Boolean) -> Unit,
    onFocusedZoneChange: (AlphaBodyZone) -> Unit,
    onToggleZone: (AlphaBodyZone) -> Unit,
) {
    val contentCs = MaterialTheme.colorScheme
    val canvasCd = stringResource(
        UiComponentsR.string.alpha_body_map_canvas_cd,
        stringResource(state.activeView.labelRes()),
        hiddenZonesSummary,
    )
    val visibleFill = contentCs.surfaceContainer
    val visibleStroke = contentCs.outlineVariant
    val hiddenFill = contentCs.themedSubtleContainerTint(ContainerTone.PRIMARY)
    val hiddenHatch = contentCs.primary.copy(alpha = 0.55f)
    val hiddenStroke = contentCs.primary
    val axisColor = contentCs.outlineVariant
    val focusCursorHalo = contentCs.surface
    val focusCursorRing = contentCs.tertiary
    val polygons = remember(state.activeView) {
        SecondLifeAlphaZoneMap.silhouettePolygonsFor(state.activeView)
    }
    val activeFocusedZone = SecondLifeAlphaZoneMap.coerceZoneForView(state.activeView, focusedZone)
    val activeZoneLabel = stringResource(activeFocusedZone.labelRes())
    val activeZoneStateDescription = stringResource(
        if (activeFocusedZone in state.hiddenZones) {
            UiComponentsR.string.alpha_body_map_zone_state_hidden
        } else {
            UiComponentsR.string.alpha_body_map_zone_state_visible
        },
        activeZoneLabel,
    )
    val toggleZoneActionLabel = stringResource(
        UiComponentsR.string.alpha_body_map_action_toggle_zone,
        activeZoneLabel,
    )
    val nextZoneActionLabel = stringResource(UiComponentsR.string.alpha_body_map_action_next_zone)
    val previousZoneActionLabel = stringResource(UiComponentsR.string.alpha_body_map_action_previous_zone)

    val ambientLayout = LocalWindowLayoutClass.current
    val effectiveWindowHeightDp = if (ambientLayout != WindowLayoutClass.DEFAULT) {
        ambientLayout.heightDp.dp
    } else {
        currentLinkpointWindowClass().heightDp.dp
    }
    val compactSilhouetteMaxHeight = resolveViewportBoundedCanvasMaxHeight(
        windowHeightDp = effectiveWindowHeightDp,
        compactHeightFraction = ALPHA_SILHOUETTE_COMPACT_HEIGHT_FRACTION,
        minHeight = 140.dp,
    )
    Box(
        modifier = if (compactSilhouetteMaxHeight.isSpecified) {
            Modifier
                .fillMaxWidth()
                .viewportBoundedHeightIn(
                    availableMaxHeight = compactSilhouetteMaxHeight,
                    minHeight = 140.dp,
                    maxHeight = compactSilhouetteMaxHeight,
                )
        } else {
            Modifier
                .fillMaxWidth()
                // guardrail-allow-fixed-sheet-height: aspect-locked alpha silhouette canvas preview (compact viewport uses viewportBoundedHeightIn)
                .heightIn(min = 240.dp, max = 380.dp)
        },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(
            modifier = Modifier
                .aspectRatio(SecondLifeAlphaZoneMap.SILHOUETTE_ASPECT_RATIO)
                .fillMaxSize()
                .testTag("alpha_body_map_canvas")
                .linkpointDpadCapture(
                    shape = MaterialTheme.shapes.medium,
                    interactionSource = canvasInteractionSource,
                    baseStateDescription = activeZoneStateDescription,
                    captureEnabled = !saving,
                    onCaptureChanged = onCanvasCapturedChange,
                    onCapturedKeyEvent = { event ->
                        if (event.type != KeyEventType.KeyDown) {
                            return@linkpointDpadCapture false
                        }
                        when (event.key) {
                            Key.DirectionUp -> {
                                onFocusedZoneChange(
                                    SecondLifeAlphaZoneMap.nextZoneInDirection(
                                        view = state.activeView,
                                        current = activeFocusedZone,
                                        dx = 0,
                                        dy = -1,
                                    ),
                                )
                                true
                            }

                            Key.DirectionDown -> {
                                onFocusedZoneChange(
                                    SecondLifeAlphaZoneMap.nextZoneInDirection(
                                        view = state.activeView,
                                        current = activeFocusedZone,
                                        dx = 0,
                                        dy = 1,
                                    ),
                                )
                                true
                            }

                            Key.DirectionLeft -> {
                                onFocusedZoneChange(
                                    SecondLifeAlphaZoneMap.nextZoneInDirection(
                                        view = state.activeView,
                                        current = activeFocusedZone,
                                        dx = -1,
                                        dy = 0,
                                    ),
                                )
                                true
                            }

                            Key.DirectionRight -> {
                                onFocusedZoneChange(
                                    SecondLifeAlphaZoneMap.nextZoneInDirection(
                                        view = state.activeView,
                                        current = activeFocusedZone,
                                        dx = 1,
                                        dy = 0,
                                    ),
                                )
                                true
                            }

                            Key.DirectionCenter,
                            Key.Enter,
                            Key.NumPadEnter,
                            Key.Spacebar,
                            Key.ButtonA,
                            -> {
                                if (!saving) {
                                    onToggleZone(activeFocusedZone)
                                }
                                true
                            }

                            else -> false
                        }
                    },
                )
                .semantics {
                    contentDescription = canvasCd
                    stateDescription = activeZoneStateDescription
                    customActions = listOf(
                        audioCustomAccessibilityAction(toggleZoneActionLabel, performUiAudio) {
                            if (saving) {
                                false
                            } else {
                                onToggleZone(activeFocusedZone)
                                true
                            }
                        },
                        audioCustomAccessibilityAction(nextZoneActionLabel, performUiAudio) {
                            if (polygons.isEmpty()) {
                                false
                            } else {
                                val currentIndex = polygons.indexOfFirst { it.zone == activeFocusedZone }
                                    .coerceAtLeast(0)
                                onFocusedZoneChange(polygons[(currentIndex + 1) % polygons.size].zone)
                                true
                            }
                        },
                        audioCustomAccessibilityAction(previousZoneActionLabel, performUiAudio) {
                            if (polygons.isEmpty()) {
                                false
                            } else {
                                val currentIndex = polygons.indexOfFirst { it.zone == activeFocusedZone }
                                    .coerceAtLeast(0)
                                onFocusedZoneChange(polygons[(currentIndex - 1 + polygons.size) % polygons.size].zone)
                                true
                            }
                        },
                    )
                }
                .pointerInput(state.activeView, state.hiddenZones, saving) {
                    detectTapGestures { offset ->
                        if (saving || size.width <= 0 || size.height <= 0) return@detectTapGestures
                        val normX = offset.x / size.width.toFloat()
                        val normY = offset.y / size.height.toFloat()
                        val hitZone = SecondLifeAlphaZoneMap.hitTestBodyMap(
                            view = state.activeView,
                            normX = normX,
                            normY = normY,
                        )
                        if (hitZone != null) {
                            LinkpointUiAudio.performToggle(
                                performUiAudio,
                                checked = hitZone !in state.hiddenZones,
                            )
                            onFocusedZoneChange(hitZone)
                            onToggleZone(hitZone)
                        }
                    }
                },
        ) {
            val w = size.width
            val h = size.height

            // Subtle dashed center symmetry axis
            drawLine(
                color = axisColor,
                start = Offset(w * 0.5f, h * 0.025f),
                end = Offset(w * 0.5f, h * 0.975f),
                strokeWidth = 1.dp.toPx(),
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 5.dp.toPx())),
            )

            val hatchStep = 9.dp.toPx()
            val hatchStrokeWidth = 1.5.dp.toPx()

            for (entry in polygons) {
                val isHidden = entry.zone in state.hiddenZones
                val path = Path().apply {
                    val pts = entry.polygon.points
                    moveTo(pts[0].u * w, pts[0].v * h)
                    for (i in 1 until pts.size) {
                        lineTo(pts[i].u * w, pts[i].v * h)
                    }
                    close()
                }
                if (isHidden) {
                    drawPath(path = path, color = hiddenFill)
                    clipPath(path) {
                        var x = -h
                        while (x < w + h) {
                            drawLine(
                                color = hiddenHatch,
                                start = Offset(x, 0f),
                                end = Offset(x + h, h),
                                strokeWidth = hatchStrokeWidth,
                            )
                            x += hatchStep
                        }
                    }
                    drawPath(
                        path = path,
                        color = hiddenStroke,
                        style = Stroke(width = 1.75.dp.toPx()),
                    )
                } else {
                    drawPath(path = path, color = visibleFill)
                    drawPath(
                        path = path,
                        color = visibleStroke,
                        style = Stroke(width = 1.25.dp.toPx()),
                    )
                }
            }

            if (isCanvasFocused || isCanvasCaptured) {
                val focusedEntry = polygons.firstOrNull { it.zone == activeFocusedZone }
                if (focusedEntry != null) {
                    val focusPath = Path().apply {
                        val pts = focusedEntry.polygon.points
                        moveTo(pts[0].u * w, pts[0].v * h)
                        for (i in 1 until pts.size) {
                            lineTo(pts[i].u * w, pts[i].v * h)
                        }
                        close()
                    }
                    drawPath(
                        path = focusPath,
                        color = focusCursorHalo,
                        style = Stroke(width = 5.dp.toPx(), join = StrokeJoin.Round),
                    )
                    drawPath(
                        path = focusPath,
                        color = focusCursorRing,
                        style = Stroke(width = 2.5.dp.toPx(), join = StrokeJoin.Round),
                    )
                }
            }
        }
    }
}

@Composable
private fun AlphaBodyMapConfirmSaveDialog(
    host: ViewerHost,
    context: android.content.Context,
    scope: kotlinx.coroutines.CoroutineScope,
    state: AlphaBodyMapState,
    isConnected: Boolean,
    saving: Boolean,
    checkingQuote: Boolean,
    quotedUnitFee: Int?,
    wearableNameDraft: String,
    defaultWearableName: String,
    overwriteWornAlpha: Boolean,
    modifiableWornAlpha: WornWearable?,
    modifiedChannels: Collection<AlphaMaskChannel>,
    uncachedModifiedChannels: Collection<AlphaMaskChannel>,
    validCachedUploads: Map<AlphaMaskChannel, UUID>,
    channelSummaryText: String,
    cachedChannelSummaryText: String,
    uncachedChannelSummaryText: String,
    uploadedChannelCache: Map<AlphaMaskChannel, CachedAlphaChannelUpload>,
    previewDispatcher: CoroutineDispatcher,
    fetchWornWearableAction: suspend (UUID) -> LLWearable?,
    fetchTextureAction: suspend (UUID, Int) -> TextureData?,
    uploadTextureAction: suspend (String, ByteArray) -> UploadedAssetResult,
    saveWearableInPlaceAction: suspend (LLWearable, UUID) -> UUID,
    saveWearableAsCopyAction: suspend (LLWearable, String, Boolean) -> WornWearable,
    requestUploadQuoteAction: suspend (String) -> AssetUploadQuote?,
    onClearAlphaPreviewMasks: () -> Unit,
    onSaved: (String) -> Unit,
    onDismissSheet: () -> Unit,
    onDismissDialog: () -> Unit,
    onSavingChange: (Boolean) -> Unit,
    onSaveErrorChange: (String?) -> Unit,
    onWearableNameDraftChange: (String) -> Unit,
    onOverwriteWornAlphaChange: (Boolean) -> Unit,
    onCheckingQuoteChange: (Boolean) -> Unit,
    onQuotedUnitFeeChange: (Int?) -> Unit,
    onUploadedChannelCacheChange: (Map<AlphaMaskChannel, CachedAlphaChannelUpload>) -> Unit,
) {
    val look = LocalLinkpointLook.current
    val unitFee = quotedUnitFee ?: DEFAULT_ESTIMATED_TEXTURE_UPLOAD_FEE_LINDENS
    val totalFee = unitFee * uncachedModifiedChannels.size
    ThemedDialog(
        title = stringResource(UiComponentsR.string.alpha_body_map_confirm_title),
        onDismissRequest = {
            if (!saving) {
                onDismissDialog()
            }
        },
        confirmButton = {
            ThemedButton(
                enabled = !saving && isConnected && modifiedChannels.isNotEmpty(),
                onClick = {
                    val chosenName = wearableNameDraft.trim().ifBlank { defaultWearableName }.take(63)
                    val targetOverwrite = if (overwriteWornAlpha) modifiableWornAlpha else null
                    val saveState = state
                    val channelsForSave = saveState.modifiedChannels()
                    onDismissDialog()
                    onSavingChange(true)
                    onSaveErrorChange(null)
                    scope.launch {
                        try {
                            val existingWearable = if (targetOverwrite != null) {
                                val fetched = fetchWornWearableAction(targetOverwrite.itemId)
                                if (fetched == null) {
                                    onSaveErrorChange(context.getString(UiComponentsR.string.alpha_body_map_overwrite_fetch_failed))
                                    return@launch
                                }
                                fetched
                            } else {
                                null
                            }
                            val preservedInvisibleByChannel = LinkedHashMap<AlphaMaskChannel, UUID>()
                            val baseTextureIdByChannel = LinkedHashMap<AlphaMaskChannel, UUID?>()
                            for (channel in channelsForSave) {
                                val existingTexId = existingWearable?.textures?.get(channel.teIndex)
                                if (existingTexId != null && AvatarTextureSlots.isInvisibleTexture(existingTexId)) {
                                    preservedInvisibleByChannel[channel] = existingTexId
                                } else if (existingTexId != null &&
                                    !AvatarTextureSlots.isUnsetTexture(existingTexId) &&
                                    !AvatarTextureSlots.isBomSentinel(existingTexId)
                                ) {
                                    baseTextureIdByChannel[channel] = existingTexId
                                } else {
                                    baseTextureIdByChannel[channel] = null
                                }
                            }
                            val fingerprintsByChannel = channelsForSave.associateWith { channel ->
                                saveState.channelMaskFingerprint(channel)
                            }
                            var activeCache = uploadedChannelCache
                            val channelsToUpload = channelsForSave.filterTo(LinkedHashSet()) { channel ->
                                if (channel in preservedInvisibleByChannel) return@filterTo false
                                val cached = activeCache[channel]
                                val expectedBaseId = baseTextureIdByChannel[channel]
                                cached == null ||
                                    cached.fingerprint != fingerprintsByChannel[channel] ||
                                    cached.baseTextureId != expectedBaseId
                            }
                            val encodedByChannel = if (channelsToUpload.isEmpty()) {
                                emptyMap()
                            } else {
                                val encoded = withContext(previewDispatcher) {
                                    val existingRgbaByChannel = LinkedHashMap<AlphaMaskChannel, ByteArray>()
                                    for (channel in channelsToUpload) {
                                        val baseTextureId = baseTextureIdByChannel[channel] ?: continue
                                        val encodeDim = AlphaMaskRasterizer.encodeDimensionForChannel(
                                            channel = channel,
                                            size = AlphaMaskRasterizer.DEFAULT_UPLOAD_SIZE,
                                        )
                                        val decoded = fetchTextureAction(baseTextureId, encodeDim)
                                            ?: return@withContext null
                                        val normalized = AlphaMaskRasterizer.normalizeTextureDataToRgbaTopDown(
                                            data = decoded,
                                            targetSize = encodeDim,
                                        ) ?: return@withContext null
                                        existingRgbaByChannel[channel] = normalized
                                    }
                                    AlphaMaskRasterizer.encodeModifiedMasksToJ2k(
                                        state = saveState,
                                        size = AlphaMaskRasterizer.DEFAULT_UPLOAD_SIZE,
                                        channels = channelsToUpload,
                                        existingChannelRgbaByChannel = existingRgbaByChannel,
                                    )
                                }
                                if (encoded == null) {
                                    onSaveErrorChange(context.getString(UiComponentsR.string.alpha_body_map_overwrite_fetch_failed))
                                    return@launch
                                }
                                encoded
                            }
                            val uploadedByTeIndex = LinkedHashMap<Int, UUID>(channelsForSave.size)
                            for (channel in channelsForSave) {
                                val preservedInvisible = preservedInvisibleByChannel[channel]
                                if (preservedInvisible != null) {
                                    uploadedByTeIndex[channel.teIndex] = preservedInvisible
                                    continue
                                }
                                val fingerprint = fingerprintsByChannel.getValue(channel)
                                val expectedBaseId = baseTextureIdByChannel[channel]
                                val cached = activeCache[channel]
                                if (cached != null &&
                                    cached.fingerprint == fingerprint &&
                                    cached.baseTextureId == expectedBaseId
                                ) {
                                    uploadedByTeIndex[channel.teIndex] = cached.assetId
                                } else {
                                    val j2kBytes = encodedByChannel.getValue(channel)
                                    val texName = "${chosenName.take(45)}_${channel.name.lowercase()}"
                                    val uploaded = uploadTextureAction(texName, j2kBytes)
                                    activeCache = activeCache + (
                                        channel to CachedAlphaChannelUpload(
                                            fingerprint = fingerprint,
                                            baseTextureId = expectedBaseId,
                                            overwriteTargetItemId = targetOverwrite?.itemId,
                                            assetId = uploaded.assetId,
                                        )
                                        )
                                    onUploadedChannelCacheChange(activeCache)
                                    uploadedByTeIndex[channel.teIndex] = uploaded.assetId
                                }
                            }
                            val ownerId = host.session.selfId ?: WearablePermissions.NULL_UUID
                            val wearable = AlphaMaskRasterizer.buildAlphaWearable(
                                name = chosenName,
                                uploadedTextureIdsByTeIndex = uploadedByTeIndex,
                                ownerId = ownerId,
                                existingWearable = existingWearable,
                            )
                            if (targetOverwrite != null) {
                                val _ = saveWearableInPlaceAction(wearable, targetOverwrite.itemId)
                            } else {
                                val _ = saveWearableAsCopyAction(wearable, chosenName, false)
                            }
                            onUploadedChannelCacheChange(emptyMap())
                            onClearAlphaPreviewMasks()
                            onSaved(chosenName)
                            onDismissSheet()
                        } catch (ce: CancellationException) {
                            throw ce
                        } catch (e: Throwable) {
                            onSaveErrorChange(e.toUserFacingError(context))
                        } finally {
                            onSavingChange(false)
                        }
                    }
                },
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("alpha_body_map_confirm_upload"),
            ) {
                Text(stringResource(UiComponentsR.string.alpha_body_map_confirm_upload_action))
            }
        },
        dismissButton = {
            ThemedButton(
                variant = ThemedButtonVariant.TEXT,
                enabled = !saving,
                onClick = onDismissDialog,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("alpha_body_map_confirm_cancel"),
            ) {
                Text(stringResource(ViewerResourceBridge.stringResByName("settings_cache_settings_cancel")))
            }
        },
    ) {
        val frostedCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(look.densityTokens.listSpacing),
        ) {
            ThemedTextField(
                value = wearableNameDraft,
                onValueChange = { onWearableNameDraftChange(it.take(63)) },
                label = { Text(stringResource(UiComponentsR.string.alpha_body_map_wearable_name_label)) },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .worldTextInputFocus(host.worldInput)
                    .testTag("alpha_body_map_name_input"),
            )
            Text(
                text = stringResource(UiComponentsR.string.alpha_body_map_upload_channels_label, channelSummaryText),
                style = MaterialTheme.typography.bodyMedium,
                color = frostedCs.onSurface,
                modifier = Modifier.testTag("alpha_body_map_confirm_channels"),
            )
            if (validCachedUploads.isNotEmpty()) {
                Text(
                    text = stringResource(
                        UiComponentsR.string.alpha_body_map_upload_cached_channels,
                        cachedChannelSummaryText,
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = frostedCs.onSurfaceVariant,
                    modifier = Modifier.testTag("alpha_body_map_confirm_cached_channels"),
                )
            }
            val activeQuoteStatus = if (checkingQuote) {
                stringResource(UiComponentsR.string.alpha_body_map_upload_cost_loading)
            } else if (uncachedModifiedChannels.isEmpty()) {
                stringResource(UiComponentsR.string.alpha_body_map_upload_cost_reused)
            } else {
                stringResource(
                    UiComponentsR.string.alpha_body_map_upload_cost_summary,
                    totalFee,
                    uncachedChannelSummaryText,
                )
            }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .linkpointPoliteStatus(announcement = activeQuoteStatus, mergeDescendants = true)
                    .testTag("alpha_body_map_confirm_cost_status"),
            ) {
                if (checkingQuote) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(look.densityTokens.listSpacing),
                    ) {
                        CrystalLoader(modifier = Modifier.size(16.dp), variant = CrystalLoaderVariant.Inline)
                        Text(
                            text = activeQuoteStatus,
                            style = MaterialTheme.typography.bodySmall,
                            color = frostedCs.onSurfaceVariant,
                        )
                    }
                } else {
                    Text(
                        text = activeQuoteStatus,
                        style = MaterialTheme.typography.labelLarge,
                        color = frostedCs.primary,
                        modifier = Modifier.testTag("alpha_body_map_confirm_cost"),
                    )
                }
            }

            if (modifiableWornAlpha != null) {
                FlowRow(
                    modifier = Modifier
                        .fillMaxWidth()
                        .selectableGroup()
                        .testTag("alpha_body_map_save_mode_group"),
                    horizontalArrangement = Arrangement.spacedBy(look.densityTokens.listSpacing),
                    verticalArrangement = Arrangement.spacedBy(look.densityTokens.listSpacing),
                ) {
                    ThemedChip(
                        selected = !overwriteWornAlpha,
                        role = Role.RadioButton,
                        labelMaxLines = 2,
                        onClick = { onOverwriteWornAlphaChange(false) },
                        label = stringResource(UiComponentsR.string.alpha_body_map_save_mode_new_copy),
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("alpha_body_map_mode_new_copy"),
                    )
                    ThemedChip(
                        selected = overwriteWornAlpha,
                        role = Role.RadioButton,
                        labelMaxLines = 2,
                        onClick = {
                            onOverwriteWornAlphaChange(true)
                            if (quotedUnitFee == null && !checkingQuote) {
                                scope.launch {
                                    onCheckingQuoteChange(true)
                                    try {
                                        val quote = requestUploadQuoteAction("alpha_mask_quote")
                                        onQuotedUnitFeeChange(quote?.uploadPrice)
                                    } finally {
                                        onCheckingQuoteChange(false)
                                    }
                                }
                            }
                        },
                        label = stringResource(
                            UiComponentsR.string.alpha_body_map_save_mode_overwrite,
                            modifiableWornAlpha.name,
                        ),
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("alpha_body_map_mode_overwrite"),
                    )
                }
            }
        }
    }
}

private fun AlphaQuickPreset.labelRes(): Int = when (this) {
    AlphaQuickPreset.HIDE_FEET -> ViewerResourceBridge.stringResByName("alpha_body_map_preset_hide_feet", "Hide Feet")
    AlphaQuickPreset.HIDE_LEGS -> ViewerResourceBridge.stringResByName("alpha_body_map_preset_hide_legs", "Hide Legs")
    AlphaQuickPreset.HIDE_TORSO -> ViewerResourceBridge.stringResByName("alpha_body_map_preset_hide_torso", "Hide Torso")
    AlphaQuickPreset.HIDE_ARMS -> UiComponentsR.string.alpha_body_map_preset_hide_arms
    AlphaQuickPreset.CLEAR_ALL -> UiComponentsR.string.alpha_body_map_preset_clear_all
}

private fun AlphaBodyView.labelRes(): Int = when (this) {
    AlphaBodyView.FRONT -> ViewerResourceBridge.stringResByName("alpha_body_map_view_front", "Front")
    AlphaBodyView.BACK -> ViewerResourceBridge.stringResByName("alpha_body_map_view_back", "Back")
}

private fun AlphaMaskChannel.labelRes(): Int = when (this) {
    AlphaMaskChannel.HEAD -> UiComponentsR.string.alpha_body_map_channel_head
    AlphaMaskChannel.UPPER -> UiComponentsR.string.alpha_body_map_channel_upper
    AlphaMaskChannel.LOWER -> UiComponentsR.string.alpha_body_map_channel_lower
    AlphaMaskChannel.EYES -> ViewerResourceBridge.stringResByName("alpha_body_map_channel_eyes", "Eyes Alpha")
    AlphaMaskChannel.HAIR -> UiComponentsR.string.alpha_body_map_channel_hair
}

private fun AlphaBodyZone.labelRes(): Int = when (this) {
    AlphaBodyZone.HEAD -> ViewerResourceBridge.stringResByName("alpha_body_map_zone_head", "Head")
    AlphaBodyZone.NECK -> UiComponentsR.string.alpha_body_map_zone_neck
    AlphaBodyZone.CHEST -> UiComponentsR.string.alpha_body_map_zone_chest
    AlphaBodyZone.ABDOMEN -> UiComponentsR.string.alpha_body_map_zone_abdomen
    AlphaBodyZone.BACK -> UiComponentsR.string.alpha_body_map_zone_back
    AlphaBodyZone.PELVIS -> UiComponentsR.string.alpha_body_map_zone_pelvis
    AlphaBodyZone.SHOULDER_L -> UiComponentsR.string.alpha_body_map_zone_shoulder_left
    AlphaBodyZone.SHOULDER_R -> UiComponentsR.string.alpha_body_map_zone_shoulder_right
    AlphaBodyZone.UPPER_ARM_L -> UiComponentsR.string.alpha_body_map_zone_upper_arm_left
    AlphaBodyZone.UPPER_ARM_R -> UiComponentsR.string.alpha_body_map_zone_upper_arm_right
    AlphaBodyZone.FOREARM_L -> UiComponentsR.string.alpha_body_map_zone_forearm_left
    AlphaBodyZone.FOREARM_R -> UiComponentsR.string.alpha_body_map_zone_forearm_right
    AlphaBodyZone.HAND_L -> UiComponentsR.string.alpha_body_map_zone_hand_left
    AlphaBodyZone.HAND_R -> UiComponentsR.string.alpha_body_map_zone_hand_right
    AlphaBodyZone.THIGH_L -> UiComponentsR.string.alpha_body_map_zone_thigh_left
    AlphaBodyZone.THIGH_R -> UiComponentsR.string.alpha_body_map_zone_thigh_right
    AlphaBodyZone.CALF_L -> UiComponentsR.string.alpha_body_map_zone_calf_left
    AlphaBodyZone.CALF_R -> UiComponentsR.string.alpha_body_map_zone_calf_right
    AlphaBodyZone.FOOT_L -> UiComponentsR.string.alpha_body_map_zone_foot_left
    AlphaBodyZone.FOOT_R -> UiComponentsR.string.alpha_body_map_zone_foot_right
}
