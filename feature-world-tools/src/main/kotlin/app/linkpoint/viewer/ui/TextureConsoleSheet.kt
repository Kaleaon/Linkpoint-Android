package app.linkpoint.viewer.ui

import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.ColorScheme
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.diagnostics.AssetPipelineTelemetry
import app.linkpoint.core.diagnostics.TextureConsoleEntry
import app.linkpoint.core.diagnostics.TextureConsoleFilter
import app.linkpoint.core.diagnostics.TextureConsoleSnapshot
import app.linkpoint.core.diagnostics.TextureConsoleSortOrder
import app.linkpoint.core.diagnostics.TextureConsoleStreamState
import app.linkpoint.core.diagnostics.TextureStreamerTelemetry
import app.linkpoint.core.diagnostics.filterAndSortTextureConsoleEntries
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.evictSingleTexture
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.textureConsoleSnapshot
import app.linkpoint.viewer.theme.CardStyle
import app.linkpoint.viewer.theme.LinkpointColors
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.ui.components.AccessibleAutoDismissEffect
import app.linkpoint.viewer.ui.components.AdaptiveSheetArchetype
import app.linkpoint.viewer.ui.components.CompactChromeAdaptiveList
import app.linkpoint.viewer.ui.components.LocalCompactChromeUnifiedScroll
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.MovableFocusController
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedBottomSheet
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedClickableSurface
import app.linkpoint.viewer.ui.components.ThemedDividerStyle
import app.linkpoint.viewer.ui.components.ThemedDropdownMenu
import app.linkpoint.viewer.ui.components.ThemedDropdownMenuItem
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedLinearTrack
import app.linkpoint.viewer.ui.components.ThemedSearchTextField
import app.linkpoint.viewer.ui.components.ThemedSelectionActionBar
import app.linkpoint.viewer.ui.components.ThemedStatusBadge
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.linkpointExpandableSemantics
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.viewer.ui.components.rememberMovableSlot
import app.linkpoint.viewer.ui.components.resolveThemedCardRuleAwareHorizontalPadding
import app.linkpoint.viewer.ui.components.themedAudioClickable
import app.linkpoint.viewer.ui.components.withTelemetryTabularMono
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID
import kotlin.math.roundToInt
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

const val TEXTURE_CONSOLE_POLL_INTERVAL_MS: Long = 500L

fun resolveTextureConsoleControlBorder(
    look: ResolvedLook,
    borderColor: Color,
): BorderStroke? = if (look.look.card == CardStyle.TONAL && !look.highContrast) {
    null
} else {
    look.borderStroke(color = borderColor)
}

/**
 * Formats resident GPU byte count cleanly for Texture Console rows (`0 KB`, `256 KB`, `4.0 MB`).
 */
fun formatTextureConsoleBytes(bytes: Long): String {
    val safe = bytes.coerceAtLeast(0L)
    val megabytes = safe / (1024f * 1024f)
    return if (safe >= 1024L * 1024L) {
        "${LocaleFormatters.formatDecimal(megabytes, decimals = 1)} MB"
    } else {
        val kilobytes = (safe / 1024L).toInt()
        "${LocaleFormatters.formatInteger(kilobytes)} KB"
    }
}

/**
 * Formats current and target texture dimensions (e.g. `1024x1024`, `512x512 -> 1024`, `0x0 -> 512`).
 */
fun formatTextureConsoleDimensions(entry: TextureConsoleEntry): String {
    val current = "${entry.width}x${entry.height}"
    val showTarget = entry.targetMaxDimension > 0 &&
        (entry.currentMaxDimension < entry.targetMaxDimension || entry.isPreviewMip || entry.streamState != TextureConsoleStreamState.POOLED_FULL)
    return if (showTarget) "$current -> ${entry.targetMaxDimension}" else current
}

/**
 * Live Texture Console modal bottom sheet wired to [ViewerHost].
 *
 * Polls per-texture snapshots every [TEXTURE_CONSOLE_POLL_INTERVAL_MS] (500 ms) while open and
 * unfrozen, stopping immediately when frozen or dismissed.
 */
