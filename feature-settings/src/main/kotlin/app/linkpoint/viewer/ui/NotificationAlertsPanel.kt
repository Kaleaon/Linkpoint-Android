package app.linkpoint.viewer.ui

import android.app.Activity
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.media.RingtoneManager
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.IntentCompat
import androidx.core.net.toUri
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.viewer.BackgroundNotificationChannel
import app.linkpoint.viewer.BackgroundNotificationManager
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.activeDeliveryChannelAccountScope
import app.linkpoint.viewer.activeDeliveryChannelId
import app.linkpoint.viewer.activeDeliveryChannelRevision
import app.linkpoint.viewer.audio.UiSoundEffect
import app.linkpoint.viewer.audio.UiSoundRowEffectiveState
import app.linkpoint.viewer.data.NotificationToneUriValidator
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.SafReadGrantOwnership
import app.linkpoint.viewer.data.appUpdatesChannelRevision
import app.linkpoint.viewer.data.appUpdatesToneUri
import app.linkpoint.viewer.data.dndOverrideLostChannelIds
import app.linkpoint.viewer.data.friendPresenceLocalChat
import app.linkpoint.viewer.data.friendPresenceToast
import app.linkpoint.viewer.data.incomingVoiceCallChannelRevision
import app.linkpoint.viewer.data.incomingVoiceCallRingtoneUri
import app.linkpoint.viewer.data.missedVoiceCallChannelRevision
import app.linkpoint.viewer.data.missedVoiceCallToneUri
import app.linkpoint.viewer.data.notifyAppUpdates
import app.linkpoint.viewer.data.notifyEventReminders
import app.linkpoint.viewer.data.notifyGroupChat
import app.linkpoint.viewer.data.notifyIncomingVoiceCalls
import app.linkpoint.viewer.data.notifyInventoryOffers
import app.linkpoint.viewer.data.notifyLocalChat
import app.linkpoint.viewer.data.notifyMcpApprovals
import app.linkpoint.viewer.data.notifyMissedVoiceCalls
import app.linkpoint.viewer.data.notifyPrivateIm
import app.linkpoint.viewer.data.notifyRadarAlerts
import app.linkpoint.viewer.data.notifyVipFriendIm
import app.linkpoint.viewer.data.notifyWorldAlerts
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.resolveSavedAccountByScopeToken
import app.linkpoint.viewer.setLindenSalesMinThreshold
import app.linkpoint.viewer.setNotifyLindenSales
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.EntityActionButtonStyle
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedAccordionBodyContainer
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedEntityActionButton
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.ThemedRadioChipGroup
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import app.linkpoint.viewer.ui.components.linkpointHeading
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.viewer.ui.components.viewerStringResource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import app.linkpoint.feature.settings.R as FeatureSettingsR

private data class NotificationCategoryRowSpec(
    val channel: BackgroundNotificationChannel,
    val titleRes: Int,
    val descRes: Int,
    val enabled: Boolean,
    val onEnabledChange: (Boolean) -> Unit,
)

data class NotificationTonePickerRequest(
    val channelTitle: String,
    val channelKey: String,
    val ringtoneType: Int,
    val defaultUri: Uri?,
    val storedTone: String?,
    val pickerTitle: String,
    val channelName: String? = null,
    val specialKey: String? = null,
    val onOpenSettings: () -> Unit,
)

@Stable
class NotificationTonePickerCoordinator internal constructor(
    private val pendingDndRequestProvider: () -> NotificationTonePickerRequest?,
    private val unreadableToneErrorProvider: () -> Boolean = { false },
    private val onRequestTonePicker: (NotificationTonePickerRequest) -> Unit,
    private val onConfirmPendingDndRotation: () -> Unit,
    private val onOpenPendingDndChannelSettings: () -> Unit,
    private val onDismissPendingDndRotation: () -> Unit,
    private val onDismissUnreadableToneError: () -> Unit = {},
) {
    val pendingDndRotationRequest: NotificationTonePickerRequest?
        get() = pendingDndRequestProvider()

    val unreadableToneErrorVisible: Boolean
        get() = unreadableToneErrorProvider()

    fun requestTonePicker(request: NotificationTonePickerRequest) {
        onRequestTonePicker(request)
    }

    fun confirmPendingDndRotation() {
        onConfirmPendingDndRotation()
    }

    fun openPendingDndChannelSettings() {
        onOpenPendingDndChannelSettings()
    }

    fun dismissPendingDndRotation() {
        onDismissPendingDndRotation()
    }

    fun dismissUnreadableToneError() {
        onDismissUnreadableToneError()
    }
}

fun queryChannelCanBypassDnd(
    context: Context,
    versionedChannelId: String,
): Boolean? = runCatching {
    val nm = context.getSystemService(NotificationManager::class.java) ?: return@runCatching null
    nm.getNotificationChannel(versionedChannelId)?.canBypassDnd()
}.getOrNull()

private fun buildRingtonePickerIntent(
    ringtoneType: Int,
    pickerTitle: String,
    defaultUri: Uri?,
    storedTone: String?,
): Intent {
    val isSilent = Prefs.isSilentNotificationTone(storedTone)
    val existingUri: Uri? = when {
        isSilent -> null
        !storedTone.isNullOrBlank() -> runCatching { storedTone.toUri() }.getOrNull() ?: defaultUri
        else -> defaultUri
    }
    return Intent(RingtoneManager.ACTION_RINGTONE_PICKER).apply {
        putExtra(RingtoneManager.EXTRA_RINGTONE_TYPE, ringtoneType)
        putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_DEFAULT, true)
        putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_SILENT, true)
        putExtra(RingtoneManager.EXTRA_RINGTONE_TITLE, pickerTitle)
        if (defaultUri != null) {
            putExtra(RingtoneManager.EXTRA_RINGTONE_DEFAULT_URI, defaultUri)
        }
        putExtra(RingtoneManager.EXTRA_RINGTONE_EXISTING_URI, existingUri)
    }
}

