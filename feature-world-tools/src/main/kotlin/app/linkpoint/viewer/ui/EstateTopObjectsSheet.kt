package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.LandStatEntry
import app.linkpoint.core.model.LandStatReportState
import app.linkpoint.core.model.LandStatReportType
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.WorldBeacon
import app.linkpoint.viewer.SubViewEntry
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.ui.components.AdaptiveSheetArchetype
import app.linkpoint.viewer.ui.components.COMPACT_CHROME_MIN_BODY_HEIGHT_DP
import app.linkpoint.viewer.ui.components.ConfirmDestructiveDialog
import app.linkpoint.viewer.ui.components.LocalCompactChromeUnifiedScroll
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.SkeletonCardList
import app.linkpoint.viewer.ui.components.ThemedBottomSheet
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedSearchTextField
import app.linkpoint.viewer.ui.components.ThemedSegmentedSubViewBar
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.worldTextInputFocus
import java.util.Locale
import kotlin.math.roundToInt
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

/** Sort order for [EstateTopObjectsSheet] results. */
enum class LandStatSortOrder {
    SCORE_DESC,
    NAME_ASC,
}

/** Pure-Kotlin filter, sort, and formatting helpers for [EstateTopObjectsSheet]. */
object EstateTopObjectsState {
    const val TAB_TOP_SCRIPTS = "top_scripts"
    const val TAB_TOP_COLLIDERS = "top_colliders"

    fun filterAndSort(
        entries: List<LandStatEntry>,
        filterText: String,
        sortOrder: LandStatSortOrder,
        locale: Locale = Locale.getDefault(),
    ): List<LandStatEntry> {
        val needle = filterText.trim().lowercase(locale)
        val filtered = if (needle.isEmpty()) {
            entries
        } else {
            entries.filter { entry ->
                entry.taskName.lowercase(locale).contains(needle) ||
                    entry.ownerName.lowercase(locale).contains(needle)
            }
        }
        val nameComparator = LocaleFormatters.stringComparator(locale = locale)
        return when (sortOrder) {
            LandStatSortOrder.SCORE_DESC -> filtered.sortedWith(
                compareByDescending<LandStatEntry> { it.score }
                    .thenBy(nameComparator) { it.taskName }
                    .thenBy { it.taskLocalId },
            )

            LandStatSortOrder.NAME_ASC -> filtered.sortedWith(
                compareBy<LandStatEntry, String>(nameComparator) { it.taskName }
                    .thenByDescending { it.score }
                    .thenBy { it.taskLocalId },
            )
        }
    }

    fun formatScore(
        score: Float,
        msTemplate: String,
        locale: Locale = Locale.getDefault(),
    ): String = LocaleFormatters.formatDecimal(
        value = score,
        decimals = 3,
        template = msTemplate,
        locale = locale,
    )

    fun formatCoordinates(x: Float, y: Float, z: Float): String = "(${x.roundToInt()}, ${y.roundToInt()}, ${z.roundToInt()})"

    fun matchesBeacon(entry: LandStatEntry, beacon: WorldBeacon?): Boolean {
        if (beacon == null) return false
        if (entry.taskLocalId > 0L && beacon.localId == entry.taskLocalId) return true
        return beacon.label == entry.taskName &&
            beacon.position.x.roundToInt() == entry.locationX.roundToInt() &&
            beacon.position.y.roundToInt() == entry.locationY.roundToInt() &&
            beacon.position.z.roundToInt() == entry.locationZ.roundToInt()
    }
}

