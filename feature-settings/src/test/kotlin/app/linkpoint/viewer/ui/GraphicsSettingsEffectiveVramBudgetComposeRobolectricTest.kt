package app.linkpoint.viewer.ui

import android.app.ActivityManager
import android.app.Application
import android.content.Context
import android.content.ContextWrapper
import android.content.res.Resources
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.vramBudgetMb
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.PaletteFamily
import app.linkpoint.viewer.theme.Palettes
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
class GraphicsSettingsEffectiveVramBudgetComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private val createdHosts = mutableListOf<ViewerHost>()

    @Before
    fun installResourceBridge() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        ViewerResourceBridge.installNamedProviders(
            stringProvider = { name -> app.resources.getIdentifier(name, "string", app.packageName) },
            pluralProvider = { name -> app.resources.getIdentifier(name, "plurals", app.packageName) },
            drawableProvider = { 0 },
            mipmapProvider = { 0 },
        )
    }

    @Composable
    private fun WithViewerFallbackResources(content: @Composable () -> Unit) {
        val baseContext = LocalContext.current
        val baseResources = baseContext.resources
        val wrappedResources = remember(baseContext, baseResources) {
            @Suppress("DEPRECATION")
            object : Resources(baseResources.assets, baseResources.displayMetrics, baseResources.configuration) {
                override fun getText(id: Int): CharSequence = if (ViewerResourceBridge.isSyntheticFallbackId(id)) {
                    ViewerResourceBridge.resolveStringById(baseContext, id)
                } else {
                    baseResources.getText(id)
                }

                override fun getString(id: Int): String = if (ViewerResourceBridge.isSyntheticFallbackId(id)) {
                    ViewerResourceBridge.resolveStringById(baseContext, id)
                } else {
                    baseResources.getString(id)
                }

                override fun getString(
                    id: Int,
                    vararg formatArgs: Any?,
                ): String = if (ViewerResourceBridge.isSyntheticFallbackId(id)) {
                    ViewerResourceBridge.resolveStringById(
                        baseContext,
                        id,
                        *formatArgs.map { it ?: "" }.toTypedArray(),
                    )
                } else {
                    baseResources.getString(id, *formatArgs)
                }
            }
        }
        val wrappedContext = remember(baseContext, wrappedResources) {
            object : ContextWrapper(baseContext) {
                override fun getResources(): Resources = wrappedResources
            }
        }
        CompositionLocalProvider(
            LocalContext provides wrappedContext,
            content = content,
        )
    }

    @After
    fun tearDown() {
        for (host in createdHosts) {
            host.close()
        }
        createdHosts.clear()
    }

    private fun configureDeviceMemory(
        app: Application,
        totalRamGb: Long,
        isLowRam: Boolean = false,
    ) {
        val am = app.getSystemService(ActivityManager::class.java)
        val shadowAm = Shadows.shadowOf(am)
        shadowAm.setIsLowRamDevice(isLowRam)
        shadowAm.setMemoryInfo(
            ActivityManager.MemoryInfo().apply {
                totalMem = totalRamGb * 1024L * 1024L * 1024L
            },
        )
    }

    private fun createHost(
        tier: DeviceTier,
        totalRamGb: Long,
        isLowRam: Boolean = false,
    ): ViewerHost {
        val app = ApplicationProvider.getApplicationContext<Application>()
        configureDeviceMemory(app = app, totalRamGb = totalRamGb, isLowRam = isLowRam)
        val sp = app.getSharedPreferences("effective_vram_${UUID.randomUUID()}", Context.MODE_PRIVATE)
        val _ = sp.edit().clear().commit()
        val host = ViewerHost(app, Prefs(sp, DeviceTierDefaults.forTier(tier)))
        val _ = createdHosts.add(host)
        runBlocking<Unit> {
            host.renderBackendProbeJob?.join()
        }
        return host
    }

    private fun openHardwareTab(host: ViewerHost) {
        composeRule.setContent {
            WithViewerFallbackResources {
                LinkpointTheme(palette = Palettes.byKey("ink")) {
                    Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                        GraphicsSettingsPanel(host = host, presetGroup = PaletteFamily.ALL)
                    }
                }
            }
        }
        val hardwareTab = composeRule.onNodeWithTag("settings_graphics_tab_hardware")
        val _ = hardwareTab.performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        val _ = hardwareTab.assertIsSelected()
    }

    @Test
    fun graphicsSettingsShowsConstrainedTierBadgeAndEffectiveReadoutWhenCapped() {
        val host = createHost(tier = DeviceTier.CONSTRAINED, totalRamGb = 8L)
        host.setVramBudgetMb(1024)

        assertEquals(1024, host.vramBudgetMb.value)
        assertEquals(1024, host.prefs.vramBudgetMb)
        assertEquals(256, host.effectiveVramBudgetMb.value)
        assertEquals(256, host.maxAllowedVramBudgetMb.value)

        openHardwareTab(host)

        val badge = composeRule.onNodeWithTag("settings_vram_budget_badge")
        val _ = badge.performScrollTo()
        val _ = badge.assertIsDisplayed().assert(hasAnyDescendant(hasText("Constrained tier", substring = true)))
        val _ = composeRule.onNodeWithText("1024 MB (active 256 MB)", substring = true).assertExists()
        val _ = composeRule.onNodeWithText("Capped at 256 MB on constrained devices", substring = true).assertExists()
    }

    @Test
    fun graphicsSettingsShowsHardwareLimitBadgeOn4GbStandardDeviceWhenCapped() {
        val host = createHost(tier = DeviceTier.STANDARD, totalRamGb = 4L)
        host.setVramBudgetMb(1024)

        assertEquals(1024, host.vramBudgetMb.value)
        assertEquals(256, host.effectiveVramBudgetMb.value)
        assertEquals(256, host.maxAllowedVramBudgetMb.value)

        openHardwareTab(host)

        val badge = composeRule.onNodeWithTag("settings_vram_budget_badge")
        val _ = badge.performScrollTo()
        val _ = badge.assertIsDisplayed().assert(hasAnyDescendant(hasText("Hardware limit", substring = true)))
        val _ = composeRule.onNodeWithText("1024 MB (active 256 MB)", substring = true).assertExists()
        val _ = composeRule.onNodeWithText("Capped at 256 MB by device RAM and heap limits", substring = true).assertExists()
    }

    @Test
    fun graphicsSettingsOmitsCapBadgeOnUnrestrictedHighEndDevice() {
        val host = createHost(tier = DeviceTier.STANDARD, totalRamGb = 8L)
        host.setVramBudgetMb(1024)

        assertEquals(1024, host.vramBudgetMb.value)
        assertEquals(1024, host.effectiveVramBudgetMb.value)
        assertEquals(1024, host.maxAllowedVramBudgetMb.value)

        openHardwareTab(host)

        val _ = composeRule.onNodeWithTag("settings_vram_slider").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("settings_vram_budget_badge").assertDoesNotExist()
        val _ = composeRule.onNodeWithText("1024 MB", substring = false).assertIsDisplayed()
    }
}
