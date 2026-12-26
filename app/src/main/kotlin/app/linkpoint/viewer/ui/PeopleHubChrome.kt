package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.ui.components.HapticEffect
import app.linkpoint.viewer.ui.components.PIP_BOY_MIN_TOUCH_TARGET
import app.linkpoint.viewer.ui.components.ThemedSegmentedOption
import app.linkpoint.viewer.ui.components.ThemedSegmentedSelector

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
    val densityTokens = look.densityTokens
    val isPipBoy = look.navChrome == NavChrome.PIP_BOY
    val options = entries.map { entry ->
        ThemedSegmentedOption(
            value = entry.id,
            label = entry.labelRes?.let { stringResource(it) } ?: entry.label,
            testTag = peopleSubScreenFilterTabTag(screenKey, entry.id),
        )
    }

    ThemedSegmentedSelector(
        options = options,
        selectedValue = activeSubId,
        onSelect = { host.subViews.select(screenKey, it) },
        modifier = modifier.padding(
            horizontal = densityTokens.listSpacing,
            vertical = 2.dp,
        ),
        role = Role.Tab,
        fillMaxWidth = true,
        scrollable = entries.size > 3,
        compact = true,
        minTouchTargetHeight = if (isPipBoy) PIP_BOY_MIN_TOUCH_TARGET else 48.dp,
        containerTestTag = "people_subscreen_filter_strip_${screenKey.lowercase()}",
        hapticEffect = if (isPipBoy) HapticEffect.SELECTION_TICK else null,
    )
}
