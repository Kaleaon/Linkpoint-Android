package app.linkpoint.viewer.audio

import app.linkpoint.core.model.PaymentDirection
import app.linkpoint.core.model.PaymentNotice
import app.linkpoint.core.model.PaymentStatus
import app.linkpoint.viewer.AlertEventClassifier
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class UiSoundPerEventSettingsTest {

    @Test
    fun perEventMuteOverridesSingleEventWhileCategoryMuteOverridesAllChildren() {
        val offlineMuted = AudioSettings().withEffectMuted(UiSoundEffect.FRIEND_OFFLINE, true)
        assertTrue(offlineMuted.isEffectEnabled(UiSoundEffect.FRIEND_ONLINE))
        assertFalse(offlineMuted.isEffectEnabled(UiSoundEffect.FRIEND_OFFLINE))
        assertTrue(offlineMuted.effectiveEffectVolume(UiSoundEffect.FRIEND_ONLINE) > 0f)
        assertEquals(0f, offlineMuted.effectiveEffectVolume(UiSoundEffect.FRIEND_OFFLINE), 0.0001f)

        val categoryMuted = offlineMuted.withCategoryEnabled(UiSoundCategory.WORLD_EVENTS, false)
        assertFalse(categoryMuted.isEffectEnabled(UiSoundEffect.FRIEND_ONLINE))
        assertFalse(categoryMuted.isEffectEnabled(UiSoundEffect.FRIEND_OFFLINE))
        assertEquals(0f, categoryMuted.effectiveEffectVolume(UiSoundEffect.FRIEND_ONLINE), 0.0001f)

        val masterUiOff = AudioSettings(uiSoundsOn = false)
        assertFalse(masterUiOff.isEffectEnabled(UiSoundEffect.IM_RECEIVED))
        assertEquals(0f, masterUiOff.effectiveEffectVolume(UiSoundEffect.IM_RECEIVED), 0.0001f)
    }

    @Test
    fun uiSoundPolicyRespectsPerEventMuteAndAllowsSiblingEvents() {
        var now = 10_000L
        val policy = UiSoundPolicy(clockMs = { now })
        val settings = AudioSettings().withEffectMuted(UiSoundEffect.FRIEND_OFFLINE, true)

        assertTrue(policy.shouldPlay(UiSoundEffect.FRIEND_ONLINE, settings))
        now += 5_000L
        assertFalse(policy.shouldPlay(UiSoundEffect.FRIEND_OFFLINE, settings))
    }

    @Test
    fun uuidValidatorAcceptsValidUuidAndRejectsMalformedAndSentinels() {
        val valid = UUID.fromString("12345678-1234-4123-8123-123456789abc")
        assertEquals(
            UiSoundUuidValidationResult.Valid(valid),
            UiSoundUuidValidator.validateInput("  12345678-1234-4123-8123-123456789ABC  "),
        )
        assertEquals(UiSoundUuidValidationResult.Empty, UiSoundUuidValidator.validateInput("   "))
        assertTrue(UiSoundUuidValidator.validateInput("not-a-uuid") is UiSoundUuidValidationResult.InvalidFormat)
        assertTrue(
            UiSoundUuidValidator.validateInput("00000000-0000-0000-0000-000000000000")
                is UiSoundUuidValidationResult.SentinelUuid,
        )
        assertTrue(
            UiSoundUuidValidator.validateInput("5748decc-f629-461c-9a36-a35a221fe21f")
                is UiSoundUuidValidationResult.SentinelUuid,
        )
        assertTrue(
            UiSoundUuidValidator.validateInput("38b86f85-2575-52a9-a531-23108d8da837")
                is UiSoundUuidValidationResult.SentinelUuid,
        )
        assertTrue(
            UiSoundUuidValidator.validateInput("c228d1cf-4b5d-4ba8-84f4-899a0796aa97")
                is UiSoundUuidValidationResult.SentinelUuid,
        )
    }

    @Test
    fun classifyPaymentNoticeRespectsThresholdAndSplitsIncreaseAndDecrease() {
        val payerId = UUID.randomUUID()
        // Default threshold is L$10: L$1..L$9 suppressed
        for (smallAmount in listOf(1, 5, 9)) {
            assertNull(
                "Expected L$$smallAmount incoming payment to be suppressed below default L$10 threshold",
                AlertEventClassifier.classifyPaymentNotice(
                    PaymentNotice(
                        id = smallAmount.toLong(),
                        direction = PaymentDirection.INCOMING,
                        status = PaymentStatus.RECEIVED,
                        targetId = payerId,
                        targetName = "Alice",
                        isResident = true,
                        amount = smallAmount,
                        timestampMs = 1_000L,
                    ),
                ),
            )
            assertNull(
                "Expected L$$smallAmount outgoing payment to be suppressed below default L$10 threshold",
                AlertEventClassifier.classifyPaymentNotice(
                    PaymentNotice(
                        id = 100L + smallAmount,
                        direction = PaymentDirection.OUTGOING,
                        status = PaymentStatus.CONFIRMED,
                        targetId = payerId,
                        targetName = "Vendor",
                        isResident = false,
                        amount = smallAmount,
                        timestampMs = 2_000L,
                    ),
                ),
            )
        }

        // L$10 meets threshold: incoming -> MONEY_INCREASE, outgoing -> MONEY_DECREASE
        val incoming = AlertEventClassifier.classifyPaymentNotice(
            PaymentNotice(
                id = 10L,
                direction = PaymentDirection.INCOMING,
                status = PaymentStatus.RECEIVED,
                targetId = payerId,
                targetName = "Alice",
                isResident = true,
                amount = 10,
                timestampMs = 3_000L,
            ),
        )
        assertNotNull(incoming)
        assertEquals(UiSoundEffect.MONEY_INCREASE, incoming?.soundEffect)

        val outgoing = AlertEventClassifier.classifyPaymentNotice(
            PaymentNotice(
                id = 11L,
                direction = PaymentDirection.OUTGOING,
                status = PaymentStatus.CONFIRMED,
                targetId = payerId,
                targetName = "Vendor",
                isResident = false,
                amount = 10,
                timestampMs = 4_000L,
            ),
        )
        assertNotNull(outgoing)
        assertEquals(UiSoundEffect.MONEY_DECREASE, outgoing?.soundEffect)

        // Threshold 0 allows L$1 payments
        val tinyAllowed = AlertEventClassifier.classifyPaymentNotice(
            PaymentNotice(
                id = 12L,
                direction = PaymentDirection.INCOMING,
                status = PaymentStatus.RECEIVED,
                targetId = payerId,
                targetName = "Alice",
                isResident = true,
                amount = 1,
                timestampMs = 5_000L,
            ),
            moneyChangeThreshold = 0,
        )
        assertNotNull(tinyAllowed)
        assertEquals(UiSoundEffect.MONEY_INCREASE, tinyAllowed?.soundEffect)
    }
}
