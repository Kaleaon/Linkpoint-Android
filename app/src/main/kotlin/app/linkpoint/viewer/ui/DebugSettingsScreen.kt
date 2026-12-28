package app.linkpoint.viewer.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.DebugSettingEntry
import app.linkpoint.viewer.data.DebugSettingParseResult
import app.linkpoint.viewer.data.DebugSettingResetResult
import app.linkpoint.viewer.data.DebugSettingRollback
import app.linkpoint.viewer.data.DebugSettingValueParser
import app.linkpoint.viewer.data.DebugSettingWriteError
import app.linkpoint.viewer.data.DebugSettingWriteResult
import app.linkpoint.viewer.data.PrefValueType
import app.linkpoint.viewer.data.SettingsCategory
import app.linkpoint.viewer.data.TypedPrefValue
import app.linkpoint.viewer.finalizeDebugSettingRollback
import app.linkpoint.viewer.inspectDebugSettings
import app.linkpoint.viewer.resetDebugSetting
import app.linkpoint.viewer.restoreDebugSettingRollback
import app.linkpoint.viewer.theme.ContainerTone
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.theme.opaqueContainerColors
import app.linkpoint.viewer.ui.components.AdaptiveActionButtonGroup
import app.linkpoint.viewer.ui.components.AdaptiveSheetArchetype
import app.linkpoint.viewer.ui.components.LinkpointHorizontalScrollStrip
import app.linkpoint.viewer.ui.components.ResponsiveScreenContainer
import app.linkpoint.viewer.ui.components.ThemedBottomSheet
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSwitch
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.ThemedVerticalDivider
import app.linkpoint.viewer.ui.components.UNDO_SNACKBAR_TIMEOUT_MS
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.viewer.ui.components.resolveAccessibleTimeoutMs
import app.linkpoint.viewer.writeDebugSetting
import kotlinx.coroutines.delay

/**
 * Pure, JVM-testable filter for the Debug Settings preference list.
 *
 * Matches [query] (case-insensitive substring) across key name, resolved category label,
 * and current stringified value, optionally restricted by [selectedCategory] and [changedOnly].
 */
internal fun filterDebugSettings(
    entries: List<DebugSettingEntry>,
    query: String,
    selectedCategory: SettingsCategory?,
    changedOnly: Boolean,
    categoryLabelFor: (SettingsCategory) -> String = { it.wireKey },
): List<DebugSettingEntry> {
    val needle = query.trim().lowercase()
    return entries.filter { entry ->
        if (selectedCategory != null && entry.category != selectedCategory) return@filter false
        if (changedOnly && !entry.isModified) return@filter false
        if (needle.isEmpty()) return@filter true
        entry.key.lowercase().contains(needle) ||
            categoryLabelFor(entry.category).lowercase().contains(needle) ||
            entry.displayValue().lowercase().contains(needle)
    }
}

private data class DebugSettingUndoBannerState(
    val message: String,
    val rollback: DebugSettingRollback,
    val sequence: Int,
)

