package app.linkpoint.viewer.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Checkroom
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Inventory2
import androidx.compose.material.icons.filled.Landscape
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.People
import androidx.compose.material.icons.filled.RecordVoiceOver
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.ViewInAr
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.ThemedHudChip

/** Switchable docked supporting pane tabs for Tablets & Foldables (>= 840dp). */
enum class SplitCockpitPane(val label: String, val icon: ImageVector) {
    CHAT("Chat", Icons.AutoMirrored.Filled.Chat),
    PEOPLE("People", Icons.Filled.People),
    INVENTORY("Inventory", Icons.Filled.Inventory2),
    MAP("Map", Icons.Filled.Map),
    SEARCH("Search", Icons.Filled.Search),
    OUTFITS("Outfits", Icons.Filled.Checkroom),
    VOICE("Voice", Icons.Filled.RecordVoiceOver),
    OBJECTS("Objects", Icons.Filled.ViewInAr),
    PARCEL("Parcel", Icons.Filled.Landscape),
    SOUND("Sound", Icons.AutoMirrored.Filled.VolumeUp),
}

internal fun SplitCockpitPane.badgeCount(tabBadges: Map<Tab, Int>): Int = when (this) {
    SplitCockpitPane.CHAT -> tabBadges[Tab.CHAT] ?: 0
    SplitCockpitPane.PEOPLE -> tabBadges[Tab.PEOPLE] ?: 0
    else -> 0
}

internal fun shouldRouteChatTriggerToDockedCockpit(
    currentTab: Tab,
    splitCockpitAvailable: Boolean,
): Boolean = currentTab == Tab.WORLD && splitCockpitAvailable

/**
 * Resolves the live [ScreenSubViewRegistry] key for the active docked [SplitCockpitPane],
 * returning `null` for panes that own their own tabs or have no sub-views.
 */
internal fun resolveSplitCockpitSubViewKey(
    pane: SplitCockpitPane,
    activePeopleHubTab: String? = null,
): String? = when (pane) {
    SplitCockpitPane.CHAT -> ScreenSubViewRegistry.SCREEN_CHAT

    SplitCockpitPane.PEOPLE -> when (activePeopleHubTab) {
        PeopleHubTab.NEARBY.name -> ScreenSubViewRegistry.SCREEN_RADAR
        PeopleHubTab.GROUPS.name -> ScreenSubViewRegistry.SCREEN_GROUPS
        PeopleHubTab.CONTACTS.name -> null
        else -> ScreenSubViewRegistry.SCREEN_PEOPLE
    }

    SplitCockpitPane.INVENTORY -> ScreenSubViewRegistry.SCREEN_INVENTORY

    SplitCockpitPane.MAP -> ScreenSubViewRegistry.SCREEN_MAP

    SplitCockpitPane.SEARCH -> ScreenSubViewRegistry.SCREEN_SEARCH

    SplitCockpitPane.OUTFITS -> ScreenSubViewRegistry.SCREEN_OUTFITS

    SplitCockpitPane.OBJECTS -> ScreenSubViewRegistry.SCREEN_OBJECTS

    SplitCockpitPane.PARCEL -> ScreenSubViewRegistry.SCREEN_PARCEL

    SplitCockpitPane.VOICE,
    SplitCockpitPane.SOUND,
    -> null
}

/**
 * Adaptive Tablet & Foldable Split-Screen Cockpit supporting pane docked beside the live 3D
 * `WorldScreen`. Styled via [ThemedHudChip] and [LocalLinkpointLayout] so it matches all 6
 * Linkpoint Layout Packs (`LCARS`, `Metro`, `Terminal`, `Art Deco`, `Press`, `Polished`).
 */
