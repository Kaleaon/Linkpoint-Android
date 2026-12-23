package app.linkpoint.viewer.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.AttachMoney
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.Campaign
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.EditNote
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Flag
import androidx.compose.material.icons.filled.FlightTakeoff
import androidx.compose.material.icons.filled.GroupAdd
import androidx.compose.material.icons.filled.ManageAccounts
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.TravelExplore
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.model.AvatarPickDetail
import app.linkpoint.core.model.AvatarPickSummary
import app.linkpoint.core.model.AvatarProfile
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.Friend
import app.linkpoint.core.net.Messages
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.AsyncLoadState
import app.linkpoint.viewer.ui.components.LinkpointAsyncStateContainer
import app.linkpoint.viewer.ui.components.LinkpointLoadingLayout
import app.linkpoint.viewer.ui.components.LinkpointLoadingState
import app.linkpoint.viewer.ui.components.LocalSnackbarHostState
import app.linkpoint.viewer.ui.components.ResponsiveScreenContainer
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedDividerStyle
import app.linkpoint.viewer.ui.components.ThemedDropdownMenu
import app.linkpoint.viewer.ui.components.ThemedDropdownMenuItem
import app.linkpoint.viewer.ui.components.ThemedExpandableRow
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.viewer.ui.components.loadAsyncListOrError
import app.linkpoint.viewer.ui.components.loadAsyncOrError
import app.linkpoint.viewer.ui.qr.ResidentPassSheet
import app.linkpoint.viewer.ui.qr.ResidentPassSheetMode
import app.linkpoint.viewer.ui.qr.rememberQrScannerLauncher
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.util.Locale
import java.util.UUID

private val OWN_PROFILE_EDITOR_TABS = setOf(
    ProfileTab.ABOUT,
    ProfileTab.PICKS,
    ProfileTab.CLASSIFIEDS,
    ProfileTab.NOTES,
)

private val RESIDENT_SUPPLEMENTAL_TABS = setOf(
    ProfileTab.CLASSIFIEDS,
    ProfileTab.NOTES,
)

private data class ProfileExtrasSheetRequest(
    val initialTab: ProfileTab,
    val scopedTabs: Set<ProfileTab>,
    val startEditingBio: Boolean = false,
)

internal fun buildAgentProfileUri(agentId: UUID): String = "secondlife:///app/agent/$agentId/about"

internal fun formatResidentHandle(displayName: String): String {
    val trimmed = displayName.trim()
    if (trimmed.isEmpty()) return "—"
    val normalized = trimmed
        .lowercase(Locale.ROOT)
        .replace(Regex("\\s+"), ".")
        .replace(Regex("[^a-z0-9._-]"), "")
        .trim('.')
    return if (normalized.isEmpty()) "—" else "@$normalized"
}

internal fun buildProfileStatusLine(
    handle: String,
    onlineLabel: String,
    regionName: String?,
): String = buildList {
    if (handle.isNotBlank()) add(handle)
    if (onlineLabel.isNotBlank()) add(onlineLabel)
    regionName?.trim()?.takeIf { it.isNotEmpty() }?.let { add(it) }
}.joinToString(" · ")

/**
 * Standalone resident Profile screen mapped to canonical route `PROFILE`
 * (`ScreenSubViewRegistry.SCREEN_PROFILE`) with `2nd Life` and `Picks` sub-views.
 */
@Composable
fun ProfileScreen(
    host: ViewerHost,
    modifier: Modifier = Modifier,
    targetId: UUID? = null,
    targetName: String? = null,
) {
    ProfileScreen(
        host = host,
        modifier = modifier,
        targetId = targetId,
        targetName = targetName,
        selfIdOverride = host.session.selfId,
        loadProfile = { id -> host.session.requestProfile(id) },
        loadPicks = { id -> host.session.requestAvatarPicks(id) },
        loadPickDetail = { avatarId, pickId -> host.session.requestPickDetail(avatarId, pickId) },
        onTeleportToPick = { sim, x, y, z -> host.teleportToLocation(sim, x, y, z) },
        onOpenPartnerProfile = { id, name -> host.openProfile(id, name) },
    )
}

