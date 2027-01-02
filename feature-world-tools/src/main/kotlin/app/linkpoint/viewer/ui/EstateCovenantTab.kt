package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.net.Messages
import app.linkpoint.core.net.truncateUtf8Bytes
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.AdaptiveActionButtonGroup
import app.linkpoint.viewer.ui.components.AdaptiveSheetArchetype
import app.linkpoint.viewer.ui.components.AsyncActionFeedback
import app.linkpoint.viewer.ui.components.ConfirmDestructiveDialog
import app.linkpoint.viewer.ui.components.ThemedBottomSheet
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.worldTextInputFocus
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

private val estateAdminCovenantDateTimeFmt: DateTimeFormatter =
    DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT)

/**
 * Dedicated Covenant administration tab displaying read-only estate covenant metadata,
 * [EstateCovenantViewer], Refresh, Choose Notecard (filtered inventory picker sheet),
 * and Reset Covenant controls gated by estate management permissions.
 */
@Composable
fun EstateCovenantTabContent(
    host: ViewerHost,
    isConnected: Boolean,
    canEdit: Boolean,
    disconnectedMsg: String,
    onStatus: (String) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val densityTokens = LocalLinkpointLook.current.densityTokens
    val context = LocalContext.current
    val covenant by host.session.estateCovenant.collectAsStateWithLifecycle()
    val estateSettings by host.session.estateSettings.collectAsStateWithLifecycle()
    val region by host.session.region.collectAsStateWithLifecycle()
    val knownNames by host.session.knownNames.collectAsStateWithLifecycle()
    var retryNonce by remember { mutableIntStateOf(0) }
    var showNotecardPicker by remember { mutableStateOf(false) }
    var pendingAssignNotecard by remember { mutableStateOf<InventoryItem?>(null) }
    var confirmResetCovenant by remember { mutableStateOf(false) }

    val covenantState = rememberEstateCovenantState(
        session = host.session,
        covenant = covenant,
        retryNonce = retryNonce,
        enabled = isConnected,
    )

    val estateName = covenant?.estateName?.takeIf { it.isNotBlank() }
        ?: estateSettings.estateName.takeIf { it.isNotBlank() }
        ?: region?.name?.takeIf { it.isNotBlank() }
        ?: stringResource(FeatureWorldToolsR.string.settings_estate_unnamed)
    val ownerId = covenant?.estateOwnerId ?: estateSettings.estateOwnerId
    val ownerLabel = ownerId?.let { id ->
        knownNames[id] ?: host.session.knownName(id) ?: id.toString()
    }
    val updatedTimestamp = covenant?.timestamp?.takeIf { it > 0L }
        ?: estateSettings.covenantTimestamp.takeIf { it > 0L }

    ThemedSurface(
        role = ThemedSurfaceRole.CARD,
        containerColor = cs.surfaceContainerLow,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("estate_admin_covenant_card"),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(
            verticalArrangement = Arrangement.spacedBy(densityTokens.sectionSpacing),
            modifier = Modifier.padding(densityTokens.cardPadding),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing / 4)) {
                Text(
                    text = stringResource(FeatureWorldToolsR.string.settings_estate_tools_estate, estateName),
                    style = MaterialTheme.typography.titleMedium,
                    color = contentCs.onSurface,
                    modifier = Modifier.testTag("estate_admin_covenant_estate_name"),
                )
                if (ownerLabel != null) {
                    Text(
                        text = stringResource(FeatureWorldToolsR.string.settings_estate_tools_estate_owner, ownerLabel),
                        style = MaterialTheme.typography.labelSmall,
                        color = contentCs.onSurfaceVariant,
                        modifier = Modifier.testTag("estate_admin_covenant_owner"),
                    )
                }
                if (updatedTimestamp != null) {
                    val dateStr = Instant.ofEpochSecond(updatedTimestamp)
                        .atZone(ZoneId.systemDefault())
                        .format(estateAdminCovenantDateTimeFmt.withLocale(Locale.getDefault()))
                    Text(
                        text = stringResource(FeatureWorldToolsR.string.settings_estate_tools_covenant_updated, dateStr),
                        style = MaterialTheme.typography.labelSmall,
                        color = contentCs.onSurfaceVariant,
                        modifier = Modifier.testTag("estate_admin_covenant_updated"),
                    )
                }
            }

            EstateCovenantViewer(
                state = covenantState,
                onRetry = {
                    if (runConnectedSessionAction(host.session, disconnectedMsg, onStatus) {
                            host.session.requestEstateCovenant()
                        }
                    ) {
                        retryNonce++
                    }
                },
                retryEnabled = isConnected,
                loadingTestTag = "estate_admin_covenant_loading",
                noneTestTag = "estate_admin_covenant_none",
                errorTestTag = "estate_admin_covenant_error",
                textBoxTestTag = "estate_admin_covenant_text_box",
                retryButtonModifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("estate_admin_covenant_retry_btn"),
            )

            ThemedButton(
                onClick = { showNotecardPicker = true },
                enabled = canEdit,
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("estate_admin_covenant_choose_btn"),
                playInteractionSound = false,
            ) {
                Icon(
                    imageVector = LinkpointIcons.Inventory.Notecard,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(LocalLinkpointDensity.current.itemSpacing))
                Text(stringResource(FeatureWorldToolsR.string.settings_estate_admin_covenant_choose_notecard))
            }

            AdaptiveActionButtonGroup(
                horizontalSpacing = densityTokens.listSpacing,
                modifier = Modifier.fillMaxWidth(),
            ) { itemModifier ->
                ThemedButton(
                    onClick = { confirmResetCovenant = true },
                    enabled = canEdit,
                    variant = ThemedButtonVariant.OUTLINED,
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = contentCs.error),
                    modifier = itemModifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("estate_admin_covenant_reset_btn"),
                ) {
                    Text(stringResource(FeatureWorldToolsR.string.settings_estate_admin_covenant_reset))
                }
                ThemedButton(
                    onClick = {
                        if (runConnectedSessionAction(host.session, disconnectedMsg, onStatus) {
                                host.session.requestEstateCovenant()
                            }
                        ) {
                            retryNonce++
                            onStatus(context.getString(FeatureWorldToolsR.string.settings_estate_tools_covenant_requested))
                        }
                    },
                    enabled = isConnected,
                    variant = ThemedButtonVariant.OUTLINED,
                    modifier = itemModifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("estate_admin_covenant_refresh_btn"),
                ) {
                    Text(stringResource(FeatureWorldToolsR.string.settings_estate_admin_covenant_refresh))
                }
            }
        }
    }

    if (showNotecardPicker) {
        EstateCovenantNotecardPickerSheet(
            host = host,
            onSelectNotecard = { item ->
                showNotecardPicker = false
                pendingAssignNotecard = item
            },
            onDismiss = { showNotecardPicker = false },
        )
    }

    pendingAssignNotecard?.let { item ->
        ThemedDialog(
            title = stringResource(FeatureWorldToolsR.string.settings_estate_admin_covenant_confirm_assign_title),
            onDismissRequest = { pendingAssignNotecard = null },
            confirmButton = {
                ThemedButton(
                    onClick = {
                        pendingAssignNotecard = null
                        val assetId = item.assetId ?: return@ThemedButton
                        if (runConnectedSessionAction(host.session, disconnectedMsg, onStatus) {
                                host.session.changeEstateCovenant(assetId)
                            }
                        ) {
                            retryNonce++
                            onStatus(
                                context.getString(
                                    FeatureWorldToolsR.string.settings_estate_admin_covenant_status_assigned,
                                    item.name,
                                ),
                            )
                        }
                    },
                    enabled = canEdit,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("estate_covenant_assign_confirm_btn"),
                ) {
                    Text(stringResource(FeatureWorldToolsR.string.settings_estate_admin_covenant_confirm_assign_action))
                }
            },
            dismissButton = {
                ThemedButton(
                    onClick = { pendingAssignNotecard = null },
                    variant = ThemedButtonVariant.TEXT,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("estate_covenant_assign_dismiss_btn"),
                ) {
                    Text(stringResource(ViewerResourceBridge.stringResByName("settings_cache_settings_cancel", "Cancel")))
                }
            },
        ) {
            val frostedCs = MaterialTheme.colorScheme
            Text(
                text = stringResource(
                    FeatureWorldToolsR.string.settings_estate_admin_covenant_confirm_assign_message,
                    item.name,
                ),
                style = MaterialTheme.typography.bodyMedium,
                color = frostedCs.onSurfaceVariant,
            )
        }
    }

    if (confirmResetCovenant) {
        ConfirmDestructiveDialog(
            title = stringResource(FeatureWorldToolsR.string.settings_estate_admin_covenant_confirm_reset_title),
            message = stringResource(FeatureWorldToolsR.string.settings_estate_admin_covenant_confirm_reset_message),
            confirmLabel = stringResource(FeatureWorldToolsR.string.settings_estate_admin_covenant_confirm_reset_action),
            confirmTestTag = "estate_covenant_reset_confirm_btn",
            dismissTestTag = "estate_covenant_reset_dismiss_btn",
            onDismiss = { confirmResetCovenant = false },
            onConfirm = {
                confirmResetCovenant = false
                if (runConnectedSessionAction(host.session, disconnectedMsg, onStatus) {
                        host.session.changeEstateCovenant(Messages.NULL_UUID)
                    }
                ) {
                    retryNonce++
                    onStatus(context.getString(FeatureWorldToolsR.string.settings_estate_admin_covenant_status_reset))
                }
            },
        )
    }
}

