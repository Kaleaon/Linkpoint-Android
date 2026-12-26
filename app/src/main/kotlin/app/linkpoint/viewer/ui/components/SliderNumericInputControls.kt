package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import app.linkpoint.viewer.R
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.linkpointFocusRingIndicator

@Composable
internal fun SliderNumericValueChip(
    label: String,
    chipDisplayText: String,
    formattedValue: String,
    enabled: Boolean,
    hasDefaultValue: Boolean,
    valueChipTestTag: String?,
    focusRequester: FocusRequester,
    onEdit: () -> Unit,
    onResetToDefault: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val performUiAudio = rememberUiAudioPerformer()
    val editCd = stringResource(R.string.settings_outfits_appearance_edit_slider_value_cd, label)
    val chipBorder = resolveSliderNumericValueChipBorder(
        look = LocalLinkpointLook.current,
        outlineColor = cs.outlineVariant,
    )
    if (hasDefaultValue) {
        val resetActionLabel = stringResource(R.string.shell_slider_reset_default_action, label)
        val chipShape = MaterialTheme.shapes.medium
        val chipInteractionSource = remember { MutableInteractionSource() }
        val resolvedChipColors = rememberSliderNumericValueChipColors(enabled, cs, chipBorder)
        ThemedSurface(
            role = ThemedSurfaceRole.BADGE,
            shape = chipShape,
            containerColor = resolvedChipColors.containerColor,
            contentColor = resolvedChipColors.contentColor,
            border = resolvedChipColors.border,
            modifier = Modifier
                .defaultMinSize(
                    minWidth = AccessibleControlsDefaults.MIN_CONTROL_ROW_HEIGHT,
                    minHeight = AccessibleControlsDefaults.MIN_CONTROL_ROW_HEIGHT,
                )
                .linkpointFocusRingIndicator(chipInteractionSource, shape = chipShape),
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .defaultMinSize(
                        minWidth = AccessibleControlsDefaults.MIN_CONTROL_ROW_HEIGHT,
                        minHeight = AccessibleControlsDefaults.MIN_CONTROL_ROW_HEIGHT,
                    )
                    .focusRequester(focusRequester)
                    // ui-audio-primitive: AccessibleActionTile wraps combinedClickable with UI audio
                    .combinedClickable(
                        interactionSource = chipInteractionSource,
                        indication = LocalIndication.current,
                        enabled = enabled,
                        role = Role.Button,
                        onClick = {
                            if (enabled) {
                                performUiAudio(UiInteractionSound.BUTTON_TAP)
                                onEdit()
                            }
                        },
                        onDoubleClick = {
                            if (enabled) {
                                onResetToDefault()
                            }
                        },
                    )
                    .semantics(mergeDescendants = true) {
                        contentDescription = editCd
                        stateDescription = formattedValue
                        if (enabled) {
                            customActions = listOf(
                                CustomAccessibilityAction(resetActionLabel) {
                                    onResetToDefault()
                                    true
                                },
                            )
                        }
                    }
                    .then(valueChipTestTag?.let { Modifier.testTag(it) } ?: Modifier)
                    .padding(horizontal = LocalLinkpointDensity.current.textButtonHorizontalPadding, vertical = LocalLinkpointDensity.current.microSpacing),
            ) {
                Text(
                    text = chipDisplayText,
                    style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                    color = if (enabled) cs.onSurface else cs.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    } else {
        ThemedClickableSurface(
            onClick = {
                if (enabled) {
                    onEdit()
                }
            },
            enabled = enabled,
            shape = MaterialTheme.shapes.medium,
            color = cs.surfaceContainerHigh,
            border = chipBorder,
            modifier = Modifier
                .defaultMinSize(
                    minWidth = AccessibleControlsDefaults.MIN_CONTROL_ROW_HEIGHT,
                    minHeight = AccessibleControlsDefaults.MIN_CONTROL_ROW_HEIGHT,
                )
                .focusRequester(focusRequester)
                .semantics {
                    role = Role.Button
                    contentDescription = editCd
                    stateDescription = formattedValue
                }
                .then(valueChipTestTag?.let { Modifier.testTag(it) } ?: Modifier),
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.textButtonHorizontalPadding, vertical = LocalLinkpointDensity.current.microSpacing),
            ) {
                Text(
                    text = chipDisplayText,
                    style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                    color = if (enabled) cs.onSurface else cs.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
