package app.linkpoint.viewer.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.R
import app.linkpoint.viewer.data.QuickPrefsLayoutSettings
import app.linkpoint.viewer.data.QuickPrefsPinnedControl
import app.linkpoint.viewer.data.SettingsCategory
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.AdaptiveActionButtonGroup
import app.linkpoint.viewer.ui.components.AdaptiveContentActionRow
import app.linkpoint.viewer.ui.components.AdaptiveSheetArchetype
import app.linkpoint.viewer.ui.components.CompactChromeAdaptiveList
import app.linkpoint.viewer.ui.components.LocalCompactChromeUnifiedScroll
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.ThemedAlertDialog
import app.linkpoint.viewer.ui.components.ThemedBottomSheet
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedSearchTextField
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.rememberThemedControlStateTokens
import app.linkpoint.viewer.ui.components.resolveThemedCardRuleAwareHorizontalPadding
import java.util.Locale
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

@StringRes
internal fun quickPrefsSectionLabelRes(sectionId: String): Int = when (sectionId) {
    QuickPrefsLayoutSettings.SECTION_QUICK_ROUTINES -> R.string.world_quick_prefs_section_quick_routines
    QuickPrefsLayoutSettings.SECTION_POSE_STAND -> R.string.world_quick_prefs_section_pose_stand
    QuickPrefsLayoutSettings.SECTION_PRIVACY -> R.string.world_quick_prefs_section_privacy
    QuickPrefsLayoutSettings.SECTION_PRESENCE -> R.string.world_quick_prefs_section_presence
    QuickPrefsLayoutSettings.SECTION_AUDIO -> R.string.world_quick_prefs_section_audio
    QuickPrefsLayoutSettings.SECTION_SKY_LIGHTING -> R.string.world_quick_prefs_section_sky_lighting
    QuickPrefsLayoutSettings.SECTION_GRAPHICS_PERF -> R.string.world_quick_prefs_section_graphics_perf
    QuickPrefsLayoutSettings.SECTION_CAMERA_MOTION -> R.string.world_quick_prefs_section_camera_motion
    QuickPrefsLayoutSettings.SECTION_TOUCH_INPUT -> R.string.world_quick_prefs_section_touch_input
    QuickPrefsLayoutSettings.SECTION_LABELS -> R.string.world_quick_prefs_section_labels
    QuickPrefsLayoutSettings.SECTION_PARCEL -> R.string.world_quick_prefs_section_parcel
    QuickPrefsLayoutSettings.SECTION_BEACONS -> R.string.world_quick_prefs_section_beacons
    QuickPrefsLayoutSettings.SECTION_HUD_LAYOUT -> R.string.world_quick_prefs_section_hud_layout
    else -> R.string.world_quick_prefs_section_quick_routines
}

/**
 * Inline Edit Mode body for [QuickPrefsDrawer], matching the approved Quick-Prefs Edit Mode layout:
 * pinned controls with reorder/rename/remove actions, an Add Setting CTA, and built-in sections
 * with reorder and visibility toggles.
 */
