package app.linkpoint.viewer.ui

import android.app.Application
import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.scene.GovernorDegradationPriority
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.PaletteFamily
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.world.AvatarPbrMaterialsMode
import app.linkpoint.viewer.world.GraphicsPreset
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
class GraphicsSavedPresetsApplyScopeComposeRobolectricTest {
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

    private fun createHost(name: String): ViewerHost {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val sp = app.getSharedPreferences("saved_preset_scope_${name}_${UUID.randomUUID()}", Context.MODE_PRIVATE)
        val _ = sp.edit().clear().commit()
        val prefs = Prefs(sp, DeviceTierDefaults.forTier(DeviceTier.STANDARD))
        val host = ViewerHost(app, prefs)
        val _ = createdHosts.add(host)
        runBlocking<Unit> {
            host.renderBackendProbeJob?.join()
        }
        return host
    }

    @Test
    fun savedPresetChipsRespectThreeWayScopeSelectorForApplyMatchingAndNotice() {
        val host = createHost("compose_scope")

        // Save "Clubbing" (LOW world + PROTECT_AVATARS + distinct avatar settings)
        host.applyGraphicsPreset(GraphicsPreset.LOW)
        host.setDrawDistanceMeters(64f)
        host.setGovernorDegradationPriority(GovernorDegradationPriority.PROTECT_AVATARS)
        host.setGpuSkinningEnabled(true)
        host.setMaxAvatarComplexity(80_000)
        host.setMaxNonImpostorAvatars(10)
        host.setAvatarLodFactor(1.0f)
        host.setAvatarPbrMaterialsMode(AvatarPbrMaterialsMode.OFF)
        host.setAvatarDrawDistanceMeters(40f)
        host.setMaxAttachmentsPerAvatar(16)
        host.setAvatarPhysicsDetail(0.25f)
        assertTrue(host.saveGraphicsPreset("Clubbing"))

        // Save "Photography" (HIGH world + PROTECT_WORLD + distinct avatar settings)
        host.applyGraphicsPreset(GraphicsPreset.HIGH)
        host.setDrawDistanceMeters(256f)
        host.setGovernorDegradationPriority(GovernorDegradationPriority.PROTECT_WORLD)
        host.setGpuSkinningEnabled(true)
        host.setMaxAvatarComplexity(260_000)
        host.setMaxNonImpostorAvatars(28)
        host.setAvatarLodFactor(3.0f)
        host.setAvatarPbrMaterialsMode(AvatarPbrMaterialsMode.FULL)
        host.setAvatarDrawDistanceMeters(192f)
        host.setMaxAttachmentsPerAvatar(38)
        host.setAvatarPhysicsDetail(1.0f)
        assertTrue(host.saveGraphicsPreset("Photography"))

        // Start from MID world with custom overrides for all 8 decoupled avatar settings.
        host.applyGraphicsPreset(GraphicsPreset.MID)
        host.setGovernorDegradationPriority(GovernorDegradationPriority.BALANCED)
        host.setGpuSkinningEnabled(false)
        host.setMaxAvatarComplexity(115_000)
        host.setMaxNonImpostorAvatars(6)
        host.setAvatarLodFactor(1.75f)
        host.setAvatarPbrMaterialsMode(AvatarPbrMaterialsMode.BASE_COLOR_ONLY)
        host.setAvatarDrawDistanceMeters(72f)
        host.setMaxAttachmentsPerAvatar(14)
        host.setAvatarPhysicsDetail(0.55f)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("")) {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    GraphicsSettingsPanel(host = host, presetGroup = PaletteFamily.ALL)
                }
            }
        }
        composeRule.waitForIdle()

        val scopeAll = composeRule.onNodeWithTag("settings_graphics_preset_scope_all")
        val scopeWorldOnly = composeRule.onNodeWithTag("settings_graphics_preset_scope_world_only")
        val scopeAvatarOnly = composeRule.onNodeWithTag("settings_graphics_preset_scope_avatar_only")
        val savedPresetsAccordion = composeRule.onNodeWithTag("settings_graphics_accordion_saved_presets")
        val _ = savedPresetsAccordion.performScrollTo().performClick()
        composeRule.waitForIdle()

        val clubbingChip = composeRule.onNodeWithTag("settings_saved_preset_clubbing")
        val photographyChip = composeRule.onNodeWithTag("settings_saved_preset_photography")
        val savedAvatarDiffersNotice = composeRule.onNodeWithTag("settings_graphics_saved_preset_avatar_differs_notice")
        val savedWorldDiffersNotice = composeRule.onNodeWithTag("settings_graphics_saved_preset_world_differs_notice")

        // Scope defaults to WORLD_ONLY; neither saved preset matches MID world initially.
        val _ = scopeWorldOnly.performScrollTo().assertIsSelected()
        val _ = scopeAll.performScrollTo().assertIsNotSelected()
        val _ = scopeAvatarOnly.performScrollTo().assertIsNotSelected()
        val _ = clubbingChip.performScrollTo().assertIsNotSelected()
        val _ = photographyChip.performScrollTo().assertIsNotSelected()
        savedAvatarDiffersNotice.assertDoesNotExist()
        savedWorldDiffersNotice.assertDoesNotExist()

        // Tap Photography under WORLD_ONLY: updates world settings only, preserves governor priority and all 8 avatar settings,
        // highlights Photography chip, and shows the saved-preset avatar-differs notice.
        val _ = photographyChip.performScrollTo().performClick()
        composeRule.waitForIdle()

        assertEquals(256f, host.drawDistanceMeters.value, 0.01f)
        assertEquals(GraphicsPreset.HIGH.shadowDetail, host.shadowDetail.value)
        assertEquals(GovernorDegradationPriority.BALANCED, host.governorDegradationPriority.value)
        assertFalse(host.gpuSkinningEnabled.value)
        assertEquals(115_000, host.maxAvatarComplexity.value)
        assertEquals(6, host.maxNonImpostorAvatars.value)
        assertEquals(1.75f, host.avatarLodFactor.value, 0.001f)
        assertEquals(AvatarPbrMaterialsMode.BASE_COLOR_ONLY, host.avatarPbrMaterialsMode.value)
        assertEquals(72f, host.avatarDrawDistanceMeters.value, 0.01f)
        assertEquals(14, host.maxAttachmentsPerAvatar.value)
        assertEquals(0.55f, host.avatarPhysicsDetail.value, 0.001f)
        val _ = photographyChip.performScrollTo().assertIsSelected()
        val _ = clubbingChip.performScrollTo().assertIsNotSelected()
        val _ = savedAvatarDiffersNotice.performScrollTo()
            .assertIsDisplayed()
            .assertTextContains("Photography", substring = true)
        savedWorldDiffersNotice.assertDoesNotExist()

        // Tap Clubbing under WORLD_ONLY: switches world settings only, keeps governor priority and all 8 custom avatar settings,
        // highlights Clubbing chip, and updates the notice to Clubbing.
        val _ = clubbingChip.performScrollTo().performClick()
        composeRule.waitForIdle()

        assertEquals(64f, host.drawDistanceMeters.value, 0.01f)
        assertEquals(GraphicsPreset.LOW.shadowDetail, host.shadowDetail.value)
        assertEquals(GovernorDegradationPriority.BALANCED, host.governorDegradationPriority.value)
        assertFalse(host.gpuSkinningEnabled.value)
        assertEquals(115_000, host.maxAvatarComplexity.value)
        assertEquals(6, host.maxNonImpostorAvatars.value)
        assertEquals(1.75f, host.avatarLodFactor.value, 0.001f)
        assertEquals(AvatarPbrMaterialsMode.BASE_COLOR_ONLY, host.avatarPbrMaterialsMode.value)
        assertEquals(72f, host.avatarDrawDistanceMeters.value, 0.01f)
        assertEquals(14, host.maxAttachmentsPerAvatar.value)
        assertEquals(0.55f, host.avatarPhysicsDetail.value, 0.001f)
        val _ = clubbingChip.performScrollTo().assertIsSelected()
        val _ = photographyChip.performScrollTo().assertIsNotSelected()
        val _ = savedAvatarDiffersNotice.performScrollTo()
            .assertIsDisplayed()
            .assertTextContains("Clubbing", substring = true)

        // Switching to AVATAR_ONLY deselects Clubbing (custom avatar settings differ) and hides avatar-differs notice.
        val _ = scopeAvatarOnly.performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = scopeAvatarOnly.assertIsSelected()
        val _ = clubbingChip.performScrollTo().assertIsNotSelected()
        val _ = photographyChip.performScrollTo().assertIsNotSelected()
        savedAvatarDiffersNotice.assertDoesNotExist()
        savedWorldDiffersNotice.assertDoesNotExist()

        // Tap Photography under AVATAR_ONLY: updates all 8 avatar settings, leaves Clubbing world settings
        // and custom governor priority untouched, highlights Photography, and shows world-differs notice.
        composeRule.runOnUiThread {
            host.setGovernorDegradationPriority(GovernorDegradationPriority.PROTECT_AVATARS)
        }
        composeRule.waitForIdle()
        val _ = photographyChip.performScrollTo().performClick()
        composeRule.waitForIdle()

        assertEquals(64f, host.drawDistanceMeters.value, 0.01f)
        assertEquals(GraphicsPreset.LOW.shadowDetail, host.shadowDetail.value)
        assertEquals(GovernorDegradationPriority.PROTECT_AVATARS, host.governorDegradationPriority.value)
        assertTrue(host.gpuSkinningEnabled.value)
        assertEquals(260_000, host.maxAvatarComplexity.value)
        assertEquals(28, host.maxNonImpostorAvatars.value)
        assertEquals(3.0f, host.avatarLodFactor.value, 0.001f)
        assertEquals(AvatarPbrMaterialsMode.FULL, host.avatarPbrMaterialsMode.value)
        assertEquals(192f, host.avatarDrawDistanceMeters.value, 0.01f)
        assertEquals(38, host.maxAttachmentsPerAvatar.value)
        assertEquals(1.0f, host.avatarPhysicsDetail.value, 0.001f)
        val _ = photographyChip.performScrollTo().assertIsSelected()
        val _ = clubbingChip.performScrollTo().assertIsNotSelected()
        savedAvatarDiffersNotice.assertDoesNotExist()
        val _ = savedWorldDiffersNotice.performScrollTo()
            .assertIsDisplayed()
            .assertTextContains("Photography", substring = true)

        // Switching to ALL immediately updates activeSavedPreset under ALL scope:
        // neither preset matches because world is Clubbing and avatar is Photography.
        val _ = scopeAll.performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = scopeAll.assertIsSelected()
        val _ = clubbingChip.performScrollTo().assertIsNotSelected()
        val _ = photographyChip.performScrollTo().assertIsNotSelected()
        savedAvatarDiffersNotice.assertDoesNotExist()
        savedWorldDiffersNotice.assertDoesNotExist()

        // Tapping Photography under ALL applies both world (including PROTECT_WORLD) and all 8 avatar settings,
        // highlights Photography, and does not show any partial-match notice.
        val _ = photographyChip.performScrollTo().performClick()
        composeRule.waitForIdle()

        assertEquals(256f, host.drawDistanceMeters.value, 0.01f)
        assertEquals(GovernorDegradationPriority.PROTECT_WORLD, host.governorDegradationPriority.value)
        assertTrue(host.gpuSkinningEnabled.value)
        assertEquals(260_000, host.maxAvatarComplexity.value)
        assertEquals(28, host.maxNonImpostorAvatars.value)
        assertEquals(3.0f, host.avatarLodFactor.value, 0.001f)
        assertEquals(AvatarPbrMaterialsMode.FULL, host.avatarPbrMaterialsMode.value)
        assertEquals(192f, host.avatarDrawDistanceMeters.value, 0.01f)
        assertEquals(38, host.maxAttachmentsPerAvatar.value)
        assertEquals(1.0f, host.avatarPhysicsDetail.value, 0.001f)
        val _ = photographyChip.performScrollTo().assertIsSelected()
        savedAvatarDiffersNotice.assertDoesNotExist()
        savedWorldDiffersNotice.assertDoesNotExist()

        // Switching back to WORLD_ONLY keeps Photography highlighted with no diff notice because both sides match.
        val _ = scopeWorldOnly.performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = scopeWorldOnly.assertIsSelected()
        val _ = photographyChip.performScrollTo().assertIsSelected()
        savedAvatarDiffersNotice.assertDoesNotExist()
        savedWorldDiffersNotice.assertDoesNotExist()
    }

    @Test
    fun worldOnlyBuiltInPresetKeepsGovernorPriorityAndDoesNotShowMisleadingAvatarDiffersNotice() {
        val host = createHost("world_only_governor_priority_notice")
        host.applyGraphicsPreset(GraphicsPreset.HIGH)
        host.setGovernorDegradationPriority(GovernorDegradationPriority.PROTECT_AVATARS)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("")) {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    GraphicsSettingsPanel(host = host, presetGroup = PaletteFamily.ALL)
                }
            }
        }
        composeRule.waitForIdle()

        // Under default WORLD_ONLY scope, HIGH matches world fields and avatar fields also match HIGH,
        // so only governorDegradationPriority differs -> no avatar-differs notice should appear.
        val highChip = composeRule.onNodeWithTag("settings_graphics_preset_high")
        val lowChip = composeRule.onNodeWithTag("settings_graphics_preset_low")
        val _ = highChip.performScrollTo().assertIsSelected()
        composeRule.onNodeWithTag("settings_graphics_avatar_differs_notice").assertDoesNotExist()
        composeRule.onNodeWithTag("settings_graphics_world_differs_notice").assertDoesNotExist()

        // Tapping LOW under WORLD_ONLY updates world fields to LOW while preserving PROTECT_AVATARS.
        val _ = lowChip.performScrollTo().performClick()
        composeRule.waitForIdle()

        assertEquals(GraphicsPreset.LOW.drawDistanceMeters, host.drawDistanceMeters.value, 0.01f)
        assertEquals(GovernorDegradationPriority.PROTECT_AVATARS, host.governorDegradationPriority.value)
        val _ = lowChip.performScrollTo().assertIsSelected()
        // Now avatar fields still match HIGH (differing from LOW), so avatar-differs notice accurately appears.
        val _ = composeRule.onNodeWithTag("settings_graphics_avatar_differs_notice")
            .performScrollTo()
            .assertIsDisplayed()
            .assertTextContains("Avatar settings differ from", substring = true)
    }
}
