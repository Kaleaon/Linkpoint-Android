package app.linkpoint.viewer.theme

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.CutCornerShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp

/**
 * Constructs a semantic [BorderStroke] from a [LayoutPack]'s [LayoutPack.borderWidth] (or an
 * explicit [width] override) and [color], avoiding raw `BorderStroke(...)` literals at call sites.
 */
internal fun LayoutPack.borderStroke(
    color: Color,
    width: Dp = borderWidth,
): BorderStroke = BorderStroke(width, color)

/**
 * Semantic slider track geometry driven by [ResolvedLook.sliderTrackStyle].
 */
enum class SliderTrackStyle {
    ROUNDED,
    SHARP,
    HAIRLINE,
    TACTILE_GROOVE,
    CHAMFERED,
    SEGMENTED_BLOCKS,
    SEGMENTED_PILLS,
}

/**
 * Semantic switch indicator style driven by [SkinControlProfile.switchStyle].
 */
enum class SwitchControlStyle {
    TERMINAL_BRACKET,
    METRO_BLOCK,
    LCARS_PILL,
    STARGATE_CHAMFER,
    WINAMP_LED,
    WIN95_BEVEL,
    AQUA_GEL,
    FROSTED_GLASS,
    AERO_GLOSS,
    XMB_LINE,
    SWISS_HAIRLINE,
    BRUTALIST_BLOCK,
    SKEUOMORPH_GROOVE,
    CYBERPUNK_HUD,
    ART_DECO_DIAMOND,
    EDITORIAL_RULE,
    ORBITAL_BEACON,
    COMPACT_CAPSULE,
    M3_EXPRESSIVE_PILL,
    DOCK_PILL,
}

/**
 * Semantic checkbox indicator style driven by [SkinControlProfile.checkboxStyle].
 */
enum class CheckboxControlStyle {
    TERMINAL_BOX,
    METRO_SQUARE,
    LCARS_PILL,
    STARGATE_CHAMFER,
    WIN95_INSET,
    WINAMP_LED,
    AQUA_GEL,
    FROSTED_GLASS,
    AERO_GLOSS,
    ART_DECO_DIAMOND,
    XMB_GLOW,
    SWISS_HAIRLINE,
    BRUTALIST_BLOCK,
    SKEUOMORPH_WELL,
    CYBERPUNK_HUD,
    EDITORIAL_RULE,
    ORBITAL_BEACON,
    COMPACT_ROUNDED,
    M3_EXPRESSIVE_BOX,
    DOCK_ROUNDED,
}

/**
 * Semantic radio indicator style driven by [SkinControlProfile.radioStyle].
 */
enum class RadioControlStyle {
    TERMINAL_RING,
    METRO_RING,
    LCARS_PILL,
    STARGATE_CHAMFER,
    WIN95_INSET,
    WINAMP_LED,
    AQUA_GEL,
    FROSTED_GLASS,
    AERO_GLOSS,
    ART_DECO_DIAMOND,
    XMB_RING,
    SWISS_SQUARE,
    BRUTALIST_SQUARE,
    SKEUOMORPH_WELL,
    CYBERPUNK_HUD,
    EDITORIAL_SQUARE,
    ORBITAL_BEACON,
    COMPACT_RING,
    M3_EXPRESSIVE_RING,
    DOCK_RING,
}

/**
 * Semantic slider thumb style driven by [SkinControlProfile.sliderThumbStyle].
 */
enum class SliderThumbStyle {
    TERMINAL_BLOCK,
    METRO_BAR,
    LCARS_PILL,
    STARGATE_CHAMFER,
    WINAMP_FADER,
    WIN95_BEVEL,
    AQUA_ORB,
    FROSTED_GLASS,
    XMB_ORB,
    ART_DECO_DIAMOND,
    EDITORIAL_MARKER,
    M3_EXPRESSIVE_BAR,
    SWISS_BAR,
    BRUTALIST_BLOCK,
    SKEUOMORPH_KNOB,
    CYBERPUNK_HUD,
    ORBITAL_BEACON,
    COMPACT_DOT,
    DOCK_ORB,
}

/**
 * Exhaustive, immutable descriptor of skin-native control treatments for a [LayoutPack].
 * Resolved centrally by [LookResolver.controlProfileFor] so native controls never fall through
 * to silent `else` branches.
 */
@Immutable
data class SkinControlProfile(
    val switchStyle: SwitchControlStyle,
    val checkboxStyle: CheckboxControlStyle,
    val radioStyle: RadioControlStyle,
    val sliderThumbStyle: SliderThumbStyle,
    val sliderTrackStyle: SliderTrackStyle,
)

/**
 * Semantic login header chrome treatment driven by [ResolvedLook.loginHeaderStyle].
 */
enum class LoginHeaderStyle {
    NONE,
    LCARS_ELBOW,
    EDITORIAL_RULES,
    TERMINAL_BANNER,
    ORBITAL_BEACON,
    PIP_BOY_CONSOLE,
    STARGATE_CHEVRONS,
    LIQUID_GLASS_PILL,
    M3_EXPRESSIVE_PILL,
    WINAMP_DECK,
    WIN95_TITLEBAR,
    FRUTIGER_AERO_GLOSS,
    PSP_XMB_DOT,
    MAC_AQUA_TITLEBAR,
    SWISS_GRID_RULE,
    BRUTALIST_BLOCK,
    SKEUOMORPH_BEZEL,
    CYBERPUNK_HUD,
    DOCK_PILL,
    COMPACT_STRIP,
    ART_DECO_RULE,
    METRO_PIVOT,
}

/**
 * Semantic chrome treatment for profile cards and Appearance Studio live previews.
 */
enum class PreviewCardChrome {
    STANDARD,
    LIQUID_GLASS,
    BEVEL_3D,
    FRUTIGER_AERO_GLOSS,
    SWISS_HAIRLINE,
    ART_DECO_STEPPED,
    BRUTALIST_FRAME,
    SKEUOMORPH_TACTILE,
    CYBERPUNK_CHAMFER,
    STARGATE_COMMAND,
    LCARS_CAP,
    MAC_AQUA_PINSTRIPE,
    CRT_TERMINAL,
    METRO_FLAT,
    PSP_XMB_FROSTED,
}

/**
 * Exhaustive semantic leading indicator for [app.linkpoint.viewer.ui.PresetGroupHeaderStrip],
 * resolved per [NavChrome] by [LookResolver.presetGroupHeaderIndicatorFor].
 */
enum class PresetGroupHeaderIndicator {
    LCARS_PILL_CAP,
    TERMINAL_COLONS,
    PIP_BOY_BRACKETS,
    STARGATE_CHEVRON,
    VERTICAL_RULE,
    METRO_BAR,
    MAC_AQUA_GEL,
    FRUTIGER_AERO_GLOSS,
    CYBERPUNK_SLASH,
    M3_EXPRESSIVE_PILL,
    WINAMP_LED_BAR,
    WIN95_BEVEL_SQUARE,
    ORBITAL_BEACON,
    BRUTALIST_BLOCK,
    TACTILE_DOT,
    SOFT_BADGE_DOT,
}

/**
 * Exhaustive semantic leading header badge for `ThemedToolPanel`, resolved per [NavChrome]
 * by [LookResolver.toolPanelChromeFor].
 */
enum class ToolPanelLeadingBadge {
    NONE,
    ORBITAL_DOT,
    STARGATE_CHEVRON,
    WINAMP_BAR,
    MAC_AQUA_TRAFFIC_LIGHTS,
    M3_PILL,
    PSP_DOT,
    CYBERPUNK_BRACKET,
    ART_DECO_DIAMOND,
}

/**
 * Exhaustive semantic corner-frame ornament applied on top of surface treatments in
 * `themedChromeSurfaceDecoration`, resolved per [NavChrome] by [LookResolver.toolPanelChromeFor].
 */
enum class SurfaceCornerFrame {
    NONE,
    PIP_BOY_BRACKETS,
    STARGATE_TACTICAL_FRAME,
    CYBERPUNK_CORNER_TICKS,
    ART_DECO_STEPPED_FRAME,
    ;

    /**
     * Whether this corner frame owns the outer perimeter stroke for shared chrome surfaces
     * (`ThemedHudSurface`, `ThemedToolPanel`, `ThemedDialog`, `ThemedBottomSheet`, and
     * `DecoratedChromeSurface`), so default flat `Surface` borders are suppressed to avoid
     * double-border collisions.
     */
    val ownsOuterBorder: Boolean
        get() = when (this) {
            STARGATE_TACTICAL_FRAME,
            ART_DECO_STEPPED_FRAME,
            -> true

            NONE,
            PIP_BOY_BRACKETS,
            CYBERPUNK_CORNER_TICKS,
            -> false
        }
}

/**
 * Exhaustive semantic chrome treatment for the WorldChatBar container, resolved per [NavChrome]
 * by [LookResolver.worldChatChromeFor].
 */
enum class WorldChatBarChromeStyle {
    FROSTED_GLASS,
    FRUTIGER_AERO_GLOSS,
    PSP_XMB_FROSTED,
    TOP_PIVOT_ACCENT,
    BEVEL_3D,
    SKEUOMORPH_BEVEL,
    PIP_BOY_BRACKETS,
    STARGATE_FRAME,
    CYBERPUNK_TICKS,
    ART_DECO_STEPPED,
    STANDARD,
}

/**
 * Exhaustive shadow elevation policy for the WorldChatBar container, resolved per [NavChrome]
 * by [LookResolver.worldChatChromeFor].
 */
enum class WorldChatBarShadowPolicy {
    CARD_ELEVATION,
    DEFAULT,
}

/**
 * Exhaustive semantic chrome treatment for nearby chat toast pills, resolved per [NavChrome]
 * by [LookResolver.worldChatChromeFor].
 */
enum class NearbyChatToastChromeStyle {
    BEVEL_3D,
    SKEUOMORPH_BEVEL,
    FRUTIGER_AERO_GLOSS,
    PSP_XMB_FROSTED,
    MAC_AQUA_GEL,
    PIP_BOY_BRACKETS,
    STARGATE_FRAME,
    CYBERPUNK_TICKS,
    ART_DECO_STEPPED,
    STANDARD,
}

/**
 * Exhaustive surface alpha policy for nearby chat toast pills, resolved per [NavChrome]
 * by [LookResolver.worldChatChromeFor].
 */
enum class NearbyChatToastSurfacePolicy {
    HUD_OVERLAY_ALPHA,
    CYBERPUNK_HIGH_OPACITY,
    ELEVATED_TACTILE,
    STANDARD,
}

/**
 * Exhaustive border stroke policy for nearby chat toast pills, resolved per [NavChrome]
 * by [LookResolver.worldChatChromeFor].
 */
enum class NearbyChatToastBorderPolicy {
    NONE,
    BRUTALIST_HUD,
    CYBERPUNK_CONTRAST_CLAMPED,
    BEVEL_TRANSPARENT,
    SKEUOMORPH_CONTROL,
    STANDARD_UNFOCUSED,
}

/**
 * Exhaustive resolved tokens for WorldChatBar and nearby chat toast chrome, centralized in
 * [LookResolver.worldChatChromeFor] so all 21 layout packs have explicit styling.
 */
@Immutable
data class WorldChatChromeTokens(
    val barChromeStyle: WorldChatBarChromeStyle,
    val barShadowPolicy: WorldChatBarShadowPolicy,
    val toastChromeStyle: NearbyChatToastChromeStyle,
    val toastSurfacePolicy: NearbyChatToastSurfacePolicy,
    val toastBorderPolicy: NearbyChatToastBorderPolicy,
)

/**
 * Exhaustive tactical perimeter style for the People radar scope, resolved per [NavChrome]
 * by [LookResolver.radarChromeProfileFor].
 */
enum class RadarPerimeterStyle {
    PIP_BOY_SCOPE,
    STARGATE_CHEVRONS,
    LIQUID_GLASS_HALO,
    ORBITAL_DUAL_RING,
    M3_SUBTLE_FILL,
    RETRO_BEVEL_RING,
    GLOSS_SPECULAR_RING,
    XMB_SILK_RING,
    CYBERPUNK_CHAMFER,
    TOP_PIVOT_TICKS,
    ART_DECO_PERIMETER,
    STANDARD,
}

/**
 * Exhaustive peripheral reticle style for SoundRadarOverlay, resolved per [NavChrome]
 * by [LookResolver.radarChromeProfileFor].
 */
enum class SoundRadarReticleStyle {
    STARGATE_CHEVRONS,
    PIP_BOY_COMPASS,
    CYBERPUNK_OCTAGON,
    FRUTIGER_AERO_ORB,
    ART_DECO_PERIMETER,
    CARDINAL_TICKS,
}

/**
 * Exhaustive crosshair color policy for the People radar scope, resolved per [NavChrome]
 * by [LookResolver.radarChromeProfileFor].
 */
enum class RadarCrosshairStyle {
    STARGATE_RETICLE,
    CYBERPUNK,
    TOP_PIVOT_PRIMARY,
    ART_DECO,
    PIP_BOY_DELEGATED,
    STANDARD_OUTLINE,
}

/**
 * Exhaustive concentric ring color policy for the People radar scope, resolved per [NavChrome]
 * by [LookResolver.radarChromeProfileFor].
 */
enum class RadarRingStyle {
    CYBERPUNK,
    ART_DECO,
    PIP_BOY,
    STANDARD,
}

/**
 * Exhaustive resolved radar chrome profile shared across PeopleScreens, RadarFilterSortLogic,
 * RadarTopPivotChrome, and SoundRadarOverlay.
 */
@Immutable
data class RadarChromeProfile(
    val perimeterStyle: RadarPerimeterStyle,
    val soundRadarReticleStyle: SoundRadarReticleStyle,
    val crosshairStyle: RadarCrosshairStyle,
    val ringStyle: RadarRingStyle,
    val headingConeAlpha: Float,
    val headingConeCrtAlpha: Float = headingConeAlpha,
)

/**
 * Exhaustive radial HUD geometry style for 3D viewport radial controls (radial pie menu, virtual
 * touch joystick, mouselook center reticle, stylus hover reticle, and precision loupe), resolved
 * strictly by [NavChrome] in [LookResolver.radialHudStyleFor].
 */
enum class RadialHudStyle {
    CYBERPUNK_OCTAGON,
    STANDARD,
}

/**
 * Immutable shared tool panel chrome tokens resolved exhaustively for every [NavChrome] pack.
 */
@Immutable
data class ToolPanelChromeTokens(
    val leadingBadge: ToolPanelLeadingBadge,
    val topStripHeight: Dp,
    val surfaceCornerFrame: SurfaceCornerFrame,
) {
    /**
     * Whether [surfaceCornerFrame] owns the outer perimeter stroke for shared chrome surfaces,
     * suppressing default flat `Surface` borders so the decorative frame renders without collision.
     */
    val frameOwnsOuterBorder: Boolean
        get() = surfaceCornerFrame.ownsOuterBorder
}

/**
 * Exhaustive semantic inactive foreground/background color pairing for `ThemedHudChip`,
 * resolved per [NavChrome] by [LookResolver.hudChipChromeFor].
 */
enum class HudChipInactiveColorRole {
    ACCENT_ON_BACKGROUND,
    ON_SURFACE_ON_CONTAINER_LOW,
    ACCENT_ON_CONTAINER_LOW,
    ON_SURFACE_ON_CONTAINER_HIGH,
    FROSTED_ON_SURFACE_ON_CONTAINER_HIGH,
    GLOSS_ON_SURFACE_ON_CONTAINER_HIGH,
}

/**
 * Exhaustive semantic border color policy for `ThemedHudChip`, resolved per [NavChrome]
 * by [LookResolver.hudChipChromeFor].
 */
enum class HudChipBorderColorRole {
    ACCENT_ALWAYS,
    OUTLINE_VARIANT_ALWAYS,
    ACCENT_WHEN_ACTIVE,
    FROSTED_ACCENT_WHEN_ACTIVE,
    GLOSS_ACCENT_WHEN_ACTIVE,
}

/**
 * Immutable shared HUD chip chrome tokens resolved exhaustively for every [NavChrome] pack.
 */
@Immutable
data class HudChipChromeTokens(
    val inactiveColorRole: HudChipInactiveColorRole,
    val activeCueThickness: Dp,
    val borderColorRole: HudChipBorderColorRole,
)

/**
 * Exhaustive semantic divider treatment under `ThemedSectionTitle`, resolved per [NavChrome]
 * by [LookResolver.sectionTitleChromeFor].
 */
enum class SectionTitleDividerKind {
    NONE,
    SINGLE,
    DOUBLE_EDITORIAL,
    ART_DECO_RULE,
}

/**
 * Exhaustive semantic typography & casing role for `ThemedSectionTitle`, resolved per [NavChrome]
 * by [LookResolver.sectionTitleChromeFor].
 */
enum class SectionTitleTypographyRole {
    LABEL_LARGE,
    METRO_LIGHT_LOWERCASE,
}

/**
 * Exhaustive semantic leading indicator for `ThemedSectionTitle`, resolved per [NavChrome]
 * by [LookResolver.sectionTitleChromeFor].
 */
enum class SectionTitleLeadingIndicator {
    NONE,
    LCARS_PILL_CAP,
    CIRCLE_DOT,
    STARGATE_CHEVRON,
    ART_DECO_DIAMOND,
    TERMINAL_PROMPT,
    WINAMP_LED_DOT,
    M3_EXPRESSIVE_PILL,
    CYBERPUNK_CHAMFER,
    METRO_BAR,
}

/**
 * Exhaustive semantic title color role for `ThemedSectionTitle`, resolved per [NavChrome]
 * by [LookResolver.sectionTitleChromeFor].
 */
enum class SectionTitleColorRole {
    PRIMARY,
    SECONDARY,
}

/**
 * Immutable shared section title chrome tokens resolved exhaustively for every [NavChrome] pack.
 */
@Immutable
data class SectionTitleChromeTokens(
    val dividerKind: SectionTitleDividerKind,
    val typographyRole: SectionTitleTypographyRole,
    val leadingIndicator: SectionTitleLeadingIndicator,
    val titleColorRole: SectionTitleColorRole,
)

/**
 * Semantic surface treatment descriptor resolved from [NavChrome] per `skin-contracts.v1.json`.
 */
enum class SurfaceTreatment {
    STANDARD,
    BEVEL,
    GLOSS,
    FROSTED,
    AQUA_PORCELAIN,
}

/**
 * Semantic box/terminal chrome treatment resolved from [NavChrome] by [LookResolver.chromeProfileFor].
 *
 * Separates ornamented Terminal/CRT chrome (`BOTTOM_TERMINAL`, `PIP_BOY`) from raw flat Brutalist
 * chrome (`BRUTALIST`) and standard box/default chrome (`COMPACT_DOCK` and all other packs) so
 * `CardStyle.BOX` packs never conflate `uppercaseHeaders` with Terminal ornaments.
 */
enum class ChromeProfile {
    TERMINAL_CRT,
    BRUTALIST,
    STANDARD,
}

/**
 * Semantic focus ring stroke treatment driven by [ResolvedLook.focusRingStyle].
 *
 * Retro OS (`CardStyle.BEVEL` + `HeadStyle.TITLEBAR`) renders a dotted focus rectangle inset
 * inside the 3D bevel, while all other layout packs render a solid perimeter focus ring.
 */
enum class FocusRingStyle {
    SOLID,
    DOTTED,
}

/**
 * Immutable, monotonically ordered control and spacing density tokens derived from
 * [LayoutPack.densityProfile] (`COMPACT` < `STANDARD` < `COMFORTABLE`), while always
 * preserving the `48.dp` WCAG 2.2 SC 2.5.8 minimum touch-target floor.
 */
@Immutable
data class ResolvedDensityTokens(
    val densityProfile: DensityProfile,
    val controlHorizontalPadding: Dp,
    val controlVerticalPadding: Dp,
    val textButtonHorizontalPadding: Dp,
    val menuItemHorizontalPadding: Dp,
    val menuItemVerticalPadding: Dp,
    val rowVerticalPadding: Dp,
    val microSpacing: Dp,
    val compactSpacing: Dp,
    val listSpacing: Dp,
    val screenPadding: Dp,
    val cardPadding: Dp,
    val sectionSpacing: Dp,
    val minTouchTarget: Dp = MIN_TOUCH_TARGET,
    val hudChipHorizontalPadding: Dp = 6.dp,
    val hudChipIconGap: Dp = 4.dp,
) {
    val itemSpacing: Dp
        get() = compactSpacing

    val microArrangement: Arrangement.HorizontalOrVertical
        get() = Arrangement.spacedBy(microSpacing)

    val itemArrangement: Arrangement.HorizontalOrVertical
        get() = Arrangement.spacedBy(itemSpacing)

    val listArrangement: Arrangement.HorizontalOrVertical
        get() = Arrangement.spacedBy(listSpacing)

    val sectionArrangement: Arrangement.HorizontalOrVertical
        get() = Arrangement.spacedBy(sectionSpacing)

    val buttonContentPadding: PaddingValues
        get() = PaddingValues(
            horizontal = controlHorizontalPadding,
            vertical = controlVerticalPadding,
        )

    val textButtonContentPadding: PaddingValues
        get() = PaddingValues(
            horizontal = textButtonHorizontalPadding,
            vertical = controlVerticalPadding,
        )

    val menuItemContentPadding: PaddingValues
        get() = PaddingValues(
            horizontal = menuItemHorizontalPadding,
            vertical = menuItemVerticalPadding,
        )

    val rowContentPadding: PaddingValues
        get() = PaddingValues(
            horizontal = controlHorizontalPadding,
            vertical = rowVerticalPadding,
        )

    val microContentPadding: PaddingValues
        get() = PaddingValues(microSpacing)

    val compactContentPadding: PaddingValues
        get() = PaddingValues(compactSpacing)

    val screenContentPadding: PaddingValues
        get() = PaddingValues(screenPadding)

    val cardContentPadding: PaddingValues
        get() = PaddingValues(cardPadding)

    companion object {
        val MIN_TOUCH_TARGET: Dp = 48.dp
    }
}

/**
 * Canonical control bevel tokens for Retro OS (`NavChrome.WIN95_CLASSIC`, 2dp double bevel)
 * and Winamp Classic (`NavChrome.WINAMP_CLASSIC`, 1.25dp single bevel) controls,
 * matching `linkpoint-design/docs/retro-os.json` (raised bevels for idle buttons/chips/tabs
 * and sunken bevels for pressed/selected controls and inset input wells) and
 * `linkpoint-design/docs/react/src/__tests__/pipboyRetroOs.test.jsx` (28dp × 28dp 0dp-radius
 * floater close buttons).
 */
@Immutable
data class RetroControlBevelTokens(
    val enabled: Boolean,
    val thickness: Dp,
    val doubleBevel: Boolean = thickness >= 2.dp,
    val raisedPolarity: Boolean = true,
    val sunkenPolarity: Boolean = false,
    val closeButtonSize: Dp = 28.dp,
    val closeButtonCornerRadius: Dp = 0.dp,
)

/**
 * Immutable geometry, shape, and alpha tokens for LCARS split-frame chrome, concave elbows,
 * sweep bars, panel spines, pill caps, and bottom-sheet handles.
 */
@Immutable
data class LcarsChromeTokens(
    val elbowOuterRadius: Dp = 26.dp,
    val elbowInnerRadius: Dp = 16.dp,
    val compactElbowOuterRadius: Dp = 16.dp,
    val compactElbowInnerRadius: Dp = 10.dp,
    val worldElbowOuterRadius: Dp = 20.dp,
    val worldElbowInnerRadius: Dp = 12.dp,
    val sweepBarHeight: Dp = 16.dp,
    val compactSweepBarHeight: Dp = 14.dp,
    val worldSweepBarHeight: Dp = 12.dp,
    val elbowOverhang: Dp = 20.dp,
    val wideHeaderMinHeight: Dp = 58.dp,
    val compactHeaderMinHeight: Dp = 52.dp,
    val wideSpineWidth: Dp = 14.dp,
    val compactSpineWidth: Dp = 76.dp,
    val sweepAccentBlockWidth: Dp = 44.dp,
    val sweepEndCapWidth: Dp = 24.dp,
    val sectionCapWidth: Dp = 18.dp,
    val sectionCapHeight: Dp = 8.dp,
    val settingsCapWidth: Dp = 22.dp,
    val settingsCapHeight: Dp = 10.dp,
    val dragHandlePrimaryWidth: Dp = 28.dp,
    val dragHandleSecondaryWidth: Dp = 12.dp,
    val dragHandleHeight: Dp = 5.dp,
    val dragHandleGap: Dp = 4.dp,
    val loginHeaderHeight: Dp = 24.dp,
    val loginSweepBarHeight: Dp = 10.dp,
    val loginEndCapWidth: Dp = 30.dp,
    val panelSpineGap: Dp = 3.dp,
    val panelSpineSweepBarHeight: Dp = 8.dp,
    val panelSpineInnerRadius: Dp = 6.dp,
    val panelSpineVerticalPadding: Dp = 4.dp,
    val headerHorizontalPadding: Dp = 4.dp,
    val headerVerticalPadding: Dp = 2.dp,
    val worldHeaderHorizontalPadding: Dp = 2.dp,
    val worldBadgeHorizontalPadding: Dp = 8.dp,
    val worldBadgeVerticalPadding: Dp = 6.dp,
    val dialogSweepBodyVerticalPadding: Dp = 16.dp,
    val cardAccentBarWidth: Dp = 10.dp,
    val sweepDeskTitleBarEndPadding: Dp = 5.dp,
    val toolHeaderHorizontalPadding: Dp = 12.dp,
    val toolHeaderVerticalPadding: Dp = 6.dp,
    val hudSurfaceBorderWidth: Dp = 1.5.dp,
    val sliderSegmentGap: Dp = 4.dp,
    val sliderSegmentHeight: Dp = 12.dp,
    val hudChipInactiveAlpha: Float = 0.85f,
    val slimRailLabelLetterSpacing: TextUnit = 0.2.sp,
    val labelLetterSpacing: TextUnit = 0.8.sp,
    val headerTitleLetterSpacing: TextUnit = 1.2.sp,
    val sweepTitleLetterSpacing: TextUnit = 1.6.sp,
    val pillShape: Shape = RoundedCornerShape(999.dp),
    val feedCardShape: Shape = RoundedCornerShape(
        topStart = 16.dp,
        topEnd = 8.dp,
        bottomStart = 8.dp,
        bottomEnd = 8.dp,
    ),
    val worldBadgeShape: Shape = RoundedCornerShape(
        topStart = 22.dp,
        bottomStart = 22.dp,
    ),
    val lowerSpineCapShape: Shape = RoundedCornerShape(
        bottomStart = 16.dp,
        topEnd = 5.dp,
        bottomEnd = 5.dp,
    ),
) {
    /**
     * Total horizontal width required by `LcarsPanelSpine`, combining the vertical spine
     * ([wideSpineWidth]) with the concave elbow sweep bar overhang ([panelSpineSweepBarHeight]).
     */
    val panelSpineTotalWidth: Dp
        get() = wideSpineWidth + panelSpineSweepBarHeight
}

/**
 * Titlebar action button chrome grammar for desktop floaters, matching
 * `linkpoint-design/docs/react/src/components/FloaterWindow.jsx:L162-L253`.
 */
enum class FloaterActionButtonStyle {
    /** 28dp square 0dp-radius raised bevel buttons (`HeadStyle.TITLEBAR`, Win95). */
    BEVEL,

    /** 24dp pill-rounded outlined buttons (`HeadStyle.SWEEP`, LCARS). */
    PILL,

    /** Left-aligned glossy traffic-light gel controls (`NavChrome.MAC_AQUA`). */
    TRAFFIC_LIGHT,

    /** 24dp outlined buttons using `layout.cornerSmall` radius (standard layouts). */
    OUTLINED,
}

/**
 * LCARS sweep elbow badge styling for desktop floater titlebars (`LCARS` when active, `SYS` when inactive),
 * matching `linkpoint-design/docs/react/src/components/FloaterWindow.jsx:L124-L147`.
 */
@Immutable
data class FloaterElbowBadgeTokens(
    val visible: Boolean,
    val label: String,
    val background: Color,
    val foreground: Color,
    val shape: Shape,
    val letterSpacingEm: Float,
    val elbowWidth: Dp = 30.dp,
    val titleCapRadius: Dp = 10.dp,
    val accentBand: DesktopAccentBand = DesktopAccentBand.PRIMARY,
)

/**
 * Pure, WCAG 2.2 AA contrast-verified desktop floater window chrome tokens resolved for a specific
 * `(isActive, isShaded)` state, mirroring `floaterWindowChromeStyle()` in
 * `linkpoint-design/docs/shared/look.js:L577-L625` and `FloaterWindow.jsx:L90-L253`.
 */
