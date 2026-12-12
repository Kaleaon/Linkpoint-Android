package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.linkpoint.viewer.SubViewEntry
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.NavChrome

/**
 * Unified segmented sub-view bar shared across all non-LCARS [NavChrome] layout packs.
 * Automatically hides on [NavChrome.LCARS_SPLIT_FRAME] (when [hideOnLcars] is true) because
 * LCARS renders indented sub-segments directly beneath the active spine block.
 */
@Composable
fun ThemedSegmentedSubViewBar(
    entries: List<SubViewEntry>,
    selectedId: String,
    onSelect: (String) -> Unit,
    modifier: Modifier = Modifier,
    hideOnLcars: Boolean = true,
    scrollable: Boolean = entries.size > 3,
    labelProvider: @Composable (SubViewEntry) -> String = { it.label },
    badgeCountProvider: (SubViewEntry) -> Int = { 0 },
    badgeTagProvider: (SubViewEntry) -> String? = { null },
    testTagProvider: (SubViewEntry) -> String = { "subview_tab_${it.id}" },
) {
    if (entries.isEmpty()) return
    val layout = LocalLinkpointLayout.current
    if (hideOnLcars && layout.navChrome == NavChrome.LCARS_SPLIT_FRAME) return

    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val navChrome = layout.navChrome

    val containerShape: Shape = when (navChrome) {
        NavChrome.BOTTOM_TERMINAL, NavChrome.PIP_BOY, NavChrome.WIN95_CLASSIC,
        NavChrome.WINAMP_CLASSIC, NavChrome.TOP_PIVOT, NavChrome.BOTTOM_EDITORIAL,
        NavChrome.SWISS_GRID, NavChrome.BRUTALIST,
        -> RectangleShape

        NavChrome.STARGATE_COMMAND, NavChrome.LEFT_RAIL, NavChrome.CYBERPUNK ->
            MaterialTheme.shapes.extraSmall

        NavChrome.LIQUID_GLASS, NavChrome.M3_EXPRESSIVE, NavChrome.ORBITAL_HUD,
        NavChrome.FRUTIGER_AERO, NavChrome.MAC_AQUA,
        -> CircleShape

        NavChrome.BOTTOM_DOCK, NavChrome.COMPACT_DOCK, NavChrome.PSP_XMB,
        NavChrome.LCARS_SPLIT_FRAME, NavChrome.SKEUOMORPH,
        -> RoundedCornerShape(layout.cornerMedium)
    }

    val segmentShape: Shape = when (navChrome) {
        NavChrome.BOTTOM_TERMINAL, NavChrome.PIP_BOY, NavChrome.WIN95_CLASSIC,
        NavChrome.WINAMP_CLASSIC, NavChrome.TOP_PIVOT, NavChrome.BOTTOM_EDITORIAL,
        NavChrome.SWISS_GRID, NavChrome.BRUTALIST,
        -> RectangleShape

        NavChrome.STARGATE_COMMAND, NavChrome.LEFT_RAIL, NavChrome.CYBERPUNK ->
            MaterialTheme.shapes.extraSmall

        NavChrome.LIQUID_GLASS, NavChrome.M3_EXPRESSIVE, NavChrome.ORBITAL_HUD,
        NavChrome.FRUTIGER_AERO, NavChrome.MAC_AQUA,
        -> CircleShape

        NavChrome.BOTTOM_DOCK, NavChrome.COMPACT_DOCK, NavChrome.PSP_XMB,
        NavChrome.LCARS_SPLIT_FRAME, NavChrome.SKEUOMORPH,
        -> RoundedCornerShape(layout.cornerSmall)
    }

    val containerColor: Color = when (navChrome) {
        NavChrome.PIP_BOY, NavChrome.BOTTOM_TERMINAL, NavChrome.CYBERPUNK -> cs.background

        NavChrome.WINAMP_CLASSIC, NavChrome.WIN95_CLASSIC -> cs.surfaceContainerHighest

        NavChrome.LIQUID_GLASS, NavChrome.FRUTIGER_AERO, NavChrome.PSP_XMB ->
            cs.surfaceContainerLow.copy(alpha = 0.80f)

        NavChrome.TOP_PIVOT, NavChrome.BOTTOM_EDITORIAL, NavChrome.SWISS_GRID,
        NavChrome.BRUTALIST,
        -> cs.surface

        else -> cs.surfaceContainerLow
    }

    val containerBorder: BorderStroke = when (navChrome) {
        NavChrome.PIP_BOY, NavChrome.BOTTOM_TERMINAL, NavChrome.CYBERPUNK ->
            BorderStroke(1.dp, cs.primary.copy(alpha = 0.65f))

        NavChrome.STARGATE_COMMAND ->
            BorderStroke(1.dp, cs.primary.copy(alpha = 0.50f))

        NavChrome.LIQUID_GLASS, NavChrome.FRUTIGER_AERO ->
            BorderStroke(1.dp, lp.specularHighlight.copy(alpha = 0.28f))

        NavChrome.WIN95_CLASSIC, NavChrome.WINAMP_CLASSIC, NavChrome.BRUTALIST ->
            BorderStroke(1.5.dp, cs.outline)

        else -> BorderStroke(1.dp, cs.outlineVariant)
    }

    val activeBg: Color = when (navChrome) {
        NavChrome.PIP_BOY, NavChrome.BOTTOM_TERMINAL, NavChrome.CYBERPUNK,
        NavChrome.BRUTALIST,
        -> cs.primary

        NavChrome.M3_EXPRESSIVE, NavChrome.LIQUID_GLASS, NavChrome.ORBITAL_HUD,
        NavChrome.FRUTIGER_AERO, NavChrome.MAC_AQUA, NavChrome.SKEUOMORPH,
        -> cs.primaryContainer

        NavChrome.WIN95_CLASSIC -> cs.primary

        else -> cs.secondaryContainer
    }
    val activeFg: Color = activeAccentForeground(activeBg, cs, lp)
    val inactiveFg: Color = ColorContrast.ensureMinContrast(
        cs.onSurfaceVariant,
        containerColor,
        ColorContrast.WCAG_AA_TEXT,
    )

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp, vertical = 4.dp)
            .testTag("themed_segmented_subview_bar"),
        shape = containerShape,
        color = containerColor,
        border = containerBorder,
    ) {
        val rowModifier = if (scrollable) {
            Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .selectableGroup()
                .padding(4.dp)
        } else {
            Modifier
                .fillMaxWidth()
                .selectableGroup()
                .padding(4.dp)
        }

        Row(
            modifier = rowModifier,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            entries.forEach { entry ->
                val selected = entry.id == selectedId
                val rawLabel = labelProvider(entry)
                val displayLabel = if (layout.uppercaseHeaders) rawLabel.uppercase() else rawLabel
                val segBg = if (selected) activeBg else Color.Transparent
                val segFg = if (selected) activeFg else inactiveFg

                val itemBaseModifier = if (scrollable) {
                    Modifier.defaultMinSize(minWidth = 64.dp, minHeight = 48.dp)
                } else {
                    Modifier
                        .weight(1f)
                        .defaultMinSize(minHeight = 48.dp)
                }

                val badgeCount = badgeCountProvider(entry)
                val badgeTag = badgeTagProvider(entry)
                Box(
                    modifier = itemBaseModifier
                        .clip(segmentShape)
                        .background(segBg)
                        .then(
                            if (selected && (navChrome == NavChrome.TOP_PIVOT || navChrome == NavChrome.BOTTOM_EDITORIAL)) {
                                Modifier.border(1.dp, cs.primary, segmentShape)
                            } else {
                                Modifier
                            },
                        )
                        .selectable(
                            selected = selected,
                            onClick = { onSelect(entry.id) },
                            role = Role.Tab,
                        )
                        .padding(horizontal = 10.dp, vertical = 6.dp)
                        .testTag(testTagProvider(entry)),
                    contentAlignment = Alignment.Center,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            text = displayLabel,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                            letterSpacing = if (layout.uppercaseHeaders) 0.8.sp else 0.sp,
                            color = segFg,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (badgeCount > 0) {
                            LinkpointBadge(count = badgeCount, tag = badgeTag)
                        }
                    }
                }
            }
        }
    }
}
