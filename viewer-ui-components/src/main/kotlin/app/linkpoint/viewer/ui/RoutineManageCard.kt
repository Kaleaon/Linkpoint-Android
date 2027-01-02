package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.core.mcp.QuickRoutine
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

@Composable
fun RoutineManageCard(
    routine: QuickRoutine,
    isRunning: Boolean,
    canRun: Boolean,
    canMoveUp: Boolean,
    canMoveDown: Boolean,
    nfcAvailable: Boolean,
    onRun: () -> Unit,
    onWriteNfcTag: (() -> Unit)?,
    onPinShortcut: (() -> Unit)?,
    onEdit: () -> Unit,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
    onDelete: (() -> Unit)?,
    onShare: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    val stepCountLabel = if (isRunning) {
        pluralStringResource(ViewerResourceBridge.pluralResByName("quick_routines_step_count_running", "%1\$d step · Running", "%1\$d steps · Running"), routine.steps.size, routine.steps.size)
    } else {
        pluralStringResource(ViewerResourceBridge.pluralResByName("quick_routines_step_count", "%1\$d step", "%1\$d steps"), routine.steps.size, routine.steps.size)
    }

    ThemedCard(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("automation_routine_card_${routine.id}"),
    ) {
        val contentCs = MaterialTheme.colorScheme
        val density = LocalLinkpointLook.current.densityTokens
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(density.listSpacing),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
            ) {
                Icon(
                    imageVector = routine.icon.toMaterialIcon(),
                    contentDescription = null,
                    tint = if (isRunning) contentCs.primary else contentCs.onSurfaceVariant,
                    modifier = Modifier.size(22.dp),
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = routine.localizedName(),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = "$stepCountLabel · ${LocalizedQuickRoutines.localizedStepsSummary(context, routine)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = contentCs.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                ThemedButton(
                    onClick = onRun,
                    enabled = canRun,
                    variant = ThemedButtonVariant.TONAL,
                    contentPadding = PaddingValues(
                        horizontal = LocalLinkpointDensity.current.screenPadding,
                        vertical = LocalLinkpointDensity.current.compactSpacing,
                    ),
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("automation_routine_run_${routine.id}"),
                ) {
                    Icon(LinkpointIcons.Media.Play, contentDescription = null, modifier = Modifier.size(16.dp))
                    Text(stringResource(UiComponentsR.string.automation_run_button))
                }
            }

            ThemedFlowActionRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalSpacing = 4.dp,
            ) {
                if (nfcAvailable && onWriteNfcTag != null) {
                    ThemedButton(
                        onClick = onWriteNfcTag,
                        variant = ThemedButtonVariant.TEXT,
                        contentPadding = PaddingValues(
                            horizontal = LocalLinkpointDensity.current.listSpacing,
                            vertical = LocalLinkpointDensity.current.microSpacing,
                        ),
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("automation_routine_nfc_${routine.id}"),
                    ) {
                        Icon(LinkpointIcons.Inventory.Tag, contentDescription = null, modifier = Modifier.size(16.dp))
                        Text(stringResource(UiComponentsR.string.automation_nfc_write_button))
                    }
                }
                if (onPinShortcut != null) {
                    ThemedButton(
                        onClick = onPinShortcut,
                        variant = ThemedButtonVariant.TEXT,
                        contentPadding = PaddingValues(
                            horizontal = LocalLinkpointDensity.current.listSpacing,
                            vertical = LocalLinkpointDensity.current.microSpacing,
                        ),
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("automation_routine_pin_${routine.id}"),
                    ) {
                        Icon(LinkpointIcons.Action.Pin, contentDescription = null, modifier = Modifier.size(16.dp))
                        Text(stringResource(UiComponentsR.string.automation_pin_shortcut_button))
                    }
                }
                if (onShare != null) {
                    ThemedButton(
                        onClick = onShare,
                        variant = ThemedButtonVariant.TEXT,
                        contentPadding = PaddingValues(
                            horizontal = LocalLinkpointDensity.current.listSpacing,
                            vertical = LocalLinkpointDensity.current.microSpacing,
                        ),
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("automation_routine_share_${routine.id}"),
                    ) {
                        Icon(LinkpointIcons.Action.Share, contentDescription = null, modifier = Modifier.size(16.dp))
                        Text(stringResource(UiComponentsR.string.automation_share_button))
                    }
                }
                if (!routine.isBuiltIn) {
                    ThemedIconButton(
                        onClick = onMoveUp,
                        enabled = canMoveUp,
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .testTag("automation_routine_up_${routine.id}"),
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.Nav.ArrowUpward,
                            contentDescription = stringResource(UiComponentsR.string.automation_move_up_cd),
                        )
                    }
                    ThemedIconButton(
                        onClick = onMoveDown,
                        enabled = canMoveDown,
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .testTag("automation_routine_down_${routine.id}"),
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.Nav.ArrowDownward,
                            contentDescription = stringResource(UiComponentsR.string.automation_move_down_cd),
                        )
                    }
                }
                ThemedButton(
                    onClick = onEdit,
                    variant = ThemedButtonVariant.TEXT,
                    contentPadding = PaddingValues(
                        horizontal = LocalLinkpointDensity.current.listSpacing,
                        vertical = LocalLinkpointDensity.current.microSpacing,
                    ),
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("automation_routine_edit_${routine.id}"),
                ) {
                    Text(
                        stringResource(
                            if (routine.isBuiltIn) {
                                ViewerResourceBridge.stringResByName("automation_duplicate_button", "Duplicate")
                            } else {
                                UiComponentsR.string.automation_edit_button
                            },
                        ),
                    )
                }
                if (onDelete != null) {
                    ThemedButton(
                        onClick = onDelete,
                        variant = ThemedButtonVariant.TEXT,
                        contentPadding = PaddingValues(
                            horizontal = LocalLinkpointDensity.current.listSpacing,
                            vertical = LocalLinkpointDensity.current.microSpacing,
                        ),
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("automation_routine_delete_${routine.id}"),
                    ) {
                        Text(stringResource(UiComponentsR.string.automation_delete_button))
                    }
                }
            }
        }
    }
}
