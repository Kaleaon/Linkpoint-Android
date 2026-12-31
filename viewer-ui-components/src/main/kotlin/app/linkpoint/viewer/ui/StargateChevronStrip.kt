package app.linkpoint.viewer.ui

import androidx.annotation.StringRes
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LocalHighContrastEnabled
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LocalLinkpointMotion
import app.linkpoint.viewer.ui.components.StargateChevronSegmentCache
import app.linkpoint.viewer.ui.components.stargateTacticalColors
import app.linkpoint.viewer.ui.components.viewerStringResource

/**
 * Exhaustive 7-sector SGC chevron mapping for all 13 [NavDestination] entries in `StargateCommandShell`.
 */
enum class StargateChevronSector(
    val chevronIndex: Int,
    private val labelResName: String,
    private val labelFallback: String,
) {
    COMMS(chevronIndex = 0, labelResName = "shell_stargate_sector_comms", labelFallback = "COMMS"),
    CONTACTS(chevronIndex = 1, labelResName = "shell_stargate_sector_contacts", labelFallback = "CONTACTS"),
    CARTOGRAPHY(chevronIndex = 2, labelResName = "shell_stargate_sector_cartography", labelFallback = "CARTOGRAPHY"),
    GATE_ROOM(chevronIndex = 3, labelResName = "shell_stargate_sector_gate_room", labelFallback = "GATE ROOM"),
    ARMORY(chevronIndex = 4, labelResName = "shell_stargate_sector_armory", labelFallback = "ARMORY"),
    OPERATIONS(chevronIndex = 5, labelResName = "shell_stargate_sector_operations", labelFallback = "OPERATIONS"),
    COMMAND(chevronIndex = 6, labelResName = "shell_stargate_sector_command", labelFallback = "COMMAND"),
    ;

    @get:StringRes
    val labelRes: Int
        get() = ViewerResourceBridge.stringResByName(labelResName, labelFallback)

    val chevronNumber: Int
        get() = chevronIndex + 1

    companion object {
        const val CHEVRON_COUNT: Int = 7

        fun forDestination(destination: NavDestination): StargateChevronSector = when (destination) {
            NavDestination.CHAT -> COMMS
            NavDestination.FRIENDS, NavDestination.RADAR, NavDestination.GROUPS -> CONTACTS
            NavDestination.MAP, NavDestination.PARCEL -> CARTOGRAPHY
            NavDestination.WORLD -> GATE_ROOM
            NavDestination.INVENTORY, NavDestination.OUTFITS -> ARMORY
            NavDestination.OBJECTS, NavDestination.TRANSACTIONS -> OPERATIONS
            NavDestination.MUTE_LIST, NavDestination.MORE -> COMMAND
        }
    }
}

@Immutable
data class StargateChevronStripColors(
    val active: Color,
    val engaged: Color,
    val idle: Color,
    val activeHighlight: Color,
    val engagedHighlight: Color,
)

fun resolveStargateChevronStripColors(
    colorScheme: ColorScheme,
    surfaceBackground: Color = colorScheme.surfaceContainerLow,
    highContrast: Boolean,
): StargateChevronStripColors {
    val bg = surfaceBackground.copy(alpha = 1f)
    val chromeFloor = ColorContrast.chromeFloor(highContrast)
    val tactical = stargateTacticalColors(
        colorScheme = colorScheme,
        surfaceBackground = bg,
        highContrast = highContrast,
    )
    val activeHighlight = ColorContrast.bestOnColor(
        container = tactical.chevronActive,
        preferred = colorScheme.onPrimary,
        alternate = colorScheme.onSurface,
        minRatio = chromeFloor,
    )
    val engagedHighlight = ColorContrast.bestOnColor(
        container = tactical.chevronIdle,
        preferred = colorScheme.onPrimary,
        alternate = colorScheme.onSurface,
        minRatio = chromeFloor,
    )
    return StargateChevronStripColors(
        active = tactical.chevronActive,
        engaged = tactical.chevronIdle,
        idle = tactical.chevronUnengaged,
        activeHighlight = activeHighlight,
        engagedHighlight = engagedHighlight,
    )
}

private val STARGATE_CHEVRON_NARROW_WIDTH_THRESHOLD: Dp = 140.dp
private val STARGATE_CHEVRON_FULL_PREFERRED_GAP: Dp = 6.dp
private const val STARGATE_CHEVRON_NARROW_MIN_GAP_DP: Float = 2f
private const val STARGATE_CHEVRON_NARROW_MAX_GAP_DP: Float = 3f
private const val STARGATE_CHEVRON_TIP_MAX_WIDTH_RATIO: Float = 0.22f
private const val STARGATE_CHEVRON_TIP_MAX_HEIGHT_RATIO: Float = 0.4f

fun resolveStargateChevronPreferredGapDp(totalWidthDp: Dp): Dp {
    val safeWidthDp = totalWidthDp.coerceAtLeast(0.dp)
    if (safeWidthDp >= STARGATE_CHEVRON_NARROW_WIDTH_THRESHOLD) {
        return STARGATE_CHEVRON_FULL_PREFERRED_GAP
    }
    val scaledGapDp = (safeWidthDp.value / STARGATE_CHEVRON_NARROW_WIDTH_THRESHOLD.value) *
        STARGATE_CHEVRON_NARROW_MAX_GAP_DP
    return scaledGapDp.coerceIn(
        STARGATE_CHEVRON_NARROW_MIN_GAP_DP,
        STARGATE_CHEVRON_NARROW_MAX_GAP_DP,
    ).dp
}

