package app.linkpoint.viewer.ui

import androidx.annotation.StringRes
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.AttachMoney
import androidx.compose.material.icons.filled.CenterFocusStrong
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Gavel
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.TouchApp
import androidx.compose.material.icons.filled.ViewInAr
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.AutoPilotState
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.EstateAccessDeltaFlags
import app.linkpoint.core.model.Friend
import app.linkpoint.core.model.FriendRights
import app.linkpoint.core.model.NearbyAvatar
import app.linkpoint.core.model.PendingOffer
import app.linkpoint.core.scene.AreaSearchEngine
import app.linkpoint.core.scene.AreaSearchItem
import app.linkpoint.core.scene.AreaSearchQuery
import app.linkpoint.core.scene.AssetBlacklistType
import app.linkpoint.core.scene.AvatarComplexityReport
import app.linkpoint.core.scene.AvatarRenderOverride
import app.linkpoint.core.scene.CameraFocusTarget
import app.linkpoint.core.scene.MiniMapMarkColor
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.WorldBeacon
import app.linkpoint.core.tools.ContactSet
import app.linkpoint.core.tools.ContactSetState
import app.linkpoint.core.tools.ContactSets
import app.linkpoint.core.tools.ResolvedContactSetInfo
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.SubViewEntry
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.CardStyle
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.ContainerTone
import app.linkpoint.viewer.theme.LinkpointColors
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalCrtEffectsEnabled
import app.linkpoint.viewer.theme.LocalDecorativeMotionAllowed
import app.linkpoint.viewer.theme.LocalFocusRingShape
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LocalLinkpointMotion
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.RadarCrosshairStyle
import app.linkpoint.viewer.theme.RadarRingStyle
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.SegStyle
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.theme.hudOverlaySurface
import app.linkpoint.viewer.theme.subtleContainerTint
import app.linkpoint.viewer.ui.components.AccessibleControlsDefaults
import app.linkpoint.viewer.ui.components.AdaptiveSheetArchetype
import app.linkpoint.viewer.ui.components.AsyncActionFeedback
import app.linkpoint.viewer.ui.components.AutoPilotAnnouncementHelper
import app.linkpoint.viewer.ui.components.AutoPilotAnnouncementTracker
import app.linkpoint.viewer.ui.components.ConfirmDestructiveDialog
import app.linkpoint.viewer.ui.components.HapticEffect
import app.linkpoint.viewer.ui.components.LinkpointStateBlock
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.PIP_BOY_MIN_TOUCH_TARGET
import app.linkpoint.viewer.ui.components.PIP_BOY_SHOUT_RING_ALPHA
import app.linkpoint.viewer.ui.components.PIP_BOY_WHISPER_RING_ALPHA
import app.linkpoint.viewer.ui.components.PipBoyTerminalPromptPrefix
import app.linkpoint.viewer.ui.components.ResponsiveLazyColumn
import app.linkpoint.viewer.ui.components.ResponsiveScreenContainer
import app.linkpoint.viewer.ui.components.SEGMENTED_SUBVIEW_PANEL_SCROLL_THRESHOLD_DP
import app.linkpoint.viewer.ui.components.SafeListItem
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedBottomSheet
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedDropdownMenu
import app.linkpoint.viewer.ui.components.ThemedDropdownMenuItem
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedHudChip
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedSegmentedSubViewBar
import app.linkpoint.viewer.ui.components.ThemedStatusBadge
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.ThemedVerticalDivider
import app.linkpoint.viewer.ui.components.TransitionPoliteAnnouncer
import app.linkpoint.viewer.ui.components.UiInteractionSound
import app.linkpoint.viewer.ui.components.audioClickable
import app.linkpoint.viewer.ui.components.audioCombinedClickable
import app.linkpoint.viewer.ui.components.audioSelectable
import app.linkpoint.viewer.ui.components.autoPilotAnnouncementLabels
import app.linkpoint.viewer.ui.components.effectiveResponsiveMaxWidth
import app.linkpoint.viewer.ui.components.linkpointBringIntoViewOnFocus
import app.linkpoint.viewer.ui.components.linkpointFocusable
import app.linkpoint.viewer.ui.components.rememberFrozenOrderList
import app.linkpoint.viewer.ui.components.rememberHighContrastEnabled
import app.linkpoint.viewer.ui.components.rememberReducedMotionEnabled
import app.linkpoint.viewer.ui.components.resolvePipBoyRuntimeContrastTokens
import app.linkpoint.viewer.ui.components.worldTextInputFocus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale
import java.util.UUID
import kotlin.math.hypot

/** True when [friend] is online, not the local resident, and has granted map location permission. */
internal fun canLocateFriendOnMap(friend: Friend, selfId: UUID?): Boolean = friend.id != selfId && friend.online == true && (friend.rightsHas and FriendRights.MAP) != 0

internal enum class FriendSortOrder(@param:StringRes val labelRes: Int) {
    STATUS(R.string.social_people_friends_sort_status),
    NAME_ASC(R.string.social_people_friends_sort_name_asc),
    NAME_DESC(R.string.social_people_friends_sort_name_desc),
}

internal fun filterAndSortFriends(
    friends: List<Friend>,
    activePeopleSubView: String,
    searchQuery: String,
    sortOrder: FriendSortOrder,
    activeSet: ContactSet? = null,
    contactSetState: ContactSetState = ContactSetState.EMPTY,
    locale: Locale = Locale.getDefault(),
): List<Friend> {
    val statusFiltered = when (activePeopleSubView) {
        "online" -> friends.filter { it.online == true }
        "offline" -> friends.filter { it.online != true }
        else -> friends
    }
    val setFiltered = if (activeSet == null) {
        statusFiltered
    } else {
        val members = activeSet.memberIds.toHashSet()
        statusFiltered.filter { ContactSets.normalizeUuid(it.id) in members }
    }
    val normalizedQuery = searchQuery.trim()
    val queryFiltered = if (normalizedQuery.isEmpty()) {
        setFiltered
    } else {
        setFiltered.filter { friend ->
            val alias = ContactSets.aliasFor(contactSetState, friend.id)
            (friend.name?.contains(normalizedQuery, ignoreCase = true) == true) ||
                (alias?.contains(normalizedQuery, ignoreCase = true) == true) ||
                friend.id.toString().contains(normalizedQuery, ignoreCase = true)
        }
    }
    fun sortName(friend: Friend): String {
        val alias = ContactSets.aliasFor(contactSetState, friend.id)?.trim()?.takeIf { it.isNotEmpty() }
        return alias ?: friend.name?.trim().orEmpty()
    }
    val effectiveSortOrder = if (sortOrder == FriendSortOrder.STATUS && activeSet != null && !activeSet.sortByOnline) {
        FriendSortOrder.NAME_ASC
    } else {
        sortOrder
    }
    val nameComparator = LocaleFormatters.nullableBlankLastComparator(
        locale = locale,
        descending = effectiveSortOrder == FriendSortOrder.NAME_DESC,
    )
    val comparator = when (effectiveSortOrder) {
        FriendSortOrder.STATUS -> compareByDescending<Friend> { it.online == true }
            .thenComparator { a, b -> nameComparator.compare(sortName(a), sortName(b)) }
            .thenBy { it.id.toString() }

        FriendSortOrder.NAME_ASC,
        FriendSortOrder.NAME_DESC,
        -> Comparator<Friend> { a, b ->
            nameComparator.compare(sortName(a), sortName(b))
        }.thenBy { it.id.toString() }
    }
    return queryFiltered.sortedWith(comparator)
}

internal enum class RadarMarkerKind {
    FRIEND,
    BLOCKED,
    RESIDENT,
}

internal enum class RadarDistanceBand {
    WHISPER,
    CHAT,
    SHOUT,
    OUT_OF_RANGE,
}

@Composable
fun AutoPilotStatusBanner(
    autoPilot: AutoPilotState,
    onStop: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val tracker = remember { AutoPilotAnnouncementTracker() }
    var liveAnnouncement by remember { mutableStateOf("") }
    val snapshot = AutoPilotAnnouncementHelper.snapshotForAutoPilot(
        autoPilot,
        autoPilotAnnouncementLabels(),
    )
    LaunchedEffect(snapshot.key) {
        tracker.onTransition(snapshot)?.let { liveAnnouncement = it }
    }
    TransitionPoliteAnnouncer(
        announcement = liveAnnouncement,
        modifier = Modifier.testTag("autopilot_live_status"),
    )
    if (autoPilot is AutoPilotState.Idle) return
    val cs = MaterialTheme.colorScheme
    ThemedSurface(
        role = ThemedSurfaceRole.PANEL,
        shape = RectangleShape,
        modifier = modifier
            .fillMaxWidth()
            .testTag("autopilot_status_banner"),
        containerColor = cs.secondaryContainer,
        contentColor = cs.onSecondaryContainer,
        useDefaultBorder = false,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = LocalLinkpointDensity.current.screenPadding, vertical = LocalLinkpointDensity.current.compactSpacing),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                modifier = Modifier.weight(1f),
            ) {
                Icon(LinkpointIcons.Avatar.Walk, contentDescription = null, modifier = Modifier.size(18.dp))
                val label = when (autoPilot) {
                    is AutoPilotState.Following ->
                        stringResource(
                            R.string.autopilot_following_status,
                            autoPilot.targetName,
                            LocaleFormatters.formatMeters(autoPilot.distanceMeters),
                        )

                    is AutoPilotState.WalkingTo ->
                        stringResource(
                            R.string.autopilot_walking_status,
                            autoPilot.label,
                            LocaleFormatters.formatMeters(autoPilot.distanceMeters),
                        )

                    AutoPilotState.Idle -> ""
                }
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelLarge,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            ThemedButton(
                onClick = onStop,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("autopilot_stop_button"),
                variant = ThemedButtonVariant.TONAL,
            ) {
                Icon(Icons.Filled.Stop, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(LocalLinkpointDensity.current.microSpacing))
                Text(stringResource(R.string.social_people_stop))
            }
        }
    }
}

/** Five unified social sections hosted inside [PeopleHubScreen]. */
enum class PeopleHubTab(@param:androidx.annotation.StringRes val labelRes: Int) {
    FRIENDS(R.string.social_people_hub_tab_friends),
    NEARBY(R.string.social_people_hub_tab_nearby),
    GROUPS(R.string.social_people_hub_tab_groups),
    RECENT(R.string.social_people_hub_tab_recent),
    CONTACTS(R.string.social_people_hub_tab_contacts),
}

/**
 * Unified People hub uniting Friends, Nearby (Radar), Groups, Recent, and Contacts under one navigation
 * destination (phone `Tab.PEOPLE` and wide-screen `SplitCockpitPane.PEOPLE`).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PeopleHubScreen(host: ViewerHost) {
    val friends by host.session.friends.collectAsStateWithLifecycle()
    val nearby by host.session.nearby.collectAsStateWithLifecycle()
    val groups by host.session.groups.collectAsStateWithLifecycle()
    val recentPeople by host.session.recentPeople.collectAsStateWithLifecycle()
    val contacts by host.contacts.collectAsStateWithLifecycle()
    val offers by host.session.offers.collectAsStateWithLifecycle()
    val pendingFriendOfferCount = remember(offers) { offers.count { it is PendingOffer.Friend } }
    val unreadNotices by host.session.unreadNoticeCount.collectAsStateWithLifecycle()
    val autoPilot by host.session.autoPilot.collectAsStateWithLifecycle()
    val requestedSubTab by host.peopleHubTab.collectAsStateWithLifecycle()
    var selectedTab by rememberSaveable { mutableStateOf(PeopleHubTab.FRIENDS) }

    LaunchedEffect(requestedSubTab) {
        requestedSubTab?.let { target ->
            selectedTab = target
            host.peopleHubTab.value = null
        }
    }
    LaunchedEffect(selectedTab) {
        host.activePeopleHubTab.value = selectedTab.name
    }
    DisposableEffect(Unit) {
        onDispose { host.activePeopleHubTab.value = null }
    }

    val localizedLabels = PeopleHubTab.entries.map { stringResource(it.labelRes) }
    val hubEntries = remember(localizedLabels) {
        PeopleHubTab.entries.mapIndexed { idx, tab ->
            val label = localizedLabels[idx]
            SubViewEntry(
                id = tab.name.lowercase(),
                label = label,
                shortLabel = label.uppercase(),
                code = (idx + 1).toString().padStart(2, '0'),
            )
        }
    }

    val dockParentTabsAtBottom = shouldDockPeopleHubParentTabsAtBottom(
        navChrome = LocalLinkpointLayout.current.navChrome,
        useStartRail = LocalShellCompactHeightPolicy.current.useStartRail,
        inSplitPane = LocalInSplitCockpitPane.current,
    )
    val imeVisible = rememberImeVisible()
    val renderParentHubTabs: @Composable () -> Unit = {
        ThemedSegmentedSubViewBar(
            entries = hubEntries,
            selectedId = selectedTab.name.lowercase(),
            onSelect = { selectedId ->
                PeopleHubTab.entries.firstOrNull { it.name.equals(selectedId, ignoreCase = true) }?.let {
                    selectedTab = it
                }
            },
            scrollable = true,
            labelProvider = { entry ->
                val hubTab = PeopleHubTab.entries.firstOrNull { it.name.equals(entry.id, ignoreCase = true) }
                val countSuffix = when (hubTab) {
                    PeopleHubTab.FRIENDS -> if (friends.isNotEmpty()) " (${friends.size})" else ""
                    PeopleHubTab.NEARBY -> if (nearby.isNotEmpty()) " (${nearby.size})" else ""
                    PeopleHubTab.GROUPS -> if (groups.isNotEmpty()) " (${groups.size})" else ""
                    PeopleHubTab.RECENT -> if (recentPeople.isNotEmpty()) " (${recentPeople.size})" else ""
                    PeopleHubTab.CONTACTS -> if (contacts.isNotEmpty()) " (${contacts.size})" else ""
                    null -> ""
                }
                "${entry.label}$countSuffix"
            },
            badgeCountProvider = { entry ->
                when (entry.id) {
                    PeopleHubTab.FRIENDS.name.lowercase() -> pendingFriendOfferCount
                    PeopleHubTab.GROUPS.name.lowercase() -> unreadNotices
                    else -> 0
                }
            },
            badgeTagProvider = { entry ->
                when (entry.id) {
                    PeopleHubTab.FRIENDS.name.lowercase() -> "people_tab_friends_badge"
                    PeopleHubTab.GROUPS.name.lowercase() -> "people_tab_groups_badge"
                    else -> null
                }
            },
            testTagProvider = { entry -> "people_hub_tab_${entry.id}" },
        )
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .testTag("people_hub_screen"),
    ) {
        if (selectedTab != PeopleHubTab.NEARBY) {
            val autoPilotStoppedMessage =
                stringResource(R.string.world_chat_status_autopilot_stopped)
            AutoPilotStatusBanner(
                autoPilot = autoPilot,
                onStop = { host.session.stopAutoPilot(autoPilotStoppedMessage) },
            )
        }
        if (!dockParentTabsAtBottom) {
            renderParentHubTabs()
        }
        val saveableStateHolder = rememberSaveableStateHolder()
        Box(Modifier.weight(1f).fillMaxWidth()) {
            saveableStateHolder.SaveableStateProvider(selectedTab.name) {
                when (selectedTab) {
                    PeopleHubTab.FRIENDS -> FriendsScreen(host, showSubViewFilterBar = true)
                    PeopleHubTab.NEARBY -> RadarScreen(host, showSubViewFilterBar = true)
                    PeopleHubTab.GROUPS -> GroupsScreen(host, showSubViewFilterBar = true)
                    PeopleHubTab.RECENT -> RecentPeopleScreen(host)
                    PeopleHubTab.CONTACTS -> ContactsScreen(host, showSubViewFilterBar = true)
                }
            }
        }
        if (dockParentTabsAtBottom && !imeVisible) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("people_hub_pipboy_bottom_tabs"),
            ) {
                renderParentHubTabs()
            }
        }
    }
}

internal fun shouldDockPeopleHubParentTabsAtBottom(
    navChrome: NavChrome,
    useStartRail: Boolean,
    inSplitPane: Boolean = false,
): Boolean = navChrome == NavChrome.PIP_BOY && !useStartRail && !inSplitPane

internal fun peopleSubScreenFilterTabTag(screenKey: String, entryId: String): String = when (screenKey) {
    ScreenSubViewRegistry.SCREEN_PEOPLE -> "people_tab_$entryId"
    ScreenSubViewRegistry.SCREEN_RADAR -> "radar_tab_$entryId"
    ScreenSubViewRegistry.SCREEN_CONTACTS -> "contacts_tab_$entryId"
    else -> "subview_tab_${screenKey.lowercase()}_$entryId"
}

/**
 * Visually subordinate secondary child filter strip hosted inside People hub sub-screens
 * ([FriendsScreen], [RadarScreen], [GroupsScreen], and [ContactsScreen]) directly beneath the
 * anchored parent [PeopleHubTab] bar. Backed by [ViewerHost.subViews] so filter state, deep links,
 * and canonical test tags (`people_tab_*`, `radar_tab_*`, `subview_tab_groups_*`, `contacts_tab_*`)
 * stay intact.
 */
