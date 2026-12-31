package app.linkpoint.viewer.ui

import app.linkpoint.feature.social.R as SocialR
import app.linkpoint.viewer.uicomponents.R as UiComponentsR
import app.linkpoint.viewer.host.R as ViewerHostR
import app.linkpoint.viewer.uistate.R as UiStateR
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.material3.ButtonDefaults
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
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
import app.linkpoint.viewer.PrivacyShieldPolicy
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.calendar.EventReminderStore
import app.linkpoint.viewer.calendar.RezDayReminderSupport
import app.linkpoint.viewer.chat.ChatTranslationController
import app.linkpoint.viewer.theme.HeadStyle
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.ui.components.AdaptiveCardActionBar
import app.linkpoint.viewer.ui.components.AdaptiveCardActionStrategy
import app.linkpoint.viewer.ui.components.AdaptiveCardButtonAction
import app.linkpoint.viewer.ui.components.AsyncLoadState
import app.linkpoint.viewer.ui.components.LinkpointAsyncStateContainer
import app.linkpoint.viewer.ui.components.LinkpointLoadingLayout
import app.linkpoint.viewer.ui.components.LinkpointLoadingPlaceholder
import app.linkpoint.viewer.ui.components.LocalSnackbarHostState
import app.linkpoint.viewer.ui.components.ResponsiveScreenContainer
import app.linkpoint.viewer.ui.components.SkeletonDetail
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedDividerStyle
import app.linkpoint.viewer.ui.components.ThemedDropdownMenu
import app.linkpoint.viewer.ui.components.ThemedDropdownMenuItem
import app.linkpoint.viewer.ui.components.ThemedExpandableRow
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedStatusBadge
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.loadAsyncListOrError
import app.linkpoint.viewer.ui.components.loadAsyncOrError
import app.linkpoint.viewer.ui.components.rememberThemedControlStateTokens
import app.linkpoint.viewer.ui.components.themedBorder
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

internal data class ProfileDisplayIdentity(
    val displayName: String,
    val handle: String,
)

internal fun resolveProfileDisplayIdentity(
    rawDisplayName: String,
    rawHandleSource: String,
    isOwnProfile: Boolean,
    hideNames: Boolean,
    anonymousLabel: String = PrivacyShieldPolicy.DEFAULT_REDACTED_RESIDENT_NAME,
): ProfileDisplayIdentity {
    if (!isOwnProfile && hideNames) {
        return ProfileDisplayIdentity(
            displayName = anonymousLabel,
            handle = "",
        )
    }
    return ProfileDisplayIdentity(
        displayName = rawDisplayName,
        handle = formatResidentHandle(rawHandleSource),
    )
}

