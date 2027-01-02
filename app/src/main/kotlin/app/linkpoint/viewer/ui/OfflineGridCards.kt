package app.linkpoint.viewer.ui

import android.content.ClipData
import android.content.Context
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.toClipEntry
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.cache.AssetCacheManager
import app.linkpoint.core.model.AssetUploadQuote
import app.linkpoint.core.model.AssetUploadResult
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.net.AutoReconnectState
import app.linkpoint.core.sim.LocalGridAccountInfo
import app.linkpoint.core.sim.LocalGridServer
import app.linkpoint.core.sim.LocalScenePrim
import app.linkpoint.core.sim.StudioProjectRecoveryResult
import app.linkpoint.core.sim.StudioProjectRecoveryStatus
import app.linkpoint.core.tools.PairingPayloadCodec
import app.linkpoint.core.util.runCatchingCancellable
import app.linkpoint.viewer.LocalGridRuntime
import app.linkpoint.viewer.LocalGridService
import app.linkpoint.viewer.LocalGridStatus
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.SafDocumentWriter
import app.linkpoint.viewer.security.SensitiveClipboard
import app.linkpoint.viewer.theme.CardStyle
import app.linkpoint.viewer.theme.ChamferMode
import app.linkpoint.viewer.theme.ChromeProfile
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPack
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.ui.components.AdaptiveActionButtonGroup
import app.linkpoint.viewer.ui.components.AdaptiveCardActionBar
import app.linkpoint.viewer.ui.components.AdaptiveCardActionStrategy
import app.linkpoint.viewer.ui.components.AdaptiveCardButtonAction
import app.linkpoint.viewer.ui.components.AdaptiveTwoColumnFormRow
import app.linkpoint.viewer.ui.components.EntityActionButtonStyle
import app.linkpoint.viewer.ui.components.LinkpointStateBlock
import app.linkpoint.viewer.ui.components.SafeListItem
import app.linkpoint.viewer.ui.components.SkeletonDetail
import app.linkpoint.viewer.ui.components.StateBlockKind
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedEntityActionButton
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.ThemedLinearTrack
import app.linkpoint.viewer.ui.components.ThemedRadioRow
import app.linkpoint.viewer.ui.components.ThemedStatusBadge
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.viewer.ui.components.resolveTerminalCrtBorderColor
import app.linkpoint.viewer.ui.qr.QrPairingSheet
import app.linkpoint.viewer.ui.qr.QrSummaryRow
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import java.util.UUID
import kotlin.math.ceil
import kotlin.math.roundToInt
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

/** Metadata displayed in the dashed OAR Archive Preview card. */
internal data class OfflineGridOarPreview(
    val fileName: String? = null,
    val regionName: String = LocalGridServer.REGION_NAME,
    val gridX: Int = LocalGridServer.REGION_X,
    val gridY: Int = LocalGridServer.REGION_Y,
    val primCount: Int = 0,
    val assetEntryCount: Int? = null,
)

/** Local asset staged in the Offline Grid Asset & SL Upload Center. */
internal data class StagedOfflineAsset(
    val id: UUID,
    val title: String,
    val assetType: String,
    val sizeBytes: Long,
)

/** Resolved `NewFileAgentInventory` upload descriptor for a staged asset type. */
internal data class StagedAssetUploadSpec(
    val assetType: String,
    val inventoryType: String,
    val assetTypeCode: Int,
    val invTypeCode: Int,
    val defaultFolderType: Int,
    val defaultSizeBytes: Long,
)

/** Pending two-step upload awaiting explicit user fee confirmation. */
internal data class PendingStagedAssetUpload(
    val asset: StagedOfflineAsset,
    val quote: AssetUploadQuote,
    val payload: ByteArray,
)

internal fun mapStagedAssetUploadSpec(rawType: String): StagedAssetUploadSpec = when (rawType.trim().lowercase(Locale.getDefault())) {
    "mesh", "3d mesh", "dae", "glb", "gltf" -> StagedAssetUploadSpec(
        assetType = "mesh",
        inventoryType = "object",
        assetTypeCode = 49,
        invTypeCode = 6,
        defaultFolderType = 6,
        defaultSizeBytes = 24_576L,
    )

    "sound", "audio", "wav", "ogg" -> StagedAssetUploadSpec(
        assetType = "sound",
        inventoryType = "sound",
        assetTypeCode = 1,
        invTypeCode = 1,
        defaultFolderType = 1,
        defaultSizeBytes = 16_384L,
    )

    "animation", "anim", "bvh" -> StagedAssetUploadSpec(
        assetType = "animatn",
        inventoryType = "animation",
        assetTypeCode = 20,
        invTypeCode = 19,
        defaultFolderType = 20,
        defaultSizeBytes = 8_192L,
    )

    "script", "lsl", "slua" -> StagedAssetUploadSpec(
        assetType = "lsltext",
        inventoryType = "script",
        assetTypeCode = 10,
        invTypeCode = 10,
        defaultFolderType = 10,
        defaultSizeBytes = 1_024L,
    )

    "notecard", "text", "txt" -> StagedAssetUploadSpec(
        assetType = "notecard",
        inventoryType = "notecard",
        assetTypeCode = 7,
        invTypeCode = 7,
        defaultFolderType = 7,
        defaultSizeBytes = 1_024L,
    )

    else -> StagedAssetUploadSpec(
        assetType = "texture",
        inventoryType = "texture",
        assetTypeCode = 0,
        invTypeCode = 0,
        defaultFolderType = 0,
        defaultSizeBytes = 4_096L,
    )
}

/** Computes a deterministic `0f..1f` recovery progress bar value from [AutoReconnectState]. */
internal fun computeRecoveryProgress(state: AutoReconnectState): Float = when (state) {
    AutoReconnectState.Idle -> 0f
    is AutoReconnectState.WaitingForNetwork -> (state.attempt.toFloat() / state.maxAttempts.coerceAtLeast(1)).coerceIn(0.05f, 1f)
    is AutoReconnectState.Scheduled -> (state.attempt.toFloat() / state.maxAttempts.coerceAtLeast(1)).coerceIn(0.05f, 1f)
    is AutoReconnectState.Attempting -> (state.attempt.toFloat() / state.maxAttempts.coerceAtLeast(1)).coerceIn(0.05f, 1f)
    is AutoReconnectState.Exhausted -> 1f
}

internal fun shouldShowOfflineGridRecoveryCard(
    localStatus: LocalGridStatus,
    autoReconnectState: AutoReconnectState,
): Boolean = autoReconnectState.isActive ||
    autoReconnectState is AutoReconnectState.Exhausted ||
    localStatus is LocalGridStatus.Stopped ||
    localStatus is LocalGridStatus.Failed

internal fun applyLocalGridServiceToggle(
    context: Context,
    prefs: Prefs,
    run: Boolean,
    shareable: Boolean,
) {
    prefs.localGridEnabled = run
    prefs.localGridShareable = shareable
    val intent = Intent(context, LocalGridService::class.java)
        .putExtra(LocalGridService.EXTRA_ENABLED, run)
        .putExtra(LocalGridService.EXTRA_SHAREABLE, shareable)
    if (run) {
        try {
            context.startForegroundService(intent)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            prefs.localGridEnabled = false
            LocalGridRuntime.update(
                LocalGridStatus.Failed(
                    e.toUserFacingError(
                        context = context,
                        fallbackResId = R.string.settings_local_region_service_start_failed,
                        logTag = "OfflineGridCards",
                    ),
                ),
            )
        }
    } else {
        context.stopService(intent)
        LocalGridRuntime.update(LocalGridStatus.Stopped)
    }
}

