package app.linkpoint.viewer.ui

import android.content.Intent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AddLocationAlt
import androidx.compose.material.icons.filled.FlightTakeoff
import androidx.compose.material.icons.filled.GroupAdd
import androidx.compose.material.icons.filled.ManageAccounts
import androidx.compose.material.icons.filled.TravelExplore
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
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
import app.linkpoint.core.model.Friend
import app.linkpoint.core.model.RegionInfo
import app.linkpoint.core.net.Messages
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.ContainerTone
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.themedSubtleContainerTint
import app.linkpoint.viewer.ui.components.AdaptiveCardActionBar
import app.linkpoint.viewer.ui.components.AdaptiveCardActionStrategy
import app.linkpoint.viewer.ui.components.AdaptiveCardButtonAction
import app.linkpoint.viewer.ui.components.AsyncLoadState
import app.linkpoint.viewer.ui.components.ConfirmDestructiveDialog
import app.linkpoint.viewer.ui.components.ConfirmDiscardChangesDialog
import app.linkpoint.viewer.ui.components.LinkpointAsyncStateContainer
import app.linkpoint.viewer.ui.components.LinkpointLoadingLayout
import app.linkpoint.viewer.ui.components.LinkpointLoadingPlaceholder
import app.linkpoint.viewer.ui.components.LinkpointStateBlock
import app.linkpoint.viewer.ui.components.SkeletonCardList
import app.linkpoint.viewer.ui.components.SkeletonDetail
import app.linkpoint.viewer.ui.components.StateBlockKind
import app.linkpoint.viewer.ui.components.StateBlockSurface
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedDividerStyle
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedSegmentedOption
import app.linkpoint.viewer.ui.components.ThemedSegmentedSelector
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.audioClickable
import app.linkpoint.viewer.ui.components.linkpointFieldError
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.viewer.ui.components.worldTextInputFocus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.util.UUID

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
private class ProfileExtrasDialogState {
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
    loadingLabel: String = stringResource(R.string.loading_profile),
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
internal fun ProfileExtrasDialog(
    host: ViewerHost,
    id: UUID,
    name: String,
    loadingLabel: String = stringResource(R.string.loading_profile),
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
        val profileLoadFailedMsg = stringResource(R.string.profile_load_failed)
        val picksLoadFailedMsg = stringResource(R.string.profile_picks_load_failed)
        val classifiedsLoadFailedMsg = stringResource(R.string.profile_classifieds_load_failed)
        val notesLoadFailedMsg = stringResource(R.string.profile_notes_load_failed)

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

        val residentFallback = stringResource(R.string.social_profile_resident_profile)
        val yourProfileLabel = stringResource(R.string.social_profile_your_resident_profile)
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
                append(stringResource(R.string.presence_status_online))
            }
            if (!isOwnProfile && isBlocked) {
                append(" · ")
                append(stringResource(R.string.social_people_badge_blocked))
            }
        }

        val hasUnsavedChanges = state.hasUnsavedChanges()

        ThemedDialog(
            title = resolvedTitle,
            subtitle = resolvedSubtitle,
            onDismissRequest = dismissDialog,
            canDismiss = !hasUnsavedChanges,
            onDismissBlocked = { showDiscardConfirm = true },
            accentColor = cs.primary,
            maxWidth = 540.dp,
            maxHeight = 660.dp,
            scrollableBody = false,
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
                            text = stringResource(R.string.social_profile_edit_display_name),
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
                Text(
                    text = msg,
                    style = MaterialTheme.typography.labelMedium,
                    color = if (statusIsError) cs.error else cs.primary,
                    modifier = Modifier
                        .linkpointPoliteStatus()
                        .testTag("profile_status_text"),
                )
            }

            val imeVisible = rememberImeVisible()
            // Scrollable body
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            ) {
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
                if (imeVisible) {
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
                }
            }

            if (!imeVisible) {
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
            }
        }

        if (showEditDisplayName) {
            EditDisplayNameDialog(
                host = host,
                currentAvatarName = avatarNameEntry,
                onUpdated = { updatedName ->
                    showEditDisplayName = false
                    setStatus(context.getString(R.string.social_profile_display_name_updated, updatedName))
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
                            TeleportMessageMode.OFFER -> R.string.social_profile_status_sent_tp_offer
                            TeleportMessageMode.REQUEST -> R.string.social_profile_request_tp_sent
                        }
                        setStatus(context.getString(successRes, resolvedTitle))
                    } else {
                        val err = res.exceptionOrNull()
                        if (err is CancellationException) throw err
                        val fallbackRes = when (prompt.mode) {
                            TeleportMessageMode.OFFER -> R.string.social_profile_error_send_tp_offer
                            TeleportMessageMode.REQUEST -> R.string.social_profile_request_tp_failed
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
            val pickLabel = pk.name.trim().ifBlank { stringResource(R.string.social_profile_untitled_pick) }
            ConfirmDestructiveDialog(
                title = stringResource(R.string.social_profile_delete_pick_title),
                message = stringResource(R.string.social_profile_delete_pick_message, pickLabel),
                confirmLabel = stringResource(R.string.social_profile_delete_pick_confirm),
                confirmTestTag = "profile_pick_delete_confirm",
                dismissTestTag = "profile_pick_delete_dismiss",
                onConfirm = {
                    pendingDeletePick = null
                    val del = runCatching { host.session.deletePick(pk.pickId) }
                    if (del.isSuccess) {
                        picks = picks.filterNot { it.pickId == pk.pickId }
                        picksState = if (picks.isEmpty()) AsyncLoadState.Empty() else AsyncLoadState.Loaded(picks)
                        if (selectedPick?.pickId == pk.pickId) selectedPick = null
                        setStatus(context.getString(R.string.social_profile_status_deleted_pick))
                    } else {
                        setStatus(
                            del.toProfileUserFacingError(context, fallbackResId = R.string.social_profile_error_delete_pick),
                            isError = true,
                        )
                    }
                },
                onDismiss = { pendingDeletePick = null },
            )
        }

        pendingDeleteClassified?.let { ad ->
            val adLabel = ad.name.trim().ifBlank { stringResource(R.string.social_profile_untitled_ad) }
            val loadedFee = selectedClassified?.takeIf { it.classifiedId == ad.classifiedId }?.priceForListing
            val confirmMessage = if (loadedFee != null) {
                stringResource(R.string.social_profile_delete_classified_message_with_fee, adLabel, loadedFee)
            } else {
                stringResource(R.string.social_profile_delete_classified_message, adLabel)
            }
            ConfirmDestructiveDialog(
                title = stringResource(R.string.social_profile_delete_classified_title),
                message = confirmMessage,
                confirmLabel = stringResource(R.string.social_profile_delete_classified_confirm),
                confirmTestTag = "profile_classified_delete_confirm",
                dismissTestTag = "profile_classified_delete_dismiss",
                onConfirm = {
                    pendingDeleteClassified = null
                    val del = runCatching { host.session.deleteClassified(ad.classifiedId) }
                    if (del.isSuccess) {
                        classifieds = classifieds.filterNot { it.classifiedId == ad.classifiedId }
                        classifiedsState = if (classifieds.isEmpty()) AsyncLoadState.Empty() else AsyncLoadState.Loaded(classifieds)
                        if (selectedClassified?.classifiedId == ad.classifiedId) selectedClassified = null
                        setStatus(context.getString(R.string.social_profile_status_deleted_classified))
                    } else {
                        setStatus(
                            del.toProfileUserFacingError(context, fallbackResId = R.string.social_profile_error_delete_classified),
                            isError = true,
                        )
                    }
                },
                onDismiss = { pendingDeleteClassified = null },
            )
        }
    }
}

