package app.linkpoint.viewer.host

import android.view.KeyEvent
import android.view.MotionEvent
import android.view.Window
import android.webkit.WebView
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import app.linkpoint.core.tools.LslBridgeConfig
import app.linkpoint.core.tools.LslBridgeStatusSnapshot
import app.linkpoint.core.tools.PairingPayload
import app.linkpoint.viewer.DisconnectNotice
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.audio.AppAudioFocusCoordinator
import app.linkpoint.viewer.theme.PaletteFamily
import app.linkpoint.viewer.ui.FeatureSettingsHostBridge
import app.linkpoint.viewer.ui.OfflineHubAccountOption
import app.linkpoint.viewer.ui.OfflineLandmarkItem
import app.linkpoint.viewer.ui.StartupOverlay
import app.linkpoint.viewer.ui.qr.QrSummaryRow
import java.util.UUID
import app.linkpoint.viewer.ui.ChatIntelligenceSettingsPanel as appChatIntelligenceSettingsPanel
import app.linkpoint.viewer.ui.FirebaseAccountSettingsPanel as appFirebaseAccountSettingsPanel
import app.linkpoint.viewer.ui.LoginStartupOverlay as appLoginStartupOverlay
import app.linkpoint.viewer.ui.LovenseControlSheet as appLovenseControlSheet
import app.linkpoint.viewer.ui.LslBridgeControlsContent as appLslBridgeControlsContent
import app.linkpoint.viewer.ui.MeshAssetIntegrityScannerPanel as appMeshAssetIntegrityScannerPanel
import app.linkpoint.viewer.ui.PostDisconnectChatSheet as appPostDisconnectChatSheet
import app.linkpoint.viewer.ui.RegionDebugConsoleHostSheet as appRegionDebugConsoleHostSheet
import app.linkpoint.viewer.ui.ResidentPickerDialog as appResidentPickerDialog
import app.linkpoint.viewer.ui.RlvaAuditSheet as appRlvaAuditSheet
import app.linkpoint.viewer.ui.TextureConsoleHostSheet as appTextureConsoleHostSheet
import app.linkpoint.viewer.ui.VisualComfortSettingsSection as appVisualComfortSettingsSection
import app.linkpoint.viewer.ui.VoiceMicrophoneInputCard as appVoiceMicrophoneInputCard
import app.linkpoint.viewer.ui.applySharedMediaWebViewMute as appApplySharedMediaWebViewMute
import app.linkpoint.viewer.ui.bindWebViewOverlayAudio as appBindWebViewOverlayAudio
import app.linkpoint.viewer.ui.qr.QrPairingSheet as appQrPairingSheet
import app.linkpoint.viewer.ui.qr.ScannedLocalRegionConfirmDialog as appScannedLocalRegionConfirmDialog
import app.linkpoint.viewer.ui.qr.rememberQrScannerLauncher as appRememberQrScannerLauncher
import app.linkpoint.viewer.ui.update.LoginUpdateStatusRow as appLoginUpdateStatusRow
import app.linkpoint.viewer.ui.update.UpdateSettingsRow as appUpdateSettingsRow
import app.linkpoint.viewer.wrapKeyInterceptingWindowCallback as appWrapKeyInterceptingWindowCallback