@Composable
internal fun QuickPrefsEditModeContent(
    layout: QuickPrefsLayoutSettings,
    onMovePinnedUp: (String) -> Unit,
    onMovePinnedDown: (String) -> Unit,
    onEditPinned: (QuickPrefsPinnedControl) -> Unit,
    onRemovePinned: (String) -> Unit,
    onOpenAddSetting: () -> Unit,
    onMoveSectionUp: (String) -> Unit,
    onMoveSectionDown: (String) -> Unit,
    onToggleSectionHidden: (String) -> Unit,
    modifier: Modifier = Modifier,
    developerModeEnabled: Boolean = false,
) {
    val cs = MaterialTheme.colorScheme
    val density = LocalLinkpointLook.current.densityTokens
    val normalized = layout.normalized(QuickPrefsCatalog.validPrefKeys)
    val visiblePinnedControls = QuickPrefsCatalog.visiblePinnedControls(
        pinnedControls = normalized.pinnedControls,
        developerModeEnabled = developerModeEnabled,
    )

    Column(
        modifier = modifier
            .fillMaxWidth()
            .testTag("quick_prefs_edit_mode_content"),
        verticalArrangement = Arrangement.spacedBy(density.listSpacing),
    ) {
        // ---- PINNED CONTROLS header + count pill ----
        AdaptiveCompactEntityHeader(
            title = {
                ThemedSectionTitle(stringResource(R.string.world_quick_prefs_edit_pinned_header))
            },
            trailing = {
                ThemedSurface(
                    role = ThemedSurfaceRole.BADGE,
                    contentPadding = PaddingValues(horizontal = LocalLinkpointDensity.current.textButtonHorizontalPadding, vertical = 2.dp),
                    modifier =
                    Modifier
                        .semantics(mergeDescendants = true) {}
                        .testTag("quick_prefs_edit_pinned_count"),
                ) {
                    val contentCs = MaterialTheme.colorScheme
                    Text(
                        text = visiblePinnedControls.size.toString(),
                        style = MaterialTheme.typography.labelSmall,
                        color = contentCs.primary,
                    )
                }
            },
        )

        if (visiblePinnedControls.isEmpty()) {
            Text(
                text = stringResource(R.string.world_quick_prefs_edit_no_pinned_hint),
                style = MaterialTheme.typography.bodySmall,
                color = cs.onSurfaceVariant,
                modifier = Modifier.testTag("quick_prefs_edit_no_pinned_hint"),
            )
        } else {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(density.compactSpacing),
            ) {
                visiblePinnedControls.forEachIndexed { index, (pinned, entry) ->
                    val title = pinned.customLabel ?: stringResource(entry.titleRes)
                    val subtitle = QuickPrefsCatalog.controlTypeSummary(entry, pinned)
                    QuickPrefsEditPinnedRow(
                        pinned = pinned,
                        title = title,
                        subtitle = subtitle,
                        canMoveUp = index > 0,
                        canMoveDown = index < visiblePinnedControls.lastIndex,
                        onMoveUp = { onMovePinnedUp(pinned.id) },
                        onMoveDown = { onMovePinnedDown(pinned.id) },
                        onRename = { onEditPinned(pinned) },
                        onRemove = { onRemovePinned(pinned.id) },
                    )
                }
            }
        }

        // ---- Add Setting button ----
        ThemedButton(
            onClick = onOpenAddSetting,
            variant = ThemedButtonVariant.OUTLINED,
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                .testTag("quick_prefs_add_setting_button"),
        ) {
            Icon(
                imageVector = LinkpointIcons.Action.Add,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.width(LocalLinkpointDensity.current.compactSpacing))
            Text(stringResource(R.string.world_quick_prefs_edit_add_setting))
        }

        ThemedHorizontalDivider()

        // ---- SECTIONS header + reorderable visibility rows ----
        ThemedSectionTitle(stringResource(R.string.world_quick_prefs_edit_sections_header))

        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(density.compactSpacing),
        ) {
            val sections = normalized.sectionOrder
            sections.forEachIndexed { index, sectionId ->
                val title = stringResource(quickPrefsSectionLabelRes(sectionId))
                val isHidden = normalized.isSectionHidden(sectionId)
                QuickPrefsEditSectionRow(
                    sectionId = sectionId,
                    title = title,
                    isHidden = isHidden,
                    canMoveUp = index > 0,
                    canMoveDown = index < sections.lastIndex,
                    onMoveUp = { onMoveSectionUp(sectionId) },
                    onMoveDown = { onMoveSectionDown(sectionId) },
                    onToggleHidden = { onToggleSectionHidden(sectionId) },
                )
            }
        }
    }
}

