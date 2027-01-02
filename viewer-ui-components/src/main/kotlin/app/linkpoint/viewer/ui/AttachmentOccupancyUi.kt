package app.linkpoint.viewer.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.core.model.AttachConflictPreview
import app.linkpoint.core.model.AttachmentBodyRegion
import app.linkpoint.core.model.AttachmentOccupancySnapshot
import app.linkpoint.core.model.AttachmentSlotOccupancy
import app.linkpoint.core.model.OccupiedAttachmentEntry
import app.linkpoint.core.scene.AttachmentPoint
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.CardStyle
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.ContainerTone
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.theme.subtleContainerTint
import app.linkpoint.viewer.theme.themedSubtleContainerTint
import app.linkpoint.viewer.ui.components.AccessibleControlsDefaults
import app.linkpoint.viewer.ui.components.AdaptiveContentActionRow
import app.linkpoint.viewer.ui.components.AdaptiveSheetArchetype
import app.linkpoint.viewer.ui.components.SafeListItem
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedBottomSheet
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedEntityIconButton
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.ThemedLinearTrack
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.adaptiveGridMinCellSize
import app.linkpoint.viewer.ui.components.compactChromeAdaptiveVerticalScroll
import app.linkpoint.viewer.ui.components.linkpointExpandableState
import app.linkpoint.viewer.ui.components.linkpointHeading
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.viewer.ui.components.resolveThemedCardRuleAwareHorizontalPadding
import app.linkpoint.viewer.ui.components.themedAudioClickable
import app.linkpoint.viewer.ui.components.themedEnabledState
import java.util.UUID
import kotlin.math.roundToInt
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

enum class WornAttachmentsViewMode {
    LIST,
    SLOTS,
}

/**
 * Compact `X / 38 Attachments` budget meter rendered in [CurrentlyWornHeaderSection] with
 * normal (`0..33`), amber warning (`34..37`), and full (`38`) visual states.
 */
@Composable
fun AttachmentBudgetMeter(
    wornCount: Int,
    modifier: Modifier = Modifier,
    maxCount: Int = AttachmentOccupancySnapshot.MAX_ATTACHMENTS,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val densityTokens = look.densityTokens
    val clampedCount = wornCount.coerceAtLeast(0)
    val safeMax = maxCount.coerceAtLeast(1)
    val fraction = (clampedCount.toFloat() / safeMax.toFloat()).coerceIn(0f, 1f)
    val percent = (fraction * 100f).roundToInt().coerceIn(0, 100)
    val isFull = clampedCount >= safeMax
    val isWarning = clampedCount in AttachmentOccupancySnapshot.WARNING_THRESHOLD until safeMax

    val accentColor = when {
        isFull -> cs.error
        isWarning -> cs.tertiary
        else -> cs.primary
    }
    val countLabel = pluralStringResource(ViewerResourceBridge.pluralResByName("outfits_attachment_budget_count", "%1\$d / %2\$d Attachment", "%1\$d / %2\$d Attachments"), safeMax, clampedCount, safeMax)
    val statusLabel = if (isFull) {
        stringResource(UiComponentsR.string.outfits_attachment_budget_full)
    } else {
        stringResource(UiComponentsR.string.outfits_attachment_budget_percent, percent)
    }

    ThemedSurface(
        role = ThemedSurfaceRole.CARD,
        borderColor = if (isFull || isWarning) accentColor else null,
        modifier = modifier
            .fillMaxWidth()
            .testTag("outfits_attachment_budget_meter"),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = densityTokens.listSpacing, vertical = densityTokens.microSpacing),
            verticalArrangement = Arrangement.spacedBy(densityTokens.microSpacing),
        ) {
            ThemedFlowActionRow(
                horizontalArrangement = Arrangement.SpaceBetween,
                horizontalSpacing = densityTokens.compactSpacing,
                verticalSpacing = densityTokens.microSpacing,
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(densityTokens.compactSpacing),
                ) {
                    if (isWarning || isFull) {
                        Icon(
                            imageVector = LinkpointIcons.Status.Warning,
                            contentDescription = null,
                            tint = accentColor,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                    Text(
                        text = countLabel,
                        style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                        fontWeight = FontWeight.SemiBold,
                        color = accentColor,
                        modifier = Modifier.testTag("outfits_attachment_budget_count"),
                    )
                }
                Text(
                    text = statusLabel,
                    style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                    color = if (isFull) contentCs.error else contentCs.onSurfaceVariant,
                    modifier = Modifier
                        .then(
                            if (isWarning || isFull) {
                                Modifier.linkpointPoliteStatus(announcement = "$countLabel, $statusLabel")
                            } else {
                                Modifier
                            },
                        )
                        .testTag("outfits_attachment_budget_status"),
                )
            }
            ThemedLinearTrack(
                progress = fraction,
                fillColor = accentColor,
                contentDescription = countLabel,
                stateDescription = statusLabel,
                modifier = Modifier.testTag("outfits_attachment_budget_bar"),
            )
        }
    }
}

/**
 * Slots view for `worn_group_attachments_huds`: renders the 3x3 HUD anchor grid (`31..38`)
 * followed by collapsible Body Region groups (`Head`, `Torso`, `Arms & Hands`, `Legs & Feet`, `Extra`).
 */