internal fun resolveProfileRegionName(
    activeRegionName: String?,
    isOwnProfile: Boolean,
    isTargetNearby: Boolean,
    hideLocation: Boolean,
    hiddenLocationLabel: String = PrivacyShieldPolicy.DEFAULT_HIDDEN_LOCATION,
): String? {
    val cleanRegion = activeRegionName?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    return when {
        isOwnProfile -> PrivacyShieldPolicy.redactRegionOrParcelLabel(
            rawLabel = cleanRegion,
            hideLocation = hideLocation,
            hiddenFallback = hiddenLocationLabel,
        )

        isTargetNearby -> if (hideLocation) null else cleanRegion

        else -> null
    }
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
    val recentPeople by host.session.recentPeople.collectAsStateWithLifecycle()
    val activeGridScope by host.activeGridCacheKey.collectAsStateWithLifecycle()
    val scheduledReminders by remember(context, activeGridScope) {
        EventReminderStore.observe(context, gridScope = activeGridScope)
    }.collectAsStateWithLifecycle()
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
    val privacyPolicy = LocalDisplayPrivacyPolicy.current
    val anonymousResidentLabel = stringResource(UiComponentsR.string.system_dialog_anonymous_resident)
    val hiddenLocationLabel = stringResource(UiComponentsR.string.shell_root_location_hidden)
    val avatarNameEntry = activeTargetId?.let { avatarNames[it] }
    val residentFallback = stringResource(R.string.social_profile_resident_profile)
    val rawDisplayName = if (isOwnProfile || activeTargetId == null) {
        targetName?.takeIf { it.isNotBlank() } ?: host.activeAccountLabel()
    } else {
        avatarNameEntry?.displayName?.takeIf { it.isNotBlank() }
            ?: targetName?.takeIf { it.isNotBlank() }
            ?: knownNames[activeTargetId]?.takeIf { it.isNotBlank() }
            ?: host.session.knownName(activeTargetId)?.takeIf { it.isNotBlank() }
            ?: residentFallback
    }
    val rawHandleSource = if (!isOwnProfile && !avatarNameEntry?.canonicalUsername.isNullOrBlank()) {
        avatarNameEntry.canonicalUsername
    } else {
        rawDisplayName
    }
    val resolvedIdentity = resolveProfileDisplayIdentity(
        rawDisplayName = rawDisplayName,
        rawHandleSource = rawHandleSource,
        isOwnProfile = isOwnProfile || activeTargetId == null,
        hideNames = privacyPolicy.hideNames,
        anonymousLabel = anonymousResidentLabel,
    )
    val displayName = resolvedIdentity.displayName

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
    var feedbackIsError by remember(activeTargetId) { mutableStateOf(false) }
    var activeExtrasSheet by remember(activeTargetId) { mutableStateOf<ProfileExtrasSheetRequest?>(null) }
    var pendingTeleportPrompt by remember(activeTargetId) { mutableStateOf<PendingTeleportPrompt?>(null) }
    var showGroupInviteDialog by remember(activeTargetId) { mutableStateOf(false) }
    var showFriendControlsDialog by remember(activeTargetId) { mutableStateOf(false) }
    var residentPassSheetMode by remember(activeTargetId) { mutableStateOf<ResidentPassSheetMode?>(null) }
    var lastShareFeedbackSeq by remember(activeTargetId) { mutableLongStateOf(shareFeedbackEvent?.seq ?: 0L) }

    fun emitFeedback(message: String, isError: Boolean = false) {
        feedbackMessage = message
        feedbackIsError = isError
        val _ = scope.launch {
            val _ = snackbarHostState?.showSnackbar(message)
        }
    }

    val launchProfileQrScanner = rememberQrScannerLauncher(
        onPayloadScanned = { payload ->
            val _ = host.handleScannedPairingPayload(payload)
        },
        onScanError = { message ->
            emitFeedback(message, isError = true)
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
        if (isOnline) ViewerHostR.string.presence_status_online else ViewerHostR.string.presence_status_offline,
    )
    val resolvedRegionName = resolveProfileRegionName(
        activeRegionName = activeRegion?.name,
        isOwnProfile = isOwnProfile,
        isTargetNearby = activeTargetId != null && nearby.any { it.id == activeTargetId },
        hideLocation = privacyPolicy.hideLocation,
        hiddenLocationLabel = hiddenLocationLabel,
    )
    val statusLine = buildProfileStatusLine(
        handle = resolvedIdentity.handle,
        onlineLabel = onlineLabel,
        regionName = resolvedRegionName,
    )
    val profileGroups = remember(isOwnProfile, sessionGroups, avatarGroupsMap, activeTargetId) {
        buildProfileGroupItems(
            isOwnProfile = isOwnProfile,
            sessionGroups = sessionGroups,
            residentGroups = if (activeTargetId != null) avatarGroupsMap[activeTargetId].orEmpty() else emptyList(),
        )
    }
    val sharedGroupCount = remember(profileGroups) { profileGroups.count { it.isShared } }
    val recentEncounter = remember(isOwnProfile, recentPeople, activeTargetId) {
        if (!isOwnProfile && activeTargetId != null) {
            recentPeople.firstOrNull { it.id == activeTargetId }
        } else {
            null
        }
    }
    val isRezDayReminderScheduled = remember(scheduledReminders, activeTargetId, activeGridScope) {
        activeTargetId != null && hasScheduledRezDayReminder(scheduledReminders, activeTargetId, activeGridScope)
    }

    val look = LocalLinkpointLook.current
    val density = look.densityTokens
    val headerExtraBottomSpace = (density.listSpacing - look.cardStackSpacing).coerceAtLeast(0.dp)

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
            verticalArrangement = Arrangement.spacedBy(look.cardStackSpacing),
            contentPadding = PaddingValues(
                start = density.screenPadding,
                end = density.screenPadding,
                top = density.rowVerticalPadding,
                bottom = density.screenPadding,
            ).withShellOverlayBottom(),
        ) {
            item(key = "profile_hero_header") {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = headerExtraBottomSpace),
                ) {
                    ProfileHeroHeader(
                        host = host,
                        displayName = displayName,
                        statusLine = statusLine,
                        portraitId = loadedProfile?.imageId,
                    )
                }
            }

            if (!isOwnProfile && (recentEncounter != null || sharedGroupCount > 0)) {
                item(key = "profile_social_context") {
                    val nowMs = remember(recentEncounter?.lastSeenAtMs) { System.currentTimeMillis() }
                    FlowRow(
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("profile_social_context_row"),
                        horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
                        verticalArrangement = Arrangement.spacedBy(density.microSpacing),
                    ) {
                        if (sharedGroupCount > 0) {
                            val sharedLabel = pluralStringResource(
                                R.plurals.social_profile_shared_groups_count,
                                sharedGroupCount,
                                sharedGroupCount,
                            )
                            ThemedStatusBadge(
                                label = sharedLabel,
                                icon = LinkpointIcons.Avatar.NearbyGroup,
                                tone = StatusBadgeTone.POSITIVE,
                                stateDescriptionText = sharedLabel,
                                modifier = Modifier.testTag("profile_shared_groups_badge"),
                            )
                        }
                        recentEncounter?.let { encounter ->
                            val encounterLabel = formatProfileEncounterChipText(
                                person = encounter,
                                nowMs = nowMs,
                            )
                            ThemedStatusBadge(
                                label = encounterLabel,
                                icon = LinkpointIcons.Avatar.People,
                                tone = StatusBadgeTone.NEUTRAL,
                                stateDescriptionText = encounterLabel,
                                modifier = Modifier.testTag("profile_encounter_badge"),
                            )
                        }
                    }
                }
            }

            item(key = "profile_action_bar") {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = headerExtraBottomSpace),
                ) {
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
                            // Reconnect handovers still allow a locally queued IM through the chat composer.
                            if (host.session.state.value != ConnectionState.CONNECTED && !host.canQueueOutboundChat()) {
                                emitFeedback(context.getString(R.string.profile_im_disconnected_feedback), isError = true)
                                return@ProfileActionBar
                            }
                            val resolvedName = displayName.ifBlank { "—" }
                            host.imTarget.value = id to resolvedName
                            if (!isOnline) {
                                emitFeedback(
                                    context.getString(
                                        R.string.profile_im_offline_feedback,
                                        resolvedName,
                                    ),
                                )
                            }
                        },
                        onOfferTeleport = {
                            val id = activeTargetId ?: return@ProfileActionBar
                            if (!isConnected) {
                                emitFeedback(context.getString(R.string.profile_offer_tp_disconnected_feedback), isError = true)
                                return@ProfileActionBar
                            }
                            if (!isOnline) {
                                emitFeedback(
                                    context.getString(
                                        R.string.profile_offer_tp_offline_feedback,
                                        displayName.ifBlank { "—" },
                                    ),
                                    isError = true,
                                )
                                return@ProfileActionBar
                            }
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
                                emitFeedback(context.getString(UiComponentsR.string.social_profile_status_sent_friend_request, displayName))
                            } else {
                                val err = res.exceptionOrNull()
                                if (err is CancellationException) throw err
                                emitFeedback(
                                    err?.toUserFacingError(context, fallbackResId = UiComponentsR.string.social_profile_error_send_friend_request)
                                        ?: context.getString(UiComponentsR.string.social_profile_error_send_friend_request),
                                    isError = true,
                                )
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
                                emitFeedback(
                                    err?.toUserFacingError(context, fallbackResId = R.string.social_profile_error_update_block_status)
                                        ?: context.getString(R.string.social_profile_error_update_block_status),
                                    isError = true,
                                )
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
                            emitFeedback(if (copied) copiedNameMsg else copyFailedMsg, isError = !copied)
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
            }

            feedbackMessage?.let { msg ->
                item(key = "profile_feedback") {
                    ThemedInlineStatusBanner(
                        message = msg,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = headerExtraBottomSpace)
                            .testTag("profile_feedback_banner"),
                        tone = if (feedbackIsError) StatusBadgeTone.ERROR else StatusBadgeTone.NEUTRAL,
                        textStyle = MaterialTheme.typography.labelMedium,
                        liveRegionMode = if (feedbackIsError) LiveRegionMode.Assertive else LiveRegionMode.Polite,
                    )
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
                                loadingLabel = stringResource(R.string.social_profile_extras_loading_picks),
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
                                residentKey = activeTargetId?.toString() ?: "self",
                                translationController = host.chatTranslationController,
                                onOpenExternalUri = { uri -> onOpenExternalUri(context, uri) },
                            )
                        }
                        item(key = "profile_card_groups") {
                            ProfileGroupsCard(groups = profileGroups)
                        }
                        item(key = "profile_card_rezzed") {
                            val validPartnerId = p.partnerId?.takeUnless { it == Messages.NULL_UUID }
                            val partnerName = validPartnerId?.let { pid ->
                                val rawPartnerName = knownNames[pid] ?: host.session.knownName(pid) ?: pid.toString()
                                if (privacyPolicy.hideNames && pid != resolvedSelfId) {
                                    anonymousResidentLabel
                                } else {
                                    rawPartnerName
                                }
                            }
                            val parsedRezDay = remember(p.bornOn) { RezDayReminderSupport.parseBornOn(p.bornOn) }
                            ProfileRezzedCard(
                                profile = p,
                                partnerId = validPartnerId,
                                partnerName = partnerName,
                                onOpenPartnerProfile = onOpenPartnerProfile,
                                parsedRezDay = parsedRezDay,
                                isRezDayReminderScheduled = isRezDayReminderScheduled,
                                onToggleRezDayReminder = if (activeTargetId != null && parsedRezDay != null) {
                                    {
                                        val msg = toggleRezDayReminder(
                                            context = context,
                                            residentId = activeTargetId,
                                            residentName = displayName,
                                            rezDay = parsedRezDay,
                                            gridScope = activeGridScope,
                                            currentlyScheduled = isRezDayReminderScheduled,
                                        )
                                        emitFeedback(msg)
                                    }
                                } else {
                                    null
                                },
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
                                loadingPlaceholder = LinkpointLoadingPlaceholder.Detail,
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
                    emitFeedback(if (copied) copiedUriMsg else copyFailedMsg, isError = !copied)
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
    val look = LocalLinkpointLook.current
    val useFlatWireframeChrome = look.usesFlatWireframeOverflowChrome()
    val bannerColors = resolveProfileHeroBannerColors(cs, useFlatWireframeChrome = useFlatWireframeChrome)
    val bannerShape = look.cardShape
    val portraitShape = look.cardShape
    val bannerHeight = 158.dp
    val portraitOverlap = 36.dp

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("profile_hero_header"),
    ) {
        val bannerBackgroundModifier = if (useFlatWireframeChrome) {
            Modifier.background(bannerColors.flatFillColor)
        } else {
            Modifier.background(
                brush = Brush.linearGradient(
                    colors = bannerColors.gradientStops,
                ),
            )
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(bannerHeight)
                .clip(bannerShape)
                .then(bannerBackgroundModifier)
                .themedBorder(border = look.borderStroke(color = cs.outlineVariant), shape = bannerShape)
                .testTag("profile_hero_banner"),
        )

        val fontScale = currentEffectiveFontScale()
        val portraitBorderWidth = look.emphasisBorderWidth(preferredWidth = 3.dp)
        val portraitBox: @Composable () -> Unit = {
            Box(
                modifier = Modifier
                    .size(76.dp)
                    .themedBorder(border = look.borderStroke(color = cs.surface, width = portraitBorderWidth), shape = portraitShape)
                    .clip(portraitShape),
            ) {
                ProfileTexturePreview(
                    host = host,
                    textureId = portraitId,
                    contentDescription = stringResource(SocialR.string.social_profile_extras_picture_cd, displayName),
                    isAvatarPortrait = true,
                    previewSize = 76.dp,
                    modifier = Modifier
                        .size(76.dp)
                        .testTag("profile_hero_portrait"),
                )
            }
        }
        val identityColumn: @Composable (Modifier) -> Unit = { colModifier ->
            Column(
                modifier = colModifier,
                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing / 2),
            ) {
                val pack = LocalLinkpointLayout.current
                val displayNameStyle = if (LocalLinkpointLook.current.look.head == HeadStyle.EDITORIAL) {
                    LayoutPacks.editorialMastheadTitleStyle(pack, MaterialTheme.typography)
                } else {
                    MaterialTheme.typography.titleLarge
                }
                Text(
                    text = displayName,
                    style = displayNameStyle,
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

        BoxWithConstraints(
            modifier = Modifier
                .fillMaxWidth()
                // guardrail-allow-literal-padding: avatar hero banner overlap offset
                .padding(
                    start = LocalLinkpointDensity.current.menuItemHorizontalPadding,
                    end = LocalLinkpointDensity.current.screenPadding,
                    top = bannerHeight - portraitOverlap,
                ),
        ) {
            val stackPortraitAbove =
                maxWidth < SHELL_ULTRA_COMPACT_WIDTH_BREAKPOINT &&
                    fontScale >= COMPACT_FONT_SCALE_BREAKPOINT
            if (stackPortraitAbove) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                ) {
                    portraitBox()
                    identityColumn(
                        Modifier
                            .fillMaxWidth()
                            .padding(bottom = LocalLinkpointDensity.current.rowVerticalPadding),
                    )
                }
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.cardPadding),
                    verticalAlignment = Alignment.Top,
                ) {
                    portraitBox()
                    identityColumn(
                        Modifier
                            .weight(1f)
                            // guardrail-allow-literal-padding: align resident name and status below the 158dp hero banner
                            .padding(
                                top = portraitOverlap + LocalLinkpointDensity.current.rowVerticalPadding,
                                bottom = LocalLinkpointDensity.current.rowVerticalPadding,
                            ),
                    )
                }
            }
        }
    }
}

