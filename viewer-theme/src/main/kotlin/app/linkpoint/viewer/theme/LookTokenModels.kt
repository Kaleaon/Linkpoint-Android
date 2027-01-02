package app.linkpoint.viewer.theme

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.lang.ref.WeakReference

private val contrastExemptBordersLock = Any()
private val contrastExemptBorders = ArrayList<WeakReference<BorderStroke>>()

internal fun markContrastExemptBorder(stroke: BorderStroke): BorderStroke {
    synchronized(contrastExemptBordersLock) {
        contrastExemptBorders.removeAll { it.get() == null }
        contrastExemptBorders.add(WeakReference(stroke))
    }
    return stroke
}

fun isContrastExemptBorder(stroke: BorderStroke): Boolean = synchronized(contrastExemptBordersLock) {
    contrastExemptBorders.any { it.get() === stroke }
}

/**
 * Typed chamfer geometry policy for [LayoutPack] and [ResolvedLook].
 *
 * Distinguishes two-corner asymmetric blade cuts ([LayoutPacks.CYBERPUNK]) from symmetric
 * four-corner cuts (sibling [CardStyle.CHAMFER] packs such as [LayoutPacks.STARGATE]) and
 * non-chamfered packs.
 */
enum class ChamferMode {
    NONE,
    SYMMETRIC_FOUR_CORNER,
    ASYMMETRIC_TWO_CORNER,
}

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
 * Semantic linear and circular progress indicator style driven by
 * [SkinControlProfile.progressStyle].
 */
