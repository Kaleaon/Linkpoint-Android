package app.linkpoint.viewer.ui

import androidx.compose.ui.unit.dp
import app.linkpoint.core.TestTimeoutRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class SafetyPillBudgetsAndHostLockoutGatesTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun appLevelPackRailBudgetResolvers_add52dpPerActiveSafetyPill() {
        val swiss0 = resolveSwissGridRailChromeBudget(baseGap = 4.dp, mergeHeaderIntoRail = true, dividerThickness = 1.dp, activeSafetyPillCount = 0)
        val swiss1 = resolveSwissGridRailChromeBudget(baseGap = 4.dp, mergeHeaderIntoRail = true, dividerThickness = 1.dp, activeSafetyPillCount = 1)
        val swiss2 = resolveSwissGridRailChromeBudget(baseGap = 4.dp, mergeHeaderIntoRail = true, dividerThickness = 1.dp, activeSafetyPillCount = 2)
        assertEquals(52.dp, swiss1.baseHeaderHeight - swiss0.baseHeaderHeight)
        assertEquals(104.dp, swiss2.baseHeaderHeight - swiss0.baseHeaderHeight)
        assertEquals(52.dp, swiss1.minHeaderHeight - swiss0.minHeaderHeight)
        assertEquals(104.dp, swiss2.minHeaderHeight - swiss0.minHeaderHeight)

        val cyber0 = resolveCyberpunkRailChromeBudget(baseGap = 4.dp, mergeHeaderIntoRail = true, dividerThickness = 1.dp, activeSafetyPillCount = 0)
        val cyber1 = resolveCyberpunkRailChromeBudget(baseGap = 4.dp, mergeHeaderIntoRail = true, dividerThickness = 1.dp, activeSafetyPillCount = 1)
        val cyber2 = resolveCyberpunkRailChromeBudget(baseGap = 4.dp, mergeHeaderIntoRail = true, dividerThickness = 1.dp, activeSafetyPillCount = 2)
        assertEquals(48.dp, cyber0.baseHeaderHeight)
        assertEquals(100.dp, cyber1.baseHeaderHeight)
        assertEquals(152.dp, cyber2.baseHeaderHeight)
        assertEquals(100.dp, cyber1.minHeaderHeight)
        assertEquals(152.dp, cyber2.minHeaderHeight)

        val orbital0 = resolveOrbitalRailChromeBudget(baseGap = 4.dp, mergeHeaderIntoRail = true, dividerThickness = 1.dp, activeSafetyPillCount = 0)
        val orbital1 = resolveOrbitalRailChromeBudget(baseGap = 4.dp, mergeHeaderIntoRail = true, dividerThickness = 1.dp, activeSafetyPillCount = 1)
        val orbital2 = resolveOrbitalRailChromeBudget(baseGap = 4.dp, mergeHeaderIntoRail = true, dividerThickness = 1.dp, activeSafetyPillCount = 2)
        assertEquals(52.dp, orbital1.baseHeaderHeight - orbital0.baseHeaderHeight)
        assertEquals(104.dp, orbital2.baseHeaderHeight - orbital0.baseHeaderHeight)
        assertEquals(52.dp, orbital1.minHeaderHeight - orbital0.minHeaderHeight)
        assertEquals(104.dp, orbital2.minHeaderHeight - orbital0.minHeaderHeight)

        val lcars0 = resolveLcarsRailBaseHeaderHeight(mergeHeaderIntoRail = true, activeSafetyPillCount = 0)
        val lcars1 = resolveLcarsRailBaseHeaderHeight(mergeHeaderIntoRail = true, activeSafetyPillCount = 1)
        val lcars2 = resolveLcarsRailBaseHeaderHeight(mergeHeaderIntoRail = true, activeSafetyPillCount = 2)
        assertEquals(52.dp, lcars1 - lcars0)
        assertEquals(104.dp, lcars2 - lcars0)
        assertEquals(0.dp, resolveLcarsRailBaseHeaderHeight(mergeHeaderIntoRail = false, activeSafetyPillCount = 2))

        val ruleBase0 = resolveRuleAndRailBaseHeaderHeight(mergeHeaderIntoRail = true, activeSafetyPillCount = 0)
        val ruleBase1 = resolveRuleAndRailBaseHeaderHeight(mergeHeaderIntoRail = true, activeSafetyPillCount = 1)
        val ruleBase2 = resolveRuleAndRailBaseHeaderHeight(mergeHeaderIntoRail = true, activeSafetyPillCount = 2)
        assertEquals(52.dp, ruleBase1 - ruleBase0)
        assertEquals(104.dp, ruleBase2 - ruleBase0)

        val ruleMin0 = resolveRuleAndRailMinHeaderHeight(mergeHeaderIntoRail = true, activeSafetyPillCount = 0)
        val ruleMin1 = resolveRuleAndRailMinHeaderHeight(mergeHeaderIntoRail = true, activeSafetyPillCount = 1)
        val ruleMin2 = resolveRuleAndRailMinHeaderHeight(mergeHeaderIntoRail = true, activeSafetyPillCount = 2)
        assertEquals(52.dp, ruleMin1 - ruleMin0)
        assertEquals(104.dp, ruleMin2 - ruleMin0)
    }

    @Test
    fun dispatchOpenBalancePill_noOpsWhenGuestHandoffActive() {
        var refreshCount = 0
        var dialogCount = 0
        dispatchOpenBalancePill(
            isGuestHandoffActive = true,
            isConnected = true,
            onRefreshBalance = { refreshCount++ },
            onOpenBalanceDialog = { dialogCount++ },
        )
        assertEquals(0, refreshCount)
        assertEquals(0, dialogCount)

        dispatchOpenBalancePill(
            isGuestHandoffActive = false,
            isConnected = true,
            onRefreshBalance = { refreshCount++ },
            onOpenBalanceDialog = { dialogCount++ },
        )
        assertEquals(1, refreshCount)
        assertEquals(1, dialogCount)
    }

    @Test
    fun headerActionIconsController_openAccountHubNoOpsWhenGuestHandoffActive() {
        var locked = true
        val controller = HeaderActionIconsController(isGuestHandoffActive = { locked })

        controller.openAccountHub()
        assertFalse("openAccountHub must not mutate showAccountHub while Guest Handoff is active", controller.showAccountHub)

        // Sound sheet remains allowed under Guest Handoff Mode.
        controller.openSoundSheet()
        assertTrue(controller.showSoundSheet)

        locked = false
        controller.openAccountHub()
        assertTrue("openAccountHub must open when Guest Handoff is inactive", controller.showAccountHub)
    }
}
