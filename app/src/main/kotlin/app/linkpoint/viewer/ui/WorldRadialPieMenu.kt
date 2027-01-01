package app.linkpoint.viewer.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.scene.AttachmentPickResolver
import app.linkpoint.core.scene.PickHit
import app.linkpoint.core.scene.WorldBeacon
import app.linkpoint.core.scene.WorldPicker
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.rlvaEnabled
import app.linkpoint.viewer.theme.CardStyle
import app.linkpoint.viewer.theme.ChromeProfile
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalFocusRingShape
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import app.linkpoint.viewer.theme.LocalHighContrastEnabled
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.RadialHudStyle
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.SurfaceTreatment
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.theme.hudOverlayBorderColor
import app.linkpoint.viewer.theme.hudOverlaySurface
import app.linkpoint.viewer.ui.components.HapticEffect
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.ThemedClickableSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.UiInteractionSound
import app.linkpoint.viewer.ui.components.accessibleOverlayPane
import app.linkpoint.viewer.ui.components.drawFrutigerAeroOrbGloss
import app.linkpoint.viewer.ui.components.drawPipBoyPeripheralCompassReticle
import app.linkpoint.viewer.ui.components.drawStargateRadialPieChrome
import app.linkpoint.viewer.ui.components.linkpointFocusable
import app.linkpoint.viewer.ui.components.macAquaGelColorStops
import app.linkpoint.viewer.ui.components.rememberEffectiveLinkpointMotion
import app.linkpoint.viewer.ui.components.rememberHapticPerformer
import app.linkpoint.viewer.ui.components.rememberModalTransitionAudioController
import app.linkpoint.viewer.ui.components.rememberThemedControlStateTokens
import app.linkpoint.viewer.ui.components.rememberUiAudioPerformer
import app.linkpoint.viewer.ui.components.resolveFrutigerAeroGlossColors
import app.linkpoint.viewer.ui.components.resolvePipBoyRuntimeContrastTokens
import app.linkpoint.viewer.ui.components.resolveStargateRadialChevronColors
import app.linkpoint.viewer.ui.components.shouldDismissOverlayOnKeyEvent
import app.linkpoint.viewer.ui.components.themedAudioClickable
import app.linkpoint.viewer.ui.components.themedLiquidGlass
import java.util.UUID
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Anchored 8-slice radial pie menu overlay shown on in-world object/avatar picks when
 * `Prefs.radialPieMenuEnabled` is true. Dispatches the 8 canonical actions through existing
 * [ViewerHost] and session handlers with RLVa guards intact, and escalates to [WorldActionSheet]
 * via `More Actions` or `INSPECT`.
 */
