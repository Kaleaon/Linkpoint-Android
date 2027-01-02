package app.linkpoint.viewer.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.MemoryTrimTier
import app.linkpoint.core.model.AbuseReportCategory
import app.linkpoint.core.model.AbuseReportResult
import app.linkpoint.core.model.AbuseReportTransport
import app.linkpoint.core.util.runCatchingCancellable
import app.linkpoint.viewer.BoundedBitmapDecoder
import app.linkpoint.viewer.BuildConfig
import app.linkpoint.viewer.IncidentEvidenceDossier
import app.linkpoint.viewer.IncidentEvidenceFormatting
import app.linkpoint.viewer.IncidentEvidenceLockerStore
import app.linkpoint.viewer.IncidentEvidenceSource
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.activeEvidenceAccountScope
import app.linkpoint.viewer.submitEvidenceDossier
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.ScreenHeaderDividerStyle
import app.linkpoint.viewer.theme.ScreenHeaderStyle
import app.linkpoint.viewer.theme.themedSurfaceTint
import app.linkpoint.viewer.ui.components.AccessibleControlsDefaults
import app.linkpoint.viewer.ui.components.AdaptiveSheetArchetype
import app.linkpoint.viewer.ui.components.ArtDecoRuleHeaderDivider
import app.linkpoint.viewer.ui.components.LinkpointHorizontalScrollStrip
import app.linkpoint.viewer.ui.components.PipBoyHeaderTelemetryRule
import app.linkpoint.viewer.ui.components.StargateTacticalRuleDivider
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedAdaptiveKeyValueRow
import app.linkpoint.viewer.ui.components.ThemedBottomSheet
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedCheckbox
import app.linkpoint.viewer.ui.components.ThemedDividerStyle
import app.linkpoint.viewer.ui.components.ThemedDropdownMenuItem
import app.linkpoint.viewer.ui.components.ThemedDropdownSelector
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.compactChromeAdaptiveVerticalScroll
import app.linkpoint.viewer.ui.components.linkpointBringIntoViewOnFocus
import app.linkpoint.viewer.ui.components.resolveThemedCardRuleAwareHorizontalPadding
import app.linkpoint.viewer.ui.components.viewportBoundedAspectRatio
import app.linkpoint.viewer.ui.components.worldTextInputFocus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val EVIDENCE_DRAFT_PERSIST_DEBOUNCE_MS = 300L
internal const val EVIDENCE_THUMBNAIL_PREVIEW_MAX_EDGE_PX = 512

internal fun decodeEvidenceThumbnailPreviewBitmap(
    bytes: ByteArray,
    maxEdgePx: Int = EVIDENCE_THUMBNAIL_PREVIEW_MAX_EDGE_PX,
): Bitmap? = BoundedBitmapDecoder.decodeByteArray(
    bytes = bytes,
    maxEdgePx = maxEdgePx,
    preferredConfig = Bitmap.Config.RGB_565,
)

/**
 * Root-mounted Incident Evidence Locker modal sheet.
 *
 * Allows residents to review pre-captured Panic Shield scenes and clipped chat/radar/Grief Guard
 * proof from a safe region, edit report details with automatic local persistence (zero discard
 * prompts on close), and explicitly submit an abuse report with the frozen J2K screenshot.
 */
