package app.linkpoint.viewer.ui

import android.app.Application
import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.diagnostics.ThermalGovernorTelemetry
import app.linkpoint.core.model.WearableType
import app.linkpoint.core.model.WornWearable
import app.linkpoint.core.scene.GovernorDegradationPriority
import app.linkpoint.core.scene.LLWearable
import app.linkpoint.core.scene.VisualParams
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.avatarPhysicsDetail
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.PaletteFamily
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.world.GraphicsPreset
import app.linkpoint.viewer.world.SavedGraphicsPreset
import app.linkpoint.viewer.world.SavedGraphicsPresetCodec
import app.linkpoint.viewer.world.WorldStats
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
class PhysicsAppearanceAndGraphicsTest {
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

    private fun createTestHost(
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

    @Suppress("UNCHECKED_CAST")
    private fun setWornWearables(
        session: ViewerSession,
        worn: Map<WearableType, List<WornWearable>>,
    ) {
        val storeField = ViewerSession::class.java.getDeclaredField("wornWearablesStore").apply {
            isAccessible = true
        }
        val store = storeField.get(session)
        val field = store.javaClass.getDeclaredField("_wornWearables").apply { isAccessible = true }
        val flow = field.get(store) as MutableStateFlow<Map<WearableType, List<WornWearable>>>
        flow.value = worn
    }

    @Test
    fun physicsSliderGroupingFiltersFemaleOnlyGroupsForMaleAvatars() {
        val femaleGroups = BodyShapeEditorLogic.groupedSlidersForSlot(WearableType.PHYSICS, isMale = false)
        assertEquals(VisualParams.PHYSICS_CATEGORIES, femaleGroups.keys.toList())
        assertEquals(33, femaleGroups.values.sumOf { it.size })

        val maleGroups = BodyShapeEditorLogic.groupedSlidersForSlot(WearableType.PHYSICS, isMale = true)
        assertEquals(
            listOf(VisualParams.PHYSICS_CAT_BELLY_BOUNCE, VisualParams.PHYSICS_CAT_BUTT_BOUNCE_SWAY),
            maleGroups.keys.toList(),
        )
        assertEquals(18, maleGroups.values.sumOf { it.size })
    }

    @Test
    fun savedGraphicsPresetCodecRoundTripsAvatarPhysicsDetail() {
        val preset = SavedGraphicsPreset(
            name = "Physics Test",
            snapshot = GraphicsPreset.MID.toSnapshot().copy(avatarPhysicsDetail = 0.42f),
        )
        val encoded = SavedGraphicsPresetCodec.encode(listOf(preset))
        val decoded = SavedGraphicsPresetCodec.decode(encoded)
        assertEquals(1, decoded.size)
        assertEquals(0.42f, decoded.first().snapshot.avatarPhysicsDetail, 1e-4f)
    }

    @Test
    fun appearanceEditorTabRendersCollapsiblePhysicsGroupsAndSearch() {
        val host = createTestHost("physics_editor_ui_test")
        val selfId = host.session.selfId ?: UUID.randomUUID()
        val physicsItemId = UUID.randomUUID()
        val physicsAssetId = UUID.randomUUID()
        val femaleParams = VisualParams.defaultParams().also { it[VisualParams.IDX_MALE] = 0 }
        val _ = host.session.scene.applyAvatarAppearance(
            avatarId = selfId,
            textureEntryBytes = ByteArray(0),
            visualParams = femaleParams,
            appearanceVersion = 1,
            cofVersion = 1,
        )
        setWornWearables(
            host.session,
            mapOf(
                WearableType.PHYSICS to listOf(
                    WornWearable(
                        wearableType = WearableType.PHYSICS,
                        itemId = physicsItemId,
                        assetId = physicsAssetId,
                        name = "Test Physics",
                    ),
                ),
            ),
        )
        val fakePhysicsWearable = LLWearable(
            name = "Test Physics",
            typeCode = WearableType.PHYSICS.code,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink")) {
                AppearanceEditorTab(
                    host = host,
                    fetchWornWearableAction = { _, _ -> fakePhysicsWearable },
                    canModifyWearableOverride = { _, _ -> true },
                )
            }
        }
        composeRule.waitForIdle()

        // Switch to Physics slot
        val _ = composeRule.onNodeWithTag("appearance_slot_physics").performClick()
        composeRule.waitForIdle()

        // Search box, sex filter caption, reset button, and Breast Bounce group header appear
        val _ = composeRule.onNodeWithTag("appearance_physics_search").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("appearance_physics_sex_filter_caption").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("physics_reset_defaults").assertIsDisplayed()
        val _ = composeRule
            .onNodeWithTag("appearance_physics_group_header_${VisualParams.PHYSICS_CAT_BREAST_BOUNCE}")
            .assertIsDisplayed()

        // Breast Bounce is expanded by default -> Breast Buoyancy (10000) slider exists
        val _ = composeRule.onNodeWithTag("appearance_slider_10000").assertExists()

        // Search filters down to Butt Sway (10025) and auto-expands Butt Bounce & Sway
        composeRule.onNodeWithTag("appearance_physics_search").performTextInput("Butt Sway")
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("appearance_slider_10025").assertExists()
    }

