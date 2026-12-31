package app.linkpoint.viewer.ui.crystal

import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.AccountMaturityState
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.MaturityRating
import app.linkpoint.core.model.TeleportHistoryEntry
import app.linkpoint.core.model.TeleportMessages
import app.linkpoint.core.model.TeleportPhase
import app.linkpoint.core.model.TeleportPresentationMode
import app.linkpoint.core.model.TeleportSessionState
import app.linkpoint.core.net.MapBlockInfo
import app.linkpoint.viewer.LocalizedContextProvider
import app.linkpoint.viewer.theme.ChromeProfile
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalHighContrastEnabled
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LocalLinkpointMotion
import app.linkpoint.viewer.theme.MotionProfile
import app.linkpoint.viewer.theme.MotionResolver
import app.linkpoint.viewer.theme.ResolvedMotionTokens
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.theme.hudOverlayBorderColor
import app.linkpoint.viewer.theme.hudOverlaySurface
import app.linkpoint.viewer.theme.themedSurfaceTint
import app.linkpoint.viewer.ui.components.AccessibleControlsDefaults
import app.linkpoint.viewer.ui.components.SearchableTeleportHistoryDropdown
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.ThemedLinearTrack
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.TransitionPoliteAnnouncer
import app.linkpoint.viewer.ui.components.isCompactActionBarSpace
import app.linkpoint.viewer.ui.components.linkpointAssertiveAlert
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.viewer.ui.components.rememberReducedMotionEnabled
import app.linkpoint.viewer.ui.formatLocalized
import app.linkpoint.viewer.ui.runConnectedSessionAction
import app.linkpoint.viewer.ui.safeTopBarPadding
import app.linkpoint.viewer.uicomponents.R as UiComponentsR
import app.linkpoint.viewer.uistate.R as UiStateR

data class TeleportMilestone(
    val key: String,
    @StringRes val labelRes: Int,
    val minPercent: Int,
    val icon: ImageVector,
)

val TELEPORT_MILESTONES = listOf(
    TeleportMilestone("initiating", UiComponentsR.string.teleport_milestone_resolve, 15, LinkpointIcons.World.LocationPlace),
    TeleportMilestone("contacting", UiComponentsR.string.teleport_milestone_contact, 40, LinkpointIcons.Media.AudioStream),
    TeleportMilestone("preparing", UiComponentsR.string.teleport_milestone_prepare, 65, LinkpointIcons.Inventory.Notecard),
    TeleportMilestone("arriving", UiComponentsR.string.teleport_milestone_arrive, 90, LinkpointIcons.World.Compass),
)

@StringRes
private fun teleportMaturityLabelResId(rating: MaturityRating): Int = when (rating) {
    MaturityRating.GENERAL -> UiComponentsR.string.settings_maturity_option_general
    MaturityRating.MODERATE -> UiComponentsR.string.settings_maturity_option_moderate
    MaturityRating.ADULT -> UiComponentsR.string.settings_maturity_option_adult
}

@StringRes
fun teleportFailureReasonResId(reasonCode: String?): Int? = when (reasonCode) {
    TeleportMessages.CODE_NO_HOST -> UiComponentsR.string.teleport_error_no_host
    TeleportMessages.CODE_INVALID_TELEPORT -> UiComponentsR.string.teleport_error_invalid_tport
    TeleportMessages.CODE_LANDMARK_NOT_FOUND -> UiComponentsR.string.teleport_error_landmark_not_found
    TeleportMessages.CODE_REGION_FULL -> UiComponentsR.string.teleport_error_region_full
    TeleportMessages.CODE_PARCEL_FULL -> UiComponentsR.string.teleport_error_parcel_full
    TeleportMessages.CODE_REGION_RESTARTING -> UiComponentsR.string.teleport_error_region_restarting
    TeleportMessages.CODE_ACCESS_DENIED -> UiComponentsR.string.teleport_error_access_denied
    TeleportMessages.CODE_BLOCKED -> UiComponentsR.string.teleport_error_access_denied
    TeleportMessages.CODE_MATURITY_RESTRICTED -> UiComponentsR.string.teleport_error_maturity_restricted
    TeleportMessages.CODE_PAYMENT_INFO_REQUIRED -> UiComponentsR.string.teleport_error_payment_info_required
    TeleportMessages.CODE_IN_PROGRESS -> UiComponentsR.string.teleport_error_in_progress
    TeleportMessages.CODE_CANCELLED -> UiComponentsR.string.teleport_error_cancelled
    TeleportMessages.CODE_NO_RESPONSE -> UiComponentsR.string.teleport_error_no_response
    TeleportMessages.CODE_COULDNT_START -> UiComponentsR.string.teleport_error_couldnt_start
    TeleportMessages.CODE_TOO_MANY_REQUESTS -> UiComponentsR.string.teleport_error_too_many_requests
    TeleportMessages.CODE_NO_HOME -> UiComponentsR.string.teleport_error_no_home
    TeleportMessages.CODE_CANNOT_TELEPORT_SITTING -> UiComponentsR.string.teleport_error_sitting
    else -> null
}

