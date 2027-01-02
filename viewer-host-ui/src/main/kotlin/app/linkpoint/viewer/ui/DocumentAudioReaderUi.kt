package app.linkpoint.viewer.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.audio.DocumentAudioPlaybackStatus
import app.linkpoint.viewer.audio.DocumentAudioReaderState
import app.linkpoint.viewer.audio.SpokenReadoutEngineStatus
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.AdaptiveContentActionRow
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.resolveThemedCardRuleAwareHorizontalPadding
import java.util.Locale
import kotlin.math.abs
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

/** Formats a speech rate float (e.g. `1.0f`, `1.25f`, `0.8f`) into a compact pill label (`1.0x`, `1.25x`, `0.8x`). */
fun formatDocumentAudioSpeedLabel(
    rate: Float,
    locale: Locale = LocaleFormatters.defaultLocale(),
): String {
    val hundredths = (rate * 100f).toInt()
    val decimals = if (abs(rate * 10f - (rate * 10f).toInt()) < 0.01f) {
        1
    } else if (hundredths % 10 != 0) {
        2
    } else {
        1
    }
    return LocaleFormatters.formatDecimal(rate, decimals = decimals, template = "%sx", locale = locale)
}

/**
 * Docked audio reader control card rendered inside `NotecardReaderBottomSheet`, following the
 * approved Stitch design mockup: speaker status & paragraph progress, speed selector pill
 * (`0.8x`–`2.0x`), centered Previous / circular Play-Pause / Next / Stop controls (`>= 48.dp`),
 * and inline degraded TTS engine notices.
 */
