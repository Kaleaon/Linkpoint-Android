package app.linkpoint.viewer.ui

import android.content.Context
import app.linkpoint.core.net.ProxyConfig
import app.linkpoint.core.net.ProxyTestFailureKind
import app.linkpoint.core.net.ProxyTestResult
import app.linkpoint.core.net.ProxyValidationError
import app.linkpoint.core.net.ProxyValidationResult
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.uicomponents.R as UiComponentsR
fun ProxyValidationResult.Invalid.toLocalizedMessage(context: Context): String = when (error) {
    ProxyValidationError.HTTP_HOST_EMPTY ->
        context.getString(UiComponentsR.string.settings_proxy_error_http_host_empty)

    ProxyValidationError.HTTP_HOST_INVALID ->
        context.getString(UiComponentsR.string.settings_proxy_error_http_host_invalid, invalidHost.orEmpty())

    ProxyValidationError.HTTP_PORT_INVALID ->
        context.getString(ViewerResourceBridge.stringResByName("settings_proxy_error_http_port_invalid", "HTTP proxy port must be between %1\$d and %2\$d."), ProxyConfig.MIN_PORT, ProxyConfig.MAX_PORT)

    ProxyValidationError.SOCKS5_HOST_EMPTY ->
        context.getString(ViewerResourceBridge.stringResByName("settings_proxy_error_socks5_host_empty", "Enter a SOCKS5 proxy host."))

    ProxyValidationError.SOCKS5_HOST_INVALID ->
        context.getString(UiComponentsR.string.settings_proxy_error_socks5_host_invalid, invalidHost.orEmpty())

    ProxyValidationError.SOCKS5_PORT_INVALID ->
        context.getString(UiComponentsR.string.settings_proxy_error_socks5_port_invalid, ProxyConfig.MIN_PORT, ProxyConfig.MAX_PORT)

    ProxyValidationError.SOCKS5_USERNAME_EMPTY ->
        context.getString(UiComponentsR.string.settings_proxy_error_socks5_username_empty)

    ProxyValidationError.SOCKS5_CREDENTIALS_TOO_LONG ->
        context.getString(
            UiComponentsR.string.settings_proxy_error_socks5_credentials_too_long,
            ProxyConfig.MAX_SOCKS5_CREDENTIAL_BYTES,
        )

    ProxyValidationError.OTHER_HTTP_REQUIRES_HTTP_PROXY ->
        context.getString(UiComponentsR.string.settings_proxy_error_other_http_requires_http)

    ProxyValidationError.OTHER_HTTP_REQUIRES_SOCKS5_PROXY ->
        context.getString(UiComponentsR.string.settings_proxy_error_other_http_requires_socks5)
}

fun ProxyTestResult.toLocalizedMessage(context: Context): String = when (this) {
    is ProxyTestResult.Success -> {
        val summaryText = if (directConnection) {
            context.getString(ViewerResourceBridge.stringResByName("settings_proxy_test_direct_active", "Direct connection active (no proxy enabled)"))
        } else {
            val parts = mutableListOf<String>()
            if (socks5Verified) {
                parts += context.getString(ViewerResourceBridge.stringResByName("settings_proxy_test_socks5_verified", "SOCKS5 handshake verified"))
            }
            if (httpReachable) {
                parts += context.getString(ViewerResourceBridge.stringResByName("settings_proxy_test_http_reachable", "HTTP proxy reachable"))
            }
            if (parts.isEmpty()) {
                context.getString(ViewerResourceBridge.stringResByName("settings_proxy_test_direct_active", "Direct connection active (no proxy enabled)"))
            } else {
                parts.joinToString(" · ")
            }
        }
        if (latencyMs > 0L) {
            context.getString(UiComponentsR.string.settings_proxy_test_success_latency, summaryText, latencyMs)
        } else {
            summaryText
        }
    }

    is ProxyTestResult.Failure -> when (kind) {
        ProxyTestFailureKind.INVALID_CONFIG ->
            validationError?.toLocalizedMessage(context)
                ?: context.getString(ViewerResourceBridge.stringResByName("settings_proxy_test_failed_generic", "Proxy connection test failed."))

        ProxyTestFailureKind.SOCKS5_FAILED -> {
            val reason = cause?.toUserFacingError(
                context = context,
                fallbackResId = ViewerResourceBridge.stringResByName("settings_proxy_test_failed_generic", "Proxy connection test failed."),
                logTag = "ProxySettingsSheet",
            ) ?: context.getString(ViewerResourceBridge.stringResByName("settings_proxy_test_failed_generic", "Proxy connection test failed."))
            val endpointHost = host?.takeIf { it.isNotBlank() }
            if (endpointHost != null && port != null) {
                context.getString(UiComponentsR.string.settings_proxy_test_socks5_failed, endpointHost, port, reason)
            } else {
                context.getString(UiComponentsR.string.settings_proxy_test_socks5_failed_generic, reason)
            }
        }

        ProxyTestFailureKind.HTTP_UNREACHABLE -> {
            val reason = cause?.toUserFacingError(
                context = context,
                fallbackResId = ViewerResourceBridge.stringResByName("settings_proxy_test_failed_generic", "Proxy connection test failed."),
                logTag = "ProxySettingsSheet",
            ) ?: context.getString(ViewerResourceBridge.stringResByName("settings_proxy_test_failed_generic", "Proxy connection test failed."))
            val endpointHost = host?.takeIf { it.isNotBlank() }
            if (endpointHost != null && port != null) {
                context.getString(ViewerResourceBridge.stringResByName("settings_proxy_test_http_unreachable", "HTTP proxy (%1\$s:%2\$d) unreachable: %3\$s"), endpointHost, port, reason)
            } else {
                context.getString(UiComponentsR.string.settings_proxy_test_http_unreachable_generic, reason)
            }
        }
    }
}
