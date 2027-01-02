package app.linkpoint.viewer.ui

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import app.linkpoint.viewer.R
import app.linkpoint.viewer.theme.LayoutPack
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

/**
 * Maps a promotable [MoreScreen] to its corresponding top-level [NavDestination], or `null` when
 * [screen] has no primary navigation destination counterpart.
 */
internal fun resolvePromotableNavDestination(screen: MoreScreen): NavDestination? = when (screen) {
    MoreScreen.INVENTORY -> NavDestination.INVENTORY
    MoreScreen.GROUPS -> NavDestination.GROUPS
    MoreScreen.OUTFITS -> NavDestination.OUTFITS
    MoreScreen.AREA_SEARCH -> NavDestination.OBJECTS
    MoreScreen.PARCEL -> NavDestination.PARCEL
    MoreScreen.TRANSACTIONS -> NavDestination.TRANSACTIONS
    MoreScreen.BLOCKED -> NavDestination.MUTE_LIST
    else -> null
}

/**
 * Returns the primary [NavDestination] for [screen] when that destination is currently visible
 * in [visibleNavDestinations], or `null` if [screen] should open inside the More hub instead.
 */
internal fun resolvePromotedPrimaryDestinationForMoreItem(
    screen: MoreScreen,
    visibleNavDestinations: Collection<NavDestination>,
): NavDestination? = resolvePromotableNavDestination(screen)?.takeIf { it in visibleNavDestinations }

/**
 * Resolves the effective [MoreSection] for [screen] given the active [visibleNavDestinations]
 * and [developerModeEnabled] state.
 *
 * - Developer-only screens (`screen.requiresDeveloperMode == true`) resolve to `null` while
 *   [developerModeEnabled] is `false`.
 * - Promotable screens (`INVENTORY`, `GROUPS`, `OUTFITS`, `AREA_SEARCH`, `PARCEL`, `TRANSACTIONS`,
 *   and `BLOCKED`) are deduplicated (`null`) while their corresponding [NavDestination] is visible
 *   in the active primary bar or rail, and surface under their declared [MoreScreen.section]
 *   whenever that destination is not visible (including empty desktop workspace lists).
 */
internal fun resolveMoreScreenSection(
    screen: MoreScreen,
    visibleNavDestinations: Collection<NavDestination> = NavDestination.COMPACT_ITEMS,
    developerModeEnabled: Boolean = false,
): MoreSection? = when {
    screen.requiresDeveloperMode && !developerModeEnabled -> null
    resolvePromotedPrimaryDestinationForMoreItem(screen, visibleNavDestinations) != null -> null
    else -> screen.section
}

/**
 * Returns all [MoreScreen] entries rendered under [section] for the given [visibleNavDestinations]
 * and [developerModeEnabled] state.
 */
internal fun resolveMoreSectionScreens(
    section: MoreSection,
    visibleNavDestinations: Collection<NavDestination> = NavDestination.COMPACT_ITEMS,
    developerModeEnabled: Boolean = false,
): List<MoreScreen> = MoreScreen.entries.filter { screen ->
    resolveMoreScreenSection(
        screen = screen,
        visibleNavDestinations = visibleNavDestinations,
        developerModeEnabled = developerModeEnabled,
    ) == section
}

/**
 * Returns non-pinned primary [NavDestination]s (excluding [NavDestination.INVENTORY], which is
 * already represented by [MoreScreen.INVENTORY]) that are hidden from [visibleNavDestinations]
 * and should dynamically surface under [section] in the More hub.
 *
 * [NavDestination.RADAR] surfaces only when neither [NavDestination.RADAR] nor
 * [NavDestination.FRIENDS] is visible, since Radar remains directly reachable under People Nearby
 * whenever [NavDestination.FRIENDS] is visible.
 */
internal fun resolveHiddenPrimaryDestinationsForSection(
    section: MoreSection,
    visibleNavDestinations: Collection<NavDestination> = NavDestination.COMPACT_ITEMS,
): List<NavDestination> = NavDestination.entries.filter { dest ->
    dest !in visibleNavDestinations &&
        !dest.isPinnedRecovery &&
        dest != NavDestination.INVENTORY &&
        (dest != NavDestination.RADAR || NavDestination.FRIENDS !in visibleNavDestinations) &&
        hiddenPrimaryMoreSection(dest) == section
}