@Immutable
data class ResolvedFloaterChrome(
    val isActive: Boolean,
    val isShaded: Boolean,
    val isSweepDesk: Boolean,
    val isTitlebarChrome: Boolean,
    val isBevelFrame: Boolean,
    val isGlassChrome: Boolean = false,
    val isStargateTacticalFrame: Boolean = false,
    val isMacAquaChrome: Boolean = false,
    val isCyberpunkCornerTicksFrame: Boolean = false,
    val shadowPolicy: ShadowPolicy,
    val headerStyle: DesktopHeaderStyle = DesktopHeaderStyle.STANDARD,
    val cornerStyle: DesktopCornerStyle = DesktopCornerStyle.ROUNDED,
    val panelRadius: Dp = 10.dp,
    val controlRadius: Dp = 8.dp,
    val shape: Shape,
    val border: BorderStroke?,
    val borderWidth: Dp,
    val elevation: Dp,
    val shadow: DesktopShadowSpec,
    val windowSurface: Color,
    val titleBarHeight: Dp,
    val titleBarBackground: Color,
    val titleBarForeground: Color,
    val titleBarGap: Dp,
    val titleBarPadding: PaddingValues,
    val titleLetterSpacingEm: Float,
    val headerAccentRuleColor: Color = Color.Transparent,
    val headerSecondaryRuleColor: Color = headerAccentRuleColor,
    val useMonospaceTitle: Boolean = false,
    val showElbowBar: Boolean = false,
    val elbowWidth: Dp = 30.dp,
    val titleCapRadius: Dp = 10.dp,
    val accentBand: DesktopAccentBand = DesktopAccentBand.PRIMARY,
    val elbowBadge: FloaterElbowBadgeTokens,
    val actionButtonStyle: FloaterActionButtonStyle,
    val actionButtonSize: Dp,
    val actionButtonShape: Shape,
    val actionButtonBackground: Color,
    val actionButtonForeground: Color,
    val actionButtonBorderWidth: Dp,
    val actionButtonUseBevel: Boolean,
    val actionButtonAlpha: Float,
) {
    val isGeometricStepped: Boolean
        get() = headerStyle == DesktopHeaderStyle.GEOMETRIC_STEPPED &&
            !isBevelFrame &&
            !isTitlebarChrome &&
            !isSweepDesk &&
            !isStargateTacticalFrame &&
            !isMacAquaChrome
}

/**
 * Pure, JVM-testable resolved desktop menu bar tokens consuming all 6 fields of
 * [DesktopMenuBarTokens] (`height`, `fontSize`, `letterSpacingEm`, `textTransform`,
 * `dropdownRadius`, `dropdownShadow`).
 */
@Immutable
data class ResolvedDesktopMenuBarChrome(
    val height: Dp,
    val fontSize: TextUnit,
    val letterSpacingEm: Float,
    val textTransform: DesktopTextTransform,
    val controlShape: Shape,
    val dropdownRadius: Dp,
    val dropdownShape: Shape,
    val dropdownShadow: DesktopShadowSpec,
    val dropdownShadowElevation: Dp,
)

/**
 * Pure, JVM-testable resolved desktop taskbar tokens consuming all 4 fields of
 * [DesktopTaskbarTokens] (`height`, `buttonRadius`, `dockAlignment`, `quickChatBorderRadius`).
 */
@Immutable
data class ResolvedDesktopTaskbarChrome(
    val height: Dp,
    val buttonRadius: Dp,
    val buttonShape: Shape,
    val dockAlignment: DesktopDockAlignment,
    val quickChatBorderRadius: Dp,
    val quickChatShape: Shape,
)

/**
 * Pure, JVM-testable resolved desktop camera HUD tokens consuming all 3 fields of
 * [DesktopAdaptationCameraHudTokens] (`panelRadius`, `buttonRadius`, `shadow`).
 */
@Immutable
data class ResolvedDesktopCameraHudChrome(
    val panelRadius: Dp,
    val panelShape: Shape,
    val buttonRadius: Dp,
    val buttonShape: Shape,
    val shadow: DesktopShadowSpec,
    val shadowElevation: Dp,
)

/**
 * Precomputed four-state desktop floater chrome lookup table stored on [ResolvedLook]
 * so [ResolvedLook.resolveFloaterChrome] executes in O(1) with zero per-frame allocations.
 */
@Immutable
data class ResolvedFloaterChromeStates(
    val activeExpanded: ResolvedFloaterChrome,
    val activeShaded: ResolvedFloaterChrome,
    val inactiveExpanded: ResolvedFloaterChrome,
    val inactiveShaded: ResolvedFloaterChrome,
) {
    fun get(isActive: Boolean, isShaded: Boolean): ResolvedFloaterChrome = when {
        isActive && isShaded -> activeShaded
        isActive -> activeExpanded
        isShaded -> inactiveShaded
        else -> inactiveExpanded
    }
}

/**
 * Resolved, WCAG 2.2 AA contrast-verified visual tokens computed from a [LayoutPack]'s
 * [LayoutLook] and the active [ColorScheme] / [LinkpointColors].
 *
 * Modeled on `linkpoint-design/docs/react/src/theme/look.js` and memoized per
 * `(palette.key, layout.key)` in [LinkpointTheme] via [LocalLinkpointLook].
 */
@Immutable
data class ResolvedLook(
    val look: LayoutLook,
    val layoutKey: String,
    val navChrome: NavChrome,
    // Card & surface tokens
    val cardShape: Shape,
    val tileShape: Shape,
    val panelShape: Shape,
    val feedShape: Shape,
    val cardSurface: Color,
    val cardContrastSurface: Color,
    val tileSurface: Color,
    val sectionSurface: Color,
    val panelSurface: Color,
    val viewportOverlaySurface: Color,
    val cardContentColor: Color,
    val cardBorder: BorderStroke?,
    val panelBorder: BorderStroke?,
    val viewportOverlayBorder: BorderStroke?,
    val cardAccentBarWidth: Dp,
    val cardAccentBarColor: Color,
    val cardAccentOutlineWidth: Dp = 0.dp,
    val cardAccentOutlineColor: Color = Color.Transparent,
    val cardTopRuleWidth: Dp,
    val cardBottomRuleWidth: Dp,
    val cardTonalElevation: Dp,
    val cardShadowElevation: Dp,
    val shadowPolicy: ShadowPolicy,
    val elevatedChrome: Boolean,
    val flatOverlayChrome: Boolean = false,
    val surfaceTreatment: SurfaceTreatment,
    val chromeProfile: ChromeProfile,
    // Header tokens
    val headerBackground: Color,
    val headerForeground: Color,
    val headerDividerColor: Color,
    // Interactive control shapes
    val buttonShape: Shape,
    val badgeShape: Shape,
    val chipShape: Shape,
    val inputShape: Shape,
    val segShape: Shape,
    val navIndicatorShape: Shape,
    // Tonal surface roles (M3 surfaceDim / surfaceBright)
    val recessedSurface: Color,
    val highlightedSurface: Color,
    // Button colors (WCAG 2.2 AA verified)
    val primaryButtonContainer: Color,
    val primaryButtonContent: Color,
    val tonalButtonContainer: Color,
    val tonalButtonContent: Color,
    val outlinedButtonBorder: Color,
    val outlinedButtonContent: Color,
    val textButtonContent: Color,
    // Chip / segmented control colors (WCAG 2.2 AA verified)
    val chipActiveContainer: Color,
    val chipActiveContent: Color,
    val chipInactiveContainer: Color,
    val chipInactiveContent: Color,
    val chipBorderColor: Color,
    val segActiveContainer: Color,
    val segActiveContent: Color,
    val segInactiveContainer: Color,
    val segInactiveContent: Color,
    // Text field colors (WCAG 2.2 AA verified)
    val inputContainer: Color,
    val inputFocusedBorder: Color,
    val inputUnfocusedBorder: Color,
    val inputTextColor: Color,
    val inputPlaceholderColor: Color,
    val inputFocusedLabelColor: Color,
    val inputSupportingTextColor: Color,
    // Toggle / slider control tokens (WCAG 2.2 AA chrome verified)
    val controlTrackOn: Color,
    val controlTrackOff: Color,
    val controlThumbOn: Color,
    val controlThumbOff: Color,
    val controlBorder: Color,
    val controlTrackShape: Shape,
    val progressTrackShape: Shape,
    val controlThumbShape: Shape,
    val checkboxShape: Shape,
    val radioShape: Shape,
    val sliderTrackStyle: SliderTrackStyle,
    val controlProfile: SkinControlProfile,
    val retroControlBevel: RetroControlBevelTokens,
    // Focus indicator tokens (WCAG 2.2 SC 2.4.7 / SC 1.4.11 / Techniques G195 & C40)
    val focusRingColor: Color,
    val focusRingHaloColor: Color,
    val focusRingStyle: FocusRingStyle,
    val focusRingExtraInset: Dp,
    // Liquid Glass translucent + damped AGSL contrast-verified tokens
    val liquidGlassForeground: Color,
    val liquidGlassSecondaryForeground: Color,
    val liquidGlassAccentForeground: Color,
    val liquidGlassRimBorder: Color,
    val liquidGlassActivePillBorder: Color,
    // Profile, login, preview card, and shared chrome tokens
    val avatarClipShape: Shape,
    val loginHeaderStyle: LoginHeaderStyle,
    val previewCardChrome: PreviewCardChrome,
    val presetGroupHeaderIndicator: PresetGroupHeaderIndicator,
    val toolPanelChrome: ToolPanelChromeTokens,
    val hudChipChrome: HudChipChromeTokens,
    val sectionTitleChrome: SectionTitleChromeTokens,
    val worldChatChrome: WorldChatChromeTokens,
    val radarChrome: RadarChromeProfile,
    val radialHudStyle: RadialHudStyle = RadialHudStyle.STANDARD,
    // Spacing, profiles & typography flags
    val spacingUnit: Dp,
    val listSpacing: Dp,
    val cardStackSpacing: Dp,
    val densityTokens: ResolvedDensityTokens,
    val chipsEnabled: Boolean,
    val cornerProfile: CornerProfile,
    val densityProfile: DensityProfile,
    val motionProfile: MotionProfile,
    val controlBorderWidth: Dp,
    // HUD chip and 3D viewport overlay tokens
    val hudChipActiveBorderWidth: Dp,
    val hudChipInactiveAlpha: Float,
    val hudChipLabelFontFamily: FontFamily,
    val hudChipLabelLetterSpacing: TextUnit,
    val hudOverlayBorderWidth: Dp,
    val hudOverlaySurfaceAlpha: Float,
    val hudBannerSurfaceAlpha: Float,
    val hudMacroStripSurfaceAlpha: Float,
    val hudBannerBorderAlpha: Float,
    val hudOverlayBorderAlpha: Float,
    val statusDotShape: Shape,
    val hudStatusIndicatorShape: Shape,
    val swatchShape: Shape,
    val uppercaseLabels: Boolean,
    val headerLetterSpacing: Float,
    val segmentedDividerAlpha: Float = 1.0f,
    val bodyFontFamily: FontFamily = FontFamily.Default,
    val monoFontFamily: FontFamily,
    val measure: Dp?,
    // Palette-level visual effects resolved from PaletteDef.effects (palette-schema.v2.json)
    val paletteBlurEnabled: Boolean = false,
    val paletteBlurRadius: Float = 0f,
    val paletteOverlayEnabled: Boolean = false,
    val paletteOverlayColor: Color = Color.Unspecified,
    val paletteOverlayOpacity: Float = 0f,
    val paletteOverlayBlendMode: String? = null,
    val isLight: Boolean = false,
    val highContrast: Boolean = false,
    val textFloor: Double = ColorContrast.WCAG_AA_TEXT,
    val chromeFloor: Double = ColorContrast.WCAG_AA_CHROME,
    val specularHighlight: Color = Color.White,
    val lcars: LcarsChromeTokens = LcarsChromeTokens(),
    val desktopAdaptation: DesktopAdaptation = DesktopAdaptation.DEFAULT,
    val floaterChromeStates: ResolvedFloaterChromeStates? = null,
) {
    /**
     * Alias for [cardShadowElevation] for shell/chrome callers that read drop-shadow elevation.
     */
    val cardElevation: Dp
        get() = cardShadowElevation

    /**
     * Whether this look uses command-prompt terminal chrome (`>` prefixes, wireframe log rows,
     * and monospace chat inputs), shared by `NavChrome.BOTTOM_TERMINAL` and `NavChrome.PIP_BOY`.
     */
    val isCommandPromptChrome: Boolean
        get() = chromeProfile == ChromeProfile.TERMINAL_CRT

    /**
     * Effective [ShadowPolicy] for modal and floating overlay chrome. Flat wireframe
     * `CardStyle.BOX` / `CardStyle.FLAT` packs and sharp zero-elevation Swiss `CardStyle.RULE`
     * packs (e.g. `TERMINAL`, `BRUTALIST`, `METRO`, `SWISS`) suppress overlay tonal/drop-shadow
     * elevation to [ShadowPolicy.NONE].
     */
    val overlayShadowPolicy: ShadowPolicy
        get() = if (flatOverlayChrome) ShadowPolicy.NONE else shadowPolicy

    /**
     * Whether this look uses flat 1dp wireframe HUD/box chrome (`BRUTALIST` and `TERMINAL`),
     * matching [LookResolver.usesWireframeHudChrome].
     */
    val usesWireframeHudChrome: Boolean
        get() = look.card == CardStyle.BOX && cardShadowElevation == 0.dp

    /**
     * Resolves the semantic active/emphasis border width for cards, buttons, badges, swatches,
     * and drop zones. Flat wireframe `CardStyle.BOX` packs (such as `BRUTALIST` and `TERMINAL`)
     * stay locked to [controlBorderWidth] (`1.dp`) to preserve the 1dp wireframe grid, while
     * non-wireframe packs preserve [preferredWidth] (default `2.dp`) without inheriting
     * `NavChrome.TOP_PIVOT`'s `3.dp` HUD chip accent bar width.
     */
    fun emphasisBorderWidth(preferredWidth: Dp = 2.dp): Dp = if (usesWireframeHudChrome) controlBorderWidth else preferredWidth

    /**
     * Resolves an interactive border [color] against [cardContrastSurface], [panelSurface], an
     * optional [containerColor], and any [extraBackgrounds] (composited over [cardContrastSurface]
     * when translucent), raising translucent alpha or lightness to meet WCAG 2.1 SC 1.4.11
     * (`>= 3.0:1`) unless [enforceContrast] is `false` (for WCAG-exempt disabled states) or
     * [color] is transparent. When [clampOpaque] is `true` (default when [containerColor] or
     * [extraBackgrounds] is provided), opaque borders that fall below `3.0:1` are also
     * lightness-clamped.
     */
    fun resolveInteractiveBorderColor(
        color: Color,
        enforceContrast: Boolean = true,
        containerColor: Color? = null,
        extraBackgrounds: List<Color> = emptyList(),
        clampOpaque: Boolean = highContrast || containerColor != null || extraBackgrounds.isNotEmpty(),
    ): Color {
        if (!enforceContrast || color == Color.Transparent || color == Color.Unspecified) {
            return color
        }
        val minRatio = if (highContrast) LookResolver.HIGH_CONTRAST_CHROME_FLOOR else ColorContrast.WCAG_AA_CHROME
        fun normalizeExtraBackground(candidate: Color): Color? = candidate
            .takeIf {
                it != Color.Transparent &&
                    it != Color.Unspecified &&
                    it.alpha > 0f &&
                    it != cardSurface &&
                    it != cardContrastSurface &&
                    it != panelSurface
            }
            ?.let { fill ->
                if (fill.alpha < 1f) {
                    ColorContrast.compositeOver(fill, cardContrastSurface)
                } else {
                    fill.copy(alpha = 1f)
                }
            }

        val resolvedExtras = buildList {
            containerColor?.let(::normalizeExtraBackground)?.let(::add)
            for (bg in extraBackgrounds) {
                normalizeExtraBackground(bg)?.let(::add)
            }
        }.distinct()
        val backgrounds = if (resolvedExtras.isNotEmpty()) {
            resolvedExtras + listOf(cardContrastSurface, panelSurface)
        } else {
            listOf(cardContrastSurface, panelSurface)
        }
        val resolved = ColorContrast.resolveInteractiveBorderColor(
            borderColor = color,
            backgrounds = backgrounds,
            minRatio = minRatio,
            clampOpaque = clampOpaque,
        )
        if (
            resolvedExtras.isNotEmpty() &&
            (clampOpaque || color.alpha < 1f) &&
            color.alpha > 0f &&
            resolvedExtras.any { bg ->
                ColorContrast.compositedContrastRatio(resolved, bg) < minRatio
            }
        ) {
            return ColorContrast.resolveInteractiveBorderColor(
                borderColor = color,
                backgrounds = resolvedExtras,
                minRatio = minRatio,
                clampOpaque = clampOpaque,
            )
        }
        return resolved
    }

    /**
     * Constructs a semantic [BorderStroke] using this look's [controlBorderWidth] (or an optional
     * [width] override) and [color], avoiding raw `BorderStroke(1.dp, ...)` literals at call sites.
     * Active border colors are clamped to at least `3.0:1` (or `4.5:1` when [highContrast] is
     * `true`) against [cardContrastSurface], [panelSurface], an optional [containerColor], and any
     * [extraBackgrounds] unless [enforceContrast] is `false`.
     */
    fun borderStroke(
        color: Color = controlBorder,
        width: Dp = controlBorderWidth,
        enforceContrast: Boolean = true,
        containerColor: Color? = null,
        extraBackgrounds: List<Color> = emptyList(),
        clampOpaque: Boolean = highContrast || containerColor != null || extraBackgrounds.isNotEmpty(),
    ): BorderStroke = BorderStroke(
        width,
        resolveInteractiveBorderColor(
            color = color,
            enforceContrast = enforceContrast,
            containerColor = containerColor,
            extraBackgrounds = extraBackgrounds,
            clampOpaque = clampOpaque,
        ),
    )

    /**
     * Resolves desktop floater window chrome for the requested [isActive] and [isShaded] state,
     * mirroring `floaterWindowChromeStyle()` in `linkpoint-design/docs/shared/look.js:L577-L625`
     * and `FloaterWindow.jsx:L90-L253`.
     */
    fun resolveFloaterChrome(
        isActive: Boolean,
        isShaded: Boolean,
    ): ResolvedFloaterChrome = floaterChromeStates?.get(isActive = isActive, isShaded = isShaded)
        ?: LookResolver.resolveFloaterChrome(
            layout = LayoutPacks.byKey(layoutKey),
            colorScheme = buildLinkpointColorScheme(Palettes.ALL.first(), LayoutPacks.byKey(layoutKey)),
            isActive = isActive,
            isShaded = isShaded,
            desktopAdaptation = desktopAdaptation,
            paletteOverlayColor = if (paletteOverlayEnabled) paletteOverlayColor else Color.Unspecified,
            paletteOverlayOpacity = if (paletteOverlayEnabled) paletteOverlayOpacity else 0f,
            paletteOverlayBlendMode = if (paletteOverlayEnabled) paletteOverlayBlendMode else null,
        )
}

/**
 * Pure, JVM-testable look resolver modeled on `linkpoint-design/docs/react/src/theme/look.js`.
 * Performs zero Android framework calls and enforces WCAG 2.2 AA contrast (`>= 4.5:1` for text
 * and `>= 3.0:1` for chrome borders/controls) on every resolved surface pair.
 */
object LookResolver {

    /**
     * Constructs a semantic [BorderStroke] from non-composable style resolvers, avoiding raw
     * `BorderStroke(...)` calls in UI helper code.
     */
    fun borderStroke(
        color: Color,
        width: Dp = 1.dp,
    ): BorderStroke = BorderStroke(width, color)

    /** Resolves semantic surface treatment descriptor from [LayoutPack.navChrome] per `skin-contracts.v1.json`. */
    fun surfaceTreatmentFor(layout: LayoutPack): SurfaceTreatment = when (layout.navChrome) {
        NavChrome.BOTTOM_DOCK,
        NavChrome.LIQUID_GLASS,
        NavChrome.ORBITAL_HUD,
        NavChrome.PSP_XMB,
        -> SurfaceTreatment.FROSTED

        NavChrome.FRUTIGER_AERO,
        -> SurfaceTreatment.GLOSS

        NavChrome.MAC_AQUA,
        -> SurfaceTreatment.AQUA_PORCELAIN

        NavChrome.SKEUOMORPH,
        NavChrome.WIN95_CLASSIC,
        NavChrome.WINAMP_CLASSIC,
        -> SurfaceTreatment.BEVEL

        NavChrome.BOTTOM_EDITORIAL,
        NavChrome.BOTTOM_TERMINAL,
        NavChrome.BRUTALIST,
        NavChrome.COMPACT_DOCK,
        NavChrome.CYBERPUNK,
        NavChrome.LCARS_SPLIT_FRAME,
        NavChrome.LEFT_RAIL,
        NavChrome.M3_EXPRESSIVE,
        NavChrome.PIP_BOY,
        NavChrome.STARGATE_COMMAND,
        NavChrome.SWISS_GRID,
        NavChrome.TOP_PIVOT,
        -> SurfaceTreatment.STANDARD
    }

    /**
     * Resolves semantic box/terminal chrome profile from [LayoutPack.navChrome],
     * separating ornamented Terminal/CRT chrome (`BOTTOM_TERMINAL`, `PIP_BOY`),
     * raw flat Brutalist chrome (`BRUTALIST`), and standard chrome (`COMPACT_DOCK` and others).
     */
    fun chromeProfileFor(layout: LayoutPack): ChromeProfile = when (layout.navChrome) {
        NavChrome.BOTTOM_TERMINAL,
        NavChrome.PIP_BOY,
        -> ChromeProfile.TERMINAL_CRT

        NavChrome.BRUTALIST,
        -> ChromeProfile.BRUTALIST

        NavChrome.BOTTOM_DOCK,
        NavChrome.BOTTOM_EDITORIAL,
        NavChrome.COMPACT_DOCK,
        NavChrome.CYBERPUNK,
        NavChrome.FRUTIGER_AERO,
        NavChrome.LCARS_SPLIT_FRAME,
        NavChrome.LEFT_RAIL,
        NavChrome.LIQUID_GLASS,
        NavChrome.M3_EXPRESSIVE,
        NavChrome.MAC_AQUA,
        NavChrome.ORBITAL_HUD,
        NavChrome.PSP_XMB,
        NavChrome.SKEUOMORPH,
        NavChrome.STARGATE_COMMAND,
        NavChrome.SWISS_GRID,
        NavChrome.TOP_PIVOT,
        NavChrome.WIN95_CLASSIC,
        NavChrome.WINAMP_CLASSIC,
        -> ChromeProfile.STANDARD
    }

    /**
     * Resolves canonical retro control bevel tokens for [NavChrome.WIN95_CLASSIC]
     * (2dp double bevel) and [NavChrome.WINAMP_CLASSIC] (1.25dp single bevel), including
     * raised/sunken polarities and 28dp × 28dp 0dp-radius close button geometry.
     */
    fun retroControlBevelFor(layout: LayoutPack): RetroControlBevelTokens = when (layout.navChrome) {
        NavChrome.WIN95_CLASSIC -> RetroControlBevelTokens(
            enabled = true,
            thickness = 2.dp,
            doubleBevel = true,
            raisedPolarity = true,
            sunkenPolarity = false,
            closeButtonSize = 28.dp,
            closeButtonCornerRadius = 0.dp,
        )

        NavChrome.WINAMP_CLASSIC -> RetroControlBevelTokens(
            enabled = true,
            thickness = 1.25.dp,
            doubleBevel = false,
            raisedPolarity = true,
            sunkenPolarity = false,
            closeButtonSize = 28.dp,
            closeButtonCornerRadius = 0.dp,
        )

        NavChrome.BOTTOM_DOCK,
        NavChrome.BOTTOM_TERMINAL,
        NavChrome.LCARS_SPLIT_FRAME,
        NavChrome.TOP_PIVOT,
        NavChrome.LEFT_RAIL,
        NavChrome.BOTTOM_EDITORIAL,
        NavChrome.ORBITAL_HUD,
        NavChrome.COMPACT_DOCK,
        NavChrome.PIP_BOY,
        NavChrome.STARGATE_COMMAND,
        NavChrome.LIQUID_GLASS,
        NavChrome.M3_EXPRESSIVE,
        NavChrome.FRUTIGER_AERO,
        NavChrome.PSP_XMB,
        NavChrome.MAC_AQUA,
        NavChrome.SWISS_GRID,
        NavChrome.BRUTALIST,
        NavChrome.SKEUOMORPH,
        NavChrome.CYBERPUNK,
        -> RetroControlBevelTokens(
            enabled = false,
            thickness = 0.dp,
            doubleBevel = false,
            raisedPolarity = true,
            sunkenPolarity = false,
            closeButtonSize = 28.dp,
            closeButtonCornerRadius = 0.dp,
        )
    }

    /**
     * Resolves exhaustive [WorldChatChromeTokens] for all 21 [NavChrome] layout packs so
     * `WorldChatBar` and nearby chat toasts never fall through to non-exhaustive `else ->` blocks.
     */
    fun worldChatChromeFor(navChrome: NavChrome): WorldChatChromeTokens {
        val barChromeStyle = when (navChrome) {
            NavChrome.LIQUID_GLASS,
            NavChrome.ORBITAL_HUD,
            NavChrome.BOTTOM_DOCK,
            -> WorldChatBarChromeStyle.FROSTED_GLASS

            NavChrome.FRUTIGER_AERO -> WorldChatBarChromeStyle.FRUTIGER_AERO_GLOSS

            NavChrome.PSP_XMB -> WorldChatBarChromeStyle.PSP_XMB_FROSTED

            NavChrome.TOP_PIVOT -> WorldChatBarChromeStyle.TOP_PIVOT_ACCENT

            NavChrome.WINAMP_CLASSIC,
            NavChrome.WIN95_CLASSIC,
            -> WorldChatBarChromeStyle.BEVEL_3D

            NavChrome.SKEUOMORPH -> WorldChatBarChromeStyle.SKEUOMORPH_BEVEL

            NavChrome.PIP_BOY -> WorldChatBarChromeStyle.PIP_BOY_BRACKETS

            NavChrome.STARGATE_COMMAND -> WorldChatBarChromeStyle.STARGATE_FRAME

            NavChrome.CYBERPUNK -> WorldChatBarChromeStyle.CYBERPUNK_TICKS

            NavChrome.LEFT_RAIL -> WorldChatBarChromeStyle.ART_DECO_STEPPED

            NavChrome.BOTTOM_TERMINAL,
            NavChrome.LCARS_SPLIT_FRAME,
            NavChrome.BOTTOM_EDITORIAL,
            NavChrome.COMPACT_DOCK,
            NavChrome.M3_EXPRESSIVE,
            NavChrome.MAC_AQUA,
            NavChrome.SWISS_GRID,
            NavChrome.BRUTALIST,
            -> WorldChatBarChromeStyle.STANDARD
        }
        val barShadowPolicy = when (navChrome) {
            NavChrome.SKEUOMORPH -> WorldChatBarShadowPolicy.CARD_ELEVATION

            NavChrome.BOTTOM_DOCK,
            NavChrome.BOTTOM_TERMINAL,
            NavChrome.LCARS_SPLIT_FRAME,
            NavChrome.TOP_PIVOT,
            NavChrome.LEFT_RAIL,
            NavChrome.BOTTOM_EDITORIAL,
            NavChrome.ORBITAL_HUD,
            NavChrome.COMPACT_DOCK,
            NavChrome.PIP_BOY,
            NavChrome.STARGATE_COMMAND,
            NavChrome.LIQUID_GLASS,
            NavChrome.M3_EXPRESSIVE,
            NavChrome.WINAMP_CLASSIC,
            NavChrome.WIN95_CLASSIC,
            NavChrome.FRUTIGER_AERO,
            NavChrome.PSP_XMB,
            NavChrome.MAC_AQUA,
            NavChrome.SWISS_GRID,
            NavChrome.BRUTALIST,
            NavChrome.CYBERPUNK,
            -> WorldChatBarShadowPolicy.DEFAULT
        }
        val toastChromeStyle = when (navChrome) {
            NavChrome.WINAMP_CLASSIC,
            NavChrome.WIN95_CLASSIC,
            -> NearbyChatToastChromeStyle.BEVEL_3D

            NavChrome.SKEUOMORPH -> NearbyChatToastChromeStyle.SKEUOMORPH_BEVEL

            NavChrome.FRUTIGER_AERO -> NearbyChatToastChromeStyle.FRUTIGER_AERO_GLOSS

            NavChrome.PSP_XMB -> NearbyChatToastChromeStyle.PSP_XMB_FROSTED

            NavChrome.MAC_AQUA -> NearbyChatToastChromeStyle.MAC_AQUA_GEL

            NavChrome.PIP_BOY -> NearbyChatToastChromeStyle.PIP_BOY_BRACKETS

            NavChrome.STARGATE_COMMAND -> NearbyChatToastChromeStyle.STARGATE_FRAME

            NavChrome.CYBERPUNK -> NearbyChatToastChromeStyle.CYBERPUNK_TICKS

            NavChrome.LEFT_RAIL -> NearbyChatToastChromeStyle.ART_DECO_STEPPED

            NavChrome.BOTTOM_DOCK,
            NavChrome.BOTTOM_TERMINAL,
            NavChrome.LCARS_SPLIT_FRAME,
            NavChrome.TOP_PIVOT,
            NavChrome.BOTTOM_EDITORIAL,
            NavChrome.ORBITAL_HUD,
            NavChrome.COMPACT_DOCK,
            NavChrome.LIQUID_GLASS,
            NavChrome.M3_EXPRESSIVE,
            NavChrome.SWISS_GRID,
            NavChrome.BRUTALIST,
            -> NearbyChatToastChromeStyle.STANDARD
        }
        val toastSurfacePolicy = when (navChrome) {
            NavChrome.BRUTALIST -> NearbyChatToastSurfacePolicy.HUD_OVERLAY_ALPHA

            NavChrome.CYBERPUNK -> NearbyChatToastSurfacePolicy.CYBERPUNK_HIGH_OPACITY

            NavChrome.SKEUOMORPH -> NearbyChatToastSurfacePolicy.ELEVATED_TACTILE

            NavChrome.BOTTOM_DOCK,
            NavChrome.BOTTOM_TERMINAL,
            NavChrome.LCARS_SPLIT_FRAME,
            NavChrome.TOP_PIVOT,
            NavChrome.LEFT_RAIL,
            NavChrome.BOTTOM_EDITORIAL,
            NavChrome.ORBITAL_HUD,
            NavChrome.COMPACT_DOCK,
            NavChrome.PIP_BOY,
            NavChrome.STARGATE_COMMAND,
            NavChrome.LIQUID_GLASS,
            NavChrome.M3_EXPRESSIVE,
            NavChrome.WINAMP_CLASSIC,
            NavChrome.WIN95_CLASSIC,
            NavChrome.FRUTIGER_AERO,
            NavChrome.PSP_XMB,
            NavChrome.MAC_AQUA,
            NavChrome.SWISS_GRID,
            -> NearbyChatToastSurfacePolicy.STANDARD
        }
        val toastBorderPolicy = when (navChrome) {
            NavChrome.STARGATE_COMMAND,
            NavChrome.LEFT_RAIL,
            NavChrome.M3_EXPRESSIVE,
            -> NearbyChatToastBorderPolicy.NONE

            NavChrome.BRUTALIST -> NearbyChatToastBorderPolicy.BRUTALIST_HUD

            NavChrome.CYBERPUNK -> NearbyChatToastBorderPolicy.CYBERPUNK_CONTRAST_CLAMPED

            NavChrome.WINAMP_CLASSIC,
            NavChrome.WIN95_CLASSIC,
            -> NearbyChatToastBorderPolicy.BEVEL_TRANSPARENT

            NavChrome.SKEUOMORPH -> NearbyChatToastBorderPolicy.SKEUOMORPH_CONTROL

            NavChrome.BOTTOM_DOCK,
            NavChrome.BOTTOM_TERMINAL,
            NavChrome.LCARS_SPLIT_FRAME,
            NavChrome.TOP_PIVOT,
            NavChrome.BOTTOM_EDITORIAL,
            NavChrome.ORBITAL_HUD,
            NavChrome.COMPACT_DOCK,
            NavChrome.PIP_BOY,
            NavChrome.LIQUID_GLASS,
            NavChrome.FRUTIGER_AERO,
            NavChrome.PSP_XMB,
            NavChrome.MAC_AQUA,
            NavChrome.SWISS_GRID,
            -> NearbyChatToastBorderPolicy.STANDARD_UNFOCUSED
        }
        return WorldChatChromeTokens(
            barChromeStyle = barChromeStyle,
            barShadowPolicy = barShadowPolicy,
            toastChromeStyle = toastChromeStyle,
            toastSurfacePolicy = toastSurfacePolicy,
            toastBorderPolicy = toastBorderPolicy,
        )
    }