@Composable
fun rememberNotificationTonePickerCoordinator(
    host: ViewerHost,
    ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    canBypassDndChecker: (String) -> Boolean = host::activeChannelKeyCanBypassDnd,
): NotificationTonePickerCoordinator {
    val ctx = LocalContext.current
    val appContext = remember(ctx) { ctx.applicationContext ?: ctx }
    val scope = rememberCoroutineScope()
    val currentHost by rememberUpdatedState(host)
    val currentIoDispatcher by rememberUpdatedState(ioDispatcher)
    val currentCanBypassDndChecker by rememberUpdatedState(canBypassDndChecker)

    var pendingPickerChannelName by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingSpecialPickerKey by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingDndRotationRequest by remember { mutableStateOf<NotificationTonePickerRequest?>(null) }
    var unreadableToneErrorVisible by remember { mutableStateOf(false) }
    val dndCheckInFlight = remember { AtomicBoolean(false) }
    val validationGeneration = remember { AtomicLong(0L) }
    var validationJob by remember { mutableStateOf<Job?>(null) }

    val ringtonePickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        val specialPickerKey = pendingSpecialPickerKey
        val channel = pendingPickerChannelName?.let { name ->
            BackgroundNotificationChannel.entries.firstOrNull { it.name == name }
        }
        pendingSpecialPickerKey = null
        pendingPickerChannelName = null
        if (result.resultCode == Activity.RESULT_OK) {
            val pickedUri = result.data?.let { data ->
                IntentCompat.getParcelableExtra(
                    data,
                    RingtoneManager.EXTRA_RINGTONE_PICKED_URI,
                    Uri::class.java,
                )
            }
            val target: Pair<String?, (String?) -> Unit> = when (specialPickerKey) {
                Prefs.INCOMING_VOICE_CALL_TONE_CHANNEL_ID -> {
                    Settings.System.DEFAULT_RINGTONE_URI?.toString() to { tone ->
                        currentHost.setIncomingVoiceCallRingtone(tone)
                    }
                }

                Prefs.MISSED_VOICE_CALL_TONE_CHANNEL_ID -> {
                    Settings.System.DEFAULT_NOTIFICATION_URI?.toString() to { tone ->
                        currentHost.setMissedVoiceCallTone(tone)
                    }
                }

                Prefs.APP_UPDATES_TONE_CHANNEL_ID -> {
                    Settings.System.DEFAULT_NOTIFICATION_URI?.toString() to { tone ->
                        currentHost.setAppUpdatesTone(tone)
                    }
                }

                else -> if (channel != null) {
                    Settings.System.DEFAULT_NOTIFICATION_URI?.toString() to { tone ->
                        currentHost.setNotificationTone(channel, tone)
                    }
                } else {
                    return@rememberLauncherForActivityResult
                }
            }
            val (defaultUriString, applyTone) = target

            val mappedTone = mapPickedNotificationToneUri(
                pickedUriString = pickedUri?.toString(),
                defaultUriString = defaultUriString,
            )
            unreadableToneErrorVisible = false
            validationJob?.cancel()
            val generation = validationGeneration.incrementAndGet()
            val requiresReadabilityCheck = pickedUri != null &&
                mappedTone != null &&
                !Prefs.isSilentNotificationTone(mappedTone)
            if (!requiresReadabilityCheck) {
                applyTone(mappedTone)
            } else {
                SafReadGrantOwnership.process.retainForOtherConsumer(pickedUri.toString())
                val grantTaken = AtomicBoolean(false)
                validationJob = scope.launch {
                    try {
                        val readable = withContext(currentIoDispatcher) {
                            val canRead = NotificationToneUriValidator.isReadable(appContext, pickedUri)
                            if (canRead) {
                                grantTaken.set(
                                    NotificationToneUriValidator.takePersistableReadPermission(
                                        context = appContext,
                                        uri = pickedUri,
                                    ),
                                )
                            }
                            canRead
                        }
                        if (validationGeneration.get() != generation) {
                            if (grantTaken.get()) {
                                val _ = currentHost.releaseUnreferencedSafReadGrant(pickedUri.toString())
                            }
                            return@launch
                        }
                        if (readable) {
                            applyTone(mappedTone)
                        } else {
                            unreadableToneErrorVisible = true
                        }
                    } catch (ce: CancellationException) {
                        if (grantTaken.get()) {
                            val _ = currentHost.releaseUnreferencedSafReadGrant(pickedUri.toString())
                        }
                        throw ce
                    }
                }
            }
        }
    }

    fun launchChannelTonePicker(request: NotificationTonePickerRequest) {
        currentHost.stopNotificationTonePreview()
        unreadableToneErrorVisible = false
        pendingPickerChannelName = request.channelName
        pendingSpecialPickerKey = request.specialKey
        val intent = buildRingtonePickerIntent(
            ringtoneType = request.ringtoneType,
            pickerTitle = request.pickerTitle,
            defaultUri = request.defaultUri,
            storedTone = request.storedTone,
        )
        val _ = ringtonePickerLauncher.safeLaunch(intent) {
            pendingPickerChannelName = null
            pendingSpecialPickerKey = null
        }
    }

    return remember(scope, ringtonePickerLauncher) {
        NotificationTonePickerCoordinator(
            pendingDndRequestProvider = { pendingDndRotationRequest },
            unreadableToneErrorProvider = { unreadableToneErrorVisible },
            onRequestTonePicker = { request ->
                if (pendingDndRotationRequest == null && dndCheckInFlight.compareAndSet(false, true)) {
                    val job = scope.launch {
                        try {
                            val canBypassDnd = withContext(currentIoDispatcher) {
                                currentCanBypassDndChecker(request.channelKey)
                            }
                            if (canBypassDnd) {
                                pendingDndRotationRequest = request
                            } else {
                                launchChannelTonePicker(request)
                            }
                        } finally {
                            dndCheckInFlight.set(false)
                        }
                    }
                    val _ = job.invokeOnCompletion {
                        dndCheckInFlight.set(false)
                    }
                }
            },
            onConfirmPendingDndRotation = {
                val request = pendingDndRotationRequest ?: return@NotificationTonePickerCoordinator
                pendingDndRotationRequest = null
                launchChannelTonePicker(request)
            },
            onOpenPendingDndChannelSettings = {
                val request = pendingDndRotationRequest ?: return@NotificationTonePickerCoordinator
                pendingDndRotationRequest = null
                request.onOpenSettings()
            },
            onDismissPendingDndRotation = {
                pendingDndRotationRequest = null
            },
            onDismissUnreadableToneError = {
                unreadableToneErrorVisible = false
            },
        )
    }
}

@Composable
fun NotificationUnreadableToneNotice(
    coordinator: NotificationTonePickerCoordinator,
    modifier: Modifier = Modifier,
) {
    if (!coordinator.unreadableToneErrorVisible) return
    ThemedInlineStatusBanner(
        title = stringResource(FeatureSettingsR.string.sound_notif_tone_unreadable_title),
        message = stringResource(FeatureSettingsR.string.sound_notif_tone_unreadable_body),
        tone = StatusBadgeTone.ERROR,
        liveRegionMode = LiveRegionMode.Assertive,
        markTitleAsHeading = true,
        modifier = modifier.testTag("sound_notif_unreadable_tone_notice"),
        bottomAction = {
            ThemedButton(
                onClick = coordinator::dismissUnreadableToneError,
                variant = ThemedButtonVariant.TEXT,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("sound_notif_unreadable_tone_dismiss"),
            ) {
                Text(text = viewerStringResource("sound_notif_dnd_reenable_dismiss", "Dismiss"))
            }
        },
    )
}

@Composable
fun NotificationDndRotationGuardDialog(
    coordinator: NotificationTonePickerCoordinator,
) {
    val req = coordinator.pendingDndRotationRequest ?: return
    ThemedDialog(
        title = stringResource(FeatureSettingsR.string.sound_notif_dnd_rotation_guard_title),
        onDismissRequest = coordinator::dismissPendingDndRotation,
        modifier = Modifier.testTag("sound_notif_dnd_rotation_guard_dialog"),
        dismissButton = {
            ThemedButton(
                onClick = coordinator::dismissPendingDndRotation,
                variant = ThemedButtonVariant.TEXT,
                modifier = Modifier.testTag("sound_notif_dnd_rotation_guard_cancel"),
            ) {
                Text(text = viewerStringResource("sound_notif_dnd_rotation_guard_cancel", "Cancel"))
            }
        },
        confirmButton = {
            ThemedButton(
                onClick = coordinator::confirmPendingDndRotation,
                variant = ThemedButtonVariant.OUTLINED,
                modifier = Modifier.testTag("sound_notif_dnd_rotation_guard_continue"),
            ) {
                Text(text = viewerStringResource("sound_notif_dnd_rotation_guard_continue", "Change Tone Anyway"))
            }
        },
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            Text(
                text = stringResource(FeatureSettingsR.string.sound_notif_dnd_rotation_guard_body, req.channelTitle),
                style = MaterialTheme.typography.bodyMedium,
            )
            ThemedButton(
                onClick = coordinator::openPendingDndChannelSettings,
                variant = ThemedButtonVariant.PRIMARY,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("sound_notif_dnd_rotation_guard_open_settings"),
            ) {
                Text(text = viewerStringResource("sound_notif_dnd_rotation_guard_open_settings", "Open Channel Settings"))
            }
        }
    }
}

