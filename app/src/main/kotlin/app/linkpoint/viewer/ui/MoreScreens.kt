package app.linkpoint.viewer.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.HelpOutline
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.Event
import androidx.compose.material.icons.filled.Gamepad
import androidx.compose.material.icons.filled.Landscape
import androidx.compose.material.icons.filled.Outbox
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.RecordVoiceOver
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.SmartToy
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.cache.AssetCacheManager
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.tools.PresenceStatus
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.localizedLabel
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.ContainerTone
import app.linkpoint.viewer.theme.LayoutPack
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalFrostedBackdropHost
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.PreviewCardChrome
import app.linkpoint.viewer.theme.ResolvedDensityTokens
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.SurfaceTreatment
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.theme.opaqueContainerColors
import app.linkpoint.viewer.theme.resolveFrostedPrimaryInk
import app.linkpoint.viewer.theme.resolveFrostedSecondaryInk
import app.linkpoint.viewer.ui.components.PanelContentWidthPolicy
import app.linkpoint.viewer.ui.components.PredictiveBackContentHost
import app.linkpoint.viewer.ui.components.ResponsiveLazyColumn
import app.linkpoint.viewer.ui.components.ResponsiveScreenContainer
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.artDecoSteppedFrame
import app.linkpoint.viewer.ui.components.audioClickable
import app.linkpoint.viewer.ui.components.cyberpunkTacticalColors
import app.linkpoint.viewer.ui.components.cyberpunkTacticalFrame
import app.linkpoint.viewer.ui.components.cyberpunkTacticalFrameForSurface
import app.linkpoint.viewer.ui.components.drawTopHairlineRule
import app.linkpoint.viewer.ui.components.effectiveResponsiveMaxWidth
import app.linkpoint.viewer.ui.components.frutigerAeroGloss
import app.linkpoint.viewer.ui.components.macAquaPinstripe
import app.linkpoint.viewer.ui.components.resolveThemedCardRuleStyle
import app.linkpoint.viewer.ui.components.retroBevelChrome
import app.linkpoint.viewer.ui.components.roundedTactileBevel
import app.linkpoint.viewer.ui.components.stargateTacticalColors
import app.linkpoint.viewer.ui.components.stargateTacticalFrame
import app.linkpoint.viewer.ui.components.themedBorder
import app.linkpoint.viewer.ui.components.themedLiquidGlass

internal enum class MoreSection(
    @param:StringRes val titleRes: Int,
) {
    WORLD_AND_ASSETS(R.string.more_section_world_and_assets),
    SOCIAL_AND_GRID(R.string.more_section_social_and_grid),
    SYSTEM_AND_ACCOUNT(R.string.more_section_system_and_account),
}

/**
 * All three canonical More hub categories start expanded by default so every
 * destination is scannable on open; every section header remains toggleable.
 */
internal fun defaultMoreSectionExpanded(section: MoreSection): Boolean = true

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
): Int = moreHubTileColumnsForWidth(availableWidth = availableWidth, fontScale = fontScale)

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

private val MORE_HUB_TILE_ICON_BOX_SIZE: Dp = 36.dp
private val MORE_HUB_TILE_MIN_TEXT_WIDTH: Dp = 80.dp

/**
 * Computes the adaptive tile grid column count for the More hub tile grids across all layout packs
 * from the available container width, active [fontScale], and optional [densityTokens]:
 * - `< SHELL_ULTRA_COMPACT_WIDTH_BREAKPOINT` (`360.dp`) or `fontScale >= 1.5f` -> 1 column
 * - `360.dp..599.dp` -> 2 columns (phone)
 * - `600.dp..839.dp` -> 3 columns (medium / foldable)
 * - `>= 840.dp` -> 4 columns (expanded tablet / desktop)
 *
 * When [densityTokens] is provided, steps down the column count whenever the remaining per-tile
 * text width (after outer screen padding, section card padding, column gaps, tile card padding,
 * the `36.dp` icon box, and compact icon-to-text spacing) falls below
 * [MORE_HUB_TILE_MIN_TEXT_WIDTH].
 */
internal fun moreHubTileColumnsForWidth(
    availableWidth: Dp,
    fontScale: Float = 1f,
    densityTokens: ResolvedDensityTokens? = null,
): Int {
    var columns = when {
        availableWidth < SHELL_ULTRA_COMPACT_WIDTH_BREAKPOINT || fontScale >= 1.5f -> 1
        availableWidth >= 840.dp -> 4
        availableWidth >= 600.dp -> 3
        else -> 2
    }
    if (densityTokens != null && columns > 1) {
        val gridContentWidth =
            availableWidth - (densityTokens.screenPadding * 2) - (densityTokens.cardPadding * 2)
        val tileFixedChromeWidth =
            (densityTokens.cardPadding * 2) + MORE_HUB_TILE_ICON_BOX_SIZE + densityTokens.compactSpacing
        while (columns > 1) {
            val tileWidth = (gridContentWidth - densityTokens.listSpacing * (columns - 1)) / columns
            val textWidth = tileWidth - tileFixedChromeWidth
            if (textWidth >= MORE_HUB_TILE_MIN_TEXT_WIDTH) {
                break
            }
            columns -= 1
        }
    }
    return columns
}