    /**
     * Resolves the [RadialHudStyle] strictly from [navChrome] so only [NavChrome.CYBERPUNK]
     * renders octagonal wireframe geometry while sibling chamfered packs such as
     * [NavChrome.STARGATE_COMMAND] retain their existing circular/tactical geometry.
     */
    fun radialHudStyleFor(navChrome: NavChrome): RadialHudStyle = when (navChrome) {
        NavChrome.CYBERPUNK -> RadialHudStyle.CYBERPUNK_OCTAGON

        NavChrome.BOTTOM_DOCK,
        NavChrome.BOTTOM_TERMINAL,
        NavChrome.LCARS_SPLIT_FRAME,
        NavChrome.TOP_PIVOT,
        NavChrome.LEFT_RAIL,
        NavChrome.BOTTOM_EDITORIAL,
        NavChrome.ORBITAL_HUD,
        NavChrome.COMPACT_DOCK,
        NavChrome.PIP_BOY,
        NavChrome.STARGATE_COMMAND,
        NavChrome.LIQUID_GLASS,
        NavChrome.M3_EXPRESSIVE,
        NavChrome.WINAMP_CLASSIC,
        NavChrome.WIN95_CLASSIC,
        NavChrome.FRUTIGER_AERO,
        NavChrome.PSP_XMB,
        NavChrome.MAC_AQUA,
        NavChrome.SWISS_GRID,
        NavChrome.BRUTALIST,
        NavChrome.SKEUOMORPH,
        -> RadialHudStyle.STANDARD
    }

    /**
     * Resolves an exhaustive [RadarChromeProfile] for all 21 [NavChrome] layout packs, unifying
     * radar perimeter, sound-radar reticle, crosshair, concentric rings, and heading cone alpha.
     */
    fun radarChromeProfileFor(navChrome: NavChrome): RadarChromeProfile {
        val perimeterStyle = when (navChrome) {
            NavChrome.PIP_BOY -> RadarPerimeterStyle.PIP_BOY_SCOPE

            NavChrome.STARGATE_COMMAND -> RadarPerimeterStyle.STARGATE_CHEVRONS

            NavChrome.LIQUID_GLASS -> RadarPerimeterStyle.LIQUID_GLASS_HALO

            NavChrome.ORBITAL_HUD -> RadarPerimeterStyle.ORBITAL_DUAL_RING

            NavChrome.M3_EXPRESSIVE -> RadarPerimeterStyle.M3_SUBTLE_FILL

            NavChrome.WINAMP_CLASSIC,
            NavChrome.WIN95_CLASSIC,
            -> RadarPerimeterStyle.RETRO_BEVEL_RING

            NavChrome.FRUTIGER_AERO,
            NavChrome.MAC_AQUA,
            -> RadarPerimeterStyle.GLOSS_SPECULAR_RING

            NavChrome.PSP_XMB -> RadarPerimeterStyle.XMB_SILK_RING

            NavChrome.CYBERPUNK -> RadarPerimeterStyle.CYBERPUNK_CHAMFER

            NavChrome.TOP_PIVOT -> RadarPerimeterStyle.TOP_PIVOT_TICKS

            NavChrome.LEFT_RAIL -> RadarPerimeterStyle.ART_DECO_PERIMETER

            NavChrome.BOTTOM_DOCK,
            NavChrome.BOTTOM_TERMINAL,
            NavChrome.LCARS_SPLIT_FRAME,
            NavChrome.BOTTOM_EDITORIAL,
            NavChrome.COMPACT_DOCK,
            NavChrome.SWISS_GRID,
            NavChrome.BRUTALIST,
            NavChrome.SKEUOMORPH,
            -> RadarPerimeterStyle.STANDARD
        }
        val soundRadarReticleStyle = when (navChrome) {
            NavChrome.STARGATE_COMMAND -> SoundRadarReticleStyle.STARGATE_CHEVRONS

            NavChrome.PIP_BOY -> SoundRadarReticleStyle.PIP_BOY_COMPASS

            NavChrome.CYBERPUNK -> SoundRadarReticleStyle.CYBERPUNK_OCTAGON

            NavChrome.FRUTIGER_AERO -> SoundRadarReticleStyle.FRUTIGER_AERO_ORB

            NavChrome.LEFT_RAIL -> SoundRadarReticleStyle.ART_DECO_PERIMETER

            NavChrome.BOTTOM_DOCK,
            NavChrome.BOTTOM_TERMINAL,
            NavChrome.LCARS_SPLIT_FRAME,
            NavChrome.TOP_PIVOT,
            NavChrome.BOTTOM_EDITORIAL,
            NavChrome.ORBITAL_HUD,
            NavChrome.COMPACT_DOCK,
            NavChrome.LIQUID_GLASS,
            NavChrome.M3_EXPRESSIVE,
            NavChrome.WINAMP_CLASSIC,
            NavChrome.WIN95_CLASSIC,
            NavChrome.PSP_XMB,
            NavChrome.MAC_AQUA,
            NavChrome.SWISS_GRID,
            NavChrome.BRUTALIST,
            NavChrome.SKEUOMORPH,
            -> SoundRadarReticleStyle.CARDINAL_TICKS
        }
        val crosshairStyle = when (navChrome) {
            NavChrome.STARGATE_COMMAND -> RadarCrosshairStyle.STARGATE_RETICLE

            NavChrome.CYBERPUNK -> RadarCrosshairStyle.CYBERPUNK

            NavChrome.TOP_PIVOT -> RadarCrosshairStyle.TOP_PIVOT_PRIMARY

            NavChrome.LEFT_RAIL -> RadarCrosshairStyle.ART_DECO

            NavChrome.PIP_BOY -> RadarCrosshairStyle.PIP_BOY_DELEGATED

            NavChrome.BOTTOM_DOCK,
            NavChrome.BOTTOM_TERMINAL,
            NavChrome.LCARS_SPLIT_FRAME,
            NavChrome.BOTTOM_EDITORIAL,
            NavChrome.ORBITAL_HUD,
            NavChrome.COMPACT_DOCK,
            NavChrome.LIQUID_GLASS,
            NavChrome.M3_EXPRESSIVE,
            NavChrome.WINAMP_CLASSIC,
            NavChrome.WIN95_CLASSIC,
            NavChrome.FRUTIGER_AERO,
            NavChrome.PSP_XMB,
            NavChrome.MAC_AQUA,
            NavChrome.SWISS_GRID,
            NavChrome.BRUTALIST,
            NavChrome.SKEUOMORPH,
            -> RadarCrosshairStyle.STANDARD_OUTLINE
        }
        val ringStyle = when (navChrome) {
            NavChrome.CYBERPUNK -> RadarRingStyle.CYBERPUNK

            NavChrome.LEFT_RAIL -> RadarRingStyle.ART_DECO

            NavChrome.PIP_BOY -> RadarRingStyle.PIP_BOY

            NavChrome.BOTTOM_DOCK,
            NavChrome.BOTTOM_TERMINAL,
            NavChrome.LCARS_SPLIT_FRAME,
            NavChrome.TOP_PIVOT,
            NavChrome.BOTTOM_EDITORIAL,
            NavChrome.ORBITAL_HUD,
            NavChrome.COMPACT_DOCK,
            NavChrome.STARGATE_COMMAND,
            NavChrome.LIQUID_GLASS,
            NavChrome.M3_EXPRESSIVE,
            NavChrome.WINAMP_CLASSIC,
            NavChrome.WIN95_CLASSIC,
            NavChrome.FRUTIGER_AERO,
            NavChrome.PSP_XMB,
            NavChrome.MAC_AQUA,
            NavChrome.SWISS_GRID,
            NavChrome.BRUTALIST,
            NavChrome.SKEUOMORPH,
            -> RadarRingStyle.STANDARD
        }
        val headingConeAlpha = when (navChrome) {
            NavChrome.PIP_BOY -> 0.22f

            NavChrome.STARGATE_COMMAND -> 0.26f

            NavChrome.CYBERPUNK -> 0.28f

            NavChrome.LIQUID_GLASS -> 0.18f

            NavChrome.ORBITAL_HUD -> 0.20f

            NavChrome.M3_EXPRESSIVE -> 0.26f

            NavChrome.TOP_PIVOT -> 0.28f

            NavChrome.LEFT_RAIL -> 0.25f

            NavChrome.BOTTOM_DOCK,
            NavChrome.BOTTOM_TERMINAL,
            NavChrome.LCARS_SPLIT_FRAME,
            NavChrome.BOTTOM_EDITORIAL,
            NavChrome.COMPACT_DOCK,
            NavChrome.WINAMP_CLASSIC,
            NavChrome.WIN95_CLASSIC,
            NavChrome.FRUTIGER_AERO,
            NavChrome.PSP_XMB,
            NavChrome.MAC_AQUA,
            NavChrome.SWISS_GRID,
            NavChrome.BRUTALIST,
            NavChrome.SKEUOMORPH,
            -> 0.22f
        }
        val headingConeCrtAlpha = if (navChrome == NavChrome.PIP_BOY) 0.30f else headingConeAlpha
        return RadarChromeProfile(
            perimeterStyle = perimeterStyle,
            soundRadarReticleStyle = soundRadarReticleStyle,
            crosshairStyle = crosshairStyle,
            ringStyle = ringStyle,
            headingConeAlpha = headingConeAlpha,
            headingConeCrtAlpha = headingConeCrtAlpha,
        )
    }

    /**
     * Returns true for sharp-cornered [CardStyle.BEVEL] packs such as Retro OS / Win95
     * (`cornerMedium == 0.dp || cornerSmall == 0.dp`), matching `docs/shared/look.js` (`isSharpBevel`).
     */
    fun isSharpBevel(layout: LayoutPack): Boolean = layout.look.card == CardStyle.BEVEL && (layout.cornerMedium == 0.dp || layout.cornerSmall == 0.dp)

    /**
     * Returns true for sharp-cornered [CardStyle.BEVEL] resolved looks such as Retro OS / Win95
     * and Winamp Classic (`look.look.card == CardStyle.BEVEL && look.cornerProfile == CornerProfile.SHARP`).
     */
    fun isSharpBevel(look: ResolvedLook): Boolean = look.look.card == CardStyle.BEVEL && look.cornerProfile == CornerProfile.SHARP

    /**
     * Returns true for frosted capsule-corner layout packs whose desktop floaters use
     * [LayoutPack.cornerLarge] when expanded and [LayoutPack.cornerSmall] when shaded
     * (`NavChrome.LIQUID_GLASS` and `NavChrome.ORBITAL_HUD`), while keeping
     * `NavChrome.BOTTOM_DOCK` (`POLISHED`) and `NavChrome.PSP_XMB` on their
     * `desktopAdaptation.windowChrome` corner overrides.
     */
    internal fun usesFrostedCapsuleFloaterCorners(layout: LayoutPack): Boolean = layout.navChrome == NavChrome.LIQUID_GLASS || layout.navChrome == NavChrome.ORBITAL_HUD

    /**
     * Resolves semantic focus ring stroke style from [LayoutPack.look], matching
     * `[data-card-look="bevel"][data-head-look="titlebar"]` in `linkpoint-design`.
     */
    fun focusRingStyleFor(layout: LayoutPack): FocusRingStyle = if (layout.look.card == CardStyle.BEVEL && layout.look.head == HeadStyle.TITLEBAR) {
        FocusRingStyle.DOTTED
    } else {
        FocusRingStyle.SOLID
    }

    /**
     * Resolves extra focus ring inset distance to clear 3D bevel borders on Retro OS controls.
     */
    fun focusRingExtraInsetFor(layout: LayoutPack): Dp = if (layout.look.card == CardStyle.BEVEL && layout.look.head == HeadStyle.TITLEBAR) {
        2.dp
    } else {
        0.dp
    }

    private val PILL_CORNER_SHAPE: Shape = RoundedCornerShape(999.dp)

    /** Resolves the start rail shape for the Skeuomorph shell from [layout]. */
    fun skeuomorphRailShapeFor(layout: LayoutPack): Shape = RoundedCornerShape(
        topEnd = layout.cornerLarge,
        bottomEnd = layout.cornerLarge,
    )

    /** Resolves the top bar shape for the Skeuomorph shell from [layout]. */
    fun skeuomorphTopBarShapeFor(layout: LayoutPack, useStartRail: Boolean): Shape = if (useStartRail) {
        RoundedCornerShape(bottomEnd = layout.cornerLarge)
    } else {
        RoundedCornerShape(
            bottomStart = layout.cornerLarge,
            bottomEnd = layout.cornerLarge,
        )
    }

    /** Resolves semantic button shape purely from a [LayoutPack] and its [LayoutLook]. */
    fun buttonShapeFor(layout: LayoutPack): Shape = when (layout.look.card) {
        CardStyle.FLAT -> RectangleShape

        CardStyle.CAP -> PILL_CORNER_SHAPE

        CardStyle.CHAMFER -> CutCornerShape(layout.cornerSmall.coerceAtLeast(4.dp))

        CardStyle.BOX, CardStyle.CRT -> if (layout.cornerSmall == 0.dp) RectangleShape else RoundedCornerShape(layout.cornerSmall)

        CardStyle.RULE, CardStyle.QUIET -> if (layout.cornerSmall == 0.dp) RectangleShape else RoundedCornerShape(layout.cornerSmall)

        CardStyle.BEVEL -> if (isSharpBevel(layout)) RectangleShape else RoundedCornerShape(layout.cornerSmall.coerceAtLeast(8.dp))

        CardStyle.GLOSS -> if (layout.navChrome == NavChrome.FRUTIGER_AERO) {
            RoundedCornerShape(layout.cornerSmall)
        } else {
            RoundedCornerShape(999.dp)
        }

        CardStyle.FROSTED -> RoundedCornerShape(layout.cornerSmall.coerceAtLeast(10.dp))

        CardStyle.SOFT -> if (layout.navChrome == NavChrome.MAC_AQUA || layout.cornerSmall >= 10.dp) RoundedCornerShape(999.dp) else RoundedCornerShape(layout.cornerSmall.coerceAtLeast(8.dp))

        CardStyle.TONAL -> RoundedCornerShape(999.dp)
    }

    /** Resolves semantic badge/chip shape purely from a [LayoutPack] and its [LayoutLook]. */
    fun badgeShapeFor(layout: LayoutPack): Shape = when (layout.look.card) {
        CardStyle.FLAT -> RectangleShape

        CardStyle.CAP, CardStyle.TONAL, CardStyle.GLOSS, CardStyle.FROSTED -> PILL_CORNER_SHAPE

        CardStyle.CHAMFER -> CutCornerShape(layout.cornerSmall.coerceAtLeast(4.dp))

        CardStyle.BOX, CardStyle.CRT -> if (layout.cornerSmall == 0.dp) RectangleShape else RoundedCornerShape(layout.cornerSmall)

        CardStyle.RULE, CardStyle.QUIET -> if (layout.cornerSmall == 0.dp) RectangleShape else RoundedCornerShape(layout.cornerSmall)

        CardStyle.BEVEL -> when {
            isSharpBevel(layout) -> RectangleShape
            layout.look.chips -> RoundedCornerShape(999.dp)
            else -> RoundedCornerShape(layout.cornerSmall.coerceAtLeast(6.dp))
        }

        CardStyle.SOFT -> if (layout.look.chips) RoundedCornerShape(999.dp) else RoundedCornerShape(layout.cornerSmall.coerceAtLeast(6.dp))
    }

    /**
     * Resolves semantic status indicator dot shape from [layout] geometry.
     * All 11 [CornerProfile.SHARP] packs resolve to non-circular pack geometry; rounded and pilled
     * packs keep [CircleShape].
     */
    fun hudStatusIndicatorShapeFor(layout: LayoutPack): Shape = when {
        !layout.isSharpCorners -> CircleShape
        layout.look.card == CardStyle.CHAMFER -> badgeShapeFor(layout)
        layout.cornerSmall == 0.dp -> RectangleShape
        else -> RoundedCornerShape(layout.cornerSmall.coerceAtMost(2.dp))
    }

    /**
     * Resolves semantic color swatch shape from [layout] geometry.
     * Sharp packs resolve to sharp or chamfered geometry via [badgeShapeFor]; rounded and pilled
     * packs keep [CircleShape].
     */
    fun swatchShapeFor(layout: LayoutPack): Shape = if (layout.isSharpCorners) badgeShapeFor(layout) else CircleShape

    /**
     * Resolves immutable LCARS geometry, spacing, shape, and alpha tokens for [layout],
     * monotonically scaled by [densityTokensFor] (`COMPACT` < `STANDARD` < `COMFORTABLE`).
     */
    fun lcarsTokensFor(layout: LayoutPack): LcarsChromeTokens {
        val density = densityTokensFor(layout)
        val scale = when (density.densityProfile) {
            DensityProfile.COMPACT -> 0.90f
            DensityProfile.STANDARD -> 1.00f
            DensityProfile.COMFORTABLE -> 1.15f
        }
        val medium = layout.cornerMedium.coerceAtLeast(0.dp)
        val lowerEnd = (medium / 3f).coerceAtLeast(0.dp)
        return LcarsChromeTokens(
            elbowOuterRadius = 26.dp * scale,
            elbowInnerRadius = 16.dp * scale,
            compactElbowOuterRadius = 16.dp * scale,
            compactElbowInnerRadius = 10.dp * scale,
            worldElbowOuterRadius = 20.dp * scale,
            worldElbowInnerRadius = 12.dp * scale,
            sweepBarHeight = 16.dp * scale,
            compactSweepBarHeight = 14.dp * scale,
            worldSweepBarHeight = 12.dp * scale,
            elbowOverhang = 20.dp * scale,
            wideHeaderMinHeight = (58.dp * scale).coerceAtLeast(density.minTouchTarget),
            compactHeaderMinHeight = (52.dp * scale).coerceAtLeast(density.minTouchTarget),
            wideSpineWidth = 14.dp * scale,
            compactSpineWidth = 76.dp * scale,
            sweepAccentBlockWidth = 44.dp * scale,
            sweepEndCapWidth = 24.dp * scale,
            sectionCapWidth = 18.dp * scale,
            sectionCapHeight = 8.dp * scale,
            settingsCapWidth = 22.dp * scale,
            settingsCapHeight = 10.dp * scale,
            dragHandlePrimaryWidth = 28.dp * scale,
            dragHandleSecondaryWidth = 12.dp * scale,
            dragHandleHeight = 5.dp * scale,
            dragHandleGap = density.listSpacing * 0.5f,
            loginHeaderHeight = 24.dp * scale,
            loginSweepBarHeight = 10.dp * scale,
            loginEndCapWidth = 30.dp * scale,
            panelSpineGap = density.listSpacing * 0.4f,
            panelSpineSweepBarHeight = 8.dp * scale,
            panelSpineInnerRadius = 6.dp * scale,
            panelSpineVerticalPadding = 4.dp * scale,
            headerHorizontalPadding = density.screenPadding * 0.5f,
            headerVerticalPadding = density.screenPadding * 0.25f,
            worldHeaderHorizontalPadding = density.screenPadding * 0.25f,
            worldBadgeHorizontalPadding = density.cardPadding,
            worldBadgeVerticalPadding = density.rowVerticalPadding,
            dialogSweepBodyVerticalPadding = (10.dp + density.cardPadding * 0.5f).coerceAtMost(18.dp),
            cardAccentBarWidth = 10.dp * scale,
            sweepDeskTitleBarEndPadding = 5.dp * scale,
            toolHeaderHorizontalPadding = 12.dp * scale,
            toolHeaderVerticalPadding = 6.dp * scale,
            hudSurfaceBorderWidth = (1.5.dp * scale).coerceAtLeast(1.dp),
            sliderSegmentGap = 4.dp * scale,
            sliderSegmentHeight = (12.dp * scale).coerceAtMost(14.dp),
            slimRailLabelLetterSpacing = 0.2.sp,
            labelLetterSpacing = 0.8.sp,
            headerTitleLetterSpacing = 1.2.sp,
            sweepTitleLetterSpacing = 1.6.sp,
            feedCardShape = RoundedCornerShape(
                topStart = 16.dp * scale,
                topEnd = 8.dp * scale,
                bottomStart = 8.dp * scale,
                bottomEnd = 8.dp * scale,
            ),
            worldBadgeShape = RoundedCornerShape(
                topStart = medium,
                bottomStart = medium,
            ),
            lowerSpineCapShape = RoundedCornerShape(
                bottomStart = medium,
                topEnd = lowerEnd,
                bottomEnd = lowerEnd,
            ),
        )
    }

    /** Resolves semantic list spacing from [densityTokensFor] so it scales monotonically with [DensityProfile]. */
    fun listSpacingFor(layout: LayoutPack): Dp = densityTokensFor(layout).listSpacing

    /**
     * Resolves vertical spacing between stacked cards in list containers.
     * Preserves `0.dp` for zero-gap quiet/ruled card stacks ([LayoutPacks.PRESS] and
     * [LayoutPacks.RULE_RAIL]), while all other packs inherit [densityTokensFor]'s `listSpacing`.
     */
    fun cardStackSpacingFor(layout: LayoutPack): Dp = if (
        layout.look.gap == 0.dp &&
        (layout.look.card == CardStyle.QUIET || layout.look.card == CardStyle.RULE)
    ) {
        layout.look.gap
    } else {
        densityTokensFor(layout).listSpacing
    }

    /**
     * Resolves monotonically scaled control & row density tokens from [DensityProfile]
     * (`COMPACT` < `STANDARD` < `COMFORTABLE`), keeping [ResolvedDensityTokens.minTouchTarget]
     * pinned at `>= 48.dp` across every tier.
     */
    fun densityTokensFor(profile: DensityProfile): ResolvedDensityTokens = when (profile) {
        DensityProfile.COMPACT -> ResolvedDensityTokens(
            densityProfile = DensityProfile.COMPACT,
            controlHorizontalPadding = 12.dp,
            controlVerticalPadding = 6.dp,
            textButtonHorizontalPadding = 6.dp,
            menuItemHorizontalPadding = 10.dp,
            menuItemVerticalPadding = 6.dp,
            rowVerticalPadding = 6.dp,
            microSpacing = 2.dp,
            compactSpacing = 4.dp,
            listSpacing = 6.dp,
            screenPadding = 8.dp,
            cardPadding = 8.dp,
            sectionSpacing = 12.dp,
            minTouchTarget = ResolvedDensityTokens.MIN_TOUCH_TARGET,
            hudChipHorizontalPadding = 5.dp,
            hudChipIconGap = 3.dp,
        )

        DensityProfile.STANDARD -> ResolvedDensityTokens(
            densityProfile = DensityProfile.STANDARD,
            controlHorizontalPadding = 18.dp,
            controlVerticalPadding = 10.dp,
            textButtonHorizontalPadding = 8.dp,
            menuItemHorizontalPadding = 14.dp,
            menuItemVerticalPadding = 8.dp,
            rowVerticalPadding = 10.dp,
            microSpacing = 4.dp,
            compactSpacing = 6.dp,
            listSpacing = 10.dp,
            screenPadding = 12.dp,
            cardPadding = 12.dp,
            sectionSpacing = 16.dp,
            minTouchTarget = ResolvedDensityTokens.MIN_TOUCH_TARGET,
            hudChipHorizontalPadding = 6.dp,
            hudChipIconGap = 4.dp,
        )

        DensityProfile.COMFORTABLE -> ResolvedDensityTokens(
            densityProfile = DensityProfile.COMFORTABLE,
            controlHorizontalPadding = 24.dp,
            controlVerticalPadding = 12.dp,
            textButtonHorizontalPadding = 10.dp,
            menuItemHorizontalPadding = 18.dp,
            menuItemVerticalPadding = 12.dp,
            rowVerticalPadding = 14.dp,
            microSpacing = 6.dp,
            compactSpacing = 8.dp,
            listSpacing = 14.dp,
            screenPadding = 16.dp,
            cardPadding = 16.dp,
            sectionSpacing = 20.dp,
            minTouchTarget = ResolvedDensityTokens.MIN_TOUCH_TARGET,
            hudChipHorizontalPadding = 7.dp,
            hudChipIconGap = 5.dp,
        )
    }

    /**
     * Resolves [ResolvedDensityTokens] from [layout], preserving the Swiss Grid 8dp / 16dp / 24dp
     * modular rhythm when [LayoutPack.navChrome] is [NavChrome.SWISS_GRID], honoring
     * [NavChrome.FRUTIGER_AERO] and [NavChrome.BOTTOM_TERMINAL] spacing overrides, and clamping
     * positive [LayoutLook.gap] to `4.dp..6.dp` for [DensityProfile.COMPACT] packs (such as
     * Brutalist `4.dp`).
     *
     * When [compactDensityEnabled] is `true`, overrides spacing tokens to
     * [DensityProfile.COMPACT] across all layout packs while keeping
     * [ResolvedDensityTokens.minTouchTarget] pinned at `48.dp`.
     */
    fun densityTokensFor(
        layout: LayoutPack,
        compactDensityEnabled: Boolean = false,
    ): ResolvedDensityTokens {
        if (compactDensityEnabled) {
            val compactBase = densityTokensFor(DensityProfile.COMPACT)
            return if (layout.densityProfile == DensityProfile.COMPACT && layout.look.gap > 0.dp) {
                compactBase.copy(listSpacing = layout.look.gap.coerceIn(4.dp, 6.dp))
            } else {
                compactBase
            }
        }
        val base = densityTokensFor(layout.densityProfile)
        return when {
            layout.navChrome == NavChrome.SWISS_GRID -> base.copy(
                rowVerticalPadding = 16.dp,
                microSpacing = 4.dp,
                compactSpacing = 8.dp,
                listSpacing = 16.dp,
                screenPadding = 16.dp,
                cardPadding = 16.dp,
                sectionSpacing = 24.dp,
            )

            layout.navChrome == NavChrome.FRUTIGER_AERO -> base.copy(
                microSpacing = 4.dp,
                compactSpacing = 8.dp,
                listSpacing = layout.look.gap,
                screenPadding = layout.spacingUnit,
                cardPadding = layout.spacingUnit,
            )

            layout.navChrome == NavChrome.BOTTOM_TERMINAL -> base.copy(
                microSpacing = 3.dp,
                compactSpacing = 6.dp,
                listSpacing = layout.look.gap,
            )

            layout.densityProfile == DensityProfile.COMPACT && layout.look.gap > 0.dp ->
                base.copy(listSpacing = layout.look.gap.coerceIn(4.dp, 6.dp))

            else -> base
        }
    }

