package app.linkpoint.viewer.ui

import android.content.Context
import androidx.compose.runtime.Composable
import app.linkpoint.core.model.AccountMaturityError
import app.linkpoint.core.tools.LovenseError
import app.linkpoint.viewer.host.ViewerResourceBridge
private fun AccountMaturityError.toSpec(): LocalizedStringSpec = when (this) {
    AccountMaturityError.Disconnected ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("settings_maturity_error_disconnected", "Connect to a grid before changing account maturity."))

    AccountMaturityError.MissingGridLimit ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("settings_maturity_error_missing_grid_limit", "This grid does not report an account maturity limit."))

    is AccountMaturityError.ExceedsEligibility ->
        LocalizedStringSpec(
            ViewerResourceBridge.stringResByName("settings_maturity_error_exceeds_eligibility", "Requested rating (%1\$s) exceeds account eligibility (%2\$s)."),
            listOf(
                LocalizedStringSpec(requested.labelRes()),
                LocalizedStringSpec(maxAllowed.labelRes()),
            ),
        )

    AccountMaturityError.UnsupportedCapabilities ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("settings_maturity_error_unsupported_capabilities", "This grid does not advertise maturity preference updates."))

    is AccountMaturityError.HttpRejected ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("settings_maturity_error_http_rejected", "Maturity update rejected (HTTP %1\$d)."), listOf(statusCode))

    is AccountMaturityError.UpdateFailed -> {
        val cleanDetail = detail?.trim()?.takeIf { it.isNotEmpty() }
        if (cleanDetail != null) {
            LocalizedStringSpec(ViewerResourceBridge.stringResByName("settings_maturity_error_update_failed_detail", "Failed to update account maturity: %1\$s"), listOf(cleanDetail))
        } else {
            LocalizedStringSpec(ViewerResourceBridge.stringResByName("settings_maturity_error_update_failed", "Failed to update account maturity."))
        }
    }
}

fun AccountMaturityError.formatLocalized(context: Context): String = toSpec().resolve(context)

@Composable
fun AccountMaturityError.formatLocalized(): String = toSpec().resolveComposable()

private fun LovenseError.toSpec(): LocalizedStringSpec = when (this) {
    LovenseError.Disabled ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("settings_lovense_error_disabled", "Lovense integration is disabled."))

    is LovenseError.CompanionUnreachable -> {
        val cleanDetail = detail?.trim()?.takeIf { it.isNotEmpty() }
        if (cleanDetail != null) {
            LocalizedStringSpec(ViewerResourceBridge.stringResByName("settings_lovense_error_companion_unreachable_detail", "Unable to reach the Lovense companion app: %1\$s"), listOf(cleanDetail))
        } else {
            LocalizedStringSpec(ViewerResourceBridge.stringResByName("settings_lovense_error_companion_unreachable", "Unable to reach the Lovense companion app."))
        }
    }

    is LovenseError.HttpStatus ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("settings_lovense_error_http_status", "Lovense companion returned HTTP %1\$d."), listOf(statusCode))

    is LovenseError.ApiError -> {
        val cleanDetail = detail?.trim()?.takeIf { it.isNotEmpty() }
        if (cleanDetail != null) {
            LocalizedStringSpec(ViewerResourceBridge.stringResByName("settings_lovense_error_api_code_detail", "Lovense API error (%1\$d): %2\$s"), listOf(code, cleanDetail))
        } else {
            LocalizedStringSpec(ViewerResourceBridge.stringResByName("settings_lovense_error_api_code", "Lovense API error (%1\$d)."), listOf(code))
        }
    }

    is LovenseError.TestPulseFailed -> {
        val cleanDetail = detail?.trim()?.takeIf { it.isNotEmpty() }
        if (cleanDetail != null) {
            LocalizedStringSpec(ViewerResourceBridge.stringResByName("settings_lovense_error_test_pulse_failed_detail", "Test pulse failed: %1\$s"), listOf(cleanDetail))
        } else {
            LocalizedStringSpec(ViewerResourceBridge.stringResByName("settings_lovense_error_test_pulse_failed", "Test pulse failed."))
        }
    }

    is LovenseError.CommandFailed -> {
        val cleanDetail = detail?.trim()?.takeIf { it.isNotEmpty() }
        if (cleanDetail != null) {
            LocalizedStringSpec(ViewerResourceBridge.stringResByName("settings_lovense_error_command_failed_detail", "Lovense command failed: %1\$s"), listOf(cleanDetail))
        } else {
            LocalizedStringSpec(ViewerResourceBridge.stringResByName("settings_lovense_error_command_failed", "Lovense command failed."))
        }
    }
}

fun LovenseError.formatLocalized(context: Context): String = toSpec().resolve(context)

@Composable
fun LovenseError.formatLocalized(): String = toSpec().resolveComposable()
