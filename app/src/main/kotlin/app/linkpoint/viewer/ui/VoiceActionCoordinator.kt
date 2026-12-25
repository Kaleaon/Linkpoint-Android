package app.linkpoint.viewer.ui

import android.content.ClipData
import android.content.Context
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ClosedCaption
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.chat.SupportedTranslationLanguages
import app.linkpoint.core.voice.VoiceActionResult
import app.linkpoint.core.voice.VoiceFailure
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.HudOverlayLayoutSettings
import app.linkpoint.viewer.data.SafDocumentWriter
import app.linkpoint.viewer.locale.AppLocaleController
import app.linkpoint.viewer.theme.ContainerTone
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.hudOverlayBorderColor
import app.linkpoint.viewer.theme.hudOverlaySurface
import app.linkpoint.viewer.theme.hudRecessedOverlayColors
import app.linkpoint.viewer.theme.subtleContainerTint
import app.linkpoint.viewer.ui.components.AdaptiveContentActionRow
import app.linkpoint.viewer.ui.components.AsyncActionFeedback
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedHudChip
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import app.linkpoint.viewer.ui.components.UiInteractionSound
import app.linkpoint.viewer.ui.components.linkpointAssertiveAlert
import app.linkpoint.viewer.ui.components.linkpointDpadCapture
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.viewer.ui.components.rememberThemedControlStateTokens
import app.linkpoint.viewer.ui.components.rememberUiAudioPerformer
import app.linkpoint.viewer.voice.VoiceCaptionDisplayMode
import app.linkpoint.viewer.voice.VoiceCaptionError
import app.linkpoint.viewer.voice.VoiceCaptionLayoutMode
import app.linkpoint.viewer.voice.VoiceCaptionModelDownloadPrompt
import app.linkpoint.viewer.voice.VoiceCaptionSegment
import app.linkpoint.viewer.voice.VoiceCaptionState
import app.linkpoint.viewer.voice.setVoiceLiveCaptionsDisplayMode
import app.linkpoint.viewer.voice.setVoiceLiveCaptionsEnabled
import app.linkpoint.viewer.voice.setVoiceLiveCaptionsLayoutMode
import app.linkpoint.viewer.voice.setVoiceLiveCaptionsSpokenLanguageTag
import app.linkpoint.viewer.voice.setVoiceLiveCaptionsTranslationEnabled
import app.linkpoint.viewer.voice.setVoiceLiveCaptionsVerticalOffset
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Independent concurrency groups for network-backed voice actions so overlapping signaling
 * requests are blocked within a group while unrelated controls remain responsive.
 *
 * Local-only audio toggles (`setMicrophoneMuted`, `setPeerMuted`) intentionally bypass this
 * coordinator so they are never blocked by network signaling busy state.
 */
enum class VoiceActionGroup {
    CALL_SIGNALING,
    CHANNEL_SWITCH_OR_REJOIN,
    MODERATION,
}

/**
 * Snapshot of an action group's [AsyncActionFeedback] along with an optional [scopeKey]
 * (e.g. `"im:<uuid>"`, `"group:<uuid>"`, `"incoming"`) so surfaces sharing the
 * [VoiceActionGroup.CALL_SIGNALING] lock can render scoped banners without leaking errors
 * into unrelated chat threads.
 */
data class VoiceActionGroupState(
    val feedback: AsyncActionFeedback = AsyncActionFeedback.Idle,
    val scopeKey: String? = null,
    val lastFailure: VoiceFailure? = null,
) {
    val isBusy: Boolean get() = feedback is AsyncActionFeedback.Running

    fun feedbackForScope(expectedScopeKey: String?): AsyncActionFeedback = when {
        expectedScopeKey == null -> feedback
        scopeKey == expectedScopeKey -> feedback
        else -> AsyncActionFeedback.Idle
    }
}

/**
 * Shared coordinator for voice call signaling, channel switching / microphone rejoin, and
 * spatial voice moderation across [VoiceCockpitPill], [VoiceControlsSheet], [ChatVoiceBar],
 * [IncomingVoiceCallBanner], [ChatScreen], and [WorldScreen].
 */
class VoiceActionCoordinator {
    private val lock = Any()
    private val inFlightGroups = mutableSetOf<VoiceActionGroup>()

    private val states: Map<VoiceActionGroup, MutableStateFlow<VoiceActionGroupState>> =
        VoiceActionGroup.entries.associateWith { MutableStateFlow(VoiceActionGroupState()) }

    val callState: StateFlow<VoiceActionGroupState> =
        states.getValue(VoiceActionGroup.CALL_SIGNALING).asStateFlow()

    val channelState: StateFlow<VoiceActionGroupState> =
        states.getValue(VoiceActionGroup.CHANNEL_SWITCH_OR_REJOIN).asStateFlow()

    val moderationState: StateFlow<VoiceActionGroupState> =
        states.getValue(VoiceActionGroup.MODERATION).asStateFlow()

    fun stateFor(group: VoiceActionGroup): StateFlow<VoiceActionGroupState> = states.getValue(group).asStateFlow()

    fun isBusy(group: VoiceActionGroup): Boolean = synchronized(lock) {
        group in inFlightGroups
    }

    /** Dismiss a non-running feedback banner for [group] (optionally restricted to [scopeKey]). */
    fun dismiss(group: VoiceActionGroup, scopeKey: String? = null) {
        val flow = states.getValue(group)
        synchronized(lock) {
            if (group in inFlightGroups) return
            val current = flow.value
            if (scopeKey == null || current.scopeKey == scopeKey) {
                flow.value = VoiceActionGroupState()
            }
        }
    }

    /**
     * Synchronously acquires the busy lock for [group] and launches [action] in [scope].
     *
     * Returns `null` without launching if an action in [group] is already in flight, ensuring
     * rapid repeated taps on the same frame issue at most one signaling request.
     */
    fun tryLaunch(
        scope: CoroutineScope,
        group: VoiceActionGroup,
        runningLabel: String? = null,
        scopeKey: String? = null,
        formatFailure: (VoiceFailure) -> String,
        action: suspend () -> VoiceActionResult,
    ): Job? {
        val flow = states.getValue(group)
        val acquired = synchronized(lock) {
            if (inFlightGroups.add(group)) {
                flow.value = VoiceActionGroupState(
                    feedback = AsyncActionFeedback.Running(runningLabel),
                    scopeKey = scopeKey,
                )
                true
            } else {
                false
            }
        }
        if (!acquired) return null
        return try {
            scope.launch {
                executeAcquired(
                    group = group,
                    scopeKey = scopeKey,
                    formatFailure = formatFailure,
                    action = action,
                )
            }
        } catch (t: Throwable) {
            release(group, resetToIdle = true)
            throw t
        }
    }

