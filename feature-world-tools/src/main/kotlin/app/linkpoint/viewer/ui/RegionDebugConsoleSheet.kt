package app.linkpoint.viewer.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.RegionDebugConsoleCapability
import app.linkpoint.core.model.RegionDebugConsoleEntry
import app.linkpoint.core.model.RegionDebugConsoleEntryKind
import app.linkpoint.core.model.RegionDebugConsoleError
import app.linkpoint.core.model.RegionDebugConsoleState
import app.linkpoint.core.net.Caps
import app.linkpoint.viewer.PrivacyShieldPolicy
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.ui.components.AccessibleAutoDismissEffect
import app.linkpoint.viewer.ui.components.AdaptiveSheetArchetype
import app.linkpoint.viewer.ui.components.CapabilityTechnicalDetailsDisclosure
import app.linkpoint.viewer.ui.components.CompactChromeAdaptiveList
import app.linkpoint.viewer.ui.components.LocalCompactChromeUnifiedScroll
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.MovableFocusController
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedBottomSheet
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedDividerStyle
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.ThemedStatusBadge
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.clampHeightBoundsToViewport
import app.linkpoint.viewer.ui.components.linkpointAssertiveAlert
import app.linkpoint.viewer.ui.components.linkpointHeading
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.viewer.ui.components.rememberMovableSlot
import app.linkpoint.viewer.ui.components.rememberThemedControlStateTokens
import app.linkpoint.viewer.ui.components.viewportBoundedHeightIn
import kotlinx.coroutines.launch
import java.time.ZoneId
import java.util.Locale
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

val REGION_DEBUG_QUICK_COMMANDS: List<String> = listOf(
    "help",
    "get region_info",
    "get top_scripts",
    "get top_colliders",
)

fun resolveActiveSimConsoleCapability(caps: Map<String, String>): RegionDebugConsoleCapability = when {
    !caps[Caps.CAP_SIM_CONSOLE_ASYNC].isNullOrBlank() -> RegionDebugConsoleCapability.SIM_CONSOLE_ASYNC
    !caps[Caps.CAP_SIM_CONSOLE].isNullOrBlank() -> RegionDebugConsoleCapability.SIM_CONSOLE
    else -> RegionDebugConsoleCapability.NONE
}

fun formatRegionDebugConsoleTimestamp(
    timestampMs: Long,
    zoneId: ZoneId = ZoneId.systemDefault(),
    locale: Locale = Locale.getDefault(),
): String = LocaleFormatters.formatLocalizedTime(
    timestampMs = timestampMs,
    zoneId = zoneId,
    locale = locale,
)

fun resolveRegionDebugConsoleRegionName(
    rawRegionName: String?,
    hideLocation: Boolean,
    unknownRegionLabel: String,
    hiddenLocationLabel: String = PrivacyShieldPolicy.DEFAULT_HIDDEN_LOCATION,
): String {
    val clean = rawRegionName?.trim()?.takeIf { it.isNotEmpty() } ?: return unknownRegionLabel
    return PrivacyShieldPolicy.redactRegionOrParcelLabel(
        rawLabel = clean,
        hideLocation = hideLocation,
        hiddenFallback = hiddenLocationLabel,
    )
}

fun formatRegionDebugConsoleCopyPayload(
    context: Context,
    entries: List<RegionDebugConsoleEntry>,
    zoneId: ZoneId = ZoneId.systemDefault(),
    locale: Locale = Locale.getDefault(),
    hideLocation: Boolean = false,
): String = entries.joinToString("\n") { entry ->
    val ts = formatRegionDebugConsoleTimestamp(entry.timestampMs, zoneId, locale)
    when (entry.kind) {
        RegionDebugConsoleEntryKind.COMMAND -> "$ts > ${entry.text}"

        RegionDebugConsoleEntryKind.RESPONSE -> entry.text

        RegionDebugConsoleEntryKind.ERROR -> context.getString(
            ViewerResourceBridge.stringResByName("region_debug_console_copy_error_line", "[%1\$s] ERROR: %2\$s"),
            ts,
            (entry.errorReason ?: RegionDebugConsoleError.Unknown).formatLocalized(context),
        )

        RegionDebugConsoleEntryKind.REGION_DIVIDER -> context.getString(
            ViewerResourceBridge.stringResByName("region_debug_console_copy_region_divider", "— Entered %1\$s —"),
            PrivacyShieldPolicy.redactRegionOrParcelLabel(
                rawLabel = entry.text,
                hideLocation = hideLocation,
                hiddenFallback = context.getString(ViewerResourceBridge.stringResByName("shell_root_location_hidden", "Location Hidden")),
            ),
        )
    }
}

