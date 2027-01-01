package app.linkpoint.viewer.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.chat.TranslationExclusionPolicy
import app.linkpoint.core.inventory.NotecardEmbeddedItem
import app.linkpoint.core.inventory.NotecardParser
import app.linkpoint.core.net.Messages
import app.linkpoint.core.tools.SlurlDestination
import app.linkpoint.viewer.audio.DocumentAudioDocument
import app.linkpoint.viewer.audio.DocumentAudioReaderController
import app.linkpoint.viewer.audio.DocumentAudioSourceKind
import app.linkpoint.viewer.audio.DocumentTextChunker
import app.linkpoint.viewer.chat.ChatTranslationController
import app.linkpoint.viewer.chat.MessageTranslationState
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.SectionTitleDividerKind
import app.linkpoint.viewer.ui.components.AdaptiveSheetArchetype
import app.linkpoint.viewer.ui.components.AdaptiveSheetPresentation
import app.linkpoint.viewer.ui.components.LinkpointLoadingLayout
import app.linkpoint.viewer.ui.components.LinkpointLoadingState
import app.linkpoint.viewer.ui.components.LocalAdaptiveSheetSpec
import app.linkpoint.viewer.ui.components.LocalCompactChromeUnifiedScroll
import app.linkpoint.viewer.ui.components.NotecardFindReplaceBar
import app.linkpoint.viewer.ui.components.NotecardFindReplaceState
import app.linkpoint.viewer.ui.components.NotecardSearchHeaderButton
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedBottomSheet
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.ThemedSectionHeaderRow
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.buildNotecardHighlightedText
import app.linkpoint.viewer.ui.components.compactChromeAdaptiveVerticalScroll
import app.linkpoint.viewer.ui.components.computeNotecardParagraphMatches
import app.linkpoint.viewer.ui.components.findNotecardMatchRanges
import app.linkpoint.viewer.ui.components.transcriptSearchKeyShortcuts
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.util.UUID
import app.linkpoint.core.tools.NotecardParser as ToolsNotecardParser
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

/** Per-attachment copy progress state in [NotecardReaderBottomSheet]. */
sealed interface NotecardAttachmentCopyState {
    data object Idle : NotecardAttachmentCopyState
    data object Copying : NotecardAttachmentCopyState
    data object Copied : NotecardAttachmentCopyState
    data class Failed(val message: String? = null) : NotecardAttachmentCopyState
}

/** Pure helper logic for mapping notecard embedded asset types to icons and localized labels. */
object NotecardReaderLogic {
    enum class DirectActionKind {
        TELEPORT,
        PREVIEW_TEXTURE,
        PREVIEW_SOUND,
        OPEN_NOTECARD,
    }

    /**
     * Resolves the direct action available for [item], or `null` when `assetId` is absent /
     * [Messages.NULL_UUID] or the asset type has no inline reader action.
     */
    fun directActionFor(item: NotecardEmbeddedItem): DirectActionKind? {
        val assetId = item.assetId ?: return null
        if (assetId == Messages.NULL_UUID) return null
        return when (item.assetType) {
            3 -> DirectActionKind.TELEPORT
            0 -> DirectActionKind.PREVIEW_TEXTURE
            1 -> DirectActionKind.PREVIEW_SOUND
            7 -> DirectActionKind.OPEN_NOTECARD
            else -> null
        }
    }

    @StringRes
    fun directActionLabelRes(kind: DirectActionKind): Int = when (kind) {
        DirectActionKind.TELEPORT -> ViewerResourceBridge.stringResByName("notecard_action_teleport", "Teleport")
        DirectActionKind.PREVIEW_TEXTURE -> ViewerResourceBridge.stringResByName("notecard_action_preview", "Preview")
        DirectActionKind.PREVIEW_SOUND -> ViewerResourceBridge.stringResByName("notecard_action_preview", "Preview")
        DirectActionKind.OPEN_NOTECARD -> ViewerResourceBridge.stringResByName("notecard_action_open", "Open")
    }

    fun iconForAssetType(assetType: Int): ImageVector = when (assetType) {
        0 -> LinkpointIcons.Inventory.Texture
        1 -> LinkpointIcons.Media.MusicNote
        2 -> LinkpointIcons.Avatar.ContactCard
        3 -> LinkpointIcons.World.LocationPlace
        5, 13 -> LinkpointIcons.Avatar.Outfit
        6, 49 -> LinkpointIcons.Inventory.Object
        7 -> LinkpointIcons.Inventory.Notecard
        8 -> LinkpointIcons.Inventory.Folder
        10, 11 -> LinkpointIcons.Inventory.LslScript
        20 -> LinkpointIcons.Avatar.Animation
        21 -> LinkpointIcons.Comms.VoiceSpeaking
        56 -> LinkpointIcons.World.EnvironmentSun
        57 -> LinkpointIcons.System.ThemeStudio
        else -> LinkpointIcons.Inventory.Object
    }

