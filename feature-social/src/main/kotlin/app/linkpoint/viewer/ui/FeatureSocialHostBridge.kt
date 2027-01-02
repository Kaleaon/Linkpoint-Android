package app.linkpoint.viewer.ui

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import app.linkpoint.core.tools.PairingPayload
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.ScheduledGroupNotice
import app.linkpoint.viewer.ui.components.UnifiedSoundSection
import app.linkpoint.viewer.ui.qr.ResidentPassSheetMode
import java.util.UUID

/**
 * Host bridge supplying cross-feature sheets and app-level coordinators to `:feature-social`
 * (such as translation language picker, QR pass sheets/scanner, sound sheets, and scheduled
 * group notices).
 *
 * Installed automatically by `:app`'s `AppViewerHostBridge.installIfNeeded()`. Defaults to no-op
 * composables in standalone `:feature-social` unit tests.
 */
object FeatureSocialHostBridge {
    interface Modals {
        @Composable
        fun TranslationTargetLanguageSheet(
            selectedCode: String,
            onSelect: (String) -> Unit,
            onDismiss: () -> Unit,
            title: String? = null,
            followsAppLanguage: Boolean = false,
            onSelectFollowAppLanguage: (() -> Unit)? = null,
        ) {
        }

        @Composable
        fun UnifiedSoundSheetDialog(
            host: ViewerHost,
            onDismiss: () -> Unit,
            modifier: Modifier = Modifier,
            initialSection: UnifiedSoundSection = UnifiedSoundSection.MASTER,
        ) {
        }

        @Composable
        fun UiSoundInventoryPickerDialog(
            host: ViewerHost,
            subtitleOverride: String? = null,
            onSelectSound: (UUID) -> Unit,
            onSelectSoundWithName: ((UUID, String) -> Unit)? = null,
            onDismiss: () -> Unit,
        ) {
        }

        @Composable
        fun rememberQrScannerLauncher(
            onPayloadScanned: (PairingPayload) -> Unit,
            onScanError: (String) -> Unit,
        ): () -> Unit = {}

        @Composable
        fun GroupPassSheet(
            groupId: UUID,
            groupName: String,
            onCopyPayload: (String) -> Unit,
            onDismiss: () -> Unit,
            onScanQrClick: (() -> Unit)? = null,
        ) {
        }

        @Composable
        fun ResidentPassSheet(
            agentId: UUID,
            displayName: String,
            allowRequestLinden: Boolean,
            initialMode: ResidentPassSheetMode = ResidentPassSheetMode.RESIDENT_PASS,
            onCopyPayload: (payload: String, isPaymentRequest: Boolean) -> Unit,
            onDismiss: () -> Unit,
            onScanQrClick: (() -> Unit)? = null,
        ) {
        }

        fun resolveScheduledNoticeAccountScope(host: ViewerHost): String = host.activeAccountKey()

        fun scheduleGroupNotice(
            context: Context,
            accountScope: String,
            groupId: UUID,
            groupName: String,
            subject: String,
            body: String,
            attachmentItemId: String?,
            attachmentName: String?,
            scheduledAtMs: Long,
        ) {
        }

        suspend fun sendScheduledGroupNoticeNow(
            context: Context,
            host: ViewerHost,
            notice: ScheduledGroupNotice,
        ): Result<Unit> = Result.success(Unit)

        fun cancelAndDeleteScheduledGroupNotice(
            context: Context,
            accountScope: String,
            noticeId: String,
        ) {
        }
    }

    private object NoOpModals : Modals

    @Volatile
    var modals: Modals = NoOpModals
        private set

    fun install(modals: Modals) {
        this.modals = modals
    }
}