@Composable
internal fun PeopleSubScreenFilterStrip(
    host: ViewerHost,
    screenKey: String,
    modifier: Modifier = Modifier,
) {
    val entries = remember(screenKey) { host.subViews.entriesFor(screenKey) }
    if (entries.isEmpty()) return

    val subViewSelections by host.subViews.activeSubViews.collectAsStateWithLifecycle()
    val activeSubId = subViewSelections[screenKey] ?: entries.first().id
    val look = LocalLinkpointLook.current
    val cs = MaterialTheme.colorScheme
    val densityTokens = look.densityTokens
    val density = LocalDensity.current
    val adaptiveScroll = rememberShouldScrollCompactNavBar()
    var measuredWidthDp by remember { mutableStateOf<Dp?>(null) }
    val currentLocale = LocalConfiguration.current.locales.get(0) ?: Locale.getDefault()
    val isPivot = look.look.seg == SegStyle.PIVOT
    val isPipBoy = look.navChrome == NavChrome.PIP_BOY
    val pipBoyContrastTokens = if (isPipBoy) {
        val lp = LocalLinkpoint.current
        resolvePipBoyRuntimeContrastTokens(
            colorScheme = cs,
            isLight = lp.isLight,
            trackOutline = lp.trackOutline,
        )
    } else {
        null
    }
    val pipBoyRuleWidth = look.panelBorder?.width ?: 1.5.dp
    val trackColor = when {
        isPipBoy -> cs.surface
        isPivot -> Color.Transparent
        else -> cs.surfaceContainerLow
    }
    val trackBorder = when {
        isPipBoy -> look.borderStroke(
            color = pipBoyContrastTokens?.inactiveBorder ?: cs.primary,
            width = pipBoyRuleWidth,
        )

        isPivot -> null

        else -> look.borderStroke(
            color = cs.outlineVariant,
            width = look.controlBorderWidth,
        )
    }
    val selectedBg = if (isPipBoy) {
        cs.primary
    } else {
        cs.subtleContainerTint(ContainerTone.PRIMARY).compositeOver(trackColor)
    }
    val selectedFg = when {
        isPipBoy -> ColorContrast.ensureMinContrast(
            fg = cs.onPrimary,
            bg = selectedBg,
            minRatio = ColorContrast.WCAG_AA_TEXT,
        )

        isPivot -> look.segActiveContent

        else -> ColorContrast.ensureMinContrast(
            fg = cs.primary,
            bg = selectedBg,
            minRatio = ColorContrast.WCAG_AA_TEXT,
        )
    }
    val selectedBorderColor = if (isPipBoy) {
        cs.primary
    } else {
        ColorContrast.ensureMinContrast(
            fg = cs.primary.copy(alpha = 0.55f).compositeOver(trackColor),
            bg = trackColor,
            minRatio = ColorContrast.WCAG_AA_CHROME,
        )
    }
    val inactiveFg = if (isPivot && !isPipBoy) {
        look.segInactiveContent
    } else {
        ColorContrast.ensureMinContrast(
            fg = cs.onSurfaceVariant,
            bg = trackColor,
            minRatio = ColorContrast.WCAG_AA_TEXT,
        )
    }
    val trackShape = if (isPipBoy || isPivot) RectangleShape else look.segShape
    val segmentShape = if (isPipBoy || isPivot) RectangleShape else look.segShape

    ThemedSurface(
        modifier = modifier
            .fillMaxWidth()
            .padding(
                horizontal = densityTokens.listSpacing,
                vertical = 2.dp,
            )
            .testTag("people_subscreen_filter_strip_${screenKey.lowercase()}"),
        role = ThemedSurfaceRole.BADGE,
        shape = trackShape,
        containerColor = trackColor,
        border = trackBorder,
        useDefaultBorder = false,
        tonalElevation = 0.dp,
        shadowElevation = 0.dp,
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .onSizeChanged { size ->
                    measuredWidthDp = with(density) { size.width.toDp() }
                },
        ) {
            val useScroll = isPivot ||
                entries.size > 3 ||
                adaptiveScroll ||
                (measuredWidthDp?.let { it < SEGMENTED_SUBVIEW_PANEL_SCROLL_THRESHOLD_DP } ?: false)
            val scrollState = rememberScrollState()
            val rowInnerPadding = if (isPivot) 0.dp else 2.dp
            val rowModifier = if (useScroll) {
                Modifier
                    .fillMaxWidth()
                    .horizontalScroll(scrollState)
                    .selectableGroup()
                    .padding(rowInnerPadding)
            } else {
                Modifier
                    .fillMaxWidth()
                    .selectableGroup()
                    .padding(rowInnerPadding)
            }
            Row(
                modifier = rowModifier,
                horizontalArrangement = Arrangement.spacedBy(if (isPivot) densityTokens.listSpacing else densityTokens.microSpacing),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                entries.forEach { entry ->
                    val selected = entry.id == activeSubId
                    val rawLabel = entry.labelRes?.let { stringResource(it) } ?: entry.label
                    val baseLabel = when {
                        isPipBoy -> rawLabel.uppercase(currentLocale)
                        isPivot -> rawLabel.lowercase(currentLocale)
                        look.uppercaseLabels -> rawLabel.uppercase(currentLocale)
                        else -> rawLabel
                    }
                    val interactionSource = remember { MutableInteractionSource() }
                    val minTouchHeight = if (isPipBoy) {
                        densityTokens.minTouchTarget.coerceAtLeast(PIP_BOY_MIN_TOUCH_TARGET)
                    } else {
                        densityTokens.minTouchTarget
                    }
                    val itemBaseModifier = if (useScroll) {
                        Modifier
                            .defaultMinSize(minWidth = 72.dp, minHeight = minTouchHeight)
                            .linkpointBringIntoViewOnFocus()
                    } else {
                        Modifier
                            .weight(1f)
                            .defaultMinSize(minHeight = minTouchHeight)
                    }
                    val showSelectedChip = selected && (!isPivot || isPipBoy)
                    val pivotIndicatorModifier = if (selected && isPivot && !isPipBoy) {
                        Modifier.drawBehind {
                            val barPx = 2.dp.toPx()
                            drawRect(
                                color = selectedFg,
                                topLeft = Offset(0f, size.height - barPx),
                                size = Size(size.width, barPx),
                            )
                        }
                    } else {
                        Modifier
                    }
                    CompositionLocalProvider(LocalFocusRingShape provides segmentShape) {
                        ThemedSurface(
                            role = ThemedSurfaceRole.BADGE,
                            shape = segmentShape,
                            containerColor = if (showSelectedChip) selectedBg else Color.Transparent,
                            contentColor = if (selected) selectedFg else inactiveFg,
                            border = if (showSelectedChip) {
                                look.borderStroke(selectedBorderColor, if (isPipBoy) pipBoyRuleWidth else 1.dp)
                            } else {
                                null
                            },
                            useDefaultBorder = false,
                            applySurfaceTreatment = false,
                            tonalElevation = 0.dp,
                            shadowElevation = 0.dp,
                            modifier = itemBaseModifier
                                .clip(segmentShape)
                                .then(pivotIndicatorModifier)
                                .audioSelectable(
                                    selected = selected,
                                    interactionSource = interactionSource,
                                    indication = LocalIndication.current,
                                    role = Role.Tab,
                                    sound = UiInteractionSound.TAB_SWITCH,
                                    hapticEffect = if (isPipBoy) HapticEffect.SELECTION_TICK else null,
                                    onClick = { host.subViews.select(screenKey, entry.id) },
                                )
                                .testTag(peopleSubScreenFilterTabTag(screenKey, entry.id)),
                        ) {
                            Box(
                                modifier = Modifier
                                    .padding(horizontal = densityTokens.menuItemHorizontalPadding, vertical = densityTokens.compactSpacing),
                                contentAlignment = Alignment.Center,
                            ) {
                                val labelWeight = if (selected) {
                                    if (isPipBoy) FontWeight.Bold else FontWeight.SemiBold
                                } else {
                                    FontWeight.Medium
                                }
                                val labelLetterSpacing = if (isPipBoy) {
                                    0.8.sp
                                } else {
                                    MaterialTheme.typography.labelMedium.letterSpacing
                                }
                                val labelColor = if (selected) selectedFg else inactiveFg
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    if (isPipBoy && selected) {
                                        PipBoyTerminalPromptPrefix(
                                            glyph = "> ",
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = labelWeight,
                                            letterSpacing = labelLetterSpacing,
                                            color = labelColor,
                                            testTagValue = "${peopleSubScreenFilterTabTag(screenKey, entry.id)}_pipboy_prompt",
                                        )
                                    }
                                    Text(
                                        text = baseLabel,
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = labelWeight,
                                        letterSpacing = labelLetterSpacing,
                                        color = labelColor,
                                        maxLines = 1,
                                        softWrap = !useScroll,
                                        overflow = if (useScroll) TextOverflow.Clip else TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FriendsScreen(
    host: ViewerHost,
    showSubViewFilterBar: Boolean = false,
) {
    val sessionState by host.session.state.collectAsStateWithLifecycle()
    val isConnected = sessionState == ConnectionState.CONNECTED
    val friends by host.session.friends.collectAsStateWithLifecycle()
    val nearby by host.session.nearby.collectAsStateWithLifecycle()
    val region by host.session.region.collectAsStateWithLifecycle()
    val mapBlocks by host.session.mapBlocks.collectAsStateWithLifecycle()
    val friendLocations by host.session.friendLocations.collectAsStateWithLifecycle()
    val nearbyById = remember(nearby) { nearby.associateBy { it.id } }
    val offers by host.session.offers.collectAsStateWithLifecycle()
    val pendingFriendOffers = remember(offers) { offers.filterIsInstance<PendingOffer.Friend>() }
    val contacts by host.contacts.collectAsStateWithLifecycle()
    val contactSetState by host.contactSetState.collectAsStateWithLifecycle()
    val mutedIds by host.session.mutedIds.collectAsStateWithLifecycle()
    val activeRally by host.activeTeleportRally.collectAsStateWithLifecycle()
    var showRallySheet by remember { mutableStateOf(false) }
    var selectedFriendId by remember { mutableStateOf<UUID?>(null) }
    var selectedSetId by remember { mutableStateOf<String?>(null) }
    var showSetsManager by remember { mutableStateOf(false) }
    var confirmBatchTeleport by remember { mutableStateOf<PendingBatchTeleport?>(null) }
    var batchTeleportFeedback by remember { mutableStateOf<AsyncActionFeedback>(AsyncActionFeedback.Idle) }
    var conferenceSelectMode by remember { mutableStateOf(false) }
    var selectedConferenceIds by remember { mutableStateOf<Set<UUID>>(emptySet()) }
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var sortOrder by rememberSaveable { mutableStateOf(FriendSortOrder.STATUS) }
    var sortMenuExpanded by remember { mutableStateOf(false) }
    val subViewSelections by host.subViews.activeSubViews.collectAsStateWithLifecycle()
    val activePeopleSubView = subViewSelections[ScreenSubViewRegistry.SCREEN_PEOPLE] ?: "all"
    var confirmRemoveFriend by remember { mutableStateOf<Friend?>(null) }
    val activeSet = remember(contactSetState.sets, selectedSetId) {
        selectedSetId?.let { id -> contactSetState.sets.firstOrNull { it.id == id } }
    }
    LaunchedEffect(contactSetState.sets, selectedSetId) {
        if (selectedSetId != null && contactSetState.sets.none { it.id == selectedSetId }) {
            selectedSetId = null
        }
    }
    val selectedFriend = remember(friends, selectedFriendId) {
        selectedFriendId?.let { id -> friends.firstOrNull { it.id == id } }
    }
    LaunchedEffect(friends, selectedFriendId) {
        if (selectedFriendId != null && friends.none { it.id == selectedFriendId }) {
            selectedFriendId = null
        }
    }
    if (showSetsManager) {
        ContactSetsManagerSheet(
            sets = contactSetState.sets,
            friends = friends,
            onCreateSet = { name, colorArgb, notifyPresence, sortByOnline ->
                host.createContactSet(
                    name = name,
                    colorArgb = colorArgb,
                    notifyPresence = notifyPresence,
                    sortByOnline = sortByOnline,
                )
            },
            onUpdateSet = { setId, name, colorArgb, notifyPresence, sortByOnline ->
                host.updateContactSet(
                    setId = setId,
                    name = name,
                    colorArgb = colorArgb,
                    notifyPresence = notifyPresence,
                    sortByOnline = sortByOnline,
                )
            },
            onDeleteSet = { setId -> host.deleteContactSet(setId) },
            onSetMembers = { setId, memberIds -> host.setContactSetMembers(setId, memberIds) },
            onDismiss = { showSetsManager = false },
        )
    }
    FriendsTeleportRallyOverlays(
        host = host,
        sessionState = sessionState,
        contactSetState = contactSetState,
        mutedIds = mutedIds,
        pendingBatchTeleport = confirmBatchTeleport,
        activeRally = activeRally,
        showRallySheet = showRallySheet,
        onClearPendingBatchTeleport = { confirmBatchTeleport = null },
        onClearSelectionMode = {
            conferenceSelectMode = false
            selectedConferenceIds = emptySet()
        },
        onBatchTeleportFeedback = { batchTeleportFeedback = it },
        onCloseRallySheet = { showRallySheet = false },
    )
    confirmRemoveFriend?.let { friend ->
        RemoveFriendConfirmationDialog(
            friendName = friend.name,
            isConnected = isConnected,
            onConfirmRemove = {
                if (runConnectedSessionAction(host.session) {
                        host.session.removeFriend(friend.id)
                    }
                ) {
                    if (selectedFriendId == friend.id) selectedFriendId = null
                    confirmRemoveFriend = null
                }
            },
            onDismiss = { confirmRemoveFriend = null },
        )
    }

    var pendingQuickFriendTp by remember { mutableStateOf<PendingTeleportPrompt?>(null) }
    HostTeleportPromptDispatcher(host, pendingQuickFriendTp) { pendingQuickFriendTp = null }

    val friendDetailContent: @Composable (Friend, () -> Unit, Modifier) -> Unit = { f, onClose, panelModifier ->
        FriendDetailSheetContent(
            host = host,
            friend = f,
            isConnected = isConnected,
            contacts = contacts,
            contactSetState = contactSetState,
            mutedIds = mutedIds,
            onClose = onClose,
            onOpenProfile = { id, name -> host.openProfile(id, name) },
            onRequestRemoveFriend = { confirmRemoveFriend = it },
            onOpenSetsManager = { showSetsManager = true },
            modifier = panelModifier,
        )
    }

    val windowLayoutClass = LocalWindowLayoutClass.current
    val splitSelection = LocalNonWorldSplitSelection.current
    Column(Modifier.fillMaxSize()) {
        if (showSubViewFilterBar) {
            PeopleSubScreenFilterStrip(
                host = host,
                screenKey = ScreenSubViewRegistry.SCREEN_PEOPLE,
            )
        }
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
            val isExpanded = windowLayoutClass.canUseInternalTwoPaneSplit(maxWidth, splitSelection)
            val cs = MaterialTheme.colorScheme
            val friendListColumn: @Composable (Modifier) -> Unit = { listMod ->
                val activeLocaleTags = LocalConfiguration.current.locales.toLanguageTags()
                val defaultLocale = Locale.getDefault()
                val visibleFriends = remember(friends, activePeopleSubView, searchQuery, sortOrder, activeSet, contactSetState, activeLocaleTags, defaultLocale) {
                    filterAndSortFriends(
                        friends = friends,
                        activePeopleSubView = activePeopleSubView,
                        searchQuery = searchQuery,
                        sortOrder = sortOrder,
                        activeSet = activeSet,
                        contactSetState = contactSetState,
                        locale = defaultLocale,
                    )
                }
                val remoteLocatableFriendIds = remember(visibleFriends, nearbyById, host.session.selfId) {
                    visibleFriends.mapNotNull { friend ->
                        if (canLocateFriendOnMap(friend, host.session.selfId) && friend.id !in nearbyById) {
                            friend.id
                        } else {
                            null
                        }
                    }
                }
                LaunchedEffect(isConnected, remoteLocatableFriendIds) {
                    if (isConnected && remoteLocatableFriendIds.isNotEmpty()) {
                        var remaining = remoteLocatableFriendIds.size
                        while (remaining > 0) {
                            val sent = host.session.requestFriendLocations(remoteLocatableFriendIds)
                            if (sent <= 0) break
                            remaining -= sent
                            if (sent < ViewerSession.AUTO_FIND_AGENT_MAX_BATCH_SIZE || remaining <= 0) break
                            delay(ViewerSession.AUTO_FIND_AGENT_MIN_BATCH_INTERVAL_MS)
                        }
                    }
                }
                val look = LocalLinkpointLook.current
                Column(listMod) {
                    Box(
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                        contentAlignment = Alignment.TopCenter,
                    ) {
                        LazyColumn(
                            modifier = Modifier
                                .widthIn(max = effectiveResponsiveMaxWidth(maxWidth = 760.dp, lookMeasure = look.measure))
                                .fillMaxSize()
                                .testTag("friends_list"),
                            contentPadding = PaddingValues(bottom = LocalLinkpointDensity.current.menuItemVerticalPadding).withAddedBottom(
                                LocalShellOverlayInsets.current.calculateBottomPadding(),
                            ),
                        ) {
                            item(key = "friends_header_section") {
                                Column(Modifier.fillMaxWidth()) {
                                    if (!isConnected) {
                                        SimulatorReconnectingBanner(
                                            modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.screenPadding, vertical = LocalLinkpointDensity.current.compactSpacing),
                                            testTag = "people_friends_reconnecting_banner",
                                        )
                                    }
                                    FriendsHeaderSection(
                                        host = host,
                                        friends = friends,
                                        conferenceSelectMode = conferenceSelectMode,
                                        onToggleConferenceSelect = {
                                            conferenceSelectMode = !conferenceSelectMode
                                            selectedConferenceIds = emptySet()
                                            if (conferenceSelectMode) selectedFriendId = null
                                        },
                                        sortOrder = sortOrder,
                                        sortMenuExpanded = sortMenuExpanded,
                                        onSortMenuExpandedChange = { sortMenuExpanded = it },
                                        onSelectSortOrder = { sortOrder = it },
                                        searchQuery = searchQuery,
                                        onSearchQueryChange = { searchQuery = it },
                                        onAddFriend = {
                                            host.subViews.select(ScreenSubViewRegistry.SCREEN_SEARCH, "people")
                                            host.requestAppNavigation(tab = "MORE", moreScreen = "GRID_SEARCH")
                                        },
                                    )
                                    ThemedHorizontalDivider()
                                    if (pendingFriendOffers.isNotEmpty()) {
                                        PendingFriendRequestsBanner(
                                            pendingOffers = pendingFriendOffers,
                                            isConnected = isConnected,
                                            onAccept = { offer ->
                                                val _ = runConnectedSessionAction(host.session) {
                                                    host.session.acceptOffer(offer)
                                                }
                                            },
                                            onDecline = { offer ->
                                                val _ = runConnectedSessionAction(host.session) {
                                                    host.session.declineOffer(offer)
                                                }
                                            },
                                        )
                                    }
                                    ContactSetFilterBar(
                                        sets = contactSetState.sets,
                                        selectedSetId = selectedSetId,
                                        friends = friends,
                                        onSelectSet = { nextId ->
                                            selectedSetId = nextId
                                            batchTeleportFeedback = AsyncActionFeedback.Idle
                                        },
                                        onOpenManager = { showSetsManager = true },
                                    )
                                    activeRally?.let { rally ->
                                        TeleportRallyStatusCard(
                                            rally = rally,
                                            isConnected = isConnected,
                                            onExpandDetails = { showRallySheet = true },
                                            onResendPending = { host.resendTeleportRallyToPending() },
                                            onStartConference = { launchRallyConference(host, rally) },
                                            onDismiss = { host.dismissTeleportRally() },
                                        )
                                    }
                                    activeSet?.let { currentSet ->
                                        val onlineRecipients = remember(currentSet, friends, host.session.selfId) {
                                            ContactSets.onlineBatchRecipients(
                                                set = currentSet,
                                                friends = friends,
                                                selfId = host.session.selfId,
                                            )
                                        }
                                        val offlineRecipients = remember(currentSet, friends, host.session.selfId, onlineRecipients.size) {
                                            val remainingCap = (ContactSets.MAX_BATCH_TELEPORT_RECIPIENTS - onlineRecipients.size).coerceAtLeast(0)
                                            ContactSets.offlineBatchRecipients(
                                                set = currentSet,
                                                friends = friends,
                                                selfId = host.session.selfId,
                                                maxCount = remainingCap,
                                            )
                                        }
                                        ContactSetBatchActionBar(
                                            set = currentSet,
                                            onlineRecipients = onlineRecipients,
                                            isConnected = isConnected,
                                            feedback = batchTeleportFeedback,
                                            onDismissFeedback = { batchTeleportFeedback = AsyncActionFeedback.Idle },
                                            onStartConference = {
                                                val sid = runCatching {
                                                    host.session.startConferenceSession(
                                                        participantIds = onlineRecipients.map { it.id },
                                                        title = currentSet.name,
                                                    )
                                                }.getOrNull()
                                                if (sid != null) {
                                                    val title = host.session.conferenceSessions.value[sid]?.title.orEmpty()
                                                    host.conferenceTarget.value = sid to title
                                                }
                                            },
                                            onRequestBatchTeleport = {
                                                if (onlineRecipients.isNotEmpty() || offlineRecipients.isNotEmpty()) {
                                                    confirmBatchTeleport = PendingBatchTeleport(
                                                        title = currentSet.name,
                                                        onlineRecipients = onlineRecipients,
                                                        offlineRecipients = offlineRecipients,
                                                    )
                                                }
                                            },
                                        )
                                    }
                                }
                            }
                            if (visibleFriends.isEmpty()) {
                                item(key = "friends_empty_state") {
                                    val emptyFriendsMessage = when {
                                        searchQuery.isNotBlank() -> stringResource(R.string.social_people_friends_search_empty)

                                        activeSet != null -> stringResource(
                                            R.string.social_contact_sets_no_friends_in_set,
                                            LocaleFormatters.isolateBidi(activeSet.name),
                                        )

                                        activePeopleSubView == "online" -> stringResource(R.string.social_people_friends_online_empty)

                                        activePeopleSubView == "offline" -> stringResource(R.string.social_people_friends_offline_empty)

                                        else -> stringResource(R.string.social_people_friends_list_empty)
                                    }
                                    LinkpointStateBlock(
                                        message = emptyFriendsMessage,
                                        scrollable = false,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = LocalLinkpointDensity.current.screenPadding, vertical = LocalLinkpointDensity.current.controlHorizontalPadding),
                                    )
                                }
                            } else {
                                itemsIndexed(visibleFriends, key = { _, it -> it.id }) { index, f ->
                                    val blocked = f.id in mutedIds
                                    val resolvedSet = ContactSets.resolve(contactSetState, f.id, isBlocked = blocked)
                                    val isConferenceSelected = conferenceSelectMode && f.id in selectedConferenceIds
                                    val isSelected = if (conferenceSelectMode) isConferenceSelected else selectedFriend?.id == f.id
                                    val onlineLocation = resolveFriendOnlineLocation(
                                        friend = f,
                                        selfId = host.session.selfId,
                                        nearbyById = nearbyById,
                                        region = region,
                                        friendLocations = friendLocations,
                                        mapBlocks = mapBlocks,
                                    )
                                    Box(
                                        modifier = Modifier.padding(
                                            start = LocalLinkpointDensity.current.screenPadding,
                                            end = LocalLinkpointDensity.current.screenPadding,
                                            top = if (index == 0) LocalLinkpointDensity.current.menuItemVerticalPadding else look.listSpacing,
                                        ),
                                    ) {
                                        FriendListCard(
                                            friend = f,
                                            selfId = host.session.selfId,
                                            isConnected = isConnected,
                                            blocked = blocked,
                                            resolvedSet = resolvedSet,
                                            onlineLocation = onlineLocation,
                                            conferenceSelectMode = conferenceSelectMode,
                                            isConferenceSelected = isConferenceSelected,
                                            isSelected = isSelected,
                                            onRowClick = {
                                                if (conferenceSelectMode) {
                                                    if (f.id != host.session.selfId) {
                                                        selectedConferenceIds = if (f.id in selectedConferenceIds) {
                                                            selectedConferenceIds - f.id
                                                        } else {
                                                            selectedConferenceIds + f.id
                                                        }
                                                    }
                                                } else {
                                                    selectedFriendId = f.id
                                                }
                                            },
                                            onLocateOnMap = { host.locateFriendOnMap(f.id) },
                                            onQuickMessage = {
                                                host.imTarget.value = f.id to (f.name ?: "")
                                            },
                                            onQuickOfferTeleport = {
                                                pendingQuickFriendTp = PendingTeleportPrompt(
                                                    targetId = f.id,
                                                    recipientName = f.name.orEmpty(),
                                                    mode = TeleportMessageMode.OFFER,
                                                    isFriend = true,
                                                )
                                            },
                                            onOpenProfile = {
                                                host.openProfile(f.id, f.name ?: "")
                                            },
                                            onPayLinden = {
                                                host.openPaymentModal(PaymentTarget.Resident(f.id, f.name ?: "—"))
                                            },
                                            onToggleRight = { updatedMask ->
                                                val _ = runConnectedSessionAction(host.session) {
                                                    host.session.grantFriendRights(f.id, updatedMask)
                                                }
                                            },
                                        )
                                    }
                                }
                            }
                        }
                    }
                    if (conferenceSelectMode) {
                        val adHocTitle = stringResource(R.string.social_batch_teleport_adhoc_title)
                        val (adHocOnline, adHocOffline) = remember(selectedConferenceIds, friends, host.session.selfId) {
                            ContactSets.partitionAdHocBatchRecipients(
                                selectedIds = selectedConferenceIds,
                                friends = friends,
                                selfId = host.session.selfId,
                            )
                        }
                        ConferenceSelectionActionBar(
                            selectedCount = selectedConferenceIds.size,
                            onStart = {
                                val sid = runCatching {
                                    host.session.startConferenceSession(selectedConferenceIds)
                                }.getOrNull()
                                if (sid != null) {
                                    val title = host.session.conferenceSessions.value[sid]?.title.orEmpty()
                                    conferenceSelectMode = false
                                    selectedConferenceIds = emptySet()
                                    host.conferenceTarget.value = sid to title
                                }
                            },
                            onCancel = {
                                conferenceSelectMode = false
                                selectedConferenceIds = emptySet()
                            },
                            barTestTag = "friends_conference_action_bar",
                            buttonTestTag = "friends_conference_start_btn",
                            onTeleport = {
                                if (adHocOnline.isNotEmpty() || adHocOffline.isNotEmpty()) {
                                    confirmBatchTeleport = PendingBatchTeleport(
                                        title = adHocTitle,
                                        onlineRecipients = adHocOnline,
                                        offlineRecipients = adHocOffline,
                                    )
                                }
                            },
                            teleportEnabled = isConnected && (adHocOnline.isNotEmpty() || adHocOffline.isNotEmpty()),
                            teleportButtonTestTag = "friends_conference_teleport_btn",
                        )
                    }
                }
            }

            if (isExpanded) {
                val activeFriend = selectedFriend
                if (activeFriend != null) {
                    val detailPaneWidth = computeAdaptiveSidePaneWidth(
                        containerWidth = maxWidth,
                        fraction = FRIEND_DETAIL_PANE_WIDTH_FRACTION,
                        minWidth = FRIEND_DETAIL_PANE_MIN_WIDTH,
                        maxWidth = FRIEND_DETAIL_PANE_MAX_WIDTH,
                        minPrimaryWidth = FRIEND_LIST_MIN_PRIMARY_WIDTH,
                    )
                    Row(Modifier.fillMaxSize()) {
                        friendListColumn(Modifier.weight(1f).fillMaxHeight().testTag("friends_primary_pane"))
                        ThemedVerticalDivider()
                        Box(
                            modifier = Modifier
                                .width(detailPaneWidth)
                                .fillMaxHeight()
                                .testTag("friends_detail_pane")
                                .padding(LocalLinkpointDensity.current.listSpacing),
                        ) {
                            friendDetailContent(activeFriend, { selectedFriendId = null }, Modifier)
                        }
                    }
                } else {
                    ResponsiveScreenContainer(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(0.dp), // guardrail-allow-zero-padding: friendListColumn applies section and list padding
                        contentModifier = Modifier.testTag("friends_screen_content"),
                    ) {
                        friendListColumn(Modifier.fillMaxSize())
                    }
                }
            } else {
                friendListColumn(Modifier.fillMaxSize())
                selectedFriend?.let { activeFriend ->
                    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
                    val friendPaneTitle = ContactSets.resolve(
                        contactSetState,
                        activeFriend.id,
                        isBlocked = activeFriend.id in mutedIds,
                    ).displayName(activeFriend.name)
                    ThemedBottomSheet(
                        onDismissRequest = { selectedFriendId = null },
                        paneTitleText = friendPaneTitle,
                        sheetState = sheetState,
                        delegateHeaderFocus = true,
                        archetype = AdaptiveSheetArchetype.CONTENT_READER,
                    ) {
                        friendDetailContent(
                            activeFriend,
                            { selectedFriendId = null },
                            Modifier.padding(horizontal = LocalLinkpointDensity.current.screenPadding, vertical = LocalLinkpointDensity.current.menuItemVerticalPadding),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun FriendsHeaderSection(
    host: ViewerHost,
    friends: List<Friend>,
    conferenceSelectMode: Boolean,
    onToggleConferenceSelect: () -> Unit,
    sortOrder: FriendSortOrder,
    sortMenuExpanded: Boolean,
    onSortMenuExpandedChange: (Boolean) -> Unit,
    onSelectSortOrder: (FriendSortOrder) -> Unit,
    searchQuery: String,
    onSearchQueryChange: (String) -> Unit,
    onAddFriend: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val onlineCount = remember(friends) { friends.count { it.online == true } }
    // Stacked header: the name gets the full panel width on its own line and the
    // actions flow underneath. A side-by-side row starved the weighted name text
    // to ~1 character on narrow panels (rail + phone width), wrapping the own
    // name one letter per line (Vince, 2.0.490).
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = LocalLinkpointDensity.current.screenPadding, vertical = LocalLinkpointDensity.current.menuItemVerticalPadding),
        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(2.dp), // guardrail-allow-literal-spacing: tight micro-gap between compact inline elements
        ) {
            Text(
                text = host.session.selfName?.takeIf { it.isNotBlank() }
                    ?: stringResource(R.string.tab_friends),
                style = MaterialTheme.typography.titleSmall,
                color = cs.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("friends_self_name_header"),
            )
            Text(
                text = pluralStringResource(
                    R.plurals.social_people_friends_online_summary,
                    friends.size,
                    onlineCount,
                    friends.size,
                ),
                style = MaterialTheme.typography.bodySmall,
                color = cs.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("friends_online_summary"),
            )
        }
        ThemedFlowActionRow(
            horizontalSpacing = 8.dp,
            verticalSpacing = 8.dp,
        ) {
            ThemedButton(
                onClick = onAddFriend,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("friends_add_friend_button"),
                variant = ThemedButtonVariant.PRIMARY,
            ) {
                Icon(LinkpointIcons.Avatar.AddFriend, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(LocalLinkpointDensity.current.compactSpacing))
                Text(stringResource(R.string.social_people_add_friend))
            }
            ThemedHudChip(
                label = stringResource(
                    if (conferenceSelectMode) R.string.social_conference_cancel else R.string.social_conference_select,
                ),
                icon = LinkpointIcons.Avatar.NearbyGroup,
                checked = conferenceSelectMode,
                onClick = onToggleConferenceSelect,
                modifier = Modifier.testTag("friends_conference_select_toggle"),
            )
            Box {
                val currentSortLabel = stringResource(sortOrder.labelRes)
                ThemedHudChip(
                    label = stringResource(R.string.social_people_friends_sort_button, currentSortLabel),
                    icon = Icons.AutoMirrored.Filled.Sort,
                    active = sortOrder != FriendSortOrder.STATUS,
                    stateDescription = currentSortLabel,
                    onClick = { onSortMenuExpandedChange(true) },
                    trailingContent = {
                        Icon(
                            imageVector = Icons.Filled.ArrowDropDown,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                    },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("friends_sort_button"),
                )
                ThemedDropdownMenu(
                    expanded = sortMenuExpanded,
                    onDismissRequest = { onSortMenuExpandedChange(false) },
                ) {
                    FriendSortOrder.entries.forEach { order ->
                        ThemedDropdownMenuItem(
                            text = { Text(stringResource(order.labelRes)) },
                            selected = sortOrder == order,
                            leadingIcon = if (sortOrder == order) {
                                {
                                    Icon(
                                        imageVector = LinkpointIcons.Status.Confirm,
                                        contentDescription = null,
                                    )
                                }
                            } else {
                                null
                            },
                            onClick = {
                                onSelectSortOrder(order)
                                onSortMenuExpandedChange(false)
                            },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("friends_sort_option_${order.name.lowercase(Locale.ROOT)}"),
                        )
                    }
                }
            }
            ThemedButton(
                onClick = host::openOwnProfile,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("people_my_profile_button"),
                variant = ThemedButtonVariant.TONAL,
            ) {
                Icon(LinkpointIcons.Avatar.AccountCircle, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(LocalLinkpointDensity.current.compactSpacing))
                Text(stringResource(R.string.social_people_my_profile))
            }
        }
        ThemedTextField(
            value = searchQuery,
            onValueChange = onSearchQueryChange,
            label = { Text(stringResource(R.string.social_people_friends_search_label)) },
            placeholder = { Text(stringResource(R.string.social_people_friends_search_placeholder)) },
            leadingIcon = { Icon(LinkpointIcons.Action.Search, contentDescription = null) },
            trailingIcon = {
                if (searchQuery.isNotEmpty()) {
                    ThemedIconButton(
                        onClick = { onSearchQueryChange("") },
                        modifier = Modifier.testTag("friends_search_clear_button"),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Clear,
                            contentDescription = stringResource(R.string.social_people_friends_search_clear),
                        )
                    }
                }
            },
            singleLine = true,
            modifier = Modifier
                .fillMaxWidth()
                .worldTextInputFocus(host.worldInput)
                .testTag("friends_search_input"),
        )
    }
}

@Composable
private fun PendingFriendRequestsBanner(
    pendingOffers: List<PendingOffer.Friend>,
    isConnected: Boolean,
    onAccept: (PendingOffer.Friend) -> Unit,
    onDecline: (PendingOffer.Friend) -> Unit,
) {
    if (pendingOffers.isEmpty()) return
    val cs = MaterialTheme.colorScheme
    val residentFallback = stringResource(R.string.social_people_resident_fallback)
    val acceptLabel = stringResource(R.string.social_people_pending_requests_accept)
    val declineLabel = stringResource(R.string.social_people_pending_requests_decline)

    ThemedCard(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = LocalLinkpointDensity.current.screenPadding, vertical = LocalLinkpointDensity.current.menuItemVerticalPadding)
            .testTag("friends_pending_requests_banner"),
        containerColor = cs.subtleContainerTint(ContainerTone.PRIMARY),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            ThemedSectionTitle(
                title = pluralStringResource(
                    R.plurals.social_people_pending_requests_title,
                    pendingOffers.size,
                    pendingOffers.size,
                ),
            )
            pendingOffers.forEachIndexed { index, offer ->
                if (index > 0) {
                    ThemedHorizontalDivider()
                }
                val senderName = offer.fromName.ifBlank { residentFallback }
                val acceptCd = AccessibleControlsDefaults.formatEntityActionLabel(
                    acceptLabel,
                    senderName,
                    residentFallback,
                )
                val declineCd = AccessibleControlsDefaults.formatEntityActionLabel(
                    declineLabel,
                    senderName,
                    residentFallback,
                )
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("friends_pending_request_${offer.id}"),
                    verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                ) {
                    Text(
                        text = senderName,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (offer.text.isNotBlank()) {
                        Text(
                            text = offer.text,
                            style = MaterialTheme.typography.bodySmall,
                            color = cs.onSurfaceVariant,
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    ThemedFlowActionRow(
                        horizontalSpacing = 8.dp,
                        verticalSpacing = 6.dp,
                    ) {
                        ThemedButton(
                            onClick = { onAccept(offer) },
                            enabled = isConnected,
                            variant = ThemedButtonVariant.PRIMARY,
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .semantics { contentDescription = acceptCd }
                                .testTag("friends_pending_accept_${offer.id}"),
                        ) {
                            Icon(LinkpointIcons.Status.Confirm, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(LocalLinkpointDensity.current.compactSpacing))
                            Text(acceptLabel)
                        }
                        ThemedButton(
                            onClick = { onDecline(offer) },
                            enabled = isConnected,
                            variant = ThemedButtonVariant.OUTLINED,
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .semantics { contentDescription = declineCd }
                                .testTag("friends_pending_decline_${offer.id}"),
                        ) {
                            Icon(Icons.Filled.Clear, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(LocalLinkpointDensity.current.compactSpacing))
                            Text(declineLabel)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun FriendListCard(
    friend: Friend,
    selfId: UUID?,
    isConnected: Boolean,
    blocked: Boolean,
    resolvedSet: ResolvedContactSetInfo,
    onlineLocation: FriendOnlineLocation?,
    conferenceSelectMode: Boolean,
    isConferenceSelected: Boolean,
    isSelected: Boolean,
    onRowClick: () -> Unit,
    onLocateOnMap: () -> Unit,
    onQuickMessage: () -> Unit,
    onQuickOfferTeleport: () -> Unit,
    onOpenProfile: () -> Unit,
    onPayLinden: () -> Unit,
    onToggleRight: (Int) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val displayName = resolvedSet.displayName(friend.name)
    val residentFallback = stringResource(R.string.social_people_resident_fallback)
    val presenceLabel = when (friend.online) {
        true -> stringResource(R.string.presence_status_online)
        false -> stringResource(R.string.presence_status_offline)
        null -> stringResource(R.string.social_people_status_unknown)
    }

    ThemedCard(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 48.dp)
            .clip(look.cardShape)
            .semantics { selected = isSelected }
            .audioClickable(role = Role.Button, onClick = onRowClick)
            .testTag("friend_row_${friend.id}"),
        containerColor = when {
            isConferenceSelected -> cs.subtleContainerTint(ContainerTone.PRIMARY)
            isSelected -> cs.subtleContainerTint(ContainerTone.SECONDARY)
            else -> null
        },
        contentPadding = PaddingValues(0.dp), // guardrail-allow-zero-padding: SafeListItem applies densityTokens row padding
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            SafeListItem(
                headlineContent = {
                    Column {
                        Text(
                            text = displayName,
                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (resolvedSet.hasAlias && !friend.name.isNullOrBlank()) {
                            Text(
                                text = friend.name ?: "",
                                style = MaterialTheme.typography.bodySmall,
                                color = cs.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                },
                supportingContent = {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(look.densityTokens.listSpacing),
                    ) {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(look.densityTokens.listSpacing),
                            verticalArrangement = Arrangement.spacedBy(look.densityTokens.listSpacing),
                        ) {
                            ThemedStatusBadge(
                                label = presenceLabel,
                                icon = if (friend.online == true) LinkpointIcons.Status.Confirm else null,
                                tone = if (friend.online == true) StatusBadgeTone.POSITIVE else StatusBadgeTone.NEUTRAL,
                                stateDescriptionText = presenceLabel,
                            )
                            if (blocked) {
                                val blockedLabel = stringResource(R.string.social_people_badge_blocked)
                                ThemedStatusBadge(
                                    label = blockedLabel,
                                    icon = LinkpointIcons.Action.BlockBan,
                                    tone = StatusBadgeTone.ERROR,
                                    stateDescriptionText = blockedLabel,
                                )
                            } else {
                                for (set in resolvedSet.sets.take(3)) {
                                    ContactSetBadge(
                                        set = set,
                                        modifier = Modifier.testTag("friend_set_badge_${friend.id}_${set.id}"),
                                    )
                                }
                            }
                        }
                        if (onlineLocation != null) {
                            FriendOnlineLocationRow(
                                friend = friend,
                                location = onlineLocation,
                                residentFallback = residentFallback,
                                onLocateOnMap = onLocateOnMap,
                            )
                        }
                    }
                },
                leadingContent = {
                    if (conferenceSelectMode) {
                        Icon(
                            imageVector = if (isConferenceSelected) {
                                Icons.Filled.CheckCircle
                            } else {
                                Icons.Filled.RadioButtonUnchecked
                            },
                            contentDescription = null,
                            tint = if (isConferenceSelected) cs.primary else cs.onSurfaceVariant,
                        )
                    } else {
                        Box(Modifier.size(40.dp)) {
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .clip(LocalLinkpointLook.current.badgeShape)
                                    .background(cs.surfaceContainerHigh),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    imageVector = LinkpointIcons.Avatar.ResidentRound,
                                    contentDescription = null,
                                    tint = cs.onSurfaceVariant,
                                    modifier = Modifier.size(22.dp),
                                )
                            }
                            val markerColor = when {
                                blocked -> cs.error

                                resolvedSet.colorArgb != null -> rememberContrastSafeContactColor(
                                    colorArgb = resolvedSet.colorArgb!!,
                                    surface = cs.surfaceContainerHigh,
                                    minRatio = ColorContrast.WCAG_AA_CHROME,
                                )

                                friend.online == true -> LocalLinkpoint.current.ok

                                else -> cs.outlineVariant
                            }
                            RadarMarkerIcon(
                                kind = if (blocked) RadarMarkerKind.BLOCKED else RadarMarkerKind.FRIEND,
                                color = markerColor,
                                outlineColor = cs.onSurfaceVariant,
                                modifier = Modifier.align(Alignment.BottomEnd),
                            )
                        }
                    }
                },
                trailingContent = {
                    Icon(
                        imageVector = LinkpointIcons.Nav.ChevronRight,
                        contentDescription = null,
                        tint = cs.onSurfaceVariant,
                        modifier = Modifier.testTag("friend_more_${friend.id}"),
                    )
                },
                containerColor = Color.Transparent,
            )
            if (!conferenceSelectMode) {
                val onlineGranted = (friend.rightsGiven and FriendRights.ONLINE) != 0
                val mapGranted = (friend.rightsGiven and FriendRights.MAP) != 0
                val modifyGranted = (friend.rightsGiven and FriendRights.MODIFY) != 0
                val seeOnlineLabel = stringResource(R.string.social_people_see_online)
                val mapLocationLabel = stringResource(R.string.social_people_map_location)
                val modifyObjectsLabel = stringResource(R.string.social_people_modify_objects)
                val messageLabel = stringResource(R.string.social_people_message)
                val offerTpLabel = stringResource(R.string.social_people_offer_teleport)
                val profileLabel = stringResource(R.string.social_people_profile)
                val payLabel = stringResource(R.string.social_people_pay_linden)

                FlowRow(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = LocalLinkpointDensity.current.screenPadding, end = LocalLinkpointDensity.current.screenPadding, bottom = LocalLinkpointDensity.current.menuItemVerticalPadding)
                        .testTag("friend_row_permissions_${friend.id}"),
                    horizontalArrangement = Arrangement.spacedBy(look.densityTokens.listSpacing),
                    verticalArrangement = Arrangement.spacedBy(look.densityTokens.listSpacing),
                ) {
                    ThemedHudChip(
                        label = stringResource(R.string.social_people_perm_short_online),
                        checked = onlineGranted,
                        enabled = isConnected,
                        accessibilityLabel = AccessibleControlsDefaults.formatEntityActionLabel(
                            seeOnlineLabel,
                            friend.name,
                            residentFallback,
                        ),
                        onClick = { onToggleRight(friend.rightsGiven xor FriendRights.ONLINE) },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("friend_row_perm_online_${friend.id}"),
                    )
                    ThemedHudChip(
                        label = stringResource(R.string.social_people_perm_short_map),
                        checked = mapGranted,
                        enabled = isConnected,
                        accessibilityLabel = AccessibleControlsDefaults.formatEntityActionLabel(
                            mapLocationLabel,
                            friend.name,
                            residentFallback,
                        ),
                        onClick = { onToggleRight(friend.rightsGiven xor FriendRights.MAP) },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("friend_row_perm_map_${friend.id}"),
                    )
                    ThemedHudChip(
                        label = stringResource(R.string.social_people_perm_short_edit),
                        checked = modifyGranted,
                        accent = cs.secondary,
                        enabled = isConnected,
                        accessibilityLabel = AccessibleControlsDefaults.formatEntityActionLabel(
                            modifyObjectsLabel,
                            friend.name,
                            residentFallback,
                        ),
                        onClick = { onToggleRight(friend.rightsGiven xor FriendRights.MODIFY) },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("friend_row_perm_modify_${friend.id}"),
                    )
                }

                ThemedHorizontalDivider(
                    modifier = Modifier.testTag("friend_row_divider_${friend.id}"),
                )

                FlowRow(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = look.densityTokens.screenPadding, vertical = look.densityTokens.menuItemVerticalPadding)
                        .testTag("friend_row_actions_${friend.id}"),
                    horizontalArrangement = Arrangement.spacedBy(look.densityTokens.listSpacing),
                    verticalArrangement = Arrangement.spacedBy(look.densityTokens.listSpacing),
                ) {
                    ThemedHudChip(
                        label = messageLabel,
                        icon = Icons.AutoMirrored.Filled.Chat,
                        active = friend.online == true,
                        stateDescription = presenceLabel,
                        enabled = friend.name != null,
                        accessibilityLabel = AccessibleControlsDefaults.formatEntityActionLabel(
                            messageLabel,
                            friend.name,
                            residentFallback,
                        ),
                        onClick = onQuickMessage,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("friend_row_im_${friend.id}"),
                    )
                    ThemedHudChip(
                        label = offerTpLabel,
                        icon = Icons.Filled.Place,
                        enabled = isConnected && friend.id != selfId,
                        accessibilityLabel = AccessibleControlsDefaults.formatEntityActionLabel(
                            offerTpLabel,
                            friend.name,
                            residentFallback,
                        ),
                        onClick = onQuickOfferTeleport,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("friend_row_offer_tp_${friend.id}"),
                    )
                    ThemedHudChip(
                        label = profileLabel,
                        icon = LinkpointIcons.Avatar.Profile,
                        enabled = friend.name != null,
                        accessibilityLabel = AccessibleControlsDefaults.formatEntityActionLabel(
                            profileLabel,
                            friend.name,
                            residentFallback,
                        ),
                        onClick = onOpenProfile,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("friend_row_profile_${friend.id}"),
                    )
                    ThemedHudChip(
                        label = payLabel,
                        icon = LinkpointIcons.World.Currency,
                        enabled = friend.id != selfId,
                        accessibilityLabel = AccessibleControlsDefaults.formatEntityActionLabel(
                            payLabel,
                            friend.name,
                            residentFallback,
                        ),
                        onClick = onPayLinden,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("friend_row_pay_${friend.id}"),
                    )
                }
            }
        }
    }
}

internal class RadarElevationTagCache<T>(
    private val maxEntries: Int = MAX_ELEVATION_TAG_CACHE_ENTRIES,
) {
    private val entries = LinkedHashMap<Int, T>()

    val size: Int
        get() = entries.size

    fun getOrPut(zDelta: Int, compute: () -> T): T {
        entries[zDelta]?.let { return it }
        if (entries.size >= maxEntries) {
            entries.clear()
        }
        val computed = compute()
        entries[zDelta] = computed
        return computed
    }

    companion object {
        const val MAX_ELEVATION_TAG_CACHE_ENTRIES = 256
    }
}

@Composable
internal fun rememberRadarObjectSceneTick(
    isObjectMode: Boolean,
    scene: SceneStore,
): Int {
    var observedSceneVersion by remember(scene) { mutableLongStateOf(scene.version) }
    var objectTick by remember(scene) { mutableIntStateOf(0) }
    LaunchedEffect(isObjectMode, scene) {
        if (isObjectMode) {
            observedSceneVersion = scene.version
            while (true) {
                delay(1000)
                val currentVersion = scene.version
                if (currentVersion != observedSceneVersion) {
                    observedSceneVersion = currentVersion
                    objectTick++
                }
            }
        }
    }
    return objectTick
}

@Composable
fun RadarScreen(
    host: ViewerHost,
    showSubViewFilterBar: Boolean = false,
) {
    RadarScreenContent(
        host = host,
        showSubViewFilterBar = showSubViewFilterBar,
    )
}

private class RadarUiState(
    private val splitSelection: NonWorldSplitSelectionState? = null,
) {
    var selectedObjectLocalId by mutableStateOf<Long?>(null)
    var moderationAvatarId by mutableStateOf<UUID?>(null)
    var moderationObjectLocalId by mutableStateOf<Long?>(null)
    private var localSelectedAvatarId by mutableStateOf<UUID?>(null)
    var selectedAvatarId: UUID?
        get() = splitSelection?.selectedRadarAvatarId ?: localSelectedAvatarId
        set(value) {
            localSelectedAvatarId = value
            splitSelection?.selectRadarAvatar(value)
        }
    var conferenceSelectMode by mutableStateOf(false)
    var selectedConferenceIds by mutableStateOf<Set<UUID>>(emptySet())
    var showAlertsSheet by mutableStateOf(false)
    var sortMenuExpanded by mutableStateOf(false)
    var listHasFocus by mutableStateOf(false)
    var confirmRemoveFriendId by mutableStateOf<Pair<UUID, String>?>(null)
    var pendingTeleportPrompt by mutableStateOf<PendingTeleportPrompt?>(null)
    var confirmEstateBanTarget by mutableStateOf<Pair<UUID, String>?>(null)
    var confirmFreezeTarget by mutableStateOf<Pair<UUID, String>?>(null)
    var confirmEjectTarget by mutableStateOf<Pair<UUID, String>?>(null)
    var pendingParcelBanTarget by mutableStateOf<PendingParcelBanTarget?>(null)
}

private fun radarBandColor(
    band: RadarDistanceBand,
    cs: ColorScheme,
    lp: LinkpointColors,
): Color = when (band) {
    RadarDistanceBand.WHISPER -> cs.primary
    RadarDistanceBand.CHAT -> lp.ok
    RadarDistanceBand.SHOUT -> cs.tertiary
    RadarDistanceBand.OUT_OF_RANGE -> cs.onSurfaceVariant
}

@Composable
internal fun RadarScreenContent(
    host: ViewerHost,
    onRadarPlotRecompose: (() -> Unit)? = null,
    showSubViewFilterBar: Boolean = false,
) {
    val splitSelection = LocalNonWorldSplitSelection.current
    val uiState = remember(splitSelection) { RadarUiState(splitSelection) }
    with(uiState) {
        val rawNearby by host.session.nearby.collectAsStateWithLifecycle()
        val friends by host.session.friends.collectAsStateWithLifecycle()
        val contactSetState by host.contactSetState.collectAsStateWithLifecycle()
        val avatarMarkColors by host.avatarMarkColors.collectAsStateWithLifecycle()
        val knownNames by host.session.knownNames.collectAsStateWithLifecycle()
        val subViewSelections by host.subViews.activeSubViews.collectAsStateWithLifecycle()
        val activeRadarSubView = subViewSelections[ScreenSubViewRegistry.SCREEN_RADAR] ?: "avatar"
        val isObjectMode = activeRadarSubView == "object"
        val nearby = rawNearby
        val objectTick = rememberRadarObjectSceneTick(
            isObjectMode = isObjectMode,
            scene = host.session.scene,
        )
        val refPos by rememberQuantizedAgentPosition(host.session.agentPosition)
        val nearbyObjects by produceState<List<AreaSearchItem>>(
            initialValue = emptyList(),
            keys = arrayOf(isObjectMode, objectTick, knownNames, refPos),
        ) {
            value = if (!isObjectMode) {
                emptyList()
            } else {
                withContext(Dispatchers.Default) {
                    AreaSearchEngine.search(
                        scene = host.session.scene,
                        referencePos = refPos,
                        query = AreaSearchQuery(
                            includeObjects = true,
                            includeAvatars = false,
                        ),
                        nameLookup = { host.session.knownName(it) },
                    )
                }
            }
        }
        val mutedIds by host.session.mutedIds.collectAsStateWithLifecycle()
        val sessionState by host.session.state.collectAsStateWithLifecycle()
        val isConnected = sessionState == ConnectionState.CONNECTED
        val autoPilot by host.session.autoPilot.collectAsStateWithLifecycle()
        val activeBeacon by host.activeBeacon.collectAsStateWithLifecycle()
        val parcel by host.session.parcel.collectAsStateWithLifecycle()
        val region by host.session.region.collectAsStateWithLifecycle()
        val groups by host.session.groups.collectAsStateWithLifecycle()
        val estateCovenant by host.session.estateCovenant.collectAsStateWithLifecycle()
        val parcelBannedList by host.session.parcelBannedList.collectAsStateWithLifecycle()
        val canModerateLand = remember(parcel, groups, estateCovenant) {
            host.session.canManageParcel(parcel)
        }
        val canModerateParcelAvatars = remember(parcel, region, groups, estateCovenant) {
            host.session.canModerateParcelAvatars(parcel, region)
        }
        val canManageEstate = remember(region, host.session.selfId) {
            host.session.canManageEstate(region)
        }
        val rlvaEnabled by host.rlvaEnabled.collectAsStateWithLifecycle()
        val rlvaRestrictions by host.session.rlvaRestrictions.collectAsStateWithLifecycle()
        val hideNames = remember(rlvaEnabled, rlvaRestrictions) {
            rlvaEnabled && !host.session.rlva.canShowNames()
        }
        val hideLocation = remember(rlvaEnabled, rlvaRestrictions) {
            rlvaEnabled && !host.session.rlva.canShowLocation()
        }
        val cs = MaterialTheme.colorScheme
        val lp = LocalLinkpoint.current
        val layout = LocalLinkpointLayout.current
        val navChrome = layout.navChrome
        val crtEnabled = LocalCrtEffectsEnabled.current
        val decorativeMotionAllowed = LocalDecorativeMotionAllowed.current
        val primary = cs.primary
        val secondary = cs.secondary
        val tertiary = cs.tertiary
        val primaryContainer = cs.primaryContainer
        val outline = cs.outlineVariant
        val reticleStroke = lp.trackOutline
        val okColor = lp.ok
        val specularHighlight = lp.specularHighlight
        val selfFill = cs.primary
        val selfHalo = cs.background

        var searchQuery by rememberSaveable { mutableStateOf("") }
        var avatarFilter by rememberSaveable { mutableStateOf(RadarAvatarFilter.ALL) }
        var avatarSort by rememberSaveable { mutableStateOf(RadarAvatarSort.DISTANCE) }
        var objectFilter by rememberSaveable { mutableStateOf(RadarObjectFilter.ALL) }
        var objectSort by rememberSaveable { mutableStateOf(RadarObjectSort.DISTANCE) }
        var lastObjectMode by rememberSaveable { mutableStateOf(isObjectMode) }
        val radarAlertChatRange by host.radarAlertChatRange.collectAsStateWithLifecycle()
        val radarAlertDrawDistance by host.radarAlertDrawDistance.collectAsStateWithLifecycle()
        val radarAlertRegion by host.radarAlertRegion.collectAsStateWithLifecycle()
        val radarAlertLocalChat by host.radarAlertLocalChat.collectAsStateWithLifecycle()
        val radarAlertToast by host.radarAlertToast.collectAsStateWithLifecycle()
        val radarAlertSound by host.radarAlertSound.collectAsStateWithLifecycle()
        val notifyRadarAlerts by host.notifyRadarAlerts.collectAsStateWithLifecycle()
        val nearbyComplexity by host.nearbyAvatarComplexity.collectAsStateWithLifecycle()
        val avatarOverrides by host.avatarOverrides.collectAsStateWithLifecycle()
        val maxAvatarComplexity by host.maxAvatarComplexity.collectAsStateWithLifecycle()
        val radarAlertsActive = (radarAlertChatRange || radarAlertDrawDistance || radarAlertRegion) &&
            (radarAlertLocalChat || radarAlertToast || radarAlertSound || notifyRadarAlerts)
        LaunchedEffect(isObjectMode) {
            if (lastObjectMode != isObjectMode) {
                lastObjectMode = isObjectMode
                searchQuery = ""
                avatarFilter = RadarAvatarFilter.ALL
                avatarSort = RadarAvatarSort.DISTANCE
                objectFilter = RadarObjectFilter.ALL
                objectSort = RadarObjectSort.DISTANCE
                sortMenuExpanded = false
                if (isObjectMode) {
                    conferenceSelectMode = false
                    selectedConferenceIds = emptySet()
                    moderationAvatarId = null
                } else {
                    moderationObjectLocalId = null
                }
            }
        }
        LaunchedEffect(hideNames, isObjectMode) {
            if (hideNames && !isObjectMode && searchQuery.isNotEmpty()) {
                searchQuery = ""
            }
        }
        var tapToTeleportMode by rememberSaveable { mutableStateOf(true) }
        var freezeOrder by rememberSaveable { mutableStateOf(false) }
        val listState = rememberLazyListState()
        val objectListState = rememberLazyListState()
        val uiScope = rememberCoroutineScope()

        pendingParcelBanTarget?.let { target ->
            ParcelBanDurationDialog(
                residentName = target.displayName,
                onDismiss = { pendingParcelBanTarget = null },
                onConfirm = { expiryEpochSeconds ->
                    pendingParcelBanTarget = null
                    val _ = runConnectedSessionAction(host.session) {
                        val updated = upsertParcelBanEntry(
                            existing = parcelBannedList,
                            agentId = target.agentId,
                            expiryEpochSeconds = expiryEpochSeconds,
                            name = target.entryName,
                        )
                        val _ = host.session.updateParcelAccessList(
                            isBanList = true,
                            entries = updated,
                        )
                    }
                },
            )
        }
        confirmEstateBanTarget?.let { (targetId, targetName) ->
            ConfirmDestructiveDialog(
                title = stringResource(R.string.radar_estate_ban_confirm_title),
                message = stringResource(R.string.radar_estate_ban_confirm_message, LocaleFormatters.isolateBidi(targetName)),
                confirmLabel = stringResource(R.string.radar_action_estate_ban),
                confirmTestTag = "radar_estate_ban_confirm_btn",
                dismissTestTag = "radar_estate_ban_dismiss_btn",
                onDismiss = { confirmEstateBanTarget = null },
                onConfirm = {
                    confirmEstateBanTarget = null
                    val _ = runConnectedSessionAction(host.session) {
                        host.session.updateEstateAccess(
                            flags = EstateAccessDeltaFlags.BANNED_AGENT_ADD,
                            targetId = targetId,
                        )
                    }
                },
            )
        }
        confirmFreezeTarget?.let { (targetId, targetName) ->
            ParcelFreezeConfirmDialog(
                residentName = targetName,
                isConnected = isConnected,
                testTagPrefix = "radar_freeze",
                onFreeze = {
                    confirmFreezeTarget = null
                    val _ = runConnectedSessionAction(host.session) {
                        val _ = host.session.freezeParcelUser(targetId, unfreeze = false)
                    }
                },
                onUnfreeze = {
                    confirmFreezeTarget = null
                    val _ = runConnectedSessionAction(host.session) {
                        val _ = host.session.freezeParcelUser(targetId, unfreeze = true)
                    }
                },
                onDismiss = { confirmFreezeTarget = null },
            )
        }
        confirmEjectTarget?.let { (targetId, targetName) ->
            ParcelEjectConfirmDialog(
                residentName = targetName,
                isConnected = isConnected,
                testTagPrefix = "radar_eject",
                onEjectAndBan = {
                    confirmEjectTarget = null
                    val _ = runConnectedSessionAction(host.session) {
                        val _ = host.session.ejectParcelUser(targetId, banFromParcel = true)
                    }
                },
                onEjectOnly = {
                    confirmEjectTarget = null
                    val _ = runConnectedSessionAction(host.session) {
                        val _ = host.session.ejectParcelUser(targetId, banFromParcel = false)
                    }
                },
                onDismiss = { confirmEjectTarget = null },
            )
        }
        confirmRemoveFriendId?.let { (fid, fname) ->
            ThemedDialog(
                title = stringResource(R.string.social_people_remove_friend),
                onDismissRequest = { confirmRemoveFriendId = null },
                confirmButton = {
                    ThemedButton(
                        enabled = isConnected,
                        onClick = {
                            if (runConnectedSessionAction(host.session) {
                                    host.session.removeFriend(fid)
                                }
                            ) {
                                confirmRemoveFriendId = null
                            }
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = cs.error),
                        modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                    ) { Text(stringResource(R.string.social_people_remove)) }
                },
                dismissButton = {
                    ThemedButton(
                        onClick = { confirmRemoveFriendId = null },
                        modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                        variant = ThemedButtonVariant.TEXT,
                    ) { Text(stringResource(R.string.social_info_cancel)) }
                },
            ) {
                Text(stringResource(R.string.social_people_remove_from_your_friends_list, LocaleFormatters.isolateBidi(fname)))
            }
        }
        HostTeleportPromptDispatcher(host, pendingTeleportPrompt) { pendingTeleportPrompt = null }

        val friendIdSet = remember(friends) { friends.mapTo(HashSet()) { it.id } }

        val effectiveAvatarQuery = RadarFilterSortLogic.effectiveAvatarSearchQuery(searchQuery, hideNames)
        val effectiveAvatarFilter = RadarFilterSortLogic.effectiveAvatarFilter(avatarFilter, hideLocation)
        val effectiveAvatarSort = RadarFilterSortLogic.effectiveAvatarSort(avatarSort, hideNames, hideLocation)
        val effectiveObjectSort = RadarFilterSortLogic.effectiveObjectSort(objectSort, hideLocation)
        val hasActiveAvatarFilter = effectiveAvatarQuery.isNotEmpty() || effectiveAvatarFilter != RadarAvatarFilter.ALL
        val hasActiveObjectFilter = searchQuery.isNotBlank() || objectFilter != RadarObjectFilter.ALL

        val objectQuery = remember(searchQuery, objectFilter, effectiveObjectSort, hideLocation) {
            RadarFilterSortLogic.buildObjectAreaSearchQuery(
                query = searchQuery,
                filter = objectFilter,
                sort = effectiveObjectSort,
                hideLocation = hideLocation,
            )
        }
        val displayedObjects by produceState<List<AreaSearchItem>>(
            initialValue = emptyList(),
            keys = arrayOf(
                isObjectMode,
                objectTick,
                knownNames,
                refPos,
                objectQuery,
                effectiveObjectSort,
                hideLocation,
                nearbyObjects,
                hasActiveObjectFilter,
                LocalConfiguration.current.locales.toLanguageTags(),
                Locale.getDefault(),
            ),
        ) {
            val defaultLocale = Locale.getDefault()
            value = if (!isObjectMode) {
                emptyList()
            } else if (!hasActiveObjectFilter && effectiveObjectSort == RadarObjectSort.DISTANCE) {
                RadarFilterSortLogic.sortObjectsForRadar(
                    items = nearbyObjects,
                    sort = effectiveObjectSort,
                    selfZ = refPos.z,
                    hideLocation = hideLocation,
                    locale = defaultLocale,
                )
            } else {
                withContext(Dispatchers.Default) {
                    val queried = AreaSearchEngine.search(
                        scene = host.session.scene,
                        referencePos = refPos,
                        query = objectQuery,
                        nameLookup = { host.session.knownName(it) },
                    )
                    RadarFilterSortLogic.sortObjectsForRadar(
                        items = queried,
                        sort = effectiveObjectSort,
                        selfZ = refPos.z,
                        hideLocation = hideLocation,
                        locale = defaultLocale,
                    )
                }
            }
        }

        val radarLocaleTags = LocalConfiguration.current.locales.toLanguageTags()
        val radarDefaultLocale = Locale.getDefault()
        val filteredSortedNearby = remember(
            nearby,
            searchQuery,
            avatarFilter,
            avatarSort,
            friendIdSet,
            refPos,
            hideNames,
            hideLocation,
            radarLocaleTags,
            radarDefaultLocale,
            nearbyComplexity,
            maxAvatarComplexity,
        ) {
            RadarFilterSortLogic.filterAndSortAvatars(
                avatars = nearby,
                query = searchQuery,
                filter = avatarFilter,
                sort = avatarSort,
                friendIds = friendIdSet,
                selfX = refPos.x,
                selfY = refPos.y,
                selfZ = refPos.z,
                hideNames = hideNames,
                hideLocation = hideLocation,
                locale = radarDefaultLocale,
                complexityReports = nearbyComplexity,
                maxAvatarComplexity = maxAvatarComplexity,
            )
        }

        val isOrderFrozen = freezeOrder || listHasFocus || listState.isScrollInProgress
        val displayedNearby = rememberFrozenOrderList(
            items = filteredSortedNearby,
            frozen = isOrderFrozen,
            keySelector = { it.id },
            resetKey = effectiveAvatarSort,
        )
        LaunchedEffect(effectiveAvatarQuery, effectiveAvatarFilter, effectiveAvatarSort) {
            if (listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 0) {
                listState.scrollToItem(0)
            }
        }
        LaunchedEffect(searchQuery, objectFilter, effectiveObjectSort) {
            if (objectListState.firstVisibleItemIndex > 0 || objectListState.firstVisibleItemScrollOffset > 0) {
                objectListState.scrollToItem(0)
            }
        }

        val selectedAvatar = remember(displayedNearby, selectedAvatarId) {
            selectedAvatarId?.let { id -> displayedNearby.firstOrNull { it.id == id } }
        }

        val radarPlot: @Composable (Modifier, Boolean, Dp, Boolean, (@Composable () -> Unit)?) -> Unit =
            { mod, portraitLayout, portraitScopeSize, chipBelowScope, collapseToggle ->
                RadarPlotPanel(
                    host = host,
                    uiState = uiState,
                    modifier = mod,
                    portraitLayout = portraitLayout,
                    portraitScopeSize = portraitScopeSize,
                    chipBelowScope = chipBelowScope,
                    collapseToggle = collapseToggle,
                    onRadarPlotRecompose = onRadarPlotRecompose,
                    nearby = nearby,
                    contactSetState = contactSetState,
                    avatarMarkColors = avatarMarkColors,
                    isObjectMode = isObjectMode,
                    refPos = refPos,
                    nearbyObjects = nearbyObjects,
                    mutedIds = mutedIds,
                    hideNames = hideNames,
                    hideLocation = hideLocation,
                    decorativeMotionAllowed = decorativeMotionAllowed,
                    tapToTeleportMode = tapToTeleportMode,
                    onTapToTeleportModeChange = { tapToTeleportMode = it },
                    listState = listState,
                    objectListState = objectListState,
                    uiScope = uiScope,
                    friendIdSet = friendIdSet,
                    displayedNearby = displayedNearby,
                    selectedAvatar = selectedAvatar,
                )
            }

        val nearbyList: @Composable (Modifier, Boolean, Boolean, Boolean) -> Unit =
            { mod, isPortrait, showFilterChips, scrollableHeader ->
                val filterHeader: @Composable () -> Unit = {
                    RadarNearbyFilterHeader(
                        host = host,
                        uiState = uiState,
                        isPortrait = isPortrait,
                        showFilterChips = showFilterChips,
                        nearby = nearby,
                        isObjectMode = isObjectMode,
                        refPos = refPos,
                        nearbyObjects = nearbyObjects,
                        isConnected = isConnected,
                        autoPilot = autoPilot,
                        hideNames = hideNames,
                        hideLocation = hideLocation,
                        searchQuery = searchQuery,
                        onSearchQueryChange = { searchQuery = it },
                        avatarFilter = avatarFilter,
                        onAvatarFilterChange = { avatarFilter = it },
                        avatarSort = avatarSort,
                        onAvatarSortChange = { avatarSort = it },
                        objectFilter = objectFilter,
                        onObjectFilterChange = { objectFilter = it },
                        objectSort = objectSort,
                        onObjectSortChange = { objectSort = it },
                        radarAlertsActive = radarAlertsActive,
                        freezeOrder = freezeOrder,
                        onFreezeOrderChange = { freezeOrder = it },
                        effectiveAvatarFilter = effectiveAvatarFilter,
                        effectiveAvatarSort = effectiveAvatarSort,
                        effectiveObjectSort = effectiveObjectSort,
                        hasActiveAvatarFilter = hasActiveAvatarFilter,
                        hasActiveObjectFilter = hasActiveObjectFilter,
                        displayedNearby = displayedNearby,
                        displayedObjects = displayedObjects,
                        horizontalPadding = if (scrollableHeader) 4.dp else 16.dp,
                    )
                }
                Column(mod) {
                    if (!scrollableHeader) {
                        filterHeader()
                    }
                    if (isObjectMode) {
                        RadarObjectListSection(
                            host = host,
                            uiState = uiState,
                            refPos = refPos,
                            isConnected = isConnected,
                            activeBeacon = activeBeacon,
                            canModerateLand = canModerateLand,
                            hideLocation = hideLocation,
                            searchQuery = searchQuery,
                            onSearchQueryChange = { searchQuery = it },
                            objectFilter = objectFilter,
                            onObjectFilterChange = { objectFilter = it },
                            objectListState = objectListState,
                            hasActiveObjectFilter = hasActiveObjectFilter,
                            displayedObjects = displayedObjects,
                            headerContent = if (scrollableHeader) filterHeader else null,
                        )
                    } else {
                        RadarAvatarListSection(
                            host = host,
                            uiState = uiState,
                            friends = friends,
                            contactSetState = contactSetState,
                            avatarMarkColors = avatarMarkColors,
                            refPos = refPos,
                            mutedIds = mutedIds,
                            isConnected = isConnected,
                            autoPilot = autoPilot,
                            activeBeacon = activeBeacon,
                            canModerateLand = canModerateLand,
                            canModerateParcelAvatars = canModerateParcelAvatars,
                            canManageEstate = canManageEstate,
                            hideNames = hideNames,
                            hideLocation = hideLocation,
                            searchQuery = searchQuery,
                            onSearchQueryChange = { searchQuery = it },
                            avatarFilter = avatarFilter,
                            onAvatarFilterChange = { avatarFilter = it },
                            listState = listState,
                            friendIdSet = friendIdSet,
                            hasActiveAvatarFilter = hasActiveAvatarFilter,
                            displayedNearby = displayedNearby,
                            selectedAvatar = selectedAvatar,
                            nearbyComplexity = nearbyComplexity,
                            avatarOverrides = avatarOverrides,
                            maxAvatarComplexity = maxAvatarComplexity,
                            headerContent = if (scrollableHeader) filterHeader else null,
                        )
                    }
                    if (!isObjectMode && conferenceSelectMode) {
                        ConferenceSelectionActionBar(
                            selectedCount = selectedConferenceIds.size,
                            onStart = {
                                val sid = runCatching {
                                    host.session.startConferenceSession(selectedConferenceIds)
                                }.getOrNull()
                                if (sid != null) {
                                    val title = host.session.conferenceSessions.value[sid]?.title.orEmpty()
                                    conferenceSelectMode = false
                                    selectedConferenceIds = emptySet()
                                    host.conferenceTarget.value = sid to title
                                }
                            },
                            onCancel = {
                                conferenceSelectMode = false
                                selectedConferenceIds = emptySet()
                            },
                            barTestTag = "radar_conference_action_bar",
                            buttonTestTag = "radar_conference_start_btn",
                        )
                    }
                }
            }

        val windowLayoutClass = LocalWindowLayoutClass.current
        val splitSelection = LocalNonWorldSplitSelection.current
        Column(Modifier.fillMaxSize()) {
            if (showSubViewFilterBar) {
                PeopleSubScreenFilterStrip(
                    host = host,
                    screenKey = ScreenSubViewRegistry.SCREEN_RADAR,
                )
            }
            BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
                val availW = maxWidth
                val availH = maxHeight
                if (windowLayoutClass.canUseInternalTwoPaneSplit(availW, splitSelection)) {
                    Row(Modifier.fillMaxSize().testTag("radar_two_pane_row")) {
                        val plotPaneWidth = (availW * 0.45f).coerceAtMost(420.dp)
                        radarPlot(Modifier.width(plotPaneWidth).fillMaxHeight(), false, 120.dp, false, null)
                        ThemedVerticalDivider()
                        nearbyList(Modifier.weight(1f).fillMaxHeight(), false, true, availH < 460.dp)
                    }
                } else {
                    val isCompactHeight = availH < if (currentEffectiveFontScale() >= 1.8f) 640.dp else 460.dp
                    var portraitPlotExpanded by rememberSaveable(isCompactHeight) { mutableStateOf(!isCompactHeight) }
                    val showPortraitPlot = portraitPlotExpanded
                    val radarTitle = stringResource(R.string.tab_radar)
                    val toggleStateDesc = stringResource(
                        if (showPortraitPlot) R.string.settings_panel_state_expanded else R.string.settings_panel_state_collapsed,
                    )
                    Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
                        if (showPortraitPlot) {
                            val scopeSize = minOf(availW * 0.32f, availH * 0.22f, 112.dp).coerceAtLeast(72.dp)
                            val chipBelowScope = availW < 280.dp
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("radar_portrait_plot_container"),
                                contentAlignment = Alignment.TopCenter,
                            ) {
                                radarPlot(Modifier.fillMaxWidth(), true, scopeSize, chipBelowScope) {
                                    ThemedIconButton(
                                        onClick = { portraitPlotExpanded = false },
                                        modifier = Modifier
                                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                            .semantics { stateDescription = toggleStateDesc }
                                            .testTag("radar_portrait_plot_toggle"),
                                    ) {
                                        Icon(
                                            imageVector = Icons.Filled.ExpandLess,
                                            contentDescription = stringResource(R.string.settings_panel_collapse_cd, radarTitle),
                                        )
                                    }
                                }
                            }
                        } else if (availH >= 260.dp) {
                            val collapsedSelfPos = remember(refPos) { floatArrayOf(refPos.x, refPos.y, refPos.z) }
                            val collapsedNearestAvatar = remember(nearby, collapsedSelfPos) {
                                RadarAccessibility.findNearestAvatar(nearby, collapsedSelfPos)
                            }
                            val collapsedNearestObject = remember(nearbyObjects) {
                                RadarAccessibility.findNearestObject(nearbyObjects)
                            }
                            val collapsedNearestDistMeters: Float? = if (isObjectMode) {
                                collapsedNearestObject?.distanceMeters
                            } else {
                                collapsedNearestAvatar?.let { av ->
                                    av.distance?.takeIf { it.isFinite() && it >= 0.0 }?.toFloat()
                                        ?: hypot((av.x - refPos.x).toDouble(), (av.y - refPos.y).toDouble()).toFloat()
                                }
                            }
                            val collapsedNearestBandLabel = collapsedNearestDistMeters?.let { dist ->
                                when (RadarAccessibility.classifyDistanceBand(dist)) {
                                    RadarDistanceBand.WHISPER -> stringResource(R.string.radar_band_whisper)
                                    RadarDistanceBand.CHAT -> stringResource(R.string.radar_band_chat)
                                    RadarDistanceBand.SHOUT -> stringResource(R.string.radar_band_shout)
                                    RadarDistanceBand.OUT_OF_RANGE -> stringResource(R.string.radar_band_far)
                                }
                            }
                            val collapsedNearestMeters = collapsedNearestDistMeters?.let {
                                RadarAccessibility.saturatingRoundedMeters(it)
                            }
                            val collapsedNearestReadoutText = if (collapsedNearestMeters != null && collapsedNearestBandLabel != null) {
                                stringResource(
                                    R.string.radar_nearest_readout,
                                    collapsedNearestMeters,
                                    collapsedNearestBandLabel,
                                )
                            } else {
                                stringResource(R.string.radar_nearest_none)
                            }
                            ThemedSurface(
                                role = ThemedSurfaceRole.TILE,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = LocalLinkpointDensity.current.screenPadding, vertical = 2.dp)
                                    .testTag("radar_portrait_collapsed_bar"),
                                shape = MaterialTheme.shapes.small,
                                containerColor = cs.surfaceContainer,
                                borderColor = cs.outlineVariant,
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(start = LocalLinkpointDensity.current.screenPadding, end = LocalLinkpointDensity.current.microSpacing),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    Text(
                                        text = "$radarTitle · $collapsedNearestReadoutText",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = cs.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier
                                            .weight(1f)
                                            .testTag("radar_nearest_readout"),
                                    )
                                    ThemedIconButton(
                                        onClick = { portraitPlotExpanded = true },
                                        modifier = Modifier
                                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                            .semantics { stateDescription = toggleStateDesc }
                                            .testTag("radar_portrait_plot_toggle"),
                                    ) {
                                        Icon(
                                            imageVector = Icons.Filled.ExpandMore,
                                            contentDescription = stringResource(R.string.settings_panel_expand_cd, radarTitle),
                                        )
                                    }
                                }
                            }
                        }
                        nearbyList(Modifier.weight(1f).fillMaxWidth(), true, availH >= 240.dp, isCompactHeight)
                    }
                }
            }
        }

        if (showAlertsSheet) {
            RadarPresenceAlertsBottomSheet(
                chatRangeEnabled = radarAlertChatRange,
                onChatRangeChange = host::setRadarAlertChatRange,
                drawDistanceEnabled = radarAlertDrawDistance,
                onDrawDistanceChange = host::setRadarAlertDrawDistance,
                regionEnabled = radarAlertRegion,
                onRegionChange = host::setRadarAlertRegion,
                localChatEnabled = radarAlertLocalChat,
                onLocalChatChange = host::setRadarAlertLocalChat,
                toastEnabled = radarAlertToast,
                onToastChange = host::setRadarAlertToast,
                soundEnabled = radarAlertSound,
                onSoundChange = host::setRadarAlertSound,
                backgroundEnabled = notifyRadarAlerts,
                onBackgroundChange = host::setNotifyRadarAlerts,
                onDismiss = { showAlertsSheet = false },
            )
        }
    }
}

@Composable
private fun RadarPlotPanel(
    host: ViewerHost,
    uiState: RadarUiState,
    modifier: Modifier,
    portraitLayout: Boolean = false,
    portraitScopeSize: Dp = 120.dp,
    chipBelowScope: Boolean = false,
    collapseToggle: (@Composable () -> Unit)? = null,
    onRadarPlotRecompose: (() -> Unit)?,
    nearby: List<NearbyAvatar>,
    contactSetState: ContactSetState,
    avatarMarkColors: Map<UUID, MiniMapMarkColor>,
    isObjectMode: Boolean,
    refPos: Vec3,
    nearbyObjects: List<AreaSearchItem>,
    mutedIds: Set<UUID>,
    hideNames: Boolean,
    hideLocation: Boolean,
    decorativeMotionAllowed: Boolean,
    tapToTeleportMode: Boolean,
    onTapToTeleportModeChange: (Boolean) -> Unit,
    listState: LazyListState,
    objectListState: LazyListState,
    uiScope: CoroutineScope,
    friendIdSet: Set<UUID>,
    displayedNearby: List<NearbyAvatar>,
    selectedAvatar: NearbyAvatar?,
) {
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val look = LocalLinkpointLook.current
    val primary = cs.primary
    val okColor = lp.ok
    val selfFill = cs.primary
    val mod = modifier
    with(uiState) {
        if (onRadarPlotRecompose != null) {
            onRadarPlotRecompose()
        }
        val agentPos by host.session.agentPosition.collectAsStateWithLifecycle()
        val selfPosArray = remember(agentPos) {
            agentPos?.let { floatArrayOf(it.x, it.y, it.z) }
        }
        val selfX = agentPos?.x ?: refPos.x
        val selfY = agentPos?.y ?: refPos.y
        val selfZ = agentPos?.z ?: refPos.z
        val radarSummary = remember(isObjectMode, nearby, nearbyObjects, friendIdSet, mutedIds, agentPos) {
            if (isObjectMode) {
                RadarAccessibility.summarizeRadarObjects(
                    nearbyObjects = nearbyObjects,
                    selfPosition = selfPosArray,
                )
            } else {
                RadarAccessibility.summarizeRadar(
                    nearby = nearby,
                    selfPosition = selfPosArray,
                    friendIds = friendIdSet,
                    mutedIds = mutedIds,
                )
            }
        }.asString()
        val nearestAvatar = remember(nearby, agentPos) {
            RadarAccessibility.findNearestAvatar(nearby, selfPosArray)
        }
        val nearestObject = remember(nearbyObjects) {
            RadarAccessibility.findNearestObject(nearbyObjects)
        }
        val nearestDistMeters: Float? = if (isObjectMode) {
            nearestObject?.distanceMeters
        } else {
            nearestAvatar?.let { av ->
                av.distance?.takeIf { it.isFinite() && it >= 0.0 }?.toFloat()
                    ?: hypot((av.x - selfX).toDouble(), (av.y - selfY).toDouble()).toFloat()
            }
        }
        val nearestBandLabel = nearestDistMeters?.let { dist ->
            when (RadarAccessibility.classifyDistanceBand(dist)) {
                RadarDistanceBand.WHISPER -> stringResource(R.string.radar_band_whisper)
                RadarDistanceBand.CHAT -> stringResource(R.string.radar_band_chat)
                RadarDistanceBand.SHOUT -> stringResource(R.string.radar_band_shout)
                RadarDistanceBand.OUT_OF_RANGE -> stringResource(R.string.radar_band_far)
            }
        }
        val nearestMeters = nearestDistMeters?.let {
            RadarAccessibility.saturatingRoundedMeters(it)
        }
        val nearestReadoutText = if (nearestMeters != null && nearestBandLabel != null) {
            stringResource(R.string.radar_nearest_readout, nearestMeters, nearestBandLabel)
        } else {
            stringResource(R.string.radar_nearest_none)
        }
        val reducedMotion = rememberReducedMotionEnabled()
        val pulseMotionActive = decorativeMotionAllowed && !reducedMotion
        val pulseScaleState: State<Float>?
        val pulseAlphaState: State<Float>?
        if (pulseMotionActive) {
            val infiniteTransition = rememberInfiniteTransition(label = "radar_self_pulse")
            pulseScaleState = infiniteTransition.animateFloat(
                initialValue = 1f,
                targetValue = 2.6f,
                animationSpec = infiniteRepeatable(
                    animation = tween(durationMillis = 2400, easing = FastOutSlowInEasing),
                    repeatMode = RepeatMode.Restart,
                ),
                label = "radar_self_pulse_scale",
            )
            pulseAlphaState = infiniteTransition.animateFloat(
                initialValue = 0.65f,
                targetValue = 0f,
                animationSpec = infiniteRepeatable(
                    animation = tween(durationMillis = 2400, easing = FastOutSlowInEasing),
                    repeatMode = RepeatMode.Restart,
                ),
                label = "radar_self_pulse_alpha",
            )
        } else {
            pulseScaleState = null
            pulseAlphaState = null
        }

        val look = LocalLinkpointLook.current
        val listSpacing = look.densityTokens.listSpacing
        val onSelectAvatar: (UUID) -> Unit = { avatarId ->
            selectedAvatarId = avatarId
            val idx = displayedNearby.indexOfFirst { it.id == avatarId }
            if (idx >= 0) {
                uiScope.launch { listState.animateScrollToItem(idx) }
            }
        }
        val onSelectObject: (Long) -> Unit = { localId ->
            selectedObjectLocalId = localId
            val idx = nearbyObjects.indexOfFirst { it.localId == localId }
            if (idx >= 0) {
                uiScope.launch { objectListState.animateScrollToItem(idx) }
            }
        }

        val tertiary = cs.tertiary
        val legendSurfaceColor = cs.surfaceContainer
        val legendWhisperColor = remember(primary, legendSurfaceColor) {
            ColorContrast.ensureMinContrast(primary, legendSurfaceColor, ColorContrast.WCAG_AA_TEXT)
        }
        val legendChatColor = remember(okColor, legendSurfaceColor) {
            ColorContrast.ensureMinContrast(okColor, legendSurfaceColor, ColorContrast.WCAG_AA_TEXT)
        }
        val legendShoutColor = remember(tertiary, legendSurfaceColor) {
            ColorContrast.ensureMinContrast(tertiary, legendSurfaceColor, ColorContrast.WCAG_AA_TEXT)
        }

        val scopeFrame: @Composable (Dp, Boolean) -> Unit = { scopeSize, compactScope ->
            RadarScope(
                host = host,
                nearby = nearby,
                contactSetState = contactSetState,
                avatarMarkColors = avatarMarkColors,
                friendIdSet = friendIdSet,
                mutedIds = mutedIds,
                hideNames = hideNames,
                hideLocation = hideLocation,
                tapToTeleportMode = tapToTeleportMode,
                isObjectMode = isObjectMode,
                nearbyObjects = nearbyObjects,
                selectedAvatar = selectedAvatar,
                selectedObjectLocalId = selectedObjectLocalId,
                selfX = selfX,
                selfY = selfY,
                selfZ = selfZ,
                radarSummary = radarSummary,
                nearestAvatar = nearestAvatar,
                nearestObject = nearestObject,
                nearestReadoutText = nearestReadoutText,
                pulseMotionActive = pulseMotionActive,
                pulseScaleState = pulseScaleState,
                pulseAlphaState = pulseAlphaState,
                onSelectAvatar = onSelectAvatar,
                onSelectObject = onSelectObject,
                modifier = Modifier.size(scopeSize),
                showRingLegend = false,
                showNearestReadout = false,
                compact = compactScope,
            )
        }

        if (portraitLayout) {
            val portraitGap = minOf(listSpacing, 2.dp)
            val horizontalGap = minOf(look.densityTokens.sectionSpacing, 8.dp)
            val isScaledText = currentEffectiveFontScale() > 1.15f
            Column(
                modifier = mod.padding(horizontal = LocalLinkpointDensity.current.listSpacing, vertical = 1.dp),
                verticalArrangement = Arrangement.spacedBy(portraitGap),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(horizontalGap),
                    verticalAlignment = Alignment.Top,
                ) {
                    scopeFrame(portraitScopeSize, true)
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(portraitGap),
                        horizontalAlignment = Alignment.Start,
                    ) {
                        if (isObjectMode) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(portraitGap),
                                verticalAlignment = Alignment.Top,
                            ) {
                                ThemedSurface(
                                    role = ThemedSurfaceRole.BADGE,
                                    modifier = Modifier
                                        .weight(1f)
                                        .testTag("radar_ring_legend"),
                                    shape = MaterialTheme.shapes.small,
                                    containerColor = cs.hudOverlaySurface(look),
                                    borderColor = cs.outlineVariant,
                                ) {
                                    FlowRow(
                                        modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.compactSpacing, vertical = 2.dp),
                                        horizontalArrangement = Arrangement.spacedBy(minOf(listSpacing, 4.dp)),
                                        verticalArrangement = Arrangement.spacedBy(1.dp), // guardrail-allow-literal-spacing: tight micro-gap between compact inline elements
                                    ) {
                                        RadarRingLegendRow(
                                            label = stringResource(R.string.radar_ring_whisper_label),
                                            color = legendWhisperColor,
                                        )
                                        RadarRingLegendRow(
                                            label = stringResource(R.string.radar_ring_chat_label),
                                            color = legendChatColor,
                                        )
                                        RadarRingLegendRow(
                                            label = stringResource(R.string.radar_ring_shout_label),
                                            color = legendShoutColor,
                                        )
                                    }
                                }
                                if (collapseToggle != null) {
                                    collapseToggle()
                                }
                            }
                        } else {
                            ThemedSurface(
                                role = ThemedSurfaceRole.BADGE,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("radar_ring_legend"),
                                shape = MaterialTheme.shapes.small,
                                containerColor = cs.hudOverlaySurface(look),
                                borderColor = cs.outlineVariant,
                            ) {
                                FlowRow(
                                    modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.compactSpacing, vertical = 2.dp),
                                    horizontalArrangement = Arrangement.spacedBy(minOf(listSpacing, 4.dp)),
                                    verticalArrangement = Arrangement.spacedBy(1.dp), // guardrail-allow-literal-spacing: tight micro-gap between compact inline elements
                                ) {
                                    RadarRingLegendRow(
                                        label = stringResource(R.string.radar_ring_whisper_label),
                                        color = legendWhisperColor,
                                    )
                                    RadarRingLegendRow(
                                        label = stringResource(R.string.radar_ring_chat_label),
                                        color = legendChatColor,
                                    )
                                    RadarRingLegendRow(
                                        label = stringResource(R.string.radar_ring_shout_label),
                                        color = legendShoutColor,
                                    )
                                }
                            }
                        }
                        ThemedSurface(
                            role = ThemedSurfaceRole.BADGE,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("radar_nearest_readout"),
                            shape = MaterialTheme.shapes.small,
                            containerColor = cs.hudOverlaySurface(look),
                            borderColor = cs.outlineVariant,
                        ) {
                            Text(
                                text = nearestReadoutText,
                                style = MaterialTheme.typography.labelSmall,
                                color = cs.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.compactSpacing, vertical = 2.dp),
                            )
                        }
                        if (!isObjectMode && !chipBelowScope) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(portraitGap),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                ThemedChip(
                                    selected = tapToTeleportMode,
                                    onClick = { onTapToTeleportModeChange(!tapToTeleportMode) },
                                    label = {
                                        Text(
                                            text = if (tapToTeleportMode) {
                                                stringResource(R.string.social_people_tap_radar_teleport)
                                            } else {
                                                stringResource(R.string.social_people_tap_radar_walk_to)
                                            },
                                            maxLines = if (isScaledText) 2 else 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    },
                                    modifier = Modifier
                                        .weight(1f)
                                        .testTag("radar_toggle_tap_mode"),
                                )
                                if (collapseToggle != null) {
                                    collapseToggle()
                                }
                            }
                        }
                    }
                }
                if (!isObjectMode && chipBelowScope) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(portraitGap),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        ThemedChip(
                            selected = tapToTeleportMode,
                            onClick = { onTapToTeleportModeChange(!tapToTeleportMode) },
                            label = {
                                Text(
                                    text = if (tapToTeleportMode) {
                                        stringResource(R.string.social_people_tap_radar_teleport)
                                    } else {
                                        stringResource(R.string.social_people_tap_radar_walk_to)
                                    },
                                    maxLines = if (isScaledText) 2 else 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            },
                            modifier = Modifier
                                .weight(1f)
                                .testTag("radar_toggle_tap_mode"),
                        )
                        if (collapseToggle != null) {
                            collapseToggle()
                        }
                    }
                }
                RadarShapeLegend(
                    friendColor = okColor,
                    residentColor = primary,
                    blockedColor = cs.error,
                    selfColor = selfFill,
                    compact = true,
                )
            }
        } else {
            BoxWithConstraints(modifier = mod) {
                val fontScale = currentEffectiveFontScale()
                val hPad = 10.dp
                val vPad = 6.dp
                val innerW = (maxWidth - hPad * 2).coerceAtLeast(0.dp)
                val innerH = (maxHeight - vPad * 2).coerceAtLeast(0.dp)
                val useSidecarRow = maxWidth >= maxHeight * 1.1f ||
                    maxHeight < (220.dp * fontScale.coerceAtLeast(1f))
                val panelGap = if (useSidecarRow) minOf(listSpacing, 6.dp) else listSpacing
                val metadataGap = minOf(listSpacing, 4.dp)

                val metadataColumn: @Composable (Modifier) -> Unit = { metaMod ->
                    Column(
                        modifier = metaMod.verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(metadataGap),
                        horizontalAlignment = Alignment.Start,
                    ) {
                        if (!isObjectMode) {
                            ThemedChip(
                                selected = tapToTeleportMode,
                                onClick = { onTapToTeleportModeChange(!tapToTeleportMode) },
                                label = {
                                    Text(
                                        text = if (tapToTeleportMode) {
                                            stringResource(R.string.social_people_tap_radar_teleport)
                                        } else {
                                            stringResource(R.string.social_people_tap_radar_walk_to)
                                        },
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                },
                                modifier = Modifier.testTag("radar_toggle_tap_mode"),
                            )
                        }
                        ThemedSurface(
                            role = ThemedSurfaceRole.BADGE,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("radar_nearest_readout"),
                            shape = MaterialTheme.shapes.small,
                            containerColor = cs.hudOverlaySurface(look),
                            borderColor = cs.outlineVariant,
                        ) {
                            Text(
                                text = nearestReadoutText,
                                style = MaterialTheme.typography.labelSmall,
                                color = cs.onSurfaceVariant,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.textButtonHorizontalPadding, vertical = 3.dp),
                            )
                        }
                        ThemedSurface(
                            role = ThemedSurfaceRole.BADGE,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("radar_ring_legend"),
                            shape = MaterialTheme.shapes.small,
                            containerColor = cs.hudOverlaySurface(look),
                            borderColor = cs.outlineVariant,
                        ) {
                            FlowRow(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = LocalLinkpointDensity.current.textButtonHorizontalPadding, vertical = LocalLinkpointDensity.current.microSpacing),
                                horizontalArrangement = Arrangement.spacedBy(listSpacing),
                                verticalArrangement = Arrangement.spacedBy(metadataGap),
                            ) {
                                RadarRingLegendRow(
                                    label = stringResource(R.string.radar_ring_whisper_label),
                                    color = legendWhisperColor,
                                )
                                RadarRingLegendRow(
                                    label = stringResource(R.string.radar_ring_chat_label),
                                    color = legendChatColor,
                                )
                                RadarRingLegendRow(
                                    label = stringResource(R.string.radar_ring_shout_label),
                                    color = legendShoutColor,
                                )
                            }
                        }
                        RadarShapeLegend(
                            friendColor = okColor,
                            residentColor = primary,
                            blockedColor = cs.error,
                            selfColor = selfFill,
                            compact = useSidecarRow,
                        )
                    }
                }

                if (useSidecarRow) {
                    val scopeSize = minOf(innerH, innerW * 0.42f).coerceAtLeast(0.dp)
                    Row(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = hPad, vertical = vPad),
                        horizontalArrangement = Arrangement.spacedBy(panelGap),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        scopeFrame(scopeSize, true)
                        metadataColumn(Modifier.weight(1f).fillMaxHeight())
                    }
                } else {
                    val scopeSize = minOf(innerW, innerH * 0.55f).coerceAtLeast(0.dp)
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = hPad, vertical = vPad),
                        verticalArrangement = Arrangement.spacedBy(panelGap),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        scopeFrame(scopeSize, false)
                        metadataColumn(Modifier.weight(1f).fillMaxWidth())
                    }
                }
            }
        }
    }
}

