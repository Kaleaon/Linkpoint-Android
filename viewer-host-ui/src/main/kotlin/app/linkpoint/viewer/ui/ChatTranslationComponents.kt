package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.chat.SupportedTranslationLanguages
import app.linkpoint.core.chat.TranslationExclusionPolicy
import app.linkpoint.core.chat.TranslationResult
import app.linkpoint.core.tools.GestureEngine
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.chat.ChatTranslationController
import app.linkpoint.viewer.chat.MessageTranslationState
import app.linkpoint.viewer.chat.PendingModelDownloadPrompt
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.LinkifiedMessageText
import app.linkpoint.viewer.ui.components.LinkpointLoadingLayout
import app.linkpoint.viewer.ui.components.LinkpointLoadingState
import app.linkpoint.viewer.ui.components.ThemedAlertDialog
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedDividerStyle
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedInlineStatusText
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.themedAudioClickable
import kotlinx.coroutines.delay
import java.util.UUID
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

/**
 * Inline translation footer rendered inside a chat message bubble, matching the approved
 * `Translated from Spanish · Show original` layout with a >= 48dp accessible toggle target.
 */
@Composable
fun InlineTranslationFooter(
    messageId: Long,
    state: MessageTranslationState,
    onToggleOriginal: () -> Unit,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    InlineTranslationFooter(
        tagPrefix = "chat_translation",
        tagKey = messageId.toString(),
        state = state,
        onToggleOriginal = onToggleOriginal,
        onRetry = onRetry,
        modifier = modifier,
    )
}

/**
 * Reusable inline translation footer supporting both chat messages and string-keyed reader
 * surfaces (notecards, resident biographies, and script dialogs) with >= 48dp touch targets.
 */