@Composable
internal fun ProfileScreen(
    host: ViewerHost,
    modifier: Modifier = Modifier,
    targetId: UUID? = null,
    targetName: String? = null,
    selfIdOverride: UUID? = host.session.selfId,
    loadProfile: suspend (UUID) -> AvatarProfile? = { id -> host.session.requestProfile(id) },
    loadPicks: suspend (UUID) -> List<AvatarPickSummary> = { id -> host.session.requestAvatarPicks(id) },
    loadPickDetail: suspend (UUID, UUID) -> AvatarPickDetail? = { avatarId, pickId ->
        host.session.requestPickDetail(avatarId, pickId)
    },
    onTeleportToPick: (String, Float, Float, Float) -> Unit = { sim, x, y, z ->
        host.teleportToLocation(sim, x, y, z)
    },
    onOpenPartnerProfile: (UUID, String) -> Unit = { id, name ->
        host.openProfile(id, name)
    },
    onCopyToClipboard: (Context, String, String) -> Boolean = { ctx, label, text ->
        copyTextToClipboard(ctx, label, text)
    },
    onOpenExternalUri: (Context, Uri) -> Boolean = { ctx, uri ->
        runCatching {
            ctx.startActivity(
                Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        }.isSuccess
    },
) {
    val cs = MaterialTheme.colorScheme
    val context = LocalContext.current
    val snackbarHostState = LocalSnackbarHostState.current
    val scope = rememberCoroutineScope()

    val subViews by host.subViews.activeSubViews.collectAsStateWithLifecycle()
    val activeSubView = subViews[ScreenSubViewRegistry.SCREEN_PROFILE] ?: "2nd_life"
    val connectionState by host.session.state.collectAsStateWithLifecycle()
    val activeRegion by host.session.region.collectAsStateWithLifecycle()
    val sessionGroups by host.session.groups.collectAsStateWithLifecycle()
    val knownNames by host.session.knownNames.collectAsStateWithLifecycle()
    val avatarNames by host.session.avatarNames.collectAsStateWithLifecycle()
    val avatarGroupsMap by host.session.avatarGroups.collectAsStateWithLifecycle()
    val friends by host.session.friends.collectAsStateWithLifecycle()
    val outgoingFriendRequests by host.session.outgoingFriendRequests.collectAsStateWithLifecycle()
    val mutedIds by host.session.mutedIds.collectAsStateWithLifecycle()
    val nearby by host.session.nearby.collectAsStateWithLifecycle()
    val shareFeedbackEvent by host.inventoryShareFeedback.collectAsStateWithLifecycle()

    val resolvedSelfId = selfIdOverride
    val activeTargetId = targetId ?: resolvedSelfId
    val isOwnProfile = activeTargetId != null && activeTargetId == resolvedSelfId
    val isConnected = connectionState == ConnectionState.CONNECTED
    val friendRecord = remember(friends, activeTargetId) {
        activeTargetId?.let { tid -> friends.firstOrNull { it.id == tid } }
    }
    val isFriendOfferSent = remember(outgoingFriendRequests, activeTargetId) {
        activeTargetId != null && activeTargetId in outgoingFriendRequests
    }
    val isBlocked = remember(mutedIds, activeTargetId) {
        activeTargetId != null && activeTargetId in mutedIds
    }
    val avatarNameEntry = activeTargetId?.let { avatarNames[it] }
    val residentFallback = stringResource(R.string.social_profile_resident_profile)
    val displayName = if (isOwnProfile || activeTargetId == null) {
        targetName?.takeIf { it.isNotBlank() } ?: host.activeAccountLabel()
    } else {
        avatarNameEntry?.displayName?.takeIf { it.isNotBlank() }
            ?: targetName?.takeIf { it.isNotBlank() }
            ?: knownNames[activeTargetId]?.takeIf { it.isNotBlank() }
            ?: host.session.knownName(activeTargetId)?.takeIf { it.isNotBlank() }
            ?: residentFallback
    }
    val handleSource = if (!isOwnProfile && !avatarNameEntry?.canonicalUsername.isNullOrBlank()) {
        avatarNameEntry.canonicalUsername
    } else {
        displayName
    }

    val loadingProfileLabel = stringResource(R.string.loading_profile)
    val profileLoadFailedMsg = stringResource(R.string.profile_load_failed)
    val picksLoadFailedMsg = stringResource(R.string.profile_picks_load_failed)
    val picksEmptyMsg = stringResource(R.string.profile_picks_empty)
    val shareProfileLabel = stringResource(R.string.social_profile_share_profile)
    val copyNameLabel = stringResource(R.string.social_profile_copy_name)
    val copiedUriMsg = stringResource(R.string.social_profile_copied_uri)
    val copiedNameMsg = stringResource(R.string.social_profile_copied_name)
    val copyFailedMsg = stringResource(R.string.social_profile_copy_failed)
    val pickDetailLoadingLabel = stringResource(R.string.social_profile_pick_loading_details)
    val untitledPickLabel = stringResource(R.string.social_profile_untitled_pick)

    var profileState by remember(activeTargetId) {
        mutableStateOf<AsyncLoadState<AvatarProfile>>(
            if (activeTargetId != null) {
                AsyncLoadState.Loading(loadingProfileLabel)
            } else {
                AsyncLoadState.Error(profileLoadFailedMsg)
            },
        )
    }
    var profileLoadAttempt by remember(activeTargetId) { mutableIntStateOf(0) }

    var picksState by remember(activeTargetId) {
        mutableStateOf<AsyncLoadState<List<AvatarPickSummary>>>(
            if (activeTargetId != null) {
                AsyncLoadState.Loading()
            } else {
                AsyncLoadState.Error(picksLoadFailedMsg)
            },
        )
    }
    var picksLoadAttempt by remember(activeTargetId) { mutableIntStateOf(0) }

    var selectedPickId by remember(activeTargetId) { mutableStateOf<UUID?>(null) }
    var selectedPickTitle by remember(activeTargetId) { mutableStateOf("") }
    var pickDetailState by remember(activeTargetId) {
        mutableStateOf<AsyncLoadState<AvatarPickDetail>>(AsyncLoadState.Idle)
    }
    var pickDetailAttempt by remember(activeTargetId) { mutableIntStateOf(0) }

    var overflowExpanded by remember(activeTargetId) { mutableStateOf(false) }
    var feedbackMessage by remember(activeTargetId) { mutableStateOf<String?>(null) }
    var activeExtrasSheet by remember(activeTargetId) { mutableStateOf<ProfileExtrasSheetRequest?>(null) }
    var pendingTeleportPrompt by remember(activeTargetId) { mutableStateOf<PendingTeleportPrompt?>(null) }
    var showGroupInviteDialog by remember(activeTargetId) { mutableStateOf(false) }
    var showFriendControlsDialog by remember(activeTargetId) { mutableStateOf(false) }
    var residentPassSheetMode by remember(activeTargetId) { mutableStateOf<ResidentPassSheetMode?>(null) }
    var lastShareFeedbackSeq by remember(activeTargetId) { mutableLongStateOf(shareFeedbackEvent?.seq ?: 0L) }

    fun emitFeedback(message: String) {
        feedbackMessage = message
        val _ = scope.launch {
            val _ = snackbarHostState?.showSnackbar(message)
        }
    }

    val launchProfileQrScanner = rememberQrScannerLauncher(
        onPayloadScanned = { payload ->
            val _ = host.handleScannedPairingPayload(payload)
        },
        onScanError = { message ->
            emitFeedback(message)
        },
    )

    LaunchedEffect(friendRecord) {
        if (friendRecord == null) {
            showFriendControlsDialog = false
        }
    }

    LaunchedEffect(shareFeedbackEvent, activeTargetId) {
        val fb = shareFeedbackEvent
        if (fb != null && fb.recipientId == activeTargetId && fb.seq > lastShareFeedbackSeq) {
            lastShareFeedbackSeq = fb.seq
            emitFeedback(fb.message)
        }
    }

    LaunchedEffect(activeTargetId, profileLoadAttempt) {
        if (activeTargetId == null) {
            profileState = AsyncLoadState.Error(profileLoadFailedMsg)
            return@LaunchedEffect
        }
        profileState = AsyncLoadState.Loading(loadingProfileLabel)
        profileState = loadAsyncOrError(
            errorMessage = profileLoadFailedMsg,
            fetch = { loadProfile(activeTargetId) },
        )
    }

    LaunchedEffect(activeTargetId, picksLoadAttempt) {
        if (activeTargetId == null) {
            picksState = AsyncLoadState.Error(picksLoadFailedMsg)
            return@LaunchedEffect
        }
        picksState = AsyncLoadState.Loading()
        picksState = loadAsyncListOrError(
            errorMessage = picksLoadFailedMsg,
            emptyMessage = picksEmptyMsg,
            fetch = { loadPicks(activeTargetId) },
        )
    }

    LaunchedEffect(activeTargetId, selectedPickId, pickDetailAttempt) {
        val pickId = selectedPickId
        if (activeTargetId == null || pickId == null) {
            pickDetailState = AsyncLoadState.Idle
            return@LaunchedEffect
        }
        val titleForError = selectedPickTitle.ifBlank { untitledPickLabel }
        val errorMsg = context.getString(R.string.social_profile_pick_detail_failed, titleForError)
        pickDetailState = AsyncLoadState.Loading(pickDetailLoadingLabel)
        pickDetailState = loadAsyncOrError(
            errorMessage = errorMsg,
            fetch = { loadPickDetail(activeTargetId, pickId) },
        )
    }

    val loadedProfile = (profileState as? AsyncLoadState.Loaded)?.data
    LaunchedEffect(loadedProfile?.partnerId) {
        val pid = loadedProfile?.partnerId?.takeUnless { it == Messages.NULL_UUID } ?: return@LaunchedEffect
        host.session.requestAgentName(pid)
    }

    val profileOnlineFlag = ((loadedProfile?.flags ?: 0L) and ProfileFlagBits.ONLINE) != 0L
    val isOnline = if (isOwnProfile) {
        isConnected || profileOnlineFlag
    } else {
        profileOnlineFlag || (friendRecord?.online == true)
    }
    val onlineLabel = stringResource(
        if (isOnline) R.string.presence_status_online else R.string.presence_status_offline,
    )
    val resolvedRegionName = if (isOwnProfile) {
        activeRegion?.name
    } else if (activeTargetId != null && nearby.any { it.id == activeTargetId }) {
        activeRegion?.name
    } else {
        null
    }
    val statusLine = buildProfileStatusLine(
        handle = formatResidentHandle(handleSource),
        onlineLabel = onlineLabel,
        regionName = resolvedRegionName,
    )
    val publicGroupNames = remember(isOwnProfile, sessionGroups, avatarGroupsMap, activeTargetId) {
        if (isOwnProfile) {
            sessionGroups.filter { it.listInProfile && it.name.isNotBlank() }.map { it.name }
        } else if (activeTargetId != null) {
            avatarGroupsMap[activeTargetId].orEmpty().map { it.groupName }.filter { it.isNotBlank() }
        } else {
            emptyList()
        }
    }

    val density = LocalLinkpointLook.current.densityTokens

    ResponsiveScreenContainer(
        modifier = modifier
            .fillMaxSize()
            .testTag("profile_screen"),
        maxWidth = 760.dp,
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .testTag("profile_scroll_container"),
            verticalArrangement = Arrangement.spacedBy(density.listSpacing),
            contentPadding = PaddingValues(
                start = density.screenPadding,
                end = density.screenPadding,
                top = density.rowVerticalPadding,
                bottom = density.screenPadding,
            ).withShellOverlayBottom(),
        ) {
            item(key = "profile_hero_header") {
                ProfileHeroHeader(
                    host = host,
                    displayName = displayName,
                    statusLine = statusLine,
                    portraitId = loadedProfile?.imageId,
                )
            }

            item(key = "profile_action_bar") {
                ProfileActionBar(
                    isOwnProfile = isOwnProfile,
                    canShareProfile = activeTargetId != null,
                    isConnected = isConnected,
                    isOnline = isOnline,
                    isBlocked = isBlocked,
                    friendRecord = friendRecord,
                    isFriendOfferSent = isFriendOfferSent,
                    canLocateFriend = friendRecord != null && canLocateFriendOnMap(friendRecord, resolvedSelfId),
                    canInventoryShare = activeTargetId != null && activeTargetId != Messages.NULL_UUID,
                    overflowExpanded = overflowExpanded,
                    onEditProfile = {
                        if (activeTargetId != null) {
                            activeExtrasSheet = ProfileExtrasSheetRequest(
                                initialTab = ProfileTab.ABOUT,
                                scopedTabs = OWN_PROFILE_EDITOR_TABS,
                                startEditingBio = true,
                            )
                        }
                    },
                    onSendIm = {
                        val id = activeTargetId ?: return@ProfileActionBar
                        host.imTarget.value = id to displayName.ifBlank { "—" }
                    },
                    onOfferTeleport = {
                        val id = activeTargetId ?: return@ProfileActionBar
                        pendingTeleportPrompt = PendingTeleportPrompt(
                            targetId = id,
                            recipientName = displayName,
                            mode = TeleportMessageMode.OFFER,
                            isFriend = friendRecord != null,
                        )
                    },
                    onToggleOverflow = { overflowExpanded = !overflowExpanded },
                    onDismissOverflow = { overflowExpanded = false },
                    onAddFriend = {
                        overflowExpanded = false
                        val id = activeTargetId ?: return@ProfileActionBar
                        val res = runCatching { host.session.sendFriendRequest(id) }
                        if (res.isSuccess) {
                            emitFeedback(context.getString(R.string.social_profile_status_sent_friend_request, displayName))
                        } else {
                            val err = res.exceptionOrNull()
                            if (err is CancellationException) throw err
                            emitFeedback(err?.message ?: context.getString(R.string.social_profile_error_send_friend_request))
                        }
                    },
                    onOpenFriendControls = {
                        overflowExpanded = false
                        showFriendControlsDialog = true
                    },
                    onFindOnMap = {
                        overflowExpanded = false
                        val friend = friendRecord ?: return@ProfileActionBar
                        host.locateFriendOnMap(friend.id)
                    },
                    onPayResident = {
                        overflowExpanded = false
                        val id = activeTargetId ?: return@ProfileActionBar
                        host.openPaymentModal(PaymentTarget.Resident(id, displayName.ifBlank { "—" }))
                    },
                    onRequestTeleport = {
                        overflowExpanded = false
                        val id = activeTargetId ?: return@ProfileActionBar
                        pendingTeleportPrompt = PendingTeleportPrompt(
                            targetId = id,
                            recipientName = displayName,
                            mode = TeleportMessageMode.REQUEST,
                            isFriend = friendRecord != null,
                        )
                    },
                    onInventoryShare = {
                        overflowExpanded = false
                        val id = activeTargetId ?: return@ProfileActionBar
                        host.openInventorySharePicker(id, displayName)
                    },
                    onInviteToGroup = {
                        overflowExpanded = false
                        showGroupInviteDialog = true
                    },
                    onToggleMute = {
                        overflowExpanded = false
                        val id = activeTargetId ?: return@ProfileActionBar
                        val res = runCatching {
                            if (isBlocked) {
                                host.session.unmuteEntity(id, displayName)
                            } else {
                                host.session.muteEntity(id, displayName, isObject = false)
                            }
                        }
                        if (res.isSuccess) {
                            emitFeedback(
                                context.getString(
                                    if (isBlocked) {
                                        R.string.social_profile_status_unblocked_resident
                                    } else {
                                        R.string.social_profile_status_blocked_resident
                                    },
                                    displayName,
                                ),
                            )
                        } else {
                            val err = res.exceptionOrNull()
                            if (err is CancellationException) throw err
                            emitFeedback(err?.message ?: context.getString(R.string.social_profile_error_update_block_status))
                        }
                    },
                    onOpenClassifieds = {
                        overflowExpanded = false
                        if (activeTargetId != null) {
                            activeExtrasSheet = ProfileExtrasSheetRequest(
                                initialTab = ProfileTab.CLASSIFIEDS,
                                scopedTabs = if (isOwnProfile) OWN_PROFILE_EDITOR_TABS else RESIDENT_SUPPLEMENTAL_TABS,
                            )
                        }
                    },
                    onOpenNotes = {
                        overflowExpanded = false
                        if (activeTargetId != null) {
                            activeExtrasSheet = ProfileExtrasSheetRequest(
                                initialTab = ProfileTab.NOTES,
                                scopedTabs = if (isOwnProfile) OWN_PROFILE_EDITOR_TABS else RESIDENT_SUPPLEMENTAL_TABS,
                            )
                        }
                    },
                    onShareProfile = {
                        overflowExpanded = false
                        if (activeTargetId != null) {
                            residentPassSheetMode = ResidentPassSheetMode.RESIDENT_PASS
                        }
                    },
                    onReceiveLinden = {
                        overflowExpanded = false
                        if (activeTargetId != null && isOwnProfile) {
                            residentPassSheetMode = ResidentPassSheetMode.REQUEST_LINDEN
                        }
                    },
                    onCopyName = {
                        overflowExpanded = false
                        val copied = onCopyToClipboard(context, copyNameLabel, displayName)
                        emitFeedback(if (copied) copiedNameMsg else copyFailedMsg)
                    },
                    onReportResident = {
                        overflowExpanded = false
                        val id = activeTargetId ?: return@ProfileActionBar
                        host.openAbuseReport(
                            ViewerHost.AbuseReportTarget(
                                abuserId = id,
                                abuserName = displayName,
                            ),
                        )
                    },
                )
            }

            feedbackMessage?.let { msg ->
                item(key = "profile_feedback") {
                    ThemedSurface(
                        role = ThemedSurfaceRole.TILE,
                        containerColor = cs.secondaryContainer,
                        contentColor = cs.onSecondaryContainer,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = msg,
                            style = MaterialTheme.typography.labelMedium,
                            color = cs.onSecondaryContainer,
                            modifier = Modifier
                                .padding(horizontal = 12.dp, vertical = 8.dp)
                                .testTag("profile_feedback_banner")
                                .linkpointPoliteStatus(),
                        )
                    }
                }
            }

            if (activeSubView == "picks") {
                when (val currentPicksState = picksState) {
                    is AsyncLoadState.Loaded -> {
                        items(currentPicksState.data, key = { it.pickId }) { pick ->
                            val isSelected = selectedPickId == pick.pickId
                            ProfilePickRowCard(
                                host = host,
                                pick = pick,
                                isSelected = isSelected,
                                pickDetailState = if (isSelected) pickDetailState else AsyncLoadState.Idle,
                                onToggleSelect = {
                                    if (selectedPickId == pick.pickId) {
                                        selectedPickId = null
                                        pickDetailState = AsyncLoadState.Idle
                                    } else {
                                        selectedPickId = pick.pickId
                                        selectedPickTitle = pick.name
                                        pickDetailAttempt++
                                    }
                                },
                                onRetryDetail = { pickDetailAttempt++ },
                                onTeleportToPick = onTeleportToPick,
                            )
                        }
                    }

                    else -> {
                        item(key = "profile_picks_state") {
                            LinkpointAsyncStateContainer(
                                state = currentPicksState,
                                modifier = Modifier.fillMaxWidth(),
                                loadingLayout = LinkpointLoadingLayout.Block,
                                emptyMessage = picksEmptyMsg,
                                errorMessage = picksLoadFailedMsg,
                                onRetry = { picksLoadAttempt++ },
                                testTagPrefix = "profile_picks",
                            ) { _ -> }
                        }
                    }
                }
            } else {
                when (val currentProfileState = profileState) {
                    is AsyncLoadState.Loaded -> {
                        val p = currentProfileState.data
                        item(key = "profile_card_2nd_life") {
                            ProfileSecondLifeCard(
                                profile = p,
                                onOpenExternalUri = { uri -> onOpenExternalUri(context, uri) },
                            )
                        }
                        item(key = "profile_card_groups") {
                            ProfileGroupsCard(groupNames = publicGroupNames)
                        }
                        item(key = "profile_card_rezzed") {
                            val validPartnerId = p.partnerId?.takeUnless { it == Messages.NULL_UUID }
                            val partnerName = validPartnerId?.let { pid ->
                                knownNames[pid] ?: host.session.knownName(pid) ?: pid.toString()
                            }
                            ProfileRezzedCard(
                                profile = p,
                                partnerId = validPartnerId,
                                partnerName = partnerName,
                                onOpenPartnerProfile = onOpenPartnerProfile,
                            )
                        }
                    }

                    else -> {
                        item(key = "profile_2nd_life_state") {
                            LinkpointAsyncStateContainer(
                                state = currentProfileState,
                                modifier = Modifier.fillMaxWidth(),
                                loadingLabel = loadingProfileLabel,
                                loadingLayout = LinkpointLoadingLayout.Block,
                                errorMessage = profileLoadFailedMsg,
                                onRetry = { profileLoadAttempt++ },
                                testTagPrefix = "profile_2nd_life",
                            ) { _ -> }
                        }
                    }
                }
            }
        }
    }

    if (activeTargetId != null) {
        ProfileScreenOverlays(
            host = host,
            targetId = activeTargetId,
            displayName = displayName,
            isOwnProfile = isOwnProfile,
            isConnected = isConnected,
            friendRecord = friendRecord,
            activeExtrasSheet = activeExtrasSheet,
            pendingTeleportPrompt = pendingTeleportPrompt,
            showGroupInviteDialog = showGroupInviteDialog,
            showFriendControlsDialog = showFriendControlsDialog,
            onDismissExtrasSheet = {
                activeExtrasSheet = null
                if (isOwnProfile) {
                    profileLoadAttempt++
                    picksLoadAttempt++
                }
            },
            onDismissTeleportPrompt = { pendingTeleportPrompt = null },
            onDismissGroupInvite = { showGroupInviteDialog = false },
            onDismissFriendControls = { showFriendControlsDialog = false },
            onFeedback = ::emitFeedback,
        )

        residentPassSheetMode?.let { initialMode ->
            ResidentPassSheet(
                agentId = activeTargetId,
                displayName = displayName,
                allowRequestLinden = isOwnProfile,
                initialMode = initialMode,
                onCopyPayload = { payload, isPaymentRequest ->
                    val copyValue = if (isPaymentRequest) payload else buildAgentProfileUri(activeTargetId)
                    val copied = onCopyToClipboard(context, shareProfileLabel, copyValue)
                    emitFeedback(if (copied) copiedUriMsg else copyFailedMsg)
                },
                onDismiss = { residentPassSheetMode = null },
                onScanQrClick = {
                    residentPassSheetMode = null
                    launchProfileQrScanner()
                },
            )
        }
    }
}

