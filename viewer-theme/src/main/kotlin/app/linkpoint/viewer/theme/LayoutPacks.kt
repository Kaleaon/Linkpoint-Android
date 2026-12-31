package app.linkpoint.viewer.theme

import androidx.annotation.StringRes
import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.foundation.shape.CutCornerShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.isSpecified
import androidx.compose.ui.unit.sp
import app.linkpoint.viewer.host.ViewerHostStringKey
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.layout.LpLayoutModel

/**
 * Semantic header layout style from linkpoint-design `layouts.js`.
 */
enum class HeadStyle {
    STACK,
    SWEEP,
    PIVOT,
    RULE,
    EDITORIAL,
    TITLEBAR,
}

/**
 * Semantic card & panel treatment from linkpoint-design `layouts.js` / `look.js`.
 */
enum class CardStyle {
    BOX,
    CRT,
    FLAT,
    SOFT,
    BEVEL,
    GLOSS,
    FROSTED,
    RULE,
    QUIET,
    CAP,
    TONAL,
    CHAMFER,
}

/**
 * Semantic segmented control / tab strip treatment from linkpoint-design `layouts.js` / `look.js`.
 */
enum class SegStyle {
    FILL,
    PIVOT,
    TEXT,
}

/**
 * Composable semantic look tokens attached to every [LayoutPack], matching `layouts.js`.
 * Drives card chrome, headers, segmented controls, chips, spacing, and reading measure
 * without duplicating per-screen `when (navChrome)` switches.
 */
@Immutable
data class LayoutLook(
    val head: HeadStyle,
    val card: CardStyle,
    val seg: SegStyle,
    val chips: Boolean,
    val gap: Dp,
    val measure: Dp? = null,
)

/**
 * Corner geometry profile from linkpoint-design `layout-schema.v3.json`.
 */
enum class CornerProfile(val label: String, @param:StringRes val labelRes: Int) {
    SHARP("Sharp", labelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.ENUM_CORNER_PROFILE_SHARP)),
    ROUNDED("Rounded", labelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.ENUM_CORNER_PROFILE_ROUNDED)),
    PILLED("Pilled", labelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.ENUM_CORNER_PROFILE_PILLED)),
}

/**
 * Spacing density tier from linkpoint-design `layout-schema.v3.json`.
 */
enum class DensityProfile(val label: String, @param:StringRes val labelRes: Int) {
    COMPACT("Compact", labelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.ENUM_DENSITY_PROFILE_COMPACT)),
    STANDARD("Standard", labelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.ENUM_DENSITY_PROFILE_STANDARD)),
    COMFORTABLE("Comfortable", labelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.ENUM_DENSITY_PROFILE_COMFORTABLE)),
}

/**
 * Explicit four-corner navigation indicator radius contract from linkpoint-design schema v4
 * (`navIndicatorRadiusDp`), preserving asymmetric indicators such as LCARS (`0, 999, 999, 0`).
 */
@Immutable
data class NavIndicatorRadius(
    val topStart: Dp,
    val topEnd: Dp,
    val bottomEnd: Dp,
    val bottomStart: Dp,
) {
    constructor(all: Dp) : this(
        topStart = all,
        topEnd = all,
        bottomEnd = all,
        bottomStart = all,
    )

    val isZero: Boolean
        get() = topStart == 0.dp && topEnd == 0.dp && bottomEnd == 0.dp && bottomStart == 0.dp
}

/**
 * Floater and panel shadow policy from linkpoint-design `layout-schema.v3.json`.
 */
enum class ShadowPolicy(val label: String, @param:StringRes val labelRes: Int) {
    NONE("None", labelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.ENUM_SHADOW_POLICY_NONE)),
    BEVEL("Bevel", labelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.ENUM_SHADOW_POLICY_BEVEL)),
    ELEVATED("Elevated", labelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.ENUM_SHADOW_POLICY_ELEVATED)),
}

/**
 * Desktop floating Camera HUD geometry and shadow tokens matching
 * `adaptation.desktopAdaptation.cameraHud` in `linkpoint-design/docs/layout-schema.v3.json`.
 */
@Immutable
data class DesktopCameraHudTokens(
    val panelRadius: Dp,
    val buttonRadius: Dp,
    val shadow: ShadowPolicy,
) {
    companion object {
        /**
         * Derives pack-consistent default [DesktopCameraHudTokens] from a layout pack's
         * corner geometry and shadow policy.
         */
        fun defaultFor(
            cornerSmall: Dp,
            cornerMedium: Dp,
            cornerProfile: CornerProfile,
            shadowPolicy: ShadowPolicy,
        ): DesktopCameraHudTokens {
            val collapseToZero = (cornerProfile == CornerProfile.SHARP && (cornerSmall == 0.dp || cornerMedium == 0.dp)) ||
                (cornerSmall == 0.dp && cornerMedium == 0.dp)
            return DesktopCameraHudTokens(
                panelRadius = when {
                    collapseToZero -> 0.dp
                    cornerProfile == CornerProfile.SHARP -> cornerMedium.coerceIn(2.dp, 16.dp)
                    else -> cornerMedium.coerceIn(4.dp, 16.dp)
                },
                buttonRadius = if (collapseToZero) 0.dp else cornerSmall.coerceIn(2.dp, 12.dp),
                shadow = shadowPolicy,
            )
        }
    }
}

/**
 * Immutable structural geometry & typography contract for a layout pack.
 * Every layout pack pairs orthogonally with every Ktheme palette.
 */
@Immutable
data class LayoutPack(
    val key: String,
    val name: String,
    val subtitle: String,
    val navChrome: NavChrome,
    val cornerSmall: Dp,
    val cornerMedium: Dp,
    val cornerLarge: Dp,
    val navIndicatorRadius: NavIndicatorRadius = NavIndicatorRadius(cornerSmall),
    val borderWidth: Dp,
    val useVoidBackground: Boolean,
    val uppercaseHeaders: Boolean,
    val displayFontFamily: FontFamily,
    val bodyFontFamily: FontFamily,
    val spacingUnit: Dp,
    val headerLetterSpacing: Float,
    val cornerProfile: CornerProfile = CornerProfile.ROUNDED,
    val densityProfile: DensityProfile = DensityProfile.STANDARD,
    val motionProfile: MotionProfile = MotionProfile.STANDARD,
    val shadowPolicy: ShadowPolicy = ShadowPolicy.ELEVATED,
    val look: LayoutLook,
    val desktopAdaptation: DesktopAdaptation = DesktopAdaptation.DEFAULT,
    val cameraHud: DesktopCameraHudTokens = DesktopCameraHudTokens.defaultFor(
        cornerSmall = cornerSmall,
        cornerMedium = cornerMedium,
        cornerProfile = cornerProfile,
        shadowPolicy = shadowPolicy,
    ),
) {
    /** True when this layout pack defines a sharp corner profile (e.g. Metro, Windows 95, Winamp). */
    val isSharpCorners: Boolean
        get() = cornerProfile == CornerProfile.SHARP ||
            (cornerSmall == 0.dp && cornerMedium == 0.dp && cornerLarge == 0.dp)

    /** True when overlays collapse to strict 0dp corners (sharp profile with zero small or medium corner tokens). */
    val collapsesToZeroCornerRadius: Boolean
        get() = isSharpCorners && (cornerSmall == 0.dp || cornerMedium == 0.dp)

    /**
     * Pack-aware monospace font family for telemetry overlays, script editors, and debug consoles.
     * Resolves to [PackFontRegistry.SHARE_TECH_MONO] for Pip-Boy, [PackFontRegistry.JETBRAINS_MONO]
     * for Terminal/Cyberpunk/Winamp, and [PackFontRegistry.MONOSPACE] for all other packs.
     */
    val monoFontFamily: FontFamily
        get() = when {
            bodyFontFamily == PackFontRegistry.SHARE_TECH_MONO ||
                displayFontFamily == PackFontRegistry.SHARE_TECH_MONO -> PackFontRegistry.SHARE_TECH_MONO

            bodyFontFamily == PackFontRegistry.JETBRAINS_MONO ||
                displayFontFamily == PackFontRegistry.JETBRAINS_MONO -> PackFontRegistry.JETBRAINS_MONO

            else -> PackFontRegistry.MONOSPACE
        }

    /**
     * Typed chamfer geometry policy derived from [look] and [key]:
     * [ChamferMode.ASYMMETRIC_TWO_CORNER] for [LayoutPacks.CYBERPUNK],
     * [ChamferMode.SYMMETRIC_FOUR_CORNER] for other [CardStyle.CHAMFER] packs such as
     * [LayoutPacks.STARGATE], and [ChamferMode.NONE] for all other packs.
     */
    val chamferMode: ChamferMode
        get() = when {
            look.card != CardStyle.CHAMFER -> ChamferMode.NONE
            key == LayoutPacks.CYBERPUNK.key -> ChamferMode.ASYMMETRIC_TWO_CORNER
            else -> ChamferMode.SYMMETRIC_FOUR_CORNER
        }

    /** Bottom-anchored or inspector sheet shape; emits cut corners on chamfer packs and collapses to 0dp on zero-radius sharp packs. */
    fun topSheetShape(): CornerBasedShape = when {
        chamferMode == ChamferMode.ASYMMETRIC_TWO_CORNER -> CutCornerShape(
            topStart = 0.dp,
            topEnd = cornerLarge.coerceAtLeast(8.dp),
            bottomEnd = 0.dp,
            bottomStart = cornerSmall.coerceAtLeast(4.dp),
        )

        chamferMode == ChamferMode.SYMMETRIC_FOUR_CORNER -> CutCornerShape(
            topStart = cornerLarge.coerceAtLeast(8.dp),
            topEnd = cornerLarge.coerceAtLeast(8.dp),
            bottomStart = cornerSmall.coerceAtLeast(4.dp),
            bottomEnd = cornerSmall.coerceAtLeast(4.dp),
        )

        collapsesToZeroCornerRadius -> RoundedCornerShape(0.dp)

        else -> RoundedCornerShape(
            topStart = cornerLarge,
            topEnd = cornerLarge,
            bottomStart = cornerSmall,
            bottomEnd = cornerSmall,
        )
    }

    /** End-aligned slide-over drawer with LCARS asymmetric cap, chamfered, or rounded start edge; collapses to 0dp on zero-radius sharp packs. */
    fun startDockedDrawerShape(): CornerBasedShape = when {
        look.card == CardStyle.CAP -> RoundedCornerShape(
            topStart = 24.dp,
            topEnd = 0.dp,
            bottomEnd = 0.dp,
            bottomStart = 10.dp,
        )

        look.card == CardStyle.CHAMFER -> CutCornerShape(
            topStart = cornerMedium.coerceAtLeast(6.dp),
            topEnd = 0.dp,
            bottomStart = cornerMedium.coerceAtLeast(6.dp),
            bottomEnd = 0.dp,
        )

        collapsesToZeroCornerRadius -> RoundedCornerShape(0.dp)

        else -> RoundedCornerShape(
            topStart = cornerMedium,
            topEnd = 0.dp,
            bottomStart = cornerMedium,
            bottomEnd = 0.dp,
        )
    }

    /** Sheet drag handle shape: chamfered bar on chamfer packs, flat square bar on zero-radius sharp packs, micro-radius bar on sharp micro-radius packs, capsule pill otherwise. */
    fun dragHandleShape(): CornerBasedShape = when {
        look.card == CardStyle.CHAMFER -> CutCornerShape(2.dp)
        collapsesToZeroCornerRadius -> RoundedCornerShape(0.dp)
        isSharpCorners -> RoundedCornerShape(cornerSmall)
        else -> RoundedCornerShape(999.dp)
    }

    /** Floating desktop camera HUD control button shape driven by [cameraHud] tokens. */
    fun cameraHudButtonShape(): CornerBasedShape = when {
        chamferMode == ChamferMode.ASYMMETRIC_TWO_CORNER ->
            cyberpunkChamferShape(cameraHud.buttonRadius.coerceAtLeast(2.dp))

        chamferMode == ChamferMode.SYMMETRIC_FOUR_CORNER ->
            CutCornerShape(cameraHud.buttonRadius.coerceAtLeast(2.dp))

        cameraHud.buttonRadius <= 0.dp -> RoundedCornerShape(0.dp)

        else -> RoundedCornerShape(cameraHud.buttonRadius)
    }

    /** Floating desktop camera HUD control button shape driven by resolved [DesktopAdaptationCameraHudTokens]. */
    fun cameraHudButtonShape(cameraHudTokens: DesktopAdaptationCameraHudTokens): CornerBasedShape = when {
        chamferMode == ChamferMode.ASYMMETRIC_TWO_CORNER ->
            cyberpunkChamferShape(cameraHudTokens.buttonRadius.coerceAtLeast(2.dp))

        chamferMode == ChamferMode.SYMMETRIC_FOUR_CORNER ->
            CutCornerShape(cameraHudTokens.buttonRadius.coerceAtLeast(2.dp))

        cameraHudTokens.buttonRadius <= 0.dp -> RoundedCornerShape(0.dp)

        else -> RoundedCornerShape(cameraHudTokens.buttonRadius)
    }
}