    @StringRes
    fun typeLabelResForAssetType(assetType: Int): Int = when (assetType) {
        0 -> ViewerResourceBridge.stringResByName("notecard_asset_type_texture", "Texture")
        1 -> ViewerResourceBridge.stringResByName("notecard_asset_type_sound", "Sound")
        2 -> ViewerResourceBridge.stringResByName("notecard_asset_type_calling_card", "Calling Card")
        3 -> ViewerResourceBridge.stringResByName("notecard_asset_type_landmark", "Landmark")
        5 -> ViewerResourceBridge.stringResByName("notecard_asset_type_clothing", "Clothing")
        6 -> ViewerResourceBridge.stringResByName("notecard_asset_type_object", "Object")
        7 -> ViewerResourceBridge.stringResByName("notecard_asset_type_notecard", "Notecard")
        8 -> ViewerResourceBridge.stringResByName("notecard_asset_type_folder", "Folder")
        10, 11 -> ViewerResourceBridge.stringResByName("notecard_asset_type_script", "Script")
        13 -> ViewerResourceBridge.stringResByName("notecard_asset_type_body_part", "Body Part")
        20 -> ViewerResourceBridge.stringResByName("notecard_asset_type_animation", "Animation")
        21 -> ViewerResourceBridge.stringResByName("notecard_asset_type_gesture", "Gesture")
        49 -> ViewerResourceBridge.stringResByName("notecard_asset_type_mesh", "Mesh")
        56 -> ViewerResourceBridge.stringResByName("notecard_asset_type_settings", "Settings")
        57 -> ViewerResourceBridge.stringResByName("notecard_asset_type_material", "Material")
        else -> ViewerResourceBridge.stringResByName("notecard_asset_type_item", "Item")
    }
}

