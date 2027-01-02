package app.linkpoint.viewer.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.movableContentOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.model.ChatEntry
import app.linkpoint.core.model.ChatKind
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.viewer.ChatDraftKey
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.chat.ChatTranslationController
import app.linkpoint.viewer.chatDisplayPrefs
import app.linkpoint.viewer.data.HudOverlayLayoutSettings
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LocalLinkpointPackGeometry
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.WorldChatBarChromeStyle
import app.linkpoint.viewer.theme.WorldChatBarShadowPolicy
import app.linkpoint.viewer.theme.hudRecessedOverlaySurface
import app.linkpoint.viewer.theme.themedBorderTint
import app.linkpoint.viewer.ui.components.AdaptiveSheetArchetype
import app.linkpoint.viewer.ui.components.ChatAnnouncementCoalescer
import app.linkpoint.viewer.ui.components.FrostedBackdropScope
import app.linkpoint.viewer.ui.components.HapticEffect
import app.linkpoint.viewer.ui.components.LocalModalTransitionCloseAudio
import app.linkpoint.viewer.ui.components.LocalUiAudioFeedback
import app.linkpoint.viewer.ui.components.MovableFocusController
import app.linkpoint.viewer.ui.components.PipBoyTerminalPromptPrefix
import app.linkpoint.viewer.ui.components.StargateChevronTelemetryAccent
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.UiInteractionSound
import app.linkpoint.viewer.ui.components.artDecoSteppedFrame
import app.linkpoint.viewer.ui.components.autoWorldTextInputFocus
import app.linkpoint.viewer.ui.components.chatAnnouncementLabels
import app.linkpoint.viewer.ui.components.cyberpunkCornerTicks
import app.linkpoint.viewer.ui.components.linkpointAssertiveAlert
import app.linkpoint.viewer.ui.components.linkpointFocusRing
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.viewer.ui.components.movableFocusPreserving
import app.linkpoint.viewer.ui.components.pipBoyCornerBrackets
import app.linkpoint.viewer.ui.components.rememberEffectiveLinkpointMotion
import app.linkpoint.viewer.ui.components.rememberHapticPerformer
import app.linkpoint.viewer.ui.components.rememberHighContrastEnabled
import app.linkpoint.viewer.ui.components.resolveAccessibleTimeoutMs
import app.linkpoint.viewer.ui.components.resolvePipBoyTacticalAccentColor
import app.linkpoint.viewer.ui.components.roundedTactileBevel
import app.linkpoint.viewer.ui.components.shouldDismissOverlayOnKeyEvent
import app.linkpoint.viewer.ui.components.stargateTacticalColors
import app.linkpoint.viewer.ui.components.stargateTacticalFrame
import app.linkpoint.viewer.ui.components.themedAudioClickable
import app.linkpoint.viewer.ui.components.themedInlineInputWell
import app.linkpoint.viewer.ui.components.themedLiquidGlass
import app.linkpoint.viewer.ui.components.usesSkeuomorphTactileBevel
import app.linkpoint.viewer.voice.AndroidSpeechRecognizerClient
import app.linkpoint.viewer.voice.DictationMessage
import app.linkpoint.viewer.voice.DictationState
import kotlinx.coroutines.delay
import app.linkpoint.feature.social.R as FeatureSocialR

/**
 * Persistent bottom local-chat dock for the 3D `WorldScreen`.
 * Lets residents speak in local chat (`Say`, `Shout`, `Whisper`, or `/channel`), view recent
 * nearby lines in a compact collapsible feed, and always stays flush above the soft keyboard
 * via the host shell's edge-to-edge IME insets.
 */
