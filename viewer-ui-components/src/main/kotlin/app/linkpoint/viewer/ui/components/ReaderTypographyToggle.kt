package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.theme.CardStyle
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LocalDyslexiaReadingModeEnabled
import app.linkpoint.viewer.theme.LocalLargeTypeEnabled
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.linkpointFocusRingIndicator
import app.linkpoint.viewer.host.ViewerResourceBridge

const val READER_TYPOGRAPHY_TOGGLE_TEST_TAG: String = "reader_typography_toggle"
const val READER_DYSLEXIA_TOGGLE_TEST_TAG: String = "reader_dyslexia_toggle"

fun resolveReaderTypographyToggleBorder(
    look: ResolvedLook,
    borderColor: Color,
): BorderStroke? = if (LookResolver.isSharpBevel(look) || (look.look.card == CardStyle.TONAL && !look.highContrast)) {
    null
} else {
    look.borderStroke(borderColor, width = look.controlBorderWidth.coerceAtLeast(1.dp))
}

/**
 * Reusable sheet/panel header toggle switching reader body typography between normal and large
 * scale (`Aa NORMAL` / `Aa LARGE`) without mutating the global Large Type setting.
 *
 * Adapts to every Linkpoint [app.linkpoint.viewer.theme.LayoutPack] and Ktheme palette using
 * semantic look/color tokens, enforces a minimum 48dp touch target, and exposes TalkBack
 * toggleable semantics with localized `stateDescription`.
 */