    /**
     * Suspending counterpart of [tryLaunch] for direct coroutine callers and tests.
     *
     * Returns `null` if [group] is already busy; otherwise returns the [VoiceActionResult].
     */
    suspend fun runAction(
        group: VoiceActionGroup,
        runningLabel: String? = null,
        scopeKey: String? = null,
        formatFailure: (VoiceFailure) -> String,
        action: suspend () -> VoiceActionResult,
    ): VoiceActionResult? {
        val flow = states.getValue(group)
        val acquired = synchronized(lock) {
            if (inFlightGroups.add(group)) {
                flow.value = VoiceActionGroupState(
                    feedback = AsyncActionFeedback.Running(runningLabel),
                    scopeKey = scopeKey,
                )
                true
            } else {
                false
            }
        }
        if (!acquired) return null
        return executeAcquired(
            group = group,
            scopeKey = scopeKey,
            formatFailure = formatFailure,
            action = action,
        )
    }

    private suspend fun executeAcquired(
        group: VoiceActionGroup,
        scopeKey: String?,
        formatFailure: (VoiceFailure) -> String,
        action: suspend () -> VoiceActionResult,
    ): VoiceActionResult {
        val flow = states.getValue(group)
        return try {
            val result = action()
            when (result) {
                is VoiceActionResult.Success -> {
                    flow.value = VoiceActionGroupState(
                        feedback = AsyncActionFeedback.Idle,
                        scopeKey = scopeKey,
                    )
                }

                is VoiceActionResult.Failure -> {
                    val message = formatFailure(result.reason)
                    flow.value = VoiceActionGroupState(
                        feedback = AsyncActionFeedback.Error(message),
                        scopeKey = scopeKey,
                        lastFailure = result.reason,
                    )
                }
            }
            result
        } catch (e: CancellationException) {
            flow.value = VoiceActionGroupState()
            throw e
        } catch (e: Exception) {
            val failure = VoiceFailure.SignalingError(detail = e.message?.takeIf { it.isNotBlank() })
            val message = formatFailure(failure)
            flow.value = VoiceActionGroupState(
                feedback = AsyncActionFeedback.Error(message),
                scopeKey = scopeKey,
                lastFailure = failure,
            )
            VoiceActionResult.Failure(failure)
        } finally {
            release(group, resetToIdle = false)
        }
    }

    private fun release(group: VoiceActionGroup, resetToIdle: Boolean) {
        synchronized(lock) {
            val _ = inFlightGroups.remove(group)
            if (resetToIdle) {
                states.getValue(group).value = VoiceActionGroupState()
            }
        }
    }
}

/**
 * Formats a typed [VoiceFailure] into a localized, actionable message stating what failed
 * and how the resident can recover, falling back to [fallbackMessage] when no more specific
 * cause applies.
 */
fun formatVoiceFailure(
    context: Context,
    failure: VoiceFailure,
    fallbackMessage: String,
    isCallAction: Boolean = false,
): String = when (failure) {
    is VoiceFailure.MissingCapability -> when (failure.capability) {
        "ChatSessionRequest" -> context.getString(R.string.voice_error_missing_call_capability)
        "SpatialVoiceModerationRequest" -> context.getString(R.string.voice_error_missing_moderation_capability)
        else -> context.getString(R.string.voice_error_missing_voice_capability)
    }

    is VoiceFailure.SignalingError -> {
        val code = failure.httpCode
        if (code != null) {
            context.getString(R.string.voice_error_signaling_http, code)
        } else {
            context.getString(R.string.voice_error_signaling_network)
        }
    }

    is VoiceFailure.NoActiveSession -> {
        if (isCallAction) {
            context.getString(R.string.voice_error_no_active_call)
        } else {
            context.getString(R.string.voice_error_no_active_session)
        }
    }

    is VoiceFailure.MissingVoiceEngine -> context.getString(R.string.voice_error_missing_engine)

    is VoiceFailure.ListenOnlyFallback -> context.getString(R.string.voice_error_listen_only_fallback)
}.ifBlank { fallbackMessage }

@Composable
internal fun VoiceLiveCaptionsMixerHostSection(
    host: ViewerHost,
    captionState: VoiceCaptionState,
    modifier: Modifier = Modifier,
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboard.current
    var captionFeedback by remember { mutableStateOf<String?>(null) }
    val copiedNotice = stringResource(R.string.social_voice_captions_copied)
    val savedNotice = stringResource(R.string.social_voice_captions_saved)
    val saveFailedNotice = stringResource(R.string.social_voice_captions_save_failed)
    val saveTranscriptLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("text/plain"),
    ) { uri ->
        if (uri != null) {
            val content = captionState.formatTranscript(locale = AppLocaleController.resolveEffectiveLocale(ctx))
            scope.launch {
                val saved = withContext(Dispatchers.IO) {
                    SafDocumentWriter.writeText(
                        context = ctx,
                        uri = uri,
                        content = content,
                    ).isSuccess
                }
                captionFeedback = if (saved) savedNotice else saveFailedNotice
            }
        }
    }

    VoiceLiveCaptionsMixerSection(
        state = captionState,
        feedbackMessage = captionFeedback,
        onToggleEnabled = {
            captionFeedback = null
            host.setVoiceLiveCaptionsEnabled(it)
        },
        onCopyTranscript = {
            val transcript = captionState.formatTranscript(locale = AppLocaleController.resolveEffectiveLocale(ctx))
            scope.launch {
                val _ = runCatching {
                    clipboard.setClipEntry(
                        ClipEntry(ClipData.newPlainText("voice_transcript", transcript)),
                    )
                }
                captionFeedback = copiedNotice
            }
        },
        onSaveTranscript = {
            val _ = saveTranscriptLauncher.safeLaunch("linkpoint-voice-transcript.txt") {
                captionFeedback = ctx.getString(R.string.picker_file_unavailable)
            }
        },
        onClearTranscript = {
            captionFeedback = null
            host.voiceLiveCaptions.clearTranscript()
        },
        onToggleTranslation = { host.setVoiceLiveCaptionsTranslationEnabled(it) },
        onSelectSpokenLanguage = { host.setVoiceLiveCaptionsSpokenLanguageTag(it) },
        onSelectDisplayMode = { host.setVoiceLiveCaptionsDisplayMode(it) },
        onSelectLayoutMode = { host.setVoiceLiveCaptionsLayoutMode(it) },
        onConfirmModelDownload = { host.voiceLiveCaptions.confirmPendingModelDownload() },
        onDismissModelDownload = { host.voiceLiveCaptions.dismissPendingModelDownload() },
        modifier = modifier,
    )
}

