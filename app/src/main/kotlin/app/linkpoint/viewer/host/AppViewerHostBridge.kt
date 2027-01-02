package app.linkpoint.viewer.host

import android.content.Context
import app.linkpoint.viewer.BubbleChatActivity
import app.linkpoint.viewer.BuildConfig
import app.linkpoint.viewer.LauncherShortcutActivity
import app.linkpoint.viewer.LinkpointApp
import app.linkpoint.viewer.MainActivity
import app.linkpoint.viewer.McpUiAutomation
import app.linkpoint.viewer.OfflineBuildStudioController
import app.linkpoint.viewer.flushOfflineBuildStudioIfInitialized
import app.linkpoint.viewer.groups.ScheduledGroupNoticeCoordinator
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.BulkUploadControllerStore
import app.linkpoint.viewer.ui.NotecardReaderLogic
import app.linkpoint.viewer.ui.attachmentPointLabelUiText
import app.linkpoint.viewer.ui.formatLocalized
import app.linkpoint.viewer.ui.formatSaveOutfitResultMessage
import app.linkpoint.viewer.ui.formatStatusLocalized
import app.linkpoint.viewer.ui.labelRes
import app.linkpoint.viewer.ui.toUserFacingError
import app.linkpoint.viewer.widgets.EconomyGlanceWidget
import app.linkpoint.viewer.widgets.PresenceGlanceWidget
import app.linkpoint.viewer.widgets.QuickActionsGlanceWidget

/**
 * `:app`-side implementation of [ViewerHostBridge], binding `:viewer-host` resource keys and
 * platform callbacks to `:app`'s `R.*` catalog, `LinkpointApp`, activities, theme packs,
 * `PresenceGlanceWidget`, `OfflineBuildStudioController`, and `McpUiAutomation`.
 */
object AppViewerHostBridge {
    @Volatile
    private var installed: Boolean = false