@Composable
private fun ProfileHeroHeader(
    host: ViewerHost,
    displayName: String,
    statusLine: String,
    portraitId: UUID?,
) {
    val cs = MaterialTheme.colorScheme
    val bannerColors = resolveProfileHeroBannerColors(cs)
    val bannerShape = MaterialTheme.shapes.medium
    val portraitShape = MaterialTheme.shapes.medium

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("profile_hero_header"),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(158.dp)
                .clip(bannerShape)
                .background(
                    brush = Brush.linearGradient(
                        colors = bannerColors.gradientStops,
                    ),
                )
                .border(BorderStroke(1.dp, cs.outlineVariant), bannerShape)
                .testTag("profile_hero_banner"),
        )

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 14.dp, end = 12.dp, top = 86.dp),
            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.cardPadding),
            verticalAlignment = Alignment.Bottom,
        ) {
            Box(
                modifier = Modifier
                    .size(76.dp)
                    .border(BorderStroke(3.dp, cs.surface), portraitShape)
                    .clip(portraitShape),
            ) {
                ProfileTexturePreview(
                    host = host,
                    textureId = portraitId,
                    contentDescription = stringResource(R.string.social_profile_extras_picture_cd, displayName),
                    isAvatarPortrait = true,
                    previewSize = 76.dp,
                    modifier = Modifier
                        .size(76.dp)
                        .testTag("profile_hero_portrait"),
                )
            }

            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(bottom = 10.dp),
                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing / 2),
            ) {
                Text(
                    text = displayName,
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = bannerColors.displayNameColor,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.testTag("profile_display_name"),
                )
                Text(
                    text = statusLine,
                    style = MaterialTheme.typography.bodySmall,
                    color = bannerColors.statusLineColor,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.testTag("profile_status_line"),
                )
            }
        }
    }
}

