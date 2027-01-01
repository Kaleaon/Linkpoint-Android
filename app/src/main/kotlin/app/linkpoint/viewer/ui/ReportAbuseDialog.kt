package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.core.model.AbuseReportCategory
import app.linkpoint.core.model.AbuseReportRequest
import app.linkpoint.core.model.AbuseReportResult
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.util.runCatchingCancellable
import app.linkpoint.viewer.BuildConfig
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.activeEvidenceAccountScope
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.ConfirmDiscardChangesDialog
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedAdaptiveKeyValueRow
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedDropdownMenu
import app.linkpoint.viewer.ui.components.ThemedDropdownMenuItem
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.compactChromeAdaptiveVerticalScroll
import app.linkpoint.viewer.ui.components.linkpointExpandableSemantics
import app.linkpoint.viewer.ui.components.themedEnabledState
import app.linkpoint.viewer.ui.components.worldTextInputFocus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

private const val REPORT_ABUSE_DRAFT_DEBOUNCE_MS = 400L

/** Pure validation and formatting helpers for [ReportAbuseDialog]. */
object ReportAbuseValidation {
    fun canSubmit(
        category: AbuseReportCategory?,
        summary: String,
        isSubmitting: Boolean,
        submitted: Boolean = false,
    ): Boolean = category != null && summary.trim().isNotEmpty() && !isSubmitting && !submitted

    fun formatLocation(regionName: String?, position: Vec3?): String {
        val region = regionName?.takeIf { it.isNotBlank() } ?: "—"
        val coords = position?.let {
            LocaleFormatters.format(
                "(%d, %d, %d)",
                it.x.roundToInt(),
                it.y.roundToInt(),
                it.z.roundToInt(),
            )
        } ?: "—"
        return "$region $coords"
    }
}

/**
 * Guided Report Abuse dialog matching Official Second Life Viewer (`llfloaterreporter.cpp`):
 * - Displays pre-populated offender, object, and region coordinate metadata (rendering unknown
 *   values as `—`).
 * - Requires an explicit category selection and non-empty summary before enabling submission.
 * - Optionally attaches a JPEG2000 viewport screenshot via `SnapshotCapture` + `J2kEncoder` when
 *   `SendUserReportWithScreenshot` is available, falling back cleanly to UDP `UserReport` (Low 133).
 * - Never submits automatically; always requires explicit user confirmation.
 */
