package app.linkpoint.viewer.ui

import android.app.Application
import android.content.Context
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.scene.CameraMode
import app.linkpoint.core.scene.GovernorDegradationPriority
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.world.GraphicsPreset
import app.linkpoint.viewer.world.GraphicsPresetApplyScope
import app.linkpoint.viewer.world.RenderBackendStatus
import app.linkpoint.viewer.world.RenderEngineBackend
import app.linkpoint.viewer.world.ViewerContractStringBridge
import app.linkpoint.viewer.world.ViewerContractStringResourceProvider
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.Locale
import java.util.UUID
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

@RunWith(RobolectricTestRunner::class)
class WorldInlineQualityCycleGovernorPriorityComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Before
    fun installResourceBridge() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        ViewerResourceBridge.install(
            stringProvider = { key ->
                val id = app.resources.getIdentifier(key.name.lowercase(Locale.ROOT), "string", app.packageName)
                if (id != 0) id else FeatureWorldToolsR.string.world_inline_subview_cam_cd
            },
            pluralProvider = { 0 },
            drawableProvider = { 0 },
            mipmapProvider = { 0 },
        )
        ViewerResourceBridge.installNamedProviders(
            stringProvider = { name ->
                val id = app.resources.getIdentifier(name, "string", app.packageName)
                if (id != 0) id else FeatureWorldToolsR.string.world_inline_subview_cam_cd
            },
            pluralProvider = { 0 },
            drawableProvider = { 0 },
            mipmapProvider = { 0 },
        )
        ViewerContractStringBridge.install(
            stringProvider = ViewerContractStringResourceProvider { key ->
                val id = app.resources.getIdentifier(key.name.lowercase(Locale.ROOT), "string", app.packageName)
                if (id != 0) id else FeatureWorldToolsR.string.world_inline_subview_cam_cd
            },
        )
    }

    @Test
    fun inlineGfxQualityCycleUpdatesWorldQualityWhilePreservingGovernorDegradationPriority() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val sp = app.getSharedPreferences(
            "world_inline_quality_cycle_${UUID.randomUUID()}",
            Context.MODE_PRIVATE,
        )
        val _ = sp.edit().clear().commit()
        val prefs = Prefs(sp, DeviceTierDefaults.forTier(DeviceTier.STANDARD))
        val host = ViewerHost(app, prefs)
        try {
            runBlocking<Unit> {
                host.renderBackendProbeJob?.join()
            }
            host.renderBackendStatus.value = RenderBackendStatus(
                requestedBackend = RenderEngineBackend.FILAMENT,
                activeBackend = RenderEngineBackend.FILAMENT,
                detectedGlesMajor = 3,
                detectedGlesMinor = 2,
            )
            host.applyGraphicsPreset(GraphicsPreset.HIGH, scope = GraphicsPresetApplyScope.ALL)
            host.setGovernorDegradationPriority(GovernorDegradationPriority.PROTECT_AVATARS)
            host.subViews.select(ScreenSubViewRegistry.SCREEN_WORLD, "gfx")

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    WorldInlineSubViewOverlayHost(
                        host = host,
                        worldSubView = "gfx",
                        camMode = CameraMode.ORBIT,
                        onSnapFront = {},
                        onSelectOrbit = {},
                        onSelectMouselook = {},
                    )
                }
            }
            composeRule.waitForIdle()

            val qualityNode = composeRule.onNodeWithTag("world_inline_gfx_quality")
            val _ = qualityNode.performClick()
            composeRule.waitForIdle()

            assertEquals(GraphicsPreset.HIGH_ULTRA.drawDistanceMeters, host.drawDistanceMeters.value, 0.5f)
            assertEquals(GovernorDegradationPriority.PROTECT_AVATARS, host.governorDegradationPriority.value)

            composeRule.runOnUiThread {
                host.setGovernorDegradationPriority(GovernorDegradationPriority.PROTECT_WORLD)
            }
            composeRule.waitForIdle()

            val _ = qualityNode.performClick()
            composeRule.waitForIdle()

            assertEquals(GraphicsPreset.ULTRA.drawDistanceMeters, host.drawDistanceMeters.value, 0.5f)
            assertEquals(GovernorDegradationPriority.PROTECT_WORLD, host.governorDegradationPriority.value)
        } finally {
            host.close()
        }
    }
}
