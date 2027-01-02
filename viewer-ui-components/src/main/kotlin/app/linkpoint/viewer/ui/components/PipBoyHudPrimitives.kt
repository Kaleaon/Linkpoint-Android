package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.rememberEffectiveHighContrast
import app.linkpoint.viewer.ui.JoystickContrastColors
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Shared phosphor terrain scrim overlay placed above map terrain tiles and below live radar/pin
 * layers. Renders nothing when the resolved scrim color is fully transparent.
 */
@Composable
fun PipBoyMapTerrainScrimOverlay(
    isPipBoy: Boolean,
    background: Color,
    modifier: Modifier = Modifier,
    defaultScrimColor: Color = Color.Transparent,
    isLight: Boolean = ColorContrast.relativeLuminance(background) > 0.35,
    testTagValue: String? = null,
) {
    val scrimColor = pipBoyMapTerrainScrimColor(
        isPipBoy = isPipBoy,
        background = background,
        defaultScrimColor = defaultScrimColor,
        isLight = isLight,
    )
    if (scrimColor.alpha <= 0f) return
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(scrimColor)
            .then(if (testTagValue != null) Modifier.testTag(testTagValue) else Modifier),
    )
}

/**
 * Draws the shared Pip-Boy CRT scope overlay centered on the map canvas when [isPipBoy] is active.
 * Delegates to [drawPipBoyRadarScope] with zero per-frame allocations.
 */
fun DrawScope.drawPipBoyMapScopeOverlay(
    isPipBoy: Boolean,
    primary: Color,
    reticleStroke: Color,
    crosshairColor: Color = reticleStroke.copy(alpha = PIP_BOY_CROSSHAIR_ALPHA),
    haloColor: Color = Color.Transparent,
    radiusFraction: Float = 0.46f,
) {
    if (!isPipBoy) return
    drawPipBoyRadarScope(
        scopeCenter = Offset(size.width * 0.5f, size.height * 0.5f),
        outerRadius = minOf(size.width, size.height) * radiusFraction,
        primary = primary,
        reticleStroke = reticleStroke,
        crosshairColor = crosshairColor,
        haloColor = haloColor,
    )
}

/**
 * Resolves a WCAG 2.1 contrast-verified (`>= 3.0:1` standard, `>= 4.5:1` High Contrast) phosphor
 * accent color for Pip-Boy tactical panel brackets, dividers, and header telemetry rules over
 * [surfaceBackground].
 */
fun resolvePipBoyTacticalAccentColor(
    accentColor: Color,
    surfaceBackground: Color,
    highContrast: Boolean,
): Color = ColorContrast.ensureMinContrast(
    fg = accentColor,
    bg = surfaceBackground.copy(alpha = 1f),
    minRatio = ColorContrast.chromeFloor(highContrast),
)

/**
 * Composable wrapper over [resolvePipBoyTacticalAccentColor] that merges
 * [LocalHighContrastEnabled] and [look]'s `highContrast` flag by default via
 * [rememberEffectiveHighContrast] and memoizes the resolved color.
 */
@Composable
fun rememberPipBoyTacticalAccentColor(
    accentColor: Color = MaterialTheme.colorScheme.primary,
    surfaceBackground: Color = MaterialTheme.colorScheme.background,
    look: ResolvedLook = LocalLinkpointLook.current,
    highContrast: Boolean = rememberEffectiveHighContrast(look),
): Color = remember(accentColor, surfaceBackground, highContrast) {
    resolvePipBoyTacticalAccentColor(
        accentColor = accentColor,
        surfaceBackground = surfaceBackground,
        highContrast = highContrast,
    )
}

/**
 * Composable wrapper over [resolvePipBoyRuntimeContrastTokens] that merges
 * [LocalHighContrastEnabled] and [look]'s `highContrast` flag by default via
 * [rememberEffectiveHighContrast] and memoizes the resolved tokens.
 */
