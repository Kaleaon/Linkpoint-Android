package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.core.RlvaClickActionDecision
import app.linkpoint.core.RlvaTouchBlockReason
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.SessionNoticeReason
import app.linkpoint.core.scene.ClickAction
import app.linkpoint.core.scene.PickHit
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.WorldPicker
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.CardStyle
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.hudOverlaySurface
import app.linkpoint.viewer.ui.components.ThemedHoldActionButton
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.UUID
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

@Composable
fun ContextualFireButton(
    pressed: Boolean,
    onPressedChanged: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val scope = rememberCoroutineScope()
    val fireCd = stringResource(ViewerResourceBridge.stringResByName("world_fire_button_cd", "Hold to fire"))
    val fireStateDesc = stringResource(
        if (pressed) FeatureWorldToolsR.string.world_fire_button_state_firing else FeatureWorldToolsR.string.world_fire_button_state_ready,
    )
    val latestOnPressedChanged by rememberUpdatedState(onPressedChanged)
    var firePulseJob by remember { mutableStateOf<Job?>(null) }
    LaunchedEffect(enabled) {
        if (!enabled) {
            firePulseJob?.cancel()
            latestOnPressedChanged(false)
        }
    }
    DisposableEffect(Unit) {
        onDispose {
            firePulseJob?.cancel()
            latestOnPressedChanged(false)
        }
    }
    ThemedHoldActionButton(
        active = pressed,
        enabled = enabled,
        pointerInputKey = enabled,
        onHoldStart = {
            firePulseJob?.cancel()
            latestOnPressedChanged(true)
        },
        onHoldEnd = {
            firePulseJob?.cancel()
            latestOnPressedChanged(false)
        },
        onAccessibleActivate = {
            firePulseJob?.cancel()
            latestOnPressedChanged(true)
            firePulseJob = scope.launch {
                try {
                    delay(KEY_TAP_PULSE_MS)
                } finally {
                    latestOnPressedChanged(false)
                }
            }
        },
        contentDescription = fireCd,
        stateDescription = fireStateDesc,
        shape = look.buttonShape,
        containerColor = if (pressed) cs.primary else cs.hudOverlaySurface(look),
        contentColor = if (pressed) cs.onPrimary else cs.primary,
        border = if (look.look.card == CardStyle.TONAL && !look.highContrast) {
            null
        } else {
            look.borderStroke(cs.primary, width = look.emphasisBorderWidth())
        },
        tonalElevation = look.cardTonalElevation,
        shadowElevation = look.cardShadowElevation,
        modifier = modifier
            .defaultMinSize(minWidth = 64.dp, minHeight = 64.dp)
            .testTag("world_fire_button"),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.listSpacing, vertical = LocalLinkpointDensity.current.menuItemVerticalPadding),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Icon(
                imageVector = LinkpointIcons.World.TargetCrosshair,
                contentDescription = null,
                modifier = Modifier.size(22.dp),
            )
            Text(
                text = stringResource(ViewerResourceBridge.stringResByName("world_fire_button", "Fire")),
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

fun isFlyChipEnabled(
    isConnected: Boolean,
    isFlying: Boolean,
    rlvaCanFly: Boolean,
): Boolean = isConnected && (isFlying || rlvaCanFly)

fun isFlyChipRlvaLocked(
    isFlying: Boolean,
    rlvaCanFly: Boolean,
): Boolean = !isFlying && !rlvaCanFly

fun isStandUpButtonEnabled(
    isConnected: Boolean,
    rlvaCanUnsit: Boolean,
    inputEnabled: Boolean = true,
): Boolean = isConnected && rlvaCanUnsit && inputEnabled

fun isSitChipEnabled(
    isConnected: Boolean,
    isSeated: Boolean,
    rlvaCanSitGround: Boolean,
    rlvaCanUnsit: Boolean,
    isFlying: Boolean = false,
    isFalling: Boolean = false,
    isJumping: Boolean = false,
): Boolean = isConnected && !isFlying && !isFalling && !isJumping && rlvaCanSitGround && (!isSeated || rlvaCanUnsit)

fun isSitChipRlvaLocked(
    isSeated: Boolean,
    rlvaCanSitGround: Boolean,
    rlvaCanUnsit: Boolean,
): Boolean = !rlvaCanSitGround || (isSeated && !rlvaCanUnsit)

fun resolveSitTargetId(hit: PickHit?, scene: SceneStore? = null): java.util.UUID? {
    if (hit == null || hit.isAvatar || hit.obj.isAvatar) return null
    val targetId = hit.fullId ?: hit.obj.fullId
    if (scene != null) {
        if (!scene.canSitOn(hit.obj)) return null
        val liveObj = targetId?.let { scene.findByFullId(it) } ?: scene.get(hit.obj.localId)
        if (liveObj != null && !scene.canSitOn(liveObj)) return null
    } else if (hit.obj.attachmentPoint != 0) {
        return null
    }
    return targetId
}

data class QuickTouchOutcome(
    val bannerMessage: UiText?,
    val performHaptic: Boolean,
)

fun resolveEffectiveClickAction(obj: SimObject, scene: SceneStore): Int = ClickAction.resolveEffective(obj, scene)

fun rlvaClickActionBlockedUiText(decision: RlvaClickActionDecision): UiText? {
    if (!decision.blockedByRlva) return null
    return when (val reason = decision.typedReason) {
        SessionNoticeReason.RlvaPayRestricted ->
            UiText.StringResource(ViewerResourceBridge.stringResByName("core_notice_rlva_pay_restricted", "Paying objects or residents is blocked by RLVa restrictions."))

        SessionNoticeReason.RlvaBuyRestricted ->
            UiText.StringResource(ViewerResourceBridge.stringResByName("core_notice_rlva_buy_restricted", "Buying objects is blocked by RLVa restrictions."))

        SessionNoticeReason.RlvaEditRestricted ->
            UiText.StringResource(ViewerResourceBridge.stringResByName("core_notice_rlva_edit_restricted", "Editing objects is blocked by RLVa restrictions."))

        SessionNoticeReason.RlvaInteractRestricted ->
            UiText.StringResource(ViewerResourceBridge.stringResByName("core_notice_rlva_interact_restricted", "World interaction is blocked by RLVa restrictions."))

        is SessionNoticeReason.RlvaTouchDistanceExceeded -> {
            val maxMeters = reason.maxMeters
            if (maxMeters.isFinite() && maxMeters >= 0f) {
                UiText.StringResource(ViewerResourceBridge.stringResByName("world_screen_banner_touch_blocked_rlva", "Too far to touch (RLVa limit: %1\$.1f m)"), maxMeters)
            } else {
                UiText.StringResource(ViewerResourceBridge.stringResByName("core_notice_rlva_touch_restricted", "Touching this object is blocked by RLVa restrictions."))
            }
        }

        SessionNoticeReason.RlvaTouchRestricted,
        null,
        -> UiText.StringResource(ViewerResourceBridge.stringResByName("core_notice_rlva_touch_restricted", "Touching this object is blocked by RLVa restrictions."))

        else -> UiText.StringResource(ViewerResourceBridge.stringResByName("core_notice_rlva_interact_restricted", "World interaction is blocked by RLVa restrictions."))
    }
}

fun evaluateFirstClickMediaRlvaBanner(
    rlvaEnabled: Boolean,
    evaluateMediaClickAction: () -> RlvaClickActionDecision,
): UiText? {
    if (!rlvaEnabled) return null
    return rlvaClickActionBlockedUiText(evaluateMediaClickAction())
}

fun dispatchQuickTouch(
    hit: PickHit,
    liveObj: SimObject,
    scene: SceneStore,
    label: String,
    rlvaEnabled: Boolean,
    evaluateTouchReach: () -> ViewerSession.RlvaTouchReach = { ViewerSession.RlvaTouchReach(allowed = true) },
    evaluateSitReach: (UUID) -> ViewerSession.RlvaSitReach = { ViewerSession.RlvaSitReach(allowed = true) },
    evaluateClickAction: (clickAction: Int) -> RlvaClickActionDecision = { RlvaClickActionDecision.ALLOWED },
    canSit: Boolean,
    isSeated: Boolean,
    canUnsit: Boolean,
    onSit: (targetId: UUID, offset: Vec3) -> Boolean,
    onTouch: () -> Boolean,
    onPay: (targetId: UUID) -> Unit = {},
    onBuy: (targetId: UUID) -> Unit = {},
    onOpenContents: () -> Unit = {},
    onPlayMedia: () -> String? = { null },
    onOpenMedia: () -> String? = { null },
    onZoom: () -> Unit = {},
    disconnectedBannerProvider: () -> String? = { null },
): QuickTouchOutcome {
    fun dispatchTouch(): QuickTouchOutcome {
        val touchReach = if (rlvaEnabled) evaluateTouchReach() else ViewerSession.RlvaTouchReach(allowed = true)
        if (touchReach.blockedByRlva) {
            val maxTouch = touchReach.maxDistanceMeters.takeIf {
                touchReach.blockReason == RlvaTouchBlockReason.DISTANCE_EXCEEDED
            }
            val blockedMessage = if (maxTouch != null && maxTouch.isFinite() && maxTouch >= 0f) {
                UiText.StringResource(
                    ViewerResourceBridge.stringResByName("world_screen_banner_touch_blocked_rlva", "Too far to touch (RLVa limit: %1\$.1f m)"),
                    maxTouch,
                )
            } else {
                UiText.StringResource(ViewerResourceBridge.stringResByName("world_screen_banner_touch_blocked_rlva_simple", "Touch blocked by RLVa"))
            }
            return QuickTouchOutcome(
                bannerMessage = blockedMessage,
                performHaptic = false,
            )
        }
        val touched = onTouch()
        val disconnected = disconnectedBannerProvider()
        if (disconnected != null) {
            return QuickTouchOutcome(bannerMessage = UiText.DynamicString(disconnected), performHaptic = false)
        }
        val message = when {
            touched -> UiText.StringResource(ViewerResourceBridge.stringResByName("world_screen_banner_touched_face", "Touched %1\$s · Face %2\$d"), label, hit.faceIndex)
            rlvaEnabled -> UiText.StringResource(ViewerResourceBridge.stringResByName("world_screen_banner_touch_blocked_rlva_simple", "Touch blocked by RLVa"))
            else -> UiText.StringResource(ViewerResourceBridge.stringResByName("world_screen_banner_unable_to_touch", "Unable to touch %1\$s"), label)
        }
        return QuickTouchOutcome(bannerMessage = message, performHaptic = touched)
    }

    val effectiveClickAction = resolveEffectiveClickAction(liveObj, scene)
    val targetId = hit.fullId ?: liveObj.fullId
    return when (effectiveClickAction) {
        ClickAction.DISABLED, ClickAction.IGNORE -> QuickTouchOutcome(
            bannerMessage = null,
            performHaptic = false,
        )

        ClickAction.SIT -> {
            val sitTargetId = if (scene.canSitOn(liveObj)) resolveSitTargetId(hit, scene) else null
            if (sitTargetId != null) {
                val sitOffset = WorldPicker.localSitOffset(hit, scene)
                val sat = onSit(sitTargetId, sitOffset)
                val disconnected = disconnectedBannerProvider()
                if (disconnected != null) {
                    return QuickTouchOutcome(bannerMessage = UiText.DynamicString(disconnected), performHaptic = false)
                }
                val message = when {
                    sat -> UiText.StringResource(ViewerResourceBridge.stringResByName("world_screen_banner_sitting_on", "Sitting on %1\$s"), label)

                    rlvaEnabled && !canSit -> UiText.StringResource(ViewerResourceBridge.stringResByName("world_action_sit_blocked_rlva", "Sit blocked by RLVa"))

                    rlvaEnabled -> {
                        val sitReach = evaluateSitReach(sitTargetId)
                        when {
                            sitReach.blockedByDistance -> {
                                val maxSit = sitReach.maxDistanceMeters
                                if (maxSit != null && maxSit.isFinite() && maxSit >= 0f) {
                                    UiText.StringResource(ViewerResourceBridge.stringResByName("world_action_sit_blocked_rlva_max", "Sit blocked by RLVa (max %1\$.1f m)"), maxSit)
                                } else {
                                    UiText.StringResource(ViewerResourceBridge.stringResByName("world_action_sit_blocked_rlva", "Sit blocked by RLVa"))
                                }
                            }

                            sitReach.blockedBySitRestriction || sitReach.blockedByMissingPosition -> {
                                UiText.StringResource(ViewerResourceBridge.stringResByName("world_action_sit_blocked_rlva", "Sit blocked by RLVa"))
                            }

                            sitReach.blockedByUnsitRestriction || (isSeated && !canUnsit) -> {
                                UiText.StringResource(ViewerResourceBridge.stringResByName("world_action_stand_blocked_rlva", "Stand blocked by RLVa"))
                            }

                            else -> {
                                UiText.StringResource(ViewerResourceBridge.stringResByName("world_screen_banner_unable_to_sit_on", "Unable to sit on %1\$s"), label)
                            }
                        }
                    }

                    else -> UiText.StringResource(ViewerResourceBridge.stringResByName("world_screen_banner_unable_to_sit_on", "Unable to sit on %1\$s"), label)
                }
                QuickTouchOutcome(bannerMessage = message, performHaptic = sat)
            } else {
                dispatchTouch()
            }
        }

        ClickAction.PAY -> {
            if (rlvaEnabled) {
                rlvaClickActionBlockedUiText(evaluateClickAction(ClickAction.PAY))?.let { blockedMessage ->
                    return QuickTouchOutcome(bannerMessage = blockedMessage, performHaptic = false)
                }
            }
            if (targetId == null) {
                QuickTouchOutcome(
                    bannerMessage = UiText.StringResource(ViewerResourceBridge.stringResByName("world_screen_banner_unable_to_pay", "Unable to pay %1\$s"), label),
                    performHaptic = false,
                )
            } else {
                onPay(targetId)
                QuickTouchOutcome(bannerMessage = null, performHaptic = true)
            }
        }

        ClickAction.BUY -> {
            if (rlvaEnabled) {
                rlvaClickActionBlockedUiText(evaluateClickAction(ClickAction.BUY))?.let { blockedMessage ->
                    return QuickTouchOutcome(bannerMessage = blockedMessage, performHaptic = false)
                }
            }
            if (targetId == null) {
                QuickTouchOutcome(
                    bannerMessage = UiText.StringResource(ViewerResourceBridge.stringResByName("world_screen_banner_unable_to_buy", "Unable to buy %1\$s"), label),
                    performHaptic = false,
                )
            } else {
                onBuy(targetId)
                QuickTouchOutcome(bannerMessage = null, performHaptic = true)
            }
        }

        ClickAction.OPEN -> {
            if (rlvaEnabled) {
                rlvaClickActionBlockedUiText(evaluateClickAction(ClickAction.OPEN))?.let { blockedMessage ->
                    return QuickTouchOutcome(bannerMessage = blockedMessage, performHaptic = false)
                }
            }
            onOpenContents()
            QuickTouchOutcome(bannerMessage = null, performHaptic = true)
        }

        ClickAction.PLAY -> {
            if (rlvaEnabled) {
                rlvaClickActionBlockedUiText(evaluateClickAction(ClickAction.PLAY))?.let { blockedMessage ->
                    return QuickTouchOutcome(bannerMessage = blockedMessage, performHaptic = false)
                }
            }
            val message = onPlayMedia()?.let { UiText.DynamicString(it) }
            QuickTouchOutcome(bannerMessage = message, performHaptic = true)
        }

        ClickAction.OPEN_MEDIA -> {
            if (rlvaEnabled) {
                rlvaClickActionBlockedUiText(evaluateClickAction(ClickAction.OPEN_MEDIA))?.let { blockedMessage ->
                    return QuickTouchOutcome(bannerMessage = blockedMessage, performHaptic = false)
                }
            }
            val message = onOpenMedia()?.let { UiText.DynamicString(it) }
            QuickTouchOutcome(bannerMessage = message, performHaptic = true)
        }

        ClickAction.ZOOM -> {
            onZoom()
            QuickTouchOutcome(
                bannerMessage = UiText.StringResource(ViewerResourceBridge.stringResByName("world_screen_banner_focused_on", "Focused on %1\$s"), label),
                performHaptic = true,
            )
        }

        ClickAction.TOUCH -> dispatchTouch()

        else -> dispatchTouch()
    }
}
