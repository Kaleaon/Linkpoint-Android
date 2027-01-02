package app.linkpoint.viewer.ui

import android.content.Context
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draganddrop.DragAndDropEvent
import androidx.compose.ui.draganddrop.DragAndDropTarget
import androidx.compose.ui.draganddrop.mimeTypes
import androidx.compose.ui.draganddrop.toAndroidDragEvent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.tools.LandmarkAssetParser
import app.linkpoint.core.tools.MapTiles
import app.linkpoint.viewer.ChatDraftKey
import app.linkpoint.viewer.InboundShareParser
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.GroupSilenceDuration
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.ui.components.AsyncActionFeedback
import app.linkpoint.viewer.ui.components.LinkpointInlineStatusBanner
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.ResponsiveReadingChromeContainer
import app.linkpoint.viewer.ui.components.ThemedDropdownMenu
import app.linkpoint.viewer.ui.components.ThemedDropdownMenuItem
import app.linkpoint.viewer.ui.components.ThemedIconButton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import java.util.Locale
import java.util.UUID
import app.linkpoint.feature.social.R as FeatureSocialR
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

class ChatDragDropState {
    var openImRecipient by mutableStateOf<Pair<UUID, String>?>(null)
    var openConferenceId by mutableStateOf<UUID?>(null)
    var openGroupId by mutableStateOf<UUID?>(null)
    var activeChatDropPreview by mutableStateOf<ChatDropAction?>(null)
    var pendingShareConfirm by mutableStateOf<ChatDropAction.ShareItemWithImRecipient?>(null)

    fun activeChatDraftKey(activeSubView: String): ChatDraftKey = CockpitDropRouter.resolveActiveChatDraftKey(
        activeSubView = activeSubView,
        openImRecipient = openImRecipient,
        openConferenceId = openConferenceId,
        openGroupId = openGroupId,
    )

    fun evaluateChatDrop(
        payload: InventoryDragPayload,
        host: ViewerHost,
        isConnected: Boolean,
        activeSubView: String,
        chatContext: Context,
    ): ChatDropAction {
        val activeImRecipient = CockpitDropRouter.resolveActiveImRecipientForDrop(
            activeSubView = activeSubView,
            openImRecipient = openImRecipient,
            openConferenceId = openConferenceId,
        )
        val inv = host.session.inventory.value
        return CockpitDropRouter.resolveChatDropAction(
            payload = payload,
            inv = inv,
            isConnected = isConnected,
            activeImRecipient = activeImRecipient,
            selfId = host.session.selfId,
            rlvaEnabled = host.rlvaEnabled.value,
            rlvaAllowsShare = host.session.rlva.canShare(activeImRecipient?.first),
            activeWornItemIds = host.session.activeWornItemIds(inv),
        )
    }

    fun showChatDropFeedback(
        message: String,
        chatSnackbarHost: SnackbarHostState?,
        scope: CoroutineScope,
    ) {
        if (chatSnackbarHost != null) {
            scope.launch {
                val _ = chatSnackbarHost.showSnackbar(message)
            }
        }
    }