@Composable
fun DocumentAudioReaderControlBar(
    documentId: String,
    state: DocumentAudioReaderState,
    totalParagraphs: Int,
    onPlayPause: () -> Unit,
    onPreviousParagraph: () -> Unit,
    onNextParagraph: () -> Unit,
    onStop: () -> Unit,
    onCycleSpeed: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val density = LocalLinkpointDensity.current

    val isThisDocumentActive = state.isDocumentActive(documentId)
    val isThisDocumentPlaying = state.isDocumentPlaying(documentId)
    val displayTotal = if (isThisDocumentActive && state.paragraphCount > 0) state.paragraphCount else totalParagraphs
    val displayParagraphIndex = if (isThisDocumentActive && displayTotal > 0) {
        (state.currentParagraphIndex + 1).coerceIn(1, displayTotal)
    } else {
        0
    }
    val statusLabel = if (isThisDocumentActive && displayTotal > 0) {
        stringResource(UiComponentsR.string.document_audio_paragraph_progress, displayParagraphIndex, displayTotal)
    } else {
        stringResource(UiComponentsR.string.document_audio_listen_ready)
    }
    val speedLabel = formatDocumentAudioSpeedLabel(state.playbackRate)
    val speedCd = stringResource(UiComponentsR.string.document_audio_speed_cd, speedLabel)
    val playPauseCd = stringResource(
        if (isThisDocumentPlaying) UiComponentsR.string.document_audio_pause_cd else UiComponentsR.string.document_audio_play_cd,
    )
    val prevCd = stringResource(UiComponentsR.string.document_audio_previous_paragraph_cd)
    val nextCd = stringResource(UiComponentsR.string.document_audio_next_paragraph_cd)
    val stopCd = stringResource(UiComponentsR.string.document_audio_stop_cd)

    Column(
        modifier = modifier
            .fillMaxWidth()
            .testTag("document_audio_control_bar"),
        verticalArrangement = Arrangement.spacedBy(density.compactSpacing),
    ) {
        ThemedCard(
            shape = look.cardShape,
            containerColor = cs.surfaceContainerHigh,
            modifier = Modifier.fillMaxWidth(),
            contentPadding = PaddingValues(
                horizontal = resolveThemedCardRuleAwareHorizontalPadding(
                    look = LocalLinkpointLook.current,
                    defaultHorizontal = density.cardPadding,
                ),
                vertical = density.listSpacing,
            ),
        ) {
            val contentCs = MaterialTheme.colorScheme
            Column(
                modifier = Modifier
                    .fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(density.compactSpacing),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(
                        modifier = Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(density.compactSpacing),
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.Media.VolumeOn,
                            contentDescription = null,
                            tint = contentCs.primary,
                            modifier = Modifier.size(18.dp),
                        )
                        Text(
                            text = statusLabel,
                            style = MaterialTheme.typography.labelLarge,
                            color = contentCs.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.testTag("document_audio_status_label"),
                        )
                    }
                    ThemedButton(
                        onClick = onCycleSpeed,
                        variant = ThemedButtonVariant.OUTLINED,
                        contentPadding = density.microContentPadding,
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .semantics { contentDescription = speedCd }
                            .testTag("document_audio_speed_button"),
                    ) {
                        Text(
                            text = speedLabel,
                            style = MaterialTheme.typography.labelMedium,
                            color = contentCs.primary,
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(density.listSpacing, Alignment.CenterHorizontally),
                ) {
                    ThemedIconButton(
                        onClick = onPreviousParagraph,
                        enabled = isThisDocumentActive && state.canSkipPrevious,
                        minSize = 48.dp,
                        modifier = Modifier.testTag("document_audio_prev_button"),
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.Media.SkipPrevious,
                            contentDescription = prevCd,
                            modifier = Modifier.size(24.dp),
                        )
                    }

                    ThemedIconButton(
                        onClick = onPlayPause,
                        enabled = totalParagraphs > 0,
                        minSize = 48.dp,
                        colors = IconButtonDefaults.iconButtonColors(
                            containerColor = contentCs.primaryContainer,
                            contentColor = contentCs.onPrimaryContainer,
                            disabledContainerColor = contentCs.surfaceContainerHighest,
                            disabledContentColor = contentCs.onSurfaceVariant,
                        ),
                        modifier = Modifier
                            .size(48.dp)
                            .clip(look.badgeShape)
                            .background(contentCs.primaryContainer, look.badgeShape)
                            .testTag("document_audio_play_pause_button"),
                    ) {
                        Icon(
                            imageVector = if (isThisDocumentPlaying) LinkpointIcons.Media.Pause else LinkpointIcons.Media.Play,
                            contentDescription = playPauseCd,
                            modifier = Modifier.size(26.dp),
                        )
                    }

                    ThemedIconButton(
                        onClick = onNextParagraph,
                        enabled = isThisDocumentActive && state.canSkipNext,
                        minSize = 48.dp,
                        modifier = Modifier.testTag("document_audio_next_button"),
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.Media.SkipNext,
                            contentDescription = nextCd,
                            modifier = Modifier.size(24.dp),
                        )
                    }

                    ThemedIconButton(
                        onClick = onStop,
                        enabled = isThisDocumentActive,
                        minSize = 48.dp,
                        modifier = Modifier.testTag("document_audio_stop_button"),
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.Media.Stop,
                            contentDescription = stopCd,
                            modifier = Modifier.size(22.dp),
                        )
                    }
                }
            }
        }

        DocumentAudioDegradedEngineNotice(
            engineStatus = state.engineStatus,
            missingLocaleTag = state.missingLocaleTag,
            showNotice = isThisDocumentActive || state.status == DocumentAudioPlaybackStatus.ERROR || state.isEngineDegraded,
        )
    }
}

/**
 * Paragraph block rendered inside `NotecardReaderBottomSheet`. When [isActiveParagraph] is true,
 * wraps the paragraph in a tonal card with a left primary-container accent bar matching the
 * approved Stitch design mockup.
 */
