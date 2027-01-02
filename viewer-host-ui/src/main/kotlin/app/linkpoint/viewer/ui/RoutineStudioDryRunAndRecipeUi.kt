package app.linkpoint.viewer.ui

import android.content.Intent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.linkpoint.core.mcp.AutomationContextSnapshot
import app.linkpoint.core.mcp.AutomationRule
import app.linkpoint.core.mcp.AutomationRuleSimulationOutcome
import app.linkpoint.core.mcp.AutomationRuleSimulationReport
import app.linkpoint.core.mcp.AutomationStorageCodec
import app.linkpoint.core.mcp.AutomationTriggerType
import app.linkpoint.core.mcp.LocalReferenceNotice
import app.linkpoint.core.mcp.QuickRoutine
import app.linkpoint.core.mcp.RoutineRecipeDecodeResult
import app.linkpoint.core.mcp.RoutineRecipeFailureReason
import app.linkpoint.core.mcp.RoutineSimulationReport
import app.linkpoint.core.mcp.RoutineSimulationStepOutcome
import app.linkpoint.core.mcp.RoutineStepSimulationResult
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.themedBorderTint
import app.linkpoint.viewer.theme.themedSurfaceTint
import app.linkpoint.viewer.ui.components.AdaptiveSheetArchetype
import app.linkpoint.viewer.ui.components.AdaptiveTwoColumnFormRow
import app.linkpoint.viewer.ui.components.ThemedBottomSheet
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSwitch
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.scaledAvatarSize
import app.linkpoint.viewer.ui.qr.QrCodeCodec
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

/** ISO/IEC 18004 high-contrast QR quiet zone and dark module colors, invariant across Ktheme palettes. */
private val RecipeQrQuietZoneBackground = Color(0xFFFFFFFF) // guardrail-allow-hardcoded-color: ISO/IEC 18004 QR quiet zone requires pure white
private val RecipeQrModuleForeground = Color(0xFF000000) // guardrail-allow-hardcoded-color: ISO/IEC 18004 QR modules require pure black

/**
 * Pure, side-effect-free Dry-Run Simulator timeline used inside [RoutineBuilderSheet],
 * [RoutineRecipeImportSheet], and [AutomationRuleDryRunSheet].
 */