/**
 * Self-contained interactive polar Radar scope shared between [RadarScreen] and
 * [PersistentRadarMapPane] without mounting the avatar list or filter controls.
 */
@Composable
internal fun RadarScope(
    host: ViewerHost,
    selectedAvatarId: UUID?,
    onSelectAvatar: (UUID) -> Unit,
    modifier: Modifier = Modifier,
    tapToTeleportMode: Boolean = false,
) {
    val nearby by host.session.nearby.collectAsStateWithLifecycle()
    val friends by host.session.friends.collectAsStateWithLifecycle()
    val mutedIds by host.session.mutedIds.collectAsStateWithLifecycle()
    val contactSetState by host.contactSetState.collectAsStateWithLifecycle()
    val avatarMarkColors by host.avatarMarkColors.collectAsStateWithLifecycle()
    val agentPos by host.session.agentPosition.collectAsStateWithLifecycle()
    val rlvaEnabled by host.rlvaEnabled.collectAsStateWithLifecycle()
    val rlvaRestrictions by host.session.rlvaRestrictions.collectAsStateWithLifecycle()
    val decorativeMotionAllowed = LocalDecorativeMotionAllowed.current

    val hideNames = remember(rlvaEnabled, rlvaRestrictions) {
        rlvaEnabled && !host.session.rlva.canShowNames()
    }
    val hideLocation = remember(rlvaEnabled, rlvaRestrictions) {
        rlvaEnabled && !host.session.rlva.canShowLocation()
    }
    val friendIdSet = remember(friends) { friends.mapTo(HashSet()) { it.id } }
    val selfPosArray = remember(agentPos) {
        agentPos?.let { floatArrayOf(it.x, it.y, it.z) }
    }
    val selfX = agentPos?.x ?: 128f
    val selfY = agentPos?.y ?: 128f
    val selfZ = agentPos?.z ?: 30f
    val selectedAvatar = remember(nearby, selectedAvatarId) {
        selectedAvatarId?.let { id -> nearby.firstOrNull { it.id == id } }
    }
    val radarSummary = remember(nearby, friendIdSet, mutedIds, agentPos) {
        RadarAccessibility.summarizeRadar(
            nearby = nearby,
            selfPosition = selfPosArray,
            friendIds = friendIdSet,
            mutedIds = mutedIds,
        )
    }.asString()
    val nearestAvatar = remember(nearby, agentPos) {
        RadarAccessibility.findNearestAvatar(nearby, selfPosArray)
    }
    val nearestDistMeters = nearestAvatar?.let { av ->
        av.distance?.takeIf { it.isFinite() && it >= 0.0 }?.toFloat()
            ?: hypot((av.x - selfX).toDouble(), (av.y - selfY).toDouble()).toFloat()
    }
    val nearestBandLabel = nearestDistMeters?.let { dist ->
        when (RadarAccessibility.classifyDistanceBand(dist)) {
            RadarDistanceBand.WHISPER -> stringResource(R.string.radar_band_whisper)
            RadarDistanceBand.CHAT -> stringResource(R.string.radar_band_chat)
            RadarDistanceBand.SHOUT -> stringResource(R.string.radar_band_shout)
            RadarDistanceBand.OUT_OF_RANGE -> stringResource(R.string.radar_band_far)
        }
    }
    val nearestMeters = nearestDistMeters?.let { RadarAccessibility.saturatingRoundedMeters(it) }
    val nearestReadoutText = if (nearestMeters != null && nearestBandLabel != null) {
        stringResource(R.string.radar_nearest_readout, nearestMeters, nearestBandLabel)
    } else {
        stringResource(R.string.radar_nearest_none)
    }
    val reducedMotion = rememberReducedMotionEnabled()
    val pulseMotionActive = decorativeMotionAllowed && !reducedMotion
    val pulseScaleState: State<Float>?
    val pulseAlphaState: State<Float>?
    if (pulseMotionActive) {
        val infiniteTransition = rememberInfiniteTransition(label = "radar_scope_self_pulse")
        pulseScaleState = infiniteTransition.animateFloat(
            initialValue = 1f,
            targetValue = 2.6f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 2400, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Restart,
            ),
            label = "radar_scope_self_pulse_scale",
        )
        pulseAlphaState = infiniteTransition.animateFloat(
            initialValue = 0.65f,
            targetValue = 0f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 2400, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Restart,
            ),
            label = "radar_scope_self_pulse_alpha",
        )
    } else {
        pulseScaleState = null
        pulseAlphaState = null
    }

    RadarScope(
        host = host,
        nearby = nearby,
        contactSetState = contactSetState,
        avatarMarkColors = avatarMarkColors,
        friendIdSet = friendIdSet,
        mutedIds = mutedIds,
        hideNames = hideNames,
        hideLocation = hideLocation,
        tapToTeleportMode = tapToTeleportMode,
        isObjectMode = false,
        nearbyObjects = emptyList(),
        selectedAvatar = selectedAvatar,
        selectedObjectLocalId = null,
        selfX = selfX,
        selfY = selfY,
        selfZ = selfZ,
        radarSummary = radarSummary,
        nearestAvatar = nearestAvatar,
        nearestObject = null,
        nearestReadoutText = nearestReadoutText,
        pulseMotionActive = pulseMotionActive,
        pulseScaleState = pulseScaleState,
        pulseAlphaState = pulseAlphaState,
        onSelectAvatar = onSelectAvatar,
        onSelectObject = {},
        modifier = modifier,
    )
}

