package app.linkpoint.viewer.host

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import app.linkpoint.core.tools.PairingPayload
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.ScheduledGroupNotice
import app.linkpoint.viewer.groups.ScheduledGroupNoticeCoordinator
import app.linkpoint.viewer.groups.ViewerHostScheduledNoticeAdapter
import app.linkpoint.viewer.ui.FeatureSocialHostBridge
import app.linkpoint.viewer.ui.components.UnifiedSoundSection
import app.linkpoint.viewer.ui.qr.ResidentPassSheetMode
import java.util.UUID
import app.linkpoint.viewer.ui.TranslationTargetLanguageSheet as FeatureTranslationTargetLanguageSheet
import app.linkpoint.viewer.ui.UiSoundInventoryPickerDialog as AppUiSoundInventoryPickerDialog
import app.linkpoint.viewer.ui.components.UnifiedSoundSheetDialog as AppUnifiedSoundSheetDialog
import app.linkpoint.viewer.ui.qr.GroupPassSheet as AppGroupPassSheet
import app.linkpoint.viewer.ui.qr.ResidentPassSheet as AppResidentPassSheet
import app.linkpoint.viewer.ui.qr.rememberQrScannerLauncher as appRememberQrScannerLauncher

internal object AppFeatureSocialHostBridge {
    fun install() {
        FeatureSocialHostBridge.install(
            object : FeatureSocialHostBridge.Modals {
                @Composable
                override fun TranslationTargetLanguageSheet(
                    selectedCode: String,
                    onSelect: (String) -> Unit,
                    onDismiss: () -> Unit,
                    title: String?,
                    followsAppLanguage: Boolean,
                    onSelectFollowAppLanguage: (() -> Unit)?,
                ) {
                    FeatureTranslationTargetLanguageSheet(
                        selectedCode = selectedCode,
                        onSelect = onSelect,
                        onDismiss = onDismiss,
                        title = title,
                        followsAppLanguage = followsAppLanguage,
                        onSelectFollowAppLanguage = onSelectFollowAppLanguage,
                    )
                }

                @Composable
                override fun UnifiedSoundSheetDialog(
                    host: ViewerHost,
                    onDismiss: () -> Unit,
                    modifier: Modifier,
                    initialSection: UnifiedSoundSection,
                ) {
                    AppUnifiedSoundSheetDialog(
                        host = host,
                        onDismiss = onDismiss,
                        modifier = modifier,
                        initialSection = initialSection,
                    )
                }

                @Composable
                override fun UiSoundInventoryPickerDialog(
                    host: ViewerHost,
                    subtitleOverride: String?,
                    onSelectSound: (UUID) -> Unit,
                    onSelectSoundWithName: ((UUID, String) -> Unit)?,
                    onDismiss: () -> Unit,
                ) {
                    AppUiSoundInventoryPickerDialog(
                        host = host,
                        effect = null,
                        subtitleOverride = subtitleOverride,
                        onSelectSound = onSelectSound,
                        onSelectSoundWithName = onSelectSoundWithName,
                        onDismiss = onDismiss,
                    )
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
                override fun GroupPassSheet(
                    groupId: UUID,
                    groupName: String,
                    onCopyPayload: (String) -> Unit,
                    onDismiss: () -> Unit,
                    onScanQrClick: (() -> Unit)?,
                ) {
                    AppGroupPassSheet(
                        groupId = groupId,
                        groupName = groupName,
                        onCopyPayload = onCopyPayload,
                        onDismiss = onDismiss,
                        onScanQrClick = onScanQrClick,
                    )
                }

                @Composable
                override fun ResidentPassSheet(
                    agentId: UUID,
                    displayName: String,
                    allowRequestLinden: Boolean,
                    initialMode: ResidentPassSheetMode,
                    onCopyPayload: (payload: String, isPaymentRequest: Boolean) -> Unit,
                    onDismiss: () -> Unit,
                    onScanQrClick: (() -> Unit)?,
                ) {
                    AppResidentPassSheet(
                        agentId = agentId,
                        displayName = displayName,
                        allowRequestLinden = allowRequestLinden,
                        initialMode = initialMode,
                        onCopyPayload = onCopyPayload,
                        onDismiss = onDismiss,
                        onScanQrClick = onScanQrClick,
                    )
                }

                override fun resolveScheduledNoticeAccountScope(host: ViewerHost): String = ScheduledGroupNoticeCoordinator.resolveAccountScope(host)

                override fun scheduleGroupNotice(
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
                    val _ = ScheduledGroupNoticeCoordinator.scheduleNotice(
                        context = context,
                        accountScope = accountScope,
                        groupId = groupId,
                        groupName = groupName,
                        subject = subject,
                        body = body,
                        attachmentItemId = attachmentItemId,
                        attachmentName = attachmentName,
                        scheduledAtMs = scheduledAtMs,
                    )
                }

                override suspend fun sendScheduledGroupNoticeNow(
                    context: Context,
                    host: ViewerHost,
                    notice: ScheduledGroupNotice,
                ): Result<Unit> = ScheduledGroupNoticeCoordinator.sendScheduledNoticeNow(
                    context = context,
                    notice = notice,
                    session = ViewerHostScheduledNoticeAdapter(host),
                )

                override fun cancelAndDeleteScheduledGroupNotice(
                    context: Context,
                    accountScope: String,
                    noticeId: String,
                ) {
                    val _ = ScheduledGroupNoticeCoordinator.cancelAndDeleteNotice(
                        context = context,
                        accountScope = accountScope,
                        noticeId = noticeId,
                    )
                }
            },
        )
    }
}
