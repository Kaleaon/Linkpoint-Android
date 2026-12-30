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
import app.linkpoint.viewer.ui.ChatIntelligenceSettingsPanel
import app.linkpoint.viewer.ui.FeatureSettingsHostBridge
import app.linkpoint.viewer.ui.FirebaseAccountSettingsPanel
import app.linkpoint.viewer.ui.LoginStartupOverlay
import app.linkpoint.viewer.ui.LovenseControlSheet
import app.linkpoint.viewer.ui.LslBridgeControlsContent
import app.linkpoint.viewer.ui.MeshAssetIntegrityScannerPanel
import app.linkpoint.viewer.ui.OfflineHubAccountOption
import app.linkpoint.viewer.ui.OfflineLandmarkItem
import app.linkpoint.viewer.ui.PostDisconnectChatSheet
import app.linkpoint.viewer.ui.RegionDebugConsoleHostSheet
import app.linkpoint.viewer.ui.ResidentPickerDialog
import app.linkpoint.viewer.ui.RlvaAuditSheet
import app.linkpoint.viewer.ui.StartupOverlay
import app.linkpoint.viewer.ui.TextureConsoleHostSheet
import app.linkpoint.viewer.ui.VisualComfortSettingsSection
import app.linkpoint.viewer.ui.VoiceMicrophoneInputCard
import app.linkpoint.viewer.ui.applySharedMediaWebViewMute
import app.linkpoint.viewer.ui.bindWebViewOverlayAudio
import app.linkpoint.viewer.ui.qr.QrPairingSheet
import app.linkpoint.viewer.ui.qr.QrSummaryRow
import app.linkpoint.viewer.ui.qr.ScannedLocalRegionConfirmDialog
import app.linkpoint.viewer.ui.qr.rememberQrScannerLauncher
import app.linkpoint.viewer.update.LoginUpdateStatusRow
import app.linkpoint.viewer.update.UpdateSettingsRow
import app.linkpoint.viewer.wrapKeyInterceptingWindowCallback
import java.util.UUID

internal object AppFeatureSettingsHostBridge {
    fun install() {
        FeatureSettingsHostBridge.install(
            object : FeatureSettingsHostBridge.Host {
                override fun wrapKeyInterceptingWindowCallback(
                    baseCallback: Window.Callback,
                    onGenericMotionEvent: (MotionEvent) -> Boolean,
                    onKeyEvent: (KeyEvent) -> Boolean,
                ): Window.Callback = wrapKeyInterceptingWindowCallback(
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
                ): Boolean = bindWebViewOverlayAudio(
                    webView = webView,
                    isPlaybackActive = isPlaybackActive,
                    isUserMuted = isUserMuted,
                    audioFocusCoordinator = audioFocusCoordinator,
                    onPausedByLifecycleOrFocus = onPausedByLifecycleOrFocus,
                )

                override fun applySharedMediaWebViewMute(webView: WebView, muted: Boolean) {
                    applySharedMediaWebViewMute(webView = webView, muted = muted)
                }

                @Composable
                override fun rememberQrScannerLauncher(
                    onPayloadScanned: (PairingPayload) -> Unit,
                    onScanError: (String) -> Unit,
                ): () -> Unit = app.linkpoint.viewer.ui.qr.rememberQrScannerLauncher(
                    onPayloadScanned = onPayloadScanned,
                    onScanError = onScanError,
                )

                @Composable
                override fun ScannedLocalRegionConfirmDialog(
                    payload: PairingPayload.LocalRegion,
                    onConfirm: () -> Unit,
                    onDismiss: () -> Unit,
                ) {
                    ScannedLocalRegionConfirmDialog(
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
                    QrPairingSheet(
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
                    VoiceMicrophoneInputCard(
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
                    ResidentPickerDialog(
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
                    MeshAssetIntegrityScannerPanel(
                        host = host,
                        onStatusNotice = onStatusNotice,
                    )
                }

                @Composable
                override fun RegionDebugConsoleHostSheet(
                    host: ViewerHost,
                    onDismiss: () -> Unit,
                ) {
                    RegionDebugConsoleHostSheet(
                        host = host,
                        onDismiss = onDismiss,
                    )
                }

                @Composable
                override fun TextureConsoleHostSheet(
                    host: ViewerHost,
                    onDismiss: () -> Unit,
                ) {
                    TextureConsoleHostSheet(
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
                    PostDisconnectChatSheet(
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
                    LoginStartupOverlay(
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
                    LoginUpdateStatusRow(host = host)
                }

                @Composable
                override fun UpdateSettingsRow(host: ViewerHost) {
                    UpdateSettingsRow(host = host)
                }

                @Composable
                override fun VisualComfortSettingsSection(host: ViewerHost) {
                    VisualComfortSettingsSection(host = host)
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
                    ChatIntelligenceSettingsPanel(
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
                    LovenseControlSheet(
                        host = host,
                        onClose = onClose,
                    )
                }

                @Composable
                override fun RlvaAuditSheet(
                    host: ViewerHost,
                    onClose: () -> Unit,
                ) {
                    RlvaAuditSheet(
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
                    LslBridgeControlsContent(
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
                    FirebaseAccountSettingsPanel(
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