private val MORE_HUB_MAX_WIDTH: Dp = 1120.dp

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
    val icon: ImageVector = LinkpointIcons.Nav.Settings,
    val section: MoreSection? = null,
) {
    INVENTORY(
        labelRes = R.string.more_inventory_label,
        shortTitleRes = R.string.more_inventory_label,
        subtitleRes = R.string.more_inventory_subtitle,
        icon = LinkpointIcons.Inventory.Object,
        section = null,
    ),
    OUTFITS(
        labelRes = R.string.more_outfits_label,
        shortTitleRes = R.string.more_outfits_short,
        subtitleRes = R.string.more_outfits_subtitle,
        icon = LinkpointIcons.Avatar.Outfit,
        section = MoreSection.WORLD_AND_ASSETS,
    ),
    TELEPORT(
        labelRes = R.string.more_teleport_label,
        subtitleRes = R.string.more_teleport_subtitle,
        icon = LinkpointIcons.World.Compass,
        section = MoreSection.WORLD_AND_ASSETS,
    ),
    AREA_SEARCH(
        labelRes = R.string.more_area_search_label,
        subtitleRes = R.string.more_area_search_subtitle,
        icon = LinkpointIcons.Nav.Radar,
        section = MoreSection.WORLD_AND_ASSETS,
    ),
    PARCEL(
        labelRes = R.string.more_parcel_label,
        subtitleRes = R.string.more_parcel_subtitle,
        icon = Icons.Filled.Landscape,
        section = MoreSection.WORLD_AND_ASSETS,
    ),
    MY_LAND(
        labelRes = R.string.more_my_land_label,
        subtitleRes = R.string.more_my_land_subtitle,
        icon = LinkpointIcons.Nav.WorldMap,
        section = MoreSection.WORLD_AND_ASSETS,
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
    DESTINATIONS(
        labelRes = R.string.more_destinations_label,
        subtitleRes = R.string.more_destinations_subtitle,
        icon = Icons.Filled.Public,
        section = MoreSection.WORLD_AND_ASSETS,
    ),
    SOUND(
        labelRes = R.string.more_sound_label,
        subtitleRes = R.string.more_sound_subtitle,
        icon = LinkpointIcons.Media.VolumeOn,
        section = MoreSection.WORLD_AND_ASSETS,
    ),
    PERFORMANCE_DECK(
        labelRes = R.string.more_performance_deck_label,
        subtitleRes = R.string.more_performance_deck_subtitle,
        icon = LinkpointIcons.Media.AudioStream,
        section = MoreSection.WORLD_AND_ASSETS,
    ),
    ASSET_BLACKLIST(
        labelRes = R.string.more_asset_blacklist_label,
        subtitleRes = R.string.more_asset_blacklist_subtitle,
        icon = LinkpointIcons.Action.VisibilityOff,
        section = MoreSection.WORLD_AND_ASSETS,
    ),
    AVATAR_RENDER_SETTINGS(
        labelRes = R.string.more_avatar_render_settings_label,
        subtitleRes = R.string.more_avatar_render_settings_subtitle,
        icon = LinkpointIcons.Avatar.AccountCircle,
        section = MoreSection.WORLD_AND_ASSETS,
    ),
    PROFILE(
        labelRes = R.string.more_profile_label,
        subtitleRes = R.string.more_profile_subtitle,
        icon = LinkpointIcons.Avatar.AccountCircle,
        section = MoreSection.SOCIAL_AND_GRID,
    ),
    GROUPS(
        labelRes = R.string.more_groups_label,
        subtitleRes = R.string.more_groups_subtitle,
        icon = LinkpointIcons.Avatar.NearbyGroup,
        section = MoreSection.SOCIAL_AND_GRID,
    ),
    NOTICES(
        labelRes = R.string.more_notices_label,
        subtitleRes = R.string.more_notices_subtitle,
        icon = LinkpointIcons.Comms.Notifications,
        section = MoreSection.SOCIAL_AND_GRID,
    ),
    TRANSACTIONS(
        labelRes = R.string.more_transactions_label,
        subtitleRes = R.string.more_transactions_subtitle,
        icon = LinkpointIcons.System.Wallet,
        section = MoreSection.SOCIAL_AND_GRID,
    ),
    BLOCKED(
        labelRes = R.string.more_blocked_label,
        subtitleRes = R.string.more_blocked_subtitle,
        icon = LinkpointIcons.Action.BlockBan,
        section = MoreSection.SOCIAL_AND_GRID,
    ),
    GRID_SEARCH(
        labelRes = R.string.more_grid_search_label,
        shortTitleRes = R.string.more_grid_search_short,
        subtitleRes = R.string.more_grid_search_subtitle,
        icon = LinkpointIcons.Action.Search,
        section = MoreSection.SOCIAL_AND_GRID,
    ),
    EXPERIENCES(
        labelRes = R.string.more_experiences_label,
        subtitleRes = R.string.more_experiences_subtitle,
        icon = Icons.Filled.Security,
        section = MoreSection.SOCIAL_AND_GRID,
    ),
    CALENDAR(
        labelRes = R.string.more_calendar_label,
        subtitleRes = R.string.more_calendar_subtitle,
        icon = Icons.Filled.Event,
        section = MoreSection.SOCIAL_AND_GRID,
    ),
    REPORT_ABUSE(
        labelRes = R.string.more_report_abuse_label,
        subtitleRes = R.string.more_report_abuse_subtitle,
        icon = LinkpointIcons.Status.ReportAbuse,
        section = MoreSection.SOCIAL_AND_GRID,
    ),
    SETTINGS(
        labelRes = R.string.more_settings_label,
        shortTitleRes = R.string.shell_login_settings,
        subtitleRes = R.string.more_settings_subtitle,
        icon = LinkpointIcons.Nav.Settings,
        section = MoreSection.SYSTEM_AND_ACCOUNT,
    ),
    CACHE(
        labelRes = R.string.more_cache_label,
        subtitleRes = R.string.more_cache_subtitle,
        icon = LinkpointIcons.System.StorageCache,
        section = MoreSection.SYSTEM_AND_ACCOUNT,
    ),
    DIAGNOSTICS(
        labelRes = R.string.more_diagnostics_label,
        subtitleRes = R.string.more_diagnostics_subtitle,
        icon = Icons.Filled.BugReport,
        section = MoreSection.SYSTEM_AND_ACCOUNT,
    ),
    OFFLINE_GRID(
        labelRes = R.string.more_offline_grid_label,
        subtitleRes = R.string.more_offline_grid_subtitle,
        icon = LinkpointIcons.System.Database,
        section = MoreSection.SYSTEM_AND_ACCOUNT,
    ),
    GRID_CONSOLE(
        labelRes = R.string.more_grid_console_label,
        subtitleRes = R.string.more_grid_console_subtitle,
        icon = LinkpointIcons.System.DebugConsole,
        section = MoreSection.SYSTEM_AND_ACCOUNT,
    ),
    MCP_AGENT(
        labelRes = R.string.more_mcp_agent_label,
        subtitleRes = R.string.more_mcp_agent_subtitle,
        icon = Icons.Filled.SmartToy,
        section = MoreSection.SYSTEM_AND_ACCOUNT,
    ),
    HELP_GRID_STATUS(
        labelRes = R.string.more_help_grid_status_label,
        subtitleRes = R.string.more_help_grid_status_subtitle,
        icon = Icons.AutoMirrored.Filled.HelpOutline,
        section = MoreSection.SYSTEM_AND_ACCOUNT,
    ),
    DEVELOPER_SETTINGS(
        labelRes = R.string.more_developer_settings_label,
        icon = LinkpointIcons.Action.BuildTools,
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
    val openSettingsRequested by host.openSettingsRequested.collectAsStateWithLifecycle()
    LaunchedEffect(openSettingsRequested) {
        if (openSettingsRequested) {
            backStack = MoreRouteStack.encode(listOf(MoreScreen.SETTINGS))
            host.openSettingsRequested.value = false
        }
    }
    val mcpMoreReq by host.pendingMoreNavigation.collectAsStateWithLifecycle()
    LaunchedEffect(mcpMoreReq) {
        val req = mcpMoreReq ?: return@LaunchedEffect
        val targetName = req.second
        if (targetName == null) {
            backStack = emptyList()
        } else if (targetName.equals("PLACES", ignoreCase = true)) {
            backStack = emptyList()
            host.openPlacesDrawer(PlacesTab.FAVORITES)
        } else {
            MoreScreen.entries.firstOrNull { it.name.equals(targetName, ignoreCase = true) }?.let { target ->
                when (target) {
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
    val shellHeaderHost = LocalMoreSubscreenHeaderHost.current
    val hostSubscreenHeaderInShell = shellHeaderHost != null
    val currentNavigateBack by rememberUpdatedState(navigateBack)
    val activeHeaderTitle = s?.let { stringResource(it.labelRes) }
    val activeReturnLabel = if (s != null && returnDestination != null && routeStack.size == 1) {
        stringResource(R.string.shell_more_return_to_tab, stringResource(returnDestination.labelRes))
    } else {
        null
    }
    DisposableEffect(s, activeHeaderTitle, activeReturnLabel, shellHeaderHost) {
        if (shellHeaderHost != null && s != null && activeHeaderTitle != null) {
            shellHeaderHost(
                ShellSubscreenHeader(
                    title = activeHeaderTitle,
                    onBack = { currentNavigateBack() },
                    returnToTabLabel = activeReturnLabel,
                    onReturnToTab = if (activeReturnLabel != null) {
                        { currentNavigateBack() }
                    } else {
                        null
                    },
                ),
            )
        } else {
            shellHeaderHost?.invoke(null)
        }
        onDispose {
            shellHeaderHost?.invoke(null)
        }
    }
    if (s == null) {
        val cs = MaterialTheme.colorScheme
        val layout = LocalLinkpointLayout.current
        val look = LocalLinkpointLook.current
        val densityTokens = look.densityTokens
        val glassEnabled = LocalGlassEffectsEnabled.current
        val navChrome = layout.navChrome
        val isMetro = navChrome == NavChrome.TOP_PIVOT
        val presence by host.session.presenceConfig.collectAsStateWithLifecycle()
        val unreadNotifications by host.session.unreadNotificationCount.collectAsStateWithLifecycle()
        val unreadGroupNotices by host.session.unreadNoticeCount.collectAsStateWithLifecycle()
        val pendingOutbox by host.pendingOutboxItems.collectAsStateWithLifecycle()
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
        val openItem: (MoreScreen) -> Unit = { target ->
            when (target) {
                MoreScreen.REPORT_ABUSE -> host.openAbuseReport()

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
        val sectionSurfaceColor = hubChrome.sectionSurfaceColor
        val cardBorder = hubChrome.sectionCardBorder
        val profileAndTileBorder = hubChrome.profileAndTileBorder
        val listMaxWidth = MORE_HUB_MAX_WIDTH
        val effectiveListMaxWidth = effectiveResponsiveMaxWidth(
            maxWidth = listMaxWidth,
            lookMeasure = look.measure,
            respectLookMeasure = false,
        )
        val metroTileColors = metroMoreTileColorPairs(cs)
        val fontScale = currentEffectiveFontScale()
        val cacheBytesUsed =
            cacheOverview.enforcedGlobalBytesUsed.coerceAtLeast(cacheOverview.totalBytesUsed)

        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            val availableWidth =
                if (effectiveListMaxWidth != Dp.Unspecified) {
                    minOf(maxWidth, effectiveListMaxWidth)
                } else {
                    maxWidth
                }
            val metroColumns = metroMoreTileColumnsForWidth(availableWidth, fontScale = fontScale)
            val tileColumns = moreHubTileColumnsForWidth(
                availableWidth = availableWidth,
                fontScale = fontScale,
                densityTokens = densityTokens,
            )

            ResponsiveLazyColumn(
                modifier = Modifier.fillMaxSize(),
                listModifier = Modifier.testTag("more_menu_list"),
                maxWidth = listMaxWidth,
                respectLookMeasure = false,
                verticalArrangement = Arrangement.spacedBy(densityTokens.sectionSpacing),
                applyShellOverlayBottomPadding = true,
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

                MoreSection.entries.forEachIndexed { sectionIndex, section ->
                    val sectionItems = MoreScreen.entries.filter { it.section == section }
                    val hasPendingOutbox = section == MoreSection.SYSTEM_AND_ACCOUNT && pendingOutbox.isNotEmpty()
                    val visibleItemCount = sectionItems.size + if (hasPendingOutbox) 1 else 0
                    val sectionExpanded = section !in collapsedSections
                    item(key = "section_${section.name}") {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
                        ) {
                            MoreSectionToggleHeader(
                                section = section,
                                itemCount = visibleItemCount,
                                expanded = sectionExpanded,
                                onToggle = {
                                    collapsedSectionNames =
                                        toggleMoreSectionCollapsed(collapsedSections, section)
                                            .map { it.name }
                                },
                            )
                            if (isMetro) {
                                val metroSectionTiles = buildList {
                                    if (hasPendingOutbox) {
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
                                val sectionTiles = buildList {
                                    if (hasPendingOutbox) {
                                        add(
                                            MoreHubTileModel(
                                                testTag = "more_item_offline_outbox",
                                                title = SettingsThemeStyle.formatTitle(
                                                    stringResource(R.string.offline_outbox_more_title),
                                                    layout,
                                                ),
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
                                            val (badgeCount, badgeTag) = when (m) {
                                                MoreScreen.NOTICES -> unreadNotifications to "more_item_notices_badge"
                                                MoreScreen.GROUPS -> unreadGroupNotices to "more_item_groups_badge"
                                                else -> 0 to null
                                            }
                                            add(
                                                MoreHubTileModel(
                                                    testTag = "more_item_${m.name.lowercase()}",
                                                    title = SettingsThemeStyle.formatTitle(
                                                        stringResource(m.shortTitleRes),
                                                        layout,
                                                    ),
                                                    subtitle = stringResource(m.subtitleRes),
                                                    icon = m.icon,
                                                    badgeCount = badgeCount,
                                                    badgeTag = badgeTag,
                                                    onClick = { openItem(m) },
                                                ),
                                            )
                                        }
                                    }
                                }
                                if (sectionTiles.isNotEmpty()) {
                                    val sectionElevation =
                                        if (navChrome == NavChrome.SKEUOMORPH || navChrome == NavChrome.MAC_AQUA) {
                                            look.cardElevation
                                        } else {
                                            0.dp
                                        }
                                    val sectionDecor =
                                        when {
                                            isFrosted -> {
                                                Modifier.themedLiquidGlass(
                                                    cornerRadius = layout.cornerMedium,
                                                    alpha = MORE_SECTION_FROSTED_ALPHA,
                                                    refractionStrength = MORE_SECTION_FROSTED_REFRACTION,
                                                )
                                            }

                                            navChrome == NavChrome.SKEUOMORPH -> {
                                                Modifier.roundedTactileBevel(
                                                    cornerRadius = layout.cornerMedium,
                                                    raised = true,
                                                    drawRim = false,
                                                )
                                            }

                                            cardBorder == null && hubChrome.topRuleWidth > 0.dp -> {
                                                Modifier.drawTopHairlineRule(
                                                    width = hubChrome.topRuleWidth,
                                                    color = hubChrome.topRuleColor,
                                                )
                                            }

                                            else -> Modifier
                                        }
                                    ThemedSurface(
                                        role = ThemedSurfaceRole.CARD,
                                        shape = sectionShape,
                                        containerColor = sectionSurfaceColor,
                                        contentColor = if (isFrosted) look.liquidGlassForeground else null,
                                        border = cardBorder,
                                        useDefaultBorder = false,
                                        tonalElevation = sectionElevation,
                                        shadowElevation = sectionElevation,
                                        applySurfaceTreatment = !isFrosted && navChrome != NavChrome.SKEUOMORPH,
                                        contentPadding = densityTokens.cardContentPadding,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .then(sectionDecor)
                                            .testTag("more_section_card_${section.name.lowercase()}"),
                                    ) {
                                        val sectionGridContent: @Composable () -> Unit = {
                                            MoreHubTileGrid(
                                                tiles = sectionTiles,
                                                columns = tileColumns,
                                                layout = layout,
                                                look = look,
                                                hubChrome = hubChrome,
                                                tileShape = tileShape,
                                                tileSurfaceColor = tileSurfaceColor,
                                                profileAndTileBorder = profileAndTileBorder,
                                                isFrosted = isFrosted,
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .testTag("more_section_grid_${section.name.lowercase()}"),
                                            )
                                        }
                                        if (isFrosted) {
                                            CompositionLocalProvider(
                                                LocalFrostedBackdropHost provides true,
                                                LocalContentColor provides look.liquidGlassForeground,
                                            ) {
                                                sectionGridContent()
                                            }
                                        } else {
                                            sectionGridContent()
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
            if (!hostSubscreenHeaderInShell) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    ThemedIconButton(
                        onClick = navigateBack,
                        modifier =
                        Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .testTag("more_back_button"),
                    ) { Icon(LinkpointIcons.Nav.Back, stringResource(R.string.shell_more_back_cd)) }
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
                                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                .testTag("more_return_tab_chip"),
                        )
                    }
                }
                ThemedHorizontalDivider()
            }
            MoreSubscreenContent(
                host = host,
                screen = s,
                navigateBack = navigateBack,
                openRoute = { target, pushCurrent -> openRoute(target, pushCurrent) },
            )
        }
    }
}

private data class MoreHubTileModel(
    val testTag: String,
    val title: String,
    val subtitle: String,
    val icon: ImageVector,
    val badgeCount: Int = 0,
    val badgeTag: String? = null,
    val onClick: () -> Unit,
)

@Composable
private fun MoreHubTileGrid(
    tiles: List<MoreHubTileModel>,
    columns: Int,
    layout: LayoutPack,
    look: ResolvedLook,
    hubChrome: MoreHubChromeConfig,
    tileShape: Shape,
    tileSurfaceColor: Color,
    profileAndTileBorder: BorderStroke?,
    isFrosted: Boolean,
    modifier: Modifier = Modifier,
) {
    val densityTokens = look.densityTokens
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
    ) {
        tiles.chunked(columns).forEach { rowItems ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
            ) {
                rowItems.forEach { tile ->
                    MoreHubTile(
                        tile = tile,
                        layout = layout,
                        look = look,
                        hubChrome = hubChrome,
                        tileShape = tileShape,
                        tileSurfaceColor = tileSurfaceColor,
                        profileAndTileBorder = profileAndTileBorder,
                        isFrosted = isFrosted,
                        modifier = Modifier.weight(1f),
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
private fun MoreHubTile(
    tile: MoreHubTileModel,
    layout: LayoutPack,
    look: ResolvedLook,
    hubChrome: MoreHubChromeConfig,
    tileShape: Shape,
    tileSurfaceColor: Color,
    profileAndTileBorder: BorderStroke?,
    isFrosted: Boolean,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val navChrome = layout.navChrome
    val preferredSubtitleColor = resolveFrostedSecondaryInk(isFrosted, look, cs.onSurfaceVariant)
    val subtitleColor = remember(
        isFrosted,
        tileSurfaceColor,
        cs.surfaceContainerHigh,
        preferredSubtitleColor,
        lp.specularHighlight,
        lp.isLight,
    ) {
        resolveMoreHubTileSubtitleColor(
            isFrosted = isFrosted,
            tileSurfaceColor = tileSurfaceColor,
            sectionBaseColor = cs.surfaceContainerHigh,
            preferredSubtitleColor = preferredSubtitleColor,
            specularHighlight = lp.specularHighlight,
            isLight = lp.isLight,
        )
    }
    val tileElevation =
        if (navChrome == NavChrome.SKEUOMORPH || navChrome == NavChrome.MAC_AQUA) {
            look.cardElevation
        } else {
            0.dp
        }
    val tileDecor =
        when {
            isFrosted -> {
                Modifier
            }

            navChrome == NavChrome.WINAMP_CLASSIC ||
                navChrome == NavChrome.WIN95_CLASSIC -> {
                Modifier.retroBevelChrome(look = look)
            }

            navChrome == NavChrome.SKEUOMORPH -> {
                Modifier.roundedTactileBevel(
                    cornerRadius = layout.cornerMedium,
                    raised = true,
                    drawRim = false,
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

            navChrome == NavChrome.STARGATE_COMMAND -> {
                val tactical = stargateTacticalColors(
                    colorScheme = cs,
                    accentColor = cs.primary,
                    surfaceBackground = tileSurfaceColor,
                )
                Modifier.stargateTacticalFrame(
                    borderColor = tactical.border,
                    chevronColor = tactical.chevronActive,
                    chamferSize = 5.dp,
                )
            }

            navChrome == NavChrome.CYBERPUNK -> {
                Modifier.cyberpunkTacticalFrameForSurface(
                    accentColor = cs.primary,
                    containerColor = tileSurfaceColor,
                    colorScheme = cs,
                    cutSize = 5.dp,
                    highContrast = LocalLinkpointLook.current.highContrast,
                )
            }

            profileAndTileBorder == null && hubChrome.topRuleWidth > 0.dp -> {
                Modifier.drawTopHairlineRule(
                    width = hubChrome.topRuleWidth,
                    color = hubChrome.topRuleColor,
                )
            }

            else -> {
                Modifier
            }
        }
    val densityTokens = look.densityTokens
    val hasCustomTileDecor = isFrosted ||
        navChrome == NavChrome.WINAMP_CLASSIC ||
        navChrome == NavChrome.WIN95_CLASSIC ||
        navChrome == NavChrome.SKEUOMORPH ||
        (navChrome == NavChrome.FRUTIGER_AERO && hubChrome.useAeroTileGloss) ||
        navChrome == NavChrome.STARGATE_COMMAND ||
        navChrome == NavChrome.CYBERPUNK
    ThemedSurface(
        role = ThemedSurfaceRole.CARD,
        shape = tileShape,
        containerColor = tileSurfaceColor,
        contentColor = if (isFrosted) look.liquidGlassForeground else null,
        border = profileAndTileBorder,
        useDefaultBorder = false,
        tonalElevation = tileElevation,
        shadowElevation = tileElevation,
        applySurfaceTreatment = !hasCustomTileDecor,
        modifier =
        modifier
            .defaultMinSize(minHeight = 64.dp)
            .then(tileDecor)
            .clip(tileShape)
            .audioClickable(role = Role.Button, onClick = tile.onClick)
            .testTag(tile.testTag),
    ) {
        Row(
            modifier =
            Modifier
                .fillMaxWidth()
                .moreSurfaceInnerBackdrop(moreTileAppliesBackdropInsideSurfaceClip(navChrome))
                .padding(densityTokens.cardPadding),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(densityTokens.compactSpacing),
        ) {
            Box(
                modifier = Modifier
                    .size(MORE_HUB_TILE_ICON_BOX_SIZE)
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
                    if (navChrome == NavChrome.PIP_BOY) {
                        cs.primary
                    } else {
                        cs.opaqueContainerColors(ContainerTone.PRIMARY).content
                    },
                    modifier = Modifier.size(20.dp),
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                val badgeTag = tile.badgeTag
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
                ) {
                    Text(
                        text = tile.title,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = resolveFrostedPrimaryInk(isFrosted, look, Color.Unspecified),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    if (tile.badgeCount > 0 && badgeTag != null) {
                        MoreCountBadge(tile.badgeCount, badgeTag)
                    }
                }
                if (tile.subtitle.isNotBlank()) {
                    Text(
                        text = tile.subtitle,
                        style = MaterialTheme.typography.labelSmall,
                        color = subtitleColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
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

        MoreScreen.AREA_SEARCH -> {
            val densityTokens = LocalLinkpointLook.current.densityTokens
            val hasShellOverlayBottom = LocalShellOverlayInsets.current.calculateBottomPadding() > 0.dp
            ResponsiveScreenContainer(
                widthPolicy = PanelContentWidthPolicy.FULL_WORKSPACE,
                contentPadding = if (hasShellOverlayBottom) {
                    PaddingValues(
                        start = densityTokens.screenPadding,
                        top = densityTokens.screenPadding,
                        end = densityTokens.screenPadding,
                    )
                } else {
                    null
                },
            ) {
                AreaSearchPanel(host = host)
            }
        }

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

        MoreScreen.MY_LAND -> MyLandScreen(host)

        MoreScreen.TRANSACTIONS -> TransactionsScreen(host)

        MoreScreen.TELEPORT -> TeleportScreen(
            host = host,
            onOpenMaturitySettings = { openRoute(MoreScreen.SETTINGS, true) },
        )

        MoreScreen.DESTINATIONS -> {
            LaunchedEffect(Unit) {
                host.openPlacesDrawer(PlacesTab.DESTINATIONS)
                navigateBack()
            }
        }

        MoreScreen.SOUND -> SoundScreen(host)

        MoreScreen.PERFORMANCE_DECK -> PerformanceDeckScreen(host)

        MoreScreen.BLOCKED -> BlockedListScreen(host)

        MoreScreen.EXPERIENCES -> ExperiencesScreen(host)

        MoreScreen.ASSET_BLACKLIST -> AssetBlacklistScreen(host)

        MoreScreen.AVATAR_RENDER_SETTINGS -> AvatarRenderSettingsScreen(host)

        MoreScreen.CALENDAR -> CalendarScreen(host = host)

        MoreScreen.SETTINGS -> SettingsScreen(
            host = host,
            onOpenControls = { openRoute(MoreScreen.CONTROLS, true) },
            onOpenBugReports = { openRoute(MoreScreen.DIAGNOSTICS, true) },
            onOpenDeveloperSettings = { openRoute(MoreScreen.DEVELOPER_SETTINGS, true) },
            onOpenSoundNotifications = { openRoute(MoreScreen.SOUND, true) },
            onOpenSoundMixer = { openRoute(MoreScreen.SOUND, true) },
            onOpenAvatarRenderSettings = { openRoute(MoreScreen.AVATAR_RENDER_SETTINGS, true) },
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
            MoreScreen.TELEPORT -> regionName?.takeIf { it.isNotBlank() } ?: defaultSubtitle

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
        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
    ) {
        tiles.chunked(columns).forEachIndexed { rowIdx, rowItems ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(IntrinsicSize.Max),
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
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
            .padding(LocalLinkpointDensity.current.cardPadding)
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
                ThemedSurface(
                    shape = RectangleShape,
                    containerColor = contentColor,
                    contentColor = backgroundColor,
                    modifier = Modifier.testTag(badgeTag),
                ) {
                    Text(
                        text = badgeLabel,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                    )
                }
            }
        }
        Spacer(modifier = Modifier.height(LocalLinkpointDensity.current.listSpacing))
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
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
    Box(
        modifier = Modifier
            .clip(LocalLinkpointLook.current.badgeShape)
            .background(cs.primaryContainer)
            .testTag(badgeTag),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = badgeLabel,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Bold,
            color = cs.onPrimaryContainer,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
        )
    }
}

@Composable
private fun MoreSectionToggleHeader(
    section: MoreSection,
    itemCount: Int,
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
        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
    ) {
        Box(modifier = Modifier.weight(1f)) {
            ThemedSectionTitle(stringResource(section.titleRes))
        }
        Text(
            text = itemCount.toString(),
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.Medium,
            color = cs.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.testTag("more_section_count_${section.name.lowercase()}"),
        )
        Icon(
            imageVector = if (expanded) {
                LinkpointIcons.Nav.ChevronUp
            } else {
                LinkpointIcons.Nav.ChevronDown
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
internal fun ReportAbuseMoreRoute(host: ViewerHost) {
    val densityTokens = LocalLinkpointLook.current.densityTokens
    ResponsiveScreenContainer(
        contentModifier = Modifier.testTag("report_abuse_screen_content"),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .shellOverlayBottomPadding(),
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
                Icon(LinkpointIcons.Status.ReportAbuse, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(LocalLinkpointDensity.current.itemSpacing))
                Text(stringResource(R.string.report_abuse_title))
            }
        }
    }
}

@Composable
internal fun DiagnosticsScreen(host: ViewerHost) {
    val subViewSelections by host.subViews.activeSubViews.collectAsStateWithLifecycle()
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
    val subViewSelections by host.subViews.activeSubViews.collectAsStateWithLifecycle()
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
        applyShellOverlayBottomPadding = true,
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
internal fun MoreProfileCard(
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
                        cornerRadius = layout.cornerMedium,
                        alpha = 0.80f,
                        refractionStrength = 0.9f,
                    )
                } else {
                    Modifier
                }
            }

            PreviewCardChrome.BEVEL_3D -> {
                Modifier.retroBevelChrome(look = look)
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
                    surfaceBackground = hubChrome.profileSurfaceColor,
                )
            }

            PreviewCardChrome.SKEUOMORPH_TACTILE -> {
                Modifier.roundedTactileBevel(
                    cornerRadius = layout.cornerMedium,
                    raised = true,
                    drawRim = false,
                )
            }

            PreviewCardChrome.STARGATE_COMMAND -> {
                val tactical = stargateTacticalColors(
                    colorScheme = cs,
                    accentColor = cs.primary,
                    surfaceBackground = hubChrome.profileSurfaceColor,
                )
                Modifier.stargateTacticalFrame(
                    borderColor = tactical.border,
                    chevronColor = tactical.chevronActive,
                    chamferSize = layout.cornerMedium.coerceAtLeast(6.dp),
                )
            }

            PreviewCardChrome.SWISS_HAIRLINE -> {
                if (hubChrome.profileAndTileBorder == null && hubChrome.topRuleWidth > 0.dp) {
                    Modifier.drawTopHairlineRule(
                        width = hubChrome.topRuleWidth,
                        color = hubChrome.topRuleColor,
                    )
                } else {
                    Modifier
                }
            }

            PreviewCardChrome.CYBERPUNK_CHAMFER -> {
                val tactical = cyberpunkTacticalColors(
                    colorScheme = cs,
                    accentColor = cs.primary,
                    surfaceBackground = hubChrome.profileSurfaceColor,
                    highContrast = look.highContrast,
                )
                Modifier.cyberpunkTacticalFrame(
                    borderColor = tactical.border,
                    tickColor = tactical.tick,
                    cutSize = layout.cornerMedium.coerceAtLeast(6.dp),
                )
            }

            PreviewCardChrome.PSP_XMB_FROSTED -> {
                if (look.surfaceTreatment == SurfaceTreatment.FROSTED && glassEnabled) {
                    Modifier.themedLiquidGlass(
                        cornerRadius = layout.cornerMedium,
                        alpha = ColorContrast.LIQUID_GLASS_CARD_ALPHA,
                        refractionStrength = ColorContrast.LIQUID_GLASS_CARD_REFRACTION,
                        tintOverride = look.cardSurface,
                    )
                } else {
                    Modifier
                }
            }

            PreviewCardChrome.MAC_AQUA_PINSTRIPE,
            PreviewCardChrome.BRUTALIST_FRAME,
            PreviewCardChrome.LCARS_CAP,
            PreviewCardChrome.CRT_TERMINAL,
            PreviewCardChrome.METRO_FLAT,
            PreviewCardChrome.STANDARD,
            -> {
                if (look.surfaceTreatment == SurfaceTreatment.FROSTED && glassEnabled) {
                    Modifier.themedLiquidGlass(
                        cornerRadius = layout.cornerMedium,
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
            PreviewCardChrome.MAC_AQUA_PINSTRIPE,
            PreviewCardChrome.SKEUOMORPH_TACTILE,
            PreviewCardChrome.STARGATE_COMMAND,
            PreviewCardChrome.CYBERPUNK_CHAMFER,
            -> look.cardElevation

            else -> 0.dp
        }
    val isFrostedProfile = look.surfaceTreatment == SurfaceTreatment.FROSTED && glassEnabled
    val avatarBorder = resolveMoreProfileAvatarBorder(look = look, colorScheme = cs)
    val profileCardBorder = hubChrome.profileAndTileBorder
    val clipBackdropInsideSurface = previewCardAppliesBackdropInsideSurfaceClip(look.previewCardChrome)
    ThemedSurface(
        shape = profileShape,
        containerColor = hubChrome.profileSurfaceColor,
        contentColor = if (isFrostedProfile) look.liquidGlassForeground else null,
        border = profileCardBorder,
        useDefaultBorder = false,
        applySurfaceTreatment = look.previewCardChrome == PreviewCardChrome.MAC_AQUA_PINSTRIPE,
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
        val profileContent: @Composable () -> Unit = {
            Box(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier =
                    Modifier
                        .fillMaxWidth()
                        .moreSurfaceInnerBackdrop(
                            clipBackdropInsideSurface && look.previewCardChrome == PreviewCardChrome.MAC_AQUA_PINSTRIPE,
                        )
                        .padding(horizontal = LocalLinkpointDensity.current.menuItemHorizontalPadding, vertical = LocalLinkpointDensity.current.cardPadding),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                ) {
                    Box(
                        modifier =
                        Modifier
                            .size(44.dp)
                            .clip(look.avatarClipShape)
                            .then(
                                if (avatarBorder != null) {
                                    Modifier.themedBorder(border = avatarBorder, shape = look.avatarClipShape)
                                } else {
                                    Modifier
                                },
                            )
                            .background(cs.primaryContainer),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.Avatar.AccountCircle,
                            contentDescription = null,
                            tint = cs.onPrimaryContainer,
                            modifier = Modifier.size(28.dp),
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
                        ) {
                            Text(
                                text = residentTitle,
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = if (navChrome == NavChrome.PIP_BOY) {
                                    cs.primary
                                } else {
                                    resolveFrostedPrimaryInk(isFrostedProfile, look, cs.onSurface)
                                },
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Box(
                                modifier =
                                Modifier
                                    .size(8.dp)
                                    .clip(LocalLinkpointLook.current.hudStatusIndicatorShape)
                                    .background(dotColor),
                            )
                            Text(
                                text = presenceStatus.localizedLabel().let { if (layout.uppercaseHeaders) it.uppercase() else it },
                                style = MaterialTheme.typography.labelSmall,
                                color = resolveFrostedSecondaryInk(isFrostedProfile, look, cs.onSurfaceVariant),
                            )
                        }
                        Text(
                            text = stringResource(R.string.shell_more_my_profile_bio_picks_classifieds),
                            style = MaterialTheme.typography.bodySmall,
                            color = resolveFrostedSecondaryInk(isFrostedProfile, look, cs.onSurfaceVariant),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Icon(
                        imageVector = LinkpointIcons.Nav.ChevronRight,
                        contentDescription = null,
                        tint =
                        if (navChrome == NavChrome.PIP_BOY ||
                            navChrome == NavChrome.STARGATE_COMMAND ||
                            navChrome == NavChrome.CYBERPUNK
                        ) {
                            cs.primary
                        } else {
                            resolveFrostedSecondaryInk(isFrostedProfile, look, cs.onSurfaceVariant)
                        },
                    )
                }
            }
        }
        if (isFrostedProfile) {
            CompositionLocalProvider(
                LocalFrostedBackdropHost provides true,
                LocalContentColor provides look.liquidGlassForeground,
            ) {
                profileContent()
            }
        } else {
            profileContent()
        }
    }
}

internal const val MORE_SECTION_FROSTED_ALPHA: Float = 0.78f
internal const val MORE_SECTION_FROSTED_REFRACTION: Float = 0.85f
internal const val FROSTED_MORE_TILE_FILL_ALPHA: Float = 0.52f

internal fun resolveMoreHubTileSubtitleColor(
    isFrosted: Boolean,
    tileSurfaceColor: Color,
    sectionBaseColor: Color,
    preferredSubtitleColor: Color,
    specularHighlight: Color,
    isLight: Boolean,
): Color {
    if (!isFrosted) return preferredSubtitleColor
    val sectionTint = ColorContrast.resolveLiquidGlassTint(
        baseTint = sectionBaseColor,
        alpha = MORE_SECTION_FROSTED_ALPHA,
        highlight = specularHighlight,
        isLight = isLight,
        refractionStrength = MORE_SECTION_FROSTED_REFRACTION,
    )
    val envelope = ColorContrast.liquidGlassCompositeEnvelope(
        tint = sectionTint,
        highlight = specularHighlight,
        isLight = isLight,
        refractionStrength = MORE_SECTION_FROSTED_REFRACTION,
    )
    val compositedBackgrounds = envelope.map { sectionBg ->
        tileSurfaceColor.compositeOver(sectionBg)
    }
    return ColorContrast.ensureMinContrastAgainstAll(
        fg = preferredSubtitleColor,
        backgrounds = compositedBackgrounds,
        minRatio = ColorContrast.WCAG_AA_TEXT,
    )
}

internal data class MoreHubChromeConfig(
    val profileSurfaceColor: Color,
    val tileSurfaceColor: Color,
    val sectionSurfaceColor: Color,
    val profileAndTileBorder: BorderStroke?,
    val sectionCardBorder: BorderStroke?,
    val topRuleWidth: Dp,
    val topRuleColor: Color,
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
    val topRuleStyle = resolveThemedCardRuleStyle(
        look = look,
        accentBarColor = null,
        useDefaultBorder = !isFrosted && look.previewCardChrome != PreviewCardChrome.BEVEL_3D,
        border = sectionCardBorder,
    )
    return MoreHubChromeConfig(
        profileSurfaceColor = when {
            isFrosted || aeroGlossActive -> Color.Transparent
            look.surfaceTreatment == SurfaceTreatment.FROSTED -> look.cardSurface.copy(alpha = 1f)
            else -> look.cardSurface
        },
        tileSurfaceColor = when {
            isFrosted -> look.tileSurface.copy(alpha = FROSTED_MORE_TILE_FILL_ALPHA)
            aeroGlossActive -> Color.Transparent
            look.surfaceTreatment == SurfaceTreatment.FROSTED -> look.tileSurface.copy(alpha = 1f)
            else -> look.tileSurface
        },
        sectionSurfaceColor = when {
            isFrosted -> Color.Transparent
            look.surfaceTreatment == SurfaceTreatment.FROSTED -> look.sectionSurface.copy(alpha = 1f)
            else -> look.sectionSurface
        },
        profileAndTileBorder = if (aeroGlossActive || navChrome == NavChrome.STARGATE_COMMAND) null else sectionCardBorder,
        sectionCardBorder = sectionCardBorder,
        topRuleWidth = topRuleStyle.topRuleWidth,
        topRuleColor = if (topRuleStyle.topRuleWidth > 0.dp) topRuleStyle.ruleColor else Color.Transparent,
        useAeroProfileGloss = look.previewCardChrome == PreviewCardChrome.FRUTIGER_AERO_GLOSS && glassEnabled,
        useAeroTileGloss = aeroGlossActive,
        profileGlossCornerRadius = layout.cornerMedium,
        tileGlossCornerRadius = layout.cornerMedium,
    )
}

internal fun resolveMoreProfileAvatarBorder(
    look: ResolvedLook,
    colorScheme: ColorScheme,
): BorderStroke? = when (look.previewCardChrome) {
    PreviewCardChrome.BRUTALIST_FRAME,
    PreviewCardChrome.SWISS_HAIRLINE,
    PreviewCardChrome.ART_DECO_STEPPED,
    PreviewCardChrome.CYBERPUNK_CHAMFER,
    PreviewCardChrome.STARGATE_COMMAND,
    PreviewCardChrome.CRT_TERMINAL,
    -> look.borderStroke(color = look.controlBorder, width = look.controlBorderWidth)

    PreviewCardChrome.LCARS_CAP -> look.borderStroke(color = look.cardAccentBarColor, width = look.lcars.hudSurfaceBorderWidth)

    PreviewCardChrome.SKEUOMORPH_TACTILE,
    PreviewCardChrome.MAC_AQUA_PINSTRIPE,
    -> look.borderStroke(color = colorScheme.outlineVariant, width = 1.dp)

    PreviewCardChrome.PSP_XMB_FROSTED -> look.cardBorder ?: look.borderStroke(color = look.liquidGlassRimBorder, width = 1.dp)

    PreviewCardChrome.LIQUID_GLASS,
    PreviewCardChrome.BEVEL_3D,
    PreviewCardChrome.FRUTIGER_AERO_GLOSS,
    PreviewCardChrome.METRO_FLAT,
    PreviewCardChrome.STANDARD,
    -> null
}

internal fun resolveMoreQuickTileIconBadgeShape(
    navChrome: NavChrome,
    shapes: Shapes,
): Shape = when (navChrome) {
    NavChrome.LIQUID_GLASS,
    NavChrome.M3_EXPRESSIVE,
    NavChrome.FRUTIGER_AERO,
    NavChrome.ORBITAL_HUD,
    -> shapes.medium

    NavChrome.WINAMP_CLASSIC,
    NavChrome.WIN95_CLASSIC,
    NavChrome.BRUTALIST,
    NavChrome.SWISS_GRID,
    NavChrome.CYBERPUNK,
    NavChrome.TOP_PIVOT,
    -> RectangleShape

    NavChrome.BOTTOM_DOCK,
    NavChrome.LCARS_SPLIT_FRAME,
    NavChrome.LEFT_RAIL,
    NavChrome.BOTTOM_EDITORIAL,
    NavChrome.BOTTOM_TERMINAL,
    NavChrome.COMPACT_DOCK,
    NavChrome.PIP_BOY,
    NavChrome.STARGATE_COMMAND,
    NavChrome.PSP_XMB,
    NavChrome.MAC_AQUA,
    NavChrome.SKEUOMORPH,
    -> shapes.small
}
