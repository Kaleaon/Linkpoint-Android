package app.linkpoint.viewer.host

import android.content.Context
import androidx.annotation.DrawableRes
import androidx.annotation.PluralsRes
import androidx.annotation.StringRes
import java.util.Locale

/**
 * Lightweight process-wide resource and palette-validation bridge shared across `:viewer-contracts`,
 * `:viewer-theme`, `:viewer-ui-state`, and `:viewer-host` without coupling theme or UI-state
 * modules to `:viewer-host`.
 *
 * Populated automatically via `ViewerHostBridge.install(...)` when `:app`'s `AppViewerHostBridge`
 * initializes, with deterministic fallback IDs and English fallback text for pure-JVM unit tests.
 */
object ViewerResourceBridge {
    private const val FALLBACK_STRING_RES_ID_BASE: Int = 0x7F9A0000
    private const val FALLBACK_PLURAL_RES_ID_BASE: Int = 0x7F9B0000
    private const val FALLBACK_DRAWABLE_RES_ID_BASE: Int = 0x7F9C0000
    private const val FALLBACK_MIPMAP_RES_ID_BASE: Int = 0x7F9D0000

    @Volatile
    private var appBridgeDiscoveryAttempted: Boolean = false

    @Volatile
    private var installed: Boolean = false

    @Volatile
    private var stringProviderImpl: ViewerHostStringResourceProvider? = null

    @Volatile
    private var pluralProviderImpl: ViewerHostPluralResourceProvider? = null

    @Volatile
    private var drawableProviderImpl: ViewerHostDrawableResourceProvider? = null

    @Volatile
    private var mipmapProviderImpl: ViewerHostMipmapResourceProvider? = null

    @Volatile
    private var isKnownPaletteKeyImpl: (String) -> Boolean = { true }

    fun install(
        stringProvider: ViewerHostStringResourceProvider,
        pluralProvider: ViewerHostPluralResourceProvider,
        drawableProvider: ViewerHostDrawableResourceProvider,
        mipmapProvider: ViewerHostMipmapResourceProvider,
        isKnownPaletteKey: (String) -> Boolean = { true },
    ) {
        stringProviderImpl = stringProvider
        pluralProviderImpl = pluralProvider
        drawableProviderImpl = drawableProvider
        mipmapProviderImpl = mipmapProvider
        isKnownPaletteKeyImpl = isKnownPaletteKey
        installed = true
        appBridgeDiscoveryAttempted = true
    }

    private fun ensureDiscovered() {
        if (installed || appBridgeDiscoveryAttempted) return
        synchronized(this) {
            if (installed || appBridgeDiscoveryAttempted) return
            appBridgeDiscoveryAttempted = true
            val _ =
                runCatching {
                    val clazz = Class.forName("app.linkpoint.viewer.host.AppViewerHostBridge")
                    val method = clazz.getMethod("installIfNeeded")
                    val _ = method.invoke(null)
                }
        }
    }

    @StringRes
    fun stringRes(key: ViewerHostStringKey): Int {
        ensureDiscovered()
        return stringProviderImpl?.resId(key) ?: (FALLBACK_STRING_RES_ID_BASE + key.ordinal)
    }

    @PluralsRes
    fun pluralRes(key: ViewerHostPluralKey): Int {
        ensureDiscovered()
        return pluralProviderImpl?.resId(key) ?: (FALLBACK_PLURAL_RES_ID_BASE + key.ordinal)
    }

    @DrawableRes
    fun drawableRes(key: ViewerHostDrawableKey): Int {
        ensureDiscovered()
        return drawableProviderImpl?.resId(key) ?: (FALLBACK_DRAWABLE_RES_ID_BASE + key.ordinal)
    }

    @DrawableRes
    fun mipmapRes(key: ViewerHostMipmapKey): Int {
        ensureDiscovered()
        return mipmapProviderImpl?.resId(key) ?: (FALLBACK_MIPMAP_RES_ID_BASE + key.ordinal)
    }

    fun getString(
        context: Context,
        key: ViewerHostStringKey,
        vararg args: Any,
    ): String {
        ensureDiscovered()
        val provider = stringProviderImpl
        if (provider != null) {
            val id = provider.resId(key)
            val resolved =
                runCatching {
                    if (args.isEmpty()) context.getString(id) else context.getString(id, *args)
                }.getOrNull()
            if (resolved != null) return resolved
        }
        val template = key.fallbackText.ifEmpty { key.name }
        return if (args.isEmpty()) {
            template
        } else {
            runCatching { String.format(Locale.getDefault(), template, *args) }.getOrDefault(template)
        }
    }

    fun getQuantityString(
        context: Context,
        key: ViewerHostPluralKey,
        quantity: Int,
        vararg args: Any,
    ): String {
        ensureDiscovered()
        val provider = pluralProviderImpl
        if (provider != null) {
            val id = provider.resId(key)
            val resolved =
                runCatching {
                    if (args.isEmpty()) {
                        context.resources.getQuantityString(id, quantity)
                    } else {
                        context.resources.getQuantityString(id, quantity, *args)
                    }
                }.getOrNull()
            if (resolved != null) return resolved
        }
        val template = (if (quantity == 1) key.fallbackOne else key.fallbackOther).ifEmpty { key.name }
        return if (args.isEmpty()) {
            template
        } else {
            runCatching { String.format(Locale.getDefault(), template, *args) }.getOrDefault(template)
        }
    }

    fun resolveStringById(
        context: Context,
        @StringRes resId: Int,
        vararg args: Any,
    ): String {
        ensureDiscovered()
        val fallbackIdx = resId - FALLBACK_STRING_RES_ID_BASE
        val entries = ViewerHostStringKey.entries
        if (fallbackIdx in entries.indices) {
            return getString(context, entries[fallbackIdx], *args)
        }
        return if (args.isEmpty()) {
            context.getString(resId)
        } else {
            context.getString(resId, *args)
        }
    }

    fun resolvePluralById(
        context: Context,
        @PluralsRes resId: Int,
        quantity: Int,
        vararg args: Any,
    ): String {
        ensureDiscovered()
        val fallbackIdx = resId - FALLBACK_PLURAL_RES_ID_BASE
        val entries = ViewerHostPluralKey.entries
        if (fallbackIdx in entries.indices) {
            return getQuantityString(context, entries[fallbackIdx], quantity, *args)
        }
        return if (args.isEmpty()) {
            context.resources.getQuantityString(resId, quantity)
        } else {
            context.resources.getQuantityString(resId, quantity, *args)
        }
    }

    fun isKnownPaletteKey(key: String): Boolean {
        ensureDiscovered()
        return runCatching { isKnownPaletteKeyImpl(key) }.getOrDefault(true)
    }
}
