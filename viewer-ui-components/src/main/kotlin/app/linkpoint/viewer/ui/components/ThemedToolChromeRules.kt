package app.linkpoint.viewer.ui.components

import androidx.compose.material3.ColorScheme
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.SectionTitleChromeTokens
import app.linkpoint.viewer.theme.SectionTitleColorRole
import app.linkpoint.viewer.theme.SectionTitleDividerKind
import app.linkpoint.viewer.theme.SectionTitleTypographyRole

/** Resolves the footer divider style for [ThemedToolPanel] and untitled [ThemedBottomSheet]. */
internal fun resolveToolChromeFooterDividerStyle(navChrome: NavChrome): ThemedDividerStyle = if (navChrome == NavChrome.SWISS_GRID) ThemedDividerStyle.SINGLE else ThemedDividerStyle.SUBTLE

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