object LayoutPacks {
    // Build-time generated canonical layout packs from linkpoint-design (21)
    private val POLISHED_DESKTOP_ADAPTATION: DesktopAdaptation = DesktopAdaptation(
        windowChrome = DesktopWindowChromeTokens(
            titleBarHeight = 28.dp,
            headerStyle = DesktopHeaderStyle.GLASS,
            cornerStyle = DesktopCornerStyle.ROUNDED,
            panelRadius = 16.dp,
            controlRadius = 10.dp,
            borderWidth = 1.dp,
            shadow = DesktopShadowSpec(
                enabled = true,
                offsetX = 0.dp,
                offsetY = 12.dp,
                blurRadius = 28.dp,
                color = Color(0x2E000000),
            ),
        ),
        menuBar = DesktopMenuBarTokens(
            height = 32.dp,
            fontSize = 11.sp,
            letterSpacingEm = 0.02f,
            textTransform = DesktopTextTransform.NONE,
            dropdownRadius = 16.dp,
            dropdownShadow = DesktopShadowSpec(
                enabled = true,
                offsetX = 0.dp,
                offsetY = 10.dp,
                blurRadius = 24.dp,
                color = Color(0x2E000000),
            ),
        ),
        taskbar = DesktopTaskbarTokens(
            height = 40.dp,
            buttonRadius = 12.dp,
            dockAlignment = DesktopDockAlignment.LEFT,
            quickChatBorderRadius = 12.dp,
        ),
        cameraHud = DesktopAdaptationCameraHudTokens(
            panelRadius = 16.dp,
            buttonRadius = 10.dp,
            shadow = DesktopShadowSpec(
                enabled = true,
                offsetX = 0.dp,
                offsetY = 8.dp,
                blurRadius = 20.dp,
                color = Color(0x26000000),
            ),
        ),
        sweep = DesktopAdaptation.DEFAULT.sweep.copy(showElbowBar = false),
    )

    val POLISHED: LayoutPack = CanonicalLayoutPacks.POLISHED.copy(
        desktopAdaptation = POLISHED_DESKTOP_ADAPTATION,
    )
    private val ORBITAL_DESKTOP_ADAPTATION: DesktopAdaptation = DesktopAdaptation(
        windowChrome = DesktopWindowChromeTokens(
            titleBarHeight = 28.dp,
            headerStyle = DesktopHeaderStyle.GLASS,
            cornerStyle = DesktopCornerStyle.ROUNDED,
            panelRadius = 26.dp,
            controlRadius = 999.dp,
            borderWidth = 1.dp,
            shadow = DesktopShadowSpec(
                enabled = true,
                offsetX = 0.dp,
                offsetY = 12.dp,
                blurRadius = 28.dp,
                color = Color(0x2E000000),
            ),
        ),
        menuBar = DesktopMenuBarTokens(
            height = 32.dp,
            fontSize = 11.sp,
            letterSpacingEm = 0.06f,
            textTransform = DesktopTextTransform.UPPERCASE,
            dropdownRadius = 20.dp,
            dropdownShadow = DesktopShadowSpec(
                enabled = true,
                offsetX = 0.dp,
                offsetY = 10.dp,
                blurRadius = 24.dp,
                color = Color(0x2E000000),
            ),
        ),
        taskbar = DesktopTaskbarTokens(
            height = 40.dp,
            buttonRadius = 999.dp,
            dockAlignment = DesktopDockAlignment.LEFT,
            quickChatBorderRadius = 999.dp,
        ),
        cameraHud = DesktopAdaptationCameraHudTokens(
            panelRadius = 20.dp,
            buttonRadius = 999.dp,
            shadow = DesktopShadowSpec(
                enabled = true,
                offsetX = 0.dp,
                offsetY = 8.dp,
                blurRadius = 20.dp,
                color = Color(0x26000000),
            ),
        ),
        sweep = DesktopAdaptation.DEFAULT.sweep.copy(showElbowBar = false),
    )

    val ORBITAL: LayoutPack = CanonicalLayoutPacks.ORBITAL.copy(
        desktopAdaptation = ORBITAL_DESKTOP_ADAPTATION,
    )
    private val COMPACT_DESKTOP_ADAPTATION: DesktopAdaptation = DesktopAdaptation(
        windowChrome = DesktopWindowChromeTokens(
            titleBarHeight = 24.dp,
            headerStyle = DesktopHeaderStyle.STANDARD,
            cornerStyle = DesktopCornerStyle.ROUNDED,
            panelRadius = 10.dp,
            controlRadius = 6.dp,
            borderWidth = 1.dp,
            shadow = DesktopAdaptation.DEFAULT.windowChrome.shadow,
        ),
        menuBar = DesktopMenuBarTokens(
            height = 26.dp,
            fontSize = 11.sp,
            letterSpacingEm = 0.02f,
            textTransform = DesktopTextTransform.NONE,
            dropdownRadius = 10.dp,
            dropdownShadow = DesktopAdaptation.DEFAULT.menuBar.dropdownShadow,
        ),
        taskbar = DesktopTaskbarTokens(
            height = 40.dp,
            buttonRadius = 6.dp,
            dockAlignment = DesktopDockAlignment.LEFT,
            quickChatBorderRadius = 6.dp,
        ),
        cameraHud = DesktopAdaptationCameraHudTokens(
            panelRadius = 10.dp,
            buttonRadius = 6.dp,
            shadow = DesktopAdaptation.DEFAULT.cameraHud.shadow,
        ),
        sweep = DesktopAdaptation.DEFAULT.sweep.copy(
            titleCapRadius = 10.dp,
            showElbowBar = false,
        ),
    )

    val COMPACT: LayoutPack = CanonicalLayoutPacks.COMPACT.copy(
        desktopAdaptation = COMPACT_DESKTOP_ADAPTATION,
    )
    private val STARGATE_DESKTOP_ADAPTATION: DesktopAdaptation = DesktopAdaptation(
        windowChrome = DesktopWindowChromeTokens(
            titleBarHeight = 26.dp,
            headerStyle = DesktopHeaderStyle.STANDARD,
            cornerStyle = DesktopCornerStyle.SHARP,
            panelRadius = 6.dp,
            controlRadius = 4.dp,
            borderWidth = 1.dp,
            shadow = DesktopAdaptation.DEFAULT.windowChrome.shadow,
        ),
        menuBar = DesktopMenuBarTokens(
            height = 28.dp,
            fontSize = 11.sp,
            letterSpacingEm = 0.08f,
            textTransform = DesktopTextTransform.UPPERCASE,
            dropdownRadius = 6.dp,
            dropdownShadow = DesktopAdaptation.DEFAULT.menuBar.dropdownShadow,
        ),
        taskbar = DesktopTaskbarTokens(
            height = 40.dp,
            buttonRadius = 4.dp,
            dockAlignment = DesktopDockAlignment.LEFT,
            quickChatBorderRadius = 4.dp,
        ),
        cameraHud = DesktopAdaptationCameraHudTokens(
            panelRadius = 6.dp,
            buttonRadius = 4.dp,
            shadow = DesktopAdaptation.DEFAULT.cameraHud.shadow,
        ),
        sweep = DesktopSweepTokens(
            elbowWidth = 30.dp,
            titleCapRadius = 4.dp,
            accentBand = DesktopAccentBand.PRIMARY,
            showElbowBar = false,
        ),
    )

