package app.linkpoint.viewer.world

import android.content.SharedPreferences
import app.linkpoint.viewer.data.Hud2dClusterId
import app.linkpoint.viewer.data.Hud2dClusterPosition
import app.linkpoint.viewer.data.Hud2dGridDensity
import app.linkpoint.viewer.data.Hud2dLayoutOrientation
import app.linkpoint.viewer.data.HudClusterVisibilitySettings
import app.linkpoint.viewer.data.HudOverlayLayoutSettings
import app.linkpoint.viewer.data.HudOverlayPaddingPreset
import app.linkpoint.viewer.data.OneHandedHudMode
import app.linkpoint.viewer.data.PrefValueType
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.PrefsKeyRegistry
import app.linkpoint.viewer.data.SettingsCategory
import app.linkpoint.viewer.data.exportSettingsBackup
import app.linkpoint.viewer.data.importSettingsBackup
import app.linkpoint.viewer.data.performanceMonitorEnabled
import app.linkpoint.viewer.data.resetSettingsCategories
import app.linkpoint.viewer.data.showRenderStats
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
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
    fun orientationFromViewportResolvesPortraitLandscapeSquareAndNonFinite() {
        assertEquals(Hud2dLayoutOrientation.PORTRAIT, Hud2dLayoutOrientation.fromViewport(360f, 800f))
        assertEquals(Hud2dLayoutOrientation.PORTRAIT, Hud2dLayoutOrientation.fromViewport(600f, 600f))
        assertEquals(Hud2dLayoutOrientation.LANDSCAPE, Hud2dLayoutOrientation.fromViewport(800f, 360f))
        assertEquals(Hud2dLayoutOrientation.PORTRAIT, Hud2dLayoutOrientation.fromViewport(800f, Float.NaN))
        assertEquals(Hud2dLayoutOrientation.PORTRAIT, Hud2dLayoutOrientation.fromViewport(Float.POSITIVE_INFINITY, 360f))
        assertEquals(Hud2dLayoutOrientation.LANDSCAPE, Hud2dLayoutOrientation.fromKey("landscape"))
        assertEquals(Hud2dLayoutOrientation.PORTRAIT, Hud2dLayoutOrientation.fromKey("unknown"))
    }

    @Test
    fun portraitAndLandscapeClusterProfilesAreIndependentAndPreservedAcrossOneHandedMode() {
        val portraitPos = Hud2dClusterPosition(0f, 0.5f)
        val landscapePos = Hud2dClusterPosition(1f, 0.25f)

        val landscapeOnly = HudOverlayLayoutSettings.DEFAULT.withClusterPosition(
            clusterId = Hud2dClusterId.MINIMAP,
            position = landscapePos,
            orientation = Hud2dLayoutOrientation.LANDSCAPE,
        )
        assertFalse(landscapeOnly.isDefault)
        assertTrue(landscapeOnly.hasCustomClusterPositions)
        assertFalse(landscapeOnly.hasCustomClusterPositions(Hud2dLayoutOrientation.PORTRAIT))
        assertTrue(landscapeOnly.hasCustomClusterPositions(Hud2dLayoutOrientation.LANDSCAPE))
        assertNull(landscapeOnly.clusterPositionFor(Hud2dClusterId.MINIMAP, Hud2dLayoutOrientation.PORTRAIT))
        assertEquals(landscapePos, landscapeOnly.clusterPositionFor(Hud2dClusterId.MINIMAP, Hud2dLayoutOrientation.LANDSCAPE))

        val both = landscapeOnly.withClusterPosition(
            clusterId = Hud2dClusterId.MINIMAP,
            position = portraitPos,
            orientation = Hud2dLayoutOrientation.PORTRAIT,
        )
        assertEquals(portraitPos, both.clusterPositionFor(Hud2dClusterId.MINIMAP, Hud2dLayoutOrientation.PORTRAIT))
        assertEquals(landscapePos, both.clusterPositionFor(Hud2dClusterId.MINIMAP, Hud2dLayoutOrientation.LANDSCAPE))

        // Toggling one-handed mode on, swapping hands, and turning it off preserves both profiles.
        val oneHandedRight = both.withOneHandedMode(OneHandedHudMode.RIGHT_THUMB)
        val oneHandedLeft = oneHandedRight.withSwappedOneHandedHand()
        val oneHandedOff = oneHandedLeft.withOneHandedMode(OneHandedHudMode.OFF)
        assertEquals(both.clusterPositions, oneHandedOff.clusterPositions)
        assertEquals(both.landscapeClusterPositions, oneHandedOff.landscapeClusterPositions)

        // Clearing landscape leaves portrait intact.
        val clearedLandscape = both.withClearedClusterPositions(Hud2dLayoutOrientation.LANDSCAPE)
        assertEquals(portraitPos, clearedLandscape.clusterPositionFor(Hud2dClusterId.MINIMAP, Hud2dLayoutOrientation.PORTRAIT))
        assertTrue(clearedLandscape.clusterPositionsFor(Hud2dLayoutOrientation.LANDSCAPE).isEmpty())
        assertFalse(clearedLandscape.isDefault)

        // Removing single portrait cluster returns to default.
        val fullyCleared = clearedLandscape.withoutClusterPosition(Hud2dClusterId.MINIMAP, Hud2dLayoutOrientation.PORTRAIT)
        assertTrue(fullyCleared.isDefault)
        assertFalse(fullyCleared.hasCustomClusterPositions)

        // Verify landscape Prefs key is registered in PrefsKeyRegistry.
        assertFalse(PrefsKeyRegistry.isExcludedKey(Prefs.KEY_HUD_2D_CLUSTER_POSITIONS_LANDSCAPE))
        val spec = PrefsKeyRegistry.resolve(Prefs.KEY_HUD_2D_CLUSTER_POSITIONS_LANDSCAPE)
        assertNotNull(spec)
        assertEquals(SettingsCategory.CONTROLS_AUDIO, spec?.category)
        assertEquals(PrefValueType.STRING, spec?.valueType)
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

    @Test
    fun hudClusterVisibilityDefaultsKeepPrimaryClustersVisibleAndOptInOverlaysHidden() {
        val defaults = HudClusterVisibilitySettings.DEFAULT
        assertTrue(defaults.showTopEssentialsBar)
        assertTrue(defaults.showMovementPad)
        assertTrue(defaults.showActionCluster)
        assertTrue(defaults.showBottomChatBar)
        assertFalse(defaults.showMiniMap)
        assertTrue(defaults.performanceOverlaysMasterVisible)
        assertFalse(defaults.performanceMonitorEnabled)
        assertFalse(defaults.showRenderStats)
        assertFalse(defaults.showLagMeter)
        assertFalse(defaults.showInlineCamGfxOverlay)
        assertFalse(defaults.showPerformanceOverlays)
        assertTrue(defaults.allPrimaryClustersVisible)
        assertFalse(defaults.hasHiddenPrimaryClusters)
        assertTrue(defaults.isDefault)
    }

    @Test
    fun hudClusterVisibilityPersistsAcrossColdRestartAndPreservesLegacyKeys() {
        val sp = InMemoryHudSharedPreferences()
        val prefs = Prefs(sp)

        // First-launch defaults
        assertEquals(HudClusterVisibilitySettings.DEFAULT, prefs.hudClusterVisibilitySettings)

        // Toggle off primary clusters and enable opt-in clusters
        prefs.hudShowTopEssentialsBar = false
        prefs.hudShowMovementPad = false
        prefs.hudShowActionCluster = false
        prefs.hudShowBottomChatBar = false
        prefs.miniMapVisible = true
        prefs.performanceMonitorEnabled = true
        prefs.showRenderStats = true
        prefs.showLagMeter = true
        prefs.hudShowInlineCamGfxOverlay = true

        // Verify legacy key names remain intact for backward compatibility
        assertEquals(true, sp.data["minimap_visible"])
        assertEquals(true, sp.data["performance_monitor_enabled"])
        assertEquals(true, sp.data["show_render_stats"])
        assertEquals(true, sp.data["show_lag_meter"])
        assertEquals(true, sp.data[Prefs.KEY_HUD_SHOW_INLINE_CAM_GFX_OVERLAY])

        // Cold restart with fresh Prefs instance over same backing store
        val restarted = Prefs(sp).hudClusterVisibilitySettings
        assertFalse(restarted.showTopEssentialsBar)
        assertFalse(restarted.showMovementPad)
        assertFalse(restarted.showActionCluster)
        assertFalse(restarted.showBottomChatBar)
        assertTrue(restarted.showMiniMap)
        assertTrue(restarted.performanceMonitorEnabled)
        assertTrue(restarted.showRenderStats)
        assertTrue(restarted.showLagMeter)
        assertTrue(restarted.showInlineCamGfxOverlay)
        assertTrue(restarted.showPerformanceOverlays)
        assertTrue(restarted.hasHiddenPrimaryClusters)

        // One-tap Show All restores primary clusters while preserving opt-in Minimap, Performance, and Inline CAM/GFX flags
        val restoredPrimary = restarted.withAllPrimaryClustersShown()
        assertTrue(restoredPrimary.allPrimaryClustersVisible)
        assertFalse(restoredPrimary.hasHiddenPrimaryClusters)
        assertTrue(restoredPrimary.showMiniMap)
        assertTrue(restoredPrimary.showPerformanceOverlays)
        assertTrue(restoredPrimary.showInlineCamGfxOverlay)
    }

    @Test
    fun hudClusterVisibilityKeysAreRegisteredAndSurviveSettingsBackupRestoreAndReset() {
        val keys = listOf(
            Prefs.KEY_HUD_SHOW_TOP_ESSENTIALS_BAR,
            Prefs.KEY_HUD_SHOW_MOVEMENT_PAD,
            Prefs.KEY_HUD_SHOW_ACTION_CLUSTER,
            Prefs.KEY_HUD_SHOW_BOTTOM_CHAT_BAR,
            Prefs.KEY_HUD_SHOW_INLINE_CAM_GFX_OVERLAY,
            Prefs.KEY_HUD_SHOW_PERFORMANCE_OVERLAYS,
        )
        for (key in keys) {
            assertFalse("Key '$key' must not be excluded", PrefsKeyRegistry.isExcludedKey(key))
            val spec = PrefsKeyRegistry.resolve(key)
            assertNotNull("Key '$key' must be registered in PrefsKeyRegistry", spec)
            assertEquals(SettingsCategory.CONTROLS_AUDIO, spec?.category)
        }

        val sourceSp = InMemoryHudSharedPreferences()
        val sourcePrefs = Prefs(sourceSp)
        sourcePrefs.hudClusterVisibilitySettings = HudClusterVisibilitySettings(
            showTopEssentialsBar = false,
            showMovementPad = false,
            showActionCluster = true,
            showBottomChatBar = false,
            showMiniMap = true,
            performanceOverlaysMasterVisible = false,
            performanceMonitorEnabled = true,
            showRenderStats = false,
            showLagMeter = true,
            showInlineCamGfxOverlay = true,
        )

        val backup = sourcePrefs.exportSettingsBackup(appVersion = "test")
        val targetSp = InMemoryHudSharedPreferences()
        val targetPrefs = Prefs(targetSp)
        val importResult = targetPrefs.importSettingsBackup(
            document = backup,
            selectedCategories = SettingsCategory.entries.toSet(),
            syncActiveGridCacheKey = false,
        )
        assertTrue(importResult.appliedEntryCount > 0)
        assertEquals(sourcePrefs.hudClusterVisibilitySettings, targetPrefs.hudClusterVisibilitySettings)
        assertFalse(targetPrefs.hudShowPerformanceOverlays)
        assertFalse(targetPrefs.hudClusterVisibilitySettings.showPerformanceOverlays)

        // Category reset restores primary clusters and master performance overlays flag to visible (true)
        val _ = targetPrefs.resetSettingsCategories(
            categories = setOf(SettingsCategory.CONTROLS_AUDIO),
            syncActiveGridCacheKey = false,
        )
        val afterReset = targetPrefs.hudClusterVisibilitySettings
        assertTrue(afterReset.showTopEssentialsBar)
        assertTrue(afterReset.showMovementPad)
        assertTrue(afterReset.showActionCluster)
        assertTrue(afterReset.showBottomChatBar)
        assertTrue(afterReset.performanceOverlaysMasterVisible)
        assertFalse(afterReset.showInlineCamGfxOverlay)
    }

    @Test
    fun performanceOverlaysMasterFlagPreservesSubOverlaysAcrossColdRestartAndDefaultsTrueForUpgradedUsers() {
        val sp = InMemoryHudSharedPreferences()
        // Simulate an upgraded user who enabled Performance Monitor and Lag Meter before the master key existed.
        sp.data["performance_monitor_enabled"] = true
        sp.data["show_lag_meter"] = true

        val upgraded = Prefs(sp)
        assertTrue(upgraded.hudShowPerformanceOverlays)
        val upgradedVisibility = upgraded.hudClusterVisibilitySettings
        assertTrue(upgradedVisibility.performanceOverlaysMasterVisible)
        assertTrue(upgradedVisibility.performanceMonitorEnabled)
        assertFalse(upgradedVisibility.showRenderStats)
        assertTrue(upgradedVisibility.showLagMeter)
        assertTrue(upgradedVisibility.showPerformanceOverlays)

        // Disabling the master flag hides showPerformanceOverlays without clearing sub-overlay prefs.
        upgraded.hudShowPerformanceOverlays = false
        assertEquals(false, sp.data[Prefs.KEY_HUD_SHOW_PERFORMANCE_OVERLAYS])
        assertEquals(true, sp.data["performance_monitor_enabled"])
        assertEquals(true, sp.data["show_lag_meter"])

        // Cold restart preserves both the hidden master flag and the underlying sub-overlay selection.
        val afterRestart = Prefs(sp).hudClusterVisibilitySettings
        assertFalse(afterRestart.performanceOverlaysMasterVisible)
        assertTrue(afterRestart.performanceMonitorEnabled)
        assertFalse(afterRestart.showRenderStats)
        assertTrue(afterRestart.showLagMeter)
        assertFalse(afterRestart.showPerformanceOverlays)

        // Re-enabling the master flag restores the prior sub-overlay selection immediately.
        Prefs(sp).hudShowPerformanceOverlays = true
        val restored = Prefs(sp).hudClusterVisibilitySettings
        assertTrue(restored.performanceOverlaysMasterVisible)
        assertTrue(restored.performanceMonitorEnabled)
        assertFalse(restored.showRenderStats)
        assertTrue(restored.showLagMeter)
        assertTrue(restored.showPerformanceOverlays)
    }

    @Test
    fun desktopCameraHudVisibilityPersistsAcrossColdRestartAndBackupRestore() {
        assertFalse(
            "Key '${Prefs.KEY_HUD_SHOW_DESKTOP_CAMERA_HUD}' must not be excluded",
            PrefsKeyRegistry.isExcludedKey(Prefs.KEY_HUD_SHOW_DESKTOP_CAMERA_HUD),
        )
        val spec = PrefsKeyRegistry.resolve(Prefs.KEY_HUD_SHOW_DESKTOP_CAMERA_HUD)
        assertNotNull("Key '${Prefs.KEY_HUD_SHOW_DESKTOP_CAMERA_HUD}' must be registered in PrefsKeyRegistry", spec)
        assertEquals(SettingsCategory.CONTROLS_AUDIO, spec?.category)

        val sharedPrefs = InMemoryHudSharedPreferences()
        val firstSession = Prefs(sharedPrefs)
        assertTrue("Desktop camera HUD should default to visible on fresh install", firstSession.hudShowDesktopCameraHud)

        // Dismissing the HUD persists across cold restart (new Prefs instance over same SharedPreferences)
        firstSession.hudShowDesktopCameraHud = false
        val afterRestart = Prefs(sharedPrefs)
        assertFalse("Dismissed desktop camera HUD must stay hidden after cold restart", afterRestart.hudShowDesktopCameraHud)

        // Backup & restore preserves the dismissed preference, and category reset restores default true
        val backup = afterRestart.exportSettingsBackup(appVersion = "test")
        val targetPrefs = Prefs(InMemoryHudSharedPreferences())
        val importResult = targetPrefs.importSettingsBackup(
            document = backup,
            selectedCategories = SettingsCategory.entries.toSet(),
            syncActiveGridCacheKey = false,
        )
        assertTrue(importResult.appliedEntryCount > 0)
        assertFalse(targetPrefs.hudShowDesktopCameraHud)

        val _ = targetPrefs.resetSettingsCategories(
            categories = setOf(SettingsCategory.CONTROLS_AUDIO),
            syncActiveGridCacheKey = false,
        )
        assertTrue(targetPrefs.hudShowDesktopCameraHud)
    }

    @Test
    fun sideToolbarScaleClampsPreservesAcrossPresetsAndSurvivesBackupRestoreAndReset() {
        assertFalse(PrefsKeyRegistry.isExcludedKey("hud_scale_side_toolbar"))
        val spec = PrefsKeyRegistry.resolve("hud_scale_side_toolbar")
        assertNotNull("Key 'hud_scale_side_toolbar' must be registered", spec)
        assertEquals(SettingsCategory.CONTROLS_AUDIO, spec?.category)
        assertEquals(PrefValueType.FLOAT, spec?.valueType)

        val low = HudOverlayLayoutSettings(sideToolbarScale = 0.1f).normalized()
        val high = HudOverlayLayoutSettings(sideToolbarScale = 4.0f).normalized()
        val nan = HudOverlayLayoutSettings(sideToolbarScale = Float.NaN).normalized()
        assertEquals(HudOverlayLayoutSettings.MIN_CLUSTER_SCALE, low.sideToolbarScale, 1e-5f)
        assertEquals(HudOverlayLayoutSettings.MAX_CLUSTER_SCALE, high.sideToolbarScale, 1e-5f)
        assertEquals(HudOverlayLayoutSettings.DEFAULT_CLUSTER_SCALE, nan.sideToolbarScale, 1e-5f)
        assertFalse(low.isDefault)
        assertFalse(high.isDefault)
        assertTrue(nan.isDefault)

        val scaled = HudOverlayLayoutSettings.DEFAULT.copy(sideToolbarScale = 1.25f)
        val withPreset = scaled.withPreset(HudOverlayPaddingPreset.COMFORTABLE)
        assertEquals(1.25f, withPreset.sideToolbarScale, 1e-5f)

        val sourcePrefs = Prefs(InMemoryHudSharedPreferences())
        sourcePrefs.hudOverlayLayoutSettings = scaled
        val backup = sourcePrefs.exportSettingsBackup(appVersion = "test")
        val targetPrefs = Prefs(InMemoryHudSharedPreferences())
        val importResult = targetPrefs.importSettingsBackup(
            document = backup,
            selectedCategories = SettingsCategory.entries.toSet(),
            syncActiveGridCacheKey = false,
        )
        assertTrue(importResult.appliedEntryCount > 0)
        assertEquals(1.25f, targetPrefs.hudOverlayLayoutSettings.sideToolbarScale, 1e-5f)

        val _ = targetPrefs.resetSettingsCategories(
            categories = setOf(SettingsCategory.CONTROLS_AUDIO),
            syncActiveGridCacheKey = false,
        )
        assertEquals(
            HudOverlayLayoutSettings.DEFAULT_CLUSTER_SCALE,
            targetPrefs.hudOverlayLayoutSettings.sideToolbarScale,
            1e-5f,
        )
    }

    @Test
    fun gridDensityAndSnapToGridPersistAcrossBackupResetAndPreserveSavedPositions() {
        assertEquals(Hud2dGridDensity.STANDARD, Hud2dGridDensity.fromKey(null))
        assertEquals(Hud2dGridDensity.STANDARD, Hud2dGridDensity.fromKey("unknown"))
        assertEquals(Hud2dGridDensity.COARSE, Hud2dGridDensity.fromKey("coarse_4x4"))
        assertEquals(Hud2dGridDensity.FINE, Hud2dGridDensity.fromKey("FINE"))
        assertEquals(Hud2dGridDensity.ULTRA_FINE, Hud2dGridDensity.fromKey("ultra_fine_12x12"))

        val savedPos = Hud2dClusterPosition(0.37f, 0.62f)
        val withPos = HudOverlayLayoutSettings.DEFAULT.withClusterPosition(Hud2dClusterId.MINIMAP, savedPos)
        val changedGrid = withPos.withGridDensity(Hud2dGridDensity.ULTRA_FINE).withSnapToGrid(false)
        assertEquals(savedPos, changedGrid.clusterPositions[Hud2dClusterId.MINIMAP])
        assertEquals(12, changedGrid.gridColumns)
        assertEquals(12, changedGrid.gridRows)
        assertFalse(changedGrid.snapToGrid)
        assertFalse(HudOverlayLayoutSettings.DEFAULT.withGridDensity(Hud2dGridDensity.FINE).isDefault)
        assertFalse(HudOverlayLayoutSettings.DEFAULT.withSnapToGrid(false).isDefault)
        assertTrue(HudOverlayLayoutSettings.DEFAULT.withGridDensity(Hud2dGridDensity.STANDARD).withSnapToGrid(true).isDefault)

        val sourcePrefs = Prefs(InMemoryHudSharedPreferences())
        sourcePrefs.hudOverlayLayoutSettings = changedGrid
        val backup = sourcePrefs.exportSettingsBackup(appVersion = "test")
        val targetPrefs = Prefs(InMemoryHudSharedPreferences())
        val importResult = targetPrefs.importSettingsBackup(
            document = backup,
            selectedCategories = SettingsCategory.entries.toSet(),
            syncActiveGridCacheKey = false,
        )
        assertTrue(importResult.appliedEntryCount > 0)
        assertEquals(Hud2dGridDensity.ULTRA_FINE, targetPrefs.hudOverlayLayoutSettings.gridDensity)
        assertFalse(targetPrefs.hudOverlayLayoutSettings.snapToGrid)

        val _ = targetPrefs.resetSettingsCategories(
            categories = setOf(SettingsCategory.CONTROLS_AUDIO),
            syncActiveGridCacheKey = false,
        )
        assertEquals(Hud2dGridDensity.STANDARD, targetPrefs.hudOverlayLayoutSettings.gridDensity)
        assertTrue(targetPrefs.hudOverlayLayoutSettings.snapToGrid)
        assertTrue(targetPrefs.hudOverlayLayoutSettings.isDefault)
    }
}

