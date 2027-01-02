package app.linkpoint.viewer.ui

import android.content.Context
import android.content.Intent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import app.linkpoint.core.lsl.LslPreprocessorConfig
import app.linkpoint.core.script.ScriptEditorTypography
import app.linkpoint.core.script.ScriptLintDiagnostic
import app.linkpoint.core.script.ScriptLintSeverity
import app.linkpoint.core.script.ScriptWikiHelpLinks
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.theme.effectiveFontScale
import app.linkpoint.viewer.ui.components.AdaptiveContentActionRow
import app.linkpoint.viewer.ui.components.ConfirmDestructiveDialog
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedDividerStyle
import app.linkpoint.viewer.ui.components.ThemedDropdownMenu
import app.linkpoint.viewer.ui.components.ThemedDropdownMenuItem
import app.linkpoint.viewer.ui.components.ThemedFilledTonalIconButton
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedInlineStatusText
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.rememberEffectiveLinkpointMotion
import app.linkpoint.viewer.ui.components.rememberMovableSlot
import app.linkpoint.viewer.ui.components.themedAudioClickable
import app.linkpoint.viewer.ui.components.worldTextInputFocus
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

val LSL_FIND_ROW_STACK_THRESHOLD_DP = 480.dp
val LSL_REPLACE_ROW_STACK_THRESHOLD_DP = 400.dp
const val LSL_SEARCH_BAR_STACK_FONT_SCALE = 1.15f

fun shouldStackLslFindRow(
    innerWidth: Dp,
    fontScale: Float,
    largeTypeEnabled: Boolean = false,
): Boolean = innerWidth < LSL_FIND_ROW_STACK_THRESHOLD_DP ||
    effectiveFontScale(fontScale, largeTypeEnabled) > LSL_SEARCH_BAR_STACK_FONT_SCALE

fun shouldStackLslReplaceRow(
    innerWidth: Dp,
    fontScale: Float,
    largeTypeEnabled: Boolean = false,
): Boolean = innerWidth < LSL_REPLACE_ROW_STACK_THRESHOLD_DP ||
    effectiveFontScale(fontScale, largeTypeEnabled) > LSL_SEARCH_BAR_STACK_FONT_SCALE

@Composable
fun LslSearchAndReplaceToolbar(
    host: ViewerHost,
    readOnly: Boolean,
    searchQuery: String,
    onSearchQueryChange: (String) -> Unit,
    matchCase: Boolean,
    onToggleMatchCase: () -> Unit,
    resolvedMatchIndex: Int,
    matchCount: Int,
    onPrevMatch: () -> Unit,
    onNextMatch: () -> Unit,
    showReplaceRow: Boolean,
    onToggleReplaceRow: () -> Unit,
    onCloseSearch: () -> Unit,
    replaceQuery: String,
    onReplaceQueryChange: (String) -> Unit,
    onReplaceCurrent: () -> Unit,
    onReplaceAll: () -> Unit,
    goToLineInput: String,
    onGoToLineInputChange: (String) -> Unit,
    onGoToLine: () -> Unit,
    findFocusRequestToken: Int = 0,
) {
    val cs = MaterialTheme.colorScheme
    BoxWithConstraints(
        modifier = Modifier
            .fillMaxWidth()
            .background(cs.surfaceContainerLow)
            .padding(horizontal = LocalLinkpointDensity.current.listSpacing, vertical = LocalLinkpointDensity.current.compactSpacing)
            .testTag("lsl_search_toolbar"),
    ) {
        val fontScale = currentEffectiveFontScale()
        val stackFindRow = shouldStackLslFindRow(innerWidth = maxWidth, fontScale = fontScale)
        val stackReplaceRow = shouldStackLslReplaceRow(innerWidth = maxWidth, fontScale = fontScale)

        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
        ) {
            LslFindSection(
                host = host,
                stackRow = stackFindRow,
                readOnly = readOnly,
                searchQuery = searchQuery,
                onSearchQueryChange = onSearchQueryChange,
                matchCase = matchCase,
                onToggleMatchCase = onToggleMatchCase,
                resolvedMatchIndex = resolvedMatchIndex,
                matchCount = matchCount,
                onPrevMatch = onPrevMatch,
                onNextMatch = onNextMatch,
                showReplaceRow = showReplaceRow,
                onToggleReplaceRow = onToggleReplaceRow,
                onCloseSearch = onCloseSearch,
                findFocusRequestToken = findFocusRequestToken,
            )

            val motion = rememberEffectiveLinkpointMotion()
            AnimatedVisibility(
                visible = showReplaceRow && !readOnly,
                enter = motion.expandEnterTransition(),
                exit = motion.shrinkExitTransition(),
            ) {
                LslReplaceSection(
                    host = host,
                    stackRow = stackReplaceRow,
                    replaceQuery = replaceQuery,
                    onReplaceQueryChange = onReplaceQueryChange,
                    hasMatches = matchCount > 0,
                    onReplaceCurrent = onReplaceCurrent,
                    onReplaceAll = onReplaceAll,
                )
            }

            // Go-to-Line row
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
            ) {
                ThemedTextField(
                    value = goToLineInput,
                    onValueChange = onGoToLineInputChange,
                    singleLine = true,
                    accessibilityLabel = stringResource(FeatureWorldToolsR.string.world_lsl_script_editor_goto_line_placeholder),
                    placeholder = {
                        Text(
                            text = stringResource(FeatureWorldToolsR.string.world_lsl_script_editor_goto_line_placeholder),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Number,
                        imeAction = ImeAction.Go,
                    ),
                    keyboardActions = KeyboardActions(onGo = { onGoToLine() }),
                    modifier = Modifier
                        .widthIn(min = 104.dp, max = 148.dp)
                        .worldTextInputFocus(host.worldInput)
                        .testTag("lsl_goto_line_input"),
                )
                ThemedButton(
                    enabled = goToLineInput.isNotBlank(),
                    onClick = onGoToLine,
                    variant = ThemedButtonVariant.OUTLINED,
                    contentPadding = LocalLinkpointDensity.current.menuItemContentPadding,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("lsl_goto_line_button"),
                ) {
                    Text(stringResource(FeatureWorldToolsR.string.world_lsl_script_editor_goto_action))
                }
            }
            ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
        }
    }
}

