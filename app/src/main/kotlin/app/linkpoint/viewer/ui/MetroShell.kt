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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.filled.AccountBalanceWallet
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.Palette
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.linkpoint.viewer.R
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.ui.components.LinkpointBadge
import app.linkpoint.viewer.ui.components.OverflowMenuAction
import app.linkpoint.viewer.ui.components.ThemedOverflowActionMenu

internal val METRO_COMPACT_APPBAR_MIN_HEIGHT: Dp = 48.dp

/**
 * True on compact phones (`< 680.dp`) when viewing the live 3D [NavDestination.WORLD], where
 * Metro collapses the top eyebrow [ShellHeaderRow] and slims its pivot/app bars to `48.dp`.
 */
internal fun isMetroCompactWorldMode(state: ShellChromeState): Boolean = !state.isWide && state.selectedDestination == NavDestination.WORLD

/**
 * Resolves the minimum height of `shell_metro_appbar`: `48.dp` on compact phones to keep total
 * non-Zen World chrome at or under `96.dp`, while preserving the pack's `dockBarHeightDp` contract
 * on wide viewports.
 */
internal fun resolveMetroCompactAppBarMinHeight(
    isWide: Boolean,
    dockBarHeight: Dp,
): Dp = if (isWide) dockBarHeight else METRO_COMPACT_APPBAR_MIN_HEIGHT

internal fun resolveMetroCompactPivotContentPadding(
    spacingUnit: Dp,
    compactWorldMode: Boolean,
): PaddingValues = PaddingValues(
    start = spacingUnit.coerceIn(12.dp, 16.dp),
    end = (spacingUnit * 1.5f).coerceIn(16.dp, 24.dp),
    top = 0.dp,
    bottom = if (compactWorldMode) 0.dp else (spacingUnit * 0.3f).coerceIn(2.dp, 6.dp),
)

@Composable
internal fun MetroCompactPivotTab(
    dest: NavDestination,
    active: Boolean,
    badgeCount: Int,
    compactWorldMode: Boolean,
    navShape: Shape,
    itemModifier: Modifier,
    onSelect: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val verticalPadding = if (compactWorldMode) {
        PaddingValues(vertical = 2.dp)
    } else {
        PaddingValues(top = 2.dp, bottom = 4.dp)
    }
    Column(
        modifier = itemModifier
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
        verticalArrangement = if (compactWorldMode) Arrangement.Center else Arrangement.Bottom,
    ) {
        Row(
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = localizedTabLabel(dest, ShellTabLabelCasing.LOWERCASE),
                style = if (compactWorldMode) {
                    MaterialTheme.typography.titleLarge
                } else {
                    MaterialTheme.typography.headlineLarge
                },
                fontWeight = FontWeight.Light,
                letterSpacing = if (compactWorldMode) (-0.25).sp else (-0.5).sp,
                color = if (active) cs.onBackground else lp.mutedTabOnBackground,
                maxLines = 1,
            )
            LinkpointBadge(
                count = badgeCount,
                tag = "nav_badge_${dest.testTagKey}",
                modifier = Modifier.padding(top = if (compactWorldMode) 2.dp else 4.dp),
            )
        }
        Spacer(Modifier.height(if (compactWorldMode) 2.dp else 3.dp))
        Box(
            modifier = Modifier
                .width(if (active) (if (compactWorldMode) 36.dp else 44.dp) else 0.dp)
                .height(3.dp)
                .background(if (active) cs.primary else Color.Transparent),
        )
    }
}

@Composable
internal fun metroOverflowMenuActions(
    state: ShellChromeState,
    includeHeaderActions: Boolean,
): List<OverflowMenuAction> {
    val secondaryDestinations = NavDestination.ALL_ITEMS.filterNot { it in NavDestination.COMPACT_PIVOT_ITEMS }
    val balanceLabel = "${state.balance} · ${stringResource(R.string.shell_root_refresh_balance)}"
    val profileLabel = stringResource(R.string.shell_root_my_profile)
    val appearanceLabel = stringResource(R.string.shell_root_theme_and_layout)
    val logoutLabel = stringResource(R.string.shell_root_log_out)

    return buildList {
        for (dest in secondaryDestinations) {
            add(
                OverflowMenuAction(
                    label = localizedTabLabel(dest, ShellTabLabelCasing.LOWERCASE),
                    icon = dest.icon,
                    onClick = { state.onSelectDestination(dest) },
                    testTag = "metro_appbar_dest_${dest.testTagKey}",
                ),
            )
        }
        if (includeHeaderActions) {
            add(
                OverflowMenuAction(
                    label = balanceLabel,
                    icon = Icons.Filled.AccountBalanceWallet,
                    onClick = state.onOpenBalance,
                    testTag = "metro_appbar_action_balance",
                ),
            )
            add(
                OverflowMenuAction(
                    label = profileLabel,
                    icon = Icons.Filled.AccountCircle,
                    onClick = state.onOpenMyProfile,
                    testTag = "metro_appbar_action_profile",
                ),
            )
            add(
                OverflowMenuAction(
                    label = appearanceLabel,
                    icon = Icons.Filled.Palette,
                    onClick = state.onOpenAppearance,
                    testTag = "metro_appbar_action_appearance",
                ),
            )
            add(
                OverflowMenuAction(
                    label = logoutLabel,
                    icon = Icons.AutoMirrored.Filled.Logout,
                    onClick = state.onLogout,
                    destructive = true,
                    testTag = "metro_appbar_action_logout",
                ),
            )
        }
    }
}

@Composable
internal fun MetroCompactAppBarRow(
    statusText: String,
    actions: List<OverflowMenuAction>,
) {
    val cs = MaterialTheme.colorScheme
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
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
        ThemedOverflowActionMenu(
            actions = actions,
            contentDescription = stringResource(R.string.tab_more),
            triggerTestTag = "metro_appbar_more_button",
        )
    }
}
