package app.linkpoint.viewer.world

import app.linkpoint.core.diagnostics.RenderDebugFilter
import app.linkpoint.core.diagnostics.RenderMetadataOverlay
import app.linkpoint.core.scene.AvatarRig
import app.linkpoint.core.scene.CameraPose
import app.linkpoint.core.scene.LightParams
import app.linkpoint.core.scene.MeshFace
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.ReflectionProbeParams
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SculptInfo
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.world.gles.GlesRenderMetadataOverlayPlanCache
import app.linkpoint.viewer.world.shared.GpuMemoryBreakdown
import app.linkpoint.viewer.world.shared.ProjectedWorldLabelKind
import app.linkpoint.viewer.world.shared.RenderMetadataOverlayCollector
import app.linkpoint.viewer.world.shared.RenderMetadataOverlayFramePlan
import app.linkpoint.viewer.world.shared.RenderMetadataOverlayStrings
import app.linkpoint.viewer.world.shared.RenderMetadataRaycastSample
import app.linkpoint.viewer.world.shared.SharedProjectedWorldLabelCoordinator
import app.linkpoint.viewer.world.shared.WorldLabelProjector
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale
import java.util.UUID

class RenderMetadataOverlayCollectorAndLifecycleTest {

    @Test
    fun collectorReturnsEmptyPlanWithZeroWorkWhenNoGeometryFlagsAreActive() {
        val scene = SceneStore()
        scene.putForTest(
            SimObject(
                localId = 1L,
                fullId = UUID(0L, 1L),
                position = Vec3(5f, 0f, 0f),
                scale = Vec3(1f, 1f, 1f),
            ),
        )
        val emptyMaskPlan = RenderMetadataOverlayCollector.collect(
            scene = scene,
            cameraPos = Vec3.ZERO,
            cameraForward = Vec3(1f, 0f, 0f),
            effectiveMask = 0,
            maxRangeMeters = 48f,
        )
        assertSame(RenderMetadataOverlayFramePlan.EMPTY, emptyMaskPlan)

        val labelOnlyPlan = RenderMetadataOverlayCollector.collect(
            scene = scene,
            cameraPos = Vec3.ZERO,
            cameraForward = Vec3(1f, 0f, 0f),
            effectiveMask = RenderMetadataOverlay.PROJECTED_LABEL_MASK,
            maxRangeMeters = 48f,
        )
        assertSame(RenderMetadataOverlayFramePlan.EMPTY, labelOnlyPlan)
    }

    @Test
    fun collectorBuildsAllSeven3DOverlayBatchesAndRespectsMobileCaps() {
        val scene = SceneStore()
        val meshAssetId = UUID.fromString("00000000-0000-0000-0000-000000000042")

        // 1. Prim + Mesh objects near camera
        for (i in 1..10) {
            scene.putForTest(
                SimObject(
                    localId = i.toLong(),
                    fullId = UUID(0L, i.toLong()),
                    position = Vec3(i * 2f, 0f, 0f),
                    scale = Vec3(1f, 1f, 1f),
                    sculpt = if (i == 1) SculptInfo(meshAssetId, 5) else null,
                ),
            )
        }

        // 2. Avatar near camera
        val avatarLocalId = 100L
        scene.putForTest(
            SimObject(
                localId = avatarLocalId,
                fullId = UUID(0L, avatarLocalId),
                pcode = PCode.AVATAR,
                position = Vec3(4f, 1f, 0f),
                scale = Vec3(0.5f, 0.5f, 1.8f),
            ),
        )

        // 3. Local point light + spotlight
        scene.putForTest(
            SimObject(
                localId = 200L,
                fullId = UUID(0L, 200L),
                position = Vec3(6f, 2f, 2f),
                scale = Vec3(0.5f, 0.5f, 0.5f),
                light = LightParams(
                    colorR = 1f,
                    colorG = 0.9f,
                    colorB = 0.7f,
                    intensity = 1f,
                    radius = 5f,
                    falloff = 1f,
                    cutoff = 0.01f,
                ),
            ),
        )

        // 4. Reflection probe (box volume)
        scene.putForTest(
            SimObject(
                localId = 300L,
                fullId = UUID(0L, 300L),
                position = Vec3(8f, -1f, 1f),
                scale = Vec3(4f, 4f, 4f),
                reflectionProbe = ReflectionProbeParams(
                    ambiance = 0.5f,
                    clipDistance = 0.1f,
                    isBox = true,
                ),
            ),
        )

        val pose = AvatarRig.computePose(1.8f)
        val syntheticMeshFace = MeshFace(
            faceIndex = 0,
            positions = floatArrayOf(
                0f, 0f, 0f,
                1f, 0f, 0f,
                0f, 1f, 0f,
            ),
            normals = floatArrayOf(
                0f, 0f, 1f,
                0f, 0f, 1f,
                0f, 0f, 1f,
            ),
            uvs = floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f),
            indices = intArrayOf(0, 1, 2),
        )

