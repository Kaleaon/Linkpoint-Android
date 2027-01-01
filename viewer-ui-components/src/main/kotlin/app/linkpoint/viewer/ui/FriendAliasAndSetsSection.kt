package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.linkpoint.core.model.Friend
import app.linkpoint.core.tools.ContactSet
import app.linkpoint.core.tools.ContactSets
import app.linkpoint.core.tools.ResolvedContactSetInfo
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

/**
 * Friend detail section for assigning a private alias and toggling multi-set Contact Set memberships.
 */
@Composable
fun FriendAliasAndSetsSection(
    friend: Friend,
    resolved: ResolvedContactSetInfo,
    allSets: List<ContactSet>,
    onSaveAlias: (String?) -> Unit,
    onToggleSetMembership: (setId: String, isMember: Boolean) -> Unit,
    onOpenSetsManager: () -> Unit,
    modifier: Modifier = Modifier,
    showTopDivider: Boolean = true,
) {
    val cs = MaterialTheme.colorScheme
    var aliasDraft by remember(friend.id, resolved.alias) { mutableStateOf(resolved.alias.orEmpty()) }
    val memberSetIds = remember(resolved.sets) { resolved.sets.map { it.id }.toHashSet() }
    val aliasChanged = ContactSets.sanitizeAlias(aliasDraft) != resolved.alias.orEmpty()

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
    ) {
        if (showTopDivider) {
            ThemedHorizontalDivider()
        }
        ThemedSectionTitle(title = stringResource(UiComponentsR.string.social_contact_sets_alias_section))
        if (resolved.hasAlias && !friend.name.isNullOrBlank()) {
            Text(
                text = stringResource(UiComponentsR.string.social_contact_sets_alias_resident_name, friend.name ?: "—"),
                style = MaterialTheme.typography.bodySmall,
                color = cs.onSurfaceVariant,
            )
        }
        ThemedTextField(
            value = aliasDraft,
            onValueChange = { aliasDraft = it.take(ContactSets.MAX_ALIAS_LENGTH) },
            label = { Text(stringResource(UiComponentsR.string.social_contact_sets_alias_label)) },
            singleLine = true,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("friend_alias_input"),
        )
        ThemedFlowActionRow(
            horizontalSpacing = LocalLinkpointLook.current.densityTokens.listSpacing,
            verticalSpacing = LocalLinkpointLook.current.densityTokens.listSpacing,
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            ThemedButton(
                enabled = aliasChanged,
                onClick = { onSaveAlias(aliasDraft) },
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("friend_alias_save_button"),
            ) {
                Text(stringResource(ViewerResourceBridge.stringResByName("social_contact_sets_save", "Save")))
            }
            if (resolved.hasAlias) {
                ThemedButton(
                    onClick = {
                        aliasDraft = ""
                        onSaveAlias(null)
                    },
                    variant = ThemedButtonVariant.TEXT,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("friend_alias_clear_button"),
                ) {
                    Text(stringResource(UiComponentsR.string.social_contact_sets_clear))
                }
            }
        }

        ThemedHorizontalDivider()
        ThemedSectionTitle(title = stringResource(ViewerResourceBridge.stringResByName("social_contact_sets_title", "Contact Sets")))
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            for (set in allSets) {
                val isMember = set.id in memberSetIds
                ThemedChip(
                    label = set.name,
                    accent = Color(set.colorArgb),
                    checked = isMember,
                    onClick = { onToggleSetMembership(set.id, !isMember) },
                    modifier = Modifier.testTag("friend_set_chip_${set.id}"),
                )
            }
            ThemedChip(
                label = stringResource(ViewerResourceBridge.stringResByName("social_contact_sets_manage", "Manage sets")),
                icon = LinkpointIcons.System.Sliders,
                onClick = onOpenSetsManager,
                modifier = Modifier.testTag("friend_detail_manage_sets_button"),
            )
        }
    }
}

/**
 * Computes a WCAG AA contrast-verified checkmark tint for a selected Contact Set swatch
 * using semantic theme foreground tokens.
 */
fun contactSetSwatchCheckTint(
    swatchColor: Color,
    preferred: Color,
    alternate: Color,
    textFloor: Double = ColorContrast.WCAG_AA_TEXT,
): Color = ColorContrast.bestOnColor(
    container = swatchColor,
    preferred = preferred,
    alternate = alternate,
    minRatio = textFloor,
)
