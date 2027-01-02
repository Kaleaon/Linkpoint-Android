package app.linkpoint.viewer.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.linkpoint.core.lsl.LslPreprocessorConfig
import app.linkpoint.core.lsl.LslPreprocessorResult
import app.linkpoint.core.script.ScriptEditorTypography
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.LinkpointLoadingLayout
import app.linkpoint.viewer.ui.components.LinkpointLoadingState
import app.linkpoint.viewer.ui.components.LocalCompactChromeUnifiedScroll
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedDividerStyle
import app.linkpoint.viewer.ui.components.ThemedDropdownMenu
import app.linkpoint.viewer.ui.components.ThemedDropdownMenuItem
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedTab
import app.linkpoint.viewer.ui.components.ThemedTabRow
import app.linkpoint.viewer.ui.components.ThemedVerticalDivider
import java.text.NumberFormat
import java.util.Locale
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

@Composable
fun LslPreprocessorOptionsControl(
    config: LslPreprocessorConfig,
    stripVisible: Boolean,
    onToggleStrip: () -> Unit,
    onUpdateConfig: ((LslPreprocessorConfig) -> LslPreprocessorConfig) -> Unit,
) {
    var menuExpanded by remember { mutableStateOf(false) }
    Box {
        ThemedChip(
            selected = config.enabled || stripVisible,
            onClick = { menuExpanded = true },
            leadingIcon = {
                Icon(
                    imageVector = LinkpointIcons.System.Sliders,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                )
            },
            label = {
                Text(
                    text = stringResource(FeatureWorldToolsR.string.world_lsl_preproc_button),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            },
            modifier = Modifier
                .defaultMinSize(minHeight = 48.dp)
                .testTag("lsl_preprocessor_options_button"),
        )
        ThemedDropdownMenu(
            expanded = menuExpanded,
            onDismissRequest = { menuExpanded = false },
            modifier = Modifier.testTag("lsl_preprocessor_options_menu"),
        ) {
            ThemedDropdownMenuItem(
                text = { Text(stringResource(FeatureWorldToolsR.string.world_lsl_preproc_menu_enable)) },
                selected = config.enabled,
                onClick = {
                    onUpdateConfig { it.copy(enabled = !it.enabled) }
                },
                modifier = Modifier.testTag("lsl_preproc_menu_enable"),
            )
            ThemedDropdownMenuItem(
                text = { Text(stringResource(FeatureWorldToolsR.string.world_lsl_preproc_chip_optimizer)) },
                selected = config.optimizerEnabled,
                enabled = config.enabled,
                onClick = {
                    onUpdateConfig { it.copy(optimizerEnabled = !it.optimizerEnabled) }
                },
                modifier = Modifier.testTag("lsl_preproc_menu_optimizer"),
            )
            ThemedDropdownMenuItem(
                text = { Text(stringResource(FeatureWorldToolsR.string.world_lsl_preproc_chip_switch)) },
                selected = config.switchStatementEnabled,
                enabled = config.enabled,
                onClick = {
                    onUpdateConfig { it.copy(switchStatementEnabled = !it.switchStatementEnabled) }
                },
                modifier = Modifier.testTag("lsl_preproc_menu_switch"),
            )
            ThemedDropdownMenuItem(
                text = { Text(stringResource(FeatureWorldToolsR.string.world_lsl_preproc_chip_lazy_lists)) },
                selected = config.lazyListsEnabled,
                enabled = config.enabled,
                onClick = {
                    onUpdateConfig { it.copy(lazyListsEnabled = !it.lazyListsEnabled) }
                },
                modifier = Modifier.testTag("lsl_preproc_menu_lazy_lists"),
            )
            ThemedDropdownMenuItem(
                text = {
                    Text(
                        if (stripVisible) {
                            stringResource(FeatureWorldToolsR.string.world_lsl_preproc_menu_hide_bar)
                        } else {
                            stringResource(FeatureWorldToolsR.string.world_lsl_preproc_menu_show_bar)
                        },
                    )
                },
                onClick = {
                    menuExpanded = false
                    onToggleStrip()
                },
                modifier = Modifier.testTag("lsl_preproc_menu_toggle_strip"),
            )
        }
    }
}

@Composable
fun LslEditorSegmentedTabs(
    activeTab: LslEditorTab,
    onSelectTab: (LslEditorTab) -> Unit,
) {
    ThemedTabRow(
        selectedTabIndex = if (activeTab == LslEditorTab.SOURCE) 0 else 1,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("lsl_editor_tab_row"),
    ) {
        ThemedTab(
            selected = activeTab == LslEditorTab.SOURCE,
            onClick = { onSelectTab(LslEditorTab.SOURCE) },
            text = {
                Text(
                    text = stringResource(FeatureWorldToolsR.string.world_lsl_preproc_tab_source),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            },
            modifier = Modifier.testTag("lsl_tab_source"),
        )
        ThemedTab(
            selected = activeTab == LslEditorTab.PREPROCESSED,
            onClick = { onSelectTab(LslEditorTab.PREPROCESSED) },
            text = {
                Text(
                    text = stringResource(FeatureWorldToolsR.string.world_lsl_preproc_tab_preprocessed),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            },
            modifier = Modifier.testTag("lsl_tab_preprocessed"),
        )
    }
}

@Composable
fun LslPreprocessorSummaryStrip(
    config: LslPreprocessorConfig,
    resolvedIncludesCount: Int,
    onUpdateConfig: ((LslPreprocessorConfig) -> LslPreprocessorConfig) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val densityTokens = LocalLinkpointLook.current.densityTokens
    LazyRow(
        modifier = Modifier
            .fillMaxWidth()
            .background(cs.surfaceContainerLow)
            .padding(horizontal = LocalLinkpointDensity.current.screenPadding, vertical = LocalLinkpointDensity.current.compactSpacing)
            .testTag("lsl_preprocessor_summary_strip"),
        horizontalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        item(key = "optimizer") {
            ThemedChip(
                selected = config.enabled && config.optimizerEnabled,
                onClick = {
                    onUpdateConfig {
                        val nextOpt = !it.optimizerEnabled
                        it.copy(enabled = true, optimizerEnabled = nextOpt)
                    }
                },
                leadingIcon = if (config.enabled && config.optimizerEnabled) {
                    {
                        Icon(
                            imageVector = LinkpointIcons.Status.Confirm,
                            contentDescription = null,
                            modifier = Modifier.size(14.dp),
                        )
                    }
                } else {
                    null
                },
                label = {
                    Text(
                        text = stringResource(FeatureWorldToolsR.string.world_lsl_preproc_chip_optimizer),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("lsl_preproc_chip_optimizer"),
            )
        }
        item(key = "switch") {
            ThemedChip(
                selected = config.enabled && config.switchStatementEnabled,
                onClick = {
                    onUpdateConfig {
                        val nextSwitch = !it.switchStatementEnabled
                        it.copy(enabled = true, switchStatementEnabled = nextSwitch)
                    }
                },
                leadingIcon = if (config.enabled && config.switchStatementEnabled) {
                    {
                        Icon(
                            imageVector = LinkpointIcons.Status.Confirm,
                            contentDescription = null,
                            modifier = Modifier.size(14.dp),
                        )
                    }
                } else {
                    null
                },
                label = {
                    Text(
                        text = stringResource(FeatureWorldToolsR.string.world_lsl_preproc_chip_switch),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("lsl_preproc_chip_switch"),
            )
        }
        item(key = "lazy_lists") {
            ThemedChip(
                selected = config.enabled && config.lazyListsEnabled,
                onClick = {
                    onUpdateConfig {
                        val nextLazy = !it.lazyListsEnabled
                        it.copy(enabled = true, lazyListsEnabled = nextLazy)
                    }
                },
                leadingIcon = if (config.enabled && config.lazyListsEnabled) {
                    {
                        Icon(
                            imageVector = LinkpointIcons.Status.Confirm,
                            contentDescription = null,
                            modifier = Modifier.size(14.dp),
                        )
                    }
                } else {
                    null
                },
                label = {
                    Text(
                        text = stringResource(FeatureWorldToolsR.string.world_lsl_preproc_chip_lazy_lists),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("lsl_preproc_chip_lazy_lists"),
            )
        }
        if (config.enabled && resolvedIncludesCount > 0) {
            item(key = "includes_badge") {
                Text(
                    text = pluralStringResource(
                        FeatureWorldToolsR.plurals.world_lsl_preproc_includes_resolved,
                        resolvedIncludesCount,
                        resolvedIncludesCount,
                    ),
                    style = MaterialTheme.typography.labelSmall,
                    color = cs.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .padding(horizontal = LocalLinkpointDensity.current.compactSpacing)
                        .testTag("lsl_preproc_includes_badge"),
                )
            }
        }
    }
    ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
}

@Composable
fun LslPreprocessedPreviewPane(
    config: LslPreprocessorConfig,
    result: LslPreprocessorResult?,
    isRunning: Boolean,
    lslTransformation: LslSyntaxTransformation,
    editorFontSizeSp: Int = ScriptEditorTypography.DEFAULT_FONT_SIZE_SP,
) {
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val densityTokens = LocalLinkpointLook.current.densityTokens
    val clampedFontSizeSp = ScriptEditorTypography.clampFontSizeSp(editorFontSizeSp)
    val editorCodeStyle = MaterialTheme.typography.bodySmall.copy(
        fontFamily = LocalLinkpointLook.current.monoFontFamily,
        fontSize = clampedFontSizeSp.sp,
        lineHeight = ScriptEditorTypography.lineHeightSpFor(clampedFontSizeSp).sp,
    )
    val gutterWidth = ScriptEditorTypography.lineNumberGutterWidthDp(clampedFontSizeSp).dp

    Column(
        modifier = Modifier
            .fillMaxSize()
            .testTag("lsl_preprocessed_preview_pane"),
    ) {
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .background(cs.surfaceContainerLowest),
        ) {
            if (isRunning && result == null) {
                LinkpointLoadingState(
                    label = stringResource(FeatureWorldToolsR.string.world_lsl_preproc_running),
                    layout = LinkpointLoadingLayout.Block,
                    modifier = Modifier.align(Alignment.Center),
                )
            } else {
                val displayText = remember(config.enabled, result) {
                    if (result == null) {
                        ""
                    } else if (config.enabled) {
                        "//start_unprocessed_text [folded]\n${result.preprocessedCode}"
                    } else {
                        result.preprocessedCode
                    }
                }
                val previewLineCount = remember(displayText) {
                    LslScriptEditorLogic.lineCount(displayText)
                }
                val lineNumbersText = remember(previewLineCount) {
                    (1..previewLineCount).joinToString("\n")
                }
                val highlighted = remember(displayText, lslTransformation) {
                    lslTransformation.filter(AnnotatedString(displayText)).text
                }
                val previewVScroll = rememberScrollState()

                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .then(if (LocalCompactChromeUnifiedScroll.current) Modifier else Modifier.verticalScroll(previewVScroll))
                        .padding(vertical = LocalLinkpointDensity.current.menuItemVerticalPadding),
                ) {
                    Text(
                        text = lineNumbersText,
                        style = editorCodeStyle.copy(
                            fontFeatureSettings = "tnum",
                            color = lp.mutedOnSurface,
                        ),
                        modifier = Modifier
                            .width(gutterWidth)
                            .padding(horizontal = LocalLinkpointDensity.current.textButtonHorizontalPadding),
                    )
                    ThemedVerticalDivider(
                        modifier = Modifier.fillMaxHeight(),
                    )
                    SelectionContainer(
                        modifier = Modifier
                            .weight(1f)
                            .padding(horizontal = LocalLinkpointDensity.current.listSpacing),
                    ) {
                        Text(
                            text = highlighted,
                            style = editorCodeStyle.copy(color = cs.onSurface),
                            modifier = Modifier.testTag("lsl_preprocessed_code_text"),
                        )
                    }
                }
            }
        }

        // Bottom status bar inside preview area (matches Stitch design)
        ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(cs.surfaceContainerLow)
                .padding(horizontal = LocalLinkpointDensity.current.screenPadding, vertical = LocalLinkpointDensity.current.compactSpacing)
                .testTag("lsl_preprocessed_status_bar"),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
                modifier = Modifier.weight(1f),
            ) {
                val (statusIcon, statusTint, statusLabel) = when {
                    !config.enabled -> Triple(
                        LinkpointIcons.Status.Info,
                        cs.onSurfaceVariant,
                        stringResource(FeatureWorldToolsR.string.world_lsl_preproc_status_disabled),
                    )

                    result == null || isRunning -> Triple(
                        LinkpointIcons.Status.Info,
                        cs.onSurfaceVariant,
                        stringResource(FeatureWorldToolsR.string.world_lsl_preproc_running),
                    )

                    result.hasErrors -> Triple(
                        LinkpointIcons.Status.BadgeAlert,
                        cs.error,
                        pluralStringResource(
                            FeatureWorldToolsR.plurals.world_lsl_preproc_status_errors,
                            result.errors.size,
                            result.errors.size,
                        ),
                    )

                    else -> {
                        val activeLocale = LocalConfiguration.current.locales.get(0) ?: LocaleFormatters.defaultLocale()
                        val sizeKb = formatKiB(result.outputBytes, locale = activeLocale)
                        val maxKb = formatKiB(result.maxOutputBytes, locale = activeLocale)
                        Triple(
                            LinkpointIcons.Status.Confirm,
                            cs.secondary,
                            stringResource(FeatureWorldToolsR.string.world_lsl_preproc_status_clean, sizeKb, maxKb),
                        )
                    }
                }
                Icon(
                    imageVector = statusIcon,
                    contentDescription = null,
                    tint = statusTint,
                    modifier = Modifier.size(16.dp),
                )
                Text(
                    text = statusLabel,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (result?.hasErrors == true && config.enabled) cs.error else cs.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.testTag("lsl_preprocessed_status_text"),
                )
            }
            Text(
                text = stringResource(FeatureWorldToolsR.string.world_lsl_preproc_read_only_short),
                style = MaterialTheme.typography.labelSmall.copy(
                    fontFamily = LocalLinkpointLook.current.monoFontFamily,
                    fontWeight = FontWeight.Medium,
                ),
                color = cs.outline,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(start = LocalLinkpointDensity.current.textButtonHorizontalPadding),
            )
        }
    }
}

fun formatKiB(
    bytes: Int,
    locale: Locale = LocaleFormatters.defaultLocale(),
): String {
    val kib = bytes / 1024.0
    val formatter = NumberFormat.getNumberInstance(locale).apply {
        maximumFractionDigits = 1
        minimumFractionDigits = if (bytes % 1024 == 0) 0 else 1
    }
    return formatter.format(kib)
}
