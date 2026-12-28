package app.linkpoint.viewer.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.ui.components.ThemedSegmentedOption
import app.linkpoint.viewer.ui.components.ThemedSegmentedSelector

@Composable
internal fun ProfileExtrasTabBar(
    selectedTab: ProfileTab,
    scopedTabs: Set<ProfileTab>? = null,
    onSelectTab: (ProfileTab) -> Unit,
) {
    val options = listOf(
        Triple(ProfileTab.ABOUT, LinkpointIcons.Avatar.Profile, "profile_tab_about"),
        Triple(ProfileTab.GROUPS, LinkpointIcons.Avatar.NearbyGroup, "profile_tab_groups"),
        Triple(ProfileTab.PICKS, LinkpointIcons.Action.Favorite, "profile_tab_picks"),
        Triple(ProfileTab.CLASSIFIEDS, LinkpointIcons.Comms.GroupNotice, "profile_tab_classifieds"),
        Triple(ProfileTab.NOTES, LinkpointIcons.Action.RenameAnnotate, "profile_tab_notes"),
    ).mapNotNull { (candidateTab, icon, tag) ->
        if (scopedTabs == null || candidateTab in scopedTabs) {
            ThemedSegmentedOption(
                value = candidateTab,
                label = stringResource(candidateTab.labelRes),
                icon = icon,
                testTag = tag,
            )
        } else {
            null
        }
    }
    ThemedSegmentedSelector(
        options = options,
        selectedValue = selectedTab,
        onSelect = onSelectTab,
        compact = true,
        scrollable = options.size > 3,
    )
}
