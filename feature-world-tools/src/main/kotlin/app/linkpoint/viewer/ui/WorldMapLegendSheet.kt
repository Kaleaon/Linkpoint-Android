package app.linkpoint.viewer.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.linkpoint.core.net.MapItemType
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.AdaptiveSheetArchetype
import app.linkpoint.viewer.ui.components.ThemedBottomSheet
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedCheckboxRow
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

/** Persisted World Map overlay layer visibility state. */
@Immutable
data class WorldMapOverlayLayers(
    val showPeople: Boolean = true,
    val showInfohubs: Boolean = true,
    val showLandForSale: Boolean = true,
    val showGeneralEvents: Boolean = true,
    val showModerateEvents: Boolean = true,
    val showAdultEvents: Boolean = false,
    val showPhotoMemories: Boolean = true,
    val showVisitedRegions: Boolean = true,
    val showActiveRoute: Boolean = true,
) {
    fun activeMapItemTypes(): List<Int> = MapItemType.activeItemTypesForLayers(
        showPeople = showPeople,
        showInfohubs = showInfohubs,
        showLandForSale = showLandForSale,
        showGeneralEvents = showGeneralEvents,
        showModerateEvents = showModerateEvents,
        showAdultEvents = showAdultEvents,
    )

    fun isItemTypeVisible(itemType: Int): Boolean = when (itemType) {
        MapItemType.AGENT_LOCATIONS -> showPeople
        MapItemType.TELEHUB, MapItemType.INFOHUB -> showInfohubs
        MapItemType.LAND_FOR_SALE, MapItemType.LAND_FOR_SALE_OLD, MapItemType.ADULT_LAND_FOR_SALE -> showLandForSale
        MapItemType.PG_EVENT -> showGeneralEvents
        MapItemType.MATURE_EVENT -> showModerateEvents
        MapItemType.ADULT_EVENT -> showAdultEvents
        else -> true
    }

    companion object {
        val DEFAULT = WorldMapOverlayLayers()

        fun fromPrefs(prefs: Prefs): WorldMapOverlayLayers = WorldMapOverlayLayers(
            showPeople = prefs.worldMapShowPeople,
            showInfohubs = prefs.worldMapShowInfohubs,
            showLandForSale = prefs.worldMapShowLandForSale,
            showGeneralEvents = prefs.worldMapShowGeneralEvents,
            showModerateEvents = prefs.worldMapShowModerateEvents,
            showAdultEvents = prefs.worldMapShowAdultEvents,
            showPhotoMemories = prefs.worldMapShowPhotoMemories,
            showVisitedRegions = prefs.worldMapShowVisitedRegions,
            showActiveRoute = prefs.worldMapShowActiveRoute,
        )

        fun saveToPrefs(prefs: Prefs, layers: WorldMapOverlayLayers) {
            prefs.worldMapShowPeople = layers.showPeople
            prefs.worldMapShowInfohubs = layers.showInfohubs
            prefs.worldMapShowLandForSale = layers.showLandForSale
            prefs.worldMapShowGeneralEvents = layers.showGeneralEvents
            prefs.worldMapShowModerateEvents = layers.showModerateEvents
            prefs.worldMapShowAdultEvents = layers.showAdultEvents
            prefs.worldMapShowPhotoMemories = layers.showPhotoMemories
            prefs.worldMapShowVisitedRegions = layers.showVisitedRegions
            prefs.worldMapShowActiveRoute = layers.showActiveRoute
        }
    }
}

/** Distinct marker shapes shared by the World Map canvas overlay and legend swatches. */
enum class WorldMapPinShape {
    CIRCLE,
    DIAMOND,
    SQUARE,
    TRIANGLE,
    STAR,
}

/** Semantic pin colors for each World Map overlay category. */
@Immutable
data class WorldMapPinPalette(
    val people: Color,
    val infohub: Color,
    val landForSale: Color,
    val generalEvent: Color,
    val moderateEvent: Color,
    val adultEvent: Color,
    val photoMemory: Color,
    val visitedRegion: Color,
    val activeRoute: Color,
    val halo: Color,
)

@Composable
fun rememberWorldMapPinPalette(): WorldMapPinPalette {
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    return WorldMapPinPalette(
        people = lp.ok,
        infohub = lp.info,
        landForSale = lp.warn,
        generalEvent = cs.primary,
        moderateEvent = cs.tertiary,
        adultEvent = cs.error,
        photoMemory = cs.secondary,
        visitedRegion = lp.warn,
        activeRoute = cs.primary,
        halo = cs.surface,
    )
}

