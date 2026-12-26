package app.linkpoint.viewer.ui

import androidx.compose.material3.ColorScheme
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import app.linkpoint.viewer.theme.ContainerTone
import app.linkpoint.viewer.theme.subtleContainerTint

@Immutable
internal data class FeaturedComboChipColors(
    val containerColor: Color,
    val contentColor: Color,
    val labelColor: Color,
    val borderColor: Color,
)

internal fun resolveFeaturedComboChipColors(
    colorScheme: ColorScheme,
    selected: Boolean,
    highContrast: Boolean = false,
): FeaturedComboChipColors = FeaturedComboChipColors(
    containerColor = if (selected) {
        colorScheme.subtleContainerTint(ContainerTone.PRIMARY, highContrast = highContrast)
    } else {
        colorScheme.surfaceContainerLow
    },
    contentColor = colorScheme.onSurface,
    labelColor = if (selected) colorScheme.primary else colorScheme.onSurface,
    borderColor = if (selected) colorScheme.primary else colorScheme.outlineVariant,
)