internal val OFFLINE_GRID_HERO_ACTION_STACK_BREAKPOINT: Dp = 300.dp

internal fun shouldStackOfflineGridHeroActions(
    maxWidth: Dp,
    fontScale: Float = 1f,
): Boolean = maxWidth < OFFLINE_GRID_HERO_ACTION_STACK_BREAKPOINT || fontScale >= 1.5f

/**
 * Dedicated Local Server Hero Card for `OfflineGridScreen`'s `status` sub-view.
 */
@Composable
internal fun OfflineGridServerHeroCard(
    localStatus: LocalGridStatus,
    localAccounts: List<LocalGridAccountInfo>,
    onOpenAccountSetup: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val density = LocalLinkpointLook.current.densityTokens
    val context = LocalContext.current
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    val prefs = remember { Prefs(context) }

    var shareable by remember { mutableStateOf(prefs.localGridShareable) }
    var previousStatus by remember { mutableStateOf<LocalGridStatus?>(null) }
    var statusLiveAnnouncement by remember { mutableStateOf<String?>(null) }
    var clipboardNotice by remember { mutableStateOf<String?>(null) }

    val hosting = localStatus as? LocalGridStatus.Hosting
    val isRunning = localStatus is LocalGridStatus.Starting || localStatus is LocalGridStatus.Hosting
    val activeResidentName = localAccounts.firstOrNull()?.fullName ?: "—"

    val (pillLabel, pillTone) = when (localStatus) {
        is LocalGridStatus.Hosting -> stringResource(R.string.offline_grid_status_online_pill) to StatusBadgeTone.POSITIVE
        is LocalGridStatus.Starting -> stringResource(R.string.offline_grid_status_starting_pill) to StatusBadgeTone.WARNING
        is LocalGridStatus.Failed -> stringResource(R.string.offline_grid_status_failed_pill) to StatusBadgeTone.ERROR
        is LocalGridStatus.Stopped -> stringResource(R.string.offline_grid_status_offline_pill) to StatusBadgeTone.NEUTRAL
    }

    LaunchedEffect(localStatus, shareable) {
        val prev = previousStatus
        if (prev != null && prev != localStatus) {
            statusLiveAnnouncement = when (localStatus) {
                is LocalGridStatus.Starting -> context.getString(R.string.settings_local_region_announce_starting)

                is LocalGridStatus.Hosting -> if (shareable) {
                    context.getString(R.string.settings_local_region_announce_hosting_lan)
                } else {
                    context.getString(R.string.settings_local_region_announce_hosting_device)
                }

                is LocalGridStatus.Stopped -> context.getString(R.string.settings_local_region_announce_stopped)

                is LocalGridStatus.Failed -> context.getString(R.string.settings_local_region_status_failed, localStatus.message)
            }
        }
        previousStatus = localStatus
    }

    ThemedToolPanel(
        title = stringResource(R.string.offline_grid_hero_title),
        subtitle = stringResource(R.string.offline_grid_hero_subtitle),
        accentColor = cs.primary,
        modifier = modifier.testTag("offline_grid_hero_card"),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ThemedStatusBadge(
                label = pillLabel,
                tone = pillTone,
                modifier = Modifier.testTag("offline_grid_hero_status_pill"),
            )
            Text(
                text = stringResource(
                    R.string.offline_grid_endpoint_label,
                    hosting?.loginUrl ?: "—",
                ),
                style = MaterialTheme.typography.labelSmall.copy(
                    fontFamily = LocalLinkpointLook.current.monoFontFamily,
                ),
                color = if (hosting != null) cs.primary else cs.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .weight(1f)
                    .padding(start = density.listSpacing)
                    .testTag("offline_grid_hero_endpoint"),
            )
        }

        Text(
            text = stringResource(R.string.offline_grid_active_resident_label, activeResidentName),
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium,
            color = cs.onSurface,
            modifier = Modifier.testTag("offline_grid_hero_active_resident"),
        )

        if (localStatus is LocalGridStatus.Failed) {
            Text(
                text = stringResource(R.string.settings_local_region_status_failed, localStatus.message),
                style = MaterialTheme.typography.bodySmall,
                color = cs.error,
            )
        }

        BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
            val stackActionsVertically = shouldStackOfflineGridHeroActions(
                maxWidth = maxWidth,
                fontScale = currentEffectiveFontScale(),
            )
            val renderToggleButton: @Composable (Modifier) -> Unit = { buttonModifier ->
                ThemedButton(
                    onClick = {
                        applyLocalGridServiceToggle(
                            context = context,
                            prefs = prefs,
                            run = !isRunning,
                            shareable = shareable,
                        )
                    },
                    variant = if (isRunning) ThemedButtonVariant.OUTLINED else ThemedButtonVariant.PRIMARY,
                    selected = isRunning,
                    modifier = buttonModifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("offline_grid_hero_toggle_button"),
                ) {
                    Icon(
                        imageVector = if (isRunning) LinkpointIcons.Media.Stop else LinkpointIcons.Media.Play,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(LocalLinkpointDensity.current.compactSpacing))
                    Text(
                        stringResource(
                            if (isRunning) R.string.offline_grid_stop_grid_btn else R.string.offline_grid_start_grid_btn,
                        ),
                    )
                }
            }
            val renderAccountSetupButton: @Composable (Modifier) -> Unit = { buttonModifier ->
                ThemedButton(
                    onClick = onOpenAccountSetup,
                    variant = ThemedButtonVariant.OUTLINED,
                    modifier = buttonModifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("offline_grid_hero_account_setup_button"),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Avatar.Profile,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(LocalLinkpointDensity.current.compactSpacing))
                    Text(stringResource(R.string.offline_grid_account_setup_btn))
                }
            }
            if (stackActionsVertically) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(density.listSpacing),
                ) {
                    renderToggleButton(Modifier.fillMaxWidth())
                    renderAccountSetupButton(Modifier.fillMaxWidth())
                }
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
                ) {
                    renderToggleButton(Modifier.weight(1f))
                    renderAccountSetupButton(Modifier.weight(1f))
                }
            }
        }

        if (!statusLiveAnnouncement.isNullOrBlank()) {
            Box(
                modifier = Modifier
                    .size(1.dp)
                    .linkpointPoliteStatus(announcement = statusLiveAnnouncement)
                    .testTag("offline_grid_hero_live_status"),
            )
        }

        ThemedHorizontalDivider()

        Text(
            text = stringResource(R.string.shell_more_access),
            style = MaterialTheme.typography.labelLarge,
        )
        Column(Modifier.selectableGroup()) {
            listOf(
                false to R.string.settings_local_region_access_device_only,
                true to R.string.settings_local_region_access_share_lan,
            ).forEach { (lan, labelRes) ->
                ThemedRadioRow(
                    title = stringResource(labelRes),
                    summary = stringResource(
                        if (lan) {
                            R.string.settings_local_region_lan_summary
                        } else {
                            R.string.settings_local_region_device_summary
                        },
                    ),
                    selected = shareable == lan,
                    onClick = {
                        shareable = lan
                        if (isRunning) {
                            applyLocalGridServiceToggle(
                                context = context,
                                prefs = prefs,
                                run = true,
                                shareable = lan,
                            )
                        } else {
                            prefs.localGridShareable = lan
                        }
                    },
                    modifier = Modifier.testTag(
                        if (lan) "offline_grid_access_lan" else "offline_grid_access_device",
                    ),
                )
            }
        }

        if (hosting != null) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = hosting.loginUrl,
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.bodySmall,
                )
                ThemedEntityActionButton(
                    actionLabel = stringResource(R.string.shell_more_copy),
                    entityName = stringResource(R.string.settings_local_region_entity_login_url),
                    style = EntityActionButtonStyle.TEXT,
                    onClick = {
                        scope.launch {
                            clipboard.setClipEntry(
                                ClipData.newPlainText(
                                    context.getString(R.string.settings_local_region_clipboard_login_url_label),
                                    hosting.loginUrl,
                                ).toClipEntry(),
                            )
                            clipboardNotice = context.getString(R.string.settings_local_region_copied_login_url)
                        }
                    },
                )
            }
            val inviteCode = hosting.inviteCode
            if (shareable && inviteCode != null) {
                var showLocalRegionQr by rememberSaveable { mutableStateOf(false) }
                val localRegionQrPayload = remember(hosting.loginUrl, inviteCode, hosting.tlsFingerprintSha256) {
                    PairingPayloadCodec.encodeLocalRegion(
                        loginUrl = hosting.loginUrl,
                        inviteCode = inviteCode,
                        tlsFingerprintSha256 = hosting.tlsFingerprintSha256,
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = stringResource(R.string.shell_more_invite_code, inviteCode),
                        modifier = Modifier.weight(1f),
                        style = MaterialTheme.typography.bodySmall,
                    )
                    ThemedEntityActionButton(
                        actionLabel = stringResource(R.string.shell_more_copy),
                        entityName = stringResource(R.string.settings_local_region_entity_invite_code),
                        style = EntityActionButtonStyle.TEXT,
                        onClick = {
                            scope.launch {
                                clipboard.setClipEntry(
                                    SensitiveClipboard
                                        .newPlainText(
                                            context.getString(R.string.settings_local_region_clipboard_invite_code_label),
                                            inviteCode,
                                            isSensitive = true,
                                        ).toClipEntry(),
                                )
                                clipboardNotice = context.getString(R.string.settings_local_region_copied_invite_code)
                            }
                        },
                    )
                }
                if (localRegionQrPayload != null) {
                    ThemedButton(
                        onClick = { showLocalRegionQr = true },
                        variant = ThemedButtonVariant.OUTLINED,
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .testTag("offline_grid_hero_show_qr"),
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.Action.QrCode,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(LocalLinkpointDensity.current.itemSpacing))
                        Text(stringResource(FeatureWorldToolsR.string.qr_action_show))
                    }
                    if (showLocalRegionQr) {
                        QrPairingSheet(
                            title = stringResource(R.string.qr_sheet_title_local_region),
                            qrPayload = localRegionQrPayload,
                            summaryRows = listOf(
                                QrSummaryRow(stringResource(R.string.qr_summary_login_url), hosting.loginUrl),
                                QrSummaryRow(stringResource(R.string.qr_summary_invite_code), inviteCode),
                            ),
                            isSensitive = true,
                            copyActionLabel = stringResource(R.string.qr_copy_invite),
                            onCopyClick = {
                                scope.launch {
                                    clipboard.setClipEntry(
                                        SensitiveClipboard
                                            .newPlainText(
                                                context.getString(R.string.settings_local_region_clipboard_invite_label),
                                                localRegionQrPayload,
                                                isSensitive = true,
                                            ).toClipEntry(),
                                    )
                                    clipboardNotice = context.getString(R.string.settings_local_region_copied_pairing_uri)
                                }
                            },
                            onDismiss = { showLocalRegionQr = false },
                        )
                    }
                }
            }
        }

        clipboardNotice?.let { msg ->
            ThemedInlineStatusBanner(
                message = msg,
                tone = StatusBadgeTone.PRIMARY,
                textStyle = MaterialTheme.typography.labelSmall,
                liveRegionMode = LiveRegionMode.Polite,
                modifier = Modifier.testTag("offline_grid_clipboard_notice"),
            )
        }
    }
}

