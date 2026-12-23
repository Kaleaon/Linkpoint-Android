package app.linkpoint.viewer.ui

import android.content.ClipData
import android.content.Context
import android.content.Intent
import androidx.annotation.StringRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.automirrored.filled.HelpOutline
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.AccountBalanceWallet
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Checkroom
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.Contacts
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Event
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.filled.Flag
import androidx.compose.material.icons.filled.Gamepad
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.Inventory2
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Landscape
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Outbox
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material.icons.filled.Radar
import androidx.compose.material.icons.filled.RecordVoiceOver
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.SmartToy
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.ViewInAr
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.toClipEntry
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.core.net.toUri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.ViewerIdentity
import app.linkpoint.core.cache.AssetCacheManager
import app.linkpoint.core.model.AvatarPickSummary
import app.linkpoint.core.model.AvatarProfile
import app.linkpoint.core.model.DisplayNameFormat
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.MuteEntry
import app.linkpoint.core.model.MuteFlags
import app.linkpoint.core.model.MuteListCodec
import app.linkpoint.core.model.MuteType
import app.linkpoint.core.scene.AreaSearchEngine
import app.linkpoint.core.scene.AreaSearchItem
import app.linkpoint.core.scene.AreaSearchQuery
import app.linkpoint.core.tools.Contact
import app.linkpoint.core.tools.Contacts
import app.linkpoint.core.tools.Ics
import app.linkpoint.core.tools.IcsEvent
import app.linkpoint.core.tools.LinkResult
import app.linkpoint.core.tools.LinkService
import app.linkpoint.core.tools.LovenseConfig
import app.linkpoint.core.tools.LovenseLocalTlsPolicy
import app.linkpoint.core.tools.PairingPayloadCodec
import app.linkpoint.core.tools.PresenceStatus
import app.linkpoint.core.tools.RlvaOwnerVerificationMode
import app.linkpoint.viewer.BuildConfig
import app.linkpoint.viewer.LocalGridRuntime
import app.linkpoint.viewer.LocalGridService
import app.linkpoint.viewer.LocalGridStatus
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.input.KeyChord
import app.linkpoint.viewer.input.WorldAction
import app.linkpoint.viewer.localizedLabel
import app.linkpoint.viewer.security.BiometricGate
import app.linkpoint.viewer.security.BiometricGatePolicy
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.ContainerTone
import app.linkpoint.viewer.theme.LayoutPack
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.PaletteFamily
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.PreviewCardChrome
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.SurfaceTreatment
import app.linkpoint.viewer.theme.family
import app.linkpoint.viewer.theme.opaqueContainerColors
import app.linkpoint.viewer.ui.components.EntityActionButtonStyle
import app.linkpoint.viewer.ui.components.LinkpointHaptics
import app.linkpoint.viewer.ui.components.LinkpointSnackbarHost
import app.linkpoint.viewer.ui.components.LinkpointStateBlock
import app.linkpoint.viewer.ui.components.LocalSnackbarHostState
import app.linkpoint.viewer.ui.components.PredictiveBackContentHost
import app.linkpoint.viewer.ui.components.ResponsiveLazyColumn
import app.linkpoint.viewer.ui.components.ResponsiveScreenContainer
import app.linkpoint.viewer.ui.components.SafeListItem
import app.linkpoint.viewer.ui.components.SkeletonDetail
import app.linkpoint.viewer.ui.components.SliderValueUnit
import app.linkpoint.viewer.ui.components.StateBlockKind
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedDividerStyle
import app.linkpoint.viewer.ui.components.ThemedEntityActionButton
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedLabeledSlider
import app.linkpoint.viewer.ui.components.ThemedRadioRow
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.XmbSilkWaveBackdrop
import app.linkpoint.viewer.ui.components.artDecoSteppedFrame
import app.linkpoint.viewer.ui.components.audioClickable
import app.linkpoint.viewer.ui.components.bevel3DFrame
import app.linkpoint.viewer.ui.components.effectiveResponsiveMaxWidth
import app.linkpoint.viewer.ui.components.frutigerAeroGloss
import app.linkpoint.viewer.ui.components.linkpointAssertiveAlert
import app.linkpoint.viewer.ui.components.linkpointFieldError
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.viewer.ui.components.macAquaPinstripe
import app.linkpoint.viewer.ui.components.showUndoSnackbar
import app.linkpoint.viewer.ui.components.skeuomorphRoundedBevel
import app.linkpoint.viewer.ui.components.themedLiquidGlass
import app.linkpoint.viewer.ui.qr.QrPairingSheet
import app.linkpoint.viewer.ui.qr.QrSummaryRow
import app.linkpoint.viewer.world.GraphicsPreset
import app.linkpoint.viewer.world.GraphicsQualitySnapshot
import app.linkpoint.viewer.world.WorldRenderOptimization
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeParseException
import java.util.UUID
import kotlin.math.roundToInt

internal enum class MoreSection(
    @param:StringRes val titleRes: Int,
) {
    WORLD_AND_ASSETS(R.string.more_section_world_and_assets),
    SOCIAL_AND_GRID(R.string.more_section_social_and_grid),
    SYSTEM_AND_ACCOUNT(R.string.more_section_system_and_account),
}

/**
 * Declutter slice 9 (#2444): the SYSTEM_AND_ACCOUNT section (MCP agent, cache,
 * diagnostics, grid console, developer settings, ...) starts collapsed so the
 * More hub opens on world/social destinations; every section header toggles.
 * Settings stays reachable via its quick tile either way.
 */
internal fun defaultMoreSectionExpanded(section: MoreSection): Boolean = section != MoreSection.SYSTEM_AND_ACCOUNT

internal fun toggleMoreSectionCollapsed(
    collapsed: Set<MoreSection>,
    section: MoreSection,
): Set<MoreSection> = if (section in collapsed) collapsed - section else collapsed + section

/**
 * Computes the adaptive Metro (`NavChrome.TOP_PIVOT`) live tile column count from the available
 * container width and active [fontScale]:
 * - `< SHELL_ULTRA_COMPACT_WIDTH_BREAKPOINT` (`360.dp`) or `fontScale >= 1.5f` -> 1 column
 * - `360.dp..599.dp` -> 2 columns (phone)
 * - `600.dp..839.dp` -> 3 columns (medium / foldable)
 * - `>= 840.dp` -> 4 columns (expanded tablet / desktop)
 */
internal fun metroMoreTileColumnsForWidth(
    availableWidth: Dp,
    fontScale: Float = 1f,
): Int = when {
    availableWidth < SHELL_ULTRA_COMPACT_WIDTH_BREAKPOINT || fontScale >= 1.5f -> 1
    availableWidth >= 840.dp -> 4
    availableWidth >= 600.dp -> 3
    else -> 2
}

internal fun metroMoreTileColorPairs(cs: ColorScheme): List<Pair<Color, Color>> = listOf(
    cs.primary to cs.onPrimary,
    cs.secondary to cs.onSecondary,
    cs.tertiary to cs.onTertiary,
    cs.primaryContainer to cs.onPrimaryContainer,
)

internal fun resolveMetroTileSubtitleColor(
    contentColor: Color,
    backgroundColor: Color,
    alpha: Float = 0.88f,
): Color {
    val opaqueBg = backgroundColor.copy(alpha = 1f)
    val dimmed = ColorContrast.compositeOver(contentColor.copy(alpha = alpha), opaqueBg)
    return ColorContrast.ensureMinContrast(dimmed, opaqueBg, ColorContrast.WCAG_AA_TEXT)
}

private val METRO_MORE_HUB_MAX_WIDTH: Dp = 1120.dp
private val STANDARD_MORE_HUB_MAX_WIDTH: Dp = 760.dp