@Composable
private fun LslFindSection(
    host: ViewerHost,
    stackRow: Boolean,
    readOnly: Boolean,
    searchQuery: String,
    onSearchQueryChange: (String) -> Unit,
    matchCase: Boolean,
    onToggleMatchCase: () -> Unit,
    resolvedMatchIndex: Int,
    matchCount: Int,
    onPrevMatch: () -> Unit,
    onNextMatch: () -> Unit,
    showReplaceRow: Boolean,
    onToggleReplaceRow: () -> Unit,
    onCloseSearch: () -> Unit,
    findFocusRequestToken: Int = 0,
) {
    val cs = MaterialTheme.colorScheme
    val context = LocalContext.current
    val hasMatches = matchCount > 0
    val findFocusRequester = remember { FocusRequester() }

    LaunchedEffect(findFocusRequestToken) {
        try {
            findFocusRequester.requestFocus()
        } catch (_: Exception) {
            // Focus target may not be attached yet in headless tests.
        }
    }

    val findInput = rememberMovableSlot(transitionKey = stackRow) { inputModifier ->
        ThemedTextField(
            value = searchQuery,
            onValueChange = onSearchQueryChange,
            singleLine = true,
            accessibilityLabel = stringResource(ViewerResourceBridge.stringResByName("world_lsl_script_editor_find_placeholder", "Find…")),
            placeholder = {
                Text(
                    text = stringResource(ViewerResourceBridge.stringResByName("world_lsl_script_editor_find_placeholder", "Find…")),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { onNextMatch() }),
            modifier = inputModifier
                .focusRequester(findFocusRequester)
                .worldTextInputFocus(host.worldInput)
                .testTag("lsl_find_input"),
        )
    }

    val findActions: @Composable () -> Unit = {
        ThemedChip(
            selected = matchCase,
            onClick = onToggleMatchCase,
            label = {
                Text(
                    text = stringResource(ViewerResourceBridge.stringResByName("world_lsl_script_editor_match_case_short", "Aa")),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            },
            modifier = Modifier
                .defaultMinSize(minHeight = 48.dp)
                .semantics {
                    contentDescription = context.getString(FeatureWorldToolsR.string.world_lsl_script_editor_match_case)
                }
                .testTag("lsl_match_case_toggle"),
        )
        Text(
            text = LslScriptEditorLogic.formatMatchCounter(resolvedMatchIndex, matchCount),
            style = MaterialTheme.typography.labelMedium.copy(
                fontFamily = LocalLinkpointLook.current.monoFontFamily,
                fontFeatureSettings = "tnum",
            ),
            color = cs.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .padding(horizontal = LocalLinkpointDensity.current.microSpacing)
                .testTag("lsl_match_counter"),
        )
        ThemedIconButton(
            enabled = hasMatches,
            onClick = onPrevMatch,
            modifier = Modifier.testTag("lsl_find_prev_button"),
        ) {
            Icon(
                imageVector = LinkpointIcons.Nav.ChevronUp,
                contentDescription = stringResource(ViewerResourceBridge.stringResByName("world_lsl_script_editor_find_prev", "Previous match")),
            )
        }
        ThemedIconButton(
            enabled = hasMatches,
            onClick = onNextMatch,
            modifier = Modifier.testTag("lsl_find_next_button"),
        ) {
            Icon(
                imageVector = LinkpointIcons.Nav.ChevronDown,
                contentDescription = stringResource(ViewerResourceBridge.stringResByName("world_lsl_script_editor_find_next", "Next match")),
            )
        }
        if (!readOnly) {
            if (showReplaceRow) {
                ThemedFilledTonalIconButton(
                    onClick = onToggleReplaceRow,
                    modifier = Modifier.testTag("lsl_replace_toggle_button"),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Action.FindReplace,
                        contentDescription = stringResource(FeatureWorldToolsR.string.world_lsl_script_editor_replace_toggle),
                    )
                }
            } else {
                ThemedIconButton(
                    onClick = onToggleReplaceRow,
                    modifier = Modifier.testTag("lsl_replace_toggle_button"),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Action.FindReplace,
                        contentDescription = stringResource(FeatureWorldToolsR.string.world_lsl_script_editor_replace_toggle),
                    )
                }
            }
        }
        ThemedIconButton(
            onClick = onCloseSearch,
            modifier = Modifier.testTag("lsl_search_close_button"),
        ) {
            Icon(
                imageVector = LinkpointIcons.Action.Close,
                contentDescription = stringResource(FeatureWorldToolsR.string.world_lsl_script_editor_close_search),
            )
        }
    }

    if (stackRow) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
        ) {
            findInput(Modifier.fillMaxWidth())
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                findActions()
            }
        }
    } else {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
        ) {
            findInput(Modifier.weight(1f))
            findActions()
        }
    }
}

