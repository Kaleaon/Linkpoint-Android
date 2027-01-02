package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.theme.CardStyle
import app.linkpoint.viewer.theme.LayoutPack
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LocalLinkpointMotion
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.ResolvedLook

const val THEMED_SHEET_ART_DECO_DRAG_HANDLE_TAG = "themed_sheet_art_deco_drag_handle"
const val THEMED_SHEET_STARGATE_DRAG_HANDLE_TAG = "themed_sheet_stargate_drag_handle"
const val THEMED_SHEET_LCARS_DRAG_HANDLE_TAG = "themed_sheet_lcars_drag_handle"

/**
 * Semantic drag-handle geometry per [LayoutPack] so bottom sheets replace the stock Material 3
 * pill with a pack-native drag indicator.
 */
enum class SheetDragHandleStyle {
    ROUNDED_PILL,
    SHARP_BAR,
    CHAMFERED_BAR,
    STARGATE_CHEVRON_HANDLE,
    LCARS_DUAL_CAPSULE,
    TERMINAL_RULE,
    ART_DECO_STEPPED_RULE,
}

/**
 * Pure, JVM-testable resolver for the pack-native drag handle indicator across all 21 packs.
 */
fun sheetDragHandleStyleFor(pack: LayoutPack): SheetDragHandleStyle = when (pack.look.card) {
    CardStyle.CAP -> SheetDragHandleStyle.LCARS_DUAL_CAPSULE

    CardStyle.CHAMFER -> if (pack.navChrome == NavChrome.STARGATE_COMMAND) {
        SheetDragHandleStyle.STARGATE_CHEVRON_HANDLE
    } else {
        SheetDragHandleStyle.CHAMFERED_BAR
    }

    CardStyle.FLAT -> SheetDragHandleStyle.SHARP_BAR

    CardStyle.CRT -> SheetDragHandleStyle.TERMINAL_RULE

    CardStyle.BOX -> when {
        pack.navChrome == NavChrome.PIP_BOY || pack.navChrome == NavChrome.BOTTOM_TERMINAL ->
            SheetDragHandleStyle.TERMINAL_RULE

        pack.isSharpCorners || pack.cornerSmall == 0.dp -> SheetDragHandleStyle.SHARP_BAR

        else -> SheetDragHandleStyle.ROUNDED_PILL
    }

    CardStyle.RULE, CardStyle.QUIET -> when {
        pack.navChrome == NavChrome.LEFT_RAIL -> SheetDragHandleStyle.ART_DECO_STEPPED_RULE
        pack.isSharpCorners -> SheetDragHandleStyle.SHARP_BAR
        else -> SheetDragHandleStyle.ROUNDED_PILL
    }

    CardStyle.BEVEL -> if (LookResolver.isSharpBevel(pack)) {
        SheetDragHandleStyle.SHARP_BAR
    } else {
        SheetDragHandleStyle.ROUNDED_PILL
    }

    CardStyle.SOFT, CardStyle.GLOSS, CardStyle.FROSTED, CardStyle.TONAL -> if (pack.isSharpCorners) {
        SheetDragHandleStyle.SHARP_BAR
    } else {
        SheetDragHandleStyle.ROUNDED_PILL
    }
}

/**
 * Resolves the clip shape for [SheetDragHandleStyle.ROUNDED_PILL] via [ResolvedLook.badgeShape]
 * and [SheetDragHandleStyle.CHAMFERED_BAR] via [LookResolver.sheetChamferDragHandleShapeFor],
 * keeping pack-native geometry routed through [LookResolver].
 */
fun sheetDragHandleShapeFor(
    style: SheetDragHandleStyle,
    resolvedLook: ResolvedLook,
): Shape? = when (style) {
    SheetDragHandleStyle.ROUNDED_PILL -> resolvedLook.badgeShape

    SheetDragHandleStyle.CHAMFERED_BAR -> LookResolver.sheetChamferDragHandleShapeFor(resolvedLook)

    SheetDragHandleStyle.SHARP_BAR,
    SheetDragHandleStyle.STARGATE_CHEVRON_HANDLE,
    SheetDragHandleStyle.LCARS_DUAL_CAPSULE,
    SheetDragHandleStyle.TERMINAL_RULE,
    SheetDragHandleStyle.ART_DECO_STEPPED_RULE,
    -> null
}

