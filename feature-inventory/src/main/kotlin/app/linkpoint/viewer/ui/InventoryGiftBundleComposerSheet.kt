package app.linkpoint.viewer.ui

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.model.GiftBundleDeliveryPhase
import app.linkpoint.core.model.GiftBundleDeliveryProgress
import app.linkpoint.core.model.GiftBundleDeliveryRequest
import app.linkpoint.core.model.GiftBundleDeliveryResult
import app.linkpoint.core.model.GiftBundleRecipient
import app.linkpoint.core.model.GiftBundleStagingFolderDisposition
import app.linkpoint.core.model.InventoryState
import app.linkpoint.viewer.RlvaPrivacyRedactor
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.AdaptiveContentActionRow
import app.linkpoint.viewer.ui.components.AdaptiveSheetArchetype
import app.linkpoint.viewer.ui.components.LinkpointLoadingLayout
import app.linkpoint.viewer.ui.components.LinkpointLoadingState
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.SkinCheckboxIndicator
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedBottomSheet
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.ThemedSearchTextField
import app.linkpoint.viewer.ui.components.ThemedSegmentedOption
import app.linkpoint.viewer.ui.components.ThemedSegmentedSelector
import app.linkpoint.viewer.ui.components.ThemedStatusBadge
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.compactChromeAdaptiveVerticalScroll
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.viewer.ui.components.themedEnabledState
import app.linkpoint.viewer.ui.components.worldTextInputFocus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.UUID
import app.linkpoint.feature.inventory.R as FeatureInventoryR
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

data class GiftBundleRecipientOption(
    val id: UUID,
    val displayName: String,
    val subtitle: String,
    val isOnline: Boolean = false,
)

