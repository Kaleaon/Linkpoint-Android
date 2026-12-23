package app.linkpoint.viewer.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.scene.OxpArchive
import app.linkpoint.core.scene.OxpArchiveCodec
import app.linkpoint.core.scene.OxpCodecException
import app.linkpoint.core.scene.StudioPlan
import app.linkpoint.core.scene.StudioPlanCodec
import app.linkpoint.core.scene.StudioPlanParseException
import app.linkpoint.core.scene.StudioPlanPreflightBlocker
import app.linkpoint.core.scene.StudioPlanPreflightResult
import app.linkpoint.core.scene.StudioPlanRezCoordinator
import app.linkpoint.core.scene.StudioPlanRezOutcome
import app.linkpoint.core.scene.StudioPlanRezPhase
import app.linkpoint.core.scene.StudioPlanRezProgress
import app.linkpoint.core.scene.StudioPlanRezSession
import app.linkpoint.core.scene.StudioPlanTextureQuoteSummary
import app.linkpoint.core.scene.ViewerSessionStudioPlanAdapter
import app.linkpoint.core.scene.evaluateStudioPlanPreflight
import app.linkpoint.viewer.R
import app.linkpoint.viewer.data.SafDocumentReadResult
import app.linkpoint.viewer.data.SafDocumentReader
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import app.linkpoint.viewer.ui.crystal.CrystalLoader
import app.linkpoint.viewer.ui.crystal.CrystalLoaderVariant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Interactive foreground modal wizard that streams a local `.pfs` PrimForge Studio plan directly
 * to the currently connected parcel via [ViewerSession].
 */
@Composable
fun RezStudioPlanWizardDialog(
    session: ViewerSession,
    rlvaAllowsRez: Boolean,
    onDismiss: () -> Unit,
    onStatus: (String, Boolean) -> Unit = { _, _ -> },
    initialPlan: StudioPlan? = null,
    initialTargetParcelBudget: Int? = null,
) {
    val adapter = remember(session) { ViewerSessionStudioPlanAdapter(session) }
    var routedOxpArchive by remember { mutableStateOf<Pair<OxpArchive, String?>?>(null) }
    val activeOxp = routedOxpArchive
    if (activeOxp != null) {
        OxpImportWizardDialog(
            session = session,
            rlvaAllowsRez = rlvaAllowsRez,
            onDismiss = {
                routedOxpArchive = null
                onDismiss()
            },
            onStatus = onStatus,
            initialArchive = activeOxp.first,
            initialFileName = activeOxp.second,
        )
    } else {
        RezStudioPlanWizardDialog(
            rezSession = adapter,
            rlvaAllowsRez = rlvaAllowsRez,
            onDismiss = onDismiss,
            onStatus = onStatus,
            initialPlan = initialPlan,
            initialTargetParcelBudget = initialTargetParcelBudget,
            onOpenOxpArchive = { archive, fileName ->
                routedOxpArchive = archive to fileName
            },
        )
    }
}

