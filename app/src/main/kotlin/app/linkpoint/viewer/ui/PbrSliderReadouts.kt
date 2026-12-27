package app.linkpoint.viewer.ui

import app.linkpoint.core.image.PbrSynthesisParams
import app.linkpoint.viewer.ui.components.LocaleFormatters
import java.util.Locale

internal data class PbrSliderReadouts(
    val seamBlendText: String,
    val normalStrengthText: String,
    val roughnessBiasText: String,
    val metallicFactorText: String,
)

internal fun formatPbrSliderReadouts(
    params: PbrSynthesisParams,
    locale: Locale = Locale.getDefault(),
): PbrSliderReadouts = PbrSliderReadouts(
    seamBlendText = LocaleFormatters.formatDecimal(
        value = params.seamBlendWidth * 100f,
        decimals = 0,
        template = "%s%%",
        locale = locale,
    ),
    normalStrengthText = LocaleFormatters.formatDecimal(
        value = params.normalStrength,
        decimals = 1,
        locale = locale,
    ),
    roughnessBiasText = LocaleFormatters.formatDecimal(
        value = params.roughnessBias,
        decimals = 2,
        locale = locale,
    ),
    metallicFactorText = LocaleFormatters.formatDecimal(
        value = params.metallicFactor,
        decimals = 2,
        locale = locale,
    ),
)
