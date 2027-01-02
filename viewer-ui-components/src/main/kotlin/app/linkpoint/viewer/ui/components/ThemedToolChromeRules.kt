package app.linkpoint.viewer.ui.components

import androidx.compose.material3.ColorScheme
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import app.linkpoint.viewer.theme.ChromeProfile
import app.linkpoint.viewer.theme.DialogFooterDividerKind
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.SectionTitleChromeTokens
import app.linkpoint.viewer.theme.SectionTitleColorRole
import app.linkpoint.viewer.theme.SectionTitleDividerKind
import app.linkpoint.viewer.theme.SectionTitleTypographyRole

/** Resolved footer divider rendering decision for [ThemedToolPanel] and untitled [ThemedBottomSheet]. */
internal sealed interface ToolChromeFooterDivider {
    data object None : ToolChromeFooterDivider

    data object ArtDecoRule : ToolChromeFooterDivider

    data object StargateRule : ToolChromeFooterDivider

    data class Horizontal(
        val style: ThemedDividerStyle,
    ) : ToolChromeFooterDivider
}

/** Resolves the footer divider style for [ThemedToolPanel] and untitled [ThemedBottomSheet]. */
internal fun resolveToolChromeFooterDividerStyle(navChrome: NavChrome): ThemedDividerStyle = when (navChrome) {
    NavChrome.BOTTOM_EDITORIAL -> ThemedDividerStyle.DOUBLE_EDITORIAL

    NavChrome.SWISS_GRID -> ThemedDividerStyle.SINGLE

    NavChrome.BOTTOM_DOCK,
    NavChrome.BOTTOM_TERMINAL,
    NavChrome.BRUTALIST,
    NavChrome.COMPACT_DOCK,
    NavChrome.CYBERPUNK,
    NavChrome.FRUTIGER_AERO,
    NavChrome.LCARS_SPLIT_FRAME,
    NavChrome.LEFT_RAIL,
    NavChrome.LIQUID_GLASS,
    NavChrome.M3_EXPRESSIVE,
    NavChrome.MAC_AQUA,
    NavChrome.ORBITAL_HUD,
    NavChrome.PIP_BOY,
    NavChrome.PSP_XMB,
    NavChrome.SKEUOMORPH,
    NavChrome.STARGATE_COMMAND,
    NavChrome.TOP_PIVOT,
    NavChrome.WIN95_CLASSIC,
    NavChrome.WINAMP_CLASSIC,
    -> ThemedDividerStyle.SUBTLE
}

/**
 * Resolves whether and how [ThemedToolPanel] should draw a footer divider for [dividerStyle]
 * and [navChrome], honoring [PanelDividerStyle.NONE] instead of falling back to a hairline rule.
 */
internal fun resolveToolPanelFooterDivider(
    dividerStyle: PanelDividerStyle,
    navChrome: NavChrome,
): ToolChromeFooterDivider = when (dividerStyle) {
    PanelDividerStyle.NONE -> ToolChromeFooterDivider.None

    PanelDividerStyle.ART_DECO_RULE -> ToolChromeFooterDivider.ArtDecoRule

    PanelDividerStyle.STARGATE_TACTICAL_RULE -> ToolChromeFooterDivider.StargateRule

    PanelDividerStyle.SINGLE,
    PanelDividerStyle.DOUBLE_EDITORIAL,
    PanelDividerStyle.PIP_BOY_TELEMETRY_RULE,
    -> ToolChromeFooterDivider.Horizontal(resolveToolChromeFooterDividerStyle(navChrome))
}

/**
 * Resolves whether and how an untitled [ThemedBottomSheet] should draw a footer divider for
 * [dividerKind], [chromeProfile], and [navChrome], honoring [DialogFooterDividerKind.NONE] while
 * preserving [NavChrome.LEFT_RAIL] and [ChromeProfile.TERMINAL_CRT] dividers to match
 * [resolveThemedDialogFooterChrome].
 */
internal fun resolveUntitledBottomSheetFooterDivider(
    dividerKind: DialogFooterDividerKind,
    chromeProfile: ChromeProfile,
    navChrome: NavChrome,
): ToolChromeFooterDivider = when {
    dividerKind == DialogFooterDividerKind.ART_DECO_RULE ||
        navChrome == NavChrome.LEFT_RAIL -> ToolChromeFooterDivider.ArtDecoRule

    dividerKind == DialogFooterDividerKind.STARGATE_RULE -> ToolChromeFooterDivider.StargateRule

    dividerKind == DialogFooterDividerKind.NONE &&
        chromeProfile != ChromeProfile.TERMINAL_CRT -> ToolChromeFooterDivider.None

    else -> ToolChromeFooterDivider.Horizontal(resolveToolChromeFooterDividerStyle(navChrome))
}

/** Resolves the divider style for [ThemedSectionTitle] from [LookResolver.sectionTitleChromeFor]. */
fun sectionTitleDividerStyle(navChrome: NavChrome): ThemedDividerStyle? = when (LookResolver.sectionTitleChromeFor(navChrome).dividerKind) {
    SectionTitleDividerKind.DOUBLE_EDITORIAL -> ThemedDividerStyle.DOUBLE_EDITORIAL

    SectionTitleDividerKind.SINGLE -> ThemedDividerStyle.SINGLE

    SectionTitleDividerKind.ART_DECO_RULE,
    SectionTitleDividerKind.STARGATE_TACTICAL_RULE,
    SectionTitleDividerKind.NONE,
    -> null
}

@Immutable
data class SectionTitlePresentation(
    val text: String,
    val textStyle: TextStyle,
)

/** Resolves the theme accent color for [SectionTitleColorRole]. */
fun resolveSectionTitleColor(
    role: SectionTitleColorRole,
    colorScheme: ColorScheme,
): Color = when (role) {
    SectionTitleColorRole.SECONDARY -> colorScheme.secondary
    SectionTitleColorRole.PRIMARY -> colorScheme.primary
}

/**
 * Resolves formatted title text and typography for [ThemedSectionTitle] and [ThemedAccordionSection]
 * from [sectionChrome], [headerLetterSpacing], and [uppercaseHeaders].
 */
fun resolveSectionTitlePresentation(
    title: String,
    sectionChrome: SectionTitleChromeTokens,
    headerLetterSpacing: Float,
    uppercaseHeaders: Boolean,
    defaultStyle: TextStyle,
    metroStyle: TextStyle,
): SectionTitlePresentation = when (sectionChrome.typographyRole) {
    SectionTitleTypographyRole.METRO_LIGHT_LOWERCASE -> SectionTitlePresentation(
        text = title.lowercase(),
        textStyle = metroStyle.copy(
            fontWeight = FontWeight.Light,
            letterSpacing = headerLetterSpacing.sp,
        ),
    )

    SectionTitleTypographyRole.LABEL_LARGE -> SectionTitlePresentation(
        text = if (uppercaseHeaders) title.uppercase() else title,
        textStyle = defaultStyle.copy(
            letterSpacing = headerLetterSpacing.sp,
        ),
    )
}
