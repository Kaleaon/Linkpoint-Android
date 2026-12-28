package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.scene.AvatarGroupTitleMode
import app.linkpoint.core.scene.AvatarNameplateDefaults
import app.linkpoint.core.scene.AvatarNameplateMode
import app.linkpoint.viewer.R
import app.linkpoint.viewer.SubViewEntry
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.avatarGroupTitleMode
import app.linkpoint.viewer.avatarNameplateBriefSeconds
import app.linkpoint.viewer.avatarNameplateMode
import app.linkpoint.viewer.colorizeContactSetNameplates
import app.linkpoint.viewer.highlightFriendsNameplates
import app.linkpoint.viewer.setAvatarGroupTitleMode
import app.linkpoint.viewer.setAvatarNameplateBriefSeconds
import app.linkpoint.viewer.setAvatarNameplateMode
import app.linkpoint.viewer.setColorizeContactSetNameplates
import app.linkpoint.viewer.setHighlightFriendsNameplates
import app.linkpoint.viewer.setShowOwnNameplate
import app.linkpoint.viewer.showOwnNameplate
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedDividerStyle
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedSegmentedSubViewBar
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import app.linkpoint.viewer.ui.components.rememberThemedControlStateTokens

internal const val SETTINGS_AVATAR_NAMEPLATES_PANEL_KEY = "settings_avatar_nameplates_panel"

internal fun settingsAvatarNameplatesPanelDescriptor(): SettingsPanelDescriptor = SettingsPanelDescriptor(
    key = SETTINGS_AVATAR_NAMEPLATES_PANEL_KEY,
    titleRes = R.string.settings_avatar_nameplates_panel_title,
    keywordsRes = R.string.settings_search_keywords_avatar_nameplates,
    keywords = listOf(
        "nameplates",
        "name",
        "tags",
        "group",
        "titles",
        "briefly",
        "fade",
        "friends",
        "contact",
        "sets",
        "own",
    ),
    category = SettingsPanelCategory.ACCOUNT_SAFETY,
    defaultExpanded = false,
)

@Composable
internal fun settingsAvatarNameplatesSearchText(): String = listOf(
    stringResource(R.string.settings_avatar_nameplates_visibility_label),
    stringResource(R.string.settings_avatar_nameplates_fade_label),
    stringResource(R.string.settings_avatar_nameplates_group_titles_label),
    stringResource(R.string.settings_avatar_nameplates_show_own_title),
    stringResource(R.string.settings_avatar_nameplates_highlight_friends_title),
    stringResource(R.string.settings_avatar_nameplates_contact_set_colors_title),
).joinToString(" ")

