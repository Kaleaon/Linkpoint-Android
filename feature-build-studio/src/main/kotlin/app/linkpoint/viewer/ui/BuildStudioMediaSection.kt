package app.linkpoint.viewer.ui

import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.core.scene.MediaEntry
import app.linkpoint.core.scene.ObjectMedia
import app.linkpoint.core.scene.ObjectMediaPlayback
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.TextureEntry
import app.linkpoint.viewer.input.WorldInputController
import app.linkpoint.viewer.theme.ContainerTone
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.themedBorderTint
import app.linkpoint.viewer.theme.themedSubtleContainerTint
import app.linkpoint.viewer.ui.components.CapabilityTechnicalDetailsDisclosure
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedDividerStyle
import app.linkpoint.viewer.ui.components.ThemedEntityIconButton
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.audioClickable
import app.linkpoint.viewer.ui.components.linkpointExpandableState
import app.linkpoint.viewer.ui.components.resolveThemedCardRuleAwareHorizontalPadding
import app.linkpoint.viewer.ui.components.themedBorder
import app.linkpoint.viewer.ui.components.themedInteractiveState
import app.linkpoint.viewer.ui.components.viewerStringResource
import app.linkpoint.viewer.ui.components.worldTextInputFocus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import app.linkpoint.feature.buildstudio.R as BuildStudioR