@Composable
fun AttachmentSlotsOccupancySection(
    snapshot: AttachmentOccupancySnapshot,
    canMutate: Boolean,
    onMoveItemToFreeSlot: (OccupiedAttachmentEntry) -> Unit,
    onDetachItem: (OccupiedAttachmentEntry, pointName: String) -> Unit,
    modifier: Modifier = Modifier,
    onInspectItem: ((OccupiedAttachmentEntry) -> Unit)? = null,
) {
    val look = LocalLinkpointLook.current
    var selectedHudPointId by remember { mutableStateOf<Int?>(null) }
    val expandedRegions = remember { mutableStateMapOf<AttachmentBodyRegion, Boolean>() }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .testTag("worn_attachments_slots_section"),
        verticalArrangement = Arrangement.spacedBy(look.cardStackSpacing),
    ) {
        HudAnchorsGridCard(
            snapshot = snapshot,
            selectedHudPointId = selectedHudPointId,
            canMutate = canMutate,
            onSelectHudPoint = { pointId ->
                selectedHudPointId = if (selectedHudPointId == pointId) null else pointId
            },
            onMoveItemToFreeSlot = onMoveItemToFreeSlot,
            onDetachItem = onDetachItem,
            onInspectItem = onInspectItem,
        )

        AttachmentBodyRegion.BODY_REGIONS.forEach { region ->
            val regionSlots = remember(snapshot, region) { snapshot.slotsForRegion(region) }
            val occupiedCount = remember(regionSlots) { regionSlots.count { it.isOccupied } }
            val isExpanded = expandedRegions[region] ?: (occupiedCount > 0)
            BodyRegionOccupancyCard(
                region = region,
                slots = regionSlots,
                occupiedSlotCount = occupiedCount,
                expanded = isExpanded,
                canMutate = canMutate,
                onToggleExpanded = { expandedRegions[region] = !isExpanded },
                onMoveItemToFreeSlot = onMoveItemToFreeSlot,
                onDetachItem = onDetachItem,
                onInspectItem = onInspectItem,
            )
        }

        if (snapshot.unknownPointItems.isNotEmpty()) {
            UnknownPointOccupancyCard(
                items = snapshot.unknownPointItems,
                canMutate = canMutate,
                onMoveItemToFreeSlot = onMoveItemToFreeSlot,
                onDetachItem = { entry -> onDetachItem(entry, "") },
                onInspectItem = onInspectItem,
            )
        }
    }
}

@Immutable
data class HudAnchorCellStyle(
    val containerColor: Color,
    val borderColor: Color?,
    val titleColor: Color,
    val countColor: Color,
    val accentBarColor: Color?,
)

fun resolveHudAnchorCellStyle(
    look: ResolvedLook,
    colorScheme: ColorScheme,
    isOccupied: Boolean,
    isStacked: Boolean,
    isSelected: Boolean,
): HudAnchorCellStyle {
    val effectiveSelected = isSelected && isOccupied
    val containerColor = when {
        effectiveSelected && isStacked -> colorScheme.tertiaryContainer
        effectiveSelected -> colorScheme.primaryContainer
        isStacked -> colorScheme.subtleContainerTint(ContainerTone.TERTIARY, highContrast = look.highContrast)
        isOccupied -> colorScheme.subtleContainerTint(ContainerTone.PRIMARY, highContrast = look.highContrast)
        else -> colorScheme.surfaceContainerLow
    }
    val borderColor = when {
        effectiveSelected -> colorScheme.primary
        isStacked -> colorScheme.tertiary
        isOccupied -> colorScheme.primary
        else -> null
    }
    val contrastBg = if (containerColor.alpha < 1f) {
        ColorContrast.compositeOver(containerColor, colorScheme.surface)
    } else {
        containerColor
    }
    val titleColor = when {
        effectiveSelected && isStacked -> ColorContrast.bestOnColor(
            container = contrastBg,
            preferred = colorScheme.onTertiaryContainer,
            alternate = colorScheme.onSurface,
            minRatio = look.textFloor,
        )

        effectiveSelected -> ColorContrast.bestOnColor(
            container = contrastBg,
            preferred = colorScheme.onPrimaryContainer,
            alternate = colorScheme.onSurface,
            minRatio = look.textFloor,
        )

        isStacked -> ColorContrast.ensureMinContrast(
            fg = colorScheme.tertiary,
            bg = contrastBg,
            minRatio = look.textFloor,
        )

        isOccupied -> ColorContrast.ensureMinContrast(
            fg = colorScheme.primary,
            bg = contrastBg,
            minRatio = look.textFloor,
        )

        else -> ColorContrast.ensureMinContrast(
            fg = colorScheme.onSurfaceVariant,
            bg = contrastBg,
            minRatio = look.textFloor,
        )
    }
    val countColor = when {
        effectiveSelected && isStacked -> ColorContrast.bestOnColor(
            container = contrastBg,
            preferred = colorScheme.onTertiaryContainer,
            alternate = colorScheme.onSurface,
            minRatio = look.textFloor,
        )

        effectiveSelected -> ColorContrast.bestOnColor(
            container = contrastBg,
            preferred = colorScheme.onPrimaryContainer,
            alternate = colorScheme.onSurface,
            minRatio = look.textFloor,
        )

        isStacked -> ColorContrast.ensureMinContrast(
            fg = colorScheme.tertiary,
            bg = contrastBg,
            minRatio = look.textFloor,
        )

        isOccupied -> ColorContrast.ensureMinContrast(
            fg = colorScheme.onSurface,
            bg = contrastBg,
            minRatio = look.textFloor,
        )

        else -> ColorContrast.ensureMinContrast(
            fg = colorScheme.outline,
            bg = contrastBg,
            minRatio = look.textFloor,
        )
    }
    val accentBarColor = if (look.look.card == CardStyle.FLAT && effectiveSelected) {
        val rawAccent = if (isStacked) colorScheme.tertiary else colorScheme.primary
        ColorContrast.ensureMinContrastAgainstBoth(
            fg = rawAccent,
            bg1 = colorScheme.background,
            bg2 = contrastBg,
            minRatio = if (look.highContrast) look.chromeFloor else ColorContrast.WCAG_AA_CHROME,
        )
    } else {
        null
    }
    return HudAnchorCellStyle(
        containerColor = containerColor,
        borderColor = borderColor,
        titleColor = titleColor,
        countColor = countColor,
        accentBarColor = accentBarColor,
    )
}