@Composable
private fun LslReplaceSection(
    host: ViewerHost,
    stackRow: Boolean,
    replaceQuery: String,
    onReplaceQueryChange: (String) -> Unit,
    hasMatches: Boolean,
    onReplaceCurrent: () -> Unit,
    onReplaceAll: () -> Unit,
) {
    val replaceInput = rememberMovableSlot(transitionKey = stackRow) { inputModifier ->
        ThemedTextField(
            value = replaceQuery,
            onValueChange = onReplaceQueryChange,
            singleLine = true,
            accessibilityLabel = stringResource(ViewerResourceBridge.stringResByName("world_lsl_script_editor_replace_placeholder", "Replace with…")),
            placeholder = {
                Text(
                    text = stringResource(ViewerResourceBridge.stringResByName("world_lsl_script_editor_replace_placeholder", "Replace with…")),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            },
            keyboardOptions = KeyboardOptions(
                autoCorrectEnabled = false,
                imeAction = ImeAction.Done,
            ),
            keyboardActions = KeyboardActions(
                onDone = {
                    if (hasMatches) {
                        onReplaceCurrent()
                    }
                },
            ),
            modifier = inputModifier
                .worldTextInputFocus(host.worldInput)
                .testTag("lsl_replace_input"),
        )
    }

    val replaceActions: @Composable () -> Unit = {
        ThemedButton(
            enabled = hasMatches,
            onClick = onReplaceCurrent,
            variant = ThemedButtonVariant.OUTLINED,
            contentPadding = PaddingValues(horizontal = LocalLinkpointDensity.current.screenPadding, vertical = LocalLinkpointDensity.current.menuItemVerticalPadding),
            modifier = Modifier
                .defaultMinSize(minHeight = 48.dp)
                .testTag("lsl_replace_button"),
        ) {
            Text(stringResource(ViewerResourceBridge.stringResByName("world_lsl_script_editor_replace_action", "Replace")))
        }
        ThemedButton(
            enabled = hasMatches,
            onClick = onReplaceAll,
            variant = ThemedButtonVariant.TONAL,
            contentPadding = PaddingValues(horizontal = LocalLinkpointDensity.current.screenPadding, vertical = LocalLinkpointDensity.current.menuItemVerticalPadding),
            modifier = Modifier
                .defaultMinSize(minHeight = 48.dp)
                .testTag("lsl_replace_all_button"),
        ) {
            Text(stringResource(ViewerResourceBridge.stringResByName("world_lsl_script_editor_replace_all_action", "All")))
        }
    }

    if (stackRow) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("lsl_replace_row"),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
        ) {
            replaceInput(Modifier.fillMaxWidth())
            ThemedFlowActionRow(
                horizontalSpacing = 6.dp,
                verticalSpacing = 6.dp,
            ) {
                replaceActions()
            }
        }
    } else {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("lsl_replace_row"),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
        ) {
            replaceInput(Modifier.weight(1f))
            replaceActions()
        }
    }
}

/**
 * Opens a strictly validated `https://wiki.secondlife.com/wiki/...` URL in an external browser via
 * [Intent.ACTION_VIEW]. Returns `false` if validation fails or no browser activity can handle it.
 */
fun launchScriptWikiUrl(context: Context, rawUrl: String): Boolean {
    val safeUrl = ScriptWikiHelpLinks.validateWikiUrl(rawUrl) ?: return false
    return runCatching {
        val intent = Intent(Intent.ACTION_VIEW, safeUrl.toUri()).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
        true
    }.getOrDefault(false)
}