@Composable
fun RoutineDryRunTimelineContent(
    report: RoutineSimulationReport?,
    onRerun: (() -> Unit)? = null,
    onEditStep: ((Int) -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val density = LocalLinkpointLook.current.densityTokens

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(density.listSpacing),
    ) {
        if (report == null || report.steps.isEmpty()) {
            ThemedCard(modifier = Modifier.fillMaxWidth().testTag("routine_dry_run_empty_card")) {
                Text(
                    text = stringResource(UiComponentsR.string.routine_dry_run_empty_steps),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            return
        }

        ThemedCard(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("routine_dry_run_summary_card"),
        ) {
            val cardCs = MaterialTheme.colorScheme
            val summaryAccent = when (report.overallOutcome) {
                RoutineSimulationStepOutcome.READY -> cardCs.secondary

                RoutineSimulationStepOutcome.NEEDS_APPROVAL,
                RoutineSimulationStepOutcome.WARNING,
                -> cardCs.tertiary

                RoutineSimulationStepOutcome.BLOCKED -> cardCs.error
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
            ) {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(LocalLinkpointLook.current.badgeShape)
                        .background(cardCs.themedSurfaceTint(summaryAccent, alpha = 0.16f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = when (report.overallOutcome) {
                            RoutineSimulationStepOutcome.READY -> LinkpointIcons.Status.CheckCircle

                            RoutineSimulationStepOutcome.NEEDS_APPROVAL,
                            RoutineSimulationStepOutcome.WARNING,
                            -> LinkpointIcons.Status.AlertCircle

                            RoutineSimulationStepOutcome.BLOCKED -> LinkpointIcons.Status.Dangerous
                        },
                        contentDescription = null,
                        tint = summaryAccent,
                        modifier = Modifier.size(22.dp),
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(UiComponentsR.string.routine_dry_run_complete_title),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = cardCs.onSurface,
                    )
                    Text(
                        text = pluralStringResource(
                            UiComponentsR.plurals.routine_dry_run_summary_zero_live,
                            report.steps.size,
                            report.steps.size,
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = cardCs.onSurfaceVariant,
                    )
                }
                if (onRerun != null) {
                    ThemedButton(
                        onClick = onRerun,
                        variant = ThemedButtonVariant.TONAL,
                        contentPadding = density.buttonContentPadding,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("routine_dry_run_rerun_button"),
                    ) {
                        Icon(LinkpointIcons.Action.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(density.microSpacing))
                        Text(stringResource(UiComponentsR.string.routine_dry_run_rerun_button))
                    }
                }
            }
        }

        if (report.killSwitchEngaged) {
            ThemedCard(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("routine_dry_run_kill_switch_banner"),
            ) {
                val cardCs = MaterialTheme.colorScheme
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Status.Dangerous,
                        contentDescription = null,
                        tint = cardCs.error,
                        modifier = Modifier.size(18.dp),
                    )
                    Text(
                        text = stringResource(UiComponentsR.string.routine_dry_run_kill_switch_banner),
                        style = MaterialTheme.typography.bodySmall,
                        color = cardCs.error,
                    )
                }
            }
        }

        report.steps.forEachIndexed { idx, stepResult ->
            RoutineDryRunStepTimelineRow(
                stepResult = stepResult,
                isLast = idx == report.steps.lastIndex,
                onEditStep = onEditStep,
            )
        }

        Text(
            text = stringResource(UiComponentsR.string.routine_dry_run_zero_side_effects_note),
            style = MaterialTheme.typography.labelSmall,
            color = cs.onSurfaceVariant,
        )
    }
}

@Composable
private fun RoutineDryRunStepTimelineRow(
    stepResult: RoutineStepSimulationResult,
    isLast: Boolean,
    onEditStep: ((Int) -> Unit)?,
) {
    val cs = MaterialTheme.colorScheme
    val density = LocalLinkpointDensity.current
    val look = LocalLinkpointLook.current
    val badgeSize = scaledAvatarSize(28.dp)
    val statusColor = when (stepResult.outcome) {
        RoutineSimulationStepOutcome.READY -> cs.secondary

        RoutineSimulationStepOutcome.NEEDS_APPROVAL,
        RoutineSimulationStepOutcome.WARNING,
        -> cs.tertiary

        RoutineSimulationStepOutcome.BLOCKED -> cs.error
    }
    val statusLabel = when (stepResult.outcome) {
        RoutineSimulationStepOutcome.READY -> stringResource(UiComponentsR.string.routine_dry_run_status_ready)
        RoutineSimulationStepOutcome.NEEDS_APPROVAL -> stringResource(UiComponentsR.string.routine_dry_run_status_ask_policy)
        RoutineSimulationStepOutcome.WARNING -> stringResource(UiComponentsR.string.routine_dry_run_status_warning)
        RoutineSimulationStepOutcome.BLOCKED -> stringResource(UiComponentsR.string.routine_dry_run_status_blocked)
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(IntrinsicSize.Min)
            .testTag("routine_dry_run_step_${stepResult.stepIndex}"),
        horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
    ) {
        // Numbered timeline rail
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.fillMaxHeight(),
        ) {
            ThemedSurface(
                shape = look.badgeShape,
                containerColor = cs.themedSurfaceTint(statusColor, alpha = 0.18f),
                border = look.borderStroke(cs.themedBorderTint(statusColor, alpha = 0.65f)),
                modifier = Modifier.defaultMinSize(minWidth = badgeSize, minHeight = badgeSize),
            ) {
                val badgeCs = MaterialTheme.colorScheme
                val badgeStatusColor = when (stepResult.outcome) {
                    RoutineSimulationStepOutcome.READY -> badgeCs.secondary

                    RoutineSimulationStepOutcome.NEEDS_APPROVAL,
                    RoutineSimulationStepOutcome.WARNING,
                    -> badgeCs.tertiary

                    RoutineSimulationStepOutcome.BLOCKED -> badgeCs.error
                }
                Box(contentAlignment = Alignment.Center) {
                    Text(
                        text = "${stepResult.stepIndex + 1}",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        color = badgeStatusColor,
                    )
                }
            }
            if (!isLast) {
                Box(
                    modifier = Modifier
                        .width(2.dp)
                        .weight(1f)
                        .padding(vertical = density.microSpacing)
                        .background(cs.outlineVariant),
                )
            }
        }

        // Step card
        ThemedCard(
            modifier = Modifier
                .weight(1f)
                .padding(bottom = if (isLast) 0.dp else density.microSpacing),
        ) {
            val cardCs = MaterialTheme.colorScheme
            val cardStatusColor = when (stepResult.outcome) {
                RoutineSimulationStepOutcome.READY -> cardCs.secondary

                RoutineSimulationStepOutcome.NEEDS_APPROVAL,
                RoutineSimulationStepOutcome.WARNING,
                -> cardCs.tertiary

                RoutineSimulationStepOutcome.BLOCKED -> cardCs.error
            }
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(density.compactSpacing),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stepResult.step.label.ifBlank { stepResult.step.toolName },
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = cardCs.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = stepResult.step.toolName,
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = look.monoFontFamily,
                            color = cardCs.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    ThemedSurface(
                        containerColor = cardCs.themedSurfaceTint(cardStatusColor, alpha = 0.16f),
                        shape = look.badgeShape,
                    ) {
                        val pillCs = MaterialTheme.colorScheme
                        val pillStatusColor = when (stepResult.outcome) {
                            RoutineSimulationStepOutcome.READY -> pillCs.secondary

                            RoutineSimulationStepOutcome.NEEDS_APPROVAL,
                            RoutineSimulationStepOutcome.WARNING,
                            -> pillCs.tertiary

                            RoutineSimulationStepOutcome.BLOCKED -> pillCs.error
                        }
                        Text(
                            text = statusLabel,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = pillStatusColor,
                            modifier = Modifier.padding(
                                horizontal = density.controlHorizontalPadding,
                                vertical = density.microSpacing,
                            ),
                        )
                    }
                }

                Text(
                    text = stepResult.reason,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (stepResult.outcome == RoutineSimulationStepOutcome.BLOCKED) cardCs.error else cardCs.onSurfaceVariant,
                )

                val needsAction = stepResult.outcome == RoutineSimulationStepOutcome.BLOCKED ||
                    stepResult.outcome == RoutineSimulationStepOutcome.NEEDS_APPROVAL ||
                    stepResult.outcome == RoutineSimulationStepOutcome.WARNING
                if (needsAction && onEditStep != null) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End,
                    ) {
                        ThemedButton(
                            onClick = { onEditStep(stepResult.stepIndex) },
                            variant = ThemedButtonVariant.TEXT,
                            contentPadding = density.textButtonContentPadding,
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("routine_dry_run_fix_step_${stepResult.stepIndex}"),
                        ) {
                            Text(
                                text = stringResource(
                                    if (stepResult.outcome == RoutineSimulationStepOutcome.NEEDS_APPROVAL) {
                                        UiComponentsR.string.routine_dry_run_adjust_button
                                    } else {
                                        UiComponentsR.string.routine_dry_run_fix_button
                                    },
                                ),
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * Vector QR code renderer for versioned routine recipe links using [QrCodeCodec].
 */
@Composable
fun RoutineRecipeQrCodeCanvas(
    payload: String,
    sizeDp: Dp = 200.dp,
    modifier: Modifier = Modifier,
) {
    val density = LocalLinkpointDensity.current
    val look = LocalLinkpointLook.current
    val matrix = remember(payload) { QrCodeCodec.encodeQrMatrix(payload) }
    if (matrix == null) return

    Box(
        modifier = modifier
            .size(sizeDp)
            .clip(look.cardShape)
            .background(RecipeQrQuietZoneBackground)
            .padding(density.cardPadding)
            .testTag("routine_recipe_qr_canvas"),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(modifier = Modifier.size(sizeDp - 24.dp)) {
            val moduleSize = size.width / matrix.size.toFloat()
            for (row in 0 until matrix.size) {
                for (col in 0 until matrix.size) {
                    if (matrix[col, row]) {
                        drawRect(
                            color = RecipeQrModuleForeground,
                            topLeft = Offset(col * moduleSize, row * moduleSize),
                            size = Size(moduleSize + 0.5f, moduleSize + 0.5f),
                        )
                    }
                }
            }
        }
    }
}

/**
 * Shareable QR + Deep Link + JSON content used both in the Routine Studio Share tab and in
 * [RoutineRecipeShareSheet].
 */
@Composable
fun RoutineRecipeShareContent(
    routine: QuickRoutine,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val cs = MaterialTheme.colorScheme
    val density = LocalLinkpointLook.current.densityTokens
    val deepLink = remember(routine) { AutomationStorageCodec.encodeRecipeDeepLink(routine) }
    val jsonEnvelope = remember(routine) { AutomationStorageCodec.encodeRecipeJson(routine) }
    var copiedFeedback by remember(routine) { mutableStateOf(false) }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .testTag("routine_recipe_share_content"),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(density.listSpacing),
    ) {
        if (deepLink == null || jsonEnvelope == null) {
            ThemedCard(modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = stringResource(UiComponentsR.string.routine_recipe_unavailable_notice),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            return
        }

        Text(
            text = stringResource(UiComponentsR.string.routine_recipe_share_subtitle),
            style = MaterialTheme.typography.bodySmall,
            color = cs.onSurfaceVariant,
            modifier = Modifier.fillMaxWidth(),
        )

        RoutineRecipeQrCodeCanvas(payload = deepLink, sizeDp = 200.dp)

        ThemedCard(modifier = Modifier.fillMaxWidth()) {
            Text(
                text = deepLink,
                style = MaterialTheme.typography.labelSmall,
                fontFamily = LocalLinkpointLook.current.monoFontFamily,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.testTag("routine_recipe_deep_link_text"),
            )
        }

        ThemedFlowActionRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalSpacing = density.listSpacing,
            verticalSpacing = density.listSpacing,
        ) {
            ThemedButton(
                onClick = {
                    val _ = copyTextToClipboard(context, "Linkpoint Routine Recipe", deepLink)
                    copiedFeedback = true
                },
                variant = ThemedButtonVariant.TONAL,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("routine_recipe_copy_link_button"),
            ) {
                Icon(LinkpointIcons.Action.Copy, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(density.compactSpacing))
                Text(stringResource(UiComponentsR.string.routine_recipe_copy_link_button))
            }

            ThemedButton(
                onClick = {
                    val _ = copyTextToClipboard(context, "Linkpoint Routine JSON", jsonEnvelope)
                    copiedFeedback = true
                },
                variant = ThemedButtonVariant.OUTLINED,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("routine_recipe_copy_json_button"),
            ) {
                Icon(LinkpointIcons.Action.CodeScript, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(density.compactSpacing))
                Text(stringResource(UiComponentsR.string.routine_recipe_copy_json_button))
            }

            ThemedButton(
                onClick = {
                    val shareIntent = Intent(Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(Intent.EXTRA_SUBJECT, routine.name)
                        putExtra(Intent.EXTRA_TEXT, deepLink)
                    }
                    val _ = runCatching {
                        context.startActivity(Intent.createChooser(shareIntent, routine.name))
                    }
                },
                variant = ThemedButtonVariant.OUTLINED,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("routine_recipe_share_intent_button"),
            ) {
                Icon(LinkpointIcons.Action.Share, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(density.compactSpacing))
                Text(stringResource(UiComponentsR.string.routine_recipe_share_intent_button))
            }
        }

        if (copiedFeedback) {
            Text(
                text = stringResource(UiComponentsR.string.routine_recipe_copied_notice),
                style = MaterialTheme.typography.labelMedium,
                color = cs.secondary,
                modifier = Modifier.testTag("routine_recipe_copied_notice"),
            )
        }
    }
}

/** Standalone bottom sheet for sharing a saved routine recipe from [RoutineManageCard]. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RoutineRecipeShareSheet(
    routine: QuickRoutine,
    onDismiss: () -> Unit,
) {
    val density = LocalLinkpointDensity.current
    ThemedBottomSheet(
        onDismissRequest = onDismiss,
        title = stringResource(UiComponentsR.string.routine_recipe_share_title),
        subtitle = routine.localizedName(),
        archetype = AdaptiveSheetArchetype.CONTENT_READER,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = density.screenPadding)
                .padding(bottom = density.sectionSpacing)
                .testTag("routine_recipe_share_sheet"),
            verticalArrangement = Arrangement.spacedBy(density.listSpacing),
        ) {
            RoutineRecipeShareContent(routine = routine)
        }
    }
}

/**
 * Safe Import Recipe Review bottom sheet:
 * - Decodes deep link (`linkpoint://routine-recipe?v=1&d=...`) or JSON via [AutomationStorageCodec.decodeRecipe]
 * - Fails closed with clear localized error banner on malformed/oversized/unknown-version payloads
 * - Displays prominent warnings for any stripped restricted tools (`rez_prim`, `manage_session`, etc.)
 * - Surfaces local outfit / AO set / HUD macro references with inline remapping controls
 * - Runs an automatic side-effect-free dry-run check via [onSimulateRoutine]
 * - Requires explicit user confirmation before calling [onConfirmImport]
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RoutineRecipeImportSheet(
    initialPayload: String = "",
    availableOutfits: List<String> = emptyList(),
    availableAoSets: List<String> = emptyList(),
    onSimulateRoutine: ((QuickRoutine) -> RoutineSimulationReport)? = null,
    onConfirmImport: (QuickRoutine) -> Unit,
    onDismiss: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val density = LocalLinkpointLook.current.densityTokens
    var rawInput by remember(initialPayload) { mutableStateOf(initialPayload) }
    var decodeResult by remember(initialPayload) {
        mutableStateOf(
            if (initialPayload.isNotBlank()) AutomationStorageCodec.decodeRecipe(initialPayload) else null,
        )
    }
    val remappedValues = remember { mutableStateMapOf<Int, String>() }

    LaunchedEffect(decodeResult) {
        remappedValues.clear()
        val success = decodeResult as? RoutineRecipeDecodeResult.Success
        success?.localReferences?.forEach { ref ->
            remappedValues[ref.stepIndex] = ref.referenceValue
        }
    }

    val reviewedRoutine: QuickRoutine? = remember(decodeResult, remappedValues.toMap()) {
        val success = decodeResult as? RoutineRecipeDecodeResult.Success ?: return@remember null
        if (remappedValues.isEmpty()) {
            success.routine
        } else {
            val refByStepIndex = success.localReferences.associateBy { it.stepIndex }
            val updatedSteps = success.routine.steps.mapIndexed { index, step ->
                val ref = refByStepIndex[index]
                val overrideVal = remappedValues[index]?.trim()
                if (ref != null && !overrideVal.isNullOrEmpty() && overrideVal != ref.referenceValue) {
                    val patchedArgs = JsonObject(
                        step.arguments.toMutableMap().apply {
                            this[ref.fieldName] = JsonPrimitive(overrideVal)
                        },
                    )
                    step.copy(arguments = patchedArgs)
                } else {
                    step
                }
            }
            success.routine.copy(steps = updatedSteps)
        }
    }

    val simulationReport = remember(reviewedRoutine, onSimulateRoutine) {
        if (reviewedRoutine != null && onSimulateRoutine != null) {
            onSimulateRoutine(reviewedRoutine)
        } else {
            null
        }
    }

    ThemedBottomSheet(
        onDismissRequest = onDismiss,
        title = stringResource(UiComponentsR.string.routine_recipe_import_title),
        archetype = AdaptiveSheetArchetype.CONTENT_READER,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = density.screenPadding)
                .padding(bottom = density.sectionSpacing)
                .testTag("routine_recipe_import_sheet"),
            verticalArrangement = Arrangement.spacedBy(density.listSpacing),
        ) {
            ThemedTextField(
                value = rawInput,
                onValueChange = { rawInput = it },
                label = { Text(stringResource(UiComponentsR.string.routine_recipe_import_input_label)) },
                placeholder = { Text(stringResource(UiComponentsR.string.routine_recipe_import_input_placeholder)) },
                maxLines = 4,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("routine_recipe_import_input"),
            )

            ThemedButton(
                onClick = { decodeResult = AutomationStorageCodec.decodeRecipe(rawInput) },
                variant = ThemedButtonVariant.TONAL,
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("routine_recipe_import_parse_button"),
            ) {
                Icon(LinkpointIcons.Action.Checklist, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(density.compactSpacing))
                Text(stringResource(UiComponentsR.string.routine_recipe_import_parse_button))
            }

            when (val res = decodeResult) {
                null -> Unit

                is RoutineRecipeDecodeResult.Failure -> {
                    val errorText = when (res.reason) {
                        RoutineRecipeFailureReason.EMPTY_PAYLOAD ->
                            stringResource(UiComponentsR.string.routine_recipe_import_error_empty)

                        RoutineRecipeFailureReason.PAYLOAD_TOO_LARGE ->
                            stringResource(UiComponentsR.string.routine_recipe_import_error_too_large)

                        RoutineRecipeFailureReason.UNSUPPORTED_SCHEMA_VERSION ->
                            stringResource(UiComponentsR.string.routine_recipe_import_error_version)

                        RoutineRecipeFailureReason.MALFORMED_JSON,
                        RoutineRecipeFailureReason.INVALID_ENVELOPE,
                        -> stringResource(UiComponentsR.string.routine_recipe_import_error_malformed)

                        RoutineRecipeFailureReason.NO_SAFE_STEPS ->
                            stringResource(UiComponentsR.string.routine_recipe_import_error_no_steps)
                    }
                    ThemedCard(
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("routine_recipe_import_error_card"),
                    ) {
                        val cardCs = MaterialTheme.colorScheme
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
                        ) {
                            Icon(LinkpointIcons.Status.Dangerous, contentDescription = null, tint = cardCs.error)
                            Text(
                                text = errorText,
                                style = MaterialTheme.typography.bodySmall,
                                color = cardCs.error,
                            )
                        }
                    }
                }

                is RoutineRecipeDecodeResult.Success -> {
                    val readyRoutine = reviewedRoutine ?: res.routine

                    if (res.strippedSteps.isNotEmpty()) {
                        val strippedNames = res.strippedSteps.joinToString(", ") { it.toolName }
                        ThemedCard(
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("routine_recipe_import_stripped_warning"),
                        ) {
                            val cardCs = MaterialTheme.colorScheme
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
                            ) {
                                Icon(LinkpointIcons.Status.AlertCircle, contentDescription = null, tint = cardCs.tertiary)
                                Text(
                                    text = stringResource(
                                        UiComponentsR.string.routine_recipe_import_stripped_warning,
                                        res.strippedSteps.size,
                                        strippedNames,
                                    ),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = cardCs.tertiary,
                                )
                            }
                        }
                    }

                    ThemedCard(modifier = Modifier.fillMaxWidth()) {
                        val cardCs = MaterialTheme.colorScheme
                        Column(verticalArrangement = Arrangement.spacedBy(density.microSpacing)) {
                            Text(
                                text = readyRoutine.name,
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                            )
                            if (readyRoutine.summary.isNotBlank()) {
                                Text(
                                    text = readyRoutine.summary,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = cardCs.onSurfaceVariant,
                                )
                            }
                        }
                    }

                    if (res.localReferences.isNotEmpty()) {
                        ThemedCard(
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("routine_recipe_import_local_refs_card"),
                        ) {
                            val cardCs = MaterialTheme.colorScheme
                            Column(verticalArrangement = Arrangement.spacedBy(density.listSpacing)) {
                                Text(
                                    text = stringResource(UiComponentsR.string.routine_recipe_import_local_refs_header),
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                )
                                Text(
                                    text = stringResource(UiComponentsR.string.routine_recipe_import_local_refs_hint),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = cardCs.onSurfaceVariant,
                                )
                                res.localReferences.forEach { ref ->
                                    LocalReferenceRemapRow(
                                        notice = ref,
                                        value = remappedValues[ref.stepIndex] ?: ref.referenceValue,
                                        suggestions = when (ref.toolName) {
                                            "wear_or_detach_inventory" -> availableOutfits
                                            "select_ao_set" -> availableAoSets
                                            else -> emptyList()
                                        },
                                        onValueChange = { remappedValues[ref.stepIndex] = it },
                                    )
                                }
                            }
                        }
                    }

                    if (simulationReport != null) {
                        RoutineDryRunTimelineContent(report = simulationReport)
                    }

                    ThemedButton(
                        onClick = { onConfirmImport(readyRoutine) },
                        variant = ThemedButtonVariant.PRIMARY,
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("routine_recipe_import_confirm_button"),
                    ) {
                        Icon(LinkpointIcons.Action.Save, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(density.compactSpacing))
                        Text(stringResource(UiComponentsR.string.routine_recipe_import_confirm_button))
                    }
                }
            }
        }
    }
}

@Composable
private fun LocalReferenceRemapRow(
    notice: LocalReferenceNotice,
    value: String,
    suggestions: List<String>,
    onValueChange: (String) -> Unit,
) {
    val density = LocalLinkpointDensity.current
    Column(verticalArrangement = Arrangement.spacedBy(density.microSpacing)) {
        ThemedTextField(
            value = value,
            onValueChange = onValueChange,
            singleLine = true,
            label = {
                Text(
                    stringResource(
                        UiComponentsR.string.routine_recipe_import_remap_label,
                        notice.stepLabel,
                        notice.fieldName,
                    ),
                )
            },
            modifier = Modifier
                .fillMaxWidth()
                .testTag("routine_recipe_remap_${notice.stepIndex}"),
        )
        if (suggestions.isNotEmpty()) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(density.compactSpacing),
                verticalArrangement = Arrangement.spacedBy(density.microSpacing),
            ) {
                suggestions.take(6).forEach { option ->
                    ThemedChip(
                        selected = value.equals(option, ignoreCase = true),
                        onClick = { onValueChange(option) },
                        label = { Text(option, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                    )
                }
            }
        }
    }
}

/**
 * Interactive Dry-Run Simulator sheet for an [AutomationRule]. Evaluates trigger transition,
 * grid scope, guard conditions, hysteresis latches, cooldown, teleport-loop guard, kill switch,
 * and bound routine steps with zero live side effects.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AutomationRuleDryRunSheet(
    rule: AutomationRule,
    activeGridScope: String,
    onSimulateRule: (AutomationRule, AutomationContextSnapshot, AutomationContextSnapshot) -> AutomationRuleSimulationReport,
    onDismiss: () -> Unit,
) {
    val density = LocalLinkpointLook.current.densityTokens

    var regionText by remember(rule.id) {
        mutableStateOf(
            if (rule.triggerType == AutomationTriggerType.REGION_ENTER && rule.matchValue.isNotBlank()) {
                rule.matchValue
            } else {
                "Sandbox"
            },
        )
    }
    var parcelText by remember(rule.id) {
        mutableStateOf(
            if (rule.triggerType == AutomationTriggerType.PARCEL_ENTER && rule.matchValue.isNotBlank()) {
                rule.matchValue
            } else {
                "Main Plaza"
            },
        )
    }
    var nearbyText by remember(rule.id) {
        mutableStateOf(
            when (rule.triggerType) {
                AutomationTriggerType.CROWD_COUNT_HIGH -> rule.matchValue.toIntOrNull()?.toString() ?: "25"
                AutomationTriggerType.CROWD_COUNT_LOW -> rule.matchValue.toIntOrNull()?.toString() ?: "2"
                else -> "6"
            },
        )
    }
    var batteryText by remember(rule.id) {
        mutableStateOf(
            when (rule.triggerType) {
                AutomationTriggerType.BATTERY_BELOW -> ((rule.matchValue.toIntOrNull() ?: 20) - 2).coerceAtLeast(1).toString()
                AutomationTriggerType.BATTERY_AT_LEAST -> (rule.matchValue.toIntOrNull() ?: 80).toString()
                else -> "65"
            },
        )
    }
    var charging by remember(rule.id) {
        mutableStateOf(rule.triggerType == AutomationTriggerType.CHARGER_CONNECTED)
    }
    var runNonce by remember { mutableIntStateOf(0) }

    val previousSnapshot = remember(rule, activeGridScope) {
        AutomationContextSnapshot(
            regionName = "__previous_region__",
            parcelName = "__previous_parcel__",
            gridScope = activeGridScope.ifBlank { rule.gridScope },
            nearbyAvatarCount = if (rule.triggerType == AutomationTriggerType.CROWD_COUNT_LOW) 30 else 0,
            batteryPercent = if (rule.triggerType == AutomationTriggerType.BATTERY_AT_LEAST) 40 else 90,
            isCharging = rule.triggerType == AutomationTriggerType.CHARGER_DISCONNECTED,
            batterySaverActive = false,
            thermalThrottlingActive = false,
            appInForeground = true,
            bluetoothAudioConnected = rule.triggerType == AutomationTriggerType.BLUETOOTH_AUDIO_DISCONNECTED,
            carModeActive = rule.triggerType == AutomationTriggerType.CAR_MODE_DISCONNECTED,
        )
    }

    val sampleSnapshot = remember(
        rule,
        activeGridScope,
        regionText,
        parcelText,
        nearbyText,
        batteryText,
        charging,
    ) {
        AutomationContextSnapshot(
            regionName = regionText.trim().ifBlank { null },
            parcelName = parcelText.trim().ifBlank { null },
            gridScope = activeGridScope.ifBlank { rule.gridScope },
            nearbyAvatarCount = nearbyText.trim().toIntOrNull()?.coerceAtLeast(0) ?: 0,
            batteryPercent = batteryText.trim().toIntOrNull()?.coerceIn(1, 100) ?: 65,
            isCharging = charging,
            batterySaverActive = rule.triggerType == AutomationTriggerType.BATTERY_SAVER ||
                rule.triggerType == AutomationTriggerType.BATTERY_OR_THERMAL,
            thermalThrottlingActive = rule.triggerType == AutomationTriggerType.THERMAL_THROTTLE,
            appInForeground = rule.triggerType != AutomationTriggerType.APP_BACKGROUND,
            bluetoothAudioConnected = rule.triggerType == AutomationTriggerType.BLUETOOTH_AUDIO_CONNECTED,
            carModeActive = rule.triggerType == AutomationTriggerType.CAR_MODE_CONNECTED,
        )
    }

    val report = remember(rule, previousSnapshot, sampleSnapshot, runNonce) {
        onSimulateRule(rule, previousSnapshot, sampleSnapshot)
    }

    val outcomeLabel = when (report.outcome) {
        AutomationRuleSimulationOutcome.WOULD_FIRE ->
            stringResource(UiComponentsR.string.automation_rule_dry_run_would_fire)

        AutomationRuleSimulationOutcome.WOULD_NOT_TRIGGER ->
            stringResource(UiComponentsR.string.automation_rule_dry_run_would_not_trigger)

        AutomationRuleSimulationOutcome.BLOCKED ->
            stringResource(UiComponentsR.string.automation_rule_dry_run_blocked)
    }

    ThemedBottomSheet(
        onDismissRequest = onDismiss,
        title = stringResource(UiComponentsR.string.automation_rule_dry_run_title),
        subtitle = rule.name,
        archetype = AdaptiveSheetArchetype.CONTENT_READER,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = density.screenPadding)
                .padding(bottom = density.sectionSpacing)
                .testTag("automation_rule_dry_run_sheet"),
            verticalArrangement = Arrangement.spacedBy(density.listSpacing),
        ) {
            // Outcome summary card
            ThemedCard(modifier = Modifier.fillMaxWidth().testTag("automation_rule_dry_run_outcome_card")) {
                val cardCs = MaterialTheme.colorScheme
                val outcomeColor = when (report.outcome) {
                    AutomationRuleSimulationOutcome.WOULD_FIRE -> cardCs.secondary
                    AutomationRuleSimulationOutcome.WOULD_NOT_TRIGGER -> cardCs.tertiary
                    AutomationRuleSimulationOutcome.BLOCKED -> cardCs.error
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
                ) {
                    Icon(
                        imageVector = when (report.outcome) {
                            AutomationRuleSimulationOutcome.WOULD_FIRE -> LinkpointIcons.Status.CheckCircle
                            AutomationRuleSimulationOutcome.WOULD_NOT_TRIGGER -> LinkpointIcons.Status.AlertCircle
                            AutomationRuleSimulationOutcome.BLOCKED -> LinkpointIcons.Status.Dangerous
                        },
                        contentDescription = null,
                        tint = outcomeColor,
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = outcomeLabel,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = outcomeColor,
                        )
                        Text(
                            text = report.summary,
                            style = MaterialTheme.typography.bodySmall,
                            color = cardCs.onSurfaceVariant,
                        )
                    }
                    ThemedButton(
                        onClick = { runNonce++ },
                        variant = ThemedButtonVariant.TONAL,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("automation_rule_dry_run_rerun_button"),
                    ) {
                        Text(stringResource(UiComponentsR.string.routine_dry_run_rerun_button))
                    }
                }
            }

            // Sample context controls
            ThemedCard(modifier = Modifier.fillMaxWidth()) {
                Column(verticalArrangement = Arrangement.spacedBy(density.listSpacing)) {
                    Text(
                        text = stringResource(UiComponentsR.string.automation_rule_dry_run_sample_context),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                    AdaptiveTwoColumnFormRow(
                        first = { slotModifier ->
                            ThemedTextField(
                                value = regionText,
                                onValueChange = { regionText = it },
                                singleLine = true,
                                label = { Text(stringResource(UiComponentsR.string.automation_rule_dry_run_region_label)) },
                                modifier = slotModifier.testTag("rule_sim_region_input"),
                            )
                        },
                        second = { slotModifier ->
                            ThemedTextField(
                                value = parcelText,
                                onValueChange = { parcelText = it },
                                singleLine = true,
                                label = { Text(stringResource(UiComponentsR.string.automation_rule_dry_run_parcel_label)) },
                                modifier = slotModifier.testTag("rule_sim_parcel_input"),
                            )
                        },
                        horizontalSpacing = density.listSpacing,
                        verticalSpacing = density.listSpacing,
                    )
                    AdaptiveTwoColumnFormRow(
                        first = { slotModifier ->
                            ThemedTextField(
                                value = nearbyText,
                                onValueChange = { nearbyText = it.filter(Char::isDigit) },
                                singleLine = true,
                                label = { Text(stringResource(UiComponentsR.string.automation_rule_dry_run_nearby_label)) },
                                modifier = slotModifier.testTag("rule_sim_nearby_input"),
                            )
                        },
                        second = { slotModifier ->
                            ThemedTextField(
                                value = batteryText,
                                onValueChange = { batteryText = it.filter(Char::isDigit) },
                                singleLine = true,
                                label = { Text(stringResource(UiComponentsR.string.automation_rule_dry_run_battery_label)) },
                                modifier = slotModifier.testTag("rule_sim_battery_input"),
                            )
                        },
                        horizontalSpacing = density.listSpacing,
                        verticalSpacing = density.listSpacing,
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
                    ) {
                        Text(
                            text = stringResource(UiComponentsR.string.automation_rule_dry_run_charging_label),
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.weight(1f),
                        )
                        ThemedSwitch(
                            checked = charging,
                            onCheckedChange = { charging = it },
                            modifier = Modifier.testTag("rule_sim_charging_switch"),
                        )
                    }
                }
            }

            // Guard & safety checklist
            ThemedCard(modifier = Modifier.fillMaxWidth().testTag("automation_rule_dry_run_checks_card")) {
                Column(verticalArrangement = Arrangement.spacedBy(density.compactSpacing)) {
                    Text(
                        text = stringResource(UiComponentsR.string.automation_rule_dry_run_guards_header),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                    RuleSimulationCheckRow(
                        label = stringResource(UiComponentsR.string.automation_rule_dry_run_trigger_check),
                        passed = report.triggerMatched,
                        detail = report.triggerSummary.orEmpty(),
                    )
                    RuleSimulationCheckRow(
                        label = stringResource(UiComponentsR.string.automation_rule_dry_run_grid_check),
                        passed = report.gridScopeMatched,
                        detail = rule.gridScope.ifBlank { activeGridScope },
                    )
                    RuleSimulationCheckRow(
                        label = stringResource(UiComponentsR.string.automation_rule_dry_run_cooldown_check),
                        passed = !report.cooldownActive && !report.hysteresisLatched && !report.teleportLoopBlocked && !report.killSwitchEngaged,
                        detail = report.blockingReasons.firstOrNull() ?: "",
                    )
                    report.conditionResults.forEach { cond ->
                        RuleSimulationCheckRow(
                            label = cond.condition.type.name,
                            passed = cond.passed,
                            detail = cond.condition.matchValue,
                        )
                    }
                }
            }

            if (report.routineReport != null) {
                Text(
                    text = stringResource(UiComponentsR.string.automation_rule_dry_run_steps_header),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                )
                RoutineDryRunTimelineContent(report = report.routineReport)
            }
        }
    }
}

@Composable
private fun RuleSimulationCheckRow(
    label: String,
    passed: Boolean,
    detail: String,
) {
    val cs = MaterialTheme.colorScheme
    val density = LocalLinkpointDensity.current
    val tint = if (passed) cs.secondary else cs.error
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
    ) {
        Icon(
            imageVector = if (passed) LinkpointIcons.Status.CheckCircle else LinkpointIcons.Status.Dangerous,
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(16.dp),
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodySmall,
                fontWeight = FontWeight.Medium,
                color = cs.onSurface,
            )
            if (detail.isNotBlank()) {
                Text(
                    text = detail,
                    style = MaterialTheme.typography.labelSmall,
                    color = cs.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Text(
            text = stringResource(
                if (passed) {
                    UiComponentsR.string.automation_rule_dry_run_check_pass
                } else {
                    UiComponentsR.string.automation_rule_dry_run_check_fail
                },
            ),
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.SemiBold,
            color = tint,
        )
    }
}