        val plan = RenderMetadataOverlayCollector.collect(
            scene = scene,
            cameraPos = Vec3.ZERO,
            cameraForward = Vec3(1f, 0f, 0f),
            effectiveMask = RenderMetadataOverlay.GEOMETRY_3D_MASK,
            maxRangeMeters = 48f,
            avatarPoseProvider = { if (it == avatarLocalId) pose else null },
            meshFacesProvider = { obj ->
                if (obj.sculpt?.assetId == meshAssetId) listOf(syntheticMeshFace) else null
            },
            lastRaycast = RenderMetadataRaycastSample(
                origin = Vec3(0f, 0f, 1f),
                hitPoint = Vec3(2f, 0f, 1f),
                hitNormal = Vec3(-1f, 0f, 0f),
            ),
            maxObjects = 4,
            maxTotalNormalNeedles = 10,
        )

        assertFalse(plan.isEmpty)
        assertTrue(plan.collectedObjectCount <= 4)
        assertTrue(plan.collectedNormalNeedleCount in 1..10)
        assertEquals(1, plan.collectedAvatarCount)
        assertEquals(1, plan.collectedLightCount)
        assertEquals(1, plan.collectedProbeCount)

        val producedOverlays = plan.batches.map { it.overlay }.toSet()
        assertEquals(
            setOf(
                RenderMetadataOverlay.BOUNDING_BOXES,
                RenderMetadataOverlay.SURFACE_NORMALS,
                RenderMetadataOverlay.AVATAR_JOINTS,
                RenderMetadataOverlay.COLLISION_SKELETON,
                RenderMetadataOverlay.LIGHTS,
                RenderMetadataOverlay.REFLECTION_PROBES,
                RenderMetadataOverlay.RAYCAST,
            ),
            producedOverlays,
        )
        for (batch in plan.batches) {
            assertTrue("Expected positive segments for ${batch.overlay}", batch.segmentCount > 0)
            assertEquals(batch.segmentCount * 2, batch.vertexCount)
            assertTrue(batch.endpoints.size >= batch.segmentCount * 6)
        }
    }

    @Test
    fun projectedMetadataLabelsFormatProjectAndPruneImmediatelyWhenDisabled() {
        val scene = SceneStore()
        scene.putForTest(
            SimObject(
                localId = 77L,
                fullId = UUID(0L, 77L),
                position = Vec3(8f, 0f, 0f),
                rotation = Quat.IDENTITY,
                scale = Vec3(2f, 2f, 2f),
            ),
        )

        val formatted = RenderMetadataOverlayCollector.formatProjectedMetadataText(
            obj = scene.get(77L)!!,
            effectiveMask = RenderMetadataOverlay.PROJECTED_LABEL_MASK,
            distanceMeters = 8f,
        )
        assertNotNull(formatted)
        assertTrue(formatted!!.contains("LOD "))
        assertTrue(formatted.contains("tris"))
        assertTrue(formatted.contains("px/m"))

        assertNull(
            RenderMetadataOverlayCollector.formatProjectedMetadataText(
                obj = scene.get(77L)!!,
                effectiveMask = RenderMetadataOverlay.BOUNDING_BOXES.bit,
                distanceMeters = 8f,
            ),
        )

        val coordinator = SharedProjectedWorldLabelCoordinator()
        coordinator.showWorldHoverTextLabels = false
        coordinator.showHudHoverTextLabels = false
        coordinator.showAvatarNameplateLabels = false
        coordinator.showChatBubbleLabels = false
        coordinator.showSpatialPinLabels = false
        coordinator.renderMetadataMask = RenderMetadataOverlay.LOD_INFO.bit or RenderMetadataOverlay.TRIANGLE_COUNT.bit
        coordinator.renderMetadataRangeMeters = 32f

        val cameraPose = CameraPose(
            eye = Vec3(0f, 0f, 0f),
            center = Vec3(10f, 0f, 0f),
            up = Vec3(0f, 0f, 1f),
        )
        coordinator.update(
            scene = scene,
            selfAvatarId = null,
            knownNameProvider = { null },
            pose = cameraPose,
            fovDegrees = 60f,
            nearPlane = 0.1f,
            farPlane = 128f,
            selfLocalId = null,
            viewportWidth = 1080,
            viewportHeight = 720,
            nowNanos = 1_000_000_000L,
            destroyed = false,
            cubemapPoseOverride = null,
            stereoPreviewEnabled = false,
            lastStereoEyes = null,
        )

        val projected = coordinator.projectedWorldLabels.value
        assertEquals(1, projected.size)
        assertEquals(ProjectedWorldLabelKind.RENDER_METADATA, projected[0].kind)
        assertTrue(projected[0].text.contains("LOD "))
        assertTrue(projected[0].text.contains("tris"))

        // Disabling metadata label flags immediately prunes published RENDER_METADATA labels.
        coordinator.renderMetadataMask = 0
        assertTrue(coordinator.projectedWorldLabels.value.isEmpty())

        // Direct WorldLabelProjector call also returns empty when mask is 0.
        val directEmpty = WorldLabelProjector.projectLabels(
            scene = scene,
            selfAvatarId = null,
            knownNameProvider = { null },
            pose = cameraPose,
            fovDegrees = 60f,
            nearPlane = 0.1f,
            farPlane = 128f,
            selfLocalId = null,
            width = 1080,
            height = 720,
            showHoverText = false,
            showAvatarNameplates = false,
            allowAvatarNames = false,
            renderMetadataMask = 0,
        )
        assertTrue(directEmpty.isEmpty())
    }

    @Test
    fun glesPlanCacheReusesWithinThrottleWindowAndGpuBreakdownAccountsOverlayBytes() {
        val cache = GlesRenderMetadataOverlayPlanCache()
        var buildCount = 0
        val dummyPlan = RenderMetadataOverlayFramePlan(
            batches = emptyList(),
            signature = 123L,
            totalSegmentCount = 0,
            collectedObjectCount = 0,
            collectedNormalNeedleCount = 0,
            collectedAvatarCount = 0,
            collectedLightCount = 0,
            collectedProbeCount = 0,
        )
        val first = cache.resolve(
            nowNanos = 1_000_000_000L,
            sceneVersion = 1L,
            effectiveMask = RenderMetadataOverlay.BOUNDING_BOXES.bit,
            cameraPos = Vec3.ZERO,
            effectiveRangeMeters = 48f,
        ) {
            buildCount++
            dummyPlan
        }
        val second = cache.resolve(
            nowNanos = 1_050_000_000L,
            sceneVersion = 1L,
            effectiveMask = RenderMetadataOverlay.BOUNDING_BOXES.bit,
            cameraPos = Vec3(0.1f, 0f, 0f),
            effectiveRangeMeters = 48f,
        ) {
            buildCount++
            dummyPlan
        }
        assertSame(first, second)
        assertEquals(1, buildCount)

        // Mask change invalidates immediately.
        val _ = cache.resolve(
            nowNanos = 1_060_000_000L,
            sceneVersion = 1L,
            effectiveMask = RenderMetadataOverlay.LIGHTS.bit,
            cameraPos = Vec3(0.1f, 0f, 0f),
            effectiveRangeMeters = 48f,
        ) {
            buildCount++
            dummyPlan
        }
        assertEquals(2, buildCount)

        cache.reset()
        assertNull(cache.cachedPlan)

        val breakdown = GpuMemoryBreakdown.populate(
            out = GpuMemoryBreakdown(),
            cachedTextureBytes = 0L,
            mediaTextureBytes = 0L,
            sharedGeometryCacheBytes = 100L,
            ownedDrawnGeometryBytes = 0L,
            environmentGeometryBytes = 0L,
            waterPrimGeometryBytes = 0L,
            parcelOverlayGeometryBytes = 0L,
            physicsOverlayGeometryBytes = 200L,
            renderMetadataOverlayGeometryBytes = 384L,
            hudGeometryBytes = 0L,
            shadowTargetBytes = 0L,
            postTargetBytes = 0L,
            waterReflectionTargetBytes = 0L,
        )
        assertEquals(684L, breakdown.geometryBytes)
        assertEquals(684L, breakdown.totalBytes)
        assertEquals(64f, RenderDebugFilter.DEFAULT_RENDER_METADATA_RANGE_METERS, 0.001f)
    }

    @Test
    fun formatTriangleCountAndProjectedMetadataRespectLocaleAndTemplates() {
        val arLocale = Locale.forLanguageTag("ar")
        val obj = SimObject(
            localId = 88L,
            fullId = UUID(0L, 88L),
            position = Vec3(8f, 0f, 0f),
            rotation = Quat.IDENTITY,
            scale = Vec3(2f, 2f, 2f),
        )

        // Default fallback strings across locales
        assertEquals("0 tris", RenderMetadataOverlayCollector.formatTriangleCount(-10, locale = Locale.US))
        assertEquals("1 tri", RenderMetadataOverlayCollector.formatTriangleCount(1, locale = Locale.US))
        assertEquals("256 tris", RenderMetadataOverlayCollector.formatTriangleCount(256, locale = Locale.US))
        assertEquals("1.5k tris", RenderMetadataOverlayCollector.formatTriangleCount(1_500, locale = Locale.US))
        assertEquals("1,5k tris", RenderMetadataOverlayCollector.formatTriangleCount(1_500, locale = Locale.GERMANY))
        assertEquals(
            String.format(arLocale, "%1\$sk tris", String.format(arLocale, "%.1f", 1.5f)),
            RenderMetadataOverlayCollector.formatTriangleCount(1_500, locale = arLocale),
        )

        // Localized German templates
        val deStrings = RenderMetadataOverlayStrings(
            lodTemplate = "Detailstufe %1\$s",
            lodHigh = "3 (Hoch)",
            lodMed = "2 (Mittel)",
            lodLow = "1 (Niedrig)",
            lodMin = "0 (Minimum)",
            trianglesFormatter = { count -> String.format(Locale.GERMANY, "%1\$d Dreiecke", count) },
            trianglesThousandsTemplate = "%1\$sk Dreiecke",
            textureDensityTemplate = "%1\$d px/m",
        )
        assertEquals(
            "1,5k Dreiecke",
            RenderMetadataOverlayCollector.formatTriangleCount(1_500, strings = deStrings, locale = Locale.GERMANY),
        )
        val formattedDe = RenderMetadataOverlayCollector.formatProjectedMetadataText(
            obj = obj,
            effectiveMask = RenderMetadataOverlay.PROJECTED_LABEL_MASK,
            distanceMeters = 8f,
            triangleCount = 1_500,
            texturePixelsPerMeter = 256f,
            strings = deStrings,
            locale = Locale.GERMANY,
        )
        assertEquals("Detailstufe 3 (Hoch) · 1,5k Dreiecke · 256 px/m", formattedDe)

        // Localized Arabic templates
        val arStrings = RenderMetadataOverlayStrings(
            lodTemplate = "مستوى التفاصيل %1\$s",
            lodHigh = "3 (عالي)",
            lodMed = "2 (متوسط)",
            lodLow = "1 (منخفض)",
            lodMin = "0 (أدنى)",
            trianglesFormatter = { count -> String.format(arLocale, "%1\$d مثلث", count) },
            trianglesThousandsTemplate = "%1\$s ألف مثلث",
            textureDensityTemplate = "%1\$d بكسل/م",
        )
        val expectedArTris = String.format(arLocale, "%1\$s ألف مثلث", String.format(arLocale, "%.1f", 1.5f))
        assertEquals(
            expectedArTris,
            RenderMetadataOverlayCollector.formatTriangleCount(1_500, strings = arStrings, locale = arLocale),
        )
        val formattedAr = RenderMetadataOverlayCollector.formatProjectedMetadataText(
            obj = obj,
            effectiveMask = RenderMetadataOverlay.PROJECTED_LABEL_MASK,
            distanceMeters = 8f,
            triangleCount = 1_500,
            texturePixelsPerMeter = 256f,
            strings = arStrings,
            locale = arLocale,
        )
        val expectedArDensity = String.format(arLocale, "%1\$d بكسل/م", 256)
        assertEquals("مستوى التفاصيل 3 (عالي) · $expectedArTris · $expectedArDensity", formattedAr)
    }
}
