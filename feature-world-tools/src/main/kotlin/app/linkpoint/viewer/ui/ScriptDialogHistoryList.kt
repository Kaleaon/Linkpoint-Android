package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.core.model.ScriptDialogHistoryEntry
import app.linkpoint.core.model.ScriptDialogHistoryOutcome
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

@Composable
fun ScriptDialogHistoryList(
    entries: List<ScriptDialogHistoryEntry>,
    mutedNotice: String?,
    onReopen: (ScriptDialogHistoryEntry) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val objectFallback = stringResource(ViewerResourceBridge.stringResByName("system_dialog_object_fallback", "Object"))
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("script_dialog_history_list"),
        verticalArrangement = Arrangement.spacedBy(look.densityTokens.listSpacing),
    ) {
        if (!mutedNotice.isNullOrBlank()) {
            ThemedInlineStatusBanner(
                message = mutedNotice,
                tone = StatusBadgeTone.ERROR,
                textStyle = MaterialTheme.typography.bodySmall,
                liveRegionMode = LiveRegionMode.Assertive,
                modifier = Modifier.testTag("script_dialog_history_muted_notice"),
            )
        }
        if (entries.isEmpty()) {
            ThemedInlineStatusBanner(
                message = stringResource(FeatureWorldToolsR.string.script_dialog_history_empty),
                tone = StatusBadgeTone.NEUTRAL,
                textStyle = MaterialTheme.typography.bodyMedium,
                liveRegionMode = null,
                modifier = Modifier
                    .padding(vertical = look.densityTokens.listSpacing)
                    .testTag("script_dialog_history_empty"),
            )
        } else {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(look.cardStackSpacing),
            ) {
                entries.forEachIndexed { index, entry ->
                    val outcomeLabel = when (entry.outcome) {
                        ScriptDialogHistoryOutcome.SELECTED -> stringResource(
                            FeatureWorldToolsR.string.script_dialog_history_outcome_selected,
                            entry.selectedResponse.orEmpty(),
                        )

                        ScriptDialogHistoryOutcome.REPLIED -> stringResource(FeatureWorldToolsR.string.script_dialog_history_outcome_replied)

                        ScriptDialogHistoryOutcome.DISMISSED -> stringResource(FeatureWorldToolsR.string.script_dialog_history_outcome_dismissed)

                        ScriptDialogHistoryOutcome.SUPERSEDED -> stringResource(FeatureWorldToolsR.string.script_dialog_history_outcome_superseded)
                    }
                    ThemedSurface(
                        shape = look.cardShape,
                        role = ThemedSurfaceRole.CARD,
                        containerColor = cs.surfaceContainerHigh,
                        contentColor = cs.onSurface,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("script_dialog_history_item_$index"),
                    ) {
                        val contentCs = MaterialTheme.colorScheme
                        Column(
                            modifier = Modifier.padding(look.densityTokens.cardPadding),
                            verticalArrangement = Arrangement.spacedBy(look.densityTokens.compactSpacing),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = entry.objectName.ifBlank { objectFallback },
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                Spacer(Modifier.width(look.densityTokens.itemSpacing))
                                ThemedSurface(
                                    shape = look.badgeShape,
                                    role = ThemedSurfaceRole.BADGE,
                                    containerColor = contentCs.surfaceContainerLowest,
                                    contentColor = contentCs.onSurfaceVariant,
                                    useDefaultBorder = look.usesWireframeHudChrome,
                                    modifier = Modifier.testTag("script_dialog_history_outcome_$index"),
                                ) {
                                    Text(
                                        text = outcomeLabel,
                                        style = MaterialTheme.typography.labelSmall,
                                        modifier = Modifier.padding(horizontal = look.densityTokens.itemSpacing, vertical = 2.dp),
                                    )
                                }
                            }
                            if (entry.message.isNotBlank()) {
                                Text(
                                    text = entry.message,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = contentCs.onSurfaceVariant,
                                    maxLines = 3,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.End,
                            ) {
                                ThemedButton(
                                    onClick = { onReopen(entry) },
                                    variant = ThemedButtonVariant.TONAL,
                                    modifier = Modifier
                                        .defaultMinSize(minHeight = 48.dp)
                                        .testTag("script_dialog_history_reopen_$index"),
                                ) {
                                    Text(stringResource(ViewerResourceBridge.stringResByName("script_dialog_history_reopen", "Reopen")))
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
