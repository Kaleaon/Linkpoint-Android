package app.linkpoint.viewer.ui

import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryItemPropertiesUpdate
import app.linkpoint.core.model.InventoryPermissions
import app.linkpoint.core.model.InventorySaleType
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.net.Messages
import app.linkpoint.viewer.RlvaPrivacyRedactor
import app.linkpoint.viewer.SubViewEntry
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.ui.components.AdaptiveSheetArchetype
import app.linkpoint.viewer.ui.components.AsyncActionFeedback
import app.linkpoint.viewer.ui.components.CompactChromeAdaptiveList
import app.linkpoint.viewer.ui.components.ConfirmDestructiveDialog
import app.linkpoint.viewer.ui.components.LinkpointInlineStatusBanner
import app.linkpoint.viewer.ui.components.LinkpointLoadingLayout
import app.linkpoint.viewer.ui.components.LinkpointLoadingState
import app.linkpoint.viewer.ui.components.LocalCompactChromeUnifiedScroll
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.SafeListItem
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedAdaptiveKeyValueRow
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
import app.linkpoint.viewer.ui.components.ThemedSegmentedSubViewBar
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.viewer.ui.components.themedEnabledState
import app.linkpoint.viewer.ui.components.worldTextInputFocus
import kotlinx.coroutines.delay
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.UUID
import app.linkpoint.feature.inventory.R as FeatureInventoryR
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

private val inventoryCreationDateFmt: DateTimeFormatter =
    DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT)