@Composable
fun ScriptEditorToolbar(
    activeLanguageLabel: String,
    canShowEditorTools: Boolean,
    readOnly: Boolean,
    canUndo: Boolean,
    canRedo: Boolean,
    availableSnippets: List<ScriptSnippet>,
    showSearchToolbar: Boolean,
    lintErrorCount: Int,
    lintWarningCount: Int,
    lintBannerExpanded: Boolean,
    showDictateButton: Boolean,
    isDictating: Boolean,
    onToggleLintBanner: () -> Unit,
    onToggleDictation: () -> Unit,
    onUndo: () -> Unit,
    onRedo: () -> Unit,
    onInsertSnippet: (ScriptSnippet) -> Unit,
    onToggleSearch: () -> Unit,
    showPreprocessorControl: Boolean = false,
    preprocConfig: LslPreprocessorConfig = LslPreprocessorConfig(),
    preprocStripVisible: Boolean = false,
    onTogglePreprocStrip: () -> Unit = {},
    onUpdatePreprocConfig: ((LslPreprocessorConfig) -> LslPreprocessorConfig) -> Unit = {},
    canLoadFromFile: Boolean = false,
    canSaveToFile: Boolean = false,
    showSavePreprocessed: Boolean = false,
    canSavePreprocessed: Boolean = false,
    onLoadFromFile: () -> Unit = {},
    onSaveToFile: () -> Unit = {},
    onSavePreprocessedLsl: () -> Unit = {},
    showHistoryControl: Boolean = false,
    onOpenHistory: () -> Unit = {},
    showFontSizeStrip: Boolean = false,
    onToggleFontSizeStrip: () -> Unit = {},
    detectedHelpSymbol: String? = null,
    onOpenKeywordHelp: () -> Unit = {},
    onOpenLslPortalHelp: () -> Unit = {},
    onOpenScriptLibrary: () -> Unit = {},
) {
    val cs = MaterialTheme.colorScheme
    var showSnippetMenu by remember { mutableStateOf(false) }
    var showFileMenu by remember { mutableStateOf(false) }
    var showHelpMenu by remember { mutableStateOf(false) }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(cs.surfaceContainerLow)
            .padding(start = LocalLinkpointDensity.current.screenPadding, end = LocalLinkpointDensity.current.microSpacing),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
    ) {
        Text(
            text = activeLanguageLabel,
            style = MaterialTheme.typography.labelSmall,
            color = cs.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .padding(vertical = LocalLinkpointDensity.current.microSpacing)
                .testTag("lsl_source_label"),
        )
        if (canShowEditorTools) {
            ThemedFlowActionRow(
                modifier = Modifier.weight(1f),
                fillMaxWidth = false,
                horizontalSpacing = LocalLinkpointLook.current.densityTokens.microSpacing,
                verticalSpacing = LocalLinkpointLook.current.densityTokens.microSpacing,
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing, Alignment.End),
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                ScriptLintStatusBadge(
                    errorCount = lintErrorCount,
                    warningCount = lintWarningCount,
                    expanded = lintBannerExpanded,
                    onClick = onToggleLintBanner,
                )
                if (!readOnly && showDictateButton) {
                    if (isDictating) {
                        ThemedFilledTonalIconButton(
                            onClick = onToggleDictation,
                            modifier = Modifier.testTag("lsl_dictate_button"),
                        ) {
                            Icon(
                                imageVector = LinkpointIcons.Action.Close,
                                contentDescription = stringResource(FeatureWorldToolsR.string.world_lsl_script_editor_dictate_stop),
                            )
                        }
                    } else {
                        ThemedIconButton(
                            onClick = onToggleDictation,
                            modifier = Modifier.testTag("lsl_dictate_button"),
                        ) {
                            Icon(
                                imageVector = LinkpointIcons.Media.VoiceMic,
                                contentDescription = stringResource(FeatureWorldToolsR.string.world_lsl_script_editor_dictate_start),
                            )
                        }
                    }
                }
                if (!readOnly) {
                    ThemedIconButton(
                        enabled = canUndo,
                        onClick = onUndo,
                        modifier = Modifier.testTag("lsl_undo_button"),
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.Action.Undo,
                            contentDescription = stringResource(ViewerResourceBridge.stringResByName("world_lsl_script_editor_undo", "Undo")),
                        )
                    }
                    ThemedIconButton(
                        enabled = canRedo,
                        onClick = onRedo,
                        modifier = Modifier.testTag("lsl_redo_button"),
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.Action.Redo,
                            contentDescription = stringResource(ViewerResourceBridge.stringResByName("world_lsl_script_editor_redo", "Redo")),
                        )
                    }
                    Box {
                        ThemedIconButton(
                            onClick = { showSnippetMenu = true },
                            modifier = Modifier.testTag("lsl_snippet_button"),
                        ) {
                            Icon(
                                imageVector = LinkpointIcons.Action.CodeScript,
                                contentDescription = stringResource(ViewerResourceBridge.stringResByName("world_lsl_script_editor_snippets", "Insert snippet")),
                            )
                        }
                        ThemedDropdownMenu(
                            expanded = showSnippetMenu,
                            onDismissRequest = { showSnippetMenu = false },
                            modifier = Modifier.testTag("lsl_snippet_menu"),
                        ) {
                            availableSnippets.forEach { snippet ->
                                ThemedDropdownMenuItem(
                                    text = {
                                        Text(
                                            text = snippet.label,
                                            style = MaterialTheme.typography.bodySmall.copy(
                                                fontFamily = LocalLinkpointLook.current.monoFontFamily,
                                            ),
                                        )
                                    },
                                    onClick = {
                                        showSnippetMenu = false
                                        onInsertSnippet(snippet)
                                    },
                                    modifier = Modifier.testTag("lsl_snippet_${snippet.id}"),
                                )
                            }
                        }
                    }
                }
                if (showHistoryControl) {
                    ThemedIconButton(
                        onClick = onOpenHistory,
                        modifier = Modifier.testTag("lsl_history_button"),
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.Nav.History,
                            contentDescription = stringResource(FeatureWorldToolsR.string.world_lsl_script_editor_history_button),
                        )
                    }
                }
                if (showSearchToolbar) {
                    ThemedFilledTonalIconButton(
                        onClick = onToggleSearch,
                        modifier = Modifier.testTag("lsl_search_toggle_button"),
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.Action.Search,
                            contentDescription = stringResource(ViewerResourceBridge.stringResByName("world_lsl_script_editor_find_toggle", "Find and Replace")),
                        )
                    }
                } else {
                    ThemedIconButton(
                        onClick = onToggleSearch,
                        modifier = Modifier.testTag("lsl_search_toggle_button"),
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.Action.Search,
                            contentDescription = stringResource(ViewerResourceBridge.stringResByName("world_lsl_script_editor_find_toggle", "Find and Replace")),
                        )
                    }
                }
                if (showPreprocessorControl) {
                    LslPreprocessorOptionsControl(
                        config = preprocConfig,
                        stripVisible = preprocStripVisible,
                        onToggleStrip = onTogglePreprocStrip,
                        onUpdateConfig = onUpdatePreprocConfig,
                    )
                }
                Box {
                    if (showFileMenu) {
                        ThemedFilledTonalIconButton(
                            onClick = { showFileMenu = false },
                            modifier = Modifier.testTag("lsl_file_menu_button"),
                        ) {
                            Icon(
                                imageVector = LinkpointIcons.Inventory.FolderOpen,
                                contentDescription = stringResource(FeatureWorldToolsR.string.world_lsl_script_editor_file_menu),
                            )
                        }
                    } else {
                        ThemedIconButton(
                            onClick = { showFileMenu = true },
                            modifier = Modifier.testTag("lsl_file_menu_button"),
                        ) {
                            Icon(
                                imageVector = LinkpointIcons.Inventory.FolderOpen,
                                contentDescription = stringResource(FeatureWorldToolsR.string.world_lsl_script_editor_file_menu),
                            )
                        }
                    }
                    ThemedDropdownMenu(
                        expanded = showFileMenu,
                        onDismissRequest = { showFileMenu = false },
                        modifier = Modifier.testTag("lsl_file_menu"),
                    ) {
                        ThemedDropdownMenuItem(
                            text = { Text(stringResource(FeatureWorldToolsR.string.world_lsl_script_editor_file_load)) },
                            leadingIcon = {
                                Icon(
                                    imageVector = LinkpointIcons.Inventory.FolderOpen,
                                    contentDescription = null,
                                )
                            },
                            enabled = canLoadFromFile,
                            onClick = {
                                showFileMenu = false
                                onLoadFromFile()
                            },
                            modifier = Modifier.testTag("lsl_file_load_item"),
                        )
                        ThemedDropdownMenuItem(
                            text = { Text(stringResource(FeatureWorldToolsR.string.world_lsl_script_editor_file_save)) },
                            leadingIcon = {
                                Icon(
                                    imageVector = LinkpointIcons.Action.Download,
                                    contentDescription = null,
                                )
                            },
                            enabled = canSaveToFile,
                            onClick = {
                                showFileMenu = false
                                onSaveToFile()
                            },
                            modifier = Modifier.testTag("lsl_file_save_item"),
                        )
                        if (showSavePreprocessed) {
                            ThemedDropdownMenuItem(
                                text = { Text(stringResource(FeatureWorldToolsR.string.world_lsl_script_editor_file_save_preprocessed)) },
                                leadingIcon = {
                                    Icon(
                                        imageVector = LinkpointIcons.Action.Share,
                                        contentDescription = null,
                                    )
                                },
                                enabled = canSavePreprocessed,
                                onClick = {
                                    showFileMenu = false
                                    onSavePreprocessedLsl()
                                },
                                modifier = Modifier.testTag("lsl_file_save_preprocessed_item"),
                            )
                        }
                    }
                }
                val textSizeCd = stringResource(FeatureWorldToolsR.string.world_lsl_script_editor_text_size)
                val textSizeBadge = stringResource(FeatureWorldToolsR.string.world_lsl_script_editor_text_size_badge)
                if (showFontSizeStrip) {
                    ThemedFilledTonalIconButton(
                        onClick = onToggleFontSizeStrip,
                        modifier = Modifier
                            .semantics { contentDescription = textSizeCd }
                            .testTag("lsl_text_size_toggle_button"),
                    ) {
                        Text(
                            text = textSizeBadge,
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                } else {
                    ThemedIconButton(
                        onClick = onToggleFontSizeStrip,
                        modifier = Modifier
                            .semantics { contentDescription = textSizeCd }
                            .testTag("lsl_text_size_toggle_button"),
                    ) {
                        Text(
                            text = textSizeBadge,
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                Box {
                    if (showHelpMenu) {
                        ThemedFilledTonalIconButton(
                            onClick = { showHelpMenu = false },
                            modifier = Modifier.testTag("lsl_help_menu_button"),
                        ) {
                            Icon(
                                imageVector = LinkpointIcons.Status.HelpOutline,
                                contentDescription = stringResource(FeatureWorldToolsR.string.world_lsl_script_editor_help_menu),
                            )
                        }
                    } else {
                        ThemedIconButton(
                            onClick = { showHelpMenu = true },
                            modifier = Modifier.testTag("lsl_help_menu_button"),
                        ) {
                            Icon(
                                imageVector = LinkpointIcons.Status.HelpOutline,
                                contentDescription = stringResource(FeatureWorldToolsR.string.world_lsl_script_editor_help_menu),
                            )
                        }
                    }
                    ThemedDropdownMenu(
                        expanded = showHelpMenu,
                        onDismissRequest = { showHelpMenu = false },
                        modifier = Modifier.testTag("lsl_help_menu"),
                    ) {
                        val keywordHelpLabel = if (detectedHelpSymbol != null) {
                            stringResource(
                                FeatureWorldToolsR.string.world_lsl_script_editor_help_keyword_named,
                                detectedHelpSymbol,
                            )
                        } else {
                            stringResource(FeatureWorldToolsR.string.world_lsl_script_editor_help_keyword)
                        }
                        ThemedDropdownMenuItem(
                            text = {
                                Text(
                                    text = keywordHelpLabel,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            },
                            leadingIcon = {
                                Icon(
                                    imageVector = LinkpointIcons.Inventory.Notecard,
                                    contentDescription = null,
                                )
                            },
                            onClick = {
                                showHelpMenu = false
                                onOpenKeywordHelp()
                            },
                            modifier = Modifier.testTag("lsl_help_keyword_item"),
                        )
                        ThemedDropdownMenuItem(
                            text = {
                                Text(
                                    text = stringResource(FeatureWorldToolsR.string.world_lsl_script_editor_help_portal),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            },
                            leadingIcon = {
                                Icon(
                                    imageVector = LinkpointIcons.Action.OpenExternal,
                                    contentDescription = null,
                                )
                            },
                            onClick = {
                                showHelpMenu = false
                                onOpenLslPortalHelp()
                            },
                            modifier = Modifier.testTag("lsl_help_portal_item"),
                        )
                        ThemedDropdownMenuItem(
                            text = {
                                Text(
                                    text = stringResource(FeatureWorldToolsR.string.world_lsl_script_editor_help_library),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            },
                            leadingIcon = {
                                Icon(
                                    imageVector = LinkpointIcons.World.Bookmark,
                                    contentDescription = null,
                                )
                            },
                            onClick = {
                                showHelpMenu = false
                                onOpenScriptLibrary()
                            },
                            modifier = Modifier.testTag("lsl_help_library_item"),
                        )
                    }
                }
            }
        }
    }
}

/**
 * Collapsible inline typography zoom strip for adjusting script editor code text size
 * between [ScriptEditorTypography.MIN_FONT_SIZE_SP] and [ScriptEditorTypography.MAX_FONT_SIZE_SP].
 */
@Composable
fun LslEditorFontSizeStrip(
    fontSizeSp: Int,
    onDecrease: () -> Unit,
    onIncrease: () -> Unit,
    onReset: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val density = LocalLinkpointDensity.current
    val clamped = ScriptEditorTypography.clampFontSizeSp(fontSizeSp)
    val canDecrease = clamped > ScriptEditorTypography.MIN_FONT_SIZE_SP
    val canIncrease = clamped < ScriptEditorTypography.MAX_FONT_SIZE_SP
    val canReset = clamped != ScriptEditorTypography.DEFAULT_FONT_SIZE_SP
    val decreaseCd = stringResource(FeatureWorldToolsR.string.world_lsl_script_editor_text_size_decrease)
    val increaseCd = stringResource(FeatureWorldToolsR.string.world_lsl_script_editor_text_size_increase)
    val resetCd = stringResource(FeatureWorldToolsR.string.world_lsl_script_editor_text_size_reset_cd)

    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(cs.surfaceContainer)
            .testTag("lsl_font_size_strip"),
    ) {
        FlowRow(
            modifier = Modifier
                .fillMaxWidth()
                .padding(
                    horizontal = density.screenPadding,
                    vertical = density.microSpacing,
                ),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalArrangement = Arrangement.spacedBy(density.microSpacing, Alignment.CenterVertically),
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(FeatureWorldToolsR.string.world_lsl_script_editor_text_size),
                style = MaterialTheme.typography.labelLarge,
                color = cs.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(density.compactSpacing),
                verticalArrangement = Arrangement.spacedBy(density.microSpacing, Alignment.CenterVertically),
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                ThemedButton(
                    onClick = onDecrease,
                    enabled = canDecrease,
                    variant = ThemedButtonVariant.OUTLINED,
                    contentPadding = PaddingValues(horizontal = density.listSpacing, vertical = density.microSpacing),
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .semantics { contentDescription = decreaseCd }
                        .testTag("lsl_font_size_decrease"),
                ) {
                    Text(
                        text = stringResource(FeatureWorldToolsR.string.world_lsl_script_editor_text_size_decrease_symbol),
                        style = MaterialTheme.typography.labelLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Text(
                    text = stringResource(FeatureWorldToolsR.string.world_lsl_script_editor_text_size_readout, clamped),
                    style = MaterialTheme.typography.bodyMedium.copy(
                        fontFamily = LocalLinkpointLook.current.monoFontFamily,
                        fontFeatureSettings = "tnum",
                    ),
                    color = cs.onSurface,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .widthIn(min = 52.dp)
                        .testTag("lsl_font_size_readout"),
                )
                ThemedButton(
                    onClick = onIncrease,
                    enabled = canIncrease,
                    variant = ThemedButtonVariant.OUTLINED,
                    contentPadding = PaddingValues(horizontal = density.listSpacing, vertical = density.microSpacing),
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .semantics { contentDescription = increaseCd }
                        .testTag("lsl_font_size_increase"),
                ) {
                    Text(
                        text = stringResource(FeatureWorldToolsR.string.world_lsl_script_editor_text_size_increase_symbol),
                        style = MaterialTheme.typography.labelLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            ThemedButton(
                onClick = onReset,
                enabled = canReset,
                variant = ThemedButtonVariant.TEXT,
                contentPadding = PaddingValues(horizontal = density.textButtonHorizontalPadding, vertical = density.microSpacing),
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .semantics { contentDescription = resetCd }
                    .testTag("lsl_font_size_reset"),
            ) {
                Text(
                    text = stringResource(FeatureWorldToolsR.string.world_lsl_script_editor_text_size_reset),
                    style = MaterialTheme.typography.labelLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
    }
}

@Composable
fun ScriptSymbolAccessoryBar(
    onIndent: () -> Unit,
    onOutdent: () -> Unit,
    onInsertSymbol: (String) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
    val indentCd = stringResource(FeatureWorldToolsR.string.world_lsl_script_editor_indent)
    val outdentCd = stringResource(FeatureWorldToolsR.string.world_lsl_script_editor_outdent)
    LazyRow(
        modifier = Modifier
            .fillMaxWidth()
            .background(cs.surfaceContainerLow)
            .padding(horizontal = LocalLinkpointDensity.current.textButtonHorizontalPadding, vertical = LocalLinkpointDensity.current.microSpacing)
            .testTag("lsl_symbol_bar"),
        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        item(key = "indent") {
            SymbolAccessoryKey(
                label = "⇥",
                contentDesc = indentCd,
                testTag = "lsl_indent_button",
                onClick = onIndent,
            )
        }
        item(key = "outdent") {
            SymbolAccessoryKey(
                label = "⇤",
                contentDesc = outdentCd,
                testTag = "lsl_outdent_button",
                onClick = onOutdent,
            )
        }
        items(items = LslScriptEditorLogic.SYMBOL_BAR_KEYS, key = { it }) { symbol ->
            val insertCd = stringResource(FeatureWorldToolsR.string.world_lsl_script_editor_symbol_insert_cd, symbol)
            SymbolAccessoryKey(
                label = symbol,
                contentDesc = insertCd,
                testTag = "lsl_symbol_key_$symbol",
                onClick = { onInsertSymbol(symbol) },
            )
        }
    }
}

@Composable
private fun SymbolAccessoryKey(
    label: String,
    contentDesc: String,
    testTag: String,
    onClick: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    ThemedSurface(
        onClick = onClick,
        containerColor = cs.surfaceContainerHigh,
        shape = LocalLinkpointLook.current.tileShape,
        useDefaultBorder = false,
        allowBorderlessInBrutalist = false,
        modifier = Modifier
            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
            .clip(LocalLinkpointLook.current.tileShape)
            .semantics {
                role = Role.Button
                onClick(label = contentDesc, action = null)
                contentDescription = contentDesc
            }
            .testTag(testTag),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.listSpacing, vertical = LocalLinkpointDensity.current.compactSpacing),
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge.copy(
                    fontFamily = LocalLinkpointLook.current.monoFontFamily,
                    fontWeight = FontWeight.SemiBold,
                ),
                color = contentCs.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
fun LslScriptDiagnosticsList(
    showingLocalLint: Boolean,
    lintDiagnostics: List<ScriptLintDiagnostic>,
    displayedErrors: List<String>,
    pendingUploadConfirm: Boolean,
    readOnly: Boolean,
    isConnected: Boolean,
    canSave: Boolean,
    source: String,
    onPerformSimulatorSave: () -> Unit,
    onJumpToOffset: (Int) -> Unit,
    onApplyQuickFix: (ScriptLintDiagnostic) -> Unit = {},
) {
    val context = LocalContext.current
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val density = LocalLinkpointDensity.current
    if (showingLocalLint) {
        val errorCount = lintDiagnostics.count { it.severity == ScriptLintSeverity.ERROR }
        val warningCount = lintDiagnostics.count { it.severity == ScriptLintSeverity.WARNING }
        val warningsOnly = errorCount == 0 && warningCount > 0
        val headerColor = if (warningsOnly) lp.warn else cs.error
        val headerIcon = if (warningsOnly) LinkpointIcons.Status.Warning else LinkpointIcons.Status.BadgeAlert
        val headerTitle = if (warningsOnly) {
            pluralStringResource(
                FeatureWorldToolsR.plurals.world_lsl_script_editor_lint_advisory_banner_title,
                warningCount,
                warningCount,
            )
        } else {
            pluralStringResource(
                ViewerResourceBridge.pluralResByName("world_lsl_script_editor_local_lint_banner_title", "%1\$d local syntax issue found", "%1\$d local syntax issues found"),
                lintDiagnostics.size,
                lintDiagnostics.size,
            )
        }
        AdaptiveContentActionRow(
            content = {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(
                        imageVector = headerIcon,
                        contentDescription = null,
                        tint = headerColor,
                        modifier = Modifier.size(16.dp),
                    )
                    ThemedInlineStatusText(
                        text = headerTitle,
                        style = MaterialTheme.typography.labelMedium,
                        color = headerColor,
                        liveRegionMode = if (warningsOnly) LiveRegionMode.Polite else LiveRegionMode.Assertive,
                    )
                }
            },
            actions = {
                if (pendingUploadConfirm && !readOnly && isConnected && canSave) {
                    ThemedButton(
                        onClick = onPerformSimulatorSave,
                        variant = ThemedButtonVariant.OUTLINED,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("lsl_upload_anyway_button"),
                    ) {
                        Text(
                            text = stringResource(FeatureWorldToolsR.string.world_lsl_script_editor_upload_anyway),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            },
        )
        lintDiagnostics.forEachIndexed { index, diag ->
            val jumpLabel = stringResource(
                FeatureWorldToolsR.string.world_lsl_script_editor_jump_to_error_action,
                diag.line,
                diag.column,
            )
            if (diag.severity == ScriptLintSeverity.WARNING) {
                val quickFix = diag.quickFix
                val impactTip = formatScriptLintImpactTip(context, diag)
                val warningTitle = formatScriptLintWarningTitle(context, diag)
                AdaptiveContentActionRow(
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .clip(LocalLinkpointLook.current.tileShape)
                        .themedAudioClickable(
                            shape = LocalLinkpointLook.current.tileShape,
                            drawBorder = false,
                            role = Role.Button,
                            onClickLabel = jumpLabel,
                        ) {
                            val offset = LslScriptEditorLogic.lineColToOffset(
                                source = source,
                                line = diag.line,
                                col = diag.column,
                            )
                            onJumpToOffset(offset)
                        }
                        .padding(horizontal = density.microSpacing, vertical = density.compactSpacing)
                        .testTag("lsl_local_lint_row_$index"),
                    content = {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.weight(1f),
                        ) {
                            Icon(
                                imageVector = LinkpointIcons.Status.Warning,
                                contentDescription = null,
                                tint = lp.warn,
                                modifier = Modifier.size(16.dp),
                            )
                            Column(
                                verticalArrangement = Arrangement.spacedBy(density.microSpacing),
                                modifier = Modifier.weight(1f),
                            ) {
                                Text(
                                    text = warningTitle,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = lp.warn,
                                    fontWeight = FontWeight.Medium,
                                )
                                if (impactTip != null) {
                                    Text(
                                        text = impactTip,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = cs.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    },
                    actions = {
                        if (quickFix != null && !readOnly) {
                            ThemedButton(
                                onClick = { onApplyQuickFix(diag) },
                                variant = ThemedButtonVariant.TONAL,
                                modifier = Modifier
                                    .testTag("lsl_lint_quick_fix_$index")
                                    .heightIn(min = 48.dp),
                            ) {
                                Text(
                                    text = formatScriptLintQuickFixLabel(context, quickFix),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        } else {
                            Icon(
                                imageVector = LinkpointIcons.Nav.ChevronRight,
                                contentDescription = null,
                                tint = lp.warn,
                                modifier = Modifier.size(16.dp),
                            )
                        }
                    },
                )
            } else {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .clip(LocalLinkpointLook.current.tileShape)
                        .themedAudioClickable(
                            shape = LocalLinkpointLook.current.tileShape,
                            drawBorder = false,
                            role = Role.Button,
                            onClickLabel = jumpLabel,
                        ) {
                            val offset = LslScriptEditorLogic.lineColToOffset(
                                source = source,
                                line = diag.line,
                                col = diag.column,
                            )
                            onJumpToOffset(offset)
                        }
                        .padding(horizontal = density.microSpacing, vertical = density.compactSpacing)
                        .testTag("lsl_local_lint_row_$index"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
                ) {
                    Text(
                        text = formatScriptLintDiagnostic(context, diag),
                        style = MaterialTheme.typography.bodySmall.copy(fontFamily = LocalLinkpointLook.current.monoFontFamily),
                        color = cs.error,
                        modifier = Modifier.weight(1f),
                    )
                    Icon(
                        imageVector = LinkpointIcons.Nav.ChevronRight,
                        contentDescription = null,
                        tint = cs.error,
                        modifier = Modifier.size(16.dp),
                    )
                }
            }
        }
    }
    displayedErrors.forEachIndexed { index, err ->
        val parsedLocation = remember(err) {
            LslScriptEditorLogic.parseCompileErrorLocation(err)
        }
        if (parsedLocation != null) {
            val jumpLabel = stringResource(
                FeatureWorldToolsR.string.world_lsl_script_editor_jump_to_error_action,
                parsedLocation.line,
                parsedLocation.col,
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp)
                    .clip(LocalLinkpointLook.current.tileShape)
                    .themedAudioClickable(
                        shape = LocalLinkpointLook.current.tileShape,
                        drawBorder = false,
                        role = Role.Button,
                        onClickLabel = jumpLabel,
                    ) {
                        val offset = LslScriptEditorLogic.lineColToOffset(
                            source = source,
                            line = parsedLocation.line,
                            col = parsedLocation.col,
                        )
                        onJumpToOffset(offset)
                    }
                    .padding(horizontal = LocalLinkpointDensity.current.microSpacing, vertical = LocalLinkpointDensity.current.compactSpacing)
                    .testTag("lsl_compile_error_row_$index"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            ) {
                if (index == 0) {
                    ThemedInlineStatusText(
                        text = err,
                        style = MaterialTheme.typography.bodySmall.copy(fontFamily = LocalLinkpointLook.current.monoFontFamily),
                        color = cs.error,
                        liveRegionMode = LiveRegionMode.Assertive,
                        modifier = Modifier.weight(1f),
                    )
                } else {
                    Text(
                        text = err,
                        style = MaterialTheme.typography.bodySmall.copy(fontFamily = LocalLinkpointLook.current.monoFontFamily),
                        color = cs.error,
                        modifier = Modifier.weight(1f),
                    )
                }
                Icon(
                    imageVector = LinkpointIcons.Nav.Forward,
                    contentDescription = null,
                    tint = cs.error,
                    modifier = Modifier.size(16.dp),
                )
            }
        } else if (index == 0) {
            ThemedInlineStatusText(
                text = err,
                style = MaterialTheme.typography.bodySmall.copy(fontFamily = LocalLinkpointLook.current.monoFontFamily),
                color = cs.error,
                liveRegionMode = LiveRegionMode.Assertive,
            )
        } else {
            Text(
                text = err,
                style = MaterialTheme.typography.bodySmall.copy(fontFamily = LocalLinkpointLook.current.monoFontFamily),
                color = cs.error,
            )
        }
    }
}

@Composable
fun LslScriptEditorConfirmDialogs(
    scriptName: String,
    showDiscardConfirm: Boolean,
    onConfirmDiscard: () -> Unit,
    onDismissDiscard: () -> Unit,
    showLoadOverwriteConfirm: Boolean,
    onConfirmLoadOverwrite: () -> Unit,
    onDismissLoadOverwrite: () -> Unit,
) {
    if (showDiscardConfirm) {
        ConfirmDestructiveDialog(
            title = stringResource(ViewerResourceBridge.stringResByName("world_lsl_script_editor_discard_title", "Discard unsaved changes?")),
            message = stringResource(FeatureWorldToolsR.string.world_lsl_script_editor_discard_body, scriptName),
            confirmLabel = stringResource(ViewerResourceBridge.stringResByName("world_lsl_script_editor_discard_confirm", "Discard")),
            dismissLabel = stringResource(ViewerResourceBridge.stringResByName("world_lsl_script_editor_discard_keep", "Keep editing")),
            onConfirm = onConfirmDiscard,
            onDismiss = onDismissDiscard,
            confirmTestTag = "lsl_discard_confirm",
            dismissTestTag = "lsl_discard_cancel",
        )
    }

    if (showLoadOverwriteConfirm) {
        ConfirmDestructiveDialog(
            title = stringResource(FeatureWorldToolsR.string.world_lsl_script_editor_file_overwrite_title),
            message = stringResource(FeatureWorldToolsR.string.world_lsl_script_editor_file_overwrite_body, scriptName),
            confirmLabel = stringResource(FeatureWorldToolsR.string.world_lsl_script_editor_file_overwrite_confirm),
            dismissLabel = stringResource(FeatureWorldToolsR.string.world_lsl_script_editor_file_overwrite_cancel),
            onConfirm = onConfirmLoadOverwrite,
            onDismiss = onDismissLoadOverwrite,
            confirmTestTag = "lsl_file_overwrite_confirm",
            dismissTestTag = "lsl_file_overwrite_cancel",
        )
    }
}