@Composable
internal fun RezStudioPlanWizardDialog(
    rezSession: StudioPlanRezSession,
    rlvaAllowsRez: Boolean,
    onDismiss: () -> Unit,
    onStatus: (String, Boolean) -> Unit = { _, _ -> },
    initialPlan: StudioPlan? = null,
    initialTargetParcelBudget: Int? = null,
    rezObjectTimeoutMs: Long = StudioPlanRezCoordinator.DEFAULT_REZ_OBJECT_TIMEOUT_MS,
    onOpenOxpArchive: ((OxpArchive, String?) -> Unit)? = null,
) {
    val context = LocalContext.current
    val resources = context.resources
    val scope = rememberCoroutineScope()
    val density = LocalLinkpointLook.current.densityTokens
    val coordinator = remember(rezSession, rezObjectTimeoutMs) {
        StudioPlanRezCoordinator(rezSession, rezObjectTimeoutMs = rezObjectTimeoutMs)
    }

    val connectionState by rezSession.state.collectAsStateWithLifecycle()
    val parcel by rezSession.parcel.collectAsStateWithLifecycle()
    val activeGroupId by rezSession.activeGroupId.collectAsStateWithLifecycle()
    val groups by rezSession.groups.collectAsStateWithLifecycle()

    var selectedPlan by remember(initialPlan) { mutableStateOf(initialPlan) }
    val targetParcelBudget = remember(initialTargetParcelBudget) { initialTargetParcelBudget?.takeIf { it > 0 } }
    var loadError by remember { mutableStateOf<String?>(null) }
    var uploadLocalTextures by remember { mutableStateOf(true) }
    var isQuoting by remember { mutableStateOf(false) }
    var quoteSummary by remember { mutableStateOf<StudioPlanTextureQuoteSummary?>(null) }
    var quoteError by remember { mutableStateOf<String?>(null) }

    var activeJob by remember { mutableStateOf<Job?>(null) }
    var isRunning by remember { mutableStateOf(false) }
    var progress by remember { mutableStateOf<StudioPlanRezProgress?>(null) }
    var outcome by remember { mutableStateOf<StudioPlanRezOutcome?>(null) }

    val preflight = remember(
        selectedPlan,
        connectionState,
        parcel,
        activeGroupId,
        groups,
        rlvaAllowsRez,
        targetParcelBudget,
    ) {
        selectedPlan?.let { plan ->
            evaluateStudioPlanPreflight(
                connectionState = connectionState,
                parcel = parcel,
                selfId = rezSession.selfId,
                activeGroupId = activeGroupId,
                groups = groups,
                rlvaAllowsRez = rlvaAllowsRez && rezSession.rlvaAllowsRez,
                plan = plan,
                targetParcelBudget = targetParcelBudget,
            )
        }
    }

    LaunchedEffect(selectedPlan) {
        quoteSummary = null
        quoteError = null
    }

    val filePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        loadError = null
        outcome = null
        scope.launch {
            try {
                val maxReadBytes = if (onOpenOxpArchive != null) {
                    maxOf(StudioPlanCodec.MAX_PLAN_BYTES, OxpArchiveCodec.MAX_TOTAL_UNCOMPRESSED_BYTES)
                } else {
                    StudioPlanCodec.MAX_PLAN_BYTES
                }
                val readResult = withContext(Dispatchers.IO) {
                    SafDocumentReader.readDocument(
                        context = context,
                        uri = uri,
                        maxBytes = maxReadBytes,
                        fallbackDisplayName = "studio-plan.pfs",
                    )
                }
                when (readResult) {
                    is SafDocumentReadResult.Success -> {
                        if (OxpArchiveCodec.looksLikeZipArchive(readResult.bytes) && onOpenOxpArchive != null) {
                            val archive = withContext(Dispatchers.IO) {
                                OxpArchiveCodec.readBytes(readResult.bytes)
                            }
                            onOpenOxpArchive(
                                archive,
                                resolveOxpDisplayName(readResult.displayName, archive.name),
                            )
                        } else if (readResult.bytes.size.toLong() > StudioPlanCodec.MAX_PLAN_BYTES) {
                            selectedPlan = null
                            val maxMb = (StudioPlanCodec.MAX_PLAN_BYTES / (1024L * 1024L)).coerceAtLeast(1L)
                            loadError = resources.getString(
                                R.string.world_build_rez_studio_plan_load_error,
                                resources.getString(R.string.world_build_rez_studio_plan_error_too_large, maxMb),
                            )
                        } else {
                            val raw = readResult.bytes.toString(Charsets.UTF_8)
                            selectedPlan = StudioPlanCodec.parse(raw)
                        }
                    }

                    is SafDocumentReadResult.TooLarge -> {
                        selectedPlan = null
                        val maxMb = (readResult.maxBytes / (1024L * 1024L)).coerceAtLeast(1L)
                        loadError = resources.getString(
                            R.string.world_build_rez_studio_plan_load_error,
                            resources.getString(R.string.world_build_rez_studio_plan_error_too_large, maxMb),
                        )
                    }

                    is SafDocumentReadResult.Unreadable -> {
                        selectedPlan = null
                        val detail = readResult.message.ifBlank {
                            resources.getString(R.string.world_build_rez_studio_plan_error_open_file)
                        }
                        loadError = resources.getString(
                            R.string.world_build_rez_studio_plan_load_error,
                            detail,
                        )
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                selectedPlan = null
                val detail = when (e) {
                    is StudioPlanParseException -> e.formatLocalized(context)
                    is OxpCodecException -> e.formatLocalized(context)
                    else -> e.toUserFacingError(context = context, logTag = "RezStudioPlanWizard")
                }
                loadError = resources.getString(
                    R.string.world_build_rez_studio_plan_load_error,
                    detail,
                )
            }
        }
    }

    val cancelActiveRez: () -> Unit = {
        activeJob?.cancel()
    }

    val startRez: () -> Unit = {
        val plan = selectedPlan
        if (plan != null && !isRunning) {
            isRunning = true
            outcome = null
            progress = StudioPlanRezProgress(
                phase = StudioPlanRezPhase.PREFLIGHT,
                currentStep = 0,
                totalSteps = plan.prims.size.coerceAtLeast(1),
                rezzedPrimsCount = 0,
                totalPrimsCount = plan.prims.size,
                activeLabel = plan.name,
            )
            activeJob = scope.launch {
                try {
                    val result = coordinator.rezPlan(
                        plan = plan,
                        uploadLocalTextures = uploadLocalTextures,
                        prequotedUploads = quoteSummary?.quotesByLocalId.orEmpty(),
                        onProgress = { snapshot -> progress = snapshot },
                    )
                    outcome = result
                    if (result is StudioPlanRezOutcome.Completed) {
                        val summaryMsg = if (result.linked) {
                            resources.getQuantityString(
                                R.plurals.world_build_rez_studio_plan_completed_linked,
                                result.rezzedCount,
                                result.rezzedCount,
                            )
                        } else {
                            resources.getQuantityString(
                                R.plurals.world_build_rez_studio_plan_completed_unlinked,
                                result.rezzedCount,
                                result.rezzedCount,
                            )
                        }
                        onStatus(summaryMsg, false)
                    }
                } finally {
                    progress = null
                    activeJob = null
                    isRunning = false
                }
            }
        }
    }

    ThemedDialog(
        title = stringResource(R.string.world_build_rez_studio_plan_title),
        subtitle = stringResource(R.string.world_build_rez_studio_plan_subtitle),
        onDismissRequest = {
            if (!isRunning) {
                onDismiss()
            }
        },
        canDismiss = !isRunning,
        showCloseButton = !isRunning,
        closeTestTag = "rez_studio_plan_close_icon",
        modifier = Modifier.testTag("rez_studio_plan_wizard_dialog"),
        dismissButton = {
            if (isRunning) {
                ThemedButton(
                    onClick = cancelActiveRez,
                    variant = ThemedButtonVariant.OUTLINED,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("rez_studio_plan_cancel_button"),
                ) {
                    Text(stringResource(R.string.world_build_rez_studio_plan_cancel_button))
                }
            } else {
                ThemedButton(
                    onClick = onDismiss,
                    variant = ThemedButtonVariant.TEXT,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("rez_studio_plan_dismiss_button"),
                ) {
                    Text(stringResource(R.string.world_build_rez_studio_plan_close_button))
                }
            }
        },
        confirmButton = if (!isRunning && outcome == null) {
            {
                ThemedButton(
                    onClick = startRez,
                    variant = ThemedButtonVariant.PRIMARY,
                    enabled = selectedPlan != null && preflight?.canRez == true && !isQuoting,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("rez_studio_plan_rez_button"),
                ) {
                    Text(stringResource(R.string.world_build_rez_studio_plan_rez_button))
                }
            }
        } else {
            null
        },
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(density.listSpacing),
        ) {
            if (!isRunning) {
                RezStudioPlanPickerSection(
                    plan = selectedPlan,
                    loadError = loadError,
                    onPickPlan = {
                        val _ = filePicker.safeLaunch(arrayOf("*/*")) {
                            loadError = resources.getString(R.string.picker_file_unavailable)
                        }
                    },
                )
            }

            if (isRunning && progress != null) {
                RezStudioPlanProgressSection(progress = progress!!)
            } else if (outcome != null) {
                RezStudioPlanOutcomeSection(outcome = outcome!!)
            } else if (selectedPlan != null && preflight != null) {
                ThemedHorizontalDivider()
                RezStudioPlanPreflightSection(preflight = preflight)

                val referencedLocalIds = remember(selectedPlan) {
                    selectedPlan?.referencedLocalTextureIds().orEmpty()
                }
                if (referencedLocalIds.isNotEmpty()) {
                    ThemedHorizontalDivider()
                    RezStudioPlanTexturesSection(
                        referencedCount = referencedLocalIds.size,
                        uploadEnabled = uploadLocalTextures,
                        onUploadEnabledChange = { uploadLocalTextures = it },
                        isQuoting = isQuoting,
                        quoteSummary = quoteSummary,
                        quoteError = quoteError,
                        canQuote = connectionState == ConnectionState.CONNECTED && !isQuoting,
                        onRequestQuote = {
                            val plan = selectedPlan ?: return@RezStudioPlanTexturesSection
                            isQuoting = true
                            quoteError = null
                            scope.launch {
                                try {
                                    quoteSummary = coordinator.quoteLocalTextureUploads(plan)
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (e: Exception) {
                                    quoteError = resources.getString(
                                        R.string.world_build_rez_studio_plan_quote_error,
                                        e.toUserFacingError(context = context, logTag = "RezStudioPlanWizard"),
                                    )
                                } finally {
                                    isQuoting = false
                                }
                            }
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun RezStudioPlanPickerSection(
    plan: StudioPlan?,
    loadError: String?,
    onPickPlan: () -> Unit,
) {
    val density = LocalLinkpointLook.current.densityTokens
    val cs = MaterialTheme.colorScheme
    ThemedSectionTitle(stringResource(R.string.world_build_rez_studio_plan_section_plan))
    ThemedCard(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(density.listSpacing),
        ) {
            if (plan == null) {
                Text(
                    text = stringResource(R.string.world_build_rez_studio_plan_empty_hint),
                    style = MaterialTheme.typography.bodyMedium,
                    color = cs.onSurfaceVariant,
                )
            } else {
                Text(
                    text = plan.name,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = cs.onSurface,
                    modifier = Modifier.testTag("rez_studio_plan_name"),
                )
                Text(
                    text = pluralStringResource(
                        R.plurals.world_build_rez_studio_plan_prim_count,
                        plan.prims.size,
                        plan.prims.size,
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                    color = cs.onSurfaceVariant,
                    modifier = Modifier.testTag("rez_studio_plan_prim_count"),
                )
            }
            ThemedButton(
                onClick = onPickPlan,
                variant = ThemedButtonVariant.OUTLINED,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("rez_studio_plan_pick_file_button"),
            ) {
                Icon(
                    imageVector = LinkpointIcons.Inventory.FolderOpen,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Text(
                    text = stringResource(
                        if (plan == null) {
                            R.string.world_build_rez_studio_plan_pick_file
                        } else {
                            R.string.world_build_rez_studio_plan_change_file
                        },
                    ),
                    modifier = Modifier.padding(start = density.listSpacing),
                )
            }
        }
    }
    if (loadError != null) {
        ThemedInlineStatusBanner(
            message = loadError,
            tone = StatusBadgeTone.ERROR,
            modifier = Modifier.testTag("rez_studio_plan_load_error"),
        )
    }
}

@Composable
private fun RezStudioPlanPreflightSection(
    preflight: StudioPlanPreflightResult,
) {
    val density = LocalLinkpointLook.current.densityTokens
    val cs = MaterialTheme.colorScheme
    ThemedSectionTitle(stringResource(R.string.world_build_rez_studio_plan_section_preflight))
    ThemedCard(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(density.listSpacing),
        ) {
            val parcelDisplay = preflight.parcelName ?: stringResource(R.string.world_build_rez_studio_plan_unknown_value)
            Text(
                text = stringResource(R.string.world_build_rez_studio_plan_parcel_label, parcelDisplay),
                style = MaterialTheme.typography.bodyMedium,
                color = cs.onSurface,
                modifier = Modifier.testTag("rez_studio_plan_parcel_name"),
            )
            Text(
                text = stringResource(
                    if (preflight.canCreateObjects) {
                        R.string.world_build_rez_studio_plan_permission_allowed
                    } else {
                        R.string.world_build_rez_studio_plan_permission_denied
                    },
                ),
                style = MaterialTheme.typography.bodyMedium,
                color = if (preflight.canCreateObjects) cs.primary else cs.error,
                modifier = Modifier.testTag("rez_studio_plan_permission_status"),
            )
            Text(
                text = if (preflight.remainingPrims != null) {
                    stringResource(
                        R.string.world_build_rez_studio_plan_capacity_label,
                        preflight.requiredPrims,
                        preflight.remainingPrims!!,
                    )
                } else {
                    stringResource(
                        R.string.world_build_rez_studio_plan_capacity_unknown,
                        preflight.requiredPrims,
                    )
                },
                style = MaterialTheme.typography.bodyMedium,
                color = cs.onSurfaceVariant,
                modifier = Modifier.testTag("rez_studio_plan_capacity_status"),
            )
            Text(
                text = stringResource(
                    R.string.world_build_rez_studio_plan_advisory_li_label,
                    preflight.advisoryLandImpact.landImpact,
                ),
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                color = if (preflight.hasAdvisoryLandImpactWarning) cs.error else cs.onSurface,
                modifier = Modifier.testTag("rez_studio_plan_advisory_li"),
            )
            Text(
                text = stringResource(
                    R.string.world_build_rez_studio_plan_advisory_weights_label,
                    LocaleFormatters.formatDecimal(preflight.advisoryLandImpact.downloadWeight, decimals = 1),
                    LocaleFormatters.formatDecimal(preflight.advisoryLandImpact.physicsWeight, decimals = 1),
                    LocaleFormatters.formatDecimal(preflight.advisoryLandImpact.serverWeight, decimals = 1),
                ),
                style = MaterialTheme.typography.bodySmall,
                color = cs.onSurfaceVariant,
                modifier = Modifier.testTag("rez_studio_plan_advisory_weights"),
            )
            preflight.offlineBudgetEvaluation?.let { budget ->
                Text(
                    text = stringResource(
                        R.string.world_build_rez_studio_plan_budget_label,
                        budget.targetBudget,
                        budget.remainingBudget,
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = if (budget.isOverBudget) cs.error else cs.onSurfaceVariant,
                    modifier = Modifier.testTag("rez_studio_plan_budget_status"),
                )
            }
            Text(
                text = stringResource(R.string.world_build_rez_studio_plan_advisory_li_note),
                style = MaterialTheme.typography.bodySmall,
                color = cs.onSurfaceVariant,
                modifier = Modifier.testTag("rez_studio_plan_advisory_li_note"),
            )
        }
    }
    if (preflight.exceedsConnectedRemainingCapacity) {
        ThemedInlineStatusBanner(
            message = stringResource(
                R.string.world_build_rez_studio_plan_connected_li_warning,
                preflight.advisoryLandImpact.landImpact,
                preflight.remainingPrims!!,
            ),
            tone = StatusBadgeTone.WARNING,
            modifier = Modifier.testTag("rez_studio_plan_advisory_li_warning"),
        )
    } else if (preflight.offlineBudgetEvaluation?.isOverBudget == true) {
        val budget = preflight.offlineBudgetEvaluation!!
        ThemedInlineStatusBanner(
            message = stringResource(
                R.string.world_build_rez_studio_plan_budget_over_warning,
                budget.estimatedLandImpact,
                budget.targetBudget,
                budget.overBudgetBy,
            ),
            tone = StatusBadgeTone.WARNING,
            modifier = Modifier.testTag("rez_studio_plan_advisory_li_warning"),
        )
    }
    for ((idx, blocker) in preflight.blockers.withIndex()) {
        ThemedInlineStatusBanner(
            message = preflightBlockerMessage(blocker),
            tone = StatusBadgeTone.ERROR,
            modifier = Modifier.testTag("rez_studio_plan_blocker_$idx"),
        )
    }
}

@Composable
private fun preflightBlockerMessage(blocker: StudioPlanPreflightBlocker): String = when (blocker) {
    StudioPlanPreflightBlocker.NotConnected ->
        stringResource(R.string.world_build_rez_studio_plan_blocker_disconnected)

    StudioPlanPreflightBlocker.RlvaRezRestricted ->
        stringResource(R.string.world_build_rez_studio_plan_blocker_rlva)

    StudioPlanPreflightBlocker.EmptyPlan ->
        stringResource(R.string.world_build_rez_studio_plan_blocker_empty)

    StudioPlanPreflightBlocker.ParcelUnavailable ->
        stringResource(R.string.world_build_rez_studio_plan_blocker_no_parcel)

    StudioPlanPreflightBlocker.ParcelCreateDenied ->
        stringResource(R.string.world_build_rez_studio_plan_blocker_create_denied)

    is StudioPlanPreflightBlocker.InsufficientPrimCapacity ->
        stringResource(
            R.string.world_build_rez_studio_plan_blocker_capacity,
            blocker.required,
            blocker.available,
        )
}

@Composable
private fun RezStudioPlanTexturesSection(
    referencedCount: Int,
    uploadEnabled: Boolean,
    onUploadEnabledChange: (Boolean) -> Unit,
    isQuoting: Boolean,
    quoteSummary: StudioPlanTextureQuoteSummary?,
    quoteError: String?,
    canQuote: Boolean,
    onRequestQuote: () -> Unit,
) {
    val density = LocalLinkpointLook.current.densityTokens
    val cs = MaterialTheme.colorScheme
    ThemedSectionTitle(stringResource(R.string.world_build_rez_studio_plan_section_textures))
    ThemedCard(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(density.listSpacing),
        ) {
            Text(
                text = pluralStringResource(
                    R.plurals.world_build_rez_studio_plan_local_texture_count,
                    referencedCount,
                    referencedCount,
                ),
                style = MaterialTheme.typography.bodyMedium,
                color = cs.onSurface,
            )
            ThemedSwitchRow(
                title = stringResource(R.string.world_build_rez_studio_plan_upload_toggle),
                summary = stringResource(R.string.world_build_rez_studio_plan_upload_toggle_summary),
                checked = uploadEnabled,
                onCheckedChange = onUploadEnabledChange,
                modifier = Modifier.testTag("rez_studio_plan_upload_textures_toggle"),
            )
            if (uploadEnabled) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ThemedButton(
                        onClick = onRequestQuote,
                        variant = ThemedButtonVariant.OUTLINED,
                        enabled = canQuote,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("rez_studio_plan_quote_button"),
                    ) {
                        Text(stringResource(R.string.world_build_rez_studio_plan_quote_button))
                    }
                    if (isQuoting) {
                        CrystalLoader(
                            modifier = Modifier.size(18.dp),
                            variant = CrystalLoaderVariant.Inline,
                        )
                        Text(
                            text = stringResource(R.string.world_build_rez_studio_plan_quoting),
                            style = MaterialTheme.typography.bodySmall,
                            color = cs.onSurfaceVariant,
                        )
                    } else if (quoteSummary != null) {
                        Text(
                            text = stringResource(
                                R.string.world_build_rez_studio_plan_quote_total,
                                quoteSummary.totalUploadPrice,
                            ),
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium,
                            color = cs.primary,
                            modifier = Modifier.testTag("rez_studio_plan_quote_total"),
                        )
                    }
                }
            }
        }
    }
    if (quoteError != null) {
        ThemedInlineStatusBanner(
            message = quoteError,
            tone = StatusBadgeTone.WARNING,
            modifier = Modifier.testTag("rez_studio_plan_quote_error"),
        )
    }
}

@Composable
private fun RezStudioPlanProgressSection(
    progress: StudioPlanRezProgress,
) {
    val density = LocalLinkpointLook.current.densityTokens
    val look = LocalLinkpointLook.current
    val cs = MaterialTheme.colorScheme
    val fraction = if (progress.totalSteps > 0) {
        (progress.currentStep.toFloat() / progress.totalSteps.toFloat()).coerceIn(0f, 1f)
    } else {
        0f
    }
    val phaseText = when (progress.phase) {
        StudioPlanRezPhase.PREFLIGHT ->
            stringResource(R.string.world_build_rez_studio_plan_section_preflight)

        StudioPlanRezPhase.UPLOADING_TEXTURES ->
            stringResource(
                R.string.world_build_rez_studio_plan_phase_uploading,
                (progress.uploadedTexturesCount + 1).coerceAtMost(progress.totalTexturesCount.coerceAtLeast(1)),
                progress.totalTexturesCount.coerceAtLeast(1),
                progress.activeLabel,
            )

        StudioPlanRezPhase.REZZING_PRIMS ->
            stringResource(
                R.string.world_build_rez_studio_plan_phase_rezzing,
                (progress.rezzedPrimsCount + 1).coerceAtMost(progress.totalPrimsCount.coerceAtLeast(1)),
                progress.totalPrimsCount.coerceAtLeast(1),
                progress.activeLabel,
            )

        StudioPlanRezPhase.LINKING ->
            stringResource(
                R.string.world_build_rez_studio_plan_phase_linking,
                progress.activeLabel,
            )
    }

    ThemedCard(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("rez_studio_plan_progress_card"),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(density.listSpacing),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
            ) {
                CrystalLoader(
                    modifier = Modifier.size(20.dp),
                    variant = CrystalLoaderVariant.Inline,
                )
                Text(
                    text = phaseText,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    color = cs.onSurface,
                    modifier = Modifier.testTag("rez_studio_plan_phase_text"),
                )
            }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(8.dp)
                    .clip(look.tileShape)
                    .background(cs.surfaceVariant)
                    .semantics(mergeDescendants = true) {},
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(fraction)
                        .height(8.dp)
                        .clip(look.tileShape)
                        .background(cs.primary),
                )
            }
            Text(
                text = stringResource(
                    R.string.world_build_rez_studio_plan_progress_step,
                    progress.currentStep.coerceAtLeast(1),
                    progress.totalSteps.coerceAtLeast(1),
                ),
                style = MaterialTheme.typography.bodySmall,
                color = cs.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun RezStudioPlanOutcomeSection(
    outcome: StudioPlanRezOutcome,
) {
    val density = LocalLinkpointLook.current.densityTokens
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("rez_studio_plan_outcome_section"),
        verticalArrangement = Arrangement.spacedBy(density.listSpacing),
    ) {
        when (outcome) {
            is StudioPlanRezOutcome.Completed -> {
                val primaryMsg = if (outcome.linked) {
                    pluralStringResource(
                        R.plurals.world_build_rez_studio_plan_completed_linked,
                        outcome.rezzedCount,
                        outcome.rezzedCount,
                    )
                } else {
                    pluralStringResource(
                        R.plurals.world_build_rez_studio_plan_completed_unlinked,
                        outcome.rezzedCount,
                        outcome.rezzedCount,
                    )
                }
                ThemedInlineStatusBanner(
                    message = primaryMsg,
                    tone = StatusBadgeTone.POSITIVE,
                    modifier = Modifier.testTag("rez_studio_plan_outcome_banner"),
                )
                if (outcome.uploadedTexturesCount > 0) {
                    ThemedInlineStatusBanner(
                        message = pluralStringResource(
                            R.plurals.world_build_rez_studio_plan_completed_textures,
                            outcome.uploadedTexturesCount,
                            outcome.uploadedTexturesCount,
                        ),
                        tone = StatusBadgeTone.PRIMARY,
                    )
                }
            }

            is StudioPlanRezOutcome.Cancelled -> {
                ThemedInlineStatusBanner(
                    message = pluralStringResource(
                        R.plurals.world_build_rez_studio_plan_cancelled_summary,
                        outcome.rezzedCount,
                        outcome.rezzedCount,
                    ),
                    tone = StatusBadgeTone.WARNING,
                    modifier = Modifier.testTag("rez_studio_plan_outcome_banner"),
                )
            }

            is StudioPlanRezOutcome.Interrupted -> {
                ThemedInlineStatusBanner(
                    message = pluralStringResource(
                        R.plurals.world_build_rez_studio_plan_interrupted_summary,
                        outcome.rezzedCount,
                        outcome.rezzedCount,
                        outcome.formatLocalized(),
                    ),
                    tone = StatusBadgeTone.ERROR,
                    modifier = Modifier.testTag("rez_studio_plan_outcome_banner"),
                )
            }

            is StudioPlanRezOutcome.Blocked -> {
                val firstBlocker = outcome.preflight.blockers.firstOrNull()
                val msg = if (firstBlocker != null) {
                    preflightBlockerMessage(firstBlocker)
                } else {
                    stringResource(R.string.world_build_rez_studio_plan_blocker_create_denied)
                }
                ThemedInlineStatusBanner(
                    message = msg,
                    tone = StatusBadgeTone.ERROR,
                    modifier = Modifier.testTag("rez_studio_plan_outcome_banner"),
                )
            }

            is StudioPlanRezOutcome.Failed -> {
                ThemedInlineStatusBanner(
                    message = pluralStringResource(
                        R.plurals.world_build_rez_studio_plan_failed_summary,
                        outcome.rezzedCount,
                        outcome.rezzedCount,
                        outcome.formatLocalized(),
                    ),
                    tone = StatusBadgeTone.ERROR,
                    modifier = Modifier.testTag("rez_studio_plan_outcome_banner"),
                )
            }
        }
    }
}
