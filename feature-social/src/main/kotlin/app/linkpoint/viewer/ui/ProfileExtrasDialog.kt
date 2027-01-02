package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.model.AvatarClassifiedDetail
import app.linkpoint.core.model.AvatarClassifiedSummary
import app.linkpoint.core.model.AvatarGroupEntry
import app.linkpoint.core.model.AvatarPickDetail
import app.linkpoint.core.model.AvatarPickSummary
import app.linkpoint.core.model.AvatarProfile
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.ui.components.AdaptiveDialogArchetype
import app.linkpoint.viewer.ui.components.AsyncLoadState
import app.linkpoint.viewer.ui.components.ConfirmDestructiveDialog
import app.linkpoint.viewer.ui.components.ConfirmDiscardChangesDialog
import app.linkpoint.viewer.ui.components.LocalAdaptiveDialogSpec
import app.linkpoint.viewer.ui.components.LocalCompactChromeUnifiedScroll
import app.linkpoint.viewer.ui.components.MovableTwoPaneContainer
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.resolveAdaptiveDialogSpec
import kotlinx.coroutines.CancellationException
import java.util.UUID
import app.linkpoint.feature.social.R as FeatureSocialR

/**
 * Full resident profile dialog with desktop viewer (Firestorm / Official Viewer) parity:
 * - **About**: Live SL/FL portrait previews, Second Life & First Life biographies, born date,
 *   clickable partner profile jump, search visibility flag, safe web URL, and own-profile editing.
 * - **Picks**: Browse picks, inspect snapshots & locations, teleport directly to picks, and
 *   create, edit (preserving or updating location), or delete own picks.
 * - **Classifieds**: Browse classifieds, inspect snapshots/category/fee/flags, teleport, and
 *   create, edit, or delete own listings with configurable category, listing fee, and flags.
 * - **Notes**: Load and save private grid-stored notes per resident with live character count.
 * - **Social Actions**: IM, Pay L$, Offer Teleport, Add Friend, Block/Unblock, and Copy UUID.
 */
class ProfileExtrasDialogState {
    var tab by mutableStateOf(ProfileTab.ABOUT)

    var profile by mutableStateOf<AvatarProfile?>(null)
    var profileState by mutableStateOf<AsyncLoadState<AvatarProfile>>(AsyncLoadState.Loading())
    var profileLoadAttempt by mutableIntStateOf(0)

    var editingBio by mutableStateOf(false)
    var editAbout by mutableStateOf("")
    var editFlAbout by mutableStateOf("")
    var editUrl by mutableStateOf("")
    var editImageId by mutableStateOf("")
    var editFlImageId by mutableStateOf("")
    var editAllowPublish by mutableStateOf(true)
    var editMaturePublish by mutableStateOf(false)
    var showAdvancedUuidFields by mutableStateOf(false)
    var activeTexturePickerSlot by mutableStateOf<ProfilePortraitSlot?>(null)
    var showEditDisplayName by mutableStateOf(false)
    var inspectedGroup by mutableStateOf<AvatarGroupEntry?>(null)
    var showGroupInviteDialog by mutableStateOf(false)
    var showFriendControlsDialog by mutableStateOf(false)
    var pendingTeleportPrompt by mutableStateOf<PendingTeleportPrompt?>(null)

    var picks by mutableStateOf<List<AvatarPickSummary>>(emptyList())
    var picksState by mutableStateOf<AsyncLoadState<List<AvatarPickSummary>>>(AsyncLoadState.Idle)
    var picksLoadAttempt by mutableIntStateOf(0)
    var selectedPick by mutableStateOf<AvatarPickDetail?>(null)
    var pickDetailLoading by mutableStateOf(false)
    var showPickForm by mutableStateOf(false)
    var editingPickId by mutableStateOf<UUID?>(null)
    var pickTitleInput by mutableStateOf("")
    var pickDescInput by mutableStateOf("")
    var pickUseCurrentLoc by mutableStateOf(true)
    var pickBaselineTitle by mutableStateOf("")
    var pickBaselineDesc by mutableStateOf("")
    var pickBaselineUseCurrentLoc by mutableStateOf(true)

