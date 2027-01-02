package app.linkpoint.wear.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.sp
import androidx.wear.compose.material3.ListHeader
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.SurfaceTransformation
import androidx.wear.compose.material3.Text
import androidx.wear.protolayout.types.LayoutColor
import app.linkpoint.core.wear.WearColorVisionMode
import java.util.Locale
import androidx.wear.compose.material3.ColorScheme as WearComposeColorScheme
import androidx.wear.protolayout.material3.ColorScheme as WearProtoLayoutColorScheme

const val WEAR_LAYOUT_PACK_RULE_RAIL = "rule_rail"
const val WEAR_LAYOUT_PACK_LCARS = "lcars"
const val WEAR_LAYOUT_PACK_SWEEP_ALIAS = "sweep"

/**
 * Typed Wear OS layout-pack chrome adaptation mode resolved from the phone's synced layout pack key.
 */
enum class WearLayoutPackMode {
    DEFAULT,
    RULE_RAIL,
    LCARS,
}

/**
 * Immutable Wear OS chrome adaptation derived from the phone's synced layout pack key and
 * resolved palette's `wearableAdaptation` contract.
 *
 * Supports Art Deco `rule_rail` framing (1dp brass hairlines, sharper corners, tracked uppercase
 * headers), LCARS `lcars`/`sweep` framing (tracked uppercase headers, pill-capped accent bars,
 * borderless pill containers), and Always-On Display [ambientAod] tokens.
 */
@Immutable
data class WearChromeStyle(
    val layoutPackKey: String,
    val mode: WearLayoutPackMode,
    val isRuleRail: Boolean,
    val isLcars: Boolean,
    val hairlineWidth: Dp,
    val containerCornerRadius: Dp,
    val tileCornerRadiusDp: Float,
    val uppercaseTrackedHeaders: Boolean,
    val headerLetterSpacing: TextUnit,
    val ambientAod: WearResolvedAmbientAod,
) {
    companion object {
        private val TrackedHeaderLetterSpacing: TextUnit = 1.5.sp

        fun resolve(
            layoutPackKey: String,
            palette: WearResolvedPalette,
        ): WearChromeStyle {
            val normalizedKey = layoutPackKey.trim().lowercase(Locale.ROOT)
            val mode = when (normalizedKey) {
                WEAR_LAYOUT_PACK_RULE_RAIL -> WearLayoutPackMode.RULE_RAIL
                WEAR_LAYOUT_PACK_LCARS, WEAR_LAYOUT_PACK_SWEEP_ALIAS -> WearLayoutPackMode.LCARS
                else -> WearLayoutPackMode.DEFAULT
            }
            val isRuleRail = mode == WearLayoutPackMode.RULE_RAIL
            val isLcars = mode == WearLayoutPackMode.LCARS
            val uppercaseTrackedHeaders = isRuleRail || isLcars
            return WearChromeStyle(
                layoutPackKey = normalizedKey,
                mode = mode,
                isRuleRail = isRuleRail,
                isLcars = isLcars,
                hairlineWidth = if (isRuleRail) WearSpacingTokens.RuleRailHairlineWidth else WearSpacingTokens.ZeroDp,
                containerCornerRadius = if (isRuleRail) {
                    WearSpacingTokens.RuleRailContainerCornerRadius
                } else {
                    WearSpacingTokens.DefaultContainerCornerRadius
                },
                tileCornerRadiusDp = if (isRuleRail) {
                    GeneratedWearDesignTokens.TILE_RULE_RAIL_CORNER_RADIUS_DP
                } else {
                    GeneratedWearDesignTokens.TILE_PILL_CORNER_RADIUS_DP
                },
                uppercaseTrackedHeaders = uppercaseTrackedHeaders,
                headerLetterSpacing = if (uppercaseTrackedHeaders) TrackedHeaderLetterSpacing else TextUnit.Unspecified,
                ambientAod = palette.ambientAod,
            )
        }
    }
}

/**
 * Provides the active OLED-safe, contrast-verified [WearResolvedPalette] to `:wear` composables.
 */
