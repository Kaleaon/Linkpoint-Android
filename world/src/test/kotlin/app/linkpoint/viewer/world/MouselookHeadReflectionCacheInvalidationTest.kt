package app.linkpoint.viewer.world

import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.diagnostics.MouselookSelfVisibility
import app.linkpoint.core.diagnostics.RenderDebugFilter
import app.linkpoint.core.scene.AvatarTextureSlots
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.world.gles.GlesDrawItem
import app.linkpoint.viewer.world.gles.GlesPlanarReflectionCullingState
import app.linkpoint.viewer.world.gles.RetainedGlesDrawCache
import app.linkpoint.viewer.world.gles.filterDrawItemsForMainPass
import app.linkpoint.viewer.world.gles.shouldRetainMouselookHeadForReflections
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * Pure-Kotlin JVM unit tests for mouselook classic-avatar head reflection retention tracking
 * in [shouldRetainMouselookHeadForReflections], [RetainedGlesDrawCache] invalidation on
 * reflection pass transitions, and [filterDrawItemsForMainPass] zero-copy recovery.
 */
class MouselookHeadReflectionCacheInvalidationTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private val identity = floatArrayOf(
        1f, 0f, 0f, 0f,
        0f, 1f, 0f, 0f,
        0f, 0f, 1f, 0f,
        0f, 0f, 0f, 1f,
    )

    private fun drawItem(
        id: Long,
        mesh: String,
        reflectionOnly: Boolean = false,
    ): GlesDrawItem<String> = GlesDrawItem(
        localId = id,
        mesh = mesh,
        modelMatrix = identity,
        textureGlId = 1,
        colorR = 1f,
        colorG = 1f,
        colorB = 1f,
        colorA = 1f,
        isTransparent = false,
        distSq = 4f,
        reflectionOnly = reflectionOnly,
    )

    private fun buildSelfAvatarItems(retainHeadForReflections: Boolean): List<GlesDrawItem<String>> = buildList {
        add(drawItem(id = 100L, mesh = "torso", reflectionOnly = false))
        if (retainHeadForReflections) {
            add(drawItem(id = 100L, mesh = "head", reflectionOnly = true))
            add(drawItem(id = 100L, mesh = "eyes", reflectionOnly = true))
        }
    }

    @Test
    fun predicateReturnsTrueOnlyForHideHeadOnlyMouselookWithoutIsolationAndWithActiveReflectionPass() {
        for (isMouselook in listOf(false, true)) {
            for (visibility in MouselookSelfVisibility.entries) {
                for (isolatedLocalId in listOf<Long?>(null, 42L)) {
                    for (hasAnyActivePass in listOf(false, true)) {
                        val expected =
                            isMouselook &&
                                visibility == MouselookSelfVisibility.HIDE_HEAD_ONLY &&
                                isolatedLocalId == null &&
                                hasAnyActivePass
                        val actual = shouldRetainMouselookHeadForReflections(
                            isMouselook = isMouselook,
                            mouselookSelfVisibility = visibility,
                            isolatedLocalId = isolatedLocalId,
                            hasAnyActiveReflectionPass = hasAnyActivePass,
                        )
                        assertEquals(
                            "Mismatch for isMouselook=$isMouselook, visibility=$visibility, " +
                                "isolatedLocalId=$isolatedLocalId, hasAnyActivePass=$hasAnyActivePass",
                            expected,
                            actual,
                        )

                        // Verify parity with RenderDebugFilter.shouldHideClassicAvatarSlotInMouselook.
                        val filter = RenderDebugFilter(
                            mouselookSelfVisibility = visibility,
                            isolatedLocalId = isolatedLocalId,
                        )
                        val hidesHead = filter.shouldHideClassicAvatarSlotInMouselook(
                            isSelfAvatar = true,
                            bakedSlot = AvatarTextureSlots.HEAD_BAKED,
                            isMouselook = isMouselook,
                        )
                        assertEquals(hidesHead && hasAnyActivePass, actual)
                    }
                }
            }
        }
    }

    @Test
    fun reflectionTransitionsInvalidateStationaryDrawCacheAndRestoreZeroCopyMainPassFiltering() {
        val cache = RetainedGlesDrawCache<String>()
        val mainPassScratch = ArrayList<GlesDrawItem<String>>()
        var lastRetain = false

        fun syncFlag(hasAnyActivePass: Boolean): Boolean {
            val current = shouldRetainMouselookHeadForReflections(
                isMouselook = true,
                mouselookSelfVisibility = MouselookSelfVisibility.HIDE_HEAD_ONLY,
                isolatedLocalId = null,
                hasAnyActiveReflectionPass = hasAnyActivePass,
            )
            if (current != lastRetain) {
                lastRetain = current
                cache.invalidate()
            }
            return current
        }

        // Frame 1: Mouselook with no active reflection pass -> head omitted, zero-copy main pass.
        val retain1 = syncFlag(hasAnyActivePass = false)
        assertFalse(retain1)
        val buckets1 = cache.getOrRebuild(1L, true, 0f, 0f, 0f, hasPendingTextures = false) {
            buildSelfAvatarItems(retain1)
        }
        assertEquals(1L, cache.rebuildCount)
        assertFalse(cache.isDirty)
        assertEquals(listOf("torso"), buckets1.opaque.map { it.mesh })
        val main1 = filterDrawItemsForMainPass(buckets1.opaque, emptySet(), mainPassScratch)
        assertSame("Expected zero-copy fast path when no reflectionOnly items are cached", buckets1.opaque, main1)

        // Frame 2: Stationary camera turns toward water/mirror/probe (false -> true).
        val retain2 = syncFlag(hasAnyActivePass = true)
        assertTrue(retain2)
        assertTrue("Cache must mark dirty on false -> true reflection transition", cache.isDirty)
        val buckets2 = cache.getOrRebuild(1L, true, 0f, 0f, 0f, hasPendingTextures = false) {
            buildSelfAvatarItems(retain2)
        }
        assertEquals(2L, cache.rebuildCount)
        assertFalse(cache.isDirty)
        assertEquals(setOf("torso", "head", "eyes"), buckets2.opaque.map { it.mesh }.toSet())
        val main2 = filterDrawItemsForMainPass(buckets2.opaque, emptySet(), mainPassScratch)
        assertNotSame("Main pass must filter out reflectionOnly head faces", buckets2.opaque, main2)
        assertEquals(listOf("torso"), main2.map { it.mesh })

        // Frame 3: Steady active reflection pass reuses cache without rebuilding.
        val retain3 = syncFlag(hasAnyActivePass = true)
        assertTrue(retain3)
        assertFalse(cache.isDirty)
        val buckets3 = cache.getOrRebuild(1L, true, 0f, 0f, 0f, hasPendingTextures = false) {
            error("Steady frame must reuse RetainedGlesDrawCache")
        }
        assertEquals(2L, cache.rebuildCount)
        assertEquals(1L, cache.reuseHits)
        assertSame(buckets2, buckets3)

        // Frame 4: Stationary camera turns away from reflection pass (true -> false).
        val retain4 = syncFlag(hasAnyActivePass = false)
        assertFalse(retain4)
        assertTrue("Cache must mark dirty on true -> false reflection transition", cache.isDirty)
        val buckets4 = cache.getOrRebuild(1L, true, 0f, 0f, 0f, hasPendingTextures = false) {
            buildSelfAvatarItems(retain4)
        }
        assertEquals(3L, cache.rebuildCount)
        assertFalse(cache.isDirty)
        assertEquals(listOf("torso"), buckets4.opaque.map { it.mesh })
        val main4 = filterDrawItemsForMainPass(buckets4.opaque, emptySet(), mainPassScratch)
        assertSame(
            "Zero-copy fast path must resume after stale reflectionOnly items are cleared",
            buckets4.opaque,
            main4,
        )
    }

    @Test
    fun reflectionPassToggleDoesNotInvalidateCacheOutsideHideHeadOnlyMouselook() {
        val nonTriggerCases = listOf(
            Triple(false, MouselookSelfVisibility.HIDE_HEAD_ONLY, null),
            Triple(true, MouselookSelfVisibility.HIDE_ALL, null),
            Triple(true, MouselookSelfVisibility.SHOW_ALL, null),
            Triple(true, MouselookSelfVisibility.HIDE_HEAD_ONLY, 999L),
        )
        for ((isMouselook, visibility, isolatedLocalId) in nonTriggerCases) {
            val cache = RetainedGlesDrawCache<String>()
            var lastRetain = false
            val _ = cache.getOrRebuild(1L, true, 0f, 0f, 0f, hasPendingTextures = false) {
                listOf(drawItem(id = 100L, mesh = "torso"))
            }
            assertFalse(cache.isDirty)

            for (hasActivePass in listOf(true, false, true)) {
                val current = shouldRetainMouselookHeadForReflections(
                    isMouselook = isMouselook,
                    mouselookSelfVisibility = visibility,
                    isolatedLocalId = isolatedLocalId,
                    hasAnyActiveReflectionPass = hasActivePass,
                )
                assertFalse(current)
                if (current != lastRetain) {
                    lastRetain = current
                    cache.invalidate()
                }
                assertFalse(
                    "Unexpected cache invalidation for isMouselook=$isMouselook, visibility=$visibility, " +
                        "isolatedLocalId=$isolatedLocalId, hasActivePass=$hasActivePass",
                    cache.isDirty,
                )
            }
            assertEquals(1L, cache.rebuildCount)
        }
    }

    @Test
    fun cullingStateActivePassTransitionsDriveRetentionAndContextLossReset() {
        val culling = GlesPlanarReflectionCullingState()
        assertFalse(culling.hasAnyActivePass)
        assertFalse(
            shouldRetainMouselookHeadForReflections(
                isMouselook = true,
                mouselookSelfVisibility = MouselookSelfVisibility.HIDE_HEAD_ONLY,
                isolatedLocalId = null,
                hasAnyActiveReflectionPass = culling.hasAnyActivePass,
            ),
        )

        culling.updateLocalProbeVolume(
            eligible = true,
            probeLocalId = 7L,
            probeCenter = Vec3(128f, 128f, 25f),
            probeScale = Vec3(16f, 16f, 16f),
            drawDistanceMeters = 128f,
        )
        assertTrue(culling.hasAnyActivePass)
        assertTrue(
            shouldRetainMouselookHeadForReflections(
                isMouselook = true,
                mouselookSelfVisibility = MouselookSelfVisibility.HIDE_HEAD_ONLY,
                isolatedLocalId = null,
                hasAnyActiveReflectionPass = culling.hasAnyActivePass,
            ),
        )

        // Context-loss reset clears active reflection passes back to false.
        culling.reset()
        assertFalse(culling.hasAnyActivePass)
        assertFalse(
            shouldRetainMouselookHeadForReflections(
                isMouselook = true,
                mouselookSelfVisibility = MouselookSelfVisibility.HIDE_HEAD_ONLY,
                isolatedLocalId = null,
                hasAnyActiveReflectionPass = culling.hasAnyActivePass,
            ),
        )
    }
}
