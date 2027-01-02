package app.linkpoint.viewer.ui

import android.content.ClipData
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.Clipboard
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.chat.SupportedTranslationLanguages
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.HudOverlayLayoutSettings
import app.linkpoint.viewer.data.SafPendingActionStore
import app.linkpoint.viewer.locale.AppLocaleController
import app.linkpoint.viewer.theme.ContainerTone
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.hudOverlayBorderColor
import app.linkpoint.viewer.theme.hudOverlaySurface
import app.linkpoint.viewer.theme.hudRecessedOverlayColors
import app.linkpoint.viewer.theme.themedSubtleContainerTint
import app.linkpoint.viewer.ui.components.AdaptiveContentActionRow
import app.linkpoint.viewer.ui.components.ConfirmDestructiveDialog
import app.linkpoint.viewer.ui.components.LocalSnackbarHostState
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import app.linkpoint.viewer.ui.components.ThemedViewportOverlay
import app.linkpoint.viewer.ui.components.linkpointAssertiveAlert
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.viewer.ui.components.rememberThemedControlStateTokens
import app.linkpoint.viewer.ui.components.showUndoSnackbar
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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID
import kotlin.math.abs
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

private data class VoiceCaptionPrivacyPolicy(
    val allowVoiceCaptions: Boolean,
    val allowSpeakerName: (UUID?) -> Boolean,
)

@Composable
private fun rememberVoiceCaptionPrivacyPolicy(host: ViewerHost): VoiceCaptionPrivacyPolicy {
    val privacyShield by host.privacyShieldState.collectAsStateWithLifecycle()
    val rlvaEnabled by host.rlvaEnabled.collectAsStateWithLifecycle()
    val rlvaRestrictions by host.session.rlvaRestrictions.collectAsStateWithLifecycle()
    val allowVoiceCaptions = remember(rlvaEnabled, rlvaRestrictions, privacyShield.isActive) {
        (!rlvaEnabled || host.session.rlva.canReceiveChat()) && !privacyShield.isActive
    }
    val allowSpeakerName: (UUID?) -> Boolean = remember(rlvaEnabled, rlvaRestrictions, privacyShield.isActive) {
        { speakerId ->
            when {
                privacyShield.isActive -> false
                !rlvaEnabled -> true
                else -> host.session.rlva.canShowNames(speakerId)
            }
        }
    }
    return remember(allowVoiceCaptions, allowSpeakerName) {
        VoiceCaptionPrivacyPolicy(
            allowVoiceCaptions = allowVoiceCaptions,
            allowSpeakerName = allowSpeakerName,
        )
    }
}

/**
 * Feedback notice displayed for live caption transcript actions (copy, save, clear).
 * Error notices render in error color with assertive TalkBack alert semantics.
 */
internal data class VoiceCaptionFeedback(
    val message: String,
    val isError: Boolean = false,
)

internal suspend fun copyVoiceCaptionTranscript(
    clipboard: Clipboard,
    transcript: String,
    copiedNotice: String,
    copyFailedNotice: String,
): VoiceCaptionFeedback {
    val copied = runCatching {
        clipboard.setClipEntry(
            ClipEntry(ClipData.newPlainText("voice_transcript", transcript)),
        )
    }.onFailure { error ->
        if (error is CancellationException) throw error
    }.isSuccess
    return if (copied) {
        VoiceCaptionFeedback(message = copiedNotice, isError = false)
    } else {
        VoiceCaptionFeedback(message = copyFailedNotice, isError = true)
    }
}

/**
 * In-memory, single outstanding document request. The picker result must use the text the
 * user selected before opening the picker, never a newer session's current transcript.
 */
internal class PendingVoiceCaptionExport {
    private var text: String? = null

    fun begin(content: String): Boolean {
        if (content.isBlank() || text != null) return false
        text = content
        return true
    }

    fun take(): String? = text.also { text = null }

    fun cancel() {
        text = null
    }
}

