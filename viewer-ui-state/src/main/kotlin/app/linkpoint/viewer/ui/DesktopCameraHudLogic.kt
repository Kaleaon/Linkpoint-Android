package app.linkpoint.viewer.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.linkpoint.core.scene.CameraMode
import app.linkpoint.core.scene.CameraRig
import app.linkpoint.viewer.data.HudOverlayLayoutSettings
import app.linkpoint.viewer.theme.CardStyle
import app.linkpoint.viewer.theme.DesktopAdaptationCameraHudTokens
import app.linkpoint.viewer.theme.DesktopCameraHudTokens
import app.linkpoint.viewer.theme.LayoutPack
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.ShadowPolicy

const val DESKTOP_CAMERA_ORBIT_YAW_STEP_RAD: Float = 0.22f
const val DESKTOP_CAMERA_ORBIT_PITCH_STEP_RAD: Float = 0.14f
val DESKTOP_CAMERA_HUD_WIDTH: Dp = 200.dp
val DESKTOP_CAMERA_HUD_MAX_WIDTH: Dp = 320.dp
val DESKTOP_CAMERA_HUD_DEFAULT_HEIGHT: Dp = 172.dp
val DESKTOP_TASKBAR_HEIGHT: Dp = 48.dp
val DESKTOP_TASKBAR_TOGGLE_DEFAULT_WIDTH: Dp = 108.dp
val DESKTOP_TASKBAR_TOGGLE_RESERVED_WIDTH: Dp = 120.dp

/**
 * Six interactive actions exposed by the 3x2 [DesktopCameraHud] control grid,
 * matching `linkpoint-design/docs/react/src/components/FloatersDesktop.jsx:L271-L485`.
 */
enum class DesktopCameraHudAction {
    ORBIT_UP,
    TOGGLE_MODE,
    ORBIT_DOWN,
    ORBIT_LEFT,
    RESET,
    ORBIT_RIGHT,
}

/**
 * Returns the next [CameraMode] when toggling between `ORB` ([CameraMode.ORBIT]) and
 * `LOOK` ([CameraMode.MOUSELOOK]) from the floating desktop camera HUD.
 */
fun nextDesktopCameraHudMode(currentMode: CameraMode): CameraMode = if (currentMode == CameraMode.MOUSELOOK) CameraMode.ORBIT else CameraMode.MOUSELOOK

/**
 * Applies a [DesktopCameraHudAction] directly to [CameraRig] without touching tool drawers,
 * chat bar visibility, or sound radar suppression.
 */
fun applyDesktopCameraHudAction(
    cameraRig: CameraRig,
    action: DesktopCameraHudAction,
    avatarYawRadians: Float? = null,
) {
    when (action) {
        DesktopCameraHudAction.ORBIT_UP -> cameraRig.orbit(
            deltaYaw = 0f,
            deltaPitch = DESKTOP_CAMERA_ORBIT_PITCH_STEP_RAD,
        )

        DesktopCameraHudAction.ORBIT_DOWN -> cameraRig.orbit(
            deltaYaw = 0f,
            deltaPitch = -DESKTOP_CAMERA_ORBIT_PITCH_STEP_RAD,
        )

        DesktopCameraHudAction.ORBIT_LEFT -> cameraRig.orbit(
            deltaYaw = DESKTOP_CAMERA_ORBIT_YAW_STEP_RAD,
            deltaPitch = 0f,
        )

        DesktopCameraHudAction.ORBIT_RIGHT -> cameraRig.orbit(
            deltaYaw = -DESKTOP_CAMERA_ORBIT_YAW_STEP_RAD,
            deltaPitch = 0f,
        )

        DesktopCameraHudAction.TOGGLE_MODE -> {
            val nextMode = nextDesktopCameraHudMode(cameraRig.mode)
            cameraRig.selectMode(nextMode, avatarYawRadians)
        }

        DesktopCameraHudAction.RESET -> cameraRig.resetToDefault(avatarYawRadians)
    }
}

/**
 * Resolves the shadow elevation for [DesktopCameraHud] from its legacy [DesktopCameraHudTokens.shadow],
 * suppressing drop shadow to `0.dp` for [ShadowPolicy.BEVEL], [ShadowPolicy.NONE], and flat wireframe
 * packs when [flatOverlayChrome] is true.
 */
fun resolveDesktopCameraHudShadowElevation(
    tokens: DesktopCameraHudTokens,
    flatOverlayChrome: Boolean = false,
): Dp = if (flatOverlayChrome) {
    0.dp
} else {
    when (tokens.shadow) {
        ShadowPolicy.NONE -> 0.dp
        ShadowPolicy.BEVEL -> 0.dp
        ShadowPolicy.ELEVATED -> 6.dp
    }
}

/**
 * Resolves the shadow elevation for [DesktopCameraHud] from [DesktopAdaptationCameraHudTokens.shadow].
 */
fun resolveDesktopCameraHudShadowElevation(tokens: DesktopAdaptationCameraHudTokens): Dp = LookResolver.resolveDesktopShadowElevation(tokens.shadow, maxElevation = 12.dp)

