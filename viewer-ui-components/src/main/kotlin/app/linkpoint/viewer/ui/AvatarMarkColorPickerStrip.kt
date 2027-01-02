package app.linkpoint.viewer.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.linkpoint.core.scene.MiniMapMarkColor
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.themedSurfaceTint
import app.linkpoint.viewer.ui.components.ThemedAccordionBodyContainer
import app.linkpoint.viewer.ui.components.ThemedActionChip
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedRadioChipGroup
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.UiInteractionSound
import app.linkpoint.viewer.ui.components.audioSelectable
import app.linkpoint.viewer.ui.components.themedBorder
import app.linkpoint.viewer.ui.components.themedInteractiveState
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

@StringRes
fun MiniMapMarkColor.labelRes(): Int = when (this) {
    MiniMapMarkColor.RED -> UiComponentsR.string.world_minimap_mark_color_red
    MiniMapMarkColor.GREEN -> UiComponentsR.string.world_minimap_mark_color_green
    MiniMapMarkColor.BLUE -> UiComponentsR.string.world_minimap_mark_color_blue
    MiniMapMarkColor.PURPLE -> UiComponentsR.string.world_minimap_mark_color_purple
    MiniMapMarkColor.YELLOW -> UiComponentsR.string.world_minimap_mark_color_yellow
}

private fun MiniMapMarkColor.testTagSuffix(): String = when (this) {
    MiniMapMarkColor.RED -> "red"
    MiniMapMarkColor.GREEN -> "green"
    MiniMapMarkColor.BLUE -> "blue"
    MiniMapMarkColor.PURPLE -> "purple"
    MiniMapMarkColor.YELLOW -> "yellow"
}

/**
 * Inline reflowing Mark color swatch strip (five 48dp circular swatches with contrast-safe
 * checkmark state plus a Clear chip) shared by Mini-Map callout and Radar action bar.
 */
@Composable
fun AvatarMarkColorPickerStrip(
    selectedColor: MiniMapMarkColor?,
    onSelectColor: (MiniMapMarkColor) -> Unit,
    onClearColor: () -> Unit,
    testTagPrefix: String,
    modifier: Modifier = Modifier,
    embeddedInAccordion: Boolean = false,
) {
    val density = LocalLinkpointDensity.current
    val cs = MaterialTheme.colorScheme
    val stripSurface = cs.surfaceContainerLowest
    val stripContainerColor = MaterialTheme.colorScheme.themedSurfaceTint(stripSurface, alpha = 0.90f, opaqueFallback = stripSurface)
    val stripPadding = PaddingValues(horizontal = density.microSpacing, vertical = 2.dp)
    val stripModifier = modifier
        .fillMaxWidth()
        .testTag("${testTagPrefix}_picker_strip")
    val stripBody: @Composable (Modifier) -> Unit = { contentModifier ->
        val contentCs = MaterialTheme.colorScheme
        ThemedFlowActionRow(
            modifier = contentModifier,
            horizontalSpacing = 2.dp,
            verticalSpacing = 2.dp,
        ) {
            val look = LocalLinkpointLook.current
            val swatchShape = look.swatchShape
            ThemedRadioChipGroup(
                horizontalSpacing = 2.dp,
                verticalSpacing = 2.dp,
                fillMaxWidth = false,
                modifier = Modifier.testTag("${testTagPrefix}_swatch_group"),
            ) {
                for (preset in MiniMapMarkColor.entries) {
                    val isSelected = selectedColor == preset
                    val swatchLabel = stringResource(preset.labelRes())
                    val swatchColor = rememberContrastSafeContactColor(
                        colorArgb = preset.argb,
                        surface = stripSurface,
                        minRatio = look.chromeFloor,
                    )
                    val checkTint = remember(swatchColor, contentCs.onPrimary, contentCs.onSurface, look.textFloor) {
                        contactSetSwatchCheckTint(swatchColor, contentCs.onPrimary, contentCs.onSurface, textFloor = look.textFloor)
                    }
                    val swatchInteraction = remember { MutableInteractionSource() }
                    Box(
                        modifier = Modifier
                            .size(48.dp)
                            .clip(swatchShape)
                            .themedInteractiveState(
                                interactionSource = swatchInteraction,
                                enabled = true,
                                shape = swatchShape,
                            )
                            .audioSelectable(
                                selected = isSelected,
                                interactionSource = swatchInteraction,
                                indication = LocalIndication.current,
                                role = Role.RadioButton,
                                sound = UiInteractionSound.SELECTION_TICK,
                                suppressWhenSelected = false,
                            ) { onSelectColor(preset) }
                            .semantics {
                                contentDescription = swatchLabel
                            }
                            .testTag("${testTagPrefix}_swatch_${preset.testTagSuffix()}"),
                        contentAlignment = Alignment.Center,
                    ) {
                        Box(
                            modifier = Modifier
                                .size(30.dp)
                                .clip(swatchShape)
                                .background(swatchColor)
                                .themedBorder(
                                    color = if (isSelected) contentCs.onSurface else contentCs.outlineVariant,
                                    width = if (isSelected) look.emphasisBorderWidth() else 1.dp,
                                    shape = swatchShape,
                                    allowOnTonal = true,
                                ),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (isSelected) {
                                Icon(
                                    imageVector = LinkpointIcons.Status.Confirm,
                                    contentDescription = null,
                                    tint = checkTint,
                                    modifier = Modifier.size(16.dp),
                                )
                            }
                        }
                    }
                }
            }
            val clearLabel = stringResource(UiComponentsR.string.world_minimap_mark_clear)
            ThemedActionChip(
                label = clearLabel,
                onClick = onClearColor,
                enabled = selectedColor != null,
                accent = contentCs.secondary,
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag("${testTagPrefix}_clear_button"),
            )
        }
    }
    if (embeddedInAccordion) {
        ThemedAccordionBodyContainer(
            modifier = stripModifier,
            containerColor = stripContainerColor,
            boxedContentPadding = stripPadding,
        ) { contentPadding ->
            stripBody(Modifier.padding(contentPadding))
        }
    } else {
        ThemedSurface(
            modifier = stripModifier,
            role = ThemedSurfaceRole.TILE,
            containerColor = stripContainerColor,
            contentPadding = stripPadding,
        ) {
            stripBody(Modifier)
        }
    }
}