@Composable
fun ReaderTypographyToggle(
    largeText: Boolean,
    onToggle: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    playInteractionSound: Boolean = true,
) {
    val look = LocalLinkpointLook.current
    val cs = MaterialTheme.colorScheme
    val shape = look.chipShape
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed = if (look.usesRetroBevelChrome() || look.usesSkeuomorphTactileBevel()) {
        interactionSource.collectIsPressedAsState().value
    } else {
        false
    }
    val labelText = stringResource(
        if (largeText) {
            ViewerResourceBridge.stringResByName("shell_reader_typography_large", "Aa LARGE")
        } else {
            ViewerResourceBridge.stringResByName("shell_reader_typography_normal", "Aa NORMAL")
        },
    )
    val toggleContentDescription = viewerStringResource("shell_reader_typography_toggle_cd", "Reader text size")
    val toggleStateDescription = stringResource(
        if (largeText) {
            ViewerResourceBridge.stringResByName("shell_reader_typography_state_large", "Large text")
        } else {
            ViewerResourceBridge.stringResByName("shell_reader_typography_state_normal", "Normal text")
        },
    )
    val containerColor = if (largeText) look.chipActiveContainer else look.chipInactiveContainer
    val contentColor = if (largeText) look.chipActiveContent else look.chipInactiveContent
    val borderColor = if (largeText) cs.primary else look.chipBorderColor
    val horizontalPadding = look.densityTokens.menuItemHorizontalPadding.coerceAtLeast(12.dp)

    ThemedSurface(
        modifier = modifier
            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
            .clip(shape)
            .themedInteractiveState(
                interactionSource = interactionSource,
                enabled = enabled,
                shape = shape,
                pointerIcon = PointerIcon.Hand,
            )
            .linkpointFocusRingIndicator(interactionSource = interactionSource, shape = shape)
            .semantics {
                contentDescription = toggleContentDescription
                stateDescription = toggleStateDescription
            }
            .audioToggleable(
                value = largeText,
                interactionSource = interactionSource,
                indication = LocalIndication.current,
                enabled = enabled,
                role = Role.Button,
                sound = if (playInteractionSound) {
                    { nextValue ->
                        if (nextValue) UiInteractionSound.TOGGLE_ON else UiInteractionSound.TOGGLE_OFF
                    }
                } else {
                    { null }
                },
                onValueChange = onToggle,
            )
            .testTag(READER_TYPOGRAPHY_TOGGLE_TEST_TAG),
        role = ThemedSurfaceRole.BADGE,
        shape = shape,
        containerColor = containerColor,
        contentColor = contentColor,
        border = resolveReaderTypographyToggleBorder(look = look, borderColor = borderColor),
        useDefaultBorder = false,
        tonalElevation = 0.dp,
        shadowElevation = 0.dp,
        bevelRaised = !largeText && !isPressed,
        enabled = enabled,
    ) {
        Box(
            modifier = Modifier.padding(horizontal = horizontalPadding),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = labelText,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Bold,
                color = contentColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/**
 * Compact header toggle switching reader body typography into Dyslexia Reading Mode
 * (Atkinson Hyperlegible Next with expanded letter spacing and >= 1.5x line height) without
 * mutating the global setting.
 */
@Composable
fun ReaderDyslexiaToggle(
    dyslexiaEnabled: Boolean,
    onToggle: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    playInteractionSound: Boolean = true,
) {
    val look = LocalLinkpointLook.current
    val cs = MaterialTheme.colorScheme
    val shape = look.chipShape
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed = if (look.usesRetroBevelChrome() || look.usesSkeuomorphTactileBevel()) {
        interactionSource.collectIsPressedAsState().value
    } else {
        false
    }
    val labelText = viewerStringResource("shell_reader_dyslexia_label", "Hyperlegible")
    val toggleContentDescription = viewerStringResource("shell_reader_dyslexia_toggle_cd", "Dyslexia reading mode")
    val toggleStateDescription = stringResource(
        if (dyslexiaEnabled) {
            ViewerResourceBridge.stringResByName("shell_reader_dyslexia_state_on", "Dyslexia reading mode on")
        } else {
            ViewerResourceBridge.stringResByName("shell_reader_dyslexia_state_off", "Dyslexia reading mode off")
        },
    )
    val containerColor = if (dyslexiaEnabled) look.chipActiveContainer else look.chipInactiveContainer
    val contentColor = if (dyslexiaEnabled) look.chipActiveContent else look.chipInactiveContent
    val borderColor = if (dyslexiaEnabled) cs.primary else look.chipBorderColor
    val horizontalPadding = look.densityTokens.menuItemHorizontalPadding.coerceAtLeast(12.dp)

    ThemedSurface(
        modifier = modifier
            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
            .clip(shape)
            .themedInteractiveState(
                interactionSource = interactionSource,
                enabled = enabled,
                shape = shape,
                pointerIcon = PointerIcon.Hand,
            )
            .linkpointFocusRingIndicator(interactionSource = interactionSource, shape = shape)
            .semantics {
                contentDescription = toggleContentDescription
                stateDescription = toggleStateDescription
            }
            .audioToggleable(
                value = dyslexiaEnabled,
                interactionSource = interactionSource,
                indication = LocalIndication.current,
                enabled = enabled,
                role = Role.Button,
                sound = if (playInteractionSound) {
                    { nextValue ->
                        if (nextValue) UiInteractionSound.TOGGLE_ON else UiInteractionSound.TOGGLE_OFF
                    }
                } else {
                    { null }
                },
                onValueChange = onToggle,
            )
            .testTag(READER_DYSLEXIA_TOGGLE_TEST_TAG),
        role = ThemedSurfaceRole.BADGE,
        shape = shape,
        containerColor = containerColor,
        contentColor = contentColor,
        border = resolveReaderTypographyToggleBorder(look = look, borderColor = borderColor),
        useDefaultBorder = false,
        tonalElevation = 0.dp,
        shadowElevation = 0.dp,
        bevelRaised = !dyslexiaEnabled && !isPressed,
        enabled = enabled,
    ) {
        Box(
            modifier = Modifier.padding(horizontal = horizontalPadding),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = labelText,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Bold,
                color = contentColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/**
 * Wraps a reader sheet or panel body in a locally scoped [MaterialTheme] typography,
 * [LocalLargeTypeEnabled], and [LocalDyslexiaReadingModeEnabled] provider when [enabled] is `true`,
 * leaving outer sheet chrome and global settings unchanged.
 */
@Composable
fun ReaderTypographyScopedBody(
    enabled: Boolean,
    largeText: Boolean,
    dyslexiaReadingModeEnabled: Boolean = LocalDyslexiaReadingModeEnabled.current,
    content: @Composable () -> Unit,
) {
    if (!enabled) {
        content()
        return
    }
    val pack = LocalLinkpointLayout.current
    val scopedTypography = remember(pack.key, largeText, dyslexiaReadingModeEnabled) {
        LayoutPacks.typographyFor(
            pack = pack,
            largeTypeEnabled = largeText,
            dyslexiaReadingModeEnabled = dyslexiaReadingModeEnabled,
        )
    }
    CompositionLocalProvider(
        LocalLargeTypeEnabled provides largeText,
        LocalDyslexiaReadingModeEnabled provides dyslexiaReadingModeEnabled,
    ) {
        MaterialTheme(
            colorScheme = MaterialTheme.colorScheme,
            shapes = MaterialTheme.shapes,
            typography = scopedTypography,
            content = content,
        )
    }
}