    fun executeChatDrop(
        payload: InventoryDragPayload,
        host: ViewerHost,
        isConnected: Boolean,
        activeSubView: String,
        chatContext: Context,
        chatSnackbarHost: SnackbarHostState?,
        scope: CoroutineScope,
    ) {
        when (val action = evaluateChatDrop(payload, host, isConnected, activeSubView, chatContext)) {
            is ChatDropAction.InsertLandmarkSlurl -> {
                val draftKey = activeChatDraftKey(activeSubView)
                val item = action.item
                scope.launch {
                    val hint = LandmarkAssetParser.parseLocationHint(item.name, item.description)
                    val slurl = if (hint != null) {
                        MapTiles.formatSlurl(
                            hint.regionName,
                            hint.localX.toInt(),
                            hint.localY.toInt(),
                            hint.localZ.toInt(),
                        )
                    } else {
                        val assetId = host.session.resolveLandmarkAssetId(item)
                        val resolved = if (assetId != null) {
                            try {
                                val parsed = host.session.fetchLandmarkAsset(assetId)
                                val gx = parsed?.gridX
                                val gy = parsed?.gridY
                                if (parsed != null && gx != null && gy != null) {
                                    val regionName = host.session.resolveRegionNameByGridCoords(
                                        gx,
                                        gy,
                                    )?.trim()
                                    if (!regionName.isNullOrEmpty()) {
                                        MapTiles.formatSlurl(
                                            regionName,
                                            parsed.localX.toInt(),
                                            parsed.localY.toInt(),
                                            parsed.localZ.toInt(),
                                        )
                                    } else {
                                        null
                                    }
                                } else {
                                    null
                                }
                            } catch (e: CancellationException) {
                                throw e
                            } catch (_: Exception) {
                                null
                            }
                        } else {
                            null
                        }
                        resolved ?: item.name
                    }
                    val currentDraft = host.chatDrafts.draftFor(draftKey)
                    host.chatDrafts.setDraft(draftKey, CockpitDropRouter.appendSlurlToDraft(currentDraft, slurl))
                    showChatDropFeedback(action.label.asString(chatContext), chatSnackbarHost, scope)
                }
            }

            is ChatDropAction.ShareItemWithImRecipient -> {
                pendingShareConfirm = action
            }

            is ChatDropAction.InsertExternalText,
            is ChatDropAction.UploadExternalImage,
            -> Unit

            is ChatDropAction.Rejected -> {
                showChatDropFeedback(action.reason.asString(chatContext), chatSnackbarHost, scope)
            }
        }
    }

    private fun resolveActiveChannelLabel(
        host: ViewerHost,
        activeSubView: String,
    ): UiText {
        val confTitle = openConferenceId?.let { id ->
            host.session.conferenceSessions.value[id]?.title
        }
        val groupName = openGroupId?.let { id ->
            host.session.groups.value.firstOrNull { it.id == id }?.name
        }
        return CockpitDropRouter.resolveActiveChatTargetLabel(
            activeSubView = activeSubView,
            openImRecipient = openImRecipient,
            openConferenceTitle = confTitle,
            openGroupName = groupName,
        )
    }

    private fun updateExternalChatPreview(
        event: DragAndDropEvent,
        host: ViewerHost,
        activeSubView: String,
    ) {
        val externalKind = ExternalDragCoordinator.classifyMimeTypes(event.mimeTypes()) ?: return
        val channelLabel = resolveActiveChannelLabel(host, activeSubView)
        activeChatDropPreview = CockpitDropRouter.resolveExternalChatDropPreview(
            kind = externalKind,
            targetChannelLabel = channelLabel,
        )
    }