/**
 * Renders the pack-native drag indicator bar inside [ThemedBottomSheet].
 */
@Composable
fun ThemedSheetDragHandle(
    style: SheetDragHandleStyle,
    color: Color,
    modifier: Modifier = Modifier,
    secondaryColor: Color = MaterialTheme.colorScheme.secondary,
    surfaceBackground: Color = MaterialTheme.colorScheme.surfaceContainerHigh,
    applyDefaultPadding: Boolean = true,
) {
    val resolvedLook = LocalLinkpointLook.current
    Box(
        modifier = modifier
            .fillMaxWidth()
            .then(
                if (applyDefaultPadding) {
                    Modifier.padding(
                        top = LocalLinkpointDensity.current.rowVerticalPadding,
                        bottom = LocalLinkpointDensity.current.compactSpacing,
                    )
                } else {
                    Modifier
                },
            ),
        contentAlignment = Alignment.Center,
    ) {
        when (style) {
            SheetDragHandleStyle.ROUNDED_PILL -> Box(
                Modifier
                    .width(36.dp)
                    .height(4.dp)
                    .clip(sheetDragHandleShapeFor(style, resolvedLook) ?: resolvedLook.badgeShape)
                    .background(color),
            )

            SheetDragHandleStyle.SHARP_BAR -> Box(
                Modifier
                    .width(40.dp)
                    .height(3.dp)
                    .background(color),
            )

            SheetDragHandleStyle.CHAMFERED_BAR -> Box(
                Modifier
                    .width(44.dp)
                    .height(4.dp)
                    .clip(
                        sheetDragHandleShapeFor(style, resolvedLook)
                            ?: LookResolver.sheetChamferDragHandleShapeFor(resolvedLook),
                    )
                    .background(color),
            )

            SheetDragHandleStyle.STARGATE_CHEVRON_HANDLE -> StargateChevronDragHandle(
                accentColor = color,
                surfaceBackground = surfaceBackground,
            )

            SheetDragHandleStyle.LCARS_DUAL_CAPSULE -> LcarsDualCapsuleHandle(
                primaryColor = color,
                secondaryColor = secondaryColor,
                modifier = Modifier.testTag(THEMED_SHEET_LCARS_DRAG_HANDLE_TAG),
            )

            SheetDragHandleStyle.TERMINAL_RULE -> Row(
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.width(6.dp).height(3.dp).background(color))
                Box(Modifier.width(28.dp).height(3.dp).background(color))
                Box(Modifier.width(6.dp).height(3.dp).background(color))
            }

            SheetDragHandleStyle.ART_DECO_STEPPED_RULE -> ArtDecoSteppedDragHandle(
                fallbackAccent = color,
                surfaceBackground = surfaceBackground,
            )
        }
    }
}

@Composable
private fun ArtDecoSteppedDragHandle(
    fallbackAccent: Color,
    surfaceBackground: Color,
) {
    val metallic = LocalLinkpoint.current.metallic
    val reducedMotion = rememberReducedMotionEnabled() || LocalLinkpointMotion.current.isMotionCollapsed
    val highContrast = rememberHighContrastEnabled() || LocalLinkpointLook.current.highContrast
    val style = remember(metallic, fallbackAccent, reducedMotion, highContrast, surfaceBackground) {
        resolveArtDecoMetallicStyle(
            metallic = metallic,
            fallbackAccent = fallbackAccent,
            reducedMotion = reducedMotion,
            highContrast = highContrast,
            isFocused = true,
            surfaceBackground = surfaceBackground,
        )
    }
    Canvas(
        modifier = Modifier
            .width(56.dp)
            .height(8.dp)
            .testTag(THEMED_SHEET_ART_DECO_DRAG_HANDLE_TAG),
    ) {
        val w = size.width
        val h = size.height
        if (w <= 4f || h <= 2f) return@Canvas
        val cx = w / 2f
        val cy = h / 2f
        val brush = style.horizontalBrush(w)
        val diamondHalf = 3.dp.toPx().coerceAtMost(h / 2f)
        val diamondGap = 3.dp.toPx()
        val innerBarHeight = 3.dp.toPx().coerceAtMost(h)
        val outerBarHeight = 1.5.dp.toPx().coerceAtLeast(1f)
        val innerStart = (diamondHalf + diamondGap).coerceAtMost(cx)
        val outerLength = 12.dp.toPx().coerceAtMost((cx - innerStart).coerceAtLeast(0f))
        val innerEnd = (cx - outerLength).coerceAtLeast(innerStart)

        // Centered geometric diamond accent
        val diamondPath = Path().apply {
            moveTo(cx, cy - diamondHalf)
            lineTo(cx + diamondHalf, cy)
            lineTo(cx, cy + diamondHalf)
            lineTo(cx - diamondHalf, cy)
            close()
        }
        drawPath(path = diamondPath, brush = brush)

        // Inner stepped horizontal bars flanking the center diamond
        val innerWidth = (innerEnd - innerStart).coerceAtLeast(0f)
        if (innerWidth > 0f) {
            drawRect(
                brush = brush,
                topLeft = Offset(cx - innerEnd, cy - innerBarHeight / 2f),
                size = Size(innerWidth, innerBarHeight),
            )
            drawRect(
                brush = brush,
                topLeft = Offset(cx + innerStart, cy - innerBarHeight / 2f),
                size = Size(innerWidth, innerBarHeight),
            )
        }

        // Outer stepped hairline wings
        if (outerLength > 0f) {
            drawRect(
                brush = brush,
                topLeft = Offset(0f, cy - outerBarHeight / 2f),
                size = Size(outerLength, outerBarHeight),
            )
            drawRect(
                brush = brush,
                topLeft = Offset(w - outerLength, cy - outerBarHeight / 2f),
                size = Size(outerLength, outerBarHeight),
            )
        }
    }
}

