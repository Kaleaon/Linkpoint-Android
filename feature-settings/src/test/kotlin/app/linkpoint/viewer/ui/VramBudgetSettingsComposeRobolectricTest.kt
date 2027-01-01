package app.linkpoint.viewer.ui

import android.app.ActivityManager
import android.app.Application
import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.vramBudgetMb
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
class VramBudgetSettingsComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private val createdHosts = mutableListOf<ViewerHost>()

    @After
    fun tearDown() {
        for (host in createdHosts) {
            host.close()
        }
        createdHosts.clear()
    }

    private fun configureDeviceRamGb(app: Application, ramGb: Long, isLowRam: Boolean = false) {
        val am = app.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val shadowAm = Shadows.shadowOf(am)
        val info = ActivityManager.MemoryInfo().apply {
            totalMem = ramGb * 1024L * 1024L * 1024L
            availMem = totalMem / 2L
        }
        shadowAm.setMemoryInfo(info)
        shadowAm.setIsLowRamDevice(isLowRam)
    }

    private fun createHost(app: Application, tier: DeviceTier, initialVramMb: Int): Pair<ViewerHost, Prefs> {
        val sp = app.getSharedPreferences("vram_settings_test_${UUID.randomUUID()}", Context.MODE_PRIVATE)
        val _ = sp.edit().clear().commit()
        val prefs = Prefs(sp, DeviceTierDefaults.forTier(tier))
        prefs.vramBudgetMb = initialVramMb
        val host = ViewerHost(app, prefs)
        val _ = createdHosts.add(host)
        runBlocking<Unit> {
            host.renderBackendProbeJob?.join()
        }
        return host to prefs
    }

    @Test
    fun constrainedTierDisplaysBadgeAndActiveCapWhilePreservingRawPreference() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        configureDeviceRamGb(app, ramGb = 8L)
        val (host, prefs) = createHost(app, DeviceTier.CONSTRAINED, initialVramMb = 1024)

        assertEquals(1024, prefs.vramBudgetMb)
        assertEquals(1024, host.vramBudgetMb.value)
        assertEquals(256, host.effectiveVramBudgetMb.value)
        assertEquals(256, host.maxAllowedVramBudgetMb.value)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("")) {
                val runtimePolicy = rememberGraphicsRuntimePolicyState(host)
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    GraphicsHardwareTabSection(
                        host = host,
                        runtimePolicy = runtimePolicy,
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("settings_vram_budget_badge")
            .performScrollTo()
            .assertIsDisplayed()
            .assertTextContains("Constrained", substring = true)
        val _ = composeRule.onNodeWithText("1024 MB (active 256 MB)", substring = true)
            .assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Capped at 256 MB on constrained devices", substring = true)
            .assertIsDisplayed()

        // Lowering below the ceiling updates effective budget and clears the active cap badge.
        host.setVramBudgetMb(128)
        composeRule.waitForIdle()
        assertEquals(128, host.vramBudgetMb.value)
        assertEquals(128, host.effectiveVramBudgetMb.value)
        composeRule.onNodeWithTag("settings_vram_budget_badge").assertDoesNotExist()
    }

    @Test
    fun fourGbPhysicalRamDisplaysHardwareLimitBadgeAndActiveCap() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        configureDeviceRamGb(app, ramGb = 4L)
        val (host, prefs) = createHost(app, DeviceTier.STANDARD, initialVramMb = 1024)

        assertEquals(1024, prefs.vramBudgetMb)
        assertEquals(1024, host.vramBudgetMb.value)
        assertEquals(256, host.effectiveVramBudgetMb.value)
        assertEquals(256, host.maxAllowedVramBudgetMb.value)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("")) {
                val runtimePolicy = rememberGraphicsRuntimePolicyState(host)
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    GraphicsHardwareTabSection(
                        host = host,
                        runtimePolicy = runtimePolicy,
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("settings_vram_budget_badge")
            .performScrollTo()
            .assertIsDisplayed()
            .assertTextContains("Hardware", substring = true)
        val _ = composeRule.onNodeWithText("1024 MB (active 256 MB)", substring = true)
            .assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Capped at 256 MB by device RAM and heap limits", substring = true)
            .assertIsDisplayed()
    }

    @Test
    fun unrestrictedHighEndDeviceOmitsCapBadgeAndUpdatesOnLiveTierReclassification() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        configureDeviceRamGb(app, ramGb = 8L)
        val (host, prefs) = createHost(app, DeviceTier.HIGH_END, initialVramMb = 1024)

        assertEquals(1024, host.effectiveVramBudgetMb.value)
        assertEquals(1024, host.maxAllowedVramBudgetMb.value)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("")) {
                val runtimePolicy = rememberGraphicsRuntimePolicyState(host)
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    GraphicsHardwareTabSection(
                        host = host,
                        runtimePolicy = runtimePolicy,
                    )
                }
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("settings_vram_budget_badge").assertDoesNotExist()
        val _ = composeRule.onNodeWithText("1024 MB", substring = false).assertIsDisplayed()

        // Reclassifying to CONSTRAINED reactively clamps effective VRAM without mutating saved preference.
        host.applyRuntimeDeviceTierReclassification(DeviceTier.CONSTRAINED)
        composeRule.waitForIdle()

        assertEquals(1024, prefs.vramBudgetMb)
        assertEquals(1024, host.vramBudgetMb.value)
        assertEquals(256, host.effectiveVramBudgetMb.value)
        assertEquals(256, host.maxAllowedVramBudgetMb.value)

        val _ = composeRule.onNodeWithTag("settings_vram_budget_badge")
            .performScrollTo()
            .assertIsDisplayed()
        val _ = composeRule.onNodeWithText("1024 MB (active 256 MB)", substring = true)
            .assertIsDisplayed()
    }
}