private fun hiddenPrimaryMoreSection(destination: NavDestination): MoreSection? = when (destination) {
    NavDestination.MAP -> MoreSection.WORLD_AND_ASSETS
    NavDestination.CHAT, NavDestination.FRIENDS, NavDestination.RADAR -> MoreSection.SOCIAL_AND_GRID
    else -> null
}

@StringRes
internal fun resolveHiddenPrimarySubtitleRes(destination: NavDestination): Int = when (destination) {
    NavDestination.CHAT -> R.string.more_nav_chat_subtitle
    NavDestination.FRIENDS -> R.string.more_nav_friends_subtitle
    NavDestination.MAP -> R.string.more_nav_map_subtitle
    NavDestination.RADAR -> R.string.more_nav_radar_subtitle
    else -> destination.railLabelRes
}

@Composable
internal fun buildHiddenPrimaryMetroTileModel(
    destination: NavDestination,
    badgeCount: Int = 0,
    badgeTag: String? = null,
    onClick: () -> Unit,
): MetroMoreTileModel {
    val safeBadgeCount = badgeCount.coerceAtLeast(0)
    return MetroMoreTileModel(
        testTag = "more_item_nav_${destination.testTagKey}",
        title = stringResource(destination.labelRes),
        subtitle = stringResource(resolveHiddenPrimarySubtitleRes(destination)),
        icon = destination.icon,
        badgeCount = safeBadgeCount,
        badgeTag = badgeTag,
        badgeContentDescription = safeBadgeCount.takeIf { it > 0 }?.let {
            pluralStringResource(UiComponentsR.plurals.shell_badge_unread_cd, it, it)
        },
        onClick = onClick,
    )
}

@Composable
internal fun buildHiddenPrimaryHubTileModel(
    destination: NavDestination,
    layout: LayoutPack,
    badgeCount: Int = 0,
    badgeTag: String? = null,
    onClick: () -> Unit,
): MoreHubTileModel {
    val safeBadgeCount = badgeCount.coerceAtLeast(0)
    return MoreHubTileModel(
        testTag = "more_item_nav_${destination.testTagKey}",
        title = SettingsThemeStyle.formatTitle(stringResource(destination.labelRes), layout),
        subtitle = stringResource(resolveHiddenPrimarySubtitleRes(destination)),
        icon = destination.icon,
        badgeCount = safeBadgeCount,
        badgeTag = badgeTag,
        badgeContentDescription = safeBadgeCount.takeIf { it > 0 }?.let {
            pluralStringResource(UiComponentsR.plurals.shell_badge_unread_cd, it, it)
        },
        onClick = onClick,
    )
}

@Composable
internal fun buildMoreHubTileModel(
    screen: MoreScreen,
    layout: LayoutPack,
    unreadNotifications: Int,
    unreadGroupNotices: Int,
    onClick: () -> Unit,
): MoreHubTileModel {
    val (badgeCount, badgeTag) = when (screen) {
        MoreScreen.NOTICES -> unreadNotifications.coerceAtLeast(0) to "more_item_notices_badge"
        MoreScreen.GROUPS -> unreadGroupNotices.coerceAtLeast(0) to "more_item_groups_badge"
        else -> 0 to null
    }
    val badgeContentDescription = when (screen) {
        MoreScreen.NOTICES, MoreScreen.GROUPS ->
            badgeCount.takeIf { it > 0 }?.let {
                pluralStringResource(UiComponentsR.plurals.shell_badge_unread_cd, it, it)
            }

        else -> null
    }
    return MoreHubTileModel(
        testTag = "more_item_${screen.name.lowercase()}",
        title = SettingsThemeStyle.formatTitle(stringResource(screen.shortTitleRes), layout),
        subtitle = stringResource(screen.subtitleRes),
        icon = screen.icon,
        badgeCount = badgeCount,
        badgeTag = badgeTag,
        badgeContentDescription = badgeContentDescription,
        onClick = onClick,
    )
}
