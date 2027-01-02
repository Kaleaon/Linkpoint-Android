package app.linkpoint.viewer.ui

import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.NavigationLayoutPreset
import app.linkpoint.viewer.data.NavigationLayoutSettings
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.ui.components.LinkpointHorizontalScrollStrip
import app.linkpoint.viewer.ui.components.LocalSnackbarHostState
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedRadioChipGroup
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import app.linkpoint.viewer.ui.components.audioCustomAccessibilityAction
import app.linkpoint.viewer.ui.components.linkpointFocusable
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.viewer.ui.components.resolveThemedCardRuleAwareHorizontalPadding
import app.linkpoint.viewer.ui.components.showUndoSnackbar
import app.linkpoint.viewer.ui.components.viewerPluralStringResource
import app.linkpoint.viewer.ui.components.viewerStringResource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import app.linkpoint.feature.settings.R as FeatureSettingsR

@Composable
fun SettingsNavigationLayoutPanel(
    host: ViewerHost,
    accentColor: Color,
    collapsible: Boolean,
    expanded: Boolean,
    onToggleExpanded: () -> Unit,
    collapseToggleTestTag: String,
    chromeMode: RenderedNavChromeMode = LocalRenderedNavChromeMode.current,
) {
    val navLayout by host.navigationLayoutSettings.collectAsStateWithLifecycle()
    val compactGroupsSlot by host.compactGroupsSlot.collectAsStateWithLifecycle()
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbarHost = LocalSnackbarHostState.current
    val normalized = navLayout.normalized()
    val effective = normalized.withLegacyCompactGroupsSlot(compactGroupsSlot)
    val visibleCount = effective.visibleDestinationOrder().size
    val totalCount = NavigationLayoutSettings.CANONICAL_DESTINATION_ORDER.size
    val activePreset = effective.matchingPreset()
    val presetLabel = stringResource(presetLabelRes(activePreset))

    ThemedToolPanel(
        title = stringResource(FeatureSettingsR.string.settings_nav_layout_panel_title),
        subtitle = viewerPluralStringResource(
            "settings_nav_layout_panel_subtitle",
            "%1\$d of %2\$d visible · %3\$s",
            "%1\$d of %2\$d visible · %3\$s",
            visibleCount,
            visibleCount,
            totalCount,
            presetLabel,
        ),
        accentColor = accentColor,
        collapsible = collapsible,
        expanded = expanded,
        onToggleExpanded = onToggleExpanded,
        collapseToggleTestTag = collapseToggleTestTag,
        modifier = Modifier.testTag(SETTINGS_NAVIGATION_LAYOUT_PANEL_KEY),
    ) {
        NavigationLayoutEditorContent(
            settings = normalized,
            compactGroupsSlot = compactGroupsSlot,
            chromeMode = chromeMode,
            onMoveUp = { key -> host.updateNavigationLayoutSettings { it.moveUp(key) } },
            onMoveDown = { key -> host.updateNavigationLayoutSettings { it.moveDown(key) } },
            onSwap = { first, second -> host.updateNavigationLayoutSettings { it.swap(first, second) } },
            onToggleHidden = { key -> host.updateNavigationLayoutSettings { it.toggleHidden(key) } },
            onSelectCompactSlots = { slots ->
                host.updateNavigationLayoutSettings { it.withCompactPrimarySlots(slots) }
            },
            onSelectPreset = host::applyNavigationLayoutPreset,
            onReset = { onUndoRestored ->
                resetNavigationLayoutSettingsWithUndo(
                    host = host,
                    ctx = ctx,
                    scope = scope,
                    snackbarHost = snackbarHost,
                    onUndoRestored = onUndoRestored,
                )
            },
        )
    }
}