/**
 * Automated Recovery card displayed in `OfflineGridScreen`'s `status` sub-view whenever
 * [ViewerHost.autoReconnectState] is active/exhausted or the local server is stopped/failed.
 */
@Composable
internal fun OfflineGridRecoveryCard(
    localStatus: LocalGridStatus,
    autoReconnectState: AutoReconnectState,
    onRetryNow: () -> Unit,
    onCancelRecovery: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val density = LocalLinkpointLook.current.densityTokens
    val context = LocalContext.current
    var recoveryNotice by remember { mutableStateOf<String?>(null) }

    val (badgeLabel, badgeTone, detailText) = when (autoReconnectState) {
        is AutoReconnectState.WaitingForNetwork -> Triple(
            stringResource(R.string.offline_grid_recovery_waiting_badge),
            StatusBadgeTone.WARNING,
            stringResource(
                R.string.offline_grid_recovery_waiting_body,
                autoReconnectState.attempt,
                autoReconnectState.maxAttempts,
            ),
        )

        is AutoReconnectState.Scheduled -> {
            val sec = ceil(autoReconnectState.delayMs / 1000.0).toInt().coerceAtLeast(1)
            Triple(
                stringResource(
                    R.string.offline_grid_recovery_attempt_badge,
                    autoReconnectState.attempt,
                    autoReconnectState.maxAttempts,
                ),
                StatusBadgeTone.WARNING,
                stringResource(
                    R.string.offline_grid_recovery_scheduled,
                    sec,
                    autoReconnectState.attempt,
                    autoReconnectState.maxAttempts,
                ),
            )
        }

        is AutoReconnectState.Attempting -> Triple(
            stringResource(
                R.string.offline_grid_recovery_attempt_badge,
                autoReconnectState.attempt,
                autoReconnectState.maxAttempts,
            ),
            StatusBadgeTone.PRIMARY,
            stringResource(
                R.string.offline_grid_recovery_attempting,
                autoReconnectState.attempt,
                autoReconnectState.maxAttempts,
            ),
        )

        is AutoReconnectState.Exhausted -> Triple(
            stringResource(R.string.offline_grid_recovery_exhausted_badge),
            StatusBadgeTone.ERROR,
            pluralStringResource(R.plurals.offline_grid_recovery_exhausted_body, autoReconnectState.attempts, autoReconnectState.attempts),
        )

        AutoReconnectState.Idle -> Triple(
            stringResource(R.string.offline_grid_recovery_stopped_badge),
            if (localStatus is LocalGridStatus.Failed) StatusBadgeTone.ERROR else StatusBadgeTone.NEUTRAL,
            stringResource(R.string.offline_grid_recovery_stopped_body),
        )
    }

    val progress = computeRecoveryProgress(autoReconnectState)
    val percent = (progress * 100f).roundToInt().coerceIn(0, 100)
    val trackFillColor = when (autoReconnectState) {
        is AutoReconnectState.Exhausted -> cs.error

        is AutoReconnectState.WaitingForNetwork,
        is AutoReconnectState.Scheduled,
        -> lp.warn

        else -> cs.primary
    }

    ThemedToolPanel(
        title = stringResource(R.string.offline_grid_recovery_title),
        subtitle = stringResource(R.string.offline_grid_recovery_subtitle),
        accentColor = if (autoReconnectState is AutoReconnectState.Exhausted) cs.error else lp.warn,
        modifier = modifier.testTag("offline_grid_recovery_card"),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ThemedStatusBadge(
                label = badgeLabel,
                tone = badgeTone,
                modifier = Modifier.testTag("offline_grid_recovery_badge"),
            )
        }
        Text(
            text = detailText,
            style = MaterialTheme.typography.bodySmall,
            color = cs.onSurfaceVariant,
        )
        ThemedLinearTrack(
            progress = progress,
            fillColor = trackFillColor,
            height = 8.dp,
            contentDescription = stringResource(R.string.offline_grid_recovery_progress_cd),
            stateDescription = stringResource(R.string.offline_grid_recovery_progress_state, percent),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("offline_grid_recovery_progress"),
        )
        AdaptiveCardActionBar(
            actions = listOf(
                AdaptiveCardButtonAction(
                    label = stringResource(R.string.offline_grid_recovery_retry_btn),
                    onClick = {
                        recoveryNotice = context.getString(R.string.offline_grid_recovery_retry_notice)
                        onRetryNow()
                    },
                    icon = LinkpointIcons.Action.Refresh,
                    testTag = "offline_grid_recovery_retry_button",
                ),
                AdaptiveCardButtonAction(
                    label = stringResource(R.string.offline_grid_recovery_cancel_btn),
                    onClick = {
                        recoveryNotice = context.getString(R.string.offline_grid_recovery_cancelled_notice)
                        onCancelRecovery()
                    },
                    variant = ThemedButtonVariant.OUTLINED,
                    weight = null,
                    testTag = "offline_grid_recovery_cancel_button",
                ),
            ),
            strategy = AdaptiveCardActionStrategy.STACKED_ROWS,
            horizontalSpacing = density.listSpacing,
            verticalSpacing = density.listSpacing,
        )
        recoveryNotice?.let { msg ->
            ThemedInlineStatusBanner(
                message = msg,
                tone = StatusBadgeTone.PRIMARY,
                textStyle = MaterialTheme.typography.labelSmall,
                liveRegionMode = LiveRegionMode.Polite,
                modifier = Modifier.testTag("offline_grid_recovery_notice"),
            )
        }
    }
}