fun launchChannelSettingsAsync(
    scope: kotlinx.coroutines.CoroutineScope,
    context: Context,
    ensureChannelOnIo: () -> Unit,
    buildIntent: () -> Intent,
    ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    scope.launch {
        withContext(ioDispatcher) {
            ensureChannelOnIo()
        }
        val _ = runCatching {
            val intent = buildIntent()
            if (context !is Activity) {
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        }
    }
}

/**
 * Queries Android's live `NotificationChannel.canBypassDnd()` state for
 * [BackgroundNotificationChannel.VIP_FRIEND_IM] on [Dispatchers.IO] and refreshes automatically
 * whenever the host lifecycle hits [Lifecycle.Event.ON_RESUME] (for example when returning from
 * Android's system notification channel settings).
 */
@Composable
fun rememberVipDndBypassEnabled(
    host: ViewerHost,
    enabled: Boolean = true,
): Boolean? {
    val lifecycleOwner = LocalLifecycleOwner.current
    val revisions by host.notificationChannelRevisions.collectAsStateWithLifecycle()
    val vipRevision = (revisions[BackgroundNotificationChannel.VIP_FRIEND_IM] ?: 1).coerceAtLeast(1)
    var resumeRefreshTick by remember { mutableIntStateOf(0) }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                resumeRefreshTick++
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    val canBypass by produceState<Boolean?>(
        initialValue = null,
        keys = arrayOf(host, enabled, vipRevision, resumeRefreshTick),
    ) {
        if (!enabled) {
            value = null
        } else {
            value = withContext(Dispatchers.IO) {
                host.backgroundNotifications.canChannelBypassDnd(BackgroundNotificationChannel.VIP_FRIEND_IM)
            }
        }
    }
    return canBypass
}

@Composable
fun VipDndOverrideStatusBanner(
    canBypassDnd: Boolean,
    onOpenChannelSettings: () -> Unit,
    testTagPrefix: String,
    modifier: Modifier = Modifier,
    embeddedInAccordion: Boolean = false,
) {
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val listSpacing = LocalLinkpointLook.current.densityTokens.listSpacing
    if (canBypassDnd) {
        Row(
            modifier = modifier
                .fillMaxWidth()
                .linkpointPoliteStatus(mergeDescendants = true)
                .testTag("${testTagPrefix}_active"),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(listSpacing),
        ) {
            Icon(
                imageVector = LinkpointIcons.Status.Confirm,
                contentDescription = null,
                tint = lp.ok,
                modifier = Modifier.size(16.dp),
            )
            Text(
                text = stringResource(FeatureSettingsR.string.notif_vip_dnd_override_active),
                style = MaterialTheme.typography.bodySmall,
                color = cs.onSurfaceVariant,
            )
        }
    } else {
        val bannerModifier = modifier
            .fillMaxWidth()
            .linkpointPoliteStatus()
            .testTag("${testTagPrefix}_required")
        val bannerBody: @Composable (PaddingValues) -> Unit = { contentPadding ->
            val contentCs = MaterialTheme.colorScheme
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(contentPadding),
                verticalArrangement = Arrangement.spacedBy(listSpacing),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(listSpacing),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Comms.NotificationsMuted,
                        contentDescription = null,
                        tint = lp.warn,
                        modifier = Modifier.size(18.dp),
                    )
                    Text(
                        text = viewerStringResource("notif_vip_dnd_override_required_title", "Android Do Not Disturb override is off"),
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = contentCs.onSurface,
                        modifier = Modifier.linkpointHeading(),
                    )
                }
                Text(
                    text = stringResource(FeatureSettingsR.string.notif_vip_dnd_override_required_body),
                    style = MaterialTheme.typography.bodySmall,
                    color = contentCs.onSurfaceVariant,
                )
                ThemedButton(
                    onClick = onOpenChannelSettings,
                    variant = ThemedButtonVariant.OUTLINED,
                    contentPadding = PaddingValues(horizontal = LocalLinkpointDensity.current.screenPadding, vertical = LocalLinkpointDensity.current.menuItemVerticalPadding),
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("${testTagPrefix}_open_settings"),
                ) {
                    Text(text = stringResource(FeatureSettingsR.string.notif_vip_dnd_override_open_settings))
                }
            }
        }
        if (embeddedInAccordion) {
            ThemedAccordionBodyContainer(
                borderColor = lp.warn,
                modifier = bannerModifier,
            ) { contentPadding ->
                bannerBody(contentPadding)
            }
        } else {
            ThemedCard(
                accentBarColor = lp.warn,
                modifier = bannerModifier,
            ) {
                bannerBody(PaddingValues(0.dp))
            }
        }
    }
}

/**
 * Unified five-channel Notification Alerts & Tones panel in [SoundScreen] providing per-category
 * toggles, system ringtone picker selection with versioned API 26+ channel rotation, isolated
 * on-demand tone preview, and direct Android OS channel settings shortcuts.
 */