    val STARGATE: LayoutPack = CanonicalLayoutPacks.STARGATE.copy(
        desktopAdaptation = STARGATE_DESKTOP_ADAPTATION,
    )
    private val WINAMP_DESKTOP_ADAPTATION: DesktopAdaptation = DesktopAdaptation(
        windowChrome = DesktopWindowChromeTokens(
            titleBarHeight = 28.dp,
            headerStyle = DesktopHeaderStyle.STANDARD,
            cornerStyle = DesktopCornerStyle.SHARP,
            panelRadius = 0.dp,
            controlRadius = 0.dp,
            borderWidth = 2.dp,
            shadow = DesktopShadowSpec(
                enabled = true,
                offsetX = 3.dp,
                offsetY = 3.dp,
                blurRadius = 0.dp,
                color = Color(0x73000000),
            ),
        ),
        menuBar = DesktopMenuBarTokens(
            height = 28.dp,
            fontSize = 11.sp,
            letterSpacingEm = 0.06f,
            textTransform = DesktopTextTransform.UPPERCASE,
            dropdownRadius = 0.dp,
            dropdownShadow = DesktopShadowSpec(
                enabled = true,
                offsetX = 2.dp,
                offsetY = 2.dp,
                blurRadius = 0.dp,
                color = Color(0x66000000),
            ),
        ),
        taskbar = DesktopTaskbarTokens(
            height = 40.dp,
            buttonRadius = 0.dp,
            dockAlignment = DesktopDockAlignment.LEFT,
            quickChatBorderRadius = 0.dp,
        ),
        cameraHud = DesktopAdaptationCameraHudTokens(
            panelRadius = 0.dp,
            buttonRadius = 0.dp,
            shadow = DesktopShadowSpec(
                enabled = true,
                offsetX = 2.dp,
                offsetY = 2.dp,
                blurRadius = 0.dp,
                color = Color(0x66000000),
            ),
        ),
        sweep = DesktopSweepTokens(
            elbowWidth = 30.dp,
            titleCapRadius = 0.dp,
            accentBand = DesktopAccentBand.PRIMARY,
            showElbowBar = false,
        ),
    )

    val WINAMP: LayoutPack = CanonicalLayoutPacks.WINAMP.copy(
        desktopAdaptation = WINAMP_DESKTOP_ADAPTATION,
    )
    private val PSP_XMB_DESKTOP_ADAPTATION: DesktopAdaptation = DesktopAdaptation(
        windowChrome = DesktopWindowChromeTokens(
            titleBarHeight = 26.dp,
            headerStyle = DesktopHeaderStyle.STANDARD,
            cornerStyle = DesktopCornerStyle.ROUNDED,
            panelRadius = 12.dp,
            controlRadius = 8.dp,
            borderWidth = 0.dp,
            shadow = DesktopAdaptation.DEFAULT.windowChrome.shadow,
        ),
        menuBar = DesktopMenuBarTokens(
            height = 28.dp,
            fontSize = 11.sp,
            letterSpacingEm = 0.04f,
            textTransform = DesktopTextTransform.NONE,
            dropdownRadius = 12.dp,
            dropdownShadow = DesktopAdaptation.DEFAULT.menuBar.dropdownShadow,
        ),
        taskbar = DesktopTaskbarTokens(
            height = 40.dp,
            buttonRadius = 8.dp,
            dockAlignment = DesktopDockAlignment.LEFT,
            quickChatBorderRadius = 8.dp,
        ),
        cameraHud = DesktopAdaptationCameraHudTokens(
            panelRadius = 12.dp,
            buttonRadius = 8.dp,
            shadow = DesktopAdaptation.DEFAULT.cameraHud.shadow,
        ),
        sweep = DesktopAdaptation.DEFAULT.sweep.copy(
            titleCapRadius = 12.dp,
            showElbowBar = false,
        ),
    )

    val PSP_XMB: LayoutPack = CanonicalLayoutPacks.PSP_XMB.copy(
        desktopAdaptation = PSP_XMB_DESKTOP_ADAPTATION,
    )
    private val MAC_AQUA_DESKTOP_ADAPTATION: DesktopAdaptation = DesktopAdaptation(
        windowChrome = DesktopWindowChromeTokens(
            titleBarHeight = 28.dp,
            headerStyle = DesktopHeaderStyle.STANDARD,
            cornerStyle = DesktopCornerStyle.ROUNDED,
            panelRadius = 12.dp,
            controlRadius = 8.dp,
            borderWidth = 1.dp,
            shadow = DesktopAdaptation.DEFAULT.windowChrome.shadow,
        ),
        menuBar = DesktopMenuBarTokens(
            height = 28.dp,
            fontSize = 11.sp,
            letterSpacingEm = 0.01f,
            textTransform = DesktopTextTransform.NONE,
            dropdownRadius = 12.dp,
            dropdownShadow = DesktopAdaptation.DEFAULT.menuBar.dropdownShadow,
        ),
        taskbar = DesktopTaskbarTokens(
            height = 40.dp,
            buttonRadius = 10.dp,
            dockAlignment = DesktopDockAlignment.LEFT,
            quickChatBorderRadius = 10.dp,
        ),
        cameraHud = DesktopAdaptationCameraHudTokens(
            panelRadius = 12.dp,
            buttonRadius = 8.dp,
            shadow = DesktopAdaptation.DEFAULT.cameraHud.shadow,
        ),
        sweep = DesktopAdaptation.DEFAULT.sweep.copy(
            titleCapRadius = 12.dp,
            showElbowBar = false,
        ),
    )

    val MAC_AQUA: LayoutPack = CanonicalLayoutPacks.MAC_AQUA.copy(
        desktopAdaptation = MAC_AQUA_DESKTOP_ADAPTATION,
    )
    private val TERMINAL_DESKTOP_ADAPTATION: DesktopAdaptation = DesktopAdaptation(
        windowChrome = DesktopWindowChromeTokens(
            titleBarHeight = 26.dp,
            headerStyle = DesktopHeaderStyle.TERMINAL_BAR,
            cornerStyle = DesktopCornerStyle.ROUNDED,
            panelRadius = 4.dp,
            controlRadius = 4.dp,
            borderWidth = 1.dp,
            shadow = DesktopShadowSpec.NONE,
        ),
        menuBar = DesktopMenuBarTokens(
            height = 28.dp,
            fontSize = 11.sp,
            letterSpacingEm = 0.1f,
            textTransform = DesktopTextTransform.UPPERCASE,
            dropdownRadius = 4.dp,
            dropdownShadow = DesktopShadowSpec.NONE,
        ),
        taskbar = DesktopTaskbarTokens(
            height = 40.dp,
            buttonRadius = 4.dp,
            dockAlignment = DesktopDockAlignment.LEFT,
            quickChatBorderRadius = 4.dp,
        ),
        cameraHud = DesktopAdaptationCameraHudTokens(
            panelRadius = 4.dp,
            buttonRadius = 4.dp,
            shadow = DesktopShadowSpec.NONE,
        ),
        sweep = DesktopSweepTokens(
            elbowWidth = 28.dp,
            titleCapRadius = 4.dp,
            accentBand = DesktopAccentBand.PRIMARY,
            showElbowBar = false,
        ),
    )

    val TERMINAL: LayoutPack = CanonicalLayoutPacks.TERMINAL.copy(
        desktopAdaptation = TERMINAL_DESKTOP_ADAPTATION,
    )
    private val PIP_BOY_DESKTOP_ADAPTATION: DesktopAdaptation = DesktopAdaptation(
        windowChrome = DesktopWindowChromeTokens(
            titleBarHeight = 26.dp,
            headerStyle = DesktopHeaderStyle.TERMINAL_BAR,
            cornerStyle = DesktopCornerStyle.SHARP,
            panelRadius = 2.dp,
            controlRadius = 2.dp,
            borderWidth = 1.5.dp,
            shadow = DesktopShadowSpec.NONE,
        ),
        menuBar = DesktopMenuBarTokens(
            height = 28.dp,
            fontSize = 11.sp,
            letterSpacingEm = 0.1f,
            textTransform = DesktopTextTransform.UPPERCASE,
            dropdownRadius = 2.dp,
            dropdownShadow = DesktopShadowSpec.NONE,
        ),
        taskbar = DesktopTaskbarTokens(
            height = 40.dp,
            buttonRadius = 2.dp,
            dockAlignment = DesktopDockAlignment.LEFT,
            quickChatBorderRadius = 2.dp,
        ),
        cameraHud = DesktopAdaptationCameraHudTokens(
            panelRadius = 2.dp,
            buttonRadius = 2.dp,
            shadow = DesktopShadowSpec.NONE,
        ),
        sweep = DesktopSweepTokens(
            elbowWidth = 28.dp,
            titleCapRadius = 2.dp,
            accentBand = DesktopAccentBand.PRIMARY,
            showElbowBar = false,
        ),
    )

    val PIP_BOY: LayoutPack = CanonicalLayoutPacks.PIP_BOY.copy(
        desktopAdaptation = PIP_BOY_DESKTOP_ADAPTATION,
    )
    private val SWISS_DESKTOP_ADAPTATION: DesktopAdaptation = DesktopAdaptation(
        windowChrome = DesktopWindowChromeTokens(
            titleBarHeight = 26.dp,
            headerStyle = DesktopHeaderStyle.RULE,
            cornerStyle = DesktopCornerStyle.SHARP,
            panelRadius = 0.dp,
            controlRadius = 0.dp,
            borderWidth = 1.dp,
            shadow = DesktopShadowSpec(
                enabled = false,
                offsetX = 0.dp,
                offsetY = 0.dp,
                blurRadius = 0.dp,
                color = Color(0x00000000),
            ),
        ),
        menuBar = DesktopMenuBarTokens(
            height = 28.dp,
            fontSize = 11.sp,
            letterSpacingEm = 0.02f,
            textTransform = DesktopTextTransform.NONE,
            dropdownRadius = 0.dp,
            dropdownShadow = DesktopShadowSpec(
                enabled = false,
                offsetX = 0.dp,
                offsetY = 0.dp,
                blurRadius = 0.dp,
                color = Color(0x00000000),
            ),
        ),
        taskbar = DesktopTaskbarTokens(
            height = 40.dp,
            buttonRadius = 0.dp,
            dockAlignment = DesktopDockAlignment.LEFT,
            quickChatBorderRadius = 0.dp,
        ),
        cameraHud = DesktopAdaptationCameraHudTokens(
            panelRadius = 0.dp,
            buttonRadius = 0.dp,
            shadow = DesktopShadowSpec(
                enabled = false,
                offsetX = 0.dp,
                offsetY = 0.dp,
                blurRadius = 0.dp,
                color = Color(0x00000000),
            ),
        ),
        sweep = DesktopSweepTokens(
            elbowWidth = 26.dp,
            titleCapRadius = 0.dp,
            accentBand = DesktopAccentBand.PRIMARY,
            showElbowBar = false,
        ),
    )

