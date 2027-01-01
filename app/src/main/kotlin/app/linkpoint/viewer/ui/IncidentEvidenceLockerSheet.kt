package app.linkpoint.viewer.ui

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.model.AbuseReportCategory
import app.linkpoint.core.model.AbuseReportResult
import app.linkpoint.core.model.AbuseReportTransport
import app.linkpoint.core.util.runCatchingCancellable
import app.linkpoint.viewer.BuildConfig
import app.linkpoint.viewer.IncidentEvidenceDossier
import app.linkpoint.viewer.IncidentEvidenceFormatting
import app.linkpoint.viewer.IncidentEvidenceSource
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.activeEvidenceAccountScope
import app.linkpoint.viewer.submitEvidenceDossier
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.themedSurfaceTint
import app.linkpoint.viewer.ui.components.AccessibleControlsDefaults
import app.linkpoint.viewer.ui.components.LinkpointHorizontalScrollStrip
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedAdaptiveKeyValueRow
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedCheckbox
import app.linkpoint.viewer.ui.components.ThemedDropdownMenu
import app.linkpoint.viewer.ui.components.ThemedDropdownMenuItem
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.ThemedModalDialog
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.linkpointBringIntoViewOnFocus
import app.linkpoint.viewer.ui.components.linkpointExpandableSemantics
import app.linkpoint.viewer.ui.components.themedEnabledState
import app.linkpoint.viewer.ui.components.worldTextInputFocus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val DRAFT_PERSIST_DEBOUNCE_MS = 400L
private const val MAX_SUMMARY_CHARS = 254
private const val MAX_DETAILS_CHARS = 4096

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
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val revision by host.incidentEvidenceLockerStore.revision.collectAsStateWithLifecycle()
    val initialSelectedId by host.evidenceLockerSelectedDossierId.collectAsStateWithLifecycle()
    val accountScope = host.activeEvidenceAccountScope()
    val dossiers by produceState(
        initialValue = emptyList<IncidentEvidenceDossier>(),
        key1 = revision,
        key2 = accountScope,
    ) {
        value = withContext(Dispatchers.IO) {
            host.incidentEvidenceLockerStore.loadDossiers(accountScope)
        }
    }
    var selectedDossierId by remember(initialSelectedId, accountScope) {
        mutableStateOf(initialSelectedId)
    }
    val activeDossier = remember(dossiers, selectedDossierId) {
        dossiers.firstOrNull { it.id == selectedDossierId } ?: dossiers.firstOrNull()
    }
    val activeDossierId = activeDossier?.id
    val decodedThumbnail by produceState<ImageBitmap?>(
        initialValue = null,
        key1 = accountScope,
        key2 = activeDossierId,
        key3 = activeDossier?.screenshotThumbFileName,
    ) {
        value = if (activeDossierId != null && !activeDossier.screenshotThumbFileName.isNullOrBlank()) {
            withContext(Dispatchers.IO) {
                host.incidentEvidenceLockerStore.readScreenshotThumbBytes(accountScope, activeDossierId)
                    ?.takeIf { it.isNotEmpty() }
                    ?.let { bytes ->
                        runCatching { BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap() }.getOrNull()
                    }
            }
        } else {
            null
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
    var summaryEditVersion by remember(activeDossierId, accountScope) {
        mutableLongStateOf(0L)
    }
    var detailsEditVersion by remember(activeDossierId, accountScope) {
        mutableLongStateOf(0L)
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

    LaunchedEffect(activeDossierId, accountScope, summaryEditVersion, detailsEditVersion) {
        val dId = activeDossierId ?: return@LaunchedEffect
        if (!summaryDirty && !detailsDirty) return@LaunchedEffect
        val capturedSummary = draftSummary
        val capturedDetails = draftDetails
        val capturedSummaryDirty = summaryDirty
        val capturedDetailsDirty = detailsDirty
        val capturedSummaryVersion = summaryEditVersion
        val capturedDetailsVersion = detailsEditVersion
        delay(DRAFT_PERSIST_DEBOUNCE_MS)
        val updated = withContext(Dispatchers.IO) {
            host.incidentEvidenceLockerStore.updateDraft(accountScope, dId) { d ->
                d.copy(
                    summary = if (capturedSummaryDirty) capturedSummary else d.summary,
                    details = if (capturedDetailsDirty) capturedDetails else d.details,
                )
            }
        }
        if (updated != null) {
            if (capturedSummaryDirty && summaryEditVersion == capturedSummaryVersion) {
                lastObservedStoreSummary = updated.summary
                summaryDirty = false
            }
            if (capturedDetailsDirty && detailsEditVersion == capturedDetailsVersion) {
                lastObservedStoreDetails = updated.details
                detailsDirty = false
            }
        }
    }

    val flushActiveDraftOnHostScope: () -> Unit = {
        val dId = activeDossierId
        if (dId != null && (summaryDirty || detailsDirty)) {
            val capturedSummary = draftSummary
            val capturedDetails = draftDetails
            val capturedSummaryDirty = summaryDirty
            val capturedDetailsDirty = detailsDirty
            summaryDirty = false
            detailsDirty = false
            val _ = host.scope.launch(Dispatchers.IO) {
                val _ = host.incidentEvidenceLockerStore.updateDraft(accountScope, dId) { d ->
                    d.copy(
                        summary = if (capturedSummaryDirty) capturedSummary else d.summary,
                        details = if (capturedDetailsDirty) capturedDetails else d.details,
                    )
                }
            }
        }
    }

    val latestSummary by rememberUpdatedState(draftSummary)
    val latestDetails by rememberUpdatedState(draftDetails)
    val latestSummaryDirty by rememberUpdatedState(summaryDirty)
    val latestDetailsDirty by rememberUpdatedState(detailsDirty)

    DisposableEffect(activeDossierId, accountScope) {
        onDispose {
            val dId = activeDossierId ?: return@onDispose
            if (!latestSummaryDirty && !latestDetailsDirty) return@onDispose
            val sum = latestSummary
            val det = latestDetails
            val sumDirty = latestSummaryDirty
            val detDirty = latestDetailsDirty
            val _ = host.scope.launch(Dispatchers.IO) {
                val _ = host.incidentEvidenceLockerStore.updateDraft(accountScope, dId) { d ->
                    d.copy(
                        summary = if (sumDirty) sum else d.summary,
                        details = if (detDirty) det else d.details,
                    )
                }
            }
        }
    }

    var isSubmitting by remember(activeDossierId) { mutableStateOf(false) }
    var errorMessage by remember(activeDossierId) { mutableStateOf<String?>(null) }
    val submitFailedMsg = stringResource(R.string.report_abuse_error_submit_failed)
    val paneTitle = stringResource(R.string.evidence_locker_title)

    ThemedModalDialog(
        onDismissRequest = {
            if (!isSubmitting) {
                flushActiveDraftOnHostScope()
                onDismiss()
            }
        },
        paneTitle = paneTitle,
        canDismiss = !isSubmitting,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
            dismissOnBackPress = !isSubmitting,
            dismissOnClickOutside = false,
        ),
        applySafeAreaInsets = true,
        applyImePadding = true,
    ) { dismiss ->
        IncidentEvidenceLockerContent(
            dossiers = dossiers,
            activeDossier = activeDossier,
            thumbnailBytes = null,
            decodedThumbnail = decodedThumbnail,
            draftSummary = draftSummary,
            draftDetails = draftDetails,
            isSubmitting = isSubmitting,
            errorMessage = errorMessage,
            onSelectDossier = { id ->
                if (id != activeDossierId) {
                    flushActiveDraftOnHostScope()
                }
                selectedDossierId = id
                errorMessage = null
            },
            onCreateNewDraft = {
                flushActiveDraftOnHostScope()
                val region = host.session.region.value
                val position = host.session.agentPosition.value
                val _ = scope.launch {
                    val created = withContext(Dispatchers.IO) {
                        host.incidentEvidenceLockerStore.createDossier(
                            accountScope = accountScope,
                            source = IncidentEvidenceSource.MANUAL,
                            regionName = region?.name,
                            regionId = region?.regionId,
                            position = position,
                        )
                    }
                    if (created != null) {
                        selectedDossierId = created.id
                    }
                }
            },
            onDeleteDossier = { dossierId ->
                if (dossierId == activeDossierId) {
                    summaryDirty = false
                    detailsDirty = false
                }
                val _ = scope.launch {
                    val _ = withContext(Dispatchers.IO) {
                        host.incidentEvidenceLockerStore.deleteDossier(accountScope, dossierId)
                    }
                    if (selectedDossierId == dossierId) {
                        selectedDossierId = null
                    }
                    errorMessage = null
                }
            },
            onSelectTarget = { dossierId, targetId ->
                val isCurrent = dossierId == activeDossierId
                val capturedSummary = draftSummary
                val capturedDetails = draftDetails
                val capturedSummaryDirty = isCurrent && summaryDirty
                val capturedDetailsDirty = isCurrent && detailsDirty
                val capturedSummaryVersion = summaryEditVersion
                val capturedDetailsVersion = detailsEditVersion
                val _ = scope.launch {
                    val updated = withContext(Dispatchers.IO) {
                        host.incidentEvidenceLockerStore.updateDraft(accountScope, dossierId) { d ->
                            d.copy(
                                selectedTargetId = targetId,
                                summary = if (capturedSummaryDirty) capturedSummary else d.summary,
                                details = if (capturedDetailsDirty) capturedDetails else d.details,
                            )
                        }
                    }
                    if (updated != null && dossierId == activeDossierId) {
                        if (capturedSummaryDirty && summaryEditVersion == capturedSummaryVersion) {
                            lastObservedStoreSummary = updated.summary
                            summaryDirty = false
                        }
                        if (capturedDetailsDirty && detailsEditVersion == capturedDetailsVersion) {
                            lastObservedStoreDetails = updated.details
                            detailsDirty = false
                        }
                    }
                }
            },
            onToggleChatClip = { dossierId, clipId, included ->
                val isCurrent = dossierId == activeDossierId
                val capturedSummary = draftSummary
                val capturedDetails = draftDetails
                val capturedSummaryDirty = isCurrent && summaryDirty
                val capturedDetailsDirty = isCurrent && detailsDirty
                val capturedSummaryVersion = summaryEditVersion
                val capturedDetailsVersion = detailsEditVersion
                val _ = scope.launch {
                    val updated = withContext(Dispatchers.IO) {
                        host.incidentEvidenceLockerStore.updateDraft(accountScope, dossierId) { d ->
                            val baseSummary = if (capturedSummaryDirty) capturedSummary else d.summary
                            val baseDetails = if (capturedDetailsDirty) capturedDetails else d.details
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
                    }
                    if (updated != null && dossierId == activeDossierId) {
                        if (capturedSummaryDirty && summaryEditVersion == capturedSummaryVersion) {
                            lastObservedStoreSummary = updated.summary
                            summaryDirty = false
                        }
                        if (detailsEditVersion == capturedDetailsVersion) {
                            draftDetails = updated.details
                            lastObservedStoreDetails = updated.details
                            detailsDirty = false
                        }
                    }
                }
            },
            onSelectCategory = { dossierId, category ->
                errorMessage = null
                val isCurrent = dossierId == activeDossierId
                val capturedSummary = draftSummary
                val capturedDetails = draftDetails
                val capturedSummaryDirty = isCurrent && summaryDirty
                val capturedDetailsDirty = isCurrent && detailsDirty
                val capturedSummaryVersion = summaryEditVersion
                val capturedDetailsVersion = detailsEditVersion
                val _ = scope.launch {
                    val updated = withContext(Dispatchers.IO) {
                        host.incidentEvidenceLockerStore.updateDraft(accountScope, dossierId) { d ->
                            d.copy(
                                categoryId = category.id,
                                summary = if (capturedSummaryDirty) capturedSummary else d.summary,
                                details = if (capturedDetailsDirty) capturedDetails else d.details,
                            )
                        }
                    }
                    if (updated != null && dossierId == activeDossierId) {
                        if (capturedSummaryDirty && summaryEditVersion == capturedSummaryVersion) {
                            lastObservedStoreSummary = updated.summary
                            summaryDirty = false
                        }
                        if (capturedDetailsDirty && detailsEditVersion == capturedDetailsVersion) {
                            lastObservedStoreDetails = updated.details
                            detailsDirty = false
                        }
                    }
                }
            },
            onUpdateSummary = { _, value ->
                errorMessage = null
                val bounded = value.take(MAX_SUMMARY_CHARS)
                if (bounded != draftSummary) {
                    draftSummary = bounded
                    summaryDirty = true
                    summaryEditVersion += 1L
                }
            },
            onUpdateDetails = { _, value ->
                errorMessage = null
                val bounded = value.take(MAX_DETAILS_CHARS)
                if (bounded != draftDetails) {
                    draftDetails = bounded
                    detailsDirty = true
                    detailsEditVersion += 1L
                }
            },
            onSubmitDossier = { dossierId ->
                if (!isSubmitting) {
                    isSubmitting = true
                    errorMessage = null
                    val isCurrent = dossierId == activeDossierId
                    val capturedSummary = draftSummary
                    val capturedDetails = draftDetails
                    val capturedSummaryDirty = isCurrent && summaryDirty
                    val capturedDetailsDirty = isCurrent && detailsDirty
                    val capturedSummaryVersion = summaryEditVersion
                    val capturedDetailsVersion = detailsEditVersion
                    val _ = scope.launch {
                        val result: Result<AbuseReportResult> = try {
                            runCatchingCancellable {
                                if (capturedSummaryDirty || capturedDetailsDirty) {
                                    val flushed = withContext(Dispatchers.IO) {
                                        host.incidentEvidenceLockerStore.updateDraft(accountScope, dossierId) { d ->
                                            d.copy(
                                                summary = if (capturedSummaryDirty) capturedSummary else d.summary,
                                                details = if (capturedDetailsDirty) capturedDetails else d.details,
                                            )
                                        }
                                    }
                                    if (flushed != null && dossierId == activeDossierId) {
                                        if (capturedSummaryDirty && summaryEditVersion == capturedSummaryVersion) {
                                            lastObservedStoreSummary = flushed.summary
                                            summaryDirty = false
                                        }
                                        if (capturedDetailsDirty && detailsEditVersion == capturedDetailsVersion) {
                                            lastObservedStoreDetails = flushed.details
                                            detailsDirty = false
                                        }
                                    }
                                }
                                host.submitEvidenceDossier(
                                    dossierId = dossierId,
                                    versionString = "Linkpoint Viewer ${BuildConfig.VERSION_NAME}",
                                )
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
            onClose = {
                if (!isSubmitting) {
                    flushActiveDraftOnHostScope()
                    dismiss()
                }
            },
            textInputModifier = Modifier.worldTextInputFocus(host.worldInput),
            modifier = Modifier
                .widthIn(max = 520.dp)
                .fillMaxSize(),
        )
    }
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
                runCatching { BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap() }.getOrNull()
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

    ThemedSurface(
        role = ThemedSurfaceRole.PANEL,
        containerColor = cs.surface,
        contentColor = cs.onSurface,
        useDefaultBorder = false,
        allowBorderlessInBrutalist = false,
        modifier = modifier.testTag("incident_evidence_locker_sheet"),
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            IncidentEvidenceLockerTopBar(
                activeDossier = activeDossier,
                isSubmitting = isSubmitting,
                onClose = onClose,
                onDeleteDossier = onDeleteDossier,
            )

            if (activeDossier == null) {
                IncidentEvidenceLockerEmptyState(
                    onCreateNewDraft = onCreateNewDraft,
                    modifier = Modifier.weight(1f),
                )
            } else {
                // Scrollable Body
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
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
                        textInputModifier = textInputModifier,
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
}

@Composable
private fun IncidentEvidenceLockerTopBar(
    activeDossier: IncidentEvidenceDossier?,
    isSubmitting: Boolean,
    onClose: () -> Unit,
    onDeleteDossier: (String) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val density = LocalLinkpointDensity.current
    ThemedSurface(
        role = ThemedSurfaceRole.PANEL,
        containerColor = cs.surfaceContainerLow,
        contentColor = cs.onSurface,
        useDefaultBorder = false,
        allowBorderlessInBrutalist = false,
        modifier = Modifier.fillMaxWidth(),
    ) {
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
                    text = stringResource(R.string.evidence_locker_title),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = cs.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (activeDossier != null) {
                    Text(
                        text = stringResource(
                            R.string.evidence_locker_subtitle_saved,
                            evidenceSourceLabel(activeDossier.source),
                            IncidentEvidenceFormatting.formatUtcHourMinute(activeDossier.createdAtMs),
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onSurfaceVariant,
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
                        tint = cs.error,
                    )
                }
            }
        }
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
            )
            Text(
                text = stringResource(R.string.evidence_locker_empty_body),
                style = MaterialTheme.typography.bodyMedium,
                color = cs.onSurfaceVariant,
                textAlign = TextAlign.Center,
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
                role = ThemedSurfaceRole.TILE,
                containerColor = if (selected) cs.primaryContainer else cs.surfaceContainerLow,
                borderColor = if (selected) cs.primary else null,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .linkpointBringIntoViewOnFocus()
                    .testTag("evidence_locker_dossier_tab_${dossier.id}"),
            ) {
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
                        color = if (selected) cs.onPrimaryContainer else cs.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (dossier.isSubmitted) {
                        Text(
                            text = stringResource(R.string.evidence_locker_submitted_badge),
                            style = MaterialTheme.typography.labelSmall,
                            color = cs.primary,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun IncidentEvidenceFrozenSceneCard(
    activeDossier: IncidentEvidenceDossier,
    decodedThumbnail: androidx.compose.ui.graphics.ImageBitmap?,
    badgeBackdrop: Color,
    scrimBottomColor: Color,
) {
    val cs = MaterialTheme.colorScheme
    val density = LocalLinkpointDensity.current
    ThemedSurface(
        role = ThemedSurfaceRole.CARD,
        containerColor = cs.surfaceContainerLow,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("evidence_locker_scene_card"),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(16f / 9f)
                    .background(cs.surfaceContainerLowest),
            ) {
                if (decodedThumbnail != null) {
                    Image(
                        bitmap = decodedThumbnail,
                        contentDescription = stringResource(R.string.evidence_locker_frozen_j2k_badge),
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.Media.CameraSnapshot,
                            contentDescription = null,
                            tint = cs.onSurfaceVariant,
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
                    Text(
                        text = stringResource(
                            if (activeDossier.hasFrozenScreenshot) {
                                R.string.evidence_locker_frozen_j2k_badge
                            } else {
                                R.string.evidence_locker_no_screenshot_badge
                            },
                        ),
                        style = MaterialTheme.typography.labelSmall,
                        color = cs.onSurface,
                        modifier = Modifier.padding(
                            horizontal = density.compactSpacing,
                            vertical = density.microSpacing,
                        ),
                    )
                }
                // Bottom Scrim with Region + Coords
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .fillMaxWidth()
                        .background(
                            Brush.verticalGradient(
                                colors = listOf(
                                    Color.Transparent,
                                    scrimBottomColor,
                                ),
                            ),
                        )
                        .padding(
                            horizontal = density.cardPadding,
                            vertical = density.compactSpacing,
                        ),
                ) {
                    Text(
                        text = ReportAbuseValidation.formatLocation(
                            activeDossier.regionName,
                            activeDossier.position,
                        ),
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = cs.onSurface,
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
                        color = cs.onSurfaceVariant,
                        modifier = labelModifier,
                    )
                },
                value = { valueModifier ->
                    Text(
                        text = "${IncidentEvidenceFormatting.formatUtcHourMinute(activeDossier.screenshotCapturedAtMs ?: activeDossier.createdAtMs)} UTC · ${evidenceSourceLabel(activeDossier.source)}",
                        style = MaterialTheme.typography.bodyMedium,
                        color = cs.onSurface,
                        textAlign = TextAlign.End,
                        modifier = valueModifier,
                    )
                },
                rowVerticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(
                        horizontal = density.screenPadding,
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
        Text(
            text = stringResource(
                R.string.evidence_locker_captured_targets_header,
                activeDossier.targets.size,
            ),
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            color = cs.onSurface,
        )
        LinkpointHorizontalScrollStrip(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(density.compactSpacing),
        ) {
            activeDossier.targets.forEach { target ->
                val isSelected = activeDossier.selectedTarget?.id == target.id
                ThemedSurface(
                    onClick = {
                        if (!activeDossier.isSubmitted && !isSubmitting) {
                            onSelectTarget(activeDossier.id, target.id)
                        }
                    },
                    role = ThemedSurfaceRole.TILE,
                    containerColor = if (isSelected) selectedTargetFill else cs.surfaceContainerLow,
                    borderColor = if (isSelected) cs.error else null,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .linkpointBringIntoViewOnFocus()
                        .testTag("evidence_locker_target_chip_${target.id}"),
                ) {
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
                            color = if (isSelected) cs.onSurface else cs.onSurfaceVariant,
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
    val chatClipLabel = stringResource(R.string.evidence_locker_source_chat)
    Column(verticalArrangement = Arrangement.spacedBy(density.compactSpacing)) {
        Text(
            text = stringResource(
                R.string.evidence_locker_clipped_chat_header,
                activeDossier.chatClips.size,
            ),
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            color = cs.onSurface,
        )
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
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(density.cardPadding),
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
                            color = cs.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = clip.bodyText,
                            style = MaterialTheme.typography.bodyMedium,
                            color = cs.onSurface,
                        )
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
    Column(verticalArrangement = Arrangement.spacedBy(density.compactSpacing)) {
        Text(
            text = stringResource(
                R.string.evidence_locker_grief_guard_header,
                incidents.size,
            ),
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            color = cs.onSurface,
        )
        incidents.forEach { guard ->
            ThemedSurface(
                role = ThemedSurfaceRole.CARD,
                containerColor = cs.surfaceContainerLow,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = IncidentEvidenceFormatting.formatGriefGuardLine(guard),
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.onSurface,
                    modifier = Modifier.padding(density.cardPadding),
                )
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
    textInputModifier: Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val density = LocalLinkpointDensity.current
    Column(verticalArrangement = Arrangement.spacedBy(density.listSpacing)) {
        val canEdit = !activeDossier.isSubmitted && !isSubmitting
        Box(modifier = Modifier.fillMaxWidth()) {
            ThemedSurface(
                onClick = { onCategoryMenuOpenChange(true) },
                enabled = canEdit,
                containerColor = cs.surfaceContainerLow,
                borderColor = if (activeDossier.selectedCategory != null) cs.primary else null,
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp)
                    .themedEnabledState(canEdit)
                    .linkpointExpandableSemantics(
                        expanded = categoryMenuOpen,
                        role = Role.DropdownList,
                    )
                    .testTag("evidence_locker_category_selector"),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(
                            horizontal = density.cardPadding,
                            vertical = density.compactSpacing,
                        ),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = activeDossier.selectedCategory?.let { stringResource(it.labelRes()) }
                            ?: stringResource(R.string.report_abuse_category_placeholder),
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (activeDossier.selectedCategory != null) cs.onSurface else cs.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Icon(
                        imageVector = LinkpointIcons.Nav.ArrowDropDown,
                        contentDescription = null,
                        tint = cs.onSurfaceVariant,
                    )
                }
            }
            ThemedDropdownMenu(
                expanded = categoryMenuOpen,
                onDismissRequest = { onCategoryMenuOpenChange(false) },
                modifier = Modifier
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
                .then(textInputModifier)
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
                .then(textInputModifier)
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
                    color = cs.onSurfaceVariant,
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
