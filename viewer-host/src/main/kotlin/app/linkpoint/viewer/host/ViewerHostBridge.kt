package app.linkpoint.viewer.host

import android.app.Activity
import android.content.Context
import android.content.Intent
import androidx.annotation.DrawableRes
import androidx.annotation.PluralsRes
import androidx.annotation.StringRes
import app.linkpoint.core.DeviceHardwareProfile
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.cache.AssetCacheManager
import app.linkpoint.core.cache.ExternalStorageContributor
import app.linkpoint.core.model.AppearanceSyncState
import app.linkpoint.core.model.SaveOutfitResult
import app.linkpoint.core.model.WearableType
import app.linkpoint.core.net.AutoReconnectState
import app.linkpoint.viewer.McpUiCaptureResult
import app.linkpoint.viewer.McpUiInteractRequest
import app.linkpoint.viewer.McpUiInteractResult
import app.linkpoint.viewer.McpUiTreeResult
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.MotionProfile
import app.linkpoint.viewer.ui.UiText
import java.io.File
import java.util.Locale

/**
 * Process-wide bridge allowing `:viewer-host` to access `:app`-owned localized `R.*` resources,
 * `LinkpointApp` lifecycle/state hooks, `Activity` classes, `BuildConfig.VERSION_NAME`,
 * `PresenceGlanceWidget`, `Palettes`/`LayoutPacks`, and `McpUiAutomation` without depending on `:app`.
 */
object ViewerHostBridge {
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
    private var versionNameProviderImpl: () -> String = { "" }

    @Volatile
    private var versionCodeProviderImpl: () -> Int = { 0 }

    @Volatile
    private var mainActivityClassProviderImpl: () -> Class<out Activity>? = { null }

    @Volatile
    private var bubbleChatActivityClassProviderImpl: () -> Class<out Activity>? = { null }

    @Volatile
    private var launcherShortcutActivityClassProviderImpl: () -> Class<out Activity>? = { null }

    @Volatile
    private var hostOrNullProviderImpl: (Context) -> ViewerHost? = { null }

    @Volatile
    private var deviceHardwareProfileProviderImpl: (Context) -> DeviceHardwareProfile? = { null }

    @Volatile
    private var deviceTierProviderImpl: (Context) -> DeviceTier? = { null }

    @Volatile
    private var deviceTierDefaultsProviderImpl: (Context) -> DeviceTierDefaults? = { null }

    @Volatile
    private var enqueueLocaleRefreshImpl: (Context) -> Boolean = { false }

    @Volatile
    private var updateRuntimeDeviceTierImpl: (Context, DeviceHardwareProfile, DeviceTier) -> Unit = { _, _, _ -> }

    @Volatile
    private var pushPresenceWidgetUpdateImpl: (Context) -> Unit = { _ -> }

    @Volatile
    private var resolvePaletteKeyImpl: (String) -> String = { it }

    @Volatile
    private var isKnownPaletteKeyImpl: (String) -> Boolean = { true }

    @Volatile
    private var resolveLayoutPackKeyImpl: (String) -> String = { it }

    @Volatile
    private var resolveLayoutPackMotionProfileImpl: (String) -> MotionProfile = { MotionProfile.STANDARD }

    @Volatile
    private var resolveLayoutPackNavChromeImpl: (String) -> app.linkpoint.viewer.theme.NavChrome = {
        app.linkpoint.viewer.theme.NavChrome.BOTTOM_DOCK
    }

    @Volatile
    private var notecardAssetTypeLabelImpl: (Context, Int) -> String = { _, _ -> "Item" }

    @Volatile
    private var formatSaveOutfitResultImpl: (SaveOutfitResult) -> UiText = { UiText.DynamicString(it.toString()) }

    @Volatile
    private var wearableTypeLabelResImpl: (WearableType) -> Int = { 0 }

    @Volatile
    private var attachmentPointLabelUiTextImpl: (Int) -> UiText = { pointId -> UiText.DynamicString("Attachment #$pointId") }

    @Volatile
    private var formatExceptionUserFacingImpl: (Context, Exception, String?) -> String = { _, e, fb -> fb ?: e.message ?: e.javaClass.simpleName }

    @Volatile
    private var formatAppearanceSyncFailedImpl: (Context, AppearanceSyncState.Failed) -> String = { _, s -> s.toString() }

    @Volatile
    private var formatAutoReconnectStatusImpl: (Context, AutoReconnectState) -> String? = { _, _ -> null }

    @Volatile
    private var offlineBuildStudioStorageContributorImpl: (File, () -> DeviceTierDefaults) -> ExternalStorageContributor = { _, _ ->
        ExternalStorageContributor(
            id = AssetCacheManager.CONTRIBUTOR_OFFLINE_STUDIO_PROJECT,
            purgePriority = 14,
            bytesUsedProvider = { 0L },
        )
    }

