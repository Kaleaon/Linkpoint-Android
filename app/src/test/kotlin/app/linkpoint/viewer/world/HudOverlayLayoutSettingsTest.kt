package app.linkpoint.viewer.world

import app.linkpoint.viewer.data.Hud2dClusterId
import app.linkpoint.viewer.data.Hud2dClusterPosition
import app.linkpoint.viewer.data.HudOverlayLayoutSettings
import app.linkpoint.viewer.data.HudOverlayPaddingPreset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HudOverlayLayoutSettingsTest {

    @Test
    fun clusterPositionNormalizationClampsAndRejectsNonFiniteValues() {
        val raw = HudOverlayLayoutSettings(
            clusterPositions = mapOf(
                Hud2dClusterId.TOP_ESSENTIALS to Hud2dClusterPosition(-0.25f, 1.8f),
                Hud2dClusterId.MINIMAP to Hud2dClusterPosition(Float.NaN, 0.5f),
                Hud2dClusterId.CHAT_BAR to Hud2dClusterPosition(0.5f, Float.POSITIVE_INFINITY),
                Hud2dClusterId.MOVEMENT_PAD to Hud2dClusterPosition(0.3333f, 0.6667f),
            ),
        ).normalized()

        assertEquals(2, raw.clusterPositions.size)
        assertEquals(Hud2dClusterPosition(0f, 1f), raw.clusterPositions[Hud2dClusterId.TOP_ESSENTIALS])
        assertEquals(Hud2dClusterPosition(0.3333f, 0.6667f), raw.clusterPositions[Hud2dClusterId.MOVEMENT_PAD])
        assertNull(raw.clusterPositions[Hud2dClusterId.MINIMAP])
        assertNull(raw.clusterPositions[Hud2dClusterId.CHAT_BAR])
        assertFalse(raw.isDefault)
        assertTrue(raw.hasCustomClusterPositions)

        val cleared = raw.withClearedClusterPositions()
        assertTrue(cleared.isDefault)
        assertFalse(cleared.hasCustomClusterPositions)
    }

    @Test
    fun clusterPositionSnappingAndTalkBackNudgingStayWithinGridBounds() {
        val snapped = Hud2dClusterPosition(0.49f, 0.84f).snapped(columns = 6, rows = 6)
        assertEquals(0.5f, snapped.x, 1e-4f)
        assertEquals(5f / 6f, snapped.y, 1e-4f)
        assertEquals(3 to 5, snapped.cellIndices(columns = 6, rows = 6))

        val nudgedRight = snapped.nudged(dxCells = 1, dyCells = 0, columns = 6, rows = 6)
        assertEquals(4 to 5, nudgedRight.cellIndices(columns = 6, rows = 6))

        val clampedAtTopLeft = Hud2dClusterPosition(0f, 0f).nudged(dxCells = -3, dyCells = -2, columns = 6, rows = 6)
        assertEquals(0 to 0, clampedAtTopLeft.cellIndices(columns = 6, rows = 6))

        val clampedAtBottomRight = Hud2dClusterPosition(1f, 1f).nudged(dxCells = 2, dyCells = 4, columns = 6, rows = 6)
        assertEquals(6 to 6, clampedAtBottomRight.cellIndices(columns = 6, rows = 6))
    }

    @Test
    fun clusterPositionCodecRoundTripsAllSixClustersAndIgnoresCorruptEntries() {
        val original = mapOf(
            Hud2dClusterId.TOP_ESSENTIALS to Hud2dClusterPosition(0f, 0f),
            Hud2dClusterId.MOVEMENT_PAD to Hud2dClusterPosition(1f / 6f, 5f / 6f),
            Hud2dClusterId.ACTION_CLUSTER to Hud2dClusterPosition(5f / 6f, 4f / 6f),
            Hud2dClusterId.CHAT_BAR to Hud2dClusterPosition(0.5f, 1f),
            Hud2dClusterId.MINIMAP to Hud2dClusterPosition(1f, 1f / 6f),
            Hud2dClusterId.PERF_LAG to Hud2dClusterPosition(0f, 2f / 6f),
        )
        val encoded = HudOverlayLayoutSettings.encodeClusterPositions(original)
        val decoded = HudOverlayLayoutSettings.decodeClusterPositions(encoded)
        assertEquals(6, decoded.size)
        for ((id, pos) in original) {
            val restored = decoded[id]!!
            assertEquals(pos.x, restored.x, 1e-3f)
            assertEquals(pos.y, restored.y, 1e-3f)
        }

        val corrupt = "unknown=0.5,0.5;minimap=NaN,0.2;chat_bar=0.5,Infinity;perf_lag=-2.0,3.0;bad_entry;top_essentials=0.5,0.5"
        val sanitized = HudOverlayLayoutSettings.decodeClusterPositions(corrupt)
        assertEquals(2, sanitized.size)
        assertEquals(Hud2dClusterPosition(0f, 1f), sanitized[Hud2dClusterId.PERF_LAG])
        assertEquals(Hud2dClusterPosition(0.5f, 0.5f), sanitized[Hud2dClusterId.TOP_ESSENTIALS])
    }

    @Test
    fun normalizationClampsScalePaddingAndNonFiniteValues() {
        val raw = HudOverlayLayoutSettings(
            globalScale = 9.9f,
            horizontalPadding = -0.5f,
            topPadding = Float.NaN,
            bottomPadding = 0.99f,
            topEssentialsScale = 0.10f,
            movementPadScale = 2.50f,
            actionClusterScale = Float.NaN,
            chatBarScale = Float.POSITIVE_INFINITY,
            minimapScale = Float.NEGATIVE_INFINITY,
            perfOverlayScale = 1.25f,
        ).normalized()

        assertEquals(HudOverlayLayoutSettings.MAX_GLOBAL_SCALE, raw.globalScale, 1e-5f)
        assertEquals(0f, raw.horizontalPadding, 1e-5f)
        assertEquals(0f, raw.topPadding, 1e-5f)
        assertEquals(HudOverlayLayoutSettings.MAX_PADDING, raw.bottomPadding, 1e-5f)
        assertEquals(HudOverlayLayoutSettings.MIN_CLUSTER_SCALE, raw.topEssentialsScale, 1e-5f)
        assertEquals(HudOverlayLayoutSettings.MAX_CLUSTER_SCALE, raw.movementPadScale, 1e-5f)
        assertEquals(HudOverlayLayoutSettings.DEFAULT_CLUSTER_SCALE, raw.actionClusterScale, 1e-5f)
        assertEquals(HudOverlayLayoutSettings.DEFAULT_CLUSTER_SCALE, raw.chatBarScale, 1e-5f)
        assertEquals(HudOverlayLayoutSettings.DEFAULT_CLUSTER_SCALE, raw.minimapScale, 1e-5f)
        assertEquals(1.25f, raw.perfOverlayScale, 1e-5f)
        assertEquals(75, raw.topEssentialsScalePercent)
        assertEquals(140, raw.movementPadScalePercent)
        assertEquals(125, raw.perfOverlayScalePercent)
    }

    @Test
    fun isDefaultIsFalseWhenAnyClusterScaleDiffersFromOneAndPresetPreservesClusterScales() {
        assertTrue(HudOverlayLayoutSettings.DEFAULT.isDefault)
        val mutatedVariants = listOf(
            HudOverlayLayoutSettings.DEFAULT.copy(topEssentialsScale = 0.85f),
            HudOverlayLayoutSettings.DEFAULT.copy(movementPadScale = 1.20f),
            HudOverlayLayoutSettings.DEFAULT.copy(actionClusterScale = 0.75f),
            HudOverlayLayoutSettings.DEFAULT.copy(chatBarScale = 1.15f),
            HudOverlayLayoutSettings.DEFAULT.copy(minimapScale = 1.40f),
            HudOverlayLayoutSettings.DEFAULT.copy(perfOverlayScale = 0.90f),
        )
        for (variant in mutatedVariants) {
            assertFalse("Expected isDefault == false for $variant", variant.isDefault)
        }

        val withScales = HudOverlayLayoutSettings(
            topEssentialsScale = 0.80f,
            movementPadScale = 1.30f,
            actionClusterScale = 1.15f,
            chatBarScale = 0.90f,
            minimapScale = 1.25f,
            perfOverlayScale = 0.75f,
        )
        val withPreset = withScales.withPreset(HudOverlayPaddingPreset.SAFE_INSET)
        assertEquals(HudOverlayPaddingPreset.SAFE_INSET, withPreset.matchingPreset())
        assertEquals(0.80f, withPreset.topEssentialsScale, 1e-5f)
        assertEquals(1.30f, withPreset.movementPadScale, 1e-5f)
        assertEquals(1.15f, withPreset.actionClusterScale, 1e-5f)
        assertEquals(0.90f, withPreset.chatBarScale, 1e-5f)
        assertEquals(1.25f, withPreset.minimapScale, 1e-5f)
        assertEquals(0.75f, withPreset.perfOverlayScale, 1e-5f)
    }

    @Test
    fun presetApplicationAndMatchingWorkDeterministically() {
        assertEquals(HudOverlayPaddingPreset.NONE, HudOverlayLayoutSettings.DEFAULT.matchingPreset())
        assertTrue(HudOverlayLayoutSettings.DEFAULT.isDefault)

        val comfortable = HudOverlayLayoutSettings.DEFAULT.withPreset(HudOverlayPaddingPreset.COMFORTABLE)
        assertEquals(HudOverlayPaddingPreset.COMFORTABLE, comfortable.matchingPreset())
        assertFalse(comfortable.isDefault)
        assertTrue(comfortable.overlayExtraHorizontalInsetDp > 0)
        assertTrue(comfortable.overlayExtraTopInsetDp > 0)
        assertTrue(comfortable.overlayExtraBottomInsetDp > 0)

        val custom = comfortable.copy(topPadding = 0.26f)
        assertNull(custom.matchingPreset())
    }

    @Test
    fun multiHudStateCombinesGlobalScaleAndPaddingWithPerHudTransforms() {
        val state = MultiHudState()
        state.reconcileWornHuds(listOf(101L, 102L))
        state.focusForEdit(101L)
        state.adjustScale(0.20f) // per-HUD scale = 1.20f
        val revBefore = state.stateRevision

        assertTrue(
            state.setGlobalLayout(
                globalScale = 0.75f,
                paddingH = 0.08f,
                paddingTop = 0.12f,
                paddingBottom = 0.16f,
            ),
        )
        assertTrue("Global layout mutation must increment stateRevision", state.stateRevision > revBefore)

        // Identical values are a no-op.
        val revAfter = state.stateRevision
        assertFalse(
            state.setGlobalLayout(
                globalScale = 0.75f,
                paddingH = 0.08f,
                paddingTop = 0.12f,
                paddingBottom = 0.16f,
            ),
        )
        assertEquals(revAfter, state.stateRevision)

        val t1 = state.transformFor(101L)
        val t2 = state.transformFor(102L)
        assertEquals(0.90f, t1.scaleFactor, 1e-4f) // 1.20 * 0.75
        assertEquals(0.75f, t2.scaleFactor, 1e-4f) // 1.00 * 0.75
        assertEquals(0.08f, t1.paddingH, 1e-4f)
        assertEquals(0.12f, t1.paddingTop, 1e-4f)
        assertEquals(0.16f, t1.paddingBottom, 1e-4f)
        assertEquals(0.08f, t2.paddingH, 1e-4f)
    }

    @Test
    fun repeatedBackendRestoreCyclesPreserveGlobalAndPerHudEffectiveScale() {
        val worn = listOf(201L, 202L)
        for (globalScale in listOf(1.5f, 0.6f)) {
            val settings = HudOverlayLayoutSettings(
                globalScale = globalScale,
                horizontalPadding = 0.08f,
                topPadding = 0.12f,
                bottomPadding = 0.10f,
            ).normalized()

            var state = MultiHudState()
            assertTrue(
                state.setGlobalLayout(
                    globalScale = settings.globalScale,
                    paddingH = settings.horizontalPadding,
                    paddingTop = settings.topPadding,
                    paddingBottom = settings.bottomPadding,
                ),
            )
            assertTrue(state.reconcileWornHuds(worn))
            state.focusForEdit(201L)
            assertEquals(0.85f, state.adjustScale(-0.15f)!!.first, 1e-4f) // raw 0.85f
            state.focusForEdit(202L) // raw default 1.0f

            val expectedCustom = 0.85f * settings.globalScale
            val expectedDefault = 1.00f * settings.globalScale

            repeat(3) {
                val restored = MultiHudState()
                assertTrue(
                    restored.setGlobalLayout(
                        globalScale = settings.globalScale,
                        paddingH = settings.horizontalPadding,
                        paddingTop = settings.topPadding,
                        paddingBottom = settings.bottomPadding,
                    ),
                )
                val snapshots = state.layoutSnapshots()
                val rawActive = state.displayedHudId?.let(snapshots::get) ?: HudLayoutTransform()
                restored.restore(
                    displayedHudId = state.displayedHudId,
                    scaleFactor = rawActive.scaleFactor,
                    offsetX = rawActive.offsetX,
                    offsetY = rawActive.offsetY,
                    visibleIds = state.visibleHudIds,
                    savedLayouts = snapshots,
                    knownWornIds = worn,
                )
                assertEquals(expectedCustom, restored.transformFor(201L).scaleFactor, 1e-4f)
                assertEquals(expectedDefault, restored.transformFor(202L).scaleFactor, 1e-4f)
                assertEquals(expectedDefault, restored.activeTransform().scaleFactor, 1e-4f)
                state = restored
            }
        }
    }
}