@Composable
internal fun RadarScope(
    host: ViewerHost,
    nearby: List<NearbyAvatar>,
    contactSetState: ContactSetState,
    avatarMarkColors: Map<UUID, MiniMapMarkColor>,
    friendIdSet: Set<UUID>,
    mutedIds: Set<UUID>,
    hideNames: Boolean,
    hideLocation: Boolean,
    tapToTeleportMode: Boolean,
    isObjectMode: Boolean,
    nearbyObjects: List<AreaSearchItem>,
    selectedAvatar: NearbyAvatar?,
    selectedObjectLocalId: Long?,
    selfX: Float,
    selfY: Float,
    selfZ: Float,
    radarSummary: String,
    nearestAvatar: NearbyAvatar?,
    nearestObject: AreaSearchItem?,
    nearestReadoutText: String,
    pulseMotionActive: Boolean,
    pulseScaleState: State<Float>?,
    pulseAlphaState: State<Float>?,
    onSelectAvatar: (UUID) -> Unit,
    onSelectObject: (Long) -> Unit,
    modifier: Modifier = Modifier,
    showRingLegend: Boolean = true,
    showNearestReadout: Boolean = true,
    compact: Boolean = false,
) {
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val look = LocalLinkpointLook.current
    val radarShape = look.cardShape
    val radarSurfaceColor = look.tileSurface
    val primary = cs.primary
    val tertiary = cs.tertiary
    val outline = cs.outlineVariant
    val okColor = lp.ok

    val legendSurfaceColor = cs.surfaceContainer
    val legendWhisperColor = remember(primary, legendSurfaceColor) {
        ColorContrast.ensureMinContrast(primary, legendSurfaceColor, ColorContrast.WCAG_AA_TEXT)
    }
    val legendChatColor = remember(okColor, legendSurfaceColor) {
        ColorContrast.ensureMinContrast(okColor, legendSurfaceColor, ColorContrast.WCAG_AA_TEXT)
    }
    val legendShoutColor = remember(tertiary, legendSurfaceColor) {
        ColorContrast.ensureMinContrast(tertiary, legendSurfaceColor, ColorContrast.WCAG_AA_TEXT)
    }

    ThemedSurface(
        role = ThemedSurfaceRole.CARD,
        modifier = modifier.testTag("radar_scope_frame"),
        shape = radarShape,
        containerColor = radarSurfaceColor,
        border = look.cardBorder,
        borderColor = outline,
    ) {
        Box(Modifier.fillMaxSize().padding(if (compact) LocalLinkpointDensity.current.microSpacing else LocalLinkpointDensity.current.compactSpacing)) {
            RadarPlotCanvas(
                host = host,
                radarSurfaceColor = radarSurfaceColor,
                nearby = nearby,
                contactSetState = contactSetState,
                avatarMarkColors = avatarMarkColors,
                isObjectMode = isObjectMode,
                nearbyObjects = nearbyObjects,
                mutedIds = mutedIds,
                hideNames = hideNames,
                hideLocation = hideLocation,
                tapToTeleportMode = tapToTeleportMode,
                friendIdSet = friendIdSet,
                selectedAvatar = selectedAvatar,
                selectedObjectLocalId = selectedObjectLocalId,
                selfX = selfX,
                selfY = selfY,
                selfZ = selfZ,
                radarSummary = radarSummary,
                nearestAvatar = nearestAvatar,
                nearestObject = nearestObject,
                pulseMotionActive = pulseMotionActive,
                pulseScaleState = pulseScaleState,
                pulseAlphaState = pulseAlphaState,
                onSelectAvatar = onSelectAvatar,
                onSelectObject = onSelectObject,
            )
            if (showRingLegend) {
                // Top-right stacked micro ring legend
                ThemedSurface(
                    role = ThemedSurfaceRole.BADGE,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(LocalLinkpointDensity.current.microSpacing)
                        .testTag("radar_ring_legend"),
                    shape = MaterialTheme.shapes.small,
                    containerColor = cs.hudOverlaySurface(look),
                    borderColor = cs.outlineVariant,
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.textButtonHorizontalPadding, vertical = LocalLinkpointDensity.current.microSpacing),
                        horizontalAlignment = Alignment.End,
                        verticalArrangement = Arrangement.spacedBy(2.dp), // guardrail-allow-literal-spacing: tight micro-gap between compact inline elements
                    ) {
                        RadarRingLegendRow(
                            label = stringResource(R.string.radar_ring_whisper_label),
                            color = legendWhisperColor,
                        )
                        RadarRingLegendRow(
                            label = stringResource(R.string.radar_ring_chat_label),
                            color = legendChatColor,
                        )
                        RadarRingLegendRow(
                            label = stringResource(R.string.radar_ring_shout_label),
                            color = legendShoutColor,
                        )
                    }
                }
            }

            if (showNearestReadout) {
                // Bottom-left quiet nearest-target readout
                ThemedSurface(
                    role = ThemedSurfaceRole.BADGE,
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(if (compact) 2.dp else LocalLinkpointDensity.current.microSpacing)
                        .testTag("radar_nearest_readout"),
                    shape = MaterialTheme.shapes.small,
                    containerColor = cs.hudOverlaySurface(look),
                    borderColor = cs.outlineVariant,
                ) {
                    Text(
                        text = nearestReadoutText,
                        style = MaterialTheme.typography.labelSmall,
                        color = cs.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(
                            horizontal = if (compact) LocalLinkpointDensity.current.compactSpacing else LocalLinkpointDensity.current.textButtonHorizontalPadding,
                            vertical = if (compact) 2.dp else LocalLinkpointDensity.current.microSpacing,
                        ),
                    )
                }
            }
        }
    }
}

