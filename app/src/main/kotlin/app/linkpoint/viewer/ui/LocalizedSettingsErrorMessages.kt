package app.linkpoint.viewer.ui

import android.content.Context
import androidx.compose.runtime.Composable
import app.linkpoint.core.model.AccountMaturityError
import app.linkpoint.core.tools.LovenseError
import app.linkpoint.viewer.R

private fun AccountMaturityError.toSpec(): LocalizedStringSpec = when (this) {
    AccountMaturityError.Disconnected ->
        LocalizedStringSpec(R.string.settings_maturity_error_disconnected)

    AccountMaturityError.MissingGridLimit ->
        LocalizedStringSpec(R.string.settings_maturity_error_missing_grid_limit)

    is AccountMaturityError.ExceedsEligibility ->
        LocalizedStringSpec(
            R.string.settings_maturity_error_exceeds_eligibility,
            listOf(
                LocalizedStringSpec(requested.labelRes()),
                LocalizedStringSpec(maxAllowed.labelRes()),
            ),
        )

    AccountMaturityError.UnsupportedCapabilities ->
        LocalizedStringSpec(R.string.settings_maturity_error_unsupported_capabilities)

    is AccountMaturityError.HttpRejected ->
        LocalizedStringSpec(R.string.settings_maturity_error_http_rejected, listOf(statusCode))

    is AccountMaturityError.UpdateFailed -> {
        val cleanDetail = detail?.trim()?.takeIf { it.isNotEmpty() }
        if (cleanDetail != null) {
            LocalizedStringSpec(R.string.settings_maturity_error_update_failed_detail, listOf(cleanDetail))
        } else {
            LocalizedStringSpec(R.string.settings_maturity_error_update_failed)
        }
    }
}

internal fun AccountMaturityError.formatLocalized(context: Context): String = toSpec().resolve(context)

@Composable
internal fun AccountMaturityError.formatLocalized(): String = toSpec().resolveComposable()

private fun LovenseError.toSpec(): LocalizedStringSpec = when (this) {
    LovenseError.Disabled ->
        LocalizedStringSpec(R.string.settings_lovense_error_disabled)

    is LovenseError.CompanionUnreachable -> {
        val cleanDetail = detail?.trim()?.takeIf { it.isNotEmpty() }
        if (cleanDetail != null) {
            LocalizedStringSpec(R.string.settings_lovense_error_companion_unreachable_detail, listOf(cleanDetail))
        } else {
            LocalizedStringSpec(R.string.settings_lovense_error_companion_unreachable)
        }
    }

    is LovenseError.HttpStatus ->
        LocalizedStringSpec(R.string.settings_lovense_error_http_status, listOf(statusCode))

    is LovenseError.ApiError -> {
        val cleanDetail = detail?.trim()?.takeIf { it.isNotEmpty() }
        if (cleanDetail != null) {
            LocalizedStringSpec(R.string.settings_lovense_error_api_code_detail, listOf(code, cleanDetail))
        } else {
            LocalizedStringSpec(R.string.settings_lovense_error_api_code, listOf(code))
        }
    }

    is LovenseError.TestPulseFailed -> {
        val cleanDetail = detail?.trim()?.takeIf { it.isNotEmpty() }
        if (cleanDetail != null) {
            LocalizedStringSpec(R.string.settings_lovense_error_test_pulse_failed_detail, listOf(cleanDetail))
        } else {
            LocalizedStringSpec(R.string.settings_lovense_error_test_pulse_failed)
        }
    }

    is LovenseError.CommandFailed -> {
        val cleanDetail = detail?.trim()?.takeIf { it.isNotEmpty() }
        if (cleanDetail != null) {
            LocalizedStringSpec(R.string.settings_lovense_error_command_failed_detail, listOf(cleanDetail))
        } else {
            LocalizedStringSpec(R.string.settings_lovense_error_command_failed)
        }
    }
}

internal fun LovenseError.formatLocalized(context: Context): String = toSpec().resolve(context)

@Composable
internal fun LovenseError.formatLocalized(): String = toSpec().resolveComposable()