internal data class ProfileHeroBannerColors(
    val gradientStops: List<Color>,
    val displayNameColor: Color,
    val statusLineColor: Color,
)

internal fun resolveProfileHeroBannerColors(colorScheme: ColorScheme): ProfileHeroBannerColors {
    val base = colorScheme.primaryContainer.copy(alpha = 1f)
    val foreground = colorScheme.onPrimaryContainer.copy(alpha = 1f)
    val midStop = resolveContrastSafeBannerStop(
        base = base,
        target = colorScheme.secondaryContainer.copy(alpha = 1f),
        desiredBlend = 0.55f,
        fallbackShift = 0.10f,
        foreground = foreground,
    )
    val endStop = resolveContrastSafeBannerStop(
        base = base,
        target = colorScheme.surfaceContainerHighest.copy(alpha = 1f),
        desiredBlend = 0.75f,
        fallbackShift = 0.20f,
        foreground = foreground,
    )
    return ProfileHeroBannerColors(
        gradientStops = listOf(base, midStop, endStop),
        displayNameColor = foreground,
        statusLineColor = foreground,
    )
}

private fun resolveContrastSafeBannerStop(
    base: Color,
    target: Color,
    desiredBlend: Float,
    fallbackShift: Float,
    foreground: Color,
): Color {
    val fgLum = ColorContrast.relativeLuminance(foreground)
    val baseLum = ColorContrast.relativeLuminance(base)
    val fgIsLighter = fgLum >= baseLum
    val stopMinRatio = ColorContrast.WCAG_AA_TEXT + 0.10
    val candidate = ColorContrast.blend(base, target, desiredBlend)
    val candidateLum = ColorContrast.relativeLuminance(candidate)
    val sharesPolarity = (fgLum >= candidateLum) == fgIsLighter
    if (sharesPolarity && ColorContrast.contrastRatio(foreground, candidate) >= stopMinRatio) {
        return candidate
    }

    // Binary search for the largest blend toward target that preserves both polarity and WCAG AA contrast.
    var lo = 0f
    var hi = desiredBlend
    repeat(16) {
        val mid = (lo + hi) * 0.5f
        val probe = ColorContrast.blend(base, target, mid)
        val probeLum = ColorContrast.relativeLuminance(probe)
        val probeSharesPolarity = (fgLum >= probeLum) == fgIsLighter
        if (probeSharesPolarity && ColorContrast.contrastRatio(foreground, probe) >= stopMinRatio) {
            lo = mid
        } else {
            hi = mid
        }
    }
    if (lo >= 0.08f) {
        return ColorContrast.blend(base, target, lo)
    }

    // Target has opposite polarity or too little headroom; shift subtly in the contrast-increasing direction.
    val shift = fallbackShift.coerceIn(0f, 1f)
    return if (fgIsLighter) {
        Color(
            red = base.red * (1f - shift),
            green = base.green * (1f - shift),
            blue = base.blue * (1f - shift),
            alpha = 1f,
        )
    } else {
        Color(
            red = base.red + (1f - base.red) * shift,
            green = base.green + (1f - base.green) * shift,
            blue = base.blue + (1f - base.blue) * shift,
            alpha = 1f,
        )
    }
}

