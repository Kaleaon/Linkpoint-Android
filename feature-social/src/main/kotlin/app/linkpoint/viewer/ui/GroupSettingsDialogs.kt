package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.GroupInfo
import app.linkpoint.core.model.GroupInfoUpdate
import app.linkpoint.core.model.GroupProfile
import app.linkpoint.core.net.Messages
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.ContainerTone
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.opaqueContainerColors
import app.linkpoint.viewer.ui.components.AdaptiveDialogArchetype
import app.linkpoint.viewer.ui.components.ConfirmDiscardChangesDialog
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.compactChromeAdaptiveVerticalScroll
import app.linkpoint.viewer.ui.components.resolveThemedCardRuleAwareHorizontalPadding
import app.linkpoint.viewer.ui.components.themedAudioClickable
import app.linkpoint.viewer.ui.components.worldTextInputFocus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.util.UUID
import app.linkpoint.feature.social.R as FeatureSocialR

/** Dialog for updating group charter, insignia UUID, membership fee, and enrollment flags. */
@Composable
fun EditGroupInfoDialog(
    host: ViewerHost,
    group: GroupInfo,
    profile: GroupProfile?,
    onDismiss: () -> Unit,
) {
    val connectionState by host.session.state.collectAsStateWithLifecycle()
    val isConnected = connectionState == ConnectionState.CONNECTED
    val defaults = resolveEditGroupInfoDefaults(profile)
    var charter by rememberSaveable(group.id, defaults.charterKey) { mutableStateOf(defaults.charter) }
    var insigniaText by rememberSaveable(group.id, defaults.insigniaKey) { mutableStateOf(defaults.insigniaText) }
    var feeText by rememberSaveable(group.id, defaults.feeKey) { mutableStateOf(defaults.feeText) }
    var openEnrollment by rememberSaveable(group.id, defaults.openEnrollmentKey) { mutableStateOf(defaults.openEnrollment) }
    var showInList by rememberSaveable(group.id, defaults.showInListKey) { mutableStateOf(defaults.showInList) }
    var maturePublish by rememberSaveable(group.id, defaults.maturePublishKey) { mutableStateOf(defaults.maturePublish) }
    var insigniaError by remember { mutableStateOf<String?>(null) }
    var feeError by remember { mutableStateOf<String?>(null) }
    var submitError by remember { mutableStateOf<String?>(null) }
    var showInsigniaPicker by remember(group.id) { mutableStateOf(false) }
    var showDiscardConfirm by remember(group.id) { mutableStateOf(false) }
    val hasUnsavedChanges = charter != defaults.charter ||
        insigniaText != defaults.insigniaText ||
        feeText != defaults.feeText ||
        openEnrollment != defaults.openEnrollment ||
        showInList != defaults.showInList ||
        maturePublish != defaults.maturePublish
    val context = LocalContext.current
    val invalidInsigniaMsg = stringResource(FeatureSocialR.string.group_create_invalid_insignia)
    val invalidFeeMsg = stringResource(FeatureSocialR.string.group_create_invalid_fee)
    val disconnectedMsg = stringResource(ViewerResourceBridge.stringResByName("shell_reconnecting_action_unavailable", "Reconnecting to simulator. Please wait until connected."))
    val saveFailedMsg = stringResource(FeatureSocialR.string.group_edit_info_save_failed)

    ThemedDialog(
        title = stringResource(FeatureSocialR.string.group_edit_info_title, group.name.ifBlank { "—" }),
        onDismissRequest = onDismiss,
        canDismiss = !hasUnsavedChanges,
        onDismissBlocked = { showDiscardConfirm = true },
        archetype = AdaptiveDialogArchetype.STANDARD,
        scrollableBody = false,
        confirmButton = {
            ThemedButton(
                onClick = {
                    val trimmedInsignia = insigniaText.trim()
                    val insigniaUuid = if (trimmedInsignia.isEmpty()) {
                        Messages.NULL_UUID
                    } else {
                        runCatching { UUID.fromString(trimmedInsignia) }.getOrNull()
                    }
                    if (insigniaUuid == null) {
                        insigniaError = invalidInsigniaMsg
                        return@ThemedButton
                    }
                    val parsedFee = feeText.trim().ifEmpty { "0" }.toIntOrNull()
                    if (parsedFee == null || parsedFee < 0) {
                        feeError = invalidFeeMsg
                        return@ThemedButton
                    }
                    submitError = null
                    val succeeded = try {
                        runConnectedSessionAction(
                            session = host.session,
                            disconnectedMessage = disconnectedMsg,
                            onDisconnected = { submitError = it },
                        ) {
                            host.session.updateGroupInfo(
                                GroupInfoUpdate(
                                    groupId = group.id,
                                    charter = charter,
                                    showInList = showInList,
                                    insigniaId = insigniaUuid,
                                    membershipFee = parsedFee,
                                    openEnrollment = openEnrollment,
                                    allowPublish = profile?.allowPublish ?: true,
                                    maturePublish = maturePublish,
                                ),
                            )
                        }
                    } catch (ce: CancellationException) {
                        throw ce
                    } catch (e: Exception) {
                        submitError = e.toUserFacingError(
                            context = context,
                            fallbackMessage = saveFailedMsg,
                            logTag = "GroupAdminPanels",
                        )
                        false
                    }
                    if (succeeded) {
                        onDismiss()
                    }
                },
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("group_edit_info_save_button"),
            ) {
                Text(stringResource(FeatureSocialR.string.group_edit_info_save))
            }
        },
        dismissButton = {
            ThemedButton(
                onClick = { if (hasUnsavedChanges) showDiscardConfirm = true else onDismiss() },
                variant = ThemedButtonVariant.TEXT,
                modifier = Modifier.defaultMinSize(minHeight = 48.dp),
            ) {
                Text(stringResource(ViewerResourceBridge.stringResByName("action_cancel", "Cancel")))
            }
        },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .compactChromeAdaptiveVerticalScroll(),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            if (!isConnected) {
                SimulatorReconnectingBanner(testTag = "group_edit_info_reconnecting_banner")
            }
            ThemedTextField(
                value = charter,
                onValueChange = {
                    charter = it
                    submitError = null
                },
                label = { Text(stringResource(FeatureSocialR.string.group_create_charter_label)) },
                minLines = 3,
                maxLines = 6,
                modifier = Modifier
                    .fillMaxWidth()
                    .worldTextInputFocus(host.worldInput)
                    .testTag("group_edit_charter_input"),
            )
            GroupInsigniaEditCard(
                host = host,
                insigniaText = insigniaText,
                insigniaError = insigniaError,
                onInsigniaTextChange = {
                    insigniaText = it
                    insigniaError = null
                    submitError = null
                },
                onPick = { showInsigniaPicker = true },
                onClear = {
                    insigniaText = ""
                    insigniaError = null
                    submitError = null
                },
                previewTag = "group_edit_insignia_preview",
                pickTag = "group_edit_insignia_choose",
                clearTag = "group_edit_insignia_clear",
                manualToggleTag = "group_edit_insignia_manual_toggle",
                inputTag = "group_edit_insignia_input",
            )
            ThemedTextField(
                value = feeText,
                onValueChange = {
                    feeText = it
                    feeError = null
                    submitError = null
                },
                label = { Text(stringResource(FeatureSocialR.string.group_create_fee_label)) },
                errorMessage = feeError,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .worldTextInputFocus(host.worldInput)
                    .testTag("group_edit_fee_input"),
            )
            GroupAdminSwitchRow(
                label = stringResource(FeatureSocialR.string.group_create_open_enrollment),
                description = stringResource(FeatureSocialR.string.group_create_open_enrollment_desc),
                checked = openEnrollment,
                onCheckedChange = {
                    openEnrollment = it
                    submitError = null
                },
            )
            GroupAdminSwitchRow(
                label = stringResource(FeatureSocialR.string.group_create_show_in_search),
                description = stringResource(FeatureSocialR.string.group_create_show_in_search_desc),
                checked = showInList,
                onCheckedChange = {
                    showInList = it
                    submitError = null
                },
            )
            GroupAdminSwitchRow(
                label = stringResource(FeatureSocialR.string.group_create_mature),
                description = stringResource(FeatureSocialR.string.group_create_mature_desc),
                checked = maturePublish,
                onCheckedChange = {
                    maturePublish = it
                    submitError = null
                },
            )
            if (submitError != null) {
                ThemedInlineStatusBanner(
                    message = submitError.orEmpty(),
                    tone = StatusBadgeTone.ERROR,
                    textStyle = MaterialTheme.typography.bodySmall,
                    liveRegionMode = LiveRegionMode.Assertive,
                    modifier = Modifier.testTag("group_edit_info_error"),
                )
            }
        }
    }

    if (showInsigniaPicker) {
        InventoryTexturePickerDialog(
            host = host,
            slot = ProfilePortraitSlot.SECOND_LIFE,
            titleOverride = stringResource(ViewerResourceBridge.stringResByName("group_insignia_picker_title", "Choose Group Insignia")),
            onSelectTexture = { selectedUuid ->
                insigniaText = selectedUuid?.toString().orEmpty()
                insigniaError = null
                submitError = null
                showInsigniaPicker = false
            },
            onDismiss = { showInsigniaPicker = false },
        )
    }

    if (showDiscardConfirm) {
        ConfirmDiscardChangesDialog(
            onDiscard = {
                showDiscardConfirm = false
                onDismiss()
            },
            onKeepEditing = { showDiscardConfirm = false },
            discardTestTag = "group_edit_info_discard_confirm",
            keepEditingTestTag = "group_edit_info_discard_keep_editing",
        )
    }
}

