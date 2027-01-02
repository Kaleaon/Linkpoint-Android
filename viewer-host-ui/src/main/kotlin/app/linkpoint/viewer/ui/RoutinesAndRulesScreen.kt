package app.linkpoint.viewer.ui

import android.nfc.NfcAdapter
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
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
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.mcp.AutomationBatteryThreshold
import app.linkpoint.core.mcp.AutomationCondition
import app.linkpoint.core.mcp.AutomationConditionMatchMode
import app.linkpoint.core.mcp.AutomationConditionType
import app.linkpoint.core.mcp.AutomationContactSetMatch
import app.linkpoint.core.mcp.AutomationCrowdThreshold
import app.linkpoint.core.mcp.AutomationMaturityMatcher
import app.linkpoint.core.mcp.AutomationRule
import app.linkpoint.core.mcp.AutomationScheduleWindow
import app.linkpoint.core.mcp.AutomationStepBuilders
import app.linkpoint.core.mcp.AutomationTriggerCategory
import app.linkpoint.core.mcp.AutomationTriggerType
import app.linkpoint.core.mcp.QuickRoutine
import app.linkpoint.core.mcp.QuickRoutineStatus
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.TeleportHistoryEntry
import app.linkpoint.core.tools.ContactSet
import app.linkpoint.core.tools.MapTiles
import app.linkpoint.core.tools.RegionRatingKind
import app.linkpoint.core.tools.ResolvedLandmark
import app.linkpoint.viewer.AutomationBannerState
import app.linkpoint.viewer.DefaultNfcAvailabilityChecker
import app.linkpoint.viewer.LauncherShortcutPublisher
import app.linkpoint.viewer.NfcAvailabilityChecker
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.SubViewEntry
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.ui.components.AdaptiveCardActionBar
import app.linkpoint.viewer.ui.components.AdaptiveCardActionStrategy
import app.linkpoint.viewer.ui.components.AdaptiveCardButtonAction
import app.linkpoint.viewer.ui.components.AdaptiveDialogArchetype
import app.linkpoint.viewer.ui.components.AdaptiveSheetArchetype
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.ResponsiveScreenContainer
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedAccordionSection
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
import app.linkpoint.viewer.ui.components.ThemedScreenHeader
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedSegmentedSubViewBar
import app.linkpoint.viewer.ui.components.ThemedSwitch
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.compactChromeAdaptiveVerticalScroll
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.viewer.world.HudTapMacro
import java.util.Locale
import java.util.UUID
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

/** Saved outfit option shown as a quick-pick chip in [RoutineBuilderSheet]. */
data class RoutineOutfitOption(
    val name: String,
    val folderUuid: String? = null,
)

/** Fraction of the resolved sheet max width the routine/rule studio forms use. */
fun routinesStudioFormWidthFraction(twoColumn: Boolean): Float = if (twoColumn) 0.75f else 1.0f

/** Cap the wide form before filling the remaining bounded width. Phones stay full-width. */
fun Modifier.routinesStudioFormWidth(maxWidth: Dp, twoColumn: Boolean): Modifier = if (twoColumn && maxWidth != Dp.Unspecified) {
    widthIn(max = maxWidth * routinesStudioFormWidthFraction(twoColumn)).fillMaxWidth()
} else {
    fillMaxWidth()
}

