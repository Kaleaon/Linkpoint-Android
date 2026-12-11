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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.filled.Checkroom
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Inventory2
import androidx.compose.material.icons.filled.Landscape
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.People
import androidx.compose.material.icons.filled.Radar
import androidx.compose.material.icons.filled.RecordVoiceOver
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.ViewInAr
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.ui.components.ThemedHudChip

/** Switchable docked supporting pane tabs for Tablets & Foldables (>= 840dp). */
enum class SplitCockpitPane(val label: String, val icon: ImageVector) {
    CHAT("Chat", Icons.AutoMirrored.Filled.Chat),
    RADAR("Radar", Icons.Filled.Radar),
    SEARCH("Search", Icons.Filled.Search),
    OUTFITS("Outfits", Icons.Filled.Checkroom),
    VOICE("Voice", Icons.Filled.RecordVoiceOver),
    INVENTORY("Inventory", Icons.Filled.Inventory2),
    OBJECTS("Objects", Icons.Filled.ViewInAr),
    PARCEL("Parcel", Icons.Filled.Landscape),
    MAP("Map", Icons.Filled.Map),
    PEOPLE("People", Icons.Filled.People),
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
    val pack = LocalLinkpointLayout.current
    val cs = MaterialTheme.colorScheme
    val headerBg = when (pack.navChrome) {
        NavChrome.LCARS_SPLIT_FRAME -> cs.surface
        NavChrome.BOTTOM_TERMINAL, NavChrome.PIP_BOY -> cs.background
        NavChrome.ORBITAL_HUD, NavChrome.LIQUID_GLASS, NavChrome.M3_EXPRESSIVE,
        NavChrome.FRUTIGER_AERO, NavChrome.MAC_AQUA,
        -> cs.surfaceContainerHigh
        NavChrome.WINAMP_CLASSIC, NavChrome.WIN95_CLASSIC -> cs.surfaceContainer
        NavChrome.STARGATE_COMMAND, NavChrome.PSP_XMB -> cs.surfaceContainerLow
        else -> cs.surfaceContainerLow
    }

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
                    ThemedHudChip(
                        label = pane.label,
                        icon = pane.icon,
                        active = isSelected,
                        selected = isSelected,
                        role = Role.Tab,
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
                Icon(Icons.Filled.Close, contentDescription = "Collapse side cockpit")
            }
        }
        HorizontalDivider(color = cs.outlineVariant)
        Box(Modifier.weight(1f).fillMaxWidth()) {
            when (selected) {
                SplitCockpitPane.CHAT -> ChatScreen(host)
                SplitCockpitPane.RADAR -> RadarScreen(host)
                SplitCockpitPane.SEARCH -> Box(Modifier.fillMaxSize().padding(10.dp)) { AreaSearchPanel(host = host) }
                SplitCockpitPane.OUTFITS -> OutfitsAppearanceScreen(host)
                SplitCockpitPane.VOICE -> Box(Modifier.fillMaxSize().padding(10.dp)) { VoiceControlsSheet(host = host) }
                SplitCockpitPane.INVENTORY -> InventoryScreen(host)
                SplitCockpitPane.OBJECTS -> Box(Modifier.fillMaxSize().padding(10.dp)) { AreaSearchPanel(host = host) }
                SplitCockpitPane.PARCEL -> ParcelAdminScreen(host)
                SplitCockpitPane.MAP -> MapScreen(host)
                SplitCockpitPane.PEOPLE -> FriendsScreen(host)
            }
        }
    }
}