@Composable
fun rememberPipBoyRuntimeContrastTokens(
    colorScheme: ColorScheme = MaterialTheme.colorScheme,
    isLight: Boolean = LocalLinkpoint.current.isLight,
    trackOutline: Color = LocalLinkpoint.current.trackOutline,
    look: ResolvedLook = LocalLinkpointLook.current,
    highContrast: Boolean = rememberEffectiveHighContrast(look),
): PipBoyRuntimeContrastTokens = remember(colorScheme, isLight, trackOutline, highContrast) {
    resolvePipBoyRuntimeContrastTokens(
        colorScheme = colorScheme,
        isLight = isLight,
        trackOutline = trackOutline,
        highContrast = highContrast,
    )
}

/**
 * Composable wrapper over [pipBoyTelemetryColors] that merges [LocalHighContrastEnabled] and
 * [look]'s `highContrast` flag by default via [rememberEffectiveHighContrast] and memoizes the
 * resolved telemetry palette.
 */
@Composable
fun rememberPipBoyTelemetryColors(
    colorScheme: ColorScheme = MaterialTheme.colorScheme,
    accentColor: Color = colorScheme.primary,
    surfaceBackground: Color = colorScheme.surfaceContainerLow,
    look: ResolvedLook = LocalLinkpointLook.current,
    highContrast: Boolean = rememberEffectiveHighContrast(look),
): PipBoyTelemetryColors = remember(colorScheme, accentColor, surfaceBackground, highContrast) {
    pipBoyTelemetryColors(
        colorScheme = colorScheme,
        accentColor = accentColor,
        surfaceBackground = surfaceBackground,
        highContrast = highContrast,
    )
}

/**
 * Resolves the Pip-Boy corner bracket stroke width for [look], preserving [baseWidth] in standard
 * contrast and enforcing at least `2.dp` whenever [highContrast] (defaulting to
 * [rememberEffectiveHighContrast]) is active.
 */
@Composable
fun rememberPipBoyBracketStrokeWidth(
    baseWidth: Dp = 1.5.dp,
    look: ResolvedLook = LocalLinkpointLook.current,
    highContrast: Boolean = rememberEffectiveHighContrast(look),
): Dp = look.cornerTickStrokeWidth(
    baseWidth = baseWidth,
    highContrast = highContrast,
)

/**
 * Conditionally applies Vault-Tec Pip-Boy tactical corner L-bracket framing around a panel,
 * header, or trackpad surface without altering layout bounds.
 */
fun Modifier.pipBoyTacticalPanelFrame(
    enabled: Boolean,
    color: Color,
    armLength: Dp = 10.dp,
    strokeWidth: Dp = 2.dp,
): Modifier = if (enabled) {
    pipBoyCornerBrackets(
        color = color,
        armLength = armLength,
        strokeWidth = strokeWidth,
    )
} else {
    this
}

/**
 * Resolves the physical left-to-right visual segment index for [PipBoyHeaderTelemetryRule].
 * Wraps [activeIndex] into `0 until segmentCount` and mirrors the index when
 * [layoutDirection] is [LayoutDirection.Rtl] so the illuminated phosphor bar aligns with
 * RTL-mirrored tab strips inside a raw Compose `Canvas`.
 */
internal fun resolvePipBoyTelemetryVisualIndex(
    activeIndex: Int,
    segmentCount: Int,
    layoutDirection: LayoutDirection,
): Int {
    require(segmentCount > 0) { "segmentCount must be positive, was $segmentCount" }
    val clampedActive = ((activeIndex % segmentCount) + segmentCount) % segmentCount
    return when (layoutDirection) {
        LayoutDirection.Ltr -> clampedActive
        LayoutDirection.Rtl -> segmentCount - 1 - clampedActive
    }
}

/**
 * Shared Vault-Tec Pip-Boy horizontal header telemetry rule with terminal end-caps and
 * segmented phosphor bars. Uses [resolvePipBoyTacticalAccentColor] for WCAG 2.1 AA contrast
 * and allocates no objects inside `Canvas`.
 */