/**
 * Registry-backed Debug Settings inspector with live search, category filter chips,
 * Changed-only toggle, type-aware modal bottom sheet editor, Copy, per-key Reset to default,
 * and single-key Undo rollback.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DebugSettingsScreen(
    host: ViewerHost,
) {
    val ctx = LocalContext.current
    val cs = MaterialTheme.colorScheme
    val layout = LocalLinkpointLayout.current
    val look = LocalLinkpointLook.current
    val densityTokens = look.densityTokens
    val monoFontFamily = look.monoFontFamily
    val accessibilityManager = LocalAccessibilityManager.current
    val buttonShape = SettingsThemeStyle.buttonShape(layout)

    var refreshSeq by remember { mutableIntStateOf(0) }
    val allEntries = remember(host, refreshSeq) { host.inspectDebugSettings() }

    var searchQuery by remember { mutableStateOf("") }
    var selectedCategory by remember { mutableStateOf<SettingsCategory?>(null) }
    var changedOnly by remember { mutableStateOf(false) }
    var selectedEntryKey by remember { mutableStateOf<String?>(null) }
    var statusMessage by remember { mutableStateOf<String?>(null) }
    var undoBanner by remember { mutableStateOf<DebugSettingUndoBannerState?>(null) }
    var undoSeq by remember { mutableIntStateOf(0) }

    val categoryLabels = remember(ctx) {
        SettingsCategory.entries.associateWith { category -> ctx.getString(category.titleRes) }
    }

    val filteredEntries = remember(allEntries, searchQuery, selectedCategory, changedOnly, categoryLabels) {
        filterDebugSettings(
            entries = allEntries,
            query = searchQuery,
            selectedCategory = selectedCategory,
            changedOnly = changedOnly,
            categoryLabelFor = { categoryLabels[it] ?: it.wireKey },
        )
    }

    val selectedEntry = remember(allEntries, selectedEntryKey) {
        selectedEntryKey?.let { key -> allEntries.firstOrNull { it.key == key } }
    }

    DisposableEffect(host) {
        onDispose {
            val pending = undoBanner
            undoBanner = null
            if (pending != null) {
                host.finalizeDebugSettingRollback(pending.rollback)
            }
        }
    }

    LaunchedEffect(undoBanner?.sequence) {
        val active = undoBanner ?: return@LaunchedEffect
        val timeoutMs = resolveAccessibleTimeoutMs(
            baseTimeoutMs = UNDO_SNACKBAR_TIMEOUT_MS,
            accessibilityManager = accessibilityManager,
            containsText = true,
            containsControls = true,
        )
        if (timeoutMs != Long.MAX_VALUE) {
            delay(timeoutMs)
            if (undoBanner?.sequence == active.sequence) {
                undoBanner = null
                host.finalizeDebugSettingRollback(active.rollback)
            }
        }
    }

    ResponsiveScreenContainer(
        modifier = Modifier.fillMaxSize(),
    ) {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .testTag("debug_settings_screen"),
        ) {
            val effectiveFontScale = currentEffectiveFontScale()
            val foldHeaderIntoList = shouldFoldSearchFilterHeaderIntoList(
                availableHeight = maxHeight,
                effectiveFontScale = effectiveFontScale,
            )
            val stackFilterToggle = shouldStackDebugFilterToggle(
                availableWidth = maxWidth,
                effectiveFontScale = effectiveFontScale,
            )
            val stackRowValue = shouldStackDebugSettingValue(
                availableWidth = maxWidth,
                effectiveFontScale = effectiveFontScale,
            )
            val maxRowValueWidth = (maxWidth * 0.42f).coerceIn(96.dp, 240.dp)

            val headerContent: @Composable () -> Unit = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = densityTokens.listSpacing),
                    verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = SettingsThemeStyle.formatTitle(stringResource(R.string.debug_settings_title), layout),
                            style = MaterialTheme.typography.titleMedium,
                            color = cs.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        val countLabel = if (filteredEntries.size == allEntries.size) {
                            pluralStringResource(R.plurals.debug_settings_key_count, allEntries.size, allEntries.size)
                        } else {
                            pluralStringResource(R.plurals.debug_settings_filtered_count, allEntries.size, filteredEntries.size, allEntries.size)
                        }
                        Text(
                            text = countLabel,
                            style = MaterialTheme.typography.labelMedium.copy(fontFamily = monoFontFamily),
                            color = cs.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.testTag("debug_settings_key_count"),
                        )
                    }

                    ThemedTextField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("debug_settings_search_input"),
                        singleLine = true,
                        textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = monoFontFamily),
                        placeholder = {
                            Text(
                                text = stringResource(R.string.debug_settings_search_placeholder),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                        leadingIcon = {
                            Icon(
                                imageVector = LinkpointIcons.Action.Search,
                                contentDescription = null,
                                modifier = Modifier.size(20.dp),
                            )
                        },
                        trailingIcon = if (searchQuery.isNotEmpty()) {
                            {
                                ThemedIconButton(
                                    onClick = { searchQuery = "" },
                                    modifier = Modifier
                                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                        .testTag("debug_settings_search_clear"),
                                ) {
                                    Icon(
                                        imageVector = LinkpointIcons.Action.Close,
                                        contentDescription = stringResource(R.string.debug_settings_clear_search_cd),
                                        modifier = Modifier.size(20.dp),
                                    )
                                }
                            }
                        } else {
                            null
                        },
                        accessibilityLabel = stringResource(R.string.debug_settings_search_label),
                    )

                    val categoryChipsStrip: @Composable (Modifier) -> Unit = { stripModifier ->
                        LinkpointHorizontalScrollStrip(
                            modifier = stripModifier.testTag("debug_settings_category_strip"),
                            horizontalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            ThemedChip(
                                onClick = { selectedCategory = null },
                                selected = selectedCategory == null,
                                leadingIcon = if (selectedCategory == null) {
                                    {
                                        Icon(
                                            imageVector = LinkpointIcons.Status.Confirm,
                                            contentDescription = null,
                                            modifier = Modifier.size(16.dp),
                                        )
                                    }
                                } else {
                                    null
                                },
                                label = {
                                    Text(
                                        text = stringResource(R.string.debug_settings_category_all),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                },
                                modifier = Modifier.testTag("debug_settings_cat_all"),
                            )
                            for (category in SettingsCategory.entries) {
                                val isSelected = selectedCategory == category
                                ThemedChip(
                                    onClick = { selectedCategory = if (isSelected) null else category },
                                    selected = isSelected,
                                    leadingIcon = if (isSelected) {
                                        {
                                            Icon(
                                                imageVector = LinkpointIcons.Status.Confirm,
                                                contentDescription = null,
                                                modifier = Modifier.size(16.dp),
                                            )
                                        }
                                    } else {
                                        null
                                    },
                                    label = {
                                        Text(
                                            text = categoryLabels[category] ?: category.wireKey,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    },
                                    modifier = Modifier.testTag("debug_settings_cat_${category.wireKey}"),
                                )
                            }
                        }
                    }

                    val changedOnlyToggle: @Composable (Modifier) -> Unit = { toggleModifier ->
                        Row(
                            modifier = toggleModifier,
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(densityTokens.compactSpacing),
                        ) {
                            val changedOnlyLabel = stringResource(R.string.debug_settings_changed_only)
                            Text(
                                text = changedOnlyLabel,
                                style = MaterialTheme.typography.bodySmall,
                                color = cs.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = if (stackFilterToggle) Modifier.weight(1f, fill = false) else Modifier,
                            )
                            ThemedSwitch(
                                checked = changedOnly,
                                onCheckedChange = { changedOnly = it },
                                modifier = Modifier
                                    .testTag("debug_settings_changed_only_switch")
                                    .semantics { contentDescription = changedOnlyLabel },
                            )
                        }
                    }

                    if (stackFilterToggle) {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(densityTokens.compactSpacing),
                        ) {
                            categoryChipsStrip(Modifier.fillMaxWidth())
                            changedOnlyToggle(Modifier.fillMaxWidth())
                        }
                    } else {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
                        ) {
                            categoryChipsStrip(Modifier.weight(1f))
                            ThemedVerticalDivider(
                                modifier = Modifier.height(24.dp),
                                color = cs.outlineVariant,
                            )
                            changedOnlyToggle(Modifier)
                        }
                    }

                    val activeUndo = undoBanner
                    if (activeUndo != null) {
                        val bannerColors = cs.opaqueContainerColors(ContainerTone.SECONDARY)
                        ThemedSurface(
                            containerColor = bannerColors.container,
                            contentColor = bannerColors.content,
                            shape = look.cardShape,
                            modifier = Modifier
                                .fillMaxWidth()
                                .linkpointPoliteStatus(activeUndo.message)
                                .testTag("debug_settings_undo_banner"),
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = densityTokens.cardPadding, vertical = densityTokens.listSpacing),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
                            ) {
                                Text(
                                    text = activeUndo.message,
                                    style = MaterialTheme.typography.bodySmall,
                                    modifier = Modifier.weight(1f),
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                ThemedButton(
                                    onClick = {
                                        val reverted = host.restoreDebugSettingRollback(activeUndo.rollback)
                                        undoBanner = null
                                        if (reverted) {
                                            refreshSeq += 1
                                            statusMessage = ctx.getString(
                                                R.string.debug_settings_undid_status,
                                                activeUndo.rollback.key,
                                            )
                                        }
                                    },
                                    shape = buttonShape,
                                    variant = ThemedButtonVariant.OUTLINED,
                                    modifier = Modifier
                                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                        .testTag("debug_settings_undo_button"),
                                ) {
                                    Text(stringResource(R.string.shell_undo_action))
                                }
                            }
                        }
                    } else if (!statusMessage.isNullOrBlank()) {
                        val infoColors = cs.opaqueContainerColors(ContainerTone.SECONDARY)
                        ThemedSurface(
                            containerColor = infoColors.container,
                            contentColor = infoColors.content,
                            shape = look.cardShape,
                            modifier = Modifier
                                .fillMaxWidth()
                                .linkpointPoliteStatus(statusMessage.orEmpty())
                                .testTag("debug_settings_status_banner"),
                        ) {
                            Text(
                                text = statusMessage.orEmpty(),
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.padding(horizontal = densityTokens.cardPadding, vertical = densityTokens.listSpacing),
                            )
                        }
                    }
                }
            }

            val emptyStateContent: @Composable (Modifier) -> Unit = { emptyModifier ->
                Box(
                    modifier = emptyModifier
                        .padding(densityTokens.sectionSpacing)
                        .testTag("debug_settings_empty_state"),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = if (searchQuery.isNotBlank()) {
                            stringResource(R.string.debug_settings_empty_search, searchQuery.trim())
                        } else {
                            stringResource(R.string.debug_settings_empty_changed)
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = cs.onSurfaceVariant,
                    )
                }
            }

            if (foldHeaderIntoList) {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxSize()
                        .testTag("debug_settings_list"),
                    contentPadding = PaddingValues(
                        top = densityTokens.compactSpacing,
                        bottom = densityTokens.sectionSpacing,
                    ).withShellOverlayBottom(),
                    verticalArrangement = Arrangement.spacedBy(look.cardStackSpacing),
                ) {
                    item(key = "debug_settings_header") {
                        headerContent()
                    }
                    if (filteredEntries.isEmpty()) {
                        item(key = "debug_settings_empty_state") {
                            emptyStateContent(Modifier.fillMaxWidth())
                        }
                    } else {
                        items(
                            items = filteredEntries,
                            key = { it.key },
                        ) { entry ->
                            DebugSettingRow(
                                entry = entry,
                                categoryLabel = categoryLabels[entry.category] ?: entry.category.wireKey,
                                typeLabel = prefTypeLabel(entry.valueType),
                                stackValueBelow = stackRowValue,
                                maxValueWidth = maxRowValueWidth,
                                onClick = { selectedEntryKey = entry.key },
                            )
                        }
                    }
                }
            } else {
                Column(modifier = Modifier.fillMaxSize()) {
                    headerContent()
                    if (filteredEntries.isEmpty()) {
                        emptyStateContent(Modifier.fillMaxSize())
                    } else {
                        LazyColumn(
                            modifier = Modifier
                                .fillMaxSize()
                                .testTag("debug_settings_list"),
                            contentPadding = PaddingValues(
                                top = densityTokens.compactSpacing,
                                bottom = densityTokens.sectionSpacing,
                            ).withShellOverlayBottom(),
                            verticalArrangement = Arrangement.spacedBy(look.cardStackSpacing),
                        ) {
                            items(
                                items = filteredEntries,
                                key = { it.key },
                            ) { entry ->
                                DebugSettingRow(
                                    entry = entry,
                                    categoryLabel = categoryLabels[entry.category] ?: entry.category.wireKey,
                                    typeLabel = prefTypeLabel(entry.valueType),
                                    stackValueBelow = stackRowValue,
                                    maxValueWidth = maxRowValueWidth,
                                    onClick = { selectedEntryKey = entry.key },
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (selectedEntry != null) {
        DebugSettingEditorSheet(
            entry = selectedEntry,
            categoryLabel = categoryLabels[selectedEntry.category] ?: selectedEntry.category.wireKey,
            typeLabel = prefTypeLabel(selectedEntry.valueType),
            buttonShape = buttonShape,
            onDismiss = { selectedEntryKey = null },
            onCopy = { copiedText ->
                copyDebugSettingToClipboard(ctx, selectedEntry.key, copiedText)
                statusMessage = ctx.getString(R.string.debug_settings_copied_status, selectedEntry.key)
            },
            onReset = {
                when (val result = host.resetDebugSetting(selectedEntry.key)) {
                    is DebugSettingResetResult.Success -> {
                        undoBanner?.let { previous ->
                            host.finalizeDebugSettingRollback(previous.rollback)
                        }
                        refreshSeq += 1
                        selectedEntryKey = null
                        statusMessage = null
                        undoSeq += 1
                        undoBanner = DebugSettingUndoBannerState(
                            message = ctx.getString(R.string.debug_settings_reset_status, result.key),
                            rollback = result.rollback,
                            sequence = undoSeq,
                        )
                        null
                    }

                    is DebugSettingResetResult.Failure -> errorMessageFor(ctx, result.error)
                }
            },
            onApply = { typedValue ->
                when (val result = host.writeDebugSetting(selectedEntry.key, typedValue)) {
                    is DebugSettingWriteResult.Success -> {
                        undoBanner?.let { previous ->
                            host.finalizeDebugSettingRollback(previous.rollback)
                        }
                        refreshSeq += 1
                        selectedEntryKey = null
                        statusMessage = null
                        undoSeq += 1
                        undoBanner = DebugSettingUndoBannerState(
                            message = ctx.getString(R.string.debug_settings_applied_status, result.key),
                            rollback = result.rollback,
                            sequence = undoSeq,
                        )
                        null
                    }

                    is DebugSettingWriteResult.Failure -> errorMessageFor(ctx, result.error)
                }
            },
        )
    }
}

@Composable
private fun DebugSettingRow(
    entry: DebugSettingEntry,
    categoryLabel: String,
    typeLabel: String,
    stackValueBelow: Boolean,
    maxValueWidth: Dp,
    onClick: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val densityTokens = look.densityTokens
    val monoFontFamily = look.monoFontFamily
    ThemedCard(
        onClick = onClick,
        contentPadding = PaddingValues(
            horizontal = densityTokens.cardPadding,
            vertical = densityTokens.listSpacing,
        ),
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 64.dp)
            .testTag("debug_setting_row_${entry.key}"),
    ) {
        if (stackValueBelow) {
            Column(modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = entry.key,
                    style = MaterialTheme.typography.labelMedium.copy(
                        fontFamily = monoFontFamily,
                        fontWeight = FontWeight.Medium,
                    ),
                    color = cs.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = "$categoryLabel · $typeLabel",
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(densityTokens.microSpacing))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(densityTokens.compactSpacing),
                ) {
                    Text(
                        text = entry.displayValue(),
                        style = MaterialTheme.typography.bodySmall.copy(fontFamily = monoFontFamily),
                        color = if (entry.isModified) cs.primary else cs.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (entry.isModified) {
                        Text(
                            text = stringResource(R.string.debug_settings_modified_badge),
                            style = MaterialTheme.typography.labelSmall,
                            color = cs.tertiary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        } else {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(densityTokens.cardPadding),
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = entry.key,
                        style = MaterialTheme.typography.labelMedium.copy(
                            fontFamily = monoFontFamily,
                            fontWeight = FontWeight.Medium,
                        ),
                        color = cs.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = "$categoryLabel · $typeLabel",
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Column(
                    modifier = Modifier.widthIn(max = maxValueWidth),
                    horizontalAlignment = Alignment.End,
                ) {
                    Text(
                        text = entry.displayValue(),
                        style = MaterialTheme.typography.bodySmall.copy(fontFamily = monoFontFamily),
                        color = if (entry.isModified) cs.primary else cs.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (entry.isModified) {
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = stringResource(R.string.debug_settings_modified_badge),
                            style = MaterialTheme.typography.labelSmall,
                            color = cs.tertiary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DebugSettingEditorSheet(
    entry: DebugSettingEntry,
    categoryLabel: String,
    typeLabel: String,
    buttonShape: Shape,
    onDismiss: () -> Unit,
    onCopy: (String) -> Unit,
    onReset: () -> String?,
    onApply: (TypedPrefValue) -> String?,
) {
    val ctx = LocalContext.current
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val densityTokens = look.densityTokens
    val monoFontFamily = look.monoFontFamily
    var textValue by remember(entry.key, entry.storedValue) {
        mutableStateOf(
            when (val stored = entry.storedValue) {
                null -> ""
                is TypedPrefValue.StringVal -> stored.value
                is TypedPrefValue.BooleanVal -> stored.value.toString()
                is TypedPrefValue.IntVal -> stored.value.toString()
                is TypedPrefValue.LongVal -> stored.value.toString()
                is TypedPrefValue.FloatVal -> stored.value.toString()
            },
        )
    }
    var boolValue by remember(entry.key, entry.storedValue) {
        mutableStateOf((entry.storedValue as? TypedPrefValue.BooleanVal)?.value ?: false)
    }
    var errorMessage by remember(entry.key, entry.storedValue) { mutableStateOf<String?>(null) }

    val subtitle = buildString {
        append(categoryLabel)
        append(" · ")
        append(typeLabel)
        if (entry.isModified) {
            append(" · ")
            append(ctx.getString(R.string.debug_settings_modified_badge))
        }
    }

    ThemedBottomSheet(
        onDismissRequest = onDismiss,
        title = entry.key,
        subtitle = subtitle,
        archetype = AdaptiveSheetArchetype.CONTENT_READER,
        modifier = Modifier.testTag("debug_settings_editor_sheet"),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = densityTokens.cardPadding, vertical = densityTokens.listSpacing),
            verticalArrangement = Arrangement.spacedBy(densityTokens.sectionSpacing),
        ) {
            if (entry.valueType == PrefValueType.BOOLEAN) {
                ThemedSwitchRow(
                    title = if (boolValue) {
                        stringResource(R.string.debug_settings_boolean_on)
                    } else {
                        stringResource(R.string.debug_settings_boolean_off)
                    },
                    summary = stringResource(R.string.debug_settings_boolean_summary),
                    checked = boolValue,
                    onCheckedChange = {
                        boolValue = it
                        errorMessage = null
                    },
                    modifier = Modifier.testTag("debug_settings_editor_boolean_switch"),
                )
            } else {
                val keyboardType = when (entry.valueType) {
                    PrefValueType.INT, PrefValueType.LONG -> KeyboardType.Number
                    PrefValueType.FLOAT -> KeyboardType.Decimal
                    PrefValueType.STRING, PrefValueType.BOOLEAN -> KeyboardType.Text
                }
                ThemedTextField(
                    value = textValue,
                    onValueChange = {
                        textValue = it
                        errorMessage = null
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("debug_settings_editor_value_input"),
                    singleLine = entry.valueType != PrefValueType.STRING,
                    textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = monoFontFamily),
                    label = {
                        Text(stringResource(R.string.debug_settings_value_label, typeLabel))
                    },
                    keyboardOptions = KeyboardOptions(keyboardType = keyboardType),
                    isError = errorMessage != null,
                    errorMessage = errorMessage,
                )
            }

            if (entry.valueType == PrefValueType.BOOLEAN && errorMessage != null) {
                Text(
                    text = errorMessage.orEmpty(),
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.error,
                    modifier = Modifier.testTag("debug_settings_editor_error"),
                )
            }

            AdaptiveActionButtonGroup(
                modifier = Modifier.fillMaxWidth(),
                horizontalSpacing = densityTokens.listSpacing,
            ) { itemModifier ->
                ThemedButton(
                    onClick = {
                        val copyVal = if (entry.valueType == PrefValueType.BOOLEAN) {
                            boolValue.toString()
                        } else if (textValue.isNotEmpty() || entry.isModified) {
                            textValue
                        } else {
                            entry.displayValue()
                        }
                        onCopy("${entry.key} = $copyVal")
                    },
                    shape = buttonShape,
                    variant = ThemedButtonVariant.OUTLINED,
                    modifier = itemModifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("debug_settings_editor_copy_button"),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Action.Copy,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(densityTokens.compactSpacing))
                    Text(stringResource(R.string.debug_settings_action_copy))
                }

                ThemedButton(
                    onClick = {
                        val failure = onReset()
                        if (failure != null) errorMessage = failure
                    },
                    shape = buttonShape,
                    variant = ThemedButtonVariant.OUTLINED,
                    modifier = itemModifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("debug_settings_editor_reset_button"),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Action.ResetUndo,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(densityTokens.compactSpacing))
                    Text(
                        text = stringResource(R.string.debug_settings_action_reset),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                ThemedButton(
                    onClick = {
                        val typed = if (entry.valueType == PrefValueType.BOOLEAN) {
                            TypedPrefValue.BooleanVal(boolValue)
                        } else {
                            when (val parsed = DebugSettingValueParser.parse(textValue, entry.valueType)) {
                                is DebugSettingParseResult.Success -> parsed.value

                                is DebugSettingParseResult.Failure -> {
                                    errorMessage = errorMessageFor(ctx, parsed.error)
                                    return@ThemedButton
                                }
                            }
                        }
                        val failure = onApply(typed)
                        if (failure != null) errorMessage = failure
                    },
                    shape = buttonShape,
                    variant = ThemedButtonVariant.PRIMARY,
                    modifier = itemModifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("debug_settings_editor_apply_button"),
                ) {
                    Text(stringResource(R.string.debug_settings_action_apply))
                }
            }
        }
    }
}

@Composable
private fun prefTypeLabel(type: PrefValueType): String = when (type) {
    PrefValueType.STRING -> stringResource(R.string.debug_settings_type_string)
    PrefValueType.BOOLEAN -> stringResource(R.string.debug_settings_type_boolean)
    PrefValueType.INT -> stringResource(R.string.debug_settings_type_int)
    PrefValueType.LONG -> stringResource(R.string.debug_settings_type_long)
    PrefValueType.FLOAT -> stringResource(R.string.debug_settings_type_float)
}

private fun errorMessageFor(ctx: Context, error: DebugSettingWriteError): String = when (error) {
    DebugSettingWriteError.FORBIDDEN_OR_UNKNOWN_KEY -> ctx.getString(R.string.debug_settings_error_forbidden_key)
    DebugSettingWriteError.TYPE_MISMATCH -> ctx.getString(R.string.debug_settings_error_type_mismatch)
    DebugSettingWriteError.INVALID_NUMBER -> ctx.getString(R.string.debug_settings_error_invalid_number)
    DebugSettingWriteError.NON_FINITE_FLOAT -> ctx.getString(R.string.debug_settings_error_non_finite_float)
    DebugSettingWriteError.DISALLOWED_BUG_ENDPOINT -> ctx.getString(R.string.debug_settings_error_disallowed_endpoint)
    DebugSettingWriteError.INVALID_LOCALE -> ctx.getString(R.string.debug_settings_error_invalid_locale)
    DebugSettingWriteError.INVALID_TRANSLATION_LANGUAGE -> ctx.getString(R.string.debug_settings_error_invalid_translation_lang)
}

private fun copyDebugSettingToClipboard(context: Context, key: String, text: String) {
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
    clipboard.setPrimaryClip(ClipData.newPlainText(key, text))
}