@Composable
private fun RadarPlotCanvas(
    host: ViewerHost,
    radarSurfaceColor: Color,
    nearby: List<NearbyAvatar>,
    contactSetState: ContactSetState,
    avatarMarkColors: Map<UUID, MiniMapMarkColor>,
    isObjectMode: Boolean,
    nearbyObjects: List<AreaSearchItem>,
    mutedIds: Set<UUID>,
    hideNames: Boolean,
    hideLocation: Boolean,
    tapToTeleportMode: Boolean,
    friendIdSet: Set<UUID>,
    selectedAvatar: NearbyAvatar?,
    selectedObjectLocalId: Long?,
    selfX: Float,
    selfY: Float,
    selfZ: Float,
    radarSummary: String,
    nearestAvatar: NearbyAvatar?,
    nearestObject: AreaSearchItem?,
    pulseMotionActive: Boolean,
    pulseScaleState: State<Float>?,
    pulseAlphaState: State<Float>?,
    onSelectAvatar: (UUID) -> Unit,
    onSelectObject: (Long) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val navChrome = LocalLinkpointLayout.current.navChrome
    val crtEnabled = LocalCrtEffectsEnabled.current
    val reducedMotion = rememberReducedMotionEnabled() || LocalLinkpointMotion.current.isMotionCollapsed
    val highContrast = rememberHighContrastEnabled()
    val primary = cs.primary
    val secondary = cs.secondary
    val tertiary = cs.tertiary
    val subtlePrimaryTint = cs.subtleContainerTint(ContainerTone.PRIMARY, alpha = 0.10f)
    val outline = cs.outlineVariant
    val reticleStroke = lp.trackOutline
    val okColor = lp.ok
    val specularHighlight = lp.specularHighlight
    val selfFill = cs.primary
    val selfHalo = cs.background
    fun bandColorFor(band: RadarDistanceBand): Color = radarBandColor(band, cs, lp)
    val textMeasurer = rememberTextMeasurer()
    val labelSmallTypography = MaterialTheme.typography.labelSmall
    val badgeTextStyle = remember(labelSmallTypography) {
        labelSmallTypography.copy(
            fontWeight = FontWeight.Bold,
        )
    }
    val shoutRingDashEffect = remember { PathEffect.dashPathEffect(floatArrayOf(8f, 6f)) }
    val friendHaloPath = remember { Path() }
    val friendDiamondPath = remember { Path() }

    val whisperRingColor = remember(primary, radarSurfaceColor) {
        ColorContrast.ensureMinContrast(
            fg = primary,
            bg = radarSurfaceColor,
            minRatio = ColorContrast.WCAG_AA_CHROME,
        )
    }
    val chatRingColor = remember(okColor, radarSurfaceColor) {
        ColorContrast.ensureMinContrast(
            fg = okColor,
            bg = radarSurfaceColor,
            minRatio = ColorContrast.WCAG_AA_CHROME,
        )
    }
    val shoutRingColor = remember(tertiary, radarSurfaceColor) {
        ColorContrast.ensureMinContrast(
            fg = tertiary,
            bg = radarSurfaceColor,
            minRatio = ColorContrast.WCAG_AA_CHROME,
        )
    }
    val cyberpunkRadarColors = remember(navChrome, primary, secondary, tertiary, okColor, radarSurfaceColor) {
        if (navChrome == NavChrome.CYBERPUNK) {
            resolveCyberpunkRadarColors(
                primary = primary,
                secondary = secondary,
                tertiary = tertiary,
                okColor = okColor,
                radarSurfaceColor = radarSurfaceColor,
            )
        } else {
            null
        }
    }
    val artDecoRadarColors = remember(
        navChrome,
        lp.metallic,
        primary,
        secondary,
        tertiary,
        okColor,
        radarSurfaceColor,
        reducedMotion,
        highContrast,
    ) {
        if (navChrome == NavChrome.LEFT_RAIL) {
            resolveArtDecoRadarColors(
                metallic = lp.metallic,
                primary = primary,
                secondary = secondary,
                tertiary = tertiary,
                okColor = okColor,
                radarSurfaceColor = radarSurfaceColor,
                reducedMotion = reducedMotion,
                highContrast = highContrast,
            )
        } else {
            null
        }
    }
    val positiveElevColor = remember(primary, radarSurfaceColor) {
        ColorContrast.ensureMinContrast(
            fg = primary,
            bg = radarSurfaceColor,
            minRatio = ColorContrast.WCAG_AA_TEXT,
        )
    }
    val negativeElevColor = remember(cs.error, radarSurfaceColor) {
        ColorContrast.ensureMinContrast(
            fg = cs.error,
            bg = radarSurfaceColor,
            minRatio = ColorContrast.WCAG_AA_TEXT,
        )
    }
    val levelElevColor = remember(cs.onSurfaceVariant, radarSurfaceColor) {
        ColorContrast.ensureMinContrast(
            fg = cs.onSurfaceVariant,
            bg = radarSurfaceColor,
            minRatio = ColorContrast.WCAG_AA_TEXT,
        )
    }
    val positiveElevTextStyle = remember(badgeTextStyle, positiveElevColor) {
        badgeTextStyle.copy(color = positiveElevColor)
    }
    val negativeElevTextStyle = remember(badgeTextStyle, negativeElevColor) {
        badgeTextStyle.copy(color = negativeElevColor)
    }
    val levelElevTextStyle = remember(badgeTextStyle, levelElevColor) {
        badgeTextStyle.copy(color = levelElevColor)
    }
    val elevationTagCache = remember(
        textMeasurer,
        badgeTextStyle,
        positiveElevColor,
        negativeElevColor,
        levelElevColor,
    ) {
        RadarElevationTagCache<TextLayoutResult>()
    }
    val radarShape = LocalLinkpointLook.current.cardShape
    val pipBoyTokens = remember(cs, lp) {
        resolvePipBoyRuntimeContrastTokens(
            colorScheme = cs,
            isLight = lp.isLight,
            trackOutline = lp.trackOutline,
        )
    }

    val activateRegionCenter: () -> Unit = {
        val safeZ = host.session.agentPosition.value?.z ?: 30f
        if (tapToTeleportMode) {
            val _ = runConnectedSessionAction(host.session) {
                host.session.teleportLocal(128f, 128f, safeZ)
            }
        } else {
            host.session.startAutoPilotTo(128f, 128f, safeZ)
        }
    }
    Canvas(
        Modifier
            .fillMaxSize()
            .testTag("radar_canvas")
            .linkpointFocusable(shape = radarShape)
            .onKeyEvent { event ->
                RadarAccessibility.handleRadarKeyEvent(
                    key = event.key,
                    type = event.type,
                    onActivate = {
                        if (isObjectMode) {
                            nearestObject?.let { obj ->
                                onSelectObject(obj.localId)
                            }
                        } else if (nearestAvatar != null) {
                            onSelectAvatar(nearestAvatar.id)
                        } else {
                            activateRegionCenter()
                        }
                    },
                )
            }
            .let { mod ->
                val radarResources = LocalContext.current.resources
                val radarSemanticsLabels = RadarAccessibility.RadarCanvasSemanticsLabels(
                    nearestObjectFallback = stringResource(R.string.social_radar_nearest_object_fallback),
                    nearestResidentFallback = stringResource(R.string.social_radar_nearest_resident_fallback),
                    formatSelectTarget = { target ->
                        radarResources.getString(R.string.social_radar_action_select_target, target)
                    },
                    teleportToCenter = stringResource(R.string.social_radar_action_teleport_center),
                    walkToCenter = stringResource(R.string.social_radar_action_walk_center),
                    objectRadarMode = stringResource(R.string.social_radar_state_object_mode),
                    tapModeTeleport = stringResource(R.string.social_radar_state_tap_teleport),
                    tapModeWalkTo = stringResource(R.string.social_radar_state_tap_walk),
                )
                mod.semantics(
                    properties = RadarAccessibility.buildRadarCanvasSemantics(
                        summary = radarSummary,
                        nearestAvatar = nearestAvatar,
                        nearestObject = nearestObject,
                        isObjectMode = isObjectMode,
                        tapToTeleportMode = tapToTeleportMode,
                        hideNames = hideNames,
                        onSelectNearest = { avatar -> onSelectAvatar(avatar.id) },
                        onSelectNearestObject = { obj -> onSelectObject(obj.localId) },
                        onActivateCenter = if (isObjectMode) null else activateRegionCenter,
                        labels = radarSemanticsLabels,
                    ),
                )
            }
            .pointerInput(isObjectMode, nearby, nearbyObjects, selfX, selfY, tapToTeleportMode) {
                detectTapGestures { offset ->
                    val w = size.width.toFloat()
                    val h = size.height.toFloat()
                    val hitRadiusPx = 24.dp.toPx()
                    if (isObjectMode) {
                        val hitObj = RadarAccessibility.hitTestObjectOnCanvas(
                            tapX = offset.x,
                            tapY = offset.y,
                            selfX = selfX,
                            selfY = selfY,
                            canvasWidth = w,
                            canvasHeight = h,
                            nearbyObjects = nearbyObjects,
                            hitRadiusPx = hitRadiusPx,
                        )
                        if (hitObj != null) {
                            onSelectObject(hitObj.localId)
                        }
                    } else {
                        val hit = RadarAccessibility.hitTestAvatarOnCanvas(
                            tapX = offset.x,
                            tapY = offset.y,
                            selfX = selfX,
                            selfY = selfY,
                            canvasWidth = w,
                            canvasHeight = h,
                            nearby = nearby,
                            hitRadiusPx = hitRadiusPx,
                        )
                        if (hit != null) {
                            onSelectAvatar(hit.id)
                        } else {
                            val (rx, ry) = RadarAccessibility.polarCanvasOffsetToRegionCoords(
                                tapX = offset.x,
                                tapY = offset.y,
                                selfX = selfX,
                                selfY = selfY,
                                canvasWidth = w,
                                canvasHeight = h,
                            )
                            val safeZ = host.session.agentPosition.value?.z ?: 30f
                            if (tapToTeleportMode) {
                                val _ = runConnectedSessionAction(host.session) {
                                    host.session.teleportLocal(rx, ry, safeZ)
                                }
                            } else {
                                host.session.startAutoPilotTo(rx, ry, safeZ)
                            }
                        }
                    }
                }
            },
    ) {
        val scopeCenter = Offset(size.width / 2f, size.height / 2f)
        val whisperRadius = RadarAccessibility.polarRingRadiusPx(
            RadarAccessibility.WHISPER_RANGE_METERS,
            size.width,
            size.height,
        )
        val chatRadius = RadarAccessibility.polarRingRadiusPx(
            RadarAccessibility.SAY_RANGE_METERS,
            size.width,
            size.height,
        )
        val shoutRadius = RadarAccessibility.polarRingRadiusPx(
            RadarAccessibility.SHOUT_RANGE_METERS,
            size.width,
            size.height,
        )

        // Subtle background grid
        val gridStep = 28.dp.toPx().coerceAtLeast(16f)
        val gridColor = outline.copy(alpha = 0.22f)
        var gx = gridStep
        while (gx < size.width) {
            drawLine(gridColor, Offset(gx, 0f), Offset(gx, size.height), strokeWidth = 1f)
            gx += gridStep
        }
        var gy = gridStep
        while (gy < size.height) {
            drawLine(gridColor, Offset(0f, gy), Offset(size.width, gy), strokeWidth = 1f)
            gy += gridStep
        }

        val radarProfile = LookResolver.radarChromeProfileFor(navChrome)

        // Cardinal crosshair axes centered on self (Pip-Boy delegates crosshairs + 16 ticks to shared helper)
        val crosshairColor = when (radarProfile.crosshairStyle) {
            RadarCrosshairStyle.STARGATE_RETICLE -> reticleStroke.copy(alpha = 0.55f)
            RadarCrosshairStyle.CYBERPUNK -> requireNotNull(cyberpunkRadarColors).crosshair
            RadarCrosshairStyle.TOP_PIVOT_PRIMARY -> primary.copy(alpha = 0.45f)
            RadarCrosshairStyle.ART_DECO -> requireNotNull(artDecoRadarColors).crosshair
            RadarCrosshairStyle.PIP_BOY_DELEGATED -> null
            RadarCrosshairStyle.STANDARD_OUTLINE -> outline.copy(alpha = 0.40f)
        }
        if (crosshairColor != null) {
            drawLine(
                color = crosshairColor,
                start = Offset(scopeCenter.x, 0f),
                end = Offset(scopeCenter.x, size.height),
                strokeWidth = 1f,
            )
            drawLine(
                color = crosshairColor,
                start = Offset(0f, scopeCenter.y),
                end = Offset(size.width, scopeCenter.y),
                strokeWidth = 1f,
            )
        }

        // Design-pack tactical perimeter accents aligned to polar shoutRadius
        drawRadarTacticalPerimeter(
            navChrome = navChrome,
            scopeCenter = scopeCenter,
            shoutRadius = shoutRadius,
            primary = primary,
            secondary = secondary,
            subtlePrimaryTint = subtlePrimaryTint,
            reticleStroke = reticleStroke,
            reticleHalo = lp.reticleHalo,
            specularHighlight = specularHighlight,
            radarSurfaceColor = radarSurfaceColor,
            cyberpunkRadarColors = cyberpunkRadarColors,
            pipBoyTokens = pipBoyTokens,
            artDecoRadarColors = artDecoRadarColors,
        )

        // Three concentric self-centered polar rings: SHOUT 100m, CHAT 20m, WHISPER 10m
        drawCircle(
            color = when (radarProfile.ringStyle) {
                RadarRingStyle.CYBERPUNK -> requireNotNull(cyberpunkRadarColors).shoutRing
                RadarRingStyle.ART_DECO -> requireNotNull(artDecoRadarColors).shoutRing
                RadarRingStyle.PIP_BOY -> shoutRingColor.copy(alpha = PIP_BOY_SHOUT_RING_ALPHA)
                RadarRingStyle.STANDARD -> shoutRingColor.copy(alpha = 0.45f)
            },
            radius = shoutRadius,
            center = scopeCenter,
            style = Stroke(
                width = if (navChrome == NavChrome.M3_EXPRESSIVE) 2f else 1.4f,
                pathEffect = shoutRingDashEffect,
            ),
        )
        drawCircle(
            color = when (radarProfile.ringStyle) {
                RadarRingStyle.CYBERPUNK -> requireNotNull(cyberpunkRadarColors).chatRing

                RadarRingStyle.ART_DECO -> requireNotNull(artDecoRadarColors).chatRing

                RadarRingStyle.PIP_BOY,
                RadarRingStyle.STANDARD,
                -> chatRingColor.copy(alpha = 0.55f)
            },
            radius = chatRadius,
            center = scopeCenter,
            style = Stroke(width = if (navChrome == NavChrome.M3_EXPRESSIVE) 2f else 1.5f),
        )
        drawCircle(
            color = when (radarProfile.ringStyle) {
                RadarRingStyle.CYBERPUNK -> requireNotNull(cyberpunkRadarColors).whisperRing
                RadarRingStyle.ART_DECO -> requireNotNull(artDecoRadarColors).whisperRing
                RadarRingStyle.PIP_BOY -> whisperRingColor.copy(alpha = PIP_BOY_WHISPER_RING_ALPHA)
                RadarRingStyle.STANDARD -> whisperRingColor.copy(alpha = 0.65f)
            },
            radius = whisperRadius,
            center = scopeCenter,
            style = Stroke(width = if (navChrome == NavChrome.M3_EXPRESSIVE) 2.2f else 1.6f),
        )

        // Directional heading cone anchored at scope center
        val coneRadius = (chatRadius * 1.15f).coerceAtLeast(24f)
        val yawDeg = -Math.toDegrees(host.session.bodyYawRadians.toDouble()).toFloat()
        val coneAlpha = radarHeadingConeAlpha(navChrome = navChrome, crtEnabled = crtEnabled)
        drawArc(
            color = primary.copy(alpha = coneAlpha),
            startAngle = yawDeg - 25f,
            sweepAngle = 50f,
            useCenter = true,
            topLeft = Offset(scopeCenter.x - coneRadius, scopeCenter.y - coneRadius),
            size = Size(coneRadius * 2f, coneRadius * 2f),
        )

        fun drawElevationTag(blipPos: Offset, zDelta: Int, isSelectedTarget: Boolean) {
            if (hideLocation) return
            if (zDelta == 0 && !isSelectedTarget) return
            val layoutResult = elevationTagCache.getOrPut(zDelta) {
                val labelText = RadarElevationLogic.formatElevationDelta(zDelta)
                val labelStyle = when {
                    zDelta > 0 -> positiveElevTextStyle
                    zDelta < 0 -> negativeElevTextStyle
                    else -> levelElevTextStyle
                }
                textMeasurer.measure(
                    text = labelText,
                    style = labelStyle,
                )
            }
            val tx = (blipPos.x - layoutResult.size.width / 2f)
                .coerceIn(2f, (size.width - layoutResult.size.width - 2f).coerceAtLeast(2f))
            val ty = (blipPos.y - 14f - layoutResult.size.height)
                .coerceIn(2f, (size.height - layoutResult.size.height - 2f).coerceAtLeast(2f))
            drawText(
                textLayoutResult = layoutResult,
                topLeft = Offset(tx, ty),
            )
        }

        if (isObjectMode) {
            for (obj in nearbyObjects) {
                val p = RadarAccessibility.polarCoordsToCanvasOffset(
                    targetX = obj.worldPos.x,
                    targetY = obj.worldPos.y,
                    selfX = selfX,
                    selfY = selfY,
                    canvasWidth = size.width,
                    canvasHeight = size.height,
                )
                val isSelectedObj = selectedObjectLocalId == obj.localId
                val band = RadarAccessibility.classifyDistanceBand(obj.distanceMeters)
                val blipColor = bandColorFor(band)
                val zDelta = RadarElevationLogic.computeElevationDeltaMeters(obj.worldPos.z, selfZ)
                if (isSelectedObj) {
                    drawCircle(
                        color = blipColor,
                        radius = 14f,
                        center = p,
                        style = Stroke(width = 2.5f),
                    )
                }
                // Square blip for objects
                val haloHalf = 7.5f
                val half = 5.5f
                drawRect(
                    color = selfHalo,
                    topLeft = Offset(p.x - haloHalf, p.y - haloHalf),
                    size = Size(haloHalf * 2f, haloHalf * 2f),
                )
                drawRect(
                    color = blipColor,
                    topLeft = Offset(p.x - half, p.y - half),
                    size = Size(half * 2f, half * 2f),
                )
                zDelta?.let { drawElevationTag(p, it, isSelectedObj) }
            }
        } else {
            for (a in nearby) {
                val p = RadarAccessibility.polarCoordsToCanvasOffset(
                    targetX = a.x.toFloat(),
                    targetY = a.y.toFloat(),
                    selfX = selfX,
                    selfY = selfY,
                    canvasWidth = size.width,
                    canvasHeight = size.height,
                )
                val isSelected = selectedAvatar?.id == a.id
                val distM = a.distance?.toFloat()
                    ?: hypot((a.x - selfX).toDouble(), (a.y - selfY).toDouble()).toFloat()
                val band = RadarAccessibility.classifyDistanceBand(distM)
                val bandColor = bandColorFor(band)
                val zDelta = RadarElevationLogic.computeElevationDeltaMeters(a.z.toFloat(), selfZ)
                if (isSelected) {
                    drawCircle(
                        color = bandColor,
                        radius = 14f,
                        center = p,
                        style = Stroke(width = 2.5f),
                    )
                }
                when (RadarAccessibility.resolveMarkerKind(a.id, friendIdSet, mutedIds)) {
                    RadarMarkerKind.FRIEND -> {
                        val customArgb = avatarMarkColors[a.id]?.argb
                            ?: ContactSets.resolve(contactSetState, a.id, isBlocked = false).colorArgb
                        val tintedColor = customArgb?.let {
                            contrastSafeContactColor(
                                colorArgb = it,
                                surface = radarSurfaceColor,
                                minRatio = ColorContrast.WCAG_AA_CHROME,
                            )
                        }
                        friendHaloPath.reset()
                        friendHaloPath.moveTo(p.x, p.y - 10f)
                        friendHaloPath.lineTo(p.x + 10f, p.y)
                        friendHaloPath.lineTo(p.x, p.y + 10f)
                        friendHaloPath.lineTo(p.x - 10f, p.y)
                        friendHaloPath.close()

                        friendDiamondPath.reset()
                        friendDiamondPath.moveTo(p.x, p.y - 7.5f)
                        friendDiamondPath.lineTo(p.x + 7.5f, p.y)
                        friendDiamondPath.lineTo(p.x, p.y + 7.5f)
                        friendDiamondPath.lineTo(p.x - 7.5f, p.y)
                        friendDiamondPath.close()

                        drawPath(friendHaloPath, color = selfHalo)
                        drawPath(friendDiamondPath, color = tintedColor ?: bandColor)
                        drawPath(friendDiamondPath, color = selfHalo, style = Stroke(width = 1.25f))
                    }

                    RadarMarkerKind.BLOCKED -> {
                        val haloHalf = 9f
                        val half = 7f
                        drawRect(
                            color = selfHalo,
                            topLeft = Offset(p.x - haloHalf, p.y - haloHalf),
                            size = Size(haloHalf * 2f, haloHalf * 2f),
                        )
                        drawRect(
                            color = cs.error,
                            topLeft = Offset(p.x - half, p.y - half),
                            size = Size(half * 2f, half * 2f),
                            style = Stroke(width = 2f),
                        )
                        val cross = 4.5f
                        drawLine(
                            color = cs.error,
                            start = Offset(p.x - cross, p.y - cross),
                            end = Offset(p.x + cross, p.y + cross),
                            strokeWidth = 2f,
                        )
                        drawLine(
                            color = cs.error,
                            start = Offset(p.x + cross, p.y - cross),
                            end = Offset(p.x - cross, p.y + cross),
                            strokeWidth = 2f,
                        )
                    }

                    RadarMarkerKind.RESIDENT -> {
                        val customArgb = avatarMarkColors[a.id]?.argb
                            ?: ContactSets.resolve(contactSetState, a.id, isBlocked = false).colorArgb
                        val residentDotColor = customArgb?.let {
                            contrastSafeContactColor(
                                colorArgb = it,
                                surface = radarSurfaceColor,
                                minRatio = ColorContrast.WCAG_AA_CHROME,
                            )
                        } ?: bandColor
                        drawCircle(selfHalo, 9f, p)
                        drawCircle(residentDotColor, 6.5f, p)
                    }
                }
                zDelta?.let { drawElevationTag(p, it, isSelected) }
            }
        }

        // Centered pulsing self marker (static when LocalDecorativeMotionAllowed is false)
        if (pulseMotionActive) {
            val pulseAlpha = pulseAlphaState?.value ?: 0f
            if (pulseAlpha > 0.01f) {
                val pulseScale = pulseScaleState?.value ?: 1f
                drawCircle(
                    color = selfFill.copy(alpha = pulseAlpha),
                    radius = 7f * pulseScale,
                    center = scopeCenter,
                )
            }
        }
        drawCircle(selfHalo, 9.5f, scopeCenter)
        drawCircle(selfFill, 6.5f, scopeCenter)
    }
}

