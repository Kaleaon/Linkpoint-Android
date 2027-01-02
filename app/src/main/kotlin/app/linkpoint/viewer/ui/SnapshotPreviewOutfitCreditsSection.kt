package app.linkpoint.viewer.ui

import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.R
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.HapticEffect
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedDividerStyle
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import app.linkpoint.viewer.world.SnapshotOutfitCredit
import app.linkpoint.viewer.world.SnapshotOutfitCreditsFormatter
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

/**
 * Opt-in outfit credits toggle, per-item selection editor, and one-tap Copy Style Card action
 * for [SnapshotPreviewSheet]. HUD attachments stay hidden and unchecked by default until the
 * resident explicitly expands them and opts in per item.
 */
@Composable
internal fun SnapshotPreviewOutfitCreditsSection(
    includeOutfitCredits: Boolean,
    onIncludeOutfitCreditsChange: (Boolean) -> Unit,
    outfitCredits: List<SnapshotOutfitCredit>,
    onToggleCreditIncluded: (index: Int, included: Boolean) -> Unit,
    enabled: Boolean,
    onCopyStyleCardFeedback: (String) -> Unit,
    performHaptic: (HapticEffect) -> Unit,
) {
    val ctx = LocalContext.current
    val density = LocalLinkpointDensity.current
    val look = LocalLinkpointLook.current
    val spacing = look.densityTokens.listSpacing

    ThemedSwitchRow(
        title = stringResource(R.string.snapshot_preview_include_outfit_credits_label),
        checked = includeOutfitCredits,
        onCheckedChange = onIncludeOutfitCreditsChange,
        modifier = Modifier.testTag("snapshot_preview_include_outfit_credits_toggle"),
        summary = stringResource(R.string.snapshot_preview_include_outfit_credits_summary),
        enabled = enabled,
    )

    if (!includeOutfitCredits) return

    var showHudItems by remember { mutableStateOf(false) }
    val hudCount = remember(outfitCredits) { outfitCredits.count { it.isHud } }
    val selectedCount = remember(outfitCredits) { outfitCredits.count { it.included } }
    val visibleIndexedCredits = remember(outfitCredits, showHudItems) {
        outfitCredits.mapIndexedNotNull { idx, credit ->
            if (!credit.isHud || showHudItems) idx to credit else null
        }
    }
    val formattedStyleCard = remember(outfitCredits) {
        SnapshotOutfitCreditsFormatter.formatStyleCard(outfitCredits)
    }

    ThemedSurface(
        role = ThemedSurfaceRole.TILE,
        enabled = enabled,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("snapshot_preview_outfit_credits_editor"),
    ) {
        val cs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(density.sectionSpacing),
            verticalArrangement = Arrangement.spacedBy(spacing),
        ) {
            if (outfitCredits.isEmpty()) {
                Text(
                    text = stringResource(R.string.snapshot_preview_outfit_credits_empty),
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.onSurfaceVariant,
                    modifier = Modifier.testTag("snapshot_preview_outfit_credits_empty"),
                )
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = pluralStringResource(
                            R.plurals.snapshot_preview_outfit_credits_selected_count,
                            outfitCredits.size,
                            selectedCount,
                            outfitCredits.size,
                        ),
                        style = MaterialTheme.typography.labelMedium,
                        color = cs.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("snapshot_preview_outfit_credits_count"),
                    )
                    if (hudCount > 0) {
                        ThemedChip(
                            label = stringResource(
                                if (showHudItems) {
                                    R.string.snapshot_preview_outfit_credits_hide_huds
                                } else {
                                    R.string.snapshot_preview_outfit_credits_show_huds
                                },
                                hudCount,
                            ),
                            selected = showHudItems,
                            onClick = { showHudItems = !showHudItems },
                            enabled = enabled,
                            modifier = Modifier.testTag("snapshot_preview_outfit_credits_toggle_huds"),
                        )
                    }
                }

                ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)

                val unknownCreatorLabel = stringResource(R.string.snapshot_preview_outfit_credits_unknown_creator)
                for ((idx, credit) in visibleIndexedCredits) {
                    val creatorLabel = credit.normalizedCreatorName() ?: unknownCreatorLabel
                    val slotLabel = credit.normalizedSlot()
                    val summaryText = if (slotLabel.isNotEmpty()) {
                        stringResource(
                            R.string.snapshot_preview_outfit_credits_slot_creator,
                            slotLabel,
                            creatorLabel,
                        )
                    } else {
                        creatorLabel
                    }
                    ThemedSwitchRow(
                        title = credit.normalizedItemName(),
                        checked = credit.included,
                        onCheckedChange = { checked -> onToggleCreditIncluded(idx, checked) },
                        modifier = Modifier.testTag("snapshot_preview_outfit_credit_item_$idx"),
                        summary = summaryText,
                        enabled = enabled,
                    )
                }

                ThemedButton(
                    onClick = {
                        val card = formattedStyleCard ?: return@ThemedButton
                        val clipLabel = ctx.getString(FeatureWorldToolsR.string.snapshot_preview_style_card_clip_label)
                        val clipboard = ctx.getSystemService(ClipboardManager::class.java)
                        clipboard?.setPrimaryClip(ClipData.newPlainText(clipLabel, card))
                        val copiedMsg = ctx.getString(R.string.snapshot_preview_style_card_copied)
                        performHaptic(HapticEffect.CONFIRM)
                        onCopyStyleCardFeedback(copiedMsg)
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("snapshot_preview_copy_style_card"),
                    variant = ThemedButtonVariant.TONAL,
                    enabled = enabled && formattedStyleCard != null,
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Action.Copy,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(density.listSpacing))
                    Text(
                        text = stringResource(R.string.snapshot_preview_copy_style_card_action),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}