@Composable
fun NotificationAlertsAndTonesPanel(
    host: ViewerHost,
    ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    collapsible: Boolean = false,
    expanded: Boolean = true,
    onToggleExpanded: (() -> Unit)? = null,
    collapseToggleTestTag: String? = null,
) {
    val ctx = LocalContext.current
    val appContext = remember(ctx) { ctx.applicationContext ?: ctx }
    val scope = rememberCoroutineScope()
    val notifyPrivateIm by host.notifyPrivateIm.collectAsStateWithLifecycle()
    val notifyVipFriendIm by host.notifyVipFriendIm.collectAsStateWithLifecycle()
    val notifyGroupChat by host.notifyGroupChat.collectAsStateWithLifecycle()
    val notifyInventoryOffers by host.notifyInventoryOffers.collectAsStateWithLifecycle()
    val notifyLindenSales by host.notifyLindenSales.collectAsStateWithLifecycle()
    val lindenSalesMinThreshold by host.lindenSalesMinThreshold.collectAsStateWithLifecycle()
    val notifyWorldAlerts by host.notifyWorldAlerts.collectAsStateWithLifecycle()
    val notifyLocalChat by host.notifyLocalChat.collectAsStateWithLifecycle()
    val notifyRadarAlerts by host.notifyRadarAlerts.collectAsStateWithLifecycle()
    val notifyMcpApprovals by host.notifyMcpApprovals.collectAsStateWithLifecycle()
    val notifyEventReminders by host.notifyEventReminders.collectAsStateWithLifecycle()
    val notifyScheduledGroupNotices by host.notifyScheduledGroupNotices.collectAsStateWithLifecycle()
    val keywordAlertConfig by host.keywordAlertConfig.collectAsStateWithLifecycle()
    val notifyIncomingVoiceCalls by host.notifyIncomingVoiceCalls.collectAsStateWithLifecycle()
    val notifyMissedVoiceCalls by host.notifyMissedVoiceCalls.collectAsStateWithLifecycle()
    val notifyAppUpdates by host.notifyAppUpdates.collectAsStateWithLifecycle()
    val friendPresenceToast by host.friendPresenceToast.collectAsStateWithLifecycle()
    val friendPresenceLocalChat by host.friendPresenceLocalChat.collectAsStateWithLifecycle()
    val friendPresenceHistoryEnabled by host.friendPresenceHistoryEnabled.collectAsStateWithLifecycle()
    val audioSettings by host.audioSettings.collectAsStateWithLifecycle()
    val toneUris by host.notificationToneUris.collectAsStateWithLifecycle()
    val friendOnlineState = UiSoundRowEffectiveState.resolve(
        effect = UiSoundEffect.FRIEND_ONLINE,
        settings = audioSettings,
        notificationToneUris = toneUris,
    )
    val friendOfflineState = UiSoundRowEffectiveState.resolve(
        effect = UiSoundEffect.FRIEND_OFFLINE,
        settings = audioSettings,
        notificationToneUris = toneUris,
    )
    val revisions by host.notificationChannelRevisions.collectAsStateWithLifecycle()
    val savedAccounts by host.savedAccounts.collectAsStateWithLifecycle()
    val incomingVoiceCallRingtoneUri by host.incomingVoiceCallRingtoneUri.collectAsStateWithLifecycle()
    val incomingVoiceCallChannelRevision by host.incomingVoiceCallChannelRevision.collectAsStateWithLifecycle()
    val missedVoiceCallToneUri by host.missedVoiceCallToneUri.collectAsStateWithLifecycle()
    val missedVoiceCallChannelRevision by host.missedVoiceCallChannelRevision.collectAsStateWithLifecycle()
    val appUpdatesToneUri by host.appUpdatesToneUri.collectAsStateWithLifecycle()
    val appUpdatesChannelRevision by host.appUpdatesChannelRevision.collectAsStateWithLifecycle()
    val dndOverrideLostChannels by host.dndOverrideLostChannelIds.collectAsStateWithLifecycle()

    val lifecycleOwner = LocalLifecycleOwner.current
    var dndRefreshTick by remember { mutableIntStateOf(0) }
    val tonePickerCoordinator = rememberNotificationTonePickerCoordinator(
        host = host,
        ioDispatcher = ioDispatcher,
    )

    val vipChannelId = remember(revisions, savedAccounts, dndRefreshTick) {
        host.activeDeliveryChannelId(BackgroundNotificationChannel.VIP_FRIEND_IM)
    }
    val vipCanBypassDnd by produceState<Boolean?>(
        initialValue = null,
        keys = arrayOf(appContext, vipChannelId, dndRefreshTick, ioDispatcher),
    ) {
        value = withContext(ioDispatcher) {
            queryChannelCanBypassDnd(appContext, vipChannelId)
        }
    }

    val vipIncomingVoiceRevision = incomingVoiceCallChannelRevision
        .coerceAtLeast(app.linkpoint.viewer.voice.VoiceCallNotifications.DEFAULT_INCOMING_CALL_CHANNEL_REVISION)
    val vipIncomingVoiceChannelId = app.linkpoint.viewer.voice.VoiceCallNotifications.incomingCallChannelId(
        revision = vipIncomingVoiceRevision,
        isVipCaller = true,
    )
    val vipIncomingVoiceCanBypassDnd by produceState<Boolean?>(
        initialValue = null,
        keys = arrayOf(appContext, vipIncomingVoiceChannelId, dndRefreshTick, ioDispatcher),
    ) {
        value = withContext(ioDispatcher) {
            queryChannelCanBypassDnd(appContext, vipIncomingVoiceChannelId)
        }
    }

    val vipMissedVoiceRevision = missedVoiceCallChannelRevision
        .coerceAtLeast(app.linkpoint.viewer.voice.VoiceCallNotifications.DEFAULT_MISSED_CALL_CHANNEL_REVISION)
    val vipMissedVoiceChannelId = app.linkpoint.viewer.voice.VoiceCallNotifications.missedCallChannelId(
        revision = vipMissedVoiceRevision,
        isVipCaller = true,
    )
    val vipMissedVoiceCanBypassDnd by produceState<Boolean?>(
        initialValue = null,
        keys = arrayOf(appContext, vipMissedVoiceChannelId, dndRefreshTick, ioDispatcher),
    ) {
        value = withContext(ioDispatcher) {
            queryChannelCanBypassDnd(appContext, vipMissedVoiceChannelId)
        }
    }

    DisposableEffect(lifecycleOwner, ioDispatcher) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_PAUSE -> host.stopNotificationTonePreview()

                Lifecycle.Event.ON_RESUME -> {
                    dndRefreshTick += 1
                    scope.launch(ioDispatcher) {
                        host.refreshDndOverrideLostChannels()
                    }
                }

                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            host.stopNotificationTonePreview()
        }
    }

    fun previewTone(channel: BackgroundNotificationChannel) {
        val _ = host.previewNotificationTone(channel)
    }

    fun previewIncomingVoiceCallRingtone() {
        val _ = host.previewIncomingVoiceCallRingtone()
    }

    fun previewMissedVoiceCallTone() {
        val _ = host.previewMissedVoiceCallTone()
    }

    fun previewAppUpdatesTone() {
        val _ = host.previewAppUpdatesTone()
    }

    fun openChannelSettings(
        channel: BackgroundNotificationChannel,
        accountScopeOverride: String? = null,
    ) {
        launchChannelSettingsAsync(
            scope = scope,
            context = ctx,
            ensureChannelOnIo = { host.backgroundNotifications.ensureChannelsRegistered() },
            buildIntent = {
                val resolvedScope = accountScopeOverride ?: host.activeDeliveryChannelAccountScope(channel)
                val resolvedRevision = host.activeDeliveryChannelRevision(channel, resolvedScope)
                BackgroundNotificationManager.buildChannelSettingsIntent(
                    packageName = ctx.packageName,
                    channel = channel,
                    revision = resolvedRevision,
                    accountScope = resolvedScope,
                )
            },
            ioDispatcher = ioDispatcher,
        )
    }

    fun openIncomingVoiceCallChannelSettings(isVipCaller: Boolean = false) {
        val activeRevision = incomingVoiceCallChannelRevision
            .coerceAtLeast(app.linkpoint.viewer.voice.VoiceCallNotifications.DEFAULT_INCOMING_CALL_CHANNEL_REVISION)
        val toneUri = incomingVoiceCallRingtoneUri
        launchChannelSettingsAsync(
            scope = scope,
            context = ctx,
            ensureChannelOnIo = {
                val nm = ctx.getSystemService(android.app.NotificationManager::class.java)
                if (nm != null) {
                    app.linkpoint.viewer.voice.VoiceCallNotifications.ensureChannels(
                        context = ctx,
                        nm = nm,
                        incomingRevision = activeRevision,
                        incomingToneUri = toneUri,
                    )
                }
            },
            buildIntent = {
                app.linkpoint.viewer.voice.VoiceCallNotifications.buildIncomingChannelSettingsIntent(
                    packageName = ctx.packageName,
                    revision = host.incomingVoiceCallChannelRevision.value,
                    isVipCaller = isVipCaller,
                )
            },
            ioDispatcher = ioDispatcher,
        )
    }

    fun openDndGuardedIncomingVoiceCallChannelSettings() {
        val activeRevision = incomingVoiceCallChannelRevision
            .coerceAtLeast(app.linkpoint.viewer.voice.VoiceCallNotifications.DEFAULT_INCOMING_CALL_CHANNEL_REVISION)
        val toneUri = incomingVoiceCallRingtoneUri
        var openVipChannel = false
        launchChannelSettingsAsync(
            scope = scope,
            context = ctx,
            ensureChannelOnIo = {
                val nm = ctx.getSystemService(android.app.NotificationManager::class.java)
                if (nm != null) {
                    app.linkpoint.viewer.voice.VoiceCallNotifications.ensureChannels(
                        context = ctx,
                        nm = nm,
                        incomingRevision = activeRevision,
                        incomingToneUri = toneUri,
                    )
                }
                val currentRev = host.incomingVoiceCallChannelRevision.value
                    .coerceAtLeast(app.linkpoint.viewer.voice.VoiceCallNotifications.DEFAULT_INCOMING_CALL_CHANNEL_REVISION)
                val standardBypass = queryChannelCanBypassDnd(
                    appContext,
                    app.linkpoint.viewer.voice.VoiceCallNotifications.incomingCallChannelId(currentRev),
                )
                val vipBypass = queryChannelCanBypassDnd(
                    appContext,
                    app.linkpoint.viewer.voice.VoiceCallNotifications.incomingCallChannelId(
                        revision = currentRev,
                        isVipCaller = true,
                    ),
                )
                openVipChannel = vipBypass == true && standardBypass != true
            },
            buildIntent = {
                app.linkpoint.viewer.voice.VoiceCallNotifications.buildIncomingChannelSettingsIntent(
                    packageName = ctx.packageName,
                    revision = host.incomingVoiceCallChannelRevision.value,
                    isVipCaller = openVipChannel,
                )
            },
            ioDispatcher = ioDispatcher,
        )
    }

    fun openMissedVoiceCallChannelSettings(isVipCaller: Boolean = false) {
        val activeRevision = missedVoiceCallChannelRevision
            .coerceAtLeast(app.linkpoint.viewer.voice.VoiceCallNotifications.DEFAULT_MISSED_CALL_CHANNEL_REVISION)
        val toneUri = missedVoiceCallToneUri
        launchChannelSettingsAsync(
            scope = scope,
            context = ctx,
            ensureChannelOnIo = {
                val nm = ctx.getSystemService(android.app.NotificationManager::class.java)
                if (nm != null) {
                    app.linkpoint.viewer.voice.VoiceCallNotifications.ensureChannels(
                        context = ctx,
                        nm = nm,
                        missedRevision = activeRevision,
                        missedToneUri = toneUri,
                    )
                }
            },
            buildIntent = {
                app.linkpoint.viewer.voice.VoiceCallNotifications.buildMissedChannelSettingsIntent(
                    packageName = ctx.packageName,
                    revision = host.missedVoiceCallChannelRevision.value,
                    isVipCaller = isVipCaller,
                )
            },
            ioDispatcher = ioDispatcher,
        )
    }

    fun openDndGuardedMissedVoiceCallChannelSettings() {
        val activeRevision = missedVoiceCallChannelRevision
            .coerceAtLeast(app.linkpoint.viewer.voice.VoiceCallNotifications.DEFAULT_MISSED_CALL_CHANNEL_REVISION)
        val toneUri = missedVoiceCallToneUri
        var openVipChannel = false
        launchChannelSettingsAsync(
            scope = scope,
            context = ctx,
            ensureChannelOnIo = {
                val nm = ctx.getSystemService(android.app.NotificationManager::class.java)
                if (nm != null) {
                    app.linkpoint.viewer.voice.VoiceCallNotifications.ensureChannels(
                        context = ctx,
                        nm = nm,
                        missedRevision = activeRevision,
                        missedToneUri = toneUri,
                    )
                }
                val currentRev = host.missedVoiceCallChannelRevision.value
                    .coerceAtLeast(app.linkpoint.viewer.voice.VoiceCallNotifications.DEFAULT_MISSED_CALL_CHANNEL_REVISION)
                val standardBypass = queryChannelCanBypassDnd(
                    appContext,
                    app.linkpoint.viewer.voice.VoiceCallNotifications.missedCallChannelId(currentRev),
                )
                val vipBypass = queryChannelCanBypassDnd(
                    appContext,
                    app.linkpoint.viewer.voice.VoiceCallNotifications.missedCallChannelId(
                        revision = currentRev,
                        isVipCaller = true,
                    ),
                )
                openVipChannel = vipBypass == true && standardBypass != true
            },
            buildIntent = {
                app.linkpoint.viewer.voice.VoiceCallNotifications.buildMissedChannelSettingsIntent(
                    packageName = ctx.packageName,
                    revision = host.missedVoiceCallChannelRevision.value,
                    isVipCaller = openVipChannel,
                )
            },
            ioDispatcher = ioDispatcher,
        )
    }

    fun openAppUpdatesChannelSettings() {
        val activeRevision = appUpdatesChannelRevision
            .coerceAtLeast(app.linkpoint.viewer.update.UpdateNotifications.DEFAULT_CHANNEL_REVISION)
        val toneUri = appUpdatesToneUri
        launchChannelSettingsAsync(
            scope = scope,
            context = ctx,
            ensureChannelOnIo = {
                app.linkpoint.viewer.update.UpdateNotifications.ensureChannel(
                    context = ctx,
                    revision = activeRevision,
                    toneUri = toneUri,
                )
            },
            buildIntent = {
                app.linkpoint.viewer.update.UpdateNotifications.buildChannelSettingsIntent(
                    packageName = ctx.packageName,
                    revision = host.appUpdatesChannelRevision.value,
                )
            },
            ioDispatcher = ioDispatcher,
        )
    }

    val defaultToneLabel = stringResource(FeatureSettingsR.string.sound_notif_tone_default)
    val silentToneLabel = viewerStringResource("sound_notif_tone_silent", "Silent")
    val categories = listOf(
        NotificationCategoryRowSpec(
            channel = BackgroundNotificationChannel.PRIVATE_IM,
            titleRes = ViewerResourceBridge.stringResByName("sound_notif_channel_private_im_title", "Private IMs"),
            descRes = FeatureSettingsR.string.sound_notif_channel_private_im_desc,
            enabled = notifyPrivateIm,
            onEnabledChange = host::setNotifyPrivateIm,
        ),
        NotificationCategoryRowSpec(
            channel = BackgroundNotificationChannel.VIP_FRIEND_IM,
            titleRes = ViewerResourceBridge.stringResByName("notif_channel_vip_friend_im_name", "VIP Friend IMs"),
            descRes = ViewerResourceBridge.stringResByName("notif_channel_vip_friend_im_desc", "Direct instant messages from starred VIP friends. Enable Override Do Not Disturb in Android channel settings to break through Do Not Disturb."),
            enabled = notifyVipFriendIm,
            onEnabledChange = host::setNotifyVipFriendIm,
        ),
        NotificationCategoryRowSpec(
            channel = BackgroundNotificationChannel.GROUP_CHAT,
            titleRes = ViewerResourceBridge.stringResByName("sound_notif_channel_group_chat_title", "Group Chat & Notices"),
            descRes = FeatureSettingsR.string.sound_notif_channel_group_chat_desc,
            enabled = notifyGroupChat,
            onEnabledChange = host::setNotifyGroupChat,
        ),
        NotificationCategoryRowSpec(
            channel = BackgroundNotificationChannel.INVENTORY_OFFERS,
            titleRes = FeatureSettingsR.string.sound_notif_channel_inventory_offers_title,
            descRes = FeatureSettingsR.string.sound_notif_channel_inventory_offers_desc,
            enabled = notifyInventoryOffers,
            onEnabledChange = host::setNotifyInventoryOffers,
        ),
        NotificationCategoryRowSpec(
            channel = BackgroundNotificationChannel.LINDEN_SALES,
            titleRes = ViewerResourceBridge.stringResByName("notif_channel_linden_sales_name", "L\$ Sales & Tips"),
            descRes = ViewerResourceBridge.stringResByName("notif_channel_linden_sales_desc", "Incoming L\$ sales, tips, and payouts while Linkpoint is in the background"),
            enabled = notifyLindenSales,
            onEnabledChange = host::setNotifyLindenSales,
        ),
        NotificationCategoryRowSpec(
            channel = BackgroundNotificationChannel.WORLD_ALERTS,
            titleRes = FeatureSettingsR.string.sound_notif_channel_world_alerts_title,
            descRes = FeatureSettingsR.string.sound_notif_channel_world_alerts_desc,
            enabled = notifyWorldAlerts,
            onEnabledChange = host::setNotifyWorldAlerts,
        ),
        NotificationCategoryRowSpec(
            channel = BackgroundNotificationChannel.LOCAL_CHAT,
            titleRes = FeatureSettingsR.string.sound_notif_channel_local_chat_title,
            descRes = FeatureSettingsR.string.sound_notif_channel_local_chat_desc,
            enabled = notifyLocalChat,
            onEnabledChange = host::setNotifyLocalChat,
        ),
        NotificationCategoryRowSpec(
            channel = BackgroundNotificationChannel.RADAR_ALERTS,
            titleRes = FeatureSettingsR.string.sound_notif_channel_radar_alerts_title,
            descRes = FeatureSettingsR.string.sound_notif_channel_radar_alerts_desc,
            enabled = notifyRadarAlerts,
            onEnabledChange = host::setNotifyRadarAlerts,
        ),
        NotificationCategoryRowSpec(
            channel = BackgroundNotificationChannel.KEYWORD_ALERTS,
            titleRes = FeatureSettingsR.string.sound_notif_channel_keyword_alerts_title,
            descRes = FeatureSettingsR.string.sound_notif_channel_keyword_alerts_desc,
            enabled = keywordAlertConfig.enabled,
            onEnabledChange = host::setKeywordAlertsEnabled,
        ),
        NotificationCategoryRowSpec(
            channel = BackgroundNotificationChannel.MCP_APPROVALS,
            titleRes = FeatureSettingsR.string.sound_notif_channel_mcp_approvals_title,
            descRes = FeatureSettingsR.string.sound_notif_channel_mcp_approvals_desc,
            enabled = notifyMcpApprovals,
            onEnabledChange = host::setNotifyMcpApprovals,
        ),
        NotificationCategoryRowSpec(
            channel = BackgroundNotificationChannel.EVENT_REMINDERS,
            titleRes = ViewerResourceBridge.stringResByName("notif_channel_event_reminders_name", "Event Reminders"),
            descRes = ViewerResourceBridge.stringResByName("notif_channel_event_reminders_desc", "Scheduled teleport reminders for upcoming Second Life events"),
            enabled = notifyEventReminders,
            onEnabledChange = host::setNotifyEventReminders,
        ),
        NotificationCategoryRowSpec(
            channel = BackgroundNotificationChannel.SCHEDULED_GROUP_NOTICES,
            titleRes = ViewerResourceBridge.stringResByName("notif_channel_scheduled_group_notices_name", "Scheduled Group Notices"),
            descRes = ViewerResourceBridge.stringResByName("notif_channel_scheduled_group_notices_desc", "Offline reminders for scheduled group notices ready to send after reconnecting"),
            enabled = notifyScheduledGroupNotices,
            onEnabledChange = host::setNotifyScheduledGroupNotices,
        ),
    )

    val incomingVoiceTitle = viewerStringResource("sound_notif_channel_voice_incoming_call_title", "Incoming Voice Calls")
    val vipIncomingVoiceTitle = viewerStringResource("voice_vip_incoming_channel", "VIP Incoming Voice Calls")
    val missedVoiceTitle = stringResource(FeatureSettingsR.string.sound_notif_channel_voice_missed_call_title)
    val vipMissedVoiceTitle = viewerStringResource("voice_vip_missed_channel", "VIP Missed Voice Calls")
    val appUpdatesTitle = viewerStringResource("sound_notif_channel_app_updates_title", "App Updates")

    ThemedToolPanel(
        title = stringResource(FeatureSettingsR.string.sound_notif_panel_title),
        subtitle = stringResource(FeatureSettingsR.string.sound_notif_panel_subtitle),
        modifier = Modifier.testTag(SOUND_NOTIFICATIONS_PANEL_KEY),
        collapsible = collapsible,
        expanded = expanded,
        onToggleExpanded = onToggleExpanded,
        collapseToggleTestTag = collapseToggleTestTag,
    ) {
        NotificationUnreadableToneNotice(coordinator = tonePickerCoordinator)
        if (dndOverrideLostChannels.isNotEmpty()) {
            DndOverrideLostNoticeBanner(
                host = host,
                dndOverrideLostChannels = dndOverrideLostChannels,
                categories = categories,
                incomingVoiceTitle = incomingVoiceTitle,
                vipIncomingVoiceTitle = vipIncomingVoiceTitle,
                missedVoiceTitle = missedVoiceTitle,
                vipMissedVoiceTitle = vipMissedVoiceTitle,
                appUpdatesTitle = appUpdatesTitle,
                openChannelSettings = ::openChannelSettings,
                openIncomingVoiceCallChannelSettings = ::openIncomingVoiceCallChannelSettings,
                openMissedVoiceCallChannelSettings = ::openMissedVoiceCallChannelSettings,
                openAppUpdatesChannelSettings = ::openAppUpdatesChannelSettings,
            )
            ThemedHorizontalDivider()
        }
        categories.forEachIndexed { index, spec ->
            if (index > 0) {
                ThemedHorizontalDivider()
            }
            val storedUri = toneUris[spec.channel]
            val rowTitle = stringResource(spec.titleRes)
            NotificationToneChannelRow(
                channelId = spec.channel.channelId,
                title = rowTitle,
                description = stringResource(spec.descRes),
                enabled = spec.enabled,
                toneUri = storedUri,
                defaultToneLabel = defaultToneLabel,
                silentToneLabel = silentToneLabel,
                onEnabledChange = spec.onEnabledChange,
                onChooseTone = { pickerTitle ->
                    tonePickerCoordinator.requestTonePicker(
                        NotificationTonePickerRequest(
                            channelTitle = rowTitle,
                            channelKey = spec.channel.channelId,
                            ringtoneType = RingtoneManager.TYPE_NOTIFICATION,
                            defaultUri = Settings.System.DEFAULT_NOTIFICATION_URI,
                            storedTone = storedUri,
                            pickerTitle = pickerTitle,
                            channelName = spec.channel.name,
                            onOpenSettings = { openChannelSettings(spec.channel) },
                        ),
                    )
                },
                onPreviewTone = { previewTone(spec.channel) },
                onOpenChannelSettings = { openChannelSettings(spec.channel) },
                ioDispatcher = ioDispatcher,
                dndStatusContent = if (spec.channel == BackgroundNotificationChannel.VIP_FRIEND_IM) {
                    {
                        VipDndOverrideStatusSection(
                            channelTitle = rowTitle,
                            canBypassDnd = vipCanBypassDnd,
                            enabled = spec.enabled,
                            onOpenChannelSettings = { openChannelSettings(spec.channel) },
                        )
                    }
                } else {
                    null
                },
            )
            if (spec.channel == BackgroundNotificationChannel.LINDEN_SALES && spec.enabled) {
                LindenSalesMinThresholdRow(
                    thresholdLinden = lindenSalesMinThreshold,
                    onThresholdSelected = host::setLindenSalesMinThreshold,
                )
            }
        }
        ThemedHorizontalDivider()
        NotificationToneChannelRow(
            channelId = Prefs.INCOMING_VOICE_CALL_TONE_CHANNEL_ID,
            title = incomingVoiceTitle,
            description = stringResource(FeatureSettingsR.string.sound_notif_channel_voice_incoming_call_desc),
            enabled = notifyIncomingVoiceCalls,
            toneUri = incomingVoiceCallRingtoneUri,
            defaultToneLabel = defaultToneLabel,
            silentToneLabel = silentToneLabel,
            onEnabledChange = host::setNotifyIncomingVoiceCalls,
            onChooseTone = { pickerTitle ->
                tonePickerCoordinator.requestTonePicker(
                    NotificationTonePickerRequest(
                        channelTitle = incomingVoiceTitle,
                        channelKey = Prefs.INCOMING_VOICE_CALL_TONE_CHANNEL_ID,
                        ringtoneType = RingtoneManager.TYPE_RINGTONE,
                        defaultUri = Settings.System.DEFAULT_RINGTONE_URI,
                        storedTone = incomingVoiceCallRingtoneUri,
                        pickerTitle = pickerTitle,
                        specialKey = Prefs.INCOMING_VOICE_CALL_TONE_CHANNEL_ID,
                        onOpenSettings = ::openDndGuardedIncomingVoiceCallChannelSettings,
                    ),
                )
            },
            onPreviewTone = ::previewIncomingVoiceCallRingtone,
            onOpenChannelSettings = { openIncomingVoiceCallChannelSettings() },
            ioDispatcher = ioDispatcher,
            dndStatusContent = {
                VipDndOverrideStatusSection(
                    channelTitle = vipIncomingVoiceTitle,
                    canBypassDnd = vipIncomingVoiceCanBypassDnd,
                    enabled = notifyIncomingVoiceCalls,
                    onOpenChannelSettings = { openIncomingVoiceCallChannelSettings(isVipCaller = true) },
                    statusTestTag = "sound_notif_${Prefs.VIP_INCOMING_VOICE_CALL_TONE_CHANNEL_ID}_dnd_status",
                    buttonTestTag = "sound_notif_${Prefs.VIP_INCOMING_VOICE_CALL_TONE_CHANNEL_ID}_dnd_settings_button",
                    channelLabel = vipIncomingVoiceTitle,
                )
            },
        )
        ThemedHorizontalDivider()
        NotificationToneChannelRow(
            channelId = Prefs.MISSED_VOICE_CALL_TONE_CHANNEL_ID,
            title = missedVoiceTitle,
            description = stringResource(FeatureSettingsR.string.sound_notif_channel_voice_missed_call_desc),
            enabled = notifyMissedVoiceCalls,
            toneUri = missedVoiceCallToneUri,
            defaultToneLabel = defaultToneLabel,
            silentToneLabel = silentToneLabel,
            onEnabledChange = host::setNotifyMissedVoiceCalls,
            onChooseTone = { pickerTitle ->
                tonePickerCoordinator.requestTonePicker(
                    NotificationTonePickerRequest(
                        channelTitle = missedVoiceTitle,
                        channelKey = Prefs.MISSED_VOICE_CALL_TONE_CHANNEL_ID,
                        ringtoneType = RingtoneManager.TYPE_NOTIFICATION,
                        defaultUri = Settings.System.DEFAULT_NOTIFICATION_URI,
                        storedTone = missedVoiceCallToneUri,
                        pickerTitle = pickerTitle,
                        specialKey = Prefs.MISSED_VOICE_CALL_TONE_CHANNEL_ID,
                        onOpenSettings = ::openDndGuardedMissedVoiceCallChannelSettings,
                    ),
                )
            },
            onPreviewTone = ::previewMissedVoiceCallTone,
            onOpenChannelSettings = { openMissedVoiceCallChannelSettings() },
            ioDispatcher = ioDispatcher,
            dndStatusContent = {
                VipDndOverrideStatusSection(
                    channelTitle = vipMissedVoiceTitle,
                    canBypassDnd = vipMissedVoiceCanBypassDnd,
                    enabled = notifyMissedVoiceCalls,
                    onOpenChannelSettings = { openMissedVoiceCallChannelSettings(isVipCaller = true) },
                    statusTestTag = "sound_notif_${Prefs.VIP_MISSED_VOICE_CALL_TONE_CHANNEL_ID}_dnd_status",
                    buttonTestTag = "sound_notif_${Prefs.VIP_MISSED_VOICE_CALL_TONE_CHANNEL_ID}_dnd_settings_button",
                    channelLabel = vipMissedVoiceTitle,
                )
            },
        )
        ThemedHorizontalDivider()
        NotificationToneChannelRow(
            channelId = Prefs.APP_UPDATES_TONE_CHANNEL_ID,
            title = appUpdatesTitle,
            description = stringResource(FeatureSettingsR.string.sound_notif_channel_app_updates_desc),
            enabled = notifyAppUpdates,
            toneUri = appUpdatesToneUri,
            defaultToneLabel = defaultToneLabel,
            silentToneLabel = silentToneLabel,
            onEnabledChange = host::setNotifyAppUpdates,
            onChooseTone = { pickerTitle ->
                tonePickerCoordinator.requestTonePicker(
                    NotificationTonePickerRequest(
                        channelTitle = appUpdatesTitle,
                        channelKey = Prefs.APP_UPDATES_TONE_CHANNEL_ID,
                        ringtoneType = RingtoneManager.TYPE_NOTIFICATION,
                        defaultUri = Settings.System.DEFAULT_NOTIFICATION_URI,
                        storedTone = appUpdatesToneUri,
                        pickerTitle = pickerTitle,
                        specialKey = Prefs.APP_UPDATES_TONE_CHANNEL_ID,
                        onOpenSettings = ::openAppUpdatesChannelSettings,
                    ),
                )
            },
            onPreviewTone = ::previewAppUpdatesTone,
            onOpenChannelSettings = ::openAppUpdatesChannelSettings,
            ioDispatcher = ioDispatcher,
        )
        ThemedHorizontalDivider()
        NotificationAlertsFriendPresenceSection(
            host = host,
            toastEnabled = friendPresenceToast,
            localChatEnabled = friendPresenceLocalChat,
            soundEnabled = friendOnlineState.perEventEnabled || friendOfflineState.perEventEnabled,
            soundSummary = friendPresenceSoundSuppressionSummary(friendOnlineState, friendOfflineState),
            historyEnabled = friendPresenceHistoryEnabled,
            testTagPrefix = "sound_notif_friend_presence",
        )
    }

    NotificationDndRotationGuardDialog(coordinator = tonePickerCoordinator)
}

