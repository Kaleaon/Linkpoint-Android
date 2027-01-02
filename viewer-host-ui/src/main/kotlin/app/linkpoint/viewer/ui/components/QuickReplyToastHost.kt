package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.viewer.ChatDraftKey
import app.linkpoint.viewer.ChatDraftStore
import app.linkpoint.viewer.QuickReplySendFailure
import app.linkpoint.viewer.QuickReplySendResult
import app.linkpoint.viewer.QuickReplyToastController
import app.linkpoint.viewer.QuickReplyToastItem
import app.linkpoint.viewer.QuickReplyToastKind
import app.linkpoint.viewer.QuickReplyToastPolicy
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.linkpointFocusRingIndicator
import app.linkpoint.viewer.ui.ChatDraftRecompositionHooks
import app.linkpoint.viewer.ui.safeAreaChromePadding
import kotlinx.coroutines.delay
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

/** A quick reply can only be sent when sending is available and the resident typed something real. */
fun canSendQuickReply(
    draft: String,
    sendAvailable: Boolean = true,
): Boolean = sendAvailable && draft.isNotBlank()

/**
 * The single polite announcement for a toast arrival: who, what they said,
 * and - when repeats folded into the same card - how many messages the
 * card now stands for. [moreMessagesLabel] is the localized count text,
 * supplied by the caller so this stays language-free.
 */
fun quickReplyAnnouncement(
    title: String,
    text: String,
    messageCount: Int,
    moreMessagesLabel: String?,
): String {
    val base = listOf(title.trim(), text.trim()).filter { it.isNotEmpty() }
        .joinToString(": ")
    return if (messageCount > 1 && !moreMessagesLabel.isNullOrBlank()) {
        "$base ($moreMessagesLabel)"
    } else {
        base
    }
}

fun quickReplyChannelIcon(kind: QuickReplyToastKind): ImageVector = when (kind) {
    QuickReplyToastKind.PRIVATE_IM -> LinkpointIcons.Avatar.Profile
    QuickReplyToastKind.GROUP_IM -> LinkpointIcons.Avatar.NearbyGroup
    QuickReplyToastKind.CONFERENCE_IM -> LinkpointIcons.Comms.ChatThread
}

@Composable
private fun quickReplyChannelBadgeLabel(kind: QuickReplyToastKind): String = when (kind) {
    QuickReplyToastKind.PRIVATE_IM -> stringResource(UiComponentsR.string.quick_reply_channel_private_im)
    QuickReplyToastKind.GROUP_IM -> stringResource(UiComponentsR.string.quick_reply_channel_group_im)
    QuickReplyToastKind.CONFERENCE_IM -> viewerStringResource("quick_reply_channel_conference_im", "Conference")
}

@Composable
private fun quickReplyChannelTint(kind: QuickReplyToastKind): Color {
    val cs = MaterialTheme.colorScheme
    return when (kind) {
        QuickReplyToastKind.PRIVATE_IM -> cs.primary
        QuickReplyToastKind.GROUP_IM -> cs.secondary
        QuickReplyToastKind.CONFERENCE_IM -> cs.tertiary
    }
}

@Composable
private fun quickReplyErrorText(failure: QuickReplySendFailure): String = when (failure) {
    QuickReplySendFailure.Offline -> viewerStringResource("quick_reply_error_offline", "Offline — reconnect to send.")
    QuickReplySendFailure.RlvaRestricted -> stringResource(UiComponentsR.string.quick_reply_error_rlva_sendim)
    QuickReplySendFailure.MissingTarget -> stringResource(UiComponentsR.string.quick_reply_error_missing_target)
    QuickReplySendFailure.TransportError -> stringResource(UiComponentsR.string.quick_reply_error_transport)
}

@Composable
private fun QuickReplyToastDraftSync(
    draftKey: ChatDraftKey,
    draftStore: ChatDraftStore,
    controller: QuickReplyToastController,
) {
    val draft by remember(draftStore, draftKey) {
        draftStore.draftFlow(draftKey)
    }.collectAsStateWithLifecycle()
    LaunchedEffect(draftKey, draft) {
        controller.syncDraft(draftKey, draft)
    }
}

