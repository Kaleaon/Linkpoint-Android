package app.linkpoint.viewer.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.OverflowMenuAction
import app.linkpoint.viewer.ui.components.ThemedOverflowActionMenu
import app.linkpoint.feature.worldtools.R as WorldToolsR
import app.linkpoint.viewer.uistate.R as UiStateR

val METRO_COMPACT_HEADER_MIN_HEIGHT: Dp = 48.dp
val METRO_COMPACT_APPBAR_MIN_HEIGHT: Dp = 48.dp

/**
 * True on compact phones (`< 680.dp`) when viewing the live 3D [NavDestination.WORLD], where
 * Metro collapses the top eyebrow [ShellHeaderRow] and slims its pivot/app bars to `48.dp`.
 */
fun isMetroCompactWorldMode(state: ShellChromeState): Boolean = !state.isWide && state.selectedDestination == NavDestination.WORLD

/**
 * Resolves the minimum height of Metro's [ShellHeaderRow]: `48.dp` on compact phones to trim
 * non-World fixed chrome while preserving `48.dp` touch targets, and `toolbarHeight` on wide
 * viewports to preserve the `64.dp` Metro header contract.
 */
fun resolveMetroCompactHeaderMinHeight(
    isWide: Boolean,
    toolbarHeight: Dp,
): Dp = if (isWide) toolbarHeight else METRO_COMPACT_HEADER_MIN_HEIGHT

/**
 * Resolves the minimum height of `shell_metro_appbar`: `48.dp` on compact phones to keep total
 * non-Zen World chrome at or under `96.dp`, while preserving the pack's `dockBarHeightDp` contract
 * on wide viewports.
 */
fun resolveMetroCompactAppBarMinHeight(
    isWide: Boolean,
    dockBarHeight: Dp,
): Dp = if (isWide) dockBarHeight else METRO_COMPACT_APPBAR_MIN_HEIGHT

fun resolveMetroCompactPivotContentPadding(
    spacingUnit: Dp,
    compactPhoneMode: Boolean,
): PaddingValues = PaddingValues(
    start = spacingUnit.coerceIn(12.dp, 16.dp),
    end = (spacingUnit * 1.5f).coerceIn(16.dp, 24.dp),
    top = 0.dp,
    bottom = if (compactPhoneMode) 0.dp else (spacingUnit * 0.3f).coerceIn(2.dp, 6.dp),
)