    val SWISS: LayoutPack = CanonicalLayoutPacks.SWISS.copy(
        desktopAdaptation = SWISS_DESKTOP_ADAPTATION,
    )
    private val BRUTALIST_DESKTOP_ADAPTATION: DesktopAdaptation = DesktopAdaptation(
        windowChrome = DesktopWindowChromeTokens(
            titleBarHeight = 26.dp,
            headerStyle = DesktopHeaderStyle.FLAT,
            cornerStyle = DesktopCornerStyle.SHARP,
            panelRadius = 0.dp,
            controlRadius = 0.dp,
            borderWidth = 1.dp,
            shadow = DesktopShadowSpec(
                enabled = false,
                offsetX = 0.dp,
                offsetY = 0.dp,
                blurRadius = 0.dp,
                color = Color(0x00000000),
            ),
        ),
        menuBar = DesktopMenuBarTokens(
            height = 28.dp,
            fontSize = 11.sp,
            letterSpacingEm = 0.0f,
            textTransform = DesktopTextTransform.UPPERCASE,
            dropdownRadius = 0.dp,
            dropdownShadow = DesktopShadowSpec(
                enabled = false,
                offsetX = 0.dp,
                offsetY = 0.dp,
                blurRadius = 0.dp,
                color = Color(0x00000000),
            ),
        ),
        taskbar = DesktopTaskbarTokens(
            height = 40.dp,
            buttonRadius = 0.dp,
            dockAlignment = DesktopDockAlignment.LEFT,
            quickChatBorderRadius = 0.dp,
        ),
        cameraHud = DesktopAdaptationCameraHudTokens(
            panelRadius = 0.dp,
            buttonRadius = 0.dp,
            shadow = DesktopShadowSpec(
                enabled = false,
                offsetX = 0.dp,
                offsetY = 0.dp,
                blurRadius = 0.dp,
                color = Color(0x00000000),
            ),
        ),
        sweep = DesktopSweepTokens(
            elbowWidth = 26.dp,
            titleCapRadius = 0.dp,
            accentBand = DesktopAccentBand.PRIMARY,
            showElbowBar = false,
        ),
    )

    val BRUTALIST: LayoutPack = CanonicalLayoutPacks.BRUTALIST.copy(
        desktopAdaptation = BRUTALIST_DESKTOP_ADAPTATION,
    )
    private val SKEUOMORPH_DESKTOP_ADAPTATION: DesktopAdaptation = DesktopAdaptation(
        windowChrome = DesktopWindowChromeTokens(
            titleBarHeight = 28.dp,
            headerStyle = DesktopHeaderStyle.STANDARD,
            cornerStyle = DesktopCornerStyle.ROUNDED,
            panelRadius = 12.dp,
            controlRadius = 10.dp,
            borderWidth = 1.dp,
            shadow = DesktopAdaptation.DEFAULT.windowChrome.shadow,
        ),
        menuBar = DesktopMenuBarTokens(
            height = 28.dp,
            fontSize = 11.sp,
            letterSpacingEm = 0.01f,
            textTransform = DesktopTextTransform.NONE,
            dropdownRadius = 12.dp,
            dropdownShadow = DesktopAdaptation.DEFAULT.menuBar.dropdownShadow,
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
            shadow = DesktopAdaptation.DEFAULT.cameraHud.shadow,
        ),
        sweep = DesktopAdaptation.DEFAULT.sweep.copy(
            titleCapRadius = 12.dp,
            showElbowBar = false,
        ),
    )

    val SKEUOMORPH: LayoutPack = CanonicalLayoutPacks.SKEUOMORPH.copy(
        desktopAdaptation = SKEUOMORPH_DESKTOP_ADAPTATION,
    )
    private val LCARS_DESKTOP_ADAPTATION: DesktopAdaptation = DesktopAdaptation(
        windowChrome = DesktopWindowChromeTokens(
            titleBarHeight = 28.dp,
            headerStyle = DesktopHeaderStyle.LCARS_ELBOW,
            cornerStyle = DesktopCornerStyle.PILL,
            panelRadius = 22.dp,
            controlRadius = 999.dp,
            borderWidth = 1.dp,
            shadow = DesktopShadowSpec(
                enabled = false,
                offsetX = 0.dp,
                offsetY = 0.dp,
                blurRadius = 0.dp,
                color = Color(0x00000000),
            ),
        ),
        menuBar = DesktopMenuBarTokens(
            height = 28.dp,
            fontSize = 11.sp,
            letterSpacingEm = 0.12f,
            textTransform = DesktopTextTransform.UPPERCASE,
            dropdownRadius = 12.dp,
            dropdownShadow = DesktopShadowSpec(
                enabled = false,
                offsetX = 0.dp,
                offsetY = 0.dp,
                blurRadius = 0.dp,
                color = Color(0x00000000),
            ),
        ),
        taskbar = DesktopTaskbarTokens(
            height = 40.dp,
            buttonRadius = 999.dp,
            dockAlignment = DesktopDockAlignment.LEFT,
            quickChatBorderRadius = 999.dp,
        ),
        cameraHud = DesktopAdaptationCameraHudTokens(
            panelRadius = 16.dp,
            buttonRadius = 999.dp,
            shadow = DesktopShadowSpec(
                enabled = false,
                offsetX = 0.dp,
                offsetY = 0.dp,
                blurRadius = 0.dp,
                color = Color(0x00000000),
            ),
        ),
        sweep = DesktopSweepTokens(
            elbowWidth = 36.dp,
            titleCapRadius = 999.dp,
            accentBand = DesktopAccentBand.PRIMARY,
            showElbowBar = true,
        ),
    )

    val LCARS: LayoutPack = CanonicalLayoutPacks.LCARS.copy(
        desktopAdaptation = LCARS_DESKTOP_ADAPTATION,
    )
    private val METRO_DESKTOP_ADAPTATION: DesktopAdaptation = DesktopAdaptation(
        windowChrome = DesktopWindowChromeTokens(
            titleBarHeight = 26.dp,
            headerStyle = DesktopHeaderStyle.FLAT,
            cornerStyle = DesktopCornerStyle.SHARP,
            panelRadius = 0.dp,
            controlRadius = 0.dp,
            borderWidth = 1.dp,
            shadow = DesktopShadowSpec(
                enabled = false,
                offsetX = 0.dp,
                offsetY = 0.dp,
                blurRadius = 0.dp,
                color = Color(0x00000000),
            ),
        ),
        menuBar = DesktopMenuBarTokens(
            height = 28.dp,
            fontSize = 11.sp,
            letterSpacingEm = 0.02f,
            textTransform = DesktopTextTransform.LOWERCASE,
            dropdownRadius = 0.dp,
            dropdownShadow = DesktopShadowSpec(
                enabled = false,
                offsetX = 0.dp,
                offsetY = 0.dp,
                blurRadius = 0.dp,
                color = Color(0x00000000),
            ),
        ),
        taskbar = DesktopTaskbarTokens(
            height = 40.dp,
            buttonRadius = 0.dp,
            dockAlignment = DesktopDockAlignment.LEFT,
            quickChatBorderRadius = 0.dp,
        ),
        cameraHud = DesktopAdaptationCameraHudTokens(
            panelRadius = 0.dp,
            buttonRadius = 0.dp,
            shadow = DesktopShadowSpec(
                enabled = false,
                offsetX = 0.dp,
                offsetY = 0.dp,
                blurRadius = 0.dp,
                color = Color(0x00000000),
            ),
        ),
        sweep = DesktopSweepTokens(
            elbowWidth = 26.dp,
            titleCapRadius = 0.dp,
            accentBand = DesktopAccentBand.PRIMARY,
            showElbowBar = false,
        ),
    )

    val METRO: LayoutPack = CanonicalLayoutPacks.METRO.copy(
        desktopAdaptation = METRO_DESKTOP_ADAPTATION,
    )
    private val FRUTIGER_AERO_DESKTOP_ADAPTATION: DesktopAdaptation = DesktopAdaptation(
        windowChrome = DesktopWindowChromeTokens(
            titleBarHeight = 26.dp,
            headerStyle = DesktopHeaderStyle.GLASS,
            cornerStyle = DesktopCornerStyle.ROUNDED,
            panelRadius = 16.dp,
            controlRadius = 12.dp,
            borderWidth = 1.dp,
            shadow = DesktopShadowSpec(
                enabled = true,
                offsetX = 0.dp,
                offsetY = 12.dp,
                blurRadius = 32.dp,
                color = Color(0x38000000),
            ),
        ),
        menuBar = DesktopMenuBarTokens(
            height = 28.dp,
            fontSize = 11.sp,
            letterSpacingEm = 0.06f,
            textTransform = DesktopTextTransform.NONE,
            dropdownRadius = 12.dp,
            dropdownShadow = DesktopShadowSpec(
                enabled = true,
                offsetX = 0.dp,
                offsetY = 10.dp,
                blurRadius = 28.dp,
                color = Color(0x40000000),
            ),
        ),
        taskbar = DesktopTaskbarTokens(
            height = 40.dp,
            buttonRadius = 12.dp,
            dockAlignment = DesktopDockAlignment.LEFT,
            quickChatBorderRadius = 12.dp,
        ),
        cameraHud = DesktopAdaptationCameraHudTokens(
            panelRadius = 16.dp,
            buttonRadius = 10.dp,
            shadow = DesktopShadowSpec(
                enabled = true,
                offsetX = 0.dp,
                offsetY = 8.dp,
                blurRadius = 20.dp,
                color = Color(0x33000000),
            ),
        ),
        sweep = DesktopAdaptation.DEFAULT.sweep.copy(showElbowBar = false),
    )

