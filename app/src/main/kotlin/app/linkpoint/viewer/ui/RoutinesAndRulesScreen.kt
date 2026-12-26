package app.linkpoint.viewer.ui

import android.nfc.NfcAdapter
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Nfc
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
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
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.mcp.AutomationCondition
import app.linkpoint.core.mcp.AutomationConditionMatchMode
import app.linkpoint.core.mcp.AutomationConditionType
import app.linkpoint.core.mcp.AutomationContactSetMatch
import app.linkpoint.core.mcp.AutomationCrowdThreshold
import app.linkpoint.core.mcp.AutomationMaturityMatcher
import app.linkpoint.core.mcp.AutomationRule
import app.linkpoint.core.mcp.AutomationScheduleWindow
import app.linkpoint.core.mcp.AutomationStepBuilders
import app.linkpoint.core.mcp.AutomationStepKind
import app.linkpoint.core.mcp.AutomationStorageCodec.intArg
import app.linkpoint.core.mcp.AutomationStorageCodec.stringArg
import app.linkpoint.core.mcp.AutomationTriggerCategory
import app.linkpoint.core.mcp.AutomationTriggerType
import app.linkpoint.core.mcp.QuickRoutine
import app.linkpoint.core.mcp.QuickRoutineIcon
import app.linkpoint.core.mcp.QuickRoutineStatus
import app.linkpoint.core.mcp.QuickRoutineStep
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.TeleportHistoryEntry
import app.linkpoint.core.tools.ContactSet
import app.linkpoint.core.tools.MapTiles
import app.linkpoint.core.tools.PairingPayloadCodec
import app.linkpoint.core.tools.RegionRatingKind
import app.linkpoint.core.tools.ResolvedLandmark
import app.linkpoint.viewer.AutomationBannerState
import app.linkpoint.viewer.DefaultNfcAvailabilityChecker
import app.linkpoint.viewer.LauncherShortcutPublisher
import app.linkpoint.viewer.NfcAvailabilityChecker
import app.linkpoint.viewer.NfcPairingHelper
import app.linkpoint.viewer.NfcWriteResult
import app.linkpoint.viewer.R
import app.linkpoint.viewer.SubViewEntry
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.localizedShortLabel
import app.linkpoint.viewer.theme.ContainerTone
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.opaqueContainerColors
import app.linkpoint.viewer.theme.subtleContainerTint
import app.linkpoint.viewer.ui.components.AdaptiveContentActionRow
import app.linkpoint.viewer.ui.components.AdaptiveDialogArchetype
import app.linkpoint.viewer.ui.components.AdaptiveSheetArchetype
import app.linkpoint.viewer.ui.components.LocalAdaptiveSheetSpec
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.ResponsiveScreenContainer
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedAlertDialog
import app.linkpoint.viewer.ui.components.ThemedBottomSheet
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedDividerStyle
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedSegmentedSubViewBar
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSwitch
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.viewer.world.HudTapMacro
import java.util.Locale
import java.util.UUID

/** Saved outfit option shown as a quick-pick chip in [RoutineBuilderSheet]. */
data class RoutineOutfitOption(
    val name: String,
    val folderUuid: String? = null,
)

/** Fraction of the resolved sheet max width the routine/rule studio forms use. */
internal fun routinesStudioFormWidthFraction(twoColumn: Boolean): Float = if (twoColumn) 0.75f else 1.0f

/** Cap the wide form before filling the remaining bounded width. Phones stay full-width. */
internal fun Modifier.routinesStudioFormWidth(maxWidth: Dp, twoColumn: Boolean): Modifier = if (twoColumn && maxWidth != Dp.Unspecified) {
    widthIn(max = maxWidth * routinesStudioFormWidthFraction(twoColumn)).fillMaxWidth()
} else {
    fillMaxWidth()
}

internal fun buildRoutineOutfitOptions(
    inventory: InventoryState,
    myOutfitsId: UUID?,
    locale: Locale = Locale.getDefault(),
): List<RoutineOutfitOption> {
    val nameComparator = LocaleFormatters.stringComparator(locale = locale)
    return myOutfitsId
        ?.let { inventory.children(it) }
        .orEmpty()
        .filter { it.name.isNotBlank() }
        .sortedWith { a, b ->
            val nameA = a.name.trim()
            val nameB = b.name.trim()
            val nameCmp = nameComparator.compare(nameA, nameB)
            if (nameCmp != 0) return@sortedWith nameCmp
            val exactCmp = nameA.compareTo(nameB)
            if (exactCmp != 0) exactCmp else a.id.toString().compareTo(b.id.toString())
        }
        .map { folder ->
            RoutineOutfitOption(
                name = folder.name.trim(),
                folderUuid = folder.id.toString(),
            )
        }
}

/** Landmark or recent teleport destination shown as a quick-pick chip in [RoutineBuilderSheet]. */
data class RoutineLandmarkOption(
    val label: String,
    val destination: String,
)

internal fun buildRoutineLandmarkOptions(
    favoriteLandmarks: List<InventoryItem>,
    allLandmarks: List<InventoryItem>,
    resolvedLandmarks: Map<UUID, ResolvedLandmark>,
    recentTeleportLocations: List<TeleportHistoryEntry>,
    inventory: InventoryState,
): List<RoutineLandmarkOption> {
    val seenDestinations = LinkedHashSet<String>()
    val result = mutableListOf<RoutineLandmarkOption>()

    fun addResolvedLandmark(item: InventoryItem) {
        val target = PlacesUiLogic.resolveEditableLandmarkTarget(item, inventory)
        val resolved = resolvedLandmarks[item.id] ?: resolvedLandmarks[target.id] ?: return
        val regionName = resolved.regionName?.trim()?.takeIf { it.isNotEmpty() } ?: return
        val slurl = MapTiles.formatSlurl(
            regionName = regionName,
            localX = resolved.localX.toInt(),
            localY = resolved.localY.toInt(),
            localZ = resolved.localZ.toInt(),
        )
        if (seenDestinations.add(slurl.lowercase())) {
            val label = item.name.trim().ifEmpty { regionName }
            result += RoutineLandmarkOption(label = label, destination = slurl)
        }
    }

    for (item in favoriteLandmarks) addResolvedLandmark(item)
    for (item in allLandmarks) addResolvedLandmark(item)
    for (entry in recentTeleportLocations) {
        val regionName = entry.regionName.trim()
        if (regionName.isEmpty()) continue
        val slurl = MapTiles.formatSlurl(
            regionName = regionName,
            localX = entry.x.toInt(),
            localY = entry.y.toInt(),
            localZ = entry.z.toInt(),
        )
        if (seenDestinations.add(slurl.lowercase())) {
            result += RoutineLandmarkOption(label = entry.displayLabel, destination = slurl)
        }
    }
    return result
}

/**
 * Full-featured **Routines & Rules** management dialog opened from [QuickRoutinesSection] in
 * [QuickPrefsDrawer] and [McpControlCenterScreen].
 */
@Composable
fun RoutinesAndRulesDialog(
    host: ViewerHost,
    onDismiss: () -> Unit,
    initialTab: String = TAB_AUTO_RULES,
) {
    val allRoutines by host.allRoutines.collectAsStateWithLifecycle()
    val customRoutines by host.customRoutines.collectAsStateWithLifecycle()
    val rules by host.automationRules.collectAsStateWithLifecycle()
    val routineStatus by host.quickRoutineStatus.collectAsStateWithLifecycle()
    val killSwitchEngaged by host.mcpKillSwitchEngaged.collectAsStateWithLifecycle()
    val bannerState by host.automationBannerState.collectAsStateWithLifecycle()
    val aoProfile by host.aoProfile.collectAsStateWithLifecycle()
    val hudTapMacros by host.hudTapMacros.collectAsStateWithLifecycle()
    val inv by host.session.inventory.collectAsStateWithLifecycle()
    val favoriteLandmarks by host.session.favoriteLandmarks.collectAsStateWithLifecycle()
    val allLandmarks by host.session.allLandmarks.collectAsStateWithLifecycle()
    val resolvedLandmarks by host.session.resolvedLandmarks.collectAsStateWithLifecycle()
    val recentTeleportLocations by host.recentTeleportLocations.collectAsStateWithLifecycle()
    val contactSetState by host.contactSetState.collectAsStateWithLifecycle()

    val connState by host.session.state.collectAsStateWithLifecycle()
    val isConnected = connState == ConnectionState.CONNECTED
    val myOutfitsId = host.session.myOutfitsFolderId()
    LaunchedEffect(
        isConnected,
        myOutfitsId,
        myOutfitsId != null && myOutfitsId in inv.loaded,
    ) {
        if (!isConnected) return@LaunchedEffect
        if (myOutfitsId != null && myOutfitsId !in inv.loaded) {
            val _ = fetchOutfitScreenFolders(
                cofId = null,
                myOutfitsId = myOutfitsId,
                loadedFolders = inv.loaded,
                fetchFolders = host.session::fetchInventoryFolders,
            )
        }
    }

    val activeLocaleTags = LocalConfiguration.current.locales.toLanguageTags()
    val defaultLocale = Locale.getDefault()
    val availableOutfits = remember(inv, myOutfitsId, activeLocaleTags, defaultLocale) {
        buildRoutineOutfitOptions(
            inventory = inv,
            myOutfitsId = myOutfitsId,
            locale = defaultLocale,
        )
    }
    val availableLandmarks = remember(
        favoriteLandmarks,
        allLandmarks,
        resolvedLandmarks,
        recentTeleportLocations,
        inv,
    ) {
        buildRoutineLandmarkOptions(
            favoriteLandmarks = favoriteLandmarks,
            allLandmarks = allLandmarks,
            resolvedLandmarks = resolvedLandmarks,
            recentTeleportLocations = recentTeleportLocations,
            inventory = inv,
        )
    }

    ThemedDialog(
        title = stringResource(R.string.automation_studio_title),
        onDismissRequest = onDismiss,
        showCloseButton = true,
        closeTestTag = "routines_rules_close_button",
        scrollableBody = false,
        archetype = AdaptiveDialogArchetype.CREATIVE_STUDIO,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("routines_rules_dialog"),
    ) {
        RoutinesAndRulesContent(
            allRoutines = allRoutines,
            customRoutines = customRoutines,
            rules = rules,
            availableAoSetNames = aoProfile.sets.map { it.name },
            availableOutfits = availableOutfits,
            availableLandmarks = availableLandmarks,
            availableContactSets = contactSetState.sets,
            availableHudMacros = hudTapMacros,
            routineStatus = routineStatus,
            killSwitchEngaged = killSwitchEngaged,
            bannerState = bannerState,
            initialTab = initialTab,
            onBack = onDismiss,
            onRunRoutine = { host.startQuickRoutine(it) },
            onStopRoutine = host::stopQuickRoutine,
            onSaveRoutine = host::saveCustomRoutine,
            onDeleteRoutine = host::deleteCustomRoutine,
            onMoveCustomRoutine = host::moveCustomRoutine,
            onSaveRule = host::saveAutomationRule,
            onToggleRule = host::setAutomationRuleEnabled,
            onDeleteRule = host::deleteAutomationRule,
            onUndoBanner = host::undoLastAutomationExecution,
            onDismissBanner = host::dismissAutomationBanner,
            onResetKillSwitch = host::resetMcpKillSwitch,
            showTopBar = false,
        )
    }
}