@Composable
fun MetroCompactPivotTab(
    dest: NavDestination,
    active: Boolean,
    badgeCount: Int,
    compactPhoneMode: Boolean,
    navShape: Shape,
    onSelect: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val verticalPadding = if (compactPhoneMode) {
        PaddingValues(vertical = 2.dp)
    } else {
        PaddingValues(top = 2.dp, bottom = 4.dp)
    }
    Column(
        modifier = modifier
            .minimumInteractiveComponentSize()
            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
            .clip(navShape)
            .shellTabSelectable(
                selected = active,
                shape = navShape,
                onClick = onSelect,
            )
            .padding(verticalPadding)
            .testTag("nav_tab_${dest.testTagKey}"),
        verticalArrangement = if (compactPhoneMode) Arrangement.Center else Arrangement.Bottom,
    ) {
        Row(
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
        ) {
            Text(
                text = localizedTabLabel(dest, ShellTabLabelCasing.LOWERCASE),
                style = if (compactPhoneMode) {
                    MaterialTheme.typography.titleLarge
                } else {
                    MaterialTheme.typography.headlineLarge
                },
                fontWeight = FontWeight.Light,
                letterSpacing = if (compactPhoneMode) (-0.25).sp else (-0.5).sp,
                color = if (active) cs.onBackground else lp.mutedTabOnBackground,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            ShellTabBadge(
                count = badgeCount,
                destination = dest,
                active = active,
                activeTabContainerColor = cs.background,
                modifier = Modifier.padding(top = if (compactPhoneMode) 2.dp else LocalLinkpointDensity.current.microSpacing),
            )
        }
        Spacer(Modifier.height(if (compactPhoneMode) 2.dp else 3.dp))
        Box(
            modifier = Modifier
                .width(if (active) (if (compactPhoneMode) 36.dp else 44.dp) else 0.dp)
                .height(3.dp)
                .background(if (active) cs.primary else Color.Transparent),
        )
    }
}

/**
 * Computes Metro secondary overflow destinations by subtracting the active [visiblePivotDestinations]
 * from [NavDestination.ALL_ITEMS] so any destination absent from the pivot remains reachable.
 */
fun resolveMetroOverflowDestinations(
    visiblePivotDestinations: List<NavDestination> = NavDestination.COMPACT_PIVOT_ITEMS,
    allDestinations: List<NavDestination> = NavDestination.ALL_ITEMS,
): List<NavDestination> = allDestinations.filterNot { it in visiblePivotDestinations }

@Composable
fun metroOverflowMenuActions(
    state: ShellChromeState,
    includeHeaderActions: Boolean = false,
    pivotItems: List<NavDestination> = state.navLayout.pivotItems,
): List<OverflowMenuAction> {
    val secondaryDestinations = if (pivotItems == state.navLayout.pivotItems) {
        state.navLayout.overflowItems
    } else {
        resolveMetroOverflowDestinations(
            visiblePivotDestinations = pivotItems,
            allDestinations = state.navLayout.wideItems,
        )
    }
    val openMenuMoreBadgeCount = resolveShellDestinationBadgesWithMoreRollup(
        baseBadges = state.destinationBadges,
        visibleNavDestinations = pivotItems + secondaryDestinations,
    )[NavDestination.MORE] ?: 0
    val balanceLabel = "${state.balance} · ${stringResource(WorldToolsR.string.shell_root_refresh_balance)}"
    val profileLabel = stringResource(WorldToolsR.string.shell_root_my_profile)
    val appearanceLabel = stringResource(WorldToolsR.string.shell_root_theme_and_layout)
    val logoutLabel = stringResource(WorldToolsR.string.shell_root_log_out)

    return buildList {
        for (dest in secondaryDestinations) {
            val destBadgeCount = if (dest == NavDestination.MORE) {
                openMenuMoreBadgeCount
            } else {
                state.badgeCount(dest)
            }
            add(
                OverflowMenuAction(
                    label = localizedTabLabel(dest, ShellTabLabelCasing.LOWERCASE),
                    icon = dest.icon,
                    onClick = { state.onSelectDestination(dest) },
                    testTag = "metro_appbar_dest_${dest.testTagKey}",
                    playInteractionSound = false,
                    trailingContent = if (destBadgeCount > 0) {
                        {
                            ShellTabBadge(
                                count = destBadgeCount,
                                destination = dest,
                                testTag = "metro_appbar_dest_${dest.testTagKey}_badge",
                            )
                        }
                    } else {
                        null
                    },
                ),
            )
        }
        if (includeHeaderActions) {
            add(
                OverflowMenuAction(
                    label = balanceLabel,
                    icon = LinkpointIcons.System.Wallet,
                    onClick = state.onOpenBalance,
                    testTag = "metro_appbar_action_balance",
                    playInteractionSound = false,
                ),
            )
            add(
                OverflowMenuAction(
                    label = profileLabel,
                    icon = LinkpointIcons.Avatar.AccountCircle,
                    onClick = state.onOpenMyProfile,
                    testTag = "metro_appbar_action_profile",
                    playInteractionSound = false,
                ),
            )
            add(
                OverflowMenuAction(
                    label = appearanceLabel,
                    icon = LinkpointIcons.System.ThemeStudio,
                    onClick = state.onOpenAppearance,
                    testTag = "metro_appbar_action_appearance",
                    playInteractionSound = false,
                ),
            )
            add(
                OverflowMenuAction(
                    label = logoutLabel,
                    icon = LinkpointIcons.System.Logout,
                    onClick = state.onLogout,
                    destructive = true,
                    testTag = "metro_appbar_action_logout",
                    playInteractionSound = false,
                ),
            )
        }
    }
}

fun formatMetroCompactAppBarStatusText(
    destinationLabel: String,
    balance: String,
    compactWorldMode: Boolean,
    balanceFoldedIntoHeaderOverflow: Boolean,
): String = if ((compactWorldMode || balanceFoldedIntoHeaderOverflow) && balance.isNotBlank()) {
    "$destinationLabel  ·  $balance"
} else {
    destinationLabel
}

fun formatMetroOverflowStateDescription(
    activeOverflowLabel: String?,
    unreadLabel: String?,
): String? = when {
    activeOverflowLabel != null && unreadLabel != null -> "$activeOverflowLabel, $unreadLabel"
    activeOverflowLabel != null -> activeOverflowLabel
    unreadLabel != null -> unreadLabel
    else -> null
}

@Composable
fun MetroCompactAppBarRow(
    statusText: String,
    actions: List<OverflowMenuAction>,
    overflowStateDescription: String? = null,
    moreBadgeCount: Int = 0,
    trailingActions: (@Composable () -> Unit)? = null,
) {
    val cs = MaterialTheme.colorScheme
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = LocalLinkpointDensity.current.sectionSpacing, end = LocalLinkpointDensity.current.microSpacing),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
    ) {
        Text(
            text = statusText,
            style = MaterialTheme.typography.labelSmall,
            color = cs.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .weight(1f)
                .testTag("metro_appbar_status_text"),
        )
        Row(
            verticalAlignment = Alignment.CenterVertically,
        ) {
            trailingActions?.invoke()
            ThemedOverflowActionMenu(
                actions = actions,
                contentDescription = stringResource(UiStateR.string.tab_more),
                triggerTestTag = "metro_appbar_more_button",
                stateDescription = overflowStateDescription,
                triggerBadge = if (moreBadgeCount > 0) {
                    {
                        ShellTabBadge(
                            count = moreBadgeCount,
                            destination = NavDestination.MORE,
                            modifier = Modifier.clearAndSetSemantics {
                                testTag = "nav_tab_badge_${NavDestination.MORE.testTagKey}"
                            },
                        )
                    }
                } else {
                    null
                },
            )
        }
    }
}