    @JvmStatic
    fun installIfNeeded() {
        if (installed) return
        synchronized(this) {
            if (installed) return
            ViewerHostBridge.install(
                stringProvider = ViewerHostStringResourceProvider(AppViewerHostResources::resolveStringRes),
                pluralProvider = ViewerHostPluralResourceProvider(AppViewerHostResources::resolvePluralRes),
                drawableProvider = ViewerHostDrawableResourceProvider(AppViewerHostResources::resolveDrawableRes),
                mipmapProvider = ViewerHostMipmapResourceProvider(AppViewerHostResources::resolveMipmapRes),
                versionNameProvider = { BuildConfig.VERSION_NAME },
                versionCodeProvider = { BuildConfig.VERSION_CODE },
                mainActivityClassProvider = { MainActivity::class.java },
                bubbleChatActivityClassProvider = { BubbleChatActivity::class.java },
                launcherShortcutActivityClassProvider = { LauncherShortcutActivity::class.java },
                hostOrNullProvider = { context: Context ->
                    ((context as? LinkpointApp) ?: (context.applicationContext as? LinkpointApp))?.hostOrNull
                },
                deviceHardwareProfileProvider = { context: Context ->
                    ((context as? LinkpointApp) ?: (context.applicationContext as? LinkpointApp))?.deviceHardwareProfile
                },
                deviceTierProvider = { context: Context ->
                    ((context as? LinkpointApp) ?: (context.applicationContext as? LinkpointApp))?.deviceTier
                },
                deviceTierDefaultsProvider = { context: Context ->
                    ((context as? LinkpointApp) ?: (context.applicationContext as? LinkpointApp))?.deviceTierDefaults
                },
                enqueueLocaleRefresh = { context: Context ->
                    val app = (context as? LinkpointApp) ?: (context.applicationContext as? LinkpointApp)
                    if (app != null) {
                        app.enqueueLocaleRefresh(context)
                        true
                    } else {
                        false
                    }
                },
                updateRuntimeDeviceTier = { context, profile, tier ->
                    val app = (context as? LinkpointApp) ?: (context.applicationContext as? LinkpointApp)
                    app?.updateRuntimeDeviceTier(profile, tier)
                },
                pushPresenceWidgetUpdate = { context: Context ->
                    PresenceGlanceWidget.pushUpdate(context)
                },
                pushQuickActionsWidgetUpdate = { context: Context ->
                    QuickActionsGlanceWidget.pushUpdate(context)
                },
                pushEconomyWidgetUpdate = { context: Context ->
                    EconomyGlanceWidget.pushUpdate(context)
                },
                processDueScheduledGroupNotices = { context: Context ->
                    val _ = ScheduledGroupNoticeCoordinator.processDueNotices(context)
                },
                registerScheduledGroupNoticeHost = { host ->
                    ScheduledGroupNoticeCoordinator.registerActiveHost(host)
                },
                unregisterScheduledGroupNoticeHost = { host ->
                    ScheduledGroupNoticeCoordinator.unregisterActiveHost(host)
                },
                clearScheduledGroupNoticeSession = {
                    ScheduledGroupNoticeCoordinator.clearActiveHost()
                },
                resolvePaletteKey = { key -> Palettes.byKey(key).key },
                isKnownPaletteKey = { key -> key == Palettes.MATERIAL_YOU_KEY || Palettes.ALL.any { it.key == key } },
                resolveLayoutPackKey = { key -> LayoutPacks.byKey(key).key },
                resolveLayoutPackMotionProfile = { key -> LayoutPacks.byKey(key).motionProfile },
                resolveLayoutPackNavChrome = { key -> LayoutPacks.byKey(key).navChrome },
                notecardAssetTypeLabel = { context, assetType ->
                    context.getString(NotecardReaderLogic.typeLabelResForAssetType(assetType))
                },
                formatAutoReconnectStatus = { context, state ->
                    state.formatStatusLocalized(context)
                },
                formatSaveOutfitResult = { result -> formatSaveOutfitResultMessage(result) },
                wearableTypeLabelRes = { type -> type.labelRes() },
                attachmentPointLabelUiText = { pointId -> attachmentPointLabelUiText(pointId) },
                formatExceptionUserFacing = { context, error, fallbackMessage -> if (fallbackMessage != null) error.toUserFacingError(context, fallbackMessage = fallbackMessage) else error.toUserFacingError(context) },
                formatAppearanceSyncFailed = { context, failed -> failed.formatLocalized(context) },
                offlineBuildStudioStorageContributor = { filesDir, tierDefaultsProvider ->
                    OfflineBuildStudioController.storageContributor(filesDir, tierDefaultsProvider)
                },
                flushOfflineBuildStudioAutosave = { host ->
                    host.flushOfflineBuildStudioIfInitialized()
                },
                disposeBulkUploadController = { host ->
                    BulkUploadControllerStore.dispose(host)
                },
                mcpUiIsActivityRegistered = { McpUiAutomation.isActivityRegistered() },
                mcpUiTree = { maxNodes, maxDepth, includeDiagnostics ->
                    McpUiAutomation.uiTree(
                        maxNodes = maxNodes,
                        maxDepth = maxDepth,
                        includeDiagnostics = includeDiagnostics,
                    )
                },
                mcpUiCapture = { redactSensitive, redactChat, maxWidthPx ->
                    McpUiAutomation.captureUi(
                        redactSensitive = redactSensitive,
                        redactChat = redactChat,
                        maxWidthPx = maxWidthPx,
                    )
                },
                mcpUiInteract = { request -> McpUiAutomation.interact(request) },
            )
            ViewerResourceBridge.installNamedProviders(
                stringProvider = AppViewerUiNamedResources::resolveStringRes,
                pluralProvider = AppViewerUiNamedResources::resolvePluralRes,
                drawableProvider = AppViewerUiNamedResources::resolveDrawableRes,
                mipmapProvider = AppViewerUiNamedResources::resolveMipmapRes,
            )
            AppFeatureBuildStudioHostBridge.install()
            AppFeatureSettingsHostBridge.install()
            AppFeatureInventoryHostBridge.install()
            AppFeatureSocialHostBridge.install()
            AppFeatureWorldToolsHostBridge.install()
            installed = true
        }
    }
}
