package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.RetroControlBevelTokens
import app.linkpoint.viewer.theme.linkpointFocusRingIndicator

internal fun resolveToolPanelCloseIconTint(
    tint: Color,
    closeEnabled: Boolean,
    closeStyle: PanelCloseStyle,
    stateTokens: ThemedControlStateTokens,
    hostBackgroundColor: Color? = null,
): Color {
    if (closeEnabled) return tint
    val rawDisabled = tint.copy(alpha = stateTokens.disabledAlpha)
    if (closeStyle != PanelCloseStyle.ICON_BUTTON) return rawDisabled
    val hostBg = hostBackgroundColor?.takeIf {
        it != Color.Transparent && it != Color.Unspecified && it.alpha >= 1f
    }?.copy(alpha = 1f) ?: return rawDisabled
    val composited = ColorContrast.compositeOver(rawDisabled, hostBg)
    return ColorContrast.ensureMinContrast(
        fg = composited,
        bg = hostBg,
        minRatio = ColorContrast.chromeFloor(stateTokens.highContrast),
    )
}

@Composable
internal fun ToolPanelCloseButton(
    onClose: () -> Unit,
    contentDescription: String,
    closeStyle: PanelCloseStyle,
    tint: Color,
    iconSize: Dp?,
    closeTestTag: String? = null,
    playInteractionSound: Boolean = true,
    closeEnabled: Boolean = true,
    hostBackgroundColor: Color? = LocalThemedContainerBackgroundColor.current,
) {
    val cs = MaterialTheme.colorScheme
    val stateTokens = rememberThemedControlStateTokens()
    val performUiAudio = rememberUiAudioPerformer()
    val effectiveTint = resolveToolPanelCloseIconTint(
        tint = tint,
        closeEnabled = closeEnabled,
        closeStyle = closeStyle,
        stateTokens = stateTokens,
        hostBackgroundColor = hostBackgroundColor,
    )
    val handleClose = {
        if (closeEnabled) {
            if (playInteractionSound) {
                performUiAudio(UiInteractionSound.BUTTON_TAP)
            }
            onClose()
        }
    }
    val tagModifier = Modifier.testTag(closeTestTag ?: "tool_panel_close")
    when (closeStyle) {
        PanelCloseStyle.ICON_BUTTON -> ThemedIconButton(
            onClick = handleClose,
            enabled = closeEnabled,
            modifier = Modifier
                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                .minimumInteractiveComponentSize()
                .then(tagModifier),
            playInteractionSound = false,
        ) {
            Icon(
                imageVector = LinkpointIcons.Action.Close,
                contentDescription = contentDescription,
                tint = effectiveTint,
                modifier = if (iconSize != null) Modifier.size(iconSize) else Modifier,
            )
        }

        PanelCloseStyle.BEVELED_SQUARE -> {
            val look = LocalLinkpointLook.current
            val retroBevel = look.retroControlBevel
            val interactionSource = remember { MutableInteractionSource() }
            val isPressed by interactionSource.collectIsPressedAsState()
            val squareSize = if (retroBevel.enabled) retroBevel.closeButtonSize else 28.dp
            val bevelThickness = if (retroBevel.enabled) retroBevel.thickness else 2.dp
            val raised = resolveRetroCloseBevelRaised(isPressed = isPressed, tokens = retroBevel)
            Box(
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .themedInteractiveState(
                        interactionSource = interactionSource,
                        enabled = closeEnabled,
                        shape = RectangleShape,
                        drawBorder = false,
                    )
                    .linkpointFocusRingIndicator(interactionSource, shape = RectangleShape)
                    .audioClickable(
                        interactionSource = interactionSource,
                        indication = ripple(bounded = false),
                        enabled = closeEnabled,
                        role = Role.Button,
                        sound = null,
                        onClick = handleClose,
                    )
                    .then(tagModifier),
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    modifier = Modifier
                        .size(squareSize)
                        .clip(RectangleShape)
                        .themedEnabledState(closeEnabled)
                        .then(
                            if (retroBevel.enabled) {
                                Modifier.retroBevelChrome(
                                    look = look,
                                    polarity = if (raised) RetroBevelPolarity.RAISED else RetroBevelPolarity.PRESSED,
                                )
                            } else {
                                Modifier.bevel3DFrame(raised = raised, thickness = bevelThickness) // guardrail-allow-raw-bevel3d: non-retro BEVELED_SQUARE fallback
                            },
                        )
                        .background(cs.surfaceContainer)
                        .testTag("tool_panel_close_bevel_square"),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Action.Close,
                        contentDescription = contentDescription,
                        tint = tint,
                        modifier = Modifier.size(iconSize ?: 13.dp),
                    )
                }
            }
        }
    }
}

internal fun resolveRetroCloseBevelRaised(
    isPressed: Boolean,
    tokens: RetroControlBevelTokens,
): Boolean = if (isPressed) tokens.sunkenPolarity else tokens.raisedPolarity