internal data class ProfileHeroBannerColors(
    val gradientStops: List<Color>,
    val displayNameColor: Color,
    val statusLineColor: Color,
    val flatFillColor: Color = gradientStops.first(),
)

internal fun resolveProfileHeroBannerColors(
    colorScheme: ColorScheme,
    useFlatWireframeChrome: Boolean = false,
): ProfileHeroBannerColors = if (useFlatWireframeChrome) {
    val flatSurface = colorScheme.surfaceContainerLow.copy(alpha = 1f)
    ProfileHeroBannerColors(
        gradientStops = listOf(flatSurface, flatSurface),
        displayNameColor = colorScheme.onSurface.copy(alpha = 1f),
        statusLineColor = colorScheme.onSurfaceVariant.copy(alpha = 1f),
        flatFillColor = flatSurface,
    )
} else {
    ProfileHeroBannerColors(
        gradientStops = listOf(
            colorScheme.primaryContainer.copy(alpha = 1f),
            colorScheme.secondaryContainer.copy(alpha = 1f),
            colorScheme.surfaceContainerLow.copy(alpha = 1f),
        ),
        displayNameColor = colorScheme.onSurface.copy(alpha = 1f),
        statusLineColor = colorScheme.onSurfaceVariant.copy(alpha = 1f),
        flatFillColor = colorScheme.surfaceContainerLow.copy(alpha = 1f),
    )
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
    val look = LocalLinkpointLook.current
    val densityTokens = look.densityTokens
    val stateTokens = rememberThemedControlStateTokens()
    val offerTpUnavailable = !isConnected || !isOnline
    val offerTpUnavailableState = stringResource(R.string.profile_offer_tp_unavailable_state)
    val mutedOfferTpColors = ButtonDefaults.outlinedButtonColors(
        containerColor = stateTokens.buttonOutlinedDisabledContainerColor,
        contentColor = stateTokens.buttonOutlinedDisabledContentColor,
        disabledContainerColor = stateTokens.buttonOutlinedDisabledContainerColor,
        disabledContentColor = stateTokens.buttonOutlinedDisabledContentColor,
    )
    val mutedOfferTpBorder = look.borderStroke(color = stateTokens.buttonOutlinedDisabledBorderColor)
    val primaryActions = if (isOwnProfile) {
        listOf(
            AdaptiveCardButtonAction(
                label = stringResource(R.string.profile_open_editor),
                icon = LinkpointIcons.Action.Edit,
                variant = ThemedButtonVariant.OUTLINED,
                onClick = onEditProfile,
                testTag = "profile_open_editor_btn",
            ),
        )
    } else {
        listOf(
            AdaptiveCardButtonAction(
                label = stringResource(ViewerHostR.string.social_profile_action_im),
                icon = LinkpointIcons.Comms.ChatThread,
                enabled = canShareProfile,
                variant = ThemedButtonVariant.PRIMARY,
                onClick = onSendIm,
                testTag = "profile_im_btn",
            ),
            AdaptiveCardButtonAction(
                label = stringResource(R.string.social_profile_extras_offer_tp),
                icon = LinkpointIcons.World.TeleportTakeoff,
                enabled = canShareProfile,
                variant = ThemedButtonVariant.OUTLINED,
                border = if (offerTpUnavailable && canShareProfile) mutedOfferTpBorder else null,
                colors = if (offerTpUnavailable && canShareProfile) mutedOfferTpColors else null,
                stateDescription = if (offerTpUnavailable && canShareProfile) offerTpUnavailableState else null,
                onClick = onOfferTeleport,
                testTag = "profile_offer_tp_btn",
            ),
        )
    }

    val overflowControl: @Composable () -> Unit = {
        Box {
            ThemedIconButton(
                onClick = onToggleOverflow,
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag("profile_overflow_btn"),
            ) {
                Icon(
                    imageVector = LinkpointIcons.Action.MoreVertical,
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
                                            UiComponentsR.string.commerce_grid_search_badge_offered
                                        } else {
                                            UiComponentsR.string.social_profile_extras_add_friend
                                        },
                                    ),
                                )
                            },
                            leadingIcon = {
                                Icon(LinkpointIcons.Avatar.AddFriend, contentDescription = null, modifier = Modifier.size(18.dp))
                            },
                            enabled = isConnected && canShareProfile && !isFriendOfferSent,
                            onClick = onAddFriend,
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("profile_menu_add_friend"),
                        )
                    } else {
                        ThemedDropdownMenuItem(
                            text = { Text(stringResource(SocialR.string.social_profile_friend_controls)) },
                            leadingIcon = {
                                Icon(LinkpointIcons.Avatar.ManageAccounts, contentDescription = null, modifier = Modifier.size(18.dp))
                            },
                            onClick = onOpenFriendControls,
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("profile_menu_friend_controls"),
                        )
                        ThemedDropdownMenuItem(
                            text = { Text(stringResource(R.string.social_profile_find_on_map)) },
                            leadingIcon = {
                                Icon(LinkpointIcons.World.TargetCrosshair, contentDescription = null, modifier = Modifier.size(18.dp))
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
                            Icon(LinkpointIcons.World.PayLinden, contentDescription = null, modifier = Modifier.size(18.dp))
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
                            Icon(LinkpointIcons.Comms.Send, contentDescription = null, modifier = Modifier.size(18.dp))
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
                                Icon(LinkpointIcons.Action.Share, contentDescription = null, modifier = Modifier.size(18.dp))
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
                                Icon(LinkpointIcons.Avatar.GroupAdd, contentDescription = null, modifier = Modifier.size(18.dp))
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
                                    if (isBlocked) UiComponentsR.string.chat_action_unblock else UiComponentsR.string.shell_more_block,
                                ),
                            )
                        },
                        leadingIcon = {
                            Icon(LinkpointIcons.Action.BlockBan, contentDescription = null, modifier = Modifier.size(18.dp))
                        },
                        enabled = isConnected && canShareProfile,
                        onClick = onToggleMute,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("profile_menu_mute"),
                    )
                }
                ThemedDropdownMenuItem(
                    text = { Text(stringResource(UiStateR.string.social_profile_tab_classifieds)) },
                    leadingIcon = {
                        Icon(LinkpointIcons.Comms.GroupNotice, contentDescription = null, modifier = Modifier.size(18.dp))
                    },
                    enabled = canShareProfile,
                    onClick = onOpenClassifieds,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("profile_menu_classifieds"),
                )
                ThemedDropdownMenuItem(
                    text = { Text(stringResource(UiStateR.string.social_profile_tab_notes)) },
                    leadingIcon = {
                        Icon(LinkpointIcons.Action.RenameAnnotate, contentDescription = null, modifier = Modifier.size(18.dp))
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
                        Icon(LinkpointIcons.Action.Share, contentDescription = null, modifier = Modifier.size(18.dp))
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
                        Icon(LinkpointIcons.Action.Copy, contentDescription = null, modifier = Modifier.size(18.dp))
                    },
                    onClick = onCopyName,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("profile_menu_copy_name"),
                )
                if (!isOwnProfile) {
                    ThemedDropdownMenuItem(
                        text = { Text(stringResource(UiComponentsR.string.report_abuse_title)) },
                        leadingIcon = {
                            Icon(LinkpointIcons.Status.ReportAbuse, contentDescription = null, modifier = Modifier.size(18.dp))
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

    val fontScale = currentEffectiveFontScale()
    BoxWithConstraints(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("profile_action_bar"),
    ) {
        val stackOverflowBelow = maxWidth < SHELL_ULTRA_COMPACT_WIDTH_BREAKPOINT &&
            fontScale >= COMPACT_FONT_SCALE_BREAKPOINT
        if (stackOverflowBelow) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
            ) {
                AdaptiveCardActionBar(
                    actions = primaryActions,
                    strategy = AdaptiveCardActionStrategy.STACKED_ROWS,
                    horizontalSpacing = densityTokens.listSpacing,
                    verticalSpacing = densityTokens.listSpacing,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                ) {
                    overflowControl()
                }
            }
        } else {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
                verticalAlignment = Alignment.Top,
            ) {
                AdaptiveCardActionBar(
                    actions = primaryActions,
                    strategy = AdaptiveCardActionStrategy.STACKED_ROWS,
                    horizontalSpacing = densityTokens.listSpacing,
                    verticalSpacing = densityTokens.listSpacing,
                    modifier = Modifier.weight(1f),
                )
                overflowControl()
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
    onFeedback: (String, Boolean) -> Unit,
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
                    onFeedback(context.getString(successRes, displayName), false)
                } else {
                    val err = res.exceptionOrNull()
                    if (err is CancellationException) throw err
                    val fallbackRes = when (prompt.mode) {
                        TeleportMessageMode.OFFER -> R.string.social_profile_error_send_tp_offer
                        TeleportMessageMode.REQUEST -> R.string.social_profile_request_tp_failed
                    }
                    onFeedback(err?.toUserFacingError(context, fallbackResId = fallbackRes) ?: context.getString(fallbackRes), true)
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
                onFeedback(message, false)
            },
            onError = { message ->
                onDismissGroupInvite()
                onFeedback(message, true)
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
            onStatus = { message, isError -> onFeedback(message, isError) },
            onFriendRemoved = { message ->
                onDismissFriendControls()
                onFeedback(message, false)
            },
            onDismiss = onDismissFriendControls,
        )
    }
}