fun localizedTeleportFailureNotice(
    context: Context,
    reasonCode: String?,
    fallbackText: String,
): String {
    val reasonRes = teleportFailureReasonResId(reasonCode) ?: return fallbackText
    return context.getString(UiComponentsR.string.teleport_failed_with_reason, context.getString(reasonRes))
}

object TeleportBannerTransitionDefaults {
    const val ENTER_FADE_DURATION_MS = 200
    const val EXIT_FADE_DURATION_MS = 260

    fun shouldShowBanner(
        state: TeleportSessionState?,
        suppressErrorBanner: Boolean = false,
    ): Boolean {
        if (state == null) return false
        if (suppressErrorBanner && state.phase == TeleportPhase.FAILED) return false
        return state.presentationMode != TeleportPresentationMode.SILENT_LOCAL ||
            state.phase == TeleportPhase.FAILED
    }

    fun silentLocalAnnouncement(context: Context, state: TeleportSessionState?): String? = silentLocalAnnouncement(
        state,
        currentRegion = context.getString(UiComponentsR.string.teleport_current_region),
    ) { resId, target -> context.getString(resId, target) }

    fun silentLocalAnnouncement(
        state: TeleportSessionState?,
        currentRegion: String,
        format: (Int, String) -> String,
    ): String? {
        if (state == null) return null
        if (state.presentationMode != TeleportPresentationMode.SILENT_LOCAL) return null
        if (state.phase == TeleportPhase.FAILED || state.phase == TeleportPhase.CANCELLED) return null
        val target = state.regionName?.takeIf { it.isNotBlank() }
            ?: state.destination.takeIf { it.isNotBlank() }
            ?: currentRegion
        return when (state.phase) {
            TeleportPhase.COMPLETED -> format(UiComponentsR.string.teleport_arrived_at, target)
            TeleportPhase.ARRIVING -> format(UiComponentsR.string.teleport_arriving_at, target)
            else -> state.statusText.ifBlank { format(UiComponentsR.string.teleport_within_region, target) }
        }
    }

    fun enterTransition(motion: ResolvedMotionTokens): EnterTransition = if (motion.isMotionCollapsed) {
        EnterTransition.None
    } else {
        slideInVertically(
            animationSpec = motion.settleSpec(),
            initialOffsetY = { fullHeight -> -fullHeight },
        ) + fadeIn(animationSpec = motion.fadeInSpec())
    }

    fun exitTransition(motion: ResolvedMotionTokens): ExitTransition = if (motion.isMotionCollapsed) {
        ExitTransition.None
    } else {
        fadeOut(animationSpec = motion.fadeOutSpec())
    }

    fun enterTransition(reducedMotion: Boolean): EnterTransition = enterTransition(
        MotionResolver.resolve(MotionProfile.STANDARD, reducedMotion = reducedMotion),
    )

    fun exitTransition(reducedMotion: Boolean): ExitTransition = exitTransition(
        MotionResolver.resolve(MotionProfile.STANDARD, reducedMotion = reducedMotion),
    )
}

