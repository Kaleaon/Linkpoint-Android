package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.model.Friend
import app.linkpoint.core.net.Messages
import app.linkpoint.core.tools.Contact
import app.linkpoint.core.tools.ContactSetState
import app.linkpoint.core.tools.ContactSets
import app.linkpoint.viewer.BackgroundNotificationChannel
import app.linkpoint.viewer.BackgroundNotificationManager
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.AccessibleControlsDefaults
import app.linkpoint.viewer.ui.components.AsyncActionFeedback
import app.linkpoint.viewer.ui.components.LinkpointInlineStatusBanner
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedContentColumn
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import app.linkpoint.viewer.ui.components.compactChromeAdaptiveVerticalScroll
import app.linkpoint.viewer.ui.qr.ResidentPassSheet
import app.linkpoint.viewer.ui.qr.ResidentPassSheetMode
import app.linkpoint.viewer.ui.qr.rememberQrScannerLauncher
import java.util.UUID
import app.linkpoint.feature.social.R as SocialR
import app.linkpoint.viewer.host.R as ViewerHostR
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

@Composable
internal fun FriendDetailSheetContent(
    host: ViewerHost,
    friend: Friend,
    isConnected: Boolean,
    contacts: List<Contact>,
    contactSetState: ContactSetState,
    mutedIds: Set<UUID>,
    onClose: () -> Unit,
    onOpenProfile: (UUID, String) -> Unit,
    onRequestRemoveFriend: (Friend) -> Unit,
    onOpenSetsManager: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val vipFriendIds by host.vipFriendIds.collectAsStateWithLifecycle()
    val isVip = friend.id in vipFriendIds
    val vipDndBypassEnabled = rememberVipDndBypassEnabled(
        host = host,
        enabled = isVip,
    )
    val saved = contacts.any { it.id == friend.id.toString() }
    val blocked = friend.id in mutedIds
    val resolvedSetInfo = ContactSets.resolve(contactSetState, friend.id, isBlocked = blocked)
    val residentFallback = stringResource(UiComponentsR.string.social_people_resident_fallback)
    val blockedLabel = stringResource(ViewerHostR.string.social_people_badge_blocked)
    val statusLabel = when (friend.online) {
        true -> stringResource(ViewerHostR.string.presence_status_online)
        false -> stringResource(ViewerHostR.string.presence_status_offline)
        null -> stringResource(SocialR.string.social_people_status_unknown)
    } + if (blocked) " · $blockedLabel" else ""
    val detailSubtitle = if (resolvedSetInfo.hasAlias && !friend.name.isNullOrBlank()) {
        "${friend.name} · $statusLabel"
    } else {
        statusLabel
    }
    var pendingFriendTp by remember(friend.id) { mutableStateOf<PendingTeleportPrompt?>(null) }
    var showSharePassSheet by remember(friend.id) { mutableStateOf(false) }
    var friendShareFeedback by remember(friend.id) { mutableStateOf<AsyncActionFeedback>(AsyncActionFeedback.Idle) }
    val disconnectedMsg = stringResource(UiComponentsR.string.shell_reconnecting_action_unavailable)
    LaunchedEffect(isConnected) {
        if (isConnected && (friendShareFeedback as? AsyncActionFeedback.Error)?.message == disconnectedMsg) {
            friendShareFeedback = AsyncActionFeedback.Idle
        }
    }
    val copiedLinkMsg = stringResource(UiComponentsR.string.qr_copied_notice)
    val sharePassLabel = stringResource(R.string.qr_action_share_pass)
    val launchFriendQrScanner = rememberQrScannerLauncher(
        onPayloadScanned = { payload ->
            onClose()
            val _ = host.handleScannedPairingPayload(payload)
        },
        onScanError = { message ->
            friendShareFeedback = AsyncActionFeedback.Error(message)
        },
    )
    val shareFeedbackEvent by host.inventoryShareFeedback.collectAsStateWithLifecycle()
    var lastShareFeedbackSeq by remember(friend.id) { mutableLongStateOf(shareFeedbackEvent?.seq ?: 0L) }
    LaunchedEffect(shareFeedbackEvent, friend.id) {
        val fb = shareFeedbackEvent
        if (fb != null && fb.recipientId == friend.id && fb.seq > lastShareFeedbackSeq) {
            lastShareFeedbackSeq = fb.seq
            friendShareFeedback = if (fb.isError) {
                AsyncActionFeedback.Error(fb.message)
            } else {
                AsyncActionFeedback.Success(fb.message)
            }
        }
    }

    HostTeleportPromptDispatcher(host, pendingFriendTp) { pendingFriendTp = null }
    if (showSharePassSheet && friend.id != Messages.NULL_UUID) {
        ResidentPassSheet(
            agentId = friend.id,
            displayName = resolvedSetInfo.displayName(friend.name),
            allowRequestLinden = friend.id == host.session.selfId,
            initialMode = ResidentPassSheetMode.RESIDENT_PASS,
            onCopyPayload = { payload, _ ->
                val copied = copyTextToClipboard(context, sharePassLabel, payload)
                if (copied) {
                    friendShareFeedback = AsyncActionFeedback.Success(copiedLinkMsg)
                }
            },
            onDismiss = { showSharePassSheet = false },
            onScanQrClick = {
                showSharePassSheet = false
                launchFriendQrScanner()
            },
        )
    }
    ThemedToolPanel(
        title = resolvedSetInfo.displayName(friend.name),
        subtitle = detailSubtitle,
        onClose = onClose,
        modifier = modifier
            .fillMaxWidth()
            .testTag("friend_detail_sheet"),
    ) {
        ThemedContentColumn(
            modifier = Modifier
                .fillMaxWidth()
                .compactChromeAdaptiveVerticalScroll(),
            verticalSpacing = 10.dp,
        ) {
            LinkpointInlineStatusBanner(
                feedback = friendShareFeedback,
                onDismiss = { friendShareFeedback = AsyncActionFeedback.Idle },
                testTag = "friend_share_feedback_banner",
            )
            val densityTokens = LocalLinkpointLook.current.densityTokens
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("friend_detail_section_social"),
                verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
            ) {
                ThemedSectionTitle(title = stringResource(R.string.social_people_detail_section_social))
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                    verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                ) {
                    val messageLabel = stringResource(UiComponentsR.string.social_people_message)
                    ThemedChip(
                        label = messageLabel,
                        icon = LinkpointIcons.Comms.ChatThread,
                        active = true,
                        enabled = friend.name != null,
                        accessibilityLabel = AccessibleControlsDefaults.formatEntityActionLabel(
                            messageLabel,
                            friend.name,
                            residentFallback,
                        ),
                        onClick = {
                            onClose()
                            host.imTarget.value = friend.id to (friend.name ?: "")
                        },
                        modifier = Modifier.testTagForPersonId("friend_im", friend.id),
                    )
                    val offerTpLabel = stringResource(UiComponentsR.string.social_people_offer_teleport)
                    ThemedChip(
                        label = offerTpLabel,
                        icon = LinkpointIcons.World.LocationPlace,
                        enabled = isConnected && friend.id != host.session.selfId,
                        accessibilityLabel = AccessibleControlsDefaults.formatEntityActionLabel(
                            offerTpLabel,
                            friend.name,
                            residentFallback,
                        ),
                        onClick = {
                            pendingFriendTp = PendingTeleportPrompt(
                                targetId = friend.id,
                                recipientName = friend.name.orEmpty(),
                                mode = TeleportMessageMode.OFFER,
                                isFriend = true,
                            )
                        },
                        modifier = Modifier.testTagForPersonId("friend_offer_tp", friend.id),
                    )
                    val requestTpLabel = stringResource(R.string.social_people_request_teleport)
                    ThemedChip(
                        label = requestTpLabel,
                        icon = LinkpointIcons.Comms.Send,
                        enabled = isConnected && friend.id != host.session.selfId,
                        accessibilityLabel = AccessibleControlsDefaults.formatEntityActionLabel(
                            requestTpLabel,
                            friend.name,
                            residentFallback,
                        ),
                        onClick = {
                            pendingFriendTp = PendingTeleportPrompt(
                                targetId = friend.id,
                                recipientName = friend.name.orEmpty(),
                                mode = TeleportMessageMode.REQUEST,
                                isFriend = true,
                            )
                        },
                        modifier = Modifier.testTagForPersonId("friend_request_tp", friend.id),
                    )
                    val locateOnMapLabel = stringResource(R.string.social_people_locate_on_map)
                    ThemedChip(
                        label = locateOnMapLabel,
                        icon = LinkpointIcons.World.TargetCrosshair,
                        enabled = canLocateFriendOnMap(friend, host.session.selfId),
                        accessibilityLabel = AccessibleControlsDefaults.formatEntityActionLabel(
                            locateOnMapLabel,
                            friend.name,
                            residentFallback,
                        ),
                        onClick = {
                            onClose()
                            host.locateFriendOnMap(friend.id)
                        },
                        modifier = Modifier.testTagForPersonId("friend_locate_map", friend.id),
                    )
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("friend_detail_section_utilities"),
                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            ) {
                ThemedSectionTitle(title = stringResource(R.string.social_people_detail_section_utilities))
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                    verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                ) {
                    val payLabel = stringResource(R.string.social_people_pay_linden)
                    ThemedChip(
                        label = payLabel,
                        icon = LinkpointIcons.World.PayLinden,
                        enabled = friend.id != host.session.selfId,
                        accessibilityLabel = AccessibleControlsDefaults.formatEntityActionLabel(
                            payLabel,
                            friend.name,
                            residentFallback,
                        ),
                        onClick = { host.openPaymentModal(PaymentTarget.Resident(friend.id, friend.name ?: "—")) },
                        modifier = Modifier.testTagForPersonId("friend_pay", friend.id),
                    )
                    val shareLabel = stringResource(R.string.inventory_share_action_short)
                    ThemedChip(
                        label = shareLabel,
                        icon = LinkpointIcons.Action.Share,
                        enabled = isConnected && friend.id != host.session.selfId && friend.id != Messages.NULL_UUID,
                        accessibilityLabel = AccessibleControlsDefaults.formatEntityActionLabel(
                            shareLabel,
                            friend.name,
                            residentFallback,
                        ),
                        onClick = { host.openInventorySharePicker(friend.id, friend.name ?: "—") },
                        modifier = Modifier.testTagForPersonId("friend_share", friend.id),
                    )
                    val profileLabel = stringResource(UiComponentsR.string.social_people_profile)
                    ThemedChip(
                        label = profileLabel,
                        icon = LinkpointIcons.Status.Info,
                        enabled = friend.name != null,
                        accessibilityLabel = AccessibleControlsDefaults.formatEntityActionLabel(
                            profileLabel,
                            friend.name,
                            residentFallback,
                        ),
                        onClick = { onOpenProfile(friend.id, friend.name ?: "") },
                        modifier = Modifier.testTagForPersonId("friend_profile", friend.id),
                    )
                    ThemedChip(
                        label = sharePassLabel,
                        icon = LinkpointIcons.Action.QrCode,
                        enabled = friend.id != Messages.NULL_UUID,
                        accessibilityLabel = AccessibleControlsDefaults.formatEntityActionLabel(
                            sharePassLabel,
                            friend.name,
                            residentFallback,
                        ),
                        onClick = { showSharePassSheet = true },
                        modifier = Modifier.testTagForPersonId("friend_share_pass", friend.id),
                    )
                    val scanPassLabel = stringResource(R.string.qr_action_scan_pass)
                    ThemedChip(
                        label = scanPassLabel,
                        icon = LinkpointIcons.Action.QrScan,
                        accessibilityLabel = scanPassLabel,
                        onClick = launchFriendQrScanner,
                        modifier = Modifier.testTagForPersonId("friend_scan_pass", friend.id),
                    )
                    val saveContactLabel = stringResource(
                        if (saved) UiComponentsR.string.social_people_saved_contact else UiComponentsR.string.social_people_save_contact,
                    )
                    ThemedChip(
                        label = saveContactLabel,
                        icon = LinkpointIcons.Avatar.AddFriend,
                        enabled = !saved && friend.name != null,
                        accessibilityLabel = AccessibleControlsDefaults.formatEntityActionLabel(
                            saveContactLabel,
                            friend.name,
                            residentFallback,
                        ),
                        onClick = {
                            val now = System.currentTimeMillis()
                            val name = friend.name ?: return@ThemedChip
                            host.saveContact(Contact(friend.id.toString(), name, savedAt = now, updatedAt = now))
                        },
                        modifier = Modifier.testTagForPersonId("friend_save_contact", friend.id),
                    )
                    val vipLabel = stringResource(
                        if (isVip) R.string.social_people_vip_friend_active else R.string.social_people_vip_friend,
                    )
                    ThemedChip(
                        label = vipLabel,
                        icon = LinkpointIcons.Action.Favorite,
                        checked = isVip,
                        enabled = friend.id != host.session.selfId,
                        accessibilityLabel = AccessibleControlsDefaults.formatEntityActionLabel(
                            vipLabel,
                            friend.name,
                            residentFallback,
                        ),
                        onClick = { host.toggleVipFriend(friend.id) },
                        modifier = Modifier.testTagForPersonId("friend_vip", friend.id),
                    )
                }
                if (isVip && vipDndBypassEnabled != null) {
                    VipDndOverrideStatusBanner(
                        canBypassDnd = vipDndBypassEnabled,
                        onOpenChannelSettings = {
                            launchChannelSettingsAsync(
                                scope = scope,
                                context = context,
                                ensureChannelOnIo = { host.backgroundNotifications.ensureChannelsRegistered() },
                                buildIntent = {
                                    val revision = (
                                        host.notificationChannelRevisions.value[BackgroundNotificationChannel.VIP_FRIEND_IM]
                                            ?: 1
                                        ).coerceAtLeast(1)
                                    BackgroundNotificationManager.buildChannelSettingsIntent(
                                        packageName = context.packageName,
                                        channel = BackgroundNotificationChannel.VIP_FRIEND_IM,
                                        revision = revision,
                                    )
                                },
                            )
                        },
                        testTagPrefix = "friend_vip_dnd",
                    )
                }
            }

            ThemedHorizontalDivider(
                modifier = Modifier.testTag("friend_detail_moderation_divider"),
            )

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("friend_detail_section_moderation"),
                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            ) {
                ThemedSectionTitle(title = stringResource(R.string.social_people_detail_section_moderation))
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                    verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                ) {
                    val blockLabel = stringResource(if (blocked) UiComponentsR.string.chat_action_unblock else UiComponentsR.string.chat_action_block)
                    ThemedChip(
                        label = blockLabel,
                        icon = LinkpointIcons.Action.BlockBan,
                        accent = if (blocked) cs.primary else cs.error,
                        checked = blocked,
                        enabled = isConnected,
                        accessibilityLabel = AccessibleControlsDefaults.formatEntityActionLabel(
                            blockLabel,
                            friend.name,
                            residentFallback,
                        ),
                        onClick = {
                            val label = friend.name.orEmpty()
                            val _ = runConnectedSessionAction(host.session) {
                                if (blocked) {
                                    host.session.unmuteEntity(friend.id, label)
                                } else {
                                    host.session.muteEntity(friend.id, label, isObject = false)
                                }
                            }
                        },
                        modifier = Modifier.testTagForPersonId("friend_block", friend.id),
                    )
                    val reportFriendLabel = stringResource(UiComponentsR.string.report_abuse_title)
                    ThemedChip(
                        label = reportFriendLabel,
                        icon = LinkpointIcons.Status.ReportAbuse,
                        accent = cs.error,
                        enabled = friend.id != host.session.selfId,
                        accessibilityLabel = AccessibleControlsDefaults.formatEntityActionLabel(
                            reportFriendLabel,
                            friend.name,
                            residentFallback,
                        ),
                        onClick = {
                            host.openAbuseReport(
                                ViewerHost.AbuseReportTarget(
                                    abuserId = friend.id,
                                    abuserName = friend.name,
                                ),
                            )
                        },
                        modifier = Modifier.testTagForPersonId("friend_report_abuse", friend.id),
                    )
                    val removeFriendLabel = stringResource(SocialR.string.social_people_remove_friend)
                    ThemedChip(
                        label = removeFriendLabel,
                        icon = LinkpointIcons.Avatar.RemoveBlock,
                        accent = cs.error,
                        enabled = isConnected,
                        accessibilityLabel = AccessibleControlsDefaults.formatEntityActionLabel(
                            removeFriendLabel,
                            friend.name,
                            residentFallback,
                        ),
                        onClick = { onRequestRemoveFriend(friend) },
                        modifier = Modifier.testTagForPersonId("friend_remove", friend.id),
                    )
                }
            }

            ThemedHorizontalDivider()
            FriendPermissionsSection(
                friend = friend,
                enabled = isConnected,
                onToggleRight = { updatedMask ->
                    val _ = runConnectedSessionAction(
                        session = host.session,
                        disconnectedMessage = disconnectedMsg,
                        onDisconnected = {
                            friendShareFeedback = AsyncActionFeedback.Error(it)
                        },
                    ) {
                        host.session.grantFriendRights(friend.id, updatedMask)
                    }
                },
                onlineSwitchTestTag = "friend_right_online_${friend.id}",
                mapSwitchTestTag = "friend_right_map_${friend.id}",
                modifySwitchTestTag = "friend_right_modify_${friend.id}",
            )

            FriendAliasAndSetsSection(
                friend = friend,
                resolved = resolvedSetInfo,
                allSets = contactSetState.sets,
                onSaveAlias = { alias -> host.setContactAlias(friend.id, alias) },
                onToggleSetMembership = { setId, isMember ->
                    host.setContactSetMembership(setId, friend.id, isMember)
                },
                onOpenSetsManager = onOpenSetsManager,
            )

            ResidentIdentityLinksAndNotesSection(
                host = host,
                residentId = friend.id,
                residentDisplayName = resolvedSetInfo.displayName(friend.name),
                onOpenAltProfile = { altId, altName -> host.openProfile(altId, altName) },
            )
        }
    }
}