internal object AppFeatureSettingsHostBridge {
    fun install() {
        FeatureSettingsHostBridge.install(
            object : FeatureSettingsHostBridge.Host {
                override fun wrapKeyInterceptingWindowCallback(
                    baseCallback: Window.Callback,
                    onGenericMotionEvent: (MotionEvent) -> Boolean,
                    onKeyEvent: (KeyEvent) -> Boolean,
                ): Window.Callback = appWrapKeyInterceptingWindowCallback(
                    baseCallback = baseCallback,
                    onGenericMotionEvent = onGenericMotionEvent,
                    onKeyEvent = onKeyEvent,
                )

                @Composable
                override fun bindWebViewOverlayAudio(
                    webView: WebView?,
                    isPlaybackActive: Boolean,
                    isUserMuted: Boolean,
                    audioFocusCoordinator: AppAudioFocusCoordinator?,
                    onPausedByLifecycleOrFocus: () -> Unit,
                ): Boolean = appBindWebViewOverlayAudio(
                    webView = webView,
                    isPlaybackActive = isPlaybackActive,
                    isUserMuted = isUserMuted,
                    audioFocusCoordinator = audioFocusCoordinator,
                    onPausedByLifecycleOrFocus = onPausedByLifecycleOrFocus,
                )

                override fun applySharedMediaWebViewMute(webView: WebView, muted: Boolean) {
                    appApplySharedMediaWebViewMute(webView = webView, muted = muted)
                }

                @Composable
                override fun rememberQrScannerLauncher(
                    onPayloadScanned: (PairingPayload) -> Unit,
                    onScanError: (String) -> Unit,
                ): () -> Unit = appRememberQrScannerLauncher(
                    onPayloadScanned = onPayloadScanned,
                    onScanError = onScanError,
                )

                @Composable
                override fun ScannedLocalRegionConfirmDialog(
                    payload: PairingPayload.LocalRegion,
                    onConfirm: () -> Unit,
                    onDismiss: () -> Unit,
                ) {
                    appScannedLocalRegionConfirmDialog(
                        payload = payload,
                        onConfirm = onConfirm,
                        onDismiss = onDismiss,
                    )
                }

                @Composable
                override fun QrPairingSheet(
                    title: String,
                    qrPayload: String?,
                    summaryRows: List<Pair<String, String>>,
                    isSensitive: Boolean,
                    copyActionLabel: String,
                    onCopyClick: () -> Unit,
                    onDismiss: () -> Unit,
                ) {
                    appQrPairingSheet(
                        title = title,
                        qrPayload = qrPayload,
                        summaryRows = summaryRows.map { (label, value) -> QrSummaryRow(label, value) },
                        isSensitive = isSensitive,
                        copyActionLabel = copyActionLabel,
                        onCopyClick = onCopyClick,
                        onDismiss = onDismiss,
                    )
                }

                @Composable
                override fun VoiceMicrophoneInputCard(
                    host: ViewerHost,
                    showSectionTitle: Boolean,
                ) {
                    appVoiceMicrophoneInputCard(
                        host = host,
                        showSectionTitle = showSectionTitle,
                    )
                }

                @Composable
                override fun ResidentPickerDialog(
                    host: ViewerHost,
                    dialogTitleOverride: String?,
                    onDismiss: () -> Unit,
                    onConfirmShare: (recipientId: UUID, recipientName: String) -> Unit,
                ) {
                    appResidentPickerDialog(
                        target = null,
                        requiresNoCopyConfirm = false,
                        host = host,
                        dialogTitleOverride = dialogTitleOverride,
                        onDismiss = onDismiss,
                        onConfirmShare = onConfirmShare,
                    )
                }

                @Composable
                override fun MeshAssetIntegrityScannerPanel(
                    host: ViewerHost,
                    onStatusNotice: (String) -> Unit,
                ) {
                    appMeshAssetIntegrityScannerPanel(
                        host = host,
                        onStatusNotice = onStatusNotice,
                    )
                }

                @Composable
                override fun RegionDebugConsoleHostSheet(
                    host: ViewerHost,
                    onDismiss: () -> Unit,
                ) {
                    appRegionDebugConsoleHostSheet(
                        host = host,
                        onDismiss = onDismiss,
                    )
                }

                @Composable
                override fun TextureConsoleHostSheet(
                    host: ViewerHost,
                    onDismiss: () -> Unit,
                ) {
                    appTextureConsoleHostSheet(
                        host = host,
                        onDismiss = onDismiss,
                    )
                }

                @Composable
                override fun PostDisconnectChatSheet(
                    host: ViewerHost,
                    notice: DisconnectNotice,
                    reconnectLabel: String,
                    canReconnect: Boolean,
                    onDismiss: () -> Unit,
                    onReconnect: () -> Unit,
                ) {
                    appPostDisconnectChatSheet(
                        host = host,
                        notice = notice,
                        reconnectLabel = reconnectLabel,
                        canReconnect = canReconnect,
                        onDismiss = onDismiss,
                        onReconnect = onReconnect,
                    )
                }

                @Composable
                override fun LoginStartupOverlay(
                    host: ViewerHost,
                    startupOverlay: StartupOverlay,
                    gridKey: String,
                    name: String,
                    onBack: () -> Unit,
                    onNavigateOverlay: (StartupOverlay) -> Unit,
                    onOpenDiagnosticsFromDev: () -> Unit,
                    onOpenMcpFromDev: () -> Unit,
                    onConnectAndTeleport: (OfflineHubAccountOption, OfflineLandmarkItem) -> Unit,
                ) {
                    appLoginStartupOverlay(
                        host = host,
                        startupOverlay = startupOverlay,
                        gridKey = gridKey,
                        name = name,
                        onBack = onBack,
                        onNavigateOverlay = onNavigateOverlay,
                        onOpenDiagnosticsFromDev = onOpenDiagnosticsFromDev,
                        onOpenMcpFromDev = onOpenMcpFromDev,
                        onConnectAndTeleport = onConnectAndTeleport,
                    )
                }

                @Composable
                override fun LoginUpdateStatusRow(host: ViewerHost) {
                    appLoginUpdateStatusRow(host = host)
                }

                @Composable
                override fun UpdateSettingsRow(host: ViewerHost) {
                    appUpdateSettingsRow(host = host)
                }

                @Composable
                override fun VisualComfortSettingsSection(host: ViewerHost) {
                    appVisualComfortSettingsSection(host = host)
                }

                @Composable
                override fun ChatIntelligenceSettingsPanel(
                    host: ViewerHost,
                    presetGroup: PaletteFamily,
                    collapsible: Boolean,
                    expanded: Boolean,
                    onToggleExpanded: (() -> Unit)?,
                    collapseToggleTestTag: String?,
                ) {
                    appChatIntelligenceSettingsPanel(
                        host = host,
                        presetGroup = presetGroup,
                        collapsible = collapsible,
                        expanded = expanded,
                        onToggleExpanded = onToggleExpanded,
                        collapseToggleTestTag = collapseToggleTestTag,
                    )
                }

                @Composable
                override fun LovenseControlSheet(
                    host: ViewerHost,
                    onClose: () -> Unit,
                ) {
                    appLovenseControlSheet(
                        host = host,
                        onClose = onClose,
                    )
                }

                @Composable
                override fun RlvaAuditSheet(
                    host: ViewerHost,
                    onClose: () -> Unit,
                ) {
                    appRlvaAuditSheet(
                        host = host,
                        onClose = onClose,
                    )
                }

                @Composable
                override fun LslBridgeControlsContent(
                    config: LslBridgeConfig,
                    status: LslBridgeStatusSnapshot,
                    rlvaCanFly: Boolean,
                    showEnableToggle: Boolean,
                    onSetEnabled: (Boolean) -> Unit,
                    onSetFlightAssist: (Boolean) -> Unit,
                    onSetMoveLock: (Boolean) -> Unit,
                    onSetMoveLockAutoRelease: (Boolean) -> Unit,
                    onReconnect: () -> Unit,
                    modifier: Modifier,
                ) {
                    appLslBridgeControlsContent(
                        config = config,
                        status = status,
                        rlvaCanFly = rlvaCanFly,
                        showEnableToggle = showEnableToggle,
                        onSetEnabled = onSetEnabled,
                        onSetFlightAssist = onSetFlightAssist,
                        onSetMoveLock = onSetMoveLock,
                        onSetMoveLockAutoRelease = onSetMoveLockAutoRelease,
                        onReconnect = onReconnect,
                        modifier = modifier,
                    )
                }

                @Composable
                override fun FirebaseAccountSettingsPanel(
                    accentColor: Color,
                    collapsible: Boolean,
                    expanded: Boolean,
                    onToggleExpanded: (() -> Unit)?,
                    collapseToggleTestTag: String?,
                ) {
                    appFirebaseAccountSettingsPanel(
                        accentColor = accentColor,
                        collapsible = collapsible,
                        expanded = expanded,
                        onToggleExpanded = onToggleExpanded,
                        collapseToggleTestTag = collapseToggleTestTag,
                    )
                }
            },
        )
    }
}