/**
 * Full-height mobile Region Debug Console sheet bound to [ViewerHost.session].
 *
 * Reachable from both `EstateDebugTabContent` and `DeveloperSettingsScreen`, sharing a single
 * bounded, region-scoped transcript and command history on `ViewerSession`.
 */
@Composable
fun RegionDebugConsoleHostSheet(
    host: ViewerHost,
    onDismiss: () -> Unit,
    onCopyText: ((String) -> Unit)? = null,
) {
    val connectionState by host.session.state.collectAsStateWithLifecycle()
    val region by host.session.region.collectAsStateWithLifecycle()
    val caps by host.session.capabilities.collectAsStateWithLifecycle()
    val consoleState by host.session.regionDebugConsoleState.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()

    val privacyPolicy = LocalDisplayPrivacyPolicy.current
    val isConnected = connectionState == ConnectionState.CONNECTED
    val canManageEstate = host.session.canManageEstate(region)
    val activeCapability = remember(caps) { resolveActiveSimConsoleCapability(caps) }

    RegionDebugConsoleSheet(
        state = consoleState,
        regionName = region?.name ?: consoleState.regionName,
        isConnected = isConnected,
        canManageEstate = canManageEstate,
        capability = activeCapability,
        onSendCommand = { command ->
            scope.launch {
                val _ = host.session.sendRegionDebugConsoleCommand(command)
            }
        },
        onClear = { host.session.clearRegionDebugConsole() },
        onDismiss = onDismiss,
        onCopyText = onCopyText,
        hideLocation = privacyPolicy.hideLocation,
    )
}