/**
 * Modal bottom sheet built on [InventoryPickerBrowserContent] filtering personal inventory
 * to notecards so estate managers can select a covenant notecard.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EstateCovenantNotecardPickerSheet(
    host: ViewerHost,
    onSelectNotecard: (InventoryItem) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val session = host.session
    val inv by session.inventory.collectAsStateWithLifecycle()
    val crawlProgress by session.inventoryCrawlProgress.collectAsStateWithLifecycle()
    val sessionState by session.state.collectAsStateWithLifecycle()
    val isConnected = sessionState == ConnectionState.CONNECTED
    val rlvaEnabled by host.rlvaEnabled.collectAsStateWithLifecycle()
    val rlvaRestrictions by session.rlvaRestrictions.collectAsStateWithLifecycle()
    val rlvaInventoryLocked = remember(rlvaEnabled, rlvaRestrictions) {
        rlvaEnabled && !session.rlva.canOpenInventory()
    }
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val title = stringResource(FeatureWorldToolsR.string.settings_estate_admin_covenant_picker_title)
    val closeCd = stringResource(FeatureWorldToolsR.string.settings_estate_admin_covenant_picker_close_cd)
    val emptyMsg = stringResource(FeatureWorldToolsR.string.settings_estate_admin_covenant_picker_empty)
    val noMatchesMsg = stringResource(FeatureWorldToolsR.string.settings_estate_admin_covenant_picker_no_matches)
    val invalidAssetMsg = stringResource(FeatureWorldToolsR.string.settings_estate_admin_covenant_picker_invalid_asset)
    var inlineFeedback by remember { mutableStateOf<AsyncActionFeedback>(AsyncActionFeedback.Idle) }

    ThemedBottomSheet(
        title = title,
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        onClose = onDismiss,
        closeTestTag = "estate_covenant_picker_close",
        closeContentDescription = closeCd,
        compactHeightScrollAdaptive = true,
        compactBodyHeaderReserve = 180.dp,
        scrollableBody = false,
        modifier = modifier.testTag("estate_covenant_notecard_picker_sheet"),
        archetype = AdaptiveSheetArchetype.CONTENT_READER,
    ) {
        InventoryPickerBrowserContent(
            inv = inv,
            isConnected = isConnected,
            isCrawling = crawlProgress.isCrawling,
            title = title,
            closeContentDescription = closeCd,
            testTagPrefix = "estate_covenant_picker",
            guardMessage = null,
            inlineFeedback = inlineFeedback,
            onDismissInlineFeedback = { inlineFeedback = AsyncActionFeedback.Idle },
            onFetchFolder = { folderId -> session.fetchInventoryFolder(folderId) },
            onDismiss = onDismiss,
            itemActionEnabled = true,
            evaluateItem = { item ->
                val valid = item.assetType == InventoryActionLogic.ASSET_NOTECARD &&
                    item.assetId != null &&
                    item.assetId != Messages.NULL_UUID
                InventoryPickerItemPresentation(
                    isEligible = valid,
                    blockedReason = if (valid) null else invalidAssetMsg,
                )
            },
            onItemClick = { item ->
                val assetId = item.assetId
                if (item.assetType == InventoryActionLogic.ASSET_NOTECARD &&
                    assetId != null &&
                    assetId != Messages.NULL_UUID
                ) {
                    inlineFeedback = AsyncActionFeedback.Idle
                    onSelectNotecard(item)
                } else {
                    inlineFeedback = AsyncActionFeedback.Error(invalidAssetMsg)
                }
            },
            folderActionFor = null,
            searchFieldModifier = Modifier.worldTextInputFocus(host.worldInput),
            emptyFolderMessage = emptyMsg,
            noSearchMatchesMessage = noMatchesMsg,
            rlvaInventoryLocked = rlvaInventoryLocked,
            onRlvaEmergencyClear = { session.clearRlvaRestrictions() },
            onRlvaDisable = { host.setRlvaEnabled(false) },
            itemFilter = { it.assetType == InventoryActionLogic.ASSET_NOTECARD },
            showHeader = false,
        )
    }
}

/**
 * Two-step dialog for composing and confirming an estate-wide instant message
 * (`EstateOwnerMessage("instantmessage", [sender, message])`) across all estate regions.
 */