/** Pure back-stack logic for More sub-screens (multi-hop, cross-tab return). */
object MoreRouteStack {
    data class Step<T : Enum<T>>(
        val stack: List<T>,
        val restoredDestination: NavDestination?,
    )

    fun <T : Enum<T>> push(stack: List<T>, route: T): List<T> = if (stack.lastOrNull() == route) stack else stack + route

    fun <T : Enum<T>> stepBack(
        stack: List<T>,
        returnDestination: NavDestination?,
    ): Step<T> = when {
        stack.isEmpty() -> Step(emptyList(), null)
        stack.size == 1 -> Step(emptyList(), returnDestination)
        else -> Step(stack.dropLast(1), null)
    }

    fun <T : Enum<T>> encode(stack: List<T>): List<String> = stack.map { it.name }

    fun <T : Enum<T>> decode(names: List<String>, entries: List<T>): List<T> = names.mapNotNull { name -> entries.firstOrNull { it.name == name } }
}

internal enum class MoreScreen(
    @param:StringRes val labelRes: Int,
    @param:StringRes val shortTitleRes: Int = labelRes,
    @param:StringRes val subtitleRes: Int = R.string.more_empty_subtitle,
    val icon: ImageVector = Icons.Filled.Settings,
    val section: MoreSection? = null,
    val isQuickTile: Boolean = false,
) {
    INVENTORY(
        labelRes = R.string.more_inventory_label,
        shortTitleRes = R.string.more_inventory_label,
        subtitleRes = R.string.more_inventory_subtitle,
        icon = Icons.Filled.Inventory2,
        section = null,
        isQuickTile = false,
    ),
    OUTFITS(
        labelRes = R.string.more_outfits_label,
        shortTitleRes = R.string.more_outfits_short,
        subtitleRes = R.string.more_outfits_subtitle,
        icon = Icons.Filled.Checkroom,
        isQuickTile = true,
    ),
    GRID_SEARCH(
        labelRes = R.string.more_grid_search_label,
        shortTitleRes = R.string.more_grid_search_short,
        subtitleRes = R.string.more_grid_search_subtitle,
        icon = Icons.Filled.Search,
        isQuickTile = true,
    ),
    GESTURES(
        labelRes = R.string.more_gestures_label,
        subtitleRes = R.string.more_gestures_subtitle,
        icon = Icons.Filled.RecordVoiceOver,
        section = MoreSection.WORLD_AND_ASSETS,
    ),
    ASSET_UPLOAD(
        labelRes = R.string.more_asset_upload_label,
        subtitleRes = R.string.more_asset_upload_subtitle,
        icon = Icons.Filled.CloudUpload,
        section = MoreSection.WORLD_AND_ASSETS,
    ),
    CONTROLS(
        labelRes = R.string.more_controls_label,
        subtitleRes = R.string.more_controls_subtitle,
        icon = Icons.Filled.Gamepad,
        section = MoreSection.WORLD_AND_ASSETS,
    ),
    PROFILE(
        labelRes = R.string.more_profile_label,
        subtitleRes = R.string.more_profile_subtitle,
        icon = Icons.Filled.AccountCircle,
        section = null,
    ),
    AREA_SEARCH(
        labelRes = R.string.more_area_search_label,
        subtitleRes = R.string.more_area_search_subtitle,
        icon = Icons.Filled.Radar,
        section = MoreSection.WORLD_AND_ASSETS,
    ),
    GROUPS(
        labelRes = R.string.more_groups_label,
        subtitleRes = R.string.more_groups_subtitle,
        icon = Icons.Filled.Groups,
        section = MoreSection.SOCIAL_AND_GRID,
    ),
    NOTICES(
        labelRes = R.string.more_notices_label,
        subtitleRes = R.string.more_notices_subtitle,
        icon = Icons.Filled.Notifications,
        section = MoreSection.SOCIAL_AND_GRID,
    ),
    PARCEL(
        labelRes = R.string.more_parcel_label,
        subtitleRes = R.string.more_parcel_subtitle,
        icon = Icons.Filled.Landscape,
        section = MoreSection.WORLD_AND_ASSETS,
    ),
    TRANSACTIONS(
        labelRes = R.string.more_transactions_label,
        subtitleRes = R.string.more_transactions_subtitle,
        icon = Icons.Filled.AccountBalanceWallet,
        section = MoreSection.SOCIAL_AND_GRID,
    ),
    PLACES(
        labelRes = R.string.more_places_label,
        subtitleRes = R.string.more_places_subtitle,
        icon = Icons.Filled.Place,
        section = null,
        isQuickTile = true,
    ),
    TELEPORT(
        labelRes = R.string.more_teleport_label,
        subtitleRes = R.string.more_teleport_subtitle,
        icon = Icons.Filled.Explore,
        section = MoreSection.WORLD_AND_ASSETS,
    ),
    DESTINATIONS(
        labelRes = R.string.more_destinations_label,
        subtitleRes = R.string.more_destinations_subtitle,
        icon = Icons.Filled.Public,
        section = MoreSection.WORLD_AND_ASSETS,
    ),
    SOUND(
        labelRes = R.string.more_sound_label,
        subtitleRes = R.string.more_sound_subtitle,
        icon = Icons.AutoMirrored.Filled.VolumeUp,
        section = MoreSection.WORLD_AND_ASSETS,
    ),
    BLOCKED(
        labelRes = R.string.more_blocked_label,
        subtitleRes = R.string.more_blocked_subtitle,
        icon = Icons.Filled.Block,
        section = MoreSection.SOCIAL_AND_GRID,
    ),
    EXPERIENCES(
        labelRes = R.string.more_experiences_label,
        subtitleRes = R.string.more_experiences_subtitle,
        icon = Icons.Filled.Security,
        section = MoreSection.SOCIAL_AND_GRID,
    ),
    ASSET_BLACKLIST(
        labelRes = R.string.more_asset_blacklist_label,
        subtitleRes = R.string.more_asset_blacklist_subtitle,
        icon = Icons.Filled.VisibilityOff,
        section = MoreSection.WORLD_AND_ASSETS,
    ),
    CALENDAR(
        labelRes = R.string.more_calendar_label,
        subtitleRes = R.string.more_calendar_subtitle,
        icon = Icons.Filled.Event,
        section = MoreSection.SOCIAL_AND_GRID,
    ),
    MCP_AGENT(
        labelRes = R.string.more_mcp_agent_label,
        subtitleRes = R.string.more_mcp_agent_subtitle,
        icon = Icons.Filled.SmartToy,
        section = MoreSection.SYSTEM_AND_ACCOUNT,
    ),
    SETTINGS(
        labelRes = R.string.more_settings_label,
        shortTitleRes = R.string.shell_login_settings,
        subtitleRes = R.string.more_settings_subtitle,
        icon = Icons.Filled.Settings,
        section = null,
        isQuickTile = true,
    ),
    CACHE(
        labelRes = R.string.more_cache_label,
        subtitleRes = R.string.more_cache_subtitle,
        icon = Icons.Filled.Storage,
        section = MoreSection.SYSTEM_AND_ACCOUNT,
    ),
    DIAGNOSTICS(
        labelRes = R.string.more_diagnostics_label,
        subtitleRes = R.string.more_diagnostics_subtitle,
        icon = Icons.Filled.BugReport,
        section = MoreSection.SYSTEM_AND_ACCOUNT,
    ),
    HELP_GRID_STATUS(
        labelRes = R.string.more_help_grid_status_label,
        subtitleRes = R.string.more_help_grid_status_subtitle,
        icon = Icons.AutoMirrored.Filled.HelpOutline,
        section = MoreSection.SYSTEM_AND_ACCOUNT,
    ),
    REPORT_ABUSE(
        labelRes = R.string.more_report_abuse_label,
        subtitleRes = R.string.more_report_abuse_subtitle,
        icon = Icons.Filled.Flag,
        section = MoreSection.SOCIAL_AND_GRID,
    ),
    OFFLINE_GRID(
        labelRes = R.string.more_offline_grid_label,
        subtitleRes = R.string.more_offline_grid_subtitle,
        icon = Icons.Filled.Dns,
        section = MoreSection.SYSTEM_AND_ACCOUNT,
    ),
    GRID_CONSOLE(
        labelRes = R.string.more_grid_console_label,
        subtitleRes = R.string.more_grid_console_subtitle,
        icon = Icons.Filled.Terminal,
        section = MoreSection.SYSTEM_AND_ACCOUNT,
    ),
    DEVELOPER_SETTINGS(
        labelRes = R.string.more_developer_settings_label,
        icon = Icons.Filled.Build,
        section = MoreSection.SYSTEM_AND_ACCOUNT,
    ),
}

