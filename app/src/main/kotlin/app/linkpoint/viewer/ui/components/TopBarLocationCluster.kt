package app.linkpoint.viewer.ui.components

import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import app.linkpoint.core.tools.RegionRatingKind
import app.linkpoint.viewer.R
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.ParcelRestrictionFlag
import app.linkpoint.viewer.ui.ParcelStatusSnapshot

@StringRes
internal fun ParcelRestrictionFlag.labelRes(): Int = when (this) {
    ParcelRestrictionFlag.NO_FLY -> R.string.shell_topbar_parcel_restriction_no_fly
    ParcelRestrictionFlag.NO_BUILD -> R.string.shell_topbar_parcel_restriction_no_build
    ParcelRestrictionFlag.NO_SCRIPTS -> R.string.shell_topbar_parcel_restriction_no_scripts
    ParcelRestrictionFlag.NO_VOICE -> R.string.shell_topbar_parcel_restriction_no_voice
    ParcelRestrictionFlag.NO_PUSH -> R.string.shell_topbar_parcel_restriction_no_push
    ParcelRestrictionFlag.DAMAGE -> R.string.shell_topbar_parcel_restriction_damage
    ParcelRestrictionFlag.FOR_SALE -> R.string.shell_topbar_parcel_restriction_for_sale
}

internal fun ParcelRestrictionFlag.icon(): ImageVector = when (this) {
    ParcelRestrictionFlag.NO_FLY -> LinkpointIcons.Avatar.Fly
    ParcelRestrictionFlag.NO_BUILD -> LinkpointIcons.Action.BuildTools
    ParcelRestrictionFlag.NO_SCRIPTS -> LinkpointIcons.Status.ScriptsDisabled
    ParcelRestrictionFlag.NO_VOICE -> LinkpointIcons.Media.VoiceMicOff
    ParcelRestrictionFlag.NO_PUSH -> LinkpointIcons.Action.BlockBan
    ParcelRestrictionFlag.DAMAGE -> LinkpointIcons.Status.Dangerous
    ParcelRestrictionFlag.FOR_SALE -> LinkpointIcons.World.ForSale
}

@Composable
internal fun localizedMaturityLabel(kind: RegionRatingKind): String? = when (kind) {
    RegionRatingKind.GENERAL -> stringResource(R.string.settings_maturity_option_general)

    RegionRatingKind.MODERATE -> stringResource(R.string.settings_maturity_option_moderate)

    RegionRatingKind.ADULT -> stringResource(R.string.settings_maturity_option_adult)

    RegionRatingKind.OFFLINE,
    RegionRatingKind.WATER,
    RegionRatingKind.UNKNOWN,
    -> null
}

@Composable
internal fun maturityBadgeColors(kind: RegionRatingKind): Pair<Color, Color> {
    val cs = MaterialTheme.colorScheme
    return when (kind) {
        RegionRatingKind.GENERAL -> cs.tertiaryContainer to cs.onTertiaryContainer

        RegionRatingKind.MODERATE -> cs.primaryContainer to cs.onPrimaryContainer

        RegionRatingKind.ADULT -> cs.errorContainer to cs.onErrorContainer

        RegionRatingKind.OFFLINE,
        RegionRatingKind.WATER,
        RegionRatingKind.UNKNOWN,
        -> cs.surfaceContainerHigh to cs.onSurfaceVariant
    }
}

/**
 * Tappable two-line top bar location cluster showing the region maturity badge, region name,
 * parcel name, and up to three compact parcel restriction icons with a `+N` overflow indicator.
 */