@Composable
private fun RadarNearbyFilterHeader(
    host: ViewerHost,
    uiState: RadarUiState,
    isPortrait: Boolean,
    showFilterChips: Boolean = true,
    nearby: List<NearbyAvatar>,
    isObjectMode: Boolean,
    refPos: Vec3,
    nearbyObjects: List<AreaSearchItem>,
    isConnected: Boolean,
    autoPilot: AutoPilotState,
    hideNames: Boolean,
    hideLocation: Boolean,
    searchQuery: String,
    onSearchQueryChange: (String) -> Unit,
    avatarFilter: RadarAvatarFilter,
    onAvatarFilterChange: (RadarAvatarFilter) -> Unit,
    avatarSort: RadarAvatarSort,
    onAvatarSortChange: (RadarAvatarSort) -> Unit,
    objectFilter: RadarObjectFilter,
    onObjectFilterChange: (RadarObjectFilter) -> Unit,
    objectSort: RadarObjectSort,
    onObjectSortChange: (RadarObjectSort) -> Unit,
    radarAlertsActive: Boolean,
    freezeOrder: Boolean,
    onFreezeOrderChange: (Boolean) -> Unit,
    effectiveAvatarFilter: RadarAvatarFilter,
    effectiveAvatarSort: RadarAvatarSort,
    effectiveObjectSort: RadarObjectSort,
    hasActiveAvatarFilter: Boolean,
    hasActiveObjectFilter: Boolean,
    displayedNearby: List<NearbyAvatar>,
    displayedObjects: List<AreaSearchItem>,
    horizontalPadding: Dp = 16.dp,
) {
    with(uiState) {
        if (!isConnected) {
            SimulatorReconnectingBanner(
                modifier = Modifier.padding(
                    horizontal = (horizontalPadding - LocalLinkpointDensity.current.microSpacing).coerceAtLeast(0.dp),
                    vertical = LocalLinkpointDensity.current.compactSpacing,
                ),
                testTag = "people_radar_reconnecting_banner",
            )
        }
        val autoPilotStoppedMessage =
            stringResource(R.string.world_chat_status_autopilot_stopped)
        AutoPilotStatusBanner(
            autoPilot = autoPilot,
            onStop = { host.session.stopAutoPilot(autoPilotStoppedMessage) },
        )

        val inChatCount = if (isObjectMode) {
            displayedObjects.count { RadarAccessibility.isInChatRange(it.distanceMeters) }
        } else {
            displayedNearby.count {
                RadarAccessibility.isInChatRange(
                    RadarFilterSortLogic.avatarDistanceMeters(it, refPos.x, refPos.y),
                )
            }
        }
        val totalObjectCount = maxOf(nearbyObjects.size, displayedObjects.size)
        val censusText = if (isObjectMode) {
            if (hasActiveObjectFilter) {
                pluralStringResource(
                    R.plurals.radar_object_census_filtered,
                    totalObjectCount,
                    displayedObjects.size,
                    totalObjectCount,
                    inChatCount,
                )
            } else {
                pluralStringResource(R.plurals.radar_object_census, displayedObjects.size, displayedObjects.size, inChatCount)
            }
        } else {
            if (hasActiveAvatarFilter) {
                pluralStringResource(
                    R.plurals.radar_avatar_census_filtered,
                    nearby.size,
                    displayedNearby.size,
                    nearby.size,
                    inChatCount,
                )
            } else {
                pluralStringResource(R.plurals.radar_avatar_census, displayedNearby.size, displayedNearby.size, inChatCount)
            }
        }
        val headerDensity = LocalLinkpointLook.current.densityTokens
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = horizontalPadding, vertical = if (isPortrait) 2.dp else LocalLinkpointDensity.current.microSpacing),
            verticalArrangement = Arrangement.spacedBy(
                if (isPortrait) headerDensity.microSpacing else headerDensity.listSpacing,
            ),
        ) {
            Text(
                text = censusText,
                style = MaterialTheme.typography.labelLarge,
                modifier = Modifier.testTag("radar_census_header"),
            )
            val searchEnabled = isObjectMode || !hideNames
            val searchPlaceholder = when {
                isObjectMode -> stringResource(R.string.radar_search_objects_placeholder)
                hideNames -> stringResource(R.string.radar_search_avatars_hidden_placeholder)
                else -> stringResource(R.string.radar_search_avatars_placeholder)
            }
            ThemedTextField(
                value = if (searchEnabled) searchQuery else "",
                onValueChange = { if (searchEnabled) onSearchQueryChange(it) },
                enabled = searchEnabled,
                singleLine = true,
                placeholder = {
                    Text(
                        text = searchPlaceholder,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                leadingIcon = {
                    Icon(
                        imageVector = LinkpointIcons.Action.Search,
                        contentDescription = null,
                    )
                },
                trailingIcon = {
                    if (searchEnabled && searchQuery.isNotEmpty()) {
                        ThemedIconButton(
                            onClick = { onSearchQueryChange("") },
                            modifier = Modifier.testTag("radar_search_clear"),
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Clear,
                                contentDescription = stringResource(R.string.radar_search_clear_cd),
                            )
                        }
                    }
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("radar_search_input"),
            )
            val chipItems: List<@Composable () -> Unit> = if (isObjectMode) {
                val activeObjectSortLabel = when (effectiveObjectSort) {
                    RadarObjectSort.DISTANCE -> stringResource(R.string.radar_sort_distance)
                    RadarObjectSort.NAME -> stringResource(R.string.radar_sort_name)
                    RadarObjectSort.ALTITUDE -> stringResource(R.string.radar_sort_altitude)
                }
                listOf(
                    {
                        ThemedChip(
                            selected = objectFilter == RadarObjectFilter.ALL,
                            onClick = { onObjectFilterChange(RadarObjectFilter.ALL) },
                            label = { Text(stringResource(R.string.radar_filter_all)) },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("radar_object_filter_all"),
                        )
                    },
                    {
                        ThemedChip(
                            selected = objectFilter == RadarObjectFilter.CHAT_RANGE,
                            onClick = { onObjectFilterChange(RadarObjectFilter.CHAT_RANGE) },
                            label = { Text(stringResource(R.string.radar_filter_chat_range)) },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("radar_object_filter_chat"),
                        )
                    },
                    {
                        ThemedChip(
                            selected = objectFilter == RadarObjectFilter.SCRIPTED,
                            onClick = { onObjectFilterChange(RadarObjectFilter.SCRIPTED) },
                            label = { Text(stringResource(R.string.radar_filter_scripted)) },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("radar_object_filter_scripted"),
                        )
                    },
                    {
                        ThemedChip(
                            selected = objectFilter == RadarObjectFilter.LIGHTS,
                            onClick = { onObjectFilterChange(RadarObjectFilter.LIGHTS) },
                            label = { Text(stringResource(R.string.radar_filter_lights)) },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("radar_object_filter_lights"),
                        )
                    },
                    {
                        ThemedChip(
                            selected = objectFilter == RadarObjectFilter.ATTACHMENTS,
                            onClick = { onObjectFilterChange(RadarObjectFilter.ATTACHMENTS) },
                            label = { Text(stringResource(R.string.radar_filter_attachments)) },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("radar_object_filter_attachments"),
                        )
                    },
                    {
                        Box {
                            ThemedChip(
                                onClick = { sortMenuExpanded = true },
                                leadingIcon = {
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Filled.Sort,
                                        contentDescription = null,
                                    )
                                },
                                label = {
                                    Text(stringResource(R.string.radar_sort_chip_label, activeObjectSortLabel))
                                },
                                modifier = Modifier
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("radar_sort_chip"),
                            )
                            ThemedDropdownMenu(
                                expanded = sortMenuExpanded,
                                onDismissRequest = { sortMenuExpanded = false },
                            ) {
                                ThemedDropdownMenuItem(
                                    text = { Text(stringResource(R.string.radar_sort_distance)) },
                                    selected = effectiveObjectSort == RadarObjectSort.DISTANCE,
                                    trailingIcon = if (effectiveObjectSort == RadarObjectSort.DISTANCE) {
                                        { Icon(LinkpointIcons.Status.Confirm, contentDescription = null) }
                                    } else {
                                        null
                                    },
                                    onClick = {
                                        onObjectSortChange(RadarObjectSort.DISTANCE)
                                        sortMenuExpanded = false
                                    },
                                    modifier = Modifier.testTag("radar_sort_option_distance"),
                                )
                                ThemedDropdownMenuItem(
                                    text = { Text(stringResource(R.string.radar_sort_name)) },
                                    selected = effectiveObjectSort == RadarObjectSort.NAME,
                                    trailingIcon = if (effectiveObjectSort == RadarObjectSort.NAME) {
                                        { Icon(LinkpointIcons.Status.Confirm, contentDescription = null) }
                                    } else {
                                        null
                                    },
                                    onClick = {
                                        onObjectSortChange(RadarObjectSort.NAME)
                                        sortMenuExpanded = false
                                    },
                                    modifier = Modifier.testTag("radar_sort_option_name"),
                                )
                                ThemedDropdownMenuItem(
                                    text = { Text(stringResource(R.string.radar_sort_altitude)) },
                                    selected = effectiveObjectSort == RadarObjectSort.ALTITUDE,
                                    enabled = !hideLocation,
                                    trailingIcon = if (effectiveObjectSort == RadarObjectSort.ALTITUDE) {
                                        { Icon(LinkpointIcons.Status.Confirm, contentDescription = null) }
                                    } else {
                                        null
                                    },
                                    onClick = {
                                        onObjectSortChange(RadarObjectSort.ALTITUDE)
                                        sortMenuExpanded = false
                                    },
                                    modifier = Modifier.testTag("radar_sort_option_altitude"),
                                )
                            }
                        }
                    },
                )
            } else {
                val activeAvatarSortLabel = when (effectiveAvatarSort) {
                    RadarAvatarSort.DISTANCE -> stringResource(R.string.radar_sort_distance)
                    RadarAvatarSort.NAME -> stringResource(R.string.radar_sort_name)
                    RadarAvatarSort.ALTITUDE -> stringResource(R.string.radar_sort_altitude)
                    RadarAvatarSort.FRIENDS_FIRST -> stringResource(R.string.radar_sort_friends_first)
                    RadarAvatarSort.COMPLEXITY -> stringResource(R.string.radar_sort_complexity)
                }
                listOf(
                    {
                        ThemedChip(
                            selected = effectiveAvatarFilter == RadarAvatarFilter.ALL,
                            onClick = { onAvatarFilterChange(RadarAvatarFilter.ALL) },
                            label = { Text(stringResource(R.string.radar_filter_all)) },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("radar_filter_all"),
                        )
                    },
                    {
                        ThemedChip(
                            selected = effectiveAvatarFilter == RadarAvatarFilter.CHAT_RANGE,
                            onClick = { onAvatarFilterChange(RadarAvatarFilter.CHAT_RANGE) },
                            label = { Text(stringResource(R.string.radar_filter_chat_range)) },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("radar_filter_chat"),
                        )
                    },
                    {
                        ThemedChip(
                            selected = effectiveAvatarFilter == RadarAvatarFilter.FRIENDS,
                            onClick = { onAvatarFilterChange(RadarAvatarFilter.FRIENDS) },
                            label = { Text(stringResource(R.string.radar_filter_friends)) },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("radar_filter_friends"),
                        )
                    },
                    {
                        ThemedChip(
                            selected = effectiveAvatarFilter == RadarAvatarFilter.SAME_ALTITUDE,
                            enabled = !hideLocation,
                            onClick = { onAvatarFilterChange(RadarAvatarFilter.SAME_ALTITUDE) },
                            label = { Text(stringResource(R.string.radar_filter_same_altitude)) },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("radar_filter_same_altitude"),
                        )
                    },
                    {
                        ThemedChip(
                            selected = effectiveAvatarFilter == RadarAvatarFilter.HEAVY,
                            onClick = { onAvatarFilterChange(RadarAvatarFilter.HEAVY) },
                            label = { Text(stringResource(R.string.radar_filter_heavy)) },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("radar_filter_heavy"),
                        )
                    },
                    {
                        RadarAvatarSortDropdown(
                            effectiveAvatarSort = effectiveAvatarSort,
                            activeAvatarSortLabel = activeAvatarSortLabel,
                            sortMenuExpanded = sortMenuExpanded,
                            hideNames = hideNames,
                            hideLocation = hideLocation,
                            onSortMenuExpandedChange = { sortMenuExpanded = it },
                            onAvatarSortChange = onAvatarSortChange,
                        )
                    },
                    {
                        ThemedHudChip(
                            label = stringResource(R.string.radar_alerts_chip_label),
                            icon = LinkpointIcons.Comms.Notifications,
                            checked = radarAlertsActive,
                            onClick = { showAlertsSheet = true },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("radar_alerts_chip"),
                        )
                    },
                    {
                        ThemedHudChip(
                            label = stringResource(
                                if (conferenceSelectMode) R.string.social_conference_cancel else R.string.social_conference_select,
                            ),
                            icon = LinkpointIcons.Avatar.NearbyGroup,
                            checked = conferenceSelectMode,
                            onClick = {
                                conferenceSelectMode = !conferenceSelectMode
                                selectedConferenceIds = emptySet()
                                if (conferenceSelectMode) {
                                    selectedAvatarId = null
                                    moderationAvatarId = null
                                }
                            },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("radar_conference_select_toggle"),
                        )
                    },
                    {
                        ThemedChip(
                            selected = freezeOrder,
                            onClick = { onFreezeOrderChange(!freezeOrder) },
                            label = { Text(stringResource(R.string.social_radar_freeze_order)) },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("radar_toggle_freeze_order"),
                        )
                    },
                )
            }
            if (showFilterChips) {
                if (isPortrait) {
                    LazyRow(
                        state = remember { LazyListState() },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("radar_filter_chip_strip"),
                        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        items(chipItems.size) { index ->
                            chipItems[index]()
                        }
                    }
                } else {
                    ThemedFlowActionRow(
                        horizontalSpacing = 6.dp,
                        verticalSpacing = 4.dp,
                    ) {
                        chipItems.forEach { it() }
                    }
                }
            }
        }
    }
}

