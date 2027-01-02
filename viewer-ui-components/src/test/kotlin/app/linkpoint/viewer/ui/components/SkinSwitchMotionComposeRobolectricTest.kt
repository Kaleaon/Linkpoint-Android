package app.linkpoint.viewer.ui.components

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LocalLinkpointMotion
import app.linkpoint.viewer.theme.MotionProfile
import app.linkpoint.viewer.theme.MotionResolver
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.ResolvedMotionTokens
import app.linkpoint.viewer.theme.SwitchControlStyle
import app.linkpoint.viewer.theme.UiEffectsPolicy
import app.linkpoint.viewer.theme.UiEffectsState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SkinSwitchMotionComposeRobolectricTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun rememberEffectiveLinkpointMotionCombinesLocalMotionReducedMotionAndPowerSuspension() {
        var activePack by mutableStateOf(LayoutPacks.M3_EXPRESSIVE)
        var reduceMotion by mutableStateOf(false)
        var overrideReduced by mutableStateOf(false)
        var effectsState by mutableStateOf<UiEffectsState?>(null)
        var observed: ResolvedMotionTokens? = null

        composeRule.setContent {
            CompositionLocalProvider(LocalReduceMotionPreference provides reduceMotion) {
                LinkpointTheme(
                    palette = Palettes.ALL.first(),
                    layout = activePack,
                    uiEffectsState = effectsState,
                ) {
                    observed = rememberEffectiveLinkpointMotion(reducedMotionOverride = overrideReduced)
                }
            }
        }

        composeRule.waitForIdle()
        assertEquals(MotionProfile.EXPRESSIVE, observed?.effectiveProfile)
        assertTrue(observed?.isExpressiveActive ?: false)
        assertFalse(observed?.isMotionCollapsed ?: true)

        activePack = LayoutPacks.POLISHED
        composeRule.waitForIdle()
        assertEquals(MotionProfile.STANDARD, observed?.effectiveProfile)
        assertFalse(observed?.isExpressiveActive ?: true)
        assertFalse(observed?.isMotionCollapsed ?: true)

        overrideReduced = true
        composeRule.waitForIdle()
        assertTrue(observed?.isMotionCollapsed ?: false)
        assertEquals(0, observed?.toggleSlideDurationMs)

        overrideReduced = false
        reduceMotion = true
        composeRule.waitForIdle()
        assertTrue(observed?.isMotionCollapsed ?: false)

        reduceMotion = false
        effectsState = UiEffectsPolicy.resolve(
            crtPreference = true,
            glassPreference = true,
            appBatterySaver = true,
            motionProfile = MotionProfile.EXPRESSIVE,
        )
        composeRule.waitForIdle()
        assertTrue(observed?.isMotionCollapsed ?: false)
        assertEquals(0, observed?.toggleSlideDurationMs)
    }

    @Test
    fun allTwentySwitchControlStylesToggleAndPreserveTouchTargetsAcrossMotionProfiles() {
        assertEquals(20, SwitchControlStyle.entries.size)
        var checked by mutableStateOf(false)
        var activeStyle by mutableStateOf(SwitchControlStyle.entries.first())
        var activeMotionProfile by mutableStateOf(MotionProfile.EXPRESSIVE)
        var reduceMotion by mutableStateOf(false)
        var powerSuspended by mutableStateOf(false)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.M3_EXPRESSIVE,
            ) {
                val baseLook = LocalLinkpointLook.current
                val motion = MotionResolver.resolve(
                    motionProfile = activeMotionProfile,
                    reducedMotion = reduceMotion,
                    powerOrThermalSuspended = powerSuspended,
                )
                CompositionLocalProvider(
                    LocalReduceMotionPreference provides reduceMotion,
                    LocalLinkpointMotion provides motion,
                    LocalLinkpointLook provides baseLook.copy(
                        controlProfile = baseLook.controlProfile.copy(switchStyle = activeStyle),
                    ),
                ) {
                    ThemedSwitch(
                        checked = checked,
                        onCheckedChange = { checked = it },
                        modifier = Modifier.testTag("skin_switch_motion_probe"),
                    )
                }
            }
        }

        val motionMatrix = listOf(
            Triple(MotionProfile.EXPRESSIVE, false, false),
            Triple(MotionProfile.STANDARD, false, false),
            Triple(MotionProfile.EXPRESSIVE, true, false),
            Triple(MotionProfile.EXPRESSIVE, false, true),
        )

        for (style in SwitchControlStyle.entries) {
            activeStyle = style
            for ((profile, reduced, suspended) in motionMatrix) {
                activeMotionProfile = profile
                reduceMotion = reduced
                powerSuspended = suspended

                checked = false
                composeRule.waitForIdle()
                val offNode = composeRule.onNodeWithTag("skin_switch_motion_probe")
                offNode.assertIsDisplayed()
                offNode.assertIsOff()
                val bounds = offNode.getUnclippedBoundsInRoot()
                assertTrue("$style width ${bounds.width} < 48.dp", bounds.width >= 48.dp)
                assertTrue("$style height ${bounds.height} < 48.dp", bounds.height >= 48.dp)

                checked = true
                composeRule.waitForIdle()
                val onNode = composeRule.onNodeWithTag("skin_switch_motion_probe")
                onNode.assertIsDisplayed()
                onNode.assertIsOn()
            }
        }
    }
}