fun buildRoutineOutfitOptions(
    inventory: InventoryState,
    myOutfitsId: UUID?,
    locale: Locale = Locale.getDefault(),
): List<RoutineOutfitOption> {
    val nameComparator = LocaleFormatters.stringComparator(locale = locale)
    return inventory
        .collectPersonalOutfitsTree(myOutfitsId)
        .wearableOutfitFolders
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

fun buildRoutineLandmarkOptions(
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
    val outboundPackages by host.outboundBroadcastPackages.collectAsStateWithLifecycle()
    val outboundWebhooks by host.outboundWebhookEndpoints.collectAsStateWithLifecycle()

    val connState by host.session.state.collectAsStateWithLifecycle()
    val isConnected = connState == ConnectionState.CONNECTED
    val rlvaInventoryLocked = rememberRlvaInventoryLocked(host)
    val myOutfitsId = host.session.myOutfitsFolderId()
    LaunchedEffect(
        isConnected,
        rlvaInventoryLocked,
        myOutfitsId,
        myOutfitsId != null && myOutfitsId in inv.loaded,
    ) {
        if (!isConnected || rlvaInventoryLocked) return@LaunchedEffect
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
    val availableOutfits = remember(rlvaInventoryLocked, inv, myOutfitsId, activeLocaleTags, defaultLocale) {
        if (rlvaInventoryLocked) {
            emptyList()
        } else {
            buildRoutineOutfitOptions(
                inventory = inv,
                myOutfitsId = myOutfitsId,
                locale = defaultLocale,
            )
        }
    }
    val availableLandmarks = remember(
        rlvaInventoryLocked,
        favoriteLandmarks,
        allLandmarks,
        resolvedLandmarks,
        recentTeleportLocations,
        inv,
    ) {
        if (rlvaInventoryLocked) {
            emptyList()
        } else {
            buildRoutineLandmarkOptions(
                favoriteLandmarks = favoriteLandmarks,
                allLandmarks = allLandmarks,
                resolvedLandmarks = resolvedLandmarks,
                recentTeleportLocations = recentTeleportLocations,
                inventory = inv,
            )
        }
    }

    ThemedDialog(
        title = stringResource(ViewerResourceBridge.stringResByName("automation_studio_title")),
        onDismissRequest = onDismiss,
        showCloseButton = true,
        closeTestTag = "routines_rules_close_button",
        scrollableBody = false,
        compactBodyHeaderReserve = 180.dp * currentEffectiveFontScale().coerceAtLeast(1f),
        archetype = AdaptiveDialogArchetype.STANDARD,
        modifier = Modifier.testTag("routines_rules_dialog"),
    ) {
        RoutinesAndRulesContent(
            allRoutines = allRoutines,
            customRoutines = customRoutines,
            rules = rules,
            availableAoSetNames = aoProfile.sets.map { it.name },
            availableOutfits = availableOutfits,
            availableLandmarks = availableLandmarks,
            inventoryLockedByRlva = rlvaInventoryLocked,
            availableContactSets = contactSetState.sets,
            availableHudMacros = hudTapMacros,
            availableOutboundPackages = outboundPackages,
            availableOutboundWebhooks = outboundWebhooks,
            onTestOutboundBroadcast = host::sendTestOutboundBroadcast,
            onTestOutboundWebhook = host::sendTestOutboundWebhook,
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
            onSimulateRoutine = { routine -> host.simulateQuickRoutine(routine) },
            onSimulateRule = { rule, prev, sample -> host.simulateAutomationRule(rule, prev, sample) },
            showTopBar = false,
            host = host,
        )
    }
}

/**
 * Core stateful UI for **Routines & Rules** matching the approved mobile studio layout:
 * segmented `Routines` / `Auto Rules` bar, toggleable rule cards, custom routine CRUD & reorder,
 * parameterized step builder sheet, rule editor sheet, and pinned Stop/Undo banner.
 */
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
    inventoryLockedByRlva: Boolean = false,
    availableContactSets: List<ContactSet> = emptyList(),
    availableHudMacros: List<HudTapMacro> = emptyList(),
    availableOutboundPackages: List<app.linkpoint.core.mcp.OutboundPackageTarget> = emptyList(),
    availableOutboundWebhooks: List<app.linkpoint.core.mcp.OutboundWebhookEndpoint> = emptyList(),
    onTestOutboundBroadcast: (suspend (packageName: String, eventName: String, includeContext: Boolean, signWithHmac: Boolean) -> app.linkpoint.core.mcp.OutboundDeliveryResult)? = null,
    onTestOutboundWebhook: (suspend (endpointId: String, eventName: String, includeContext: Boolean, signWithHmac: Boolean) -> app.linkpoint.core.mcp.OutboundDeliveryResult)? = null,
    nfcAvailabilityChecker: NfcAvailabilityChecker = DefaultNfcAvailabilityChecker,
    onResetKillSwitch: (() -> Unit)? = null,
    onSimulateRoutine: ((QuickRoutine) -> app.linkpoint.core.mcp.RoutineSimulationReport)? = null,
    onSimulateRule: ((AutomationRule, app.linkpoint.core.mcp.AutomationContextSnapshot, app.linkpoint.core.mcp.AutomationContextSnapshot) -> app.linkpoint.core.mcp.AutomationRuleSimulationReport)? = null,
    initialImportRecipePayload: String? = null,
    host: ViewerHost? = null,
) {
    val cs = MaterialTheme.colorScheme
    val screenContext = LocalContext.current
    val nfcAvailable = remember(screenContext, nfcAvailabilityChecker) {
        nfcAvailabilityChecker.isNfcAvailable(screenContext)
    }
    var localSelectedTab by remember(initialTab) { mutableStateOf(initialTab) }
    val subViewSelections by remember(host) {
        host?.subViews?.activeSubViews
            ?: kotlinx.coroutines.flow.MutableStateFlow(emptyMap<String, String>())
    }.collectAsStateWithLifecycle()
    LaunchedEffect(host, initialTab) {
        host?.subViews?.select(ScreenSubViewRegistry.SCREEN_ROUTINES_AND_RULES, initialTab)
    }
    val selectedTab = if (host != null) {
        subViewSelections[ScreenSubViewRegistry.SCREEN_ROUTINES_AND_RULES] ?: initialTab
    } else {
        localSelectedTab
    }
    val onSelectTab: (String) -> Unit = { tabId ->
        if (host != null) {
            host.subViews.select(ScreenSubViewRegistry.SCREEN_ROUTINES_AND_RULES, tabId)
        } else {
            localSelectedTab = tabId
        }
    }
    val hostedInShell = host != null &&
        LocalShellHostedSubViewKey.current == ScreenSubViewRegistry.SCREEN_ROUTINES_AND_RULES
    var editingRoutine by remember { mutableStateOf<QuickRoutine?>(null) }
    var showRoutineBuilder by remember { mutableStateOf(false) }
    var editingRule by remember { mutableStateOf<AutomationRule?>(null) }
    var showRuleEditor by remember { mutableStateOf(false) }
    var pendingDeleteRoutine by remember { mutableStateOf<QuickRoutine?>(null) }
    var pendingDeleteRule by remember { mutableStateOf<AutomationRule?>(null) }
    var sharingRoutine by remember { mutableStateOf<QuickRoutine?>(null) }
    var showImportRecipeSheet by remember(initialImportRecipePayload) {
        mutableStateOf(!initialImportRecipePayload.isNullOrBlank())
    }
    var simulatingRule by remember { mutableStateOf<AutomationRule?>(null) }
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
            nfcStatusMessage = screenContext.getString(ViewerResourceBridge.stringResByName("qr_nfc_error_disabled"))
            nfcWriteTargetRoutine = null
        } else {
            nfcStatusIsError = false
            nfcStatusMessage = null
            nfcWriteTargetRoutine = routine
        }
    }

    val routinesTabLabel = stringResource(UiComponentsR.string.automation_tab_routines)
    val autoRulesTabLabel = stringResource(UiComponentsR.string.automation_tab_auto_rules)
    val tabEntries = remember(autoRulesTabLabel, routinesTabLabel) {
        listOf(
            SubViewEntry(id = TAB_AUTO_RULES, label = autoRulesTabLabel),
            SubViewEntry(id = TAB_ROUTINES, label = routinesTabLabel),
        )
    }
    val running = routineStatus as? QuickRoutineStatus.Running

    ResponsiveScreenContainer(
        modifier = modifier.fillMaxWidth(),
        fillMaxHeight = false,
        contentModifier = Modifier.testTag("routines_rules_screen"),
        contentPadding = PaddingValues(),
    ) {
        val density = LocalLinkpointLook.current.densityTokens
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(density.cardPadding),
        ) {
            // Header row (+ New button always visible; back arrow when rendered standalone)
            val newButton: @Composable () -> Unit = {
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
                    contentPadding = PaddingValues(
                        horizontal = LocalLinkpointDensity.current.textButtonHorizontalPadding,
                        vertical = LocalLinkpointDensity.current.compactSpacing,
                    ),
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
                        text = stringResource(UiComponentsR.string.automation_new_button),
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (showTopBar) {
                ThemedScreenHeader(
                    title = stringResource(ViewerResourceBridge.stringResByName("automation_studio_title")),
                    onBack = onBack,
                    backContentDescription = stringResource(UiComponentsR.string.automation_back_cd),
                    backButtonTestTag = "routines_rules_back_button",
                    trailingActions = newButton,
                    applyDefaultContentPadding = false,
                    minHeight = 48.dp,
                    showContainerBackground = true,
                    showDivider = true,
                    showHeadDecorators = true,
                    compactOnNarrowOrLargeFont = false,
                )
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = stringResource(
                            if (selectedTab == TAB_ROUTINES) {
                                UiComponentsR.string.automation_routines_subtitle
                            } else {
                                UiComponentsR.string.automation_rules_subtitle
                            },
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    newButton()
                }
            }

            // Two-segment control: Auto Rules | Routines
            if (!hostedInShell) {
                ThemedSegmentedSubViewBar(
                    entries = tabEntries,
                    selectedId = selectedTab,
                    onSelect = onSelectTab,
                    hideOnLcars = false,
                    scrollable = false,
                    testTagProvider = { "automation_tab_${it.id}" },
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            if (killSwitchEngaged) {
                val killSwitchNotice = stringResource(ViewerResourceBridge.stringResByName("quick_routines_kill_switch_notice"))
                ThemedInlineStatusBanner(
                    message = killSwitchNotice,
                    tone = StatusBadgeTone.ERROR,
                    icon = null,
                    liveRegionMode = LiveRegionMode.Polite,
                    liveRegionAnnouncement = killSwitchNotice,
                    modifier = Modifier.testTag("automation_kill_switch_banner"),
                    trailingAction = if (onResetKillSwitch != null) {
                        {
                            ThemedButton(
                                onClick = onResetKillSwitch,
                                variant = ThemedButtonVariant.TEXT,
                                contentPadding = PaddingValues(horizontal = LocalLinkpointDensity.current.screenPadding, vertical = LocalLinkpointDensity.current.compactSpacing),
                                modifier = Modifier
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("automation_kill_switch_reset_button"),
                            ) {
                                Text(
                                    text = stringResource(ViewerResourceBridge.stringResByName("quick_routines_reset_kill_switch_button")),
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.SemiBold,
                                )
                            }
                        }
                    } else {
                        null
                    },
                )
            }

            // Scrollable tab content
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .compactChromeAdaptiveVerticalScroll(columnScope = this),
                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.cardStackSpacing),
            ) {
                if (selectedTab == TAB_AUTO_RULES) {
                    if (rules.isEmpty()) {
                        ThemedCard(modifier = Modifier.fillMaxWidth()) {
                            val contentCs = MaterialTheme.colorScheme
                            Column(
                                verticalArrangement = Arrangement.spacedBy(density.listSpacing),
                            ) {
                                Text(
                                    text = stringResource(UiComponentsR.string.automation_rules_empty_title),
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                )
                                Text(
                                    text = stringResource(UiComponentsR.string.automation_rules_empty_body),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = contentCs.onSurfaceVariant,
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
                                onSimulate = { simulatingRule = rule },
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
                    // Import Recipe action bar
                    ThemedButton(
                        onClick = { showImportRecipeSheet = true },
                        variant = ThemedButtonVariant.OUTLINED,
                        playInteractionSound = false,
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("automation_import_recipe_button"),
                    ) {
                        Icon(LinkpointIcons.Action.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                        Text(stringResource(UiComponentsR.string.automation_import_recipe_button))
                    }
                    // Custom routines first (editable, reorderable, deletable)
                    if (customRoutines.isNotEmpty()) {
                        ThemedSectionTitle(stringResource(UiComponentsR.string.automation_custom_routines_heading))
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
                                        screenContext.getString(UiComponentsR.string.automation_pin_shortcut_requested, displayName)
                                    } else {
                                        screenContext.getString(UiComponentsR.string.automation_pin_shortcut_unsupported)
                                    }
                                },
                                onEdit = {
                                    editingRoutine = routine
                                    showRoutineBuilder = true
                                },
                                onMoveUp = { onMoveCustomRoutine(routine.id, -1) },
                                onMoveDown = { onMoveCustomRoutine(routine.id, 1) },
                                onDelete = { pendingDeleteRoutine = routine },
                                onShare = { sharingRoutine = routine },
                            )
                        }
                        ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
                    }

                    // Built-in routines (runnable and duplicatable as custom)
                    val context = LocalContext.current
                    ThemedSectionTitle(stringResource(UiComponentsR.string.automation_builtin_routines_heading))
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
                                    context.getString(UiComponentsR.string.automation_pin_shortcut_requested, displayName)
                                } else {
                                    context.getString(UiComponentsR.string.automation_pin_shortcut_unsupported)
                                }
                            },
                            onEdit = {
                                // Duplicate built-in as a new custom routine
                                editingRoutine = routine.copy(
                                    id = "custom_${UUID.randomUUID().toString().take(8)}",
                                    name = context.getString(
                                        ViewerResourceBridge.stringResByName("automation_routine_copy_name"),
                                        LocalizedQuickRoutines.localizedName(context, routine),
                                    ),
                                    isBuiltIn = false,
                                )
                                showRoutineBuilder = true
                            },
                            onMoveUp = {},
                            onMoveDown = {},
                            onDelete = null,
                            onShare = { sharingRoutine = routine },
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
            RoutinesAndRulesPinnedStatusBanner(
                running = running,
                bannerState = bannerState,
                onStopRoutine = onStopRoutine,
                onUndoBanner = onUndoBanner,
                onDismissBanner = onDismissBanner,
            )
        }
    }

    RoutinesAndRulesOverlayHosts(
        showRoutineBuilder = showRoutineBuilder,
        editingRoutine = editingRoutine,
        availableAoSetNames = availableAoSetNames,
        availableOutfits = availableOutfits,
        availableLandmarks = availableLandmarks,
        inventoryLockedByRlva = inventoryLockedByRlva,
        availableHudMacros = availableHudMacros,
        availableOutboundPackages = availableOutboundPackages,
        availableOutboundWebhooks = availableOutboundWebhooks,
        onTestOutboundBroadcast = onTestOutboundBroadcast,
        onTestOutboundWebhook = onTestOutboundWebhook,
        onSimulateRoutine = onSimulateRoutine,
        onDismissRoutineBuilder = {
            showRoutineBuilder = false
            editingRoutine = null
        },
        onSaveRoutine = { routine ->
            onSaveRoutine(routine)
            showRoutineBuilder = false
            editingRoutine = null
        },
        sharingRoutine = sharingRoutine,
        onDismissShare = { sharingRoutine = null },
        showImportRecipeSheet = showImportRecipeSheet,
        initialImportRecipePayload = initialImportRecipePayload,
        onConfirmImportRecipe = { imported ->
            onSaveRoutine(imported)
            showImportRecipeSheet = false
        },
        onDismissImportRecipe = { showImportRecipeSheet = false },
        simulatingRule = simulatingRule,
        onSimulateRule = onSimulateRule,
        onDismissSimulateRule = { simulatingRule = null },
        showRuleEditor = showRuleEditor,
        editingRule = editingRule,
        allRoutines = allRoutines,
        availableContactSets = availableContactSets,
        onDismissRuleEditor = {
            showRuleEditor = false
            editingRule = null
        },
        onSaveRule = { rule ->
            onSaveRule(rule)
            showRuleEditor = false
            editingRule = null
        },
        pendingDeleteRoutine = pendingDeleteRoutine,
        onConfirmDeleteRoutine = { id ->
            onDeleteRoutine(id)
            pendingDeleteRoutine = null
        },
        onDismissDeleteRoutine = { pendingDeleteRoutine = null },
        pendingDeleteRule = pendingDeleteRule,
        onConfirmDeleteRule = { id ->
            onDeleteRule(id)
            pendingDeleteRule = null
        },
        onDismissDeleteRule = { pendingDeleteRule = null },
    )
}

