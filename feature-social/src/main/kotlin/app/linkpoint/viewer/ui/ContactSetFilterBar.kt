package app.linkpoint.viewer.ui

import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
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
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.core.model.Friend
import app.linkpoint.core.tools.ContactSet
import app.linkpoint.core.tools.ContactSets
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalFocusRingShape
import app.linkpoint.viewer.theme.LocalHighContrastEnabled
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LocalTonalContainerTier
import app.linkpoint.viewer.theme.linkpointFocusRingIndicator
import app.linkpoint.viewer.theme.resolveTintedSurfaceText
import app.linkpoint.viewer.ui.components.HapticEffect
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.UiInteractionSound
import app.linkpoint.viewer.ui.components.audioSelectable
import app.linkpoint.viewer.ui.components.hairlineChipTabUnderline
import app.linkpoint.viewer.ui.components.rememberThemedControlStateTokens
import app.linkpoint.viewer.ui.components.rememberUiAudioPerformer
import app.linkpoint.viewer.ui.components.resolveHairlineChipTabTokens
import app.linkpoint.viewer.ui.components.resolveThemedCardRuleAwareHorizontalPadding
import app.linkpoint.viewer.ui.components.resolveThemedSurfaceContainerColor
import app.linkpoint.viewer.ui.components.themedInteractiveState
import app.linkpoint.feature.social.R as FeatureSocialR

/**
 * Horizontal Contact Sets filter bar shown in [FriendsScreen].
 */