@Composable
internal fun VoiceLiveCaptionsMixerSection(
    state: VoiceCaptionState,
    feedbackMessage: String?,
    onToggleEnabled: (Boolean) -> Unit,
    onCopyTranscript: () -> Unit,
    onSaveTranscript: () -> Unit,
    onClearTranscript: () -> Unit,
    modifier: Modifier = Modifier,
    onToggleTranslation: (Boolean) -> Unit = {},
    onSelectSpokenLanguage: (String?) -> Unit = {},
    onSelectDisplayMode: (VoiceCaptionDisplayMode) -> Unit = {},
    onSelectLayoutMode: (VoiceCaptionLayoutMode) -> Unit = {},
    onConfirmModelDownload: () -> Unit = {},
    onDismissModelDownload: () -> Unit = {},
) {
    if (!state.supported) return
    val cs = MaterialTheme.colorScheme
    val densityTokens = LocalLinkpointLook.current.densityTokens
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
    ) {
        ThemedSwitchRow(
            title = stringResource(R.string.social_voice_captions_title),
            summary = stringResource(R.string.social_voice_captions_subtitle),
            checked = state.enabled,
            onCheckedChange = onToggleEnabled,
            modifier = Modifier.testTag("voice_live_captions_switch"),
        )
        if (state.enabled) {
            VoiceCaptionLayoutModeChips(
                layoutMode = state.layoutMode,
                onSelectLayoutMode = onSelectLayoutMode,
            )
            ThemedSwitchRow(
                title = stringResource(R.string.social_voice_captions_translate_title),
                summary = stringResource(R.string.social_voice_captions_translate_subtitle),
                checked = state.translationEnabled,
                onCheckedChange = onToggleTranslation,
                modifier = Modifier.testTag("voice_live_captions_translate_switch"),
            )
            Text(
                text = stringResource(R.string.social_voice_captions_spoken_language_label),
                style = MaterialTheme.typography.labelSmall,
                color = cs.onSurfaceVariant,
            )
            VoiceCaptionSpokenLanguageChips(
                selectedLanguageTag = state.spokenLanguageTag,
                onSelectLanguage = onSelectSpokenLanguage,
            )
            if (state.translationEnabled) {
                VoiceCaptionDisplayModeChips(
                    displayMode = state.displayMode,
                    onSelectDisplayMode = onSelectDisplayMode,
                )
            }
            val pendingDownload = state.pendingModelDownload
            if (pendingDownload != null) {
                VoiceCaptionModelDownloadBanner(
                    prompt = pendingDownload,
                    onConfirm = onConfirmModelDownload,
                    onDismiss = onDismissModelDownload,
                )
            }
        }
        if (state.hasTranscript) {
            ThemedFlowActionRow(
                horizontalSpacing = 8.dp,
                verticalSpacing = 8.dp,
                modifier = Modifier.fillMaxWidth(),
            ) {
                ThemedHudChip(
                    label = stringResource(R.string.social_voice_captions_copy_action),
                    icon = LinkpointIcons.Action.Copy,
                    onClick = onCopyTranscript,
                    modifier = Modifier.testTag("voice_mixer_captions_copy_button"),
                )
                ThemedHudChip(
                    label = stringResource(R.string.social_voice_captions_save_action),
                    icon = LinkpointIcons.Action.Save,
                    onClick = onSaveTranscript,
                    modifier = Modifier.testTag("voice_mixer_captions_save_button"),
                )
                ThemedHudChip(
                    label = stringResource(R.string.social_voice_captions_clear_action),
                    icon = Icons.Filled.DeleteSweep,
                    onClick = onClearTranscript,
                    modifier = Modifier.testTag("voice_mixer_captions_clear_button"),
                )
            }
        }
        if (!feedbackMessage.isNullOrBlank()) {
            Text(
                text = feedbackMessage,
                style = MaterialTheme.typography.labelSmall,
                color = cs.primary,
                modifier = Modifier
                    .linkpointPoliteStatus()
                    .testTag("voice_mixer_captions_feedback"),
            )
        }
    }
}

@Composable
private fun VoiceCaptionSpokenLanguageChips(
    selectedLanguageTag: String?,
    onSelectLanguage: (String?) -> Unit,
    modifier: Modifier = Modifier,
) {
    val selectedCode = SupportedTranslationLanguages.normalizeCode(selectedLanguageTag)
    ThemedFlowActionRow(
        horizontalSpacing = 6.dp,
        verticalSpacing = 6.dp,
        modifier = modifier
            .fillMaxWidth()
            .selectableGroup(),
    ) {
        ThemedChip(
            selected = selectedLanguageTag.isNullOrBlank(),
            onClick = { onSelectLanguage(null) },
            label = { Text(stringResource(R.string.social_voice_captions_spoken_language_auto)) },
            modifier = Modifier
                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                .testTag("voice_captions_spoken_lang_auto"),
        )
        for (code in SupportedTranslationLanguages.quickPickCodes) {
            val isSelected = selectedCode == code ||
                selectedLanguageTag?.equals(code, ignoreCase = true) == true
            ThemedChip(
                selected = isSelected,
                onClick = { onSelectLanguage(code) },
                label = { Text(SupportedTranslationLanguages.displayNameFor(code)) },
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag("voice_captions_spoken_lang_$code"),
            )
        }
    }
}

@Composable
private fun VoiceCaptionLayoutModeChips(
    layoutMode: VoiceCaptionLayoutMode,
    onSelectLayoutMode: (VoiceCaptionLayoutMode) -> Unit,
    modifier: Modifier = Modifier,
) {
    ThemedFlowActionRow(
        horizontalSpacing = 8.dp,
        verticalSpacing = 8.dp,
        modifier = modifier
            .fillMaxWidth()
            .selectableGroup(),
    ) {
        ThemedChip(
            selected = layoutMode == VoiceCaptionLayoutMode.SPATIAL_AND_EDGE,
            onClick = { onSelectLayoutMode(VoiceCaptionLayoutMode.SPATIAL_AND_EDGE) },
            label = { Text(stringResource(R.string.social_voice_captions_layout_spatial)) },
            modifier = Modifier
                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                .testTag("voice_captions_layout_spatial"),
        )
        ThemedChip(
            selected = layoutMode == VoiceCaptionLayoutMode.BOTH,
            onClick = { onSelectLayoutMode(VoiceCaptionLayoutMode.BOTH) },
            label = { Text(stringResource(R.string.social_voice_captions_layout_both)) },
            modifier = Modifier
                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                .testTag("voice_captions_layout_both"),
        )
        ThemedChip(
            selected = layoutMode == VoiceCaptionLayoutMode.BAR_ONLY,
            onClick = { onSelectLayoutMode(VoiceCaptionLayoutMode.BAR_ONLY) },
            label = { Text(stringResource(R.string.social_voice_captions_layout_bar)) },
            modifier = Modifier
                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                .testTag("voice_captions_layout_bar"),
        )
    }
}

@Composable
private fun VoiceCaptionDisplayModeChips(
    displayMode: VoiceCaptionDisplayMode,
    onSelectDisplayMode: (VoiceCaptionDisplayMode) -> Unit,
    modifier: Modifier = Modifier,
) {
    ThemedFlowActionRow(
        horizontalSpacing = 8.dp,
        verticalSpacing = 8.dp,
        modifier = modifier
            .fillMaxWidth()
            .selectableGroup(),
    ) {
        ThemedChip(
            selected = displayMode == VoiceCaptionDisplayMode.BILINGUAL,
            onClick = { onSelectDisplayMode(VoiceCaptionDisplayMode.BILINGUAL) },
            label = { Text(stringResource(R.string.social_voice_captions_display_bilingual)) },
            modifier = Modifier
                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                .testTag("voice_captions_display_bilingual"),
        )
        ThemedChip(
            selected = displayMode == VoiceCaptionDisplayMode.TRANSLATED_ONLY,
            onClick = { onSelectDisplayMode(VoiceCaptionDisplayMode.TRANSLATED_ONLY) },
            label = { Text(stringResource(R.string.social_voice_captions_display_translated_only)) },
            modifier = Modifier
                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                .testTag("voice_captions_display_translated_only"),
        )
    }
}