@Composable
fun PipBoyHeaderTelemetryRule(
    modifier: Modifier = Modifier,
    activeIndex: Int = 0,
    segmentCount: Int = 8,
    accentColor: Color = MaterialTheme.colorScheme.primary,
    surfaceBackground: Color = MaterialTheme.colorScheme.surfaceContainerLow,
) {
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val look = LocalLinkpointLook.current
    val highContrast = rememberEffectiveHighContrast(look)
    val contrastTokens = rememberPipBoyRuntimeContrastTokens(
        colorScheme = cs,
        isLight = lp.isLight,
        trackOutline = lp.trackOutline,
        look = look,
        highContrast = highContrast,
    )
    val opaqueSurface = surfaceBackground.copy(alpha = 1f)
    val chromeFloor = ColorContrast.chromeFloor(highContrast)
    val resolvedAccent = resolvePipBoyTacticalAccentColor(
        accentColor = accentColor,
        surfaceBackground = opaqueSurface,
        highContrast = highContrast,
    )
    val dimAccent = ColorContrast.ensureMinContrast(
        fg = if (accentColor == cs.primary) {
            contrastTokens.telemetryIdleBar
        } else {
            ColorContrast.blend(
                a = opaqueSurface,
                b = resolvedAccent,
                fraction = if (lp.isLight) 0.68f else 0.45f,
            )
        },
        bg = opaqueSurface,
        minRatio = chromeFloor,
    )
    Canvas(modifier = modifier) {
        if (segmentCount <= 0 || size.width <= 0f || size.height <= 0f) return@Canvas
        val gap = 3.dp.toPx()
        val capWidth = 2.dp.toPx()
        // Left & right terminal end-caps
        drawRect(
            color = resolvedAccent,
            topLeft = Offset.Zero,
            size = Size(capWidth, size.height),
        )
        drawRect(
            color = resolvedAccent,
            topLeft = Offset(size.width - capWidth, 0f),
            size = Size(capWidth, size.height),
        )
        val innerStart = capWidth + gap
        val innerWidth = (size.width - (capWidth + gap) * 2f).coerceAtLeast(0f)
        if (innerWidth <= 0f) return@Canvas
        val segWidth = ((innerWidth - gap * (segmentCount - 1)) / segmentCount).coerceAtLeast(2f)
        val visualActive = resolvePipBoyTelemetryVisualIndex(
            activeIndex = activeIndex,
            segmentCount = segmentCount,
            layoutDirection = layoutDirection,
        )
        val idleHeight = (size.height * 0.5f).coerceAtLeast(1.5f)
        val idleTop = (size.height - idleHeight) * 0.5f
        for (i in 0 until segmentCount) {
            val left = innerStart + i * (segWidth + gap)
            val isActive = i == visualActive
            drawRect(
                color = if (isActive) resolvedAccent else dimAccent,
                topLeft = Offset(left, if (isActive) 0f else idleTop),
                size = Size(segWidth, if (isActive) size.height else idleHeight),
            )
        }
    }
}

/**
 * Draws the Vault-Tec Pip-Boy CRT targeting reticle for `VirtualTouchJoystick`:
 * - High-contrast base fill and dual-ring outer perimeter border
 * - Corner L-bracket framing ticks around the reticle bounding box
 * - 8-way radial perimeter ticks with contrasting halos
 * - Dashed phosphor run-detent ring using pre-allocated [runDetentStroke] / [runDetentHaloStroke]
 * - Hollow crosshair thumbstick knob with contrasting outer halo and center pip
 *
 * Accepts pre-`remember`ed [Stroke] instances so no per-frame allocations occur inside `Canvas`.
 */