    val FRUTIGER_AERO: LayoutPack = CanonicalLayoutPacks.FRUTIGER_AERO.copy(
        desktopAdaptation = FRUTIGER_AERO_DESKTOP_ADAPTATION,
    )
    private val ART_DECO_DESKTOP_ADAPTATION: DesktopAdaptation = DesktopAdaptation(
        windowChrome = DesktopWindowChromeTokens(
            titleBarHeight = 26.dp,
            headerStyle = DesktopHeaderStyle.GEOMETRIC_STEPPED,
            cornerStyle = DesktopCornerStyle.SHARP,
            panelRadius = 0.dp,
            controlRadius = 0.dp,
            borderWidth = 1.dp,
            shadow = DesktopShadowSpec(
                enabled = true,
                offsetX = 0.dp,
                offsetY = 16.dp,
                blurRadius = 40.dp,
                color = Color(0xBF000000),
            ),
        ),
        menuBar = DesktopMenuBarTokens(
            height = 28.dp,
            fontSize = 11.sp,
            letterSpacingEm = 0.18f,
            textTransform = DesktopTextTransform.UPPERCASE,
            dropdownRadius = 0.dp,
            dropdownShadow = DesktopShadowSpec(
                enabled = true,
                offsetX = 0.dp,
                offsetY = 14.dp,
                blurRadius = 30.dp,
                color = Color(0xB3000000),
            ),
        ),
        taskbar = DesktopTaskbarTokens(
            height = 40.dp,
            buttonRadius = 0.dp,
            dockAlignment = DesktopDockAlignment.LEFT,
            quickChatBorderRadius = 0.dp,
        ),
        cameraHud = DesktopAdaptationCameraHudTokens(
            panelRadius = 0.dp,
            buttonRadius = 0.dp,
            shadow = DesktopShadowSpec(
                enabled = true,
                offsetX = 0.dp,
                offsetY = 8.dp,
                blurRadius = 24.dp,
                color = Color(0x99000000),
            ),
        ),
        sweep = DesktopSweepTokens(
            elbowWidth = 30.dp,
            titleCapRadius = 0.dp,
            accentBand = DesktopAccentBand.PRIMARY,
            showElbowBar = false,
        ),
    )

    val RULE_RAIL: LayoutPack = CanonicalLayoutPacks.RULE_RAIL.copy(
        desktopAdaptation = ART_DECO_DESKTOP_ADAPTATION,
    )

    private val PRESS_DESKTOP_ADAPTATION: DesktopAdaptation = DesktopAdaptation(
        windowChrome = DesktopWindowChromeTokens(
            titleBarHeight = 26.dp,
            headerStyle = DesktopHeaderStyle.EDITORIAL,
            cornerStyle = DesktopCornerStyle.QUIET,
            panelRadius = 3.dp,
            controlRadius = 2.dp,
            borderWidth = 1.dp,
            shadow = DesktopShadowSpec(
                enabled = true,
                offsetX = 0.dp,
                offsetY = 6.dp,
                blurRadius = 16.dp,
                color = Color(0x26000000),
            ),
        ),
        menuBar = DesktopMenuBarTokens(
            height = 28.dp,
            fontSize = 11.sp,
            letterSpacingEm = 0.08f,
            textTransform = DesktopTextTransform.NONE,
            dropdownRadius = 3.dp,
            dropdownShadow = DesktopShadowSpec(
                enabled = true,
                offsetX = 0.dp,
                offsetY = 8.dp,
                blurRadius = 20.dp,
                color = Color(0x26000000),
            ),
        ),
        taskbar = DesktopTaskbarTokens(
            height = 40.dp,
            buttonRadius = 2.dp,
            dockAlignment = DesktopDockAlignment.LEFT,
            quickChatBorderRadius = 2.dp,
        ),
        cameraHud = DesktopAdaptationCameraHudTokens(
            panelRadius = 3.dp,
            buttonRadius = 2.dp,
            shadow = DesktopShadowSpec(
                enabled = true,
                offsetX = 0.dp,
                offsetY = 4.dp,
                blurRadius = 12.dp,
                color = Color(0x1F000000),
            ),
        ),
        sweep = DesktopSweepTokens(
            elbowWidth = 26.dp,
            titleCapRadius = 3.dp,
            accentBand = DesktopAccentBand.PRIMARY,
            showElbowBar = false,
        ),
    )

    val PRESS: LayoutPack = CanonicalLayoutPacks.PRESS.copy(
        desktopAdaptation = PRESS_DESKTOP_ADAPTATION,
    )
    private val LIQUID_GLASS_DESKTOP_ADAPTATION: DesktopAdaptation = DesktopAdaptation(
        windowChrome = DesktopWindowChromeTokens(
            titleBarHeight = 28.dp,
            headerStyle = DesktopHeaderStyle.GLASS,
            cornerStyle = DesktopCornerStyle.ROUNDED,
            panelRadius = 22.dp,
            controlRadius = 999.dp,
            borderWidth = 1.dp,
            shadow = DesktopShadowSpec(
                enabled = true,
                offsetX = 0.dp,
                offsetY = 12.dp,
                blurRadius = 28.dp,
                color = Color(0x2E000000),
            ),
        ),
        menuBar = DesktopMenuBarTokens(
            height = 32.dp,
            fontSize = 11.sp,
            letterSpacingEm = 0.04f,
            textTransform = DesktopTextTransform.NONE,
            dropdownRadius = 18.dp,
            dropdownShadow = DesktopShadowSpec(
                enabled = true,
                offsetX = 0.dp,
                offsetY = 10.dp,
                blurRadius = 24.dp,
                color = Color(0x2E000000),
            ),
        ),
        taskbar = DesktopTaskbarTokens(
            height = 40.dp,
            buttonRadius = 999.dp,
            dockAlignment = DesktopDockAlignment.LEFT,
            quickChatBorderRadius = 999.dp,
        ),
        cameraHud = DesktopAdaptationCameraHudTokens(
            panelRadius = 22.dp,
            buttonRadius = 999.dp,
            shadow = DesktopShadowSpec(
                enabled = true,
                offsetX = 0.dp,
                offsetY = 8.dp,
                blurRadius = 20.dp,
                color = Color(0x26000000),
            ),
        ),
        sweep = DesktopAdaptation.DEFAULT.sweep.copy(showElbowBar = false),
    )

    val LIQUID_GLASS: LayoutPack = CanonicalLayoutPacks.LIQUID_GLASS.copy(
        desktopAdaptation = LIQUID_GLASS_DESKTOP_ADAPTATION,
    )
    private val M3_EXPRESSIVE_DESKTOP_ADAPTATION: DesktopAdaptation = DesktopAdaptation(
        windowChrome = DesktopWindowChromeTokens(
            titleBarHeight = DesktopAdaptation.DEFAULT.windowChrome.titleBarHeight,
            headerStyle = DesktopHeaderStyle.STANDARD,
            cornerStyle = DesktopCornerStyle.ROUNDED,
            panelRadius = 24.dp,
            controlRadius = 12.dp,
            borderWidth = 0.dp,
            shadow = DesktopAdaptation.DEFAULT.windowChrome.shadow,
        ),
        menuBar = DesktopMenuBarTokens(
            height = DesktopAdaptation.DEFAULT.menuBar.height,
            fontSize = DesktopAdaptation.DEFAULT.menuBar.fontSize,
            letterSpacingEm = 0.0f,
            textTransform = DesktopTextTransform.NONE,
            dropdownRadius = 16.dp,
            dropdownShadow = DesktopAdaptation.DEFAULT.menuBar.dropdownShadow,
        ),
        taskbar = DesktopTaskbarTokens(
            height = DesktopAdaptation.DEFAULT.taskbar.height,
            buttonRadius = 16.dp,
            dockAlignment = DesktopDockAlignment.LEFT,
            quickChatBorderRadius = 16.dp,
        ),
        cameraHud = DesktopAdaptationCameraHudTokens(
            panelRadius = 20.dp,
            buttonRadius = 12.dp,
            shadow = DesktopAdaptation.DEFAULT.cameraHud.shadow,
        ),
        sweep = DesktopAdaptation.DEFAULT.sweep.copy(showElbowBar = false),
    )

    val M3_EXPRESSIVE: LayoutPack = CanonicalLayoutPacks.M3_EXPRESSIVE.copy(
        desktopAdaptation = M3_EXPRESSIVE_DESKTOP_ADAPTATION,
    )
    private val CYBERPUNK_DESKTOP_ADAPTATION: DesktopAdaptation = DesktopAdaptation(
        windowChrome = DesktopWindowChromeTokens(
            titleBarHeight = 26.dp,
            headerStyle = DesktopHeaderStyle.STANDARD,
            cornerStyle = DesktopCornerStyle.SHARP,
            panelRadius = 6.dp,
            controlRadius = 4.dp,
            borderWidth = 1.dp,
            shadow = DesktopAdaptation.DEFAULT.windowChrome.shadow,
        ),
        menuBar = DesktopMenuBarTokens(
            height = 28.dp,
            fontSize = 11.sp,
            letterSpacingEm = 0.08f,
            textTransform = DesktopTextTransform.UPPERCASE,
            dropdownRadius = 6.dp,
            dropdownShadow = DesktopAdaptation.DEFAULT.menuBar.dropdownShadow,
        ),
        taskbar = DesktopTaskbarTokens(
            height = 40.dp,
            buttonRadius = 4.dp,
            dockAlignment = DesktopDockAlignment.LEFT,
            quickChatBorderRadius = 4.dp,
        ),
        cameraHud = DesktopAdaptationCameraHudTokens(
            panelRadius = 6.dp,
            buttonRadius = 4.dp,
            shadow = DesktopAdaptation.DEFAULT.cameraHud.shadow,
        ),
        sweep = DesktopSweepTokens(
            elbowWidth = 30.dp,
            titleCapRadius = 4.dp,
            accentBand = DesktopAccentBand.PRIMARY,
            showElbowBar = false,
        ),
    )