@Immutable
internal data class RadarCardBorderStyle(
    val border: BorderStroke?,
    val borderColor: Color?,
    val accentBarColor: Color?,
)

internal fun resolveRadarCardBorderStyle(
    look: ResolvedLook,
    colorScheme: ColorScheme,
    isSelected: Boolean,
    isConferenceSelected: Boolean = false,
): RadarCardBorderStyle {
    val selectedColor = when {
        isConferenceSelected -> colorScheme.primary
        isSelected -> colorScheme.primary
        else -> null
    }
    if (look.look.card == CardStyle.QUIET) {
        return RadarCardBorderStyle(
            border = null,
            borderColor = colorScheme.outlineVariant,
            accentBarColor = if (isConferenceSelected || isSelected) colorScheme.primary else null,
        )
    }
    if (look.look.card == CardStyle.FLAT) {
        val accentBarColor = if (isConferenceSelected || isSelected) {
            ColorContrast.ensureMinContrastAgainstBoth(
                fg = colorScheme.primary,
                bg1 = colorScheme.background,
                bg2 = ColorContrast.compositeOver(look.cardSurface, colorScheme.background),
                minRatio = ColorContrast.WCAG_AA_CHROME,
            )
        } else {
            Color.Transparent
        }
        return RadarCardBorderStyle(
            border = null,
            borderColor = null,
            accentBarColor = accentBarColor,
        )
    }
    return RadarCardBorderStyle(
        border = look.borderStroke(
            color = selectedColor ?: colorScheme.outlineVariant,
            width = if (isSelected) 1.5.dp else 1.dp,
        ),
        borderColor = null,
        accentBarColor = null,
    )
}