@Composable
fun WorldChatBar(
    host: ViewerHost,
    focusRequester: FocusRequester,
    onOpenFullChat: () -> Unit,
    modifier: Modifier = Modifier,
    onMessageSent: () -> Unit = {},
    onDismissed: () -> Unit = {},
    compactLayout: Boolean = false,
    barMinHeight: Dp = HUD_MIN_TOUCH_TARGET,
    hudScale: Float = HudOverlayLayoutSettings.DEFAULT_CLUSTER_SCALE,
    feedExpanded: Boolean? = null,
    onFeedExpandedChange: ((Boolean) -> Unit)? = null,
    onInputBarHeightChanged: ((Int) -> Unit)? = null,
    onOpenCommandPaletteVoice: (() -> Unit)? = null,
    recessed: Boolean = false,
    suppressAccessoryStrips: Boolean = false,
) {
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val pack = LocalLinkpointLayout.current
    val look = LocalLinkpointLook.current
    val scaleTokens = computeSecondaryHudOverlayScaleTokens(
        scale = hudScale,
        baseIconSize = 20.dp,
        minMetadataDp = LocalLinkpointPackGeometry.current.minMetadataDp,
    )
    val glassEnabled = LocalGlassEffectsEnabled.current
    val context = LocalContext.current
    val performHaptic = rememberHapticPerformer()
    val focusManager = LocalFocusManager.current
    val motion = rememberEffectiveLinkpointMotion()
    val highContrast = rememberHighContrastEnabled()
    val effectiveHighContrast = highContrast || look.highContrast

    val allChat by host.session.chat.collectAsStateWithLifecycle()
    val mutedIds by host.session.mutedIds.collectAsStateWithLifecycle()
    val connState by host.session.state.collectAsStateWithLifecycle()
    val chatScreenVisible by host.chatScreenVisible.collectAsStateWithLifecycle()
    val unreadLocalCount by host.session.unreadLocalChat.collectAsStateWithLifecycle()
    val autoSendDictatedChat by host.autoSendDictatedChat.collectAsStateWithLifecycle()
    val chatBarCommandLineEnabled by host.chatBarCommandLineEnabled.collectAsStateWithLifecycle()
    val localAutoTranslate by host.chatTranslationLocalAuto.collectAsStateWithLifecycle()
    val targetLanguage by host.chatTranslationTargetLanguage.collectAsStateWithLifecycle()
    val detectedLanguages = host.chatTranslationController.conversationDetectedLanguages.collectAsStateWithLifecycle()
    val detectedLocalLanguage by remember(detectedLanguages) {
        derivedStateOf { detectedLanguages.value[ChatTranslationController.LOCAL_CONVERSATION_ID] }
    }
    val pendingDownloadPrompt by host.chatTranslationController.pendingDownloadPrompt.collectAsStateWithLifecycle()

    val speechRecognitionAvailable = remember(context) {
        AndroidSpeechRecognizerClient.isRecognitionAvailable(context)
    }
    val dictationController = rememberWorldChatDictationController(host)
    val dictationState by dictationController.state.collectAsStateWithLifecycle()

    val recentLocalLines = remember(allChat, mutedIds) {
        collectRecentLocalLines(allChat, mutedIds)
    }

    LaunchedEffect(localAutoTranslate, targetLanguage, recentLocalLines) {
        if (localAutoTranslate) {
            recentLocalLines.forEach { entry ->
                if (!entry.outgoing && entry.kind != ChatKind.SYSTEM) {
                    host.chatTranslationController.autoTranslateIncoming(
                        conversationId = ChatTranslationController.LOCAL_CONVERSATION_ID,
                        messageId = entry.id,
                        rawText = entry.text,
                        isOutgoing = false,
                        isSystemMessage = false,
                    )
                }
            }
        }
    }

    var text by rememberSaveable { mutableStateOf("") }
    val range by host.localChatRange.collectAsStateWithLifecycle()
    val oocMode by host.roleplayOocMode.collectAsStateWithLifecycle()
    val oocStyle by host.roleplayOocStyle.collectAsStateWithLifecycle()
    var roleplayStripExpanded by rememberSaveable { mutableStateOf(false) }
    var showPersonaStudio by remember { mutableStateOf(false) }
    var showIcLogExport by rememberSaveable { mutableStateOf(false) }
    var replyTranslateEnabled by rememberSaveable { mutableStateOf(false) }
    var selectedReplyLanguage by rememberSaveable { mutableStateOf<String?>(null) }
    var showReplyLanguagePicker by remember { mutableStateOf(false) }
    val effectiveReplyLanguage = selectedReplyLanguage
        ?: detectedLocalLanguage?.takeIf { it != targetLanguage }
        ?: if (targetLanguage == "en") "es" else "en"
    val outgoingPreview = rememberOutgoingTranslationPreview(
        host = host,
        enabled = replyTranslateEnabled,
        draftText = text,
        replyLanguageCode = effectiveReplyLanguage,
        isLocalChat = true,
    )
    var internalShowFeed by rememberSaveable { mutableStateOf(false) }
    val showFeed = feedExpanded ?: internalShowFeed
    fun setShowFeed(expanded: Boolean) {
        internalShowFeed = expanded
        onFeedExpandedChange?.invoke(expanded)
    }
    var inputFocused by remember { mutableStateOf(false) }
    var commandError by rememberSaveable(stateSaver = NullableUiTextSaver) { mutableStateOf<UiText?>(null) }
    var dictationBaseText by rememberSaveable { mutableStateOf("") }
    var lastHandledDictationSeq by remember(dictationController) { mutableLongStateOf(0L) }

    LaunchedEffect(text, inputFocused, connState, chatBarCommandLineEnabled) {
        val shouldType = connState == ConnectionState.CONNECTED &&
            inputFocused &&
            text.isNotBlank() &&
            !text.trimStart().startsWith("/") &&
            !isViewerChatBarCommandInput(text, chatBarCommandLineEnabled)
        if (shouldType) {
            host.session.setLocalChatTyping(true)
            delay(TYPING_IDLE_TIMEOUT_MS)
            host.session.setLocalChatTyping(false)
        } else {
            host.session.setLocalChatTyping(false)
        }
    }
    DisposableEffect(host) {
        onDispose {
            host.session.setLocalChatTyping(false)
        }
    }

    val chatAnnounceLabels = chatAnnouncementLabels()
    val coalescer = remember(chatAnnounceLabels) { ChatAnnouncementCoalescer(labels = chatAnnounceLabels) }
    var liveChatAnnouncement by remember { mutableStateOf("") }
    var pendingVersion by remember { mutableIntStateOf(0) }
    var slashStatusAnnouncement by remember { mutableStateOf("") }
    var slashErrorAnnouncement by remember { mutableStateOf("") }
    val suppressChatSpeech = inputFocused || chatScreenVisible

    val accessibilityManager = LocalAccessibilityManager.current
    val toastTimeoutMs = resolveAccessibleTimeoutMs(
        baseTimeoutMs = NearbyChatToastQueue.DEFAULT_TIMEOUT_MS,
        accessibilityManager = accessibilityManager,
        containsText = true,
        containsControls = true,
    )
    val toastQueue = remember(host.session) { NearbyChatToastQueue(timeoutMs = toastTimeoutMs) }
    SideEffect {
        toastQueue.updateTimeoutMs(toastTimeoutMs)
    }
    var activeToasts by remember(host.session) { mutableStateOf<List<NearbyChatToastItem>>(emptyList()) }
    val privacyShield by host.privacyShieldState.collectAsStateWithLifecycle()
    val privacyPolicy = LocalDisplayPrivacyPolicy.current
    val localTypingPeers by host.session.localTypingPeers.collectAsStateWithLifecycle()
    val hideNearbyNames = privacyPolicy.hideNames
    val anonymousResidentLabel = stringResource(ViewerResourceBridge.stringResByName("system_dialog_anonymous_resident", "A resident"))

    fun openMiniFeed() {
        setShowFeed(true)
        activeToasts = toastQueue.clear()
        host.session.markLocalChatRead()
    }

    LaunchedEffect(allChat, mutedIds, showFeed, chatScreenVisible) {
        activeToasts = toastQueue.ingest(
            entries = allChat,
            mutedIds = mutedIds,
            nowMs = System.currentTimeMillis(),
            suppress = showFeed || chatScreenVisible,
        )
    }

    LaunchedEffect(activeToasts) {
        while (true) {
            val waitMs = toastQueue.nextExpiryDelayMs(System.currentTimeMillis()) ?: break
            if (waitMs > 0L) {
                delay(waitMs)
            }
            val pruned = toastQueue.pruneExpired(System.currentTimeMillis())
            if (pruned != activeToasts) {
                activeToasts = pruned
                break
            }
            delay(16L)
        }
    }

    LaunchedEffect(showFeed, unreadLocalCount) {
        if (showFeed && unreadLocalCount > 0) {
            host.session.markLocalChatRead()
        }
    }

    LaunchedEffect(allChat, mutedIds, suppressChatSpeech, hideNearbyNames, anonymousResidentLabel) {
        if (
            coalescer.ingest(
                entries = allChat,
                mutedIds = mutedIds,
                suppress = suppressChatSpeech,
                senderDisplay = { entry ->
                    NearbyChatNamePolicy.displayChatEntrySender(
                        entry = entry,
                        selfId = host.session.selfId,
                        canShowNames = !hideNearbyNames,
                        localizedFallback = anonymousResidentLabel,
                        systemNoticeLabel = chatAnnounceLabels.systemNotice,
                    )
                },
                entryFilter = { isWorldChatLocalKind(it.kind) },
            )
        ) {
            val now = System.currentTimeMillis()
            val immediate = coalescer.flush(now)
            if (immediate != null) {
                liveChatAnnouncement = immediate
            } else {
                pendingVersion++
            }
        }
    }

    LaunchedEffect(pendingVersion, suppressChatSpeech) {
        if (suppressChatSpeech) {
            coalescer.discardPending()
        } else if (coalescer.hasPending) {
            val waitMs = coalescer.remainingDelayMs(System.currentTimeMillis())
            if (waitMs > 0L) delay(waitMs)
            if (!inputFocused && !chatScreenVisible) {
                coalescer.flush(System.currentTimeMillis(), force = true)?.let {
                    liveChatAnnouncement = it
                }
            }
        }
    }

    val isTopPivot = worldChatBarUsesTopPivotChrome(pack.navChrome)
    val feedShape: Shape = if (isTopPivot) RectangleShape else look.feedShape
    val containerColor = when {
        recessed -> cs.hudRecessedOverlaySurface(look)
        pack.navChrome == NavChrome.M3_EXPRESSIVE -> look.panelSurface.copy(alpha = 1f)
        else -> look.panelSurface
    }
    val border: BorderStroke? = resolveWorldChatBarBorder(
        pack = pack,
        look = look,
        inputFocused = inputFocused,
    )
    val chatBarSurfaceConfig = resolveWorldChatBarSurfaceConfig(
        navChrome = pack.navChrome,
        look = look,
        inputFocused = inputFocused,
        glassEnabled = glassEnabled,
        colorScheme = cs,
        recessed = recessed,
        extra = lp,
        highContrast = highContrast,
    )
    val chatBarContentColors = resolveWorldChatBarContentColors(
        colorScheme = cs,
        look = look,
        extra = lp,
        glassEnabled = glassEnabled,
        recessed = recessed,
        highContrast = highContrast,
    )

    val scope = rememberCoroutineScope()
    val canSend = connState == ConnectionState.CONNECTED && text.isNotBlank()
    val autoReplace = rememberChatAutoReplaceController(
        host = host,
        text = text,
        onTextChange = {
            text = it
            commandError = null
        },
        isLocalChat = true,
    )
    val composerAssist = rememberChatComposerAssistController(host, ChatDraftKey.Local, autoReplace)
    val recentEmojiShortcodes by host.recentEmojiShortcodes.collectAsStateWithLifecycle()
    var emojiPickerOpen by rememberSaveable { mutableStateOf(false) }

    fun sendCurrentMessage(overrideText: String = text) {
        if (dictationState is DictationState.Listening) {
            dictationController.cancel()
        }
        if (connState != ConnectionState.CONNECTED) return
        host.session.setLocalChatTyping(false)
        val expandedText = autoReplace.expandForSend(overrideText)
        val payloadText = if (
            replyTranslateEnabled &&
            overrideText == text &&
            !isViewerChatBarCommandInput(expandedText, chatBarCommandLineEnabled) &&
            !outgoingPreview.isExcluded &&
            !outgoingPreview.translatedText.isNullOrBlank()
        ) {
            outgoingPreview.translatedText ?: expandedText
        } else {
            expandedText
        }
        fun finishSentInput() {
            composerAssist.recordSent(expandedText)
            text = ""
            autoReplace.resetTransientState()
            focusManager.clearFocus()
            onMessageSent()
        }
        when (val result = dispatchChatOrSlashCommand(host, payloadText, range, scope, context = context)) {
            SlashCommandDispatchResult.Ignored -> {
                commandError = validateSlashCommandErrorUiText(
                    raw = payloadText,
                    range = range,
                    commandLineEnabled = chatBarCommandLineEnabled,
                )
            }

            SlashCommandDispatchResult.ChatSent -> {
                slashErrorAnnouncement = ""
                commandError = null
                performHaptic(HapticEffect.CONFIRM)
                finishSentInput()
            }

            is SlashCommandDispatchResult.Status -> {
                slashErrorAnnouncement = ""
                slashStatusAnnouncement = result.message
                commandError = null
                performHaptic(HapticEffect.CONFIRM)
                finishSentInput()
            }

            is SlashCommandDispatchResult.Error -> {
                slashErrorAnnouncement = result.message
                commandError = UiText.DynamicString(result.message)
                if (result.clearInput) finishSentInput()
            }
        }
    }

    val micPermissionDeniedUiText = UiText.StringResource(
        ViewerResourceBridge.stringResByName(
            "world_world_chat_bar_dictate_permission_denied",
            "Microphone permission is required for voice dictation.",
        ),
    )
    val micPermissionDeniedMsg = micPermissionDeniedUiText.asString()
    fun startDictation() {
        dictationBaseText = text
        commandError = null
        slashErrorAnnouncement = ""
        performHaptic(HapticEffect.TOGGLE_ON)
        dictationController.startListening()
    }

    val dictateMicRequester = rememberMicrophonePermissionRequester(
        host = host,
        reason = MicrophonePermissionReason.DICTATION,
        onGranted = { startDictation() },
        onDenied = {
            performHaptic(HapticEffect.REJECT)
            commandError = micPermissionDeniedUiText
            slashErrorAnnouncement = micPermissionDeniedMsg
        },
    )

    LaunchedEffect(dictationState) {
        when (val ds = dictationState) {
            is DictationState.Listening -> {
                if (ds.partialText.isNotEmpty()) {
                    text = mergeDictatedText(dictationBaseText, ds.partialText)
                    commandError = null
                }
            }

            is DictationState.Result -> {
                if (ds.sequence != lastHandledDictationSeq) {
                    lastHandledDictationSeq = ds.sequence
                    val merged = mergeDictatedText(dictationBaseText, ds.finalText)
                    text = merged
                    commandError = null
                    dictationController.acknowledgeOutcome()
                    if (autoSendDictatedChat && connState == ConnectionState.CONNECTED && merged.isNotBlank()) {
                        sendCurrentMessage(overrideText = merged)
                    } else {
                        performHaptic(HapticEffect.CONFIRM)
                    }
                }
            }

            is DictationState.Error -> {
                if (ds.sequence != lastHandledDictationSeq) {
                    lastHandledDictationSeq = ds.sequence
                    performHaptic(HapticEffect.REJECT)
                    commandError = when (val msg = ds.message) {
                        is DictationMessage.DynamicString -> UiText.DynamicString(msg.value)

                        is DictationMessage.StringResource ->
                            if (msg.resId != 0) UiText.StringResource(msg.resId) else UiText.DynamicString(msg.asString(context))
                    }
                    slashErrorAnnouncement = ds.message.asString(context)
                    dictationController.acknowledgeOutcome()
                }
            }

            DictationState.Idle -> Unit
        }
    }

    if (!chatScreenVisible) {
        pendingDownloadPrompt?.takeIf { it.contentKey == null }?.let { prompt ->
            ModelDownloadConfirmationDialog(
                prompt = prompt,
                onConfirm = { host.chatTranslationController.confirmPendingModelDownload(allowMetered = true) },
                onDismiss = { host.chatTranslationController.dismissPendingModelDownload() },
            )
        }
    }

    if (showReplyLanguagePicker) {
        FeatureSocialHostBridge.modals.TranslationTargetLanguageSheet(
            selectedCode = effectiveReplyLanguage,
            onSelect = { code ->
                selectedReplyLanguage = code
                showReplyLanguagePicker = false
            },
            onDismiss = { showReplyLanguagePicker = false },
        )
    }

    if (showPersonaStudio) {
        PersonaStudioSheet(
            host = host,
            onDismiss = { showPersonaStudio = false },
            onOpenIcLogExport = {
                showPersonaStudio = false
                showIcLogExport = true
            },
        )
    }

    if (showIcLogExport) {
        ChatLogHistorySheet(
            host = host,
            onDismiss = { showIcLogExport = false },
            initialChannelKey = app.linkpoint.viewer.data.ChatLogStore.CHANNEL_LOCAL,
            initialIcOnly = true,
        )
    }

    val compactSpacing = LocalLinkpointLook.current.densityTokens.compactSpacing
    Column(
        modifier = modifier
            .fillMaxWidth()
            .testTag("world_chat_bar"),
        verticalArrangement = Arrangement.spacedBy(compactSpacing),
    ) {
        WorldChatLiveRegions(
            liveChatAnnouncement = liveChatAnnouncement,
            slashStatusAnnouncement = slashStatusAnnouncement,
            slashErrorAnnouncement = slashErrorAnnouncement,
        )
        // Auto-fading nearby local chat overlay strip above the collapsed 3D chat bar.
        // Never attaches a live region; TalkBack relies exclusively on world_chat_live_region.
        val overlayEnter = resolveNearbyChatOverlayEnterTransition(motion)
        val overlayExit = resolveNearbyChatOverlayExitTransition(motion)
        val resolvedCommandError = commandError?.asString()
        AnimatedVisibility(
            visible = shouldShowNearbyChatOverlay(
                showFeed = showFeed,
                commandError = resolvedCommandError,
                activeToasts = activeToasts,
            ),
            enter = overlayEnter,
            exit = overlayExit,
        ) {
            val translationStates by host.chatTranslationController.messageStates.collectAsStateWithLifecycle()
            val chatFontSize by host.chatDisplayPrefs.chatFontSize.collectAsStateWithLifecycle()
            NearbyChatOverlayStrip(
                toasts = activeToasts,
                translationStates = translationStates,
                privacyShieldActive = privacyShield.isActive,
                shape = feedShape,
                onTapToast = {
                    performHaptic(HapticEffect.CHIP_TAP)
                    openMiniFeed()
                },
                chatFontSize = chatFontSize,
                hideNames = hideNearbyNames,
                selfId = host.session.selfId,
            )
        }

        // Collapsible compact recent local chat overlay directly above the 3D chat bar.
        AnimatedVisibility(
            visible = showFeed,
            enter = overlayEnter,
            exit = overlayExit,
        ) {
            WorldChatMiniFeedOverlay(
                host = host,
                recentLocalLines = recentLocalLines,
                containerColor = containerColor,
                border = border,
                feedShape = feedShape,
                hideNearbyNames = hideNearbyNames,
                onClearFocus = { focusManager.clearFocus() },
                onOpenFullChat = onOpenFullChat,
            )
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .then(if (onInputBarHeightChanged != null) Modifier.onSizeChanged { onInputBarHeightChanged(it.height) } else Modifier)
                .testTag("world_chat_persistent_chrome"),
            verticalArrangement = Arrangement.spacedBy(compactSpacing),
        ) {
            val listeningState = dictationState as? DictationState.Listening
            if (listeningState != null) {
                WorldChatDictationStatusBanner(
                    listeningState = listeningState,
                    hudScale = scaleTokens.clampedScale,
                )
            }

            WorldQuickSoundboardStripHost(
                host = host,
                barMinHeight = barMinHeight,
                recessed = recessed,
                suppressed = suppressAccessoryStrips,
            )

            WorldChatBarBanners(
                commandError = resolvedCommandError,
                autoReplace = autoReplace,
                composerAssist = composerAssist,
                replyTranslateEnabled = replyTranslateEnabled,
                effectiveReplyLanguage = effectiveReplyLanguage,
                outgoingPreview = outgoingPreview,
                onPickLanguage = { showReplyLanguagePicker = true },
                onCloseReplyTranslate = { replyTranslateEnabled = false },
            )

            val localTypingText = rememberLocalTypingText(
                typingPeers = localTypingPeers,
                redactNames = hideNearbyNames,
            )
            if (localTypingText != null) {
                LocalTypingIndicatorRow(
                    text = localTypingText,
                    modifier = Modifier
                        .padding(horizontal = LocalLinkpointDensity.current.screenPadding, vertical = 2.dp)
                        .testTag("local_typing_indicator"),
                )
            }

            AnimatedVisibility(
                visible = roleplayStripExpanded,
                enter = motion.expandEnterTransition(),
                exit = motion.shrinkExitTransition(),
            ) {
                RoleplayChatStrip(
                    host = host,
                    onOpenPersonaStudio = {
                        focusManager.clearFocus()
                        showPersonaStudio = true
                    },
                    onRollDice = { spec, isPrivate ->
                        val prefix = if (isPrivate) "/roll private " else "/roll "
                        sendCurrentMessage(overrideText = "$prefix${spec.toNotation()}")
                    },
                )
            }

            val topPivotAccentBarHeight = worldChatBarTopPivotAccentHeight(pack.navChrome)
            val topPivotAccentColor = if (inputFocused) cs.primary else look.inputFocusedBorder.copy(alpha = 0.72f)

            if (pack.navChrome == NavChrome.STARGATE_COMMAND) {
                StargateChevronTelemetryAccent(
                    activeIndex = if (inputFocused) 6 else 0,
                    accentColor = if (inputFocused) cs.primary else cs.secondary,
                    surfaceBackground = containerColor,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(4.dp)
                        .padding(horizontal = LocalLinkpointDensity.current.textButtonHorizontalPadding)
                        .testTag("world_chat_stargate_chevron_accent"),
                )
            }
            val frostedGlassActive = glassEnabled && !effectiveHighContrast
            val chatBarModifier = if (recessed || worldChatBarChromeDelegatesToSurfaceTreatment(look.worldChatChrome.barChromeStyle)) {
                Modifier.fillMaxWidth()
            } else {
                when (look.worldChatChrome.barChromeStyle) {
                    WorldChatBarChromeStyle.FROSTED_GLASS -> if (frostedGlassActive) {
                        Modifier.fillMaxWidth().themedLiquidGlass(
                            cornerRadius = 999.dp,
                            alpha = 0.80f,
                            refractionStrength = 0.9f,
                            borderColor = chatBarSurfaceConfig.liquidGlassBorderColor,
                        )
                    } else {
                        Modifier.fillMaxWidth()
                    }

                    // ThemedSurface(applySurfaceTreatment = true) renders the canonical Frutiger Aero gloss pass.
                    WorldChatBarChromeStyle.FRUTIGER_AERO_GLOSS -> Modifier.fillMaxWidth()

                    WorldChatBarChromeStyle.PSP_XMB_FROSTED -> if (frostedGlassActive) {
                        Modifier.fillMaxWidth().themedLiquidGlass(
                            cornerRadius = pack.cornerMedium.coerceAtLeast(10.dp),
                            alpha = 0.72f,
                            refractionStrength = 0.85f,
                            borderColor = chatBarSurfaceConfig.liquidGlassBorderColor,
                        )
                    } else {
                        Modifier.fillMaxWidth()
                    }

                    WorldChatBarChromeStyle.TOP_PIVOT_ACCENT ->
                        Modifier
                            .fillMaxWidth()
                            .worldChatBarTopPivotAccentBar(topPivotAccentBarHeight, topPivotAccentColor)

                    // ThemedSurface(applySurfaceTreatment = true) renders the canonical retro bevel frame.
                    WorldChatBarChromeStyle.BEVEL_3D -> Modifier.fillMaxWidth()

                    WorldChatBarChromeStyle.SKEUOMORPH_BEVEL ->
                        Modifier
                            .fillMaxWidth()
                            .roundedTactileBevel(
                                cornerRadius = pack.cornerSmall,
                                raised = true,
                                drawRim = false,
                            )

                    WorldChatBarChromeStyle.PIP_BOY_BRACKETS ->
                        Modifier
                            .fillMaxWidth()
                            .pipBoyCornerBrackets(
                                color = resolvePipBoyTacticalAccentColor(
                                    accentColor = cs.primary,
                                    surfaceBackground = chatBarSurfaceConfig.containerColor,
                                    highContrast = effectiveHighContrast,
                                ),
                            )

                    WorldChatBarChromeStyle.STARGATE_FRAME -> {
                        val tactical = stargateTacticalColors(
                            colorScheme = cs,
                            accentColor = if (inputFocused) cs.primary else cs.secondary,
                            surfaceBackground = chatBarSurfaceConfig.containerColor,
                            highContrast = effectiveHighContrast,
                        )
                        Modifier
                            .fillMaxWidth()
                            .stargateTacticalFrame(
                                borderColor = tactical.border,
                                chevronColor = tactical.chevronActive,
                                chamferSize = pack.cornerSmall.coerceAtLeast(4.dp),
                                sideChevronColor = tactical.chevronSide,
                                highContrast = effectiveHighContrast,
                            )
                    }

                    WorldChatBarChromeStyle.CYBERPUNK_TICKS ->
                        Modifier
                            .fillMaxWidth()
                            .cyberpunkCornerTicks(
                                color = resolveWorldChatBarCyberpunkTickColor(
                                    colorScheme = cs,
                                    surfaceBackground = chatBarSurfaceConfig.containerColor,
                                    inputFocused = inputFocused,
                                    highContrast = effectiveHighContrast,
                                ),
                                cutSize = pack.cornerSmall.coerceAtLeast(4.dp),
                            )

                    WorldChatBarChromeStyle.ART_DECO_STEPPED ->
                        Modifier
                            .fillMaxWidth()
                            .artDecoSteppedFrame(
                                fallbackAccent = if (inputFocused) look.inputFocusedBorder else look.inputUnfocusedBorder,
                                isFocused = inputFocused,
                                surfaceBackground = chatBarSurfaceConfig.containerColor,
                            )

                    WorldChatBarChromeStyle.STANDARD -> Modifier.fillMaxWidth()
                }
            }

            val worldChatFrostedParams = if (
                !worldChatBarChromeDelegatesToSurfaceTreatment(look.worldChatChrome.barChromeStyle) &&
                frostedGlassActive
            ) {
                when (look.worldChatChrome.barChromeStyle) {
                    WorldChatBarChromeStyle.FROSTED_GLASS -> 0.80f to 0.90f
                    WorldChatBarChromeStyle.PSP_XMB_FROSTED -> 0.72f to 0.85f
                    else -> null
                }
            } else {
                null
            }
            val resolvedTargetSize = barMinHeight.coerceAtLeast(HUD_MIN_TOUCH_TARGET)
            val surfaceModifier = chatBarModifier
                .defaultMinSize(minHeight = resolvedTargetSize)
                .testTag("world_chat_bar_surface")
            ThemedSurface(
                role = ThemedSurfaceRole.PANEL,
                shape = chatBarSurfaceConfig.shape,
                containerColor = chatBarSurfaceConfig.containerColor,
                contentColor = chatBarSurfaceConfig.contentColor,
                border = chatBarSurfaceConfig.border,
                useDefaultBorder = false,
                tonalElevation = resolveWorldChatBarTonalElevation(pack = pack, look = look),
                shadowElevation = when (look.worldChatChrome.barShadowPolicy) {
                    WorldChatBarShadowPolicy.CARD_ELEVATION -> look.cardElevation
                    WorldChatBarShadowPolicy.DEFAULT -> null
                },
                applySurfaceTreatment = chatBarSurfaceConfig.applySurfaceTreatment,
                modifier = surfaceModifier,
            ) {
                val contentCs = MaterialTheme.colorScheme
                FrostedBackdropScope(
                    active = worldChatFrostedParams != null,
                    containerTint = contentCs.surfaceContainerHigh,
                    rawContentColor = chatBarSurfaceConfig.contentColor ?: contentCs.onSurface,
                    glassAlpha = worldChatFrostedParams?.first ?: 0.80f,
                    refractionStrength = worldChatFrostedParams?.second ?: 0.90f,
                ) {
                    val unreadBadgeLabel = worldChatUnreadBadgeLabel(
                        localUnreadCount = unreadLocalCount,
                        showFeed = showFeed,
                    )
                    val historyToggleDescription = when {
                        showFeed -> stringResource(FeatureSocialR.string.world_chat_history_hide_cd)

                        unreadLocalCount > 0 -> pluralStringResource(
                            FeatureSocialR.plurals.world_chat_history_show_unread_cd,
                            unreadLocalCount,
                            unreadLocalCount,
                        )

                        else -> stringResource(FeatureSocialR.string.world_chat_history_show_cd)
                    }
                    val activeChannelLabel = resolveWorldChatChannelLabel(text, range, context)
                    val activeInputDescription = resolveWorldChatInputDescription(text, range, context)

                    // Cycle Say / Shout / Whisper local range (stacked with active channel on narrow phones < 420dp)
                    val rangeAccent = when (range) {
                        LocalChatRange.SAY -> contentCs.primaryContainer
                        LocalChatRange.SHOUT -> contentCs.tertiaryContainer
                        LocalChatRange.WHISPER -> contentCs.secondaryContainer
                    }
                    val rangeOnAccent = when (range) {
                        LocalChatRange.SAY -> contentCs.onPrimaryContainer
                        LocalChatRange.SHOUT -> contentCs.onTertiaryContainer
                        LocalChatRange.WHISPER -> contentCs.onSecondaryContainer
                    }
                    val rangeShortLabel = stringResource(range.shortLabelRes)
                    val rangeLabel = if (pack.uppercaseHeaders) rangeShortLabel.uppercase() else rangeShortLabel

                    val isListening = dictationState is DictationState.Listening
                    val dictateStateLabel = if (isListening) {
                        stringResource(ViewerResourceBridge.stringResByName("world_world_chat_bar_dictate_state_listening", "Listening"))
                    } else {
                        stringResource(ViewerResourceBridge.stringResByName("world_world_chat_bar_dictate_state_idle", "Idle"))
                    }
                    val dictateActionLabel = if (isListening) {
                        stringResource(ViewerResourceBridge.stringResByName("world_world_chat_bar_dictate_stop", "Stop speech-to-text dictation"))
                    } else {
                        stringResource(ViewerResourceBridge.stringResByName("world_world_chat_bar_dictate_start", "Speech-to-text dictation"))
                    }
                    val translateActionLabel = stringResource(ViewerResourceBridge.stringResByName("social_chat_reply_translate_toggle_cd", "Toggle outgoing reply translation"))
                    val emojiActionLabel = stringResource(ViewerResourceBridge.stringResByName("social_chat_emoji_picker_cd", "Emoji picker"))
                    val onEmojiToggleClick: () -> Unit = {
                        performHaptic(HapticEffect.CHIP_TAP)
                        emojiPickerOpen = !emojiPickerOpen
                    }
                    val onDictateClick: () -> Unit = {
                        if (isListening) {
                            performHaptic(HapticEffect.TOGGLE_OFF)
                            dictationController.stopListening()
                        } else {
                            dictateMicRequester.request()
                        }
                    }
                    val onTranslateToggleClick: () -> Unit = {
                        performHaptic(HapticEffect.CHIP_TAP)
                        replyTranslateEnabled = !replyTranslateEnabled
                    }
                    val onRoleplayToggleClick: () -> Unit = {
                        performHaptic(HapticEffect.CHIP_TAP)
                        roleplayStripExpanded = !roleplayStripExpanded
                    }
                    val showHistoryRecallTrigger = composerAssist.hasHistory && !composerAssist.isRecalling

                    val historyToggleButton: @Composable () -> Unit = {
                        WorldChatHistoryToggleButton(
                            showFeed = showFeed,
                            resolvedTargetSize = resolvedTargetSize,
                            scaleTokens = scaleTokens,
                            historyToggleDescription = historyToggleDescription,
                            chatBarContentColors = chatBarContentColors,
                            unreadBadgeLabel = unreadBadgeLabel,
                            contentCs = contentCs,
                            onClick = {
                                performHaptic(HapticEffect.CHIP_TAP)
                                if (showFeed) {
                                    setShowFeed(false)
                                } else {
                                    openMiniFeed()
                                }
                            },
                        )
                    }

                    val chatInputFocusController = remember { MovableFocusController(null) }
                    val currentChatInputRow = rememberUpdatedState<@Composable (Modifier, Boolean, Boolean) -> Unit> {
                            rowModifier,
                            isCompact,
                            showChannelBadge,
                        ->
                        WorldChatInputRow(
                            modifier = rowModifier,
                            isCompact = isCompact,
                            showChannelBadge = showChannelBadge,
                            chatInputFocusController = chatInputFocusController,
                            resolvedTargetSize = resolvedTargetSize,
                            scaleTokens = scaleTokens,
                            contentCs = contentCs,
                            activeChannelLabel = activeChannelLabel,
                            look = look,
                            fieldValue = autoReplace.fieldValue,
                            onFieldValueChange = {
                                if (dictationState is DictationState.Listening) {
                                    dictationController.cancel()
                                }
                                composerAssist.onFieldValueChange(it)
                            },
                            text = text,
                            canSend = canSend,
                            oocMode = oocMode,
                            oocStyle = oocStyle,
                            range = range,
                            chatBarContentColors = chatBarContentColors,
                            focusRequester = focusRequester,
                            focusManager = focusManager,
                            inputFocused = inputFocused,
                            onInputFocusedChange = { inputFocused = it },
                            activeInputDescription = activeInputDescription,
                            commandError = resolvedCommandError,
                            onSend = { sendCurrentMessage() },
                            onDismissed = onDismissed,
                            onHandlePreviewKeyEvent = composerAssist.handlePreviewKeyEvent,
                        )
                    }
                    val chatInputRow = remember {
                        movableContentOf<Modifier, Boolean, Boolean> { rowModifier, isCompact, showChannelBadge ->
                            currentChatInputRow.value(rowModifier, isCompact, showChannelBadge)
                        }
                    }

                    WorldChatBarLayoutContent(
                        compactLayout = compactLayout,
                        resolvedTargetSize = resolvedTargetSize,
                        scaleTokens = scaleTokens,
                        look = look,
                        rangeLabel = rangeLabel,
                        rangeShortLabel = rangeShortLabel,
                        activeChannelLabel = activeChannelLabel,
                        rangeAccent = rangeAccent,
                        rangeOnAccent = rangeOnAccent,
                        text = text,
                        canSend = canSend,
                        isListening = isListening,
                        speechRecognitionAvailable = speechRecognitionAvailable,
                        emojiPickerOpen = emojiPickerOpen,
                        replyTranslateEnabled = replyTranslateEnabled,
                        roleplayStripExpanded = roleplayStripExpanded,
                        oocMode = oocMode,
                        dictateStateLabel = dictateStateLabel,
                        dictateActionLabel = dictateActionLabel,
                        emojiActionLabel = emojiActionLabel,
                        translateActionLabel = translateActionLabel,
                        showHistoryRecallTrigger = showHistoryRecallTrigger,
                        chatBarContentColors = chatBarContentColors,
                        chatInputFocusController = chatInputFocusController,
                        historyToggleButton = historyToggleButton,
                        chatInputRow = chatInputRow,
                        onCycleRange = {
                            performHaptic(HapticEffect.CHIP_TAP)
                            host.setLocalChatRange(range.next())
                        },
                        onRecallPrevious = composerAssist.onRecallPrevious,
                        onEmojiToggleClick = onEmojiToggleClick,
                        onDictateClick = onDictateClick,
                        onDictateLongClick = onOpenCommandPaletteVoice,
                        onTranslateToggleClick = onTranslateToggleClick,
                        onRoleplayToggleClick = onRoleplayToggleClick,
                        onSendClick = { sendCurrentMessage() },
                        onOverflowOpenHaptic = { performHaptic(HapticEffect.CHIP_TAP) },
                    )
                }
            }
        }
        if (emojiPickerOpen) {
            ChatEmojiPickerSheet(
                recentShortcodes = recentEmojiShortcodes,
                onSelectEmoji = composerAssist.onInsertEmoji,
                onDismiss = { emojiPickerOpen = false },
                archetype = AdaptiveSheetArchetype.WORLD_HUD_DRAWER,
            )
        }
    }
}