/**
 * Dedicated modal bottom sheet for inspecting estate Top Scripts and Top Colliders (`LandStatRequest` /
 * `LandStatReply`) with mode switching, filtering, sorting, 3D beacon toggling, local teleport, and
 * confirmed object return.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EstateTopObjectsSheet(
    host: ViewerHost,
    initialReportType: LandStatReportType,
    parcelLocalId: Int,
    onDismiss: () -> Unit,
    onStatus: (String) -> Unit,
) {
    val context = LocalContext.current
    val sessionState by host.session.state.collectAsStateWithLifecycle()
    val isConnected = sessionState == ConnectionState.CONNECTED
    val disconnectedMsg = stringResource(ViewerResourceBridge.stringResByName("shell_reconnecting_action_unavailable", "Reconnecting to simulator. Please wait until connected."))
    val reportState by host.session.landStatReport.collectAsStateWithLifecycle()
    val activeBeacon by host.activeBeacon.collectAsStateWithLifecycle()
    var selectedType by remember(initialReportType) { mutableStateOf(initialReportType) }
    var filterText by remember { mutableStateOf("") }
    var sortOrder by remember { mutableStateOf(LandStatSortOrder.SCORE_DESC) }
    var pendingReturnEntry by remember { mutableStateOf<LandStatEntry?>(null) }

    LaunchedEffect(selectedType, isConnected) {
        if (isConnected) {
            val _ = runConnectedSessionAction(host.session) {
                host.session.requestLandStat(selectedType)
            }
        }
    }

    ThemedBottomSheet(
        onDismissRequest = onDismiss,
        title = stringResource(FeatureWorldToolsR.string.settings_estate_top_objects_title),
        closeTestTag = "estate_top_objects_close_btn",
        headerActions = {
            ThemedIconButton(
                onClick = {
                    val _ = runConnectedSessionAction(host.session, disconnectedMsg, onStatus) {
                        host.session.requestLandStat(selectedType)
                    }
                },
                enabled = isConnected,
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag("estate_top_objects_refresh_btn"),
            ) {
                Icon(
                    imageVector = LinkpointIcons.Action.Refresh,
                    contentDescription = stringResource(FeatureWorldToolsR.string.settings_estate_top_objects_refresh_cd),
                )
            }
        },
        modifier = Modifier.testTag("estate_top_objects_sheet"),
        scrollableBody = false,
        compactMinBodyHeight = resolveEstateTopObjectsCompactMinBodyHeight(currentEffectiveFontScale()),
        archetype = AdaptiveSheetArchetype.CONTENT_READER,
    ) {
        EstateTopObjectsContent(
            reportType = selectedType,
            reportState = reportState,
            isConnected = isConnected,
            filterText = filterText,
            sortOrder = sortOrder,
            activeBeacon = activeBeacon,
            filterFieldModifier = Modifier.worldTextInputFocus(host.worldInput),
            onSelectReportType = { selectedType = it },
            onFilterChange = { filterText = it },
            onToggleSortOrder = {
                sortOrder = if (sortOrder == LandStatSortOrder.SCORE_DESC) {
                    LandStatSortOrder.NAME_ASC
                } else {
                    LandStatSortOrder.SCORE_DESC
                }
            },
            onToggleBeacon = { entry ->
                val isSame = EstateTopObjectsState.matchesBeacon(entry, activeBeacon)
                if (isSame) {
                    host.setActiveBeacon(null)
                    onStatus(context.getString(FeatureWorldToolsR.string.settings_estate_top_objects_beacon_cleared))
                } else {
                    val label = entry.taskName.ifBlank { context.getString(FeatureWorldToolsR.string.settings_estate_top_objects_unnamed_object) }
                    host.setActiveBeacon(
                        WorldBeacon(
                            label = label,
                            position = Vec3(entry.locationX, entry.locationY, entry.locationZ),
                            localId = entry.taskLocalId.takeIf { it > 0L },
                        ),
                    )
                    onStatus(context.getString(FeatureWorldToolsR.string.settings_estate_top_objects_beacon_set, label))
                }
            },
            onTeleport = { entry ->
                if (runConnectedSessionAction(host.session, disconnectedMsg, onStatus) {
                        val _ = host.session.teleportLocal(entry.locationX, entry.locationY, entry.locationZ)
                    }
                ) {
                    onStatus(
                        context.getString(
                            FeatureWorldToolsR.string.settings_estate_top_objects_teleported,
                            EstateTopObjectsState.formatCoordinates(entry.locationX, entry.locationY, entry.locationZ),
                        ),
                    )
                    onDismiss()
                }
            },
            onRequestReturn = { entry ->
                pendingReturnEntry = entry
            },
        )
    }

    val returnTarget = pendingReturnEntry
    if (returnTarget != null) {
        val objLabel = returnTarget.taskName.ifBlank {
            stringResource(FeatureWorldToolsR.string.settings_estate_top_objects_unnamed_object)
        }
        val ownerLabel = returnTarget.ownerName.ifBlank { "—" }
        ConfirmDestructiveDialog(
            title = stringResource(FeatureWorldToolsR.string.settings_estate_top_objects_return_title),
            message = stringResource(FeatureWorldToolsR.string.settings_estate_top_objects_return_message, objLabel, ownerLabel),
            confirmLabel = stringResource(FeatureWorldToolsR.string.settings_estate_top_objects_return),
            onConfirm = {
                pendingReturnEntry = null
                if (runConnectedSessionAction(host.session, disconnectedMsg, onStatus) {
                        val sent = host.session.returnLandStatTask(
                            taskId = returnTarget.taskId,
                            taskLocalId = returnTarget.taskLocalId,
                            parcelLocalId = parcelLocalId,
                        )
                        if (sent) {
                            onStatus(context.getString(FeatureWorldToolsR.string.settings_estate_top_objects_return_sent, objLabel))
                        } else {
                            onStatus(context.getString(FeatureWorldToolsR.string.settings_estate_top_objects_return_failed))
                        }
                    }
                ) {
                    // Status emitted inside connected action
                }
            },
            onDismiss = { pendingReturnEntry = null },
            confirmTestTag = "estate_top_objects_return_confirm_btn",
            dismissTestTag = "estate_top_objects_return_dismiss_btn",
        )
    }
}

/**
 * Computes the minimum remaining body height below which [EstateTopObjectsSheet] unpins its
 * header into unified vertical scrolling, scaling the fixed body-header reserve with
 * [effectiveFontScale] so empty/filtered states are not clipped at 1.5x/2.0x text scale.
 */
