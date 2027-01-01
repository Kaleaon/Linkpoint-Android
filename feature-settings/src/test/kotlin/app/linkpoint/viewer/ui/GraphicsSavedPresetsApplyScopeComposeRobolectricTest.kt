package app.linkpoint.viewer.ui

import android.app.Application
import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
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
    fun savedPresetChipsRespectPreserveAvatarToggleForApplyMatchingAndNotice() {
        val host = createHost("compose_scope")

        // Save "Clubbing" (LOW world + distinct avatar settings)
        host.applyGraphicsPreset(GraphicsPreset.LOW)
        host.setDrawDistanceMeters(64f)
        host.setGpuSkinningEnabled(true)
        host.setMaxAvatarComplexity(80_000)
        host.setMaxNonImpostorAvatars(10)
        host.setAvatarLodFactor(1.0f)
        host.setAvatarPbrMaterialsMode(AvatarPbrMaterialsMode.OFF)
        host.setAvatarDrawDistanceMeters(40f)
        host.setMaxAttachmentsPerAvatar(16)
        host.setAvatarPhysicsDetail(0.25f)
        assertTrue(host.saveGraphicsPreset("Clubbing"))

        // Save "Photography" (HIGH world + distinct avatar settings)
        host.applyGraphicsPreset(GraphicsPreset.HIGH)
        host.setDrawDistanceMeters(256f)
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

        val preserveToggle = composeRule.onNodeWithTag("settings_graphics_preserve_avatar_toggle")
        val clubbingChip = composeRule.onNodeWithTag("settings_saved_preset_clubbing")
        val photographyChip = composeRule.onNodeWithTag("settings_saved_preset_photography")
        val savedDiffersNotice = composeRule.onNodeWithTag("settings_graphics_saved_preset_avatar_differs_notice")

        // Preserve toggle defaults ON; neither saved preset matches MID world initially.
        val _ = preserveToggle.performScrollTo().assertIsOn()
        val _ = clubbingChip.performScrollTo().assertIsNotSelected()
        val _ = photographyChip.performScrollTo().assertIsNotSelected()
        savedDiffersNotice.assertDoesNotExist()

        // Tap Photography with preserve toggle ON: updates world settings, preserves all 8 avatar settings,
        // highlights Photography chip, and shows the saved-preset avatar-differs notice.
        val _ = photographyChip.performScrollTo().performClick()
        composeRule.waitForIdle()

        assertEquals(256f, host.drawDistanceMeters.value, 0.01f)
        assertEquals(GraphicsPreset.HIGH.shadowDetail, host.shadowDetail.value)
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
        val _ = savedDiffersNotice.performScrollTo()
            .assertIsDisplayed()
            .assertTextContains("Photography", substring = true)

        // Tap Clubbing with preserve toggle ON: switches world settings, keeps all 8 custom avatar settings,
        // highlights Clubbing chip, and updates the notice to Clubbing.
        val _ = clubbingChip.performScrollTo().performClick()
        composeRule.waitForIdle()

        assertEquals(64f, host.drawDistanceMeters.value, 0.01f)
        assertEquals(GraphicsPreset.LOW.shadowDetail, host.shadowDetail.value)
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
        val _ = savedDiffersNotice.performScrollTo()
            .assertIsDisplayed()
            .assertTextContains("Clubbing", substring = true)

        // Toggling preserve OFF immediately updates activeSavedPreset under ALL scope:
        // Clubbing no longer matches because avatar settings differ, and the notice disappears.
        val _ = preserveToggle.performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = preserveToggle.assertIsOff()
        val _ = clubbingChip.performScrollTo().assertIsNotSelected()
        val _ = photographyChip.performScrollTo().assertIsNotSelected()
        savedDiffersNotice.assertDoesNotExist()

        // Tapping Photography with preserve OFF applies both world and all 8 avatar settings,
        // highlights Photography, and does not show the avatar-differs notice.
        val _ = photographyChip.performScrollTo().performClick()
        composeRule.waitForIdle()

        assertEquals(256f, host.drawDistanceMeters.value, 0.01f)
        assertTrue(host.gpuSkinningEnabled.value)
        assertEquals(260_000, host.maxAvatarComplexity.value)
        assertEquals(28, host.maxNonImpostorAvatars.value)
        assertEquals(3.0f, host.avatarLodFactor.value, 0.001f)
        assertEquals(AvatarPbrMaterialsMode.FULL, host.avatarPbrMaterialsMode.value)
        assertEquals(192f, host.avatarDrawDistanceMeters.value, 0.01f)
        assertEquals(38, host.maxAttachmentsPerAvatar.value)
        assertEquals(1.0f, host.avatarPhysicsDetail.value, 0.001f)
        val _ = photographyChip.performScrollTo().assertIsSelected()
        savedDiffersNotice.assertDoesNotExist()

        // Re-enabling preserve ON keeps Photography highlighted with no avatar-differs notice because avatar settings match.
        val _ = preserveToggle.performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = preserveToggle.assertIsOn()
        val _ = photographyChip.performScrollTo().assertIsSelected()
        savedDiffersNotice.assertDoesNotExist()
    }
}