    /**
     * Resolves the bottom divider opacity for [SegStyle.TEXT] segmented sub-view bars:
     * opaque (`1.0f`) for all [SegStyle.TEXT] packs (and [NavChrome.BRUTALIST]) so the
     * WCAG-calibrated [ResolvedLook.headerDividerColor] preserves `>= 3.0:1` non-text contrast
     * (WCAG 2.2 AA SC 1.4.11), and `0.45f` for non-text segmented styles.
     */
    fun segmentedDividerAlphaFor(layout: LayoutPack): Float = if (layout.look.seg == SegStyle.TEXT || layout.navChrome == NavChrome.BRUTALIST) {
        1.0f
    } else {
        0.45f
    }

    /**
     * Resolves the navigation indicator shape from [LayoutPack.look] and
     * [LayoutPack.navIndicatorRadius] (linkpoint-design schema v4 `navIndicatorRadiusDp`).
     * [CardStyle.CHAMFER] packs (Cyberpunk, Stargate) resolve to [CutCornerShape] matching
     * [buttonShapeFor] and [badgeShapeFor], LCARS uses asymmetric outer-end-cap pill rounding
     * (`0 999dp 999dp 0`), Material 3 uses a symmetric `999.dp` pill, and sharp 0dp non-chamfer
     * packs collapse to [RectangleShape].
     */
    fun navIndicatorShapeFor(layout: LayoutPack): Shape {
        if (layout.look.card == CardStyle.CHAMFER) {
            return CutCornerShape(layout.cornerSmall.coerceAtLeast(4.dp))
        }
        val radius = layout.navIndicatorRadius
        return if (radius.isZero) {
            RectangleShape
        } else {
            RoundedCornerShape(
                topStart = radius.topStart,
                topEnd = radius.topEnd,
                bottomEnd = radius.bottomEnd,
                bottomStart = radius.bottomStart,
            )
        }
    }

    /** Resolves card shape for the given [LayoutPack] and [LayoutLook]. */
    fun cardShapeFor(layout: LayoutPack): Shape = when (layout.look.card) {
        CardStyle.FLAT -> RectangleShape

        CardStyle.CAP -> RoundedCornerShape(
            topStart = 0.dp,
            bottomStart = 0.dp,
            topEnd = layout.cornerMedium,
            bottomEnd = layout.cornerMedium,
        )

        CardStyle.CHAMFER -> CutCornerShape(layout.cornerMedium.coerceAtLeast(6.dp))

        CardStyle.BOX, CardStyle.CRT -> if (layout.cornerMedium == 0.dp) RectangleShape else RoundedCornerShape(layout.cornerMedium)

        CardStyle.RULE, CardStyle.QUIET -> RectangleShape

        CardStyle.BEVEL -> if (isSharpBevel(layout)) RectangleShape else RoundedCornerShape(layout.cornerMedium)

        CardStyle.SOFT, CardStyle.GLOSS, CardStyle.FROSTED -> RoundedCornerShape(layout.cornerMedium)

        CardStyle.TONAL -> RoundedCornerShape(layout.cornerMedium)
    }

    /** Resolves panel shape for floating [ThemedToolPanel] containers. */
    fun panelShapeFor(layout: LayoutPack): Shape = when (layout.look.card) {
        CardStyle.FLAT -> RectangleShape

        CardStyle.CAP -> RoundedCornerShape(
            topStart = 24.dp,
            topEnd = 10.dp,
            bottomStart = 24.dp,
            bottomEnd = 10.dp,
        )

        CardStyle.CHAMFER -> CutCornerShape(8.dp)

        CardStyle.BOX, CardStyle.CRT -> if (layout.cornerSmall == 0.dp) RectangleShape else RoundedCornerShape(layout.cornerMedium)

        CardStyle.RULE, CardStyle.QUIET ->
            if (layout.cornerMedium == 0.dp) RectangleShape else RoundedCornerShape(layout.cornerMedium)

        CardStyle.BEVEL -> if (isSharpBevel(layout)) RectangleShape else RoundedCornerShape(layout.cornerLarge)

        CardStyle.SOFT, CardStyle.GLOSS, CardStyle.FROSTED -> RoundedCornerShape(layout.cornerLarge)

        CardStyle.TONAL -> RoundedCornerShape(layout.cornerLarge)
    }

    /** Resolves pack-matched top sheet corner geometry for bottom sheets across all 21 packs. */
    fun sheetTopShapeFor(layout: LayoutPack): Shape = when (layout.look.card) {
        CardStyle.FLAT -> RectangleShape

        CardStyle.CAP -> RoundedCornerShape(
            topStart = 24.dp,
            topEnd = 10.dp,
            bottomStart = 0.dp,
            bottomEnd = 0.dp,
        )

        CardStyle.CHAMFER -> CutCornerShape(
            topStart = 8.dp,
            topEnd = 8.dp,
            bottomStart = 0.dp,
            bottomEnd = 0.dp,
        )

        CardStyle.BOX, CardStyle.CRT -> if (layout.cornerSmall == 0.dp) {
            RectangleShape
        } else {
            RoundedCornerShape(
                topStart = layout.cornerMedium,
                topEnd = layout.cornerMedium,
                bottomStart = 0.dp,
                bottomEnd = 0.dp,
            )
        }

        CardStyle.RULE, CardStyle.QUIET -> if (layout.cornerMedium == 0.dp) {
            RectangleShape
        } else {
            RoundedCornerShape(
                topStart = layout.cornerMedium,
                topEnd = layout.cornerMedium,
                bottomStart = 0.dp,
                bottomEnd = 0.dp,
            )
        }

        CardStyle.BEVEL -> if (isSharpBevel(layout)) {
            RectangleShape
        } else {
            RoundedCornerShape(
                topStart = layout.cornerLarge,
                topEnd = layout.cornerLarge,
                bottomStart = 0.dp,
                bottomEnd = 0.dp,
            )
        }

        CardStyle.SOFT, CardStyle.GLOSS, CardStyle.FROSTED, CardStyle.TONAL -> if (layout.isSharpCorners) {
            RectangleShape
        } else {
            RoundedCornerShape(
                topStart = layout.cornerLarge,
                topEnd = layout.cornerLarge,
                bottomStart = 0.dp,
                bottomEnd = 0.dp,
            )
        }
    }

    /**
     * Trailing-edge rail geometry (`topEnd`/`bottomEnd` at [LayoutPack.cornerLarge], leading
     * edge flat) for start rails in canonical shells.
     */
    fun railTrailingEdgeShapeFor(layout: LayoutPack): Shape = RoundedCornerShape(
        topEnd = layout.cornerLarge,
        bottomEnd = layout.cornerLarge,
    )

    /**
     * Bottom-edge top-bar geometry at [LayoutPack.cornerLarge]; when [useStartRail] the bar
     * abuts the rail so only `bottomEnd` is rounded, otherwise both bottom corners are.
     */
    fun topBarBottomShapeFor(layout: LayoutPack, useStartRail: Boolean): Shape = if (useStartRail) {
        RoundedCornerShape(bottomEnd = layout.cornerLarge)
    } else {
        RoundedCornerShape(
            bottomStart = layout.cornerLarge,
            bottomEnd = layout.cornerLarge,
        )
    }

    /**
     * Desktop taskbar focus-indicator geometry: [CardStyle.CHAMFER] cut corners, sharp
     * BOX/FLAT/RULE/BEVEL rectangles, sharp QUIET micro-radius (2.dp), otherwise circular.
     */
    fun desktopTaskbarFocusIndicatorShapeFor(look: ResolvedLook): Shape = when {
        look.look.card == CardStyle.CHAMFER -> CutCornerShape(2.dp)

        isSharpBevel(look) ||
            (
                look.cornerProfile == CornerProfile.SHARP &&
                    (look.look.card == CardStyle.BOX || look.look.card == CardStyle.FLAT || look.look.card == CardStyle.RULE)
                ) -> RectangleShape

        look.cornerProfile == CornerProfile.SHARP && look.look.card == CardStyle.QUIET -> RoundedCornerShape(2.dp)

        else -> CircleShape
    }

    /** Resolves leading-edge sheet corner geometry (`topStart`/`bottomStart` shaped, trailing flat) for trailing side sheets. */
    fun sheetLeadingEdgeShapeFor(layout: LayoutPack): Shape = when (layout.look.card) {
        CardStyle.FLAT -> RectangleShape

        CardStyle.CAP -> RoundedCornerShape(
            topStart = 24.dp,
            topEnd = 0.dp,
            bottomEnd = 0.dp,
            bottomStart = 10.dp,
        )

        CardStyle.CHAMFER -> CutCornerShape(
            topStart = 8.dp,
            topEnd = 0.dp,
            bottomEnd = 0.dp,
            bottomStart = 8.dp,
        )

        CardStyle.BOX, CardStyle.CRT -> if (layout.cornerSmall == 0.dp) {
            RectangleShape
        } else {
            RoundedCornerShape(
                topStart = layout.cornerMedium,
                topEnd = 0.dp,
                bottomEnd = 0.dp,
                bottomStart = layout.cornerMedium,
            )
        }

        CardStyle.RULE, CardStyle.QUIET -> if (layout.cornerMedium == 0.dp) {
            RectangleShape
        } else {
            RoundedCornerShape(
                topStart = layout.cornerMedium,
                topEnd = 0.dp,
                bottomEnd = 0.dp,
                bottomStart = layout.cornerMedium,
            )
        }

        CardStyle.BEVEL -> if (isSharpBevel(layout)) {
            RectangleShape
        } else {
            RoundedCornerShape(
                topStart = layout.cornerLarge,
                topEnd = 0.dp,
                bottomEnd = 0.dp,
                bottomStart = layout.cornerLarge,
            )
        }

        CardStyle.SOFT, CardStyle.GLOSS, CardStyle.FROSTED, CardStyle.TONAL -> if (layout.isSharpCorners) {
            RectangleShape
        } else {
            RoundedCornerShape(
                topStart = layout.cornerLarge,
                topEnd = 0.dp,
                bottomEnd = 0.dp,
                bottomStart = layout.cornerLarge,
            )
        }
    }

    /** Canonical chamfered drag handle shape for `CardStyle.CHAMFER` bottom sheets. */
    val sheetChamferDragHandleShape: Shape = CutCornerShape(2.dp)

    /** Resolves input field shape modeled on `look.js` and the Stitch LCARS mockup. */
    fun inputShapeFor(layout: LayoutPack): Shape = when (layout.look.card) {
        CardStyle.FLAT -> RectangleShape

        CardStyle.CAP -> RoundedCornerShape(
            topStart = 6.dp,
            bottomStart = 6.dp,
            topEnd = 999.dp,
            bottomEnd = 999.dp,
        )

        CardStyle.CHAMFER -> CutCornerShape(layout.cornerSmall.coerceAtLeast(4.dp))

        CardStyle.BOX, CardStyle.CRT -> if (layout.cornerSmall == 0.dp) RectangleShape else RoundedCornerShape(layout.cornerSmall)

        CardStyle.RULE, CardStyle.QUIET ->
            if (layout.cornerSmall == 0.dp) RectangleShape else RoundedCornerShape(layout.cornerSmall)

        CardStyle.BEVEL -> if (isSharpBevel(layout)) RectangleShape else RoundedCornerShape(layout.cornerSmall.coerceAtLeast(10.dp))

        CardStyle.SOFT, CardStyle.GLOSS, CardStyle.FROSTED, CardStyle.TONAL ->
            RoundedCornerShape(layout.cornerSmall.coerceAtLeast(10.dp))
    }

    /** Resolves semantic linear/stacked progress track shape purely from a [LayoutPack] and its [LayoutLook]. */
    fun trackShapeFor(layout: LayoutPack): Shape = when (layout.look.card) {
        CardStyle.FLAT -> RectangleShape

        CardStyle.CAP, CardStyle.TONAL -> PILL_CORNER_SHAPE

        CardStyle.CHAMFER -> CutCornerShape(layout.cornerSmall.coerceAtLeast(4.dp))

        CardStyle.BOX, CardStyle.CRT -> if (layout.cornerSmall == 0.dp) RectangleShape else RoundedCornerShape(layout.cornerSmall)

        CardStyle.RULE, CardStyle.QUIET ->
            if (layout.cornerSmall == 0.dp) RectangleShape else RoundedCornerShape(layout.cornerSmall)

        CardStyle.BEVEL -> when {
            isSharpBevel(layout) -> RectangleShape
            layout.cornerSmall >= 10.dp -> RoundedCornerShape(999.dp)
            else -> RoundedCornerShape(layout.cornerSmall.coerceAtLeast(6.dp))
        }

        CardStyle.SOFT, CardStyle.GLOSS, CardStyle.FROSTED -> if (layout.cornerSmall >= 10.dp) {
            RoundedCornerShape(999.dp)
        } else {
            RoundedCornerShape(layout.cornerSmall.coerceAtLeast(6.dp))
        }
    }

    /**
     * Resolves header foreground and opaque reference background from [LayoutLook.head] and [LayoutLook.card].
     */
    fun headerColorsFor(
        layout: LayoutPack,
        accentColor: Color,
        colorScheme: ColorScheme,
        extra: LinkpointColors? = null,
        highContrast: Boolean = false,
    ): Pair<Color, Color> {
        val look = layout.look
        val chromeProfile = chromeProfileFor(layout)
        val textFloor = ColorContrast.textFloor(highContrast)
        return when {
            (look.head == HeadStyle.SWEEP && look.card != CardStyle.CHAMFER) ||
                look.head == HeadStyle.TITLEBAR -> {
                val bg = accentColor.copy(alpha = 1f)
                val preferred = when {
                    bg == colorScheme.primary -> colorScheme.onPrimary
                    bg == colorScheme.secondary -> colorScheme.onSecondary
                    bg == colorScheme.tertiary -> colorScheme.onTertiary
                    bg == colorScheme.error -> colorScheme.onError
                    extra != null && bg == extra.ok -> extra.onOk
                    extra != null && bg == extra.warn -> extra.onWarn
                    extra != null && bg == extra.info -> extra.onInfo
                    extra != null && bg == extra.badge -> extra.onBadge
                    else -> colorScheme.onPrimary
                }
                val fg = ColorContrast.bestOnColor(bg, preferred, colorScheme.onSurface, textFloor)
                fg to bg
            }

            look.card == CardStyle.CHAMFER -> {
                val bg = if (highContrast) {
                    colorScheme.surfaceContainerLow
                } else {
                    ColorContrast.blend(colorScheme.surfaceContainerLow, accentColor, 0.14f)
                }
                val fg = ColorContrast.ensureMinContrast(accentColor, bg, textFloor)
                fg to bg
            }

            chromeProfile == ChromeProfile.TERMINAL_CRT -> {
                val baseBg = if (layout.cornerSmall == 0.dp) colorScheme.surfaceContainerHighest else colorScheme.background
                val bg = ColorContrast.blend(baseBg, accentColor, 0.14f)
                val fg = ColorContrast.ensureMinContrast(accentColor, bg, textFloor)
                fg to bg
            }

            chromeProfile == ChromeProfile.BRUTALIST -> {
                val bg = colorScheme.surfaceContainer
                val fg = ColorContrast.ensureMinContrast(colorScheme.onSurface, bg, textFloor)
                fg to bg
            }

            look.head == HeadStyle.PIVOT -> {
                val bg = if (look.card == CardStyle.FLAT) colorScheme.surface else colorScheme.surfaceContainerLow
                val fg = ColorContrast.ensureMinContrast(colorScheme.onSurface, bg, textFloor)
                fg to bg
            }

            look.head == HeadStyle.RULE -> {
                val bg = colorScheme.surfaceContainer
                val fg = ColorContrast.ensureMinContrast(accentColor, bg, textFloor)
                fg to bg
            }

            look.card in setOf(
                CardStyle.SOFT,
                CardStyle.BEVEL,
                CardStyle.GLOSS,
                CardStyle.FROSTED,
                CardStyle.TONAL,
            ) -> {
                val bg = ColorContrast.blend(colorScheme.surfaceContainerHigh, accentColor, 0.08f)
                val fg = ColorContrast.ensureMinContrast(colorScheme.onSurface, bg, textFloor)
                fg to bg
            }

            else -> {
                val bg = colorScheme.surfaceContainer
                val fg = ColorContrast.ensureMinContrast(colorScheme.onSurface, bg, textFloor)
                fg to bg
            }
        }
    }

    /** Resolves semantic switch/control track shape for a [LayoutPack]. */
    fun controlTrackShapeFor(layout: LayoutPack): Shape = when (layout.navChrome) {
        NavChrome.SWISS_GRID,
        NavChrome.BRUTALIST,
        NavChrome.TOP_PIVOT,
        NavChrome.WINAMP_CLASSIC,
        NavChrome.WIN95_CLASSIC,
        NavChrome.LEFT_RAIL,
        -> RectangleShape

        NavChrome.CYBERPUNK,
        NavChrome.STARGATE_COMMAND,
        -> CutCornerShape(4.dp)

        NavChrome.BOTTOM_TERMINAL -> RoundedCornerShape(layout.cornerSmall)

        NavChrome.PIP_BOY,
        NavChrome.BOTTOM_EDITORIAL,
        -> RoundedCornerShape(2.dp)

        NavChrome.COMPACT_DOCK -> RoundedCornerShape(6.dp)

        NavChrome.SKEUOMORPH,
        NavChrome.LCARS_SPLIT_FRAME,
        NavChrome.FRUTIGER_AERO,
        NavChrome.MAC_AQUA,
        NavChrome.LIQUID_GLASS,
        NavChrome.PSP_XMB,
        NavChrome.BOTTOM_DOCK,
        NavChrome.ORBITAL_HUD,
        NavChrome.M3_EXPRESSIVE,
        -> PILL_CORNER_SHAPE
    }

    /** Resolves semantic switch/slider thumb shape for a [LayoutPack]. */
    fun controlThumbShapeFor(layout: LayoutPack): Shape = when (layout.navChrome) {
        NavChrome.SWISS_GRID,
        NavChrome.BRUTALIST,
        NavChrome.TOP_PIVOT,
        NavChrome.WINAMP_CLASSIC,
        NavChrome.WIN95_CLASSIC,
        NavChrome.LEFT_RAIL,
        -> RectangleShape

        NavChrome.CYBERPUNK,
        NavChrome.STARGATE_COMMAND,
        -> CutCornerShape(3.dp)

        NavChrome.BOTTOM_TERMINAL -> RoundedCornerShape(2.dp)

        NavChrome.PIP_BOY,
        NavChrome.BOTTOM_EDITORIAL,
        -> RoundedCornerShape(1.dp)

        NavChrome.SKEUOMORPH,
        NavChrome.LCARS_SPLIT_FRAME,
        NavChrome.FRUTIGER_AERO,
        NavChrome.MAC_AQUA,
        NavChrome.LIQUID_GLASS,
        NavChrome.PSP_XMB,
        NavChrome.BOTTOM_DOCK,
        NavChrome.ORBITAL_HUD,
        NavChrome.COMPACT_DOCK,
        NavChrome.M3_EXPRESSIVE,
        -> CircleShape
    }

    /** Resolves semantic checkbox shape for a [LayoutPack]. */
    fun checkboxShapeFor(layout: LayoutPack): Shape = when (layout.navChrome) {
        NavChrome.SWISS_GRID,
        NavChrome.BRUTALIST,
        NavChrome.TOP_PIVOT,
        NavChrome.WINAMP_CLASSIC,
        NavChrome.WIN95_CLASSIC,
        NavChrome.LEFT_RAIL,
        -> RectangleShape

        NavChrome.CYBERPUNK,
        NavChrome.STARGATE_COMMAND,
        -> CutCornerShape(4.dp)

        NavChrome.BOTTOM_TERMINAL -> RoundedCornerShape(layout.cornerSmall)

        NavChrome.PIP_BOY,
        NavChrome.BOTTOM_EDITORIAL,
        -> RoundedCornerShape(2.dp)

        NavChrome.LCARS_SPLIT_FRAME -> PILL_CORNER_SHAPE

        NavChrome.COMPACT_DOCK -> RoundedCornerShape(4.dp)

        NavChrome.SKEUOMORPH,
        NavChrome.M3_EXPRESSIVE,
        NavChrome.FRUTIGER_AERO,
        NavChrome.MAC_AQUA,
        NavChrome.LIQUID_GLASS,
        -> RoundedCornerShape(6.dp)

        NavChrome.PSP_XMB,
        NavChrome.BOTTOM_DOCK,
        NavChrome.ORBITAL_HUD,
        -> RoundedCornerShape(5.dp)
    }

    /** Resolves semantic radio indicator shape for a [LayoutPack]. */
    fun radioShapeFor(layout: LayoutPack): Shape = when (layout.navChrome) {
        NavChrome.SWISS_GRID,
        NavChrome.BRUTALIST,
        NavChrome.TOP_PIVOT,
        NavChrome.WINAMP_CLASSIC,
        NavChrome.LEFT_RAIL,
        -> RectangleShape

        NavChrome.CYBERPUNK,
        NavChrome.STARGATE_COMMAND,
        -> CutCornerShape(5.dp)

        NavChrome.LCARS_SPLIT_FRAME -> PILL_CORNER_SHAPE

        NavChrome.PIP_BOY,
        NavChrome.BOTTOM_EDITORIAL,
        -> RoundedCornerShape(2.dp)

        NavChrome.BOTTOM_TERMINAL -> RoundedCornerShape(layout.cornerSmall)

        NavChrome.SKEUOMORPH,
        NavChrome.WIN95_CLASSIC,
        NavChrome.FRUTIGER_AERO,
        NavChrome.MAC_AQUA,
        NavChrome.LIQUID_GLASS,
        NavChrome.PSP_XMB,
        NavChrome.BOTTOM_DOCK,
        NavChrome.ORBITAL_HUD,
        NavChrome.COMPACT_DOCK,
        NavChrome.M3_EXPRESSIVE,
        -> CircleShape
    }

    /** Resolves semantic slider track style for a [LayoutPack]. */
    fun sliderTrackStyleFor(layout: LayoutPack): SliderTrackStyle = when (layout.navChrome) {
        NavChrome.PIP_BOY -> SliderTrackStyle.SEGMENTED_BLOCKS

        NavChrome.BOTTOM_TERMINAL -> SliderTrackStyle.SEGMENTED_BLOCKS

        NavChrome.LCARS_SPLIT_FRAME -> SliderTrackStyle.SEGMENTED_PILLS

        NavChrome.SWISS_GRID,
        NavChrome.LEFT_RAIL,
        NavChrome.BOTTOM_EDITORIAL,
        -> SliderTrackStyle.HAIRLINE

        NavChrome.BRUTALIST,
        NavChrome.TOP_PIVOT,
        NavChrome.WINAMP_CLASSIC,
        NavChrome.WIN95_CLASSIC,
        -> SliderTrackStyle.SHARP

        NavChrome.SKEUOMORPH -> SliderTrackStyle.TACTILE_GROOVE

        NavChrome.CYBERPUNK,
        NavChrome.STARGATE_COMMAND,
        -> SliderTrackStyle.CHAMFERED

        NavChrome.BOTTOM_DOCK,
        NavChrome.ORBITAL_HUD,
        NavChrome.COMPACT_DOCK,
        NavChrome.FRUTIGER_AERO,
        NavChrome.MAC_AQUA,
        NavChrome.LIQUID_GLASS,
        NavChrome.PSP_XMB,
        NavChrome.M3_EXPRESSIVE,
        -> SliderTrackStyle.ROUNDED
    }

    /** Resolves semantic avatar clip shape for a [LayoutPack]. */
    fun avatarClipShapeFor(layout: LayoutPack): Shape = when (layout.navChrome) {
        NavChrome.SWISS_GRID,
        NavChrome.BRUTALIST,
        NavChrome.PIP_BOY,
        NavChrome.TOP_PIVOT,
        NavChrome.LEFT_RAIL,
        NavChrome.WIN95_CLASSIC,
        -> RectangleShape

        NavChrome.CYBERPUNK,
        NavChrome.STARGATE_COMMAND,
        -> CutCornerShape(6.dp)

        NavChrome.SKEUOMORPH -> RoundedCornerShape(10.dp)

        NavChrome.BOTTOM_DOCK,
        NavChrome.BOTTOM_TERMINAL,
        NavChrome.LCARS_SPLIT_FRAME,
        NavChrome.BOTTOM_EDITORIAL,
        NavChrome.ORBITAL_HUD,
        NavChrome.COMPACT_DOCK,
        NavChrome.LIQUID_GLASS,
        NavChrome.M3_EXPRESSIVE,
        NavChrome.WINAMP_CLASSIC,
        NavChrome.FRUTIGER_AERO,
        NavChrome.PSP_XMB,
        NavChrome.MAC_AQUA,
        -> CircleShape
    }

    /**
     * Exhaustively resolves the [SkinControlProfile] for every [NavChrome] layout pack.
     * Uses an exhaustive `when (layout.navChrome)` with no `else` branch so adding a new
     * layout pack fails compilation until its native control treatments are explicitly configured.
     */
    fun controlProfileFor(layout: LayoutPack): SkinControlProfile {
        val trackStyle = sliderTrackStyleFor(layout)
        return when (layout.navChrome) {
            NavChrome.PIP_BOY -> SkinControlProfile(
                switchStyle = SwitchControlStyle.TERMINAL_BRACKET,
                checkboxStyle = CheckboxControlStyle.TERMINAL_BOX,
                radioStyle = RadioControlStyle.TERMINAL_RING,
                sliderThumbStyle = SliderThumbStyle.TERMINAL_BLOCK,
                sliderTrackStyle = trackStyle,
            )

            NavChrome.BOTTOM_TERMINAL -> SkinControlProfile(
                switchStyle = SwitchControlStyle.TERMINAL_BRACKET,
                checkboxStyle = CheckboxControlStyle.TERMINAL_BOX,
                radioStyle = RadioControlStyle.TERMINAL_RING,
                sliderThumbStyle = SliderThumbStyle.TERMINAL_BLOCK,
                sliderTrackStyle = trackStyle,
            )

            NavChrome.TOP_PIVOT -> SkinControlProfile(
                switchStyle = SwitchControlStyle.METRO_BLOCK,
                checkboxStyle = CheckboxControlStyle.METRO_SQUARE,
                radioStyle = RadioControlStyle.METRO_RING,
                sliderThumbStyle = SliderThumbStyle.METRO_BAR,
                sliderTrackStyle = trackStyle,
            )

            NavChrome.LCARS_SPLIT_FRAME -> SkinControlProfile(
                switchStyle = SwitchControlStyle.LCARS_PILL,
                checkboxStyle = CheckboxControlStyle.LCARS_PILL,
                radioStyle = RadioControlStyle.LCARS_PILL,
                sliderThumbStyle = SliderThumbStyle.LCARS_PILL,
                sliderTrackStyle = trackStyle,
            )

            NavChrome.STARGATE_COMMAND -> SkinControlProfile(
                switchStyle = SwitchControlStyle.STARGATE_CHAMFER,
                checkboxStyle = CheckboxControlStyle.STARGATE_CHAMFER,
                radioStyle = RadioControlStyle.STARGATE_CHAMFER,
                sliderThumbStyle = SliderThumbStyle.STARGATE_CHAMFER,
                sliderTrackStyle = trackStyle,
            )

            NavChrome.WINAMP_CLASSIC -> SkinControlProfile(
                switchStyle = SwitchControlStyle.WINAMP_LED,
                checkboxStyle = CheckboxControlStyle.WINAMP_LED,
                radioStyle = RadioControlStyle.WINAMP_LED,
                sliderThumbStyle = SliderThumbStyle.WINAMP_FADER,
                sliderTrackStyle = trackStyle,
            )

            NavChrome.WIN95_CLASSIC -> SkinControlProfile(
                switchStyle = SwitchControlStyle.WIN95_BEVEL,
                checkboxStyle = CheckboxControlStyle.WIN95_INSET,
                radioStyle = RadioControlStyle.WIN95_INSET,
                sliderThumbStyle = SliderThumbStyle.WIN95_BEVEL,
                sliderTrackStyle = trackStyle,
            )

            NavChrome.FRUTIGER_AERO -> SkinControlProfile(
                switchStyle = SwitchControlStyle.AERO_GLOSS,
                checkboxStyle = CheckboxControlStyle.AERO_GLOSS,
                radioStyle = RadioControlStyle.AERO_GLOSS,
                sliderThumbStyle = SliderThumbStyle.AQUA_ORB,
                sliderTrackStyle = trackStyle,
            )

            NavChrome.MAC_AQUA -> SkinControlProfile(
                switchStyle = SwitchControlStyle.AQUA_GEL,
                checkboxStyle = CheckboxControlStyle.AQUA_GEL,
                radioStyle = RadioControlStyle.AQUA_GEL,
                sliderThumbStyle = SliderThumbStyle.AQUA_ORB,
                sliderTrackStyle = trackStyle,
            )

            NavChrome.LIQUID_GLASS -> SkinControlProfile(
                switchStyle = SwitchControlStyle.FROSTED_GLASS,
                checkboxStyle = CheckboxControlStyle.FROSTED_GLASS,
                radioStyle = RadioControlStyle.FROSTED_GLASS,
                sliderThumbStyle = SliderThumbStyle.FROSTED_GLASS,
                sliderTrackStyle = trackStyle,
            )

            NavChrome.PSP_XMB -> SkinControlProfile(
                switchStyle = SwitchControlStyle.XMB_LINE,
                checkboxStyle = CheckboxControlStyle.XMB_GLOW,
                radioStyle = RadioControlStyle.XMB_RING,
                sliderThumbStyle = SliderThumbStyle.XMB_ORB,
                sliderTrackStyle = trackStyle,
            )

            NavChrome.SWISS_GRID -> SkinControlProfile(
                switchStyle = SwitchControlStyle.SWISS_HAIRLINE,
                checkboxStyle = CheckboxControlStyle.SWISS_HAIRLINE,
                radioStyle = RadioControlStyle.SWISS_SQUARE,
                sliderThumbStyle = SliderThumbStyle.SWISS_BAR,
                sliderTrackStyle = trackStyle,
            )

            NavChrome.BRUTALIST -> SkinControlProfile(
                switchStyle = SwitchControlStyle.BRUTALIST_BLOCK,
                checkboxStyle = CheckboxControlStyle.BRUTALIST_BLOCK,
                radioStyle = RadioControlStyle.BRUTALIST_SQUARE,
                sliderThumbStyle = SliderThumbStyle.BRUTALIST_BLOCK,
                sliderTrackStyle = trackStyle,
            )

            NavChrome.SKEUOMORPH -> SkinControlProfile(
                switchStyle = SwitchControlStyle.SKEUOMORPH_GROOVE,
                checkboxStyle = CheckboxControlStyle.SKEUOMORPH_WELL,
                radioStyle = RadioControlStyle.SKEUOMORPH_WELL,
                sliderThumbStyle = SliderThumbStyle.SKEUOMORPH_KNOB,
                sliderTrackStyle = trackStyle,
            )

            NavChrome.CYBERPUNK -> SkinControlProfile(
                switchStyle = SwitchControlStyle.CYBERPUNK_HUD,
                checkboxStyle = CheckboxControlStyle.CYBERPUNK_HUD,
                radioStyle = RadioControlStyle.CYBERPUNK_HUD,
                sliderThumbStyle = SliderThumbStyle.CYBERPUNK_HUD,
                sliderTrackStyle = trackStyle,
            )

            NavChrome.LEFT_RAIL -> SkinControlProfile(
                switchStyle = SwitchControlStyle.ART_DECO_DIAMOND,
                checkboxStyle = CheckboxControlStyle.ART_DECO_DIAMOND,
                radioStyle = RadioControlStyle.ART_DECO_DIAMOND,
                sliderThumbStyle = SliderThumbStyle.ART_DECO_DIAMOND,
                sliderTrackStyle = trackStyle,
            )

            NavChrome.BOTTOM_EDITORIAL -> SkinControlProfile(
                switchStyle = SwitchControlStyle.EDITORIAL_RULE,
                checkboxStyle = CheckboxControlStyle.EDITORIAL_RULE,
                radioStyle = RadioControlStyle.EDITORIAL_SQUARE,
                sliderThumbStyle = SliderThumbStyle.EDITORIAL_MARKER,
                sliderTrackStyle = trackStyle,
            )

            NavChrome.ORBITAL_HUD -> SkinControlProfile(
                switchStyle = SwitchControlStyle.ORBITAL_BEACON,
                checkboxStyle = CheckboxControlStyle.ORBITAL_BEACON,
                radioStyle = RadioControlStyle.ORBITAL_BEACON,
                sliderThumbStyle = SliderThumbStyle.ORBITAL_BEACON,
                sliderTrackStyle = trackStyle,
            )

            NavChrome.COMPACT_DOCK -> SkinControlProfile(
                switchStyle = SwitchControlStyle.COMPACT_CAPSULE,
                checkboxStyle = CheckboxControlStyle.COMPACT_ROUNDED,
                radioStyle = RadioControlStyle.COMPACT_RING,
                sliderThumbStyle = SliderThumbStyle.COMPACT_DOT,
                sliderTrackStyle = trackStyle,
            )

            NavChrome.M3_EXPRESSIVE -> SkinControlProfile(
                switchStyle = SwitchControlStyle.M3_EXPRESSIVE_PILL,
                checkboxStyle = CheckboxControlStyle.M3_EXPRESSIVE_BOX,
                radioStyle = RadioControlStyle.M3_EXPRESSIVE_RING,
                sliderThumbStyle = SliderThumbStyle.M3_EXPRESSIVE_BAR,
                sliderTrackStyle = trackStyle,
            )

            NavChrome.BOTTOM_DOCK -> SkinControlProfile(
                switchStyle = SwitchControlStyle.DOCK_PILL,
                checkboxStyle = CheckboxControlStyle.DOCK_ROUNDED,
                radioStyle = RadioControlStyle.DOCK_RING,
                sliderThumbStyle = SliderThumbStyle.DOCK_ORB,
                sliderTrackStyle = trackStyle,
            )
        }
    }