/**
 * Renders the foreground quick-reply toasts owned by [controller] and
 * drives their expiry: whenever the visible list changes, a timer is
 * armed for the next unprotected expiry and prunes on time, so the host
 * needs no tick of its own. Toasts being answered (reply focus or a
 * typed draft) are expiry-paused by the controller and never pruned
 * from under the resident.
 *
 * Sending is the host's job: [onSend] returns a typed [QuickReplySendResult].
 * Only [QuickReplySendResult.Sent] clears the shared draft and dismisses the
 * toast; any [QuickReplySendFailure] keeps the card and its draft on screen
 * with a localized inline error. [sendUnavailableReason] surfaces offline or
 * RLVa `@sendim` locks before the resident taps Send while keeping Open and
 * Dismiss available.
 */
@Composable
fun QuickReplyToastHost(
    controller: QuickReplyToastController,
    onSend: (QuickReplyToastItem, String) -> QuickReplySendResult,
    onOpen: (QuickReplyToastItem) -> Unit,
    modifier: Modifier = Modifier,
    draftStore: ChatDraftStore? = null,
    sendUnavailableReason: (QuickReplyToastItem) -> QuickReplySendFailure? = { null },
    applyTopInsetPadding: Boolean = true,
    applyHorizontalPadding: Boolean = applyTopInsetPadding,
    nowMsProvider: () -> Long = { System.currentTimeMillis() },
) {
    ChatDraftRecompositionHooks.onQuickReplyToastHostComposed?.invoke()
    val items by controller.items.collectAsStateWithLifecycle()
    val accessibilityManager = LocalAccessibilityManager.current
    val resolvedToastTtlMs = resolveAccessibleTimeoutMs(
        baseTimeoutMs = QuickReplyToastPolicy.TOAST_TTL_MS,
        accessibilityManager = accessibilityManager,
        containsIcons = true,
        containsText = true,
        containsControls = true,
    )
    val resolvedUnfocusGraceMs = resolveAccessibleTimeoutMs(
        baseTimeoutMs = QuickReplyToastController.UNFOCUS_GRACE_MS,
        accessibilityManager = accessibilityManager,
        containsIcons = true,
        containsText = true,
        containsControls = true,
    )
    val currentNowMsProvider by rememberUpdatedState(nowMsProvider)
    LaunchedEffect(items, resolvedToastTtlMs, resolvedUnfocusGraceMs) {
        controller.setTimeouts(
            toastTtlMs = resolvedToastTtlMs,
            unfocusGraceMs = resolvedUnfocusGraceMs,
        )
        if (resolvedToastTtlMs == Long.MAX_VALUE) return@LaunchedEffect
        val nextExpiry = controller.nextExpiryMs() ?: return@LaunchedEffect
        if (nextExpiry == Long.MAX_VALUE) return@LaunchedEffect
        delay((nextExpiry - currentNowMsProvider()).coerceAtLeast(0L))
        val _ = controller.pruneExpired(currentNowMsProvider())
    }
    if (items.isEmpty()) return
    val densityTokens = LocalLinkpointLook.current.densityTokens
    val layoutDirection = LocalLayoutDirection.current
    val screenPadding = densityTokens.screenContentPadding
    val outerPadding = PaddingValues(
        start = if (applyHorizontalPadding) screenPadding.calculateStartPadding(layoutDirection) else 0.dp,
        top = if (applyTopInsetPadding) screenPadding.calculateTopPadding() else 0.dp,
        end = if (applyHorizontalPadding) screenPadding.calculateEndPadding(layoutDirection) else 0.dp,
        bottom = if (applyTopInsetPadding) screenPadding.calculateBottomPadding() else 0.dp,
    )
    Column(
        modifier = modifier
            .then(
                if (applyTopInsetPadding) {
                    Modifier
                        .safeAreaChromePadding()
                        .imePadding()
                } else {
                    Modifier
                },
            )
            .widthIn(max = 460.dp)
            .fillMaxWidth()
            .then(
                if (applyTopInsetPadding) {
                    Modifier.verticalScroll(rememberScrollState())
                } else {
                    Modifier
                },
            )
            .then(
                if (applyHorizontalPadding || applyTopInsetPadding) {
                    Modifier.padding(outerPadding)
                } else {
                    Modifier
                },
            ),
        verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
    ) {
        items.forEach { item ->
            key(item.coalesceKey) {
                val draftKey = item.draftKey()
                if (draftStore != null && draftKey != null) {
                    val hasExternalDraftSync by controller.hasExternalDraftSync.collectAsStateWithLifecycle()
                    if (!hasExternalDraftSync) {
                        QuickReplyToastDraftSync(
                            draftKey = draftKey,
                            draftStore = draftStore,
                            controller = controller,
                        )
                    }
                }
                val unavailableReason = sendUnavailableReason(item)
                QuickReplyToastCard(
                    item = item,
                    unavailableReason = unavailableReason,
                    onDraftChange = { controller.setDraft(item.coalesceKey, it) },
                    onFocusChange = { focused ->
                        controller.setReplyFocused(
                            coalesceKey = item.coalesceKey,
                            focused = focused,
                            nowMs = currentNowMsProvider(),
                            unfocusGraceMs = resolvedUnfocusGraceMs,
                        )
                    },
                    onSend = { latestDraft ->
                        controller.setSendError(item.coalesceKey, null)
                        when (val result = onSend(item, latestDraft.trim())) {
                            QuickReplySendResult.Sent -> {
                                controller.clearDraft(item.coalesceKey)
                                val _ = controller.dismiss(item.coalesceKey)
                            }

                            is QuickReplySendFailure -> {
                                controller.setSendError(item.coalesceKey, result)
                            }

                            QuickReplySendResult.EmptyMessage -> Unit
                        }
                    },
                    onOpen = { onOpen(item) },
                    onDismiss = {
                        val _ = controller.dismiss(item.coalesceKey)
                    },
                )
            }
        }
    }
}