    var classifieds by mutableStateOf<List<AvatarClassifiedSummary>>(emptyList())
    var classifiedsState by mutableStateOf<AsyncLoadState<List<AvatarClassifiedSummary>>>(AsyncLoadState.Idle)
    var classifiedsLoadAttempt by mutableIntStateOf(0)
    var selectedClassified by mutableStateOf<AvatarClassifiedDetail?>(null)
    var classifiedDetailLoading by mutableStateOf(false)
    var showAdForm by mutableStateOf(false)
    var editingAdId by mutableStateOf<UUID?>(null)
    var adTitleInput by mutableStateOf("")
    var adDescInput by mutableStateOf("")
    var adFeeInput by mutableStateOf("50")
    var slImageUuidError by mutableStateOf<String?>(null)
    var flImageUuidError by mutableStateOf<String?>(null)
    var adFeeError by mutableStateOf<String?>(null)
    var adCategory by mutableStateOf(ClassifiedCategory.SHOPPING)
    var adAutoRenew by mutableStateOf(false)
    var adMature by mutableStateOf(false)
    var adUseCurrentLoc by mutableStateOf(true)
    var adBaselineTitle by mutableStateOf("")
    var adBaselineDesc by mutableStateOf("")
    var adBaselineFee by mutableStateOf("50")
    var adBaselineCategory by mutableStateOf(ClassifiedCategory.SHOPPING)
    var adBaselineAutoRenew by mutableStateOf(false)
    var adBaselineMature by mutableStateOf(false)
    var adBaselineUseCurrentLoc by mutableStateOf(true)

    var notes by mutableStateOf("")
    var savedNotes by mutableStateOf("")
    var notesHydratedOnce by mutableStateOf(false)
    var notesState by mutableStateOf<AsyncLoadState<String>>(AsyncLoadState.Idle)
    var notesLoadAttempt by mutableIntStateOf(0)
    var showDiscardConfirm by mutableStateOf(false)
    var pendingDeletePick by mutableStateOf<AvatarPickSummary?>(null)
    var pendingDeleteClassified by mutableStateOf<AvatarClassifiedSummary?>(null)

    var statusText by mutableStateOf<String?>(null)
    var statusIsError by mutableStateOf(false)

    fun setStatus(message: String, isError: Boolean = false) {
        statusIsError = isError
        statusText = message
    }

    fun hasUnsavedChanges(): Boolean = (notes != savedNotes) ||
        isProfileBioDirty(
            profile = profile,
            editingBio = editingBio,
            editAbout = editAbout,
            editFlAbout = editFlAbout,
            editUrl = editUrl,
            editImageId = editImageId,
            editFlImageId = editFlImageId,
            editAllowPublish = editAllowPublish,
            editMaturePublish = editMaturePublish,
        ) ||
        (
            showPickForm && (
                pickTitleInput != pickBaselineTitle ||
                    pickDescInput != pickBaselineDesc ||
                    pickUseCurrentLoc != pickBaselineUseCurrentLoc
                )
            ) ||
        isProfileAdDirty(
            showAdForm = showAdForm,
            adTitleInput = adTitleInput,
            adDescInput = adDescInput,
            adFeeInput = adFeeInput,
            adCategory = adCategory,
            adAutoRenew = adAutoRenew,
            adMature = adMature,
            adUseCurrentLoc = adUseCurrentLoc,
            adBaselineTitle = adBaselineTitle,
            adBaselineDesc = adBaselineDesc,
            adBaselineFee = adBaselineFee,
            adBaselineCategory = adBaselineCategory,
            adBaselineAutoRenew = adBaselineAutoRenew,
            adBaselineMature = adBaselineMature,
            adBaselineUseCurrentLoc = adBaselineUseCurrentLoc,
        )