    val CYBERPUNK: LayoutPack = CanonicalLayoutPacks.CYBERPUNK.copy(
        desktopAdaptation = CYBERPUNK_DESKTOP_ADAPTATION,
    )
    private val WIN95_DESKTOP_ADAPTATION: DesktopAdaptation = DesktopAdaptation(
        windowChrome = DesktopWindowChromeTokens(
            titleBarHeight = 32.dp,
            headerStyle = DesktopHeaderStyle.STANDARD,
            cornerStyle = DesktopCornerStyle.SHARP,
            panelRadius = 0.dp,
            controlRadius = 0.dp,
            borderWidth = 2.dp,
            shadow = DesktopShadowSpec(
                enabled = true,
                offsetX = 1.dp,
                offsetY = 2.dp,
                blurRadius = 0.dp,
                color = Color(0x73000000),
            ),
        ),
        menuBar = DesktopMenuBarTokens(
            height = 28.dp,
            fontSize = 11.sp,
            letterSpacingEm = 0.02f,
            textTransform = DesktopTextTransform.NONE,
            dropdownRadius = 0.dp,
            dropdownShadow = DesktopShadowSpec(
                enabled = true,
                offsetX = 2.dp,
                offsetY = 2.dp,
                blurRadius = 0.dp,
                color = Color(0x73000000),
            ),
        ),
        taskbar = DesktopTaskbarTokens(
            height = 40.dp,
            buttonRadius = 0.dp,
            dockAlignment = DesktopDockAlignment.LEFT,
            quickChatBorderRadius = 0.dp,
        ),
        cameraHud = DesktopAdaptationCameraHudTokens(
            panelRadius = 0.dp,
            buttonRadius = 0.dp,
            shadow = DesktopShadowSpec(
                enabled = true,
                offsetX = 2.dp,
                offsetY = 2.dp,
                blurRadius = 0.dp,
                color = Color(0x73000000),
            ),
        ),
        sweep = DesktopSweepTokens(
            elbowWidth = 28.dp,
            titleCapRadius = 0.dp,
            accentBand = DesktopAccentBand.PRIMARY,
            showElbowBar = false,
        ),
    )

    val WIN95: LayoutPack = CanonicalLayoutPacks.WIN95.copy(
        desktopAdaptation = WIN95_DESKTOP_ADAPTATION,
    )
    val RETRO_OS: LayoutPack = WIN95

    /** All 21 canonical layout packs from linkpoint-design. */
    val ALL: List<LayoutPack> = CanonicalLayoutPacks.ALL.map { pack ->
        when (pack.key) {
            POLISHED.key -> POLISHED
            ORBITAL.key -> ORBITAL
            COMPACT.key -> COMPACT
            STARGATE.key -> STARGATE
            WINAMP.key -> WINAMP
            PSP_XMB.key -> PSP_XMB
            MAC_AQUA.key -> MAC_AQUA
            TERMINAL.key -> TERMINAL
            PIP_BOY.key -> PIP_BOY
            SWISS.key -> SWISS
            BRUTALIST.key -> BRUTALIST
            SKEUOMORPH.key -> SKEUOMORPH
            LCARS.key -> LCARS
            METRO.key -> METRO
            FRUTIGER_AERO.key -> FRUTIGER_AERO
            RULE_RAIL.key -> RULE_RAIL
            PRESS.key -> PRESS
            LIQUID_GLASS.key -> LIQUID_GLASS
            M3_EXPRESSIVE.key -> M3_EXPRESSIVE
            CYBERPUNK.key -> CYBERPUNK
            WIN95.key -> WIN95
            else -> pack
        }
    }
    val DEFAULT: LayoutPack = M3_EXPRESSIVE

    /** Canonical layout keys sourced from linkpoint-design. */
    val CANONICAL_KEYS: Set<String> = CanonicalLayoutPacks.CANONICAL_KEYS

    /** Canonical key aliases (e.g. `art_deco` -> `rule_rail`, `modern_glass` -> `liquid_glass`, `material3` -> `m3_expressive`). */
    val ALIASES: Map<String, String> = CanonicalLayoutPacks.ALIASES

    private val byKeyMap: Map<String, LayoutPack> = ALL.associateBy { it.key }

    fun isCanonical(key: String?): Boolean {
        val resolved = resolveKey(key) ?: return false
        return resolved in CANONICAL_KEYS
    }

    /** Resolves a layout key or canonical alias to a registered Android layout key, or null if unknown. */
    fun resolveKey(key: String?): String? {
        val raw = key?.trim()?.lowercase()?.takeIf { it.isNotBlank() } ?: return null
        val mapped = ALIASES[raw] ?: raw
        return mapped.takeIf { byKeyMap.containsKey(it) }
    }