    /** Resolves semantic login header style for a [LayoutPack]. */
    fun loginHeaderStyleFor(layout: LayoutPack): LoginHeaderStyle = when (layout.navChrome) {
        NavChrome.LCARS_SPLIT_FRAME -> LoginHeaderStyle.LCARS_ELBOW
        NavChrome.BOTTOM_EDITORIAL -> LoginHeaderStyle.EDITORIAL_RULES
        NavChrome.BOTTOM_TERMINAL -> LoginHeaderStyle.TERMINAL_BANNER
        NavChrome.ORBITAL_HUD -> LoginHeaderStyle.ORBITAL_BEACON
        NavChrome.PIP_BOY -> LoginHeaderStyle.PIP_BOY_CONSOLE
        NavChrome.STARGATE_COMMAND -> LoginHeaderStyle.STARGATE_CHEVRONS
        NavChrome.LIQUID_GLASS -> LoginHeaderStyle.LIQUID_GLASS_PILL
        NavChrome.M3_EXPRESSIVE -> LoginHeaderStyle.M3_EXPRESSIVE_PILL
        NavChrome.WINAMP_CLASSIC -> LoginHeaderStyle.WINAMP_DECK
        NavChrome.WIN95_CLASSIC -> LoginHeaderStyle.WIN95_TITLEBAR
        NavChrome.FRUTIGER_AERO -> LoginHeaderStyle.FRUTIGER_AERO_GLOSS
        NavChrome.PSP_XMB -> LoginHeaderStyle.PSP_XMB_DOT
        NavChrome.MAC_AQUA -> LoginHeaderStyle.MAC_AQUA_TITLEBAR
        NavChrome.SWISS_GRID -> LoginHeaderStyle.SWISS_GRID_RULE
        NavChrome.BRUTALIST -> LoginHeaderStyle.BRUTALIST_BLOCK
        NavChrome.SKEUOMORPH -> LoginHeaderStyle.SKEUOMORPH_BEZEL
        NavChrome.CYBERPUNK -> LoginHeaderStyle.CYBERPUNK_HUD
        NavChrome.BOTTOM_DOCK -> LoginHeaderStyle.DOCK_PILL
        NavChrome.COMPACT_DOCK -> LoginHeaderStyle.COMPACT_STRIP
        NavChrome.LEFT_RAIL -> LoginHeaderStyle.ART_DECO_RULE
        NavChrome.TOP_PIVOT -> LoginHeaderStyle.METRO_PIVOT
    }

    /** Resolves semantic profile & Appearance Studio preview card chrome for a [LayoutPack]. */
    fun previewCardChromeFor(layout: LayoutPack): PreviewCardChrome = when (layout.navChrome) {
        NavChrome.LIQUID_GLASS,
        NavChrome.BOTTOM_DOCK,
        NavChrome.ORBITAL_HUD,
        -> PreviewCardChrome.LIQUID_GLASS

        NavChrome.WINAMP_CLASSIC, NavChrome.WIN95_CLASSIC -> PreviewCardChrome.BEVEL_3D

        NavChrome.FRUTIGER_AERO -> PreviewCardChrome.FRUTIGER_AERO_GLOSS

        NavChrome.SWISS_GRID,
        NavChrome.BOTTOM_EDITORIAL,
        NavChrome.BOTTOM_TERMINAL,
        -> PreviewCardChrome.SWISS_HAIRLINE

        NavChrome.LEFT_RAIL -> PreviewCardChrome.ART_DECO_STEPPED

        NavChrome.BRUTALIST -> PreviewCardChrome.BRUTALIST_FRAME

        NavChrome.SKEUOMORPH -> PreviewCardChrome.SKEUOMORPH_TACTILE

        NavChrome.CYBERPUNK -> PreviewCardChrome.CYBERPUNK_CHAMFER

        NavChrome.STARGATE_COMMAND -> PreviewCardChrome.STARGATE_COMMAND

        NavChrome.LCARS_SPLIT_FRAME -> PreviewCardChrome.LCARS_CAP

        NavChrome.MAC_AQUA -> PreviewCardChrome.MAC_AQUA_PINSTRIPE

        NavChrome.PIP_BOY -> PreviewCardChrome.CRT_TERMINAL

        NavChrome.TOP_PIVOT -> PreviewCardChrome.METRO_FLAT

        NavChrome.PSP_XMB -> PreviewCardChrome.PSP_XMB_FROSTED

        NavChrome.COMPACT_DOCK,
        NavChrome.M3_EXPRESSIVE,
        -> PreviewCardChrome.STANDARD
    }

    /**
     * Exhaustively resolves the [PresetGroupHeaderIndicator] for every [NavChrome] layout pack.
     * Uses an exhaustive `when (layout.navChrome)` with no `else` branch so adding a new
     * layout pack fails compilation until its preset group header indicator is explicitly configured.
     */
    fun presetGroupHeaderIndicatorFor(layout: LayoutPack): PresetGroupHeaderIndicator = presetGroupHeaderIndicatorFor(layout.navChrome)

    /** Exhaustively resolves the [PresetGroupHeaderIndicator] for a [NavChrome] pack. */
    fun presetGroupHeaderIndicatorFor(navChrome: NavChrome): PresetGroupHeaderIndicator = when (navChrome) {
        NavChrome.LCARS_SPLIT_FRAME -> PresetGroupHeaderIndicator.LCARS_PILL_CAP

        NavChrome.BOTTOM_TERMINAL -> PresetGroupHeaderIndicator.TERMINAL_COLONS

        NavChrome.PIP_BOY -> PresetGroupHeaderIndicator.PIP_BOY_BRACKETS

        NavChrome.STARGATE_COMMAND -> PresetGroupHeaderIndicator.STARGATE_CHEVRON

        NavChrome.LEFT_RAIL,
        NavChrome.BOTTOM_EDITORIAL,
        NavChrome.SWISS_GRID,
        -> PresetGroupHeaderIndicator.VERTICAL_RULE

        NavChrome.TOP_PIVOT -> PresetGroupHeaderIndicator.METRO_BAR

        NavChrome.MAC_AQUA -> PresetGroupHeaderIndicator.MAC_AQUA_GEL

        NavChrome.FRUTIGER_AERO -> PresetGroupHeaderIndicator.FRUTIGER_AERO_GLOSS

        NavChrome.CYBERPUNK -> PresetGroupHeaderIndicator.CYBERPUNK_SLASH

        NavChrome.M3_EXPRESSIVE -> PresetGroupHeaderIndicator.M3_EXPRESSIVE_PILL

        NavChrome.WINAMP_CLASSIC -> PresetGroupHeaderIndicator.WINAMP_LED_BAR

        NavChrome.WIN95_CLASSIC -> PresetGroupHeaderIndicator.WIN95_BEVEL_SQUARE

        NavChrome.ORBITAL_HUD,
        NavChrome.PSP_XMB,
        -> PresetGroupHeaderIndicator.ORBITAL_BEACON

        NavChrome.BRUTALIST -> PresetGroupHeaderIndicator.BRUTALIST_BLOCK

        NavChrome.SKEUOMORPH -> PresetGroupHeaderIndicator.TACTILE_DOT

        NavChrome.BOTTOM_DOCK,
        NavChrome.COMPACT_DOCK,
        NavChrome.LIQUID_GLASS,
        -> PresetGroupHeaderIndicator.SOFT_BADGE_DOT
    }

    /**
     * Exhaustively resolves [ToolPanelChromeTokens] for every [NavChrome] layout pack.
     * Uses an exhaustive `when (navChrome)` with no `else` branch so adding a new layout pack
     * fails compilation until its tool panel chrome tokens are explicitly configured.
     */
    fun toolPanelChromeFor(layout: LayoutPack): ToolPanelChromeTokens = toolPanelChromeFor(layout.navChrome)

    /** Exhaustively resolves [ToolPanelChromeTokens] for a [NavChrome] pack. */
    fun toolPanelChromeFor(navChrome: NavChrome): ToolPanelChromeTokens = when (navChrome) {
        NavChrome.ORBITAL_HUD -> ToolPanelChromeTokens(
            leadingBadge = ToolPanelLeadingBadge.ORBITAL_DOT,
            topStripHeight = 0.dp,
            surfaceCornerFrame = SurfaceCornerFrame.NONE,
        )

        NavChrome.STARGATE_COMMAND -> ToolPanelChromeTokens(
            leadingBadge = ToolPanelLeadingBadge.STARGATE_CHEVRON,
            topStripHeight = 0.dp,
            surfaceCornerFrame = SurfaceCornerFrame.STARGATE_TACTICAL_FRAME,
        )

        NavChrome.WINAMP_CLASSIC -> ToolPanelChromeTokens(
            leadingBadge = ToolPanelLeadingBadge.WINAMP_BAR,
            topStripHeight = 0.dp,
            surfaceCornerFrame = SurfaceCornerFrame.NONE,
        )

        NavChrome.MAC_AQUA -> ToolPanelChromeTokens(
            leadingBadge = ToolPanelLeadingBadge.MAC_AQUA_TRAFFIC_LIGHTS,
            topStripHeight = 0.dp,
            surfaceCornerFrame = SurfaceCornerFrame.NONE,
        )

        NavChrome.M3_EXPRESSIVE -> ToolPanelChromeTokens(
            leadingBadge = ToolPanelLeadingBadge.M3_PILL,
            topStripHeight = 0.dp,
            surfaceCornerFrame = SurfaceCornerFrame.NONE,
        )

        NavChrome.PSP_XMB -> ToolPanelChromeTokens(
            leadingBadge = ToolPanelLeadingBadge.PSP_DOT,
            topStripHeight = 0.dp,
            surfaceCornerFrame = SurfaceCornerFrame.NONE,
        )

        NavChrome.CYBERPUNK -> ToolPanelChromeTokens(
            leadingBadge = ToolPanelLeadingBadge.CYBERPUNK_BRACKET,
            topStripHeight = 0.dp,
            surfaceCornerFrame = SurfaceCornerFrame.CYBERPUNK_CORNER_TICKS,
        )

        NavChrome.LEFT_RAIL -> ToolPanelChromeTokens(
            leadingBadge = ToolPanelLeadingBadge.ART_DECO_DIAMOND,
            topStripHeight = 0.dp,
            surfaceCornerFrame = SurfaceCornerFrame.ART_DECO_STEPPED_FRAME,
        )

        NavChrome.TOP_PIVOT,
        NavChrome.SWISS_GRID,
        -> ToolPanelChromeTokens(
            leadingBadge = ToolPanelLeadingBadge.NONE,
            topStripHeight = 4.dp,
            surfaceCornerFrame = SurfaceCornerFrame.NONE,
        )

        NavChrome.PIP_BOY -> ToolPanelChromeTokens(
            leadingBadge = ToolPanelLeadingBadge.NONE,
            topStripHeight = 2.dp,
            surfaceCornerFrame = SurfaceCornerFrame.PIP_BOY_BRACKETS,
        )

        NavChrome.BOTTOM_DOCK,
        NavChrome.BOTTOM_TERMINAL,
        NavChrome.LCARS_SPLIT_FRAME,
        NavChrome.BOTTOM_EDITORIAL,
        NavChrome.COMPACT_DOCK,
        NavChrome.LIQUID_GLASS,
        NavChrome.WIN95_CLASSIC,
        NavChrome.FRUTIGER_AERO,
        NavChrome.BRUTALIST,
        NavChrome.SKEUOMORPH,
        -> ToolPanelChromeTokens(
            leadingBadge = ToolPanelLeadingBadge.NONE,
            topStripHeight = 0.dp,
            surfaceCornerFrame = SurfaceCornerFrame.NONE,
        )
    }

    /**
     * Exhaustively resolves [HudChipChromeTokens] for every [NavChrome] layout pack.
     * Uses an exhaustive `when (navChrome)` with no `else` branch so adding a new layout pack
     * fails compilation until its HUD chip chrome tokens are explicitly configured.
     */
    fun hudChipChromeFor(layout: LayoutPack): HudChipChromeTokens = hudChipChromeFor(layout.navChrome)

    /** Exhaustively resolves [HudChipChromeTokens] for a [NavChrome] pack. */
    fun hudChipChromeFor(navChrome: NavChrome): HudChipChromeTokens = when (navChrome) {
        NavChrome.LCARS_SPLIT_FRAME -> HudChipChromeTokens(
            inactiveColorRole = HudChipInactiveColorRole.ACCENT_ON_BACKGROUND,
            activeCueThickness = 2.dp,
            borderColorRole = HudChipBorderColorRole.ACCENT_ALWAYS,
        )

        NavChrome.BOTTOM_TERMINAL -> HudChipChromeTokens(
            inactiveColorRole = HudChipInactiveColorRole.ACCENT_ON_BACKGROUND,
            activeCueThickness = 1.dp,
            borderColorRole = HudChipBorderColorRole.ACCENT_WHEN_ACTIVE,
        )

        NavChrome.PIP_BOY -> HudChipChromeTokens(
            inactiveColorRole = HudChipInactiveColorRole.ACCENT_ON_BACKGROUND,
            activeCueThickness = 2.dp,
            borderColorRole = HudChipBorderColorRole.ACCENT_WHEN_ACTIVE,
        )

        NavChrome.STARGATE_COMMAND -> HudChipChromeTokens(
            inactiveColorRole = HudChipInactiveColorRole.ON_SURFACE_ON_CONTAINER_LOW,
            activeCueThickness = 2.dp,
            borderColorRole = HudChipBorderColorRole.ACCENT_WHEN_ACTIVE,
        )

        NavChrome.CYBERPUNK -> HudChipChromeTokens(
            inactiveColorRole = HudChipInactiveColorRole.ACCENT_ON_CONTAINER_LOW,
            activeCueThickness = 2.dp,
            borderColorRole = HudChipBorderColorRole.ACCENT_WHEN_ACTIVE,
        )

        NavChrome.TOP_PIVOT -> HudChipChromeTokens(
            inactiveColorRole = HudChipInactiveColorRole.ON_SURFACE_ON_CONTAINER_HIGH,
            activeCueThickness = 3.dp,
            borderColorRole = HudChipBorderColorRole.ACCENT_WHEN_ACTIVE,
        )

        NavChrome.BRUTALIST -> HudChipChromeTokens(
            inactiveColorRole = HudChipInactiveColorRole.ON_SURFACE_ON_CONTAINER_HIGH,
            activeCueThickness = 1.dp,
            borderColorRole = HudChipBorderColorRole.ACCENT_WHEN_ACTIVE,
        )

        NavChrome.LEFT_RAIL,
        NavChrome.BOTTOM_EDITORIAL,
        -> HudChipChromeTokens(
            inactiveColorRole = HudChipInactiveColorRole.ON_SURFACE_ON_CONTAINER_HIGH,
            activeCueThickness = 2.dp,
            borderColorRole = HudChipBorderColorRole.OUTLINE_VARIANT_ALWAYS,
        )

        NavChrome.BOTTOM_DOCK,
        NavChrome.ORBITAL_HUD,
        NavChrome.LIQUID_GLASS,
        NavChrome.PSP_XMB,
        -> HudChipChromeTokens(
            inactiveColorRole = HudChipInactiveColorRole.FROSTED_ON_SURFACE_ON_CONTAINER_HIGH,
            activeCueThickness = 2.dp,
            borderColorRole = HudChipBorderColorRole.FROSTED_ACCENT_WHEN_ACTIVE,
        )

        NavChrome.FRUTIGER_AERO -> HudChipChromeTokens(
            inactiveColorRole = HudChipInactiveColorRole.GLOSS_ON_SURFACE_ON_CONTAINER_HIGH,
            activeCueThickness = 2.dp,
            borderColorRole = HudChipBorderColorRole.GLOSS_ACCENT_WHEN_ACTIVE,
        )

        NavChrome.COMPACT_DOCK,
        NavChrome.M3_EXPRESSIVE,
        NavChrome.WINAMP_CLASSIC,
        NavChrome.WIN95_CLASSIC,
        NavChrome.MAC_AQUA,
        NavChrome.SWISS_GRID,
        NavChrome.SKEUOMORPH,
        -> HudChipChromeTokens(
            inactiveColorRole = HudChipInactiveColorRole.ON_SURFACE_ON_CONTAINER_HIGH,
            activeCueThickness = 2.dp,
            borderColorRole = HudChipBorderColorRole.ACCENT_WHEN_ACTIVE,
        )
    }

    /**
     * Exhaustively resolves [SectionTitleChromeTokens] for every [NavChrome] layout pack.
     * Uses an exhaustive `when (navChrome)` with no `else` branch so adding a new layout pack
     * fails compilation until its section title chrome tokens are explicitly configured.
     */
    fun sectionTitleChromeFor(layout: LayoutPack): SectionTitleChromeTokens = sectionTitleChromeFor(layout.navChrome)

    /** Exhaustively resolves [SectionTitleChromeTokens] for a [NavChrome] pack. */
    fun sectionTitleChromeFor(navChrome: NavChrome): SectionTitleChromeTokens = when (navChrome) {
        NavChrome.LCARS_SPLIT_FRAME -> SectionTitleChromeTokens(
            dividerKind = SectionTitleDividerKind.NONE,
            typographyRole = SectionTitleTypographyRole.LABEL_LARGE,
            leadingIndicator = SectionTitleLeadingIndicator.LCARS_PILL_CAP,
            titleColorRole = SectionTitleColorRole.SECONDARY,
        )

        NavChrome.ORBITAL_HUD,
        NavChrome.PSP_XMB,
        -> SectionTitleChromeTokens(
            dividerKind = SectionTitleDividerKind.NONE,
            typographyRole = SectionTitleTypographyRole.LABEL_LARGE,
            leadingIndicator = SectionTitleLeadingIndicator.CIRCLE_DOT,
            titleColorRole = SectionTitleColorRole.PRIMARY,
        )

        NavChrome.STARGATE_COMMAND -> SectionTitleChromeTokens(
            dividerKind = SectionTitleDividerKind.NONE,
            typographyRole = SectionTitleTypographyRole.LABEL_LARGE,
            leadingIndicator = SectionTitleLeadingIndicator.STARGATE_CHEVRON,
            titleColorRole = SectionTitleColorRole.PRIMARY,
        )

        NavChrome.LEFT_RAIL -> SectionTitleChromeTokens(
            dividerKind = SectionTitleDividerKind.ART_DECO_RULE,
            typographyRole = SectionTitleTypographyRole.LABEL_LARGE,
            leadingIndicator = SectionTitleLeadingIndicator.ART_DECO_DIAMOND,
            titleColorRole = SectionTitleColorRole.PRIMARY,
        )

        NavChrome.BOTTOM_TERMINAL,
        NavChrome.PIP_BOY,
        -> SectionTitleChromeTokens(
            dividerKind = SectionTitleDividerKind.NONE,
            typographyRole = SectionTitleTypographyRole.LABEL_LARGE,
            leadingIndicator = SectionTitleLeadingIndicator.TERMINAL_PROMPT,
            titleColorRole = SectionTitleColorRole.PRIMARY,
        )

        NavChrome.WINAMP_CLASSIC -> SectionTitleChromeTokens(
            dividerKind = SectionTitleDividerKind.NONE,
            typographyRole = SectionTitleTypographyRole.LABEL_LARGE,
            leadingIndicator = SectionTitleLeadingIndicator.WINAMP_LED_DOT,
            titleColorRole = SectionTitleColorRole.PRIMARY,
        )

        NavChrome.M3_EXPRESSIVE -> SectionTitleChromeTokens(
            dividerKind = SectionTitleDividerKind.NONE,
            typographyRole = SectionTitleTypographyRole.LABEL_LARGE,
            leadingIndicator = SectionTitleLeadingIndicator.M3_EXPRESSIVE_PILL,
            titleColorRole = SectionTitleColorRole.PRIMARY,
        )

        NavChrome.CYBERPUNK -> SectionTitleChromeTokens(
            dividerKind = SectionTitleDividerKind.NONE,
            typographyRole = SectionTitleTypographyRole.LABEL_LARGE,
            leadingIndicator = SectionTitleLeadingIndicator.CYBERPUNK_CHAMFER,
            titleColorRole = SectionTitleColorRole.PRIMARY,
        )

        NavChrome.TOP_PIVOT -> SectionTitleChromeTokens(
            dividerKind = SectionTitleDividerKind.NONE,
            typographyRole = SectionTitleTypographyRole.METRO_LIGHT_LOWERCASE,
            leadingIndicator = SectionTitleLeadingIndicator.METRO_BAR,
            titleColorRole = SectionTitleColorRole.PRIMARY,
        )

        NavChrome.BOTTOM_EDITORIAL -> SectionTitleChromeTokens(
            dividerKind = SectionTitleDividerKind.DOUBLE_EDITORIAL,
            typographyRole = SectionTitleTypographyRole.LABEL_LARGE,
            leadingIndicator = SectionTitleLeadingIndicator.NONE,
            titleColorRole = SectionTitleColorRole.PRIMARY,
        )

        NavChrome.WIN95_CLASSIC,
        NavChrome.SWISS_GRID,
        -> SectionTitleChromeTokens(
            dividerKind = SectionTitleDividerKind.SINGLE,
            typographyRole = SectionTitleTypographyRole.LABEL_LARGE,
            leadingIndicator = SectionTitleLeadingIndicator.NONE,
            titleColorRole = SectionTitleColorRole.PRIMARY,
        )

        NavChrome.BOTTOM_DOCK,
        NavChrome.COMPACT_DOCK,
        NavChrome.LIQUID_GLASS,
        NavChrome.FRUTIGER_AERO,
        NavChrome.MAC_AQUA,
        NavChrome.BRUTALIST,
        NavChrome.SKEUOMORPH,
        -> SectionTitleChromeTokens(
            dividerKind = SectionTitleDividerKind.NONE,
            typographyRole = SectionTitleTypographyRole.LABEL_LARGE,
            leadingIndicator = SectionTitleLeadingIndicator.NONE,
            titleColorRole = SectionTitleColorRole.PRIMARY,
        )
    }

    /** Resolves card drop-shadow elevation for [layout] from its canonical card style and shadow policy. */
    private fun cardShadowElevationFor(layout: LayoutPack): Dp = if (layout.shadowPolicy == ShadowPolicy.NONE) {
        0.dp
    } else {
        when (layout.look.card) {
            CardStyle.FROSTED -> 6.dp
            CardStyle.GLOSS, CardStyle.SOFT, CardStyle.TONAL -> 4.dp
            CardStyle.BEVEL -> if (isSharpBevel(layout)) 0.dp else 2.dp
            CardStyle.CHAMFER -> if (layout.shadowPolicy == ShadowPolicy.ELEVATED) 2.dp else 0.dp
            CardStyle.BOX -> if (layout.shadowPolicy == ShadowPolicy.ELEVATED && !layout.uppercaseHeaders) 2.dp else 0.dp
            else -> 0.dp
        }
    }

    /**
     * Returns true when [layout] uses a flat `CardStyle.BOX` or `CardStyle.FLAT` surface that
     * resolves to `0.dp` card elevation (e.g. `TERMINAL`, `BRUTALIST`, `METRO`), so overlays
     * suppress tonal elevation and drop shadows while preserving their 1dp contrast border.
     */
    fun isFlatWireframeOverlay(layout: LayoutPack): Boolean = (layout.look.card == CardStyle.BOX || layout.look.card == CardStyle.FLAT) &&
        cardShadowElevationFor(layout) == 0.dp

    /**
     * Returns true when [layout] suppresses overlay tonal elevation and drop shadows while
     * preserving hairline/wireframe borders: flat `CardStyle.BOX` / `CardStyle.FLAT` packs
     * (`TERMINAL`, `BRUTALIST`, `METRO`) and sharp zero-elevation Swiss `CardStyle.RULE` packs
     * (`SWISS`). Art Deco (`RULE_RAIL`) keeps inline `CardStyle.RULE` cards at `0.dp` while
     * preserving [ShadowPolicy.ELEVATED] for floating windows and modal overlays.
     */
    fun isFlatOverlayChrome(layout: LayoutPack): Boolean = isFlatWireframeOverlay(layout) ||
        (
            isSwissGridLayout(layout) &&
                layout.look.card == CardStyle.RULE &&
                layout.cornerProfile == CornerProfile.SHARP &&
                cardShadowElevationFor(layout) == 0.dp
            )

    /**
     * Effective [ShadowPolicy] for modal and floating overlays, suppressing elevation to
     * [ShadowPolicy.NONE] for flat overlay packs while preserving canonical [LayoutPack.shadowPolicy].
     */
    fun overlayShadowPolicyFor(layout: LayoutPack): ShadowPolicy = if (isFlatOverlayChrome(layout)) ShadowPolicy.NONE else layout.shadowPolicy