@Composable
fun WorldRadialPieMenu(
    host: ViewerHost,
    hit: PickHit,
    onOpenMoreActions: () -> Unit,
    onOpenProfile: (UUID, String) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    onInspectAttachments: ((UUID, Long, String) -> Unit)? = null,
    onSelectPick: ((PickHit) -> Unit)? = null,
    onInspectPickedAttachment: ((PickHit) -> Unit)? = null,
    shellOverlayInsets: PaddingValues = LocalShellOverlayInsets.current,
) {
    val session = host.session
    val sessionState by session.state.collectAsStateWithLifecycle()
    val isConnected = sessionState == ConnectionState.CONNECTED
    val isSeated by session.isSeated.collectAsStateWithLifecycle()
    val propsMap by session.objectProperties.collectAsStateWithLifecycle()
    val knownNames by session.knownNames.collectAsStateWithLifecycle()
    val mutedIds by session.mutedIds.collectAsStateWithLifecycle()
    val muteList by session.muteList.collectAsStateWithLifecycle()
    val rlvaEnabled by host.rlvaEnabled.collectAsStateWithLifecycle()
    val rlvaRestrictions by session.rlvaRestrictions.collectAsStateWithLifecycle()
    val quantizedAgentPos by rememberRlvaReachAgentPosition(session.agentPosition)
    val performHaptic = rememberHapticPerformer()
    val performUiAudio = rememberUiAudioPerformer()

    val obj = hit.obj
    val targetId = hit.fullId ?: obj.fullId
    val hideNames = remember(rlvaEnabled, rlvaRestrictions) {
        rlvaEnabled && !session.rlva.canShowNames()
    }
    val touchReach = remember(rlvaEnabled, rlvaRestrictions, quantizedAgentPos, obj.localId, hit.worldPoint) {
        session.queryRlvaTouchReach(
            localId = obj.localId,
            position = hit.worldPoint,
            rlvaEnabled = rlvaEnabled,
        )
    }
    val touchBlockedByRlva = touchReach.blockedByRlva
    val rlvaAllowsEdit = rememberRlvaAllowsEdit(session, rlvaEnabled, rlvaRestrictions, obj.localId, targetId)
    val commerceRlva = rememberWorldCommerceRlvaUiState(session, rlvaEnabled, rlvaRestrictions)
    val sitReach = remember(rlvaEnabled, rlvaRestrictions, isSeated, quantizedAgentPos, targetId) {
        session.queryRlvaSitReach(
            targetId = targetId,
            rlvaEnabled = rlvaEnabled,
        )
    }
    val sitBlockedByRlva = sitReach.blockedByRlva

    val props = if (!hit.isAvatar) {
        (targetId?.let { propsMap[it] }) ?: session.objectPropertiesFor(obj.localId, targetId)
    } else {
        null
    }
    val rawOwnerId = props?.ownerId ?: obj.ownerId
    val resolvedOwnerId = rawOwnerId?.takeUnless { it.mostSignificantBits == 0L && it.leastSignificantBits == 0L }
    val attachRoot = if (!hit.isAvatar) session.scene.attachmentRoot(obj) else null
    val liveObj = if (!hit.isAvatar && targetId != null) {
        session.scene.findByFullId(targetId) ?: obj
    } else {
        obj
    }
    val particleOwnerId = if (!hit.isAvatar) {
        resolveParticleOwnerId(
            obj = obj,
            liveObj = liveObj,
            attachRoot = attachRoot,
            props = props,
            scene = session.scene,
            selfId = session.selfId,
        )
    } else {
        null
    }
    val isAttachment = !hit.isAvatar && (session.scene.isAttached(obj) || session.scene.isAttached(liveObj))
    val worldActionRoot = if (!hit.isAvatar && attachRoot == null) {
        session.scene.root(obj)?.takeUnless { it.isAvatar } ?: obj
    } else {
        obj
    }
    val canPerformWorldInventoryActions = canPerformWorldObjectInventoryActions(obj, attachRoot)

    LaunchedEffect(obj.localId, targetId, hit.isAvatar, isConnected) {
        if (!isConnected) return@LaunchedEffect
        if (!hit.isAvatar) {
            val _ = runConnectedSessionAction(session) {
                session.requestObjectProperties(obj.localId, targetId)
            }
        } else if (targetId != null) {
            val _ = runConnectedSessionAction(session) {
                session.requestAgentName(targetId)
            }
        }
    }
    LaunchedEffect(resolvedOwnerId, particleOwnerId, isConnected) {
        if (!isConnected) return@LaunchedEffect
        if (resolvedOwnerId != null) {
            val _ = runConnectedSessionAction(session) {
                session.requestAgentName(resolvedOwnerId)
            }
        }
        if (particleOwnerId != null && particleOwnerId != resolvedOwnerId) {
            val _ = runConnectedSessionAction(session) {
                session.requestAgentName(particleOwnerId)
            }
        }
    }

    val displayName = if (hit.isAvatar) {
        if (hideNames) {
            stringResource(R.string.world_minimap_resident_fallback)
        } else {
            targetId?.let { knownNames[it] }?.takeIf { it.isNotBlank() }
                ?: stringResource(R.string.world_radial_resident_fallback_id, obj.localId)
        }
    } else {
        resolveObjectDisplayName(obj, props, knownNames)
    }
    val ownerName = resolveObjectOwnerName(obj, props, knownNames)
    val particleOwnerName = particleOwnerId?.let { knownNames[it] }?.takeIf { it.isNotBlank() }
        ?: ownerName.takeUnless { it == "—" }.orEmpty()
    val isParticleOwnerBlocked = particleOwnerId != null && isParticleOwnerMuted(muteList, particleOwnerId)
    val isMuted = targetId != null && targetId in mutedIds
    val isSelfAvatar = hit.isAvatar && targetId != null && targetId == session.selfId

    val slices = resolveRadialPieSlices(
        isAvatar = hit.isAvatar,
        hasTargetId = targetId != null,
        isSelfAvatar = isSelfAvatar,
        hasOwnerProfileId = resolvedOwnerId != null,
        canPerformWorldInventoryActions = canPerformWorldInventoryActions,
        isMuted = isMuted,
        touchBlockedByRlva = touchBlockedByRlva,
        sitBlockedByRlva = sitBlockedByRlva,
        takeBlockedByRlva = !rlvaAllowsEdit,
        payBlockedByRlva = commerceRlva.payBlockedByRlva,
        isAttachment = isAttachment,
        touchLabel = stringResource(R.string.world_radial_pie_slice_touch),
        payLabel = stringResource(R.string.world_radial_pie_slice_pay),
        profileLabel = stringResource(R.string.world_radial_pie_slice_profile),
        muteLabel = stringResource(
            if (isMuted) R.string.world_radial_pie_slice_unmute else R.string.world_radial_pie_slice_mute,
        ),
        inspectLabel = stringResource(R.string.world_radial_pie_slice_inspect),
        trackLabel = stringResource(R.string.world_radial_pie_slice_track),
        takeLabel = stringResource(R.string.world_radial_pie_slice_take),
        sitLabel = stringResource(R.string.world_radial_pie_slice_sit),
        unavailableState = stringResource(R.string.world_radial_pie_state_unavailable),
        rlvaBlockedState = stringResource(R.string.world_radial_pie_state_rlva_blocked),
        touchRlvaBlockedState = rlvaTouchBlockedNotice(touchReach).let { notice ->
            notice.maxDistanceMeters?.let { limit ->
                stringResource(notice.resId, LocaleFormatters.formatMeters(limit))
            } ?: stringResource(notice.resId)
        },
        sitRlvaBlockedState = when {
            sitReach.blockedByDistance -> rlvaSitBlockedNotice(sitReach.maxDistanceMeters).let { notice ->
                notice.maxDistanceMeters?.let { limit ->
                    stringResource(notice.resId, LocaleFormatters.formatMeters(limit))
                } ?: stringResource(notice.resId)
            }

            sitReach.blockedByUnsitRestriction -> stringResource(R.string.world_action_stand_blocked_rlva)

            else -> stringResource(R.string.world_action_sit_blocked_rlva)
        },
        takeRlvaBlockedState = stringResource(R.string.core_notice_rlva_edit_restricted),
        payRlvaBlockedState = commerceRlva.payBlockedMessage ?: stringResource(R.string.core_notice_rlva_pay_restricted),
    )

    val pickedAttachmentHit = if (hit.isAvatar) hit.sourceAttachmentHit else null
    val wearingAvatarHit = if (!hit.isAvatar) AttachmentPickResolver.toWearingAvatarHit(hit) else null
    val inspectPickedAttachmentHandler = onInspectPickedAttachment ?: onSelectPick
    val secondaryPillLabel = when {
        pickedAttachmentHit != null && inspectPickedAttachmentHandler != null ->
            stringResource(R.string.world_radial_pie_inspect_attachment)

        wearingAvatarHit != null && onSelectPick != null ->
            stringResource(R.string.world_radial_pie_resident)

        else -> null
    }
    val secondaryPillTestTag = when {
        pickedAttachmentHit != null && inspectPickedAttachmentHandler != null ->
            "world_radial_inspect_picked_attachment"

        wearingAvatarHit != null && onSelectPick != null ->
            "world_radial_resident_actions"

        else -> null
    }
    val onSecondaryPillClick: (() -> Unit)? = when {
        pickedAttachmentHit != null && inspectPickedAttachmentHandler != null -> {
            {
                performHaptic(HapticEffect.VIEWPORT_PICK)
                performUiAudio(UiInteractionSound.BUTTON_TAP)
                inspectPickedAttachmentHandler(pickedAttachmentHit)
            }
        }

        wearingAvatarHit != null && onSelectPick != null -> {
            {
                performHaptic(HapticEffect.VIEWPORT_PICK)
                performUiAudio(UiInteractionSound.BUTTON_TAP)
                onSelectPick(wearingAvatarHit)
            }
        }

        else -> null
    }
    val particleOwnerPillLabel = if (particleOwnerId != null) {
        stringResource(
            if (isParticleOwnerBlocked) {
                R.string.world_action_unblock_particle_owner
            } else {
                R.string.world_action_block_particle_owner
            },
        )
    } else {
        null
    }
    val onParticleOwnerPillClick: (() -> Unit)? = if (particleOwnerId != null) {
        {
            performHaptic(HapticEffect.VIEWPORT_PICK)
            performUiAudio(UiInteractionSound.BUTTON_TAP)
            val _ = runConnectedSessionAction(session) {
                val _ = toggleParticleOwnerMute(
                    session = session,
                    ownerId = particleOwnerId,
                    ownerName = particleOwnerName,
                    muteList = muteList,
                )
            }
            onDismiss()
        }
    } else {
        null
    }

    WorldRadialPieMenuContent(
        targetName = displayName,
        anchorXPx = hit.screenX,
        anchorYPx = hit.screenY,
        slices = slices,
        onSelectAction = { action ->
            performHaptic(HapticEffect.VIEWPORT_PICK)
            performUiAudio(UiInteractionSound.BUTTON_TAP)
            when (action) {
                RadialPieAction.TOUCH -> {
                    if (!hit.isAvatar && !touchBlockedByRlva) {
                        val _ = runConnectedSessionAction(session) {
                            session.touchObject(
                                obj.localId,
                                hit.faceIndex,
                                hit.worldPoint,
                                hit.uv,
                                hit.st,
                                hit.normal,
                                hit.binormal,
                            )
                        }
                    }
                    onDismiss()
                }

                RadialPieAction.PAY -> {
                    if (targetId != null && commerceRlva.canPay) {
                        if (hit.isAvatar) {
                            if (!isSelfAvatar) {
                                host.openPaymentModal(PaymentTarget.Resident(targetId, displayName))
                            }
                        } else {
                            host.openPaymentModal(
                                PaymentTarget.InWorldObject(
                                    id = targetId,
                                    name = displayName,
                                    localId = obj.localId,
                                    ownerId = resolvedOwnerId ?: obj.ownerId,
                                ),
                            )
                        }
                    }
                    onDismiss()
                }

                RadialPieAction.PROFILE -> {
                    if (hit.isAvatar && targetId != null) {
                        onOpenProfile(targetId, displayName)
                    } else if (!hit.isAvatar && resolvedOwnerId != null) {
                        val profileName = ownerName.takeIf { it != "—" } ?: displayName
                        onOpenProfile(resolvedOwnerId, profileName)
                    }
                    onDismiss()
                }

                RadialPieAction.MUTE -> {
                    if (targetId != null && (!hit.isAvatar || !isSelfAvatar)) {
                        val _ = runConnectedSessionAction(session) {
                            if (isMuted) {
                                session.unmuteEntity(targetId, displayName)
                            } else {
                                session.muteEntity(targetId, displayName, isObject = !hit.isAvatar)
                            }
                        }
                    }
                    onDismiss()
                }

                RadialPieAction.INSPECT -> {
                    if (hit.isAvatar && targetId != null && !isSelfAvatar && onInspectAttachments != null) {
                        onInspectAttachments(targetId, obj.localId, displayName)
                    } else {
                        onOpenMoreActions()
                    }
                }

                RadialPieAction.TRACK -> {
                    host.setActiveBeacon(WorldBeacon(displayName, hit.worldPoint, obj.localId))
                    onDismiss()
                }

                RadialPieAction.TAKE -> {
                    if (!hit.isAvatar && canPerformWorldInventoryActions && rlvaAllowsEdit) {
                        val _ = runConnectedSessionAction(session) {
                            val _ = session.takeObject(worldActionRoot.localId)
                        }
                    }
                    onDismiss()
                }

                RadialPieAction.SIT -> {
                    if (!hit.isAvatar && !isAttachment && targetId != null && !sitBlockedByRlva) {
                        val _ = runConnectedSessionAction(session) {
                            val sitOffset = WorldPicker.localSitOffset(hit, session.scene)
                            val _ = session.sitOn(targetId, sitOffset)
                        }
                    }
                    onDismiss()
                }
            }
        },
        onMoreActions = {
            performHaptic(HapticEffect.VIEWPORT_PICK)
            onOpenMoreActions()
        },
        onDismiss = onDismiss,
        modifier = modifier,
        shellOverlayInsets = shellOverlayInsets,
        secondaryPillLabel = secondaryPillLabel,
        secondaryPillTestTag = secondaryPillTestTag,
        onSecondaryPillClick = onSecondaryPillClick,
        particleOwnerPillLabel = particleOwnerPillLabel,
        particleOwnerPillBlocked = isParticleOwnerBlocked,
        onParticleOwnerPillClick = onParticleOwnerPillClick,
    )
}