@Composable
internal fun VoiceLiveCaptionsMixerHostSection(
    host: ViewerHost,
    captionState: VoiceCaptionState,
    modifier: Modifier = Modifier,
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboard.current
    val snackbarHostState = LocalSnackbarHostState.current
    var captionFeedback by remember { mutableStateOf<VoiceCaptionFeedback?>(null) }
    val copiedNotice = stringResource(R.string.social_voice_captions_copied)
    val copyFailedNotice = stringResource(R.string.social_voice_captions_copy_failed)
    val savedNotice = stringResource(R.string.social_voice_captions_saved)
    val saveFailedNotice = stringResource(R.string.social_voice_captions_save_failed)
    val clearedNotice = stringResource(R.string.social_voice_captions_cleared)
    val undoLabel = stringResource(UiComponentsR.string.shell_undo_action)
    val redactedSpeakerLabel = stringResource(R.string.social_voice_captions_speaker_redacted)
    val privacyPolicy = rememberVoiceCaptionPrivacyPolicy(host)
    val saveTranscriptLauncher = rememberSafPendingCreateDocumentLauncher(
        mimeType = "text/plain",
    ) { uri, token, _ ->
        val _ = scope.launch {
            val saved = withContext(Dispatchers.IO) {
                SafPendingActionStore.writeStagedPayloadToUri(
                    context = ctx,
                    uri = uri,
                    token = token,
                ).isSuccess
            }
            captionFeedback = if (saved) {
                VoiceCaptionFeedback(savedNotice)
            } else {
                VoiceCaptionFeedback(saveFailedNotice, isError = true)
            }
        }
    }

    VoiceLiveCaptionsMixerSection(
        state = captionState,
        feedback = captionFeedback,
        allowVoiceCaptions = privacyPolicy.allowVoiceCaptions,
        onToggleEnabled = {
            captionFeedback = null
            host.setVoiceLiveCaptionsEnabled(it)
        },
        onCopyTranscript = {
            if (!privacyPolicy.allowVoiceCaptions) return@VoiceLiveCaptionsMixerSection
            val transcript = captionState.formatTranscript(
                locale = AppLocaleController.resolveEffectiveLocale(ctx),
                resolveSpeakerLabel = { seg ->
                    if (privacyPolicy.allowSpeakerName(seg.speakerId)) {
                        seg.speakerName
                    } else {
                        redactedSpeakerLabel
                    }
                },
            )
            scope.launch {
                captionFeedback = copyVoiceCaptionTranscript(
                    clipboard = clipboard,
                    transcript = transcript,
                    copiedNotice = copiedNotice,
                    copyFailedNotice = copyFailedNotice,
                )
            }
        },
        onSaveTranscript = {
            if (!privacyPolicy.allowVoiceCaptions) return@VoiceLiveCaptionsMixerSection
            val content = captionState.formatTranscript(
                locale = AppLocaleController.resolveEffectiveLocale(ctx),
                resolveSpeakerLabel = { seg ->
                    if (privacyPolicy.allowSpeakerName(seg.speakerId)) {
                        seg.speakerName
                    } else {
                        redactedSpeakerLabel
                    }
                },
            )
            if (content.isNotBlank()) {
                saveTranscriptLauncher.launchWithStagedText(
                    suggestedFileName = "linkpoint-voice-transcript.txt",
                    content = content,
                    requireIdle = true,
                    onStageFailed = {
                        captionFeedback = VoiceCaptionFeedback(saveFailedNotice, isError = true)
                    },
                    onUnavailable = {
                        captionFeedback = VoiceCaptionFeedback(
                            message = ctx.getString(FeatureWorldToolsR.string.picker_file_unavailable),
                            isError = true,
                        )
                    },
                )
            }
        },
        onClearTranscript = {
            val snapshot = host.voiceLiveCaptions.clearTranscript()
            captionFeedback = VoiceCaptionFeedback(clearedNotice)
            if (!snapshot.isEmpty && snackbarHostState != null) {
                scope.launch {
                    val _ = showUndoSnackbar(
                        hostState = snackbarHostState,
                        message = clearedNotice,
                        undoLabel = undoLabel,
                    ) {
                        if (host.voiceLiveCaptions.restoreTranscript(snapshot)) {
                            captionFeedback = null
                        }
                    }
                }
            }
        },
        onToggleTranslation = { host.setVoiceLiveCaptionsTranslationEnabled(it) },
        onSelectSpokenLanguage = { host.setVoiceLiveCaptionsSpokenLanguageTag(it) },
        onSelectDisplayMode = { host.setVoiceLiveCaptionsDisplayMode(it) },
        onSelectLayoutMode = { host.setVoiceLiveCaptionsLayoutMode(it) },
        onConfirmModelDownload = { host.voiceLiveCaptions.confirmPendingModelDownload() },
        onDismissModelDownload = { host.voiceLiveCaptions.dismissPendingModelDownload() },
        onOpenSettings = { launchAppDetailsSettings(ctx) },
        modifier = modifier,
    )
}