private data class ShareRecipientOption(
    val id: UUID,
    val displayName: String,
    val subtitle: String,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ResidentPickerDialog(
    target: InventoryTarget?,
    requiresNoCopyConfirm: Boolean,
    host: ViewerHost,
    onDismiss: () -> Unit,
    onConfirmShare: (recipientId: UUID, recipientName: String) -> Unit,
    dialogTitleOverride: String? = null,
    noCopyNameOverride: String? = null,
    isVerifyingShare: Boolean = false,
    shareBlockedMessage: String? = null,
    canSelectRecipient: ((UUID) -> Boolean)? = null,
    recipientBlockedLabel: String? = null,
    mutationGate: InventoryMutationGateState = InventoryMutationGateState(),
) {
    val friends by host.session.friends.collectAsStateWithLifecycle()
    val nearby by host.visibleNearby.collectAsStateWithLifecycle()
    val knownNames by host.session.knownNames.collectAsStateWithLifecycle()
    val gridSearch by host.session.gridSearch.collectAsStateWithLifecycle()
    val rlvaEnabled by host.rlvaEnabled.collectAsStateWithLifecycle()
    val rlvaRestrictions by host.session.rlvaRestrictions.collectAsStateWithLifecycle()
    val privacyPolicy = remember(rlvaEnabled, rlvaRestrictions) {
        RlvaPrivacyRedactor.resolve(rlvaEnabled, host.session.rlva)
    }
    var selectedTab by remember { mutableIntStateOf(0) }
    var searchQuery by remember { mutableStateOf("") }
    var uuidFallback by remember { mutableStateOf("") }
    var pendingNoCopyRecipient by remember { mutableStateOf<ShareRecipientOption?>(null) }

    LaunchedEffect(friends, nearby, privacyPolicy.canShowNames) {
        if (privacyPolicy.hideNames) return@LaunchedEffect
        val unknownIds =
            buildList {
                friends.forEach { if (it.name.isNullOrBlank()) add(it.id) }
                nearby.forEach { if (it.name.isNullOrBlank()) add(it.id) }
            }
        if (unknownIds.isNotEmpty()) {
            host.session.requestAvatarNames(unknownIds)
        }
    }

    LaunchedEffect(selectedTab, searchQuery, privacyPolicy.canShowNames) {
        if (privacyPolicy.hideNames) return@LaunchedEffect
        if (selectedTab == 2) {
            val trimmed = searchQuery.trim()
            if (trimmed.length >= 2) {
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
    val friendOptions =
        remember(friends, knownNames, query, host.session.selfId, activeLocaleTags, activeLocale, friendOnlineLabel, friendOfflineLabel, privacyPolicy) {
            friends
                .filter { it.id != host.session.selfId }
                .map { f ->
                    val rawName = f.name?.takeIf { it.isNotBlank() } ?: knownNames[f.id] ?: "—"
                    val name = RlvaPrivacyRedactor.redactResidentName(rawName, privacyPolicy)
                    val status =
                        when (f.online) {
                            true -> friendOnlineLabel
                            false -> friendOfflineLabel
                            null -> "—"
                        }
                    ShareRecipientOption(id = f.id, displayName = name, subtitle = status)
                }.filter {
                    query.isEmpty() || it.displayName.contains(query, ignoreCase = true)
                }.sortedWith(
                    compareByDescending<ShareRecipientOption> { it.subtitle == friendOnlineLabel }
                        .thenBy(LocaleFormatters.stringComparator(locale = activeLocale)) { it.displayName }
                        .thenBy { it.id },
                )
        }

    val nearbyOptions =
        remember(nearby, knownNames, query, host.session.selfId, activeLocaleTags, activeLocale, privacyPolicy) {
            nearby
                .filter { it.id != host.session.selfId }
                .map { n ->
                    val rawName = n.name?.takeIf { it.isNotBlank() } ?: knownNames[n.id] ?: "—"
                    val name = RlvaPrivacyRedactor.redactResidentName(rawName, privacyPolicy)
                    val dist = RlvaPrivacyRedactor.redactDistance(n.distance, privacyPolicy)
                        ?.let { LocaleFormatters.formatDecimal(it, decimals = 0, template = "%s m", locale = activeLocale) }
                        ?: "—"
                    ShareRecipientOption(id = n.id, displayName = name, subtitle = dist)
                }.filter {
                    query.isEmpty() || it.displayName.contains(query, ignoreCase = true)
                }.sortedWith(
                    compareBy<ShareRecipientOption, String>(LocaleFormatters.stringComparator(locale = activeLocale)) { it.displayName }
                        .thenBy { it.id },
                )
        }

    val residentSourceLabels = residentSuggestionSourceLabels()
    val directoryOptions =
        remember(query, gridSearch.people, nearby, friends, knownNames, host.session.selfId, residentSourceLabels, privacyPolicy) {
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
                    ShareRecipientOption(
                        id = suggestion.agentId,
                        displayName = suggestion.name,
                        subtitle = suggestion.source,
                    )
                }
            }
        }

    val parsedFallbackUuid =
        remember(uuidFallback, searchQuery, host.session.selfId) {
            val candidate = parseFallbackUuid(uuidFallback) ?: parseFallbackUuid(searchQuery)
            candidate?.takeIf { it != host.session.selfId }
        }

    val canConfirmRecipient = mutationGate.canMutate && !isVerifyingShare && shareBlockedMessage == null

    fun isRecipientSelectable(recipientId: UUID): Boolean = canConfirmRecipient && (canSelectRecipient?.invoke(recipientId) != false)

    val shareBlockedOrVerifying = isVerifyingShare || shareBlockedMessage != null
    LaunchedEffect(shareBlockedOrVerifying, canSelectRecipient) {
        val pending = pendingNoCopyRecipient
        if (shareBlockedOrVerifying || (pending != null && canSelectRecipient?.invoke(pending.id) == false)) {
            pendingNoCopyRecipient = null
        }
    }

    fun selectRecipient(option: ShareRecipientOption) {
        if (!canConfirmRecipient) return
        if (!isRecipientSelectable(option.id)) return
        if (requiresNoCopyConfirm) {
            pendingNoCopyRecipient = option
        } else {
            onConfirmShare(option.id, option.displayName)
        }
    }

    val activeList =
        when (selectedTab) {
            0 -> friendOptions
            1 -> nearbyOptions
            else -> directoryOptions
        }

    pendingNoCopyRecipient?.let { recipient ->
        val confirmNoCopyEnabled = isRecipientSelectable(recipient.id)
        ThemedDialog(
            title = stringResource(UiComponentsR.string.inventory_share_nocopy_title),
            onDismissRequest = { pendingNoCopyRecipient = null },
            confirmButton = {
                ThemedButton(
                    enabled = confirmNoCopyEnabled,
                    onClick = {
                        if (!confirmNoCopyEnabled) return@ThemedButton
                        pendingNoCopyRecipient = null
                        onConfirmShare(recipient.id, recipient.displayName)
                    },
                    modifier =
                    Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("inventory_share_nocopy_confirm"),
                ) {
                    Text(stringResource(UiComponentsR.string.inventory_share_nocopy_confirm))
                }
            },
            dismissButton = {
                ThemedButton(
                    onClick = { pendingNoCopyRecipient = null },
                    variant = ThemedButtonVariant.TEXT,
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                ) {
                    Text(stringResource(UiComponentsR.string.action_cancel))
                }
            },
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing)) {
                Text(
                    stringResource(
                        UiComponentsR.string.inventory_share_nocopy_body,
                        noCopyNameOverride ?: target?.name.orEmpty(),
                        recipient.displayName,
                    ),
                )
                InventoryMutationGateNotice(gateState = mutationGate)
            }
        }
        return
    }

    val shareBodyHeaderReserve = (
        (if (selectedTab == 2) 240.dp else 200.dp) +
            (if (isVerifyingShare || shareBlockedMessage != null) 40.dp else 0.dp)
        ) * currentEffectiveFontScale().coerceAtLeast(1f)
    ThemedDialog(
        title = dialogTitleOverride ?: stringResource(FeatureInventoryR.string.inventory_share_dialog_title, target?.name.orEmpty()),
        onDismissRequest = onDismiss,
        scrollableBody = false,
        compactBodyHeaderReserve = shareBodyHeaderReserve,
        modifier = Modifier.testTag("inventory_resident_picker_dialog"),
        confirmButton = if (selectedTab == 2 && parsedFallbackUuid != null) {
            {
                val fallbackAllowed = canSelectRecipient?.invoke(parsedFallbackUuid) != false
                val fallbackEnabled = canConfirmRecipient && fallbackAllowed
                val rawFallbackName = knownNames[parsedFallbackUuid] ?: parsedFallbackUuid.toString().take(8)
                val fallbackName = RlvaPrivacyRedactor.redactResidentName(rawFallbackName, privacyPolicy)
                ThemedButton(
                    onClick = {
                        selectRecipient(
                            ShareRecipientOption(
                                id = parsedFallbackUuid,
                                displayName = fallbackName,
                                subtitle = "UUID",
                            ),
                        )
                    },
                    enabled = fallbackEnabled,
                    modifier =
                    Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("inventory_share_uuid_confirm"),
                ) {
                    Text(stringResource(FeatureInventoryR.string.inventory_share_uuid_action))
                }
            }
        } else {
            null
        },
        dismissButton = {
            ThemedButton(
                onClick = onDismiss,
                variant = ThemedButtonVariant.TEXT,
                modifier = Modifier.defaultMinSize(minHeight = 48.dp),
            ) {
                Text(stringResource(UiComponentsR.string.action_cancel))
            }
        },
    ) {
        val unifiedScroll = LocalCompactChromeUnifiedScroll.current
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .then(if (unifiedScroll) Modifier else Modifier.weight(1f, fill = false)),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            if (isVerifyingShare) {
                LinkpointLoadingState(
                    layout = LinkpointLoadingLayout.Inline,
                    size = 16.dp,
                    label = stringResource(FeatureInventoryR.string.inventory_share_verifying_subfolders),
                    modifier =
                    Modifier
                        .fillMaxWidth()
                        .padding(vertical = LocalLinkpointDensity.current.microSpacing)
                        .testTag("inventory_share_verifying_status")
                        .linkpointPoliteStatus(),
                )
            } else if (shareBlockedMessage != null) {
                Text(
                    text = shareBlockedMessage,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier =
                    Modifier
                        .fillMaxWidth()
                        .padding(vertical = LocalLinkpointDensity.current.microSpacing)
                        .testTag("inventory_share_blocked_error")
                        .linkpointPoliteStatus(),
                )
            }
            InventoryMutationGateNotice(gateState = mutationGate)
            val shareTabs = listOf(
                SubViewEntry("friends", stringResource(FeatureInventoryR.string.commerce_inv_share_tab_friends)),
                SubViewEntry("nearby", stringResource(FeatureInventoryR.string.commerce_inv_share_tab_nearby)),
                SubViewEntry("search", stringResource(FeatureInventoryR.string.commerce_inv_share_tab_search)),
            )
            ThemedSegmentedSubViewBar(
                entries = shareTabs,
                selectedId = when (selectedTab) {
                    0 -> "friends"
                    1 -> "nearby"
                    else -> "search"
                },
                onSelect = { id ->
                    selectedTab = when (id) {
                        "friends" -> 0
                        "nearby" -> 1
                        else -> 2
                    }
                },
                hideOnLcars = false,
                labelProvider = { entry ->
                    when (entry.id) {
                        "friends" -> stringResource(FeatureInventoryR.string.inventory_share_tab_friends)
                        "nearby" -> stringResource(UiComponentsR.string.inventory_share_tab_nearby)
                        else -> stringResource(FeatureInventoryR.string.inventory_share_tab_search)
                    }
                },
                testTagProvider = { entry ->
                    when (entry.id) {
                        "friends" -> "inventory_share_tab_friends"
                        "nearby" -> "inventory_share_tab_nearby"
                        else -> "inventory_share_tab_search"
                    }
                },
            )
            ThemedSearchTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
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
                        ThemedIconButton(onClick = { searchQuery = "" }) {
                            Icon(
                                LinkpointIcons.Action.ClearInput,
                                contentDescription = stringResource(FeatureInventoryR.string.inventory_share_clear_search_cd),
                            )
                        }
                    }
                },
                singleLine = true,
                modifier =
                Modifier
                    .fillMaxWidth()
                    .worldTextInputFocus(host.worldInput)
                    .testTag("inventory_share_search_input"),
            )
            if (activeList.isEmpty()) {
                Text(
                    text =
                    stringResource(
                        when (selectedTab) {
                            0 -> FeatureInventoryR.string.inventory_share_empty_friends

                            1 -> FeatureInventoryR.string.inventory_share_empty_nearby

                            else -> if (query.isEmpty()) {
                                FeatureInventoryR.string.inventory_share_empty_search
                            } else {
                                FeatureInventoryR.string.inventory_share_empty_search_no_matches
                            }
                        },
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = LocalLinkpointDensity.current.cardPadding).linkpointPoliteStatus(),
                )
            } else {
                CompactChromeAdaptiveList(
                    items = activeList,
                    key = { it.id },
                    modifier = Modifier
                        .fillMaxWidth()
                        .adaptiveDialogListHeight(
                            columnScope = this,
                            unifiedScrollMaxHeight = if (selectedTab == 2) 190.dp else 260.dp,
                            boundHeightInUnifiedScroll = false,
                        )
                        .testTag("inventory_share_recipient_list"),
                ) { option ->
                    val recipientAllowed = canSelectRecipient?.invoke(option.id) != false
                    val rowEnabled = canConfirmRecipient && recipientAllowed
                    SafeListItem(
                        headlineContent = {
                            Text(
                                text = option.displayName,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                        supportingContent = {
                            if (!recipientAllowed && !recipientBlockedLabel.isNullOrBlank()) {
                                Column(verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing)) {
                                    Text(option.subtitle)
                                    Text(
                                        text = recipientBlockedLabel,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.error,
                                    )
                                }
                            } else {
                                Text(option.subtitle)
                            }
                        },
                        leadingContent = { Icon(LinkpointIcons.Avatar.Profile, contentDescription = null) },
                        modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                            .themedEnabledState(rowEnabled)
                            .testTag("inventory_share_recipient_${option.id}"),
                        enabled = rowEnabled,
                        role = Role.Button,
                        onClick = {
                            selectRecipient(option)
                        },
                    )
                }
            }
            if (selectedTab == 2) {
                ThemedHorizontalDivider()
                ThemedTextField(
                    value = uuidFallback,
                    onValueChange = { uuidFallback = it },
                    label = { Text(stringResource(FeatureInventoryR.string.inventory_share_uuid_label)) },
                    singleLine = true,
                    modifier =
                    Modifier
                        .fillMaxWidth()
                        .worldTextInputFocus(host.worldInput)
                        .testTag("inventory_share_uuid_input"),
                )
                if (parsedFallbackUuid != null) {
                    val fallbackAllowed = canSelectRecipient?.invoke(parsedFallbackUuid) != false
                    if (!fallbackAllowed && !recipientBlockedLabel.isNullOrBlank()) {
                        Text(
                            text = recipientBlockedLabel,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                            modifier =
                            Modifier
                                .fillMaxWidth()
                                .testTag("inventory_share_uuid_blocked_error")
                                .linkpointPoliteStatus(),
                        )
                    }
                }
            }
        }
    }
}