    private fun handleExternalChatDrop(
        event: DragAndDropEvent,
        host: ViewerHost,
        activeSubView: String,
        chatContext: Context,
        chatSnackbarHost: SnackbarHostState?,
        scope: CoroutineScope,
        onHaptic: (isError: Boolean) -> Unit,
    ): Boolean {
        val externalKind = ExternalDragCoordinator.classifyMimeTypes(event.mimeTypes())
        if (externalKind == null) {
            onHaptic(true)
            showChatDropFeedback(
                chatContext.getString(UiComponentsR.string.chat_drop_err_unsupported),
                chatSnackbarHost,
                scope,
            )
            return false
        }
        val androidEvent = event.toAndroidDragEvent()
        return when (externalKind) {
            ExternalDragKind.TEXT,
            ExternalDragKind.URI_LIST,
            -> {
                val rawText = ExternalDragCoordinator.extractTextPayload(
                    clipData = androidEvent.clipData,
                    isUriList = externalKind == ExternalDragKind.URI_LIST,
                )
                val parsed = ExternalDragCoordinator.parseExternalTextDrop(
                    rawText = rawText,
                    isUriList = externalKind == ExternalDragKind.URI_LIST,
                    ownPackageName = chatContext.applicationContext.packageName,
                )
                val textToInsert = when (parsed) {
                    is ExternalTextDropResult.Slurl -> parsed.slurl
                    is ExternalTextDropResult.PlainText -> parsed.text
                    ExternalTextDropResult.EmptyOrUnsupported -> null
                }
                if (textToInsert.isNullOrBlank()) {
                    onHaptic(true)
                    showChatDropFeedback(
                        chatContext.getString(UiComponentsR.string.chat_drop_err_unsupported),
                        chatSnackbarHost,
                        scope,
                    )
                    return false
                }
                val draftKey = activeChatDraftKey(activeSubView)
                val currentDraft = host.chatDrafts.draftFor(draftKey)
                host.chatDrafts.setDraft(draftKey, CockpitDropRouter.appendTextToDraft(currentDraft, textToInsert))
                val channelLabel = resolveActiveChannelLabel(host, activeSubView).asString(chatContext)
                onHaptic(false)
                showChatDropFeedback(
                    chatContext.getString(UiComponentsR.string.chat_drop_inserted_into, channelLabel),
                    chatSnackbarHost,
                    scope,
                )
                true
            }

            ExternalDragKind.IMAGE -> {
                // Extract ClipData URIs and acquire temporary OS drag permissions synchronously
                // during onDrop before Android recycles the DragEvent.
                val uriStrings = ExternalDragCoordinator.extractImageUriStrings(androidEvent.clipData)
                val permissions = ExternalDragCoordinator.requestDropPermissions(chatContext, androidEvent)
                scope.launch {
                    val outcome = ExternalDragCoordinator.stageExternalImageDrop(
                        context = chatContext,
                        host = host,
                        uriStrings = uriStrings,
                        permissions = permissions,
                    )
                    when (outcome) {
                        is ExternalImageStageOutcome.SingleReady -> {
                            onHaptic(false)
                            host.handleInboundSharedImage(
                                filePath = outcome.filePath,
                                displayName = outcome.displayName,
                                sourceAppLabel = null,
                            )
                        }

                        is ExternalImageStageOutcome.BatchReady -> {
                            if (outcome.truncatedCount > 0) {
                                onHaptic(true)
                                showChatDropFeedback(
                                    chatContext.getString(
                                        ViewerResourceBridge.stringResByName(
                                            "inbound_share_batch_truncated",
                                            "First %1\$d images queued (maximum per share).",
                                        ),
                                        InboundShareParser.MAX_SHARED_IMAGE_BATCH_COUNT,
                                    ),
                                    chatSnackbarHost,
                                    scope,
                                )
                            } else {
                                onHaptic(false)
                            }
                            host.handleInboundSharedImageBatch(
                                batchDirPath = outcome.batchDirPath,
                                items = outcome.items,
                                sourceAppLabel = null,
                            )
                        }

                        is ExternalImageStageOutcome.TooLarge -> {
                            onHaptic(true)
                            showChatDropFeedback(
                                chatContext.getString(
                                    ViewerResourceBridge.stringResByName(
                                        "inbound_share_error_too_large",
                                        "Shared image exceeds the %1\$d MB upload limit.",
                                    ),
                                    outcome.maxMb,
                                ),
                                chatSnackbarHost,
                                scope,
                            )
                        }

                        is ExternalImageStageOutcome.InvalidUri -> {
                            onHaptic(true)
                            showChatDropFeedback(
                                chatContext.getString(
                                    ViewerResourceBridge.stringResByName(
                                        "inbound_share_error_invalid_uri",
                                        "Unsupported shared image link.",
                                    ),
                                ),
                                chatSnackbarHost,
                                scope,
                            )
                        }

                        ExternalImageStageOutcome.Unreadable -> {
                            onHaptic(true)
                            showChatDropFeedback(
                                chatContext.getString(
                                    ViewerResourceBridge.stringResByName(
                                        "inbound_share_error_unreadable",
                                        "Could not read shared image.",
                                    ),
                                ),
                                chatSnackbarHost,
                                scope,
                            )
                        }
                    }
                }
                true
            }
        }
    }