@Composable
fun TopBarLocationCluster(
    snapshot: ParcelStatusSnapshot,
    titleText: String,
    fallbackSubtitle: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    titleStyle: TextStyle = MaterialTheme.typography.titleMedium,
    titleColor: Color = Color.Unspecified,
    titleFontWeight: FontWeight? = null,
    titleLetterSpacing: TextUnit = TextUnit.Unspecified,
    titleTextAlign: TextAlign? = null,
    titleContentDescription: String? = null,
    titleSemanticText: String? = null,
    subtitleStyle: TextStyle = MaterialTheme.typography.labelSmall,
    subtitleColor: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    subtitleFontWeight: FontWeight? = null,
    subtitleMaxWidth: Dp = Dp.Unspecified,
    collapseToSingleLine: Boolean = false,
    showInlineSubtitle: Boolean = true,
) {
    val cs = MaterialTheme.colorScheme
    val densityTokens = LocalLinkpointDensity.current
    val look = LocalLinkpointLook.current
    val visibleRestrictions = snapshot.visibleRestrictions()
    val overflowCount = snapshot.overflowRestrictionCount()
    val maturityLabel = if (snapshot.hideLocation) null else localizedMaturityLabel(snapshot.maturityKind)
    val openDetailsAction = stringResource(R.string.shell_topbar_parcel_open_details_action)
    val clusterDescription = stringResource(
        R.string.shell_topbar_location_cluster_cd,
        titleContentDescription ?: titleText,
    )
    val resolvedSubtitle = when {
        snapshot.hideLocation -> ""
        !snapshot.parcelName.isNullOrBlank() -> snapshot.parcelName.orEmpty()
        else -> fallbackSubtitle
    }

    Column(
        modifier = modifier
            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
            .clip(look.tileShape)
            .clickable(
                role = Role.Button,
                onClickLabel = openDetailsAction,
                onClick = onClick,
            )
            .semantics {
                contentDescription = clusterDescription
            }
            .padding(horizontal = densityTokens.microSpacing, vertical = 2.dp)
            .testTag("top_bar_location_cluster"),
        verticalArrangement = Arrangement.Center,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(densityTokens.compactSpacing),
        ) {
            val badgeText = snapshot.maturityBadge
            if (!snapshot.hideLocation && badgeText != null) {
                val (badgeBg, badgeFg) = maturityBadgeColors(snapshot.maturityKind)
                val badgeCd = stringResource(
                    R.string.shell_topbar_maturity_badge_cd,
                    maturityLabel ?: badgeText,
                )
                ThemedSurface(
                    role = ThemedSurfaceRole.BADGE,
                    shape = look.badgeShape,
                    containerColor = badgeBg,
                    contentColor = badgeFg,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 18.dp, minHeight = 18.dp)
                        .semantics { contentDescription = badgeCd }
                        .testTag("top_bar_maturity_badge"),
                ) {
                    Box(
                        modifier = Modifier.padding(
                            horizontal = densityTokens.microSpacing,
                            vertical = 1.dp,
                        ),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = badgeText,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = badgeFg,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            Text(
                text = titleText,
                modifier = Modifier
                    .weight(1f, fill = false)
                    .then(if (titleTextAlign != null) Modifier.fillMaxWidth() else Modifier)
                    .semantics {
                        heading()
                        if (titleSemanticText != null) {
                            text = AnnotatedString(titleSemanticText)
                        }
                        if (titleContentDescription != null) {
                            contentDescription = titleContentDescription
                        }
                    },
                style = titleStyle,
                color = titleColor,
                fontWeight = titleFontWeight,
                letterSpacing = titleLetterSpacing,
                textAlign = titleTextAlign,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Icon(
                imageVector = LinkpointIcons.Nav.ChevronDown,
                contentDescription = null,
                tint = if (subtitleColor != Color.Unspecified) subtitleColor else cs.onSurfaceVariant,
                modifier = Modifier.size(18.dp),
            )
        }
        val showSecondLine = !collapseToSingleLine &&
            showInlineSubtitle &&
            !snapshot.hideLocation &&
            (resolvedSubtitle.isNotBlank() || visibleRestrictions.isNotEmpty())
        if (showSecondLine) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(densityTokens.microSpacing),
            ) {
                if (resolvedSubtitle.isNotBlank()) {
                    Text(
                        text = resolvedSubtitle,
                        modifier = Modifier
                            .weight(1f, fill = false)
                            .then(
                                if (subtitleMaxWidth != Dp.Unspecified) {
                                    Modifier.widthIn(max = subtitleMaxWidth)
                                } else {
                                    Modifier
                                },
                            )
                            .testTag("top_bar_parcel_name"),
                        style = subtitleStyle,
                        color = subtitleColor,
                        fontWeight = subtitleFontWeight,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (visibleRestrictions.isNotEmpty()) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(densityTokens.microSpacing),
                    ) {
                        visibleRestrictions.forEach { flag ->
                            val iconTint = if (flag == ParcelRestrictionFlag.DAMAGE) {
                                cs.error
                            } else if (subtitleColor != Color.Unspecified) {
                                subtitleColor
                            } else {
                                cs.onSurfaceVariant
                            }
                            Icon(
                                imageVector = flag.icon(),
                                contentDescription = stringResource(flag.labelRes()),
                                tint = iconTint,
                                modifier = Modifier
                                    .size(14.dp)
                                    .testTag("top_bar_restriction_icon_${flag.name.lowercase()}"),
                            )
                        }
                        if (overflowCount > 0) {
                            val overflowCd = pluralStringResource(
                                R.plurals.shell_topbar_parcel_restrictions_more_cd,
                                overflowCount,
                                overflowCount,
                            )
                            Text(
                                text = "+$overflowCount",
                                style = MaterialTheme.typography.labelSmall,
                                color = if (subtitleColor != Color.Unspecified) subtitleColor else cs.onSurfaceVariant,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier
                                    .semantics { contentDescription = overflowCd }
                                    .testTag("top_bar_restriction_overflow"),
                            )
                        }
                    }
                }
            }
        }
    }
}