@Composable
fun ContactSetFilterBar(
    sets: List<ContactSet>,
    selectedSetId: String?,
    friends: List<Friend>,
    onSelectSet: (String?) -> Unit,
    onOpenManager: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val highContrast = LocalHighContrastEnabled.current || look.highContrast
    val friendKeys = remember(friends) {
        friends.mapNotNull { ContactSets.normalizeUuid(it.id) }.toHashSet()
    }
    LazyRow(
        modifier = modifier
            .fillMaxWidth()
            .testTag("contact_sets_filter_bar"),
        contentPadding = PaddingValues(horizontal = LocalLinkpointDensity.current.screenPadding, vertical = LocalLinkpointDensity.current.compactSpacing),
        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        item(key = "all") {
            val selected = selectedSetId == null
            val allLabel = stringResource(FeatureSocialR.string.social_contact_sets_all)
            if (!look.chipsEnabled) {
                ContactSetHairlineFilterTab(
                    selected = selected,
                    accent = look.chipActiveContainer,
                    testTag = "contact_sets_filter_all",
                    onClick = { onSelectSet(null) },
                ) { contentColor ->
                    Text(
                        text = allLabel,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                        color = contentColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            } else {
                ThemedChip(
                    label = allLabel,
                    checked = selected,
                    onClick = { onSelectSet(null) },
                    modifier = Modifier.testTag("contact_sets_filter_all"),
                )
            }
        }
        items(sets, key = { it.id }) { set ->
            val memberCount = remember(set.memberIds, friendKeys) {
                if (friendKeys.isEmpty()) set.memberIds.size else set.memberIds.count { it in friendKeys }
            }
            val selected = selectedSetId == set.id
            val swatch = Color(set.colorArgb)
            if (!look.chipsEnabled) {
                ContactSetHairlineFilterTab(
                    selected = selected,
                    accent = swatch,
                    testTag = "contact_sets_filter_${set.id}",
                    onClick = { onSelectSet(if (selected) null else set.id) },
                ) { contentColor ->
                    Box(
                        modifier = Modifier
                            .size(9.dp)
                            .clip(look.swatchShape)
                            .background(swatch),
                    )
                    Text(
                        text = "${set.name} ($memberCount)",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                        color = contentColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (!set.notifyPresence) {
                        Icon(
                            imageVector = LinkpointIcons.Comms.NotificationsMuted,
                            contentDescription = stringResource(FeatureSocialR.string.social_contact_sets_alerts_muted),
                            tint = contentColor,
                            modifier = Modifier.size(14.dp),
                        )
                    }
                }
            } else {
                val chipColors = if (selected) {
                    cs.resolveTintedSurfaceText(
                        look = look,
                        tintColor = swatch,
                        tintAlpha = 0.24f,
                        preferredContentColor = cs.onSurface,
                        preferredSecondaryContentColor = cs.onSurfaceVariant,
                        preferredBorderColor = swatch,
                        highContrast = highContrast,
                    )
                } else {
                    null
                }
                val performUiAudio = rememberUiAudioPerformer()
                val requestedContainerColor = chipColors?.containerColor ?: cs.surfaceContainerHigh
                val resolvedContainerColor = resolveThemedSurfaceContainerColor(
                    look = look,
                    colorScheme = cs,
                    role = ThemedSurfaceRole.CARD,
                    containerColor = requestedContainerColor,
                    parentTonalTier = LocalTonalContainerTier.current,
                )
                ThemedSurface(
                    onClick = {
                        performUiAudio(UiInteractionSound.SELECTION_TICK)
                        onSelectSet(if (selected) null else set.id)
                    },
                    shape = look.badgeShape,
                    selected = selected,
                    containerColor = requestedContainerColor,
                    border = chipColors?.borderColor?.let {
                        look.borderStroke(
                            color = it,
                            width = if (selected) look.emphasisBorderWidth(1.5.dp) else look.controlBorderWidth,
                        )
                    },
                    playInteractionSound = false,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .clip(look.badgeShape)
                        .semantics {
                            role = Role.Button
                            this.selected = selected
                        }
                        .testTag("contact_sets_filter_${set.id}"),
                ) {
                    val contentCs = MaterialTheme.colorScheme
                    Row(
                        modifier = Modifier.padding(
                            horizontal = resolveThemedCardRuleAwareHorizontalPadding(
                                look = look,
                                defaultHorizontal = LocalLinkpointDensity.current.screenPadding,
                                containerColor = resolvedContainerColor,
                            ),
                            vertical = LocalLinkpointDensity.current.rowVerticalPadding,
                        ),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(look.densityTokens.compactSpacing),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(9.dp)
                                .clip(look.swatchShape)
                                .background(swatch),
                        )
                        Text(
                            text = "${set.name} ($memberCount)",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                            color = chipColors?.contentColor ?: contentCs.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (!set.notifyPresence) {
                            Icon(
                                imageVector = LinkpointIcons.Comms.NotificationsMuted,
                                contentDescription = stringResource(FeatureSocialR.string.social_contact_sets_alerts_muted),
                                tint = chipColors?.secondaryContentColor ?: contentCs.onSurfaceVariant,
                                modifier = Modifier.size(14.dp),
                            )
                        }
                    }
                }
            }
        }
        item(key = "manage") {
            ThemedChip(
                label = stringResource(ViewerResourceBridge.stringResByName("social_contact_sets_manage")),
                icon = LinkpointIcons.System.Sliders,
                onClick = onOpenManager,
                modifier = Modifier.testTag("contact_sets_manage_button"),
            )
        }
    }
}

@Composable
private fun ContactSetHairlineFilterTab(
    selected: Boolean,
    accent: Color,
    testTag: String,
    onClick: () -> Unit,
    content: @Composable RowScope.(contentColor: Color) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val highContrast = LocalHighContrastEnabled.current || look.highContrast
    val stateTokens = rememberThemedControlStateTokens()
    val underlineAccent = ColorContrast.ensureMinContrast(accent, cs.surface, look.chromeFloor)
    val hairlineTokens = resolveHairlineChipTabTokens(
        selected = selected,
        enabled = true,
        look = look,
        colorScheme = cs,
        highContrast = highContrast,
        stateTokens = stateTokens,
        accent = underlineAccent,
    )
    val interactionSource = remember { MutableInteractionSource() }
    CompositionLocalProvider(LocalFocusRingShape provides hairlineTokens.shape) {
        Box(
            modifier = Modifier
                .minimumInteractiveComponentSize()
                .defaultMinSize(minHeight = 48.dp)
                .linkpointFocusRingIndicator(interactionSource, shape = hairlineTokens.shape)
                .clip(hairlineTokens.shape)
                .background(hairlineTokens.containerColor)
                .hairlineChipTabUnderline(hairlineTokens)
                .themedInteractiveState(
                    interactionSource = interactionSource,
                    enabled = true,
                    shape = hairlineTokens.shape,
                    pointerIcon = PointerIcon.Hand,
                    stateTokens = stateTokens,
                    drawBorder = false,
                )
                .audioSelectable(
                    selected = selected,
                    interactionSource = interactionSource,
                    indication = LocalIndication.current,
                    role = Role.Button,
                    sound = UiInteractionSound.SELECTION_TICK,
                    suppressWhenSelected = false,
                    hapticEffect = HapticEffect.SELECTION_TICK,
                    onClick = onClick,
                )
                .testTag(testTag),
            contentAlignment = Alignment.Center,
        ) {
            Row(
                modifier = Modifier.padding(
                    horizontal = LocalLinkpointDensity.current.menuItemHorizontalPadding,
                    vertical = LocalLinkpointDensity.current.controlVerticalPadding,
                ),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(look.densityTokens.compactSpacing),
            ) {
                content(hairlineTokens.contentColor)
            }
        }
    }
}