@Composable
fun IncidentEvidenceLockerSheet(
    host: ViewerHost,
    onDismiss: () -> Unit,
) {
    IncidentEvidenceLockerSheet(
        host = host,
        onDismiss = onDismiss,
        submitDossier = { dossierId ->
            host.submitEvidenceDossier(
                dossierId = dossierId,
                versionString = "Linkpoint Viewer ${BuildConfig.VERSION_NAME}",
            )
        },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun IncidentEvidenceLockerSheet(
    host: ViewerHost,
    onDismiss: () -> Unit,
    submitDossier: suspend (String) -> AbuseReportResult,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val initialSelectedId by host.evidenceLockerSelectedDossierId.collectAsStateWithLifecycle()
    val accountScope = host.activeEvidenceAccountScope()
    var isSubmitting by remember(accountScope) { mutableStateOf(false) }
    var errorMessage by remember(accountScope) { mutableStateOf<String?>(null) }
    val submitFailedMsg = stringResource(R.string.report_abuse_error_submit_failed)
    val paneTitle = stringResource(R.string.evidence_locker_title)
    var flushBeforeDismiss: () -> Unit by remember { mutableStateOf({}) }
    var headerActiveDossier by remember(accountScope) { mutableStateOf<IncidentEvidenceDossier?>(null) }
    var deleteActiveDossier: (String) -> Unit by remember(accountScope) { mutableStateOf({}) }
    val dismissSheet: () -> Unit = {
        if (!isSubmitting) {
            flushBeforeDismiss()
            onDismiss()
        }
    }
    val headerSubtitle = headerActiveDossier?.let { dossier ->
        stringResource(
            R.string.evidence_locker_subtitle_saved,
            evidenceSourceLabel(dossier.source),
            IncidentEvidenceFormatting.formatUtcHourMinute(dossier.createdAtMs),
        )
    }

    ThemedBottomSheet(
        onDismissRequest = dismissSheet,
        title = paneTitle,
        subtitle = headerSubtitle,
        paneTitleText = paneTitle,
        onClose = dismissSheet,
        closeTestTag = "evidence_locker_back_btn",
        closeContentDescription = stringResource(R.string.evidence_locker_back_cd),
        headerActions = headerActiveDossier?.let { dossier ->
            {
                ThemedIconButton(
                    onClick = { deleteActiveDossier(dossier.id) },
                    enabled = !isSubmitting,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("evidence_locker_delete_btn"),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Action.DeleteOutline,
                        contentDescription = stringResource(R.string.evidence_locker_delete_cd),
                        tint = MaterialTheme.colorScheme.error,
                    )
                }
            }
        },
        scrollableBody = false,
        archetype = AdaptiveSheetArchetype.CONTENT_READER,
        canDismiss = !isSubmitting,
        compactHeightScrollAdaptive = true,
        showDragHandle = true,
    ) {
        IncidentEvidenceLockerSheetBody(
            store = host.incidentEvidenceLockerStore,
            accountScope = accountScope,
            initialSelectedId = initialSelectedId,
            isSubmitting = isSubmitting,
            errorMessage = errorMessage,
            onClearError = { errorMessage = null },
            onRegisterFlushHandler = { handler -> flushBeforeDismiss = handler },
            onActiveDossierChanged = { dossier, deleteHandler ->
                headerActiveDossier = dossier
                deleteActiveDossier = deleteHandler
            },
            showTopBar = false,
            onCreateNewDraft = {
                val region = host.session.region.value
                host.incidentEvidenceLockerStore.createDossier(
                    accountScope = accountScope,
                    source = IncidentEvidenceSource.MANUAL,
                    regionName = region?.name,
                    regionId = region?.regionId,
                    position = host.session.agentPosition.value,
                )?.id
            },
            onSubmitDossier = { dossierId ->
                if (!isSubmitting) {
                    isSubmitting = true
                    errorMessage = null
                    val _ = scope.launch {
                        val result: Result<AbuseReportResult> = try {
                            runCatchingCancellable {
                                submitDossier(dossierId)
                            }
                        } finally {
                            isSubmitting = false
                        }
                        result.onFailure { err ->
                            if (err is CancellationException) throw err
                            errorMessage = err.toUserFacingError(
                                context = context,
                                fallbackMessage = submitFailedMsg,
                                logTag = "IncidentEvidenceLockerSheet",
                            )
                        }
                    }
                }
            },
            onClose = dismissSheet,
            textInputModifier = Modifier.worldTextInputFocus(host.worldInput),
            memoryTrimEvents = host.creativeToolTrimEvent,
        )
    }
}

@Composable
internal fun IncidentEvidenceLockerSheetBody(
    store: IncidentEvidenceLockerStore,
    accountScope: String,
    initialSelectedId: String?,
    isSubmitting: Boolean,
    errorMessage: String?,
    onClearError: () -> Unit,
    onCreateNewDraft: () -> String?,
    onSubmitDossier: (String) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    textInputModifier: Modifier = Modifier,
    showTopBar: Boolean = true,
    onRegisterFlushHandler: ((() -> Unit) -> Unit)? = null,
    onActiveDossierChanged: ((IncidentEvidenceDossier?, (String) -> Unit) -> Unit)? = null,
    memoryTrimEvents: StateFlow<ViewerHost.MemoryTrimEvent>? = null,
    readThumbnailBytes: suspend (accountScope: String, dossierId: String) -> ByteArray? = { scope, id ->
        withContext(Dispatchers.IO) {
            runCatchingCancellable {
                store.readScreenshotThumbBytes(scope, id)
            }.getOrNull()
        }
    },
    draftPersistDebounceMs: Long = EVIDENCE_DRAFT_PERSIST_DEBOUNCE_MS,
) {
    val dossiers by remember(store, accountScope) {
        store.observeDossiers(accountScope)
    }.collectAsStateWithLifecycle()
    var selectedDossierId by remember(initialSelectedId, accountScope) {
        mutableStateOf(initialSelectedId)
    }
    val activeDossier = remember(dossiers, selectedDossierId) {
        dossiers.firstOrNull { it.id == selectedDossierId } ?: dossiers.firstOrNull()
    }
    val activeDossierId = activeDossier?.id
    val activeThumbFileName = activeDossier?.screenshotThumbFileName
    var thumbnailBytes by remember { mutableStateOf<ByteArray?>(null) }
    var thumbnailTrimmed by remember { mutableStateOf(false) }

    LaunchedEffect(activeDossierId, activeThumbFileName, accountScope) {
        thumbnailTrimmed = false
        thumbnailBytes = null
        if (activeDossierId != null && !activeThumbFileName.isNullOrBlank()) {
            val loaded = readThumbnailBytes(accountScope, activeDossierId)
            if (!thumbnailTrimmed) {
                thumbnailBytes = loaded
            }
        }
    }

    LaunchedEffect(memoryTrimEvents) {
        val trimFlow = memoryTrimEvents ?: return@LaunchedEffect
        trimFlow.drop(1).collect { event ->
            when (event.tier) {
                MemoryTrimTier.MODERATE,
                MemoryTrimTier.NORMAL,
                MemoryTrimTier.AGGRESSIVE,
                -> {
                    thumbnailTrimmed = true
                    thumbnailBytes = null
                }
            }
        }
    }

    var draftSummary by rememberSaveable(activeDossierId, accountScope) {
        mutableStateOf(activeDossier?.summary.orEmpty())
    }
    var draftDetails by rememberSaveable(activeDossierId, accountScope) {
        mutableStateOf(activeDossier?.details.orEmpty())
    }
    var summaryDirty by rememberSaveable(activeDossierId, accountScope) {
        mutableStateOf(false)
    }
    var detailsDirty by rememberSaveable(activeDossierId, accountScope) {
        mutableStateOf(false)
    }
    var lastObservedStoreSummary by remember(activeDossierId, accountScope) {
        mutableStateOf(activeDossier?.summary)
    }
    var lastObservedStoreDetails by remember(activeDossierId, accountScope) {
        mutableStateOf(activeDossier?.details)
    }

    LaunchedEffect(activeDossierId, accountScope, activeDossier?.summary, activeDossier?.details) {
        val current = activeDossier ?: return@LaunchedEffect
        if (current.summary != lastObservedStoreSummary) {
            lastObservedStoreSummary = current.summary
            if (!summaryDirty) {
                draftSummary = current.summary
            }
        }
        if (current.details != lastObservedStoreDetails) {
            lastObservedStoreDetails = current.details
            if (!detailsDirty) {
                draftDetails = current.details
            }
        }
    }

    val flushPendingDraft: () -> Unit = {
        val dId = activeDossierId
        if ((summaryDirty || detailsDirty) && dId != null) {
            val summaryToSave = draftSummary
            val detailsToSave = draftDetails
            val saveSummary = summaryDirty
            val saveDetails = detailsDirty
            summaryDirty = false
            detailsDirty = false
            val updated = store.updateDraft(accountScope, dId) { d ->
                d.copy(
                    summary = if (saveSummary) {
                        summaryToSave.take(IncidentEvidenceLockerStore.MAX_SUMMARY_CHARS)
                    } else {
                        d.summary
                    },
                    details = if (saveDetails) {
                        detailsToSave.take(IncidentEvidenceLockerStore.MAX_DETAILS_CHARS)
                    } else {
                        d.details
                    },
                )
            }
            if (updated != null) {
                if (saveSummary) lastObservedStoreSummary = updated.summary
                if (saveDetails) lastObservedStoreDetails = updated.details
            }
        }
    }
    val latestFlush by rememberUpdatedState(flushPendingDraft)

    LaunchedEffect(onRegisterFlushHandler) {
        onRegisterFlushHandler?.invoke { latestFlush() }
    }

    LaunchedEffect(activeDossierId, draftSummary, draftDetails, summaryDirty, detailsDirty) {
        if ((summaryDirty || detailsDirty) && activeDossierId != null) {
            delay(draftPersistDebounceMs)
            flushPendingDraft()
        }
    }

    DisposableEffect(activeDossierId, accountScope) {
        onDispose {
            latestFlush()
        }
    }

    val deleteDossier: (String) -> Unit = { dossierId ->
        if (dossierId == activeDossierId) {
            summaryDirty = false
            detailsDirty = false
        }
        val _ = store.deleteDossier(accountScope, dossierId)
        if (selectedDossierId == dossierId) {
            selectedDossierId = null
        }
        onClearError()
    }
    val latestDeleteDossier by rememberUpdatedState(deleteDossier)

    LaunchedEffect(activeDossier, onActiveDossierChanged) {
        onActiveDossierChanged?.invoke(activeDossier) { dossierId ->
            latestDeleteDossier(dossierId)
        }
    }

    IncidentEvidenceLockerContent(
        dossiers = dossiers,
        activeDossier = activeDossier,
        thumbnailBytes = thumbnailBytes,
        draftSummary = draftSummary,
        draftDetails = draftDetails,
        isSubmitting = isSubmitting,
        errorMessage = errorMessage,
        onSelectDossier = { id ->
            if (id != activeDossierId) {
                flushPendingDraft()
            }
            selectedDossierId = id
            onClearError()
        },
        onCreateNewDraft = {
            flushPendingDraft()
            val createdId = onCreateNewDraft()
            if (createdId != null) {
                selectedDossierId = createdId
            }
        },
        onDeleteDossier = deleteDossier,
        onSelectTarget = { dossierId, targetId ->
            flushPendingDraft()
            val _ = store.updateDraft(accountScope, dossierId) { d ->
                d.copy(selectedTargetId = targetId)
            }
        },
        onToggleChatClip = { dossierId, clipId, included ->
            val isCurrent = dossierId == activeDossierId
            val saveSummary = isCurrent && summaryDirty
            val saveDetails = isCurrent && detailsDirty
            val capturedSummary = draftSummary
            val capturedDetails = draftDetails
            if (isCurrent) {
                summaryDirty = false
                detailsDirty = false
            }
            val updated = store.updateDraft(accountScope, dossierId) { d ->
                val baseSummary = if (saveSummary) {
                    capturedSummary.take(IncidentEvidenceLockerStore.MAX_SUMMARY_CHARS)
                } else {
                    d.summary
                }
                val baseDetails = if (saveDetails) {
                    capturedDetails.take(IncidentEvidenceLockerStore.MAX_DETAILS_CHARS)
                } else {
                    d.details
                }
                val nextClips = d.chatClips.map { c ->
                    if (c.id == clipId) c.copy(includedInDetails = included) else c
                }
                d.copy(
                    summary = baseSummary,
                    chatClips = nextClips,
                    details = IncidentEvidenceFormatting.syncDetailsWithEvidence(
                        currentDetails = baseDetails,
                        chatClips = nextClips,
                        griefGuardIncidents = d.griefGuardIncidents,
                    ),
                )
            }
            if (updated != null && isCurrent) {
                if (saveSummary) lastObservedStoreSummary = updated.summary
                draftDetails = updated.details
                lastObservedStoreDetails = updated.details
            }
        },
        onSelectCategory = { dossierId, category ->
            onClearError()
            flushPendingDraft()
            val _ = store.updateDraft(accountScope, dossierId) { d ->
                d.copy(categoryId = category.id)
            }
        },
        onUpdateSummary = { _, value ->
            onClearError()
            val bounded = value.take(IncidentEvidenceLockerStore.MAX_SUMMARY_CHARS)
            if (bounded != draftSummary) {
                draftSummary = bounded
                summaryDirty = true
            }
        },
        onUpdateDetails = { _, value ->
            onClearError()
            val bounded = value.take(IncidentEvidenceLockerStore.MAX_DETAILS_CHARS)
            if (bounded != draftDetails) {
                draftDetails = bounded
                detailsDirty = true
            }
        },
        onSubmitDossier = { dossierId ->
            flushPendingDraft()
            onSubmitDossier(dossierId)
        },
        onClose = {
            if (!isSubmitting) {
                flushPendingDraft()
                onClose()
            }
        },
        textInputModifier = textInputModifier,
        showTopBar = showTopBar,
        modifier = modifier,
    )
}

/**
 * Pure presentation & interaction body for the Incident Evidence Locker matching the approved
 * Stitch design mockup (`70f668b7d56c4dc08f2126048d9c550e`).
 */
@Composable
internal fun IncidentEvidenceLockerContent(
    dossiers: List<IncidentEvidenceDossier>,
    activeDossier: IncidentEvidenceDossier?,
    thumbnailBytes: ByteArray?,
    isSubmitting: Boolean,
    errorMessage: String?,
    onSelectDossier: (String) -> Unit,
    onCreateNewDraft: () -> Unit,
    onDeleteDossier: (String) -> Unit,
    onSelectTarget: (dossierId: String, targetId: String) -> Unit,
    onToggleChatClip: (dossierId: String, clipId: String, included: Boolean) -> Unit,
    onSelectCategory: (dossierId: String, category: AbuseReportCategory) -> Unit,
    onUpdateSummary: (dossierId: String, summary: String) -> Unit,
    onUpdateDetails: (dossierId: String, details: String) -> Unit,
    onSubmitDossier: (dossierId: String) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    textInputModifier: Modifier = Modifier,
    showTopBar: Boolean = true,
    decodedThumbnail: ImageBitmap? = null,
    draftSummary: String = activeDossier?.summary.orEmpty(),
    draftDetails: String = activeDossier?.details.orEmpty(),
) {
    val cs = MaterialTheme.colorScheme
    val density = LocalLinkpointDensity.current
    var categoryMenuOpen by remember(activeDossier?.id) { mutableStateOf(false) }

    val resolvedThumbnail by produceState(
        initialValue = decodedThumbnail,
        key1 = decodedThumbnail,
        key2 = thumbnailBytes,
    ) {
        value = decodedThumbnail ?: thumbnailBytes?.takeIf { it.isNotEmpty() }?.let { bytes ->
            withContext(Dispatchers.IO) {
                runCatchingCancellable {
                    decodeEvidenceThumbnailPreviewBitmap(bytes)?.asImageBitmap()
                }.getOrNull()
            }
        }
    }

    val badgeBackdrop = cs.themedSurfaceTint(
        tint = cs.surface,
        alpha = 0.85f,
        opaqueFallback = cs.surface,
        foreground = cs.onSurface,
    )
    val scrimBottomColor = cs.themedSurfaceTint(
        tint = cs.surface,
        alpha = 0.92f,
        opaqueFallback = cs.surface,
        foreground = cs.onSurface,
    )
    val selectedTargetFill = cs.themedSurfaceTint(
        tint = cs.errorContainer,
        alpha = 0.25f,
        opaqueFallback = cs.errorContainer,
        foreground = cs.onSurface,
    )

    Column(
        modifier = modifier
            .fillMaxWidth()
            .testTag("incident_evidence_locker_sheet"),
    ) {
        if (showTopBar) {
            IncidentEvidenceLockerTopBar(
                activeDossier = activeDossier,
                isSubmitting = isSubmitting,
                onClose = onClose,
                onDeleteDossier = onDeleteDossier,
            )
        }

        if (activeDossier == null) {
            IncidentEvidenceLockerEmptyState(
                onCreateNewDraft = onCreateNewDraft,
                modifier = Modifier.compactChromeAdaptiveVerticalScroll(
                    columnScope = this,
                    fill = false,
                ),
            )
        } else {
            // Scrollable Body
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .compactChromeAdaptiveVerticalScroll(
                        columnScope = this,
                        fill = false,
                    )
                    .padding(horizontal = density.screenPadding, vertical = density.listSpacing),
                verticalArrangement = Arrangement.spacedBy(density.sectionSpacing),
            ) {
                if (dossiers.size > 1) {
                    IncidentEvidenceDossierSwitcherStrip(
                        dossiers = dossiers,
                        activeDossierId = activeDossier.id,
                        onSelectDossier = onSelectDossier,
                    )
                }

                activeDossier.submission?.let { sub ->
                    val submittedTime = IncidentEvidenceFormatting.formatUtcHourMinute(sub.submittedAtMs)
                    val bannerMsg = if (sub.transport == AbuseReportTransport.CAPABILITY_WITH_SCREENSHOT && sub.screenshotUploaded) {
                        stringResource(R.string.evidence_locker_submitted_capability, submittedTime)
                    } else {
                        stringResource(R.string.evidence_locker_submitted_udp, submittedTime)
                    }
                    ThemedInlineStatusBanner(
                        message = bannerMsg,
                        tone = StatusBadgeTone.PRIMARY,
                        icon = LinkpointIcons.Status.CheckCircle,
                        modifier = Modifier.testTag("evidence_locker_submitted_badge"),
                    )
                }

                IncidentEvidenceFrozenSceneCard(
                    activeDossier = activeDossier,
                    decodedThumbnail = resolvedThumbnail,
                    badgeBackdrop = badgeBackdrop,
                    scrimBottomColor = scrimBottomColor,
                )

                if (activeDossier.targets.isNotEmpty()) {
                    IncidentEvidenceTargetsSection(
                        activeDossier = activeDossier,
                        isSubmitting = isSubmitting,
                        selectedTargetFill = selectedTargetFill,
                        onSelectTarget = onSelectTarget,
                    )
                }

                if (activeDossier.chatClips.isNotEmpty()) {
                    IncidentEvidenceChatClipsSection(
                        activeDossier = activeDossier,
                        isSubmitting = isSubmitting,
                        onToggleChatClip = onToggleChatClip,
                    )
                }

                if (activeDossier.griefGuardIncidents.isNotEmpty()) {
                    IncidentEvidenceGriefGuardSection(
                        incidents = activeDossier.griefGuardIncidents,
                    )
                }

                IncidentEvidenceDetailsForm(
                    activeDossier = activeDossier,
                    draftSummary = draftSummary,
                    draftDetails = draftDetails,
                    isSubmitting = isSubmitting,
                    errorMessage = errorMessage,
                    categoryMenuOpen = categoryMenuOpen,
                    onCategoryMenuOpenChange = { categoryMenuOpen = it },
                    onSelectCategory = onSelectCategory,
                    onUpdateSummary = onUpdateSummary,
                    onUpdateDetails = onUpdateDetails,
                    modifier = textInputModifier,
                )

                Spacer(Modifier.height(density.compactSpacing))
            }

            IncidentEvidenceBottomBar(
                activeDossier = activeDossier,
                draftSummary = draftSummary,
                isSubmitting = isSubmitting,
                onDeleteDossier = onDeleteDossier,
                onSubmitDossier = onSubmitDossier,
            )
        }
    }
}

