package app.linkpoint.viewer.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.ui.components.ThemedSurface

@Composable
internal fun DesktopTaskbarFrame(
    isFloatingDock: Boolean,
    dockShape: Shape,
    containerColor: Color,
    contentColor: Color,
    border: BorderStroke?,
    shadowElevation: Dp,
    applySurfaceTreatment: Boolean = !isFloatingDock,
    modifier: Modifier = Modifier,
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