@Composable
private fun WorldChatLiveRegions(
    liveChatAnnouncement: String,
    slashStatusAnnouncement: String,
    slashErrorAnnouncement: String,
) {
    if (liveChatAnnouncement.isNotBlank()) {
        Box(
            modifier = Modifier
                .size(1.dp)
                .linkpointPoliteStatus(liveChatAnnouncement)
                .testTag("world_chat_live_region"),
        )
    }
    if (slashStatusAnnouncement.isNotBlank()) {
        Box(
            modifier = Modifier
                .size(1.dp)
                .linkpointPoliteStatus(slashStatusAnnouncement)
                .testTag("world_chat_slash_status"),
        )
    }
    if (slashErrorAnnouncement.isNotBlank()) {
        Box(
            modifier = Modifier
                .size(1.dp)
                .linkpointAssertiveAlert(slashErrorAnnouncement)
                .testTag("world_chat_slash_error"),
        )
    }
}

@Composable
private fun WorldChatHistoryToggleButton(
    showFeed: Boolean,
    resolvedTargetSize: Dp,
    scaleTokens: SecondaryHudOverlayScaleTokens,
    historyToggleDescription: String,
    chatBarContentColors: WorldChatBarContentColors,
    unreadBadgeLabel: String?,
    contentCs: androidx.compose.material3.ColorScheme,
    onClick: () -> Unit,
) {
    val look = LocalLinkpointLook.current
    ThemedIconButton(
        onClick = onClick,
        minSize = resolvedTargetSize,
        modifier = Modifier
            .defaultMinSize(minWidth = resolvedTargetSize, minHeight = resolvedTargetSize)
            .testTag("world_chat_history_toggle"),
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                imageVector = LinkpointIcons.Comms.ChatThread,
                contentDescription = historyToggleDescription,
                tint = if (showFeed) chatBarContentColors.activeIcon else chatBarContentColors.inactiveIcon,
                modifier = Modifier.size(scaleTokens.iconSize),
            )
            if (unreadBadgeLabel != null) {
                ThemedSurface(
                    role = ThemedSurfaceRole.BADGE,
                    shape = look.badgeShape,
                    containerColor = contentCs.primaryContainer,
                    contentColor = contentCs.onPrimaryContainer,
                    applySurfaceTreatment = WORLD_CHAT_NESTED_BADGE_APPLY_SURFACE_TREATMENT,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .offset(x = 8.dp, y = (-6).dp)
                        .defaultMinSize(minWidth = 16.dp, minHeight = 16.dp)
                        .clearAndSetSemantics {}
                        .testTag("world_chat_history_unread_badge"),
                ) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.microSpacing, vertical = 1.dp),
                    ) {
                        Text(
                            text = unreadBadgeLabel,
                            style = scaleTokens.scaleTextStyle(MaterialTheme.typography.labelSmall),
                            fontWeight = FontWeight.Bold,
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
private fun WorldChatInputRow(
    isCompact: Boolean,
    showChannelBadge: Boolean,
    chatInputFocusController: MovableFocusController,
    resolvedTargetSize: Dp,
    scaleTokens: SecondaryHudOverlayScaleTokens,
    contentCs: androidx.compose.material3.ColorScheme,
    activeChannelLabel: String,
    look: app.linkpoint.viewer.theme.ResolvedLook,
    fieldValue: androidx.compose.ui.text.input.TextFieldValue,
    onFieldValueChange: (androidx.compose.ui.text.input.TextFieldValue) -> Unit,
    text: String,
    canSend: Boolean,
    oocMode: Boolean,
    oocStyle: app.linkpoint.core.chat.OocBracketStyle,
    range: LocalChatRange,
    chatBarContentColors: WorldChatBarContentColors,
    focusRequester: FocusRequester,
    focusManager: androidx.compose.ui.focus.FocusManager,
    inputFocused: Boolean,
    onInputFocusedChange: (Boolean) -> Unit,
    activeInputDescription: String,
    commandError: String?,
    onSend: () -> Unit,
    onDismissed: () -> Unit,
    onHandlePreviewKeyEvent: (androidx.compose.ui.input.key.KeyEvent) -> Boolean,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .movableFocusPreserving(chatInputFocusController)
            .defaultMinSize(minHeight = resolvedTargetSize)
            .padding(
                horizontal = if (isCompact) 0.dp else LocalLinkpointDensity.current.microSpacing,
                vertical = LocalLinkpointDensity.current.menuItemVerticalPadding,
            ),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
    ) {
        if (!isCompact && showChannelBadge) {
            ThemedSurface(
                role = ThemedSurfaceRole.BADGE,
                containerColor = resolveWorldChatChannelBadgeContainerColor(contentCs),
                contentColor = contentCs.onSurfaceVariant,
                applySurfaceTreatment = WORLD_CHAT_NESTED_BADGE_APPLY_SURFACE_TREATMENT,
                modifier = Modifier.testTag("world_chat_channel_label"),
            ) {
                Text(
                    text = activeChannelLabel,
                    style = scaleTokens.scaleTextStyle(MaterialTheme.typography.labelSmall),
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.hudChipHorizontalPadding, vertical = 2.dp),
                )
            }
        }
        val scaledInputBodyStyle = scaleTokens.scaleTextStyle(MaterialTheme.typography.bodyMedium)
        if (look.isCommandPromptChrome) {
            PipBoyTerminalPromptPrefix(
                style = scaledInputBodyStyle.copy(
                    fontFamily = look.monoFontFamily,
                    fontWeight = FontWeight.Bold,
                ),
                testTagValue = "world_chat_pipboy_prompt",
            )
        }
        val inputFontFamily = if (look.isCommandPromptChrome) look.monoFontFamily else null
        val chatInputInteractionSource = remember { MutableInteractionSource() }
        val performUiAudio = LocalUiAudioFeedback.current
        val modalTransitionCloseAudio = LocalModalTransitionCloseAudio.current
        Box(
            modifier = Modifier
                .weight(1f)
                .defaultMinSize(minWidth = HUD_MIN_TOUCH_TARGET)
                .linkpointFocusRing(interactionSource = chatInputInteractionSource)
                .themedInlineInputWell(
                    look = look,
                    shape = look.inputShape,
                    skeuomorphContentPadding = PaddingValues(
                        horizontal = look.densityTokens.compactSpacing,
                        vertical = look.densityTokens.microSpacing,
                    ),
                    testTag = "world_chat_input_well",
                ),
            contentAlignment = Alignment.CenterStart,
        ) {
            BasicTextField(
                value = fieldValue,
                onValueChange = onFieldValueChange,
                singleLine = true,
                interactionSource = chatInputInteractionSource,
                textStyle = scaledInputBodyStyle.copy(
                    color = chatBarContentColors.inputText,
                    fontFamily = inputFontFamily,
                ),
                cursorBrush = SolidColor(chatBarContentColors.cursor),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                keyboardActions = KeyboardActions(
                    onSend = {
                        if (canSend) onSend()
                    },
                ),
                decorationBox = { innerTextField ->
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = resolvedTargetSize),
                        contentAlignment = Alignment.CenterStart,
                    ) {
                        if (text.isEmpty()) {
                            val placeholderText = if (oocMode) {
                                "${oocStyle.open} ${stringResource(ViewerResourceBridge.stringResByName("roleplay_ooc_placeholder"))} ${oocStyle.close}"
                            } else {
                                stringResource(range.placeholderRes)
                            }
                            Text(
                                text = placeholderText,
                                style = scaledInputBodyStyle.copy(fontFamily = inputFontFamily),
                                color = chatBarContentColors.placeholder,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        innerTextField()
                    }
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = resolvedTargetSize)
                    .focusRequester(focusRequester)
                    .autoWorldTextInputFocus()
                    .onPreviewKeyEvent { keyEvent ->
                        if (shouldDismissOverlayOnKeyEvent(keyEvent.key, keyEvent.type, canDismiss = true)) {
                            if (modalTransitionCloseAudio != null) {
                                modalTransitionCloseAudio()
                            } else {
                                performUiAudio(UiInteractionSound.DRAWER_CLOSE)
                            }
                            focusManager.clearFocus()
                            onDismissed()
                            true
                        } else {
                            onHandlePreviewKeyEvent(keyEvent)
                        }
                    }
                    .onFocusChanged { focusState ->
                        val wasFocused = inputFocused
                        onInputFocusedChange(focusState.isFocused)
                        if (wasFocused && !focusState.isFocused && !chatInputFocusController.restoreFocusPending) {
                            onDismissed()
                        }
                    }
                    .semantics {
                        contentDescription = activeInputDescription
                        commandError?.let { error(it) }
                    }
                    .testTag("world_chat_input"),
            )
        }
    }
}