    /** Curated signature combinations from linkpoint-design and classic app skins for one-tap selection. */
    val FEATURED_COMBOS: List<FeaturedDesignCombo> = listOf(
        FeaturedDesignCombo(
            id = "m3_expressive_dark",
            label = "M3 Expressive",
            layoutKey = M3_EXPRESSIVE.key,
            paletteKey = "material_design_dark",
            labelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.SETTINGS_THEME_COMBO_M3_EXPRESSIVE_DARK_LABEL),
        ),
        FeaturedDesignCombo(
            id = "terminal_ink",
            label = "Ink Terminal",
            layoutKey = TERMINAL.key,
            paletteKey = "ink",
            labelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.SETTINGS_THEME_COMBO_TERMINAL_INK_LABEL),
        ),
        FeaturedDesignCombo(
            id = "cyberpunk_vaporwave",
            label = "Cyberpunk",
            layoutKey = CYBERPUNK.key,
            paletteKey = "vaporwave",
            labelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.SETTINGS_THEME_COMBO_CYBERPUNK_VAPORWAVE_LABEL),
        ),
        FeaturedDesignCombo(
            id = "liquid_glass_light",
            label = "Liquid Glass",
            layoutKey = LIQUID_GLASS.key,
            paletteKey = "liquid_glass",
            labelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.SETTINGS_THEME_COMBO_LIQUID_GLASS_LIGHT_LABEL),
        ),
        FeaturedDesignCombo(
            id = "pipboy_3000",
            label = "Pip-Boy 3000",
            layoutKey = PIP_BOY.key,
            paletteKey = "pipboy_green",
            labelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.SETTINGS_THEME_COMBO_PIPBOY_3000_LABEL),
        ),
        FeaturedDesignCombo(
            id = "mojave_amber",
            label = "Mojave Amber",
            layoutKey = PIP_BOY.key,
            paletteKey = "pipboy_amber",
            labelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.SETTINGS_THEME_COMBO_MOJAVE_AMBER_LABEL),
        ),
        FeaturedDesignCombo(
            id = "pipboy_vault_blue",
            label = "Vault Blue",
            layoutKey = PIP_BOY.key,
            paletteKey = "pipboy_blue",
            labelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.SETTINGS_THEME_COMBO_PIPBOY_VAULT_BLUE_LABEL),
        ),
        FeaturedDesignCombo(
            id = "pipboy_monochrome",
            label = "Monochrome",
            layoutKey = PIP_BOY.key,
            paletteKey = "pipboy_white",
            labelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.SETTINGS_THEME_COMBO_PIPBOY_MONOCHROME_LABEL),
        ),
        FeaturedDesignCombo(
            id = "pipboy_field_manual",
            label = "Field Manual",
            layoutKey = PIP_BOY.key,
            paletteKey = "pipboy_manual",
            labelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.SETTINGS_THEME_COMBO_PIPBOY_FIELD_MANUAL_LABEL),
        ),
        FeaturedDesignCombo(
            id = "metro_zune_hd",
            label = "Zune Metro",
            layoutKey = METRO.key,
            paletteKey = "metro_zune",
            labelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.SETTINGS_THEME_COMBO_METRO_ZUNE_HD_LABEL),
        ),
        FeaturedDesignCombo(
            id = "winamp_classic_combo",
            label = "Winamp 2.x",
            layoutKey = WINAMP.key,
            paletteKey = "winamp_classic",
            labelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.SETTINGS_THEME_COMBO_WINAMP_CLASSIC_COMBO_LABEL),
        ),
        FeaturedDesignCombo(
            id = "win95_desktop",
            label = "Windows 95",
            layoutKey = WIN95.key,
            paletteKey = "win95_classic",
            labelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.SETTINGS_THEME_COMBO_WIN95_DESKTOP_LABEL),
        ),
        FeaturedDesignCombo(
            id = "frutiger_aero_glass",
            label = "Frutiger Aero",
            layoutKey = FRUTIGER_AERO.key,
            paletteKey = "aero",
            labelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.SETTINGS_THEME_COMBO_FRUTIGER_AERO_GLASS_LABEL),
        ),
        FeaturedDesignCombo(
            id = "psp_xmb_wave",
            label = "PSP XMB",
            layoutKey = PSP_XMB.key,
            paletteKey = "xmb_wave",
            labelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.SETTINGS_THEME_COMBO_PSP_XMB_WAVE_LABEL),
        ),
        FeaturedDesignCombo(
            id = "mac_aqua_gel",
            label = "Mac OS Aqua",
            layoutKey = MAC_AQUA.key,
            paletteKey = "aqua_pinstripe",
            labelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.SETTINGS_THEME_COMBO_MAC_AQUA_GEL_LABEL),
        ),
        FeaturedDesignCombo(
            id = "stargate_atlantis",
            label = "Stargate Atlantis",
            layoutKey = STARGATE.key,
            paletteKey = "stargate_atlantis",
            labelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.SETTINGS_THEME_COMBO_STARGATE_ATLANTIS_LABEL),
        ),
        FeaturedDesignCombo(
            id = "m3_material_you",
            label = "Material You",
            layoutKey = M3_EXPRESSIVE.key,
            paletteKey = Palettes.MATERIAL_YOU_KEY,
            labelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.SETTINGS_THEME_COMBO_MATERIAL_YOU_LABEL),
        ),
        FeaturedDesignCombo(
            id = "lcars_tng",
            label = "LCARS TNG",
            layoutKey = LCARS.key,
            paletteKey = "lcars_tng",
            labelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.SETTINGS_THEME_COMBO_LCARS_TNG_LABEL),
        ),
        FeaturedDesignCombo(
            id = "art_deco_gold",
            label = "Art Deco",
            layoutKey = RULE_RAIL.key,
            paletteKey = "deco",
            labelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.SETTINGS_THEME_COMBO_ART_DECO_GOLD_LABEL),
        ),
        FeaturedDesignCombo(
            id = "skeuomorph_cassette",
            label = "Skeuomorph",
            layoutKey = SKEUOMORPH.key,
            paletteKey = "cassette",
            labelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.SETTINGS_THEME_COMBO_SKEUOMORPH_CASSETTE_LABEL),
        ),
    )

    fun byKey(key: String?): LayoutPack {
        val resolved = resolveKey(key)
        return (if (resolved != null) byKeyMap[resolved] else null) ?: DEFAULT
    }

    val M3_EXPRESSIVE_CORNER_EXTRA_SMALL: Dp = 4.dp
    val M3_EXPRESSIVE_CORNER_EXTRA_LARGE: Dp = 28.dp

    fun shapesFor(pack: LayoutPack): Shapes = when {
        pack.key == CYBERPUNK.key -> {
            val small = pack.cornerSmall.coerceAtLeast(4.dp)
            val large = pack.cornerLarge.coerceAtLeast(CYBERPUNK_CHAMFER_CUT_SIZE)
            Shapes(
                extraSmall = cyberpunkChamferShape(small),
                small = cyberpunkChamferShape(small),
                medium = cyberpunkChamferShape(large),
                large = cyberpunkChamferShape(large),
                extraLarge = cyberpunkChamferShape(large),
            )
        }

        pack.look.card == CardStyle.CHAMFER -> {
            val small = pack.cornerSmall.coerceAtLeast(4.dp)
            val medium = pack.cornerMedium.coerceAtLeast(6.dp)
            val large = pack.cornerLarge.coerceAtLeast(8.dp)
            Shapes(
                extraSmall = CutCornerShape(small),
                small = CutCornerShape(small),
                medium = CutCornerShape(medium),
                large = CutCornerShape(large),
                extraLarge = CutCornerShape(large),
            )
        }

        pack.key == M3_EXPRESSIVE.key -> {
            Shapes(
                extraSmall = RoundedCornerShape(M3_EXPRESSIVE_CORNER_EXTRA_SMALL),
                small = RoundedCornerShape(pack.cornerSmall),
                medium = RoundedCornerShape(pack.cornerMedium),
                large = RoundedCornerShape(pack.cornerLarge),
                extraLarge = RoundedCornerShape(M3_EXPRESSIVE_CORNER_EXTRA_LARGE),
            )
        }

        else -> {
            Shapes(
                extraSmall = RoundedCornerShape(pack.cornerSmall),
                small = RoundedCornerShape(pack.cornerSmall),
                medium = RoundedCornerShape(pack.cornerMedium),
                large = RoundedCornerShape(pack.cornerLarge),
                extraLarge = RoundedCornerShape(pack.cornerLarge),
            )
        }
    }

    /** Upper bound on `labelSmall` letter-spacing (sp) so compact badges and buttons never clip on 360dp viewports. */
    const val MAX_LABEL_SMALL_LETTER_SPACING: Float = 1.0f

    /** Expanded letter spacing (+0.09em, within +0.08em..+0.12em) for Dyslexia Reading Mode body text. */
    const val DYSLEXIA_LETTER_SPACING_EM: Float = 0.09f

    /** Minimum line-height multiplier (>= 1.5x) for Dyslexia Reading Mode body text. */
    const val DYSLEXIA_MIN_LINE_HEIGHT_MULTIPLIER: Float = 1.55f

    /**
     * Applies Dyslexia Reading Mode overrides to a reading [TextStyle]: switches to the bundled
     * OFL Atkinson Hyperlegible Next typeface, expands letter spacing by [DYSLEXIA_LETTER_SPACING_EM]
     * relative to the style's font size, and ensures line height is at least
     * [DYSLEXIA_MIN_LINE_HEIGHT_MULTIPLIER] times the font size.
     */
    fun applyDyslexiaReadingStyle(style: TextStyle): TextStyle {
        val baseSizeSp = if (style.fontSize.isSpecified) style.fontSize.value else 14f
        val expandedLetterSpacingSp = baseSizeSp * DYSLEXIA_LETTER_SPACING_EM
        val minLineHeightSp = baseSizeSp * DYSLEXIA_MIN_LINE_HEIGHT_MULTIPLIER
        val resolvedLineHeightSp = if (style.lineHeight.isSpecified) {
            maxOf(style.lineHeight.value, minLineHeightSp)
        } else {
            minLineHeightSp
        }
        return style.copy(
            fontFamily = PackFontRegistry.ATKINSON_HYPERLEGIBLE_NEXT,
            letterSpacing = expandedLetterSpacingSp.sp,
            lineHeight = resolvedLineHeightSp.sp,
        )
    }

    fun typographyFor(
        pack: LayoutPack,
        largeTypeEnabled: Boolean = false,
        dyslexiaReadingModeEnabled: Boolean = false,
    ): Typography {
        val base = Typography()
        val df = pack.displayFontFamily
        val bf = pack.bodyFontFamily
        val tracking = pack.headerLetterSpacing.sp
        val hasExplicitTracking = pack.headerLetterSpacing > 0f || pack.navChrome == NavChrome.BRUTALIST
        val labelSmallTracking = pack.headerLetterSpacing.coerceAtMost(MAX_LABEL_SMALL_LETTER_SPACING).sp
        val headlineWeight = when (pack.navChrome) {
            NavChrome.TOP_PIVOT, NavChrome.PSP_XMB -> FontWeight.Light

            NavChrome.LCARS_SPLIT_FRAME,
            NavChrome.BOTTOM_TERMINAL,
            NavChrome.ORBITAL_HUD,
            NavChrome.PIP_BOY,
            NavChrome.STARGATE_COMMAND,
            NavChrome.M3_EXPRESSIVE,
            NavChrome.WINAMP_CLASSIC,
            NavChrome.WIN95_CLASSIC,
            NavChrome.BRUTALIST,
            NavChrome.CYBERPUNK,
            -> FontWeight.Bold

            NavChrome.BOTTOM_DOCK,
            NavChrome.LEFT_RAIL,
            NavChrome.COMPACT_DOCK,
            NavChrome.BOTTOM_EDITORIAL,
            NavChrome.LIQUID_GLASS,
            NavChrome.FRUTIGER_AERO,
            NavChrome.MAC_AQUA,
            NavChrome.SWISS_GRID,
            NavChrome.SKEUOMORPH,
            -> FontWeight.SemiBold
        }
        val minMetadataDp = LpLayoutModel.geometryFor(pack.key).minMetadataDp
        val isEditorial = pack.navChrome == NavChrome.BOTTOM_EDITORIAL
        val isTerminal = pack.navChrome == NavChrome.BOTTOM_TERMINAL
        val resolved = if (!largeTypeEnabled) {
            Typography(
                displayLarge = base.displayLarge.copy(
                    fontFamily = df,
                    fontWeight = headlineWeight,
                    letterSpacing = if (hasExplicitTracking) tracking else base.displayLarge.letterSpacing,
                    lineHeight = if (isTerminal) 70.sp else base.displayLarge.lineHeight,
                ),
                displayMedium = base.displayMedium.copy(
                    fontFamily = df,
                    fontWeight = headlineWeight,
                    letterSpacing = if (hasExplicitTracking) tracking else base.displayMedium.letterSpacing,
                    lineHeight = if (isTerminal) 56.sp else base.displayMedium.lineHeight,
                ),
                displaySmall = base.displaySmall.copy(
                    fontFamily = df,
                    fontWeight = headlineWeight,
                    letterSpacing = if (hasExplicitTracking) tracking else base.displaySmall.letterSpacing,
                    lineHeight = if (isTerminal) 44.sp else base.displaySmall.lineHeight,
                ),
                headlineLarge = base.headlineLarge.copy(
                    fontFamily = df,
                    fontWeight = headlineWeight,
                    letterSpacing = tracking,
                    lineHeight = if (isTerminal) 40.sp else base.headlineLarge.lineHeight,
                ),
                headlineMedium = base.headlineMedium.copy(
                    fontFamily = df,
                    fontWeight = headlineWeight,
                    letterSpacing = tracking,
                    lineHeight = if (isTerminal) 35.sp else base.headlineMedium.lineHeight,
                ),
                headlineSmall = base.headlineSmall.copy(
                    fontFamily = df,
                    fontWeight = headlineWeight,
                    letterSpacing = tracking,
                    lineHeight = if (isTerminal) 30.sp else base.headlineSmall.lineHeight,
                ),
                titleLarge = base.titleLarge.copy(
                    fontFamily = df,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = tracking,
                    lineHeight = if (isTerminal) 27.sp else base.titleLarge.lineHeight,
                ),
                titleMedium = base.titleMedium.copy(
                    fontFamily = df,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = tracking,
                    lineHeight = if (isTerminal) 20.sp else base.titleMedium.lineHeight,
                ),
                titleSmall = base.titleSmall.copy(
                    fontFamily = df,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = tracking,
                    lineHeight = if (isTerminal) 18.sp else base.titleSmall.lineHeight,
                ),
                bodyLarge = when {
                    isEditorial -> base.bodyLarge.copy(fontFamily = bf, fontSize = 16.sp, lineHeight = 24.sp)
                    isTerminal -> base.bodyLarge.copy(fontFamily = bf, lineHeight = 20.sp)
                    else -> base.bodyLarge.copy(fontFamily = bf)
                },
                bodyMedium = when {
                    isEditorial -> base.bodyMedium.copy(fontFamily = bf, fontSize = 14.sp, lineHeight = 21.sp)
                    isTerminal -> base.bodyMedium.copy(fontFamily = bf, lineHeight = 18.sp)
                    else -> base.bodyMedium.copy(fontFamily = bf)
                },
                bodySmall = when {
                    isEditorial -> base.bodySmall.copy(fontFamily = bf, fontSize = 12.sp, lineHeight = 18.sp)
                    isTerminal -> base.bodySmall.copy(fontFamily = bf, lineHeight = 15.sp)
                    else -> base.bodySmall.copy(fontFamily = bf)
                },
                labelLarge = base.labelLarge.copy(
                    fontFamily = df,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = if (hasExplicitTracking) tracking else base.labelLarge.letterSpacing,
                    lineHeight = if (isTerminal) 18.sp else base.labelLarge.lineHeight,
                ),
                labelMedium = base.labelMedium.copy(
                    fontFamily = bf,
                    fontWeight = FontWeight.Medium,
                    letterSpacing = if (hasExplicitTracking) tracking else base.labelMedium.letterSpacing,
                    lineHeight = if (isTerminal) 15.sp else base.labelMedium.lineHeight,
                ),
                labelSmall = base.labelSmall.copy(
                    fontFamily = bf,
                    letterSpacing = if (hasExplicitTracking) labelSmallTracking else base.labelSmall.letterSpacing,
                    lineHeight = if (isTerminal) 14.sp else base.labelSmall.lineHeight,
                ),
            )
        } else {
            Typography(
                displayLarge = base.displayLarge.copy(
                    fontFamily = df,
                    fontWeight = headlineWeight,
                    letterSpacing = if (hasExplicitTracking) tracking else base.displayLarge.letterSpacing,
                    fontSize = 36.sp,
                    lineHeight = 48.sp,
                ),
                displayMedium = base.displayMedium.copy(
                    fontFamily = df,
                    fontWeight = headlineWeight,
                    letterSpacing = if (hasExplicitTracking) tracking else base.displayMedium.letterSpacing,
                    fontSize = 34.sp,
                    lineHeight = 46.sp,
                ),
                displaySmall = base.displaySmall.copy(
                    fontFamily = df,
                    fontWeight = headlineWeight,
                    letterSpacing = if (hasExplicitTracking) tracking else base.displaySmall.letterSpacing,
                    fontSize = 32.sp,
                    lineHeight = 44.sp,
                ),
                headlineLarge = base.headlineLarge.copy(
                    fontFamily = df,
                    fontWeight = headlineWeight,
                    letterSpacing = tracking,
                    fontSize = 32.sp,
                    lineHeight = 44.sp,
                ),
                headlineMedium = base.headlineMedium.copy(
                    fontFamily = df,
                    fontWeight = headlineWeight,
                    letterSpacing = tracking,
                    fontSize = 28.sp,
                    lineHeight = 40.sp,
                ),
                headlineSmall = base.headlineSmall.copy(
                    fontFamily = df,
                    fontWeight = headlineWeight,
                    letterSpacing = tracking,
                    fontSize = 26.sp,
                    lineHeight = 36.sp,
                ),
                titleLarge = base.titleLarge.copy(
                    fontFamily = df,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = tracking,
                    fontSize = if (isEditorial) 26.sp else 22.sp,
                    lineHeight = if (isEditorial) 36.sp else 32.sp,
                ),
                titleMedium = base.titleMedium.copy(
                    fontFamily = df,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = tracking,
                    fontSize = 20.sp,
                    lineHeight = 28.sp,
                ),
                titleSmall = base.titleSmall.copy(
                    fontFamily = df,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = tracking,
                    fontSize = 18.sp,
                    lineHeight = 26.sp,
                ),
                bodyLarge = base.bodyLarge.copy(
                    fontFamily = bf,
                    fontSize = if (isEditorial) 20.sp else 18.sp,
                    lineHeight = if (isEditorial) 32.sp else 29.sp,
                ),
                bodyMedium = base.bodyMedium.copy(fontFamily = bf, fontSize = 18.sp, lineHeight = 29.sp),
                bodySmall = base.bodySmall.copy(fontFamily = bf, fontSize = 16.sp, lineHeight = 26.sp),
                labelLarge = base.labelLarge.copy(
                    fontFamily = df,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = if (hasExplicitTracking) tracking else base.labelLarge.letterSpacing,
                    fontSize = 16.sp,
                    lineHeight = 24.sp,
                ),
                labelMedium = base.labelMedium.copy(
                    fontFamily = bf,
                    fontWeight = FontWeight.Medium,
                    letterSpacing = if (hasExplicitTracking) tracking else base.labelMedium.letterSpacing,
                    fontSize = 15.sp,
                    lineHeight = if (isEditorial) 24.sp else 22.sp,
                ),
                labelSmall = base.labelSmall.copy(
                    fontFamily = bf,
                    letterSpacing = if (hasExplicitTracking) labelSmallTracking else base.labelSmall.letterSpacing,
                    fontSize = 14.sp,
                    lineHeight = 22.sp,
                ),
            )
        }
        val clamped = resolved.clampToMinMetadataDp(minMetadataDp)
        return if (dyslexiaReadingModeEnabled) {
            clamped.copy(
                bodyLarge = applyDyslexiaReadingStyle(clamped.bodyLarge),
                bodyMedium = applyDyslexiaReadingStyle(clamped.bodyMedium),
                bodySmall = applyDyslexiaReadingStyle(clamped.bodySmall),
            )
        } else {
            clamped
        }
    }

    private fun isLargeTypeScale(typography: Typography): Boolean = (typography.titleLarge.fontSize.isSp && typography.titleLarge.fontSize.value >= 26f) ||
        (typography.bodyMedium.fontSize.isSp && typography.bodyMedium.fontSize.value >= 18f) ||
        (typography.labelSmall.fontSize.isSp && typography.labelSmall.fontSize.value >= 14f)

    /** Resolves editorial masthead title style: serif, SemiBold, 28sp/32sp, -0.25sp tracking, 1.12x line height. */
    fun editorialMastheadTitleStyle(
        pack: LayoutPack,
        typography: Typography,
        largeTypeEnabled: Boolean = isLargeTypeScale(typography),
    ): TextStyle {
        val fontSize = if (largeTypeEnabled) 32.sp else 28.sp
        return typography.titleLarge.copy(
            fontFamily = pack.bodyFontFamily,
            fontWeight = FontWeight.SemiBold,
            fontSize = fontSize,
            letterSpacing = (-0.25f).sp,
            lineHeight = (fontSize.value * 1.12f).sp,
        )
    }

    /** Resolves editorial masthead subtitle style: serif, 12sp/15sp, 0sp tracking, >= 1.5x line height. */
    fun editorialMastheadSubtitleStyle(
        pack: LayoutPack,
        typography: Typography,
        largeTypeEnabled: Boolean = isLargeTypeScale(typography),
    ): TextStyle {
        val base = typography.labelSmall
        val fontSize = if (largeTypeEnabled) 15.sp else 12.sp
        val baseLineHeightSp = if (base.lineHeight.isSp) base.lineHeight.value else 0f
        return base.copy(
            fontFamily = pack.bodyFontFamily,
            fontSize = fontSize,
            letterSpacing = 0.sp,
            lineHeight = maxOf(baseLineHeightSp, fontSize.value * 1.5f).sp,
        )
    }
}