@Composable
fun NavigationLayoutEditorContent(
    settings: NavigationLayoutSettings,
    onMoveUp: (String) -> Unit,
    onMoveDown: (String) -> Unit,
    onSwap: (String, String) -> Unit,
    onToggleHidden: (String) -> Unit,
    onSelectCompactSlots: (Int) -> Unit,
    onSelectPreset: (NavigationLayoutPreset) -> Unit,
    onReset: (onUndoRestored: () -> Unit) -> Unit,
    compactGroupsSlot: String = "",
    chromeMode: RenderedNavChromeMode = LocalRenderedNavChromeMode.current,
) {
    val ctx = LocalContext.current
    val density = LocalLinkpointDensity.current
    val effective = remember(settings, compactGroupsSlot) {
        settings.withLegacyCompactGroupsSlot(compactGroupsSlot)
    }
    val activePreset = effective.matchingPreset()
    val projection = remember(effective) {
        effective.toProjection()
    }
    val pivotPreviewKeys = remember(projection.pivotItems) {
        projection.pivotItems.map { NavigationLayoutSettings.normalizeKey(it.name) }.toSet()
    }
    val compactPreviewKeys = remember(projection.compactItems) {
        projection.compactItems.map { NavigationLayoutSettings.normalizeKey(it.name) }.toSet()
    }
    val widePreviewKeys = remember(projection.wideItems) {
        projection.wideItems.map { NavigationLayoutSettings.normalizeKey(it.name) }.toSet()
    }
    var pendingSwapKey by remember { mutableStateOf<String?>(null) }
    var lastEditedKey by remember { mutableStateOf<String?>(null) }
    var lastEditedFeedback by remember { mutableStateOf("") }
    var liveAnnouncement by remember { mutableStateOf("") }
    val defaultPresetFocusRequester = remember { FocusRequester() }
    val firstRowFallbackFocusRequester = remember { FocusRequester() }
    var resetFocused by remember { mutableStateOf(false) }
    var pendingResetFocusHandoff by remember { mutableStateOf(false) }
    val resetEnabled = !effective.isDefault || compactGroupsSlot.isNotBlank()
    val inputModeManager = LocalInputModeManager.current

    LaunchedEffect(resetEnabled, pendingResetFocusHandoff) {
        if (!pendingResetFocusHandoff) return@LaunchedEffect
        if (!resetEnabled) {
            inputModeManager.requestInputMode(InputMode.Keyboard)
            val handedOff = runCatching { defaultPresetFocusRequester.requestFocus() }.isSuccess
            if (!handedOff) {
                val _ = runCatching { firstRowFallbackFocusRequester.requestFocus() }
            }
        }
        pendingResetFocusHandoff = false
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(density.itemSpacing),
    ) {
        Text(
            text = stringResource(FeatureSettingsR.string.settings_nav_layout_description),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        if (chromeMode == RenderedNavChromeMode.DESKTOP_WORKSPACE) {
            ThemedCard(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("settings_nav_layout_desktop_notice"),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(density.compactSpacing),
                ) {
                    Text(
                        text = viewerStringResource("settings_nav_layout_desktop_notice_title", "Desktop Workspace active"),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = viewerStringResource("settings_nav_layout_desktop_notice_body", "Desktop Floaters mode uses the desktop menu bar and taskbar. Changes here are saved for mobile and rail layouts."),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        if (chromeMode != RenderedNavChromeMode.START_RAIL) {
            ThemedSectionTitle(stringResource(FeatureSettingsR.string.settings_nav_layout_compact_slots_title))

            ThemedRadioChipGroup(
                horizontalSpacing = density.listSpacing,
                verticalSpacing = density.listSpacing,
            ) {
                val compactSlotRange =
                    NavigationLayoutSettings.MIN_COMPACT_PRIMARY_SLOTS..NavigationLayoutSettings.MAX_COMPACT_PRIMARY_SLOTS
                for (slots in compactSlotRange) {
                    val label = viewerPluralStringResource(
                        "settings_nav_layout_compact_slots_option",
                        "%1\$d slot",
                        "%1\$d slots",
                        slots,
                        slots,
                    )
                    RadioChip(
                        selected = effective.compactPrimarySlots == slots,
                        onClick = {
                            pendingSwapKey = null
                            lastEditedKey = null
                            lastEditedFeedback = ""
                            onSelectCompactSlots(slots)
                            liveAnnouncement = ctx.resources.getQuantityString(
                                ViewerResourceBridge.pluralResByName("settings_nav_layout_announce_compact_slots", "Compact bar set to %1\$d slot", "Compact bar set to %1\$d slots"),
                                slots,
                                slots,
                            )
                        },
                        label = { Text(label) },
                        modifier = Modifier.testTag("settings_nav_layout_compact_slots_$slots"),
                    )
                }
            }
        }

        if (chromeMode == RenderedNavChromeMode.DUAL_PIVOT_AND_COMPACT) {
            ThemedSectionTitle(viewerStringResource("settings_nav_layout_top_pivot_preview_title", "Top Pivot Preview"))
            NavigationLayoutPreviewStrip(
                destinations = projection.pivotItems,
                minSlotWidthDp = 56.dp,
                testTagPrefix = "settings_nav_layout_top_pivot_preview",
            )
            ThemedSectionTitle(viewerStringResource("settings_nav_layout_bottom_bar_preview_title", "Bottom Bar Preview"))
            NavigationLayoutPreviewStrip(
                destinations = projection.compactItems,
                minSlotWidthDp = 48.dp,
                testTagPrefix = "settings_nav_layout_bottom_bar_preview",
            )
        } else {
            val previewTitleRes = when (chromeMode) {
                RenderedNavChromeMode.START_RAIL -> ViewerResourceBridge.stringResByName("settings_nav_layout_wide_rail_preview_title", "Wide Rail Preview")
                RenderedNavChromeMode.PIVOT_ONLY -> ViewerResourceBridge.stringResByName("settings_nav_layout_pivot_preview_title", "Pivot Preview")
                RenderedNavChromeMode.COMPACT_BAR -> ViewerResourceBridge.stringResByName("settings_nav_layout_compact_preview_title", "Compact Bar Preview")
                RenderedNavChromeMode.DESKTOP_WORKSPACE -> ViewerResourceBridge.stringResByName("settings_nav_layout_saved_preview_title", "Saved Non-Desktop Layout Preview")
                RenderedNavChromeMode.DUAL_PIVOT_AND_COMPACT -> ViewerResourceBridge.stringResByName("settings_nav_layout_pivot_preview_title", "Pivot Preview")
            }
            val singlePreviewDestinations = when (chromeMode) {
                RenderedNavChromeMode.DESKTOP_WORKSPACE -> projection.compactItems

                else -> resolveVisibleNavDestinations(
                    navLayout = projection,
                    chromeMode = chromeMode,
                )
            }
            val minSlotWidthDp = when (chromeMode) {
                RenderedNavChromeMode.START_RAIL -> 64.dp

                RenderedNavChromeMode.PIVOT_ONLY -> 56.dp

                RenderedNavChromeMode.COMPACT_BAR,
                RenderedNavChromeMode.DESKTOP_WORKSPACE,
                RenderedNavChromeMode.DUAL_PIVOT_AND_COMPACT,
                -> 48.dp
            }
            ThemedSectionTitle(stringResource(previewTitleRes))
            NavigationLayoutPreviewStrip(
                destinations = singlePreviewDestinations,
                minSlotWidthDp = minSlotWidthDp,
                testTagPrefix = "settings_nav_layout_compact_preview",
                useRailLabelsWhenNotScrollable = chromeMode == RenderedNavChromeMode.START_RAIL,
            )
        }

        ThemedSectionTitle(stringResource(FeatureSettingsR.string.settings_nav_layout_presets_title))

        ThemedRadioChipGroup(
            horizontalSpacing = density.listSpacing,
            verticalSpacing = density.listSpacing,
        ) {
            for (preset in NavigationLayoutPreset.entries) {
                val label = stringResource(presetLabelRes(preset))
                RadioChip(
                    selected = activePreset == preset,
                    onClick = {
                        pendingSwapKey = null
                        lastEditedKey = null
                        lastEditedFeedback = ""
                        onSelectPreset(preset)
                        liveAnnouncement = ctx.getString(
                            FeatureSettingsR.string.settings_nav_layout_announce_preset,
                            label,
                        )
                    },
                    label = { Text(label) },
                    modifier = Modifier
                        .then(
                            if (preset == NavigationLayoutPreset.DEFAULT) {
                                Modifier.focusRequester(defaultPresetFocusRequester)
                            } else {
                                Modifier
                            },
                        )
                        .testTag("settings_nav_layout_preset_${preset.key}"),
                )
            }
        }

        Text(
            text = liveAnnouncement,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier
                .fillMaxWidth()
                .then(if (liveAnnouncement.isEmpty()) Modifier.height(0.dp) else Modifier)
                .linkpointPoliteStatus(liveAnnouncement)
                .testTag("settings_nav_layout_live_announcement"),
        )

        ThemedHorizontalDivider()

        ThemedSectionTitle(viewerStringResource("settings_nav_layout_destinations_title", "Destinations"))

        val order = effective.destinationOrder
        order.forEachIndexed { index, key ->
            key(key) {
                val destination = resolveNavDestination(key)
                val destinationLabel = if (destination != null) {
                    stringResource(destination.labelRes)
                } else {
                    key
                }
                val isHidden = effective.isHidden(key)
                val isProtected = NavigationLayoutSettings.isProtectedDestination(key)
                val isInPivot = key in pivotPreviewKeys && !isHidden
                val isInCompactBar = key in compactPreviewKeys && !isHidden
                val isInWideRail = key in widePreviewKeys && !isHidden
                val isSwapSource = pendingSwapKey == key
                val pendingSourceLabel = pendingSwapKey?.let { pendingKey ->
                    resolveNavDestination(pendingKey)?.let { ctx.getString(it.labelRes) } ?: pendingKey
                }

                NavigationLayoutDestinationRow(
                    key = key,
                    index = index,
                    totalCount = order.size,
                    destination = destination,
                    destinationLabel = destinationLabel,
                    isHidden = isHidden,
                    isProtected = isProtected,
                    chromeMode = chromeMode,
                    isInPivot = isInPivot,
                    isInCompactBar = isInCompactBar,
                    isInWideRail = isInWideRail,
                    isSwapSource = isSwapSource,
                    pendingSwapSourceLabel = pendingSourceLabel,
                    inlineFeedback = if (lastEditedKey == key && lastEditedFeedback.isNotEmpty()) {
                        lastEditedFeedback
                    } else {
                        null
                    },
                    onMoveUp = {
                        if (index > 0) {
                            pendingSwapKey = null
                            onMoveUp(key)
                            val feedback = ctx.getString(
                                FeatureSettingsR.string.settings_nav_layout_announce_moved,
                                destinationLabel,
                                index,
                            )
                            lastEditedKey = key
                            lastEditedFeedback = feedback
                            liveAnnouncement = feedback
                        }
                    },
                    onMoveDown = {
                        if (index < order.lastIndex) {
                            pendingSwapKey = null
                            onMoveDown(key)
                            val feedback = ctx.getString(
                                FeatureSettingsR.string.settings_nav_layout_announce_moved,
                                destinationLabel,
                                index + 2,
                            )
                            lastEditedKey = key
                            lastEditedFeedback = feedback
                            liveAnnouncement = feedback
                        }
                    },
                    onSwapClick = {
                        val activeSource = pendingSwapKey
                        when {
                            activeSource == null -> {
                                pendingSwapKey = key
                                val feedback = ctx.getString(
                                    FeatureSettingsR.string.settings_nav_layout_announce_swap_started,
                                    destinationLabel,
                                )
                                lastEditedKey = key
                                lastEditedFeedback = feedback
                                liveAnnouncement = feedback
                            }

                            activeSource == key -> {
                                pendingSwapKey = null
                                val feedback = ctx.getString(
                                    FeatureSettingsR.string.settings_nav_layout_announce_swap_cancelled,
                                    destinationLabel,
                                )
                                lastEditedKey = key
                                lastEditedFeedback = feedback
                                liveAnnouncement = feedback
                            }

                            else -> {
                                val sourceLabel = resolveNavDestination(activeSource)?.let {
                                    ctx.getString(it.labelRes)
                                } ?: activeSource
                                pendingSwapKey = null
                                onSwap(activeSource, key)
                                val feedback = ctx.getString(
                                    FeatureSettingsR.string.settings_nav_layout_announce_swapped,
                                    sourceLabel,
                                    destinationLabel,
                                )
                                lastEditedKey = key
                                lastEditedFeedback = feedback
                                liveAnnouncement = feedback
                            }
                        }
                    },
                    onToggleHidden = {
                        if (!isProtected) {
                            pendingSwapKey = null
                            onToggleHidden(key)
                            val feedback = if (isHidden) {
                                ctx.getString(FeatureSettingsR.string.settings_nav_layout_announce_shown, destinationLabel)
                            } else {
                                ctx.getString(FeatureSettingsR.string.settings_nav_layout_announce_hidden, destinationLabel)
                            }
                            lastEditedKey = key
                            lastEditedFeedback = feedback
                            liveAnnouncement = feedback
                        }
                    },
                    fallbackFocusRequester = if (index == 0) firstRowFallbackFocusRequester else null,
                )
            }
        }

        ThemedHorizontalDivider()

        ThemedButton(
            onClick = {
                pendingResetFocusHandoff = resetFocused
                pendingSwapKey = null
                lastEditedKey = null
                lastEditedFeedback = ""
                onReset {
                    pendingSwapKey = null
                    lastEditedKey = null
                    lastEditedFeedback = ""
                    liveAnnouncement = ctx.getString(ViewerResourceBridge.stringResByName("settings_nav_layout_announce_reset_restored", "Restored previous navigation layout"))
                }
                liveAnnouncement = ctx.getString(ViewerResourceBridge.stringResByName("settings_nav_layout_reset_undo", "Navigation layout reset to defaults"))
            },
            enabled = resetEnabled,
            variant = ThemedButtonVariant.OUTLINED,
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 48.dp)
                .onFocusChanged { resetFocused = it.isFocused }
                .testTag("settings_nav_layout_reset"),
        ) {
            Icon(
                imageVector = LinkpointIcons.Action.ResetUndo,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.width(LocalLinkpointDensity.current.textButtonHorizontalPadding))
            Text(stringResource(FeatureSettingsR.string.settings_nav_layout_reset_action))
        }
    }
}

@Composable
internal fun NavigationLayoutPreviewStrip(
    destinations: List<NavDestination>,
    minSlotWidthDp: Dp,
    testTagPrefix: String,
    useRailLabelsWhenNotScrollable: Boolean = false,
) {
    val density = LocalLinkpointDensity.current
    val activeLayout = LocalLinkpointLayout.current

    ThemedSurface(
        role = ThemedSurfaceRole.CARD,
        modifier = Modifier
            .fillMaxWidth()
            .testTag(testTagPrefix),
    ) {
        BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
            val availableWidthDp = maxWidth
            val labelStyle = MaterialTheme.typography.labelSmall
            val useMonospaceShortLabelThreshold = activeLayout.usesMonospaceCompactNavLabels()
            val measuredOverflow = rememberCompactNavBarNeedsOverflowScroll(
                items = destinations,
                labelStyle = labelStyle,
                casing = ShellTabLabelCasing.DEFAULT,
                barHorizontalPadding = density.cardPadding,
                interTabSpacing = density.microSpacing,
                tabHorizontalPadding = 0.dp,
                availableWidthDp = availableWidthDp,
                useMonospaceShortLabelThreshold = useMonospaceShortLabelThreshold,
            )
            val slotWidthDp = computeCompactNavBarSlotTextBudgetDp(
                availableWidthDp = availableWidthDp,
                itemCount = destinations.size,
                barHorizontalPadding = density.cardPadding,
                interTabSpacing = density.microSpacing,
                tabHorizontalPadding = 0.dp,
            )
            val exceedsSlotBudget = destinations.isNotEmpty() && slotWidthDp < minSlotWidthDp
            val isScrollable = measuredOverflow ||
                exceedsSlotBudget ||
                currentEffectiveFontScale() > SHELL_LARGE_FONT_SCALE_THRESHOLD
            val useRailLabel = !isScrollable && useRailLabelsWhenNotScrollable
            val useCompactShortLabel = shouldUseCompactShortTabLabel(
                windowWidthDp = availableWidthDp,
                isScrollable = isScrollable,
                useRailLabel = useRailLabel,
                useMonospaceShortLabelThreshold = useMonospaceShortLabelThreshold,
            )
            val previewRowModifier = Modifier
                .fillMaxWidth()
                .padding(
                    horizontal = resolveThemedCardRuleAwareHorizontalPadding(
                        look = LocalLinkpointLook.current,
                        defaultHorizontal = density.cardPadding,
                    ),
                    vertical = density.cardPadding,
                )
                .testTag("${testTagPrefix}_row")

            CompositionLocalProvider(
                LocalCompactNavBarAvailableWidth provides availableWidthDp,
                LocalCompactNavBarScrollable provides isScrollable,
            ) {
                val previewContent: @Composable RowScope.() -> Unit = {
                    for (destination in destinations) {
                        val key = NavigationLayoutSettings.normalizeKey(destination.name)
                        val label = stringResource(
                            resolveTabLabelRes(
                                destination = destination,
                                useRailLabel = useRailLabel,
                                useCompactShortLabel = useCompactShortLabel,
                            ),
                        )
                        val semanticsModifier = when {
                            useRailLabel -> Modifier.railTabFullLabelSemantics(destination = destination)

                            useCompactShortLabel -> Modifier.compactTabFullLabelSemantics(
                                destination = destination,
                                isScrollable = false,
                                useMonospaceShortLabelThreshold = useMonospaceShortLabelThreshold,
                            )

                            else -> Modifier
                        }
                        val itemModifier = if (isScrollable) {
                            Modifier
                                .semantics(mergeDescendants = true) {}
                                .then(semanticsModifier)
                                .testTag("${testTagPrefix}_item_$key")
                        } else {
                            Modifier
                                .weight(1f)
                                .semantics(mergeDescendants = true) {}
                                .then(semanticsModifier)
                                .testTag("${testTagPrefix}_item_$key")
                        }
                        Column(
                            modifier = itemModifier,
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(density.microSpacing),
                        ) {
                            Icon(
                                imageVector = destination.icon,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(18.dp),
                            )
                            Text(
                                text = label,
                                style = labelStyle,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                softWrap = false,
                                overflow = if (isScrollable) TextOverflow.Visible else TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
                if (isScrollable) {
                    LinkpointHorizontalScrollStrip(
                        modifier = previewRowModifier,
                        horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
                        verticalAlignment = Alignment.CenterVertically,
                        content = previewContent,
                    )
                } else {
                    Row(
                        modifier = previewRowModifier,
                        horizontalArrangement = Arrangement.spacedBy(density.microSpacing),
                        verticalAlignment = Alignment.CenterVertically,
                        content = previewContent,
                    )
                }
            }
        }
    }
}

private enum class ReorderBoundaryFocusSource {
    MOVE_UP,
    MOVE_DOWN,
}

private data class PendingBoundaryFocusHandoff(
    val source: ReorderBoundaryFocusSource,
    val fromIndex: Int,
)

@Composable
fun NavigationLayoutDestinationRow(
    key: String,
    index: Int,
    totalCount: Int,
    destination: NavDestination?,
    destinationLabel: String,
    isHidden: Boolean,
    isProtected: Boolean,
    chromeMode: RenderedNavChromeMode,
    isInPivot: Boolean,
    isInCompactBar: Boolean,
    isInWideRail: Boolean,
    isSwapSource: Boolean,
    pendingSwapSourceLabel: String?,
    inlineFeedback: String?,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
    onSwapClick: () -> Unit,
    onToggleHidden: () -> Unit,
    fallbackFocusRequester: FocusRequester? = null,
) {
    val canMoveUp = index > 0
    val canMoveDown = index < totalCount - 1
    val rowFocusRequester = remember { FocusRequester() }
    val moveUpFocusRequester = remember { FocusRequester() }
    val moveDownFocusRequester = remember { FocusRequester() }
    var moveUpFocused by remember { mutableStateOf(false) }
    var moveDownFocused by remember { mutableStateOf(false) }
    var pendingBoundaryHandoff by remember { mutableStateOf<PendingBoundaryFocusHandoff?>(null) }
    val inputModeManager = LocalInputModeManager.current

    LaunchedEffect(index, canMoveUp, canMoveDown, pendingBoundaryHandoff) {
        val handoff = pendingBoundaryHandoff ?: return@LaunchedEffect
        when (handoff.source) {
            ReorderBoundaryFocusSource.MOVE_UP -> {
                if (!canMoveUp) {
                    inputModeManager.requestInputMode(InputMode.Keyboard)
                    val target = if (canMoveDown) moveDownFocusRequester else rowFocusRequester
                    val _ = runCatching { target.requestFocus() }
                    pendingBoundaryHandoff = null
                } else if (index != handoff.fromIndex) {
                    pendingBoundaryHandoff = null
                }
            }

            ReorderBoundaryFocusSource.MOVE_DOWN -> {
                if (!canMoveDown) {
                    inputModeManager.requestInputMode(InputMode.Keyboard)
                    val target = if (canMoveUp) moveUpFocusRequester else rowFocusRequester
                    val _ = runCatching { target.requestFocus() }
                    pendingBoundaryHandoff = null
                } else if (index != handoff.fromIndex) {
                    pendingBoundaryHandoff = null
                }
            }
        }
    }
    val moveUpLabel = stringResource(FeatureSettingsR.string.settings_nav_layout_move_up_cd, destinationLabel)
    val moveDownLabel = stringResource(FeatureSettingsR.string.settings_nav_layout_move_down_cd, destinationLabel)
    val swapLabel = when {
        isSwapSource -> stringResource(FeatureSettingsR.string.settings_nav_layout_swap_cancel_cd, destinationLabel)

        pendingSwapSourceLabel != null -> stringResource(
            FeatureSettingsR.string.settings_nav_layout_swap_complete_cd,
            pendingSwapSourceLabel,
            destinationLabel,
        )

        else -> stringResource(FeatureSettingsR.string.settings_nav_layout_swap_start_cd, destinationLabel)
    }
    val swapStateDescription = if (isSwapSource) {
        viewerStringResource("settings_nav_layout_status_swap_source", "Selected to swap · choose another destination")
    } else {
        null
    }
    val visibilityLabel = when {
        isProtected -> stringResource(FeatureSettingsR.string.settings_nav_layout_protected_cd, destinationLabel)
        isHidden -> stringResource(FeatureSettingsR.string.settings_nav_layout_show_cd, destinationLabel)
        else -> stringResource(FeatureSettingsR.string.settings_nav_layout_hide_cd, destinationLabel)
    }
    val visibilityStateDescription = when {
        isProtected -> viewerStringResource("settings_nav_layout_status_protected", "Required · always reachable")
        isHidden -> stringResource(FeatureSettingsR.string.settings_nav_layout_status_hidden)
        else -> viewerStringResource("settings_nav_layout_status_visible", "Visible")
    }
    val statusText = when {
        isSwapSource -> viewerStringResource("settings_nav_layout_status_swap_source", "Selected to swap · choose another destination")

        isProtected -> viewerStringResource("settings_nav_layout_status_protected", "Required · always reachable")

        isHidden -> stringResource(FeatureSettingsR.string.settings_nav_layout_status_hidden)

        else -> when (chromeMode) {
            RenderedNavChromeMode.START_RAIL -> if (isInWideRail) {
                viewerStringResource("settings_nav_layout_status_wide_rail", "Wide rail")
            } else {
                viewerStringResource("settings_nav_layout_status_more_hub", "More hub")
            }

            RenderedNavChromeMode.PIVOT_ONLY -> when {
                isInPivot && isInWideRail -> viewerStringResource("settings_nav_layout_status_pivot_bar", "Pivot bar & rail")
                isInPivot -> viewerStringResource("settings_nav_layout_status_pivot_only", "Pivot bar only")
                isInWideRail -> viewerStringResource("settings_nav_layout_status_pivot_overflow", "More & wide rail")
                else -> viewerStringResource("settings_nav_layout_status_more_hub", "More hub")
            }

            RenderedNavChromeMode.DUAL_PIVOT_AND_COMPACT -> when {
                isInPivot && isInCompactBar && isInWideRail -> viewerStringResource("settings_nav_layout_status_dual_bars_and_rail", "Top pivot, bottom bar & rail")
                isInPivot && isInCompactBar -> viewerStringResource("settings_nav_layout_status_dual_bars_only", "Top pivot & bottom bar")
                isInPivot && isInWideRail -> viewerStringResource("settings_nav_layout_status_top_pivot_and_rail", "Top pivot & wide rail")
                isInPivot -> viewerStringResource("settings_nav_layout_status_top_pivot_only", "Top pivot only")
                isInCompactBar && isInWideRail -> viewerStringResource("settings_nav_layout_status_bottom_bar_and_rail", "Bottom bar & rail")
                isInCompactBar -> viewerStringResource("settings_nav_layout_status_bottom_bar_only", "Bottom bar only")
                isInWideRail -> viewerStringResource("settings_nav_layout_status_pivot_overflow", "More & wide rail")
                else -> viewerStringResource("settings_nav_layout_status_more_hub", "More hub")
            }

            RenderedNavChromeMode.COMPACT_BAR -> when {
                isInCompactBar && isInWideRail -> viewerStringResource("settings_nav_layout_status_compact_bar", "Compact bar & rail")
                isInCompactBar -> viewerStringResource("settings_nav_layout_status_compact_bar_only", "Compact bar only")
                isInWideRail -> viewerStringResource("settings_nav_layout_status_rail_only", "Wide rail & overflow")
                else -> viewerStringResource("settings_nav_layout_status_more_hub", "More hub")
            }

            RenderedNavChromeMode.DESKTOP_WORKSPACE -> when {
                isInCompactBar && isInWideRail -> viewerStringResource("settings_nav_layout_status_saved_compact_bar", "Saved · compact & rail")
                isInCompactBar -> viewerStringResource("settings_nav_layout_status_saved_compact_bar_only", "Saved · compact bar only")
                isInWideRail -> viewerStringResource("settings_nav_layout_status_saved_wide_rail", "Saved · wide rail")
                else -> viewerStringResource("settings_nav_layout_status_saved_more_hub", "Saved · More hub")
            }
        }
    }

    val rowActions = buildList {
        if (canMoveUp) {
            add(
                audioCustomAccessibilityAction(moveUpLabel) {
                    onMoveUp()
                    true
                },
            )
        }
        if (canMoveDown) {
            add(
                audioCustomAccessibilityAction(moveDownLabel) {
                    onMoveDown()
                    true
                },
            )
        }
        add(
            audioCustomAccessibilityAction(swapLabel) {
                onSwapClick()
                true
            },
        )
        if (!isProtected) {
            add(
                audioCustomAccessibilityAction(visibilityLabel) {
                    onToggleHidden()
                    true
                },
            )
        }
    }

    val rowTitle = stringResource(
        FeatureSettingsR.string.settings_nav_layout_row_title,
        index + 1,
        destinationLabel,
    )

    val density = LocalLinkpointDensity.current
    ThemedCard(
        modifier = Modifier
            .fillMaxWidth()
            .focusRequester(rowFocusRequester)
            .linkpointFocusable(enabled = !canMoveUp && !canMoveDown)
            .semantics {
                contentDescription = rowTitle
                stateDescription = statusText
                customActions = rowActions
            }
            .testTag("settings_nav_layout_row_$key"),
        contentPadding = PaddingValues(
            horizontal = resolveThemedCardRuleAwareHorizontalPadding(
                look = LocalLinkpointLook.current,
                defaultHorizontal = density.cardPadding,
            ),
            vertical = density.menuItemVerticalPadding,
        ),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(density.compactSpacing),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
            ) {
                if (destination != null) {
                    Icon(
                        imageVector = destination.icon,
                        contentDescription = null,
                        tint = if (isHidden) {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        } else {
                            MaterialTheme.colorScheme.primary
                        },
                        modifier = Modifier.size(20.dp),
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = rowTitle,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 2,
                        softWrap = true,
                        overflow = TextOverflow.Ellipsis,
                        color = if (isHidden) {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        } else {
                            MaterialTheme.colorScheme.onSurface
                        },
                        modifier = Modifier.semantics { hideFromAccessibility() },
                    )
                    Text(
                        text = statusText,
                        style = MaterialTheme.typography.labelSmall,
                        color = if (isSwapSource) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        maxLines = 2,
                        softWrap = true,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .testTag("settings_nav_layout_status_$key")
                            .semantics { hideFromAccessibility() },
                    )
                }
            }

            if (inlineFeedback != null) {
                Text(
                    text = inlineFeedback,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("settings_nav_layout_row_feedback_$key"),
                )
            }

            ThemedFlowActionRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalSpacing = density.compactSpacing,
                horizontalArrangement = Arrangement.spacedBy(density.compactSpacing, Alignment.End),
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                ThemedIconButton(
                    onClick = {
                        pendingBoundaryHandoff = if (moveUpFocused) {
                            PendingBoundaryFocusHandoff(
                                source = ReorderBoundaryFocusSource.MOVE_UP,
                                fromIndex = index,
                            )
                        } else {
                            null
                        }
                        onMoveUp()
                    },
                    enabled = canMoveUp,
                    minSize = 48.dp,
                    modifier = Modifier
                        .focusRequester(moveUpFocusRequester)
                        .onFocusChanged { moveUpFocused = it.isFocused }
                        .testTag("settings_nav_layout_move_up_$key"),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Nav.ChevronUp,
                        contentDescription = moveUpLabel,
                    )
                }
                ThemedIconButton(
                    onClick = {
                        pendingBoundaryHandoff = if (moveDownFocused) {
                            PendingBoundaryFocusHandoff(
                                source = ReorderBoundaryFocusSource.MOVE_DOWN,
                                fromIndex = index,
                            )
                        } else {
                            null
                        }
                        onMoveDown()
                    },
                    enabled = canMoveDown,
                    minSize = 48.dp,
                    modifier = Modifier
                        .focusRequester(moveDownFocusRequester)
                        .then(
                            if (fallbackFocusRequester != null && canMoveDown) {
                                Modifier.focusRequester(fallbackFocusRequester)
                            } else {
                                Modifier
                            },
                        )
                        .onFocusChanged { moveDownFocused = it.isFocused }
                        .testTag("settings_nav_layout_move_down_$key"),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Nav.ChevronDown,
                        contentDescription = moveDownLabel,
                    )
                }
                ThemedIconButton(
                    onClick = onSwapClick,
                    stateDescription = swapStateDescription,
                    activeContainer = isSwapSource,
                    minSize = 48.dp,
                    modifier = Modifier
                        .then(
                            if (fallbackFocusRequester != null && !canMoveDown) {
                                Modifier.focusRequester(fallbackFocusRequester)
                            } else {
                                Modifier
                            },
                        )
                        .testTag("settings_nav_layout_swap_$key"),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Action.MoveObject,
                        contentDescription = swapLabel,
                    )
                }
                ThemedIconButton(
                    onClick = onToggleHidden,
                    enabled = !isProtected,
                    stateDescription = visibilityStateDescription,
                    activeContainer = !isHidden && !isProtected,
                    minSize = 48.dp,
                    modifier = Modifier.testTag("settings_nav_layout_visibility_$key"),
                ) {
                    Icon(
                        imageVector = when {
                            isProtected -> LinkpointIcons.System.Locked
                            isHidden -> LinkpointIcons.Action.VisibilityOff
                            else -> LinkpointIcons.Action.VisibilityOn
                        },
                        contentDescription = visibilityLabel,
                    )
                }
            }
        }
    }
}