@Composable
fun BuildStudioMediaSection(
    backend: BuildMutationBackend,
    liveObject: SimObject,
    faceIdx: Int,
    faceCount: Int,
    textureEntry: TextureEntry,
    capabilities: Map<String, String>,
    isConnected: Boolean = backend.canMutate,
    canModifyObject: Boolean,
    readOnlyMsg: String,
    materialEnv: BuildMaterialEnvironment = BuildMaterialEnvironment.Offline(),
    onTextureEntryUpdated: (TextureEntry, TextureEntry) -> Unit,
    onStatus: (String, Boolean) -> Unit,
    onSceneVersionRefresh: () -> Unit,
    onBufferedEditsDirtyChange: (Boolean) -> Unit = {},
    resetRevision: Int = 0,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val hasObjectMediaCap = remember(capabilities, backend.isLiveSession) {
        !backend.isLiveSession || BuildStudioTextureLogic.hasObjectMediaCapability(capabilities)
    }
    val inspectedEntry = remember(liveObject.localId, liveObject.mediaEntries, faceIdx, faceCount) {
        BuildStudioTextureLogic.resolveInspectionMediaEntry(faceIdx, liveObject.mediaEntries, faceCount)
    }
    val hasActiveMedia = remember(liveObject.localId, liveObject.mediaEntries, textureEntry, faceIdx, faceCount) {
        BuildStudioTextureLogic.hasMediaOnTargetFaces(faceIdx, liveObject.mediaEntries, textureEntry, faceCount)
    }
    val targetFaceLabel = remember(faceIdx, faceCount, context) {
        BuildStudioTextureLogic.formatTargetFaceLabel(faceIdx, faceCount).asString(context)
    }

    var homeUrl by remember(liveObject.localId, faceIdx, inspectedEntry, resetRevision) {
        mutableStateOf(inspectedEntry?.homeUrl.orEmpty())
    }
    var widthText by remember(liveObject.localId, faceIdx, inspectedEntry, resetRevision) {
        mutableStateOf((inspectedEntry?.widthPx ?: ObjectMediaPlayback.DEFAULT_TEXTURE_SIZE).toString())
    }
    var heightText by remember(liveObject.localId, faceIdx, inspectedEntry, resetRevision) {
        mutableStateOf((inspectedEntry?.heightPx ?: ObjectMediaPlayback.DEFAULT_TEXTURE_SIZE).toString())
    }
    var autoPlay by remember(liveObject.localId, faceIdx, inspectedEntry, resetRevision) {
        mutableStateOf(inspectedEntry?.autoPlay ?: false)
    }
    var autoLoop by remember(liveObject.localId, faceIdx, inspectedEntry, resetRevision) {
        mutableStateOf(inspectedEntry?.autoLoop ?: false)
    }
    var autoScale by remember(liveObject.localId, faceIdx, inspectedEntry, resetRevision) {
        mutableStateOf(inspectedEntry?.autoScale ?: true)
    }
    var autoZoom by remember(liveObject.localId, faceIdx, inspectedEntry, resetRevision) {
        mutableStateOf(inspectedEntry?.autoZoom ?: false)
    }
    var firstClickInteract by remember(liveObject.localId, faceIdx, inspectedEntry, resetRevision) {
        mutableStateOf(inspectedEntry?.firstClickInteract ?: false)
    }
    var controlsStyle by remember(liveObject.localId, faceIdx, inspectedEntry, resetRevision) {
        mutableIntStateOf(inspectedEntry?.controls ?: ObjectMedia.CONTROLS_STANDARD)
    }
    var permsInteract by remember(liveObject.localId, faceIdx, inspectedEntry, resetRevision) {
        mutableIntStateOf(inspectedEntry?.permsInteract ?: ObjectMediaPlayback.PERM_ALL)
    }
    var permsControl by remember(liveObject.localId, faceIdx, inspectedEntry, resetRevision) {
        mutableIntStateOf(inspectedEntry?.permsControl ?: ObjectMediaPlayback.PERM_ALL)
    }
    var whitelistEnable by remember(liveObject.localId, faceIdx, inspectedEntry, resetRevision) {
        mutableStateOf(inspectedEntry?.whitelistEnable ?: false)
    }
    var whitelistEntries by remember(liveObject.localId, faceIdx, inspectedEntry, resetRevision) {
        mutableStateOf(inspectedEntry?.whitelist.orEmpty())
    }
    var newWhitelistPattern by remember(liveObject.localId, faceIdx, resetRevision) { mutableStateOf("") }

    val hasMediaDraftEdits = hasBufferedMediaEdits(
        baselineEntry = inspectedEntry,
        homeUrl = homeUrl,
        widthText = widthText,
        heightText = heightText,
        autoPlay = autoPlay,
        autoLoop = autoLoop,
        autoScale = autoScale,
        autoZoom = autoZoom,
        firstClickInteract = firstClickInteract,
        controlsStyle = controlsStyle,
        permsInteract = permsInteract,
        permsControl = permsControl,
        whitelistEnable = whitelistEnable,
        whitelistEntries = whitelistEntries,
        newWhitelistPattern = newWhitelistPattern,
    )
    LaunchedEffect(hasMediaDraftEdits) {
        onBufferedEditsDirtyChange(hasMediaDraftEdits)
    }
    DisposableEffect(liveObject.localId, faceIdx) {
        onDispose { onBufferedEditsDirtyChange(false) }
    }

    var permissionsExpanded by remember(liveObject.localId) { mutableStateOf(false) }
    var whitelistExpanded by remember(liveObject.localId) { mutableStateOf(false) }
    var showRemoveConfirm by remember(liveObject.localId, faceIdx) { mutableStateOf(false) }
    var commitInFlight by remember(liveObject.localId) { mutableStateOf(false) }
    var validationError by remember(liveObject.localId, faceIdx) { mutableStateOf<String?>(null) }
    var urlError by remember(liveObject.localId, faceIdx) { mutableStateOf<String?>(null) }
    var sizeError by remember(liveObject.localId, faceIdx) { mutableStateOf<String?>(null) }

    val capabilityUnavailableMsg = stringResource(BuildStudioR.string.world_build_studio_media_capability_unavailable)
    val invalidUrlMsg = viewerStringResource("world_build_studio_media_invalid_url_error", "Enter a valid http:// or https:// URL.")
    val invalidSizeMsg = viewerStringResource("world_build_studio_media_invalid_size_error", "Width and Height must be integers between 0 and 2048 px.")

    val unavailableReason: String? = when {
        !isConnected -> backend.disconnectedMessage
        !canModifyObject -> readOnlyMsg
        !hasObjectMediaCap -> capabilityUnavailableMsg
        else -> null
    }
    val authoringEnabled = BuildStudioTextureLogic.canAuthorMedia(
        isConnected = isConnected,
        canModifyObject = canModifyObject,
        hasObjectMediaCap = hasObjectMediaCap,
        inFlight = commitInFlight,
    )
    val alignEnabled = isConnected && canModifyObject && !commitInFlight

    if (unavailableReason != null) {
        MediaErrorBanner(
            message = unavailableReason,
            testTag = "build_media_unavailable_banner",
            missingCapability = if (isConnected && canModifyObject && !hasObjectMediaCap) "ObjectMedia" else null,
        )
    }
    validationError?.let { err ->
        MediaErrorBanner(
            message = err,
            testTag = "build_media_validation_error",
        )
    }

    BuildStudioMediaSummaryCard(
        inspectedEntry = inspectedEntry,
        hasActiveMedia = hasActiveMedia,
        targetFaceLabel = targetFaceLabel,
        authoringEnabled = authoringEnabled,
        alignEnabled = alignEnabled,
        onApply = {
            val trimmedUrl = homeUrl.trim()
            if (!BuildStudioTextureLogic.isValidMediaUrl(trimmedUrl)) {
                validationError = invalidUrlMsg
                urlError = invalidUrlMsg
                sizeError = null
                onStatus(invalidUrlMsg, true)
                return@BuildStudioMediaSummaryCard
            }
            val sizeValidation = BuildStudioTextureLogic.validateMediaPixelSize(widthText, heightText)
            if (!sizeValidation.isValid || sizeValidation.widthPx == null || sizeValidation.heightPx == null) {
                validationError = invalidSizeMsg
                urlError = null
                sizeError = invalidSizeMsg
                onStatus(invalidSizeMsg, true)
                return@BuildStudioMediaSummaryCard
            }
            validationError = null
            urlError = null
            sizeError = null
            val nextCurrentUrl = if (
                inspectedEntry != null &&
                inspectedEntry.homeUrl == trimmedUrl &&
                inspectedEntry.currentUrl.isNotBlank()
            ) {
                inspectedEntry.currentUrl
            } else {
                trimmedUrl
            }
            val nextEntry = MediaEntry(
                homeUrl = trimmedUrl,
                currentUrl = nextCurrentUrl,
                autoLoop = autoLoop,
                autoPlay = autoPlay,
                autoScale = autoScale,
                autoZoom = autoZoom,
                controls = controlsStyle,
                widthPx = sizeValidation.widthPx ?: 0,
                heightPx = sizeValidation.heightPx ?: 0,
                altImageEnable = inspectedEntry?.altImageEnable ?: false,
                firstClickInteract = firstClickInteract,
                whitelistEnable = whitelistEnable,
                whitelist = whitelistEntries,
                permsInteract = permsInteract,
                permsControl = permsControl,
            )
            val targetFaces = BuildStudioTextureLogic.resolveTargetFaces(faceIdx, faceCount)
            val prevTe = textureEntry
            scope.launch {
                commitInFlight = true
                try {
                    val result = backend.updateObjectMedia(
                        localId = liveObject.localId,
                        faceIndices = targetFaces,
                        entry = nextEntry,
                    )
                    result
                        .onSuccess {
                            homeUrl = trimmedUrl
                            newWhitelistPattern = ""
                            onBufferedEditsDirtyChange(false)
                            val updatedTe = backend.scene.get(liveObject.localId)?.textures
                            if (updatedTe != null) {
                                onTextureEntryUpdated(prevTe, updatedTe)
                            }
                            onSceneVersionRefresh()
                            onStatus(
                                context.getString(BuildStudioR.string.world_build_studio_media_status_applied, targetFaceLabel),
                                false,
                            )
                        }.onFailure { err ->
                            onStatus(
                                context.getString(
                                    BuildStudioR.string.world_build_studio_media_status_apply_failed,
                                    err.toUserFacingError(
                                        context,
                                        fallbackMessage = capabilityUnavailableMsg,
                                        logTag = "BuildStudioMediaSection",
                                    ),
                                ),
                                true,
                            )
                        }
                } catch (e: CancellationException) {
                    throw e
                } finally {
                    commitInFlight = false
                }
            }
        },
        onAlignUv = {
            val sizeValidation = BuildStudioTextureLogic.validateMediaPixelSize(widthText, heightText)
            if (!sizeValidation.isValid || sizeValidation.widthPx == null || sizeValidation.heightPx == null) {
                validationError = invalidSizeMsg
                sizeError = invalidSizeMsg
                onStatus(invalidSizeMsg, true)
                return@BuildStudioMediaSummaryCard
            }
            validationError = null
            sizeError = null
            val alignment = BuildStudioTextureLogic.computeMediaUvAlignment(
                widthPx = sizeValidation.widthPx ?: 0,
                heightPx = sizeValidation.heightPx ?: 0,
            )
            val alignedTe = BuildStudioTextureLogic.applyMediaUvAlignmentToEntry(
                entry = textureEntry,
                faceIdx = faceIdx,
                alignment = alignment,
                faceCount = faceCount,
            )
            if (backend.updateObjectTextureEntry(liveObject.localId, alignedTe, onError = { onStatus(it, true) })) {
                onTextureEntryUpdated(textureEntry, alignedTe)
                onSceneVersionRefresh()
                onStatus(
                    context.getString(BuildStudioR.string.world_build_studio_media_status_aligned, targetFaceLabel),
                    false,
                )
            }
        },
        onRequestRemove = { showRemoveConfirm = true },
    )

    BuildStudioMediaGeneralControls(
        worldInput = materialEnv.worldInput,
        authoringEnabled = authoringEnabled,
        homeUrl = homeUrl,
        currentUrl = inspectedEntry?.currentUrl,
        widthText = widthText,
        heightText = heightText,
        urlError = urlError,
        sizeError = sizeError,
        autoPlay = autoPlay,
        autoLoop = autoLoop,
        autoScale = autoScale,
        autoZoom = autoZoom,
        firstClickInteract = firstClickInteract,
        onHomeUrlChange = {
            homeUrl = it
            urlError = null
            validationError = null
        },
        onWidthChange = {
            widthText = it
            sizeError = null
            validationError = null
        },
        onHeightChange = {
            heightText = it
            sizeError = null
            validationError = null
        },
        onSelectPreset = { w, h ->
            widthText = w.toString()
            heightText = h.toString()
            sizeError = null
            validationError = null
        },
        onAutoPlayChange = { autoPlay = it },
        onAutoLoopChange = { autoLoop = it },
        onAutoScaleChange = { autoScale = it },
        onAutoZoomChange = { autoZoom = it },
        onFirstClickInteractChange = { firstClickInteract = it },
    )

    BuildStudioMediaPermissionsAccordion(
        expanded = permissionsExpanded,
        authoringEnabled = authoringEnabled,
        controlsStyle = controlsStyle,
        permsInteract = permsInteract,
        permsControl = permsControl,
        onToggleExpanded = { permissionsExpanded = !permissionsExpanded },
        onControlsStyleChange = { controlsStyle = it },
        onToggleInteractBit = { bit ->
            permsInteract = BuildStudioTextureLogic.togglePermissionBit(permsInteract, bit)
        },
        onToggleControlBit = { bit ->
            permsControl = BuildStudioTextureLogic.togglePermissionBit(permsControl, bit)
        },
    )

    BuildStudioMediaWhitelistAccordion(
        worldInput = materialEnv.worldInput,
        expanded = whitelistExpanded,
        authoringEnabled = authoringEnabled,
        whitelistEnable = whitelistEnable,
        whitelistEntries = whitelistEntries,
        newPattern = newWhitelistPattern,
        onToggleExpanded = { whitelistExpanded = !whitelistExpanded },
        onWhitelistEnableChange = { whitelistEnable = it },
        onNewPatternChange = { newWhitelistPattern = it },
        onAddPattern = {
            val trimmed = newWhitelistPattern.trim()
            if (trimmed.isNotEmpty() && trimmed !in whitelistEntries) {
                whitelistEntries = whitelistEntries + trimmed
            }
            newWhitelistPattern = ""
        },
        onRemovePattern = { idx ->
            whitelistEntries = whitelistEntries.filterIndexed { i, _ -> i != idx }
        },
    )

    if (showRemoveConfirm) {
        BuildStudioMediaRemoveConfirmDialog(
            targetFaceLabel = targetFaceLabel,
            authoringEnabled = authoringEnabled,
            onDismiss = { showRemoveConfirm = false },
            onConfirm = {
                showRemoveConfirm = false
                val targetFaces = BuildStudioTextureLogic.resolveTargetFaces(faceIdx, faceCount)
                val prevTe = textureEntry
                scope.launch {
                    commitInFlight = true
                    try {
                        val result = backend.updateObjectMedia(
                            localId = liveObject.localId,
                            faceIndices = targetFaces,
                            entry = null,
                        )
                        result
                            .onSuccess {
                                onBufferedEditsDirtyChange(false)
                                val updatedTe = backend.scene.get(liveObject.localId)?.textures
                                if (updatedTe != null) {
                                    onTextureEntryUpdated(prevTe, updatedTe)
                                }
                                onSceneVersionRefresh()
                                onStatus(
                                    context.getString(BuildStudioR.string.world_build_studio_media_status_removed, targetFaceLabel),
                                    false,
                                )
                            }.onFailure { err ->
                                onStatus(
                                    context.getString(
                                        BuildStudioR.string.world_build_studio_media_status_remove_failed,
                                        err.toUserFacingError(
                                            context,
                                            fallbackMessage = capabilityUnavailableMsg,
                                            logTag = "BuildStudioMediaSection",
                                        ),
                                    ),
                                    true,
                                )
                            }
                    } catch (e: CancellationException) {
                        throw e
                    } finally {
                        commitInFlight = false
                    }
                }
            },
        )
    }
}

