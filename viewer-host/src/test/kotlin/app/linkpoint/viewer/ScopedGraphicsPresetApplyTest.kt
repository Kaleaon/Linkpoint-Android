package app.linkpoint.viewer

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.world.AvatarPbrMaterialsMode
import app.linkpoint.viewer.world.GraphicsPreset
import app.linkpoint.viewer.world.GraphicsPresetApplyScope
import app.linkpoint.viewer.world.WorldRenderOptimization
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
class ScopedGraphicsPresetApplyTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private fun createHost(name: String): ViewerHost {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val sp = app.getSharedPreferences("scoped_preset_${name}_${UUID.randomUUID()}", Context.MODE_PRIVATE)
        sp.edit().clear().commit()
        val prefs = Prefs(sp, DeviceTierDefaults.STANDARD)
        return ViewerHost(app, prefs)
    }

    @Test
    fun `applyGraphicsPreset WORLD_ONLY preserves all 4 avatar overrides while updating world fields`() {
        val host = createHost("world_only")
        try {
            host.applyGraphicsPreset(GraphicsPreset.MID)
            host.setGpuSkinningEnabled(false)
            host.setMaxAvatarComplexity(95_000)
            host.setMaxNonImpostorAvatars(14)
            host.setAvatarPhysicsDetail(0.75f)

            host.applyGraphicsPreset(GraphicsPreset.HIGH, scope = GraphicsPresetApplyScope.WORLD_ONLY)

            val snap = host.graphicsQualitySnapshot.value
            assertEquals(host.currentGraphicsSnapshot(), snap)
            assertTrue(
                "World fields should match HIGH preset",
                snap.approxEqualsWorld(GraphicsPreset.HIGH.toSnapshot()),
            )
            assertFalse("gpuSkinningEnabled must be preserved", snap.gpuSkinningEnabled)
            assertEquals(95_000, snap.maxAvatarComplexity)
            assertEquals(14, snap.maxNonImpostorAvatars)
            assertEquals(0.75f, snap.avatarPhysicsDetail, 1e-4f)

            assertEquals(
                GraphicsPreset.HIGH,
                WorldRenderOptimization.matchingPreset(snap, GraphicsPresetApplyScope.WORLD_ONLY),
            )
            assertNull(
                "ALL matching must return null when avatar settings differ from HIGH",
                WorldRenderOptimization.matchingPreset(snap, GraphicsPresetApplyScope.ALL),
            )
        } finally {
            host.close()
        }
    }

    @Test
    fun `applyGraphicsPreset AVATAR_ONLY updates only avatar fields and preserves world fields`() {
        val host = createHost("avatar_only")
        try {
            host.applyGraphicsPreset(GraphicsPreset.HIGH)
            host.setDrawDistanceMeters(180f)
            host.setMaxDrawnObjects(1_111)

            host.applyGraphicsPreset(GraphicsPreset.LOW, scope = GraphicsPresetApplyScope.AVATAR_ONLY)

            val snap = host.graphicsQualitySnapshot.value
            assertEquals(host.currentGraphicsSnapshot(), snap)
            assertTrue(
                "Avatar fields should match LOW preset",
                snap.approxEqualsAvatar(GraphicsPreset.LOW.toSnapshot()),
            )
            assertEquals(180f, snap.drawDistanceMeters, 1e-4f)
            assertEquals(1_111, snap.maxDrawnObjects)
            assertEquals(GraphicsPreset.HIGH.toSnapshot().shadowDetail, snap.shadowDetail)
            assertEquals(
                GraphicsPreset.LOW,
                WorldRenderOptimization.matchingPreset(snap, GraphicsPresetApplyScope.AVATAR_ONLY),
            )
        } finally {
            host.close()
        }
    }

    @Test
    fun `applyGraphicsPreset ALL and resetGraphicsToRecommended apply all 24 fields`() {
        val host = createHost("all_and_reset")
        try {
            host.applyGraphicsPreset(GraphicsPreset.HIGH)
            host.setGpuSkinningEnabled(false)
            host.setMaxAvatarComplexity(77_000)
            host.setMaxNonImpostorAvatars(11)
            host.setAvatarPhysicsDetail(0.9f)

            host.applyGraphicsPreset(GraphicsPreset.LOW, scope = GraphicsPresetApplyScope.ALL)
            assertEquals(
                GraphicsPreset.LOW,
                WorldRenderOptimization.matchingPreset(host.graphicsQualitySnapshot.value),
            )

            host.setMaxAvatarComplexity(88_000)
            host.resetGraphicsToRecommended()
            val recommended = host.graphicsQualitySnapshot.value
            assertEquals(host.currentGraphicsSnapshot(), recommended)
            assertEquals(
                GraphicsPreset.MID,
                WorldRenderOptimization.matchingPreset(recommended, GraphicsPresetApplyScope.ALL),
            )
        } finally {
            host.close()
        }
    }

    @Test
    fun `graphicsQualitySnapshot reflects all 24 fields including previously dropped settings`() {
        val host = createHost("canonical_flow")
        try {
            host.applyGraphicsPreset(GraphicsPreset.MID)
            assertEquals(
                GraphicsPreset.MID,
                WorldRenderOptimization.matchingPreset(host.graphicsQualitySnapshot.value),
            )

            host.setMaxDrawnObjects(1_750)
            assertEquals(1_750, host.graphicsQualitySnapshot.value.maxDrawnObjects)
            assertNull(WorldRenderOptimization.matchingPreset(host.graphicsQualitySnapshot.value))

            host.applyGraphicsPreset(GraphicsPreset.MID)
            host.setPbrMaterialsEnabled(!GraphicsPreset.MID.toSnapshot().pbrMaterialsEnabled)
            assertEquals(
                !GraphicsPreset.MID.toSnapshot().pbrMaterialsEnabled,
                host.graphicsQualitySnapshot.value.pbrMaterialsEnabled,
            )
            assertNull(WorldRenderOptimization.matchingPreset(host.graphicsQualitySnapshot.value))

            host.applyGraphicsPreset(GraphicsPreset.MID)
            host.setMaxAvatarComplexity(123_456)
            assertEquals(123_456, host.graphicsQualitySnapshot.value.maxAvatarComplexity)
            assertNull(WorldRenderOptimization.matchingPreset(host.graphicsQualitySnapshot.value))

            host.applyGraphicsPreset(GraphicsPreset.MID)
            host.setMaxNonImpostorAvatars(22)
            assertEquals(22, host.graphicsQualitySnapshot.value.maxNonImpostorAvatars)
            assertNull(WorldRenderOptimization.matchingPreset(host.graphicsQualitySnapshot.value))

            host.applyGraphicsPreset(GraphicsPreset.MID)
            host.setAvatarPhysicsDetail(0.65f)
            assertEquals(0.65f, host.graphicsQualitySnapshot.value.avatarPhysicsDetail, 1e-4f)
            assertNull(WorldRenderOptimization.matchingPreset(host.graphicsQualitySnapshot.value))
        } finally {
            host.close()
        }
    }

    @Test
    fun `applyGraphicsSnapshot WORLD_ONLY preserves all 8 avatar overrides and matches saved preset by scope`() {
        val host = createHost("saved_preset_scope")
        try {
            host.applyGraphicsPreset(GraphicsPreset.HIGH)
            host.setDrawDistanceMeters(220f)
            host.setGpuSkinningEnabled(true)
            host.setMaxAvatarComplexity(150_000)
            host.setMaxNonImpostorAvatars(18)
            host.setAvatarLodFactor(2.0f)
            host.setAvatarPbrMaterialsMode(AvatarPbrMaterialsMode.FULL)
            host.setAvatarDrawDistanceMeters(140f)
            host.setMaxAttachmentsPerAvatar(28)
            host.setAvatarPhysicsDetail(0.8f)
            assertTrue(host.saveGraphicsPreset("Photography"))
            val photographyPreset = host.savedGraphicsPresets.value.first { it.name == "Photography" }

            // Switch to a different world state and customize all 8 decoupled avatar settings.
            host.applyGraphicsPreset(GraphicsPreset.LOW)
            host.setGpuSkinningEnabled(false)
            host.setMaxAvatarComplexity(85_000)
            host.setMaxNonImpostorAvatars(7)
            host.setAvatarLodFactor(1.25f)
            host.setAvatarPbrMaterialsMode(AvatarPbrMaterialsMode.BASE_COLOR_ONLY)
            host.setAvatarDrawDistanceMeters(64f)
            host.setMaxAttachmentsPerAvatar(12)
            host.setAvatarPhysicsDetail(0.35f)

            // Apply saved preset with WORLD_ONLY scope: world fields update, all 8 avatar fields stay untouched.
            host.applyGraphicsSnapshot(photographyPreset.snapshot, scope = GraphicsPresetApplyScope.WORLD_ONLY)
            val worldOnlySnap = host.graphicsQualitySnapshot.value
            assertEquals(220f, worldOnlySnap.drawDistanceMeters, 1e-4f)
            assertTrue(photographyPreset.snapshot.approxEquals(worldOnlySnap, scope = GraphicsPresetApplyScope.WORLD_ONLY))
            assertFalse(photographyPreset.snapshot.approxEquals(worldOnlySnap, scope = GraphicsPresetApplyScope.ALL))
            assertFalse(photographyPreset.snapshot.approxEqualsAvatar(worldOnlySnap))
            assertFalse(worldOnlySnap.gpuSkinningEnabled)
            assertEquals(85_000, worldOnlySnap.maxAvatarComplexity)
            assertEquals(7, worldOnlySnap.maxNonImpostorAvatars)
            assertEquals(1.25f, worldOnlySnap.avatarLodFactor, 1e-4f)
            assertEquals(AvatarPbrMaterialsMode.BASE_COLOR_ONLY, worldOnlySnap.avatarPbrMaterialsMode)
            assertEquals(64f, worldOnlySnap.avatarDrawDistanceMeters, 1e-4f)
            assertEquals(12, worldOnlySnap.maxAttachmentsPerAvatar)
            assertEquals(0.35f, worldOnlySnap.avatarPhysicsDetail, 1e-4f)

            // Apply saved preset with ALL scope: both world and all 8 avatar fields are restored.
            host.applyGraphicsSnapshot(photographyPreset.snapshot, scope = GraphicsPresetApplyScope.ALL)
            val fullSnap = host.graphicsQualitySnapshot.value
            assertTrue(photographyPreset.snapshot.approxEquals(fullSnap, scope = GraphicsPresetApplyScope.ALL))
            assertTrue(photographyPreset.snapshot.approxEqualsAvatar(fullSnap))
            assertTrue(fullSnap.gpuSkinningEnabled)
            assertEquals(150_000, fullSnap.maxAvatarComplexity)
            assertEquals(18, fullSnap.maxNonImpostorAvatars)
            assertEquals(2.0f, fullSnap.avatarLodFactor, 1e-4f)
            assertEquals(AvatarPbrMaterialsMode.FULL, fullSnap.avatarPbrMaterialsMode)
            assertEquals(140f, fullSnap.avatarDrawDistanceMeters, 1e-4f)
            assertEquals(28, fullSnap.maxAttachmentsPerAvatar)
            assertEquals(0.8f, fullSnap.avatarPhysicsDetail, 1e-4f)
        } finally {
            host.close()
        }
    }
}