/** Draws a category-distinct World Map marker with a contrasting halo. */
fun DrawScope.drawWorldMapPin(
    center: Offset,
    shape: WorldMapPinShape,
    fillColor: Color,
    haloColor: Color,
    radius: Float,
) {
    val haloRadius = radius + 1.8f
    when (shape) {
        WorldMapPinShape.CIRCLE -> {
            drawCircle(haloColor, radius = haloRadius, center = center)
            drawCircle(fillColor, radius = radius, center = center)
        }

        WorldMapPinShape.DIAMOND -> {
            drawPath(diamondPath(center, haloRadius), color = haloColor)
            drawPath(diamondPath(center, radius), color = fillColor)
        }

        WorldMapPinShape.SQUARE -> {
            drawRect(
                color = haloColor,
                topLeft = Offset(center.x - haloRadius, center.y - haloRadius),
                size = Size(haloRadius * 2f, haloRadius * 2f),
            )
            drawRect(
                color = fillColor,
                topLeft = Offset(center.x - radius, center.y - radius),
                size = Size(radius * 2f, radius * 2f),
            )
        }

        WorldMapPinShape.TRIANGLE -> {
            drawPath(trianglePath(center, haloRadius), color = haloColor)
            drawPath(trianglePath(center, radius), color = fillColor)
        }

        WorldMapPinShape.STAR -> {
            drawPath(starPath(center, haloRadius), color = haloColor)
            drawPath(starPath(center, radius), color = fillColor)
        }
    }
}

private fun starPath(center: Offset, outerRadius: Float): Path = Path().apply {
    val innerRadius = outerRadius * 0.48f
    val points = 5
    for (i in 0 until points * 2) {
        val r = if (i % 2 == 0) outerRadius else innerRadius
        val angle = -PI / 2.0 + i * PI / points
        val x = center.x + (cos(angle) * r).toFloat()
        val y = center.y + (sin(angle) * r).toFloat()
        if (i == 0) moveTo(x, y) else lineTo(x, y)
    }
    close()
}

private fun diamondPath(center: Offset, radius: Float): Path = Path().apply {
    moveTo(center.x, center.y - radius)
    lineTo(center.x + radius, center.y)
    lineTo(center.x, center.y + radius)
    lineTo(center.x - radius, center.y)
    close()
}