@Composable
private fun NotificationAlertsFriendPresenceSection(
    host: ViewerHost,
    toastEnabled: Boolean,
    localChatEnabled: Boolean,
    soundEnabled: Boolean,
    soundSummary: String?,
    historyEnabled: Boolean,
    testTagPrefix: String,
) {
    FriendPresenceAlertsSubsection(
        toastEnabled = toastEnabled,
        localChatEnabled = localChatEnabled,
        soundEnabled = soundEnabled,
        onToastChange = host::setFriendPresenceToast,
        onLocalChatChange = host::setFriendPresenceLocalChat,
        onSoundChange = host::setFriendPresenceSound,
        testTagPrefix = testTagPrefix,
        soundSummary = soundSummary,
        historyEnabled = historyEnabled,
        onHistoryEnabledChange = host::setFriendPresenceHistoryEnabled,
        onClearHistory = host::clearFriendPresenceHistory,
    )
}

@Composable
private fun DndOverrideLostNoticeBanner(
    host: ViewerHost,
    dndOverrideLostChannels: Set<String>,
    categories: List<NotificationCategoryRowSpec>,
    incomingVoiceTitle: String,
    vipIncomingVoiceTitle: String,
    missedVoiceTitle: String,
    vipMissedVoiceTitle: String,
    appUpdatesTitle: String,
    openChannelSettings: (BackgroundNotificationChannel, String?) -> Unit,
    openIncomingVoiceCallChannelSettings: (Boolean) -> Unit,
    openMissedVoiceCallChannelSettings: (Boolean) -> Unit,
    openAppUpdatesChannelSettings: () -> Unit,
) {
    val channelTitleByKey = buildMap {
        for (spec in categories) {
            put(spec.channel.channelId, stringResource(spec.titleRes))
        }
        put(Prefs.INCOMING_VOICE_CALL_TONE_CHANNEL_ID, incomingVoiceTitle)
        put(Prefs.VIP_INCOMING_VOICE_CALL_TONE_CHANNEL_ID, vipIncomingVoiceTitle)
        put(Prefs.MISSED_VOICE_CALL_TONE_CHANNEL_ID, missedVoiceTitle)
        put(Prefs.VIP_MISSED_VOICE_CALL_TONE_CHANNEL_ID, vipMissedVoiceTitle)
        put(Prefs.APP_UPDATES_TONE_CHANNEL_ID, appUpdatesTitle)
    }
    ThemedInlineStatusBanner(
        title = viewerStringResource("sound_notif_dnd_reenable_title", "Re-enable Do Not Disturb override"),
        message = stringResource(FeatureSettingsR.string.sound_notif_dnd_reenable_body),
        tone = StatusBadgeTone.WARNING,
        liveRegionMode = LiveRegionMode.Assertive,
        markTitleAsHeading = true,
        modifier = Modifier.testTag("sound_notif_dnd_reenable_notice"),
        bottomAction = {
            ThemedFlowActionRow {
                for (channelKey in dndOverrideLostChannels) {
                    val parsedAccountKey = BackgroundNotificationChannel.parseAccountScopedLogicalKey(channelKey)
                    val resolvedAccount = parsedAccountKey?.let { parsed ->
                        host.resolveSavedAccountByScopeToken(parsed.sanitizedScopeToken)
                    }
                    val label = if (parsedAccountKey != null) {
                        val baseTitle = channelTitleByKey[parsedAccountKey.channel.channelId]
                            ?: parsedAccountKey.channel.displayName
                        val accountLabel = resolvedAccount?.first?.let { profile ->
                            val badge = profile.sanitizedRoleBadge()
                            if (badge != null) "${profile.residentName} ($badge)" else profile.residentName
                        } ?: parsedAccountKey.sanitizedScopeToken
                        "$baseTitle ($accountLabel)"
                    } else {
                        channelTitleByKey[channelKey] ?: channelKey
                    }
                    ThemedButton(
                        onClick = {
                            if (parsedAccountKey != null) {
                                val targetScope = resolvedAccount?.second ?: parsedAccountKey.sanitizedScopeToken
                                openChannelSettings(
                                    parsedAccountKey.channel,
                                    targetScope,
                                )
                            } else {
                                when (channelKey) {
                                    Prefs.INCOMING_VOICE_CALL_TONE_CHANNEL_ID -> openIncomingVoiceCallChannelSettings(false)

                                    Prefs.VIP_INCOMING_VOICE_CALL_TONE_CHANNEL_ID -> openIncomingVoiceCallChannelSettings(true)

                                    Prefs.MISSED_VOICE_CALL_TONE_CHANNEL_ID -> openMissedVoiceCallChannelSettings(false)

                                    Prefs.VIP_MISSED_VOICE_CALL_TONE_CHANNEL_ID -> openMissedVoiceCallChannelSettings(true)

                                    Prefs.APP_UPDATES_TONE_CHANNEL_ID -> openAppUpdatesChannelSettings()

                                    else ->
                                        BackgroundNotificationChannel.entries
                                            .firstOrNull { it.channelId == channelKey }
                                            ?.let { openChannelSettings(it, null) }
                                }
                            }
                        },
                        variant = ThemedButtonVariant.OUTLINED,
                        contentPadding = PaddingValues(horizontal = LocalLinkpointDensity.current.screenPadding, vertical = LocalLinkpointDensity.current.menuItemVerticalPadding),
                        modifier = Modifier.testTag("sound_notif_dnd_reenable_$channelKey"),
                    ) {
                        Text(text = stringResource(FeatureSettingsR.string.sound_notif_dnd_reenable_open_channel, label))
                    }
                }
                ThemedButton(
                    onClick = host::dismissDndOverrideLostNotice,
                    variant = ThemedButtonVariant.TEXT,
                    contentPadding = PaddingValues(horizontal = LocalLinkpointDensity.current.textButtonHorizontalPadding, vertical = LocalLinkpointDensity.current.menuItemVerticalPadding),
                    modifier = Modifier.testTag("sound_notif_dnd_reenable_dismiss"),
                ) {
                    Text(text = viewerStringResource("sound_notif_dnd_reenable_dismiss", "Dismiss"))
                }
            }
        },
    )
}