enum class InventoryPropertiesDismissAction {
    BLOCK,
    CONFIRM_DISCARD,
    DISMISS,
}

enum class InventoryPropertiesReadOnlyReason {
    LIBRARY,
    LINK,
    TRASH,
    CURRENT_OUTFIT,
}

data class InventoryPropertiesControlState(
    val descriptionEnabled: Boolean,
    val nextCopyEnabled: Boolean,
    val nextModifyEnabled: Boolean,
    val nextTransferEnabled: Boolean,
    val groupCopyEnabled: Boolean,
    val everyoneCopyEnabled: Boolean,
    val salePriceEnabled: Boolean,
    val enabledSaleTypes: Set<Int>,
)

object InventoryPropertiesEditorLogic {
    fun readOnlyReason(
        item: InventoryItem,
        inv: InventoryState,
    ): InventoryPropertiesReadOnlyReason? = when {
        inv.isLibraryItem(item) -> InventoryPropertiesReadOnlyReason.LIBRARY
        item.isLink -> InventoryPropertiesReadOnlyReason.LINK
        inv.isItemInTrash(item) -> InventoryPropertiesReadOnlyReason.TRASH
        inv.isItemInCurrentOutfit(item) -> InventoryPropertiesReadOnlyReason.CURRENT_OUTFIT
        else -> null
    }