    /**
     * Returns true when [layout] uses flat 1dp wireframe HUD borders and angular status indicator
     * shapes (`TERMINAL` and `BRUTALIST`), scoped strictly to `CardStyle.BOX` so CRT packs like
     * `PIP_BOY` (`CardStyle.CRT`, `1.5.dp` border), flat tile packs like `METRO`
     * (`CardStyle.FLAT`, `NavChrome.TOP_PIVOT`), and hairline rule packs like `SWISS` keep their
     * existing HUD token policy.
     */
    fun usesWireframeHudChrome(layout: LayoutPack): Boolean = layout.look.card == CardStyle.BOX && cardShadowElevationFor(layout) == 0.dp

    /**
     * Shared active visual cue thickness policy for stateful HUD chips under [navChrome]:
     * `3.dp` bottom accent bar for [NavChrome.TOP_PIVOT], [wireframeBorderWidth] (default `1.dp`)
     * for flat wireframe HUD chrome ([NavChrome.BRUTALIST], [NavChrome.BOTTOM_TERMINAL]), and
     * `2.dp` active border for all other framed packs.
     */
    fun hudChipActiveCueThicknessFor(
        navChrome: NavChrome,
        wireframeBorderWidth: Dp = 1.dp,
    ): Dp = when (navChrome) {
        NavChrome.TOP_PIVOT -> 3.dp

        NavChrome.BRUTALIST, NavChrome.BOTTOM_TERMINAL -> wireframeBorderWidth

        NavChrome.BOTTOM_DOCK,
        NavChrome.LCARS_SPLIT_FRAME,
        NavChrome.LEFT_RAIL,
        NavChrome.BOTTOM_EDITORIAL,
        NavChrome.ORBITAL_HUD,
        NavChrome.COMPACT_DOCK,
        NavChrome.PIP_BOY,
        NavChrome.STARGATE_COMMAND,
        NavChrome.LIQUID_GLASS,
        NavChrome.M3_EXPRESSIVE,
        NavChrome.WINAMP_CLASSIC,
        NavChrome.WIN95_CLASSIC,
        NavChrome.FRUTIGER_AERO,
        NavChrome.PSP_XMB,
        NavChrome.MAC_AQUA,
        NavChrome.SWISS_GRID,
        NavChrome.SKEUOMORPH,
        NavChrome.CYBERPUNK,
        -> 2.dp
    }

    /**
     * Resolves the active HUD chip border width for [layout] using [usesWireframeHudChrome]
     * and the shared [hudChipActiveCueThicknessFor] policy.
     */
    fun hudChipActiveBorderWidthFor(
        layout: LayoutPack,
        controlBorderWidth: Dp = layout.borderWidth.coerceAtLeast(1.dp),
    ): Dp = when {
        layout.navChrome == NavChrome.TOP_PIVOT -> hudChipActiveCueThicknessFor(NavChrome.TOP_PIVOT)
        usesWireframeHudChrome(layout) -> controlBorderWidth
        else -> 2.dp
    }

    /**
     * Converts a [Dp] corner radius into a [Shape], collapsing non-positive radii (or sharp bevel
     * overrides) to [RectangleShape], returning [CutCornerShape] when [isChamfer] is true, and
     * [RoundedCornerShape] otherwise.
     */
    fun resolveDesktopCornerShape(
        radius: Dp,
        forceSharp: Boolean = false,
        isChamfer: Boolean = false,
    ): Shape = when {
        forceSharp || radius <= 0.dp -> RectangleShape
        isChamfer -> CutCornerShape(radius)
        else -> RoundedCornerShape(radius)
    }

    /**
     * Applies [DesktopTextTransform] deterministically using root locale casing.
     */
    fun applyDesktopTextTransform(
        text: String,
        transform: DesktopTextTransform,
    ): String = when (transform) {
        DesktopTextTransform.UPPERCASE -> text.uppercase()
        DesktopTextTransform.LOWERCASE -> text.lowercase()
        DesktopTextTransform.NONE -> text
    }

    /**
     * Derives a Compose shadow elevation [Dp] from a [DesktopShadowSpec].
     * Returns `0.dp` when disabled or when rendering a hard pixel shadow (`blurRadius == 0.dp`).
     */
    fun resolveDesktopShadowElevation(
        shadow: DesktopShadowSpec,
        maxElevation: Dp = 16.dp,
    ): Dp = when {
        !shadow.enabled -> 0.dp
        shadow.blurRadius <= 0.dp -> 0.dp
        else -> (shadow.blurRadius / 3f).coerceIn(1.dp, maxElevation)
    }

    /**
     * Pure, JVM-testable resolver for [DesktopMenuBarTokens] (all 6 fields).
     * Enforces at least `48.dp` height (`DESKTOP_MIN_TARGET_SIZE`) for Android 48dp touch-target compliance.
     */
    fun resolveDesktopMenuBarChrome(
        desktopAdaptation: DesktopAdaptation,
        isSharpBevel: Boolean = false,
        isChamfer: Boolean = false,
        flatOverlayChrome: Boolean = false,
    ): ResolvedDesktopMenuBarChrome {
        val menuBar = desktopAdaptation.menuBar
        val controlShape = resolveDesktopCornerShape(
            radius = desktopAdaptation.windowChrome.controlRadius,
            forceSharp = isSharpBevel,
            isChamfer = isChamfer,
        )
        val dropdownShape = resolveDesktopCornerShape(
            radius = menuBar.dropdownRadius,
            forceSharp = isSharpBevel,
            isChamfer = isChamfer,
        )
        val suppressShadow = isSharpBevel || flatOverlayChrome
        return ResolvedDesktopMenuBarChrome(
            height = menuBar.height.coerceAtLeast(48.dp),
            fontSize = menuBar.fontSize,
            letterSpacingEm = menuBar.letterSpacingEm,
            textTransform = menuBar.textTransform,
            controlShape = controlShape,
            dropdownRadius = menuBar.dropdownRadius,
            dropdownShape = dropdownShape,
            dropdownShadow = if (flatOverlayChrome) DesktopShadowSpec.NONE else menuBar.dropdownShadow,
            dropdownShadowElevation = if (suppressShadow) {
                0.dp
            } else {
                resolveDesktopShadowElevation(menuBar.dropdownShadow)
            },
        )
    }

    /**
     * Pure, JVM-testable resolver for [DesktopTaskbarTokens] (all 4 fields).
     * Enforces at least `48.dp` height (`DESKTOP_MIN_TARGET_SIZE`) for Android 48dp touch-target compliance.
     */
    fun resolveDesktopTaskbarChrome(
        desktopAdaptation: DesktopAdaptation,
        isSharpBevel: Boolean = false,
        isChamfer: Boolean = false,
    ): ResolvedDesktopTaskbarChrome {
        val taskbar = desktopAdaptation.taskbar
        return ResolvedDesktopTaskbarChrome(
            height = taskbar.height.coerceAtLeast(48.dp),
            buttonRadius = taskbar.buttonRadius,
            buttonShape = resolveDesktopCornerShape(
                radius = taskbar.buttonRadius,
                forceSharp = isSharpBevel,
                isChamfer = isChamfer,
            ),
            dockAlignment = taskbar.dockAlignment,
            quickChatBorderRadius = taskbar.quickChatBorderRadius,
            quickChatShape = resolveDesktopCornerShape(
                radius = taskbar.quickChatBorderRadius,
                forceSharp = isSharpBevel,
                isChamfer = isChamfer,
            ),
        )
    }

    /**
     * Pure, JVM-testable resolver for [DesktopAdaptationCameraHudTokens] (all 3 fields).
     */
    fun resolveDesktopCameraHudChrome(
        desktopAdaptation: DesktopAdaptation,
        isSharpBevel: Boolean = false,
        flatOverlayChrome: Boolean = false,
        isChamfer: Boolean = false,
    ): ResolvedDesktopCameraHudChrome {
        val cameraHud = desktopAdaptation.cameraHud
        val suppressShadow = isSharpBevel || flatOverlayChrome
        return ResolvedDesktopCameraHudChrome(
            panelRadius = cameraHud.panelRadius,
            panelShape = resolveDesktopCornerShape(
                radius = cameraHud.panelRadius,
                forceSharp = isSharpBevel,
                isChamfer = isChamfer,
            ),
            buttonRadius = cameraHud.buttonRadius,
            buttonShape = resolveDesktopCornerShape(
                radius = cameraHud.buttonRadius,
                forceSharp = isSharpBevel,
                isChamfer = isChamfer,
            ),
            shadow = if (flatOverlayChrome) DesktopShadowSpec.NONE else cameraHud.shadow,
            shadowElevation = if (suppressShadow) 0.dp else resolveDesktopShadowElevation(cameraHud.shadow, maxElevation = 12.dp),
        )
    }

    /**
     * Pure, JVM-testable desktop floater chrome resolver mirroring `floaterWindowChromeStyle()` in
     * `linkpoint-design/docs/shared/look.js:L577-L625` and `FloaterWindow.jsx:L90-L253`.
     *
     * Consumes all 7 [DesktopWindowChromeTokens] fields (`titleBarHeight`, `headerStyle`,
     * `cornerStyle`, `panelRadius`, `controlRadius`, `borderWidth`, `shadow`) and all 4
     * [DesktopSweepTokens] fields (`elbowWidth`, `titleCapRadius`, `accentBand`, `showElbowBar`).
     * Enforces WCAG 2.2 AA contrast (`>= 4.5:1` for titlebar, elbow badge, and action button text;
     * `>= 3.0:1` for active/inactive window borders) with zero Android framework dependencies.
     */
    private fun isPressEditorialLayout(layout: LayoutPack): Boolean = layout.look.head == HeadStyle.EDITORIAL && layout.look.card == CardStyle.QUIET

    private fun isSwissGridLayout(layout: LayoutPack): Boolean = layout.navChrome == NavChrome.SWISS_GRID || (layout.look.head == HeadStyle.STACK && layout.look.card == CardStyle.RULE)

    private fun isBrutalistLayout(layout: LayoutPack): Boolean = layout.navChrome == NavChrome.BRUTALIST

    private fun isCyberpunkLayout(layout: LayoutPack): Boolean = layout.navChrome == NavChrome.CYBERPUNK

    fun resolveFloaterChrome(
        layout: LayoutPack,
        colorScheme: ColorScheme,
        isActive: Boolean,
        isShaded: Boolean,
        desktopAdaptation: DesktopAdaptation = layout.desktopAdaptation,
        isLight: Boolean = ColorContrast.relativeLuminance(colorScheme.surface) >= 0.45,
        specularHighlight: Color = ColorContrast.specularHighlightFor(colorScheme),
        paletteOverlayColor: Color = Color.Unspecified,
        paletteOverlayOpacity: Float = 0f,
        paletteOverlayBlendMode: String? = null,
        highContrast: Boolean = false,
    ): ResolvedFloaterChrome {
        val textFloor = ColorContrast.textFloor(highContrast)
        val chromeFloor = ColorContrast.chromeFloor(highContrast)
        val wc = desktopAdaptation.windowChrome
        val sweep = desktopAdaptation.sweep
        val isEditorialPress = isPressEditorialLayout(layout)
        val isSwissGrid = isSwissGridLayout(layout)
        val isBrutalist = isBrutalistLayout(layout)
        val isCyberpunk = isCyberpunkLayout(layout)
        val rawHeaderStyle = when {
            isEditorialPress -> DesktopHeaderStyle.EDITORIAL
            isSwissGrid -> DesktopHeaderStyle.RULE
            isBrutalist -> DesktopHeaderStyle.FLAT
            isCyberpunk -> DesktopHeaderStyle.STANDARD
            else -> wc.headerStyle
        }
        val cornerStyle = when {
            isEditorialPress -> DesktopCornerStyle.QUIET
            isSwissGrid || isBrutalist || isCyberpunk -> DesktopCornerStyle.SHARP
            else -> wc.cornerStyle
        }
        val effectivePanelRadius = if (isSwissGrid || isBrutalist) 0.dp else wc.panelRadius
        val effectiveControlRadius = if (isSwissGrid || isBrutalist) 0.dp else wc.controlRadius
        val effectiveTitleCapRadius = if (isSwissGrid || isBrutalist) 0.dp else sweep.titleCapRadius
        val surfaceTreatment = surfaceTreatmentFor(layout)
        val isGlossTreatment = surfaceTreatment == SurfaceTreatment.GLOSS
        val isFrostedTreatment = surfaceTreatment == SurfaceTreatment.FROSTED
        val isAquaPorcelainTreatment = surfaceTreatment == SurfaceTreatment.AQUA_PORCELAIN
        val isLcarsSplitFrame = layout.navChrome == NavChrome.LCARS_SPLIT_FRAME
        val isSweepDesk = isLcarsSplitFrame &&
            !isEditorialPress &&
            !isSwissGrid &&
            !isBrutalist &&
            layout.look.head == HeadStyle.SWEEP &&
            layout.look.card != CardStyle.CHAMFER
        val isTitlebarChrome = layout.look.head == HeadStyle.TITLEBAR
        val shadowPolicy = layout.shadowPolicy
        val isFlatOverlay = isFlatOverlayChrome(layout)
        val isBevelFrame = shadowPolicy == ShadowPolicy.BEVEL
        val isSharpFlatOverlay = isFlatOverlay &&
            layout.cornerProfile == CornerProfile.SHARP &&
            layout.cornerMedium <= 0.dp &&
            cornerStyle == DesktopCornerStyle.SHARP
        val isChamferFrame = layout.look.card == CardStyle.CHAMFER
        val isStargateTacticalFrame = layout.navChrome == NavChrome.STARGATE_COMMAND
        val isMacAquaChrome = !isEditorialPress &&
            !isSwissGrid &&
            !isBrutalist &&
            !isBevelFrame &&
            !isSweepDesk &&
            !isTitlebarChrome &&
            !isStargateTacticalFrame &&
            (layout.navChrome == NavChrome.MAC_AQUA || isAquaPorcelainTreatment)
        val isTonalCard = layout.look.card == CardStyle.TONAL
        val isBorderlessTonal = isTonalCard && wc.borderWidth <= 0.dp
        val windowSurface = when {
            isMacAquaChrome -> colorScheme.surfaceContainerLowest
            isTonalCard -> colorScheme.surfaceContainerHigh
            else -> colorScheme.surface
        }
        val isCyberpunkCornerTicksFrame = isCyberpunk
        val isArtDecoRuleLayout = layout.look.head == HeadStyle.RULE && layout.look.card == CardStyle.RULE
        val isGeometricStepped = !isEditorialPress &&
            !isSwissGrid &&
            !isBrutalist &&
            !isCyberpunkCornerTicksFrame &&
            (isArtDecoRuleLayout || rawHeaderStyle == DesktopHeaderStyle.GEOMETRIC_STEPPED) &&
            !isBevelFrame &&
            !isTitlebarChrome &&
            !isSweepDesk &&
            !isStargateTacticalFrame &&
            !isMacAquaChrome
        val headerStyle = if (isGeometricStepped) DesktopHeaderStyle.GEOMETRIC_STEPPED else rawHeaderStyle
        val isGlassChrome = !isEditorialPress &&
            !isSwissGrid &&
            !isBrutalist &&
            !isCyberpunkCornerTicksFrame &&
            !isBevelFrame &&
            !isSweepDesk &&
            !isTitlebarChrome &&
            !isGeometricStepped &&
            !isMacAquaChrome &&
            (headerStyle == DesktopHeaderStyle.GLASS || isGlossTreatment || isFrostedTreatment)

        val shape: Shape = when {
            isBevelFrame || isSharpFlatOverlay || isSwissGrid || isBrutalist -> RectangleShape

            isMacAquaChrome -> {
                val radius = if (isShaded) layout.cornerSmall else layout.cornerMedium
                if (radius <= 0.dp) RectangleShape else RoundedCornerShape(radius)
            }

            isChamferFrame -> CutCornerShape(
                if (isShaded) {
                    layout.cornerSmall.coerceAtLeast(4.dp)
                } else {
                    layout.cornerMedium.coerceAtLeast(6.dp)
                },
            )

            (isGlossTreatment || usesFrostedCapsuleFloaterCorners(layout)) && isGlassChrome -> {
                val radius = if (isShaded) layout.cornerSmall else layout.cornerLarge
                if (radius <= 0.dp) RectangleShape else RoundedCornerShape(radius)
            }

            isSweepDesk -> {
                val topRadius = wc.panelRadius.coerceAtLeast(0.dp)
                val bottomRadius = (topRadius - 8.dp).coerceAtLeast(0.dp)
                if (topRadius <= 0.dp) {
                    RectangleShape
                } else if (isShaded) {
                    RoundedCornerShape(topRadius)
                } else {
                    RoundedCornerShape(
                        topStart = topRadius,
                        topEnd = topRadius,
                        bottomEnd = bottomRadius,
                        bottomStart = bottomRadius,
                    )
                }
            }

            cornerStyle == DesktopCornerStyle.PILL -> {
                val topRadius = wc.panelRadius.coerceAtLeast(16.dp)
                val bottomRadius = (topRadius - 8.dp).coerceAtLeast(8.dp)
                if (isShaded) {
                    RoundedCornerShape(topRadius)
                } else {
                    RoundedCornerShape(
                        topStart = topRadius,
                        topEnd = topRadius,
                        bottomEnd = bottomRadius,
                        bottomStart = bottomRadius,
                    )
                }
            }

            cornerStyle == DesktopCornerStyle.SHARP -> {
                if (wc.panelRadius <= 0.dp) RectangleShape else CutCornerShape(wc.panelRadius)
            }

            cornerStyle == DesktopCornerStyle.QUIET -> {
                val quietRadius = if (isShaded) (wc.panelRadius * 0.75f) else wc.panelRadius
                if (quietRadius <= 0.dp) RectangleShape else RoundedCornerShape(quietRadius.coerceAtMost(6.dp))
            }

            isGeometricStepped -> RectangleShape

            else -> {
                val radius = if (isShaded) (wc.panelRadius * 0.8f) else wc.panelRadius
                if (radius <= 0.dp) RectangleShape else RoundedCornerShape(radius)
            }
        }

        val borderWidth: Dp = when {
            isBevelFrame -> wc.borderWidth.coerceAtLeast(2.dp)
            isSweepDesk -> wc.borderWidth.coerceAtLeast(0.dp)
            isChamferFrame -> wc.borderWidth.coerceAtLeast(1.25.dp)
            isBorderlessTonal -> 0.dp
            else -> wc.borderWidth.coerceAtLeast(1.dp)
        }
        val border: BorderStroke? = if (isBevelFrame || borderWidth <= 0.dp) {
            null
        } else {
            val rawBorderColor = if (isActive) colorScheme.primary else colorScheme.outlineVariant
            val safeBorderColor = ColorContrast.ensureMinContrast(
                fg = rawBorderColor,
                bg = windowSurface,
                minRatio = chromeFloor,
            )
            BorderStroke(borderWidth, safeBorderColor)
        }

        val shadow: DesktopShadowSpec = when {
            isBevelFrame -> {
                if (!wc.shadow.enabled) {
                    DesktopShadowSpec.NONE
                } else {
                    val offsetX = if (isActive) wc.shadow.offsetX.coerceIn(3.dp, 4.dp) else wc.shadow.offsetX.coerceAtMost(2.dp).coerceAtLeast(1.dp)
                    val offsetY = if (isActive) wc.shadow.offsetY.coerceIn(3.dp, 4.dp) else wc.shadow.offsetY.coerceAtMost(2.dp).coerceAtLeast(1.dp)
                    wc.shadow.copy(
                        enabled = true,
                        offsetX = offsetX,
                        offsetY = offsetY,
                        blurRadius = 0.dp,
                    )
                }
            }

            isFlatOverlay || isBrutalist || shadowPolicy == ShadowPolicy.NONE -> DesktopShadowSpec.NONE

            !wc.shadow.enabled -> DesktopShadowSpec.NONE

            isActive -> wc.shadow

            else -> wc.shadow.copy(
                offsetX = wc.shadow.offsetX * 0.5f,
                offsetY = wc.shadow.offsetY * 0.5f,
                blurRadius = wc.shadow.blurRadius * 0.5f,
                color = wc.shadow.color.copy(alpha = (wc.shadow.color.alpha * 0.65f).coerceIn(0f, 1f)),
            )
        }
        val elevation: Dp = if (isBevelFrame || isFlatOverlay || isBrutalist || shadowPolicy == ShadowPolicy.NONE) {
            0.dp
        } else {
            resolveDesktopShadowElevation(
                shadow = shadow,
                maxElevation = if (isActive) 16.dp else 8.dp,
            )
        }

        val titleBarBackground: Color = when {
            isMacAquaChrome -> if (isActive) colorScheme.surfaceContainerHigh else colorScheme.surfaceContainer

            isGlassChrome && highContrast -> if (isActive) colorScheme.primary else colorScheme.surfaceContainerHigh

            isGlassChrome && isActive -> ColorContrast.compositeOver(
                foreground = colorScheme.primaryContainer.copy(alpha = 0.38f),
                background = windowSurface,
            ).copy(alpha = 0.82f)

            isGlassChrome -> ColorContrast.compositeOver(
                foreground = colorScheme.surfaceContainerHigh.copy(alpha = 0.45f),
                background = windowSurface,
            ).copy(alpha = 0.78f)

            isTitlebarChrome -> if (isActive) colorScheme.primary else colorScheme.secondary

            else -> when (headerStyle) {
                DesktopHeaderStyle.RULE -> if (isActive) colorScheme.surfaceContainerHigh else colorScheme.surfaceContainer

                DesktopHeaderStyle.EDITORIAL -> if (isActive) colorScheme.surfaceContainer else windowSurface

                DesktopHeaderStyle.GLASS -> if (highContrast) {
                    if (isActive) colorScheme.primary else colorScheme.surfaceContainerHigh
                } else {
                    val tint = if (isActive) {
                        colorScheme.primaryContainer.copy(alpha = 0.72f)
                    } else {
                        colorScheme.surfaceContainerHigh.copy(alpha = 0.78f)
                    }
                    ColorContrast.compositeOver(foreground = tint, background = windowSurface)
                }

                DesktopHeaderStyle.FLAT -> if (isActive) colorScheme.primary else windowSurface

                DesktopHeaderStyle.STANDARD,
                DesktopHeaderStyle.GEOMETRIC_STEPPED,
                DesktopHeaderStyle.TERMINAL_BAR,
                DesktopHeaderStyle.LCARS_ELBOW,
                -> when {
                    isActive -> colorScheme.primary
                    isTitlebarChrome -> colorScheme.secondary
                    else -> colorScheme.surfaceContainerHigh
                }
            }
        }
        val opaqueTitleBarBackground = ColorContrast.compositeOver(titleBarBackground, windowSurface)
        val titleBarForeground: Color = if (isMacAquaChrome) {
            val pinstripeBase = colorScheme.surfaceContainerHigh
            val pinstripeStripe = ColorContrast.compositeOver(
                foreground = colorScheme.onSurface.copy(alpha = 0.10f),
                background = pinstripeBase,
            )
            val preferred = if (isActive) colorScheme.onSurface else colorScheme.onSurfaceVariant
            val candidate = ColorContrast.bestOnColor(
                container = opaqueTitleBarBackground,
                preferred = preferred,
                alternate = colorScheme.onSurface,
                minRatio = textFloor,
            )
            val meetsAll = ColorContrast.contrastRatio(candidate, opaqueTitleBarBackground) >= textFloor &&
                ColorContrast.contrastRatio(candidate, pinstripeBase) >= textFloor &&
                ColorContrast.contrastRatio(candidate, pinstripeStripe) >= textFloor
            if (meetsAll) {
                candidate
            } else {
                val safeAgainstHeaderAndPinstripe = ColorContrast.ensureMinContrastAgainstBoth(
                    fg = candidate,
                    bg1 = opaqueTitleBarBackground,
                    bg2 = pinstripeBase,
                    minRatio = textFloor,
                )
                if (ColorContrast.contrastRatio(safeAgainstHeaderAndPinstripe, pinstripeStripe) >= textFloor) {
                    safeAgainstHeaderAndPinstripe
                } else {
                    ColorContrast.ensureMinContrastAgainstBoth(
                        fg = safeAgainstHeaderAndPinstripe,
                        bg1 = opaqueTitleBarBackground,
                        bg2 = pinstripeStripe,
                        minRatio = textFloor,
                    )
                }
            }
        } else if (isGlassChrome && !highContrast) {
            val opaqueTint = titleBarBackground.copy(alpha = 1f)
            val glossHighlight = ColorContrast.specularHighlightFor(colorScheme)
            val preferred = if (isActive) colorScheme.onPrimaryContainer else colorScheme.onSurface
            val candidate = ColorContrast.bestOnGlossedColor(
                base = opaqueTitleBarBackground,
                highlight = glossHighlight,
                preferred = preferred,
                alternate = colorScheme.onSurface,
                minRatio = textFloor,
            )
            val glossedComposited = ColorContrast.aeroGlossCompositedSurface(opaqueTitleBarBackground, glossHighlight)
            if (isFrostedTreatment) {
                val frostedAlpha = titleBarBackground.alpha.coerceIn(0.72f, 0.90f)
                val frostedEnvelope = ColorContrast.frostedControlCompositeEnvelope(
                    baseSurface = opaqueTint,
                    alpha = frostedAlpha,
                    highlight = specularHighlight,
                    isLight = isLight,
                    refractionStrength = ColorContrast.LIQUID_GLASS_TOPBAR_REFRACTION,
                    overlayColor = paletteOverlayColor,
                    overlayOpacity = paletteOverlayOpacity,
                    overlayBlendMode = paletteOverlayBlendMode,
                )
                val envelope = buildList(frostedEnvelope.size + 2) {
                    add(opaqueTitleBarBackground)
                    add(glossedComposited)
                    addAll(frostedEnvelope)
                }
                ColorContrast.ensureMinContrastAgainstAll(
                    fg = candidate,
                    backgrounds = envelope,
                    minRatio = textFloor,
                )
            } else if (ColorContrast.contrastRatio(candidate, opaqueTint) >= textFloor &&
                ColorContrast.contrastRatio(candidate, glossedComposited) >= textFloor
            ) {
                candidate
            } else {
                ColorContrast.ensureMinContrastAgainstBoth(
                    fg = candidate,
                    bg1 = glossedComposited,
                    bg2 = opaqueTint,
                    minRatio = textFloor,
                )
            }
        } else {
            val preferredTitleFg = when {
                headerStyle == DesktopHeaderStyle.RULE || headerStyle == DesktopHeaderStyle.EDITORIAL -> colorScheme.onSurface
                headerStyle == DesktopHeaderStyle.GLASS && isActive && !highContrast -> colorScheme.onPrimaryContainer
                headerStyle == DesktopHeaderStyle.FLAT && !isActive -> colorScheme.onSurfaceVariant
                isActive -> colorScheme.onPrimary
                isTitlebarChrome -> colorScheme.onSecondary
                else -> colorScheme.onSurfaceVariant
            }
            ColorContrast.bestOnColor(
                container = opaqueTitleBarBackground,
                preferred = preferredTitleFg,
                alternate = colorScheme.onSurface,
                minRatio = textFloor,
            )
        }
        val headerAccentRuleColor: Color = ColorContrast.ensureMinContrast(
            fg = if (isActive) colorScheme.primary else colorScheme.outlineVariant,
            bg = opaqueTitleBarBackground,
            minRatio = chromeFloor,
        )
        val headerSecondaryRuleColor: Color = ColorContrast.ensureMinContrast(
            fg = colorScheme.outlineVariant,
            bg = opaqueTitleBarBackground,
            minRatio = chromeFloor,
        )
        val useMonospaceTitle = headerStyle == DesktopHeaderStyle.TERMINAL_BAR

        val titleBarGap = when {
            isTitlebarChrome -> 4.dp
            headerStyle == DesktopHeaderStyle.FLAT -> 6.dp
            else -> 7.dp
        }
        val titleBarPadding = when {
            isSweepDesk -> PaddingValues(
                start = 0.dp,
                top = 0.dp,
                end = lcarsTokensFor(layout).sweepDeskTitleBarEndPadding,
                bottom = 0.dp,
            )

            isTitlebarChrome -> PaddingValues(start = 8.dp, top = 0.dp, end = 3.dp, bottom = 0.dp)

            headerStyle == DesktopHeaderStyle.EDITORIAL -> PaddingValues(start = 10.dp, top = 0.dp, end = 6.dp, bottom = 0.dp)

            else -> PaddingValues(start = 9.dp, top = 0.dp, end = 5.dp, bottom = 0.dp)
        }
        val titleLetterSpacingEm = when {
            headerStyle == DesktopHeaderStyle.EDITORIAL -> 0.0f
            isTitlebarChrome -> 0.04f
            layout.headerLetterSpacing <= 0f -> 0.0f
            else -> (layout.headerLetterSpacing / 10f).coerceAtMost(0.14f)
        }

        val elbowBadgeBackground = when (sweep.accentBand) {
            DesktopAccentBand.PRIMARY -> if (isActive) colorScheme.secondary else colorScheme.tertiary
            DesktopAccentBand.SECONDARY -> if (isActive) colorScheme.tertiary else colorScheme.secondary
        }
        val elbowBadgePreferredFg = when (sweep.accentBand) {
            DesktopAccentBand.PRIMARY -> if (isActive) colorScheme.onSecondary else colorScheme.onTertiary
            DesktopAccentBand.SECONDARY -> if (isActive) colorScheme.onTertiary else colorScheme.onSecondary
        }
        val elbowBadgeForeground = ColorContrast.bestOnColor(
            container = elbowBadgeBackground,
            preferred = elbowBadgePreferredFg,
            alternate = colorScheme.onSurface,
            minRatio = textFloor,
        )
        val capRadius = effectiveTitleCapRadius.coerceAtMost(24.dp)
        val showElbowBar = isSweepDesk && sweep.showElbowBar
        val elbowBadgeVisible = isSweepDesk && sweep.showElbowBar
        val elbowBadge = FloaterElbowBadgeTokens(
            visible = elbowBadgeVisible,
            label = if (isActive) "LCARS" else "SYS",
            background = elbowBadgeBackground,
            foreground = elbowBadgeForeground,
            shape = if (capRadius <= 0.dp) {
                RectangleShape
            } else {
                RoundedCornerShape(
                    topStart = capRadius,
                    topEnd = 0.dp,
                    bottomEnd = 0.dp,
                    bottomStart = 0.dp,
                )
            },
            letterSpacingEm = 0.10f,
            elbowWidth = sweep.elbowWidth,
            titleCapRadius = effectiveTitleCapRadius,
            accentBand = sweep.accentBand,
        )

        val isBevelActionButton = isTitlebarChrome || isBevelFrame
        val actionButtonStyle = when {
            isBevelActionButton -> FloaterActionButtonStyle.BEVEL
            isSweepDesk -> FloaterActionButtonStyle.PILL
            isMacAquaChrome -> FloaterActionButtonStyle.TRAFFIC_LIGHT
            else -> FloaterActionButtonStyle.OUTLINED
        }
        val actionButtonSize = if (isBevelActionButton) 28.dp else 24.dp
        val actionButtonShape = when {
            isBevelActionButton || isSharpFlatOverlay || isGeometricStepped || isSwissGrid || isBrutalist -> RectangleShape
            isChamferFrame -> CutCornerShape(layout.cornerSmall.coerceAtLeast(4.dp))
            effectiveControlRadius <= 0.dp -> RectangleShape
            else -> RoundedCornerShape(effectiveControlRadius)
        }
        val actionButtonBackground = if (isBevelActionButton) windowSurface else Color.Transparent
        val actionButtonForeground = if (isBevelActionButton) {
            ColorContrast.bestOnColor(
                container = windowSurface,
                preferred = colorScheme.onSurface,
                alternate = colorScheme.onBackground,
                minRatio = textFloor,
            )
        } else {
            titleBarForeground
        }
        val actionButtonBorderWidth = if (isBevelActionButton || isBorderlessTonal) 0.dp else 1.dp
        val actionButtonUseBevel = isBevelActionButton
        val actionButtonAlpha = if (isBevelActionButton) {
            1f
        } else {
            resolveActionButtonAlpha(
                foreground = actionButtonForeground,
                background = if (highContrast) opaqueTitleBarBackground else titleBarBackground,
                preferredAlpha = 0.85f,
                minRatio = textFloor,
            )
        }

        return ResolvedFloaterChrome(
            isActive = isActive,
            isShaded = isShaded,
            isSweepDesk = isSweepDesk,
            isTitlebarChrome = isTitlebarChrome,
            isBevelFrame = isBevelFrame,
            isGlassChrome = isGlassChrome,
            isStargateTacticalFrame = isStargateTacticalFrame,
            isMacAquaChrome = isMacAquaChrome,
            isCyberpunkCornerTicksFrame = isCyberpunkCornerTicksFrame,
            shadowPolicy = shadowPolicy,
            headerStyle = headerStyle,
            cornerStyle = cornerStyle,
            panelRadius = effectivePanelRadius,
            controlRadius = effectiveControlRadius,
            shape = shape,
            border = border,
            borderWidth = borderWidth,
            elevation = elevation,
            shadow = shadow,
            windowSurface = windowSurface,
            titleBarHeight = wc.titleBarHeight,
            titleBarBackground = titleBarBackground,
            titleBarForeground = titleBarForeground,
            titleBarGap = titleBarGap,
            titleBarPadding = titleBarPadding,
            titleLetterSpacingEm = titleLetterSpacingEm,
            headerAccentRuleColor = headerAccentRuleColor,
            headerSecondaryRuleColor = headerSecondaryRuleColor,
            useMonospaceTitle = useMonospaceTitle,
            showElbowBar = showElbowBar,
            elbowWidth = sweep.elbowWidth,
            titleCapRadius = effectiveTitleCapRadius,
            accentBand = sweep.accentBand,
            elbowBadge = elbowBadge,
            actionButtonStyle = actionButtonStyle,
            actionButtonSize = actionButtonSize,
            actionButtonShape = actionButtonShape,
            actionButtonBackground = actionButtonBackground,
            actionButtonForeground = actionButtonForeground,
            actionButtonBorderWidth = actionButtonBorderWidth,
            actionButtonUseBevel = actionButtonUseBevel,
            actionButtonAlpha = actionButtonAlpha,
        )
    }

