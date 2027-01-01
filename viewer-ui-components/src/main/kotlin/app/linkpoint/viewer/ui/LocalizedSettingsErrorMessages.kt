package app.linkpoint.viewer.ui

import android.content.Context
import androidx.compose.runtime.Composable
import app.linkpoint.core.model.AccountMaturityError
import app.linkpoint.core.tools.LovenseError
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

private fun AccountMaturityError.toSpec(): LocalizedStringSpec = when (this) {
    AccountMaturityError.Disconnected ->
        LocalizedStringSpec(UiComponentsR.string.settings_maturity_error_disconnected)

    AccountMaturityError.MissingGridLimit ->
        LocalizedStringSpec(UiComponentsR.string.settings_maturity_error_missing_grid_limit)

    is AccountMaturityError.ExceedsEligibility ->
        LocalizedStringSpec(
            UiComponentsR.string.settings_maturity_error_exceeds_eligibility,
            listOf(
                LocalizedStringSpec(requested.labelRes()),
                LocalizedStringSpec(maxAllowed.labelRes()),
            ),
        )

    AccountMaturityError.UnsupportedCapabilities ->
        LocalizedStringSpec(UiComponentsR.string.settings_maturity_error_unsupported_capabilities)

    is AccountMaturityError.HttpRejected ->
        LocalizedStringSpec(UiComponentsR.string.settings_maturity_error_http_rejected, listOf(statusCode))

    AccountMaturityError.Timeout ->
        LocalizedStringSpec(
            ViewerResourceBridge.stringResByName("core_error_timeout", "The request timed out. Please try again."),
        )

    AccountMaturityError.NetworkUnavailable ->
        LocalizedStringSpec(
            ViewerResourceBridge.stringResByName(
                "core_error_offline",
                "Unable to reach the server. Check your internet connection and try again.",
            ),
        )

    AccountMaturityError.UpdateFailed ->
        LocalizedStringSpec(UiComponentsR.string.settings_maturity_error_update_failed)
}

fun AccountMaturityError.formatLocalized(context: Context): String = toSpec().resolve(context)

@Composable
fun AccountMaturityError.formatLocalized(): String = toSpec().resolveComposable()

private fun LovenseError.toSpec(): LocalizedStringSpec = when (this) {
    LovenseError.Disabled ->
        LocalizedStringSpec(UiComponentsR.string.settings_lovense_error_disabled)

    is LovenseError.CompanionUnreachable -> {
        val cleanDetail = detail?.trim()?.takeIf { it.isNotEmpty() }
        if (cleanDetail != null) {
            LocalizedStringSpec(UiComponentsR.string.settings_lovense_error_companion_unreachable_detail, listOf(cleanDetail))
        } else {
            LocalizedStringSpec(UiComponentsR.string.settings_lovense_error_companion_unreachable)
        }
    }

    is LovenseError.HttpStatus ->
        LocalizedStringSpec(UiComponentsR.string.settings_lovense_error_http_status, listOf(statusCode))

    is LovenseError.ApiError -> {
        val cleanDetail = detail?.trim()?.takeIf { it.isNotEmpty() }
        if (cleanDetail != null) {
            LocalizedStringSpec(UiComponentsR.string.settings_lovense_error_api_code_detail, listOf(code, cleanDetail))
        } else {
            LocalizedStringSpec(UiComponentsR.string.settings_lovense_error_api_code, listOf(code))
        }
    }

    is LovenseError.TestPulseFailed -> {
        val cleanDetail = detail?.trim()?.takeIf { it.isNotEmpty() }
        if (cleanDetail != null) {
            LocalizedStringSpec(UiComponentsR.string.settings_lovense_error_test_pulse_failed_detail, listOf(cleanDetail))
        } else {
            LocalizedStringSpec(UiComponentsR.string.settings_lovense_error_test_pulse_failed)
        }
    }

    is LovenseError.CommandFailed -> {
        val cleanDetail = detail?.trim()?.takeIf { it.isNotEmpty() }
        if (cleanDetail != null) {
            LocalizedStringSpec(UiComponentsR.string.settings_lovense_error_command_failed_detail, listOf(cleanDetail))
        } else {
            LocalizedStringSpec(UiComponentsR.string.settings_lovense_error_command_failed)
        }
    }
}

fun LovenseError.formatLocalized(context: Context): String = toSpec().resolve(context)

@Composable
fun LovenseError.formatLocalized(): String = toSpec().resolveComposable()
