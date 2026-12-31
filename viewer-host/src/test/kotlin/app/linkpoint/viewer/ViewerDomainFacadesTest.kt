package app.linkpoint.viewer

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.scene.AvatarPoseState
import app.linkpoint.core.scene.BonePositionOffset
import app.linkpoint.core.scene.BoneRotationDeg
import app.linkpoint.core.scene.PosePreset
import app.linkpoint.core.tools.DanceBarInterval
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.musicBeatHapticsEnabled
import app.linkpoint.viewer.data.musicBeatHapticsIntensity
import app.linkpoint.viewer.data.wayfindingHapticsEnabled
import app.linkpoint.viewer.data.wayfindingHapticsIntensity
import app.linkpoint.viewer.data.worldHapticsIntensity
import app.linkpoint.viewer.input.WorldInputController
import app.linkpoint.viewer.world.DevicePowerDisplayMonitor
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class ViewerDomainFacadesTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun avatarPoserFacadeUpdatesPoseStateSavesPresetAndPublishesAnimation() {
        val poseState = MutableStateFlow(AvatarPoseState())
        val customPresets = MutableStateFlow<List<PosePreset>>(emptyList())
        var savedJson: String? = null
        val playedAnimations = mutableListOf<UUID>()

        val facade: AvatarPoserFacade = ViewerHostAvatarPoserController(
            poseState = poseState,
            customPosePresets = customPresets,
            saveCustomPresetsJson = { savedJson = it },
            onPlayPublishedAnimation = { playedAnimations += it },
        )

        facade.setAvatarPoserEnabled(true)
        assertTrue(facade.avatarPoseState.value.enabled)

        val torsoRot = BoneRotationDeg(pitchDeg = 12f, yawDeg = -8f, rollDeg = 4f)
        facade.setAvatarPoseBone("mTorso", torsoRot)
        assertEquals(torsoRot, facade.avatarPoseState.value.rotations["mTorso"])

        val pelvisOffset = BonePositionOffset(x = 0.1f, y = 0.2f, z = 0.3f)
        facade.setAvatarPoseBonePosition("mPelvis", pelvisOffset)
        assertEquals(
            BonePositionOffset(x = 0.1f, y = 0.2f, z = 0.3f),
            facade.avatarPoseState.value.positions["mPelvis"],
        )

        val jawOffset = BonePositionOffset(x = 0.1f, y = 0.2f, z = 0.3f)
        facade.setAvatarPoseBonePosition("mFaceJaw", jawOffset)
        assertEquals(
            BonePositionOffset(x = 0.05f, y = 0.05f, z = 0.05f),
            facade.avatarPoseState.value.positions["mFaceJaw"],
        )

        facade.saveCurrentPosePreset("Studio Pose")
        assertNotNull(savedJson)
        assertEquals(1, facade.customPosePresets.value.size)
        assertEquals("Studio Pose", facade.customPosePresets.value.first().name)

        val assetId = UUID.randomUUID()
        facade.finishPublishedPoseUpload(assetId = assetId, playInWorld = true)
        assertEquals(listOf(assetId), playedAnimations)

        facade.resetAvatarPose()
        assertTrue(facade.avatarPoseState.value.rotations.isEmpty())
    }

    @Test
    fun hapticsFacadePersistsAndClampsSettings() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val sp = app.getSharedPreferences("facade_haptics_test_${UUID.randomUUID()}", Context.MODE_PRIVATE)
        val prefs = Prefs(sp)
        val input = WorldInputController()
        val monitor = DevicePowerDisplayMonitor(app)

        val facade: HapticsFacade = ViewerHostHapticsController(
            app = app,
            prefs = prefs,
            sessionProvider = { error("sessionProvider not expected during settings updates") },
            worldInputProvider = { input },
            displayPowerMonitorProvider = { monitor },
            batterySaverEnabledProvider = { false },
            appInForegroundProvider = { true },
        )

        facade.setHapticFeedbackEnabled(true)
        facade.setWorldHapticsEnabled(true)
        facade.setGamepadRumbleEnabled(false)
        facade.setWorldHapticsIntensity(1.8f)
        facade.setWorldHapticsQuietMode(true)
        facade.setMusicBeatHapticsEnabled(true)
        facade.setMusicBeatHapticsIntensity(-0.5f)
        facade.setWayfindingHapticsEnabled(true)
        facade.setWayfindingHapticsIntensity(1.4f)

        assertTrue(facade.hapticFeedbackEnabled.value)
        assertTrue(facade.worldHapticsEnabled.value)
        assertFalse(facade.gamepadRumbleEnabled.value)
        assertEquals(1.0f, facade.worldHapticsIntensity.value, 0.0001f)
        assertEquals(1.0f, prefs.worldHapticsIntensity, 0.0001f)
        assertTrue(facade.worldHapticsQuietMode.value)
        assertTrue(facade.musicBeatHapticsEnabled.value)
        assertTrue(prefs.musicBeatHapticsEnabled)
        assertEquals(0.0f, facade.musicBeatHapticsIntensity.value, 0.0001f)
        assertEquals(0.0f, prefs.musicBeatHapticsIntensity, 0.0001f)
        assertTrue(facade.wayfindingHapticsEnabled.value)
        assertTrue(prefs.wayfindingHapticsEnabled)
        assertEquals(1.0f, facade.wayfindingHapticsIntensity.value, 0.0001f)
        assertEquals(1.0f, prefs.wayfindingHapticsIntensity, 0.0001f)
    }

    @Test
    fun danceDeckFacadeManagesQueueAndBarInterval() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val sp = app.getSharedPreferences("facade_dance_test_${UUID.randomUUID()}", Context.MODE_PRIVATE)
        val prefs = Prefs(sp)
        val input = WorldInputController()
        val monitor = DevicePowerDisplayMonitor(app)
        val testScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val session = ViewerSession(http = NoOpHttp(), scope = testScope)
            val haptics = ViewerHostHapticsController(
                app = app,
                prefs = prefs,
                sessionProvider = { session },
                worldInputProvider = { input },
                displayPowerMonitorProvider = { monitor },
                batterySaverEnabledProvider = { false },
                appInForegroundProvider = { true },
            )

            val facade: DanceDeckFacade = ViewerHostDanceDeckController(
                sessionProvider = { session },
                hapticsController = haptics,
                selfDisplayNameProvider = { "Test Resident" },
            )

            facade.setDanceDeckVisible(true)
            facade.setBarInterval(DanceBarInterval.BEATS_8)

            val assetId = UUID.randomUUID()
            val danceItem = InventoryItem(
                id = UUID.randomUUID(),
                parentId = UUID.randomUUID(),
                name = "Electro Groove",
                assetType = 20,
                invType = 19,
                description = "",
                assetId = assetId,
            )
            facade.addDance(danceItem)

            assertEquals(DanceBarInterval.BEATS_8, facade.danceDeckState.value.barInterval)
            assertEquals(1, facade.danceDeckState.value.queue.size)
            assertEquals("Electro Groove", facade.danceDeckState.value.queue.first().name)

            facade.removeDance(assetId)
            assertTrue(facade.danceDeckState.value.queue.isEmpty())
        } finally {
            testScope.cancel()
        }
    }

    @Test
    fun phototoolsSkyStatePreservesDefaultsAndCopySemantics() {
        val initial = PhototoolsSkyState()
        assertEquals("Region", initial.activePreset)
        assertEquals(45f, initial.sunAzimuthDeg, 0.0001f)
        assertEquals(55f, initial.sunElevationDeg, 0.0001f)
        val assetId = UUID.randomUUID()
        val updated = initial.copy(activePreset = "Sunset", sunElevationDeg = 12f, activeAssetId = assetId)
        assertEquals("Sunset", updated.activePreset)
        assertEquals(12f, updated.sunElevationDeg, 0.0001f)
        assertEquals(assetId, updated.activeAssetId)
    }

    private class NoOpHttp : Http {
        override suspend fun get(
            url: String,
            headers: Map<String, String>,
            timeoutMs: Int,
            maxResponseBytes: Int,
        ): HttpResponse = HttpResponse(503, ByteArray(0))

        override suspend fun post(
            url: String,
            body: ByteArray,
            contentType: String,
            headers: Map<String, String>,
            timeoutMs: Int,
            maxResponseBytes: Int,
        ): HttpResponse = HttpResponse(503, ByteArray(0))
    }
}
