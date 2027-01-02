package app.linkpoint.viewer.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.shape.CutCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.viewer.ChatDraftKey
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.AccountAccentColor
import app.linkpoint.viewer.theme.CYBERPUNK_CHAMFER_CUT_SIZE
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.SurfaceCornerFrame
import app.linkpoint.viewer.theme.cyberpunkChamferShape
import app.linkpoint.viewer.theme.rememberEffectiveHighContrast
import app.linkpoint.viewer.ui.components.AdaptiveActionBarDefaults
import app.linkpoint.viewer.ui.components.AdaptiveActionItem
import app.linkpoint.viewer.ui.components.AdaptiveComposerInputBar
import app.linkpoint.viewer.ui.components.ChromeSurfaceFramingSpec
import app.linkpoint.viewer.ui.components.HapticEffect
import app.linkpoint.viewer.ui.components.LocalUiAudioFeedback
import app.linkpoint.viewer.ui.components.PanelContentWidthPolicy
import app.linkpoint.viewer.ui.components.PipBoyTerminalPromptPrefix
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.effectiveResponsiveMaxWidth
import app.linkpoint.viewer.ui.components.linkpointAssertiveAlert
import app.linkpoint.viewer.ui.components.linkpointFieldError
import app.linkpoint.viewer.ui.components.rememberChromeSurfaceFrame
import app.linkpoint.viewer.ui.components.rememberHapticPerformer
import app.linkpoint.viewer.ui.components.rememberPipBoyRuntimeContrastTokens
import app.linkpoint.viewer.ui.components.rememberResolvedAccountAccentColor
import app.linkpoint.viewer.ui.components.resolveChromeSurfaceFramingSpec
import app.linkpoint.viewer.voice.AndroidSpeechRecognizerClient
import app.linkpoint.viewer.voice.ChatVoiceDictationController
import app.linkpoint.viewer.voice.DictationState
import app.linkpoint.feature.social.R as FeatureSocialR
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

/**
 * Lower bound for full-width chat's inline controls. The existing compact layout moves the
 * optional leading action and secondary actions into its overflow menu before they starve input.
 * Actual label-sized controls can be wider than the minimum touch-target slots.
 */
fun chatComposerCompactWidthThreshold(
    secondaryActionCount: Int,
    hasLeadingControl: Boolean,
    horizontalPadding: Dp,
    horizontalSpacing: Dp,
): Dp {
    val fixedSlotCount = 1 + secondaryActionCount.coerceAtLeast(0) + if (hasLeadingControl) 1 else 0
    val minimumInlineWidth = AdaptiveActionBarDefaults.MIN_COMPOSER_INPUT_WIDTH +
        (AdaptiveActionBarDefaults.MIN_TOUCH_TARGET + horizontalSpacing) * fixedSlotCount +
        horizontalPadding * 2
    return maxOf(AdaptiveActionBarDefaults.COMPACT_WIDTH_THRESHOLD, minimumInlineWidth)
}

/**
 * Resolves the surface clip [Shape] for [Composer]. Uses [CutCornerShape] matching [chamferSize]
 * when [SurfaceCornerFrame.STARGATE_TACTICAL_FRAME] is active, [cyberpunkChamferShape] matching
 * [cyberpunkCutSize] when [SurfaceCornerFrame.CYBERPUNK_CORNER_TICKS] is active so the bar fill
 * stays clipped inside the diagonal corner ticks, and [RectangleShape] otherwise.
 */
fun resolveChatComposerBarShape(
    surfaceCornerFrame: SurfaceCornerFrame,
    chamferSize: Dp,
    cyberpunkCutSize: Dp = CYBERPUNK_CHAMFER_CUT_SIZE,
): Shape = when (surfaceCornerFrame) {
    SurfaceCornerFrame.STARGATE_TACTICAL_FRAME -> CutCornerShape(chamferSize)
    SurfaceCornerFrame.CYBERPUNK_CORNER_TICKS -> cyberpunkChamferShape(cyberpunkCutSize)
    else -> RectangleShape
}