/**
 * Resolved border styling for [OfflineGridOarPreviewCard], derived from active theme tokens.
 */
@Immutable
internal data class OfflineGridOarPreviewBorderSpec(
    val color: Color,
    val strokeWidth: Dp,
    val dashed: Boolean,
    val cornerRadius: Dp,
    val chamfered: Boolean,
    val chamferMode: ChamferMode = ChamferMode.NONE,
)

/**
 * Resolves border color, stroke width, dash state, and corner geometry for
 * [OfflineGridOarPreviewCard] from active theme tokens.
 *
 * Under [ChromeProfile.TERMINAL_CRT] (`LayoutPacks.TERMINAL`, `LayoutPacks.PIP_BOY`), uses a solid
 * primary-tinted wireframe border contrast-clamped via [resolveTerminalCrtBorderColor] at
 * [ResolvedLook.controlBorderWidth] (`1.dp` standard, `2.dp` High Contrast) to match
 * [ThemedToolPanel]. Under High Contrast on any pack, switches to a solid `>= 2.dp` border meeting
 * [ResolvedLook.chromeFloor]. Standard non-Terminal packs keep dashed framing with contrast-clamped
 * [ResolvedLook.controlBorder].
 */
internal fun resolveOfflineGridOarPreviewBorderSpec(
    look: ResolvedLook,
    layout: LayoutPack,
    colorScheme: ColorScheme,
): OfflineGridOarPreviewBorderSpec {
    val isTerminalCrt = look.chromeProfile == ChromeProfile.TERMINAL_CRT
    val borderColor = if (isTerminalCrt) {
        resolveTerminalCrtBorderColor(
            accentColor = colorScheme.primary,
            panelSurface = look.panelSurface,
            chromeFloor = look.chromeFloor,
        )
    } else {
        ColorContrast.ensureMinContrast(
            fg = look.controlBorder,
            bg = look.panelSurface,
            minRatio = look.chromeFloor,
        )
    }
    return OfflineGridOarPreviewBorderSpec(
        color = borderColor,
        strokeWidth = look.controlBorderWidth,
        dashed = !isTerminalCrt && !look.highContrast,
        cornerRadius = layout.cornerMedium,
        chamfered = layout.look.card == CardStyle.CHAMFER,
        chamferMode = layout.chamferMode,
    )
}

/**
 * OAR archive preview card displayed in `OfflineGridScreen`'s `oar` sub-view.
 * Uses a dashed border on standard non-Terminal packs and a solid contrast-verified wireframe
 * border under [ChromeProfile.TERMINAL_CRT] and High Contrast mode.
 */