/**
 * Interactive Region Debug Console modal sheet modeled on desktop `LLFloaterRegionDebugConsole`
 * and Linkpoint's `ScriptDebugConsoleSheet`.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RegionDebugConsoleSheet(
    state: RegionDebugConsoleState,
    regionName: String?,
    isConnected: Boolean,
    canManageEstate: Boolean,
    capability: RegionDebugConsoleCapability,
    onSendCommand: (String) -> Unit,
    onClear: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    onCopyText: ((String) -> Unit)? = null,
    hideLocation: Boolean = LocalDisplayPrivacyPolicy.current.hideLocation,
) {
    val lp = LocalLinkpoint.current
    val look = LocalLinkpointLook.current
    val density = LocalLinkpointDensity.current
    val context = LocalContext.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val listState = rememberLazyListState()
    val activeLocaleTags = LocalConfiguration.current.locales.toLanguageTags()

    val canSubmit = isConnected && canManageEstate && capability != RegionDebugConsoleCapability.NONE
    val unavailableReason: String? = when {
        !isConnected -> stringResource(FeatureWorldToolsR.string.region_debug_console_unavailable_disconnected)
        !canManageEstate -> stringResource(FeatureWorldToolsR.string.region_debug_console_unavailable_permissions)
        capability == RegionDebugConsoleCapability.NONE -> stringResource(FeatureWorldToolsR.string.region_debug_console_unavailable_capability)
        else -> null
    }

    val hiddenLocationLabel = stringResource(ViewerResourceBridge.stringResByName("shell_root_location_hidden", "Location Hidden"))
    val regionLabel = resolveRegionDebugConsoleRegionName(
        rawRegionName = regionName,
        hideLocation = hideLocation,
        unknownRegionLabel = stringResource(FeatureWorldToolsR.string.region_debug_console_unknown_region),
        hiddenLocationLabel = hiddenLocationLabel,
    )
    val capabilityLabel = capability.capabilityName ?: stringResource(FeatureWorldToolsR.string.region_debug_console_capability_unavailable)
    val subtitleText = stringResource(FeatureWorldToolsR.string.region_debug_console_subtitle_format, regionLabel, capabilityLabel)

    var commandInput by remember { mutableStateOf("") }
    var historyIndex by remember(state.commandHistory.size) { mutableIntStateOf(state.commandHistory.size) }
    var copiedFeedback by remember { mutableStateOf(false) }

    AccessibleAutoDismissEffect(
        key = copiedFeedback,
        active = copiedFeedback,
        baseTimeoutMs = 2_000L,
        containsText = true,
        containsControls = false,
        onDismiss = { copiedFeedback = false },
    )

    val copyToClipboard: (String) -> Unit = { payload ->
        if (onCopyText != null) {
            onCopyText(payload)
        } else {
            val cm = context.getSystemService(ClipboardManager::class.java)
            cm?.setPrimaryClip(
                ClipData.newPlainText(
                    context.getString(FeatureWorldToolsR.string.region_debug_console_clipboard_label),
                    payload,
                ),
            )
        }
        copiedFeedback = true
    }

    val submitCommand: () -> Unit = {
        val trimmed = commandInput.trim()
        if (canSubmit && trimmed.isNotEmpty()) {
            onSendCommand(trimmed)
            commandInput = ""
            historyIndex = state.commandHistory.size + 1
        }
    }

    val footerMonoStyle = MaterialTheme.typography.bodySmall.copy(
        fontFamily = look.monoFontFamily,
    )
    val isCompactViewport = rememberIsCompactViewport()

    ThemedBottomSheet(
        onDismissRequest = onDismiss,
        title = stringResource(FeatureWorldToolsR.string.region_debug_console_title),
        subtitle = subtitleText,
        sheetState = sheetState,
        onClose = onDismiss,
        closeTestTag = "region_debug_console_close_button",
        enableReaderTypographyToggle = true,
        scrollableBody = false,
        // Reserve covers fixed body content above the transcript (48dp quick
        // chips + list spacing + panel body padding, plus the optional
        // unavailable banner) so chrome unpins into unified scroll before
        // the transcript LazyColumn crushes below the 72dp primary-scroll
        // minimum (overlay matrix: 63/67/46dp at reserve 56dp). Same
        // reserve as ChatEmojiPickerSheet's EMOJI_PICKER_HEADER_RESERVE.
        compactBodyHeaderReserve = 124.dp * currentEffectiveFontScale().coerceAtLeast(1f),
        archetype = AdaptiveSheetArchetype.CONTENT_READER,
        modifier = modifier.testTag("region_debug_console_sheet"),
        headerActions = {
            val contentCs = MaterialTheme.colorScheme
            val stateTokens = rememberThemedControlStateTokens()
            val hasEntries = state.entries.isNotEmpty()
            ThemedIconButton(
                onClick = {
                    copyToClipboard(
                        formatRegionDebugConsoleCopyPayload(
                            context = context,
                            entries = state.entries,
                            hideLocation = hideLocation,
                        ),
                    )
                },
                enabled = hasEntries,
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag("region_debug_console_copy_button"),
            ) {
                Icon(
                    imageVector = LinkpointIcons.Action.Copy,
                    contentDescription = stringResource(FeatureWorldToolsR.string.region_debug_console_copy_cd),
                    tint = if (hasEntries) contentCs.onSurfaceVariant else stateTokens.iconButtonDisabledContentColor,
                )
            }
            ThemedIconButton(
                onClick = onClear,
                enabled = hasEntries,
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag("region_debug_console_clear_button"),
            ) {
                Icon(
                    imageVector = LinkpointIcons.Action.ClearCache,
                    contentDescription = stringResource(FeatureWorldToolsR.string.region_debug_console_clear_cd),
                    tint = if (hasEntries) contentCs.onSurfaceVariant else stateTokens.iconButtonDisabledContentColor,
                )
            }
        },
        footer = {
            val frostedCs = MaterialTheme.colorScheme
            ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
            val hasHistory = canSubmit && state.commandHistory.isNotEmpty()
            val stateTokens = rememberThemedControlStateTokens()
            val historyPrevButton: @Composable () -> Unit = {
                ThemedIconButton(
                    onClick = {
                        if (state.commandHistory.isNotEmpty()) {
                            val nextIdx = (historyIndex - 1).coerceAtLeast(0)
                            historyIndex = nextIdx
                            commandInput = state.commandHistory[nextIdx]
                        }
                    },
                    enabled = hasHistory,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("region_debug_console_history_prev"),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Nav.ChevronUp,
                        contentDescription = stringResource(FeatureWorldToolsR.string.region_debug_console_history_prev_cd),
                        tint = if (hasHistory) frostedCs.onSurfaceVariant else stateTokens.iconButtonDisabledContentColor,
                    )
                }
            }
            val historyNextButton: @Composable () -> Unit = {
                ThemedIconButton(
                    onClick = {
                        if (state.commandHistory.isNotEmpty()) {
                            val nextIdx = (historyIndex + 1).coerceAtMost(state.commandHistory.size)
                            historyIndex = nextIdx
                            commandInput = if (nextIdx < state.commandHistory.size) {
                                state.commandHistory[nextIdx]
                            } else {
                                ""
                            }
                        }
                    },
                    enabled = hasHistory,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("region_debug_console_history_next"),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Nav.ChevronDown,
                        contentDescription = stringResource(FeatureWorldToolsR.string.region_debug_console_history_next_cd),
                        tint = if (hasHistory) frostedCs.onSurfaceVariant else stateTokens.iconButtonDisabledContentColor,
                    )
                }
            }
            val commandFocusController = remember { MovableFocusController(null) }
            val commandField = rememberMovableSlot(focusController = commandFocusController) { fieldModifier ->
                ThemedTextField(
                    value = commandInput,
                    onValueChange = { commandInput = it },
                    enabled = canSubmit,
                    singleLine = true,
                    textStyle = footerMonoStyle.copy(color = frostedCs.onSurface),
                    placeholder = {
                        Text(
                            text = stringResource(FeatureWorldToolsR.string.region_debug_console_input_placeholder),
                            style = footerMonoStyle,
                            color = frostedCs.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    keyboardOptions = KeyboardOptions(
                        autoCorrectEnabled = false,
                        imeAction = ImeAction.Send,
                    ),
                    keyboardActions = KeyboardActions(
                        onSend = { submitCommand() },
                    ),
                    accessibilityLabel = stringResource(FeatureWorldToolsR.string.region_debug_console_input_cd),
                    modifier = fieldModifier
                        .heightIn(min = 48.dp)
                        .testTag("region_debug_console_input"),
                )
            }
            val sendButton: @Composable () -> Unit = {
                ThemedButton(
                    onClick = submitCommand,
                    enabled = canSubmit && commandInput.isNotBlank(),
                    variant = ThemedButtonVariant.PRIMARY,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("region_debug_console_send_button"),
                ) {
                    Text(stringResource(FeatureWorldToolsR.string.region_debug_console_send))
                }
            }
            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(
                        horizontal = density.listSpacing,
                        vertical = if (isCompactViewport) density.microSpacing else density.compactSpacing,
                    ),
            ) {
                val useCompactTwoRowFooter = rememberShouldUseCompactHeaderLayout(
                    containerWidth = maxWidth,
                    minExpandedWidth = 380.dp,
                    collapseFontScale = 1.3f,
                )
                commandFocusController.onTransitionKey(useCompactTwoRowFooter)
                if (useCompactTwoRowFooter) {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(density.microSpacing),
                    ) {
                        commandField(Modifier.fillMaxWidth())
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(density.microSpacing),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            historyPrevButton()
                            historyNextButton()
                            Spacer(modifier = Modifier.weight(1f))
                            sendButton()
                        }
                    }
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(density.microSpacing),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        historyPrevButton()
                        historyNextButton()
                        commandField(Modifier.weight(1f))
                        sendButton()
                    }
                }
            }
        },
    ) {
        val innerCs = MaterialTheme.colorScheme
        val bodyMonoStyle = MaterialTheme.typography.bodySmall.copy(
            fontFamily = look.monoFontFamily,
        )
        val unifiedScroll = LocalCompactChromeUnifiedScroll.current
        val windowHeight = rememberWindowHeightDp()
        LaunchedEffect(state.entries.size, unifiedScroll) {
            if (!unifiedScroll && state.entries.isNotEmpty()) {
                listState.animateScrollToItem(state.entries.lastIndex)
            }
        }
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .then(if (unifiedScroll) Modifier else Modifier.weight(1f, fill = true)),
            verticalArrangement = Arrangement.spacedBy(density.listSpacing),
        ) {
            if (unavailableReason != null) {
                val showCapabilityDetails = isConnected && canManageEstate && capability == RegionDebugConsoleCapability.NONE
                ThemedInlineStatusBanner(
                    message = unavailableReason,
                    tone = StatusBadgeTone.NEUTRAL,
                    icon = null,
                    bottomAction = if (showCapabilityDetails) {
                        {
                            CapabilityTechnicalDetailsDisclosure(
                                missingCapability = "SimConsoleAsync / SimConsole",
                                testTagPrefix = "region_debug_console_capability_details",
                            )
                        }
                    } else {
                        null
                    },
                    modifier = Modifier.testTag("region_debug_console_unavailable_banner"),
                )
            }

            BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                val chipMaxWidth = maxWidth
                LazyRow(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("region_debug_console_quick_chips"),
                    horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    items(REGION_DEBUG_QUICK_COMMANDS, key = { it }) { cmd ->
                        val chipCd = stringResource(FeatureWorldToolsR.string.region_debug_console_quick_chip_cd, cmd)
                        ThemedButton(
                            onClick = {
                                commandInput = cmd
                                historyIndex = state.commandHistory.size
                            },
                            enabled = canSubmit,
                            variant = ThemedButtonVariant.OUTLINED,
                            modifier = Modifier
                                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                .widthIn(max = chipMaxWidth)
                                .semantics { contentDescription = chipCd }
                                .testTag("region_debug_console_chip_${cmd.replace(' ', '_')}"),
                        ) {
                            Text(
                                text = cmd,
                                style = MaterialTheme.typography.labelMedium.copy(fontFamily = look.monoFontFamily),
                            )
                        }
                    }
                }
            }

            if (copiedFeedback) {
                Text(
                    text = stringResource(ViewerResourceBridge.stringResByName("region_debug_console_copied_feedback", "Console output copied to clipboard.")),
                    style = MaterialTheme.typography.labelMedium,
                    color = lp.ok,
                    modifier = Modifier
                        .linkpointPoliteStatus()
                        .testTag("region_debug_console_copied_feedback"),
                )
            }

            val latestEntryId = state.entries.lastOrNull()?.id
            val transcriptContent: @Composable (Modifier) -> Unit = { surfaceModifier ->
                ThemedSurface(
                    containerColor = innerCs.surfaceContainerLowest,
                    modifier = surfaceModifier.testTag("region_debug_console_transcript"),
                ) {
                    SelectionContainer {
                        CompactChromeAdaptiveList(
                            items = state.entries,
                            state = listState,
                            modifier = Modifier.fillMaxWidth(),
                            contentPadding = PaddingValues(density.cardPadding),
                            verticalArrangement = Arrangement.spacedBy(density.microSpacing),
                            key = { it.id },
                            emptyContent = {
                                Text(
                                    text = stringResource(FeatureWorldToolsR.string.region_debug_console_empty_hint),
                                    style = bodyMonoStyle,
                                    color = innerCs.onSurfaceVariant,
                                    modifier = Modifier.testTag("region_debug_console_empty_state"),
                                )
                            },
                        ) { entry ->
                            val ts = remember(entry.timestampMs, activeLocaleTags) {
                                formatRegionDebugConsoleTimestamp(entry.timestampMs)
                            }
                            when (entry.kind) {
                                RegionDebugConsoleEntryKind.COMMAND -> {
                                    val promptLine = buildAnnotatedString {
                                        withStyle(SpanStyle(color = innerCs.onSurfaceVariant)) {
                                            append(ts)
                                        }
                                        append(" ")
                                        withStyle(SpanStyle(color = innerCs.primary, fontWeight = FontWeight.Medium)) {
                                            append(">")
                                        }
                                        append(" ")
                                        withStyle(SpanStyle(color = innerCs.onSurface)) {
                                            append(entry.text)
                                        }
                                    }
                                    Text(
                                        text = promptLine,
                                        style = bodyMonoStyle,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(top = density.microSpacing)
                                            .testTag("region_debug_console_entry_${entry.id}"),
                                    )
                                }

                                RegionDebugConsoleEntryKind.RESPONSE -> {
                                    Text(
                                        text = entry.text,
                                        style = bodyMonoStyle,
                                        color = innerCs.onSurface,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .then(
                                                if (entry.id == latestEntryId) {
                                                    Modifier.linkpointPoliteStatus()
                                                } else {
                                                    Modifier
                                                },
                                            )
                                            .testTag("region_debug_console_entry_${entry.id}"),
                                    )
                                }

                                RegionDebugConsoleEntryKind.ERROR -> {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .then(
                                                if (entry.id == latestEntryId) {
                                                    Modifier.linkpointAssertiveAlert()
                                                } else {
                                                    Modifier
                                                },
                                            )
                                            .testTag("region_debug_console_entry_${entry.id}"),
                                        horizontalArrangement = Arrangement.spacedBy(density.compactSpacing),
                                        verticalAlignment = Alignment.Top,
                                    ) {
                                        ThemedStatusBadge(
                                            label = stringResource(ViewerResourceBridge.stringResByName("region_debug_console_error_badge", "ERROR")),
                                            icon = LinkpointIcons.Status.ErrorOutline,
                                            tone = StatusBadgeTone.ERROR,
                                            surface = innerCs.surfaceContainerLowest,
                                            modifier = Modifier.testTag("region_debug_console_error_badge_${entry.id}"),
                                        )
                                        Text(
                                            text = (entry.errorReason ?: RegionDebugConsoleError.Unknown).formatLocalized(),
                                            style = bodyMonoStyle,
                                            color = innerCs.error,
                                            modifier = Modifier.weight(1f),
                                        )
                                    }
                                }

                                RegionDebugConsoleEntryKind.REGION_DIVIDER -> {
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(vertical = density.compactSpacing)
                                            .testTag("region_debug_console_entry_${entry.id}"),
                                        verticalArrangement = Arrangement.spacedBy(density.microSpacing),
                                    ) {
                                        ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
                                        Text(
                                            text = stringResource(
                                                FeatureWorldToolsR.string.region_debug_console_region_divider,
                                                PrivacyShieldPolicy.redactRegionOrParcelLabel(
                                                    rawLabel = entry.text,
                                                    hideLocation = hideLocation,
                                                    hiddenFallback = hiddenLocationLabel,
                                                ),
                                            ),
                                            style = MaterialTheme.typography.labelSmall.copy(
                                                fontFamily = look.monoFontFamily,
                                            ),
                                            color = innerCs.onSurfaceVariant,
                                            modifier = Modifier.linkpointHeading(),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxWidth()
                    .then(if (unifiedScroll) Modifier else Modifier.weight(1f, fill = true)),
            ) {
                val transcriptModifier = if (unifiedScroll) {
                    val clampedMin = clampHeightBoundsToViewport(
                        availableMaxHeight = windowHeight,
                        minHeight = 120.dp,
                    ).first
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = maxOf(clampedMin, 72.dp))
                } else {
                    Modifier
                        .fillMaxWidth()
                        .viewportBoundedHeightIn(
                            availableMaxHeight = maxHeight,
                            minHeight = 220.dp,
                        )
                }
                transcriptContent(transcriptModifier)
            }
        }
    }
}
