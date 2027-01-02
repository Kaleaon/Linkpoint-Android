package app.linkpoint.viewer.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.ui.components.ArtDecoRuleHeaderDivider
import app.linkpoint.viewer.ui.components.LcarsSweepBar
import app.linkpoint.viewer.ui.components.PipBoyHeaderTelemetryRule
import app.linkpoint.viewer.ui.components.StargateTacticalRuleDivider
import app.linkpoint.viewer.ui.components.ThemedDividerStyle
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedSurface

fun usesFullBleedFrostedBarDivider(
    useFrostedGlass: Boolean,
    useFrostedCapsuleChrome: Boolean,
): Boolean = useFrostedGlass && !useFrostedCapsuleChrome

/** Renders pack-specific viewport edge divider rules shared by [DesktopMenuBar] and [DesktopTaskbar]. */
@Composable
fun DesktopBarViewportDividers(
    state: ShellChromeState,
    tagPrefix: String,
    lcarsSweepColors: LcarsDesktopSweepColors?,
    lcarsEndCapShape: Shape,
    stargateDividerColor: Color?,
    isArtDeco: Boolean,
    isCyberpunk: Boolean,
    isPipBoy: Boolean = false,
    showFullBleedFrostedDivider: Boolean,
    showFullBleedSwissDivider: Boolean = false,
    isPressEditorial: Boolean = false,
    useDoubleEditorialRule: Boolean = false,
    chromeRuleWidth: Dp,
    barContainerColor: Color,
) {
    if (lcarsSweepColors != null) {
        LcarsSweepBar(
            height = state.look.lcars.desktopBarSweepHeight,
            primaryColor = lcarsSweepColors.primarySweepColor,
            secondaryColor = lcarsSweepColors.secondarySweepColor,
            tertiaryColor = lcarsSweepColors.tertiarySweepColor,
            endCapShape = lcarsEndCapShape,
            modifier = Modifier.clearAndSetSemantics {
                testTag = "${tagPrefix}_lcars_sweep_bar"
            },
        )
    }
    if (stargateDividerColor != null) {
        StargateTacticalRuleDivider(
            surfaceBackground = barContainerColor,
            accentColor = MaterialTheme.colorScheme.primary,
            highContrast = state.look.highContrast,
            modifier = Modifier.testTag("${tagPrefix}_stargate_divider"),
        )
    }
    if (isArtDeco) {
        ArtDecoRuleHeaderDivider(
            modifier = Modifier.testTag("${tagPrefix}_art_deco_divider"),
            metallic = LocalLinkpoint.current.metallic,
            fallbackAccent = MaterialTheme.colorScheme.primary,
            showSteppedTicks = true,
            surfaceBackground = barContainerColor,
        )
    }
    if (isCyberpunk) {
        DesktopCyberpunkBarRule(state, barContainerColor, "${tagPrefix}_cyberpunk_divider")
    }
    if (isPipBoy) {
        PipBoyHeaderTelemetryRule(
            activeIndex = state.selectedDestination.ordinal,
            accentColor = MaterialTheme.colorScheme.primary,
            surfaceBackground = barContainerColor,
            modifier = Modifier
                .fillMaxWidth()
                .height(4.dp)
                .testTag("${tagPrefix}_pipboy_divider"),
        )
    }
    if (showFullBleedFrostedDivider) {
        ThemedHorizontalDivider(
            thickness = chromeRuleWidth,
            modifier = Modifier.testTag("${tagPrefix}_frosted_divider"),
        )
    }
    if (showFullBleedSwissDivider) {
        ThemedHorizontalDivider(
            thickness = chromeRuleWidth,
            modifier = Modifier.testTag("${tagPrefix}_swiss_divider"),
        )
    }
    if (isPressEditorial) {
        if (useDoubleEditorialRule) {
            ThemedHorizontalDivider(
                style = ThemedDividerStyle.DOUBLE_EDITORIAL,
                modifier = Modifier.testTag("${tagPrefix}_press_editorial_divider"),
            )
        } else {
            ThemedHorizontalDivider(
                thickness = chromeRuleWidth,
                modifier = Modifier.testTag("${tagPrefix}_press_editorial_divider"),
            )
        }
    }
}

@Composable
fun DesktopTaskbarFrame(
    isFloatingDock: Boolean,
    dockShape: Shape,
    containerColor: Color,
    contentColor: Color,
    border: BorderStroke?,
    shadowElevation: Dp,
    modifier: Modifier = Modifier,
    applySurfaceTreatment: Boolean = !isFloatingDock,
    allowBorderlessInWireframe: Boolean = false,
    surfaceModifier: Modifier = Modifier,
    backdropColor: Color? = null,
    content: @Composable () -> Unit,
) {
    if (isFloatingDock) {
        Box(modifier = modifier) {
            ThemedSurface(
                modifier = surfaceModifier,
                shape = dockShape,
                containerColor = containerColor,
                contentColor = contentColor,
                border = border,
                useDefaultBorder = false,
                tonalElevation = 0.dp,
                shadowElevation = shadowElevation,
                applySurfaceTreatment = false,
                allowNeutralCardFillNormalization = false,
                backdropColor = backdropColor,
                content = content,
            )
        }
    } else {
        ThemedSurface(
            modifier = modifier.then(surfaceModifier),
            shape = dockShape,
            containerColor = containerColor,
            contentColor = contentColor,
            border = border,
            useDefaultBorder = false,
            allowBorderlessInBrutalist = allowBorderlessInWireframe,
            tonalElevation = 0.dp,
            shadowElevation = shadowElevation,
            applySurfaceTreatment = applySurfaceTreatment,
            allowNeutralCardFillNormalization = false,
            backdropColor = backdropColor,
            content = content,
        )
    }
}