fun resolveStargateChevronTipPx(
    segmentWidthPx: Float,
    stripHeightPx: Float,
    maxTipPx: Float,
): Float = minOf(
    maxTipPx.coerceAtLeast(0f),
    segmentWidthPx.coerceAtLeast(0f) * STARGATE_CHEVRON_TIP_MAX_WIDTH_RATIO,
    stripHeightPx.coerceAtLeast(0f) * STARGATE_CHEVRON_TIP_MAX_HEIGHT_RATIO,
)

@Composable
fun StargateChevronStrip(
    activeSector: StargateChevronSector,
    destinationLabel: String,
    modifier: Modifier = Modifier,
    onEngagementSnapshot: ((List<Float>) -> Unit)? = null,
    surfaceBackground: Color = MaterialTheme.colorScheme.surfaceContainerLow,
    highContrast: Boolean = LocalHighContrastEnabled.current || LocalLinkpointLook.current.highContrast,
) {
    val cs = MaterialTheme.colorScheme
    val stripColors = resolveStargateChevronStripColors(
        colorScheme = cs,
        surfaceBackground = surfaceBackground,
        highContrast = highContrast,
    )
    val motion = LocalLinkpointMotion.current
    val sectorLabel = stringResource(activeSector.labelRes)
    val stripStateDescription = viewerStringResource(
        "shell_stargate_chevron_strip_state",
        "Chevron %1\$d of %2\$d locked: %3\$s (%4\$s)",
        activeSector.chevronNumber,
        StargateChevronSector.CHEVRON_COUNT,
        sectorLabel,
        destinationLabel,
    )
    val activeChevron = activeSector.chevronIndex
    val colorSpec = remember(motion) {
        if (motion.isMotionCollapsed) snap<Color>() else motion.toggleSlideSpec<Color>()
    }
    val floatSpec = remember(motion) {
        if (motion.isMotionCollapsed) snap<Float>() else motion.toggleSlideSpec<Float>()
    }
    val chevronColors = List(StargateChevronSector.CHEVRON_COUNT) { index ->
        val targetColor = when {
            index == activeChevron -> stripColors.active
            index < activeChevron -> stripColors.engaged
            else -> stripColors.idle
        }
        val animatedColor by animateColorAsState(
            targetValue = targetColor,
            animationSpec = colorSpec,
            label = "stargateChevronColor_$index",
        )
        if (motion.isMotionCollapsed) targetColor else animatedColor
    }
    val chevronProgress = List(StargateChevronSector.CHEVRON_COUNT) { index ->
        val targetProgress = when {
            index == activeChevron -> 1f
            index < activeChevron -> 0.65f
            else -> 0f
        }
        val animatedProgress by animateFloatAsState(
            targetValue = targetProgress,
            animationSpec = floatSpec,
            label = "stargateChevronEngagement_$index",
        )
        if (motion.isMotionCollapsed) targetProgress else animatedProgress
    }
    if (onEngagementSnapshot != null) {
        SideEffect {
            onEngagementSnapshot(chevronProgress)
        }
    }
    val chevronPath = remember { Path() }
    val segmentCache = remember { StargateChevronSegmentCache() }
    Box(
        modifier = modifier
            .defaultMinSize(minHeight = 10.dp)
            .clipToBounds()
            .testTag("stargate_chevron_strip")
            .semantics {
                stateDescription = stripStateDescription
            },
    ) {
        Canvas(modifier = Modifier.matchParentSize()) {
            val count = StargateChevronSector.CHEVRON_COUNT
            if (count <= 0 || size.width <= 0f || size.height <= 0f) return@Canvas
            val preferredGapPx = resolveStargateChevronPreferredGapDp(size.width.toDp()).toPx()
            val segments = segmentCache.getOrCompute(
                totalWidth = size.width,
                count = count,
                preferredGapPx = preferredGapPx,
                isRtl = layoutDirection == LayoutDirection.Rtl,
            )
            if (segments.isEmpty()) return@Canvas
            val maxTipPx = 4.dp.toPx()
            for (segment in segments) {
                val i = segment.logicalIndex
                val left = segment.left
                val segWidth = segment.width
                val color = chevronColors[i]
                val progress = chevronProgress[i].coerceIn(0f, 1f)
                val tip = resolveStargateChevronTipPx(
                    segmentWidthPx = segWidth,
                    stripHeightPx = size.height,
                    maxTipPx = maxTipPx,
                )
                chevronPath.rewind()
                chevronPath.moveTo(left + tip, 0f)
                chevronPath.lineTo(left + segWidth - tip, 0f)
                chevronPath.lineTo(left + segWidth, size.height)
                chevronPath.lineTo(left, size.height)
                chevronPath.close()
                drawPath(path = chevronPath, color = color)
                if (progress > 0.01f) {
                    val availableSpan = (segWidth - tip * 2f).coerceAtLeast(0f)
                    val insetSpan = availableSpan * progress
                    val highlightLeft = left + tip + (availableSpan - insetSpan) * 0.5f
                    val highlightHeight = (size.height * 0.28f).coerceIn(0f, size.height)
                    if (insetSpan > 0f && highlightHeight > 0f) {
                        val highlightBase = if (i == activeChevron) {
                            stripColors.activeHighlight
                        } else {
                            stripColors.engagedHighlight
                        }
                        drawRect(
                            color = highlightBase.copy(alpha = 0.35f * progress),
                            topLeft = Offset(highlightLeft, 0f),
                            size = Size(insetSpan, highlightHeight),
                        )
                    }
                }
            }
        }
    }
}
