package app.linkpoint.viewer.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.TryOnAttachmentDiffEntry
import app.linkpoint.core.TryOnAttachmentDiffKind
import app.linkpoint.core.TryOnComplexitySummary
import app.linkpoint.core.TryOnWearableDiffEntry
import app.linkpoint.core.TryOnWearableDiffKind
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.scene.AvatarComplexity
import app.linkpoint.viewer.TryOnPostSessionHandoff
import app.linkpoint.viewer.TryOnSessionState
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.ContainerTone
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.opaqueContainerColors
import app.linkpoint.viewer.ui.components.AdaptiveActionButtonGroup
import app.linkpoint.viewer.ui.components.AdaptiveContentActionRow
import app.linkpoint.viewer.ui.components.AdaptiveSheetArchetype
import app.linkpoint.viewer.ui.components.HapticEffect
import app.linkpoint.viewer.ui.components.SegmentedMeter
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedBottomSheet
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.linkpointAssertiveAlert
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.viewer.ui.components.rememberBevelRaised
import app.linkpoint.viewer.ui.components.rememberHapticPerformer
import app.linkpoint.viewer.ui.components.resolveThemedCardRuleAwareHorizontalPadding
import app.linkpoint.viewer.ui.components.themedAudioClickable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.text.NumberFormat
import java.util.Locale
import kotlin.math.abs
import app.linkpoint.feature.inventory.R as FeatureInventoryR

/**
 * Stateful host that observes [ViewerHost.tryOnSession], keeps its diff synchronized with live
 * wearables, attachments, scene revisions, and ARC updates, and renders both [TryOnFloatingBar]
 * and the expandable [TryOnDiffBottomSheet].
 */