@Composable
fun DocumentAudioParagraphBlock(
    index: Int,
    text: String,
    isActiveParagraph: Boolean,
    isPastParagraph: Boolean,
    textStyle: TextStyle,
    modifier: Modifier = Modifier,
    highlightedText: AnnotatedString? = null,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    if (isActiveParagraph) {
        val density = LocalLinkpointDensity.current
        ThemedSurface(
            role = ThemedSurfaceRole.CARD,
            shape = look.cardShape,
            containerColor = cs.surfaceContainerHigh,
            modifier = modifier
                .fillMaxWidth()
                .testTag("notecard_paragraph_active_$index"),
        ) {
            val contentCs = MaterialTheme.colorScheme
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(IntrinsicSize.Min),
            ) {
                Box(
                    modifier = Modifier
                        .width(4.dp)
                        .fillMaxHeight()
                        .background(
                            color = contentCs.primaryContainer,
                            shape = look.progressTrackShape,
                        ),
                )
                if (highlightedText != null) {
                    Text(
                        text = highlightedText,
                        style = textStyle,
                        color = contentCs.onSurface,
                        modifier = Modifier
                            .weight(1f)
                            .padding(
                                horizontal = resolveThemedCardRuleAwareHorizontalPadding(
                                    look = LocalLinkpointLook.current,
                                    defaultHorizontal = density.cardPadding,
                                ),
                                vertical = density.cardPadding,
                            )
                            .testTag("notecard_paragraph_$index"),
                    )
                } else {
                    Text(
                        text = text,
                        style = textStyle,
                        color = contentCs.onSurface,
                        modifier = Modifier
                            .weight(1f)
                            .padding(
                                horizontal = resolveThemedCardRuleAwareHorizontalPadding(
                                    look = LocalLinkpointLook.current,
                                    defaultHorizontal = density.cardPadding,
                                ),
                                vertical = density.cardPadding,
                            )
                            .testTag("notecard_paragraph_$index"),
                    )
                }
            }
        }
    } else {
        if (highlightedText != null) {
            Text(
                text = highlightedText,
                style = textStyle,
                color = if (isPastParagraph) cs.onSurfaceVariant else cs.onSurface,
                modifier = modifier
                    .fillMaxWidth()
                    .testTag("notecard_paragraph_$index"),
            )
        } else {
            Text(
                text = text,
                style = textStyle,
                color = if (isPastParagraph) cs.onSurfaceVariant else cs.onSurface,
                modifier = modifier
                    .fillMaxWidth()
                    .testTag("notecard_paragraph_$index"),
            )
        }
    }
}

/**
 * Inline degraded TTS notice shown when the system TTS engine is `UNAVAILABLE` or when a requested
 * language pack is missing (`LANGUAGE_MISSING`).
 */
@Composable
fun DocumentAudioDegradedEngineNotice(
    engineStatus: SpokenReadoutEngineStatus,
    missingLocaleTag: String?,
    showNotice: Boolean,
    modifier: Modifier = Modifier,
) {
    if (!showNotice) return
    val message = when {
        engineStatus == SpokenReadoutEngineStatus.UNAVAILABLE ->
            stringResource(UiComponentsR.string.document_audio_tts_unavailable_notice)

        engineStatus == SpokenReadoutEngineStatus.LANGUAGE_MISSING || !missingLocaleTag.isNullOrBlank() ->
            stringResource(
                UiComponentsR.string.document_audio_tts_language_missing_notice,
                missingLocaleTag?.takeIf { it.isNotBlank() } ?: Locale.getDefault().toLanguageTag(),
            )

        else -> null
    } ?: return

    ThemedInlineStatusBanner(
        message = message,
        tone = if (engineStatus == SpokenReadoutEngineStatus.UNAVAILABLE) {
            StatusBadgeTone.ERROR
        } else {
            StatusBadgeTone.WARNING
        },
        textStyle = MaterialTheme.typography.bodySmall,
        liveRegionMode = LiveRegionMode.Polite,
        modifier = modifier
            .fillMaxWidth()
            .testTag("document_audio_degraded_notice"),
    )
}

/**
 * Persistent compact mini-player bar shown across the viewer shell while a notecard or group
 * notice continues playing outside its reader sheet.
 *
 * Displays document title, paragraph progress, Play/Pause, Next Paragraph, and Close actions,
 * with every interactive control meeting the `>= 48.dp` touch target height guardrail.
 */