val LocalWearStatusColors = staticCompositionLocalOf { WearStatusPalette.DEFAULT }

/**
 * Provides the active [WearChromeStyle] (layout pack chrome flags and ambient AOD tokens) to
 * `:wear` composables.
 */
val LocalWearChromeStyle = staticCompositionLocalOf {
    WearChromeStyle.resolve("", WearStatusPalette.DEFAULT)
}

/**
 * Builds a Wear Compose Material 3 [WearComposeColorScheme] from a resolved canonical Wear palette.
 */
fun wearComposeColorScheme(palette: WearResolvedPalette): WearComposeColorScheme = WearComposeColorScheme(
    primary = palette.primary,
    primaryDim = palette.primaryContainer,
    primaryContainer = palette.primaryContainer,
    onPrimary = palette.onPrimary,
    onPrimaryContainer = palette.onPrimaryContainer,
    secondary = palette.secondary,
    secondaryDim = palette.chipSurface,
    secondaryContainer = palette.chipSurface,
    onSecondary = palette.onSecondary,
    onSecondaryContainer = palette.textPrimary,
    tertiary = palette.away,
    tertiaryDim = palette.chipDisabled,
    tertiaryContainer = palette.chipSurface,
    onTertiary = palette.onAway,
    onTertiaryContainer = palette.textPrimary,
    surfaceContainerLow = palette.cardSurface,
    surfaceContainer = palette.chipSurface,
    surfaceContainerHigh = palette.chipSurface,
    onSurface = palette.textPrimary,
    onSurfaceVariant = palette.textSecondary,
    outline = palette.outline,
    outlineVariant = palette.outline,
    background = palette.tileBackground,
    onBackground = palette.textPrimary,
    error = palette.error,
    errorDim = palette.danger,
    errorContainer = palette.danger,
    onError = palette.onDanger,
    onErrorContainer = palette.onDanger,
)

/**
 * Builds a Wear ProtoLayout Material 3 [WearProtoLayoutColorScheme] from a resolved canonical Wear palette.
 */
fun wearProtoLayoutColorScheme(palette: WearResolvedPalette): WearProtoLayoutColorScheme = WearProtoLayoutColorScheme(
    primary = LayoutColor(palette.primaryArgb),
    primaryDim = LayoutColor(palette.primaryContainerArgb),
    primaryContainer = LayoutColor(palette.primaryContainerArgb),
    onPrimary = LayoutColor(palette.onPrimaryArgb),
    onPrimaryContainer = LayoutColor(palette.onPrimaryContainerArgb),
    secondary = LayoutColor(palette.secondaryArgb),
    secondaryDim = LayoutColor(palette.chipSurfaceArgb),
    secondaryContainer = LayoutColor(palette.chipSurfaceArgb),
    onSecondary = LayoutColor(palette.onSecondaryArgb),
    onSecondaryContainer = LayoutColor(palette.textPrimaryArgb),
    tertiary = LayoutColor(palette.awayArgb),
    tertiaryDim = LayoutColor(palette.chipDisabledArgb),
    tertiaryContainer = LayoutColor(palette.chipSurfaceArgb),
    onTertiary = LayoutColor(palette.onAwayArgb),
    onTertiaryContainer = LayoutColor(palette.textPrimaryArgb),
    surfaceContainerLow = LayoutColor(palette.cardSurfaceArgb),
    surfaceContainer = LayoutColor(palette.chipSurfaceArgb),
    surfaceContainerHigh = LayoutColor(palette.chipSurfaceArgb),
    onSurface = LayoutColor(palette.textPrimaryArgb),
    onSurfaceVariant = LayoutColor(palette.textSecondaryArgb),
    outline = LayoutColor(palette.outlineArgb),
    outlineVariant = LayoutColor(palette.outlineArgb),
    background = LayoutColor(palette.tileBackgroundArgb),
    onBackground = LayoutColor(palette.textPrimaryArgb),
    error = LayoutColor(palette.errorArgb),
    errorDim = LayoutColor(palette.dangerArgb),
    errorContainer = LayoutColor(palette.dangerArgb),
    onError = LayoutColor(palette.onDangerArgb),
    onErrorContainer = LayoutColor(palette.onDangerArgb),
)

