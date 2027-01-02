package app.linkpoint.viewer.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.AccountAccentColor
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.AccountRoleBadgePill
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.rememberResolvedAccountAccentColor
import app.linkpoint.viewer.ui.components.themedBorder

internal data class HeaderAccountIdentity(
    val residentLabel: String,
    val accentPreset: AccountAccentColor?,
    val roleBadge: String?,
    val accentColor: Color?,
)

@Composable
internal fun rememberHeaderAccountIdentity(
    host: ViewerHost?,
    savedAccounts: List<app.linkpoint.viewer.data.SavedAccountProfile>,
    surfaceColor: Color,
): HeaderAccountIdentity {
    val activeResidentLabel = host?.activeAccountLabel().orEmpty()
    val activeAccountProfile = remember(savedAccounts, host?.prefs?.gridKey, activeResidentLabel) {
        if (host == null || activeResidentLabel.isBlank()) {
            null
        } else {
            savedAccounts.firstOrNull { account ->
                account.gridKey == host.prefs.gridKey &&
                    account.residentName.equals(activeResidentLabel, ignoreCase = true)
            }
        }
    }
    val accentPreset = remember(activeAccountProfile, host?.prefs?.gridKey, activeResidentLabel) {
        activeAccountProfile?.resolvedAccentColor()
            ?: if (host != null && activeResidentLabel.isNotBlank()) {
                AccountAccentColor.defaultForIdentity(host.prefs.gridKey, activeResidentLabel)
            } else {
                null
            }
    }
    val accentColor = accentPreset?.let { preset ->
        rememberResolvedAccountAccentColor(accent = preset, surfaceColor = surfaceColor)
    }
    return HeaderAccountIdentity(
        residentLabel = activeResidentLabel,
        accentPreset = accentPreset,
        roleBadge = activeAccountProfile?.sanitizedRoleBadge(),
        accentColor = accentColor,
    )
}

@Composable
internal fun HeaderAccountHubSlot(
    compactStatusPills: Boolean,
    activeResidentLabel: String,
    activeAccountRoleBadge: String?,
    activeAccountAccentColor: Color?,
    presenceDotColor: Color,
    presenceStatusLabel: String,
    actionMinSize: Dp,
    retroActionColors: androidx.compose.material3.IconButtonColors?,
    onOpenAccountHub: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    if (!compactStatusPills && activeAccountRoleBadge != null && activeAccountAccentColor != null) {
        AccountRoleBadgePill(
            label = activeAccountRoleBadge,
            accentColor = activeAccountAccentColor,
            surfaceColor = cs.surface,
            modifier = Modifier
                .padding(end = LocalLinkpointDensity.current.microSpacing)
                .testTag("topbar_account_identity_badge"),
        )
    }
    ThemedIconButton(
        onClick = onOpenAccountHub,
        colors = retroActionColors,
        minSize = actionMinSize,
        // ui-audio-quiet: opening account hub sheet emits modal transition audio
        playInteractionSound = false,
        modifier = Modifier
            .testTag("topbar_account_hub_button")
            .minimumInteractiveComponentSize(),
    ) {
        AccountAvatarWithPresenceDot(
            accentColor = activeAccountAccentColor,
            defaultIconTint = cs.onSurface,
            presenceDotColor = presenceDotColor,
            presenceDotBorderColor = cs.surface,
            presenceDotSize = 9.dp,
            contentDescription = if (activeAccountRoleBadge != null && activeResidentLabel.isNotBlank()) {
                stringResource(
                    R.string.topbar_account_identity_cd,
                    activeResidentLabel,
                    activeAccountRoleBadge,
                )
            } else {
                stringResource(R.string.shell_root_account_menu, presenceStatusLabel)
            },
        )
    }
}

@Composable
internal fun AccountAvatarWithPresenceDot(
    accentColor: Color?,
    defaultIconTint: Color,
    presenceDotColor: Color,
    presenceDotBorderColor: Color,
    presenceDotSize: Dp,
    contentDescription: String?,
    iconSize: Dp? = null,
) {
    val ringShape = LocalLinkpointLook.current.badgeShape
    Box(contentAlignment = Alignment.BottomEnd) {
        Box(
            modifier = Modifier.then(
                if (accentColor != null) {
                    Modifier
                        .clip(ringShape)
                        .themedBorder(
                            color = accentColor,
                            width = LocalLinkpointLook.current.emphasisBorderWidth(2.dp),
                            shape = ringShape,
                            allowOnTonal = true,
                        )
                        .padding(2.dp)
                } else {
                    Modifier
                },
            ),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = LinkpointIcons.Avatar.AccountCircle,
                contentDescription = contentDescription,
                tint = accentColor ?: defaultIconTint,
                modifier = if (iconSize != null) Modifier.size(iconSize) else Modifier,
            )
        }
        Box(
            modifier = Modifier
                .size(presenceDotSize)
                .clip(ringShape)
                .background(presenceDotColor)
                .themedBorder(
                    color = presenceDotBorderColor,
                    width = LocalLinkpointLook.current.emphasisBorderWidth(1.5.dp),
                    shape = ringShape,
                    allowOnTonal = true,
                ),
        )
    }
}

@Composable
internal fun CompanionAltAccentDotsRow(
    companionAlts: List<app.linkpoint.viewer.CompanionAltState>,
    savedAccounts: List<app.linkpoint.viewer.data.SavedAccountProfile>,
    surfaceColor: Color,
) {
    val altDotShape = LocalLinkpointLook.current.badgeShape
    Row(
        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointDensity.current.microSpacing),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        companionAlts.take(4).forEach { alt ->
            val altProfile = savedAccounts.firstOrNull {
                it.normalizedIdentity() == alt.accountScope
            } ?: alt.profile
            val altDotColor = rememberResolvedAccountAccentColor(
                accent = altProfile.resolvedAccentColor(),
                surfaceColor = surfaceColor,
            )
            Box(
                modifier = Modifier
                    .size(8.dp)
                    .clip(altDotShape)
                    .background(altDotColor, altDotShape),
            )
        }
    }
}
