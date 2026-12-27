package app.linkpoint.viewer.ui

import androidx.activity.compose.LocalActivity
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.exclude
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ViewSidebar
import androidx.compose.material.icons.filled.SwitchAccount
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.movableContentOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.login.Grid
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.ViewerNotice
import app.linkpoint.core.tools.PresenceStatus
import app.linkpoint.core.voice.VoiceSessionState
import app.linkpoint.viewer.PrivacyShieldPolicy
import app.linkpoint.viewer.PrivacyShieldState
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.SubViewEntry
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.layout.LpLayoutModel
import app.linkpoint.viewer.localizedLabel
import app.linkpoint.viewer.localizedShortLabel
import app.linkpoint.viewer.security.BiometricAuthResult
import app.linkpoint.viewer.security.BiometricGate
import app.linkpoint.viewer.security.BiometricGatePolicy
import app.linkpoint.viewer.security.GateDecision
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.ContainerTone
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalBackdropBlurController
import app.linkpoint.viewer.theme.LocalBackdropBlurEnabled
import app.linkpoint.viewer.theme.LocalFocusRingShape
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.SurfaceTreatment
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.theme.hudOverlaySurface
import app.linkpoint.viewer.theme.opaqueContainerColors
import app.linkpoint.viewer.ui.components.AdaptiveSheetArchetype
import app.linkpoint.viewer.ui.components.ArtDecoRuleHeaderDivider
import app.linkpoint.viewer.ui.components.ConfirmDestructiveDialog
import app.linkpoint.viewer.ui.components.HapticEffect
import app.linkpoint.viewer.ui.components.HingeSafeOverlayFrame
import app.linkpoint.viewer.ui.components.LcarsCodeBadge
import app.linkpoint.viewer.ui.components.LcarsElbowHeader
import app.linkpoint.viewer.ui.components.LinkpointLoadingLayout
import app.linkpoint.viewer.ui.components.LinkpointLoadingState
import app.linkpoint.viewer.ui.components.LinkpointSnackbarHost
import app.linkpoint.viewer.ui.components.LiquidGlassBackdropBlurHost
import app.linkpoint.viewer.ui.components.LocalHapticsEnabled
import app.linkpoint.viewer.ui.components.LocalLcarsRailHostedSubViewKey
import app.linkpoint.viewer.ui.components.LocalReduceMotionPreference
import app.linkpoint.viewer.ui.components.LocalSnackbarHostState
import app.linkpoint.viewer.ui.components.LocalUiAudioFeedback
import app.linkpoint.viewer.ui.components.LocalWorldInputController
import app.linkpoint.viewer.ui.components.MasterAudioMuteButton
import app.linkpoint.viewer.ui.components.OverflowMenuAction
import app.linkpoint.viewer.ui.components.ParcelAudioBar
import app.linkpoint.viewer.ui.components.ParcelAudioBarLogic
import app.linkpoint.viewer.ui.components.PredictiveBackDefaults
import app.linkpoint.viewer.ui.components.QuickReplyToastHost
import app.linkpoint.viewer.ui.components.SafeListItem
import app.linkpoint.viewer.ui.components.ThemedBottomSheet
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedDividerStyle
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedOverflowActionMenu
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedSegmentedSubViewBar
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import app.linkpoint.viewer.ui.components.ThemedVerticalDivider
import app.linkpoint.viewer.ui.components.UiInteractionSound
import app.linkpoint.viewer.ui.components.audioClickable
import app.linkpoint.viewer.ui.components.linkpointHeading
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.viewer.ui.components.liquidGlassBackdropBlur
import app.linkpoint.viewer.ui.components.rememberHapticPerformer
import app.linkpoint.viewer.ui.components.rememberLcarsWorldBadgeReservedWidth
import app.linkpoint.viewer.ui.components.rememberPredictiveBackPreviewState
import app.linkpoint.viewer.ui.components.rememberReducedMotionEnabled
import app.linkpoint.viewer.ui.components.rememberRetroBevelPolarity
import app.linkpoint.viewer.ui.components.rememberUiAudioPerformer
import app.linkpoint.viewer.ui.components.resolveChromeSurfaceBorder
import app.linkpoint.viewer.ui.components.resolveThemedDividerStyle
import app.linkpoint.viewer.ui.components.retroBevelChrome
import app.linkpoint.viewer.ui.components.roundedTactileBevel
import app.linkpoint.viewer.ui.components.themedBorder
import app.linkpoint.viewer.ui.components.usesRetroBevelChrome
import app.linkpoint.viewer.ui.components.usesSkeuomorphTactileBevel
import app.linkpoint.viewer.ui.crystal.TeleportModalSheet
import app.linkpoint.viewer.ui.crystal.localizedTeleportFailureNotice
import app.linkpoint.viewer.ui.logo.LinkpointLogo
import app.linkpoint.viewer.ui.logo.LinkpointLogoVariant
import app.linkpoint.viewer.update.UpdateGate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.abs

@Composable
fun LinkpointApp(
    host: ViewerHost,
    onInitialContentReady: () -> Unit = {},
) {
    val hostActivity = LocalActivity.current
    LaunchedEffect(host, hostActivity) {
        val activeActivity = hostActivity ?: return@LaunchedEffect
        host.pendingCredentialSave.collect { pending ->
            if (pending != null) {
                host.consumePendingCredentialSave(pending.id)
                val _ = host.credentialGateway.savePasswordCredential(
                    activity = activeActivity,
                    id = pending.id,
                    password = pending.password,
                )
            }
        }
    }
    val paletteKey by host.palette.collectAsStateWithLifecycle()
    val layoutKey by host.layout.collectAsStateWithLifecycle()
    val hapticsEnabled by host.hapticFeedbackEnabled.collectAsStateWithLifecycle()
    val reduceMotionEnabled by host.reduceMotionEnabled.collectAsStateWithLifecycle()
    val uiEffects by host.uiEffectsState.collectAsStateWithLifecycle()
    val largeTypeEnabled by host.largeTypeEnabled.collectAsStateWithLifecycle()
    val compactDensityEnabled by host.compactDensityEnabled.collectAsStateWithLifecycle()
    val customTheme by host.customTheme.collectAsStateWithLifecycle()
    val appLanguageTag by host.appLanguageTag.collectAsStateWithLifecycle()
    val systemLayoutDirection = LocalLayoutDirection.current
    val resolvedLayoutDirection = remember(appLanguageTag, systemLayoutDirection) {
        if (appLanguageTag.isBlank()) {
            systemLayoutDirection
        } else if (app.linkpoint.viewer.locale.AppLanguages.isRtl(appLanguageTag)) {
            LayoutDirection.Rtl
        } else {
            LayoutDirection.Ltr
        }
    }
    val windowPosture = rememberWindowPosture()
    val windowClass = rememberLinkpointWindowClass(
        posture = windowPosture,
        largeTypeEnabled = largeTypeEnabled,
    )
    val keypadModeOverride by host.keypadModeOverrideEnabled.collectAsStateWithLifecycle()
    val keypadMode = rememberKeypadMode(developerOverrideEnabled = keypadModeOverride)
    val windowDensity = LocalDensity.current
    val windowContainerSize = LocalWindowInfo.current.containerSize
    val windowLayoutClass = remember(windowContainerSize, windowDensity, windowPosture) {
        with(windowDensity) {
            classifyWindowLayout(
                widthDp = windowContainerSize.width.toDp().value,
                heightDp = windowContainerSize.height.toDp().value,
                posture = windowPosture,
            )
        }
    }
    val activePack = LayoutPacks.byKey(layoutKey)
    val uiAudioFeedback = remember(host, activePack.navChrome) {
        { sound: UiInteractionSound ->
            host.uiSounds.playInteraction(sound, activePack.navChrome)
        }
    }
    CompositionLocalProvider(
        LocalHapticsEnabled provides hapticsEnabled,
        LocalUiAudioFeedback provides uiAudioFeedback,
        LocalReduceMotionPreference provides reduceMotionEnabled,
        LocalLayoutDirection provides resolvedLayoutDirection,
        LocalWindowPosture provides windowPosture,
        LocalLinkpointWindowClass provides windowClass,
        LocalWindowLayoutClass provides windowLayoutClass,
        LocalKeypadMode provides keypadMode,
        LocalSoftKeyRegistry provides host.softKeyHost,
        LocalWorldInputController provides host.worldInput,
    ) {
        LinkpointTheme(
            palette = Palettes.byKey(paletteKey),
            layout = activePack,
            customTheme = customTheme,
            crtEffectsEnabled = uiEffects.crtEffectsEnabled,
            glassEffectsEnabled = uiEffects.glassEffectsEnabled,
            decorativeMotionAllowed = uiEffects.decorativeAnimationsEnabled,
            largeTypeEnabled = largeTypeEnabled,
            compactDensityEnabled = compactDensityEnabled,
            uiEffectsState = uiEffects,
        ) {
            ThemedSurface(
                modifier = Modifier
                    .fillMaxSize()
                    .semantics { testTagsAsResourceId = true },
                role = ThemedSurfaceRole.PANEL,
                shape = RectangleShape,
                containerColor = MaterialTheme.colorScheme.background,
                useDefaultBorder = false,
                tonalElevation = 0.dp,
                shadowElevation = 0.dp,
            ) {
                val state by host.session.state.collectAsStateWithLifecycle()
                val isInPip by host.isInPictureInPictureMode.collectAsStateWithLifecycle()
                val worldSession by host.worldSession.collectAsStateWithLifecycle()
                // TalkBack: entering/leaving PiP swaps the whole chrome for a
                // chrome-free viewport (or back) with no visible text change,
                // so announce the transition politely (WCAG 2.2 SC 4.1.3).
                // The initial composition is not a transition and stays silent.
                val pipEnteredAnnouncement = stringResource(R.string.pip_announcement_entered)
                val pipExitedAnnouncement = stringResource(R.string.pip_announcement_exited)
                var pipAnnouncement by remember { mutableStateOf("") }
                var pipWasInPip by remember { mutableStateOf<Boolean?>(null) }
                LaunchedEffect(isInPip) {
                    val previous = pipWasInPip
                    pipWasInPip = isInPip
                    if (previous != null && previous != isInPip) {
                        pipAnnouncement =
                            if (isInPip) pipEnteredAnnouncement else pipExitedAnnouncement
                    }
                }
                if (pipAnnouncement.isNotBlank()) {
                    Box(
                        modifier = Modifier
                            .size(1.dp)
                            .linkpointPoliteStatus(pipAnnouncement)
                            .testTag("pip_mode_live_region"),
                    )
                }
                when {
                    worldSession != null -> NonShellSoftKeyBarHost(isInPip = isInPip) {
                        PlanetScreen(host, worldSession!!, isInPip = isInPip)
                    }

                    state == ConnectionState.DISCONNECTED -> {
                        LaunchedEffect(Unit) {
                            androidx.compose.runtime.withFrameNanos { }
                            onInitialContentReady()
                        }
                        val loginDesktopFloatersEnabled by host.desktopFloatersEnabled.collectAsStateWithLifecycle()
                        val loginWindowWidthDp = with(LocalDensity.current) {
                            LocalWindowInfo.current.containerSize.width.toDp()
                        }
                        val loginSplitMode = resolveSplitCockpitMode(
                            availWidthDp = loginWindowWidthDp.value,
                            posture = windowPosture,
                            desktopFloatersEnabled = loginDesktopFloatersEnabled,
                        )
                        NonShellSoftKeyBarHost(isInPip = isInPip) {
                            LiquidGlassBackdropBlurHost(modifier = Modifier.fillMaxSize()) {
                                if (loginSplitMode == SplitCockpitMode.DESKTOP_FLOATERS) {
                                    DesktopOverlayModalContainer(
                                        paneTitle = stringResource(R.string.desktop_overlay_login_pane_title),
                                    ) {
                                        LoginScreen(host)
                                    }
                                } else {
                                    LoginScreen(host)
                                }
                            }
                        }
                    }

                    state == ConnectionState.CONNECTING || state == ConnectionState.LOGGING_OUT ->
                        NonShellSoftKeyBarHost(isInPip = isInPip) {
                            LiquidGlassBackdropBlurHost(modifier = Modifier.fillMaxSize()) {
                                ConnectingScreen(host, state)
                            }
                        }

                    else -> Main(host, state, isInPip, onFirstViewportFrameReady = onInitialContentReady)
                }
                if (worldSession == null && state != ConnectionState.DISCONNECTED && !isInPip) {
                    CrashDetectedDialog(host)
                }
                val mcpPending by host.mcpPendingApprovals.collectAsStateWithLifecycle()
                val activeTab by host.activeAppTab.collectAsStateWithLifecycle()
                val activeMore by host.activeMoreSubscreen.collectAsStateWithLifecycle()
                val activeStartupOverlay by host.activeStartupOverlay.collectAsStateWithLifecycle()
                val inOwnMcpCard =
                    (state == ConnectionState.DISCONNECTED && activeStartupOverlay == "MCP_AGENT") ||
                        (state != ConnectionState.DISCONNECTED && activeTab == "WORLD") ||
                        (state != ConnectionState.DISCONNECTED && activeTab == "MORE" && activeMore == "MCP_AGENT")
                if (worldSession == null && mcpPending.isNotEmpty() && !inOwnMcpCard && !isInPip) {
                    HingeSafeOverlayFrame(
                        verticalAnchor = HingeSafeOverlayVerticalAnchor.TOP,
                        paneContentAlignment = Alignment.TopCenter,
                        modifier = Modifier.fillMaxSize(),
                        paneTestTag = "mcp_approval_overlay_pane",
                    ) {
                        Box(
                            modifier = Modifier
                                .safeAreaChromePadding()
                                .padding(horizontal = LocalLinkpointDensity.current.sectionSpacing, vertical = LocalLinkpointDensity.current.cardPadding),
                            contentAlignment = Alignment.TopCenter,
                        ) {
                            McpApprovalOverlayCard(
                                pending = mcpPending.first(),
                                queueCount = mcpPending.size,
                                onDecision = { id, choice -> host.resolveMcpApproval(id, choice) },
                                onKillSwitch = { host.triggerMcpKillSwitch("Global App Overlay") },
                                onExtend = { id -> host.extendMcpApproval(id) },
                                modifier = Modifier.widthIn(max = 460.dp),
                            )
                        }
                    }
                }
                if (worldSession == null && state == ConnectionState.CONNECTED && !isInPip) {
                    val pendingOutbox by host.pendingOutboxItems.collectAsStateWithLifecycle()
                    val bannerVisible by host.outboxReviewBannerVisible.collectAsStateWithLifecycle()
                    val sheetOpen by host.outboxReviewSheetOpen.collectAsStateWithLifecycle()
                    val outboxSyncing by host.outboxSyncing.collectAsStateWithLifecycle()
                    val outboxSyncNotice by host.outboxSyncNotice.collectAsStateWithLifecycle()
                    if (bannerVisible && pendingOutbox.isNotEmpty() && !sheetOpen) {
                        HingeSafeOverlayFrame(
                            verticalAnchor = HingeSafeOverlayVerticalAnchor.TOP,
                            paneContentAlignment = Alignment.TopCenter,
                            modifier = Modifier.fillMaxSize(),
                            paneTestTag = "offline_outbox_banner_overlay_pane",
                        ) {
                            Box(
                                modifier = Modifier
                                    .safeAreaChromePadding()
                                    .padding(horizontal = LocalLinkpointDensity.current.sectionSpacing, vertical = LocalLinkpointDensity.current.cardPadding),
                                contentAlignment = Alignment.TopCenter,
                            ) {
                                OfflineOutboxReadyBanner(
                                    pendingCount = pendingOutbox.size,
                                    onReview = { host.openOutboxReviewSheet() },
                                    onDismiss = { host.dismissOutboxReviewBanner() },
                                )
                            }
                        }
                    }
                    if (sheetOpen && pendingOutbox.isNotEmpty()) {
                        OfflineOutboxReviewSheet(
                            host = host,
                            items = pendingOutbox,
                            syncing = outboxSyncing,
                            syncNotice = outboxSyncNotice,
                            onDismiss = { host.dismissOutboxReviewSheet() },
                        )
                    }
                }
                if (worldSession == null && !isInPip) {
                    UpdateGate(host)
                }
            }
        }
    }
}

/**
 * Root-level [SoftKeyBar] host for non-shell screens ([PlanetScreen], [LoginScreen],
 * [ConnectingScreen]) so keypad/flip-phone users see contextual soft-key cues when keypad mode
 * is active, the software IME is hidden, and Picture-in-Picture is inactive.
 */
@Composable
internal fun NonShellSoftKeyBarHost(
    isInPip: Boolean = false,
    content: @Composable () -> Unit,
) {
    val keypadActive = LocalKeypadMode.current.isKeypadActive
    val imeVisible = rememberImeVisible()
    if (keypadActive && !imeVisible && !isInPip) {
        Column(modifier = Modifier.fillMaxSize()) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
            ) {
                content()
            }
            SoftKeyBar()
        }
    } else {
        content()
    }
}

/**
 * Full-screen loading state shown while the session is connecting or
 * logging out: the canonical Linkpoint logo (animated, live-themed) with
 * the connection status — the in-app counterpart of the platform splash.
 */
@Composable
internal fun ConnectingScreen(
    host: ViewerHost,
    state: ConnectionState,
) {
    val region by host.session.region.collectAsStateWithLifecycle()
    val selectSoftKeyLabel = stringResource(R.string.shell_soft_key_select)
    val cancelSoftKeyLabel = stringResource(R.string.shell_login_cancel)
    RegisterSoftKeys(
        left = null,
        center = SoftKeyAction(
            label = selectSoftKeyLabel,
            legendOnly = true,
        ),
        right = SoftKeyAction(
            label = cancelSoftKeyLabel,
            onInvoke = { host.cancelLogin() },
        ),
    )
    Column(
        Modifier
            .fillMaxSize()
            .safeAreaChromePadding()
            .padding(LocalLinkpointDensity.current.sectionSpacing * 2),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        LinkpointLogo(
            modifier = Modifier.widthIn(max = 260.dp).fillMaxWidth(0.62f),
            variant = LinkpointLogoVariant.Full,
            bounded = false,
        )
        Spacer(Modifier.height(LocalLinkpointDensity.current.sectionSpacing))
        LinkpointLoadingState(
            layout = LinkpointLoadingLayout.Inline,
            label =
            stringResource(
                if (state == ConnectionState.LOGGING_OUT) {
                    R.string.shell_root_logging_out
                } else {
                    R.string.shell_root_connecting
                },
            ),
            labelStyle = MaterialTheme.typography.titleMedium,
            labelColor = MaterialTheme.colorScheme.onBackground,
            contentPadding = PaddingValues(0.dp), // guardrail-allow-zero-padding: centered connecting status loader inside padded column
            modifier = Modifier.testTag("connecting_status_loader"),
        )
        val detail = region?.name ?: host.session.selfName
        if (!detail.isNullOrBlank()) {
            Text(
                detail,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.height(LocalLinkpointDensity.current.sectionSpacing))
        ThemedButton(
            onClick = { host.cancelLogin() },
            modifier =
            Modifier
                .defaultMinSize(minWidth = 140.dp, minHeight = 48.dp)
                .testTag("connecting_cancel_button"),
            variant = ThemedButtonVariant.OUTLINED,
        ) {
            Text(stringResource(R.string.shell_login_cancel))
        }
    }
}

private suspend fun showViewerErrorNotice(
    context: android.content.Context,
    snack: SnackbarHostState,
    host: ViewerHost,
    notice: ViewerNotice.Error,
) {
    val message = localizedTeleportFailureNotice(
        context = context,
        reasonCode = notice.reasonCode,
        fallbackText = notice.typedReason.formatLocalized(context),
    )
    if (notice.reasonCode == ViewerNotice.REASON_BROKEN_OUTFIT_LINKS) {
        val snackResult = snack.showSnackbar(
            message = message,
            actionLabel = context.getString(R.string.link_manager_action_clean_up),
            duration = SnackbarDuration.Long,
        )
        if (snackResult == SnackbarResult.ActionPerformed) {
            host.openLinkManagerBrokenLinks()
        }
    } else {
        val _ = snack.showSnackbar(message)
    }
}

@Composable
private fun SyncPersistedZenMode(
    host: ViewerHost,
    zenMode: Boolean,
    onZenModeSync: (Boolean) -> Unit,
) {
    val persistedLayoutState by host.layoutState.collectAsStateWithLifecycle()
    var skipInitialZenReport by remember { mutableStateOf(true) }
    LaunchedEffect(persistedLayoutState.zen) {
        if (zenMode != persistedLayoutState.zen) onZenModeSync(persistedLayoutState.zen)
    }
    LaunchedEffect(zenMode) {
        if (skipInitialZenReport) {
            skipInitialZenReport = false
            return@LaunchedEffect
        }
        if (zenMode != host.layoutState.value.zen) {
            host.reportZenMode(zenMode)
        }
    }
}

@Composable
private fun DeepLinkNavigationEffect(
    target: Any?,
    currentDestination: NavDestination,
    splitCockpitAvailable: Boolean,
    onNavigate: (NavDestination, Boolean, SplitCockpitPane?, Boolean) -> Unit,
) {
    LaunchedEffect(target) {
        if (target != null) {
            val nav =
                resolveDeepLinkNavigation(
                    currentDestination = currentDestination,
                    isSplitViewport = shouldRouteChatTriggerToDockedCockpit(currentDestination, splitCockpitAvailable),
                )
            onNavigate(nav.destination, nav.enableSplitCockpit, nav.splitPane, nav.exitZenMode)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun Main(
    host: ViewerHost,
    state: ConnectionState,
    isInPictureInPictureMode: Boolean = false,
    onFirstViewportFrameReady: () -> Unit = {},
    worldViewportOverride: (@Composable (Boolean, Boolean, () -> Unit, () -> Unit) -> Unit)? = null,
) {
    val session = host.session
    val layout = LocalLinkpointLayout.current
    val windowClass = currentLinkpointWindowClass()
    val desktopFloatersEnabled by host.desktopFloatersEnabled.collectAsStateWithLifecycle()
    val keypadActive = LocalKeypadMode.current.isKeypadActive
    val initialSplitMode =
        resolveSplitCockpitMode(
            windowClass = windowClass,
            desktopFloatersEnabled = desktopFloatersEnabled,
        )
    val initialSplitEligible = initialSplitMode.isDockedSplitCockpit
    val initialDesktopTaskbarActive = !keypadActive &&
        windowClass.useWideRail &&
        initialSplitMode == SplitCockpitMode.DESKTOP_FLOATERS
    var destination by rememberSaveable { mutableStateOf(NavDestination.CHAT) }
    var returnDestination by rememberSaveable { mutableStateOf<NavDestination?>(null) }
    var zenMode by rememberSaveable { mutableStateOf(host.layoutState.value.zen) }
    var showAppearanceSheet by rememberSaveable { mutableStateOf(false) }
    var showBalanceDialog by rememberSaveable { mutableStateOf(false) }
    var splitPaneTab by rememberSaveable { mutableStateOf(SplitCockpitPane.CHAT) }
    var splitCockpitEnabled by rememberSaveable { mutableStateOf(true) }
    var splitCockpitAvailable by remember { mutableStateOf(initialSplitEligible) }
    var desktopFloatersModeActive by remember {
        mutableStateOf(initialSplitMode == SplitCockpitMode.DESKTOP_FLOATERS)
    }
    var desktopFloaterFocused by remember { mutableStateOf(false) }
    var desktopModalOverlayOpen by remember { mutableStateOf(false) }
    var desktopTaskbarActive by remember { mutableStateOf(initialDesktopTaskbarActive) }
    var desktopShellActive by remember { mutableStateOf(initialDesktopTaskbarActive) }
    var desktopMenuBarActivationNonce by remember { mutableIntStateOf(0) }
    var splitCockpitFocusNonce by remember { mutableIntStateOf(0) }
    var viewportFocusReturnNonce by remember { mutableIntStateOf(0) }
    val rootFocusManager = LocalFocusManager.current
    var persistentSidePaneMode by rememberSaveable { mutableStateOf(PersistentSidePaneMode.BOTH) }
    var explicitSidePaneModeDestination by rememberSaveable { mutableStateOf<NavDestination?>(null) }
    var sidePaneVisible by rememberSaveable { mutableStateOf(true) }
    val splitSelectionState = remember { NonWorldSplitSelectionState() }
    val activeAccountScope = host.activeAccountKey()
    LaunchedEffect(activeAccountScope, state) {
        if (state == ConnectionState.DISCONNECTED) {
            splitSelectionState.clearAll()
        }
    }
    LaunchedEffect(activeAccountScope) {
        splitSelectionState.clearAll()
    }

    SyncPersistedZenMode(host = host, zenMode = zenMode, onZenModeSync = { zenMode = it })
    val region by session.region.collectAsStateWithLifecycle()
    val balance by session.balance.collectAsStateWithLifecycle()
    val inventoryShareTarget by host.inventoryShareTarget.collectAsStateWithLifecycle()
    val abuseReportTarget by host.abuseReportTarget.collectAsStateWithLifecycle()
    val snack = remember { SnackbarHostState() }
    val applyDeepLinkNavigation: (NavDestination, Boolean, SplitCockpitPane?, Boolean) -> Unit =
        { targetDestination, enableSplitCockpit, splitPane, exitZenMode ->
            destination = targetDestination
            if (enableSplitCockpit) {
                splitCockpitEnabled = true
                splitPaneTab = splitPane ?: SplitCockpitPane.CHAT
            }
            if (exitZenMode && targetDestination == NavDestination.WORLD) zenMode = false
        }
    val imTarget by host.imTarget.collectAsStateWithLifecycle()
    DeepLinkNavigationEffect(
        target = imTarget,
        currentDestination = destination,
        splitCockpitAvailable = splitCockpitAvailable,
        onNavigate = applyDeepLinkNavigation,
    )
    val groupTarget by host.groupTarget.collectAsStateWithLifecycle()
    DeepLinkNavigationEffect(
        target = groupTarget,
        currentDestination = destination,
        splitCockpitAvailable = splitCockpitAvailable,
        onNavigate = applyDeepLinkNavigation,
    )
    val conferenceTarget by host.conferenceTarget.collectAsStateWithLifecycle()
    DeepLinkNavigationEffect(
        target = conferenceTarget,
        currentDestination = destination,
        splitCockpitAvailable = splitCockpitAvailable,
        onNavigate = applyDeepLinkNavigation,
    )
    val chatTabTarget by host.chatTabTarget.collectAsStateWithLifecycle()
    LaunchedEffect(chatTabTarget) {
        if (chatTabTarget != null) {
            destination = NavDestination.CHAT
        }
    }
    val debugTab by host.debugTab.collectAsStateWithLifecycle()
    LaunchedEffect(debugTab) {
        debugTab?.let { name ->
            NavDestination.fromRouteName(name)?.let { target ->
                if (target == NavDestination.RADAR) {
                    host.peopleHubTab.value = PeopleHubTab.NEARBY
                }
                destination = target
            }
        }
    }
    val mcpTabReq by host.pendingTabNavigation.collectAsStateWithLifecycle()
    LaunchedEffect(mcpTabReq) {
        val req = mcpTabReq ?: return@LaunchedEffect
        NavDestination.fromRouteName(req.second)?.let { target ->
            if (target == NavDestination.RADAR) {
                host.peopleHubTab.value = PeopleHubTab.NEARBY
            }
            if (target == NavDestination.MORE &&
                destination != NavDestination.MORE &&
                host.pendingTabReturnPreserve.value == req.first
            ) {
                returnDestination = destination
            }
            if (target != NavDestination.MORE) {
                host.pendingMoreNavigation.value
                    ?.takeIf { it.second == null }
                    ?.let { host.consumeMoreNavigation(it.first) }
            }
            destination = target
        }
        host.consumeTabNavigation(req.first)
    }
    val mcpZenReq by host.pendingZenModeRequest.collectAsStateWithLifecycle()
    LaunchedEffect(mcpZenReq) {
        val req = mcpZenReq ?: return@LaunchedEffect
        if (req.second && destination != NavDestination.WORLD) {
            destination = NavDestination.WORLD
        }
        zenMode = req.second
        host.consumeZenModeRequest(req.first)
    }
    val hud2dEditReq by host.pendingHud2dEditLayoutRequest.collectAsStateWithLifecycle()
    LaunchedEffect(hud2dEditReq) {
        hud2dEditReq ?: return@LaunchedEffect
        zenMode = false
        destination = NavDestination.WORLD
    }
    LaunchedEffect(destination) {
        if (destination != NavDestination.MORE && returnDestination != null) returnDestination = null
        val reportedTab = if (destination == NavDestination.RADAR) "RADAR" else destination.toTelemetryTabName()
        host.reportAppTab(reportedTab)
        if (destination != NavDestination.MORE) {
            host.reportMoreSubscreen(destination.toCompatMoreSubscreen())
        }
    }

    val context = LocalContext.current
    LaunchedEffect(session) {
        session.notices.collect { n ->
            when (n) {
                is ViewerNotice.Teleport -> Unit

                is ViewerNotice.Info -> {
                    val _ = snack.showSnackbar(n.typedReason.formatLocalized(context))
                }

                // Presented in branded TeleportModalSheet
                is ViewerNotice.Disconnected -> snack.showSnackbar(
                    context.getString(R.string.shell_root_disconnected_reason, n.typedReason.formatLocalized(context)),
                )

                is ViewerNotice.Error -> if (session.teleportSession.value == null) showViewerErrorNotice(context, snack, host, n)
            }
        }
    }

    val rlvaEnabled by host.rlvaEnabled.collectAsStateWithLifecycle()
    val rlvaRestrictions by session.rlvaRestrictions.collectAsStateWithLifecycle()
    val privacyShield by host.privacyShieldState.collectAsStateWithLifecycle()
    val hideLocation =
        remember(rlvaEnabled, rlvaRestrictions, privacyShield.isActive) {
            privacyShield.effectiveHideLocation(
                rlvaHidesLocation = rlvaEnabled && !session.rlva.canShowLocation(),
            )
        }
    val regionTitle =
        if (hideLocation) {
            stringResource(R.string.shell_root_location_hidden)
        } else {
            region?.name ?: when (state) {
                ConnectionState.CONNECTED -> "—"
                ConnectionState.RECONNECTING -> stringResource(R.string.shell_root_reconnecting)
                else -> stringResource(R.string.shell_root_connecting)
            }
        }
    val formattedTitle = if (layout.uppercaseHeaders) regionTitle.uppercase() else regionTitle
    val residentSubtitle = session.selfName.orEmpty()
    val activeLocaleTags = LocalConfiguration.current.locales.toLanguageTags()
    val maskedBalanceLabel = stringResource(R.string.privacy_shield_masked_balance)
    val balanceText =
        remember(balance, privacyShield.isActive, maskedBalanceLabel, activeLocaleTags) {
            privacyShield.formatBalance(balance, maskedBalanceLabel)
        }

    val keepWorldInBackground by host.keepWorldSceneInBackground.collectAsStateWithLifecycle()
    val pocketModeEnabled by host.pocketModeEnabled.collectAsStateWithLifecycle()
    val appInForeground by host.appInForeground.collectAsStateWithLifecycle()
    val backgroundWorldTeardownActive by host.backgroundWorldTeardownActive.collectAsStateWithLifecycle()
    val releaseParkedWorldSignal by host.releaseParkedWorldSignal.collectAsStateWithLifecycle()
    var worldVisited by rememberSaveable { mutableStateOf(destination == NavDestination.WORLD) }
    val desktopCameraHudVisible by host.desktopCameraHudVisible.collectAsStateWithLifecycle()
    var lastHandledReleaseSignal by remember { mutableLongStateOf(releaseParkedWorldSignal) }
    LaunchedEffect(destination) {
        val isWorld = destination == NavDestination.WORLD
        if (isWorld) worldVisited = true
        host.setWorldTabActive(isWorld)
    }
    DisposableEffect(host) {
        onDispose {
            host.setWorldTabActive(false)
        }
    }
    LaunchedEffect(releaseParkedWorldSignal) {
        if (releaseParkedWorldSignal != lastHandledReleaseSignal) {
            lastHandledReleaseSignal = releaseParkedWorldSignal
            if (destination != NavDestination.WORLD) {
                worldVisited = false
            }
        }
    }
    RootPendingNavigationEffects(host = host, onNavigate = { destination = it })

    var desktopMoreModalOpen by rememberSaveable { mutableStateOf(false) }
    val currentDesktopFloatersMode by rememberUpdatedState(desktopFloatersModeActive)
    val isDesktopFloatersMode: () -> Boolean = { currentDesktopFloatersMode }

    val dismissDesktopMoreModal: () -> Unit = {
        desktopMoreModalOpen = false
        host.pendingMoreNavigation.value?.let { host.consumeMoreNavigation(it.first) }
        host.reportMoreSubscreen(null)
    }

    val openDesktopMoreModal: (String?) -> Unit = { moreScreen ->
        destination = NavDestination.WORLD
        desktopMoreModalOpen = true
        if (moreScreen.isNullOrBlank()) {
            val _ = host.requestAppNavigation(clearMoreScreen = true)
        } else {
            val _ = host.requestAppNavigation(moreScreen = moreScreen)
        }
    }

    val openDesktopFloater: (String) -> Unit = { floaterId ->
        if (desktopMoreModalOpen) {
            dismissDesktopMoreModal()
        }
        openDesktopFloaterInWorkspace(
            floaterId = floaterId,
            host = host,
            onPinWorldDestination = { destination = NavDestination.WORLD },
        )
    }

    val performUiAudio = rememberUiAudioPerformer()
    val currentPerformUiAudio by rememberUpdatedState(performUiAudio)

    // movableContentOf moves the live WorldScreen (and its active 3D WorldRenderEngine) seamlessly
    // across all 12 destination swaps, split-cockpit toggles, layout packs, and rotations!
    // Render backend swaps (Filament <-> OpenGL ES) happen in-place inside WorldScreen so camera
    // pose, flight state, HUD layout, and open tools survive backend switches.
    val worldViewport =
        remember(host, worldViewportOverride) {
            movableContentOf { isWorldVisible: Boolean, isZen: Boolean, toggleZen: () -> Unit, focusChat: () -> Unit ->
                if (worldViewportOverride != null) {
                    worldViewportOverride(isWorldVisible, isZen, toggleZen, focusChat)
                } else {
                    val isSplitCockpitDocked = isWorldVisible && !isZen && splitCockpitAvailable && splitCockpitEnabled
                    val isDesktopFloatersActive = isWorldVisible && !isZen && desktopFloatersModeActive
                    WorldScreen(
                        host = host,
                        isActive = isWorldVisible,
                        zenMode = isZen,
                        onToggleZen = toggleZen,
                        onFocusChat = focusChat,
                        onOpenGraphicsSettings = {
                            if (currentDesktopFloatersMode) {
                                openDesktopFloater("settings")
                            } else {
                                openSettingsFromWorld(host, null, { returnDestination = it }, { destination = it })
                            }
                        },
                        onOpenHudLayoutSettings = {
                            if (currentDesktopFloatersMode) {
                                host.openSettingsTargetKey.value = SETTINGS_HUD_OVERLAY_LAYOUT_PANEL_KEY
                                openDesktopFloater("settings")
                            } else {
                                openSettingsFromWorld(
                                    host = host,
                                    targetKey = SETTINGS_HUD_OVERLAY_LAYOUT_PANEL_KEY,
                                    onSetReturnDestination = { returnDestination = it },
                                    onNavigate = { destination = it },
                                )
                            }
                        },
                        onOpenMoreDestination = { moreScreen ->
                            if (currentDesktopFloatersMode) {
                                val floaterId = resolveDesktopFloaterPanelIdForMoreScreen(moreScreen)
                                if (floaterId != null) {
                                    openDesktopFloater(floaterId)
                                } else {
                                    openDesktopMoreModal(moreScreen)
                                }
                            } else {
                                returnDestination = NavDestination.WORLD
                                host.requestAppNavigation(moreScreen = moreScreen)
                                destination = NavDestination.MORE
                            }
                        },
                        onOpenWorldMap = {
                            if (currentDesktopFloatersMode) {
                                openDesktopFloater("map")
                            } else {
                                returnDestination = NavDestination.WORLD
                                destination = NavDestination.MAP
                            }
                        },
                        isSplitCockpitDocked = isSplitCockpitDocked,
                        isDesktopFloatersActive = isDesktopFloatersActive,
                        desktopFloaterFocused = desktopFloaterFocused && isDesktopFloatersActive,
                        desktopModalOverlayOpen = desktopModalOverlayOpen && isDesktopFloatersActive,
                        onOpenDockedPane = { pane ->
                            val sound = resolveOpenDockedPaneSound(
                                wasZenMode = zenMode,
                                wasSplitCockpitEnabled = splitCockpitEnabled,
                                currentPane = splitPaneTab,
                                targetPane = pane,
                            )
                            zenMode = false
                            splitCockpitEnabled = true
                            splitPaneTab = pane
                            splitCockpitFocusNonce++
                            currentPerformUiAudio(sound)
                        },
                        viewportFocusReturnNonce = viewportFocusReturnNonce,
                        onFirstViewportFrameReady = onFirstViewportFrameReady,
                        desktopCameraHudVisible = desktopCameraHudVisible,
                        hasDesktopTaskbar = !isZen && desktopTaskbarActive,
                        onToggleDesktopCameraHud = host::toggleDesktopCameraHudVisible,
                        onDismissDesktopCameraHud = { host.setDesktopCameraHudVisible(false) },
                    )
                }
            }
        }

    val performHaptic = rememberHapticPerformer()
    val currentPerformHaptic by rememberUpdatedState(performHaptic)
    val handleSelectDestination: (NavDestination) -> Unit = { tapped ->
        val activeSplitMode = resolveSplitCockpitMode(
            windowClass = windowClass,
            desktopFloatersEnabled = desktopFloatersEnabled,
        )
        if (!zenMode && activeSplitMode == SplitCockpitMode.DESKTOP_FLOATERS) {
            handleDesktopFloatersDestinationSelection(
                tapped = tapped,
                currentDestination = destination,
                isMoreModalOpen = desktopMoreModalOpen,
                performUiAudio = currentPerformUiAudio,
                performHaptic = currentPerformHaptic,
                onPinWorldDestination = { destination = NavDestination.WORLD },
                onOpenFloater = openDesktopFloater,
                onOpenMoreHubModal = { openDesktopMoreModal(null) },
                onDismissMoreModal = dismissDesktopMoreModal,
            )
        } else {
            val splitCockpitOpen = destination == NavDestination.WORLD && !pocketModeEnabled && !zenMode && splitCockpitAvailable && splitCockpitEnabled
            val resolved = selectShellDestinationWithAudio(
                tapped = tapped,
                currentDestination = destination,
                currentSplitPane = splitPaneTab,
                isSplitCockpitOpen = splitCockpitOpen,
                performUiAudio = currentPerformUiAudio,
                performHaptic = currentPerformHaptic,
            )
            destination = resolved.destination
            splitPaneTab = resolved.splitPaneTab
        }
    }

    var activePostRailSplitState by remember {
        mutableStateOf(
            resolveRootPostRailSplitState(
                windowClass = windowClass,
                containerWidthDp = windowClass.widthDp,
                desktopFloatersEnabled = desktopFloatersEnabled,
            ),
        )
    }
    SideEffect {
        if (zenMode && destination == NavDestination.WORLD) {
            val zenSplitState = resolveRootPostRailSplitState(
                windowClass = windowClass,
                containerWidthDp = windowClass.widthDp,
                desktopFloatersEnabled = desktopFloatersEnabled,
            )
            if (activePostRailSplitState != zenSplitState) {
                activePostRailSplitState = zenSplitState
            }
        }
    }
    val teleportSession by session.teleportSession.collectAsStateWithLifecycle()
    val shellActiveMore by host.activeMoreSubscreen.collectAsStateWithLifecycle()
    val shellActiveMoreState = rememberUpdatedState(shellActiveMore)
    val hasOpenModal = showAppearanceSheet ||
        showBalanceDialog ||
        inventoryShareTarget != null ||
        abuseReportTarget != null ||
        teleportSession != null ||
        (desktopMoreModalOpen && desktopFloatersModeActive)
    val hasOpenModalState = rememberUpdatedState(hasOpenModal)
    val shortcutTextInputFocused by host.worldInput.textInputFocusedState.collectAsStateWithLifecycle()
    val hasOpenWorldOverlay by host.worldInput.overlayOpenState.collectAsStateWithLifecycle()

    val isPersistentRadarMapPaneVisible: (NavDestination, RootPostRailSplitState) -> Boolean =
        { targetDestination, postRailSplitState ->
            val effectiveDestination = resolveEffectiveSplitDestination(
                destination = targetDestination,
                activeMoreSubscreen = shellActiveMore,
            )
            !effectiveDestination.isDetailSplitDestination() &&
                allowedSidePaneModesFor(effectiveDestination).size > 1 &&
                isSwitchableSecondaryPaneVisible(
                    destination = effectiveDestination,
                    windowClass = postRailSplitState.windowClass,
                    containerWidthDp = postRailSplitState.containerWidthDp,
                    sidePaneVisible = sidePaneVisible,
                )
        }

    val cyclePersistentSidePane: (NavDestination, Boolean) -> Unit = { targetDestination, reverse ->
        if (allowedSidePaneModesFor(targetDestination).size > 1) {
            val currentEffectiveMode = resolveEffectiveSidePaneMode(
                destination = targetDestination,
                paneMode = persistentSidePaneMode,
                hasExplicitModeForDestination = explicitSidePaneModeDestination == targetDestination,
            )
            persistentSidePaneMode = if (reverse) {
                previousAllowedSidePaneMode(
                    destination = targetDestination,
                    currentMode = currentEffectiveMode,
                )
            } else {
                nextAllowedSidePaneMode(
                    destination = targetDestination,
                    currentMode = currentEffectiveMode,
                )
            }
            explicitSidePaneModeDestination = targetDestination
        }
    }

    val cycleWindowOrPane: (Boolean) -> Unit = { reverse ->
        val currentPostRailSplit = activePostRailSplitState
        val activeSplitMode = currentPostRailSplit.worldSplitMode
        if (destination == NavDestination.WORLD &&
            !zenMode &&
            activeSplitMode == SplitCockpitMode.DESKTOP_FLOATERS
        ) {
            val nextFloaterId = resolveNextDesktopFloaterToFocus(
                layoutState = host.layoutState.value,
                focusedFloaterId = null,
                reverse = reverse,
            )
            if (nextFloaterId != null) {
                host.focusLayoutPanel(nextFloaterId)
                if (LpLayoutModel.isInventoryPanelId(nextFloaterId)) {
                    host.inventoryPaneCoordinator.markFocused(nextFloaterId)
                }
            }
        } else if (isPersistentRadarMapPaneVisible(destination, currentPostRailSplit)) {
            cyclePersistentSidePane(destination, reverse)
        }
    }

    val toggleDesktopFloater: (String) -> Unit = { floaterId ->
        toggleDesktopFloaterInWorkspace(
            floaterId = floaterId,
            host = host,
            isDesktopFloatersMode = isDesktopFloatersMode(),
            onPinWorldDestination = { destination = NavDestination.WORLD },
            onSelectDestination = handleSelectDestination,
        )
    }

    val clickDesktopFloaterPill: (String) -> Unit = { floaterId ->
        clickDesktopFloaterPillInWorkspace(
            floaterId = floaterId,
            host = host,
            isDesktopFloatersMode = isDesktopFloatersMode(),
            onPinWorldDestination = { destination = NavDestination.WORLD },
            onSelectDestination = handleSelectDestination,
        )
    }

    val isDesktopMenuBarActive: () -> Boolean = {
        !((isInPictureInPictureMode || zenMode) && destination == NavDestination.WORLD) && desktopShellActive
    }

    val dispatchDesktopMenuAction: (DesktopMenuAction) -> Unit = { action ->
        executeDesktopMenuAction(
            action = action,
            host = host,
            session = session,
            onOpenAppearance = { showAppearanceSheet = true },
            onSelectDestination = handleSelectDestination,
            onToggleFloater = toggleDesktopFloater,
            onCycleWindowOrPane = cycleWindowOrPane,
            isDesktopFloatersMode = isDesktopFloatersMode(),
            onOpenFloater = openDesktopFloater,
            onOpenMoreModal = openDesktopMoreModal,
            onFocusMenuBar = { desktopMenuBarActivationNonce++ },
        )
    }

    val handleShellPreviewKeyEvent: (KeyEvent) -> Boolean = { keyEvent ->
        val persistentRadarMapVisible = isPersistentRadarMapPaneVisible(destination, activePostRailSplitState)
        dispatchRootPreviewKeyEvent(
            key = keyEvent.key,
            type = keyEvent.type,
            isCtrlPressed = keyEvent.isCtrlPressed,
            isShiftPressed = keyEvent.isShiftPressed,
            isAltPressed = keyEvent.isAltPressed,
            textInputFocused = host.worldInput.textInputFocused,
            hasOpenModal = hasOpenModalState.value,
            hasOpenWorldOverlay = host.worldInput.overlayOpen,
            isPersistentRadarMapVisible = persistentRadarMapVisible,
            floaters = buildDesktopFloatersFromLayout(host.layoutState.value),
            isDesktopFloatersMode = isDesktopFloatersMode(),
            isDesktopModeEnabled = isDesktopMenuBarActive(),
            repeatCount = keyEvent.nativeKeyEvent.repeatCount,
            performUiAudio = currentPerformUiAudio,
            onCyclePersistentPane = { cyclePersistentSidePane(destination, false) },
            onDispatchDesktopMenuAction = dispatchDesktopMenuAction,
        )
    }

    val handleShellBubbleKeyEvent: (KeyEvent) -> Boolean = { keyEvent ->
        dispatchRootBubbleKeyEvent(
            keyEvent = keyEvent,
            textInputFocused = host.worldInput.textInputFocused,
            hasOpenShellModal = hasOpenModalState.value,
            hasOpenWorldOverlay = host.worldInput.overlayOpen,
            isDesktopModeEnabled = isDesktopMenuBarActive(),
            performUiAudio = currentPerformUiAudio,
            onActivateMenuBar = { desktopMenuBarActivationNonce++ },
        )
    }

    // movableContentOf preserves each screen's internal state — and keeps WorldScreen's
    // Filament WorldRenderer alive — across ANY layout pack swap or orientation change!
    val activeContent =
        remember(host) {
            movableContentOf { currentDestination: NavDestination, isZen: Boolean, toggleZen: () -> Unit ->
                val showFavoritesBarPref by host.showFavoritesBar.collectAsStateWithLifecycle()
                val rlvaEnabled by host.rlvaEnabled.collectAsStateWithLifecycle()
                val rlvaRestrictions by session.rlvaRestrictions.collectAsStateWithLifecycle()
                val showFavoritesBar =
                    remember(isZen, showFavoritesBarPref, rlvaEnabled, rlvaRestrictions) {
                        PlacesUiLogic.shouldShowFavoritesBar(
                            isZen = isZen,
                            showFavoritesBarPref = showFavoritesBarPref,
                            rlvaEnabled = rlvaEnabled,
                            canTeleportLandmark = session.rlva.canTeleportLandmark(),
                        )
                    }
                val backdropLook = LocalLinkpointLook.current
                val backdropGlassEnabled = LocalGlassEffectsEnabled.current
                val backdropBlurAllowed = LocalBackdropBlurEnabled.current
                val backdropBlurActive = (LocalBackdropBlurController.current?.hasActiveOverlay == true || hasOpenModalState.value) &&
                    currentDestination != NavDestination.WORLD
                Box(Modifier.fillMaxSize()) {
                    Column(
                        Modifier
                            .fillMaxSize()
                            .liquidGlassBackdropBlur(
                                active = backdropBlurActive,
                                surfaceTreatment = backdropLook.surfaceTreatment,
                                glassEffectsEnabled = backdropGlassEnabled,
                                backdropBlurAllowed = backdropBlurAllowed,
                                blurRadiusDp = if (backdropLook.paletteBlurEnabled) backdropLook.paletteBlurRadius else 0f,
                            ),
                    ) {
                        if (showFavoritesBar) {
                            FavoritesBar(host = host)
                        }
                        if (shouldShowRootLovenseConsentBanner(isZen = isZen, destination = currentDestination)) {
                            LovenseConsentBanner(host)
                        }
                        val shellActiveWorldTool by host.activeWorldToolName.collectAsStateWithLifecycle()
                        val shellActivePeopleHubTab by host.activePeopleHubTab.collectAsStateWithLifecycle()
                        val shellSubViewKey = resolveSubViewKey(
                            destination = currentDestination,
                            activeMoreSubscreen = shellActiveMoreState.value,
                            activeWorldToolName = shellActiveWorldTool,
                            activePeopleHubTab = shellActivePeopleHubTab,
                        )
                        val shellNavChrome = LocalLinkpointLayout.current.navChrome
                        val shellUseStartRail = LocalShellCompactHeightPolicy.current.useStartRail
                        val shellInSplitPane = LocalInSplitCockpitPane.current
                        val shellImeVisible = rememberImeVisible()
                        val suppressTopSubViewBar = shouldSuppressTopSubViewBar(
                            navChrome = shellNavChrome,
                            screenKey = shellSubViewKey,
                            useStartRail = shellUseStartRail,
                            inSplitPane = shellInSplitPane,
                        )
                        if (!isZen && !suppressTopSubViewBar) {
                            SubViewBarHost(
                                host = host,
                                screenKey = shellSubViewKey,
                            )
                        }
                        var containerOriginInWindow by remember { mutableStateOf(Offset.Zero) }
                        BoxWithConstraints(
                            Modifier
                                .weight(1f)
                                .fillMaxWidth()
                                .onGloballyPositioned { coords ->
                                    containerOriginInWindow = coords.positionInWindow()
                                },
                        ) {
                            val currentWindowClass = currentLinkpointWindowClass()
                            val currentPosture = currentWindowClass.posture
                            val layoutDirection = LocalLayoutDirection.current
                            val floatingWorldStartInsetDp = if (currentDestination == NavDestination.WORLD) {
                                LocalShellOverlayInsets.current.calculateStartPadding(layoutDirection).value
                            } else {
                                0f
                            }
                            val postRailWidthDp = (maxWidth.value - floatingWorldStartInsetDp).coerceAtLeast(0f)
                            val postRailSplitState = resolveRootPostRailSplitState(
                                windowClass = currentWindowClass,
                                containerWidthDp = postRailWidthDp,
                                desktopFloatersEnabled = desktopFloatersEnabled,
                            )
                            val splitMode = postRailSplitState.worldSplitMode
                            val canSplit = splitMode.isDockedSplitCockpit
                            val (worldWeight, dockedWeight) = splitCockpitWeights(currentWindowClass)
                            SideEffect {
                                if (activePostRailSplitState != postRailSplitState) {
                                    activePostRailSplitState = postRailSplitState
                                }
                                splitCockpitAvailable = canSplit && !pocketModeEnabled
                                desktopFloatersModeActive = !pocketModeEnabled && splitMode == SplitCockpitMode.DESKTOP_FLOATERS
                            }
                            val useDesktopFloaters = shouldUseDesktopFloaters(currentDestination, pocketModeEnabled, splitMode)
                            val useSplitCockpit = currentDestination == NavDestination.WORLD &&
                                !pocketModeEnabled &&
                                !isZen &&
                                !useDesktopFloaters &&
                                canSplit &&
                                splitCockpitEnabled
                            val mountWorldViewport = shouldMountWorldViewport(
                                isWorldDestination = currentDestination == NavDestination.WORLD,
                                worldVisited = worldVisited,
                                keepWorldInBackground = keepWorldInBackground,
                                appInForeground = appInForeground,
                                backgroundWorldTeardownActive = backgroundWorldTeardownActive,
                                pocketModeEnabled = pocketModeEnabled,
                            )
                            if (useDesktopFloaters) {
                                val showDesktopMoreModal = shouldShowDesktopMoreModal(desktopMoreModalOpen, isZen)
                                val desktopMoreModalTitle = if (showDesktopMoreModal) {
                                    val activeScreen = shellActiveMoreState.value?.let { name ->
                                        MoreScreen.entries.firstOrNull { it.name.equals(name, ignoreCase = true) }
                                    }
                                    stringResource(activeScreen?.labelRes ?: NavDestination.MORE.labelRes)
                                } else {
                                    null
                                }
                                DesktopFloatersHost(
                                    host = host,
                                    mountWorldViewport = mountWorldViewport,
                                    toggleZen = toggleZen,
                                    worldViewport = worldViewport,
                                    showMinimisedTray = false,
                                    activeModalTitle = desktopMoreModalTitle,
                                    onDismissModal = if (showDesktopMoreModal) dismissDesktopMoreModal else null,
                                    modalContent = if (showDesktopMoreModal) {
                                        {
                                            MoreScreen(
                                                host = host,
                                                returnDestination = NavDestination.WORLD,
                                                onReturnToDestination = { dismissDesktopMoreModal() },
                                            )
                                        }
                                    } else {
                                        null
                                    },
                                    onDesktopFloaterFocusChanged = { focused ->
                                        desktopFloaterFocused = focused
                                    },
                                    onDesktopModalOverlayOpenChanged = { open ->
                                        desktopModalOverlayOpen = open
                                    },
                                    onReturnFocusToViewport = {
                                        rootFocusManager.clearFocus(force = true)
                                        viewportFocusReturnNonce++
                                    },
                                )
                            } else if (useSplitCockpit) {
                                RootSplitCockpitContent(
                                    host = host,
                                    splitMode = splitMode,
                                    currentPosture = currentPosture,
                                    containerOriginInWindow = containerOriginInWindow,
                                    containerMaxWidthPx = constraints.maxWidth.toFloat(),
                                    containerMaxHeightPx = constraints.maxHeight.toFloat(),
                                    worldWeight = worldWeight,
                                    dockedWeight = dockedWeight,
                                    mountWorldViewport = mountWorldViewport,
                                    splitPaneTab = splitPaneTab,
                                    focusRequestNonce = splitCockpitFocusNonce,
                                    onReturnFocusToViewport = {
                                        rootFocusManager.clearFocus(force = true)
                                        viewportFocusReturnNonce++
                                    },
                                    onSelectSplitPaneTab = { splitPaneTab = it },
                                    onCollapseSplitCockpit = { splitCockpitEnabled = false },
                                    onNavigateToDestination = { destination = it },
                                    onNavigateToMoreSubscreen = { moreKey ->
                                        returnDestination = NavDestination.WORLD
                                        host.requestAppNavigation(moreScreen = moreKey)
                                        destination = NavDestination.MORE
                                    },
                                    toggleZen = toggleZen,
                                    worldViewport = worldViewport,
                                )
                            } else {
                                val nonWorldSplitMode = if (currentDestination != NavDestination.WORLD) {
                                    postRailSplitState.nonWorldSplitMode
                                } else {
                                    SplitCockpitMode.NONE
                                }
                                val currentDestinationState = rememberUpdatedState(currentDestination)
                                val currentIsZenState = rememberUpdatedState(isZen)
                                val currentCanSplitState = rememberUpdatedState(canSplit)
                                val currentSplitModeState = rememberUpdatedState(splitMode)
                                val currentSplitCockpitEnabledState = rememberUpdatedState(splitCockpitEnabled)
                                val currentMountWorldViewportState = rememberUpdatedState(mountWorldViewport)
                                val currentPocketModeEnabledState = rememberUpdatedState(pocketModeEnabled)
                                val currentReturnDestinationState = rememberUpdatedState(returnDestination)
                                val currentToggleZenState = rememberUpdatedState(toggleZen)
                                val currentHandleSelectDestinationState = rememberUpdatedState(handleSelectDestination)
                                val currentWorldViewportState = rememberUpdatedState(worldViewport)
                                val destinationBody = remember(host) {
                                    movableContentOf {
                                        RootDestinationBody(
                                            host = host,
                                            currentDestination = currentDestinationState.value,
                                            isZen = currentIsZenState.value,
                                            canSplit = currentCanSplitState.value,
                                            splitMode = currentSplitModeState.value,
                                            splitCockpitEnabled = currentSplitCockpitEnabledState.value,
                                            mountWorldViewport = currentMountWorldViewportState.value,
                                            pocketModeEnabled = currentPocketModeEnabledState.value,
                                            returnDestination = currentReturnDestinationState.value,
                                            toggleZen = currentToggleZenState.value,
                                            onExpandSplitCockpit = { splitCockpitEnabled = true },
                                            onSelectDestination = currentHandleSelectDestinationState.value,
                                            onReturnToDestination = { target ->
                                                currentHandleSelectDestinationState.value(target)
                                                returnDestination = null
                                            },
                                            worldViewport = currentWorldViewportState.value,
                                        )
                                    }
                                }
                                if (nonWorldSplitMode != SplitCockpitMode.NONE) {
                                    NonWorldSplitHost(
                                        host = host,
                                        destination = currentDestination,
                                        splitMode = nonWorldSplitMode,
                                        posture = currentPosture,
                                        containerOriginInWindow = containerOriginInWindow,
                                        containerWidthPx = constraints.maxWidth.toFloat(),
                                        containerHeightPx = constraints.maxHeight.toFloat(),
                                        paneMode = persistentSidePaneMode,
                                        onCyclePaneMode = {
                                            if (allowedSidePaneModesFor(currentDestination).size > 1) {
                                                val currentEffectiveMode = resolveEffectiveSidePaneMode(
                                                    destination = currentDestination,
                                                    paneMode = persistentSidePaneMode,
                                                    hasExplicitModeForDestination =
                                                    explicitSidePaneModeDestination == currentDestination,
                                                )
                                                persistentSidePaneMode = nextAllowedSidePaneMode(
                                                    destination = currentDestination,
                                                    currentMode = currentEffectiveMode,
                                                )
                                                explicitSidePaneModeDestination = currentDestination
                                            }
                                        },
                                        onSelectPaneMode = {
                                            if (it in allowedSidePaneModesFor(currentDestination)) {
                                                persistentSidePaneMode = it
                                                explicitSidePaneModeDestination = currentDestination
                                            }
                                        },
                                        sidePaneVisible = sidePaneVisible,
                                        onToggleSidePaneVisible = { sidePaneVisible = !sidePaneVisible },
                                        selectionState = splitSelectionState,
                                        hasExplicitPaneMode = explicitSidePaneModeDestination == currentDestination,
                                        activeMoreSubscreen = shellActiveMoreState.value,
                                        primaryContent = destinationBody,
                                    )
                                } else {
                                    destinationBody()
                                }
                            }
                        }
                        val dockBottomSubViewBar = shouldDockBottomSubViewBar(
                            navChrome = shellNavChrome,
                            screenKey = shellSubViewKey,
                            useStartRail = shellUseStartRail,
                            inSplitPane = shellInSplitPane,
                        )
                        if (!isZen && dockBottomSubViewBar && !shellImeVisible) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("shell_pipboy_bottom_subview_bar"),
                            ) {
                                SubViewBarHost(
                                    host = host,
                                    screenKey = shellSubViewKey,
                                )
                            }
                        }
                        ErrorRecoveryModal(
                            host,
                            onNavigateFallback = { destination = it },
                        )
                    }
                    RootModalAndStatusOverlays(
                        host = host,
                        isZen = isZen,
                        currentDestination = currentDestination,
                        snack = snack,
                        onNavigateToMore = { destination = NavDestination.MORE },
                    )
                }
            }
        }

    val zenBackPreviewState = rememberPredictiveBackPreviewState()
    val zenReducedMotion = rememberReducedMotionEnabled()
    val automationBanner by host.automationBannerState.collectAsStateWithLifecycle()
    val automationStopLabel = stringResource(R.string.quick_routines_stop_button)
    val automationUndoLabel = stringResource(R.string.automation_undo_button)

    LaunchedEffect(automationBanner?.executionId, automationBanner?.isRunning) {
        val current = automationBanner ?: return@LaunchedEffect
        if (current.isRunning) {
            val _ = app.linkpoint.viewer.ui.components.showUndoSnackbar(
                hostState = snack,
                message = current.message,
                undoLabel = automationStopLabel,
                onUndo = { host.stopQuickRoutine() },
            )
        } else if (current.canUndo) {
            val _ = app.linkpoint.viewer.ui.components.showUndoSnackbar(
                hostState = snack,
                message = current.message,
                undoLabel = automationUndoLabel,
                onUndo = { host.undoLastAutomationExecution() },
            )
        }
    }

    val unsupportedUriNotice by host.pendingUnsupportedUriNotice.collectAsStateWithLifecycle()
    val rootContext = LocalContext.current
    val desktopChatScope = rememberCoroutineScope()
    LaunchedEffect(unsupportedUriNotice) {
        val command = unsupportedUriNotice ?: return@LaunchedEffect
        host.consumeUnsupportedUriNotice()
        val message = rootContext.getString(R.string.uri_unsupported_command_notice, command)
        val _ = snack.showSnackbar(message)
    }

    CompositionLocalProvider(
        LocalSnackbarHostState provides snack,
        LocalWorldInputController provides (LocalWorldInputController.current ?: host.worldInput),
        app.linkpoint.viewer.ui.components.LocalAvatarNamesFlow provides host.session.avatarNames,
        app.linkpoint.viewer.ui.components.LocalRequestAgentNames provides host.session::requestAvatarNames,
    ) {
        PredictiveBackHandler(enabled = zenMode && destination == NavDestination.WORLD) { progressFlow ->
            try {
                progressFlow.collect { event ->
                    zenBackPreviewState.onEvent(
                        event = event,
                        reducedMotion = zenReducedMotion,
                    )
                }
                zenMode = false
                zenBackPreviewState.onCompleted()
            } catch (e: CancellationException) {
                zenBackPreviewState.onCancelled(reducedMotion = zenReducedMotion)
                throw e
            }
        }

        var shellTopOverlayInsetDp by remember { mutableStateOf(0.dp) }
        var moreSubscreenHeader by remember { mutableStateOf<ShellSubscreenHeader?>(null) }

        Box(
            Modifier
                .fillMaxSize()
                .onPreviewKeyEvent(handleShellPreviewKeyEvent)
                .onKeyEvent(handleShellBubbleKeyEvent),
        ) {
            val compactGroupsSlot by host.compactGroupsSlot.collectAsStateWithLifecycle()
            val navLayout = remember(compactGroupsSlot) {
                NavigationLayoutProjection(
                    compactItems = NavDestination.resolveCompactItems(NavDestination.fromRouteName(compactGroupsSlot)),
                )
            }
            if (isInPictureInPictureMode && destination == NavDestination.WORLD) {
                // Chrome-free Picture-in-Picture 3D viewport preserving the live WorldSurfaceView
                // and Filament WorldRenderEngine via movableContentOf.
                worldViewport(true, true, { zenMode = false }) { destination = NavDestination.CHAT }
            } else if (zenMode && destination == NavDestination.WORLD) {
                val zenChromePreviewAlpha = PredictiveBackDefaults.computeZenChromePreviewAlpha(
                    progress = zenBackPreviewState.progress,
                    reducedMotion = zenReducedMotion,
                )
                val zenKeypadActive = LocalKeypadMode.current.isKeypadActive
                val zenImeVisible = rememberImeVisible()
                val showZenSoftKeyBar = zenKeypadActive && !zenImeVisible
                val zenSelectSoftKeyLabel = stringResource(R.string.shell_soft_key_select)
                val zenBackSoftKeyLabel = stringResource(R.string.shell_soft_key_back)
                RegisterSoftKeys(
                    left = null,
                    center = SoftKeyAction(
                        label = zenSelectSoftKeyLabel,
                        legendOnly = true,
                    ),
                    right = SoftKeyAction(
                        label = zenBackSoftKeyLabel,
                        onInvoke = { zenMode = false },
                    ),
                )
                Box(Modifier.fillMaxSize()) {
                    Scaffold(
                        snackbarHost = { LinkpointSnackbarHost(snack) },
                        bottomBar = {
                            if (showZenSoftKeyBar) {
                                SoftKeyBar()
                            }
                        },
                        contentWindowInsets = WindowInsets(0, 0, 0, 0),
                    ) { pad ->
                        val zenBottomChromeHeightDp = rememberPreImeBottomChromeHeightDp(
                            measuredBottomPaddingDp = pad.calculateBottomPadding(),
                            imeVisible = zenImeVisible,
                            zenKeypadActive,
                            LocalDensity.current,
                        )
                        CompositionLocalProvider(
                            LocalShellBottomChromeHeightDp provides zenBottomChromeHeightDp,
                        ) {
                            Column(Modifier.keyboardSafeScaffoldBody(pad)) {
                                ErrorRecoveryBanner(host, modifier = Modifier.safeTopBarPadding())
                                Box(Modifier.weight(1f).fillMaxWidth()) {
                                    activeContent(destination, true) { zenMode = false }
                                }
                            }
                        }
                    }
                    if (zenChromePreviewAlpha > 0f) {
                        RootZenExitChromePreview(
                            formattedTitle = formattedTitle,
                            destination = destination,
                            alpha = zenChromePreviewAlpha,
                            navLayout = navLayout,
                        )
                    }
                }
            } else {
                val destinationBadges = rememberShellDestinationBadges(session = session)
                BoxWithConstraints(Modifier.fillMaxSize()) {
                    val shellWindowClass = currentLinkpointWindowClass()
                    val isWide = shellWindowClass.useWideRail
                    val shellPostRailSplitState = resolveShellRootPostRailSplitState(
                        windowClass = shellWindowClass,
                        activePostRailSplitState = activePostRailSplitState,
                        desktopFloatersEnabled = desktopFloatersEnabled,
                    )
                    val shellSplitMode = shellPostRailSplitState.worldSplitMode
                    val shellHeight = maxHeight
                    val isCompactHeight = shellHeight < SHELL_COMPACT_HEIGHT_BREAKPOINT
                    val isUltraCompactWidth = maxWidth < SHELL_ULTRA_COMPACT_WIDTH_BREAKPOINT
                    val isConnected = state == ConnectionState.CONNECTED
                    val onOpenBalancePill: () -> Unit = {
                        if (isConnected) {
                            val _ = runConnectedSessionAction(session) {
                                session.refreshBalance()
                            }
                        }
                        showBalanceDialog = true
                    }
                    val isSplitCockpitOpen =
                        destination == NavDestination.WORLD &&
                            !pocketModeEnabled &&
                            !zenMode &&
                            splitCockpitAvailable &&
                            splitCockpitEnabled
                    val layoutState by host.layoutState.collectAsStateWithLifecycle()
                    val activeLayout = LocalLinkpointLayout.current
                    val packGeometry =
                        remember(layoutState.packKey, activeLayout.key) {
                            LpLayoutModel.geometryFor(layoutState.packKey.ifBlank { activeLayout.key })
                        }
                    val keypadActive = LocalKeypadMode.current.isKeypadActive
                    val compactPolicy = resolveShellCompactHeightPolicy(
                        isWide = isWide,
                        isCompactHeight = isCompactHeight,
                        windowWidthDp = maxWidth,
                        keypadActive = keypadActive,
                        posture = shellWindowClass.posture,
                    )
                    val desktopModeEnabled = shellSplitMode == SplitCockpitMode.DESKTOP_FLOATERS
                    val shellTelemetry =
                        rememberShellTelemetrySummary(
                            host = host,
                            session = session,
                            hideLocation = hideLocation,
                            enabled = shouldCollectShellTelemetry(
                                navChrome = layout.navChrome,
                                compactPolicy = compactPolicy,
                                desktopModeEnabled = desktopModeEnabled,
                                keypadActive = keypadActive,
                            ),
                        )
                    val isFlyingNow by session.isFlying.collectAsStateWithLifecycle()
                    val isSeatedNow by session.isSeated.collectAsStateWithLifecycle()
                    val isGroundSittingNow by session.isGroundSitting.collectAsStateWithLifecycle()
                    val aoProfileNow by host.aoProfile.collectAsStateWithLifecycle()
                    val shellHasDesktopTaskbar = !keypadActive && isWide && desktopModeEnabled
                    SideEffect { desktopTaskbarActive = shellHasDesktopTaskbar }
                    val miniMapStateNow by host.miniMapState.collectAsStateWithLifecycle()
                    val buildUndoRedoNow by host.buildUndoRedoAvailability.collectAsStateWithLifecycle()
                    var desktopClockText by remember {
                        mutableStateOf(formatDesktopClockTime())
                    }
                    LaunchedEffect(desktopModeEnabled) {
                        if (!desktopModeEnabled) return@LaunchedEffect
                        while (true) {
                            desktopClockText = formatDesktopClockTime()
                            delay(30_000L)
                        }
                    }
                    val desktopFloaters = remember(layoutState) {
                        buildDesktopFloatersFromLayout(
                            layoutState = layoutState,
                        )
                    }
                    val desktopDockButtons = remember(
                        isFlyingNow,
                        isSeatedNow,
                        isGroundSittingNow,
                        aoProfileNow.enabled,
                        miniMapStateNow.visible,
                        desktopModeEnabled,
                        desktopFloaters,
                        destination,
                    ) {
                        val activeIds = resolveDesktopDockActiveIds(
                            isFlying = isFlyingNow,
                            isSeated = isSeatedNow,
                            isGroundSitting = isGroundSittingNow,
                            aoEnabled = aoProfileNow.enabled,
                            miniMapVisible = miniMapStateNow.visible,
                            desktopModeEnabled = desktopModeEnabled,
                            desktopFloaters = desktopFloaters,
                            destination = destination,
                        )
                        defaultDesktopDockButtons(activeIds = activeIds)
                    }
                    val desktopChrome = DesktopChromeState(
                        enabled = desktopModeEnabled,
                        floaters = desktopFloaters,
                        dockButtons = desktopDockButtons,
                        camHudActive = desktopCameraHudVisible,
                        canUndoBuild = buildUndoRedoNow.canUndo,
                        canRedoBuild = buildUndoRedoNow.canRedo,
                        clockText = desktopClockText,
                        onToggleFloater = toggleDesktopFloater,
                        onFloaterPillClick = clickDesktopFloaterPill,
                        onMenuAction = dispatchDesktopMenuAction,
                        onSendNearbyChat = { message ->
                            dispatchDesktopNearbyChat(
                                host = host,
                                raw = message,
                                scope = desktopChatScope,
                                context = rootContext,
                            )
                        },
                        onToggleCamHud = {
                            host.toggleDesktopCameraHudVisible()
                            if (host.desktopCameraHudVisible.value) {
                                val _ = host.requestAppNavigation(tab = "WORLD")
                            }
                        },
                        onDockButtonClick = { buttonId ->
                            dispatchDesktopMenuAction(resolveDesktopDockAction(buttonId))
                        },
                        shortcutGating = DesktopShortcutGatingState(
                            textInputFocused = shortcutTextInputFocused,
                            hasOpenShellModal = hasOpenModal,
                            hasOpenWorldOverlay = hasOpenWorldOverlay,
                        ),
                        onPreviewShortcutKeyEvent = handleShellPreviewKeyEvent,
                        isTextInputFocused = { host.worldInput.textInputFocused },
                        hasOpenModal = { hasOpenModalState.value },
                        hasOpenWorldOverlay = { host.worldInput.overlayOpen },
                        menuBarActivationNonce = desktopMenuBarActivationNonce,
                        onReleaseMenuFocus = {
                            rootFocusManager.clearFocus(force = true)
                            viewportFocusReturnNonce++
                        },
                    )
                    val effectiveNavChrome = resolveEffectiveNavChrome(
                        requested = layout.navChrome,
                        keypadActive = keypadActive,
                    )
                    val isDesktopShellActive = isWide &&
                        shellSplitMode == SplitCockpitMode.DESKTOP_FLOATERS &&
                        desktopChrome.enabled
                    SideEffect { desktopShellActive = isDesktopShellActive }
                    val hostMoreHeaderInShell = shouldHostMoreHeaderInShell(
                        effectiveNavChrome = effectiveNavChrome,
                        isDesktopShellActive = isDesktopShellActive,
                        zenMode = zenMode,
                        compactPolicy = compactPolicy,
                    )
                    val chromeState =
                        ShellChromeState(
                            title = formattedTitle,
                            subtitle = residentSubtitle,
                            balance = balanceText,
                            isWide = isWide,
                            isCompactHeight = isCompactHeight,
                            isUltraCompactWidth = isUltraCompactWidth,
                            snack = snack,
                            host = host,
                            destinationBadges = destinationBadges,
                            onOpenBalance = onOpenBalancePill,
                            onOpenMyProfile = host::openOwnProfile,
                            onOpenAppearance = { showAppearanceSheet = true },
                            onLogout = host::logout,
                            selectedDestination = destination,
                            onSelectDestination = handleSelectDestination,
                            compactItems = navLayout.compactItems,
                            onOpenSettings = {
                                if (destination == NavDestination.WORLD) {
                                    openSettingsFromWorld(host, null, { returnDestination = it }, { destination = it })
                                } else {
                                    host.openSettingsRequested.value = true
                                    destination = NavDestination.MORE
                                }
                            },
                            dockedDestination = if (isSplitCockpitOpen) splitPaneTab.toDockedNavDestination() else null,
                            navLayout = navLayout,
                            layout = LocalLinkpointLayout.current,
                            look = LocalLinkpointLook.current,
                            packGeometry = packGeometry,
                            telemetry = shellTelemetry,
                            desktopChrome = desktopChrome,
                            splitMode = if (isSplitCockpitOpen || desktopModeEnabled) shellSplitMode else SplitCockpitMode.NONE,
                            isSplitCockpitOpen = isSplitCockpitOpen,
                            viewportWidthDp = maxWidth,
                            subscreenHeader = if (hostMoreHeaderInShell && destination == NavDestination.MORE) {
                                moreSubscreenHeader
                            } else {
                                null
                            },
                        )
                    val shellBody: @Composable () -> Unit = {
                        ShellBodyWithOverlayInsets(
                            host = host,
                            destination = destination,
                            shellHeight = shellHeight,
                            content = { activeContent(destination, false) { zenMode = !zenMode } },
                        )
                    }
                    val softKeyOptionsLabel = stringResource(R.string.shell_soft_key_options)
                    val softKeySelectLabel = stringResource(R.string.shell_soft_key_select)
                    val softKeyBackLabel = stringResource(R.string.shell_soft_key_back)
                    RegisterSoftKeys(
                        left = SoftKeyAction(
                            label = softKeyOptionsLabel,
                            onInvoke = {
                                if (destination != NavDestination.MORE) {
                                    handleSelectDestination(NavDestination.MORE)
                                } else {
                                    showAppearanceSheet = true
                                }
                            },
                        ),
                        center = SoftKeyAction(
                            label = softKeySelectLabel,
                            legendOnly = true,
                        ),
                        right = if (destination != NavDestination.CHAT) {
                            SoftKeyAction(
                                label = softKeyBackLabel,
                                onInvoke = { handleSelectDestination(NavDestination.CHAT) },
                            )
                        } else {
                            null
                        },
                    )
                    val moreSubscreenHeaderHost: ((ShellSubscreenHeader?) -> Unit)? =
                        remember(hostMoreHeaderInShell) {
                            if (hostMoreHeaderInShell) {
                                { header -> moreSubscreenHeader = header }
                            } else {
                                null
                            }
                        }
                    CompositionLocalProvider(
                        LocalShellTopOverlayInsetReporter provides { shellTopOverlayInsetDp = it },
                        LocalMoreSubscreenHeaderHost provides moreSubscreenHeaderHost,
                        LocalShellCompactHeightPolicy provides compactPolicy,
                    ) {
                        LinkpointNavChromeShell(
                            navChrome = layout.navChrome,
                            state = chromeState,
                            content = shellBody,
                        )
                    }
                }
            }
            if (!isInPictureInPictureMode) {
                HingeSafeOverlayFrame(
                    verticalAnchor = HingeSafeOverlayVerticalAnchor.TOP,
                    paneContentAlignment = Alignment.TopCenter,
                    modifier = Modifier.fillMaxSize(),
                    paneTestTag = "top_overlay_stack_pane",
                ) { overlayMetrics ->
                    TopOverlayStack(
                        host = host,
                        privacyShield = privacyShield,
                        topChromeInsetDp = if (!zenMode) shellTopOverlayInsetDp else 0.dp,
                        maxHeightDp = if (
                            overlayMetrics.isConstrained &&
                            overlayMetrics.postureKind == DevicePostureKind.TABLETOP
                        ) {
                            overlayMetrics.paneHeightDp
                        } else {
                            Dp.Unspecified
                        },
                    )
                }
            }
        }

        if (!isInPictureInPictureMode && showAppearanceSheet) {
            AppearanceBottomSheet(host = host, onDismiss = { showAppearanceSheet = false })
        }
        if (!isInPictureInPictureMode && showBalanceDialog) {
            BalanceAndPaymentsDialog(
                host = host,
                onDismiss = { showBalanceDialog = false },
                onOpenTransactions = {
                    showBalanceDialog = false
                    handleSelectDestination(NavDestination.TRANSACTIONS)
                },
            )
        }
        if (!isInPictureInPictureMode) {
            RootModalDialogs(
                host = host,
                abuseReportTarget = abuseReportTarget,
                inventoryShareTarget = inventoryShareTarget,
            )
        }
        RootNotificationDrawerHost(
            host = host,
            onOpenSettings = {
                host.closeNotificationDrawer()
                host.openSettingsTargetKey.value = SETTINGS_NOTIFICATIONS_PANEL_KEY
                host.openSettingsRequested.value = true
                destination = NavDestination.MORE
            },
        )
        val showPlacesDrawer by host.placesDrawerOpen.collectAsStateWithLifecycle()
        if (shouldShowRootPlacesDrawerOverlay(placesDrawerOpen = showPlacesDrawer, destination = destination)) {
            PlacesDrawer(host = host, onDismiss = host::closePlacesDrawer)
        }
        SimulatorAlertModalDialog(host)
        LoadUrlCautionModal(host)
        InboundShareDestinationSheet(host)
    }
}

@Composable
private fun RootPendingNavigationEffects(
    host: ViewerHost,
    onNavigate: (NavDestination) -> Unit,
) {
    val pendingMapRegionQuery by host.pendingMapRegionQuery.collectAsStateWithLifecycle()
    val pendingOpenEepEditor by host.pendingOpenEepEditor.collectAsStateWithLifecycle()
    val pendingOpenLinkManager by host.pendingOpenLinkManager.collectAsStateWithLifecycle()
    LaunchedEffect(pendingMapRegionQuery) {
        if (!pendingMapRegionQuery.isNullOrBlank()) {
            onNavigate(NavDestination.MAP)
        }
    }
    LaunchedEffect(pendingOpenEepEditor) {
        if (pendingOpenEepEditor) {
            onNavigate(NavDestination.WORLD)
        }
    }
    LaunchedEffect(pendingOpenLinkManager) {
        if (pendingOpenLinkManager != null) {
            onNavigate(NavDestination.INVENTORY)
        }
    }
}

internal fun openSettingsFromWorld(
    host: ViewerHost,
    targetKey: String? = null,
    onSetReturnDestination: (NavDestination) -> Unit,
    onNavigate: (NavDestination) -> Unit,
) {
    onSetReturnDestination(NavDestination.WORLD)
    if (targetKey != null) {
        host.openSettingsTargetKey.value = targetKey
    }
    host.openSettingsRequested.value = true
    onNavigate(NavDestination.MORE)
}

@Composable
private fun RootNotificationDrawerHost(
    host: ViewerHost,
    onOpenSettings: () -> Unit,
) {
    val showNotificationDrawer by host.notificationDrawerOpen.collectAsStateWithLifecycle()
    if (showNotificationDrawer) {
        NotificationCenterDrawer(
            host = host,
            onDismiss = host::closeNotificationDrawer,
            onOpenFullScreen = {
                host.notificationDrawerOpen.value = false
                host.requestAppNavigation(tab = "MORE", moreScreen = "NOTICES")
            },
            onOpenNotificationSettings = onOpenSettings,
        )
    }
}

internal fun shouldSuppressFloatingTeleportError(
    currentDestination: NavDestination,
    activeMoreSubscreen: String?,
): Boolean = currentDestination == NavDestination.MAP ||
    (currentDestination == NavDestination.MORE && activeMoreSubscreen == MoreScreen.TELEPORT.name)

@Composable
private fun BoxScope.RootModalAndStatusOverlays(
    host: ViewerHost,
    isZen: Boolean,
    currentDestination: NavDestination,
    snack: SnackbarHostState,
    onNavigateToMore: () -> Unit,
) {
    val session = host.session
    val context = LocalContext.current
    val recentTeleportLocations by host.recentTeleportLocations.collectAsStateWithLifecycle()
    val teleportState by session.teleportSession.collectAsStateWithLifecycle()
    val activeMoreSubscreen by host.activeMoreSubscreen.collectAsStateWithLifecycle()
    val hopItineraryState by host.hopItineraryController.state.collectAsStateWithLifecycle()
    val canSkipAndRetryLater = remember(teleportState, hopItineraryState) {
        host.hopItineraryController.canSkipAndRetryLater(teleportState)
    }
    val suppressFloatingTeleportError = shouldSuppressFloatingTeleportError(
        currentDestination = currentDestination,
        activeMoreSubscreen = activeMoreSubscreen,
    )
    HingeSafeOverlayFrame(
        verticalAnchor = HingeSafeOverlayVerticalAnchor.TOP,
        paneContentAlignment = Alignment.TopCenter,
        modifier = Modifier.fillMaxSize(),
        paneTestTag = "teleport_banner_overlay_pane",
    ) { overlayMetrics ->
        TeleportModalSheet(
            session = session,
            recentLocations = recentTeleportLocations,
            onSelectRecentLocation = { host.teleportToHistoryLocation(it) },
            onClearRecentHistory = { clearRecentTeleportHistoryWithUndo(host, context, snack) },
            onRaiseMaturityAndRetry = { host.raiseAccountMaturityAndRetryTeleport() },
            onOpenMaturitySettings = {
                session.cancelTeleportSession()
                host.openSettingsTargetKey.value = SETTINGS_MATURITY_PANEL_KEY
                host.openSettingsRequested.value = true
                onNavigateToMore()
            },
            canSkipAndRetryLater = canSkipAndRetryLater,
            onSkipAndRetryLater = {
                val _ = host.hopItineraryController.skipAndRetryLaterCurrentStop()
            },
            suppressErrorBanner = suppressFloatingTeleportError,
            maxHeightDp = if (
                overlayMetrics.isConstrained &&
                overlayMetrics.postureKind == DevicePostureKind.TABLETOP
            ) {
                overlayMetrics.paneHeightDp
            } else {
                Dp.Unspecified
            },
        )
    }
    HingeSafeOverlayFrame(
        verticalAnchor = HingeSafeOverlayVerticalAnchor.TOP,
        paneContentAlignment = Alignment.TopCenter,
        modifier = Modifier.fillMaxSize(),
        paneTestTag = "autopilot_chip_overlay_pane",
    ) {
        RootAutoPilotChipOverlay(
            isZen = isZen,
            destination = currentDestination,
            host = host,
        )
    }
    val posture = LocalWindowPosture.current
    SystemDialogSheetHost(
        host = host,
        modifier = if (posture.isBook || posture.isTabletop) {
            Modifier.fillMaxSize()
        } else {
            Modifier.align(Alignment.BottomCenter)
        },
        isZen = isZen,
        renderPaymentModal = { target ->
            LindenPaymentModal(
                host = host,
                target = target,
                onDismiss = host::dismissPaymentModal,
            )
        },
    )
    val mediaFilterSnapshot by host.mediaDomainFilter.collectAsStateWithLifecycle()
    mediaFilterSnapshot.activePrompt?.let { prompt ->
        MediaFilterConsentDialog(
            prompt = prompt,
            onDecision = { decision ->
                host.respondToMediaFilterPrompt(prompt.domain, decision)
            },
        )
    }
}

@Composable
private fun RootAutoPilotChipOverlay(
    isZen: Boolean,
    destination: NavDestination,
    host: ViewerHost,
    modifier: Modifier = Modifier,
) {
    if (!shouldShowRootAutoPilotChip(isZen = isZen, destination = destination)) return
    val session = host.session
    val autoPilot by session.autoPilot.collectAsStateWithLifecycle()
    val context = LocalContext.current
    AutoPilotFloatingChip(
        autoPilot = autoPilot,
        onStop = { session.stopAutoPilot(context.getString(R.string.world_chat_status_autopilot_stopped)) },
        modifier = modifier,
    )
}

@Composable
private fun RootModalDialogs(
    host: ViewerHost,
    abuseReportTarget: ViewerHost.AbuseReportTarget?,
    inventoryShareTarget: ViewerHost.InventoryShareTarget?,
) {
    abuseReportTarget?.let { target ->
        ReportAbuseDialog(
            host = host,
            target = target,
            onDismiss = host::dismissAbuseReport,
        )
    }
    inventoryShareTarget?.let { target ->
        InventorySharePickerSheet(
            host = host,
            target = target,
            onDismiss = host::dismissInventorySharePicker,
        )
    }
    ExternalTeleportConfirmDialog(host)
    PreTeleportReadinessSheet(host)
    ExternalLocalRegionPairingDialog(host)
    CrossGridReminderTeleportConfirmDialog(host)
    val hopItineraryState by host.hopItineraryController.state.collectAsStateWithLifecycle()
    hopItineraryState.pendingCrossGridStop?.let { crossGridPrompt ->
        CrossGridHopStopConfirmDialog(
            prompt = crossGridPrompt,
            onConfirm = host.hopItineraryController::confirmCrossGridStopTeleport,
            onDismiss = host.hopItineraryController::dismissCrossGridStopTeleport,
        )
    }
    UriChatCommandConfirmDialog(host)
    UriRoutineTriggerConfirmDialog(host)
    UriGroupInspectorDialog(host)
    UriParcelInspectorDialog(host)
    UriAgentActionConfirmSheetHost(host)
    UriObjectImInfoSheetHost(host)
    UriExperienceInspectorSheetHost(host)
    UriClassifiedInspectorSheetHost(host)
    UriEventInspectorSheetHost(host)
    UriSpatialPinImportSheetHost(host)
}

@Composable
internal fun RootSplitCockpitContent(
    host: ViewerHost,
    splitMode: SplitCockpitMode,
    currentPosture: WindowPostureState,
    containerOriginInWindow: Offset,
    containerMaxWidthPx: Float,
    containerMaxHeightPx: Float,
    worldWeight: Float,
    dockedWeight: Float,
    mountWorldViewport: Boolean,
    splitPaneTab: SplitCockpitPane,
    focusRequestNonce: Int = 0,
    onReturnFocusToViewport: (() -> Unit)? = null,
    onSelectSplitPaneTab: (SplitCockpitPane) -> Unit,
    onCollapseSplitCockpit: () -> Unit,
    onNavigateToDestination: (NavDestination) -> Unit,
    onNavigateToMoreSubscreen: (String) -> Unit,
    toggleZen: () -> Unit,
    worldViewport: @Composable (Boolean, Boolean, () -> Unit, () -> Unit) -> Unit,
) {
    val dockedNavDest = splitPaneTab.toDockedNavDestination()
    val moreSubscreenKey = splitPaneTab.toMoreSubscreenKey()
    val layoutDirection = LocalLayoutDirection.current
    val isVerticalSplit = splitMode == SplitCockpitMode.TABLETOP || splitMode == SplitCockpitMode.PORTRAIT_STACKED
    val expandFullScreen: (() -> Unit)? =
        when {
            dockedNavDest != null -> {
                { onNavigateToDestination(dockedNavDest) }
            }

            moreSubscreenKey != null -> {
                { onNavigateToMoreSubscreen(moreSubscreenKey) }
            }

            else -> null
        }
    val imeVisible = rememberImeVisible()
    var primaryPaneHasFocus by remember { mutableStateOf(false) }
    var secondaryPaneHasFocus by remember { mutableStateOf(false) }
    val effectiveSplitWeights = resolveSplitPaneWeights(
        splitMode = splitMode,
        imeVisible = imeVisible,
        primaryFocused = primaryPaneHasFocus,
        secondaryFocused = secondaryPaneHasFocus,
        defaultPrimaryWeight = worldWeight,
        defaultSecondaryWeight = dockedWeight,
    )
    val secondarySafeAreaEdges = when {
        isVerticalSplit && imeVisible -> WindowInsetsSides.Start + WindowInsetsSides.End
        isVerticalSplit -> WindowInsetsSides.Start + WindowInsetsSides.End + WindowInsetsSides.Bottom
        imeVisible -> WindowInsetsSides.Top + WindowInsetsSides.End
        else -> WindowInsetsSides.Top + WindowInsetsSides.Bottom + WindowInsetsSides.End
    }
    FoldableTwoPaneScaffold(
        splitMode = splitMode,
        posture = currentPosture,
        containerOriginInWindow = containerOriginInWindow,
        containerWidthPx = containerMaxWidthPx,
        containerHeightPx = containerMaxHeightPx,
        primaryWeight = effectiveSplitWeights.primaryWeight,
        secondaryWeight = effectiveSplitWeights.secondaryWeight,
        structuralPrimaryWeight = worldWeight,
        structuralSecondaryWeight = dockedWeight,
        tabletopFallbackPrimaryWeight = 0.5f,
        tabletopFallbackSecondaryWeight = 0.5f,
        bookFallbackPrimaryWeight = 0.5f,
        bookFallbackSecondaryWeight = 0.5f,
        primaryContent = { paneModifier ->
            val primaryOverlay = LocalShellOverlayInsets.current
            var primaryCoveredSafeAreaSides: WindowInsetsSides? = null
            if (primaryOverlay.calculateTopPadding() > 0.dp) {
                primaryCoveredSafeAreaSides = primaryCoveredSafeAreaSides?.plus(WindowInsetsSides.Top) ?: WindowInsetsSides.Top
            }
            if (primaryOverlay.calculateStartPadding(layoutDirection) > 0.dp) {
                primaryCoveredSafeAreaSides = primaryCoveredSafeAreaSides?.plus(WindowInsetsSides.Start) ?: WindowInsetsSides.Start
            }
            if (primaryOverlay.calculateBottomPadding() > 0.dp) {
                primaryCoveredSafeAreaSides = primaryCoveredSafeAreaSides?.plus(WindowInsetsSides.Bottom) ?: WindowInsetsSides.Bottom
            }
            val primaryCoveredSafeAreaInsets = primaryCoveredSafeAreaSides?.let { safeAreaChromeInsets().only(it) }
            Box(
                paneModifier
                    .testTag("world_split_primary_pane")
                    .onFocusChanged { primaryPaneHasFocus = it.hasFocus }
                    .then(
                        if (primaryCoveredSafeAreaInsets != null) {
                            Modifier.consumeWindowInsets(primaryCoveredSafeAreaInsets)
                        } else {
                            Modifier
                        },
                    ),
            ) {
                if (mountWorldViewport) {
                    worldViewport(true, false, toggleZen) {
                        onSelectSplitPaneTab(SplitCockpitPane.CHAT)
                    }
                }
            }
        },
        secondaryContent = { paneModifier ->
            val secondaryOverlayPadding = LocalShellOverlayInsets.current
            Box(
                modifier = paneModifier
                    .testTag("world_split_secondary_pane")
                    .onFocusChanged { secondaryPaneHasFocus = it.hasFocus }
                    .padding(secondaryOverlayPadding)
                    .safeAreaChromePadding(secondarySafeAreaEdges),
            ) {
                CompositionLocalProvider(LocalShellOverlayInsets provides PaddingValues(0.dp)) {
                    AdaptiveSplitCockpitPane(
                        host = host,
                        selected = splitPaneTab,
                        onSelect = onSelectSplitPaneTab,
                        onCollapse = onCollapseSplitCockpit,
                        onExpandFullScreen = expandFullScreen,
                        isStackedVertical = isVerticalSplit,
                        focusRequestNonce = focusRequestNonce,
                        onReturnFocusToViewport = onReturnFocusToViewport,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
        },
    )
}

internal fun resolveOpenDockedPaneSound(
    wasZenMode: Boolean,
    wasSplitCockpitEnabled: Boolean,
    currentPane: SplitCockpitPane,
    targetPane: SplitCockpitPane,
): UiInteractionSound = when {
    wasZenMode || !wasSplitCockpitEnabled -> UiInteractionSound.DRAWER_OPEN
    currentPane != targetPane -> UiInteractionSound.TAB_SWITCH
    else -> UiInteractionSound.SELECTION_TICK
}

internal fun selectShellDestinationWithAudio(
    tapped: NavDestination,
    currentDestination: NavDestination,
    currentSplitPane: SplitCockpitPane,
    isSplitCockpitOpen: Boolean,
    performUiAudio: (UiInteractionSound) -> Unit,
    performHaptic: (HapticEffect) -> Unit = {},
): ShellDestinationSelectionResult {
    val resolved =
        resolveShellDestinationSelection(
            tapped = tapped,
            currentDestination = currentDestination,
            currentSplitPane = currentSplitPane,
            isSplitCockpitOpen = isSplitCockpitOpen,
        )
    if (resolved.destination != currentDestination || resolved.splitPaneTab != currentSplitPane) {
        performUiAudio(UiInteractionSound.TAB_SWITCH)
        performHaptic(HapticEffect.SELECTION_TICK)
    }
    return resolved
}

@Composable
internal fun ShellBodyWithOverlayInsets(
    host: ViewerHost,
    destination: NavDestination,
    shellHeight: Dp,
    content: @Composable () -> Unit,
) {
    val imeVisible = rememberImeVisible()
    val parcelAudioState by host.parcelAudio.state.collectAsStateWithLifecycle()
    val overlayInsets = LocalShellOverlayInsets.current
    val layoutDirection = LocalLayoutDirection.current
    val isWorld = destination == NavDestination.WORLD
    val showParcelAudioBar = ParcelAudioBarLogic.shouldShowParcelAudioBar(
        imeVisible = imeVisible,
        availableHeightDp = shellHeight,
        audioState = parcelAudioState,
    )
    if (isWorld) {
        var parcelAudioOverlayBottomPx by remember { mutableIntStateOf(0) }
        val density = LocalDensity.current
        val worldOverlayStart = overlayInsets.calculateStartPadding(layoutDirection)
        val worldOverlayTop = overlayInsets.calculateTopPadding()
        val worldOverlayEnd = overlayInsets.calculateEndPadding(layoutDirection)
        val worldOverlayBottom = overlayInsets.calculateBottomPadding()
        val effectiveWorldTopInset = if (showParcelAudioBar) {
            maxOf(worldOverlayTop, with(density) { parcelAudioOverlayBottomPx.toDp() })
        } else {
            worldOverlayTop
        }
        val worldContentOverlayInsets = if (effectiveWorldTopInset != worldOverlayTop) {
            PaddingValues(
                start = worldOverlayStart,
                top = effectiveWorldTopInset,
                end = worldOverlayEnd,
                bottom = worldOverlayBottom,
            )
        } else {
            overlayInsets
        }
        Box(Modifier.fillMaxSize()) {
            CompositionLocalProvider(LocalShellOverlayInsets provides worldContentOverlayInsets) {
                content()
            }
            if (showParcelAudioBar) {
                val layout = LocalLinkpointLayout.current
                val bookLeadingPaneWidthDp = rememberBookLeadingPaneWidthDp(rememberWindowWidthDp())
                val audioBarHorizontalMargin = if (layout.navChrome == NavChrome.LIQUID_GLASS) {
                    LpLayoutModel.geometryFor(layout.key).panelGapDp.dp
                } else {
                    0.dp
                }
                Box(
                    modifier = bookLeadingPaneOverlayHost(
                        bookLeadingPaneWidthDp = bookLeadingPaneWidthDp,
                        bookAlignment = Alignment.TopStart,
                        defaultAlignment = Alignment.TopStart,
                        startOffsetDp = worldOverlayStart,
                        verticalSafeAreaSide = if (worldOverlayTop <= 0.dp) WindowInsetsSides.Top else null,
                        applySafeAreaPadding = true,
                        startEdgeCovered = worldOverlayStart > 0.dp,
                        endEdgeCovered = worldOverlayEnd > 0.dp,
                        onSizeChanged = { parcelAudioOverlayBottomPx = it.height },
                    )
                        .fillMaxWidth()
                        .padding(
                            top = worldOverlayTop,
                            end = if (bookLeadingPaneWidthDp != null) 0.dp else worldOverlayEnd,
                        )
                        .padding(horizontal = audioBarHorizontalMargin),
                ) {
                    ParcelAudioBar(
                        host = host,
                        floatingOverlay = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }
        return
    }
    val nonWorldTopPadding = overlayInsets.calculateTopPadding()
    val nonWorldStartPadding = overlayInsets.calculateStartPadding(layoutDirection)
    val nonWorldEndPadding = overlayInsets.calculateEndPadding(layoutDirection)
    val nonWorldBottomPadding = overlayInsets.calculateBottomPadding()
    val remainingNonWorldOverlayInsets = remember(nonWorldEndPadding, nonWorldBottomPadding) {
        PaddingValues(
            start = 0.dp,
            top = 0.dp,
            end = nonWorldEndPadding,
            bottom = nonWorldBottomPadding,
        )
    }
    Column(
        Modifier
            .fillMaxSize()
            .padding(start = nonWorldStartPadding, top = nonWorldTopPadding),
    ) {
        if (showParcelAudioBar) {
            ParcelAudioBar(
                host = host,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            CompositionLocalProvider(LocalShellOverlayInsets provides remainingNonWorldOverlayInsets) {
                content()
            }
        }
    }
}

@Composable
internal fun RootDestinationBody(
    host: ViewerHost,
    currentDestination: NavDestination,
    isZen: Boolean,
    canSplit: Boolean,
    splitMode: SplitCockpitMode,
    splitCockpitEnabled: Boolean,
    mountWorldViewport: Boolean,
    pocketModeEnabled: Boolean = false,
    returnDestination: NavDestination?,
    toggleZen: () -> Unit,
    onExpandSplitCockpit: () -> Unit,
    onSelectDestination: (NavDestination) -> Unit,
    onReturnToDestination: (NavDestination) -> Unit,
    visibleNavDestinations: List<NavDestination> = NavDestination.COMPACT_ITEMS,
    worldViewport: @Composable (Boolean, Boolean, () -> Unit, () -> Unit) -> Unit,
) {
    Box(Modifier.fillMaxSize()) {
        if (currentDestination != NavDestination.WORLD && mountWorldViewport) {
            worldViewport(false, false, toggleZen) { onSelectDestination(NavDestination.CHAT) }
        }
        when (currentDestination) {
            NavDestination.CHAT -> {
                ChatScreen(host)
            }

            NavDestination.FRIENDS -> {
                PeopleHubScreen(host)
            }

            NavDestination.RADAR -> {
                RadarScreen(host)
            }

            NavDestination.GROUPS -> {
                GroupsScreen(host)
            }

            NavDestination.MAP -> {
                MapScreen(
                    host = host,
                    onOpenMaturitySettings = {
                        onSelectDestination(NavDestination.MORE)
                    },
                )
            }

            NavDestination.WORLD -> {
                if (pocketModeEnabled) {
                    PocketModeCommuterDeck(
                        host = host,
                        onOpenRadar = { onSelectDestination(NavDestination.RADAR) },
                    )
                } else {
                    val showCollapsedSplitExpand = !isZen && canSplit && !splitCockpitEnabled
                    val isVerticalSplit = splitMode == SplitCockpitMode.TABLETOP ||
                        splitMode == SplitCockpitMode.PORTRAIT_STACKED
                    val density = LocalDensity.current
                    val menuItemVerticalPadding = LocalLinkpointDensity.current.menuItemVerticalPadding
                    var measuredExpandChipHeightPx by remember { mutableIntStateOf(0) }
                    if (!showCollapsedSplitExpand || !isVerticalSplit) {
                        measuredExpandChipHeightPx = 0
                    }
                    val collapsedVerticalExpandClearance = resolveCollapsedVerticalSplitExpandHudBottomClearanceDp(
                        isZen = isZen,
                        canSplit = canSplit,
                        splitCockpitEnabled = splitCockpitEnabled,
                        splitMode = splitMode,
                        menuItemVerticalPadding = menuItemVerticalPadding,
                        measuredExpandChipHeight = with(density) { measuredExpandChipHeightPx.toDp() },
                    )
                    if (mountWorldViewport) {
                        CompositionLocalProvider(
                            LocalWorldHudExtraBottomClearance provides collapsedVerticalExpandClearance,
                        ) {
                            worldViewport(true, isZen, toggleZen) { onSelectDestination(NavDestination.CHAT) }
                        }
                    }
                    if (!isZen && canSplit && !splitCockpitEnabled) {
                        val performUiAudio = rememberUiAudioPerformer()
                        val overlayInsets = LocalShellOverlayInsets.current
                        val layoutDirection = LocalLayoutDirection.current
                        val bottomOverlayInset = overlayInsets.calculateBottomPadding()
                        val endOverlayInset = overlayInsets.calculateEndPadding(layoutDirection)
                        val expandChipModifier = Modifier
                            .align(
                                if (isVerticalSplit) {
                                    Alignment.BottomCenter
                                } else {
                                    Alignment.CenterEnd
                                },
                            )
                            .then(
                                if (isVerticalSplit) {
                                    Modifier
                                        .then(
                                            if (bottomOverlayInset <= 0.dp) {
                                                Modifier.safeAreaChromePadding(WindowInsetsSides.Bottom)
                                            } else {
                                                Modifier
                                            },
                                        )
                                        .padding(
                                            start = LocalLinkpointDensity.current.textButtonHorizontalPadding,
                                            top = menuItemVerticalPadding,
                                            end = LocalLinkpointDensity.current.textButtonHorizontalPadding,
                                            bottom = bottomOverlayInset + menuItemVerticalPadding,
                                        )
                                } else {
                                    Modifier
                                        .then(
                                            if (endOverlayInset <= 0.dp) {
                                                Modifier.safeAreaChromePadding(WindowInsetsSides.End)
                                            } else {
                                                Modifier
                                            },
                                        )
                                        .padding(
                                            start = LocalLinkpointDensity.current.textButtonHorizontalPadding,
                                            top = menuItemVerticalPadding,
                                            end = endOverlayInset + LocalLinkpointDensity.current.textButtonHorizontalPadding,
                                            bottom = menuItemVerticalPadding,
                                        )
                                },
                            )
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .onSizeChanged { size ->
                                if (isVerticalSplit && measuredExpandChipHeightPx != size.height) {
                                    measuredExpandChipHeightPx = size.height
                                }
                            }
                            .testTag("split_cockpit_expand")
                        ThemedChip(
                            label = stringResource(R.string.shell_root_split_cockpit_label),
                            icon =
                            if (isVerticalSplit) {
                                LinkpointIcons.Nav.ChevronUp
                            } else {
                                Icons.AutoMirrored.Filled.ViewSidebar
                            },
                            onClick = {
                                performUiAudio(UiInteractionSound.DRAWER_OPEN)
                                onExpandSplitCockpit()
                            },
                            playInteractionSound = false,
                            accessibilityLabel =
                            stringResource(
                                if (isVerticalSplit) {
                                    R.string.shell_root_open_bottom_cockpit
                                } else {
                                    R.string.shell_root_open_split_cockpit
                                },
                            ),
                            modifier = expandChipModifier,
                        )
                    }
                }
            }

            NavDestination.INVENTORY -> {
                InventoryScreen(host)
            }

            NavDestination.OUTFITS -> {
                OutfitsAppearanceScreen(host)
            }

            NavDestination.OBJECTS -> {
                AreaSearchWorkspaceHost(host = host, useDefaultPaddingWithoutShellOverlay = false)
            }

            NavDestination.PARCEL -> {
                ParcelAdminScreen(host)
            }

            NavDestination.TRANSACTIONS -> {
                TransactionsScreen(host)
            }

            NavDestination.MUTE_LIST -> {
                BlockedListScreen(host)
            }

            NavDestination.MORE -> {
                MoreScreen(
                    host = host,
                    returnDestination = returnDestination,
                    onReturnToDestination = onReturnToDestination,
                    visibleNavDestinations = visibleNavDestinations,
                    onSelectNavDestination = onSelectDestination,
                )
            }
        }
    }
}

@Composable
private fun RootZenExitChromePreview(
    formattedTitle: String,
    destination: NavDestination,
    alpha: Float,
    navLayout: NavigationLayoutProjection = NavigationLayoutProjection.DEFAULT,
) {
    val look = LocalLinkpointLook.current
    Column(
        modifier = Modifier
            .fillMaxSize()
            .graphicsLayer { this.alpha = alpha }
            .testTag("zen_exit_chrome_preview"),
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        ThemedSurface(
            role = ThemedSurfaceRole.PANEL,
            shape = RectangleShape,
            containerColor = MaterialTheme.colorScheme.hudOverlaySurface(look),
            useDefaultBorder = false,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .safeTopBarPadding()
                    .padding(horizontal = LocalLinkpointDensity.current.sectionSpacing, vertical = LocalLinkpointDensity.current.menuItemHorizontalPadding),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = formattedTitle,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        ThemedSurface(
            role = ThemedSurfaceRole.PANEL,
            shape = RectangleShape,
            containerColor = MaterialTheme.colorScheme.hudOverlaySurface(look),
            useDefaultBorder = false,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .safeBottomBarPadding()
                    .padding(horizontal = LocalLinkpointDensity.current.sectionSpacing, vertical = LocalLinkpointDensity.current.cardPadding),
                horizontalArrangement = Arrangement.SpaceAround,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val compactSelection = navLayout.compactSelectionFor(destination)
                navLayout.compactItems.forEach { dest ->
                    Text(
                        text = stringResource(dest.labelRes),
                        style = MaterialTheme.typography.labelMedium,
                        color = if (dest == compactSelection) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun UriChatCommandConfirmDialog(host: ViewerHost) {
    val pending by host.pendingChatCommandPrompt.collectAsStateWithLifecycle()
    val cmd = pending ?: return
    val cs = MaterialTheme.colorScheme

    ThemedDialog(
        title = stringResource(R.string.uri_chat_confirm_title),
        subtitle = stringResource(R.string.uri_chat_confirm_subtitle, cmd.channel),
        accentColor = cs.primary,
        onDismissRequest = host::dismissPendingChatCommand,
        modifier = Modifier.testTag("uri_chat_command_confirm_dialog"),
        dismissButton = {
            ThemedButton(
                onClick = host::dismissPendingChatCommand,
                variant = ThemedButtonVariant.OUTLINED,
                modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("uri_chat_command_cancel"),
            ) {
                Text(stringResource(R.string.shell_login_cancel))
            }
        },
        confirmButton = {
            ThemedButton(
                onClick = host::confirmPendingChatCommand,
                variant = ThemedButtonVariant.PRIMARY,
                modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("uri_chat_command_confirm"),
            ) {
                Text(stringResource(R.string.uri_chat_confirm_send))
            }
        },
    ) {
        Text(
            text = stringResource(R.string.uri_chat_confirm_body, cmd.channel),
            style = MaterialTheme.typography.bodySmall,
            color = cs.onSurfaceVariant,
        )
        ThemedSurface(
            shape = LocalLinkpointLook.current.cardShape,
            containerColor = cs.surfaceContainerLowest,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(
                text = cmd.message,
                style = MaterialTheme.typography.bodyMedium,
                color = cs.onSurface,
                modifier = Modifier.padding(LocalLinkpointDensity.current.cardPadding),
            )
        }
    }
}

@Composable
private fun UriRoutineTriggerConfirmDialog(host: ViewerHost) {
    val pending by host.pendingRoutineTrigger.collectAsStateWithLifecycle()
    val trigger = pending ?: return
    UriRoutineTriggerConfirmDialogContent(
        trigger = trigger,
        onDismiss = host::dismissPendingRoutineTrigger,
        onConfirm = host::confirmPendingRoutineTrigger,
    )
}

@Composable
private fun ExternalLocalRegionPairingDialog(host: ViewerHost) {
    val pending by host.pendingLocalRegionPairing.collectAsStateWithLifecycle()
    val payload = pending ?: return
    val scope = rememberCoroutineScope()
    val defaultLocalRegionName = stringResource(R.string.shell_local_region_default_name)
    app.linkpoint.viewer.ui.qr.ScannedLocalRegionConfirmDialog(
        payload = payload,
        onConfirm = {
            host.dismissLocalRegionPairing()
            scope.launch {
                try {
                    val _ = host.addCustomGrid(
                        rawUri = payload.loginUrl,
                        customLabel = payload.label ?: defaultLocalRegionName,
                        tlsFingerprintSha256 = payload.tlsFingerprintSha256,
                    )
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (_: Exception) {
                    // Best-effort custom grid save; user can still add manually from LoginScreen.
                }
            }
        },
        onDismiss = host::dismissLocalRegionPairing,
    )
}

@Composable
private fun CrossGridReminderTeleportConfirmDialog(host: ViewerHost) {
    val prompt by host.pendingCrossGridReminderTeleport.collectAsStateWithLifecycle()
    val pending = prompt ?: return
    val activeGrid by host.activeGrid.collectAsStateWithLifecycle()
    val cs = MaterialTheme.colorScheme

    ThemedDialog(
        title = stringResource(R.string.event_reminder_cross_grid_title),
        accentColor = cs.error,
        onDismissRequest = host::dismissCrossGridReminderTeleport,
        modifier = Modifier.testTag("cross_grid_reminder_teleport_dialog"),
        dismissButton = {
            ThemedButton(
                onClick = host::dismissCrossGridReminderTeleport,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("cross_grid_reminder_teleport_cancel"),
                variant = ThemedButtonVariant.OUTLINED,
            ) {
                Text(stringResource(R.string.shell_login_cancel))
            }
        },
        confirmButton = {
            ThemedButton(
                onClick = host::confirmCrossGridReminderTeleport,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("cross_grid_reminder_teleport_confirm"),
            ) {
                Text(stringResource(R.string.event_reminder_cross_grid_confirm))
            }
        },
    ) {
        Text(
            text = stringResource(
                R.string.event_reminder_cross_grid_body,
                pending.reminderGridScope,
                activeGrid.label,
            ),
            style = MaterialTheme.typography.bodyMedium,
            color = cs.onSurface,
        )
    }
}

internal fun shouldCollapseHeaderActions(
    windowClass: LinkpointWindowClass,
): Boolean = windowClass.collapseHeaderActions

internal fun shouldCollapseHeaderActions(
    screenWidthDp: Int,
    fontScale: Float,
    largeTypeEnabled: Boolean = false,
): Boolean = classifyLinkpointWindowClass(
    widthDp = screenWidthDp.toFloat(),
    heightDp = 0f,
    fontScale = fontScale,
    largeTypeEnabled = largeTypeEnabled,
).collapseHeaderActions

internal fun shouldFoldBalanceIntoOverflow(
    windowClass: LinkpointWindowClass,
    reservedLeadingWidthDp: Float = 0f,
): Boolean {
    val effectiveWidthDp = (windowClass.widthDp - reservedLeadingWidthDp.coerceAtLeast(0f)).coerceAtLeast(0f)
    return effectiveWidthDp < 360f ||
        (effectiveWidthDp < COMPACT_PHONE_MAX_WIDTH_DP && windowClass.effectiveFontScale > HEADER_COLLAPSE_FONT_SCALE_THRESHOLD)
}

internal fun shouldFoldBalanceIntoOverflow(
    screenWidthDp: Int,
    fontScale: Float = 1.0f,
    largeTypeEnabled: Boolean = false,
    reservedLeadingWidthDp: Float = 0f,
): Boolean = shouldFoldBalanceIntoOverflow(
    windowClass = classifyLinkpointWindowClass(
        widthDp = screenWidthDp.toFloat(),
        heightDp = 0f,
        fontScale = fontScale,
        largeTypeEnabled = largeTypeEnabled,
    ),
    reservedLeadingWidthDp = reservedLeadingWidthDp,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun HeaderActionIcons(
    balance: String,
    onOpenBalance: () -> Unit,
    onOpenMyProfile: () -> Unit,
    onOpenAppearance: () -> Unit,
    onLogout: () -> Unit,
    onOpenSettings: (() -> Unit)? = null,
    host: ViewerHost? = null,
    snack: SnackbarHostState? = null,
    isUltraCompactWidth: Boolean = false,
    forceCollapseSecondary: Boolean = false,
    showBalance: Boolean = true,
    showAppearance: Boolean = true,
    compactDesktop: Boolean = false,
    reservedLeadingWidthDp: Dp = 0.dp,
) {
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val coroutineScope = rememberCoroutineScope()
    val resolvedSnack = snack ?: LocalSnackbarHostState.current
    val windowClass = currentLinkpointWindowClass()
    val foldBalanceIntoOverflow =
        isUltraCompactWidth || shouldFoldBalanceIntoOverflow(
            windowClass = windowClass,
            reservedLeadingWidthDp = reservedLeadingWidthDp.value,
        )
    val collapseSecondary =
        forceCollapseSecondary ||
            shouldCollapseHeaderActions(windowClass) ||
            foldBalanceIntoOverflow
    val actionMinSize = if (compactDesktop) 32.dp else 48.dp
    val presenceStatus =
        if (host != null) {
            host.session.presenceConfig
                .collectAsStateWithLifecycle()
                .value.status
        } else {
            PresenceStatus.ONLINE
        }
    val isConnected =
        if (host != null) {
            host.session.state
                .collectAsStateWithLifecycle()
                .value == ConnectionState.CONNECTED
        } else {
            false
        }
    val disconnectedMsg = stringResource(R.string.shell_reconnecting_action_unavailable)
    val reportDisconnected: (String) -> Unit = { msg ->
        val _ = coroutineScope.launch {
            val _ = resolvedSnack?.showSnackbar(msg)
        }
    }
    val presenceDotColor =
        when (presenceStatus) {
            PresenceStatus.ONLINE -> cs.primary
            PresenceStatus.AWAY -> cs.tertiary
            PresenceStatus.BUSY -> cs.error
        }
    val presenceStatusLabel = presenceStatus.localizedLabel()
    var showAccountHub by rememberSaveable { mutableStateOf(false) }
    var showAltSwitcher by rememberSaveable { mutableStateOf(false) }
    var showPresenceDialog by rememberSaveable { mutableStateOf(false) }
    var showLogoutConfirm by rememberSaveable { mutableStateOf(false) }
    var showVoiceControls by rememberSaveable { mutableStateOf(false) }
    val companionAlts =
        if (host != null) {
            host.companionAlts.collectAsStateWithLifecycle().value
        } else {
            emptyList()
        }
    val companionUnreadCount = companionAlts.sumOf { it.unreadCount }
    val showAltMonitor =
        if (host != null) {
            host.altMonitorSheetOpen.collectAsStateWithLifecycle().value
        } else {
            false
        }
    val rootContext = LocalContext.current
    val effectiveOnOpenSettings = onOpenSettings ?: host?.let { activeHost -> { activeHost.openSettingsRequested.value = true } }

    CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides actionMinSize) {
        // Anchor 0: Global Master Audio Mute toggle (first header action across all NavChrome shells)
        if (host != null) {
            val audioSettings by host.audioSettings.collectAsStateWithLifecycle()
            MasterAudioMuteButton(
                muted = audioSettings.masterMuted,
                onToggle = host::toggleMasterMute,
                minSize = actionMinSize,
                modifier =
                Modifier
                    .padding(end = 2.dp)
                    .testTag("topbar_master_mute_button"),
            )
            val pocketModeEnabled by host.pocketModeEnabled.collectAsStateWithLifecycle()
            if (pocketModeEnabled) {
                PocketModeHeaderPill(
                    compact = false,
                    onClick = {
                        host.setPocketModeEnabled(false)
                    },
                    modifier = Modifier.padding(end = 2.dp),
                )
            }
            val privacyShield by host.privacyShieldState.collectAsStateWithLifecycle()
            if (privacyShield.isActive) {
                val recordingLockedMessage = stringResource(R.string.privacy_shield_topbar_recording_locked_snackbar)
                PrivacyShieldHeaderPill(
                    privacyShield = privacyShield,
                    compact = collapseSecondary,
                    onClick = {
                        when (
                            PrivacyShieldPolicy.handleHeaderPillTap(privacyShield) {
                                host.setPrivacyShieldManualEnabled(false)
                            }
                        ) {
                            PrivacyShieldPolicy.HeaderTapOutcome.SHOW_RECORDING_LOCKED_NOTICE -> {
                                val _ = coroutineScope.launch {
                                    val _ = resolvedSnack?.showSnackbar(recordingLockedMessage)
                                }
                            }

                            PrivacyShieldPolicy.HeaderTapOutcome.DISABLED_MANUAL,
                            PrivacyShieldPolicy.HeaderTapOutcome.NO_OP,
                            -> Unit
                        }
                    },
                    modifier = Modifier.padding(end = 2.dp),
                )
            }
        }

        var voiceStatusLabel: String? = null
        var voiceIcon = LinkpointIcons.Comms.VoiceSpeaking
        if (host != null) {
            val voice = host.session.voice
            val voiceState by voice.state.collectAsStateWithLifecycle()
            val voiceParticipants by voice.participants.collectAsStateWithLifecycle()
            val voiceMicMuted by voice.microphoneMuted.collectAsStateWithLifecycle()
            val voiceListenOnly by voice.listenOnly.collectAsStateWithLifecycle()
            val voiceModeratorMuted by voice.moderatorMuted.collectAsStateWithLifecycle()
            val voicePttEnabled by voice.pttEnabled.collectAsStateWithLifecycle()
            val voicePttActive by voice.pttActive.collectAsStateWithLifecycle()
            val activeCallLabel by host.session.activeVoiceChannelLabel.collectAsStateWithLifecycle()
            val activeSpeakers = voiceParticipants.values.count { it.speaking }
            val resolvedLabel = when (voiceState) {
                VoiceSessionState.IDLE, VoiceSessionState.CLOSED ->
                    stringResource(R.string.social_voice_pill_idle)

                VoiceSessionState.CONNECTING ->
                    stringResource(R.string.social_voice_pill_joining)

                VoiceSessionState.CLOSING ->
                    stringResource(R.string.social_voice_pill_leaving)

                VoiceSessionState.FAILED ->
                    stringResource(R.string.social_voice_pill_error)

                VoiceSessionState.CONNECTED -> when {
                    !activeCallLabel.isNullOrBlank() -> activeCallLabel.orEmpty()
                    voiceModeratorMuted -> stringResource(R.string.social_voice_pill_mod_muted)
                    voiceListenOnly -> stringResource(R.string.social_voice_pill_listen_only)
                    voicePttEnabled && !voicePttActive -> stringResource(R.string.social_voice_pill_ptt)
                    activeSpeakers > 0 -> stringResource(R.string.social_voice_pill_live_count, activeSpeakers)
                    voiceMicMuted -> stringResource(R.string.social_voice_pill_muted)
                    else -> stringResource(R.string.social_voice_pill_live)
                }
            }
            voiceStatusLabel = resolvedLabel
            voiceIcon = when (voiceState) {
                VoiceSessionState.CONNECTED -> when {
                    !activeCallLabel.isNullOrBlank() -> LinkpointIcons.Comms.VoiceCall

                    voiceMicMuted || voiceListenOnly || voiceModeratorMuted ||
                        (voicePttEnabled && !voicePttActive) -> LinkpointIcons.Media.VoiceMicOff

                    else -> LinkpointIcons.Media.VoiceMic
                }

                VoiceSessionState.CONNECTING -> LinkpointIcons.Media.AudioEqualizer

                else -> LinkpointIcons.Comms.VoiceSpeaking
            }
            if (!collapseSecondary) {
                val voiceIsLive = voiceState == VoiceSessionState.CONNECTED &&
                    !voiceMicMuted && !voiceListenOnly && !voiceModeratorMuted &&
                    (!voicePttEnabled || voicePttActive)
                val voiceIsFailed = voiceState == VoiceSessionState.FAILED
                val voiceCd = stringResource(R.string.shell_root_voice_status_cd)
                val voiceContainerColor = when {
                    voiceIsLive -> cs.primaryContainer
                    voiceIsFailed -> cs.errorContainer
                    else -> cs.surface
                }
                val voiceBorderColor = when {
                    voiceIsLive -> cs.primary
                    voiceIsFailed -> cs.error
                    else -> cs.outlineVariant
                }
                val voiceIconTint = when {
                    voiceIsLive -> cs.onPrimaryContainer
                    voiceIsFailed -> cs.onErrorContainer
                    else -> cs.onSurfaceVariant
                }
                val look = LocalLinkpointLook.current
                val layout = LocalLinkpointLayout.current
                val voiceShape = look.buttonShape
                val voiceInteractionSource = remember { MutableInteractionSource() }
                val isRetroBevel = look.usesRetroBevelChrome()
                val isSkeuomorphBevel = look.usesSkeuomorphTactileBevel()
                val voiceBevelPolarity = rememberRetroBevelPolarity(
                    look = look,
                    interactionSource = voiceInteractionSource,
                    selectedOrChecked = voiceIsLive,
                )
                val isSkeuomorphPressed = if (isSkeuomorphBevel) {
                    voiceInteractionSource.collectIsPressedAsState().value
                } else {
                    false
                }
                CompositionLocalProvider(LocalFocusRingShape provides voiceShape) {
                    Box(
                        modifier =
                        Modifier
                            .padding(end = 2.dp)
                            .defaultMinSize(minWidth = actionMinSize, minHeight = actionMinSize)
                            .minimumInteractiveComponentSize()
                            .clip(voiceShape)
                            .background(voiceContainerColor, voiceShape)
                            .then(
                                when {
                                    isRetroBevel -> Modifier.retroBevelChrome(
                                        look = look,
                                        polarity = voiceBevelPolarity,
                                    )

                                    isSkeuomorphBevel -> Modifier.roundedTactileBevel(
                                        cornerRadius = layout.cornerSmall.coerceAtLeast(8.dp),
                                        raised = !(voiceIsLive || isSkeuomorphPressed),
                                        drawRim = true,
                                        rimColor = voiceBorderColor,
                                    )

                                    else -> Modifier.themedBorder(
                                        border = look.borderStroke(voiceBorderColor),
                                        shape = voiceShape,
                                    )
                                },
                            )
                            .audioClickable(
                                interactionSource = voiceInteractionSource,
                                indication = LocalIndication.current,
                                role = Role.Button,
                                sound = null,
                                onClick = { showVoiceControls = true },
                            ).semantics(mergeDescendants = true) {
                                contentDescription = voiceCd
                                stateDescription = resolvedLabel
                            }.testTag("topbar_voice_status_button"),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = voiceIcon,
                            contentDescription = null,
                            tint = voiceIconTint,
                            modifier = Modifier.size(22.dp),
                        )
                    }
                }
            }
        }

        // Anchor 1: Compact L$ Balance pill (folded into overflow below 360dp or on compact viewports at large font scales)
        if (showBalance && !foldBalanceIntoOverflow) {
            ThemedSurface(
                role = ThemedSurfaceRole.BADGE,
                shape = MaterialTheme.shapes.extraLarge,
                containerColor = lp.hudScrim,
                borderColor = cs.primary,
                modifier = Modifier
                    .padding(end = 2.dp)
                    .minimumInteractiveComponentSize()
                    .clip(MaterialTheme.shapes.extraLarge)
                    .audioClickable(
                        role = Role.Button,
                        onClickLabel = stringResource(R.string.shell_root_refresh_balance),
                        sound = null,
                        onClick = onOpenBalance,
                    ).testTag("topbar_balance_pill"),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.listSpacing, vertical = LocalLinkpointDensity.current.microSpacing),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                ) {
                    Text(
                        text = balance,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = cs.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }

        // Anchor 1a: Active Companion Alts badge (visible when 1-2 headless alts are online)
        if (host != null && companionAlts.isNotEmpty() && !collapseSecondary) {
            CompanionAltMonitorBadge(
                activeCount = companionAlts.size,
                unreadCount = companionUnreadCount,
                onOpen = { host.openAltMonitorSheet() },
            )
        }

        if (collapseSecondary) {
            val unreadCount =
                if (host != null) {
                    host.session.unreadNotificationCount
                        .collectAsStateWithLifecycle()
                        .value
                } else {
                    0
                }
            val teleportHistory =
                host
                    ?.session
                    ?.teleportHistory
                    ?.collectAsStateWithLifecycle()
                    ?.value
            val voiceMenuLabel =
                voiceStatusLabel?.let { stringResource(R.string.shell_root_voice_menu_item, it) }
            val overflowActions =
                buildList {
                    if (showBalance && foldBalanceIntoOverflow) {
                        add(
                            OverflowMenuAction(
                                label = balance,
                                icon = LinkpointIcons.System.Wallet,
                                onClick = onOpenBalance,
                                testTag = "topbar_balance_menu_item",
                                playInteractionSound = false,
                            ),
                        )
                    }
                    if (host != null && voiceMenuLabel != null) {
                        add(
                            OverflowMenuAction(
                                label = voiceMenuLabel,
                                icon = voiceIcon,
                                onClick = { showVoiceControls = true },
                                testTag = "topbar_voice_status_menu_item",
                                playInteractionSound = false,
                            ),
                        )
                    }
                    if (host != null && companionAlts.isNotEmpty()) {
                        add(
                            OverflowMenuAction(
                                label = stringResource(R.string.alt_monitor_topbar_badge, companionAlts.size),
                                icon = LinkpointIcons.Nav.FriendsGroups,
                                onClick = { host.openAltMonitorSheet() },
                                testTag = "topbar_alt_monitor_menu_item",
                                playInteractionSound = false,
                            ),
                        )
                    }
                    if (host != null) {
                        val pocketModeActive by host.pocketModeEnabled.collectAsStateWithLifecycle()
                        add(
                            OverflowMenuAction(
                                label = stringResource(
                                    if (pocketModeActive) {
                                        R.string.pocket_mode_menu_disable
                                    } else {
                                        R.string.pocket_mode_menu_enable
                                    },
                                ),
                                icon = LinkpointIcons.Inventory.Object,
                                onClick = {
                                    val _ = host.togglePocketMode()
                                },
                                testTag = "topbar_pocket_mode_menu_item",
                            ),
                        )
                    }
                    if (host != null) {
                        add(
                            OverflowMenuAction(
                                label = topBarNotificationsLabel(unreadCount),
                                icon = LinkpointIcons.Comms.Notifications,
                                onClick = host::openNotificationDrawer,
                                testTag = "topbar_notifications_menu_item",
                                playInteractionSound = false,
                            ),
                        )
                    }
                    if (showAppearance) {
                        add(
                            OverflowMenuAction(
                                label = stringResource(R.string.shell_root_theme_and_layout),
                                icon = LinkpointIcons.System.ThemeStudio,
                                onClick = onOpenAppearance,
                                testTag = "topbar_appearance_button",
                                playInteractionSound = false,
                            ),
                        )
                    }
                    if (effectiveOnOpenSettings != null) {
                        add(buildHeaderOverflowSettingsAction(effectiveOnOpenSettings))
                    }
                    add(
                        OverflowMenuAction(
                            label = stringResource(R.string.shell_topbar_account_hub, presenceStatusLabel),
                            icon = LinkpointIcons.Avatar.AccountCircle,
                            onClick = { showAccountHub = true },
                            testTag = "topbar_account_hub_button",
                            playInteractionSound = false,
                        ),
                    )
                    if (host != null && teleportHistory != null && teleportHistory.canGoBack) {
                        add(
                            OverflowMenuAction(
                                label = stringResource(R.string.shell_topbar_teleport_back),
                                icon = LinkpointIcons.Nav.Back,
                                enabled = isConnected,
                                onClick = {
                                    val _ = runConnectedSessionAction(
                                        session = host.session,
                                        disconnectedMessage = disconnectedMsg,
                                        onDisconnected = reportDisconnected,
                                    ) {
                                        val _ = host.session.teleportBack()
                                    }
                                },
                                testTag = "topbar_overflow_tp_back",
                            ),
                        )
                    }
                    if (host != null && teleportHistory != null && teleportHistory.canGoForward) {
                        add(
                            OverflowMenuAction(
                                label = stringResource(R.string.shell_topbar_teleport_forward),
                                icon = LinkpointIcons.Nav.Forward,
                                enabled = isConnected,
                                onClick = {
                                    val _ = runConnectedSessionAction(
                                        session = host.session,
                                        disconnectedMessage = disconnectedMsg,
                                        onDisconnected = reportDisconnected,
                                    ) {
                                        val _ = host.session.teleportForward()
                                    }
                                },
                                testTag = "topbar_overflow_tp_forward",
                            ),
                        )
                    }
                }
            ThemedOverflowActionMenu(
                actions = overflowActions,
                contentDescription = stringResource(R.string.inventory_preview_more_actions),
                triggerTestTag = "topbar_more_actions_button",
                triggerMinSize = actionMinSize,
            )
        } else {
            // Anchor 1b: Notification Center Bell with unread badge across all shells
            if (host != null) {
                NotificationBellButton(
                    host = host,
                    onClick = host::openNotificationDrawer,
                    minSize = actionMinSize,
                )
            }

            // Anchor 2: Theme & Layout selector
            if (showAppearance) {
                ThemedIconButton(
                    onClick = onOpenAppearance,
                    minSize = actionMinSize,
                    playInteractionSound = false,
                    modifier = Modifier.testTag("topbar_appearance_button").minimumInteractiveComponentSize(),
                ) {
                    Icon(LinkpointIcons.System.ThemeStudio, contentDescription = stringResource(R.string.shell_root_theme_and_layout))
                }
            }

            // Anchor 3: Unified Account Hub (Avatar + Presence dot -> Profile, Presence, TP History, Alts, Log Out)
            ThemedIconButton(
                onClick = { showAccountHub = true },
                minSize = actionMinSize,
                playInteractionSound = false,
                modifier =
                Modifier
                    .testTag("topbar_account_hub_button")
                    .minimumInteractiveComponentSize(),
            ) {
                Box(contentAlignment = Alignment.BottomEnd) {
                    Icon(
                        imageVector = LinkpointIcons.Avatar.AccountCircle,
                        contentDescription = stringResource(R.string.shell_root_account_menu, presenceStatusLabel),
                    )
                    val presenceDotShape = LocalLinkpointLook.current.badgeShape
                    Box(
                        modifier =
                        Modifier
                            .size(9.dp)
                            .clip(presenceDotShape)
                            .background(presenceDotColor)
                            .themedBorder(
                                color = cs.surface,
                                width = LocalLinkpointLook.current.emphasisBorderWidth(1.5.dp),
                                shape = presenceDotShape,
                            ),
                    )
                }
            }
        }
    }

    if (showAccountHub) {
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ThemedBottomSheet(
            onDismissRequest = { showAccountHub = false },
            sheetState = sheetState,
            paneTitleText = host?.activeAccountLabel() ?: stringResource(R.string.notif_fallback_resident),
            compactHeightScrollAdaptive = false,
            modifier = Modifier.testTag("account_hub_sheet"),
            archetype = AdaptiveSheetArchetype.CONTENT_READER,
        ) {
            Column(
                modifier =
                Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = LocalLinkpointDensity.current.sectionSpacing)
                    .padding(bottom = LocalLinkpointDensity.current.controlHorizontalPadding),
                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            ) {
                // Resident Header
                val residentName = host?.activeAccountLabel() ?: stringResource(R.string.notif_fallback_resident)
                val gridLabel =
                    if (host != null) {
                        val customGrids by host.customGrids.collectAsStateWithLifecycle()
                        Grid.byKey(host.prefs.gridKey, customGrids).label
                    } else {
                        "—"
                    }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                ) {
                    Box(contentAlignment = Alignment.BottomEnd) {
                        Icon(
                            imageVector = LinkpointIcons.Avatar.AccountCircle,
                            contentDescription = null,
                            tint = cs.primary,
                            modifier = Modifier.size(38.dp),
                        )
                        val sheetDotShape = LocalLinkpointLook.current.badgeShape
                        Box(
                            modifier =
                            Modifier
                                .size(11.dp)
                                .clip(sheetDotShape)
                                .background(presenceDotColor)
                                .themedBorder(
                                    color = cs.surfaceContainerLow,
                                    width = LocalLinkpointLook.current.emphasisBorderWidth(1.5.dp),
                                    shape = sheetDotShape,
                                ),
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = residentName,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.linkpointHeading(),
                        )
                        Text(
                            text = "$gridLabel · $presenceStatusLabel · $balance",
                            style = MaterialTheme.typography.bodySmall,
                            color = cs.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    ThemedButton(
                        onClick = {
                            showAccountHub = false
                            onOpenMyProfile()
                        },
                        modifier =
                        Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("topbar_my_profile_button"),
                        variant = ThemedButtonVariant.TONAL,
                    ) {
                        Text(stringResource(R.string.shell_root_my_profile))
                    }
                }

                // Presence Quick-Switch Strip
                if (host != null) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        ThemedSectionTitle(stringResource(R.string.automation_step_presence))
                        ThemedButton(
                            onClick = {
                                showAccountHub = false
                                showPresenceDialog = true
                            },
                            modifier = Modifier.testTag("account_hub_autoreply_button"),
                            variant = ThemedButtonVariant.TEXT,
                        ) {
                            Icon(LinkpointIcons.Action.Edit, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(LocalLinkpointDensity.current.microSpacing))
                            Text(stringResource(R.string.shell_root_auto_reply))
                        }
                    }
                    FlowRow(
                        modifier =
                        Modifier
                            .fillMaxWidth()
                            .selectableGroup(),
                        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
                        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
                    ) {
                        PresenceStatus.entries.forEach { st ->
                            ThemedChip(
                                label = st.localizedShortLabel(),
                                icon = st.icon(),
                                selected = presenceStatus == st,
                                role = Role.RadioButton,
                                onClick = { host.setPresenceStatus(st) },
                                modifier = Modifier.testTag("account_hub_presence_${st.name.lowercase()}"),
                            )
                        }
                    }

                    // Pocket 3D-Off quick toggle (<= 2 taps from any foreground tab)
                    val accountHubPocketMode by host.pocketModeEnabled.collectAsStateWithLifecycle()
                    ThemedSwitchRow(
                        title = stringResource(R.string.pocket_mode_quick_prefs_title),
                        summary = stringResource(R.string.pocket_mode_quick_prefs_summary),
                        checked = accountHubPocketMode,
                        onCheckedChange = host::setPocketModeEnabled,
                        modifier = Modifier.testTag("account_hub_pocket_mode_switch"),
                    )

                    // Teleport History (only shown when Back/Forward is available)
                    val teleportHistory by host.session.teleportHistory.collectAsStateWithLifecycle()
                    if (teleportHistory.canGoBack || teleportHistory.canGoForward) {
                        ThemedSectionTitle(stringResource(R.string.shell_root_teleport_history))
                        ThemedFlowActionRow(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalSpacing = 8.dp,
                            verticalSpacing = 8.dp,
                        ) {
                            ThemedButton(
                                onClick = {
                                    showAccountHub = false
                                    val _ = runConnectedSessionAction(
                                        session = host.session,
                                        disconnectedMessage = disconnectedMsg,
                                        onDisconnected = reportDisconnected,
                                    ) {
                                        val _ = host.session.teleportBack()
                                    }
                                },
                                enabled = isConnected && teleportHistory.canGoBack,
                                modifier =
                                Modifier
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("topbar_teleport_back_button"),
                                variant = ThemedButtonVariant.OUTLINED,
                            ) {
                                Icon(
                                    LinkpointIcons.Nav.Back,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp),
                                )
                                Spacer(Modifier.width(LocalLinkpointDensity.current.compactSpacing))
                                Text(stringResource(R.string.shell_root_tp_back))
                            }
                            ThemedButton(
                                onClick = {
                                    showAccountHub = false
                                    val _ = runConnectedSessionAction(
                                        session = host.session,
                                        disconnectedMessage = disconnectedMsg,
                                        onDisconnected = reportDisconnected,
                                    ) {
                                        val _ = host.session.teleportForward()
                                    }
                                },
                                enabled = isConnected && teleportHistory.canGoForward,
                                modifier =
                                Modifier
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("topbar_teleport_forward_button"),
                                variant = ThemedButtonVariant.OUTLINED,
                            ) {
                                Text(stringResource(R.string.shell_root_tp_forward))
                                Spacer(Modifier.width(LocalLinkpointDensity.current.compactSpacing))
                                Icon(
                                    LinkpointIcons.Nav.Forward,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }
                    }

                    // Switch Alt & Quick Actions
                    val savedAccounts by host.savedAccounts.collectAsStateWithLifecycle()
                    ThemedSurface(
                        shape = MaterialTheme.shapes.medium,
                        containerColor = cs.hudOverlaySurface(LocalLinkpointLook.current),
                        border = LocalLinkpointLook.current.borderStroke(cs.outlineVariant),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            SafeListItem(
                                leadingContent = {
                                    Icon(
                                        Icons.Filled.SwitchAccount,
                                        contentDescription = null,
                                        tint = cs.primary,
                                    )
                                },
                                headlineContent = { Text(stringResource(R.string.shell_root_switch_alt_account)) },
                                supportingContent = {
                                    Text(
                                        if (savedAccounts.size > 1) {
                                            pluralStringResource(
                                                R.plurals.shell_root_saved_accounts_ready,
                                                savedAccounts.size,
                                                savedAccounts.size,
                                            )
                                        } else {
                                            stringResource(R.string.shell_root_manage_saved_accounts)
                                        },
                                    )
                                },
                                modifier =
                                Modifier
                                    .audioClickable(role = Role.Button) {
                                        showAccountHub = false
                                        showAltSwitcher = true
                                    }.testTag("topbar_alt_switcher_button"),
                            )
                            if (companionAlts.isNotEmpty()) {
                                ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
                                SafeListItem(
                                    leadingContent = {
                                        Icon(
                                            imageVector = LinkpointIcons.Nav.FriendsGroups,
                                            contentDescription = null,
                                            tint = cs.primary,
                                        )
                                    },
                                    headlineContent = { Text(stringResource(R.string.alt_monitor_title)) },
                                    supportingContent = {
                                        Text(
                                            stringResource(R.string.alt_monitor_topbar_badge_cd),
                                        )
                                    },
                                    modifier =
                                    Modifier
                                        .audioClickable(role = Role.Button) {
                                            showAccountHub = false
                                            host.openAltMonitorSheet()
                                        }.testTag("account_hub_alt_monitor_button"),
                                )
                            }
                        }
                    }
                }

                if (effectiveOnOpenSettings != null) {
                    AccountHubSettingsRecoveryCard(
                        onClick = {
                            showAccountHub = false
                            effectiveOnOpenSettings()
                        },
                    )
                }

                ThemedHorizontalDivider()

                // Separated safe Log Out footer (never accidentally tapped next to Theme)
                ThemedButton(
                    onClick = {
                        showAccountHub = false
                        showLogoutConfirm = true
                    },
                    border = LocalLinkpointLook.current.borderStroke(cs.error),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = cs.error),
                    modifier =
                    Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("topbar_logout_button"),
                    variant = ThemedButtonVariant.OUTLINED,
                ) {
                    Icon(LinkpointIcons.System.Logout, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(LocalLinkpointDensity.current.itemSpacing))
                    Text(stringResource(R.string.shell_root_log_out))
                }
            }
        }
    }

    if (showLogoutConfirm) {
        ConfirmDestructiveDialog(
            title = stringResource(R.string.shell_root_confirm_logout_title),
            message = stringResource(R.string.shell_root_confirm_logout_message),
            confirmLabel = stringResource(R.string.shell_root_log_out),
            onConfirm = {
                showLogoutConfirm = false
                onLogout()
            },
            onDismiss = { showLogoutConfirm = false },
            confirmTestTag = "topbar_logout_confirm",
        )
    }

    if (host != null && showAltSwitcher) {
        AltAccountSwitcherDialog(
            host = host,
            onOpenPresenceSettings = { showPresenceDialog = true },
            onDismiss = { showAltSwitcher = false },
        )
    }
    if (host != null && showAltMonitor) {
        val biometricUnlockEnabled by host.biometricSavedAccountUnlockEnabled.collectAsStateWithLifecycle()
        AltMonitorBottomSheet(
            host = host,
            onManageAlts = { showAltSwitcher = true },
            onPromoteAlt = { profile ->
                val hasSavedPwd = host.prefs.hasSavedPassword(profile.gridKey, profile.residentName)
                val decision = BiometricGatePolicy.evaluateSavedAccountGate(
                    enabled = biometricUnlockEnabled,
                    hasSavedCredential = hasSavedPwd,
                    capability = BiometricGate.capability(rootContext),
                )
                when (decision) {
                    GateDecision.AllowDirectly,
                    is GateDecision.FallbackUnavailable,
                    -> host.promoteCompanionToPrimary(profile)

                    GateDecision.RequirePrompt -> {
                        BiometricGate.authenticate(
                            context = rootContext,
                            title = rootContext.getString(R.string.social_alt_switch_biometric_title),
                            subtitle = rootContext.getString(
                                R.string.social_alt_switch_biometric_subtitle,
                                profile.residentName,
                            ),
                        ) { authResult ->
                            when (authResult) {
                                BiometricAuthResult.Succeeded,
                                is BiometricAuthResult.NotAvailable,
                                -> host.promoteCompanionToPrimary(profile)

                                BiometricAuthResult.Cancelled,
                                is BiometricAuthResult.Failed,
                                -> Unit
                            }
                        }
                    }
                }
            },
            onReconnectAlt = { profile, onResult ->
                val hasSavedPwd = host.prefs.hasSavedPassword(profile.gridKey, profile.residentName)
                val decision = BiometricGatePolicy.evaluateSavedAccountGate(
                    enabled = biometricUnlockEnabled,
                    hasSavedCredential = hasSavedPwd,
                    capability = BiometricGate.capability(rootContext),
                )
                when (decision) {
                    GateDecision.AllowDirectly,
                    is GateDecision.FallbackUnavailable,
                    -> onResult(host.reconnectCompanionAccount(profile))

                    GateDecision.RequirePrompt -> {
                        BiometricGate.authenticate(
                            context = rootContext,
                            title = rootContext.getString(R.string.social_alt_switch_biometric_title),
                            subtitle = rootContext.getString(
                                R.string.social_alt_switch_biometric_subtitle,
                                profile.residentName,
                            ),
                        ) { authResult ->
                            when (authResult) {
                                BiometricAuthResult.Succeeded,
                                is BiometricAuthResult.NotAvailable,
                                -> onResult(host.reconnectCompanionAccount(profile))

                                BiometricAuthResult.Cancelled,
                                is BiometricAuthResult.Failed,
                                -> Unit
                            }
                        }
                    }
                }
            },
            onDismiss = host::closeAltMonitorSheet,
        )
    }
    if (host != null && showPresenceDialog) {
        PresenceSettingsDialog(
            host = host,
            onDismiss = { showPresenceDialog = false },
        )
    }
    if (host != null && showVoiceControls) {
        val voiceSheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ThemedBottomSheet(
            onDismissRequest = { showVoiceControls = false },
            paneTitleText = stringResource(R.string.social_voice_title),
            sheetState = voiceSheetState,
            delegateHeaderFocus = true,
            compactHeightScrollAdaptive = false,
            modifier = Modifier.testTag("topbar_voice_controls_sheet"),
            archetype = AdaptiveSheetArchetype.CONTENT_READER,
        ) {
            Box(
                modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = LocalLinkpointDensity.current.screenPadding)
                    .padding(bottom = LocalLinkpointDensity.current.controlHorizontalPadding),
            ) {
                VoiceControlsSheet(
                    host = host,
                    onClose = { showVoiceControls = false },
                )
            }
        }
    }
}

/**
 * True whenever the on-screen soft keyboard (IME) is open or animating into view.
 * Mobile bottom-bar navigation shells hide their bottom dock while the IME is active so chat
 * composers and text fields sit flush above the keyboard without wasting vertical space.
 */
@Composable
internal fun rememberImeVisible(): Boolean {
    val density = LocalDensity.current
    return WindowInsets.ime.getBottom(density) > 0
}

/**
 * Applies a [Scaffold]'s inner padding, consumes those insets so system bars are never
 * double-counted, and applies [imePadding] so chat composers and text boxes ALWAYS remain
 * visibly above the on-screen soft keyboard in edge-to-edge mode.
 */
internal fun Modifier.keyboardSafeScaffoldBody(scaffoldPadding: PaddingValues): Modifier = this
    .padding(scaffoldPadding)
    .consumeWindowInsets(scaffoldPadding)
    .imePadding()
    .fillMaxSize()

@Composable
private fun topBarNotificationsLabel(unreadCount: Int): String = if (unreadCount > 0) {
    stringResource(R.string.shell_topbar_notifications_count, unreadCount)
} else {
    stringResource(R.string.shell_notification_center_notifications)
}

@Composable
internal fun HeaderActionIcons(
    state: ShellChromeState,
    forceCollapseSecondary: Boolean = false,
    showBalance: Boolean = true,
    showAppearance: Boolean = true,
    compactDesktop: Boolean = false,
    reservedLeadingWidthDp: Dp = 0.dp,
) {
    HeaderActionIcons(
        balance = state.balance,
        onOpenBalance = state.onOpenBalance,
        onOpenMyProfile = state.onOpenMyProfile,
        onOpenAppearance = state.onOpenAppearance,
        onLogout = state.onLogout,
        onOpenSettings = state.onOpenSettings,
        host = state.host,
        snack = state.snack,
        isUltraCompactWidth = state.isUltraCompactWidth,
        forceCollapseSecondary = forceCollapseSecondary,
        showBalance = showBalance,
        showAppearance = showAppearance,
        compactDesktop = compactDesktop,
        reservedLeadingWidthDp = reservedLeadingWidthDp,
    )
}

/**
 * Shared top-center overlay container that applies safe-area and IME inset padding once,
 * enables vertical scrolling when stacked overlays overflow the safe viewport, and stacks
 * active alert toasts, quick-reply toasts, and [PrivacyShieldScreenshotBanner] vertically
 * without overlapping.
 */
@Composable
internal fun TopOverlayStack(
    host: ViewerHost,
    privacyShield: PrivacyShieldState,
    modifier: Modifier = Modifier,
    topChromeInsetDp: Dp = 0.dp,
    maxHeightDp: Dp = Dp.Unspecified,
) {
    val activeAlertToasts by host.activeAlertToasts.collectAsStateWithLifecycle()
    val quickReplyItems by host.quickReplyToasts.items.collectAsStateWithLifecycle()
    val connectionState by host.session.state.collectAsStateWithLifecycle()
    val rlvaEnabled by host.rlvaEnabled.collectAsStateWithLifecycle()
    val rlvaRestrictions by host.session.rlvaRestrictions.collectAsStateWithLifecycle()
    val showScreenshotBanner = privacyShield.screenshotNoticeVisible && !privacyShield.isActive
    if (activeAlertToasts.isEmpty() && quickReplyItems.isEmpty() && !showScreenshotBanner) return

    val quickReplySendUnavailableReason = remember(
        host,
        connectionState,
        rlvaEnabled,
        rlvaRestrictions,
    ) {
        { item: app.linkpoint.viewer.QuickReplyToastItem ->
            app.linkpoint.viewer.resolveQuickReplyAvailabilityFailure(
                item = item,
                connectionState = connectionState,
                rlvaEnabled = rlvaEnabled,
                canSendIm = { targetId -> host.session.rlva.canSendIm(targetId) },
            )
        }
    }

    Column(
        modifier = modifier
            .then(
                if (maxHeightDp != Dp.Unspecified) {
                    Modifier.heightIn(max = maxHeightDp)
                } else {
                    Modifier
                },
            )
            .then(
                if (topChromeInsetDp > 0.dp) {
                    Modifier
                        .safeAreaChromePadding(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom)
                        .padding(top = topChromeInsetDp)
                } else {
                    Modifier.safeAreaChromePadding()
                },
            )
            .imePadding()
            .widthIn(max = 460.dp)
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = LocalLinkpointDensity.current.sectionSpacing, vertical = LocalLinkpointDensity.current.cardPadding)
            .testTag("top_overlay_stack"),
        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        AlertToastHost(
            host = host,
            applyTopInsetPadding = false,
        )
        QuickReplyToastHost(
            controller = host.quickReplyToasts,
            onSend = host::sendQuickReply,
            onOpen = host::openQuickReply,
            draftStore = host.chatDrafts,
            sendUnavailableReason = quickReplySendUnavailableReason,
            applyTopInsetPadding = false,
        )
        if (showScreenshotBanner) {
            PrivacyShieldScreenshotBanner(
                onEnablePrivacyShield = { host.setPrivacyShieldManualEnabled(true) },
                onDismiss = host::dismissPrivacyShieldScreenshotNotice,
                applyTopInsetPadding = false,
            )
        }
    }
}

@Composable
internal fun ShellScaffoldFrame(
    state: ShellChromeState,
    modifier: Modifier = Modifier,
    containerColor: Color = MaterialTheme.colorScheme.background,
    hideBottomBarOnWide: Boolean = true,
    hideBottomBarOnIme: Boolean = true,
    hideTopBarWhenHeaderMerged: Boolean = true,
    consumeStartInsetForRail: Boolean? = null,
    topBar: @Composable () -> Unit = {},
    bottomBar: (@Composable () -> Unit)? = null,
    showSnackbarHost: Boolean = true,
    bodyWrapper: @Composable (PaddingValues, @Composable () -> Unit) -> Unit = { pad, body ->
        Box(Modifier.keyboardSafeScaffoldBody(pad)) { body() }
    },
    content: @Composable () -> Unit,
) {
    val imeVisible = rememberImeVisible()
    val compactPolicy = rememberShellCompactHeightPolicy(state)
    val keypadActive = LocalKeypadMode.current.isKeypadActive
    val mergeHeaderIntoRail = hideTopBarWhenHeaderMerged && compactPolicy.mergeHeaderIntoRail
    val shouldConsumeStartInset = consumeStartInsetForRail ?: compactPolicy.useStartRail
    val scaffoldModifier = if (shouldConsumeStartInset) {
        modifier.consumeWindowInsets(safeAreaChromeInsets().only(WindowInsetsSides.Start))
    } else {
        modifier
    }
    Scaffold(
        modifier = scaffoldModifier,
        containerColor = containerColor,
        contentWindowInsets = safeAreaChromeInsets(),
        snackbarHost = {
            if (showSnackbarHost) {
                LinkpointSnackbarHost(
                    hostState = state.snack,
                    windowInsets = WindowInsets.ime
                        .exclude(safeAreaChromeInsets())
                        .only(WindowInsetsSides.Bottom),
                )
            }
        },
        topBar = {
            if (!mergeHeaderIntoRail) {
                topBar()
            }
        },
        bottomBar = {
            val showNavBottomBar = bottomBar != null &&
                (!hideBottomBarOnWide || !compactPolicy.hideBottomBar) &&
                (!hideBottomBarOnIme || !imeVisible)
            val showSoftKeyBar = keypadActive && !imeVisible
            if (showNavBottomBar && showSoftKeyBar) {
                Column(Modifier.fillMaxWidth()) {
                    bottomBar()
                    SoftKeyBar()
                }
            } else if (showNavBottomBar) {
                bottomBar()
            } else if (showSoftKeyBar) {
                SoftKeyBar()
            }
        },
    ) { pad ->
        val bottomChromeHeightDp = rememberPreImeBottomChromeHeightDp(
            measuredBottomPaddingDp = pad.calculateBottomPadding(),
            imeVisible = imeVisible,
            state.layout.key,
            state.packGeometry,
            compactPolicy,
            keypadActive,
            bottomBar != null,
            hideBottomBarOnWide,
            hideBottomBarOnIme,
            LocalDensity.current,
        )
        CompositionLocalProvider(LocalShellBottomChromeHeightDp provides bottomChromeHeightDp) {
            bodyWrapper(pad) {
                ShellCompactMergedHeaderContent(
                    host = state.host,
                    merged = mergeHeaderIntoRail,
                    content = content,
                )
            }
        }
    }
}

@Composable
internal fun ShellHeaderRow(
    state: ShellChromeState,
    modifier: Modifier = Modifier,
    titleText: String = state.title,
    titleContentDescription: String? = null,
    titleSemanticText: String? = null,
    subtitleText: String = state.subtitle,
    titleStyle: androidx.compose.ui.text.TextStyle = MaterialTheme.typography.titleMedium,
    titleColor: Color = Color.Unspecified,
    titleFontWeight: FontWeight? = null,
    titleLetterSpacing: androidx.compose.ui.unit.TextUnit = androidx.compose.ui.unit.TextUnit.Unspecified,
    titleTextAlign: TextAlign? = null,
    subtitleStyle: androidx.compose.ui.text.TextStyle = MaterialTheme.typography.labelSmall,
    subtitleColor: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    subtitleFontWeight: FontWeight? = null,
    leadingContent: (@Composable () -> Unit)? = null,
    trailingActions: @Composable () -> Unit = { HeaderActionIcons(state) },
    minHeight: Dp = state.packGeometry.toolbarHeightDp.dp,
    collapseToSingleLine: Boolean = state.isCompactHeight,
) {
    val compactHeight = collapseToSingleLine
    val density = LocalDensity.current
    val effectiveFontScale = currentEffectiveFontScale().coerceAtLeast(1f)
    val scaledTitleLineHeightDp = with(density) {
        val lineHeight = titleStyle.lineHeight
        when {
            lineHeight.isSp -> lineHeight.toDp()
            titleStyle.fontSize.isSp -> titleStyle.fontSize.toDp() * 1.25f
            else -> 0.dp
        }
    }
    val baseCompactMinHeight = minOf(SHELL_COMPACT_HEADER_MIN_HEIGHT, minHeight)
    val compactMinHeight = (baseCompactMinHeight * effectiveFontScale)
        .coerceAtLeast(scaledTitleLineHeightDp)
    val compactMaxHeight = (SHELL_COMPACT_HEADER_MAX_HEIGHT * effectiveFontScale)
        .coerceAtLeast(compactMinHeight)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .then(
                if (compactHeight) {
                    modifier.heightIn(
                        min = compactMinHeight,
                        max = compactMaxHeight,
                    )
                } else {
                    Modifier
                        .heightIn(min = minHeight)
                        .then(modifier)
                },
            ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        leadingContent?.invoke()
        Column(
            modifier = Modifier
                .weight(1f)
                .clipToBounds()
                .testTag("shell_header_title_slot"),
        ) {
            ShellTitleHeading(
                text = titleText,
                modifier = if (titleTextAlign != null) Modifier.fillMaxWidth() else Modifier,
                style = titleStyle,
                color = titleColor,
                fontWeight = titleFontWeight,
                letterSpacing = titleLetterSpacing,
                textAlign = titleTextAlign,
                contentDescription = titleContentDescription,
                semanticText = titleSemanticText,
            )
            if (!compactHeight && subtitleText.isNotBlank()) {
                Text(
                    text = subtitleText,
                    style = subtitleStyle,
                    color = subtitleColor,
                    fontWeight = subtitleFontWeight,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Spacer(Modifier.width(LocalLinkpointLook.current.densityTokens.listSpacing))
        trailingActions()
    }
}

/** Dispatches the active [NavChrome] to its corresponding Linkpoint layout shell. */
@Composable
internal fun LinkpointNavChromeShell(
    navChrome: NavChrome,
    state: ShellChromeState,
    content: @Composable () -> Unit,
) {
    val keypadActive = LocalKeypadMode.current.isKeypadActive
    val effectiveNavChrome = resolveEffectiveNavChrome(requested = navChrome, keypadActive = keypadActive)
    val effectiveState = if (keypadActive && state.isWide) state.copy(isWide = false) else state
    if (
        effectiveState.isDesktopMode &&
        effectiveNavChrome != NavChrome.WIN95_CLASSIC &&
        effectiveNavChrome != NavChrome.WINAMP_CLASSIC
    ) {
        DesktopWorkspaceShell(state = effectiveState, content = content)
        return
    }
    when (effectiveNavChrome) {
        NavChrome.LCARS_SPLIT_FRAME -> {
            LcarsSplitFrameShell(
                state = effectiveState,
                host = effectiveState.host,
                content = content,
            )
        }

        NavChrome.TOP_PIVOT -> {
            MetroPivotShell(state = effectiveState, content = content)
        }

        NavChrome.LEFT_RAIL -> {
            RuleAndRailShell(state = effectiveState, content = content)
        }

        NavChrome.BOTTOM_TERMINAL -> {
            TerminalWireframeShell(state = effectiveState, content = content)
        }

        NavChrome.BOTTOM_EDITORIAL -> {
            PressEditorialShell(state = effectiveState, content = content)
        }

        NavChrome.BOTTOM_DOCK -> {
            PolishedGlassShell(state = effectiveState, content = content)
        }

        NavChrome.ORBITAL_HUD -> {
            OrbitalHudShell(state = effectiveState, content = content)
        }

        NavChrome.COMPACT_DOCK -> {
            CompactDockShell(state = effectiveState, content = content)
        }

        NavChrome.PIP_BOY -> {
            PipBoyConsoleShell(state = effectiveState, content = content)
        }

        NavChrome.STARGATE_COMMAND -> {
            StargateCommandShell(state = effectiveState, content = content)
        }

        NavChrome.LIQUID_GLASS -> {
            LiquidGlassShell(state = effectiveState, content = content)
        }

        NavChrome.M3_EXPRESSIVE -> {
            M3ExpressiveShell(state = effectiveState, content = content)
        }

        NavChrome.WINAMP_CLASSIC -> {
            WinampClassicShell(state = effectiveState, content = content)
        }

        NavChrome.WIN95_CLASSIC -> {
            Win95ClassicShell(state = effectiveState, content = content)
        }

        NavChrome.FRUTIGER_AERO -> {
            FrutigerAeroShell(state = effectiveState, content = content)
        }

        NavChrome.PSP_XMB -> {
            PspXmbShell(state = effectiveState, content = content)
        }

        NavChrome.MAC_AQUA -> {
            MacAquaShell(state = effectiveState, content = content)
        }

        NavChrome.SWISS_GRID -> {
            SwissGridShell(state = effectiveState, content = content)
        }

        NavChrome.BRUTALIST -> {
            BrutalistShell(state = effectiveState, content = content)
        }

        NavChrome.SKEUOMORPH -> {
            SkeuomorphShell(state = effectiveState, content = content)
        }

        NavChrome.CYBERPUNK -> {
            CyberpunkShell(state = effectiveState, content = content)
        }
    }
}

/** 1. Polished / Glass: rounded floating pill dock on mobile, sleek edge-docked side rail on wide screens. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PolishedGlassShell(
    state: ShellChromeState,
    content: @Composable () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val glassEnabled = LocalGlassEffectsEnabled.current
    val isFrosted = state.look.surfaceTreatment == SurfaceTreatment.FROSTED && glassEnabled
    val chromeFg = if (isFrosted) state.look.liquidGlassForeground else cs.onSurface
    val chromeSecondaryFg = if (isFrosted) state.look.liquidGlassSecondaryForeground else cs.onSurfaceVariant
    val navShape = state.look.navIndicatorShape
    val spacingUnit = state.layout.spacingUnit
    val packGeometry = state.packGeometry
    val panelGap = packGeometry.panelGapDp.dp
    val dockBarHeight = packGeometry.dockBarHeightDp.dp
    val chromeBorder = state.look.panelBorder
    val chromeRuleWidth = resolveShellRuleWidth(state.layout.borderWidth)
    val chromeElevation = resolveShellChromeElevation(
        shadowPolicy = state.look.shadowPolicy,
        cardElevation = state.look.cardElevation,
        surfaceTreatment = state.look.surfaceTreatment,
        glassEnabled = glassEnabled,
    )
    val compactPolicy = rememberShellCompactHeightPolicy(state)
    val railBaseGap = (panelGap * 0.5f).coerceIn(0.dp, 6.dp)
    val railBudget = resolveCompactDockRailChromeBudget(
        baseGap = railBaseGap,
        mergeHeaderIntoRail = compactPolicy.mergeHeaderIntoRail,
        dividerThickness = chromeRuleWidth,
    )
    val imeVisible = rememberImeVisible()
    val density = LocalDensity.current
    val layoutDirection = LocalLayoutDirection.current
    val keypadActive = LocalKeypadMode.current.isKeypadActive
    val showSoftKeyBar = keypadActive && !imeVisible
    val showBottomDock = !compactPolicy.hideBottomBar && !imeVisible
    val bookLeadingPaneWidthDp = rememberBookLeadingPaneWidthDp(state.viewportWidthDp)
    val bookDockWidthDp = if (!compactPolicy.useStartRail) bookLeadingPaneWidthDp else null
    val forceScrollBookDock = bookDockWidthDp != null && shouldScrollCompactNavBar(
        windowWidthDp = bookDockWidthDp,
        fontScale = currentEffectiveFontScale(),
    )
    var bottomDockHeightPx by remember { mutableIntStateOf(0) }
    var startRailWidthPx by remember { mutableIntStateOf(0) }
    val bottomOverlayInsetDp = if (showBottomDock) with(density) { bottomDockHeightPx.toDp() } else 0.dp
    val overlayInsets = remember(bottomOverlayInsetDp) {
        PaddingValues(bottom = bottomOverlayInsetDp)
    }
    val dockFallbackBorder = chromeBorder ?: LocalLinkpointLook.current.borderStroke(
        cs.outlineVariant,
        width = chromeRuleWidth,
    )
    val dockBorder = resolveChromeSurfaceBorder(
        pack = state.layout,
        border = dockFallbackBorder,
        glassEnabled = glassEnabled,
    )
    Row(Modifier.fillMaxSize().background(cs.background)) {
        if (compactPolicy.useStartRail) {
            DecoratedScrollableShellRail(
                color = cs.surfaceContainer,
                contentColor = chromeFg,
                baseWidth = resolvePackRailBaseWidth(packGeometry),
                applySurfaceTreatment = true,
                modifier = Modifier
                    .onSizeChanged { startRailWidthPx = it.width }
                    .testTag("shell_polished_rail"),
                // guardrail-allow-literal-content-padding: layout pack density clamp bounds
                contentPadding = PaddingValues(
                    horizontal = (spacingUnit * 0.5f).coerceIn(4.dp, 8.dp),
                    vertical = (spacingUnit * 0.75f).coerceIn(6.dp, 10.dp),
                ),
                baseGap = railBaseGap,
                itemCount = state.navLayout.wideItems.size,
                baseItemHeight = 64.dp,
                baseHeaderHeight = railBudget.baseHeaderHeight,
                minHeaderHeight = railBudget.minHeaderHeight,
                extraFixedHeight = railBudget.extraFixedHeight,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                val isCompressed = state.isCompactHeight || fitMetrics.compressionPass > 0
                val itemVerticalPadding = when {
                    isCompressed -> 2.dp
                    fitMetrics.itemHeight < 54.dp -> 4.dp
                    else -> 8.dp
                }
                if (compactPolicy.mergeHeaderIntoRail) {
                    ShellCompactRailHeaderSection(state = state)
                    ThemedHorizontalDivider(
                        thickness = chromeRuleWidth,
                        color = resolveLiquidGlassRailDividerColor(
                            colorScheme = cs,
                            look = state.look,
                            glassEnabled = glassEnabled,
                        ),
                        modifier = Modifier.testTag("shell_polished_rail_header_divider"),
                    )
                }
                val activeRailTabColors = cs.opaqueContainerColors(ContainerTone.PRIMARY)
                for (dest in state.navLayout.wideItems) {
                    val active = state.isDestinationActive(dest)
                    val badgeCount = state.badgeCount(dest)
                    val pillBg = if (active) activeRailTabColors.container else Color.Transparent
                    val pillFg = if (active) activeRailTabColors.content else chromeSecondaryFg
                    val itemModifier = Modifier
                        .fillMaxWidth()
                        .minimumInteractiveComponentSize()
                        .defaultMinSize(minWidth = 48.dp)
                        .railItemModifier(selected = active, destination = dest)
                        .clip(navShape)
                        .background(pillBg, navShape)
                        .shellTabSelectable(
                            selected = active,
                            shape = navShape,
                            onClick = { state.onSelectDestination(dest) },
                        )
                        .shellChatDropTarget(state, dest, navShape)
                        .padding(
                            vertical = itemVerticalPadding,
                            horizontal = if (isCompressed) 2.dp else LocalLinkpointDensity.current.microSpacing,
                        )
                        .testTag("nav_tab_${dest.testTagKey}")
                    ShellVerticalRailItemContent(
                        destination = dest,
                        badgeCount = badgeCount,
                        active = active,
                        isCompressed = isCompressed,
                        iconTint = pillFg,
                        labelText = localizedTabLabel(dest, useRailLabel = true),
                        modifier = itemModifier,
                        iconSize = if (isCompressed) 18.dp else 20.dp,
                        labelColor = pillFg,
                        uncompressedVerticalSpacing = 2.dp,
                        useRowWhenCompressed = true,
                    )
                }
            }
            ThemedVerticalDivider(thickness = chromeRuleWidth)
        }
        ShellScaffoldFrame(
            state = state,
            modifier = Modifier.weight(1f),
            containerColor = cs.background,
            showSnackbarHost = false,
            topBar = {
                ShellTopBarFrame(
                    host = state.host,
                    applySurfaceTreatment = true,
                    containerColor = cs.surfaceContainer,
                    contentColor = chromeFg,
                ) {
                    val subscreenHeader = state.subscreenHeader
                    ShellHeaderRow(
                        state = state,
                        titleText = subscreenHeader?.title ?: state.title,
                        subtitleText = if (subscreenHeader != null) "" else state.subtitle,
                        titleStyle = MaterialTheme.typography.titleMedium,
                        titleColor = chromeFg,
                        titleLetterSpacing = state.layout.headerLetterSpacing.sp,
                        subtitleStyle = MaterialTheme.typography.labelSmall,
                        subtitleColor = chromeSecondaryFg,
                        leadingContent = if (subscreenHeader != null) {
                            {
                                ThemedIconButton(
                                    onClick = subscreenHeader.onBack,
                                    modifier = Modifier
                                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                        .testTag("more_back_button"),
                                ) {
                                    Icon(
                                        LinkpointIcons.Nav.Back,
                                        stringResource(R.string.shell_more_back_cd),
                                    )
                                }
                            }
                        } else {
                            null
                        },
                        trailingActions = {
                            if (subscreenHeader?.returnToTabLabel != null && subscreenHeader.onReturnToTab != null) {
                                ThemedChip(
                                    onClick = subscreenHeader.onReturnToTab,
                                    label = { Text(subscreenHeader.returnToTabLabel) },
                                    respectLookChips = true,
                                    modifier = Modifier
                                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                        .testTag("more_return_tab_chip"),
                                )
                            } else {
                                HeaderActionIcons(state)
                            }
                        },
                        minHeight = packGeometry.toolbarHeightDp.dp,
                        collapseToSingleLine = rememberShouldCollapseShellHeader(compactPolicy, state),
                        modifier = Modifier.padding(
                            start = if (subscreenHeader != null) LocalLinkpointDensity.current.microSpacing else LocalLinkpointDensity.current.screenPadding,
                            end = LocalLinkpointDensity.current.microSpacing,
                        ),
                    )
                }
            },
            bottomBar = null,
            bodyWrapper = { pad, body ->
                val bodyPadding = if (showBottomDock && !showSoftKeyBar) {
                    PaddingValues(
                        start = pad.calculateStartPadding(layoutDirection),
                        top = pad.calculateTopPadding(),
                        end = pad.calculateEndPadding(layoutDirection),
                        bottom = 0.dp,
                    )
                } else {
                    pad
                }
                val coveredSafeAreaSides = resolveFloatingChromeCoveredSafeAreaSides(
                    hasBottomOverlayInset = showBottomDock && !showSoftKeyBar && bottomOverlayInsetDp > 0.dp,
                    bottomCoversLeadingPaneOnly = bookDockWidthDp != null,
                )
                val coveredSafeAreaInsets = coveredSafeAreaSides?.let { safeAreaChromeInsets().only(it) }
                val hasFloatingBottomDockPreIme = !compactPolicy.hideBottomBar && !keypadActive
                val effectiveBottomChromeHeightDp = if (hasFloatingBottomDockPreIme) {
                    0.dp
                } else {
                    LocalShellBottomChromeHeightDp.current
                }
                Box(Modifier.keyboardSafeScaffoldBody(bodyPadding)) {
                    CompositionLocalProvider(
                        LocalShellOverlayInsets provides overlayInsets,
                        LocalShellLeadingPaneBottomDock provides (showBottomDock && bookDockWidthDp != null),
                        LocalShellBottomChromeHeightDp provides effectiveBottomChromeHeightDp,
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .then(
                                    if (coveredSafeAreaInsets != null) {
                                        Modifier.consumeWindowInsets(coveredSafeAreaInsets)
                                    } else {
                                        Modifier
                                    },
                                ),
                        ) {
                            body()
                        }
                    }
                    val snackbarBottomOverlayInset = if (showSoftKeyBar) 0.dp else bottomOverlayInsetDp
                    val snackbarBookLeadingPaneWidthDp = if (bookLeadingPaneWidthDp != null && compactPolicy.useStartRail) {
                        (bookLeadingPaneWidthDp - with(density) { startRailWidthPx.toDp() } - chromeRuleWidth).coerceAtLeast(0.dp)
                    } else {
                        bookLeadingPaneWidthDp
                    }
                    val snackbarHorizontalSides = resolveBookLeadingPaneHorizontalSafeAreaSides(
                        bookLeadingPaneClamped = snackbarBookLeadingPaneWidthDp != null,
                        startEdgeCovered = compactPolicy.useStartRail,
                    )
                    val baseSnackbarInsets = safeSnackbarInsets()
                        .only(WindowInsetsSides.Bottom)
                        .union(WindowInsets(bottom = snackbarBottomOverlayInset))
                    val snackbarWindowInsets = if (snackbarHorizontalSides != null) {
                        baseSnackbarInsets.union(safeAreaChromeInsets().only(snackbarHorizontalSides))
                    } else {
                        baseSnackbarInsets
                    }
                    LinkpointSnackbarHost(
                        hostState = state.snack,
                        modifier = bookLeadingPaneOverlayHost(
                            bookLeadingPaneWidthDp = snackbarBookLeadingPaneWidthDp,
                            bookAlignment = Alignment.BottomStart,
                            defaultAlignment = Alignment.BottomCenter,
                        ).then(
                            if (showSoftKeyBar && showBottomDock) {
                                Modifier.padding(bottom = bottomOverlayInsetDp)
                            } else {
                                Modifier
                            },
                        ),
                        windowInsets = snackbarWindowInsets,
                    )
                    if (showBottomDock) {
                        val dockPillRadius = 999.dp
                        val dockPillShape = RoundedCornerShape(dockPillRadius)
                        Box(
                            modifier =
                            Modifier
                                .align(if (bookDockWidthDp != null) Alignment.BottomStart else Alignment.BottomCenter)
                                .then(
                                    if (bookDockWidthDp != null) {
                                        Modifier.widthIn(max = bookDockWidthDp)
                                    } else {
                                        Modifier
                                    },
                                )
                                .fillMaxWidth()
                                .onSizeChanged { bottomDockHeightPx = it.height }
                                .then(
                                    if (bookDockWidthDp != null) {
                                        Modifier.safeAreaChromePadding(WindowInsetsSides.Bottom + WindowInsetsSides.Start)
                                    } else {
                                        Modifier.safeBottomBarPadding()
                                    },
                                )
                                .padding(start = panelGap, end = panelGap, bottom = panelGap),
                        ) {
                            ShellBottomBarContainer(
                                minHeight = dockBarHeight,
                                color = cs.surfaceContainerHigh,
                                contentColor = chromeFg,
                                shape = dockPillShape,
                                cornerRadius = dockPillRadius,
                                border = dockBorder,
                                tonalElevation = chromeElevation,
                                shadowElevation = chromeElevation,
                                applySystemBarPadding = false,
                                applySurfaceTreatment = true,
                                verticalArrangement = Arrangement.Center,
                                clampToBookLeadingPane = false,
                                containerModifier = Modifier.testTag("shell_polished_dock"),
                            ) {
                                val activeDockTabColors = cs.opaqueContainerColors(ContainerTone.PRIMARY)
                                AdaptiveCompactNavBar(
                                    items = state.navLayout.compactItems,
                                    selectedItem = state.navLayout.compactSelectionFor(state.selectedDestination),
                                    // guardrail-allow-literal-content-padding: linkpoint-design 4px floating pill dock bar inset
                                    contentPadding = PaddingValues(
                                        horizontal = 4.dp,
                                        vertical = 4.dp,
                                    ),
                                    // guardrail-allow-literal-spacing: linkpoint-design 4px floating pill dock tab gap
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                    // guardrail-allow-literal-spacing: linkpoint-design 4px floating pill dock tab gap
                                    scrollHorizontalArrangement = Arrangement.spacedBy(4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    forceScroll = forceScrollBookDock,
                                    overflowFadeColor = cs.surfaceContainerHigh,
                                    overflowChevronInset = 8.dp,
                                    overflowChevronTint = chromeFg,
                                ) { dest, itemModifier, isScrollable ->
                                    val active = state.navLayout.compactSelectionFor(state.selectedDestination) == dest
                                    val badgeCount = state.badgeCount(dest)
                                    val pillBg = if (active) activeDockTabColors.container else Color.Transparent
                                    val pillFg = if (active) activeDockTabColors.content else chromeSecondaryFg
                                    Column(
                                        modifier =
                                        itemModifier
                                            .minimumInteractiveComponentSize()
                                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                            .clip(dockPillShape)
                                            .background(pillBg, dockPillShape)
                                            .shellTabSelectable(
                                                selected = active,
                                                shape = dockPillShape,
                                                onClick = { state.onSelectDestination(dest) },
                                            )
                                            // guardrail-allow-literal-padding: floating pill dock 4dp tab vertical inset
                                            .padding(vertical = 4.dp, horizontal = if (isScrollable) LocalLinkpointDensity.current.listSpacing else 2.dp)
                                            .testTag("nav_tab_${dest.testTagKey}"),
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        verticalArrangement = Arrangement.Center,
                                    ) {
                                        ShellBadgedTabIcon(
                                            destination = dest,
                                            badgeCount = badgeCount,
                                            tint = pillFg,
                                            iconSize = 20.dp,
                                            active = active,
                                        )
                                        Spacer(Modifier.height(2.dp))
                                        Text(
                                            localizedTabLabel(dest),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = pillFg,
                                            maxLines = 1,
                                            softWrap = false,
                                            overflow = if (isScrollable) TextOverflow.Clip else TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            },
            content = content,
        )
    }
}

/** 2. Terminal: crisp 1dp wireframe chrome, monospace status readout, `>` active command tabs. */
@Composable
private fun TerminalWireframeShell(
    state: ShellChromeState,
    content: @Composable () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val navShape = state.look.navIndicatorShape
    val spacingUnit = state.layout.spacingUnit
    val listSpacing = state.look.listSpacing
    val packGeometry = state.packGeometry
    val panelGap = packGeometry.panelGapDp.dp
    val dockBarHeight = packGeometry.dockBarHeightDp.dp
    val chromeRuleWidth = resolveShellRuleWidth(state.layout.borderWidth)
    val chromeElevation = resolveShellChromeElevation(state.look.shadowPolicy, state.look.cardElevation)
    val compactPolicy = rememberShellCompactHeightPolicy(state)
    val railBaseGap = (panelGap * 0.5f).coerceIn(2.dp, 8.dp)
    val railBudget = resolveTerminalRailChromeBudget(
        baseGap = railBaseGap,
        mergeHeaderIntoRail = compactPolicy.mergeHeaderIntoRail,
        dividerThickness = chromeRuleWidth,
        fontScale = currentEffectiveFontScale(),
    )
    Row(Modifier.fillMaxSize().background(cs.background)) {
        if (compactPolicy.useStartRail) {
            ScrollableShellRail(
                baseWidth = resolveTextOnlyPackRailBaseWidth(packGeometry),
                maxWidth = SHELL_TEXT_RAIL_MAX_WIDTH,
                modifier =
                Modifier
                    .fillMaxHeight()
                    .background(cs.surface)
                    .shadow(chromeElevation, RectangleShape)
                    .testTag("shell_terminal_rail"),
                // guardrail-allow-literal-content-padding: layout pack density clamp bounds
                contentPadding = PaddingValues((spacingUnit * 0.5f).coerceIn(4.dp, 8.dp)),
                baseGap = railBaseGap,
                itemCount = state.navLayout.wideItems.size,
                baseItemHeight = 48.dp,
                baseHeaderHeight = railBudget.baseHeaderHeight,
                minHeaderHeight = railBudget.minHeaderHeight,
                extraFixedHeight = railBudget.extraFixedHeight,
                overflowFadeColor = cs.surface,
            ) {
                if (compactPolicy.mergeHeaderIntoRail) {
                    ShellCompactRailHeaderSection(state = state)
                    ThemedHorizontalDivider(thickness = chromeRuleWidth, color = cs.primary.copy(alpha = 0.5f))
                }
                Text(
                    stringResource(R.string.shell_root_nav),
                    style = MaterialTheme.typography.labelSmall,
                    color = cs.primary,
                    modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.compactSpacing, vertical = LocalLinkpointDensity.current.microSpacing),
                )
                val isCompressed = fitMetrics.compressionPass > 0
                for (dest in state.navLayout.wideItems) {
                    val active = state.isDestinationActive(dest)
                    val badgeCount = state.badgeCount(dest)
                    val tabFg = if (active) cs.onPrimaryContainer else cs.onSurface
                    Row(
                        modifier =
                        Modifier
                            .fillMaxWidth()
                            .minimumInteractiveComponentSize()
                            .defaultMinSize(minWidth = 48.dp)
                            .railItemModifier(selected = active, destination = dest)
                            .clip(navShape)
                            .themedBorder(color = if (active) cs.primary else cs.outlineVariant, width = chromeRuleWidth, shape = navShape)
                            .background(if (active) cs.primaryContainer else cs.surface, navShape)
                            .shellTabSelectable(
                                selected = active,
                                shape = navShape,
                                onClick = { state.onSelectDestination(dest) },
                            )
                            .shellChatDropTarget(state, dest, navShape)
                            .padding(horizontal = LocalLinkpointDensity.current.textButtonHorizontalPadding, vertical = if (isCompressed) LocalLinkpointDensity.current.microSpacing else LocalLinkpointDensity.current.menuItemVerticalPadding)
                            .testTag("nav_tab_${dest.testTagKey}"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                    ) {
                        Text(
                            text = if (active) "> " else "  ",
                            style = MaterialTheme.typography.labelMedium,
                            color = tabFg,
                            modifier = Modifier.clearAndSetSemantics {},
                        )
                        Text(
                            text = localizedTabLabel(dest, ShellTabLabelCasing.UPPERCASE, useRailLabel = true),
                            style = MaterialTheme.typography.labelMedium,
                            color = tabFg,
                            maxLines = if (isCompressed) 1 else 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        ShellTabBadge(count = badgeCount, destination = dest, active = active)
                    }
                }
            }
            ThemedVerticalDivider(thickness = chromeRuleWidth, color = cs.primary.copy(alpha = 0.5f))
        }

        ShellScaffoldFrame(
            state = state,
            modifier = Modifier.weight(1f),
            containerColor = cs.background,
            topBar = {
                ShellTopBarFrame(
                    host = state.host,
                    modifier = Modifier.background(cs.surface),
                    contentModifier = if (compactPolicy.collapseHeaderToSingleLine) {
                        Modifier
                    } else {
                        Modifier.heightIn(min = packGeometry.toolbarHeightDp.dp)
                    },
                ) {
                    ShellHeaderWithBottomRule(
                        overlayRule = compactPolicy.collapseHeaderToSingleLine,
                        rule = { ThemedHorizontalDivider(thickness = chromeRuleWidth, color = cs.primary.copy(alpha = 0.65f)) },
                    ) {
                        ShellHeaderRow(
                            state = state,
                            modifier = Modifier.padding(
                                horizontal = LocalLinkpointDensity.current.listSpacing,
                                vertical = if (compactPolicy.collapseHeaderToSingleLine) 0.dp else LocalLinkpointDensity.current.compactSpacing,
                            ),
                            titleText =
                            if (state.layout.uppercaseHeaders) {
                                "[ ${state.title.uppercase()} ]"
                            } else {
                                "[ ${state.title} ]"
                            },
                            titleContentDescription = state.title,
                            subtitleText =
                            if (state.subtitle.isNotBlank()) {
                                stringResource(R.string.shell_root_uid, state.subtitle.uppercase())
                            } else {
                                ""
                            },
                            titleStyle = MaterialTheme.typography.titleSmall,
                            titleColor = cs.primary,
                        )
                    }
                }
            },
            bottomBar = {
                ShellBottomBarContainer(
                    minHeight = dockBarHeight,
                    color = cs.surface,
                    modifier = Modifier.testTag("shell_terminal_bar"),
                ) {
                    ThemedHorizontalDivider(
                        modifier = Modifier.testTag("shell_terminal_bar_top_divider"),
                        thickness = chromeRuleWidth,
                        color = cs.primary.copy(alpha = 0.65f),
                    )
                    val terminalBarHorizontalPadding = (spacingUnit * 0.2f).coerceIn(2.dp, 4.dp)
                    val terminalInterTabSpacing = (listSpacing * 0.25f).coerceIn(2.dp, 4.dp)
                    val terminalTabHorizontalPadding = 2.dp
                    val terminalTabLabelStyle = MaterialTheme.typography.labelSmall.copy(letterSpacing = 0.2.sp)
                    val terminalNeedsOverflowScroll = rememberCompactNavBarNeedsOverflowScroll(
                        items = state.navLayout.compactItems,
                        labelStyle = terminalTabLabelStyle,
                        casing = ShellTabLabelCasing.UPPERCASE,
                        barHorizontalPadding = terminalBarHorizontalPadding,
                        interTabSpacing = terminalInterTabSpacing,
                        tabHorizontalPadding = terminalTabHorizontalPadding,
                        activePrefix = ">",
                    )
                    AdaptiveCompactNavBar(
                        items = state.navLayout.compactItems,
                        selectedItem = state.navLayout.compactSelectionFor(state.selectedDestination),
                        contentPadding = PaddingValues(
                            horizontal = terminalBarHorizontalPadding,
                            vertical = (spacingUnit * 0.4f).coerceIn(2.dp, LocalLinkpointDensity.current.compactSpacing),
                        ),
                        horizontalArrangement = Arrangement.spacedBy(terminalInterTabSpacing),
                        scrollHorizontalArrangement = Arrangement.spacedBy(terminalInterTabSpacing),
                        forceScroll = terminalNeedsOverflowScroll,
                    ) { dest, itemModifier, isScrollable ->
                        val active = state.navLayout.compactSelectionFor(state.selectedDestination) == dest
                        val badgeCount = state.badgeCount(dest)
                        val tabFg = if (active) cs.onPrimaryContainer else cs.onSurfaceVariant
                        Column(
                            modifier =
                            itemModifier
                                .minimumInteractiveComponentSize()
                                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                .clip(navShape)
                                .themedBorder(color = if (active) cs.primary else cs.outlineVariant, width = chromeRuleWidth, shape = navShape).background(
                                    if (active) cs.primaryContainer else Color.Transparent,
                                    navShape,
                                ).shellTabSelectable(
                                    selected = active,
                                    shape = navShape,
                                    onClick = { state.onSelectDestination(dest) },
                                ).padding(vertical = LocalLinkpointDensity.current.microSpacing, horizontal = if (isScrollable) LocalLinkpointDensity.current.listSpacing else terminalTabHorizontalPadding)
                                .testTag("nav_tab_${dest.testTagKey}"),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center,
                        ) {
                            ShellBadgedTabIcon(
                                destination = dest,
                                badgeCount = badgeCount,
                                tint = tabFg,
                                iconSize = 16.dp,
                                active = active,
                            )
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                if (active) {
                                    Text(
                                        text = ">",
                                        style = terminalTabLabelStyle,
                                        color = tabFg,
                                        modifier = Modifier.clearAndSetSemantics {},
                                    )
                                }
                                Text(
                                    text = localizedTabLabel(dest, ShellTabLabelCasing.UPPERCASE),
                                    style = terminalTabLabelStyle,
                                    color = tabFg,
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = if (isScrollable) TextOverflow.Clip else TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            },
            content = content,
        )
    }
}

internal val LCARS_RAIL_MERGED_BADGE_HEIGHT: Dp = 20.dp
internal val LCARS_WORLD_BOTTOM_BAR_VERTICAL_PADDING: Dp = 2.dp

internal data class LcarsWorldChromePolicy(
    val mergeHeaderIntoRail: Boolean,
    val collapseTopBarIntoBottomBar: Boolean,
) {
    val omitTopBar: Boolean
        get() = mergeHeaderIntoRail || collapseTopBarIntoBottomBar
}

/**
 * Resolves World-mode chrome adaptation for [LcarsSplitFrameShell] so all standard phone,
 * foldable, tablet, and Large Type viewports stay at or above
 * [LpLayoutModel.MIN_UNOBSTRUCTED_FRACTION] (`0.85f`):
 * - In World mode, projects the unobstructed 3D viewport area fraction with the top bar retained
 *   from live container width/height, resolved rail width, rail gap, frame horizontal padding,
 *   and top/bottom bar heights.
 * - When projected unobstructed area falls below [LpLayoutModel.MIN_UNOBSTRUCTED_FRACTION] and
 *   [ShellCompactHeightPolicy.useStartRail] is true, merges the top header badge and actions
 *   trigger into the start rail and omits the top bar.
 * - When projected unobstructed area falls below [LpLayoutModel.MIN_UNOBSTRUCTED_FRACTION],
 *   [ShellCompactHeightPolicy.useStartRail] is false (including tabletop foldables where the
 *   start rail is suppressed), and [bottomBarAvailable] is true, collapses the top header into
 *   `shell_lcars_bar`'s `48.dp` overflow trigger and omits the top bar.
 * - When the IME hides the bottom bar ([bottomBarAvailable] is false), keeps the top header
 *   visible so global actions remain reachable.
 * - Non-World destinations keep their full LCARS header unless compact-height start-rail policy
 *   already merges the header into the rail.
 */
internal fun resolveLcarsWorldChromePolicy(
    isWorldMode: Boolean,
    compactPolicy: ShellCompactHeightPolicy,
    lcarsViewportWidth: Dp,
    lcarsViewportHeight: Dp,
    railWidth: Dp = 76.dp,
    railGap: Dp = 4.dp,
    frameHorizontalPadding: Dp = 2.dp,
    topBarHeight: Dp = if (compactPolicy.isCompactHeight) 48.dp else 50.dp,
    bottomBarHeight: Dp = 52.dp,
    bottomBarAvailable: Boolean = !compactPolicy.hideBottomBar,
): LcarsWorldChromePolicy {
    val totalArea = lcarsViewportWidth.value * lcarsViewportHeight.value
    val exceedsChromeBudget = if (totalArea > 0f) {
        val horizontalChrome = (frameHorizontalPadding * 2) + if (compactPolicy.useStartRail) {
            railWidth + railGap
        } else {
            0.dp
        }
        val verticalChrome = topBarHeight + if (!compactPolicy.useStartRail && bottomBarAvailable) {
            bottomBarHeight
        } else {
            0.dp
        }
        val projectedViewportWidth = (lcarsViewportWidth.value - horizontalChrome.value).coerceAtLeast(0f)
        val projectedViewportHeight = (lcarsViewportHeight.value - verticalChrome.value).coerceAtLeast(0f)
        val projectedFraction = (projectedViewportWidth * projectedViewportHeight) / totalArea
        projectedFraction < LpLayoutModel.MIN_UNOBSTRUCTED_FRACTION
    } else {
        compactPolicy.isCompactHeight
    }
    val mergeHeaderIntoRail = compactPolicy.useStartRail &&
        (compactPolicy.isCompactHeight || (isWorldMode && exceedsChromeBudget))
    val collapseTopBarIntoBottomBar = isWorldMode && !compactPolicy.useStartRail &&
        bottomBarAvailable && (compactPolicy.isCompactHeight || exceedsChromeBudget)
    return LcarsWorldChromePolicy(
        mergeHeaderIntoRail = mergeHeaderIntoRail,
        collapseTopBarIntoBottomBar = collapseTopBarIntoBottomBar,
    )
}

internal fun resolveLcarsEffectiveNavBarWidth(
    viewportWidth: Dp,
    collapseTopBarIntoBottomBar: Boolean,
    barHorizontalPadding: Dp,
    overflowTriggerWidth: Dp = 48.dp,
): Dp = if (collapseTopBarIntoBottomBar) {
    (viewportWidth - overflowTriggerWidth - barHorizontalPadding).coerceAtLeast(0.dp)
} else {
    viewportWidth
}

internal fun resolveLcarsRailBaseHeaderHeight(mergeHeaderIntoRail: Boolean): Dp = if (mergeHeaderIntoRail) {
    LCARS_RAIL_MERGED_BADGE_HEIGHT + SHELL_COMPACT_RAIL_HEADER_STACK_GAP + SHELL_FIT_RAIL_STANDARD_MIN_HEIGHT
} else {
    0.dp
}

internal const val LCARS_RAIL_TWO_ROW_MIN_HEIGHT_DP = 44f
private const val LCARS_RAIL_TWO_ROW_BASE_LINE_HEIGHT_DP = 16f
private const val LCARS_RAIL_TWO_ROW_MIN_VERTICAL_PADDING_DP = 4f
private val LCARS_SLIM_RAIL_MAX_WIDTH: Dp = 88.dp

/**
 * Returns `true` when an LCARS rail item should collapse from its two-row stacked layout
 * (`01-CHT` code + icon above the uppercase label) into a single-row compact [Row].
 *
 * Standard tablet and wide-rail heights (`48.dp..58.dp`, including Pass 1 compression at `768.dp`
 * viewport height) stay two-row so numeric codes remain visible; collapse triggers when
 * [itemHeight] drops below `44.dp` or when high [fontScale] / expanded [baseLineHeightSp]
 * (such as in-app Large Type `22.sp` `labelSmall` line height) prevents two rows from fitting
 * cleanly without vertical clipping.
 */
internal fun shouldUseCompactSingleRowLcarsRailItem(
    itemHeight: Dp,
    fontScale: Float = 1f,
    baseLineHeightSp: Float = LCARS_RAIL_TWO_ROW_BASE_LINE_HEIGHT_DP,
): Boolean {
    val safeFontScale = fontScale.coerceAtLeast(1f)
    val safeBaseLineHeight = baseLineHeightSp.takeIf { it.isFinite() && it > 0f }
        ?: LCARS_RAIL_TWO_ROW_BASE_LINE_HEIGHT_DP
    val minTwoRowHeight = maxOf(
        LCARS_RAIL_TWO_ROW_MIN_HEIGHT_DP,
        (safeBaseLineHeight * 2f * safeFontScale) + LCARS_RAIL_TWO_ROW_MIN_VERTICAL_PADDING_DP,
    ).dp
    return itemHeight < minTwoRowHeight
}

internal fun lcarsCodeFor(destination: NavDestination): String = LCARS_DESTINATION_CODES.getValue(destination)

/**
 * 3. LCARS: authentic split-frame elbow geometry on a pure-black void
 * (docs/NEW-VERSION-DESIGN.md §7 — never recoloured cards).
 */
@Composable
private fun LcarsSplitFrameShell(
    state: ShellChromeState,
    host: ViewerHost,
    content: @Composable () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val layout = state.layout
    val look = state.look
    val lcars = look.lcars
    val packGeometry = state.packGeometry
    val panelGap = packGeometry.panelGapDp.dp
    val dockBarHeight = packGeometry.dockBarHeightDp.dp
    val chromeBorder = look.panelBorder
    val chromeRuleWidth = resolveShellRuleWidth(layout.borderWidth, fallback = 0.dp)
    val chromeElevation = resolveShellChromeElevation(look.shadowPolicy, look.cardElevation)
    val imeVisible = rememberImeVisible()
    val isWorldMode = state.selectedDestination == NavDestination.WORLD
    val fallbackWindowWidth = rememberWindowWidthDp()
    val fallbackWindowHeight = rememberWindowHeightDp()
    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val containerWidth = if (maxWidth != Dp.Infinity && maxWidth > 0.dp) maxWidth else fallbackWindowWidth
        val containerHeight = if (maxHeight != Dp.Infinity && maxHeight > 0.dp) maxHeight else fallbackWindowHeight
        val lcarsViewportWidth = state.viewportWidthDp?.takeIf { it > 0.dp } ?: containerWidth
        val bookLeadingPaneWidthDp = rememberBookLeadingPaneWidthDp(viewportWidthDp = lcarsViewportWidth)
        val frameHorizontalPadding = if (isWorldMode) {
            lcars.worldHeaderHorizontalPadding
        } else {
            lcars.headerHorizontalPadding
        }
        val spineWidth = rememberAdaptiveRailWidth(
            resolvePackRailBaseWidthForViewport(
                packGeometry = packGeometry,
                viewportWidthDp = lcarsViewportWidth,
                preferSlimWorldRail = isWorldMode,
            ),
            maxWidth = if (isWorldMode) {
                resolveLcarsWorldMaxRailWidth(
                    lcarsViewportWidth = lcarsViewportWidth,
                    railGap = panelGap,
                    frameHorizontalPadding = frameHorizontalPadding,
                )
            } else {
                SHELL_ADAPTIVE_RAIL_MAX_WIDTH
            },
        )
        val navShape = look.navIndicatorShape
        val spacingUnit = layout.spacingUnit
        val listSpacing = look.listSpacing
        val lcarsColors = remember(cs, look.highContrast) {
            resolveLcarsChromeColors(cs, highContrast = look.highContrast)
        }
        val compactPolicy = rememberShellCompactHeightPolicy(state)
        val useWideLcarsFrame = state.isWide && compactPolicy.useStartRail
        val showCompactBottomBar = !compactPolicy.hideBottomBar && !imeVisible
        val effectiveFontScale = currentEffectiveFontScale()
        val titleSmallLineHeightSp = MaterialTheme.typography.titleSmall.lineHeight
            .takeIf { it.isSp }
            ?.value
            ?: LCARS_WORLD_TOP_BAR_DEFAULT_LINE_HEIGHT_SP
        val labelSmallLineHeightSp = MaterialTheme.typography.labelSmall.lineHeight
            .takeIf { it.isSp }
            ?.value
            ?: LCARS_WORLD_BOTTOM_BAR_DEFAULT_LINE_HEIGHT_SP
        val worldTopBarHeight = resolveLcarsWorldTopBarHeight(
            toolbarHeight = packGeometry.toolbarHeightDp.dp,
            panelGap = panelGap,
            isCompactHeight = compactPolicy.isCompactHeight,
            effectiveFontScale = effectiveFontScale,
            titleSmallLineHeightSp = titleSmallLineHeightSp,
        )
        val worldBottomBarHeight = resolveLcarsWorldBottomBarHeight(
            dockBarHeight = dockBarHeight,
            tabVerticalPadding = LocalLinkpointDensity.current.microSpacing,
            effectiveFontScale = effectiveFontScale,
            labelSmallLineHeightSp = labelSmallLineHeightSp,
        )
        val worldChromePolicy = resolveLcarsWorldChromePolicy(
            isWorldMode = isWorldMode,
            compactPolicy = compactPolicy,
            lcarsViewportWidth = lcarsViewportWidth,
            lcarsViewportHeight = containerHeight,
            railWidth = spineWidth,
            railGap = panelGap,
            frameHorizontalPadding = frameHorizontalPadding,
            topBarHeight = worldTopBarHeight,
            bottomBarHeight = worldBottomBarHeight,
            bottomBarAvailable = showCompactBottomBar,
        )
        val mergeHeaderIntoRail = worldChromePolicy.mergeHeaderIntoRail
        val omitTopBar = worldChromePolicy.omitTopBar
        CompositionLocalProvider(LocalShellCompactHeightPolicy provides compactPolicy) {
            Scaffold(
                containerColor = cs.background,
                snackbarHost = {
                    LinkpointSnackbarHost(
                        hostState = state.snack,
                        windowInsets = if (showCompactBottomBar) {
                            safeSnackbarInsets().only(WindowInsetsSides.Horizontal)
                        } else {
                            safeSnackbarInsets()
                        },
                    )
                },
                bottomBar = {
                    if (showCompactBottomBar) {
                        val lcarsBottomSurface: @Composable () -> Unit = {
                            ThemedSurface(
                                role = ThemedSurfaceRole.PANEL,
                                shape = RectangleShape,
                                containerColor = cs.surface,
                                border = if (chromeRuleWidth > 0.dp) chromeBorder else null,
                                useDefaultBorder = false,
                                tonalElevation = chromeElevation,
                                shadowElevation = chromeElevation,
                                modifier =
                                Modifier
                                    .then(
                                        if (bookLeadingPaneWidthDp != null) {
                                            Modifier.widthIn(max = bookLeadingPaneWidthDp)
                                        } else {
                                            Modifier
                                        },
                                    )
                                    .fillMaxWidth()
                                    .then(
                                        if (bookLeadingPaneWidthDp != null) {
                                            Modifier.safeBookLeadingBottomBarPadding()
                                        } else {
                                            Modifier.safeBottomBarPadding()
                                        },
                                    )
                                    .heightIn(min = dockBarHeight)
                                    .testTag("shell_lcars_bar"),
                            ) {
                                val barHorizontalPadding = (spacingUnit * 0.5f).coerceIn(4.dp, 8.dp)
                                val interTabSpacing = (listSpacing * 0.5f).coerceIn(2.dp, 6.dp)
                                val lcarsTabHorizontalPadding = LocalLinkpointDensity.current.microSpacing
                                val lcarsTabLabelStyle = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold)
                                val horizontalInsetWidthDp = rememberSafeAreaChromeHorizontalInsetWidthDp(
                                    bookLeadingPaneOnly = bookLeadingPaneWidthDp != null,
                                )
                                val insetAdjustedWidthDp =
                                    ((bookLeadingPaneWidthDp ?: lcarsViewportWidth) - horizontalInsetWidthDp).coerceAtLeast(0.dp)
                                val effectiveNavBarWidth = resolveLcarsEffectiveNavBarWidth(
                                    viewportWidth = insetAdjustedWidthDp,
                                    collapseTopBarIntoBottomBar = worldChromePolicy.collapseTopBarIntoBottomBar,
                                    barHorizontalPadding = barHorizontalPadding,
                                )
                                val lcarsNeedsOverflowScroll = rememberCompactNavBarNeedsOverflowScroll(
                                    items = state.navLayout.compactItems,
                                    labelStyle = lcarsTabLabelStyle,
                                    casing = ShellTabLabelCasing.UPPERCASE,
                                    barHorizontalPadding = barHorizontalPadding,
                                    interTabSpacing = interTabSpacing,
                                    tabHorizontalPadding = lcarsTabHorizontalPadding,
                                    availableWidthDp = effectiveNavBarWidth,
                                )
                                val barContent: @Composable (Modifier) -> Unit = { navBarModifier ->
                                    AdaptiveCompactNavBar(
                                        items = state.navLayout.compactItems,
                                        selectedItem = state.navLayout.compactSelectionFor(state.selectedDestination),
                                        modifier = navBarModifier,
                                        // guardrail-allow-literal-content-padding: layout pack density clamp bounds
                                        contentPadding = PaddingValues(
                                            horizontal = barHorizontalPadding,
                                            vertical = if (isWorldMode) LCARS_WORLD_BOTTOM_BAR_VERTICAL_PADDING else (spacingUnit * 0.45f).coerceIn(4.dp, 6.dp),
                                        ),
                                        horizontalArrangement = Arrangement.spacedBy(interTabSpacing),
                                        scrollHorizontalArrangement = Arrangement.spacedBy(interTabSpacing),
                                        verticalAlignment = Alignment.CenterVertically,
                                        forceScroll = lcarsNeedsOverflowScroll,
                                        availableWidthDp = effectiveNavBarWidth,
                                    ) { dest, itemModifier, isScrollable ->
                                        val active = state.navLayout.compactSelectionFor(state.selectedDestination) == dest
                                        val badgeCount = state.badgeCount(dest)
                                        val blockIndex = state.navLayout.compactItems.indexOf(dest).coerceAtLeast(0)
                                        val blockColors = lcarsColors.primaryBlockFor(blockIndex, active)
                                        val pillBg = blockColors.background
                                        val preferredPillFg = blockColors.foreground
                                        val pillFg =
                                            ColorContrast.bestOnColor(
                                                container = pillBg,
                                                preferred = preferredPillFg,
                                                alternate = cs.scrim,
                                                minRatio = look.textFloor,
                                            )
                                        val hasActiveBorder = active && blockColors.borderColor != Color.Unspecified && blockColors.borderColor.alpha > 0f
                                        Column(
                                            modifier =
                                            itemModifier
                                                .minimumInteractiveComponentSize()
                                                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                                .clip(navShape)
                                                .background(pillBg)
                                                .then(if (hasActiveBorder) Modifier.themedBorder(border = look.borderStroke(color = blockColors.borderColor, width = look.emphasisBorderWidth(), enforceContrast = false), shape = navShape, enforceContrast = false) else Modifier)
                                                .shellTabSelectable(
                                                    selected = active,
                                                    shape = navShape,
                                                    onClick = { state.onSelectDestination(dest) },
                                                ).padding(vertical = LocalLinkpointDensity.current.microSpacing, horizontal = if (isScrollable) LocalLinkpointDensity.current.screenPadding else LocalLinkpointDensity.current.microSpacing)
                                                .testTag("nav_tab_${dest.testTagKey}"),
                                            horizontalAlignment = Alignment.CenterHorizontally,
                                            verticalArrangement = Arrangement.Center,
                                        ) {
                                            if (active) {
                                                Box(
                                                    modifier = Modifier
                                                        .width(24.dp)
                                                        .height(3.dp)
                                                        .clip(look.badgeShape)
                                                        .background(pillFg)
                                                        .testTag("lcars_nav_${dest.testTagKey}_active_indicator"),
                                                )
                                            }
                                            ShellBadgedTabIcon(
                                                destination = dest,
                                                badgeCount = badgeCount,
                                                tint = pillFg,
                                                iconSize = 18.dp,
                                                active = active,
                                            )
                                            Text(
                                                text = localizedTabLabel(dest, ShellTabLabelCasing.UPPERCASE),
                                                style = MaterialTheme.typography.labelSmall,
                                                fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                                                color = pillFg,
                                                maxLines = 1,
                                                softWrap = false,
                                                overflow = if (isScrollable) TextOverflow.Clip else TextOverflow.Ellipsis,
                                            )
                                        }
                                    }
                                }
                                if (worldChromePolicy.collapseTopBarIntoBottomBar) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        barContent(Modifier.weight(1f))
                                        ShellCompactHeaderOverflowMenu(
                                            state = state,
                                            modifier = Modifier.padding(end = barHorizontalPadding),
                                            triggerTestTag = "shell_lcars_bar_header_actions_button",
                                            menuTestTag = "shell_lcars_bar_header_actions_menu",
                                            iconTint = cs.onSurface,
                                            triggerMinSize = 48.dp,
                                        )
                                    }
                                } else {
                                    barContent(Modifier)
                                }
                            }
                        }
                        if (bookLeadingPaneWidthDp != null) {
                            Box(
                                modifier = Modifier.fillMaxWidth(),
                                contentAlignment = Alignment.BottomStart,
                            ) {
                                lcarsBottomSurface()
                            }
                        } else {
                            lcarsBottomSurface()
                        }
                    }
                },
                contentWindowInsets = WindowInsets(0, 0, 0, 0),
            ) { pad ->
                val lcarsInsets = safeAreaChromeInsets()
                val lcarsDensity = LocalDensity.current
                val lcarsLayoutDirection = LocalLayoutDirection.current
                val lcarsBottomInsetDp = with(lcarsDensity) { lcarsInsets.getBottom(lcarsDensity).toDp() }
                val lcarsStartInsetDp = with(lcarsDensity) {
                    when (lcarsLayoutDirection) {
                        LayoutDirection.Ltr -> lcarsInsets.getLeft(lcarsDensity, lcarsLayoutDirection)
                        LayoutDirection.Rtl -> lcarsInsets.getRight(lcarsDensity, lcarsLayoutDirection)
                    }.toDp()
                }
                val lcarsBottomChromeHeightDp = rememberPreImeBottomChromeHeightDp(
                    measuredBottomPaddingDp = maxOf(pad.calculateBottomPadding(), lcarsBottomInsetDp),
                    imeVisible = imeVisible,
                    state.layout.key,
                    state.packGeometry,
                    compactPolicy,
                    isWorldMode,
                    lcarsDensity,
                )
                Column(
                    modifier =
                    Modifier
                        .padding(pad)
                        .consumeWindowInsets(pad)
                        .fillMaxSize()
                        .background(cs.background)
                        .windowInsetsPadding(lcarsInsets)
                        .consumeWindowInsets(lcarsInsets)
                        .testTag("shell_lcars_frame"),
                ) {
                    if (!omitTopBar) {
                        val bookTopHeaderMaxWidthDp = if (bookLeadingPaneWidthDp != null && !compactPolicy.useStartRail) {
                            (bookLeadingPaneWidthDp - lcarsStartInsetDp).coerceAtLeast(0.dp)
                        } else {
                            null
                        }
                        val bookTopHeaderClampedWidthDp = if (bookTopHeaderMaxWidthDp != null) {
                            (lcarsViewportWidth - bookTopHeaderMaxWidthDp).coerceAtLeast(0.dp)
                        } else {
                            0.dp
                        }
                        val lcarsTopBarFrame: @Composable () -> Unit = {
                            ShellTopBarFrame(
                                host = state.host,
                                modifier = if (bookTopHeaderMaxWidthDp != null) {
                                    Modifier.widthIn(max = bookTopHeaderMaxWidthDp)
                                } else {
                                    Modifier
                                },
                                applyStatusBarsPadding = false,
                            ) {
                                if (compactPolicy.collapseHeaderToSingleLine) {
                                    ShellHeaderRow(
                                        state = state,
                                        modifier = Modifier.padding(horizontal = frameHorizontalPadding),
                                        titleText = state.title.uppercase(),
                                        subtitleText = "",
                                        titleStyle = MaterialTheme.typography.titleSmall,
                                        titleColor = cs.primary,
                                        titleFontWeight = FontWeight.Bold,
                                        titleLetterSpacing = lcars.headerTitleLetterSpacing,
                                        subtitleColor = cs.secondary,
                                        trailingActions = {
                                            HeaderActionIcons(
                                                state = state,
                                                reservedLeadingWidthDp = bookTopHeaderClampedWidthDp,
                                            )
                                        },
                                    )
                                } else if (useWideLcarsFrame) {
                                    // Top LCARS authentic swept concave-inner-radius elbow bar
                                    LcarsElbowHeader(
                                        spineWidth = spineWidth,
                                        barHeight = if (isWorldMode) lcars.worldSweepBarHeight else lcars.sweepBarHeight,
                                        outerRadius = if (isWorldMode) lcars.worldElbowOuterRadius else lcars.elbowOuterRadius,
                                        innerRadius = if (isWorldMode) lcars.worldElbowInnerRadius else lcars.elbowInnerRadius,
                                        gap = panelGap,
                                        elbowOverhang = if (isWorldMode) 0.dp else lcars.elbowOverhang,
                                        minHeight = if (isWorldMode) packGeometry.toolbarHeightDp.dp else lcars.wideHeaderMinHeight,
                                        elbowLabel = stringResource(R.string.shell_root_lcars_47),
                                        accentBlockWidth = lcars.sweepAccentBlockWidth,
                                        endCapWidth = lcars.sweepEndCapWidth,
                                        endCapShape = look.navIndicatorShape,
                                        showSweepBar = !isWorldMode,
                                        modifier = Modifier
                                            .padding(
                                                horizontal = frameHorizontalPadding,
                                                vertical = if (isWorldMode) 0.dp else lcars.headerVerticalPadding,
                                            )
                                            .testTag("shell_lcars_elbow_header"),
                                    ) {
                                        ShellHeaderRow(
                                            state = state,
                                            modifier = Modifier.padding(start = LocalLinkpointDensity.current.microSpacing),
                                            titleText = state.title.uppercase(),
                                            subtitleText = if (isWorldMode) "" else state.subtitle.uppercase(),
                                            titleStyle = MaterialTheme.typography.titleSmall,
                                            titleColor = cs.primary,
                                            titleFontWeight = FontWeight.Bold,
                                            titleLetterSpacing = lcars.headerTitleLetterSpacing,
                                            subtitleColor = cs.secondary,
                                        )
                                    }
                                } else {
                                    val showLeadingElbow = !isWorldMode && !state.isUltraCompactWidth
                                    val showLeadingWorldBadge = isWorldMode && !state.isUltraCompactWidth
                                    val lcarsBadgeLabel = stringResource(R.string.shell_root_lcars_47)
                                    val lcarsLeadingReservedWidth = when {
                                        showLeadingElbow -> {
                                            lcars.compactSpineWidth + lcars.compactElbowInnerRadius + panelGap
                                        }

                                        showLeadingWorldBadge -> {
                                            rememberLcarsWorldBadgeReservedWidth(
                                                label = lcarsBadgeLabel,
                                                panelGap = panelGap,
                                                effectiveFontScale = currentLinkpointWindowClass().effectiveFontScale,
                                                tokens = lcars,
                                            )
                                        }

                                        else -> 0.dp
                                    }
                                    val compactHeaderContent: @Composable () -> Unit = {
                                        ShellHeaderRow(
                                            state = state,
                                            modifier = Modifier.padding(horizontal = if (isWorldMode) 0.dp else LocalLinkpointDensity.current.microSpacing),
                                            titleText = state.title.uppercase(),
                                            subtitleText = if (isWorldMode) "" else state.subtitle.uppercase(),
                                            titleStyle = MaterialTheme.typography.titleSmall,
                                            titleColor = cs.primary,
                                            titleFontWeight = FontWeight.Bold,
                                            titleLetterSpacing = lcars.headerTitleLetterSpacing,
                                            subtitleColor = cs.secondary,
                                            leadingContent =
                                            if (showLeadingWorldBadge) {
                                                {
                                                    LcarsCodeBadge(
                                                        label = lcarsBadgeLabel,
                                                        containerColor = cs.primary,
                                                        contentColor = cs.onPrimary,
                                                        tokens = lcars,
                                                    )
                                                    Spacer(Modifier.width(panelGap))
                                                }
                                            } else {
                                                null
                                            },
                                            trailingActions = {
                                                HeaderActionIcons(
                                                    state = state,
                                                    reservedLeadingWidthDp = lcarsLeadingReservedWidth + bookTopHeaderClampedWidthDp,
                                                )
                                            },
                                        )
                                    }
                                    if (isWorldMode) {
                                        Box(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(horizontal = frameHorizontalPadding, vertical = 0.dp)
                                                .testTag("shell_lcars_world_header"),
                                        ) {
                                            compactHeaderContent()
                                        }
                                    } else {
                                        // Compact LCARS concave elbow header + sweep bar (no side rail on phones)
                                        LcarsElbowHeader(
                                            spineWidth = lcars.compactSpineWidth,
                                            barHeight = lcars.compactSweepBarHeight,
                                            outerRadius = lcars.compactElbowOuterRadius,
                                            innerRadius = lcars.compactElbowInnerRadius,
                                            gap = panelGap,
                                            elbowOverhang = lcars.compactElbowInnerRadius,
                                            minHeight = lcars.compactHeaderMinHeight,
                                            elbowLabel = stringResource(R.string.shell_root_lcars_47),
                                            accentBlockWidth = lcars.sweepAccentBlockWidth,
                                            endCapWidth = lcars.sweepEndCapWidth,
                                            endCapShape = look.navIndicatorShape,
                                            showLeadingElbow = showLeadingElbow,
                                            modifier = Modifier
                                                .padding(
                                                    horizontal = frameHorizontalPadding,
                                                    vertical = lcars.headerVerticalPadding,
                                                )
                                                .testTag("shell_lcars_elbow_header"),
                                            headerContent = compactHeaderContent,
                                        )
                                    }
                                }
                            }
                        }
                        if (bookTopHeaderMaxWidthDp != null) {
                            Box(
                                modifier = Modifier.fillMaxWidth(),
                                contentAlignment = Alignment.TopStart,
                            ) {
                                lcarsTopBarFrame()
                            }
                        } else {
                            lcarsTopBarFrame()
                        }
                    }

                    if (!omitTopBar && !compactPolicy.isCompactHeight) {
                        Spacer(Modifier.height(if (isWorldMode) panelGap / 2 else panelGap))
                    }

                    // Split-frame body on wide screens; full-width viewport on compact phones
                    val railHostedSubViewKey: String? = if (
                        compactPolicy.useStartRail &&
                        state.selectedDestination in state.navLayout.wideItems
                    ) {
                        val activeMoreSubscreen by host.activeMoreSubscreen.collectAsStateWithLifecycle()
                        val activeWorldToolName by host.activeWorldToolName.collectAsStateWithLifecycle()
                        val activePeopleHubTab by host.activePeopleHubTab.collectAsStateWithLifecycle()
                        val resolvedKey = resolveSubViewKey(
                            destination = state.selectedDestination,
                            activeMoreSubscreen = activeMoreSubscreen,
                            activeWorldToolName = activeWorldToolName,
                            activePeopleHubTab = activePeopleHubTab,
                        )
                        if (
                            resolvedKey != null &&
                            ScreenSubViewRegistry.hasLiveShellConsumer(resolvedKey) &&
                            host.subViews.entriesFor(resolvedKey).isNotEmpty()
                        ) {
                            resolvedKey
                        } else {
                            null
                        }
                    } else {
                        null
                    }
                    val resolvedRailSubViews = if (railHostedSubViewKey != null) {
                        rememberResolvedSubViewState(host = host, screenKey = railHostedSubViewKey)
                    } else {
                        null
                    }
                    Row(
                        modifier =
                        Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .imePadding()
                            .padding(
                                start = frameHorizontalPadding,
                                end = frameHorizontalPadding,
                                bottom = if (isWorldMode || compactPolicy.isCompactHeight) {
                                    0.dp
                                } else if (useWideLcarsFrame) {
                                    LocalLinkpointDensity.current.microSpacing
                                } else {
                                    2.dp
                                },
                            ),
                    ) {
                        if (compactPolicy.useStartRail) {
                            val activeSubEntries = resolvedRailSubViews?.entries.orEmpty()
                            val hasInlineSubViews = activeSubEntries.isNotEmpty()
                            val activePrimaryCount = state.navLayout.wideItems.count { state.isDestinationActive(it) }
                            val lcarsBaseHeaderHeight = resolveLcarsRailBaseHeaderHeight(mergeHeaderIntoRail)
                            ScrollableShellRail(
                                modifier =
                                Modifier
                                    .width(spineWidth)
                                    .fillMaxHeight()
                                    .testTag("shell_lcars_rail"),
                                applySystemBarPadding = false,
                                contentPadding = PaddingValues(vertical = (spacingUnit * 0.2f).coerceIn(0.dp, LocalLinkpointDensity.current.microSpacing)),
                                baseGap = (listSpacing * 0.5f).coerceIn(2.dp, 6.dp),
                                itemCount = state.navLayout.wideItems.size,
                                subItemCount = activeSubEntries.size,
                                baseItemHeight = 58.dp,
                                baseSubItemHeight = 48.dp,
                                baseHeaderHeight = lcarsBaseHeaderHeight,
                                primaryItemMinHeight = SHELL_FIT_RAIL_STANDARD_MIN_HEIGHT,
                                primarySubItemMinHeight = SHELL_FIT_RAIL_STANDARD_MIN_HEIGHT,
                                minHeaderHeight = if (mergeHeaderIntoRail) {
                                    lcarsBaseHeaderHeight
                                } else {
                                    SHELL_FIT_RAIL_MIN_HEADER_HEIGHT
                                },
                                secondaryItemMinHeight = SHELL_FIT_RAIL_STANDARD_MIN_HEIGHT,
                                secondarySubItemMinHeight = SHELL_FIT_RAIL_STANDARD_MIN_HEIGHT,
                                extraFixedHeight = if (hasInlineSubViews) 8.dp else 0.dp,
                                pinnedPrimaryItemCount = activePrimaryCount,
                                overflowFadeColor = cs.background,
                            ) {
                                val railScope = this
                                val fontScale = currentEffectiveFontScale()
                                val labelSmallLineHeightSp = MaterialTheme.typography.labelSmall.lineHeight
                                    .takeIf { it.isSp }
                                    ?.value
                                    ?: LCARS_RAIL_TWO_ROW_BASE_LINE_HEIGHT_DP
                                val isSlimRail = spineWidth <= LCARS_SLIM_RAIL_MAX_WIDTH
                                val itemHorizontalPadding = if (isSlimRail) 4.dp else 6.dp
                                val itemIconSize = if (isSlimRail) 13.dp else 15.dp
                                val labelLetterSpacing = if (isSlimRail) lcars.slimRailLabelLetterSpacing else lcars.labelLetterSpacing
                                val solvedSubItemHeight = maxOf(subItemHeight, SHELL_FIT_RAIL_STANDARD_MIN_HEIGHT)
                                if (mergeHeaderIntoRail) {
                                    val badgeFg = ColorContrast.bestOnColor(
                                        container = cs.primary,
                                        preferred = cs.onPrimary,
                                        alternate = cs.scrim,
                                        minRatio = look.textFloor,
                                    )
                                    ShellCompactRailHeaderSection(
                                        state = state,
                                        topContent = {
                                            LcarsCodeBadge(
                                                label = stringResource(R.string.shell_root_lcars_47),
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .testTag("shell_lcars_rail_badge"),
                                                containerColor = cs.primary,
                                                contentColor = badgeFg,
                                                tokens = lcars.copy(
                                                    worldBadgeHorizontalPadding = (lcars.worldBadgeHorizontalPadding * 0.5f).coerceAtMost(4.dp),
                                                    worldBadgeVerticalPadding = (lcars.worldBadgeVerticalPadding * 0.5f).coerceAtMost(2.dp),
                                                ),
                                            )
                                        },
                                    )
                                }
                                state.navLayout.wideItems.forEachIndexed { idx, dest ->
                                    val isPrimaryActive = state.selectedDestination == dest
                                    val active = state.isDestinationActive(dest)
                                    val badgeCount = state.badgeCount(dest)
                                    val blockColors = lcarsColors.primaryBlockFor(idx, active)
                                    val bg = blockColors.background
                                    val fg = blockColors.foreground
                                    val codeColor = blockColors.codeColor
                                    val code = lcarsCodeFor(dest)
                                    val resolvedPrimaryHeight = maxOf(itemHeight, SHELL_FIT_RAIL_STANDARD_MIN_HEIGHT)
                                    val isCompactSingleRow = shouldUseCompactSingleRowLcarsRailItem(
                                        itemHeight = resolvedPrimaryHeight,
                                        fontScale = fontScale,
                                        baseLineHeightSp = labelSmallLineHeightSp,
                                    )
                                    val itemVerticalPadding = when {
                                        isCompactSingleRow -> 1.dp
                                        resolvedPrimaryHeight < 54.dp -> 2.dp
                                        else -> 5.dp
                                    }
                                    val hasActiveBorder = active && blockColors.borderColor != Color.Unspecified && blockColors.borderColor.alpha > 0f
                                    Row(
                                        modifier =
                                        Modifier
                                            .fillMaxWidth()
                                            .minimumInteractiveComponentSize()
                                            .railItemModifier(
                                                selected = active,
                                                minHeight = resolvedPrimaryHeight,
                                                destination = dest,
                                            )
                                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                            .clip(navShape)
                                            .background(bg)
                                            .then(if (hasActiveBorder) Modifier.themedBorder(border = look.borderStroke(color = blockColors.borderColor, width = look.emphasisBorderWidth(), enforceContrast = false), shape = navShape, enforceContrast = false) else Modifier)
                                            .shellTabSelectable(
                                                selected = active,
                                                shape = navShape,
                                                onClick = { state.onSelectDestination(dest) },
                                            )
                                            .shellChatDropTarget(state, dest, navShape)
                                            .padding(horizontal = itemHorizontalPadding, vertical = itemVerticalPadding)
                                            .testTag("nav_tab_${dest.testTagKey}"),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(if (isSlimRail) 2.dp else 4.dp),
                                    ) {
                                        if (active) {
                                            Box(
                                                modifier = Modifier
                                                    .width(if (isSlimRail) 3.dp else 4.dp)
                                                    .height(if (isCompactSingleRow) 18.dp else 26.dp)
                                                    .clip(look.badgeShape)
                                                    .background(fg)
                                                    .testTag("lcars_nav_${dest.testTagKey}_active_indicator"),
                                            )
                                        }
                                        Column(
                                            modifier = Modifier
                                                .weight(1f)
                                                .defaultMinSize(minHeight = (resolvedPrimaryHeight - itemVerticalPadding * 2).coerceAtLeast(0.dp)),
                                            horizontalAlignment = Alignment.End,
                                            verticalArrangement = if (isCompactSingleRow) Arrangement.Center else Arrangement.SpaceBetween,
                                        ) {
                                            if (isCompactSingleRow) {
                                                Row(
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing, Alignment.End),
                                                    modifier = Modifier.fillMaxWidth(),
                                                ) {
                                                    ShellTabBadge(
                                                        count = badgeCount,
                                                        destination = dest,
                                                        active = active,
                                                    )
                                                    Icon(dest.icon, contentDescription = null, tint = fg, modifier = Modifier.size(itemIconSize))
                                                    Text(
                                                        text = localizedTabLabel(dest, ShellTabLabelCasing.UPPERCASE, useRailLabel = true),
                                                        style = MaterialTheme.typography.labelSmall,
                                                        fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                                                        letterSpacing = lcars.slimRailLabelLetterSpacing,
                                                        color = fg,
                                                        maxLines = 1,
                                                        softWrap = false,
                                                        overflow = TextOverflow.Ellipsis,
                                                        modifier = Modifier.weight(1f, fill = false),
                                                    )
                                                }
                                            } else {
                                                Row(
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                                                ) {
                                                    ShellTabBadge(
                                                        count = badgeCount,
                                                        destination = dest,
                                                        active = active,
                                                    )
                                                    Text(
                                                        text = code,
                                                        style = MaterialTheme.typography.labelSmall,
                                                        fontWeight = FontWeight.Bold,
                                                        letterSpacing = if (isSlimRail) lcars.slimRailLabelLetterSpacing else MaterialTheme.typography.labelSmall.letterSpacing,
                                                        color = codeColor,
                                                        maxLines = 1,
                                                        softWrap = false,
                                                        overflow = TextOverflow.Ellipsis,
                                                        modifier = Modifier
                                                            .weight(1f, fill = false)
                                                            .testTag("lcars_rail_code_${dest.testTagKey}")
                                                            .clearAndSetSemantics {},
                                                    )
                                                    Icon(dest.icon, contentDescription = null, tint = fg, modifier = Modifier.size(itemIconSize))
                                                }
                                                Text(
                                                    text = localizedTabLabel(dest, ShellTabLabelCasing.UPPERCASE, useRailLabel = true),
                                                    style = MaterialTheme.typography.labelSmall,
                                                    fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                                                    letterSpacing = labelLetterSpacing,
                                                    color = fg,
                                                    textAlign = TextAlign.End,
                                                    maxLines = 1,
                                                    softWrap = false,
                                                    overflow = TextOverflow.Ellipsis,
                                                    modifier = Modifier.fillMaxWidth(),
                                                )
                                            }
                                        }
                                    }
                                    if (isPrimaryActive && resolvedRailSubViews != null) {
                                        val subViewKey = resolvedRailSubViews.screenKey
                                        val subEntries = resolvedRailSubViews.entries
                                        val selectedSubId = resolvedRailSubViews.selectedId
                                        val performSubViewAudio = rememberUiAudioPerformer()
                                        val subViewStartIndent = if (isSlimRail) 2.dp else LocalLinkpointDensity.current.listSpacing
                                        val subViewHorizontalPadding = if (isSlimRail) 4.dp else 6.dp
                                        Column(
                                            modifier =
                                            Modifier
                                                .fillMaxWidth()
                                                .padding(start = subViewStartIndent)
                                                .selectableGroup()
                                                .testTag("lcars_subview_group_${subViewKey.lowercase()}"),
                                            verticalArrangement = Arrangement.spacedBy(itemSpacing),
                                        ) {
                                            val activeLocale = LocalConfiguration.current.locales.get(0) ?: Locale.getDefault()
                                            subEntries.forEach { entry ->
                                                val isSubActive = entry.id == selectedSubId
                                                val segColors = lcarsColors.subViewBlockFor(isSubActive)
                                                val segBg = segColors.background
                                                val segFg = segColors.foreground
                                                val segCodeColor = segColors.codeColor
                                                val fullLabel = entry.labelRes?.let { stringResource(it) } ?: entry.label
                                                val shortLabel = (entry.shortLabelRes ?: entry.labelRes)
                                                    ?.let { stringResource(it) }
                                                    ?: entry.shortLabel
                                                val badgeCount = resolvedRailSubViews.badgeCount(entry)
                                                val badgeLabel = formatShellBadgeCount(badgeCount)
                                                val rowContentDescription = if (badgeCount > 0) {
                                                    val unreadSemantics = pluralStringResource(
                                                        R.plurals.shell_tab_unread_count,
                                                        badgeCount,
                                                        badgeCount,
                                                    )
                                                    "$fullLabel, $unreadSemantics"
                                                } else {
                                                    fullLabel
                                                }
                                                ThemedSurface(
                                                    role = ThemedSurfaceRole.TILE,
                                                    shape = navShape,
                                                    containerColor = segBg,
                                                    border = segColors.borderColor.takeIf { it != Color.Unspecified && it.alpha > 0f }?.let { look.borderStroke(color = it) },
                                                    useDefaultBorder = false,
                                                    modifier =
                                                    with(railScope) {
                                                        Modifier
                                                            .fillMaxWidth()
                                                            .minimumInteractiveComponentSize()
                                                            .railItemModifier(selected = isSubActive, minHeight = solvedSubItemHeight)
                                                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                                    }
                                                        .shellTabSelectable(
                                                            selected = isSubActive,
                                                            shape = navShape,
                                                            onClick = {
                                                                if (!isSubActive) {
                                                                    performSubViewAudio(UiInteractionSound.TAB_SWITCH)
                                                                }
                                                                resolvedRailSubViews.onSelect(entry.id)
                                                            },
                                                        )
                                                        .semantics(mergeDescendants = true) {
                                                            contentDescription = rowContentDescription
                                                        }
                                                        .testTag("lcars_subview_${subViewKey.lowercase()}_${entry.id}"),
                                                ) {
                                                    Row(
                                                        modifier = Modifier
                                                            .fillMaxWidth()
                                                            .padding(horizontal = subViewHorizontalPadding, vertical = if (railScope.fitMetrics.compressionPass > 0) 0.dp else LocalLinkpointDensity.current.microSpacing),
                                                        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                                                        verticalAlignment = Alignment.CenterVertically,
                                                    ) {
                                                        if (isSubActive) {
                                                            Box(
                                                                modifier = Modifier
                                                                    .width(if (isSlimRail) 3.dp else 4.dp)
                                                                    .height(18.dp)
                                                                    .clip(look.badgeShape)
                                                                    .background(segFg)
                                                                    .testTag("lcars_subview_${subViewKey.lowercase()}_${entry.id}_active_indicator"),
                                                            )
                                                        }
                                                        Text(
                                                            text = shortLabel.uppercase(activeLocale),
                                                            style = MaterialTheme.typography.labelSmall,
                                                            fontWeight = if (isSubActive) FontWeight.Bold else FontWeight.Medium,
                                                            color = segFg,
                                                            maxLines = if (railScope.fitMetrics.compressionPass > 0) 1 else 2,
                                                            softWrap = true,
                                                            overflow = TextOverflow.Ellipsis,
                                                            modifier = Modifier.weight(1f),
                                                        )
                                                        if (badgeLabel != null) {
                                                            Box(
                                                                contentAlignment = Alignment.Center,
                                                                modifier = Modifier
                                                                    .defaultMinSize(minWidth = 16.dp, minHeight = 16.dp)
                                                                    .clip(look.badgeShape)
                                                                    .background(segColors.badgeBackground)
                                                                    .padding(horizontal = LocalLinkpointDensity.current.microSpacing, vertical = 1.dp)
                                                                    .testTag("lcars_subview_${subViewKey.lowercase()}_${entry.id}_badge"),
                                                            ) {
                                                                Text(
                                                                    text = badgeLabel,
                                                                    style = MaterialTheme.typography.labelSmall,
                                                                    fontWeight = FontWeight.Bold,
                                                                    color = segColors.badgeForeground,
                                                                    maxLines = 1,
                                                                    overflow = TextOverflow.Ellipsis,
                                                                )
                                                            }
                                                        }
                                                        if (!isSlimRail && entry.code.isNotBlank()) {
                                                            Text(
                                                                text = entry.code,
                                                                style = MaterialTheme.typography.labelSmall,
                                                                fontWeight = FontWeight.Bold,
                                                                color = segCodeColor,
                                                                maxLines = 1,
                                                                overflow = TextOverflow.Ellipsis,
                                                            )
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                                // Decorative LCARS lower spine fill block with zero minimum height:
                                // absorbs slack when uncompressed and collapses before shrinking nav items.
                                val terminatorHeight = if (fitMetrics.compressionPass == 0 && remainingHeight > itemSpacing) {
                                    (remainingHeight - itemSpacing).coerceAtLeast(0.dp)
                                } else {
                                    0.dp
                                }
                                if (terminatorHeight >= 18.dp) {
                                    Box(
                                        modifier =
                                        Modifier
                                            .fillMaxWidth()
                                            .height(terminatorHeight.coerceAtMost(48.dp))
                                            .clip(lcars.lowerSpineCapShape)
                                            .background(lcarsColors.lowerSpineBackground)
                                            .padding(horizontal = LocalLinkpointDensity.current.compactSpacing, vertical = 3.dp),
                                        contentAlignment = Alignment.BottomEnd,
                                    ) {
                                        Text(
                                            text = stringResource(R.string.shell_root_47_ok),
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = FontWeight.SemiBold,
                                            color = lcarsColors.lowerSpineForeground,
                                        )
                                    }
                                } else if (terminatorHeight > 0.dp) {
                                    Box(
                                        modifier =
                                        Modifier
                                            .fillMaxWidth()
                                            .height(terminatorHeight)
                                            .clip(lcars.lowerSpineCapShape)
                                            .background(lcarsColors.lowerSpineBackground),
                                    )
                                }
                            }

                            Spacer(Modifier.width(panelGap))
                        }

                        // Main content viewport nestled inside the LCARS elbow (or full-width on compact)
                        ThemedSurface(
                            role = ThemedSurfaceRole.PANEL,
                            modifier =
                            Modifier
                                .weight(1f)
                                .fillMaxHeight(),
                            shape = look.panelShape,
                            containerColor = cs.surface,
                            contentColor = cs.onSurface,
                            border = chromeBorder,
                            useDefaultBorder = false,
                            tonalElevation = chromeElevation,
                            shadowElevation = chromeElevation,
                        ) {
                            CompositionLocalProvider(
                                LocalLcarsRailHostedSubViewKey provides resolvedRailSubViews?.screenKey,
                                LocalShellBottomChromeHeightDp provides lcarsBottomChromeHeightDp,
                            ) {
                                ShellCompactMergedHeaderContent(
                                    host = state.host,
                                    merged = omitTopBar,
                                    content = content,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * 4. Metro / Zune HD: authentic Windows Phone 7 & Zune HD typographic panorama shell —
 * uppercase crisp app eyebrow, massive Light-weight lowercase pivot headers with off-edge
 * muted peek, 0dp flat chrome, and subtle WP7 bottom application bar ellipsis cue.
 */
@Composable
private fun MetroPivotShell(
    state: ShellChromeState,
    content: @Composable () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val navShape = state.look.navIndicatorShape
    val spacingUnit = state.layout.spacingUnit
    val listSpacing = state.look.listSpacing
    val packGeometry = state.packGeometry
    val panelGap = packGeometry.panelGapDp.dp
    val dockBarHeight = packGeometry.dockBarHeightDp.dp
    val compactPolicy = rememberShellCompactHeightPolicy(state)
    val compactPhoneMode = !state.isWide
    val compactWorldMode = isMetroCompactWorldMode(state) && !compactPolicy.useStartRail
    val compactHeaderMinHeight = resolveMetroCompactHeaderMinHeight(
        isWide = state.isWide,
        toolbarHeight = packGeometry.toolbarHeightDp.dp,
    )
    val compactAppBarMinHeight = resolveMetroCompactAppBarMinHeight(
        isWide = state.isWide,
        dockBarHeight = dockBarHeight,
    )
    val chromeBorder = state.look.panelBorder
    val chromeRuleWidth = resolveShellRuleWidth(state.layout.borderWidth)
    val chromeElevation = resolveShellChromeElevation(state.look.shadowPolicy, state.look.cardElevation)
    Row(Modifier.fillMaxSize().background(cs.background)) {
        if (compactPolicy.useStartRail) {
            val railBaseGap = (panelGap * 0.5f).coerceIn(2.dp, 8.dp)
            val railBudget = resolveShellRailChromeBudget(
                baseGap = railBaseGap,
                mergeHeaderIntoRail = compactPolicy.mergeHeaderIntoRail,
                dividerThickness = chromeRuleWidth,
            )
            ScrollableShellRail(
                baseWidth = resolveTextOnlyPackRailBaseWidth(packGeometry),
                maxWidth = SHELL_TEXT_RAIL_MAX_WIDTH,
                modifier =
                Modifier
                    .fillMaxHeight()
                    .background(cs.background)
                    .shadow(chromeElevation, RectangleShape)
                    .testTag("shell_metro_rail"),
                // guardrail-allow-literal-content-padding: layout pack density clamp bounds
                contentPadding = PaddingValues(
                    horizontal = (spacingUnit * 0.85f).coerceIn(8.dp, 12.dp),
                    vertical = (spacingUnit * 0.85f).coerceIn(8.dp, 12.dp),
                ),
                baseGap = railBaseGap,
                itemCount = state.navLayout.wideItems.size,
                baseItemHeight = 48.dp,
                baseHeaderHeight = railBudget.baseHeaderHeight,
                minHeaderHeight = railBudget.minHeaderHeight,
                extraFixedHeight = railBudget.extraFixedHeight,
                overflowFadeColor = cs.background,
            ) {
                if (compactPolicy.mergeHeaderIntoRail) {
                    ShellCompactRailHeaderSection(state = state)
                    ThemedHorizontalDivider(thickness = chromeRuleWidth)
                }
                for (dest in state.navLayout.wideItems) {
                    val active = state.isDestinationActive(dest)
                    val badgeCount = state.badgeCount(dest)
                    Row(
                        modifier =
                        Modifier
                            .fillMaxWidth()
                            .minimumInteractiveComponentSize()
                            .defaultMinSize(minWidth = 48.dp)
                            .railItemModifier(selected = active, destination = dest)
                            .clip(navShape)
                            .shellTabSelectable(
                                selected = active,
                                shape = navShape,
                                onClick = { state.onSelectDestination(dest) },
                            )
                            .shellChatDropTarget(state, dest, RectangleShape)
                            .padding(vertical = if (fitMetrics.compressionPass > 0) LocalLinkpointDensity.current.microSpacing else LocalLinkpointDensity.current.compactSpacing, horizontal = LocalLinkpointDensity.current.microSpacing)
                            .testTag("nav_tab_${dest.testTagKey}"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                    ) {
                        Box(
                            modifier =
                            Modifier
                                .width(3.dp)
                                .height(24.dp)
                                .background(if (active) cs.primary else Color.Transparent),
                        )
                        Text(
                            text = localizedTabLabel(dest, ShellTabLabelCasing.LOWERCASE, useRailLabel = true),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = if (active) FontWeight.Normal else FontWeight.Light,
                            color = if (active) cs.onBackground else lp.mutedTabOnBackground,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        ShellTabBadge(count = badgeCount, destination = dest, active = active)
                    }
                }
            }
            ThemedVerticalDivider(thickness = chromeRuleWidth)
        }

        ShellScaffoldFrame(
            state = state,
            modifier = Modifier.weight(1f),
            containerColor = cs.background,
            hideBottomBarOnWide = true,
            topBar = {
                ShellTopBarFrame(
                    host = state.host,
                    modifier =
                    Modifier
                        .background(cs.background)
                        .testTag("shell_metro_pivot"),
                ) {
                    val ultraCompactMetro = !state.isWide && state.isUltraCompact
                    if (ultraCompactMetro) {
                        ShellHeaderRow(
                            state = state,
                            modifier = Modifier.padding(start = LocalLinkpointDensity.current.screenPadding, end = LocalLinkpointDensity.current.microSpacing, top = 0.dp),
                            titleText = stringResource(R.string.shell_root_linkpoint, state.title.uppercase()),
                            subtitleText = "",
                            titleStyle = MaterialTheme.typography.labelMedium,
                            titleColor = cs.primary,
                            titleFontWeight = FontWeight.Bold,
                            titleLetterSpacing = 1.4.sp,
                            minHeight = 48.dp,
                        )
                    } else if (!compactWorldMode) {
                        // Crisp WP7/Zune uppercase app eyebrow row
                        ShellHeaderRow(
                            state = state,
                            modifier = Modifier.padding(
                                start = LocalLinkpointDensity.current.sectionSpacing,
                                end = LocalLinkpointDensity.current.compactSpacing,
                                top = if (compactPolicy.collapseHeaderToSingleLine || compactPhoneMode) 0.dp else LocalLinkpointDensity.current.compactSpacing,
                            ),
                            titleText = stringResource(R.string.shell_root_linkpoint, state.title.uppercase()),
                            subtitleText = if (compactPhoneMode) "" else state.subtitle.lowercase(),
                            titleStyle = MaterialTheme.typography.labelMedium,
                            titleColor = cs.primary,
                            titleFontWeight = FontWeight.Bold,
                            titleLetterSpacing = 1.4.sp,
                            minHeight = compactHeaderMinHeight,
                        )
                    }
                    if (!compactPolicy.useStartRail && !state.isUltraCompact) {
                        val bookLeadingPaneWidthDp = rememberBookLeadingPaneWidthDp(
                            viewportWidthDp = state.viewportWidthDp ?: rememberWindowWidthDp(),
                        )
                        // Zune/WP7 horizontal panorama pivot strip (5 canonical compactPivotSections, 0dp accent rule)
                        val pivotItems = state.navLayout.pivotItems
                        val pivotStrip: @Composable () -> Unit = {
                            AdaptiveCompactNavBar(
                                items = pivotItems,
                                selectedItem = state.selectedDestination.takeIf { it in pivotItems },
                                modifier = if (bookLeadingPaneWidthDp != null) {
                                    Modifier.widthIn(max = bookLeadingPaneWidthDp)
                                } else {
                                    Modifier
                                },
                                forceScroll = true,
                                contentPadding = resolveMetroCompactPivotContentPadding(
                                    spacingUnit = spacingUnit,
                                    compactPhoneMode = compactPhoneMode,
                                ),
                                scrollHorizontalArrangement = Arrangement.spacedBy((listSpacing * 2f).coerceIn(12.dp, 24.dp)),
                                verticalAlignment = if (compactPhoneMode) Alignment.CenterVertically else Alignment.Bottom,
                            ) { dest, itemModifier, _ ->
                                MetroCompactPivotTab(
                                    dest = dest,
                                    active = state.isDestinationActive(dest),
                                    badgeCount = state.badgeCount(dest),
                                    compactPhoneMode = compactPhoneMode,
                                    navShape = navShape,
                                    onSelect = { state.onSelectDestination(dest) },
                                    modifier = itemModifier,
                                )
                            }
                        }
                        if (bookLeadingPaneWidthDp != null) {
                            Box(
                                modifier = Modifier.fillMaxWidth(),
                                contentAlignment = Alignment.CenterStart,
                            ) {
                                pivotStrip()
                            }
                        } else {
                            pivotStrip()
                        }
                    }
                }
            },
            bottomBar = {
                if (!state.isWide && state.isUltraCompact) {
                    ShellBottomBarContainer(
                        minHeight = 52.dp,
                        color = cs.surfaceContainerLow,
                        border = chromeBorder,
                        verticalArrangement = Arrangement.Center,
                        modifier = Modifier.testTag("shell_metro_appbar"),
                    ) {
                        AdaptiveCompactNavBar(
                            items = state.navLayout.compactItems,
                            selectedItem = state.navLayout.compactSelectionFor(state.selectedDestination),
                            contentPadding = PaddingValues(
                                horizontal = (spacingUnit * 0.4f).coerceIn(LocalLinkpointDensity.current.microSpacing, LocalLinkpointDensity.current.compactSpacing),
                                vertical = 2.dp,
                            ),
                            horizontalArrangement = Arrangement.spacedBy((listSpacing * 0.3f).coerceIn(2.dp, 4.dp)),
                            scrollHorizontalArrangement = Arrangement.spacedBy((listSpacing * 0.3f).coerceIn(2.dp, 4.dp)),
                        ) { dest, itemModifier, isScrollable ->
                            val active = state.navLayout.compactSelectionFor(state.selectedDestination) == dest
                            val badgeCount = state.badgeCount(dest)
                            val fg = if (active) cs.primary else lp.mutedTabOnBackground
                            Column(
                                modifier =
                                itemModifier
                                    .minimumInteractiveComponentSize()
                                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                    .clip(navShape)
                                    .shellTabSelectable(
                                        selected = active,
                                        shape = navShape,
                                        onClick = { state.onSelectDestination(dest) },
                                    ).padding(vertical = 2.dp, horizontal = if (isScrollable) LocalLinkpointDensity.current.listSpacing else LocalLinkpointDensity.current.microSpacing)
                                    .testTag("nav_tab_${dest.testTagKey}"),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing, Alignment.CenterVertically),
                            ) {
                                Box(
                                    modifier =
                                    Modifier
                                        .width(if (active) 24.dp else 0.dp)
                                        .height(2.dp)
                                        .background(if (active) cs.primary else Color.Transparent),
                                )
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                                ) {
                                    ShellBadgedTabIcon(
                                        destination = dest,
                                        badgeCount = badgeCount,
                                        tint = fg,
                                        iconSize = 16.dp,
                                        active = active,
                                    )
                                    Text(
                                        text = localizedTabLabel(dest, ShellTabLabelCasing.LOWERCASE),
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = if (active) FontWeight.Bold else FontWeight.Light,
                                        color = fg,
                                        maxLines = 1,
                                        softWrap = false,
                                        overflow = if (isScrollable) TextOverflow.Clip else TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    }
                } else {
                    // Authentic WP7 minimalist application bar strip with interactive ellipsis menu for secondary destinations
                    val windowClass = currentLinkpointWindowClass()
                    val balanceFoldedIntoHeaderOverflow =
                        state.isUltraCompactWidth ||
                            shouldFoldBalanceIntoOverflow(windowClass.widthDp.toInt())
                    val pivotItems = state.navLayout.pivotItems
                    val overflowActions = metroOverflowMenuActions(
                        state = state,
                        includeHeaderActions = compactWorldMode,
                        pivotItems = pivotItems,
                    )
                    val overflowStateDescription = if (state.selectedDestination !in pivotItems) {
                        localizedTabLabel(state.selectedDestination)
                    } else {
                        null
                    }
                    ShellBottomBarContainer(
                        minHeight = compactAppBarMinHeight,
                        color = cs.surfaceContainerLow,
                        border = chromeBorder,
                        verticalArrangement = Arrangement.Center,
                        modifier = Modifier.testTag("shell_metro_appbar"),
                    ) {
                        MetroCompactAppBarRow(
                            statusText = formatMetroCompactAppBarStatusText(
                                destinationLabel = localizedTabLabel(
                                    state.selectedDestination,
                                    ShellTabLabelCasing.LOWERCASE,
                                ),
                                balance = state.balance,
                                compactWorldMode = compactWorldMode,
                                balanceFoldedIntoHeaderOverflow = balanceFoldedIntoHeaderOverflow,
                            ),
                            actions = overflowActions,
                            overflowStateDescription = overflowStateDescription,
                        )
                    }
                }
            },
            content = content,
        )
    }
}

internal fun resolveRuleAndRailBaseHeaderHeight(mergeHeaderIntoRail: Boolean): Dp = if (mergeHeaderIntoRail) 104.dp else 56.dp

internal fun resolveRuleAndRailMinHeaderHeight(
    mergeHeaderIntoRail: Boolean,
    fontScale: Float = 1f,
): Dp {
    val safeFontScale = if (fontScale.isFinite()) fontScale.coerceAtLeast(1f) else 1f
    // Compressed header column: 2dp top padding + 2-line labelSmall wordmark (32dp * fontScale)
    // + 2dp spacer + 2dp accent bar + 2dp spacer.
    val compressedWordmarkBlockHeight = 8.dp + 32.dp * safeFontScale
    return if (mergeHeaderIntoRail) {
        SHELL_FIT_RAIL_STANDARD_MIN_HEIGHT + compressedWordmarkBlockHeight
    } else {
        compressedWordmarkBlockHeight
    }
}

/**
 * Resolves a WCAG 2.1 AA non-text contrast (>= 3.0:1) active tab indicator color for
 * [RuleAndRailShell]'s wide left rail bar and compact bottom bar stripe against
 * [primaryContainer].
 *
 * Keeps raw [primary] when it already meets [ColorContrast.WCAG_AA_CHROME] against
 * [primaryContainer], falls back to [onPrimaryContainer] when [primary] fails, and adjusts
 * lightness via [ColorContrast.ensureMinContrast] if neither token passes on a custom theme.
 */
internal fun resolveRuleAndRailActiveTabIndicatorColor(
    primary: Color,
    primaryContainer: Color,
    onPrimaryContainer: Color,
): Color = ColorContrast.bestOnColor(
    container = primaryContainer,
    preferred = primary,
    alternate = onPrimaryContainer,
    minRatio = ColorContrast.WCAG_AA_CHROME,
)

/** 5. Art Deco: architectural left rail on wide screens and double-ruled bottom bar on phones. */
@Composable
private fun RuleAndRailShell(
    state: ShellChromeState,
    content: @Composable () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val navShape = state.look.navIndicatorShape
    val spacingUnit = state.layout.spacingUnit
    val listSpacing = state.look.listSpacing
    val packGeometry = state.packGeometry
    val panelGap = packGeometry.panelGapDp.dp
    val dockBarHeight = packGeometry.dockBarHeightDp.dp
    val chromeBorder = state.look.panelBorder
    val chromeRuleWidth = resolveShellRuleWidth(state.layout.borderWidth)
    val chromeElevation = resolveShellChromeElevation(state.look.shadowPolicy, state.look.cardElevation)
    val compactPolicy = rememberShellCompactHeightPolicy(state)
    val activeTabIndicatorColor = resolveRuleAndRailActiveTabIndicatorColor(
        primary = cs.primary,
        primaryContainer = cs.primaryContainer,
        onPrimaryContainer = cs.onPrimaryContainer,
    )

    Row(
        modifier =
        Modifier
            .fillMaxSize()
            .background(cs.background)
            .testTag("shell_rule_rail"),
    ) {
        if (compactPolicy.useStartRail) {
            val ruleRailMinHeaderHeight = resolveRuleAndRailMinHeaderHeight(
                mergeHeaderIntoRail = compactPolicy.mergeHeaderIntoRail,
                fontScale = currentEffectiveFontScale(),
            )
            val ruleRailBaseHeaderHeight = maxOf(
                resolveRuleAndRailBaseHeaderHeight(compactPolicy.mergeHeaderIntoRail),
                ruleRailMinHeaderHeight,
            )
            ScrollableShellRail(
                baseWidth = resolvePackRailBaseWidth(packGeometry),
                modifier =
                Modifier
                    .fillMaxHeight()
                    .background(cs.surfaceContainerLow)
                    .shadow(chromeElevation, RectangleShape)
                    .testTag("shell_rule_rail_rail"),
                // guardrail-allow-literal-content-padding: layout pack density clamp bounds
                contentPadding = PaddingValues(vertical = (spacingUnit * 0.5f).coerceIn(4.dp, 10.dp)),
                baseGap = (panelGap * 0.5f).coerceIn(0.dp, 6.dp),
                itemCount = state.navLayout.wideItems.size,
                baseItemHeight = 68.dp,
                baseHeaderHeight = ruleRailBaseHeaderHeight,
                minHeaderHeight = ruleRailMinHeaderHeight,
                horizontalAlignment = Alignment.CenterHorizontally,
                overflowFadeColor = cs.surfaceContainerLow,
            ) {
                val isCompressed = fitMetrics.compressionPass > 0
                val allowCompressedTwoLines = fitMetrics.itemHeight >= 58.dp
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    if (compactPolicy.mergeHeaderIntoRail) {
                        ShellCompactRailHeaderSection(state = state)
                    }
                    ShellStackedRailWordmark(
                        state = state,
                        modifier =
                        Modifier
                            .padding(
                                top = if (isCompressed) 2.dp else LocalLinkpointDensity.current.microSpacing,
                                start = LocalLinkpointDensity.current.microSpacing,
                                end = LocalLinkpointDensity.current.microSpacing,
                            ).testTag("shell_rule_rail_wordmark"),
                        foregroundColor = cs.primary,
                        surfaceColor = cs.surfaceContainerLow,
                    )
                    val accentSpacer = if (isCompressed) 2.dp else 6.dp
                    Spacer(Modifier.height(accentSpacer))
                    Box(
                        modifier =
                        Modifier
                            .width(24.dp)
                            .height(2.dp)
                            .background(cs.primary),
                    )
                    Spacer(Modifier.height(accentSpacer))
                }
                val itemHairlineColor =
                    resolveThemedDividerStyle(
                        state.look,
                        style = ThemedDividerStyle.SUBTLE,
                        surfaceColor = cs.surfaceContainerLow,
                    ).color
                val itemHairlineThickness = (chromeRuleWidth * 0.5f).coerceAtLeast(0.5.dp)
                val activeTabContentColor = ColorContrast.bestOnColor(
                    container = cs.primaryContainer,
                    preferred = cs.onPrimaryContainer,
                    alternate = cs.onSurface,
                    minRatio = ColorContrast.WCAG_AA_TEXT,
                )
                for (dest in state.navLayout.wideItems) {
                    val active = state.isDestinationActive(dest)
                    val badgeCount = state.badgeCount(dest)
                    Row(
                        modifier =
                        Modifier
                            .fillMaxWidth()
                            .minimumInteractiveComponentSize()
                            .defaultMinSize(minWidth = 48.dp)
                            .railItemModifier(selected = active, destination = dest)
                            .clip(navShape)
                            .background(if (active) cs.primaryContainer else Color.Transparent)
                            .drawBehind {
                                val strokePx = itemHairlineThickness.toPx()
                                val y = size.height - strokePx * 0.5f
                                drawLine(
                                    color = itemHairlineColor,
                                    start = Offset(0f, y),
                                    end = Offset(size.width, y),
                                    strokeWidth = strokePx,
                                )
                            }
                            .shellTabSelectable(
                                selected = active,
                                shape = navShape,
                                onClick = { state.onSelectDestination(dest) },
                            )
                            .shellChatDropTarget(state, dest, RectangleShape)
                            .testTag("nav_tab_${dest.testTagKey}"),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            modifier =
                            Modifier
                                .width(3.dp)
                                .height(32.dp)
                                .background(if (active) activeTabIndicatorColor else Color.Transparent),
                        )
                        Column(
                            modifier =
                            Modifier
                                .weight(1f)
                                .padding(
                                    vertical = if (isCompressed) 2.dp else LocalLinkpointDensity.current.menuItemVerticalPadding,
                                    horizontal = if (isCompressed) 2.dp else LocalLinkpointDensity.current.microSpacing,
                                ),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center,
                        ) {
                            ShellBadgedTabIcon(
                                destination = dest,
                                badgeCount = badgeCount,
                                tint = if (active) activeTabContentColor else cs.onSurfaceVariant,
                                modifier = Modifier.testTag("nav_tab_icon_${dest.testTagKey}"),
                                iconSize = if (isCompressed) 18.dp else 20.dp,
                                active = active,
                            )
                            Spacer(Modifier.height(if (isCompressed) 2.dp else 3.dp))
                            val railTabLabel = localizedTabLabel(
                                dest,
                                ShellTabLabelCasing.UPPERCASE,
                                useRailLabel = true,
                            )
                            val railTabColor = if (active) activeTabContentColor else cs.onSurfaceVariant
                            val baseLabelStyle = MaterialTheme.typography.labelSmall
                            val railTabStyle = if (isCompressed) {
                                baseLabelStyle.copy(
                                    letterSpacing = 0.2.sp,
                                    lineHeight = if (allowCompressedTwoLines) (baseLabelStyle.lineHeight.value * 0.8125f).sp else baseLabelStyle.lineHeight,
                                )
                            } else {
                                baseLabelStyle
                            }
                            if (isCompressed && !allowCompressedTwoLines) {
                                Text(
                                    text = railTabLabel,
                                    style = railTabStyle,
                                    color = railTabColor,
                                    maxLines = 1,
                                    softWrap = true,
                                    textAlign = TextAlign.Center,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("nav_tab_label_${dest.testTagKey}"),
                                )
                            } else {
                                Text(
                                    text = railTabLabel,
                                    style = railTabStyle,
                                    color = railTabColor,
                                    maxLines = 2,
                                    softWrap = true,
                                    textAlign = TextAlign.Center,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("nav_tab_label_${dest.testTagKey}"),
                                )
                            }
                        }
                    }
                }
            }

            ThemedVerticalDivider(thickness = chromeRuleWidth)
        }

        ShellScaffoldFrame(
            state = state,
            modifier = Modifier.weight(1f),
            containerColor = cs.background,
            topBar = {
                ShellTopBarFrame(
                    host = state.host,
                    modifier = Modifier.background(cs.surface),
                ) {
                    if (!compactPolicy.collapseHeaderToSingleLine) {
                        // Signature leading double hairline architectural stepped rule with metallic gold highlights
                        ArtDecoRuleHeaderDivider(
                            modifier = Modifier.testTag("shell_rule_rail_top_divider"),
                            metallic = LocalLinkpoint.current.metallic,
                            fallbackAccent = cs.primary,
                            showSteppedTicks = true,
                            surfaceBackground = cs.surface,
                        )
                    }
                    ShellHeaderWithBottomRule(
                        overlayRule = compactPolicy.collapseHeaderToSingleLine,
                        rule = {
                            ThemedHorizontalDivider(
                                modifier = Modifier.testTag("shell_rule_rail_bottom_header_divider"),
                                thickness = chromeRuleWidth,
                                color = cs.outlineVariant,
                            )
                        },
                    ) {
                        val headerTitleColor = ColorContrast.ensureMinContrast(
                            fg = cs.primary,
                            bg = cs.surface,
                            minRatio = ColorContrast.WCAG_AA_TEXT,
                        )
                        val showRuleSubtitle = !compactPolicy.collapseHeaderToSingleLine && state.subtitle.isNotBlank()
                        Column(Modifier.fillMaxWidth()) {
                            ShellHeaderRow(
                                state = state,
                                modifier =
                                Modifier
                                    .padding(
                                        start = LocalLinkpointDensity.current.screenPadding,
                                        end = LocalLinkpointDensity.current.microSpacing,
                                        top = if (compactPolicy.collapseHeaderToSingleLine) 0.dp else LocalLinkpointDensity.current.compactSpacing,
                                        bottom = if (compactPolicy.collapseHeaderToSingleLine || showRuleSubtitle) 0.dp else LocalLinkpointDensity.current.compactSpacing,
                                    ).testTag("shell_rule_rail_header_row"),
                                titleText = state.title.uppercase(),
                                subtitleText = "",
                                titleStyle = MaterialTheme.typography.titleSmall,
                                titleColor = headerTitleColor,
                                titleFontWeight = FontWeight.SemiBold,
                                titleLetterSpacing = 0.35.em,
                                titleTextAlign = TextAlign.Center,
                                collapseToSingleLine = compactPolicy.collapseHeaderToSingleLine,
                            )
                            if (showRuleSubtitle) {
                                Text(
                                    text = state.subtitle.uppercase(),
                                    style = MaterialTheme.typography.labelSmall.copy(letterSpacing = 0.16.em),
                                    color = ColorContrast.ensureMinContrast(
                                        fg = cs.onSurfaceVariant,
                                        bg = cs.surface,
                                        minRatio = ColorContrast.WCAG_AA_TEXT,
                                    ),
                                    textAlign = TextAlign.Center,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(
                                            start = LocalLinkpointDensity.current.screenPadding,
                                            end = LocalLinkpointDensity.current.screenPadding,
                                            top = 2.dp,
                                            bottom = LocalLinkpointDensity.current.compactSpacing,
                                        )
                                        .testTag("shell_rule_rail_subtitle"),
                                )
                            }
                        }
                    }
                }
            },
            bottomBar = {
                ShellBottomBarContainer(
                    minHeight = dockBarHeight,
                    color = cs.surfaceContainerLow,
                    border = chromeBorder,
                    topDividerStyle = ThemedDividerStyle.DOUBLE_EDITORIAL,
                    modifier = Modifier.testTag("shell_rule_rail_bar"),
                ) {
                    ThemedHorizontalDivider(
                        modifier = Modifier.testTag("shell_rule_rail_bottom_divider"),
                        thickness = chromeRuleWidth,
                        color = cs.primary,
                        style = ThemedDividerStyle.DOUBLE_EDITORIAL,
                    )
                    val barHorizontalPadding = (spacingUnit * 0.25f).coerceIn(0.dp, 4.dp)
                    val activeCompactTabContentColor = ColorContrast.bestOnColor(
                        container = cs.primaryContainer,
                        preferred = cs.onPrimaryContainer,
                        alternate = cs.onSurface,
                        minRatio = ColorContrast.WCAG_AA_TEXT,
                    )
                    val ruleRailTabLabelStyle = MaterialTheme.typography.labelSmall
                    val ruleRailTabHorizontalPadding = 2.dp
                    val ruleRailAvailableWidthDp =
                        state.viewportWidthDp?.takeIf { it > 0.dp }
                            ?: LocalCompactNavBarAvailableWidth.current
                            ?: rememberCompactNavBarAvailableWidthDp()
                    val ruleRailNeedsOverflowScroll = rememberCompactNavBarNeedsOverflowScroll(
                        items = state.navLayout.compactItems,
                        labelStyle = ruleRailTabLabelStyle,
                        casing = ShellTabLabelCasing.UPPERCASE,
                        barHorizontalPadding = barHorizontalPadding,
                        interTabSpacing = 0.dp,
                        tabHorizontalPadding = ruleRailTabHorizontalPadding,
                        availableWidthDp = ruleRailAvailableWidthDp,
                    )
                    AdaptiveCompactNavBar(
                        items = state.navLayout.compactItems,
                        selectedItem = state.navLayout.compactSelectionFor(state.selectedDestination),
                        contentPadding = PaddingValues(
                            start = barHorizontalPadding,
                            top = LocalLinkpointDensity.current.microSpacing.coerceAtLeast(4.dp),
                            end = barHorizontalPadding,
                        ),
                        horizontalArrangement = Arrangement.SpaceEvenly,
                        scrollHorizontalArrangement = Arrangement.spacedBy((listSpacing * 0.5f).coerceIn(2.dp, 8.dp)),
                        forceScroll = ruleRailNeedsOverflowScroll,
                        availableWidthDp = ruleRailAvailableWidthDp,
                        overflowFadeColor = cs.surfaceContainerLow,
                    ) { dest, itemModifier, isScrollable ->
                        val active = state.navLayout.compactSelectionFor(state.selectedDestination) == dest
                        val badgeCount = state.badgeCount(dest)
                        Column(
                            modifier =
                            itemModifier
                                .minimumInteractiveComponentSize()
                                .defaultMinSize(minWidth = 48.dp, minHeight = 52.dp)
                                .clip(navShape)
                                .background(if (active) cs.primaryContainer else Color.Transparent)
                                .shellTabSelectable(
                                    selected = active,
                                    shape = navShape,
                                    onClick = { state.onSelectDestination(dest) },
                                ).testTag("nav_tab_${dest.testTagKey}"),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Box(
                                modifier =
                                (if (isScrollable) Modifier.width(32.dp) else Modifier.fillMaxWidth(0.7f))
                                    .height(3.dp)
                                    .background(if (active) activeTabIndicatorColor else Color.Transparent),
                            )
                            Column(
                                modifier = Modifier.padding(
                                    vertical = LocalLinkpointDensity.current.microSpacing,
                                    horizontal = if (isScrollable) LocalLinkpointDensity.current.listSpacing else ruleRailTabHorizontalPadding,
                                ),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                            ) {
                                ShellBadgedTabIcon(
                                    destination = dest,
                                    badgeCount = badgeCount,
                                    tint = if (active) activeCompactTabContentColor else cs.onSurfaceVariant,
                                    iconSize = 18.dp,
                                    active = active,
                                )
                                Text(
                                    text = localizedTabLabel(dest, ShellTabLabelCasing.UPPERCASE),
                                    style = ruleRailTabLabelStyle,
                                    color = if (active) activeCompactTabContentColor else cs.onSurfaceVariant,
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = if (isScrollable) TextOverflow.Clip else TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            },
            content = content,
        )
    }
}

private val PRESS_RAIL_BASE_HEADER_HEIGHT = 32.dp
private val PRESS_RAIL_BASE_EXTRA_FIXED_HEIGHT = 12.dp

/**
 * Resolved vertical chrome budget for [PressEditorialShell]'s start rail.
 *
 * Scales the `Contents` header block for [fontScale] while preserving the unmerged `1.0x` baseline
 * (`32.dp` base, `28.dp` min, `12.dp` extra fixed height). When `mergeHeaderIntoRail` is active,
 * expands the header budget by the `48.dp` compact rail overflow trigger plus the merged divider
 * and two extra `Column` gaps.
 */
@Immutable
internal data class PressRailChromeBudget(
    val baseHeaderHeight: Dp,
    val minHeaderHeight: Dp,
    val extraFixedHeight: Dp,
)

internal fun resolvePressRailChromeBudget(
    baseGap: Dp,
    mergeHeaderIntoRail: Boolean,
    dividerThickness: Dp,
    fontScale: Float = 1f,
): PressRailChromeBudget {
    val safeGap = baseGap.coerceAtLeast(0.dp)
    val safeDivider = dividerThickness.coerceAtLeast(0.dp)
    val safeFontScale = if (fontScale.isFinite()) fontScale.coerceAtLeast(1f) else 1f
    val contentsRuleThickness = (safeDivider * 1.5f).coerceAtLeast(1.5.dp)
    val contentsLabelHeight = 16.dp * safeFontScale
    val contentsBaseHeaderHeight = maxOf(
        PRESS_RAIL_BASE_HEADER_HEIGHT,
        contentsLabelHeight + contentsRuleThickness + 12.dp,
    )
    val contentsMinHeaderHeight = maxOf(
        SHELL_FIT_RAIL_MIN_HEADER_HEIGHT,
        contentsLabelHeight + contentsRuleThickness + 4.dp,
    )
    return if (mergeHeaderIntoRail) {
        PressRailChromeBudget(
            baseHeaderHeight = SHELL_FIT_RAIL_STANDARD_MIN_HEIGHT + contentsBaseHeaderHeight,
            minHeaderHeight = SHELL_FIT_RAIL_STANDARD_MIN_HEIGHT + contentsMinHeaderHeight,
            extraFixedHeight = PRESS_RAIL_BASE_EXTRA_FIXED_HEIGHT + safeDivider + safeGap * 2,
        )
    } else {
        PressRailChromeBudget(
            baseHeaderHeight = contentsBaseHeaderHeight,
            minHeaderHeight = contentsMinHeaderHeight,
            extraFixedHeight = PRESS_RAIL_BASE_EXTRA_FIXED_HEIGHT,
        )
    }
}

/** 6. Press: editorial serif masthead framed by ink rules + clean ruled index strip. */
@Composable
private fun PressEditorialShell(
    state: ShellChromeState,
    content: @Composable () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val navShape = state.look.navIndicatorShape
    val spacingUnit = state.layout.spacingUnit
    val listSpacing = state.look.listSpacing
    val packGeometry = state.packGeometry
    val panelGap = packGeometry.panelGapDp.dp
    val dockBarHeight = packGeometry.dockBarHeightDp.dp
    val chromeRuleWidth = resolveShellRuleWidth(state.layout.borderWidth)
    val chromeElevation = resolveShellChromeElevation(state.look.shadowPolicy, state.look.cardElevation)
    val compactPolicy = rememberShellCompactHeightPolicy(state)
    Row(Modifier.fillMaxSize().background(cs.background)) {
        if (compactPolicy.useStartRail) {
            val railBaseGap = (panelGap * 0.5f).coerceIn(0.dp, 6.dp)
            val railBudget = resolvePressRailChromeBudget(
                baseGap = railBaseGap,
                mergeHeaderIntoRail = compactPolicy.mergeHeaderIntoRail,
                dividerThickness = chromeRuleWidth,
                fontScale = currentEffectiveFontScale(),
            )
            ScrollableShellRail(
                baseWidth = resolveTextOnlyPackRailBaseWidth(packGeometry),
                maxWidth = SHELL_TEXT_RAIL_MAX_WIDTH,
                modifier =
                Modifier
                    .fillMaxHeight()
                    .background(cs.background)
                    .shadow(chromeElevation, RectangleShape)
                    .testTag("shell_press_rail"),
                // guardrail-allow-literal-content-padding: layout pack density clamp bounds
                contentPadding = PaddingValues(
                    horizontal = (spacingUnit * 0.6f).coerceIn(6.dp, 10.dp),
                    vertical = spacingUnit.coerceIn(8.dp, 14.dp),
                ),
                baseGap = railBaseGap,
                itemCount = state.navLayout.wideItems.size,
                baseItemHeight = 48.dp,
                baseHeaderHeight = railBudget.baseHeaderHeight,
                minHeaderHeight = railBudget.minHeaderHeight,
                extraFixedHeight = railBudget.extraFixedHeight,
                overflowFadeColor = cs.background,
            ) {
                if (compactPolicy.mergeHeaderIntoRail) {
                    ShellCompactRailHeaderSection(state = state)
                    ThemedHorizontalDivider(thickness = chromeRuleWidth)
                }
                val railScope = this
                val isCompressed = fitMetrics.compressionPass > 0
                Column(modifier = Modifier.fillMaxWidth()) {
                    Text(
                        stringResource(R.string.shell_root_contents),
                        style = MaterialTheme.typography.labelSmall,
                        color = cs.onSurfaceVariant,
                    )
                    ThemedHorizontalDivider(
                        thickness = (chromeRuleWidth * 1.5f).coerceAtLeast(1.5.dp),
                        color = cs.onBackground,
                        modifier = Modifier.padding(vertical = if (isCompressed) 2.dp else LocalLinkpointDensity.current.compactSpacing),
                    )
                }
                for (dest in state.navLayout.wideItems) {
                    val active = state.isDestinationActive(dest)
                    val badgeCount = state.badgeCount(dest)
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier =
                            with(railScope) {
                                Modifier
                                    .fillMaxWidth()
                                    .minimumInteractiveComponentSize()
                                    .defaultMinSize(minWidth = 48.dp)
                                    .railItemModifier(selected = active, destination = dest)
                            }
                                .clip(navShape)
                                .shellTabSelectable(
                                    selected = active,
                                    shape = navShape,
                                    onClick = { state.onSelectDestination(dest) },
                                )
                                .shellChatDropTarget(state, dest, RectangleShape)
                                .padding(vertical = if (isCompressed) LocalLinkpointDensity.current.microSpacing else LocalLinkpointDensity.current.menuItemVerticalPadding, horizontal = LocalLinkpointDensity.current.microSpacing)
                                .testTag("nav_tab_${dest.testTagKey}"),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                        ) {
                            Text(
                                text = localizedTabLabel(dest, useRailLabel = true),
                                style = MaterialTheme.typography.titleSmall.copy(
                                    fontFamily = state.layout.bodyFontFamily,
                                ),
                                fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
                                color = if (active) cs.primary else cs.onSurfaceVariant,
                                maxLines = if (isCompressed) 1 else 2,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false),
                            )
                            ShellTabBadge(count = badgeCount, destination = dest, active = active)
                        }
                        ThemedHorizontalDivider(
                            thickness = (chromeRuleWidth * 0.5f).coerceAtLeast(0.5.dp),
                            style = ThemedDividerStyle.SUBTLE,
                        )
                    }
                }
            }
            ThemedVerticalDivider(thickness = chromeRuleWidth)
        }

        ShellScaffoldFrame(
            state = state,
            modifier = Modifier.weight(1f),
            containerColor = cs.background,
            topBar = {
                ShellTopBarFrame(
                    host = state.host,
                    modifier = Modifier.background(cs.background),
                ) {
                    val typography = MaterialTheme.typography
                    ShellHeaderWithBottomRule(
                        overlayRule = compactPolicy.collapseHeaderToSingleLine,
                        rule = {
                            ThemedHorizontalDivider(
                                modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.screenPadding),
                                style = ThemedDividerStyle.DOUBLE_EDITORIAL,
                            )
                        },
                    ) {
                        ShellHeaderRow(
                            state = state,
                            modifier = Modifier.padding(
                                start = LocalLinkpointDensity.current.sectionSpacing,
                                end = LocalLinkpointDensity.current.compactSpacing,
                                top = if (compactPolicy.collapseHeaderToSingleLine) 0.dp else LocalLinkpointDensity.current.menuItemVerticalPadding,
                                bottom = if (compactPolicy.collapseHeaderToSingleLine) 0.dp else LocalLinkpointDensity.current.compactSpacing,
                            ),
                            titleStyle = LayoutPacks.editorialMastheadTitleStyle(state.layout, typography),
                            subtitleStyle = LayoutPacks.editorialMastheadSubtitleStyle(state.layout, typography),
                        )
                    }
                }
            },
            bottomBar = {
                ShellBottomBarContainer(
                    minHeight = dockBarHeight,
                    color = cs.surface,
                    modifier = Modifier.testTag("shell_press_bar"),
                ) {
                    ThemedHorizontalDivider(thickness = chromeRuleWidth)
                    AdaptiveCompactNavBar(
                        items = state.navLayout.compactItems,
                        selectedItem = state.navLayout.compactSelectionFor(state.selectedDestination),
                        contentPadding = PaddingValues(horizontal = (spacingUnit * 0.25f).coerceIn(0.dp, LocalLinkpointDensity.current.microSpacing)),
                        horizontalArrangement = Arrangement.SpaceEvenly,
                        scrollHorizontalArrangement = Arrangement.spacedBy((listSpacing * 0.5f).coerceIn(2.dp, 8.dp)),
                    ) { dest, itemModifier, isScrollable ->
                        val active = state.navLayout.compactSelectionFor(state.selectedDestination) == dest
                        val badgeCount = state.badgeCount(dest)
                        Column(
                            modifier =
                            itemModifier
                                .minimumInteractiveComponentSize()
                                .defaultMinSize(minWidth = 48.dp, minHeight = 52.dp)
                                .clip(navShape)
                                .shellTabSelectable(
                                    selected = active,
                                    shape = navShape,
                                    onClick = { state.onSelectDestination(dest) },
                                ).padding(horizontal = if (isScrollable) LocalLinkpointDensity.current.listSpacing else 0.dp)
                                .testTag("nav_tab_${dest.testTagKey}"),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Spacer(Modifier.height(LocalLinkpointDensity.current.compactSpacing))
                            ShellBadgedTabIcon(
                                destination = dest,
                                badgeCount = badgeCount,
                                tint = if (active) cs.primary else cs.onSurfaceVariant,
                                iconSize = 18.dp,
                                active = active,
                            )
                            Spacer(Modifier.height(2.dp))
                            Text(
                                text = localizedTabLabel(dest),
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
                                color = if (active) cs.primary else cs.onSurfaceVariant,
                                maxLines = 1,
                                softWrap = false,
                                overflow = if (isScrollable) TextOverflow.Clip else TextOverflow.Ellipsis,
                            )
                            Spacer(Modifier.height(2.dp))
                            Box(
                                modifier =
                                (if (isScrollable) Modifier.width(32.dp) else Modifier.fillMaxWidth(0.7f))
                                    .height(chromeRuleWidth.coerceIn(1.dp, 1.5.dp))
                                    .background(if (active) cs.primary else Color.Transparent)
                                    .then(
                                        if (active) {
                                            Modifier.testTag("press_compact_tab_underline_${dest.testTagKey}")
                                        } else {
                                            Modifier
                                        },
                                    ),
                            )
                            Spacer(Modifier.height(LocalLinkpointDensity.current.microSpacing))
                        }
                    }
                }
            },
            content = content,
        )
    }
}

/**
 * Computes a WCAG 2.2 AA (>= 4.5:1) subtitle foreground color for the Orbital HUD canopy bar
 * against its `surfaceContainerHigh` backdrop (and against the plain + damped AGSL frosted
 * composite envelope over `#000000` and `#FFFFFF` scenes when [glassEnabled] is true) across
 * all canonical palettes.
 */
internal fun resolveOrbitalCanopySubtitleColor(
    colorScheme: ColorScheme,
    glassEnabled: Boolean = false,
    highlight: Color? = null,
    isLight: Boolean = ColorContrast.relativeLuminance(colorScheme.surfaceContainerHigh) >= 0.35,
    glassAlpha: Float = 0.82f,
    refractionStrength: Float = 0.95f,
): Color {
    if (!glassEnabled) {
        return ColorContrast.ensureMinContrast(
            fg = colorScheme.primary,
            bg = colorScheme.surfaceContainerHigh,
            minRatio = ColorContrast.WCAG_AA_TEXT,
        )
    }
    val resolvedHighlight = highlight ?: ColorContrast.defaultLiquidGlassHighlight(colorScheme.onSurface, isLight)
    val frostedTint = ColorContrast.resolveLiquidGlassTint(
        baseTint = colorScheme.surfaceContainerHigh,
        alpha = glassAlpha,
        highlight = resolvedHighlight,
        isLight = isLight,
        refractionStrength = refractionStrength,
    )
    val backgrounds = listOf(colorScheme.surfaceContainerHigh.copy(alpha = 1f)) +
        ColorContrast.liquidGlassCompositeEnvelope(
            tint = frostedTint,
            highlight = resolvedHighlight,
            isLight = isLight,
            refractionStrength = refractionStrength,
        )
    return ColorContrast.ensureMinContrastAgainstAll(
        fg = colorScheme.primary,
        backgrounds = backgrounds,
        minRatio = ColorContrast.WCAG_AA_TEXT,
    )
}

/**
 * Resolves the Orbital HUD canopy, dock capsule, and active nav pill accent border color so
 * [ColorScheme.primary] meets [ColorContrast.WCAG_AA_CHROME] (3.0:1) against opaque
 * [ColorScheme.surfaceContainerHigh] and [ColorScheme.background] as well as the frosted
 * composite envelopes over `#000000` and `#FFFFFF` scenes.
 */
internal fun resolveOrbitalCapsuleBorderColor(colorScheme: ColorScheme): Color {
    val isLight = ColorContrast.relativeLuminance(colorScheme.surfaceContainerHigh) >= 0.35
    val highlight = ColorContrast.defaultLiquidGlassHighlight(colorScheme.onSurface, isLight)
    val capsuleFrostedTint = ColorContrast.resolveLiquidGlassTint(
        baseTint = colorScheme.surfaceContainerHigh,
        alpha = 0.82f,
        highlight = highlight,
        isLight = isLight,
        refractionStrength = 0.95f,
    )
    val railFrostedTint = ColorContrast.resolveLiquidGlassTint(
        baseTint = colorScheme.surfaceContainer,
        alpha = 0.82f,
        highlight = highlight,
        isLight = isLight,
        refractionStrength = 0.95f,
    )
    val backgrounds = buildList {
        add(colorScheme.surfaceContainerHigh.copy(alpha = 1f))
        add(colorScheme.surfaceContainer.copy(alpha = 1f))
        add(colorScheme.background.copy(alpha = 1f))
        addAll(
            ColorContrast.liquidGlassCompositeEnvelope(
                tint = capsuleFrostedTint,
                highlight = highlight,
                isLight = isLight,
                refractionStrength = 0.95f,
            ),
        )
        addAll(
            ColorContrast.liquidGlassCompositeEnvelope(
                tint = railFrostedTint,
                highlight = highlight,
                isLight = isLight,
                refractionStrength = 0.95f,
            ),
        )
    }
    return ColorContrast.ensureMinContrastAgainstAll(
        fg = colorScheme.primary,
        backgrounds = backgrounds,
        minRatio = ColorContrast.WCAG_AA_CHROME,
    )
}

/**
 * Resolves a WCAG 2.2 AA non-text contrast (>= 3.0:1) divider color for [OrbitalHudShell]'s
 * wide start rail.
 *
 * Inside the rail (`onBackground = false`), returns [ResolvedLook.liquidGlassRimBorder] when
 * frosted glass is enabled and clamps [ColorScheme.outlineVariant] against opaque
 * [ColorScheme.surfaceContainerHigh] (and [ColorScheme.surfaceContainer]) when glass is disabled.
 * For dividers drawn over [ColorScheme.background] (`onBackground = true`), clamps the resolved
 * divider color against opaque [ColorScheme.background] so dividers pass 3.0:1 on all palettes.
 */
internal fun resolveOrbitalRailDividerColor(
    colorScheme: ColorScheme,
    look: ResolvedLook,
    glassEnabled: Boolean,
    onBackground: Boolean = false,
): Color {
    val railDivider = if (glassEnabled) {
        look.liquidGlassRimBorder
    } else {
        ColorContrast.ensureMinContrastAgainstAll(
            fg = colorScheme.outlineVariant,
            backgrounds = listOf(
                colorScheme.surfaceContainerHigh.copy(alpha = 1f),
                colorScheme.surfaceContainer.copy(alpha = 1f),
            ),
            minRatio = ColorContrast.WCAG_AA_CHROME,
        )
    }
    return if (onBackground) {
        ColorContrast.ensureMinContrast(
            fg = railDivider,
            bg = colorScheme.background.copy(alpha = 1f),
            minRatio = ColorContrast.WCAG_AA_CHROME,
        )
    } else {
        railDivider
    }
}

private val ORBITAL_RAIL_BEACON_HEIGHT = 10.dp

/**
 * Fixed vertical chrome budget passed from [OrbitalHudShell] to [DecoratedScrollableShellRail]
 * so [computeFitRailMetrics] accounts for the 10dp beacon dot and, when compact landscape mode
 * merges the top header into the rail, the 48dp [ShellCompactRailHeaderSection], horizontal
 * divider, and two extra `Column` gaps.
 */
@Immutable
internal data class OrbitalRailChromeBudget(
    val baseHeaderHeight: Dp,
    val minHeaderHeight: Dp,
    val extraFixedHeight: Dp,
)

internal fun resolveOrbitalRailChromeBudget(
    baseGap: Dp,
    mergeHeaderIntoRail: Boolean,
    dividerThickness: Dp,
): OrbitalRailChromeBudget {
    val safeGap = baseGap.coerceAtLeast(0.dp)
    val safeDivider = dividerThickness.coerceAtLeast(0.dp)
    return if (mergeHeaderIntoRail) {
        val mergedHeaderHeight = SHELL_FIT_RAIL_STANDARD_MIN_HEIGHT + ORBITAL_RAIL_BEACON_HEIGHT
        OrbitalRailChromeBudget(
            baseHeaderHeight = mergedHeaderHeight,
            minHeaderHeight = mergedHeaderHeight,
            extraFixedHeight = safeDivider + safeGap * 2,
        )
    } else {
        OrbitalRailChromeBudget(
            baseHeaderHeight = ORBITAL_RAIL_BEACON_HEIGHT,
            minHeaderHeight = ORBITAL_RAIL_BEACON_HEIGHT,
            extraFixedHeight = 0.dp,
        )
    }
}

private const val POST_RAIL_GEOMETRY_WIDTH_TOLERANCE_DP = 0.5f

/**
 * Single root-published split state derived from the active [LinkpointWindowClass] and measured
 * post-rail [containerWidthDp], feeding shell chrome, shortcuts, and mounted split hosts uniformly.
 */
internal data class RootPostRailSplitState(
    val windowClass: LinkpointWindowClass,
    val containerWidthDp: Float,
    val worldSplitMode: SplitCockpitMode,
    val nonWorldSplitMode: SplitCockpitMode,
)

/**
 * Returns whether [measured] and [current] share the same horizontal shell geometry (width,
 * orientation, and foldable posture) so a previously measured post-rail width remains valid
 * across font-scale, Large Type, Desktop Floaters, or vertical IME height changes.
 */
internal fun hasMatchingPostRailGeometry(
    measured: LinkpointWindowClass,
    current: LinkpointWindowClass,
): Boolean = abs(measured.widthDp - current.widthDp) <= POST_RAIL_GEOMETRY_WIDTH_TOLERANCE_DP &&
    measured.orientation == current.orientation &&
    measured.posture == current.posture

/**
 * Resolves the effective post-rail width for [windowClass], reusing
 * [activePostRailSplitState]'s measured width when its structural geometry matches and falling
 * back to [windowClass.widthDp] when width, orientation, or foldable posture has changed.
 */
internal fun resolveEffectiveShellPostRailWidthDp(
    windowClass: LinkpointWindowClass,
    activePostRailSplitState: RootPostRailSplitState,
): Float = if (hasMatchingPostRailGeometry(activePostRailSplitState.windowClass, windowClass)) {
    activePostRailSplitState.containerWidthDp
} else {
    windowClass.widthDp
}

/**
 * Resolves the outer shell's [RootPostRailSplitState] from the canonical [windowClass] and the
 * latest body-measured [activePostRailSplitState].
 */
internal fun resolveShellRootPostRailSplitState(
    windowClass: LinkpointWindowClass,
    activePostRailSplitState: RootPostRailSplitState,
    desktopFloatersEnabled: Boolean = false,
): RootPostRailSplitState = resolveRootPostRailSplitState(
    windowClass = windowClass,
    containerWidthDp = resolveEffectiveShellPostRailWidthDp(
        windowClass = windowClass,
        activePostRailSplitState = activePostRailSplitState,
    ),
    desktopFloatersEnabled = desktopFloatersEnabled,
)

internal fun resolveRootPostRailSplitState(
    windowClass: LinkpointWindowClass,
    containerWidthDp: Float,
    desktopFloatersEnabled: Boolean = false,
): RootPostRailSplitState {
    val safeContainerWidthDp = if (containerWidthDp.isFinite() && containerWidthDp > 0f) {
        containerWidthDp
    } else {
        windowClass.widthDp
    }
    return RootPostRailSplitState(
        windowClass = windowClass,
        containerWidthDp = safeContainerWidthDp,
        worldSplitMode = resolveSplitCockpitMode(
            windowClass = windowClass,
            desktopFloatersEnabled = desktopFloatersEnabled,
            containerWidthDp = safeContainerWidthDp,
        ),
        nonWorldSplitMode = resolveNonWorldSplitMode(
            windowClass = windowClass,
            containerWidthDp = safeContainerWidthDp,
        ),
    )
}

internal fun resolveOrbitalWideCanopyMaxWidth(
    splitMode: SplitCockpitMode,
    viewportWidthDp: Dp?,
    startInset: Dp,
    horizontalPadding: Dp,
    isSplitCockpitOpen: Boolean = true,
    bookLeadingPaneWidthDp: Dp? = null,
): Dp {
    if (!isSplitCockpitOpen || viewportWidthDp == null) {
        return ORBITAL_WIDE_CANOPY_MAX_WIDTH
    }
    val primaryPaneWidth = when (splitMode) {
        SplitCockpitMode.BOOK -> bookLeadingPaneWidthDp ?: (viewportWidthDp * 0.5f)

        SplitCockpitMode.WIDE_HORIZONTAL -> viewportWidthDp * SPLIT_COCKPIT_WORLD_WEIGHT

        SplitCockpitMode.NONE,
        SplitCockpitMode.TABLETOP,
        SplitCockpitMode.PORTRAIT_STACKED,
        SplitCockpitMode.DESKTOP_FLOATERS,
        -> return ORBITAL_WIDE_CANOPY_MAX_WIDTH
    }
    val availableWidth = (primaryPaneWidth - startInset - horizontalPadding).coerceAtLeast(0.dp)
    return minOf(ORBITAL_WIDE_CANOPY_MAX_WIDTH, availableWidth)
}

/** 7. Orbital HUD: floating translucent spatial canopy + glowing capsule pill dock. */
@Composable
private fun OrbitalHudShell(
    state: ShellChromeState,
    content: @Composable () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val look = state.look
    val lp = LocalLinkpoint.current
    val glassEnabled = LocalGlassEffectsEnabled.current
    val capsuleShape = look.navIndicatorShape
    val canopyShape = RoundedCornerShape(state.layout.cornerLarge)
    val tabShape = RoundedCornerShape(state.layout.cornerSmall)
    val railShape = RoundedCornerShape(state.layout.cornerLarge)
    val spacingUnit = state.layout.spacingUnit
    val listSpacing = look.listSpacing
    val packGeometry = state.packGeometry
    val panelGap = packGeometry.panelGapDp.dp
    val dockBarHeight = packGeometry.dockBarHeightDp.dp
    val chromeRuleWidth = resolveShellRuleWidth(state.layout.borderWidth)
    val accentBorderColor = resolveOrbitalCapsuleBorderColor(cs)
    val capsuleBorder = look.borderStroke(accentBorderColor, width = chromeRuleWidth)
    val canopyTitleColor = if (glassEnabled) look.liquidGlassForeground else cs.onSurface
    val inactiveTabColor = if (glassEnabled) look.liquidGlassSecondaryForeground else cs.onSurfaceVariant
    val inactivePillBorderColor = if (glassEnabled) look.liquidGlassRimBorder else cs.outlineVariant
    val chromeElevation = resolveShellChromeElevation(look.shadowPolicy, look.cardElevation)
    val compactPolicy = rememberShellCompactHeightPolicy(state)
    val floatOverWorld = state.selectedDestination == NavDestination.WORLD
    val imeVisible = rememberImeVisible()
    val density = LocalDensity.current
    val windowWidthDp = currentLinkpointWindowClass().widthDp.dp
    val bookLeadingPaneWidthDp = rememberBookLeadingPaneWidthDp(state.viewportWidthDp)
    val bookDockWidthDp = if (!compactPolicy.useStartRail) bookLeadingPaneWidthDp else null
    val forceScrollBookDock = bookDockWidthDp != null && shouldScrollCompactNavBar(
        windowWidthDp = bookDockWidthDp,
        fontScale = currentEffectiveFontScale(),
    )
    val adaptiveRailWidth = rememberAdaptiveRailWidth(resolvePackRailBaseWidth(packGeometry))
    val canopyVerticalMargin = if (compactPolicy.collapseHeaderToSingleLine) 0.dp else (panelGap * 0.6f).coerceAtLeast(4.dp)
    val mergedBannerActive = if (floatOverWorld && compactPolicy.mergeHeaderIntoRail) {
        rememberErrorRecoveryBannerActive(state.host)
    } else {
        false
    }
    var canopyHeightPx by remember { mutableIntStateOf(0) }
    var mergedBannerHeightPx by remember(mergedBannerActive) { mutableIntStateOf(0) }
    var dockHeightPx by remember { mutableIntStateOf(0) }
    var startRailWidthPx by remember { mutableIntStateOf(0) }

    val topOverlayInsetDp = when {
        !floatOverWorld -> 0.dp
        compactPolicy.mergeHeaderIntoRail -> if (mergedBannerActive) with(density) { mergedBannerHeightPx.toDp() } else 0.dp
        canopyHeightPx > 0 -> with(density) { canopyHeightPx.toDp() }
        else -> packGeometry.toolbarHeightDp.dp + canopyVerticalMargin * 2
    }
    val bottomInset = if (floatOverWorld && !compactPolicy.useStartRail && !imeVisible) {
        if (dockHeightPx > 0) {
            with(density) { dockHeightPx.toDp() }
        } else {
            dockBarHeight + canopyVerticalMargin * 2
        }
    } else {
        0.dp
    }
    val startInset = if (floatOverWorld && compactPolicy.useStartRail) {
        if (startRailWidthPx > 0) {
            with(density) { startRailWidthPx.toDp() }
        } else {
            adaptiveRailWidth + panelGap
        }
    } else {
        0.dp
    }

    val topInsetReporter = LocalShellTopOverlayInsetReporter.current
    DisposableEffect(topInsetReporter, topOverlayInsetDp) {
        topInsetReporter?.invoke(topOverlayInsetDp)
        onDispose {
            topInsetReporter?.invoke(0.dp)
        }
    }

    val railBaseGap = panelGap.coerceIn(4.dp, 10.dp)
    val railBudget = resolveOrbitalRailChromeBudget(
        baseGap = railBaseGap,
        mergeHeaderIntoRail = compactPolicy.mergeHeaderIntoRail,
        dividerThickness = chromeRuleWidth,
    )

    val orbitalRail: @Composable (Modifier) -> Unit = { railModifier ->
        Box(
            modifier = railModifier
                .safeStartRailPadding()
                .padding(start = panelGap, top = panelGap, bottom = panelGap),
        ) {
            DecoratedScrollableShellRail(
                color = cs.surfaceContainerHigh,
                baseWidth = resolvePackRailBaseWidth(packGeometry),
                shape = railShape,
                cornerRadius = state.layout.cornerLarge,
                border = capsuleBorder,
                tonalElevation = chromeElevation,
                shadowElevation = chromeElevation,
                applySystemBarPadding = false,
                applySurfaceTreatment = true,
                modifier = Modifier.testTag("shell_orbital_rail"),
                // guardrail-allow-literal-content-padding: layout pack density clamp bounds
                contentPadding = PaddingValues(
                    horizontal = (spacingUnit * 0.3f).coerceIn(2.dp, 4.dp),
                    vertical = (spacingUnit * 0.7f).coerceIn(6.dp, 10.dp),
                ),
                baseGap = railBaseGap,
                itemCount = state.navLayout.wideItems.size,
                baseItemHeight = 68.dp,
                baseHeaderHeight = railBudget.baseHeaderHeight,
                minHeaderHeight = railBudget.minHeaderHeight,
                extraFixedHeight = railBudget.extraFixedHeight,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                val isCompressed = fitMetrics.compressionPass > 0
                if (compactPolicy.mergeHeaderIntoRail) {
                    ShellCompactRailHeaderSection(state = state)
                    ThemedHorizontalDivider(
                        thickness = chromeRuleWidth,
                        color = resolveOrbitalRailDividerColor(
                            colorScheme = cs,
                            look = look,
                            glassEnabled = glassEnabled,
                        ),
                    )
                }
                Box(
                    Modifier
                        .size(10.dp)
                        .clip(look.badgeShape)
                        .background(accentBorderColor),
                )
                for (dest in state.navLayout.wideItems) {
                    val active = state.isDestinationActive(dest)
                    val badgeCount = state.badgeCount(dest)
                    val itemModifier = Modifier
                        .fillMaxWidth()
                        .minimumInteractiveComponentSize()
                        .defaultMinSize(minWidth = 48.dp)
                        .railItemModifier(selected = active, destination = dest)
                        .clip(tabShape)
                        .orbitalNavPillBorder(
                            active = active,
                            chromeRuleWidth = chromeRuleWidth,
                            activeColor = accentBorderColor,
                            inactiveColor = inactivePillBorderColor,
                            shape = tabShape,
                        ).background(
                            if (active) cs.opaqueContainerColors(ContainerTone.PRIMARY).container else Color.Transparent,
                        ).shellTabSelectable(
                            selected = active,
                            shape = tabShape,
                            onClick = { state.onSelectDestination(dest) },
                        ).shellChatDropTarget(state, dest, tabShape)
                        .padding(
                            vertical = if (isCompressed) 2.dp else LocalLinkpointDensity.current.compactSpacing,
                            horizontal = if (isCompressed) 1.dp else 2.dp,
                        )
                        .testTag("nav_tab_${dest.testTagKey}")
                    Column(
                        modifier = itemModifier,
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                    ) {
                        ShellBadgedTabIcon(
                            destination = dest,
                            badgeCount = badgeCount,
                            tint = if (active) cs.onPrimaryContainer else inactiveTabColor,
                            iconSize = 18.dp,
                            active = active,
                        )
                        if (!isCompressed) {
                            Spacer(Modifier.height(2.dp))
                        }
                        Text(
                            text = localizedTabLabel(
                                dest,
                                ShellTabLabelCasing.UPPERCASE,
                                useRailLabel = !isCompressed || hasAbbreviatedRailLabel(dest),
                            ),
                            style = MaterialTheme.typography.labelSmall,
                            color = if (active) cs.onPrimaryContainer else inactiveTabColor,
                            maxLines = if (isCompressed) 1 else 2,
                            softWrap = true,
                            textAlign = TextAlign.Center,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }

    val orbitalCanopy: @Composable (Modifier, Dp) -> Unit = { canopyModifier, reservedLeadingWidthDp ->
        ShellTopBarFrame(
            host = state.host,
            modifier = canopyModifier,
            applyStatusBarsPadding = false,
            applySurfaceTreatment = true,
            bannerOutsideSurface = true,
            containerColor = cs.surfaceContainerHigh,
            shape = canopyShape,
            cornerRadius = state.layout.cornerLarge,
            border = capsuleBorder,
            tonalElevation = chromeElevation,
            shadowElevation = chromeElevation,
            containerModifier = Modifier.testTag("shell_orbital_canopy"),
        ) {
            ShellHeaderRow(
                state = state,
                modifier = Modifier.padding(start = LocalLinkpointDensity.current.menuItemHorizontalPadding, end = LocalLinkpointDensity.current.compactSpacing),
                titleText = if (state.layout.uppercaseHeaders) state.title.uppercase() else state.title,
                subtitleText = if (floatOverWorld && compactPolicy.useStartRail) "" else state.subtitle.uppercase(),
                titleStyle = MaterialTheme.typography.titleSmall,
                titleColor = canopyTitleColor,
                titleLetterSpacing = state.layout.headerLetterSpacing.sp,
                subtitleColor = resolveOrbitalCanopySubtitleColor(
                    colorScheme = cs,
                    glassEnabled = glassEnabled,
                    highlight = lp.specularHighlight,
                    isLight = lp.isLight,
                ),
                leadingContent = {
                    Box(
                        Modifier
                            .size(8.dp)
                            .clip(look.badgeShape)
                            .background(accentBorderColor),
                    )
                    Spacer(Modifier.width(LocalLinkpointDensity.current.itemSpacing))
                },
                trailingActions = {
                    HeaderActionIcons(
                        state = state,
                        forceCollapseSecondary = floatOverWorld && compactPolicy.useStartRail,
                        reservedLeadingWidthDp = reservedLeadingWidthDp.coerceAtLeast(0.dp),
                    )
                },
                collapseToSingleLine = rememberShouldCollapseShellHeader(compactPolicy, state),
            )
        }
    }

    val orbitalDock: @Composable (Modifier) -> Unit = { dockWrapperModifier ->
        Box(
            modifier =
            dockWrapperModifier
                .then(
                    if (bookDockWidthDp != null) {
                        Modifier.widthIn(max = bookDockWidthDp)
                    } else {
                        Modifier
                    },
                )
                .fillMaxWidth()
                .onSizeChanged { dockHeightPx = it.height }
                .then(
                    if (bookDockWidthDp != null) {
                        Modifier.safeAreaChromePadding(WindowInsetsSides.Bottom + WindowInsetsSides.Start)
                    } else {
                        Modifier.safeBottomBarPadding()
                    },
                )
                .padding(horizontal = panelGap, vertical = canopyVerticalMargin),
        ) {
            ShellBottomBarContainer(
                minHeight = dockBarHeight,
                color = cs.surfaceContainerHigh,
                shape = capsuleShape,
                cornerRadius = state.layout.navIndicatorRadius.topStart,
                border = capsuleBorder,
                tonalElevation = chromeElevation,
                shadowElevation = chromeElevation,
                applySystemBarPadding = false,
                applySurfaceTreatment = true,
                verticalArrangement = Arrangement.Center,
                clampToBookLeadingPane = false,
                containerModifier = Modifier.testTag("shell_orbital_dock"),
            ) {
                AdaptiveCompactNavBar(
                    items = state.navLayout.compactItems,
                    selectedItem = state.navLayout.compactSelectionFor(state.selectedDestination),
                    // guardrail-allow-literal-content-padding: layout pack density clamp bounds
                    contentPadding = PaddingValues(
                        horizontal = (spacingUnit * 0.5f).coerceIn(4.dp, 8.dp),
                        vertical = (spacingUnit * 0.35f).coerceIn(2.dp, 6.dp),
                    ),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    scrollHorizontalArrangement = Arrangement.spacedBy((listSpacing * 0.5f).coerceIn(2.dp, 8.dp)),
                    verticalAlignment = Alignment.CenterVertically,
                    forceScroll = forceScrollBookDock,
                    overflowFadeColor = cs.surfaceContainerHigh,
                    overflowChevronInset = 8.dp,
                ) { dest, itemModifier, isScrollable ->
                    val active = state.navLayout.compactSelectionFor(state.selectedDestination) == dest
                    val badgeCount = state.badgeCount(dest)
                    Column(
                        modifier =
                        itemModifier
                            .minimumInteractiveComponentSize()
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .clip(tabShape)
                            .orbitalNavPillBorder(
                                active = active,
                                chromeRuleWidth = chromeRuleWidth,
                                activeColor = accentBorderColor,
                                inactiveColor = inactivePillBorderColor,
                                shape = tabShape,
                            ).background(if (active) cs.opaqueContainerColors(ContainerTone.PRIMARY).container else Color.Transparent)
                            .shellTabSelectable(
                                selected = active,
                                shape = tabShape,
                                onClick = { state.onSelectDestination(dest) },
                            ).shellChatDropTarget(state, dest, tabShape)
                            .padding(vertical = LocalLinkpointDensity.current.compactSpacing, horizontal = if (isScrollable) LocalLinkpointDensity.current.listSpacing else 2.dp)
                            .testTag("nav_tab_${dest.testTagKey}"),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                    ) {
                        ShellBadgedTabIcon(
                            destination = dest,
                            badgeCount = badgeCount,
                            tint = if (active) cs.onPrimaryContainer else inactiveTabColor,
                            iconSize = 18.dp,
                            active = active,
                        )
                        Text(
                            text = localizedTabLabel(dest, ShellTabLabelCasing.UPPERCASE),
                            style = MaterialTheme.typography.labelSmall,
                            color = if (active) cs.onPrimaryContainer else inactiveTabColor,
                            maxLines = 1,
                            softWrap = false,
                            overflow = if (isScrollable) TextOverflow.Clip else TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }

    if (floatOverWorld) {
        val floatingInsets = PaddingValues(
            start = startInset,
            top = topOverlayInsetDp,
            end = 0.dp,
            bottom = bottomInset,
        )
        val isHorizontalSplit = state.isSplitCockpitOpen &&
            (state.splitMode == SplitCockpitMode.BOOK || state.splitMode == SplitCockpitMode.WIDE_HORIZONTAL)
        val canopyCoversLeadingPaneOnly = isHorizontalSplit &&
            (compactPolicy.useStartRail || bookLeadingPaneWidthDp != null)
        val dockCoversLeadingPaneOnly = state.isSplitCockpitOpen &&
            state.splitMode == SplitCockpitMode.BOOK &&
            bookDockWidthDp != null
        val coveredSafeAreaSides = resolveFloatingChromeCoveredSafeAreaSides(
            hasTopOverlayInset = topOverlayInsetDp > 0.dp,
            hasBottomOverlayInset = bottomInset > 0.dp,
            hasStartOverlayInset = startInset > 0.dp,
            topCoversLeadingPaneOnly = canopyCoversLeadingPaneOnly,
            bottomCoversLeadingPaneOnly = dockCoversLeadingPaneOnly,
        )
        val coveredSafeAreaInsets = coveredSafeAreaSides?.let { safeAreaChromeInsets().only(it) }
        Box(Modifier.fillMaxSize()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .imePadding()
                    .then(
                        if (coveredSafeAreaInsets != null) {
                            Modifier.consumeWindowInsets(coveredSafeAreaInsets)
                        } else {
                            Modifier
                        },
                    ),
            ) {
                CompositionLocalProvider(
                    LocalShellOverlayInsets provides floatingInsets,
                    LocalShellLeadingPaneBottomDock provides (!imeVisible && bookDockWidthDp != null),
                ) {
                    content()
                }
            }
            if (compactPolicy.useStartRail) {
                orbitalRail(
                    Modifier
                        .align(Alignment.CenterStart)
                        .onSizeChanged { startRailWidthPx = it.width },
                )
                if (compactPolicy.mergeHeaderIntoRail) {
                    if (mergedBannerActive) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.TopStart)
                                .padding(start = startInset)
                                .onSizeChanged { mergedBannerHeightPx = it.height }
                                .safeAreaChromePadding(WindowInsetsSides.Top + WindowInsetsSides.End),
                        ) {
                            // Banner stays owned by ShellTopBarFrame even when the
                            // header merges into the rail and no canopy renders;
                            // empty content keeps this banner-only.
                            ShellTopBarFrame(
                                host = state.host,
                                applyStatusBarsPadding = false,
                            ) {}
                        }
                    }
                } else {
                    val wideCanopyMaxWidth = resolveOrbitalWideCanopyMaxWidth(
                        splitMode = state.splitMode,
                        viewportWidthDp = state.viewportWidthDp,
                        startInset = startInset,
                        horizontalPadding = panelGap * 2,
                        isSplitCockpitOpen = state.isSplitCockpitOpen,
                        bookLeadingPaneWidthDp = if (state.splitMode == SplitCockpitMode.BOOK) {
                            bookLeadingPaneWidthDp
                        } else {
                            null
                        },
                    )
                    val wideCanopyReservedLeadingWidthDp = (windowWidthDp - wideCanopyMaxWidth).coerceAtLeast(0.dp)
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .padding(start = startInset)
                            .onSizeChanged { canopyHeightPx = it.height }
                            .safeAreaChromePadding(WindowInsetsSides.Top + WindowInsetsSides.End)
                            .padding(horizontal = panelGap, vertical = canopyVerticalMargin)
                            .widthIn(max = wideCanopyMaxWidth),
                    ) {
                        orbitalCanopy(Modifier, wideCanopyReservedLeadingWidthDp)
                    }
                }
            } else {
                val compactCanopyReservedLeadingWidthDp = if (bookLeadingPaneWidthDp != null) {
                    val usableCanopyWidthDp = (bookLeadingPaneWidthDp - panelGap * 2).coerceAtLeast(0.dp)
                    (windowWidthDp - usableCanopyWidthDp).coerceAtLeast(0.dp)
                } else {
                    0.dp
                }
                Box(
                    modifier = Modifier
                        .align(if (bookLeadingPaneWidthDp != null) Alignment.TopStart else Alignment.TopCenter)
                        .then(
                            if (bookLeadingPaneWidthDp != null) {
                                Modifier.widthIn(max = bookLeadingPaneWidthDp)
                            } else {
                                Modifier
                            },
                        )
                        .fillMaxWidth()
                        .onSizeChanged { canopyHeightPx = it.height }
                        .then(
                            if (bookLeadingPaneWidthDp != null) {
                                Modifier.safeAreaChromePadding(WindowInsetsSides.Top + WindowInsetsSides.Start)
                            } else {
                                Modifier.safeTopBarPadding()
                            },
                        )
                        .padding(horizontal = panelGap, vertical = canopyVerticalMargin),
                ) {
                    orbitalCanopy(Modifier, compactCanopyReservedLeadingWidthDp)
                }
                if (!imeVisible) {
                    orbitalDock(
                        Modifier.align(
                            if (bookDockWidthDp != null) Alignment.BottomStart else Alignment.BottomCenter,
                        ),
                    )
                }
            }
            val snackbarWindowInsets = when {
                bottomInset > 0.dp -> safeSnackbarInsets().only(WindowInsetsSides.Horizontal)
                compactPolicy.useStartRail -> safeSnackbarInsets().only(WindowInsetsSides.Bottom + WindowInsetsSides.End)
                else -> safeSnackbarInsets()
            }
            LinkpointSnackbarHost(
                hostState = state.snack,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(start = startInset, bottom = bottomInset),
                windowInsets = snackbarWindowInsets,
            )
        }
    } else {
        Row(Modifier.fillMaxSize().background(cs.background)) {
            if (compactPolicy.useStartRail) {
                orbitalRail(Modifier.onSizeChanged { startRailWidthPx = it.width })
            }

            ShellScaffoldFrame(
                state = state,
                modifier = Modifier.weight(1f),
                containerColor = cs.background,
                topBar = {
                    val nonWorldStartRailWidthDp = if (compactPolicy.useStartRail) {
                        if (startRailWidthPx > 0) {
                            with(density) { startRailWidthPx.toDp() }
                        } else {
                            adaptiveRailWidth + panelGap
                        }
                    } else {
                        0.dp
                    }
                    val canopyBookMaxWidthDp = resolveBookLeadingPaneCanopyMaxWidth(
                        bookLeadingPaneWidthDp = bookLeadingPaneWidthDp,
                        useStartRail = compactPolicy.useStartRail,
                        startRailWidthDp = nonWorldStartRailWidthDp,
                    )
                    val canopyBookModifier = if (canopyBookMaxWidthDp != null) {
                        Modifier.widthIn(max = canopyBookMaxWidthDp)
                    } else {
                        Modifier
                    }
                    val nonWorldReservedLeadingWidthDp = when {
                        canopyBookMaxWidthDp != null -> {
                            val usableCanopyWidthDp = (canopyBookMaxWidthDp - panelGap * 2).coerceAtLeast(0.dp)
                            (windowWidthDp - usableCanopyWidthDp).coerceAtLeast(0.dp)
                        }

                        compactPolicy.useStartRail -> (adaptiveRailWidth + chromeRuleWidth).coerceAtLeast(0.dp)

                        else -> 0.dp
                    }
                    Box(modifier = Modifier.fillMaxWidth()) {
                        Box(modifier = canopyBookModifier) {
                            orbitalCanopy(
                                Modifier
                                    .then(
                                        when {
                                            compactPolicy.useStartRail && canopyBookMaxWidthDp != null ->
                                                Modifier.safeAreaChromePadding(WindowInsetsSides.Top)

                                            compactPolicy.useStartRail ->
                                                Modifier.safeAreaChromePadding(WindowInsetsSides.Top + WindowInsetsSides.End)

                                            canopyBookMaxWidthDp != null ->
                                                Modifier.safeAreaChromePadding(WindowInsetsSides.Top + WindowInsetsSides.Start)

                                            else -> Modifier.safeTopBarPadding()
                                        },
                                    )
                                    .padding(horizontal = panelGap, vertical = canopyVerticalMargin),
                                nonWorldReservedLeadingWidthDp,
                            )
                        }
                    }
                },
                bottomBar = {
                    val dockBookModifier = if (bookLeadingPaneWidthDp != null && !compactPolicy.useStartRail) {
                        Modifier.widthIn(max = bookLeadingPaneWidthDp)
                    } else {
                        Modifier
                    }
                    Box(modifier = Modifier.fillMaxWidth()) {
                        orbitalDock(dockBookModifier)
                    }
                },
                content = content,
            )
        }
    }
}

@Composable
private fun Modifier.orbitalNavPillBorder(
    active: Boolean,
    chromeRuleWidth: Dp,
    activeColor: Color,
    inactiveColor: Color,
    shape: Shape,
): Modifier = this.themedBorder(color = if (active) activeColor else inactiveColor, width = if (active) (chromeRuleWidth * 1.5f).coerceAtLeast(1.5.dp) else chromeRuleWidth, shape = shape)

/**
 * Fixed vertical chrome budget passed from [CompactDockShell] and [PolishedGlassShell] to
 * [ScrollableShellRail] so [computeFitRailMetrics] accounts for the conditional 48dp
 * [ShellCompactRailHeaderSection], divider thickness, and extra `Column` gap when the top header
 * is merged into the rail.
 */
@Immutable
internal data class CompactDockRailChromeBudget(
    val baseHeaderHeight: Dp,
    val minHeaderHeight: Dp,
    val extraFixedHeight: Dp,
)

internal fun resolveCompactDockRailChromeBudget(
    baseGap: Dp,
    mergeHeaderIntoRail: Boolean,
    dividerThickness: Dp,
): CompactDockRailChromeBudget {
    val safeGap = baseGap.coerceAtLeast(0.dp)
    val safeDivider = dividerThickness.coerceAtLeast(0.dp)
    return if (mergeHeaderIntoRail) {
        // baseHeaderHeight accounts for the 48dp ShellCompactRailHeaderSection trigger and 1 Column gap;
        // extraFixedHeight adds the divider thickness and its 1 remaining uncounted Column gap.
        CompactDockRailChromeBudget(
            baseHeaderHeight = SHELL_FIT_RAIL_STANDARD_MIN_HEIGHT,
            minHeaderHeight = SHELL_FIT_RAIL_STANDARD_MIN_HEIGHT,
            extraFixedHeight = safeDivider + safeGap,
        )
    } else {
        CompactDockRailChromeBudget(
            baseHeaderHeight = 0.dp,
            minHeaderHeight = SHELL_FIT_RAIL_MIN_HEADER_HEIGHT,
            extraFixedHeight = 0.dp,
        )
    }
}

/** 8. Compact Dock: ultra-slim spatial rail & micro top header for maximum 3D viewport area. */
@Composable
private fun CompactDockShell(
    state: ShellChromeState,
    content: @Composable () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val navShape = state.look.navIndicatorShape
    val spacingUnit = state.layout.spacingUnit
    val listSpacing = state.look.listSpacing
    val packGeometry = state.packGeometry
    val panelGap = packGeometry.panelGapDp.dp
    val dockBarHeight = packGeometry.dockBarHeightDp.dp
    val chromeRuleWidth = resolveShellRuleWidth(state.layout.borderWidth, fallback = 0.75.dp)
    val chromeElevation = resolveShellChromeElevation(state.look.shadowPolicy, state.look.cardElevation)
    val compactPolicy = rememberShellCompactHeightPolicy(state)
    val railBaseGap = (panelGap * 0.5f).coerceIn(2.dp, 6.dp)
    val railBudget = resolveCompactDockRailChromeBudget(
        baseGap = railBaseGap,
        mergeHeaderIntoRail = compactPolicy.mergeHeaderIntoRail,
        dividerThickness = chromeRuleWidth,
    )
    Row(Modifier.fillMaxSize().background(cs.background)) {
        if (compactPolicy.useStartRail) {
            DecoratedScrollableShellRail(
                color = cs.surfaceContainerLow,
                shadowElevation = chromeElevation,
                applySurfaceTreatment = false,
                baseWidth = resolvePackRailBaseWidth(packGeometry),
                modifier = Modifier.testTag("shell_compact_rail"),
                // guardrail-allow-literal-content-padding: layout pack density clamp bounds
                contentPadding = PaddingValues(
                    vertical = (spacingUnit * 0.6f).coerceIn(4.dp, 8.dp),
                    horizontal = (spacingUnit * 0.4f).coerceIn(2.dp, 6.dp),
                ),
                baseGap = railBaseGap,
                itemCount = state.navLayout.wideItems.size,
                baseItemHeight = 66.dp,
                baseHeaderHeight = railBudget.baseHeaderHeight,
                minHeaderHeight = railBudget.minHeaderHeight,
                extraFixedHeight = railBudget.extraFixedHeight,
                horizontalAlignment = Alignment.CenterHorizontally,
                overflowFadeColor = cs.surfaceContainerLow,
            ) {
                val isCompressed = fitMetrics.compressionPass > 0
                if (compactPolicy.mergeHeaderIntoRail) {
                    ShellCompactRailHeaderSection(state = state)
                    ThemedHorizontalDivider(thickness = chromeRuleWidth)
                }
                for (dest in state.navLayout.wideItems) {
                    val active = state.isDestinationActive(dest)
                    val badgeCount = state.badgeCount(dest)
                    val itemModifier = Modifier
                        .fillMaxWidth()
                        .minimumInteractiveComponentSize()
                        .defaultMinSize(minWidth = 48.dp)
                        .railItemModifier(selected = active, destination = dest)
                        .clip(navShape)
                        .background(if (active) cs.primaryContainer else Color.Transparent)
                        .shellTabSelectable(
                            selected = active,
                            shape = navShape,
                            onClick = { state.onSelectDestination(dest) },
                        )
                        .shellChatDropTarget(state, dest, navShape)
                        .padding(vertical = if (isCompressed) 2.dp else LocalLinkpointDensity.current.compactSpacing, horizontal = 2.dp)
                        .testTag("nav_tab_${dest.testTagKey}")
                    Column(
                        modifier = itemModifier,
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                    ) {
                        ShellBadgedTabIcon(
                            destination = dest,
                            badgeCount = badgeCount,
                            tint = if (active) cs.onPrimaryContainer else cs.onSurfaceVariant,
                            modifier = Modifier.testTag("nav_tab_icon_${dest.testTagKey}"),
                            iconSize = 18.dp,
                            active = active,
                        )
                        val labelText = localizedTabLabel(dest, useRailLabel = true)
                        val labelColor = if (active) cs.onPrimaryContainer else cs.onSurfaceVariant
                        val labelModifier = Modifier.testTag("nav_tab_label_${dest.testTagKey}")
                        if (isCompressed) {
                            Text(
                                text = labelText,
                                style = MaterialTheme.typography.labelSmall,
                                color = labelColor,
                                maxLines = 1,
                                softWrap = true,
                                textAlign = TextAlign.Center,
                                overflow = TextOverflow.Ellipsis,
                                modifier = labelModifier,
                            )
                        } else {
                            Text(
                                text = labelText,
                                style = MaterialTheme.typography.labelSmall,
                                color = labelColor,
                                maxLines = 2,
                                softWrap = true,
                                textAlign = TextAlign.Center,
                                overflow = TextOverflow.Ellipsis,
                                modifier = labelModifier,
                            )
                        }
                    }
                }
            }
            ThemedVerticalDivider(thickness = chromeRuleWidth)
        }

        ShellScaffoldFrame(
            state = state,
            modifier = Modifier.weight(1f),
            containerColor = cs.background,
            topBar = {
                ShellTopBarFrame(
                    host = state.host,
                    modifier = Modifier
                        .background(cs.surfaceContainerLow)
                        .testTag("shell_compact_topbar"),
                ) {
                    ShellHeaderWithBottomRule(
                        overlayRule = compactPolicy.collapseHeaderToSingleLine,
                        rule = { ThemedHorizontalDivider(thickness = chromeRuleWidth) },
                    ) {
                        ShellHeaderRow(
                            state = state,
                            modifier = Modifier.padding(
                                start = LocalLinkpointDensity.current.screenPadding,
                                end = LocalLinkpointDensity.current.microSpacing,
                                top = if (compactPolicy.collapseHeaderToSingleLine) 0.dp else 2.dp,
                                bottom = if (compactPolicy.collapseHeaderToSingleLine) 0.dp else 2.dp,
                            ),
                            titleStyle = MaterialTheme.typography.titleSmall,
                        )
                    }
                }
            },
            bottomBar = {
                val keypadActive = LocalKeypadMode.current.isKeypadActive
                ShellBottomBarContainer(
                    minHeight = dockBarHeight,
                    color = cs.surfaceContainerLow,
                    border = null,
                    shadowElevation = chromeElevation,
                    applySystemBarPadding = !keypadActive,
                    modifier = Modifier.testTag("shell_compact_bar"),
                ) {
                    ThemedHorizontalDivider(thickness = chromeRuleWidth)
                    AdaptiveCompactNavBar(
                        items = state.navLayout.compactItems,
                        selectedItem = state.navLayout.compactSelectionFor(state.selectedDestination),
                        overflowFadeColor = cs.surfaceContainerLow,
                        surfaceTreatment = SurfaceTreatment.STANDARD,
                        contentPadding = PaddingValues(
                            horizontal = (spacingUnit * 0.4f).coerceIn(2.dp, LocalLinkpointDensity.current.compactSpacing),
                            vertical = (spacingUnit * 0.25f).coerceIn(2.dp, LocalLinkpointDensity.current.microSpacing),
                        ),
                        horizontalArrangement = Arrangement.SpaceEvenly,
                        scrollHorizontalArrangement = Arrangement.spacedBy((listSpacing * 0.5f).coerceIn(2.dp, 6.dp)),
                    ) { dest, itemModifier, isScrollable ->
                        val active = state.navLayout.compactSelectionFor(state.selectedDestination) == dest
                        val badgeCount = state.badgeCount(dest)
                        Column(
                            modifier =
                            itemModifier
                                .minimumInteractiveComponentSize()
                                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                .clip(navShape)
                                .background(if (active) cs.primaryContainer else Color.Transparent)
                                .shellTabSelectable(
                                    selected = active,
                                    shape = navShape,
                                    onClick = { state.onSelectDestination(dest) },
                                ).padding(vertical = LocalLinkpointDensity.current.microSpacing, horizontal = if (isScrollable) LocalLinkpointDensity.current.listSpacing else 2.dp)
                                .testTag("nav_tab_${dest.testTagKey}"),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center,
                        ) {
                            ShellBadgedTabIcon(
                                destination = dest,
                                badgeCount = badgeCount,
                                tint = if (active) cs.onPrimaryContainer else cs.onSurfaceVariant,
                                iconSize = 18.dp,
                                active = active,
                            )
                            Text(
                                text = localizedTabLabel(dest),
                                style = MaterialTheme.typography.labelSmall,
                                color = if (active) cs.onPrimaryContainer else cs.onSurfaceVariant,
                                maxLines = 1,
                                softWrap = false,
                                overflow = if (isScrollable) TextOverflow.Clip else TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            },
            content = content,
        )
    }
}

/**
 * Returns true when the shell should suppress the top [SubViewBarHost] because the active screen
 * or compact Pip-Boy shell docks sub-view tabs in the bottom thumb zone (for example, Pip-Boy
 * Inventory owns [PipBoyInventoryThumbTabs] across compact and wide layouts, and Pip-Boy live
 * shell screens dock [SubViewBarHost] above `shell_pipboy_bottom_dock` only when neither a left
 * start rail nor a split-cockpit pane is active).
 */
internal fun shouldSuppressTopSubViewBar(
    navChrome: NavChrome,
    screenKey: String?,
    useStartRail: Boolean = false,
    inSplitPane: Boolean = false,
): Boolean {
    if (navChrome != NavChrome.PIP_BOY || screenKey == null) return false
    if (screenKey == ScreenSubViewRegistry.SCREEN_INVENTORY) return true
    return !useStartRail && !inSplitPane && ScreenSubViewRegistry.hasLiveShellConsumer(screenKey)
}

/**
 * Returns true when the shell should dock a shared bottom [SubViewBarHost] directly above
 * `shell_pipboy_bottom_dock` in compact Pip-Boy mode (when neither a start rail nor a split pane
 * is active). Excludes [ScreenSubViewRegistry.SCREEN_INVENTORY] because Pip-Boy Inventory renders
 * its own [PipBoyInventoryThumbTabs] bar.
 */
internal fun shouldDockBottomSubViewBar(
    navChrome: NavChrome,
    screenKey: String?,
    useStartRail: Boolean,
    inSplitPane: Boolean = false,
): Boolean = navChrome == NavChrome.PIP_BOY &&
    !useStartRail &&
    !inSplitPane &&
    screenKey != null &&
    screenKey != ScreenSubViewRegistry.SCREEN_INVENTORY &&
    ScreenSubViewRegistry.hasLiveShellConsumer(screenKey)

/**
 * Resolved sub-view state shared by [LcarsSplitFrameShell] and [SubViewBarHost] so Marketplace
 * grid gating, unread chat/inbox badges, and local-chat read synchronization stay in parity.
 */
@Immutable
internal data class ResolvedSubViewState(
    val screenKey: String,
    val entries: List<SubViewEntry>,
    val selectedId: String,
    val badgeCounts: Map<String, Int>,
    val onSelect: (String) -> Unit,
) {
    fun badgeCount(entry: SubViewEntry): Int = badgeCounts[entry.id] ?: 0
}

@Composable
internal fun rememberResolvedSubViewState(
    host: ViewerHost,
    screenKey: String?,
): ResolvedSubViewState? {
    if (screenKey == null || !ScreenSubViewRegistry.hasLiveShellConsumer(screenKey)) return null
    val subEntries = remember(screenKey) { host.subViews.entriesFor(screenKey) }
    if (subEntries.isEmpty()) return null

    val subViewSelections by host.subViews.activeSubViews.collectAsStateWithLifecycle()
    val activeSubId = subViewSelections[screenKey] ?: subEntries.first().id
    val isChat = screenKey == ScreenSubViewRegistry.SCREEN_CHAT
    val isInventory = screenKey == ScreenSubViewRegistry.SCREEN_INVENTORY
    val gridProfile = if (isInventory) {
        host.session.gridCapabilityProfile.collectAsStateWithLifecycle().value
    } else {
        null
    }
    val hideMarketplaceTab = isInventory &&
        (
            gridProfile?.platform == app.linkpoint.core.net.GridPlatform.LOCAL ||
                gridProfile?.platform == app.linkpoint.core.net.GridPlatform.OPENSIM
            )
    val visibleSubEntries = remember(subEntries, hideMarketplaceTab) {
        if (hideMarketplaceTab) subEntries.filterNot { it.id == "marketplace" } else subEntries
    }
    if (visibleSubEntries.isEmpty()) return null
    LaunchedEffect(screenKey, hideMarketplaceTab, activeSubId) {
        if (hideMarketplaceTab && activeSubId == "marketplace") {
            host.inventoryNavigation.selectTab("all", recordHistory = false)
        }
    }
    val effectiveActiveSubId = if (hideMarketplaceTab && activeSubId == "marketplace") {
        visibleSubEntries.first().id
    } else {
        activeSubId
    }
    val unreadLocal: Int
    val unreadImTotal: Int
    val unreadGroupTotal: Int
    if (isChat) {
        val chatUnread by host.session.chatUnreadState.collectAsStateWithLifecycle()
        val unreadNotices by host.session.unreadNoticeCount.collectAsStateWithLifecycle()
        unreadLocal = chatUnread.localCount
        unreadImTotal = chatUnread.messagesTotal
        unreadGroupTotal = chatUnread.groupTotal + unreadNotices
    } else {
        unreadLocal = 0
        unreadImTotal = 0
        unreadGroupTotal = 0
    }
    val inventoryInboxCount = if (isInventory) {
        val inv by host.session.inventory.collectAsStateWithLifecycle()
        inv.receivedItemsFolderId()?.let { inv.items[it]?.size ?: 0 } ?: 0
    } else {
        0
    }
    val badgeCounts = remember(
        screenKey,
        visibleSubEntries,
        unreadLocal,
        unreadImTotal,
        unreadGroupTotal,
        inventoryInboxCount,
    ) {
        when (screenKey) {
            ScreenSubViewRegistry.SCREEN_CHAT -> visibleSubEntries.associate { entry ->
                entry.id to when (entry.id) {
                    "local" -> unreadLocal
                    "im" -> unreadImTotal
                    else -> unreadGroupTotal
                }
            }

            ScreenSubViewRegistry.SCREEN_INVENTORY -> mapOf("inbox" to inventoryInboxCount)

            else -> emptyMap()
        }
    }
    val onSelect: (String) -> Unit = remember(host, screenKey, isChat, isInventory) {
        { selected ->
            if (isInventory) {
                host.inventoryNavigation.selectTab(selected)
            } else {
                host.subViews.select(screenKey, selected)
            }
            if (isChat && selected == "local") {
                host.session.markLocalChatRead()
            }
        }
    }
    return ResolvedSubViewState(
        screenKey = screenKey,
        entries = visibleSubEntries,
        selectedId = effectiveActiveSubId,
        badgeCounts = badgeCounts,
        onSelect = onSelect,
    )
}

/**
 * Shared segmented sub-view bar host used by both the main shell and [AdaptiveSplitCockpitPane].
 * Only renders when [screenKey] is in [ScreenSubViewRegistry.LIVE_SHELL_SCREENS] so screens with
 * local tabs or single-list layouts never display inert or duplicate bars.
 */
@Composable
internal fun SubViewBarHost(
    host: ViewerHost,
    screenKey: String?,
    modifier: Modifier = Modifier,
    hideOnLcars: Boolean = true,
) {
    if (screenKey == null || !ScreenSubViewRegistry.hasLiveShellConsumer(screenKey)) return
    val isHostedByLcarsRail = LocalLcarsRailHostedSubViewKey.current == screenKey
    if (hideOnLcars && isHostedByLcarsRail) return
    val resolved = rememberResolvedSubViewState(host = host, screenKey = screenKey) ?: return

    ThemedSegmentedSubViewBar(
        entries = resolved.entries,
        selectedId = resolved.selectedId,
        onSelect = resolved.onSelect,
        modifier = modifier,
        hideOnLcars = hideOnLcars && isHostedByLcarsRail,
        labelProvider = { entry ->
            entry.labelRes?.let { stringResource(it) } ?: entry.label
        },
        badgeCountProvider = resolved::badgeCount,
        badgeTagProvider = { entry ->
            when (screenKey) {
                ScreenSubViewRegistry.SCREEN_CHAT -> when (entry.id) {
                    "local" -> "chat_tab_local_badge"
                    "im" -> "chat_tab_messages_badge"
                    else -> "chat_tab_groups_badge"
                }

                ScreenSubViewRegistry.SCREEN_INVENTORY -> if (entry.id == "inbox") {
                    "inventory_tab_inbox_badge"
                } else {
                    null
                }

                else -> null
            }
        },
        testTagProvider = { entry ->
            when (screenKey) {
                ScreenSubViewRegistry.SCREEN_CHAT -> when (entry.id) {
                    "local" -> "chat_tab_local"
                    "im" -> "chat_tab_messages"
                    else -> "chat_tab_groups"
                }

                ScreenSubViewRegistry.SCREEN_PEOPLE -> "people_tab_${entry.id}"

                ScreenSubViewRegistry.SCREEN_CONTACTS -> "contacts_tab_${entry.id}"

                ScreenSubViewRegistry.SCREEN_RADAR -> "radar_tab_${entry.id}"

                ScreenSubViewRegistry.SCREEN_MAP -> "map_tab_${entry.id}"

                ScreenSubViewRegistry.SCREEN_INVENTORY -> "inventory_tab_${entry.id}"

                ScreenSubViewRegistry.SCREEN_MUTE_LIST -> "blocked_filter_${entry.id}"

                ScreenSubViewRegistry.SCREEN_PARCEL -> "parcel_tab_${entry.id}"

                ScreenSubViewRegistry.SCREEN_SEARCH -> "grid_search_tab_${entry.id}"

                ScreenSubViewRegistry.SCREEN_PROFILE -> "profile_tab_${entry.id}"

                ScreenSubViewRegistry.SCREEN_OUTFITS -> when (entry.id) {
                    "outfits" -> "outfits_tab_outfits"
                    "saved" -> "outfits_tab_saved"
                    "starters" -> "outfits_tab_starters"
                    else -> "outfits_tab_appearance"
                }

                else -> "subview_tab_${screenKey.lowercase()}_${entry.id}"
            }
        },
    )
}

/**
 * Resolves the canonical [ScreenSubViewRegistry] key for the active navigation destination,
 * shared between the LCARS spine rail and the unified shell-hosted [ThemedSegmentedSubViewBar].
 */
internal fun resolveSubViewKey(
    destination: NavDestination,
    activeMoreSubscreen: String?,
    activeWorldToolName: String?,
    activePeopleHubTab: String? = null,
): String? = when (destination) {
    NavDestination.CHAT -> ScreenSubViewRegistry.SCREEN_CHAT

    // PeopleHubScreen anchors its parent section tabs at the top and each child sub-screen
    // (Friends, Nearby, Groups, Contacts) hosts its own secondary filter strip directly beneath them.
    NavDestination.FRIENDS -> null

    NavDestination.RADAR -> ScreenSubViewRegistry.SCREEN_RADAR

    NavDestination.GROUPS -> ScreenSubViewRegistry.SCREEN_GROUPS

    NavDestination.MAP -> ScreenSubViewRegistry.SCREEN_MAP

    // Self-managed 3D overlays (SCREEN_WORLD, SCREEN_BUILD) own their in-viewport chrome
    // and are explicitly excluded from persistent shell and spine sub-view bars.
    NavDestination.WORLD -> null

    NavDestination.INVENTORY -> ScreenSubViewRegistry.SCREEN_INVENTORY

    NavDestination.OUTFITS -> ScreenSubViewRegistry.SCREEN_OUTFITS

    NavDestination.OBJECTS -> ScreenSubViewRegistry.SCREEN_OBJECTS

    NavDestination.PARCEL -> ScreenSubViewRegistry.SCREEN_PARCEL

    NavDestination.TRANSACTIONS -> ScreenSubViewRegistry.SCREEN_TRANSACTIONS

    NavDestination.MUTE_LIST -> ScreenSubViewRegistry.SCREEN_MUTE_LIST

    NavDestination.MORE -> when (activeMoreSubscreen) {
        "INVENTORY" -> ScreenSubViewRegistry.SCREEN_INVENTORY
        "OUTFITS" -> ScreenSubViewRegistry.SCREEN_OUTFITS
        "GRID_SEARCH" -> ScreenSubViewRegistry.SCREEN_SEARCH
        "AREA_SEARCH" -> ScreenSubViewRegistry.SCREEN_OBJECTS
        "GROUPS" -> ScreenSubViewRegistry.SCREEN_GROUPS
        "PARCEL" -> ScreenSubViewRegistry.SCREEN_PARCEL
        "TRANSACTIONS" -> ScreenSubViewRegistry.SCREEN_TRANSACTIONS
        "BLOCKED" -> ScreenSubViewRegistry.SCREEN_MUTE_LIST
        "SETTINGS" -> ScreenSubViewRegistry.SCREEN_SETTINGS
        "CACHE" -> ScreenSubViewRegistry.SCREEN_CACHE
        "NOTICES" -> ScreenSubViewRegistry.SCREEN_NOTICES
        "TELEPORT" -> ScreenSubViewRegistry.SCREEN_TELEPORT
        "PROFILE" -> ScreenSubViewRegistry.SCREEN_PROFILE
        "DIAGNOSTICS" -> ScreenSubViewRegistry.SCREEN_DIAGNOSTICS
        "OFFLINE_GRID" -> ScreenSubViewRegistry.SCREEN_OFFLINE_GRID
        "GRID_CONSOLE" -> ScreenSubViewRegistry.SCREEN_GRID_CONSOLE
        else -> null
    }
}