internal fun formatGiftBundleSuccessSummary(
    ctx: Context,
    folderName: String,
    result: GiftBundleDeliveryResult,
): String {
    val base = ctx.resources.getQuantityString(
        FeatureInventoryR.plurals.inventory_gift_bundle_success_summary,
        result.succeededCount,
        LocaleFormatters.isolateBidi(folderName),
        result.succeededCount,
    )
    val dispositionNote = when (result.stagingFolderDisposition) {
        GiftBundleStagingFolderDisposition.MOVED_TO_TRASH ->
            ctx.getString(FeatureInventoryR.string.inventory_gift_bundle_result_moved_to_trash)

        GiftBundleStagingFolderDisposition.RETAINED_NO_COPY_PROTECTION ->
            ctx.getString(FeatureInventoryR.string.inventory_gift_bundle_result_retained_nocopy)

        GiftBundleStagingFolderDisposition.RETAINED_LOCAL_COPY ->
            ctx.getString(FeatureInventoryR.string.inventory_gift_bundle_result_retained_local_copy)

        GiftBundleStagingFolderDisposition.RETAINED_NO_TRASH ->
            ctx.getString(FeatureInventoryR.string.inventory_gift_bundle_result_retained_no_trash)

        GiftBundleStagingFolderDisposition.RETAINED_ON_FAILURE ->
            result.cleanupError?.takeIf { it.isNotBlank() }
                ?: ctx.getString(FeatureInventoryR.string.inventory_gift_bundle_result_retained_cleanup_failed)
    }
    return "$base $dispositionNote"
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun InventoryGiftBundleComposerSheet(
    targets: List<InventoryTarget>,
    inv: InventoryState,
    host: ViewerHost,
    mutationGate: InventoryMutationGateState,
    onDismiss: () -> Unit,
    onDeliverySuccess: (folderName: String, result: GiftBundleDeliveryResult) -> Unit,
    runMutation: ((label: String, block: suspend () -> Unit) -> Job?)? = null,
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val friends by host.session.friends.collectAsStateWithLifecycle()
    val nearby by host.visibleNearby.collectAsStateWithLifecycle()
    val knownNames by host.session.knownNames.collectAsStateWithLifecycle()
    val gridSearch by host.session.gridSearch.collectAsStateWithLifecycle()
    val rlvaEnabled by host.rlvaEnabled.collectAsStateWithLifecycle()
    val rlvaRestrictions by host.session.rlvaRestrictions.collectAsStateWithLifecycle()
    val wornWearables by host.session.wornWearables.collectAsStateWithLifecycle()
    val wornAttachmentIds by host.session.wornAttachmentIds.collectAsStateWithLifecycle()

    val privacyPolicy = remember(rlvaEnabled, rlvaRestrictions) {
        RlvaPrivacyRedactor.resolve(rlvaEnabled, host.session.rlva)
    }
    val activeWornItemIds = remember(inv, wornWearables, wornAttachmentIds) {
        inv.activeWornItemIds(
            wornWearables = wornWearables,
            wornAttachmentIds = wornAttachmentIds,
        )
    }
    val rlvaAllowsShare = remember(rlvaEnabled, rlvaRestrictions) {
        !rlvaEnabled || host.session.rlva.canShareWithAnyResident()
    }
    val canSelectRecipient = remember(rlvaEnabled, rlvaRestrictions) {
        { recipientId: UUID -> !rlvaEnabled || host.session.rlva.canShare(recipientId) }
    }
    val rlvaShareBlockedLabel = stringResource(FeatureInventoryR.string.core_notice_rlva_share_restricted)

    val preflight = remember(inv, targets, rlvaAllowsShare, activeWornItemIds) {
        InventoryActionLogic.resolveGiftBundlePreflight(
            state = inv,
            targets = targets,
            rlvaAllowsShare = rlvaAllowsShare,
            activeWornItemIds = activeWornItemIds,
        )
    }

    val unloadedFolderIds = preflight.unloadedFolderIds
    val subtreeLoadFailedMsg = stringResource(FeatureInventoryR.string.inventory_share_subtree_load_failed)
    var subtreeLoadInProgress by remember(unloadedFolderIds) { mutableStateOf(false) }
    var subtreeLoadError by remember(unloadedFolderIds) { mutableStateOf<String?>(null) }

    LaunchedEffect(unloadedFolderIds) {
        if (unloadedFolderIds.isNotEmpty() && subtreeLoadError == null) {
            subtreeLoadInProgress = true
            try {
                host.session.fetchInventorySubtreesAsync(unloadedFolderIds)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                subtreeLoadError = e.toUserFacingError(ctx, fallbackMessage = subtreeLoadFailedMsg)
            } finally {
                subtreeLoadInProgress = false
            }
        }
    }

    LaunchedEffect(friends, nearby, privacyPolicy.canShowNames) {
        if (privacyPolicy.hideNames) return@LaunchedEffect
        val unknownIds = buildList {
            friends.forEach { if (it.name.isNullOrBlank()) add(it.id) }
            nearby.forEach { if (it.name.isNullOrBlank()) add(it.id) }
        }
        if (unknownIds.isNotEmpty()) {
            host.session.requestAvatarNames(unknownIds)
        }
    }

    var selectedTab by remember { mutableIntStateOf(0) }
    var searchQuery by remember { mutableStateOf("") }

    LaunchedEffect(selectedTab, searchQuery, privacyPolicy.canShowNames) {
        if (privacyPolicy.hideNames) return@LaunchedEffect
        if (selectedTab == 2) {
            val trimmed = searchQuery.trim()
            if (trimmed.length >= 2 && parseFallbackUuid(trimmed) == null) {
                delay(250)
                host.session.searchPeople(trimmed)
            }
        }
    }

    val query = searchQuery.trim()
    val activeLocaleTags = LocalConfiguration.current.locales.toLanguageTags()
    val activeLocale = LocalConfiguration.current.locales.get(0)
        ?: LocaleFormatters.defaultLocale()
    val friendOnlineLabel = stringResource(FeatureInventoryR.string.inventory_share_friend_status_online)
    val friendOfflineLabel = stringResource(FeatureInventoryR.string.inventory_share_friend_status_offline)

    val friendOptions = remember(
        friends,
        knownNames,
        query,
        host.session.selfId,
        activeLocaleTags,
        activeLocale,
        friendOnlineLabel,
        friendOfflineLabel,
        privacyPolicy,
    ) {
        friends
            .filter { it.id != host.session.selfId }
            .map { f ->
                val rawName = f.name?.takeIf { it.isNotBlank() } ?: knownNames[f.id] ?: "—"
                val name = RlvaPrivacyRedactor.redactResidentName(rawName, privacyPolicy)
                val status = when (f.online) {
                    true -> friendOnlineLabel
                    false -> friendOfflineLabel
                    null -> "—"
                }
                GiftBundleRecipientOption(
                    id = f.id,
                    displayName = name,
                    subtitle = status,
                    isOnline = f.online == true,
                )
            }
            .filter { query.isEmpty() || it.displayName.contains(query, ignoreCase = true) }
            .sortedWith(
                compareByDescending<GiftBundleRecipientOption> { it.isOnline }
                    .thenBy(LocaleFormatters.stringComparator(locale = activeLocale)) { it.displayName }
                    .thenBy { it.id },
            )
    }

    val nearbyOptions = remember(
        nearby,
        knownNames,
        query,
        host.session.selfId,
        activeLocaleTags,
        activeLocale,
        privacyPolicy,
    ) {
        nearby
            .filter { it.id != host.session.selfId }
            .map { n ->
                val rawName = n.name?.takeIf { it.isNotBlank() } ?: knownNames[n.id] ?: "—"
                val name = RlvaPrivacyRedactor.redactResidentName(rawName, privacyPolicy)
                val dist = RlvaPrivacyRedactor.redactDistance(n.distance, privacyPolicy)
                    ?.let { LocaleFormatters.formatDecimal(it, decimals = 0, template = "%s m", locale = activeLocale) }
                    ?: "—"
                GiftBundleRecipientOption(
                    id = n.id,
                    displayName = name,
                    subtitle = dist,
                )
            }
            .filter { query.isEmpty() || it.displayName.contains(query, ignoreCase = true) }
            .sortedWith(
                compareBy<GiftBundleRecipientOption, String>(LocaleFormatters.stringComparator(locale = activeLocale)) { it.displayName }
                    .thenBy { it.id },
            )
    }

    val residentSourceLabels = residentSuggestionSourceLabels()
    val directoryOptions = remember(
        query,
        gridSearch.people,
        nearby,
        friends,
        knownNames,
        host.session.selfId,
        residentSourceLabels,
        privacyPolicy,
    ) {
        if (privacyPolicy.hideNames) {
            emptyList()
        } else {
            buildResidentSuggestions(
                query = query,
                directoryPeople = gridSearch.people,
                nearbyAvatars = nearby,
                friends = friends,
                knownNames = knownNames,
                selfId = host.session.selfId,
                sourceLabels = residentSourceLabels,
            ).take(12).map { suggestion ->
                GiftBundleRecipientOption(
                    id = suggestion.agentId,
                    displayName = suggestion.name,
                    subtitle = suggestion.source,
                )
            }
        }
    }

    val parsedFallbackUuid = remember(searchQuery, host.session.selfId) {
        parseFallbackUuid(searchQuery)?.takeIf { it != host.session.selfId }
    }
    val fallbackUuidOption = remember(parsedFallbackUuid, knownNames, privacyPolicy) {
        parsedFallbackUuid?.let { id ->
            val rawName = knownNames[id] ?: id.toString().take(8)
            GiftBundleRecipientOption(
                id = id,
                displayName = RlvaPrivacyRedactor.redactResidentName(rawName, privacyPolicy),
                subtitle = "UUID",
            )
        }
    }

    val defaultFolderName = if (targets.size == 1) {
        targets.first().name.ifBlank { stringResource(FeatureInventoryR.string.inventory_gift_bundle_folder_name_default) }
    } else {
        stringResource(FeatureInventoryR.string.inventory_gift_bundle_folder_name_default)
    }
    val defaultNotecardTitle = stringResource(FeatureInventoryR.string.inventory_gift_bundle_notecard_title_default)
    val cancelledMessage = stringResource(FeatureInventoryR.string.inventory_gift_bundle_result_cancelled)

    var deliveryJob by remember { mutableStateOf<Job?>(null) }
    var deliveryProgress by remember { mutableStateOf<GiftBundleDeliveryProgress?>(null) }
    var deliveryResult by remember { mutableStateOf<GiftBundleDeliveryResult?>(null) }
    var deliveryCancelledNotice by remember { mutableStateOf<String?>(null) }
    val isDelivering = deliveryJob != null

    DisposableEffect(Unit) {
        onDispose {
            deliveryJob?.cancel()
        }
    }

    val sheetState = rememberModalBottomSheetState(
        skipPartiallyExpanded = true,
        confirmValueChange = { targetValue ->
            deliveryJob == null || targetValue != SheetValue.Hidden
        },
    )

    ThemedBottomSheet(
        onDismissRequest = {
            if (!isDelivering) {
                onDismiss()
            }
        },
        sheetState = sheetState,
        paneTitleText = stringResource(FeatureInventoryR.string.inventory_gift_bundle_title),
        canDismiss = !isDelivering,
        compactHeightScrollAdaptive = true,
        compactBodyHeaderReserve = 200.dp,
        modifier = Modifier.testTag("inventory_gift_bundle_sheet"),
        archetype = AdaptiveSheetArchetype.CONTENT_READER,
    ) {
        InventoryGiftBundleComposerContent(
            preflight = preflight,
            initialFolderName = defaultFolderName,
            initialNotecardTitle = defaultNotecardTitle,
            friendOptions = friendOptions,
            nearbyOptions = nearbyOptions,
            directoryOptions = directoryOptions,
            fallbackUuidOption = fallbackUuidOption,
            selectedTab = selectedTab,
            onSelectTab = { selectedTab = it },
            searchQuery = searchQuery,
            onSearchQueryChange = { searchQuery = it },
            modifier = Modifier.worldTextInputFocus(host.worldInput),
            textInputModifier = Modifier.worldTextInputFocus(host.worldInput),
            isVerifyingSubtrees = subtreeLoadInProgress || (preflight.hasUnloadedSubtree && subtreeLoadError == null),
            subtreeLoadError = subtreeLoadError,
            mutationGate = mutationGate,
            canSelectRecipient = canSelectRecipient,
            recipientBlockedLabel = rlvaShareBlockedLabel,
            isDelivering = isDelivering,
            deliveryProgress = deliveryProgress,
            deliveryResult = deliveryResult,
            deliveryCancelledNotice = deliveryCancelledNotice,
            onCancel = {
                val active = deliveryJob
                if (active != null) {
                    active.cancel()
                    deliveryJob = null
                    deliveryProgress = null
                    deliveryCancelledNotice = cancelledMessage
                } else {
                    onDismiss()
                }
            },
            onSendBundle = { request ->
                if (isDelivering || !mutationGate.canMutate) return@InventoryGiftBundleComposerContent
                val executeDelivery: suspend () -> Unit = {
                    deliveryResult = null
                    deliveryCancelledNotice = null
                    try {
                        val result = host.session.deliverGiftBundleAsync(
                            request = request,
                            onProgress = { progress -> deliveryProgress = progress },
                        )
                        deliveryJob = null
                        deliveryProgress = null
                        if (result.allSucceeded) {
                            onDeliverySuccess(request.folderName, result)
                        } else {
                            deliveryResult = result
                        }
                    } catch (e: CancellationException) {
                        deliveryJob = null
                        deliveryProgress = null
                        deliveryCancelledNotice = cancelledMessage
                        throw e
                    } catch (e: Exception) {
                        deliveryJob = null
                        deliveryProgress = null
                        deliveryResult = GiftBundleDeliveryResult(
                            assemblyError = e.toUserFacingError(
                                ctx,
                                fallbackMessage = ctx.getString(FeatureInventoryR.string.inventory_gift_bundle_result_failed),
                            ),
                        )
                    }
                }
                val launched = if (runMutation != null) {
                    val label = when {
                        targets.size == 1 && targets.first() is InventoryTarget.Item -> "share item"
                        targets.size == 1 && targets.first() is InventoryTarget.Folder -> "share folder"
                        else -> "share gift bundle"
                    }
                    runMutation(label) {
                        executeDelivery()
                    }
                } else {
                    scope.launch {
                        executeDelivery()
                    }
                }
                if (launched != null && launched.isActive) {
                    deliveryJob = launched
                    deliveryResult = null
                    deliveryCancelledNotice = null
                    if (deliveryProgress == null) {
                        deliveryProgress = GiftBundleDeliveryProgress(
                            phase = GiftBundleDeliveryPhase.ASSEMBLING,
                            completedRecipients = 0,
                            totalRecipients = request.recipients.size,
                        )
                    }
                }
            },
        )
    }
}

@Composable
fun InventoryGiftBundleComposerContent(
    preflight: GiftBundlePreflightResult,
    initialFolderName: String,
    initialNotecardTitle: String,
    friendOptions: List<GiftBundleRecipientOption>,
    nearbyOptions: List<GiftBundleRecipientOption>,
    directoryOptions: List<GiftBundleRecipientOption>,
    fallbackUuidOption: GiftBundleRecipientOption?,
    selectedTab: Int,
    onSelectTab: (Int) -> Unit,
    searchQuery: String,
    onSearchQueryChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    textInputModifier: Modifier = Modifier,
    isVerifyingSubtrees: Boolean = false,
    subtreeLoadError: String? = null,
    mutationGate: InventoryMutationGateState = InventoryMutationGateState(),
    canSelectRecipient: ((UUID) -> Boolean)? = null,
    recipientBlockedLabel: String? = null,
    isDelivering: Boolean = false,
    deliveryProgress: GiftBundleDeliveryProgress? = null,
    deliveryResult: GiftBundleDeliveryResult? = null,
    deliveryCancelledNotice: String? = null,
    onCancel: () -> Unit,
    onSendBundle: (GiftBundleDeliveryRequest) -> Unit,
) {
    val entryIdsKey = remember(preflight.entries) { preflight.entries.map { it.target.id } }
    var excludedBlockedIds by remember(entryIdsKey) { mutableStateOf<Set<UUID>>(emptySet()) }
    var includedIds by remember(entryIdsKey) {
        mutableStateOf<Set<UUID>>(
            preflight.entries
                .filter { it.isShareable }
                .mapTo(LinkedHashSet()) { it.target.id },
        )
    }

    // Re-sync includedIds if a previously shareable entry becomes blocked after subtree fetch.
    LaunchedEffect(preflight.entries) {
        val shareableIds = preflight.shareableEntries.mapTo(HashSet()) { it.target.id }
        val pruned = includedIds.intersect(shareableIds)
        if (pruned.size != includedIds.size) {
            includedIds = pruned
        }
    }

    var folderName by remember(initialFolderName) { mutableStateOf(initialFolderName) }
    var attachNotecard by remember { mutableStateOf(false) }
    var notecardTitle by remember(initialNotecardTitle) { mutableStateOf(initialNotecardTitle) }
    var notecardBody by remember { mutableStateOf("") }
    var keepLocalCopy by remember { mutableStateOf(false) }
    var queuedRecipients by remember { mutableStateOf<List<GiftBundleRecipientOption>>(emptyList()) }
    var showNoCopyConfirmDialog by remember { mutableStateOf(false) }

    val visibleEntries = remember(preflight.entries, excludedBlockedIds) {
        preflight.entries.filterNot { it.isBlocked && it.target.id in excludedBlockedIds }
    }
    val visibleBlockedEntries = remember(visibleEntries) {
        visibleEntries.filter { it.isBlocked }
    }
    val includedEntries = remember(preflight.entries, includedIds) {
        preflight.entries.filter { it.isShareable && it.target.id in includedIds }
    }
    val hasIncludedNoCopy = remember(includedEntries) {
        includedEntries.any { it.isNoCopy }
    }
    val recipientLimitReached = hasIncludedNoCopy && queuedRecipients.size >= 1
    val tooManyRecipientsForNoCopy = hasIncludedNoCopy && queuedRecipients.size > 1

    fun toggleRecipient(option: GiftBundleRecipientOption) {
        if (isDelivering) return
        val alreadyQueued = queuedRecipients.any { it.id == option.id }
        if (alreadyQueued) {
            queuedRecipients = queuedRecipients.filterNot { it.id == option.id }
        } else {
            if (canSelectRecipient?.invoke(option.id) == false) return
            if (recipientLimitReached) return
            queuedRecipients = queuedRecipients + option
        }
    }

    fun buildDeliveryRequest(): GiftBundleDeliveryRequest {
        val folderIds = includedEntries.mapNotNull { (it.target as? InventoryTarget.Folder)?.folder?.id }
        val itemIds = includedEntries.mapNotNull { (it.target as? InventoryTarget.Item)?.item?.id }
        return GiftBundleDeliveryRequest(
            folderName = folderName.trim(),
            folderIds = folderIds,
            itemIds = itemIds,
            recipients = queuedRecipients.map { GiftBundleRecipient(agentId = it.id, displayName = it.displayName) },
            notecardTitle = if (attachNotecard) notecardTitle.trim() else null,
            notecardBody = if (attachNotecard) notecardBody else null,
            keepLocalCopy = keepLocalCopy,
        )
    }

    val canSend = mutationGate.canMutate &&
        !isVerifyingSubtrees &&
        !isDelivering &&
        !preflight.rlvaRestricted &&
        subtreeLoadError == null &&
        includedEntries.isNotEmpty() &&
        queuedRecipients.isNotEmpty() &&
        !tooManyRecipientsForNoCopy &&
        folderName.isNotBlank()

    if (showNoCopyConfirmDialog) {
        val singleRecipientName = queuedRecipients.firstOrNull()?.displayName.orEmpty()
        ThemedDialog(
            title = stringResource(FeatureInventoryR.string.inventory_gift_bundle_nocopy_confirm_title),
            onDismissRequest = { showNoCopyConfirmDialog = false },
            modifier = Modifier.testTag("gift_bundle_nocopy_confirm_dialog"),
            confirmButton = {
                ThemedButton(
                    enabled = canSend,
                    onClick = {
                        showNoCopyConfirmDialog = false
                        onSendBundle(buildDeliveryRequest())
                    },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("gift_bundle_nocopy_confirm"),
                ) {
                    Text(stringResource(UiComponentsR.string.inventory_share_nocopy_confirm))
                }
            },
            dismissButton = {
                ThemedButton(
                    onClick = { showNoCopyConfirmDialog = false },
                    variant = ThemedButtonVariant.TEXT,
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                ) {
                    Text(stringResource(UiComponentsR.string.action_cancel))
                }
            },
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing)) {
                Text(
                    text = stringResource(
                        FeatureInventoryR.string.inventory_gift_bundle_nocopy_confirm_body,
                        singleRecipientName,
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                )
                InventoryMutationGateNotice(gateState = mutationGate)
            }
        }
    }

    val activeList = when (selectedTab) {
        0 -> friendOptions
        1 -> nearbyOptions
        else -> directoryOptions
    }
    val density = LocalLinkpointDensity.current
    val look = LocalLinkpointLook.current
    val sectionShape = look.cardShape
    val sectionBorderColor = MaterialTheme.colorScheme.outlineVariant
    val sectionContainerColor = MaterialTheme.colorScheme.surfaceContainerLow

    Column(modifier = Modifier.fillMaxWidth()) {
        // 1. Header Bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = density.controlHorizontalPadding)
                .padding(top = density.microSpacing, bottom = density.cardPadding),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(FeatureInventoryR.string.inventory_gift_bundle_title),
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = pluralStringResource(
                        FeatureInventoryR.plurals.inventory_gift_bundle_items_ready,
                        visibleEntries.size,
                        includedEntries.size,
                        visibleEntries.size,
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.testTag("gift_bundle_items_ready_subtitle"),
                )
            }
            ThemedIconButton(
                onClick = onCancel,
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag("gift_bundle_close"),
            ) {
                Icon(
                    imageVector = LinkpointIcons.Action.Close,
                    contentDescription = stringResource(UiComponentsR.string.action_close),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        if (!mutationGate.isConnected || (!isDelivering && mutationGate.isBusy)) {
            InventoryMutationGateNotice(
                gateState = mutationGate,
                modifier = Modifier.padding(
                    horizontal = density.controlHorizontalPadding,
                    vertical = density.microSpacing,
                ),
            )
        }

        // Scrollable Sheet Content
        val bodyScrollState = rememberScrollState()
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .compactChromeAdaptiveVerticalScroll(
                    columnScope = this,
                    state = bodyScrollState,
                    fill = false,
                )
                .padding(horizontal = density.controlHorizontalPadding, vertical = density.microSpacing),
            verticalArrangement = Arrangement.spacedBy(look.densityTokens.sectionSpacing),
        ) {
            if (isVerifyingSubtrees) {
                LinkpointLoadingState(
                    layout = LinkpointLoadingLayout.Inline,
                    size = 16.dp,
                    label = stringResource(FeatureInventoryR.string.inventory_share_verifying_subfolders),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("gift_bundle_verifying_subtrees")
                        .linkpointPoliteStatus(),
                )
            }

            if (subtreeLoadError != null) {
                ThemedInlineStatusBanner(
                    message = subtreeLoadError,
                    tone = StatusBadgeTone.ERROR,
                    icon = null,
                    modifier = Modifier.testTag("gift_bundle_subtree_error"),
                )
            } else if (preflight.rlvaRestricted) {
                ThemedInlineStatusBanner(
                    message = stringResource(FeatureInventoryR.string.core_notice_rlva_share_restricted),
                    tone = StatusBadgeTone.ERROR,
                    icon = null,
                    modifier = Modifier.testTag("gift_bundle_rlva_blocked"),
                )
            }

            if (deliveryProgress != null) {
                val progressText = when (deliveryProgress.phase) {
                    GiftBundleDeliveryPhase.ASSEMBLING ->
                        stringResource(FeatureInventoryR.string.inventory_gift_bundle_progress_assembling)

                    GiftBundleDeliveryPhase.DELIVERING ->
                        stringResource(
                            FeatureInventoryR.string.inventory_gift_bundle_progress_delivering,
                            deliveryProgress.currentRecipientName.ifBlank { "—" },
                            deliveryProgress.completedRecipients,
                            deliveryProgress.totalRecipients,
                        )

                    GiftBundleDeliveryPhase.CLEANING_UP ->
                        stringResource(FeatureInventoryR.string.inventory_gift_bundle_progress_cleaning)
                }
                LinkpointLoadingState(
                    layout = LinkpointLoadingLayout.Inline,
                    size = 16.dp,
                    label = progressText,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("gift_bundle_delivery_progress")
                        .linkpointPoliteStatus(),
                )
            }

            if (deliveryCancelledNotice != null) {
                ThemedInlineStatusBanner(
                    message = deliveryCancelledNotice,
                    tone = StatusBadgeTone.WARNING,
                    icon = null,
                    modifier = Modifier.testTag("gift_bundle_delivery_cancelled"),
                )
            }

            if (deliveryResult != null && deliveryResult.hasFailures) {
                val summary = if (deliveryResult.succeededCount > 0) {
                    pluralStringResource(
                        FeatureInventoryR.plurals.inventory_gift_bundle_result_partial,
                        deliveryResult.totalRecipients,
                        deliveryResult.succeededCount,
                        deliveryResult.totalRecipients,
                    )
                } else {
                    deliveryResult.assemblyError
                        ?: stringResource(FeatureInventoryR.string.inventory_gift_bundle_result_failed)
                }
                val detailLines = deliveryResult.errors.take(4).joinToString("\n")
                val combined = if (detailLines.isNotBlank() && detailLines != summary) {
                    "$summary\n$detailLines"
                } else {
                    summary
                }
                ThemedInlineStatusBanner(
                    message = combined,
                    tone = StatusBadgeTone.ERROR,
                    icon = null,
                    modifier = Modifier.testTag("gift_bundle_delivery_result"),
                )
            } else if (deliveryResult != null && deliveryResult.allSucceeded) {
                val ctx = LocalContext.current
                ThemedInlineStatusBanner(
                    message = formatGiftBundleSuccessSummary(ctx, folderName, deliveryResult),
                    tone = StatusBadgeTone.POSITIVE,
                    icon = null,
                    modifier = Modifier.testTag("gift_bundle_delivery_success_result"),
                )
            }

            // 2. Section 1: Items & Permissions
            GiftBundleItemsSection(
                visibleEntries = visibleEntries,
                visibleBlockedEntries = visibleBlockedEntries,
                includedIds = includedIds,
                isDelivering = isDelivering,
                sectionShape = sectionShape,
                sectionContainerColor = sectionContainerColor,
                sectionBorderColor = sectionBorderColor,
                onExcludeBlocked = {
                    excludedBlockedIds = excludedBlockedIds + visibleBlockedEntries.map { it.target.id }
                },
                onToggleItem = { entryId, isIncluded ->
                    includedIds = if (isIncluded) {
                        includedIds - entryId
                    } else {
                        includedIds + entryId
                    }
                },
            )

            // 3. Section 2: Gift Package
            GiftBundlePackageSection(
                folderName = folderName,
                onFolderNameChange = { folderName = it.take(63) },
                attachNotecard = attachNotecard,
                onAttachNotecardChange = { attachNotecard = it },
                notecardTitle = notecardTitle,
                onNotecardTitleChange = { notecardTitle = it.take(63) },
                notecardBody = notecardBody,
                onNotecardBodyChange = { notecardBody = it },
                keepLocalCopy = keepLocalCopy,
                onKeepLocalCopyChange = { keepLocalCopy = it },
                hasIncludedNoCopy = hasIncludedNoCopy,
                isDelivering = isDelivering,
                modifier = textInputModifier,
                sectionShape = sectionShape,
                sectionContainerColor = sectionContainerColor,
                sectionBorderColor = sectionBorderColor,
            )

            // 4. Section 3: Recipients
            GiftBundleRecipientsSection(
                queuedRecipients = queuedRecipients,
                hasIncludedNoCopy = hasIncludedNoCopy,
                tooManyRecipientsForNoCopy = tooManyRecipientsForNoCopy,
                recipientLimitReached = recipientLimitReached,
                selectedTab = selectedTab,
                onSelectTab = onSelectTab,
                searchQuery = searchQuery,
                onSearchQueryChange = onSearchQueryChange,
                modifier = modifier,
                fallbackUuidOption = fallbackUuidOption,
                activeList = activeList,
                isDelivering = isDelivering,
                mutationGate = mutationGate,
                canSelectRecipient = canSelectRecipient,
                recipientBlockedLabel = recipientBlockedLabel,
                sectionShape = sectionShape,
                sectionContainerColor = sectionContainerColor,
                sectionBorderColor = sectionBorderColor,
                onToggleRecipient = ::toggleRecipient,
            )
        }

        // 5. Sticky Bottom Action Bar
        ThemedHorizontalDivider()
        ThemedFlowActionRow(
            modifier = Modifier
                .fillMaxWidth()
                .padding(
                    horizontal = density.controlHorizontalPadding,
                    vertical = density.rowVerticalPadding,
                ),
            horizontalSpacing = density.cardPadding,
            verticalSpacing = density.listSpacing,
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            ThemedButton(
                onClick = onCancel,
                variant = ThemedButtonVariant.TEXT,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("gift_bundle_cancel"),
            ) {
                Text(stringResource(UiComponentsR.string.action_cancel))
            }
            ThemedButton(
                onClick = {
                    if (hasIncludedNoCopy) {
                        showNoCopyConfirmDialog = true
                    } else {
                        onSendBundle(buildDeliveryRequest())
                    }
                },
                enabled = canSend,
                variant = ThemedButtonVariant.PRIMARY,
                modifier = Modifier
                    .weight(1f)
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("gift_bundle_send"),
            ) {
                Text(
                    text = if (queuedRecipients.isNotEmpty()) {
                        stringResource(FeatureInventoryR.string.inventory_gift_bundle_send_to_count, queuedRecipients.size)
                    } else {
                        stringResource(FeatureInventoryR.string.inventory_gift_bundle_select_recipients)
                    },
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
fun GiftBundleItemsSection(
    visibleEntries: List<GiftBundlePreflightEntry>,
    visibleBlockedEntries: List<GiftBundlePreflightEntry>,
    includedIds: Set<UUID>,
    isDelivering: Boolean,
    sectionShape: Shape,
    sectionContainerColor: Color,
    sectionBorderColor: Color,
    onExcludeBlocked: () -> Unit,
    onToggleItem: (entryId: UUID, isIncluded: Boolean) -> Unit,
) {
    val density = LocalLinkpointDensity.current
    ThemedSurface(
        role = ThemedSurfaceRole.CARD,
        shape = sectionShape,
        containerColor = sectionContainerColor,
        borderColor = sectionBorderColor,
        contentPadding = density.cardContentPadding,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("gift_bundle_items_section"),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(density.listSpacing)) {
            if (visibleBlockedEntries.isNotEmpty()) {
                AdaptiveContentActionRow(
                    content = {
                        Text(
                            text = stringResource(FeatureInventoryR.string.inventory_gift_bundle_section_items),
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    },
                    actions = {
                        ThemedButton(
                            onClick = onExcludeBlocked,
                            enabled = !isDelivering,
                            variant = ThemedButtonVariant.TEXT,
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("gift_bundle_exclude_blocked"),
                        ) {
                            Text(
                                text = stringResource(
                                    FeatureInventoryR.string.inventory_gift_bundle_exclude_blocked,
                                    visibleBlockedEntries.size,
                                ),
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                    },
                )
            } else {
                Text(
                    text = stringResource(FeatureInventoryR.string.inventory_gift_bundle_section_items),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            visibleEntries.forEachIndexed { index, entry ->
                if (index > 0) {
                    ThemedHorizontalDivider()
                }
                val isIncluded = entry.isShareable && entry.target.id in includedIds
                val rowModifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 52.dp)
                    .themedEnabledState(!entry.isBlocked)
                    .then(
                        if (entry.isShareable && !isDelivering) {
                            Modifier.clickable(role = Role.Checkbox) {
                                onToggleItem(entry.target.id, isIncluded)
                            }
                        } else {
                            Modifier
                        },
                    )
                    .padding(vertical = density.rowVerticalPadding)
                    .testTag("gift_bundle_item_row_${entry.target.id}")

                Row(
                    modifier = rowModifier,
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(density.cardPadding),
                ) {
                    SkinCheckboxIndicator(
                        checked = isIncluded,
                        enabled = entry.isShareable && !isDelivering,
                    )
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(density.microSpacing),
                    ) {
                        Text(
                            text = entry.target.name,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        when (entry.status) {
                            GiftBundlePreflightStatus.COPYABLE_TRANSFERABLE -> {
                                Text(
                                    text = stringResource(FeatureInventoryR.string.inventory_gift_bundle_perm_copy_transfer),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }

                            GiftBundlePreflightStatus.NO_COPY_TRANSFERABLE -> {
                                ThemedStatusBadge(
                                    label = stringResource(FeatureInventoryR.string.inventory_gift_bundle_perm_nocopy_badge),
                                    tone = StatusBadgeTone.WARNING,
                                    surface = sectionContainerColor,
                                    modifier = Modifier.testTag("gift_bundle_nocopy_badge_${entry.target.id}"),
                                )
                            }

                            GiftBundlePreflightStatus.BLOCKED -> {
                                val blockedReason = entry.blockedReason
                                val blockedText = when (blockedReason) {
                                    InventoryShareBlockedReason.NON_TRANSFERABLE_ITEM ->
                                        stringResource(FeatureInventoryR.string.inventory_gift_bundle_perm_blocked_notransfer)

                                    null ->
                                        stringResource(FeatureInventoryR.string.inventory_gift_bundle_perm_blocked_notransfer)

                                    else ->
                                        stringResource(blockedReason.messageResId)
                                }
                                ThemedStatusBadge(
                                    label = blockedText,
                                    tone = StatusBadgeTone.ERROR,
                                    surface = sectionContainerColor,
                                    modifier = Modifier.testTag("gift_bundle_blocked_badge_${entry.target.id}"),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun GiftBundlePackageSection(
    folderName: String,
    onFolderNameChange: (String) -> Unit,
    attachNotecard: Boolean,
    onAttachNotecardChange: (Boolean) -> Unit,
    notecardTitle: String,
    onNotecardTitleChange: (String) -> Unit,
    notecardBody: String,
    onNotecardBodyChange: (String) -> Unit,
    keepLocalCopy: Boolean,
    onKeepLocalCopyChange: (Boolean) -> Unit,
    hasIncludedNoCopy: Boolean,
    isDelivering: Boolean,
    modifier: Modifier,
    sectionShape: Shape,
    sectionContainerColor: Color,
    sectionBorderColor: Color,
) {
    val density = LocalLinkpointDensity.current
    ThemedSurface(
        role = ThemedSurfaceRole.CARD,
        shape = sectionShape,
        containerColor = sectionContainerColor,
        borderColor = sectionBorderColor,
        contentPadding = density.cardContentPadding,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("gift_bundle_package_section"),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(density.cardPadding)) {
            Text(
                text = stringResource(FeatureInventoryR.string.inventory_gift_bundle_section_package),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            ThemedTextField(
                value = folderName,
                onValueChange = onFolderNameChange,
                enabled = !isDelivering,
                singleLine = true,
                label = { Text(stringResource(FeatureInventoryR.string.inventory_gift_bundle_folder_name_label)) },
                modifier = Modifier
                    .fillMaxWidth()
                    .then(modifier)
                    .testTag("gift_bundle_folder_name"),
            )
            ThemedSwitchRow(
                title = stringResource(FeatureInventoryR.string.inventory_gift_bundle_attach_notecard),
                checked = attachNotecard,
                enabled = !isDelivering,
                onCheckedChange = onAttachNotecardChange,
                modifier = Modifier.testTag("gift_bundle_notecard_toggle"),
            )
            if (attachNotecard) {
                ThemedTextField(
                    value = notecardTitle,
                    onValueChange = onNotecardTitleChange,
                    enabled = !isDelivering,
                    singleLine = true,
                    label = { Text(stringResource(FeatureInventoryR.string.inventory_gift_bundle_notecard_title_label)) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .then(modifier)
                        .testTag("gift_bundle_notecard_title"),
                )
                ThemedTextField(
                    value = notecardBody,
                    onValueChange = onNotecardBodyChange,
                    enabled = !isDelivering,
                    minLines = 2,
                    maxLines = 4,
                    placeholder = { Text(stringResource(FeatureInventoryR.string.inventory_gift_bundle_notecard_body_placeholder)) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .then(modifier)
                        .testTag("gift_bundle_notecard_body"),
                )
            }
            ThemedSwitchRow(
                title = stringResource(FeatureInventoryR.string.inventory_gift_bundle_keep_local_copy),
                checked = keepLocalCopy,
                enabled = !isDelivering,
                onCheckedChange = onKeepLocalCopyChange,
                modifier = Modifier.testTag("gift_bundle_keep_local_copy"),
            )
            if (hasIncludedNoCopy) {
                Text(
                    text = stringResource(FeatureInventoryR.string.inventory_gift_bundle_nocopy_staging_kept_note),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.testTag("gift_bundle_nocopy_staging_note"),
                )
            }
        }
    }
}

@Composable
private fun GiftBundleRecipientsSection(
    queuedRecipients: List<GiftBundleRecipientOption>,
    hasIncludedNoCopy: Boolean,
    tooManyRecipientsForNoCopy: Boolean,
    recipientLimitReached: Boolean,
    selectedTab: Int,
    onSelectTab: (Int) -> Unit,
    searchQuery: String,
    onSearchQueryChange: (String) -> Unit,
    modifier: Modifier,
    fallbackUuidOption: GiftBundleRecipientOption?,
    activeList: List<GiftBundleRecipientOption>,
    isDelivering: Boolean,
    mutationGate: InventoryMutationGateState,
    canSelectRecipient: ((UUID) -> Boolean)?,
    recipientBlockedLabel: String?,
    sectionShape: Shape,
    sectionContainerColor: Color,
    sectionBorderColor: Color,
    onToggleRecipient: (GiftBundleRecipientOption) -> Unit,
) {
    val density = LocalLinkpointDensity.current
    val look = LocalLinkpointLook.current
    ThemedSurface(
        role = ThemedSurfaceRole.CARD,
        shape = sectionShape,
        containerColor = sectionContainerColor,
        borderColor = sectionBorderColor,
        contentPadding = density.cardContentPadding,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("gift_bundle_recipients_section"),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(density.cardPadding)) {
            Text(
                text = stringResource(
                    FeatureInventoryR.string.inventory_gift_bundle_section_recipients,
                    queuedRecipients.size,
                ),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.testTag("gift_bundle_recipients_heading"),
            )

            if (hasIncludedNoCopy) {
                ThemedInlineStatusBanner(
                    message = stringResource(
                        if (tooManyRecipientsForNoCopy) {
                            FeatureInventoryR.string.inventory_gift_bundle_nocopy_too_many_recipients
                        } else {
                            FeatureInventoryR.string.inventory_gift_bundle_nocopy_recipient_limit
                        },
                    ),
                    tone = StatusBadgeTone.WARNING,
                    icon = null,
                    modifier = Modifier.testTag("gift_bundle_nocopy_limit_banner"),
                )
            }

            if (queuedRecipients.isNotEmpty()) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
                    verticalArrangement = Arrangement.spacedBy(density.listSpacing),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("gift_bundle_recipient_chips"),
                ) {
                    queuedRecipients.forEach { recipient ->
                        ThemedChip(
                            onClick = { onToggleRecipient(recipient) },
                            selected = true,
                            enabled = !isDelivering,
                            contentDescription = stringResource(
                                FeatureInventoryR.string.inventory_gift_bundle_remove_recipient_cd,
                                recipient.displayName,
                            ),
                            label = {
                                Text(
                                    text = recipient.displayName,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            },
                            trailingContent = {
                                Icon(
                                    imageVector = LinkpointIcons.Action.Close,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp),
                                )
                            },
                            modifier = Modifier.testTag("gift_bundle_recipient_chip_${recipient.id}"),
                        )
                    }
                }
            }

            val shareTabs = listOf(
                ThemedSegmentedOption(
                    value = 0,
                    label = stringResource(FeatureInventoryR.string.inventory_share_tab_friends),
                    testTag = "gift_bundle_tab_friends",
                ),
                ThemedSegmentedOption(
                    value = 1,
                    label = stringResource(UiComponentsR.string.inventory_share_tab_nearby),
                    testTag = "gift_bundle_tab_nearby",
                ),
                ThemedSegmentedOption(
                    value = 2,
                    label = stringResource(FeatureInventoryR.string.inventory_gift_bundle_tab_search_uuid),
                    testTag = "gift_bundle_tab_search",
                ),
            )
            ThemedSegmentedSelector(
                options = shareTabs,
                selectedValue = selectedTab,
                onSelect = onSelectTab,
                scrollable = false,
                wrapContentRows = true,
                compact = true,
            )

            ThemedSearchTextField(
                value = searchQuery,
                onValueChange = onSearchQueryChange,
                enabled = !isDelivering,
                label = {
                    Text(
                        stringResource(
                            if (selectedTab == 2) {
                                FeatureInventoryR.string.inventory_share_directory_placeholder
                            } else {
                                FeatureInventoryR.string.inventory_share_search_placeholder
                            },
                        ),
                    )
                },
                leadingIcon = { Icon(LinkpointIcons.Action.Search, contentDescription = null) },
                trailingIcon = {
                    if (searchQuery.isNotEmpty()) {
                        ThemedIconButton(onClick = { onSearchQueryChange("") }) {
                            Icon(
                                LinkpointIcons.Action.ClearInput,
                                contentDescription = stringResource(FeatureInventoryR.string.inventory_share_clear_search_cd),
                            )
                        }
                    }
                },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .then(modifier)
                    .testTag("gift_bundle_recipient_search"),
            )

            if (selectedTab == 2 && fallbackUuidOption != null) {
                val uuidQueued = queuedRecipients.any { it.id == fallbackUuidOption.id }
                val uuidAllowed = canSelectRecipient?.invoke(fallbackUuidOption.id) != false
                val uuidEnabled = !isDelivering && uuidAllowed && (uuidQueued || !recipientLimitReached)
                ThemedButton(
                    onClick = { onToggleRecipient(fallbackUuidOption) },
                    enabled = uuidEnabled,
                    variant = ThemedButtonVariant.TONAL,
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("gift_bundle_add_uuid"),
                ) {
                    Text(
                        text = "${stringResource(FeatureInventoryR.string.inventory_gift_bundle_add_uuid)}: ${fallbackUuidOption.displayName}",
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            if (activeList.isEmpty()) {
                val trimmedQuery = searchQuery.trim()
                Text(
                    text = stringResource(
                        when (selectedTab) {
                            0 -> FeatureInventoryR.string.inventory_share_empty_friends

                            1 -> FeatureInventoryR.string.inventory_share_empty_nearby

                            else -> if (trimmedQuery.isEmpty()) {
                                FeatureInventoryR.string.inventory_share_empty_search
                            } else {
                                FeatureInventoryR.string.inventory_share_empty_search_no_matches
                            }
                        },
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .padding(vertical = density.cardPadding)
                        .linkpointPoliteStatus(),
                )
            } else {
                Column {
                    activeList.forEachIndexed { index, option ->
                        if (index > 0) {
                            ThemedHorizontalDivider()
                        }
                        val isQueued = queuedRecipients.any { it.id == option.id }
                        val isAllowedByRlva = canSelectRecipient?.invoke(option.id) != false
                        val isRowEnabled = !isDelivering && mutationGate.canMutate && isAllowedByRlva && (isQueued || !recipientLimitReached)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = 48.dp)
                                .themedEnabledState(isRowEnabled)
                                .clickable(
                                    enabled = isRowEnabled,
                                    role = Role.Checkbox,
                                    onClick = { onToggleRecipient(option) },
                                )
                                .padding(vertical = density.rowVerticalPadding)
                                .testTag("gift_bundle_recipient_row_${option.id}"),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(density.cardPadding),
                        ) {
                            SkinCheckboxIndicator(
                                checked = isQueued,
                                enabled = isRowEnabled,
                            )
                            if (option.isOnline) {
                                Box(
                                    modifier = Modifier
                                        .size(8.dp)
                                        .clip(look.hudStatusIndicatorShape)
                                        .background(MaterialTheme.colorScheme.primary),
                                )
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = option.displayName,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = if (!isAllowedByRlva && !recipientBlockedLabel.isNullOrBlank()) {
                                        recipientBlockedLabel
                                    } else {
                                        option.subtitle
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (!isAllowedByRlva) {
                                        MaterialTheme.colorScheme.error
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