@Composable
fun MediaErrorBanner(
    message: String,
    testTag: String,
    missingCapability: String? = null,
) {
    ThemedInlineStatusBanner(
        message = message,
        tone = StatusBadgeTone.ERROR,
        icon = null,
        textStyle = MaterialTheme.typography.labelMedium,
        bottomAction = missingCapability?.let { cap ->
            {
                CapabilityTechnicalDetailsDisclosure(
                    missingCapability = cap,
                    testTagPrefix = "build_media_capability_details",
                )
            }
        },
        modifier = Modifier.testTag(testTag),
    )
}

@Composable
private fun BuildStudioMediaSummaryCard(
    inspectedEntry: MediaEntry?,
    hasActiveMedia: Boolean,
    targetFaceLabel: String,
    authoringEnabled: Boolean,
    alignEnabled: Boolean,
    onApply: () -> Unit,
    onAlignUv: () -> Unit,
    onRequestRemove: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val spacing = LocalLinkpointLook.current.densityTokens.listSpacing
    val cardPadding = LocalLinkpointLook.current.densityTokens.cardPadding
    ThemedCard(
        containerColor = cs.surfaceContainerHigh,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("build_media_summary_card"),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier
                .fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(spacing),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(40.dp)
                        .clip(LocalLinkpointLook.current.tileShape)
                        .background(contentCs.themedSubtleContainerTint(ContainerTone.PRIMARY, alpha = 0.18f))
                        .themedBorder(color = contentCs.themedBorderTint(contentCs.primaryContainer, alpha = 0.45f), shape = LocalLinkpointLook.current.tileShape),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.World.PublicGlobe,
                        contentDescription = null,
                        tint = contentCs.primary,
                        modifier = Modifier.size(20.dp),
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    val summaryTitle = if (inspectedEntry != null) {
                        if (inspectedEntry.widthPx > 0 && inspectedEntry.heightPx > 0) {
                            stringResource(BuildStudioR.string.world_build_studio_media_active_title, inspectedEntry.widthPx, inspectedEntry.heightPx)
                        } else {
                            stringResource(BuildStudioR.string.world_build_studio_media_active_title_auto)
                        }
                    } else {
                        stringResource(BuildStudioR.string.world_build_studio_media_empty_title)
                    }
                    val summarySubtitle = if (inspectedEntry != null || hasActiveMedia) {
                        stringResource(BuildStudioR.string.world_build_studio_media_bound_subtitle, targetFaceLabel)
                    } else {
                        stringResource(BuildStudioR.string.world_build_studio_media_empty_subtitle, targetFaceLabel)
                    }
                    Text(
                        text = summaryTitle,
                        style = MaterialTheme.typography.titleSmall,
                        color = contentCs.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.testTag("build_media_summary_title"),
                    )
                    Text(
                        text = summarySubtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = contentCs.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.testTag("build_media_summary_subtitle"),
                    )
                }
            }

            ThemedFlowActionRow(
                horizontalSpacing = spacing,
                verticalSpacing = spacing,
            ) {
                ThemedButton(
                    enabled = authoringEnabled,
                    variant = ThemedButtonVariant.PRIMARY,
                    onClick = onApply,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("build_media_apply"),
                ) {
                    Text(stringResource(BuildStudioR.string.world_build_studio_media_apply))
                }
                ThemedButton(
                    enabled = alignEnabled,
                    variant = ThemedButtonVariant.OUTLINED,
                    onClick = onAlignUv,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("build_media_align_uv"),
                ) {
                    Text(stringResource(BuildStudioR.string.world_build_studio_media_align_uv))
                }
                ThemedButton(
                    enabled = authoringEnabled && hasActiveMedia,
                    variant = ThemedButtonVariant.OUTLINED,
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = contentCs.error),
                    onClick = onRequestRemove,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("build_media_remove"),
                ) {
                    Text(stringResource(BuildStudioR.string.world_build_studio_media_remove))
                }
            }
        }
    }
}

