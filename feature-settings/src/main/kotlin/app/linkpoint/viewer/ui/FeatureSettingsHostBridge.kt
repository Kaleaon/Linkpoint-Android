package app.linkpoint.viewer.ui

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
import java.util.UUID

/**
 * Host bridge supplying `:app`-owned sheets, dialogs, and platform helpers to `:feature-settings`
 * (such as QR scanner/pairing sheets, update status rows, Firebase account panel, developer
 * consoles, and audio/window wrappers).
 *
 * Installed automatically by `:app`'s `AppViewerHostBridge.installIfNeeded()`. Defaults to safe
 * no-op implementations in standalone `:feature-settings` unit tests.
 */
object FeatureSettingsHostBridge {
    interface Host {
        fun wrapKeyInterceptingWindowCallback(
            baseCallback: Window.Callback,
            onGenericMotionEvent: (MotionEvent) -> Boolean = { false },
            onKeyEvent: (KeyEvent) -> Boolean,
        ): Window.Callback = baseCallback

        @Composable
        fun bindWebViewOverlayAudio(
            webView: WebView?,
            isPlaybackActive: Boolean,
            isUserMuted: Boolean,
            audioFocusCoordinator: AppAudioFocusCoordinator?,
            onPausedByLifecycleOrFocus: () -> Unit = {},
        ): Boolean = isUserMuted

        fun applySharedMediaWebViewMute(webView: WebView, muted: Boolean) {
        }

        @Composable
        fun rememberQrScannerLauncher(
            onPayloadScanned: (PairingPayload) -> Unit,
            onScanError: (String) -> Unit,
        ): () -> Unit = {}

        @Composable
        fun ScannedLocalRegionConfirmDialog(
            payload: PairingPayload.LocalRegion,
            onConfirm: () -> Unit,
            onDismiss: () -> Unit,
        ) {
        }

        @Composable
        fun QrPairingSheet(
            title: String,
            qrPayload: String?,
            summaryRows: List<Pair<String, String>>,
            isSensitive: Boolean,
            copyActionLabel: String,
            onCopyClick: () -> Unit,
            onDismiss: () -> Unit,
        ) {
        }

        @Composable
        fun VoiceMicrophoneInputCard(
            host: ViewerHost,
            showSectionTitle: Boolean = true,
        ) {
        }

        @Composable
        fun ResidentPickerDialog(
            host: ViewerHost,
            dialogTitleOverride: String?,
            onDismiss: () -> Unit,
            onConfirmShare: (recipientId: UUID, recipientName: String) -> Unit,
        ) {
        }

        @Composable
        fun MeshAssetIntegrityScannerPanel(
            host: ViewerHost,
            onStatusNotice: (String) -> Unit = {},
        ) {
        }

        @Composable
        fun RegionDebugConsoleHostSheet(
            host: ViewerHost,
            onDismiss: () -> Unit,
        ) {
        }

        @Composable
        fun TextureConsoleHostSheet(
            host: ViewerHost,
            onDismiss: () -> Unit,
        ) {
        }

        @Composable
        fun PostDisconnectChatSheet(
            host: ViewerHost,
            notice: DisconnectNotice,
            reconnectLabel: String,
            canReconnect: Boolean,
            onDismiss: () -> Unit,
            onReconnect: () -> Unit,
        ) {
        }

        @Composable
        fun LoginStartupOverlay(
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
        }

        @Composable
        fun LoginUpdateStatusRow(host: ViewerHost) {
        }

        @Composable
        fun UpdateSettingsRow(host: ViewerHost) {
        }

        @Composable
        fun VisualComfortSettingsSection(host: ViewerHost) {
        }

        @Composable
        fun ChatIntelligenceSettingsPanel(
            host: ViewerHost,
            presetGroup: PaletteFamily,
            collapsible: Boolean,
            expanded: Boolean,
            onToggleExpanded: (() -> Unit)?,
            collapseToggleTestTag: String?,
        ) {
        }

        @Composable
        fun LovenseControlSheet(
            host: ViewerHost,
            onClose: () -> Unit,
        ) {
        }

        @Composable
        fun RlvaAuditSheet(
            host: ViewerHost,
            onClose: () -> Unit,
        ) {
        }

        @Composable
        fun LslBridgeControlsContent(
            config: LslBridgeConfig,
            status: LslBridgeStatusSnapshot,
            rlvaCanFly: Boolean,
            showEnableToggle: Boolean,
            onSetEnabled: (Boolean) -> Unit,
            onSetFlightAssist: (Boolean) -> Unit,
            onSetMoveLock: (Boolean) -> Unit,
            onSetMoveLockAutoRelease: (Boolean) -> Unit,
            onReconnect: () -> Unit,
            modifier: Modifier = Modifier,
        ) {
        }

        @Composable
        fun FirebaseAccountSettingsPanel(
            accentColor: Color,
            collapsible: Boolean,
            expanded: Boolean,
            onToggleExpanded: (() -> Unit)?,
            collapseToggleTestTag: String?,
        ) {
        }
    }

    private object NoOpHost : Host

    @Volatile
    var host: Host = NoOpHost
        private set

    fun install(host: Host) {
        this.host = host
    }
}