fun DrawScope.drawPipBoyJoystickReticle(
    center: Offset,
    outerRadius: Float,
    runRingRadius: Float,
    knobCenter: Offset,
    knobRadius: Float,
    strokePx: Float,
    colors: JoystickContrastColors,
    knobAccentColor: Color,
    knobFillColor: Color,
    outerHaloStroke: Stroke,
    outerBorderStroke: Stroke,
    runDetentHaloStroke: Stroke,
    runDetentStroke: Stroke,
    knobHaloStroke: Stroke,
    knobRingStroke: Stroke,
    knobHaloColor: Color = colors.outerHalo,
) {
    // High-opacity themed base fill for strong separation over bright/dark 3D scenes
    drawCircle(
        color = colors.baseFill,
        radius = outerRadius,
        center = center,
    )

    // Dual-ring outer halo + border
    drawCircle(
        color = colors.outerHalo,
        radius = outerRadius,
        center = center,
        style = outerHaloStroke,
    )
    drawCircle(
        color = colors.outerBorder,
        radius = outerRadius,
        center = center,
        style = outerBorderStroke,
    )

    // Corner L-bracket framing ticks around the reticle square bounds
    val inset = strokePx * 1.5f
    val arm = (size.minDimension * 0.14f).coerceAtLeast(8f)
    val left = inset
    val top = inset
    val right = size.width - inset
    val bottom = size.height - inset
    val bracketHaloWidth = strokePx * 3.0f
    val bracketWidth = strokePx * 1.5f
    // Top-left
    drawLine(colors.outerHalo, Offset(left, top), Offset(left + arm, top), strokeWidth = bracketHaloWidth)
    drawLine(colors.outerHalo, Offset(left, top), Offset(left, top + arm), strokeWidth = bracketHaloWidth)
    drawLine(colors.outerBorder, Offset(left, top), Offset(left + arm, top), strokeWidth = bracketWidth)
    drawLine(colors.outerBorder, Offset(left, top), Offset(left, top + arm), strokeWidth = bracketWidth)
    // Top-right
    drawLine(colors.outerHalo, Offset(right - arm, top), Offset(right, top), strokeWidth = bracketHaloWidth)
    drawLine(colors.outerHalo, Offset(right, top), Offset(right, top + arm), strokeWidth = bracketHaloWidth)
    drawLine(colors.outerBorder, Offset(right - arm, top), Offset(right, top), strokeWidth = bracketWidth)
    drawLine(colors.outerBorder, Offset(right, top), Offset(right, top + arm), strokeWidth = bracketWidth)
    // Bottom-left
    drawLine(colors.outerHalo, Offset(left, bottom), Offset(left + arm, bottom), strokeWidth = bracketHaloWidth)
    drawLine(colors.outerHalo, Offset(left, bottom - arm), Offset(left, bottom), strokeWidth = bracketHaloWidth)
    drawLine(colors.outerBorder, Offset(left, bottom), Offset(left + arm, bottom), strokeWidth = bracketWidth)
    drawLine(colors.outerBorder, Offset(left, bottom - arm), Offset(left, bottom), strokeWidth = bracketWidth)
    // Bottom-right
    drawLine(colors.outerHalo, Offset(right - arm, bottom), Offset(right, bottom), strokeWidth = bracketHaloWidth)
    drawLine(colors.outerHalo, Offset(right, bottom - arm), Offset(right, bottom), strokeWidth = bracketHaloWidth)
    drawLine(colors.outerBorder, Offset(right - arm, bottom), Offset(right, bottom), strokeWidth = bracketWidth)
    drawLine(colors.outerBorder, Offset(right, bottom - arm), Offset(right, bottom), strokeWidth = bracketWidth)

    // Dashed phosphor run-detent ring with contrasting halo
    drawCircle(
        color = colors.guideHalo,
        radius = runRingRadius,
        center = center,
        style = runDetentHaloStroke,
    )
    drawCircle(
        color = colors.runGuideRing,
        radius = runRingRadius,
        center = center,
        style = runDetentStroke,
    )

    // 8-way radial perimeter ticks (cardinals longer than diagonals)
    val cardinalInner = outerRadius * 0.72f
    val diagonalInner = outerRadius * 0.80f
    val tickOuter = outerRadius * 0.90f
    val tickHaloWidth = strokePx * 2.8f
    val cardinalTickWidth = strokePx * 1.6f
    val diagonalTickWidth = strokePx * 1.15f
    val stepDeg = 360.0 / PIP_BOY_JOYSTICK_TICK_COUNT
    for (i in 0 until PIP_BOY_JOYSTICK_TICK_COUNT) {
        val angleRad = (i * stepDeg) * PI / 180.0
        val isCardinal = i % 2 == 0
        val innerR = if (isCardinal) cardinalInner else diagonalInner
        val cosA = cos(angleRad).toFloat()
        val sinA = sin(angleRad).toFloat()
        val start = Offset(center.x + cosA * innerR, center.y + sinA * innerR)
        val end = Offset(center.x + cosA * tickOuter, center.y + sinA * tickOuter)
        drawLine(colors.tickHalo, start, end, strokeWidth = tickHaloWidth)
        drawLine(
            colors.directionTick,
            start,
            end,
            strokeWidth = if (isCardinal) cardinalTickWidth else diagonalTickWidth,
        )
    }

    // Hollow crosshair thumbstick knob with contrasting halos for overhanging deflection
    drawCircle(
        color = knobFillColor,
        radius = knobRadius,
        center = knobCenter,
    )
    drawCircle(
        color = knobHaloColor,
        radius = knobRadius,
        center = knobCenter,
        style = knobHaloStroke,
    )
    drawCircle(
        color = knobAccentColor,
        radius = knobRadius,
        center = knobCenter,
        style = knobRingStroke,
    )
    val crossOuter = knobRadius * 0.72f
    val crossGap = knobRadius * 0.24f
    val crossWidth = strokePx * 1.35f
    val crossHaloWidth = crossWidth + strokePx * 1.6f
    val pipRadius = (knobRadius * 0.14f).coerceAtLeast(2f)
    val pipHaloRadius = pipRadius + strokePx * 0.9f
    // Contrasting halo strokes behind all four crosshair arms and the center pip
    drawLine(
        color = knobHaloColor,
        start = Offset(knobCenter.x - crossOuter, knobCenter.y),
        end = Offset(knobCenter.x - crossGap, knobCenter.y),
        strokeWidth = crossHaloWidth,
    )
    drawLine(
        color = knobHaloColor,
        start = Offset(knobCenter.x + crossGap, knobCenter.y),
        end = Offset(knobCenter.x + crossOuter, knobCenter.y),
        strokeWidth = crossHaloWidth,
    )
    drawLine(
        color = knobHaloColor,
        start = Offset(knobCenter.x, knobCenter.y - crossOuter),
        end = Offset(knobCenter.x, knobCenter.y - crossGap),
        strokeWidth = crossHaloWidth,
    )
    drawLine(
        color = knobHaloColor,
        start = Offset(knobCenter.x, knobCenter.y + crossGap),
        end = Offset(knobCenter.x, knobCenter.y + crossOuter),
        strokeWidth = crossHaloWidth,
    )
    drawCircle(
        color = knobHaloColor,
        radius = pipHaloRadius,
        center = knobCenter,
    )
    drawLine(
        color = knobAccentColor,
        start = Offset(knobCenter.x - crossOuter, knobCenter.y),
        end = Offset(knobCenter.x - crossGap, knobCenter.y),
        strokeWidth = crossWidth,
    )
    drawLine(
        color = knobAccentColor,
        start = Offset(knobCenter.x + crossGap, knobCenter.y),
        end = Offset(knobCenter.x + crossOuter, knobCenter.y),
        strokeWidth = crossWidth,
    )
    drawLine(
        color = knobAccentColor,
        start = Offset(knobCenter.x, knobCenter.y - crossOuter),
        end = Offset(knobCenter.x, knobCenter.y - crossGap),
        strokeWidth = crossWidth,
    )
    drawLine(
        color = knobAccentColor,
        start = Offset(knobCenter.x, knobCenter.y + crossGap),
        end = Offset(knobCenter.x, knobCenter.y + crossOuter),
        strokeWidth = crossWidth,
    )
    drawCircle(
        color = knobAccentColor,
        radius = pipRadius,
        center = knobCenter,
    )
}

