package app.linkpoint.viewer.theme

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.linkpoint.core.TestTimeoutRule
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class LookResolverRoundedCapInsetTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun resolveRoundedCapHorizontalInset_computesSemicircularCapClearanceFor48dpAnd58dpHeights() {
        // 999.dp corner radius clamps to H / 2 (24.dp for 48.dp height, 29.dp for 58.dp height).
        assertEquals(24.dp, LookResolver.resolveRoundedCapHorizontalInset(999.dp, 48.dp, 0.dp))
        assertEquals(18.dp, LookResolver.resolveRoundedCapHorizontalInset(999.dp, 48.dp, 1.dp))
        assertEquals(15.dp, LookResolver.resolveRoundedCapHorizontalInset(999.dp, 48.dp, 2.dp))
        assertEquals(11.dp, LookResolver.resolveRoundedCapHorizontalInset(999.dp, 48.dp, 4.dp))
        assertEquals(0.dp, LookResolver.resolveRoundedCapHorizontalInset(999.dp, 48.dp, 24.dp))

        assertEquals(29.dp, LookResolver.resolveRoundedCapHorizontalInset(999.dp, 58.dp, 0.dp))
        assertEquals(19.dp, LookResolver.resolveRoundedCapHorizontalInset(999.dp, 58.dp, 2.dp))
        assertEquals(13.dp, LookResolver.resolveRoundedCapHorizontalInset(999.dp, 58.dp, 5.dp))
        assertEquals(0.dp, LookResolver.resolveRoundedCapHorizontalInset(999.dp, 58.dp, 29.dp))
    }

    @Test
    fun resolveRoundedCapHorizontalInset_computesWorldBadge22dpCapClearance() {
        // 22.dp worldBadgeShape clamps to H / 2 when H < 44.dp and stays at 22.dp when H >= 44.dp.
        assertEquals(4.dp, LookResolver.resolveRoundedCapHorizontalInset(22.dp, 20.dp, 2.dp))
        assertEquals(7.dp, LookResolver.resolveRoundedCapHorizontalInset(22.dp, 26.dp, 2.dp))
        assertEquals(9.dp, LookResolver.resolveRoundedCapHorizontalInset(22.dp, 34.dp, 2.dp))
        assertEquals(9.dp, LookResolver.resolveRoundedCapHorizontalInset(22.dp, 38.dp, 3.dp))
        assertEquals(7.dp, LookResolver.resolveRoundedCapHorizontalInset(22.dp, 50.dp, 6.dp))
        assertEquals(0.dp, LookResolver.resolveRoundedCapHorizontalInset(22.dp, 50.dp, 22.dp))
        assertEquals(0.dp, LookResolver.resolveRoundedCapHorizontalInset(22.dp, 50.dp, 24.dp))
    }

    @Test
    fun resolveRoundedCapHorizontalInset_handlesFlatEdgesInvalidInputsAndMatchesCapsuleHelper() {
        assertEquals(0.dp, LookResolver.resolveRoundedCapHorizontalInset(0.dp, 48.dp, 2.dp))
        assertEquals(0.dp, LookResolver.resolveRoundedCapHorizontalInset((-4).dp, 48.dp, 2.dp))
        assertEquals(0.dp, LookResolver.resolveRoundedCapHorizontalInset(999.dp, 0.dp, 2.dp))
        assertEquals(0.dp, LookResolver.resolveRoundedCapHorizontalInset(999.dp, (-10).dp, 2.dp))
        assertEquals(0.dp, LookResolver.resolveRoundedCapHorizontalInset(Dp.Unspecified, 48.dp, 2.dp))
        assertEquals(0.dp, LookResolver.resolveRoundedCapHorizontalInset(22.dp, Dp.Infinity, 2.dp))
        assertEquals(24.dp, LookResolver.resolveRoundedCapHorizontalInset(999.dp, 48.dp, (-2).dp))
        assertEquals(24.dp, LookResolver.resolveRoundedCapHorizontalInset(999.dp, 48.dp, Dp.Unspecified))

        for (height in listOf(48.dp, 52.dp, 58.dp, 64.dp)) {
            for (vPad in listOf(0.dp, 1.dp, 2.dp, 4.dp, 5.dp, 10.dp)) {
                assertEquals(
                    "Capsule helper must match generalized helper for H=$height v=$vPad",
                    LookResolver.resolveRoundedCapHorizontalInset(999.dp, height, vPad),
                    LookResolver.resolveCapsuleEndcapHorizontalInset(height, vPad),
                )
            }
        }
    }
}
