package app.linkpoint.core

import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.UrlConnectionHttp
import app.linkpoint.core.scene.CameraRig
import app.linkpoint.core.scene.resolveRlvaFovBounds
import app.linkpoint.core.tools.RlvaAuditOutcome
import app.linkpoint.core.tools.RlvaCommandCategory
import app.linkpoint.core.tools.RlvaDebugSettingAllowlist
import app.linkpoint.core.tools.RlvaDebugSettingBridge
import app.linkpoint.core.tools.RlvaEffect
import app.linkpoint.core.tools.RlvaEngine
import app.linkpoint.core.tools.RlvaTrustPolicy
import app.linkpoint.core.tools.SUPPORTED_RESTRICTION_BEHAVIOURS
import app.linkpoint.core.tools.classifyRlvaCommandBehaviour
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.UUID

class RlvaCameraDebugHeightParityTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun `registry classifies new camera behaviours under CAMERA_AND_VISION and adjustheight under WORLD_AND_ENVIRONMENT`() {
        val newCameraBehaviours = listOf(
            "setcam",
            "setcam_distmin",
            "setcam_distmax",
            "setcam_fovmin",
            "setcam_fovmax",
            "setcam_unlock",
            "setcam_avdist",
            "setcam_textures",
            "camavdist",
            "camtextures",
        )
        for (behaviour in newCameraBehaviours) {
            assertTrue("$behaviour should be supported", behaviour in SUPPORTED_RESTRICTION_BEHAVIOURS)
            assertEquals(
                "$behaviour should be classified as CAMERA_AND_VISION",
                RlvaCommandCategory.CAMERA_AND_VISION,
                classifyRlvaCommandBehaviour(behaviour),
            )
        }
        assertEquals(
            RlvaCommandCategory.WORLD_AND_ENVIRONMENT,
            classifyRlvaCommandBehaviour("adjustheight"),
        )
    }

    @Test
    fun `setcam distance, unlock, fov radians, camavdist, and camtextures aggregate strictest limits`() {
        val rlva = RlvaEngine(enabled = true)
        val objA = UUID.randomUUID()
        val objB = UUID.randomUUID()

        val _ = rlva.processCommand(
            objA,
            "CollarA",
            "@setcam_distmin:2=n,setcam_distmax:12=n,setcam_fovmin:0.5=n,setcam_fovmax:1.5=n,setcam_unlock=n,camavdist:10=n,camtextures=n",
        )
        assertEquals(2f, rlva.minCameraDistanceMeters() ?: -1f, 1e-4f)
        assertEquals(12f, rlva.maxCameraDistanceMeters() ?: -1f, 1e-4f)
        assertEquals(0.5f, rlva.minCameraFovRadians() ?: -1f, 1e-4f)
        assertEquals(1.5f, rlva.maxCameraFovRadians() ?: -1f, 1e-4f)
        assertFalse(rlva.canUnlockCamera())
        assertEquals(10f, rlva.maxAvatarVisibleDistanceMeters() ?: -1f, 1e-4f)
        assertEquals(true, rlva.cameraTextureOverride()?.active)
        assertNull(rlva.cameraTextureOverride()?.textureId)

        val customTex = UUID.fromString("11111111-2222-3333-4444-555555555555")
        val _ = rlva.processCommand(
            objB,
            "CollarB",
            "@camdistmin:4=n,camdistmax:8=n,setcam_fovmin:0.7=n,setcam_fovmax:1.1=n,camavdist:3.5=n,camtextures:$customTex=n",
        )
        assertEquals(4f, rlva.minCameraDistanceMeters() ?: -1f, 1e-4f)
        assertEquals(8f, rlva.maxCameraDistanceMeters() ?: -1f, 1e-4f)
        assertEquals(0.7f, rlva.minCameraFovRadians() ?: -1f, 1e-4f)
        assertEquals(1.1f, rlva.maxCameraFovRadians() ?: -1f, 1e-4f)
        assertEquals(3.5f, rlva.maxAvatarVisibleDistanceMeters() ?: -1f, 1e-4f)
        assertEquals(customTex, rlva.cameraTextureOverride()?.textureId)

        // Release objB -> reverts to objA's limits
        rlva.releaseObject(objB)
        assertEquals(2f, rlva.minCameraDistanceMeters() ?: -1f, 1e-4f)
        assertEquals(12f, rlva.maxCameraDistanceMeters() ?: -1f, 1e-4f)
        assertEquals(0.5f, rlva.minCameraFovRadians() ?: -1f, 1e-4f)
        assertEquals(1.5f, rlva.maxCameraFovRadians() ?: -1f, 1e-4f)
        assertEquals(10f, rlva.maxAvatarVisibleDistanceMeters() ?: -1f, 1e-4f)
        assertNull(rlva.cameraTextureOverride()?.textureId)
    }

    @Test
    fun `setcam_avdist and setcam_textures aliases match camavdist and camtextures semantics and mixed aggregation`() {
        val rlva = RlvaEngine(enabled = true)
        val objA = UUID.randomUUID()
        val objB = UUID.randomUUID()
        val objC = UUID.randomUUID()

        val _ = rlva.processCommand(objA, "CollarA", "@setcam_avdist:10=n")
        assertEquals(10f, rlva.maxAvatarVisibleDistanceMeters() ?: -1f, 1e-4f)
        assertEquals(RlvaAuditOutcome.APPLIED, rlva.auditLog().first().outcome)

        // Mixed legacy + alias numeric aggregation picks the strictest (minimum) distance.
        val _ = rlva.processCommand(objB, "CollarB", "@camavdist:3.5=n")
        assertEquals(3.5f, rlva.maxAvatarVisibleDistanceMeters() ?: -1f, 1e-4f)

        // Bare @setcam_avdist=n resolves to 0f and overrides looser numeric distances.
        val _ = rlva.processCommand(objC, "CollarC", "@setcam_avdist=n")
        assertEquals(0f, rlva.maxAvatarVisibleDistanceMeters() ?: -1f, 1e-4f)

        // Releasing objects reverts step by step to the remaining strictest limit.
        rlva.releaseObject(objC)
        assertEquals(3.5f, rlva.maxAvatarVisibleDistanceMeters() ?: -1f, 1e-4f)
        rlva.releaseObject(objB)
        assertEquals(10f, rlva.maxAvatarVisibleDistanceMeters() ?: -1f, 1e-4f)
        rlva.releaseObject(objA)
        assertNull(rlva.maxAvatarVisibleDistanceMeters())

        // Negative, NaN, infinite, and non-numeric @setcam_avdist options are ignored.
        val _ = rlva.processCommand(
            objA,
            "CollarA",
            "@setcam_avdist:-5=n,setcam_avdist:NaN=n,setcam_avdist:Infinity=n,setcam_avdist:notanumber=n",
        )
        assertNull(rlva.maxAvatarVisibleDistanceMeters())
        rlva.releaseObject(objA)

        // Mixed texture override precedence: bare @setcam_textures=n + @camtextures:<uuid>=n.
        val texUuidA = UUID.fromString("11111111-2222-3333-4444-555555555555")
        val _ = rlva.processCommand(objA, "CollarA", "@setcam_textures=n")
        assertEquals(true, rlva.cameraTextureOverride()?.active)
        assertNull(rlva.cameraTextureOverride()?.textureId)

        val _ = rlva.processCommand(objB, "CollarB", "@camtextures:$texUuidA=n")
        assertEquals(true, rlva.cameraTextureOverride()?.active)
        assertEquals(texUuidA, rlva.cameraTextureOverride()?.textureId)

        rlva.releaseObject(objB)
        assertEquals(true, rlva.cameraTextureOverride()?.active)
        assertNull(rlva.cameraTextureOverride()?.textureId)

        rlva.releaseObject(objA)
        assertNull(rlva.cameraTextureOverride())

        // Mixed texture override precedence (reverse): bare @camtextures=n + @setcam_textures:<uuid>=n.
        val texUuidB = UUID.fromString("aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee")
        val _ = rlva.processCommand(objA, "CollarA", "@camtextures=n")
        val _ = rlva.processCommand(objB, "CollarB", "@setcam_textures:$texUuidB=n")
        assertEquals(true, rlva.cameraTextureOverride()?.active)
        assertEquals(texUuidB, rlva.cameraTextureOverride()?.textureId)

        rlva.releaseObject(objB)
        assertEquals(true, rlva.cameraTextureOverride()?.active)
        assertNull(rlva.cameraTextureOverride()?.textureId)

        rlva.releaseObject(objA)
        assertNull(rlva.cameraTextureOverride())
    }

    @Test
    fun `CameraRlvaFovLimits and CameraRig combine radian bounds with zoom factor bounds`() {
        val bounds = resolveRlvaFovBounds(
            minZoomFactor = 0.75f,
            maxZoomFactor = 2.0f,
            minFovRadians = 0.70f, // ~40.1 deg (stricter than 60/2 = 30 deg)
            maxFovRadians = 1.20f, // ~68.75 deg (stricter than 60/0.75 = 80 deg)
        )
        val expectedMinDeg = Math.toDegrees(0.70).toFloat()
        val expectedMaxDeg = Math.toDegrees(1.20).toFloat()
        assertEquals(expectedMinDeg, bounds.minFovDegrees, 0.05f)
        assertEquals(expectedMaxDeg, bounds.maxFovDegrees, 0.05f)

        val rig = CameraRig()
        rig.fovDegrees = 95f
        rig.applyDistanceLimits(
            minMeters = 2f,
            maxMeters = 10f,
            allowCameraUnlock = false,
            minZoomFactor = 0.75f,
            maxZoomFactor = 2.0f,
            minFovRadians = 0.70f,
            maxFovRadians = 1.20f,
        )
        assertEquals(expectedMaxDeg, rig.fovDegrees, 0.05f)

        rig.fovDegrees = 20f
        rig.applyDistanceLimits(
            minMeters = 2f,
            maxMeters = 10f,
            allowCameraUnlock = false,
            minZoomFactor = 0.75f,
            maxZoomFactor = 2.0f,
            minFovRadians = 0.70f,
            maxFovRadians = 1.20f,
        )
        assertEquals(expectedMinDeg, rig.fovDegrees, 0.05f)
    }

    @Test
    fun `setdebug and getdebug allowlist emits typed effects, rejects disallowed keys, and restores on clear or release`() {
        val writes = mutableListOf<Triple<UUID, String, String>>()
        val restores = mutableListOf<Pair<UUID, String>>()
        var restoreAllCalls = 0
        val fakeValues = mutableMapOf(
            RlvaDebugSettingAllowlist.RENDER_FAR_CLIP to "160",
            RlvaDebugSettingAllowlist.RENDER_RESOLUTION_DIVISOR to "1",
        )
        val bridge = object : RlvaDebugSettingBridge {
            override fun setDebugSetting(sourceObjectId: UUID, settingName: String, rawValue: String): Boolean {
                val canonical = RlvaDebugSettingAllowlist.canonicalKey(settingName) ?: return false
                writes += Triple(sourceObjectId, canonical, rawValue)
                fakeValues[canonical] = rawValue
                return true
            }

            override fun getDebugSetting(settingName: String): String? {
                val canonical = RlvaDebugSettingAllowlist.canonicalKey(settingName) ?: return null
                return fakeValues[canonical]
            }

            override fun restoreForObject(sourceObjectId: UUID, filter: String) {
                restores += sourceObjectId to filter
            }

            override fun restoreAll() {
                restoreAllCalls++
            }
        }

        val rlva = RlvaEngine(enabled = true).apply {
            debugSettingBridge = bridge
        }
        val objId = UUID.randomUUID()

        val setEffects = rlva.processCommand(
            objId,
            "HUD",
            "@setdebug_RenderFarClip:96=force,setdebug_RenderResolutionDivisor:2=force,getdebug_RenderFarClip=42",
        )
        assertEquals(3, setEffects.size)
        assertEquals(
            RlvaEffect.SetDebugSetting(objId, RlvaDebugSettingAllowlist.RENDER_FAR_CLIP, "96"),
            setEffects[0],
        )
        assertEquals(
            RlvaEffect.SetDebugSetting(objId, RlvaDebugSettingAllowlist.RENDER_RESOLUTION_DIVISOR, "2"),
            setEffects[1],
        )
        assertEquals(
            RlvaEffect.GetDebugSetting(42, RlvaDebugSettingAllowlist.RENDER_FAR_CLIP),
            setEffects[2],
        )

        // Disallowed / sensitive keys fail closed without emitting effects.
        val rejected = rlva.processCommand(
            objId,
            "HUD",
            "@setdebug_CustomGridUrl:https://evil.invalid=force,getdebug_AuthToken=42",
        )
        assertTrue(rejected.isEmpty())
        val recentOutcomes = rlva.auditLog().take(2)
        assertTrue(recentOutcomes.all { it.outcome == RlvaAuditOutcome.UNSUPPORTED })

        // @clear emits ClearDebugSettings effect.
        val clearEffects = rlva.processCommand(objId, "HUD", "@clear")
        assertTrue(clearEffects.any { it == RlvaEffect.ClearDebugSettings(objId, "") })

        // releaseObject and clearAll call bridge rollback hooks directly.
        rlva.releaseObject(objId)
        assertEquals(listOf(objId to ""), restores)

        rlva.clearAll()
        assertEquals(1, restoreAllCalls)
    }

    @Test
    fun `releaseObject removes debug setting tracking so released object does not remain tracked`() {
        val restores = mutableListOf<Pair<UUID, String>>()
        val rlva = RlvaEngine(enabled = true).apply {
            debugSettingBridge = object : RlvaDebugSettingBridge {
                override fun setDebugSetting(sourceObjectId: UUID, settingName: String, rawValue: String): Boolean = true

                override fun getDebugSetting(settingName: String): String? = null

                override fun restoreForObject(sourceObjectId: UUID, filter: String) {
                    restores += sourceObjectId to filter
                }

                override fun restoreAll() = Unit
            }
        }
        val objId = UUID.randomUUID()

        val setEffects = rlva.processCommand(objId, "HUD", "@setdebug_RenderFarClip:96=force")
        assertEquals(1, setEffects.size)
        assertTrue(objId in rlva.trackedObjectIds())

        rlva.releaseObject(objId)
        assertEquals(listOf(objId to ""), restores)
        assertFalse(objId in rlva.trackedObjectIds())
        assertFalse(rlva.releaseObjects(listOf(objId)))

        // Subsequent clear should not emit ClearDebugSettings for the already-released object.
        assertTrue(rlva.processCommand(objId, "", "@clear").isEmpty())
    }

    @Test
    fun `broad filtered clear setdebug prunes all debug keys and drops object tracking`() {
        val rlva = RlvaEngine(enabled = true)
        val objId = UUID.randomUUID()

        val setEffects = rlva.processCommand(
            objId,
            "",
            "@setdebug_RenderFarClip:96=force,setdebug_RenderGlow:0=force",
        )
        assertEquals(2, setEffects.size)
        assertTrue(objId in rlva.trackedObjectIds())

        val clearEffects = rlva.processCommand(objId, "", "@clear=setdebug")
        assertEquals(listOf(RlvaEffect.ClearDebugSettings(objId, "setdebug")), clearEffects)
        assertFalse(objId in rlva.trackedObjectIds())

        // Repeating the filtered clear after pruning emits nothing.
        assertTrue(rlva.processCommand(objId, "", "@clear=setdebug").isEmpty())
    }

    @Test
    fun `single-key filtered clear prunes matching key, ignores non-matching keys, and drops tracking when empty`() {
        val rlva = RlvaEngine(enabled = true)
        val objId = UUID.randomUUID()

        val _ = rlva.processCommand(objId, "", "@setdebug_RenderFarClip:96=force")
        assertTrue(objId in rlva.trackedObjectIds())

        // Non-matching allowlisted key filter does not emit ClearDebugSettings or drop tracking.
        assertTrue(rlva.processCommand(objId, "", "@clear=RenderGlow").isEmpty())
        assertTrue(objId in rlva.trackedObjectIds())

        // Matching single-key filter emits ClearDebugSettings and drops tracking when no keys remain.
        val clearEffects = rlva.processCommand(objId, "", "@clear=setdebug_RenderFarClip")
        assertEquals(
            listOf(RlvaEffect.ClearDebugSettings(objId, "setdebug_RenderFarClip")),
            clearEffects,
        )
        assertFalse(objId in rlva.trackedObjectIds())

        // Re-running the same single-key clear emits nothing.
        assertTrue(rlva.processCommand(objId, "", "@clear=RenderFarClip").isEmpty())
    }

    @Test
    fun `partial filtered clear keeps object tracked until last debug setting key is cleared`() {
        val rlva = RlvaEngine(enabled = true)
        val objId = UUID.randomUUID()

        val _ = rlva.processCommand(
            objId,
            "",
            "@setdebug_RenderFarClip:96=force,setdebug_RenderGlow:0=force",
        )
        assertTrue(objId in rlva.trackedObjectIds())

        // Clearing only RenderFarClip emits ClearDebugSettings but keeps objId tracked for RenderGlow.
        val firstClear = rlva.processCommand(objId, "", "@clear=RenderFarClip")
        assertEquals(listOf(RlvaEffect.ClearDebugSettings(objId, "RenderFarClip")), firstClear)
        assertTrue(objId in rlva.trackedObjectIds())

        // Clearing RenderFarClip a second time finds no matching tracked key and emits nothing.
        assertTrue(rlva.processCommand(objId, "", "@clear=RenderFarClip").isEmpty())
        assertTrue(objId in rlva.trackedObjectIds())

        // Clearing the final remaining key emits ClearDebugSettings and drops objId from tracking.
        val secondClear = rlva.processCommand(objId, "", "@clear=RenderGlow")
        assertEquals(listOf(RlvaEffect.ClearDebugSettings(objId, "RenderGlow")), secondClear)
        assertFalse(objId in rlva.trackedObjectIds())

        // Any subsequent clear emits nothing.
        assertTrue(rlva.processCommand(objId, "", "@clear=setdebug").isEmpty())
    }

    @Test
    fun `adjustheight parses distance, factor, delta, clamps bounds, resets on empty, and respects trust policy`() {
        val rlva = RlvaEngine(enabled = true)
        val objId = UUID.randomUUID()

        val e1 = rlva.processCommand(objId, "Shoes", "@adjustheight:0.25=force")
        assertEquals(listOf(RlvaEffect.AdjustHoverHeight(0.25f, objId)), e1)

        val e2 = rlva.processCommand(objId, "Shoes", "@adjustheight:0.5;2.0;-0.25=force")
        assertEquals(listOf(RlvaEffect.AdjustHoverHeight(0.75f, objId)), e2)

        // Clamped to +2.0m and -2.0m
        val eHigh = rlva.processCommand(objId, "Shoes", "@adjustheight:9.0=force")
        assertEquals(listOf(RlvaEffect.AdjustHoverHeight(2.0f, objId)), eHigh)
        val eLow = rlva.processCommand(objId, "Shoes", "@adjustheight:-9.0=force")
        assertEquals(listOf(RlvaEffect.AdjustHoverHeight(-2.0f, objId)), eLow)

        // Empty option resets to 0.0m
        val eReset = rlva.processCommand(objId, "Shoes", "@adjustheight=force")
        assertEquals(listOf(RlvaEffect.AdjustHoverHeight(0f, objId)), eReset)

        // Malformed option is rejected as UNSUPPORTED
        val eBad = rlva.processCommand(objId, "Shoes", "@adjustheight:notanumber=force")
        assertTrue(eBad.isEmpty())
        assertEquals(RlvaAuditOutcome.UNSUPPORTED, rlva.auditLog().first().outcome)

        // Blocked when WORLD_AND_ENVIRONMENT category is disabled in trust policy
        rlva.trustPolicy = RlvaTrustPolicy(
            allowedCategories = RlvaCommandCategory.entries.toSet() - RlvaCommandCategory.WORLD_AND_ENVIRONMENT,
        )
        val eBlocked = rlva.processCommand(objId, "Shoes", "@adjustheight:0.4=force")
        assertTrue(eBlocked.isEmpty())
        assertEquals(RlvaAuditOutcome.BLOCKED_BY_POLICY, rlva.auditLog().first().outcome)
    }

    @Test
    fun `ViewerSession dispatches AdjustHoverHeight and debug setting effects via RlvaEngine`() = runBlocking {
        val http = UrlConnectionHttp(EndpointPolicy.ALLOW_LOCAL)
        val scope = CoroutineScope(coroutineContext + SupervisorJob(coroutineContext[Job]))
        val session = createTestViewerSession(http, scope)
        try {
            val objId = UUID.randomUUID()
            val appliedDebug = mutableMapOf<String, String>()
            session.setRlvaEnabled(true)
            session.rlva.debugSettingBridge = object : RlvaDebugSettingBridge {
                override fun setDebugSetting(sourceObjectId: UUID, settingName: String, rawValue: String): Boolean {
                    appliedDebug[settingName] = rawValue
                    return true
                }

                override fun getDebugSetting(settingName: String): String? = appliedDebug[settingName] ?: "128"

                override fun restoreForObject(sourceObjectId: UUID, filter: String) {
                    appliedDebug.clear()
                }

                override fun restoreAll() {
                    appliedDebug.clear()
                }
            }

            val effects = session.rlva.processCommand(
                objId,
                "Heels",
                "@adjustheight:0.35=force,setdebug_RenderFarClip:96=force",
            )
            assertNotNull(effects)
            session.dispatchRlvaEffects(effects)

            assertEquals(0.35f, session.localHoverHeightOverride ?: -1f, 1e-4f)
            assertEquals("96", appliedDebug[RlvaDebugSettingAllowlist.RENDER_FAR_CLIP])

            val clearEffects = session.rlva.processCommand(objId, "Heels", "@clear")
            session.dispatchRlvaEffects(clearEffects)
            assertTrue(appliedDebug.isEmpty())
        } finally {
            scope.cancel()
        }
    }
}