@Composable
private fun VipDndOverrideStatusSection(
    channelTitle: String,
    canBypassDnd: Boolean?,
    enabled: Boolean,
    onOpenChannelSettings: () -> Unit,
    statusTestTag: String = "sound_notif_vip_dnd_status",
    buttonTestTag: String = "sound_notif_vip_dnd_settings_button",
    channelLabel: String? = null,
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
    ) {
        if (channelLabel != null) {
            Text(
                text = channelLabel,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.linkpointHeading(),
            )
        }
        Text(
            text = stringResource(
                when (canBypassDnd) {
                    true -> FeatureSettingsR.string.sound_notif_vip_dnd_status_on
                    false -> FeatureSettingsR.string.sound_notif_vip_dnd_status_off
                    null -> ViewerResourceBridge.stringResByName("sound_notif_vip_dnd_status_unknown", "Do Not Disturb override: —")
                },
            ),
            style = MaterialTheme.typography.labelMedium,
            color = if (canBypassDnd == true) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
            modifier = Modifier
                .linkpointPoliteStatus()
                .testTag(statusTestTag),
        )
        if (canBypassDnd != true) {
            ThemedEntityActionButton(
                actionLabel = viewerStringResource("sound_notif_vip_dnd_open_settings", "Allow DND Override"),
                entityName = channelLabel ?: channelTitle,
                onClick = onOpenChannelSettings,
                enabled = enabled,
                style = EntityActionButtonStyle.OUTLINED,
                contentPadding = PaddingValues(
                    horizontal = LocalLinkpointDensity.current.screenPadding,
                    vertical = LocalLinkpointDensity.current.menuItemVerticalPadding,
                ),
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag(buttonTestTag),
            )
        } else if (channelLabel != null) {
            ThemedButton(
                onClick = onOpenChannelSettings,
                enabled = enabled,
                variant = ThemedButtonVariant.TEXT,
                contentPadding = PaddingValues(horizontal = LocalLinkpointDensity.current.textButtonHorizontalPadding, vertical = LocalLinkpointDensity.current.menuItemVerticalPadding),
                modifier = Modifier.testTag(buttonTestTag),
            ) {
                Text(text = stringResource(FeatureSettingsR.string.sound_notif_dnd_reenable_open_channel, channelLabel))
            }
        }
    }
}