private fun trianglePath(center: Offset, radius: Float): Path = Path().apply {
    moveTo(center.x, center.y - radius)
    lineTo(center.x + radius, center.y + radius * 0.85f)
    lineTo(center.x - radius, center.y + radius * 0.85f)
    close()
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WorldMapLegendSheet(
    layers: WorldMapOverlayLayers,
    onUpdateLayers: ((WorldMapOverlayLayers) -> WorldMapOverlayLayers) -> Unit,
    onReset: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val cs = MaterialTheme.colorScheme
    val palette = rememberWorldMapPinPalette()
    val title = stringResource(ViewerResourceBridge.stringResByName("world_map_legend_title", "Map Legend & Layers"))

    ThemedBottomSheet(
        onDismissRequest = onDismiss,
        title = title,
        sheetState = sheetState,
        paneTitleText = title,
        scrollableBody = true,
        compactHeightScrollAdaptive = false,
        headerActions = {
            ThemedButton(
                onClick = onReset,
                variant = ThemedButtonVariant.OUTLINED,
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag("world_map_legend_reset"),
            ) {
                Text(stringResource(ViewerResourceBridge.stringResByName("world_map_legend_reset", "Reset")))
            }
        },
        modifier = modifier.testTag("world_map_legend_sheet"),
        archetype = AdaptiveSheetArchetype.WORLD_HUD_DRAWER,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = LocalLinkpointDensity.current.menuItemVerticalPadding),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
        ) {
            WorldMapLegendToggleRow(
                label = stringResource(FeatureWorldToolsR.string.world_map_legend_layer_people),
                shape = WorldMapPinShape.CIRCLE,
                fillColor = palette.people,
                haloColor = palette.halo,
                checked = layers.showPeople,
                onCheckedChange = { checked -> onUpdateLayers { it.copy(showPeople = checked) } },
                testTag = "world_map_legend_toggle_people",
            )
            WorldMapLegendToggleRow(
                label = stringResource(FeatureWorldToolsR.string.world_map_legend_layer_infohubs),
                shape = WorldMapPinShape.DIAMOND,
                fillColor = palette.infohub,
                haloColor = palette.halo,
                checked = layers.showInfohubs,
                onCheckedChange = { checked -> onUpdateLayers { it.copy(showInfohubs = checked) } },
                testTag = "world_map_legend_toggle_infohubs",
            )
            WorldMapLegendToggleRow(
                label = stringResource(FeatureWorldToolsR.string.world_map_legend_layer_land_for_sale),
                shape = WorldMapPinShape.SQUARE,
                fillColor = palette.landForSale,
                haloColor = palette.halo,
                checked = layers.showLandForSale,
                onCheckedChange = { checked -> onUpdateLayers { it.copy(showLandForSale = checked) } },
                testTag = "world_map_legend_toggle_land_for_sale",
            )
            WorldMapLegendToggleRow(
                label = stringResource(FeatureWorldToolsR.string.world_map_legend_layer_general_events),
                shape = WorldMapPinShape.TRIANGLE,
                fillColor = palette.generalEvent,
                haloColor = palette.halo,
                checked = layers.showGeneralEvents,
                onCheckedChange = { checked -> onUpdateLayers { it.copy(showGeneralEvents = checked) } },
                testTag = "world_map_legend_toggle_general_events",
            )
            WorldMapLegendToggleRow(
                label = stringResource(FeatureWorldToolsR.string.world_map_legend_layer_moderate_events),
                shape = WorldMapPinShape.TRIANGLE,
                fillColor = palette.moderateEvent,
                haloColor = palette.halo,
                checked = layers.showModerateEvents,
                onCheckedChange = { checked -> onUpdateLayers { it.copy(showModerateEvents = checked) } },
                testTag = "world_map_legend_toggle_moderate_events",
            )
            WorldMapLegendToggleRow(
                label = stringResource(FeatureWorldToolsR.string.world_map_legend_layer_adult_events),
                shape = WorldMapPinShape.TRIANGLE,
                fillColor = palette.adultEvent,
                haloColor = palette.halo,
                checked = layers.showAdultEvents,
                onCheckedChange = { checked -> onUpdateLayers { it.copy(showAdultEvents = checked) } },
                testTag = "world_map_legend_toggle_adult_events",
            )
            WorldMapLegendToggleRow(
                label = stringResource(FeatureWorldToolsR.string.world_map_legend_layer_photo_memories),
                shape = WorldMapPinShape.STAR,
                fillColor = palette.photoMemory,
                haloColor = palette.halo,
                checked = layers.showPhotoMemories,
                onCheckedChange = { checked -> onUpdateLayers { it.copy(showPhotoMemories = checked) } },
                testTag = "world_map_legend_toggle_photo_memories",
            )
            WorldMapLegendToggleRow(
                label = stringResource(FeatureWorldToolsR.string.world_map_legend_layer_visited_regions),
                shape = WorldMapPinShape.SQUARE,
                fillColor = palette.visitedRegion,
                haloColor = palette.halo,
                checked = layers.showVisitedRegions,
                onCheckedChange = { checked -> onUpdateLayers { it.copy(showVisitedRegions = checked) } },
                testTag = "world_map_legend_toggle_visited_regions",
            )
            WorldMapLegendToggleRow(
                label = stringResource(FeatureWorldToolsR.string.world_map_legend_layer_active_route),
                shape = WorldMapPinShape.DIAMOND,
                fillColor = palette.activeRoute,
                haloColor = palette.halo,
                checked = layers.showActiveRoute,
                onCheckedChange = { checked -> onUpdateLayers { it.copy(showActiveRoute = checked) } },
                testTag = "world_map_legend_toggle_active_route",
            )

            Spacer(Modifier.height(LocalLinkpointDensity.current.listSpacing))
        }
    }
}

@Composable
private fun WorldMapLegendToggleRow(
    label: String,
    shape: WorldMapPinShape,
    fillColor: Color,
    haloColor: Color,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    testTag: String,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 48.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Canvas(
            modifier = Modifier
                .size(24.dp)
                .testTag("${testTag}_swatch"),
        ) {
            drawWorldMapPin(
                center = Offset(size.width / 2f, size.height / 2f),
                shape = shape,
                fillColor = fillColor,
                haloColor = haloColor,
                radius = 7.dp.toPx(),
            )
        }
        Spacer(Modifier.width(LocalLinkpointDensity.current.itemSpacing))
        ThemedCheckboxRow(
            title = label,
            checked = checked,
            onCheckedChange = onCheckedChange,
            modifier = Modifier
                .weight(1f)
                .testTag(testTag),
        )
    }
}