/**
 * Lightweight, non-blocking top status banner for cross-region teleport transitions
 * (Aurora-Viewer fast-teleport model).
 *
 * - Same-region jumps (`TeleportPresentationMode.SILENT_LOCAL`) render nothing at all so the
 *   3D viewport stays uninterrupted with zero loading screen.
 * - Cross-region transfers (`TeleportPresentationMode.BANNER_REMOTE`) slide in cleanly from the
 *   top with the progress-driven [TeleportCrystalHero] without dimming or blocking interaction, and
 *   dissolve with a smooth fade-out once arrival completes or the banner is dismissed.
 */
@Composable
fun TeleportModalSheet(
    session: ViewerSession,
    modifier: Modifier = Modifier,
    recentLocations: List<TeleportHistoryEntry> = emptyList(),
    onSelectRecentLocation: ((TeleportHistoryEntry) -> Unit)? = null,
    onClearRecentHistory: (() -> Unit)? = null,
    onRaiseMaturityAndRetry: (() -> Unit)? = null,
    onOpenMaturitySettings: (() -> Unit)? = null,
    canSkipAndRetryLater: Boolean = false,
    onSkipAndRetryLater: (() -> Unit)? = null,
    suppressErrorBanner: Boolean = false,
    maxHeightDp: Dp = Dp.Unspecified,
) {
    val connectionState by session.state.collectAsStateWithLifecycle()
    val isConnected = connectionState == ConnectionState.CONNECTED
    val disconnectedMsg = stringResource(UiComponentsR.string.shell_reconnecting_action_unavailable)
    val teleportState by session.teleportSession.collectAsStateWithLifecycle()
    val accountMaturity by session.accountMaturity.collectAsStateWithLifecycle()
    val mapBlocks by session.mapBlocks.collectAsStateWithLifecycle()
    val mapBlocksFetchedAtMs by session.mapBlocksFetchedAtMs.collectAsStateWithLifecycle()
    val shouldShow = TeleportBannerTransitionDefaults.shouldShowBanner(
        state = teleportState,
        suppressErrorBanner = suppressErrorBanner,
    )
    var lastTeleport by remember { mutableStateOf<TeleportSessionState?>(null) }
    if (shouldShow && teleportState != null) {
        lastTeleport = teleportState
    }
    val lastTeleportAttemptId = lastTeleport?.attemptId
    var disconnectedFeedback by remember(lastTeleportAttemptId, isConnected) { mutableStateOf<String?>(null) }

    val reducedMotion = rememberReducedMotionEnabled()
    val themeMotion = LocalLinkpointMotion.current
    val effectiveMotion = if (reducedMotion && !themeMotion.isMotionCollapsed) {
        themeMotion.collapsed()
    } else {
        themeMotion
    }
    val announcementContext = LocalizedContextProvider.wrap(LocalContext.current)
    val silentLocalAnnouncement = TeleportBannerTransitionDefaults.silentLocalAnnouncement(announcementContext, teleportState).orEmpty()

    TransitionPoliteAnnouncer(
        announcement = silentLocalAnnouncement,
        modifier = Modifier.testTag("teleport_silent_local_announcement"),
    )

    AnimatedVisibility(
        visible = shouldShow,
        enter = TeleportBannerTransitionDefaults.enterTransition(effectiveMotion),
        exit = TeleportBannerTransitionDefaults.exitTransition(effectiveMotion),
        label = "teleport_banner_visibility",
        modifier = modifier.fillMaxWidth(),
    ) {
        val activeTeleport = lastTeleport ?: return@AnimatedVisibility
        val handleSelectRecentLocation: (TeleportHistoryEntry) -> Unit = { entry ->
            if (onSelectRecentLocation != null) {
                onSelectRecentLocation(entry)
            } else {
                val _ = runConnectedSessionAction(
                    session = session,
                    disconnectedMessage = disconnectedMsg,
                    onDisconnected = { disconnectedFeedback = it },
                ) {
                    val _ = session.teleportToHistoryEntry(entry)
                }
            }
        }
        TeleportModalSheetContent(
            teleport = activeTeleport,
            onRetry = { session.retryTeleport() },
            onRetryHome = {
                val _ = runConnectedSessionAction(
                    session = session,
                    disconnectedMessage = disconnectedMsg,
                    onDisconnected = { disconnectedFeedback = it },
                ) {
                    session.teleportHome()
                }
            },
            onCancel = { session.cancelTeleportSession() },
            onCancelAutoRetry = { session.cancelTeleportAutoRetry() },
            canSkipAndRetryLater = canSkipAndRetryLater,
            onSkipAndRetryLater = onSkipAndRetryLater,
            recentLocations = recentLocations,
            onSelectRecentLocation = handleSelectRecentLocation,
            onClearRecentHistory = onClearRecentHistory,
            mapBlocks = mapBlocks,
            mapBlocksFetchedAtMs = mapBlocksFetchedAtMs,
            reducedMotion = reducedMotion,
            accountMaturity = accountMaturity,
            onRaiseMaturityAndRetry = onRaiseMaturityAndRetry,
            onOpenMaturitySettings = onOpenMaturitySettings,
            isConnected = isConnected,
            disconnectedNotice = if (!isConnected) disconnectedMsg else disconnectedFeedback,
            maxHeightDp = maxHeightDp,
        )
    }
}