    fun createDropTarget(
        host: ViewerHost,
        isConnected: Boolean,
        activeSubView: String,
        chatContext: Context,
        chatSnackbarHost: SnackbarHostState?,
        scope: CoroutineScope,
        onHaptic: (isError: Boolean) -> Unit = {},
    ): DragAndDropTarget = object : DragAndDropTarget {
        override fun onEntered(event: DragAndDropEvent) {
            val payload = InventoryDragPayload.fromDragEvent(event)
            if (payload != null) {
                activeChatDropPreview = evaluateChatDrop(payload, host, isConnected, activeSubView, chatContext)
            } else {
                updateExternalChatPreview(event, host, activeSubView)
            }
        }

        override fun onMoved(event: DragAndDropEvent) {
            val payload = InventoryDragPayload.fromDragEvent(event)
            if (payload != null) {
                activeChatDropPreview = evaluateChatDrop(payload, host, isConnected, activeSubView, chatContext)
            } else {
                updateExternalChatPreview(event, host, activeSubView)
            }
        }

        override fun onExited(event: DragAndDropEvent) {
            activeChatDropPreview = null
        }

        override fun onEnded(event: DragAndDropEvent) {
            activeChatDropPreview = null
        }

        override fun onDrop(event: DragAndDropEvent): Boolean {
            activeChatDropPreview = null
            val payload = InventoryDragPayload.fromDragEvent(event)
            if (payload != null) {
                executeChatDrop(payload, host, isConnected, activeSubView, chatContext, chatSnackbarHost, scope)
                return true
            }
            return handleExternalChatDrop(
                event = event,
                host = host,
                activeSubView = activeSubView,
                chatContext = chatContext,
                chatSnackbarHost = chatSnackbarHost,
                scope = scope,
                onHaptic = onHaptic,
            )
        }
    }
}