@Composable
private fun ProfileSecondLifeCard(
    profile: AvatarProfile,
    residentKey: String,
    translationController: ChatTranslationController,
    onOpenExternalUri: (Uri) -> Boolean,
) {
    val noBioLabel = stringResource(R.string.social_profile_no_biography)
    val rawUrl = profile.profileUrl.trim()
    val safeWebUri = remember(rawUrl) { parseSafeHttpUri(rawUrl) }

    ThemedCard(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("profile_card_2nd_life"),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing / 2),
        ) {
            ThemedSectionTitle(stringResource(ViewerHostR.string.social_profile_card_second_life))
            if (profile.about.isNotBlank()) {
                TranslatableTextBlock(
                    contentKey = "profile_about:$residentKey",
                    rawText = profile.about,
                    controller = translationController,
                    textStyle = MaterialTheme.typography.bodyMedium,
                    textColor = contentCs.onSurface,
                    textModifier = Modifier.testTag("profile_bio_text"),
                )
            } else {
                Text(
                    text = noBioLabel,
                    style = MaterialTheme.typography.bodyMedium,
                    color = contentCs.onSurface,
                    modifier = Modifier.testTag("profile_bio_text"),
                )
            }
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
                            imageVector = LinkpointIcons.Action.OpenExternal,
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
                        color = contentCs.onSurfaceVariant,
                        modifier = Modifier.testTag("profile_web_unsafe_text"),
                    )
                }
            }
        }
    }
}

