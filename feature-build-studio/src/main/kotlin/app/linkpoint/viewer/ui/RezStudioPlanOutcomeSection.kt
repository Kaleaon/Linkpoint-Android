package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.linkpoint.core.scene.StudioBuildConflictResolution
import app.linkpoint.core.scene.StudioPlanRezOutcome
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.AdaptiveActionButtonGroup
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.viewerPluralStringResource
import app.linkpoint.viewer.ui.components.viewerStringResource
import app.linkpoint.feature.buildstudio.R as BuildStudioR

/**
 * The studio-plan rez outcome section, extracted verbatim from
 * RezStudioPlanWizardDialog.kt so that file stays within the 2000-line
 * file-size ceiling. Same package; callers unchanged.
 */
@Composable
internal fun RezStudioPlanOutcomeSection(
    outcome: StudioPlanRezOutcome,
    hasResumableSession: Boolean = false,
    savedPrimCount: Int = 0,
    onResolveConflict: (StudioBuildConflictResolution) -> Unit = {},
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
                val primaryMsg = if (outcome.updatedCount > 0 || outcome.skippedCount > 0) {
                    val totalSynced = outcome.rezzedCount + outcome.updatedCount + outcome.skippedCount
                    viewerPluralStringResource(
                        "world_build_rez_studio_plan_reconciled_summary",
                        "Synced %1\$d prim (%2\$d updated, %3\$d skipped).",
                        "Synced %1\$d prims (%2\$d updated, %3\$d skipped).",
                        totalSynced,
                        totalSynced,
                        outcome.updatedCount,
                        outcome.skippedCount,
                    )
                } else if (outcome.linked) {
                    viewerPluralStringResource(
                        "world_build_rez_studio_plan_completed_linked",
                        "Rezzed and linked %1\$d prim.",
                        "Rezzed and linked %1\$d prims.",
                        outcome.rezzedCount,
                        outcome.rezzedCount,
                    )
                } else {
                    viewerPluralStringResource(
                        "world_build_rez_studio_plan_completed_unlinked",
                        "Rezzed %1\$d prim.",
                        "Rezzed %1\$d prims.",
                        outcome.rezzedCount,
                        outcome.rezzedCount,
                    )
                }
                ThemedInlineStatusBanner(
                    message = primaryMsg,
                    tone = if (outcome.hasWarnings) StatusBadgeTone.WARNING else StatusBadgeTone.POSITIVE,
                    modifier = Modifier.testTag("rez_studio_plan_outcome_banner"),
                )
                if (outcome.hasLinksetWarnings) {
                    val warningParts = ArrayList<String>(3)
                    if (outcome.unconfirmedLinksetCount > 0) {
                        warningParts += viewerPluralStringResource(
                            "world_build_rez_studio_plan_warning_unconfirmed_linksets",
                            "%1\$d linkset was not confirmed linked by the simulator.",
                            "%1\$d linksets were not confirmed linked by the simulator.",
                            outcome.unconfirmedLinksetCount,
                            outcome.unconfirmedLinksetCount,
                        )
                    }
                    if (outcome.skippedLinksetCount > 0) {
                        warningParts += viewerPluralStringResource(
                            "world_build_rez_studio_plan_warning_skipped_linksets",
                            "%1\$d linkset was skipped because a prim is still linked to another root.",
                            "%1\$d linksets were skipped because a prim is still linked to another root.",
                            outcome.skippedLinksetCount,
                            outcome.skippedLinksetCount,
                        )
                    }
                    if (outcome.unconfirmedDelinkCount > 0) {
                        warningParts += viewerPluralStringResource(
                            "world_build_rez_studio_plan_warning_unconfirmed_delinks",
                            "%1\$d prim could not be confirmed delinked.",
                            "%1\$d prims could not be confirmed delinked.",
                            outcome.unconfirmedDelinkCount,
                            outcome.unconfirmedDelinkCount,
                        )
                    }
                    ThemedInlineStatusBanner(
                        message = warningParts.joinToString(" "),
                        tone = StatusBadgeTone.WARNING,
                        modifier = Modifier.testTag("rez_studio_plan_outcome_linkset_warning_banner"),
                    )
                }
                if (outcome.hasMaterialOrMediaWarnings) {
                    val warningParts = ArrayList<String>(3)
                    if (outcome.failedMaterialPrimCount > 0) {
                        warningParts += viewerPluralStringResource(
                            "world_build_rez_studio_plan_warning_failed_materials",
                            "Material updates failed on %1\$d prim.",
                            "Material updates failed on %1\$d prims.",
                            outcome.failedMaterialPrimCount,
                            outcome.failedMaterialPrimCount,
                        )
                    }
                    if (outcome.failedMediaPrimCount > 0) {
                        warningParts += viewerPluralStringResource(
                            "world_build_rez_studio_plan_warning_failed_media",
                            "Media updates failed on %1\$d prim.",
                            "Media updates failed on %1\$d prims.",
                            outcome.failedMediaPrimCount,
                            outcome.failedMediaPrimCount,
                        )
                    }
                    warningParts += stringResource(BuildStudioR.string.world_build_rez_studio_plan_warning_retry_reconcile)
                    ThemedInlineStatusBanner(
                        message = warningParts.joinToString(" "),
                        tone = StatusBadgeTone.WARNING,
                        modifier = Modifier.testTag("rez_studio_plan_outcome_material_media_warning_banner"),
                    )
                }
                if (outcome.hasFlagFinalizationWarnings) {
                    val warningParts = ArrayList<String>(2)
                    warningParts += viewerPluralStringResource(
                        "world_build_rez_studio_plan_warning_skipped_flag_finalizations",
                        "Physics/temporary flags were skipped on %1\$d prim.",
                        "Physics/temporary flags were skipped on %1\$d prims.",
                        outcome.skippedFlagFinalizationCount,
                        outcome.skippedFlagFinalizationCount,
                    )
                    warningParts += viewerStringResource(
                        "world_build_rez_studio_plan_warning_retry_reconcile",
                        "Run reconcile again to retry unfinished updates.",
                    )
                    ThemedInlineStatusBanner(
                        message = warningParts.joinToString(" "),
                        tone = StatusBadgeTone.WARNING,
                        modifier = Modifier.testTag("rez_studio_plan_outcome_flag_warning_banner"),
                    )
                }
                if (outcome.deletedCount > 0) {
                    ThemedInlineStatusBanner(
                        message = viewerPluralStringResource(
                            "world_build_rez_studio_plan_completed_deleted",
                            "Deleted %1\$d removed prim in-world.",
                            "Deleted %1\$d removed prims in-world.",
                            outcome.deletedCount,
                            outcome.deletedCount,
                        ),
                        tone = StatusBadgeTone.PRIMARY,
                        modifier = Modifier.testTag("rez_studio_plan_outcome_deleted_banner"),
                    )
                }
                if (outcome.untrackedCount > 0) {
                    ThemedInlineStatusBanner(
                        message = viewerPluralStringResource(
                            "world_build_rez_studio_plan_completed_untracked",
                            "Untracked %1\$d removed prim from the sync manifest.",
                            "Untracked %1\$d removed prims from the sync manifest.",
                            outcome.untrackedCount,
                            outcome.untrackedCount,
                        ),
                        tone = StatusBadgeTone.PRIMARY,
                        modifier = Modifier.testTag("rez_studio_plan_outcome_untracked_banner"),
                    )
                }
                if (outcome.uploadedTexturesCount > 0) {
                    ThemedInlineStatusBanner(
                        message = viewerPluralStringResource(
                            "world_build_rez_studio_plan_completed_textures",
                            "Uploaded %1\$d local texture.",
                            "Uploaded %1\$d local textures.",
                            outcome.uploadedTexturesCount,
                            outcome.uploadedTexturesCount,
                        ),
                        tone = StatusBadgeTone.PRIMARY,
                    )
                }
            }

            is StudioPlanRezOutcome.ConflictDetected -> {
                val conflictCount = outcome.conflicts.size
                ThemedInlineStatusBanner(
                    message = viewerPluralStringResource(
                        "world_build_rez_studio_plan_conflict_summary",
                        "%1\$d prim was edited in-world since the last sync. Choose how to proceed.",
                        "%1\$d prims were edited in-world since the last sync. Choose how to proceed.",
                        conflictCount,
                        conflictCount,
                    ),
                    tone = StatusBadgeTone.WARNING,
                    modifier = Modifier.testTag("rez_studio_plan_outcome_banner"),
                )
                AdaptiveActionButtonGroup(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalSpacing = density.listSpacing,
                ) { itemModifier ->
                    ThemedButton(
                        onClick = { onResolveConflict(StudioBuildConflictResolution.SKIP_CONFLICTS) },
                        variant = ThemedButtonVariant.OUTLINED,
                        modifier = itemModifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("rez_studio_plan_conflict_skip_button"),
                    ) {
                        Text(stringResource(BuildStudioR.string.world_build_rez_studio_plan_conflict_skip_button))
                    }
                    ThemedButton(
                        onClick = { onResolveConflict(StudioBuildConflictResolution.OVERWRITE_REMOTE) },
                        variant = ThemedButtonVariant.PRIMARY,
                        modifier = itemModifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("rez_studio_plan_conflict_overwrite_button"),
                    ) {
                        Text(stringResource(BuildStudioR.string.world_build_rez_studio_plan_conflict_overwrite_button))
                    }
                }
            }

            is StudioPlanRezOutcome.Cancelled -> {
                val msg = if (hasResumableSession) {
                    val count = maxOf(savedPrimCount, outcome.rezzedCount)
                    viewerPluralStringResource(
                        "world_build_rez_studio_plan_cancelled_resumable_summary",
                        "Rezzing canceled. %1\$d prim saved. Tap Resume Rez to continue without duplicating prims or upload fees.",
                        "Rezzing canceled. %1\$d prims saved. Tap Resume Rez to continue without duplicating prims or upload fees.",
                        count,
                        count,
                    )
                } else {
                    viewerPluralStringResource(
                        "world_build_rez_studio_plan_cancelled_summary",
                        "Rezzing canceled. %1\$d prim was already rezzed in-world. Delete any partial prims in-world before retrying.",
                        "Rezzing canceled. %1\$d prims were already rezzed in-world. Delete any partial prims in-world before retrying.",
                        outcome.rezzedCount,
                        outcome.rezzedCount,
                    )
                }
                ThemedInlineStatusBanner(
                    message = msg,
                    tone = StatusBadgeTone.WARNING,
                    modifier = Modifier.testTag("rez_studio_plan_outcome_banner"),
                )
            }

            is StudioPlanRezOutcome.Interrupted -> {
                val msg = if (hasResumableSession) {
                    val count = maxOf(savedPrimCount, outcome.rezzedCount)
                    viewerPluralStringResource(
                        "world_build_rez_studio_plan_interrupted_resumable_summary",
                        "Connection lost (%2\$s). %1\$d prim saved. Reconnect and tap Resume Rez to continue without duplicating prims or upload fees.",
                        "Connection lost (%2\$s). %1\$d prims saved. Reconnect and tap Resume Rez to continue without duplicating prims or upload fees.",
                        count,
                        count,
                        outcome.formatLocalized(),
                    )
                } else {
                    viewerPluralStringResource(
                        "world_build_rez_studio_plan_interrupted_summary",
                        "Connection lost (%2\$s). %1\$d prim was already rezzed in-world. Delete any partial prims in-world before retrying.",
                        "Connection lost (%2\$s). %1\$d prims were already rezzed in-world. Delete any partial prims in-world before retrying.",
                        outcome.rezzedCount,
                        outcome.rezzedCount,
                        outcome.formatLocalized(),
                    )
                }
                ThemedInlineStatusBanner(
                    message = msg,
                    tone = StatusBadgeTone.ERROR,
                    modifier = Modifier.testTag("rez_studio_plan_outcome_banner"),
                )
            }

            is StudioPlanRezOutcome.Blocked -> {
                val firstBlocker = outcome.preflight.blockers.firstOrNull()
                val msg = if (firstBlocker != null) {
                    preflightBlockerMessage(firstBlocker)
                } else {
                    stringResource(BuildStudioR.string.world_build_rez_studio_plan_blocker_create_denied)
                }
                ThemedInlineStatusBanner(
                    message = msg,
                    tone = StatusBadgeTone.ERROR,
                    modifier = Modifier.testTag("rez_studio_plan_outcome_banner"),
                )
            }

            is StudioPlanRezOutcome.Failed -> {
                val msg = if (hasResumableSession) {
                    val count = maxOf(savedPrimCount, outcome.rezzedCount)
                    viewerPluralStringResource(
                        "world_build_rez_studio_plan_failed_resumable_summary",
                        "Rez failed (%2\$s). %1\$d prim saved. Tap Resume Rez to continue without duplicating prims or upload fees.",
                        "Rez failed (%2\$s). %1\$d prims saved. Tap Resume Rez to continue without duplicating prims or upload fees.",
                        count,
                        count,
                        outcome.formatLocalized(),
                    )
                } else {
                    viewerPluralStringResource(
                        "world_build_rez_studio_plan_failed_summary",
                        "Rez failed (%2\$s). %1\$d prim was already rezzed in-world.",
                        "Rez failed (%2\$s). %1\$d prims were already rezzed in-world.",
                        outcome.rezzedCount,
                        outcome.rezzedCount,
                        outcome.formatLocalized(),
                    )
                }
                ThemedInlineStatusBanner(
                    message = msg,
                    tone = StatusBadgeTone.ERROR,
                    modifier = Modifier.testTag("rez_studio_plan_outcome_banner"),
                )
            }
        }
    }
}