private fun syncMoreSubscreenState(
    host: ViewerHost,
    backStack: List<String>,
    screen: MoreScreen?,
) {
    val currentScreen = MoreRouteStack.decode(backStack, MoreScreen.entries).lastOrNull()
    if (currentScreen == screen && host.pendingMoreNavigation.value == null) {
        host.reportMoreSubscreen(screen?.name)
    }
    host.setLayoutPanelVisible("blacklist", screen == MoreScreen.ASSET_BLACKLIST)
}

@Composable
private fun rememberCollapsedMoreSectionNames(): MutableState<List<String>> = rememberSaveable(
    stateSaver = listSaver<List<String>, String>(save = { it }, restore = { it }),
) {
    mutableStateOf(
        MoreSection.entries.filter { !defaultMoreSectionExpanded(it) }.map { it.name },
    )
}

/**
 * Returns `true` when More screen quick tiles must draw their backdrop decoration
 * inside `Surface` content so `Surface`'s `tileShape` clips full-bounds geometry (such as
 * `MAC_AQUA`'s horizontal pinstripes) to the tile's rounded corners.
 */
internal fun moreTileAppliesBackdropInsideSurfaceClip(
    navChrome: NavChrome,
): Boolean = navChrome == NavChrome.MAC_AQUA

private fun Modifier.moreSurfaceInnerBackdrop(enabled: Boolean): Modifier = if (enabled) macAquaPinstripe() else this

