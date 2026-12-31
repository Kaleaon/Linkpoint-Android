package app.linkpoint.viewer.ui

import androidx.compose.ui.graphics.vector.ImageVector
import app.linkpoint.core.mcp.QuickRoutineIcon
import app.linkpoint.viewer.theme.LinkpointIcons

fun QuickRoutineIcon.toMaterialIcon(): ImageVector = when (this) {
    QuickRoutineIcon.PHOTO_CAMERA -> LinkpointIcons.Media.Camera
    QuickRoutineIcon.MUSIC_NOTE -> LinkpointIcons.Media.MusicNote
    QuickRoutineIcon.BATTERY_SAVER -> LinkpointIcons.System.BatterySaver
    QuickRoutineIcon.DARK_MODE -> LinkpointIcons.System.DarkMode
    QuickRoutineIcon.SHIELD -> LinkpointIcons.System.PermissionsShield
    QuickRoutineIcon.CHECKROOM -> LinkpointIcons.Avatar.Outfit
    QuickRoutineIcon.ACCESSIBILITY -> LinkpointIcons.System.Accessibility
    QuickRoutineIcon.WB_SUNNY -> LinkpointIcons.World.EnvironmentSun
    QuickRoutineIcon.PLACE -> LinkpointIcons.World.LocationPlace
    QuickRoutineIcon.TUNE -> LinkpointIcons.System.Sliders
    QuickRoutineIcon.AUTO_AWESOME -> LinkpointIcons.System.EffectsSparkle
}