@StringRes
fun presetLabelRes(preset: NavigationLayoutPreset?): Int = when (preset) {
    NavigationLayoutPreset.DEFAULT -> ViewerResourceBridge.stringResByName("settings_nav_layout_preset_default", "Default")
    NavigationLayoutPreset.SOCIAL -> ViewerResourceBridge.stringResByName("settings_nav_layout_preset_social", "Social")
    NavigationLayoutPreset.BUILDER -> ViewerResourceBridge.stringResByName("settings_nav_layout_preset_builder", "Builder")
    NavigationLayoutPreset.EXPLORER -> FeatureSettingsR.string.settings_nav_layout_preset_explorer
    null -> FeatureSettingsR.string.settings_nav_layout_preset_custom
}

fun resolveNavDestination(key: String): NavDestination? = NavDestination.fromRouteName(key)

/**
 * Snapshots [NavigationLayoutSettings], resets them to defaults, and presents an
 * accessibility-aware Undo snackbar that restores the prior snapshot if tapped.
 */
fun resetNavigationLayoutSettingsWithUndo(
    host: ViewerHost,
    ctx: Context,
    scope: CoroutineScope,
    snackbarHost: SnackbarHostState?,
    onUndoRestored: () -> Unit = {},
) {
    val previousLayout = host.navigationLayoutSettings.value.normalized()
    val previousCompactGroupsSlot = host.compactGroupsSlot.value
    val hadActiveLegacyGroupsSlot = previousLayout.isDefault &&
        previousLayout.withLegacyCompactGroupsSlot(previousCompactGroupsSlot) != previousLayout
    if (previousLayout.isDefault && previousCompactGroupsSlot.isBlank()) return
    host.resetNavigationLayoutSettings()
    if (snackbarHost == null) return
    val msg = ctx.getString(ViewerResourceBridge.stringResByName("settings_nav_layout_reset_undo", "Navigation layout reset to defaults"))
    val undoLabel = ctx.getString(ViewerResourceBridge.stringResByName("shell_undo_action", "Undo"))
    scope.launch {
        val _ = showUndoSnackbar(snackbarHost, msg, undoLabel) {
            host.updateNavigationLayoutSettings { previousLayout }
            if (hadActiveLegacyGroupsSlot) {
                host.setCompactGroupsSlot(previousCompactGroupsSlot)
            }
            onUndoRestored()
        }
    }
}