@Composable
internal fun OfflineGridOarPreviewCard(
    preview: OfflineGridOarPreview,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val layout = LocalLinkpointLayout.current
    val density = look.densityTokens
    val borderSpec = resolveOfflineGridOarPreviewBorderSpec(
        look = look,
        layout = layout,
        colorScheme = cs,
    )
    val isChamfered = layout.look.card == CardStyle.CHAMFER
    val outlinePath = remember { Path() }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .testTag("offline_grid_oar_preview_card")
            .drawBehind {
                val strokeWidth = borderSpec.strokeWidth.toPx()
                val stroke = Stroke(
                    width = strokeWidth,
                    pathEffect = if (borderSpec.dashed) {
                        PathEffect.dashPathEffect(floatArrayOf(8.dp.toPx(), 6.dp.toPx()), 0f)
                    } else {
                        null
                    },
                )
                if (isChamfered) {
                    buildChamferedRectPath(
                        path = outlinePath,
                        left = strokeWidth / 2f,
                        top = strokeWidth / 2f,
                        width = size.width - strokeWidth,
                        height = size.height - strokeWidth,
                        cutPx = 8.dp.toPx(),
                        chamferMode = borderSpec.chamferMode,
                        layoutDirection = layoutDirection,
                    )
                    drawPath(
                        path = outlinePath,
                        color = borderSpec.color,
                        style = stroke,
                    )
                } else {
                    val radiusPx = borderSpec.cornerRadius.toPx()
                    drawRoundRect(
                        color = borderSpec.color,
                        topLeft = Offset(strokeWidth / 2f, strokeWidth / 2f),
                        size = Size(size.width - strokeWidth, size.height - strokeWidth),
                        cornerRadius = CornerRadius(radiusPx, radiusPx),
                        style = stroke,
                    )
                }
            }
            .padding(density.sectionSpacing),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(density.listSpacing),
        ) {
            Text(
                text = stringResource(R.string.offline_grid_oar_preview_title),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = cs.onSurface,
            )
            Text(
                text = stringResource(
                    R.string.offline_grid_oar_preview_file,
                    preview.fileName?.takeIf { it.isNotBlank() } ?: "—",
                ),
                style = MaterialTheme.typography.bodySmall.copy(fontFamily = look.monoFontFamily),
                color = cs.primary,
                modifier = Modifier.testTag("offline_grid_oar_preview_filename"),
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(density.sectionSpacing),
            ) {
                Text(
                    text = stringResource(R.string.offline_grid_oar_preview_region, preview.regionName),
                    style = MaterialTheme.typography.labelMedium,
                    color = cs.onSurface,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("offline_grid_oar_preview_region"),
                )
                Text(
                    text = stringResource(
                        R.string.offline_grid_oar_preview_coords,
                        preview.gridX,
                        preview.gridY,
                    ),
                    style = MaterialTheme.typography.labelMedium.copy(fontFamily = look.monoFontFamily),
                    color = cs.onSurfaceVariant,
                    modifier = Modifier.testTag("offline_grid_oar_preview_coords"),
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(density.sectionSpacing),
            ) {
                Text(
                    text = stringResource(R.string.offline_grid_oar_preview_prims, preview.primCount),
                    style = MaterialTheme.typography.labelMedium,
                    color = cs.onSurface,
                    modifier = Modifier.testTag("offline_grid_oar_preview_prims"),
                )
                preview.assetEntryCount?.let { count ->
                    Text(
                        text = stringResource(R.string.offline_grid_oar_preview_assets, count),
                        style = MaterialTheme.typography.labelMedium,
                        color = cs.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

/**
 * Local Asset & SL Upload Center displayed above the scene prim list in `OfflineGridScreen`'s
 * `assets` sub-view, enforcing explicit two-step `NewFileAgentInventory` fee confirmation.
 */
@Composable
internal fun OfflineGridAssetUploadCard(
    host: ViewerHost?,
    stagedAssets: List<StagedOfflineAsset>,
    onStageAsset: (title: String, assetType: String) -> Unit,
    modifier: Modifier = Modifier,
    onRequestUploadQuote: (suspend (asset: StagedOfflineAsset, spec: StagedAssetUploadSpec) -> AssetUploadQuote)? = null,
    onConfirmUpload: (suspend (quote: AssetUploadQuote, payload: ByteArray) -> AssetUploadResult)? = null,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val density = look.densityTokens
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()

    val connState = host?.session?.state?.collectAsStateWithLifecycle()?.value ?: ConnectionState.DISCONNECTED
    val caps = host?.session?.capabilities?.collectAsStateWithLifecycle()?.value.orEmpty()
    val balanceLinden = host?.session?.balance?.collectAsStateWithLifecycle()?.value
    val isConnected = onRequestUploadQuote != null || connState == ConnectionState.CONNECTED
    val hasUploadCap = onRequestUploadQuote != null ||
        (connState == ConnectionState.CONNECTED && !caps["NewFileAgentInventory"].isNullOrBlank())

    var assetTitleInput by rememberSaveable { mutableStateOf("") }
    var assetTypeInput by rememberSaveable { mutableStateOf("") }
    var uploadNotice by remember { mutableStateOf<String?>(null) }
    var uploadNoticeIsError by remember { mutableStateOf(false) }
    var uploadBusy by remember { mutableStateOf(false) }
    var pendingUpload by remember { mutableStateOf<PendingStagedAssetUpload?>(null) }

    val presetTypes = listOf(
        stringResource(R.string.offline_grid_asset_type_texture),
        stringResource(R.string.offline_grid_asset_type_mesh),
        stringResource(R.string.offline_grid_asset_type_sound),
        stringResource(R.string.offline_grid_asset_type_animation),
        stringResource(R.string.offline_grid_asset_type_script),
    )

    ThemedToolPanel(
        title = stringResource(R.string.offline_grid_asset_upload_center_title),
        subtitle = stringResource(R.string.offline_grid_asset_upload_center_subtitle),
        accentColor = cs.primary,
        modifier = modifier.testTag("offline_grid_asset_upload_card"),
    ) {
        AdaptiveTwoColumnFormRow(
            firstWeight = 1f,
            secondWeight = 0.8f,
            horizontalSpacing = density.listSpacing,
            verticalSpacing = density.listSpacing,
            itemVerticalAlignment = Alignment.Top,
            first = { fieldModifier ->
                ThemedTextField(
                    value = assetTitleInput,
                    onValueChange = { assetTitleInput = it },
                    label = { Text(stringResource(R.string.offline_grid_asset_title_label)) },
                    singleLine = true,
                    modifier = fieldModifier.testTag("offline_grid_asset_title_input"),
                )
            },
            second = { fieldModifier ->
                ThemedTextField(
                    value = assetTypeInput,
                    onValueChange = { assetTypeInput = it },
                    label = { Text(stringResource(R.string.offline_grid_asset_type_label)) },
                    singleLine = true,
                    modifier = fieldModifier.testTag("offline_grid_asset_type_input"),
                )
            },
        )

        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
            verticalArrangement = Arrangement.spacedBy(density.listSpacing),
        ) {
            presetTypes.forEach { preset ->
                ThemedChip(
                    selected = assetTypeInput.equals(preset, ignoreCase = true),
                    onClick = { assetTypeInput = preset },
                    label = { Text(preset) },
                )
            }
        }

        ThemedButton(
            enabled = assetTitleInput.isNotBlank() && assetTypeInput.isNotBlank(),
            onClick = {
                val title = assetTitleInput.trim()
                val type = assetTypeInput.trim()
                onStageAsset(title, type)
                uploadNotice = ctx.getString(R.string.offline_grid_asset_staged_notice, title, type)
                uploadNoticeIsError = false
                assetTitleInput = ""
            },
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 48.dp)
                .testTag("offline_grid_asset_add_button"),
        ) {
            Icon(LinkpointIcons.Action.Add, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(LocalLinkpointDensity.current.compactSpacing))
            Text(stringResource(R.string.offline_grid_asset_add_btn))
        }

        uploadNotice?.let { msg ->
            ThemedInlineStatusBanner(
                message = msg,
                tone = if (uploadNoticeIsError) StatusBadgeTone.ERROR else StatusBadgeTone.PRIMARY,
                icon = if (uploadNoticeIsError) LinkpointIcons.Status.Warning else null,
                textStyle = MaterialTheme.typography.labelSmall,
                liveRegionMode = if (uploadNoticeIsError) LiveRegionMode.Assertive else LiveRegionMode.Polite,
                modifier = Modifier.testTag("offline_grid_asset_upload_notice"),
            )
        }

        ThemedHorizontalDivider()

        if (stagedAssets.isEmpty()) {
            LinkpointStateBlock(
                kind = StateBlockKind.EMPTY,
                title = stringResource(R.string.offline_grid_asset_upload_center_title),
                message = stringResource(R.string.offline_grid_asset_staged_empty),
                icon = LinkpointIcons.System.CloudUpload,
                modifier = Modifier.fillMaxWidth(),
                scrollable = false,
            )
        } else {
            stagedAssets.forEach { asset ->
                SafeListItem(
                    headlineContent = {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
                        ) {
                            Text(
                                text = asset.title,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false),
                            )
                            ThemedStatusBadge(
                                label = asset.assetType,
                                tone = StatusBadgeTone.PRIMARY,
                            )
                        }
                    },
                    supportingContent = {
                        Column(verticalArrangement = Arrangement.spacedBy(density.listSpacing)) {
                            Text(
                                text = stringResource(R.string.offline_grid_asset_uuid_label, asset.id.toString()),
                                style = MaterialTheme.typography.labelSmall.copy(fontFamily = look.monoFontFamily),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = stringResource(
                                    R.string.offline_grid_asset_size_label,
                                    AssetCacheManager.formatBytes(asset.sizeBytes),
                                ),
                                style = MaterialTheme.typography.labelSmall,
                                color = cs.onSurfaceVariant,
                            )
                        }
                    },
                    trailingContent = {
                        ThemedButton(
                            enabled = !uploadBusy,
                            onClick = {
                                if (!isConnected) {
                                    uploadNotice = ctx.getString(R.string.offline_grid_asset_upload_offline_prompt)
                                    uploadNoticeIsError = true
                                    return@ThemedButton
                                }
                                if (!hasUploadCap) {
                                    uploadNotice = ctx.getString(R.string.offline_grid_asset_upload_cap_missing)
                                    uploadNoticeIsError = true
                                    return@ThemedButton
                                }
                                val spec = mapStagedAssetUploadSpec(asset.assetType)
                                val payload = "linkpoint-staged-asset:${asset.id}:${asset.title}:${asset.assetType}"
                                    .toByteArray(Charsets.UTF_8)
                                uploadBusy = true
                                uploadNotice = ctx.getString(R.string.offline_grid_asset_quoting)
                                uploadNoticeIsError = false
                                scope.launch {
                                    try {
                                        val quote = if (onRequestUploadQuote != null) {
                                            onRequestUploadQuote(asset, spec)
                                        } else {
                                            requireNotNull(host).session.requestAssetUploadQuote(
                                                assetType = spec.assetType,
                                                inventoryType = spec.inventoryType,
                                                assetTypeCode = spec.assetTypeCode,
                                                invTypeCode = spec.invTypeCode,
                                                typeDefaultFolder = spec.defaultFolderType,
                                                name = asset.title,
                                            )
                                        }
                                        pendingUpload = PendingStagedAssetUpload(
                                            asset = asset,
                                            quote = quote,
                                            payload = payload,
                                        )
                                        uploadNotice = null
                                    } catch (e: CancellationException) {
                                        throw e
                                    } catch (e: Exception) {
                                        uploadNotice = ctx.getString(
                                            R.string.offline_grid_asset_upload_failed,
                                            e.toUserFacingError(
                                                context = ctx,
                                                fallbackResId = R.string.shell_dest_unknown_error,
                                                logTag = "OfflineGridUpload",
                                            ),
                                        )
                                        uploadNoticeIsError = true
                                    } finally {
                                        uploadBusy = false
                                    }
                                }
                            },
                            variant = ThemedButtonVariant.OUTLINED,
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("offline_grid_asset_upload_${asset.id}"),
                        ) {
                            Icon(LinkpointIcons.System.CloudUpload, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(LocalLinkpointDensity.current.microSpacing))
                            Text(stringResource(R.string.offline_grid_asset_upload_btn))
                        }
                    },
                )
                ThemedHorizontalDivider()
            }
        }
    }

    pendingUpload?.let { pending ->
        OfflineGridAssetUploadFeeDialog(
            pending = pending,
            balanceLinden = balanceLinden,
            busy = uploadBusy,
            onDismiss = { if (!uploadBusy) pendingUpload = null },
            onConfirm = {
                uploadBusy = true
                uploadNotice = ctx.getString(R.string.offline_grid_asset_uploading, pending.asset.title)
                uploadNoticeIsError = false
                scope.launch {
                    try {
                        val uploaded = if (onConfirmUpload != null) {
                            onConfirmUpload(pending.quote, pending.payload)
                        } else {
                            requireNotNull(host).session.confirmAssetUpload(pending.quote, pending.payload)
                        }
                        pendingUpload = null
                        uploadNotice = ctx.getString(
                            R.string.offline_grid_asset_upload_succeeded,
                            pending.asset.title,
                            uploaded.assetId.toString(),
                        )
                        uploadNoticeIsError = false
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        pendingUpload = null
                        uploadNotice = ctx.getString(
                            R.string.offline_grid_asset_upload_failed,
                            e.toUserFacingError(
                                context = ctx,
                                fallbackResId = R.string.shell_dest_unknown_error,
                                logTag = "OfflineGridUpload",
                            ),
                        )
                        uploadNoticeIsError = true
                    } finally {
                        uploadBusy = false
                    }
                }
            },
        )
    }
}

@Composable
internal fun OfflineGridAssetUploadFeeDialog(
    pending: PendingStagedAssetUpload,
    balanceLinden: Int?,
    busy: Boolean,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    val density = LocalLinkpointLook.current.densityTokens
    val fee = pending.quote.uploadPrice
    val shortfall = AssetUploadLogic.balanceShortfall(balanceLinden, pending.quote)
    val remaining = AssetUploadLogic.remainingBalance(balanceLinden, pending.quote)
    val canConfirm = !busy && shortfall == 0

    ThemedDialog(
        title = stringResource(R.string.offline_grid_asset_fee_confirm_title),
        onDismissRequest = onDismiss,
        canDismiss = !busy,
        modifier = Modifier.testTag("offline_grid_asset_fee_confirm_dialog"),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(density.sectionSpacing),
        ) {
            Text(
                text = if (fee > 0) {
                    stringResource(
                        R.string.offline_grid_asset_fee_confirm_body_fee,
                        pending.asset.title,
                        pending.asset.assetType,
                        fee,
                    )
                } else {
                    stringResource(
                        R.string.offline_grid_asset_fee_confirm_body_free,
                        pending.asset.title,
                        pending.asset.assetType,
                    )
                },
                style = MaterialTheme.typography.bodyMedium,
                color = contentCs.onSurface,
            )
            if (balanceLinden != null && remaining != null) {
                Text(
                    text = if (shortfall > 0) {
                        stringResource(R.string.thumbnail_upload_confirm_insufficient, shortfall)
                    } else {
                        stringResource(R.string.thumbnail_upload_confirm_balance, balanceLinden, remaining)
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = if (shortfall > 0) contentCs.error else contentCs.onSurfaceVariant,
                )
            }
            ThemedFlowActionRow(
                horizontalArrangement = Arrangement.spacedBy(density.listSpacing, Alignment.End),
                verticalSpacing = density.listSpacing,
            ) {
                ThemedButton(
                    onClick = onDismiss,
                    enabled = !busy,
                    variant = ThemedButtonVariant.OUTLINED,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("offline_grid_asset_fee_cancel"),
                ) {
                    Text(stringResource(UiComponentsR.string.action_cancel))
                }
                ThemedButton(
                    onClick = onConfirm,
                    enabled = canConfirm,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("offline_grid_asset_fee_confirm"),
                ) {
                    Text(
                        text = if (fee > 0) {
                            stringResource(R.string.thumbnail_upload_confirm_btn_fee, fee)
                        } else {
                            stringResource(R.string.thumbnail_upload_confirm_btn_free)
                        },
                    )
                }
            }
        }
    }
}

/**
 * Storage & Cache Sizing Manager card for `OfflineGridScreen`'s `cache` sub-view, sharing
 * [SharedCacheBudgetSlider] and [CacheCapacityGaugeBar] with `ViewerHost.cacheTotalLimitMb`.
 */
@Composable
internal fun OfflineGridCacheSizingCard(
    host: ViewerHost?,
    usedBytes: Long,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val ctx = LocalContext.current
    val persistedLimitMb = host?.cacheTotalLimitMb?.collectAsStateWithLifecycle()?.value
        ?: AssetCacheManager.DEFAULT_TOTAL_CACHE_MB
    var sliderMb by remember(persistedLimitMb) { mutableIntStateOf(persistedLimitMb) }
    var budgetAnnouncement by remember { mutableStateOf<String?>(null) }

    ThemedToolPanel(
        title = stringResource(R.string.offline_grid_cache_sizing_title),
        subtitle = stringResource(R.string.offline_grid_cache_sizing_subtitle),
        accentColor = cs.primary,
        modifier = modifier.testTag("offline_grid_cache_sizing_card"),
    ) {
        CacheCapacityGaugeBar(
            usedBytes = usedBytes,
            limitMb = sliderMb,
            gaugeTestTag = "offline_grid_cache_capacity_gauge",
        )
        SharedCacheBudgetSlider(
            sliderMb = sliderMb,
            onSliderMbChange = { nextMb -> sliderMb = nextMb },
            onValueChangeFinished = {
                val committedMb = sliderMb
                host?.setCacheTotalLimitMb(committedMb)
                budgetAnnouncement = ctx.getString(
                    R.string.offline_grid_cache_budget_announced,
                    AssetCacheManager.formatMbBudget(committedMb),
                )
            },
            sliderTestTag = "offline_grid_cache_budget_slider",
            showHeader = true,
        )
        budgetAnnouncement?.let { msg ->
            ThemedInlineStatusBanner(
                message = msg,
                tone = StatusBadgeTone.PRIMARY,
                textStyle = MaterialTheme.typography.labelSmall,
                liveRegionMode = LiveRegionMode.Polite,
                modifier = Modifier.testTag("offline_grid_cache_budget_announcement"),
            )
        }
    }
}

/**
 * PrimForge Studio `.pfs` project open, save, and crash-recovery panel displayed alongside
 * OpenSim `.oar` tools in `OfflineGridScreen`.
 */
@Composable
internal fun OfflineGridPfsProjectPanel(
    onScenePrimsUpdated: (List<LocalScenePrim>) -> Unit,
    modifier: Modifier = Modifier,
    onInspectProjectRecovery: suspend (File, DeviceTierDefaults) -> StudioProjectRecoveryStatus = { filesDir, tierDefaults ->
        LocalGridRuntime.inspectProjectRecovery(filesDir, tierDefaults)
    },
    onRecoverProject: suspend (File, DeviceTierDefaults) -> StudioProjectRecoveryResult = { filesDir, tierDefaults ->
        LocalGridRuntime.recoverProject(filesDir, tierDefaults)
    },
) {
    val cs = MaterialTheme.colorScheme
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val density = LocalLinkpointLook.current.densityTokens
    var pfsWorking by remember { mutableStateOf(false) }
    var pfsNotice by remember { mutableStateOf<String?>(null) }
    var pfsNoticeIsError by remember { mutableStateOf(false) }
    var recoveryStatus by remember {
        mutableStateOf(
            StudioProjectRecoveryStatus(
                hasProjectFile = false,
                hasBackupFile = false,
                hasUncommittedTempFile = false,
                journalEntryCount = 0,
            ),
        )
    }

    val tierDefaults = remember(ctx) { LocalGridRuntime.resolveDeviceTierDefaults(ctx) }
    LaunchedEffect(ctx.filesDir, tierDefaults.tier) {
        recoveryStatus = withContext(Dispatchers.IO) {
            runCatchingCancellable { onInspectProjectRecovery(ctx.filesDir, tierDefaults) }
                .getOrDefault(recoveryStatus)
        }
    }

    val openPfsLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        pfsWorking = true
        pfsNotice = null
        pfsNoticeIsError = false
        scope.launch {
            try {
                val result = withContext(Dispatchers.IO) {
                    try {
                        val fileName = resolveDocumentDisplayName(ctx, uri)
                        val imported = ctx.contentResolver.openInputStream(uri)?.use { input ->
                            LocalGridRuntime.importPfs(input, limits = tierDefaults.pfsReadLimits)
                        } ?: error(ctx.getString(R.string.shell_dest_oar_import_open_failed))
                        Result.success(fileName to imported)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Result.failure(e)
                    }
                }
                result.fold(
                    onSuccess = { (fileName, imported) ->
                        val updated = LocalGridRuntime.sceneObjects().ifEmpty { imported.project.prims }
                        onScenePrimsUpdated(updated)
                        val label = fileName ?: imported.project.manifest.projectName
                        pfsNotice = ctx.getString(
                            R.string.shell_dest_pfs_opened,
                            label,
                            imported.project.prims.size,
                            imported.project.assets.size,
                        )
                        pfsNoticeIsError = false
                    },
                    onFailure = { err ->
                        if (err is CancellationException) throw err
                        pfsNotice = ctx.getString(
                            R.string.shell_dest_pfs_failed,
                            err.toUserFacingError(
                                context = ctx,
                                fallbackResId = R.string.shell_dest_unknown_error,
                                logTag = "OfflineGridCards",
                            ),
                        )
                        pfsNoticeIsError = true
                    },
                )
            } finally {
                pfsWorking = false
            }
        }
    }

    val savePfsLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/zip"),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        pfsWorking = true
        pfsNotice = null
        pfsNoticeIsError = false
        scope.launch {
            try {
                val result = withContext(Dispatchers.IO) {
                    SafDocumentWriter.writeStream(
                        context = ctx,
                        uri = uri,
                        openErrorMessage = ctx.getString(R.string.shell_dest_oar_open_failed),
                    ) { output ->
                        LocalGridRuntime.exportPfs(output)
                    }
                }
                result.fold(
                    onSuccess = { exported ->
                        pfsNotice = ctx.getString(
                            R.string.shell_dest_pfs_saved,
                            exported.primCount,
                            AssetCacheManager.formatBytes(exported.bytesWritten),
                        )
                        pfsNoticeIsError = false
                    },
                    onFailure = { err ->
                        if (err is CancellationException) throw err
                        pfsNotice = ctx.getString(
                            R.string.shell_dest_pfs_failed,
                            err.toUserFacingError(
                                context = ctx,
                                fallbackResId = R.string.shell_dest_unknown_error,
                                logTag = "OfflineGridCards",
                            ),
                        )
                        pfsNoticeIsError = true
                    },
                )
            } finally {
                pfsWorking = false
            }
        }
    }

    ThemedToolPanel(
        title = stringResource(R.string.dest_offline_grid_pfs_title),
        subtitle = stringResource(R.string.dest_offline_grid_pfs_subtitle),
        accentColor = cs.primary,
        modifier = modifier.testTag("offline_grid_pfs_panel"),
    ) {
        Text(
            text = stringResource(R.string.dest_offline_grid_pfs_body),
            style = MaterialTheme.typography.bodySmall,
            color = cs.onSurfaceVariant,
        )
        if (recoveryStatus.hasRecoveryData) {
            Text(
                text = stringResource(R.string.offline_grid_pfs_recovery_available),
                style = MaterialTheme.typography.labelMedium,
                color = cs.secondary,
                modifier = Modifier.testTag("offline_grid_pfs_recovery_banner"),
            )
            ThemedButton(
                enabled = !pfsWorking,
                onClick = {
                    pfsWorking = true
                    pfsNotice = null
                    pfsNoticeIsError = false
                    scope.launch {
                        try {
                            val result = withContext(Dispatchers.IO) {
                                try {
                                    Result.success(onRecoverProject(ctx.filesDir, tierDefaults))
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (e: Exception) {
                                    Result.failure(e)
                                }
                            }
                            result.fold(
                                onSuccess = { recovered ->
                                    val prims = recovered.project?.prims.orEmpty()
                                    if (prims.isNotEmpty()) {
                                        onScenePrimsUpdated(prims)
                                    }
                                    recoveryStatus = withContext(Dispatchers.IO) {
                                        runCatchingCancellable { onInspectProjectRecovery(ctx.filesDir, tierDefaults) }
                                            .getOrDefault(recoveryStatus)
                                    }
                                    pfsNotice = ctx.getString(
                                        R.string.shell_dest_pfs_recovered,
                                        prims.size,
                                        recovered.replayedJournalEntries.size,
                                    )
                                    pfsNoticeIsError = false
                                },
                                onFailure = { err ->
                                    if (err is CancellationException) throw err
                                    pfsNotice = ctx.getString(
                                        R.string.shell_dest_pfs_failed,
                                        err.toUserFacingError(
                                            context = ctx,
                                            fallbackResId = R.string.shell_dest_unknown_error,
                                            logTag = "OfflineGridCards",
                                        ),
                                    )
                                    pfsNoticeIsError = true
                                },
                            )
                        } finally {
                            pfsWorking = false
                        }
                    }
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("offline_grid_pfs_recover_button"),
                variant = ThemedButtonVariant.TONAL,
            ) {
                Icon(LinkpointIcons.Action.ResetUndo, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(density.listSpacing))
                Text(stringResource(R.string.offline_grid_pfs_recover_btn))
            }
        }
        if (pfsWorking) {
            SkeletonDetail(
                contentDescription = stringResource(R.string.offline_grid_pfs_working),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("offline_grid_pfs_loading"),
            )
        }
        AdaptiveActionButtonGroup(
            modifier = Modifier.fillMaxWidth(),
            horizontalSpacing = density.listSpacing,
        ) { itemModifier ->
            ThemedButton(
                enabled = !pfsWorking,
                onClick = {
                    val _ = openPfsLauncher.safeLaunch(arrayOf("application/zip", "application/octet-stream", "*/*")) {
                        pfsNotice = ctx.getString(FeatureWorldToolsR.string.picker_file_unavailable)
                        pfsNoticeIsError = true
                    }
                },
                modifier = itemModifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("offline_grid_pfs_open_button"),
            ) {
                Icon(LinkpointIcons.Action.Upload, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(density.listSpacing))
                Text(stringResource(R.string.offline_grid_pfs_open_btn))
            }
            ThemedButton(
                enabled = !pfsWorking,
                onClick = {
                    val _ = savePfsLauncher.safeLaunch("linkpoint-studio-project.pfs") {
                        pfsNotice = ctx.getString(FeatureWorldToolsR.string.picker_file_unavailable)
                        pfsNoticeIsError = true
                    }
                },
                modifier = itemModifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("offline_grid_pfs_save_button"),
                variant = ThemedButtonVariant.OUTLINED,
            ) {
                Icon(LinkpointIcons.Inventory.Archive, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(density.listSpacing))
                Text(stringResource(R.string.offline_grid_pfs_save_btn))
            }
        }
        pfsNotice?.let { msg ->
            ThemedInlineStatusBanner(
                message = msg,
                tone = if (pfsNoticeIsError) StatusBadgeTone.ERROR else StatusBadgeTone.PRIMARY,
                icon = if (pfsNoticeIsError) LinkpointIcons.Status.Warning else null,
                textStyle = MaterialTheme.typography.labelSmall,
                liveRegionMode = if (pfsNoticeIsError) LiveRegionMode.Assertive else LiveRegionMode.Polite,
                modifier = Modifier.testTag("offline_grid_pfs_notice"),
            )
        }
    }
}

@Composable
internal fun OfflineGridOarPanel(
    oarPreview: OfflineGridOarPreview,
    statusLabel: String,
    oarWorking: Boolean,
    oarNotice: String?,
    onImportOarClick: () -> Unit,
    onExportOarClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val density = LocalLinkpointLook.current.densityTokens
    ThemedToolPanel(
        title = stringResource(R.string.dest_offline_grid_oar_title),
        subtitle = stringResource(R.string.dest_offline_grid_oar_subtitle),
        accentColor = cs.primary,
        modifier = modifier,
    ) {
        OfflineGridOarPreviewCard(preview = oarPreview)
        Text(
            text = stringResource(R.string.dest_offline_grid_oar_runtime_status, statusLabel),
            style = MaterialTheme.typography.bodyMedium,
        )
        Text(
            text = stringResource(R.string.dest_offline_grid_oar_body),
            style = MaterialTheme.typography.bodySmall,
            color = cs.onSurfaceVariant,
        )
        if (oarWorking) {
            SkeletonDetail(
                contentDescription = stringResource(R.string.offline_grid_oar_working),
                modifier = Modifier.fillMaxWidth().testTag("offline_grid_oar_loading"),
            )
        }
        AdaptiveActionButtonGroup(
            modifier = Modifier.fillMaxWidth(),
            horizontalSpacing = density.listSpacing,
        ) { itemModifier ->
            ThemedButton(
                enabled = !oarWorking,
                onClick = onImportOarClick,
                modifier = itemModifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("offline_grid_oar_import_button"),
            ) {
                Icon(LinkpointIcons.Action.Upload, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(density.listSpacing))
                Text(stringResource(R.string.offline_grid_oar_import_btn))
            }
            ThemedButton(
                enabled = !oarWorking,
                onClick = onExportOarClick,
                modifier = itemModifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("offline_grid_oar_export_button"),
                variant = ThemedButtonVariant.OUTLINED,
            ) {
                Icon(LinkpointIcons.Inventory.Archive, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(density.listSpacing))
                Text(stringResource(R.string.offline_grid_oar_export_btn))
            }
        }
        oarNotice?.let { msg ->
            ThemedInlineStatusBanner(
                message = msg,
                tone = StatusBadgeTone.PRIMARY,
                textStyle = MaterialTheme.typography.labelSmall,
                liveRegionMode = LiveRegionMode.Polite,
                modifier = Modifier.testTag("offline_grid_oar_notice"),
            )
        }
    }
}