@Composable
fun ReportAbuseDialog(
    host: ViewerHost,
    target: ViewerHost.AbuseReportTarget,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val cs = MaterialTheme.colorScheme
    val hasScreenshotCap = remember(host.session) { host.session.hasAbuseReportScreenshotCapability() }
    val targetKey = remember(target) {
        "${target.dossierId}|${target.abuserId}|${target.objectId}|${target.regionId}|${target.abuserName}|${target.objectName}"
    }
    val isDossierBacked = !target.dossierId.isNullOrBlank()
    val hasFrozenScreenshot = target.preCapturedScreenshotJ2kBytes?.isNotEmpty() == true
    val accountScope = host.activeEvidenceAccountScope()

    var selectedCategory by rememberSaveable(targetKey) { mutableStateOf<AbuseReportCategory?>(target.initialCategory) }
    var categoryMenuOpen by remember(targetKey) { mutableStateOf(false) }
    var summary by rememberSaveable(targetKey) { mutableStateOf(target.initialSummary) }
    var details by rememberSaveable(targetKey) { mutableStateOf(target.initialDetails) }
    var attachScreenshot by rememberSaveable(targetKey, hasScreenshotCap) { mutableStateOf(hasScreenshotCap) }
    var draftDirty by rememberSaveable(targetKey) { mutableStateOf(false) }
    var draftEditVersion by remember(targetKey) { mutableLongStateOf(0L) }
    var isSubmitting by remember(targetKey) { mutableStateOf(false) }
    var submittedResult by remember(targetKey) { mutableStateOf<AbuseReportResult?>(null) }
    var errorMessage by remember(targetKey) { mutableStateOf<String?>(null) }
    val submitFailedMsg = stringResource(R.string.report_abuse_error_submit_failed)
    var showDiscardConfirm by remember(targetKey) { mutableStateOf(false) }

    LaunchedEffect(target.dossierId, accountScope, draftEditVersion) {
        val dId = target.dossierId?.takeIf { it.isNotBlank() } ?: return@LaunchedEffect
        if (!draftDirty) return@LaunchedEffect
        val capturedCategory = selectedCategory
        val capturedSummary = summary
        val capturedDetails = details
        val capturedAttach = attachScreenshot
        val capturedVersion = draftEditVersion
        delay(REPORT_ABUSE_DRAFT_DEBOUNCE_MS)
        val _ = withContext(Dispatchers.IO) {
            host.incidentEvidenceLockerStore.updateDraft(accountScope, dId) { existing ->
                existing.copy(
                    categoryId = capturedCategory?.id,
                    summary = capturedSummary,
                    details = capturedDetails,
                    attachScreenshot = capturedAttach,
                )
            }
        }
        if (draftEditVersion == capturedVersion) {
            draftDirty = false
        }
    }

    val persistDossierDraftAsync: (AbuseReportCategory?, String, String, Boolean) -> Unit = { cat, sum, det, attach ->
        val dId = target.dossierId?.takeIf { it.isNotBlank() }
        if (dId != null) {
            val capturedVersion = draftEditVersion
            val _ = scope.launch {
                val _ = withContext(Dispatchers.IO) {
                    host.incidentEvidenceLockerStore.updateDraft(accountScope, dId) { existing ->
                        existing.copy(
                            categoryId = cat?.id,
                            summary = sum,
                            details = det,
                            attachScreenshot = attach,
                        )
                    }
                }
                if (draftEditVersion == capturedVersion) {
                    draftDirty = false
                }
            }
        }
    }

    val flushDossierDraftOnHostScope: () -> Unit = {
        val dId = target.dossierId?.takeIf { it.isNotBlank() }
        if (dId != null && draftDirty) {
            val cat = selectedCategory
            val sum = summary
            val det = details
            val attach = attachScreenshot
            draftDirty = false
            val _ = host.scope.launch(Dispatchers.IO) {
                val _ = host.incidentEvidenceLockerStore.updateDraft(accountScope, dId) { existing ->
                    existing.copy(
                        categoryId = cat?.id,
                        summary = sum,
                        details = det,
                        attachScreenshot = attach,
                    )
                }
            }
        }
    }

    val latestCategory by rememberUpdatedState(selectedCategory)
    val latestSummary by rememberUpdatedState(summary)
    val latestDetails by rememberUpdatedState(details)
    val latestAttachScreenshot by rememberUpdatedState(attachScreenshot)
    val latestDraftDirty by rememberUpdatedState(draftDirty)

    DisposableEffect(target.dossierId, accountScope) {
        onDispose {
            val dId = target.dossierId?.takeIf { it.isNotBlank() } ?: return@onDispose
            if (!latestDraftDirty) return@onDispose
            val cat = latestCategory
            val sum = latestSummary
            val det = latestDetails
            val attach = latestAttachScreenshot
            val _ = host.scope.launch(Dispatchers.IO) {
                val _ = host.incidentEvidenceLockerStore.updateDraft(accountScope, dId) { existing ->
                    existing.copy(
                        categoryId = cat?.id,
                        summary = sum,
                        details = det,
                        attachScreenshot = attach,
                    )
                }
            }
        }
    }

    val hasUnsavedDraft = !isDossierBacked && submittedResult == null && (
        selectedCategory != null ||
            summary.isNotEmpty() ||
            details.isNotEmpty() ||
            attachScreenshot != hasScreenshotCap
        )
    val requestDismiss: () -> Unit = {
        if (!isSubmitting) {
            if (hasUnsavedDraft) {
                showDiscardConfirm = true
            } else {
                flushDossierDraftOnHostScope()
                onDismiss()
            }
        }
    }

    val offenderDisplay = remember(target) {
        when {
            !target.abuserName.isNullOrBlank() && target.abuserId != null ->
                "${target.abuserName} (${target.abuserId})"

            !target.abuserName.isNullOrBlank() -> target.abuserName

            target.abuserId != null -> target.abuserId.toString()

            else -> "—"
        }
    }
    val objectDisplay = remember(target) {
        when {
            !target.objectName.isNullOrBlank() && target.objectId != null ->
                "${target.objectName} (${target.objectId})"

            !target.objectName.isNullOrBlank() -> target.objectName

            target.objectId != null -> target.objectId.toString()

            else -> null
        }
    }
    val locationDisplay = remember(target) {
        ReportAbuseValidation.formatLocation(target.regionName, target.position)
    }

    ThemedDialog(
        title = stringResource(R.string.report_abuse_title),
        subtitle = stringResource(R.string.report_abuse_subtitle),
        onDismissRequest = {
            flushDossierDraftOnHostScope()
            onDismiss()
        },
        canDismiss = !isSubmitting && !hasUnsavedDraft,
        onDismissBlocked = {
            if (!isSubmitting && hasUnsavedDraft) {
                showDiscardConfirm = true
            }
        },
        accentColor = cs.error,
        maxWidth = 540.dp,
        maxHeight = 680.dp,
        scrollableBody = false,
        modifier = Modifier.testTag("report_abuse_dialog"),
        dismissButton = if (submittedResult == null) {
            {
                ThemedButton(
                    onClick = requestDismiss,
                    enabled = !isSubmitting,
                    variant = ThemedButtonVariant.TEXT,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("report_abuse_cancel_btn"),
                ) {
                    Text(stringResource(R.string.report_abuse_cancel))
                }
            }
        } else {
            null
        },
        confirmButton = {
            if (submittedResult != null) {
                ThemedButton(
                    onClick = onDismiss,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("report_abuse_done_btn"),
                ) {
                    Text(stringResource(R.string.report_abuse_close))
                }
            } else {
                val canSubmit = ReportAbuseValidation.canSubmit(
                    category = selectedCategory,
                    summary = summary,
                    isSubmitting = isSubmitting,
                    submitted = submittedResult != null,
                )
                ThemedButton(
                    onClick = {
                        val cat = selectedCategory ?: return@ThemedButton
                        isSubmitting = true
                        errorMessage = null
                        val capturedSummary = summary
                        val capturedDetails = details
                        val capturedAttach = attachScreenshot
                        val capturedDirty = draftDirty
                        val capturedVersion = draftEditVersion
                        val _ = scope.launch {
                            val result = try {
                                runCatchingCancellable {
                                    val dId = target.dossierId?.takeIf { it.isNotBlank() }
                                    if (dId != null && capturedDirty) {
                                        val _ = withContext(Dispatchers.IO) {
                                            host.incidentEvidenceLockerStore.updateDraft(accountScope, dId) { existing ->
                                                existing.copy(
                                                    categoryId = cat.id,
                                                    summary = capturedSummary,
                                                    details = capturedDetails,
                                                    attachScreenshot = capturedAttach,
                                                )
                                            }
                                        }
                                        if (draftEditVersion == capturedVersion) {
                                            draftDirty = false
                                        }
                                    }
                                    val j2kBytes = if (capturedAttach && hasScreenshotCap) {
                                        target.preCapturedScreenshotJ2kBytes?.takeIf { it.isNotEmpty() }
                                            ?: host.captureAbuseReportScreenshotJ2k()
                                    } else {
                                        null
                                    }
                                    host.session.submitAbuseReport(
                                        AbuseReportRequest(
                                            category = cat,
                                            summary = capturedSummary.trim(),
                                            details = capturedDetails.trim(),
                                            abuserId = target.abuserId,
                                            abuserName = target.abuserName,
                                            objectId = target.objectId,
                                            objectName = target.objectName,
                                            position = target.position,
                                            regionName = target.regionName,
                                            regionId = target.regionId,
                                            screenshotJ2kBytes = j2kBytes,
                                            versionString = "Linkpoint Viewer ${BuildConfig.VERSION_NAME}",
                                        ),
                                    )
                                }
                            } finally {
                                isSubmitting = false
                            }
                            result.onSuccess { res ->
                                submittedResult = res
                                target.dossierId?.takeIf { it.isNotBlank() }?.let { dId ->
                                    val _ = withContext(Dispatchers.IO) {
                                        host.incidentEvidenceLockerStore.markSubmitted(
                                            accountScope = accountScope,
                                            dossierId = dId,
                                            result = res,
                                        )
                                    }
                                }
                            }.onFailure { err ->
                                if (err is CancellationException) throw err
                                errorMessage = err.toUserFacingError(
                                    context = context,
                                    fallbackMessage = submitFailedMsg,
                                    logTag = "ReportAbuseDialog",
                                )
                            }
                        }
                    },
                    enabled = canSubmit,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("report_abuse_submit_btn"),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Status.ReportAbuse,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(Modifier.width(LocalLinkpointDensity.current.compactSpacing))
                    Text(
                        text = stringResource(
                            if (isSubmitting) R.string.report_abuse_submitting else R.string.report_abuse_submit,
                        ),
                    )
                }
            }
        },
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .compactChromeAdaptiveVerticalScroll(columnScope = this),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            ThemedSectionTitle(stringResource(R.string.report_abuse_target_section))
            ThemedSurface(
                containerColor = contentCs.surfaceContainerLow,
                shape = LocalLinkpointLook.current.tileShape,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("report_abuse_metadata_card"),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(LocalLinkpointDensity.current.listSpacing),
                    verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                ) {
                    MetadataRow(
                        label = stringResource(R.string.report_abuse_offender_label),
                        value = offenderDisplay.orEmpty(),
                    )
                    if (objectDisplay != null) {
                        MetadataRow(
                            label = stringResource(R.string.report_abuse_object_label),
                            value = objectDisplay,
                        )
                    }
                    MetadataRow(
                        label = stringResource(R.string.report_abuse_location_label),
                        value = locationDisplay,
                    )
                }
            }

            // Category selector
            ThemedSectionTitle(stringResource(R.string.report_abuse_category_label))
            Box(modifier = Modifier.fillMaxWidth()) {
                val canSelectCategory = !isSubmitting && submittedResult == null
                ThemedSurface(
                    onClick = { categoryMenuOpen = true },
                    enabled = canSelectCategory,
                    containerColor = contentCs.surfaceContainerHigh,
                    shape = LocalLinkpointLook.current.tileShape,
                    borderColor = if (selectedCategory != null) contentCs.primary else null,
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .themedEnabledState(canSelectCategory)
                        .linkpointExpandableSemantics(
                            expanded = categoryMenuOpen,
                            role = Role.DropdownList,
                        )
                        .testTag("report_abuse_category_selector"),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = LocalLinkpointDensity.current.screenPadding, vertical = LocalLinkpointDensity.current.cardPadding),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = selectedCategory?.let { stringResource(it.labelRes()) }
                                ?: stringResource(R.string.report_abuse_category_placeholder),
                            style = MaterialTheme.typography.bodyMedium,
                            color = if (selectedCategory != null) contentCs.onSurface else contentCs.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        Icon(
                            imageVector = LinkpointIcons.Nav.ArrowDropDown,
                            contentDescription = null,
                            tint = contentCs.onSurfaceVariant,
                        )
                    }
                }
                ThemedDropdownMenu(
                    expanded = categoryMenuOpen,
                    onDismissRequest = { categoryMenuOpen = false },
                    modifier = Modifier
                        .adaptiveViewportMaxHeight(
                            viewportFraction = 0.45f,
                            fallbackMaxHeight = 320.dp,
                        )
                        .testTag("report_abuse_category_menu"),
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
                                selectedCategory = cat
                                categoryMenuOpen = false
                                errorMessage = null
                                persistDossierDraftAsync(cat, summary, details, attachScreenshot)
                            },
                            modifier = Modifier.testTag("report_abuse_category_${cat.id}"),
                        )
                    }
                }
            }

            ThemedTextField(
                value = summary,
                onValueChange = {
                    val bounded = it.take(254)
                    if (bounded != summary) {
                        summary = bounded
                        if (isDossierBacked) {
                            draftDirty = true
                            draftEditVersion += 1L
                        }
                    }
                    errorMessage = null
                },
                label = { Text(stringResource(R.string.report_abuse_summary_label)) },
                placeholder = { Text(stringResource(R.string.report_abuse_summary_placeholder)) },
                singleLine = true,
                enabled = !isSubmitting && submittedResult == null,
                modifier = Modifier
                    .fillMaxWidth()
                    .worldTextInputFocus(host.worldInput)
                    .testTag("report_abuse_summary_field"),
            )

            ThemedTextField(
                value = details,
                onValueChange = {
                    val bounded = it.take(4096)
                    if (bounded != details) {
                        details = bounded
                        if (isDossierBacked) {
                            draftDirty = true
                            draftEditVersion += 1L
                        }
                    }
                    errorMessage = null
                },
                label = { Text(stringResource(R.string.report_abuse_details_label)) },
                placeholder = { Text(stringResource(R.string.report_abuse_details_placeholder)) },
                minLines = 3,
                maxLines = 6,
                enabled = !isSubmitting && submittedResult == null,
                modifier = Modifier
                    .fillMaxWidth()
                    .worldTextInputFocus(host.worldInput)
                    .testTag("report_abuse_details_field"),
            )

            ThemedSwitchRow(
                title = stringResource(R.string.report_abuse_screenshot_label),
                summary = stringResource(
                    when {
                        !hasScreenshotCap -> R.string.report_abuse_screenshot_fallback_hint
                        hasFrozenScreenshot -> R.string.evidence_locker_frozen_screenshot_hint
                        else -> R.string.report_abuse_screenshot_hint
                    },
                ),
                checked = attachScreenshot && hasScreenshotCap,
                enabled = hasScreenshotCap && !isSubmitting && submittedResult == null,
                onCheckedChange = { checked ->
                    attachScreenshot = checked
                    persistDossierDraftAsync(selectedCategory, summary, details, checked)
                },
                modifier = Modifier.testTag("report_abuse_screenshot_toggle"),
            )

            errorMessage?.let { err ->
                ThemedInlineStatusBanner(
                    message = err,
                    tone = StatusBadgeTone.ERROR,
                    textStyle = MaterialTheme.typography.labelMedium,
                    liveRegionMode = LiveRegionMode.Polite,
                    modifier = Modifier.testTag("report_abuse_error_text"),
                )
            }

            submittedResult?.let { res ->
                ThemedInlineStatusBanner(
                    message = res.message,
                    tone = StatusBadgeTone.PRIMARY,
                    icon = LinkpointIcons.Status.CheckCircle,
                    modifier = Modifier.testTag("report_abuse_success_banner"),
                )
            } ?: Text(
                text = stringResource(R.string.report_abuse_confirmation_note),
                style = MaterialTheme.typography.labelSmall,
                color = contentCs.onSurfaceVariant,
            )
        }
    }

    if (showDiscardConfirm && !isSubmitting) {
        ConfirmDiscardChangesDialog(
            onDiscard = {
                showDiscardConfirm = false
                onDismiss()
            },
            onKeepEditing = { showDiscardConfirm = false },
            discardTestTag = "report_abuse_discard_confirm",
            keepEditingTestTag = "report_abuse_discard_keep_editing",
        )
    }
}

@Composable
private fun MetadataRow(label: String, value: String) {
    ThemedAdaptiveKeyValueRow(
        labelWeight = null,
        valueWeight = 1f,
        label = { labelModifier ->
            Text(
                text = "$label:",
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = labelModifier,
            )
        },
        value = { valueModifier ->
            Text(
                text = value,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = valueModifier,
            )
        },
    )
}