@Composable
private fun QuickPrefsEditPinnedRow(
    pinned: QuickPrefsPinnedControl,
    title: String,
    subtitle: String,
    canMoveUp: Boolean,
    canMoveDown: Boolean,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
    onRename: () -> Unit,
    onRemove: () -> Unit,
) {
    ThemedSurface(
        role = ThemedSurfaceRole.CARD,
        contentPadding = PaddingValues(horizontal = LocalLinkpointDensity.current.microSpacing, vertical = LocalLinkpointDensity.current.microSpacing),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("quick_prefs_edit_pinned_row_${pinned.prefKey}"),
    ) {
        val contentCs = MaterialTheme.colorScheme
        val stateTokens = rememberThemedControlStateTokens()
        AdaptiveContentActionRow(
            content = {
                ThemedIconButton(
                    onClick = onMoveUp,
                    enabled = canMoveUp,
                    minSize = 48.dp,
                    modifier = Modifier.testTag("quick_prefs_edit_pinned_up_${pinned.prefKey}"),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Nav.ChevronUp,
                        contentDescription = stringResource(R.string.world_quick_prefs_edit_move_up_cd, title),
                        tint = if (canMoveUp) contentCs.onSurfaceVariant else stateTokens.iconButtonDisabledContentColor,
                    )
                }
                ThemedIconButton(
                    onClick = onMoveDown,
                    enabled = canMoveDown,
                    minSize = 48.dp,
                    modifier = Modifier.testTag("quick_prefs_edit_pinned_down_${pinned.prefKey}"),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Nav.ChevronDown,
                        contentDescription = stringResource(R.string.world_quick_prefs_edit_move_down_cd, title),
                        tint = if (canMoveDown) contentCs.onSurfaceVariant else stateTokens.iconButtonDisabledContentColor,
                    )
                }
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .padding(horizontal = LocalLinkpointDensity.current.microSpacing),
                ) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleSmall,
                        color = contentCs.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = contentCs.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            },
            actions = {
                ThemedIconButton(
                    onClick = onRename,
                    minSize = 48.dp,
                    modifier = Modifier.testTag("quick_prefs_edit_pinned_rename_${pinned.prefKey}"),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Action.Edit,
                        contentDescription = stringResource(R.string.world_quick_prefs_edit_rename_cd, title),
                        tint = contentCs.onSurfaceVariant,
                    )
                }
                ThemedIconButton(
                    onClick = onRemove,
                    minSize = 48.dp,
                    modifier = Modifier.testTag("quick_prefs_edit_pinned_remove_${pinned.prefKey}"),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Action.Close,
                        contentDescription = stringResource(R.string.world_quick_prefs_edit_remove_cd, title),
                        tint = contentCs.onSurfaceVariant,
                    )
                }
            },
        )
    }
}

@Composable
private fun QuickPrefsEditSectionRow(
    sectionId: String,
    title: String,
    isHidden: Boolean,
    canMoveUp: Boolean,
    canMoveDown: Boolean,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
    onToggleHidden: () -> Unit,
) {
    ThemedSurface(
        role = ThemedSurfaceRole.CARD,
        containerColor = if (isHidden) MaterialTheme.colorScheme.surfaceContainerLow else null,
        contentPadding = PaddingValues(horizontal = LocalLinkpointDensity.current.microSpacing, vertical = 2.dp),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("quick_prefs_edit_section_row_$sectionId"),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val stateTokens = rememberThemedControlStateTokens()
            ThemedIconButton(
                onClick = onMoveUp,
                enabled = canMoveUp,
                minSize = 48.dp,
                modifier = Modifier.testTag("quick_prefs_edit_section_up_$sectionId"),
            ) {
                Icon(
                    imageVector = LinkpointIcons.Nav.ChevronUp,
                    contentDescription = stringResource(R.string.world_quick_prefs_edit_move_up_cd, title),
                    tint = if (canMoveUp) contentCs.onSurfaceVariant else stateTokens.iconButtonDisabledContentColor,
                )
            }
            ThemedIconButton(
                onClick = onMoveDown,
                enabled = canMoveDown,
                minSize = 48.dp,
                modifier = Modifier.testTag("quick_prefs_edit_section_down_$sectionId"),
            ) {
                Icon(
                    imageVector = LinkpointIcons.Nav.ChevronDown,
                    contentDescription = stringResource(R.string.world_quick_prefs_edit_move_down_cd, title),
                    tint = if (canMoveDown) contentCs.onSurfaceVariant else stateTokens.iconButtonDisabledContentColor,
                )
            }
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                color = if (isHidden) contentCs.onSurfaceVariant else contentCs.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = LocalLinkpointDensity.current.microSpacing),
            )
            ThemedIconButton(
                onClick = onToggleHidden,
                minSize = 48.dp,
                checked = !isHidden,
                modifier = Modifier.testTag("quick_prefs_edit_section_visibility_$sectionId"),
            ) {
                Icon(
                    imageVector = if (isHidden) {
                        LinkpointIcons.Action.VisibilityOff
                    } else {
                        LinkpointIcons.Action.VisibilityOn
                    },
                    contentDescription = if (isHidden) {
                        stringResource(R.string.world_quick_prefs_edit_show_section_cd, title)
                    } else {
                        stringResource(R.string.world_quick_prefs_edit_hide_section_cd, title)
                    },
                    tint = if (isHidden) contentCs.onSurfaceVariant else contentCs.primary,
                )
            }
        }
    }
}

