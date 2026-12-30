package app.linkpoint.viewer.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Box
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
import app.linkpoint.viewer.ui.components.StargateTacticalColors
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedSurface

/** Renders pack-specific edge divider rules shared by [DesktopMenuBar] and [DesktopTaskbar]. */
@Composable
internal fun DesktopBarPackEdgeDividers(
    state: ShellChromeState,
    barContainerColor: Color,
    chromeRuleWidth: Dp,
    lcarsSweepColors: LcarsDesktopSweepColors?,
    lcarsEndCapShape: Shape,
    stargateColors: StargateTacticalColors?,
    isArtDeco: Boolean,
    isCyberpunk: Boolean,
    tagPrefix: String,
) {
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    if (lcarsSweepColors != null) {
        LcarsSweepBar(
            height = 6.dp,
            primaryColor = lcarsSweepColors.primarySweepColor,
            secondaryColor = lcarsSweepColors.secondarySweepColor,
            tertiaryColor = lcarsSweepColors.tertiarySweepColor,
            endCapShape = lcarsEndCapShape,
            modifier = Modifier.clearAndSetSemantics {
                testTag = "${tagPrefix}_lcars_sweep_bar"
            },
        )
    }
    if (stargateColors != null) {
        ThemedHorizontalDivider(
            thickness = chromeRuleWidth,
            color = stargateColors.divider,
            modifier = Modifier.testTag("${tagPrefix}_stargate_divider"),
        )
    }
    if (isArtDeco) {
        ArtDecoRuleHeaderDivider(
            modifier = Modifier.testTag("${tagPrefix}_art_deco_divider"),
            metallic = lp.metallic,
            fallbackAccent = cs.primary,
            showSteppedTicks = true,
            surfaceBackground = barContainerColor,
        )
    }
    if (isCyberpunk) {
        DesktopCyberpunkBarRule(state, barContainerColor, "${tagPrefix}_cyberpunk_divider")
    }
}

@Composable
internal fun DesktopTaskbarFrame(
    isFloatingDock: Boolean,
    dockShape: Shape,
    containerColor: Color,
    contentColor: Color,
    border: BorderStroke?,
    shadowElevation: Dp,
    modifier: Modifier = Modifier,
    applySurfaceTreatment: Boolean = !isFloatingDock,
    surfaceModifier: Modifier = Modifier,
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
            tonalElevation = 0.dp,
            shadowElevation = shadowElevation,
            applySurfaceTreatment = applySurfaceTreatment,
            allowNeutralCardFillNormalization = false,
            content = content,
        )
    }
}