/**
 * Resolves the explicit [Shape] override for [Composer]'s multi-line `ThemedTextField`. Keeps
 * [RectangleShape] for Pip-Boy's sharp terminal prompt frame and returns `null` for all other
 * layout packs so `resolveThemedTextFieldShape` selects `look.multilineInputShape` for the
 * `maxLines = 4` composer.
 */
fun resolveChatComposerInputShape(
    isPipBoy: Boolean,
): Shape? = if (isPipBoy) RectangleShape else null

/**
 * Shows the flush top divider only when [Composer] has neither an explicit surface border nor a
 * corner frame that already owns the outer perimeter (e.g. Art Deco stepped frame or Stargate
 * tactical frame).
 */
fun shouldShowChatComposerTopDivider(
    barChrome: ChromeSurfaceFramingSpec,
): Boolean = barChrome.surfaceBorder == null && !barChrome.frameOwnsOuterBorder

/**
 * Returns `true` when [keyEvent] is an unmodified hardware `Enter` or `NumPadEnter` key-down and
 * no IME composing span is active, so multiline [Composer] sends instead of inserting a newline.
 */
fun shouldSendOnChatComposerHardwareEnter(
    keyEvent: KeyEvent,
    hasActiveComposition: Boolean,
): Boolean = keyEvent.type == KeyEventType.KeyDown &&
    (keyEvent.key == Key.Enter || keyEvent.key == Key.NumPadEnter) &&
    !keyEvent.isShiftPressed &&
    !keyEvent.isCtrlPressed &&
    !keyEvent.isAltPressed &&
    !keyEvent.isMetaPressed &&
    !hasActiveComposition

/**
 * Returns `true` when [keyEvent] is `Shift+Enter` or `Shift+NumPadEnter` key-down with no other
 * modifiers and no active IME composition, so multiline [Composer] inserts a newline.
 */
fun shouldInsertNewlineOnChatComposerHardwareEnter(
    keyEvent: KeyEvent,
    hasActiveComposition: Boolean,
): Boolean = keyEvent.type == KeyEventType.KeyDown &&
    (keyEvent.key == Key.Enter || keyEvent.key == Key.NumPadEnter) &&
    keyEvent.isShiftPressed &&
    !keyEvent.isCtrlPressed &&
    !keyEvent.isAltPressed &&
    !keyEvent.isMetaPressed &&
    !hasActiveComposition

fun insertChatComposerNewlineAtSelection(value: TextFieldValue): TextFieldValue {
    val start = value.selection.min.coerceIn(0, value.text.length)
    val end = value.selection.max.coerceIn(start, value.text.length)
    val updatedText = buildString(value.text.length - (end - start) + 1) {
        append(value.text, 0, start)
        append('\n')
        append(value.text, end, value.text.length)
    }
    return value.copy(
        text = updatedText,
        selection = TextRange(start + 1),
        composition = null,
    )
}

