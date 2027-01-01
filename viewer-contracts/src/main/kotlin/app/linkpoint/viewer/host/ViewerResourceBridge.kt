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
    private const val FALLBACK_NAMED_STRING_ID_BASE: Int = 0x7F9E0000
    private const val FALLBACK_NAMED_PLURAL_ID_BASE: Int = 0x7F9F0000
    private const val FALLBACK_NAMED_DRAWABLE_ID_BASE: Int = 0x7FA00000
    private const val FALLBACK_NAMED_MIPMAP_ID_BASE: Int = 0x7FA10000

    private val namedStringFallbackIds = java.util.concurrent.ConcurrentHashMap<String, Int>()
    private val namedStringFallbackTextById = java.util.concurrent.ConcurrentHashMap<Int, String>()
    private val namedStringNextId = java.util.concurrent.atomic.AtomicInteger(0)

    private val namedPluralFallbackIds = java.util.concurrent.ConcurrentHashMap<String, Int>()
    private val namedPluralFallbackTextById = java.util.concurrent.ConcurrentHashMap<Int, Pair<String, String>>()
    private val namedPluralNextId = java.util.concurrent.atomic.AtomicInteger(0)

    private val namedDrawableFallbackIds = java.util.concurrent.ConcurrentHashMap<String, Int>()
    private val namedDrawableNextId = java.util.concurrent.atomic.AtomicInteger(0)

    private val namedMipmapFallbackIds = java.util.concurrent.ConcurrentHashMap<String, Int>()
    private val namedMipmapNextId = java.util.concurrent.atomic.AtomicInteger(0)

    @Volatile
    private var namedStringProviderImpl: ((String) -> Int)? = null

    @Volatile
    private var namedPluralProviderImpl: ((String) -> Int)? = null

    @Volatile
    private var namedDrawableProviderImpl: ((String) -> Int)? = null

    @Volatile
    private var namedMipmapProviderImpl: ((String) -> Int)? = null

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

    val isInstalled: Boolean
        get() {
            ensureDiscovered()
            return installed
        }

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

    fun installNamedProviders(
        stringProvider: (String) -> Int,
        pluralProvider: (String) -> Int,
        drawableProvider: (String) -> Int,
        mipmapProvider: (String) -> Int,
    ) {
        namedStringProviderImpl = stringProvider
        namedPluralProviderImpl = pluralProvider
        namedDrawableProviderImpl = drawableProvider
        namedMipmapProviderImpl = mipmapProvider
    }

    internal fun clearNamedProvidersForTest() {
        namedStringProviderImpl = null
        namedPluralProviderImpl = null
        namedDrawableProviderImpl = null
        namedMipmapProviderImpl = null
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

    @StringRes
    fun stringResByName(
        name: String,
        fallbackText: String = name,
    ): Int {
        ensureDiscovered()
        val provider = namedStringProviderImpl
        if (provider != null) {
            val id = provider(name)
            if (id != 0) return id
        }
        val id = namedStringFallbackIds.getOrPut(name) { FALLBACK_NAMED_STRING_ID_BASE + namedStringNextId.getAndIncrement() }
        namedStringFallbackTextById[id] = fallbackText.ifEmpty { name }
        return id
    }

    @PluralsRes
    fun pluralResByName(
        name: String,
        fallbackOne: String = name,
        fallbackOther: String = fallbackOne,
    ): Int {
        ensureDiscovered()
        val provider = namedPluralProviderImpl
        if (provider != null) {
            val id = provider(name)
            if (id != 0) return id
        }
        val id = namedPluralFallbackIds.getOrPut(name) { FALLBACK_NAMED_PLURAL_ID_BASE + namedPluralNextId.getAndIncrement() }
        namedPluralFallbackTextById[id] = fallbackOne.ifEmpty { name } to fallbackOther.ifEmpty { fallbackOne.ifEmpty { name } }
        return id
    }

    @DrawableRes
    fun drawableResByName(name: String): Int {
        ensureDiscovered()
        val provider = namedDrawableProviderImpl
        if (provider != null) {
            val id = provider(name)
            if (id != 0) return id
        }
        return namedDrawableFallbackIds.getOrPut(name) { FALLBACK_NAMED_DRAWABLE_ID_BASE + namedDrawableNextId.getAndIncrement() }
    }

    @DrawableRes
    fun mipmapResByName(name: String): Int {
        ensureDiscovered()
        val provider = namedMipmapProviderImpl
        if (provider != null) {
            val id = provider(name)
            if (id != 0) return id
        }
        return namedMipmapFallbackIds.getOrPut(name) { FALLBACK_NAMED_MIPMAP_ID_BASE + namedMipmapNextId.getAndIncrement() }
    }

    fun getStringByName(
        context: Context,
        name: String,
        fallbackText: String = name,
        vararg args: Any,
    ): String {
        ensureDiscovered()
        val provider = namedStringProviderImpl
        if (provider != null) {
            val id = provider(name)
            if (id != 0) {
                val resolved =
                    runCatching {
                        if (args.isEmpty()) context.getString(id) else context.getString(id, *args)
                    }.getOrNull()
                if (resolved != null) return resolved
            }
        }
        val template = fallbackText.ifEmpty { name }
        return if (args.isEmpty()) {
            template
        } else {
            runCatching { String.format(Locale.getDefault(), template, *args) }.getOrDefault(template)
        }
    }

    fun getQuantityStringByName(
        context: Context,
        name: String,
        fallbackOne: String = name,
        fallbackOther: String = fallbackOne,
        quantity: Int,
        vararg args: Any,
    ): String {
        ensureDiscovered()
        val provider = namedPluralProviderImpl
        if (provider != null) {
            val id = provider(name)
            if (id != 0) {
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
        }
        val template = (if (quantity == 1) fallbackOne else fallbackOther).ifEmpty { name }
        return if (args.isEmpty()) {
            template
        } else {
            runCatching { String.format(Locale.getDefault(), template, *args) }.getOrDefault(template)
        }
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
        val namedFallback = namedStringFallbackTextById[resId]
        if (namedFallback != null) {
            return if (args.isEmpty()) {
                namedFallback
            } else {
                runCatching { String.format(Locale.getDefault(), namedFallback, *args) }.getOrDefault(namedFallback)
            }
        }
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
        val namedFallback = namedPluralFallbackTextById[resId]
        if (namedFallback != null) {
            val template = if (quantity == 1) namedFallback.first else namedFallback.second
            return if (args.isEmpty()) {
                template
            } else {
                runCatching { String.format(Locale.getDefault(), template, *args) }.getOrDefault(template)
            }
        }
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

    fun isSyntheticFallbackId(resId: Int): Boolean = resId in FALLBACK_STRING_RES_ID_BASE until (FALLBACK_STRING_RES_ID_BASE + 0x10000) ||
        resId in FALLBACK_PLURAL_RES_ID_BASE until (FALLBACK_PLURAL_RES_ID_BASE + 0x10000) ||
        resId in FALLBACK_DRAWABLE_RES_ID_BASE until (FALLBACK_DRAWABLE_RES_ID_BASE + 0x10000) ||
        resId in FALLBACK_MIPMAP_RES_ID_BASE until (FALLBACK_MIPMAP_RES_ID_BASE + 0x10000) ||
        resId in FALLBACK_NAMED_STRING_ID_BASE until (FALLBACK_NAMED_STRING_ID_BASE + 0x10000) ||
        resId in FALLBACK_NAMED_PLURAL_ID_BASE until (FALLBACK_NAMED_PLURAL_ID_BASE + 0x10000) ||
        resId in FALLBACK_NAMED_DRAWABLE_ID_BASE until (FALLBACK_NAMED_DRAWABLE_ID_BASE + 0x10000) ||
        resId in FALLBACK_NAMED_MIPMAP_ID_BASE until (FALLBACK_NAMED_MIPMAP_ID_BASE + 0x10000)

    fun isKnownPaletteKey(key: String): Boolean {
        ensureDiscovered()
        return runCatching { isKnownPaletteKeyImpl(key) }.getOrDefault(true)
    }
}
