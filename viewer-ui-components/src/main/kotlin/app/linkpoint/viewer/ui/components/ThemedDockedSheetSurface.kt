package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.theme.LayoutPack
import app.linkpoint.viewer.theme.LocalAeroGlossHost
import app.linkpoint.viewer.theme.LocalCrtEffectsEnabled
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LocalTonalContainerTier
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.resolveTonalSurfaceTier
import app.linkpoint.viewer.ui.CrtScanlineOverlay
import app.linkpoint.viewer.ui.safeBottomBarOrImePadding
import app.linkpoint.viewer.ui.safeBottomBarPadding

/**
 * Pure, JVM-testable resolver for four-corner shader radii on [ThemedDockedSheetSurface] and
 * chrome surfaces. Resolves all four corners directly from [CornerBasedShape] so asymmetric
 * trailing side sheets (`topStart`/`bottomStart` rounded, `topEnd`/`bottomEnd` flat `0.dp`)
 * and bottom sheets (`topStart`/`topEnd` rounded, `bottomStart`/`bottomEnd` flat `0.dp`) match
 * their clipped surface shape without exposing corner notches.
 */
fun resolveSheetShaderCornerRadii(
    pack: LayoutPack,
    shape: Shape = sheetTopShapeFor(pack),
): SurfaceCornerRadii {
    if (shape == RectangleShape) return SurfaceCornerRadii.Zero
    if (shape is CornerBasedShape) {
        val probeDensity = Density(1f)
        val probeSize = Size(1000f, 1000f)
        return SurfaceCornerRadii(
            topStart = shape.topStart.toPx(probeSize, probeDensity).coerceAtLeast(0f).dp,
            topEnd = shape.topEnd.toPx(probeSize, probeDensity).coerceAtLeast(0f).dp,
            bottomEnd = shape.bottomEnd.toPx(probeSize, probeDensity).coerceAtLeast(0f).dp,
            bottomStart = shape.bottomStart.toPx(probeSize, probeDensity).coerceAtLeast(0f).dp,
        )
    }
    val fallback = if (pack.cornerLarge > 0.dp) pack.cornerLarge else 14.dp
    return SurfaceCornerRadii.all(fallback)
}

/**
 * Pure, JVM-testable resolver for bottom-corner shader radius on [ThemedDockedSheetSurface].
 * Returns `0.dp` whenever [shape] has flat bottom edges (including [sheetTopShapeFor] on all
 * docked and modal bottom sheets) so `FROSTED` and `GLOSS` shaders never round off bottom corners.
 */
fun resolveSheetShaderBottomCornerRadius(
    pack: LayoutPack,
    shape: Shape = sheetTopShapeFor(pack),
): Dp {
    if (shape == RectangleShape) return 0.dp
    if (shape is CornerBasedShape) {
        val probeDensity = Density(1f)
        val probeSize = Size(1000f, 1000f)
        val bottomStartPx = shape.bottomStart.toPx(probeSize, probeDensity)
        val bottomEndPx = shape.bottomEnd.toPx(probeSize, probeDensity)
        if (bottomStartPx == 0f && bottomEndPx == 0f) return 0.dp
    }
    return if (pack.cornerLarge > 0.dp) pack.cornerLarge else 14.dp
}

/**
 * Reusable layout-pack-native docked sheet surface for non-modal bottom sheet hosts and
 * [ThemedBottomSheet], applying pack chrome decoration and TalkBack `paneTitle` semantics.
 */