@Composable
private fun IncidentEvidenceLockerTopBar(
    activeDossier: IncidentEvidenceDossier?,
    isSubmitting: Boolean,
    onClose: () -> Unit,
    onDeleteDossier: (String) -> Unit,
) {
    val layout = LocalLinkpointLayout.current
    val look = LocalLinkpointLook.current
    val lp = LocalLinkpoint.current
    val cs = MaterialTheme.colorScheme
    val typography = MaterialTheme.typography
    val density = LocalLinkpointDensity.current
    val resolvedStyle = LookResolver.resolveScreenHeaderStyle(
        layout = layout,
        colorScheme = cs,
        typography = typography,
        accentColor = cs.primary,
        extra = lp,
        highContrast = look.highContrast,
    )
    Column(modifier = Modifier.fillMaxWidth()) {
        ThemedSurface(
            role = ThemedSurfaceRole.PANEL,
            containerColor = resolvedStyle.containerColor,
            contentColor = resolvedStyle.contentColor,
            useDefaultBorder = false,
            allowBorderlessInBrutalist = true,
            modifier = Modifier.fillMaxWidth(),
        ) {
            val surfaceCs = MaterialTheme.colorScheme
            val deleteIconTint = ColorContrast.ensureMinContrast(
                fg = surfaceCs.error,
                bg = resolvedStyle.opaqueReferenceBackground,
                minRatio = ColorContrast.textFloor(look.highContrast),
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = density.compactSpacing, vertical = density.compactSpacing),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(density.compactSpacing),
            ) {
                ThemedIconButton(
                    onClick = onClose,
                    enabled = !isSubmitting,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("evidence_locker_back_btn"),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Nav.Back,
                        contentDescription = stringResource(R.string.evidence_locker_back_cd),
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = resolvedStyle.formatTitle(stringResource(R.string.evidence_locker_title)),
                        style = resolvedStyle.titleStyle,
                        color = resolvedStyle.contentColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.testTag("evidence_locker_header_title"),
                    )
                    if (activeDossier != null) {
                        Text(
                            text = stringResource(
                                R.string.evidence_locker_subtitle_saved,
                                evidenceSourceLabel(activeDossier.source),
                                IncidentEvidenceFormatting.formatUtcHourMinute(activeDossier.createdAtMs),
                            ),
                            style = resolvedStyle.subtitleStyle,
                            color = resolvedStyle.subtitleColor,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                if (activeDossier != null) {
                    ThemedIconButton(
                        onClick = { onDeleteDossier(activeDossier.id) },
                        enabled = !isSubmitting,
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .testTag("evidence_locker_delete_btn"),
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.Action.DeleteOutline,
                            contentDescription = stringResource(R.string.evidence_locker_delete_cd),
                            tint = deleteIconTint,
                        )
                    }
                }
            }
        }
        IncidentEvidenceLockerTopBarDivider(style = resolvedStyle)
    }
}