@Composable
fun MoreScreen(
    host: ViewerHost,
    returnDestination: NavDestination? = null,
    onReturnToDestination: (NavDestination) -> Unit = {},
) {
    var backStack by rememberSaveable(
        stateSaver = listSaver<List<String>, String>(save = { it }, restore = { it }),
    ) { mutableStateOf(emptyList()) }
    val routeStack = MoreRouteStack.decode(backStack, MoreScreen.entries)
    val screen = routeStack.lastOrNull()
    var collapsedSectionNames by rememberCollapsedMoreSectionNames()

    fun openRoute(
        target: MoreScreen,
        pushCurrent: Boolean = false,
    ) {
        backStack =
            MoreRouteStack.encode(
                if (pushCurrent) MoreRouteStack.push(routeStack, target) else listOf(target),
            )
    }
    val openSettingsRequested by host.openSettingsRequested.collectAsState()
    LaunchedEffect(openSettingsRequested) {
        if (openSettingsRequested) {
            backStack = MoreRouteStack.encode(listOf(MoreScreen.SETTINGS))
            host.openSettingsRequested.value = false
        }
    }
    val mcpMoreReq by host.pendingMoreNavigation.collectAsState()
    LaunchedEffect(mcpMoreReq) {
        val req = mcpMoreReq ?: return@LaunchedEffect
        val targetName = req.second
        if (targetName == null) {
            backStack = emptyList()
        } else {
            MoreScreen.entries.firstOrNull { it.name.equals(targetName, ignoreCase = true) }?.let { target ->
                when (target) {
                    MoreScreen.PLACES -> {
                        backStack = emptyList()
                        host.openPlacesDrawer(PlacesTab.FAVORITES)
                    }

                    MoreScreen.TELEPORT -> {
                        backStack = emptyList()
                        host.openPlacesDrawer(PlacesTab.LANDMARKS)
                    }

                    MoreScreen.DESTINATIONS -> {
                        backStack = emptyList()
                        host.openPlacesDrawer(PlacesTab.DESTINATIONS)
                    }

                    else -> {
                        val shouldPush = host.pendingMorePush.value == req.first && returnDestination == null
                        backStack = MoreRouteStack.encode(
                            if (shouldPush) MoreRouteStack.push(routeStack, target) else listOf(target),
                        )
                    }
                }
            }
        }
        host.consumeMoreNavigation(req.first)
    }
    LaunchedEffect(screen) {
        syncMoreSubscreenState(host, backStack, screen)
    }
    val s = screen
    val navigateBack: () -> Unit = {
        if (s == MoreScreen.PROFILE) {
            host.dismissProfile()
        }
        val step = MoreRouteStack.stepBack(routeStack, returnDestination)
        backStack = MoreRouteStack.encode(step.stack)
        step.restoredDestination?.let(onReturnToDestination)
    }
    if (s == null) {
        val cs = MaterialTheme.colorScheme
        val layout = LocalLinkpointLayout.current
        val look = LocalLinkpointLook.current
        val glassEnabled = LocalGlassEffectsEnabled.current
        val navChrome = layout.navChrome
        val isMetro = navChrome == NavChrome.TOP_PIVOT
        val presence by host.session.presenceConfig.collectAsState()
        val unreadNotifications by host.session.unreadNotificationCount.collectAsState()
        val unreadGroupNotices by host.session.unreadNoticeCount.collectAsState()
        val pendingOutbox by host.pendingOutboxItems.collectAsState()
        val region by host.session.region.collectAsStateWithLifecycle()
        val balance by host.session.balance.collectAsStateWithLifecycle()
        val inventory by host.session.inventory.collectAsStateWithLifecycle()
        val muteList by host.session.muteList.collectAsStateWithLifecycle()
        val cacheOverview by host.cacheOverview.collectAsStateWithLifecycle()
        val privacyShield by host.privacyShieldState.collectAsStateWithLifecycle()
        val rlvaEnabled by host.rlvaEnabled.collectAsStateWithLifecycle()
        val rlvaRestrictions by host.session.rlvaRestrictions.collectAsStateWithLifecycle()
        val hideLocation =
            remember(rlvaEnabled, rlvaRestrictions, privacyShield.isActive) {
                privacyShield.effectiveHideLocation(
                    rlvaHidesLocation = rlvaEnabled && !host.session.rlva.canShowLocation(),
                )
            }
        val activeLocaleTags = LocalConfiguration.current.locales.toLanguageTags()
        val maskedBalanceLabel = stringResource(R.string.privacy_shield_masked_balance)
        val formattedBalance =
            remember(balance, privacyShield.isActive, maskedBalanceLabel, activeLocaleTags) {
                privacyShield.formatBalance(balance, maskedBalanceLabel)
            }
        val collapsedSections = collapsedSectionNames.mapNotNull { name ->
            MoreSection.entries.firstOrNull { it.name == name }
        }.toSet()
        val quickTiles = remember { MoreScreen.entries.filter { it.isQuickTile } }
        val openItem: (MoreScreen) -> Unit = { target ->
            when (target) {
                MoreScreen.REPORT_ABUSE -> host.openAbuseReport()

                MoreScreen.PLACES -> host.openPlacesDrawer(PlacesTab.FAVORITES)

                MoreScreen.TELEPORT -> host.openPlacesDrawer(PlacesTab.LANDMARKS)

                MoreScreen.DESTINATIONS -> host.openPlacesDrawer(PlacesTab.DESTINATIONS)

                MoreScreen.PROFILE -> {
                    if (host.session.selfId != null) {
                        host.openOwnProfile()
                    } else {
                        host.dismissProfile()
                        openRoute(MoreScreen.PROFILE)
                    }
                }

                else -> openRoute(target)
            }
        }

        val tileShape = look.tileShape
        val sectionShape = look.cardShape
        val isFrosted = look.surfaceTreatment == SurfaceTreatment.FROSTED && glassEnabled
        val hubChrome = resolveMoreHubChromeConfig(
            layout = layout,
            look = look,
            glassEnabled = glassEnabled,
        )
        val tileSurfaceColor = hubChrome.tileSurfaceColor
        val sectionSurfaceColor = look.sectionSurface
        val cardBorder = hubChrome.sectionCardBorder
        val profileAndTileBorder = hubChrome.profileAndTileBorder
        val listMaxWidth = if (isMetro) METRO_MORE_HUB_MAX_WIDTH else STANDARD_MORE_HUB_MAX_WIDTH
        val effectiveListMaxWidth = effectiveResponsiveMaxWidth(maxWidth = listMaxWidth, lookMeasure = look.measure)
        val metroTileColors = metroMoreTileColorPairs(cs)
        val fontScale = LocalDensity.current.fontScale
        val cacheBytesUsed =
            cacheOverview.allGridsBytesUsed.coerceAtLeast(cacheOverview.totalBytesUsed)

        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            val availableWidth =
                if (effectiveListMaxWidth != Dp.Unspecified) {
                    minOf(maxWidth, effectiveListMaxWidth)
                } else {
                    maxWidth
                }
            val metroColumns = metroMoreTileColumnsForWidth(availableWidth, fontScale = fontScale)
            val quickTileColumns = if (maxWidth < SHELL_ULTRA_COMPACT_WIDTH_BREAKPOINT) 1 else 2

            ResponsiveLazyColumn(
                modifier = Modifier.fillMaxSize(),
                listModifier = Modifier.testTag("more_menu_list"),
                maxWidth = listMaxWidth,
            ) {
                item(key = "my_profile") {
                    MoreProfileCard(
                        accountLabel = host.activeAccountLabel(),
                        presenceStatus = presence.status,
                        layout = layout,
                        look = look,
                        hubChrome = hubChrome,
                        glassEnabled = glassEnabled,
                        onClick = {
                            if (host.session.selfId != null) {
                                host.openOwnProfile()
                            } else {
                                host.dismissProfile()
                                openRoute(MoreScreen.PROFILE)
                            }
                        },
                    )
                }

                item(key = "quick_tiles") {
                    if (isMetro) {
                        val quickTileModels =
                            quickTiles.map { tile ->
                                buildMetroMoreTileModel(
                                    screen = tile,
                                    unreadNotifications = unreadNotifications,
                                    unreadGroupNotices = unreadGroupNotices,
                                    regionName = if (hideLocation) null else region?.name,
                                    formattedBalance = formattedBalance,
                                    inventory = inventory,
                                    blockedCount = muteList.size,
                                    cacheBytesUsed = cacheBytesUsed,
                                    onClick = { openItem(tile) },
                                )
                            }
                        MetroMoreTileGrid(
                            tiles = quickTileModels,
                            columns = metroColumns,
                            metroTileColors = metroTileColors,
                            colorOffset = 0,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("more_quick_tiles"),
                        )
                    } else {
                        Column(
                            modifier =
                            Modifier
                                .fillMaxWidth()
                                .testTag("more_quick_tiles"),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            quickTiles.chunked(quickTileColumns).forEach { rowItems ->
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    rowItems.forEach { tile ->
                                        val tileElevation =
                                            if (navChrome == NavChrome.SKEUOMORPH) {
                                                look.cardElevation
                                            } else {
                                                0.dp
                                            }
                                        val tileDecor =
                                            when {
                                                isFrosted -> {
                                                    Modifier.themedLiquidGlass(
                                                        cornerRadius = layout.cornerMedium,
                                                        alpha = 0.76f,
                                                        refractionStrength = 0.85f,
                                                    )
                                                }

                                                navChrome == NavChrome.WINAMP_CLASSIC ||
                                                    navChrome == NavChrome.WIN95_CLASSIC -> {
                                                    Modifier.bevel3DFrame(
                                                        raised = true,
                                                        thickness = 1.5.dp,
                                                    )
                                                }

                                                navChrome == NavChrome.SKEUOMORPH -> {
                                                    Modifier
                                                        .shadow(
                                                            elevation = tileElevation,
                                                            shape = tileShape,
                                                            clip = false,
                                                        )
                                                        .skeuomorphRoundedBevel(
                                                            cornerRadius = layout.cornerMedium,
                                                            raised = true,
                                                            thickness = 1.5.dp,
                                                        )
                                                }

                                                navChrome == NavChrome.FRUTIGER_AERO -> {
                                                    if (hubChrome.useAeroTileGloss) {
                                                        Modifier.frutigerAeroGloss(
                                                            cornerRadius = hubChrome.tileGlossCornerRadius,
                                                            tint = cs.surfaceContainerHigh,
                                                        )
                                                    } else {
                                                        Modifier
                                                    }
                                                }

                                                else -> {
                                                    Modifier
                                                }
                                            }
                                        Surface(
                                            shape = tileShape,
                                            color = tileSurfaceColor,
                                            border = profileAndTileBorder,
                                            tonalElevation = tileElevation,
                                            shadowElevation = tileElevation,
                                            modifier =
                                            Modifier
                                                .weight(1f)
                                                .defaultMinSize(minHeight = 68.dp)
                                                .then(tileDecor)
                                                .clip(tileShape)
                                                .audioClickable(role = Role.Button) { openItem(tile) }
                                                .testTag("more_item_${tile.name.lowercase()}"),
                                        ) {
                                            Row(
                                                modifier =
                                                Modifier
                                                    .fillMaxWidth()
                                                    .moreSurfaceInnerBackdrop(moreTileAppliesBackdropInsideSurfaceClip(navChrome))
                                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                            ) {
                                                Box(
                                                    modifier = Modifier
                                                        .size(36.dp)
                                                        .clip(
                                                            resolveMoreQuickTileIconBadgeShape(
                                                                navChrome = navChrome,
                                                                shapes = MaterialTheme.shapes,
                                                            ),
                                                        )
                                                        .background(
                                                            if (navChrome == NavChrome.PIP_BOY) {
                                                                cs.primary.copy(alpha = 0.16f)
                                                            } else {
                                                                cs.opaqueContainerColors(ContainerTone.PRIMARY).container
                                                            },
                                                        ),
                                                    contentAlignment = Alignment.Center,
                                                ) {
                                                    Icon(
                                                        imageVector = tile.icon,
                                                        contentDescription = null,
                                                        tint =
                                                        if (navChrome ==
                                                            NavChrome.PIP_BOY
                                                        ) {
                                                            cs.primary
                                                        } else {
                                                            cs.opaqueContainerColors(ContainerTone.PRIMARY).content
                                                        },
                                                        modifier = Modifier.size(20.dp),
                                                    )
                                                }
                                                Column(modifier = Modifier.weight(1f)) {
                                                    Text(
                                                        text =
                                                        SettingsThemeStyle.formatTitle(
                                                            stringResource(tile.shortTitleRes),
                                                            layout,
                                                        ),
                                                        style = MaterialTheme.typography.titleSmall,
                                                        fontWeight = FontWeight.SemiBold,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis,
                                                    )
                                                    Text(
                                                        text = stringResource(tile.subtitleRes),
                                                        style = MaterialTheme.typography.labelSmall,
                                                        color = cs.onSurfaceVariant,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis,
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

                MoreSection.entries.forEachIndexed { sectionIndex, section ->
                    val sectionItems = MoreScreen.entries.filter { it.section == section }
                    val sectionExpanded = section !in collapsedSections
                    item(key = "section_${section.name}") {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            MoreSectionToggleHeader(
                                section = section,
                                expanded = sectionExpanded,
                                onToggle = {
                                    collapsedSectionNames =
                                        toggleMoreSectionCollapsed(collapsedSections, section)
                                            .map { it.name }
                                },
                            )
                            if (isMetro) {
                                val metroSectionTiles = buildList {
                                    if (section == MoreSection.SYSTEM_AND_ACCOUNT && pendingOutbox.isNotEmpty()) {
                                        add(
                                            MetroMoreTileModel(
                                                testTag = "more_item_offline_outbox",
                                                title = stringResource(R.string.offline_outbox_more_title),
                                                subtitle = pluralStringResource(
                                                    R.plurals.offline_outbox_banner_subtitle,
                                                    pendingOutbox.size,
                                                    pendingOutbox.size,
                                                ),
                                                icon = Icons.Filled.Outbox,
                                                badgeCount = pendingOutbox.size,
                                                badgeTag = "more_item_offline_outbox_badge",
                                                onClick = { host.openOutboxReviewSheet() },
                                            ),
                                        )
                                    }
                                    if (sectionExpanded) {
                                        sectionItems.forEach { m ->
                                            add(
                                                buildMetroMoreTileModel(
                                                    screen = m,
                                                    unreadNotifications = unreadNotifications,
                                                    unreadGroupNotices = unreadGroupNotices,
                                                    regionName = if (hideLocation) null else region?.name,
                                                    formattedBalance = formattedBalance,
                                                    inventory = inventory,
                                                    blockedCount = muteList.size,
                                                    cacheBytesUsed = cacheBytesUsed,
                                                    onClick = { openItem(m) },
                                                ),
                                            )
                                        }
                                    }
                                }
                                if (metroSectionTiles.isNotEmpty()) {
                                    MetroMoreTileGrid(
                                        tiles = metroSectionTiles,
                                        columns = metroColumns,
                                        metroTileColors = metroTileColors,
                                        colorOffset = sectionIndex + 1,
                                        modifier = Modifier.fillMaxWidth(),
                                    )
                                }
                            } else {
                                val sectionElevation =
                                    if (navChrome == NavChrome.SKEUOMORPH) {
                                        look.cardElevation
                                    } else {
                                        0.dp
                                    }
                                val sectionDecor =
                                    if (navChrome == NavChrome.SKEUOMORPH) {
                                        Modifier.skeuomorphRoundedBevel(
                                            cornerRadius = layout.cornerMedium,
                                            raised = true,
                                            thickness = 1.5.dp,
                                        )
                                    } else {
                                        Modifier
                                    }
                                Surface(
                                    shape = sectionShape,
                                    color = sectionSurfaceColor,
                                    border = cardBorder,
                                    tonalElevation = sectionElevation,
                                    shadowElevation = sectionElevation,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .then(sectionDecor)
                                        .testTag("more_section_card_${section.name.lowercase()}"),
                                ) {
                                    Column(modifier = Modifier.fillMaxWidth()) {
                                        if (section == MoreSection.SYSTEM_AND_ACCOUNT && pendingOutbox.isNotEmpty()) {
                                            PendingOutboxMoreRow(pendingOutbox.size, sectionExpanded && sectionItems.isNotEmpty()) { host.openOutboxReviewSheet() }
                                        }
                                        if (sectionExpanded) {
                                            sectionItems.forEachIndexed { idx, m ->
                                                MoreMenuSectionItemRow(
                                                    item = m,
                                                    unreadNotifications = unreadNotifications,
                                                    unreadGroupNotices = unreadGroupNotices,
                                                    onOpen = { openItem(m) },
                                                )
                                                if (idx < sectionItems.lastIndex) {
                                                    ThemedHorizontalDivider(
                                                        modifier = Modifier.padding(start = 48.dp),
                                                        style = ThemedDividerStyle.SUBTLE,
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
        return
    }
    PredictiveBackContentHost(
        enabled = true,
        onBack = navigateBack,
        modifier = Modifier.fillMaxSize(),
    ) {
        Column(Modifier.fillMaxSize()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                ThemedIconButton(
                    onClick = navigateBack,
                    modifier =
                    Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("more_back_button"),
                ) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.shell_more_back_cd)) }
                Text(stringResource(s.labelRes), style = MaterialTheme.typography.titleMedium)
                if (returnDestination != null && routeStack.size == 1) {
                    Spacer(Modifier.weight(1f))
                    ThemedChip(
                        onClick = navigateBack,
                        label = {
                            Text(
                                stringResource(R.string.shell_more_return_to_tab, stringResource(returnDestination.labelRes)),
                            )
                        },
                        respectLookChips = true,
                        modifier =
                        Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("more_return_tab_chip"),
                    )
                }
            }
            ThemedHorizontalDivider()
            MoreSubscreenContent(
                host = host,
                screen = s,
                navigateBack = navigateBack,
                openRoute = { target, pushCurrent -> openRoute(target, pushCurrent) },
            )
        }
    }
}

@Composable
private fun MoreMenuSectionItemRow(
    item: MoreScreen,
    unreadNotifications: Int,
    unreadGroupNotices: Int,
    onOpen: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    Row(
        modifier =
        Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 56.dp)
            .audioClickable(role = Role.Button, onClick = onOpen)
            .padding(horizontal = 14.dp, vertical = 10.dp)
            .testTag("more_item_${item.name.lowercase()}"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(
            imageVector = item.icon,
            contentDescription = null,
            tint = cs.primary,
            modifier = Modifier.size(22.dp),
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = stringResource(item.labelRes),
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val sub = stringResource(item.subtitleRes)
            if (sub.isNotBlank()) {
                Text(
                    text = sub,
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (item == MoreScreen.NOTICES && unreadNotifications > 0) {
            MoreCountBadge(unreadNotifications, "more_item_notices_badge")
        }
        if (item == MoreScreen.GROUPS && unreadGroupNotices > 0) {
            MoreCountBadge(unreadGroupNotices, "more_item_groups_badge")
        }
        Icon(
            imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
            contentDescription = null,
            tint = cs.onSurfaceVariant,
            modifier = Modifier.size(20.dp),
        )
    }
}

@Composable
private fun MoreSubscreenContent(
    host: ViewerHost,
    screen: MoreScreen,
    navigateBack: () -> Unit,
    openRoute: (MoreScreen, Boolean) -> Unit,
) {
    when (screen) {
        MoreScreen.GRID_SEARCH -> GridSearchScreen(host)

        MoreScreen.OUTFITS -> OutfitsAppearanceScreen(host)

        MoreScreen.INVENTORY -> InventoryScreen(host)

        MoreScreen.ASSET_UPLOAD -> AssetUploadScreen(host)

        MoreScreen.GESTURES -> GesturesScreen(host)

        MoreScreen.AREA_SEARCH -> ResponsiveScreenContainer { AreaSearchPanel(host = host) }

        MoreScreen.GROUPS -> GroupsScreen(host)

        MoreScreen.CONTROLS -> ControlsSettingsScreen(host)

        MoreScreen.PROFILE -> {
            val activeProfileTarget by host.profileTarget.collectAsStateWithLifecycle()
            ProfileScreen(
                host = host,
                targetId = activeProfileTarget?.first,
                targetName = activeProfileTarget?.second,
            )
        }

        MoreScreen.NOTICES -> NoticesScreen(host)

        MoreScreen.PARCEL -> ParcelAdminScreen(host)

        MoreScreen.TRANSACTIONS -> TransactionsScreen(host)

        MoreScreen.PLACES -> {
            LaunchedEffect(Unit) {
                host.openPlacesDrawer(PlacesTab.FAVORITES)
                navigateBack()
            }
        }

        MoreScreen.TELEPORT -> {
            LaunchedEffect(Unit) {
                host.openPlacesDrawer(PlacesTab.LANDMARKS)
                navigateBack()
            }
        }

        MoreScreen.DESTINATIONS -> {
            LaunchedEffect(Unit) {
                host.openPlacesDrawer(PlacesTab.DESTINATIONS)
                navigateBack()
            }
        }

        MoreScreen.SOUND -> SoundScreen(host)

        MoreScreen.BLOCKED -> BlockedListScreen(host)

        MoreScreen.EXPERIENCES -> ExperiencesScreen(host)

        MoreScreen.ASSET_BLACKLIST -> AssetBlacklistScreen(host)

        MoreScreen.CALENDAR -> CalendarScreen(host = host)

        MoreScreen.SETTINGS -> SettingsScreen(
            host = host,
            onOpenControls = { openRoute(MoreScreen.CONTROLS, true) },
            onOpenBugReports = { openRoute(MoreScreen.DIAGNOSTICS, true) },
            onOpenDeveloperSettings = { openRoute(MoreScreen.DEVELOPER_SETTINGS, true) },
            onOpenSoundNotifications = { openRoute(MoreScreen.SOUND, true) },
        )

        MoreScreen.CACHE -> CacheScreen(host)

        MoreScreen.DEVELOPER_SETTINGS -> DeveloperSettingsScreen(
            host = host,
            onOpenBugReports = { openRoute(MoreScreen.DIAGNOSTICS, true) },
            onOpenMcpAgent = { openRoute(MoreScreen.MCP_AGENT, true) },
            onOpenOfflineGrid = { openRoute(MoreScreen.OFFLINE_GRID, true) },
            onOpenGridConsole = { openRoute(MoreScreen.GRID_CONSOLE, true) },
        )

        MoreScreen.MCP_AGENT -> McpControlCenterScreen(host)

        MoreScreen.DIAGNOSTICS -> DiagnosticsScreen(host)

        MoreScreen.HELP_GRID_STATUS -> HelpAndGridStatusScreen(
            host = host,
            onOpenDiagnostics = { openRoute(MoreScreen.DIAGNOSTICS, true) },
        )

        MoreScreen.REPORT_ABUSE -> ReportAbuseMoreRoute(host)

        MoreScreen.OFFLINE_GRID -> OfflineGridScreen(host = host)

        MoreScreen.GRID_CONSOLE -> GridConsoleScreen(host)
    }
}

internal data class MetroMoreTileModel(
    val testTag: String,
    val title: String,
    val subtitle: String,
    val icon: ImageVector,
    val badgeCount: Int = 0,
    val badgeTag: String? = null,
    val onClick: () -> Unit,
)

private fun resolveActiveOutfitName(inventory: InventoryState): String? {
    val cofId = inventory.currentOutfitFolderId() ?: return null
    val cofItems = inventory.items[cofId].orEmpty()
    for (item in cofItems) {
        val folderId = inventory.resolveLinkedFolderId(item) ?: continue
        val name = inventory.folders[folderId]?.name?.trim()
        if (!name.isNullOrEmpty()) return name
    }
    return null
}

@Composable
internal fun buildMetroMoreTileModel(
    screen: MoreScreen,
    unreadNotifications: Int,
    unreadGroupNotices: Int,
    regionName: String?,
    formattedBalance: String,
    inventory: InventoryState = InventoryState(),
    blockedCount: Int = 0,
    cacheBytesUsed: Long = 0L,
    onClick: () -> Unit,
): MetroMoreTileModel {
    val defaultSubtitle = stringResource(screen.subtitleRes)
    val cofId = inventory.currentOutfitFolderId()
    val wornItemCount = cofId?.let { id -> inventory.items[id]?.count { it.assetType != 25 } } ?: 0
    val savedOutfitCount = inventory.personalSystemFolderId(48)?.let { inventory.children(it).size } ?: 0
    val outfitsBadgeCount = if (savedOutfitCount > 0) savedOutfitCount else wornItemCount
    val inventoryItemCount = inventory.totalLoadedItemCount()
    val subtitle =
        when (screen) {
            MoreScreen.PLACES -> regionName?.takeIf { it.isNotBlank() } ?: defaultSubtitle

            MoreScreen.TRANSACTIONS -> formattedBalance

            MoreScreen.OUTFITS -> resolveActiveOutfitName(inventory)
                ?: wornItemCount.takeIf { it > 0 }?.let {
                    pluralStringResource(R.plurals.settings_outfits_hero_worn_count, it, it)
                }
                ?: defaultSubtitle

            MoreScreen.BLOCKED -> blockedCount.takeIf { it > 0 }?.let {
                pluralStringResource(R.plurals.social_radar_blocked_count, it, it)
            } ?: defaultSubtitle

            MoreScreen.CACHE -> cacheBytesUsed.takeIf { it > 0L }?.let {
                AssetCacheManager.formatBytes(it)
            } ?: defaultSubtitle

            MoreScreen.INVENTORY -> inventoryItemCount.takeIf { it > 0 }?.let {
                pluralStringResource(R.plurals.inventory_folder_item_count, it, it)
            } ?: defaultSubtitle

            else -> defaultSubtitle
        }
    val (badgeCount, badgeTag) =
        when (screen) {
            MoreScreen.NOTICES -> unreadNotifications to "more_item_notices_badge"
            MoreScreen.GROUPS -> unreadGroupNotices to "more_item_groups_badge"
            MoreScreen.OUTFITS -> outfitsBadgeCount to if (outfitsBadgeCount > 0) "more_item_outfits_badge" else null
            MoreScreen.BLOCKED -> blockedCount to if (blockedCount > 0) "more_item_blocked_badge" else null
            MoreScreen.INVENTORY -> inventoryItemCount to if (inventoryItemCount > 0) "more_item_inventory_badge" else null
            else -> 0 to null
        }
    return MetroMoreTileModel(
        testTag = "more_item_${screen.name.lowercase()}",
        title = stringResource(screen.shortTitleRes),
        subtitle = subtitle,
        icon = screen.icon,
        badgeCount = badgeCount,
        badgeTag = badgeTag,
        onClick = onClick,
    )
}

@Composable
private fun MetroMoreTileGrid(
    tiles: List<MetroMoreTileModel>,
    columns: Int,
    metroTileColors: List<Pair<Color, Color>>,
    colorOffset: Int,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        tiles.chunked(columns).forEachIndexed { rowIdx, rowItems ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(IntrinsicSize.Max),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                rowItems.forEachIndexed { colIdx, tile ->
                    val tileIndex = colorOffset + rowIdx * columns + colIdx
                    val (liveBg, liveFg) = metroTileColors[tileIndex % metroTileColors.size]
                    MetroMoreLiveTile(
                        tile = tile,
                        backgroundColor = liveBg,
                        contentColor = liveFg,
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight(),
                    )
                }
                repeat(columns - rowItems.size) {
                    Spacer(modifier = Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
private fun MetroMoreLiveTile(
    tile: MetroMoreTileModel,
    backgroundColor: Color,
    contentColor: Color,
    modifier: Modifier = Modifier,
) {
    // Authentic Windows Phone / Metro 0dp solid-accent Live Tile with telemetry and counter badge.
    Column(
        modifier =
        modifier
            .defaultMinSize(minWidth = 48.dp, minHeight = 96.dp)
            .background(backgroundColor, RectangleShape)
            .audioClickable(role = Role.Button, onClick = tile.onClick)
            .padding(12.dp)
            .testTag(tile.testTag),
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.Top,
        ) {
            Icon(
                imageVector = tile.icon,
                contentDescription = null,
                tint = contentColor,
                modifier = Modifier.size(26.dp),
            )
            val badgeTag = tile.badgeTag
            if (tile.badgeCount > 0 && badgeTag != null) {
                val badgeLabel = if (tile.badgeCount > 99) "99+" else tile.badgeCount.toString()
                Surface(
                    shape = RectangleShape,
                    color = contentColor,
                    contentColor = backgroundColor,
                    modifier = Modifier.testTag(badgeTag),
                ) {
                    Text(
                        text = badgeLabel,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                    )
                }
            }
        }
        Spacer(modifier = Modifier.height(10.dp))
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = tile.title.lowercase(),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = contentColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (tile.subtitle.isNotBlank()) {
                Text(
                    text = tile.subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = resolveMetroTileSubtitleColor(
                        contentColor = contentColor,
                        backgroundColor = backgroundColor,
                    ),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun MoreCountBadge(
    count: Int,
    badgeTag: String,
) {
    val cs = MaterialTheme.colorScheme
    val badgeLabel = if (count > 99) "99+" else count.toString()
    Surface(
        shape = LocalLinkpointLook.current.badgeShape,
        color = cs.primaryContainer,
        contentColor = cs.onPrimaryContainer,
        modifier = Modifier.testTag(badgeTag),
    ) {
        Text(
            text = badgeLabel,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
        )
    }
}

@Composable
private fun PendingOutboxMoreRow(
    pendingCount: Int,
    showDivider: Boolean,
    onClick: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    Row(
        modifier =
        Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 56.dp)
            .audioClickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 10.dp)
            .testTag("more_item_offline_outbox"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(
            imageVector = Icons.Filled.Outbox,
            contentDescription = null,
            tint = cs.primary,
            modifier = Modifier.size(22.dp),
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = stringResource(R.string.offline_outbox_more_title),
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = pluralStringResource(
                    R.plurals.offline_outbox_banner_subtitle,
                    pendingCount,
                    pendingCount,
                ),
                style = MaterialTheme.typography.bodySmall,
                color = cs.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        MoreCountBadge(pendingCount, "more_item_offline_outbox_badge")
        Icon(
            imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
            contentDescription = null,
            tint = cs.onSurfaceVariant,
            modifier = Modifier.size(20.dp),
        )
    }
    if (showDivider) {
        ThemedHorizontalDivider(
            modifier = Modifier.padding(start = 48.dp),
            style = ThemedDividerStyle.SUBTLE,
        )
    }
}

@Composable
private fun MoreSectionToggleHeader(
    section: MoreSection,
    expanded: Boolean,
    onToggle: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
            .audioClickable(role = Role.Button, onClick = onToggle)
            .testTag("more_section_toggle_${section.name.lowercase()}"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(modifier = Modifier.weight(1f)) {
            ThemedSectionTitle(stringResource(section.titleRes))
        }
        Icon(
            imageVector = if (expanded) {
                Icons.Filled.KeyboardArrowUp
            } else {
                Icons.Filled.KeyboardArrowDown
            },
            contentDescription = stringResource(
                if (expanded) {
                    R.string.settings_panel_collapse_cd
                } else {
                    R.string.settings_panel_expand_cd
                },
                stringResource(section.titleRes),
            ),
            tint = cs.onSurfaceVariant,
            modifier = Modifier.size(22.dp),
        )
    }
}

@Composable
private fun ReportAbuseMoreRoute(host: ViewerHost) {
    val densityTokens = LocalLinkpointLook.current.densityTokens
    ResponsiveScreenContainer(
        contentModifier = Modifier.testTag("report_abuse_screen_content"),
    ) {
        Column(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
        ) {
            Text(
                text = stringResource(R.string.report_abuse_subtitle),
                style = MaterialTheme.typography.bodyMedium,
            )
            ThemedButton(
                onClick = { host.openAbuseReport() },
                modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("more_open_report_abuse_btn"),
            ) {
                Icon(Icons.Filled.Flag, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.report_abuse_title))
            }
        }
    }
}

@Composable
internal fun DiagnosticsScreen(host: ViewerHost) {
    val subViewSelections by host.subViews.activeSubViews.collectAsState()
    val activeGridProfile = subViewSelections[ScreenSubViewRegistry.SCREEN_DIAGNOSTICS] ?: "agni"
    DiagnosticsAndBugReportsContent(host = host, gridProfileFilter = activeGridProfile)
}

/**
 * Standalone Cache & Storage management screen mapped to canonical route `CACHE`
 * (`ScreenSubViewRegistry.SCREEN_CACHE`), reusing [storageAndCacheSettingsItems].
 */
@Composable
fun CacheScreen(
    host: ViewerHost,
    modifier: Modifier = Modifier,
) {
    val subViewSelections by host.subViews.activeSubViews.collectAsState()
    val activeSubView = subViewSelections[ScreenSubViewRegistry.SCREEN_CACHE] ?: "cache"
    val cacheSectionMode = if (activeSubView == "prefs") {
        CacheSectionMode.PREFS
    } else {
        CacheSectionMode.CACHE
    }
    val listState = rememberLazyListState()
    LaunchedEffect(activeSubView) {
        listState.scrollToItem(0)
    }
    ResponsiveLazyColumn(
        modifier = modifier.fillMaxSize(),
        listModifier = Modifier.testTag("cache_screen"),
        state = listState,
    ) {
        item(key = "cache_subview_marker") {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("cache_subview_$activeSubView"),
            ) {
                if (activeSubView == "prefs") {
                    ThemedSectionTitle(stringResource(R.string.more_cache_subtitle))
                } else {
                    ThemedSectionTitle(stringResource(R.string.more_cache_label))
                }
            }
        }
        storageAndCacheSettingsItems(host = host, mode = cacheSectionMode)
    }
}

@Composable
private fun MoreProfileCard(
    accountLabel: String,
    presenceStatus: PresenceStatus,
    layout: LayoutPack,
    look: ResolvedLook,
    hubChrome: MoreHubChromeConfig,
    glassEnabled: Boolean,
    onClick: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val navChrome = layout.navChrome
    val profileShape = look.cardShape
    val dotColor =
        when (presenceStatus) {
            PresenceStatus.ONLINE -> cs.primary
            PresenceStatus.AWAY -> cs.tertiary
            PresenceStatus.BUSY -> cs.error
        }
    val residentTitle =
        if (navChrome == NavChrome.PIP_BOY) {
            "[ ${accountLabel.uppercase()} ]"
        } else {
            accountLabel
        }
    val profileDecor =
        when (look.previewCardChrome) {
            PreviewCardChrome.LIQUID_GLASS -> {
                if (glassEnabled) {
                    Modifier.themedLiquidGlass(
                        cornerRadius = layout.cornerLarge,
                        alpha = 0.80f,
                        refractionStrength = 0.9f,
                    )
                } else {
                    Modifier
                }
            }

            PreviewCardChrome.BEVEL_3D -> {
                Modifier.bevel3DFrame(
                    raised = true,
                    thickness = 2.dp,
                )
            }

            PreviewCardChrome.FRUTIGER_AERO_GLOSS -> {
                if (hubChrome.useAeroProfileGloss) {
                    Modifier.frutigerAeroGloss(
                        cornerRadius = hubChrome.profileGlossCornerRadius,
                        tint = cs.surfaceContainerHigh,
                    )
                } else {
                    Modifier
                }
            }

            PreviewCardChrome.ART_DECO_STEPPED -> {
                Modifier.artDecoSteppedFrame(
                    metallic = LocalLinkpoint.current.metallic,
                    fallbackAccent = cs.primary,
                )
            }

            PreviewCardChrome.SKEUOMORPH_TACTILE -> {
                Modifier
                    .shadow(
                        elevation = look.cardElevation,
                        shape = profileShape,
                        clip = false,
                    )
                    .skeuomorphRoundedBevel(
                        cornerRadius = layout.cornerMedium,
                        raised = true,
                        thickness = 1.5.dp,
                    )
            }

            PreviewCardChrome.MAC_AQUA_PINSTRIPE,
            PreviewCardChrome.PSP_XMB_FROSTED,
            PreviewCardChrome.SWISS_HAIRLINE,
            PreviewCardChrome.BRUTALIST_FRAME,
            PreviewCardChrome.CYBERPUNK_CHAMFER,
            PreviewCardChrome.STARGATE_COMMAND,
            PreviewCardChrome.LCARS_CAP,
            PreviewCardChrome.CRT_TERMINAL,
            PreviewCardChrome.METRO_FLAT,
            PreviewCardChrome.STANDARD,
            -> {
                if (look.surfaceTreatment == SurfaceTreatment.FROSTED && glassEnabled) {
                    Modifier.themedLiquidGlass(
                        cornerRadius = 26.dp,
                        alpha = 0.80f,
                        refractionStrength = 0.9f,
                    )
                } else {
                    Modifier
                }
            }
        }
    val profileElevation =
        when (look.previewCardChrome) {
            PreviewCardChrome.SKEUOMORPH_TACTILE,
            PreviewCardChrome.STARGATE_COMMAND,
            -> look.cardElevation

            else -> 0.dp
        }
    val avatarBorder =
        when (look.previewCardChrome) {
            PreviewCardChrome.BRUTALIST_FRAME,
            PreviewCardChrome.SWISS_HAIRLINE,
            PreviewCardChrome.ART_DECO_STEPPED,
            PreviewCardChrome.CYBERPUNK_CHAMFER,
            PreviewCardChrome.STARGATE_COMMAND,
            PreviewCardChrome.CRT_TERMINAL,
            -> BorderStroke(look.controlBorderWidth, look.controlBorder)

            PreviewCardChrome.LCARS_CAP -> BorderStroke(1.5.dp, look.cardAccentBarColor)

            PreviewCardChrome.SKEUOMORPH_TACTILE,
            PreviewCardChrome.MAC_AQUA_PINSTRIPE,
            PreviewCardChrome.PSP_XMB_FROSTED,
            -> BorderStroke(1.dp, cs.outlineVariant)

            PreviewCardChrome.LIQUID_GLASS,
            PreviewCardChrome.BEVEL_3D,
            PreviewCardChrome.FRUTIGER_AERO_GLOSS,
            PreviewCardChrome.METRO_FLAT,
            PreviewCardChrome.STANDARD,
            -> null
        }
    val profileCardBorder = if (look.previewCardChrome == PreviewCardChrome.PSP_XMB_FROSTED) {
        look.borderStroke(cs.outlineVariant.copy(alpha = 0.55f), width = 1.dp)
    } else {
        hubChrome.profileAndTileBorder
    }
    val clipBackdropInsideSurface = previewCardAppliesBackdropInsideSurfaceClip(look.previewCardChrome)
    Surface(
        shape = profileShape,
        color = hubChrome.profileSurfaceColor,
        border = profileCardBorder,
        tonalElevation = profileElevation,
        shadowElevation = profileElevation,
        modifier =
        Modifier
            .fillMaxWidth()
            .then(profileDecor)
            .clip(profileShape)
            .audioClickable(role = Role.Button, onClick = onClick)
            .testTag("more_item_my_profile"),
    ) {
        Box(modifier = Modifier.fillMaxWidth()) {
            if (clipBackdropInsideSurface && look.previewCardChrome == PreviewCardChrome.PSP_XMB_FROSTED) {
                XmbSilkWaveBackdrop(modifier = Modifier.matchParentSize())
            }
            Row(
                modifier =
                Modifier
                    .fillMaxWidth()
                    .moreSurfaceInnerBackdrop(
                        clipBackdropInsideSurface && look.previewCardChrome == PreviewCardChrome.MAC_AQUA_PINSTRIPE,
                    )
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Box(
                    modifier =
                    Modifier
                        .size(44.dp)
                        .clip(look.avatarClipShape)
                        .then(
                            if (avatarBorder != null) {
                                Modifier.border(avatarBorder, look.avatarClipShape)
                            } else {
                                Modifier
                            },
                        )
                        .background(cs.primaryContainer),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Filled.AccountCircle,
                        contentDescription = null,
                        tint = cs.onPrimaryContainer,
                        modifier = Modifier.size(28.dp),
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            text = residentTitle,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = if (navChrome == NavChrome.PIP_BOY) cs.primary else cs.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Box(
                            modifier =
                            Modifier
                                .size(8.dp)
                                .clip(CircleShape)
                                .background(dotColor),
                        )
                        Text(
                            text = presenceStatus.localizedLabel().let { if (layout.uppercaseHeaders) it.uppercase() else it },
                            style = MaterialTheme.typography.labelSmall,
                            color = cs.onSurfaceVariant,
                        )
                    }
                    Text(
                        text = stringResource(R.string.shell_more_my_profile_bio_picks_classifieds),
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                    contentDescription = null,
                    tint =
                    if (navChrome == NavChrome.PIP_BOY ||
                        navChrome == NavChrome.STARGATE_COMMAND
                    ) {
                        cs.primary
                    } else {
                        cs.onSurfaceVariant
                    },
                )
            }
        }
    }
}

internal data class MoreHubChromeConfig(
    val profileSurfaceColor: Color,
    val tileSurfaceColor: Color,
    val profileAndTileBorder: BorderStroke?,
    val sectionCardBorder: BorderStroke?,
    val useAeroProfileGloss: Boolean,
    val useAeroTileGloss: Boolean,
    val profileGlossCornerRadius: Dp,
    val tileGlossCornerRadius: Dp,
)

internal fun resolveMoreHubChromeConfig(
    layout: LayoutPack,
    look: ResolvedLook,
    glassEnabled: Boolean,
): MoreHubChromeConfig {
    val navChrome = layout.navChrome
    val isFrosted = look.surfaceTreatment == SurfaceTreatment.FROSTED && glassEnabled
    val aeroGlossActive = navChrome == NavChrome.FRUTIGER_AERO && glassEnabled
    val sectionCardBorder =
        if (
            isFrosted ||
            look.previewCardChrome == PreviewCardChrome.BEVEL_3D
        ) {
            null
        } else {
            look.cardBorder
        }
    return MoreHubChromeConfig(
        profileSurfaceColor = when {
            isFrosted || aeroGlossActive || look.previewCardChrome == PreviewCardChrome.PSP_XMB_FROSTED -> Color.Transparent
            look.surfaceTreatment == SurfaceTreatment.FROSTED -> look.cardSurface.copy(alpha = 1f)
            else -> look.cardSurface
        },
        tileSurfaceColor = when {
            isFrosted || aeroGlossActive -> Color.Transparent
            look.surfaceTreatment == SurfaceTreatment.FROSTED -> look.tileSurface.copy(alpha = 1f)
            else -> look.tileSurface
        },
        profileAndTileBorder = if (aeroGlossActive) null else sectionCardBorder,
        sectionCardBorder = sectionCardBorder,
        useAeroProfileGloss = look.previewCardChrome == PreviewCardChrome.FRUTIGER_AERO_GLOSS && glassEnabled,
        useAeroTileGloss = aeroGlossActive,
        profileGlossCornerRadius = layout.cornerMedium,
        tileGlossCornerRadius = layout.cornerMedium,
    )
}

internal fun resolveMoreQuickTileIconBadgeShape(
    navChrome: NavChrome,
    shapes: Shapes,
): Shape = when (navChrome) {
    NavChrome.LIQUID_GLASS, NavChrome.M3_EXPRESSIVE, NavChrome.FRUTIGER_AERO -> shapes.medium
    NavChrome.WINAMP_CLASSIC, NavChrome.WIN95_CLASSIC -> RectangleShape
    else -> shapes.small
}