@Composable
internal fun SettingsAvatarNameplatesPanel(
    host: ViewerHost,
    accentColor: Color,
    collapsible: Boolean,
    expanded: Boolean,
    onToggleExpanded: () -> Unit,
    collapseToggleTestTag: String,
) {
    val avatarNameplateMode by host.avatarNameplateMode.collectAsStateWithLifecycle()
    val avatarNameplateBriefSeconds by host.avatarNameplateBriefSeconds.collectAsStateWithLifecycle()
    val avatarGroupTitleMode by host.avatarGroupTitleMode.collectAsStateWithLifecycle()
    val showOwnNameplate by host.showOwnNameplate.collectAsStateWithLifecycle()
    val highlightFriends by host.highlightFriendsNameplates.collectAsStateWithLifecycle()
    val colorizeContactSets by host.colorizeContactSetNameplates.collectAsStateWithLifecycle()
    val cs = MaterialTheme.colorScheme

    val modeLabel = stringResource(
        when (avatarNameplateMode) {
            AvatarNameplateMode.OFF -> R.string.world_quick_prefs_avatar_nameplate_mode_off
            AvatarNameplateMode.ON -> R.string.world_quick_prefs_avatar_nameplate_mode_on
            AvatarNameplateMode.BRIEFLY -> R.string.world_quick_prefs_avatar_nameplate_mode_briefly
        },
    )

    ThemedToolPanel(
        title = stringResource(R.string.settings_avatar_nameplates_panel_title),
        subtitle = modeLabel,
        accentColor = accentColor,
        collapsible = collapsible,
        expanded = expanded,
        onToggleExpanded = onToggleExpanded,
        collapseToggleTestTag = collapseToggleTestTag,
        modifier = Modifier.testTag(SETTINGS_AVATAR_NAMEPLATES_PANEL_KEY),
    ) {
        Text(
            text = stringResource(R.string.settings_avatar_nameplates_visibility_label),
            style = MaterialTheme.typography.labelLarge,
            color = cs.onSurfaceVariant,
        )
        val visibilityOptions = remember {
            listOf(
                AvatarNameplateMode.OFF to R.string.world_quick_prefs_avatar_nameplate_mode_off,
                AvatarNameplateMode.ON to R.string.world_quick_prefs_avatar_nameplate_mode_on,
                AvatarNameplateMode.BRIEFLY to R.string.world_quick_prefs_avatar_nameplate_mode_briefly,
            )
        }
        val visibilityEntries = visibilityOptions.map { (mode, labelRes) ->
            SubViewEntry(id = mode.key, label = stringResource(labelRes))
        }
        ThemedSegmentedSubViewBar(
            entries = visibilityEntries,
            selectedId = avatarNameplateMode.key,
            onSelect = { key ->
                visibilityOptions.firstOrNull { it.first.key == key }?.let { (mode, _) ->
                    host.setAvatarNameplateMode(mode)
                }
            },
            compact = true,
            hideOnLcars = false,
            testTagProvider = { entry -> "settings_avatar_nameplate_mode_${entry.id}" },
        )

        val briefEnabled = avatarNameplateMode == AvatarNameplateMode.BRIEFLY
        Text(
            text = stringResource(R.string.settings_avatar_nameplates_fade_label),
            style = MaterialTheme.typography.labelLarge,
            color = if (briefEnabled) cs.onSurface else cs.onSurfaceVariant,
        )
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
        ) {
            for (seconds in AvatarNameplateDefaults.BRIEF_DURATION_OPTIONS_SECONDS) {
                ThemedChip(
                    selected = avatarNameplateBriefSeconds == seconds,
                    onClick = { host.setAvatarNameplateBriefSeconds(seconds) },
                    enabled = briefEnabled,
                    label = {
                        Text(
                            pluralStringResource(
                                R.plurals.settings_overhead_chat_bubbles_fade_seconds,
                                seconds,
                                seconds,
                            ),
                        )
                    },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("settings_avatar_nameplate_fade_${seconds}s"),
                )
            }
        }

        val controlsEnabled = avatarNameplateMode.isEnabled
        val stateTokens = rememberThemedControlStateTokens()
        Text(
            text = stringResource(R.string.settings_avatar_nameplates_group_titles_label),
            style = MaterialTheme.typography.labelLarge,
            color = if (controlsEnabled) cs.onSurfaceVariant else stateTokens.buttonTextDisabledContentColor,
        )
        val groupTitleOptions = remember {
            listOf(
                AvatarGroupTitleMode.OFF to R.string.settings_avatar_nameplates_group_titles_off,
                AvatarGroupTitleMode.OWN_ONLY to R.string.settings_avatar_nameplates_group_titles_own,
                AvatarGroupTitleMode.ALL to R.string.settings_avatar_nameplates_group_titles_all,
            )
        }
        val groupTitleEntries = groupTitleOptions.map { (mode, labelRes) ->
            SubViewEntry(id = mode.key, label = stringResource(labelRes))
        }
        ThemedSegmentedSubViewBar(
            entries = groupTitleEntries,
            selectedId = avatarGroupTitleMode.key,
            onSelect = { key ->
                groupTitleOptions.firstOrNull { it.first.key == key }?.let { (mode, _) ->
                    host.setAvatarGroupTitleMode(mode)
                }
            },
            enabledProvider = { controlsEnabled },
            compact = true,
            hideOnLcars = false,
            testTagProvider = { entry -> "settings_avatar_group_title_mode_${entry.id}" },
        )

        ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)

        ThemedSwitchRow(
            title = stringResource(R.string.settings_avatar_nameplates_show_own_title),
            summary = stringResource(R.string.settings_avatar_nameplates_show_own_summary),
            checked = showOwnNameplate,
            enabled = controlsEnabled,
            onCheckedChange = host::setShowOwnNameplate,
            modifier = Modifier.testTag("settings_avatar_nameplates_show_own"),
        )
        ThemedSwitchRow(
            title = stringResource(R.string.settings_avatar_nameplates_highlight_friends_title),
            summary = stringResource(R.string.settings_avatar_nameplates_highlight_friends_summary),
            checked = highlightFriends,
            enabled = controlsEnabled,
            onCheckedChange = host::setHighlightFriendsNameplates,
            modifier = Modifier.testTag("settings_avatar_nameplates_highlight_friends"),
        )
        ThemedSwitchRow(
            title = stringResource(R.string.settings_avatar_nameplates_contact_set_colors_title),
            summary = stringResource(R.string.settings_avatar_nameplates_contact_set_colors_summary),
            checked = colorizeContactSets,
            enabled = controlsEnabled,
            onCheckedChange = host::setColorizeContactSetNameplates,
            modifier = Modifier.testTag("settings_avatar_nameplates_contact_set_colors"),
        )
    }
}