/**
 * Dialog for founding a new Second Life group with an explicit L$100 creation fee warning
 * and confirmation step before sending `CreateGroupRequest`.
 */
@Composable
fun CreateGroupDialog(
    host: ViewerHost,
    onDismiss: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val scope = rememberCoroutineScope()

    var name by rememberSaveable { mutableStateOf("") }
    var charter by rememberSaveable { mutableStateOf("") }
    var insigniaText by rememberSaveable { mutableStateOf("") }
    var feeText by rememberSaveable { mutableStateOf("0") }
    var openEnrollment by rememberSaveable { mutableStateOf(true) }
    var showInList by rememberSaveable { mutableStateOf(true) }
    var maturePublish by rememberSaveable { mutableStateOf(false) }

    var nameError by remember { mutableStateOf<String?>(null) }
    var insigniaError by remember { mutableStateOf<String?>(null) }
    var feeError by remember { mutableStateOf<String?>(null) }
    var submitError by remember { mutableStateOf<String?>(null) }
    var submitting by remember { mutableStateOf(false) }
    var showInsigniaPicker by remember { mutableStateOf(false) }
    var showFeeConfirm by remember { mutableStateOf(false) }
    var showDiscardConfirm by remember { mutableStateOf(false) }
    val hasUnsavedChanges = name.isNotEmpty() ||
        charter.isNotEmpty() ||
        insigniaText.isNotEmpty() ||
        feeText != "0" ||
        !openEnrollment ||
        !showInList ||
        maturePublish

    val context = LocalContext.current
    val nameRequiredMsg = stringResource(FeatureSocialR.string.group_create_name_required)
    val invalidInsigniaMsg = stringResource(FeatureSocialR.string.group_create_invalid_insignia)
    val invalidFeeMsg = stringResource(FeatureSocialR.string.group_create_invalid_fee)
    val genericFailMsg = stringResource(FeatureSocialR.string.group_create_failed)

    ThemedDialog(
        title = stringResource(FeatureSocialR.string.group_create_title),
        onDismissRequest = { if (!submitting) onDismiss() },
        canDismiss = !submitting && !hasUnsavedChanges,
        onDismissBlocked = {
            if (!submitting && hasUnsavedChanges) {
                showDiscardConfirm = true
            }
        },
        archetype = AdaptiveDialogArchetype.STANDARD,
        scrollableBody = false,
        confirmButton = {
            ThemedButton(
                enabled = !submitting,
                onClick = {
                    if (name.trim().isEmpty()) {
                        nameError = nameRequiredMsg
                        return@ThemedButton
                    }
                    val trimmedInsignia = insigniaText.trim()
                    if (trimmedInsignia.isNotEmpty() && runCatching { UUID.fromString(trimmedInsignia) }.isFailure) {
                        insigniaError = invalidInsigniaMsg
                        return@ThemedButton
                    }
                    val parsedFee = feeText.trim().ifEmpty { "0" }.toIntOrNull()
                    if (parsedFee == null || parsedFee < 0) {
                        feeError = invalidFeeMsg
                        return@ThemedButton
                    }
                    showFeeConfirm = true
                },
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("group_create_submit_button"),
            ) {
                Text(stringResource(FeatureSocialR.string.group_create_submit))
            }
        },
        dismissButton = {
            ThemedButton(
                enabled = !submitting,
                onClick = {
                    if (!submitting) {
                        if (hasUnsavedChanges) showDiscardConfirm = true else onDismiss()
                    }
                },
                variant = ThemedButtonVariant.TEXT,
                modifier = Modifier.defaultMinSize(minHeight = 48.dp),
            ) {
                Text(stringResource(ViewerResourceBridge.stringResByName("action_cancel", "Cancel")))
            }
        },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .compactChromeAdaptiveVerticalScroll(),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            val feeNoticeColors = cs.opaqueContainerColors(ContainerTone.SECONDARY)
            ThemedSurface(
                shape = LocalLinkpointLook.current.tileShape,
                containerColor = feeNoticeColors.container,
            ) {
                Text(
                    text = stringResource(FeatureSocialR.string.group_create_fee_notice),
                    style = MaterialTheme.typography.bodySmall,
                    color = feeNoticeColors.content,
                    modifier = Modifier.padding(LocalLinkpointDensity.current.listSpacing),
                )
            }
            ThemedTextField(
                value = name,
                onValueChange = {
                    name = it
                    nameError = null
                    submitError = null
                },
                enabled = !submitting,
                label = { Text(stringResource(FeatureSocialR.string.group_create_name_label)) },
                errorMessage = nameError,
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .worldTextInputFocus(host.worldInput)
                    .testTag("group_create_name_input"),
            )
            ThemedTextField(
                value = charter,
                onValueChange = { charter = it },
                enabled = !submitting,
                label = { Text(stringResource(FeatureSocialR.string.group_create_charter_label)) },
                minLines = 2,
                maxLines = 4,
                modifier = Modifier
                    .fillMaxWidth()
                    .worldTextInputFocus(host.worldInput),
            )
            GroupInsigniaEditCard(
                host = host,
                insigniaText = insigniaText,
                insigniaError = insigniaError,
                onInsigniaTextChange = {
                    insigniaText = it
                    insigniaError = null
                    submitError = null
                },
                onPick = { showInsigniaPicker = true },
                onClear = {
                    insigniaText = ""
                    insigniaError = null
                    submitError = null
                },
                previewTag = "group_create_insignia_preview",
                pickTag = "group_create_insignia_choose",
                clearTag = "group_create_insignia_clear",
                manualToggleTag = "group_create_insignia_manual_toggle",
                inputTag = "group_create_insignia_input",
                enabled = !submitting,
            )
            ThemedTextField(
                value = feeText,
                onValueChange = {
                    feeText = it
                    feeError = null
                },
                enabled = !submitting,
                label = { Text(stringResource(FeatureSocialR.string.group_create_fee_label)) },
                errorMessage = feeError,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .worldTextInputFocus(host.worldInput),
            )
            GroupAdminSwitchRow(
                label = stringResource(FeatureSocialR.string.group_create_open_enrollment),
                description = stringResource(FeatureSocialR.string.group_create_open_enrollment_desc),
                checked = openEnrollment,
                enabled = !submitting,
                onCheckedChange = { openEnrollment = it },
            )
            GroupAdminSwitchRow(
                label = stringResource(FeatureSocialR.string.group_create_show_in_search),
                description = stringResource(FeatureSocialR.string.group_create_show_in_search_desc),
                checked = showInList,
                enabled = !submitting,
                onCheckedChange = { showInList = it },
            )
            GroupAdminSwitchRow(
                label = stringResource(FeatureSocialR.string.group_create_mature),
                description = stringResource(FeatureSocialR.string.group_create_mature_desc),
                checked = maturePublish,
                enabled = !submitting,
                onCheckedChange = { maturePublish = it },
            )
            if (submitError != null) {
                ThemedInlineStatusBanner(
                    message = submitError.orEmpty(),
                    tone = StatusBadgeTone.ERROR,
                    textStyle = MaterialTheme.typography.bodySmall,
                    liveRegionMode = LiveRegionMode.Assertive,
                    modifier = Modifier.testTag("group_create_error"),
                )
            }
        }
    }

    if (showInsigniaPicker && !submitting) {
        InventoryTexturePickerDialog(
            host = host,
            slot = ProfilePortraitSlot.SECOND_LIFE,
            titleOverride = stringResource(ViewerResourceBridge.stringResByName("group_insignia_picker_title", "Choose Group Insignia")),
            onSelectTexture = { selectedUuid ->
                insigniaText = selectedUuid?.toString().orEmpty()
                insigniaError = null
                submitError = null
                showInsigniaPicker = false
            },
            onDismiss = { showInsigniaPicker = false },
        )
    }

    if (showFeeConfirm) {
        ThemedDialog(
            title = stringResource(FeatureSocialR.string.group_create_confirm_title, name.trim()),
            onDismissRequest = { showFeeConfirm = false },
            confirmButton = {
                ThemedButton(
                    onClick = {
                        showFeeConfirm = false
                        submitting = true
                        submitError = null
                        val insigniaUuid = insigniaText.trim().takeIf { it.isNotEmpty() }
                            ?.let { runCatching { UUID.fromString(it) }.getOrNull() }
                            ?: Messages.NULL_UUID
                        val parsedFee = feeText.trim().ifEmpty { "0" }.toIntOrNull()?.coerceAtLeast(0) ?: 0
                        val _ = scope.launch {
                            try {
                                val res = host.session.createGroup(
                                    name = name.trim(),
                                    charter = charter,
                                    showInList = showInList,
                                    insigniaId = insigniaUuid,
                                    membershipFee = parsedFee,
                                    openEnrollment = openEnrollment,
                                    allowPublish = true,
                                    maturePublish = maturePublish,
                                )
                                submitting = false
                                if (res.success) {
                                    onDismiss()
                                } else {
                                    submitError = res.message.ifBlank { genericFailMsg }
                                }
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                submitting = false
                                submitError = e.toUserFacingError(
                                    context = context,
                                    fallbackMessage = genericFailMsg,
                                    logTag = "GroupAdminPanels",
                                )
                            }
                        }
                    },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("group_create_confirm_button"),
                ) {
                    Text(stringResource(FeatureSocialR.string.group_create_confirm_action))
                }
            },
            dismissButton = {
                ThemedButton(
                    onClick = { showFeeConfirm = false },
                    variant = ThemedButtonVariant.TEXT,
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                ) {
                    Text(stringResource(ViewerResourceBridge.stringResByName("action_cancel", "Cancel")))
                }
            },
        ) {
            Text(stringResource(FeatureSocialR.string.group_create_confirm_body, name.trim()))
        }
    }

    if (showDiscardConfirm && !submitting) {
        ConfirmDiscardChangesDialog(
            onDiscard = {
                showDiscardConfirm = false
                onDismiss()
            },
            onKeepEditing = { showDiscardConfirm = false },
            discardTestTag = "group_create_discard_confirm",
            keepEditingTestTag = "group_create_discard_keep_editing",
        )
    }
}

