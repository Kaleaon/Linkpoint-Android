package app.linkpoint.viewer.ui

import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.DirPeopleResult
import app.linkpoint.core.model.Friend
import app.linkpoint.core.model.ParcelAccessEntry
import app.linkpoint.core.model.ParcelFlags
import app.linkpoint.core.model.ParcelInfo
import app.linkpoint.core.model.ParcelUpdateFlags
import app.linkpoint.core.model.SessionNoticeReason
import app.linkpoint.core.model.TerraformAction
import app.linkpoint.core.net.Messages
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.util.runCatchingCancellable
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.AdaptiveContentActionRow
import app.linkpoint.viewer.ui.components.AsyncActionFeedback
import app.linkpoint.viewer.ui.components.ConfirmDestructiveDialog
import app.linkpoint.viewer.ui.components.ThemedAccordionBodyContainer
import app.linkpoint.viewer.ui.components.ThemedAccordionSection
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import app.linkpoint.viewer.ui.components.themedAudioClickable
import app.linkpoint.viewer.ui.crystal.CrystalLoader
import app.linkpoint.viewer.ui.crystal.CrystalLoaderVariant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.util.UUID
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

// Uses ResidentPicker.kt helpers (resolveResidentDisplayName falls back to "Loading resident...").

/**
 * Full Land / Parcel Administration & Terraform tool, adapted to all 6 Linkpoint layout packs.
 */
