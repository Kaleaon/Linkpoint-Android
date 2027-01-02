package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.model.AvatarGroupEntry
import app.linkpoint.core.model.AvatarProfile
import app.linkpoint.core.net.Messages
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.AdaptiveCardActionBar
import app.linkpoint.viewer.ui.components.AdaptiveCardActionStrategy
import app.linkpoint.viewer.ui.components.AdaptiveCardButtonAction
import app.linkpoint.viewer.ui.components.AsyncLoadState
import app.linkpoint.viewer.ui.components.LinkpointAsyncStateContainer
import app.linkpoint.viewer.ui.components.LinkpointLoadingLayout
import app.linkpoint.viewer.ui.components.LinkpointLoadingPlaceholder
import app.linkpoint.viewer.ui.components.LinkpointStateBlock
import app.linkpoint.viewer.ui.components.SkeletonCardList
import app.linkpoint.viewer.ui.components.StateBlockKind
import app.linkpoint.viewer.ui.components.StateBlockSurface
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedStatusBadge
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.linkpointFieldError
import app.linkpoint.viewer.ui.components.resolveThemedCardRuleAwareHorizontalPadding
import app.linkpoint.viewer.ui.components.worldTextInputFocus
import java.util.UUID
import app.linkpoint.feature.social.R as FeatureSocialR