/**
 * Core stateful UI for **Routines & Rules** matching the approved mobile studio layout:
 * segmented `Routines` / `Auto Rules` bar, toggleable rule cards, custom routine CRUD & reorder,
 * parameterized step builder sheet, rule editor sheet, and pinned Stop/Undo banner.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RoutinesAndRulesContent(
    allRoutines: List<QuickRoutine>,
    customRoutines: List<QuickRoutine>,
    rules: List<AutomationRule>,
    availableAoSetNames: List<String>,
    routineStatus: QuickRoutineStatus,
    killSwitchEngaged: Boolean,
    bannerState: AutomationBannerState?,
    onBack: () -> Unit,
    onRunRoutine: (QuickRoutine) -> Unit,
    onStopRoutine: () -> Unit,
    onSaveRoutine: (QuickRoutine) -> Unit,
    onDeleteRoutine: (String) -> Unit,
    onMoveCustomRoutine: (String, Int) -> Unit,
    onSaveRule: (AutomationRule) -> Unit,
    onToggleRule: (String, Boolean) -> Unit,
    onDeleteRule: (String) -> Unit,
    onUndoBanner: () -> Unit,
    onDismissBanner: () -> Unit,
    modifier: Modifier = Modifier,
    initialTab: String = TAB_AUTO_RULES,
    showTopBar: Boolean = true,
    availableOutfits: List<RoutineOutfitOption> = emptyList(),
    availableLandmarks: List<RoutineLandmarkOption> = emptyList(),
    availableContactSets: List<ContactSet> = emptyList(),
    availableHudMacros: List<HudTapMacro> = emptyList(),
    nfcAvailabilityChecker: NfcAvailabilityChecker = DefaultNfcAvailabilityChecker,
    onResetKillSwitch: (() -> Unit)? = null,
) {
    val cs = MaterialTheme.colorScheme
    val screenContext = LocalContext.current
    val nfcAvailable = remember(screenContext, nfcAvailabilityChecker) {
        nfcAvailabilityChecker.isNfcAvailable(screenContext)
    }
    var selectedTab by remember(initialTab) { mutableStateOf(initialTab) }
    var editingRoutine by remember { mutableStateOf<QuickRoutine?>(null) }
    var showRoutineBuilder by remember { mutableStateOf(false) }
    var editingRule by remember { mutableStateOf<AutomationRule?>(null) }
    var showRuleEditor by remember { mutableStateOf(false) }
    var pendingDeleteRoutine by remember { mutableStateOf<QuickRoutine?>(null) }
    var pendingDeleteRule by remember { mutableStateOf<AutomationRule?>(null) }
    var nfcWriteTargetRoutine by remember { mutableStateOf<QuickRoutine?>(null) }
    var nfcStatusMessage by remember { mutableStateOf<String?>(null) }
    var nfcStatusIsError by remember { mutableStateOf(false) }
    var shortcutNotice by remember { mutableStateOf<String?>(null) }
    val launchRoutineNfcWrite: (QuickRoutine) -> Unit = { routine ->
        val adapter = runCatching { NfcAdapter.getDefaultAdapter(screenContext) }.getOrNull()
        val nfcDisabled = adapter != null && runCatching { !adapter.isEnabled }.getOrDefault(true)
        shortcutNotice = null
        if (nfcDisabled) {
            nfcStatusIsError = true
            nfcStatusMessage = screenContext.getString(R.string.qr_nfc_error_disabled)
            nfcWriteTargetRoutine = null
        } else {
            nfcStatusIsError = false
            nfcStatusMessage = null
            nfcWriteTargetRoutine = routine
        }
    }

    val routinesTabLabel = stringResource(R.string.automation_tab_routines)
    val autoRulesTabLabel = stringResource(R.string.automation_tab_auto_rules)
    val tabEntries = remember(routinesTabLabel, autoRulesTabLabel) {
        listOf(
            SubViewEntry(id = TAB_ROUTINES, label = routinesTabLabel),
            SubViewEntry(id = TAB_AUTO_RULES, label = autoRulesTabLabel),
        )
    }
    val running = routineStatus as? QuickRoutineStatus.Running

    ResponsiveScreenContainer(
        modifier = modifier.fillMaxWidth(),
        fillMaxHeight = false,
        contentModifier = Modifier.testTag("routines_rules_screen"),
        contentPadding = PaddingValues(0.dp), // guardrail-allow-zero-padding: embedded container inherits parent sheet padding
    ) {
        val density = LocalLinkpointLook.current.densityTokens
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(density.cardPadding),
        ) {
            // Header row (+ New button always visible; back arrow when rendered standalone)
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                if (showTopBar) {
                    Row(
                        modifier = Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                    ) {
                        ThemedIconButton(
                            onClick = onBack,
                            modifier = Modifier
                                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                .testTag("routines_rules_back_button"),
                        ) {
                            Icon(
                                imageVector = LinkpointIcons.Nav.Back,
                                contentDescription = stringResource(R.string.automation_back_cd),
                            )
                        }
                        Text(
                            text = stringResource(R.string.automation_studio_title),
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                } else {
                    Text(
                        text = stringResource(
                            if (selectedTab == TAB_ROUTINES) {
                                R.string.automation_routines_subtitle
                            } else {
                                R.string.automation_rules_subtitle
                            },
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                ThemedButton(
                    onClick = {
                        if (selectedTab == TAB_ROUTINES) {
                            editingRoutine = null
                            showRoutineBuilder = true
                        } else {
                            editingRule = null
                            showRuleEditor = true
                        }
                    },
                    variant = ThemedButtonVariant.TEXT,
                    contentPadding = PaddingValues(horizontal = LocalLinkpointDensity.current.screenPadding, vertical = 6.dp),
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("routines_rules_new_button"),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Action.Add,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Text(
                        text = stringResource(R.string.automation_new_button),
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }

            // Two-segment control: Routines | Auto Rules
            ThemedSegmentedSubViewBar(
                entries = tabEntries,
                selectedId = selectedTab,
                onSelect = { selectedTab = it },
                hideOnLcars = false,
                scrollable = false,
                testTagProvider = { "automation_tab_${it.id}" },
                modifier = Modifier.fillMaxWidth(),
            )

            if (killSwitchEngaged) {
                val errorColors = cs.opaqueContainerColors(ContainerTone.ERROR)
                ThemedSurface(
                    containerColor = errorColors.container,
                    shape = MaterialTheme.shapes.medium,
                    border = LocalLinkpointLook.current.borderStroke(color = cs.error),
                    modifier = Modifier
                        .fillMaxWidth()
                        .linkpointPoliteStatus(stringResource(R.string.quick_routines_kill_switch_notice))
                        .testTag("automation_kill_switch_banner"),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = LocalLinkpointDensity.current.screenPadding, vertical = LocalLinkpointDensity.current.menuItemVerticalPadding),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                    ) {
                        Text(
                            text = stringResource(R.string.quick_routines_kill_switch_notice),
                            style = MaterialTheme.typography.bodySmall,
                            color = errorColors.content,
                            modifier = Modifier.weight(1f),
                        )
                        if (onResetKillSwitch != null) {
                            ThemedButton(
                                onClick = onResetKillSwitch,
                                variant = ThemedButtonVariant.TEXT,
                                colors = ButtonDefaults.textButtonColors(contentColor = errorColors.content),
                                contentPadding = PaddingValues(horizontal = LocalLinkpointDensity.current.screenPadding, vertical = 6.dp),
                                modifier = Modifier
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("automation_kill_switch_reset_button"),
                            ) {
                                Text(
                                    text = stringResource(R.string.quick_routines_reset_kill_switch_button),
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.SemiBold,
                                )
                            }
                        }
                    }
                }
            }

            // Scrollable tab content
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(density.listSpacing),
            ) {
                if (selectedTab == TAB_AUTO_RULES) {
                    if (rules.isEmpty()) {
                        ThemedCard(modifier = Modifier.fillMaxWidth()) {
                            Column(
                                verticalArrangement = Arrangement.spacedBy(density.listSpacing),
                            ) {
                                Text(
                                    text = stringResource(R.string.automation_rules_empty_title),
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                )
                                Text(
                                    text = stringResource(R.string.automation_rules_empty_body),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = cs.onSurfaceVariant,
                                )
                            }
                        }
                    } else {
                        for (rule in rules) {
                            val routine = allRoutines.firstOrNull { it.id == rule.routineId }
                            AutomationRuleCard(
                                rule = rule,
                                routine = routine,
                                availableContactSets = availableContactSets,
                                enabled = !killSwitchEngaged,
                                onToggle = { next -> onToggleRule(rule.id, next) },
                                onEdit = {
                                    editingRule = rule
                                    showRuleEditor = true
                                },
                                onDelete = { pendingDeleteRule = rule },
                            )
                        }
                    }
                } else {
                    val notice = shortcutNotice ?: nfcStatusMessage
                    if (notice != null) {
                        ThemedInlineStatusBanner(
                            message = notice,
                            tone = if (nfcStatusIsError && shortcutNotice == null) {
                                StatusBadgeTone.ERROR
                            } else {
                                StatusBadgeTone.PRIMARY
                            },
                            liveRegionMode = LiveRegionMode.Polite,
                            modifier = Modifier.testTag("automation_routine_action_notice"),
                        )
                    }
                    // Custom routines first (editable, reorderable, deletable)
                    if (customRoutines.isNotEmpty()) {
                        ThemedSectionTitle(stringResource(R.string.automation_custom_routines_heading))
                        customRoutines.forEachIndexed { idx, routine ->
                            RoutineManageCard(
                                routine = routine,
                                isRunning = running?.routineId == routine.id,
                                canRun = running == null && !killSwitchEngaged,
                                canMoveUp = idx > 0,
                                canMoveDown = idx < customRoutines.lastIndex,
                                nfcAvailable = nfcAvailable,
                                onRun = { onRunRoutine(routine) },
                                onWriteNfcTag = if (nfcAvailable) ({ launchRoutineNfcWrite(routine) }) else null,
                                onPinShortcut = {
                                    val pinned = LauncherShortcutPublisher.requestPinRoutineShortcut(screenContext, routine)
                                    val displayName = LocalizedQuickRoutines.localizedName(screenContext, routine)
                                    shortcutNotice = if (pinned) {
                                        screenContext.getString(R.string.automation_pin_shortcut_requested, displayName)
                                    } else {
                                        screenContext.getString(R.string.automation_pin_shortcut_unsupported)
                                    }
                                },
                                onEdit = {
                                    editingRoutine = routine
                                    showRoutineBuilder = true
                                },
                                onMoveUp = { onMoveCustomRoutine(routine.id, -1) },
                                onMoveDown = { onMoveCustomRoutine(routine.id, 1) },
                                onDelete = { pendingDeleteRoutine = routine },
                            )
                        }
                        ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
                    }

                    // Built-in routines (runnable and duplicatable as custom)
                    val context = LocalContext.current
                    ThemedSectionTitle(stringResource(R.string.automation_builtin_routines_heading))
                    for (routine in allRoutines.filter { it.isBuiltIn }) {
                        RoutineManageCard(
                            routine = routine,
                            isRunning = running?.routineId == routine.id,
                            canRun = running == null && !killSwitchEngaged,
                            canMoveUp = false,
                            canMoveDown = false,
                            nfcAvailable = nfcAvailable,
                            onRun = { onRunRoutine(routine) },
                            onWriteNfcTag = if (nfcAvailable) ({ launchRoutineNfcWrite(routine) }) else null,
                            onPinShortcut = {
                                val pinned = LauncherShortcutPublisher.requestPinRoutineShortcut(context, routine)
                                val displayName = LocalizedQuickRoutines.localizedName(context, routine)
                                shortcutNotice = if (pinned) {
                                    context.getString(R.string.automation_pin_shortcut_requested, displayName)
                                } else {
                                    context.getString(R.string.automation_pin_shortcut_unsupported)
                                }
                            },
                            onEdit = {
                                // Duplicate built-in as a new custom routine
                                editingRoutine = routine.copy(
                                    id = "custom_${UUID.randomUUID().toString().take(8)}",
                                    name = context.getString(
                                        R.string.automation_routine_copy_name,
                                        LocalizedQuickRoutines.localizedName(context, routine),
                                    ),
                                    isBuiltIn = false,
                                )
                                showRoutineBuilder = true
                            },
                            onMoveUp = {},
                            onMoveDown = {},
                            onDelete = null,
                        )
                    }
                }
            }

            nfcWriteTargetRoutine?.let { target ->
                RoutineNfcWriteDialog(
                    routine = target,
                    statusMessage = nfcStatusMessage,
                    statusIsError = nfcStatusIsError,
                    onWriteFeedback = { message, isError, dismiss ->
                        nfcStatusMessage = message
                        nfcStatusIsError = isError
                        if (dismiss) nfcWriteTargetRoutine = null
                    },
                    onDismiss = { nfcWriteTargetRoutine = null },
                )
            }

            // Pinned execution / Undo confirmation banner at bottom (matching Stitch mockup)
            if (running != null) {
                val bannerContext = LocalContext.current
                val runningText = stringResource(
                    R.string.quick_routines_running_banner,
                    LocalizedQuickRoutines.localizedName(bannerContext, running.routineId, running.routineName),
                    running.stepIndex,
                    running.totalSteps,
                    LocalizedQuickRoutines.localizedStepLabelByRunningBanner(
                        context = bannerContext,
                        routineId = running.routineId,
                        oneBasedStepIndex = running.stepIndex,
                        fallbackLabel = running.stepLabel,
                    ),
                )
                ThemedSurface(
                    containerColor = cs.subtleContainerTint(ContainerTone.PRIMARY),
                    shape = MaterialTheme.shapes.medium,
                    border = LocalLinkpointLook.current.borderStroke(color = cs.primary),
                    modifier = Modifier
                        .fillMaxWidth()
                        .linkpointPoliteStatus(runningText).testTag("routines_studio_running_banner"),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = LocalLinkpointDensity.current.menuItemHorizontalPadding, end = LocalLinkpointDensity.current.textButtonHorizontalPadding, top = LocalLinkpointDensity.current.menuItemVerticalPadding, bottom = LocalLinkpointDensity.current.menuItemVerticalPadding),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                    ) {
                        Text(
                            text = runningText,
                            style = MaterialTheme.typography.bodyMedium,
                            color = cs.onSurface,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        ThemedButton(
                            onClick = onStopRoutine,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = cs.errorContainer,
                                contentColor = cs.onErrorContainer,
                            ),
                            contentPadding = PaddingValues(horizontal = LocalLinkpointDensity.current.screenPadding, vertical = 6.dp),
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("routines_studio_stop_button"),
                        ) {
                            Text(stringResource(R.string.quick_routines_stop_button))
                        }
                    }
                }
            } else if (bannerState != null) {
                ThemedSurface(
                    containerColor = cs.surfaceContainerHigh,
                    shape = MaterialTheme.shapes.medium,
                    border = LocalLinkpointLook.current.borderStroke(color = cs.primary),
                    modifier = Modifier
                        .fillMaxWidth()
                        .linkpointPoliteStatus(bannerState.message)
                        .testTag("routines_studio_undo_banner"),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = LocalLinkpointDensity.current.menuItemHorizontalPadding, end = LocalLinkpointDensity.current.textButtonHorizontalPadding, top = LocalLinkpointDensity.current.menuItemVerticalPadding, bottom = LocalLinkpointDensity.current.menuItemVerticalPadding),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                    ) {
                        Text(
                            text = bannerState.message,
                            style = MaterialTheme.typography.bodyMedium,
                            color = cs.onSurface,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        if (bannerState.canUndo) {
                            ThemedButton(
                                onClick = onUndoBanner,
                                variant = ThemedButtonVariant.TEXT,
                                contentPadding = PaddingValues(horizontal = LocalLinkpointDensity.current.screenPadding, vertical = 6.dp),
                                modifier = Modifier
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("routines_studio_undo_button"),
                            ) {
                                Text(
                                    text = stringResource(R.string.automation_undo_button),
                                    fontWeight = FontWeight.SemiBold,
                                )
                            }
                        } else {
                            ThemedButton(
                                onClick = onDismissBanner,
                                variant = ThemedButtonVariant.TEXT,
                                contentPadding = PaddingValues(horizontal = LocalLinkpointDensity.current.screenPadding, vertical = 6.dp),
                                modifier = Modifier
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("routines_studio_dismiss_button"),
                            ) {
                                Text(stringResource(R.string.quick_routines_dismiss_button))
                            }
                        }
                    }
                }
            }
        }
    }

    if (showRoutineBuilder) {
        RoutineBuilderSheet(
            initialRoutine = editingRoutine,
            availableAoSetNames = availableAoSetNames,
            availableOutfits = availableOutfits,
            availableLandmarks = availableLandmarks,
            availableHudMacros = availableHudMacros,
            onDismiss = {
                showRoutineBuilder = false
                editingRoutine = null
            },
            onSave = { routine ->
                onSaveRoutine(routine)
                showRoutineBuilder = false
                editingRoutine = null
            },
        )
    }

    if (showRuleEditor) {
        AutomationRuleEditorSheet(
            initialRule = editingRule,
            allRoutines = allRoutines,
            availableContactSets = availableContactSets,
            onDismiss = {
                showRuleEditor = false
                editingRule = null
            },
            onSave = { rule ->
                onSaveRule(rule)
                showRuleEditor = false
                editingRule = null
            },
        )
    }

    pendingDeleteRoutine?.let { target ->
        ThemedAlertDialog(
            onDismissRequest = { pendingDeleteRoutine = null },
            title = { Text(stringResource(R.string.automation_delete_routine_title)) },
            text = {
                Text(stringResource(R.string.automation_delete_routine_body, target.name))
            },
            confirmButton = {
                ThemedButton(
                    onClick = {
                        onDeleteRoutine(target.id)
                        pendingDeleteRoutine = null
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = cs.errorContainer,
                        contentColor = cs.onErrorContainer,
                    ),
                    modifier = Modifier.testTag("automation_confirm_delete_routine"),
                ) {
                    Text(stringResource(R.string.automation_delete_button))
                }
            },
            dismissButton = {
                ThemedButton(
                    onClick = { pendingDeleteRoutine = null },
                    variant = ThemedButtonVariant.TEXT,
                ) {
                    Text(stringResource(R.string.automation_cancel_button))
                }
            },
        )
    }

    pendingDeleteRule?.let { target ->
        ThemedAlertDialog(
            onDismissRequest = { pendingDeleteRule = null },
            title = { Text(stringResource(R.string.automation_delete_rule_title)) },
            text = {
                Text(stringResource(R.string.automation_delete_rule_body, target.name))
            },
            confirmButton = {
                ThemedButton(
                    onClick = {
                        onDeleteRule(target.id)
                        pendingDeleteRule = null
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = cs.errorContainer,
                        contentColor = cs.onErrorContainer,
                    ),
                    modifier = Modifier.testTag("automation_confirm_delete_rule"),
                ) {
                    Text(stringResource(R.string.automation_delete_button))
                }
            },
            dismissButton = {
                ThemedButton(
                    onClick = { pendingDeleteRule = null },
                    variant = ThemedButtonVariant.TEXT,
                ) {
                    Text(stringResource(R.string.automation_cancel_button))
                }
            },
        )
    }
}

@Composable
private fun AutomationRuleCard(
    rule: AutomationRule,
    routine: QuickRoutine?,
    availableContactSets: List<ContactSet>,
    enabled: Boolean,
    onToggle: (Boolean) -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val context = LocalContext.current
    val triggerText = formatTriggerDescription(rule, availableContactSets)
    val stepsSummary = routine?.let { LocalizedQuickRoutines.localizedStepsSummary(context, it) }
        ?: stringResource(R.string.automation_rule_missing_routine)

    ThemedCard(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("automation_rule_card_${rule.id}"),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = rule.name,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = cs.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                ThemedSwitch(
                    checked = rule.enabled,
                    onCheckedChange = onToggle,
                    enabled = enabled,
                    modifier = Modifier
                        .testTag("automation_rule_toggle_${rule.id}")
                        .semantics { contentDescription = rule.name },
                )
            }
            Text(
                text = triggerText,
                style = MaterialTheme.typography.bodyMedium,
                color = cs.onSurfaceVariant,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = stepsSummary,
                style = MaterialTheme.typography.bodySmall,
                color = cs.secondary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            ThemedFlowActionRow(
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing, Alignment.End),
                verticalSpacing = LocalLinkpointLook.current.densityTokens.compactSpacing,
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                ThemedButton(
                    onClick = onEdit,
                    variant = ThemedButtonVariant.TEXT,
                    contentPadding = PaddingValues(horizontal = LocalLinkpointDensity.current.listSpacing, vertical = 4.dp),
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("automation_rule_edit_${rule.id}"),
                ) {
                    Icon(LinkpointIcons.Action.Edit, contentDescription = null, modifier = Modifier.size(16.dp))
                    Text(stringResource(R.string.automation_edit_button))
                }
                ThemedButton(
                    onClick = onDelete,
                    variant = ThemedButtonVariant.TEXT,
                    contentPadding = PaddingValues(horizontal = LocalLinkpointDensity.current.listSpacing, vertical = 4.dp),
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("automation_rule_delete_${rule.id}"),
                ) {
                    Icon(LinkpointIcons.Action.Trash, contentDescription = null, modifier = Modifier.size(16.dp))
                    Text(stringResource(R.string.automation_delete_button))
                }
            }
        }
    }
}

@Composable
private fun RoutineManageCard(
    routine: QuickRoutine,
    isRunning: Boolean,
    canRun: Boolean,
    canMoveUp: Boolean,
    canMoveDown: Boolean,
    nfcAvailable: Boolean,
    onRun: () -> Unit,
    onWriteNfcTag: (() -> Unit)?,
    onPinShortcut: (() -> Unit)?,
    onEdit: () -> Unit,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
    onDelete: (() -> Unit)?,
) {
    val cs = MaterialTheme.colorScheme
    val context = LocalContext.current
    val stepCountLabel = if (isRunning) {
        pluralStringResource(R.plurals.quick_routines_step_count_running, routine.steps.size, routine.steps.size)
    } else {
        pluralStringResource(R.plurals.quick_routines_step_count, routine.steps.size, routine.steps.size)
    }

    ThemedCard(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("automation_routine_card_${routine.id}"),
    ) {
        val density = LocalLinkpointLook.current.densityTokens
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(density.listSpacing),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
            ) {
                Icon(
                    imageVector = routine.icon.toMaterialIcon(),
                    contentDescription = null,
                    tint = if (isRunning) cs.primary else cs.onSurfaceVariant,
                    modifier = Modifier.size(22.dp),
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = routine.localizedName(),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = "$stepCountLabel · ${LocalizedQuickRoutines.localizedStepsSummary(context, routine)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                ThemedButton(
                    onClick = onRun,
                    enabled = canRun,
                    variant = ThemedButtonVariant.TONAL,
                    contentPadding = PaddingValues(horizontal = LocalLinkpointDensity.current.screenPadding, vertical = 6.dp),
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("automation_routine_run_${routine.id}"),
                ) {
                    Icon(LinkpointIcons.Media.Play, contentDescription = null, modifier = Modifier.size(16.dp))
                    Text(stringResource(R.string.automation_run_button))
                }
            }

            ThemedFlowActionRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalSpacing = 4.dp,
            ) {
                if (nfcAvailable && onWriteNfcTag != null) {
                    ThemedButton(
                        onClick = onWriteNfcTag,
                        variant = ThemedButtonVariant.TEXT,
                        contentPadding = PaddingValues(horizontal = LocalLinkpointDensity.current.listSpacing, vertical = 4.dp),
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("automation_routine_nfc_${routine.id}"),
                    ) {
                        Icon(Icons.Filled.Nfc, contentDescription = null, modifier = Modifier.size(16.dp))
                        Text(stringResource(R.string.automation_nfc_write_button))
                    }
                }
                if (onPinShortcut != null) {
                    ThemedButton(
                        onClick = onPinShortcut,
                        variant = ThemedButtonVariant.TEXT,
                        contentPadding = PaddingValues(horizontal = LocalLinkpointDensity.current.listSpacing, vertical = 4.dp),
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("automation_routine_pin_${routine.id}"),
                    ) {
                        Icon(LinkpointIcons.Action.Pin, contentDescription = null, modifier = Modifier.size(16.dp))
                        Text(stringResource(R.string.automation_pin_shortcut_button))
                    }
                }
                if (!routine.isBuiltIn) {
                    ThemedIconButton(
                        onClick = onMoveUp,
                        enabled = canMoveUp,
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .testTag("automation_routine_up_${routine.id}"),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.ArrowUpward,
                            contentDescription = stringResource(R.string.automation_move_up_cd),
                        )
                    }
                    ThemedIconButton(
                        onClick = onMoveDown,
                        enabled = canMoveDown,
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .testTag("automation_routine_down_${routine.id}"),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.ArrowDownward,
                            contentDescription = stringResource(R.string.automation_move_down_cd),
                        )
                    }
                }
                ThemedButton(
                    onClick = onEdit,
                    variant = ThemedButtonVariant.TEXT,
                    contentPadding = PaddingValues(horizontal = LocalLinkpointDensity.current.listSpacing, vertical = 4.dp),
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("automation_routine_edit_${routine.id}"),
                ) {
                    Text(
                        stringResource(
                            if (routine.isBuiltIn) {
                                R.string.automation_duplicate_button
                            } else {
                                R.string.automation_edit_button
                            },
                        ),
                    )
                }
                if (onDelete != null) {
                    ThemedButton(
                        onClick = onDelete,
                        variant = ThemedButtonVariant.TEXT,
                        contentPadding = PaddingValues(horizontal = LocalLinkpointDensity.current.listSpacing, vertical = 4.dp),
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("automation_routine_delete_${routine.id}"),
                    ) {
                        Text(stringResource(R.string.automation_delete_button))
                    }
                }
            }
        }
    }
}

@Composable
private fun RoutineIconPicker(
    selectedIcon: QuickRoutineIcon,
    onIconSelected: (QuickRoutineIcon) -> Unit,
) {
    ThemedSectionTitle(stringResource(R.string.automation_icon_section_title))
    ThemedFlowActionRow {
        for (icon in QuickRoutineIcon.entries) {
            ThemedChip(
                selected = selectedIcon == icon,
                onClick = { onIconSelected(icon) },
                leadingIcon = {
                    Icon(
                        imageVector = icon.toMaterialIcon(),
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                },
                label = { Text(iconLabel(icon)) },
                modifier = Modifier.defaultMinSize(minHeight = 48.dp),
            )
        }
    }
}

@Composable
private fun RoutineStepKindPicker(
    builderKinds: List<AutomationStepKind>,
    selectedStepKind: AutomationStepKind,
    editingStepIndex: Int?,
    onKindSelected: (AutomationStepKind) -> Unit,
) {
    ThemedSectionTitle(
        editingStepIndex?.let { idx ->
            stringResource(R.string.automation_edit_step_section_title, idx + 1)
        } ?: stringResource(R.string.automation_add_step_section_title),
    )
    ThemedFlowActionRow(
        horizontalSpacing = 6.dp,
    ) {
        for (kind in builderKinds) {
            ThemedChip(
                selected = selectedStepKind == kind,
                onClick = { onKindSelected(kind) },
                label = { Text(stepKindLabel(kind)) },
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("routine_step_kind_${kind.name.lowercase()}"),
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RoutineBuilderSheet(
    initialRoutine: QuickRoutine?,
    availableAoSetNames: List<String>,
    availableOutfits: List<RoutineOutfitOption>,
    availableLandmarks: List<RoutineLandmarkOption>,
    availableHudMacros: List<HudTapMacro> = emptyList(),
    onDismiss: () -> Unit,
    onSave: (QuickRoutine) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    var name by remember(initialRoutine) { mutableStateOf(initialRoutine?.name.orEmpty()) }
    var selectedIcon by remember(initialRoutine) {
        mutableStateOf(initialRoutine?.icon ?: QuickRoutineIcon.AUTO_AWESOME)
    }
    var steps by remember(initialRoutine) {
        mutableStateOf(initialRoutine?.steps ?: emptyList())
    }
    var selectedStepKind by remember { mutableStateOf(AutomationStepKind.OUTFIT) }
    var textParam by remember { mutableStateOf("") }
    var selectedOutfitFolderUuid by remember { mutableStateOf<String?>(null) }
    var selectedHudMacroId by remember { mutableStateOf<String?>(null) }
    var isHomeTeleportSelected by remember { mutableStateOf(false) }
    var presetParam by remember { mutableStateOf("online") }
    var drawDistanceParam by remember { mutableIntStateOf(96) }
    var editingStepIndex by remember(initialRoutine) { mutableStateOf<Int?>(null) }

    val builderKinds = remember {
        listOf(
            AutomationStepKind.OUTFIT,
            AutomationStepKind.AO_SET,
            AutomationStepKind.EEP_ENVIRONMENT,
            AutomationStepKind.LANDMARK,
            AutomationStepKind.PRESENCE,
            AutomationStepKind.CAMERA,
            AutomationStepKind.WEATHER,
            AutomationStepKind.GRAPHICS,
            AutomationStepKind.HUD_TAP,
            AutomationStepKind.STOP_MOVEMENT,
        )
    }

    fun resetComposerInputs(kind: AutomationStepKind = selectedStepKind) {
        textParam = ""
        selectedOutfitFolderUuid = null
        selectedHudMacroId = null
        isHomeTeleportSelected = false
        presetParam = when (kind) {
            AutomationStepKind.PRESENCE -> "online"
            AutomationStepKind.CAMERA -> "front"
            AutomationStepKind.WEATHER -> "clear"
            AutomationStepKind.GRAPHICS -> "medium"
            AutomationStepKind.EEP_ENVIRONMENT -> "Midday"
            else -> ""
        }
        drawDistanceParam = 96
    }

    fun loadStepIntoComposer(index: Int, step: QuickRoutineStep) {
        editingStepIndex = index
        selectedOutfitFolderUuid = null
        selectedHudMacroId = null
        isHomeTeleportSelected = false
        textParam = ""
        drawDistanceParam = 96
        if (AutomationStepBuilders.isTeleportHomeStep(step)) {
            selectedStepKind = AutomationStepKind.LANDMARK
            isHomeTeleportSelected = true
            return
        }
        val kind = AutomationStepKind.fromToolName(step.toolName)
        when (kind) {
            AutomationStepKind.OUTFIT -> {
                selectedStepKind = AutomationStepKind.OUTFIT
                val folderUuid = step.stringArg("folderUuid").takeIf { it.isNotBlank() }
                val query = step.stringArg("query").ifBlank {
                    folderUuid?.let { id -> availableOutfits.firstOrNull { it.folderUuid == id }?.name }.orEmpty()
                }
                textParam = query
                selectedOutfitFolderUuid = folderUuid
            }

            AutomationStepKind.AO_SET -> {
                selectedStepKind = AutomationStepKind.AO_SET
                textParam = step.stringArg("setName").ifBlank { step.stringArg("setId") }
            }

            AutomationStepKind.EEP_ENVIRONMENT -> {
                selectedStepKind = AutomationStepKind.EEP_ENVIRONMENT
                val mode = step.stringArg("mode")
                presetParam = if (mode.equals("shared", ignoreCase = true) || mode.equals("region", ignoreCase = true)) {
                    "Region"
                } else {
                    step.stringArg("preset").ifBlank { "Midday" }
                }
            }

            AutomationStepKind.LANDMARK -> {
                selectedStepKind = AutomationStepKind.LANDMARK
                textParam = step.stringArg("destination")
            }

            AutomationStepKind.PRESENCE -> {
                selectedStepKind = AutomationStepKind.PRESENCE
                presetParam = step.stringArg("presence").lowercase().ifBlank { "online" }
            }

            AutomationStepKind.CAMERA -> {
                selectedStepKind = AutomationStepKind.CAMERA
                presetParam = step.stringArg("preset").lowercase().ifBlank { "behind" }
            }

            AutomationStepKind.WEATHER -> {
                selectedStepKind = AutomationStepKind.WEATHER
                presetParam = step.stringArg("preset").lowercase().ifBlank { "clear" }
            }

            AutomationStepKind.GRAPHICS -> {
                selectedStepKind = AutomationStepKind.GRAPHICS
                presetParam = step.stringArg("graphicsPreset").lowercase().ifBlank { "medium" }
                drawDistanceParam = step.intArg("drawDistanceMeters") ?: 96
            }

            AutomationStepKind.STOP_MOVEMENT -> {
                selectedStepKind = AutomationStepKind.STOP_MOVEMENT
            }

            AutomationStepKind.HUD_TAP -> {
                selectedStepKind = AutomationStepKind.HUD_TAP
                val macroId = step.stringArg("macroId").takeIf { it.isNotBlank() }
                val macroName = step.stringArg("macroName").ifBlank {
                    macroId?.let { id -> availableHudMacros.firstOrNull { it.id == id }?.label }.orEmpty()
                }
                selectedHudMacroId = macroId
                textParam = macroName
            }

            else -> {
                selectedStepKind = AutomationStepKind.OUTFIT
                resetComposerInputs(AutomationStepKind.OUTFIT)
            }
        }
    }

    val canCommitStep = when (selectedStepKind) {
        AutomationStepKind.OUTFIT -> textParam.isNotBlank() || !selectedOutfitFolderUuid.isNullOrBlank()
        AutomationStepKind.AO_SET -> textParam.isNotBlank()
        AutomationStepKind.LANDMARK -> isHomeTeleportSelected || textParam.isNotBlank()
        AutomationStepKind.HUD_TAP -> textParam.isNotBlank() || !selectedHudMacroId.isNullOrBlank()
        else -> true
    }

    val stepValidationHint: String? = if (canCommitStep) {
        null
    } else {
        when (selectedStepKind) {
            AutomationStepKind.OUTFIT -> stringResource(R.string.automation_hint_pick_or_enter_outfit)
            AutomationStepKind.AO_SET -> stringResource(R.string.automation_hint_pick_or_enter_ao_set)
            AutomationStepKind.LANDMARK -> stringResource(R.string.automation_hint_pick_or_enter_landmark)
            AutomationStepKind.HUD_TAP -> stringResource(R.string.automation_hint_pick_or_enter_hud_macro)
            else -> null
        }
    }

    val canSaveRoutine = name.isNotBlank() && steps.isNotEmpty()
    val routineSaveHint: String? = when {
        canSaveRoutine -> null
        name.isBlank() && steps.isEmpty() -> stringResource(R.string.automation_save_hint_routine_name_and_steps)
        name.isBlank() -> stringResource(R.string.automation_save_hint_routine_name)
        else -> stringResource(R.string.automation_save_hint_routine_steps)
    }

    ThemedBottomSheet(
        onDismissRequest = onDismiss,
        title = stringResource(
            if (initialRoutine == null) {
                R.string.automation_builder_new_title
            } else {
                R.string.automation_builder_edit_title
            },
        ),
        scrollableBody = true,
        modifier = Modifier.testTag("routine_builder_sheet"),
        archetype = AdaptiveSheetArchetype.CREATIVE_STUDIO,
    ) {
        val adaptiveSpec = LocalAdaptiveSheetSpec.current
        Column(
            modifier = Modifier
                .routinesStudioFormWidth(adaptiveSpec.maxWidth, adaptiveSpec.twoColumn)
                .padding(bottom = LocalLinkpointDensity.current.sectionSpacing),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            ThemedTextField(
                value = name,
                onValueChange = { name = it.take(64) },
                label = { Text(stringResource(R.string.automation_routine_name_label)) },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("routine_builder_name_input"),
            )

            RoutineIconPicker(
                selectedIcon = selectedIcon,
                onIconSelected = { selectedIcon = it },
            )

            RoutineStepKindPicker(
                builderKinds = builderKinds,
                selectedStepKind = selectedStepKind,
                editingStepIndex = editingStepIndex,
                onKindSelected = { kind ->
                    selectedStepKind = kind
                    resetComposerInputs(kind)
                },
            )

            // Parameter inputs for selected step kind
            when (selectedStepKind) {
                AutomationStepKind.OUTFIT -> {
                    if (availableOutfits.isNotEmpty()) {
                        ThemedFlowActionRow(
                            horizontalSpacing = 6.dp,
                        ) {
                            for (outfit in availableOutfits) {
                                val isSelected = if (selectedOutfitFolderUuid != null && outfit.folderUuid != null) {
                                    selectedOutfitFolderUuid == outfit.folderUuid
                                } else {
                                    textParam.equals(outfit.name, ignoreCase = true)
                                }
                                ThemedChip(
                                    selected = isSelected,
                                    onClick = {
                                        textParam = outfit.name
                                        selectedOutfitFolderUuid = outfit.folderUuid
                                    },
                                    label = { Text(outfit.name) },
                                    modifier = Modifier
                                        .defaultMinSize(minHeight = 48.dp)
                                        .testTag("routine_outfit_pick_${outfit.folderUuid ?: outfit.name}"),
                                )
                            }
                        }
                    }
                    ThemedTextField(
                        value = textParam,
                        onValueChange = { next ->
                            val clean = next.take(96)
                            textParam = clean
                            selectedOutfitFolderUuid = availableOutfits
                                .firstOrNull { it.name.equals(clean.trim(), ignoreCase = true) }
                                ?.folderUuid
                        },
                        label = { Text(stringResource(R.string.automation_param_outfit_label)) },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("routine_step_param_input"),
                    )
                }

                AutomationStepKind.AO_SET -> {
                    if (availableAoSetNames.isNotEmpty()) {
                        ThemedFlowActionRow(
                            horizontalSpacing = 6.dp,
                        ) {
                            for (setName in availableAoSetNames) {
                                ThemedChip(
                                    selected = textParam.equals(setName, ignoreCase = true),
                                    onClick = { textParam = setName },
                                    label = { Text(setName) },
                                    modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                                )
                            }
                        }
                    }
                    ThemedTextField(
                        value = textParam,
                        onValueChange = { textParam = it.take(64) },
                        label = { Text(stringResource(R.string.automation_param_ao_set_label)) },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("routine_step_param_input"),
                    )
                }

                AutomationStepKind.EEP_ENVIRONMENT -> {
                    RoutineEepPresetSelector(
                        selectedPreset = presetParam,
                        onSelectPreset = { presetParam = it },
                    )
                }

                AutomationStepKind.LANDMARK -> {
                    ThemedFlowActionRow(
                        horizontalSpacing = 6.dp,
                    ) {
                        ThemedChip(
                            selected = isHomeTeleportSelected,
                            onClick = {
                                isHomeTeleportSelected = true
                                textParam = ""
                            },
                            leadingIcon = {
                                Icon(
                                    imageVector = LinkpointIcons.Nav.Home,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp),
                                )
                            },
                            label = { Text(stringResource(R.string.automation_landmark_home_chip)) },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("routine_landmark_pick_home"),
                        )
                        availableLandmarks.forEachIndexed { idx, landmark ->
                            ThemedChip(
                                selected = !isHomeTeleportSelected &&
                                    textParam.equals(landmark.destination, ignoreCase = true),
                                onClick = {
                                    isHomeTeleportSelected = false
                                    textParam = landmark.destination
                                },
                                label = { Text(landmark.label) },
                                modifier = Modifier
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("routine_landmark_pick_$idx"),
                            )
                        }
                    }
                    ThemedTextField(
                        value = textParam,
                        onValueChange = { next ->
                            textParam = next.take(160)
                            if (next.isNotEmpty()) {
                                isHomeTeleportSelected = false
                            }
                        },
                        label = { Text(stringResource(R.string.automation_param_landmark_label)) },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("routine_step_param_input"),
                    )
                }

                AutomationStepKind.PRESENCE -> {
                    ThemedFlowActionRow(
                        horizontalSpacing = 6.dp,
                    ) {
                        for (opt in listOf("online", "away", "busy")) {
                            ThemedChip(
                                selected = presetParam == opt,
                                onClick = { presetParam = opt },
                                label = {
                                    val status = routinePresenceStatusOrNull(opt)
                                    Text(status?.localizedShortLabel() ?: stringResource(routinePresenceLabelRes(opt)))
                                },
                                modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                            )
                        }
                    }
                }

                AutomationStepKind.CAMERA -> {
                    ThemedFlowActionRow(
                        horizontalSpacing = 6.dp,
                    ) {
                        for (opt in listOf("behind", "shoulder", "front", "overhead", "reset")) {
                            ThemedChip(
                                selected = presetParam == opt,
                                onClick = { presetParam = opt },
                                label = { Text(stringResource(routineCameraPresetLabelRes(opt))) },
                                modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                            )
                        }
                    }
                }

                AutomationStepKind.WEATHER -> {
                    ThemedFlowActionRow(
                        horizontalSpacing = 6.dp,
                    ) {
                        for (opt in listOf("clear", "light_rain", "thunderstorm", "gentle_snow", "misty_fog", "northern_lights")) {
                            ThemedChip(
                                selected = presetParam == opt,
                                onClick = { presetParam = opt },
                                label = { Text(stringResource(routineWeatherPresetLabelRes(opt))) },
                                modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                            )
                        }
                    }
                }

                AutomationStepKind.GRAPHICS -> {
                    ThemedFlowActionRow(
                        horizontalSpacing = 6.dp,
                    ) {
                        for (opt in listOf("low", "medium", "high", "ultra")) {
                            ThemedChip(
                                selected = presetParam == opt,
                                onClick = { presetParam = opt },
                                label = { Text(stringResource(routineGraphicsPresetLabelRes(opt))) },
                                modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                            )
                        }
                    }
                    ThemedFlowActionRow(
                        horizontalSpacing = 6.dp,
                    ) {
                        for (dist in listOf(64, 96, 128, 256)) {
                            ThemedChip(
                                selected = drawDistanceParam == dist,
                                onClick = { drawDistanceParam = dist },
                                label = { Text("$dist m") },
                                modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                            )
                        }
                    }
                }

                AutomationStepKind.HUD_TAP -> {
                    if (availableHudMacros.isNotEmpty()) {
                        ThemedFlowActionRow(
                            horizontalSpacing = 6.dp,
                        ) {
                            for (macro in availableHudMacros) {
                                val isSelected = if (selectedHudMacroId != null) {
                                    selectedHudMacroId == macro.id
                                } else {
                                    textParam.equals(macro.label, ignoreCase = true)
                                }
                                ThemedChip(
                                    selected = isSelected,
                                    onClick = {
                                        textParam = macro.label
                                        selectedHudMacroId = macro.id
                                    },
                                    label = { Text(macro.label) },
                                    modifier = Modifier
                                        .defaultMinSize(minHeight = 48.dp)
                                        .testTag("routine_hud_macro_pick_${macro.id}"),
                                )
                            }
                        }
                    }
                    ThemedTextField(
                        value = textParam,
                        onValueChange = { next ->
                            val clean = next.take(64)
                            textParam = clean
                            selectedHudMacroId = availableHudMacros
                                .firstOrNull { it.label.equals(clean.trim(), ignoreCase = true) }
                                ?.id
                        },
                        label = { Text(stringResource(R.string.automation_param_hud_macro_label)) },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("routine_step_param_input"),
                    )
                }

                AutomationStepKind.STOP_MOVEMENT,
                AutomationStepKind.AVATAR_POSE,
                AutomationStepKind.CINEMATIC_LOOK,
                -> Unit
            }

            if (stepValidationHint != null) {
                Text(
                    text = stepValidationHint,
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.onSurfaceVariant,
                    modifier = Modifier
                        .fillMaxWidth()
                        .linkpointPoliteStatus()
                        .testTag("routine_step_validation_hint"),
                )
            }

            val commitStep: () -> Unit = {
                val builtStep: QuickRoutineStep? = when (selectedStepKind) {
                    AutomationStepKind.OUTFIT -> {
                        val query = textParam.trim()
                        val folderUuid = selectedOutfitFolderUuid?.trim()?.takeIf { it.isNotEmpty() }
                        if (query.isEmpty() && folderUuid == null) {
                            null
                        } else {
                            AutomationStepBuilders.outfitStep(
                                outfitQuery = query,
                                folderUuid = folderUuid,
                            )
                        }
                    }

                    AutomationStepKind.AO_SET -> {
                        val setName = textParam.trim()
                        if (setName.isEmpty()) null else AutomationStepBuilders.aoSetStep(setName)
                    }

                    AutomationStepKind.EEP_ENVIRONMENT -> {
                        val mode = if (presetParam.equals("Region", ignoreCase = true)) "shared" else "preset"
                        AutomationStepBuilders.eepEnvironmentStep(mode = mode, preset = presetParam)
                    }

                    AutomationStepKind.LANDMARK -> {
                        when {
                            isHomeTeleportSelected -> AutomationStepBuilders.teleportHomeStep()
                            textParam.isNotBlank() -> AutomationStepBuilders.landmarkStep(textParam.trim())
                            else -> null
                        }
                    }

                    AutomationStepKind.PRESENCE -> AutomationStepBuilders.presenceStep(presetParam)

                    AutomationStepKind.CAMERA -> AutomationStepBuilders.cameraStep(presetParam)

                    AutomationStepKind.WEATHER -> AutomationStepBuilders.weatherStep(presetParam)

                    AutomationStepKind.GRAPHICS -> AutomationStepBuilders.graphicsStep(
                        graphicsPreset = presetParam,
                        drawDistanceMeters = drawDistanceParam,
                    )

                    AutomationStepKind.STOP_MOVEMENT -> AutomationStepBuilders.stopMovementStep()

                    AutomationStepKind.HUD_TAP -> {
                        val macroName = textParam.trim()
                        val macroId = selectedHudMacroId?.trim()?.takeIf { it.isNotEmpty() }
                        if (macroName.isEmpty() && macroId == null) {
                            null
                        } else {
                            AutomationStepBuilders.hudTapStep(
                                macroName = macroName,
                                macroId = macroId,
                            )
                        }
                    }

                    AutomationStepKind.AVATAR_POSE -> AutomationStepBuilders.stopMovementStep()

                    AutomationStepKind.CINEMATIC_LOOK -> AutomationStepBuilders.stopMovementStep()
                }
                if (builtStep != null) {
                    val editIdx = editingStepIndex
                    steps = if (editIdx != null && editIdx in steps.indices) {
                        steps.toMutableList().also { it[editIdx] = builtStep }
                    } else {
                        steps + builtStep
                    }
                    editingStepIndex = null
                    resetComposerInputs(selectedStepKind)
                }
            }

            if (editingStepIndex != null) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                ) {
                    ThemedButton(
                        onClick = {
                            editingStepIndex = null
                            resetComposerInputs(selectedStepKind)
                        },
                        variant = ThemedButtonVariant.OUTLINED,
                        modifier = Modifier
                            .weight(1f)
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("routine_builder_cancel_edit_button"),
                    ) {
                        Text(stringResource(R.string.automation_cancel_edit_button))
                    }
                    ThemedButton(
                        onClick = commitStep,
                        enabled = canCommitStep,
                        variant = ThemedButtonVariant.TONAL,
                        modifier = Modifier
                            .weight(1f)
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("routine_builder_update_step_button"),
                    ) {
                        Icon(LinkpointIcons.Status.Confirm, contentDescription = null, modifier = Modifier.size(18.dp))
                        Text(stringResource(R.string.automation_update_step_button))
                    }
                }
            } else {
                ThemedButton(
                    onClick = commitStep,
                    enabled = canCommitStep,
                    variant = ThemedButtonVariant.TONAL,
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("routine_builder_add_step_button"),
                ) {
                    Icon(LinkpointIcons.Action.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                    Text(stringResource(R.string.automation_add_step_button))
                }
            }

            // Current steps list with edit, reorder, and delete
            if (steps.isNotEmpty()) {
                ThemedSectionTitle(stringResource(R.string.automation_steps_list_title))
                steps.forEachIndexed { idx, step ->
                    val isEditingThis = editingStepIndex == idx
                    ThemedCard(
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("routine_step_card_$idx"),
                    ) {
                        AdaptiveContentActionRow(
                            horizontalSpacing = LocalLinkpointLook.current.densityTokens.microSpacing,
                            content = {
                                Text(
                                    text = "${idx + 1}. ${step.localizedLabel(initialRoutine?.id, idx)}",
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = if (isEditingThis) FontWeight.SemiBold else FontWeight.Normal,
                                    color = if (isEditingThis) cs.primary else cs.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            },
                            actions = {
                                ThemedIconButton(
                                    onClick = { loadStepIntoComposer(idx, step) },
                                    modifier = Modifier
                                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                        .testTag("routine_step_edit_$idx"),
                                ) {
                                    Icon(
                                        LinkpointIcons.Action.Edit,
                                        contentDescription = stringResource(R.string.automation_edit_step_cd),
                                    )
                                }
                                ThemedIconButton(
                                    onClick = {
                                        if (idx > 0) {
                                            val mutable = steps.toMutableList()
                                            val moved = mutable.removeAt(idx)
                                            mutable.add(idx - 1, moved)
                                            steps = mutable
                                            editingStepIndex = when (editingStepIndex) {
                                                idx -> idx - 1
                                                idx - 1 -> idx
                                                else -> editingStepIndex
                                            }
                                        }
                                    },
                                    enabled = idx > 0,
                                    modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp),
                                ) {
                                    Icon(
                                        Icons.Filled.ArrowUpward,
                                        contentDescription = stringResource(R.string.automation_move_up_cd),
                                    )
                                }
                                ThemedIconButton(
                                    onClick = {
                                        if (idx < steps.lastIndex) {
                                            val mutable = steps.toMutableList()
                                            val moved = mutable.removeAt(idx)
                                            mutable.add(idx + 1, moved)
                                            steps = mutable
                                            editingStepIndex = when (editingStepIndex) {
                                                idx -> idx + 1
                                                idx + 1 -> idx
                                                else -> editingStepIndex
                                            }
                                        }
                                    },
                                    enabled = idx < steps.lastIndex,
                                    modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp),
                                ) {
                                    Icon(
                                        Icons.Filled.ArrowDownward,
                                        contentDescription = stringResource(R.string.automation_move_down_cd),
                                    )
                                }
                                ThemedIconButton(
                                    onClick = {
                                        steps = steps.filterIndexed { i, _ -> i != idx }
                                        val currentEdit = editingStepIndex
                                        if (currentEdit == idx) {
                                            editingStepIndex = null
                                            resetComposerInputs(selectedStepKind)
                                        } else if (currentEdit != null && currentEdit > idx) {
                                            editingStepIndex = currentEdit - 1
                                        }
                                    },
                                    modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp),
                                ) {
                                    Icon(
                                        LinkpointIcons.Action.Trash,
                                        contentDescription = stringResource(R.string.automation_delete_button),
                                        tint = cs.error,
                                    )
                                }
                            },
                        )
                    }
                }
            }

            Spacer(Modifier.height(4.dp))
            val defaultRoutineName = stringResource(R.string.automation_custom_routine_default_name)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            ) {
                ThemedButton(
                    onClick = onDismiss,
                    variant = ThemedButtonVariant.OUTLINED,
                    modifier = Modifier
                        .weight(1f)
                        .defaultMinSize(minHeight = 48.dp),
                ) {
                    Text(stringResource(R.string.automation_cancel_button))
                }
                ThemedButton(
                    onClick = {
                        val routineId = initialRoutine?.id?.takeIf { !initialRoutine.isBuiltIn }
                            ?: "custom_${UUID.randomUUID().toString().take(8)}"
                        onSave(
                            QuickRoutine(
                                id = routineId,
                                name = name.trim().ifBlank { defaultRoutineName },
                                summary = AutomationStepBuilders.summarizeSteps(steps),
                                icon = selectedIcon,
                                steps = steps,
                                isBuiltIn = false,
                            ),
                        )
                    },
                    enabled = canSaveRoutine,
                    modifier = Modifier
                        .weight(1f)
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("routine_builder_save_button"),
                ) {
                    Text(stringResource(R.string.automation_save_button))
                }
            }
            if (routineSaveHint != null) {
                Text(
                    text = routineSaveHint,
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.onSurfaceVariant,
                    modifier = Modifier
                        .fillMaxWidth()
                        .linkpointPoliteStatus()
                        .testTag("routine_builder_save_hint"),
                )
            }
        }
    }
}

@Composable
private fun RoutineEepPresetSelector(
    selectedPreset: String,
    onSelectPreset: (String) -> Unit,
) {
    val eepOptions = listOf("Region", "Sunrise", "Midday", "Sunset", "Midnight")
    ThemedFlowActionRow(
        horizontalSpacing = 6.dp,
    ) {
        for (opt in eepOptions) {
            ThemedChip(
                selected = selectedPreset.equals(opt, ignoreCase = true),
                onClick = { onSelectPreset(opt) },
                label = { Text(stringResource(skyPresetLabelRes(opt))) },
                modifier = Modifier.defaultMinSize(minHeight = 48.dp),
            )
        }
    }
}

private val DEBOUNCE_PRESET_SECONDS = listOf(0L, 3L, 5L, 15L, 30L)
private val COOLDOWN_PRESET_SECONDS = listOf(15L, 60L, 300L)
private const val MIN_DEBOUNCE_SEC = (AutomationTriggerType.MIN_DEBOUNCE_MS / 1_000L).toInt()
private const val MAX_DEBOUNCE_SEC = (AutomationTriggerType.MAX_DEBOUNCE_MS / 1_000L).toInt()
private const val MIN_COOLDOWN_SEC = (AutomationTriggerType.MIN_COOLDOWN_MS / 1_000L).toInt()
private const val MAX_COOLDOWN_SEC = (AutomationTriggerType.MAX_COOLDOWN_MS / 1_000L).toInt()

private data class AutomationRuleEditorDefaults(
    val name: String,
    val triggerType: AutomationTriggerType,
    val matchValue: String,
    val selectedRoutineId: String,
    val debounceMs: Long,
    val cooldownMs: Long,
    val enabled: Boolean,
    val conditions: List<AutomationCondition>,
    val conditionMatchMode: AutomationConditionMatchMode,
)

private val CROWD_HIGH_PRESETS = listOf(10, 20, 35)
private val CROWD_LOW_PRESETS = listOf(3, 5, 10)
private val GUARD_COMPOSER_TYPES = listOf(
    AutomationConditionType.LOCAL_SCHEDULE,
    AutomationConditionType.REGION_MATURITY,
    AutomationConditionType.FRIEND_NEARBY,
    AutomationConditionType.FRIEND_ONLINE,
    AutomationConditionType.CROWD_AT_LEAST,
    AutomationConditionType.CROWD_AT_MOST,
    AutomationConditionType.BATTERY_SAVER_ACTIVE,
    AutomationConditionType.NETWORK_WIFI,
)

private fun defaultMatchValueForTrigger(type: AutomationTriggerType): String = when (type) {
    AutomationTriggerType.CROWD_COUNT_HIGH -> AutomationCrowdThreshold.DEFAULT_HIGH_THRESHOLD.toString()
    AutomationTriggerType.CROWD_COUNT_LOW -> AutomationCrowdThreshold.DEFAULT_LOW_THRESHOLD.toString()
    AutomationTriggerType.REGION_MATURITY_ENTER -> RegionRatingKind.MODERATE.name
    AutomationTriggerType.SCHEDULE_WINDOW_START -> AutomationScheduleWindow.DEFAULT_ENCODED
    else -> ""
}

private fun defaultMatchValueForCondition(type: AutomationConditionType): String = when (type) {
    AutomationConditionType.LOCAL_SCHEDULE -> AutomationScheduleWindow.DEFAULT_ENCODED
    AutomationConditionType.REGION_MATURITY -> "${RegionRatingKind.MODERATE.name},${RegionRatingKind.ADULT.name}"
    AutomationConditionType.CROWD_AT_LEAST -> AutomationCrowdThreshold.DEFAULT_HIGH_THRESHOLD.toString()
    AutomationConditionType.CROWD_AT_MOST -> AutomationCrowdThreshold.DEFAULT_LOW_THRESHOLD.toString()
    else -> ""
}

private fun resolveAutomationRuleEditorDefaults(
    initialRule: AutomationRule?,
    allRoutines: List<QuickRoutine>,
): AutomationRuleEditorDefaults {
    val triggerType = initialRule?.triggerType ?: AutomationTriggerType.REGION_ENTER
    return AutomationRuleEditorDefaults(
        name = initialRule?.name.orEmpty(),
        triggerType = triggerType,
        matchValue = initialRule?.matchValue ?: defaultMatchValueForTrigger(triggerType),
        selectedRoutineId = initialRule?.routineId ?: allRoutines.firstOrNull()?.id.orEmpty(),
        debounceMs = (initialRule?.debounceMs ?: triggerType.defaultDebounceMs).coerceIn(
            AutomationTriggerType.MIN_DEBOUNCE_MS,
            AutomationTriggerType.MAX_DEBOUNCE_MS,
        ),
        cooldownMs = (initialRule?.cooldownMs ?: AutomationTriggerType.DEFAULT_COOLDOWN_MS).coerceIn(
            AutomationTriggerType.MIN_COOLDOWN_MS,
            AutomationTriggerType.MAX_COOLDOWN_MS,
        ),
        enabled = initialRule?.enabled ?: true,
        conditions = initialRule?.conditions.orEmpty(),
        conditionMatchMode = initialRule?.conditionMatchMode ?: AutomationConditionMatchMode.ALL,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AutomationRuleEditorSheet(
    initialRule: AutomationRule?,
    allRoutines: List<QuickRoutine>,
    availableContactSets: List<ContactSet> = emptyList(),
    onDismiss: () -> Unit,
    onSave: (AutomationRule) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val defaults = resolveAutomationRuleEditorDefaults(initialRule, allRoutines)
    var name by remember(initialRule) { mutableStateOf(defaults.name) }
    var triggerType by remember(initialRule) { mutableStateOf(defaults.triggerType) }
    var selectedCategory by remember(initialRule) { mutableStateOf(defaults.triggerType.category) }
    var matchValue by remember(initialRule) { mutableStateOf(defaults.matchValue) }
    var triggerEditorRevision by remember(initialRule) { mutableIntStateOf(0) }
    var conditions by remember(initialRule) { mutableStateOf(defaults.conditions) }
    var conditionMatchMode by remember(initialRule) { mutableStateOf(defaults.conditionMatchMode) }
    var showGuardComposer by remember(initialRule) { mutableStateOf(false) }
    var draftGuardType by remember(initialRule) { mutableStateOf(AutomationConditionType.LOCAL_SCHEDULE) }
    var draftGuardMatchValue by remember(initialRule) {
        mutableStateOf(defaultMatchValueForCondition(AutomationConditionType.LOCAL_SCHEDULE))
    }
    var guardEditorRevision by remember(initialRule) { mutableIntStateOf(0) }
    var selectedRoutineId by remember(initialRule, allRoutines) { mutableStateOf(defaults.selectedRoutineId) }
    var debounceMs by remember(initialRule) { mutableLongStateOf(defaults.debounceMs) }
    var cooldownMs by remember(initialRule) { mutableLongStateOf(defaults.cooldownMs) }
    var showCustomDebounceInput by remember(initialRule) { mutableStateOf(false) }
    var customDebounceText by remember(initialRule) {
        mutableStateOf((debounceMs / 1_000L).toString())
    }
    var showCustomCooldownInput by remember(initialRule) { mutableStateOf(false) }
    var customCooldownText by remember(initialRule) {
        mutableStateOf((cooldownMs / 1_000L).toString())
    }
    var enabled by remember(initialRule) { mutableStateOf(defaults.enabled) }

    val debounceSec = (debounceMs / 1_000L).toInt()
    val isCustomDebounce = debounceSec.toLong() !in DEBOUNCE_PRESET_SECONDS
    val customDebounceParsed = customDebounceText.toIntOrNull()
    val customDebounceInvalid = showCustomDebounceInput &&
        (customDebounceParsed == null || customDebounceParsed !in MIN_DEBOUNCE_SEC..MAX_DEBOUNCE_SEC)

    val cooldownSec = (cooldownMs / 1_000L).toInt()
    val isCustomCooldown = cooldownSec.toLong() !in COOLDOWN_PRESET_SECONDS
    val customCooldownParsed = customCooldownText.toIntOrNull()
    val customCooldownInvalid = showCustomCooldownInput &&
        (customCooldownParsed == null || customCooldownParsed !in MIN_COOLDOWN_SEC..MAX_COOLDOWN_SEC)

    val scheduleTriggerInvalid = triggerType == AutomationTriggerType.SCHEDULE_WINDOW_START &&
        AutomationScheduleWindow.parse(matchValue) == null

    val selectedRoutine = allRoutines.firstOrNull { it.id == selectedRoutineId }
    val blockedByLoopGuard = selectedRoutine != null &&
        triggerType.blocksTeleportSteps &&
        AutomationStepBuilders.containsTeleportStep(selectedRoutine)

    val canSaveRule = name.isNotBlank() &&
        selectedRoutine != null &&
        !blockedByLoopGuard &&
        !customDebounceInvalid &&
        !customCooldownInvalid &&
        !scheduleTriggerInvalid

    val ruleSaveHint: String? = when {
        canSaveRule -> null
        name.isBlank() && selectedRoutine == null -> stringResource(R.string.automation_save_hint_rule_name_and_routine)
        name.isBlank() -> stringResource(R.string.automation_save_hint_rule_name)
        selectedRoutine == null -> stringResource(R.string.automation_save_hint_rule_routine)
        blockedByLoopGuard -> stringResource(R.string.automation_save_hint_rule_loop_guard)
        scheduleTriggerInvalid -> stringResource(R.string.automation_schedule_invalid_hint)
        else -> stringResource(R.string.automation_save_hint_rule_custom_timing)
    }

    val locCatLabel = stringResource(R.string.automation_trigger_cat_location)
    val socialCatLabel = stringResource(R.string.automation_trigger_cat_social)
    val deviceCatLabel = stringResource(R.string.automation_trigger_cat_device)
    val scheduleCatLabel = stringResource(R.string.automation_trigger_cat_schedule)
    val categoryEntries = remember(locCatLabel, socialCatLabel, deviceCatLabel, scheduleCatLabel) {
        listOf(
            SubViewEntry(id = AutomationTriggerCategory.LOCATION.name, label = locCatLabel),
            SubViewEntry(id = AutomationTriggerCategory.SOCIAL_CROWD.name, label = socialCatLabel),
            SubViewEntry(id = AutomationTriggerCategory.DEVICE.name, label = deviceCatLabel),
            SubViewEntry(id = AutomationTriggerCategory.SCHEDULE.name, label = scheduleCatLabel),
        )
    }

    ThemedBottomSheet(
        onDismissRequest = onDismiss,
        title = stringResource(
            if (initialRule == null) {
                R.string.automation_rule_editor_new_title
            } else {
                R.string.automation_rule_editor_edit_title
            },
        ),
        scrollableBody = true,
        modifier = Modifier.testTag("rule_editor_sheet"),
        archetype = AdaptiveSheetArchetype.CREATIVE_STUDIO,
    ) {
        val adaptiveSpec = LocalAdaptiveSheetSpec.current
        Column(
            modifier = Modifier
                .routinesStudioFormWidth(adaptiveSpec.maxWidth, adaptiveSpec.twoColumn)
                .padding(bottom = LocalLinkpointDensity.current.sectionSpacing),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            ThemedTextField(
                value = name,
                onValueChange = { name = it.take(64) },
                label = { Text(stringResource(R.string.automation_rule_name_label)) },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("rule_editor_name_input"),
            )

            ThemedSectionTitle(stringResource(R.string.automation_trigger_section_title))
            ThemedSegmentedSubViewBar(
                entries = categoryEntries,
                selectedId = selectedCategory.name,
                onSelect = { id ->
                    val nextCategory = AutomationTriggerCategory.entries.firstOrNull { it.name == id }
                        ?: AutomationTriggerCategory.LOCATION
                    selectedCategory = nextCategory
                    if (triggerType.category != nextCategory) {
                        val firstInCategory = AutomationTriggerType.entries.first { it.category == nextCategory }
                        triggerType = firstInCategory
                        matchValue = defaultMatchValueForTrigger(firstInCategory)
                        triggerEditorRevision += 1
                        debounceMs = firstInCategory.defaultDebounceMs
                        showCustomDebounceInput = false
                        customDebounceText = (firstInCategory.defaultDebounceMs / 1_000L).toString()
                    }
                },
                compact = true,
                scrollable = true,
                rowTestTag = "rule_trigger_category_bar",
                testTagProvider = { entry -> "rule_trigger_cat_${entry.id.lowercase()}" },
            )

            val categoryTriggers = remember(selectedCategory) {
                AutomationTriggerType.entries.filter { it.category == selectedCategory }
            }
            ThemedFlowActionRow(
                horizontalSpacing = 6.dp,
            ) {
                for (type in categoryTriggers) {
                    ThemedChip(
                        selected = triggerType == type,
                        onClick = {
                            if (triggerType != type) {
                                triggerType = type
                                matchValue = defaultMatchValueForTrigger(type)
                                triggerEditorRevision += 1
                                debounceMs = type.defaultDebounceMs
                                showCustomDebounceInput = false
                                customDebounceText = (type.defaultDebounceMs / 1_000L).toString()
                            }
                        },
                        label = { Text(triggerTypeLabel(type)) },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("rule_trigger_${type.name.lowercase()}"),
                    )
                }
            }

            TriggerParameterEditor(
                triggerType = triggerType,
                matchValue = matchValue,
                onMatchValueChange = { matchValue = it },
                availableContactSets = availableContactSets,
                editorKey = Pair(initialRule, triggerEditorRevision),
            )

            // Guard conditions (Optional)
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                ThemedSectionTitle(
                    title = stringResource(R.string.automation_guards_section_title),
                    modifier = Modifier.weight(1f),
                )
                ThemedChip(
                    selected = conditionMatchMode == AutomationConditionMatchMode.ANY,
                    onClick = {
                        conditionMatchMode = if (conditionMatchMode == AutomationConditionMatchMode.ALL) {
                            AutomationConditionMatchMode.ANY
                        } else {
                            AutomationConditionMatchMode.ALL
                        }
                    },
                    label = {
                        Text(
                            stringResource(
                                if (conditionMatchMode == AutomationConditionMatchMode.ALL) {
                                    R.string.automation_guards_match_all
                                } else {
                                    R.string.automation_guards_match_any
                                },
                            ),
                        )
                    },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("rule_guard_match_mode_toggle"),
                )
            }

            ThemedCard(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("rule_guards_card"),
            ) {
                val guardListSpacing = LocalLinkpointLook.current.densityTokens.listSpacing
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                ) {
                    conditions.forEachIndexed { idx, condition ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("rule_guard_row_$idx"),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                text = formatGuardConditionDescription(condition, availableContactSets),
                                style = MaterialTheme.typography.bodyMedium,
                                color = cs.onSurface,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            ThemedIconButton(
                                onClick = {
                                    conditions = conditions.filterIndexed { i, _ -> i != idx }
                                },
                                modifier = Modifier
                                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                    .testTag("rule_guard_remove_$idx"),
                            ) {
                                Icon(
                                    imageVector = LinkpointIcons.Action.Close,
                                    contentDescription = stringResource(R.string.automation_guards_remove_cd),
                                )
                            }
                        }
                    }

                    if (showGuardComposer) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("rule_guard_composer"),
                            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                        ) {
                            ThemedFlowActionRow(horizontalSpacing = 6.dp) {
                                for (condType in GUARD_COMPOSER_TYPES) {
                                    ThemedChip(
                                        selected = draftGuardType == condType,
                                        onClick = {
                                            draftGuardType = condType
                                            draftGuardMatchValue = defaultMatchValueForCondition(condType)
                                            guardEditorRevision += 1
                                        },
                                        label = { Text(conditionTypeLabel(condType)) },
                                        modifier = Modifier
                                            .defaultMinSize(minHeight = 48.dp)
                                            .testTag("rule_guard_type_${condType.name.lowercase()}"),
                                    )
                                }
                            }

                            GuardConditionParameterEditor(
                                conditionType = draftGuardType,
                                matchValue = draftGuardMatchValue,
                                onMatchValueChange = { draftGuardMatchValue = it },
                                availableContactSets = availableContactSets,
                                editorKey = Pair(draftGuardType, guardEditorRevision),
                            )

                            val draftGuardValid = draftGuardType != AutomationConditionType.LOCAL_SCHEDULE ||
                                AutomationScheduleWindow.parse(draftGuardMatchValue) != null

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                            ) {
                                ThemedButton(
                                    onClick = { showGuardComposer = false },
                                    variant = ThemedButtonVariant.OUTLINED,
                                    modifier = Modifier
                                        .weight(1f)
                                        .defaultMinSize(minHeight = 48.dp)
                                        .testTag("rule_guard_cancel_add"),
                                ) {
                                    Text(
                                        text = stringResource(R.string.automation_cancel_button),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                ThemedButton(
                                    onClick = {
                                        val nextCondition = AutomationCondition(
                                            type = draftGuardType,
                                            matchValue = draftGuardMatchValue.trim(),
                                        ).sanitized()
                                        conditions = (conditions + nextCondition).take(AutomationRule.MAX_CONDITIONS)
                                        showGuardComposer = false
                                    },
                                    enabled = draftGuardValid && conditions.size < AutomationRule.MAX_CONDITIONS,
                                    modifier = Modifier
                                        .weight(1f)
                                        .defaultMinSize(minHeight = 48.dp)
                                        .testTag("rule_guard_confirm_add"),
                                ) {
                                    Text(
                                        text = stringResource(R.string.automation_guards_confirm_add),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    } else if (conditions.size < AutomationRule.MAX_CONDITIONS) {
                        ThemedButton(
                            onClick = {
                                draftGuardType = AutomationConditionType.LOCAL_SCHEDULE
                                draftGuardMatchValue = defaultMatchValueForCondition(AutomationConditionType.LOCAL_SCHEDULE)
                                guardEditorRevision += 1
                                showGuardComposer = true
                            },
                            variant = ThemedButtonVariant.OUTLINED,
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("rule_guard_add_button"),
                        ) {
                            Text(
                                text = stringResource(R.string.automation_guards_add_button),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Text(
                            text = stringResource(R.string.automation_guards_helper_caption),
                            style = MaterialTheme.typography.bodySmall,
                            color = cs.onSurfaceVariant,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }

            ThemedSectionTitle(stringResource(R.string.automation_target_routine_section_title))
            ThemedFlowActionRow(
                horizontalSpacing = 6.dp,
            ) {
                for (routine in allRoutines) {
                    ThemedChip(
                        selected = selectedRoutineId == routine.id,
                        onClick = { selectedRoutineId = routine.id },
                        label = { Text(routine.localizedName()) },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("rule_routine_pick_${routine.id}"),
                    )
                }
            }

            if (blockedByLoopGuard) {
                ThemedInlineStatusBanner(
                    message = stringResource(R.string.automation_teleport_loop_guard_warning),
                    tone = StatusBadgeTone.ERROR,
                    liveRegionMode = LiveRegionMode.Assertive,
                    modifier = Modifier.testTag("rule_teleport_loop_warning"),
                )
            }

            ThemedSectionTitle(stringResource(R.string.automation_debounce_section_title))
            ThemedFlowActionRow(
                horizontalSpacing = 6.dp,
            ) {
                for (sec in DEBOUNCE_PRESET_SECONDS) {
                    val ms = sec * 1_000L
                    ThemedChip(
                        selected = !showCustomDebounceInput && debounceMs == ms,
                        onClick = {
                            debounceMs = ms
                            showCustomDebounceInput = false
                            customDebounceText = sec.toString()
                        },
                        label = { Text(stringResource(R.string.automation_seconds_short, sec.toInt())) },
                        modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                    )
                }
                ThemedChip(
                    selected = isCustomDebounce || showCustomDebounceInput,
                    onClick = {
                        if (!showCustomDebounceInput) {
                            customDebounceText = debounceSec.toString()
                        }
                        showCustomDebounceInput = !showCustomDebounceInput
                    },
                    label = {
                        Text(
                            if (isCustomDebounce) {
                                stringResource(R.string.automation_custom_seconds_chip, debounceSec)
                            } else {
                                stringResource(R.string.automation_custom_chip)
                            },
                        )
                    },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("rule_debounce_custom_chip"),
                )
            }
            if (showCustomDebounceInput) {
                ThemedTextField(
                    value = customDebounceText,
                    onValueChange = { raw ->
                        val digits = raw.filter { it.isDigit() }.take(4)
                        customDebounceText = digits
                        val parsed = digits.toIntOrNull()
                        if (parsed != null && parsed in MIN_DEBOUNCE_SEC..MAX_DEBOUNCE_SEC) {
                            debounceMs = parsed * 1_000L
                        }
                    },
                    label = {
                        Text(
                            stringResource(
                                R.string.automation_custom_debounce_label,
                                MIN_DEBOUNCE_SEC,
                                MAX_DEBOUNCE_SEC,
                            ),
                        )
                    },
                    isError = customDebounceInvalid,
                    errorMessage = if (customDebounceInvalid) {
                        pluralStringResource(
                            R.plurals.automation_custom_range_error,
                            MAX_DEBOUNCE_SEC,
                            MIN_DEBOUNCE_SEC,
                            MAX_DEBOUNCE_SEC,
                        )
                    } else {
                        null
                    },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("rule_debounce_custom_input"),
                )
            }

            ThemedSectionTitle(stringResource(R.string.automation_cooldown_section_title))
            ThemedFlowActionRow(
                horizontalSpacing = 6.dp,
            ) {
                for (sec in COOLDOWN_PRESET_SECONDS) {
                    val ms = sec * 1_000L
                    ThemedChip(
                        selected = !showCustomCooldownInput && cooldownMs == ms,
                        onClick = {
                            cooldownMs = ms
                            showCustomCooldownInput = false
                            customCooldownText = sec.toString()
                        },
                        label = { Text(stringResource(R.string.automation_seconds_short, sec.toInt())) },
                        modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                    )
                }
                ThemedChip(
                    selected = isCustomCooldown || showCustomCooldownInput,
                    onClick = {
                        if (!showCustomCooldownInput) {
                            customCooldownText = cooldownSec.toString()
                        }
                        showCustomCooldownInput = !showCustomCooldownInput
                    },
                    label = {
                        Text(
                            if (isCustomCooldown) {
                                stringResource(R.string.automation_custom_seconds_chip, cooldownSec)
                            } else {
                                stringResource(R.string.automation_custom_chip)
                            },
                        )
                    },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("rule_cooldown_custom_chip"),
                )
            }
            if (showCustomCooldownInput) {
                ThemedTextField(
                    value = customCooldownText,
                    onValueChange = { raw ->
                        val digits = raw.filter { it.isDigit() }.take(4)
                        customCooldownText = digits
                        val parsed = digits.toIntOrNull()
                        if (parsed != null && parsed in MIN_COOLDOWN_SEC..MAX_COOLDOWN_SEC) {
                            cooldownMs = parsed * 1_000L
                        }
                    },
                    label = {
                        Text(
                            stringResource(
                                R.string.automation_custom_cooldown_label,
                                MIN_COOLDOWN_SEC,
                                MAX_COOLDOWN_SEC,
                            ),
                        )
                    },
                    isError = customCooldownInvalid,
                    errorMessage = if (customCooldownInvalid) {
                        pluralStringResource(
                            R.plurals.automation_custom_range_error,
                            MAX_COOLDOWN_SEC,
                            MIN_COOLDOWN_SEC,
                            MAX_COOLDOWN_SEC,
                        )
                    } else {
                        null
                    },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("rule_cooldown_custom_input"),
                )
            }

            val enabledLabel = stringResource(R.string.automation_rule_enabled_label)
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = enabledLabel,
                    style = MaterialTheme.typography.bodyMedium,
                )
                ThemedSwitch(
                    checked = enabled,
                    onCheckedChange = { enabled = it },
                    modifier = Modifier.semantics { contentDescription = enabledLabel },
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            ) {
                ThemedButton(
                    onClick = onDismiss,
                    variant = ThemedButtonVariant.OUTLINED,
                    modifier = Modifier
                        .weight(1f)
                        .defaultMinSize(minHeight = 48.dp),
                ) {
                    Text(
                        text = stringResource(R.string.automation_cancel_button),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                val defaultAutoRuleName = stringResource(R.string.settings_automation_default_rule_name)
                ThemedButton(
                    onClick = {
                        val ruleId = initialRule?.id ?: "rule_${UUID.randomUUID().toString().take(8)}"
                        onSave(
                            AutomationRule(
                                id = ruleId,
                                name = name.trim().ifBlank { selectedRoutine?.name ?: defaultAutoRuleName },
                                routineId = selectedRoutineId,
                                triggerType = triggerType,
                                matchValue = if (triggerType.usesMatchValue) matchValue.trim() else "",
                                enabled = enabled,
                                debounceMs = debounceMs,
                                cooldownMs = cooldownMs,
                                conditions = conditions,
                                conditionMatchMode = conditionMatchMode,
                            ),
                        )
                    },
                    enabled = canSaveRule,
                    modifier = Modifier
                        .weight(1f)
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("rule_editor_save_button"),
                ) {
                    Text(
                        text = stringResource(R.string.automation_save_button),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (ruleSaveHint != null) {
                Text(
                    text = ruleSaveHint,
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.onSurfaceVariant,
                    modifier = Modifier
                        .fillMaxWidth()
                        .linkpointPoliteStatus()
                        .testTag("rule_editor_save_hint"),
                )
            }
        }
    }
}

@Composable
private fun TriggerParameterEditor(
    triggerType: AutomationTriggerType,
    matchValue: String,
    onMatchValueChange: (String) -> Unit,
    availableContactSets: List<ContactSet>,
    editorKey: Any = Unit,
) {
    when (triggerType) {
        AutomationTriggerType.REGION_ENTER,
        AutomationTriggerType.PARCEL_ENTER,
        AutomationTriggerType.BLUETOOTH_AUDIO_CONNECTED,
        AutomationTriggerType.BLUETOOTH_AUDIO_DISCONNECTED,
        -> {
            ThemedTextField(
                value = matchValue,
                onValueChange = { onMatchValueChange(it.take(96)) },
                label = {
                    Text(
                        stringResource(
                            when (triggerType) {
                                AutomationTriggerType.REGION_ENTER -> R.string.automation_match_region_label
                                AutomationTriggerType.PARCEL_ENTER -> R.string.automation_match_parcel_label
                                else -> R.string.automation_match_bt_device_label
                            },
                        ),
                    )
                },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("rule_editor_match_input"),
            )
        }

        AutomationTriggerType.CROWD_COUNT_HIGH -> {
            ThemedCard(modifier = Modifier.fillMaxWidth()) {
                CrowdThresholdEditor(
                    label = stringResource(R.string.automation_crowd_at_least_label),
                    value = AutomationCrowdThreshold.parseThreshold(
                        matchValue,
                        AutomationCrowdThreshold.DEFAULT_HIGH_THRESHOLD,
                    ),
                    presets = CROWD_HIGH_PRESETS,
                    onValueChange = { onMatchValueChange(it.toString()) },
                    tagPrefix = "rule_crowd",
                )
            }
        }

        AutomationTriggerType.CROWD_COUNT_LOW -> {
            ThemedCard(modifier = Modifier.fillMaxWidth()) {
                CrowdThresholdEditor(
                    label = stringResource(R.string.automation_crowd_at_most_label),
                    value = AutomationCrowdThreshold.parseThreshold(
                        matchValue,
                        AutomationCrowdThreshold.DEFAULT_LOW_THRESHOLD,
                    ),
                    presets = CROWD_LOW_PRESETS,
                    onValueChange = { onMatchValueChange(it.toString()) },
                    tagPrefix = "rule_crowd",
                )
            }
        }

        AutomationTriggerType.FRIEND_NEARBY,
        AutomationTriggerType.FRIEND_ONLINE,
        -> {
            ThemedCard(modifier = Modifier.fillMaxWidth()) {
                FriendOrContactSetEditor(
                    matchValue = matchValue,
                    onMatchValueChange = onMatchValueChange,
                    availableContactSets = availableContactSets,
                    tagPrefix = "rule",
                    editorKey = editorKey,
                )
            }
        }

        AutomationTriggerType.REGION_MATURITY_ENTER -> {
            ThemedCard(modifier = Modifier.fillMaxWidth()) {
                MaturityTierPicker(
                    matchValue = matchValue,
                    onMatchValueChange = onMatchValueChange,
                    tagPrefix = "rule_maturity",
                )
            }
        }

        AutomationTriggerType.SCHEDULE_WINDOW_START -> {
            ThemedCard(modifier = Modifier.fillMaxWidth()) {
                ScheduleWindowEditor(
                    matchValue = matchValue,
                    onMatchValueChange = onMatchValueChange,
                    tagPrefix = "rule_schedule",
                    editorKey = editorKey,
                )
            }
        }

        else -> Unit
    }
}

@Composable
private fun GuardConditionParameterEditor(
    conditionType: AutomationConditionType,
    matchValue: String,
    onMatchValueChange: (String) -> Unit,
    availableContactSets: List<ContactSet>,
    editorKey: Any = Unit,
) {
    when (conditionType) {
        AutomationConditionType.LOCAL_SCHEDULE -> {
            ScheduleWindowEditor(
                matchValue = matchValue,
                onMatchValueChange = onMatchValueChange,
                tagPrefix = "guard_schedule",
                editorKey = editorKey,
            )
        }

        AutomationConditionType.REGION_MATURITY -> {
            MaturityTierPicker(
                matchValue = matchValue,
                onMatchValueChange = onMatchValueChange,
                tagPrefix = "guard_maturity",
            )
        }

        AutomationConditionType.FRIEND_NEARBY,
        AutomationConditionType.FRIEND_ONLINE,
        -> {
            FriendOrContactSetEditor(
                matchValue = matchValue,
                onMatchValueChange = onMatchValueChange,
                availableContactSets = availableContactSets,
                tagPrefix = "guard",
                editorKey = editorKey,
            )
        }

        AutomationConditionType.CROWD_AT_LEAST -> {
            CrowdThresholdEditor(
                label = stringResource(R.string.automation_crowd_at_least_label),
                value = AutomationCrowdThreshold.parseThreshold(
                    matchValue,
                    AutomationCrowdThreshold.DEFAULT_HIGH_THRESHOLD,
                ),
                presets = CROWD_HIGH_PRESETS,
                onValueChange = { onMatchValueChange(it.toString()) },
                tagPrefix = "guard_crowd",
            )
        }

        AutomationConditionType.CROWD_AT_MOST -> {
            CrowdThresholdEditor(
                label = stringResource(R.string.automation_crowd_at_most_label),
                value = AutomationCrowdThreshold.parseThreshold(
                    matchValue,
                    AutomationCrowdThreshold.DEFAULT_LOW_THRESHOLD,
                ),
                presets = CROWD_LOW_PRESETS,
                onValueChange = { onMatchValueChange(it.toString()) },
                tagPrefix = "guard_crowd",
            )
        }

        else -> Unit
    }
}

@Composable
private fun CrowdThresholdEditor(
    label: String,
    value: Int,
    presets: List<Int>,
    onValueChange: (Int) -> Unit,
    tagPrefix: String,
) {
    val cs = MaterialTheme.colorScheme
    val densityTokens = LocalLinkpointLook.current.densityTokens
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodyMedium,
                color = cs.onSurface,
                modifier = Modifier.weight(1f),
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
            ) {
                ThemedIconButton(
                    onClick = {
                        onValueChange((value - 1).coerceAtLeast(AutomationCrowdThreshold.MIN_THRESHOLD))
                    },
                    enabled = value > AutomationCrowdThreshold.MIN_THRESHOLD,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("${tagPrefix}_minus"),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Action.Decrease,
                        contentDescription = stringResource(R.string.automation_crowd_decrease_cd),
                    )
                }
                Text(
                    text = value.toString(),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = cs.onSurface,
                    modifier = Modifier.testTag("${tagPrefix}_value"),
                )
                ThemedIconButton(
                    onClick = {
                        onValueChange((value + 1).coerceAtMost(AutomationCrowdThreshold.MAX_THRESHOLD))
                    },
                    enabled = value < AutomationCrowdThreshold.MAX_THRESHOLD,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("${tagPrefix}_plus"),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Action.Add,
                        contentDescription = stringResource(R.string.automation_crowd_increase_cd),
                    )
                }
            }
        }
        ThemedFlowActionRow(horizontalSpacing = 6.dp) {
            for (preset in presets) {
                ThemedChip(
                    selected = value == preset,
                    onClick = { onValueChange(preset) },
                    label = { Text(preset.toString()) },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("${tagPrefix}_preset_$preset"),
                )
            }
        }
    }
}

@Composable
private fun FriendOrContactSetEditor(
    matchValue: String,
    onMatchValueChange: (String) -> Unit,
    availableContactSets: List<ContactSet>,
    tagPrefix: String,
    editorKey: Any = Unit,
) {
    val cs = MaterialTheme.colorScheme
    val selectedSetId = AutomationContactSetMatch.extractContactSetId(matchValue)
    var mode by remember(editorKey) {
        mutableIntStateOf(
            when {
                selectedSetId != null -> 1
                matchValue.isNotBlank() -> 2
                else -> 0
            },
        )
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
    ) {
        ThemedFlowActionRow(horizontalSpacing = 6.dp) {
            ThemedChip(
                selected = mode == 0,
                onClick = {
                    mode = 0
                    onMatchValueChange("")
                },
                label = { Text(stringResource(R.string.automation_friend_scope_any)) },
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("${tagPrefix}_friend_scope_any"),
            )
            ThemedChip(
                selected = mode == 1,
                onClick = {
                    mode = 1
                    val firstId = availableContactSets.firstOrNull()?.id
                    if (firstId != null) {
                        onMatchValueChange(AutomationContactSetMatch.forContactSet(firstId))
                    }
                },
                label = { Text(stringResource(R.string.automation_friend_scope_contact_set)) },
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("${tagPrefix}_friend_scope_contact_set"),
            )
            ThemedChip(
                selected = mode == 2,
                onClick = {
                    mode = 2
                    if (selectedSetId != null) {
                        onMatchValueChange("")
                    }
                },
                label = { Text(stringResource(R.string.automation_friend_scope_specific)) },
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("${tagPrefix}_friend_scope_specific"),
            )
        }

        if (mode == 1) {
            if (availableContactSets.isEmpty()) {
                Text(
                    text = stringResource(R.string.automation_contact_set_empty_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.onSurfaceVariant,
                )
            } else {
                ThemedFlowActionRow(horizontalSpacing = 6.dp) {
                    for (set in availableContactSets) {
                        ThemedChip(
                            selected = selectedSetId.equals(set.id, ignoreCase = true),
                            onClick = {
                                onMatchValueChange(AutomationContactSetMatch.forContactSet(set.id))
                            },
                            label = { Text(set.name) },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("${tagPrefix}_contact_set_pick_${set.id}"),
                        )
                    }
                }
            }
        } else if (mode == 2) {
            ThemedTextField(
                value = if (selectedSetId != null) "" else matchValue,
                onValueChange = { onMatchValueChange(it.take(96)) },
                label = { Text(stringResource(R.string.automation_friend_name_or_id_label)) },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("${tagPrefix}_friend_target_input"),
            )
        }
    }
}

@Composable
private fun MaturityTierPicker(
    matchValue: String,
    onMatchValueChange: (String) -> Unit,
    tagPrefix: String,
) {
    val cs = MaterialTheme.colorScheme
    val selectedTiers = AutomationMaturityMatcher.parseTiers(matchValue)
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
    ) {
        Text(
            text = stringResource(R.string.automation_maturity_tiers_label),
            style = MaterialTheme.typography.bodyMedium,
            color = cs.onSurface,
        )
        ThemedFlowActionRow(horizontalSpacing = 6.dp) {
            for (tier in AutomationMaturityMatcher.SELECTABLE_TIERS) {
                val isSelected = tier in selectedTiers
                ThemedChip(
                    selected = isSelected,
                    onClick = {
                        val next = if (isSelected) selectedTiers - tier else selectedTiers + tier
                        onMatchValueChange(AutomationMaturityMatcher.formatTiers(next))
                    },
                    label = { Text(maturityTierLabel(tier)) },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("${tagPrefix}_${tier.name.lowercase()}"),
                )
            }
        }
    }
}

@Composable
private fun ScheduleWindowEditor(
    matchValue: String,
    onMatchValueChange: (String) -> Unit,
    tagPrefix: String,
    editorKey: Any = Unit,
) {
    val cs = MaterialTheme.colorScheme
    val initialParsed = remember(editorKey) { AutomationScheduleWindow.parse(matchValue) }
    var startText by remember(editorKey) {
        mutableStateOf(
            initialParsed?.let { AutomationScheduleWindow.formatMinute(it.startMinuteOfDay) }
                ?: matchValue.substringBefore('-').ifBlank { "20:00" },
        )
    }
    var endText by remember(editorKey) {
        mutableStateOf(
            initialParsed?.let { AutomationScheduleWindow.formatMinute(it.endMinuteOfDay) }
                ?: matchValue.substringAfter('-', "02:00").substringBefore('@').ifBlank { "02:00" },
        )
    }
    var selectedDays by remember(editorKey) {
        mutableStateOf(initialParsed?.daysOfWeek ?: emptySet())
    }

    fun emitEncoded(start: String, end: String, days: Set<Int>) {
        val base = "${start.trim()}-${end.trim()}"
        val encoded = if (days.isEmpty()) {
            base
        } else {
            "$base@${days.sorted().joinToString(",")}"
        }
        onMatchValueChange(encoded)
    }

    val startInvalid = AutomationScheduleWindow.parseTimeToMinute(startText) == null
    val endInvalid = AutomationScheduleWindow.parseTimeToMinute(endText) == null

    val densityTokens = LocalLinkpointLook.current.densityTokens
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            ThemedTextField(
                value = startText,
                onValueChange = { raw ->
                    val cleaned = raw.filter { it.isDigit() || it == ':' }.take(5)
                    startText = cleaned
                    emitEncoded(cleaned, endText, selectedDays)
                },
                label = { Text(stringResource(R.string.automation_schedule_start_label)) },
                isError = startInvalid,
                errorMessage = if (startInvalid) stringResource(R.string.automation_schedule_invalid_hint) else null,
                singleLine = true,
                modifier = Modifier
                    .weight(1f)
                    .testTag("${tagPrefix}_start_input"),
            )
            ThemedTextField(
                value = endText,
                onValueChange = { raw ->
                    val cleaned = raw.filter { it.isDigit() || it == ':' }.take(5)
                    endText = cleaned
                    emitEncoded(startText, cleaned, selectedDays)
                },
                label = { Text(stringResource(R.string.automation_schedule_end_label)) },
                isError = endInvalid,
                errorMessage = if (endInvalid) stringResource(R.string.automation_schedule_invalid_hint) else null,
                singleLine = true,
                modifier = Modifier
                    .weight(1f)
                    .testTag("${tagPrefix}_end_input"),
            )
        }
        Text(
            text = stringResource(R.string.automation_schedule_days_label),
            style = MaterialTheme.typography.bodySmall,
            color = cs.onSurfaceVariant,
        )
        ThemedFlowActionRow(horizontalSpacing = 6.dp) {
            for (day in 1..7) {
                val isSelected = day in selectedDays
                ThemedChip(
                    selected = isSelected,
                    onClick = {
                        val nextDays = if (isSelected) selectedDays - day else selectedDays + day
                        selectedDays = nextDays
                        emitEncoded(startText, endText, nextDays)
                    },
                    label = { Text(dayOfWeekShortLabel(day)) },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("${tagPrefix}_day_$day"),
                )
            }
        }
    }
}

@Composable
private fun maturityTierLabel(tier: RegionRatingKind): String = when (tier) {
    RegionRatingKind.GENERAL -> stringResource(R.string.automation_maturity_general)
    RegionRatingKind.MODERATE -> stringResource(R.string.automation_maturity_moderate)
    RegionRatingKind.ADULT -> stringResource(R.string.automation_maturity_adult)
    else -> tier.label
}

@Composable
private fun dayOfWeekShortLabel(isoDay: Int): String = when (isoDay) {
    1 -> stringResource(R.string.automation_day_mon)
    2 -> stringResource(R.string.automation_day_tue)
    3 -> stringResource(R.string.automation_day_wed)
    4 -> stringResource(R.string.automation_day_thu)
    5 -> stringResource(R.string.automation_day_fri)
    6 -> stringResource(R.string.automation_day_sat)
    else -> stringResource(R.string.automation_day_sun)
}

@Composable
private fun formatScheduleSummary(raw: String): String {
    val window = AutomationScheduleWindow.parse(raw) ?: return raw
    val range = "${AutomationScheduleWindow.formatMinute(window.startMinuteOfDay)}–${AutomationScheduleWindow.formatMinute(window.endMinuteOfDay)}"
    if (window.daysOfWeek.isEmpty()) return range
    val daysText = window.daysOfWeek.sorted().map { dayOfWeekShortLabel(it) }.joinToString(", ")
    return "$range · $daysText"
}

@Composable
private fun formatFriendTargetSummary(
    matchValue: String,
    availableContactSets: List<ContactSet>,
): String {
    val setId = AutomationContactSetMatch.extractContactSetId(matchValue)
    if (setId != null) {
        val resolvedName = availableContactSets.firstOrNull { it.id.equals(setId, ignoreCase = true) }?.name ?: setId
        return stringResource(R.string.automation_contact_set_prefix_label, resolvedName)
    }
    return matchValue.trim().ifBlank { stringResource(R.string.automation_friend_scope_any) }
}

@Composable
private fun conditionTypeLabel(type: AutomationConditionType): String = when (type) {
    AutomationConditionType.LOCAL_SCHEDULE -> stringResource(R.string.automation_cond_type_schedule)
    AutomationConditionType.REGION_MATURITY -> stringResource(R.string.automation_cond_type_maturity)
    AutomationConditionType.FRIEND_NEARBY -> stringResource(R.string.automation_cond_type_friend_nearby)
    AutomationConditionType.FRIEND_ONLINE -> stringResource(R.string.automation_cond_type_friend_online)
    AutomationConditionType.CROWD_AT_LEAST -> stringResource(R.string.automation_cond_type_crowd_at_least)
    AutomationConditionType.CROWD_AT_MOST -> stringResource(R.string.automation_cond_type_crowd_at_most)
    AutomationConditionType.BATTERY_SAVER_ACTIVE -> stringResource(R.string.automation_cond_type_battery_saver)
    AutomationConditionType.THERMAL_THROTTLE_ACTIVE -> stringResource(R.string.automation_trigger_thermal)
    AutomationConditionType.NETWORK_WIFI -> stringResource(R.string.automation_cond_type_wifi)
    AutomationConditionType.NETWORK_CELLULAR -> stringResource(R.string.automation_trigger_network_cellular)
    AutomationConditionType.BLUETOOTH_AUDIO_CONNECTED -> stringResource(R.string.automation_trigger_bt_connected)
    AutomationConditionType.REGION_NAME -> stringResource(R.string.automation_trigger_region)
    AutomationConditionType.PARCEL_NAME -> stringResource(R.string.automation_trigger_parcel)
}

@Composable
private fun formatGuardConditionDescription(
    condition: AutomationCondition,
    availableContactSets: List<ContactSet>,
): String = when (condition.type) {
    AutomationConditionType.LOCAL_SCHEDULE -> stringResource(
        R.string.automation_guard_desc_schedule,
        formatScheduleSummary(condition.matchValue),
    )

    AutomationConditionType.REGION_MATURITY -> {
        val tiers = AutomationMaturityMatcher.parseTiers(condition.matchValue)
        val label = if (tiers.isEmpty()) {
            stringResource(R.string.automation_maturity_any)
        } else {
            AutomationMaturityMatcher.SELECTABLE_TIERS
                .filter { it in tiers }
                .map { maturityTierLabel(it) }
                .joinToString(", ")
        }
        stringResource(R.string.automation_guard_desc_maturity, label)
    }

    AutomationConditionType.CROWD_AT_LEAST -> stringResource(
        R.string.automation_guard_desc_crowd_at_least,
        AutomationCrowdThreshold.parseThreshold(
            condition.matchValue,
            AutomationCrowdThreshold.DEFAULT_HIGH_THRESHOLD,
        ),
    )

    AutomationConditionType.CROWD_AT_MOST -> stringResource(
        R.string.automation_guard_desc_crowd_at_most,
        AutomationCrowdThreshold.parseThreshold(
            condition.matchValue,
            AutomationCrowdThreshold.DEFAULT_LOW_THRESHOLD,
        ),
    )

    AutomationConditionType.FRIEND_NEARBY -> stringResource(
        R.string.automation_guard_desc_friend_nearby,
        formatFriendTargetSummary(condition.matchValue, availableContactSets),
    )

    AutomationConditionType.FRIEND_ONLINE -> stringResource(
        R.string.automation_guard_desc_friend_online,
        formatFriendTargetSummary(condition.matchValue, availableContactSets),
    )

    AutomationConditionType.REGION_NAME -> stringResource(
        R.string.automation_guard_desc_region,
        condition.matchValue.ifBlank { "—" },
    )

    AutomationConditionType.PARCEL_NAME -> stringResource(
        R.string.automation_guard_desc_parcel,
        condition.matchValue.ifBlank { "—" },
    )

    AutomationConditionType.BATTERY_SAVER_ACTIVE -> stringResource(R.string.automation_guard_desc_battery_saver)

    AutomationConditionType.THERMAL_THROTTLE_ACTIVE -> stringResource(R.string.automation_guard_desc_thermal)

    AutomationConditionType.NETWORK_WIFI -> stringResource(R.string.automation_guard_desc_wifi)

    AutomationConditionType.NETWORK_CELLULAR -> stringResource(R.string.automation_guard_desc_cellular)

    AutomationConditionType.BLUETOOTH_AUDIO_CONNECTED -> stringResource(R.string.automation_guard_desc_bt)
}

@Composable
private fun formatTriggerDescription(
    rule: AutomationRule,
    availableContactSets: List<ContactSet> = emptyList(),
): String {
    val primary = when (rule.triggerType) {
        AutomationTriggerType.REGION_ENTER -> {
            if (rule.matchValue.isNotBlank()) {
                stringResource(R.string.automation_trigger_desc_region, rule.matchValue)
            } else {
                stringResource(R.string.automation_trigger_desc_any_region)
            }
        }

        AutomationTriggerType.PARCEL_ENTER -> {
            if (rule.matchValue.isNotBlank()) {
                stringResource(R.string.automation_trigger_desc_parcel, rule.matchValue)
            } else {
                stringResource(R.string.automation_trigger_desc_any_parcel)
            }
        }

        AutomationTriggerType.REGION_MATURITY_ENTER -> {
            val tiers = AutomationMaturityMatcher.parseTiers(rule.matchValue)
            if (tiers.isEmpty()) {
                stringResource(R.string.automation_trigger_desc_maturity_any)
            } else {
                val label = AutomationMaturityMatcher.SELECTABLE_TIERS
                    .filter { it in tiers }
                    .map { maturityTierLabel(it) }
                    .joinToString(", ")
                stringResource(R.string.automation_trigger_desc_maturity, label)
            }
        }

        AutomationTriggerType.CROWD_COUNT_HIGH -> stringResource(
            R.string.automation_trigger_desc_crowd_high,
            AutomationCrowdThreshold.parseThreshold(
                rule.matchValue,
                AutomationCrowdThreshold.DEFAULT_HIGH_THRESHOLD,
            ),
        )

        AutomationTriggerType.CROWD_COUNT_LOW -> stringResource(
            R.string.automation_trigger_desc_crowd_low,
            AutomationCrowdThreshold.parseThreshold(
                rule.matchValue,
                AutomationCrowdThreshold.DEFAULT_LOW_THRESHOLD,
            ),
        )

        AutomationTriggerType.FRIEND_NEARBY -> {
            if (rule.matchValue.isBlank()) {
                stringResource(R.string.automation_trigger_desc_friend_nearby_any)
            } else {
                stringResource(
                    R.string.automation_trigger_desc_friend_nearby_target,
                    formatFriendTargetSummary(rule.matchValue, availableContactSets),
                )
            }
        }

        AutomationTriggerType.FRIEND_ONLINE -> {
            if (rule.matchValue.isBlank()) {
                stringResource(R.string.automation_trigger_desc_friend_online_any)
            } else {
                stringResource(
                    R.string.automation_trigger_desc_friend_online_target,
                    formatFriendTargetSummary(rule.matchValue, availableContactSets),
                )
            }
        }

        AutomationTriggerType.SCHEDULE_WINDOW_START -> stringResource(
            R.string.automation_trigger_desc_schedule,
            formatScheduleSummary(rule.matchValue),
        )

        AutomationTriggerType.BATTERY_SAVER -> stringResource(R.string.automation_trigger_desc_battery)

        AutomationTriggerType.THERMAL_THROTTLE -> stringResource(R.string.automation_trigger_desc_thermal)

        AutomationTriggerType.BATTERY_OR_THERMAL -> stringResource(R.string.automation_trigger_desc_battery_or_thermal)

        AutomationTriggerType.APP_BACKGROUND -> stringResource(
            R.string.automation_trigger_desc_background,
            (rule.debounceMs / 1_000L).toInt(),
        )

        AutomationTriggerType.BLUETOOTH_AUDIO_CONNECTED -> {
            if (rule.matchValue.isNotBlank()) {
                stringResource(R.string.automation_trigger_desc_bt_connected_device, rule.matchValue)
            } else {
                stringResource(R.string.automation_trigger_desc_bt_connected)
            }
        }

        AutomationTriggerType.BLUETOOTH_AUDIO_DISCONNECTED -> {
            if (rule.matchValue.isNotBlank()) {
                stringResource(R.string.automation_trigger_desc_bt_disconnected_device, rule.matchValue)
            } else {
                stringResource(R.string.automation_trigger_desc_bt_disconnected)
            }
        }

        AutomationTriggerType.NETWORK_WIFI -> stringResource(R.string.automation_trigger_desc_network_wifi)

        AutomationTriggerType.NETWORK_CELLULAR -> stringResource(R.string.automation_trigger_desc_network_cellular)

        AutomationTriggerType.CAR_MODE_CONNECTED -> stringResource(R.string.automation_trigger_desc_car_connected)

        AutomationTriggerType.CAR_MODE_DISCONNECTED -> stringResource(R.string.automation_trigger_desc_car_disconnected)
    }

    if (rule.conditions.isEmpty()) return primary
    val guardsSummary = rule.conditions
        .map { formatGuardConditionDescription(it, availableContactSets) }
        .joinToString("; ")
    return stringResource(
        if (rule.conditionMatchMode == AutomationConditionMatchMode.ALL) {
            R.string.automation_trigger_desc_with_guards_all
        } else {
            R.string.automation_trigger_desc_with_guards_any
        },
        primary,
        guardsSummary,
    )
}

@Composable
private fun triggerTypeLabel(type: AutomationTriggerType): String = when (type) {
    AutomationTriggerType.REGION_ENTER -> stringResource(R.string.automation_trigger_region)
    AutomationTriggerType.PARCEL_ENTER -> stringResource(R.string.automation_trigger_parcel)
    AutomationTriggerType.REGION_MATURITY_ENTER -> stringResource(R.string.automation_trigger_region_maturity)
    AutomationTriggerType.CROWD_COUNT_HIGH -> stringResource(R.string.automation_trigger_crowd_high)
    AutomationTriggerType.CROWD_COUNT_LOW -> stringResource(R.string.automation_trigger_crowd_low)
    AutomationTriggerType.FRIEND_NEARBY -> stringResource(R.string.automation_trigger_friend_nearby)
    AutomationTriggerType.FRIEND_ONLINE -> stringResource(R.string.automation_trigger_friend_online)
    AutomationTriggerType.SCHEDULE_WINDOW_START -> stringResource(R.string.automation_trigger_schedule)
    AutomationTriggerType.BATTERY_SAVER -> stringResource(R.string.automation_trigger_battery)
    AutomationTriggerType.THERMAL_THROTTLE -> stringResource(R.string.automation_trigger_thermal)
    AutomationTriggerType.BATTERY_OR_THERMAL -> stringResource(R.string.automation_trigger_battery_thermal)
    AutomationTriggerType.APP_BACKGROUND -> stringResource(R.string.automation_trigger_background)
    AutomationTriggerType.BLUETOOTH_AUDIO_CONNECTED -> stringResource(R.string.automation_trigger_bt_connected)
    AutomationTriggerType.BLUETOOTH_AUDIO_DISCONNECTED -> stringResource(R.string.automation_trigger_bt_disconnected)
    AutomationTriggerType.NETWORK_WIFI -> stringResource(R.string.automation_trigger_network_wifi)
    AutomationTriggerType.NETWORK_CELLULAR -> stringResource(R.string.automation_trigger_network_cellular)
    AutomationTriggerType.CAR_MODE_CONNECTED -> stringResource(R.string.automation_trigger_car_connected)
    AutomationTriggerType.CAR_MODE_DISCONNECTED -> stringResource(R.string.automation_trigger_car_disconnected)
}

@Composable
private fun RoutineNfcWriteDialog(
    routine: QuickRoutine,
    statusMessage: String?,
    statusIsError: Boolean,
    onWriteFeedback: (message: String, isError: Boolean, dismiss: Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val context = LocalContext.current
    val activity = LocalActivity.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val targetUri = remember(routine.id) { PairingPayloadCodec.encodeRoutineTrigger(routine.id).orEmpty() }
    var nfcEnabled by remember(context) {
        val adapter = runCatching { NfcAdapter.getDefaultAdapter(context) }.getOrNull()
        val enabled = adapter == null || runCatching { adapter.isEnabled }.getOrDefault(false)
        mutableStateOf(enabled)
    }

    DisposableEffect(routine.id, targetUri, context, activity, lifecycleOwner) {
        val adapter = runCatching { NfcAdapter.getDefaultAdapter(context) }.getOrNull()
        if (activity == null || adapter == null || targetUri.isEmpty()) {
            return@DisposableEffect onDispose {}
        }

        var readerModeEnabled = false

        fun isAdapterEnabled(): Boolean = runCatching { adapter.isEnabled }.getOrDefault(false)

        fun enableReaderMode() {
            if (readerModeEnabled || !isAdapterEnabled()) return
            val enabled = runCatching {
                adapter.enableReaderMode(
                    activity,
                    { tag ->
                        val result = NfcPairingHelper.writeUriToTag(tag, targetUri)
                        activity.runOnUiThread {
                            when (result) {
                                NfcWriteResult.Success -> onWriteFeedback(
                                    context.getString(R.string.qr_nfc_write_success),
                                    false,
                                    true,
                                )

                                NfcWriteResult.InvalidPayload -> onWriteFeedback(
                                    context.getString(R.string.qr_nfc_error_invalid_payload),
                                    true,
                                    false,
                                )

                                NfcWriteResult.TagNotWritable -> onWriteFeedback(
                                    context.getString(R.string.qr_nfc_error_not_writable),
                                    true,
                                    false,
                                )

                                is NfcWriteResult.TagTooSmall -> onWriteFeedback(
                                    context.resources.getQuantityString(
                                        R.plurals.qr_nfc_error_too_small,
                                        result.requiredBytes,
                                        result.requiredBytes,
                                        result.maxBytes,
                                    ),
                                    true,
                                    false,
                                )

                                is NfcWriteResult.IoError -> onWriteFeedback(
                                    context.getString(R.string.qr_nfc_error_failed, result.message),
                                    true,
                                    false,
                                )
                            }
                        }
                    },
                    NfcPairingHelper.READER_MODE_FLAGS,
                    null,
                )
            }.isSuccess
            if (enabled) {
                readerModeEnabled = true
            }
        }

        fun disableReaderMode() {
            if (!readerModeEnabled) return
            readerModeEnabled = false
            val _ = runCatching { adapter.disableReaderMode(activity) }
        }

        fun refreshAndSyncReaderMode(lifecycle: Lifecycle) {
            val currentlyEnabled = isAdapterEnabled()
            nfcEnabled = currentlyEnabled
            if (currentlyEnabled && lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                enableReaderMode()
            } else {
                disableReaderMode()
            }
        }

        val lifecycle = lifecycleOwner.lifecycle
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> refreshAndSyncReaderMode(lifecycle)
                Lifecycle.Event.ON_PAUSE -> disableReaderMode()
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        refreshAndSyncReaderMode(lifecycle)

        onDispose {
            lifecycle.removeObserver(observer)
            disableReaderMode()
        }
    }

    ThemedAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.automation_nfc_write_dialog_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing)) {
                Text(
                    text = stringResource(
                        R.string.automation_nfc_write_dialog_summary,
                        routine.localizedName(),
                        targetUri,
                    ),
                )
                Text(
                    text = stringResource(
                        if (nfcEnabled) {
                            R.string.qr_nfc_waiting_body
                        } else {
                            R.string.qr_nfc_error_disabled
                        },
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = if (nfcEnabled) cs.primary else cs.error,
                )
                statusMessage?.let { status ->
                    Text(
                        text = status,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (statusIsError) cs.error else cs.primary,
                    )
                }
            }
        },
        confirmButton = {
            ThemedButton(
                onClick = onDismiss,
                variant = ThemedButtonVariant.TEXT,
            ) {
                Text(stringResource(R.string.automation_cancel_button))
            }
        },
    )
}

@Composable
private fun stepKindLabel(kind: AutomationStepKind): String = when (kind) {
    AutomationStepKind.OUTFIT -> stringResource(R.string.automation_step_outfit)
    AutomationStepKind.AO_SET -> stringResource(R.string.automation_step_ao_set)
    AutomationStepKind.EEP_ENVIRONMENT -> stringResource(R.string.automation_step_eep)
    AutomationStepKind.LANDMARK -> stringResource(R.string.automation_step_landmark)
    AutomationStepKind.PRESENCE -> stringResource(R.string.automation_step_presence)
    AutomationStepKind.CAMERA -> stringResource(R.string.automation_step_camera)
    AutomationStepKind.WEATHER -> stringResource(R.string.automation_step_weather)
    AutomationStepKind.GRAPHICS -> stringResource(R.string.automation_step_graphics)
    AutomationStepKind.STOP_MOVEMENT -> stringResource(R.string.automation_step_stop_movement)
    AutomationStepKind.HUD_TAP -> stringResource(R.string.automation_step_hud_tap)
    AutomationStepKind.AVATAR_POSE -> stringResource(R.string.automation_step_pose)
    AutomationStepKind.CINEMATIC_LOOK -> stringResource(R.string.automation_step_look)
}

@Composable
private fun iconLabel(icon: QuickRoutineIcon): String = when (icon) {
    QuickRoutineIcon.PHOTO_CAMERA -> stringResource(R.string.automation_step_camera)
    QuickRoutineIcon.MUSIC_NOTE -> stringResource(R.string.automation_icon_club)
    QuickRoutineIcon.BATTERY_SAVER -> stringResource(R.string.automation_trigger_battery)
    QuickRoutineIcon.DARK_MODE -> stringResource(R.string.automation_icon_stealth)
    QuickRoutineIcon.SHIELD -> stringResource(R.string.automation_icon_safety)
    QuickRoutineIcon.CHECKROOM -> stringResource(R.string.automation_step_outfit)
    QuickRoutineIcon.ACCESSIBILITY -> stringResource(R.string.automation_step_ao_set)
    QuickRoutineIcon.WB_SUNNY -> stringResource(R.string.automation_step_eep)
    QuickRoutineIcon.PLACE -> stringResource(R.string.automation_step_landmark)
    QuickRoutineIcon.TUNE -> stringResource(R.string.automation_step_graphics)
    QuickRoutineIcon.AUTO_AWESOME -> stringResource(R.string.automation_icon_custom)
}

const val TAB_ROUTINES = "routines"
const val TAB_AUTO_RULES = "auto_rules"
