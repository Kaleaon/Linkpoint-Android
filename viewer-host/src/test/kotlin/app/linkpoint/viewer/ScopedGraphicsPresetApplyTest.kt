package app.linkpoint.viewer

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.scene.GovernorDegradationPriority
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
    fun `applyGraphicsSnapshot on saved preset respects WORLD_ONLY and ALL scopes across all 8 avatar settings`() {
        val host = createHost("saved_preset_scope")
        try {
            host.applyGraphicsPreset(GraphicsPreset.HIGH)
            host.setDrawDistanceMeters(220f)
            host.setGpuSkinningEnabled(true)
            host.setMaxAvatarComplexity(180_000)
            host.setMaxNonImpostorAvatars(24)
            host.setAvatarLodFactor(2.5f)
            host.setAvatarPbrMaterialsMode(AvatarPbrMaterialsMode.FULL)
            host.setAvatarDrawDistanceMeters(160f)
            host.setMaxAttachmentsPerAvatar(32)
            host.setAvatarPhysicsDetail(0.85f)
            assertTrue(host.saveGraphicsPreset("Photography"))
            val photography = host.savedGraphicsPresets.value.single { it.name == "Photography" }

            // Switch to different world settings and distinct custom values for all 8 avatar settings.
            host.applyGraphicsPreset(GraphicsPreset.LOW)
            host.setGpuSkinningEnabled(false)
            host.setMaxAvatarComplexity(95_000)
            host.setMaxNonImpostorAvatars(7)
            host.setAvatarLodFactor(1.25f)
            host.setAvatarPbrMaterialsMode(AvatarPbrMaterialsMode.BASE_COLOR_ONLY)
            host.setAvatarDrawDistanceMeters(48f)
            host.setMaxAttachmentsPerAvatar(12)
            host.setAvatarPhysicsDetail(0.35f)

            // Apply saved preset with WORLD_ONLY scope: world updates, all 8 avatar settings remain untouched.
            host.applyGraphicsSnapshot(photography.snapshot, scope = GraphicsPresetApplyScope.WORLD_ONLY)
            val worldOnlySnap = host.graphicsQualitySnapshot.value
            assertTrue(
                "World fields should match Photography saved preset",
                photography.snapshot.approxEquals(worldOnlySnap, scope = GraphicsPresetApplyScope.WORLD_ONLY),
            )
            assertFalse(
                "ALL scope should not match while custom avatar settings differ",
                photography.snapshot.approxEquals(worldOnlySnap, scope = GraphicsPresetApplyScope.ALL),
            )
            assertEquals(220f, worldOnlySnap.drawDistanceMeters, 1e-4f)
            assertFalse("gpuSkinningEnabled must be preserved", worldOnlySnap.gpuSkinningEnabled)
            assertEquals(95_000, worldOnlySnap.maxAvatarComplexity)
            assertEquals(7, worldOnlySnap.maxNonImpostorAvatars)
            assertEquals(1.25f, worldOnlySnap.avatarLodFactor, 1e-4f)
            assertEquals(AvatarPbrMaterialsMode.BASE_COLOR_ONLY, worldOnlySnap.avatarPbrMaterialsMode)
            assertEquals(48f, worldOnlySnap.avatarDrawDistanceMeters, 1e-4f)
            assertEquals(12, worldOnlySnap.maxAttachmentsPerAvatar)
            assertEquals(0.35f, worldOnlySnap.avatarPhysicsDetail, 1e-4f)

            // Apply saved preset with ALL scope: both world and all 8 avatar settings match Photography.
            host.applyGraphicsSnapshot(photography.snapshot, scope = GraphicsPresetApplyScope.ALL)
            val fullSnap = host.graphicsQualitySnapshot.value
            assertTrue(
                "ALL scope should match Photography saved preset after full apply",
                photography.snapshot.approxEquals(fullSnap, scope = GraphicsPresetApplyScope.ALL),
            )
            assertTrue(fullSnap.gpuSkinningEnabled)
            assertEquals(180_000, fullSnap.maxAvatarComplexity)
            assertEquals(24, fullSnap.maxNonImpostorAvatars)
            assertEquals(2.5f, fullSnap.avatarLodFactor, 1e-4f)
            assertEquals(AvatarPbrMaterialsMode.FULL, fullSnap.avatarPbrMaterialsMode)
            assertEquals(160f, fullSnap.avatarDrawDistanceMeters, 1e-4f)
            assertEquals(32, fullSnap.maxAttachmentsPerAvatar)
            assertEquals(0.85f, fullSnap.avatarPhysicsDetail, 1e-4f)
        } finally {
            host.close()
        }
    }

    @Test
    fun `governorDegradationPriority round-trips via snapshot and saved presets and applies only in ALL scope`() {
        val host = createHost("governor_priority_scope")
        try {
            host.applyGraphicsPreset(GraphicsPreset.HIGH)
            host.setGovernorDegradationPriority(GovernorDegradationPriority.PROTECT_AVATARS)
            assertEquals(
                GovernorDegradationPriority.PROTECT_AVATARS,
                host.graphicsQualitySnapshot.value.governorDegradationPriority,
            )
            assertEquals(
                "Changing governorDegradationPriority must still match built-in HIGH in WORLD_ONLY scope",
                GraphicsPreset.HIGH,
                WorldRenderOptimization.matchingPreset(host.graphicsQualitySnapshot.value, GraphicsPresetApplyScope.WORLD_ONLY),
            )
            assertNull(
                "Changing governorDegradationPriority away from DEFAULT must no longer match built-in HIGH in ALL scope",
                WorldRenderOptimization.matchingPreset(host.graphicsQualitySnapshot.value, GraphicsPresetApplyScope.ALL),
            )
            assertTrue(host.saveGraphicsPreset("Crowd"))
            val crowd = host.savedGraphicsPresets.value.single { it.name == "Crowd" }
            assertEquals(GovernorDegradationPriority.PROTECT_AVATARS, crowd.snapshot.governorDegradationPriority)

            // Applying built-in LOW with WORLD_ONLY must preserve PROTECT_AVATARS.
            host.applyGraphicsPreset(GraphicsPreset.LOW, scope = GraphicsPresetApplyScope.WORLD_ONLY)
            assertEquals(GovernorDegradationPriority.PROTECT_AVATARS, host.governorDegradationPriority.value)
            assertEquals(GraphicsPreset.LOW.drawDistanceMeters, host.graphicsQualitySnapshot.value.drawDistanceMeters, 1e-4f)

            // Switch to LOW + PROTECT_WORLD with distinct avatar complexity.
            host.applyGraphicsPreset(GraphicsPreset.LOW)
            host.setGovernorDegradationPriority(GovernorDegradationPriority.PROTECT_WORLD)
            host.setMaxAvatarComplexity(95_000)

            // AVATAR_ONLY must keep PROTECT_WORLD and world settings untouched while updating avatar settings.
            host.applyGraphicsSnapshot(crowd.snapshot, scope = GraphicsPresetApplyScope.AVATAR_ONLY)
            val avatarOnlySnap = host.graphicsQualitySnapshot.value
            assertEquals(GovernorDegradationPriority.PROTECT_WORLD, host.governorDegradationPriority.value)
            assertEquals(GovernorDegradationPriority.PROTECT_WORLD, avatarOnlySnap.governorDegradationPriority)
            assertEquals(GraphicsPreset.LOW.drawDistanceMeters, avatarOnlySnap.drawDistanceMeters, 1e-4f)
            assertEquals(crowd.snapshot.maxAvatarComplexity, avatarOnlySnap.maxAvatarComplexity)

            // WORLD_ONLY must update world settings while keeping PROTECT_WORLD and custom avatar complexity untouched.
            host.setMaxAvatarComplexity(88_000)
            host.applyGraphicsSnapshot(crowd.snapshot, scope = GraphicsPresetApplyScope.WORLD_ONLY)
            val worldOnlySnap = host.graphicsQualitySnapshot.value
            assertEquals(GovernorDegradationPriority.PROTECT_WORLD, host.governorDegradationPriority.value)
            assertEquals(GovernorDegradationPriority.PROTECT_WORLD, worldOnlySnap.governorDegradationPriority)
            assertEquals(GraphicsPreset.HIGH.drawDistanceMeters, worldOnlySnap.drawDistanceMeters, 1e-4f)
            assertEquals(88_000, worldOnlySnap.maxAvatarComplexity)

            // ALL scope must restore Crowd's PROTECT_AVATARS along with world and avatar fields.
            host.applyGraphicsSnapshot(crowd.snapshot, scope = GraphicsPresetApplyScope.ALL)
            val allSnap = host.graphicsQualitySnapshot.value
            assertEquals(GovernorDegradationPriority.PROTECT_AVATARS, host.governorDegradationPriority.value)
            assertEquals(GovernorDegradationPriority.PROTECT_AVATARS, allSnap.governorDegradationPriority)
            assertEquals(crowd.snapshot.maxAvatarComplexity, allSnap.maxAvatarComplexity)

            // Reset to recommended (ALL scope) restores governorDegradationPriority to DEFAULT.
            host.resetGraphicsToRecommended()
            assertEquals(GovernorDegradationPriority.DEFAULT, host.governorDegradationPriority.value)
            assertEquals(GovernorDegradationPriority.DEFAULT, host.graphicsQualitySnapshot.value.governorDegradationPriority)
        } finally {
            host.close()
        }
    }
}