@Composable
fun TeleportModalSheetContent(
    teleport: TeleportSessionState,
    onRetry: () -> Unit,
    onRetryHome: () -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
    recentLocations: List<TeleportHistoryEntry> = emptyList(),
    onSelectRecentLocation: (TeleportHistoryEntry) -> Unit = {},
    onClearRecentHistory: (() -> Unit)? = null,
    mapBlocks: Map<Pair<Int, Int>, MapBlockInfo> = emptyMap(),
    mapBlocksFetchedAtMs: Long = 0L,
    reducedMotion: Boolean = false,
    accountMaturity: AccountMaturityState = AccountMaturityState(),
    onRaiseMaturityAndRetry: (() -> Unit)? = null,
    onOpenMaturitySettings: (() -> Unit)? = null,
    onCancelAutoRetry: (() -> Unit)? = null,
    canSkipAndRetryLater: Boolean = false,
    onSkipAndRetryLater: (() -> Unit)? = null,
    isConnected: Boolean = true,
    disconnectedNotice: String? = null,
    maxHeightDp: Dp = Dp.Unspecified,
) {
    val isFailed = teleport.phase == TeleportPhase.FAILED
    val localizedFailureReason = if (isFailed) {
        teleportFailureReasonResId(teleport.reasonCode)?.let { stringResource(it) }
    } else {
        null
    }
    val statusDisplayText = if (localizedFailureReason != null) {
        stringResource(UiComponentsR.string.teleport_failed_with_reason, localizedFailureReason)
    } else {
        teleport.statusText.ifBlank {
            if (isFailed) stringResource(UiComponentsR.string.teleport_transfer_failed) else stringResource(UiComponentsR.string.teleport_connecting_destination)
        }
    }
    val failureAnnouncement = localizedFailureReason ?: teleport.error ?: teleport.statusText
    val percent = teleport.stepPercent.coerceIn(0, 100)
    var historyExpanded by rememberSaveable(teleport.attemptId) { mutableStateOf(false) }
    val themeMotion = LocalLinkpointMotion.current
    val effectiveMotion = if (reducedMotion && !themeMotion.isMotionCollapsed) {
        themeMotion.collapsed()
    } else {
        themeMotion
    }
    val animatedProgress by animateFloatAsState(
        targetValue = (percent / 100f).coerceIn(0f, 1f),
        animationSpec = effectiveMotion.reflowSpec(),
        label = "teleportBannerProgress",
    )
    val cs = MaterialTheme.colorScheme
    val errColor = cs.error

    Box(
        modifier = modifier
            .fillMaxWidth()
            .then(
                if (maxHeightDp != Dp.Unspecified) {
                    Modifier.heightIn(max = maxHeightDp)
                } else {
                    Modifier
                },
            )
            .safeTopBarPadding()
            .padding(horizontal = LocalLinkpointDensity.current.screenPadding, vertical = LocalLinkpointDensity.current.menuItemVerticalPadding),
        contentAlignment = Alignment.TopCenter,
    ) {
        val look = LocalLinkpointLook.current
        val failedPaneTitle = stringResource(UiComponentsR.string.world_map_teleport_failed)
        val progressPaneTitle = stringResource(UiComponentsR.string.teleport_progress_cd)
        val bannerContainerColor = if (isFailed) {
            cs.errorContainer.copy(alpha = look.hudBannerSurfaceAlpha)
        } else {
            cs.hudOverlaySurface(look)
        }
        ThemedSurface(
            modifier = Modifier
                .widthIn(max = 520.dp)
                .fillMaxWidth()
                .semantics { paneTitle = if (isFailed) failedPaneTitle else progressPaneTitle }
                .testTag("teleport_status_banner"),
            role = ThemedSurfaceRole.VIEWPORT_OVERLAY,
            shape = LocalLinkpointLook.current.cardShape,
            containerColor = bannerContainerColor,
            contentColor = if (isFailed) cs.onErrorContainer else cs.onSurface,
            border = look.borderStroke(
                color = if (isFailed) {
                    errColor
                } else {
                    cs.hudOverlayBorderColor(
                        look = look,
                        baseColor = cs.primary,
                        minAlpha = look.hudBannerBorderAlpha,
                        surfaceBackground = bannerContainerColor,
                    )
                },
            ),
        ) {
            val contentCs = MaterialTheme.colorScheme
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = LocalLinkpointDensity.current.menuItemHorizontalPadding, vertical = LocalLinkpointDensity.current.rowVerticalPadding),
            ) {
                val effectiveFontScale = currentEffectiveFontScale()
                BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                    val stackHeaderActions = isCompactActionBarSpace(
                        maxWidth = maxWidth,
                        fontScale = effectiveFontScale,
                        compactWidthThreshold = 360.dp,
                        compactFontScaleThreshold = 1.5f,
                    )
                    val headerLeading: @Composable RowScope.() -> Unit = {
                        val heroBadgeContainerColor = if (isFailed) {
                            contentCs.themedSurfaceTint(
                                tint = errColor,
                                alpha = 0.14f,
                                opaqueFallback = contentCs.errorContainer,
                            )
                        } else {
                            contentCs.surfaceContainerHighest.copy(alpha = look.hudBannerSurfaceAlpha)
                        }
                        ThemedSurface(
                            role = ThemedSurfaceRole.VIEWPORT_OVERLAY,
                            shape = LocalLinkpointLook.current.tileShape,
                            containerColor = heroBadgeContainerColor,
                            border = look.borderStroke(
                                color = contentCs.hudOverlayBorderColor(
                                    look = look,
                                    baseColor = if (isFailed) errColor else contentCs.primary,
                                    minAlpha = look.hudBannerBorderAlpha,
                                    surfaceBackground = heroBadgeContainerColor,
                                ),
                            ),
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(40.dp)
                                    .padding(2.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                TeleportCrystalHero(
                                    stepPercent = percent.toFloat(),
                                    phase = teleport.phase,
                                    size = 36.dp,
                                    contentDescription = null,
                                    modifier = Modifier.testTag("teleport_banner_crystal_hero"),
                                )
                            }
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            val destLabel = teleport.regionName
                                ?: teleport.destination.ifBlank { stringResource(UiComponentsR.string.world_teleport_destination_fallback) }
                            Text(
                                text = if (isFailed) {
                                    stringResource(UiComponentsR.string.world_teleport_failed_destination, destLabel)
                                } else {
                                    stringResource(UiComponentsR.string.world_teleporting_to_destination, destLabel)
                                },
                                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = statusDisplayText,
                                style = MaterialTheme.typography.bodySmall.copy(
                                    color = if (isFailed) contentCs.onErrorContainer else contentCs.onSurfaceVariant,
                                ),
                                maxLines = 4,
                                overflow = TextOverflow.Ellipsis,
                                modifier = if (isFailed) {
                                    Modifier.linkpointAssertiveAlert(
                                        announcement = failureAnnouncement,
                                        mergeDescendants = false,
                                    )
                                } else {
                                    Modifier.linkpointPoliteStatus()
                                },
                            )
                        }
                    }
                    val headerActions: @Composable () -> Unit = {
                        if (!isFailed) {
                            Text(
                                text = "$percent%",
                                style = MaterialTheme.typography.labelMedium.copy(
                                    fontWeight = FontWeight.Bold,
                                    color = contentCs.primary,
                                ),
                            )
                        }
                        ThemedIconButton(
                            onClick = { historyExpanded = !historyExpanded },
                            colors = IconButtonDefaults.iconButtonColors(
                                contentColor = if (historyExpanded) {
                                    contentCs.primary
                                } else if (isFailed) {
                                    contentCs.onErrorContainer
                                } else {
                                    contentCs.onSurfaceVariant
                                },
                            ),
                            modifier = Modifier
                                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                .minimumInteractiveComponentSize()
                                .testTag("teleport_banner_history_toggle"),
                        ) {
                            Icon(
                                imageVector = LinkpointIcons.Nav.History,
                                contentDescription = if (historyExpanded) {
                                    stringResource(UiComponentsR.string.world_teleport_history_hide_cd)
                                } else {
                                    stringResource(UiComponentsR.string.world_teleport_history_search_cd)
                                },
                                modifier = Modifier.size(20.dp),
                            )
                        }
                        ThemedButton(
                            onClick = onCancel,
                            modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp),
                            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 4.dp),
                            variant = ThemedButtonVariant.TEXT,
                        ) {
                            Text(
                                text = if (isFailed) {
                                    stringResource(UiComponentsR.string.shell_notification_center_dismiss)
                                } else {
                                    stringResource(UiComponentsR.string.action_cancel)
                                },
                                style = MaterialTheme.typography.labelMedium,
                            )
                        }
                    }

                    if (stackHeaderActions) {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(look.densityTokens.compactSpacing),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(look.densityTokens.listSpacing),
                                content = headerLeading,
                            )
                            ThemedFlowActionRow(
                                horizontalSpacing = look.densityTokens.listSpacing,
                                verticalSpacing = look.densityTokens.compactSpacing,
                                itemVerticalAlignment = Alignment.CenterVertically,
                            ) {
                                headerActions()
                            }
                        }
                    } else {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(look.densityTokens.listSpacing),
                        ) {
                            headerLeading()
                            headerActions()
                        }
                    }
                }

                Spacer(Modifier.height(6.dp))

                // Compact determinate progress bar
                ThemedLinearTrack(
                    progress = animatedProgress,
                    fillColor = if (isFailed) errColor else contentCs.primary,
                    height = 6.dp,
                    contentDescription = stringResource(UiComponentsR.string.teleport_progress_cd),
                )

                // Compact milestone chips row (Resolve · Contact · Prepare · Arrive)
                if (!isFailed) {
                    Spacer(Modifier.height(6.dp))
                    val milestoneThresholds = TELEPORT_MILESTONES.map { it.minPercent }
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                    ) {
                        TELEPORT_MILESTONES.forEachIndexed { index, stage ->
                            val stageLabel = stringResource(stage.labelRes)
                            val reached = percent >= stage.minPercent
                            val milestoneState = stringResource(
                                AccessibleControlsDefaults.resolveTeleportMilestoneState(
                                    milestoneIndex = index,
                                    milestoneThresholds = milestoneThresholds,
                                    percent = percent,
                                    isFailed = false,
                                ).labelRes,
                            )
                            val milestoneColors = AccessibleControlsDefaults.resolveTeleportMilestoneColors(
                                reached = reached,
                                isFailed = false,
                                surface = contentCs.surface,
                                surfaceVariant = contentCs.surfaceVariant,
                                onSurface = contentCs.onSurface,
                                onSurfaceVariant = contentCs.onSurfaceVariant,
                                primary = contentCs.primary,
                                error = errColor,
                                outlineVariant = contentCs.outlineVariant,
                                brutalist = look.chromeProfile == ChromeProfile.BRUTALIST,
                                highContrast = LocalHighContrastEnabled.current || look.highContrast,
                            )
                            Row(
                                modifier = Modifier
                                    .semantics(
                                        mergeDescendants = true,
                                        properties = AccessibleControlsDefaults.buildMilestoneSemantics(
                                            label = stageLabel,
                                            state = milestoneState,
                                            description = stringResource(UiComponentsR.string.world_slider_milestone_cd, stageLabel),
                                        ),
                                    ),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                            ) {
                                Icon(
                                    imageVector = stage.icon,
                                    contentDescription = null,
                                    tint = milestoneColors.iconTint,
                                    modifier = Modifier.size(14.dp),
                                )
                                Text(
                                    text = stageLabel,
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        fontWeight = if (reached) FontWeight.SemiBold else FontWeight.Normal,
                                        color = milestoneColors.textTint,
                                    ),
                                    textAlign = TextAlign.Start,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.clearAndSetSemantics {},
                                )
                            }
                        }
                    }
                } else {
                    val isMaturityRestricted = teleport.reasonCode == TeleportMessages.CODE_MATURITY_RESTRICTED
                    val errorMessage = teleport.error
                    if (!errorMessage.isNullOrBlank() && errorMessage != teleport.statusText) {
                        Spacer(Modifier.height(6.dp))
                        ThemedInlineStatusBanner(
                            message = errorMessage,
                            tone = StatusBadgeTone.ERROR,
                            textStyle = MaterialTheme.typography.bodySmall,
                            liveRegionMode = null,
                            modifier = Modifier.testTag("teleport_error_message"),
                        )
                    }
                    val currentRating = accountMaturity.current
                    if (isMaturityRestricted && currentRating != null) {
                        val currentLabel = stringResource(teleportMaturityLabelResId(currentRating))
                        val maxLabel = accountMaturity.maxAllowed?.let {
                            stringResource(teleportMaturityLabelResId(it))
                        }
                        Spacer(Modifier.height(6.dp))
                        ThemedInlineStatusBanner(
                            message = if (maxLabel != null) {
                                stringResource(
                                    UiComponentsR.string.teleport_maturity_account_summary,
                                    currentLabel,
                                    maxLabel,
                                )
                            } else {
                                stringResource(
                                    UiComponentsR.string.teleport_maturity_account_current_only,
                                    currentLabel,
                                )
                            },
                            tone = StatusBadgeTone.ERROR,
                            textStyle = MaterialTheme.typography.bodySmall,
                            liveRegionMode = null,
                            modifier = Modifier.testTag("teleport_maturity_account_summary"),
                        )
                    }
                    val maturityErrorReason = accountMaturity.lastErrorReason
                    if (isMaturityRestricted && maturityErrorReason != null) {
                        Spacer(Modifier.height(4.dp))
                        ThemedInlineStatusBanner(
                            message = maturityErrorReason.formatLocalized(),
                            tone = StatusBadgeTone.ERROR,
                            textStyle = MaterialTheme.typography.bodySmall,
                            liveRegionMode = null,
                            modifier = Modifier.testTag("teleport_maturity_update_error"),
                        )
                    }
                    val autoRetry = teleport.autoRetry
                    if (autoRetry != null) {
                        Spacer(Modifier.height(6.dp))
                        ThemedInlineStatusBanner(
                            message = stringResource(
                                UiComponentsR.string.teleport_auto_retry_countdown,
                                autoRetry.remainingSeconds,
                                autoRetry.attempt,
                                autoRetry.maxAttempts,
                            ),
                            tone = StatusBadgeTone.ERROR,
                            textStyle = MaterialTheme.typography.labelMedium.copy(
                                fontWeight = FontWeight.SemiBold,
                            ),
                            liveRegionMode = LiveRegionMode.Polite,
                            modifier = Modifier.testTag("teleport_auto_retry_countdown"),
                        )
                    }
                    if (!disconnectedNotice.isNullOrBlank()) {
                        Spacer(Modifier.height(6.dp))
                        ThemedInlineStatusBanner(
                            message = disconnectedNotice,
                            tone = StatusBadgeTone.ERROR,
                            textStyle = MaterialTheme.typography.bodySmall,
                            liveRegionMode = LiveRegionMode.Polite,
                            modifier = Modifier.testTag("teleport_banner_disconnected_notice"),
                        )
                    }
                    Spacer(Modifier.height(LocalLinkpointDensity.current.itemSpacing))
                    ThemedFlowActionRow(
                        horizontalSpacing = 8.dp,
                        verticalSpacing = 8.dp,
                    ) {
                        if (autoRetry != null && onCancelAutoRetry != null) {
                            ThemedButton(
                                onClick = onCancelAutoRetry,
                                modifier = Modifier
                                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                    .testTag("teleport_auto_retry_cancel"),
                                variant = ThemedButtonVariant.OUTLINED,
                            ) {
                                Text(
                                    text = stringResource(UiComponentsR.string.teleport_auto_retry_cancel),
                                    fontWeight = FontWeight.SemiBold,
                                )
                            }
                        }
                        if (canSkipAndRetryLater && onSkipAndRetryLater != null) {
                            ThemedButton(
                                onClick = onSkipAndRetryLater,
                                modifier = Modifier
                                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                    .testTag("teleport_skip_and_retry_later"),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = contentCs.secondary,
                                    contentColor = contentCs.onSecondary,
                                ),
                            ) {
                                Text(
                                    text = stringResource(UiComponentsR.string.teleport_skip_and_retry_later),
                                    fontWeight = FontWeight.SemiBold,
                                )
                            }
                        }
                        if (isMaturityRestricted) {
                            if (accountMaturity.canRaise && onRaiseMaturityAndRetry != null) {
                                ThemedButton(
                                    onClick = onRaiseMaturityAndRetry,
                                    enabled = isConnected && !accountMaturity.updating,
                                    modifier = Modifier
                                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                        .testTag("teleport_maturity_raise_and_retry"),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = contentCs.primary,
                                        contentColor = contentCs.onPrimary,
                                    ),
                                ) {
                                    Text(
                                        text = stringResource(
                                            if (accountMaturity.updating) {
                                                UiComponentsR.string.teleport_maturity_raising
                                            } else {
                                                UiComponentsR.string.teleport_maturity_raise_and_retry
                                            },
                                        ),
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                }
                            }
                            if (onOpenMaturitySettings != null) {
                                ThemedButton(
                                    onClick = onOpenMaturitySettings,
                                    modifier = Modifier
                                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                        .testTag("teleport_maturity_settings"),
                                    variant = ThemedButtonVariant.OUTLINED,
                                ) {
                                    Text(
                                        text = stringResource(UiComponentsR.string.teleport_maturity_settings),
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                }
                            } else if (!accountMaturity.canRaise || onRaiseMaturityAndRetry == null) {
                                ThemedButton(
                                    onClick = onRetry,
                                    enabled = isConnected,
                                    modifier = Modifier
                                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                        .testTag("teleport_banner_retry_button"),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = contentCs.primary,
                                        contentColor = contentCs.onPrimary,
                                    ),
                                ) {
                                    Text(stringResource(UiComponentsR.string.shell_error_recovery_retry), fontWeight = FontWeight.SemiBold)
                                }
                            }
                        } else {
                            ThemedButton(
                                onClick = onRetry,
                                enabled = isConnected,
                                modifier = Modifier
                                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                    .testTag("teleport_banner_retry_button"),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = contentCs.primary,
                                    contentColor = contentCs.onPrimary,
                                ),
                            ) {
                                Text(stringResource(UiComponentsR.string.shell_error_recovery_retry), fontWeight = FontWeight.SemiBold)
                            }
                        }
                        ThemedButton(
                            onClick = onRetryHome,
                            enabled = isConnected,
                            modifier = Modifier
                                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                .testTag("teleport_banner_home_button"),
                            variant = ThemedButtonVariant.OUTLINED,
                        ) {
                            Text(stringResource(UiStateR.string.shell_login_home), fontWeight = FontWeight.SemiBold)
                        }
                    }
                }

                if (historyExpanded) {
                    Spacer(Modifier.height(LocalLinkpointDensity.current.itemSpacing))
                }
                SearchableTeleportHistoryDropdown(
                    entries = recentLocations,
                    onSelectEntry = { entry ->
                        historyExpanded = false
                        onSelectRecentLocation(entry)
                    },
                    expanded = historyExpanded,
                    onExpandedChange = { historyExpanded = it },
                    showTrigger = false,
                    onClearHistory = onClearRecentHistory,
                    panelTag = "teleport_banner_history_dropdown",
                    searchTag = "teleport_banner_history_search",
                    itemTagPrefix = "teleport_banner_history_item",
                    mapBlocks = mapBlocks,
                    mapBlocksFetchedAtMs = mapBlocksFetchedAtMs,
                )
            }
        }
    }
}