@Composable
fun TryOnSandboxBannerHost(
    host: ViewerHost,
    modifier: Modifier = Modifier,
    maxWidth: Dp = 560.dp,
    undoExecutor: InventoryUndoExecutor? = null,
) {
    val recompositionObserver = LocalOutfitsRecompositionObserver.current
    recompositionObserver?.onTryOnSandboxBannerHostComposed()
    val inventoryLocked = rememberRlvaInventoryLocked(host)
    var diffSheetExpanded by remember { mutableStateOf(false) }
    LaunchedEffect(inventoryLocked) {
        if (inventoryLocked) {
            diffSheetExpanded = false
        }
    }
    if (inventoryLocked) return
    val tryOnSession by host.tryOnSession.collectAsStateWithLifecycle()
    val tryOnHandoff by host.tryOnHandoff.collectAsStateWithLifecycle()
    val inv by host.session.inventory.collectAsStateWithLifecycle()
    val undoState by host.inventoryUndoCoordinator.state.collectAsStateWithLifecycle()
    val activeUndoExecutor = undoExecutor ?: remember(host.session) { ViewerSessionInventoryUndoExecutor(host.session) }
    val scope = rememberCoroutineScope()
    val performHaptic = rememberHapticPerformer()
    var handoffBusy by remember { mutableStateOf(false) }

    val session = tryOnSession
    if (session != null) {
        val wornWearables by host.session.wornWearables.collectAsStateWithLifecycle()
        val wornAttachmentIds by host.session.wornAttachmentIds.collectAsStateWithLifecycle()
        val selfAttachmentRevision by host.session.scene.selfAttachmentRevision.collectAsStateWithLifecycle()
        val selfComplexity by host.selfAvatarComplexity.collectAsStateWithLifecycle()
        val maxComplexity by host.maxAvatarComplexity.collectAsStateWithLifecycle()
        val connState by host.session.state.collectAsStateWithLifecycle()
        val isConnected = connState == ConnectionState.CONNECTED
        val activeOutfitOperationFolderId by host.session.activeOutfitOperationFolderId.collectAsStateWithLifecycle()
        val isSessionOutfitMutationBusy by host.session.isOutfitMutationBusy.collectAsStateWithLifecycle()
        val isOutfitMutationBusy = isSessionOutfitMutationBusy || activeOutfitOperationFolderId != null
        val diffMutationsEnabled = isConnected && !isOutfitMutationBusy && !session.isReverting

        LaunchedEffect(wornWearables, wornAttachmentIds, selfAttachmentRevision, selfComplexity) {
            recompositionObserver?.onTryOnDiffRefreshed()
            host.refreshTryOnDiff()
        }

        TryOnFloatingBar(
            state = session,
            onExpandDiff = { diffSheetExpanded = true },
            onRevert = {
                performHaptic(HapticEffect.CHIP_TAP)
                scope.launch {
                    val _ = host.revertTryOnSession()
                }
            },
            onKeep = {
                performHaptic(HapticEffect.CONFIRM)
                diffSheetExpanded = false
                host.keepTryOnSession()
            },
            onKeepAndFile = {
                performHaptic(HapticEffect.CONFIRM)
                diffSheetExpanded = false
                host.keepAndFileTryOnSession()
            },
            maxWidth = maxWidth,
            modifier = modifier,
        )

        if (diffSheetExpanded) {
            TryOnDiffBottomSheet(
                state = session,
                maxAvatarComplexity = maxComplexity,
                mutationsEnabled = diffMutationsEnabled,
                onDismiss = { diffSheetExpanded = false },
                onRevert = {
                    performHaptic(HapticEffect.CHIP_TAP)
                    scope.launch {
                        val result = host.revertTryOnSession()
                        if (result.isFullRevert) {
                            diffSheetExpanded = false
                        }
                    }
                },
                onKeep = {
                    performHaptic(HapticEffect.CONFIRM)
                    diffSheetExpanded = false
                    host.keepTryOnSession()
                },
                onKeepAndFile = {
                    performHaptic(HapticEffect.CONFIRM)
                    diffSheetExpanded = false
                    host.keepAndFileTryOnSession()
                },
                onToggleAttachment = { entry ->
                    performHaptic(HapticEffect.CHIP_TAP)
                    scope.launch {
                        val _ = host.toggleTryOnAttachmentDiff(entry)
                    }
                },
                onToggleWearable = { entry ->
                    performHaptic(HapticEffect.CHIP_TAP)
                    scope.launch {
                        val _ = host.toggleTryOnWearableDiff(entry)
                    }
                },
                onDismissNotice = host::dismissTryOnNotice,
            )
        }
        return
    }

    when (val handoff = tryOnHandoff) {
        is TryOnPostSessionHandoff.KeepAndFile -> {
            val context = LocalContext.current
            val locales = LocalConfiguration.current.locales
            val activeLocaleTags = locales.toLanguageTags()
            val activeLocale = locales.get(0) ?: Locale.getDefault()
            val candidateFolders = remember(inv, handoff.folderIds, activeLocaleTags, activeLocale) {
                PostUnpackTriageLogic.eligibleWardrobeMoveTargets(
                    inv = inv,
                    movingFolderIds = handoff.folderIds,
                    locale = activeLocale,
                )
            }
            InventoryDestinationFolderPickerDialog(
                title = stringResource(FeatureInventoryR.string.try_on_keep_and_file_picker_title),
                inv = inv,
                worldInput = host.worldInput,
                candidateFolders = candidateFolders,
                filterTestTag = "try_on_keep_file_folder_filter",
                dialogTestTag = "try_on_keep_file_folder_picker",
                errorMessage = handoff.errorMessage?.asString(),
                errorTestTag = "try_on_handoff_error",
                onSelectFolder = { dest ->
                    if (handoffBusy) return@InventoryDestinationFolderPickerDialog
                    performHaptic(HapticEffect.CONFIRM)
                    scope.launch {
                        handoffBusy = true
                        try {
                            val result = PostUnpackTriageLogic.executeTryOnFolderMoveBatch(
                                inv = host.session.inventory.value,
                                folderIds = handoff.folderIds,
                                destinationFolderId = dest.id,
                                executor = activeUndoExecutor,
                                undoCoordinator = host.inventoryUndoCoordinator,
                                context = context,
                            )
                            if (result.scopeChanged) return@launch
                            val failureUiText = result.toHandoffErrorUiText()
                            if (result.movedFolderCount > 0) {
                                host.reportTryOnHandoffResult(
                                    demoName = handoff.demoName,
                                    folderIds = handoff.folderIds,
                                    summary = UiText.PluralResource(
                                        FeatureInventoryR.plurals.try_on_handoff_filed_summary,
                                        result.movedFolderCount,
                                        result.movedFolderCount,
                                        dest.name,
                                    ),
                                    undoCommand = result.recordedUndoCommand,
                                    errorMessage = failureUiText,
                                )
                            } else {
                                host.reportTryOnHandoffError(
                                    failureUiText ?: UiText.StringResource(ViewerResourceBridge.stringResByName("world_action_error_request_failed", "Request failed")),
                                )
                            }
                        } catch (err: CancellationException) {
                            throw err
                        } catch (err: Exception) {
                            host.reportTryOnHandoffError(err.toHandoffErrorUiText(context))
                        } finally {
                            handoffBusy = false
                        }
                    }
                },
                onDismiss = host::dismissTryOnHandoff,
            )
        }

        is TryOnPostSessionHandoff.RevertTrashPrompt -> {
            val context = LocalContext.current
            TryOnHandoffPromptBar(
                title = stringResource(FeatureInventoryR.string.try_on_revert_trash_prompt_title, handoff.demoName),
                subtitle = pluralStringResource(
                    FeatureInventoryR.plurals.try_on_revert_trash_prompt_subtitle,
                    handoff.folderIds.size,
                    handoff.folderIds.size,
                ),
                errorMessage = handoff.errorMessage?.asString(),
                primaryLabel = stringResource(FeatureInventoryR.string.try_on_action_trash_demo_folders),
                primaryEnabled = !handoffBusy,
                primaryTestTag = "try_on_revert_trash_button",
                dismissTestTag = "try_on_revert_trash_dismiss",
                onPrimaryAction = {
                    if (handoffBusy) return@TryOnHandoffPromptBar
                    performHaptic(HapticEffect.CHIP_TAP)
                    scope.launch {
                        handoffBusy = true
                        try {
                            val result = PostUnpackTriageLogic.executeTryOnFolderTrashBatch(
                                inv = host.session.inventory.value,
                                folderIds = handoff.folderIds,
                                executor = activeUndoExecutor,
                                undoCoordinator = host.inventoryUndoCoordinator,
                                context = context,
                            )
                            if (result.scopeChanged) return@launch
                            val failureUiText = result.toHandoffErrorUiText()
                            if (result.trashedCount > 0) {
                                host.reportTryOnHandoffResult(
                                    demoName = handoff.demoName,
                                    folderIds = handoff.folderIds,
                                    summary = UiText.PluralResource(
                                        FeatureInventoryR.plurals.try_on_handoff_trashed_summary,
                                        result.trashedCount,
                                        result.trashedCount,
                                    ),
                                    undoCommand = result.recordedUndoCommand,
                                    errorMessage = failureUiText,
                                )
                            } else {
                                host.reportTryOnHandoffError(
                                    failureUiText ?: UiText.StringResource(ViewerResourceBridge.stringResByName("world_action_error_request_failed", "Request failed")),
                                )
                            }
                        } catch (err: CancellationException) {
                            throw err
                        } catch (err: Exception) {
                            host.reportTryOnHandoffError(err.toHandoffErrorUiText(context))
                        } finally {
                            handoffBusy = false
                        }
                    }
                },
                onDismiss = host::dismissTryOnHandoff,
                maxWidth = maxWidth,
                modifier = modifier,
            )
        }

        is TryOnPostSessionHandoff.ActionCompleted -> {
            val context = LocalContext.current
            val undoTargetMissingMsg = stringResource(
                ViewerResourceBridge.stringResByName("inventory_undo_target_missing", "Cannot undo: item or folder no longer exists."),
            )
            TryOnHandoffPromptBar(
                title = handoff.demoName,
                subtitle = handoff.summary.asString(),
                errorMessage = handoff.errorMessage?.asString(),
                primaryLabel = if (handoff.undoCommand != null && undoState.peekUndo === handoff.undoCommand) {
                    stringResource(ViewerResourceBridge.stringResByName("action_undo", "Undo"))
                } else {
                    null
                },
                primaryEnabled = !handoffBusy,
                primaryTestTag = "try_on_handoff_undo_button",
                dismissTestTag = "try_on_handoff_dismiss",
                onPrimaryAction = {
                    if (handoffBusy) return@TryOnHandoffPromptBar
                    val expected = handoff.undoCommand ?: return@TryOnHandoffPromptBar
                    performHaptic(HapticEffect.CHIP_TAP)
                    scope.launch {
                        handoffBusy = true
                        val startScopeGeneration = host.inventoryUndoCoordinator.state.value.scopeGeneration
                        try {
                            val outcome = host.inventoryUndoCoordinator.undo(activeUndoExecutor, expected)
                            if (host.inventoryUndoCoordinator.state.value.scopeGeneration != startScopeGeneration) {
                                return@launch
                            }
                            when (outcome) {
                                is InventoryUndoOutcome.Applied -> {
                                    if (outcome.failedCount == 0 && outcome.skippedMissingCount == 0) {
                                        host.dismissTryOnHandoff()
                                    } else {
                                        val actionLabel = describeTryOnUndoAction(context, outcome.command)
                                        val message = formatUndoAppliedMessage(context, outcome, actionLabel)
                                        host.reportTryOnHandoffError(UiText.DynamicString(message))
                                    }
                                }

                                is InventoryUndoOutcome.StaleTarget -> {
                                    host.reportTryOnHandoffError(UiText.DynamicString(undoTargetMissingMsg))
                                }

                                is InventoryUndoOutcome.Failed -> {
                                    val feedback = resolveUndoFailureFeedback(context, outcome)
                                    host.reportTryOnHandoffError(UiText.DynamicString(feedback.message))
                                }

                                InventoryUndoOutcome.NothingToApply -> {
                                    host.dismissTryOnHandoff()
                                }
                            }
                        } catch (err: CancellationException) {
                            throw err
                        } catch (err: Exception) {
                            if (host.inventoryUndoCoordinator.state.value.scopeGeneration != startScopeGeneration) {
                                return@launch
                            }
                            host.reportTryOnHandoffError(err.toHandoffErrorUiText(context))
                        } finally {
                            handoffBusy = false
                        }
                    }
                },
                onDismiss = host::dismissTryOnHandoff,
                maxWidth = maxWidth,
                modifier = modifier,
            )
        }

        null -> return
    }
}