/**
 * Stateless, theme-aware Compose presentation for the anchored 8-slice radial pie menu.
 * Supports pointer tap hit-testing, hardware keyboard navigation, TalkBack focusable semantics,
 * safe 115.dp viewport clamping, and reduced motion.
 */
@Composable
internal fun WorldRadialPieMenuContent(
    targetName: String,
    anchorXPx: Float?,
    anchorYPx: Float?,
    slices: List<RadialPieSliceState>,
    onSelectAction: (RadialPieAction) -> Unit,
    onMoreActions: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    safeDrawingInsets: WindowInsets = WindowInsets.safeDrawing,
    shellOverlayInsets: PaddingValues = LocalShellOverlayInsets.current,
    shellTopLeadingClearance: ShellTopLeadingClearance = LocalShellTopLeadingClearance.current,
    shellTopCenterClearance: ShellTopCenterClearance = LocalShellTopCenterClearance.current,
    secondaryPillLabel: String? = null,
    secondaryPillTestTag: String? = null,
    onSecondaryPillClick: (() -> Unit)? = null,
    particleOwnerPillLabel: String? = null,
    particleOwnerPillBlocked: Boolean = false,
    onParticleOwnerPillClick: (() -> Unit)? = null,
) {
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val density = LocalDensity.current
    val layoutDirection = LocalLayoutDirection.current
    val windowPosture = LocalWindowPosture.current
    var containerOriginInWindow by remember { mutableStateOf(IntOffset.Zero) }
    val shellOverlayLeftPx = with(density) { shellOverlayInsets.calculateLeftPadding(layoutDirection).toPx() }.coerceAtLeast(0f)
    val shellOverlayTopPx = with(density) { shellOverlayInsets.calculateTopPadding().toPx() }.coerceAtLeast(0f)
    val shellOverlayRightPx = with(density) { shellOverlayInsets.calculateRightPadding(layoutDirection).toPx() }.coerceAtLeast(0f)
    val shellOverlayBottomPx = with(density) { shellOverlayInsets.calculateBottomPadding().toPx() }.coerceAtLeast(0f)
    val safeLeftPx = maxOf(safeDrawingInsets.getLeft(density, layoutDirection).toFloat(), shellOverlayLeftPx)
    val topSafeAreaPx = safeDrawingInsets.getTop(density).toFloat().coerceAtLeast(0f)
    val safeTopPx = maxOf(topSafeAreaPx, shellOverlayTopPx)
    val safeRightPx = maxOf(safeDrawingInsets.getRight(density, layoutDirection).toFloat(), shellOverlayRightPx)
    val safeBottomPx = maxOf(safeDrawingInsets.getBottom(density).toFloat(), shellOverlayBottomPx)
    val topLeadingClearanceTopPx = if (shellTopLeadingClearance.isActive) {
        topSafeAreaPx + with(density) {
            shellTopLeadingClearance.resolveUnconsumedTopClearanceDp(topSafeAreaPx.toDp()).toPx()
        }
    } else {
        0f
    }
    val topLeadingClearanceWidthPx = if (shellTopLeadingClearance.isActive) {
        with(density) { shellTopLeadingClearance.occupiedWidthDp.toPx() }.coerceAtLeast(0f)
    } else {
        0f
    }
    val topCenterClearanceTopPx = if (shellTopCenterClearance.isActive) {
        topSafeAreaPx + with(density) {
            shellTopCenterClearance.resolveUnconsumedTopClearanceDp(topSafeAreaPx.toDp()).toPx()
        }
    } else {
        0f
    }
    val topCenterClearanceWidthPx = if (shellTopCenterClearance.isActive) {
        with(density) { shellTopCenterClearance.occupiedWidthDp.toPx() }.coerceAtLeast(0f)
    } else {
        0f
    }
    val topCenterClearanceStartOffsetPx = if (shellTopCenterClearance.isActive) {
        with(density) { shellTopCenterClearance.contentStartOffsetDp.toPx() }.coerceAtLeast(0f)
    } else {
        0f
    }
    val motion = rememberEffectiveLinkpointMotion()
    val containerFocusRequester = remember { FocusRequester() }
    val moreActionsFocusRequester = remember { FocusRequester() }
    var moreActionsFocused by remember { mutableStateOf(false) }
    val currentOnMoreActions by rememberUpdatedState(onMoreActions)
    val currentOnDismiss by rememberUpdatedState(onDismiss)
    val transitionAudio = rememberModalTransitionAudioController()
    val handleDismiss: () -> Unit = {
        transitionAudio.emitCloseOnce()
        currentOnDismiss()
    }
    val optionsSoftKeyLabel = stringResource(R.string.shell_soft_key_options)
    val selectSoftKeyLabel = stringResource(R.string.shell_soft_key_select)
    val closeSoftKeyLabel = stringResource(R.string.shell_soft_key_close)
    RegisterSoftKeys(
        left = SoftKeyAction(
            label = optionsSoftKeyLabel,
            onInvoke = { currentOnMoreActions() },
        ),
        center = SoftKeyAction(
            label = selectSoftKeyLabel,
            legendOnly = true,
        ),
        right = SoftKeyAction(
            label = closeSoftKeyLabel,
            sound = null,
            allowDuringTextInput = true,
            onInvoke = handleDismiss,
        ),
    )

    val initialFocused = remember(slices) {
        slices.indexOfFirst { it.enabled }.coerceAtLeast(0)
    }
    var focusedIndex by remember(slices) { mutableIntStateOf(initialFocused) }
    var appeared by remember { mutableStateOf(motion.isMotionCollapsed) }

    LaunchedEffect(Unit) {
        appeared = true
        val _ = runCatching { containerFocusRequester.requestFocus() }
    }

    val scaleAnim by animateFloatAsState(
        targetValue = if (appeared || motion.isMotionCollapsed) 1f else 0.88f,
        animationSpec = motion.settleSpec(),
        label = "radial_pie_scale",
    )
    val alphaAnim by animateFloatAsState(
        targetValue = if (appeared || motion.isMotionCollapsed) 1f else 0f,
        animationSpec = motion.fadeInSpec(),
        label = "radial_pie_alpha",
    )
    val effectiveScale = if (motion.isMotionCollapsed) 1f else scaleAnim
    val effectiveAlpha = if (motion.isMotionCollapsed) 1f else alphaAnim

    val dismissScrimCd = stringResource(R.string.world_radial_pie_dismiss_scrim_cd)
    val menuCd = stringResource(R.string.world_radial_pie_menu_cd, targetName)
    val cancelLabel = stringResource(R.string.world_radial_pie_cancel)
    val cancelCd = stringResource(R.string.world_radial_pie_cancel_cd, targetName)
    val moreActionsLabel = stringResource(R.string.world_radial_pie_more_actions)

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .onGloballyPositioned { coords ->
                val pos = coords.positionInWindow()
                val nextOrigin = IntOffset(pos.x.roundToInt(), pos.y.roundToInt())
                if (nextOrigin != containerOriginInWindow) {
                    containerOriginInWindow = nextOrigin
                }
            }
            .accessibleOverlayPane(menuCd)
            .focusRequester(containerFocusRequester)
            .linkpointFocusable()
            // ui-audio-quiet: radial pie keyboard navigation delegates action/dismiss audio to callbacks
            .onKeyEvent { event ->
                if (shouldDismissOverlayOnKeyEvent(event.key, event.type, canDismiss = true)) {
                    handleDismiss()
                    return@onKeyEvent true
                }
                if (event.type != KeyEventType.KeyDown) return@onKeyEvent false
                val unmodified = !event.isShiftPressed && !event.isCtrlPressed && !event.isAltPressed
                if (unmodified && (event.key == Key.Menu || event.key == Key.SoftLeft || event.key == Key.SoftRight)) {
                    currentOnMoreActions()
                    return@onKeyEvent true
                }
                if (moreActionsFocused) {
                    return@onKeyEvent when (event.key) {
                        Key.DirectionUp -> {
                            val _ = runCatching { containerFocusRequester.requestFocus() }
                            true
                        }

                        else -> false
                    }
                }
                when (event.key) {
                    Key.DirectionRight -> {
                        focusedIndex = nextRadialSliceIndex(focusedIndex, +1, slices)
                        true
                    }

                    Key.DirectionDown -> {
                        val _ = runCatching { moreActionsFocusRequester.requestFocus() }
                        true
                    }

                    Key.DirectionLeft, Key.DirectionUp -> {
                        focusedIndex = nextRadialSliceIndex(focusedIndex, -1, slices)
                        true
                    }

                    Key.Enter, Key.NumPadEnter, Key.Spacebar, Key.DirectionCenter -> {
                        val activeSlice = slices.getOrNull(focusedIndex)
                        if (activeSlice != null && activeSlice.enabled) {
                            onSelectAction(activeSlice.action)
                        }
                        true
                    }

                    else -> false
                }
            }
            .testTag("world_radial_pie_menu"),
    ) {
        val viewportWidthPx = with(density) { maxWidth.toPx() }
        val viewportHeightPx = with(density) { maxHeight.toPx() }
        val containerOriginXPx = containerOriginInWindow.x.toFloat()
        val containerOriginYPx = containerOriginInWindow.y.toFloat()
        val radialSafePane = resolveRadialMenuSafePane(
            tapXPx = anchorXPx,
            tapYPx = anchorYPx,
            viewportWidthPx = viewportWidthPx,
            viewportHeightPx = viewportHeightPx,
            posture = windowPosture,
            layoutDirection = layoutDirection,
            density = density.density,
            containerOriginXPx = containerOriginXPx,
            containerOriginYPx = containerOriginYPx,
        )
        val geometryWidthDp = if (radialSafePane.isConstrained) {
            with(density) { radialSafePane.widthPx.toDp().value }
        } else {
            maxWidth.value
        }
        val geometryHeightDp = if (radialSafePane.isConstrained) {
            with(density) { radialSafePane.heightPx.toDp().value }
        } else {
            maxHeight.value
        }
        val geometry = computeRadialPieGeometry(
            viewportWidthDp = geometryWidthDp,
            viewportHeightDp = geometryHeightDp,
            fontScale = currentEffectiveFontScale(),
        )
        val marginPx = with(density) { geometry.viewportMarginDp.dp.toPx() }
        val (centerXPx, centerYPx) = computeRadialMenuAnchor(
            tapXPx = anchorXPx,
            tapYPx = anchorYPx,
            viewportWidthPx = viewportWidthPx,
            viewportHeightPx = viewportHeightPx,
            marginPx = marginPx,
            safeLeftPx = safeLeftPx,
            safeTopPx = safeTopPx,
            safeRightPx = safeRightPx,
            safeBottomPx = safeBottomPx,
            posture = windowPosture,
            layoutDirection = layoutDirection,
            density = density.density,
            containerOriginXPx = containerOriginXPx,
            containerOriginYPx = containerOriginYPx,
            topLeadingClearanceWidthPx = topLeadingClearanceWidthPx,
            topLeadingClearanceHeightPx = topLeadingClearanceTopPx,
            topCenterClearanceWidthPx = topCenterClearanceWidthPx,
            topCenterClearanceStartOffsetPx = topCenterClearanceStartOffsetPx,
            topCenterClearanceHeightPx = topCenterClearanceTopPx,
        )

        val ringDiameterPx = with(density) { geometry.ringDiameterDp.toPx() }
        val outerRadiusPx = with(density) { geometry.outerRadiusDp.toPx() }
        val innerRadiusPx = with(density) { geometry.innerRadiusDp.toPx() }
        val midRadiusPx = (outerRadiusPx + innerRadiusPx) * 0.5f
        val sliceTargetPx = with(density) { geometry.sliceTargetDp.toPx() }
        val moreGapPx = with(density) { RADIAL_PIE_MORE_PILL_GAP_DP.toPx() }
        val edgePadPx = with(density) { RADIAL_PIE_EDGE_PAD_DP.toPx() }

        // Full-bleed dark neutral dimming scrim keeping the 3D scene crisp in both light and dark themes
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(lp.overlayScrim.copy(alpha = 0.45f * effectiveAlpha))
                .semantics {
                    contentDescription = dismissScrimCd
                    role = Role.Button
                }
                .themedAudioClickable(
                    drawBorder = false,
                    pointerIcon = null,
                    enableHover = false,
                    role = Role.Button,
                    sound = null,
                    onClick = handleDismiss,
                )
                .testTag("world_radial_scrim"),
        )

        // Anchored 8-slice radial ring + center target hub
        val ringLeftPx = (centerXPx - ringDiameterPx * 0.5f).roundToInt()
        val ringTopPx = (centerYPx - ringDiameterPx * 0.5f).roundToInt()

        val look = LocalLinkpointLook.current
        val glassEnabled = LocalGlassEffectsEnabled.current
        val highContrast = LocalHighContrastEnabled.current
        val isPipBoy = isPipBoyRadialPieLook(look)
        val isStargate = look.navChrome == NavChrome.STARGATE_COMMAND
        val isCyberpunk = look.radialHudStyle == RadialHudStyle.CYBERPUNK_OCTAGON
        val isFrostedSurface = look.surfaceTreatment == SurfaceTreatment.FROSTED
        val useFrostedGlass = isFrostedSurface && glassEnabled
        val isGlossSurface = look.surfaceTreatment == SurfaceTreatment.GLOSS
        val isAquaPorcelain = look.surfaceTreatment == SurfaceTreatment.AQUA_PORCELAIN
        val aeroGlossColors = remember(cs, lp) { resolveFrutigerAeroGlossColors(cs, lp) }
        val cyberpunkColors = remember(isCyberpunk, cs, lp, look, highContrast) {
            if (isCyberpunk) resolveCyberpunkRadialColors(cs, lp, look, highContrast) else null
        }
        val aquaPorcelainHighlight = if (lp.isLight) cs.surfaceContainerLowest else lp.specularHighlight
        val pipBoyTokens = remember(isPipBoy, cs, lp, highContrast) {
            if (isPipBoy) {
                resolvePipBoyRuntimeContrastTokens(
                    colorScheme = cs,
                    isLight = lp.isLight,
                    trackOutline = lp.trackOutline,
                    highContrast = highContrast,
                )
            } else {
                null
            }
        }
        val stargateChevronColors = remember(isStargate, cs, lp, highContrast) {
            if (isStargate) {
                resolveStargateRadialChevronColors(
                    primary = cs.primary,
                    secondary = cs.secondary,
                    tertiary = cs.tertiary,
                    reticleHalo = lp.reticleHalo,
                    highContrast = highContrast,
                )
            } else {
                null
            }
        }
        val stateTokens = rememberThemedControlStateTokens()
        val sliceColors = remember(cs, lp, look, glassEnabled, highContrast, stateTokens) {
            resolveRadialPieSliceColors(
                colorScheme = cs,
                extra = lp,
                look = look,
                glassEnabled = glassEnabled,
                stateTokens = stateTokens,
                highContrast = highContrast,
            )
        }
        val activeSliceColor = sliceColors.activeFill
        val activeSliceStroke = sliceColors.activeStroke
        val activeSliceText = sliceColors.activeText
        val inactiveSliceColor = sliceColors.inactiveFill
        val inactiveSliceStroke = sliceColors.inactiveStroke
        val inactiveSliceText = sliceColors.inactiveText
        val disabledSliceColor = sliceColors.disabledFill
        val disabledSliceStroke = sliceColors.disabledStroke
        val disabledSliceText = sliceColors.disabledText
        val aquaActivePalette = remember(isAquaPorcelain, activeSliceColor, sliceColors.activeHighlight, glassEnabled) {
            if (isAquaPorcelain) {
                macAquaGelColorStops(
                    base = activeSliceColor,
                    highlight = sliceColors.activeHighlight,
                    glassEnabled = glassEnabled,
                )
            } else {
                null
            }
        }
        val sliceStrokeWidthPx = with(density) { resolveRadialPieSliceStrokeWidth(look).toPx() }
        val sliceStroke = remember(sliceStrokeWidthPx) { Stroke(width = sliceStrokeWidthPx) }
        val pipBoyReticleHaloStroke = remember(sliceStrokeWidthPx) {
            Stroke(width = sliceStrokeWidthPx * 3.0f)
        }
        val pipBoyReticleRimStroke = remember(sliceStrokeWidthPx) {
            Stroke(width = sliceStrokeWidthPx * 1.25f)
        }
        val sliceFocusRingShape = resolveRadialPieSliceFocusRingShape(look)
        val wedgePath = remember { Path() }

        Box(
            modifier = Modifier
                .align(AbsoluteAlignment.TopLeft)
                .absoluteOffset { IntOffset(ringLeftPx, ringTopPx) }
                .size(geometry.ringDiameterDp)
                .scale(effectiveScale)
                .alpha(effectiveAlpha)
                .semantics { contentDescription = menuCd }
                .testTag("world_radial_ring"),
        ) {
            if (useFrostedGlass) {
                Box(
                    modifier = Modifier
                        .align(Alignment.Center)
                        .size(geometry.outerRadiusDp * 2f)
                        .clip(CircleShape)
                        .themedLiquidGlass(
                            cornerRadius = geometry.outerRadiusDp,
                            alpha = RADIAL_PIE_FROSTED_BACKDROP_ALPHA,
                            refractionStrength = RADIAL_PIE_FROSTED_BACKDROP_REFRACTION,
                        )
                        .testTag("world_radial_ring_frosted_backdrop"),
                )
            }
            Canvas(
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(slices, innerRadiusPx, outerRadiusPx) {
                        // ui-audio-quiet: radial pie canvas tap delegates action/dismiss audio to callbacks
                        detectTapGestures(
                            onPress = { offset ->
                                val dx = offset.x - size.width * 0.5f
                                val dy = offset.y - size.height * 0.5f
                                val hitResult = hitTestRadialPie(dx, dy, innerRadiusPx, outerRadiusPx)
                                if (hitResult is RadialPieHitResult.Slice) {
                                    val slice = slices.getOrNull(hitResult.index)
                                    if (slice != null && slice.enabled) {
                                        focusedIndex = hitResult.index
                                    }
                                }
                            },
                            onTap = { offset ->
                                val dx = offset.x - size.width * 0.5f
                                val dy = offset.y - size.height * 0.5f
                                when (val hitResult = hitTestRadialPie(dx, dy, innerRadiusPx, outerRadiusPx)) {
                                    is RadialPieHitResult.Slice -> {
                                        val slice = slices.getOrNull(hitResult.index)
                                        if (slice != null && slice.enabled) {
                                            focusedIndex = hitResult.index
                                            onSelectAction(slice.action)
                                        }
                                    }

                                    RadialPieHitResult.CenterCancel, RadialPieHitResult.Outside -> handleDismiss()
                                }
                            },
                        )
                    },
            ) {
                val cx = size.width * 0.5f
                val cy = size.height * 0.5f
                val ringCenter = Offset(cx, cy)
                val outerRect = Rect(cx - outerRadiusPx, cy - outerRadiusPx, cx + outerRadiusPx, cy + outerRadiusPx)
                val innerRect = Rect(cx - innerRadiusPx, cy - innerRadiusPx, cx + innerRadiusPx, cy + innerRadiusPx)

                if (isGlossSurface) {
                    drawFrutigerAeroOrbGloss(
                        center = ringCenter,
                        radius = outerRadiusPx,
                        innerRadius = innerRadiusPx,
                        base = inactiveSliceColor,
                        accent = aeroGlossColors.accent,
                        highlight = aeroGlossColors.highlight,
                        glassEnabled = glassEnabled,
                        borderColor = inactiveSliceStroke,
                        borderWidthPx = sliceStrokeWidthPx,
                        drawBase = true,
                        drawRim = false,
                        drawOuterRim = false,
                    )
                }

                for (i in 0 until RADIAL_PIE_SLICE_COUNT) {
                    val slice = slices.getOrNull(i) ?: continue
                    val startAngle = RADIAL_PIE_START_OFFSET_DEG + i * RADIAL_PIE_SLICE_SWEEP_DEG
                    val isActive = !moreActionsFocused && slice.enabled && i == focusedIndex
                    val fillColor: Color
                    val borderColor: Color
                    when {
                        !slice.enabled -> {
                            fillColor = disabledSliceColor
                            borderColor = disabledSliceStroke
                        }

                        isActive -> {
                            fillColor = activeSliceColor
                            borderColor = activeSliceStroke
                        }

                        else -> {
                            fillColor = if (useFrostedGlass) {
                                inactiveSliceColor.copy(alpha = 0.58f)
                            } else {
                                inactiveSliceColor
                            }
                            borderColor = inactiveSliceStroke
                        }
                    }

                    if (isCyberpunk) {
                        drawCyberpunkFacetedRadialSegment(
                            center = ringCenter,
                            innerRadius = innerRadiusPx,
                            outerRadius = outerRadiusPx,
                            startAngleDeg = startAngle.toDouble(),
                            sweepAngleDeg = RADIAL_PIE_SLICE_SWEEP_DEG.toDouble(),
                            fillColor = fillColor,
                            borderColor = borderColor,
                            strokeWidthPx = if (isActive) sliceStrokeWidthPx * 1.5f else sliceStrokeWidthPx,
                            wedgePath = wedgePath,
                        )
                    } else {
                        wedgePath.reset()
                        wedgePath.arcTo(
                            rect = outerRect,
                            startAngleDegrees = startAngle,
                            sweepAngleDegrees = RADIAL_PIE_SLICE_SWEEP_DEG,
                            forceMoveTo = true,
                        )
                        wedgePath.arcTo(
                            rect = innerRect,
                            startAngleDegrees = startAngle + RADIAL_PIE_SLICE_SWEEP_DEG,
                            sweepAngleDegrees = -RADIAL_PIE_SLICE_SWEEP_DEG,
                            forceMoveTo = false,
                        )
                        wedgePath.close()
                        if (isAquaPorcelain && glassEnabled && isActive && aquaActivePalette != null && aquaActivePalette.flatFillColor == null) {
                            val wedgeBounds = wedgePath.getBounds()
                            drawPath(
                                path = wedgePath,
                                brush = Brush.verticalGradient(
                                    colorStops = aquaActivePalette.bodyStops.toTypedArray(),
                                    startY = wedgeBounds.top,
                                    endY = wedgeBounds.bottom,
                                ),
                            )
                            clipPath(wedgePath) {
                                val capH = (wedgeBounds.height * 0.44f).coerceAtLeast(4f)
                                drawRect(
                                    brush = Brush.verticalGradient(
                                        colors = aquaActivePalette.specularStops,
                                        startY = wedgeBounds.top,
                                        endY = wedgeBounds.top + capH,
                                    ),
                                    topLeft = Offset(wedgeBounds.left, wedgeBounds.top),
                                    size = Size(wedgeBounds.width, capH),
                                )
                                drawRect(
                                    brush = Brush.verticalGradient(
                                        colors = aquaActivePalette.bottomBounceStops,
                                        startY = wedgeBounds.top + wedgeBounds.height * 0.6f,
                                        endY = wedgeBounds.bottom,
                                    ),
                                    topLeft = Offset(wedgeBounds.left, wedgeBounds.top),
                                    size = Size(wedgeBounds.width, wedgeBounds.height),
                                )
                            }
                        } else if (isAquaPorcelain && glassEnabled && !isActive && slice.enabled) {
                            drawPath(path = wedgePath, color = fillColor)
                            drawPath(
                                path = wedgePath,
                                brush = Brush.verticalGradient(
                                    colorStops = arrayOf(
                                        0.0f to aquaPorcelainHighlight.copy(alpha = if (lp.isLight) 0.16f else 0.08f),
                                        0.24f to aquaPorcelainHighlight.copy(alpha = if (lp.isLight) 0.04f else 0.02f),
                                        0.55f to Color.Transparent,
                                        1.0f to cs.scrim.copy(alpha = if (lp.isLight) 0.04f else 0.08f),
                                    ),
                                    startY = cy - outerRadiusPx,
                                    endY = cy + outerRadiusPx,
                                ),
                            )
                        } else {
                            drawPath(path = wedgePath, color = fillColor)
                        }
                        if (useFrostedGlass) {
                            val startRad = startAngle * PI / 180.0
                            val startCos = cos(startRad).toFloat()
                            val startSin = sin(startRad).toFloat()
                            drawLine(
                                color = borderColor,
                                start = Offset(cx + innerRadiusPx * startCos, cy + innerRadiusPx * startSin),
                                end = Offset(cx + outerRadiusPx * startCos, cy + outerRadiusPx * startSin),
                                strokeWidth = sliceStrokeWidthPx,
                            )
                            drawArc(
                                color = borderColor,
                                startAngle = startAngle,
                                sweepAngle = RADIAL_PIE_SLICE_SWEEP_DEG,
                                useCenter = false,
                                topLeft = innerRect.topLeft,
                                size = innerRect.size,
                                style = sliceStroke,
                            )
                        } else {
                            drawPath(path = wedgePath, color = borderColor, style = sliceStroke)
                        }
                    }
                }

                if (isCyberpunk && cyberpunkColors != null) {
                    drawCyberpunkRadialPiePerimeters(ringCenter, innerRadiusPx, outerRadiusPx, sliceStrokeWidthPx, cyberpunkColors)
                }

                if (isPipBoy && pipBoyTokens != null) {
                    drawCircle(
                        color = pipBoyTokens.scopeHalo,
                        radius = outerRadiusPx,
                        center = ringCenter,
                        style = pipBoyReticleHaloStroke,
                    )
                    drawCircle(
                        color = inactiveSliceStroke,
                        radius = outerRadiusPx,
                        center = ringCenter,
                        style = pipBoyReticleRimStroke,
                    )
                    drawPipBoyPeripheralCompassReticle(
                        center = ringCenter,
                        radius = outerRadiusPx,
                        primaryTickColor = pipBoyTokens.scopeCardinalTick,
                        secondaryTickColor = pipBoyTokens.scopeMinorTick,
                        haloColor = pipBoyTokens.scopeHalo,
                    )
                }

                if (isStargate && stargateChevronColors != null) {
                    val activeSlice = if (!moreActionsFocused) slices.getOrNull(focusedIndex) else null
                    val activeSliceMidAngleDeg = if (activeSlice != null && activeSlice.enabled) {
                        RADIAL_PIE_START_OFFSET_DEG + (focusedIndex + 0.5f) * RADIAL_PIE_SLICE_SWEEP_DEG
                    } else {
                        null
                    }
                    drawStargateRadialPieChrome(
                        center = ringCenter,
                        outerRadius = outerRadiusPx,
                        chevronColors = stargateChevronColors,
                        perimeterHaloStroke = pipBoyReticleHaloStroke,
                        perimeterRimStroke = pipBoyReticleRimStroke,
                        activeSliceMidAngleDeg = activeSliceMidAngleDeg,
                    )
                }

                if (isAquaPorcelain && glassEnabled && outerRadiusPx > sliceStrokeWidthPx * 2f) {
                    drawCircle(
                        color = aquaPorcelainHighlight.copy(alpha = if (lp.isLight) 0.55f else 0.22f),
                        radius = outerRadiusPx - sliceStrokeWidthPx,
                        center = ringCenter,
                        style = sliceStroke,
                    )
                }

                if (isGlossSurface) {
                    val activePeak = ColorContrast.aeroGlossUpperPeak(
                        ColorContrast.relativeLuminance(activeSliceColor),
                    )
                    val inactivePeak = ColorContrast.aeroGlossUpperPeak(
                        ColorContrast.relativeLuminance(inactiveSliceColor),
                    )
                    val sheenBase = if (activePeak < inactivePeak) activeSliceColor else inactiveSliceColor
                    drawFrutigerAeroOrbGloss(
                        center = ringCenter,
                        radius = outerRadiusPx,
                        innerRadius = innerRadiusPx,
                        base = sheenBase,
                        accent = aeroGlossColors.accent,
                        highlight = aeroGlossColors.highlight,
                        glassEnabled = glassEnabled,
                        borderColor = inactiveSliceStroke,
                        borderWidthPx = sliceStrokeWidthPx,
                        drawBase = false,
                        drawRim = true,
                        drawOuterRim = true,
                    )
                }
            }

            // Focusable accessible hit target + crisp label for each of the 8 slices
            for (i in 0 until RADIAL_PIE_SLICE_COUNT) {
                val slice = slices.getOrNull(i) ?: continue
                val midAngleRad = ((RADIAL_PIE_START_OFFSET_DEG + (i + 0.5f) * RADIAL_PIE_SLICE_SWEEP_DEG) * PI / 180.0)
                val labelCenterX = ringDiameterPx * 0.5f + (midRadiusPx * cos(midAngleRad)).toFloat()
                val labelCenterY = ringDiameterPx * 0.5f + (midRadiusPx * sin(midAngleRad)).toFloat()
                val isActive = slice.enabled && i == focusedIndex
                val labelColor = when {
                    !slice.enabled -> disabledSliceText
                    isActive -> activeSliceText
                    else -> inactiveSliceText
                }
                val sliceCd = if (slice.stateDescription != null) {
                    "${slice.label}, ${slice.stateDescription}"
                } else {
                    slice.label
                }

                CompositionLocalProvider(LocalFocusRingShape provides sliceFocusRingShape) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .align(AbsoluteAlignment.TopLeft)
                            .absoluteOffset {
                                IntOffset(
                                    x = (labelCenterX - sliceTargetPx * 0.5f).roundToInt(),
                                    y = (labelCenterY - sliceTargetPx * 0.5f).roundToInt(),
                                )
                            }
                            .size(geometry.sliceTargetDp)
                            .onFocusChanged { focusState ->
                                if (focusState.isFocused && slice.enabled) {
                                    focusedIndex = i
                                }
                            }
                            .semantics(mergeDescendants = true) {
                                contentDescription = sliceCd
                                role = Role.Button
                                if (!slice.enabled) {
                                    disabled()
                                }
                                slice.stateDescription?.let { stateDescription = it }
                            }
                            .themedAudioClickable(
                                drawBorder = false,
                                enabled = slice.enabled,
                                onClickLabel = slice.label,
                                role = Role.Button,
                                sound = null,
                                onClick = {
                                    focusedIndex = i
                                    onSelectAction(slice.action)
                                },
                            )
                            .testTag("world_radial_slice_${slice.action.name.lowercase()}"),
                    ) {
                        val baseSliceLabelStyle = MaterialTheme.typography.labelSmall
                        Text(
                            text = slice.label,
                            style = if (look.navChrome == NavChrome.STARGATE_COMMAND) {
                                baseSliceLabelStyle.copy(
                                    fontWeight = FontWeight.Bold,
                                    letterSpacing = 0.sp,
                                )
                            } else {
                                baseSliceLabelStyle.copy(
                                    fontWeight = FontWeight.Bold,
                                )
                            },
                            color = labelColor,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            textAlign = TextAlign.Center,
                        )
                    }
                }
            }

            // Center hub showing target icon, resolved target name, and CANCEL
            ThemedClickableSurface(
                onClick = handleDismiss,
                playInteractionSound = false,
                applySurfaceTreatment = !useFrostedGlass,
                role = ThemedSurfaceRole.VIEWPORT_OVERLAY,
                shape = look.buttonShape,
                color = cs.hudOverlaySurface(look),
                contentColor = cs.onSurface,
                border = resolveRadialPieButtonBorder(
                    look = look,
                    fallbackColor = cs.hudOverlayBorderColor(look),
                ),
                modifier = Modifier
                    .align(Alignment.Center)
                    .size(geometry.hubDiameterDp)
                    .semantics(mergeDescendants = true) {
                        contentDescription = cancelCd
                        role = Role.Button
                    }
                    .testTag("world_radial_cancel_hub"),
            ) {
                val hubColors = MaterialTheme.colorScheme
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(LocalLinkpointDensity.current.compactSpacing),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Icon(
                        imageVector = LinkpointIcons.World.TargetCrosshair,
                        contentDescription = null,
                        tint = hubColors.primary,
                        modifier = Modifier.size(16.dp),
                    )
                    Text(
                        text = targetName,
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontWeight = FontWeight.SemiBold,
                        ),
                        color = hubColors.onSurface,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(top = 2.dp),
                    )
                    Text(
                        text = cancelLabel,
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontWeight = FontWeight.Medium,
                        ),
                        color = hubColors.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 2.dp),
                    )
                }
            }
        }

        // Compact "More Actions" escalation pill directly below the radial ring (flips above if near bottom safe edge)
        val effectiveSafeLeftPx = maxOf(safeLeftPx, radialSafePane.leftPx)
        val effectiveSafeTopPx = maxOf(safeTopPx, radialSafePane.topPx)
        val effectiveSafeRightPx = maxOf(safeRightPx, (viewportWidthPx - radialSafePane.rightPx).coerceAtLeast(0f))
        val effectiveSafeBottomPx = maxOf(safeBottomPx, (viewportHeightPx - radialSafePane.bottomPx).coerceAtLeast(0f))
        val minMoreLeftPx = effectiveSafeLeftPx + edgePadPx
        val maxMoreRightPx = viewportWidthPx - effectiveSafeRightPx - edgePadPx
        val maxMoreBottomPx = viewportHeightPx - effectiveSafeBottomPx - edgePadPx
        val safeAvailableWidthDp = with(density) { (maxMoreRightPx - minMoreLeftPx).coerceAtLeast(0f).toDp() }

        val pillAnchorModifier = Modifier
            .align(AbsoluteAlignment.TopLeft)
            .layout { measurable, constraints ->
                val placeable = measurable.measure(constraints)
                val pillW = placeable.width.toFloat()
                val pillH = placeable.height.toFloat()
                val morePillLeftPx = computeClampedPillLeftPx(
                    centerXPx = centerXPx,
                    pillWidthPx = pillW,
                    viewportWidthPx = viewportWidthPx,
                    edgePadPx = edgePadPx,
                    safeLeftPx = effectiveSafeLeftPx,
                    safeRightPx = effectiveSafeRightPx,
                )
                val pillLeadingSafeTopPx = resolveRegionalTopLeadingExclusionClampPx(
                    baseSafeTopPx = effectiveSafeTopPx,
                    overlayLeftPx = morePillLeftPx,
                    overlayRightPx = morePillLeftPx + pillW,
                    containerWidthPx = viewportWidthPx,
                    leadingOccupiedWidthPx = topLeadingClearanceWidthPx,
                    leadingClearanceTopPx = topLeadingClearanceTopPx,
                    layoutDirection = layoutDirection,
                )
                val pillEffectiveSafeTopPx = resolveRegionalTopCenterExclusionClampPx(
                    baseSafeTopPx = pillLeadingSafeTopPx,
                    overlayLeftPx = morePillLeftPx,
                    overlayRightPx = morePillLeftPx + pillW,
                    containerWidthPx = viewportWidthPx,
                    centerOccupiedWidthPx = topCenterClearanceWidthPx,
                    centerClearanceTopPx = topCenterClearanceTopPx,
                    contentStartOffsetPx = topCenterClearanceStartOffsetPx,
                    layoutDirection = layoutDirection,
                )
                val effectiveMinMoreTopPx = pillEffectiveSafeTopPx + edgePadPx
                val belowPillTopPx = centerYPx + outerRadiusPx + moreGapPx
                val abovePillTopPx = centerYPx - outerRadiusPx - moreGapPx - pillH
                val maxMoreTopPx = (maxMoreBottomPx - pillH).coerceAtLeast(effectiveMinMoreTopPx)
                val morePillTopPx = if (belowPillTopPx + pillH <= maxMoreBottomPx) {
                    belowPillTopPx.coerceIn(effectiveMinMoreTopPx, maxMoreTopPx)
                } else {
                    abovePillTopPx.coerceIn(effectiveMinMoreTopPx, maxMoreTopPx)
                }
                layout(placeable.width, placeable.height) {
                    placeable.place(morePillLeftPx.roundToInt(), morePillTopPx.roundToInt())
                }
            }
            .scale(effectiveScale)
            .alpha(effectiveAlpha)

        val hasSecondaryPill = secondaryPillLabel != null && onSecondaryPillClick != null
        val hasParticleOwnerPill = particleOwnerPillLabel != null && onParticleOwnerPillClick != null
        if (hasSecondaryPill || hasParticleOwnerPill) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(
                    LocalLinkpointLook.current.densityTokens.compactSpacing,
                    Alignment.CenterHorizontally,
                ),
                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
                modifier = pillAnchorModifier.widthIn(max = safeAvailableWidthDp),
            ) {
                ThemedClickableSurface(
                    onClick = onMoreActions,
                    role = ThemedSurfaceRole.VIEWPORT_OVERLAY,
                    shape = look.buttonShape,
                    color = cs.hudOverlaySurface(look),
                    contentColor = cs.onSurface,
                    border = resolveRadialPieButtonBorder(
                        look = look,
                        fallbackColor = cs.hudOverlayBorderColor(look),
                    ),
                    modifier = Modifier
                        .defaultMinSize(minHeight = RADIAL_PIE_MORE_PILL_HEIGHT_DP)
                        .focusRequester(moreActionsFocusRequester)
                        .onFocusChanged { moreActionsFocused = it.isFocused }
                        .semantics(mergeDescendants = true) {
                            contentDescription = moreActionsLabel
                            role = Role.Button
                        }
                        .testTag("world_radial_more_actions"),
                ) {
                    val pillColors = MaterialTheme.colorScheme
                    Row(
                        modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.sectionSpacing, vertical = LocalLinkpointDensity.current.rowVerticalPadding),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing, Alignment.CenterHorizontally),
                    ) {
                        Text(
                            text = moreActionsLabel,
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Medium,
                            color = pillColors.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Icon(
                            imageVector = LinkpointIcons.Nav.ChevronDown,
                            contentDescription = null,
                            tint = pillColors.onSurfaceVariant,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
                if (hasSecondaryPill) {
                    ThemedClickableSurface(
                        onClick = onSecondaryPillClick,
                        role = ThemedSurfaceRole.VIEWPORT_OVERLAY,
                        shape = look.buttonShape,
                        color = cs.hudOverlaySurface(look),
                        contentColor = cs.onSurface,
                        border = resolveRadialPieButtonBorder(
                            look = look,
                            fallbackColor = cs.hudOverlayBorderColor(look),
                        ),
                        modifier = Modifier
                            .defaultMinSize(minHeight = RADIAL_PIE_MORE_PILL_HEIGHT_DP)
                            .semantics(mergeDescendants = true) {
                                contentDescription = secondaryPillLabel
                                role = Role.Button
                            }
                            .testTag(secondaryPillTestTag ?: "world_radial_secondary_action"),
                    ) {
                        val pillColors = MaterialTheme.colorScheme
                        Row(
                            modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.sectionSpacing, vertical = LocalLinkpointDensity.current.rowVerticalPadding),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center,
                        ) {
                            Text(
                                text = secondaryPillLabel,
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Medium,
                                color = pillColors.primary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
                if (hasParticleOwnerPill) {
                    ThemedClickableSurface(
                        onClick = onParticleOwnerPillClick,
                        role = ThemedSurfaceRole.VIEWPORT_OVERLAY,
                        shape = look.buttonShape,
                        color = cs.hudOverlaySurface(look),
                        contentColor = cs.onSurface,
                        border = resolveRadialPieButtonBorder(
                            look = look,
                            fallbackColor = if (particleOwnerPillBlocked) cs.hudOverlayBorderColor(look) else cs.error,
                        ),
                        modifier = Modifier
                            .defaultMinSize(minHeight = RADIAL_PIE_MORE_PILL_HEIGHT_DP)
                            .semantics(mergeDescendants = true) {
                                contentDescription = particleOwnerPillLabel
                                role = Role.Button
                            }
                            .testTag("world_radial_block_particle_owner"),
                    ) {
                        val pillColors = MaterialTheme.colorScheme
                        Row(
                            modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.sectionSpacing, vertical = LocalLinkpointDensity.current.rowVerticalPadding),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing, Alignment.CenterHorizontally),
                        ) {
                            Icon(
                                imageVector = LinkpointIcons.Action.BlockBan,
                                contentDescription = null,
                                tint = if (particleOwnerPillBlocked) pillColors.primary else pillColors.error,
                                modifier = Modifier.size(18.dp),
                            )
                            Text(
                                text = particleOwnerPillLabel,
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Medium,
                                color = if (particleOwnerPillBlocked) pillColors.primary else pillColors.error,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        } else {
            ThemedClickableSurface(
                onClick = onMoreActions,
                role = ThemedSurfaceRole.VIEWPORT_OVERLAY,
                shape = look.buttonShape,
                color = cs.hudOverlaySurface(look),
                contentColor = cs.onSurface,
                border = resolveRadialPieButtonBorder(
                    look = look,
                    fallbackColor = cs.hudOverlayBorderColor(look),
                ),
                modifier = pillAnchorModifier
                    .widthIn(max = safeAvailableWidthDp)
                    .defaultMinSize(
                        minWidth = minOf(160.dp, safeAvailableWidthDp),
                        minHeight = RADIAL_PIE_MORE_PILL_HEIGHT_DP,
                    )
                    .focusRequester(moreActionsFocusRequester)
                    .onFocusChanged { moreActionsFocused = it.isFocused }
                    .semantics(mergeDescendants = true) {
                        contentDescription = moreActionsLabel
                        role = Role.Button
                    }
                    .testTag("world_radial_more_actions"),
            ) {
                val pillColors = MaterialTheme.colorScheme
                Row(
                    modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.sectionSpacing, vertical = LocalLinkpointDensity.current.rowVerticalPadding),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing, Alignment.CenterHorizontally),
                ) {
                    Text(
                        text = moreActionsLabel,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Medium,
                        color = pillColors.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Icon(
                        imageVector = LinkpointIcons.Nav.ChevronDown,
                        contentDescription = null,
                        tint = pillColors.onSurfaceVariant,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        }
    }
}

internal const val RADIAL_PIE_FROSTED_BACKDROP_ALPHA: Float = 0.74f
internal const val RADIAL_PIE_FROSTED_BACKDROP_REFRACTION: Float = 0.85f

internal fun isPipBoyRadialPieLook(look: ResolvedLook): Boolean = look.navChrome == NavChrome.PIP_BOY || look.look.card == CardStyle.CRT

/**
 * Resolves the radial pie slice divider and wedge stroke width from [ResolvedLook.controlBorderWidth]
 * so slices match the `1.dp` standard and `2.dp` High Contrast wireframe borders of the center hub
 * and More Actions pills.
 */
internal fun resolveRadialPieSliceStrokeWidth(look: ResolvedLook): Dp = look.controlBorderWidth

/**
 * Resolves the focus ring shape for individual radial pie slice targets: uses
 * [ResolvedLook.buttonShape] for Pip-Boy, Cyberpunk (`RadialHudStyle.CYBERPUNK_OCTAGON`),
 * Terminal ([NavChrome.BOTTOM_TERMINAL]), Art Deco ([NavChrome.LEFT_RAIL]), and Brutalist chrome
 * ([NavChrome.BRUTALIST] or [ChromeProfile.BRUTALIST]), preserving [CircleShape] for Stargate
 * and all other sibling layout packs.
 */
internal fun resolveRadialPieSliceFocusRingShape(look: ResolvedLook): Shape = if (
    isPipBoyRadialPieLook(look) ||
    look.radialHudStyle == RadialHudStyle.CYBERPUNK_OCTAGON ||
    look.navChrome == NavChrome.BOTTOM_TERMINAL ||
    look.navChrome == NavChrome.LEFT_RAIL ||
    look.navChrome == NavChrome.BRUTALIST ||
    look.chromeProfile == ChromeProfile.BRUTALIST
) {
    look.buttonShape
} else {
    CircleShape
}