enum class SkinProgressStyle {
    RETRO_BEVEL,
    MAC_AQUA_GEL,
    SKEUOMORPH_GROOVE,
    SEGMENTED_BLOCKS,
    SEGMENTED_PILLS,
    CHAMFERED_HUD,
    STARGATE_CHEVRONS,
    HAIRLINE_RULE,
    SHARP_BLOCK,
    GLASS_SPECULAR,
    SOFT_ROUNDED,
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
    val progressStyle: SkinProgressStyle,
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
    ART_DECO_DIAMOND,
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
    WIREFRAME_HUD,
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
 * Immutable overlay and tool panel header padding insets resolved exhaustively for every
 * [NavChrome] pack by [LookResolver.overlayHeaderPaddingFor].
 */
@Immutable
data class OverlayHeaderPaddingTokens(
    val start: Dp,
    val end: Dp,
    val top: Dp,
    val bottom: Dp,
) {
    fun toPaddingValues(): PaddingValues = PaddingValues(
        start = start,
        end = end,
        top = top,
        bottom = bottom,
    )
}

/**
 * Exhaustive semantic top divider policy for `ThemedDialog` footers, resolved per [NavChrome]
 * by [LookResolver.dialogFooterChromeFor].
 */
enum class DialogFooterDividerKind {
    NONE,
    EDITORIAL,
    BRUTALIST,
    SWISS_HAIRLINE,
    ART_DECO_RULE,
    CYBERPUNK_RULE,
    STARGATE_RULE,
}

/**
 * Exhaustive semantic background fill policy for `ThemedDialog` footers, resolved per [NavChrome]
 * by [LookResolver.dialogFooterChromeFor].
 */
enum class DialogFooterBackgroundRole {
    SURFACE_DIM_TINT,
    TRANSPARENT,
}

/**
 * Immutable shared dialog footer chrome tokens resolved exhaustively for every [NavChrome] pack
 * by [LookResolver.dialogFooterChromeFor].
 */
@Immutable
data class DialogFooterChromeTokens(
    val dividerKind: DialogFooterDividerKind,
    val backgroundRole: DialogFooterBackgroundRole,
    val horizontalInsetOffset: Dp,
) {
    val showDivider: Boolean
        get() = dividerKind != DialogFooterDividerKind.NONE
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
    STARGATE_TACTICAL_RULE,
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
    ;

    /**
     * Whether this chrome profile enforces opaque wireframe fills, solid borders, and default
     * wireframe container outlines ([BRUTALIST] and [TERMINAL_CRT]).
     */
    val usesWireframeChromePolicy: Boolean
        get() = this == BRUTALIST || this == TERMINAL_CRT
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
        val MIN_TOUCH_TARGET: Dp = GeneratedCanonicalDensityAndBevelTokens.MIN_TOUCH_TARGET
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
    val compactThickness: Dp = if (doubleBevel) thickness / 2f else thickness,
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
    val compactSweepAccentBlockWidth: Dp = 20.dp,
    val compactSweepEndCapWidth: Dp = 14.dp,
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
    val pillInputEndClearance: Dp = 16.dp,
    val sweepDeskBottomCornerDelta: Dp = 8.dp,
    val floaterElbowBadgeMaxCapRadius: Dp = 24.dp,
    val floaterElbowSeparatorWidth: Dp = 2.dp,
    val toolHeaderHorizontalPadding: Dp = 12.dp,
    val toolHeaderVerticalPadding: Dp = 6.dp,
    val hudSurfaceBorderWidth: Dp = 1.5.dp,
    val sliderSegmentGap: Dp = 4.dp,
    val sliderSegmentHeight: Dp = 12.dp,
    val progressCircularStrokeWidth: Dp = 4.dp,
    val progressCircularMinStrokeWidth: Dp = 2.dp,
    val activeTabIndicatorHeight: Dp = 3.dp,
    val desktopBarSweepHeight: Dp = 6.dp,
    val desktopCameraHudSweepHeight: Dp = 4.dp,
    val desktopTaskbarPillCapHeight: Dp = 24.dp,
    val railMergedBadgeHeight: Dp = 20.dp,
    val railMergedBadgeVerticalPadding: Dp = 2.dp,
    val worldTopBarVerticalPadding: Dp = 16.dp,
    val worldBottomBarVerticalPadding: Dp = 2.dp,
    val codeBadgeDefaultVerticalPadding: Dp = 2.dp,
    val worldBadgeBaseTextWidth: Dp = 60.dp,
    val elbowLabelHorizontalPadding: Dp = 6.dp,
    val elbowLabelMeasurementBuffer: Dp = 2.dp,
    val railTwoRowMinHeight: Dp = 44.dp,
    val railTwoRowMinVerticalPadding: Dp = 4.dp,
    val terminatorMaxHeight: Dp = 48.dp,
    val terminatorVerticalPadding: Dp = 3.dp,
    val slimRailMaxWidth: Dp = 88.dp,
    val worldRailGap: Dp = 4.dp,
    val worldTopBarCompactHeight: Dp = 48.dp,
    val worldTopBarHeight: Dp = 50.dp,
    val worldBottomBarHeight: Dp = 52.dp,
    val compactNavActiveIndicatorWidth: Dp = 24.dp,
    val compactNavTabIconSize: Dp = 18.dp,
    val railBaseItemHeight: Dp = 58.dp,
    val railBaseSubItemHeight: Dp = 48.dp,
    val railSubViewExtraFixedHeight: Dp = 8.dp,
    val slimRailItemHorizontalPadding: Dp = 2.dp,
    val wideRailItemHorizontalPadding: Dp = 6.dp,
    val slimRailIconSize: Dp = 13.dp,
    val wideRailIconSize: Dp = 15.dp,
    val railItemCompactVerticalPadding: Dp = 1.dp,
    val railItemMediumVerticalPadding: Dp = 2.dp,
    val railItemExpandedVerticalPadding: Dp = 5.dp,
    val railItemMediumHeightThreshold: Dp = 54.dp,
    val railActiveIndicatorSlimWidth: Dp = 3.dp,
    val railActiveIndicatorWideWidth: Dp = 4.dp,
    val railActiveIndicatorCompactHeight: Dp = 18.dp,
    val railActiveIndicatorExpandedHeight: Dp = 26.dp,
    val slimRailSubViewStartIndent: Dp = 2.dp,
    val subViewBadgeMinSize: Dp = 16.dp,
    val subViewBadgeVerticalPadding: Dp = 1.dp,
    val dualRingSeparatorWidth: Dp = 1.5.dp,
    val hudChipInactiveAlpha: Float = 0.85f,
    val slimRailLabelLetterSpacing: TextUnit = 0.sp,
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
    val panelShape: Shape = RoundedCornerShape(
        topStart = 24.dp,
        topEnd = 10.dp,
        bottomStart = 24.dp,
        bottomEnd = 10.dp,
    ),
    val sheetTopShape: Shape = RoundedCornerShape(
        topStart = 24.dp,
        topEnd = 10.dp,
        bottomStart = 0.dp,
        bottomEnd = 0.dp,
    ),
    val sheetLeadingEdgeShape: Shape = RoundedCornerShape(
        topStart = 24.dp,
        topEnd = 0.dp,
        bottomEnd = 0.dp,
        bottomStart = 10.dp,
    ),
    val inputShape: Shape = RoundedCornerShape(
        topStart = 6.dp,
        bottomStart = 6.dp,
        topEnd = 999.dp,
        bottomEnd = 999.dp,
    ),
    val multilineInputShape: Shape = RoundedCornerShape(
        topStart = 6.dp,
        bottomStart = 6.dp,
        topEnd = 12.dp,
        bottomEnd = 12.dp,
    ),
) {
    /**
     * Total horizontal width required by `LcarsPanelSpine`, combining the vertical spine
     * ([wideSpineWidth]) with the concave elbow sweep bar overhang ([panelSpineSweepBarHeight]).
     */
    val panelSpineTotalWidth: Dp
        get() = wideSpineWidth + panelSpineSweepBarHeight

    /**
     * Resolves the LCARS floater elbow badge shape for [capRadius], clamping to
     * [floaterElbowBadgeMaxCapRadius] and falling back to [RectangleShape] when non-positive.
     */
    fun floaterElbowBadgeShape(capRadius: Dp): Shape {
        val clampedRadius = capRadius.coerceAtMost(floaterElbowBadgeMaxCapRadius)
        return if (clampedRadius <= 0.dp) {
            RectangleShape
        } else {
            RoundedCornerShape(
                topStart = clampedRadius,
                topEnd = 0.dp,
                bottomEnd = 0.dp,
                bottomStart = 0.dp,
            )
        }
    }

    companion object {
        val Default: LcarsChromeTokens = LcarsChromeTokens()
    }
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
    val separatorColor: Color = Color.Unspecified,
    val separatorWidth: Dp = 0.dp,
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
    val isOrbitalHudChrome: Boolean = false,
    val isStargateTacticalFrame: Boolean = false,
    val isMacAquaChrome: Boolean = false,
    val isCyberpunkCornerTicksFrame: Boolean = false,
    val isPipBoyBracketsFrame: Boolean = false,
    val isWinampClassicChrome: Boolean = false,
    val isPspXmbChrome: Boolean = false,
    val isCompactDockChrome: Boolean = false,
    val shadowPolicy: ShadowPolicy,
    val headerStyle: DesktopHeaderStyle = DesktopHeaderStyle.STANDARD,
    val cornerStyle: DesktopCornerStyle = DesktopCornerStyle.ROUNDED,
    val panelRadius: Dp = 10.dp,
    val bottomCornerRadius: Dp = 0.dp,
    val controlRadius: Dp = 8.dp,
    val shape: Shape,
    val titleBarFocusShape: Shape = shape,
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
    val stargateChevronLockColor: Color = Color.Unspecified,
    val stargateTacticalDividerColor: Color = Color.Unspecified,
    val orbitalBeaconColor: Color = Color.Unspecified,
    val useMonospaceTitle: Boolean = false,
    val titleCasing: ScreenHeaderCasing = ScreenHeaderCasing.NONE,
    val titleFontWeight: FontWeight = FontWeight.SemiBold,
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
            !isMacAquaChrome &&
            !isPipBoyBracketsFrame
}

/**
 * Pure, JVM-testable resolved desktop menu bar tokens consuming all 6 fields of
 * [DesktopMenuBarTokens] (`height`, `fontSize`, `letterSpacingEm`, `textTransform`,
 * `dropdownRadius`, `dropdownShadow`) and [DesktopSweepTokens] (`elbowWidth`,
 * `titleCapRadius`, `accentBand`, `showElbowBar`).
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
    val elbowWidth: Dp = 0.dp,
    val titleCapRadius: Dp = 0.dp,
    val titleCapShape: Shape = RectangleShape,
    val accentBand: DesktopAccentBand = DesktopAccentBand.PRIMARY,
    val showElbowBar: Boolean = false,
    val showPipBoyTelemetryRule: Boolean = false,
)

/**
 * Pure, JVM-testable resolved desktop taskbar tokens consuming all 4 fields of
 * [DesktopTaskbarTokens] (`height`, `buttonRadius`, `dockAlignment`, `quickChatBorderRadius`)
 * and [DesktopSweepTokens] (`elbowWidth`, `titleCapRadius`, `accentBand`, `showElbowBar`).
 */
@Immutable
data class ResolvedDesktopTaskbarChrome(
    val height: Dp,
    val buttonRadius: Dp,
    val buttonShape: Shape,
    val dockAlignment: DesktopDockAlignment,
    val quickChatBorderRadius: Dp,
    val quickChatShape: Shape,
    val elbowWidth: Dp = 0.dp,
    val titleCapRadius: Dp = 0.dp,
    val titleCapShape: Shape = RectangleShape,
    val accentBand: DesktopAccentBand = DesktopAccentBand.PRIMARY,
    val showElbowBar: Boolean = false,
    val labelTextTransform: DesktopTextTransform = DesktopTextTransform.NONE,
    val useMonospaceDockLabels: Boolean = true,
    val activeLabelFontWeight: FontWeight = FontWeight.SemiBold,
    val inactiveLabelFontWeight: FontWeight = FontWeight.Normal,
    val showPipBoyTelemetryRule: Boolean = false,
)

/**
 * Pure, JVM-testable resolved desktop camera HUD tokens consuming all 3 fields of
 * [DesktopAdaptationCameraHudTokens] (`panelRadius`, `buttonRadius`, `shadow`) and
 * [DesktopSweepTokens] (`elbowWidth`, `titleCapRadius`, `accentBand`, `showElbowBar`).
 */
@Immutable
data class ResolvedDesktopCameraHudChrome(
    val panelRadius: Dp,
    val panelShape: Shape,
    val buttonRadius: Dp,
    val buttonShape: Shape,
    val shadow: DesktopShadowSpec,
    val shadowElevation: Dp,
    val elbowWidth: Dp = 0.dp,
    val titleCapRadius: Dp = 0.dp,
    val titleCapShape: Shape = RectangleShape,
    val accentBand: DesktopAccentBand = DesktopAccentBand.PRIMARY,
    val showElbowBar: Boolean = false,
)

/**
 * Resolved, clamped palette drop-shadow tokens derived from [PaletteEffects.shadows].
 *
 * Disabled (`enabled = false`, `elevation = 0.dp`, `blurRadius = 0.dp`) whenever the palette
 * omits shadows, disables shadows, or high-contrast mode is active.
 */
@Immutable
data class ResolvedPaletteShadowTokens(
    val enabled: Boolean = false,
    val elevation: Dp = 0.dp,
    val blurRadius: Dp = 0.dp,
    val color: Color = Color.Unspecified,
)

/**
 * Resolved, clamped palette shimmer tokens derived from [PaletteEffects.shimmer].
 *
 * Disabled (`enabled = false`, `intensity = 0f`) whenever the palette omits shimmer,
 * disables shimmer, or high-contrast mode is active.
 */
@Immutable
data class ResolvedPaletteShimmerTokens(
    val enabled: Boolean = false,
    val speed: Float = 0f,
    val intensity: Float = 0f,
    val angleDegrees: Float = 0f,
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
    val rawBorderColor: Color,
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
    val chromeShadowElevation: Dp = cardShadowElevation,
    val overlayShadowElevation: Dp = chromeShadowElevation,
    val shadowPolicy: ShadowPolicy,
    val elevatedChrome: Boolean,
    val flatOverlayChrome: Boolean = false,
    val surfaceTreatment: SurfaceTreatment,
    val chromeProfile: ChromeProfile,
    val usesMacAquaControls: Boolean = false,
    val usesMacAquaFloatingDock: Boolean = false,
    // Header tokens
    val headerBackground: Color,
    val headerForeground: Color,
    val headerDividerColor: Color,
    // Interactive control shapes
    val buttonShape: Shape,
    val badgeShape: Shape,
    val chipShape: Shape,
    val inputShape: Shape,
    val multilineInputShape: Shape = inputShape,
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
    val overlayHeaderPadding: OverlayHeaderPaddingTokens,
    val dialogFooterChrome: DialogFooterChromeTokens,
    val hudChipChrome: HudChipChromeTokens,
    val sectionTitleChrome: SectionTitleChromeTokens,
    val worldChatChrome: WorldChatChromeTokens,
    val radarChrome: RadarChromeProfile,
    val radialHudChrome: RadialHudChromeProfile = resolveRadialHudChromeProfile(NavChrome.BOTTOM_DOCK),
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
    val chipLabelLetterSpacing: TextUnit = hudChipLabelLetterSpacing,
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
    // Effective 2D Compose modal backdrop blur radius (dp), including frosted layout fallback
    val backdropBlurRadiusDp: Float = 0f,
    val paletteOverlayEnabled: Boolean = false,
    val paletteOverlayColor: Color = Color.Unspecified,
    val paletteOverlayOpacity: Float = 0f,
    val paletteOverlayBlendMode: String? = null,
    val paletteShadow: ResolvedPaletteShadowTokens = ResolvedPaletteShadowTokens(),
    val paletteShimmer: ResolvedPaletteShimmerTokens = ResolvedPaletteShimmerTokens(),
    val isLight: Boolean = false,
    val highContrast: Boolean = false,
    val textFloor: Double = ColorContrast.WCAG_AA_TEXT,
    val chromeFloor: Double = ColorContrast.WCAG_AA_CHROME,
    val specularHighlight: Color = Color.White,
    val lcars: LcarsChromeTokens = LcarsChromeTokens(),
    val desktopAdaptation: DesktopAdaptation = DesktopAdaptation.DEFAULT,
    val floaterChromeStates: ResolvedFloaterChromeStates? = null,
    val glossCardSurface: Color = cardContrastSurface,
    val frostedCardEnvelope: List<Color> = emptyList(),
    val aquaPorcelainCardEnvelope: List<Color> = emptyList(),
    // Mac Aqua horizontal pinstripe contrast-verified foreground tokens
    val macAquaPinstripeForeground: Color = Color.Unspecified,
    val macAquaPinstripeSecondaryForeground: Color = Color.Unspecified,
    // Resolved ColorScheme neutral outline tokens for Terminal CRT border normalization
    val neutralOutlineColor: Color = Color.Unspecified,
    val neutralOutlineVariantColor: Color = Color.Unspecified,
) {
    /**
     * Typed chamfer geometry policy derived from [look] and [layoutKey]:
     * [ChamferMode.ASYMMETRIC_TWO_CORNER] for [LayoutPacks.CYBERPUNK],
     * [ChamferMode.SYMMETRIC_FOUR_CORNER] for other [CardStyle.CHAMFER] packs such as
     * [LayoutPacks.STARGATE], and [ChamferMode.NONE] for all other packs.
     */
    val chamferMode: ChamferMode
        get() = when {
            look.card != CardStyle.CHAMFER -> ChamferMode.NONE
            layoutKey == LayoutPacks.CYBERPUNK.key -> ChamferMode.ASYMMETRIC_TWO_CORNER
            else -> ChamferMode.SYMMETRIC_FOUR_CORNER
        }

    /**
     * Treatment-aware card backdrop surfaces for contrast calibration of translucent tinted
     * surfaces (badges, filter chips, and feedback icon boxes) rendered inside themed cards.
     *
     * Always includes [cardContrastSurface], adds [glossCardSurface] when
     * [surfaceTreatment] is [SurfaceTreatment.GLOSS], appends [frostedCardEnvelope] when
     * [surfaceTreatment] is [SurfaceTreatment.FROSTED], and appends [aquaPorcelainCardEnvelope]
     * when [surfaceTreatment] is [SurfaceTreatment.AQUA_PORCELAIN].
     */
    val cardContrastBackdrops: List<Color>
        get() = buildList {
            add(cardContrastSurface)
            when (surfaceTreatment) {
                SurfaceTreatment.GLOSS -> add(glossCardSurface)

                SurfaceTreatment.FROSTED -> addAll(frostedCardEnvelope)

                SurfaceTreatment.AQUA_PORCELAIN -> addAll(aquaPorcelainCardEnvelope)

                SurfaceTreatment.STANDARD,
                SurfaceTreatment.BEVEL,
                -> Unit
            }
        }.distinct()

    /**
     * Resolves the treatment-aware list of opaque contrast backdrop stops for [baseSurface] under
     * this look's [surfaceTreatment].
     *
     * Delegates to [ColorContrast.surfaceContrastBackdrops] so every [SurfaceTreatment] (including
     * [SurfaceTreatment.AQUA_PORCELAIN]) is handled exhaustively without a wildcard `else` branch.
     */
    fun contrastBackdropsFor(
        baseSurface: Color,
        colorScheme: ColorScheme,
        highContrast: Boolean = this.highContrast,
        specularHighlight: Color = this.specularHighlight,
        frostedBackdrops: List<Color> = frostedCardEnvelope,
        extraGlossBackdrops: List<Color> = emptyList(),
        extraAquaPorcelainBackdrops: List<Color> = emptyList(),
    ): List<Color> = ColorContrast.surfaceContrastBackdrops(
        baseSurface = baseSurface,
        surfaceTreatment = surfaceTreatment,
        colorScheme = colorScheme,
        highContrast = highContrast,
        specularHighlight = specularHighlight,
        frostedBackdrops = frostedBackdrops,
        extraGlossBackdrops = extraGlossBackdrops,
        extraAquaPorcelainBackdrops = extraAquaPorcelainBackdrops,
    )

    /**
     * Alias for [cardShadowElevation] for shell/chrome callers that read drop-shadow elevation.
     */
    val cardElevation: Dp
        get() = cardShadowElevation

    /**
     * Press uses flush cards even in stacks whose non-Press rhythm is compact or section spacing.
     * Preserve the caller-specific density token in every other layout, including Rule Rail.
     */
    val compactCardStackSpacing: Dp
        get() = if (layoutKey == LayoutPacks.PRESS.key) cardStackSpacing else densityTokens.compactSpacing

    val sectionCardStackSpacing: Dp
        get() = if (layoutKey == LayoutPacks.PRESS.key) cardStackSpacing else densityTokens.sectionSpacing

    /**
     * Whether this look uses command-prompt terminal chrome (`>` prefixes, wireframe log rows,
     * and monospace chat inputs), shared by `NavChrome.BOTTOM_TERMINAL` and `NavChrome.PIP_BOY`.
     */
    val isCommandPromptChrome: Boolean
        get() = chromeProfile == ChromeProfile.TERMINAL_CRT

    /**
     * Effective [ShadowPolicy] for modal and floating overlay chrome. Flat wireframe
     * `CardStyle.BOX` / `CardStyle.FLAT` packs, sharp zero-elevation Swiss `CardStyle.RULE`
     * packs (e.g. `TERMINAL`, `BRUTALIST`, `METRO`, `SWISS`), and high-contrast rounded
     * `CardStyle.BEVEL` (`SKEUOMORPH`) suppress overlay tonal/drop-shadow elevation to
     * [ShadowPolicy.NONE].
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
     * Whether this look enforces opaque wireframe feedback-card, surface, border, and tinted-badge
     * chrome ([ChromeProfile.BRUTALIST] and [ChromeProfile.TERMINAL_CRT]).
     */
    val usesWireframeChromePolicy: Boolean
        get() = chromeProfile.usesWireframeChromePolicy

    /**
     * Canonical inactive wireframe border color for [colorScheme]: [ColorScheme.primary] for
     * [ChromeProfile.TERMINAL_CRT] and [ColorScheme.outlineVariant] for [ChromeProfile.BRUTALIST]
     * (and non-wireframe profiles).
     */
    fun wireframeInactiveBorderColor(colorScheme: ColorScheme): Color = when (chromeProfile) {
        ChromeProfile.TERMINAL_CRT -> colorScheme.primary

        ChromeProfile.BRUTALIST,
        ChromeProfile.STANDARD,
        -> colorScheme.outlineVariant
    }

    /**
     * Resolves the semantic active/emphasis border width for cards, buttons, badges, swatches,
     * and drop zones. Flat wireframe `CardStyle.BOX` packs (such as `BRUTALIST` and `TERMINAL`)
     * stay locked to [controlBorderWidth] (`1.dp`) to preserve the 1dp wireframe grid, while
     * non-wireframe packs preserve [preferredWidth] (default `2.dp`) without inheriting
     * `NavChrome.TOP_PIVOT`'s `3.dp` HUD chip accent bar width.
     */
    fun emphasisBorderWidth(preferredWidth: Dp = 2.dp): Dp = if (usesWireframeHudChrome) controlBorderWidth else preferredWidth

    private fun isNeutralOutlineColor(candidate: Color): Boolean {
        if (candidate == Color.Transparent || candidate == Color.Unspecified) return false
        val matchesOutline = neutralOutlineColor != Color.Unspecified &&
            (candidate == neutralOutlineColor || (neutralOutlineColor.alpha > 0f && candidate == neutralOutlineColor.copy(alpha = 1f)))
        val matchesOutlineVariant = neutralOutlineVariantColor != Color.Unspecified &&
            (candidate == neutralOutlineVariantColor || (neutralOutlineVariantColor.alpha > 0f && candidate == neutralOutlineVariantColor.copy(alpha = 1f)))
        return matchesOutline || matchesOutlineVariant
    }

    /**
     * Resolves an interactive border [color] against [cardContrastSurface], [panelSurface], an
     * optional [containerColor], and any [extraBackgrounds] (composited over [cardContrastSurface]
     * when translucent), raising translucent alpha or lightness to meet WCAG 2.1 SC 1.4.11
     * (`>= 3.0:1`) unless [enforceContrast] is `false` (for WCAG-exempt disabled states) or
     * [color] is transparent. When [normalizeNeutralOutline] is `true` and [chromeProfile] is
     * [ChromeProfile.TERMINAL_CRT], neutral [neutralOutlineColor] (`ColorScheme.outline`) and
     * [neutralOutlineVariantColor] (`ColorScheme.outlineVariant`) inputs are remapped to
     * [controlBorder] (phosphor `primary`) before contrast clamping. When [clampOpaque] is `true`
     * (default when [containerColor] or [extraBackgrounds] is provided), opaque borders that fall
     * below `3.0:1` are also lightness-clamped.
     */
    fun resolveInteractiveBorderColor(
        color: Color,
        enforceContrast: Boolean = true,
        containerColor: Color? = null,
        extraBackgrounds: List<Color> = emptyList(),
        clampOpaque: Boolean = highContrast || usesWireframeChromePolicy || containerColor != null || extraBackgrounds.isNotEmpty(),
        normalizeNeutralOutline: Boolean = true,
    ): Color {
        val normalizedColor = if (
            usesWireframeChromePolicy &&
            color != Color.Transparent &&
            color != Color.Unspecified &&
            color.alpha > 0f &&
            color.alpha < 1f
        ) {
            color.copy(alpha = 1f)
        } else {
            color
        }
        if (!enforceContrast || normalizedColor == Color.Transparent || normalizedColor == Color.Unspecified) {
            return normalizedColor
        }
        val effectiveColor = if (
            normalizeNeutralOutline &&
            chromeProfile == ChromeProfile.TERMINAL_CRT &&
            isNeutralOutlineColor(normalizedColor)
        ) {
            controlBorder
        } else {
            normalizedColor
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
            borderColor = effectiveColor,
            backgrounds = backgrounds,
            minRatio = minRatio,
            clampOpaque = clampOpaque,
        )
        if (
            resolvedExtras.isNotEmpty() &&
            (clampOpaque || effectiveColor.alpha < 1f) &&
            effectiveColor.alpha > 0f &&
            resolvedExtras.any { bg ->
                ColorContrast.compositedContrastRatio(resolved, bg) < minRatio
            }
        ) {
            return ColorContrast.resolveInteractiveBorderColor(
                borderColor = effectiveColor,
                backgrounds = resolvedExtras,
                minRatio = minRatio,
                clampOpaque = clampOpaque,
            )
        }
        return resolved
    }

    /**
     * Resolves the corner-tick stroke width for a chamfered surface by clamping [baseWidth]
     * to at least [controlBorderWidth] (and at least `2.dp` when [highContrast] is `true`).
     */
    fun cornerTickStrokeWidth(
        baseWidth: Dp = controlBorderWidth,
        highContrast: Boolean = this.highContrast,
    ): Dp {
        val minWidth = if (highContrast) {
            controlBorderWidth.coerceAtLeast(2.dp)
        } else {
            controlBorderWidth
        }
        return baseWidth.coerceAtLeast(minWidth)
    }

    /**
     * Constructs a semantic [BorderStroke] using [controlBorderWidth] (or [width]) and [color], clamping non-[Color.Transparent]
     * widths to >=[controlBorderWidth] when [enforceMinWidth] is `true` and active colors to >=3.0:1 (4.5:1 in [highContrast]) unless [enforceContrast] is `false`.
     */
    fun borderStroke(
        color: Color = controlBorder,
        width: Dp = controlBorderWidth,
        enforceContrast: Boolean = true,
        containerColor: Color? = null,
        extraBackgrounds: List<Color> = emptyList(),
        clampOpaque: Boolean = highContrast || usesWireframeChromePolicy || containerColor != null || extraBackgrounds.isNotEmpty(),
        enforceMinWidth: Boolean = true,
        normalizeNeutralOutline: Boolean = true,
    ): BorderStroke {
        val stroke = BorderStroke(
            if (enforceMinWidth && color != Color.Transparent) width.coerceAtLeast(controlBorderWidth) else width,
            resolveInteractiveBorderColor(
                color = color,
                enforceContrast = enforceContrast,
                containerColor = containerColor,
                extraBackgrounds = extraBackgrounds,
                clampOpaque = clampOpaque,
                normalizeNeutralOutline = normalizeNeutralOutline,
            ),
        )
        return if (!enforceContrast) markContrastExemptBorder(stroke) else stroke
    }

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
            colorScheme = buildLinkpointColorScheme(
                Palettes.ALL.first(),
                LayoutPacks.byKey(layoutKey),
                highContrast = highContrast,
            ),
            isActive = isActive,
            isShaded = isShaded,
            desktopAdaptation = desktopAdaptation,
            paletteOverlayColor = if (paletteOverlayEnabled) paletteOverlayColor else Color.Unspecified,
            paletteOverlayOpacity = if (paletteOverlayEnabled) paletteOverlayOpacity else 0f,
            paletteOverlayBlendMode = if (paletteOverlayEnabled) paletteOverlayBlendMode else null,
            highContrast = highContrast,
        )
}