@Composable
fun InlineTranslationFooter(
    tagPrefix: String,
    tagKey: String,
    state: MessageTranslationState,
    onToggleOriginal: () -> Unit,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
    ) {
        ThemedHorizontalDivider()
        when (state) {
            MessageTranslationState.Loading -> {
                LinkpointLoadingState(
                    layout = LinkpointLoadingLayout.Inline,
                    size = 14.dp,
                    label = stringResource(UiComponentsR.string.social_chat_translating),
                    labelStyle = MaterialTheme.typography.labelSmall,
                    labelColor = cs.onSurfaceVariant,
                    contentPadding = PaddingValues(top = LocalLinkpointDensity.current.microSpacing),
                    modifier = Modifier.testTag("${tagPrefix}_loading_$tagKey"),
                )
            }

            is MessageTranslationState.Translated -> {
                val sourceName = SupportedTranslationLanguages.displayNameFor(state.sourceLanguage)
                val toggleLabel = if (state.showingOriginal) {
                    stringResource(ViewerResourceBridge.stringResByName("social_chat_show_translation", "Show translation"))
                } else {
                    stringResource(ViewerResourceBridge.stringResByName("social_chat_show_original", "Show original"))
                }
                val translatedPrefix = stringResource(ViewerResourceBridge.stringResByName("social_chat_translated_from", "Translated from %1\$s"), sourceName)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .themedAudioClickable(
                            drawBorder = false,
                            role = Role.Button,
                            onClickLabel = toggleLabel,
                            onClick = onToggleOriginal,
                        )
                        .semantics(mergeDescendants = true) {
                            contentDescription = "$translatedPrefix. $toggleLabel"
                        }
                        .testTag("${tagPrefix}_toggle_$tagKey"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                ) {
                    Text(
                        text = "$translatedPrefix ·",
                        style = MaterialTheme.typography.labelSmall,
                        color = cs.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = toggleLabel,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = cs.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            is MessageTranslationState.Error -> {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 2.dp)
                        .testTag("${tagPrefix}_error_$tagKey"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    ThemedInlineStatusText(
                        text = state.message,
                        style = MaterialTheme.typography.labelSmall,
                        color = cs.error,
                        liveRegionMode = LiveRegionMode.Assertive,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    ThemedButton(
                        onClick = onRetry,
                        variant = ThemedButtonVariant.TEXT,
                        contentPadding = PaddingValues(horizontal = LocalLinkpointDensity.current.textButtonHorizontalPadding, vertical = LocalLinkpointDensity.current.microSpacing),
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("${tagPrefix}_retry_$tagKey"),
                    ) {
                        Text(
                            text = stringResource(UiComponentsR.string.social_chat_translation_retry),
                            style = MaterialTheme.typography.labelSmall,
                        )
                    }
                }
            }
        }
    }
}

/**
 * Reusable on-demand translatable text block for non-chat reader surfaces (notecards, resident
 * profiles, and script dialog prompts). Provides a Translate trigger, loading indicator, error
 * retry action, and [InlineTranslationFooter] toggle with >= 48dp accessible touch targets.
 */
@Composable
fun TranslatableTextBlock(
    contentKey: String,
    rawText: String,
    translationState: MessageTranslationState?,
    onTranslate: () -> Unit,
    onToggleOriginal: () -> Unit,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
    textModifier: Modifier = Modifier,
    textStyle: TextStyle = MaterialTheme.typography.bodyMedium,
    textColor: Color = MaterialTheme.colorScheme.onSurface,
    selectable: Boolean = false,
    onLinkClick: ((String) -> Unit)? = null,
    resolveAgentName: ((UUID) -> String?)? = null,
    resolveGroupName: ((UUID) -> String?)? = null,
    textTransform: (@Composable (String) -> AnnotatedString)? = null,
    onTextLayout: ((TextLayoutResult) -> Unit)? = null,
) {
    val canTranslate = remember(rawText) {
        !TranslationExclusionPolicy.shouldExclude(rawText, excludeSlashCommands = false)
    }
    val displayText = when (translationState) {
        is MessageTranslationState.Translated -> if (translationState.showingOriginal) {
            rawText
        } else {
            translationState.translatedText
        }

        else -> rawText
    }
    val transformedText = textTransform?.invoke(displayText)

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
    ) {
        val renderBody: @Composable () -> Unit = {
            if (transformedText != null) {
                Text(
                    text = transformedText,
                    style = textStyle,
                    color = textColor,
                    onTextLayout = { onTextLayout?.invoke(it) },
                    modifier = textModifier,
                )
            } else if (onLinkClick != null) {
                LinkifiedMessageText(
                    messageId = contentKey,
                    rawText = displayText,
                    onLinkClick = onLinkClick,
                    modifier = textModifier,
                    style = textStyle,
                    color = textColor,
                    resolveAgentName = resolveAgentName,
                    resolveGroupName = resolveGroupName,
                )
            } else {
                Text(
                    text = displayText,
                    style = textStyle,
                    color = textColor,
                    onTextLayout = { onTextLayout?.invoke(it) },
                    modifier = textModifier,
                )
            }
        }
        if (selectable) {
            SelectionContainer {
                renderBody()
            }
        } else {
            renderBody()
        }

        if (canTranslate) {
            if (translationState == null) {
                ThemedButton(
                    onClick = onTranslate,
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
                    onToggleOriginal = onToggleOriginal,
                    onRetry = onRetry,
                )
            }
        }
    }
}

/**
 * Convenience overload of [TranslatableTextBlock] wired directly to a [ChatTranslationController].
 */
@Composable
fun TranslatableTextBlock(
    contentKey: String,
    rawText: String,
    controller: ChatTranslationController,
    modifier: Modifier = Modifier,
    textModifier: Modifier = Modifier,
    textStyle: TextStyle = MaterialTheme.typography.bodyMedium,
    textColor: Color = MaterialTheme.colorScheme.onSurface,
    selectable: Boolean = false,
    onLinkClick: ((String) -> Unit)? = null,
    resolveAgentName: ((UUID) -> String?)? = null,
    resolveGroupName: ((UUID) -> String?)? = null,
    textTransform: (@Composable (String) -> AnnotatedString)? = null,
    onTextLayout: ((TextLayoutResult) -> Unit)? = null,
) {
    val contentStates by controller.contentStates.collectAsStateWithLifecycle()
    TranslatableTextBlock(
        contentKey = contentKey,
        rawText = rawText,
        translationState = contentStates[contentKey],
        onTranslate = { controller.translateContent(contentKey, rawText) },
        onToggleOriginal = { controller.toggleContentOriginal(contentKey) },
        onRetry = { controller.translateContent(contentKey, rawText) },
        modifier = modifier,
        textModifier = textModifier,
        textStyle = textStyle,
        textColor = textColor,
        selectable = selectable,
        onLinkClick = onLinkClick,
        resolveAgentName = resolveAgentName,
        resolveGroupName = resolveGroupName,
        textTransform = textTransform,
        onTextLayout = onTextLayout,
    )
}

/**
 * Surfaces [ModelDownloadConfirmationDialog] whenever a non-chat reader surface triggers a
 * pending offline language pack download prompt (`prompt.contentKey != null`).
 */
@Composable
fun ReaderModelDownloadConfirmationHost(
    controller: ChatTranslationController,
) {
    val pendingDownloadPrompt by controller.pendingDownloadPrompt.collectAsStateWithLifecycle()
    val readerPrompt = pendingDownloadPrompt?.takeIf { it.contentKey != null }
    readerPrompt?.let { prompt ->
        ModelDownloadConfirmationDialog(
            prompt = prompt,
            onConfirm = { controller.confirmPendingModelDownload(allowMetered = true) },
            onDismiss = { controller.dismissPendingModelDownload() },
        )
    }
}

/**
 * State of the live outgoing composer translation preview.
 */
data class OutgoingTranslationPreviewState(
    val translatedText: String? = null,
    val isLoading: Boolean = false,
    val isExcluded: Boolean = false,
    val errorMessage: String? = null,
    val sourceText: String = "",
)

private val EMPTY_OUTGOING_TRANSLATION_PREVIEW = OutgoingTranslationPreviewState()

/**
 * Debounced outgoing translation preview helper enforcing slash-command, RLVa, gesture-trigger,
 * and SLURL guardrails before sending.
 */
@Composable
fun rememberOutgoingTranslationPreview(
    host: ViewerHost,
    enabled: Boolean,
    draftText: String,
    replyLanguageCode: String,
    isLocalChat: Boolean,
): OutgoingTranslationPreviewState {
    if (!enabled) {
        return EMPTY_OUTGOING_TRANSLATION_PREVIEW
    }
    val activeGestures by host.session.activeGestures.collectAsStateWithLifecycle()
    val chatBarCommandLineEnabled by host.chatBarCommandLineEnabled.collectAsStateWithLifecycle()
    val chatAutoReplaceEnabled by host.chatAutoReplaceEnabled.collectAsStateWithLifecycle()
    val chatAutoReplaceLists by host.chatAutoReplaceLists.collectAsStateWithLifecycle()
    val sessionEpoch by host.chatTranslationController.sessionEpoch.collectAsStateWithLifecycle()
    var previewState by remember { mutableStateOf(OutgoingTranslationPreviewState()) }

    val packRequiredMessage = stringResource(UiComponentsR.string.social_chat_translation_pack_required)

    LaunchedEffect(
        enabled,
        draftText,
        replyLanguageCode,
        isLocalChat,
        activeGestures,
        chatBarCommandLineEnabled,
        chatAutoReplaceEnabled,
        chatAutoReplaceLists,
        sessionEpoch,
    ) {
        ChatDraftRecompositionHooks.onOutgoingTranslationEffectLaunched?.invoke()
        if (!enabled) {
            previewState = OutgoingTranslationPreviewState()
            return@LaunchedEffect
        }
        val trimmed = draftText.trim()
        if (trimmed.isEmpty()) {
            previewState = OutgoingTranslationPreviewState()
            return@LaunchedEffect
        }
        val expandedText = if (chatAutoReplaceEnabled && chatAutoReplaceLists.isNotEmpty()) {
            app.linkpoint.core.chat.ChatAutoReplaceEngine.expandFinalWordOnSend(
                text = trimmed,
                lists = chatAutoReplaceLists,
                isLocalChat = isLocalChat,
                commandLineEnabled = chatBarCommandLineEnabled,
                isViewerCommandInput = { raw -> isViewerChatBarCommandInput(raw, chatBarCommandLineEnabled) },
            )
        } else {
            trimmed
        }
        val rlvaRestricted = isLocalChat && !host.session.rlva.canSendChat(0)
        val matchesGesture = isLocalChat && GestureEngine.matchChatTrigger(expandedText, activeGestures) != null
        val isChatBarCommand = isLocalChat && isViewerChatBarCommandInput(
            raw = expandedText,
            commandLineEnabled = chatBarCommandLineEnabled,
        )
        if (
            isChatBarCommand ||
            TranslationExclusionPolicy.shouldExclude(
                text = expandedText,
                isSystemMessage = false,
                isRlvaRestricted = rlvaRestricted,
                matchesGestureTrigger = matchesGesture,
            )
        ) {
            previewState = OutgoingTranslationPreviewState(isExcluded = true)
            return@LaunchedEffect
        }

        previewState = previewState.copy(isLoading = true, isExcluded = false, errorMessage = null)
        delay(220L)
        when (
            val result = host.chatTranslationController.translateOutgoing(
                text = expandedText,
                replyTargetLanguage = replyLanguageCode,
                isRlvaRestricted = rlvaRestricted,
                matchesGestureTrigger = matchesGesture,
            )
        ) {
            is TranslationResult.Translated -> {
                previewState = OutgoingTranslationPreviewState(
                    translatedText = result.translatedText,
                    sourceText = expandedText,
                )
            }

            is TranslationResult.Skipped -> {
                previewState = OutgoingTranslationPreviewState(
                    isExcluded = result.reason == app.linkpoint.core.chat.TranslationSkipReason.EXCLUDED_CONTENT,
                )
            }

            is TranslationResult.ModelDownloadRequired -> {
                previewState = OutgoingTranslationPreviewState(
                    errorMessage = packRequiredMessage,
                )
            }

            is TranslationResult.Error -> {
                previewState = OutgoingTranslationPreviewState(
                    errorMessage = result.message,
                )
            }
        }
    }

    return previewState
}

/**
 * Slim docked outgoing translation preview strip rendered above the chat composer, matching the
 * approved `Reply in ES` / `Sending in Spanish: ...` Stitch mockup.
 */
@Composable
fun OutgoingTranslationPreviewStrip(
    replyLanguageCode: String,
    previewState: OutgoingTranslationPreviewState,
    onPickLanguage: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    surfaceRole: ThemedSurfaceRole = ThemedSurfaceRole.CARD,
) {
    val cs = MaterialTheme.colorScheme
    val langName = SupportedTranslationLanguages.displayNameFor(replyLanguageCode)
    val previewLine = when {
        previewState.isExcluded -> stringResource(UiComponentsR.string.social_chat_reply_preview_excluded)

        previewState.isLoading -> stringResource(UiComponentsR.string.social_chat_translating)

        !previewState.errorMessage.isNullOrBlank() -> previewState.errorMessage

        !previewState.translatedText.isNullOrBlank() ->
            stringResource(UiComponentsR.string.social_chat_reply_preview_sending, langName, previewState.translatedText)

        else -> stringResource(UiComponentsR.string.social_chat_reply_preview_hint, langName)
    }

    val isViewportOverlay = surfaceRole == ThemedSurfaceRole.VIEWPORT_OVERLAY
    ThemedSurface(
        role = surfaceRole,
        containerColor = cs.surfaceContainerLow,
        useDefaultBorder = isViewportOverlay,
        allowBorderlessInBrutalist = !isViewportOverlay,
        modifier = modifier
            .fillMaxWidth()
            .testTag("chat_outgoing_translation_preview"),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(Modifier.fillMaxWidth()) {
            if (!isViewportOverlay) {
                ThemedHorizontalDivider(
                    style = ThemedDividerStyle.SUBTLE,
                    modifier = Modifier.testTag("chat_outgoing_translation_preview_divider"),
                )
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = LocalLinkpointDensity.current.listSpacing, vertical = LocalLinkpointDensity.current.microSpacing),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            ) {
                ThemedChip(
                    label = stringResource(UiComponentsR.string.social_chat_reply_in_chip, replyLanguageCode.uppercase()),
                    active = true,
                    // ui-audio-quiet: opens reply language picker modal which emits DRAWER_OPEN
                    playInteractionSound = false,
                    onClick = onPickLanguage,
                    modifier = Modifier.testTag("chat_reply_language_chip"),
                )
                if (!previewState.errorMessage.isNullOrBlank()) {
                    ThemedInlineStatusText(
                        text = previewLine,
                        style = MaterialTheme.typography.bodySmall,
                        color = contentCs.error,
                        liveRegionMode = LiveRegionMode.Assertive,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("chat_reply_preview_text"),
                    )
                } else {
                    Text(
                        text = previewLine,
                        style = MaterialTheme.typography.bodySmall,
                        color = contentCs.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("chat_reply_preview_text"),
                    )
                }
                ThemedIconButton(
                    onClick = onClose,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("chat_reply_preview_close"),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Action.Close,
                        contentDescription = stringResource(UiComponentsR.string.social_chat_reply_translate_close_cd),
                        tint = contentCs.onSurfaceVariant,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        }
    }
}

/**
 * Confirmation dialog prompting the resident before downloading an ~30 MB offline ML Kit
 * language pack (especially when Wi-Fi-only downloads are active on a metered network).
 */
@Composable
fun ModelDownloadConfirmationDialog(
    prompt: PendingModelDownloadPrompt,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    val srcName = SupportedTranslationLanguages.displayNameFor(prompt.sourceLanguage)
    val dstName = SupportedTranslationLanguages.displayNameFor(prompt.targetLanguage)
    val titleRes = if (prompt.isLowStorage) {
        UiComponentsR.string.social_chat_model_download_low_storage_title
    } else {
        UiComponentsR.string.social_chat_model_download_title
    }
    val body = when {
        prompt.isLowStorage -> stringResource(
            UiComponentsR.string.social_chat_model_download_low_storage_body,
            srcName,
            dstName,
            prompt.estimatedSizeMb,
        )

        prompt.isMeteredConnection && prompt.wifiOnlyEnabled -> stringResource(
            UiComponentsR.string.social_chat_model_download_metered_body,
            srcName,
            dstName,
            prompt.estimatedSizeMb,
        )

        else -> stringResource(
            UiComponentsR.string.social_chat_model_download_body,
            srcName,
            dstName,
            prompt.estimatedSizeMb,
        )
    }
    ThemedAlertDialog(
        onDismissRequest = onDismiss,
        title = stringResource(titleRes),
        text = { Text(body) },
        confirmButton = {
            if (prompt.isLowStorage) {
                ThemedButton(
                    onClick = onDismiss,
                    modifier = Modifier.testTag("model_download_low_storage_dismiss_button"),
                ) {
                    Text(stringResource(UiComponentsR.string.social_chat_model_download_cancel))
                }
            } else {
                ThemedButton(
                    onClick = onConfirm,
                    modifier = Modifier.testTag("model_download_confirm_button"),
                ) {
                    Text(stringResource(UiComponentsR.string.social_chat_model_download_confirm))
                }
            }
        },
        dismissButton = if (prompt.isLowStorage) {
            null
        } else {
            {
                ThemedButton(
                    onClick = onDismiss,
                    variant = ThemedButtonVariant.TEXT,
                    modifier = Modifier.testTag("model_download_cancel_button"),
                ) {
                    Text(stringResource(UiComponentsR.string.social_chat_model_download_cancel))
                }
            }
        },
        modifier = Modifier.testTag("model_download_confirmation_dialog"),
    )
}