/**
 * Renders a purely decorative Pip-Boy terminal glyph (such as `>`, `" "`, or `[::]`)
 * excluded from TalkBack semantics via [Modifier.clearAndSetSemantics], while optionally
 * exposing [testTagValue] in the unmerged semantics tree for automated UI assertions.
 */
@Composable
fun PipBoyDecorativeGlyph(
    glyph: String,
    modifier: Modifier = Modifier,
    style: TextStyle = MaterialTheme.typography.bodyMedium,
    fontWeight: FontWeight? = null,
    letterSpacing: TextUnit = TextUnit.Unspecified,
    color: Color = MaterialTheme.colorScheme.primary,
    overflow: TextOverflow = TextOverflow.Ellipsis,
    testTagValue: String? = null,
) {
    Text(
        text = glyph,
        style = style,
        fontWeight = fontWeight,
        letterSpacing = letterSpacing,
        color = color,
        maxLines = 1,
        overflow = if (overflow == TextOverflow.Clip) TextOverflow.Ellipsis else overflow,
        softWrap = false,
        modifier = modifier.clearAndSetSemantics {
            if (testTagValue != null) {
                testTag = testTagValue
            }
        },
    )
}

/**
 * Monospace `>` command prompt prefix used beside Pip-Boy terminal chat inputs, active tabs,
 * and focused inventory rows. Cleared from TalkBack semantics so screen readers announce only
 * the control label, while optionally exposing [testTagValue] for automated UI assertions.
 */