@Composable
fun ProfileExtrasDialogState.AboutTabContent(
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
                val onBioLinkClick: (String) -> Unit = { uri ->
                    val _ = host.handleViewerUri(uri, sourceLabel = resolvedTitle)
                }
                val resolveBioAgentName: (UUID) -> String? = { agentId ->
                    knownNames[agentId] ?: host.session.knownName(agentId)
                }
                val resolveBioGroupName: (UUID) -> String? = { gid ->
                    host.session.groups.value.firstOrNull { it.id == gid }?.name
                }
                ThemedSectionTitle(stringResource(FeatureSocialR.string.social_profile_portrait_second_life))
                val noBioLabel = stringResource(FeatureSocialR.string.social_profile_no_biography)
                val aboutText = p?.about.orEmpty()
                if (aboutText.isNotBlank()) {
                    TranslatableTextBlock(
                        contentKey = "profile_about:$id",
                        rawText = aboutText,
                        controller = host.chatTranslationController,
                        textStyle = MaterialTheme.typography.bodyMedium,
                        textColor = cs.onSurface,
                        textModifier = Modifier
                            .semantics { liveRegion = LiveRegionMode.Polite }
                            .testTag("profile_extras_about_text"),
                        onLinkClick = onBioLinkClick,
                        resolveAgentName = resolveBioAgentName,
                        resolveGroupName = resolveBioGroupName,
                    )
                } else {
                    Text(
                        text = noBioLabel,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier
                            .semantics { liveRegion = LiveRegionMode.Polite }
                            .testTag("profile_extras_about_text"),
                    )
                }
                if (!p?.flAbout.isNullOrBlank() || p?.flImageId != null) {
                    ThemedSectionTitle(stringResource(FeatureSocialR.string.social_profile_portrait_first_life))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                        verticalAlignment = Alignment.Top,
                    ) {
                        if (p.flImageId != null) {
                            ProfileTexturePreview(
                                host = host,
                                textureId = p.flImageId,
                                contentDescription = stringResource(FeatureSocialR.string.social_profile_extras_first_life_photo_cd),
                                isAvatarPortrait = true,
                                previewSize = 64.dp,
                                modifier = Modifier
                                    .size(64.dp)
                                    .testTag("profile_fl_portrait"),
                            )
                        }
                        if (p.flAbout.isNotBlank()) {
                            TranslatableTextBlock(
                                contentKey = "profile_fl_about:$id",
                                rawText = p.flAbout,
                                controller = host.chatTranslationController,
                                textStyle = MaterialTheme.typography.bodyMedium,
                                textColor = cs.onSurface,
                                textModifier = Modifier.testTag("profile_extras_fl_about_text"),
                                modifier = Modifier.weight(1f),
                                onLinkClick = onBioLinkClick,
                                resolveAgentName = resolveBioAgentName,
                                resolveGroupName = resolveBioGroupName,
                            )
                        } else {
                            Text(
                                text = "—",
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("profile_extras_fl_about_text"),
                            )
                        }
                    }
                }
                p?.profileUrl?.takeIf { it.isNotBlank() }?.let { rawUrl ->
                    val safeWebUri = parseSafeHttpUri(rawUrl)
                    if (safeWebUri != null) {
                        ThemedButton(
                            onClick = { val _ = ExternalWebLinkDispatcher.openUri(context, safeWebUri, host) },
                            contentPadding = PaddingValues(horizontal = LocalLinkpointDensity.current.microSpacing, vertical = 2.dp),
                            modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                            variant = ThemedButtonVariant.TEXT,
                        ) {
                            Icon(LinkpointIcons.Action.OpenExternal, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(LocalLinkpointDensity.current.compactSpacing))
                            Text(rawUrl, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    } else {
                        Text(stringResource(FeatureSocialR.string.social_profile_extras_web, rawUrl), style = MaterialTheme.typography.labelSmall, color = cs.primary)
                    }
                }
                if (!isOwnProfile) {
                    ResidentIdentityLinksAndNotesSection(host = host, residentId = id, residentDisplayName = resolvedTitle, onOpenAltProfile = host::openProfile)
                }
                if (isOwnProfile) {
                    ThemedCard(
                        containerColor = cs.surfaceContainerLow,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("profile_portraits_card"),
                    ) {
                        val contentCs = MaterialTheme.colorScheme
                        Column(
                            modifier = Modifier
                                .fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                        ) {
                            AdaptiveCompactEntityHeader(
                                title = {
                                    Text(
                                        text = stringResource(FeatureSocialR.string.social_profile_portraits_title),
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                },
                                trailing = {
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
                                        Text(stringResource(FeatureSocialR.string.social_profile_portrait_pick_from_inventory))
                                    }
                                },
                            )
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
                                        contentDescription = stringResource(FeatureSocialR.string.social_profile_portrait_second_life),
                                        isAvatarPortrait = true,
                                        previewSize = 64.dp,
                                        modifier = Modifier.size(64.dp),
                                    )
                                    Text(
                                        text = stringResource(FeatureSocialR.string.social_profile_portrait_second_life),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = contentCs.onSurfaceVariant,
                                    )
                                }
                                Column(
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                                ) {
                                    ProfileTexturePreview(
                                        host = host,
                                        textureId = p?.flImageId,
                                        contentDescription = stringResource(FeatureSocialR.string.social_profile_portrait_first_life),
                                        isAvatarPortrait = true,
                                        previewSize = 64.dp,
                                        modifier = Modifier.size(64.dp),
                                    )
                                    Text(
                                        text = stringResource(FeatureSocialR.string.social_profile_portrait_first_life),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = contentCs.onSurfaceVariant,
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
                        Text(stringResource(FeatureSocialR.string.social_profile_extras_edit_own_profile))
                    }
                }
            } else {
                ThemedTextField(
                    value = editAbout,
                    onValueChange = { editAbout = it.take(511) },
                    label = { Text(stringResource(FeatureSocialR.string.social_profile_extras_about_bio_second_life_511, editAbout.length)) },
                    minLines = 3,
                    modifier = Modifier
                        .fillMaxWidth()
                        .worldTextInputFocus(host.worldInput)
                        .testTag("profile_bio_input"),
                )
                ThemedTextField(
                    value = editFlAbout,
                    onValueChange = { editFlAbout = it.take(254) },
                    label = { Text(stringResource(FeatureSocialR.string.social_profile_extras_first_life_bio_254, editFlAbout.length)) },
                    minLines = 2,
                    modifier = Modifier
                        .fillMaxWidth()
                        .worldTextInputFocus(host.worldInput)
                        .testTag("profile_fl_bio_input"),
                )
                ThemedTextField(
                    value = editUrl,
                    onValueChange = { editUrl = it.take(254) },
                    label = { Text(stringResource(FeatureSocialR.string.social_profile_extras_web_url)) },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .worldTextInputFocus(host.worldInput)
                        .testTag("profile_url_input"),
                )
                ThemedSectionTitle(stringResource(FeatureSocialR.string.social_profile_portraits_title))
                val editSlPreviewId = remember(editImageId) { parseOptionalUuid(editImageId).getOrNull() }
                val editFlPreviewId = remember(editFlImageId) { parseOptionalUuid(editFlImageId).getOrNull() }
                ProfilePortraitEditCard(
                    host = host,
                    title = stringResource(FeatureSocialR.string.social_profile_portrait_second_life),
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
                    title = stringResource(FeatureSocialR.string.social_profile_portrait_first_life),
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
                                FeatureSocialR.string.social_profile_portrait_advanced_uuid_hide
                            } else {
                                FeatureSocialR.string.social_profile_portrait_advanced_uuid_show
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
                        label = { Text(stringResource(FeatureSocialR.string.social_profile_extras_second_life_portrait_uuid_optional)) },
                        isError = slImageUuidError != null,
                        supportingText = slImageUuidError?.let { err -> { Text(err) } },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Ascii,
                            autoCorrectEnabled = false,
                            capitalization = KeyboardCapitalization.None,
                        ),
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
                        label = { Text(stringResource(FeatureSocialR.string.social_profile_extras_first_life_photo_uuid_optional)) },
                        isError = flImageUuidError != null,
                        supportingText = flImageUuidError?.let { err -> { Text(err) } },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Ascii,
                            autoCorrectEnabled = false,
                            capitalization = KeyboardCapitalization.None,
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .worldTextInputFocus(host.worldInput)
                            .linkpointFieldError(flImageUuidError)
                            .testTag("profile_fl_image_uuid_input"),
                    )
                }
                ThemedSwitchRow(
                    title = stringResource(FeatureSocialR.string.social_profile_extras_show_in_search),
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
                            label = stringResource(FeatureSocialR.string.social_profile_extras_save_profile),
                            onClick = {
                                val parsedSlImg = parseOptionalUuid(editImageId).getOrElse {
                                    showAdvancedUuidFields = true
                                    slImageUuidError = context.getString(FeatureSocialR.string.social_profile_err_sl_portrait_uuid)
                                    return@AdaptiveCardButtonAction
                                }
                                val parsedFlImg = parseOptionalUuid(editFlImageId).getOrElse {
                                    showAdvancedUuidFields = true
                                    flImageUuidError = context.getString(FeatureSocialR.string.social_profile_err_fl_photo_uuid)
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
                                    setStatus(context.getString(FeatureSocialR.string.social_profile_status_saved))
                                } else {
                                    setStatus(
                                        result.toProfileUserFacingError(context, fallbackResId = FeatureSocialR.string.social_profile_error_save_profile),
                                        isError = true,
                                    )
                                }
                            },
                            testTag = "profile_save_own_btn",
                        ),
                        AdaptiveCardButtonAction(
                            label = stringResource(FeatureSocialR.string.social_info_cancel),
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
fun ProfileExtrasDialogState.GroupsTabContent(
    host: ViewerHost,
    id: UUID,
    isOwnProfile: Boolean,
    isConnected: Boolean,
    publicGroups: List<AvatarGroupEntry>,
    loadingLabel: String,
) {
    val cs = MaterialTheme.colorScheme
    val sessionGroups by host.session.groups.collectAsStateWithLifecycle()
    val orderedGroups = remember(isOwnProfile, sessionGroups, publicGroups) {
        sortAvatarGroupsWithSharedFirst(
            isOwnProfile = isOwnProfile,
            sessionGroups = sessionGroups,
            publicGroups = publicGroups,
        )
    }
    val sharedBadgeLabel = stringResource(FeatureSocialR.string.social_profile_group_shared_badge)
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ThemedSectionTitle(
            title = stringResource(FeatureSocialR.string.social_profile_groups_header, publicGroups.size),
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
                playInteractionSound = false,
            ) {
                Icon(LinkpointIcons.Avatar.GroupAdd, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(LocalLinkpointDensity.current.microSpacing))
                Text(
                    text = stringResource(FeatureSocialR.string.social_profile_invite_to_group),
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
            title = stringResource(FeatureSocialR.string.social_profile_groups_empty_title),
            message = stringResource(FeatureSocialR.string.social_profile_groups_empty),
            scrollable = false,
            modifier = Modifier.fillMaxWidth().testTag("profile_groups_empty"),
        )

        else -> {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.cardStackSpacing),
            ) {
                for ((group, isShared) in orderedGroups) {
                    ThemedSurface(
                        onClick = { inspectedGroup = group },
                        role = ThemedSurfaceRole.CARD,
                        containerColor = cs.surfaceContainerLow,
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 56.dp)
                            .semantics { role = Role.Button }
                            .testTag("profile_group_item_${group.groupId}"),
                    ) {
                        val contentCs = MaterialTheme.colorScheme
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(
                                    horizontal = resolveThemedCardRuleAwareHorizontalPadding(
                                        look = LocalLinkpointLook.current,
                                        defaultHorizontal = LocalLinkpointDensity.current.screenPadding,
                                    ),
                                    vertical = LocalLinkpointDensity.current.menuItemVerticalPadding,
                                ),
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
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        text = group.groupName,
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.Medium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f, fill = false),
                                    )
                                    if (isShared) {
                                        ThemedStatusBadge(
                                            label = sharedBadgeLabel,
                                            tone = StatusBadgeTone.POSITIVE,
                                            stateDescriptionText = sharedBadgeLabel,
                                            modifier = Modifier.testTag("profile_group_shared_badge_${group.groupId}"),
                                        )
                                    }
                                }
                                Text(
                                    text = stringResource(FeatureSocialR.string.social_profile_groups_tap_to_inspect),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = contentCs.onSurfaceVariant,
                                )
                            }
                            Icon(
                                imageVector = LinkpointIcons.Nav.ChevronRight,
                                contentDescription = null,
                                tint = contentCs.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun ProfileExtrasDialogState.NotesTabContent(
    host: ViewerHost,
    id: UUID,
    notesLoadFailedMsg: String,
) {
    val context = LocalContext.current
    LinkpointAsyncStateContainer(
        state = notesState,
        modifier = Modifier.fillMaxWidth(),
        loadingLabel = stringResource(FeatureSocialR.string.social_profile_extras_loading_notes),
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
                label = { Text(stringResource(FeatureSocialR.string.social_profile_extras_private_grid_notes_1023, notes.length)) },
                supportingText = {
                    Text(
                        stringResource(
                            if (notesDirty) {
                                FeatureSocialR.string.social_profile_notes_unsaved
                            } else {
                                FeatureSocialR.string.social_profile_notes_private_hint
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
                        setStatus(context.getString(FeatureSocialR.string.social_profile_status_saved_notes))
                    } else {
                        setStatus(
                            result.toProfileUserFacingError(context, fallbackResId = FeatureSocialR.string.social_profile_error_save_notes),
                            isError = true,
                        )
                    }
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("profile_save_notes_btn"),
            ) { Text(stringResource(FeatureSocialR.string.social_profile_extras_save_notes)) }
        }
    }
}