@Composable
private fun ProfileExtrasDialogState.AboutTabContent(
    host: ViewerHost,
    id: UUID,
    isOwnProfile: Boolean,
    resolvedTitle: String,
    knownNames: Map<UUID, String>,
    loadingLabel: String,
    profileLoadFailedMsg: String,
) {
    val context = LocalContext.current
    val cs = MaterialTheme.colorScheme
    LinkpointAsyncStateContainer(
        state = profileState,
        modifier = Modifier.fillMaxWidth(),
        loadingLabel = loadingLabel,
        loadingLayout = LinkpointLoadingLayout.Block,
        loadingPlaceholder = LinkpointLoadingPlaceholder.Detail,
        errorMessage = profileLoadFailedMsg,
        onRetry = { profileLoadAttempt++ },
        testTagPrefix = "profile_about",
    ) { loadedProfile ->
        val p: AvatarProfile? = loadedProfile
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            ProfileAboutHeader(
                host = host,
                profile = p,
                resolvedTitle = resolvedTitle,
                partnerName = p?.partnerId?.let { pid ->
                    knownNames[pid] ?: host.session.knownName(pid) ?: pid.toString()
                },
                residentId = id,
                onStatus = { message, isError -> setStatus(message, isError) },
            )

            if (!editingBio) {
                ThemedSectionTitle(stringResource(R.string.social_profile_portrait_second_life))
                val noBioLabel = stringResource(R.string.social_profile_no_biography)
                Text(
                    text = p?.about?.ifBlank { noBioLabel } ?: noBioLabel,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                )
                if (!p?.flAbout.isNullOrBlank() || p?.flImageId != null) {
                    ThemedSectionTitle(stringResource(R.string.social_profile_portrait_first_life))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                        verticalAlignment = Alignment.Top,
                    ) {
                        if (p.flImageId != null) {
                            ProfileTexturePreview(
                                host = host,
                                textureId = p.flImageId,
                                contentDescription = stringResource(R.string.social_profile_extras_first_life_photo_cd),
                                isAvatarPortrait = true,
                                previewSize = 64.dp,
                                modifier = Modifier
                                    .size(64.dp)
                                    .testTag("profile_fl_portrait"),
                            )
                        }
                        Text(
                            text = p.flAbout.ifBlank { "—" },
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
                p?.profileUrl?.takeIf { it.isNotBlank() }?.let { rawUrl ->
                    val safeWebUri = parseSafeHttpUri(rawUrl)
                    if (safeWebUri != null) {
                        ThemedButton(
                            onClick = { val _ = runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, safeWebUri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } },
                            contentPadding = PaddingValues(horizontal = LocalLinkpointDensity.current.microSpacing, vertical = 2.dp),
                            modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                            variant = ThemedButtonVariant.TEXT,
                        ) {
                            Icon(LinkpointIcons.Action.OpenExternal, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(LocalLinkpointDensity.current.compactSpacing))
                            Text(rawUrl, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    } else {
                        Text(stringResource(R.string.social_profile_extras_web, rawUrl), style = MaterialTheme.typography.labelSmall, color = cs.primary)
                    }
                }
                if (!isOwnProfile) {
                    ResidentIdentityLinksAndNotesSection(host = host, residentId = id, residentDisplayName = resolvedTitle, onOpenAltProfile = host::openProfile)
                }
                if (isOwnProfile) {
                    ThemedSurface(
                        role = ThemedSurfaceRole.CARD,
                        containerColor = cs.surfaceContainerLow,
                        borderColor = cs.outlineVariant,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("profile_portraits_card"),
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(LocalLinkpointDensity.current.cardPadding),
                            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = stringResource(R.string.social_profile_portraits_title),
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                )
                                ThemedButton(
                                    onClick = {
                                        editAbout = p?.about ?: editAbout
                                        editFlAbout = p?.flAbout ?: editFlAbout
                                        editUrl = p?.profileUrl ?: editUrl
                                        editImageId = p?.imageId?.toString().orEmpty()
                                        editFlImageId = p?.flImageId?.toString().orEmpty()
                                        if (p != null) {
                                            editAllowPublish = (p.flags and ProfileFlagBits.ALLOW_PUBLISH) != 0L
                                            editMaturePublish = (p.flags and ProfileFlagBits.MATURE_PUBLISH) != 0L
                                        }
                                        editingBio = true
                                        activeTexturePickerSlot = ProfilePortraitSlot.SECOND_LIFE
                                    },
                                    variant = ThemedButtonVariant.TONAL,
                                    contentPadding = PaddingValues(horizontal = LocalLinkpointDensity.current.screenPadding, vertical = LocalLinkpointDensity.current.compactSpacing),
                                    modifier = Modifier
                                        .defaultMinSize(minHeight = 48.dp)
                                        .testTag("profile_portraits_quick_pick_btn"),
                                ) {
                                    Icon(LinkpointIcons.Media.PhotoLibrary, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(LocalLinkpointDensity.current.compactSpacing))
                                    Text(stringResource(R.string.social_profile_portrait_pick_from_inventory))
                                }
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                            ) {
                                Column(
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                                ) {
                                    ProfileTexturePreview(
                                        host = host,
                                        textureId = p?.imageId,
                                        contentDescription = stringResource(R.string.social_profile_portrait_second_life),
                                        isAvatarPortrait = true,
                                        previewSize = 64.dp,
                                        modifier = Modifier.size(64.dp),
                                    )
                                    Text(
                                        text = stringResource(R.string.social_profile_portrait_second_life),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = cs.onSurfaceVariant,
                                    )
                                }
                                Column(
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                                ) {
                                    ProfileTexturePreview(
                                        host = host,
                                        textureId = p?.flImageId,
                                        contentDescription = stringResource(R.string.social_profile_portrait_first_life),
                                        isAvatarPortrait = true,
                                        previewSize = 64.dp,
                                        modifier = Modifier.size(64.dp),
                                    )
                                    Text(
                                        text = stringResource(R.string.social_profile_portrait_first_life),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = cs.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    }
                    ThemedButton(
                        onClick = {
                            editAbout = p?.about ?: editAbout
                            editFlAbout = p?.flAbout ?: editFlAbout
                            editUrl = p?.profileUrl ?: editUrl
                            editImageId = p?.imageId?.toString().orEmpty()
                            editFlImageId = p?.flImageId?.toString().orEmpty()
                            if (p != null) {
                                editAllowPublish = (p.flags and ProfileFlagBits.ALLOW_PUBLISH) != 0L
                                editMaturePublish = (p.flags and ProfileFlagBits.MATURE_PUBLISH) != 0L
                            }
                            statusText = null
                            editingBio = true
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("profile_edit_own_btn"),
                        variant = ThemedButtonVariant.OUTLINED,
                    ) {
                        Icon(LinkpointIcons.Action.Edit, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(LocalLinkpointDensity.current.compactSpacing))
                        Text(stringResource(R.string.social_profile_extras_edit_own_profile))
                    }
                }
            } else {
                ThemedTextField(
                    value = editAbout,
                    onValueChange = { editAbout = it.take(511) },
                    label = { Text(stringResource(R.string.social_profile_extras_about_bio_second_life_511, editAbout.length)) },
                    minLines = 3,
                    modifier = Modifier
                        .fillMaxWidth()
                        .worldTextInputFocus(host.worldInput)
                        .testTag("profile_bio_input"),
                )
                ThemedTextField(
                    value = editFlAbout,
                    onValueChange = { editFlAbout = it.take(254) },
                    label = { Text(stringResource(R.string.social_profile_extras_first_life_bio_254, editFlAbout.length)) },
                    minLines = 2,
                    modifier = Modifier
                        .fillMaxWidth()
                        .worldTextInputFocus(host.worldInput)
                        .testTag("profile_fl_bio_input"),
                )
                ThemedTextField(
                    value = editUrl,
                    onValueChange = { editUrl = it.take(254) },
                    label = { Text(stringResource(R.string.social_profile_extras_web_url)) },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .worldTextInputFocus(host.worldInput)
                        .testTag("profile_url_input"),
                )
                ThemedSectionTitle(stringResource(R.string.social_profile_portraits_title))
                val editSlPreviewId = remember(editImageId) { parseOptionalUuid(editImageId).getOrNull() }
                val editFlPreviewId = remember(editFlImageId) { parseOptionalUuid(editFlImageId).getOrNull() }
                ProfilePortraitEditCard(
                    host = host,
                    title = stringResource(R.string.social_profile_portrait_second_life),
                    textureId = editSlPreviewId,
                    pickTag = "profile_pick_sl_portrait_btn",
                    clearTag = "profile_clear_sl_portrait_btn",
                    onPick = { activeTexturePickerSlot = ProfilePortraitSlot.SECOND_LIFE },
                    onClear = {
                        editImageId = ""
                        slImageUuidError = null
                    },
                )
                ProfilePortraitEditCard(
                    host = host,
                    title = stringResource(R.string.social_profile_portrait_first_life),
                    textureId = editFlPreviewId,
                    pickTag = "profile_pick_fl_portrait_btn",
                    clearTag = "profile_clear_fl_portrait_btn",
                    onPick = { activeTexturePickerSlot = ProfilePortraitSlot.FIRST_LIFE },
                    onClear = {
                        editFlImageId = ""
                        flImageUuidError = null
                    },
                )
                ThemedButton(
                    onClick = { showAdvancedUuidFields = !showAdvancedUuidFields },
                    variant = ThemedButtonVariant.TEXT,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("profile_advanced_uuid_toggle"),
                ) {
                    Text(
                        stringResource(
                            if (showAdvancedUuidFields) {
                                R.string.social_profile_portrait_advanced_uuid_hide
                            } else {
                                R.string.social_profile_portrait_advanced_uuid_show
                            },
                        ),
                    )
                }
                if (showAdvancedUuidFields) {
                    ThemedTextField(
                        value = editImageId,
                        onValueChange = {
                            editImageId = it.trim()
                            slImageUuidError = null
                        },
                        label = { Text(stringResource(R.string.social_profile_extras_second_life_portrait_uuid_optional)) },
                        isError = slImageUuidError != null,
                        supportingText = slImageUuidError?.let { err -> { Text(err) } },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .worldTextInputFocus(host.worldInput)
                            .linkpointFieldError(slImageUuidError)
                            .testTag("profile_image_uuid_input"),
                    )
                    ThemedTextField(
                        value = editFlImageId,
                        onValueChange = {
                            editFlImageId = it.trim()
                            flImageUuidError = null
                        },
                        label = { Text(stringResource(R.string.social_profile_extras_first_life_photo_uuid_optional)) },
                        isError = flImageUuidError != null,
                        supportingText = flImageUuidError?.let { err -> { Text(err) } },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .worldTextInputFocus(host.worldInput)
                            .linkpointFieldError(flImageUuidError)
                            .testTag("profile_fl_image_uuid_input"),
                    )
                }
                ThemedSwitchRow(
                    title = stringResource(R.string.social_profile_extras_show_in_search),
                    checked = editAllowPublish,
                    onCheckedChange = { editAllowPublish = it },
                    modifier = Modifier.testTag("profile_allow_publish_switch"),
                )
                val spacing = LocalLinkpointLook.current.densityTokens.listSpacing
                AdaptiveCardActionBar(
                    strategy = AdaptiveCardActionStrategy.STACKED_ROWS,
                    horizontalSpacing = spacing,
                    verticalSpacing = spacing,
                    actions = listOf(
                        AdaptiveCardButtonAction(
                            label = stringResource(R.string.social_profile_extras_save_profile),
                            onClick = {
                                val parsedSlImg = parseOptionalUuid(editImageId).getOrElse {
                                    showAdvancedUuidFields = true
                                    slImageUuidError = context.getString(R.string.social_profile_err_sl_portrait_uuid)
                                    return@AdaptiveCardButtonAction
                                }
                                val parsedFlImg = parseOptionalUuid(editFlImageId).getOrElse {
                                    showAdvancedUuidFields = true
                                    flImageUuidError = context.getString(R.string.social_profile_err_fl_photo_uuid)
                                    return@AdaptiveCardButtonAction
                                }
                                slImageUuidError = null
                                flImageUuidError = null
                                val result = runCatching {
                                    host.session.updateOwnProfile(
                                        about = editAbout,
                                        profileUrl = editUrl,
                                        imageId = parsedSlImg,
                                        flAbout = editFlAbout,
                                        flImageId = parsedFlImg,
                                        allowPublish = editAllowPublish,
                                        maturePublish = editMaturePublish,
                                    )
                                }
                                if (result.isSuccess) {
                                    val updatedFlags = ((p?.flags ?: 0L) and (ProfileFlagBits.ALLOW_PUBLISH or ProfileFlagBits.MATURE_PUBLISH).inv()) or
                                        (if (editAllowPublish) ProfileFlagBits.ALLOW_PUBLISH else 0L) or
                                        (if (editMaturePublish) ProfileFlagBits.MATURE_PUBLISH else 0L)
                                    val updatedProfile = (p ?: AvatarProfile(id, "", "", null, "", 0L)).copy(
                                        about = editAbout,
                                        flAbout = editFlAbout,
                                        profileUrl = editUrl,
                                        imageId = parsedSlImg,
                                        flImageId = parsedFlImg,
                                        flags = updatedFlags,
                                    )
                                    profile = updatedProfile
                                    profileState = AsyncLoadState.Loaded(updatedProfile)
                                    editingBio = false
                                    setStatus(context.getString(R.string.social_profile_status_saved))
                                } else {
                                    setStatus(
                                        result.toProfileUserFacingError(context, fallbackResId = R.string.social_profile_error_save_profile),
                                        isError = true,
                                    )
                                }
                            },
                            testTag = "profile_save_own_btn",
                        ),
                        AdaptiveCardButtonAction(
                            label = stringResource(R.string.social_info_cancel),
                            onClick = {
                                editingBio = false
                                statusText = null
                            },
                            variant = ThemedButtonVariant.TEXT,
                        ),
                    ),
                )
            }
        }
    }
}

@Composable
private fun ProfileExtrasDialogState.GroupsTabContent(
    host: ViewerHost,
    id: UUID,
    isOwnProfile: Boolean,
    isConnected: Boolean,
    publicGroups: List<AvatarGroupEntry>,
    loadingLabel: String,
) {
    val cs = MaterialTheme.colorScheme
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ThemedSectionTitle(
            title = stringResource(R.string.social_profile_groups_header, publicGroups.size),
            modifier = Modifier.weight(1f),
        )
        if (!isOwnProfile && id != Messages.NULL_UUID) {
            ThemedButton(
                enabled = isConnected,
                onClick = { showGroupInviteDialog = true },
                variant = ThemedButtonVariant.TONAL,
                contentPadding = PaddingValues(horizontal = LocalLinkpointDensity.current.screenPadding, vertical = LocalLinkpointDensity.current.compactSpacing),
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("profile_groups_invite_btn"),
            ) {
                Icon(Icons.Filled.GroupAdd, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(LocalLinkpointDensity.current.microSpacing))
                Text(
                    text = stringResource(R.string.social_profile_invite_to_group),
                    style = MaterialTheme.typography.labelMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
    when {
        profileState is AsyncLoadState.Loading && publicGroups.isEmpty() -> SkeletonCardList(
            modifier = Modifier.fillMaxWidth(),
            contentDescription = loadingLabel,
        )

        publicGroups.isEmpty() -> LinkpointStateBlock(
            kind = StateBlockKind.EMPTY,
            surface = StateBlockSurface.INLINE,
            icon = LinkpointIcons.Avatar.NearbyGroup,
            title = stringResource(R.string.social_profile_groups_empty_title),
            message = stringResource(R.string.social_profile_groups_empty),
            scrollable = false,
            modifier = Modifier.fillMaxWidth().testTag("profile_groups_empty"),
        )

        else -> {
            for (group in publicGroups) {
                ThemedSurface(
                    role = ThemedSurfaceRole.CARD,
                    containerColor = cs.surfaceContainerLow,
                    borderColor = cs.outlineVariant,
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 56.dp)
                        .audioClickable(role = Role.Button) {
                            inspectedGroup = group
                        }
                        .testTag("profile_group_item_${group.groupId}"),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = LocalLinkpointDensity.current.screenPadding, vertical = LocalLinkpointDensity.current.menuItemVerticalPadding),
                        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        ProfileTexturePreview(
                            host = host,
                            textureId = group.insigniaId,
                            contentDescription = group.groupName,
                            isAvatarPortrait = false,
                            previewSize = 44.dp,
                            modifier = Modifier.size(44.dp),
                        )
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                        ) {
                            Text(
                                text = group.groupName,
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = stringResource(R.string.social_profile_groups_tap_to_inspect),
                                style = MaterialTheme.typography.labelSmall,
                                color = cs.onSurfaceVariant,
                            )
                        }
                        Icon(
                            imageVector = LinkpointIcons.Nav.ChevronRight,
                            contentDescription = null,
                            tint = cs.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ProfileExtrasDialogState.PicksTabContent(
    host: ViewerHost,
    id: UUID,
    isOwnProfile: Boolean,
    currentRegion: RegionInfo?,
    picksLoadFailedMsg: String,
    onDismiss: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    if (isOwnProfile) {
        ThemedButton(
            onClick = {
                if (showPickForm) {
                    showPickForm = false
                    editingPickId = null
                } else {
                    editingPickId = null
                    val defaultTitle = currentRegion?.name.orEmpty()
                    pickTitleInput = defaultTitle
                    pickDescInput = ""
                    pickUseCurrentLoc = true
                    pickBaselineTitle = defaultTitle
                    pickBaselineDesc = ""
                    pickBaselineUseCurrentLoc = true
                    showPickForm = true
                }
                statusText = null
            },
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 48.dp)
                .testTag("profile_add_pick_toggle"),
            variant = ThemedButtonVariant.OUTLINED,
        ) {
            Icon(Icons.Filled.AddLocationAlt, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(LocalLinkpointDensity.current.compactSpacing))
            Text(
                stringResource(
                    if (showPickForm) {
                        R.string.social_profile_hide_pick_form
                    } else {
                        R.string.social_profile_add_pick_here
                    },
                ),
            )
        }
        if (showPickForm) {
            val isEditingPick = editingPickId != null
            ThemedSectionTitle(
                stringResource(
                    if (isEditingPick) {
                        R.string.social_profile_edit_pick
                    } else {
                        R.string.social_profile_new_pick
                    },
                ),
            )
            ThemedTextField(
                value = pickTitleInput,
                onValueChange = { pickTitleInput = it.take(63) },
                label = { Text(stringResource(R.string.social_profile_extras_pick_title)) },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .worldTextInputFocus(host.worldInput)
                    .testTag("profile_pick_title_input"),
            )
            ThemedTextField(
                value = pickDescInput,
                onValueChange = { pickDescInput = it.take(512) },
                label = { Text(stringResource(R.string.social_profile_extras_description)) },
                minLines = 2,
                modifier = Modifier
                    .fillMaxWidth()
                    .worldTextInputFocus(host.worldInput)
                    .testTag("profile_pick_desc_input"),
            )
            if (isEditingPick) {
                ThemedSwitchRow(
                    title = stringResource(R.string.social_profile_extras_set_current_location),
                    summary = currentRegion?.name?.let {
                        stringResource(R.string.social_profile_current_region, it)
                    },
                    checked = pickUseCurrentLoc,
                    onCheckedChange = { pickUseCurrentLoc = it },
                    modifier = Modifier.testTag("profile_pick_relocate_switch"),
                )
            }
            val pickFormSpacing = LocalLinkpointLook.current.densityTokens.listSpacing
            AdaptiveCardActionBar(
                strategy = AdaptiveCardActionStrategy.STACKED_ROWS,
                horizontalSpacing = pickFormSpacing,
                verticalSpacing = pickFormSpacing,
                actions = listOf(
                    AdaptiveCardButtonAction(
                        label = stringResource(
                            if (isEditingPick) {
                                R.string.social_profile_update_pick
                            } else {
                                R.string.social_profile_save_pick
                            },
                        ),
                        onClick = {
                            val targetPickId = editingPickId ?: UUID.randomUUID()
                            val existing = selectedPick?.takeIf { it.pickId == targetPickId }
                            val preservedPos = if (isEditingPick && !pickUseCurrentLoc && existing != null) {
                                Triple(existing.posGlobalX, existing.posGlobalY, existing.posGlobalZ)
                            } else {
                                null
                            }
                            val result = runCatching {
                                host.session.savePick(
                                    name = pickTitleInput,
                                    description = pickDescInput,
                                    pickId = targetPickId,
                                    posGlobal = preservedPos,
                                    parcelId = if (preservedPos != null) existing?.parcelId else null,
                                    snapshotId = existing?.snapshotId?.takeUnless { it == Messages.NULL_UUID },
                                )
                            }
                            if (result.isSuccess) {
                                val savedId = result.getOrThrow()
                                val title = pickTitleInput.trim().ifBlank {
                                    context.getString(R.string.social_profile_pick_default_name)
                                }
                                picks = if (picks.any { it.pickId == savedId }) {
                                    picks.map { if (it.pickId == savedId) AvatarPickSummary(savedId, title) else it }
                                } else {
                                    picks + AvatarPickSummary(savedId, title)
                                }
                                picksState = if (picks.isEmpty()) AsyncLoadState.Empty() else AsyncLoadState.Loaded(picks)
                                if (existing != null) {
                                    selectedPick = existing.copy(
                                        name = title,
                                        description = pickDescInput.trim(),
                                    )
                                }
                                editingPickId = null
                                pickTitleInput = ""
                                pickDescInput = ""
                                showPickForm = false
                                setStatus(context.getString(if (isEditingPick) R.string.social_profile_status_updated_pick else R.string.social_profile_status_saved_pick))
                            } else {
                                setStatus(
                                    result.toProfileUserFacingError(context, fallbackResId = R.string.social_profile_error_save_pick),
                                    isError = true,
                                )
                            }
                        },
                        testTag = "profile_save_pick_btn",
                    ),
                    AdaptiveCardButtonAction(
                        label = stringResource(R.string.social_info_cancel),
                        onClick = {
                            showPickForm = false
                            editingPickId = null
                        },
                        variant = ThemedButtonVariant.TEXT,
                    ),
                ),
            )
        }
    }

    val untitledPickLabel = stringResource(R.string.social_profile_untitled_pick)
    ProfileSelectableEntryList(
        state = picksState,
        loadingLabel = stringResource(R.string.social_profile_extras_loading_picks),
        emptyMessage = stringResource(R.string.social_profile_extras_no_picks_listed),
        errorMessage = picksLoadFailedMsg,
        testTagPrefix = "profile_picks",
        isOwnProfile = isOwnProfile,
        deleteContentDescription = stringResource(R.string.social_profile_extras_delete_pick_cd),
        isSelected = { selectedPick?.pickId == it.pickId },
        itemLabel = { it.name.ifBlank { untitledPickLabel } },
        itemTestTag = { "profile_pick_item_${it.pickId}" },
        deleteTestTag = { "profile_pick_delete_${it.pickId}" },
        onRetry = { picksLoadAttempt++ },
        onSelect = { pk ->
            scope.launch {
                pickDetailLoading = true
                statusText = null
                val detail = runCatching { host.session.requestPickDetail(id, pk.pickId) }.getOrNull()
                selectedPick = detail
                if (detail == null) {
                    setStatus(
                        context.getString(
                            R.string.social_profile_status_load_item_failed,
                            pk.name.ifBlank {
                                context.getString(R.string.social_profile_pick_fallback_name)
                            },
                        ),
                        isError = true,
                    )
                }
                pickDetailLoading = false
            }
        },
        onDelete = { pk -> pendingDeletePick = pk },
    )

    ProfileLocationDetailPanel(
        host = host,
        isLoading = pickDetailLoading,
        loadingLabel = stringResource(R.string.social_profile_loading_pick_details),
        detail = selectedPick?.let { d ->
            ProfileLocationDetail(
                snapshotId = d.snapshotId,
                name = d.name,
                description = d.description,
                simName = d.simName,
                posGlobalX = d.posGlobalX,
                posGlobalY = d.posGlobalY,
                posGlobalZ = d.posGlobalZ,
            )
        },
        snapshotDefaultLabel = stringResource(R.string.social_profile_extras_pick_default),
        fallbackTitle = stringResource(R.string.social_profile_pick_details),
        isOwnProfile = isOwnProfile,
        editTestTag = "profile_pick_edit_btn",
        teleportTestTag = "profile_pick_teleport",
        teleportLabel = stringResource(R.string.social_profile_extras_teleport_to_pick),
        onEdit = {
            val d = selectedPick ?: return@ProfileLocationDetailPanel
            editingPickId = d.pickId
            pickTitleInput = d.name
            pickDescInput = d.description
            pickUseCurrentLoc = false
            pickBaselineTitle = d.name
            pickBaselineDesc = d.description
            pickBaselineUseCurrentLoc = false
            showPickForm = true
            statusText = null
        },
        onTeleport = { simName, lx, ly, lz ->
            onDismiss()
            host.teleportToLocation(simName, lx, ly, lz)
        },
    )
}

@Composable
private fun ProfileExtrasDialogState.ClassifiedsTabContent(
    host: ViewerHost,
    id: UUID,
    isOwnProfile: Boolean,
    currentRegion: RegionInfo?,
    classifiedsLoadFailedMsg: String,
    onDismiss: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val cs = MaterialTheme.colorScheme
    if (isOwnProfile) {
        ThemedButton(
            onClick = {
                if (showAdForm) {
                    showAdForm = false
                    editingAdId = null
                } else {
                    editingAdId = null
                    adTitleInput = ""
                    adDescInput = ""
                    adFeeInput = "50"
                    adCategory = ClassifiedCategory.SHOPPING
                    adAutoRenew = false
                    adMature = false
                    adUseCurrentLoc = true
                    adBaselineTitle = ""
                    adBaselineDesc = ""
                    adBaselineFee = "50"
                    adBaselineCategory = ClassifiedCategory.SHOPPING
                    adBaselineAutoRenew = false
                    adBaselineMature = false
                    adBaselineUseCurrentLoc = true
                    showAdForm = true
                }
                statusText = null
            },
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 48.dp)
                .testTag("profile_add_classified_toggle"),
            variant = ThemedButtonVariant.OUTLINED,
        ) {
            Text(
                stringResource(
                    if (showAdForm) {
                        R.string.social_profile_hide_ad_form
                    } else {
                        R.string.social_profile_create_classified_ad
                    },
                ),
            )
        }
        if (showAdForm) {
            val isEditingAd = editingAdId != null
            ThemedSectionTitle(
                stringResource(
                    if (isEditingAd) {
                        R.string.social_profile_edit_classified_listing
                    } else {
                        R.string.social_profile_new_classified_listing
                    },
                ),
            )
            ThemedTextField(
                value = adTitleInput,
                onValueChange = { adTitleInput = it.take(63) },
                label = { Text(stringResource(R.string.social_profile_extras_listing_title)) },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .worldTextInputFocus(host.worldInput)
                    .testTag("profile_classified_title_input"),
            )
            ThemedTextField(
                value = adDescInput,
                onValueChange = { adDescInput = it.take(512) },
                label = { Text(stringResource(R.string.social_profile_extras_description)) },
                minLines = 2,
                modifier = Modifier
                    .fillMaxWidth()
                    .worldTextInputFocus(host.worldInput)
                    .testTag("profile_classified_desc_input"),
            )
            ThemedTextField(
                value = adFeeInput,
                onValueChange = { raw ->
                    adFeeInput = raw.filter(Char::isDigit).take(6)
                    adFeeError = null
                },
                label = { Text(stringResource(R.string.social_profile_extras_weekly_listing_fee_l)) },
                isError = adFeeError != null,
                supportingText = adFeeError?.let { err -> { Text(err) } },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier
                    .fillMaxWidth()
                    .worldTextInputFocus(host.worldInput)
                    .linkpointFieldError(adFeeError)
                    .testTag("profile_classified_fee_input"),
            )
            ThemedFlowActionRow(
                modifier = Modifier.selectableGroup(),
                horizontalSpacing = 6.dp,
            ) {
                for (cat in ClassifiedCategory.entries) {
                    ThemedChip(
                        label = stringResource(cat.labelRes),
                        selected = adCategory == cat,
                        role = Role.RadioButton,
                        onClick = { adCategory = cat },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("profile_classified_cat_${cat.name.lowercase()}"),
                    )
                }
            }
            ThemedSwitchRow(
                title = stringResource(R.string.social_profile_extras_auto_renew_weekly),
                checked = adAutoRenew,
                onCheckedChange = { adAutoRenew = it },
                modifier = Modifier.testTag("profile_classified_autorenew_switch"),
            )
            ThemedSwitchRow(
                title = stringResource(R.string.social_profile_extras_mature_listing),
                checked = adMature,
                onCheckedChange = { adMature = it },
                modifier = Modifier.testTag("profile_classified_mature_switch"),
            )
            if (isEditingAd) {
                ThemedSwitchRow(
                    title = stringResource(R.string.social_profile_extras_set_current_location),
                    summary = currentRegion?.name?.let {
                        stringResource(R.string.social_profile_current_region, it)
                    },
                    checked = adUseCurrentLoc,
                    onCheckedChange = { adUseCurrentLoc = it },
                    modifier = Modifier.testTag("profile_classified_relocate_switch"),
                )
            }
            val adFormSpacing = LocalLinkpointLook.current.densityTokens.listSpacing
            AdaptiveCardActionBar(
                strategy = AdaptiveCardActionStrategy.STACKED_ROWS,
                horizontalSpacing = adFormSpacing,
                verticalSpacing = adFormSpacing,
                actions = listOf(
                    AdaptiveCardButtonAction(
                        label = stringResource(
                            if (isEditingAd) {
                                R.string.social_profile_update_classified
                            } else {
                                R.string.social_profile_publish_classified
                            },
                        ),
                        onClick = {
                            val parsedFee = adFeeInput.toIntOrNull()
                            if (parsedFee == null || parsedFee < 0) {
                                adFeeError = context.getString(R.string.social_profile_classified_err_invalid_fee)
                                return@AdaptiveCardButtonAction
                            }
                            adFeeError = null
                            val targetAdId = editingAdId ?: UUID.randomUUID()
                            val existing = selectedClassified?.takeIf { it.classifiedId == targetAdId }
                            val preservedPos = if (isEditingAd && !adUseCurrentLoc && existing != null) {
                                Triple(existing.posGlobalX, existing.posGlobalY, existing.posGlobalZ)
                            } else {
                                null
                            }
                            val flags = (if (adMature) ProfileFlagBits.CLASSIFIED_MATURE else 0) or
                                (if (adAutoRenew) ProfileFlagBits.CLASSIFIED_AUTO_RENEW else 0)
                            val result = runCatching {
                                host.session.saveClassified(
                                    name = adTitleInput,
                                    description = adDescInput,
                                    classifiedId = targetAdId,
                                    priceForListing = parsedFee,
                                    category = adCategory.id.toLong(),
                                    classifiedFlags = flags,
                                    posGlobal = preservedPos,
                                    parcelId = if (preservedPos != null) existing?.parcelId else null,
                                    snapshotId = existing?.snapshotId?.takeUnless { it == Messages.NULL_UUID },
                                )
                            }
                            if (result.isSuccess) {
                                val cid = result.getOrThrow()
                                val title = adTitleInput.trim().ifBlank {
                                    context.getString(R.string.social_profile_classified_ad_default_title)
                                }
                                classifieds = if (classifieds.any { it.classifiedId == cid }) {
                                    classifieds.map { if (it.classifiedId == cid) AvatarClassifiedSummary(cid, title) else it }
                                } else {
                                    classifieds + AvatarClassifiedSummary(cid, title)
                                }
                                classifiedsState = if (classifieds.isEmpty()) AsyncLoadState.Empty() else AsyncLoadState.Loaded(classifieds)
                                if (existing != null) {
                                    selectedClassified = existing.copy(
                                        name = title,
                                        description = adDescInput.trim(),
                                        priceForListing = parsedFee,
                                        category = adCategory.id,
                                        flags = flags,
                                    )
                                }
                                editingAdId = null
                                adTitleInput = ""
                                adDescInput = ""
                                showAdForm = false
                                setStatus(context.getString(if (isEditingAd) R.string.social_profile_status_updated_classified else R.string.social_profile_status_published_classified))
                            } else {
                                setStatus(
                                    result.toProfileUserFacingError(context, fallbackResId = R.string.social_profile_error_publish_classified),
                                    isError = true,
                                )
                            }
                        },
                        testTag = "profile_save_classified_btn",
                    ),
                    AdaptiveCardButtonAction(
                        label = stringResource(R.string.social_info_cancel),
                        onClick = {
                            showAdForm = false
                            editingAdId = null
                        },
                        variant = ThemedButtonVariant.TEXT,
                    ),
                ),
            )
        }
    }

    val untitledAdLabel = stringResource(R.string.social_profile_untitled_ad)
    ProfileSelectableEntryList(
        state = classifiedsState,
        loadingLabel = stringResource(R.string.social_profile_extras_loading_classifieds),
        emptyMessage = stringResource(R.string.social_profile_extras_no_classifieds_listed),
        errorMessage = classifiedsLoadFailedMsg,
        testTagPrefix = "profile_classifieds",
        isOwnProfile = isOwnProfile,
        deleteContentDescription = stringResource(R.string.social_profile_extras_delete_classified_cd),
        isSelected = { selectedClassified?.classifiedId == it.classifiedId },
        itemLabel = { it.name.ifBlank { untitledAdLabel } },
        itemTestTag = { "profile_classified_item_${it.classifiedId}" },
        deleteTestTag = { "profile_classified_delete_${it.classifiedId}" },
        onRetry = { classifiedsLoadAttempt++ },
        onSelect = { ad ->
            scope.launch {
                classifiedDetailLoading = true
                statusText = null
                val detail = runCatching {
                    host.session.requestClassifiedDetail(ad.classifiedId)
                }.getOrNull()
                selectedClassified = detail
                if (detail == null) {
                    setStatus(
                        context.getString(
                            R.string.social_profile_status_load_item_failed,
                            ad.name.ifBlank {
                                context.getString(R.string.social_profile_listing_fallback_name)
                            },
                        ),
                        isError = true,
                    )
                }
                classifiedDetailLoading = false
            }
        },
        onDelete = { ad -> pendingDeleteClassified = ad },
    )

    ProfileLocationDetailPanel(
        host = host,
        isLoading = classifiedDetailLoading,
        loadingLabel = stringResource(R.string.social_profile_loading_listing_details),
        detail = selectedClassified?.let { d ->
            ProfileLocationDetail(
                snapshotId = d.snapshotId,
                name = d.name,
                description = d.description,
                simName = d.simName,
                posGlobalX = d.posGlobalX,
                posGlobalY = d.posGlobalY,
                posGlobalZ = d.posGlobalZ,
            )
        },
        snapshotDefaultLabel = stringResource(R.string.social_profile_extras_classified_default),
        fallbackTitle = stringResource(R.string.social_profile_classified_details),
        isOwnProfile = isOwnProfile,
        editTestTag = "profile_classified_edit_btn",
        teleportTestTag = "profile_classified_teleport",
        teleportLabel = stringResource(R.string.social_profile_extras_teleport_to_listing),
        onEdit = {
            val d = selectedClassified ?: return@ProfileLocationDetailPanel
            editingAdId = d.classifiedId
            adTitleInput = d.name
            adDescInput = d.description
            adFeeInput = d.priceForListing.toString()
            adCategory = ClassifiedCategory.fromId(d.category)
            adAutoRenew = (d.flags and ProfileFlagBits.CLASSIFIED_AUTO_RENEW) != 0
            adMature = (d.flags and ProfileFlagBits.CLASSIFIED_MATURE) != 0
            adUseCurrentLoc = false
            adBaselineTitle = d.name
            adBaselineDesc = d.description
            adBaselineFee = d.priceForListing.toString()
            adBaselineCategory = ClassifiedCategory.fromId(d.category)
            adBaselineAutoRenew = (d.flags and ProfileFlagBits.CLASSIFIED_AUTO_RENEW) != 0
            adBaselineMature = (d.flags and ProfileFlagBits.CLASSIFIED_MATURE) != 0
            adBaselineUseCurrentLoc = false
            showAdForm = true
            statusText = null
        },
        onTeleport = { simName, lx, ly, lz ->
            onDismiss()
            host.teleportToLocation(simName, lx, ly, lz)
        },
        extraMetadata = {
            val d = selectedClassified ?: return@ProfileLocationDetailPanel
            val classifiedMetaBase = stringResource(
                R.string.social_profile_classified_meta_base,
                stringResource(ClassifiedCategory.fromId(d.category).labelRes),
                d.priceForListing,
            )
            val autoRenewSuffix = if ((d.flags and ProfileFlagBits.CLASSIFIED_AUTO_RENEW) != 0) {
                stringResource(R.string.social_profile_classified_auto_renew_suffix)
            } else {
                ""
            }
            val matureSuffix = if ((d.flags and ProfileFlagBits.CLASSIFIED_MATURE) != 0) {
                stringResource(R.string.social_profile_classified_mature_suffix)
            } else {
                ""
            }
            Text(
                buildString {
                    append(classifiedMetaBase)
                    if (d.parcelName.isNotBlank()) append(" · ${d.parcelName}")
                    append(autoRenewSuffix)
                    append(matureSuffix)
                },
                style = MaterialTheme.typography.labelSmall,
                color = cs.onSurfaceVariant,
            )
        },
    )
}

private data class ProfileLocationDetail(
    val snapshotId: UUID,
    val name: String,
    val description: String,
    val simName: String,
    val posGlobalX: Double,
    val posGlobalY: Double,
    val posGlobalZ: Double,
)

@Composable
private fun <T> ProfileSelectableEntryList(
    state: AsyncLoadState<List<T>>,
    loadingLabel: String,
    emptyMessage: String,
    errorMessage: String,
    testTagPrefix: String,
    isOwnProfile: Boolean,
    deleteContentDescription: String,
    isSelected: (T) -> Boolean,
    itemLabel: (T) -> String,
    itemTestTag: (T) -> String,
    deleteTestTag: (T) -> String,
    onRetry: () -> Unit,
    onSelect: (T) -> Unit,
    onDelete: (T) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    LinkpointAsyncStateContainer(
        state = state,
        modifier = Modifier.fillMaxWidth(),
        loadingLabel = loadingLabel,
        loadingLayout = LinkpointLoadingLayout.Block,
        emptyMessage = emptyMessage,
        errorMessage = errorMessage,
        onRetry = onRetry,
        testTagPrefix = testTagPrefix,
    ) { loadedItems ->
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            for (item in loadedItems) {
                ThemedSurface(
                    role = ThemedSurfaceRole.CARD,
                    containerColor = if (isSelected(item)) {
                        cs.themedSubtleContainerTint(ContainerTone.PRIMARY)
                    } else {
                        cs.surfaceContainerLow
                    },
                    borderColor = cs.outlineVariant,
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .audioClickable(role = Role.Button) { onSelect(item) }
                        .testTag(itemTestTag(item)),
                ) {
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = LocalLinkpointDensity.current.screenPadding, vertical = LocalLinkpointDensity.current.rowVerticalPadding),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            itemLabel(item),
                            Modifier.weight(1f),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        if (isOwnProfile) {
                            ThemedIconButton(
                                onClick = { onDelete(item) },
                                modifier = Modifier.testTag(deleteTestTag(item)),
                            ) {
                                Icon(LinkpointIcons.Action.Trash, contentDescription = deleteContentDescription)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ProfileLocationDetailPanel(
    host: ViewerHost,
    isLoading: Boolean,
    loadingLabel: String,
    detail: ProfileLocationDetail?,
    snapshotDefaultLabel: String,
    fallbackTitle: String,
    isOwnProfile: Boolean,
    editTestTag: String,
    teleportTestTag: String,
    teleportLabel: String,
    onEdit: () -> Unit,
    onTeleport: (simName: String, lx: Float, ly: Float, lz: Float) -> Unit,
    extraMetadata: (@Composable () -> Unit)? = null,
) {
    val cs = MaterialTheme.colorScheme
    if (isLoading) {
        SkeletonDetail(
            modifier = Modifier.fillMaxWidth(),
            contentDescription = loadingLabel,
        )
    }
    detail?.let { d ->
        ThemedHorizontalDivider()
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            verticalAlignment = Alignment.Top,
        ) {
            if (d.snapshotId != Messages.NULL_UUID) {
                ProfileTexturePreview(
                    host = host,
                    textureId = d.snapshotId,
                    contentDescription = stringResource(
                        R.string.social_profile_extras_item_snapshot_cd,
                        d.name.ifBlank { snapshotDefaultLabel },
                    ),
                    previewSize = 64.dp,
                    modifier = Modifier.size(64.dp),
                )
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing)) {
                ThemedSectionTitle(
                    d.name.ifBlank { fallbackTitle },
                )
                Text(
                    d.description.ifBlank { stringResource(R.string.social_profile_no_description) },
                    style = MaterialTheme.typography.bodySmall,
                )
                extraMetadata?.invoke()
                if (d.simName.isNotBlank()) {
                    Text(
                        formatGlobalLocation(d.simName, d.posGlobalX, d.posGlobalY, d.posGlobalZ),
                        style = MaterialTheme.typography.labelSmall,
                        color = cs.onSurfaceVariant,
                    )
                }
            }
        }
        val editLabel = stringResource(R.string.social_info_edit)
        val detailSpacing = LocalLinkpointLook.current.densityTokens.listSpacing
        AdaptiveCardActionBar(
            strategy = AdaptiveCardActionStrategy.STACKED_ROWS,
            horizontalSpacing = detailSpacing,
            verticalSpacing = detailSpacing,
            actions = buildList {
                if (isOwnProfile) {
                    add(
                        AdaptiveCardButtonAction(
                            label = editLabel,
                            onClick = onEdit,
                            icon = LinkpointIcons.Action.Edit,
                            variant = ThemedButtonVariant.OUTLINED,
                            testTag = editTestTag,
                        ),
                    )
                }
                if (d.simName.isNotBlank()) {
                    val (lx, ly, lz) = globalToLocalCoords(d.posGlobalX, d.posGlobalY, d.posGlobalZ)
                    add(
                        AdaptiveCardButtonAction(
                            label = teleportLabel,
                            onClick = { onTeleport(d.simName, lx, ly, lz) },
                            icon = Icons.Filled.TravelExplore,
                            testTag = teleportTestTag,
                        ),
                    )
                }
            },
        )
    }
}

@Composable
private fun ProfileExtrasDialogState.NotesTabContent(
    host: ViewerHost,
    id: UUID,
    notesLoadFailedMsg: String,
) {
    val context = LocalContext.current
    LinkpointAsyncStateContainer(
        state = notesState,
        modifier = Modifier.fillMaxWidth(),
        loadingLabel = stringResource(R.string.social_profile_extras_loading_notes),
        loadingLayout = LinkpointLoadingLayout.Block,
        loadingPlaceholder = LinkpointLoadingPlaceholder.Detail,
        errorMessage = notesLoadFailedMsg,
        onRetry = { notesLoadAttempt++ },
        testTagPrefix = "profile_notes",
    ) { _ ->
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            val notesDirty = notes != savedNotes
            ThemedTextField(
                value = notes,
                onValueChange = { notes = it.take(1023) },
                label = { Text(stringResource(R.string.social_profile_extras_private_grid_notes_1023, notes.length)) },
                supportingText = {
                    Text(
                        stringResource(
                            if (notesDirty) {
                                R.string.social_profile_notes_unsaved
                            } else {
                                R.string.social_profile_notes_private_hint
                            },
                        ),
                    )
                },
                minLines = 4,
                modifier = Modifier
                    .fillMaxWidth()
                    .worldTextInputFocus(host.worldInput)
                    .testTag("profile_notes_input"),
            )
            ThemedButton(
                onClick = {
                    val result = runCatching { host.session.updateAvatarNotes(id, notes) }
                    if (result.isSuccess) {
                        savedNotes = notes
                        notesState = AsyncLoadState.Loaded(notes)
                        setStatus(context.getString(R.string.social_profile_status_saved_notes))
                    } else {
                        setStatus(
                            result.toProfileUserFacingError(context, fallbackResId = R.string.social_profile_error_save_notes),
                            isError = true,
                        )
                    }
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("profile_save_notes_btn"),
            ) { Text(stringResource(R.string.social_profile_extras_save_notes)) }
        }
    }
}

@Composable
private fun ProfileExtrasDialogState.QuickActionsBar(
    host: ViewerHost,
    id: UUID,
    isOwnProfile: Boolean,
    showSocialQuickActions: Boolean,
    isConnected: Boolean,
    isBlocked: Boolean,
    friendRecord: Friend?,
    isFriendOfferSent: Boolean,
    resolvedTitle: String,
    onSendIm: (() -> Unit)?,
    onPayResident: (() -> Unit)?,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val cs = MaterialTheme.colorScheme
    // Resident quick actions bar (desktop parity: IM, Pay L$, Offer TP, Add Friend, Block/Unblock)
    ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
    ThemedFlowActionRow {
        if (!isOwnProfile && showSocialQuickActions) {
            onSendIm?.let { imAction ->
                ThemedButton(
                    onClick = imAction,
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("profile_im_btn"),
                    variant = ThemedButtonVariant.OUTLINED,
                ) {
                    Icon(LinkpointIcons.Comms.ChatThread, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(LocalLinkpointDensity.current.microSpacing))
                    Text(stringResource(R.string.social_profile_action_im))
                }
            }
            onPayResident?.let { payAction ->
                ThemedButton(
                    onClick = payAction,
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("profile_pay_btn"),
                    variant = ThemedButtonVariant.OUTLINED,
                ) {
                    Icon(LinkpointIcons.World.PayLinden, contentDescription = null, modifier = Modifier.size(16.dp))
                    Text(stringResource(R.string.social_people_pay_l))
                }
            }
            if (id != Messages.NULL_UUID) {
                ThemedButton(
                    enabled = isConnected,
                    onClick = { host.openInventorySharePicker(id, resolvedTitle) },
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("profile_share_btn"),
                    variant = ThemedButtonVariant.OUTLINED,
                ) {
                    Icon(LinkpointIcons.Action.Share, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(LocalLinkpointDensity.current.microSpacing))
                    Text(stringResource(R.string.inventory_share_action_short))
                }
            }
            ThemedButton(
                enabled = isConnected,
                onClick = {
                    pendingTeleportPrompt = PendingTeleportPrompt(
                        targetId = id,
                        recipientName = resolvedTitle,
                        mode = TeleportMessageMode.OFFER,
                        isFriend = friendRecord != null,
                    )
                },
                modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("profile_offer_tp_btn"),
                variant = ThemedButtonVariant.OUTLINED,
            ) {
                Icon(Icons.Filled.FlightTakeoff, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(LocalLinkpointDensity.current.microSpacing))
                Text(stringResource(R.string.social_profile_extras_offer_tp))
            }
            ThemedButton(
                enabled = isConnected,
                onClick = {
                    pendingTeleportPrompt = PendingTeleportPrompt(
                        targetId = id,
                        recipientName = resolvedTitle,
                        mode = TeleportMessageMode.REQUEST,
                        isFriend = friendRecord != null,
                    )
                },
                modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("profile_request_tp_btn"),
                variant = ThemedButtonVariant.OUTLINED,
            ) {
                Icon(LinkpointIcons.Comms.Send, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(LocalLinkpointDensity.current.microSpacing))
                Text(stringResource(R.string.social_profile_request_tp))
            }
            if (id != Messages.NULL_UUID) {
                ThemedButton(
                    enabled = isConnected,
                    onClick = { showGroupInviteDialog = true },
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("profile_invite_group_btn"),
                    variant = ThemedButtonVariant.OUTLINED,
                ) {
                    Icon(Icons.Filled.GroupAdd, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(LocalLinkpointDensity.current.microSpacing))
                    Text(stringResource(R.string.social_profile_invite_to_group))
                }
            }
            if (friendRecord == null) {
                ProfileAddFriendActionButton(
                    host = host,
                    id = id,
                    isConnected = isConnected,
                    isFriendOfferSent = isFriendOfferSent,
                    resolvedTitle = resolvedTitle,
                    setStatus = { msg, err -> setStatus(msg, isError = err) },
                )
            } else {
                ThemedButton(
                    enabled = isConnected && canLocateFriendOnMap(friendRecord, host.session.selfId),
                    onClick = {
                        onDismiss()
                        host.locateFriendOnMap(friendRecord.id)
                    },
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("profile_find_on_map_btn"),
                    variant = ThemedButtonVariant.OUTLINED,
                ) {
                    Icon(LinkpointIcons.World.TargetCrosshair, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(LocalLinkpointDensity.current.microSpacing))
                    Text(stringResource(R.string.social_profile_find_on_map))
                }
                ThemedButton(
                    onClick = { showFriendControlsDialog = true },
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("profile_friend_controls_btn"),
                    variant = ThemedButtonVariant.OUTLINED,
                ) {
                    Icon(Icons.Filled.ManageAccounts, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(LocalLinkpointDensity.current.microSpacing))
                    Text(stringResource(R.string.social_profile_friend_controls))
                }
            }
            ThemedButton(
                enabled = isConnected,
                onClick = {
                    val res = runCatching {
                        if (isBlocked) {
                            host.session.unmuteEntity(id, resolvedTitle)
                        } else {
                            host.session.muteEntity(id, resolvedTitle, isObject = false)
                        }
                    }
                    if (res.isSuccess) {
                        setStatus(
                            context.getString(
                                if (isBlocked) {
                                    R.string.social_profile_status_unblocked_resident
                                } else {
                                    R.string.social_profile_status_blocked_resident
                                },
                                resolvedTitle,
                            ),
                        )
                    } else {
                        setStatus(
                            res.toProfileUserFacingError(context, fallbackResId = R.string.social_profile_error_update_block_status),
                            isError = true,
                        )
                    }
                },
                modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("profile_block_btn"),
                variant = ThemedButtonVariant.OUTLINED,
            ) {
                Icon(LinkpointIcons.Action.BlockBan, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(LocalLinkpointDensity.current.microSpacing))
                Text(
                    stringResource(
                        if (isBlocked) {
                            R.string.chat_action_unblock
                        } else {
                            R.string.shell_more_block
                        },
                    ),
                )
            }
            ThemedButton(
                onClick = {
                    host.openAbuseReport(
                        ViewerHost.AbuseReportTarget(
                            abuserId = id,
                            abuserName = resolvedTitle,
                        ),
                    )
                },
                modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("profile_report_abuse_btn"),
                variant = ThemedButtonVariant.OUTLINED,
            ) {
                Icon(LinkpointIcons.Status.ReportAbuse, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(LocalLinkpointDensity.current.microSpacing))
                Text(stringResource(R.string.report_abuse_title))
            }
        }
        ThemedButton(
            onClick = onDismiss,
            modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("profile_close_btn"),
            variant = ThemedButtonVariant.TEXT,
        ) { Text(stringResource(R.string.social_info_close)) }
    }
}

@Composable
private fun ProfilePortraitEditCard(
    host: ViewerHost,
    title: String,
    textureId: UUID?,
    pickTag: String,
    clearTag: String,
    onPick: () -> Unit,
    onClear: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    ThemedSurface(
        role = ThemedSurfaceRole.CARD,
        containerColor = cs.surfaceContainerLow,
        borderColor = cs.outlineVariant,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(LocalLinkpointDensity.current.listSpacing),
            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ProfileTexturePreview(
                host = host,
                textureId = textureId,
                contentDescription = title,
                isAvatarPortrait = true,
                previewSize = 64.dp,
                modifier = Modifier.size(64.dp),
            )
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Medium,
                )
                if (textureId == null) {
                    Text(
                        text = stringResource(R.string.social_profile_portrait_not_set),
                        style = MaterialTheme.typography.labelSmall,
                        color = cs.onSurfaceVariant,
                    )
                }
                ThemedFlowActionRow(
                    horizontalSpacing = LocalLinkpointLook.current.densityTokens.listSpacing,
                    verticalSpacing = LocalLinkpointLook.current.densityTokens.listSpacing,
                    itemVerticalAlignment = Alignment.CenterVertically,
                ) {
                    ThemedButton(
                        onClick = onPick,
                        variant = ThemedButtonVariant.TONAL,
                        contentPadding = PaddingValues(horizontal = LocalLinkpointDensity.current.screenPadding, vertical = LocalLinkpointDensity.current.compactSpacing),
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag(pickTag),
                    ) {
                        Text(
                            text = stringResource(R.string.social_profile_portrait_change),
                            style = MaterialTheme.typography.labelMedium,
                        )
                    }
                    if (textureId != null) {
                        ThemedButton(
                            onClick = onClear,
                            variant = ThemedButtonVariant.TEXT,
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag(clearTag),
                        ) {
                            Text(
                                text = stringResource(R.string.social_profile_portrait_clear),
                                style = MaterialTheme.typography.labelMedium,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ProfileAboutHeader(
    host: ViewerHost,
    profile: AvatarProfile?,
    resolvedTitle: String,
    partnerName: String?,
    residentId: UUID,
    onStatus: (String, Boolean) -> Unit,
) {
    val context = LocalContext.current
    val cs = MaterialTheme.colorScheme
    val p = profile
    // Portrait & metadata header
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        verticalAlignment = Alignment.Top,
    ) {
        ProfileTexturePreview(
            host = host,
            textureId = p?.imageId,
            contentDescription = stringResource(R.string.social_profile_extras_picture_cd, resolvedTitle),
            isAvatarPortrait = true,
            previewSize = 88.dp,
            modifier = Modifier
                .size(88.dp)
                .testTag("profile_sl_portrait"),
        )
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
        ) {
            Text(
                text = stringResource(R.string.social_profile_extras_born, p?.bornOn?.takeIf { it.isNotBlank() } ?: "—"),
                style = MaterialTheme.typography.labelMedium,
                color = cs.onSurfaceVariant,
            )
            p?.partnerId?.let { pid ->
                val pName = partnerName ?: pid.toString()
                ThemedButton(
                    onClick = { host.openProfile(pid, pName) },
                    contentPadding = PaddingValues(horizontal = LocalLinkpointDensity.current.microSpacing, vertical = 0.dp),
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("profile_partner_btn"),
                    variant = ThemedButtonVariant.TEXT,
                ) {
                    Text(
                        stringResource(R.string.social_profile_extras_partner, pName),
                        style = MaterialTheme.typography.labelMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (p != null) {
                val published = (p.flags and ProfileFlagBits.ALLOW_PUBLISH) != 0L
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
                )
            }
            ThemedButton(
                onClick = {
                    if (
                        copyTextToClipboard(
                            context,
                            context.getString(R.string.social_profile_resident_uuid_clip_label),
                            residentId.toString(),
                        )
                    ) {
                        onStatus(context.getString(R.string.social_profile_status_copied_uuid), false)
                    } else {
                        onStatus(context.getString(R.string.social_profile_status_clipboard_unavailable), true)
                    }
                },
                contentPadding = PaddingValues(horizontal = LocalLinkpointDensity.current.microSpacing, vertical = 0.dp),
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("profile_copy_uuid_btn"),
                variant = ThemedButtonVariant.TEXT,
            ) {
                Icon(LinkpointIcons.Action.Copy, contentDescription = null, modifier = Modifier.size(14.dp))
                Spacer(Modifier.width(LocalLinkpointDensity.current.microSpacing))
                Text(stringResource(R.string.social_profile_extras_copy_uuid), style = MaterialTheme.typography.labelSmall)
            }
        }
    }
}

@Composable
private fun ProfileExtrasTabBar(
    selectedTab: ProfileTab,
    scopedTabs: Set<ProfileTab>? = null,
    onSelectTab: (ProfileTab) -> Unit,
) {
    val options = listOf(
        Triple(ProfileTab.ABOUT, LinkpointIcons.Avatar.Profile, "profile_tab_about"),
        Triple(ProfileTab.GROUPS, LinkpointIcons.Avatar.NearbyGroup, "profile_tab_groups"),
        Triple(ProfileTab.PICKS, LinkpointIcons.Action.Favorite, "profile_tab_picks"),
        Triple(ProfileTab.CLASSIFIEDS, LinkpointIcons.Comms.GroupNotice, "profile_tab_classifieds"),
        Triple(ProfileTab.NOTES, LinkpointIcons.Action.RenameAnnotate, "profile_tab_notes"),
    ).mapNotNull { (candidateTab, icon, tag) ->
        if (scopedTabs == null || candidateTab in scopedTabs) {
            ThemedSegmentedOption(
                value = candidateTab,
                label = stringResource(candidateTab.labelRes),
                icon = icon,
                testTag = tag,
            )
        } else {
            null
        }
    }
    ThemedSegmentedSelector(
        options = options,
        selectedValue = selectedTab,
        onSelect = onSelectTab,
        compact = true,
        scrollable = options.size > 3,
    )
}