    internal const val HIGH_CONTRAST_CHROME_FLOOR = ColorContrast.WCAG_HIGH_CONTRAST_CHROME

    /** Pure, exhaustive resolver producing a WCAG-verified [ResolvedLook] for any palette × layout pair. */
    fun resolve(
        layout: LayoutPack,
        colorScheme: ColorScheme,
        extra: LinkpointColors,
        paletteEffects: PaletteEffects? = null,
        paletteDesktopAdaptation: DesktopAdaptation? = null,
        compactDensityEnabled: Boolean = false,
        highContrast: Boolean = false,
    ): ResolvedLook {
        val textFloor = ColorContrast.textFloor(highContrast)
        val chromeFloor = ColorContrast.chromeFloor(highContrast)
        val rawDesktopAdaptation = if (
            layout.desktopAdaptation != DesktopAdaptation.DEFAULT ||
            isPressEditorialLayout(layout) ||
            isSwissGridLayout(layout) ||
            isBrutalistLayout(layout) ||
            isCyberpunkLayout(layout)
        ) {
            layout.desktopAdaptation
        } else {
            paletteDesktopAdaptation ?: layout.desktopAdaptation
        }
        val resolvedDesktopAdaptation = if (layout.navChrome == NavChrome.LCARS_SPLIT_FRAME) {
            rawDesktopAdaptation
        } else {
            val sanitizedWindowChrome = if (rawDesktopAdaptation.windowChrome.headerStyle == DesktopHeaderStyle.LCARS_ELBOW) {
                rawDesktopAdaptation.windowChrome.copy(
                    headerStyle = layout.desktopAdaptation.windowChrome.headerStyle.takeUnless {
                        it == DesktopHeaderStyle.LCARS_ELBOW
                    } ?: DesktopHeaderStyle.STANDARD,
                )
            } else {
                rawDesktopAdaptation.windowChrome
            }
            val sanitizedSweep = if (rawDesktopAdaptation.sweep.showElbowBar) {
                rawDesktopAdaptation.sweep.copy(showElbowBar = false)
            } else {
                rawDesktopAdaptation.sweep
            }
            if (sanitizedWindowChrome == rawDesktopAdaptation.windowChrome && sanitizedSweep == rawDesktopAdaptation.sweep) {
                rawDesktopAdaptation
            } else {
                rawDesktopAdaptation.copy(
                    windowChrome = sanitizedWindowChrome,
                    sweep = sanitizedSweep,
                )
            }
        }
        val rawOverlay = paletteEffects?.overlays
        val clampedOverlayOpacity = rawOverlay?.opacity?.coerceIn(0f, 1f) ?: 0f
        val paletteOverlayEnabled = rawOverlay != null && rawOverlay.enabled && clampedOverlayOpacity > 0f
        val paletteOverlayColor = if (paletteOverlayEnabled) Color(rawOverlay.color) else Color.Unspecified
        val paletteOverlayOpacity = if (paletteOverlayEnabled) clampedOverlayOpacity else 0f
        val paletteOverlayBlendMode = if (paletteOverlayEnabled) {
            rawOverlay.blendMode.trim().takeIf { it.isNotEmpty() }
        } else {
            null
        }
        val floaterChromeStates = ResolvedFloaterChromeStates(
            activeExpanded = resolveFloaterChrome(
                layout = layout,
                colorScheme = colorScheme,
                isActive = true,
                isShaded = false,
                desktopAdaptation = resolvedDesktopAdaptation,
                isLight = extra.isLight,
                specularHighlight = extra.specularHighlight,
                paletteOverlayColor = paletteOverlayColor,
                paletteOverlayOpacity = paletteOverlayOpacity,
                paletteOverlayBlendMode = paletteOverlayBlendMode,
                highContrast = highContrast,
            ),
            activeShaded = resolveFloaterChrome(
                layout = layout,
                colorScheme = colorScheme,
                isActive = true,
                isShaded = true,
                desktopAdaptation = resolvedDesktopAdaptation,
                isLight = extra.isLight,
                specularHighlight = extra.specularHighlight,
                paletteOverlayColor = paletteOverlayColor,
                paletteOverlayOpacity = paletteOverlayOpacity,
                paletteOverlayBlendMode = paletteOverlayBlendMode,
                highContrast = highContrast,
            ),
            inactiveExpanded = resolveFloaterChrome(
                layout = layout,
                colorScheme = colorScheme,
                isActive = false,
                isShaded = false,
                desktopAdaptation = resolvedDesktopAdaptation,
                isLight = extra.isLight,
                specularHighlight = extra.specularHighlight,
                paletteOverlayColor = paletteOverlayColor,
                paletteOverlayOpacity = paletteOverlayOpacity,
                paletteOverlayBlendMode = paletteOverlayBlendMode,
                highContrast = highContrast,
            ),
            inactiveShaded = resolveFloaterChrome(
                layout = layout,
                colorScheme = colorScheme,
                isActive = false,
                isShaded = true,
                desktopAdaptation = resolvedDesktopAdaptation,
                isLight = extra.isLight,
                specularHighlight = extra.specularHighlight,
                paletteOverlayColor = paletteOverlayColor,
                paletteOverlayOpacity = paletteOverlayOpacity,
                paletteOverlayBlendMode = paletteOverlayBlendMode,
                highContrast = highContrast,
            ),
        )
        val look = layout.look
        val lcarsTokens = lcarsTokensFor(layout)
        val cardShape = cardShapeFor(layout)
        val panelShape = panelShapeFor(layout)
        val buttonShape = buttonShapeFor(layout)
        val badgeShape = badgeShapeFor(layout)
        val inputShape = inputShapeFor(layout)
        val tileShape = when (look.card) {
            CardStyle.FLAT -> RectangleShape

            CardStyle.CHAMFER -> CutCornerShape(5.dp)

            CardStyle.CAP -> RoundedCornerShape(layout.cornerMedium)

            CardStyle.BOX, CardStyle.CRT ->
                if (layout.cornerSmall == 0.dp) RectangleShape else RoundedCornerShape(layout.cornerSmall)

            CardStyle.RULE, CardStyle.QUIET -> RectangleShape

            CardStyle.BEVEL ->
                if (isSharpBevel(layout)) RectangleShape else RoundedCornerShape(layout.cornerMedium)

            CardStyle.SOFT, CardStyle.GLOSS, CardStyle.FROSTED, CardStyle.TONAL ->
                RoundedCornerShape(layout.cornerMedium)
        }
        val feedShape = when (look.card) {
            CardStyle.FLAT -> RectangleShape

            CardStyle.CHAMFER -> CutCornerShape(6.dp)

            CardStyle.CAP -> lcarsTokens.feedCardShape

            CardStyle.BOX, CardStyle.CRT ->
                if (layout.cornerSmall == 0.dp) RectangleShape else RoundedCornerShape(layout.cornerSmall)

            CardStyle.RULE, CardStyle.QUIET -> RectangleShape

            CardStyle.BEVEL ->
                if (isSharpBevel(layout)) RectangleShape else RoundedCornerShape(layout.cornerMedium)

            CardStyle.SOFT, CardStyle.GLOSS, CardStyle.FROSTED, CardStyle.TONAL ->
                RoundedCornerShape(layout.cornerMedium)
        }
        val segShape = when (look.seg) {
            SegStyle.FILL -> buttonShape
            SegStyle.PIVOT, SegStyle.TEXT -> RectangleShape
        }

        // Surfaces derived from CardStyle (modeled on look.js cardLooks)
        val rawCardSurface = when (look.card) {
            CardStyle.BOX -> if (layout.cornerSmall == 0.dp) colorScheme.surfaceContainer else colorScheme.surfaceContainerLow
            CardStyle.CRT -> colorScheme.surfaceContainerLow
            CardStyle.FLAT -> colorScheme.surfaceContainerLow
            CardStyle.SOFT -> colorScheme.surfaceContainerLow
            CardStyle.BEVEL -> colorScheme.surfaceContainer
            CardStyle.GLOSS -> colorScheme.surfaceContainerLow
            CardStyle.FROSTED -> colorScheme.surfaceContainerLow
            CardStyle.RULE, CardStyle.QUIET -> Color.Transparent
            CardStyle.CAP -> colorScheme.surfaceContainerLow
            CardStyle.TONAL -> colorScheme.surfaceContainerHigh
            CardStyle.CHAMFER -> colorScheme.surfaceContainerLow
        }
        val cardSurface = if (highContrast) {
            if (rawCardSurface == Color.Transparent) {
                colorScheme.surface.copy(alpha = 1f)
            } else {
                rawCardSurface.copy(alpha = 1f)
            }
        } else {
            rawCardSurface
        }
        val cardContrastSurface = if (cardSurface == Color.Transparent) colorScheme.surface else cardSurface
        val tileSurface = when (look.card) {
            CardStyle.BOX -> if (layout.cornerSmall == 0.dp || !layout.uppercaseHeaders) colorScheme.surfaceContainer else colorScheme.background
            CardStyle.CRT -> colorScheme.background
            CardStyle.FLAT -> colorScheme.surfaceContainerLow
            CardStyle.SOFT -> colorScheme.surfaceContainerLow
            CardStyle.BEVEL -> colorScheme.surfaceContainer
            CardStyle.GLOSS -> colorScheme.surfaceContainerLow
            CardStyle.FROSTED -> colorScheme.surfaceContainerLow
            CardStyle.RULE, CardStyle.QUIET -> colorScheme.surfaceContainerLow
            CardStyle.CAP -> colorScheme.surfaceContainer
            CardStyle.TONAL -> colorScheme.surfaceContainer
            CardStyle.CHAMFER -> colorScheme.surfaceContainerLow
        }
        val sectionSurface = when (look.card) {
            CardStyle.BOX -> when {
                layout.cornerSmall == 0.dp -> colorScheme.surfaceContainer
                !layout.uppercaseHeaders -> colorScheme.surfaceContainerLow
                else -> colorScheme.background
            }

            CardStyle.CRT -> colorScheme.background

            CardStyle.SOFT, CardStyle.BEVEL, CardStyle.GLOSS, CardStyle.FROSTED -> colorScheme.surfaceContainerLow

            else -> colorScheme.surfaceContainerLow
        }
        val rawPanelSurface = when (look.card) {
            CardStyle.CAP -> colorScheme.background.copy(alpha = HUD_OVERLAY_SURFACE_ALPHA)

            CardStyle.BOX -> when {
                layout.cornerSmall == 0.dp -> colorScheme.surfaceContainer.copy(alpha = 0.97f)
                !layout.uppercaseHeaders -> colorScheme.surfaceContainer.copy(alpha = 0.95f)
                else -> colorScheme.background.copy(alpha = 0.95f)
            }

            CardStyle.CRT -> colorScheme.background.copy(alpha = 0.95f)

            CardStyle.FLAT -> colorScheme.surface.copy(alpha = 0.97f)

            CardStyle.CHAMFER -> colorScheme.surfaceContainerLow.copy(alpha = 0.95f)

            CardStyle.SOFT -> colorScheme.surfaceContainerLow.copy(alpha = HUD_OVERLAY_SURFACE_ALPHA)

            CardStyle.BEVEL -> colorScheme.surfaceContainer.copy(alpha = 0.96f)

            CardStyle.GLOSS -> colorScheme.surfaceContainerLow.copy(alpha = HUD_OVERLAY_SURFACE_ALPHA)

            CardStyle.FROSTED -> colorScheme.surfaceContainerLow.copy(alpha = HUD_OVERLAY_SURFACE_ALPHA)

            CardStyle.TONAL -> colorScheme.surfaceContainerHigh.copy(alpha = 0.96f)

            CardStyle.RULE, CardStyle.QUIET -> colorScheme.surfaceContainer.copy(alpha = 0.96f)
        }
        val panelSurface = if (highContrast) rawPanelSurface.copy(alpha = 1f) else rawPanelSurface
        val surfaceTreatment = surfaceTreatmentFor(layout)
        val chromeProfile = chromeProfileFor(layout)
        val isFrosted = surfaceTreatment == SurfaceTreatment.FROSTED && !highContrast
        val isGloss = surfaceTreatment == SurfaceTreatment.GLOSS && !highContrast
        val glossHighlight = ColorContrast.specularHighlightFor(colorScheme, extra)
        val glossCardSurface = if (isGloss) {
            ColorContrast.aeroGlossCompositedSurface(cardContrastSurface, glossHighlight)
        } else {
            cardContrastSurface
        }
        fun withPaletteOverlay(baseTint: Color): Color = if (paletteOverlayEnabled) {
            ColorContrast.applyLiquidGlassOverlayTint(
                tint = baseTint,
                overlayColor = paletteOverlayColor,
                overlayOpacity = paletteOverlayOpacity,
                overlayBlendMode = paletteOverlayBlendMode,
            )
        } else {
            baseTint
        }
        val frostedCardEnvelope = if (isFrosted) {
            ColorContrast.frostedControlCompositeEnvelope(
                baseSurface = cardContrastSurface,
                alpha = ColorContrast.LIQUID_GLASS_CARD_ALPHA,
                highlight = extra.specularHighlight,
                isLight = extra.isLight,
                refractionStrength = ColorContrast.LIQUID_GLASS_CARD_REFRACTION,
                overlayColor = paletteOverlayColor,
                overlayOpacity = paletteOverlayOpacity,
                overlayBlendMode = paletteOverlayBlendMode,
            )
        } else {
            emptyList()
        }
        val cardContentColor = when {
            isFrosted -> ColorContrast.ensureMinContrastAgainstAll(
                colorScheme.onSurface,
                frostedCardEnvelope,
                textFloor,
            )

            isGloss -> ColorContrast.bestOnGlossedColor(
                base = cardContrastSurface,
                highlight = glossHighlight,
                preferred = colorScheme.onSurface,
                alternate = colorScheme.onBackground,
                minRatio = textFloor,
            )

            else -> ColorContrast.ensureMinContrast(
                colorScheme.onSurface,
                cardContrastSurface,
                textFloor,
            )
        }

        val borderWidth = layout.borderWidth.coerceAtLeast(
            if (look.card in setOf(CardStyle.BOX, CardStyle.CRT, CardStyle.CHAMFER, CardStyle.SOFT, CardStyle.BEVEL, CardStyle.GLOSS, CardStyle.FROSTED)) {
                1.dp
            } else {
                0.dp
            },
        )
        val rawBorderColor = when {
            look.card == CardStyle.CHAMFER || chromeProfile == ChromeProfile.TERMINAL_CRT -> colorScheme.primary
            else -> colorScheme.outlineVariant
        }
        val safeBorderColor = when {
            isFrosted -> ColorContrast.ensureMinContrastAgainstAll(
                rawBorderColor,
                frostedCardEnvelope,
                chromeFloor,
            )

            isGloss -> ColorContrast.ensureMinContrastAgainstBoth(
                rawBorderColor,
                cardContrastSurface,
                glossCardSurface,
                chromeFloor,
            )

            else -> ColorContrast.ensureMinContrast(
                rawBorderColor,
                cardContrastSurface,
                chromeFloor,
            )
        }
        val cardBorder = when (look.card) {
            CardStyle.FLAT, CardStyle.CAP, CardStyle.TONAL, CardStyle.RULE, CardStyle.QUIET -> null

            CardStyle.BEVEL ->
                if (!isSharpBevel(layout) && borderWidth > 0.dp) BorderStroke(borderWidth, safeBorderColor) else null

            CardStyle.BOX, CardStyle.CRT, CardStyle.CHAMFER, CardStyle.SOFT, CardStyle.GLOSS, CardStyle.FROSTED ->
                if (borderWidth > 0.dp) BorderStroke(borderWidth, safeBorderColor) else null
        }
        val panelBorder = when (look.card) {
            CardStyle.FLAT, CardStyle.CAP, CardStyle.TONAL -> null
            CardStyle.RULE, CardStyle.QUIET -> if (borderWidth > 0.dp) BorderStroke(borderWidth, safeBorderColor) else null
            else -> cardBorder
        }
        val rawViewportOverlaySurface = if (look.card == CardStyle.FLAT) {
            colorScheme.surfaceContainerHigh.copy(alpha = 0.96f)
        } else {
            panelSurface
        }
        val viewportOverlaySurface = if (highContrast) rawViewportOverlaySurface.copy(alpha = 1f) else rawViewportOverlaySurface
        val viewportOverlayBorder = if (look.card == CardStyle.FLAT) {
            val overlayBorderColor = ColorContrast.ensureMinContrastAgainstBoth(
                fg = rawBorderColor,
                bg1 = colorScheme.scrim,
                bg2 = viewportOverlaySurface.copy(alpha = 1f),
                minRatio = chromeFloor,
            )
            BorderStroke(if (highContrast) 2.dp else 1.dp, overlayBorderColor)
        } else {
            panelBorder
        }

        val cardAccentBarWidth = when (look.card) {
            CardStyle.CAP -> lcarsTokens.cardAccentBarWidth
            CardStyle.FLAT -> 4.dp
            else -> 0.dp
        }
        val cardAccentBarColor = when (look.card) {
            CardStyle.CAP -> colorScheme.tertiary
            CardStyle.FLAT -> colorScheme.primary
            else -> Color.Transparent
        }
        val cardAccentOutlineWidth = when (look.card) {
            CardStyle.TONAL -> 2.dp
            else -> 0.dp
        }
        val cardAccentOutlineColor = when (look.card) {
            CardStyle.TONAL -> ColorContrast.ensureMinContrast(
                colorScheme.primary,
                cardContrastSurface,
                chromeFloor,
            )

            else -> Color.Transparent
        }
        val cardTopRuleWidth = if (look.card == CardStyle.RULE) 1.dp else 0.dp
        val cardBottomRuleWidth = if (look.card == CardStyle.QUIET) 1.dp else 0.dp
        val shadowPolicy = layout.shadowPolicy
        val elevatedChrome = shadowPolicy == ShadowPolicy.ELEVATED
        val cardShadowElevation = cardShadowElevationFor(layout)
        val flatOverlayChrome = isFlatOverlayChrome(layout)
        // Tonal containers already encode depth through surfaceContainer roles;
        // applying tonalElevation on top double-tints surfaceContainerHigh.
        val cardTonalElevation = if (look.card == CardStyle.TONAL) {
            0.dp
        } else {
            cardShadowElevation
        }
        val (headerFg, headerBg) = headerColorsFor(
            layout = layout,
            accentColor = colorScheme.primary,
            colorScheme = colorScheme,
            extra = extra,
            highContrast = highContrast,
        )
        val headerDividerColor = ColorContrast.ensureMinContrast(
            if (chromeProfile == ChromeProfile.TERMINAL_CRT || look.card == CardStyle.CHAMFER) {
                colorScheme.primary
            } else {
                colorScheme.outlineVariant
            },
            cardContrastSurface,
            chromeFloor,
        )

        // Button colors (WCAG 2.2 AA verified, including peak gloss compositing on GLOSS skins)
        val primaryBtnBg = colorScheme.primary
        val primaryBtnFg = if (isGloss) {
            ColorContrast.bestOnGlossedColor(
                base = primaryBtnBg,
                highlight = glossHighlight,
                preferred = colorScheme.onPrimary,
                alternate = colorScheme.onSurface,
                minRatio = textFloor,
            )
        } else {
            ColorContrast.bestOnColor(primaryBtnBg, colorScheme.onPrimary, colorScheme.onSurface, textFloor)
        }
        val tonalBtnBg = colorScheme.secondaryContainer
        val tonalBtnFg = if (isGloss) {
            ColorContrast.bestOnGlossedColor(
                base = tonalBtnBg,
                highlight = glossHighlight,
                preferred = colorScheme.onSecondaryContainer,
                alternate = colorScheme.onSurface,
                minRatio = textFloor,
            )
        } else {
            ColorContrast.bestOnColor(tonalBtnBg, colorScheme.onSecondaryContainer, colorScheme.onSurface, textFloor)
        }
        val rawOutlinedBtnBorder = if (look.card == CardStyle.CAP || look.card == CardStyle.CHAMFER) {
            colorScheme.primary
        } else {
            colorScheme.outline
        }
        val outlinedBtnSurfaces = if (isFrosted) {
            val frostedButtonTint = ColorContrast.resolveLiquidGlassTint(
                baseTint = withPaletteOverlay(colorScheme.surfaceContainerHigh),
                alpha = ColorContrast.LIQUID_GLASS_OUTLINED_BUTTON_ALPHA,
                highlight = extra.specularHighlight,
                isLight = extra.isLight,
                refractionStrength = ColorContrast.LIQUID_GLASS_OUTLINED_BUTTON_REFRACTION,
            )
            listOf(cardContrastSurface) + ColorContrast.liquidGlassCompositeEnvelope(
                tint = frostedButtonTint,
                highlight = extra.specularHighlight,
                isLight = extra.isLight,
                refractionStrength = ColorContrast.LIQUID_GLASS_OUTLINED_BUTTON_REFRACTION,
            )
        } else {
            listOf(cardContrastSurface)
        }
        val outlinedBtnBorder = when {
            isFrosted -> ColorContrast.ensureMinContrastAgainstAll(
                rawOutlinedBtnBorder,
                outlinedBtnSurfaces,
                chromeFloor,
            )

            isGloss -> ColorContrast.ensureMinContrastAgainstBoth(
                rawOutlinedBtnBorder,
                cardContrastSurface,
                glossCardSurface,
                chromeFloor,
            )

            else -> ColorContrast.ensureMinContrast(
                rawOutlinedBtnBorder,
                cardContrastSurface,
                chromeFloor,
            )
        }
        val outlinedBtnFg = when {
            isFrosted -> ColorContrast.ensureMinContrastAgainstAll(
                colorScheme.primary,
                outlinedBtnSurfaces,
                textFloor,
            )

            isGloss -> ColorContrast.ensureMinContrastAgainstBoth(
                colorScheme.primary,
                cardContrastSurface,
                glossCardSurface,
                textFloor,
            )

            else -> ColorContrast.ensureMinContrast(
                colorScheme.primary,
                cardContrastSurface,
                textFloor,
            )
        }
        val textBtnFg = when {
            isFrosted -> ColorContrast.ensureMinContrastAgainstAll(
                colorScheme.primary,
                frostedCardEnvelope,
                textFloor,
            )

            isGloss -> ColorContrast.ensureMinContrastAgainstAll(
                colorScheme.primary,
                listOf(
                    cardContrastSurface,
                    glossCardSurface,
                    colorScheme.surface,
                    ColorContrast.aeroGlossCompositedSurface(colorScheme.surface, glossHighlight),
                ),
                textFloor,
            )

            else -> ColorContrast.ensureMinContrast(
                colorScheme.primary,
                cardContrastSurface,
                textFloor,
            )
        }

        // Liquid Glass shell chrome translucent + damped AGSL contrast envelope
        val liquidGlassChromeBaseTint = withPaletteOverlay(colorScheme.surfaceContainerHigh)
        val liquidGlassChromeEnvelope = buildList {
            add(colorScheme.surfaceContainerHigh.copy(alpha = 1f))
            if (isFrosted) {
                addAll(frostedCardEnvelope)
                val sectionTint = ColorContrast.resolveLiquidGlassTint(
                    baseTint = liquidGlassChromeBaseTint,
                    alpha = 0.78f,
                    highlight = extra.specularHighlight,
                    isLight = extra.isLight,
                    refractionStrength = 0.85f,
                )
                val sectionEnvelope = ColorContrast.liquidGlassCompositeEnvelope(
                    tint = sectionTint,
                    highlight = extra.specularHighlight,
                    isLight = extra.isLight,
                    refractionStrength = 0.85f,
                )
                addAll(sectionEnvelope)
                val insetOverlay = resolveFrostedInsetContainerColor(
                    colorScheme = colorScheme,
                    isLight = extra.isLight,
                )
                addAll(sectionEnvelope.map { ColorContrast.compositeOver(insetOverlay, it) })
                addAll(frostedCardEnvelope.map { ColorContrast.compositeOver(insetOverlay, it) })
            }
            val railTint = ColorContrast.resolveLiquidGlassTint(
                baseTint = liquidGlassChromeBaseTint,
                alpha = ColorContrast.LIQUID_GLASS_RAIL_ALPHA,
                highlight = extra.specularHighlight,
                isLight = extra.isLight,
                refractionStrength = ColorContrast.LIQUID_GLASS_RAIL_REFRACTION,
            )
            addAll(
                ColorContrast.liquidGlassCompositeEnvelope(
                    tint = railTint,
                    highlight = extra.specularHighlight,
                    isLight = extra.isLight,
                    refractionStrength = ColorContrast.LIQUID_GLASS_RAIL_REFRACTION,
                ),
            )
            val topBarTint = ColorContrast.resolveLiquidGlassTint(
                baseTint = liquidGlassChromeBaseTint,
                alpha = ColorContrast.LIQUID_GLASS_TOPBAR_ALPHA,
                highlight = extra.specularHighlight,
                isLight = extra.isLight,
                refractionStrength = ColorContrast.LIQUID_GLASS_TOPBAR_REFRACTION,
            )
            addAll(
                ColorContrast.liquidGlassCompositeEnvelope(
                    tint = topBarTint,
                    highlight = extra.specularHighlight,
                    isLight = extra.isLight,
                    refractionStrength = ColorContrast.LIQUID_GLASS_TOPBAR_REFRACTION,
                ),
            )
            val dockTint = ColorContrast.resolveLiquidGlassTint(
                baseTint = liquidGlassChromeBaseTint,
                alpha = ColorContrast.LIQUID_GLASS_DOCK_ALPHA,
                highlight = extra.specularHighlight,
                isLight = extra.isLight,
                refractionStrength = ColorContrast.LIQUID_GLASS_DOCK_REFRACTION,
            )
            addAll(
                ColorContrast.liquidGlassCompositeEnvelope(
                    tint = dockTint,
                    highlight = extra.specularHighlight,
                    isLight = extra.isLight,
                    refractionStrength = ColorContrast.LIQUID_GLASS_DOCK_REFRACTION,
                ),
            )
        }
        val liquidGlassForeground = ColorContrast.ensureMinContrastAgainstAll(
            colorScheme.onSurface,
            liquidGlassChromeEnvelope,
            ColorContrast.WCAG_AA_TEXT,
        )
        val liquidGlassSecondaryForeground = ColorContrast.ensureMinContrastAgainstAll(
            colorScheme.onSurfaceVariant,
            liquidGlassChromeEnvelope,
            ColorContrast.WCAG_AA_TEXT,
        )
        val liquidGlassAccentForeground = ColorContrast.ensureMinContrastAgainstAll(
            colorScheme.primary,
            liquidGlassChromeEnvelope,
            ColorContrast.WCAG_AA_TEXT,
        )
        val liquidGlassRimBorder = ColorContrast.ensureMinContrastAgainstAll(
            colorScheme.outlineVariant,
            liquidGlassChromeEnvelope,
            ColorContrast.WCAG_AA_CHROME,
        )
        val liquidGlassActivePillBorder = ColorContrast.ensureMinContrast(
            colorScheme.outlineVariant,
            colorScheme.primaryContainer.copy(alpha = 1f),
            ColorContrast.WCAG_AA_CHROME,
        )

        // Chip / segmented colors (WCAG 2.2 AA verified, including peak gloss compositing on GLOSS skins)
        val chipActiveBg = colorScheme.primary
        val chipActiveFg = if (isGloss) {
            ColorContrast.bestOnGlossedColor(
                base = chipActiveBg,
                highlight = glossHighlight,
                preferred = colorScheme.onPrimary,
                alternate = colorScheme.onSurface,
                minRatio = textFloor,
            )
        } else {
            ColorContrast.bestOnColor(chipActiveBg, colorScheme.onPrimary, colorScheme.onSurface, textFloor)
        }
        val chipInactiveBg = when (look.card) {
            CardStyle.CAP -> colorScheme.surfaceContainerHigh
            CardStyle.BOX -> if (!layout.uppercaseHeaders) colorScheme.surfaceContainerHigh else colorScheme.background
            CardStyle.CRT -> colorScheme.background
            else -> colorScheme.surfaceContainerHigh
        }
        val frostedChipInactiveEnvelope = if (isFrosted) {
            val overlaidChipBg = withPaletteOverlay(chipInactiveBg)
            val frostedChipTint = ColorContrast.resolveLiquidGlassTint(
                baseTint = overlaidChipBg,
                alpha = 0.76f,
                highlight = extra.specularHighlight,
                isLight = extra.isLight,
                refractionStrength = ColorContrast.LIQUID_GLASS_CARD_REFRACTION,
            )
            val frostedCompactChipTint = ColorContrast.resolveLiquidGlassTint(
                baseTint = overlaidChipBg,
                alpha = 0.74f,
                highlight = extra.specularHighlight,
                isLight = extra.isLight,
                refractionStrength = 0.80f,
            )
            listOf(chipInactiveBg) + frostedCardEnvelope + ColorContrast.liquidGlassCompositeEnvelope(
                tint = frostedChipTint,
                highlight = extra.specularHighlight,
                isLight = extra.isLight,
                refractionStrength = ColorContrast.LIQUID_GLASS_CARD_REFRACTION,
            ) + ColorContrast.liquidGlassCompositeEnvelope(
                tint = frostedCompactChipTint,
                highlight = extra.specularHighlight,
                isLight = extra.isLight,
                refractionStrength = 0.80f,
            )
        } else {
            emptyList()
        }
        val chipInactiveFg = when {
            isFrosted -> ColorContrast.ensureMinContrastAgainstAll(
                colorScheme.onSurface,
                frostedChipInactiveEnvelope,
                textFloor,
            )

            isGloss -> ColorContrast.bestOnGlossedColor(
                base = chipInactiveBg,
                highlight = glossHighlight,
                preferred = colorScheme.onSurface,
                alternate = colorScheme.onBackground,
                minRatio = textFloor,
            )

            else -> ColorContrast.ensureMinContrast(
                colorScheme.onSurface,
                chipInactiveBg,
                textFloor,
            )
        }
        val rawChipBorder = if (look.card == CardStyle.CAP || look.card == CardStyle.CHAMFER) {
            colorScheme.primary
        } else {
            colorScheme.outlineVariant
        }
        val chipBorderColor = when {
            isFrosted -> ColorContrast.ensureMinContrastAgainstAll(
                rawChipBorder,
                frostedChipInactiveEnvelope,
                chromeFloor,
            )

            isGloss -> ColorContrast.ensureMinContrastAgainstBoth(
                rawChipBorder,
                chipInactiveBg,
                ColorContrast.aeroGlossCompositedSurface(chipInactiveBg, glossHighlight),
                chromeFloor,
            )

            else -> ColorContrast.ensureMinContrast(
                rawChipBorder,
                chipInactiveBg,
                chromeFloor,
            )
        }

        val segActiveBg = when (look.seg) {
            SegStyle.FILL -> colorScheme.primary
            SegStyle.PIVOT, SegStyle.TEXT -> Color.Transparent
        }
        val segActiveFg = when (look.seg) {
            SegStyle.FILL -> if (isFrosted) {
                val segActiveEnvelope = ColorContrast.frostedControlCompositeEnvelope(
                    baseSurface = segActiveBg,
                    alpha = ColorContrast.LIQUID_GLASS_SEGMENTED_ACTIVE_ALPHA,
                    highlight = extra.specularHighlight,
                    isLight = ColorContrast.isLightSurface(segActiveBg),
                    refractionStrength = ColorContrast.LIQUID_GLASS_SEGMENTED_REFRACTION,
                    overlayColor = paletteOverlayColor,
                    overlayOpacity = paletteOverlayOpacity,
                    overlayBlendMode = paletteOverlayBlendMode,
                )
                ColorContrast.ensureMinContrastAgainstAll(
                    chipActiveFg,
                    segActiveEnvelope,
                    ColorContrast.WCAG_AA_TEXT,
                )
            } else {
                chipActiveFg
            }

            SegStyle.PIVOT, SegStyle.TEXT -> when {
                isFrosted -> ColorContrast.ensureMinContrastAgainstAll(
                    colorScheme.primary,
                    listOf(colorScheme.surface) + frostedCardEnvelope,
                    ColorContrast.WCAG_AA_TEXT,
                )

                isGloss -> ColorContrast.ensureMinContrastAgainstBoth(
                    colorScheme.primary,
                    colorScheme.surface,
                    ColorContrast.aeroGlossCompositedSurface(colorScheme.surface, glossHighlight),
                    ColorContrast.WCAG_AA_TEXT,
                )

                else -> ColorContrast.ensureMinContrast(
                    colorScheme.primary,
                    colorScheme.surface,
                    ColorContrast.WCAG_AA_TEXT,
                )
            }
        }
        val segInactiveBg = when (look.seg) {
            SegStyle.FILL -> colorScheme.surfaceContainerLow
            SegStyle.PIVOT, SegStyle.TEXT -> Color.Transparent
        }
        val segInactiveRefBg = if (segInactiveBg == Color.Transparent) colorScheme.surface else segInactiveBg
        val segInactiveFg = when {
            isFrosted -> {
                val segInactiveEnvelope = ColorContrast.frostedControlCompositeEnvelope(
                    baseSurface = segInactiveRefBg,
                    alpha = ColorContrast.LIQUID_GLASS_SEGMENTED_INACTIVE_ALPHA,
                    highlight = extra.specularHighlight,
                    isLight = extra.isLight,
                    refractionStrength = ColorContrast.LIQUID_GLASS_SEGMENTED_REFRACTION,
                    overlayColor = paletteOverlayColor,
                    overlayOpacity = paletteOverlayOpacity,
                    overlayBlendMode = paletteOverlayBlendMode,
                ) + ColorContrast.frostedControlCompositeEnvelope(
                    baseSurface = segInactiveRefBg,
                    alpha = ColorContrast.LIQUID_GLASS_SEGMENTED_INACTIVE_ALPHA,
                    highlight = extra.specularHighlight,
                    isLight = extra.isLight,
                    refractionStrength = ColorContrast.LIQUID_GLASS_CARD_REFRACTION,
                    overlayColor = paletteOverlayColor,
                    overlayOpacity = paletteOverlayOpacity,
                    overlayBlendMode = paletteOverlayBlendMode,
                ) + frostedCardEnvelope
                ColorContrast.ensureMinContrastAgainstAll(
                    colorScheme.onSurfaceVariant,
                    segInactiveEnvelope,
                    ColorContrast.WCAG_AA_TEXT,
                )
            }

            isGloss -> ColorContrast.ensureMinContrastAgainstBoth(
                colorScheme.onSurfaceVariant,
                segInactiveRefBg,
                ColorContrast.aeroGlossCompositedSurface(segInactiveRefBg, glossHighlight),
                ColorContrast.WCAG_AA_TEXT,
            )

            else -> ColorContrast.ensureMinContrast(
                colorScheme.onSurfaceVariant,
                segInactiveRefBg,
                ColorContrast.WCAG_AA_TEXT,
            )
        }

        // Input field tokens
        val inputContainer = when (look.card) {
            CardStyle.CAP -> colorScheme.surfaceContainerLow
            CardStyle.BOX -> if (!layout.uppercaseHeaders) colorScheme.surfaceContainerLow else colorScheme.background
            CardStyle.CRT -> colorScheme.background
            CardStyle.TONAL -> colorScheme.surfaceContainerHighest
            else -> colorScheme.surfaceContainerLowest
        }
        val inputFrostedEnvelope = if (isFrosted) {
            ColorContrast.frostedControlCompositeEnvelope(
                baseSurface = inputContainer,
                alpha = ColorContrast.LIQUID_GLASS_INPUT_ALPHA,
                highlight = extra.specularHighlight,
                isLight = extra.isLight,
                refractionStrength = ColorContrast.LIQUID_GLASS_INPUT_REFRACTION,
                overlayColor = paletteOverlayColor,
                overlayOpacity = paletteOverlayOpacity,
                overlayBlendMode = paletteOverlayBlendMode,
            ) + frostedCardEnvelope
        } else {
            emptyList()
        }
        val rawInputUnfocusedBorder = if (look.card == CardStyle.CAP) colorScheme.primary else colorScheme.outlineVariant
        val inputFocusedBorder = if (isFrosted) {
            ColorContrast.ensureMinContrastAgainstAll(
                colorScheme.primary,
                inputFrostedEnvelope,
                chromeFloor,
            )
        } else {
            ColorContrast.ensureMinContrast(
                colorScheme.primary,
                inputContainer,
                chromeFloor,
            )
        }
        val inputUnfocusedBorder = if (isFrosted) {
            ColorContrast.ensureMinContrastAgainstAll(
                rawInputUnfocusedBorder,
                inputFrostedEnvelope,
                chromeFloor,
            )
        } else {
            ColorContrast.ensureMinContrast(
                rawInputUnfocusedBorder,
                inputContainer,
                chromeFloor,
            )
        }
        val inputTextColor = if (isFrosted) {
            ColorContrast.ensureMinContrastAgainstAll(
                colorScheme.onSurface,
                inputFrostedEnvelope,
                textFloor,
            )
        } else {
            ColorContrast.ensureMinContrast(
                colorScheme.onSurface,
                inputContainer,
                textFloor,
            )
        }
        val inputPlaceholderColor = if (isFrosted) {
            ColorContrast.ensureMinContrastAgainstAll(
                colorScheme.onSurfaceVariant,
                inputFrostedEnvelope,
                textFloor,
            )
        } else {
            ColorContrast.ensureMinContrast(
                colorScheme.onSurfaceVariant,
                inputContainer,
                textFloor,
            )
        }
        val inputFocusedLabelColor = if (isFrosted) {
            ColorContrast.ensureMinContrastAgainstAll(
                colorScheme.primary,
                inputFrostedEnvelope,
                textFloor,
            )
        } else {
            ColorContrast.ensureMinContrast(
                colorScheme.primary,
                inputContainer,
                textFloor,
            )
        }
        val inputSupportingTextColor = if (isFrosted) {
            ColorContrast.ensureMinContrastAgainstAll(
                colorScheme.onSurfaceVariant,
                inputFrostedEnvelope,
                textFloor,
            )
        } else {
            ColorContrast.ensureMinContrast(
                colorScheme.onSurfaceVariant,
                inputContainer,
                textFloor,
            )
        }

        // Control indicator tokens (Switch / Checkbox / Radio / Slider)
        val controlTrackOn = if (isFrosted) {
            ColorContrast.ensureMinContrastAgainstAll(
                colorScheme.primary,
                frostedCardEnvelope,
                chromeFloor,
            )
        } else {
            colorScheme.primary
        }
        val controlTrackOff = colorScheme.surfaceContainerHighest
        val controlThumbOn = ColorContrast.bestOnColor(
            controlTrackOn,
            colorScheme.onPrimary,
            colorScheme.background,
            textFloor,
        )
        val controlThumbOff = ColorContrast.bestOnColor(
            controlTrackOff,
            colorScheme.onSurface,
            colorScheme.onSurfaceVariant,
            textFloor,
        )
        val controlBorder = if (isFrosted) {
            ColorContrast.ensureMinContrastAgainstAll(
                colorScheme.outline,
                frostedCardEnvelope,
                chromeFloor,
            )
        } else {
            ColorContrast.ensureMinContrast(
                colorScheme.outline,
                cardContrastSurface,
                chromeFloor,
            )
        }
        // Focus indicator tokens (WCAG 2.2 SC 2.4.7 / SC 1.4.11 / Techniques G195 & C40)
        val (focusRingColor, focusRingHaloColor) = resolveFocusRingPair(
            preferred = colorScheme.primary,
            cardSurface = cardContrastSurface,
            panelSurface = panelSurface,
            headerBackground = headerBg,
            minRatio = chromeFloor,
        )

        val densityTokens = densityTokensFor(layout, compactDensityEnabled = compactDensityEnabled)
        val rawBlur = paletteEffects?.blur
        val paletteBlurEnabled = !highContrast && rawBlur != null && rawBlur.enabled && rawBlur.radius > 0f
        val paletteBlurRadius = if (paletteBlurEnabled) rawBlur.radius.coerceAtLeast(0f) else 0f

        val controlBorderWidth = layout.borderWidth.coerceAtLeast(if (highContrast) 2.dp else 1.dp)
        val isBrutalist = chromeProfile == ChromeProfile.BRUTALIST
        val usesWireframeHud = usesWireframeHudChrome(layout)
        val hudChipActiveBorderWidth = hudChipActiveBorderWidthFor(layout, controlBorderWidth)
        val hudChipInactiveAlpha = when {
            isBrutalist || highContrast -> 1.0f
            look.card == CardStyle.CAP -> lcarsTokens.hudChipInactiveAlpha
            else -> 0.88f
        }
        val hudChipLabelFontFamily = if (isBrutalist) layout.monoFontFamily else layout.bodyFontFamily
        val hudChipLabelLetterSpacing = when {
            isBrutalist -> layout.headerLetterSpacing.em
            layout.uppercaseHeaders -> 0.9.sp
            else -> 0.sp
        }
        val isCyberpunkOrWireframeHud = usesWireframeHud || layout.navChrome == NavChrome.CYBERPUNK
        val hudOverlayBorderWidth = if (usesWireframeHud || highContrast) controlBorderWidth else 1.5.dp
        val hudOverlaySurfaceAlpha = if (isBrutalist || highContrast) 1.0f else HUD_OVERLAY_SURFACE_ALPHA
        val hudBannerSurfaceAlpha = if (isBrutalist || highContrast) 1.0f else HUD_OVERLAY_SURFACE_ALPHA
        val hudMacroStripSurfaceAlpha = if (isBrutalist || highContrast) 1.0f else HUD_OVERLAY_SURFACE_ALPHA
        val hudBorderSurfaces = listOf(
            cardContrastSurface,
            panelSurface,
            colorScheme.surfaceContainer,
            colorScheme.background,
        )
        val hudBannerBorderAlpha = if (isBrutalist || isCyberpunkOrWireframeHud || highContrast) {
            1.0f
        } else {
            ColorContrast.resolveInteractiveBorderColor(
                borderColor = colorScheme.outlineVariant.copy(alpha = 0.85f),
                backgrounds = hudBorderSurfaces,
                minRatio = chromeFloor,
            ).alpha
        }
        val hudOverlayBorderAlpha = if (isBrutalist || isCyberpunkOrWireframeHud || highContrast) {
            1.0f
        } else {
            ColorContrast.resolveInteractiveBorderColor(
                borderColor = colorScheme.outlineVariant.copy(alpha = 0.55f),
                backgrounds = hudBorderSurfaces,
                minRatio = chromeFloor,
            ).alpha
        }
        val statusDotShape = if (layout.cornerProfile == CornerProfile.SHARP) RectangleShape else CircleShape
        val hudStatusIndicatorShape = hudStatusIndicatorShapeFor(layout)
        val swatchShape = swatchShapeFor(layout)

        return ResolvedLook(
            look = look,
            layoutKey = layout.key,
            navChrome = layout.navChrome,
            cardShape = cardShape,
            tileShape = tileShape,
            panelShape = panelShape,
            feedShape = feedShape,
            cardSurface = cardSurface,
            cardContrastSurface = cardContrastSurface,
            tileSurface = tileSurface,
            sectionSurface = sectionSurface,
            panelSurface = panelSurface,
            viewportOverlaySurface = viewportOverlaySurface,
            cardContentColor = cardContentColor,
            cardBorder = cardBorder,
            panelBorder = panelBorder,
            viewportOverlayBorder = viewportOverlayBorder,
            cardAccentBarWidth = cardAccentBarWidth,
            cardAccentBarColor = cardAccentBarColor,
            cardAccentOutlineWidth = cardAccentOutlineWidth,
            cardAccentOutlineColor = cardAccentOutlineColor,
            cardTopRuleWidth = cardTopRuleWidth,
            cardBottomRuleWidth = cardBottomRuleWidth,
            cardTonalElevation = cardTonalElevation,
            cardShadowElevation = cardShadowElevation,
            shadowPolicy = shadowPolicy,
            elevatedChrome = elevatedChrome,
            flatOverlayChrome = flatOverlayChrome,
            surfaceTreatment = surfaceTreatment,
            chromeProfile = chromeProfile,
            headerBackground = headerBg,
            headerForeground = headerFg,
            headerDividerColor = headerDividerColor,
            buttonShape = buttonShape,
            badgeShape = badgeShape,
            chipShape = badgeShape,
            inputShape = inputShape,
            segShape = segShape,
            navIndicatorShape = navIndicatorShapeFor(layout),
            recessedSurface = colorScheme.surfaceDim,
            highlightedSurface = colorScheme.surfaceBright,
            primaryButtonContainer = primaryBtnBg,
            primaryButtonContent = primaryBtnFg,
            tonalButtonContainer = tonalBtnBg,
            tonalButtonContent = tonalBtnFg,
            outlinedButtonBorder = outlinedBtnBorder,
            outlinedButtonContent = outlinedBtnFg,
            textButtonContent = textBtnFg,
            chipActiveContainer = chipActiveBg,
            chipActiveContent = chipActiveFg,
            chipInactiveContainer = chipInactiveBg,
            chipInactiveContent = chipInactiveFg,
            chipBorderColor = chipBorderColor,
            segActiveContainer = segActiveBg,
            segActiveContent = segActiveFg,
            segInactiveContainer = segInactiveBg,
            segInactiveContent = segInactiveFg,
            inputContainer = inputContainer,
            inputFocusedBorder = inputFocusedBorder,
            inputUnfocusedBorder = inputUnfocusedBorder,
            inputTextColor = inputTextColor,
            inputPlaceholderColor = inputPlaceholderColor,
            inputFocusedLabelColor = inputFocusedLabelColor,
            inputSupportingTextColor = inputSupportingTextColor,
            controlTrackOn = controlTrackOn,
            controlTrackOff = controlTrackOff,
            controlThumbOn = controlThumbOn,
            controlThumbOff = controlThumbOff,
            controlBorder = controlBorder,
            controlTrackShape = controlTrackShapeFor(layout),
            progressTrackShape = trackShapeFor(layout),
            controlThumbShape = controlThumbShapeFor(layout),
            checkboxShape = checkboxShapeFor(layout),
            radioShape = radioShapeFor(layout),
            sliderTrackStyle = sliderTrackStyleFor(layout),
            controlProfile = controlProfileFor(layout),
            retroControlBevel = retroControlBevelFor(layout),
            focusRingColor = focusRingColor,
            focusRingHaloColor = focusRingHaloColor,
            focusRingStyle = focusRingStyleFor(layout),
            focusRingExtraInset = focusRingExtraInsetFor(layout),
            liquidGlassForeground = liquidGlassForeground,
            liquidGlassSecondaryForeground = liquidGlassSecondaryForeground,
            liquidGlassAccentForeground = liquidGlassAccentForeground,
            liquidGlassRimBorder = liquidGlassRimBorder,
            liquidGlassActivePillBorder = liquidGlassActivePillBorder,
            avatarClipShape = avatarClipShapeFor(layout),
            loginHeaderStyle = loginHeaderStyleFor(layout),
            previewCardChrome = previewCardChromeFor(layout),
            presetGroupHeaderIndicator = presetGroupHeaderIndicatorFor(layout),
            toolPanelChrome = toolPanelChromeFor(layout),
            hudChipChrome = hudChipChromeFor(layout),
            sectionTitleChrome = sectionTitleChromeFor(layout),
            worldChatChrome = worldChatChromeFor(layout.navChrome),
            radarChrome = radarChromeProfileFor(layout.navChrome),
            radialHudStyle = radialHudStyleFor(layout.navChrome),
            spacingUnit = layout.spacingUnit,
            listSpacing = densityTokens.listSpacing,
            cardStackSpacing = cardStackSpacingFor(layout),
            densityTokens = densityTokens,
            chipsEnabled = look.chips,
            cornerProfile = layout.cornerProfile,
            densityProfile = layout.densityProfile,
            motionProfile = layout.motionProfile,
            controlBorderWidth = controlBorderWidth,
            hudChipActiveBorderWidth = hudChipActiveBorderWidth,
            hudChipInactiveAlpha = hudChipInactiveAlpha,
            hudChipLabelFontFamily = hudChipLabelFontFamily,
            hudChipLabelLetterSpacing = hudChipLabelLetterSpacing,
            hudOverlayBorderWidth = hudOverlayBorderWidth,
            hudOverlaySurfaceAlpha = hudOverlaySurfaceAlpha,
            hudBannerSurfaceAlpha = hudBannerSurfaceAlpha,
            hudMacroStripSurfaceAlpha = hudMacroStripSurfaceAlpha,
            hudBannerBorderAlpha = hudBannerBorderAlpha,
            hudOverlayBorderAlpha = hudOverlayBorderAlpha,
            statusDotShape = statusDotShape,
            hudStatusIndicatorShape = hudStatusIndicatorShape,
            swatchShape = swatchShape,
            uppercaseLabels = layout.uppercaseHeaders,
            headerLetterSpacing = layout.headerLetterSpacing,
            segmentedDividerAlpha = segmentedDividerAlphaFor(layout),
            bodyFontFamily = layout.bodyFontFamily,
            monoFontFamily = layout.monoFontFamily,
            measure = look.measure,
            paletteBlurEnabled = paletteBlurEnabled,
            paletteBlurRadius = paletteBlurRadius,
            paletteOverlayEnabled = paletteOverlayEnabled,
            paletteOverlayColor = paletteOverlayColor,
            paletteOverlayOpacity = paletteOverlayOpacity,
            paletteOverlayBlendMode = paletteOverlayBlendMode,
            isLight = extra.isLight,
            highContrast = highContrast,
            textFloor = textFloor,
            chromeFloor = chromeFloor,
            specularHighlight = extra.specularHighlight,
            lcars = lcarsTokens,
            desktopAdaptation = resolvedDesktopAdaptation,
            floaterChromeStates = floaterChromeStates,
        )
    }