private class InMemoryHudSharedPreferences : SharedPreferences {
    val data = LinkedHashMap<String, Any?>()

    override fun getAll(): MutableMap<String, *> = LinkedHashMap(data)
    override fun getString(key: String?, defValue: String?): String? = (data[key] as? String) ?: defValue

    @Suppress("UNCHECKED_CAST")
    override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? = (data[key] as? Set<String>)?.toMutableSet() ?: defValues
    override fun getInt(key: String?, defValue: Int): Int = (data[key] as? Int) ?: defValue
    override fun getLong(key: String?, defValue: Long): Long = (data[key] as? Long) ?: defValue
    override fun getFloat(key: String?, defValue: Float): Float = (data[key] as? Float) ?: defValue
    override fun getBoolean(key: String?, defValue: Boolean): Boolean = (data[key] as? Boolean) ?: defValue
    override fun contains(key: String?): Boolean = data.containsKey(key)

    override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
        private val staged = LinkedHashMap<String, Any?>()
        private val removals = HashSet<String>()
        private var clearAll = false

        override fun putString(key: String, value: String?): SharedPreferences.Editor = apply {
            if (value == null) {
                removals += key
            } else {
                removals -= key
                staged[key] = value
            }
        }
        override fun putStringSet(key: String, values: MutableSet<String>?): SharedPreferences.Editor = apply {
            if (values == null) {
                removals += key
            } else {
                removals -= key
                staged[key] = values.toSet()
            }
        }
        override fun putInt(key: String, value: Int): SharedPreferences.Editor = apply {
            removals -= key
            staged[key] = value
        }
        override fun putLong(key: String, value: Long): SharedPreferences.Editor = apply {
            removals -= key
            staged[key] = value
        }
        override fun putFloat(key: String, value: Float): SharedPreferences.Editor = apply {
            removals -= key
            staged[key] = value
        }
        override fun putBoolean(key: String, value: Boolean): SharedPreferences.Editor = apply {
            removals -= key
            staged[key] = value
        }
        override fun remove(key: String): SharedPreferences.Editor = apply {
            staged.remove(key)
            removals += key
        }
        override fun clear(): SharedPreferences.Editor = apply {
            clearAll = true
            staged.clear()
            removals.clear()
        }
        override fun commit(): Boolean {
            apply()
            return true
        }
        override fun apply() {
            if (clearAll) data.clear()
            for (k in removals) data.remove(k)
            data.putAll(staged)
        }
    }

    override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
    override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
}