@Composable
private fun GroupInsigniaEditCard(
    host: ViewerHost,
    insigniaText: String,
    insigniaError: String?,
    onInsigniaTextChange: (String) -> Unit,
    onPick: () -> Unit,
    onClear: () -> Unit,
    previewTag: String,
    pickTag: String,
    clearTag: String,
    manualToggleTag: String,
    inputTag: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val cs = MaterialTheme.colorScheme
    val densityTokens = LocalLinkpointLook.current.densityTokens
    val inventory by host.session.inventory.collectAsStateWithLifecycle()
    val previewTextureId = remember(insigniaText) { parseOptionalUuid(insigniaText).getOrNull() }
    val resolvedTextureName = remember(inventory, previewTextureId) {
        BuildStudioTextureLogic.resolveAssetDisplayName(inventory, previewTextureId)
    }
    var showManualUuid by rememberSaveable(inputTag) { mutableStateOf(false) }
    val isManualUuidVisible = showManualUuid || insigniaError != null
    val title = stringResource(FeatureSocialR.string.group_insignia_title)
    val subtitle = resolvedTextureName
        ?: previewTextureId?.toString()?.take(8)?.plus("…")
        ?: stringResource(ViewerResourceBridge.stringResByName("group_insignia_not_set", "No insignia selected"))

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
    ) {
        ThemedSurface(
            role = ThemedSurfaceRole.CARD,
            containerColor = cs.surfaceContainerLow,
            enabled = enabled,
            modifier = Modifier.fillMaxWidth(),
        ) {
            val contentCs = MaterialTheme.colorScheme
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(
                        horizontal = resolveThemedCardRuleAwareHorizontalPadding(
                            look = LocalLinkpointLook.current,
                            defaultHorizontal = densityTokens.cardPadding,
                        ),
                        vertical = densityTokens.cardPadding,
                    ),
                horizontalArrangement = Arrangement.spacedBy(densityTokens.sectionSpacing),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ProfileTexturePreview(
                    host = host,
                    textureId = previewTextureId,
                    contentDescription = title,
                    isAvatarPortrait = false,
                    previewSize = 64.dp,
                    modifier = Modifier
                        .size(64.dp)
                        .themedAudioClickable(enabled = enabled, role = Role.Button, onClick = onPick)
                        .testTag(previewTag),
                )
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
                ) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Medium,
                    )
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = contentCs.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
                        verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
                    ) {
                        ThemedButton(
                            onClick = onPick,
                            enabled = enabled,
                            variant = ThemedButtonVariant.TONAL,
                            contentPadding = PaddingValues(
                                horizontal = resolveThemedCardRuleAwareHorizontalPadding(
                                    look = LocalLinkpointLook.current,
                                    defaultHorizontal = LocalLinkpointDensity.current.screenPadding,
                                ),
                                vertical = LocalLinkpointDensity.current.compactSpacing,
                            ),
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag(pickTag),
                        ) {
                            Text(
                                text = stringResource(FeatureSocialR.string.group_insignia_choose),
                                style = MaterialTheme.typography.labelMedium,
                            )
                        }
                        if (insigniaText.isNotBlank()) {
                            ThemedButton(
                                onClick = onClear,
                                enabled = enabled,
                                variant = ThemedButtonVariant.TEXT,
                                modifier = Modifier
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag(clearTag),
                            ) {
                                Text(
                                    text = stringResource(FeatureSocialR.string.group_insignia_clear),
                                    style = MaterialTheme.typography.labelMedium,
                                )
                            }
                        }
                    }
                }
            }
        }
        ThemedButton(
            onClick = { showManualUuid = !isManualUuidVisible },
            enabled = enabled,
            variant = ThemedButtonVariant.TEXT,
            modifier = Modifier
                .defaultMinSize(minHeight = 48.dp)
                .testTag(manualToggleTag),
        ) {
            Text(
                stringResource(
                    if (isManualUuidVisible) {
                        FeatureSocialR.string.group_insignia_manual_uuid_hide
                    } else {
                        FeatureSocialR.string.group_insignia_manual_uuid_show
                    },
                ),
            )
        }
        if (isManualUuidVisible) {
            ThemedTextField(
                value = insigniaText,
                onValueChange = onInsigniaTextChange,
                enabled = enabled,
                label = { Text(stringResource(FeatureSocialR.string.group_create_insignia_label)) },
                errorMessage = insigniaError,
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .worldTextInputFocus(host.worldInput)
                    .testTag(inputTag),
            )
        }
    }
}

@Composable
fun GroupAdminSwitchRow(
    label: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    description: String? = null,
    enabled: Boolean = true,
) {
    ThemedSwitchRow(
        title = label,
        summary = description,
        checked = checked,
        enabled = enabled,
        onCheckedChange = onCheckedChange,
        modifier = modifier,
    )
}
