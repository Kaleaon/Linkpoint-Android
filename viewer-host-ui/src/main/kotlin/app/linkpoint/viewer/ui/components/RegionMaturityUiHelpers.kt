package app.linkpoint.viewer.ui.components

import androidx.annotation.StringRes
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import app.linkpoint.core.tools.RegionRatingKind
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.ui.ParcelRestrictionFlag
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

@StringRes
fun ParcelRestrictionFlag.labelRes(): Int = when (this) {
    ParcelRestrictionFlag.NO_FLY -> UiComponentsR.string.shell_topbar_parcel_restriction_no_fly
    ParcelRestrictionFlag.NO_BUILD -> UiComponentsR.string.shell_topbar_parcel_restriction_no_build
    ParcelRestrictionFlag.NO_SCRIPTS -> UiComponentsR.string.shell_topbar_parcel_restriction_no_scripts
    ParcelRestrictionFlag.NO_VOICE -> UiComponentsR.string.shell_topbar_parcel_restriction_no_voice
    ParcelRestrictionFlag.NO_PUSH -> UiComponentsR.string.shell_topbar_parcel_restriction_no_push
    ParcelRestrictionFlag.DAMAGE -> UiComponentsR.string.shell_topbar_parcel_restriction_damage
    ParcelRestrictionFlag.FOR_SALE -> UiComponentsR.string.shell_topbar_parcel_restriction_for_sale
}

fun ParcelRestrictionFlag.icon(): ImageVector = when (this) {
    ParcelRestrictionFlag.NO_FLY -> LinkpointIcons.Avatar.Fly
    ParcelRestrictionFlag.NO_BUILD -> LinkpointIcons.Action.BuildTools
    ParcelRestrictionFlag.NO_SCRIPTS -> LinkpointIcons.Status.ScriptsDisabled
    ParcelRestrictionFlag.NO_VOICE -> LinkpointIcons.Media.VoiceMicOff
    ParcelRestrictionFlag.NO_PUSH -> LinkpointIcons.Action.BlockBan
    ParcelRestrictionFlag.DAMAGE -> LinkpointIcons.Status.Dangerous
    ParcelRestrictionFlag.FOR_SALE -> LinkpointIcons.World.ForSale
}

@Composable
fun localizedMaturityLabel(kind: RegionRatingKind): String? = when (kind) {
    RegionRatingKind.GENERAL -> stringResource(UiComponentsR.string.settings_maturity_option_general)

    RegionRatingKind.MODERATE -> stringResource(UiComponentsR.string.settings_maturity_option_moderate)

    RegionRatingKind.ADULT -> stringResource(UiComponentsR.string.settings_maturity_option_adult)

    RegionRatingKind.OFFLINE,
    RegionRatingKind.WATER,
    RegionRatingKind.UNKNOWN,
    -> null
}

@Composable
fun maturityBadgeColors(kind: RegionRatingKind): Pair<Color, Color> {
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