/**
 * Themed bottom sheet for reading a notecard's UTF-8 body text, inspecting and copying its
 * embedded inventory attachments, and launching embedded SLURL teleports.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NotecardReaderBottomSheet(
    notecardKey: Any,
    title: String,
    loading: Boolean,
    error: String?,
    body: String?,
    embeddedItems: List<NotecardEmbeddedItem>,
    canEdit: Boolean,
    onDismiss: () -> Unit,
    onRetryLoad: () -> Unit,
    onEdit: () -> Unit,
    onTeleportSlurl: (SlurlDestination) -> Unit,
    onCopyItem: suspend (NotecardEmbeddedItem) -> Unit,
    onTeleportLandmark: ((NotecardEmbeddedItem) -> Unit)? = null,
    onPreviewTexture: ((NotecardEmbeddedItem) -> Unit)? = null,
    onPreviewSound: ((NotecardEmbeddedItem) -> Unit)? = null,
    onOpenNotecard: ((NotecardEmbeddedItem) -> Unit)? = null,
    translationController: ChatTranslationController? = null,
    documentAudioReader: DocumentAudioReaderController? = null,
) {
    val look = LocalLinkpointLook.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val itemCopyStates = remember(notecardKey) {
        mutableStateMapOf<UUID, NotecardAttachmentCopyState>()
    }
    var copyingAll by remember(notecardKey) { mutableStateOf(false) }
    var statusMessage by remember(notecardKey) { mutableStateOf<String?>(null) }
    var statusIsError by remember(notecardKey) { mutableStateOf(false) }
    val findState = remember(notecardKey) { NotecardFindReplaceState() }

    val allCopied = embeddedItems.isNotEmpty() && embeddedItems.all {
        itemCopyStates[it.itemId] is NotecardAttachmentCopyState.Copied
    }

    fun copySingle(item: NotecardEmbeddedItem) {
        val current = itemCopyStates[item.itemId]
        if (current is NotecardAttachmentCopyState.Copying || current is NotecardAttachmentCopyState.Copied) return
        scope.launch {
            itemCopyStates[item.itemId] = NotecardAttachmentCopyState.Copying
            statusIsError = false
            statusMessage = context.getString(UiComponentsR.string.notecard_copying_item)
            try {
                onCopyItem(item)
                itemCopyStates[item.itemId] = NotecardAttachmentCopyState.Copied
                statusIsError = false
                statusMessage = context.getString(UiComponentsR.string.notecard_copy_item_success, item.name)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val reason = e.toUserFacingError(
                    context = context,
                    fallbackResId = UiComponentsR.string.notecard_copy_unknown_error,
                    logTag = "NotecardReaderSheet",
                )
                itemCopyStates[item.itemId] = NotecardAttachmentCopyState.Failed(reason)
                statusIsError = true
                statusMessage = context.getString(UiComponentsR.string.notecard_copy_item_failed, item.name, reason)
            }
        }
    }

    fun copyAllItems() {
        if (copyingAll || embeddedItems.isEmpty()) return
        scope.launch {
            copyingAll = true
            statusIsError = false
            statusMessage = context.getString(UiComponentsR.string.notecard_copy_all_copying)
            var succeeded = 0
            var failed = 0
            val pending = embeddedItems.filter { itemCopyStates[it.itemId] !is NotecardAttachmentCopyState.Copied }
            try {
                for (item in pending) {
                    itemCopyStates[item.itemId] = NotecardAttachmentCopyState.Copying
                    try {
                        onCopyItem(item)
                        itemCopyStates[item.itemId] = NotecardAttachmentCopyState.Copied
                        succeeded++
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        val reason = e.toUserFacingError(
                            context = context,
                            fallbackResId = UiComponentsR.string.notecard_copy_unknown_error,
                            logTag = "NotecardReaderSheet",
                        )
                        itemCopyStates[item.itemId] = NotecardAttachmentCopyState.Failed(reason)
                        failed++
                    }
                }
                when {
                    failed == 0 && succeeded > 0 -> {
                        statusIsError = false
                        statusMessage = context.resources.getQuantityString(
                            UiComponentsR.plurals.notecard_copy_all_success,
                            succeeded,
                            succeeded,
                        )
                    }

                    succeeded > 0 && failed > 0 -> {
                        statusIsError = true
                        statusMessage = context.resources.getQuantityString(
                            UiComponentsR.plurals.notecard_copy_all_partial,
                            pending.size,
                            succeeded,
                            pending.size,
                            failed,
                        )
                    }

                    failed > 0 -> {
                        statusIsError = true
                        statusMessage = context.getString(UiComponentsR.string.notecard_copy_all_failed)
                    }
                }
            } finally {
                copyingAll = false
            }
        }
    }

    ThemedBottomSheet(
        onDismissRequest = onDismiss,
        title = title,
        onClose = onDismiss,
        closeTestTag = "inventory_notecard_close_icon_button",
        closeContentDescription = stringResource(ViewerResourceBridge.stringResByName("notecard_close_cd", "Close notecard")),
        headerActions = if (!loading && error == null) {
            {
                NotecardSearchHeaderButton(
                    isOpen = findState.isOpen,
                    onClick = { findState.toggle() },
                    testTag = "notecard_reader_search_button",
                    supportsReplace = false,
                )
            }
        } else {
            null
        },
        enableReaderTypographyToggle = true,
        scrollableBody = false,
        archetype = AdaptiveSheetArchetype.CONTENT_READER,
        modifier = Modifier
            .testTag("inventory_notecard_reader_modal")
            .transcriptSearchKeyShortcuts(
                isOpen = findState.isOpen,
                onOpen = { if (!loading && error == null) findState.open() },
                onClose = { findState.close() },
            ),
        footer = {
            ThemedFlowActionRow(
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalSpacing = LocalLinkpointLook.current.densityTokens.compactSpacing,
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                ThemedButton(
                    onClick = onDismiss,
                    variant = ThemedButtonVariant.TEXT,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("inventory_notecard_close_button"),
                ) {
                    Text(stringResource(ViewerResourceBridge.stringResByName("commerce_inventory_shopping_too_close", "Close")))
                }
                if (error != null && !loading) {
                    ThemedButton(
                        onClick = onRetryLoad,
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .testTag("inventory_notecard_retry_button"),
                    ) {
                        Text(stringResource(ViewerResourceBridge.stringResByName("action_retry", "Retry")))
                    }
                } else if (!loading && body != null && canEdit) {
                    ThemedButton(
                        onClick = onEdit,
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .testTag("inventory_notecard_edit_button"),
                    ) {
                        Icon(LinkpointIcons.Action.RenameAnnotate, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(LocalLinkpointDensity.current.microSpacing))
                        Text(stringResource(ViewerResourceBridge.stringResByName("social_info_edit", "Edit")))
                    }
                }
            }
        },
    ) {
        val contentCs = MaterialTheme.colorScheme
        val isSideSheet = LocalAdaptiveSheetSpec.current.presentation == AdaptiveSheetPresentation.TRAILING_SIDE_SHEET &&
            !LocalCompactChromeUnifiedScroll.current
        val rawBody = body.orEmpty()
        val attachmentFallbackLabel = stringResource(ViewerResourceBridge.stringResByName("notecard_asset_type_item", "Item"))
        val displayBody = remember(rawBody, embeddedItems, attachmentFallbackLabel) {
            NotecardParser.formatBodyForDisplay(rawBody, embeddedItems, attachmentFallbackLabel)
        }
        val contentKey = "notecard:$notecardKey"
        val translationStates = translationController?.contentStates?.collectAsStateWithLifecycle()?.value
        val translationState = translationStates?.get(contentKey)
        val effectiveBody = remember(displayBody, translationState) {
            when (translationState) {
                is MessageTranslationState.Translated -> if (translationState.showingOriginal) {
                    displayBody
                } else {
                    translationState.translatedText
                }

                else -> displayBody
            }
        }
        val paragraphs = remember(effectiveBody) {
            DocumentTextChunker.splitParagraphs(effectiveBody)
        }
        val readerState = documentAudioReader?.state?.collectAsStateWithLifecycle()?.value
        val documentId = contentKey
        val audioDocument = remember(documentId, title, displayBody, contentKey) {
            DocumentAudioDocument(
                id = documentId,
                title = title,
                sourceKind = DocumentAudioSourceKind.NOTECARD,
                rawText = displayBody,
                contentKey = contentKey,
            )
        }

        val unifiedScroll = LocalCompactChromeUnifiedScroll.current
        val useParagraphBlocks = documentAudioReader != null && paragraphs.isNotEmpty()
        val paragraphMatches = remember(paragraphs, findState.query, findState.matchCase, findState.isOpen, useParagraphBlocks) {
            if (findState.isOpen && useParagraphBlocks) {
                computeNotecardParagraphMatches(
                    paragraphs = paragraphs,
                    query = findState.query,
                    matchCase = findState.matchCase,
                )
            } else {
                emptyList()
            }
        }
        val flatMatches = remember(effectiveBody, findState.query, findState.matchCase, findState.isOpen, useParagraphBlocks) {
            if (findState.isOpen && !useParagraphBlocks) {
                findNotecardMatchRanges(
                    text = effectiveBody,
                    query = findState.query,
                    matchCase = findState.matchCase,
                    protectEmbeddedTokens = false,
                )
            } else {
                emptyList()
            }
        }
        val totalFindMatches = if (useParagraphBlocks) paragraphMatches.size else flatMatches.size
        LaunchedEffect(findState.isOpen, findState.query, findState.matchCase, totalFindMatches) {
            findState.syncMatches(totalFindMatches)
        }
        val activeFindIndex = findState.activeMatchIndex.takeIf { it in 0 until totalFindMatches } ?: -1
        val activeParagraphMatch = if (useParagraphBlocks && activeFindIndex >= 0) {
            paragraphMatches[activeFindIndex]
        } else {
            null
        }
        val activeFlatMatch = if (!useParagraphBlocks && activeFindIndex >= 0) {
            flatMatches[activeFindIndex]
        } else {
            null
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .then(
                    if (unifiedScroll) {
                        Modifier
                    } else {
                        Modifier.adaptiveSheetListHeight(
                            columnScope = this,
                            phoneMaxHeight = 560.dp,
                            phoneMinHeight = 180.dp,
                        )
                    },
                )
                .testTag("notecard_reader_content_column"),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            if (!loading && error == null) {
                NotecardFindReplaceBar(
                    visible = findState.isOpen,
                    query = findState.query,
                    onQueryChange = { findState.updateQuery(it) },
                    matchCase = findState.matchCase,
                    onToggleMatchCase = { findState.toggleMatchCase() },
                    activeMatchIndex = activeFindIndex,
                    totalMatches = totalFindMatches,
                    onPrevious = { findState.previousMatch(totalFindMatches) },
                    onNext = { findState.nextMatch(totalFindMatches) },
                    onClose = { findState.close() },
                    testTagPrefix = "notecard_reader",
                    showReplace = false,
                )
            }

            if (!loading && error == null && documentAudioReader != null && readerState != null && paragraphs.isNotEmpty()) {
                DocumentAudioReaderControlBar(
                    documentId = documentId,
                    state = readerState,
                    totalParagraphs = paragraphs.size,
                    onPlayPause = { documentAudioReader.togglePlayPause(audioDocument) },
                    onPreviousParagraph = { documentAudioReader.previousParagraph() },
                    onNextParagraph = { documentAudioReader.nextParagraph() },
                    onStop = { documentAudioReader.stop() },
                    onCycleSpeed = { val _ = documentAudioReader.cyclePlaybackRate() },
                )
            }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .then(if (unifiedScroll) Modifier else Modifier.weight(1f, fill = isSideSheet))
                    .testTag("notecard_reader_body_viewport"),
            ) {
                when {
                    loading -> {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .compactChromeAdaptiveVerticalScroll(),
                        ) {
                            LinkpointLoadingState(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = LocalLinkpointDensity.current.controlHorizontalPadding),
                                layout = LinkpointLoadingLayout.Block,
                                label = stringResource(UiComponentsR.string.notecard_loading),
                            )
                        }
                    }

                    error != null -> {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .compactChromeAdaptiveVerticalScroll()
                                .semantics { liveRegion = LiveRegionMode.Polite },
                            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                        ) {
                            Text(
                                text = error,
                                color = contentCs.error,
                                style = MaterialTheme.typography.bodyMedium,
                            )
                        }
                    }

                    else -> {
                        val embeddedSlurls = remember(rawBody) { ToolsNotecardParser.extractSlurls(rawBody) }
                        val bodyScrollState = rememberScrollState()
                        val paragraphOffsets = remember(notecardKey, paragraphs) { mutableStateMapOf<Int, Int>() }
                        var bodyTextLayout by remember(notecardKey, effectiveBody) { mutableStateOf<TextLayoutResult?>(null) }
                        val isThisDocActive = readerState?.isDocumentActive(documentId) == true
                        val activeParagraphIndex = if (isThisDocActive) readerState.currentParagraphIndex else -1

                        val isReaderPlaying = readerState?.isPlaying == true
                        LaunchedEffect(isThisDocActive, activeParagraphIndex, isReaderPlaying) {
                            if (isThisDocActive && isReaderPlaying && activeParagraphIndex >= 0) {
                                val targetY = paragraphOffsets[activeParagraphIndex]
                                if (targetY != null) {
                                    bodyScrollState.animateScrollTo(targetY.coerceAtLeast(0))
                                }
                            }
                        }

                        LaunchedEffect(
                            findState.isOpen,
                            activeFindIndex,
                            findState.navigationRevision,
                            useParagraphBlocks,
                            bodyTextLayout,
                        ) {
                            if (!findState.isOpen || activeFindIndex < 0) return@LaunchedEffect
                            if (useParagraphBlocks) {
                                val targetParagraph = activeParagraphMatch?.paragraphIndex ?: return@LaunchedEffect
                                val targetY = paragraphOffsets[targetParagraph]
                                if (targetY != null) {
                                    bodyScrollState.animateScrollTo(targetY.coerceAtLeast(0))
                                }
                            } else {
                                val matchRange = activeFlatMatch ?: return@LaunchedEffect
                                val layout = bodyTextLayout ?: return@LaunchedEffect
                                if (matchRange.first in 0 until layout.layoutInput.text.length) {
                                    val targetY = layout.getBoundingBox(matchRange.first).top.toInt().coerceAtLeast(0)
                                    bodyScrollState.animateScrollTo(targetY)
                                }
                            }
                        }

                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .compactChromeAdaptiveVerticalScroll(state = bodyScrollState),
                            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                        ) {
                            if (useParagraphBlocks) {
                                val canTranslate = remember(displayBody) {
                                    !TranslationExclusionPolicy.shouldExclude(displayBody, excludeSlashCommands = false)
                                }
                                Column(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                                ) {
                                    SelectionContainer {
                                        Column(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .semantics(mergeDescendants = true) {}
                                                .testTag("notecard_reader_body_text"),
                                            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                                        ) {
                                            paragraphs.forEachIndexed { index, paragraphText ->
                                                val highlightedParagraph = if (findState.isOpen && findState.query.isNotBlank()) {
                                                    buildNotecardHighlightedText(
                                                        text = paragraphText,
                                                        searchQuery = findState.query,
                                                        matchCase = findState.matchCase,
                                                        activeOccurrenceIndex = if (activeParagraphMatch?.paragraphIndex == index) {
                                                            activeParagraphMatch.occurrenceInParagraph
                                                        } else {
                                                            null
                                                        },
                                                        protectEmbeddedTokens = false,
                                                    )
                                                } else {
                                                    null
                                                }
                                                DocumentAudioParagraphBlock(
                                                    index = index,
                                                    text = paragraphText,
                                                    isActiveParagraph = index == activeParagraphIndex,
                                                    isPastParagraph = activeParagraphIndex in 0 until paragraphs.size && index < activeParagraphIndex,
                                                    textStyle = MaterialTheme.typography.bodyMedium,
                                                    highlightedText = highlightedParagraph,
                                                    modifier = Modifier.onGloballyPositioned { coords ->
                                                        paragraphOffsets[index] = coords.positionInParent().y.toInt()
                                                    },
                                                )
                                            }
                                        }
                                    }
                                    if (translationController != null && canTranslate) {
                                        if (translationState == null) {
                                            ThemedButton(
                                                onClick = { translationController.translateContent(contentKey, displayBody) },
                                                variant = ThemedButtonVariant.TEXT,
                                                contentPadding = LocalLinkpointDensity.current.microContentPadding,
                                                modifier = Modifier
                                                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                                    .testTag("reader_translate_button_$contentKey"),
                                            ) {
                                                Icon(
                                                    imageVector = LinkpointIcons.System.Locale,
                                                    contentDescription = null,
                                                    modifier = Modifier.size(16.dp),
                                                )
                                                Spacer(Modifier.width(LocalLinkpointDensity.current.compactSpacing))
                                                Text(
                                                    text = stringResource(ViewerResourceBridge.stringResByName("social_chat_translate_action", "Translate")),
                                                    style = MaterialTheme.typography.labelMedium,
                                                )
                                            }
                                        } else {
                                            InlineTranslationFooter(
                                                tagPrefix = "reader_translation",
                                                tagKey = contentKey,
                                                state = translationState,
                                                onToggleOriginal = { translationController.toggleContentOriginal(contentKey) },
                                                onRetry = { translationController.translateContent(contentKey, displayBody) },
                                            )
                                        }
                                    }
                                }
                            } else if (displayBody.isNotEmpty() && translationController != null) {
                                TranslatableTextBlock(
                                    contentKey = contentKey,
                                    rawText = displayBody,
                                    controller = translationController,
                                    textStyle = MaterialTheme.typography.bodyMedium,
                                    textColor = contentCs.onSurface,
                                    textModifier = Modifier.testTag("notecard_reader_body_text"),
                                    selectable = true,
                                    textTransform = if (findState.isOpen && findState.query.isNotBlank()) {
                                        { textToRender ->
                                            buildNotecardHighlightedText(
                                                text = textToRender,
                                                searchQuery = findState.query,
                                                matchCase = findState.matchCase,
                                                activeOccurrenceIndex = activeFindIndex.takeIf { it >= 0 },
                                                protectEmbeddedTokens = false,
                                            )
                                        }
                                    } else {
                                        null
                                    },
                                    onTextLayout = { bodyTextLayout = it },
                                )
                            } else {
                                SelectionContainer {
                                    if (displayBody.isNotEmpty() && findState.isOpen && findState.query.isNotBlank()) {
                                        val highlightedBody = buildNotecardHighlightedText(
                                            text = effectiveBody,
                                            searchQuery = findState.query,
                                            matchCase = findState.matchCase,
                                            activeOccurrenceIndex = activeFindIndex.takeIf { it >= 0 },
                                            protectEmbeddedTokens = false,
                                        )
                                        Text(
                                            text = highlightedBody,
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = contentCs.onSurface,
                                            onTextLayout = { bodyTextLayout = it },
                                            modifier = Modifier.testTag("notecard_reader_body_text"),
                                        )
                                    } else {
                                        Text(
                                            text = displayBody.ifEmpty { stringResource(UiComponentsR.string.notecard_empty_body) },
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = if (displayBody.isEmpty()) contentCs.onSurfaceVariant else contentCs.onSurface,
                                            onTextLayout = { bodyTextLayout = it },
                                            modifier = Modifier.testTag("notecard_reader_body_text"),
                                        )
                                    }
                                }
                            }

                            if (embeddedItems.isNotEmpty()) {
                                if (LocalLinkpointLook.current.sectionTitleChrome.dividerKind != SectionTitleDividerKind.DOUBLE_EDITORIAL) {
                                    ThemedHorizontalDivider()
                                }
                                ThemedSectionHeaderRow(
                                    title = stringResource(ViewerResourceBridge.stringResByName("notecard_embedded_items_header", "Embedded Items (%1\$d)"), embeddedItems.size),
                                    titleModifier = Modifier.testTag("notecard_embedded_items_header"),
                                    trailingAction = if (embeddedItems.size >= 2) {
                                        {
                                            ThemedButton(
                                                onClick = { copyAllItems() },
                                                enabled = !copyingAll && !allCopied,
                                                variant = ThemedButtonVariant.OUTLINED,
                                                modifier = Modifier
                                                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                                    .testTag("notecard_copy_all_button"),
                                            ) {
                                                Text(
                                                    text = stringResource(
                                                        if (copyingAll) {
                                                            UiComponentsR.string.notecard_copy_all_copying
                                                        } else {
                                                            UiComponentsR.string.notecard_copy_all
                                                        },
                                                    ),
                                                )
                                            }
                                        }
                                    } else {
                                        null
                                    },
                                )

                                statusMessage?.let { feedback ->
                                    // Mirror c1179 / iOS s2113 (40f09687):
                                    // notecard copy status migrates to
                                    // ThemedInline banner -- error
                                    // assertive, neutral polite, no
                                    // bottom/trailing action, explicit
                                    // bodySmall (footnote analog),
                                    // notecard_copy_status_banner kept.
                                    ThemedInlineStatusBanner(
                                        message = feedback,
                                        tone = if (statusIsError) {
                                            StatusBadgeTone.ERROR
                                        } else {
                                            StatusBadgeTone.NEUTRAL
                                        },
                                        textStyle = MaterialTheme.typography.bodySmall,
                                        liveRegionMode = if (statusIsError) {
                                            LiveRegionMode.Assertive
                                        } else {
                                            LiveRegionMode.Polite
                                        },
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .testTag("notecard_copy_status_banner"),
                                    )
                                }

                                Column(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalArrangement = Arrangement.spacedBy(look.cardStackSpacing),
                                ) {
                                    embeddedItems.forEachIndexed { index, item ->
                                        val copyState = itemCopyStates[item.itemId] ?: NotecardAttachmentCopyState.Idle
                                        val directAction = NotecardReaderLogic.directActionFor(item)
                                        val directHandler: (() -> Unit)? = when (directAction) {
                                            NotecardReaderLogic.DirectActionKind.TELEPORT ->
                                                onTeleportLandmark?.let { cb -> { cb(item) } }

                                            NotecardReaderLogic.DirectActionKind.PREVIEW_TEXTURE ->
                                                onPreviewTexture?.let { cb -> { cb(item) } }

                                            NotecardReaderLogic.DirectActionKind.PREVIEW_SOUND ->
                                                onPreviewSound?.let { cb -> { cb(item) } }

                                            NotecardReaderLogic.DirectActionKind.OPEN_NOTECARD ->
                                                onOpenNotecard?.let { cb -> { cb(item) } }

                                            null -> null
                                        }
                                        ThemedCard(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .testTag("notecard_attachment_row_$index"),
                                        ) {
                                            Column(
                                                modifier = Modifier.fillMaxWidth(),
                                                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                                            ) {
                                                Row(
                                                    modifier = Modifier.fillMaxWidth(),
                                                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                                                    verticalAlignment = Alignment.CenterVertically,
                                                ) {
                                                    ThemedSurface(
                                                        shape = look.cardShape,
                                                        containerColor = contentCs.surfaceContainerHigh,
                                                        modifier = Modifier.size(40.dp),
                                                    ) {
                                                        Box(contentAlignment = Alignment.Center) {
                                                            Icon(
                                                                imageVector = NotecardReaderLogic.iconForAssetType(item.assetType),
                                                                contentDescription = null,
                                                                tint = contentCs.onSurfaceVariant,
                                                            )
                                                        }
                                                    }
                                                    Column(
                                                        modifier = Modifier.weight(1f),
                                                        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                                                    ) {
                                                        Text(
                                                            text = item.name,
                                                            style = MaterialTheme.typography.bodyMedium,
                                                            fontWeight = FontWeight.Medium,
                                                            color = contentCs.onSurface,
                                                            maxLines = 1,
                                                            overflow = TextOverflow.Ellipsis,
                                                        )
                                                        Text(
                                                            text = stringResource(NotecardReaderLogic.typeLabelResForAssetType(item.assetType)),
                                                            style = MaterialTheme.typography.bodySmall,
                                                            color = contentCs.onSurfaceVariant,
                                                            maxLines = 1,
                                                            overflow = TextOverflow.Ellipsis,
                                                        )
                                                    }
                                                }
                                                FlowRow(
                                                    modifier = Modifier.fillMaxWidth(),
                                                    horizontalArrangement = Arrangement.spacedBy(
                                                        look.densityTokens.listSpacing,
                                                        Alignment.End,
                                                    ),
                                                    verticalArrangement = Arrangement.spacedBy(look.densityTokens.listSpacing),
                                                    itemVerticalAlignment = Alignment.CenterVertically,
                                                ) {
                                                    if (directAction != null && directHandler != null) {
                                                        ThemedButton(
                                                            onClick = directHandler,
                                                            variant = ThemedButtonVariant.OUTLINED,
                                                            modifier = Modifier
                                                                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                                                .testTag("notecard_attachment_direct_action_button_$index"),
                                                        ) {
                                                            Text(stringResource(NotecardReaderLogic.directActionLabelRes(directAction)))
                                                        }
                                                    }
                                                    when (copyState) {
                                                        NotecardAttachmentCopyState.Idle -> {
                                                            ThemedButton(
                                                                onClick = { copySingle(item) },
                                                                enabled = !copyingAll,
                                                                colors = ButtonDefaults.buttonColors(
                                                                    containerColor = contentCs.primaryContainer,
                                                                    contentColor = contentCs.onPrimaryContainer,
                                                                ),
                                                                modifier = Modifier
                                                                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                                                    .testTag("notecard_attachment_copy_button_$index"),
                                                            ) {
                                                                Text(stringResource(UiComponentsR.string.notecard_copy_item))
                                                            }
                                                        }

                                                        NotecardAttachmentCopyState.Copying -> {
                                                            ThemedButton(
                                                                onClick = {},
                                                                enabled = false,
                                                                variant = ThemedButtonVariant.TONAL,
                                                                modifier = Modifier
                                                                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                                                    .testTag("notecard_attachment_copy_button_$index"),
                                                            ) {
                                                                LinkpointLoadingState(
                                                                    layout = LinkpointLoadingLayout.Inline,
                                                                    size = 16.dp,
                                                                    label = stringResource(UiComponentsR.string.notecard_copying_item),
                                                                )
                                                                Spacer(Modifier.width(LocalLinkpointDensity.current.compactSpacing))
                                                                Text(stringResource(UiComponentsR.string.notecard_copying_item))
                                                            }
                                                        }

                                                        NotecardAttachmentCopyState.Copied -> {
                                                            ThemedButton(
                                                                onClick = {},
                                                                enabled = false,
                                                                colors = ButtonDefaults.buttonColors(
                                                                    containerColor = contentCs.secondaryContainer,
                                                                    contentColor = contentCs.onSecondaryContainer,
                                                                    disabledContainerColor = contentCs.secondaryContainer,
                                                                    disabledContentColor = contentCs.onSecondaryContainer,
                                                                ),
                                                                modifier = Modifier
                                                                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                                                    .testTag("notecard_attachment_copy_button_$index"),
                                                            ) {
                                                                Icon(
                                                                    imageVector = LinkpointIcons.Status.Confirm,
                                                                    contentDescription = null,
                                                                    modifier = Modifier.size(18.dp),
                                                                )
                                                                Spacer(Modifier.width(LocalLinkpointDensity.current.compactSpacing))
                                                                Text(stringResource(UiComponentsR.string.notecard_copied_item))
                                                            }
                                                        }

                                                        is NotecardAttachmentCopyState.Failed -> {
                                                            ThemedButton(
                                                                onClick = { copySingle(item) },
                                                                enabled = !copyingAll,
                                                                colors = ButtonDefaults.buttonColors(
                                                                    containerColor = contentCs.errorContainer,
                                                                    contentColor = contentCs.onErrorContainer,
                                                                ),
                                                                modifier = Modifier
                                                                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                                                    .testTag("notecard_attachment_copy_button_$index"),
                                                            ) {
                                                                Text(stringResource(UiComponentsR.string.notecard_copy_retry))
                                                            }
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }

                            if (embeddedSlurls.isNotEmpty()) {
                                if (LocalLinkpointLook.current.sectionTitleChrome.dividerKind != SectionTitleDividerKind.DOUBLE_EDITORIAL) {
                                    ThemedHorizontalDivider()
                                }
                                ThemedSectionTitle(stringResource(UiComponentsR.string.notecard_embedded_slurls_header))
                                for (dest in embeddedSlurls) {
                                    ThemedChip(
                                        label = stringResource(UiComponentsR.string.world_notecard_tp_chip, dest.toDisplayLabel()),
                                        icon = LinkpointIcons.World.TravelExplore,
                                        active = true,
                                        onClick = { onTeleportSlurl(dest) },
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