/**
 * Dialog for renaming a pinned control and (for numeric sliders) optionally customizing min, max,
 * and step bounds.
 */
@Composable
internal fun QuickPrefsEditPinnedDialog(
    pinned: QuickPrefsPinnedControl,
    entry: QuickPrefsCatalogEntry,
    onDismiss: () -> Unit,
    onSave: (customLabel: String?, customMin: Float?, customMax: Float?, customStep: Float?) -> Unit,
) {
    val densityTokens = LocalLinkpointLook.current.densityTokens
    val activeLocale = LocalConfiguration.current.locales.get(0) ?: LocaleFormatters.defaultLocale()
    val defaultTitle = stringResource(entry.titleRes)
    var labelText by remember(pinned.id) { mutableStateOf(pinned.customLabel.orEmpty()) }
    val sliderSpec = entry.control as? QuickPrefsControlSpec.Slider
    var minText by remember(pinned.id, activeLocale) {
        mutableStateOf(pinned.customMin?.let { formatBoundNumber(it, activeLocale) }.orEmpty())
    }
    var maxText by remember(pinned.id, activeLocale) {
        mutableStateOf(pinned.customMax?.let { formatBoundNumber(it, activeLocale) }.orEmpty())
    }
    var stepText by remember(pinned.id, activeLocale) {
        mutableStateOf(pinned.customStep?.let { formatBoundNumber(it, activeLocale) }.orEmpty())
    }

    ThemedAlertDialog(
        onDismissRequest = onDismiss,
        title = stringResource(R.string.world_quick_prefs_edit_rename_dialog_title),
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
            ) {
                ThemedTextField(
                    value = labelText,
                    onValueChange = { labelText = it },
                    label = { Text(stringResource(R.string.world_quick_prefs_edit_rename_label_field)) },
                    placeholder = { Text(stringResource(R.string.world_quick_prefs_edit_rename_label_hint, defaultTitle)) },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("quick_prefs_rename_input"),
                )
                if (sliderSpec != null) {
                    AdaptiveActionButtonGroup(
                        horizontalSpacing = densityTokens.listSpacing,
                        verticalSpacing = densityTokens.listSpacing,
                    ) { itemModifier ->
                        ThemedTextField(
                            value = minText,
                            onValueChange = { minText = it },
                            label = {
                                Text(
                                    stringResource(
                                        R.string.world_quick_prefs_edit_bounds_min_label,
                                        formatBoundNumber(sliderSpec.defaultMin, activeLocale),
                                    ),
                                )
                            },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            singleLine = true,
                            modifier = itemModifier.testTag("quick_prefs_bounds_min_input"),
                        )
                        ThemedTextField(
                            value = maxText,
                            onValueChange = { maxText = it },
                            label = {
                                Text(
                                    stringResource(
                                        R.string.world_quick_prefs_edit_bounds_max_label,
                                        formatBoundNumber(sliderSpec.defaultMax, activeLocale),
                                    ),
                                )
                            },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            singleLine = true,
                            modifier = itemModifier.testTag("quick_prefs_bounds_max_input"),
                        )
                    }
                    ThemedTextField(
                        value = stepText,
                        onValueChange = { stepText = it },
                        label = {
                            Text(
                                stringResource(
                                    R.string.world_quick_prefs_edit_bounds_step_label,
                                    formatBoundNumber(sliderSpec.defaultStep, activeLocale),
                                ),
                            )
                        },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("quick_prefs_bounds_step_input"),
                    )
                }
            }
        },
        confirmButton = {
            ThemedButton(
                onClick = {
                    val parsedMin = LocaleFormatters.parseDecimalFloat(minText, activeLocale)
                    val parsedMax = LocaleFormatters.parseDecimalFloat(maxText, activeLocale)
                    val parsedStep = LocaleFormatters.parseDecimalFloat(stepText, activeLocale)
                    onSave(
                        labelText.trim().takeIf { it.isNotEmpty() },
                        parsedMin,
                        parsedMax,
                        parsedStep,
                    )
                },
                variant = ThemedButtonVariant.PRIMARY,
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag("quick_prefs_rename_save"),
            ) {
                Text(stringResource(R.string.world_hud_macro_save_button))
            }
        },
        dismissButton = {
            ThemedButton(
                onClick = onDismiss,
                variant = ThemedButtonVariant.TEXT,
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag("quick_prefs_rename_cancel"),
            ) {
                Text(stringResource(android.R.string.cancel))
            }
        },
    )
}