/**
 * Compact floating Try-On Bar pinned over the World viewport or Outfits screen while a try-on
 * session is active. Matches the approved Stitch dark-mode HUD design with Checkroom icon,
 * active demo title, changed slot count + ARC delta subtitle, and compact Revert/Keep pills.
 */
@Composable
fun TryOnFloatingBar(
    state: TryOnSessionState,
    onExpandDiff: () -> Unit,
    onRevert: () -> Unit,
    onKeep: () -> Unit,
    modifier: Modifier = Modifier,
    onKeepAndFile: (() -> Unit)? = null,
    maxWidth: Dp = 560.dp,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val densityTokens = look.densityTokens
    val activeLocale = LocalConfiguration.current.locales.get(0) ?: Locale.getDefault()
    val numberFormat = remember(activeLocale) { NumberFormat.getIntegerInstance(activeLocale) }
    val noticeText = state.lastNotice?.asString()
    val slotsLabel = pluralStringResource(
        FeatureInventoryR.plurals.try_on_slots_changed,
        state.diff.changedSlotCount,
        state.diff.changedSlotCount,
    )
    val arcDeltaLabel = formatArcDeltaLabel(state.diff.complexity.deltaArc, numberFormat)
    val subtitleText = stringResource(ViewerResourceBridge.stringResByName("try_on_bar_subtitle", "%1\$s · %2\$s"), slotsLabel, arcDeltaLabel)
    val expandCd = stringResource(FeatureInventoryR.string.try_on_bar_expand_cd, state.activeDemoName)
    val barInteractionSource = remember { MutableInteractionSource() }
    val barBevelRaised = rememberBevelRaised(
        look = look,
        interactionSource = barInteractionSource,
    )

    ThemedSurface(
        role = ThemedSurfaceRole.VIEWPORT_OVERLAY,
        shape = look.cardShape,
        containerColor = cs.surfaceContainer,
        bevelRaised = barBevelRaised,
        modifier = modifier
            .widthIn(max = maxWidth)
            .fillMaxWidth()
            .testTag("try_on_floating_bar"),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(modifier = Modifier.fillMaxWidth()) {
            AdaptiveContentActionRow(
                modifier = Modifier
                    .defaultMinSize(minHeight = 56.dp)
                    .themedAudioClickable(
                        drawBorder = false,
                        role = Role.Button,
                        interactionSource = barInteractionSource,
                        onClick = onExpandDiff,
                    )
                    .semantics { contentDescription = expandCd },
                contentPadding = PaddingValues(
                    horizontal = LocalLinkpointDensity.current.screenPadding,
                    vertical = LocalLinkpointDensity.current.menuItemVerticalPadding,
                ),
                horizontalSpacing = densityTokens.listSpacing,
                verticalSpacing = densityTokens.listSpacing,
                content = {
                    ThemedSurface(
                        role = ThemedSurfaceRole.BADGE,
                        shape = look.buttonShape,
                        containerColor = contentCs.surfaceContainerHigh,
                        modifier = Modifier.size(34.dp),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = LinkpointIcons.Avatar.Outfit,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }

                    Spacer(Modifier.width(densityTokens.listSpacing))

                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                    ) {
                        Text(
                            text = stringResource(ViewerResourceBridge.stringResByName("try_on_bar_title", "Try-On: %1\$s"), state.activeDemoName),
                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                            color = contentCs.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.testTag("try_on_bar_title"),
                        )
                        Text(
                            text = subtitleText,
                            style = MaterialTheme.typography.labelSmall,
                            color = contentCs.secondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.testTag("try_on_bar_subtitle"),
                        )
                    }
                },
                actions = {
                    ThemedButton(
                        onClick = onRevert,
                        enabled = !state.isReverting,
                        variant = ThemedButtonVariant.OUTLINED,
                        contentPadding = PaddingValues(horizontal = LocalLinkpointDensity.current.screenPadding, vertical = LocalLinkpointDensity.current.compactSpacing),
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("try_on_bar_revert_button"),
                    ) {
                        Text(
                            text = stringResource(
                                if (state.isReverting) FeatureInventoryR.string.try_on_action_reverting else FeatureInventoryR.string.try_on_action_revert,
                            ),
                            style = MaterialTheme.typography.labelMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    ThemedButton(
                        onClick = onKeep,
                        enabled = !state.isReverting,
                        variant = ThemedButtonVariant.PRIMARY,
                        contentPadding = PaddingValues(horizontal = LocalLinkpointDensity.current.menuItemHorizontalPadding, vertical = LocalLinkpointDensity.current.compactSpacing),
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("try_on_bar_keep_button"),
                    ) {
                        Text(
                            text = stringResource(FeatureInventoryR.string.try_on_action_keep),
                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (onKeepAndFile != null && state.triedFolderIds.isNotEmpty()) {
                        ThemedButton(
                            onClick = onKeepAndFile,
                            enabled = !state.isReverting,
                            variant = ThemedButtonVariant.OUTLINED,
                            contentPadding = PaddingValues(horizontal = LocalLinkpointDensity.current.menuItemHorizontalPadding, vertical = LocalLinkpointDensity.current.compactSpacing),
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("try_on_bar_keep_and_file_button"),
                        ) {
                            Text(
                                text = stringResource(FeatureInventoryR.string.try_on_action_keep_and_file),
                                style = MaterialTheme.typography.labelMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                },
            )

            if (!noticeText.isNullOrBlank()) {
                val errorNoticeColors = if (state.lastNoticeIsError) {
                    contentCs.opaqueContainerColors(ContainerTone.ERROR)
                } else {
                    null
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(errorNoticeColors?.container ?: contentCs.surfaceContainerHigh)
                        .padding(
                            horizontal = LocalLinkpointDensity.current.screenPadding,
                            vertical = LocalLinkpointDensity.current.compactSpacing,
                        )
                        .then(
                            if (state.lastNoticeIsError) {
                                Modifier.linkpointAssertiveAlert()
                            } else {
                                Modifier.linkpointPoliteStatus()
                            },
                        )
                        .testTag("try_on_bar_notice"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Status.BadgeAlert,
                        contentDescription = null,
                        tint = errorNoticeColors?.content ?: contentCs.onSurfaceVariant,
                        modifier = Modifier.size(16.dp),
                    )
                    Text(
                        text = noticeText,
                        style = MaterialTheme.typography.labelSmall,
                        color = errorNoticeColors?.content ?: contentCs.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

/**
 * Expanded Material 3 dark bottom sheet listing every displaced attachment point, changed wearable
 * or BoM alpha layer, and total + per-attachment ARC complexity impact, with per-item remove or
 * restore toggles.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TryOnDiffBottomSheet(
    state: TryOnSessionState,
    maxAvatarComplexity: Int = AvatarComplexity.DEFAULT_MAX_COMPLEXITY,
    onDismiss: () -> Unit,
    onRevert: () -> Unit,
    onKeep: () -> Unit,
    onKeepAndFile: (() -> Unit)? = null,
    onToggleAttachment: (TryOnAttachmentDiffEntry) -> Unit,
    onToggleWearable: (TryOnWearableDiffEntry) -> Unit,
    onDismissNotice: () -> Unit = {},
    mutationsEnabled: Boolean = true,
) {
    val densityTokens = LocalLinkpointLook.current.densityTokens
    val activeLocale = LocalConfiguration.current.locales.get(0) ?: Locale.getDefault()
    val numberFormat = remember(activeLocale) { NumberFormat.getIntegerInstance(activeLocale) }
    val noticeText = state.lastNotice?.asString()
    val rowTogglesEnabled = mutationsEnabled && !state.isReverting

    ThemedBottomSheet(
        onDismissRequest = onDismiss,
        title = stringResource(FeatureInventoryR.string.try_on_diff_sheet_title),
        closeTestTag = "try_on_diff_close_button",
        closeContentDescription = stringResource(FeatureInventoryR.string.try_on_diff_close_cd),
        scrollableBody = false,
        compactHeightScrollAdaptive = false,
        archetype = AdaptiveSheetArchetype.CONTENT_READER,
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = LocalLinkpointDensity.current.sectionSpacing)
                .testTag("try_on_diff_sheet"),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(
                        horizontal = LocalLinkpointDensity.current.sectionSpacing,
                        vertical = LocalLinkpointDensity.current.cardPadding,
                    ),
                verticalArrangement = Arrangement.spacedBy(densityTokens.sectionSpacing),
            ) {
                if (!noticeText.isNullOrBlank()) {
                    ThemedInlineStatusBanner(
                        message = noticeText,
                        tone = if (state.lastNoticeIsError) StatusBadgeTone.ERROR else StatusBadgeTone.NEUTRAL,
                        icon = LinkpointIcons.Status.BadgeAlert,
                        modifier = Modifier.testTag("try_on_diff_notice_banner"),
                        trailingAction = {
                            ThemedIconButton(
                                onClick = onDismissNotice,
                                modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp),
                            ) {
                                Icon(
                                    imageVector = LinkpointIcons.Action.Close,
                                    contentDescription = stringResource(FeatureInventoryR.string.try_on_diff_close_cd),
                                    tint = contentCs.onSurfaceVariant,
                                )
                            }
                        },
                    )
                }

                // Section 1: Displaced Attachments
                if (state.diff.attachmentDiffs.isNotEmpty()) {
                    Column(verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing)) {
                        ThemedSectionTitle(
                            title = stringResource(FeatureInventoryR.string.try_on_diff_attachments_section_title),
                        )
                        ThemedSurface(
                            role = ThemedSurfaceRole.TILE,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("try_on_diff_attachments_section"),
                        ) {
                            Column(modifier = Modifier.fillMaxWidth()) {
                                state.diff.attachmentDiffs.forEachIndexed { index, entry ->
                                    if (index > 0) {
                                        ThemedHorizontalDivider()
                                    }
                                    TryOnAttachmentDiffRow(
                                        entry = entry,
                                        numberFormat = numberFormat,
                                        enabled = rowTogglesEnabled,
                                        onToggle = { onToggleAttachment(entry) },
                                    )
                                }
                            }
                        }
                    }
                }

                // Section 2: Wearable & Alpha Layers
                if (state.diff.wearableDiffs.isNotEmpty()) {
                    Column(verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing)) {
                        ThemedSectionTitle(
                            title = stringResource(FeatureInventoryR.string.try_on_diff_wearables_section_title),
                        )
                        ThemedSurface(
                            role = ThemedSurfaceRole.TILE,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("try_on_diff_wearables_section"),
                        ) {
                            Column(modifier = Modifier.fillMaxWidth()) {
                                state.diff.wearableDiffs.forEachIndexed { index, entry ->
                                    if (index > 0) {
                                        ThemedHorizontalDivider()
                                    }
                                    TryOnWearableDiffRow(
                                        entry = entry,
                                        enabled = rowTogglesEnabled,
                                        onToggle = { onToggleWearable(entry) },
                                    )
                                }
                            }
                        }
                    }
                }

                if (!state.diff.hasChanges) {
                    Text(
                        text = stringResource(FeatureInventoryR.string.try_on_diff_empty),
                        style = MaterialTheme.typography.bodyMedium,
                        color = contentCs.onSurfaceVariant,
                        modifier = Modifier.testTag("try_on_diff_empty_state"),
                    )
                }

                // Section 3: Complexity Impact
                TryOnComplexityImpactSection(
                    complexity = state.diff.complexity,
                    maxAvatarComplexity = maxAvatarComplexity,
                    numberFormat = numberFormat,
                )

                // Footer actions
                AdaptiveActionButtonGroup(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalSpacing = densityTokens.listSpacing,
                ) { itemModifier ->
                    ThemedButton(
                        onClick = onRevert,
                        enabled = !state.isReverting,
                        variant = ThemedButtonVariant.OUTLINED,
                        modifier = itemModifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("try_on_diff_revert_button"),
                    ) {
                        Text(
                            stringResource(
                                if (state.isReverting) FeatureInventoryR.string.try_on_action_reverting else FeatureInventoryR.string.try_on_action_revert,
                            ),
                        )
                    }
                    ThemedButton(
                        onClick = onKeep,
                        enabled = !state.isReverting,
                        variant = ThemedButtonVariant.PRIMARY,
                        modifier = itemModifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("try_on_diff_keep_button"),
                    ) {
                        Text(stringResource(FeatureInventoryR.string.try_on_action_keep))
                    }
                }
                if (onKeepAndFile != null && state.triedFolderIds.isNotEmpty()) {
                    ThemedButton(
                        onClick = onKeepAndFile,
                        enabled = !state.isReverting,
                        variant = ThemedButtonVariant.OUTLINED,
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("try_on_diff_keep_and_file_button"),
                    ) {
                        Text(stringResource(FeatureInventoryR.string.try_on_action_keep_and_file))
                    }
                }
            }
        }
    }
}

@Composable
private fun TryOnAttachmentDiffRow(
    entry: TryOnAttachmentDiffEntry,
    numberFormat: NumberFormat,
    enabled: Boolean = true,
    onToggle: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val densityTokens = LocalLinkpointLook.current.densityTokens
    val localizedPointLabel = attachmentPointLabelUiText(entry.pointId).asString()
    val descriptionText = when (entry.kind) {
        TryOnAttachmentDiffKind.DISPLACED -> stringResource(
            FeatureInventoryR.string.try_on_diff_attachment_replaced,
            entry.addedName ?: "—",
            entry.displacedName ?: "—",
        )

        TryOnAttachmentDiffKind.ADDED -> stringResource(
            FeatureInventoryR.string.try_on_diff_attachment_added,
            entry.addedName ?: "—",
        )

        TryOnAttachmentDiffKind.REMOVED -> stringResource(
            FeatureInventoryR.string.try_on_diff_attachment_removed,
            entry.displacedName ?: "—",
        )
    }
    val actionTargetName = entry.addedName ?: entry.displacedName ?: localizedPointLabel
    val isRemoveAction = entry.kind == TryOnAttachmentDiffKind.ADDED
    val toggleCd = stringResource(
        if (isRemoveAction) ViewerResourceBridge.stringResByName("try_on_action_remove_item_cd", "Remove %1\$s") else FeatureInventoryR.string.try_on_action_restore_item_cd,
        actionTargetName,
    )
    val arcText = formatArcDeltaLabel(entry.arcDelta, numberFormat)

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 52.dp)
            .padding(
                start = LocalLinkpointDensity.current.menuItemHorizontalPadding,
                end = LocalLinkpointDensity.current.compactSpacing,
                top = LocalLinkpointDensity.current.menuItemVerticalPadding,
                bottom = LocalLinkpointDensity.current.menuItemVerticalPadding,
            )
            .testTag("try_on_diff_attachment_row_${entry.pointId}"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
        ) {
            Text(
                text = localizedPointLabel,
                style = MaterialTheme.typography.labelMedium,
                color = cs.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = descriptionText,
                style = MaterialTheme.typography.bodyMedium,
                color = cs.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Text(
            text = arcText,
            style = MaterialTheme.typography.labelMedium,
            color = cs.secondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        ThemedIconButton(
            onClick = onToggle,
            enabled = enabled,
            modifier = Modifier
                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                .testTag("try_on_diff_attachment_toggle_${entry.pointId}"),
        ) {
            Icon(
                imageVector = if (isRemoveAction) LinkpointIcons.Action.Decrease else LinkpointIcons.Action.ResetUndo,
                contentDescription = toggleCd,
                tint = if (enabled) cs.primary else LocalContentColor.current,
            )
        }
    }
}

@Composable
private fun TryOnWearableDiffRow(
    entry: TryOnWearableDiffEntry,
    enabled: Boolean = true,
    onToggle: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val densityTokens = LocalLinkpointLook.current.densityTokens
    val slotLabel = stringResource(entry.slot.labelRes())
    val descriptionText = when (entry.kind) {
        TryOnWearableDiffKind.ADDED -> stringResource(
            FeatureInventoryR.string.try_on_diff_wearable_added_layer,
            entry.itemName,
            (entry.currentLayerIndex ?: 0) + 1,
        )

        TryOnWearableDiffKind.REMOVED -> stringResource(
            FeatureInventoryR.string.try_on_diff_wearable_hidden,
            entry.itemName,
        )

        TryOnWearableDiffKind.REPLACED -> stringResource(
            FeatureInventoryR.string.try_on_diff_wearable_replaced,
            entry.itemName,
            entry.previousItemName ?: "—",
        )

        TryOnWearableDiffKind.LAYER_REORDERED -> stringResource(
            FeatureInventoryR.string.try_on_diff_wearable_reordered,
            entry.itemName,
            (entry.previousLayerIndex ?: 0) + 1,
            (entry.currentLayerIndex ?: 0) + 1,
        )
    }
    val isRemoveAction = entry.kind == TryOnWearableDiffKind.ADDED
    val toggleCd = stringResource(
        if (isRemoveAction) ViewerResourceBridge.stringResByName("try_on_action_remove_item_cd", "Remove %1\$s") else FeatureInventoryR.string.try_on_action_restore_item_cd,
        entry.itemName,
    )

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 52.dp)
            .padding(
                start = LocalLinkpointDensity.current.menuItemHorizontalPadding,
                end = LocalLinkpointDensity.current.compactSpacing,
                top = LocalLinkpointDensity.current.menuItemVerticalPadding,
                bottom = LocalLinkpointDensity.current.menuItemVerticalPadding,
            )
            .testTag("try_on_diff_wearable_row_${entry.slot.code}"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
        ) {
            Text(
                text = slotLabel,
                style = MaterialTheme.typography.labelMedium,
                color = cs.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = descriptionText,
                style = MaterialTheme.typography.bodyMedium,
                color = cs.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Icon(
            imageVector = if (entry.kind == TryOnWearableDiffKind.REMOVED) {
                LinkpointIcons.Action.VisibilityOff
            } else {
                LinkpointIcons.Layout.Layers
            },
            contentDescription = null,
            tint = if (entry.kind == TryOnWearableDiffKind.REMOVED) cs.onSurfaceVariant else cs.primary,
            modifier = Modifier.size(18.dp),
        )
        ThemedIconButton(
            onClick = onToggle,
            enabled = enabled,
            modifier = Modifier
                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                .testTag("try_on_diff_wearable_toggle_${entry.slot.code}"),
        ) {
            Icon(
                imageVector = if (isRemoveAction) LinkpointIcons.Action.Decrease else LinkpointIcons.Action.ResetUndo,
                contentDescription = toggleCd,
                tint = if (enabled) cs.primary else LocalContentColor.current,
            )
        }
    }
}

@Composable
private fun TryOnComplexityImpactSection(
    complexity: TryOnComplexitySummary,
    maxAvatarComplexity: Int,
    numberFormat: NumberFormat,
) {
    val densityTokens = LocalLinkpointLook.current.densityTokens
    val baselineText = complexity.baselineArc?.let { numberFormat.format(it) } ?: "—"
    val currentText = complexity.currentArc?.let { numberFormat.format(it) } ?: "—"
    val percentText = complexity.percentDelta?.let { pct ->
        if (pct >= 0) {
            stringResource(ViewerResourceBridge.stringResByName("try_on_complexity_percent_positive", "(+%1\$d%%)"), pct)
        } else {
            stringResource(ViewerResourceBridge.stringResByName("try_on_complexity_percent_negative", "(-%1\$d%%)"), abs(pct))
        }
    } ?: "—"
    val ceiling = maxAvatarComplexity.takeIf { it > 0 } ?: AvatarComplexity.DEFAULT_MAX_COMPLEXITY

    Column(verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing)) {
        ThemedSectionTitle(
            title = stringResource(FeatureInventoryR.string.try_on_complexity_section_title),
        )
        ThemedSurface(
            role = ThemedSurfaceRole.TILE,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("try_on_diff_complexity_section"),
        ) {
            val contentCs = MaterialTheme.colorScheme
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(
                        horizontal = LocalLinkpointDensity.current.menuItemHorizontalPadding,
                        vertical = LocalLinkpointDensity.current.cardPadding,
                    ),
                verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = stringResource(
                            FeatureInventoryR.string.try_on_complexity_baseline_to_current,
                            baselineText,
                            currentText,
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = contentCs.onSurface,
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(modifier = Modifier.size(LocalLinkpointDensity.current.itemSpacing))
                    Text(
                        text = percentText,
                        style = MaterialTheme.typography.labelMedium,
                        color = contentCs.secondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                SegmentedMeter(
                    value = complexity.currentArc?.toFloat(),
                    min = 0f,
                    max = ceiling.toFloat(),
                    higherIsBetter = false,
                    warnThreshold = ceiling * 0.7f,
                    criticalThreshold = ceiling * 0.9f,
                    height = 6.dp,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}

@Composable
private fun TryOnHandoffPromptBar(
    title: String,
    subtitle: String,
    primaryLabel: String?,
    primaryEnabled: Boolean,
    primaryTestTag: String,
    dismissTestTag: String,
    onPrimaryAction: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    errorMessage: String? = null,
    maxWidth: Dp = 560.dp,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val densityTokens = look.densityTokens

    ThemedSurface(
        role = ThemedSurfaceRole.CARD,
        shape = look.cardShape,
        containerColor = cs.surfaceContainer,
        modifier = modifier
            .widthIn(max = maxWidth)
            .fillMaxWidth()
            .linkpointPoliteStatus()
            .testTag("try_on_handoff_bar"),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 56.dp)
                    .padding(
                        horizontal = resolveThemedCardRuleAwareHorizontalPadding(
                            look = LocalLinkpointLook.current,
                            defaultHorizontal = LocalLinkpointDensity.current.screenPadding,
                        ),
                        vertical = LocalLinkpointDensity.current.menuItemVerticalPadding,
                    ),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(densityTokens.microSpacing),
                ) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                        color = contentCs.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = contentCs.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (!primaryLabel.isNullOrBlank()) {
                    ThemedButton(
                        onClick = onPrimaryAction,
                        enabled = primaryEnabled,
                        variant = ThemedButtonVariant.PRIMARY,
                        contentPadding = PaddingValues(
                            horizontal = LocalLinkpointDensity.current.menuItemHorizontalPadding,
                            vertical = LocalLinkpointDensity.current.compactSpacing,
                        ),
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag(primaryTestTag),
                    ) {
                        Text(
                            text = primaryLabel,
                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                ThemedIconButton(
                    onClick = onDismiss,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag(dismissTestTag),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Action.Close,
                        contentDescription = stringResource(ViewerResourceBridge.stringResByName("action_close", "Close")),
                        tint = contentCs.onSurfaceVariant,
                    )
                }
            }
            if (!errorMessage.isNullOrBlank()) {
                val errorColors = contentCs.opaqueContainerColors(ContainerTone.ERROR)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(errorColors.container)
                        .padding(
                            horizontal = resolveThemedCardRuleAwareHorizontalPadding(
                                look = LocalLinkpointLook.current,
                                defaultHorizontal = LocalLinkpointDensity.current.screenPadding,
                            ),
                            vertical = LocalLinkpointDensity.current.compactSpacing,
                        )
                        .linkpointAssertiveAlert()
                        .testTag("try_on_handoff_error"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Status.BadgeAlert,
                        contentDescription = null,
                        tint = errorColors.content,
                        modifier = Modifier.size(16.dp),
                    )
                    Text(
                        text = errorMessage,
                        style = MaterialTheme.typography.labelSmall,
                        color = errorColors.content,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

private fun TriageBatchExecutionResult.toHandoffErrorUiText(): UiText? {
    val details = failureDetails.joinToString("\n").trim()
    return when {
        details.isNotEmpty() -> UiText.DynamicString(details)
        failedCount > 0 -> UiText.StringResource(ViewerResourceBridge.stringResByName("world_action_error_request_failed", "Request failed"))
        else -> null
    }
}

private fun describeTryOnUndoAction(
    context: android.content.Context,
    command: InventoryUndoCommand,
): String = when (command) {
    is InventoryUndoCommand.Rename -> context.getString(
        ViewerResourceBridge.stringResByName("inventory_undo_action_rename", "rename"),
    )

    is InventoryUndoCommand.Move -> context.getString(
        ViewerResourceBridge.stringResByName("inventory_undo_action_move", "move"),
    )

    is InventoryUndoCommand.Trash -> context.getString(
        ViewerResourceBridge.stringResByName("inventory_undo_action_trash", "move to Trash"),
    )

    is InventoryUndoCommand.Batch -> context.getString(
        ViewerResourceBridge.stringResByName("inventory_undo_action_triage", "triage"),
    )
}

private fun Exception.toHandoffErrorUiText(context: android.content.Context): UiText = UiText.DynamicString(
    toUserFacingError(context, ViewerResourceBridge.stringResByName("world_action_error_request_failed", "Request failed")),
)

@Composable
private fun formatArcDeltaLabel(
    deltaArc: Int?,
    numberFormat: NumberFormat,
): String = when {
    deltaArc == null -> stringResource(ViewerResourceBridge.stringResByName("try_on_arc_delta_unknown", "— ARC"))
    deltaArc >= 0 -> stringResource(ViewerResourceBridge.stringResByName("try_on_arc_delta_positive", "+%1\$s ARC"), numberFormat.format(deltaArc))
    else -> stringResource(ViewerResourceBridge.stringResByName("try_on_arc_delta_negative", "-%1\$s ARC"), numberFormat.format(abs(deltaArc)))
}
