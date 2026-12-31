package app.linkpoint.viewer.ui

import app.linkpoint.core.RlvaClickActionDecision
import app.linkpoint.core.mock.ObjectPackets
import app.linkpoint.core.mock.ObjectSpec
import app.linkpoint.core.model.SessionNoticeReason
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.Received
import app.linkpoint.core.scene.ClickAction
import app.linkpoint.core.scene.PickHit
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID
import app.linkpoint.feature.worldtools.R as WorldToolsR
import app.linkpoint.viewer.host.R as ViewerHostR
import app.linkpoint.viewer.uicomponents.R as UiComponentsR
import app.linkpoint.viewer.uistate.R as UiStateR

class WorldQuickTouchRlvaGateTest {

    private fun sceneWithClickAction(localId: Long, fullId: UUID, clickAction: Int): Pair<SceneStore, SimObject> {
        val scene = SceneStore()
        assertTrue(
            scene.process(
                Received(
                    Msg.ObjectUpdateCompressed,
                    ObjectPackets.compressed(
                        ObjectSpec(
                            localId = localId,
                            fullId = fullId,
                            clickAction = clickAction,
                            position = Vec3(129f, 128f, 25f),
                        ),
                    ),
                ),
            ).isEmpty(),
        )
        return scene to scene.get(localId)!!
    }

    private fun pickHit(obj: SimObject): PickHit = PickHit(
        obj = obj,
        distance = 1.0f,
        worldPoint = obj.position,
        localPoint = Vec3.ZERO,
        faceIndex = 0,
        uv = Vec3(0.5f, 0.5f, 0f),
        isAvatar = false,
        fullId = obj.fullId,
    )

    @Test
    fun blockedPayBuyOpenPlayOpenMediaSkipCallbacksAndHapticsAndReturnLocalizedBanner() {
        val cases = listOf(
            Triple(ClickAction.PAY, SessionNoticeReason.RlvaPayRestricted, UiComponentsR.string.core_notice_rlva_pay_restricted),
            Triple(ClickAction.BUY, SessionNoticeReason.RlvaBuyRestricted, UiComponentsR.string.core_notice_rlva_buy_restricted),
            Triple(ClickAction.OPEN, SessionNoticeReason.RlvaEditRestricted, ViewerHostR.string.core_notice_rlva_edit_restricted),
            Triple(ClickAction.PLAY, SessionNoticeReason.RlvaTouchRestricted, UiStateR.string.core_notice_rlva_touch_restricted),
            Triple(ClickAction.OPEN_MEDIA, SessionNoticeReason.RlvaInteractRestricted, UiComponentsR.string.core_notice_rlva_interact_restricted),
        )
        for ((index, spec) in cases.withIndex()) {
            val (clickAction, reason, expectedResId) = spec
            val id = UUID(0x500L + index, 1L)
            val (scene, obj) = sceneWithClickAction(100L + index, id, clickAction)
            var invoked = false
            val outcome = dispatchQuickTouch(
                hit = pickHit(obj),
                liveObj = obj,
                scene = scene,
                label = "Test Vendor",
                rlvaEnabled = true,
                evaluateClickAction = {
                    RlvaClickActionDecision(allowed = false, typedReason = reason)
                },
                canSit = true,
                isSeated = false,
                canUnsit = true,
                onSit = { _, _ ->
                    invoked = true
                    true
                },
                onTouch = {
                    invoked = true
                    true
                },
                onPay = { invoked = true },
                onBuy = { invoked = true },
                onOpenContents = { invoked = true },
                onPlayMedia = {
                    invoked = true
                    "Playing"
                },
                onOpenMedia = {
                    invoked = true
                    "Opening"
                },
            )
            assertFalse("Callback must not run when clickAction=$clickAction is blocked", invoked)
            assertFalse("Haptic must be false when clickAction=$clickAction is blocked", outcome.performHaptic)
            assertEquals(UiText.StringResource(expectedResId), outcome.bannerMessage)
        }
    }

    @Test
    fun clickActionZoomRemainsAllowedEvenWhenEvaluateClickActionReturnsBlocked() {
        val id = UUID(0x600L, 1L)
        val (scene, obj) = sceneWithClickAction(200L, id, ClickAction.ZOOM)
        var zoomed = false
        val outcome = dispatchQuickTouch(
            hit = pickHit(obj),
            liveObj = obj,
            scene = scene,
            label = "Display Board",
            rlvaEnabled = true,
            evaluateClickAction = {
                RlvaClickActionDecision(allowed = false, typedReason = SessionNoticeReason.RlvaInteractRestricted)
            },
            canSit = false,
            isSeated = false,
            canUnsit = false,
            onSit = { _, _ -> false },
            onTouch = { false },
            onZoom = { zoomed = true },
        )
        assertTrue(zoomed)
        assertTrue(outcome.performHaptic)
        assertEquals(UiText.StringResource(WorldToolsR.string.world_screen_banner_focused_on, "Display Board"), outcome.bannerMessage)
    }

    @Test
    fun firstClickMediaBannerHelperRespectsFastPathAndMapsBlockedReasons() {
        var evaluated = false
        assertNull(
            evaluateFirstClickMediaRlvaBanner(rlvaEnabled = false) {
                evaluated = true
                RlvaClickActionDecision(allowed = false, typedReason = SessionNoticeReason.RlvaTouchRestricted)
            },
        )
        assertFalse("Disabled RLVa must not evaluate media click-action gate", evaluated)

        val distanceBanner = evaluateFirstClickMediaRlvaBanner(rlvaEnabled = true) {
            RlvaClickActionDecision(allowed = false, typedReason = SessionNoticeReason.RlvaTouchDistanceExceeded(1.5f))
        }
        assertEquals(UiText.StringResource(WorldToolsR.string.world_screen_banner_touch_blocked_rlva, 1.5f), distanceBanner)

        val interactBanner = evaluateFirstClickMediaRlvaBanner(rlvaEnabled = true) {
            RlvaClickActionDecision(allowed = false, typedReason = SessionNoticeReason.RlvaInteractRestricted)
        }
        assertEquals(UiText.StringResource(UiComponentsR.string.core_notice_rlva_interact_restricted), interactBanner)

        assertNull(
            evaluateFirstClickMediaRlvaBanner(rlvaEnabled = true) {
                RlvaClickActionDecision.ALLOWED
            },
        )
    }
}