@Composable
private fun QuickReplyToastCard(
    item: QuickReplyToastItem,
    unavailableReason: QuickReplySendFailure?,
    onDraftChange: (String) -> Unit,
    onFocusChange: (Boolean) -> Unit,
    onSend: (String) -> Unit,
    onOpen: () -> Unit,
    onDismiss: () -> Unit,
) {
    val densityTokens = LocalLinkpointLook.current.densityTokens
    val moreMessagesLabel = if (item.messageCount > 1) {
        pluralStringResource(UiComponentsR.plurals.quick_reply_new_messages, item.messageCount, item.messageCount)
    } else {
        null
    }
    val announcement = quickReplyAnnouncement(
        title = item.title,
        text = item.latestText,
        messageCount = item.messageCount,
        moreMessagesLabel = moreMessagesLabel,
    )
    var fieldValue by remember(item.coalesceKey) {
        mutableStateOf(
            TextFieldValue(
                text = item.draft,
                selection = TextRange(item.draft.length),
            ),
        )
    }
    val syncState = remember(item.coalesceKey) {
        ExternalTextSyncState(lastObservedExternalText = item.draft)
    }
    var replyExpanded by remember(item.coalesceKey) {
        mutableStateOf(item.draft.isNotBlank() || item.sendError != null)
    }
    if (syncState.reconcileExternalText(externalText = item.draft, currentLocalText = fieldValue.text)) {
        fieldValue = TextFieldValue(
            text = item.draft,
            selection = TextRange(item.draft.length),
        )
        if (item.draft.isNotBlank()) {
            replyExpanded = true
        }
    }
    val effectiveError = unavailableReason ?: item.sendError
    val sendEnabled = canSendQuickReply(fieldValue.text, sendAvailable = unavailableReason == null)
    val channelIcon = quickReplyChannelIcon(item.kind)
    val channelBadge = quickReplyChannelBadgeLabel(item.kind)
    val channelTint = quickReplyChannelTint(item.kind)

    val swipeState = rememberToastSwipeDismissState(key = item.coalesceKey)
    var cardHasFocus by remember(item.coalesceKey) { mutableStateOf(false) }
    var wasFocused by remember(item.coalesceKey) { mutableStateOf(false) }
    val currentOnFocusChange by rememberUpdatedState(onFocusChange)
    val replyFocusRequester = remember(item.coalesceKey) { FocusRequester() }
    val openLabel = stringResource(UiComponentsR.string.quick_reply_open)
    val openEntityLabel = AccessibleControlsDefaults.formatEntityActionLabel(
        action = openLabel,
        entity = item.title,
    )
    val performUiAudio = LocalUiAudioFeedback.current
    val replyHintLabel = stringResource(UiComponentsR.string.quick_reply_hint)
    val replyFieldEntityLabel = AccessibleControlsDefaults.formatEntityActionLabel(
        action = replyHintLabel,
        entity = item.title,
    )
    val dismissLabel = stringResource(UiComponentsR.string.quick_reply_dismiss)
    val sendLabel = stringResource(UiComponentsR.string.quick_reply_send)

    LaunchedEffect(item.sendError) {
        if (item.sendError != null) {
            replyExpanded = true
        }
    }

    val effectiveFocused = replyExpanded || cardHasFocus
    LaunchedEffect(effectiveFocused) {
        if (effectiveFocused != wasFocused) {
            wasFocused = effectiveFocused
            currentOnFocusChange(effectiveFocused)
        }
    }

    LaunchedEffect(replyExpanded) {
        if (replyExpanded) {
            val _ = runCatching { replyFocusRequester.requestFocus() }
        }
    }

    DisposableEffect(item.coalesceKey) {
        onDispose {
            if (wasFocused) {
                currentOnFocusChange(false)
            }
        }
    }

    ThemedSurface(
        role = ThemedSurfaceRole.VIEWPORT_OVERLAY,
        modifier = Modifier
            .fillMaxWidth()
            .onFocusChanged { focusState ->
                cardHasFocus = focusState.hasFocus
            }
            .onPreviewKeyEvent { keyEvent ->
                if (keyEvent.type == KeyEventType.KeyDown && keyEvent.key == Key.Escape) {
                    performUiAudio(UiInteractionSound.DRAWER_CLOSE)
                    onDismiss()
                    true
                } else {
                    false
                }
            }
            .toastSwipeDismissVisuals(swipeState)
            .testTag("quick_reply_toast_${item.conversationKey}"),
    ) {
        Column(
            modifier = Modifier.padding(
                start = densityTokens.cardPadding,
                end = densityTokens.listSpacing,
                top = densityTokens.listSpacing,
                bottom = densityTokens.cardPadding,
            ),
            verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing / 2),
        ) {
            // Scope horizontal swipe-to-dismiss to the header/preview region above the composer
            // so horizontal dragging inside ThemedTextField text selection never dismisses the card.
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .toastSwipeDismissGesture(
                        state = swipeState,
                        onDismiss = onDismiss,
                    )
                    .testTag("quick_reply_swipe_area_${item.conversationKey}"),
                verticalAlignment = Alignment.Top,
                horizontalArrangement = Arrangement.spacedBy(densityTokens.compactSpacing),
            ) {
                val openInteractionSource = remember(item.conversationKey) { MutableInteractionSource() }
                val openShape = LocalLinkpointLook.current.tileShape
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .linkpointFocusRingIndicator(openInteractionSource, shape = openShape)
                        .themedInteractiveState(
                            interactionSource = openInteractionSource,
                            shape = openShape,
                        )
                        .audioClickable(
                            interactionSource = openInteractionSource,
                            indication = LocalIndication.current,
                            role = Role.Button,
                            onClickLabel = openEntityLabel,
                            onClick = onOpen,
                        )
                        .testTag("quick_reply_open_${item.conversationKey}"),
                    verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing / 2),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(densityTokens.compactSpacing),
                    ) {
                        Icon(
                            imageVector = channelIcon,
                            contentDescription = null,
                            tint = channelTint,
                            modifier = Modifier
                                .size(20.dp)
                                .semantics(mergeDescendants = true) {}
                                .testTag("quick_reply_channel_icon_${item.conversationKey}"),
                        )
                        Text(
                            text = item.title,
                            style = MaterialTheme.typography.titleSmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        ThemedSurface(
                            role = ThemedSurfaceRole.BADGE,
                            modifier = Modifier
                                .semantics(mergeDescendants = true) {}
                                .testTag("quick_reply_channel_badge_${item.conversationKey}"),
                        ) {
                            Text(
                                text = channelBadge,
                                style = MaterialTheme.typography.labelSmall,
                                color = channelTint,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(
                                    horizontal = densityTokens.hudChipHorizontalPadding,
                                    vertical = 2.dp,
                                ),
                            )
                        }
                        if (moreMessagesLabel != null) {
                            Text(
                                text = moreMessagesLabel,
                                style = MaterialTheme.typography.labelSmall,
                                modifier = Modifier.padding(horizontal = densityTokens.listSpacing / 2),
                            )
                        }
                    }
                    Text(
                        text = item.latestText,
                        style = MaterialTheme.typography.bodyMedium,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .padding(end = densityTokens.listSpacing)
                            .semantics {
                                liveRegion = LiveRegionMode.Polite
                                contentDescription = announcement
                            },
                    )
                }
                ThemedEntityIconButton(
                    icon = if (replyExpanded) LinkpointIcons.Nav.ExpandLess else LinkpointIcons.Comms.Chat,
                    actionLabel = replyHintLabel,
                    entityName = item.title,
                    onClick = { replyExpanded = !replyExpanded },
                    tint = MaterialTheme.colorScheme.primary,
                    iconSize = 24.dp,
                    modifier = Modifier.testTag("quick_reply_toggle_${item.conversationKey}"),
                )
                ThemedEntityIconButton(
                    icon = LinkpointIcons.Action.Close,
                    actionLabel = dismissLabel,
                    entityName = item.title,
                    onClick = onDismiss,
                    iconSize = 24.dp,
                    modifier = Modifier.testTag("quick_reply_dismiss_${item.conversationKey}"),
                )
            }
            if (effectiveError != null) {
                Text(
                    text = quickReplyErrorText(effectiveError),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier
                        .padding(end = densityTokens.listSpacing)
                        .semantics {
                            liveRegion = LiveRegionMode.Polite
                        }
                        .testTag("quick_reply_error_${item.conversationKey}"),
                )
            }
            if (replyExpanded) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = densityTokens.listSpacing / 2, end = densityTokens.listSpacing),
                    verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
                ) {
                    ThemedTextField(
                        value = fieldValue,
                        onValueChange = { incoming ->
                            val previousText = fieldValue.text
                            fieldValue = incoming
                            if (incoming.text != previousText) {
                                syncState.recordDispatch(incoming.text)
                                onDraftChange(incoming.text)
                            }
                        },
                        placeholder = { Text(replyHintLabel) },
                        accessibilityLabel = replyFieldEntityLabel,
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                        keyboardActions = KeyboardActions(
                            onSend = { if (sendEnabled) onSend(fieldValue.text) },
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .focusRequester(replyFocusRequester)
                            .testTag("quick_reply_field_${item.conversationKey}"),
                    )
                    ThemedFlowActionRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalSpacing = densityTokens.listSpacing,
                        verticalSpacing = densityTokens.compactSpacing,
                        horizontalArrangement = Arrangement.spacedBy(densityTokens.listSpacing, Alignment.End),
                        itemVerticalAlignment = Alignment.CenterVertically,
                    ) {
                        ThemedEntityActionButton(
                            actionLabel = openLabel,
                            entityName = item.title,
                            onClick = onOpen,
                            style = EntityActionButtonStyle.OUTLINED,
                            modifier = Modifier.testTag("quick_reply_open_action_${item.conversationKey}"),
                        )
                        ThemedEntityActionButton(
                            actionLabel = sendLabel,
                            entityName = item.title,
                            onClick = { onSend(fieldValue.text) },
                            style = EntityActionButtonStyle.FILLED,
                            enabled = sendEnabled,
                            modifier = Modifier.testTag("quick_reply_send_${item.conversationKey}"),
                        )
                    }
                }
            }
        }
    }
}