@Composable
fun AdaptiveSplitCockpitPane(
    host: ViewerHost,
    selected: SplitCockpitPane,
    onSelect: (SplitCockpitPane) -> Unit,
    onCollapse: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val look = LocalLinkpointLook.current
    val cs = MaterialTheme.colorScheme
    val headerBg = look.headerBackground
    val tabBadges = LocalTabBadges.current
    val windowPosture = LocalWindowPosture.current
    val activePeopleHubTab by host.activePeopleHubTab.collectAsState()
    val cockpitSubViewKey = resolveSplitCockpitSubViewKey(
        pane = selected,
        activePeopleHubTab = activePeopleHubTab,
    )

    Column(
        modifier = modifier
            .background(cs.surface)
            .testTag("adaptive_split_cockpit_pane"),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(headerBg)
                .padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                modifier = Modifier
                    .weight(1f)
                    .horizontalScroll(rememberScrollState())
                    .selectableGroup(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                for (pane in SplitCockpitPane.entries) {
                    val isSelected = selected == pane
                    val badgeCount = pane.badgeCount(tabBadges)
                    val badgeLabel = formatShellBadgeCount(badgeCount)
                    val badgeStateDescription = if (badgeCount > 0) {
                        pluralStringResource(R.plurals.shell_tab_unread_count, badgeCount, badgeCount)
                    } else {
                        null
                    }
                    ThemedHudChip(
                        label = pane.label,
                        icon = pane.icon,
                        active = isSelected,
                        selected = isSelected,
                        role = Role.Tab,
                        stateDescription = badgeStateDescription,
                        trailingContent = if (badgeLabel != null) {
                            {
                                Surface(
                                    shape = CircleShape,
                                    color = if (isSelected) cs.primary else cs.primaryContainer,
                                    contentColor = if (isSelected) cs.onPrimary else cs.onPrimaryContainer,
                                    modifier = Modifier
                                        .defaultMinSize(minWidth = 16.dp, minHeight = 16.dp)
                                        .clearAndSetSemantics {}
                                        .testTag("split_pane_tab_badge_${pane.name.lowercase()}"),
                                ) {
                                    Box(
                                        contentAlignment = Alignment.Center,
                                        modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp),
                                    ) {
                                        Text(
                                            text = badgeLabel,
                                            style = MaterialTheme.typography.labelSmall,
                                            fontSize = 9.sp,
                                            lineHeight = 11.sp,
                                            fontWeight = FontWeight.Bold,
                                            maxLines = 1,
                                        )
                                    }
                                }
                            }
                        } else {
                            null
                        },
                        onClick = { onSelect(pane) },
                        modifier = Modifier.testTag("split_pane_tab_${pane.name.lowercase()}"),
                    )
                }
            }
            IconButton(
                onClick = onCollapse,
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag("split_cockpit_collapse"),
            ) {
                Icon(
                    Icons.Filled.Close,
                    contentDescription = stringResource(
                        if (windowPosture.isTabletop) {
                            R.string.shell_root_collapse_bottom_cockpit
                        } else {
                            R.string.shell_root_collapse_side_cockpit
                        },
                    ),
                )
            }
        }
        HorizontalDivider(color = cs.outlineVariant)
        if (ScreenSubViewRegistry.hasLiveShellConsumer(cockpitSubViewKey)) {
            SubViewBarHost(
                host = host,
                screenKey = cockpitSubViewKey,
                hideOnLcars = false,
            )
            HorizontalDivider(color = cs.outlineVariant)
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            when (selected) {
                SplitCockpitPane.CHAT -> ChatScreen(host)
                SplitCockpitPane.PEOPLE -> PeopleHubScreen(host)
                SplitCockpitPane.INVENTORY -> InventoryScreen(host)
                SplitCockpitPane.MAP -> MapScreen(host)
                SplitCockpitPane.SEARCH -> GridSearchScreen(host)
                SplitCockpitPane.OUTFITS -> OutfitsAppearanceScreen(host)
                SplitCockpitPane.VOICE -> Box(Modifier.fillMaxSize().padding(10.dp)) { VoiceControlsSheet(host = host) }
                SplitCockpitPane.OBJECTS -> Box(Modifier.fillMaxSize().padding(10.dp)) { AreaSearchPanel(host = host) }
                SplitCockpitPane.PARCEL -> ParcelAdminScreen(host)
                SplitCockpitPane.SOUND -> SoundScreen(host)
            }
        }
    }
}