/**
 * Wear OS Material 3 theme backed by the phone's synced Linkpoint palette key.
 *
 * Always renders an OLED-safe dark surface hierarchy and supplies WCAG 2.1 AA contrast-verified
 * semantic colors via [LocalWearStatusColors].
 */
@Composable
fun LinkpointWearTheme(
    paletteKey: String = GeneratedWearDesignTokens.DEFAULT_PALETTE_KEY,
    layoutPackKey: String = "",
    highContrast: Boolean = false,
    colorVisionMode: WearColorVisionMode = WearColorVisionMode.OFF,
    content: @Composable () -> Unit,
) {
    val resolvedPalette = remember(paletteKey, highContrast, colorVisionMode) {
        WearStatusPalette.resolve(
            paletteKey = paletteKey,
            highContrast = highContrast,
            colorVisionMode = colorVisionMode,
        )
    }
    val chromeStyle = remember(layoutPackKey, resolvedPalette) {
        WearChromeStyle.resolve(layoutPackKey, resolvedPalette)
    }
    val colorScheme = remember(resolvedPalette) { wearComposeColorScheme(resolvedPalette) }
    CompositionLocalProvider(
        LocalWearStatusColors provides resolvedPalette,
        LocalWearChromeStyle provides chromeStyle,
    ) {
        MaterialTheme(
            colorScheme = colorScheme,
            content = content,
        )
    }
}

/**
 * Shared Wear OS section header that renders standard Material 3 [ListHeader] typography by
 * default, Art Deco tracked uppercase typography with a 1dp brass hairline rule when
 * [WearLayoutPackMode.RULE_RAIL] is active, or LCARS tracked uppercase typography with a
 * purely decorative pill-capped horizontal accent bar when [WearLayoutPackMode.LCARS] is active.
 */
@Composable
internal fun WearSectionHeader(
    title: String,
    dividerTagKey: String,
    modifier: Modifier = Modifier,
    transformation: SurfaceTransformation? = null,
) {
    val palette = LocalWearStatusColors.current
    val chrome = LocalWearChromeStyle.current
    ListHeader(
        modifier = modifier,
        transformation = transformation,
    ) {
        when (chrome.mode) {
            WearLayoutPackMode.RULE_RAIL -> {
                val activeLocale = LocalConfiguration.current.locales.get(0) ?: Locale.ROOT
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        text = title.uppercase(activeLocale),
                        color = palette.primary,
                        letterSpacing = chrome.headerLetterSpacing,
                        textAlign = TextAlign.Center,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(modifier = Modifier.height(WearSpacingTokens.RuleRailHeaderRuleGap))
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(0.72f)
                            .height(chrome.hairlineWidth)
                            .background(palette.outline)
                            .testTag("${WearCompanionTestTags.RULE_RAIL_HEADER_DIVIDER_PREFIX}$dividerTagKey"),
                    )
                }
            }

            WearLayoutPackMode.LCARS -> {
                val activeLocale = LocalConfiguration.current.locales.get(0) ?: Locale.ROOT
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        text = title.uppercase(activeLocale),
                        color = palette.primary,
                        letterSpacing = chrome.headerLetterSpacing,
                        textAlign = TextAlign.Center,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(modifier = Modifier.height(WearSpacingTokens.LcarsHeaderAccentGap))
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(WearSpacingTokens.LcarsHeaderAccentWidthFraction)
                            .height(WearSpacingTokens.LcarsHeaderAccentHeight)
                            .background(
                                color = palette.primary,
                                shape = RoundedCornerShape(WearSpacingTokens.LcarsAccentBarCornerRadius),
                            )
                            .testTag("${WearCompanionTestTags.LCARS_HEADER_ACCENT_BAR_PREFIX}$dividerTagKey"),
                    )
                }
            }

            WearLayoutPackMode.DEFAULT -> {
                Text(
                    text = title,
                    color = palette.textSecondary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