    @Test
    fun graphicsSettingsMeshAvatarsTabExposesAvatarPhysicsSliderAndPersistsValue() {
        val host = createTestHost("physics_graphics_ui_test")
        host.setAvatarPhysicsDetail(0.65f)
        assertEquals(0.65f, host.avatarPhysicsDetail.value, 1e-4f)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink")) {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    GraphicsSettingsPanel(
                        host = host,
                        presetGroup = PaletteFamily.ALL,
                    )
                }
            }
        }
        composeRule.waitForIdle()

        // Switch to Mesh & Avatars tab
        val meshTab = composeRule.onNodeWithTag("settings_graphics_tab_mesh_avatars")
        val _ = meshTab.performScrollTo()
        val _ = meshTab.performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        val _ = meshTab.assertIsSelected()

        val _ = composeRule.onNodeWithTag("settings_avatar_physics_slider").performScrollTo().assertIsDisplayed()

        // Updating via host updates state and snapshot
        host.setAvatarPhysicsDetail(0.0f)
        assertEquals(0.0f, host.currentGraphicsSnapshot().avatarPhysicsDetail, 1e-4f)
        assertTrue(host.avatarPhysicsDetail.value == 0.0f)
    }

    @Test
    fun graphicsSettingsAvatarPhysicsShowsConstrainedCapWithoutMutatingPreference() {
        val host = createTestHost("physics_graphics_constrained", DeviceTier.CONSTRAINED)
        host.setAvatarPhysicsDetail(1.0f)
        host.latestWorldStats.value = statsWithTier("FULL")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink")) {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    GraphicsSettingsPanel(
                        host = host,
                        presetGroup = PaletteFamily.ALL,
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val meshTab = composeRule.onNodeWithTag("settings_graphics_tab_mesh_avatars")
        val _ = meshTab.performScrollTo()
        val _ = meshTab.performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("settings_avatar_physics_slider").performScrollTo().assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("settings_avatar_physics_governor_badge")
            .performScrollTo()
            .assertTextContains("Constrained tier", substring = true)
        val _ = composeRule.onNodeWithText("100% (active 0%)", substring = true)
            .performScrollTo()
            .assertExists()
        val _ = composeRule.onNodeWithText("Disabled (0%) on constrained devices", substring = true)
            .performScrollTo()
            .assertExists()
        composeRule.onNodeWithText("Real-time bounce and sway simulation", substring = true)
            .assertDoesNotExist()
        assertEquals(1.0f, host.avatarPhysicsDetail.value, 1e-4f)
    }

    @Test
    fun graphicsSettingsAvatarPhysicsReflectsGovernorPriorityAndBatterySaverCaps() {
        val host = createTestHost("physics_graphics_governor_priority", DeviceTier.STANDARD)
        host.setAvatarPhysicsDetail(1.0f)
        host.setGovernorDegradationPriority(GovernorDegradationPriority.BALANCED)
        host.latestWorldStats.value = statsWithTier("BALANCED")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink")) {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    GraphicsSettingsPanel(
                        host = host,
                        presetGroup = PaletteFamily.ALL,
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val meshTab = composeRule.onNodeWithTag("settings_graphics_tab_mesh_avatars")
        val _ = meshTab.performScrollTo()
        val _ = meshTab.performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        // BALANCED tier + BALANCED priority -> Governor: Balanced, 85% effective.
        val _ = composeRule.onNodeWithTag("settings_avatar_physics_governor_badge")
            .performScrollTo()
            .assertTextContains("Governor: Balanced", substring = true)
        val _ = composeRule.onNodeWithText("100% (active 85%)", substring = true)
            .performScrollTo()
            .assertExists()

        // BALANCED tier + PROTECT_AVATARS -> full 100% active, badge cleared.
        composeRule.runOnUiThread {
            host.setGovernorDegradationPriority(GovernorDegradationPriority.PROTECT_AVATARS)
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("settings_avatar_physics_governor_badge").assertDoesNotExist()
        val _ = composeRule.onNodeWithText("Real-time bounce and sway simulation", substring = true)
            .performScrollTo()
            .assertExists()

        // BALANCED tier + PROTECT_WORLD -> Governor: Balanced, 65% effective.
        composeRule.runOnUiThread {
            host.setGovernorDegradationPriority(GovernorDegradationPriority.PROTECT_WORLD)
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("settings_avatar_physics_governor_badge")
            .performScrollTo()
            .assertTextContains("Governor: Balanced", substring = true)
        val _ = composeRule.onNodeWithText("100% (active 65%)", substring = true)
            .performScrollTo()
            .assertExists()

        // Battery Saver -> Battery Saver badge, 50% effective.
        composeRule.runOnUiThread {
            host.setBatterySaverEnabled(true)
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("settings_avatar_physics_governor_badge")
            .performScrollTo()
            .assertTextContains("Battery Saver", substring = true)
        val _ = composeRule.onNodeWithText("100% (active 50%)", substring = true)
            .performScrollTo()
            .assertExists()

        assertEquals(1.0f, host.avatarPhysicsDetail.value, 1e-4f)
    }
}
