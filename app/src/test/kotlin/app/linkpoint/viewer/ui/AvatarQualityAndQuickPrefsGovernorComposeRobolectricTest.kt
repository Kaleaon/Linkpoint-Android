package app.linkpoint.viewer.ui

import android.app.Application
import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.diagnostics.ThermalGovernorTelemetry
import app.linkpoint.core.scene.GovernorDegradationPriority
import app.linkpoint.core.scene.RenderTierPolicy
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.QuickPrefsLayoutSettings
import app.linkpoint.viewer.data.QuickPrefsPinnedControl
import app.linkpoint.viewer.resetQuickPrefsLayoutSettings
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.PaletteFamily
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.updateQuickPrefsLayoutSettings
import app.linkpoint.viewer.world.AvatarPbrMaterialsMode
import app.linkpoint.viewer.world.FilamentBackendApi
import app.linkpoint.viewer.world.RenderBackendStatus
import app.linkpoint.viewer.world.RenderEngineBackend
import app.linkpoint.viewer.world.RenderSettingBounds
import app.linkpoint.viewer.world.VulkanCapabilityInfo
import app.linkpoint.viewer.world.WorldRenderOptimization
import app.linkpoint.viewer.world.WorldStats
import app.linkpoint.viewer.world.shared.AdaptiveFrameGovernor
import app.linkpoint.viewer.world.shared.SharedAvatarQualityPolicy
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class AvatarQualityAndQuickPrefsGovernorComposeRobolectricTest {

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

    private fun createHost(
        prefsName: String,
        tier: DeviceTier = DeviceTier.STANDARD,
    ): ViewerHost {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val sp = app.getSharedPreferences(prefsName, Context.MODE_PRIVATE)
        val _ = sp.edit().clear().commit()
        val host = ViewerHost(app, Prefs(sp, DeviceTierDefaults.forTier(tier)))
        val _ = createdHosts.add(host)
        runBlocking<Unit> {
            host.renderBackendProbeJob?.join()
        }
        host.renderBackendStatus.value = RenderBackendStatus(
            requestedBackend = RenderEngineBackend.FILAMENT,
            activeBackend = RenderEngineBackend.FILAMENT,
            detectedGlesMajor = 3,
            detectedGlesMinor = 2,
        )
        host.setBatterySaverEnabled(false)
        return host
    }

    private fun statsWithTier(tier: String): WorldStats = WorldStats(
        thermalGovernor = ThermalGovernorTelemetry(
            budgetTier = tier,
            emaFrameTimeMs = 18.5f,
            targetFrameTimeMs = 16.67f,
            thermalPressure = "NONE",
            thermalHeadroom = null,
            thermalHeadroomTier = "NORMAL",
            effectiveBatterySaver = false,
            androidGameMode = "STANDARD",
            preferPowerEfficiency = false,
            gpuOverloaded = false,
        ),
    )

    @Test
    fun avatarQualityBudgetControlsRendersGovernorBadgesReadoutsAndDrawDistanceCeiling() {
        val tierPolicy = RenderTierPolicy.forTier(DeviceTier.STANDARD)
        var currentTier by mutableStateOf(AdaptiveFrameGovernor.BudgetTier.BALANCED)
        val userWorldDraw = 160f
        val userAvatarDraw = 256f
        val userAvatarLod = 2.0f
        val userAttachments = 32

        composeRule.setContent {
            val budget = AdaptiveFrameGovernor.previewBudgetSnapshot(
                tier = currentTier,
                deviceTier = DeviceTier.STANDARD,
                degradationPriority = GovernorDegradationPriority.BALANCED,
            )
            val effectiveWorldDraw = WorldRenderOptimization.resolveEffectiveDrawDistanceMeters(
                userDrawDistanceMeters = userWorldDraw,
                drawDistanceScale = budget.drawDistanceScale,
            )
            val resolution = SharedAvatarQualityPolicy.resolve(
                tierPolicy = tierPolicy,
                budget = budget,
                worldLodFactor = 1.5f,
                userAvatarLodFactor = userAvatarLod,
                worldPbrMaterialsEnabled = true,
                userAvatarPbrMaterialsMode = AvatarPbrMaterialsMode.FULL,
                worldDrawDistanceMeters = userWorldDraw,
                userAvatarDrawDistanceMeters = userAvatarDraw,
                userMaxAttachmentsPerAvatar = userAttachments,
            )
            val badgeLabel = when (currentTier) {
                AdaptiveFrameGovernor.BudgetTier.BALANCED -> "Governor: Balanced"
                AdaptiveFrameGovernor.BudgetTier.CONSERVE -> "Governor: Conserve"
                AdaptiveFrameGovernor.BudgetTier.FULL -> null
            }
            LinkpointTheme(palette = Palettes.byKey("ink")) {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    AvatarQualityBudgetControls(
                        avatarLodFactor = userAvatarLod,
                        onAvatarLodFactorChange = {},
                        avatarPbrMaterialsMode = AvatarPbrMaterialsMode.FULL,
                        onAvatarPbrMaterialsModeChange = {},
                        avatarDrawDistanceMeters = userAvatarDraw,
                        onAvatarDrawDistanceMetersChange = {},
                        maxAttachmentsPerAvatar = userAttachments,
                        onMaxAttachmentsPerAvatarChange = {},
                        safetyCeilingActive = currentTier != AdaptiveFrameGovernor.BudgetTier.FULL,
                        testTagPrefix = "test",
                        avatarQuality = resolution,
                        requestedAvatarLodFactor = userAvatarLod,
                        effectiveWorldDrawDistanceMeters = effectiveWorldDraw,
                        worldDrawDistanceScaledDown = effectiveWorldDraw < userWorldDraw - 0.5f,
                        governorBadgeLabel = badgeLabel,
                    )
                }
            }
        }
        composeRule.waitForIdle()

        // Under BALANCED: LOD and Draw Distance show Governor: Balanced badges and active readouts.
        val lodBadge = composeRule.onNodeWithTag("test_avatar_lod_governor_badge")
        val _ = lodBadge.performScrollTo()
        val _ = lodBadge.assertTextContains("Governor: Balanced", substring = true)
        val _ = composeRule.onNodeWithText("2.00x (active 1.68x)", substring = true).assertExists()

        val drawBadge = composeRule.onNodeWithTag("test_avatar_draw_distance_governor_badge")
        val _ = drawBadge.performScrollTo()
        val _ = drawBadge.assertTextContains("Governor: Balanced", substring = true)
        val _ = composeRule.onNodeWithText("256.0 m (active 128.0 m)", substring = true).assertExists()
        val _ = composeRule.onNodeWithText("capping the active remote avatar distance", substring = true)
            .performScrollTo()
            .assertExists()

        // Under CONSERVE: PBR Materials and Max Attachments also clamp and show Governor: Conserve badges.
        composeRule.runOnUiThread {
            currentTier = AdaptiveFrameGovernor.BudgetTier.CONSERVE
        }
        composeRule.waitForIdle()

        val _ = lodBadge.performScrollTo().assertTextContains("Governor: Conserve", substring = true)
        val pbrBadge = composeRule.onNodeWithTag("test_avatar_pbr_mode_governor_badge")
        val _ = pbrBadge.performScrollTo().assertTextContains("Governor: Conserve", substring = true)
        val _ = composeRule.onNodeWithTag("test_avatar_pbr_mode_effective_value")
            .performScrollTo()
            .assertTextContains("Base Color", substring = true)
        val _ = drawBadge.performScrollTo().assertTextContains("Governor: Conserve", substring = true)
        val attachBadge = composeRule.onNodeWithTag("test_max_attachments_per_avatar_governor_badge")
        val _ = attachBadge.performScrollTo().assertTextContains("Governor: Conserve", substring = true)
    }

    @Test
    fun graphicsSettingsSectionShowsAvatarCeilingSummariesAndBadgesWhenOnlyGovernorIsActive() {
        val host = createHost("graphics_avatar_governor_caps", DeviceTier.STANDARD)
        host.setDrawDistanceMeters(160f)
        host.setAvatarLodFactor(2.0f)
        host.setAvatarPbrMaterialsMode(AvatarPbrMaterialsMode.FULL)
        host.setAvatarDrawDistanceMeters(256f)
        host.setMaxAttachmentsPerAvatar(32)
        host.latestWorldStats.value = statsWithTier("CONSERVE")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink")) {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    GraphicsSettingsPanel(host = host, presetGroup = PaletteFamily.ALL)
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithText("Custom Graphics Settings").performScrollTo()
        val _ = composeRule.onNodeWithTag("settings_graphics_tab_mesh_avatars").performScrollTo().performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("settings_avatar_lod_governor_badge")
            .performScrollTo()
            .assertTextContains("Governor: Conserve", substring = true)
        val _ = composeRule.onNodeWithText("capping active avatar mesh detail", substring = true)
            .performScrollTo()
            .assertExists()

        val _ = composeRule.onNodeWithTag("settings_avatar_pbr_mode_governor_badge")
            .performScrollTo()
            .assertTextContains("Governor: Conserve", substring = true)
        val _ = composeRule.onNodeWithText("disabling secondary PBR maps on avatars", substring = true)
            .performScrollTo()
            .assertExists()

        val _ = composeRule.onNodeWithTag("settings_avatar_draw_distance_governor_badge")
            .performScrollTo()
            .assertTextContains("Governor: Conserve", substring = true)
        val _ = composeRule.onNodeWithText("capping the active remote avatar distance", substring = true)
            .performScrollTo()
            .assertExists()

        val _ = composeRule.onNodeWithTag("settings_max_attachments_per_avatar_governor_badge")
            .performScrollTo()
            .assertTextContains("Governor: Conserve", substring = true)
        val _ = composeRule.onNodeWithText("clamping the per-avatar attachment cap", substring = true)
            .performScrollTo()
            .assertExists()

        // Persisted user preferences remain untouched.
        assertEquals(2.0f, host.avatarLodFactor.value, 1e-3f)
        assertEquals(AvatarPbrMaterialsMode.FULL, host.avatarPbrMaterialsMode.value)
        assertEquals(256f, host.avatarDrawDistanceMeters.value, 1e-3f)
        assertEquals(32, host.maxAttachmentsPerAvatar.value)
    }

    @Test
    fun avatarRenderSettingsScreenShowsAvatarCeilingSummariesAndBadgesWhenOnlyGovernorIsActive() {
        val host = createHost("avatar_render_governor_caps", DeviceTier.STANDARD)
        host.setDrawDistanceMeters(160f)
        host.setAvatarLodFactor(2.0f)
        host.setAvatarPbrMaterialsMode(AvatarPbrMaterialsMode.FULL)
        host.setAvatarDrawDistanceMeters(256f)
        host.setMaxAttachmentsPerAvatar(32)
        host.latestWorldStats.value = statsWithTier("CONSERVE")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("cyber_noir")) {
                AvatarRenderSettingsScreen(host = host)
            }
        }
        composeRule.waitForIdle()

        val list = composeRule.onNodeWithTag("avatar_render_list")
        val _ = list.performScrollToNode(hasTestTag("avatar_render_avatar_lod_governor_badge"))
        val _ = composeRule.onNodeWithTag("avatar_render_avatar_lod_governor_badge")
            .assertTextContains("Governor: Conserve", substring = true)

        val _ = list.performScrollToNode(hasTestTag("avatar_render_avatar_pbr_mode_governor_badge"))
        val _ = composeRule.onNodeWithTag("avatar_render_avatar_pbr_mode_governor_badge")
            .assertTextContains("Governor: Conserve", substring = true)

        val _ = list.performScrollToNode(hasTestTag("avatar_render_avatar_draw_distance_governor_badge"))
        val _ = composeRule.onNodeWithTag("avatar_render_avatar_draw_distance_governor_badge")
            .assertTextContains("Governor: Conserve", substring = true)

        val _ = list.performScrollToNode(hasTestTag("avatar_render_max_attachments_per_avatar_governor_badge"))
        val _ = composeRule.onNodeWithTag("avatar_render_max_attachments_per_avatar_governor_badge")
            .assertTextContains("Governor: Conserve", substring = true)

        // Returning to FULL clears governor badges without mutating preferences.
        composeRule.runOnUiThread {
            host.latestWorldStats.value = statsWithTier("FULL")
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("avatar_render_avatar_lod_governor_badge").assertDoesNotExist()
        composeRule.onNodeWithTag("avatar_render_avatar_pbr_mode_governor_badge").assertDoesNotExist()
        composeRule.onNodeWithTag("avatar_render_avatar_draw_distance_governor_badge").assertDoesNotExist()
        composeRule.onNodeWithTag("avatar_render_max_attachments_per_avatar_governor_badge").assertDoesNotExist()
        assertEquals(2.0f, host.avatarLodFactor.value, 1e-3f)
        assertEquals(32, host.maxAttachmentsPerAvatar.value)
    }

    @Test
    fun quickPrefsDrawerAndPinnedCatalogSlidersShowBalancedAndConserveGovernorBadges() {
        val host = createHost("quick_prefs_governor_badges", DeviceTier.STANDARD)
        host.resetQuickPrefsLayoutSettings()
        host.setGovernorDegradationPriority(GovernorDegradationPriority.BALANCED)
        host.setDrawDistanceMeters(160f)
        host.setMaxAvatarComplexity(200_000)
        host.setMaxNonImpostorAvatars(25)
        host.setLodFactor(2.0f)
        host.setMaxDrawnObjects(800)
        host.updateQuickPrefsLayoutSettings {
            QuickPrefsLayoutSettings(
                pinnedControls = listOf(
                    QuickPrefsPinnedControl(id = "pin_draw_dist", prefKey = "draw_distance_meters"),
                    QuickPrefsPinnedControl(id = "pin_max_comp", prefKey = "max_avatar_complexity"),
                    QuickPrefsPinnedControl(id = "pin_max_non_imp", prefKey = "max_non_impostor_avatars"),
                    QuickPrefsPinnedControl(id = "pin_lod", prefKey = "mesh_lod_factor"),
                    QuickPrefsPinnedControl(id = "pin_max_obj", prefKey = "max_drawn_objects"),
                ),
            )
        }
        host.latestWorldStats.value = statsWithTier("FULL")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink")) {
                QuickPrefsDrawer(
                    host = host,
                    onClose = {},
                )
            }
        }
        composeRule.waitForIdle()

        // FULL tier shows no governor badges.
        composeRule.onNodeWithTag("quick_prefs_draw_distance_governor_badge").assertDoesNotExist()
        composeRule.onNodeWithTag("quick_prefs_pinned_draw_distance_meters_governor_badge").assertDoesNotExist()

        // BALANCED tier shows Governor: Balanced on built-in Draw Distance and pinned sliders.
        composeRule.runOnUiThread {
            host.latestWorldStats.value = statsWithTier("BALANCED")
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("quick_prefs_pinned_draw_distance_meters_governor_badge")
            .performScrollTo()
            .assertTextContains("Governor: Balanced", substring = true)
        val _ = composeRule.onNodeWithTag("quick_prefs_pinned_mesh_lod_factor_governor_badge")
            .performScrollTo()
            .assertTextContains("Governor: Balanced", substring = true)
        val _ = composeRule.onNodeWithTag("quick_prefs_pinned_max_drawn_objects_governor_badge")
            .performScrollTo()
            .assertTextContains("Governor: Balanced", substring = true)
        val _ = composeRule.onNodeWithTag("quick_prefs_draw_distance_governor_badge")
            .performScrollTo()
            .assertTextContains("Governor: Balanced", substring = true)

        // Expand Graphics Advanced accordion and step into CONSERVE.
        val _ = composeRule.onNodeWithTag("quick_prefs_accordion_graphics_advanced")
            .performScrollTo()
            .performClick()
        composeRule.runOnUiThread {
            host.latestWorldStats.value = statsWithTier("CONSERVE")
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("quick_prefs_pinned_draw_distance_meters_governor_badge")
            .performScrollTo()
            .assertTextContains("Governor: Conserve", substring = true)
        val _ = composeRule.onNodeWithTag("quick_prefs_pinned_max_avatar_complexity_governor_badge")
            .performScrollTo()
            .assertTextContains("Governor: Conserve", substring = true)
        val _ = composeRule.onNodeWithTag("quick_prefs_pinned_max_non_impostor_avatars_governor_badge")
            .performScrollTo()
            .assertTextContains("Governor: Conserve", substring = true)
        val _ = composeRule.onNodeWithTag("quick_prefs_draw_distance_governor_badge")
            .performScrollTo()
            .assertTextContains("Governor: Conserve", substring = true)
        val _ = composeRule.onNodeWithTag("quick_prefs_max_complexity_governor_badge")
            .performScrollTo()
            .assertTextContains("Governor: Conserve", substring = true)

        // Stored preferences remain untouched.
        assertEquals(160f, host.drawDistanceMeters.value, 1e-3f)
        assertEquals(200_000, host.maxAvatarComplexity.value)
        assertEquals(25, host.maxNonImpostorAvatars.value)
        assertEquals(2.0f, host.lodFactor.value, 1e-3f)
        assertEquals(800, host.maxDrawnObjects.value)
    }

    @Test
    fun pinnedAvatarQualityControlsShowGovernorSafetyCeilingAndVulkanStates() {
        val host = createHost("quick_prefs_pinned_avatar_quality_states", DeviceTier.STANDARD)
        host.resetQuickPrefsLayoutSettings()
        host.setGovernorDegradationPriority(GovernorDegradationPriority.BALANCED)
        host.setDrawDistanceMeters(160f)
        host.setLodFactor(1.5f)
        host.setAvatarLodFactor(2.0f)
        host.setAvatarPbrMaterialsMode(AvatarPbrMaterialsMode.FULL)
        host.setAvatarDrawDistanceMeters(256f)
        host.setMaxAttachmentsPerAvatar(32)
        host.updateQuickPrefsLayoutSettings {
            QuickPrefsLayoutSettings(
                pinnedControls = listOf(
                    QuickPrefsPinnedControl(id = "pin_avatar_lod", prefKey = "avatar_lod_factor"),
                    QuickPrefsPinnedControl(id = "pin_avatar_pbr", prefKey = "avatar_pbr_materials_mode"),
                    QuickPrefsPinnedControl(id = "pin_avatar_draw", prefKey = "avatar_draw_distance_meters"),
                    QuickPrefsPinnedControl(id = "pin_max_attach", prefKey = "max_attachments_per_avatar"),
                ),
            )
        }
        host.latestWorldStats.value = statsWithTier("FULL")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink")) {
                QuickPrefsDrawer(
                    host = host,
                    onClose = {},
                )
            }
        }
        composeRule.waitForIdle()

        // Under FULL: no governor badges, but avatar draw distance still reflects world draw distance cap.
        composeRule.onNodeWithTag("quick_prefs_pinned_avatar_lod_factor_governor_badge").assertDoesNotExist()
        composeRule.onNodeWithTag("quick_prefs_pinned_avatar_pbr_materials_mode_governor_badge").assertDoesNotExist()
        composeRule.onNodeWithTag("quick_prefs_pinned_avatar_draw_distance_meters_governor_badge").assertDoesNotExist()
        composeRule.onNodeWithTag("quick_prefs_pinned_max_attachments_per_avatar_governor_badge").assertDoesNotExist()
        val _ = composeRule.onNodeWithText("256 m (active 160 m)", substring = true)
            .performScrollTo()
            .assertExists()
        val _ = composeRule.onNodeWithText("capping the active remote avatar distance", substring = true)
            .performScrollTo()
            .assertExists()
        val _ = composeRule.onNodeWithTag("quick_prefs_pinned_avatar_pbr_materials_mode_full")
            .performScrollTo()
            .assertIsEnabled()

        // Under BALANCED: avatar LOD and avatar draw distance show Governor: Balanced badges.
        composeRule.runOnUiThread {
            host.latestWorldStats.value = statsWithTier("BALANCED")
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("quick_prefs_pinned_avatar_lod_factor_governor_badge")
            .performScrollTo()
            .assertTextContains("Governor: Balanced", substring = true)
        val _ = composeRule.onNodeWithText("2.00x (active 1.68x)", substring = true)
            .performScrollTo()
            .assertExists()
        val _ = composeRule.onNodeWithTag("quick_prefs_pinned_avatar_draw_distance_meters_governor_badge")
            .performScrollTo()
            .assertTextContains("Governor: Balanced", substring = true)
        val _ = composeRule.onNodeWithText("256 m (active 128 m)", substring = true)
            .performScrollTo()
            .assertExists()

        // Under CONSERVE: all four pinned avatar controls show Governor: Conserve badges and effective summaries.
        composeRule.runOnUiThread {
            host.latestWorldStats.value = statsWithTier("CONSERVE")
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("quick_prefs_pinned_avatar_lod_factor_governor_badge")
            .performScrollTo()
            .assertTextContains("Governor: Conserve", substring = true)
        val _ = composeRule.onNodeWithTag("quick_prefs_pinned_avatar_pbr_materials_mode_governor_badge")
            .performScrollTo()
            .assertTextContains("Governor: Conserve", substring = true)
        val _ = composeRule.onNodeWithText("Full PBR (active Base Color)", substring = true)
            .performScrollTo()
            .assertExists()
        val _ = composeRule.onNodeWithText("disabling secondary PBR maps on avatars", substring = true)
            .performScrollTo()
            .assertExists()
        val _ = composeRule.onNodeWithTag("quick_prefs_pinned_avatar_draw_distance_meters_governor_badge")
            .performScrollTo()
            .assertTextContains("Governor: Conserve", substring = true)
        val _ = composeRule.onNodeWithTag("quick_prefs_pinned_max_attachments_per_avatar_governor_badge")
            .performScrollTo()
            .assertTextContains("Governor: Conserve", substring = true)
        val _ = composeRule.onNodeWithText("clamping the per-avatar attachment cap", substring = true)
            .performScrollTo()
            .assertExists()

        // Under FULL + Battery Saver safety ceiling: caps show Battery Saver badges and summaries.
        composeRule.runOnUiThread {
            host.latestWorldStats.value = statsWithTier("FULL")
            host.setBatterySaverEnabled(true)
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("quick_prefs_pinned_avatar_lod_factor_governor_badge")
            .performScrollTo()
            .assertTextContains("Battery Saver", substring = true)
        val _ = composeRule.onNodeWithTag("quick_prefs_pinned_avatar_pbr_materials_mode_governor_badge")
            .performScrollTo()
            .assertTextContains("Battery Saver", substring = true)
        val _ = composeRule.onNodeWithTag("quick_prefs_pinned_max_attachments_per_avatar_governor_badge")
            .performScrollTo()
            .assertTextContains("Battery Saver", substring = true)
        val _ = composeRule.onNodeWithText("disabling secondary PBR maps on avatars", substring = true)
            .performScrollTo()
            .assertExists()
        val _ = composeRule.onNodeWithText("clamping the per-avatar attachment cap", substring = true)
            .performScrollTo()
            .assertExists()

        // Under Vulkan < 1.2: avatar PBR choice is disabled with Vulkan badge and summary.
        composeRule.runOnUiThread {
            host.setBatterySaverEnabled(false)
            host.renderBackendStatus.value = host.renderBackendStatus.value.copy(
                activeFilamentApi = FilamentBackendApi.VULKAN,
                vulkanCapability = VulkanCapabilityInfo(
                    supported = true,
                    major = 1,
                    minor = 1,
                    patch = 2,
                    hardwareLevel = 1,
                    sdkInt = 33,
                ),
            )
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("quick_prefs_pinned_avatar_pbr_materials_mode_governor_badge")
            .performScrollTo()
            .assertTextContains("Vulkan < 1.2", substring = true)
        val _ = composeRule.onNodeWithTag("quick_prefs_pinned_avatar_pbr_materials_mode_full")
            .performScrollTo()
            .assertIsNotEnabled()
        val _ = composeRule.onNodeWithText("Auto-disabled on Vulkan drivers below 1.2", substring = true)
            .performScrollTo()
            .assertExists()

        // Stored preferences remain untouched across all runtime policy transitions.
        assertEquals(2.0f, host.avatarLodFactor.value, 1e-3f)
        assertEquals(AvatarPbrMaterialsMode.FULL, host.avatarPbrMaterialsMode.value)
        assertEquals(256f, host.avatarDrawDistanceMeters.value, 1e-3f)
        assertEquals(32, host.maxAttachmentsPerAvatar.value)
    }

    @Test
    fun pinnedAvatarSentinelPreferencesStayUntouchedUnderConserveCaps() {
        val host = createHost("quick_prefs_pinned_avatar_sentinels", DeviceTier.STANDARD)
        host.resetQuickPrefsLayoutSettings()
        host.setDrawDistanceMeters(160f)
        host.setLodFactor(2.0f)
        host.setMaxNonImpostorAvatars(RenderSettingBounds.MAX_NON_IMPOSTOR_AVATARS_AUTO)
        host.setAvatarLodFactor(RenderSettingBounds.AVATAR_LOD_FACTOR_MATCH_WORLD)
        host.setAvatarDrawDistanceMeters(RenderSettingBounds.AVATAR_DRAW_DISTANCE_MATCH_WORLD)
        host.setMaxAttachmentsPerAvatar(RenderSettingBounds.MAX_ATTACHMENTS_PER_AVATAR_UNLIMITED)
        host.updateQuickPrefsLayoutSettings {
            QuickPrefsLayoutSettings(
                pinnedControls = listOf(
                    QuickPrefsPinnedControl(id = "pin_max_non_imp", prefKey = "max_non_impostor_avatars"),
                    QuickPrefsPinnedControl(id = "pin_avatar_lod", prefKey = "avatar_lod_factor"),
                    QuickPrefsPinnedControl(id = "pin_avatar_draw", prefKey = "avatar_draw_distance_meters"),
                    QuickPrefsPinnedControl(id = "pin_max_attach", prefKey = "max_attachments_per_avatar"),
                ),
            )
        }
        host.latestWorldStats.value = statsWithTier("CONSERVE")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink")) {
                QuickPrefsDrawer(
                    host = host,
                    onClose = {},
                )
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("quick_prefs_pinned_max_non_impostor_avatars_governor_badge")
            .performScrollTo()
            .assertTextContains("Governor: Conserve", substring = true)
        val _ = composeRule.onNodeWithTag("quick_prefs_pinned_avatar_lod_factor_governor_badge")
            .performScrollTo()
            .assertTextContains("Governor: Conserve", substring = true)
        val _ = composeRule.onNodeWithTag("quick_prefs_pinned_avatar_draw_distance_meters_governor_badge")
            .performScrollTo()
            .assertTextContains("Governor: Conserve", substring = true)
        val _ = composeRule.onNodeWithTag("quick_prefs_pinned_max_attachments_per_avatar_governor_badge")
            .performScrollTo()
            .assertTextContains("Governor: Conserve", substring = true)

        assertEquals(RenderSettingBounds.MAX_NON_IMPOSTOR_AVATARS_AUTO, host.maxNonImpostorAvatars.value)
        assertEquals(RenderSettingBounds.AVATAR_LOD_FACTOR_MATCH_WORLD, host.avatarLodFactor.value, 1e-3f)
        assertEquals(
            RenderSettingBounds.AVATAR_DRAW_DISTANCE_MATCH_WORLD,
            host.avatarDrawDistanceMeters.value,
            1e-3f,
        )
        assertEquals(RenderSettingBounds.MAX_ATTACHMENTS_PER_AVATAR_UNLIMITED, host.maxAttachmentsPerAvatar.value)
    }

    @Test
    fun quickPrefsPinnedAvatarControlsShowConstrainedSafetyCeilingAndVulkanPbrAutoDisable() {
        val host = createHost("quick_prefs_avatar_ceiling_vulkan", DeviceTier.CONSTRAINED)
        host.resetQuickPrefsLayoutSettings()
        host.setAvatarLodFactor(2.0f)
        host.setAvatarPbrMaterialsMode(AvatarPbrMaterialsMode.FULL)
        host.setMaxAttachmentsPerAvatar(32)
        host.renderBackendStatus.value = RenderBackendStatus(
            requestedBackend = RenderEngineBackend.FILAMENT,
            activeBackend = RenderEngineBackend.FILAMENT,
            activeFilamentApi = FilamentBackendApi.VULKAN,
            detectedGlesMajor = 3,
            detectedGlesMinor = 2,
            vulkanCapability = VulkanCapabilityInfo(
                supported = true,
                major = 1,
                minor = 1,
                patch = 0,
                hardwareLevel = 1,
                sdkInt = 33,
            ),
        )
        host.updateQuickPrefsLayoutSettings {
            QuickPrefsLayoutSettings(
                pinnedControls = listOf(
                    QuickPrefsPinnedControl(id = "pin_avatar_lod", prefKey = "avatar_lod_factor"),
                    QuickPrefsPinnedControl(id = "pin_avatar_pbr", prefKey = "avatar_pbr_materials_mode"),
                    QuickPrefsPinnedControl(id = "pin_avatar_attach", prefKey = "max_attachments_per_avatar"),
                ),
            )
        }
        host.latestWorldStats.value = statsWithTier("FULL")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink")) {
                QuickPrefsDrawer(
                    host = host,
                    onClose = {},
                )
            }
        }
        composeRule.waitForIdle()

        // Constrained tier clamps LOD and attachments with Constrained tier badge.
        val _ = composeRule.onNodeWithTag("quick_prefs_pinned_avatar_lod_factor_governor_badge")
            .performScrollTo()
            .assertTextContains("Constrained tier", substring = true)
        val _ = composeRule.onNodeWithTag("quick_prefs_pinned_max_attachments_per_avatar_governor_badge")
            .performScrollTo()
            .assertTextContains("Constrained tier", substring = true)

        // Vulkan < 1.2 disables avatar_pbr_materials_mode and displays the Vulkan < 1.2 badge & summary.
        val _ = composeRule.onNodeWithTag("quick_prefs_pinned_avatar_pbr_materials_mode_governor_badge")
            .performScrollTo()
            .assertTextContains("Vulkan < 1.2", substring = true)
        val _ = composeRule.onNodeWithText("Auto-disabled on Vulkan drivers below 1.2", substring = true)
            .performScrollTo()
            .assertExists()
        val _ = composeRule.onNodeWithTag("quick_prefs_pinned_avatar_pbr_materials_mode_full")
            .performScrollTo()
            .assertIsNotEnabled()

        // Stored preferences remain untouched.
        assertEquals(2.0f, host.avatarLodFactor.value, 1e-3f)
        assertEquals(AvatarPbrMaterialsMode.FULL, host.avatarPbrMaterialsMode.value)
        assertEquals(32, host.maxAttachmentsPerAvatar.value)
    }

    @Test
    fun quickPrefsPinnedAvatarPhysicsShowsEffectivePercentageAndPolicyBadges() {
        val host = createHost("quick_prefs_avatar_physics_policy", DeviceTier.STANDARD)
        host.resetQuickPrefsLayoutSettings()
        host.setAvatarPhysicsDetail(1.0f)
        host.setGovernorDegradationPriority(GovernorDegradationPriority.BALANCED)
        host.updateQuickPrefsLayoutSettings {
            QuickPrefsLayoutSettings(
                pinnedControls = listOf(
                    QuickPrefsPinnedControl(id = "pin_avatar_physics", prefKey = "avatar_physics_detail"),
                ),
            )
        }
        host.latestWorldStats.value = statsWithTier("BALANCED")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink")) {
                QuickPrefsDrawer(
                    host = host,
                    onClose = {},
                )
            }
        }
        composeRule.waitForIdle()

        // Under BALANCED + BALANCED priority: Governor: Balanced badge and 85% active readout.
        val badgeTag = "quick_prefs_pinned_avatar_physics_detail_governor_badge"
        val _ = composeRule.onNodeWithTag(badgeTag)
            .performScrollTo()
            .assertTextContains("Governor: Balanced", substring = true)
        val _ = composeRule.onNodeWithText("100% (active 85%)", substring = true)
            .performScrollTo()
            .assertExists()

        // Under BALANCED + PROTECT_AVATARS: full 100% active, badge hidden.
        composeRule.runOnUiThread {
            host.setGovernorDegradationPriority(GovernorDegradationPriority.PROTECT_AVATARS)
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(badgeTag).assertDoesNotExist()

        // Under BALANCED + PROTECT_WORLD: Governor: Balanced badge and 65% active readout.
        composeRule.runOnUiThread {
            host.setGovernorDegradationPriority(GovernorDegradationPriority.PROTECT_WORLD)
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag(badgeTag)
            .performScrollTo()
            .assertTextContains("Governor: Balanced", substring = true)
        val _ = composeRule.onNodeWithText("100% (active 65%)", substring = true)
            .performScrollTo()
            .assertExists()

        // Under CONSERVE + BALANCED: Governor: Conserve badge and 50% active readout.
        composeRule.runOnUiThread {
            host.setGovernorDegradationPriority(GovernorDegradationPriority.BALANCED)
            host.latestWorldStats.value = statsWithTier("CONSERVE")
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag(badgeTag)
            .performScrollTo()
            .assertTextContains("Governor: Conserve", substring = true)
        val _ = composeRule.onNodeWithText("100% (active 50%)", substring = true)
            .performScrollTo()
            .assertExists()

        // Under Battery Saver: Battery Saver badge and 50% active readout.
        composeRule.runOnUiThread {
            host.setBatterySaverEnabled(true)
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag(badgeTag)
            .performScrollTo()
            .assertTextContains("Battery Saver", substring = true)
        val _ = composeRule.onNodeWithText("100% (active 50%)", substring = true)
            .performScrollTo()
            .assertExists()

        assertEquals(1.0f, host.avatarPhysicsDetail.value, 1e-4f)
    }

    @Test
    fun quickPrefsPinnedAvatarPhysicsShowsConstrainedTierCapAtZeroPercent() {
        val host = createHost("quick_prefs_avatar_physics_constrained", DeviceTier.CONSTRAINED)
        host.resetQuickPrefsLayoutSettings()
        host.setAvatarPhysicsDetail(1.0f)
        host.updateQuickPrefsLayoutSettings {
            QuickPrefsLayoutSettings(
                pinnedControls = listOf(
                    QuickPrefsPinnedControl(id = "pin_avatar_physics", prefKey = "avatar_physics_detail"),
                ),
            )
        }
        host.latestWorldStats.value = statsWithTier("FULL")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink")) {
                QuickPrefsDrawer(
                    host = host,
                    onClose = {},
                )
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("quick_prefs_pinned_avatar_physics_detail_governor_badge")
            .performScrollTo()
            .assertTextContains("Constrained tier", substring = true)
        val _ = composeRule.onNodeWithText("100% (active 0%)", substring = true)
            .performScrollTo()
            .assertExists()
        val _ = composeRule.onNodeWithText("Disabled (0%) on constrained devices", substring = true)
            .performScrollTo()
            .assertExists()
        assertEquals(1.0f, host.avatarPhysicsDetail.value, 1e-4f)
    }

    @Test
    fun constrainedDeviceShowsConstrainedWorldSliderCapsAcrossQuickPrefsAndAvatarMatchWorld() {
        val host = createHost("quick_prefs_constrained_world_caps", DeviceTier.CONSTRAINED)
        host.resetQuickPrefsLayoutSettings()
        host.setDrawDistanceMeters(128f)
        host.setMaxDrawnObjects(500)
        host.setLodFactor(1.5f)
        host.setAvatarDrawDistanceMeters(RenderSettingBounds.AVATAR_DRAW_DISTANCE_MATCH_WORLD)
        host.updateQuickPrefsLayoutSettings {
            QuickPrefsLayoutSettings(
                pinnedControls = listOf(
                    QuickPrefsPinnedControl(id = "pin_draw_dist", prefKey = "draw_distance_meters"),
                    QuickPrefsPinnedControl(id = "pin_lod", prefKey = "mesh_lod_factor"),
                    QuickPrefsPinnedControl(id = "pin_max_obj", prefKey = "max_drawn_objects"),
                    QuickPrefsPinnedControl(id = "pin_avatar_draw", prefKey = "avatar_draw_distance_meters"),
                ),
            )
        }
        host.latestWorldStats.value = statsWithTier("FULL")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink")) {
                QuickPrefsDrawer(
                    host = host,
                    onClose = {},
                )
            }
        }
        composeRule.waitForIdle()

        // Pinned Quick-Prefs Catalog world sliders show Constrained tier badges and capped active readouts.
        val _ = composeRule.onNodeWithTag("quick_prefs_pinned_draw_distance_meters_governor_badge")
            .performScrollTo()
            .assertTextContains("Constrained tier", substring = true)
        val _ = composeRule.onNodeWithTag("quick_prefs_pinned_mesh_lod_factor_governor_badge")
            .performScrollTo()
            .assertTextContains("Constrained tier", substring = true)
        val _ = composeRule.onNodeWithText("1.50x (active 0.75x)", substring = true)
            .performScrollTo()
            .assertExists()
        val _ = composeRule.onNodeWithTag("quick_prefs_pinned_max_drawn_objects_governor_badge")
            .performScrollTo()
            .assertTextContains("Constrained tier", substring = true)
        val _ = composeRule.onNodeWithText("500 (active 350)", substring = true)
            .performScrollTo()
            .assertExists()

        // Pinned Avatar Draw Distance set to Match World resolves 64m constrained world cap via rememberAvatarQualityUiState.
        val _ = composeRule.onNodeWithTag("quick_prefs_pinned_avatar_draw_distance_meters_governor_badge")
            .performScrollTo()
            .assertTextContains("Constrained tier", substring = true)
        val _ = composeRule.onNodeWithText("Match World (active 64 m)", substring = true)
            .performScrollTo()
            .assertExists()

        // Built-in QuickPrefsDrawer Draw Distance slider also shows Constrained tier badge.
        val _ = composeRule.onNodeWithTag("quick_prefs_draw_distance_governor_badge")
            .performScrollTo()
            .assertTextContains("Constrained tier", substring = true)

        // Stored user preferences remain intact.
        assertEquals(128f, host.drawDistanceMeters.value, 1e-3f)
        assertEquals(500, host.maxDrawnObjects.value)
        assertEquals(1.5f, host.lodFactor.value, 1e-3f)
        assertEquals(
            RenderSettingBounds.AVATAR_DRAW_DISTANCE_MATCH_WORLD,
            host.avatarDrawDistanceMeters.value,
            1e-3f,
        )
    }

    @Test
    fun constrainedDeviceGatesWorldPbrInGraphicsSettingsAndAvatarPbrInAvatarRenderSettingsUnderConserve() {
        val host = createHost("settings_constrained_pbr_gate", DeviceTier.CONSTRAINED)
        host.setPbrMaterialsEnabled(true)
        host.setAvatarPbrMaterialsMode(AvatarPbrMaterialsMode.FULL)
        host.latestWorldStats.value = statsWithTier("CONSERVE")

        var showAvatarRenderScreen by mutableStateOf(false)
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink")) {
                if (!showAvatarRenderScreen) {
                    Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                        GraphicsSettingsPanel(host = host, presetGroup = PaletteFamily.ALL)
                    }
                } else {
                    AvatarRenderSettingsScreen(host = host)
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithText("Custom Graphics Settings").performScrollTo()
        val worldPbrToggle = composeRule.onNodeWithTag("settings_pbr_materials_toggle")
        val _ = worldPbrToggle.performScrollTo()
        val _ = worldPbrToggle.assertIsNotEnabled()
        val _ = worldPbrToggle.assertIsOff()
        val _ = composeRule.onNodeWithText(
            "Disabled on constrained devices — using standard non-PBR materials and terrain",
            substring = true,
        ).performScrollTo().assertExists()

        composeRule.runOnUiThread {
            showAvatarRenderScreen = true
        }
        composeRule.waitForIdle()

        val list = composeRule.onNodeWithTag("avatar_render_list")
        val _ = list.performScrollToNode(hasTestTag("avatar_render_avatar_pbr_mode_vulkan_badge"))
        val _ = composeRule.onNodeWithTag("avatar_render_avatar_pbr_mode_vulkan_badge", useUnmergedTree = true)
            .assertExists()
        composeRule.onNodeWithTag("avatar_render_avatar_pbr_mode_governor_badge", useUnmergedTree = true)
            .assertDoesNotExist()
        composeRule.onNodeWithTag("avatar_render_avatar_pbr_mode_effective_value", useUnmergedTree = true)
            .assertDoesNotExist()
        val _ = composeRule.onNodeWithText(
            "Disabled on constrained devices — avatar attachments use legacy Blinn-Phong materials.",
            substring = true,
        ).assertExists()
        val _ = composeRule.onNodeWithTag("avatar_render_avatar_pbr_mode_match_world", useUnmergedTree = true)
            .assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("avatar_render_avatar_pbr_mode_full", useUnmergedTree = true)
            .assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("avatar_render_avatar_pbr_mode_base_color_only", useUnmergedTree = true)
            .assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("avatar_render_avatar_pbr_mode_off", useUnmergedTree = true)
            .assertIsEnabled()

        assertEquals(true, host.pbrMaterialsEnabled.value)
        assertEquals(AvatarPbrMaterialsMode.FULL, host.avatarPbrMaterialsMode.value)
    }

    @Test
    fun constrainedDeviceGatesWorldAndAvatarPbrInQuickPrefsWithoutBaseColorReadoutUnderConserve() {
        val host = createHost("quick_prefs_constrained_pbr_gate", DeviceTier.CONSTRAINED)
        host.resetQuickPrefsLayoutSettings()
        host.setPbrMaterialsEnabled(true)
        host.setAvatarPbrMaterialsMode(AvatarPbrMaterialsMode.FULL)
        host.updateQuickPrefsLayoutSettings {
            QuickPrefsLayoutSettings(
                pinnedControls = listOf(
                    QuickPrefsPinnedControl(id = "pin_world_pbr", prefKey = "pbr_materials_enabled"),
                    QuickPrefsPinnedControl(id = "pin_avatar_pbr", prefKey = "avatar_pbr_materials_mode"),
                ),
            )
        }
        host.latestWorldStats.value = statsWithTier("CONSERVE")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink")) {
                QuickPrefsDrawer(
                    host = host,
                    onClose = {},
                )
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithText(
            "Disabled on constrained devices — using standard non-PBR materials and terrain",
            substring = true,
        ).performScrollTo().assertExists()

        val _ = composeRule.onNodeWithTag("quick_prefs_pinned_avatar_pbr_materials_mode_governor_badge")
            .performScrollTo()
            .assertTextContains("Constrained tier", substring = true)
        val _ = composeRule.onNodeWithText(
            "Disabled on constrained devices — avatar attachments use legacy Blinn-Phong materials.",
            substring = true,
        ).performScrollTo().assertExists()
        composeRule.onNodeWithText("active Base Color", substring = true)
            .assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("quick_prefs_pinned_avatar_pbr_materials_mode_match_world")
            .performScrollTo()
            .assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("quick_prefs_pinned_avatar_pbr_materials_mode_full")
            .performScrollTo()
            .assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("quick_prefs_pinned_avatar_pbr_materials_mode_base_color_only")
            .performScrollTo()
            .assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("quick_prefs_pinned_avatar_pbr_materials_mode_off")
            .performScrollTo()
            .assertIsEnabled()

        assertEquals(true, host.pbrMaterialsEnabled.value)
        assertEquals(AvatarPbrMaterialsMode.FULL, host.avatarPbrMaterialsMode.value)
    }
}
