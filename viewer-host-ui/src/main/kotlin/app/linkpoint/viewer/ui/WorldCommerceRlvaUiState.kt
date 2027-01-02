package app.linkpoint.viewer.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.SessionNoticeReason
import app.linkpoint.core.scene.ClickAction
import app.linkpoint.core.tools.RlvaRestriction
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner

/**
 * Reactive UI state summarizing RLVa commerce permissions (`@pay=n`, `@buy=n`, `@interact=n`)
 * and their localized block messages for menus, search rows, and payment modals.
 */
@Immutable
data class WorldCommerceRlvaUiState(
    val canPay: Boolean,
    val canBuy: Boolean,
    val payBlockedReason: SessionNoticeReason?,
    val buyBlockedReason: SessionNoticeReason?,
    val payBlockedMessage: String?,
    val buyBlockedMessage: String?,
) {
    val payBlockedByRlva: Boolean get() = !canPay
    val buyBlockedByRlva: Boolean get() = !canBuy
}

/**
 * Reactive Compose helper modeled on [rememberRlvaAllowsEdit] that observes [rlvaEnabled] and
 * [rlvaRestrictions] and queries [ViewerSession.queryRlvaClickAction] for [ClickAction.PAY] and
 * [ClickAction.BUY].
 */
@Composable
fun rememberWorldCommerceRlvaUiState(
    session: ViewerSession,
    rlvaEnabled: Boolean,
    rlvaRestrictions: List<RlvaRestriction>,
): WorldCommerceRlvaUiState {
    val decisions = remember(session, rlvaEnabled, rlvaRestrictions) {
        if (!rlvaEnabled) {
            null
        } else {
            val payDecision = session.queryRlvaClickAction(
                clickAction = ClickAction.PAY,
                rlvaEnabled = true,
            )
            val buyDecision = session.queryRlvaClickAction(
                clickAction = ClickAction.BUY,
                rlvaEnabled = true,
            )
            payDecision to buyDecision
        }
    }
    if (decisions == null) {
        return ALLOWED_COMMERCE_RLVA_UI_STATE
    }
    val (payDecision, buyDecision) = decisions
    val payMessage = if (payDecision.blockedByRlva) {
        rlvaCommerceBlockedMessage(payDecision.typedReason, fallbackResId = ViewerResourceBridge.stringResByName("core_notice_rlva_pay_restricted", "Paying objects or residents is blocked by RLVa restrictions."))
    } else {
        null
    }
    val buyMessage = if (buyDecision.blockedByRlva) {
        rlvaCommerceBlockedMessage(buyDecision.typedReason, fallbackResId = ViewerResourceBridge.stringResByName("core_notice_rlva_buy_restricted", "Buying objects is blocked by RLVa restrictions."))
    } else {
        null
    }
    return WorldCommerceRlvaUiState(
        canPay = payDecision.allowed,
        canBuy = buyDecision.allowed,
        payBlockedReason = payDecision.typedReason,
        buyBlockedReason = buyDecision.typedReason,
        payBlockedMessage = payMessage,
        buyBlockedMessage = buyMessage,
    )
}

@Composable
private fun rlvaCommerceBlockedMessage(
    reason: SessionNoticeReason?,
    fallbackResId: Int,
): String = when (reason) {
    SessionNoticeReason.RlvaPayRestricted -> stringResource(ViewerResourceBridge.stringResByName("core_notice_rlva_pay_restricted", "Paying objects or residents is blocked by RLVa restrictions."))
    SessionNoticeReason.RlvaBuyRestricted -> stringResource(ViewerResourceBridge.stringResByName("core_notice_rlva_buy_restricted", "Buying objects is blocked by RLVa restrictions."))
    SessionNoticeReason.RlvaInteractRestricted -> stringResource(ViewerResourceBridge.stringResByName("core_notice_rlva_interact_restricted", "World interaction is blocked by RLVa restrictions."))
    else -> stringResource(fallbackResId)
}

/**
 * Inline warning banner shown in commerce modals when RLVa `@pay=n`, `@buy=n`, or `@interact=n`
 * blocks a payment or purchase mid-flow.
 */
@Composable
fun CommerceRlvaBlockedBanner(
    message: String,
    modifier: Modifier = Modifier,
    testTag: String = "commerce_rlva_blocked_banner",
) {
    ThemedInlineStatusBanner(
        message = message,
        tone = StatusBadgeTone.WARNING,
        textStyle = MaterialTheme.typography.bodySmall,
        liveRegionMode = LiveRegionMode.Assertive,
        modifier = modifier.testTag(testTag),
    )
}

private val ALLOWED_COMMERCE_RLVA_UI_STATE = WorldCommerceRlvaUiState(
    canPay = true,
    canBuy = true,
    payBlockedReason = null,
    buyBlockedReason = null,
    payBlockedMessage = null,
    buyBlockedMessage = null,
)
