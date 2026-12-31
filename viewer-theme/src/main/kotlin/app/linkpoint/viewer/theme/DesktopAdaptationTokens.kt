package app.linkpoint.viewer.theme

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Desktop window header style from `layout-schema.v3.json` (`desktopAdaptation.windowChrome.headerStyle`). */
enum class DesktopHeaderStyle {
    STANDARD,
    GEOMETRIC_STEPPED,
    RULE,
    GLASS,
    TERMINAL_BAR,
    LCARS_ELBOW,
    FLAT,
    EDITORIAL,
    STARGATE_TACTICAL,
}

/** Desktop window corner style from `layout-schema.v3.json` (`desktopAdaptation.windowChrome.cornerStyle`). */
enum class DesktopCornerStyle {
    ROUNDED,
    SHARP,
    PILL,
    QUIET,
}

/** Desktop menu bar text transform from `layout-schema.v3.json` (`desktopAdaptation.menuBar.textTransform`). */
enum class DesktopTextTransform {
    UPPERCASE,
    NONE,
    LOWERCASE,
}

/** Desktop taskbar dock alignment from `layout-schema.v3.json` (`desktopAdaptation.taskbar.dockAlignment`). */
enum class DesktopDockAlignment {
    LEFT,
    CENTER,
    RIGHT,
}

/** Desktop LCARS sweep accent band role from `layout-schema.v3.json` (`desktopAdaptation.sweep.accentBand`). */
enum class DesktopAccentBand {
    PRIMARY,
    SECONDARY,
}

/**
 * Deterministic Android shadow specification converted at export time from CSS `box-shadow`
 * strings in `layout-schema.v3.json`.
 */
@Immutable
data class DesktopShadowSpec(
    val enabled: Boolean,
    val offsetX: Dp,
    val offsetY: Dp,
    val blurRadius: Dp,
    val color: Color,
) {
    companion object {
        val NONE = DesktopShadowSpec(
            enabled = false,
            offsetX = 0.dp,
            offsetY = 0.dp,
            blurRadius = 0.dp,
            color = Color.Transparent,
        )
    }
}

/** Desktop floater window chrome tokens (`desktopAdaptation.windowChrome`, 7 fields). */
@Immutable
data class DesktopWindowChromeTokens(
    val titleBarHeight: Dp,
    val headerStyle: DesktopHeaderStyle,
    val cornerStyle: DesktopCornerStyle,
    val panelRadius: Dp,
    val controlRadius: Dp,
    val borderWidth: Dp,
    val shadow: DesktopShadowSpec,
)

/** Desktop menu bar tokens (`desktopAdaptation.menuBar`, 6 fields). */
@Immutable
data class DesktopMenuBarTokens(
    val height: Dp,
    val fontSize: TextUnit,
    val letterSpacingEm: Float,
    val textTransform: DesktopTextTransform,
    val dropdownRadius: Dp,
    val dropdownShadow: DesktopShadowSpec,
)

/** Desktop taskbar tokens (`desktopAdaptation.taskbar`, 4 fields). */
@Immutable
data class DesktopTaskbarTokens(
    val height: Dp,
    val buttonRadius: Dp,
    val dockAlignment: DesktopDockAlignment,
    val quickChatBorderRadius: Dp,
)

/** Desktop camera HUD tokens (`desktopAdaptation.cameraHud`, 3 fields). */
@Immutable
data class DesktopAdaptationCameraHudTokens(
    val panelRadius: Dp,
    val buttonRadius: Dp,
    val shadow: DesktopShadowSpec,
)

/** Desktop LCARS sweep tokens (`desktopAdaptation.sweep`, 4 fields). */
@Immutable
data class DesktopSweepTokens(
    val elbowWidth: Dp,
    val titleCapRadius: Dp,
    val accentBand: DesktopAccentBand,
    val showElbowBar: Boolean,
)

/**
 * Complete 24-field `desktopAdaptation` token contract from `linkpoint-design/docs/layout-schema.v3.json`
 * across all 5 desktop chrome blocks (`windowChrome`, `menuBar`, `taskbar`, `cameraHud`, `sweep`).
 */
@Immutable
data class DesktopAdaptation(
    val windowChrome: DesktopWindowChromeTokens,
    val menuBar: DesktopMenuBarTokens,
    val taskbar: DesktopTaskbarTokens,
    val cameraHud: DesktopAdaptationCameraHudTokens,
    val sweep: DesktopSweepTokens,
) {
    companion object {
        /** Canonical defaults from `linkpoint-design/docs/layout-variations.json`. */
        val DEFAULT = DesktopAdaptation(
            windowChrome = DesktopWindowChromeTokens(
                titleBarHeight = 26.dp,
                headerStyle = DesktopHeaderStyle.STANDARD,
                cornerStyle = DesktopCornerStyle.ROUNDED,
                panelRadius = 10.dp,
                controlRadius = 8.dp,
                borderWidth = 1.dp,
                shadow = DesktopShadowSpec(
                    enabled = true,
                    offsetX = 0.dp,
                    offsetY = 14.dp,
                    blurRadius = 36.dp,
                    color = Color(0x80000000),
                ),
            ),
            menuBar = DesktopMenuBarTokens(
                height = 28.dp,
                fontSize = 11.sp,
                letterSpacingEm = 0.06f,
                textTransform = DesktopTextTransform.UPPERCASE,
                dropdownRadius = 10.dp,
                dropdownShadow = DesktopShadowSpec(
                    enabled = true,
                    offsetX = 0.dp,
                    offsetY = 12.dp,
                    blurRadius = 28.dp,
                    color = Color(0x66000000),
                ),
            ),
            taskbar = DesktopTaskbarTokens(
                height = 40.dp,
                buttonRadius = 8.dp,
                dockAlignment = DesktopDockAlignment.LEFT,
                quickChatBorderRadius = 8.dp,
            ),
            cameraHud = DesktopAdaptationCameraHudTokens(
                panelRadius = 10.dp,
                buttonRadius = 8.dp,
                shadow = DesktopShadowSpec(
                    enabled = true,
                    offsetX = 0.dp,
                    offsetY = 8.dp,
                    blurRadius = 20.dp,
                    color = Color(0x4D000000),
                ),
            ),
            sweep = DesktopSweepTokens(
                elbowWidth = 30.dp,
                titleCapRadius = 10.dp,
                accentBand = DesktopAccentBand.PRIMARY,
                showElbowBar = false,
            ),
        )
    }
}