@Composable
fun DocumentAudioMiniPlayerBar(
    state: DocumentAudioReaderState,
    onPlayPause: () -> Unit,
    onNextParagraph: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    clampToBookLeadingPane: Boolean = true,
    bookLeadingPaneWidthDpOverride: Dp? = null,
    applyBottomSystemBarPadding: Boolean = false,
) {
    if (!state.isActive) return
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val density = LocalLinkpointDensity.current
    val windowWidthDp = rememberWindowWidthDp()
    val resolvedBookLeadingPaneWidthDp = when {
        !clampToBookLeadingPane -> null
        bookLeadingPaneWidthDpOverride != null -> bookLeadingPaneWidthDpOverride.coerceAtLeast(0.dp)
        else -> rememberBookLeadingPaneWidthDp(viewportWidthDp = windowWidthDp)
    }

    val miniPlayerCd = stringResource(UiComponentsR.string.document_audio_mini_player_cd)
    val playPauseCd = stringResource(
        if (state.isPlaying) UiComponentsR.string.document_audio_pause_cd else UiComponentsR.string.document_audio_play_cd,
    )
    val nextCd = stringResource(UiComponentsR.string.document_audio_next_paragraph_cd)
    val closeCd = stringResource(UiComponentsR.string.document_audio_close_cd)
    val paragraphNumber = if (state.paragraphCount > 0) {
        (state.currentParagraphIndex + 1).coerceIn(1, state.paragraphCount)
    } else {
        0
    }
    val progressLabel = if (state.paragraphCount > 0) {
        if (state.isPaused) {
            stringResource(ViewerResourceBridge.stringResByName("document_audio_paused_status"), paragraphNumber, state.paragraphCount)
        } else {
            stringResource(UiComponentsR.string.document_audio_paragraph_progress, paragraphNumber, state.paragraphCount)
        }
    } else {
        stringResource(UiComponentsR.string.document_audio_listen_ready)
    }

    val bottomSystemBarPaddingModifier = if (applyBottomSystemBarPadding) {
        Modifier.safeAreaChromePadding(WindowInsetsSides.Bottom)
    } else {
        Modifier
    }

    val miniPlayerSurface: @Composable (Modifier) -> Unit = { surfaceModifier ->
        ThemedSurface(
            role = ThemedSurfaceRole.CARD,
            shape = look.cardShape,
            containerColor = cs.surfaceContainerHigh,
            modifier = surfaceModifier
                .then(bottomSystemBarPaddingModifier)
                .padding(horizontal = density.cardPadding, vertical = density.microSpacing)
                .semantics { contentDescription = miniPlayerCd }
                .testTag("document_audio_mini_player_bar"),
        ) {
            val contentCs = MaterialTheme.colorScheme
            AdaptiveContentActionRow(
                contentPadding = PaddingValues(
                    start = resolveThemedCardRuleAwareHorizontalPadding(
                        look = LocalLinkpointLook.current,
                        defaultHorizontal = density.cardPadding,
                    ),
                    end = density.microSpacing,
                    top = density.microSpacing,
                    bottom = density.microSpacing,
                ),
                horizontalSpacing = density.compactSpacing,
                verticalSpacing = density.microSpacing,
                content = {
                    Icon(
                        imageVector = LinkpointIcons.Media.VolumeOn,
                        contentDescription = null,
                        tint = contentCs.primary,
                        modifier = Modifier.size(20.dp),
                    )
                    Spacer(Modifier.width(density.compactSpacing))
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(density.microSpacing),
                    ) {
                        Text(
                            text = state.title.ifBlank { stringResource(UiComponentsR.string.document_audio_listen_ready) },
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = contentCs.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.testTag("document_audio_mini_title"),
                        )
                        Text(
                            text = progressLabel,
                            style = MaterialTheme.typography.labelSmall,
                            color = contentCs.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.testTag("document_audio_mini_progress"),
                        )
                    }
                },
                actions = {
                    ThemedIconButton(
                        onClick = onPlayPause,
                        minSize = 48.dp,
                        modifier = Modifier.testTag("document_audio_mini_play_pause"),
                    ) {
                        Icon(
                            imageVector = if (state.isPlaying) LinkpointIcons.Media.Pause else LinkpointIcons.Media.Play,
                            contentDescription = playPauseCd,
                            tint = contentCs.primary,
                            modifier = Modifier.size(24.dp),
                        )
                    }
                    ThemedIconButton(
                        onClick = onNextParagraph,
                        enabled = state.canSkipNext,
                        minSize = 48.dp,
                        modifier = Modifier.testTag("document_audio_mini_next"),
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.Media.SkipNext,
                            contentDescription = nextCd,
                            modifier = Modifier.size(22.dp),
                        )
                    }
                    ThemedIconButton(
                        onClick = onClose,
                        minSize = 48.dp,
                        modifier = Modifier.testTag("document_audio_mini_close"),
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.Action.Close,
                            contentDescription = closeCd,
                            modifier = Modifier.size(22.dp),
                        )
                    }
                },
            )
        }
    }
    if (resolvedBookLeadingPaneWidthDp != null) {
        Box(
            modifier = modifier.fillMaxWidth(),
            contentAlignment = Alignment.BottomStart,
        ) {
            miniPlayerSurface(
                Modifier
                    .widthIn(max = resolvedBookLeadingPaneWidthDp)
                    .fillMaxWidth(),
            )
        }
    } else {
        miniPlayerSurface(modifier.fillMaxWidth())
    }
}