@Composable
private fun RoutinesAndRulesPinnedStatusBanner(
    running: QuickRoutineStatus.Running?,
    bannerState: AutomationBannerState?,
    onStopRoutine: () -> Unit,
    onUndoBanner: () -> Unit,
    onDismissBanner: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    if (running != null) {
        val bannerContext = LocalContext.current
        val runningText = stringResource(
            ViewerResourceBridge.stringResByName("quick_routines_running_banner"),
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
        ThemedInlineStatusBanner(
            message = runningText,
            tone = StatusBadgeTone.PRIMARY,
            icon = null,
            textStyle = MaterialTheme.typography.bodyMedium,
            liveRegionAnnouncement = runningText,
            modifier = Modifier.testTag("routines_studio_running_banner"),
            trailingAction = {
                ThemedButton(
                    onClick = onStopRoutine,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = cs.errorContainer,
                        contentColor = cs.onErrorContainer,
                    ),
                    contentPadding = PaddingValues(horizontal = LocalLinkpointDensity.current.screenPadding, vertical = LocalLinkpointDensity.current.compactSpacing),
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("routines_studio_stop_button"),
                ) {
                    Text(stringResource(ViewerResourceBridge.stringResByName("quick_routines_stop_button")))
                }
            },
        )
    } else if (bannerState != null) {
        val bannerMessage = localizedAutomationBannerMessage(bannerState.event)
        val bannerActionLabel = localizedAutomationBannerActionLabel(bannerState)
        ThemedInlineStatusBanner(
            message = bannerMessage,
            tone = StatusBadgeTone.PRIMARY,
            icon = null,
            textStyle = MaterialTheme.typography.bodyMedium,
            liveRegionAnnouncement = bannerMessage,
            modifier = Modifier.testTag("routines_studio_undo_banner"),
            trailingAction = {
                if (bannerState.canUndo && bannerActionLabel != null) {
                    ThemedButton(
                        onClick = onUndoBanner,
                        variant = ThemedButtonVariant.TEXT,
                        contentPadding = PaddingValues(horizontal = LocalLinkpointDensity.current.screenPadding, vertical = LocalLinkpointDensity.current.compactSpacing),
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("routines_studio_undo_button"),
                    ) {
                        Text(
                            text = bannerActionLabel,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                } else {
                    ThemedButton(
                        onClick = onDismissBanner,
                        variant = ThemedButtonVariant.TEXT,
                        contentPadding = PaddingValues(horizontal = LocalLinkpointDensity.current.screenPadding, vertical = LocalLinkpointDensity.current.compactSpacing),
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("routines_studio_dismiss_button"),
                    ) {
                        Text(stringResource(ViewerResourceBridge.stringResByName("quick_routines_dismiss_button")))
                    }
                }
            },
        )
    }
}

@Composable
private fun RoutinesAndRulesOverlayHosts(
    showRoutineBuilder: Boolean,
    editingRoutine: QuickRoutine?,
    availableAoSetNames: List<String>,
    availableOutfits: List<RoutineOutfitOption>,
    availableLandmarks: List<RoutineLandmarkOption>,
    inventoryLockedByRlva: Boolean,
    availableHudMacros: List<HudTapMacro>,
    availableOutboundPackages: List<app.linkpoint.core.mcp.OutboundPackageTarget>,
    availableOutboundWebhooks: List<app.linkpoint.core.mcp.OutboundWebhookEndpoint>,
    onTestOutboundBroadcast: (suspend (packageName: String, eventName: String, includeContext: Boolean, signWithHmac: Boolean) -> app.linkpoint.core.mcp.OutboundDeliveryResult)?,
    onTestOutboundWebhook: (suspend (endpointId: String, eventName: String, includeContext: Boolean, signWithHmac: Boolean) -> app.linkpoint.core.mcp.OutboundDeliveryResult)?,
    onSimulateRoutine: ((QuickRoutine) -> app.linkpoint.core.mcp.RoutineSimulationReport)?,
    onDismissRoutineBuilder: () -> Unit,
    onSaveRoutine: (QuickRoutine) -> Unit,
    sharingRoutine: QuickRoutine?,
    onDismissShare: () -> Unit,
    showImportRecipeSheet: Boolean,
    initialImportRecipePayload: String?,
    onConfirmImportRecipe: (QuickRoutine) -> Unit,
    onDismissImportRecipe: () -> Unit,
    simulatingRule: AutomationRule?,
    onSimulateRule: ((AutomationRule, app.linkpoint.core.mcp.AutomationContextSnapshot, app.linkpoint.core.mcp.AutomationContextSnapshot) -> app.linkpoint.core.mcp.AutomationRuleSimulationReport)?,
    onDismissSimulateRule: () -> Unit,
    showRuleEditor: Boolean,
    editingRule: AutomationRule?,
    allRoutines: List<QuickRoutine>,
    availableContactSets: List<ContactSet>,
    onDismissRuleEditor: () -> Unit,
    onSaveRule: (AutomationRule) -> Unit,
    pendingDeleteRoutine: QuickRoutine?,
    onConfirmDeleteRoutine: (String) -> Unit,
    onDismissDeleteRoutine: () -> Unit,
    pendingDeleteRule: AutomationRule?,
    onConfirmDeleteRule: (String) -> Unit,
    onDismissDeleteRule: () -> Unit,
) {
    if (showRoutineBuilder) {
        RoutineBuilderSheet(
            initialRoutine = editingRoutine,
            availableAoSetNames = availableAoSetNames,
            availableOutfits = availableOutfits,
            availableLandmarks = availableLandmarks,
            inventoryLockedByRlva = inventoryLockedByRlva,
            availableHudMacros = availableHudMacros,
            availableOutboundPackages = availableOutboundPackages,
            availableOutboundWebhooks = availableOutboundWebhooks,
            onTestOutboundBroadcast = onTestOutboundBroadcast,
            onTestOutboundWebhook = onTestOutboundWebhook,
            onSimulateRoutine = onSimulateRoutine,
            onDismiss = onDismissRoutineBuilder,
            onSave = onSaveRoutine,
        )
    }

    sharingRoutine?.let { target ->
        RoutineRecipeShareSheet(
            routine = target,
            onDismiss = onDismissShare,
        )
    }

    if (showImportRecipeSheet) {
        RoutineRecipeImportSheet(
            initialPayload = initialImportRecipePayload.orEmpty(),
            availableOutfits = availableOutfits.map { it.name },
            availableAoSets = availableAoSetNames,
            onSimulateRoutine = onSimulateRoutine,
            onConfirmImport = onConfirmImportRecipe,
            onDismiss = onDismissImportRecipe,
        )
    }

    if (simulatingRule != null) {
        val effectiveSimulateRule = onSimulateRule ?: { rule, _, _ ->
            val boundRoutine = allRoutines.firstOrNull { it.id == rule.routineId }
            app.linkpoint.core.mcp.AutomationRuleSimulationReport(
                rule = rule,
                outcome = if (boundRoutine != null) {
                    app.linkpoint.core.mcp.AutomationRuleSimulationOutcome.WOULD_FIRE
                } else {
                    app.linkpoint.core.mcp.AutomationRuleSimulationOutcome.BLOCKED
                },
                triggerMatched = true,
                triggerSummary = rule.triggerType.name,
                gridScopeMatched = true,
                guardConditionsMatched = true,
                conditionResults = emptyList(),
                hysteresisLatched = false,
                cooldownActive = false,
                cooldownRemainingMs = 0L,
                teleportLoopBlocked = false,
                disallowedToolName = null,
                killSwitchEngaged = false,
                routineMissing = boundRoutine == null,
                routineReport = null,
                blockingReasons = if (boundRoutine == null) listOf("Bound routine not found") else emptyList(),
                summary = if (boundRoutine != null) {
                    "Offline dry-run ready · Zero live actions"
                } else {
                    "Bound routine not found"
                },
            )
        }
        AutomationRuleDryRunSheet(
            rule = simulatingRule,
            activeGridScope = simulatingRule.gridScope,
            onSimulateRule = effectiveSimulateRule,
            onDismiss = onDismissSimulateRule,
        )
    }

    if (showRuleEditor) {
        AutomationRuleEditorSheet(
            initialRule = editingRule,
            allRoutines = allRoutines,
            availableContactSets = availableContactSets,
            onDismiss = onDismissRuleEditor,
            onSave = onSaveRule,
        )
    }

    pendingDeleteRoutine?.let { target ->
        AutomationDeleteConfirmDialog(
            title = stringResource(UiComponentsR.string.automation_delete_routine_title),
            body = stringResource(UiComponentsR.string.automation_delete_routine_body, target.name),
            confirmTag = "automation_confirm_delete_routine",
            onConfirm = { onConfirmDeleteRoutine(target.id) },
            onDismiss = onDismissDeleteRoutine,
        )
    }

    pendingDeleteRule?.let { target ->
        AutomationDeleteConfirmDialog(
            title = stringResource(UiComponentsR.string.automation_delete_rule_title),
            body = stringResource(UiComponentsR.string.automation_delete_rule_body, target.name),
            confirmTag = "automation_confirm_delete_rule",
            onConfirm = { onConfirmDeleteRule(target.id) },
            onDismiss = onDismissDeleteRule,
        )
    }
}

@Composable
private fun AutomationDeleteConfirmDialog(
    title: String,
    body: String,
    confirmTag: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    ThemedAlertDialog(
        onDismissRequest = onDismiss,
        title = title,
        text = { Text(body) },
        confirmButton = {
            ThemedButton(
                onClick = onConfirm,
                colors = ButtonDefaults.buttonColors(
                    containerColor = cs.errorContainer,
                    contentColor = cs.onErrorContainer,
                ),
                modifier = Modifier.testTag(confirmTag),
            ) {
                Text(stringResource(UiComponentsR.string.automation_delete_button))
            }
        },
        dismissButton = {
            ThemedButton(
                onClick = onDismiss,
                variant = ThemedButtonVariant.TEXT,
            ) {
                Text(stringResource(ViewerResourceBridge.stringResByName("automation_cancel_button")))
            }
        },
    )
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

val CROWD_HIGH_PRESETS = listOf(10, 20, 35)
val CROWD_LOW_PRESETS = listOf(3, 5, 10)
private val GUARD_COMPOSER_TYPES = listOf(
    AutomationConditionType.ON_BATTERY,
    AutomationConditionType.CHARGING,
    AutomationConditionType.BATTERY_BELOW,
    AutomationConditionType.BATTERY_AT_LEAST,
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
    AutomationTriggerType.BATTERY_BELOW -> AutomationBatteryThreshold.DEFAULT_BELOW_PERCENT.toString()
    AutomationTriggerType.BATTERY_AT_LEAST -> AutomationBatteryThreshold.DEFAULT_AT_LEAST_PERCENT.toString()
    else -> ""
}

private fun defaultMatchValueForCondition(type: AutomationConditionType): String = when (type) {
    AutomationConditionType.LOCAL_SCHEDULE -> AutomationScheduleWindow.DEFAULT_ENCODED
    AutomationConditionType.REGION_MATURITY -> "${RegionRatingKind.MODERATE.name},${RegionRatingKind.ADULT.name}"
    AutomationConditionType.CROWD_AT_LEAST -> AutomationCrowdThreshold.DEFAULT_HIGH_THRESHOLD.toString()
    AutomationConditionType.CROWD_AT_MOST -> AutomationCrowdThreshold.DEFAULT_LOW_THRESHOLD.toString()
    AutomationConditionType.BATTERY_BELOW -> AutomationBatteryThreshold.DEFAULT_BELOW_PERCENT.toString()
    AutomationConditionType.BATTERY_AT_LEAST -> AutomationBatteryThreshold.DEFAULT_AT_LEAST_PERCENT.toString()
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
    var mirrorToOutboundBridge by remember(initialRule) {
        mutableStateOf(initialRule?.mirrorToOutboundBridge ?: false)
    }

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
        name.isBlank() && selectedRoutine == null -> stringResource(UiComponentsR.string.automation_save_hint_rule_name_and_routine)
        name.isBlank() -> stringResource(UiComponentsR.string.automation_save_hint_rule_name)
        selectedRoutine == null -> stringResource(UiComponentsR.string.automation_save_hint_rule_routine)
        blockedByLoopGuard -> stringResource(UiComponentsR.string.automation_save_hint_rule_loop_guard)
        scheduleTriggerInvalid -> stringResource(UiComponentsR.string.automation_schedule_invalid_hint)
        else -> stringResource(UiComponentsR.string.automation_save_hint_rule_custom_timing)
    }

    val locCatLabel = stringResource(UiComponentsR.string.automation_trigger_cat_location)
    val socialCatLabel = stringResource(UiComponentsR.string.automation_trigger_cat_social)
    val deviceCatLabel = stringResource(UiComponentsR.string.automation_trigger_cat_device)
    val scheduleCatLabel = stringResource(UiComponentsR.string.automation_trigger_cat_schedule)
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
                UiComponentsR.string.automation_rule_editor_new_title
            } else {
                UiComponentsR.string.automation_rule_editor_edit_title
            },
        ),
        scrollableBody = true,
        modifier = Modifier.testTag("rule_editor_sheet"),
        archetype = AdaptiveSheetArchetype.CONTENT_READER,
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = LocalLinkpointDensity.current.sectionSpacing),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            ThemedTextField(
                value = name,
                onValueChange = { name = it.take(64) },
                label = { Text(stringResource(UiComponentsR.string.automation_rule_name_label)) },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("rule_editor_name_input"),
            )

            ThemedSectionTitle(stringResource(UiComponentsR.string.automation_trigger_section_title))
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

            // Guard conditions (Optional, collapsed by default)
            RuleGuardConditionsAccordion(
                conditions = conditions,
                conditionMatchMode = conditionMatchMode,
                showGuardComposer = showGuardComposer,
                draftGuardType = draftGuardType,
                draftGuardMatchValue = draftGuardMatchValue,
                guardEditorRevision = guardEditorRevision,
                availableContactSets = availableContactSets,
                onToggleMatchMode = {
                    conditionMatchMode = if (conditionMatchMode == AutomationConditionMatchMode.ALL) {
                        AutomationConditionMatchMode.ANY
                    } else {
                        AutomationConditionMatchMode.ALL
                    }
                },
                onRemoveCondition = { idx ->
                    conditions = conditions.filterIndexed { i, _ -> i != idx }
                },
                onSelectDraftGuardType = { condType ->
                    draftGuardType = condType
                    draftGuardMatchValue = defaultMatchValueForCondition(condType)
                    guardEditorRevision += 1
                },
                onDraftGuardMatchValueChange = { draftGuardMatchValue = it },
                onCancelAddGuard = { showGuardComposer = false },
                onConfirmAddGuard = {
                    val nextCondition = AutomationCondition(
                        type = draftGuardType,
                        matchValue = draftGuardMatchValue.trim(),
                    ).sanitized()
                    conditions = (conditions + nextCondition).take(AutomationRule.MAX_CONDITIONS)
                    showGuardComposer = false
                },
                onStartAddGuard = {
                    draftGuardType = AutomationConditionType.LOCAL_SCHEDULE
                    draftGuardMatchValue = defaultMatchValueForCondition(AutomationConditionType.LOCAL_SCHEDULE)
                    guardEditorRevision += 1
                    showGuardComposer = true
                },
            )

            ThemedSectionTitle(stringResource(UiComponentsR.string.automation_target_routine_section_title))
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
                    message = stringResource(UiComponentsR.string.automation_teleport_loop_guard_warning),
                    tone = StatusBadgeTone.ERROR,
                    liveRegionMode = LiveRegionMode.Assertive,
                    modifier = Modifier.testTag("rule_teleport_loop_warning"),
                )
            }

            RuleDebounceCooldownAccordion(
                triggerType = triggerType,
                debounceMs = debounceMs,
                debounceSec = debounceSec,
                isCustomDebounce = isCustomDebounce,
                showCustomDebounceInput = showCustomDebounceInput,
                customDebounceText = customDebounceText,
                customDebounceInvalid = customDebounceInvalid,
                cooldownMs = cooldownMs,
                cooldownSec = cooldownSec,
                isCustomCooldown = isCustomCooldown,
                showCustomCooldownInput = showCustomCooldownInput,
                customCooldownText = customCooldownText,
                customCooldownInvalid = customCooldownInvalid,
                onSelectDebouncePreset = { sec ->
                    debounceMs = sec * 1_000L
                    showCustomDebounceInput = false
                    customDebounceText = sec.toString()
                },
                onToggleCustomDebounce = {
                    if (!showCustomDebounceInput) {
                        customDebounceText = debounceSec.toString()
                    }
                    showCustomDebounceInput = !showCustomDebounceInput
                },
                onCustomDebounceTextChange = { raw ->
                    val digits = raw.filter { it.isDigit() }.take(4)
                    customDebounceText = digits
                    val parsed = digits.toIntOrNull()
                    if (parsed != null && parsed in MIN_DEBOUNCE_SEC..MAX_DEBOUNCE_SEC) {
                        debounceMs = parsed * 1_000L
                    }
                },
                onSelectCooldownPreset = { sec ->
                    cooldownMs = sec * 1_000L
                    showCustomCooldownInput = false
                    customCooldownText = sec.toString()
                },
                onToggleCustomCooldown = {
                    if (!showCustomCooldownInput) {
                        customCooldownText = cooldownSec.toString()
                    }
                    showCustomCooldownInput = !showCustomCooldownInput
                },
                onCustomCooldownTextChange = { raw ->
                    val digits = raw.filter { it.isDigit() }.take(4)
                    customCooldownText = digits
                    val parsed = digits.toIntOrNull()
                    if (parsed != null && parsed in MIN_COOLDOWN_SEC..MAX_COOLDOWN_SEC) {
                        cooldownMs = parsed * 1_000L
                    }
                },
            )

            val enabledLabel = stringResource(UiComponentsR.string.automation_rule_enabled_label)
            AdaptiveCompactEntityHeader(
                title = {
                    Text(
                        text = enabledLabel,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                },
                trailing = {
                    ThemedSwitch(
                        checked = enabled,
                        onCheckedChange = { enabled = it },
                        modifier = Modifier.semantics { contentDescription = enabledLabel },
                    )
                },
            )

            app.linkpoint.viewer.ui.components.ThemedSwitchRow(
                title = stringResource(UiComponentsR.string.automation_rule_mirror_outbound_label),
                summary = stringResource(UiComponentsR.string.automation_rule_mirror_outbound_summary),
                checked = mirrorToOutboundBridge,
                onCheckedChange = { mirrorToOutboundBridge = it },
                modifier = Modifier.testTag("rule_editor_mirror_outbound_switch"),
            )

            val defaultAutoRuleName = stringResource(UiComponentsR.string.settings_automation_default_rule_name)
            AdaptiveCardActionBar(
                actions = listOf(
                    AdaptiveCardButtonAction(
                        label = stringResource(ViewerResourceBridge.stringResByName("automation_cancel_button")),
                        onClick = onDismiss,
                        variant = ThemedButtonVariant.OUTLINED,
                    ),
                    AdaptiveCardButtonAction(
                        label = stringResource(ViewerResourceBridge.stringResByName("automation_save_button")),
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
                                    mirrorToOutboundBridge = mirrorToOutboundBridge,
                                ),
                            )
                        },
                        enabled = canSaveRule,
                        testTag = "rule_editor_save_button",
                    ),
                ),
                strategy = AdaptiveCardActionStrategy.STACKED_ROWS,
                horizontalSpacing = LocalLinkpointLook.current.densityTokens.listSpacing,
                verticalSpacing = LocalLinkpointLook.current.densityTokens.listSpacing,
            )
            if (ruleSaveHint != null) {
                Text(
                    text = ruleSaveHint,
                    style = MaterialTheme.typography.bodySmall,
                    color = contentCs.onSurfaceVariant,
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
private fun RuleGuardConditionsAccordion(
    conditions: List<AutomationCondition>,
    conditionMatchMode: AutomationConditionMatchMode,
    showGuardComposer: Boolean,
    draftGuardType: AutomationConditionType,
    draftGuardMatchValue: String,
    guardEditorRevision: Int,
    availableContactSets: List<ContactSet>,
    onToggleMatchMode: () -> Unit,
    onRemoveCondition: (Int) -> Unit,
    onSelectDraftGuardType: (AutomationConditionType) -> Unit,
    onDraftGuardMatchValueChange: (String) -> Unit,
    onCancelAddGuard: () -> Unit,
    onConfirmAddGuard: () -> Unit,
    onStartAddGuard: () -> Unit,
) {
    val contentCs = MaterialTheme.colorScheme
    var expanded by rememberSaveable {
        mutableStateOf(isRoutinesAndRulesSectionDefaultExpanded(RoutinesAndRulesSectionIds.RULE_GUARD_CONDITIONS))
    }
    ThemedAccordionSection(
        title = stringResource(UiComponentsR.string.automation_guards_section_title),
        expanded = expanded,
        onToggle = { expanded = !expanded },
        modifier = Modifier.testTag("rule_guard_conditions_accordion_header"),
        containerModifier = Modifier.testTag("rule_guards_card"),
        count = conditions.size.takeIf { it > 0 },
        hasActiveOverride = conditions.isNotEmpty() || conditionMatchMode != AutomationConditionMatchMode.ALL,
        activeBadgeTestTag = "rule_guard_conditions_accordion_override_badge",
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.End,
            ) {
                ThemedChip(
                    selected = conditionMatchMode == AutomationConditionMatchMode.ANY,
                    onClick = onToggleMatchMode,
                    label = {
                        Text(
                            stringResource(
                                if (conditionMatchMode == AutomationConditionMatchMode.ALL) {
                                    UiComponentsR.string.automation_guards_match_all
                                } else {
                                    UiComponentsR.string.automation_guards_match_any
                                },
                            ),
                        )
                    },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("rule_guard_match_mode_toggle"),
                )
            }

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
                        color = contentCs.onSurface,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    ThemedIconButton(
                        onClick = { onRemoveCondition(idx) },
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .testTag("rule_guard_remove_$idx"),
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.Action.Close,
                            contentDescription = stringResource(UiComponentsR.string.automation_guards_remove_cd),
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
                                onClick = { onSelectDraftGuardType(condType) },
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
                        onMatchValueChange = onDraftGuardMatchValueChange,
                        availableContactSets = availableContactSets,
                        editorKey = Pair(draftGuardType, guardEditorRevision),
                    )

                    val draftGuardValid = draftGuardType != AutomationConditionType.LOCAL_SCHEDULE ||
                        AutomationScheduleWindow.parse(draftGuardMatchValue) != null

                    AdaptiveCardActionBar(
                        actions = listOf(
                            AdaptiveCardButtonAction(
                                label = stringResource(ViewerResourceBridge.stringResByName("automation_cancel_button")),
                                onClick = onCancelAddGuard,
                                variant = ThemedButtonVariant.OUTLINED,
                                testTag = "rule_guard_cancel_add",
                            ),
                            AdaptiveCardButtonAction(
                                label = stringResource(UiComponentsR.string.automation_guards_confirm_add),
                                onClick = onConfirmAddGuard,
                                enabled = draftGuardValid && conditions.size < AutomationRule.MAX_CONDITIONS,
                                testTag = "rule_guard_confirm_add",
                            ),
                        ),
                        strategy = AdaptiveCardActionStrategy.STACKED_ROWS,
                        horizontalSpacing = LocalLinkpointLook.current.densityTokens.listSpacing,
                        verticalSpacing = LocalLinkpointLook.current.densityTokens.listSpacing,
                    )
                }
            } else if (conditions.size < AutomationRule.MAX_CONDITIONS) {
                ThemedButton(
                    onClick = onStartAddGuard,
                    variant = ThemedButtonVariant.OUTLINED,
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("rule_guard_add_button"),
                ) {
                    Text(
                        text = stringResource(UiComponentsR.string.automation_guards_add_button),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Text(
                    text = stringResource(UiComponentsR.string.automation_guards_helper_caption),
                    style = MaterialTheme.typography.bodySmall,
                    color = contentCs.onSurfaceVariant,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}

@Composable
private fun RuleDebounceCooldownAccordion(
    triggerType: AutomationTriggerType,
    debounceMs: Long,
    debounceSec: Int,
    isCustomDebounce: Boolean,
    showCustomDebounceInput: Boolean,
    customDebounceText: String,
    customDebounceInvalid: Boolean,
    cooldownMs: Long,
    cooldownSec: Int,
    isCustomCooldown: Boolean,
    showCustomCooldownInput: Boolean,
    customCooldownText: String,
    customCooldownInvalid: Boolean,
    onSelectDebouncePreset: (Long) -> Unit,
    onToggleCustomDebounce: () -> Unit,
    onCustomDebounceTextChange: (String) -> Unit,
    onSelectCooldownPreset: (Long) -> Unit,
    onToggleCustomCooldown: () -> Unit,
    onCustomCooldownTextChange: (String) -> Unit,
) {
    val debounceTitle = stringResource(UiComponentsR.string.automation_debounce_section_title)
    val cooldownTitle = stringResource(UiComponentsR.string.automation_cooldown_section_title)
    var expanded by rememberSaveable {
        mutableStateOf(isRoutinesAndRulesSectionDefaultExpanded(RoutinesAndRulesSectionIds.RULE_DEBOUNCE_COOLDOWN))
    }
    ThemedAccordionSection(
        title = "$debounceTitle / $cooldownTitle",
        expanded = expanded,
        onToggle = { expanded = !expanded },
        modifier = Modifier.testTag("rule_debounce_cooldown_accordion_header"),
        containerModifier = Modifier.testTag("rule_debounce_cooldown_accordion"),
        hasActiveOverride = debounceMs != triggerType.defaultDebounceMs ||
            cooldownMs != AutomationTriggerType.DEFAULT_COOLDOWN_MS ||
            showCustomDebounceInput ||
            showCustomCooldownInput,
        activeBadgeTestTag = "rule_debounce_cooldown_accordion_override_badge",
    ) {
        ThemedSectionTitle(debounceTitle)
        ThemedFlowActionRow(
            horizontalSpacing = 6.dp,
        ) {
            for (sec in DEBOUNCE_PRESET_SECONDS) {
                val ms = sec * 1_000L
                ThemedChip(
                    selected = !showCustomDebounceInput && debounceMs == ms,
                    onClick = { onSelectDebouncePreset(sec) },
                    label = { Text(stringResource(UiComponentsR.string.automation_seconds_short, sec.toInt())) },
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                )
            }
            ThemedChip(
                selected = isCustomDebounce || showCustomDebounceInput,
                onClick = onToggleCustomDebounce,
                label = {
                    Text(
                        if (isCustomDebounce) {
                            stringResource(UiComponentsR.string.automation_custom_seconds_chip, debounceSec)
                        } else {
                            stringResource(UiComponentsR.string.automation_custom_chip)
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
                onValueChange = onCustomDebounceTextChange,
                label = {
                    Text(
                        stringResource(
                            UiComponentsR.string.automation_custom_debounce_label,
                            MIN_DEBOUNCE_SEC,
                            MAX_DEBOUNCE_SEC,
                        ),
                    )
                },
                isError = customDebounceInvalid,
                errorMessage = if (customDebounceInvalid) {
                    pluralStringResource(
                        UiComponentsR.plurals.automation_custom_range_error,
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

        ThemedSectionTitle(cooldownTitle)
        ThemedFlowActionRow(
            horizontalSpacing = 6.dp,
        ) {
            for (sec in COOLDOWN_PRESET_SECONDS) {
                val ms = sec * 1_000L
                ThemedChip(
                    selected = !showCustomCooldownInput && cooldownMs == ms,
                    onClick = { onSelectCooldownPreset(sec) },
                    label = { Text(stringResource(UiComponentsR.string.automation_seconds_short, sec.toInt())) },
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                )
            }
            ThemedChip(
                selected = isCustomCooldown || showCustomCooldownInput,
                onClick = onToggleCustomCooldown,
                label = {
                    Text(
                        if (isCustomCooldown) {
                            stringResource(UiComponentsR.string.automation_custom_seconds_chip, cooldownSec)
                        } else {
                            stringResource(UiComponentsR.string.automation_custom_chip)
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
                onValueChange = onCustomCooldownTextChange,
                label = {
                    Text(
                        stringResource(
                            UiComponentsR.string.automation_custom_cooldown_label,
                            MIN_COOLDOWN_SEC,
                            MAX_COOLDOWN_SEC,
                        ),
                    )
                },
                isError = customCooldownInvalid,
                errorMessage = if (customCooldownInvalid) {
                    pluralStringResource(
                        UiComponentsR.plurals.automation_custom_range_error,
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
    }
}

@Composable
fun MaturityTierPicker(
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
            text = stringResource(UiComponentsR.string.automation_maturity_tiers_label),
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
fun maturityTierLabel(tier: RegionRatingKind): String = LocalizedAutomationBanner.localizedRegionMaturity(LocalContext.current, tier)

@Composable
fun dayOfWeekShortLabel(isoDay: Int): String = when (isoDay) {
    1 -> stringResource(UiComponentsR.string.automation_day_mon)
    2 -> stringResource(UiComponentsR.string.automation_day_tue)
    3 -> stringResource(UiComponentsR.string.automation_day_wed)
    4 -> stringResource(UiComponentsR.string.automation_day_thu)
    5 -> stringResource(UiComponentsR.string.automation_day_fri)
    6 -> stringResource(UiComponentsR.string.automation_day_sat)
    else -> stringResource(UiComponentsR.string.automation_day_sun)
}

@Composable
fun formatScheduleSummary(raw: String): String {
    val window = AutomationScheduleWindow.parse(raw) ?: return raw
    val range = "${AutomationScheduleWindow.formatMinute(window.startMinuteOfDay)}–${AutomationScheduleWindow.formatMinute(window.endMinuteOfDay)}"
    if (window.daysOfWeek.isEmpty()) return range
    val daysText = window.daysOfWeek.sorted().map { dayOfWeekShortLabel(it) }.joinToString(", ")
    return "$range · $daysText"
}

@Composable
fun formatFriendTargetSummary(
    matchValue: String,
    availableContactSets: List<ContactSet>,
): String {
    val setId = AutomationContactSetMatch.extractContactSetId(matchValue)
    if (setId != null) {
        val resolvedName = availableContactSets.firstOrNull { it.id.equals(setId, ignoreCase = true) }?.name ?: setId
        return stringResource(UiComponentsR.string.automation_contact_set_prefix_label, resolvedName)
    }
    return matchValue.trim().ifBlank { stringResource(UiComponentsR.string.automation_friend_scope_any) }
}

@Composable
private fun conditionTypeLabel(type: AutomationConditionType): String = when (type) {
    AutomationConditionType.LOCAL_SCHEDULE -> stringResource(UiComponentsR.string.automation_cond_type_schedule)
    AutomationConditionType.REGION_MATURITY -> stringResource(UiComponentsR.string.automation_cond_type_maturity)
    AutomationConditionType.FRIEND_NEARBY -> stringResource(UiComponentsR.string.automation_cond_type_friend_nearby)
    AutomationConditionType.FRIEND_ONLINE -> stringResource(UiComponentsR.string.automation_cond_type_friend_online)
    AutomationConditionType.CROWD_AT_LEAST -> stringResource(UiComponentsR.string.automation_cond_type_crowd_at_least)
    AutomationConditionType.CROWD_AT_MOST -> stringResource(UiComponentsR.string.automation_cond_type_crowd_at_most)
    AutomationConditionType.BATTERY_BELOW -> stringResource(UiComponentsR.string.automation_trigger_battery_below)
    AutomationConditionType.BATTERY_AT_LEAST -> stringResource(UiComponentsR.string.automation_trigger_battery_at_least)
    AutomationConditionType.CHARGING -> stringResource(UiComponentsR.string.automation_cond_type_charging)
    AutomationConditionType.ON_BATTERY -> stringResource(UiComponentsR.string.automation_cond_type_on_battery)
    AutomationConditionType.BATTERY_SAVER_ACTIVE -> stringResource(UiComponentsR.string.automation_cond_type_battery_saver)
    AutomationConditionType.THERMAL_THROTTLE_ACTIVE -> stringResource(UiComponentsR.string.automation_trigger_thermal)
    AutomationConditionType.NETWORK_WIFI -> stringResource(ViewerResourceBridge.stringResByName("automation_cond_type_wifi"))
    AutomationConditionType.NETWORK_CELLULAR -> stringResource(UiComponentsR.string.automation_trigger_network_cellular)
    AutomationConditionType.BLUETOOTH_AUDIO_CONNECTED -> stringResource(UiComponentsR.string.automation_trigger_bt_connected)
    AutomationConditionType.REGION_NAME -> stringResource(UiComponentsR.string.automation_trigger_region)
    AutomationConditionType.PARCEL_NAME -> stringResource(UiComponentsR.string.automation_trigger_parcel)
}

@Composable
private fun triggerTypeLabel(type: AutomationTriggerType): String = when (type) {
    AutomationTriggerType.REGION_ENTER -> stringResource(UiComponentsR.string.automation_trigger_region)
    AutomationTriggerType.PARCEL_ENTER -> stringResource(UiComponentsR.string.automation_trigger_parcel)
    AutomationTriggerType.REGION_MATURITY_ENTER -> stringResource(UiComponentsR.string.automation_trigger_region_maturity)
    AutomationTriggerType.CROWD_COUNT_HIGH -> stringResource(UiComponentsR.string.automation_trigger_crowd_high)
    AutomationTriggerType.CROWD_COUNT_LOW -> stringResource(UiComponentsR.string.automation_trigger_crowd_low)
    AutomationTriggerType.FRIEND_NEARBY -> stringResource(UiComponentsR.string.automation_trigger_friend_nearby)
    AutomationTriggerType.FRIEND_ONLINE -> stringResource(UiComponentsR.string.automation_trigger_friend_online)
    AutomationTriggerType.SCHEDULE_WINDOW_START -> stringResource(UiComponentsR.string.automation_trigger_schedule)
    AutomationTriggerType.BATTERY_BELOW -> stringResource(UiComponentsR.string.automation_trigger_battery_below)
    AutomationTriggerType.BATTERY_AT_LEAST -> stringResource(UiComponentsR.string.automation_trigger_battery_at_least)
    AutomationTriggerType.CHARGER_CONNECTED -> stringResource(UiComponentsR.string.automation_trigger_charger_connected)
    AutomationTriggerType.CHARGER_DISCONNECTED -> stringResource(UiComponentsR.string.automation_trigger_charger_disconnected)
    AutomationTriggerType.BATTERY_SAVER -> stringResource(UiComponentsR.string.automation_trigger_battery)
    AutomationTriggerType.THERMAL_THROTTLE -> stringResource(UiComponentsR.string.automation_trigger_thermal)
    AutomationTriggerType.BATTERY_OR_THERMAL -> stringResource(UiComponentsR.string.automation_trigger_battery_thermal)
    AutomationTriggerType.APP_BACKGROUND -> stringResource(UiComponentsR.string.automation_trigger_background)
    AutomationTriggerType.BLUETOOTH_AUDIO_CONNECTED -> stringResource(UiComponentsR.string.automation_trigger_bt_connected)
    AutomationTriggerType.BLUETOOTH_AUDIO_DISCONNECTED -> stringResource(UiComponentsR.string.automation_trigger_bt_disconnected)
    AutomationTriggerType.NETWORK_WIFI -> stringResource(ViewerResourceBridge.stringResByName("automation_trigger_network_wifi"))
    AutomationTriggerType.NETWORK_CELLULAR -> stringResource(UiComponentsR.string.automation_trigger_network_cellular)
    AutomationTriggerType.CAR_MODE_CONNECTED -> stringResource(UiComponentsR.string.automation_trigger_car_connected)
    AutomationTriggerType.CAR_MODE_DISCONNECTED -> stringResource(UiComponentsR.string.automation_trigger_car_disconnected)
}

const val TAB_ROUTINES = "routines"
const val TAB_AUTO_RULES = "auto_rules"