@Composable
fun PipBoyTerminalPromptPrefix(
    modifier: Modifier = Modifier,
    glyph: String = ">",
    style: TextStyle = MaterialTheme.typography.bodyMedium.copy(
        fontFamily = LocalLinkpointLook.current.monoFontFamily,
        fontWeight = FontWeight.Bold,
    ),
    fontWeight: FontWeight? = null,
    letterSpacing: TextUnit = TextUnit.Unspecified,
    color: Color = MaterialTheme.colorScheme.primary,
    testTagValue: String? = null,
) {
    PipBoyDecorativeGlyph(
        glyph = glyph,
        modifier = modifier,
        style = style,
        fontWeight = fontWeight,
        letterSpacing = letterSpacing,
        color = color,
        overflow = TextOverflow.Ellipsis,
        testTagValue = testTagValue,
    )
}

/**
 * Renders a Pip-Boy bracketed command label ([label] wrapped in square brackets) visually while
 * overriding semantics via [Modifier.clearAndSetSemantics] so TalkBack announces only [label]
 * without bracket glyphs.
 */
@Composable
fun PipBoyBracketedLabel(
    label: String,
    modifier: Modifier = Modifier,
    style: TextStyle = MaterialTheme.typography.labelSmall,
    fontWeight: FontWeight? = FontWeight.Bold,
    letterSpacing: TextUnit = TextUnit.Unspecified,
    color: Color = MaterialTheme.colorScheme.primary,
    maxLines: Int = 1,
    overflow: TextOverflow = TextOverflow.Ellipsis,
    softWrap: Boolean = false,
    testTagValue: String? = null,
) {
    Text(
        text = "[$label]",
        style = style,
        fontWeight = fontWeight,
        letterSpacing = letterSpacing,
        color = color,
        maxLines = maxLines,
        overflow = overflow,
        softWrap = softWrap,
        modifier = modifier.clearAndSetSemantics {
            text = AnnotatedString(label)
            if (testTagValue != null) {
                testTag = testTagValue
            }
        },
    )
}

/**
 * Left-aligned monospace terminal log row for `ChatScreen`'s `TranscriptList` when
 * `NavChrome.PIP_BOY` is active. Replaces rounded left/right chat bubbles with a flat
 * phosphor terminal stream featuring `[HH:MM]` timestamps, search-highlighted sender names,
 * optional contact set & keyword alert badges, and crisp phosphor highlights.
 */