@Composable
private fun NotificationToneChannelRow(
    channelId: String,
    title: String,
    description: String,
    enabled: Boolean,
    toneUri: String?,
    defaultToneLabel: String,
    silentToneLabel: String,
    onEnabledChange: (Boolean) -> Unit,
    onChooseTone: (pickerTitle: String) -> Unit,
    onPreviewTone: () -> Unit,
    onOpenChannelSettings: () -> Unit,
    ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    dndStatusContent: (@Composable () -> Unit)? = null,
) {
    val ctx = LocalContext.current
    val isSilent = Prefs.isSilentNotificationTone(toneUri)
    val resolvedToneTitle = rememberResolvedNotificationToneTitle(
        context = ctx,
        toneUri = toneUri,
        defaultLabel = defaultToneLabel,
        silentLabel = silentToneLabel,
        ioDispatcher = ioDispatcher,
    )
    val pickerTitle = stringResource(FeatureSettingsR.string.sound_notif_picker_title, title)
    val listSpacing = LocalLinkpointLook.current.densityTokens.listSpacing
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(listSpacing),
    ) {
        ThemedSwitchRow(
            title = title,
            summary = stringResource(
                FeatureSettingsR.string.sound_notif_channel_summary_with_tone,
                description,
                resolvedToneTitle,
            ),
            checked = enabled,
            onCheckedChange = onEnabledChange,
            modifier = Modifier.testTag("sound_notif_${channelId}_switch"),
        )
        dndStatusContent?.invoke()
        NotificationChannelActionRow(
            channelId = channelId,
            channelTitle = title,
            enabled = enabled,
            previewEnabled = enabled && !isSilent,
            onChooseTone = { onChooseTone(pickerTitle) },
            onPreview = onPreviewTone,
            onOpenOsSettings = onOpenChannelSettings,
        )
    }
}