@Composable
private fun StargateChevronDragHandle(
    accentColor: Color,
    surfaceBackground: Color,
) {
    val cs = MaterialTheme.colorScheme
    val highContrast = rememberHighContrastEnabled() || LocalLinkpointLook.current.highContrast
    val tactical = remember(cs, accentColor, surfaceBackground, highContrast) {
        stargateTacticalColors(
            colorScheme = cs,
            accentColor = accentColor,
            surfaceBackground = surfaceBackground,
            highContrast = highContrast,
        )
    }
    val chevronPath = remember { Path() }
    Canvas(
        modifier = Modifier
            .width(52.dp)
            .height(6.dp)
            .testTag(THEMED_SHEET_STARGATE_DRAG_HANDLE_TAG),
    ) {
        val w = size.width
        val h = size.height
        if (w <= 4f || h <= 2f) return@Canvas

        val cx = w * 0.5f
        val centerW = 18.dp.toPx().coerceAtMost(w * 0.4f)
        val gap = 4.dp.toPx().coerceAtMost(w * 0.1f)
        val flankW = 12.dp.toPx().coerceAtMost(((w - centerW) * 0.5f - gap).coerceAtLeast(0f))
        val centerTip = 3.dp.toPx().coerceAtMost(centerW * 0.25f)
        val flankTip = 2.dp.toPx().coerceAtMost(flankW * 0.25f)
        val flankH = (h * 0.67f).coerceAtLeast(2.dp.toPx()).coerceAtMost(h)
        val flankTop = (h - flankH) * 0.5f

        fun drawChevron(left: Float, top: Float, width: Float, height: Float, tip: Float, color: Color) {
            if (width <= 0f || height <= 0f) return
            chevronPath.rewind()
            chevronPath.moveTo(left, top)
            chevronPath.lineTo(left + width, top)
            chevronPath.lineTo(left + width - tip, top + height)
            chevronPath.lineTo(left + tip, top + height)
            chevronPath.close()
            drawPath(path = chevronPath, color = color)
        }

        // Flanking idle chevrons (symmetric left and right)
        val centerLeft = cx - centerW * 0.5f
        val centerRight = cx + centerW * 0.5f
        if (flankW > 0f) {
            drawChevron(
                left = centerLeft - gap - flankW,
                top = flankTop,
                width = flankW,
                height = flankH,
                tip = flankTip,
                color = tactical.chevronIdle,
            )
            drawChevron(
                left = centerRight + gap,
                top = flankTop,
                width = flankW,
                height = flankH,
                tip = flankTip,
                color = tactical.chevronIdle,
            )
        }

        // Center active lock chevron
        drawChevron(
            left = centerLeft,
            top = 0f,
            width = centerW,
            height = h,
            tip = centerTip,
            color = tactical.chevronActive,
        )
    }
}