@Composable
private fun ProfileActionBar(
    isOwnProfile: Boolean,
    canShareProfile: Boolean,
    isConnected: Boolean,
    isOnline: Boolean,
    isBlocked: Boolean,
    friendRecord: Friend?,
    isFriendOfferSent: Boolean,
    canLocateFriend: Boolean,
    canInventoryShare: Boolean,
    overflowExpanded: Boolean,
    onEditProfile: () -> Unit,
    onSendIm: () -> Unit,
    onOfferTeleport: () -> Unit,
    onToggleOverflow: () -> Unit,
    onDismissOverflow: () -> Unit,
    onAddFriend: () -> Unit,
    onOpenFriendControls: () -> Unit,
    onFindOnMap: () -> Unit,
    onPayResident: () -> Unit,
    onRequestTeleport: () -> Unit,
    onInventoryShare: () -> Unit,
    onInviteToGroup: () -> Unit,
    onToggleMute: () -> Unit,
    onOpenClassifieds: () -> Unit,
    onOpenNotes: () -> Unit,
    onShareProfile: () -> Unit,
    onReceiveLinden: () -> Unit,
    onCopyName: () -> Unit,
    onReportResident: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("profile_action_bar"),
        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (isOwnProfile) {
            ThemedButton(
                onClick = onEditProfile,
                modifier = Modifier
                    .weight(1f)
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("profile_open_editor_btn"),
                variant = ThemedButtonVariant.OUTLINED,
            ) {
                Icon(Icons.Filled.Edit, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.profile_open_editor), maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        } else {
            ThemedButton(
                onClick = onSendIm,
                enabled = canShareProfile,
                modifier = Modifier
                    .weight(1f)
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("profile_im_btn"),
            ) {
                Icon(Icons.AutoMirrored.Filled.Chat, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.social_profile_action_im), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }

            ThemedButton(
                onClick = onOfferTeleport,
                enabled = isConnected && isOnline && canShareProfile,
                modifier = Modifier
                    .weight(1f)
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("profile_offer_tp_btn"),
                variant = ThemedButtonVariant.OUTLINED,
            ) {
                Icon(Icons.Filled.FlightTakeoff, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.social_profile_extras_offer_tp), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }

        Box {
            ThemedIconButton(
                onClick = onToggleOverflow,
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag("profile_overflow_btn"),
            ) {
                Icon(
                    imageVector = Icons.Filled.MoreVert,
                    contentDescription = stringResource(R.string.social_profile_more_actions_cd),
                )
            }

            ThemedDropdownMenu(
                expanded = overflowExpanded,
                onDismissRequest = onDismissOverflow,
            ) {
                if (!isOwnProfile) {
                    if (friendRecord == null) {
                        ThemedDropdownMenuItem(
                            text = {
                                Text(
                                    stringResource(
                                        if (isFriendOfferSent) {
                                            R.string.commerce_grid_search_badge_offered
                                        } else {
                                            R.string.social_profile_extras_add_friend
                                        },
                                    ),
                                )
                            },
                            leadingIcon = {
                                Icon(Icons.Filled.PersonAdd, contentDescription = null, modifier = Modifier.size(18.dp))
                            },
                            enabled = isConnected && canShareProfile && !isFriendOfferSent,
                            onClick = onAddFriend,
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("profile_menu_add_friend"),
                        )
                    } else {
                        ThemedDropdownMenuItem(
                            text = { Text(stringResource(R.string.social_profile_friend_controls)) },
                            leadingIcon = {
                                Icon(Icons.Filled.ManageAccounts, contentDescription = null, modifier = Modifier.size(18.dp))
                            },
                            onClick = onOpenFriendControls,
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("profile_menu_friend_controls"),
                        )
                        ThemedDropdownMenuItem(
                            text = { Text(stringResource(R.string.social_profile_find_on_map)) },
                            leadingIcon = {
                                Icon(Icons.Filled.MyLocation, contentDescription = null, modifier = Modifier.size(18.dp))
                            },
                            enabled = isConnected && canLocateFriend,
                            onClick = onFindOnMap,
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("profile_menu_find_on_map"),
                        )
                    }
                    ThemedDropdownMenuItem(
                        text = { Text(stringResource(R.string.social_people_pay_l)) },
                        leadingIcon = {
                            Icon(Icons.Filled.AttachMoney, contentDescription = null, modifier = Modifier.size(18.dp))
                        },
                        enabled = canShareProfile,
                        onClick = onPayResident,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("profile_menu_pay"),
                    )
                    ThemedDropdownMenuItem(
                        text = { Text(stringResource(R.string.social_profile_request_tp)) },
                        leadingIcon = {
                            Icon(Icons.AutoMirrored.Filled.Send, contentDescription = null, modifier = Modifier.size(18.dp))
                        },
                        enabled = isConnected && canShareProfile,
                        onClick = onRequestTeleport,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("profile_menu_request_tp"),
                    )
                    if (canInventoryShare) {
                        ThemedDropdownMenuItem(
                            text = { Text(stringResource(R.string.inventory_share_action_short)) },
                            leadingIcon = {
                                Icon(Icons.Filled.Share, contentDescription = null, modifier = Modifier.size(18.dp))
                            },
                            enabled = isConnected,
                            onClick = onInventoryShare,
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("profile_menu_inventory_share"),
                        )
                        ThemedDropdownMenuItem(
                            text = { Text(stringResource(R.string.social_profile_invite_to_group)) },
                            leadingIcon = {
                                Icon(Icons.Filled.GroupAdd, contentDescription = null, modifier = Modifier.size(18.dp))
                            },
                            enabled = isConnected,
                            onClick = onInviteToGroup,
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("profile_menu_invite_group"),
                        )
                    }
                    ThemedDropdownMenuItem(
                        text = {
                            Text(
                                stringResource(
                                    if (isBlocked) R.string.chat_action_unblock else R.string.shell_more_block,
                                ),
                            )
                        },
                        leadingIcon = {
                            Icon(Icons.Filled.Block, contentDescription = null, modifier = Modifier.size(18.dp))
                        },
                        enabled = isConnected && canShareProfile,
                        onClick = onToggleMute,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("profile_menu_mute"),
                    )
                }
                ThemedDropdownMenuItem(
                    text = { Text(stringResource(R.string.social_profile_tab_classifieds)) },
                    leadingIcon = {
                        Icon(Icons.Filled.Campaign, contentDescription = null, modifier = Modifier.size(18.dp))
                    },
                    enabled = canShareProfile,
                    onClick = onOpenClassifieds,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("profile_menu_classifieds"),
                )
                ThemedDropdownMenuItem(
                    text = { Text(stringResource(R.string.social_profile_tab_notes)) },
                    leadingIcon = {
                        Icon(Icons.Filled.EditNote, contentDescription = null, modifier = Modifier.size(18.dp))
                    },
                    enabled = canShareProfile,
                    onClick = onOpenNotes,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("profile_menu_notes"),
                )
                ThemedDropdownMenuItem(
                    text = { Text(stringResource(R.string.social_profile_share_profile)) },
                    leadingIcon = {
                        Icon(Icons.Filled.Share, contentDescription = null, modifier = Modifier.size(18.dp))
                    },
                    enabled = canShareProfile,
                    onClick = onShareProfile,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("profile_menu_share"),
                )
                if (isOwnProfile) {
                    ThemedDropdownMenuItem(
                        text = { Text(stringResource(R.string.qr_pass_mode_request_linden)) },
                        leadingIcon = {
                            Icon(LinkpointIcons.World.Currency, contentDescription = null, modifier = Modifier.size(18.dp))
                        },
                        enabled = canShareProfile,
                        onClick = onReceiveLinden,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("profile_menu_receive_linden"),
                    )
                }
                ThemedDropdownMenuItem(
                    text = { Text(stringResource(R.string.social_profile_copy_name)) },
                    leadingIcon = {
                        Icon(Icons.Filled.ContentCopy, contentDescription = null, modifier = Modifier.size(18.dp))
                    },
                    onClick = onCopyName,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("profile_menu_copy_name"),
                )
                if (!isOwnProfile) {
                    ThemedDropdownMenuItem(
                        text = { Text(stringResource(R.string.report_abuse_title)) },
                        leadingIcon = {
                            Icon(Icons.Filled.Flag, contentDescription = null, modifier = Modifier.size(18.dp))
                        },
                        enabled = canShareProfile,
                        onClick = onReportResident,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("profile_menu_report"),
                    )
                }
            }
        }
    }
}

@Composable
private fun ProfileScreenOverlays(
    host: ViewerHost,
    targetId: UUID,
    displayName: String,
    isOwnProfile: Boolean,
    isConnected: Boolean,
    friendRecord: Friend?,
    activeExtrasSheet: ProfileExtrasSheetRequest?,
    pendingTeleportPrompt: PendingTeleportPrompt?,
    showGroupInviteDialog: Boolean,
    showFriendControlsDialog: Boolean,
    onDismissExtrasSheet: () -> Unit,
    onDismissTeleportPrompt: () -> Unit,
    onDismissGroupInvite: () -> Unit,
    onDismissFriendControls: () -> Unit,
    onFeedback: (String) -> Unit,
) {
    val context = LocalContext.current

    activeExtrasSheet?.let { sheet ->
        ProfileExtrasDialog(
            host = host,
            id = targetId,
            name = displayName,
            initialTab = sheet.initialTab,
            scopedTabs = sheet.scopedTabs,
            startEditingBio = sheet.startEditingBio,
            showSocialQuickActions = false,
            onDismiss = onDismissExtrasSheet,
        )
    }

    pendingTeleportPrompt?.let { prompt ->
        HostTeleportMessageDialog(
            host = host,
            prompt = prompt,
            onConfirm = { msg ->
                onDismissTeleportPrompt()
                val res = runCatching {
                    when (prompt.mode) {
                        TeleportMessageMode.OFFER -> host.session.offerTeleport(prompt.targetId, msg)
                        TeleportMessageMode.REQUEST -> host.session.requestTeleport(prompt.targetId, msg)
                    }
                }
                if (res.isSuccess) {
                    val successRes = when (prompt.mode) {
                        TeleportMessageMode.OFFER -> R.string.social_profile_status_sent_tp_offer
                        TeleportMessageMode.REQUEST -> R.string.social_profile_request_tp_sent
                    }
                    onFeedback(context.getString(successRes, displayName))
                } else {
                    val err = res.exceptionOrNull()
                    if (err is CancellationException) throw err
                    val fallbackRes = when (prompt.mode) {
                        TeleportMessageMode.OFFER -> R.string.social_profile_error_send_tp_offer
                        TeleportMessageMode.REQUEST -> R.string.social_profile_request_tp_failed
                    }
                    onFeedback(err?.message ?: context.getString(fallbackRes))
                }
            },
            onDismiss = onDismissTeleportPrompt,
        )
    }

    if (showGroupInviteDialog && !isOwnProfile) {
        InviteResidentToGroupDialog(
            host = host,
            inviteeId = targetId,
            inviteeName = displayName,
            onInvited = { message ->
                onDismissGroupInvite()
                onFeedback(message)
            },
            onError = { message ->
                onDismissGroupInvite()
                onFeedback(message)
            },
            onDismiss = onDismissGroupInvite,
        )
    }

    if (showFriendControlsDialog && !isOwnProfile && friendRecord != null) {
        ProfileFriendControlsDialog(
            host = host,
            friend = friendRecord,
            residentName = displayName,
            isConnected = isConnected,
            onStatus = { message, _ -> onFeedback(message) },
            onFriendRemoved = { message ->
                onDismissFriendControls()
                onFeedback(message)
            },
            onDismiss = onDismissFriendControls,
        )
    }
}

@Composable
private fun ProfileSecondLifeCard(
    profile: AvatarProfile,
    onOpenExternalUri: (Uri) -> Boolean,
) {
    val cs = MaterialTheme.colorScheme
    val noBioLabel = stringResource(R.string.social_profile_no_biography)
    val rawUrl = profile.profileUrl.trim()
    val safeWebUri = remember(rawUrl) { parseSafeHttpUri(rawUrl) }

    ThemedCard(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("profile_card_2nd_life"),
        contentPadding = PaddingValues(
            horizontal = LocalLinkpointLook.current.densityTokens.cardPadding,
            vertical = LocalLinkpointLook.current.densityTokens.controlVerticalPadding,
        ),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing / 2),
        ) {
            ThemedSectionTitle(stringResource(R.string.social_profile_card_second_life))
            Text(
                text = profile.about.takeIf { it.isNotBlank() } ?: noBioLabel,
                style = MaterialTheme.typography.bodyMedium,
                color = cs.onSurface,
                modifier = Modifier.testTag("profile_bio_text"),
            )
            if (rawUrl.isNotEmpty()) {
                if (safeWebUri != null) {
                    ThemedButton(
                        onClick = { val _ = onOpenExternalUri(safeWebUri) },
                        contentPadding = PaddingValues(horizontal = 4.dp, vertical = 2.dp),
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("profile_web_link"),
                        variant = ThemedButtonVariant.TEXT,
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.OpenInNew,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(rawUrl, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                } else {
                    Text(
                        text = stringResource(R.string.social_profile_extras_web, rawUrl),
                        style = MaterialTheme.typography.labelSmall,
                        color = cs.onSurfaceVariant,
                        modifier = Modifier.testTag("profile_web_unsafe_text"),
                    )
                }
            }
        }
    }
}

@Composable
private fun ProfileGroupsCard(
    groupNames: List<String>,
) {
    val cs = MaterialTheme.colorScheme

    ThemedCard(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("profile_card_groups"),
        contentPadding = PaddingValues(
            horizontal = LocalLinkpointLook.current.densityTokens.cardPadding,
            vertical = LocalLinkpointLook.current.densityTokens.controlVerticalPadding,
        ),
    ) {
        val density = LocalLinkpointLook.current.densityTokens
        val stackEmptyHeader = LocalDensity.current.fontScale >= 1.5f
        if (groupNames.isEmpty()) {
            if (stackEmptyHeader) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(density.listSpacing),
                ) {
                    ThemedSectionTitle(
                        title = stringResource(R.string.social_profile_card_groups),
                    )
                    Text(
                        text = stringResource(R.string.social_profile_groups_empty),
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onSurfaceVariant,
                    )
                }
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ThemedSectionTitle(
                        title = stringResource(R.string.social_profile_card_groups),
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        text = stringResource(R.string.social_profile_groups_empty),
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        } else {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(density.listSpacing),
            ) {
                ThemedSectionTitle(stringResource(R.string.social_profile_card_groups))
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
                    verticalArrangement = Arrangement.spacedBy(density.listSpacing),
                ) {
                    groupNames.forEach { groupName ->
                        ThemedSurface(
                            role = ThemedSurfaceRole.BADGE,
                            containerColor = cs.surfaceContainerHigh,
                        ) {
                            Text(
                                text = groupName,
                                style = MaterialTheme.typography.labelMedium,
                                color = cs.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ProfileRezzedCard(
    profile: AvatarProfile,
    partnerId: UUID?,
    partnerName: String?,
    onOpenPartnerProfile: (UUID, String) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val published = (profile.flags and ProfileFlagBits.ALLOW_PUBLISH) != 0L

    ThemedCard(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("profile_card_rezzed"),
        contentPadding = PaddingValues(
            horizontal = LocalLinkpointLook.current.densityTokens.cardPadding,
            vertical = LocalLinkpointLook.current.densityTokens.controlVerticalPadding,
        ),
    ) {
        val density = LocalLinkpointLook.current.densityTokens
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(density.listSpacing / 2),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ThemedSectionTitle(
                    title = stringResource(R.string.social_profile_card_rezzed),
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = stringResource(
                        R.string.social_profile_born_on,
                        profile.bornOn.takeIf { it.isNotBlank() } ?: "—",
                    ),
                    style = MaterialTheme.typography.labelMedium,
                    color = cs.primary,
                )
            }
            if (partnerId != null) {
                val resolvedPartner = partnerName?.takeIf { it.isNotBlank() } ?: partnerId.toString()
                ThemedButton(
                    onClick = { onOpenPartnerProfile(partnerId, resolvedPartner) },
                    contentPadding = PaddingValues(horizontal = 4.dp, vertical = 0.dp),
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("profile_partner_btn"),
                    variant = ThemedButtonVariant.TEXT,
                ) {
                    Text(
                        text = stringResource(R.string.social_profile_extras_partner, resolvedPartner),
                        style = MaterialTheme.typography.labelMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Text(
                text = stringResource(
                    if (published) {
                        R.string.social_profile_listed_in_search
                    } else {
                        R.string.social_profile_hidden_from_search
                    },
                ),
                style = MaterialTheme.typography.labelSmall,
                color = cs.onSurfaceVariant,
                modifier = Modifier.testTag("profile_search_status"),
            )
        }
    }
}

@Composable
private fun ProfilePickRowCard(
    host: ViewerHost,
    pick: AvatarPickSummary,
    isSelected: Boolean,
    pickDetailState: AsyncLoadState<AvatarPickDetail>,
    onToggleSelect: () -> Unit,
    onRetryDetail: () -> Unit,
    onTeleportToPick: (String, Float, Float, Float) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val density = LocalLinkpointLook.current.densityTokens
    val untitledLabel = stringResource(R.string.social_profile_untitled_pick)
    val displayTitle = pick.name.ifBlank { untitledLabel }

    ThemedCard(
        modifier = Modifier.fillMaxWidth(),
        contentPadding = PaddingValues(0.dp), // guardrail-allow-zero-padding: ThemedExpandableRow owns its internal row padding
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            ThemedExpandableRow(
                expanded = isSelected,
                onClick = onToggleSelect,
                role = Role.Button,
                contentDescription = displayTitle,
                contentPadding = PaddingValues(horizontal = density.cardPadding, vertical = density.rowVerticalPadding),
                horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .semantics {
                        selected = isSelected
                    }
                    .testTag("profile_pick_item_${pick.pickId}"),
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = displayTitle,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium,
                        color = cs.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (!isSelected) {
                        Text(
                            text = stringResource(R.string.social_profile_pick_tap_to_inspect),
                            style = MaterialTheme.typography.labelSmall,
                            color = cs.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                Icon(
                    imageVector = if (isSelected) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                    contentDescription = null,
                    tint = cs.onSurfaceVariant,
                    modifier = Modifier.size(20.dp),
                )
            }

            if (isSelected) {
                ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = density.cardPadding, vertical = density.rowVerticalPadding),
                    verticalArrangement = Arrangement.spacedBy(density.listSpacing),
                ) {
                    when (pickDetailState) {
                        is AsyncLoadState.Loading -> {
                            LinkpointLoadingState(
                                layout = LinkpointLoadingLayout.Inline,
                                label = pickDetailState.label
                                    ?: stringResource(R.string.social_profile_pick_loading_details),
                                modifier = Modifier.testTag("profile_pick_detail_loading"),
                            )
                        }

                        is AsyncLoadState.Error -> {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("profile_pick_detail_error"),
                                verticalArrangement = Arrangement.spacedBy(density.listSpacing),
                            ) {
                                Text(
                                    text = pickDetailState.message
                                        ?: stringResource(R.string.social_profile_pick_detail_failed, displayTitle),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = cs.error,
                                )
                                ThemedButton(
                                    onClick = onRetryDetail,
                                    modifier = Modifier
                                        .defaultMinSize(minHeight = 48.dp)
                                        .testTag("profile_pick_detail_retry"),
                                    variant = ThemedButtonVariant.OUTLINED,
                                ) {
                                    Text(stringResource(R.string.action_retry))
                                }
                            }
                        }

                        is AsyncLoadState.Loaded -> {
                            val detail = pickDetailState.data
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("profile_pick_detail_content"),
                                horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
                                verticalAlignment = Alignment.Top,
                            ) {
                                if (detail.snapshotId != Messages.NULL_UUID) {
                                    ProfileTexturePreview(
                                        host = host,
                                        textureId = detail.snapshotId,
                                        contentDescription = stringResource(
                                            R.string.social_profile_extras_item_snapshot_cd,
                                            detail.name.ifBlank { stringResource(R.string.social_profile_extras_pick_default) },
                                        ),
                                        previewSize = 64.dp,
                                        modifier = Modifier
                                            .size(64.dp)
                                            .testTag("profile_pick_snapshot"),
                                    )
                                }
                                Column(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(density.listSpacing / 2),
                                ) {
                                    Text(
                                        text = detail.description.ifBlank {
                                            stringResource(R.string.social_profile_no_description)
                                        },
                                        style = MaterialTheme.typography.bodySmall,
                                        color = cs.onSurface,
                                    )
                                    if (detail.simName.isNotBlank()) {
                                        Text(
                                            text = formatGlobalLocation(
                                                detail.simName,
                                                detail.posGlobalX,
                                                detail.posGlobalY,
                                                detail.posGlobalZ,
                                            ),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = cs.onSurfaceVariant,
                                            modifier = Modifier.testTag("profile_pick_location"),
                                        )
                                    }
                                }
                            }

                            if (detail.simName.isNotBlank()) {
                                val (lx, ly, lz) = globalToLocalCoords(
                                    detail.posGlobalX,
                                    detail.posGlobalY,
                                    detail.posGlobalZ,
                                )
                                ThemedButton(
                                    onClick = { onTeleportToPick(detail.simName, lx, ly, lz) },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .defaultMinSize(minHeight = 48.dp)
                                        .testTag("profile_pick_teleport_btn"),
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.TravelExplore,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp),
                                    )
                                    Spacer(Modifier.width(6.dp))
                                    Text(stringResource(R.string.social_profile_extras_teleport_to_pick))
                                }
                            }
                        }

                        else -> Unit
                    }
                }
            }
        }
    }
}