/** Confirmation dialog for two-tap Reset to Defaults in Quick-Prefs Edit Mode. */
@Composable
internal fun QuickPrefsResetLayoutDialog(
    onDismiss: () -> Unit,
    onConfirmReset: () -> Unit,
) {
    ThemedAlertDialog(
        onDismissRequest = onDismiss,
        title = stringResource(R.string.world_quick_prefs_edit_reset_confirm_title),
        text = { Text(stringResource(R.string.world_quick_prefs_edit_reset_confirm_body)) },
        confirmButton = {
            ThemedButton(
                onClick = onConfirmReset,
                variant = ThemedButtonVariant.PRIMARY,
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag("quick_prefs_reset_confirm"),
            ) {
                Text(stringResource(FeatureWorldToolsR.string.world_quick_prefs_edit_reset))
            }
        },
        dismissButton = {
            ThemedButton(
                onClick = onDismiss,
                variant = ThemedButtonVariant.TEXT,
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag("quick_prefs_reset_cancel"),
            ) {
                Text(stringResource(android.R.string.cancel))
            }
        },
    )
}

/**
 * Searchable, category-filtered bottom sheet for pinning curated [QuickPrefsCatalog] settings.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun QuickPrefsAddSettingSheet(
    pinnedPrefKeys: Set<String>,
    onPinSetting: (QuickPrefsCatalogEntry) -> Unit,
    onUnpinSetting: (String) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    developerModeEnabled: Boolean = false,
) {
    val ctx = LocalContext.current
    val densityTokens = LocalLinkpointLook.current.densityTokens
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var query by remember { mutableStateOf("") }
    var selectedCategory by remember { mutableStateOf<SettingsCategory?>(null) }

    val filteredEntries = remember(query, selectedCategory, developerModeEnabled) {
        val needle = query.trim().lowercase(Locale.getDefault())
        QuickPrefsCatalog.visibleEntries(developerModeEnabled).filter { entry ->
            val matchesCategory = selectedCategory == null || entry.category == selectedCategory
            if (!matchesCategory) return@filter false
            if (needle.isEmpty()) return@filter true
            val title = ctx.getString(entry.titleRes).lowercase(Locale.getDefault())
            val categoryTitle = ctx.getString(entry.category.titleRes).lowercase(Locale.getDefault())
            title.contains(needle) ||
                categoryTitle.contains(needle) ||
                entry.prefKey.lowercase(Locale.getDefault()).contains(needle)
        }
    }

    ThemedBottomSheet(
        onDismissRequest = onDismiss,
        title = stringResource(R.string.world_quick_prefs_catalog_title),
        subtitle = stringResource(R.string.world_quick_prefs_catalog_subtitle),
        sheetState = sheetState,
        onClose = onDismiss,
        scrollableBody = false,
        compactHeightScrollAdaptive = true,
        compactBodyHeaderReserve = 160.dp,
        modifier = modifier.testTag("quick_prefs_add_setting_sheet"),
        archetype = AdaptiveSheetArchetype.CONTENT_READER,
    ) {
        val contentCs = MaterialTheme.colorScheme
        val isUnifiedScroll = LocalCompactChromeUnifiedScroll.current
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .then(if (!isUnifiedScroll) Modifier.weight(1f, fill = false) else Modifier),
            verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
        ) {
            ThemedSearchTextField(
                value = query,
                onValueChange = { query = it },
                accessibilityLabel = stringResource(R.string.world_quick_prefs_catalog_search_placeholder),
                placeholder = { Text(stringResource(R.string.world_quick_prefs_catalog_search_placeholder)) },
                leadingIcon = {
                    Icon(
                        imageVector = LinkpointIcons.Action.Search,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                },
                trailingIcon = if (query.isNotEmpty()) {
                    {
                        ThemedIconButton(
                            onClick = { query = "" },
                            minSize = 48.dp,
                            modifier = Modifier.testTag("quick_prefs_catalog_search_clear"),
                        ) {
                            Icon(
                                imageVector = LinkpointIcons.Action.ClearInput,
                                contentDescription = stringResource(R.string.world_quick_prefs_catalog_search_clear_cd),
                            )
                        }
                    }
                } else {
                    null
                },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("quick_prefs_catalog_search"),
            )

            LazyRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("quick_prefs_catalog_filter_row"),
                horizontalArrangement = Arrangement.spacedBy(densityTokens.compactSpacing),
            ) {
                item(key = "all") {
                    ThemedChip(
                        selected = selectedCategory == null,
                        onClick = { selectedCategory = null },
                        label = { Text(stringResource(R.string.world_quick_prefs_catalog_all_categories)) },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("quick_prefs_catalog_filter_all"),
                    )
                }
                items(SettingsCategory.entries, key = { it.wireKey }) { category ->
                    ThemedChip(
                        selected = selectedCategory == category,
                        onClick = {
                            selectedCategory = if (selectedCategory == category) null else category
                        },
                        label = { Text(stringResource(category.titleRes)) },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("quick_prefs_catalog_filter_${category.wireKey}"),
                    )
                }
            }

            if (filteredEntries.isEmpty()) {
                Text(
                    text = stringResource(R.string.world_quick_prefs_catalog_empty),
                    style = MaterialTheme.typography.bodyMedium,
                    color = contentCs.onSurfaceVariant,
                    modifier = Modifier
                        .padding(vertical = LocalLinkpointDensity.current.cardPadding)
                        .testTag("quick_prefs_catalog_empty"),
                )
            } else {
                CompactChromeAdaptiveList(
                    items = filteredEntries,
                    key = { it.prefKey },
                    modifier = Modifier
                        .fillMaxWidth()
                        .then(
                            if (!isUnifiedScroll) {
                                Modifier.adaptiveSheetListHeight(
                                    columnScope = this,
                                    phoneMaxHeight = 380.dp,
                                    useWeightOnBottomSheet = true,
                                )
                            } else {
                                Modifier
                            },
                        )
                        .testTag("quick_prefs_catalog_list"),
                    verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
                ) { entry ->
                    val isPinned = entry.prefKey in pinnedPrefKeys
                    val title = stringResource(entry.titleRes)
                    val typeSummary = QuickPrefsCatalog.controlTypeSummary(entry)
                    val categoryLabel = stringResource(entry.category.titleRes)

                    ThemedSurface(
                        role = ThemedSurfaceRole.CARD,
                        contentPadding = PaddingValues(
                            horizontal = resolveThemedCardRuleAwareHorizontalPadding(
                                look = LocalLinkpointLook.current,
                                defaultHorizontal = LocalLinkpointDensity.current.cardPadding,
                            ),
                            vertical = LocalLinkpointDensity.current.menuItemVerticalPadding,
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("quick_prefs_catalog_row_${entry.prefKey}"),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = title,
                                    style = MaterialTheme.typography.titleSmall,
                                    color = contentCs.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = "$categoryLabel · $typeSummary",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = contentCs.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            ThemedButton(
                                onClick = {
                                    if (isPinned) {
                                        onUnpinSetting(entry.prefKey)
                                    } else {
                                        onPinSetting(entry)
                                    }
                                },
                                variant = if (isPinned) {
                                    ThemedButtonVariant.TONAL
                                } else {
                                    ThemedButtonVariant.PRIMARY
                                },
                                modifier = Modifier
                                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                    .testTag("quick_prefs_catalog_pin_${entry.prefKey}")
                                    .semantics { selected = isPinned },
                            ) {
                                Text(
                                    stringResource(
                                        if (isPinned) {
                                            R.string.world_quick_prefs_catalog_added_badge
                                        } else {
                                            R.string.world_quick_prefs_catalog_add_button
                                        },
                                    ),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun formatBoundNumber(
    value: Float,
    locale: Locale,
): String = LocaleFormatters.formatTrimmedDecimal(value.toDouble(), maxDecimals = 2, locale = locale)