@Composable
private fun VoiceCaptionModelDownloadBanner(
    prompt: VoiceCaptionModelDownloadPrompt,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val densityTokens = LocalLinkpointLook.current.densityTokens
    val srcName = SupportedTranslationLanguages.displayNameFor(prompt.sourceLanguage)
    val dstName = SupportedTranslationLanguages.displayNameFor(prompt.targetLanguage)
    ThemedSurface(
        role = ThemedSurfaceRole.CARD,
        containerColor = cs.subtleContainerTint(ContainerTone.SECONDARY),
        shape = MaterialTheme.shapes.small,
        borderColor = cs.outlineVariant,
        modifier = modifier
            .fillMaxWidth()
            .linkpointPoliteStatus()
            .testTag("voice_captions_model_download_banner"),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = LocalLinkpointDensity.current.listSpacing, vertical = LocalLinkpointDensity.current.menuItemVerticalPadding),
            verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
        ) {
            Text(
                text = stringResource(
                    R.string.social_voice_captions_model_download_title,
                    srcName,
                    dstName,
                    prompt.estimatedSizeMb,
                ),
                style = MaterialTheme.typography.labelMedium,
                color = cs.onSurface,
            )
            if (prompt.isLowStorage) {
                Text(
                    text = stringResource(R.string.social_voice_captions_model_download_low_storage),
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.error,
                    modifier = Modifier
                        .linkpointAssertiveAlert()
                        .testTag("voice_captions_model_download_low_storage"),
                )
            } else if (prompt.wifiOnlyEnabled && prompt.isMeteredConnection) {
                Text(
                    text = stringResource(R.string.social_voice_captions_model_download_metered),
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.onSurfaceVariant,
                    modifier = Modifier.testTag("voice_captions_model_download_metered"),
                )
            }
            ThemedFlowActionRow(
                horizontalSpacing = 8.dp,
                verticalSpacing = 8.dp,
                modifier = Modifier.fillMaxWidth(),
            ) {
                if (!prompt.isLowStorage) {
                    ThemedHudChip(
                        label = stringResource(R.string.social_voice_captions_model_download_confirm),
                        icon = LinkpointIcons.Action.Download,
                        active = true,
                        onClick = onConfirm,
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .testTag("voice_captions_model_download_confirm"),
                    )
                }
                ThemedHudChip(
                    label = stringResource(R.string.social_voice_captions_model_download_dismiss),
                    icon = LinkpointIcons.Action.Close,
                    onClick = onDismiss,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("voice_captions_model_download_dismiss"),
                )
            }
        }
    }
}

@Composable
private fun VoiceCaptionLineItem(
    line: VoiceCaptionSegment,
    translationEnabled: Boolean,
    displayMode: VoiceCaptionDisplayMode,
) {
    val cs = MaterialTheme.colorScheme
    val translated = if (translationEnabled && line.isFinal) {
        line.translatedText?.takeIf { it.isNotBlank() }
    } else {
        null
    }
    val primaryText = translated ?: line.text
    val formattedPrimary = buildAnnotatedString {
        withStyle(
            SpanStyle(
                fontWeight = FontWeight.SemiBold,
                color = cs.primary,
            ),
        ) {
            append("${line.speakerName}: ")
        }
        withStyle(
            SpanStyle(
                fontStyle = if (line.isFinal) FontStyle.Normal else FontStyle.Italic,
                color = if (line.isFinal) cs.onSurface else cs.onSurfaceVariant,
            ),
        ) {
            append(primaryText)
        }
    }
    Text(
        text = formattedPrimary,
        style = MaterialTheme.typography.bodySmall,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.testTag("voice_caption_line_${line.id}"),
    )
    if (translated != null && displayMode == VoiceCaptionDisplayMode.BILINGUAL) {
        Text(
            text = line.text,
            style = MaterialTheme.typography.labelSmall,
            fontStyle = FontStyle.Italic,
            color = cs.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.testTag("voice_caption_original_line_${line.id}"),
        )
    }
}

/**
 * Compact, draggable 2-line live captions overlay anchored above `WorldChatBar`.
 * Displays speaker-attributed finalized and partial captions with quick copy, save, and hide actions.
 */
@Composable
fun VoiceLiveCaptionOverlay(
    host: ViewerHost,
    modifier: Modifier = Modifier,
    scale: Float = HudOverlayLayoutSettings.DEFAULT_CLUSTER_SCALE,
    positionedSpeakerIds: Set<UUID> = emptySet(),
    verticalBounds: VoiceCaptionVerticalBounds = VoiceCaptionVerticalBounds(
        minOffsetDp = VOICE_CAPTION_MIN_OFFSET_DP,
        maxOffsetDp = VOICE_CAPTION_MAX_OFFSET_DP,
    ),
    onOffsetYPxChanged: ((Int) -> Unit)? = null,
    recessed: Boolean = false,
    positionControlsEnabled: Boolean = true,
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboard.current
    val captionState by host.voiceLiveCaptions.state.collectAsStateWithLifecycle()
    var feedbackMessage by remember { mutableStateOf<String?>(null) }
    val copiedNotice = stringResource(R.string.social_voice_captions_copied)
    val savedNotice = stringResource(R.string.social_voice_captions_saved)
    val saveFailedNotice = stringResource(R.string.social_voice_captions_save_failed)
    val pickerUnavailableNotice = stringResource(R.string.picker_file_unavailable)

    val saveLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("text/plain"),
    ) { uri ->
        if (uri != null) {
            val content = captionState.formatTranscript(locale = AppLocaleController.resolveEffectiveLocale(ctx))
            scope.launch {
                val saved = withContext(Dispatchers.IO) {
                    SafDocumentWriter.writeText(
                        context = ctx,
                        uri = uri,
                        content = content,
                    ).isSuccess
                }
                feedbackMessage = if (saved) savedNotice else saveFailedNotice
            }
        }
    }

    VoiceLiveCaptionOverlayContent(
        state = captionState,
        onCopyTranscript = {
            val transcript = captionState.formatTranscript(locale = AppLocaleController.resolveEffectiveLocale(ctx))
            if (transcript.isNotBlank()) {
                scope.launch {
                    val _ = runCatching {
                        clipboard.setClipEntry(
                            ClipEntry(ClipData.newPlainText("voice_transcript", transcript)),
                        )
                    }
                    feedbackMessage = copiedNotice
                }
            }
        },
        onSaveTranscript = {
            if (captionState.hasTranscript) {
                val _ = saveLauncher.safeLaunch("linkpoint-voice-transcript.txt") {
                    feedbackMessage = pickerUnavailableNotice
                }
            }
        },
        onHideCaptions = {
            feedbackMessage = null
            host.setVoiceLiveCaptionsEnabled(false)
        },
        feedbackMessage = feedbackMessage,
        onToggleTranslation = { host.setVoiceLiveCaptionsTranslationEnabled(it) },
        onSelectSpokenLanguage = { host.setVoiceLiveCaptionsSpokenLanguageTag(it) },
        onSelectDisplayMode = { host.setVoiceLiveCaptionsDisplayMode(it) },
        onSelectLayoutMode = { host.setVoiceLiveCaptionsLayoutMode(it) },
        onConfirmModelDownload = { host.voiceLiveCaptions.confirmPendingModelDownload() },
        onDismissModelDownload = { host.voiceLiveCaptions.dismissPendingModelDownload() },
        positionedSpeakerIds = positionedSpeakerIds,
        verticalBounds = verticalBounds,
        positionControlsEnabled = positionControlsEnabled,
        onVerticalOffsetFractionChange = { host.setVoiceLiveCaptionsVerticalOffset(it) },
        onOffsetYPxChanged = onOffsetYPxChanged,
        scale = scale,
        recessed = recessed,
        modifier = modifier,
    )
}