    /**
     * Toggle a Next-Owner permission bit while enforcing Second Life's Copy-or-Transfer invariant
     * (modeled on `ObjectPermissionsLogic.sanitizeNextOwnerMask`), preserving non-CMT bits and
     * never expanding a zero [allowedMask] to `PERM_ALL`.
     */
    fun toggleNextOwnerMask(
        currentMask: Long,
        allowedMask: Long,
        bit: Long,
        enabled: Boolean,
    ): Long {
        val nonCmtBits = currentMask and InventoryPermissions.PERM_CMT.inv()
        val desiredCmt = toggleMaskBit(currentMask, bit, enabled) and InventoryPermissions.PERM_CMT
        var sanitizedCmt = desiredCmt and allowedMask

        val hasCopy = (sanitizedCmt and InventoryPermissions.PERM_COPY) != 0L
        val hasTransfer = (sanitizedCmt and InventoryPermissions.PERM_TRANSFER) != 0L
        if (!hasCopy && !hasTransfer) {
            val canCopy = (allowedMask and InventoryPermissions.PERM_COPY) != 0L
            val canTransfer = (allowedMask and InventoryPermissions.PERM_TRANSFER) != 0L
            when (bit) {
                InventoryPermissions.PERM_COPY -> {
                    if (canTransfer) {
                        sanitizedCmt = sanitizedCmt or InventoryPermissions.PERM_TRANSFER
                    } else if (canCopy) {
                        sanitizedCmt = sanitizedCmt or InventoryPermissions.PERM_COPY
                    }
                }

                InventoryPermissions.PERM_TRANSFER -> {
                    if (canCopy) {
                        sanitizedCmt = sanitizedCmt or InventoryPermissions.PERM_COPY
                    } else if (canTransfer) {
                        sanitizedCmt = sanitizedCmt or InventoryPermissions.PERM_TRANSFER
                    }
                }

                else -> {
                    if (canTransfer) {
                        sanitizedCmt = sanitizedCmt or InventoryPermissions.PERM_TRANSFER
                    } else if (canCopy) {
                        sanitizedCmt = sanitizedCmt or InventoryPermissions.PERM_COPY
                    }
                }
            }
        }
        return nonCmtBits or sanitizedCmt
    }

    fun controlState(
        item: InventoryItem,
        readOnly: Boolean,
        saving: Boolean,
    ): InventoryPropertiesControlState {
        val interactive = !readOnly && !saving
        val allowedMask = item.effectiveAllowedMask()
        val allowCopy = interactive && (allowedMask and InventoryPermissions.PERM_COPY) != 0L
        val allowModify = interactive && (allowedMask and InventoryPermissions.PERM_MODIFY) != 0L
        val allowTransfer = interactive && (allowedMask and InventoryPermissions.PERM_TRANSFER) != 0L
        val enabledSaleTypes = buildSet {
            if (interactive) {
                add(InventorySaleType.NOT_FOR_SALE)
                if (allowTransfer) {
                    add(InventorySaleType.ORIGINAL)
                    add(InventorySaleType.CONTENTS)
                    if (allowCopy) {
                        add(InventorySaleType.COPY)
                    }
                }
            }
        }
        return InventoryPropertiesControlState(
            descriptionEnabled = interactive && item.canOwnerModify,
            nextCopyEnabled = allowCopy,
            nextModifyEnabled = allowModify,
            nextTransferEnabled = allowTransfer,
            groupCopyEnabled = allowCopy,
            everyoneCopyEnabled = allowCopy,
            salePriceEnabled = interactive,
            enabledSaleTypes = enabledSaleTypes,
        )
    }