/**
 * Clamps a metadata font [size] up to [minMetadataDp] (in `sp`) when [minMetadataDp] is positive.
 * Returns [size] unchanged when [minMetadataDp] <= 0, [size] is not in `sp`, or [size] already
 * meets the floor.
 */
fun clampMetadataFontSize(size: TextUnit, minMetadataDp: Int): TextUnit {
    if (minMetadataDp <= 0 || !size.isSp) return size
    val floor = minMetadataDp.toFloat()
    return if (size.value < floor) floor.sp else size
}

/**
 * Scales [lineHeight] proportionally when [fontSize] is raised to [minMetadataDp] (in `sp`),
 * preventing vertical clipping on monospaced lines. Returns [lineHeight] unchanged when no
 * clamping applies.
 */
fun clampMetadataLineHeight(
    fontSize: TextUnit,
    lineHeight: TextUnit,
    minMetadataDp: Int,
): TextUnit {
    if (minMetadataDp <= 0 || !fontSize.isSp || !lineHeight.isSp) return lineHeight
    val floor = minMetadataDp.toFloat()
    if (fontSize.value <= 0f || fontSize.value >= floor) return lineHeight
    return (lineHeight.value * (floor / fontSize.value)).sp
}

private fun TextStyle.clampToMinMetadataDp(minMetadataDp: Int): TextStyle {
    val clampedFontSize = clampMetadataFontSize(fontSize, minMetadataDp)
    if (clampedFontSize == fontSize) return this
    return copy(
        fontSize = clampedFontSize,
        lineHeight = clampMetadataLineHeight(fontSize, lineHeight, minMetadataDp),
    )
}

private fun Typography.clampToMinMetadataDp(minMetadataDp: Int): Typography {
    if (minMetadataDp <= 0) return this
    return Typography(
        displayLarge = displayLarge.clampToMinMetadataDp(minMetadataDp),
        displayMedium = displayMedium.clampToMinMetadataDp(minMetadataDp),
        displaySmall = displaySmall.clampToMinMetadataDp(minMetadataDp),
        headlineLarge = headlineLarge.clampToMinMetadataDp(minMetadataDp),
        headlineMedium = headlineMedium.clampToMinMetadataDp(minMetadataDp),
        headlineSmall = headlineSmall.clampToMinMetadataDp(minMetadataDp),
        titleLarge = titleLarge.clampToMinMetadataDp(minMetadataDp),
        titleMedium = titleMedium.clampToMinMetadataDp(minMetadataDp),
        titleSmall = titleSmall.clampToMinMetadataDp(minMetadataDp),
        bodyLarge = bodyLarge.clampToMinMetadataDp(minMetadataDp),
        bodyMedium = bodyMedium.clampToMinMetadataDp(minMetadataDp),
        bodySmall = bodySmall.clampToMinMetadataDp(minMetadataDp),
        labelLarge = labelLarge.clampToMinMetadataDp(minMetadataDp),
        labelMedium = labelMedium.clampToMinMetadataDp(minMetadataDp),
        labelSmall = labelSmall.clampToMinMetadataDp(minMetadataDp),
    )
}

/** Palette families per docs/NEW-VERSION-DESIGN.md §7. */
enum class PaletteFamily(val label: String, @param:StringRes val labelRes: Int) {
    ALL("All", labelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.ENUM_PALETTE_FAMILY_ALL)),
    TERMINAL_NEON("Terminal & Neon", labelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.ENUM_PALETTE_FAMILY_TERMINAL_NEON)),
    CONSOLE_AMBER("Console & Amber", labelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.ENUM_PALETTE_FAMILY_CONSOLE_AMBER)),
    METAL_JEWEL("Metal & Jewel", labelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.ENUM_PALETTE_FAMILY_METAL_JEWEL)),
    DAYLIGHT("Daylight", labelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.ENUM_PALETTE_FAMILY_DAYLIGHT)),
    DYNAMIC("Dynamic", labelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.ENUM_PALETTE_FAMILY_DYNAMIC)),
}

/** Curated layout × palette pairing featured in Appearance Studio. */
@Immutable
data class FeaturedDesignCombo(
    val id: String,
    val label: String,
    val layoutKey: String,
    val paletteKey: String,
    @param:StringRes val labelRes: Int? = null,
)

/**
 * Palette families per docs/NEW-VERSION-DESIGN.md §7, following the design
 * repo's explicit FAMILIES table (palettes.js) for all 64 canonical palettes.
 */
fun PaletteDef.family(): PaletteFamily = when {
    isDynamicPalette() -> PaletteFamily.DYNAMIC

    else -> CanonicalPalettes.FAMILIES[key]
        ?: if (light) PaletteFamily.DAYLIGHT else PaletteFamily.METAL_JEWEL
}