@Composable
private fun NotificationChannelActionRow(
    channelId: String,
    channelTitle: String,
    enabled: Boolean,
    previewEnabled: Boolean,
    onChooseTone: () -> Unit,
    onPreview: () -> Unit,
    onOpenOsSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    ThemedFlowActionRow(modifier = modifier) {
        ThemedEntityActionButton(
            actionLabel = viewerStringResource("sound_notif_choose_tone", "Choose Tone"),
            entityName = channelTitle,
            onClick = onChooseTone,
            enabled = enabled,
            style = EntityActionButtonStyle.OUTLINED,
            contentPadding = PaddingValues(horizontal = LocalLinkpointDensity.current.screenPadding, vertical = LocalLinkpointDensity.current.menuItemVerticalPadding),
            modifier = Modifier.testTag("sound_notif_${channelId}_choose_tone"),
        )
        ThemedEntityActionButton(
            actionLabel = viewerStringResource("sound_notif_preview", "Preview"),
            entityName = channelTitle,
            onClick = onPreview,
            enabled = previewEnabled,
            style = EntityActionButtonStyle.OUTLINED,
            icon = LinkpointIcons.Media.VolumeOn,
            contentPadding = PaddingValues(horizontal = LocalLinkpointDensity.current.screenPadding, vertical = LocalLinkpointDensity.current.menuItemVerticalPadding),
            // ui-audio-quiet: notification tone preview button avoids masking the previewed tone
            playInteractionSound = false,
            modifier = Modifier.testTag("sound_notif_${channelId}_preview"),
        )
        ThemedEntityActionButton(
            actionLabel = viewerStringResource("sound_notif_os_settings", "OS Settings"),
            entityName = channelTitle,
            onClick = onOpenOsSettings,
            enabled = enabled,
            style = EntityActionButtonStyle.TEXT,
            contentPadding = PaddingValues(horizontal = LocalLinkpointDensity.current.textButtonHorizontalPadding, vertical = LocalLinkpointDensity.current.menuItemVerticalPadding),
            modifier = Modifier.testTag("sound_notif_${channelId}_os_settings"),
        )
    }
}

fun mapPickedNotificationToneUri(
    pickedUriString: String?,
    defaultUriString: String?,
): String? {
    val cleanPicked = pickedUriString?.trim()?.takeIf { it.isNotEmpty() }
        ?: return Prefs.NOTIFICATION_TONE_SILENT
    val cleanDefault = defaultUriString?.trim()?.takeIf { it.isNotEmpty() }
    if (cleanDefault != null && cleanPicked == cleanDefault) {
        return null
    }
    return Prefs.normalizeNotificationToneUri(cleanPicked)
}

@Composable
fun rememberResolvedNotificationToneTitle(
    context: android.content.Context,
    toneUri: String?,
    defaultLabel: String,
    silentLabel: String,
    ioDispatcher: kotlinx.coroutines.CoroutineDispatcher = kotlinx.coroutines.Dispatchers.IO,
    titleResolver: (android.content.Context, String?, String, String) -> String = ::resolveNotificationToneTitle,
): String {
    val fallbackLabel = remember(toneUri, defaultLabel, silentLabel) {
        if (Prefs.isSilentNotificationTone(toneUri)) silentLabel else defaultLabel
    }
    val needsAsyncLookup = remember(toneUri) {
        !Prefs.isSilentNotificationTone(toneUri) && !toneUri.isNullOrBlank()
    }
    val appContext = remember(context) { context.applicationContext ?: context }
    val resolved by produceState(
        initialValue = fallbackLabel,
        keys = arrayOf(appContext, toneUri, defaultLabel, silentLabel),
    ) {
        value = fallbackLabel
        if (needsAsyncLookup) {
            value = kotlinx.coroutines.withContext(ioDispatcher) {
                titleResolver(appContext, toneUri, defaultLabel, silentLabel)
            }
        }
    }
    return if (!needsAsyncLookup) fallbackLabel else resolved
}

fun resolveNotificationToneTitle(
    context: android.content.Context,
    toneUri: String?,
    defaultLabel: String,
    silentLabel: String,
): String {
    if (Prefs.isSilentNotificationTone(toneUri)) return silentLabel
    val parsed = toneUri?.trim()?.takeIf { it.isNotEmpty() }?.let { raw ->
        runCatching { raw.toUri() }.getOrNull()
    } ?: return defaultLabel
    return runCatching {
        RingtoneManager.getRingtone(context, parsed)
            ?.getTitle(context)
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
    }.getOrNull() ?: defaultLabel
}

private val LINDEN_SALES_THRESHOLD_PRESETS = listOf(0, 10, 50, 100, 500)

@Composable
private fun LindenSalesMinThresholdRow(
    thresholdLinden: Int,
    onThresholdSelected: (Int) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val density = LocalLinkpointDensity.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = density.cardPadding, vertical = density.compactSpacing)
            .testTag("sound_notif_linden_sales_threshold_row"),
        verticalArrangement = Arrangement.spacedBy(density.compactSpacing),
    ) {
        Text(
            text = stringResource(FeatureSettingsR.string.sound_notif_linden_sales_min_threshold_label),
            style = MaterialTheme.typography.labelMedium,
            color = cs.onSurfaceVariant,
        )
        ThemedRadioChipGroup(
            horizontalSpacing = density.compactSpacing,
            verticalSpacing = density.compactSpacing,
        ) {
            LINDEN_SALES_THRESHOLD_PRESETS.forEach { preset ->
                val label = if (preset == 0) {
                    stringResource(FeatureSettingsR.string.sound_notif_linden_sales_min_threshold_any)
                } else {
                    LocaleFormatters.formatLinden(preset)
                }
                RadioChip(
                    selected = thresholdLinden == preset,
                    onClick = { onThresholdSelected(preset) },
                    label = { Text(label) },
                    modifier = Modifier.testTag("sound_notif_linden_sales_threshold_$preset"),
                )
            }
            if (thresholdLinden !in LINDEN_SALES_THRESHOLD_PRESETS) {
                RadioChip(
                    selected = true,
                    onClick = { onThresholdSelected(thresholdLinden) },
                    label = { Text(LocaleFormatters.formatLinden(thresholdLinden)) },
                    modifier = Modifier.testTag("sound_notif_linden_sales_threshold_custom"),
                )
            }
        }
    }
}