@Composable
private fun ProfileGroupsCard(
    groups: List<ProfileGroupDisplayItem>,
) {
    val sharedBadgeLabel = stringResource(R.string.social_profile_group_shared_badge)

    ThemedCard(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("profile_card_groups"),
    ) {
        val contentCs = MaterialTheme.colorScheme
        val look = LocalLinkpointLook.current
        val density = look.densityTokens
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(density.listSpacing),
        ) {
            ThemedSectionTitle(stringResource(R.string.social_profile_card_groups))
            if (groups.isEmpty()) {
                Text(
                    text = stringResource(R.string.social_profile_groups_empty),
                    style = MaterialTheme.typography.bodySmall,
                    color = contentCs.onSurfaceVariant,
                )
            } else {
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
                    verticalArrangement = Arrangement.spacedBy(density.listSpacing),
                ) {
                    groups.forEachIndexed { index, group ->
                        if (look.chipsEnabled) {
                            ThemedSurface(
                                role = ThemedSurfaceRole.BADGE,
                                containerColor = if (group.isShared) contentCs.secondaryContainer else contentCs.surfaceContainerHigh,
                                modifier = Modifier.testTag("profile_group_badge_$index"),
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.listSpacing, vertical = 6.dp),
                                    horizontalArrangement = Arrangement.spacedBy(density.microSpacing),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        text = group.groupName,
                                        style = MaterialTheme.typography.labelMedium,
                                        color = if (group.isShared) contentCs.onSecondaryContainer else contentCs.onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    if (group.isShared) {
                                        ThemedStatusBadge(
                                            label = sharedBadgeLabel,
                                            tone = StatusBadgeTone.POSITIVE,
                                            stateDescriptionText = sharedBadgeLabel,
                                            modifier = Modifier.testTag("profile_group_shared_badge_$index"),
                                        )
                                    }
                                }
                            }
                        } else {
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(density.microSpacing),
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.padding(vertical = 2.dp),
                            ) {
                                Text(
                                    text = group.groupName,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = contentCs.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.testTag("profile_group_label_$index"),
                                )
                                if (group.isShared) {
                                    ThemedStatusBadge(
                                        label = sharedBadgeLabel,
                                        tone = StatusBadgeTone.POSITIVE,
                                        stateDescriptionText = sharedBadgeLabel,
                                        modifier = Modifier.testTag("profile_group_shared_badge_$index"),
                                    )
                                }
                            }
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
    parsedRezDay: app.linkpoint.viewer.calendar.RezDayDate? = null,
    isRezDayReminderScheduled: Boolean = false,
    onToggleRezDayReminder: (() -> Unit)? = null,
) {
    val published = (profile.flags and ProfileFlagBits.ALLOW_PUBLISH) != 0L

    ThemedCard(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("profile_card_rezzed"),
    ) {
        val contentCs = MaterialTheme.colorScheme
        val density = LocalLinkpointLook.current.densityTokens
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(density.listSpacing / 2),
        ) {
            ThemedSectionTitle(
                title = stringResource(R.string.social_profile_card_rezzed),
            )
            Text(
                text = stringResource(
                    R.string.social_profile_born_on,
                    profile.bornOn.takeIf { it.isNotBlank() } ?: "—",
                ),
                style = MaterialTheme.typography.labelMedium,
                color = contentCs.primary,
            )
            if (parsedRezDay != null && onToggleRezDayReminder != null) {
                RezDayReminderControls(
                    rezDay = parsedRezDay,
                    isReminderScheduled = isRezDayReminderScheduled,
                    onToggleReminder = onToggleRezDayReminder,
                    countdownTestTag = "profile_rez_day_countdown",
                    toggleTestTag = "profile_rez_day_remind_toggle",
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
                        text = stringResource(SocialR.string.social_profile_extras_partner, resolvedPartner),
                        style = MaterialTheme.typography.labelMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Text(
                text = stringResource(
                    if (published) {
                        SocialR.string.social_profile_listed_in_search
                    } else {
                        SocialR.string.social_profile_hidden_from_search
                    },
                ),
                style = MaterialTheme.typography.labelSmall,
                color = contentCs.onSurfaceVariant,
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
    val density = LocalLinkpointLook.current.densityTokens
    val untitledLabel = stringResource(R.string.social_profile_untitled_pick)
    val displayTitle = pick.name.ifBlank { untitledLabel }

    ThemedCard(
        modifier = Modifier.fillMaxWidth(),
        contentPadding = PaddingValues(0.dp), // guardrail-allow-zero-padding: ThemedExpandableRow owns its internal row padding
    ) {
        val contentCs = MaterialTheme.colorScheme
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
                        color = contentCs.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (!isSelected) {
                        Text(
                            text = stringResource(R.string.social_profile_pick_tap_to_inspect),
                            style = MaterialTheme.typography.labelSmall,
                            color = contentCs.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                Icon(
                    imageVector = if (isSelected) LinkpointIcons.Nav.ExpandLess else LinkpointIcons.Nav.ExpandMore,
                    contentDescription = null,
                    tint = contentCs.onSurfaceVariant,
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
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("profile_pick_detail_loading"),
                            ) {
                                SkeletonDetail(
                                    contentDescription = pickDetailState.label
                                        ?: stringResource(R.string.social_profile_pick_loading_details),
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }
                        }

                        is AsyncLoadState.Error -> {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("profile_pick_detail_error"),
                                verticalArrangement = Arrangement.spacedBy(density.listSpacing),
                            ) {
                                ThemedInlineStatusBanner(
                                    message = pickDetailState.message
                                        ?: stringResource(R.string.social_profile_pick_detail_failed, displayTitle),
                                    modifier = Modifier.fillMaxWidth(),
                                    tone = StatusBadgeTone.ERROR,
                                    textStyle = MaterialTheme.typography.bodySmall,
                                    liveRegionMode = LiveRegionMode.Assertive,
                                )
                                ThemedButton(
                                    onClick = onRetryDetail,
                                    modifier = Modifier
                                        .defaultMinSize(minHeight = 48.dp)
                                        .testTag("profile_pick_detail_retry"),
                                    variant = ThemedButtonVariant.OUTLINED,
                                ) {
                                    Text(stringResource(UiComponentsR.string.action_retry))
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
                                        color = contentCs.onSurface,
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
                                            color = contentCs.onSurfaceVariant,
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
                                        imageVector = LinkpointIcons.World.TravelExplore,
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