    @Volatile
    private var flushOfflineBuildStudioAutosaveImpl: (ViewerHost) -> Unit = { _ -> }

    @Volatile
    private var mcpUiIsActivityRegisteredImpl: () -> Boolean = { false }

    @Volatile
    private var mcpUiTreeImpl: suspend (Int, Int, Boolean) -> McpUiTreeResult = { _, _, _ ->
        throw IllegalStateException("McpUiAutomation is not installed")
    }

    @Volatile
    private var mcpUiCaptureImpl: suspend (Boolean, Boolean, Int) -> McpUiCaptureResult = { _, _, _ ->
        throw IllegalStateException("McpUiAutomation is not installed")
    }

    @Volatile
    private var mcpUiInteractImpl: suspend (McpUiInteractRequest) -> McpUiInteractResult = { request ->
        McpUiInteractResult(
            success = false,
            action = request.action,
            message = "McpUiAutomation is not installed",
        )
    }

    fun install(
        stringProvider: ViewerHostStringResourceProvider,
        pluralProvider: ViewerHostPluralResourceProvider,
        drawableProvider: ViewerHostDrawableResourceProvider,
        mipmapProvider: ViewerHostMipmapResourceProvider,
        versionNameProvider: () -> String = { "" },
        versionCodeProvider: () -> Int = { 0 },
        mainActivityClassProvider: () -> Class<out Activity>? = { null },
        bubbleChatActivityClassProvider: () -> Class<out Activity>? = { null },
        launcherShortcutActivityClassProvider: () -> Class<out Activity>? = { null },
        hostOrNullProvider: (Context) -> ViewerHost? = { null },
        deviceHardwareProfileProvider: (Context) -> DeviceHardwareProfile? = { null },
        deviceTierProvider: (Context) -> DeviceTier? = { null },
        deviceTierDefaultsProvider: (Context) -> DeviceTierDefaults? = { null },
        enqueueLocaleRefresh: (Context) -> Boolean = { false },
        updateRuntimeDeviceTier: (Context, DeviceHardwareProfile, DeviceTier) -> Unit = { _, _, _ -> },
        pushPresenceWidgetUpdate: (Context) -> Unit = { _ -> },
        resolvePaletteKey: (String) -> String = { it },
        isKnownPaletteKey: (String) -> Boolean = { true },
        resolveLayoutPackKey: (String) -> String = { it },
        resolveLayoutPackMotionProfile: (String) -> MotionProfile = { MotionProfile.STANDARD },
        resolveLayoutPackNavChrome: (String) -> app.linkpoint.viewer.theme.NavChrome = { app.linkpoint.viewer.theme.NavChrome.BOTTOM_DOCK },
        notecardAssetTypeLabel: (Context, Int) -> String = { _, _ -> "Item" },
        formatAutoReconnectStatus: (Context, AutoReconnectState) -> String? = { _, _ -> null },
        formatSaveOutfitResult: (SaveOutfitResult) -> UiText = { UiText.DynamicString(it.toString()) },
        wearableTypeLabelRes: (WearableType) -> Int = { 0 },
        attachmentPointLabelUiText: (Int) -> UiText = { pointId -> UiText.DynamicString("Attachment #$pointId") },
        formatExceptionUserFacing: (Context, Exception, String?) -> String = { _, e, fb -> fb ?: e.message ?: e.javaClass.simpleName },
        formatAppearanceSyncFailed: (Context, AppearanceSyncState.Failed) -> String = { _, s -> s.toString() },
        offlineBuildStudioStorageContributor: (File, () -> DeviceTierDefaults) -> ExternalStorageContributor = offlineBuildStudioStorageContributorImpl,
        flushOfflineBuildStudioAutosave: (ViewerHost) -> Unit = { _ -> },
        mcpUiIsActivityRegistered: () -> Boolean = { false },
        mcpUiTree: suspend (Int, Int, Boolean) -> McpUiTreeResult = { _, _, _ ->
            throw IllegalStateException("McpUiAutomation is not installed")
        },
        mcpUiCapture: suspend (Boolean, Boolean, Int) -> McpUiCaptureResult = { _, _, _ ->
            throw IllegalStateException("McpUiAutomation is not installed")
        },
        mcpUiInteract: suspend (McpUiInteractRequest) -> McpUiInteractResult = { request ->
            McpUiInteractResult(success = false, action = request.action, message = "McpUiAutomation is not installed")
        },
    ) {
        stringProviderImpl = stringProvider
        pluralProviderImpl = pluralProvider
        drawableProviderImpl = drawableProvider
        mipmapProviderImpl = mipmapProvider
        versionNameProviderImpl = versionNameProvider
        versionCodeProviderImpl = versionCodeProvider
        mainActivityClassProviderImpl = mainActivityClassProvider
        bubbleChatActivityClassProviderImpl = bubbleChatActivityClassProvider
        launcherShortcutActivityClassProviderImpl = launcherShortcutActivityClassProvider
        hostOrNullProviderImpl = hostOrNullProvider
        deviceHardwareProfileProviderImpl = deviceHardwareProfileProvider
        deviceTierProviderImpl = deviceTierProvider
        deviceTierDefaultsProviderImpl = deviceTierDefaultsProvider
        enqueueLocaleRefreshImpl = enqueueLocaleRefresh
        updateRuntimeDeviceTierImpl = updateRuntimeDeviceTier
        pushPresenceWidgetUpdateImpl = pushPresenceWidgetUpdate
        resolvePaletteKeyImpl = resolvePaletteKey
        isKnownPaletteKeyImpl = isKnownPaletteKey
        resolveLayoutPackKeyImpl = resolveLayoutPackKey
        resolveLayoutPackMotionProfileImpl = resolveLayoutPackMotionProfile
        resolveLayoutPackNavChromeImpl = resolveLayoutPackNavChrome
        notecardAssetTypeLabelImpl = notecardAssetTypeLabel
        formatAutoReconnectStatusImpl = formatAutoReconnectStatus
        formatSaveOutfitResultImpl = formatSaveOutfitResult
        wearableTypeLabelResImpl = wearableTypeLabelRes
        attachmentPointLabelUiTextImpl = attachmentPointLabelUiText
        formatExceptionUserFacingImpl = formatExceptionUserFacing
        formatAppearanceSyncFailedImpl = formatAppearanceSyncFailed
        offlineBuildStudioStorageContributorImpl = offlineBuildStudioStorageContributor
        flushOfflineBuildStudioAutosaveImpl = flushOfflineBuildStudioAutosave
        mcpUiIsActivityRegisteredImpl = mcpUiIsActivityRegistered
        mcpUiTreeImpl = mcpUiTree
        mcpUiCaptureImpl = mcpUiCapture
        mcpUiInteractImpl = mcpUiInteract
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

    fun versionName(): String {
        ensureDiscovered()
        return runCatching { versionNameProviderImpl() }.getOrDefault("")
    }

    fun versionCode(): Int {
        ensureDiscovered()
        return runCatching { versionCodeProviderImpl() }.getOrDefault(0)
    }

    fun mainActivityIntent(context: Context): Intent {
        ensureDiscovered()
        val cls = mainActivityClassProviderImpl()
        return if (cls != null) Intent(context, cls) else Intent(Intent.ACTION_MAIN).setPackage(context.packageName)
    }

    fun mainActivityViewIntent(context: Context, uri: android.net.Uri): Intent {
        ensureDiscovered()
        val cls = mainActivityClassProviderImpl()
        return if (cls != null) {
            Intent(Intent.ACTION_VIEW, uri, context, cls)
        } else {
            Intent(Intent.ACTION_VIEW, uri).setPackage(context.packageName)
        }
    }

    fun bubbleChatActivityIntent(context: Context): Intent {
        ensureDiscovered()
        val cls = bubbleChatActivityClassProviderImpl()
        return if (cls != null) Intent(context, cls) else Intent(Intent.ACTION_MAIN).setPackage(context.packageName)
    }

    fun launcherShortcutActivityIntent(context: Context): Intent {
        ensureDiscovered()
        val cls = launcherShortcutActivityClassProviderImpl()
        return if (cls != null) Intent(context, cls) else Intent(Intent.ACTION_MAIN).setPackage(context.packageName)
    }

    fun hostOrNull(context: Context): ViewerHost? {
        ensureDiscovered()
        return runCatching { hostOrNullProviderImpl(context) }.getOrNull()
    }

    fun deviceHardwareProfile(context: Context): DeviceHardwareProfile? {
        ensureDiscovered()
        return runCatching { deviceHardwareProfileProviderImpl(context) }.getOrNull()
    }

    fun deviceTier(context: Context): DeviceTier? {
        ensureDiscovered()
        return runCatching { deviceTierProviderImpl(context) }.getOrNull()
    }

    fun deviceTierDefaults(context: Context): DeviceTierDefaults? {
        ensureDiscovered()
        return runCatching { deviceTierDefaultsProviderImpl(context) }.getOrNull()
    }

    fun enqueueLocaleRefresh(context: Context): Boolean {
        ensureDiscovered()
        return runCatching { enqueueLocaleRefreshImpl(context) }.getOrDefault(false)
    }

    fun updateRuntimeDeviceTier(
        context: Context,
        profile: DeviceHardwareProfile,
        tier: DeviceTier,
    ) {
        ensureDiscovered()
        val _ = runCatching { updateRuntimeDeviceTierImpl(context, profile, tier) }
    }

    fun pushPresenceWidgetUpdate(context: Context) {
        ensureDiscovered()
        val _ = runCatching { pushPresenceWidgetUpdateImpl(context) }
    }

    fun resolvePaletteKey(key: String): String {
        ensureDiscovered()
        return runCatching { resolvePaletteKeyImpl(key) }.getOrDefault(key)
    }

    fun isKnownPaletteKey(key: String): Boolean {
        ensureDiscovered()
        return runCatching { isKnownPaletteKeyImpl(key) }.getOrDefault(true)
    }

    fun resolveLayoutPackKey(key: String): String {
        ensureDiscovered()
        return runCatching { resolveLayoutPackKeyImpl(key) }.getOrDefault(key)
    }

    fun resolveLayoutPackMotionProfile(key: String): MotionProfile {
        ensureDiscovered()
        return runCatching { resolveLayoutPackMotionProfileImpl(key) }.getOrDefault(MotionProfile.STANDARD)
    }

    fun resolveLayoutPackNavChrome(key: String): app.linkpoint.viewer.theme.NavChrome {
        ensureDiscovered()
        return runCatching { resolveLayoutPackNavChromeImpl(key) }.getOrDefault(app.linkpoint.viewer.theme.NavChrome.BOTTOM_DOCK)
    }

    fun notecardAssetTypeLabel(
        context: Context,
        assetType: Int,
    ): String {
        ensureDiscovered()
        return runCatching { notecardAssetTypeLabelImpl(context, assetType) }.getOrDefault("Item")
    }

    fun formatAutoReconnectStatus(
        context: Context,
        state: AutoReconnectState,
    ): String? {
        ensureDiscovered()
        return runCatching { formatAutoReconnectStatusImpl(context, state) }.getOrNull()
    }

    fun formatSaveOutfitResult(result: SaveOutfitResult): UiText {
        ensureDiscovered()
        return formatSaveOutfitResultImpl(result)
    }

    @StringRes
    fun wearableTypeLabelRes(type: WearableType): Int {
        ensureDiscovered()
        return wearableTypeLabelResImpl(type)
    }

    fun attachmentPointLabelUiText(pointId: Int): UiText {
        ensureDiscovered()
        return attachmentPointLabelUiTextImpl(pointId)
    }

    fun formatExceptionUserFacing(
        context: Context,
        error: Exception,
        fallbackMessage: String? = null,
    ): String {
        ensureDiscovered()
        return formatExceptionUserFacingImpl(context, error, fallbackMessage)
    }

    fun formatAppearanceSyncFailed(
        context: Context,
        failed: AppearanceSyncState.Failed,
    ): String {
        ensureDiscovered()
        return formatAppearanceSyncFailedImpl(context, failed)
    }

    fun offlineBuildStudioStorageContributor(
        filesDir: File,
        tierDefaultsProvider: () -> DeviceTierDefaults,
    ): ExternalStorageContributor {
        ensureDiscovered()
        return offlineBuildStudioStorageContributorImpl(filesDir, tierDefaultsProvider)
    }

    fun flushOfflineBuildStudioAutosave(host: ViewerHost) {
        ensureDiscovered()
        val _ = runCatching { flushOfflineBuildStudioAutosaveImpl(host) }
    }

    fun mcpUiIsActivityRegistered(): Boolean {
        ensureDiscovered()
        return runCatching { mcpUiIsActivityRegisteredImpl() }.getOrDefault(false)
    }

    suspend fun mcpUiTree(
        maxNodes: Int = 400,
        maxDepth: Int = 32,
        includeDiagnostics: Boolean = true,
    ): McpUiTreeResult {
        ensureDiscovered()
        return mcpUiTreeImpl(maxNodes, maxDepth, includeDiagnostics)
    }

    suspend fun mcpUiCapture(
        redactSensitive: Boolean = true,
        redactChat: Boolean = false,
        maxWidthPx: Int = 1080,
    ): McpUiCaptureResult {
        ensureDiscovered()
        return mcpUiCaptureImpl(redactSensitive, redactChat, maxWidthPx)
    }

    suspend fun mcpUiInteract(request: McpUiInteractRequest): McpUiInteractResult {
        ensureDiscovered()
        return mcpUiInteractImpl(request)
    }
}