@Composable
fun TextureConsoleHostSheet(
    host: ViewerHost,
    onDismiss: () -> Unit,
    onCopyText: ((String) -> Unit)? = null,
) {
    val latestStats by host.latestWorldStats.collectAsStateWithLifecycle()
    val vramBudgetMb by host.effectiveVramBudgetMb.collectAsStateWithLifecycle()

    var isFrozen by remember { mutableStateOf(false) }
    var snapshot by remember { mutableStateOf(TextureConsoleSnapshot.EMPTY) }
    var assetTelemetry by remember { mutableStateOf<AssetPipelineTelemetry?>(null) }
    var streamerStats by remember { mutableStateOf<TextureStreamerTelemetry?>(null) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(host, isFrozen) {
        if (isFrozen) return@LaunchedEffect
        while (true) {
            val (nextSnapshot, nextAssetTelemetry, nextStreamerStats) = withContext(Dispatchers.Default) {
                Triple(
                    host.textureConsoleSnapshot(),
                    host.assetPipelineTelemetrySnapshot(),
                    host.textureStreamerTelemetrySnapshot(),
                )
            }
            snapshot = nextSnapshot
            assetTelemetry = nextAssetTelemetry
            streamerStats = nextStreamerStats
            delay(TEXTURE_CONSOLE_POLL_INTERVAL_MS)
        }
    }

    val trackedGpuMb = remember(latestStats, snapshot) {
        when {
            latestStats.trackedGpuMemoryMb > 0 -> latestStats.trackedGpuMemoryMb

            latestStats.vramUsedMb > 0 -> latestStats.vramUsedMb

            snapshot.totalResidentGpuBytes > 0L ->
                (snapshot.totalResidentGpuBytes.toDouble() / (1024.0 * 1024.0)).roundToInt()

            else -> 0
        }
    }

    TextureConsoleSheet(
        snapshot = snapshot,
        trackedGpuMb = trackedGpuMb,
        vramBudgetMb = vramBudgetMb,
        assetTelemetry = assetTelemetry,
        streamerStats = streamerStats,
        isFrozen = isFrozen,
        onToggleFreeze = { isFrozen = !isFrozen },
        onEvictTexture = { id ->
            val _ = host.evictSingleTexture(id)
            if (!isFrozen) {
                val _ = scope.launch {
                    val (nextSnapshot, nextStreamerStats) = withContext(Dispatchers.Default) {
                        host.textureConsoleSnapshot() to host.textureStreamerTelemetrySnapshot()
                    }
                    if (!isFrozen) {
                        snapshot = nextSnapshot
                        streamerStats = nextStreamerStats
                    }
                }
            }
        },
        onDismiss = onDismiss,
        onCopyText = onCopyText,
    )
}

/**
 * Interactive Texture Console modal bottom sheet modeled on `RegionDebugConsoleSheet` and
 * Firestorm's `lltextureview.cpp` diagnostics console.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TextureConsoleSheet(
    snapshot: TextureConsoleSnapshot,
    trackedGpuMb: Int,
    vramBudgetMb: Int,
    assetTelemetry: AssetPipelineTelemetry?,
    streamerStats: TextureStreamerTelemetry?,
    isFrozen: Boolean,
    onToggleFreeze: () -> Unit,
    onEvictTexture: (UUID) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    onCopyText: ((String) -> Unit)? = null,
) {
    val look = LocalLinkpointLook.current
    val density = LocalLinkpointDensity.current
    val context = LocalContext.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    var uuidQuery by remember { mutableStateOf("") }
    var sortOrder by remember { mutableStateOf(TextureConsoleSortOrder.VRAM) }
    var activeFilter by remember { mutableStateOf(TextureConsoleFilter.ALL) }
    var sortMenuExpanded by remember { mutableStateOf(false) }
    var copiedUuid by remember { mutableStateOf<UUID?>(null) }

    // Retain the frozen snapshot locally so live parent recompositions do not overwrite rows while frozen.
    var displayedSnapshot by remember { mutableStateOf(snapshot) }
    var displayedTrackedGpuMb by remember { mutableIntStateOf(trackedGpuMb) }
    var displayedAssetTelemetry by remember { mutableStateOf(assetTelemetry) }
    var displayedStreamerStats by remember { mutableStateOf(streamerStats) }

    if (!isFrozen) {
        displayedSnapshot = snapshot
        displayedTrackedGpuMb = trackedGpuMb
        displayedAssetTelemetry = assetTelemetry
        displayedStreamerStats = streamerStats
    }

    AccessibleAutoDismissEffect(
        key = copiedUuid,
        active = copiedUuid != null,
        baseTimeoutMs = 1_500L,
        containsText = true,
        containsControls = false,
        onDismiss = { copiedUuid = null },
    )

    val filteredEntries = remember(displayedSnapshot.entries, activeFilter, uuidQuery, sortOrder) {
        filterAndSortTextureConsoleEntries(
            entries = displayedSnapshot.entries,
            filter = activeFilter,
            uuidQuery = uuidQuery,
            sortOrder = sortOrder,
        )
    }

    val queuedCount = displayedStreamerStats?.queuedCount
        ?: displayedSnapshot.entries.count { it.streamState == TextureConsoleStreamState.QUEUED }
    val subtitleText = stringResource(
        FeatureWorldToolsR.string.texture_console_subtitle_format,
        LocaleFormatters.formatInteger(displayedSnapshot.totalResidentCount),
        LocaleFormatters.formatInteger(queuedCount),
    )

    val copyUuid: (UUID) -> Unit = { id ->
        val fullUuid = id.toString()
        if (onCopyText != null) {
            onCopyText(fullUuid)
        } else {
            val cm = context.getSystemService(ClipboardManager::class.java)
            cm?.setPrimaryClip(
                ClipData.newPlainText(
                    context.getString(FeatureWorldToolsR.string.texture_console_clipboard_label),
                    fullUuid,
                ),
            )
        }
        copiedUuid = id
    }

    val fontScale = currentEffectiveFontScale()
    val compactHeaderReserve = if (fontScale >= 1.5f) 420.dp else 380.dp

    ThemedBottomSheet(
        onDismissRequest = onDismiss,
        title = stringResource(ViewerResourceBridge.stringResByName("texture_console_title", "Texture Console")),
        subtitle = subtitleText,
        sheetState = sheetState,
        onClose = onDismiss,
        closeTestTag = "texture_console_close_button",
        enableReaderTypographyToggle = true,
        scrollableBody = false,
        compactBodyHeaderReserve = compactHeaderReserve,
        archetype = AdaptiveSheetArchetype.CONTENT_READER,
        modifier = modifier.testTag("texture_console_sheet"),
        headerActions = {
            val contentCs = MaterialTheme.colorScheme
            val freezeLabel = stringResource(
                if (isFrozen) FeatureWorldToolsR.string.texture_console_resume else FeatureWorldToolsR.string.texture_console_freeze,
            )
            val freezeCd = stringResource(
                if (isFrozen) FeatureWorldToolsR.string.texture_console_resume_cd else FeatureWorldToolsR.string.texture_console_freeze_cd,
            )
            val containerColor = if (isFrozen) contentCs.primaryContainer else contentCs.surfaceContainer
            val contentColor = if (isFrozen) contentCs.onPrimaryContainer else contentCs.onSurface
            val borderColor = if (isFrozen) contentCs.primary else look.controlBorder
            ThemedClickableSurface(
                onClick = onToggleFreeze,
                shape = look.chipShape,
                color = containerColor,
                border = resolveTextureConsoleControlBorder(look = look, borderColor = borderColor),
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .semantics(mergeDescendants = true) {
                        contentDescription = freezeCd
                        role = Role.Button
                        toggleableState = ToggleableState(isFrozen)
                    }
                    .testTag("texture_console_freeze_button"),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = density.cardPadding, vertical = density.rowVerticalPadding),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(density.compactSpacing),
                ) {
                    Icon(
                        imageVector = if (isFrozen) LinkpointIcons.Media.Play else LinkpointIcons.Action.ScrollFreeze,
                        contentDescription = null,
                        tint = if (isFrozen) contentColor else contentCs.primary,
                        modifier = Modifier.size(16.dp),
                    )
                    Text(
                        text = freezeLabel,
                        style = MaterialTheme.typography.labelLarge,
                        color = contentColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        },
    ) {
        val frostedCs = MaterialTheme.colorScheme
        val monoLabelMedium = MaterialTheme.typography.labelMedium.withTelemetryTabularMono()
        val monoLabelSmall = MaterialTheme.typography.labelSmall.withTelemetryTabularMono()
        // Firestorm-style VRAM and cache summary strip
        TextureConsoleSummaryStrip(
            trackedGpuMb = displayedTrackedGpuMb,
            vramBudgetMb = vramBudgetMb,
            assetTelemetry = displayedAssetTelemetry,
            streamerStats = displayedStreamerStats,
            monoLabelMedium = monoLabelMedium,
            monoLabelSmall = monoLabelSmall,
        )

        ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)

        // Search + Sort + Filter controls
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = density.listSpacing),
            verticalArrangement = Arrangement.spacedBy(density.listSpacing),
        ) {
            val fontScale = currentEffectiveFontScale()
            val searchFocusController = remember { MovableFocusController(null) }
            val searchField = rememberMovableSlot(focusController = searchFocusController) { searchModifier ->
                ThemedSearchTextField(
                    value = uuidQuery,
                    onValueChange = { uuidQuery = it },
                    accessibilityLabel = stringResource(FeatureWorldToolsR.string.texture_console_search_placeholder),
                    placeholder = {
                        Text(
                            text = stringResource(FeatureWorldToolsR.string.texture_console_search_placeholder),
                            style = monoLabelMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    leadingIcon = {
                        Icon(
                            imageVector = LinkpointIcons.Action.Search,
                            contentDescription = null,
                            tint = frostedCs.onSurfaceVariant,
                            modifier = Modifier.size(18.dp),
                        )
                    },
                    trailingIcon = if (uuidQuery.isNotEmpty()) {
                        {
                            ThemedIconButton(
                                onClick = { uuidQuery = "" },
                                modifier = Modifier
                                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                    .testTag("texture_console_clear_search_button"),
                            ) {
                                Icon(
                                    imageVector = LinkpointIcons.Action.ClearInput,
                                    contentDescription = stringResource(FeatureWorldToolsR.string.texture_console_clear_search_cd),
                                    tint = frostedCs.onSurfaceVariant,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }
                    } else {
                        null
                    },
                    singleLine = true,
                    textStyle = monoLabelMedium,
                    modifier = searchModifier.testTag("texture_console_search_input"),
                )
            }
            val sortControl: @Composable () -> Unit = {
                val currentSortLabel = sortOrderLabel(sortOrder)
                val sortMenuCd = stringResource(FeatureWorldToolsR.string.texture_console_sort_menu_cd, currentSortLabel)
                val tonalSortExpanded = sortMenuExpanded && look.look.card == CardStyle.TONAL && !look.highContrast
                val sortContainerColor = if (tonalSortExpanded) frostedCs.secondaryContainer else frostedCs.surfaceContainer
                val sortContentColor = if (tonalSortExpanded) frostedCs.onSecondaryContainer else frostedCs.onSurface
                val sortIconTint = if (tonalSortExpanded) frostedCs.onSecondaryContainer else frostedCs.onSurfaceVariant
                val sortBorder = when {
                    look.look.card == CardStyle.TONAL && !look.highContrast -> null
                    sortMenuExpanded -> look.borderStroke(color = frostedCs.primary)
                    else -> look.borderStroke(color = frostedCs.outlineVariant)
                }
                Box {
                    ThemedClickableSurface(
                        onClick = { sortMenuExpanded = true },
                        shape = look.inputShape,
                        color = sortContainerColor,
                        border = sortBorder,
                        allowRuleBorderRouting = false,
                        allowNeutralCardFillNormalization = false,
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .linkpointExpandableSemantics(
                                expanded = sortMenuExpanded,
                                role = Role.Button,
                                mergeDescendants = true,
                            )
                            .semantics { contentDescription = sortMenuCd }
                            .testTag("texture_console_sort_button"),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = density.cardPadding, vertical = density.cardPadding),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(density.microSpacing),
                        ) {
                            Text(
                                text = stringResource(FeatureWorldToolsR.string.texture_console_sort_label, currentSortLabel),
                                style = monoLabelMedium,
                                color = sortContentColor,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Icon(
                                imageVector = LinkpointIcons.Nav.ExpandMore,
                                contentDescription = null,
                                tint = sortIconTint,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }

                    ThemedDropdownMenu(
                        expanded = sortMenuExpanded,
                        onDismissRequest = { sortMenuExpanded = false },
                    ) {
                        for (option in TextureConsoleSortOrder.entries) {
                            val optionLabel = sortOrderLabel(option)
                            val isSelected = option == sortOrder
                            ThemedDropdownMenuItem(
                                text = {
                                    Text(
                                        text = optionLabel,
                                        fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                                    )
                                },
                                trailingIcon = if (isSelected) {
                                    { Icon(LinkpointIcons.Status.Confirm, contentDescription = null) }
                                } else {
                                    null
                                },
                                selected = isSelected,
                                onClick = {
                                    sortOrder = option
                                    sortMenuExpanded = false
                                },
                                modifier = Modifier.testTag("texture_console_sort_option_${option.name}"),
                            )
                        }
                    }
                }
            }

            BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                val stackSearchAndSort = shouldStackTextureConsoleSearchAndSort(
                    availableWidth = maxWidth,
                    effectiveFontScale = fontScale,
                )
                searchFocusController.onTransitionKey(stackSearchAndSort)
                if (stackSearchAndSort) {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(density.itemSpacing),
                    ) {
                        searchField(Modifier.fillMaxWidth())
                        sortControl()
                    }
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(density.itemSpacing),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        searchField(Modifier.weight(1f))
                        sortControl()
                    }
                }
            }

            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(density.itemSpacing),
                contentPadding = PaddingValues(vertical = 2.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .selectableGroup()
                    .testTag("texture_console_filter_row"),
            ) {
                items(TextureConsoleFilter.entries, key = { it.name }) { filter ->
                    val selected = filter == activeFilter
                    ThemedChip(
                        selected = selected,
                        onClick = { activeFilter = filter },
                        leadingIcon = if (selected) {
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
                                text = filterLabel(filter),
                                style = monoLabelMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .testTag("texture_console_filter_${filter.name}"),
                    )
                }
            }
        }

        ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)

        if (displayedSnapshot.truncated) {
            Text(
                text = pluralStringResource(
                    ViewerResourceBridge.pluralResByName("texture_console_truncated_notice", "Showing top %1\$d of %2\$d texture", "Showing top %1\$d of %2\$d textures"),
                    displayedSnapshot.totalTrackedCount,
                    displayedSnapshot.entries.size,
                    displayedSnapshot.totalTrackedCount,
                ),
                style = monoLabelSmall,
                color = frostedCs.onSurfaceVariant,
                modifier = Modifier
                    .padding(top = density.compactSpacing)
                    .linkpointPoliteStatus()
                    .testTag("texture_console_truncated_notice"),
            )
        }

        // Scrollable texture list
        if (filteredEntries.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 140.dp)
                    .padding(vertical = density.sectionSpacing)
                    .linkpointPoliteStatus(mergeDescendants = true)
                    .testTag("texture_console_empty_state"),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = stringResource(
                        if (displayedSnapshot.entries.isEmpty()) {
                            FeatureWorldToolsR.string.texture_console_empty_none
                        } else {
                            FeatureWorldToolsR.string.texture_console_empty_filtered
                        },
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                    color = frostedCs.onSurfaceVariant,
                )
            }
        } else {
            val isUnifiedScroll = LocalCompactChromeUnifiedScroll.current
            CompactChromeAdaptiveList(
                items = filteredEntries,
                key = { it.id },
                modifier = Modifier
                    .fillMaxWidth()
                    .then(
                        if (!isUnifiedScroll) {
                            Modifier.adaptiveSheetListHeight(
                                columnScope = this,
                                phoneMaxHeight = 460.dp,
                                useWeightOnBottomSheet = true,
                            )
                        } else {
                            Modifier
                        },
                    )
                    .testTag("texture_console_list"),
                contentPadding = PaddingValues(vertical = density.listSpacing),
                verticalArrangement = Arrangement.spacedBy(density.listSpacing),
            ) { entry ->
                TextureConsoleRowCard(
                    entry = entry,
                    isCopied = copiedUuid == entry.id,
                    onCopyUuid = { copyUuid(entry.id) },
                    onEvict = { onEvictTexture(entry.id) },
                    monoLabelMedium = monoLabelMedium,
                    monoLabelSmall = monoLabelSmall,
                )
            }
        }
    }
}

@Composable
private fun TextureConsoleSummaryStrip(
    trackedGpuMb: Int,
    vramBudgetMb: Int,
    assetTelemetry: AssetPipelineTelemetry?,
    streamerStats: TextureStreamerTelemetry?,
    monoLabelMedium: androidx.compose.ui.text.TextStyle,
    monoLabelSmall: androidx.compose.ui.text.TextStyle,
) {
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val look = LocalLinkpointLook.current
    val budget = vramBudgetMb.coerceAtLeast(0)
    val ratio = if (budget > 0) (trackedGpuMb.toFloat() / budget.toFloat()).coerceIn(0f, 1f) else 0f
    val pctText = if (budget > 0) "${(ratio * 100f).roundToInt()}%" else "—"
    val usedText = LocaleFormatters.formatInteger(trackedGpuMb.coerceAtLeast(0))
    val budgetText = if (budget > 0) LocaleFormatters.formatInteger(budget) else "—"

    val ramHitText = assetTelemetry?.ramHitRate?.let {
        "${LocaleFormatters.formatDecimal(it * 100f, decimals = 0)}%"
    } ?: "—"
    val diskHitText = assetTelemetry?.diskHitRate?.let {
        "${LocaleFormatters.formatDecimal(it * 100f, decimals = 0)}%"
    } ?: "—"
    val queuedText = streamerStats?.let { LocaleFormatters.formatInteger(it.queuedCount) } ?: "—"
    val activeText = streamerStats?.let { LocaleFormatters.formatInteger(it.activeCount) } ?: "—"

    val useFlatWireframeChrome = look.usesFlatWireframeOverflowChrome()
    val vramTier = resolveTextureConsoleVramTier(ratio)
    val vramTierTone = textureConsoleVramBadgeTone(vramTier)
    val vramTierLabel = when (vramTier) {
        TextureConsoleVramTier.CRITICAL -> stringResource(FeatureWorldToolsR.string.texture_console_vram_tier_critical)
        TextureConsoleVramTier.WARNING -> stringResource(FeatureWorldToolsR.string.texture_console_vram_tier_warning)
        TextureConsoleVramTier.NORMAL -> stringResource(FeatureWorldToolsR.string.texture_console_vram_tier_normal)
    }
    val solidFillColor = resolveTextureConsoleVramSolidColor(
        ratio = ratio,
        colorScheme = cs,
        extra = lp,
    )
    val barBrush = if (useFlatWireframeChrome) {
        null
    } else {
        when (vramTier) {
            TextureConsoleVramTier.CRITICAL -> Brush.horizontalGradient(listOf(lp.warn, cs.error))
            TextureConsoleVramTier.WARNING -> Brush.horizontalGradient(listOf(lp.ok, lp.warn))
            TextureConsoleVramTier.NORMAL -> Brush.horizontalGradient(listOf(lp.ok, lp.ok))
        }
    }
    val vramBarCd = stringResource(FeatureWorldToolsR.string.texture_console_vram_bar_cd)
    val vramBarStateDesc = stringResource(
        FeatureWorldToolsR.string.texture_console_vram_bar_state,
        usedText,
        budgetText,
        pctText,
        vramTierLabel,
    )

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = look.densityTokens.menuItemVerticalPadding)
            .testTag("texture_console_summary_strip"),
        verticalArrangement = Arrangement.spacedBy(look.densityTokens.compactSpacing),
    ) {
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(look.densityTokens.listSpacing),
            verticalArrangement = Arrangement.spacedBy(look.densityTokens.microSpacing),
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(FeatureWorldToolsR.string.texture_console_vram_summary, usedText, budgetText, pctText),
                style = monoLabelMedium,
                color = cs.onSurface,
                modifier = Modifier.testTag("texture_console_vram_text"),
            )
            ThemedStatusBadge(
                label = vramTierLabel,
                tone = vramTierTone,
                surface = cs.surface,
                modifier = Modifier.testTag("texture_console_vram_tier_badge"),
            )
        }
        ThemedLinearTrack(
            progress = ratio,
            fillColor = solidFillColor,
            fillBrush = barBrush,
            fillModifier = Modifier.testTag("texture_console_vram_fill"),
            trackFillColor = cs.surfaceContainerHighest,
            borderColor = if (useFlatWireframeChrome) look.controlBorder else lp.trackOutline,
            height = 8.dp,
            shape = look.progressTrackShape,
            contentDescription = vramBarCd,
            stateDescription = vramBarStateDesc,
            modifier = Modifier.testTag("texture_console_vram_bar"),
        )
        Text(
            text = stringResource(
                FeatureWorldToolsR.string.texture_console_cache_summary,
                ramHitText,
                diskHitText,
                queuedText,
                activeText,
            ),
            style = monoLabelSmall,
            color = cs.onSurfaceVariant,
            modifier = Modifier.testTag("texture_console_cache_text"),
        )
    }
}

enum class TextureConsoleVramTier {
    NORMAL,
    WARNING,
    CRITICAL,
}

fun resolveTextureConsoleVramTier(ratio: Float): TextureConsoleVramTier = when {
    ratio >= 0.85f -> TextureConsoleVramTier.CRITICAL
    ratio >= 0.6f -> TextureConsoleVramTier.WARNING
    else -> TextureConsoleVramTier.NORMAL
}

fun textureConsoleVramBadgeTone(tier: TextureConsoleVramTier): StatusBadgeTone = when (tier) {
    TextureConsoleVramTier.NORMAL -> StatusBadgeTone.POSITIVE
    TextureConsoleVramTier.WARNING -> StatusBadgeTone.WARNING
    TextureConsoleVramTier.CRITICAL -> StatusBadgeTone.ERROR
}

fun resolveTextureConsoleVramSolidColor(
    ratio: Float,
    colorScheme: ColorScheme,
    extra: LinkpointColors,
): Color = when (resolveTextureConsoleVramTier(ratio)) {
    TextureConsoleVramTier.CRITICAL -> colorScheme.error
    TextureConsoleVramTier.WARNING -> extra.warn
    TextureConsoleVramTier.NORMAL -> extra.ok
}

fun textureConsoleStateBadgeTone(state: TextureConsoleStreamState): StatusBadgeTone = when (state) {
    TextureConsoleStreamState.POOLED_FULL -> StatusBadgeTone.POSITIVE

    TextureConsoleStreamState.POOLED_PREVIEW -> StatusBadgeTone.WARNING

    TextureConsoleStreamState.STREAMING,
    TextureConsoleStreamState.QUEUED,
    -> StatusBadgeTone.PRIMARY

    TextureConsoleStreamState.FAILED -> StatusBadgeTone.ERROR
}

fun shouldStackTextureConsoleRowHeader(
    availableWidth: Dp,
    effectiveFontScale: Float,
): Boolean {
    val safeScale = if (effectiveFontScale.isFinite()) effectiveFontScale.coerceAtLeast(0f) else 1.0f
    return (availableWidth != Dp.Unspecified && availableWidth < 360.dp) || safeScale >= 1.5f
}

@Composable
private fun TextureConsoleRowCard(
    entry: TextureConsoleEntry,
    isCopied: Boolean,
    onCopyUuid: () -> Unit,
    onEvict: () -> Unit,
    monoLabelMedium: androidx.compose.ui.text.TextStyle,
    monoLabelSmall: androidx.compose.ui.text.TextStyle,
) {
    val look = LocalLinkpointLook.current

    val badgeLabel = stateBadgeLabel(entry.streamState)
    val badgeTone = textureConsoleStateBadgeTone(entry.streamState)

    val dimText = formatTextureConsoleDimensions(entry)
    val priorityLabel = priorityTierLabel(entry.priorityTier)
    val distText = entry.distanceMeters?.takeIf { it.isFinite() && it >= 0f }?.let {
        "${LocaleFormatters.formatDecimal(it, decimals = 1)}m"
    } ?: "—"
    val metaLine = "$dimText · $priorityLabel · $distText"

    ThemedCard(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("texture_console_row_${entry.id}"),
        contentPadding = PaddingValues(
            horizontal = resolveThemedCardRuleAwareHorizontalPadding(
                look = LocalLinkpointLook.current,
                defaultHorizontal = look.densityTokens.cardPadding,
            ),
            vertical = look.densityTokens.rowVerticalPadding,
        ),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(
            verticalArrangement = Arrangement.spacedBy(look.densityTokens.microSpacing),
        ) {
            val densityTokens = look.densityTokens
            BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                val stackHeader = shouldStackTextureConsoleRowHeader(
                    availableWidth = maxWidth,
                    effectiveFontScale = currentEffectiveFontScale(),
                )
                if (stackHeader) {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(densityTokens.microSpacing),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(densityTokens.compactSpacing),
                        ) {
                            Text(
                                text = entry.shortUuid,
                                style = MaterialTheme.typography.titleSmall.withTelemetryTabularMono(),
                                color = contentCs.onSurface,
                                modifier = Modifier
                                    .weight(1f, fill = false)
                                    .testTag("texture_console_row_uuid_${entry.id}"),
                            )
                            ThemedStatusBadge(
                                label = badgeLabel,
                                tone = badgeTone,
                                surface = contentCs.surfaceContainer,
                                modifier = Modifier.testTag("texture_console_row_state_${entry.id}"),
                            )
                        }
                        Text(
                            text = formatTextureConsoleBytes(entry.residentGpuBytes),
                            style = MaterialTheme.typography.titleSmall
                                .withTelemetryTabularMono()
                                .copy(fontWeight = FontWeight.SemiBold),
                            color = contentCs.onSurface,
                            modifier = Modifier.testTag("texture_console_row_vram_${entry.id}"),
                        )
                    }
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Row(
                            modifier = Modifier.weight(1f),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(densityTokens.compactSpacing),
                        ) {
                            Text(
                                text = entry.shortUuid,
                                style = MaterialTheme.typography.titleSmall.withTelemetryTabularMono(),
                                color = contentCs.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.testTag("texture_console_row_uuid_${entry.id}"),
                            )
                            ThemedStatusBadge(
                                label = badgeLabel,
                                tone = badgeTone,
                                surface = contentCs.surfaceContainer,
                                modifier = Modifier.testTag("texture_console_row_state_${entry.id}"),
                            )
                        }
                        Spacer(Modifier.width(densityTokens.compactSpacing))
                        Text(
                            text = formatTextureConsoleBytes(entry.residentGpuBytes),
                            style = MaterialTheme.typography.titleSmall
                                .withTelemetryTabularMono()
                                .copy(fontWeight = FontWeight.SemiBold),
                            color = contentCs.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.testTag("texture_console_row_vram_${entry.id}"),
                        )
                    }
                }
            }

            ThemedSelectionActionBar(
                summary = {
                    Text(
                        text = metaLine,
                        style = monoLabelSmall,
                        color = contentCs.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.testTag("texture_console_row_meta_${entry.id}"),
                    )
                },
                actions = {
                    val copyCd = stringResource(
                        if (isCopied) {
                            ViewerResourceBridge.stringResByName("texture_console_action_copied_cd", "Copied texture UUID %1\$s")
                        } else {
                            ViewerResourceBridge.stringResByName("texture_console_action_copy_cd", "Copy texture UUID %1\$s")
                        },
                        entry.shortUuid,
                    )
                    val evictCd = stringResource(FeatureWorldToolsR.string.texture_console_action_evict_cd, entry.shortUuid)
                    Box(
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .clip(look.buttonShape)
                            .themedAudioClickable(role = Role.Button, onClick = onCopyUuid)
                            .then(if (isCopied) Modifier.linkpointPoliteStatus() else Modifier)
                            .semantics(mergeDescendants = true) { contentDescription = copyCd }
                            .testTag("texture_console_copy_${entry.id}"),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = stringResource(
                                if (isCopied) FeatureWorldToolsR.string.texture_console_action_copied else FeatureWorldToolsR.string.texture_console_action_copy,
                            ),
                            style = monoLabelMedium,
                            color = contentCs.primary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Box(
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .clip(look.buttonShape)
                            .themedAudioClickable(role = Role.Button, onClick = onEvict)
                            .semantics(mergeDescendants = true) { contentDescription = evictCd }
                            .testTag("texture_console_evict_${entry.id}"),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = stringResource(FeatureWorldToolsR.string.texture_console_action_evict),
                            style = monoLabelMedium,
                            color = contentCs.error,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                },
                role = ThemedSurfaceRole.TILE,
                containerColor = contentCs.surfaceContainerLow,
                contentPadding = PaddingValues(
                    horizontal = densityTokens.compactSpacing,
                    vertical = densityTokens.microSpacing,
                ),
                horizontalSpacing = densityTokens.compactSpacing,
                verticalSpacing = densityTokens.microSpacing,
                singleRowMinWidth = 360.dp,
            )
        }
    }
}

@Composable
private fun sortOrderLabel(order: TextureConsoleSortOrder): String = when (order) {
    TextureConsoleSortOrder.VRAM -> stringResource(FeatureWorldToolsR.string.texture_console_sort_vram)
    TextureConsoleSortOrder.STATE -> stringResource(FeatureWorldToolsR.string.texture_console_sort_state)
    TextureConsoleSortOrder.DIMENSION -> stringResource(FeatureWorldToolsR.string.texture_console_sort_dimension)
    TextureConsoleSortOrder.PRIORITY -> stringResource(FeatureWorldToolsR.string.texture_console_sort_priority)
    TextureConsoleSortOrder.DISTANCE -> stringResource(ViewerResourceBridge.stringResByName("texture_console_sort_distance", "Distance"))
}

@Composable
private fun filterLabel(filter: TextureConsoleFilter): String = when (filter) {
    TextureConsoleFilter.ALL -> stringResource(FeatureWorldToolsR.string.texture_console_filter_all)
    TextureConsoleFilter.STREAMING -> stringResource(FeatureWorldToolsR.string.texture_console_filter_streaming)
    TextureConsoleFilter.PREVIEW -> stringResource(FeatureWorldToolsR.string.texture_console_filter_preview)
    TextureConsoleFilter.FULL -> stringResource(FeatureWorldToolsR.string.texture_console_filter_full)
    TextureConsoleFilter.FAILED -> stringResource(FeatureWorldToolsR.string.texture_console_filter_failed)
}

@Composable
private fun stateBadgeLabel(state: TextureConsoleStreamState): String = when (state) {
    TextureConsoleStreamState.QUEUED -> stringResource(FeatureWorldToolsR.string.texture_console_state_queued)
    TextureConsoleStreamState.STREAMING -> stringResource(FeatureWorldToolsR.string.texture_console_state_stream)
    TextureConsoleStreamState.POOLED_PREVIEW -> stringResource(FeatureWorldToolsR.string.texture_console_state_preview)
    TextureConsoleStreamState.POOLED_FULL -> stringResource(FeatureWorldToolsR.string.texture_console_state_full)
    TextureConsoleStreamState.FAILED -> stringResource(FeatureWorldToolsR.string.texture_console_state_failed)
}

@Composable
private fun priorityTierLabel(tier: Int): String = when (tier) {
    TextureConsoleEntry.TIER_SELF_AVATAR -> stringResource(FeatureWorldToolsR.string.texture_console_priority_self_avatar)
    TextureConsoleEntry.TIER_OTHER_AVATAR_OR_HUD -> stringResource(ViewerResourceBridge.stringResByName("texture_console_priority_avatar", "Avatar"))
    TextureConsoleEntry.TIER_WORLD_NEAR -> stringResource(FeatureWorldToolsR.string.texture_console_priority_near)
    TextureConsoleEntry.TIER_WORLD_DISTANT -> stringResource(ViewerResourceBridge.stringResByName("texture_console_priority_distant", "Distant"))
    TextureConsoleEntry.TIER_PREVIEW_MIP -> stringResource(FeatureWorldToolsR.string.texture_console_priority_preview)
    else -> stringResource(FeatureWorldToolsR.string.texture_console_priority_unknown)
}