@Composable
fun Composer(
    host: ViewerHost,
    text: String,
    onText: (String) -> Unit,
    hint: String,
    accessibilityLabel: String = hint,
    errorMessage: String? = null,
    onFocusChange: (Boolean) -> Unit = {},
    dictationKey: Any = Unit,
    isLocalChat: Boolean = false,
    canAutoSend: Boolean = true,
    onDictationError: ((String) -> Unit)? = null,
    leadingControl: (@Composable () -> Unit)? = null,
    leadingOverflowActions: List<AdaptiveActionItem> = emptyList(),
    replyTranslateEnabled: Boolean = false,
    onToggleReplyTranslate: (() -> Unit)? = null,
    roleplayStripExpanded: Boolean = false,
    onToggleRoleplayStrip: (() -> Unit)? = null,
    roleplayStrip: (@Composable () -> Unit)? = null,
    replyTemplatesStripExpanded: Boolean = false,
    onToggleReplyTemplatesStrip: (() -> Unit)? = null,
    replyTemplatesStrip: (@Composable () -> Unit)? = null,
    smartReplyBanner: (@Composable () -> Unit)? = null,
    previewBanner: (@Composable () -> Unit)? = null,
    widthPolicy: PanelContentWidthPolicy = PanelContentWidthPolicy.READING,
    onSend: (String) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val performHaptic = rememberHapticPerformer()
    val performUiAudio = LocalUiAudioFeedback.current
    val autoSendDictatedChat by host.autoSendDictatedChat.collectAsStateWithLifecycle()
    val recentEmojiShortcodes by host.recentEmojiShortcodes.collectAsStateWithLifecycle()
    val composerAccountIdentity = rememberComposerAccountIdentity(host)
    val showSendingAsBadge = composerAccountIdentity.showSendingAsBadge
    val activeAccountName = composerAccountIdentity.activeAccountName
    val activeAccountAccentPreset = composerAccountIdentity.accentPreset
    val activeAccountRoleBadge = composerAccountIdentity.roleBadge
    var emojiPickerOpen by rememberSaveable(dictationKey) { mutableStateOf(false) }
    val autoReplace = rememberChatAutoReplaceController(
        host = host,
        text = text,
        onTextChange = onText,
        isLocalChat = isLocalChat,
        resetKey = dictationKey,
    )
    val composerAssist = rememberChatComposerAssistController(
        host = host,
        threadKey = (dictationKey as? ChatDraftKey) ?: ChatDraftKey.Local,
        autoReplace = autoReplace,
    )
    val testHooks = LocalComposerDictationTestHooks.current
    val speechRecognitionAvailable = remember(context, testHooks) {
        testHooks?.isAvailable ?: AndroidSpeechRecognizerClient.isRecognitionAvailable(context)
    }
    val dictationController = remember(
        context,
        host.session.voice,
        host.spokenReadout,
        host.audioFocusCoordinator,
        host.systemAudioPolicyGate,
        testHooks,
    ) {
        testHooks?.controllerFactory?.invoke()
            ?: ChatVoiceDictationController(
                context = context,
                voiceController = host.session.voice,
                onListeningStateChanged = host::onDictationStateChanged,
                audioFocusCoordinator = host.audioFocusCoordinator,
                systemAudioPolicyGate = host.systemAudioPolicyGate,
            )
    }
    val dictationState by dictationController.state.collectAsStateWithLifecycle()
    var dictationBaseText by rememberSaveable { mutableStateOf("") }
    var lastHandledDictationSeq by remember(dictationController) { mutableLongStateOf(0L) }
    val micPermissionDeniedMsg = stringResource(UiComponentsR.string.world_world_chat_bar_dictate_permission_denied)

    DisposableEffect(lifecycleOwner, dictationController) {
        lifecycleOwner.lifecycle.addObserver(dictationController)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(dictationController)
            dictationController.release()
        }
    }
    DisposableEffect(dictationKey, dictationController) {
        onDispose {
            dictationController.cancel()
        }
    }

    fun startDictation() {
        dictationBaseText = autoReplace.fieldValue.text
        performHaptic(HapticEffect.TOGGLE_ON)
        dictationController.startListening()
    }

    val dictateMicRequester = rememberMicrophonePermissionRequester(
        host = host,
        reason = MicrophonePermissionReason.DICTATION,
        onGranted = { startDictation() },
        onDenied = {
            performHaptic(HapticEffect.REJECT)
            onDictationError?.invoke(micPermissionDeniedMsg)
        },
    )

    fun sendWithText(outgoingText: String) {
        if (dictationState is DictationState.Listening) {
            dictationController.cancel()
        }
        val draftKey = dictationKey as? ChatDraftKey
        val clearRevisionBefore = draftKey?.let { host.chatDrafts.clearRevision() }
        val expanded = autoReplace.expandForSend(outgoingText)
        autoReplace.resetTransientState()
        onSend(expanded)
        if (
            draftKey != null &&
            clearRevisionBefore != null &&
            host.chatDrafts.clearRevision() != clearRevisionBefore &&
            host.chatDrafts.draftFor(draftKey).isEmpty()
        ) {
            autoReplace.clearFieldValue()
        }
    }

    LaunchedEffect(dictationState) {
        when (val ds = dictationState) {
            is DictationState.Listening -> {
                if (ds.partialText.isNotEmpty()) {
                    onText(mergeDictatedText(dictationBaseText, ds.partialText))
                }
            }

            is DictationState.Result -> {
                if (ds.sequence != lastHandledDictationSeq) {
                    lastHandledDictationSeq = ds.sequence
                    val merged = mergeDictatedText(dictationBaseText, ds.finalText)
                    onText(merged)
                    dictationController.acknowledgeOutcome()
                    if (autoSendDictatedChat && canAutoSend && merged.isNotBlank()) {
                        sendWithText(merged)
                    } else {
                        performHaptic(HapticEffect.CONFIRM)
                    }
                }
            }

            is DictationState.Error -> {
                if (ds.sequence != lastHandledDictationSeq) {
                    lastHandledDictationSeq = ds.sequence
                    performHaptic(HapticEffect.REJECT)
                    onDictationError?.invoke(ds.message.asString(context))
                    dictationController.acknowledgeOutcome()
                }
            }

            DictationState.Idle -> Unit
        }
    }

    var isFocused by remember { mutableStateOf(false) }
    DisposableEffect(Unit) {
        onDispose {
            if (isFocused) onFocusChange(false)
        }
    }
    val pack = LocalLinkpointLayout.current
    val isPipBoy = pack.navChrome == NavChrome.PIP_BOY
    val lp = LocalLinkpoint.current
    val look = LocalLinkpointLook.current
    val isCommandPromptChrome = look.isCommandPromptChrome
    val readingMeasure = effectiveResponsiveMaxWidth(maxWidth = 760.dp, lookMeasure = look.measure)
    val composerContainerColor = if (isCommandPromptChrome) cs.background else cs.surfaceContainerLow
    val effectiveHighContrast = rememberEffectiveHighContrast(look)
    val pipBoyTokens = if (isCommandPromptChrome) {
        rememberPipBoyRuntimeContrastTokens(
            colorScheme = cs,
            isLight = lp.isLight,
            trackOutline = lp.trackOutline,
            look = look,
            highContrast = effectiveHighContrast,
        )
    } else {
        null
    }
    val barChrome = resolveChromeSurfaceFramingSpec(
        pack = pack,
        colorScheme = cs,
        containerColor = composerContainerColor,
        border = if (isPipBoy && pipBoyTokens != null) look.borderStroke(color = pipBoyTokens.composerBorder) else null,
        chamferSize = pack.cornerSmall.coerceAtLeast(4.dp),
        highContrast = if (isPipBoy) effectiveHighContrast else look.highContrast,
    )
    val composerBarShape = resolveChatComposerBarShape(
        surfaceCornerFrame = barChrome.surfaceCornerFrame,
        chamferSize = barChrome.chamferSize,
    )
    val composerBarModifier = Modifier
        .fillMaxWidth()
        .shellOverlayBottomPadding()
        .rememberChromeSurfaceFrame(
            pack = pack,
            colorScheme = cs,
            containerColor = composerContainerColor,
            chamferSize = barChrome.chamferSize,
            includePipBoyBrackets = isPipBoy,
            includeCyberpunkCornerTicks = true,
        )
        .testTag("chat_composer_bar")
    ThemedSurface(
        role = ThemedSurfaceRole.PANEL,
        shape = composerBarShape,
        containerColor = composerContainerColor,
        border = barChrome.surfaceBorder,
        useDefaultBorder = false,
        modifier = composerBarModifier,
    ) {
        val contentCs = MaterialTheme.colorScheme
        val activeAccountAccentColor = rememberResolvedAccountAccentColor(
            accent = activeAccountAccentPreset,
            surfaceColor = composerContainerColor,
        )
        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            if (shouldShowChatComposerTopDivider(barChrome)) {
                ThemedHorizontalDivider(
                    modifier = Modifier.testTag("chat_composer_top_divider"),
                    color = if (showSendingAsBadge) activeAccountAccentColor else (barChrome.dividerColor ?: Color.Unspecified),
                )
            }
            val contentWidthModifier = if (widthPolicy == PanelContentWidthPolicy.READING) {
                Modifier.widthIn(max = readingMeasure)
            } else {
                Modifier
            }
            Column(modifier = contentWidthModifier.fillMaxWidth()) {
                val listeningState = dictationState as? DictationState.Listening
                if (listeningState != null) {
                    ChatComposerDictationBanner(listeningState = listeningState)
                }
                ChatAutoReplaceUndoBanner(
                    edit = autoReplace.pendingUndo,
                    onUndo = autoReplace.onUndo,
                    modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.textButtonHorizontalPadding, vertical = LocalLinkpointDensity.current.microSpacing),
                )
                smartReplyBanner?.invoke()
                previewBanner?.invoke()
                if (roleplayStripExpanded) {
                    roleplayStrip?.invoke()
                }
                if (replyTemplatesStripExpanded) {
                    replyTemplatesStrip?.invoke()
                }
                ChatComposerAssistStrip(
                    controller = composerAssist,
                    modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.textButtonHorizontalPadding, vertical = LocalLinkpointDensity.current.microSpacing),
                )
                val isListening = dictationState is DictationState.Listening
                val dictateStateLabel = if (isListening) {
                    stringResource(FeatureSocialR.string.world_world_chat_bar_dictate_state_listening)
                } else {
                    stringResource(FeatureSocialR.string.world_world_chat_bar_dictate_state_idle)
                }
                val dictateActionLabel = if (isListening) {
                    stringResource(FeatureSocialR.string.world_world_chat_bar_dictate_stop)
                } else {
                    stringResource(FeatureSocialR.string.world_world_chat_bar_dictate_start)
                }
                val historyRecallLabel = stringResource(FeatureSocialR.string.social_chat_history_prev_cd)
                val emojiPickerLabel = stringResource(FeatureSocialR.string.social_chat_emoji_picker_cd)
                val replyTranslateLabel = stringResource(FeatureSocialR.string.social_chat_reply_translate_toggle_cd)
                val roleplayToggleLabel = stringResource(FeatureSocialR.string.roleplay_strip_toggle_cd)
                val replyTemplatesToggleLabel = stringResource(FeatureSocialR.string.im_merchant_templates_toggle_cd)
                val composerSecondaryActions = buildList {
                    if (composerAssist.hasHistory && !composerAssist.isRecalling && autoReplace.fieldValue.text.isEmpty()) {
                        add(
                            AdaptiveActionItem(
                                label = historyRecallLabel,
                                icon = LinkpointIcons.Nav.ChevronUp,
                                iconTint = contentCs.onSurfaceVariant,
                                onClick = composerAssist.onRecallPrevious,
                                testTag = "chat_composer_history_recall",
                            ),
                        )
                    }
                    add(
                        AdaptiveActionItem(
                            label = emojiPickerLabel,
                            icon = LinkpointIcons.Comms.EmojiGesture,
                            selected = emojiPickerOpen,
                            iconTint = if (emojiPickerOpen) null else contentCs.onSurfaceVariant,
                            onClick = { emojiPickerOpen = !emojiPickerOpen },
                            testTag = "chat_composer_emoji_toggle",
                        ),
                    )
                    if (speechRecognitionAvailable) {
                        add(
                            AdaptiveActionItem(
                                label = dictateActionLabel,
                                icon = if (isListening) LinkpointIcons.Media.Stop else LinkpointIcons.Media.VoiceMic,
                                iconTint = if (isListening) contentCs.error else contentCs.onSurfaceVariant,
                                stateDescription = dictateStateLabel,
                                // ui-audio-quiet: voice dictation trigger avoids polluting microphone capture
                                playInteractionSound = false,
                                onClick = {
                                    if (isListening) {
                                        performHaptic(HapticEffect.TOGGLE_OFF)
                                        dictationController.stopListening()
                                    } else {
                                        dictateMicRequester.request()
                                    }
                                },
                                testTag = "chat_composer_dictate",
                            ),
                        )
                    }
                    if (onToggleReplyTranslate != null) {
                        add(
                            AdaptiveActionItem(
                                label = replyTranslateLabel,
                                icon = LinkpointIcons.System.Locale,
                                selected = replyTranslateEnabled,
                                iconTint = if (replyTranslateEnabled) null else contentCs.onSurfaceVariant,
                                onClick = onToggleReplyTranslate,
                                testTag = "chat_composer_translate_toggle",
                            ),
                        )
                    }
                    if (onToggleRoleplayStrip != null) {
                        add(
                            AdaptiveActionItem(
                                label = roleplayToggleLabel,
                                icon = LinkpointIcons.System.EffectsSparkle,
                                selected = roleplayStripExpanded,
                                iconTint = if (roleplayStripExpanded) null else contentCs.onSurfaceVariant,
                                onClick = onToggleRoleplayStrip,
                                testTag = "chat_composer_roleplay_toggle",
                            ),
                        )
                    }
                    if (onToggleReplyTemplatesStrip != null) {
                        add(
                            AdaptiveActionItem(
                                label = replyTemplatesToggleLabel,
                                icon = LinkpointIcons.Comms.Reply,
                                selected = replyTemplatesStripExpanded,
                                iconTint = if (replyTemplatesStripExpanded) null else contentCs.onSurfaceVariant,
                                onClick = onToggleReplyTemplatesStrip,
                                testTag = "chat_composer_reply_templates_toggle",
                            ),
                        )
                    }
                }
                val composerHorizontalPadding = LocalLinkpointDensity.current.textButtonHorizontalPadding
                val composerHorizontalSpacing = 6.dp
                if (showSendingAsBadge && activeAccountName.isNotBlank()) {
                    ChatComposerSendingAsBadge(
                        activeAccountName = activeAccountName,
                        roleBadge = activeAccountRoleBadge,
                        accentColor = activeAccountAccentColor,
                        horizontalPadding = composerHorizontalPadding,
                    )
                }
                AdaptiveComposerInputBar(
                    contentPadding = PaddingValues(horizontal = composerHorizontalPadding, vertical = LocalLinkpointDensity.current.compactSpacing),
                    horizontalSpacing = composerHorizontalSpacing,
                    compactWidthThreshold = maxOf(
                        680.dp,
                        chatComposerCompactWidthThreshold(
                            secondaryActionCount = composerSecondaryActions.size,
                            hasLeadingControl = leadingControl != null,
                            horizontalPadding = composerHorizontalPadding,
                            horizontalSpacing = composerHorizontalSpacing,
                        ),
                    ),
                    leadingContent = leadingControl,
                    leadingOverflowActions = leadingOverflowActions,
                    secondaryActions = composerSecondaryActions,
                    overflowButtonTestTag = "chat_composer_more_button",
                    overflowMenuTestTag = "chat_composer_more_menu",
                    input = {
                        ThemedTextField(
                            value = autoReplace.fieldValue,
                            onValueChange = composerAssist.onFieldValueChange,
                            textStyle = if (isCommandPromptChrome) {
                                MaterialTheme.typography.bodyLarge.copy(fontFamily = look.monoFontFamily)
                            } else {
                                MaterialTheme.typography.bodyLarge
                            },
                            leadingIcon = if (isCommandPromptChrome) {
                                { PipBoyTerminalPromptPrefix(testTagValue = "chat_composer_pipboy_prompt") }
                            } else {
                                null
                            },
                            placeholder = {
                                Text(
                                    text = hint,
                                    style = if (isCommandPromptChrome) {
                                        MaterialTheme.typography.bodyLarge.copy(fontFamily = look.monoFontFamily)
                                    } else {
                                        MaterialTheme.typography.bodyLarge
                                    },
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            },
                            accessibilityLabel = accessibilityLabel,
                            isError = errorMessage != null,
                            supportingText = errorMessage?.let { msg ->
                                {
                                    Text(
                                        text = msg,
                                        modifier = Modifier
                                            .testTag("chat_composer_error")
                                            .linkpointAssertiveAlert(),
                                    )
                                }
                            },
                            shape = resolveChatComposerInputShape(
                                isPipBoy = isPipBoy,
                            ),
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                            keyboardActions = KeyboardActions(
                                onSend = {
                                    val currentText = autoReplace.fieldValue.text
                                    if (currentText.isNotBlank()) sendWithText(currentText)
                                },
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .defaultMinSize(minWidth = 48.dp)
                                .onPreviewKeyEvent { keyEvent ->
                                    if (
                                        composerAssist.handlePreviewKeyEvent(
                                            keyEvent = keyEvent,
                                            performUiAudio = performUiAudio,
                                        )
                                    ) {
                                        true
                                    } else if (
                                        shouldSendOnChatComposerHardwareEnter(
                                            keyEvent = keyEvent,
                                            hasActiveComposition = autoReplace.fieldValue.composition != null,
                                        )
                                    ) {
                                        val currentText = autoReplace.fieldValue.text
                                        if (currentText.isNotBlank()) sendWithText(currentText)
                                        true
                                    } else if (
                                        shouldInsertNewlineOnChatComposerHardwareEnter(
                                            keyEvent = keyEvent,
                                            hasActiveComposition = autoReplace.fieldValue.composition != null,
                                        )
                                    ) {
                                        composerAssist.onFieldValueChange(
                                            insertChatComposerNewlineAtSelection(autoReplace.fieldValue),
                                        )
                                        true
                                    } else {
                                        false
                                    }
                                }
                                .onFocusChanged {
                                    isFocused = it.isFocused
                                    onFocusChange(it.isFocused)
                                }
                                .linkpointFieldError(errorMessage)
                                .testTag("chat_composer_input"),
                            maxLines = 4,
                        )
                    },
                    primarySubmit = {
                        val currentText = autoReplace.fieldValue.text
                        ThemedIconButton(
                            onClick = { sendWithText(currentText) },
                            enabled = currentText.isNotBlank(),
                            modifier = Modifier
                                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                .testTag("chat_composer_send"),
                        ) {
                            Icon(LinkpointIcons.Comms.Send, stringResource(FeatureSocialR.string.chat_composer_send_cd))
                        }
                    },
                )
            }
        }
    }
    if (emojiPickerOpen) {
        ChatEmojiPickerSheet(
            recentShortcodes = recentEmojiShortcodes,
            onSelectEmoji = composerAssist.onInsertEmoji,
            onDismiss = { emojiPickerOpen = false },
        )
    }
}