@Composable
private fun BuildStudioMediaGeneralControls(
    worldInput: WorldInputController?,
    authoringEnabled: Boolean,
    homeUrl: String,
    currentUrl: String?,
    widthText: String,
    heightText: String,
    urlError: String?,
    sizeError: String?,
    autoPlay: Boolean,
    autoLoop: Boolean,
    autoScale: Boolean,
    autoZoom: Boolean,
    firstClickInteract: Boolean,
    onHomeUrlChange: (String) -> Unit,
    onWidthChange: (String) -> Unit,
    onHeightChange: (String) -> Unit,
    onSelectPreset: (Int, Int) -> Unit,
    onAutoPlayChange: (Boolean) -> Unit,
    onAutoLoopChange: (Boolean) -> Unit,
    onAutoScaleChange: (Boolean) -> Unit,
    onAutoZoomChange: (Boolean) -> Unit,
    onFirstClickInteractChange: (Boolean) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val spacing = LocalLinkpointLook.current.densityTokens.listSpacing

    ThemedTextField(
        value = homeUrl,
        onValueChange = onHomeUrlChange,
        enabled = authoringEnabled,
        label = { Text(stringResource(BuildStudioR.string.world_build_studio_media_home_url)) },
        placeholder = { Text(viewerStringResource("world_build_studio_media_home_url_placeholder", "https://example.org")) },
        errorMessage = urlError,
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
        modifier = Modifier
            .fillMaxWidth()
            .then(if (worldInput != null) Modifier.worldTextInputFocus(worldInput) else Modifier)
            .testTag("build_media_home_url"),
    )

    ThemedSurface(
        containerColor = cs.surfaceContainerLow,
        shape = LocalLinkpointLook.current.tileShape,
        modifier = Modifier
            .fillMaxWidth()
            .semantics(mergeDescendants = true) {}
            .testTag("build_media_current_url"),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(
                    horizontal = resolveThemedCardRuleAwareHorizontalPadding(
                        look = LocalLinkpointLook.current,
                        defaultHorizontal = LocalLinkpointDensity.current.screenPadding,
                    ),
                    vertical = LocalLinkpointDensity.current.menuItemVerticalPadding,
                ),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
        ) {
            Text(
                text = stringResource(BuildStudioR.string.world_build_studio_media_current_url),
                style = MaterialTheme.typography.labelSmall,
                color = contentCs.onSurfaceVariant,
            )
            Text(
                text = currentUrl?.takeIf { it.isNotBlank() } ?: "—",
                style = MaterialTheme.typography.bodySmall,
                color = contentCs.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(spacing),
    ) {
        ThemedTextField(
            value = widthText,
            onValueChange = onWidthChange,
            enabled = authoringEnabled,
            label = { Text(stringResource(BuildStudioR.string.world_build_studio_media_width_px)) },
            errorMessage = sizeError,
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            modifier = Modifier
                .weight(1f)
                .then(if (worldInput != null) Modifier.worldTextInputFocus(worldInput) else Modifier)
                .testTag("build_media_width"),
        )
        ThemedTextField(
            value = heightText,
            onValueChange = onHeightChange,
            enabled = authoringEnabled,
            label = { Text(stringResource(BuildStudioR.string.world_build_studio_media_height_px)) },
            errorMessage = sizeError,
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            modifier = Modifier
                .weight(1f)
                .then(if (worldInput != null) Modifier.worldTextInputFocus(worldInput) else Modifier)
                .testTag("build_media_height"),
        )
    }

    val parsedW = widthText.trim().toIntOrNull()
    val parsedH = heightText.trim().toIntOrNull()
    FlowRow(
        modifier = Modifier.selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(spacing),
        verticalArrangement = Arrangement.spacedBy(spacing),
    ) {
        BuildStudioTextureLogic.MEDIA_RESOLUTION_PRESETS.forEach { (presetW, presetH) ->
            ThemedChip(
                selected = parsedW == presetW && parsedH == presetH,
                enabled = authoringEnabled,
                onClick = { onSelectPreset(presetW, presetH) },
                label = { Text("$presetW×$presetH") },
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("build_media_preset_${presetW}x$presetH"),
            )
        }
    }

    ThemedSurface(
        containerColor = cs.surfaceContainerHigh,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            ThemedSwitchRow(
                title = stringResource(BuildStudioR.string.world_build_studio_media_auto_play),
                checked = autoPlay,
                enabled = authoringEnabled,
                onCheckedChange = onAutoPlayChange,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .padding(
                        horizontal = resolveThemedCardRuleAwareHorizontalPadding(
                            look = LocalLinkpointLook.current,
                            defaultHorizontal = LocalLinkpointDensity.current.screenPadding,
                        ),
                    )
                    .testTag("build_media_auto_play"),
            )
            ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
            ThemedSwitchRow(
                title = stringResource(BuildStudioR.string.world_build_studio_media_auto_loop),
                checked = autoLoop,
                enabled = authoringEnabled,
                onCheckedChange = onAutoLoopChange,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .padding(
                        horizontal = resolveThemedCardRuleAwareHorizontalPadding(
                            look = LocalLinkpointLook.current,
                            defaultHorizontal = LocalLinkpointDensity.current.screenPadding,
                        ),
                    )
                    .testTag("build_media_auto_loop"),
            )
            ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
            ThemedSwitchRow(
                title = stringResource(BuildStudioR.string.world_build_studio_media_auto_scale),
                checked = autoScale,
                enabled = authoringEnabled,
                onCheckedChange = onAutoScaleChange,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .padding(
                        horizontal = resolveThemedCardRuleAwareHorizontalPadding(
                            look = LocalLinkpointLook.current,
                            defaultHorizontal = LocalLinkpointDensity.current.screenPadding,
                        ),
                    )
                    .testTag("build_media_auto_scale"),
            )
            ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
            ThemedSwitchRow(
                title = stringResource(BuildStudioR.string.world_build_studio_media_auto_zoom),
                checked = autoZoom,
                enabled = authoringEnabled,
                onCheckedChange = onAutoZoomChange,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .padding(
                        horizontal = resolveThemedCardRuleAwareHorizontalPadding(
                            look = LocalLinkpointLook.current,
                            defaultHorizontal = LocalLinkpointDensity.current.screenPadding,
                        ),
                    )
                    .testTag("build_media_auto_zoom"),
            )
            ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
            ThemedSwitchRow(
                title = stringResource(BuildStudioR.string.world_build_studio_media_first_click_interact),
                checked = firstClickInteract,
                enabled = authoringEnabled,
                onCheckedChange = onFirstClickInteractChange,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .padding(
                        horizontal = resolveThemedCardRuleAwareHorizontalPadding(
                            look = LocalLinkpointLook.current,
                            defaultHorizontal = LocalLinkpointDensity.current.screenPadding,
                        ),
                    )
                    .testTag("build_media_first_click_interact"),
            )
        }
    }
}