internal enum class VoiceCaptionPositionDetent(val offsetDp: Float) {
    DEFAULT(0f),
    MIDDLE(-130f),
    TOP(-260f),
    BOTTOM(24f),
}

internal const val VOICE_CAPTION_MIN_OFFSET_DP = -260f
internal const val VOICE_CAPTION_MAX_OFFSET_DP = 24f
internal const val VOICE_CAPTION_KEY_STEP_DP = 48f
internal const val VOICE_CAPTION_FALLBACK_HEIGHT_DP = 60f

/**
 * Dynamic vertical offset limits (in dp) for the live caption rail, guaranteed to satisfy
 * `minOffsetDp <= 0f <= maxOffsetDp`.
 */
data class VoiceCaptionVerticalBounds(
    val minOffsetDp: Float,
    val maxOffsetDp: Float,
) {
    val safeMinOffsetDp: Float
        get() = if (minOffsetDp.isFinite()) minOffsetDp.coerceAtMost(0f) else 0f

    val safeMaxOffsetDp: Float
        get() = if (maxOffsetDp.isFinite()) maxOffsetDp.coerceAtLeast(0f) else 0f
}

/**
 * Computes viewport-aware vertical travel limits for [VoiceLiveCaptionOverlay] so upward drags and
 * detents never cross top chrome or an active top banner, and downward drags stay within the bottom
 * viewport edge. Always returns non-inverted bounds (`minOffsetDp <= 0f <= maxOffsetDp`).
 */
internal fun computeVoiceCaptionVerticalBounds(
    viewportHeightDp: Dp,
    topChromeClearanceDp: Dp,
    topBannerHeightDp: Dp,
    bottomChatBarHeightDp: Dp,
    captionHeightDp: Dp,
    bottomPaddingDp: Dp = 6.dp,
    interItemSpacingDp: Dp = 4.dp,
    topBannerGutterDp: Dp = HUD_SLOT_VERTICAL_GUTTER,
    maxUpwardTravelDp: Float = -VOICE_CAPTION_MIN_OFFSET_DP,
    maxDownwardTravelDp: Float = VOICE_CAPTION_MAX_OFFSET_DP,
): VoiceCaptionVerticalBounds {
    val viewportH = viewportHeightDp.value.coerceAtLeast(0f)
    val topChrome = topChromeClearanceDp.value.coerceAtLeast(0f)
    val bannerH = topBannerHeightDp.value.coerceAtLeast(0f)
    val topSafeBoundary = topChrome + if (bannerH > 0f) bannerH + topBannerGutterDp.value.coerceAtLeast(0f) else 0f
    val chatBarH = bottomChatBarHeightDp.value.coerceAtLeast(0f)
    val bottomPad = bottomPaddingDp.value.coerceAtLeast(0f)
    val spacing = if (chatBarH > 0f) interItemSpacingDp.value.coerceAtLeast(0f) else 0f
    val bottomAnchorFromBottom = bottomPad + chatBarH + spacing
    val cardH = captionHeightDp.value.coerceAtLeast(0f)
    val availableUpwardTravel = (viewportH - topSafeBoundary - bottomAnchorFromBottom - cardH)
        .coerceIn(0f, maxUpwardTravelDp.coerceAtLeast(0f))
    val availableDownwardTravel = bottomAnchorFromBottom
        .coerceIn(0f, maxDownwardTravelDp.coerceAtLeast(0f))
    return VoiceCaptionVerticalBounds(
        minOffsetDp = -availableUpwardTravel,
        maxOffsetDp = availableDownwardTravel,
    )
}

internal fun sanitizeVoiceCaptionNormalizedOffset(value: Float): Float = if (value.isFinite() && value in -1f..1f) value else 0f

internal fun normalizeVoiceCaptionOffset(
    offsetPx: Float,
    minOffsetPx: Float,
    maxOffsetPx: Float,
): Float {
    if (!offsetPx.isFinite()) return 0f
    val safeMin = minOffsetPx.coerceAtMost(0f)
    val safeMax = maxOffsetPx.coerceAtLeast(0f)
    val clamped = offsetPx.coerceIn(safeMin, safeMax)
    return when {
        clamped < 0f && safeMin < 0f -> -(clamped / safeMin).coerceIn(0f, 1f)
        clamped > 0f && safeMax > 0f -> (clamped / safeMax).coerceIn(0f, 1f)
        else -> 0f
    }
}

internal fun denormalizeVoiceCaptionOffset(
    normalizedOffset: Float,
    minOffsetPx: Float,
    maxOffsetPx: Float,
): Float {
    val safeMin = minOffsetPx.coerceAtMost(0f)
    val safeMax = maxOffsetPx.coerceAtLeast(0f)
    val sanitized = sanitizeVoiceCaptionNormalizedOffset(normalizedOffset)
    return when {
        sanitized < 0f -> (-sanitized * safeMin).coerceIn(safeMin, safeMax)
        sanitized > 0f -> (sanitized * safeMax).coerceIn(safeMin, safeMax)
        else -> 0f.coerceIn(safeMin, safeMax)
    }
}

internal fun resolveVoiceCaptionDetentsPx(
    minOffsetPx: Float,
    maxOffsetPx: Float,
): FloatArray {
    val safeMin = minOffsetPx.coerceAtMost(0f)
    val safeMax = maxOffsetPx.coerceAtLeast(0f)
    return FloatArray(VoiceCaptionPositionDetent.entries.size) { index ->
        when (VoiceCaptionPositionDetent.entries[index]) {
            VoiceCaptionPositionDetent.DEFAULT -> 0f.coerceIn(safeMin, safeMax)
            VoiceCaptionPositionDetent.MIDDLE -> (safeMin / 2f).coerceIn(safeMin, safeMax)
            VoiceCaptionPositionDetent.TOP -> safeMin
            VoiceCaptionPositionDetent.BOTTOM -> safeMax
        }
    }
}

/**
 * Computes the effective bottom HUD height (in px) occupied by the live caption card after
 * accounting for its vertical displacement [offsetYPx]. Returns `0` when hidden or moved upward
 * clear of the bottom anchor slot so bottom HUD clearances do not reserve phantom space.
 */
internal fun computeEffectiveLiveCaptionBottomClearancePx(
    captionHeightPx: Int,
    offsetYPx: Int,
): Int {
    if (captionHeightPx <= 0) return 0
    return (captionHeightPx - abs(offsetYPx)).coerceAtLeast(0)
}