@Composable
fun ImHeaderOverflowMenuItems(
    host: ViewerHost,
    imAiThreadKey: String,
    onDismiss: () -> Unit,
    imAutoTranslate: Boolean,
    detectedSourceLang: String?,
    targetLang: String,
    onToggleAutoTranslate: () -> Unit,
    onOpenFullLog: (() -> Unit)?,
    openName: String,
    onCloseThread: () -> Unit,
    showBlockAction: Boolean,
    isConnected: Boolean,
    blocked: Boolean,
    onToggleBlock: () -> Unit,
    showAddToConference: Boolean = false,
    onAddToConference: (() -> Unit)? = null,
) {
    val autoTranslateLabel = if (imAutoTranslate && !detectedSourceLang.isNullOrBlank() && detectedSourceLang != targetLang) {
        stringResource(
            ViewerResourceBridge.stringResByName("social_chat_auto_translate_pair", "Auto-translate: %1\$s -> %2\$s"),
            detectedSourceLang.uppercase(Locale.ROOT),
            targetLang.uppercase(Locale.ROOT),
        )
    } else if (imAutoTranslate) {
        stringResource(
            ViewerResourceBridge.stringResByName("social_chat_auto_translate_target", "Auto-translate -> %1\$s"),
            targetLang.uppercase(Locale.ROOT),
        )
    } else {
        stringResource(ViewerResourceBridge.stringResByName("social_chat_auto_translate_chip", "Auto-translate"))
    }
    ThemedDropdownMenuItem(
        text = { Text(autoTranslateLabel) },
        leadingIcon = { Icon(imageVector = LinkpointIcons.System.Locale, contentDescription = null) },
        trailingIcon = if (imAutoTranslate) {
            {
                Icon(
                    imageVector = LinkpointIcons.Status.Confirm,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                )
            }
        } else {
            null
        },
        selected = imAutoTranslate,
        onClick = {
            onDismiss()
            onToggleAutoTranslate()
        },
        modifier = Modifier
            .defaultMinSize(minHeight = 48.dp)
            .testTag("im_auto_translate_chip"),
    )
    if (showAddToConference && onAddToConference != null) {
        ThemedDropdownMenuItem(
            enabled = isConnected,
            text = { Text(stringResource(ViewerResourceBridge.stringResByName("chat_conference_add_to_conference", "Add to conference"))) },
            leadingIcon = { Icon(imageVector = LinkpointIcons.Avatar.AddFriend, contentDescription = null) },
            onClick = {
                onDismiss()
                onAddToConference()
            },
            modifier = Modifier
                .defaultMinSize(minHeight = 48.dp)
                .testTag("im_overflow_add_to_conference_item"),
        )
    }
    if (onOpenFullLog != null) {
        ThemedDropdownMenuItem(
            text = { Text(stringResource(ViewerResourceBridge.stringResByName("social_presence_and_logs_chat_im_logs", "Chat & IM Logs"))) },
            leadingIcon = { Icon(imageVector = LinkpointIcons.Nav.History, contentDescription = null) },
            onClick = {
                onDismiss()
                onOpenFullLog()
            },
            modifier = Modifier
                .defaultMinSize(minHeight = 48.dp)
                .testTag("im_overflow_logs_item"),
        )
    }
    ThemedDropdownMenuItem(
        text = { Text(stringResource(ViewerResourceBridge.stringResByName("chat_im_close_thread_cd", "Close conversation with %1\$s"), LocaleFormatters.isolateBidi(openName))) },
        leadingIcon = { Icon(imageVector = LinkpointIcons.Action.Close, contentDescription = null) },
        onClick = {
            onDismiss()
            onCloseThread()
        },
        modifier = Modifier
            .defaultMinSize(minHeight = 48.dp)
            .testTag("im_header_close_button"),
    )
    ChatAiOptOutMenuItem(host, imAiThreadKey, onDismiss, "im_overflow_ai_optout_item")
    if (showBlockAction) {
        ThemedDropdownMenuItem(
            enabled = isConnected,
            text = {
                Text(
                    text = if (blocked) stringResource(ViewerResourceBridge.stringResByName("chat_action_unblock", "Unblock")) else stringResource(ViewerResourceBridge.stringResByName("chat_action_block", "Block")),
                    color = if (blocked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                )
            },
            onClick = {
                onDismiss()
                onToggleBlock()
            },
            modifier = Modifier
                .defaultMinSize(minHeight = 48.dp)
                .testTag("im_overflow_block_item"),
        )
    }
}

@Composable
fun GroupMuteOptionsMenu(
    expanded: Boolean,
    onDismiss: () -> Unit,
    hasActiveRule: Boolean,
    onUnmute: () -> Unit,
    onSilence: (GroupSilenceDuration) -> Unit,
    onOpenNotificationRules: (() -> Unit)? = null,
) {
    ThemedDropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("group_mute_options_menu"),
    ) {
        if (onOpenNotificationRules != null) {
            ThemedDropdownMenuItem(
                text = { Text(stringResource(FeatureSocialR.string.group_notif_rules_title)) },
                onClick = {
                    onDismiss()
                    onOpenNotificationRules()
                },
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("group_mute_option_rules"),
            )
        }
        if (hasActiveRule) {
            ThemedDropdownMenuItem(
                text = { Text(stringResource(ViewerResourceBridge.stringResByName("group_mute_option_unmute", "Unmute"))) },
                onClick = {
                    onDismiss()
                    onUnmute()
                },
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("group_mute_option_unmute"),
            )
        }
        ThemedDropdownMenuItem(
            text = { Text(stringResource(FeatureSocialR.string.group_mute_option_15m)) },
            onClick = {
                onDismiss()
                onSilence(GroupSilenceDuration.FIFTEEN_MINUTES)
            },
            modifier = Modifier
                .defaultMinSize(minHeight = 48.dp)
                .testTag("group_mute_option_15m"),
        )
        ThemedDropdownMenuItem(
            text = { Text(stringResource(ViewerResourceBridge.stringResByName("group_mute_option_1h", "Snooze 1 hour"))) },
            onClick = {
                onDismiss()
                onSilence(GroupSilenceDuration.ONE_HOUR)
            },
            modifier = Modifier
                .defaultMinSize(minHeight = 48.dp)
                .testTag("group_mute_option_1h"),
        )
        ThemedDropdownMenuItem(
            text = { Text(stringResource(FeatureSocialR.string.group_mute_option_until_relog)) },
            onClick = {
                onDismiss()
                onSilence(GroupSilenceDuration.UNTIL_RELOG)
            },
            modifier = Modifier
                .defaultMinSize(minHeight = 48.dp)
                .testTag("group_mute_option_until_relog"),
        )
        ThemedDropdownMenuItem(
            text = { Text(stringResource(FeatureSocialR.string.group_mute_option_indefinite)) },
            onClick = {
                onDismiss()
                onSilence(GroupSilenceDuration.INDEFINITE)
            },
            modifier = Modifier
                .defaultMinSize(minHeight = 48.dp)
                .testTag("group_mute_option_indefinite"),
        )
    }
}

