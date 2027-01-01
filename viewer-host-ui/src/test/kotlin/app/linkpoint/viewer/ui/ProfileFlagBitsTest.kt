package app.linkpoint.viewer.ui

import app.linkpoint.core.TestTimeoutRule
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class ProfileFlagBitsTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun paymentFlagConstantsMatchOfficialViewerBitPositions() {
        assertEquals(0x04L, ProfileFlagBits.AVATAR_IDENTIFIED)
        assertEquals(0x08L, ProfileFlagBits.AVATAR_TRANSACTED)
    }

    @Test
    fun decodePaymentInfoStatusPrefersTransactedOverIdentified() {
        assertEquals(
            ProfilePaymentInfoStatus.NO_PAYMENT_INFO,
            ProfileFlagBits.decodePaymentInfoStatus(0L),
        )
        assertEquals(
            ProfilePaymentInfoStatus.NO_PAYMENT_INFO,
            ProfileFlagBits.decodePaymentInfoStatus(ProfileFlagBits.ALLOW_PUBLISH or ProfileFlagBits.ONLINE),
        )
        assertEquals(
            ProfilePaymentInfoStatus.PAYMENT_INFO_ON_FILE,
            ProfileFlagBits.decodePaymentInfoStatus(ProfileFlagBits.AVATAR_IDENTIFIED),
        )
        assertEquals(
            ProfilePaymentInfoStatus.PAYMENT_INFO_USED,
            ProfileFlagBits.decodePaymentInfoStatus(ProfileFlagBits.AVATAR_TRANSACTED),
        )
        assertEquals(
            ProfilePaymentInfoStatus.PAYMENT_INFO_USED,
            ProfileFlagBits.decodePaymentInfoStatus(
                ProfileFlagBits.AVATAR_IDENTIFIED or
                    ProfileFlagBits.AVATAR_TRANSACTED or
                    ProfileFlagBits.ALLOW_PUBLISH or
                    ProfileFlagBits.ONLINE,
            ),
        )
    }
}