private data class ComposerAccountIdentity(
    val showSendingAsBadge: Boolean,
    val activeAccountName: String,
    val accentPreset: AccountAccentColor,
    val roleBadge: String?,
)

@Composable
private fun rememberComposerAccountIdentity(host: ViewerHost): ComposerAccountIdentity {
    val savedAccounts by host.savedAccounts.collectAsStateWithLifecycle()
    val companionAlts by host.companionAlts.collectAsStateWithLifecycle()
    val activeAccountName = host.activeAccountLabel()
    val activeAccountProfile = remember(savedAccounts, host.prefs.gridKey, activeAccountName) {
        savedAccounts.firstOrNull { account ->
            account.gridKey == host.prefs.gridKey &&
                account.residentName.equals(activeAccountName, ignoreCase = true)
        }
    }
    val accentPreset = remember(activeAccountProfile, host.prefs.gridKey, activeAccountName) {
        activeAccountProfile?.resolvedAccentColor()
            ?: AccountAccentColor.defaultForIdentity(host.prefs.gridKey, activeAccountName.ifBlank { "default" })
    }
    return ComposerAccountIdentity(
        showSendingAsBadge = savedAccounts.size > 1 || companionAlts.isNotEmpty(),
        activeAccountName = activeAccountName,
        accentPreset = accentPreset,
        roleBadge = activeAccountProfile?.sanitizedRoleBadge(),
    )
}

@Composable
private fun ChatComposerSendingAsBadge(
    activeAccountName: String,
    roleBadge: String?,
    accentColor: Color,
    horizontalPadding: Dp,
) {
    val look = LocalLinkpointLook.current
    val sendingAsText = if (roleBadge != null) {
        stringResource(
            FeatureSocialR.string.chat_composer_sending_as_with_role,
            activeAccountName,
            roleBadge,
        )
    } else {
        stringResource(FeatureSocialR.string.chat_composer_sending_as, activeAccountName)
    }
    val badgeDotShape = look.badgeShape
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(
                start = horizontalPadding,
                end = horizontalPadding,
                top = LocalLinkpointDensity.current.microSpacing,
            )
            .semantics(mergeDescendants = true) {}
            .testTag("chat_composer_sending_as_badge"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointDensity.current.microSpacing),
    ) {
        Box(
            modifier = Modifier
                .size(8.dp)
                .clip(badgeDotShape)
                .background(accentColor, badgeDotShape),
        )
        Text(
            text = sendingAsText,
            style = MaterialTheme.typography.labelSmall,
            color = accentColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