class ParcelAdminScreenState(
    val host: ViewerHost,
    val ctx: android.content.Context,
    val scope: kotlinx.coroutines.CoroutineScope,
    draftState: MutableState<ParcelEditDraft?>,
    residentQueryState: MutableState<String>,
    addUuidTextState: MutableState<String>,
) {
    var p: ParcelInfo? = null
    var canManage: Boolean = false
    var rlvaLandEditBlockReason by mutableStateOf<SessionNoticeReason?>(null)

    internal fun parcelMutationErrorMessage(): String = host.session.rlvaLandEditBlockReason(rlvaEnabled = host.rlvaEnabled.value)
        ?.formatLocalized(ctx)
        ?: ctx.getString(FeatureWorldToolsR.string.settings_parcel_admin_not_authorized)

    var draft by draftState
    var autoReturnError by mutableStateOf<String?>(null)
    var passPriceErrorRes by mutableStateOf<Int?>(null)
    var passHoursErrorRes by mutableStateOf<Int?>(null)
    var selectedOwnerIds by mutableStateOf<Set<UUID>>(emptySet())
    var residentQuery by residentQueryState
    var addUuidText by addUuidTextState
    var showUuidFallback by mutableStateOf(false)
    var selectedResident by mutableStateOf<ResidentSuggestion?>(null)
    var residentSearchError by mutableStateOf<String?>(null)
    var addUuidError by mutableStateOf<String?>(null)
    var actionFeedback by mutableStateOf<AsyncActionFeedback>(AsyncActionFeedback.Idle)
    var retryAction by mutableStateOf<(() -> Unit)?>(null)
    var savingAction by mutableStateOf<ParcelSaveAction?>(null)
    val saving: Boolean
        get() = savingAction != null
    var pendingReturnType by mutableStateOf<Long?>(null)
    var pendingReturnSelectedIds by mutableStateOf<List<UUID>?>(null)
    var pendingBanTarget by mutableStateOf<PendingParcelBanTarget?>(null)
    var activeTexturePickerTarget by mutableStateOf<ParcelTexturePickerTarget?>(null)
    var showBudgetInspector by mutableStateOf(false)
    var showEditDetails by mutableStateOf(true)

    var landToolMode by mutableStateOf(ParcelLandToolMode.PARCEL_BOUNDS)
    var terraformAction by mutableStateOf(TerraformAction.FLATTEN)
    var brushSize by mutableIntStateOf(1)
    var brushRadius by mutableFloatStateOf(4f)

    fun awaitParcelConfirmation(
        action: ParcelSaveAction,
        revBefore: Long,
        confirmedMessageRes: Int,
        onConfirmed: () -> Unit,
        onRetry: () -> Unit,
    ) {
        savingAction = action
        retryAction = null
        actionFeedback = AsyncActionFeedback.Running(ctx.getString(FeatureWorldToolsR.string.settings_parcel_admin_saving_changes))
        scope.launch {
            try {
                val confirmed =
                    withTimeoutOrNull(5_000L) {
                        host.session.parcelPropertiesRevision.first { it > revBefore }
                    }
                if (confirmed != null) {
                    onConfirmed()
                    actionFeedback = AsyncActionFeedback.Success(ctx.getString(confirmedMessageRes))
                    retryAction = null
                } else {
                    actionFeedback = AsyncActionFeedback.Error(ctx.getString(FeatureWorldToolsR.string.settings_parcel_admin_save_timeout))
                    retryAction = onRetry
                }
            } catch (e: CancellationException) {
                throw e
            } finally {
                savingAction = null
            }
        }
    }

    fun saveParcelProperties(
        action: ParcelSaveAction,
        updateFlags: Long,
        confirmedMessageRes: Int,
        overrideLandingLocation: Vec3 = p?.userLocation ?: Vec3.ZERO,
        overrideLandingLookAt: Vec3 = p?.userLookAt ?: Vec3(1f, 0f, 0f),
        overrideLandingType: Int = p?.landingType ?: 0,
        overridePassPrice: Int = p?.passPrice ?: 0,
        overridePassHours: Float = p?.passHours ?: 0f,
    ) {
        val currentDraft = draft ?: p?.let(ParcelEditDraft::fromParcel) ?: return
        val retrySave: () -> Unit = {
            saveParcelProperties(
                action = action,
                updateFlags = updateFlags,
                confirmedMessageRes = confirmedMessageRes,
                overrideLandingLocation = overrideLandingLocation,
                overrideLandingLookAt = overrideLandingLookAt,
                overrideLandingType = overrideLandingType,
                overridePassPrice = overridePassPrice,
                overridePassHours = overridePassHours,
            )
        }
        if (host.session.state.value != ConnectionState.CONNECTED) {
            retryAction = retrySave
            actionFeedback = AsyncActionFeedback.Error(ctx.getString(UiComponentsR.string.shell_reconnecting_action_unavailable))
            return
        }
        val liveParcel = host.session.parcel.value
        if (liveParcel == null || liveParcel.localId != currentDraft.localId) {
            retryAction = null
            actionFeedback = AsyncActionFeedback.Error(
                if (liveParcel == null) {
                    ctx.getString(FeatureWorldToolsR.string.settings_parcel_admin_waiting_for_parcel_data_from)
                } else {
                    ctx.getString(
                        FeatureWorldToolsR.string.settings_parcel_admin_parcel_switched_notice,
                        liveParcel.name.ifBlank { ctx.getString(FeatureWorldToolsR.string.settings_parcel_admin_parcel_fallback_with_id, liveParcel.localId) },
                    )
                },
            )
            return
        }
        if (!canManage || !host.session.canManageParcel(liveParcel)) {
            retryAction = null
            actionFeedback = AsyncActionFeedback.Error(parcelMutationErrorMessage())
            return
        }
        val revBefore = host.session.parcelPropertiesRevision.value
        val includeMusicUrl = (updateFlags and ParcelUpdateFlags.MUSIC_URL) != 0L
        val includeMediaUrl = (updateFlags and ParcelUpdateFlags.MEDIA_URL) != 0L
        val includeMediaId = (updateFlags and ParcelUpdateFlags.MEDIA_ID) != 0L
        val includeMediaAutoScale = (updateFlags and ParcelUpdateFlags.MEDIA_AUTO_SCALE) != 0L
        val includeExtendedMedia =
            action == ParcelSaveAction.MEDIA || includeMediaId || includeMediaAutoScale
        val includeCategory = (updateFlags and ParcelUpdateFlags.CATEGORY) != 0L
        val includeSnapshotId = (updateFlags and ParcelUpdateFlags.SNAPSHOT_ID) != 0L
        val sent =
            host.session.updateParcelProperties(
                name = currentDraft.name,
                description = currentDraft.description,
                musicUrl = if (includeMusicUrl) currentDraft.musicUrl else liveParcel.musicUrl,
                mediaUrl = if (includeMediaUrl) currentDraft.mediaUrl else liveParcel.mediaUrl,
                parcelFlags = currentDraft.flags,
                passPrice = overridePassPrice,
                passHours = overridePassHours,
                updateFlags = updateFlags,
                userLocation = overrideLandingLocation,
                userLookAt = overrideLandingLookAt,
                landingType = overrideLandingType,
                obscureMusic = if (includeExtendedMedia && includeMusicUrl) currentDraft.obscureMusic else liveParcel.obscureMusic,
                obscureMedia = if (includeExtendedMedia && includeMediaUrl) currentDraft.obscureMedia else liveParcel.obscureMedia,
                mediaId = if (includeMediaId) {
                    currentDraft.mediaTextureId ?: Messages.NULL_UUID
                } else {
                    liveParcel.media?.mediaId ?: Messages.NULL_UUID
                },
                mediaAutoScale = if (includeMediaAutoScale) {
                    currentDraft.mediaAutoScale
                } else {
                    liveParcel.media?.autoScale ?: true
                },
                mediaType = if (includeExtendedMedia) {
                    currentDraft.mediaType
                } else {
                    liveParcel.media?.type.orEmpty()
                },
                mediaDescription = if (includeExtendedMedia) {
                    currentDraft.mediaDescription
                } else {
                    liveParcel.media?.description.orEmpty()
                },
                mediaWidth = if (includeExtendedMedia) {
                    normalizeParcelMediaDimension(currentDraft.mediaWidthText)
                } else {
                    liveParcel.media?.width ?: 0
                },
                mediaHeight = if (includeExtendedMedia) {
                    normalizeParcelMediaDimension(currentDraft.mediaHeightText)
                } else {
                    liveParcel.media?.height ?: 0
                },
                mediaLoop = if (includeExtendedMedia) {
                    currentDraft.mediaLoop
                } else {
                    liveParcel.media?.loop ?: false
                },
                category = if (includeCategory) currentDraft.searchCategory.code else liveParcel.category,
                snapshotId = if (includeSnapshotId) {
                    currentDraft.snapshotId ?: Messages.NULL_UUID
                } else {
                    liveParcel.snapshotId ?: Messages.NULL_UUID
                },
                seeAvatars = if (action == ParcelSaveAction.FLAGS) currentDraft.seeAvatars else liveParcel.seeAvatars,
                anyAvSounds = if (action == ParcelSaveAction.MEDIA) currentDraft.anyAvSounds else liveParcel.anyAvSounds,
                groupAvSounds = if (action == ParcelSaveAction.MEDIA) currentDraft.groupAvSounds else liveParcel.groupAvSounds,
            )
        if (!sent) {
            retryAction = null
            actionFeedback = AsyncActionFeedback.Error(parcelMutationErrorMessage())
            return
        }
        awaitParcelConfirmation(
            action = action,
            revBefore = revBefore,
            confirmedMessageRes = confirmedMessageRes,
            onConfirmed = {
                draft = (draft ?: currentDraft).clearDirtyForUpdateFlags(
                    updateFlags = updateFlags,
                    confirmedParcel = host.session.parcel.value,
                )
            },
            onRetry = retrySave,
        )
    }

    fun applyAutoReturnTimer() {
        val currentDraft = draft ?: p?.let(ParcelEditDraft::fromParcel) ?: return
        if (host.session.state.value != ConnectionState.CONNECTED) {
            retryAction = { applyAutoReturnTimer() }
            actionFeedback = AsyncActionFeedback.Error(ctx.getString(UiComponentsR.string.shell_reconnecting_action_unavailable))
            return
        }
        val liveParcel = host.session.parcel.value
        if (liveParcel == null || liveParcel.localId != currentDraft.localId) {
            retryAction = null
            actionFeedback = AsyncActionFeedback.Error(
                if (liveParcel == null) {
                    ctx.getString(FeatureWorldToolsR.string.settings_parcel_admin_waiting_for_parcel_data_from)
                } else {
                    ctx.getString(
                        FeatureWorldToolsR.string.settings_parcel_admin_parcel_switched_notice,
                        liveParcel.name.ifBlank { ctx.getString(FeatureWorldToolsR.string.settings_parcel_admin_parcel_fallback_with_id, liveParcel.localId) },
                    )
                },
            )
            return
        }
        if (!canManage || !host.session.canManageParcel(liveParcel)) {
            retryAction = null
            actionFeedback = AsyncActionFeedback.Error(parcelMutationErrorMessage())
            return
        }
        val minutes = currentDraft.autoReturnText.trim().toIntOrNull()?.takeIf { it >= 0 }
        if (minutes == null) {
            autoReturnError = ctx.getString(FeatureWorldToolsR.string.settings_parcel_admin_auto_return_invalid)
            return
        }
        autoReturnError = null
        val revBefore = host.session.parcelPropertiesRevision.value
        if (!host.session.setParcelAutoReturn(minutes)) {
            retryAction = null
            actionFeedback = AsyncActionFeedback.Error(parcelMutationErrorMessage())
            return
        }
        awaitParcelConfirmation(
            action = ParcelSaveAction.AUTO_RETURN,
            revBefore = revBefore,
            confirmedMessageRes = FeatureWorldToolsR.string.settings_parcel_admin_auto_return_confirmed,
            onConfirmed = {
                draft = (draft ?: currentDraft).clearDirtyForAutoReturn(
                    confirmedParcel = host.session.parcel.value,
                )
            },
            onRetry = { applyAutoReturnTimer() },
        )
    }

    fun highlightParcelObjects(
        returnType: Long,
        ownerIds: List<UUID> = emptyList(),
        label: String = "",
        primCount: Int? = null,
    ) {
        val retryHighlight: () -> Unit = {
            highlightParcelObjects(
                returnType = returnType,
                ownerIds = ownerIds,
                label = label,
                primCount = primCount,
            )
        }
        val selected = runCatching {
            host.session.selectParcelObjects(
                returnType = returnType,
                ownerIds = ownerIds,
                label = label,
                primCount = primCount,
            )
        }.getOrElse { err ->
            if (err is CancellationException) throw err
            retryAction = retryHighlight
            actionFeedback = AsyncActionFeedback.Error(ctx.getString(UiComponentsR.string.shell_reconnecting_action_unavailable))
            return
        }
        if (selected) {
            if (actionFeedback is AsyncActionFeedback.Error) {
                actionFeedback = AsyncActionFeedback.Idle
                retryAction = null
            }
        } else {
            retryAction = null
            actionFeedback = AsyncActionFeedback.Error(parcelMutationErrorMessage())
        }
    }

    fun requestParcelRefresh(request: () -> Unit) {
        val retryRefresh: () -> Unit = { requestParcelRefresh(request) }
        runCatching(request).fold(
            onSuccess = {
                if (actionFeedback is AsyncActionFeedback.Error) {
                    actionFeedback = AsyncActionFeedback.Idle
                    retryAction = null
                }
            },
            onFailure = { err ->
                if (err is CancellationException) throw err
                retryAction = retryRefresh
                actionFeedback = AsyncActionFeedback.Error(ctx.getString(UiComponentsR.string.shell_reconnecting_action_unavailable))
            },
        )
    }
}

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun ParcelAdminScreenState.ConfirmationDialogs(
    p: ParcelInfo?,
    bannedList: List<ParcelAccessEntry>,
) {
    val banTargetToConfirm = pendingBanTarget
    if (banTargetToConfirm != null) {
        ParcelBanDurationDialog(
            residentName = banTargetToConfirm.displayName,
            onDismiss = { pendingBanTarget = null },
            onConfirm = { expiryEpochSeconds ->
                pendingBanTarget = null
                val updated = upsertParcelBanEntry(
                    existing = bannedList,
                    agentId = banTargetToConfirm.agentId,
                    expiryEpochSeconds = expiryEpochSeconds,
                    name = banTargetToConfirm.entryName,
                )
                if (host.session.updateParcelAccessList(true, updated)) {
                    if (banTargetToConfirm.clearManualInputs) {
                        addUuidText = ""
                        selectedResident = null
                    } else if (selectedResident?.agentId == banTargetToConfirm.agentId) {
                        selectedResident = null
                    }
                    residentSearchError = null
                    addUuidError = null
                    retryAction = null
                    actionFeedback =
                        AsyncActionFeedback.Success(
                            if (banTargetToConfirm.clearManualInputs) {
                                ctx.getString(FeatureWorldToolsR.string.settings_parcel_admin_ban_requested)
                            } else {
                                ctx.getString(FeatureWorldToolsR.string.settings_parcel_admin_ban_requested_named, banTargetToConfirm.displayName)
                            },
                        )
                } else {
                    retryAction = null
                    actionFeedback =
                        AsyncActionFeedback.Error(
                            parcelMutationErrorMessage(),
                        )
                }
            },
        )
    }

    if (showBudgetInspector) {
        app.linkpoint.viewer.ui.components.ThemedBottomSheet(
            onDismissRequest = { showBudgetInspector = false },
            title = stringResource(FeatureWorldToolsR.string.world_parcel_budget_title),
            closeTestTag = "parcel_budget_inspector_close_btn",
            scrollableBody = false,
            archetype = app.linkpoint.viewer.ui.components.AdaptiveSheetArchetype.CONTENT_READER,
            modifier = Modifier.testTag("parcel_budget_inspector_sheet"),
        ) {
            ParcelBudgetInspectorSheet(
                host = host,
                onClose = { showBudgetInspector = false },
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }

    val returnTypeToConfirm = pendingReturnType
    if (returnTypeToConfirm != null) {
        val isOthers = returnTypeToConfirm == 8L
        ConfirmDestructiveDialog(
            title =
            stringResource(
                if (isOthers) {
                    FeatureWorldToolsR.string.settings_parcel_admin_confirm_return_others_title
                } else {
                    FeatureWorldToolsR.string.settings_parcel_admin_confirm_return_group_title
                },
            ),
            message =
            stringResource(
                if (isOthers) {
                    FeatureWorldToolsR.string.settings_parcel_admin_confirm_return_others_message
                } else {
                    FeatureWorldToolsR.string.settings_parcel_admin_confirm_return_group_message
                },
            ),
            confirmLabel =
            stringResource(
                if (isOthers) {
                    FeatureWorldToolsR.string.settings_parcel_admin_return_others
                } else {
                    FeatureWorldToolsR.string.settings_parcel_admin_return_group
                },
            ),
            onConfirm = {
                pendingReturnType = null
                if (host.session.returnParcelObjects(returnTypeToConfirm)) {
                    retryAction = null
                    actionFeedback =
                        AsyncActionFeedback.Success(
                            ctx.getString(
                                if (isOthers) {
                                    FeatureWorldToolsR.string.settings_parcel_admin_return_others_requested
                                } else {
                                    FeatureWorldToolsR.string.settings_parcel_admin_return_group_requested
                                },
                            ),
                        )
                    scope.launch {
                        delay(500L)
                        val _ = runCatchingCancellable { host.session.requestParcelObjectOwners() }
                    }
                } else {
                    retryAction = null
                    actionFeedback =
                        AsyncActionFeedback.Error(parcelMutationErrorMessage())
                }
            },
            onDismiss = { pendingReturnType = null },
            confirmTestTag = if (isOthers) "parcel_confirm_return_others" else "parcel_confirm_return_group",
        )
    }

    val selectedIdsToReturn = pendingReturnSelectedIds
    if (!selectedIdsToReturn.isNullOrEmpty()) {
        ConfirmDestructiveDialog(
            title = stringResource(FeatureWorldToolsR.string.settings_parcel_admin_confirm_return_selected_title),
            message =
            stringResource(
                FeatureWorldToolsR.string.settings_parcel_admin_confirm_return_selected_message,
                selectedIdsToReturn.size,
            ),
            confirmLabel = stringResource(FeatureWorldToolsR.string.settings_parcel_admin_confirm_return_selected_action),
            onConfirm = {
                pendingReturnSelectedIds = null
                if (host.session.returnParcelObjects(16L, selectedIdsToReturn)) {
                    selectedOwnerIds = selectedOwnerIds - selectedIdsToReturn.toSet()
                    retryAction = null
                    actionFeedback = AsyncActionFeedback.Success(ctx.getString(FeatureWorldToolsR.string.settings_parcel_admin_return_selected_requested))
                    scope.launch {
                        delay(500L)
                        val _ = runCatchingCancellable { host.session.requestParcelObjectOwners() }
                    }
                } else {
                    retryAction = null
                    actionFeedback =
                        AsyncActionFeedback.Error(parcelMutationErrorMessage())
                }
            },
            onDismiss = { pendingReturnSelectedIds = null },
            confirmTestTag = "parcel_confirm_return_selected",
        )
    }
}

@Composable
fun ParcelAccessResidentSuggestions(
    host: ViewerHost,
    residentQuery: String,
    directoryPeople: List<DirPeopleResult>,
    friends: List<Friend>,
    knownNames: Map<UUID, String>,
    allowedList: List<ParcelAccessEntry>,
    canManage: Boolean,
    onSelectResident: (ResidentSuggestion) -> Unit,
    onRequestBan: (ResidentSuggestion) -> Unit,
    onAccessMutationResult: (succeeded: Boolean, message: String) -> Unit,
) {
    val ctx = LocalContext.current
    val nearbyAvatars by host.visibleNearby.collectAsStateWithLifecycle()
    val residentSourceLabels = residentSuggestionSourceLabels()
    val suggestions =
        remember(
            residentQuery,
            directoryPeople,
            nearbyAvatars,
            friends,
            knownNames,
            host.session.selfId,
            residentSourceLabels,
        ) {
            buildResidentSuggestions(
                query = residentQuery,
                directoryPeople = directoryPeople,
                nearbyAvatars = nearbyAvatars,
                friends = friends,
                knownNames = knownNames,
                selfId = host.session.selfId,
                sourceLabels = residentSourceLabels,
            ).take(8)
        }
    val privacyPolicy = LocalDisplayPrivacyPolicy.current
    val anonymousResidentLabel = stringResource(UiComponentsR.string.system_dialog_anonymous_resident)
    val suggestionDensityTokens = LocalLinkpointLook.current.densityTokens
    for (suggestion in suggestions) {
        val displaySuggestionName = resolveParcelAccessResidentLabel(
            rawLabel = suggestion.name,
            agentId = suggestion.agentId,
            selfId = host.session.selfId,
            hideNames = privacyPolicy.hideNames,
            anonymousLabel = anonymousResidentLabel,
        )
        AdaptiveContentActionRow(
            modifier = Modifier.fillMaxWidth(),
            content = {
                Column(
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .minimumInteractiveComponentSize()
                        .themedAudioClickable(drawBorder = false, role = Role.Button) {
                            onSelectResident(suggestion)
                        }
                        .padding(vertical = suggestionDensityTokens.rowVerticalPadding)
                        .testTag("parcel_resident_suggestion_${suggestion.agentId}"),
                    verticalArrangement = Arrangement.Center,
                ) {
                    Text(displaySuggestionName, style = MaterialTheme.typography.bodySmall)
                    Text(
                        suggestion.source,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            },
            actions = {
                ThemedButton(
                    onClick = {
                        if (host.session.updateParcelAccessList(
                                false,
                                (
                                    allowedList +
                                        ParcelAccessEntry(suggestion.agentId, name = suggestion.name)
                                    ).distinctBy { it.agentId },
                            )
                        ) {
                            onAccessMutationResult(
                                true,
                                ctx.getString(FeatureWorldToolsR.string.settings_parcel_admin_allowed_requested_named, displaySuggestionName),
                            )
                        } else {
                            val errMsg = host.session.rlvaLandEditBlockReason(rlvaEnabled = host.rlvaEnabled.value)
                                ?.formatLocalized(ctx)
                                ?: ctx.getString(FeatureWorldToolsR.string.settings_parcel_admin_not_authorized)
                            onAccessMutationResult(false, errMsg)
                        }
                    },
                    enabled = canManage,
                    variant = ThemedButtonVariant.OUTLINED,
                ) { Text(stringResource(FeatureWorldToolsR.string.settings_parcel_admin_add_allowed)) }
                ThemedButton(
                    onClick = { onRequestBan(suggestion) },
                    enabled = canManage,
                    variant = ThemedButtonVariant.OUTLINED,
                ) { Text(stringResource(FeatureWorldToolsR.string.settings_parcel_admin_ban_resident)) }
            },
        )
    }
}

@Composable
fun ParcelDirtyBackGuard(
    hasDirtyFields: Boolean,
    saving: Boolean,
    onDiscard: () -> Unit,
) {
    val backDispatcher = LocalOnBackPressedDispatcherOwner.current?.onBackPressedDispatcher
    var showDiscardConfirm by remember { mutableStateOf(false) }
    var pendingBackAfterDiscard by remember { mutableStateOf(false) }

    BackHandlerWithSoftKey(enabled = hasDirtyFields && !saving) {
        showDiscardConfirm = true
    }

    LaunchedEffect(pendingBackAfterDiscard, hasDirtyFields) {
        if (pendingBackAfterDiscard && !hasDirtyFields) {
            pendingBackAfterDiscard = false
            backDispatcher?.onBackPressed()
        }
    }

    if (showDiscardConfirm && !saving) {
        app.linkpoint.viewer.ui.components.ConfirmDiscardChangesDialog(
            onDiscard = {
                showDiscardConfirm = false
                onDiscard()
                pendingBackAfterDiscard = true
            },
            onKeepEditing = { showDiscardConfirm = false },
            discardTestTag = "parcel_discard_confirm",
            keepEditingTestTag = "parcel_discard_keep_editing",
        )
    }
}

@Composable
fun ParcelTextureSelectorRow(
    host: ViewerHost,
    label: String,
    textureId: UUID?,
    canManage: Boolean,
    chooseTag: String,
    clearTag: String,
    valueTag: String,
    onChoose: () -> Unit,
    onClear: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val inventory by host.session.inventory.collectAsStateWithLifecycle()
    val validTextureId = textureId?.takeUnless { it == Messages.NULL_UUID }
    val inventoryName = remember(inventory.items, validTextureId) {
        validTextureId?.let { id ->
            inventory.findItemNameByAssetId(
                assetId = id,
                requireNonBlankName = true,
            )
        }
    }
    val displayTitle = inventoryName
        ?: validTextureId?.toString()?.take(8)?.plus("…")
        ?: stringResource(FeatureWorldToolsR.string.settings_parcel_admin_media_texture_none)

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = cs.onSurfaceVariant,
        )
        AdaptiveContentActionRow(
            horizontalSpacing = LocalLinkpointLook.current.densityTokens.listSpacing,
            verticalSpacing = LocalLinkpointLook.current.densityTokens.listSpacing,
            content = {
                ProfileTexturePreview(
                    host = host,
                    textureId = validTextureId,
                    contentDescription = label,
                    previewSize = 48.dp,
                    modifier = Modifier.size(48.dp),
                )
                Spacer(Modifier.width(LocalLinkpointLook.current.densityTokens.listSpacing))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = displayTitle,
                        style = MaterialTheme.typography.bodyMedium,
                        color = cs.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.testTag(valueTag),
                    )
                    if (validTextureId != null) {
                        Text(
                            text = validTextureId.toString(),
                            style = MaterialTheme.typography.bodySmall,
                            color = cs.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            },
            actions = {
                ThemedButton(
                    onClick = onChoose,
                    enabled = canManage,
                    variant = ThemedButtonVariant.OUTLINED,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag(chooseTag),
                ) {
                    Text(stringResource(FeatureWorldToolsR.string.settings_parcel_admin_media_texture_choose))
                }
                ThemedButton(
                    onClick = onClear,
                    enabled = canManage && validTextureId != null,
                    variant = ThemedButtonVariant.OUTLINED,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag(clearTag),
                ) {
                    Text(stringResource(FeatureWorldToolsR.string.settings_parcel_admin_media_texture_clear))
                }
            },
        )
    }
}

@Composable
fun ParcelGroupAccessCard(
    draft: ParcelEditDraft,
    hasAssignedGroup: Boolean,
    groupAccessEnabled: Boolean,
    canManage: Boolean,
    saving: Boolean,
    savingGroupAccess: Boolean,
    onDraftChange: (ParcelEditDraft) -> Unit,
    onApply: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    ThemedCard(
        containerColor = cs.surfaceContainerLow,
        modifier =
        Modifier
            .fillMaxWidth()
            .testTag("parcel_access_group_card"),
    ) {
        Column(
            modifier =
            Modifier
                .fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            ThemedSwitchRow(
                title = stringResource(FeatureWorldToolsR.string.settings_parcel_admin_allow_group_access),
                summary =
                stringResource(
                    if (hasAssignedGroup) {
                        FeatureWorldToolsR.string.settings_parcel_admin_allow_group_access_summary
                    } else {
                        FeatureWorldToolsR.string.settings_parcel_admin_allow_group_access_no_group
                    },
                ),
                checked = groupAccessEnabled,
                onCheckedChange = { on ->
                    if (canManage && (hasAssignedGroup || !on)) {
                        val nextFlags =
                            if (on) {
                                draft.flags or ParcelFlags.USE_ACCESS_GROUP
                            } else {
                                draft.flags and ParcelFlags.USE_ACCESS_GROUP.inv()
                            }
                        onDraftChange(draft.withFlags(nextFlags))
                    }
                },
                enabled = canManage && (hasAssignedGroup || groupAccessEnabled),
                modifier = Modifier.testTag("parcel_access_group_switch"),
            )
            ThemedButton(
                onClick = onApply,
                enabled = canManage && !saving && (hasAssignedGroup || groupAccessEnabled),
                modifier =
                Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("parcel_access_group_apply"),
            ) {
                if (savingGroupAccess) {
                    CrystalLoader(
                        modifier = Modifier.size(16.dp).testTag("parcel_access_group_apply_progress"),
                        variant = CrystalLoaderVariant.Inline,
                        bounded = true,
                    )
                    Spacer(Modifier.width(LocalLinkpointDensity.current.itemSpacing))
                }
                Text(stringResource(FeatureWorldToolsR.string.settings_parcel_admin_access_pass_apply))
            }
        }
    }
}

@Composable
fun ParcelAccountVerificationGatesCard(
    draft: ParcelEditDraft,
    canManage: Boolean,
    saving: Boolean,
    savingGates: Boolean,
    onDraftChange: (ParcelEditDraft) -> Unit,
    onApply: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val denyAnonymous = (draft.flags and ParcelFlags.DENY_ANONYMOUS) != 0L
    val denyAgeUnverified = (draft.flags and ParcelFlags.DENY_AGEUNVERIFIED) != 0L
    var expanded by rememberSaveable {
        mutableStateOf(isParcelEstateSectionDefaultExpanded(ParcelEstateSectionIds.PARCEL_ACCESS_PASS))
    }
    val activeGateCount = listOf(denyAnonymous, denyAgeUnverified).count { it }
    ThemedAccordionSection(
        title = stringResource(FeatureWorldToolsR.string.settings_parcel_admin_access_gates_title),
        expanded = expanded,
        onToggle = { expanded = !expanded },
        count = 2,
        activeCount = activeGateCount,
        hasActiveOverride = activeGateCount > 0,
        modifier = Modifier.testTag("parcel_access_gates_accordion"),
        containerModifier = Modifier
            .fillMaxWidth()
            .testTag("parcel_access_gates_card"),
    ) {
        ThemedAccordionBodyContainer(
            containerColor = cs.surfaceContainerLow,
            boxedContentPadding = PaddingValues(LocalLinkpointDensity.current.cardPadding),
            modifier = Modifier.fillMaxWidth(),
        ) { contentPadding ->
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(contentPadding),
                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            ) {
                ThemedSwitchRow(
                    title = stringResource(FeatureWorldToolsR.string.settings_parcel_admin_deny_anonymous_title),
                    summary = stringResource(FeatureWorldToolsR.string.settings_parcel_admin_deny_anonymous_summary),
                    checked = denyAnonymous,
                    onCheckedChange = { on ->
                        if (canManage) {
                            val nextFlags =
                                if (on) {
                                    draft.flags or ParcelFlags.DENY_ANONYMOUS
                                } else {
                                    draft.flags and ParcelFlags.DENY_ANONYMOUS.inv()
                                }
                            onDraftChange(draft.withFlags(nextFlags))
                        }
                    },
                    enabled = canManage,
                    modifier = Modifier.testTag("parcel_access_deny_anonymous_switch"),
                )
                ThemedSwitchRow(
                    title = stringResource(FeatureWorldToolsR.string.settings_parcel_admin_deny_age_title),
                    summary = stringResource(FeatureWorldToolsR.string.settings_parcel_admin_deny_age_summary),
                    checked = denyAgeUnverified,
                    onCheckedChange = { on ->
                        if (canManage) {
                            val nextFlags =
                                if (on) {
                                    draft.flags or ParcelFlags.DENY_AGEUNVERIFIED
                                } else {
                                    draft.flags and ParcelFlags.DENY_AGEUNVERIFIED.inv()
                                }
                            onDraftChange(draft.withFlags(nextFlags))
                        }
                    },
                    enabled = canManage,
                    modifier = Modifier.testTag("parcel_access_deny_age_switch"),
                )
                ThemedButton(
                    onClick = onApply,
                    enabled = canManage && !saving,
                    modifier =
                    Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("parcel_access_gates_apply"),
                ) {
                    if (savingGates) {
                        CrystalLoader(
                            modifier = Modifier.size(16.dp).testTag("parcel_access_gates_apply_progress"),
                            variant = CrystalLoaderVariant.Inline,
                            bounded = true,
                        )
                        Spacer(Modifier.width(LocalLinkpointDensity.current.itemSpacing))
                    }
                    Text(stringResource(FeatureWorldToolsR.string.settings_parcel_admin_access_gates_apply))
                }
            }
        }
    }
}