    fun isDirty(
        item: InventoryItem,
        description: String,
        nextOwnerMask: Long,
        groupMask: Long,
        everyoneMask: Long,
        saleType: Int,
        salePriceText: String,
    ): Boolean {
        val effectiveSalePrice =
            if (saleType == InventorySaleType.NOT_FOR_SALE) {
                0
            } else {
                salePriceText.toIntOrNull()?.coerceAtLeast(0) ?: 0
            }
        val initialEffectiveSalePrice =
            if (item.saleType == InventorySaleType.NOT_FOR_SALE) {
                0
            } else {
                item.salePrice.coerceAtLeast(0)
            }
        return description != item.description ||
            nextOwnerMask != item.nextOwnerMask ||
            groupMask != item.groupMask ||
            everyoneMask != item.everyoneMask ||
            saleType != item.saleType ||
            effectiveSalePrice != initialEffectiveSalePrice
    }

    fun dismissAction(
        saving: Boolean,
        isDirty: Boolean,
    ): InventoryPropertiesDismissAction = when {
        saving -> InventoryPropertiesDismissAction.BLOCK
        isDirty -> InventoryPropertiesDismissAction.CONFIRM_DISCARD
        else -> InventoryPropertiesDismissAction.DISMISS
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun InventoryPropertiesSheet(
    item: InventoryItem,
    inv: InventoryState,
    host: ViewerHost,
    saving: Boolean,
    actionFeedback: AsyncActionFeedback = AsyncActionFeedback.Idle,
    onDismissFeedback: (() -> Unit)? = null,
    onDismiss: () -> Unit,
    onSave: (InventoryItemPropertiesUpdate) -> Unit,
    onCopiedUuid: (String) -> Unit = {},
    readOnly: Boolean = false,
    mutationGate: InventoryMutationGateState = InventoryMutationGateState(),
) {
    val activeLocale = LocalConfiguration.current.locales.get(0)
        ?: LocaleFormatters.defaultLocale()
    val context = LocalContext.current
    val knownNames by host.session.knownNames.collectAsStateWithLifecycle()
    val creatorUuidDisplay = item.creatorId.takeUnless { it == Messages.NULL_UUID }?.toString() ?: "—"
    val itemUuidDisplay = item.id.toString()
    val copyableAssetUuid = remember(inv, item) {
        InventoryActionLogic.resolveCopyableAssetUuid(inv, item)
    }
    val linkedTargetUuidDisplay = item.assetId?.takeUnless { it == Messages.NULL_UUID }?.toString() ?: "—"
    val assetUuidDisplay = copyableAssetUuid?.toString() ?: "—"

    fun copyUuidToClipboard(label: String, value: String) {
        val cm = context.getSystemService(ClipboardManager::class.java) ?: return
        cm.setPrimaryClip(ClipData.newPlainText(label, value))
        onCopiedUuid(label)
    }

    LaunchedEffect(item.creatorId, item.ownerId) {
        val ids = listOf(item.creatorId, item.ownerId).filter { it != Messages.NULL_UUID }
        if (ids.isNotEmpty()) {
            host.session.requestAvatarNames(ids)
        }
    }

    val computedReadOnlyReason = remember(item, inv) {
        InventoryPropertiesEditorLogic.readOnlyReason(item, inv)
    }
    val effectiveReadOnly = readOnly || computedReadOnlyReason != null
    val allowedMask = remember(item) { item.effectiveAllowedMask() }

    val controls = remember(item, effectiveReadOnly, saving) {
        InventoryPropertiesEditorLogic.controlState(
            item = item,
            readOnly = effectiveReadOnly,
            saving = saving,
        )
    }

    var description by remember(item.id, item.description) { mutableStateOf(item.description) }
    var nextOwnerMask by remember(item.id, item.nextOwnerMask) { mutableLongStateOf(item.nextOwnerMask) }
    var groupMask by remember(item.id, item.groupMask) { mutableLongStateOf(item.groupMask) }
    var everyoneMask by remember(item.id, item.everyoneMask) { mutableLongStateOf(item.everyoneMask) }
    var saleType by remember(item.id, item.saleType) { mutableIntStateOf(item.saleType) }
    var salePriceText by remember(item.id, item.salePrice) { mutableStateOf(item.salePrice.toString()) }
    var showDiscardConfirm by remember(item.id) { mutableStateOf(false) }

    val isDirty = !effectiveReadOnly && InventoryPropertiesEditorLogic.isDirty(
        item = item,
        description = description,
        nextOwnerMask = nextOwnerMask,
        groupMask = groupMask,
        everyoneMask = everyoneMask,
        saleType = saleType,
        salePriceText = salePriceText,
    )
    val latestSaving by rememberUpdatedState(saving)
    val latestIsDirty by rememberUpdatedState(isDirty)
    val requestDismiss = {
        when (InventoryPropertiesEditorLogic.dismissAction(saving = latestSaving, isDirty = latestIsDirty)) {
            InventoryPropertiesDismissAction.BLOCK -> Unit
            InventoryPropertiesDismissAction.CONFIRM_DISCARD -> showDiscardConfirm = true
            InventoryPropertiesDismissAction.DISMISS -> onDismiss()
        }
    }
    val sheetState = rememberModalBottomSheetState(
        skipPartiallyExpanded = true,
        confirmValueChange = { targetValue ->
            if (targetValue == SheetValue.Hidden) {
                when (InventoryPropertiesEditorLogic.dismissAction(saving = latestSaving, isDirty = latestIsDirty)) {
                    InventoryPropertiesDismissAction.BLOCK -> false

                    InventoryPropertiesDismissAction.CONFIRM_DISCARD -> {
                        showDiscardConfirm = true
                        false
                    }

                    InventoryPropertiesDismissAction.DISMISS -> true
                }
            } else {
                true
            }
        },
    )

    val creatorName =
        if (item.creatorId == Messages.NULL_UUID) {
            "—"
        } else {
            knownNames[item.creatorId] ?: "—"
        }
    val ownerName =
        if (item.ownerId == Messages.NULL_UUID) {
            "—"
        } else {
            knownNames[item.ownerId] ?: "—"
        }
    val acquiredLabel =
        remember(item.creationDate, activeLocale) {
            if (item.creationDate <= 0) {
                "—"
            } else {
                Instant.ofEpochSecond(item.creationDate.toLong())
                    .atZone(ZoneId.systemDefault())
                    .format(inventoryCreationDateFmt.withLocale(activeLocale))
            }
        }

    val dismissAction = InventoryPropertiesEditorLogic.dismissAction(saving = saving, isDirty = isDirty)
    val itemSubtitle = "${InventoryActionLogic.assetTypeLabel(inv, item, context)} · ${inv.folderBreadcrumb(item.parentId)}"
    ThemedBottomSheet(
        onDismissRequest = requestDismiss,
        title = item.name,
        subtitle = itemSubtitle,
        sheetState = sheetState,
        canDismiss = dismissAction == InventoryPropertiesDismissAction.DISMISS,
        onDismissBlocked = if (dismissAction == InventoryPropertiesDismissAction.CONFIRM_DISCARD) {
            { showDiscardConfirm = true }
        } else {
            null
        },
        scrollableBody = false,
        modifier = Modifier.testTag("inventory_properties_sheet"),
        compactHeightScrollAdaptive = false,
        archetype = AdaptiveSheetArchetype.CONTENT_READER,
        footer = {
            ThemedFlowActionRow(
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing, Alignment.End),
                verticalSpacing = LocalLinkpointLook.current.densityTokens.listSpacing,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(
                        horizontal = LocalLinkpointDensity.current.sectionSpacing,
                        vertical = LocalLinkpointDensity.current.compactSpacing,
                    ),
            ) {
                ThemedButton(
                    onClick = requestDismiss,
                    enabled = !saving,
                    variant = ThemedButtonVariant.TEXT,
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                ) {
                    Text(
                        stringResource(
                            if (effectiveReadOnly) UiComponentsR.string.social_info_close else UiComponentsR.string.action_cancel,
                        ),
                    )
                }
                if (!effectiveReadOnly) {
                    val saveEnabled = !saving && mutationGate.canMutate
                    ThemedButton(
                        onClick = {
                            if (!saveEnabled) return@ThemedButton
                            val parsedPrice =
                                if (saleType == InventorySaleType.NOT_FOR_SALE) {
                                    0
                                } else {
                                    salePriceText.toIntOrNull()?.coerceAtLeast(0) ?: 0
                                }
                            onSave(
                                InventoryItemPropertiesUpdate(
                                    description = if (item.canOwnerModify) description else null,
                                    nextOwnerMask = nextOwnerMask,
                                    groupMask = groupMask,
                                    everyoneMask = everyoneMask,
                                    saleType = saleType,
                                    salePrice = parsedPrice,
                                ),
                            )
                        },
                        enabled = saveEnabled,
                        modifier =
                        Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("inventory_properties_save"),
                    ) {
                        Text(stringResource(FeatureInventoryR.string.inventory_properties_save))
                    }
                }
            }
        },
    ) {
        Column(
            modifier =
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = LocalLinkpointDensity.current.sectionSpacing, vertical = LocalLinkpointDensity.current.menuItemVerticalPadding)
                .padding(bottom = LocalLinkpointDensity.current.controlHorizontalPadding),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            Text(
                text = stringResource(FeatureInventoryR.string.inventory_properties_title),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary,
            )

            if (effectiveReadOnly) {
                val readOnlyNoticeRes = when (computedReadOnlyReason) {
                    InventoryPropertiesReadOnlyReason.LIBRARY, null -> FeatureInventoryR.string.inventory_properties_readonly_notice
                    InventoryPropertiesReadOnlyReason.LINK -> FeatureInventoryR.string.inventory_properties_readonly_link_notice
                    InventoryPropertiesReadOnlyReason.TRASH -> FeatureInventoryR.string.inventory_properties_readonly_trash_notice
                    InventoryPropertiesReadOnlyReason.CURRENT_OUTFIT -> FeatureInventoryR.string.inventory_properties_readonly_current_outfit_notice
                }
                ThemedInlineStatusBanner(
                    message = stringResource(readOnlyNoticeRes),
                    tone = StatusBadgeTone.NEUTRAL,
                    icon = null,
                    liveRegionMode = null,
                    modifier = Modifier.testTag("inventory_properties_readonly_banner"),
                )
            }

            ThemedHorizontalDivider()

            PropertyMetaRow(label = stringResource(UiComponentsR.string.inventory_properties_creator), value = creatorName)
            PropertyMetaRow(label = stringResource(UiComponentsR.string.inventory_properties_owner), value = ownerName)
            PropertyMetaRow(label = stringResource(FeatureInventoryR.string.inventory_properties_acquired), value = acquiredLabel)
            PropertyMetaRow(
                label = stringResource(FeatureInventoryR.string.inventory_properties_owner_perms),
                value = item.permissionSummary(),
            )

            ThemedTextField(
                value = description,
                onValueChange = { if (!effectiveReadOnly) description = it.take(127) },
                label = { Text(stringResource(UiComponentsR.string.inventory_properties_description)) },
                enabled = controls.descriptionEnabled,
                readOnly = effectiveReadOnly,
                singleLine = true,
                modifier =
                Modifier
                    .fillMaxWidth()
                    .testTag("inventory_properties_description_input"),
            )

            ThemedHorizontalDivider()

            Text(
                text = stringResource(FeatureInventoryR.string.inventory_properties_next_owner),
                style = MaterialTheme.typography.titleSmall,
            )
            PermissionSwitchRow(
                label = stringResource(FeatureInventoryR.string.inventory_properties_perm_copy),
                checked = (nextOwnerMask and InventoryPermissions.PERM_COPY) != 0L,
                enabled = controls.nextCopyEnabled,
                onCheckedChange = { checked ->
                    nextOwnerMask = InventoryPropertiesEditorLogic.toggleNextOwnerMask(
                        currentMask = nextOwnerMask,
                        allowedMask = allowedMask,
                        bit = InventoryPermissions.PERM_COPY,
                        enabled = checked,
                    )
                },
                modifier = Modifier.testTag("inventory_prop_next_copy"),
            )
            PermissionSwitchRow(
                label = stringResource(FeatureInventoryR.string.inventory_properties_perm_modify),
                checked = (nextOwnerMask and InventoryPermissions.PERM_MODIFY) != 0L,
                enabled = controls.nextModifyEnabled,
                onCheckedChange = { checked ->
                    nextOwnerMask = InventoryPropertiesEditorLogic.toggleNextOwnerMask(
                        currentMask = nextOwnerMask,
                        allowedMask = allowedMask,
                        bit = InventoryPermissions.PERM_MODIFY,
                        enabled = checked,
                    )
                },
                modifier = Modifier.testTag("inventory_prop_next_modify"),
            )
            PermissionSwitchRow(
                label = stringResource(FeatureInventoryR.string.inventory_properties_perm_transfer),
                checked = (nextOwnerMask and InventoryPermissions.PERM_TRANSFER) != 0L,
                enabled = controls.nextTransferEnabled,
                onCheckedChange = { checked ->
                    nextOwnerMask = InventoryPropertiesEditorLogic.toggleNextOwnerMask(
                        currentMask = nextOwnerMask,
                        allowedMask = allowedMask,
                        bit = InventoryPermissions.PERM_TRANSFER,
                        enabled = checked,
                    )
                },
                modifier = Modifier.testTag("inventory_prop_next_transfer"),
            )

            ThemedHorizontalDivider()

            Text(
                text = stringResource(FeatureInventoryR.string.inventory_properties_group_everyone),
                style = MaterialTheme.typography.titleSmall,
            )
            PermissionSwitchRow(
                label = stringResource(FeatureInventoryR.string.inventory_properties_group_copy),
                checked = (groupMask and InventoryPermissions.PERM_COPY) != 0L,
                enabled = controls.groupCopyEnabled,
                onCheckedChange = { checked ->
                    groupMask = toggleMaskBit(groupMask, InventoryPermissions.PERM_COPY, checked)
                },
                modifier = Modifier.testTag("inventory_prop_group_copy"),
            )
            PermissionSwitchRow(
                label = stringResource(FeatureInventoryR.string.inventory_properties_everyone_copy),
                checked = (everyoneMask and InventoryPermissions.PERM_COPY) != 0L,
                enabled = controls.everyoneCopyEnabled,
                onCheckedChange = { checked ->
                    everyoneMask = toggleMaskBit(everyoneMask, InventoryPermissions.PERM_COPY, checked)
                },
                modifier = Modifier.testTag("inventory_prop_everyone_copy"),
            )

            ThemedHorizontalDivider()

            Text(
                text = stringResource(UiComponentsR.string.inventory_properties_for_sale),
                style = MaterialTheme.typography.titleSmall,
            )
            val saleOptions =
                listOf(
                    InventorySaleType.NOT_FOR_SALE to FeatureInventoryR.string.inventory_properties_sale_none,
                    InventorySaleType.ORIGINAL to UiComponentsR.string.inventory_properties_sale_original,
                    InventorySaleType.COPY to UiComponentsR.string.inventory_properties_sale_copy,
                    InventorySaleType.CONTENTS to UiComponentsR.string.inventory_properties_sale_contents,
                )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
            ) {
                saleOptions.forEach { (code, labelRes) ->
                    ThemedChip(
                        selected = saleType == code,
                        onClick = { if (!effectiveReadOnly) saleType = code },
                        enabled = code in controls.enabledSaleTypes,
                        label = { Text(stringResource(labelRes)) },
                        modifier =
                        Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("inventory_prop_sale_$code"),
                    )
                }
            }
            if (saleType != InventorySaleType.NOT_FOR_SALE) {
                ThemedTextField(
                    value = salePriceText,
                    onValueChange = { raw -> if (!effectiveReadOnly) salePriceText = raw.filter { it.isDigit() }.take(7) },
                    label = { Text(stringResource(FeatureInventoryR.string.inventory_properties_sale_price)) },
                    enabled = controls.salePriceEnabled,
                    readOnly = effectiveReadOnly,
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier =
                    Modifier
                        .fillMaxWidth()
                        .testTag("inventory_properties_sale_price_input"),
                )
            }

            ThemedHorizontalDivider()

            Text(
                text = stringResource(FeatureInventoryR.string.inventory_properties_identifiers),
                style = MaterialTheme.typography.titleSmall,
            )
            val creatorUuidLabel = stringResource(FeatureInventoryR.string.inventory_properties_creator_uuid)
            PropertyIdentifierRow(
                label = creatorUuidLabel,
                value = creatorUuidDisplay,
                copyTestTag = "inventory_properties_copy_creator_uuid",
                onCopy = if (creatorUuidDisplay != "—") {
                    { copyUuidToClipboard(creatorUuidLabel, creatorUuidDisplay) }
                } else {
                    null
                },
            )
            val itemUuidLabel = stringResource(FeatureInventoryR.string.inventory_properties_item_uuid)
            PropertyIdentifierRow(
                label = itemUuidLabel,
                value = itemUuidDisplay,
                copyTestTag = "inventory_properties_copy_item_uuid",
                onCopy = { copyUuidToClipboard(itemUuidLabel, itemUuidDisplay) },
            )
            if (item.isLink) {
                val linkedTargetUuidLabel = stringResource(FeatureInventoryR.string.inventory_properties_linked_target_uuid)
                PropertyIdentifierRow(
                    label = linkedTargetUuidLabel,
                    value = linkedTargetUuidDisplay,
                    copyTestTag = "inventory_properties_copy_asset_uuid",
                    onCopy = if (linkedTargetUuidDisplay != "—") {
                        { copyUuidToClipboard(linkedTargetUuidLabel, linkedTargetUuidDisplay) }
                    } else {
                        null
                    },
                )
                if (copyableAssetUuid != null) {
                    val assetUuidLabel = stringResource(FeatureInventoryR.string.inventory_properties_asset_uuid)
                    PropertyIdentifierRow(
                        label = assetUuidLabel,
                        value = assetUuidDisplay,
                        copyTestTag = "inventory_properties_copy_resolved_asset_uuid",
                        onCopy = { copyUuidToClipboard(assetUuidLabel, assetUuidDisplay) },
                    )
                }
            } else {
                val assetUuidLabel = stringResource(FeatureInventoryR.string.inventory_properties_asset_uuid)
                PropertyIdentifierRow(
                    label = assetUuidLabel,
                    value = assetUuidDisplay,
                    copyTestTag = "inventory_properties_copy_asset_uuid",
                    onCopy = if (copyableAssetUuid != null) {
                        { copyUuidToClipboard(assetUuidLabel, assetUuidDisplay) }
                    } else {
                        null
                    },
                )
            }

            Spacer(modifier = Modifier.padding(top = LocalLinkpointDensity.current.microSpacing))

            if (saving) {
                LinkpointLoadingState(
                    layout = LinkpointLoadingLayout.Inline,
                    size = 16.dp,
                    label = stringResource(FeatureInventoryR.string.loading_state_default),
                )
            }

            LinkpointInlineStatusBanner(
                feedback = actionFeedback,
                onDismiss = onDismissFeedback,
                testTag = "inventory_properties_feedback_banner",
            )

            if (!effectiveReadOnly && !mutationGate.canMutate) {
                InventoryMutationGateNotice(gateState = mutationGate)
            }
        }
    }

    if (showDiscardConfirm) {
        ConfirmDestructiveDialog(
            title = stringResource(FeatureInventoryR.string.commerce_inventory_properties_discard_title),
            message = stringResource(FeatureInventoryR.string.commerce_inventory_properties_discard_body, item.name),
            confirmLabel = stringResource(FeatureInventoryR.string.world_lsl_script_editor_discard_confirm),
            dismissLabel = stringResource(FeatureInventoryR.string.world_lsl_script_editor_discard_keep),
            onConfirm = {
                showDiscardConfirm = false
                onDismiss()
            },
            onDismiss = { showDiscardConfirm = false },
            confirmTestTag = "inventory_properties_discard_confirm",
            dismissTestTag = "inventory_properties_discard_cancel",
        )
    }
}