@Composable
private fun IncidentEvidenceLockerTopBarDivider(style: ScreenHeaderStyle) {
    when (style.dividerStyle) {
        ScreenHeaderDividerStyle.NONE -> Unit

        ScreenHeaderDividerStyle.SINGLE -> ThemedHorizontalDivider(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("evidence_locker_header_single_divider"),
            thickness = style.dividerThickness,
            color = style.dividerColor,
        )

        ScreenHeaderDividerStyle.DOUBLE_EDITORIAL -> ThemedHorizontalDivider(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("evidence_locker_header_double_editorial_divider"),
            style = ThemedDividerStyle.DOUBLE_EDITORIAL,
        )

        ScreenHeaderDividerStyle.ART_DECO_RULE -> ArtDecoRuleHeaderDivider(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("evidence_locker_header_art_deco_divider"),
            metallic = LocalLinkpoint.current.metallic,
            fallbackAccent = MaterialTheme.colorScheme.primary,
            showSteppedTicks = true,
            surfaceBackground = style.opaqueReferenceBackground,
        )

        ScreenHeaderDividerStyle.STARGATE_TACTICAL_RULE -> StargateTacticalRuleDivider(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("evidence_locker_header_stargate_divider"),
            accentColor = style.accentBandColor,
            surfaceBackground = style.opaqueReferenceBackground,
        )

        ScreenHeaderDividerStyle.PIP_BOY_TELEMETRY_RULE -> PipBoyHeaderTelemetryRule(
            modifier = Modifier
                .fillMaxWidth()
                .height(4.dp)
                .testTag("evidence_locker_header_pipboy_divider")
                .clearAndSetSemantics {},
            accentColor = style.accentBandColor,
            surfaceBackground = style.opaqueReferenceBackground,
        )
    }
}