@Composable
fun ThemedDockedSheetSurface(
    modifier: Modifier = Modifier,
    contentModifier: Modifier = Modifier,
    accentColor: Color = MaterialTheme.colorScheme.primary,
    paneTitleText: String? = null,
    showDragHandle: Boolean = true,
    applyNavigationBarsPadding: Boolean = true,
    applyImePadding: Boolean = true,
    shape: Shape? = null,
    insetsModifier: Modifier? = null,
    topSurfaceColor: Color? = null,
    frameContainerColor: Color? = null,
    dragHandle: (@Composable (SheetDragHandleStyle, Color) -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val pack = LocalLinkpointLayout.current
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val resolvedLook = LocalLinkpointLook.current
    val glassEnabled = LocalGlassEffectsEnabled.current
    val tokens = modalChromeTokens(
        pack = pack,
        accentColor = accentColor,
        colorScheme = cs,
        typography = MaterialTheme.typography,
        extra = lp,
        resolvedLook = resolvedLook,
        glassEnabled = glassEnabled,
    )
    val sheetShape = shape ?: sheetTopShapeFor(pack)
    val shaderCornerRadii = resolveSheetShaderCornerRadii(pack = pack, shape = sheetShape)
    val shaderBottomCornerRadius = resolveSheetShaderBottomCornerRadius(pack = pack, shape = sheetShape)
    val dragHandleStyle = sheetDragHandleStyleFor(pack)

    val baseSurfaceModifier = modifier
        .fillMaxWidth()
        .then(
            if (!paneTitleText.isNullOrBlank()) {
                Modifier.accessibleOverlayPane(paneTitleText)
            } else {
                Modifier.semantics { isTraversalGroup = true }
            },
        )

    val elevation = chromeElevationFor(
        shadowPolicy = tokens.panelStyle.shadowPolicy,
        elevatedShadow = 10.dp,
        bevelShadow = 2.dp,
        isTransparentSurface = tokens.surfaceColor == Color.Transparent,
        flatOverlayChrome = tokens.panelStyle.flatOverlayChrome,
        suppressTonalElevation = tokens.panelStyle.suppressTonalElevation,
    )

    val decorationKind = resolveChromeSurfaceDecorationKind(
        pack = pack,
        hasContainerColorOverride = false,
        glassEnabled = glassEnabled,
        highContrast = resolvedLook.highContrast,
        inFrostedHost = false,
    )
    val isFrostedHost = decorationKind == ChromeSurfaceDecorationKind.FROSTED
    val isAeroGlossHost = decorationKind == ChromeSurfaceDecorationKind.GLOSS
    val frameSurfaceColors = resolveDockedSheetFrameSurfaceColors(
        tokens = tokens,
        hasTopDragHandle = dragHandle != null || showDragHandle,
        topSurfaceColor = topSurfaceColor,
        frameContainerColor = frameContainerColor,
    )

    val showPipBoyCrtScanlines = pack.navChrome == NavChrome.PIP_BOY && LocalCrtEffectsEnabled.current

    Surface(
        modifier = baseSurfaceModifier,
        shape = sheetShape,
        color = tokens.surfaceColor,
        contentColor = if (isFrostedHost) resolvedLook.liquidGlassForeground else tokens.contentColor,
        border = tokens.border,
        tonalElevation = elevation.tonal,
        shadowElevation = elevation.shadow,
    ) {
        Box(propagateMinConstraints = true) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .rememberThemedChromeSurfaceDecoration(
                        pack = pack,
                        accentColor = accentColor,
                        colorScheme = cs,
                        glassAlpha = 0.88f,
                        bottomCornerRadius = shaderBottomCornerRadius,
                        drawRim = tokens.border == null,
                        glassEnabled = glassEnabled,
                        cornerRadii = shaderCornerRadii,
                        topSurfaceColor = frameSurfaceColors.topSurfaceColor,
                        frameContainerColor = frameSurfaceColors.frameContainerColor,
                        frameSurfaceBackground = tokens.opaqueSurfaceRef,
                        showChevronNotches = frameSurfaceColors.showChevronNotches,
                        allowFrostedBackdropInHost = true,
                    )
                    .then(
                        when {
                            insetsModifier != null -> insetsModifier.then(
                                if (applyImePadding) Modifier.imePadding() else Modifier,
                            )

                            applyNavigationBarsPadding && applyImePadding -> Modifier.safeBottomBarOrImePadding()

                            applyNavigationBarsPadding -> Modifier.safeBottomBarPadding()

                            applyImePadding -> Modifier.imePadding()

                            else -> Modifier
                        },
                    )
                    .then(contentModifier),
            ) {
                if (dragHandle != null) {
                    dragHandle(dragHandleStyle, tokens.dragHandleColor)
                } else if (showDragHandle) {
                    ThemedSheetDragHandle(
                        style = dragHandleStyle,
                        color = tokens.dragHandleColor,
                        secondaryColor = cs.secondary,
                        surfaceBackground = tokens.opaqueSurfaceRef,
                        modifier = Modifier.padding(
                            top = (pack.spacingUnit * 0.25f).coerceIn(0.dp, LocalLinkpointDensity.current.microSpacing),
                        ),
                    )
                }
                val sheetTonalTier = resolveTonalSurfaceTier(
                    containerColor = tokens.opaqueSurfaceRef,
                    colorScheme = cs,
                    fallback = LocalTonalContainerTier.current,
                )
                CompositionLocalProvider(
                    LocalTonalContainerTier provides sheetTonalTier,
                    LocalAeroGlossHost provides (isAeroGlossHost && glassEnabled),
                ) {
                    FrostedBackdropScope(
                        active = isFrostedHost,
                        containerTint = cs.surfaceContainerHigh,
                        rawContentColor = resolvedLook.liquidGlassForeground,
                        glassAlpha = 0.88f,
                        refractionStrength = 0.95f,
                    ) {
                        GlossedBackdropScope(
                            active = isAeroGlossHost,
                            containerColor = cs.surfaceContainerHigh,
                            rawContentColor = tokens.contentColor,
                            containerAlpha = cs.surfaceContainerHigh.alpha,
                        ) {
                            content()
                        }
                    }
                }
            }
            if (showPipBoyCrtScanlines) {
                CrtScanlineOverlay(
                    modifier = Modifier
                        .matchParentSize()
                        .clip(sheetShape),
                    enabled = true,
                )
            }
        }
    }
}