@Composable
private fun ColumnScope.RadarObjectListSection(
    host: ViewerHost,
    uiState: RadarUiState,
    refPos: Vec3,
    isConnected: Boolean,
    activeBeacon: WorldBeacon?,
    canModerateLand: Boolean,
    hideLocation: Boolean,
    searchQuery: String,
    onSearchQueryChange: (String) -> Unit,
    objectFilter: RadarObjectFilter,
    onObjectFilterChange: (RadarObjectFilter) -> Unit,
    objectListState: LazyListState,
    hasActiveObjectFilter: Boolean,
    displayedObjects: List<AreaSearchItem>,
    headerContent: (@Composable () -> Unit)? = null,
) {
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    fun bandColorFor(band: RadarDistanceBand): Color = radarBandColor(band, cs, lp)
    with(uiState) {
        if (displayedObjects.isEmpty() && headerContent == null) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(LocalLinkpointDensity.current.sectionSpacing),
                contentAlignment = Alignment.Center,
            ) {
                if (hasActiveObjectFilter) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                        modifier = Modifier.testTag("radar_objects_filtered_empty"),
                    ) {
                        Text(
                            text = stringResource(R.string.radar_objects_filtered_empty),
                            style = MaterialTheme.typography.bodySmall,
                            color = cs.onSurfaceVariant,
                        )
                        ThemedButton(
                            onClick = {
                                onSearchQueryChange("")
                                onObjectFilterChange(RadarObjectFilter.ALL)
                            },
                            variant = ThemedButtonVariant.OUTLINED,
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("radar_objects_clear_filters_button"),
                        ) {
                            Text(stringResource(R.string.radar_clear_filters))
                        }
                    }
                } else {
                    Text(
                        text = stringResource(R.string.radar_objects_empty),
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onSurfaceVariant,
                        modifier = Modifier.testTag("radar_objects_empty"),
                    )
                }
            }
        } else {
            val toggleObjModLabel = stringResource(R.string.radar_toggle_moderation_action)
            val look = LocalLinkpointLook.current
            ResponsiveLazyColumn(
                state = objectListState,
                modifier = Modifier.weight(1f),
                listModifier = Modifier.testTag("radar_object_list"),
                contentPadding = PaddingValues(
                    start = LocalLinkpointDensity.current.screenPadding,
                    top = if (headerContent != null) 0.dp else LocalLinkpointDensity.current.compactSpacing,
                    end = LocalLinkpointDensity.current.screenPadding,
                    bottom = LocalLinkpointDensity.current.compactSpacing,
                ).withAddedBottom(
                    LocalShellOverlayInsets.current.calculateBottomPadding(),
                ),
            ) {
                if (headerContent != null) {
                    item(key = "radar_filter_header") {
                        Box(
                            modifier = if (look.cardStackSpacing == 0.dp) {
                                Modifier.padding(bottom = look.listSpacing)
                            } else {
                                Modifier
                            },
                        ) {
                            headerContent()
                        }
                    }
                }
                if (displayedObjects.isEmpty()) {
                    item(key = "radar_objects_empty_state") {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(LocalLinkpointDensity.current.sectionSpacing),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (hasActiveObjectFilter) {
                                Column(
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(
                                        LocalLinkpointLook.current.densityTokens.listSpacing,
                                    ),
                                    modifier = Modifier.testTag("radar_objects_filtered_empty"),
                                ) {
                                    Text(
                                        text = stringResource(R.string.radar_objects_filtered_empty),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = cs.onSurfaceVariant,
                                    )
                                    ThemedButton(
                                        onClick = {
                                            onSearchQueryChange("")
                                            onObjectFilterChange(RadarObjectFilter.ALL)
                                        },
                                        variant = ThemedButtonVariant.OUTLINED,
                                        modifier = Modifier
                                            .defaultMinSize(minHeight = 48.dp)
                                            .testTag("radar_objects_clear_filters_button"),
                                    ) {
                                        Text(stringResource(R.string.radar_clear_filters))
                                    }
                                }
                            } else {
                                Text(
                                    text = stringResource(R.string.radar_objects_empty),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = cs.onSurfaceVariant,
                                    modifier = Modifier.testTag("radar_objects_empty"),
                                )
                            }
                        }
                    }
                }
                items(displayedObjects, key = { it.localId }) { obj ->
                    val isSelectedObj = selectedObjectLocalId == obj.localId
                    val isObjModerationOpen = moderationObjectLocalId == obj.localId
                    val inChatRange = RadarAccessibility.isInChatRange(obj.distanceMeters)
                    val band = RadarAccessibility.classifyDistanceBand(obj.distanceMeters)
                    val bandColor = bandColorFor(band)
                    val zDelta = RadarElevationLogic.computeElevationDeltaMeters(obj.worldPos.z, refPos.z)
                    val bearing = RadarElevationLogic.computeCompassBearing(
                        obj.worldPos.x - refPos.x,
                        obj.worldPos.y - refPos.y,
                    )?.let { stringResource(it) }
                    val attrLabel = when {
                        obj.isScripted -> stringResource(R.string.radar_object_scripted)
                        obj.isLight -> stringResource(R.string.radar_object_light)
                        obj.isAttachment -> stringResource(R.string.radar_object_attachment)
                        else -> stringResource(R.string.radar_object_static)
                    }
                    val displayName = obj.name.takeIf { it.isNotBlank() }
                        ?: stringResource(R.string.radar_object_unnamed)
                    val isTrackingObj = activeBeacon?.localId == obj.localId
                    val sceneObj = host.session.scene.get(obj.localId)
                    val objOwnerId = sceneObj?.ownerId?.takeIf { it != UUID(0L, 0L) }
                    val objOwnerName = obj.ownerName
                        ?: objOwnerId?.let { host.session.knownName(it) }
                        ?: stringResource(R.string.social_people_resident_fallback)

                    val objectBorderStyle = resolveRadarCardBorderStyle(
                        look = LocalLinkpointLook.current,
                        colorScheme = cs,
                        isSelected = isSelectedObj,
                    )
                    ThemedCard(
                        modifier = Modifier.fillMaxWidth(),
                        border = objectBorderStyle.border,
                        borderColor = objectBorderStyle.borderColor,
                        accentBarColor = objectBorderStyle.accentBarColor,
                        contentPadding = PaddingValues(0.dp), // guardrail-allow-zero-padding: SafeListItem applies densityTokens row padding
                    ) {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            SafeListItem(
                                leadingContent = {
                                    ThemedSurface(
                                        role = ThemedSurfaceRole.BADGE,
                                        shape = MaterialTheme.shapes.small,
                                        containerColor = bandColor.copy(alpha = 0.14f),
                                        borderColor = bandColor.copy(alpha = 0.45f),
                                        modifier = Modifier.size(36.dp),
                                    ) {
                                        Box(contentAlignment = Alignment.Center) {
                                            Icon(
                                                imageVector = Icons.Filled.ViewInAr,
                                                contentDescription = null,
                                                tint = bandColor,
                                                modifier = Modifier.size(20.dp),
                                            )
                                        }
                                    }
                                },
                                headlineContent = {
                                    Text(
                                        text = displayName,
                                        fontWeight = if (isSelectedObj) FontWeight.Bold else FontWeight.Medium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                },
                                supportingContent = {
                                    Text(
                                        text = if (hideLocation || bearing == null) attrLabel else "$bearing · $attrLabel",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = cs.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                },
                                trailingContent = {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                                    ) {
                                        RadarElevationBadge(
                                            deltaMeters = zDelta,
                                            hideLocation = hideLocation,
                                        )
                                        RadarDistanceChip(
                                            distanceMeters = obj.distanceMeters,
                                            inChatRange = inChatRange,
                                        )
                                    }
                                },
                                containerColor = Color.Transparent,
                                modifier = Modifier
                                    .testTag("radar_object_row_${obj.localId}")
                                    .semantics { selected = isSelectedObj }
                                    .audioCombinedClickable(
                                        role = Role.Button,
                                        onClickLabel = stringResource(
                                            R.string.social_radar_action_select_target,
                                            displayName,
                                        ),
                                        onLongClickLabel = toggleObjModLabel,
                                        onClick = {
                                            if (selectedObjectLocalId == obj.localId) {
                                                selectedObjectLocalId = null
                                                if (moderationObjectLocalId == obj.localId) moderationObjectLocalId = null
                                            } else {
                                                selectedObjectLocalId = obj.localId
                                            }
                                        },
                                        onLongClick = {
                                            selectedObjectLocalId = obj.localId
                                            moderationObjectLocalId = if (isObjModerationOpen) null else obj.localId
                                        },
                                    ),
                            )
                            if (isSelectedObj) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(start = LocalLinkpointDensity.current.screenPadding, end = LocalLinkpointDensity.current.screenPadding, bottom = LocalLinkpointDensity.current.rowVerticalPadding),
                                    verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                                ) {
                                    ThemedFlowActionRow(
                                        horizontalSpacing = 6.dp,
                                        verticalSpacing = 6.dp,
                                    ) {
                                        val inspectLabel = stringResource(R.string.world_world_diagnostics_inspect)
                                        ThemedHudChip(
                                            label = inspectLabel,
                                            icon = LinkpointIcons.Action.Search,
                                            enabled = isConnected,
                                            accessibilityLabel = AccessibleControlsDefaults.formatEntityActionLabel(
                                                inspectLabel,
                                                displayName,
                                                "object",
                                            ),
                                            onClick = {
                                                val _ = runConnectedSessionAction(host.session) {
                                                    host.session.inspectObject(obj.localId)
                                                }
                                            },
                                            modifier = Modifier.testTag("radar_object_inspect_${obj.localId}"),
                                        )
                                        val touchLabel = stringResource(R.string.world_area_search_action_touch)
                                        ThemedHudChip(
                                            label = touchLabel,
                                            icon = Icons.Filled.TouchApp,
                                            enabled = isConnected,
                                            accessibilityLabel = AccessibleControlsDefaults.formatEntityActionLabel(
                                                touchLabel,
                                                displayName,
                                                "object",
                                            ),
                                            onClick = {
                                                val _ = runConnectedSessionAction(host.session) {
                                                    val _ = host.session.touchObject(
                                                        obj.localId,
                                                        0,
                                                        obj.worldPos,
                                                        Vec3.ZERO,
                                                        Vec3.ZERO,
                                                    )
                                                }
                                            },
                                            modifier = Modifier.testTag("radar_object_touch_${obj.localId}"),
                                        )
                                        val derenderLabel = stringResource(R.string.radar_action_derender)
                                        ThemedHudChip(
                                            label = derenderLabel,
                                            icon = LinkpointIcons.Action.VisibilityOff,
                                            enabled = obj.fullId != null,
                                            accessibilityLabel = AccessibleControlsDefaults.formatEntityActionLabel(
                                                derenderLabel,
                                                displayName,
                                                "object",
                                            ),
                                            onClick = {
                                                obj.fullId?.let { id ->
                                                    val _ = host.derenderTemporary(
                                                        id = id,
                                                        name = displayName,
                                                        type = AssetBlacklistType.OBJECT,
                                                    )
                                                }
                                            },
                                            modifier = Modifier.testTag("radar_object_derender_${obj.localId}"),
                                        )
                                        val trackLabel = stringResource(R.string.radar_object_beacon)
                                        ThemedHudChip(
                                            label = trackLabel,
                                            icon = Icons.Filled.Place,
                                            checked = isTrackingObj,
                                            accessibilityLabel = AccessibleControlsDefaults.formatEntityActionLabel(
                                                trackLabel,
                                                displayName,
                                                "object",
                                            ),
                                            onClick = {
                                                if (isTrackingObj) {
                                                    host.setActiveBeacon(null)
                                                } else {
                                                    host.setActiveBeacon(
                                                        WorldBeacon(
                                                            label = displayName,
                                                            position = obj.worldPos,
                                                            localId = obj.localId,
                                                        ),
                                                    )
                                                }
                                            },
                                            modifier = Modifier.testTag("radar_object_track_${obj.localId}"),
                                        )
                                        val focusLabel = stringResource(R.string.radar_object_focus)
                                        ThemedHudChip(
                                            label = focusLabel,
                                            icon = Icons.Filled.CenterFocusStrong,
                                            accessibilityLabel = AccessibleControlsDefaults.formatEntityActionLabel(
                                                focusLabel,
                                                displayName,
                                                "object",
                                            ),
                                            onClick = {
                                                host.focusCameraTarget.value = CameraFocusTarget(
                                                    fallbackPosition = obj.worldPos,
                                                    localId = obj.localId,
                                                    fullId = obj.fullId,
                                                    displayName = displayName,
                                                )
                                            },
                                            modifier = Modifier.testTag("radar_object_focus_${obj.localId}"),
                                        )
                                        val modToggleLabel = stringResource(R.string.radar_action_moderation)
                                        ThemedHudChip(
                                            label = modToggleLabel,
                                            icon = Icons.Filled.Gavel,
                                            checked = isObjModerationOpen,
                                            accent = cs.error,
                                            accessibilityLabel = AccessibleControlsDefaults.formatEntityActionLabel(
                                                toggleObjModLabel,
                                                displayName,
                                                "object",
                                            ),
                                            onClick = {
                                                moderationObjectLocalId = if (isObjModerationOpen) null else obj.localId
                                            },
                                            modifier = Modifier.testTag("radar_object_moderation_toggle_${obj.localId}"),
                                        )
                                    }
                                    if (isObjModerationOpen) {
                                        RadarModerationBar(
                                            headerText = stringResource(R.string.radar_moderation_object_header),
                                            permissionHint = if (!canModerateLand) {
                                                stringResource(R.string.radar_moderation_no_land_permission)
                                            } else {
                                                null
                                            },
                                            modifier = Modifier.testTag("radar_object_moderation_bar_${obj.localId}"),
                                        ) {
                                            val returnLabel = stringResource(R.string.world_confirm_return_action)
                                            ThemedHudChip(
                                                label = returnLabel,
                                                icon = LinkpointIcons.Action.Undo,
                                                accent = cs.error,
                                                enabled = isConnected && canModerateLand,
                                                accessibilityLabel = AccessibleControlsDefaults.formatEntityActionLabel(
                                                    returnLabel,
                                                    displayName,
                                                    "object",
                                                ),
                                                onClick = {
                                                    val _ = runConnectedSessionAction(host.session) {
                                                        host.session.returnObject(obj.localId)
                                                    }
                                                },
                                                modifier = Modifier.testTag("radar_object_return_${obj.localId}"),
                                            )
                                            val muteOwnerLabel = stringResource(R.string.radar_action_mute_owner)
                                            ThemedHudChip(
                                                label = muteOwnerLabel,
                                                icon = LinkpointIcons.Media.VolumeMuted,
                                                accent = cs.error,
                                                enabled = isConnected && objOwnerId != null,
                                                accessibilityLabel = AccessibleControlsDefaults.formatEntityActionLabel(
                                                    muteOwnerLabel,
                                                    displayName,
                                                    "object",
                                                ),
                                                onClick = {
                                                    objOwnerId?.let { ownerId ->
                                                        val _ = runConnectedSessionAction(host.session) {
                                                            host.session.muteEntity(ownerId, objOwnerName, isObject = false)
                                                        }
                                                    }
                                                },
                                                modifier = Modifier.testTag("radar_object_mute_owner_${obj.localId}"),
                                            )
                                            val blockObjLabel = stringResource(R.string.chat_action_block)
                                            ThemedHudChip(
                                                label = blockObjLabel,
                                                icon = LinkpointIcons.Action.BlockBan,
                                                accent = cs.error,
                                                enabled = isConnected && obj.fullId != null,
                                                accessibilityLabel = AccessibleControlsDefaults.formatEntityActionLabel(
                                                    blockObjLabel,
                                                    displayName,
                                                    "object",
                                                ),
                                                onClick = {
                                                    obj.fullId?.let { id ->
                                                        val _ = runConnectedSessionAction(host.session) {
                                                            host.session.muteEntity(id, displayName, isObject = true)
                                                        }
                                                    }
                                                },
                                                modifier = Modifier.testTag("radar_object_block_${obj.localId}"),
                                            )
                                            val reportObjLabel = stringResource(R.string.report_abuse_title)
                                            ThemedHudChip(
                                                label = reportObjLabel,
                                                icon = LinkpointIcons.Status.ReportAbuse,
                                                accent = cs.error,
                                                accessibilityLabel = AccessibleControlsDefaults.formatEntityActionLabel(
                                                    reportObjLabel,
                                                    displayName,
                                                    "object",
                                                ),
                                                onClick = {
                                                    host.openAbuseReport(
                                                        ViewerHost.AbuseReportTarget(
                                                            abuserId = objOwnerId ?: obj.fullId,
                                                            abuserName = objOwnerName,
                                                            objectId = obj.fullId,
                                                            objectName = displayName,
                                                            position = obj.worldPos,
                                                        ),
                                                    )
                                                },
                                                modifier = Modifier.testTag("radar_object_report_${obj.localId}"),
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ColumnScope.RadarAvatarListSection(
    host: ViewerHost,
    uiState: RadarUiState,
    friends: List<Friend>,
    contactSetState: ContactSetState,
    avatarMarkColors: Map<UUID, MiniMapMarkColor>,
    refPos: Vec3,
    mutedIds: Set<UUID>,
    isConnected: Boolean,
    autoPilot: AutoPilotState,
    activeBeacon: WorldBeacon?,
    canModerateLand: Boolean,
    canModerateParcelAvatars: Boolean,
    canManageEstate: Boolean,
    hideNames: Boolean,
    hideLocation: Boolean,
    searchQuery: String,
    onSearchQueryChange: (String) -> Unit,
    avatarFilter: RadarAvatarFilter,
    onAvatarFilterChange: (RadarAvatarFilter) -> Unit,
    listState: LazyListState,
    friendIdSet: Set<UUID>,
    hasActiveAvatarFilter: Boolean,
    displayedNearby: List<NearbyAvatar>,
    selectedAvatar: NearbyAvatar?,
    nearbyComplexity: Map<UUID, AvatarComplexityReport>,
    avatarOverrides: Map<UUID, AvatarRenderOverride>,
    maxAvatarComplexity: Int,
    headerContent: (@Composable () -> Unit)? = null,
) {
    val cs = MaterialTheme.colorScheme
    with(uiState) {
        if (hasActiveAvatarFilter && displayedNearby.isEmpty() && headerContent == null) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(LocalLinkpointDensity.current.sectionSpacing),
                contentAlignment = Alignment.Center,
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                    modifier = Modifier.testTag("radar_avatars_filtered_empty"),
                ) {
                    Text(
                        text = stringResource(R.string.radar_avatars_filtered_empty),
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onSurfaceVariant,
                    )
                    ThemedButton(
                        onClick = {
                            onSearchQueryChange("")
                            onAvatarFilterChange(RadarAvatarFilter.ALL)
                        },
                        variant = ThemedButtonVariant.OUTLINED,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("radar_avatars_clear_filters_button"),
                    ) {
                        Text(stringResource(R.string.radar_clear_filters))
                    }
                }
            }
        } else {
            val toggleAvatarModLabel = stringResource(R.string.radar_toggle_moderation_action)
            val look = LocalLinkpointLook.current
            ResponsiveLazyColumn(
                state = listState,
                modifier = Modifier.weight(1f),
                listModifier = Modifier.onFocusChanged { focusState -> listHasFocus = focusState.hasFocus },
                contentPadding = PaddingValues(
                    start = LocalLinkpointDensity.current.screenPadding,
                    top = if (headerContent != null) 0.dp else LocalLinkpointDensity.current.compactSpacing,
                    end = LocalLinkpointDensity.current.screenPadding,
                    bottom = LocalLinkpointDensity.current.compactSpacing,
                ).withAddedBottom(
                    LocalShellOverlayInsets.current.calculateBottomPadding(),
                ),
            ) {
                if (headerContent != null) {
                    item(key = "radar_filter_header") {
                        Box(
                            modifier = if (look.cardStackSpacing == 0.dp) {
                                Modifier.padding(bottom = look.listSpacing)
                            } else {
                                Modifier
                            },
                        ) {
                            headerContent()
                        }
                    }
                }
                if (hasActiveAvatarFilter && displayedNearby.isEmpty()) {
                    item(key = "radar_filtered_empty_state") {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(LocalLinkpointDensity.current.sectionSpacing),
                            contentAlignment = Alignment.Center,
                        ) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(
                                    LocalLinkpointLook.current.densityTokens.listSpacing,
                                ),
                                modifier = Modifier.testTag("radar_avatars_filtered_empty"),
                            ) {
                                Text(
                                    text = stringResource(R.string.radar_avatars_filtered_empty),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = cs.onSurfaceVariant,
                                )
                                ThemedButton(
                                    onClick = {
                                        onSearchQueryChange("")
                                        onAvatarFilterChange(RadarAvatarFilter.ALL)
                                    },
                                    variant = ThemedButtonVariant.OUTLINED,
                                    modifier = Modifier
                                        .defaultMinSize(minHeight = 48.dp)
                                        .testTag("radar_avatars_clear_filters_button"),
                                ) {
                                    Text(stringResource(R.string.radar_clear_filters))
                                }
                            }
                        }
                    }
                }
                items(displayedNearby, key = { it.id }) { a ->
                    RadarAvatarCard(
                        host = host,
                        uiState = uiState,
                        a = a,
                        toggleAvatarModLabel = toggleAvatarModLabel,
                        friends = friends,
                        contactSetState = contactSetState,
                        avatarMarkColors = avatarMarkColors,
                        refPos = refPos,
                        mutedIds = mutedIds,
                        isConnected = isConnected,
                        autoPilot = autoPilot,
                        activeBeacon = activeBeacon,
                        canModerateLand = canModerateLand,
                        canModerateParcelAvatars = canModerateParcelAvatars,
                        canManageEstate = canManageEstate,
                        hideNames = hideNames,
                        hideLocation = hideLocation,
                        friendIdSet = friendIdSet,
                        selectedAvatar = selectedAvatar,
                        complexityReport = nearbyComplexity[a.id],
                        avatarOverride = avatarOverrides[a.id] ?: AvatarRenderOverride.AUTO,
                        maxAvatarComplexity = maxAvatarComplexity,
                    )
                }
            }
        }
    }
}

@Composable
private fun RadarAvatarCard(
    host: ViewerHost,
    uiState: RadarUiState,
    a: NearbyAvatar,
    toggleAvatarModLabel: String,
    friends: List<Friend>,
    contactSetState: ContactSetState,
    avatarMarkColors: Map<UUID, MiniMapMarkColor>,
    refPos: Vec3,
    mutedIds: Set<UUID>,
    isConnected: Boolean,
    autoPilot: AutoPilotState,
    activeBeacon: WorldBeacon?,
    canModerateLand: Boolean,
    canModerateParcelAvatars: Boolean,
    canManageEstate: Boolean,
    hideNames: Boolean,
    hideLocation: Boolean,
    friendIdSet: Set<UUID>,
    selectedAvatar: NearbyAvatar?,
    complexityReport: AvatarComplexityReport?,
    avatarOverride: AvatarRenderOverride,
    maxAvatarComplexity: Int,
) {
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    fun bandColorFor(band: RadarDistanceBand): Color = radarBandColor(band, cs, lp)
    with(uiState) {
        val blocked = a.id in mutedIds
        val isFriend = friends.any { it.id == a.id }
        val resolvedSet = ContactSets.resolve(contactSetState, a.id, isBlocked = blocked)
        val isConferenceSelected = conferenceSelectMode && a.id in selectedConferenceIds
        val isSelected = if (conferenceSelectMode) isConferenceSelected else selectedAvatar?.id == a.id
        val isModerationOpen = !conferenceSelectMode && moderationAvatarId == a.id
        val isFollowingThis = (autoPilot as? AutoPilotState.Following)?.targetId == a.id
        val distMeters = a.distance?.toFloat()
            ?: hypot((a.x - refPos.x).toDouble(), (a.y - refPos.y).toDouble()).toFloat()
        val inChatRange = RadarAccessibility.isInChatRange(distMeters)
        val band = RadarAccessibility.classifyDistanceBand(distMeters)
        val bandColor = bandColorFor(band)
        val activeMarkColor = avatarMarkColors[a.id]
        val markerTint = when {
            blocked -> cs.error

            activeMarkColor != null -> rememberContrastSafeContactColor(
                colorArgb = activeMarkColor.argb,
                surface = cs.surfaceContainerHigh,
                minRatio = ColorContrast.WCAG_AA_CHROME,
            )

            resolvedSet.colorArgb != null -> rememberContrastSafeContactColor(
                colorArgb = resolvedSet.colorArgb!!,
                surface = cs.surfaceContainerHigh,
                minRatio = ColorContrast.WCAG_AA_CHROME,
            )

            else -> bandColor
        }
        val bearing = RadarElevationLogic.computeCompassBearing(
            a.x - refPos.x,
            a.y - refPos.y,
        )?.let { stringResource(it) }
        val roleLabel = when {
            blocked -> stringResource(R.string.social_people_radar_legend_blocked)
            isFriend -> stringResource(R.string.social_people_radar_legend_friend)
            else -> stringResource(R.string.social_people_radar_legend_resident)
        }
        val baseDetail = if (hideLocation || bearing == null) roleLabel else "$bearing · $roleLabel"
        val detail = if (!hideNames && resolvedSet.hasAlias && !a.name.isNullOrBlank()) {
            "${a.name} · $baseDetail"
        } else {
            baseDetail
        }
        val residentFallback = stringResource(R.string.social_people_resident_fallback)
        val residentDisplayName = if (hideNames) {
            stringResource(R.string.social_people_a_resident_fallback)
        } else {
            resolvedSet.displayName(a.name)
        }
        val markerKind = RadarAccessibility.resolveMarkerKind(a.id, friendIdSet, mutedIds)
        val avatarZDelta = RadarElevationLogic.computeElevationDeltaMeters(a.z.toFloat(), refPos.z)
        val isTrackingThis = activeBeacon?.label == residentDisplayName &&
            activeBeacon.localId == null

        val avatarBorderStyle = resolveRadarCardBorderStyle(
            look = LocalLinkpointLook.current,
            colorScheme = cs,
            isSelected = isSelected,
            isConferenceSelected = isConferenceSelected,
        )
        ThemedCard(
            modifier = Modifier.fillMaxWidth(),
            border = avatarBorderStyle.border,
            borderColor = avatarBorderStyle.borderColor,
            accentBarColor = avatarBorderStyle.accentBarColor,
            contentPadding = PaddingValues(0.dp), // guardrail-allow-zero-padding: SafeListItem applies densityTokens row padding
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                SafeListItem(
                    leadingContent = {
                        if (conferenceSelectMode) {
                            Icon(
                                imageVector = if (isConferenceSelected) {
                                    Icons.Filled.CheckCircle
                                } else {
                                    Icons.Filled.RadioButtonUnchecked
                                },
                                contentDescription = null,
                                tint = if (isConferenceSelected) cs.primary else cs.onSurfaceVariant,
                            )
                        } else {
                            ThemedSurface(
                                role = ThemedSurfaceRole.BADGE,
                                shape = LocalLinkpointLook.current.badgeShape,
                                containerColor = markerTint.copy(alpha = 0.14f),
                                borderColor = markerTint.copy(alpha = 0.45f),
                                modifier = Modifier.size(36.dp),
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    RadarMarkerIcon(
                                        kind = markerKind,
                                        color = markerTint,
                                        outlineColor = if (blocked) cs.error else cs.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    },
                    headlineContent = {
                        Text(
                            text = residentDisplayName,
                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    supportingContent = {
                        Column(verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing)) {
                            Text(
                                text = detail,
                                style = MaterialTheme.typography.bodySmall,
                                color = cs.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            val showComplexityControls = complexityReport != null && a.id != host.session.selfId
                            if (isFriend || blocked || resolvedSet.sets.isNotEmpty() || showComplexityControls) {
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                                    verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                                ) {
                                    if (isFriend) {
                                        val friendLabel = stringResource(R.string.social_people_badge_friend)
                                        ThemedStatusBadge(
                                            label = friendLabel,
                                            icon = LinkpointIcons.Status.Confirm,
                                            tone = StatusBadgeTone.POSITIVE,
                                            stateDescriptionText = friendLabel,
                                        )
                                    }
                                    if (blocked) {
                                        val blockedLabel = stringResource(R.string.social_people_badge_blocked)
                                        ThemedStatusBadge(
                                            label = blockedLabel,
                                            icon = LinkpointIcons.Action.BlockBan,
                                            tone = StatusBadgeTone.ERROR,
                                            stateDescriptionText = blockedLabel,
                                        )
                                    } else {
                                        for (set in resolvedSet.sets.take(2)) {
                                            ContactSetBadge(
                                                set = set,
                                                modifier = Modifier.testTag("radar_set_badge_${a.id}_${set.id}"),
                                            )
                                        }
                                    }
                                    if (showComplexityControls) {
                                        RadarAvatarComplexityControls(
                                            avatarId = a.id,
                                            residentDisplayName = residentDisplayName,
                                            report = complexityReport,
                                            avatarOverride = avatarOverride,
                                            maxAvatarComplexity = maxAvatarComplexity,
                                            onSetOverride = {
                                                host.setAvatarOverride(
                                                    avatarId = a.id,
                                                    override = it,
                                                    displayName = residentDisplayName,
                                                )
                                            },
                                        )
                                    }
                                }
                            }
                        }
                    },
                    trailingContent = {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                        ) {
                            RadarElevationBadge(
                                deltaMeters = avatarZDelta,
                                hideLocation = hideLocation,
                            )
                            RadarDistanceChip(
                                distanceMeters = distMeters,
                                inChatRange = inChatRange,
                            )
                        }
                    },
                    containerColor = Color.Transparent,
                    modifier = Modifier
                        .testTag("radar_row_${a.id}")
                        .semantics { selected = isSelected }
                        .audioCombinedClickable(
                            role = Role.Button,
                            onClickLabel = stringResource(
                                R.string.social_radar_action_select_target,
                                residentDisplayName,
                            ),
                            onLongClickLabel = if (!conferenceSelectMode) toggleAvatarModLabel else null,
                            onClick = {
                                if (conferenceSelectMode) {
                                    if (a.id != host.session.selfId) {
                                        selectedConferenceIds = if (a.id in selectedConferenceIds) {
                                            selectedConferenceIds - a.id
                                        } else {
                                            selectedConferenceIds + a.id
                                        }
                                    }
                                } else if (selectedAvatarId == a.id) {
                                    selectedAvatarId = null
                                    if (moderationAvatarId == a.id) moderationAvatarId = null
                                } else {
                                    selectedAvatarId = a.id
                                }
                            },
                            onLongClick = if (!conferenceSelectMode) {
                                {
                                    selectedAvatarId = a.id
                                    moderationAvatarId = if (isModerationOpen) null else a.id
                                }
                            } else {
                                null
                            },
                        ),
                )
                if (!conferenceSelectMode && isSelected) {
                    var markPickerExpanded by remember(a.id) { mutableStateOf(false) }
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = LocalLinkpointDensity.current.screenPadding, end = LocalLinkpointDensity.current.screenPadding, bottom = LocalLinkpointDensity.current.rowVerticalPadding)
                            .testTag("radar_selected_action_bar"),
                        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                    ) {
                        ThemedFlowActionRow(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalSpacing = 6.dp,
                            verticalSpacing = 6.dp,
                        ) {
                            val profileRadarLabel = stringResource(R.string.social_people_profile)
                            ThemedHudChip(
                                label = profileRadarLabel,
                                icon = LinkpointIcons.Status.Info,
                                accessibilityLabel = AccessibleControlsDefaults.formatEntityActionLabel(
                                    profileRadarLabel,
                                    residentDisplayName,
                                    stringResource(R.string.social_people_resident_fallback),
                                ),
                                onClick = { host.openProfile(a.id, a.name ?: "—") },
                                modifier = Modifier.testTag("radar_action_profile"),
                            )
                            val imLabel = stringResource(R.string.login_disconnect_chat_tab_im)
                            ThemedHudChip(
                                label = imLabel,
                                icon = Icons.AutoMirrored.Filled.Chat,
                                accessibilityLabel = AccessibleControlsDefaults.formatEntityActionLabel(
                                    imLabel,
                                    residentDisplayName,
                                    stringResource(R.string.social_people_resident_fallback),
                                ),
                                onClick = { host.imTarget.value = a.id to (a.name ?: "—") },
                                modifier = Modifier.testTag("radar_action_im"),
                            )
                            val trackLabel = stringResource(R.string.radar_object_beacon)
                            ThemedHudChip(
                                label = trackLabel,
                                icon = Icons.Filled.Place,
                                checked = isTrackingThis,
                                accessibilityLabel = AccessibleControlsDefaults.formatEntityActionLabel(
                                    trackLabel,
                                    residentDisplayName,
                                    stringResource(R.string.social_people_resident_fallback),
                                ),
                                onClick = {
                                    if (isTrackingThis) {
                                        host.setActiveBeacon(null)
                                    } else {
                                        host.setActiveBeacon(
                                            WorldBeacon(
                                                label = residentDisplayName,
                                                position = Vec3(a.x.toFloat(), a.y.toFloat(), a.z.toFloat()),
                                                localId = null,
                                            ),
                                        )
                                    }
                                },
                                modifier = Modifier.testTag("radar_action_track"),
                            )
                            val teleportLabel = stringResource(R.string.social_info_teleport)
                            ThemedHudChip(
                                label = teleportLabel,
                                icon = Icons.Filled.Place,
                                enabled = isConnected,
                                accessibilityLabel = AccessibleControlsDefaults.formatEntityActionLabel(
                                    teleportLabel,
                                    residentDisplayName,
                                    stringResource(R.string.social_people_resident_fallback),
                                ),
                                onClick = {
                                    val _ = runConnectedSessionAction(host.session) {
                                        host.session.teleportToAvatar(a.id)
                                    }
                                },
                                modifier = Modifier.testTag("radar_action_teleport"),
                            )
                            val offerLabel = stringResource(R.string.social_people_offer_teleport)
                            ThemedHudChip(
                                label = offerLabel,
                                icon = LinkpointIcons.Comms.Send,
                                enabled = isConnected,
                                accessibilityLabel = AccessibleControlsDefaults.formatEntityActionLabel(
                                    offerLabel,
                                    residentDisplayName,
                                    stringResource(R.string.social_people_resident_fallback),
                                ),
                                onClick = {
                                    pendingTeleportPrompt = PendingTeleportPrompt(
                                        targetId = a.id,
                                        recipientName = residentDisplayName,
                                        mode = TeleportMessageMode.OFFER,
                                        isFriend = isFriend,
                                    )
                                },
                                modifier = Modifier.testTag("radar_action_offer"),
                            )
                            val requestLabel = stringResource(R.string.social_people_request)
                            ThemedHudChip(
                                label = requestLabel,
                                icon = LinkpointIcons.Comms.Send,
                                enabled = isConnected,
                                accessibilityLabel = AccessibleControlsDefaults.formatEntityActionLabel(
                                    requestLabel,
                                    residentDisplayName,
                                    stringResource(R.string.social_people_resident_fallback),
                                ),
                                onClick = {
                                    pendingTeleportPrompt = PendingTeleportPrompt(
                                        targetId = a.id,
                                        recipientName = residentDisplayName,
                                        mode = TeleportMessageMode.REQUEST,
                                        isFriend = isFriend,
                                    )
                                },
                                modifier = Modifier.testTag("radar_action_request"),
                            )
                            val followLabel =
                                if (isFollowingThis) {
                                    stringResource(R.string.social_people_stop)
                                } else {
                                    stringResource(R.string.social_people_follow)
                                }
                            val stoppedFollowingMessage =
                                stringResource(R.string.social_people_stopped_following)
                            ThemedHudChip(
                                label = followLabel,
                                icon = if (isFollowingThis) Icons.Filled.Stop else LinkpointIcons.Avatar.Walk,
                                checked = isFollowingThis,
                                enabled = isConnected || isFollowingThis,
                                accent = if (isFollowingThis) cs.error else cs.primary,
                                accessibilityLabel = AccessibleControlsDefaults.formatEntityActionLabel(
                                    followLabel,
                                    residentDisplayName,
                                    stringResource(R.string.social_people_resident_fallback),
                                ),
                                onClick = {
                                    if (isFollowingThis) {
                                        host.session.stopAutoPilot(stoppedFollowingMessage)
                                    } else {
                                        val _ = runConnectedSessionAction(host.session) {
                                            host.session.startFollowAvatar(a.id, a.name)
                                        }
                                    }
                                },
                                modifier = Modifier.testTag("radar_action_follow"),
                            )
                            val lookAtLabel = stringResource(R.string.social_people_look_at)
                            ThemedHudChip(
                                label = lookAtLabel,
                                icon = Icons.Filled.CenterFocusStrong,
                                accessibilityLabel = AccessibleControlsDefaults.formatEntityActionLabel(
                                    lookAtLabel,
                                    residentDisplayName,
                                    stringResource(R.string.social_people_resident_fallback),
                                ),
                                onClick = {
                                    val sceneObj = host.session.scene.findByFullId(a.id)
                                    val lookPos = sceneObj?.position ?: Vec3(
                                        a.x.toFloat(),
                                        a.y.toFloat(),
                                        a.z.toFloat(),
                                    )
                                    host.focusCameraTarget.value = CameraFocusTarget(
                                        fallbackPosition = lookPos,
                                        localId = sceneObj?.localId,
                                        fullId = a.id,
                                        displayName = residentDisplayName,
                                    )
                                },
                                modifier = Modifier.testTag("radar_action_lookat"),
                            )
                            val walkToLabel = stringResource(R.string.social_people_walk_to)
                            ThemedHudChip(
                                label = walkToLabel,
                                icon = LinkpointIcons.Avatar.Walk,
                                accessibilityLabel = AccessibleControlsDefaults.formatEntityActionLabel(
                                    walkToLabel,
                                    residentDisplayName,
                                    stringResource(R.string.social_people_resident_fallback),
                                ),
                                onClick = {
                                    host.session.startAutoPilotTo(
                                        a.x.toFloat(),
                                        a.y.toFloat(),
                                        a.z.toFloat(),
                                        label = a.name ?: residentFallback,
                                    )
                                },
                                modifier = Modifier.testTag("radar_action_walk"),
                            )
                            val friendActionLabel = if (isFriend) {
                                stringResource(R.string.social_people_unfriend)
                            } else {
                                stringResource(R.string.social_profile_extras_add_friend)
                            }
                            ThemedHudChip(
                                label = friendActionLabel,
                                icon = if (isFriend) LinkpointIcons.Avatar.RemoveBlock else LinkpointIcons.Avatar.AddFriend,
                                enabled = isConnected,
                                accessibilityLabel = AccessibleControlsDefaults.formatEntityActionLabel(
                                    friendActionLabel,
                                    residentDisplayName,
                                    stringResource(R.string.social_people_resident_fallback),
                                ),
                                onClick = {
                                    if (isFriend) {
                                        confirmRemoveFriendId = a.id to (a.name ?: residentFallback)
                                    } else {
                                        val _ = runConnectedSessionAction(host.session) {
                                            host.session.sendFriendRequest(a.id)
                                        }
                                    }
                                },
                                modifier = Modifier.testTag("radar_action_friend"),
                            )
                            val payRadarLabel = stringResource(R.string.social_people_pay_l)
                            ThemedHudChip(
                                label = payRadarLabel,
                                icon = Icons.Filled.AttachMoney,
                                accessibilityLabel = AccessibleControlsDefaults.formatEntityActionLabel(
                                    payRadarLabel,
                                    residentDisplayName,
                                    stringResource(R.string.social_people_resident_fallback),
                                ),
                                onClick = {
                                    host.openPaymentModal(PaymentTarget.Resident(a.id, a.name ?: "—"))
                                },
                                modifier = Modifier.testTag("radar_action_pay"),
                            )
                            val modToggleLabel = stringResource(R.string.radar_action_moderation)
                            ThemedHudChip(
                                label = modToggleLabel,
                                icon = Icons.Filled.Gavel,
                                checked = isModerationOpen,
                                accent = cs.error,
                                accessibilityLabel = AccessibleControlsDefaults.formatEntityActionLabel(
                                    toggleAvatarModLabel,
                                    residentDisplayName,
                                    stringResource(R.string.social_people_resident_fallback),
                                ),
                                onClick = {
                                    moderationAvatarId = if (isModerationOpen) null else a.id
                                },
                                modifier = Modifier.testTag("radar_moderation_toggle_${a.id}"),
                            )
                            val markLabel = stringResource(R.string.world_minimap_mark)
                            ThemedHudChip(
                                label = markLabel,
                                icon = LinkpointIcons.System.ThemeStudio,
                                active = markPickerExpanded || activeMarkColor != null,
                                checked = markPickerExpanded,
                                accent = cs.primary,
                                accessibilityLabel = AccessibleControlsDefaults.formatEntityActionLabel(
                                    markLabel,
                                    residentDisplayName,
                                    stringResource(R.string.social_people_resident_fallback),
                                ),
                                onClick = { markPickerExpanded = !markPickerExpanded },
                                modifier = Modifier.testTag("radar_action_mark"),
                            )
                        }
                        if (markPickerExpanded) {
                            AvatarMarkColorPickerStrip(
                                selectedColor = activeMarkColor,
                                onSelectColor = { color -> host.setAvatarMarkColor(a.id, color) },
                                onClearColor = { host.clearAvatarMarkColor(a.id) },
                                testTagPrefix = "radar_mark",
                            )
                        }

                        RadarAvatarModerationPanel(
                            host = host,
                            uiState = uiState,
                            a = a,
                            blocked = blocked,
                            isModerationOpen = isModerationOpen,
                            residentDisplayName = residentDisplayName,
                            isConnected = isConnected,
                            canModerateLand = canModerateLand,
                            canModerateParcelAvatars = canModerateParcelAvatars,
                            canManageEstate = canManageEstate,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun RadarAvatarModerationPanel(
    host: ViewerHost,
    uiState: RadarUiState,
    a: NearbyAvatar,
    blocked: Boolean,
    isModerationOpen: Boolean,
    residentDisplayName: String,
    isConnected: Boolean,
    canModerateLand: Boolean,
    canModerateParcelAvatars: Boolean,
    canManageEstate: Boolean,
) {
    val cs = MaterialTheme.colorScheme
    val primary = cs.primary
    with(uiState) {
        if (isModerationOpen) {
            RadarModerationBar(
                headerText = stringResource(R.string.radar_moderation_avatar_header),
                permissionHint = if (!canModerateLand || !canModerateParcelAvatars) {
                    stringResource(R.string.radar_moderation_no_land_permission)
                } else {
                    null
                },
                modifier = Modifier.testTag("radar_moderation_bar_${a.id}"),
            ) {
                val muteLabel = stringResource(
                    if (blocked) R.string.chat_action_unblock else R.string.voice_action_mute,
                )
                ThemedHudChip(
                    label = muteLabel,
                    icon = LinkpointIcons.Media.VolumeMuted,
                    accent = if (blocked) cs.primary else cs.error,
                    checked = blocked,
                    enabled = isConnected,
                    accessibilityLabel = AccessibleControlsDefaults.formatEntityActionLabel(
                        muteLabel,
                        residentDisplayName,
                        stringResource(R.string.social_people_resident_fallback),
                    ),
                    onClick = {
                        val label = a.name.orEmpty()
                        val _ = runConnectedSessionAction(host.session) {
                            if (blocked) {
                                host.session.unmuteEntity(a.id, label)
                            } else {
                                host.session.muteEntity(a.id, label, isObject = false)
                            }
                        }
                    },
                    modifier = Modifier.testTag("radar_action_block"),
                )
                val derenderLabel = stringResource(R.string.radar_action_derender)
                ThemedHudChip(
                    label = derenderLabel,
                    icon = LinkpointIcons.Action.VisibilityOff,
                    accent = cs.error,
                    accessibilityLabel = AccessibleControlsDefaults.formatEntityActionLabel(
                        derenderLabel,
                        residentDisplayName,
                        stringResource(R.string.social_people_resident_fallback),
                    ),
                    onClick = {
                        val _ = host.derenderTemporary(
                            id = a.id,
                            name = a.name ?: "—",
                            type = AssetBlacklistType.AVATAR,
                        )
                    },
                    modifier = Modifier.testTag("radar_action_derender"),
                )
                val freezeLabel = stringResource(R.string.radar_action_freeze)
                ThemedHudChip(
                    label = freezeLabel,
                    icon = LinkpointIcons.Action.ScrollFreeze,
                    accent = cs.error,
                    enabled = isConnected && canModerateParcelAvatars && a.id != host.session.selfId,
                    accessibilityLabel = AccessibleControlsDefaults.formatEntityActionLabel(
                        freezeLabel,
                        residentDisplayName,
                        stringResource(R.string.social_people_resident_fallback),
                    ),
                    onClick = {
                        confirmFreezeTarget = a.id to residentDisplayName
                    },
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("radar_action_freeze"),
                )
                val ejectLabel = stringResource(R.string.group_action_eject)
                ThemedHudChip(
                    label = ejectLabel,
                    icon = LinkpointIcons.System.Logout,
                    accent = cs.error,
                    enabled = isConnected && canModerateParcelAvatars && a.id != host.session.selfId,
                    accessibilityLabel = AccessibleControlsDefaults.formatEntityActionLabel(
                        ejectLabel,
                        residentDisplayName,
                        stringResource(R.string.social_people_resident_fallback),
                    ),
                    onClick = {
                        confirmEjectTarget = a.id to residentDisplayName
                    },
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("radar_action_eject"),
                )
                val banLabel = stringResource(R.string.group_action_ban)
                ThemedHudChip(
                    label = banLabel,
                    icon = LinkpointIcons.Action.BlockBan,
                    accent = cs.error,
                    enabled = isConnected && canModerateLand,
                    accessibilityLabel = AccessibleControlsDefaults.formatEntityActionLabel(
                        banLabel,
                        residentDisplayName,
                        stringResource(R.string.social_people_resident_fallback),
                    ),
                    onClick = {
                        pendingParcelBanTarget = PendingParcelBanTarget(
                            agentId = a.id,
                            displayName = residentDisplayName,
                            entryName = a.name.orEmpty(),
                        )
                    },
                    modifier = Modifier.testTag("radar_action_ban"),
                )
                if (canManageEstate) {
                    val estateBanLabel = stringResource(R.string.radar_action_estate_ban)
                    ThemedHudChip(
                        label = estateBanLabel,
                        icon = Icons.Filled.Gavel,
                        accent = cs.error,
                        enabled = isConnected,
                        accessibilityLabel = AccessibleControlsDefaults.formatEntityActionLabel(
                            estateBanLabel,
                            residentDisplayName,
                            stringResource(R.string.social_people_resident_fallback),
                        ),
                        onClick = {
                            confirmEstateBanTarget = a.id to residentDisplayName
                        },
                        modifier = Modifier.testTag("radar_action_estate_ban"),
                    )
                }
                val reportRadarLabel = stringResource(R.string.report_abuse_title)
                ThemedHudChip(
                    label = reportRadarLabel,
                    icon = LinkpointIcons.Status.ReportAbuse,
                    accent = cs.error,
                    accessibilityLabel = AccessibleControlsDefaults.formatEntityActionLabel(
                        reportRadarLabel,
                        residentDisplayName,
                        stringResource(R.string.social_people_resident_fallback),
                    ),
                    onClick = {
                        host.openAbuseReport(
                            ViewerHost.AbuseReportTarget(
                                abuserId = a.id,
                                abuserName = a.name,
                                position = Vec3(a.x.toFloat(), a.y.toFloat(), a.z.toFloat()),
                            ),
                        )
                    },
                    modifier = Modifier.testTag("radar_action_report_abuse"),
                )
            }
        }
    }
}
