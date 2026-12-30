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
import app.linkpoint.viewer.ui.ChatIntelligenceSettingsPanel as UiChatIntelligenceSettingsPanel
import app.linkpoint.viewer.ui.FirebaseAccountSettingsPanel as UiFirebaseAccountSettingsPanel
import app.linkpoint.viewer.ui.LoginStartupOverlay as UiLoginStartupOverlay
import app.linkpoint.viewer.ui.LovenseControlSheet as UiLovenseControlSheet
import app.linkpoint.viewer.ui.LslBridgeControlsContent as UiLslBridgeControlsContent
import app.linkpoint.viewer.ui.MeshAssetIntegrityScannerPanel as UiMeshAssetIntegrityScannerPanel
import app.linkpoint.viewer.ui.PostDisconnectChatSheet as UiPostDisconnectChatSheet
import app.linkpoint.viewer.ui.RegionDebugConsoleHostSheet as UiRegionDebugConsoleHostSheet
import app.linkpoint.viewer.ui.ResidentPickerDialog as UiResidentPickerDialog
import app.linkpoint.viewer.ui.RlvaAuditSheet as UiRlvaAuditSheet
import app.linkpoint.viewer.ui.TextureConsoleHostSheet as UiTextureConsoleHostSheet
import app.linkpoint.viewer.ui.VisualComfortSettingsSection as UiVisualComfortSettingsSection
import app.linkpoint.viewer.ui.VoiceMicrophoneInputCard as UiVoiceMicrophoneInputCard
import app.linkpoint.viewer.ui.applySharedMediaWebViewMute as uiApplySharedMediaWebViewMute
import app.linkpoint.viewer.ui.bindWebViewOverlayAudio as uiBindWebViewOverlayAudio
import app.linkpoint.viewer.ui.qr.QrPairingSheet as UiQrPairingSheet
import app.linkpoint.viewer.ui.qr.ScannedLocalRegionConfirmDialog as UiScannedLocalRegionConfirmDialog
import app.linkpoint.viewer.ui.qr.rememberQrScannerLauncher as uiRememberQrScannerLauncher
import app.linkpoint.viewer.update.LoginUpdateStatusRow as UpdateLoginUpdateStatusRow
import app.linkpoint.viewer.update.UpdateSettingsRow as UpdateUpdateSettingsRow
import app.linkpoint.viewer.wrapKeyInterceptingWindowCallback as viewerWrapKeyInterceptingWindowCallback

internal object AppFeatureSettingsHostBridge {
    fun install() {
        FeatureSettingsHostBridge.install(
            object : FeatureSettingsHostBridge.Host {
                override fun wrapKeyInterceptingWindowCallback(
                    baseCallback: Window.Callback,
                    onGenericMotionEvent: (MotionEvent) -> Boolean,
                    onKeyEvent: (KeyEvent) -> Boolean,
                ): Window.Callback = viewerWrapKeyInterceptingWindowCallback(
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
                ): Boolean = uiBindWebViewOverlayAudio(
                    webView = webView,
                    isPlaybackActive = isPlaybackActive,
                    isUserMuted = isUserMuted,
                    audioFocusCoordinator = audioFocusCoordinator,
                    onPausedByLifecycleOrFocus = onPausedByLifecycleOrFocus,
                )

                override fun applySharedMediaWebViewMute(webView: WebView, muted: Boolean) {
                    uiApplySharedMediaWebViewMute(webView = webView, muted = muted)
                }

                @Composable
                override fun rememberQrScannerLauncher(
                    onPayloadScanned: (PairingPayload) -> Unit,
                    onScanError: (String) -> Unit,
                ): () -> Unit = uiRememberQrScannerLauncher(
                    onPayloadScanned = onPayloadScanned,
                    onScanError = onScanError,
                )

                @Composable
                override fun ScannedLocalRegionConfirmDialog(
                    payload: PairingPayload.LocalRegion,
                    onConfirm: () -> Unit,
                    onDismiss: () -> Unit,
                ) {
                    UiScannedLocalRegionConfirmDialog(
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
                    UiQrPairingSheet(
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
                    UiVoiceMicrophoneInputCard(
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
                    UiResidentPickerDialog(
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
                    UiMeshAssetIntegrityScannerPanel(
                        host = host,
                        onStatusNotice = onStatusNotice,
                    )
                }

                @Composable
                override fun RegionDebugConsoleHostSheet(
                    host: ViewerHost,
                    onDismiss: () -> Unit,
                ) {
                    UiRegionDebugConsoleHostSheet(
                        host = host,
                        onDismiss = onDismiss,
                    )
                }

                @Composable
                override fun TextureConsoleHostSheet(
                    host: ViewerHost,
                    onDismiss: () -> Unit,
                ) {
                    UiTextureConsoleHostSheet(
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
                    UiPostDisconnectChatSheet(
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
                    UiLoginStartupOverlay(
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
                    UpdateLoginUpdateStatusRow(host = host)
                }

                @Composable
                override fun UpdateSettingsRow(host: ViewerHost) {
                    UpdateUpdateSettingsRow(host = host)
                }

                @Composable
                override fun VisualComfortSettingsSection(host: ViewerHost) {
                    UiVisualComfortSettingsSection(host = host)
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
                    UiChatIntelligenceSettingsPanel(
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
                    UiLovenseControlSheet(
                        host = host,
                        onClose = onClose,
                    )
                }

                @Composable
                override fun RlvaAuditSheet(
                    host: ViewerHost,
                    onClose: () -> Unit,
                ) {
                    UiRlvaAuditSheet(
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
                    UiLslBridgeControlsContent(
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
                    UiFirebaseAccountSettingsPanel(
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