@Composable
fun EstateMessageDialog(
    host: ViewerHost,
    canEdit: Boolean,
    disconnectedMsg: String,
    onDismiss: () -> Unit,
    onStatus: (String) -> Unit,
) {
    val context = LocalContext.current
    val knownNames by host.session.knownNames.collectAsStateWithLifecycle()
    var draftMessage by remember { mutableStateOf("") }
    var pendingConfirmMessage by remember { mutableStateOf<String?>(null) }

    val confirmMessage = pendingConfirmMessage
    if (confirmMessage == null) {
        ThemedDialog(
            title = stringResource(FeatureWorldToolsR.string.settings_estate_admin_estate_message_dialog_title),
            onDismissRequest = onDismiss,
            confirmButton = {
                ThemedButton(
                    onClick = {
                        val trimmed = draftMessage.trim()
                        if (trimmed.isNotEmpty()) {
                            pendingConfirmMessage = trimmed
                        }
                    },
                    enabled = canEdit && draftMessage.isNotBlank(),
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("estate_message_next_btn"),
                ) {
                    Text(stringResource(FeatureWorldToolsR.string.settings_estate_admin_estate_message_send_action))
                }
            },
            dismissButton = {
                ThemedButton(
                    onClick = onDismiss,
                    variant = ThemedButtonVariant.TEXT,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("estate_message_cancel_btn"),
                ) {
                    Text(stringResource(ViewerResourceBridge.stringResByName("settings_cache_settings_cancel", "Cancel")))
                }
            },
        ) {
            ThemedTextField(
                value = draftMessage,
                onValueChange = { draftMessage = truncateUtf8Bytes(it, 254) },
                label = { Text(stringResource(FeatureWorldToolsR.string.settings_estate_admin_estate_message_input_label)) },
                minLines = 3,
                maxLines = 5,
                enabled = canEdit,
                modifier = Modifier
                    .fillMaxWidth()
                    .worldTextInputFocus(host.worldInput)
                    .testTag("estate_message_input"),
            )
        }
    } else {
        ThemedDialog(
            title = stringResource(FeatureWorldToolsR.string.settings_estate_admin_estate_message_confirm_title),
            onDismissRequest = { pendingConfirmMessage = null },
            confirmButton = {
                ThemedButton(
                    onClick = {
                        val sender = host.session.selfId?.let { id ->
                            knownNames[id] ?: host.session.knownName(id)
                        } ?: context.getString(FeatureWorldToolsR.string.settings_estate_tools_manager_fallback)
                        pendingConfirmMessage = null
                        onDismiss()
                        if (runConnectedSessionAction(host.session, disconnectedMsg, onStatus) {
                                host.session.sendEstateMessage(sender, confirmMessage)
                            }
                        ) {
                            onStatus(context.getString(FeatureWorldToolsR.string.settings_estate_admin_estate_message_sent))
                        }
                    },
                    enabled = canEdit,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("estate_message_confirm_btn"),
                ) {
                    Text(stringResource(FeatureWorldToolsR.string.settings_estate_admin_estate_message_confirm_action))
                }
            },
            dismissButton = {
                ThemedButton(
                    onClick = { pendingConfirmMessage = null },
                    variant = ThemedButtonVariant.TEXT,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("estate_message_confirm_dismiss_btn"),
                ) {
                    Text(stringResource(ViewerResourceBridge.stringResByName("settings_cache_settings_cancel", "Cancel")))
                }
            },
        ) {
            val contentCs = MaterialTheme.colorScheme
            Text(
                text = stringResource(
                    FeatureWorldToolsR.string.settings_estate_admin_estate_message_confirm_message,
                    confirmMessage,
                ),
                style = MaterialTheme.typography.bodyMedium,
                color = contentCs.onSurfaceVariant,
            )
        }
    }
}