internal fun nextVoiceCaptionDetentOffsetPx(
    currentOffsetPx: Float,
    detentsPx: FloatArray,
    minOffsetPx: Float,
    maxOffsetPx: Float,
): Float {
    if (detentsPx.isEmpty()) return currentOffsetPx.coerceIn(minOffsetPx, maxOffsetPx)
    var nearestIndex = 0
    var nearestDistance = Float.MAX_VALUE
    for (i in detentsPx.indices) {
        val distance = abs(detentsPx[i] - currentOffsetPx)
        if (distance < nearestDistance) {
            nearestDistance = distance
            nearestIndex = i
        }
    }
    val nextIndex = (nearestIndex + 1) % detentsPx.size
    return detentsPx[nextIndex].coerceIn(minOffsetPx, maxOffsetPx)
}

internal fun stepVoiceCaptionOffsetPx(
    currentOffsetPx: Float,
    deltaPx: Float,
    minOffsetPx: Float,
    maxOffsetPx: Float,
): Float = (currentOffsetPx + deltaPx).coerceIn(minOffsetPx, maxOffsetPx)

internal fun nearestVoiceCaptionDetent(
    currentOffsetPx: Float,
    detentsPx: FloatArray,
): VoiceCaptionPositionDetent {
    val entries = VoiceCaptionPositionDetent.entries
    var nearestIndex = 0
    var nearestDistance = Float.MAX_VALUE
    for (i in entries.indices) {
        val distance = abs(detentsPx[i] - currentOffsetPx)
        if (distance < nearestDistance) {
            nearestDistance = distance
            nearestIndex = i
        }
    }
    return entries[nearestIndex]
}