@Composable
private fun HudAnchorsGridCard(
    snapshot: AttachmentOccupancySnapshot,
    selectedHudPointId: Int?,
    canMutate: Boolean,
    onSelectHudPoint: (Int) -> Unit,
    onMoveItemToFreeSlot: (OccupiedAttachmentEntry) -> Unit,
    onDetachItem: (OccupiedAttachmentEntry, pointName: String) -> Unit,
    onInspectItem: ((OccupiedAttachmentEntry) -> Unit)?,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val densityTokens = look.densityTokens
    val isLargeFont = currentEffectiveFontScale() >= 1.3f
    val cellPadding = if (isLargeFont) densityTokens.microSpacing else densityTokens.compactSpacing
    val hudGridRows = remember {
        listOf(
            listOf(AttachmentPoint.HUD_TOP_LEFT, AttachmentPoint.HUD_TOP, AttachmentPoint.HUD_TOP_RIGHT),
            listOf(AttachmentPoint.HUD_CENTER, null, AttachmentPoint.HUD_CENTER_2),
            listOf(AttachmentPoint.HUD_BOTTOM_LEFT, AttachmentPoint.HUD_BOTTOM, AttachmentPoint.HUD_BOTTOM_RIGHT),
        )
    }
    val hudAnchorPoints = remember {
        listOf(
            AttachmentPoint.HUD_TOP_LEFT,
            AttachmentPoint.HUD_TOP,
            AttachmentPoint.HUD_TOP_RIGHT,
            AttachmentPoint.HUD_CENTER,
            AttachmentPoint.HUD_CENTER_2,
            AttachmentPoint.HUD_BOTTOM_LEFT,
            AttachmentPoint.HUD_BOTTOM,
            AttachmentPoint.HUD_BOTTOM_RIGHT,
        )
    }
    val scaledMinCellWidth = adaptiveGridMinCellSize(92.dp)
    val expandedStateLabel = stringResource(ViewerResourceBridge.stringResByName("a11y_state_expanded", "Expanded"))
    val collapsedStateLabel = stringResource(ViewerResourceBridge.stringResByName("a11y_state_collapsed", "Collapsed"))

    ThemedCard(
        borderColor = null,
        useDefaultBorder = look.cardTopRuleWidth > 0.dp || look.cardBottomRuleWidth > 0.dp,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("hud_anchor_grid"),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
        ) {
            AdaptiveContentActionRow(
                horizontalSpacing = densityTokens.compactSpacing,
                verticalSpacing = densityTokens.microSpacing,
                content = {
                    Icon(
                        imageVector = LinkpointIcons.Layout.Layers,
                        contentDescription = null,
                        tint = contentCs.secondary,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(modifier = Modifier.width(densityTokens.compactSpacing))
                    Text(
                        text = stringResource(
                            ViewerResourceBridge.stringResByName("outfits_hud_anchors_title", "HUD anchors in use (%1\$d/%2\$d)"),
                            snapshot.usedHudAnchorCount,
                            snapshot.hudSlots.size,
                        ),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = contentCs.onSurface,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .weight(1f)
                            .linkpointHeading(),
                    )
                },
                actions = {
                    Text(
                        text = stringResource(ViewerResourceBridge.stringResByName("outfits_hud_anchors_screen_label", "Screen")),
                        style = MaterialTheme.typography.labelSmall,
                        color = contentCs.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
            )

            BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                val cellStep = (scaledMinCellWidth + densityTokens.listSpacing).coerceAtLeast(1.dp)
                val columns = ((maxWidth + densityTokens.listSpacing) / cellStep).toInt().coerceIn(1, 3)
                val displayRows: List<List<Int?>> = if (columns >= 3) {
                    hudGridRows
                } else {
                    hudAnchorPoints.chunked(columns)
                }
                Column(verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing)) {
                    displayRows.forEach { row ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
                        ) {
                            row.forEach { pointId ->
                                if (pointId == null) {
                                    ThemedSurface(
                                        role = ThemedSurfaceRole.TILE,
                                        containerColor = contentCs.surfaceContainerLowest,
                                        borderColor = null,
                                        useDefaultBorder = false,
                                        allowBorderlessInBrutalist = false,
                                        modifier = Modifier
                                            .weight(1f)
                                            .defaultMinSize(minHeight = 56.dp),
                                    ) {
                                        Box(contentAlignment = Alignment.Center) {
                                            Icon(
                                                imageVector = LinkpointIcons.Nav.TilesGrid,
                                                contentDescription = null,
                                                tint = contentCs.outlineVariant,
                                                modifier = Modifier.size(20.dp),
                                            )
                                        }
                                    }
                                } else {
                                    val slot = snapshot.slotsByPointId[pointId]
                                    val count = slot?.count ?: 0
                                    val isStacked = count > 1
                                    val isOccupied = count > 0
                                    val isSelected = isOccupied && selectedHudPointId == pointId
                                    val cellStyle = resolveHudAnchorCellStyle(
                                        look = look,
                                        colorScheme = contentCs,
                                        isOccupied = isOccupied,
                                        isStacked = isStacked,
                                        isSelected = isSelected,
                                    )
                                    val shortLabel = hudAnchorShortLabel(pointId)
                                    val countText = when {
                                        isStacked -> stringResource(ViewerResourceBridge.stringResByName("outfits_hud_anchor_stacked", "(%1\$dx)"), count)
                                        isOccupied -> stringResource(UiComponentsR.string.outfits_hud_anchor_count, count)
                                        else -> stringResource(UiComponentsR.string.outfits_hud_anchor_free)
                                    }
                                    ThemedSurface(
                                        onClick = { onSelectHudPoint(pointId) },
                                        enabled = isOccupied,
                                        role = ThemedSurfaceRole.TILE,
                                        containerColor = cellStyle.containerColor,
                                        borderColor = cellStyle.borderColor,
                                        modifier = Modifier
                                            .weight(1f)
                                            .defaultMinSize(minHeight = 56.dp)
                                            .semantics {
                                                selected = isSelected
                                                role = Role.Button
                                                onClick(label = shortLabel, action = null)
                                            }
                                            .then(
                                                if (isOccupied) {
                                                    Modifier.linkpointExpandableState(
                                                        expanded = isSelected,
                                                        expandedStateLabel = expandedStateLabel,
                                                        collapsedStateLabel = collapsedStateLabel,
                                                    )
                                                } else {
                                                    Modifier
                                                },
                                            )
                                            .testTag("hud_anchor_cell_$pointId"),
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .defaultMinSize(minHeight = 56.dp),
                                        ) {
                                            Column(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .padding(cellPadding),
                                                verticalArrangement = Arrangement.SpaceBetween,
                                            ) {
                                                Text(
                                                    text = shortLabel,
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = cellStyle.titleColor,
                                                    maxLines = 2,
                                                    overflow = TextOverflow.Ellipsis,
                                                )
                                                Text(
                                                    text = countText,
                                                    style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                                                    fontWeight = if (isOccupied) FontWeight.SemiBold else FontWeight.Normal,
                                                    color = cellStyle.countColor,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                )
                                            }
                                            if (cellStyle.accentBarColor != null) {
                                                Box(
                                                    modifier = Modifier
                                                        .align(Alignment.BottomCenter)
                                                        .fillMaxWidth()
                                                        .height(3.dp)
                                                        .background(cellStyle.accentBarColor)
                                                        .testTag("hud_anchor_selected_indicator_$pointId"),
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                            repeat(columns - row.size) {
                                Spacer(modifier = Modifier.weight(1f))
                            }
                        }
                    }
                }
            }

            val selectedSlot = selectedHudPointId?.let { snapshot.slotsByPointId[it] }?.takeIf { it.isOccupied }
            if (selectedSlot != null) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = densityTokens.microSpacing)
                        .linkpointPoliteStatus()
                        .testTag("hud_anchor_expanded_${selectedSlot.pointId}"),
                    verticalArrangement = Arrangement.spacedBy(densityTokens.microSpacing),
                ) {
                    SlotPointHeaderRow(slot = selectedSlot)
                    selectedSlot.items.forEach { entry ->
                        SlotItemActionRow(
                            entry = entry,
                            canMutate = canMutate,
                            onMove = { onMoveItemToFreeSlot(entry) },
                            onDetach = { onDetachItem(entry, selectedSlot.pointName.lowercase()) },
                            onInspect = onInspectItem?.let { cb -> { cb(entry) } },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun BodyRegionOccupancyCard(
    region: AttachmentBodyRegion,
    slots: List<AttachmentSlotOccupancy>,
    occupiedSlotCount: Int,
    expanded: Boolean,
    canMutate: Boolean,
    onToggleExpanded: () -> Unit,
    onMoveItemToFreeSlot: (OccupiedAttachmentEntry) -> Unit,
    onDetachItem: (OccupiedAttachmentEntry, pointName: String) -> Unit,
    onInspectItem: ((OccupiedAttachmentEntry) -> Unit)?,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val densityTokens = look.densityTokens
    val cardHorizontalPadding = resolveThemedCardRuleAwareHorizontalPadding(
        look = look,
        defaultHorizontal = densityTokens.cardPadding,
    )
    val regionLabel = bodyRegionLabel(region)
    val occupiedSlots = remember(slots) { slots.filter { it.isOccupied } }

    ThemedSurface(
        role = ThemedSurfaceRole.CARD,
        borderColor = null,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("slot_region_card_${region.name.lowercase()}"),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp)
                    .themedAudioClickable(
                        role = Role.Button,
                        onClickLabel = regionLabel,
                        shape = LocalLinkpointLook.current.tileShape,
                        onClick = onToggleExpanded,
                    )
                    .linkpointExpandableState(
                        expanded = expanded,
                        expandedStateLabel = stringResource(ViewerResourceBridge.stringResByName("a11y_state_expanded", "Expanded")),
                        collapsedStateLabel = stringResource(ViewerResourceBridge.stringResByName("a11y_state_collapsed", "Collapsed")),
                    )
                    .padding(horizontal = cardHorizontalPadding, vertical = densityTokens.rowVerticalPadding)
                    .testTag("slot_region_header_${region.name.lowercase()}"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
                    modifier = Modifier.weight(1f),
                ) {
                    Text(
                        text = regionLabel,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = contentCs.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.linkpointHeading(),
                    )
                    Text(
                        text = stringResource(UiComponentsR.string.outfits_slot_occupied_count, occupiedSlotCount, slots.size),
                        style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                        color = if (occupiedSlotCount > 0) contentCs.primary else contentCs.onSurfaceVariant,
                    )
                }
                Icon(
                    imageVector = if (expanded) LinkpointIcons.Nav.ExpandLess else LinkpointIcons.Nav.ExpandMore,
                    contentDescription = null,
                    tint = contentCs.onSurfaceVariant,
                    modifier = Modifier.size(20.dp),
                )
            }

            if (expanded) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = cardHorizontalPadding, end = cardHorizontalPadding, bottom = densityTokens.cardPadding),
                    verticalArrangement = Arrangement.spacedBy(densityTokens.compactSpacing),
                ) {
                    if (occupiedSlots.isEmpty()) {
                        Text(
                            text = stringResource(UiComponentsR.string.outfits_slot_empty_region_hint),
                            style = MaterialTheme.typography.bodySmall,
                            color = contentCs.onSurfaceVariant,
                        )
                    } else {
                        occupiedSlots.forEach { slot ->
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("slot_point_row_${slot.pointId}"),
                                verticalArrangement = Arrangement.spacedBy(densityTokens.microSpacing),
                            ) {
                                SlotPointHeaderRow(slot = slot)
                                slot.items.forEach { entry ->
                                    SlotItemActionRow(
                                        entry = entry,
                                        canMutate = canMutate,
                                        onMove = { onMoveItemToFreeSlot(entry) },
                                        onDetach = { onDetachItem(entry, slot.pointName.lowercase()) },
                                        onInspect = onInspectItem?.let { cb -> { cb(entry) } },
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun UnknownPointOccupancyCard(
    items: List<OccupiedAttachmentEntry>,
    canMutate: Boolean,
    onMoveItemToFreeSlot: (OccupiedAttachmentEntry) -> Unit,
    onDetachItem: (OccupiedAttachmentEntry) -> Unit,
    onInspectItem: ((OccupiedAttachmentEntry) -> Unit)?,
) {
    val cs = MaterialTheme.colorScheme
    val densityTokens = LocalLinkpointLook.current.densityTokens
    ThemedCard(
        borderColor = null,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("slot_region_card_other"),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(densityTokens.compactSpacing),
        ) {
            Text(
                text = stringResource(UiComponentsR.string.outfits_slot_region_other),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = contentCs.onSurface,
                modifier = Modifier.linkpointHeading(),
            )
            items.forEach { entry ->
                SlotItemActionRow(
                    entry = entry,
                    canMutate = canMutate,
                    onMove = { onMoveItemToFreeSlot(entry) },
                    onDetach = { onDetachItem(entry) },
                    onInspect = onInspectItem?.let { cb -> { cb(entry) } },
                )
            }
        }
    }
}

@Composable
private fun SlotPointHeaderRow(slot: AttachmentSlotOccupancy) {
    val cs = MaterialTheme.colorScheme
    val densityTokens = LocalLinkpointLook.current.densityTokens
    val ctx = LocalContext.current
    val localizedPointName = remember(slot.pointId) {
        attachmentPointLabelUiText(slot.pointId).asString(ctx)
    }
    AdaptiveCompactEntityHeader(
        modifier = Modifier.padding(top = densityTokens.microSpacing),
        title = {
            Text(
                text = localizedPointName,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                color = cs.onSurface,
            )
        },
        trailing =
        if (slot.isStacked) {
            {
                ThemedSurface(
                    role = ThemedSurfaceRole.BADGE,
                    containerColor = cs.themedSubtleContainerTint(ContainerTone.TERTIARY),
                    borderColor = cs.tertiary,
                    modifier = Modifier.testTag("slot_point_stack_badge_${slot.pointId}"),
                ) {
                    val contentCs = MaterialTheme.colorScheme
                    Text(
                        text = stringResource(UiComponentsR.string.outfits_slot_stacked_badge, slot.count),
                        style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                        fontWeight = FontWeight.SemiBold,
                        color = contentCs.tertiary,
                        modifier = Modifier.padding(horizontal = densityTokens.compactSpacing, vertical = 2.dp),
                    )
                }
            }
        } else {
            null
        },
    )
}

@Composable
private fun TemporaryAttachmentBadge(
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val densityTokens = LocalLinkpointLook.current.densityTokens
    ThemedSurface(
        role = ThemedSurfaceRole.BADGE,
        containerColor = cs.themedSubtleContainerTint(ContainerTone.TERTIARY),
        borderColor = cs.tertiary,
        modifier = modifier,
    ) {
        val contentCs = MaterialTheme.colorScheme
        Text(
            text = stringResource(UiComponentsR.string.outfits_slot_temporary_badge),
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.SemiBold,
            color = contentCs.tertiary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = densityTokens.compactSpacing, vertical = 2.dp),
        )
    }
}

@Composable
private fun SlotItemActionRow(
    entry: OccupiedAttachmentEntry,
    canMutate: Boolean,
    onMove: () -> Unit,
    onDetach: () -> Unit,
    onInspect: (() -> Unit)?,
) {
    val cs = MaterialTheme.colorScheme
    val densityTokens = LocalLinkpointLook.current.densityTokens
    val moveLabel = stringResource(UiComponentsR.string.outfits_slot_move_to_free)
    val detachLabel = stringResource(ViewerResourceBridge.stringResByName("social_info_detach", "Detach"))
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = densityTokens.listSpacing)
            .defaultMinSize(minHeight = 48.dp)
            .let { mod ->
                if (onInspect != null) {
                    mod.themedAudioClickable(
                        role = Role.Button,
                        shape = LocalLinkpointLook.current.tileShape,
                        onClick = onInspect,
                    )
                } else {
                    mod
                }
            }
            .testTag("slot_item_row_${entry.itemId}"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(densityTokens.microSpacing),
    ) {
        Row(
            modifier = Modifier.weight(1f),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(densityTokens.compactSpacing),
        ) {
            Text(
                text = entry.name,
                style = MaterialTheme.typography.bodyMedium,
                color = cs.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
            if (entry.isTemporary) {
                TemporaryAttachmentBadge(
                    modifier = Modifier.testTag("slot_item_temp_badge_${entry.itemId}"),
                )
            }
        }
        ThemedEntityIconButton(
            icon = LinkpointIcons.Action.MoveObject,
            actionLabel = moveLabel,
            entityName = entry.name,
            enabled = canMutate && !entry.isTemporary,
            onClick = onMove,
            modifier = Modifier
                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                .testTag("slot_item_move_${entry.itemId}"),
        )
        ThemedEntityIconButton(
            icon = LinkpointIcons.Action.RemoveCircle,
            actionLabel = detachLabel,
            entityName = entry.name,
            enabled = canMutate,
            tint = cs.error,
            onClick = onDetach,
            modifier = Modifier
                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                .testTag("slot_item_detach_${entry.itemId}"),
        )
    }
}

/**
 * Conditional Conflict Resolver bottom sheet shown before transmitting `RezSingleAttachmentFromInv`
 * when [AttachConflictPreview.requiresResolution] is true (either a slot replacement collision
 * or a 38-attachment cap violation).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AttachmentConflictResolverSheet(
    preview: AttachConflictPreview,
    currentSnapshot: AttachmentOccupancySnapshot,
    canMutate: Boolean,
    addStackBlockReason: String? = null,
    replaceBlockReason: String? = null,
    detachBlockReasonForItem: ((UUID, String) -> String?)? = null,
    onDismiss: () -> Unit,
    onAddStack: () -> Unit,
    onPickFreeSlot: () -> Unit,
    onConfirmReplace: () -> Unit,
    onDetachWornItem: (OccupiedAttachmentEntry, pointName: String) -> Unit,
    onRetryAttach: () -> Unit,
) {
    val densityTokens = LocalLinkpointLook.current.densityTokens
    val ctx = LocalContext.current
    val isCapMode = preview.exceedsAttachmentCap
    val nowUnderCap = currentSnapshot.totalWorn < preview.maxAttachments
    val pointLabel = remember(preview.targetPointId, preview.targetPointName) {
        if (preview.targetPointId > 0) {
            attachmentPointLabelUiText(preview.targetPointId).asString(ctx)
        } else {
            preview.targetPointName.orEmpty()
        }
    }

    val title = if (isCapMode) {
        stringResource(UiComponentsR.string.conflict_resolver_cap_title, currentSnapshot.totalWorn, preview.maxAttachments)
    } else {
        stringResource(UiComponentsR.string.conflict_resolver_slot_title, pointLabel)
    }
    val subtitle = if (isCapMode) {
        if (nowUnderCap) {
            stringResource(
                UiComponentsR.string.conflict_resolver_cap_ready_subtitle,
                currentSnapshot.totalWorn,
                preview.maxAttachments,
                preview.item.name,
            )
        } else {
            stringResource(
                UiComponentsR.string.conflict_resolver_cap_subtitle,
                preview.maxAttachments,
                preview.item.name,
            )
        }
    } else {
        pluralStringResource(
            UiComponentsR.plurals.conflict_resolver_slot_subtitle,
            preview.displacedItems.size,
            preview.item.name,
            preview.displacedItems.size,
            pointLabel,
        )
    }

    val retryBlockReason = if (preview.add) addStackBlockReason else replaceBlockReason

    ThemedBottomSheet(
        onDismissRequest = onDismiss,
        title = title,
        subtitle = subtitle,
        scrollableBody = false,
        compactBodyHeaderReserve = if (isCapMode) {
            if (retryBlockReason != null) 220.dp else 160.dp
        } else {
            0.dp
        },
        modifier = Modifier.testTag("attachment_conflict_resolver_sheet"),
        archetype = AdaptiveSheetArchetype.CONTENT_READER,
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .then(
                    if (!isCapMode) {
                        Modifier.compactChromeAdaptiveVerticalScroll(columnScope = this)
                    } else {
                        Modifier
                    },
                )
                .padding(horizontal = LocalLinkpointDensity.current.screenPadding)
                .padding(bottom = LocalLinkpointDensity.current.sectionSpacing),
            verticalArrangement = Arrangement.spacedBy(densityTokens.sectionSpacing),
        ) {
            if (!isCapMode) {
                // Slot conflict mode: amber-tinted list of displaced items + 3 stacked 48dp actions
                ThemedSurface(
                    role = ThemedSurfaceRole.TILE,
                    containerColor = contentCs.themedSubtleContainerTint(ContainerTone.TERTIARY),
                    borderColor = contentCs.tertiary,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("conflict_displaced_items_box"),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = densityTokens.cardPadding, vertical = densityTokens.rowVerticalPadding),
                        verticalArrangement = Arrangement.spacedBy(densityTokens.compactSpacing),
                    ) {
                        preview.displacedItems.forEach { displaced ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
                            ) {
                                Icon(
                                    imageVector = LinkpointIcons.Avatar.Outfit,
                                    contentDescription = null,
                                    tint = contentCs.tertiary,
                                    modifier = Modifier.size(16.dp),
                                )
                                Text(
                                    text = displaced.name,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = contentCs.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f, fill = false),
                                )
                                if (displaced.isTemporary) {
                                    TemporaryAttachmentBadge(
                                        modifier = Modifier.testTag("conflict_displaced_temp_badge_${displaced.itemId}"),
                                    )
                                }
                            }
                        }
                    }
                }

                if (preview.displacedItems.any { it.isTemporary }) {
                    ThemedInlineStatusBanner(
                        message = stringResource(UiComponentsR.string.conflict_resolver_temp_destroy_warning),
                        tone = StatusBadgeTone.WARNING,
                        modifier = Modifier.testTag("conflict_temp_destroy_warning"),
                    )
                }

                Column(verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing)) {
                    val canAddStack = canMutate && preview.canStackWithinCap && addStackBlockReason == null
                    ThemedButton(
                        onClick = onAddStack,
                        enabled = canAddStack,
                        variant = ThemedButtonVariant.PRIMARY,
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("conflict_action_add_stack"),
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.Layout.Layers,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Text(
                            text = stringResource(
                                UiComponentsR.string.conflict_resolver_action_add_stack,
                                preview.stackedProjectedCount,
                                preview.maxAttachments,
                            ),
                            modifier = Modifier.padding(start = densityTokens.compactSpacing),
                        )
                    }
                    if (addStackBlockReason != null) {
                        ThemedInlineStatusBanner(
                            message = addStackBlockReason,
                            tone = StatusBadgeTone.ERROR,
                            modifier = Modifier.testTag("conflict_action_add_stack_block_reason"),
                        )
                    }

                    ThemedButton(
                        onClick = onPickFreeSlot,
                        enabled = canMutate,
                        variant = ThemedButtonVariant.TONAL,
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("conflict_action_pick_free_slot"),
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.Action.MoveObject,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Text(
                            text = stringResource(UiComponentsR.string.conflict_resolver_action_pick_free_slot),
                            modifier = Modifier.padding(start = densityTokens.compactSpacing),
                        )
                    }

                    val canReplace = canMutate && replaceBlockReason == null
                    ThemedButton(
                        onClick = onConfirmReplace,
                        enabled = canReplace,
                        variant = ThemedButtonVariant.OUTLINED,
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("conflict_action_replace"),
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.Action.ClearList,
                            contentDescription = null,
                            tint = if (canReplace) contentCs.error else contentCs.onSurfaceVariant,
                            modifier = Modifier.size(18.dp),
                        )
                        Text(
                            text = pluralStringResource(
                                UiComponentsR.plurals.conflict_resolver_action_replace_items,
                                preview.displacedItems.size,
                                preview.displacedItems.size,
                            ),
                            color = if (canReplace) contentCs.error else contentCs.onSurfaceVariant,
                            modifier = Modifier.padding(start = densityTokens.compactSpacing),
                        )
                    }
                    if (replaceBlockReason != null) {
                        ThemedInlineStatusBanner(
                            message = replaceBlockReason,
                            tone = StatusBadgeTone.ERROR,
                            modifier = Modifier.testTag("conflict_action_replace_block_reason"),
                        )
                    }
                }
            } else {
                // 38-item cap recovery mode
                AttachmentBudgetMeter(
                    wornCount = currentSnapshot.totalWorn,
                    maxCount = preview.maxAttachments,
                )

                ThemedButton(
                    onClick = onRetryAttach,
                    enabled = canMutate && nowUnderCap && retryBlockReason == null,
                    variant = ThemedButtonVariant.PRIMARY,
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("conflict_action_retry_attach"),
                ) {
                    Text(stringResource(UiComponentsR.string.conflict_resolver_action_retry_attach, preview.item.name))
                }
                if (retryBlockReason != null) {
                    ThemedInlineStatusBanner(
                        message = retryBlockReason,
                        tone = StatusBadgeTone.ERROR,
                        modifier = Modifier.testTag("conflict_action_retry_attach_block_reason"),
                    )
                }

                val wornPairs = remember(currentSnapshot) {
                    buildList<Pair<OccupiedAttachmentEntry, String>> {
                        currentSnapshot.slots.forEach { slot ->
                            slot.items.forEach { entry ->
                                val _ = add(entry to slot.pointName)
                            }
                        }
                        currentSnapshot.unknownPointItems.forEach { entry ->
                            val _ = add(entry to "")
                        }
                    }
                }

                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .adaptiveSheetListHeight(columnScope = this, phoneMaxHeight = 260.dp)
                        .testTag("conflict_cap_detach_list"),
                    verticalArrangement = Arrangement.spacedBy(densityTokens.microSpacing),
                ) {
                    items(wornPairs, key = { (entry, ptName) -> "${entry.itemId}_$ptName" }) { (entry, ptName) ->
                        val lockReason = detachBlockReasonForItem?.invoke(entry.itemId, ptName.lowercase())
                        val rowCanDetach = canMutate && lockReason == null
                        SafeListItem(
                            headlineContent = {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(densityTokens.compactSpacing),
                                ) {
                                    Text(
                                        text = entry.name,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f, fill = false),
                                    )
                                    if (entry.isTemporary) {
                                        TemporaryAttachmentBadge(
                                            modifier = Modifier.testTag("conflict_cap_temp_badge_${entry.itemId}"),
                                        )
                                    }
                                }
                            },
                            supportingContent = {
                                Text(
                                    text = lockReason ?: ptName.ifBlank { stringResource(UiComponentsR.string.outfits_slot_region_other) },
                                    color = if (lockReason != null) contentCs.error else contentCs.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            },
                            trailingContent = {
                                ThemedChip(
                                    label = stringResource(ViewerResourceBridge.stringResByName("social_info_detach", "Detach")),
                                    icon = LinkpointIcons.Action.Decrease,
                                    enabled = rowCanDetach,
                                    accessibilityLabel = AccessibleControlsDefaults.formatEntityActionLabel(
                                        stringResource(ViewerResourceBridge.stringResByName("social_info_detach", "Detach")),
                                        entry.name,
                                    ),
                                    onClick = { onDetachWornItem(entry, ptName.lowercase()) },
                                    modifier = Modifier
                                        .defaultMinSize(minHeight = 48.dp)
                                        .testTag("conflict_cap_detach_${entry.itemId}"),
                                )
                            },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .themedEnabledState(rowCanDetach),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun bodyRegionLabel(region: AttachmentBodyRegion): String = when (region) {
    AttachmentBodyRegion.HEAD -> stringResource(UiComponentsR.string.outfits_slot_region_head)
    AttachmentBodyRegion.TORSO -> stringResource(ViewerResourceBridge.stringResByName("outfits_slot_region_torso", "Torso"))
    AttachmentBodyRegion.ARMS_AND_HANDS -> stringResource(UiComponentsR.string.outfits_slot_region_arms_hands)
    AttachmentBodyRegion.LEGS_AND_FEET -> stringResource(UiComponentsR.string.outfits_slot_region_legs_feet)
    AttachmentBodyRegion.EXTRA -> stringResource(UiComponentsR.string.outfits_slot_region_extra)
    AttachmentBodyRegion.HUD -> stringResource(ViewerResourceBridge.stringResByName("settings_outfits_hud_badge", "HUD"))
}

@Composable
private fun hudAnchorShortLabel(pointId: Int): String = when (pointId) {
    AttachmentPoint.HUD_TOP_LEFT -> stringResource(UiComponentsR.string.outfits_hud_short_top_left)
    AttachmentPoint.HUD_TOP -> stringResource(UiComponentsR.string.outfits_hud_short_top)
    AttachmentPoint.HUD_TOP_RIGHT -> stringResource(UiComponentsR.string.outfits_hud_short_top_right)
    AttachmentPoint.HUD_CENTER -> stringResource(UiComponentsR.string.outfits_hud_short_center)
    AttachmentPoint.HUD_CENTER_2 -> stringResource(UiComponentsR.string.outfits_hud_short_center_2)
    AttachmentPoint.HUD_BOTTOM_LEFT -> stringResource(UiComponentsR.string.outfits_hud_short_bottom_left)
    AttachmentPoint.HUD_BOTTOM -> stringResource(UiComponentsR.string.outfits_hud_short_bottom)
    AttachmentPoint.HUD_BOTTOM_RIGHT -> stringResource(UiComponentsR.string.outfits_hud_short_bottom_right)
    else -> attachmentPointLabelUiText(pointId).asString()
}