@Composable
fun PipBoyTerminalLogRow(
    formattedTime: String?,
    highlightedSender: AnnotatedString,
    senderColor: Color,
    isOutgoing: Boolean,
    isHistorical: Boolean,
    isKeywordMatch: Boolean,
    isActiveSearchMessage: Boolean,
    containerColor: Color,
    borderColor: Color,
    keywordAlertStateA11y: String,
    rowTestTag: String,
    modifier: Modifier = Modifier,
    messageActionLabel: String? = null,
    actionsRowTestTag: String? = null,
    onOpenActions: (() -> Unit)? = null,
    border: BorderStroke? = null,
    badges: (@Composable RowScope.() -> Unit)? = null,
    bodyContent: @Composable () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val look = LocalLinkpointLook.current
    val densityTokens = look.densityTokens
    val effectiveHighContrast = rememberEffectiveHighContrast(look)
    val contrastTokens = rememberPipBoyRuntimeContrastTokens(
        colorScheme = cs,
        isLight = lp.isLight,
        trackOutline = lp.trackOutline,
        look = look,
        highContrast = effectiveHighContrast,
    )
    val effectiveContainerColor = when {
        isKeywordMatch -> containerColor
        isOutgoing && isHistorical -> contrastTokens.outgoingHistoricalRowFill
        isOutgoing -> contrastTokens.outgoingLiveRowFill
        isHistorical -> contrastTokens.incomingHistoricalRowFill
        else -> contrastTokens.incomingLiveRowFill
    }
    val effectiveBorderColor = when {
        isActiveSearchMessage -> cs.secondary
        isKeywordMatch -> borderColor
        isOutgoing && isHistorical -> contrastTokens.outgoingHistoricalRowBorder
        isOutgoing -> contrastTokens.outgoingLiveRowBorder
        else -> contrastTokens.incomingRowBorder
    }
    val borderWidth = if (isActiveSearchMessage || isKeywordMatch) {
        look.emphasisBorderWidth()
    } else {
        look.controlBorderWidth.coerceAtLeast(1.dp)
    }
    val effectiveBorder = border ?: if (!isActiveSearchMessage && !effectiveHighContrast) {
        look.borderStroke(
            color = effectiveBorderColor,
            width = borderWidth,
            enforceContrast = false,
        )
    } else {
        look.borderStroke(
            color = effectiveBorderColor,
            width = borderWidth,
            containerColor = if (effectiveHighContrast) effectiveContainerColor else null,
            extraBackgrounds = if (effectiveHighContrast) listOf(cs.background) else emptyList(),
        )
    }

    val rowShape = if (look.navChrome == NavChrome.PIP_BOY) RectangleShape else look.cardShape
    val messageCustomAction = if (onOpenActions != null && !messageActionLabel.isNullOrEmpty()) {
        audioCustomAccessibilityAction(label = messageActionLabel) {
            onOpenActions()
            true
        }
    } else {
        null
    }

    ThemedSurface(
        role = ThemedSurfaceRole.CARD,
        shape = rowShape,
        containerColor = effectiveContainerColor,
        border = effectiveBorder,
        modifier = modifier
            .fillMaxWidth()
            .clip(rowShape)
            .semantics {
                if (isKeywordMatch) {
                    stateDescription = keywordAlertStateA11y
                }
                if (messageCustomAction != null) {
                    customActions = listOf(messageCustomAction)
                }
            }
            .testTag(rowTestTag),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(Color.Transparent)
                .padding(
                    horizontal = densityTokens.listSpacing,
                    vertical = densityTokens.compactSpacing,
                ),
        ) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing.coerceAtMost(4.dp)),
            ) {
                val headerRowModifier = Modifier
                    .fillMaxWidth()
                    .then(
                        if (onOpenActions != null) {
                            val actionLabel = messageActionLabel.orEmpty()
                            Modifier
                                .defaultMinSize(minHeight = PIP_BOY_MIN_TOUCH_TARGET)
                                .themedAudioCombinedClickable(
                                    drawBorder = false,
                                    role = Role.Button,
                                    onClickLabel = actionLabel,
                                    onLongClickLabel = actionLabel,
                                    hapticEffect = HapticEffect.CHIP_TAP,
                                    onClick = onOpenActions,
                                    onLongClick = onOpenActions,
                                )
                        } else {
                            Modifier
                        },
                    )
                    .then(
                        if (actionsRowTestTag != null) {
                            Modifier.testTag(actionsRowTestTag)
                        } else {
                            Modifier
                        },
                    )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(densityTokens.listSpacing.coerceAtMost(6.dp)),
                    modifier = headerRowModifier,
                ) {
                    if (!formattedTime.isNullOrEmpty()) {
                        PipBoyBracketedLabel(
                            label = formattedTime,
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontFamily = look.monoFontFamily,
                            ),
                            fontWeight = null,
                            color = if (isHistorical) {
                                contrastTokens.timestampHistoricalColor
                            } else {
                                contrastTokens.timestampLiveColor
                            },
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            softWrap = false,
                        )
                    }
                    Text(
                        text = highlightedSender,
                        style = MaterialTheme.typography.titleSmall.copy(
                            fontFamily = look.monoFontFamily,
                        ),
                        fontWeight = FontWeight.SemiBold,
                        color = senderColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    badges?.invoke(this)
                }
                bodyContent()
            }
        }
    }
}