    /**
     * Resolves a WCAG 2.2 Technique G195 / C40 two-color focus indicator pair
     * (`focusRingColor`, `focusRingHaloColor`) such that:
     * 1. `focusRingColor` meets `>= 3.0:1` ([ColorContrast.WCAG_AA_CHROME]) against [cardSurface]
     *    (and against [panelSurface] and [headerBackground] whenever a single color can satisfy all three).
     * 2. `focusRingHaloColor` meets `>= 3.0:1` against `focusRingColor`.
     * 3. For every surface in `[cardSurface, panelSurface, headerBackground]`, the two-color
     *    indicator guarantees `max(contrast(ring, bg), contrast(halo, bg)) >= 3.0:1`.
     */
    private fun resolveFocusRingPair(
        preferred: Color,
        cardSurface: Color,
        panelSurface: Color,
        headerBackground: Color,
        minRatio: Double = ColorContrast.WCAG_AA_CHROME,
    ): Pair<Color, Color> {
        val surfaces = listOf(cardSurface, panelSurface, headerBackground).map { it.copy(alpha = 1f) }
        val allSatisfied = ColorContrast.ensureMinContrastAgainstAll(preferred, surfaces, minRatio)
        var ring = if (surfaces.all { ColorContrast.contrastRatio(allSatisfied, it) >= minRatio }) {
            allSatisfied
        } else {
            // When surfaces span dark + accent/light extremes (e.g. LCARS or Win95 sweep headers),
            // anchor the primary ring on cardSurface with >= max(4.5, minRatio) contrast so it stays vibrant
            // and the contrasting halo guarantees >= minRatio visibility against every surface (C40).
            ColorContrast.ensureMinContrast(preferred, cardSurface, maxOf(ColorContrast.WCAG_AA_TEXT, minRatio))
        }
        var halo = ColorContrast.ensureMinContrast(
            cardSurface,
            ring,
            9.0,
        )
        if (minRatio > ColorContrast.WCAG_AA_CHROME &&
            (
                ColorContrast.contrastRatio(halo, ring) < minRatio ||
                    surfaces.any {
                        maxOf(
                            ColorContrast.contrastRatio(ring, it),
                            ColorContrast.contrastRatio(halo, it),
                        ) < minRatio
                    }
                )
        ) {
            ring = ColorContrast.ensureMinContrast(preferred, cardSurface, ColorContrast.WCAG_HIGH_CONTRAST_TEXT)
            halo = if (ColorContrast.relativeLuminance(ring) > 0.5) ColorContrast.BLACK else ColorContrast.WHITE
        }
        return ring to halo
    }

    /**
     * Resolves the minimum alpha in `[preferredAlpha, 1f]` for translucent floater titlebar action
     * buttons such that [foreground] composited over [background] meets WCAG 2.2 AA [minRatio]
     * (`>= 4.5:1`), keeping [preferredAlpha] (`0.85f`) untouched whenever it already clears the floor.
     */
    private fun resolveActionButtonAlpha(
        foreground: Color,
        background: Color,
        preferredAlpha: Float = 0.85f,
        minRatio: Double = ColorContrast.WCAG_AA_TEXT,
    ): Float {
        val opaqueBg = background.copy(alpha = 1f)
        val opaqueFg = foreground.copy(alpha = 1f)
        val baseAlpha = preferredAlpha.coerceIn(0f, 1f)
        fun compositedContrast(alpha: Float): Double = ColorContrast.contrastRatio(
            ColorContrast.compositeOver(opaqueFg.copy(alpha = alpha), opaqueBg),
            opaqueBg,
        )
        if (compositedContrast(baseAlpha) >= minRatio) {
            return baseAlpha
        }
        var lo = baseAlpha
        var hi = 1f
        repeat(16) {
            val mid = (lo + hi) * 0.5f
            if (compositedContrast(mid) >= minRatio) {
                hi = mid
            } else {
                lo = mid
            }
        }
        return hi
    }

    /** Default fallback [ResolvedLook] for [LocalLinkpointLook] outside [LinkpointTheme]. */
    fun default(): ResolvedLook {
        val palette = Palettes.ALL.first()
        val layout = LayoutPacks.DEFAULT
        val scheme = buildLinkpointColorScheme(palette, layout)
        val extra = buildLinkpointExtraColors(palette, layout)
        return resolve(layout, scheme, extra, palette.effects, palette.desktopAdaptation)
    }
}