    companion object {
        val Saver = listSaver<ProfileExtrasDialogState, Any?>(
            save = { s ->
                listOf(
                    s.tab.name,
                    s.editingBio,
                    s.editAbout,
                    s.editFlAbout,
                    s.editUrl,
                    s.editImageId,
                    s.editFlImageId,
                    s.editAllowPublish,
                    s.editMaturePublish,
                    s.showAdvancedUuidFields,
                    s.showPickForm,
                    s.editingPickId?.toString(),
                    s.pickTitleInput,
                    s.pickDescInput,
                    s.pickUseCurrentLoc,
                    s.pickBaselineTitle,
                    s.pickBaselineDesc,
                    s.pickBaselineUseCurrentLoc,
                    s.showAdForm,
                    s.editingAdId?.toString(),
                    s.adTitleInput,
                    s.adDescInput,
                    s.adFeeInput,
                    s.adCategory.name,
                    s.adAutoRenew,
                    s.adMature,
                    s.adUseCurrentLoc,
                    s.adBaselineTitle,
                    s.adBaselineDesc,
                    s.adBaselineFee,
                    s.adBaselineCategory.name,
                    s.adBaselineAutoRenew,
                    s.adBaselineMature,
                    s.adBaselineUseCurrentLoc,
                    s.notes,
                    s.savedNotes,
                    s.notesHydratedOnce,
                )
            },
            restore = { list ->
                ProfileExtrasDialogState().apply {
                    tab = (list.getOrNull(0) as? String)?.let {
                        runCatching { ProfileTab.valueOf(it) }.getOrNull()
                    } ?: ProfileTab.ABOUT
                    editingBio = (list.getOrNull(1) as? Boolean) ?: false
                    editAbout = (list.getOrNull(2) as? String).orEmpty()
                    editFlAbout = (list.getOrNull(3) as? String).orEmpty()
                    editUrl = (list.getOrNull(4) as? String).orEmpty()
                    editImageId = (list.getOrNull(5) as? String).orEmpty()
                    editFlImageId = (list.getOrNull(6) as? String).orEmpty()
                    editAllowPublish = (list.getOrNull(7) as? Boolean) ?: true
                    editMaturePublish = (list.getOrNull(8) as? Boolean) ?: false
                    showAdvancedUuidFields = (list.getOrNull(9) as? Boolean) ?: false
                    showPickForm = (list.getOrNull(10) as? Boolean) ?: false
                    editingPickId = (list.getOrNull(11) as? String)?.let {
                        runCatching { UUID.fromString(it) }.getOrNull()
                    }
                    pickTitleInput = (list.getOrNull(12) as? String).orEmpty()
                    pickDescInput = (list.getOrNull(13) as? String).orEmpty()
                    pickUseCurrentLoc = (list.getOrNull(14) as? Boolean) ?: true
                    pickBaselineTitle = (list.getOrNull(15) as? String).orEmpty()
                    pickBaselineDesc = (list.getOrNull(16) as? String).orEmpty()
                    pickBaselineUseCurrentLoc = (list.getOrNull(17) as? Boolean) ?: true
                    showAdForm = (list.getOrNull(18) as? Boolean) ?: false
                    editingAdId = (list.getOrNull(19) as? String)?.let {
                        runCatching { UUID.fromString(it) }.getOrNull()
                    }
                    adTitleInput = (list.getOrNull(20) as? String).orEmpty()
                    adDescInput = (list.getOrNull(21) as? String).orEmpty()
                    adFeeInput = (list.getOrNull(22) as? String) ?: "50"
                    adCategory = (list.getOrNull(23) as? String)?.let {
                        runCatching { ClassifiedCategory.valueOf(it) }.getOrNull()
                    } ?: ClassifiedCategory.SHOPPING
                    adAutoRenew = (list.getOrNull(24) as? Boolean) ?: false
                    adMature = (list.getOrNull(25) as? Boolean) ?: false
                    adUseCurrentLoc = (list.getOrNull(26) as? Boolean) ?: true
                    adBaselineTitle = (list.getOrNull(27) as? String).orEmpty()
                    adBaselineDesc = (list.getOrNull(28) as? String).orEmpty()
                    adBaselineFee = (list.getOrNull(29) as? String) ?: "50"
                    adBaselineCategory = (list.getOrNull(30) as? String)?.let {
                        runCatching { ClassifiedCategory.valueOf(it) }.getOrNull()
                    } ?: ClassifiedCategory.SHOPPING
                    adBaselineAutoRenew = (list.getOrNull(31) as? Boolean) ?: false
                    adBaselineMature = (list.getOrNull(32) as? Boolean) ?: false
                    adBaselineUseCurrentLoc = (list.getOrNull(33) as? Boolean) ?: true
                    notes = (list.getOrNull(34) as? String).orEmpty()
                    savedNotes = (list.getOrNull(35) as? String).orEmpty()
                    notesHydratedOnce = (list.getOrNull(36) as? Boolean) ?: false
                }
            },
        )
    }
}

@Composable
fun ProfileExtrasDialog(
    host: ViewerHost,
    id: UUID,
    name: String,
    loadingLabel: String = stringResource(ViewerResourceBridge.stringResByName("loading_profile", "Loading profile…")),
    onSendIm: (() -> Unit)? = null,
    onPayResident: (() -> Unit)? = null,
    onDismiss: () -> Unit,
) = ProfileExtrasDialog(
    host = host,
    id = id,
    name = name,
    loadingLabel = loadingLabel,
    scopedTabs = null,
    onSendIm = onSendIm,
    onPayResident = onPayResident,
    onDismiss = onDismiss,
)