@Composable
private fun BuildStudioMediaPermissionsAccordion(
    expanded: Boolean,
    authoringEnabled: Boolean,
    controlsStyle: Int,
    permsInteract: Int,
    permsControl: Int,
    onToggleExpanded: () -> Unit,
    onControlsStyleChange: (Int) -> Unit,
    onToggleInteractBit: (Int) -> Unit,
    onToggleControlBit: (Int) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val spacing = LocalLinkpointLook.current.densityTokens.listSpacing
    val cardPadding = LocalLinkpointLook.current.densityTokens.cardPadding
    val controlsStyleLabel = if (controlsStyle == ObjectMedia.CONTROLS_MINI) {
        viewerStringResource("world_build_studio_media_controls_mini", "Mini")
    } else {
        viewerStringResource("world_build_studio_media_controls_standard", "Standard")
    }
    val interactSummaryLabel = formatMediaPermsSummary(permsInteract)

    ThemedSurface(
        containerColor = cs.surfaceContainerHigh,
        modifier = Modifier.fillMaxWidth(),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(modifier = Modifier.fillMaxWidth()) {
            val headerInteractionSource = remember { MutableInteractionSource() }
            val headerShape = if (expanded) RectangleShape else MaterialTheme.shapes.medium
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp)
                    .themedInteractiveState(
                        interactionSource = headerInteractionSource,
                        shape = headerShape,
                    )
                    .audioClickable(
                        interactionSource = headerInteractionSource,
                        indication = LocalIndication.current,
                        role = Role.Button,
                        onClick = onToggleExpanded,
                    )
                    .linkpointExpandableState(
                        expanded = expanded,
                        expandedStateLabel = viewerStringResource("a11y_state_expanded", "Expanded"),
                        collapsedStateLabel = viewerStringResource("a11y_state_collapsed", "Collapsed"),
                    )
                    .padding(horizontal = LocalLinkpointDensity.current.menuItemHorizontalPadding, vertical = LocalLinkpointDensity.current.cardPadding)
                    .testTag("build_media_permissions_accordion"),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(BuildStudioR.string.world_build_studio_media_permissions_header, controlsStyleLabel, interactSummaryLabel),
                    style = MaterialTheme.typography.bodyMedium,
                    color = contentCs.onSurface,
                    modifier = Modifier.weight(1f),
                )
                Icon(
                    imageVector = if (expanded) LinkpointIcons.Nav.ExpandLess else LinkpointIcons.Nav.ExpandMore,
                    contentDescription = null,
                    tint = contentCs.onSurfaceVariant,
                )
            }

            if (expanded) {
                ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(
                            horizontal = resolveThemedCardRuleAwareHorizontalPadding(
                                look = LocalLinkpointLook.current,
                                defaultHorizontal = cardPadding,
                            ),
                            vertical = cardPadding,
                        ),
                    verticalArrangement = Arrangement.spacedBy(spacing),
                ) {
                    ThemedSectionTitle(stringResource(BuildStudioR.string.world_build_studio_media_control_bar_style))
                    FlowRow(
                        modifier = Modifier.selectableGroup(),
                        horizontalArrangement = Arrangement.spacedBy(spacing),
                        verticalArrangement = Arrangement.spacedBy(spacing),
                    ) {
                        ThemedChip(
                            selected = controlsStyle == ObjectMedia.CONTROLS_STANDARD,
                            enabled = authoringEnabled,
                            onClick = { onControlsStyleChange(ObjectMedia.CONTROLS_STANDARD) },
                            label = { Text(viewerStringResource("world_build_studio_media_controls_standard", "Standard")) },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("build_media_controls_standard"),
                        )
                        ThemedChip(
                            selected = controlsStyle == ObjectMedia.CONTROLS_MINI,
                            enabled = authoringEnabled,
                            onClick = { onControlsStyleChange(ObjectMedia.CONTROLS_MINI) },
                            label = { Text(viewerStringResource("world_build_studio_media_controls_mini", "Mini")) },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("build_media_controls_mini"),
                        )
                    }

                    ThemedSectionTitle(stringResource(BuildStudioR.string.world_build_studio_media_permissions_interact))
                    MediaPermissionBitmaskRow(
                        mask = permsInteract,
                        enabled = authoringEnabled,
                        tagPrefix = "build_media_interact",
                        onToggleBit = onToggleInteractBit,
                    )

                    ThemedSectionTitle(stringResource(BuildStudioR.string.world_build_studio_media_permissions_control))
                    MediaPermissionBitmaskRow(
                        mask = permsControl,
                        enabled = authoringEnabled,
                        tagPrefix = "build_media_control",
                        onToggleBit = onToggleControlBit,
                    )
                }
            }
        }
    }
}

