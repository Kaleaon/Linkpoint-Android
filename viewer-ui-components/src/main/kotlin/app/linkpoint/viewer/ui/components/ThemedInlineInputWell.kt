package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.theme.LocalHighContrastEnabled
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.ResolvedLook

/**
 * Resolved visual treatment family for an inline search or chat input well.
 */
enum class ThemedInlineInputWellTreatment {
    RETRO_SUNKEN,
    SKEUOMORPH_RECESSED,
    NON_BEVEL,
}

/**
 * Pure specification resolved by [resolveThemedInlineInputWellSpec] for unit testing and
 * deterministic modifier dispatch across theme families and high-contrast mode.
 */
data class ThemedInlineInputWellSpec(
    val treatment: ThemedInlineInputWellTreatment,
    val drawSkeuomorphRecessedWellBrush: Boolean,
    val drawSkeuomorphRim: Boolean,
    val applyTestTag: Boolean,
)

/**
 * Resolves which inline input well treatment applies for [look] and [highContrast].
 */
fun resolveThemedInlineInputWellSpec(
    look: ResolvedLook,
    highContrast: Boolean = look.highContrast,
): ThemedInlineInputWellSpec = when {
    look.retroControlBevel.enabled -> ThemedInlineInputWellSpec(
        treatment = ThemedInlineInputWellTreatment.RETRO_SUNKEN,
        drawSkeuomorphRecessedWellBrush = false,
        drawSkeuomorphRim = false,
        applyTestTag = true,
    )

    look.usesSkeuomorphTactileBevel() -> ThemedInlineInputWellSpec(
        treatment = ThemedInlineInputWellTreatment.SKEUOMORPH_RECESSED,
        drawSkeuomorphRecessedWellBrush = !highContrast,
        drawSkeuomorphRim = true,
        applyTestTag = true,
    )

    else -> ThemedInlineInputWellSpec(
        treatment = ThemedInlineInputWellTreatment.NON_BEVEL,
        drawSkeuomorphRecessedWellBrush = false,
        drawSkeuomorphRim = false,
        applyTestTag = false,
    )
}

/**
 * Shared skin-aware inline input well modifier for inline search and chat bars:
 * - Retro bevel themes (`NavChrome.WIN95_CLASSIC`, `NavChrome.WINAMP_CLASSIC`): delegates to
 *   [Modifier.retroInputWell] to preserve sharp sunken bevels, `look.inputContainer` fill,
 *   compact inner padding, and [testTag].
 * - Skeuomorph (`ResolvedLook.usesSkeuomorphTactileBevel`): clips to [shape], fills with
 *   [containerColor] (falling back to `look.inputContainer`), applies [skeuomorphRecessedWellBrush]
 *   unless high-contrast mode is active, and draws recessed [skeuomorphRoundedBevelForShape] with
 *   `raised = false` and `drawRim = true` (so `RoundedTactileBevelNode` enforces the 2.dp rim floor
 *   in high-contrast mode).
 * - Non-bevel themes: when [applyNonBevelChrome] is `true`, applies optional [containerColor],
 *   [borderColor] via [Modifier.themedBorder], and [contentPadding] without attaching [testTag].
 */
@Composable
fun Modifier.themedInlineInputWell(
    look: ResolvedLook = LocalLinkpointLook.current,
    shape: Shape = look.inputShape,
    containerColor: Color? = null,
    borderColor: Color? = null,
    enabled: Boolean = true,
    contentPadding: PaddingValues? = null,
    skeuomorphContentPadding: PaddingValues? = contentPadding,
    applyNonBevelChrome: Boolean = true,
    testTag: String? = null,
): Modifier {
    val highContrast = LocalHighContrastEnabled.current || look.highContrast
    val spec = resolveThemedInlineInputWellSpec(
        look = look,
        highContrast = highContrast,
    )
    return when (spec.treatment) {
        ThemedInlineInputWellTreatment.RETRO_SUNKEN -> retroInputWell(
            look = look,
            testTag = testTag,
        )

        ThemedInlineInputWellTreatment.SKEUOMORPH_RECESSED -> {
            val layout = LocalLinkpointLayout.current
            val lp = LocalLinkpoint.current
            val cs = MaterialTheme.colorScheme
            val resolvedContainerColor = containerColor ?: look.inputContainer
            val wellBase = this
                .clip(shape)
                .background(color = resolvedContainerColor, shape = shape)
            val wellWithLighting = if (spec.drawSkeuomorphRecessedWellBrush) {
                val recessedLighting = resolveSkeuomorphRecessedLighting(
                    isLight = lp.isLight,
                    scrim = cs.scrim,
                    surfaceContainerLowest = cs.surfaceContainerLowest,
                    specularHighlight = lp.specularHighlight,
                    highContrast = false,
                    enabled = enabled,
                )
                val wellBrush = skeuomorphRecessedWellBrush(recessedLighting)
                wellBase.drawWithContent {
                    drawContent()
                    val outline = shape.createOutline(size, layoutDirection, this)
                    drawOutline(outline = outline, brush = wellBrush)
                }
            } else {
                wellBase
            }
            val wellWithBevel = wellWithLighting.skeuomorphRoundedBevelForShape(
                shape = shape,
                fallbackCornerRadius = layout.cornerSmall.coerceAtLeast(8.dp),
                raised = false,
                drawRim = spec.drawSkeuomorphRim,
                rimColor = borderColor,
                omitBottomEdgeWhenFlat = false,
                clipToShape = false,
                enabled = enabled,
            )
            val wellWithTag = if (testTag != null) wellWithBevel.testTag(testTag) else wellWithBevel
            if (skeuomorphContentPadding != null) {
                wellWithTag.padding(skeuomorphContentPadding)
            } else {
                wellWithTag
            }
        }

        ThemedInlineInputWellTreatment.NON_BEVEL -> {
            if (!applyNonBevelChrome) {
                this
            } else {
                var styled = this
                if (containerColor != null || borderColor != null) {
                    styled = styled.clip(shape)
                }
                if (containerColor != null) {
                    styled = styled.background(color = containerColor, shape = shape)
                }
                if (borderColor != null) {
                    styled = styled.themedBorder(color = borderColor, shape = shape)
                }
                if (contentPadding != null) {
                    styled = styled.padding(contentPadding)
                }
                styled
            }
        }
    }
}