@Composable
private fun IncidentEvidenceLockerEmptyState(
    onCreateNewDraft: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val density = LocalLinkpointDensity.current
    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(density.sectionSpacing),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(density.listSpacing),
        ) {
            Icon(
                imageVector = LinkpointIcons.Status.ReportAbuse,
                contentDescription = null,
                tint = cs.onSurfaceVariant,
                modifier = Modifier.size(40.dp),
            )
            Text(
                text = stringResource(R.string.evidence_locker_empty_title),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = cs.onSurface,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth(),
            )
            Text(
                text = stringResource(R.string.evidence_locker_empty_body),
                style = MaterialTheme.typography.bodyMedium,
                color = cs.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth(),
            )
            ThemedButton(
                onClick = onCreateNewDraft,
                variant = ThemedButtonVariant.PRIMARY,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("evidence_locker_new_draft_btn"),
            ) {
                Text(stringResource(R.string.evidence_locker_new_draft_action))
            }
        }
    }
}

@Composable
private fun IncidentEvidenceDossierSwitcherStrip(
    dossiers: List<IncidentEvidenceDossier>,
    activeDossierId: String,
    onSelectDossier: (String) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val density = LocalLinkpointDensity.current
    LinkpointHorizontalScrollStrip(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(density.compactSpacing),
    ) {
        dossiers.forEachIndexed { index, dossier ->
            val selected = dossier.id == activeDossierId
            val chipLabel = dossier.regionName?.takeIf { it.isNotBlank() }
                ?: stringResource(R.string.evidence_locker_dossier_chip_label, index + 1)
            ThemedSurface(
                onClick = { onSelectDossier(dossier.id) },
                selected = selected,
                role = ThemedSurfaceRole.TILE,
                containerColor = if (selected) cs.primaryContainer else cs.surfaceContainerLow,
                borderColor = if (selected) cs.primary else null,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .linkpointBringIntoViewOnFocus()
                    .testTag("evidence_locker_dossier_tab_${dossier.id}"),
            ) {
                val surfaceCs = MaterialTheme.colorScheme
                Row(
                    modifier = Modifier.padding(
                        horizontal = density.cardPadding,
                        vertical = density.compactSpacing,
                    ),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(density.compactSpacing),
                ) {
                    Text(
                        text = chipLabel,
                        style = MaterialTheme.typography.labelLarge,
                        color = if (selected) surfaceCs.onPrimaryContainer else surfaceCs.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (dossier.isSubmitted) {
                        Text(
                            text = stringResource(R.string.evidence_locker_submitted_badge),
                            style = MaterialTheme.typography.labelSmall,
                            color = surfaceCs.primary,
                        )
                    }
                }
            }
        }
    }
}

internal data class IncidentEvidenceSceneCaptionScrim(
    val flatFillColor: Color?,
    val gradientStops: List<Color>,
)

internal fun resolveIncidentEvidenceSceneCaptionScrim(
    scrimBottomColor: Color,
    useFlatWireframeChrome: Boolean = false,
): IncidentEvidenceSceneCaptionScrim = if (useFlatWireframeChrome) {
    val opaqueFill = scrimBottomColor.copy(alpha = 1f)
    IncidentEvidenceSceneCaptionScrim(
        flatFillColor = opaqueFill,
        gradientStops = listOf(opaqueFill, opaqueFill),
    )
} else {
    IncidentEvidenceSceneCaptionScrim(
        flatFillColor = null,
        gradientStops = listOf(Color.Transparent, scrimBottomColor),
    )
}

@Composable
private fun IncidentEvidenceFrozenSceneCard(
    activeDossier: IncidentEvidenceDossier,
    decodedThumbnail: androidx.compose.ui.graphics.ImageBitmap?,
    badgeBackdrop: Color,
    scrimBottomColor: Color,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val useFlatWireframeChrome = look.usesFlatWireframeOverflowChrome()
    val density = LocalLinkpointDensity.current
    val captionScrim = resolveIncidentEvidenceSceneCaptionScrim(
        scrimBottomColor = scrimBottomColor,
        useFlatWireframeChrome = useFlatWireframeChrome,
    )
    ThemedSurface(
        role = ThemedSurfaceRole.CARD,
        containerColor = cs.surfaceContainerLow,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("evidence_locker_scene_card"),
    ) {
        val surfaceCs = MaterialTheme.colorScheme
        Column(modifier = Modifier.fillMaxWidth()) {
            Box(
                modifier = Modifier
                    .align(Alignment.CenterHorizontally)
                    .viewportBoundedAspectRatio(
                        ratio = 16f / 9f,
                        compactHeightFraction = 0.42f,
                        minHeight = 140.dp,
                    )
                    .background(surfaceCs.surfaceContainerLowest),
            ) {
                if (decodedThumbnail != null) {
                    Image(
                        bitmap = decodedThumbnail,
                        contentDescription = stringResource(R.string.evidence_locker_frozen_j2k_badge),
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .fillMaxSize()
                            .testTag("evidence_locker_preview_image"),
                    )
                } else {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .testTag("evidence_locker_preview_placeholder"),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.Media.CameraSnapshot,
                            contentDescription = null,
                            tint = surfaceCs.onSurfaceVariant,
                            modifier = Modifier.size(36.dp),
                        )
                    }
                }
                // Top-right Frozen J2K badge
                ThemedSurface(
                    role = ThemedSurfaceRole.TILE,
                    containerColor = badgeBackdrop,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(density.compactSpacing)
                        .testTag("evidence_locker_frozen_badge"),
                ) {
                    val badgeCs = MaterialTheme.colorScheme
                    Text(
                        text = stringResource(
                            if (activeDossier.hasFrozenScreenshot) {
                                R.string.evidence_locker_frozen_j2k_badge
                            } else {
                                R.string.evidence_locker_no_screenshot_badge
                            },
                        ),
                        style = MaterialTheme.typography.labelSmall,
                        color = badgeCs.onSurface,
                        modifier = Modifier.padding(
                            horizontal = density.compactSpacing,
                            vertical = density.microSpacing,
                        ),
                    )
                }
                // Bottom Scrim with Region + Coords
                val captionBackgroundModifier = if (captionScrim.flatFillColor != null) {
                    Modifier.background(captionScrim.flatFillColor)
                } else {
                    Modifier.background(
                        Brush.verticalGradient(
                            colors = captionScrim.gradientStops,
                        ),
                    )
                }
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .fillMaxWidth()
                        .then(captionBackgroundModifier)
                        .padding(
                            horizontal = resolveThemedCardRuleAwareHorizontalPadding(
                                look = look,
                                defaultHorizontal = density.cardPadding,
                            ),
                            vertical = density.compactSpacing,
                        )
                        .testTag("evidence_locker_scene_caption_scrim"),
                ) {
                    Text(
                        text = ReportAbuseValidation.formatLocation(
                            activeDossier.regionName,
                            activeDossier.position,
                        ),
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = surfaceCs.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            ThemedHorizontalDivider()
            ThemedAdaptiveKeyValueRow(
                label = { labelModifier ->
                    Text(
                        text = stringResource(R.string.evidence_locker_captured_label),
                        style = MaterialTheme.typography.bodyMedium,
                        color = surfaceCs.onSurfaceVariant,
                        modifier = labelModifier,
                    )
                },
                value = { valueModifier ->
                    Text(
                        text = "${IncidentEvidenceFormatting.formatUtcHourMinute(activeDossier.screenshotCapturedAtMs ?: activeDossier.createdAtMs)} UTC · ${evidenceSourceLabel(activeDossier.source)}",
                        style = MaterialTheme.typography.bodyMedium,
                        color = surfaceCs.onSurface,
                        textAlign = TextAlign.End,
                        modifier = valueModifier,
                    )
                },
                rowVerticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(
                        horizontal = resolveThemedCardRuleAwareHorizontalPadding(
                            look = LocalLinkpointLook.current,
                            defaultHorizontal = density.screenPadding,
                        ),
                        vertical = density.listSpacing,
                    ),
            )
        }
    }
}

@Composable
private fun IncidentEvidenceTargetsSection(
    activeDossier: IncidentEvidenceDossier,
    isSubmitting: Boolean,
    selectedTargetFill: Color,
    onSelectTarget: (dossierId: String, targetId: String) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val density = LocalLinkpointDensity.current
    Column(verticalArrangement = Arrangement.spacedBy(density.compactSpacing)) {
        ThemedSectionTitle(
            title = stringResource(
                R.string.evidence_locker_captured_targets_header,
                activeDossier.targets.size,
            ),
            fillMaxWidth = true,
        )
        LinkpointHorizontalScrollStrip(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(density.compactSpacing),
        ) {
            activeDossier.targets.forEach { target ->
                val isSelected = activeDossier.selectedTarget?.id == target.id
                ThemedSurface(
                    onClick = { onSelectTarget(activeDossier.id, target.id) },
                    enabled = !activeDossier.isSubmitted && !isSubmitting,
                    selected = isSelected,
                    role = ThemedSurfaceRole.TILE,
                    containerColor = if (isSelected) selectedTargetFill else cs.surfaceContainerLow,
                    borderColor = if (isSelected) cs.error else null,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .linkpointBringIntoViewOnFocus()
                        .testTag("evidence_locker_target_chip_${target.id}"),
                ) {
                    val surfaceCs = MaterialTheme.colorScheme
                    Box(
                        modifier = Modifier.padding(
                            horizontal = density.cardPadding,
                            vertical = density.compactSpacing,
                        ),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = target.displayLabel(),
                            style = MaterialTheme.typography.labelLarge,
                            color = if (isSelected) surfaceCs.onSurface else surfaceCs.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun IncidentEvidenceChatClipsSection(
    activeDossier: IncidentEvidenceDossier,
    isSubmitting: Boolean,
    onToggleChatClip: (dossierId: String, clipId: String, included: Boolean) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val density = LocalLinkpointDensity.current
    val look = LocalLinkpointLook.current
    val chatClipLabel = stringResource(R.string.evidence_locker_source_chat)
    Column(verticalArrangement = Arrangement.spacedBy(density.compactSpacing)) {
        ThemedSectionTitle(
            title = stringResource(
                R.string.evidence_locker_clipped_chat_header,
                activeDossier.chatClips.size,
            ),
            fillMaxWidth = true,
        )
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(look.cardStackSpacing),
        ) {
            activeDossier.chatClips.forEach { clip ->
                val checkboxContentDescription = AccessibleControlsDefaults.formatEntityActionLabel(
                    action = chatClipLabel,
                    entity = clip.senderName,
                    fallbackEntity = clip.bodyText,
                )
                ThemedSurface(
                    onClick = {
                        if (!activeDossier.isSubmitted && !isSubmitting) {
                            onToggleChatClip(activeDossier.id, clip.id, !clip.includedInDetails)
                        }
                    },
                    role = ThemedSurfaceRole.CARD,
                    containerColor = cs.surfaceContainerLow,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("evidence_locker_chat_clip_${clip.id}"),
                ) {
                    val surfaceCs = MaterialTheme.colorScheme
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(
                                horizontal = resolveThemedCardRuleAwareHorizontalPadding(
                                    look = look,
                                    defaultHorizontal = density.cardPadding,
                                ),
                                vertical = density.cardPadding,
                            ),
                        verticalAlignment = Alignment.Top,
                        horizontalArrangement = Arrangement.spacedBy(density.compactSpacing),
                    ) {
                        Box(
                            modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            ThemedCheckbox(
                                checked = clip.includedInDetails,
                                enabled = !activeDossier.isSubmitted && !isSubmitting,
                                onCheckedChange = { checked ->
                                    onToggleChatClip(activeDossier.id, clip.id, checked)
                                },
                                modifier = Modifier
                                    .semantics { contentDescription = checkboxContentDescription }
                                    .testTag("evidence_locker_chat_checkbox_${clip.id}"),
                            )
                        }
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .padding(top = density.microSpacing),
                            verticalArrangement = Arrangement.spacedBy(density.microSpacing),
                        ) {
                            Text(
                                text = "${clip.senderName} · ${IncidentEvidenceFormatting.formatUtcHourMinute(clip.timestampMs)}",
                                style = MaterialTheme.typography.labelMedium,
                                color = surfaceCs.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = clip.bodyText,
                                style = MaterialTheme.typography.bodyMedium,
                                color = surfaceCs.onSurface,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun IncidentEvidenceGriefGuardSection(
    incidents: List<app.linkpoint.viewer.IncidentEvidenceGriefGuardEntry>,
) {
    val cs = MaterialTheme.colorScheme
    val density = LocalLinkpointDensity.current
    val look = LocalLinkpointLook.current
    Column(verticalArrangement = Arrangement.spacedBy(density.compactSpacing)) {
        ThemedSectionTitle(
            title = stringResource(
                R.string.evidence_locker_grief_guard_header,
                incidents.size,
            ),
            fillMaxWidth = true,
        )
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(look.cardStackSpacing),
        ) {
            incidents.forEach { guard ->
                ThemedSurface(
                    role = ThemedSurfaceRole.CARD,
                    containerColor = cs.surfaceContainerLow,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("evidence_locker_grief_guard_${guard.incidentId}"),
                ) {
                    val surfaceCs = MaterialTheme.colorScheme
                    Text(
                        text = IncidentEvidenceFormatting.formatGriefGuardLine(guard),
                        style = MaterialTheme.typography.bodySmall,
                        color = surfaceCs.onSurface,
                        modifier = Modifier.padding(
                            horizontal = resolveThemedCardRuleAwareHorizontalPadding(
                                look = look,
                                defaultHorizontal = density.cardPadding,
                            ),
                            vertical = density.cardPadding,
                        ),
                    )
                }
            }
        }
    }
}

@Composable
private fun IncidentEvidenceDetailsForm(
    activeDossier: IncidentEvidenceDossier,
    draftSummary: String,
    draftDetails: String,
    isSubmitting: Boolean,
    errorMessage: String?,
    categoryMenuOpen: Boolean,
    onCategoryMenuOpenChange: (Boolean) -> Unit,
    onSelectCategory: (dossierId: String, category: AbuseReportCategory) -> Unit,
    onUpdateSummary: (dossierId: String, summary: String) -> Unit,
    onUpdateDetails: (dossierId: String, details: String) -> Unit,
    modifier: Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val density = LocalLinkpointDensity.current
    Column(verticalArrangement = Arrangement.spacedBy(density.listSpacing)) {
        val canEdit = !activeDossier.isSubmitted && !isSubmitting
        ThemedDropdownSelector(
            label = stringResource(R.string.report_abuse_category_label),
            selectedValue = activeDossier.selectedCategory?.let { stringResource(it.labelRes()) }
                ?: stringResource(R.string.report_abuse_category_placeholder),
            expanded = categoryMenuOpen,
            onExpandedChange = onCategoryMenuOpenChange,
            enabled = canEdit,
            modifier = Modifier.testTag("evidence_locker_category_selector"),
            menuModifier = Modifier
                .adaptiveViewportMaxHeight(
                    viewportFraction = 0.45f,
                    fallbackMaxHeight = 320.dp,
                )
                .testTag("evidence_locker_category_menu"),
        ) {
            AbuseReportCategory.entries.forEach { cat ->
                ThemedDropdownMenuItem(
                    text = {
                        Text(
                            text = stringResource(cat.labelRes()),
                            style = MaterialTheme.typography.bodySmall,
                        )
                    },
                    onClick = {
                        onCategoryMenuOpenChange(false)
                        onSelectCategory(activeDossier.id, cat)
                    },
                    modifier = Modifier.testTag("evidence_locker_category_${cat.id}"),
                )
            }
        }

        ThemedTextField(
            value = draftSummary,
            onValueChange = { onUpdateSummary(activeDossier.id, it) },
            label = { Text(stringResource(R.string.report_abuse_summary_label)) },
            placeholder = { Text(stringResource(R.string.report_abuse_summary_placeholder)) },
            singleLine = true,
            enabled = canEdit,
            modifier = Modifier
                .fillMaxWidth()
                .then(modifier)
                .testTag("evidence_locker_summary_field"),
        )

        ThemedTextField(
            value = draftDetails,
            onValueChange = { onUpdateDetails(activeDossier.id, it) },
            label = { Text(stringResource(R.string.report_abuse_details_label)) },
            placeholder = { Text(stringResource(R.string.report_abuse_details_placeholder)) },
            minLines = 3,
            maxLines = 8,
            enabled = canEdit,
            modifier = Modifier
                .fillMaxWidth()
                .then(modifier)
                .testTag("evidence_locker_details_field"),
        )

        Text(
            text = stringResource(R.string.evidence_locker_autosaved_note),
            style = MaterialTheme.typography.bodySmall,
            color = cs.onSurfaceVariant,
            modifier = Modifier.testTag("evidence_locker_autosaved_caption"),
        )

        errorMessage?.let { err ->
            ThemedInlineStatusBanner(
                message = err,
                tone = StatusBadgeTone.ERROR,
                textStyle = MaterialTheme.typography.labelMedium,
                liveRegionMode = LiveRegionMode.Polite,
                modifier = Modifier.testTag("evidence_locker_error_banner"),
            )
        }
    }
}

@Composable
private fun IncidentEvidenceBottomBar(
    activeDossier: IncidentEvidenceDossier,
    draftSummary: String,
    isSubmitting: Boolean,
    onDeleteDossier: (String) -> Unit,
    onSubmitDossier: (String) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val density = LocalLinkpointDensity.current
    ThemedSurface(
        role = ThemedSurfaceRole.PANEL,
        containerColor = cs.surface,
        contentColor = cs.onSurface,
        useDefaultBorder = false,
        allowBorderlessInBrutalist = true,
        modifier = Modifier.fillMaxWidth(),
    ) {
        val surfaceCs = MaterialTheme.colorScheme
        Column(modifier = Modifier.fillMaxWidth()) {
            ThemedHorizontalDivider()
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(
                        horizontal = density.screenPadding,
                        vertical = density.listSpacing,
                    ),
                verticalArrangement = Arrangement.spacedBy(density.compactSpacing),
            ) {
                Text(
                    text = stringResource(R.string.report_abuse_confirmation_note),
                    style = MaterialTheme.typography.bodySmall,
                    color = surfaceCs.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (activeDossier.isSubmitted) {
                    ThemedButton(
                        onClick = { onDeleteDossier(activeDossier.id) },
                        variant = ThemedButtonVariant.OUTLINED,
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("evidence_locker_delete_submitted_btn"),
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.Action.DeleteOutline,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(density.compactSpacing))
                        Text(stringResource(R.string.evidence_locker_delete_dossier))
                    }
                } else {
                    val canSubmit = ReportAbuseValidation.canSubmit(
                        category = activeDossier.selectedCategory,
                        summary = draftSummary,
                        isSubmitting = isSubmitting,
                        submitted = activeDossier.isSubmitted,
                    )
                    ThemedButton(
                        onClick = { onSubmitDossier(activeDossier.id) },
                        enabled = canSubmit,
                        variant = ThemedButtonVariant.PRIMARY,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = cs.errorContainer,
                            contentColor = cs.onErrorContainer,
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("evidence_locker_submit_btn"),
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.Status.ReportAbuse,
                            contentDescription = null,
                            modifier = Modifier.size(20.dp),
                        )
                        Spacer(Modifier.width(density.compactSpacing))
                        Text(
                            text = stringResource(
                                if (isSubmitting) R.string.report_abuse_submitting else R.string.report_abuse_submit,
                            ),
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun evidenceSourceLabel(source: IncidentEvidenceSource): String = when (source) {
    IncidentEvidenceSource.PANIC_SHIELD -> stringResource(R.string.evidence_locker_source_panic_shield)
    IncidentEvidenceSource.CHAT_CLIP -> stringResource(R.string.evidence_locker_source_chat)
    IncidentEvidenceSource.RADAR_CLIP -> stringResource(R.string.evidence_locker_source_radar)
    IncidentEvidenceSource.GRIEF_GUARD_CLIP -> stringResource(R.string.evidence_locker_source_grief_guard)
    IncidentEvidenceSource.MANUAL -> stringResource(R.string.evidence_locker_source_manual)
}