class ChatVoiceCallController(
    val isBusy: Boolean,
    val feedback: AsyncActionFeedback,
    val requestAndStart: () -> Unit,
    val retry: () -> Unit,
    val dismiss: () -> Unit,
)

@Composable
fun rememberChatVoiceCallController(
    host: ViewerHost,
    scopeKey: String,
    sessionId: UUID?,
    label: String,
    isGroupCall: Boolean,
    targetAgentId: UUID? = null,
): ChatVoiceCallController {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val callActionState by host.voiceActionCoordinator.callState.collectAsStateWithLifecycle()
    val busyCallingLabel = stringResource(ViewerResourceBridge.stringResByName("voice_action_busy_calling", "Connecting voice call…"))
    val callFailedMsg = stringResource(ViewerResourceBridge.stringResByName("voice_call_start_failed", "Could not start the voice call. Please try again."))
    fun launchCall() {
        val targetSessionId = sessionId ?: return
        val _ = host.voiceActionCoordinator.tryLaunch(
            scope = scope,
            group = VoiceActionGroup.CALL_SIGNALING,
            runningLabel = busyCallingLabel,
            scopeKey = scopeKey,
            formatFailure = { formatVoiceFailure(ctx, it, callFailedMsg, isCallAction = true) },
        ) {
            host.session.startVoiceCallResult(
                sessionId = targetSessionId,
                label = label,
                isGroupCall = isGroupCall,
                targetAgentId = targetAgentId,
            )
        }
    }
    val micPermRequester = rememberMicrophonePermissionRequester(
        host = host,
        reason = MicrophonePermissionReason.VOICE,
        onGranted = { launchCall() },
        onDenied = {
            host.session.voice.setMicrophoneMuted(true)
            launchCall()
        },
    )
    return ChatVoiceCallController(
        isBusy = callActionState.isBusy,
        feedback = callActionState.feedbackForScope(scopeKey),
        requestAndStart = {
            micPermRequester.request()
        },
        retry = { launchCall() },
        dismiss = { host.voiceActionCoordinator.dismiss(VoiceActionGroup.CALL_SIGNALING, scopeKey) },
    )
}

@Composable
fun ChatVoiceCallIconButton(
    controller: ChatVoiceCallController,
    label: String,
    testTag: String,
) {
    ThemedIconButton(
        onClick = controller.requestAndStart,
        enabled = !controller.isBusy,
        modifier = Modifier
            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
            .testTag(testTag),
    ) {
        Icon(
            imageVector = LinkpointIcons.Comms.VoiceCall,
            contentDescription = stringResource(ViewerResourceBridge.stringResByName("social_voice_start_call_cd", "Start voice call with %1\$s"), LocaleFormatters.isolateBidi(label)),
        )
    }
}

@Composable
fun ChatVoiceCallFeedbackBanner(
    controller: ChatVoiceCallController,
    canRetry: Boolean,
    testTag: String,
) {
    ResponsiveReadingChromeContainer {
        LinkpointInlineStatusBanner(
            feedback = controller.feedback,
            modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.screenPadding, vertical = LocalLinkpointDensity.current.microSpacing),
            onDismiss = controller.dismiss,
            onRetry = if (canRetry && !controller.isBusy) controller.retry else null,
            testTag = testTag,
        )
    }
}
