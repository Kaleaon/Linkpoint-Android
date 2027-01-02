package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.HudOverlayLayoutSettings
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LocalLinkpointPackGeometry
import app.linkpoint.viewer.ui.components.ThemedDropdownMenu
import app.linkpoint.viewer.ui.components.ThemedDropdownMenuItem
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.viewer.ui.components.themedAudioCombinedClickable
import app.linkpoint.viewer.voice.ChatVoiceDictationController
import app.linkpoint.viewer.voice.DictationState
import java.util.Locale
import app.linkpoint.feature.social.R as FeatureSocialR

@Composable
fun WorldChatDictationStatusBanner(
    listeningState: DictationState.Listening,
    modifier: Modifier = Modifier,
    hudScale: Float = HudOverlayLayoutSettings.DEFAULT_CLUSTER_SCALE,
) {
    val cs = MaterialTheme.colorScheme
    val scaleTokens = computeSecondaryHudOverlayScaleTokens(
        scale = hudScale,
        baseIconSize = 14.dp,
        minMetadataDp = LocalLinkpointPackGeometry.current.minMetadataDp,
    )
    val micIconSize = scaleTokens.iconSize.coerceIn(12.dp, 20.dp)
    val listeningLabel = if (listeningState.voiceMicTemporarilyMuted) {
        stringResource(FeatureSocialR.string.world_world_chat_bar_dictate_listening_voice_muted)
    } else {
        stringResource(FeatureSocialR.string.world_world_chat_bar_dictate_listening)
    }
    ThemedSurface(
        role = ThemedSurfaceRole.VIEWPORT_OVERLAY,
        shape = LocalLinkpointLook.current.tileShape,
        containerColor = cs.primaryContainer,
        contentColor = cs.onPrimaryContainer,
        modifier = modifier
            .fillMaxWidth()
            .testTag("world_chat_dictate_status")
            .linkpointPoliteStatus(listeningLabel),
    ) {
        Row(
            modifier = Modifier.padding(
                horizontal = LocalLinkpointDensity.current.listSpacing,
                vertical = LocalLinkpointDensity.current.microSpacing,
            ),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
        ) {
            Icon(
                imageVector = LinkpointIcons.Media.VoiceMic,
                contentDescription = null,
                modifier = Modifier
                    .size(micIconSize)
                    .testTag("world_chat_dictate_status_icon"),
            )
            Text(
                text = listeningLabel,
                style = scaleTokens.scaleTextStyle(MaterialTheme.typography.labelSmall),
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
fun rememberWorldChatDictationController(host: ViewerHost): ChatVoiceDictationController {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val controller = remember(
        context,
        host.session.voice,
        host.spokenReadout,
        host.audioFocusCoordinator,
        host.systemAudioPolicyGate,
    ) {
        ChatVoiceDictationController(
            context = context,
            voiceController = host.session.voice,
            onListeningStateChanged = host::onDictationStateChanged,
            audioFocusCoordinator = host.audioFocusCoordinator,
            systemAudioPolicyGate = host.systemAudioPolicyGate,
        )
    }
    DisposableEffect(lifecycleOwner, controller) {
        lifecycleOwner.lifecycle.addObserver(controller)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(controller)
            controller.release()
        }
    }
    return controller
}

@Composable
fun WorldChatSendButton(
    targetSize: Dp,
    canSend: Boolean,
    contentColors: WorldChatBarContentColors,
    onSendClick: () -> Unit,
    hudScale: Float = HudOverlayLayoutSettings.DEFAULT_CLUSTER_SCALE,
) {
    val resolvedTargetSize = targetSize.coerceAtLeast(HUD_MIN_TOUCH_TARGET)
    val iconSize = computeSecondaryHudOverlayScaleTokens(
        scale = hudScale,
        baseIconSize = 20.dp,
    ).iconSize
    ThemedIconButton(
        onClick = onSendClick,
        enabled = canSend,
        minSize = resolvedTargetSize,
        modifier = Modifier
            .defaultMinSize(minWidth = resolvedTargetSize, minHeight = resolvedTargetSize)
            .testTag("world_chat_send"),
    ) {
        Icon(
            imageVector = LinkpointIcons.Comms.Send,
            contentDescription = stringResource(FeatureSocialR.string.social_world_chat_send_local_cd),
            tint = if (canSend) contentColors.activeIcon else contentColors.disabledSendIcon,
            modifier = Modifier.size(iconSize),
        )
    }
}

@Composable
fun WorldChatCompactOverflowAction(
    targetSize: Dp,
    isListening: Boolean,
    speechRecognitionAvailable: Boolean,
    emojiPickerOpen: Boolean,
    replyTranslateEnabled: Boolean,
    roleplayStripExpanded: Boolean,
    roleplayOocActive: Boolean,
    dictateStateLabel: String,
    dictateActionLabel: String,
    emojiActionLabel: String,
    translateActionLabel: String,
    showHistoryRecallTrigger: Boolean,
    contentColors: WorldChatBarContentColors,
    onRecallPrevious: () -> Unit,
    onEmojiToggleClick: () -> Unit,
    onDictateClick: () -> Unit,
    onTranslateToggleClick: () -> Unit,
    onRoleplayToggleClick: () -> Unit,
    onOverflowOpenHaptic: () -> Unit,
    hudScale: Float = HudOverlayLayoutSettings.DEFAULT_CLUSTER_SCALE,
) {
    val resolvedTargetSize = targetSize.coerceAtLeast(HUD_MIN_TOUCH_TARGET)
    val iconSize = computeSecondaryHudOverlayScaleTokens(
        scale = hudScale,
        baseIconSize = 20.dp,
    ).iconSize
    val historyPrevLabel = stringResource(ViewerResourceBridge.stringResByName("social_chat_history_prev_cd", "Previous sent message"))
    val roleplayToggleLabel = stringResource(ViewerResourceBridge.stringResByName("roleplay_strip_toggle_cd", "Toggle roleplay tools"))
    var compactOverflowExpanded by remember { mutableStateOf(false) }

    Box {
        ThemedIconButton(
            onClick = {
                onOverflowOpenHaptic()
                compactOverflowExpanded = true
            },
            minSize = resolvedTargetSize,
            modifier = Modifier
                .defaultMinSize(minWidth = resolvedTargetSize, minHeight = resolvedTargetSize)
                .testTag("world_chat_overflow_toggle"),
        ) {
            Icon(
                imageVector = LinkpointIcons.Action.MoreVertical,
                contentDescription = stringResource(ViewerResourceBridge.stringResByName("inventory_preview_more_actions", "More actions")),
                tint = when {
                    isListening -> contentColors.listeningIcon
                    replyTranslateEnabled -> contentColors.activeIcon
                    else -> contentColors.inactiveIcon
                },
                modifier = Modifier.size(iconSize),
            )
        }
        ThemedDropdownMenu(
            expanded = compactOverflowExpanded,
            onDismissRequest = { compactOverflowExpanded = false },
            modifier = Modifier.testTag("world_chat_overflow_menu"),
        ) {
            val contentCs = MaterialTheme.colorScheme
            if (showHistoryRecallTrigger) {
                ThemedDropdownMenuItem(
                    text = { Text(historyPrevLabel) },
                    leadingIcon = {
                        Icon(
                            imageVector = LinkpointIcons.Nav.ChevronUp,
                            contentDescription = null,
                            tint = contentCs.onSurfaceVariant,
                            modifier = Modifier.size(iconSize),
                        )
                    },
                    onClick = {
                        compactOverflowExpanded = false
                        onRecallPrevious()
                    },
                    modifier = Modifier
                        .defaultMinSize(minHeight = resolvedTargetSize)
                        .testTag("world_chat_history_recall"),
                )
            }
            ThemedDropdownMenuItem(
                text = { Text(emojiActionLabel) },
                leadingIcon = {
                    Icon(
                        imageVector = LinkpointIcons.Comms.EmojiGesture,
                        contentDescription = null,
                        tint = if (emojiPickerOpen) contentCs.primary else contentCs.onSurfaceVariant,
                        modifier = Modifier.size(iconSize),
                    )
                },
                selected = emojiPickerOpen,
                onClick = {
                    compactOverflowExpanded = false
                    onEmojiToggleClick()
                },
                modifier = Modifier
                    .defaultMinSize(minHeight = resolvedTargetSize)
                    .testTag("world_chat_emoji_toggle"),
            )
            if (speechRecognitionAvailable) {
                ThemedDropdownMenuItem(
                    text = { Text(dictateActionLabel) },
                    leadingIcon = {
                        Icon(
                            imageVector = if (isListening) LinkpointIcons.Media.Stop else LinkpointIcons.Media.VoiceMic,
                            contentDescription = null,
                            tint = if (isListening) contentCs.error else contentCs.onSurfaceVariant,
                            modifier = Modifier.size(iconSize),
                        )
                    },
                    onClick = {
                        compactOverflowExpanded = false
                        onDictateClick()
                    },
                    // ui-audio-quiet: voice dictation trigger avoids polluting microphone capture
                    playInteractionSound = false,
                    modifier = Modifier
                        .defaultMinSize(minHeight = resolvedTargetSize)
                        .semantics { stateDescription = dictateStateLabel }
                        .testTag("world_chat_dictate"),
                )
            }
            ThemedDropdownMenuItem(
                text = { Text(translateActionLabel) },
                leadingIcon = {
                    Icon(
                        imageVector = LinkpointIcons.System.Locale,
                        contentDescription = null,
                        tint = if (replyTranslateEnabled) contentCs.primary else contentCs.onSurfaceVariant,
                        modifier = Modifier.size(iconSize),
                    )
                },
                selected = replyTranslateEnabled,
                onClick = {
                    compactOverflowExpanded = false
                    onTranslateToggleClick()
                },
                modifier = Modifier
                    .defaultMinSize(minHeight = resolvedTargetSize)
                    .testTag("world_chat_translate_toggle"),
            )
            ThemedDropdownMenuItem(
                text = { Text(roleplayToggleLabel) },
                leadingIcon = {
                    Icon(
                        imageVector = LinkpointIcons.System.EffectsSparkle,
                        contentDescription = null,
                        tint = if (roleplayStripExpanded || roleplayOocActive) contentCs.primary else contentCs.onSurfaceVariant,
                        modifier = Modifier.size(iconSize),
                    )
                },
                selected = roleplayStripExpanded,
                onClick = {
                    compactOverflowExpanded = false
                    onRoleplayToggleClick()
                },
                modifier = Modifier
                    .defaultMinSize(minHeight = resolvedTargetSize)
                    .testTag("world_chat_roleplay_toggle"),
            )
        }
    }
}

@Composable
fun WorldChatTrailingActions(
    compactLayout: Boolean,
    targetSize: Dp = HUD_MIN_TOUCH_TARGET,
    text: String,
    canSend: Boolean,
    isListening: Boolean,
    speechRecognitionAvailable: Boolean,
    emojiPickerOpen: Boolean,
    replyTranslateEnabled: Boolean,
    roleplayStripExpanded: Boolean,
    roleplayOocActive: Boolean,
    dictateStateLabel: String,
    dictateActionLabel: String,
    emojiActionLabel: String,
    translateActionLabel: String,
    showHistoryRecallTrigger: Boolean,
    contentColors: WorldChatBarContentColors,
    onRecallPrevious: () -> Unit,
    onEmojiToggleClick: () -> Unit,
    onDictateClick: () -> Unit,
    onDictateLongClick: (() -> Unit)? = null,
    onTranslateToggleClick: () -> Unit,
    onRoleplayToggleClick: () -> Unit,
    onSendClick: () -> Unit,
    onOverflowOpenHaptic: () -> Unit,
    hudScale: Float = HudOverlayLayoutSettings.DEFAULT_CLUSTER_SCALE,
) {
    val look = LocalLinkpointLook.current
    val resolvedTargetSize = targetSize.coerceAtLeast(HUD_MIN_TOUCH_TARGET)
    val scaleTokens = computeSecondaryHudOverlayScaleTokens(
        scale = hudScale,
        baseIconSize = 20.dp,
    )
    val iconSize = scaleTokens.iconSize
    val historyPrevLabel = stringResource(ViewerResourceBridge.stringResByName("social_chat_history_prev_cd", "Previous sent message"))
    val roleplayToggleLabel = stringResource(ViewerResourceBridge.stringResByName("roleplay_strip_toggle_cd", "Toggle roleplay tools"))

    if (compactLayout) {
        // Single-row compact phones (< 420dp): keep primary row at 3 scaled buttons (history,
        // content-sized stacked range+channel, and a single trailing send/overflow slot) so the
        // text field retains >= 160dp (and >= 180dp at default 1.0x scale on 360dp phones).
        if (text.isNotBlank() && !isListening) {
            WorldChatSendButton(
                targetSize = resolvedTargetSize,
                hudScale = scaleTokens.clampedScale,
                canSend = canSend,
                contentColors = contentColors,
                onSendClick = onSendClick,
            )
        } else {
            WorldChatCompactOverflowAction(
                targetSize = resolvedTargetSize,
                hudScale = scaleTokens.clampedScale,
                isListening = isListening,
                speechRecognitionAvailable = speechRecognitionAvailable,
                emojiPickerOpen = emojiPickerOpen,
                replyTranslateEnabled = replyTranslateEnabled,
                roleplayStripExpanded = roleplayStripExpanded,
                roleplayOocActive = roleplayOocActive,
                dictateStateLabel = dictateStateLabel,
                dictateActionLabel = dictateActionLabel,
                emojiActionLabel = emojiActionLabel,
                translateActionLabel = translateActionLabel,
                showHistoryRecallTrigger = showHistoryRecallTrigger,
                contentColors = contentColors,
                onRecallPrevious = onRecallPrevious,
                onEmojiToggleClick = onEmojiToggleClick,
                onDictateClick = onDictateClick,
                onTranslateToggleClick = onTranslateToggleClick,
                onRoleplayToggleClick = onRoleplayToggleClick,
                onOverflowOpenHaptic = onOverflowOpenHaptic,
            )
        }
    } else {
        if (showHistoryRecallTrigger) {
            ThemedIconButton(
                onClick = onRecallPrevious,
                minSize = resolvedTargetSize,
                modifier = Modifier
                    .defaultMinSize(minWidth = resolvedTargetSize, minHeight = resolvedTargetSize)
                    .testTag("world_chat_history_recall"),
            ) {
                Icon(
                    imageVector = LinkpointIcons.Nav.ChevronUp,
                    contentDescription = historyPrevLabel,
                    tint = contentColors.inactiveIcon,
                    modifier = Modifier.size(iconSize),
                )
            }
        }

        // Emoji picker toggle
        ThemedIconButton(
            onClick = onEmojiToggleClick,
            checked = emojiPickerOpen,
            minSize = resolvedTargetSize,
            modifier = Modifier
                .defaultMinSize(minWidth = resolvedTargetSize, minHeight = resolvedTargetSize)
                .testTag("world_chat_emoji_toggle"),
        ) {
            Icon(
                imageVector = LinkpointIcons.Comms.EmojiGesture,
                contentDescription = emojiActionLabel,
                tint = if (emojiPickerOpen) contentColors.activeIcon else contentColors.inactiveIcon,
                modifier = Modifier.size(iconSize),
            )
        }

        // Push-to-dictate microphone button (hidden when SpeechRecognizer is unavailable)
        if (speechRecognitionAvailable) {
            val dictateIcon: @Composable () -> Unit = {
                Icon(
                    imageVector = if (isListening) LinkpointIcons.Media.Stop else LinkpointIcons.Media.VoiceMic,
                    contentDescription = dictateActionLabel,
                    tint = if (isListening) contentColors.listeningIcon else contentColors.inactiveIcon,
                    modifier = Modifier.size(iconSize),
                )
            }
            if (onDictateLongClick != null) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .defaultMinSize(minWidth = resolvedTargetSize, minHeight = resolvedTargetSize)
                        .minimumInteractiveComponentSize()
                        .clip(look.buttonShape)
                        .themedAudioCombinedClickable(
                            role = Role.Button,
                            onClickLabel = dictateActionLabel,
                            onLongClickLabel = stringResource(ViewerResourceBridge.stringResByName("world_command_palette_voice_cd", "Voice command")),
                            // ui-audio-quiet: voice dictation trigger avoids polluting microphone capture
                            sound = null,
                            longClickSound = null,
                            onClick = onDictateClick,
                            onLongClick = onDictateLongClick,
                        )
                        .semantics { stateDescription = dictateStateLabel }
                        .testTag("world_chat_dictate"),
                ) {
                    dictateIcon()
                }
            } else {
                ThemedIconButton(
                    onClick = onDictateClick,
                    // ui-audio-quiet: voice dictation trigger avoids polluting microphone capture
                    playInteractionSound = false,
                    minSize = resolvedTargetSize,
                    modifier = Modifier
                        .defaultMinSize(minWidth = resolvedTargetSize, minHeight = resolvedTargetSize)
                        .semantics { stateDescription = dictateStateLabel }
                        .testTag("world_chat_dictate"),
                ) {
                    dictateIcon()
                }
            }
        }

        // Outgoing reply translation toggle
        ThemedIconButton(
            onClick = onTranslateToggleClick,
            checked = replyTranslateEnabled,
            minSize = resolvedTargetSize,
            modifier = Modifier
                .defaultMinSize(minWidth = resolvedTargetSize, minHeight = resolvedTargetSize)
                .testTag("world_chat_translate_toggle"),
        ) {
            Icon(
                imageVector = LinkpointIcons.System.Locale,
                contentDescription = translateActionLabel,
                tint = if (replyTranslateEnabled) contentColors.activeIcon else contentColors.inactiveIcon,
                modifier = Modifier.size(iconSize),
            )
        }

        // Roleplay strip toggle (collapsed by default)
        ThemedIconButton(
            onClick = onRoleplayToggleClick,
            checked = roleplayStripExpanded,
            minSize = resolvedTargetSize,
            modifier = Modifier
                .defaultMinSize(minWidth = resolvedTargetSize, minHeight = resolvedTargetSize)
                .testTag("world_chat_roleplay_toggle"),
        ) {
            Icon(
                imageVector = LinkpointIcons.System.EffectsSparkle,
                contentDescription = roleplayToggleLabel,
                tint = if (roleplayStripExpanded || roleplayOocActive) contentColors.activeIcon else contentColors.inactiveIcon,
                modifier = Modifier.size(iconSize),
            )
        }

        // Send button
        WorldChatSendButton(
            targetSize = resolvedTargetSize,
            hudScale = scaleTokens.clampedScale,
            canSend = canSend,
            contentColors = contentColors,
            onSendClick = onSendClick,
        )
    }
}