/**
 * Resolves the outer [BorderStroke] for [DesktopCameraHud]. Omits the flat border under
 * [ShadowPolicy.BEVEL] so the 2dp [bevel3DFrame] remains unobstructed, and under borderless
 * [CardStyle.TONAL] layouts (`M3_EXPRESSIVE`) whose [LayoutPack.borderWidth] is `<= 0.dp`.
 */
fun resolveDesktopCameraHudBorder(
    tokens: DesktopCameraHudTokens,
    layout: LayoutPack,
    outlineColor: Color,
    highContrast: Boolean = false,
): BorderStroke? = if (
    tokens.shadow == ShadowPolicy.BEVEL ||
    (layout.look.card == CardStyle.TONAL && !highContrast && layout.borderWidth <= 0.dp)
) {
    null
} else {
    LookResolver.borderStroke(
        color = outlineColor,
        width = layout.borderWidth.coerceAtLeast(if (highContrast) 2.dp else 1.dp),
    )
}

/**
 * Resolves the minimum panel width for [DesktopCameraHud] so that the 3x2 grid always preserves
 * scaled [HUD_MIN_TOUCH_TARGET] width per control even on spacious layout packs whose
 * `densityTokens.listSpacing` exceeds the compact 4dp gap, while preserving the exact 200dp
 * default width at 1.0x scale on standard packs.
 */
fun resolveDesktopCameraHudMinWidth(
    gridSpacing: Dp,
    hudScale: Float = HudOverlayLayoutSettings.DEFAULT_CLUSTER_SCALE,
    horizontalPadding: Dp = 8.dp,
): Dp {
    val clampedScale = HudOverlayLayoutSettings.clampClusterScale(hudScale)
    val scaledBaseWidth = (DESKTOP_CAMERA_HUD_WIDTH.value * clampedScale).dp
    val buttonMinSize = computeScaledTouchTargetDp(scale = clampedScale)
    return maxOf(
        scaledBaseWidth,
        // +2.dp for the panel surface border inset so weighted buttons keep the
        // full scaled touch target instead of landing 1dp short at 0.75x.
        horizontalPadding * 2 + buttonMinSize * 3 + gridSpacing * 2 + 2.dp,
    )
}

/**
 * Scaled fallback dimensions for [DesktopCameraHud] and [DesktopCameraHudTaskbarToggle]
 * derived from clamped `desktopCameraHudScale` (`0.75f..1.40f`).
 */
data class DesktopCameraHudScaledFallbackDimensions(
    val panelWidthDp: Dp,
    val panelHeightDp: Dp,
    val taskbarToggleWidthDp: Dp,
    val taskbarToggleReservedWidthDp: Dp,
    val taskbarToggleHeightDp: Dp,
)

/**
 * Computes scaled fallback dimensions for [DesktopCameraHud] and [DesktopCameraHudTaskbarToggle]
 * from [desktopCameraHudScale], clamping out-of-range scales via
 * [HudOverlayLayoutSettings.clampClusterScale] and preserving exact 1.0x constants at default scale.
 */
fun resolveDesktopCameraHudScaledFallbackDimensions(
    desktopCameraHudScale: Float = HudOverlayLayoutSettings.DEFAULT_CLUSTER_SCALE,
): DesktopCameraHudScaledFallbackDimensions {
    val clampedScale = HudOverlayLayoutSettings.clampClusterScale(desktopCameraHudScale)
    val fallbackPanelSpacing = computeScaledHudSpacingDp(
        baseSpacing = 10.dp,
        scale = clampedScale,
        maxSpacing = 14.dp,
    )
    val panelWidthDp = resolveDesktopCameraHudMinWidth(
        gridSpacing = fallbackPanelSpacing,
        hudScale = clampedScale,
    )
    val panelHeightDp = (DESKTOP_CAMERA_HUD_DEFAULT_HEIGHT.value * clampedScale).dp
        .coerceAtLeast(DESKTOP_CAMERA_HUD_DEFAULT_HEIGHT)
    val taskbarToggleWidthDp = if (clampedScale > HudOverlayLayoutSettings.DEFAULT_CLUSTER_SCALE) {
        (DESKTOP_TASKBAR_TOGGLE_DEFAULT_WIDTH.value * clampedScale).dp
    } else {
        DESKTOP_TASKBAR_TOGGLE_DEFAULT_WIDTH
    }
    val taskbarToggleReservedWidthDp = if (clampedScale > HudOverlayLayoutSettings.DEFAULT_CLUSTER_SCALE) {
        maxOf(
            (DESKTOP_TASKBAR_TOGGLE_RESERVED_WIDTH.value * clampedScale).dp,
            taskbarToggleWidthDp,
        )
    } else {
        DESKTOP_TASKBAR_TOGGLE_RESERVED_WIDTH
    }
    val taskbarToggleHeightDp = computeScaledTouchTargetDp(
        scale = clampedScale,
        baseDp = DESKTOP_TASKBAR_HEIGHT,
    )
    return DesktopCameraHudScaledFallbackDimensions(
        panelWidthDp = panelWidthDp,
        panelHeightDp = panelHeightDp,
        taskbarToggleWidthDp = taskbarToggleWidthDp,
        taskbarToggleReservedWidthDp = taskbarToggleReservedWidthDp,
        taskbarToggleHeightDp = taskbarToggleHeightDp,
    )
}
