package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.linkpoint.viewer.theme.LocalHighContrastEnabled
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.SectionTitleDividerKind
import app.linkpoint.viewer.theme.SectionTitleLeadingIndicator

/**
 * Shared decorative leading indicator renderer for [ThemedSectionTitle] and [ThemedAccordionSection].
 *
 * Preserves existing test tags (`section_title_metro_bar`, `section_title_m3_expressive_pill`,
 * or caller-supplied [testTag] such as `themed_accordion_lcars_pill_cap`) while excluding all
 * decorative chrome from TalkBack via `clearAndSetSemantics {}`.
 */
@Composable
fun SectionTitleLeadingIndicatorChrome(
    indicator: SectionTitleLeadingIndicator,
    color: Color,
    look: ResolvedLook = LocalLinkpointLook.current,
    headerLetterSpacing: Float = look.headerLetterSpacing,
    testTag: String? = null,
) {
    val resolvedTag = testTag ?: when (indicator) {
        SectionTitleLeadingIndicator.STARGATE_CHEVRON -> "section_title_stargate_chevron"
        SectionTitleLeadingIndicator.M3_EXPRESSIVE_PILL -> "section_title_m3_expressive_pill"
        SectionTitleLeadingIndicator.METRO_BAR -> "section_title_metro_bar"
        else -> null
    }
    val decorativeModifier = if (resolvedTag != null) {
        Modifier.testTag(resolvedTag).clearAndSetSemantics {}
    } else {
        Modifier.clearAndSetSemantics {}
    }
    when (indicator) {
        SectionTitleLeadingIndicator.LCARS_PILL_CAP -> {
            val lcars = look.lcars
            LcarsPillCap(
                color = color,
                width = lcars.sectionCapWidth,
                height = lcars.sectionCapHeight,
                shape = lcars.pillShape,
                modifier = decorativeModifier,
            )
        }

        SectionTitleLeadingIndicator.CIRCLE_DOT -> Box(
            Modifier
                .size(width = 8.dp, height = 8.dp)
                .clip(look.hudStatusIndicatorShape)
                .background(color)
                .then(decorativeModifier),
        )

        SectionTitleLeadingIndicator.STARGATE_CHEVRON -> StargateChevronBadge(
            accentColor = color,
            surfaceBackground = LocalThemedSurfaceBackdropColor.current ?: MaterialTheme.colorScheme.surface,
            highContrast = LocalHighContrastEnabled.current || look.highContrast,
            testTag = resolvedTag,
        )

        SectionTitleLeadingIndicator.ART_DECO_DIAMOND -> Text(
            text = "◆",
            style = MaterialTheme.typography.labelSmall,
            color = color,
            modifier = decorativeModifier,
        )

        SectionTitleLeadingIndicator.TERMINAL_PROMPT -> Text(
            text = ">",
            style = MaterialTheme.typography.labelLarge.copy(
                letterSpacing = headerLetterSpacing.sp,
            ),
            color = color,
            modifier = decorativeModifier,
        )

        SectionTitleLeadingIndicator.WINAMP_LED_DOT -> Box(
            Modifier
                .size(6.dp)
                .clip(look.hudStatusIndicatorShape)
                .background(color)
                .then(decorativeModifier),
        )

        SectionTitleLeadingIndicator.M3_EXPRESSIVE_PILL -> Box(
            Modifier
                .size(width = 4.dp, height = 16.dp)
                .clip(look.badgeShape)
                .background(color)
                .then(decorativeModifier),
        )

        SectionTitleLeadingIndicator.CYBERPUNK_CHAMFER -> Box(
            Modifier
                .size(width = 12.dp, height = 8.dp)
                .clip(ChamferedCornerShape(2.dp))
                .background(color)
                .then(decorativeModifier),
        )

        SectionTitleLeadingIndicator.METRO_BAR -> Box(
            Modifier
                .size(width = 3.dp, height = 20.dp)
                .clip(RectangleShape)
                .background(color)
                .then(decorativeModifier),
        )

        SectionTitleLeadingIndicator.NONE -> Unit
    }
}

/** Theme-adapted section divider label inside tool panels and settings screens. */
@Composable
fun ThemedSectionTitle(
    title: String,
    modifier: Modifier = Modifier,
    fillMaxWidth: Boolean = false,
    colorOverride: Color? = null,
) {
    val pack = LocalLinkpointLayout.current
    val look = LocalLinkpointLook.current
    val sectionChrome = look.sectionTitleChrome
    val cs = MaterialTheme.colorScheme
    val titleColor = colorOverride ?: resolveSectionTitleColor(
        role = sectionChrome.titleColorRole,
        colorScheme = cs,
    )
    val presentation = resolveSectionTitlePresentation(
        title = title,
        sectionChrome = sectionChrome,
        headerLetterSpacing = pack.headerLetterSpacing,
        uppercaseHeaders = pack.uppercaseHeaders,
        defaultStyle = MaterialTheme.typography.labelLarge,
        metroStyle = MaterialTheme.typography.titleMedium,
    )
    val hasDivider = sectionChrome.dividerKind != SectionTitleDividerKind.NONE
    Column(
        modifier = modifier
            .then(
                when {
                    fillMaxWidth -> Modifier.fillMaxWidth()
                    hasDivider -> Modifier.width(IntrinsicSize.Max)
                    else -> Modifier
                },
            )
            .semantics(mergeDescendants = true) { heading() },
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(look.densityTokens.listSpacing),
        ) {
            SectionTitleLeadingIndicatorChrome(
                indicator = sectionChrome.leadingIndicator,
                color = titleColor,
                look = look,
                headerLetterSpacing = pack.headerLetterSpacing,
            )
            Text(
                text = presentation.text,
                style = presentation.textStyle,
                color = titleColor,
            )
        }
        when (sectionChrome.dividerKind) {
            SectionTitleDividerKind.ART_DECO_RULE -> {
                Spacer(Modifier.height(LocalLinkpointDensity.current.microSpacing))
                ArtDecoRuleHeaderDivider(
                    metallic = LocalLinkpoint.current.metallic,
                    fallbackAccent = titleColor,
                    showSteppedTicks = true,
                    surfaceBackground = LocalThemedSurfaceBackdropColor.current ?: cs.surface,
                )
            }

            SectionTitleDividerKind.STARGATE_TACTICAL_RULE -> {
                Spacer(Modifier.height(LocalLinkpointDensity.current.microSpacing))
                StargateTacticalRuleDivider(
                    modifier = Modifier.testTag("section_title_stargate_tactical_rule_divider"),
                    accentColor = titleColor,
                    surfaceBackground = LocalThemedSurfaceBackdropColor.current ?: cs.surface,
                    highContrast = LocalHighContrastEnabled.current || look.highContrast,
                )
            }

            SectionTitleDividerKind.DOUBLE_EDITORIAL -> {
                Spacer(Modifier.height(LocalLinkpointDensity.current.microSpacing))
                ThemedHorizontalDivider(
                    modifier = Modifier.testTag("section_title_double_editorial_divider"),
                    style = ThemedDividerStyle.DOUBLE_EDITORIAL,
                )
            }

            SectionTitleDividerKind.SINGLE -> {
                Spacer(Modifier.height(LocalLinkpointDensity.current.microSpacing))
                ThemedHorizontalDivider(
                    modifier = Modifier.testTag("section_title_single_divider"),
                    style = ThemedDividerStyle.SINGLE,
                )
            }

            SectionTitleDividerKind.NONE -> Unit
        }
    }
}