fun resolveEstateTopObjectsCompactMinBodyHeight(effectiveFontScale: Float): Dp {
    val safeScale = if (effectiveFontScale.isFinite()) effectiveFontScale.coerceAtLeast(1f) else 1f
    return COMPACT_CHROME_MIN_BODY_HEIGHT_DP + 260.dp * safeScale
}

/**
 * Stateless body for [EstateTopObjectsSheet] enabling direct behavioral Robolectric Compose testing
 * of tabs, filtering, sorting, 48dp touch targets, and card actions.
 */
@Composable
fun EstateTopObjectsContent(
    reportType: LandStatReportType,
    reportState: LandStatReportState,
    isConnected: Boolean,
    filterText: String,
    sortOrder: LandStatSortOrder,
    activeBeacon: WorldBeacon?,
    onSelectReportType: (LandStatReportType) -> Unit,
    onFilterChange: (String) -> Unit,
    onToggleSortOrder: () -> Unit,
    onToggleBeacon: (LandStatEntry) -> Unit,
    onTeleport: (LandStatEntry) -> Unit,
    onRequestReturn: (LandStatEntry) -> Unit,
    modifier: Modifier = Modifier,
    filterFieldModifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(),
) {
    val cs = MaterialTheme.colorScheme
    val densityTokens = LocalLinkpointLook.current.densityTokens
    val topScriptsLabel = stringResource(FeatureWorldToolsR.string.settings_estate_tools_top_scripts)
    val topCollidersLabel = stringResource(FeatureWorldToolsR.string.settings_estate_tools_top_colliders)
    val tabs = remember(topScriptsLabel, topCollidersLabel) {
        listOf(
            SubViewEntry(EstateTopObjectsState.TAB_TOP_SCRIPTS, topScriptsLabel),
            SubViewEntry(EstateTopObjectsState.TAB_TOP_COLLIDERS, topCollidersLabel),
        )
    }
    val selectedTabId = if (reportType == LandStatReportType.TOP_SCRIPTS) {
        EstateTopObjectsState.TAB_TOP_SCRIPTS
    } else {
        EstateTopObjectsState.TAB_TOP_COLLIDERS
    }
    val activeLocale = LocalConfiguration.current.locales.get(0)
        ?: LocaleFormatters.defaultLocale()
    val visibleEntries = remember(reportState.entries, filterText, sortOrder, activeLocale) {
        EstateTopObjectsState.filterAndSort(reportState.entries, filterText, sortOrder, locale = activeLocale)
    }
    val msTemplate = stringResource(FeatureWorldToolsR.string.settings_estate_top_objects_score_ms)

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(contentPadding),
        verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
    ) {
        if (!isConnected) {
            SimulatorReconnectingBanner(testTag = "estate_top_objects_reconnecting_banner")
        }

        ThemedSegmentedSubViewBar(
            entries = tabs,
            selectedId = selectedTabId,
            onSelect = { id ->
                onSelectReportType(
                    if (id == EstateTopObjectsState.TAB_TOP_COLLIDERS) {
                        LandStatReportType.TOP_COLLIDERS
                    } else {
                        LandStatReportType.TOP_SCRIPTS
                    },
                )
            },
            hideOnLcars = false,
            scrollable = false,
            testTagProvider = { "estate_top_objects_tab_${it.id}" },
            modifier = Modifier.fillMaxWidth(),
        )

        ThemedSearchTextField(
            value = filterText,
            onValueChange = onFilterChange,
            label = { Text(stringResource(FeatureWorldToolsR.string.settings_estate_top_objects_filter_placeholder)) },
            leadingIcon = {
                Icon(
                    imageVector = LinkpointIcons.Action.Search,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
            },
            singleLine = true,
            modifier = Modifier
                .fillMaxWidth()
                .then(filterFieldModifier)
                .testTag("estate_top_objects_filter_input"),
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            val countText = pluralStringResource(
                FeatureWorldToolsR.plurals.settings_estate_top_objects_count,
                visibleEntries.size,
                visibleEntries.size,
            )
            val sortDescription = when {
                sortOrder == LandStatSortOrder.NAME_ASC ->
                    stringResource(FeatureWorldToolsR.string.settings_estate_top_objects_sorted_by_name)

                reportType == LandStatReportType.TOP_SCRIPTS ->
                    stringResource(FeatureWorldToolsR.string.settings_estate_top_objects_sorted_by_script_time)

                else ->
                    stringResource(FeatureWorldToolsR.string.settings_estate_top_objects_sorted_by_collision_score)
            }
            Text(
                text = stringResource(ViewerResourceBridge.stringResByName("settings_estate_top_objects_caption", "%1\$s · %2\$s"), countText, sortDescription),
                style = MaterialTheme.typography.labelMedium,
                color = cs.onSurfaceVariant,
                // The current sort is meaningful status, not expendable overflow.
                // Let it wrap under Large Type rather than hiding the active sort.
                modifier = Modifier
                    .weight(1f)
                    .testTag("estate_top_objects_caption"),
            )
            Spacer(Modifier.width(LocalLinkpointDensity.current.itemSpacing))
            ThemedButton(
                onClick = onToggleSortOrder,
                variant = ThemedButtonVariant.TEXT,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("estate_top_objects_sort_btn"),
            ) {
                Icon(
                    imageVector = LinkpointIcons.Action.Sort,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                )
                Spacer(Modifier.width(4.dp))
                Text(
                    stringResource(
                        if (sortOrder == LandStatSortOrder.SCORE_DESC) {
                            FeatureWorldToolsR.string.settings_estate_top_objects_sort_name
                        } else {
                            FeatureWorldToolsR.string.settings_estate_top_objects_sort_score
                        },
                    ),
                )
            }
        }

        when {
            reportState.isLoading && visibleEntries.isEmpty() -> {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = LocalLinkpointDensity.current.controlHorizontalPadding)
                        .testTag("estate_top_objects_loading"),
                ) {
                    SkeletonCardList(
                        contentDescription = stringResource(FeatureWorldToolsR.string.settings_estate_top_objects_loading),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }

            visibleEntries.isEmpty() -> {
                Text(
                    text = stringResource(
                        if (filterText.isNotBlank()) {
                            FeatureWorldToolsR.string.settings_estate_top_objects_no_matches
                        } else {
                            FeatureWorldToolsR.string.settings_estate_top_objects_empty
                        },
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                    color = cs.onSurfaceVariant,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = LocalLinkpointDensity.current.controlHorizontalPadding)
                        .testTag("estate_top_objects_empty"),
                )
            }

            else -> {
                val unifiedScroll = LocalCompactChromeUnifiedScroll.current
                val cardStackSpacing = LocalLinkpointLook.current.cardStackSpacing
                if (unifiedScroll) {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(cardStackSpacing),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("estate_top_objects_list"),
                    ) {
                        for (entry in visibleEntries) {
                            key("${entry.taskId}_${entry.taskLocalId}_${entry.taskName}") {
                                EstateTopObjectCard(
                                    entry = entry,
                                    scoreText = EstateTopObjectsState.formatScore(entry.score, msTemplate, locale = activeLocale),
                                    isBeaconActive = EstateTopObjectsState.matchesBeacon(entry, activeBeacon),
                                    isConnected = isConnected,
                                    onToggleBeacon = { onToggleBeacon(entry) },
                                    onTeleport = { onTeleport(entry) },
                                    onReturn = { onRequestReturn(entry) },
                                )
                            }
                        }
                    }
                } else {
                    LazyColumn(
                        verticalArrangement = Arrangement.spacedBy(cardStackSpacing),
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f, fill = false)
                            .testTag("estate_top_objects_list"),
                    ) {
                        items(
                            items = visibleEntries,
                            key = { "${it.taskId}_${it.taskLocalId}_${it.taskName}" },
                        ) { entry ->
                            EstateTopObjectCard(
                                entry = entry,
                                scoreText = EstateTopObjectsState.formatScore(entry.score, msTemplate, locale = activeLocale),
                                isBeaconActive = EstateTopObjectsState.matchesBeacon(entry, activeBeacon),
                                isConnected = isConnected,
                                onToggleBeacon = { onToggleBeacon(entry) },
                                onTeleport = { onTeleport(entry) },
                                onReturn = { onRequestReturn(entry) },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun EstateTopObjectCard(
    entry: LandStatEntry,
    scoreText: String,
    isBeaconActive: Boolean,
    isConnected: Boolean,
    onToggleBeacon: () -> Unit,
    onTeleport: () -> Unit,
    onReturn: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val densityTokens = LocalLinkpointLook.current.densityTokens
    val objectTitle = entry.taskName.ifBlank {
        stringResource(FeatureWorldToolsR.string.settings_estate_top_objects_unnamed_object)
    }
    val ownerLabel = entry.ownerName.ifBlank { "—" }
    val coordsLabel = EstateTopObjectsState.formatCoordinates(entry.locationX, entry.locationY, entry.locationZ)
    val itemTagPrefix = "estate_top_object_${entry.taskLocalId}"

    ThemedSurface(
        containerColor = cs.surfaceContainer,
        modifier = Modifier
            .fillMaxWidth()
            .testTag(itemTagPrefix),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier.padding(densityTokens.cardPadding),
            verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Top,
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                ) {
                    Text(
                        text = objectTitle,
                        style = MaterialTheme.typography.titleMedium,
                        color = contentCs.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = stringResource(
                            FeatureWorldToolsR.string.settings_estate_top_objects_owner_coords,
                            ownerLabel,
                            coordsLabel,
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = contentCs.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Spacer(Modifier.width(LocalLinkpointDensity.current.listSpacing))
                Text(
                    text = scoreText,
                    style = MaterialTheme.typography.titleMedium.copy(
                        fontWeight = FontWeight.Bold,
                        fontFeatureSettings = "tnum",
                    ),
                    color = contentCs.primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            ThemedFlowActionRow {
                ThemedButton(
                    onClick = onToggleBeacon,
                    variant = if (isBeaconActive) ThemedButtonVariant.TONAL else ThemedButtonVariant.OUTLINED,
                    checked = isBeaconActive,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("${itemTagPrefix}_beacon_btn"),
                ) {
                    Text(
                        text = stringResource(FeatureWorldToolsR.string.settings_estate_top_objects_beacon),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                ThemedButton(
                    onClick = onTeleport,
                    enabled = isConnected,
                    variant = ThemedButtonVariant.OUTLINED,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("${itemTagPrefix}_teleport_btn"),
                ) {
                    Text(
                        text = stringResource(FeatureWorldToolsR.string.settings_estate_top_objects_teleport),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                ThemedButton(
                    onClick = onReturn,
                    enabled = isConnected,
                    variant = ThemedButtonVariant.OUTLINED,
                    colors = ButtonDefaults.outlinedButtonColors(
                        contentColor = contentCs.error,
                    ),
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("${itemTagPrefix}_return_btn"),
                ) {
                    Text(
                        text = stringResource(FeatureWorldToolsR.string.settings_estate_top_objects_return),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}