@Composable
private fun PropertyIdentifierRow(
    label: String,
    value: String,
    copyTestTag: String,
    onCopy: (() -> Unit)?,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            SelectionContainer {
                Text(
                    text = value,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
        }
        if (onCopy != null) {
            ThemedButton(
                onClick = onCopy,
                variant = ThemedButtonVariant.OUTLINED,
                modifier =
                Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag(copyTestTag),
            ) {
                Icon(
                    imageVector = LinkpointIcons.Action.Copy,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                )
                Spacer(Modifier.width(LocalLinkpointDensity.current.microSpacing))
                Text(stringResource(FeatureInventoryR.string.inventory_properties_copy_uuid))
            }
        }
    }
}

@Composable
private fun PropertyMetaRow(
    label: String,
    value: String,
) {
    ThemedAdaptiveKeyValueRow(
        labelWeight = 0.45f,
        valueWeight = 0.55f,
        rowVerticalAlignment = Alignment.CenterVertically,
        stackWidthThreshold = 260.dp,
        label = { labelModifier ->
            Text(
                text = label,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = labelModifier,
            )
        },
        value = { valueModifier ->
            Text(
                text = value,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = valueModifier,
            )
        },
    )
}

@Composable
private fun PermissionSwitchRow(
    label: String,
    checked: Boolean,
    enabled: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    ThemedSwitchRow(
        title = label,
        checked = checked,
        enabled = enabled,
        onCheckedChange = onCheckedChange,
        modifier = modifier,
    )
}

private fun toggleMaskBit(
    mask: Long,
    bit: Long,
    enabled: Boolean,
): Long = if (enabled) mask or bit else mask and bit.inv()