@Composable
internal fun VoiceLiveCaptionOverlayContent(
    state: VoiceCaptionState,
    onCopyTranscript: () -> Unit,
    onSaveTranscript: () -> Unit,
    onHideCaptions: () -> Unit,
    modifier: Modifier = Modifier,
    scale: Float = HudOverlayLayoutSettings.DEFAULT_CLUSTER_SCALE,
    feedbackMessage: String? = null,
    onToggleTranslation: ((Boolean) -> Unit)? = null,
    onSelectSpokenLanguage: ((String?) -> Unit)? = null,
    onSelectDisplayMode: ((VoiceCaptionDisplayMode) -> Unit)? = null,
    onSelectLayoutMode: ((VoiceCaptionLayoutMode) -> Unit)? = null,
    onConfirmModelDownload: (() -> Unit)? = null,
    onDismissModelDownload: (() -> Unit)? = null,
    positionedSpeakerIds: Set<UUID> = emptySet(),
    verticalBounds: VoiceCaptionVerticalBounds = VoiceCaptionVerticalBounds(
        minOffsetDp = VOICE_CAPTION_MIN_OFFSET_DP,
        maxOffsetDp = VOICE_CAPTION_MAX_OFFSET_DP,
    ),
    onVerticalOffsetFractionChange: ((Float) -> Unit)? = null,
    onOffsetYPxChanged: ((Int) -> Unit)? = null,
    recessed: Boolean = false,
    positionControlsEnabled: Boolean = true,
) {
    val clampedScale = HudOverlayLayoutSettings.clampClusterScale(scale)
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val densityTokens = look.densityTokens
    val buttonMinSize = (48.dp * clampedScale).coerceAtLeast(48.dp)
    val actionIconSize = 18.dp * clampedScale
    val density = LocalDensity.current
    val minOffsetPx = with(density) { verticalBounds.safeMinOffsetDp.dp.toPx() }
    val maxOffsetPx = with(density) { verticalBounds.safeMaxOffsetDp.dp.toPx() }
    val stepPx = with(density) { VOICE_CAPTION_KEY_STEP_DP.dp.toPx() }
    val detentsPx = remember(minOffsetPx, maxOffsetPx) {
        resolveVoiceCaptionDetentsPx(minOffsetPx = minOffsetPx, maxOffsetPx = maxOffsetPx)
    }
    var isDragging by remember(positionControlsEnabled) { mutableStateOf(false) }
    var dragOffsetPx by remember { mutableFloatStateOf(0f) }
    var normalizedOffset by remember(state.verticalOffsetFraction) {
        mutableFloatStateOf(sanitizeVoiceCaptionNormalizedOffset(state.verticalOffsetFraction))
    }
    val effectiveOffsetPx = if (!positionControlsEnabled) {
        0f
    } else if (isDragging) {
        dragOffsetPx.coerceIn(minOffsetPx, maxOffsetPx)
    } else {
        denormalizeVoiceCaptionOffset(normalizedOffset, minOffsetPx, maxOffsetPx)
    }
    val latestEffectiveOffsetPx by rememberUpdatedState(effectiveOffsetPx)
    val latestDetentsPx by rememberUpdatedState(detentsPx)
    val latestMinOffsetPx by rememberUpdatedState(minOffsetPx)
    val latestMaxOffsetPx by rememberUpdatedState(maxOffsetPx)
    val latestStepPx by rememberUpdatedState(stepPx)
    val latestOnVerticalOffsetFractionChange by rememberUpdatedState(onVerticalOffsetFractionChange)
    val latestPositionControlsEnabled by rememberUpdatedState(positionControlsEnabled)
    val latestOnOffsetYPxChanged by rememberUpdatedState(onOffsetYPxChanged)
    val reportedOffsetYPx = effectiveOffsetPx.roundToInt()
    LaunchedEffect(reportedOffsetYPx) {
        latestOnOffsetYPxChanged?.invoke(reportedOffsetYPx)
    }
    var showSpokenLanguagePicker by remember { mutableStateOf(false) }
    val dragState = rememberDraggableState { delta ->
        dragOffsetPx = stepVoiceCaptionOffsetPx(
            currentOffsetPx = dragOffsetPx,
            deltaPx = delta,
            minOffsetPx = latestMinOffsetPx,
            maxOffsetPx = latestMaxOffsetPx,
        )
    }
    val commitOffsetPx: (Float) -> Unit = { targetOffsetPx ->
        if (latestPositionControlsEnabled) {
            val currentMin = latestMinOffsetPx
            val currentMax = latestMaxOffsetPx
            val clamped = targetOffsetPx.coerceIn(currentMin, currentMax)
            dragOffsetPx = clamped
            val nextNormalized = normalizeVoiceCaptionOffset(clamped, currentMin, currentMax)
            normalizedOffset = nextNormalized
            latestOnVerticalOffsetFractionChange?.invoke(nextNormalized)
        }
    }

    val cyclePosition: () -> Unit = {
        commitOffsetPx(
            nextVoiceCaptionDetentOffsetPx(
                currentOffsetPx = latestEffectiveOffsetPx,
                detentsPx = latestDetentsPx,
                minOffsetPx = latestMinOffsetPx,
                maxOffsetPx = latestMaxOffsetPx,
            ),
        )
    }
    val moveUp: () -> Unit = {
        commitOffsetPx(
            stepVoiceCaptionOffsetPx(
                currentOffsetPx = latestEffectiveOffsetPx,
                deltaPx = -latestStepPx,
                minOffsetPx = latestMinOffsetPx,
                maxOffsetPx = latestMaxOffsetPx,
            ),
        )
    }
    val moveDown: () -> Unit = {
        commitOffsetPx(
            stepVoiceCaptionOffsetPx(
                currentOffsetPx = latestEffectiveOffsetPx,
                deltaPx = latestStepPx,
                minOffsetPx = latestMinOffsetPx,
                maxOffsetPx = latestMaxOffsetPx,
            ),
        )
    }
    val resetPosition: () -> Unit = {
        commitOffsetPx(0f)
    }
    val handleResetShortcutKeyEvent: (KeyEvent) -> Boolean = { keyEvent ->
        if (keyEvent.type == KeyEventType.KeyDown && keyEvent.key == Key.MoveHome) {
            resetPosition()
            true
        } else {
            false
        }
    }
    val performUiAudio = rememberUiAudioPerformer()
    val invokeCyclePosition: () -> Unit = {
        performUiAudio(UiInteractionSound.BUTTON_TAP)
        cyclePosition()
    }
    val latestInvokeCyclePosition by rememberUpdatedState(invokeCyclePosition)
    val handlePositionKeyEvent: (KeyEvent) -> Boolean = { keyEvent ->
        if (keyEvent.type != KeyEventType.KeyDown) {
            false
        } else {
            when (keyEvent.key) {
                Key.DirectionUp -> {
                    moveUp()
                    true
                }

                Key.DirectionDown -> {
                    moveDown()
                    true
                }

                Key.MoveHome -> {
                    resetPosition()
                    true
                }

                else -> false
            }
        }
    }

    val dragCd = stringResource(R.string.social_voice_captions_drag_cd)
    val cyclePosCd = stringResource(R.string.social_voice_captions_cycle_position_cd)
    val moveUpLabel = stringResource(R.string.social_voice_captions_move_up)
    val moveDownLabel = stringResource(R.string.social_voice_captions_move_down)
    val resetPosLabel = stringResource(R.string.social_voice_captions_reset_position)
    val positionStateLabel = when (nearestVoiceCaptionDetent(effectiveOffsetPx, detentsPx)) {
        VoiceCaptionPositionDetent.DEFAULT -> stringResource(R.string.social_voice_captions_position_default)
        VoiceCaptionPositionDetent.MIDDLE -> stringResource(R.string.social_voice_captions_position_middle)
        VoiceCaptionPositionDetent.TOP -> stringResource(R.string.social_voice_captions_position_top)
        VoiceCaptionPositionDetent.BOTTOM -> stringResource(R.string.social_voice_captions_position_bottom)
    }
    val copyCd = stringResource(R.string.social_voice_captions_copy_cd)
    val saveCd = stringResource(R.string.social_voice_captions_save_cd)
    val hideCd = stringResource(R.string.social_voice_captions_hide_cd)
    val translateCd = stringResource(R.string.social_voice_captions_translate_cd)
    val layoutModeLabel = when (state.layoutMode) {
        VoiceCaptionLayoutMode.SPATIAL_AND_EDGE -> stringResource(R.string.social_voice_captions_layout_spatial)
        VoiceCaptionLayoutMode.BOTH -> stringResource(R.string.social_voice_captions_layout_both)
        VoiceCaptionLayoutMode.BAR_ONLY -> stringResource(R.string.social_voice_captions_layout_bar)
    }
    val layoutModeCd = stringResource(R.string.social_voice_captions_layout_cd, layoutModeLabel)
    val lines = remember(state.segments, state.partialSegment, state.layoutMode, positionedSpeakerIds) {
        if (state.layoutMode.showsCaptionBarLines) {
            state.visibleLines(maxLines = 2)
        } else {
            state.unpositionedFallbackLines(
                positionedSpeakerIds = positionedSpeakerIds,
                maxLines = 2,
            )
        }
    }
    val showLinesContainer = state.layoutMode.showsCaptionBarLines ||
        state.error != null ||
        lines.isNotEmpty()

    val recessedColors = if (recessed) cs.hudRecessedOverlayColors(look) else null
    val captionSurfaceColor = recessedColors?.surface ?: cs.hudOverlaySurface(look)
    val captionBorderColor = recessedColors?.border ?: cs.hudOverlayBorderColor(
        look = look,
        baseColor = cs.primary,
        surfaceBackground = captionSurfaceColor,
    )
    ThemedSurface(
        role = ThemedSurfaceRole.PANEL,
        containerColor = captionSurfaceColor,
        contentColor = recessedColors?.content,
        shape = MaterialTheme.shapes.small,
        borderColor = captionBorderColor,
        modifier = modifier
            .widthIn(max = 420.dp * clampedScale)
            .fillMaxWidth()
            .then(
                if (positionControlsEnabled) {
                    Modifier
                        .offset { IntOffset(0, effectiveOffsetPx.roundToInt()) }
                        .draggable(
                            orientation = Orientation.Vertical,
                            state = dragState,
                            onDragStarted = {
                                dragOffsetPx = latestEffectiveOffsetPx
                                isDragging = true
                            },
                            onDragStopped = {
                                isDragging = false
                                commitOffsetPx(dragOffsetPx)
                            },
                        )
                        .onKeyEvent(handleResetShortcutKeyEvent)
                        .semantics {
                            contentDescription = dragCd
                            stateDescription = positionStateLabel
                            customActions = listOf(
                                CustomAccessibilityAction(moveUpLabel) {
                                    moveUp()
                                    true
                                },
                                CustomAccessibilityAction(moveDownLabel) {
                                    moveDown()
                                    true
                                },
                                CustomAccessibilityAction(resetPosLabel) {
                                    resetPosition()
                                    true
                                },
                            )
                        }
                } else {
                    Modifier
                },
            )
            .testTag("voice_live_caption_overlay"),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(
                    horizontal = LocalLinkpointDensity.current.listSpacing * clampedScale,
                    vertical = 6.dp * clampedScale,
                ),
            verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing * clampedScale / 4),
        ) {
            val headerSpacing = densityTokens.listSpacing * clampedScale / 2
            AdaptiveContentActionRow(
                horizontalSpacing = headerSpacing,
                content = {
                    if (positionControlsEnabled) {
                        Box(
                            modifier = Modifier
                                .defaultMinSize(minWidth = buttonMinSize, minHeight = buttonMinSize)
                                .linkpointDpadCapture(
                                    shape = MaterialTheme.shapes.small,
                                    baseStateDescription = positionStateLabel,
                                    onNavigationKeyEvent = handleResetShortcutKeyEvent,
                                    onCapturedKeyEvent = handlePositionKeyEvent,
                                )
                                .pointerInput(Unit) {
                                    detectTapGestures(onTap = { latestInvokeCyclePosition() })
                                }
                                .semantics {
                                    role = Role.Button
                                    stateDescription = positionStateLabel
                                    onClick(label = cyclePosCd) {
                                        invokeCyclePosition()
                                        true
                                    }
                                }
                                .testTag("voice_captions_position_button"),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = LinkpointIcons.Layout.DragHandle,
                                contentDescription = cyclePosCd,
                                tint = cs.onSurfaceVariant,
                                modifier = Modifier.size(actionIconSize),
                            )
                        }
                        Spacer(Modifier.width(headerSpacing))
                    }
                    Icon(
                        imageVector = Icons.Filled.ClosedCaption,
                        contentDescription = null,
                        tint = cs.primary,
                        modifier = Modifier.size(16.dp * clampedScale),
                    )
                    Spacer(Modifier.width(headerSpacing))
                    Text(
                        text = feedbackMessage?.takeIf { it.isNotBlank() }
                            ?: stringResource(R.string.social_voice_captions_title),
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = if (!feedbackMessage.isNullOrBlank()) cs.primary else cs.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                },
                actions = {
                    if (onSelectLayoutMode != null) {
                        ThemedChip(
                            selected = state.layoutMode.showsSpatialBubbles,
                            onClick = { onSelectLayoutMode(state.layoutMode.next()) },
                            label = { Text(layoutModeLabel) },
                            modifier = Modifier
                                .defaultMinSize(minWidth = buttonMinSize, minHeight = buttonMinSize)
                                .semantics { contentDescription = layoutModeCd }
                                .testTag("voice_captions_layout_mode_chip"),
                        )
                    }
                    if (onToggleTranslation != null) {
                        ThemedIconButton(
                            onClick = {
                                if (state.translationEnabled) {
                                    showSpokenLanguagePicker = false
                                }
                                onToggleTranslation(!state.translationEnabled)
                            },
                            modifier = Modifier
                                .defaultMinSize(minWidth = buttonMinSize, minHeight = buttonMinSize)
                                .testTag("voice_captions_translate_button"),
                        ) {
                            Icon(
                                imageVector = LinkpointIcons.System.Locale,
                                contentDescription = translateCd,
                                tint = if (state.translationEnabled) cs.primary else cs.onSurfaceVariant,
                                modifier = Modifier.size(actionIconSize),
                            )
                        }
                    }
                    val stateTokens = rememberThemedControlStateTokens()
                    ThemedIconButton(
                        onClick = onCopyTranscript,
                        enabled = state.hasTranscript,
                        modifier = Modifier
                            .defaultMinSize(minWidth = buttonMinSize, minHeight = buttonMinSize)
                            .testTag("voice_captions_copy_button"),
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.Action.Copy,
                            contentDescription = copyCd,
                            tint = if (state.hasTranscript) cs.onSurface else stateTokens.iconButtonDisabledContentColor,
                            modifier = Modifier.size(actionIconSize),
                        )
                    }
                    ThemedIconButton(
                        onClick = onSaveTranscript,
                        enabled = state.hasTranscript,
                        modifier = Modifier
                            .defaultMinSize(minWidth = buttonMinSize, minHeight = buttonMinSize)
                            .testTag("voice_captions_save_button"),
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.Action.Save,
                            contentDescription = saveCd,
                            tint = if (state.hasTranscript) cs.onSurface else stateTokens.iconButtonDisabledContentColor,
                            modifier = Modifier.size(actionIconSize),
                        )
                    }
                    ThemedIconButton(
                        onClick = onHideCaptions,
                        modifier = Modifier
                            .defaultMinSize(minWidth = buttonMinSize, minHeight = buttonMinSize)
                            .testTag("voice_captions_hide_button"),
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.Action.Close,
                            contentDescription = hideCd,
                            tint = cs.onSurfaceVariant,
                            modifier = Modifier.size(actionIconSize),
                        )
                    }
                },
            )

            if (state.translationEnabled && (onSelectSpokenLanguage != null || onSelectDisplayMode != null)) {
                val spokenLabel = state.spokenLanguageTag?.let {
                    SupportedTranslationLanguages.displayNameFor(it)
                } ?: stringResource(R.string.social_voice_captions_spoken_language_auto)
                ThemedFlowActionRow(
                    horizontalSpacing = 6.dp,
                    verticalSpacing = 6.dp,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    if (onSelectSpokenLanguage != null) {
                        ThemedChip(
                            selected = showSpokenLanguagePicker || !state.spokenLanguageTag.isNullOrBlank(),
                            onClick = { showSpokenLanguagePicker = !showSpokenLanguagePicker },
                            label = {
                                Text(
                                    stringResource(
                                        R.string.social_voice_captions_spoken_language_chip,
                                        spokenLabel,
                                    ),
                                )
                            },
                            modifier = Modifier
                                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                .testTag("voice_captions_overlay_spoken_lang_chip"),
                        )
                    }
                    if (onSelectDisplayMode != null) {
                        val nextMode = if (state.displayMode == VoiceCaptionDisplayMode.BILINGUAL) {
                            VoiceCaptionDisplayMode.TRANSLATED_ONLY
                        } else {
                            VoiceCaptionDisplayMode.BILINGUAL
                        }
                        val modeLabel = if (state.displayMode == VoiceCaptionDisplayMode.BILINGUAL) {
                            stringResource(R.string.social_voice_captions_display_bilingual)
                        } else {
                            stringResource(R.string.social_voice_captions_display_translated_only)
                        }
                        ThemedChip(
                            selected = state.displayMode == VoiceCaptionDisplayMode.BILINGUAL,
                            onClick = { onSelectDisplayMode(nextMode) },
                            label = { Text(modeLabel) },
                            modifier = Modifier
                                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                .testTag("voice_captions_overlay_display_mode_chip"),
                        )
                    }
                }
                if (showSpokenLanguagePicker && onSelectSpokenLanguage != null) {
                    VoiceCaptionSpokenLanguageChips(
                        selectedLanguageTag = state.spokenLanguageTag,
                        onSelectLanguage = { tag ->
                            onSelectSpokenLanguage(tag)
                            showSpokenLanguagePicker = false
                        },
                    )
                }
            }

            val pendingDownload = state.pendingModelDownload
            if (pendingDownload != null) {
                VoiceCaptionModelDownloadBanner(
                    prompt = pendingDownload,
                    onConfirm = { onConfirmModelDownload?.invoke() },
                    onDismiss = { onDismissModelDownload?.invoke() },
                )
            }

            if (showLinesContainer) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .linkpointPoliteStatus()
                        .testTag("voice_captions_lines"),
                    verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing / 4),
                ) {
                    val error = state.error
                    when {
                        error != null -> {
                            val errorRes = when (error) {
                                VoiceCaptionError.LANGUAGE_UNAVAILABLE ->
                                    R.string.social_voice_captions_error_language_unavailable

                                VoiceCaptionError.RECOGNIZER_BUSY ->
                                    R.string.social_voice_captions_error_recognizer_busy

                                VoiceCaptionError.AUDIO_INTERRUPTED ->
                                    R.string.social_voice_captions_error_audio_interrupted

                                VoiceCaptionError.UNAVAILABLE ->
                                    R.string.social_voice_captions_error_unavailable
                            }
                            Text(
                                text = stringResource(errorRes),
                                style = MaterialTheme.typography.bodySmall,
                                color = cs.error,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.testTag("voice_captions_error"),
                            )
                        }

                        lines.isEmpty() -> {
                            Text(
                                text = stringResource(R.string.social_voice_captions_listening),
                                style = MaterialTheme.typography.bodySmall,
                                fontStyle = FontStyle.Italic,
                                color = cs.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }

                        else -> {
                            for (line in lines) {
                                VoiceCaptionLineItem(
                                    line = line,
                                    translationEnabled = state.translationEnabled,
                                    displayMode = state.displayMode,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