@Composable
internal fun VoiceLiveCaptionsMixerSection(
    state: VoiceCaptionState,
    feedback: VoiceCaptionFeedback?,
    onToggleEnabled: (Boolean) -> Unit,
    onCopyTranscript: () -> Unit,
    onSaveTranscript: () -> Unit,
    onClearTranscript: () -> Unit,
    modifier: Modifier = Modifier,
    allowVoiceCaptions: Boolean = true,
    onToggleTranslation: (Boolean) -> Unit = {},
    onSelectSpokenLanguage: (String?) -> Unit = {},
    onSelectDisplayMode: (VoiceCaptionDisplayMode) -> Unit = {},
    onSelectLayoutMode: (VoiceCaptionLayoutMode) -> Unit = {},
    onConfirmModelDownload: () -> Unit = {},
    onDismissModelDownload: () -> Unit = {},
    onOpenSettings: () -> Unit = {},
) {
    if (!state.supported) return
    val cs = MaterialTheme.colorScheme
    val densityTokens = LocalLinkpointLook.current.densityTokens
    var pendingClearConfirmation by remember { mutableStateOf(false) }
    LaunchedEffect(state.hasTranscript) {
        if (!state.hasTranscript) {
            pendingClearConfirmation = false
        }
    }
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
        val captionError = state.error
        if (captionError != null) {
            // Mirror c1192 (Apple s2133 parity): voice-mixer
            // live-captions error -> ThemedInline WARNING with
            // assertive override, incumbent bodySmall explicit,
            // voice_mixer_live_captions_error tag, no bottom
            // action. Settings sibling below mirrors iOS:
            // shown only for LANGUAGE_UNAVAILABLE (Android
            // has no permissionDenied caption variant).
            val errorRes = when (captionError) {
                VoiceCaptionError.LANGUAGE_UNAVAILABLE ->
                    R.string.social_voice_captions_error_language_unavailable

                VoiceCaptionError.RECOGNIZER_BUSY ->
                    R.string.social_voice_captions_error_recognizer_busy

                VoiceCaptionError.AUDIO_INTERRUPTED ->
                    R.string.social_voice_captions_error_audio_interrupted

                VoiceCaptionError.UNAVAILABLE ->
                    R.string.social_voice_captions_error_unavailable
            }
            ThemedInlineStatusBanner(
                message = stringResource(errorRes),
                tone = StatusBadgeTone.WARNING,
                textStyle = MaterialTheme.typography.bodySmall,
                liveRegionMode = LiveRegionMode.Assertive,
                modifier = Modifier.testTag("voice_mixer_live_captions_error"),
            )
            if (captionError == VoiceCaptionError.LANGUAGE_UNAVAILABLE) {
                ThemedChip(
                    label = stringResource(
                        R.string.social_voice_captions_open_settings_action,
                    ),
                    onClick = onOpenSettings,
                    modifier = Modifier.testTag(
                        "voice_mixer_live_captions_open_settings",
                    ),
                )
            }
        }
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
                if (allowVoiceCaptions) {
                    ThemedChip(
                        label = stringResource(R.string.social_voice_captions_copy_action),
                        icon = LinkpointIcons.Action.Copy,
                        onClick = onCopyTranscript,
                        modifier = Modifier.testTag("voice_mixer_captions_copy_button"),
                    )
                    ThemedChip(
                        label = stringResource(R.string.social_voice_captions_save_action),
                        icon = LinkpointIcons.Action.Save,
                        onClick = onSaveTranscript,
                        modifier = Modifier.testTag("voice_mixer_captions_save_button"),
                    )
                }
                ThemedChip(
                    label = stringResource(R.string.social_voice_captions_clear_action),
                    icon = LinkpointIcons.Action.ClearList,
                    onClick = { pendingClearConfirmation = true },
                    modifier = Modifier.testTag("voice_mixer_captions_clear_button"),
                )
            }
        }
        val activeFeedback = feedback?.takeIf { it.message.isNotBlank() }
        if (activeFeedback != null) {
            // Mirror c1195 (Apple s2134 parity): captions feedback ->
            // ThemedInline NEUTRAL polite / ERROR assertive, incumbent
            // labelSmall + voice_mixer_captions_feedback tag kept.
            ThemedInlineStatusBanner(
                message = activeFeedback.message,
                tone = if (activeFeedback.isError) {
                    StatusBadgeTone.ERROR
                } else {
                    StatusBadgeTone.NEUTRAL
                },
                textStyle = MaterialTheme.typography.labelSmall,
                liveRegionMode = if (activeFeedback.isError) {
                    LiveRegionMode.Assertive
                } else {
                    LiveRegionMode.Polite
                },
                modifier = Modifier.testTag("voice_mixer_captions_feedback"),
            )
        }
    }
    if (pendingClearConfirmation && state.hasTranscript) {
        ConfirmDestructiveDialog(
            title = stringResource(R.string.social_voice_captions_clear_confirm_title),
            message = stringResource(R.string.social_voice_captions_clear_confirm_message),
            confirmLabel = stringResource(R.string.social_voice_captions_clear_action),
            onConfirm = {
                pendingClearConfirmation = false
                onClearTranscript()
            },
            onDismiss = { pendingClearConfirmation = false },
            confirmTestTag = "voice_mixer_captions_clear_confirm",
            dismissTestTag = "voice_mixer_captions_clear_dismiss",
        )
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
        containerColor = cs.themedSubtleContainerTint(ContainerTone.SECONDARY),
        shape = LocalLinkpointLook.current.tileShape,
        modifier = modifier
            .fillMaxWidth()
            .linkpointPoliteStatus()
            .testTag("voice_captions_model_download_banner"),
    ) {
        val contentCs = MaterialTheme.colorScheme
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
                color = contentCs.onSurface,
            )
            if (prompt.isLowStorage) {
                // Mirror c1201: low-storage download note ->
                // ThemedInline ERROR assertive, incumbent bodySmall
                // explicit, existing string/tag kept, no bottom
                // action (dismiss chip remains sibling; confirm
                // stays hidden while low on storage).
                ThemedInlineStatusBanner(
                    message = stringResource(
                        R.string.social_voice_captions_model_download_low_storage,
                    ),
                    tone = StatusBadgeTone.ERROR,
                    textStyle = MaterialTheme.typography.bodySmall,
                    liveRegionMode = LiveRegionMode.Assertive,
                    modifier = Modifier.testTag(
                        "voice_captions_model_download_low_storage",
                    ),
                )
            } else if (prompt.wifiOnlyEnabled && prompt.isMeteredConnection) {
                // Mirror c1200: metered-connection download note ->
                // ThemedInline WARNING assertive, incumbent bodySmall
                // explicit, existing string/tag kept, no bottom
                // action (confirm/dismiss chips remain siblings).
                ThemedInlineStatusBanner(
                    message = stringResource(
                        R.string.social_voice_captions_model_download_metered,
                    ),
                    tone = StatusBadgeTone.WARNING,
                    textStyle = MaterialTheme.typography.bodySmall,
                    liveRegionMode = LiveRegionMode.Assertive,
                    modifier = Modifier.testTag(
                        "voice_captions_model_download_metered",
                    ),
                )
            }
            ThemedFlowActionRow(
                horizontalSpacing = 8.dp,
                verticalSpacing = 8.dp,
                modifier = Modifier.fillMaxWidth(),
            ) {
                if (!prompt.isLowStorage) {
                    ThemedChip(
                        label = stringResource(R.string.social_voice_captions_model_download_confirm),
                        icon = LinkpointIcons.Action.Download,
                        active = true,
                        onClick = onConfirm,
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .testTag("voice_captions_model_download_confirm"),
                    )
                }
                ThemedChip(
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
    speakerLabel: String = line.speakerName,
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
            append("$speakerLabel: ")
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
 * Compact 2-line live captions overlay anchored above `WorldChatBar`.
 * Displays speaker-attributed finalized and partial captions with quick copy, save, and hide actions.
 */
@Composable
fun VoiceLiveCaptionOverlay(
    host: ViewerHost,
    modifier: Modifier = Modifier,
    scale: Float = HudOverlayLayoutSettings.DEFAULT_CLUSTER_SCALE,
    maxWidth: Dp = Dp.Unspecified,
    positionedSpeakerIds: SpeakerIdSet = SpeakerIdSet.EMPTY,
    onOffsetYPxChanged: ((Int) -> Unit)? = null,
    recessed: Boolean = false,
) {
    LocalRecompositionObserver.current?.invoke("VoiceLiveCaptionOverlay")
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboard.current
    val captionState by host.voiceLiveCaptions.state.collectAsStateWithLifecycle()
    var feedback by remember { mutableStateOf<VoiceCaptionFeedback?>(null) }
    val copiedNotice = stringResource(R.string.social_voice_captions_copied)
    val copyFailedNotice = stringResource(R.string.social_voice_captions_copy_failed)
    val savedNotice = stringResource(R.string.social_voice_captions_saved)
    val saveFailedNotice = stringResource(R.string.social_voice_captions_save_failed)
    val pickerUnavailableNotice = stringResource(FeatureWorldToolsR.string.picker_file_unavailable)
    val redactedSpeakerLabel = stringResource(R.string.social_voice_captions_speaker_redacted)
    val privacyPolicy = rememberVoiceCaptionPrivacyPolicy(host)

    val saveLauncher = rememberSafPendingCreateDocumentLauncher(
        mimeType = "text/plain",
    ) { uri, token, _ ->
        val _ = scope.launch {
            val saved = withContext(Dispatchers.IO) {
                SafPendingActionStore.writeStagedPayloadToUri(
                    context = ctx,
                    uri = uri,
                    token = token,
                ).isSuccess
            }
            feedback = if (saved) {
                VoiceCaptionFeedback(savedNotice)
            } else {
                VoiceCaptionFeedback(saveFailedNotice, isError = true)
            }
        }
    }

    VoiceLiveCaptionOverlayContent(
        state = captionState,
        onCopyTranscript = {
            if (!privacyPolicy.allowVoiceCaptions) return@VoiceLiveCaptionOverlayContent
            val transcript = captionState.formatTranscript(
                locale = AppLocaleController.resolveEffectiveLocale(ctx),
                resolveSpeakerLabel = { seg ->
                    if (privacyPolicy.allowSpeakerName(seg.speakerId)) {
                        seg.speakerName
                    } else {
                        redactedSpeakerLabel
                    }
                },
            )
            if (transcript.isNotBlank()) {
                scope.launch {
                    feedback = copyVoiceCaptionTranscript(
                        clipboard = clipboard,
                        transcript = transcript,
                        copiedNotice = copiedNotice,
                        copyFailedNotice = copyFailedNotice,
                    )
                }
            }
        },
        onSaveTranscript = {
            if (!privacyPolicy.allowVoiceCaptions) return@VoiceLiveCaptionOverlayContent
            val content = captionState.formatTranscript(
                locale = AppLocaleController.resolveEffectiveLocale(ctx),
                resolveSpeakerLabel = { seg ->
                    if (privacyPolicy.allowSpeakerName(seg.speakerId)) {
                        seg.speakerName
                    } else {
                        redactedSpeakerLabel
                    }
                },
            )
            if (content.isNotBlank()) {
                saveLauncher.launchWithStagedText(
                    suggestedFileName = "linkpoint-voice-transcript.txt",
                    content = content,
                    requireIdle = true,
                    onStageFailed = {
                        feedback = VoiceCaptionFeedback(saveFailedNotice, isError = true)
                    },
                    onUnavailable = {
                        feedback = VoiceCaptionFeedback(pickerUnavailableNotice, isError = true)
                    },
                )
            }
        },
        onHideCaptions = {
            feedback = null
            host.setVoiceLiveCaptionsEnabled(false)
        },
        allowVoiceCaptions = privacyPolicy.allowVoiceCaptions,
        allowSpeakerName = privacyPolicy.allowSpeakerName,
        feedback = feedback,
        onToggleTranslation = { host.setVoiceLiveCaptionsTranslationEnabled(it) },
        onSelectSpokenLanguage = { host.setVoiceLiveCaptionsSpokenLanguageTag(it) },
        onSelectDisplayMode = { host.setVoiceLiveCaptionsDisplayMode(it) },
        onSelectLayoutMode = { host.setVoiceLiveCaptionsLayoutMode(it) },
        onConfirmModelDownload = { host.voiceLiveCaptions.confirmPendingModelDownload() },
        onDismissModelDownload = { host.voiceLiveCaptions.dismissPendingModelDownload() },
        positionedSpeakerIds = positionedSpeakerIds,
        onOffsetYPxChanged = onOffsetYPxChanged,
        scale = scale,
        maxWidth = maxWidth,
        recessed = recessed,
        modifier = modifier,
    )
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

@Composable
internal fun VoiceLiveCaptionOverlayContent(
    state: VoiceCaptionState,
    onCopyTranscript: () -> Unit,
    onSaveTranscript: () -> Unit,
    onHideCaptions: () -> Unit,
    modifier: Modifier = Modifier,
    scale: Float = HudOverlayLayoutSettings.DEFAULT_CLUSTER_SCALE,
    maxWidth: Dp = Dp.Unspecified,
    feedback: VoiceCaptionFeedback? = null,
    onToggleTranslation: ((Boolean) -> Unit)? = null,
    onSelectSpokenLanguage: ((String?) -> Unit)? = null,
    onSelectDisplayMode: ((VoiceCaptionDisplayMode) -> Unit)? = null,
    onSelectLayoutMode: ((VoiceCaptionLayoutMode) -> Unit)? = null,
    onConfirmModelDownload: (() -> Unit)? = null,
    onDismissModelDownload: (() -> Unit)? = null,
    positionedSpeakerIds: SpeakerIdSet = SpeakerIdSet.EMPTY,
    onOffsetYPxChanged: ((Int) -> Unit)? = null,
    recessed: Boolean = false,
    allowVoiceCaptions: Boolean = true,
    allowSpeakerName: (UUID?) -> Boolean = { true },
) {
    LocalRecompositionObserver.current?.invoke("VoiceLiveCaptionOverlayContent")
    val clampedScale = HudOverlayLayoutSettings.clampClusterScale(scale)
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val densityTokens = look.densityTokens
    val buttonMinSize = (48.dp * clampedScale).coerceAtLeast(48.dp)
    val actionIconSize = 18.dp * clampedScale
    val latestOnOffsetYPxChanged by rememberUpdatedState(onOffsetYPxChanged)
    LaunchedEffect(Unit) {
        latestOnOffsetYPxChanged?.invoke(0)
    }
    var showSpokenLanguagePicker by remember { mutableStateOf(false) }

    val copyCd = stringResource(R.string.social_voice_captions_copy_cd)
    val saveCd = stringResource(R.string.social_voice_captions_save_cd)
    val hideCd = stringResource(R.string.social_voice_captions_hide_cd)
    val translateCd = stringResource(R.string.social_voice_captions_translate_cd)
    val redactedSpeakerLabel = stringResource(R.string.social_voice_captions_speaker_redacted)
    val canExportTranscript = allowVoiceCaptions && state.hasTranscript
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
                positionedSpeakerIds = positionedSpeakerIds.ids,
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
    val defaultMaxWidth = VOICE_CAPTIONS_DEFAULT_MAX_WIDTH * clampedScale
    val resolvedMaxWidth = if (maxWidth != Dp.Unspecified) {
        minOf(defaultMaxWidth, maxWidth.coerceAtLeast(0.dp))
    } else {
        defaultMaxWidth
    }
    ThemedViewportOverlay(
        containerColor = captionSurfaceColor,
        contentColor = recessedColors?.content,
        borderColor = captionBorderColor,
        modifier = modifier
            .widthIn(max = resolvedMaxWidth)
            .fillMaxWidth()
            .testTag("voice_live_caption_overlay"),
    ) {
        val innerCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(
                    horizontal = LocalLinkpointDensity.current.listSpacing * clampedScale,
                    vertical = LocalLinkpointDensity.current.compactSpacing * clampedScale,
                ),
            verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing * clampedScale / 4),
        ) {
            val headerSpacing = densityTokens.listSpacing * clampedScale / 2
            AdaptiveContentActionRow(
                horizontalSpacing = headerSpacing,
                content = {
                    Icon(
                        imageVector = LinkpointIcons.Media.ClosedCaption,
                        contentDescription = null,
                        tint = innerCs.primary,
                        modifier = Modifier.size(16.dp * clampedScale),
                    )
                    Spacer(Modifier.width(headerSpacing))
                    val activeFeedback = feedback?.takeIf { it.message.isNotBlank() }
                    val headerModifier = Modifier
                        .weight(1f)
                        .let { base ->
                            when {
                                activeFeedback == null -> base
                                activeFeedback.isError -> base.linkpointAssertiveAlert()
                                else -> base.linkpointPoliteStatus()
                            }
                        }
                        .testTag("voice_captions_overlay_feedback")
                    Text(
                        text = activeFeedback?.message
                            ?: stringResource(R.string.social_voice_captions_title),
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = when {
                            activeFeedback == null -> innerCs.onSurfaceVariant
                            activeFeedback.isError -> innerCs.error
                            else -> innerCs.primary
                        },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = headerModifier,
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
                                tint = if (state.translationEnabled) innerCs.primary else innerCs.onSurfaceVariant,
                                modifier = Modifier.size(actionIconSize),
                            )
                        }
                    }
                    val stateTokens = rememberThemedControlStateTokens()
                    ThemedIconButton(
                        onClick = onCopyTranscript,
                        enabled = canExportTranscript,
                        modifier = Modifier
                            .defaultMinSize(minWidth = buttonMinSize, minHeight = buttonMinSize)
                            .testTag("voice_captions_copy_button"),
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.Action.Copy,
                            contentDescription = copyCd,
                            tint = if (canExportTranscript) innerCs.onSurface else stateTokens.iconButtonDisabledContentColor,
                            modifier = Modifier.size(actionIconSize),
                        )
                    }
                    ThemedIconButton(
                        onClick = onSaveTranscript,
                        enabled = canExportTranscript,
                        modifier = Modifier
                            .defaultMinSize(minWidth = buttonMinSize, minHeight = buttonMinSize)
                            .testTag("voice_captions_save_button"),
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.Action.Save,
                            contentDescription = saveCd,
                            tint = if (canExportTranscript) innerCs.onSurface else stateTokens.iconButtonDisabledContentColor,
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
                            tint = innerCs.onSurfaceVariant,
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
                        // ui-audio-modal-intentional: toggles inline spoken-language chips rather than opening a modal sheet or dialog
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
                            // Mirror c1202: captions overlay error ->
                            // ThemedInline ERROR assertive (mixer sibling
                            // c1192), incumbent bodySmall explicit,
                            // existing strings/tag kept, no bottom action.
                            ThemedInlineStatusBanner(
                                message = stringResource(errorRes),
                                tone = StatusBadgeTone.ERROR,
                                textStyle = MaterialTheme.typography.bodySmall,
                                liveRegionMode = LiveRegionMode.Assertive,
                                modifier = Modifier.testTag("voice_captions_error"),
                            )
                        }

                        lines.isEmpty() -> {
                            Text(
                                text = stringResource(R.string.social_voice_captions_listening),
                                style = MaterialTheme.typography.bodySmall,
                                fontStyle = FontStyle.Italic,
                                color = innerCs.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }

                        else -> {
                            for (line in lines) {
                                val speakerLabel = if (allowSpeakerName(line.speakerId)) {
                                    line.speakerName
                                } else {
                                    redactedSpeakerLabel
                                }
                                VoiceCaptionLineItem(
                                    line = line,
                                    translationEnabled = state.translationEnabled,
                                    displayMode = state.displayMode,
                                    speakerLabel = speakerLabel,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