@Composable
fun ProfileExtrasDialog(
    host: ViewerHost,
    id: UUID,
    name: String,
    loadingLabel: String = stringResource(ViewerResourceBridge.stringResByName("loading_profile", "Loading profile…")),
    initialTab: ProfileTab = ProfileTab.ABOUT,
    scopedTabs: Set<ProfileTab>? = null,
    startEditingBio: Boolean = false,
    showSocialQuickActions: Boolean = true,
    onSendIm: (() -> Unit)? = null,
    onPayResident: (() -> Unit)? = null,
    onDismiss: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val cs = MaterialTheme.colorScheme
    val isOwnProfile = id == host.session.selfId
    val resolvedInitialTab =
        if (scopedTabs != null && initialTab !in scopedTabs) scopedTabs.firstOrNull() ?: ProfileTab.ABOUT else initialTab
    val state = rememberSaveable(id, resolvedInitialTab, startEditingBio, saver = ProfileExtrasDialogState.Saver) {
        ProfileExtrasDialogState().apply {
            tab = resolvedInitialTab
            if (startEditingBio && isOwnProfile && resolvedInitialTab == ProfileTab.ABOUT) editingBio = true
        }
    }
    with(state) {
        val profileLoadFailedMsg = stringResource(ViewerResourceBridge.stringResByName("profile_load_failed", "The grid did not answer."))
        val picksLoadFailedMsg = stringResource(ViewerResourceBridge.stringResByName("profile_picks_load_failed", "Could not load picks from the grid."))
        val classifiedsLoadFailedMsg = stringResource(ViewerResourceBridge.stringResByName("profile_classifieds_load_failed", "Could not load classifieds from the grid."))
        val notesLoadFailedMsg = stringResource(ViewerResourceBridge.stringResByName("profile_notes_load_failed", "Could not load notes from the grid."))

        val knownNames by host.session.knownNames.collectAsStateWithLifecycle()
        val avatarNames by host.session.avatarNames.collectAsStateWithLifecycle()
        val avatarGroupsMap by host.session.avatarGroups.collectAsStateWithLifecycle()
        val friends by host.session.friends.collectAsStateWithLifecycle()
        val outgoingFriendRequests by host.session.outgoingFriendRequests.collectAsStateWithLifecycle()
        val mutedIds by host.session.mutedIds.collectAsStateWithLifecycle()
        val currentRegion by host.session.region.collectAsStateWithLifecycle()
        val sessionState by host.session.state.collectAsStateWithLifecycle()
        val isConnected = sessionState == ConnectionState.CONNECTED
        val shareFeedbackEvent by host.inventoryShareFeedback.collectAsStateWithLifecycle()
        var lastShareFeedbackSeq by remember(id) { mutableLongStateOf(shareFeedbackEvent?.seq ?: 0L) }
        val friendRecord = remember(friends, id) { friends.firstOrNull { it.id == id } }
        val isFriendOfferSent = remember(outgoingFriendRequests, id) { id in outgoingFriendRequests }
        val isBlocked = remember(mutedIds, id) { id in mutedIds }
        val avatarNameEntry = avatarNames[id]
        val publicGroups = avatarGroupsMap[id].orEmpty()

        LaunchedEffect(friendRecord) {
            if (friendRecord == null) {
                showFriendControlsDialog = false
            }
        }

        LaunchedEffect(shareFeedbackEvent, id) {
            val fb = shareFeedbackEvent
            if (fb != null && fb.recipientId == id && fb.seq > lastShareFeedbackSeq) {
                lastShareFeedbackSeq = fb.seq
                setStatus(fb.message, isError = fb.isError)
            }
        }

        LaunchedEffect(id, profileLoadAttempt) {
            profileState = AsyncLoadState.Loading(loadingLabel)
            try {
                val loaded = host.session.requestProfile(id)
                profile = loaded
                if (loaded != null) {
                    if (!editingBio) {
                        editAbout = loaded.about
                        editFlAbout = loaded.flAbout
                        editUrl = loaded.profileUrl
                        editImageId = loaded.imageId?.toString().orEmpty()
                        editFlImageId = loaded.flImageId?.toString().orEmpty()
                        editAllowPublish = (loaded.flags and ProfileFlagBits.ALLOW_PUBLISH) != 0L
                        editMaturePublish = (loaded.flags and ProfileFlagBits.MATURE_PUBLISH) != 0L
                    }
                    loaded.partnerId?.let { pid -> host.session.requestAgentName(pid) }
                    profileState = AsyncLoadState.Loaded(loaded)
                } else {
                    profileState = AsyncLoadState.Error(profileLoadFailedMsg)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                profile = null
                profileState = AsyncLoadState.Error(profileLoadFailedMsg)
            }
        }

        LaunchedEffect(id, tab, picksLoadAttempt) {
            if (tab == ProfileTab.PICKS && (picksState is AsyncLoadState.Idle || picksState is AsyncLoadState.Error)) {
                picksState = AsyncLoadState.Loading()
                try {
                    val loaded = host.session.requestAvatarPicks(id)
                    picks = loaded
                    picksState = if (loaded.isEmpty()) AsyncLoadState.Empty() else AsyncLoadState.Loaded(loaded)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    picksState = AsyncLoadState.Error(picksLoadFailedMsg)
                }
            }
        }

        LaunchedEffect(id, tab, classifiedsLoadAttempt) {
            if (
                tab == ProfileTab.CLASSIFIEDS &&
                (classifiedsState is AsyncLoadState.Idle || classifiedsState is AsyncLoadState.Error)
            ) {
                classifiedsState = AsyncLoadState.Loading()
                try {
                    val loaded = host.session.requestAvatarClassifieds(id)
                    classifieds = loaded
                    classifiedsState = if (loaded.isEmpty()) AsyncLoadState.Empty() else AsyncLoadState.Loaded(loaded)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    classifiedsState = AsyncLoadState.Error(classifiedsLoadFailedMsg)
                }
            }
        }

        LaunchedEffect(id, tab, notesLoadAttempt) {
            if (tab == ProfileTab.NOTES && (notesState is AsyncLoadState.Idle || notesState is AsyncLoadState.Error)) {
                notesState = AsyncLoadState.Loading()
                try {
                    val loadedNotes = host.session.requestAvatarNotes(id)
                    if (loadedNotes != null) {
                        if (!notesHydratedOnce || notes == savedNotes) {
                            notes = loadedNotes
                        }
                        savedNotes = loadedNotes
                        notesHydratedOnce = true
                        notesState = AsyncLoadState.Loaded(loadedNotes)
                    } else {
                        notesState = AsyncLoadState.Error(notesLoadFailedMsg)
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    notesState = AsyncLoadState.Error(notesLoadFailedMsg)
                }
            }
        }

        DisposableEffect(Unit) {
            onDispose {
                pendingDeletePick = null
                pendingDeleteClassified = null
            }
        }

        val dismissDialog: () -> Unit = {
            pendingDeletePick = null
            pendingDeleteClassified = null
            onDismiss()
        }

        val residentFallback = stringResource(ViewerResourceBridge.stringResByName("social_profile_resident_profile", "Resident Profile"))
        val yourProfileLabel = stringResource(FeatureSocialR.string.social_profile_your_resident_profile)
        val resolvedTitle = avatarNameEntry?.displayName?.takeIf { it.isNotBlank() }
            ?: name.ifBlank { knownNames[id] ?: residentFallback }
        val resolvedSubtitle = buildString {
            val usernamePart = avatarNameEntry?.canonicalUsername?.takeIf { it.isNotBlank() }
                ?: avatarNameEntry?.legacyFullName?.takeIf { it.isNotBlank() && !it.equals(resolvedTitle, ignoreCase = true) }
            if (usernamePart != null) {
                append(usernamePart)
                append(" · ")
            }
            append(if (isOwnProfile) yourProfileLabel else residentFallback)
            val onlineFlag = profile?.let { (it.flags and ProfileFlagBits.ONLINE) != 0L } == true
            if (!isOwnProfile && onlineFlag) {
                append(" · ")
                append(stringResource(ViewerResourceBridge.stringResByName("presence_status_online", "Online")))
            }
            if (!isOwnProfile && isBlocked) {
                append(" · ")
                append(stringResource(ViewerResourceBridge.stringResByName("social_people_badge_blocked", "Blocked")))
            }
        }

        val hasUnsavedChanges = state.hasUnsavedChanges()
        val fontScaleFactor = currentEffectiveFontScale().coerceAtLeast(1f)
        val windowDensity = LocalDensity.current
        val windowContainerSize = LocalWindowInfo.current.containerSize
        val expectedTwoColumn = resolveAdaptiveDialogSpec(
            windowWidthDp = with(windowDensity) { windowContainerSize.width.toDp() },
            archetype = AdaptiveDialogArchetype.CREATIVE_STUDIO,
            windowHeightDp = with(windowDensity) { windowContainerSize.height.toDp() },
        ).twoColumn
        val profileBodyHeaderReserve = (
            136.dp +
                (if (!isConnected) 56.dp else 0.dp) +
                (if (statusText != null) 64.dp else 0.dp) +
                when {
                    expectedTwoColumn -> 0.dp
                    !isOwnProfile && showSocialQuickActions -> 340.dp
                    else -> 64.dp
                }
            ) * fontScaleFactor

        ThemedDialog(
            title = resolvedTitle,
            subtitle = resolvedSubtitle,
            onDismissRequest = dismissDialog,
            canDismiss = !hasUnsavedChanges,
            onDismissBlocked = { showDiscardConfirm = true },
            accentColor = cs.primary,
            archetype = AdaptiveDialogArchetype.CREATIVE_STUDIO,
            maxHeight = 660.dp,
            scrollableBody = false,
            compactBodyHeaderReserve = profileBodyHeaderReserve,
            headerActions = if (isOwnProfile && host.session.canSetDisplayName) {
                {
                    ThemedButton(
                        onClick = { showEditDisplayName = true },
                        variant = ThemedButtonVariant.TONAL,
                        contentPadding = PaddingValues(horizontal = LocalLinkpointDensity.current.screenPadding, vertical = LocalLinkpointDensity.current.compactSpacing),
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("profile_edit_display_name_btn"),
                    ) {
                        Icon(LinkpointIcons.Action.Edit, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(LocalLinkpointDensity.current.microSpacing))
                        Text(
                            text = stringResource(FeatureSocialR.string.social_profile_edit_display_name),
                            style = MaterialTheme.typography.labelMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            } else {
                null
            },
            modifier = Modifier.testTag("profile_dialog"),
        ) {
            if (!isConnected) {
                SimulatorReconnectingBanner(testTag = "profile_reconnecting_banner")
            }

            // Tab bar
            ProfileExtrasTabBar(
                selectedTab = tab,
                scopedTabs = scopedTabs,
                onSelectTab = { newTab ->
                    tab = newTab
                    statusText = null
                    pendingDeletePick = null
                    pendingDeleteClassified = null
                },
            )

            statusText?.let { msg ->
                ThemedInlineStatusBanner(
                    message = msg,
                    modifier = Modifier.testTag("profile_status_text"),
                    tone = if (statusIsError) StatusBadgeTone.ERROR else StatusBadgeTone.NEUTRAL,
                    textStyle = MaterialTheme.typography.labelMedium,
                    liveRegionMode = if (statusIsError) LiveRegionMode.Assertive else LiveRegionMode.Polite,
                )
            }

            ProfileExtrasBodyWithQuickActions(
                modifier = Modifier
                    .fillMaxWidth()
                    .then(if (LocalCompactChromeUnifiedScroll.current) Modifier else Modifier.weight(1f, fill = false)),
                quickActionsContent = {
                    QuickActionsBar(
                        host = host,
                        id = id,
                        isOwnProfile = isOwnProfile,
                        showSocialQuickActions = showSocialQuickActions,
                        isConnected = isConnected,
                        isBlocked = isBlocked,
                        friendRecord = friendRecord,
                        isFriendOfferSent = isFriendOfferSent,
                        resolvedTitle = resolvedTitle,
                        onSendIm = onSendIm,
                        onPayResident = onPayResident,
                        onDismiss = dismissDialog,
                    )
                },
                bodyContent = {
                    when (tab) {
                        ProfileTab.ABOUT -> {
                            AboutTabContent(
                                host = host,
                                id = id,
                                isOwnProfile = isOwnProfile,
                                resolvedTitle = resolvedTitle,
                                knownNames = knownNames,
                                loadingLabel = loadingLabel,
                                profileLoadFailedMsg = profileLoadFailedMsg,
                            )
                        }

                        ProfileTab.GROUPS -> {
                            GroupsTabContent(
                                host = host,
                                id = id,
                                isOwnProfile = isOwnProfile,
                                isConnected = isConnected,
                                publicGroups = publicGroups,
                                loadingLabel = loadingLabel,
                            )
                        }

                        ProfileTab.PICKS -> {
                            PicksTabContent(
                                host = host,
                                id = id,
                                isOwnProfile = isOwnProfile,
                                currentRegion = currentRegion,
                                picksLoadFailedMsg = picksLoadFailedMsg,
                                onDismiss = dismissDialog,
                            )
                        }

                        ProfileTab.CLASSIFIEDS -> {
                            ClassifiedsTabContent(
                                host = host,
                                id = id,
                                isOwnProfile = isOwnProfile,
                                currentRegion = currentRegion,
                                classifiedsLoadFailedMsg = classifiedsLoadFailedMsg,
                                onDismiss = dismissDialog,
                            )
                        }

                        ProfileTab.NOTES -> {
                            NotesTabContent(
                                host = host,
                                id = id,
                                notesLoadFailedMsg = notesLoadFailedMsg,
                            )
                        }
                    }
                },
            )
        }

        if (showEditDisplayName) {
            EditDisplayNameDialog(
                host = host,
                currentAvatarName = avatarNameEntry,
                onUpdated = { updatedName ->
                    showEditDisplayName = false
                    setStatus(context.getString(FeatureSocialR.string.social_profile_display_name_updated, updatedName))
                },
                onDismiss = { showEditDisplayName = false },
            )
        }

        activeTexturePickerSlot?.let { slot ->
            InventoryTexturePickerDialog(
                host = host,
                slot = slot,
                onSelectTexture = { selectedUuid ->
                    val value = selectedUuid?.toString().orEmpty()
                    if (slot == ProfilePortraitSlot.SECOND_LIFE) {
                        editImageId = value
                        slImageUuidError = null
                    } else {
                        editFlImageId = value
                        flImageUuidError = null
                    }
                    activeTexturePickerSlot = null
                },
                onDismiss = { activeTexturePickerSlot = null },
            )
        }

        inspectedGroup?.let { group ->
            ProfileGroupInspectorDialog(
                host = host,
                group = group,
                onDismiss = { inspectedGroup = null },
            )
        }

        if (showGroupInviteDialog && !isOwnProfile) {
            InviteResidentToGroupDialog(
                host = host,
                inviteeId = id,
                inviteeName = resolvedTitle,
                onInvited = { message ->
                    showGroupInviteDialog = false
                    setStatus(message)
                },
                onError = { message ->
                    showGroupInviteDialog = false
                    setStatus(message, isError = true)
                },
                onDismiss = { showGroupInviteDialog = false },
            )
        }

        pendingTeleportPrompt?.let { prompt ->
            HostTeleportMessageDialog(
                host = host,
                prompt = prompt,
                onConfirm = { msg ->
                    pendingTeleportPrompt = null
                    val res = runCatching {
                        when (prompt.mode) {
                            TeleportMessageMode.OFFER -> host.session.offerTeleport(prompt.targetId, msg)
                            TeleportMessageMode.REQUEST -> host.session.requestTeleport(prompt.targetId, msg)
                        }
                    }
                    if (res.isSuccess) {
                        val successRes = when (prompt.mode) {
                            TeleportMessageMode.OFFER -> ViewerResourceBridge.stringResByName("social_profile_status_sent_tp_offer", "Sent teleport offer to %1\$s.")
                            TeleportMessageMode.REQUEST -> ViewerResourceBridge.stringResByName("social_profile_request_tp_sent", "Sent teleport request to %1\$s.")
                        }
                        setStatus(context.getString(successRes, resolvedTitle))
                    } else {
                        val err = res.exceptionOrNull()
                        if (err is CancellationException) throw err
                        val fallbackRes = when (prompt.mode) {
                            TeleportMessageMode.OFFER -> ViewerResourceBridge.stringResByName("social_profile_error_send_tp_offer", "Could not send teleport offer.")
                            TeleportMessageMode.REQUEST -> ViewerResourceBridge.stringResByName("social_profile_request_tp_failed", "Could not send teleport request.")
                        }
                        setStatus(
                            err?.toUserFacingError(context, fallbackResId = fallbackRes) ?: context.getString(fallbackRes),
                            isError = true,
                        )
                    }
                },
                onDismiss = { pendingTeleportPrompt = null },
            )
        }

        if (showFriendControlsDialog && !isOwnProfile && friendRecord != null) {
            ProfileFriendControlsDialog(
                host = host,
                friend = friendRecord,
                residentName = resolvedTitle,
                isConnected = isConnected,
                onStatus = { message, isError -> setStatus(message, isError = isError) },
                onFriendRemoved = { message ->
                    showFriendControlsDialog = false
                    setStatus(message)
                },
                onDismiss = { showFriendControlsDialog = false },
            )
        }

        if (showDiscardConfirm) {
            ConfirmDiscardChangesDialog(
                onDiscard = {
                    showDiscardConfirm = false
                    dismissDialog()
                },
                onKeepEditing = { showDiscardConfirm = false },
                discardTestTag = "profile_discard_confirm",
                keepEditingTestTag = "profile_discard_keep_editing",
            )
        }

        pendingDeletePick?.let { pk ->
            val pickLabel = pk.name.trim().ifBlank { stringResource(ViewerResourceBridge.stringResByName("social_profile_untitled_pick", "Untitled Pick")) }
            ConfirmDestructiveDialog(
                title = stringResource(FeatureSocialR.string.social_profile_delete_pick_title),
                message = stringResource(FeatureSocialR.string.social_profile_delete_pick_message, pickLabel),
                confirmLabel = stringResource(FeatureSocialR.string.social_profile_delete_pick_confirm),
                confirmTestTag = "profile_pick_delete_confirm",
                dismissTestTag = "profile_pick_delete_dismiss",
                onConfirm = {
                    pendingDeletePick = null
                    val del = runCatching { host.session.deletePick(pk.pickId) }
                    if (del.isSuccess) {
                        picks = picks.filterNot { it.pickId == pk.pickId }
                        picksState = if (picks.isEmpty()) AsyncLoadState.Empty() else AsyncLoadState.Loaded(picks)
                        if (selectedPick?.pickId == pk.pickId) selectedPick = null
                        setStatus(context.getString(ViewerResourceBridge.stringResByName("social_profile_status_deleted_pick", "Deleted pick.")))
                    } else {
                        setStatus(
                            del.toProfileUserFacingError(context, fallbackResId = FeatureSocialR.string.social_profile_error_delete_pick),
                            isError = true,
                        )
                    }
                },
                onDismiss = { pendingDeletePick = null },
            )
        }

        pendingDeleteClassified?.let { ad ->
            ProfileDeleteClassifiedConfirmDialog(
                host = host,
                state = state,
                ad = ad,
                onStatus = { message, isError -> setStatus(message, isError = isError) },
            )
        }
    }
}

@Composable
private fun ProfileExtrasBodyWithQuickActions(
    modifier: Modifier,
    quickActionsContent: @Composable () -> Unit,
    bodyContent: @Composable ColumnScope.() -> Unit,
) {
    val density = LocalLinkpointLook.current.densityTokens
    val imeVisible = rememberEffectiveImeVisible()
    val unifiedScroll = LocalCompactChromeUnifiedScroll.current
    val adaptiveTwoColumn = LocalAdaptiveDialogSpec.current.twoColumn
    val isBookPosture = LocalWindowPosture.current.kind == DevicePostureKind.BOOK
    val bodyScrollState = rememberScrollState()
    val actionsScrollState = rememberScrollState()
    BoxWithConstraints(modifier = modifier) {
        val foldQuickActionsIntoBody = shouldFoldProfileQuickActionsIntoBody(
            containerWidth = maxWidth,
            imeVisible = imeVisible,
            unifiedScroll = unifiedScroll,
            effectiveFontScale = currentEffectiveFontScale(),
            isBookPosture = isBookPosture,
        )
        val twoColumn = adaptiveTwoColumn && !unifiedScroll
        MovableTwoPaneContainer(
            useTwoPane = twoColumn,
            layoutKey = Triple(twoColumn, unifiedScroll, foldQuickActionsIntoBody),
            twoPaneModifier = Modifier.fillMaxWidth(),
            stackedModifier = if (!unifiedScroll && foldQuickActionsIntoBody) {
                Modifier
                    .fillMaxWidth()
                    .verticalScroll(bodyScrollState)
            } else {
                Modifier.fillMaxWidth()
            },
            primaryTwoPaneModifier = {
                Modifier
                    .weight(1.35f)
                    .verticalScroll(bodyScrollState)
            },
            secondaryTwoPaneModifier = {
                Modifier
                    .weight(0.65f)
                    .verticalScroll(actionsScrollState)
            },
            primaryStackedModifier = {
                if (unifiedScroll || foldQuickActionsIntoBody) {
                    Modifier.fillMaxWidth()
                } else {
                    Modifier
                        .fillMaxWidth()
                        .weight(1f, fill = false)
                        .verticalScroll(bodyScrollState)
                }
            },
            secondaryStackedModifier = { Modifier.fillMaxWidth() },
            horizontalArrangement = Arrangement.spacedBy(density.sectionSpacing),
            verticalArrangement = Arrangement.spacedBy(density.listSpacing),
            primaryContent = { paneModifier ->
                Column(
                    modifier = paneModifier.testTag("profile_tab_content_pane"),
                    verticalArrangement = Arrangement.spacedBy(density.listSpacing),
                ) {
                    bodyContent()
                }
            },
            secondaryContent = { paneModifier ->
                Column(
                    modifier = paneModifier.testTag("profile_actions_pane"),
                ) {
                    quickActionsContent()
                }
            },
        )
    }
}

@Composable
private fun ProfileDeleteClassifiedConfirmDialog(
    host: ViewerHost,
    state: ProfileExtrasDialogState,
    ad: AvatarClassifiedSummary,
    onStatus: (String, Boolean) -> Unit,
) {
    val context = LocalContext.current
    val adLabel = ad.name.trim().ifBlank { stringResource(ViewerResourceBridge.stringResByName("social_profile_untitled_ad", "Untitled Ad")) }
    val loadedFee = state.selectedClassified?.takeIf { it.classifiedId == ad.classifiedId }?.priceForListing
    val confirmMessage = if (loadedFee != null) {
        stringResource(ViewerResourceBridge.stringResByName("social_profile_delete_classified_message_with_fee", "Permanently delete classified \\\"%1\$s\\\" (L\$%2\$d/week)? This removes the listing from your profile and search. Weekly L\$ listing fees are not refunded."), adLabel, loadedFee)
    } else {
        stringResource(ViewerResourceBridge.stringResByName("social_profile_delete_classified_message", "Permanently delete classified \\\"%1\$s\\\"? This removes the listing from your profile and search. Weekly L\$ listing fees are not refunded."), adLabel)
    }
    ConfirmDestructiveDialog(
        title = stringResource(FeatureSocialR.string.social_profile_delete_classified_title),
        message = confirmMessage,
        confirmLabel = stringResource(FeatureSocialR.string.social_profile_delete_classified_confirm),
        confirmTestTag = "profile_classified_delete_confirm",
        dismissTestTag = "profile_classified_delete_dismiss",
        onConfirm = {
            state.pendingDeleteClassified = null
            val del = runCatching { host.session.deleteClassified(ad.classifiedId) }
            if (del.isSuccess) {
                state.classifieds = state.classifieds.filterNot { it.classifiedId == ad.classifiedId }
                state.classifiedsState = if (state.classifieds.isEmpty()) AsyncLoadState.Empty() else AsyncLoadState.Loaded(state.classifieds)
                if (state.selectedClassified?.classifiedId == ad.classifiedId) state.selectedClassified = null
                onStatus(context.getString(ViewerResourceBridge.stringResByName("social_profile_status_deleted_classified", "Deleted classified.")), false)
            } else {
                onStatus(
                    del.toProfileUserFacingError(context, fallbackResId = FeatureSocialR.string.social_profile_error_delete_classified),
                    true,
                )
            }
        },
        onDismiss = { state.pendingDeleteClassified = null },
    )
}