@Composable
private fun BuildStudioMediaWhitelistAccordion(
    worldInput: WorldInputController?,
    expanded: Boolean,
    authoringEnabled: Boolean,
    whitelistEnable: Boolean,
    whitelistEntries: List<String>,
    newPattern: String,
    onToggleExpanded: () -> Unit,
    onWhitelistEnableChange: (Boolean) -> Unit,
    onNewPatternChange: (String) -> Unit,
    onAddPattern: () -> Unit,
    onRemovePattern: (Int) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val spacing = LocalLinkpointLook.current.densityTokens.listSpacing
    val cardPadding = LocalLinkpointLook.current.densityTokens.cardPadding
    val headerText = if (whitelistEnable) {
        stringResource(BuildStudioR.string.world_build_studio_media_whitelist_header_on, whitelistEntries.size)
    } else {
        stringResource(BuildStudioR.string.world_build_studio_media_whitelist_header_off)
    }

    ThemedSurface(
        containerColor = cs.surfaceContainerHigh,
        modifier = Modifier.fillMaxWidth(),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(modifier = Modifier.fillMaxWidth()) {
            val headerInteractionSource = remember { MutableInteractionSource() }
            val headerShape = if (expanded) RectangleShape else MaterialTheme.shapes.medium
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp)
                    .themedInteractiveState(
                        interactionSource = headerInteractionSource,
                        shape = headerShape,
                    )
                    .audioClickable(
                        interactionSource = headerInteractionSource,
                        indication = LocalIndication.current,
                        role = Role.Button,
                        onClick = onToggleExpanded,
                    )
                    .linkpointExpandableState(
                        expanded = expanded,
                        expandedStateLabel = viewerStringResource("a11y_state_expanded", "Expanded"),
                        collapsedStateLabel = viewerStringResource("a11y_state_collapsed", "Collapsed"),
                    )
                    .padding(horizontal = LocalLinkpointDensity.current.menuItemHorizontalPadding, vertical = LocalLinkpointDensity.current.cardPadding)
                    .testTag("build_media_whitelist_accordion"),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = headerText,
                    style = MaterialTheme.typography.bodyMedium,
                    color = contentCs.onSurface,
                    modifier = Modifier.weight(1f),
                )
                Icon(
                    imageVector = if (expanded) LinkpointIcons.Nav.ExpandLess else LinkpointIcons.Nav.ExpandMore,
                    contentDescription = null,
                    tint = contentCs.onSurfaceVariant,
                )
            }

            if (expanded) {
                ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(
                            horizontal = resolveThemedCardRuleAwareHorizontalPadding(
                                look = LocalLinkpointLook.current,
                                defaultHorizontal = cardPadding,
                            ),
                            vertical = cardPadding,
                        ),
                    verticalArrangement = Arrangement.spacedBy(spacing),
                ) {
                    ThemedSwitchRow(
                        title = stringResource(BuildStudioR.string.world_build_studio_media_whitelist_enable),
                        checked = whitelistEnable,
                        enabled = authoringEnabled,
                        onCheckedChange = onWhitelistEnableChange,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("build_media_whitelist_toggle"),
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        ThemedTextField(
                            value = newPattern,
                            onValueChange = onNewPatternChange,
                            enabled = authoringEnabled,
                            label = { Text(stringResource(BuildStudioR.string.world_build_studio_media_whitelist_pattern_label)) },
                            placeholder = { Text(viewerStringResource("world_build_studio_media_whitelist_pattern_placeholder", "https://example.org/*")) },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                            modifier = Modifier
                                .weight(1f)
                                .then(if (worldInput != null) Modifier.worldTextInputFocus(worldInput) else Modifier)
                                .testTag("build_media_whitelist_input"),
                        )
                        ThemedButton(
                            enabled = authoringEnabled && newPattern.trim().isNotEmpty(),
                            variant = ThemedButtonVariant.TONAL,
                            onClick = onAddPattern,
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("build_media_whitelist_add"),
                        ) {
                            Text(stringResource(BuildStudioR.string.world_build_studio_media_whitelist_add))
                        }
                    }

                    if (whitelistEntries.isEmpty()) {
                        Text(
                            text = stringResource(BuildStudioR.string.world_build_studio_media_whitelist_empty),
                            style = MaterialTheme.typography.bodySmall,
                            color = contentCs.onSurfaceVariant,
                            modifier = Modifier.testTag("build_media_whitelist_empty"),
                        )
                    } else {
                        whitelistEntries.forEachIndexed { idx, pattern ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .defaultMinSize(minHeight = 48.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = pattern,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = contentCs.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier
                                        .weight(1f)
                                        .testTag("build_media_whitelist_item_$idx"),
                                )
                                ThemedEntityIconButton(
                                    icon = LinkpointIcons.Action.Trash,
                                    actionLabel = viewerStringResource("world_build_studio_media_whitelist_delete_cd", "Remove whitelist pattern"),
                                    entityName = pattern,
                                    onClick = { onRemovePattern(idx) },
                                    enabled = authoringEnabled,
                                    tint = contentCs.error,
                                    modifier = Modifier.testTag("build_media_whitelist_remove_$idx"),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun BuildStudioMediaRemoveConfirmDialog(
    targetFaceLabel: String,
    authoringEnabled: Boolean,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    ThemedDialog(
        title = stringResource(BuildStudioR.string.world_build_studio_media_remove_confirm_title),
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("build_media_remove_dialog"),
        dismissButton = {
            ThemedButton(
                onClick = onDismiss,
                variant = ThemedButtonVariant.OUTLINED,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("build_media_remove_cancel"),
            ) {
                Text(viewerStringResource("world_build_studio_close", "Close"))
            }
        },
        confirmButton = {
            ThemedButton(
                enabled = authoringEnabled,
                onClick = onConfirm,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("build_media_remove_confirm"),
            ) {
                Text(stringResource(BuildStudioR.string.world_build_studio_media_remove))
            }
        },
    ) {
        val contentCs = MaterialTheme.colorScheme
        Text(
            text = stringResource(BuildStudioR.string.world_build_studio_media_remove_confirm_body, targetFaceLabel),
            style = MaterialTheme.typography.bodyMedium,
            color = contentCs.onSurfaceVariant,
        )
    }
}

@Composable
private fun MediaPermissionBitmaskRow(
    mask: Int,
    enabled: Boolean,
    tagPrefix: String,
    onToggleBit: (Int) -> Unit,
) {
    val spacing = LocalLinkpointLook.current.densityTokens.listSpacing
    val items = listOf(
        Triple(ObjectMediaPlayback.PERM_OWNER, BuildStudioR.string.world_build_studio_media_perm_owner, "owner"),
        Triple(ObjectMediaPlayback.PERM_GROUP, BuildStudioR.string.world_build_studio_media_perm_group, "group"),
        Triple(ObjectMediaPlayback.PERM_ANYONE, BuildStudioR.string.world_build_studio_media_perm_anyone, "anyone"),
    )
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(spacing),
        verticalArrangement = Arrangement.spacedBy(spacing),
    ) {
        items.forEach { (bit, labelRes, suffix) ->
            ThemedChip(
                selected = (mask and bit) != 0,
                enabled = enabled,
                onClick = { onToggleBit(bit) },
                label = { Text(stringResource(labelRes)) },
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("${tagPrefix}_$suffix"),
            )
        }
    }
}

@Composable
private fun formatMediaPermsSummary(mask: Int): String {
    val owner = stringResource(BuildStudioR.string.world_build_studio_media_perm_owner)
    val group = stringResource(BuildStudioR.string.world_build_studio_media_perm_group)
    val anyone = stringResource(BuildStudioR.string.world_build_studio_media_perm_anyone)
    val none = stringResource(BuildStudioR.string.world_build_studio_media_perm_none)
    val parts = buildList {
        if ((mask and ObjectMediaPlayback.PERM_OWNER) != 0) add(owner)
        if ((mask and ObjectMediaPlayback.PERM_GROUP) != 0) add(group)
        if ((mask and ObjectMediaPlayback.PERM_ANYONE) != 0) add(anyone)
    }
    return if (parts.isEmpty()) none else parts.joinToString("/")
}