@Composable
private fun WorldChatBarLayoutContent(
    compactLayout: Boolean,
    resolvedTargetSize: Dp,
    scaleTokens: SecondaryHudOverlayScaleTokens,
    look: app.linkpoint.viewer.theme.ResolvedLook,
    rangeLabel: String,
    rangeShortLabel: String,
    activeChannelLabel: String,
    rangeAccent: Color,
    rangeOnAccent: Color,
    text: String,
    canSend: Boolean,
    isListening: Boolean,
    speechRecognitionAvailable: Boolean,
    emojiPickerOpen: Boolean,
    replyTranslateEnabled: Boolean,
    roleplayStripExpanded: Boolean,
    oocMode: Boolean,
    dictateStateLabel: String,
    dictateActionLabel: String,
    emojiActionLabel: String,
    translateActionLabel: String,
    showHistoryRecallTrigger: Boolean,
    chatBarContentColors: WorldChatBarContentColors,
    chatInputFocusController: MovableFocusController,
    historyToggleButton: @Composable () -> Unit,
    chatInputRow: @Composable (Modifier, Boolean, Boolean) -> Unit,
    onCycleRange: () -> Unit,
    onRecallPrevious: () -> Unit,
    onEmojiToggleClick: () -> Unit,
    onDictateClick: () -> Unit,
    onDictateLongClick: (() -> Unit)?,
    onTranslateToggleClick: () -> Unit,
    onRoleplayToggleClick: () -> Unit,
    onSendClick: () -> Unit,
    onOverflowOpenHaptic: () -> Unit,
) {
    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
        val barMaxWidth = maxWidth
        val density = LocalDensity.current
        val textMeasurer = rememberTextMeasurer()
        val baseTextStyle = LocalTextStyle.current
        val scaledLabelSmallStyle = scaleTokens.scaleTextStyle(MaterialTheme.typography.labelSmall)
        val rangeTextStyle = baseTextStyle.merge(
            scaledLabelSmallStyle.copy(fontWeight = FontWeight.SemiBold),
        )
        val channelTextStyle = baseTextStyle.merge(
            scaledLabelSmallStyle.copy(fontWeight = FontWeight.Medium),
        )
        val rangeTextWidthDp = remember(rangeLabel, rangeTextStyle, density) {
            with(density) {
                textMeasurer.measure(
                    text = rangeLabel,
                    style = rangeTextStyle,
                    maxLines = 1,
                    softWrap = false,
                ).size.width.toDp()
            }
        }
        val channelTextWidthDp = remember(activeChannelLabel, channelTextStyle, density) {
            with(density) {
                textMeasurer.measure(
                    text = activeChannelLabel,
                    style = channelTextStyle,
                    maxLines = 1,
                    softWrap = false,
                ).size.width.toDp()
            }
        }
        val promptPrefixStyle = baseTextStyle.merge(
            scaleTokens.scaleTextStyle(MaterialTheme.typography.bodyMedium).copy(
                fontFamily = look.monoFontFamily,
                fontWeight = FontWeight.Bold,
            ),
        )
        val promptChromeWidth = if (look.isCommandPromptChrome) {
            val promptGlyphWidthDp = remember(promptPrefixStyle, density) {
                with(density) {
                    textMeasurer.measure(
                        text = ">",
                        style = promptPrefixStyle,
                        maxLines = 1,
                        softWrap = false,
                    ).size.width.toDp()
                }
            }
            with(density) { (promptGlyphWidthDp.roundToPx() + look.densityTokens.compactSpacing.roundToPx()).toDp() }
        } else {
            0.dp
        }
        val retroInputWellChromeWidth = if (look.retroControlBevel.enabled || look.usesSkeuomorphTactileBevel()) {
            with(density) { ((WORLD_CHAT_BAR_RETRO_INPUT_WELL_CHROME_WIDTH / 2).roundToPx() * 2).toDp() }
        } else {
            0.dp
        }
        val extraInputChromeWidth = promptChromeWidth + retroInputWellChromeWidth
        val nonCompactButtonCount = computeNonCompactChatBarButtonCount(speechRecognitionAvailable, showHistoryRecallTrigger)
        val rangeHorizontalPadding = LocalLinkpointDensity.current.textButtonHorizontalPadding
        val nonCompactRangeButtonWidth = with(density) {
            maxOf(resolvedTargetSize.roundToPx(), rangeTextWidthDp.roundToPx() + rangeHorizontalPadding.roundToPx() * 2 + 2.dp.roundToPx() * 2).toDp()
        }
        val nonCompactInlineChromeWidth = with(density) {
            (channelTextWidthDp.roundToPx() + 5.dp.roundToPx() * 2 + look.densityTokens.compactSpacing.roundToPx() + extraInputChromeWidth.roundToPx()).toDp()
        }
        val effectiveCompactLayout = compactLayout || shouldUseCompactChatBarForWidthBudget(
            availableWidth = maxWidth,
            targetSize = resolvedTargetSize,
            buttonCount = nonCompactButtonCount,
            rangeButtonWidth = nonCompactRangeButtonWidth,
            outerHorizontalPadding = WORLD_CHAT_BAR_OUTER_HORIZONTAL_PADDING,
            itemSpacing = look.densityTokens.microSpacing,
            inputRowHorizontalPadding = WORLD_CHAT_BAR_INPUT_ROW_HORIZONTAL_PADDING,
            inlineChromeWidth = nonCompactInlineChromeWidth,
            layoutDensity = density.density,
        )
        if (effectiveCompactLayout) {
            val rangeChannelCd = stringResource(FeatureSocialR.string.social_world_chat_range_channel_cd, rangeShortLabel, activeChannelLabel)
            val compactChipHorizontalPadding = 4.dp
            val stackedChipWidth = maxOf(
                resolvedTargetSize,
                maxOf(rangeTextWidthDp, channelTextWidthDp) + (compactChipHorizontalPadding * 2) + 4.dp,
            )
            val compactItemSpacing = look.densityTokens.microSpacing.coerceAtMost(2.dp)
            val compactHorizontalPadding = 2.dp

            val useTwoRowCompact = shouldUseTwoRowCompactChatBarLayout(
                availableWidth = maxWidth,
                targetSize = resolvedTargetSize,
                stackedChipWidth = stackedChipWidth,
                horizontalPadding = compactHorizontalPadding,
                itemSpacing = compactItemSpacing,
                extraInputChromeWidth = extraInputChromeWidth,
                layoutDensity = density.density,
            )
            chatInputFocusController.onTransitionKey(if (useTwoRowCompact) 2 else 1)
            if (useTwoRowCompact) {
                val rowSpacing = look.densityTokens.compactSpacing
                val rowHorizontalPadding = 4.dp
                val pillHorizontalPadding = 10.dp
                val pillInnerGap = 8.dp
                val pillDividerWidth = 1.dp
                val horizontalPillWidth = rangeTextWidthDp +
                    channelTextWidthDp +
                    (pillHorizontalPadding * 2) +
                    (pillInnerGap * 2) +
                    pillDividerWidth +
                    12.dp
                val topRowContentWidth = (barMaxWidth - (rowHorizontalPadding * 2)).coerceAtLeast(0.dp)
                val minInlineRangeWidth = maxOf(resolvedTargetSize, stackedChipWidth)
                val topRowHasRoomForInlineRange = topRowContentWidth >=
                    (resolvedTargetSize * 2) + minInlineRangeWidth + (rowSpacing * 2)

                val rangeTogglePill: @Composable (Modifier) -> Unit = { containerModifier ->
                    BoxWithConstraints(
                        modifier = containerModifier,
                        contentAlignment = Alignment.Center,
                    ) {
                        val useHorizontalPillInTopRow = horizontalPillWidth <= maxWidth
                        Box(
                            modifier = Modifier
                                .defaultMinSize(minWidth = resolvedTargetSize, minHeight = resolvedTargetSize)
                                .clip(LocalLinkpointLook.current.tileShape)
                                .themedAudioClickable(shape = LocalLinkpointLook.current.tileShape, drawBorder = false, role = Role.Button, onClick = onCycleRange)
                                .semantics { contentDescription = rangeChannelCd }
                                .testTag("world_chat_range_toggle"),
                            contentAlignment = Alignment.Center,
                        ) {
                            ThemedSurface(
                                role = ThemedSurfaceRole.BADGE,
                                shape = if (useHorizontalPillInTopRow) look.badgeShape else look.tileShape,
                                containerColor = rangeAccent,
                                contentColor = rangeOnAccent,
                                applySurfaceTreatment = WORLD_CHAT_NESTED_BADGE_APPLY_SURFACE_TREATMENT,
                                modifier = Modifier.defaultMinSize(minWidth = resolvedTargetSize),
                            ) {
                                if (useHorizontalPillInTopRow) {
                                    Row(
                                        modifier = Modifier.padding(
                                            horizontal = pillHorizontalPadding,
                                            vertical = LocalLinkpointDensity.current.compactSpacing,
                                        ),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(pillInnerGap),
                                    ) {
                                        Text(
                                            text = rangeLabel,
                                            style = rangeTextStyle,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        Box(
                                            modifier = Modifier
                                                .width(pillDividerWidth)
                                                .height(14.dp)
                                                .background(
                                                    MaterialTheme.colorScheme.themedBorderTint(
                                                        rangeOnAccent,
                                                        alpha = 0.35f,
                                                    ),
                                                ),
                                        )
                                        Text(
                                            text = activeChannelLabel,
                                            style = channelTextStyle,
                                            color = rangeOnAccent,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.testTag("world_chat_channel_label"),
                                        )
                                    }
                                } else {
                                    Column(
                                        modifier = Modifier.padding(
                                            horizontal = LocalLinkpointDensity.current.hudChipHorizontalPadding,
                                            vertical = 3.dp,
                                        ),
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        verticalArrangement = Arrangement.Center,
                                    ) {
                                        Text(
                                            text = rangeLabel,
                                            style = rangeTextStyle,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        Text(
                                            text = activeChannelLabel,
                                            style = channelTextStyle,
                                            color = rangeOnAccent,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.testTag("world_chat_channel_label"),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = rowHorizontalPadding, vertical = LocalLinkpointDensity.current.microSpacing),
                    verticalArrangement = Arrangement.spacedBy(rowSpacing),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = if (topRowHasRoomForInlineRange) {
                            Arrangement.spacedBy(rowSpacing)
                        } else {
                            Arrangement.SpaceBetween
                        },
                    ) {
                        historyToggleButton()
                        if (topRowHasRoomForInlineRange) {
                            rangeTogglePill(Modifier.weight(1f))
                        }
                        WorldChatCompactOverflowAction(
                            targetSize = resolvedTargetSize,
                            hudScale = scaleTokens.clampedScale,
                            isListening = isListening,
                            speechRecognitionAvailable = speechRecognitionAvailable,
                            emojiPickerOpen = emojiPickerOpen,
                            replyTranslateEnabled = replyTranslateEnabled,
                            roleplayStripExpanded = roleplayStripExpanded,
                            roleplayOocActive = oocMode,
                            dictateStateLabel = dictateStateLabel,
                            dictateActionLabel = dictateActionLabel,
                            emojiActionLabel = emojiActionLabel,
                            translateActionLabel = translateActionLabel,
                            showHistoryRecallTrigger = showHistoryRecallTrigger,
                            contentColors = chatBarContentColors,
                            onRecallPrevious = onRecallPrevious,
                            onEmojiToggleClick = onEmojiToggleClick,
                            onDictateClick = onDictateClick,
                            onTranslateToggleClick = onTranslateToggleClick,
                            onRoleplayToggleClick = onRoleplayToggleClick,
                            onOverflowOpenHaptic = onOverflowOpenHaptic,
                        )
                    }
                    if (!topRowHasRoomForInlineRange) {
                        rangeTogglePill(Modifier.fillMaxWidth())
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(rowSpacing),
                    ) {
                        chatInputRow(Modifier.weight(1f), true, true)
                        WorldChatSendButton(
                            targetSize = resolvedTargetSize,
                            hudScale = scaleTokens.clampedScale,
                            canSend = canSend,
                            contentColors = chatBarContentColors,
                            onSendClick = onSendClick,
                        )
                    }
                }
            } else {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = compactHorizontalPadding, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(compactItemSpacing),
                ) {
                    historyToggleButton()
                    Box(
                        modifier = Modifier
                            .defaultMinSize(minWidth = resolvedTargetSize, minHeight = resolvedTargetSize)
                            .clip(LocalLinkpointLook.current.tileShape)
                            .themedAudioClickable(shape = LocalLinkpointLook.current.tileShape, drawBorder = false, role = Role.Button, onClick = onCycleRange)
                            .semantics { contentDescription = rangeChannelCd }
                            .padding(vertical = LocalLinkpointDensity.current.microSpacing)
                            .testTag("world_chat_range_toggle"),
                        contentAlignment = Alignment.Center,
                    ) {
                        ThemedSurface(
                            role = ThemedSurfaceRole.BADGE,
                            shape = LocalLinkpointLook.current.tileShape,
                            containerColor = rangeAccent,
                            contentColor = rangeOnAccent,
                            applySurfaceTreatment = WORLD_CHAT_NESTED_BADGE_APPLY_SURFACE_TREATMENT,
                            modifier = Modifier.defaultMinSize(minWidth = resolvedTargetSize),
                        ) {
                            Column(
                                modifier = Modifier.padding(horizontal = compactChipHorizontalPadding, vertical = 2.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.Center,
                            ) {
                                Text(
                                    text = rangeLabel,
                                    style = rangeTextStyle,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = activeChannelLabel,
                                    style = channelTextStyle,
                                    color = rangeOnAccent,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.testTag("world_chat_channel_label"),
                                )
                            }
                        }
                    }
                    chatInputRow(Modifier.weight(1f), true, true)
                    WorldChatTrailingActions(
                        compactLayout = true,
                        targetSize = resolvedTargetSize,
                        hudScale = scaleTokens.clampedScale,
                        text = text,
                        canSend = canSend,
                        isListening = isListening,
                        speechRecognitionAvailable = speechRecognitionAvailable,
                        emojiPickerOpen = emojiPickerOpen,
                        replyTranslateEnabled = replyTranslateEnabled,
                        roleplayStripExpanded = roleplayStripExpanded,
                        roleplayOocActive = oocMode,
                        dictateStateLabel = dictateStateLabel,
                        dictateActionLabel = dictateActionLabel,
                        emojiActionLabel = emojiActionLabel,
                        translateActionLabel = translateActionLabel,
                        showHistoryRecallTrigger = showHistoryRecallTrigger,
                        contentColors = chatBarContentColors,
                        onRecallPrevious = onRecallPrevious,
                        onEmojiToggleClick = onEmojiToggleClick,
                        onDictateClick = onDictateClick,
                        onDictateLongClick = onDictateLongClick,
                        onTranslateToggleClick = onTranslateToggleClick,
                        onRoleplayToggleClick = onRoleplayToggleClick,
                        onSendClick = onSendClick,
                        onOverflowOpenHaptic = onOverflowOpenHaptic,
                    )
                }
            }
        } else {
            chatInputFocusController.onTransitionKey(0)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = LocalLinkpointDensity.current.microSpacing, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(look.densityTokens.microSpacing),
            ) {
                historyToggleButton()

                val rangeOnlyCd = stringResource(FeatureSocialR.string.social_world_chat_range_cd, rangeShortLabel)
                Box(
                    modifier = Modifier
                        .defaultMinSize(minWidth = resolvedTargetSize, minHeight = resolvedTargetSize)
                        .clip(LocalLinkpointLook.current.tileShape)
                        .themedAudioClickable(shape = LocalLinkpointLook.current.tileShape, drawBorder = false, role = Role.Button, onClick = onCycleRange)
                        .semantics {
                            contentDescription = rangeOnlyCd
                        }
                        .padding(horizontal = 2.dp, vertical = LocalLinkpointDensity.current.menuItemVerticalPadding)
                        .testTag("world_chat_range_toggle"),
                    contentAlignment = Alignment.Center,
                ) {
                    ThemedSurface(
                        role = ThemedSurfaceRole.BADGE,
                        containerColor = rangeAccent,
                        contentColor = rangeOnAccent,
                        applySurfaceTreatment = WORLD_CHAT_NESTED_BADGE_APPLY_SURFACE_TREATMENT,
                    ) {
                        Text(
                            text = rangeLabel,
                            style = scaledLabelSmallStyle,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(
                                horizontal = LocalLinkpointDensity.current.textButtonHorizontalPadding,
                                vertical = LocalLinkpointDensity.current.compactSpacing,
                            ),
                        )
                    }
                }

                // Below 680dp the channel badge yields so the input keeps >=160dp;
                // channel stays in placeholder/content description/range semantics.
                chatInputRow(Modifier.weight(1f), false, barMaxWidth >= 680.dp)

                WorldChatTrailingActions(
                    compactLayout = false,
                    targetSize = resolvedTargetSize,
                    hudScale = scaleTokens.clampedScale,
                    text = text,
                    canSend = canSend,
                    isListening = isListening,
                    speechRecognitionAvailable = speechRecognitionAvailable,
                    emojiPickerOpen = emojiPickerOpen,
                    replyTranslateEnabled = replyTranslateEnabled,
                    roleplayStripExpanded = roleplayStripExpanded,
                    roleplayOocActive = oocMode,
                    dictateStateLabel = dictateStateLabel,
                    dictateActionLabel = dictateActionLabel,
                    emojiActionLabel = emojiActionLabel,
                    translateActionLabel = translateActionLabel,
                    showHistoryRecallTrigger = showHistoryRecallTrigger,
                    contentColors = chatBarContentColors,
                    onRecallPrevious = onRecallPrevious,
                    onEmojiToggleClick = onEmojiToggleClick,
                    onDictateClick = onDictateClick,
                    onDictateLongClick = onDictateLongClick,
                    onTranslateToggleClick = onTranslateToggleClick,
                    onRoleplayToggleClick = onRoleplayToggleClick,
                    onSendClick = onSendClick,
                    onOverflowOpenHaptic = onOverflowOpenHaptic,
                )
            }
        }
    }
}

@Composable
private fun WorldChatMiniFeedOverlay(
    host: ViewerHost,
    recentLocalLines: List<ChatEntry>,
    containerColor: Color,
    border: BorderStroke?,
    feedShape: Shape,
    hideNearbyNames: Boolean,
    onClearFocus: () -> Unit,
    onOpenFullChat: () -> Unit,
) {
    val translationStates by host.chatTranslationController.messageStates.collectAsStateWithLifecycle()
    val chatFontSize by host.chatDisplayPrefs.chatFontSize.collectAsStateWithLifecycle()
    val chatTextColors by host.chatDisplayPrefs.chatTextColors.collectAsStateWithLifecycle()
    val chatNavState by host.chatNavigationState.state.collectAsStateWithLifecycle()
    val friendIds = rememberFriendIds(host)
    WorldChatMiniFeed(
        lines = recentLocalLines,
        translationStates = translationStates,
        containerColor = containerColor,
        border = border,
        shape = feedShape,
        onOpenFullChat = {
            onClearFocus()
            onOpenFullChat()
        },
        onLinkClick = { uri, sender ->
            onClearFocus()
            host.handleViewerUri(uri, sourceLabel = sender)
        },
        chatFontSize = chatFontSize,
        chatTextColors = chatTextColors,
        friendIds = friendIds,
        hideNames = hideNearbyNames,
        selfId = host.session.selfId,
        sourceFilter = chatNavState.localChatSourceFilter,
        onResetSourceFilter = {
            host.chatNavigationState.setLocalChatSourceFilter(LocalChatSourceFilter.ALL)
        },
    )
}
