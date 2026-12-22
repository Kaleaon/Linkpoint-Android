package app.linkpoint.viewer.data

import android.annotation.SuppressLint
import androidx.core.content.edit

internal const val KEY_VULKAN_AUTO_FALLBACK_APP_VERSION = "vulkan_auto_fallback_app_version"
internal const val KEY_VULKAN_AUTO_FALLBACK_REASON = "vulkan_auto_fallback_reason"
internal const val KEY_VULKAN_AUTO_FALLBACK_DETAIL = "vulkan_auto_fallback_detail"

/** App version token (`versionName:versionCode`) associated with [Prefs.vulkanAutoFallbackFingerprint]. */
var Prefs.vulkanAutoFallbackAppVersion: String
    get() = sp.getString(KEY_VULKAN_AUTO_FALLBACK_APP_VERSION, "") ?: ""

    @SuppressLint("ApplySharedPref")
    set(v) = sp.edit(commit = true) {
        if (v.isEmpty()) {
            remove(KEY_VULKAN_AUTO_FALLBACK_APP_VERSION)
        } else {
            putString(KEY_VULKAN_AUTO_FALLBACK_APP_VERSION, v)
        }
    }

/** Reason category key (`native_crash` or `init_failure`) associated with [Prefs.vulkanAutoFallbackFingerprint]. */
var Prefs.vulkanAutoFallbackReason: String
    get() = sp.getString(KEY_VULKAN_AUTO_FALLBACK_REASON, "") ?: ""

    @SuppressLint("ApplySharedPref")
    set(v) = sp.edit(commit = true) {
        if (v.isEmpty()) {
            remove(KEY_VULKAN_AUTO_FALLBACK_REASON)
        } else {
            putString(KEY_VULKAN_AUTO_FALLBACK_REASON, v)
        }
    }

/** Short sanitized failure detail associated with [Prefs.vulkanAutoFallbackFingerprint]. */
var Prefs.vulkanAutoFallbackDetail: String
    get() = sp.getString(KEY_VULKAN_AUTO_FALLBACK_DETAIL, "") ?: ""

    @SuppressLint("ApplySharedPref")
    set(v) = sp.edit(commit = true) {
        if (v.isEmpty()) {
            remove(KEY_VULKAN_AUTO_FALLBACK_DETAIL)
        } else {
            putString(KEY_VULKAN_AUTO_FALLBACK_DETAIL, v)
        }
    }

/** Atomically persist all Vulkan Auto-mode fallback latch metadata with synchronous commit. */
@SuppressLint("ApplySharedPref")
internal fun Prefs.setVulkanAutoFallbackLatch(
    fingerprint: String,
    appVersion: String,
    reason: String,
    detail: String,
) {
    if (vulkanAutoFallbackFingerprint == fingerprint &&
        vulkanAutoFallbackAppVersion == appVersion &&
        vulkanAutoFallbackReason == reason &&
        vulkanAutoFallbackDetail == detail
    ) {
        return
    }
    sp.edit(commit = true) {
        if (fingerprint.isEmpty()) {
            remove(Prefs.KEY_VULKAN_AUTO_FALLBACK_FINGERPRINT)
        } else {
            putString(Prefs.KEY_VULKAN_AUTO_FALLBACK_FINGERPRINT, fingerprint)
        }
        if (appVersion.isEmpty()) {
            remove(KEY_VULKAN_AUTO_FALLBACK_APP_VERSION)
        } else {
            putString(KEY_VULKAN_AUTO_FALLBACK_APP_VERSION, appVersion)
        }
        if (reason.isEmpty()) {
            remove(KEY_VULKAN_AUTO_FALLBACK_REASON)
        } else {
            putString(KEY_VULKAN_AUTO_FALLBACK_REASON, reason)
        }
        if (detail.isEmpty()) {
            remove(KEY_VULKAN_AUTO_FALLBACK_DETAIL)
        } else {
            putString(KEY_VULKAN_AUTO_FALLBACK_DETAIL, detail)
        }
    }
}

/** Atomically clear all persisted Vulkan Auto-mode fallback latch metadata. */
@SuppressLint("ApplySharedPref")
internal fun Prefs.clearVulkanAutoFallbackLatch() {
    if (vulkanAutoFallbackFingerprint.isEmpty() &&
        vulkanAutoFallbackAppVersion.isEmpty() &&
        vulkanAutoFallbackReason.isEmpty() &&
        vulkanAutoFallbackDetail.isEmpty()
    ) {
        return
    }
    sp.edit(commit = true) {
        remove(Prefs.KEY_VULKAN_AUTO_FALLBACK_FINGERPRINT)
        remove(KEY_VULKAN_AUTO_FALLBACK_APP_VERSION)
        remove(KEY_VULKAN_AUTO_FALLBACK_REASON)
        remove(KEY_VULKAN_AUTO_FALLBACK_DETAIL)
    }
}
